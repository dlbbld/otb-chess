// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.java_websocket.WebSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.game.GameSession;
import io.github.dlbbld.otbchess.game.GameSession.PlacementLadder;
import io.github.dlbbld.otbchess.game.model.GameResultType;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.placement.PlacementBoard.PlacedPiece;
import io.github.dlbbld.otbchess.placement.PlacementMeasure;
import io.github.dlbbld.otbchess.server.model.GameRoom;

/**
 * Free placement of the pieces (E-005), first playable case: the capture that starts with the opponent's piece.
 * After 1.e4 d5 White lifts the pawn on d5 to play exd5 and lets go of it on the line between d5 and e5. The
 * arbiter says at once that it is still on the board; nothing is counted until the clock is pressed with the pawn
 * still lying there. From there the capture can be finished in every order a hand can do it.
 */
class TestFreePlacementServer {

  private static final String NOTICE = "placementNotice";
  private static final String CALL = "unclear_placement";
  private static final String STILL_ON_THE_BOARD = "Black's pawn is still on the board. To capture it, take it off"
      + " the board. Otherwise put it back on d5.";
  private static final String CALL_FOR_THE_PAWN = "It is not clear on which square your opponent's pawn is. Put it"
      + " back on d5 or take it off the board. Place your pieces more carefully.";

  private final GameWebSocketServer server = new GameWebSocketServer("127.0.0.1", 0);

  private static class Client {
    final List<JsonObject> messages = new CopyOnWriteArrayList<>();
    final WebSocket socket = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(),
        new Class<?>[] { WebSocket.class }, (proxy, method, args) -> switch (method.getName()) {
          case "send" -> {
            messages.add(JsonParser.parseString((String) args[0]).getAsJsonObject());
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

    String lastMessage(String type) {
      return last(type).get("message").getAsString();
    }

    List<String> types() {
      return messages.stream().map(m -> m.get("type").getAsString()).toList();
    }

    String token() {
      return messages.stream().filter(m -> m.has("token")).reduce((a, b) -> b).orElseThrow().get("token")
          .getAsString();
    }
  }

  private final Client white = new Client();
  private final Client black = new Client();
  private GameRoom room;

  @SuppressWarnings("unchecked")
  private GameRoom room(String id) throws Exception {
    final var field = GameWebSocketServer.class.getDeclaredField("gameRooms");
    field.setAccessible(true);
    return ((Map<String, GameRoom>) field.get(server)).get(id);
  }

  private void setLong(String name, long value) throws Exception {
    final var field = GameWebSocketServer.class.getDeclaredField(name);
    field.setAccessible(true);
    field.setLong(server, value);
  }

  private static void await(String what, BooleanSupplier condition) throws InterruptedException {
    final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertTrue(condition.getAsBoolean(), what);
  }

  private JsonObject createMessage() {
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", "white");
    create.addProperty("initialTimeMs", 600000);
    create.addProperty("incrementMs", 0);
    create.addProperty("maxIllegalMoves", 5);
    create.addProperty("autoResumeAfterRestore", true);
    create.addProperty("freePlacement", true);
    return create;
  }

  private void start(JsonObject create) throws Exception {
    server.onMessage(white.socket, create.toString());
    final String id = white.last("gameCreated").get("gameId").getAsString();
    server.onMessage(black.socket, "{\"type\":\"joinGame\",\"gameId\":\"" + id + "\"}");
    room = room(id);
    room.stopClockTicker();
  }

  /** A game with free placement after 1.e4 d5: White to move, exd5 possible. */
  private void startAfterE4D5() throws Exception {
    start(createMessage());
    releaseOn(white, "e2", "e4");
    press(white);
    releaseOn(black, "d7", "d5");
    press(black);
    assertEquals(1, white.count("move_accepted"));
    assertEquals(1, black.count("move_accepted"));
    assertEquals(Side.WHITE, room.getSession().getHavingMove());
  }

  private void send(Client client, String type) {
    server.onMessage(client.socket, "{\"type\":\"" + type + "\"}");
  }

  private void press(Client client) {
    send(client, "clockPress");
  }

  private static int x(String square) {
    return PlacementMeasure.centreOfFile(Square.parse(square));
  }

  private static int y(String square) {
    return PlacementMeasure.centreOfRank(Square.parse(square));
  }

  private int idOn(String square) {
    return room.getPlacements().pieces().stream().filter(piece -> piece.square() == Square.parse(square))
        .findFirst().orElseThrow(() -> new AssertionError("no piece counts on " + square)).id();
  }

  private PlacedPiece piece(int id) {
    return room.getPlacements().pieces().stream().filter(piece -> piece.id() == id).findFirst().orElseThrow();
  }

  private void release(Client client, int id, int x, int y) {
    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "RELEASE");
    event.addProperty("id", id);
    event.addProperty("x", x);
    event.addProperty("y", y);
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    server.onMessage(client.socket, message.toString());
  }

  private void releaseOn(Client client, String from, String to) {
    release(client, idOn(from), x(to), y(to));
  }

  /** Lets go of the piece from {@code from} on {@code to}, off its centre by this many units. */
  private void releaseOn(Client client, String from, String to, int dx, int dy) {
    release(client, idOn(from), x(to) + dx, y(to) + dy);
  }

  private void releaseOn(Client client, int id, String to) {
    release(client, id, x(to), y(to));
  }

  private void placeFromSide(Client client, int id, Piece piece, int x, int y) {
    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "RELEASE");
    event.addProperty("id", id);
    event.addProperty("x", x);
    event.addProperty("y", y);
    event.addProperty("fromSide", piece.name());
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    server.onMessage(client.socket, message.toString());
  }

  /** White lets go of the pawn from d5 on the line between d5 and e5. */
  private int leaveVictimOnTheLine() {
    final int victim = idOn("d5");
    release(white, victim, x("e5") - 512, y("d5"));
    return victim;
  }

  private void takeOff(int id) {
    release(white, id, -400, y("d5"));
  }

  private int unclearCount(Side side) {
    return room.getSession().getUnclearPlacementCount(side);
  }

  private Side clockRunsFor() {
    return room.getSession().getClock().getRunningFor();
  }

  private void assertCaptureAccepted() {
    assertEquals(2, white.count("move_accepted"), white.types().toString());
    assertEquals(Piece.WHITE_PAWN, room.getSession().getBoard().getBitboardPosition().get(Square.D5));
    assertEquals(Piece.NONE, room.getSession().getBoard().getBitboardPosition().get(Square.E4));
    assertEquals(Side.BLACK, room.getSession().getHavingMove());
    assertTrue(room.getSession().exportPgn().contains("exd5"), room.getSession().exportPgn());
    assertEquals(31, room.getPlacements().pieces().size(), "one black pawn has left the board");
    assertEquals(31, black.last("opponentMoved").getAsJsonArray("placements").size());
  }

  @AfterEach
  void shutdown() throws Exception {
    for (final String name : new String[] { "clockExecutor", "maintenance" }) {
      final var field = GameWebSocketServer.class.getDeclaredField(name);
      field.setAccessible(true);
      ((ExecutorService) field.get(server)).shutdownNow();
    }
  }

  // ===== The option =====

  @Test
  void aGameCreatedWithoutTheOptionIsAGameOfToday() throws Exception {
    final JsonObject create = createMessage();
    create.remove("freePlacement");
    start(create);
    assertFalse(room.isFreePlacement());
    assertNull(room.getPlacements());
    assertFalse(white.last("gameCreated").has("placements"));
    assertFalse(black.last("gameJoined").has("placements"));
  }

  @Test
  void aGameWithFreePlacementIsSentWhereEveryPieceLies() throws Exception {
    start(createMessage());
    assertTrue(room.isFreePlacement());
    for (final JsonObject message : List.of(white.last("gameCreated"), black.last("gameJoined"))) {
      assertEquals(32, message.getAsJsonArray("placements").size());
      assertEquals(226, message.get("placementRadius").getAsInt());
    }
  }

  @Test
  void theLimitOfUnclearPlacementsMustBeInRange() throws Exception {
    for (final int invalid : new int[] { 0, 11, -2 }) {
      final Client creator = new Client();
      final JsonObject create = createMessage();
      create.addProperty("maxUnclearPlacements", invalid);
      server.onMessage(creator.socket, create.toString());
      assertEquals(0, creator.count("gameCreated"), "limit " + invalid);
      assertEquals(1, creator.count("error"));
    }
  }

  // ===== A piece stays where it is let go =====

  @Test
  void aMoveLetGoOffTheCentreIsAcceptedAndThePieceStaysWhereItLies() throws Exception {
    start(createMessage());
    final int pawn = idOn("e2");
    release(white, pawn, x("e4") + 180, y("e4") - 150);
    final JsonObject mirrored = black.last("opponentBoardEvent").getAsJsonObject("event");
    assertEquals("RELEASE", mirrored.get("eventType").getAsString());
    assertEquals(x("e4") + 180, mirrored.get("x").getAsInt());
    press(white);
    assertEquals(1, white.count("move_accepted"));
    assertEquals(x("e4") + 180, piece(pawn).x());
    assertEquals(y("e4") - 150, piece(pawn).y());
    boolean found = false;
    for (final JsonElement element : black.last("opponentMoved").getAsJsonArray("placements")) {
      final JsonObject placed = element.getAsJsonObject();
      if (placed.get("id").getAsInt() == pawn) {
        assertEquals(x("e4") + 180, placed.get("x").getAsInt());
        assertEquals(y("e4") - 150, placed.get("y").getAsInt());
        found = true;
      }
    }
    assertTrue(found, "the opponent is told where the pawn lies");
  }

  // ===== The capture that starts with the opponent's piece =====

  @Test
  void theVictimLetGoOnTheLineGetsAnInstructionAtOnceAndCostsNothing() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();

    assertEquals(STILL_ON_THE_BOARD, white.lastMessage(NOTICE));
    assertEquals("Your opponent lifted your pawn on d5 and set it down between squares. It is still on the board.",
        black.lastMessage(NOTICE));
    assertEquals(Side.WHITE, clockRunsFor(), "White's clock keeps running");
    assertEquals(0, unclearCount(Side.WHITE));
    assertEquals(0, white.count(CALL));
    assertEquals(0, white.count("restoreRequired"));
    assertEquals(32, room.getPlacements().pieces().size(), "both pawns are still in play");
    assertEquals(Piece.BLACK_PAWN, room.getPlacements().countedPosition().get(Square.D5));
    assertEquals(x("e5") - 512, piece(victim).x(), "the pawn stays where it was let go");
    assertEquals(victim, black.last("opponentBoardEvent").getAsJsonObject("event").get("id").getAsInt());
  }

  @Test
  void takenOffTheBoardAfterwardsTheCaptureIsFinishedAndAccepted() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    takeOff(victim);
    assertEquals("", white.lastMessage(NOTICE), "the instruction has ended");
    assertEquals("", black.lastMessage(NOTICE));
    releaseOn(white, "e4", "d5");
    press(white);
    assertCaptureAccepted();
    assertEquals(0, unclearCount(Side.WHITE));
  }

  @Test
  void putBackTheInstructionEndsAndTheDirectCaptureIsAccepted() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    release(white, victim, x("d5") + 30, y("d5") - 20);
    assertEquals("", white.lastMessage(NOTICE));
    assertTrue(room.getPlacements().halfRemovedPiece(Side.WHITE).isEmpty());

    final int capturer = idOn("e4");
    release(white, capturer, x("d5"), y("d5"));
    assertEquals(victim, black.last("opponentBoardEvent").getAsJsonObject("event").get("capturedId").getAsInt());
    press(white);
    assertCaptureAccepted();
  }

  @Test
  void theTouchOfTheVictimStandsAfterItIsPutBack() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    releaseOn(white, "d5", "d5"); // unclear -> clear on its square; idOn finds it by the square it counts on
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
    assertTrue(room.getPlacements().isOnBoard(victim));

    // The pawn was touched and can be captured: another move breaks touch-move.
    releaseOn(white, "g1", "f3");
    press(white);
    assertEquals(1, white.count("touch_move_violation"), white.types().toString());
    assertEquals(1, white.count("move_accepted"));
  }

  @Test
  void aTouchedPieceThatCannotBeCapturedBindsToNothing() throws Exception {
    startAfterE4D5();
    final int pawn = idOn("a7");
    release(white, pawn, x("b7") - 512, y("a7"));
    assertTrue(white.lastMessage(NOTICE).endsWith("put it back on a7."), white.lastMessage(NOTICE));
    release(white, pawn, x("a7"), y("a7"));
    releaseOn(white, "g1", "f3");
    press(white);
    assertEquals(2, white.count("move_accepted"), white.types().toString());
  }

  @Test
  void pressingTheClockWithTheVictimOnTheLineIsCountedOnceAndPausesTheGame() throws Exception {
    setLong("wrongClockPauseMs", 150);
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    final long heard = white.count("clockPressHeard");
    press(white);

    assertEquals(CALL_FOR_THE_PAWN + " The game is paused and will continue shortly.", white.lastMessage(CALL));
    assertEquals("Your opponent pressed the clock while a piece was not clearly on a square."
        + " The game is paused; the clock will restart shortly.", black.lastMessage("opponentInfo"));
    assertEquals(heard + 1, white.count("clockPressHeard"), "the lever went down");
    assertEquals(1, unclearCount(Side.WHITE));
    assertEquals(Side.NONE, clockRunsFor(), "the arbiter has stopped the clock");
    assertTrue(room.getSession().isUnclearPlacementPause());
    assertEquals(0, white.count("restoreRequired"), "nothing is to be restored");
    assertEquals(1, white.count("move_accepted"));

    // A press in the pause is not ruled on and not counted.
    press(white);
    assertEquals(1, white.count(CALL));
    assertEquals(1, unclearCount(Side.WHITE));

    // The board cannot be used until the clock restarts: the pawn stays where it lies.
    takeOff(victim);
    assertTrue(room.getPlacements().isOnBoard(victim));
    assertEquals(32, white.last("placementsSync").getAsJsonArray("placements").size());

    await("the arbiter restarts the clock", () -> white.count("gameResumed") == 1);
    assertEquals(CALL_FOR_THE_PAWN + " The clock has restarted.", white.lastMessage("gameResumed"));
    assertEquals(Side.WHITE, clockRunsFor(), "White corrects on their own running clock");
    assertFalse(room.getSession().isUnclearPlacementPause());

    takeOff(victim);
    releaseOn(white, "e4", "d5");
    press(white);
    assertCaptureAccepted();
    assertEquals(1, unclearCount(Side.WHITE));
  }

  @Test
  void theVictimCarriedOffItsSquareIsAMovedOpponentPieceAndNothingElse() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    // Wholly clear of d5: on the line between e5 and f5.
    release(white, victim, x("f5") - 512, y("d5"));

    assertTrue(white.lastMessage("restoreRequired").contains("You moved an opponent's piece."),
        white.types().toString());
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent moved one of your pieces."));
    assertTrue(room.getSession().isWaitingForRestoration());
    assertEquals(0, unclearCount(Side.WHITE));
    assertEquals(0, white.count(CALL));

    // Revert: the arbiter puts the pawn back, centred.
    send(white, "restorePosition");
    final JsonObject restored = white.last("positionRestored");
    assertEquals(32, restored.getAsJsonArray("placements").size());
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
    final PlacedPiece pawn = piece(idOn("d5"));
    assertEquals(x("d5"), pawn.x());
    assertEquals(y("d5"), pawn.y());
  }

  @Test
  void theRevertCentresOnlyThePiecePutBackAndLeavesThePiecesOffTheCentre() throws Exception {
    start(createMessage());
    final int whitePawn = idOn("e2");
    release(white, whitePawn, x("e4") + 200, y("e4") - 150);
    press(white);
    final int blackPawn = idOn("d7");
    release(black, blackPawn, x("d5") - 180, y("d5") + 120);
    press(black);
    assertEquals(1, black.count("move_accepted"));

    // White moves a black pawn: the position has to be restored.
    final int moved = idOn("a7");
    release(white, moved, x("a6") + 60, y("a6"));
    assertTrue(white.lastMessage("restoreRequired").contains("You moved an opponent's piece."),
        white.types().toString());

    send(white, "restorePosition");
    final JsonObject restored = white.last("positionRestored");
    assertEquals(32, restored.getAsJsonArray("placements").size());
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
    assertEquals(x("e4") + 200, piece(whitePawn).x(), "the pawn on e4 stays where it was let go");
    assertEquals(y("e4") - 150, piece(whitePawn).y());
    assertEquals(x("d5") - 180, piece(blackPawn).x(), "and so does the pawn on d5");
    assertEquals(y("d5") + 120, piece(blackPawn).y());
    final PlacedPiece back = piece(idOn("a7"));
    assertEquals(x("a7"), back.x(), "the pawn put back on a7 is centred");
    assertEquals(y("a7"), back.y());
    final JsonObject sent = restored.getAsJsonArray("placements").asList().stream().map(JsonElement::getAsJsonObject)
        .filter(placed -> placed.get("id").getAsInt() == whitePawn).findFirst().orElseThrow();
    assertEquals(x("e4") + 200, sent.get("x").getAsInt(), "the pages are told the same");
  }

  @Test
  void theCapturerSetOnTheSquareFirstKeepsBothPiecesUntilTheVictimIsTakenOff() throws Exception {
    setLong("wrongClockPauseMs", 150);
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    final long notices = white.count(NOTICE);
    releaseOn(white, "e4", "d5");

    assertEquals(0, black.last("opponentBoardEvent").getAsJsonObject("event").get("capturedId").getAsInt());
    assertEquals(32, room.getPlacements().pieces().size(), "both pieces lie on the board");
    assertEquals(notices, white.count(NOTICE), "the instruction stands");
    assertEquals(STILL_ON_THE_BOARD, white.lastMessage(NOTICE));
    assertEquals(GameState.IN_PROGRESS, room.getSession().getState());

    // Pressed now, the pawn that still lies there is called and counted - the move is not ruled on.
    press(white);
    assertEquals(1, white.count(CALL));
    assertEquals(1, unclearCount(Side.WHITE));
    assertEquals(1, white.count("move_accepted"));
    await("the arbiter restarts the clock", () -> white.count("gameResumed") == 1);

    takeOff(victim);
    assertEquals("", white.lastMessage(NOTICE));
    press(white);
    assertCaptureAccepted();
  }

  @Test
  void aPageThatComesBackSeesThePawnOnTheLineAndTheInstruction() throws Exception {
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    for (final Client returning : List.of(black, white)) {
      final Side side = returning == white ? Side.WHITE : Side.BLACK;
      final Client page = new Client();
      final JsonObject resume = new JsonObject();
      resume.addProperty("type", "resume");
      resume.addProperty("gameId", room.getGameId());
      resume.addProperty("token", room.getToken(side));
      server.onMessage(page.socket, resume.toString());
      boolean onTheLine = false;
      for (final JsonElement element : page.last("resync").getAsJsonArray("placements")) {
        final JsonObject placed = element.getAsJsonObject();
        onTheLine |= placed.get("id").getAsInt() == victim && placed.get("x").getAsInt() == x("e5") - 512;
      }
      assertTrue(onTheLine, side + " sees the pawn where it lies");
      assertTrue(page.lastMessage(NOTICE).contains("still on the board"), side + " is told again");
    }
  }

  // ===== The ladder =====

  @Test
  void theThirdUnclearPlacementAtAClockPressLosesTheGame() throws Exception {
    setLong("wrongClockPauseMs", 100);
    startAfterE4D5();
    leaveVictimOnTheLine();
    press(white);
    assertFalse(white.lastMessage(CALL).contains("Warning"));
    await("first restart", () -> white.count("gameResumed") == 1);
    press(white);
    assertTrue(white.lastMessage(CALL).contains("Warning: the next time you press the clock with a piece placed"
        + " unclearly, you lose the game."), white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").contains("has been warned"));
    await("second restart", () -> white.count("gameResumed") == 2);
    press(white);

    assertEquals(GameState.ENDED, room.getSession().getState());
    assertEquals(GameResultType.UNCLEAR_PLACEMENT_GAME_LOST, room.getSession().getResult().type());
    assertEquals(Side.BLACK, room.getSession().getResult().winner());
    assertEquals(1, white.count("unclear_placement_game_lost"));
    final JsonObject ended = black.last("gameEnded");
    assertEquals("UNCLEAR_PLACEMENT_GAME_LOST", ended.get("resultType").getAsString());
    assertEquals("white", ended.get("actor").getAsString());
  }

  @Test
  void withALimitOfOneTheFirstUnclearPlacementLosesAndWithoutALimitNoneDoes() throws Exception {
    final JsonObject create = createMessage();
    create.addProperty("maxUnclearPlacements", 1);
    start(create);
    release(white, idOn("g1"), x("g3") - 512, y("g3"));
    press(white);
    assertEquals(GameResultType.UNCLEAR_PLACEMENT_GAME_LOST, room.getSession().getResult().type());

    final GameSession unlimited = new GameSession(new io.github.dlbbld.otbchess.game.model.TimeControl(600000, 0));
    unlimited.setMaxUnclearPlacements(GameSession.UNLIMITED_UNCLEAR_PLACEMENTS);
    unlimited.startGame();
    final List<PlacedPiece> knight = List.of(
        new PlacedPiece(1, Piece.WHITE_KNIGHT, x("g3") - 512, y("g3"), Square.G1, Square.G1, false, List.of(Square.F3, Square.G3), false));
    for (int press = 1; press <= 12; press++) {
      assertEquals("It is not clear on which square your knight is. Place your pieces more carefully.",
          unlimited.pressClockButton(Side.WHITE, unlimited.getPositionBeforeTurn(), knight).renderedPlayerMessage());
      assertTrue(unlimited.resumeAfterPressWithoutMove(unlimited.getPressWithoutMovePauseId()));
    }
    assertEquals(GameState.IN_PROGRESS, unlimited.getState());
    assertEquals(12, unlimited.getUnclearPlacementCount(Side.WHITE));
  }

  @Test
  void withoutAutomaticResumeBothPlayersAreAskedWhetherTheyAreReady() throws Exception {
    final JsonObject create = createMessage();
    create.addProperty("autoResumeAfterRestore", false);
    start(create);
    release(white, idOn("g1"), x("g3") - 512, y("g3"));
    press(white);
    assertEquals(1, white.count(CALL));
    assertTrue(white.lastMessage("waitingForReady").endsWith("Are you ready to continue?"));
    assertEquals("Are you ready to continue?", black.lastMessage("waitingForReady"));
    assertTrue(room.getSession().isUnclearPlacementPause());
    send(white, "readyToContinue");
    send(black, "readyToContinue");
    assertEquals(Side.WHITE, clockRunsFor());
    assertFalse(room.getSession().isUnclearPlacementPause());
  }

  // ===== Other moments that read the board =====

  @Test
  void noGameEndsWhileAPieceLiesUnclear() throws Exception {
    final JsonObject create = createMessage();
    create.addProperty("fen", "6k1/5ppp/8/8/8/8/8/R6K w - - 0 1"); // Ra8 is mate
    start(create);
    final int rook = idOn("a1");
    final int pawn = idOn("h7");
    // The mating move itself, let go across a8 and b8: no move yet.
    release(white, rook, x("b8") - 512, y("a8"));
    assertEquals(GameState.IN_PROGRESS, room.getSession().getState());
    // A black pawn that cannot be captured, lifted and left across g7 and h7; then the rook clearly on a8.
    release(white, pawn, x("h7") - 512, y("h7"));
    release(white, rook, x("a8"), y("a8"));
    assertEquals(GameState.IN_PROGRESS, room.getSession().getState(), "mate is on the board, a piece lies unclear");
    release(white, pawn, x("h7"), y("h7"));
    assertEquals(GameState.ENDED, room.getSession().getState());
    assertEquals(GameResultType.CHECKMATE, room.getSession().getResult().type());
    assertEquals(0, unclearCount(Side.WHITE));
  }

  @Test
  void aDrawOfferWithAnUnclearPieceIsRuledOnLikeAClockPress() throws Exception {
    startAfterE4D5();
    release(white, idOn("g1"), x("g3") - 512, y("g3"));
    final long heard = white.count("clockPressHeard");
    send(white, "offerDraw");
    assertEquals(1, white.count(CALL));
    assertEquals(1, unclearCount(Side.WHITE));
    assertFalse(room.getSession().getDrawOfferManager().isDrawOffered(), "the offer is not made");
    assertEquals(0, black.count("drawOffered"));
    assertEquals(heard, white.count("clockPressHeard"), "no lever went down for the offer");
    // No clock was pressed, and the offer is dropped without a word: the opponent is told neither.
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent left a piece not clearly on a square."),
        black.lastMessage("opponentInfo"));
  }

  @Test
  void aPageThatComesBackInsideThePauseForACallIsToldTheCallAndStaysLocked() throws Exception {
    setLong("wrongClockPauseMs", 60_000);
    startAfterE4D5();
    release(white, idOn("g1"), x("g3") - 512, y("g3")); // the knight across f3 and g3
    press(white);
    final String call = white.lastMessage(CALL);
    assertTrue(call.endsWith(" The game is paused and will continue shortly."), call);
    assertTrue(room.getSession().isUnclearPlacementPause());

    final Client back = new Client();
    final JsonObject resume = new JsonObject();
    resume.addProperty("type", "resume");
    resume.addProperty("gameId", room.getGameId());
    resume.addProperty("token", room.getToken(Side.WHITE));
    server.onMessage(back.socket, resume.toString());
    assertEquals(call, back.lastMessage(CALL), "the page that comes back reads the call and locks its board");
    final List<String> types = back.types();
    assertTrue(types.indexOf(CALL) > types.indexOf("resync"), "after the snapshot, which would unlock the board");

    // The opponent's page is not sent the call.
    final Client other = new Client();
    resume.addProperty("token", room.getToken(Side.BLACK));
    server.onMessage(other.socket, resume.toString());
    assertEquals(0, other.count(CALL));
  }

  // ===== The binding of an own piece let go unclearly =====

  /** King e2, rook a1: the rook reaches every square of the first rank. */
  private static final String ROOK = "4k3/8/8/8/8/8/4K3/R7 w - - 0 1";

  private void startWithRook() throws Exception {
    final JsonObject create = createMessage();
    create.addProperty("fen", ROOK);
    start(create);
    setLong("wrongClockPauseMs", 30);
  }

  private static String marks(Client client) {
    final StringBuilder marks = new StringBuilder();
    client.last("boardMarks").getAsJsonArray("marks").forEach(mark -> marks
        .append(mark.getAsJsonObject().get("color").getAsString()).append(' ')
        .append(mark.getAsJsonObject().get("square").getAsString()).append(' '));
    return marks.toString().trim();
  }

  private void awaitRestart(long resumedBefore) throws InterruptedException {
    await("the arbiter restarts the clock", () -> white.count("gameResumed") > resumedBefore);
    assertEquals(Side.WHITE, clockRunsFor());
  }

  @Test
  void theRookLetGoAcrossTwoSquaresIsBoundToThemAndSentThereUntilItStandsOnOne() throws Exception {
    startWithRook();
    final int rook = idOn("a1");

    // Let go on the line between d1 and e1: no ruling yet, the clock runs, nothing is circled.
    release(white, rook, x("e1") - 512, y("e1"));
    assertEquals(0, white.count(CALL));
    assertEquals(0, white.count("boardMarks"));
    assertEquals(Side.WHITE, clockRunsFor());
    assertEquals(Square.A1, piece(rook).square(), "it still counts on a1");

    // The clock press: the call names the two squares, counts once, and circles them on both boards.
    long resumed = white.count("gameResumed");
    press(white);
    assertTrue(white.lastMessage(CALL).startsWith("It is not clear on which square your rook is. Place it on d1 or"
        + " on e1, and place your pieces more carefully."), white.lastMessage(CALL));
    assertEquals(1, unclearCount(Side.WHITE));
    assertEquals("blue d1 blue e1", marks(white));
    assertEquals("blue d1 blue e1", marks(black));
    awaitRestart(resumed);

    // Placed clearly on b1, a square it is not bound to: Rb1 is not made, the arbiter names the squares again,
    // and nothing is counted.
    release(white, rook, x("b1"), y("b1"));
    resumed = white.count("gameResumed");
    press(white);
    assertTrue(white.lastMessage(CALL).startsWith("Your rook was released on d1 and e1. Place it on d1 or on e1."),
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent's rook was released on d1 and e1. It has"
        + " to be placed on one of them."), black.lastMessage("opponentInfo"));
    assertEquals(1, unclearCount(Side.WHITE), "the second ruling does not count");
    assertEquals(0, white.count("move_accepted"));
    assertEquals(Side.WHITE, room.getSession().getHavingMove());
    assertEquals(Square.B1, piece(rook).square(), "the rook stays where the player put it");
    awaitRestart(resumed);

    // Taken to d1: the circles go on both boards, and the move is accepted.
    release(white, rook, x("d1"), y("d1"));
    assertEquals("", marks(white));
    assertEquals("", marks(black));
    press(white);
    assertEquals(1, white.count("move_accepted"));
    assertTrue(room.getSession().exportPgn().contains("Rd1"), room.getSession().exportPgn());
    assertEquals(Side.BLACK, room.getSession().getHavingMove());
  }

  @Test
  void theBoundRookPlacedClearlyOnOneOfItsSquaresBeforeTheClockPressIsAnOrdinaryMove() throws Exception {
    startWithRook();
    final int rook = idOn("a1");
    release(white, rook, x("e1") - 512, y("e1"));
    release(white, rook, x("e1"), y("e1"));
    press(white);
    assertEquals(0, white.count(CALL));
    assertEquals(0, unclearCount(Side.WHITE));
    assertEquals(1, white.count("move_accepted"));
    assertTrue(room.getSession().exportPgn().contains("Re1"), room.getSession().exportPgn());
  }

  @Test
  void aPieceLetGoAcrossTheBorderOfItsOwnSquareIsBoundToNothing() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final int pawn = idOn("e2");
    release(white, pawn, x("e2"), y("e3") - 512); // across e2 and e3
    final long resumed = white.count("gameResumed");
    press(white);
    assertTrue(white.lastMessage(CALL).startsWith("It is not clear on which square your pawn is. Place your pieces"
        + " more carefully."), white.lastMessage(CALL));
    assertEquals(0, white.count("boardMarks"));
    awaitRestart(resumed);
    release(white, pawn, x("e4"), y("e4"));
    press(white);
    assertEquals(1, white.count("move_accepted"));
  }

  @Test
  void aDrawOfferWithTheBoundRookOnAnotherSquareGetsTheCallAndIsNotMade() throws Exception {
    startWithRook();
    final int rook = idOn("a1");
    release(white, rook, x("e1") - 512, y("e1"));
    release(white, rook, x("b1"), y("b1"));
    send(white, "offerDraw");
    assertTrue(white.lastMessage(CALL).startsWith("Your rook was released on d1 and e1."), white.lastMessage(CALL));
    assertEquals("blue d1 blue e1", marks(white));
    assertFalse(room.getSession().getDrawOfferManager().isDrawOffered(), "the offer is not made");
    assertEquals(0, black.count("drawOffered"));
    assertEquals(0, unclearCount(Side.WHITE));
  }

  @Test
  void aPageThatComesBackIsShownTheCirclesOfTheBoundSquares() throws Exception {
    startWithRook();
    release(white, idOn("a1"), x("e1") - 512, y("e1"));
    final long resumed = white.count("gameResumed");
    press(white);
    awaitRestart(resumed);

    final Client back = new Client();
    final JsonObject resume = new JsonObject();
    resume.addProperty("type", "resume");
    resume.addProperty("gameId", room.getGameId());
    resume.addProperty("token", room.getToken(Side.BLACK));
    server.onMessage(back.socket, resume.toString());
    assertEquals("blue d1 blue e1", marks(back));
  }

  // ===== J'adoube =====

  private static final String NO_ADJUSTING = "You cannot adjust pieces without saying J'adoube.";

  private static boolean armed(Client client) {
    return client.last("jadoube").get("armed").getAsBoolean();
  }

  private JsonObject lastMirror(Client client) {
    return client.last("opponentBoardEvent").getAsJsonObject("event");
  }

  /**
   * The piece lies off the centre of its square, as an earlier turn left it: set on the board directly, without a
   * frame and without a ruling.
   */
  private void lieOffCentre(int id, int dx, int dy) {
    room.getPlacements().release(Side.WHITE, id, piece(id).x() + dx, piece(id).y() + dy);
  }

  @Test
  void jadoubeInTheOwnTimeAdjustsOnePieceWithoutTouchingIt() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    for (final Client client : List.of(white, black)) {
      assertEquals("White: J'adoube.", client.lastMessage("jadoube"));
      assertTrue(armed(client));
      assertEquals("white", client.last("jadoube").get("by").getAsString());
    }

    final int knight = idOn("g1");
    lieOffCentre(knight, 200, -100);
    release(white, knight, x("g1") + 30, y("g1") - 10);
    assertEquals(x("g1") + 30, piece(knight).x(), "the knight lies where it was set down");
    assertEquals(y("g1") - 10, piece(knight).y());
    assertTrue(lastMirror(black).get("adjusted").getAsBoolean());
    assertEquals(x("g1") + 30, lastMirror(black).get("x").getAsInt());
    assertFalse(armed(white), "one J'adoube, one piece: the button is enabled again");
    assertFalse(armed(black));
    assertFalse(room.getSession().isJadoubeArmed());

    // The knight was not touched: a pawn move is accepted.
    releaseOn(white, "e2", "e4");
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
    assertEquals(0, white.count("touch_move_violation"));
  }

  @Test
  void withoutJadoubeTheSameShiftBeforeTheMoveIsATouch() throws Exception {
    start(createMessage());
    release(white, idOn("g1"), x("g1") + 200, y("g1") - 100);
    assertEquals(0, white.count(CALL), "before the move is made it is a touch, not an adjustment");
    releaseOn(white, "e2", "e4");
    press(white);
    assertEquals(1, white.count("touch_move_violation"), white.types().toString());
    assertEquals(0, white.count("move_accepted"));
  }

  @Test
  void anOpponentsPieceCanBeAdjustedWithJadoubeAndIsNotTouched() throws Exception {
    startAfterE4D5();
    send(white, "jadoube");
    final int pawn = idOn("d5");
    lieOffCentre(pawn, -150, 100);
    release(white, pawn, x("d5") - 20, y("d5") + 10);
    assertEquals(x("d5") - 20, piece(pawn).x());
    assertEquals(0, room.getHalfRemovedPieceId());
    // Touched, the pawn would have to be captured (exd5 is possible). Adjusted, any move remains.
    releaseOn(white, "g1", "f3");
    press(white);
    assertEquals(2, white.count("move_accepted"), white.types().toString());
  }

  @Test
  void anAdjustmentThatLeavesTheSquareIsUndoneWithoutPenaltyAndWithoutAMove() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    final int knight = idOn("g1");
    final long synced = white.count("placementsSync");
    release(white, knight, x("f3"), y("f3")); // carried to f3: no move can be made this way
    assertEquals(x("g1"), piece(knight).x(), "the knight lies again where it lay");
    assertEquals(y("g1"), piece(knight).y());
    assertEquals(synced + 1, white.count("placementsSync"), "the page is sent the pieces");
    assertEquals("The adjustment is undone: an adjusted piece stays on its square.",
        white.lastMessage("adjustmentUndone"));
    assertEquals(x("g1"), lastMirror(black).get("x").getAsInt(), "the opponent's board puts it back as well");
    assertTrue(lastMirror(black).get("adjusted").getAsBoolean());
    assertFalse(armed(white), "J'adoube is used up");
    assertFalse(room.getSession().hasReleasedPieceCommitment(), "Nf3 is not made");

    releaseOn(white, "e2", "e4");
    press(white);
    assertEquals(1, white.count("move_accepted"), "and the knight is not touched");
  }

  @Test
  void aPieceThatLiesUnclearCannotBeAdjusted() throws Exception {
    start(createMessage());
    final int knight = idOn("g1");
    release(white, knight, x("g3") - 512, y("g3")); // across f3 and g3
    send(white, "jadoube");
    release(white, knight, x("f3"), y("f3"));
    assertEquals("The adjustment is undone: a piece that is not clearly on a square cannot be adjusted.",
        white.lastMessage("adjustmentUndone"));
    assertFalse(piece(knight).clear(), "it still lies across the border");
    assertEquals(x("g3") - 512, piece(knight).x());
  }

  @Test
  void aPieceFromTheSideIsHandledAsAlwaysAndLeavesJadoubeSaid() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "RELEASE");
    event.addProperty("id", 40);
    event.addProperty("x", x("a3"));
    event.addProperty("y", y("a3"));
    event.addProperty("fromSide", "WHITE_QUEEN");
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    server.onMessage(white.socket, message.toString());
    assertEquals(33, room.getPlacements().pieces().size(), "the queen is on the board");
    assertTrue(room.getSession().isJadoubeArmed());
    assertTrue(armed(white));
  }

  @Test
  void aJadoubeThatWasNotUsedEndsWithTheClockPress() throws Exception {
    start(createMessage());
    releaseOn(white, "e2", "e4");
    send(white, "jadoube"); // after the move is made, before the clock press
    assertTrue(armed(black));
    press(white);
    assertEquals(1, white.count("move_accepted"));
    assertFalse(armed(white));
    assertFalse(armed(black));
    assertFalse(room.getSession().isJadoubeArmed());
  }

  @Test
  void jadoubeInTheOpponentsTimeIsAdmonishedWarnedAndThenLosesTheGame() throws Exception {
    start(createMessage());
    send(black, "jadoube");
    assertEquals("You can only adjust pieces in your own time.", black.lastMessage("jadoubeWrongTime"));
    assertEquals("Your opponent said J'adoube in your time.", white.lastMessage("opponentInfo"));
    assertEquals(0, white.count("jadoube"), "nothing is armed");
    assertEquals(Side.WHITE, clockRunsFor(), "no pause");

    send(black, "jadoube");
    assertEquals("You can only adjust pieces in your own time. Warning: the next time you lose the game.",
        black.lastMessage("jadoubeWrongTime"));
    assertTrue(white.lastMessage("opponentInfo").contains("has been warned"), white.lastMessage("opponentInfo"));

    send(black, "jadoube");
    assertEquals(GameResultType.JADOUBE_WRONG_TIME_GAME_LOST, room.getSession().getResult().type());
    for (final Client client : List.of(white, black)) {
      assertEquals("JADOUBE_WRONG_TIME_GAME_LOST", client.last("gameEnded").get("resultType").getAsString());
      assertEquals("white", client.last("gameEnded").get("winner").getAsString());
      assertEquals("black", client.last("gameEnded").get("actor").getAsString());
    }
  }

  @Test
  void afterTheMoveIsMadeAPieceAdjustedWithoutJadoubeIsCalledAtOnceAndTheMoveStands() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final int knight = idOn("g1");
    lieOffCentre(knight, 200, -100);
    releaseOn(white, "e2", "e4");
    final long resumed = white.count("gameResumed");
    release(white, knight, x("g1") + 30, y("g1") - 10); // nearer to the centre: adjusted
    assertEquals(NO_ADJUSTING + " The game is paused and will continue shortly.", white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent adjusted a piece without saying"
        + " J'adoube."), black.lastMessage("opponentInfo"));
    assertEquals(1, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE));
    assertEquals(0, unclearCount(Side.WHITE), "a ladder of its own");
    assertEquals(Side.NONE, clockRunsFor(), "the game is paused for the call");
    assertEquals(x("g1") + 30, piece(knight).x(), "the knight stays where it was shifted to");
    assertEquals(x("g1") + 30, lastMirror(black).get("x").getAsInt());
    awaitRestart(resumed);

    press(white);
    assertEquals(1, white.count("move_accepted"), "the move stands");
    assertTrue(room.getSession().exportPgn().contains("e4"), room.getSession().exportPgn());
  }

  @Test
  void afterTheMoveIsMadeATouchAPieceMovedAroundAndADisplacedPieceHaveACallEach() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final int knight = idOn("g1");
    lieOffCentre(knight, 200, 0);
    releaseOn(white, "e2", "e4");
    long resumed = white.count("gameResumed");
    release(white, idOn("e4"), x("e4"), y("e4")); // the moved piece, set down exactly where it stands
    assertEquals("You cannot touch pieces without saying J'adoube. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent touched a piece without saying"
        + " J'adoube."), black.lastMessage("opponentInfo"));
    awaitRestart(resumed);

    resumed = white.count("gameResumed");
    release(white, knight, x("g1") - 200, y("g1")); // as far from the centre as before
    assertEquals("Do not move your pieces around. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertEquals(2, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE), "the ladder of a touch");
    awaitRestart(resumed);

    resumed = white.count("gameResumed");
    final int theirs = idOn("e7");
    release(white, theirs, x("e7"), y("e7") - 150); // a piece of the opponent, farther from the centre
    assertEquals("You may not displace pieces. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent displaced a piece."),
        black.lastMessage("opponentInfo"));
    assertEquals(y("e7") - 150, piece(theirs).y(), "it stays where it was shifted to");
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));
    assertEquals(2, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE), "a ladder of its own");
    awaitRestart(resumed);

    press(white);
    assertEquals(1, white.count("move_accepted"), "the move stands");
  }

  @Test
  void aPiecePushedOffItsSquareAfterTheMoveIsToBePutBackAndPuttingItBackIsNotCalled() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4");
    final int knight = idOn("b1");
    long resumed = white.count("gameResumed");
    release(white, knight, x("a3"), y("a3"));
    assertEquals("You may not displace pieces. Put your knight back on b1. The game is paused and will continue"
        + " shortly.", white.lastMessage(CALL));
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));
    awaitRestart(resumed);
    final long calls = white.count(CALL);
    release(white, knight, x("b1") + 100, y("b1")); // at the arbiter's request: no J'adoube is needed
    assertEquals(calls, white.count(CALL), "putting it back is not ruled on");
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
    assertEquals("e4", room.getSession().getBoard().getPerformedMovesAsSan().get(0));
  }

  @Test
  void theMovedPieceLetGoBetweenSquaresWasReleasedAlready() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4");
    final int pawn = idOn("e4");
    final long resumed = white.count("gameResumed");
    release(white, pawn, x("e4"), y("e4") + 512);
    assertEquals("You have already released your pawn on e4. Put it back on e4. The game is paused and will"
        + " continue shortly.", white.lastMessage(CALL));
    awaitRestart(resumed);
    release(white, pawn, x("e4"), y("e4"));
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
  }

  @Test
  void theThirdDisplacementLosesTheGame() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4");
    long resumed = white.count("gameResumed");
    release(white, idOn("e4"), x("e4") + 150, y("e4")); // the piece that was moved
    awaitRestart(resumed);
    resumed = white.count("gameResumed");
    release(white, idOn("g1"), x("g1") - 150, y("g1")); // another own piece
    assertEquals("You may not displace pieces. Warning: the next time you lose the game. The game is paused and"
        + " will continue shortly.", white.lastMessage(CALL));
    awaitRestart(resumed);
    release(white, idOn("e7"), x("e7"), y("e7") - 150); // a piece of the opponent
    assertEquals(GameResultType.DISPLACED_PIECE_GAME_LOST, room.getSession().getResult().type());
    for (final Client client : List.of(white, black)) {
      assertEquals("DISPLACED_PIECE_GAME_LOST", client.last("gameEnded").get("resultType").getAsString());
      assertEquals("black", client.last("gameEnded").get("winner").getAsString());
      assertEquals("white", client.last("gameEnded").get("actor").getAsString());
    }
  }

  @Test
  void afterTheMoveIsMadeAnAdjustmentWithJadoubeIsNotCalled() throws Exception {
    start(createMessage());
    releaseOn(white, "e2", "e4", 150, 100);
    final int pawn = idOn("e4");
    send(white, "jadoube");
    release(white, pawn, x("e4") + 20, y("e4") + 10);
    assertEquals(0, white.count(CALL));
    assertEquals(0, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE));
    assertEquals(x("e4") + 20, piece(pawn).x());
    press(white);
    assertEquals(1, white.count("move_accepted"));
  }

  @Test
  void anAdjustmentThatLeavesThePieceWorseCentredIsUndone() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    final int knight = idOn("g1");
    release(white, knight, x("g1") + 200, y("g1") - 100);
    assertEquals("The adjustment is undone: an adjusted piece must not stand worse than before.",
        white.lastMessage("adjustmentUndone"));
    assertEquals(x("g1"), piece(knight).x(), "the knight lies where it lay");
    assertEquals(1, white.count("placementsSync"), "the page is shown where the pieces lie");
    assertFalse(room.getSession().isJadoubeArmed(), "J'adoube is used up all the same");
    releaseOn(white, "e2", "e4");
    press(white);
    assertEquals(1, white.count("move_accepted"), "the knight was not touched");
  }

  // ===== R1: on the square, but over the line =====

  /** How far over the line to e5 the pawn on e4 lies: by less than the margin. */
  private static final int OVER_THE_LINE = 512 - 226 + 100;

  @Test
  void aPieceOverTheLineIsCalledAtTheClockPressAndTheTurnPassesOnceItIsInside() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4", 0, OVER_THE_LINE);
    final int pawn = idOn("e4");
    assertTrue(piece(pawn).clear(), "the pawn is on e4");
    assertFalse(piece(pawn).inside());
    assertEquals(0, white.count(CALL), "nothing is said before the clock press: J'adoube could still correct it");

    long resumed = white.count("gameResumed");
    press(white);
    assertEquals("Your pawn is on e4. Place it inside the square. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent's pawn is on e4, but not inside the"
        + " square."), black.lastMessage("opponentInfo"));
    assertEquals(0, white.count("move_accepted"), "the turn has not passed");
    assertEquals(Side.WHITE, room.getSession().getHavingMove());
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.WHITE));
    assertEquals(0, unclearCount(Side.WHITE), "a ladder of its own");
    awaitRestart(resumed);
    assertEquals(Side.WHITE, clockRunsFor(), "the player corrects on their own running clock");

    // Pressed again with the pawn still over the line: the same call, and it counts again.
    resumed = white.count("gameResumed");
    press(white);
    assertEquals(2, room.getSession().getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.WHITE));
    awaitRestart(resumed);

    // Correcting the pawn the arbiter named needs no J'adoube and is no adjustment. It need not be centred.
    final long calls = white.count(CALL);
    release(white, pawn, x("e4") + 200, y("e4") + 200);
    assertEquals(calls, white.count(CALL));
    assertEquals(0, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE));
    assertTrue(piece(pawn).inside());
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
    assertEquals(Side.BLACK, room.getSession().getHavingMove());
  }

  @Test
  void aCheckmateWithThePieceOverTheLineEndsTheGameAtTheRelease() throws Exception {
    // Fool's mate: 1.f3 e5 2.g4 Qh4#. The queen is let go on h4 over the line: the game is over, nothing is said.
    start(createMessage());
    releaseOn(white, "f2", "f3");
    press(white);
    releaseOn(black, "e7", "e5");
    press(black);
    releaseOn(white, "g2", "g4");
    press(white);
    releaseOn(black, "d8", "h4", 0, OVER_THE_LINE);
    assertEquals(GameResultType.CHECKMATE, room.getSession().getResult().type());
    assertEquals(0, black.count(CALL));
    assertEquals(0, room.getSession().getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.BLACK));
  }

  // ===== A piece knocked off =====

  @Test
  void aPieceKnockedOffIsCalledAtOnceLiesAtTheSideAndIsPutBack() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final int knight = idOn("g1");
    final int pawn = idOn("f2");
    long resumed = white.count("gameResumed");
    // The knight is let go between f2 and g2, over the foot of the pawn on f2.
    release(white, knight, x("f2") + 420, y("f2"));
    assertEquals("You knocked your pawn off f2. Put it back on f2. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent knocked a piece off the board."),
        black.lastMessage("opponentInfo"));
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.KNOCKED_OFF, Side.WHITE));
    assertFalse(room.getPlacements().isOnBoard(pawn));
    for (final Client client : List.of(white, black)) {
      assertEquals(31, client.last("placementsSync").getAsJsonArray("placements").size(),
          "both boards are shown that the pawn left");
    }
    awaitRestart(resumed);

    // Pressed without putting it back: the call again, counted again. It is no illegal move.
    resumed = white.count("gameResumed");
    releaseOn(white, knight, "f3");
    press(white);
    assertTrue(white.lastMessage(CALL).startsWith("You knocked your pawn off f2. Put it back on f2."),
        white.lastMessage(CALL));
    assertEquals(2, room.getSession().getPlacementLadderCount(PlacementLadder.KNOCKED_OFF, Side.WHITE));
    assertEquals(0, white.count("illegal_move"));
    awaitRestart(resumed);

    placeFromSide(white, 100, Piece.WHITE_PAWN, x("f2"), y("f2"));
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
    assertEquals("Nf3", room.getSession().getBoard().getPerformedMovesAsSan().get(0));
  }

  // ===== J'adoube in a pause =====

  @Test
  void jadoubeInAPauseIsAnsweredByTheArbiterAndArmsNothing() throws Exception {
    start(createMessage());
    press(white); // a press without a move: the game is paused
    assertEquals(Side.NONE, clockRunsFor());
    for (final Client client : List.of(white, black)) {
      send(client, "jadoube");
      assertEquals("The game is paused. You can only adjust pieces while your clock is running.",
          client.lastMessage("jadoubePaused"));
    }
    assertEquals(0, white.count("jadoube"), "nothing is armed and nobody is told of a J'adoube");
    assertEquals(0, black.count("jadoubeWrongTime"));
    assertEquals(0, room.getSession().getJadoubeWrongTimeCount(Side.BLACK));
  }

  @Test
  void aGameWithCentredPiecesHasNoJadoube() throws Exception {
    final JsonObject create = createMessage();
    create.remove("freePlacement");
    start(create);
    send(white, "jadoube");
    send(black, "jadoube");
    assertEquals(0, white.count("jadoube"));
    assertEquals(0, black.count("jadoubeWrongTime"));
    assertEquals(0, room.getSession().getJadoubeWrongTimeCount(Side.BLACK));
  }

  @Test
  void aPageThatComesBackIsToldThatJadoubeIsSaid() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    final Client back = new Client();
    final JsonObject resume = new JsonObject();
    resume.addProperty("type", "resume");
    resume.addProperty("gameId", room.getGameId());
    resume.addProperty("token", room.getToken(Side.WHITE));
    server.onMessage(back.socket, resume.toString());
    assertTrue(armed(back));
    assertEquals("white", back.last("jadoube").get("by").getAsString());
  }

  // ===== Found by the review of the implementation (docs/e-005-implementation-review.md) =====

  private void pickUp(Client client, int id) {
    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "DRAG_START");
    event.addProperty("id", id);
    event.addProperty("piece", piece(id).piece().name());
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    server.onMessage(client.socket, message.toString());
  }

  @Test
  void jadoubeSaidWithThePieceAlreadyInTheHandComesTooLate() throws Exception {
    // P1: the knight is picked up, then J'adoube is pressed with the keyboard, then the knight is let go on f3.
    start(createMessage());
    final int knight = idOn("g1");
    pickUp(white, knight);
    send(white, "jadoube");
    assertFalse(room.getSession().isJadoubeArmed(), "nothing is armed");
    assertFalse(armed(white), "the page is answered: J'adoube is not said");
    assertEquals(0, black.count("jadoube"), "the opponent is told nothing");

    release(white, knight, x("f3"), y("f3"));
    assertEquals(0, white.count("adjustmentUndone"));
    assertEquals(x("f3"), piece(knight).x(), "the knight is moved, not put back");
    assertEquals(Square.F3, piece(knight).square());

    // The knight was touched and moved: Nf3 is the move, and a pawn move instead breaks touch-move.
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
    assertEquals("Nf3", room.getSession().getBoard().getPerformedMovesAsSan().get(0));
  }

  @Test
  void jadoubeSaidBeforeThePieceIsPickedUpAdjustsIt() throws Exception {
    start(createMessage());
    send(white, "jadoube");
    final int knight = idOn("g1");
    pickUp(white, knight);
    lieOffCentre(knight, 200, 0);
    release(white, knight, x("g1") + 50, y("g1"));
    assertTrue(lastMirror(black).get("adjusted").getAsBoolean());
    assertEquals(x("g1") + 50, piece(knight).x());
    assertFalse(room.getSession().isJadoubeArmed());
    // The next piece is picked up without J'adoube: it is touched.
    pickUp(white, idOn("e2"));
    send(white, "jadoube");
    assertFalse(room.getSession().isJadoubeArmed(), "too late for the pawn in the hand");
  }

  @Test
  void aJadoubeThatIsNotTakenIsAnsweredAllTheSame() throws Exception {
    // P2: the page waits for the answer to know whether the next piece it picks up is adjusted.
    start(createMessage());
    send(white, "jadoube");
    send(white, "jadoube");
    assertEquals(2, white.count("jadoube"));
    assertTrue(armed(white));
    assertEquals("white", white.last("jadoube").get("by").getAsString(), "still said, by White");
    assertEquals(1, black.count("jadoube"), "the opponent is told once");
  }

  @Test
  void aPageThatOnlyLostItsConnectionIsToldThatJadoubeIsOver() throws Exception {
    // P2: Black saw White say J'adoube, lost the connection, and White adjusted meanwhile.
    start(createMessage());
    send(white, "jadoube");
    assertTrue(armed(black));
    release(white, idOn("g1"), x("g1") + 100, y("g1"));
    assertFalse(room.getSession().isJadoubeArmed());

    final Client back = new Client();
    final JsonObject resume = new JsonObject();
    resume.addProperty("type", "resume");
    resume.addProperty("gameId", room.getGameId());
    resume.addProperty("token", room.getToken(Side.BLACK));
    server.onMessage(back.socket, resume.toString());
    assertEquals(1, back.count("jadoube"), "the state is sent with every resync, also when nothing is said");
    assertFalse(armed(back));
  }

  @Test
  void theVictimCarriedFartherAfterTheCapturerStandsOnItsSquareIsAMovedOpponentPiece() throws Exception {
    // P2: the pawn from d5 lies across d5 and e5, White's pawn is set on d5, and the black pawn is carried on.
    startAfterE4D5();
    final int victim = leaveVictimOnTheLine();
    releaseOn(white, "e4", "d5");
    assertEquals(0, white.count("restoreRequired"));

    release(white, victim, x("g5") - 512, y("g5")); // across f5 and g5
    assertTrue(white.lastMessage("restoreRequired").contains("You moved an opponent's piece."),
        white.types().toString());
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent moved one of your pieces."));
    assertTrue(room.getSession().isWaitingForRestoration());

    // For the rules exd5 was made when White's pawn was set on d5, and a move that is made stands: the Revert
    // puts the board as that move leaves it. The black pawn, which only still lay there, is off the board.
    send(white, "restorePosition");
    assertFalse(room.getPlacements().hasUnclearPiece());
    assertEquals(31, room.getPlacements().pieces().size());
    assertEquals(Piece.WHITE_PAWN, room.getPlacements().countedPosition().get(Square.D5));
    assertEquals(Piece.NONE, room.getPlacements().countedPosition().get(Square.E4));
    assertFalse(room.getPlacements().isOnBoard(victim));
  }

  // ===== The frames =====

  @Test
  void aReleaseThatIsNoneIsRefusedAndThePageIsSentThePieces() throws Exception {
    start(createMessage());
    release(white, 999, x("e4"), y("e4"));
    assertEquals(1, white.count("error"));
    assertEquals(1, white.count("placementsSync"));

    final JsonObject event = new JsonObject();
    event.addProperty("eventType", "RELEASE");
    event.addProperty("id", idOn("e2"));
    event.addProperty("x", 4608.5);
    event.addProperty("y", 3584);
    final JsonObject message = new JsonObject();
    message.addProperty("type", "boardEvent");
    message.add("event", event);
    server.onMessage(white.socket, message.toString());
    assertEquals(2, white.count("error"));
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
    assertEquals(0, black.count("opponentBoardEvent"));
  }

  @Test
  void aRematchKeepsFreePlacementAndStartsCentred() throws Exception {
    startAfterE4D5();
    leaveVictimOnTheLine();
    send(white, "resign");
    send(white, "rematchOffer");
    send(black, "rematchOffer");
    room.stopClockTicker();
    assertNotNull(room.getPlacements());
    assertEquals(32, white.last("rematchStarted").getAsJsonArray("placements").size());
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
    assertEquals(0, room.getHalfRemovedPieceId());
  }

  // ===== Found by the follow-up review (docs/e-005-placement-review.md) =====

  /** White plays e2-e4 with the pawn over the line and presses the clock; the call is made and the pause is over. */
  private int whitePawnCalledOverTheLineOnE4() throws Exception {
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4", OVER_THE_LINE, 0);
    final long resumed = white.count("gameResumed");
    press(white);
    assertEquals("Your pawn is on e4. Place it inside the square. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    awaitRestart(resumed);
    return idOn("e4");
  }

  @Test
  void aRequestedPlacementInsideTheSquareCanTakeSeveralSteps() throws Exception {
    // Finding 1: the first small step ended the exemption, and the second one counted as an adjustment.
    start(createMessage());
    final int pawn = whitePawnCalledOverTheLineOnE4();
    final long calls = white.count(CALL);
    release(white, pawn, x("e4") + OVER_THE_LINE - 70, y("e4"));
    assertFalse(piece(pawn).inside(), "a little nearer, still over the line");
    release(white, pawn, x("e4"), y("e4"));
    assertTrue(piece(pawn).inside());
    assertEquals(calls, white.count(CALL), white.types().toString());
    assertEquals(0, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE));

    // It is where it was asked to be: from now on handling it is ruled on as for every piece.
    release(white, pawn, x("e4") + 150, y("e4"));
    assertEquals("You may not displace pieces. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
  }

  @Test
  void aRequestedPlacementInsideTheSquareIsNoFreePassToTakeThePieceElsewhere() throws Exception {
    // Finding 1, the other direction: the pawn asked to go inside e4 was walked to e5 and e6 without a call.
    start(createMessage());
    final int pawn = whitePawnCalledOverTheLineOnE4();
    final long resumed = white.count("gameResumed");
    releaseOn(white, pawn, "e5");
    assertEquals("You have already released your pawn on e4. Put it back on e4. The game is paused and will continue"
        + " shortly.", white.lastMessage(CALL));
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));
    awaitRestart(resumed);

    // Put back over the line, then inside: both steps were asked for.
    final long calls = white.count(CALL);
    release(white, pawn, x("e4") + OVER_THE_LINE, y("e4"));
    release(white, pawn, x("e4") + 100, y("e4"));
    assertEquals(calls, white.count(CALL), white.types().toString());
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
  }

  @Test
  void handlingAPieceInThePauseAfterAPressWithoutAMoveIsRuledOn() throws Exception {
    // Finding 2: the board stays usable in this pause, and nothing done in it was called.
    start(createMessage());
    setLong("wrongClockPauseMs", 600);
    press(white);
    assertEquals(Side.NONE, clockRunsFor());
    final long firstPause = room.getSession().getPressWithoutMovePauseId();
    final long resumed = white.count("gameResumed");
    releaseOn(white, "e2", "e4");
    assertEquals(0, white.count(CALL), "a clean move in the pause is allowed");
    release(white, idOn("b1"), x("b1") + 200, y("b1"));
    assertEquals("You may not displace pieces. The game is paused and will continue shortly.",
        white.lastMessage(CALL));
    assertTrue(black.lastMessage("opponentInfo").startsWith("Your opponent displaced a piece."),
        black.lastMessage("opponentInfo"));
    assertEquals(1, room.getSession().getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));

    // The call has a pause of its own: the timer of the first pause does not restart the clock.
    assertFalse(room.getSession().resumeAfterPressWithoutMove(firstPause));
    assertEquals(Side.NONE, clockRunsFor());
    awaitRestart(resumed);
    assertEquals(resumed + 1, white.count("gameResumed"), "one restart for both pauses");
    press(white);
    assertEquals(1, white.count("move_accepted"), white.types().toString());
  }

  @Test
  void aPieceKnockedOffInThePauseAfterAPressWithoutAMoveIsCalledAtOnce() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    room.getSession().setPlacementLadderSteps(PlacementLadder.KNOCKED_OFF, 2);
    long resumed = white.count("gameResumed");
    press(white);
    final int knight = idOn("g1");
    // The timer may be faster than this release; either way the piece is called.
    release(white, knight, x("f2") + 420, y("f2"));
    assertTrue(white.lastMessage(CALL).startsWith("You knocked your pawn off f2. Put it back on f2."),
        white.lastMessage(CALL));
    await("the clock restarts", () -> clockRunsFor() == Side.WHITE);
    releaseOn(white, knight, "f3");
    press(white);
    assertEquals(GameResultType.KNOCKED_OFF_PIECE_GAME_LOST, room.getSession().getResult().type(),
        "the call in the pause counted");
    assertEquals("White loses the game by repeatedly knocking pieces off the board or not putting them back.",
        room.getSession().getResult().description());
  }

  @Test
  void handlingAPieceInThePauseAfterTheOpponentsWrongClockPressIsRuledOn() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 600);
    final long resumed = white.count("gameResumed");
    send(black, "opponentClockPressed");
    assertEquals(Side.NONE, clockRunsFor(), black.types().toString());
    releaseOn(white, "e2", "e4");
    assertEquals(0, white.count(CALL));
    release(white, idOn("b1"), x("b1") + 200, y("b1"));
    assertTrue(white.lastMessage(CALL).startsWith("You may not displace pieces."), white.types().toString());
    await("the clock restarts", () -> clockRunsFor() == Side.WHITE);
    assertTrue(white.count("gameResumed") <= resumed + 1);
  }

  @Test
  void aPositionRestoredByHandIsCompleteOnlyOnceTheKnockedOffPieceIsBack() throws Exception {
    // Finding 4: the pawn at the side counted as standing on f2, and the restoration put it back by itself.
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final int knight = idOn("g1");
    final long resumed = white.count("gameResumed");
    release(white, knight, x("f2") + 420, y("f2"));
    awaitRestart(resumed);
    releaseOn(white, knight, "f3");
    releaseOn(white, "d7", "d6");
    assertTrue(white.lastMessage("restoreRequired").contains("You moved an opponent's piece."));

    // Nf3 was made and stands. The black pawn goes back to d7; the own pawn from f2 is still missing.
    releaseOn(white, "d6", "d7");
    assertTrue(room.getSession().isWaitingForRestoration(), "the pawn from f2 is still at the side");
    assertEquals(0, white.count("positionRestored"));
    assertEquals(31, room.getPlacements().pieces().size());

    placeFromSide(white, 100, Piece.WHITE_PAWN, x("f2") + 60, y("f2"));
    assertEquals(1, white.count("positionRestored"));
    assertEquals(32, white.last("positionRestored").getAsJsonArray("placements").size());
    assertEquals(x("f2") + 60, piece(idOn("f2")).x(), "it lies where the player put it");
  }

  @Test
  void revertPutsAKnockedOffPieceBackWithTheRest() throws Exception {
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    final long resumed = white.count("gameResumed");
    release(white, idOn("g1"), x("f2") + 420, y("f2"));
    awaitRestart(resumed);
    releaseOn(white, "d7", "d6");
    send(white, "restorePosition");
    assertEquals(32, white.last("positionRestored").getAsJsonArray("placements").size());
    assertTrue(room.getPlacements().showsClearly(room.getSession().getPositionBeforeTurn()));
  }

  @Test
  void theReleaseThatLosesTheGameIsShownToTheOpponentBeforeTheResult() throws Exception {
    // Finding 7: the third moved opponent's piece hung in the air on the opponent's page.
    start(createMessage());
    for (int i = 0; i < 2; i++) {
      releaseOn(white, "e7", "e5");
      send(white, "restorePosition");
      room.getSession().resumeAfterRestorationDelay();
    }
    final int pawn = idOn("e7");
    pickUp(white, pawn);
    releaseOn(white, "e7", "e5");
    assertEquals(GameResultType.MOVED_OPPONENT_PIECE_GAME_LOST, room.getSession().getResult().type());
    final JsonObject shown = black.last("opponentBoardEvent").getAsJsonObject("event");
    assertEquals("RELEASE", shown.get("eventType").getAsString());
    assertEquals(pawn, shown.get("id").getAsInt());
    assertEquals(y("e5"), shown.get("y").getAsInt());
    assertTrue(black.types().lastIndexOf("opponentBoardEvent") < black.types().indexOf("gameEnded"),
        black.types().toString());
  }

  @Test
  void aMatingMoveThatKnocksAPieceOffEndsTheGameAndNothingIsCalled() throws Exception {
    // The queen mates on b7; her foot overlaps that of the pawn on b6, which stands over the line to b7.
    final JsonObject create = createMessage();
    create.addProperty("fen", "k7/4Q2p/2K5/1P6/8/8/8/8 w - - 0 1");
    start(create);
    releaseOn(white, "b5", "b6", 0, OVER_THE_LINE - 100);
    press(white);
    releaseOn(black, "h7", "h6");
    press(black);
    releaseOn(white, "e7", "b7", 0, -OVER_THE_LINE);
    assertEquals(GameResultType.CHECKMATE, room.getSession().getResult().type());
    assertEquals(0, white.count(CALL), white.types().toString());
    assertEquals(0, room.getSession().getPlacementLadderCount(PlacementLadder.KNOCKED_OFF, Side.WHITE));
    for (final Client client : List.of(white, black)) {
      assertEquals(5, client.last("placementsSync").getAsJsonArray("placements").size(),
          "the final position is complete on both boards");
    }
  }

  @Test
  void aPieceInTheHandForAnAdjustmentIsAdjustedAlsoWhenTheOpponentStopsTheClock() throws Exception {
    // J'adoube was said and the pawn is in White's hand; Black's own fault must not cost White anything.
    start(createMessage());
    setLong("wrongClockPauseMs", 30);
    releaseOn(white, "e2", "e4", 200, 0);
    final int pawn = idOn("e4");
    for (final int dx : new int[] { 280, 0 }) {
      send(white, "jadoube");
      pickUp(white, pawn);
      send(black, "opponentClockPressed");
      assertFalse(room.getSession().isJadoubeArmed(), "a J'adoube that is not used ends with the pause");
      release(white, pawn, x("e4") + dx, y("e4"));
      assertEquals(0, white.count(CALL), white.types().toString());
      assertEquals(x("e4") + (dx == 0 ? 0 : 200), piece(pawn).x(), "worse placed it is put back, nearer it stays");
      await("the clock restarts", () -> clockRunsFor() == Side.WHITE);
    }
    assertEquals(1, white.count("adjustmentUndone"));
    assertEquals(0, room.getSession().getAdjustedWithoutJadoubeCount(Side.WHITE));
    // One J'adoube, one piece: the next pickup is no adjustment.
    pickUp(white, pawn);
    release(white, pawn, x("e4"), y("e4"));
    assertTrue(white.lastMessage(CALL).startsWith("You cannot touch pieces without saying J'adoube."));
  }
}
