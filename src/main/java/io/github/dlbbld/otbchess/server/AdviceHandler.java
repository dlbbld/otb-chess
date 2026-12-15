// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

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
import io.github.dlbbld.otbchess.game.ConductLadder;
import io.github.dlbbld.otbchess.game.GameSession;
import io.github.dlbbld.otbchess.game.model.Conduct;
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
 * <li>One exception: while the arbiter has stopped the clocks for a call, the player the call was against may ask -
 * as an arbiter at a board explains a call while the clocks are stopped. The arbiter is told so and answers questions
 * on that call only; the question itself can only be judged by the adviser.</li>
 * <li>The opponent sees the request, as at a board, but nothing of the question or the answer.</li>
 * <li>The arbiter penalises offensive behaviour (A-013). Its adviser only gives the verdict on a message; the offenses
 * are counted and the consequence is decided by the game ({@link GameSession#penaliseConduct}), or - where there is
 * no game - by the chat. App advice never penalises.</li>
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
  static final String CONVERSATION_ENDED = "The arbiter has ended the conversation with you.";

  record FinishedBoard(GameSession game, Side side) {
  }

  /** What the handler needs to know of the games. */
  interface Games {
    /** @return the room the connection is in, or {@code null} */
    GameRoom roomOf(WebSocket conn);

    FinishedBoard finishedBoardOf(WebSocket conn);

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
  // Rebind replies when a tab restores its chat. Neither a purged chat nor a closed connection is retained here.
  private final Map<Chat, WeakReference<WebSocket>> subscribers = Collections.synchronizedMap(new WeakHashMap<>());

  AdviceHandler(AdviceSettings settings, AdviceSource source, Executor executor, Games games) {
    this.settings = settings;
    this.source = source;
    this.executor = executor;
    this.games = games;
  }

  AdviceSettings settings() {
    return settings;
  }

  /** @return the company the questions are sent to, or empty while no adviser is connected */
  Optional<String> provider() {
    return source.provider();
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
    final Chat chat = chats.open(key, string(json, "tab"));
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
    final Situation situation = situationOf(conn, chat, adviser);
    // Who may ask comes first; then whether anything can be answered. Without an answer to come nobody raises a
    // hand, and the opponent is not told of one.
    final String refusal = situation.mayAsk() ? limitReached(chat) : situation.refusal();
    final JsonObject msg = message("adviceRequestResult");
    msg.addProperty("adviser", adviser.wireName());
    msg.addProperty("granted", refusal == null);
    if (refusal != null) {
      chat.withdraw(adviser);
      msg.addProperty("message", refusal);
      if (ONLY_ON_YOUR_MOVE.equals(refusal)) {
        // Refused for the moment only: the page requests again when the player's clock starts.
        msg.addProperty("onYourMove", true);
      }
      send(conn, msg);
      return;
    }
    chat.grant(adviser, situation.grantedFor());
    if (situation.pausedForCall() != null) {
      // Granted for the pause only: the page requests again when the player's clock starts.
      msg.addProperty("pausedForCall", true);
    }
    send(conn, msg);
    if (situation.running()) {
      // Face to face the opponent sees the raised hand - and nothing of what is said.
      tellOpponent(situation, OPPONENT_ASKED);
    }
  }

  private static void tellOpponent(Situation situation, String text) {
    final JsonObject info = message("opponentInfo");
    info.addProperty("message", text);
    situation.room().sendToSide(situation.side().getOppositeSide(), GSON.toJson(info));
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
    final Situation situation = situationOf(conn, chat, adviser);
    if (!situation.mayAsk()) {
      // Decided here, without the adviser: a question in the opponent's time never reaches the arbiter - and
      // so cannot be an offense either.
      chat.withdraw(adviser);
      refuse(conn, adviser, situation.refusal(), true);
      return;
    }
    if (!chat.isGranted(adviser, situation.grantedFor())) {
      refuse(conn, adviser, REQUEST_FIRST, true);
      return;
    }
    final String limit = limitReached(chat);
    if (limit != null) {
      chat.withdraw(adviser);
      refuse(conn, adviser, limit, true);
      return;
    }
    if (!chat.startWaiting(adviser)) {
      refuse(conn, adviser, WAIT_FOR_ANSWER, false);
      return;
    }
    chat.countQuestion();
    final List<AdviceChats.Message> earlier = chat.messages(adviser);
    final int generation = chat.generation(adviser);
    chat.add(adviser, AdviceChats.From.PLAYER, text);
    final AdviceSource.Question question = new AdviceSource.Question(adviser, text, earlier,
        situation.gameRecord() == null ? Optional.empty()
            : Optional.of(new AdviceSource.Game(situation.gameRecord(), sideName(situation.side()),
                situation.running(), situation.pausedForCall())));
    try {
      CompletableFuture.supplyAsync(() -> source.answer(question), executor)
          .completeOnTimeout(null, settings.timeoutMs(), TimeUnit.MILLISECONDS)
          .whenComplete((reply, failure) -> {
            if (failure != null) {
              // The kind of failure only: a message of the provider could quote the question. The failure
              // arrives wrapped; the owner needs the name of what went wrong (a rejected key, a timeout).
              System.err.println("[advice] no answer: " + kindOf(failure));
            }
            try {
              if (situation.room() == null) {
                answer(conn, chat, generation, adviser, situation, reply);
              } else {
                // Finish the ruling and notify its players in the same transaction as a rematch.
                synchronized (situation.room()) {
                  answer(conn, chat, generation, adviser, situation, reply);
                }
              }
            } catch (final RuntimeException e) {
              // Nothing observes this stage: without this the error would be lost and the chat would wait
              // for an answer for ever.
              System.err.println("[advice] the answer could not be delivered: " + kindOf(e));
              giveUp(conn, chat, generation, adviser);
            }
          });
    } catch (final RuntimeException e) {
      chat.stopWaiting(adviser);
      throw e;
    }
  }

  /**
   * The owner's limits on the cost: the questions of one chat, and what the source itself reports - its daily limit.
   *
   * @return why no further question is taken, or {@code null}
   */
  private String limitReached(Chat chat) {
    if (chat.questions() >= settings.maxQuestions()) {
      return questionLimit(settings.maxQuestions());
    }
    return source.unavailable().orElse(null);
  }

  static String questionLimit(int maxQuestions) {
    return "This chat has reached its limit of " + maxQuestions + " questions.";
  }

  /** @return the class of a failure, without its message; of what a {@link CompletionException} wraps */
  private static String kindOf(Throwable failure) {
    final Throwable cause = failure instanceof CompletionException && failure.getCause() != null
        ? failure.getCause()
        : failure;
    return cause.getClass().getName();
  }

  /** The answer was lost on the way: the chat stops waiting and the visitor is told, as far as that still works. */
  private void giveUp(WebSocket conn, Chat chat, int generation, Adviser adviser) {
    try {
      synchronized (chat) {
        chat.stopWaiting(adviser);
        final List<AdviceChats.Message> shown = chat.messages(adviser);
        final boolean answered = !shown.isEmpty()
            && shown.get(shown.size() - 1).from() != AdviceChats.From.PLAYER;
        if (answered || !chat.addReply(adviser, generation, null, NO_ANSWER)) {
          return; // the reply is in the chat already, or the conversation was deleted meanwhile
        }
        final JsonObject msg = message("adviceAnswer");
        msg.addProperty("adviser", adviser.wireName());
        msg.addProperty("text", NO_ANSWER);
        msg.addProperty("closed", false);
        final WeakReference<WebSocket> subscriber = subscribers.get(chat);
        send(subscriber == null ? conn : subscriber.get(), msg);
      }
    } catch (final RuntimeException e) {
      System.err.println("[advice] the visitor could not be told: " + kindOf(e));
    }
  }

  private void answer(WebSocket conn, Chat chat, int generation, Adviser adviser,
      Situation situation, AdviceSource.Reply reply) {
    String text = reply == null || reply.text() == null || reply.text().isBlank() ? null : reply.text();
    // Only the arbiter penalises; app advice declines.
    final Penalty penalty = reply != null && adviser == Adviser.ARBITER && reply.conduct().isOffense()
        ? penalise(chat, situation, reply.conduct())
        : null;
    if (penalty == null) {
      text = text == null ? NO_ANSWER : text;
    } else if (penalty.closes() || situation.game() == null) {
      // The game is lost or the conversation ended: nothing more is answered. And on the start screen an
      // offending message gets the reprimand only.
      text = null;
    }
    final String penaltyText = penalty == null ? null : penalty.playerMessage();
    final GameRoom room = situation.room();
    // A delayed verdict still belongs to the original game, including when its players have begun a rematch.
    final boolean closes = penalty != null && penalty.closes()
        && (room == null || room.getSession() == situation.game());
    synchronized (chat) {
      chat.stopWaiting(adviser);
      if (closes && chat.isGranted(adviser, situation.grantedFor())) {
        chat.withdraw(adviser);
      }
      if (chat.addReply(adviser, generation, penaltyText, text)) {
        final JsonObject msg = message("adviceAnswer");
        msg.addProperty("adviser", adviser.wireName());
        if (penaltyText != null) {
          msg.addProperty("penalty", penaltyText);
        }
        if (text != null) {
          msg.addProperty("text", text);
        }
        msg.addProperty("closed", closes);
        final WeakReference<WebSocket> subscriber = subscribers.get(chat);
        send(subscriber == null ? conn : subscriber.get(), msg);
      }
    }
    if (penalty != null && room != null && room.getSession() == situation.game()) {
      games.announceIfEnded(room);
      if (penalty.opponentInfo() != null) {
        tellOpponent(situation, penalty.opponentInfo());
      }
    }
  }

  // ===== Penalties =====

  /**
   * @param playerMessage what the arbiter says to the player, shown in the chat before any answer
   * @param opponentInfo  what the opponent is told of the arbiter's action, or {@code null}
   * @param gameLost      the game was lost for the offense
   * @param closes        the text box closes: the game is lost, or the arbiter ended the conversation
   */
  private record Penalty(String playerMessage, String opponentInfo, boolean gameLost, boolean closes) {
  }

  /**
   * The arbiter's penalty for an offense. In the game the question was asked in, the game counts and decides; where
   * there is no game - the start screen, waiting for an opponent - there is nothing to lose and nothing is carried
   * into a later game: the stages are those of the chat, and at the last one the arbiter ends the conversation.
   */
  private Penalty penalise(Chat chat, Situation situation, Conduct conduct) {
    if (situation.game() != null) {
      final GameSession.ConductPenalty penalty = situation.game().penaliseConduct(situation.side(), conduct);
      return new Penalty(penalty.playerMessage(), penalty.opponentInfo(), penalty.gameLost(),
          penalty.gameLost() || penalty.conversationEnded());
    }
    final ConductLadder.Stage stage = chat.conduct().commit(conduct);
    if (stage == ConductLadder.Stage.LAST) {
      chat.endArbiterConversation();
    }
    return new Penalty(ConductLadder.wording(stage, conduct, false)
        + (conduct == Conduct.GROSS_REPORTABLE ? " " + ConductLadder.REPORTABLE : ""), null, false,
        stage == ConductLadder.Stage.LAST);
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
    synchronized (chat) {
      subscribers.put(chat, new WeakReference<>(conn));
      sendChatSnapshot(conn, chat);
    }
  }

  private void sendChatSnapshot(WebSocket conn, Chat chat) {
    final JsonObject msg = message("adviceSession");
    msg.addProperty("session", chat.key());
    msg.addProperty("maxQuestionChars", settings.maxQuestionChars());
    final JsonObject waiting = new JsonObject();
    final JsonObject conversations = new JsonObject();
    for (final Adviser adviser : Adviser.values()) {
      final JsonArray messages = new JsonArray();
      for (final AdviceChats.Message entry : chat.messages(adviser)) {
        final JsonObject item = new JsonObject();
        item.addProperty("from", entry.from().wireName());
        item.addProperty("text", entry.text());
        messages.add(item);
      }
      waiting.addProperty(adviser.wireName(), chat.isWaiting(adviser));
      conversations.add(adviser.wireName(), messages);
    }
    msg.add("waiting", waiting);
    msg.add("chats", conversations);
    send(conn, msg);
  }

  // ===== Who may ask, and when =====

  /**
   * @param refusal    why the adviser may not be asked now, or {@code null} when it may
   * @param grantedFor what a request made now is granted for; a question is taken while this stays equal
   * @param room       the room of the game in which the arbiter is asked, or {@code null} without a game
   * @param side       the player's side in that game, or {@code null}
   * @param game       the game the question belongs to - running or ended - or {@code null}
   * @param running    whether that game is running: then the opponent is told of the request and of a penalty
   * @param gameRecord what the board registered, for the arbiter in a game; {@code null} otherwise
   * @param pausedForCall the call the arbiter has stopped the clocks for, when the player it was against asks during
   *                      that pause (empty when its wording is not known); {@code null} otherwise
   */
  private record Situation(String refusal, Object grantedFor, GameRoom room, Side side, GameSession game,
      boolean running, String gameRecord, String pausedForCall) {

    boolean mayAsk() {
      return refusal == null;
    }

    static Situation anyTime() {
      return new Situation(null, ANY_TIME, null, null, null, false, null, null);
    }

    static Situation refused(String refusal) {
      return new Situation(refusal, null, null, null, null, false, null, null);
    }
  }

  /** A pause the arbiter made for a call: a request made in it holds while the clocks stay stopped for that call. */
  private record CallPause(GameSession game, long pauseId) {

    @Override
    public boolean equals(Object other) {
      return other instanceof CallPause pause && pause.game == game && pause.pauseId == pauseId;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(game) * 31 + Long.hashCode(pauseId);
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

  private Situation situationOf(WebSocket conn, Chat chat, Adviser adviser) {
    if (adviser == Adviser.APP) {
      return Situation.anyTime();
    }
    final GameRoom room = games.roomOf(conn);
    final Situation inGame = room == null ? null : situationInGame(conn, room);
    if (inGame != null) {
      return inGame;
    }
    final FinishedBoard finished = games.finishedBoardOf(conn);
    if (finished != null) {
      return afterGame(null, finished.game(), finished.side());
    }
    // No game: the start screen, or waiting for an opponent. General questions, at any time - unless the
    // arbiter has ended the conversation with this visitor.
    return chat.hasArbiterEndedConversation() ? Situation.refused(CONVERSATION_ENDED) : Situation.anyTime();
  }

  /** @return the situation of a player in their game, or {@code null} when the connection has no game yet */
  private Situation situationInGame(WebSocket conn, GameRoom room) {
    synchronized (room) {
      final Side side = room.getSide(conn);
      if (side == Side.NONE) {
        return null;
      }
      final GameSession game = room.getSession();
      // A clock that has run out is adjudicated first: asking never keeps a flag up.
      if (game.checkFlagFall().isPresent()) {
        games.announceIfEnded(room);
      }
      final GameState state = game.getState();
      if (state == GameState.WAITING_FOR_PLAYERS) {
        return null;
      }
      if (state == GameState.ENDED) {
        // After the game: at any time, with the record - unless the arbiter has ended the conversation.
        return afterGame(room, game, side);
      }
      if (game.getCallPausedAgainst() == side) {
        // The clocks are stopped for a call against this player: it may be explained now, at the board.
        final String call = game.getCallToExplain(side);
        return new Situation(null, new CallPause(game, game.getCallPauseId()), room, side, game, true,
            game.getRecord().toText(), call == null ? "" : call);
      }
      if (game.getHavingMove() != side || game.getClock().getRunningFor() != side) {
        return Situation.refused(ONLY_ON_YOUR_MOVE);
      }
      return new Situation(null, new Turn(game, game.getBoard().getPerformedMovesAsSan().size()), room, side, game,
          true, game.getRecord().toText(), null);
    }
  }

  private static Situation afterGame(GameRoom room, GameSession game, Side side) {
    return game.hasArbiterEndedConversation(side) ? Situation.refused(CONVERSATION_ENDED)
        : new Situation(null, game, room, side, game, false, game.getRecord().toText(), null);
  }

  // ===== Helpers =====

  private static String sideName(Side side) {
    return side == Side.WHITE ? "White" : "Black";
  }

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
