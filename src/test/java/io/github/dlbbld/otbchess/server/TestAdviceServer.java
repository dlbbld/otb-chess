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
import java.util.concurrent.atomic.AtomicLong;

import org.java_websocket.WebSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.otbchess.advice.AdviceChats;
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
    /** The browser tab's credential, sent with every advice message when set. */
    String tab;
    /** Whether the page shows that the opponent hears the arbiter now - as the page keeps it, from what it is sent. */
    boolean shared;
    /** Whether the connection is open. */
    boolean open = true;
    final WebSocket socket = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(),
        new Class<?>[] { WebSocket.class }, (proxy, method, args) -> switch (method.getName()) {
          case "send" -> {
            final JsonObject message = JsonParser.parseString((String) args[0]).getAsJsonObject();
            messages.add(message);
            switch (message.get("type").getAsString()) {
              case "adviceSession" -> {
                session = message.get("session").getAsString();
                shared = message.has("shared") && message.get("shared").getAsBoolean();
              }
              case "adviceAudience" -> shared = message.get("shared").getAsBoolean();
              case "adviceRequestResult" -> {
                if (message.get("granted").getAsBoolean() && message.get("adviser").getAsString().equals("arbiter")) {
                  shared = message.has("pausedForCall") && message.get("pausedForCall").getAsBoolean();
                }
              }
              case "adviceRefused" -> {
                if (message.has("shared") && message.get("shared").getAsBoolean()) {
                  shared = true;
                }
              }
              default -> {
                // nothing the page keeps
              }
            }
            yield null;
          }
          case "isOpen" -> open;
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
    advice(client, type, adviser, text, client.shared);
  }

  private void advice(Client client, String type, String adviser, String text, boolean shared) {
    final JsonObject message = new JsonObject();
    message.addProperty("type", type);
    if (client.session != null) {
      message.addProperty("session", client.session);
    }
    if (client.tab != null) {
      message.addProperty("tab", client.tab);
    }
    if ("adviceAsk".equals(type) && "arbiter".equals(adviser)) {
      // What the page showed when the question left (OtbAdvice.ask).
      message.addProperty("shared", shared);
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

  /** Asks as a page that showed the opponent as hearing, or not - whatever the page was told. */
  private void askExpecting(Client client, String adviser, String text, boolean shared) {
    advice(client, "adviceAsk", adviser, text, shared);
  }

  /** What the client was shown of the opponent's exchange with the arbiter, as "from who: text". */
  private static List<String> shown(Client client) {
    return client.messages.stream().filter(m -> m.get("type").getAsString().equals("adviceShown"))
        .map(m -> m.get("from").getAsString() + " " + m.get("who").getAsString() + ": " + m.get("text").getAsString())
        .toList();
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
    assertEquals(List.of("adviceSession", "adviceRequestResult", "adviceAsked", "adviceAnswer"), visitor.types());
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
  void thePlayerOnMoveMayAskTheArbiterAndTheOpponentLearnsNothing() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    final int before = black.messages.size();

    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "May I castle after my king was in check?");
    assertEquals("Answer to: May I castle after my king was in check?",
        white.last("adviceAnswer").get("text").getAsString());
    // The conversation is private: nothing of the request, the question or the answer reaches the opponent.
    assertEquals(before, black.messages.size(), black.types().toString());
    // The arbiter is fully informed about the game.
    final AdviceSource.Game game = asked.get(0).game().orElseThrow();
    assertTrue(game.record().startsWith("RECORD OF THE GAME"), game.record());
    assertTrue(game.record().contains("Game: The game started. Time control 15+10 • Rapid."), game.record());
    assertEquals("White", game.askedBy());
    assertEquals("White", game.clockRunsFor());
    assertFalse(game.paused());
  }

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
    assertEquals(0, black.count("opponentInfo"));
  }

  // ===== G-04, G-07: the opponent's time =====

  @Test
  void thePlayerWhoIsNotOnMoveMayAskInTheOpponentsTime() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    final int before = white.messages.size();

    assertTrue(request(black, "arbiter"));
    assertFalse(black.last("adviceRequestResult").has("pausedForCall"));
    ask(black, "arbiter", "May I castle after my king was in check?");
    assertEquals("Answer to: May I castle after my king was in check?",
        black.last("adviceAnswer").get("text").getAsString());
    // The arbiter knows whose time it is; the opponent, thinking, learns nothing.
    final AdviceSource.Game game = asked.get(0).game().orElseThrow();
    assertEquals("Black", game.askedBy());
    assertEquals("White", game.clockRunsFor());
    assertEquals(before, white.messages.size(), white.types().toString());
  }

  /** A question is still refused without a granted request, in either player's time. */
  @Test
  void aQuestionWithoutARequestIsRefusedInTheOpponentsTime() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(black);
    ask(black, "arbiter", "What should I play?");
    assertRefused(black, "Please request advice before you ask.", true);
    assertTrue(asked.isEmpty());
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
  void aGrantHoldsThroughTheMovesOfTheGame() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    assertTrue(request(white, "arbiter"));
    move(white, "WHITE_PAWN", "e2", "e4");

    // In the opponent's time the same grant holds.
    ask(white, "arbiter", "Was that a good move?");
    assertEquals("Answer to: Was that a good move?", white.last("adviceAnswer").get("text").getAsString());
    assertEquals("Black", asked.get(0).game().orElseThrow().clockRunsFor());

    move(black, "BLACK_PAWN", "e7", "e5");
    ask(white, "arbiter", "May I ask now?");
    assertEquals(2, asked.size());
    assertEquals(0, black.count("opponentInfo"));
  }

  // ===== G-05: the clocks are stopped =====

  @Test
  void whileTheClocksAreStoppedForACallEitherPlayerMayAskAboutIt() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    open(white);
    // Black presses White's clock while it runs: the arbiter stops the clocks for a call against Black.
    server.onMessage(black.socket, "{\"type\":\"opponentClockPressed\"}");
    assertEquals(Side.NONE, room(id).getSession().getClock().getRunningFor());
    assertEquals(Side.BLACK, room(id).getSession().getCallPausedAgainst());

    // White, whom the call was not against, may ask - about the call only, which the arbiter is told.
    assertTrue(request(white, "arbiter"));
    assertTrue(white.last("adviceRequestResult").get("pausedForCall").getAsBoolean());
    ask(white, "arbiter", "Why is the game paused?");
    final AdviceSource.Game game = asked.get(0).game().orElseThrow();
    assertEquals("White", game.askedBy());
    assertEquals("Black", game.callAgainst());
    assertNull(game.clockRunsFor());
    assertEquals(room(id).getSession().getCallToExplain(Side.BLACK), game.pausedForCall());
  }

  // ===== E-09: a call is explained in the pause it caused =====

  @Test
  void inThePauseOfACallBothPlayersSeeEachOthersExchangeWithTheArbiter() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    // A conversation from before the pause stays private.
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Before the pause");
    // An illegal move: the arbiter stops the clocks until the position is restored.
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertEquals(Side.WHITE, game.getCallPausedAgainst());
    final String call = game.getCallToExplain(Side.WHITE);
    assertTrue(call.contains("Illegal move"), call);
    final int blackBefore = black.messages.size();

    // The request shows nothing to the opponent; the question and the arbiter's reply are heard at the board.
    assertTrue(request(white, "arbiter"));
    assertTrue(white.last("adviceRequestResult").get("pausedForCall").getAsBoolean());
    assertEquals(blackBefore, black.messages.size());
    ask(white, "arbiter", "Why?");
    assertEquals(List.of("opponent White: Why?", "opponent-reply White: Answer to: Why?"), shown(black));
    final AdviceSource.Game asWhite = asked.get(1).game().orElseThrow();
    assertEquals("White", asWhite.askedBy());
    assertEquals("White", asWhite.callAgainst());
    assertEquals(call, asWhite.pausedForCall());

    // Black's page was told, without a new request, that White now hears what Black asks (review of 2026-12-22).
    assertTrue(black.last("adviceAudience").get("shared").getAsBoolean());
    assertTrue(black.shared);

    // Black asks in the same pause, with the same grant as before: White hears it, and the arbiter knows what it
    // told White.
    ask(black, "arbiter", "What happens to me?");
    final AdviceSource.Question asBlack = asked.get(2);
    assertEquals("Black", asBlack.game().orElseThrow().askedBy());
    assertEquals("White", asBlack.game().orElseThrow().callAgainst());
    assertEquals(List.of("PLAYER: Before the pause", "ADVISER: Answer to: Before the pause", "OPPONENT White: Why?",
        "OPPONENT_REPLY White: Answer to: Why?"), asBlack.earlier().stream()
            .map(m -> m.from() + (m.who() == null ? "" : " " + m.who()) + ": " + m.text()).toList());
    assertEquals(List.of("opponent Black: What happens to me?", "opponent-reply Black: Answer to: What happens to me?"),
        shown(white));

    // What was heard stays in each chat, for a reload; the private part of the other's chat never comes in.
    open(black);
    assertEquals(List.of("player: Before the pause", "adviser: Answer to: Before the pause", "opponent: Why?",
        "opponent-reply: Answer to: Why?", "player: What happens to me?", "adviser: Answer to: What happens to me?"),
        black.chat("arbiter"));
    assertEquals("White", black.last("adviceSession").getAsJsonObject("chats").getAsJsonArray("arbiter").get(2)
        .getAsJsonObject().get("who").getAsString());

    // The pause ends: White restores and the clock runs again. A question now is private again - no new request.
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    assertEquals(Side.NONE, game.getCallPausedAgainst());
    final long blackShown = black.count("adviceShown");
    ask(white, "arbiter", "How do I castle?");
    assertEquals("Answer to: How do I castle?", white.last("adviceAnswer").get("text").getAsString());
    assertFalse(asked.get(3).game().orElseThrow().paused());
    assertEquals(blackShown, black.count("adviceShown"));
    // Out of the pause the arbiter is given nothing of what Black asked in it - White's own exchange only.
    assertTrue(asked.get(3).earlier().stream().noneMatch(AdviceChats.Message::ofOpponent),
        asked.get(3).earlier().toString());
    assertTrue(asked.get(3).earlier().stream().anyMatch(m -> m.text().equals("Why?")));
  }

  @Test
  void aReplyToAQuestionOfThePauseIsShownAlsoAfterTheClocksRestart() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    // Asked while White's clock runs: private, also when its reply comes during a later pause.
    ask(black, "arbiter", "Private question");
    move(white, "WHITE_KNIGHT", "g1", "g3");
    held.remove().run();
    assertEquals(List.of(), shown(white));

    // Asked during the pause; the reply comes after the restart and is still shown.
    request(white, "arbiter");
    ask(white, "arbiter", "Why?");
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    held.remove().run();
    assertEquals(List.of("opponent White: Why?", "opponent-reply White: Answer to: Why?"), shown(black));
  }

  @Test
  void aPlayerNotOnMoveMayAskInThePauseOfACallAgainstThemAndAfterIt() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    server.onMessage(black.socket, "{\"type\":\"opponentClockPressed\"}");

    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Why was the game paused?");
    assertEquals(game.getCallToExplain(Side.BLACK), asked.get(0).game().orElseThrow().pausedForCall());
    assertEquals(2, white.count("adviceShown"));

    // The arbiter restarts White's clock: in White's time Black may still ask, privately.
    assertEquals(Side.WHITE, game.resumeAfterWrongClockPress());
    ask(black, "arbiter", "And now?");
    assertEquals("Answer to: And now?", black.last("adviceAnswer").get("text").getAsString());
    assertEquals("White", asked.get(1).game().orElseThrow().clockRunsFor());
    assertEquals(2, white.count("adviceShown"));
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
    assertTrue(game.getCallPauseId() > first);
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
    assertEquals(List.of("adviceRequestResult", "adviceAsked", "adviceAnswer"),
        white.types().subList(whiteBefore, white.messages.size()));
    assertEquals(List.of("adviceRequestResult", "adviceAsked", "adviceAnswer"),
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
  void inTheOpponentsTimeTheLimitIsTheReason() throws Exception {
    final Limited limited = new Limited();
    server = server(AdviceSettings.on(), limited, Runnable::run);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(black);
    limited.closed = true;

    // Not on move, and the arbiter may be asked: what refuses the request is the limit.
    assertFalse(request(black, "arbiter"));
    assertEquals("Advice is closed for today.", black.last("adviceRequestResult").get("message").getAsString());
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

  // ===== Review of 2026-12-22 =====

  private AdviceHandler handler() throws Exception {
    final var field = GameWebSocketServer.class.getDeclaredField("advice");
    field.setAccessible(true);
    return (AdviceHandler) field.get(server);
  }

  /** The chats of the server on a clock of the test's. */
  private AtomicLong chatClock() throws Exception {
    final AtomicLong now = new AtomicLong(1_000_000);
    final var field = AdviceHandler.class.getDeclaredField("chats");
    field.setAccessible(true);
    field.set(handler(), new AdviceChats(now::get, AdviceChats.MAX_CHATS));
    return now;
  }

  /** A tick of the room's clock, as the ticker gives it every second. */
  private void tick(String id) throws Exception {
    final var method = GameWebSocketServer.class.getDeclaredMethod("tickClock", GameRoom.class);
    method.setAccessible(true);
    method.invoke(server, room(id));
  }

  /** Finding 1: Black writes in private, White's illegal move stops the clocks before the question arrives. */
  @Test
  void aQuestionSentInPrivateThatArrivesInAPauseIsReturnedUnsent() throws Exception {
    server = server(new AdviceSettings(true, 1000, AdviceSettings.DEFAULT_IDLE_MS, 1), source, Runnable::run);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    move(white, "WHITE_KNIGHT", "g1", "g3");

    // The page had not yet shown the pause when the question left.
    askExpecting(black, "arbiter", "Sensitive question", false);
    assertRefused(black, AdviceHandler.NOW_SHARED, false);
    assertTrue(black.last().get("shared").getAsBoolean());
    assertEquals(List.of(), shown(white));
    assertEquals(List.of(), asked);
    assertEquals(0, black.count("adviceAsked"));

    // Sent again, at the board: no new request, and the refusal did not use up the limit of one question.
    askExpecting(black, "arbiter", "Sensitive question", true);
    assertEquals("Answer to: Sensitive question", black.last("adviceAnswer").get("text").getAsString());
    assertEquals(List.of("opponent Black: Sensitive question", "opponent-reply Black: Answer to: Sensitive question"),
        shown(white));
  }

  /** Finding 1: both pages are told when the arbiter is heard and when it is private again. */
  @Test
  void bothPlayersAreToldWhenTheClocksStopForACallAndWhenTheyStartAgain() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    assertEquals(0, white.count("adviceAudience"));
    assertEquals(0, black.count("adviceAudience"));

    move(white, "WHITE_KNIGHT", "g1", "g3");
    for (final Client client : List.of(white, black)) {
      assertEquals(1, client.count("adviceAudience"));
      assertTrue(client.last("adviceAudience").get("shared").getAsBoolean());
    }
    // Nothing new while the same pause lasts.
    server.onMessage(white.socket, "{\"type\":\"keepalive\"}");
    tick(id);
    assertEquals(1, black.count("adviceAudience"));
    // A reload in the pause is told so.
    open(black);
    assertTrue(black.last("adviceSession").get("shared").getAsBoolean());

    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    tick(id);
    for (final Client client : List.of(white, black)) {
      assertEquals(2, client.count("adviceAudience"));
      assertFalse(client.last("adviceAudience").get("shared").getAsBoolean());
    }
    open(black);
    assertFalse(black.last("adviceSession").get("shared").getAsBoolean());

    // A new call: heard again.
    board = MessageConverter.fromStaticPosition(game.getPositionBeforeTurn());
    move(white, "WHITE_KNIGHT", "b1", "b3");
    assertTrue(black.last("adviceAudience").get("shared").getAsBoolean());
    assertEquals(3, black.count("adviceAudience"));
  }

  /** Finding 1: a question the page sent as heard, after the pause has ended, stays private; App advice is never heard. */
  @Test
  void aQuestionExpectedToBeHeardAfterThePauseEndedStaysPrivate() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    assertTrue(request(black, "app"));
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertTrue(black.shared);
    askExpecting(black, "app", "How do I resign?", false);
    assertEquals("Answer to: How do I resign?", black.last("adviceAnswer").get("text").getAsString());
    assertEquals(List.of(), shown(white));

    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    askExpecting(black, "arbiter", "x", true);
    assertEquals("Answer to: x", black.last("adviceAnswer").get("text").getAsString());
    assertEquals(List.of(), shown(white));
  }

  /** Finding 2: the review's journey - both chats expired with the sockets open, then a question in a pause. */
  @Test
  void aPauseExchangeAfterBothChatsExpiredIsKeptInAFreshChatOfTheOpponent() throws Exception {
    final AtomicLong now = chatClock();
    final var white = new Client();
    final var black = new Client();
    white.tab = "white-tab";
    black.tab = "black-tab";
    start(white, black);
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Before the expiry");
    move(white, "WHITE_KNIGHT", "g1", "g3");

    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS);
    handler().purgeIdleChats();
    assertEquals(0, handler().chatCount());
    final String oldKey = black.session;
    final int blackBefore = black.messages.size();

    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    // Black's page is given its new, empty chat first, then the exchange.
    final List<String> since = black.types().subList(blackBefore, black.messages.size());
    assertEquals(List.of("adviceSession", "adviceShown", "adviceShown"), since);
    assertNotEquals(oldKey, black.session);
    assertEquals(List.of(), black.chat("arbiter"));
    assertEquals(List.of("opponent White: Why?", "opponent-reply White: Answer to: Why?"), shown(black));

    // A reload keeps the exchange, and nothing from before the expiry.
    open(black);
    assertEquals(List.of("opponent: Why?", "opponent-reply: Answer to: Why?"), black.chat("arbiter"));
    open(white);
    assertEquals(List.of("player: Why?", "adviser: Answer to: Why?"), white.chat("arbiter"));
    assertEquals(2, handler().chatCount());
  }

  /** Finding 2: an expired chat holds nothing of its history while its connection is still open. */
  @Test
  void anExpiredChatKeepsNoHistoryWhileItsConnectionIsOpen() throws Exception {
    final AtomicLong now = chatClock();
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Private");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS);
    handler().purgeIdleChats();
    final var field = AdviceHandler.class.getDeclaredField("chatOfConnection");
    field.setAccessible(true);
    @SuppressWarnings("unchecked")
    final var map = (Map<WebSocket, AdviceChats.Chat>) field.get(handler());
    assertEquals(List.of(), map.get(black.socket).messages(Adviser.ARBITER));
  }

  /** Finding 2: being shown the opponent's exchange counts as use of the chat. */
  @Test
  void beingShownTheOpponentsExchangeKeepsTheChatInUse() throws Exception {
    final AtomicLong now = chatClock();
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Mine");
    final String blackKey = black.session;
    move(white, "WHITE_KNIGHT", "g1", "g3");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS - 60_000);
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS - 60_000);
    handler().purgeIdleChats();
    open(black);
    assertEquals(blackKey, black.session);
    assertEquals(List.of("player: Mine", "adviser: Answer to: Mine", "opponent: Why?", "opponent-reply: Answer to: Why?"),
        black.chat("arbiter"));
  }

  /** Finding 2: no chat is made for an opponent whose connection is closed. */
  @Test
  void noChatIsCreatedForAnOpponentWhoseConnectionIsClosed() throws Exception {
    final AtomicLong now = chatClock();
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS);
    handler().purgeIdleChats();
    black.open = false;
    final int blackBefore = black.messages.size();
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    assertEquals(blackBefore, black.messages.size());
    assertEquals(1, handler().chatCount());
  }

  /** Finding 3: the review's journey - held reply, restore, resign, rematch with the colours swapped, then the reply. */
  @Test
  void aDelayedReplyOfThePauseReachesTheOriginalOpponentAfterARematch() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    assertEquals(List.of("opponent White: Why?"), shown(black));
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    server.onMessage(white.socket, "{\"type\":\"resign\"}");
    server.onMessage(white.socket, "{\"type\":\"rematchOffer\"}");
    server.onMessage(black.socket, "{\"type\":\"rematchOffer\"}");
    room(id).stopClockTicker();
    assertEquals(Side.BLACK, room(id).getSide(white.socket));

    held.remove().run();
    assertEquals(List.of("opponent White: Why?", "opponent-reply White: Answer to: Why?"), shown(black));
    assertEquals(List.of(), shown(white));
    assertEquals("Answer to: Why?", white.last("adviceAnswer").get("text").getAsString());
    open(black);
    assertEquals(List.of("opponent: Why?", "opponent-reply: Answer to: Why?"), black.chat("arbiter"));
    open(white);
    assertEquals(List.of("player: Why?", "adviser: Answer to: Why?"), white.chat("arbiter"));
  }

  /** Finding 3: the opponent reloads before the reply arrives; the reply is kept in their chat. */
  @Test
  void aDelayedReplyOfThePauseIsKeptWhenTheOpponentReconnectsBeforeItArrives() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    final var black2 = new Client();
    black2.session = black.session;
    server.onMessage(black2.socket,
        GSON.toJson(Map.of("type", "resume", "gameId", id, "token", room(id).getToken(Side.BLACK))));
    final long blackShown = black.count("adviceShown");
    black.open = false; // the connection the page had before is gone

    held.remove().run();
    assertEquals(blackShown, black.count("adviceShown"));
    assertEquals(0, black2.count("adviceShown"));
    open(black2);
    assertEquals(List.of("opponent: Why?", "opponent-reply: Answer to: Why?"), black2.chat("arbiter"));
  }

  /** Finding 3: a reply on its way does not come back into the opponent's deleted chat. */
  @Test
  void aDelayedReplyOfThePauseDoesNotComeBackIntoTheOpponentsDeletedChat() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    advice(black, "adviceDelete", "arbiter", null);
    held.remove().run();
    assertEquals(List.of("opponent White: Why?"), shown(black));
    assertEquals("Answer to: Why?", white.last("adviceAnswer").get("text").getAsString());
    open(black);
    assertEquals(List.of(), black.chat("arbiter"));
  }

  /** Finding 4: two calls in one game - the arbiter is given the opponent's exchange of the current pause only. */
  @Test
  void twoCallsInOneGameGiveTheArbiterOnlyTheCurrentPause() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession game = room(id).getSession();
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    final long first = game.getCallPauseId();
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "What happens to me?");
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(game.resumeAfterRestorationDelay());
    tick(id);

    board = MessageConverter.fromStaticPosition(game.getPositionBeforeTurn());
    move(white, "WHITE_KNIGHT", "b1", "b3");
    assertNotEquals(first, game.getCallPauseId());
    ask(white, "arbiter", "Why again?");
    assertEquals(List.of("PLAYER: Why?", "ADVISER: Answer to: Why?"), context(asked.get(asked.size() - 1)));
    ask(black, "arbiter", "And now?");
    final List<String> blackContext = context(asked.get(asked.size() - 1));
    assertEquals(List.of("OPPONENT White: Why again?", "OPPONENT_REPLY White: Answer to: Why again?"),
        blackContext.stream().filter(line -> line.startsWith("OPPONENT")).toList());
    // The board still shows every exchange heard.
    open(black);
    assertEquals(4, black.chat("arbiter").stream().filter(line -> line.startsWith("opponent")).count());
  }

  /** Finding 4: after a rematch with the colours swapped, nothing of the former game's pause is given. */
  @Test
  void afterARematchTheOpponentsExchangeOfTheFormerGameIsNotGiven() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final GameSession first = room(id).getSession();
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    final long firstPause = first.getCallPauseId();
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    server.onMessage(white.socket, "{\"type\":\"restorePosition\"}");
    assertTrue(first.resumeAfterRestorationDelay());
    server.onMessage(black.socket, "{\"type\":\"resign\"}");
    server.onMessage(white.socket, "{\"type\":\"rematchOffer\"}");
    server.onMessage(black.socket, "{\"type\":\"rematchOffer\"}");
    room(id).stopClockTicker();
    final GameSession second = room(id).getSession();
    board = MessageConverter.fromStaticPosition(second.getPositionBeforeTurn());

    // The former Black is White now, and makes the illegal move.
    move(black, "WHITE_KNIGHT", "g1", "g3");
    assertNotEquals(firstPause, second.getCallPauseId());
    assertTrue(request(black, "arbiter"));
    ask(black, "arbiter", "Why?");
    final AdviceSource.Question asNewWhite = asked.get(asked.size() - 1);
    assertEquals("White", asNewWhite.game().orElseThrow().askedBy());
    assertTrue(asNewWhite.earlier().stream().noneMatch(AdviceChats.Message::ofOpponent),
        asNewWhite.earlier().toString());
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "And me?");
    final List<String> asNewBlack = context(asked.get(asked.size() - 1));
    assertEquals(List.of("OPPONENT White: Why?", "OPPONENT_REPLY White: Answer to: Why?"),
        asNewBlack.stream().filter(line -> line.startsWith("OPPONENT")).toList());
    assertTrue(asNewBlack.contains("PLAYER: Why?"));
  }

  private static List<String> context(AdviceSource.Question question) {
    return question.earlier().stream()
        .map(m -> m.from() + (m.who() == null ? "" : " " + m.who()) + ": " + m.text()).toList();
  }

  /** Finding 5: both players ask in one pause with both answers held; each chat keeps the server's order. */
  @Test
  void whenBothPlayersAskInAPauseEachChatKeepsTheOrderAndStaysWaiting() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertTrue(request(white, "arbiter"));
    assertTrue(request(black, "arbiter"));
    ask(white, "arbiter", "A");
    ask(black, "arbiter", "B");
    assertEquals(2, held.size());
    assertTrue(white.types().lastIndexOf("adviceAsked") < white.types().lastIndexOf("adviceShown"));
    assertTrue(black.types().lastIndexOf("adviceShown") < black.types().lastIndexOf("adviceAsked"));
    assertEquals("A", white.last("adviceAsked").get("text").getAsString());

    open(white);
    assertEquals(List.of("player: A", "opponent: B"), white.chat("arbiter"));
    assertTrue(white.last("adviceSession").getAsJsonObject("waiting").get("arbiter").getAsBoolean());
    open(black);
    assertEquals(List.of("opponent: A", "player: B"), black.chat("arbiter"));
    assertTrue(black.last("adviceSession").getAsJsonObject("waiting").get("arbiter").getAsBoolean());
    final long whiteAsked = white.count("adviceAsked");
    ask(white, "arbiter", "A again");
    assertRefused(white, AdviceHandler.WAIT_FOR_ANSWER, false);
    assertEquals(whiteAsked, white.count("adviceAsked"));

    held.remove().run();
    held.remove().run();
    open(white);
    assertEquals(List.of("player: A", "opponent: B", "adviser: Answer to: A", "opponent-reply: Answer to: B"),
        white.chat("arbiter"));
    assertFalse(white.last("adviceSession").getAsJsonObject("waiting").get("arbiter").getAsBoolean());
    open(black);
    assertEquals(List.of("opponent: A", "player: B", "opponent-reply: Answer to: A", "adviser: Answer to: B"),
        black.chat("arbiter"));
  }

  /** Finding 6: the opponent asks in the pause while the player uses App advice; it grants the player nothing. */
  @Test
  void aPauseExchangeGoesToTheArbiterChatWhileAppAdviceIsInUseAndGrantsNothing() throws Exception {
    server = server(AdviceSettings.on(), source, held::add);
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    open(white);
    open(black);
    // Black has the arbiter granted from before, and is now in App advice.
    assertTrue(request(black, "arbiter"));
    assertTrue(request(black, "app"));
    ask(black, "app", "How do I flip the board?");
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertEquals(Side.WHITE, room(id).getSession().getCallPausedAgainst());
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    assertEquals(List.of("opponent White: Why?"), shown(black));
    assertEquals("arbiter", black.last("adviceShown").get("adviser").getAsString());
    held.removeLast().run();
    assertEquals(List.of("opponent White: Why?", "opponent-reply White: Answer to: Why?"), shown(black));
    held.remove().run();
    assertEquals("app", black.last("adviceAnswer").get("adviser").getAsString());

    open(black);
    assertEquals(List.of("opponent: Why?", "opponent-reply: Answer to: Why?"), black.chat("arbiter"));
    assertEquals(List.of("player: How do I flip the board?", "adviser: Answer to: How do I flip the board?"),
        black.chat("app"));
    // On the server the grant from before stands, as Q25 has it: that the page shows the exchange without a text box
    // is the page's doing (G-16 in advice.spec.ts). A visitor who never requested the arbiter is granted nothing.
    ask(black, "arbiter", "Is my clock running?");
    held.remove().run();
    assertEquals("Answer to: Is my clock running?", black.last("adviceAnswer").get("text").getAsString());
    final var visitor = new Client();
    open(visitor);
    ask(visitor, "arbiter", "Is my clock running?");
    assertRefused(visitor, AdviceHandler.REQUEST_FIRST, true);
  }

  /** Review of the fixes: the opponent's page has reconnected and not yet opened its chat - the chat of their seat. */
  @Test
  void aPauseExchangeReachesTheChatOfTheSeatWhileTheOpponentsNewConnectionHasNotOpenedIt() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    open(white);
    open(black);
    move(white, "WHITE_KNIGHT", "g1", "g3");
    final var black2 = new Client();
    black2.session = black.session;
    server.onMessage(black2.socket,
        GSON.toJson(Map.of("type", "resume", "gameId", id, "token", room(id).getToken(Side.BLACK))));
    black.open = false;
    assertTrue(request(white, "arbiter"));
    ask(white, "arbiter", "Why?");
    open(black2);
    assertEquals(List.of("opponent: Why?", "opponent-reply: Answer to: Why?"), black2.chat("arbiter"));
  }
}
