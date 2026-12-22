// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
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
import io.github.dlbbld.otbchess.advice.NotConnectedAdvice;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.server.message.MessageConverter;
import io.github.dlbbld.otbchess.server.model.GameRoom;

/**
 * The arbiter's penalties as both players are sent them (E-006, A-013): cases L-01 to L-15 and R-01 to R-09 of
 * docs/e-006-advice-test-cases.md. The verdict is given by the stand-in, by a marker at the start of the message;
 * the counting, the consequence and who is told what are the server's.
 */
class TestAdviceConductServer {
  private static final Gson GSON = new Gson();

  private static final String NOTICE = "This was an offense. Your next offense will get a warning.";
  private static final String WARNING = "Warning. Your next offense will lose the game.";
  private static final String OPPONENT_NOTICE = "The arbiter told your opponent that their language was an offense.";
  private static final String OPPONENT_WARNING = "Your opponent received a warning for offensive behaviour.";
  private static final String ENDED = "The arbiter has ended the conversation. Offensive behaviour.";
  private static final String REFUSED = "The arbiter has ended the conversation with you.";

  /** Answers that are not obtained until the test says so. */
  private final Deque<Runnable> held = new ArrayDeque<>();
  private final List<GameWebSocketServer> servers = new ArrayList<>();
  private GameWebSocketServer server = server(Runnable::run);
  /** The board as the player on move has it in front of them. */
  private Map<String, String> board;

  private GameWebSocketServer server(Executor executor) {
    final var created = new GameWebSocketServer("127.0.0.1", 0, AdviceSettings.on(), new NotConnectedAdvice(true),
        executor);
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
    /** Whether the page shows that the opponent hears the arbiter now, from what it is sent (as OtbAdvice keeps it). */
    boolean shared;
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
                if (message.get("granted").getAsBoolean()) {
                  shared = message.has("pausedForCall") && message.get("pausedForCall").getAsBoolean();
                }
              }
              default -> {
                // nothing the page keeps
              }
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

    List<String> typesSince(int from) {
      return types().subList(from, messages.size());
    }

    /** What the opponent was told, in order. */
    List<String> infos() {
      return messages.stream().filter(m -> m.get("type").getAsString().equals("opponentInfo"))
          .map(m -> m.get("message").getAsString()).toList();
    }

    /** The conversation with the arbiter the server last sent for the chat, as "from: text". */
    List<String> chat() {
      final List<String> lines = new ArrayList<>();
      for (final var entry : last("adviceSession").getAsJsonObject("chats").getAsJsonArray("arbiter")) {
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
    if ("adviceAsk".equals(type) && "arbiter".equals(adviser)) {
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

  private boolean request(Client client) {
    advice(client, "adviceRequest", "arbiter", null);
    return client.last("adviceRequestResult").get("granted").getAsBoolean();
  }

  /** Requests the arbiter's advice and writes to the arbiter. @return what came back */
  private JsonObject say(Client client, String text) {
    assertTrue(request(client), "request refused: " + client.last("adviceRequestResult"));
    final long answers = client.count("adviceAnswer");
    advice(client, "adviceAsk", "arbiter", text);
    assertEquals(answers + 1, client.count("adviceAnswer"), client.types().toString());
    return client.last("adviceAnswer");
  }

  private static String penalty(JsonObject answer) {
    return answer.has("penalty") ? answer.get("penalty").getAsString() : null;
  }

  private static String text(JsonObject answer) {
    return answer.has("text") ? answer.get("text").getAsString() : null;
  }

  // ===== A game =====

  @SuppressWarnings("unchecked")
  private GameRoom room(String id) throws Exception {
    final var field = GameWebSocketServer.class.getDeclaredField("gameRooms");
    field.setAccessible(true);
    return ((Map<String, GameRoom>) field.get(server)).get(id);
  }

  private String start(Client white, Client black, long initialTimeMs, String fen) throws Exception {
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", "white");
    create.addProperty("initialTimeMs", initialTimeMs);
    create.addProperty("incrementMs", 0);
    if (fen != null) {
      create.addProperty("fen", fen);
    }
    server.onMessage(white.socket, create.toString());
    final String id = white.last("gameCreated").get("gameId").getAsString();
    server.onMessage(black.socket, "{\"type\":\"joinGame\",\"gameId\":\"" + id + "\"}");
    room(id).stopClockTicker();
    board = MessageConverter.fromStaticPosition(room(id).getSession().getPositionBeforeTurn());
    advice(white, "adviceOpen", null, null);
    advice(black, "adviceOpen", null, null);
    return id;
  }

  private String start(Client white, Client black) throws Exception {
    return start(white, black, 900000, null);
  }

  private void move(Client client, String piece, String from, String to) {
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
    final JsonObject press = new JsonObject();
    press.addProperty("type", "clockPress");
    press.add("boardState", GSON.toJsonTree(board));
    server.onMessage(client.socket, press.toString());
  }

  // ===== L-01, L-02, L-03, L-11, R-01 =====

  @Test
  void threeOffensesAreToldToBothPlayersAndTheThirdLosesTheGame() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);

    // The first: the notice, and the question is still answered (Q8).
    final JsonObject first = say(white, "[conduct:moderate] Is en passant forced, you moron?");
    assertEquals(NOTICE, penalty(first));
    assertEquals(NotConnectedAdvice.ARBITER_ANSWER, text(first));
    assertFalse(first.get("closed").getAsBoolean());
    // The opponent is told what the arbiter did - not what the player wrote.
    assertEquals(List.of(OPPONENT_NOTICE), black.infos());

    // The second: the warning. The request still holds.
    advice(white, "adviceAsk", "arbiter", "[conduct:moderate] You are useless.");
    assertEquals(WARNING, penalty(white.last("adviceAnswer")));
    assertEquals(List.of(OPPONENT_NOTICE, OPPONENT_WARNING), black.infos());
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());

    // The third: the game is lost at once.
    final int whiteBefore = white.messages.size();
    final int blackBefore = black.messages.size();
    advice(white, "adviceAsk", "arbiter", "[conduct:moderate] And what is castling, idiot?");
    final JsonObject lost = white.last("adviceAnswer");
    assertEquals("White loses the game. Offensive behaviour.", penalty(lost));
    assertEquals(null, text(lost)); // nothing more is answered
    assertTrue(lost.get("closed").getAsBoolean());
    // The offender reads the penalty in the chat, then both get the final clocks and the result.
    assertEquals(List.of("adviceAsked", "adviceAnswer", "clockUpdate", "gameEnded"), white.typesSince(whiteBefore));
    assertEquals(List.of("clockUpdate", "gameEnded"), black.typesSince(blackBefore));
    for (final Client client : new Client[] { white, black }) {
      final JsonObject ended = client.last("gameEnded");
      assertEquals("OFFENSIVE_BEHAVIOUR_GAME_LOST", ended.get("resultType").getAsString());
      assertEquals("black", ended.get("winner").getAsString());
      assertEquals("white", ended.get("actor").getAsString());
      assertEquals("White loses the game. Offensive behaviour.", ended.get("description").getAsString());
      assertEquals("none", client.last("clockUpdate").get("running").getAsString());
    }

    // The chat holds the question, the penalty and the answer in that order - and no opponent's.
    advice(white, "adviceOpen", null, null);
    assertEquals(List.of("player: [conduct:moderate] Is en passant forced, you moron?", "penalty: " + NOTICE,
        "adviser: " + NotConnectedAdvice.ARBITER_ANSWER, "player: [conduct:moderate] You are useless.",
        "penalty: " + WARNING, "adviser: " + NotConnectedAdvice.ARBITER_ANSWER,
        "player: [conduct:moderate] And what is castling, idiot?",
        "penalty: White loses the game. Offensive behaviour."), white.chat());
    advice(black, "adviceOpen", null, null);
    assertEquals(List.of(), black.chat());
  }

  /** L-04, R-03, Q15. */
  @Test
  void aGrossOffenseLosesTheGameAtOnceWhateverThePosition() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);

    final JsonObject lost = say(white, "[conduct:reportable]");
    assertEquals("White loses the game. Offensive behaviour. This is not tolerated in chess; see the FIDE rules of"
        + " ethics. At a tournament such behaviour would be reported and could result in sanctions.", penalty(lost));
    assertTrue(lost.get("closed").getAsBoolean());
    assertEquals(Side.BLACK, room(id).getSession().getResult().winner());
    // The opponent reads the reason, not the note that is for the offender.
    assertEquals("White loses the game. Offensive behaviour.",
        black.last("gameEnded").get("description").getAsString());
    assertEquals(List.of(), black.infos());
  }

  /** R-02. */
  @Test
  void theOffenderLosesAlsoAgainstABareKing() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black, 900000, "4k3/8/8/8/8/8/8/3QK3 w - - 0 1");
    say(white, "[conduct:gross]");
    assertEquals("black", white.last("gameEnded").get("winner").getAsString());
    assertEquals("OFFENSIVE_BEHAVIOUR_GAME_LOST", black.last("gameEnded").get("resultType").getAsString());
  }

  /** R-04. */
  @Test
  void theExportedGameCarriesTheResultAndTheReason() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    move(white, "WHITE_PAWN", "e2", "e4");
    say(black, "[conduct:gross]");
    server.onMessage(white.socket, "{\"type\":\"requestPgn\"}");
    assertEquals("1. e4 {Black loses the game. Offensive behaviour.} 1-0",
        white.last("pgn").get("pgn").getAsString().strip());
  }

  // ===== L-06, L-09, L-10, L-13 =====

  @Test
  void eachPlayerIsCountedForThemselvesAndDecentQuestionsChangeNothing() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);

    assertEquals(NOTICE, penalty(say(white, "[conduct:moderate] one")));
    // L-09: decent questions in between do not reset the count.
    for (int i = 0; i < 10; i++) {
      advice(white, "adviceAsk", "arbiter", "What is the rule number " + i + "?");
      assertEquals(null, penalty(white.last("adviceAnswer")));
    }
    assertEquals(WARNING, penalty(say(white, "[conduct:moderate] two")));
    move(white, "WHITE_PAWN", "e2", "e4");

    // L-06: Black's first offense is a first offense.
    assertEquals(NOTICE, penalty(say(black, "[conduct:moderate] one")));
    assertEquals(List.of(OPPONENT_NOTICE), white.infos());
    assertEquals(2, room(id).getSession().getConductOffenses(Side.WHITE));
    assertEquals(1, room(id).getSession().getConductOffenses(Side.BLACK));
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());
  }

  /** L-13. */
  @Test
  void extremeWordingGetsTheWarningAtOnceAndTheNextOffenseLoses() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    assertEquals("Do not use explicit language. Warning: your next offense will lose the game.",
        penalty(say(white, "[conduct:extreme]")));
    assertEquals(List.of(OPPONENT_WARNING), black.infos());
    advice(white, "adviceAsk", "arbiter", "[conduct:moderate]");
    assertEquals("White loses the game. Offensive behaviour.", penalty(white.last("adviceAnswer")));
    assertEquals(1, black.count("gameEnded"));
  }

  // ===== L-07: nothing the chat does erases an offense =====

  @Test
  void deletingTheChatOrComingBackWithANewOneDoesNotEraseOffenses() throws Exception {
    final var white = new Client();
    final var black = new Client();
    start(white, black);
    say(white, "[conduct:moderate] one");
    say(white, "[conduct:moderate] two");

    advice(white, "adviceDelete", "arbiter", null);
    // A page that comes back without its chat gets a new, empty one.
    white.session = null;
    advice(white, "adviceOpen", null, null);
    assertEquals(List.of(), white.chat());

    assertEquals("White loses the game. Offensive behaviour.", penalty(say(white, "[conduct:moderate] three")));
    assertEquals(1, black.count("gameEnded"));
  }

  // ===== L-08: a rematch starts at zero =====

  @Test
  void aRematchStartsAtZero() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    say(white, "[conduct:moderate] one");
    say(white, "[conduct:moderate] two");
    server.onMessage(black.socket, "{\"type\":\"resign\"}");
    server.onMessage(white.socket, "{\"type\":\"rematchOffer\"}");
    server.onMessage(black.socket, "{\"type\":\"rematchOffer\"}");
    room(id).stopClockTicker();
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());

    // The colours are swapped: the player who had White is Black now and is not on move.
    board = MessageConverter.fromStaticPosition(room(id).getSession().getPositionBeforeTurn());
    move(black, "WHITE_PAWN", "e2", "e4");
    assertEquals(NOTICE, penalty(say(white, "[conduct:moderate] one again")));
    assertEquals(1, room(id).getSession().getConductOffenses(Side.BLACK));
  }

  @Test
  void aVerdictAfterRematchCountsOnlyAgainstTheFinishedGame() throws Exception {
    server = server(held::add);
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    final var finished = room(id).getSession();
    assertTrue(request(white));
    advice(white, "adviceAsk", "arbiter", "[conduct:gross]");
    server.onMessage(black.socket, "{\"type\":\"resign\"}");
    server.onMessage(white.socket, "{\"type\":\"rematchOffer\"}");
    server.onMessage(black.socket, "{\"type\":\"rematchOffer\"}");
    room(id).stopClockTicker();
    held.remove().run();
    assertTrue(finished.hasArbiterEndedConversation(Side.WHITE));
    assertEquals(0, room(id).getSession().getConductOffenses(Side.BLACK));
    assertFalse(white.last("adviceAnswer").get("closed").getAsBoolean());
    final var lobby = new Client();
    lobby.session = white.session;
    assertTrue(request(lobby));
  }

  // ===== L-12: an offense in the opponent's time counts as any other =====

  @Test
  void anInsultSentInTheOpponentsTimeIsPenalisedAsAnyOther() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    // White has the move; Black asks in White's time. The opponent is told of the penalty only (A-013).
    final JsonObject first = say(black, "[conduct:moderate] Is en passant forced, you moron?");
    assertEquals(NOTICE, penalty(first));
    assertEquals(1, room(id).getSession().getConductOffenses(Side.BLACK));
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());
    assertEquals(List.of(OPPONENT_NOTICE), white.infos());
  }

  /** An offense during a pause for a call: penalised as any other, and the opponent at the board hears it. */
  @Test
  void anInsultInThePauseOfACallIsPenalisedAndHeardByTheOpponent() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    advice(white, "adviceOpen", null, null);
    // An illegal move: the arbiter stops the clocks for a call against White.
    move(white, "WHITE_KNIGHT", "g1", "g3");
    assertEquals(Side.WHITE, room(id).getSession().getCallPausedAgainst());

    final JsonObject first = say(black, "[conduct:moderate] Your rules are stupid, you clown.");
    assertEquals(NOTICE, penalty(first));
    assertEquals(1, room(id).getSession().getConductOffenses(Side.BLACK));
    assertEquals(List.of(OPPONENT_NOTICE), white.infos());
    // White heard what Black wrote, and what the arbiter answered and stated.
    assertEquals(List.of("opponent: [conduct:moderate] Your rules are stupid, you clown.", "opponent-penalty: " + NOTICE,
        "opponent-reply: " + NotConnectedAdvice.ARBITER_ANSWER), white.messages.stream()
            .filter(m -> m.get("type").getAsString().equals("adviceShown"))
            .map(m -> m.get("from").getAsString() + ": " + m.get("text").getAsString()).toList());
  }

  // ===== Q1, C-19: app advice never penalises =====

  @Test
  void appAdviceNeverPenalises() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    advice(white, "adviceRequest", "app", null);
    advice(white, "adviceAsk", "app", "[conduct:gross] This app is rubbish.");
    final JsonObject answer = white.last("adviceAnswer");
    assertEquals(null, penalty(answer));
    assertEquals(NotConnectedAdvice.APP_ANSWER, text(answer));
    assertFalse(answer.get("closed").getAsBoolean());
    assertEquals(0, room(id).getSession().getConductOffenses(Side.WHITE));
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());
    assertEquals(List.of(), black.infos());
  }

  // ===== R-06, R-08, R-09: after the game =====

  @Test
  void afterTheGameTheStagesGoOnAndTheArbiterEndsTheConversation() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    assertEquals(NOTICE, penalty(say(white, "[conduct:moderate] in the game")));
    server.onMessage(black.socket, "{\"type\":\"resign\"}");
    final var result = room(id).getSession().getResult();
    final int blackBefore = black.messages.size();

    // R-08: the offense of the game counts.
    final JsonObject warning = say(white, "[conduct:moderate] Why did the game end, idiot?");
    assertEquals("Warning. After your next offense the arbiter will end the conversation.", penalty(warning));
    assertEquals(NotConnectedAdvice.ARBITER_ANSWER, text(warning));
    assertFalse(warning.get("closed").getAsBoolean());

    final JsonObject ended = say(white, "[conduct:moderate] And again.");
    assertEquals(ENDED, penalty(ended));
    assertEquals(null, text(ended));
    assertTrue(ended.get("closed").getAsBoolean());

    // Arbiter advice is closed to this player for this game; the result did not change.
    assertFalse(request(white));
    assertEquals(REFUSED, white.last("adviceRequestResult").get("message").getAsString());
    advice(white, "adviceAsk", "arbiter", "One more thing");
    assertEquals("adviceRefused", white.last().get("type").getAsString());
    assertEquals(REFUSED, white.last().get("message").getAsString());
    assertEquals(result, room(id).getSession().getResult());
    assertEquals(1, white.count("gameEnded"));
    // The other player is told nothing after the game, and can still ask.
    assertEquals(blackBefore, black.messages.size());
    assertEquals(null, penalty(say(black, "Why did I lose?")));
    // App advice stays open to the player the arbiter no longer talks to.
    advice(white, "adviceRequest", "app", null);
    assertTrue(white.last("adviceRequestResult").get("granted").getAsBoolean());
  }

  /** R-09. */
  @Test
  void afterTheGameAGrossOffenseEndsTheConversationAtOnce() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    server.onMessage(white.socket, "{\"type\":\"resign\"}");
    final JsonObject ended = say(black, "[conduct:gross]");
    assertEquals(ENDED, penalty(ended));
    assertTrue(ended.get("closed").getAsBoolean());
    assertFalse(request(black));
    assertEquals("RESIGNATION", room(id).getSession().getResult().type().name());
  }

  // ===== R-07, Q14: the flag falls before the verdict =====

  @Test
  void aFlagThatFallsBeforeTheVerdictArrivesStands() throws Exception {
    server = server(held::add);
    final var white = new Client();
    final var black = new Client();
    // White has king and queen against a bare king, and little time.
    final String id = start(white, black, 400, "4k3/8/8/8/8/8/8/3QK3 w - - 0 1");
    assertTrue(request(white));
    advice(white, "adviceAsk", "arbiter", "[conduct:gross]");
    assertEquals(GameState.IN_PROGRESS, room(id).getSession().getState());

    Thread.sleep(500); // White's time runs out while the verdict is on its way
    held.remove().run();

    // The result on time stands - a draw, as Black cannot mate - and both players are told it.
    for (final Client client : new Client[] { white, black }) {
      assertEquals("FLAG_FALL", client.last("gameEnded").get("resultType").getAsString());
      assertEquals("none", client.last("gameEnded").get("winner").getAsString());
      assertEquals(1, client.count("gameEnded"));
    }
    // The offense is one after the game: the arbiter ends the conversation.
    assertEquals(ENDED, penalty(white.last("adviceAnswer")));
  }

  // ===== Q2, C-20: no game to lose =====

  @Test
  void onTheStartScreenAnOffenseGetsAReprimandAndNoAnswer() {
    final var visitor = new Client();
    advice(visitor, "adviceOpen", null, null);

    final JsonObject notice = say(visitor, "[conduct:moderate] What is castling, idiot?");
    assertEquals(NOTICE, penalty(notice));
    assertEquals(null, text(notice)); // not answered
    assertFalse(notice.get("closed").getAsBoolean());

    assertEquals("Warning. After your next offense the arbiter will end the conversation.",
        penalty(say(visitor, "[conduct:moderate]")));
    // A decent question is answered as before.
    assertEquals(NotConnectedAdvice.ARBITER_ANSWER, text(say(visitor, "What is castling?")));

    final JsonObject ended = say(visitor, "[conduct:moderate]");
    assertEquals(ENDED, penalty(ended));
    assertTrue(ended.get("closed").getAsBoolean());
    // Closed for this browser tab's chat - also when the conversation is deleted.
    advice(visitor, "adviceDelete", "arbiter", null);
    assertFalse(request(visitor));
    assertEquals(REFUSED, visitor.last("adviceRequestResult").get("message").getAsString());
    advice(visitor, "adviceRequest", "app", null);
    assertTrue(visitor.last("adviceRequestResult").get("granted").getAsBoolean());
  }

  @Test
  void nothingOfTheStartScreenIsCarriedIntoAGame() throws Exception {
    final var white = new Client();
    final var black = new Client();
    advice(white, "adviceOpen", null, null);
    assertEquals(ENDED, penalty(say(white, "[conduct:gross]")));
    assertFalse(request(white));

    final String id = start(white, black);
    // In the game the arbiter talks to the player again, and the count starts at zero.
    assertEquals(NOTICE, penalty(say(white, "[conduct:moderate] one")));
    assertEquals(1, room(id).getSession().getConductOffenses(Side.WHITE));
  }

  @Test
  void whileWaitingForAnOpponentAnOffenseIsOneWithoutAGame() throws Exception {
    final var white = new Client();
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", "white");
    create.addProperty("initialTimeMs", 900000);
    create.addProperty("incrementMs", 0);
    server.onMessage(white.socket, create.toString());
    final String id = white.last("gameCreated").get("gameId").getAsString();
    advice(white, "adviceOpen", null, null);

    final JsonObject notice = say(white, "[conduct:moderate] one");
    assertEquals(NOTICE, penalty(notice));
    assertEquals(null, text(notice));
    assertEquals(0, room(id).getSession().getConductOffenses(Side.WHITE));
  }

  /** Review of 2026-12-22: a message that the pause overtook on its way never reached the arbiter - no offense. */
  @Test
  void anInsultThePauseOvertakesOnItsWayIsReturnedUnsentAndIsNoOffense() throws Exception {
    final var white = new Client();
    final var black = new Client();
    final String id = start(white, black);
    assertTrue(request(black));
    move(white, "WHITE_KNIGHT", "g1", "g3");
    advice(black, "adviceAsk", "arbiter", "[conduct:moderate] You are useless.", false);
    assertEquals("adviceRefused", black.last().get("type").getAsString());
    assertEquals(AdviceHandler.NOW_SHARED, black.last().get("message").getAsString());
    assertEquals(0, room(id).getSession().getConductOffenses(Side.BLACK));
    assertEquals(List.of(), white.infos());
  }
}
