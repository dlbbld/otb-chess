// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;

import org.java_websocket.WebSocket;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.otbchess.advice.AdviceChats;
import io.github.dlbbld.otbchess.advice.AdviceChats.Chat;
import io.github.dlbbld.otbchess.advice.AdviceSettings;
import io.github.dlbbld.otbchess.advice.AdviceSource;
import io.github.dlbbld.otbchess.advice.Adviser;
import io.github.dlbbld.otbchess.game.GameSession;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.server.model.GameRoom;

/**
 * The advice messages of the server (E-006): requesting advice, asking, the chat and its deletion.
 *
 * <p>
 * Who may ask and when is decided here, never by the page and never by a model:
 * <ul>
 * <li>Advice is requested first - the raised hand at the board - and only a granted request opens the text box. A
 * question without a granted request is refused.</li>
 * <li>App advice can be requested at any time.</li>
 * <li>The arbiter can be asked on the start screen, while waiting for an opponent and after the game. In a running
 * game only the player who has the move and whose clock is running may ask; the clock is not stopped. Asking in the
 * opponent's time would disturb the opponent, and a stopped clock would give thinking time (a subjective
 * interpretation of the Laws, which do not say when a player may ask).</li>
 * <li>The opponent sees the request, as at a board, but nothing of the question or the answer.</li>
 * </ul>
 *
 * <p>
 * Questions and answers are never written to a log.
 */
final class AdviceHandler {

  static final String ONLY_ON_YOUR_MOVE = "You can only ask the arbiter while you have the move and your clock is"
      + " running.";
  static final String OPPONENT_ASKED = "Your opponent has asked the arbiter for advice.";
  static final String SWITCHED_OFF = "Advice is switched off.";
  static final String REQUEST_FIRST = "Please request advice before you ask.";
  static final String WAIT_FOR_ANSWER = "Please wait for the answer to your last question.";
  static final String EMPTY_QUESTION = "Please write your question.";
  static final String NO_ANSWER = "No answer could be obtained. Please ask again.";

  /** What the handler needs to know of the games. */
  interface Games {
    /** @return the room the connection is in, or {@code null} */
    GameRoom roomOf(WebSocket conn);

    /** Announces the result of a game that has just been found ended (a clock that had run out). */
    void announceIfEnded(GameRoom room);
  }

  private static final Gson GSON = new Gson();
  // A request that is granted outside a running game is granted for nothing in particular.
  private static final Object ANY_TIME = "any time";

  private final AdviceSettings settings;
  private final AdviceSource source;
  private final Executor executor;
  private final Games games;
  private final AdviceChats chats = new AdviceChats();

  AdviceHandler(AdviceSettings settings, AdviceSource source, Executor executor, Games games) {
    this.settings = settings;
    this.source = source;
    this.executor = executor;
    this.games = games;
  }

  AdviceSettings settings() {
    return settings;
  }

  static boolean isAdviceMessage(String type) {
    return type.startsWith("advice");
  }

  /** Deletes the chats nobody used for the idle time. */
  void purgeIdleChats() {
    chats.purgeIdle(settings.idleMs());
  }

  int chatCount() {
    return chats.size();
  }

  /**
   * @return false when the message was malformed (the caller counts it against the connection)
   */
  boolean handle(WebSocket conn, String type, JsonObject json) {
    if (!settings.enabled()) {
      final JsonObject msg = message("adviceUnavailable");
      msg.addProperty("message", SWITCHED_OFF);
      send(conn, msg);
      return true;
    }
    final String key = string(json, "session");
    final Chat chat = chats.open(key);
    if ("adviceOpen".equals(type)) {
      sendSession(conn, chat);
      return true;
    }
    final Optional<Adviser> adviser = Adviser.ofWireName(string(json, "adviser"));
    if (adviser.isEmpty()) {
      return false;
    }
    if (!chat.key().equals(key)) {
      // The page's chat is gone (idle, or the server was restarted): it gets its new, empty one first.
      sendSession(conn, chat);
    }
    switch (type) {
      case "adviceRequest" -> request(conn, chat, adviser.get());
      case "adviceAsk" -> ask(conn, chat, adviser.get(), string(json, "text"));
      case "adviceDelete" -> delete(conn, chat, adviser.get());
      default -> {
        return false;
      }
    }
    return true;
  }

  // ===== Requesting =====

  private void request(WebSocket conn, Chat chat, Adviser adviser) {
    final Situation situation = situationOf(conn, adviser);
    final JsonObject msg = message("adviceRequestResult");
    msg.addProperty("adviser", adviser.wireName());
    msg.addProperty("granted", situation.mayAsk());
    if (!situation.mayAsk()) {
      chat.withdraw(adviser);
      msg.addProperty("message", ONLY_ON_YOUR_MOVE);
      send(conn, msg);
      return;
    }
    chat.grant(adviser, situation.grantedFor());
    send(conn, msg);
    if (situation.opponent() != null) {
      // Face to face the opponent sees the raised hand - and nothing of what is said.
      final JsonObject info = message("opponentInfo");
      info.addProperty("message", OPPONENT_ASKED);
      situation.room().sendToSide(situation.opponent(), GSON.toJson(info));
    }
  }

  // ===== Asking =====

  private void ask(WebSocket conn, Chat chat, Adviser adviser, String rawText) {
    final String text = rawText == null ? "" : rawText.strip();
    if (text.isEmpty()) {
      refuse(conn, adviser, EMPTY_QUESTION, false);
      return;
    }
    if (text.length() > settings.maxQuestionChars()) {
      refuse(conn, adviser, "Your question is too long: at most " + settings.maxQuestionChars() + " characters.",
          false);
      return;
    }
    final Situation situation = situationOf(conn, adviser);
    if (!situation.mayAsk()) {
      // Decided here, without the adviser: a question in the opponent's time never reaches the arbiter.
      chat.withdraw(adviser);
      refuse(conn, adviser, ONLY_ON_YOUR_MOVE, true);
      return;
    }
    if (!chat.isGranted(adviser, situation.grantedFor())) {
      refuse(conn, adviser, REQUEST_FIRST, true);
      return;
    }
    if (!chat.startWaiting(adviser)) {
      refuse(conn, adviser, WAIT_FOR_ANSWER, false);
      return;
    }
    final List<AdviceChats.Message> earlier = chat.messages(adviser);
    final int generation = chat.generation(adviser);
    chat.add(adviser, AdviceChats.From.PLAYER, text);
    final AdviceSource.Question question = new AdviceSource.Question(adviser, text, earlier,
        Optional.ofNullable(situation.gameRecord()));
    try {
      executor.execute(() -> answer(conn, chat, generation, question));
    } catch (final RuntimeException e) {
      chat.stopWaiting(adviser);
      throw e;
    }
  }

  /** Runs on the advice executor: obtaining an answer can take seconds and must not hold up a game. */
  private void answer(WebSocket conn, Chat chat, int generation, AdviceSource.Question question) {
    final Adviser adviser = question.adviser();
    String answer;
    try {
      answer = source.answer(question);
    } catch (final RuntimeException e) {
      // The kind of failure only: a message of the source could quote the question.
      System.err.println("[advice] no answer: " + e.getClass().getName());
      answer = null;
    } finally {
      chat.stopWaiting(adviser);
    }
    if (answer == null || answer.isBlank()) {
      answer = NO_ANSWER;
    }
    if (!chat.addAnswer(adviser, generation, answer)) {
      return; // the conversation was deleted meanwhile
    }
    // The answer is shown even when the player has pressed the clock since: the question was asked in time.
    final JsonObject msg = message("adviceAnswer");
    msg.addProperty("adviser", adviser.wireName());
    msg.addProperty("text", answer);
    send(conn, msg);
  }

  private void refuse(WebSocket conn, Adviser adviser, String reason, boolean closed) {
    final JsonObject msg = message("adviceRefused");
    msg.addProperty("adviser", adviser.wireName());
    msg.addProperty("message", reason);
    // Whether the text box closes: the advice must be requested again.
    msg.addProperty("closed", closed);
    send(conn, msg);
  }

  // ===== The chat =====

  private void delete(WebSocket conn, Chat chat, Adviser adviser) {
    chat.delete(adviser);
    final JsonObject msg = message("adviceDeleted");
    msg.addProperty("adviser", adviser.wireName());
    send(conn, msg);
  }

  private void sendSession(WebSocket conn, Chat chat) {
    final JsonObject msg = message("adviceSession");
    msg.addProperty("session", chat.key());
    msg.addProperty("maxQuestionChars", settings.maxQuestionChars());
    final JsonObject conversations = new JsonObject();
    for (final Adviser adviser : Adviser.values()) {
      final JsonArray messages = new JsonArray();
      for (final AdviceChats.Message entry : chat.messages(adviser)) {
        final JsonObject item = new JsonObject();
        item.addProperty("from", entry.from().wireName());
        item.addProperty("text", entry.text());
        messages.add(item);
      }
      conversations.add(adviser.wireName(), messages);
    }
    msg.add("chats", conversations);
    send(conn, msg);
  }

  // ===== Who may ask, and when =====

  /**
   * @param mayAsk     whether the adviser may be asked now
   * @param grantedFor what a request made now is granted for; a question is taken while this stays equal
   * @param room       the running game in which the arbiter is asked, or {@code null}
   * @param opponent   who sees the request, or {@code null}
   * @param gameRecord what the board registered, for the arbiter in a game; {@code null} otherwise
   */
  private record Situation(boolean mayAsk, Object grantedFor, GameRoom room, Side opponent, String gameRecord) {

    static Situation anyTime(String gameRecord) {
      return new Situation(true, ANY_TIME, null, null, gameRecord);
    }

    static Situation refused() {
      return new Situation(false, null, null, null, null);
    }
  }

  /** A move of a game: the request of advice holds for it, and has to be made again on the next move. */
  private record Turn(GameSession game, int movesPlayed) {

    @Override
    public boolean equals(Object other) {
      return other instanceof Turn turn && turn.game == game && turn.movesPlayed == movesPlayed;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(game) * 31 + movesPlayed;
    }
  }

  private Situation situationOf(WebSocket conn, Adviser adviser) {
    if (adviser == Adviser.APP) {
      return Situation.anyTime(null);
    }
    final GameRoom room = games.roomOf(conn);
    if (room == null) {
      return Situation.anyTime(null); // the start screen: general questions
    }
    synchronized (room) {
      final Side side = room.getSide(conn);
      if (side == Side.NONE) {
        return Situation.anyTime(null);
      }
      final GameSession game = room.getSession();
      // A clock that has run out is adjudicated first: asking never keeps a flag up.
      if (game.checkFlagFall().isPresent()) {
        games.announceIfEnded(room);
      }
      final GameState state = game.getState();
      if (state == GameState.WAITING_FOR_PLAYERS) {
        return Situation.anyTime(null);
      }
      if (state == GameState.ENDED) {
        return Situation.anyTime(game.getRecord().toText());
      }
      if (game.getHavingMove() != side || game.getClock().getRunningFor() != side) {
        return Situation.refused();
      }
      return new Situation(true, new Turn(game, game.getBoard().getPerformedMovesAsSan().size()), room,
          side.getOppositeSide(), game.getRecord().toText());
    }
  }

  // ===== Helpers =====

  private static JsonObject message(String type) {
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", type);
    return msg;
  }

  private static void send(WebSocket conn, JsonObject msg) {
    GameRoom.send(conn, GSON.toJson(msg));
  }

  private static String string(JsonObject json, String key) {
    return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : null;
  }
}
