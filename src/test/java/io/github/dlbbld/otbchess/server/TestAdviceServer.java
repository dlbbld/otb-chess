// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;

import org.java_websocket.WebSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.otbchess.advice.AdviceSettings;
import io.github.dlbbld.otbchess.advice.AdviceSource;
import io.github.dlbbld.otbchess.advice.Adviser;
import io.github.dlbbld.otbchess.advice.NotConnectedAdvice;
import io.github.dlbbld.otbchess.game.GameSession;
import io.github.dlbbld.otbchess.server.message.MessageConverter;
import io.github.dlbbld.otbchess.server.model.GameRoom;

/**
 * Advice as the server grants and refuses it (E-006, cases G-01 to G-12 of docs/e-006-advice-test-cases.md): who may
 * ask and when is decided by the server, without an adviser being called.
 */
class TestAdviceServer {
  private static final Gson GSON = new Gson();

  /** The questions that reached the source of the answers. */
  private final List<AdviceSource.Question> asked = new CopyOnWriteArrayList<>();
  private final AdviceSource source = question -> {
    asked.add(question);
    return AdviceSource.Reply.of("Answer to: " + question.text());
  };
  /** Answers that are not obtained until the test says so. */
  private final Deque<Runnable> held = new ArrayDeque<>();

  private final List<GameWebSocketServer> servers = new ArrayList<>();
  private GameWebSocketServer server = server(AdviceSettings.on(), source, Runnable::run);
  /** The board as the player on move has it in front of them. */
  private Map<String, String> board;

  private GameWebSocketServer server(AdviceSettings settings, AdviceSource answers, Executor executor) {
    final var created = new GameWebSocketServer("127.0.0.1", 0, settings, answers, executor);
    servers.add(created);
    return created;
  }

  @AfterEach
  void shutdown() throws Exception {
    for (final GameWebSocketServer created : servers) {
      for (final String name : new String[] { "clockExecutor", "maintenance" }) {
        final var field = GameWebSocketServer.class.getDeclaredField(name);
        field.setAccessible(true);
        ((ExecutorService) field.get(created)).shutdownNow();
      }
    }
  }

  private static class Client {
    final List<JsonObject> messages = new CopyOnWriteArrayList<>();
    /** The key of the advice chat, as the page keeps it for the browser tab. */
    String session;
    final WebSocket socket = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(),
        new Class<?>[] { WebSocket.class }, (proxy, method, args) -> switch (method.getName()) {
          case "send" -> {
            final JsonObject message = JsonParser.parseString((String) args[0]).getAsJsonObject();
            messages.add(message);
            if (message.get("type").getAsString().equals("adviceSession")) {
              session = message.get("session").getAsString();
            }
            yield null;
          }
          case "isOpen" -> true;
          case "hashCode" -> System.identityHashCode(proxy);
          case "equals" -> proxy == args[0];
          default -> null;
        });

    long count(String type) {
      return messages.stream().filter(m -> m.get("type").getAsString().equals(type)).count();
    }

    JsonObject last(String type) {
      return messages.stream().filter(m -> m.get("type").getAsString().equals(type)).reduce((a, b) -> b)
          .orElseThrow(() -> new AssertionError("no " + type + " in " + types()));
    }

    JsonObject last() {
      return messages.get(messages.size() - 1);
    }

    List<String> types() {
      return messages.stream().map(m -> m.get("type").getAsString()).toList();
    }

    /** The conversation the server last sent for the chat, as "from: text". */
    List<String> chat(String adviser) {
      final List<String> lines = new ArrayList<>();
      for (final var entry : last("adviceSession").getAsJsonObject("chats").getAsJsonArray(adviser)) {
        lines.add(entry.getAsJsonObject().get("from").getAsString() + ": "
            + entry.getAsJsonObject().get("text").getAsString());
      }
      return lines;
    }
  }

  // ===== What the page sends =====

  private void advice(Client client, String type, String adviser, String text) {
    final JsonObject message = new JsonObject();
    message.addProperty("type", type);
    if (client.session != null) {
      message.addProperty("session", client.session);
    }
    if (adviser != null) {
      message.addProperty("adviser", adviser);
    }
    if (text != null) {
      message.addProperty("text", text);
    }
    server.onMessage(client.socket, message.toString());
  }

  private void open(Client client) {
    advice(client, "adviceOpen", null, null);
  }

  /** @return whether the request was granted */
  private boolean request(Client client, String adviser) {
    advice(client, "adviceRequest", adviser, null);
    return client.last("adviceRequestResult").get("granted").getAsBoolean();
  }

  private void ask(Client client, String adviser, String text) {
    advice(client, "adviceAsk", adviser, text);
  }

  private static void assertRefused(Client client, String reason, boolean closed) {
    final JsonObject last = client.last();
    assertEquals("adviceRefused", last.get("type").getAsString(), client.types().toString());
    assertEquals(reason, last.get("message").getAsString());
    assertEquals(closed, last.get("closed").getAsBoolean());
  }

  // ===== A game =====

  @SuppressWarnings("unchecked")
  private GameRoom room(String id) throws Exception {
    final var field = GameWebSocketServer.class.getDeclaredField("gameRooms");
    field.setAccessible(true);
    return ((Map<String, GameRoom>) field.get(server)).get(id);
  }

  private String create(Client white) {
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", "white");
    create.addProperty("initialTimeMs", 900000);
    create.addProperty("incrementMs", 10000);
    server.onMessage(white.socket, create.toString());
    return white.last("gameCreated").get("gameId").getAsString();
  }

  private String start(Client white, Client black) throws Exception {
    final String id = create(white);
    server.onMessage(black.socket, "{\"type\":\"joinGame\",\"gameId\":\"" + id + "\"}");
    room(id).stopClockTicker();
    board = MessageConverter.fromStaticPosition(room(id).getSession().getPositionBeforeTurn());
    return id;
  }

  private void drag(Client client, String piece, String from, String to) {
    board.put(from, "NONE");
    board.put(to, piece);
    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "DRAG_MOVE");
    event.addProperty("square", from);
    event.addProperty("targetSquare", to);
    event.addProperty("piece", piece);
    event.addProperty("displacedPiece", "NONE");
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    message.add("boardState", GSON.toJsonTree(board));
    server.onMessage(client.socket, message.toString());
  }

  private void clock(Client client) {
    final JsonObject message = new JsonObject();
    message.addProperty("type", "clockPress");
    message.add("boardState", GSON.toJsonTree(board));
    server.onMessage(client.socket, message.toString());
  }

  private void move(Client client, String piece, String from, String to) {
    drag(client, piece, from, to);
    clock(client);
  }

  // ===== G-01: the owner's switch =====

  @Test
  void adviceIsOffUnlessTheOwnerSwitchesItOn() {
    assertFalse(AdviceSettings.off().enabled());
    for (final String value : new String[] { "on", "ON", " true ", "yes", "1" }) {
      assertTrue(AdviceSettings.isOn(value), value);
    }
    for (final String value : new String[] { null, "", "off", "false", "0", "no", "enabled", "onn" }) {
      assertFalse(AdviceSettings.isOn(value), String.valueOf(value));
    }
    assertEquals("{\"enabled\":false,\"maxQuestionChars\":1000,\"idleMinutes\":30}", new String(
        OtbChessServer.adviceJson(AdviceSettings.off(), java.util.Optional.of("Anthropic")), StandardCharsets.UTF_8));
    assertEquals("{\"enabled\":true,\"maxQuestionChars\":1000,\"idleMinutes\":30}", new String(
        OtbChessServer.adviceJson(AdviceSettings.on(), java.util.Optional.empty()), StandardCharsets.UTF_8));
    // With an adviser connected the pages are told to whom the questions are sent, for the note to the visitor.
    assertEquals("{\"enabled\":true,\"maxQuestionChars\":1000,\"idleMinutes\":30,\"provider\":\"Anthropic\"}",
        new String(OtbChessServer.adviceJson(AdviceSettings.on(), java.util.Optional.of("Anthropic")),
            StandardCharsets.UTF_8));
    assertEquals(java.util.Optional.empty(), server.adviceProvider());
  }

  @Test
  void aRequestSentWhileAdviceIsOffIsRefused() {
    server = server(AdviceSettings.off(), source, Runnable::run);
    final var visitor = new Client();
    for (final String type : new String[] { "adviceOpen", "adviceRequest", "adviceAsk", "adviceDelete" }) {
      advice(visitor, type, "arbiter", "May I castle after my king was in check?");
      assertEquals("adviceUnavailable", visitor.last().get("type").getAsString());
      assertEquals("Advice is switched off.", visitor.last().get("message").getAsString());
    }
    assertEquals(4, visitor.messages.size());
    assertTrue(asked.isEmpty());
  }

  // ===== G-02: the start screen =====

  @Test
  void onTheStartScreenBothAdvisersCanBeRequestedAndAsked() {
    final var visitor = new Client();
    open(visitor);
    assertEquals(24, visitor.session.length());
    assertEquals(1000, visitor.last("adviceSession").get("maxQuestionChars").getAsInt());
    assertEquals(List.of(), visitor.chat("app"));
    assertEquals(List.of(), visitor.chat("arbiter"));

    assertTrue(request(visitor, "app"));
    ask(visitor, "app", "How do I flip the board?");
    assertEquals("Answer to: How do I flip the board?", visitor.last("adviceAnswer").get("text").getAsString());
    assertEquals("app", visitor.last("adviceAnswer").get("adviser").getAsString());

    assertTrue(request(visitor, "arbiter"));
    ask(visitor, "arbiter", "  What is the touch-move rule?  ");
    assertEquals("Answer to: What is the touch-move rule?", visitor.last("adviceAnswer").get("text").getAsString());

    assertEquals(List.of(Adviser.APP, Adviser.ARBITER), asked.stream().map(AdviceSource.Question::adviser).toList());
    // No game: the arbiter gets no record of one, and answers in general.
    assertTrue(asked.get(1).game().isEmpty());
    assertEquals(List.of(), asked.get(1).earlier());

    // The chat is kept for the browser tab and comes back with its key.
    open(visitor);
    assertEquals(List.of("player: How do I flip the board?", "adviser: Answer to: How do I flip the board?"),
        visitor.chat("app"));
    assertEquals(List.of("player: What is the touch-move rule?", "adviser: Answer to: What is the touch-move rule?"),
        visitor.chat("arbiter"));
  }

  @Test
  void theEarlierConversationGoesToTheAdviserWithTheNextQuestion() {
    final var visitor = new Client();
    open(visitor);
    request(visitor, "arbiter");
    ask(visitor, "arbiter", "What is castling?");
    ask(visitor, "arbiter", "And when is it not allowed?");
    assertEquals(List.of("What is castling?", "Answer to: What is castling?"),
        asked.get(1).earlier().stream().map(m -> m.text()).toList());
  }

  @Test
  void adviceMustBeRequestedBeforeItIsAsked() {
    final var visitor = new Client();
    open(visitor);
    ask(visitor, "app", "How do I flip the board?");
    assertRefused(visitor, "Please request advice before you ask.", true);
    ask(visitor, "arbiter", "What is the touch-move rule?");
    assertRefused(visitor, "Please request advice before you ask.", true);
    assertTrue(asked.isEmpty());

    // A request for one adviser is not a request for the other.
    assertTrue(request(visitor, "app"));
    ask(visitor, "arbiter", "What is the touch-move rule?");
    assertRefused(visitor, "Please request advice before you ask.", true);
    assertTrue(asked.isEmpty());
  }

  @Test
  void aPageWithoutAChatGetsOneWithItsFirstMessage() {
    final var visitor = new Client();
    visitor.session = "NOT-A-KEY-THE-SERVER-GAVE";
    advice(visitor, "adviceRequest", "app", null);
    // The new, empty chat first - the page then drops what it showed - and then the answer to the request.
    assertEquals(List.of("adviceSession", "adviceRequestResult"), visitor.types());
    assertNotEquals("NOT-A-KEY-THE-SERVER-GAVE", visitor.session);
    ask(visitor, "app", "How do I flip the board?");
    assertEquals(List.of("adviceSession", "adviceRequestResult", "adviceAnswer"), visitor.types());
  }

  @Test
  void twoVisitorsNeverSeeEachOthersChat() {
    final var first = new Client();
    final var second = new Client();
    open(first);
    open(second);
    assertNotEquals(first.session, second.session);
    request(first, "app");
    ask(first, "app", "How do I flip the board?");
    open(second);
    assertEquals(List.of(), second.chat("app"));
  }

  // ===== G-03, G-12: the player on move =====

  @Test
  void thePlayerOnMoveMayAskTheArbiterAndTheOpponentSeesTheRequest() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    final int before = black.messages.size();

    assertTrue(request(white, "arbiter"));
    // The opponent sees the raised hand, in the window for what the other player does.
    assertEquals(before + 1, black.messages.size());
    assertEquals("opponentInfo", black.last().get("type").getAsString());
    assertEquals("Your opponent has asked the arbiter for advice.", black.last().get("message").getAsString());

    ask(white, "arbiter", "May I castle after my king was in check?");
    assertEquals("Answer to: May I castle after my king was in check?",
        white.last("adviceAnswer").get("text").getAsString());
    // Nothing of the question or the answer reaches the opponent.
    assertEquals(before + 1, black.messages.size());
    // The arbiter is fully informed about the game.
    final String record = asked.get(0).game().orElseThrow().record();
    assertTrue(record.startsWith("RECORD OF THE GAME"), record);
    assertTrue(record.contains("Game: The game started. Time control 15+10 • Rapid."), record);
  }

  /** G-10: the text box stays open for a further question on the same move. */
  @Test
  void aFurtherQuestionOnTheSameMoveNeedsNoNewRequest() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    request(white, "arbiter");
    ask(white, "arbiter", "First question");
    ask(white, "arbiter", "Second question");
    assertEquals(2, white.count("adviceAnswer"));
    assertEquals(2, asked.size());
    // One request, one notice to the opponent.
    assertEquals(1, black.count("opponentInfo"));
  }

  // ===== G-04, G-07: the opponent's time =====

  @Test
  void thePlayerWhoIsNotOnMoveIsRefusedWithoutTheArbiterBeingAsked() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(black);
    final int before = white.messages.size();

    assertFalse(request(black, "arbiter"));
    assertEquals("You can only ask the arbiter while you have the move and your clock is running.",
        black.last("adviceRequestResult").get("message").getAsString());
    // Refused for the moment only: the page requests again on the player's move.
    assertTrue(black.last("adviceRequestResult").get("onYourMove").getAsBoolean());
    // A refused request shows nothing to the opponent.
    assertEquals(before, white.messages.size());

    // G-07: a question sent anyway, by other means than the page.
    ask(black, "arbiter", "What should I play?");
    assertRefused(black, "You can only ask the arbiter while you have the move and your clock is running.", true);
    assertTrue(asked.isEmpty());
    assertEquals(before, white.messages.size());
    // It never reached the arbiter, and it is not in the chat either.
    open(black);
    assertEquals(List.of(), black.chat("arbiter"));
  }

  /** G-11. */
  @Test
  void appAdviceDoesNotDependOnTheMoveOrTheClock() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(black);
    final int before = white.messages.size();
    assertTrue(request(black, "app"));
    ask(black, "app", "How do I claim a draw?");
    assertEquals("Answer to: How do I claim a draw?", black.last("adviceAnswer").get("text").getAsString());
    // The app adviser is told nothing of the game, and the opponent nothing of the request.
    assertTrue(asked.get(0).game().isEmpty());
    assertEquals(before, white.messages.size());
  }

  @Test
  void adviceMustBeRequestedAgainOnTheNextMove() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    assertTrue(request(white, "arbiter"));
    move(white, "WHITE_PAWN", "e2", "e4");

    // In the opponent's time the request of the last move opens nothing.
    ask(white, "arbiter", "Was that a good move?");
    assertRefused(white, "You can only ask the arbiter while you have the move and your clock is running.", true);

    move(black, "BLACK_PAWN", "e7", "e5");
    // On move again: the request of the move before does not hold for this one.
    ask(white, "arbiter", "May I ask now?");
    assertRefused(white, "Please request advice before you ask.", true);
    assertTrue(asked.isEmpty());

    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "May I ask now?");
    assertEquals(1, asked.size());
    assertEquals(2, black.count("opponentInfo"));
  }

  // ===== G-05: the clocks are stopped =====

  @Test
  void whileTheClocksAreStoppedForACallAgainstTheOpponentTheArbiterCannotBeAsked() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    open(white);
    // Black presses White's clock while it runs: the arbiter stops the clocks for a call against Black. White has
    // the move, but no clock runs.
    server.onMessage(black.socket, "{\"type\":\"opponentClockPressed\"}");
    assertEquals(Side.NONE, room(id).getSession().getClock().getRunningFor());
    assertEquals(Side.BLACK, room(id).getSession().getCallPausedAgainst());
    final int before = black.messages.size();

    assertFalse(request(white, "arbiter"));
    assertEquals("You can only ask the arbiter while you have the move and your clock is running.",
        white.last("adviceRequestResult").get("message").getAsString());
    assertTrue(white.last("adviceRequestResult").get("onYourMove").getAsBoolean());
    assertEquals(before, black.messages.size());
  }

  // ===== E-09: a call is explained in the pause it caused =====

  @Test
  void thePlayerACallWasAgainstMayAskInThePauseItCaused() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    // An illegal move: the arbiter stops the clocks until the position is restored.
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertEquals(Side.NONE, game.getClock().getRunningFor());
    assertEquals(Side.WHITE, game.getCallPausedAgainst());
    final int before = black.messages.size();

    assertTrue(request(white, "arbiter"));
    assertTrue(white.last("adviceRequestResult").get("pausedForCall").getAsBoolean());
    assertFalse(white.last("adviceRequestResult").has("onYourMove"));
    // The opponent sees the raised hand, as at the board.
    assertEquals(before + 1, black.messages.size());
    assertEquals("Your opponent has asked the arbiter for advice.", black.last().get("message").getAsString());

    // The opponent, whom the call was not against, cannot ask in the pause.
    assertFalse(request(black, "arbiter"));
    assertEquals("You can only ask the arbiter while you have the move and your clock is running.",
        black.last("adviceRequestResult").get("message").getAsString());

    // The arbiter is told that the clocks are stopped for this call, and which call it is.
    ask(white, "arbiter", "How do I castle?");
    assertEquals(1, asked.size());
    final String call = asked.get(0).game().orElseThrow().pausedForCall();
    assertEquals(game.getCallToExplain(Side.WHITE), call);
    assertTrue(call.contains("Illegal move"), call);
    assertTrue(asked.get(0).game().orElseThrow().running());
    // A further question in the same pause needs no new request.
    ask(white, "arbiter", "Why?");
    assertEquals(2, asked.size());

    // The pause ends: White restores the position and the clock runs again. The grant was for the pause only.
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertEquals(Side.WHITE, game.getCallPausedAgainst());
    assertTrue(game.resumeAfterRestorationDelay());
    assertEquals(Side.NONE, game.getCallPausedAgainst());
    ask(white, "arbiter", "And now?");
    assertRefused(white, "Please request advice before you ask.", true);
    assertEquals(2, asked.size());

    // On the move, with the clock running, the arbiter is asked as always, without the pause.
    assertTrue(request(white, "arbiter"));
    assertFalse(white.last("adviceRequestResult").has("pausedForCall"));
    ask(white, "arbiter", "And now?");
    assertEquals(3, asked.size());
    assertNull(asked.get(2).game().orElseThrow().pausedForCall());
  }

  @Test
  void aPlayerNotOnMoveMayAskInThePauseOfACallAgainstThemAndNotWhenTheClockRunsAgain() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(black);
    server.onMessage(black.socket, "{\"type\":\"opponentClockPressed\"}");

    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Why was the game paused?");
    assertEquals(1, asked.size());
    assertEquals(game.getCallToExplain(Side.BLACK), asked.get(0).game().orElseThrow().pausedForCall());

    // The arbiter restarts White's clock: it is White's time again, and Black's grant has ended with the pause.
    assertEquals(Side.WHITE, game.resumeAfterWrongClockPress());
    ask(black, "arbiter", "And now?");
    assertRefused(black, "You can only ask the arbiter while you have the move and your clock is running.", true);
    assertEquals(1, asked.size());
  }

  @Test
  void aNewCallMakesANewPause() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    move(white, "WHITE_KNIGHT", "g1", "g3");
    final long first = game.getCallPauseId();
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    assertEquals(Side.NONE, game.getCallPausedAgainst());

    board = MessageConverter.fromStaticPosition(game.getPositionBeforeTurn());
    move(white, "WHITE_KNIGHT", "b1", "b3");
    assertEquals(Side.WHITE, game.getCallPausedAgainst());
    assertEquals(first + 1, game.getCallPauseId());
  }

  // ===== G-08: the answer after the clock press =====

  @Test
  void anAnswerThatArrivesAfterTheClockPressIsStillSent() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    request(white, "arbiter");
    ask(white, "arbiter", "May I castle after my king was in check?");
    assertEquals(0, white.count("adviceAnswer"));

    // One question at a time.
    ask(white, "arbiter", "And another one?");
    assertRefused(white, "Please wait for the answer to your last question.", false);

    move(white, "WHITE_PAWN", "e2", "e4");
    held.remove().run();
    assertEquals("Answer to: May I castle after my king was in check?",
        white.last("adviceAnswer").get("text").getAsString());
    assertTrue(held.isEmpty());
  }

  @Test
  void aRestoredChatReceivesTheOutstandingReplyOnItsCurrentConnection() {
    server = server(AdviceSettings.on(), source, held::add);
    final var original = new Client();
    open(original);
    request(original, "app");
    ask(original, "app", "How do I resign?");
    final var restored = new Client();
    restored.session = original.session;
    open(restored);
    assertTrue(restored.last("adviceSession").getAsJsonObject("waiting").get("app").getAsBoolean());
    held.remove().run();
    assertEquals(1, restored.count("adviceAnswer"));
    assertEquals(0, original.count("adviceAnswer"));
  }

  @Test
  void aQuestionThatTimesOutInTheQueueNeverReachesTheProvider() throws Exception {
    server = server(new AdviceSettings(true, 1000, 60000, 50, 100), source, held::add);
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    ask(visitor, "app", "How do I resign?");
    final long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
    while (visitor.count("adviceAnswer") == 0 && System.nanoTime() < until) {
      Thread.sleep(10);
    }
    assertEquals(AdviceHandler.NO_ANSWER, visitor.last("adviceAnswer").get("text").getAsString());
    held.remove().run();
    assertTrue(asked.isEmpty());
    assertEquals(1, visitor.count("adviceAnswer"));
  }

  @Test
  void reloadingTheResultAuthenticatesAdviceWithoutGivingBackTheSeat() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final String token = room(id).getToken(io.github.dlbbld.ashlarchess.board.enums.Side.WHITE);
    server.onMessage(white.socket, "{\"type\":\"resign\"}");
    final var viewer = new Client();
    server.onMessage(viewer.socket, GSON.toJson(Map.of("type", "resume", "gameId", id, "token", token)));
    assertEquals(1, viewer.count("resumeEnded"));
    open(viewer);
    assertTrue(request(viewer, "arbiter"));
    ask(viewer, "arbiter", "Why did the game end?");
    final var game = asked.get(0).game().orElseThrow();
    assertFalse(game.running());
    assertEquals("White", game.askedBy());
    assertTrue(game.record().contains("White resigned"));
    assertTrue(request(viewer, "app"));
    server.onMessage(viewer.socket, "{\"type\":\"rematchOffer\"}");
    assertEquals(0, black.count("rematchOffered"));
  }

  /** G-09: asking never keeps a flag up. */
  @Test
  void aClockThatHasRunOutIsAdjudicatedBeforeARequestIsAnswered() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", "white");
    create.addProperty("initialTimeMs", 1);
    create.addProperty("incrementMs", 0);
    server.onMessage(white.socket, create.toString());
    final String id = white.last("gameCreated").get("gameId").getAsString();
    server.onMessage(black.socket, "{\"type\":\"joinGame\",\"gameId\":\"" + id + "\"}");
    room(id).stopClockTicker(); // nothing but the request looks at the clock
    Thread.sleep(20);
    open(white);

    advice(white, "adviceRequest", "arbiter", null);

    // White's time was up: the game is lost on time, and both players are told.
    assertEquals("FLAG_FALL", white.last("gameEnded").get("resultType").getAsString());
    assertEquals("black", black.last("gameEnded").get("winner").getAsString());
    // The request is then one after the game: granted, and not shown to the other player.
    assertTrue(white.last("adviceRequestResult").get("granted").getAsBoolean());
    assertEquals(0, black.count("opponentInfo"));
  }

  // ===== Before and after the game =====

  @Test
  void whileWaitingForAnOpponentTheArbiterAnswersInGeneral() {
    final var white = new Client();
    create(white);
    open(white);
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "What is the touch-move rule?");
    assertTrue(asked.get(0).game().isEmpty());
  }

  @Test
  void afterTheGameBothPlayersMayAskAndTheArbiterHasTheRecord() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    move(white, "WHITE_PAWN", "e2", "e4");
    server.onMessage(black.socket, "{\"type\":\"resign\"}");
    open(white);
    open(black);
    final int whiteBefore = white.messages.size();
    final int blackBefore = black.messages.size();

    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Why did I lose?");
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Was my first move in order?");

    assertEquals(2, asked.size());
    for (final AdviceSource.Question question : asked) {
      final String record = question.game().orElseThrow().record();
      assertTrue(record.contains("Move: White's move 1. e4 was accepted."), record);
      assertTrue(record.contains("Result: Black resigns. White wins the game. (1-0, White wins.)"), record);
    }
    // After the game the other player, who may have left, is not told of a request.
    assertEquals(List.of("adviceRequestResult", "adviceAnswer"),
        white.types().subList(whiteBefore, white.messages.size()));
    assertEquals(List.of("adviceRequestResult", "adviceAnswer"),
        black.types().subList(blackBefore, black.messages.size()));
  }

  // ===== The chat =====

  @Test
  void deletingAChatRemovesItFromTheServerAndLeavesTheOtherOne() {
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    ask(visitor, "app", "How do I flip the board?");
    request(visitor, "arbiter");
    ask(visitor, "arbiter", "What is the touch-move rule?");

    advice(visitor, "adviceDelete", "arbiter", null);
    assertEquals("adviceDeleted", visitor.last().get("type").getAsString());
    assertEquals("arbiter", visitor.last().get("adviser").getAsString());

    open(visitor);
    assertEquals(List.of(), visitor.chat("arbiter"));
    assertEquals(2, visitor.chat("app").size());
    // The arbiter is not handed a deleted conversation with the next question.
    ask(visitor, "arbiter", "What is castling?");
    assertEquals(List.of(), asked.get(2).earlier());
  }

  @Test
  void anAnswerOnItsWayDoesNotComeBackIntoADeletedChat() {
    server = server(AdviceSettings.on(), source, held::add);
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    ask(visitor, "app", "How do I flip the board?");
    advice(visitor, "adviceDelete", "app", null);
    held.remove().run();
    assertEquals(0, visitor.count("adviceAnswer"));
    open(visitor);
    assertEquals(List.of(), visitor.chat("app"));
    // The adviser is free again for the next question.
    ask(visitor, "app", "And how do I resign?");
    held.remove().run();
    assertEquals("Answer to: And how do I resign?", visitor.last("adviceAnswer").get("text").getAsString());
  }

  @Test
  void anEmptyOrTooLongQuestionIsNotTaken() {
    server = server(new AdviceSettings(true, 20, AdviceSettings.DEFAULT_IDLE_MS), source, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    assertEquals(20, visitor.last("adviceSession").get("maxQuestionChars").getAsInt());
    request(visitor, "app");
    ask(visitor, "app", "   ");
    assertRefused(visitor, "Please write your question.", false);
    ask(visitor, "app", "x".repeat(21));
    assertRefused(visitor, "Your question is too long: at most 20 characters.", false);
    assertTrue(asked.isEmpty());
    ask(visitor, "app", "x".repeat(20));
    assertEquals(1, asked.size());
  }

  @Test
  void aFailureOfTheAdviserIsAnsweredWithoutItsDetails() {
    server = server(AdviceSettings.on(), question -> {
      throw new IllegalStateException("could not answer: " + question.text());
    }, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    ask(visitor, "app", "How do I flip the board?");
    assertEquals("No answer could be obtained. Please ask again.",
        visitor.last("adviceAnswer").get("text").getAsString());
    // The adviser is free for the next question.
    ask(visitor, "app", "How do I flip the board?");
    assertEquals(2, visitor.count("adviceAnswer"));
  }

  /** What the server writes to its log (standard error) while {@code action} runs. */
  private static String logged(Runnable action) {
    final java.io.PrintStream err = System.err;
    final java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
    System.setErr(new java.io.PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      action.run();
    } finally {
      System.setErr(err);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }

  @Test
  void theLogNamesWhatWentWrongAndNeverTheQuestion() {
    server = server(AdviceSettings.on(), question -> {
      throw new IllegalStateException("could not answer: " + question.text());
    }, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");

    final String log = logged(() -> ask(visitor, "app", "How do I flip the board?"));

    // The owner finds the cause by its name - a rejected key, a timeout - not a wrapper around it.
    assertTrue(log.contains("[advice] no answer: java.lang.IllegalStateException"), log);
    assertFalse(log.contains("CompletionException"), log);
    assertFalse(log.contains("flip the board"), log);
  }

  @Test
  void anAnswerThatCannotBeDeliveredIsLoggedAndTheChatDoesNotStayWaiting() {
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    // The connection breaks in the middle of sending the answer.
    final var breaks = new java.util.concurrent.atomic.AtomicBoolean(true);
    final WebSocket broken = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(),
        new Class<?>[] { WebSocket.class }, (proxy, method, args) -> switch (method.getName()) {
          case "send" -> {
            if (breaks.get() && ((String) args[0]).contains("\"adviceAnswer\"")) {
              throw new IllegalStateException("the connection broke: " + args[0]);
            }
            yield method.invoke(visitor.socket, args);
          }
          case "isOpen" -> true;
          case "hashCode" -> System.identityHashCode(proxy);
          case "equals" -> proxy == args[0];
          default -> null;
        });
    final JsonObject reopen = new JsonObject();
    reopen.addProperty("type", "adviceOpen");
    reopen.addProperty("session", visitor.session);
    server.onMessage(broken, reopen.toString());
    final JsonObject question = new JsonObject();
    question.addProperty("type", "adviceAsk");
    question.addProperty("session", visitor.session);
    question.addProperty("adviser", "app");
    question.addProperty("text", "How do I flip the board?");

    final String log = logged(() -> server.onMessage(broken, question.toString()));

    assertTrue(log.contains("[advice] the answer could not be delivered: java.lang.IllegalStateException"), log);
    assertFalse(log.contains("flip the board"), log);
    // The chat is not left waiting: the next question is taken and answered.
    breaks.set(false);
    question.addProperty("text", "And back again?");
    server.onMessage(broken, question.toString());
    assertEquals("Answer to: And back again?", visitor.last("adviceAnswer").get("text").getAsString());
  }

  // ===== The owner's limits on the cost =====

  @Test
  void aChatHasALimitOfQuestionsThatDeletingDoesNotReset() {
    server = server(new AdviceSettings(true, 1000, AdviceSettings.DEFAULT_IDLE_MS, 2), source, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    assertTrue(request(visitor, "app"));
    ask(visitor, "app", "One?");
    assertTrue(request(visitor, "arbiter"));
    ask(visitor, "arbiter", "Two?");
    assertEquals(2, asked.size());

    // The limit counts both advisers together. No further request is granted ...
    assertFalse(request(visitor, "app"));
    assertEquals("This chat has reached its limit of 2 questions.",
        visitor.last("adviceRequestResult").get("message").getAsString());
    // ... a question on the request that still stands is not taken ...
    ask(visitor, "arbiter", "Three?");
    assertRefused(visitor, "This chat has reached its limit of 2 questions.", true);
    // ... and deleting the chat gives nothing back.
    advice(visitor, "adviceDelete", "app", null);
    advice(visitor, "adviceDelete", "arbiter", null);
    assertFalse(request(visitor, "app"));
    assertEquals(2, asked.size());

    // Another visitor has a chat of their own.
    final var other = new Client();
    open(other);
    assertTrue(request(other, "app"));
  }

  @Test
  void aQuestionThatWasRefusedDoesNotCountAgainstTheLimit() {
    server = server(new AdviceSettings(true, 1000, AdviceSettings.DEFAULT_IDLE_MS, 1), source, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    assertTrue(request(visitor, "app"));
    ask(visitor, "app", "   ");
    ask(visitor, "app", "x".repeat(1001));

    ask(visitor, "app", "One?");
    assertEquals("Answer to: One?", visitor.last("adviceAnswer").get("text").getAsString());
  }

  /** A source of answers that reports the daily limit as reached when the test says so. */
  private final class Limited implements AdviceSource {
    boolean closed;

    @Override
    public Reply answer(Question question) {
      return source.answer(question);
    }

    @Override
    public java.util.Optional<String> unavailable() {
      return closed ? java.util.Optional.of("Advice is closed for today.") : java.util.Optional.empty();
    }
  }

  @Test
  void whenTheDailyLimitIsReachedNobodyRaisesAHand() throws Exception {
    final Limited limited = new Limited();
    server = server(AdviceSettings.on(), limited, Runnable::run);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    limited.closed = true;
    final int before = black.messages.size();

    assertFalse(request(white, "arbiter"));
    assertEquals("Advice is closed for today.", white.last("adviceRequestResult").get("message").getAsString());
    // Not a refusal for the moment: the page does not request again on the next move.
    assertFalse(white.last("adviceRequestResult").has("onYourMove"));
    assertFalse(request(white, "app"));
    // The opponent is not told of a request that was not granted.
    assertEquals(before, black.messages.size());
    assertTrue(asked.isEmpty());
  }

  @Test
  void aQuestionAfterTheDailyLimitWasReachedIsNotPassedOn() {
    final Limited limited = new Limited();
    server = server(AdviceSettings.on(), limited, Runnable::run);
    final var visitor = new Client();
    open(visitor);
    assertTrue(request(visitor, "app"));
    ask(visitor, "app", "One?");

    limited.closed = true;
    ask(visitor, "app", "Two?");
    assertRefused(visitor, "Advice is closed for today.", true);
    assertEquals(1, asked.size());

    // The next day it opens again.
    limited.closed = false;
    assertTrue(request(visitor, "app"));
    ask(visitor, "app", "Two?");
    assertEquals(2, asked.size());
  }

  @Test
  void whoMayAskComesBeforeTheLimits() throws Exception {
    final Limited limited = new Limited();
    server = server(AdviceSettings.on(), limited, Runnable::run);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(black);
    limited.closed = true;

    // Not on move: the reason is the move, as always.
    assertFalse(request(black, "arbiter"));
    assertEquals("You can only ask the arbiter while you have the move and your clock is running.",
        black.last("adviceRequestResult").get("message").getAsString());
  }

  @Test
  void aMessageForAnUnknownAdviserIsMalformed() {
    final var visitor = new Client();
    open(visitor);
    advice(visitor, "adviceRequest", "coach", null);
    assertEquals("error", visitor.last().get("type").getAsString());
    advice(visitor, "adviceAsk", null, "What should I play?");
    assertEquals("error", visitor.last().get("type").getAsString());
    advice(visitor, "adviceSomethingElse", "app", null);
    assertEquals("error", visitor.last().get("type").getAsString());
    assertTrue(asked.isEmpty());
  }

  @Test
  void untilAdvisersAreConnectedTheStandInSaysSo() {
    server = server(AdviceSettings.on(), new NotConnectedAdvice(), Runnable::run);
    final var visitor = new Client();
    open(visitor);
    request(visitor, "app");
    ask(visitor, "app", "How do I flip the board?");
    assertEquals(NotConnectedAdvice.APP_ANSWER, visitor.last("adviceAnswer").get("text").getAsString());
    request(visitor, "arbiter");
    ask(visitor, "arbiter", "What is the touch-move rule?");
    assertEquals(NotConnectedAdvice.ARBITER_ANSWER, visitor.last("adviceAnswer").get("text").getAsString());
  }
}
