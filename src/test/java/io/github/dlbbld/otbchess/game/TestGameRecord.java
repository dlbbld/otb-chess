// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.Board;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponse;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponseType;
import io.github.dlbbld.otbchess.core.BitboardPositions;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.game.GameRecord.Kind;
import io.github.dlbbld.otbchess.game.model.DrawClaimType;
import io.github.dlbbld.otbchess.game.model.TimeControl;

/**
 * The record of what the board registered in a game (E-006): the arbiter's advice explains a call from it, so every
 * touch, clock press, call and result must be in it, in the order it happened.
 */
class TestGameRecord {

  private static final TimeControl TIME = new TimeControl(15 * 60 * 1000L, 10 * 1000L);

  private static GameSession started() {
    final GameSession session = new GameSession(TIME);
    session.startGame();
    return session;
  }

  private static BitboardPosition moved(GameSession session, Square from, Square to, Piece piece) {
    return BitboardPositions.from(session.getBoard().getBitboardPosition()).createChangedPosition(from, Piece.NONE)
        .createChangedPosition(to, piece).build();
  }

  private static ArbiterResponse play(GameSession session, Square from, Square to, Piece piece) {
    final Side side = session.getHavingMove();
    final BitboardPosition after = moved(session, from, to, piece);
    session.recordEvent(side, BoardEvent.dragMove(from, to, piece, 0));
    return session.pressClockButton(side, after);
  }

  private static List<String> lines(GameSession session) {
    return session.getRecord().entries().stream().map(entry -> entry.kind() + ": " + entry.text()).toList();
  }

  private static List<Kind> kinds(GameSession session) {
    return session.getRecord().entries().stream().map(GameRecord.Entry::kind).toList();
  }

  @Test
  void invalidClaimTextStaysOutOfTheGameRecord() {
    final var session = started();
    final String invalidMove = "mistyped move";
    final var result = session.claimDraw(Side.WHITE, DrawClaimType.THREEFOLD_WITH_MOVE, invalidMove);
    assertTrue(result.invalidMove());
    assertFalse(session.getRecord().toText().contains(invalidMove));
    assertTrue(session.getRecord().toText().contains("No legal intended move was presented"));
  }

  // ===== The record itself =====

  @Test
  void describesEveryKindOfPieceMovement() {
    assertEquals("White touched the pawn on e2.",
        GameRecord.describe(Side.WHITE, BoardEvent.click(Square.E2, Piece.WHITE_PAWN, 0)));
    assertEquals("Black touched White's queen on d1.",
        GameRecord.describe(Side.BLACK, BoardEvent.click(Square.D1, Piece.WHITE_QUEEN, 0)));
    assertEquals("White moved the knight from g1 to f3.",
        GameRecord.describe(Side.WHITE, BoardEvent.dragMove(Square.G1, Square.F3, Piece.WHITE_KNIGHT, 0)));
    assertEquals(
        "White moved the knight from f3 onto e5, where Black's pawn stood; that piece went to the side of the board.",
        GameRecord.describe(Side.WHITE,
            BoardEvent.dragCapture(Square.F3, Square.E5, Piece.WHITE_KNIGHT, Piece.BLACK_PAWN, 0)));
    assertEquals("White took Black's pawn on e5 off the board.",
        GameRecord.describe(Side.WHITE, BoardEvent.remove(Square.E5, Piece.BLACK_PAWN, 0)));
    assertEquals("White put the queen from the side of the board on e8.",
        GameRecord.describe(Side.WHITE, BoardEvent.restoreToEmpty(Square.E8, Piece.WHITE_QUEEN, 0)));
    assertEquals(
        "White put the queen from the side of the board on e8, where the pawn stood; that piece went to the side of"
            + " the board.",
        GameRecord.describe(Side.WHITE,
            BoardEvent.restoreToOccupied(Square.E8, Piece.WHITE_QUEEN, Piece.WHITE_PAWN, 0)));
  }

  @Test
  void textExplainsItsLinesAndGroupsThemByMove() {
    final GameRecord record = new GameRecord();
    record.add(1, Side.WHITE, Kind.GAME, "The game started.");
    record.add(1, Side.WHITE, Kind.BOARD, "White touched the pawn on e2.");
    record.add(1, Side.WHITE, Kind.MOVE, "White's move 1. e4 was accepted.");
    record.add(1, Side.BLACK, Kind.BOARD, "Black touched the pawn on e7.");
    record.add(1, Side.BLACK, Kind.RESULT, "Black resigns. White wins the game. (1-0, White wins.)");

    final String text = record.toText();
    assertTrue(text.startsWith("RECORD OF THE GAME"), text);
    assertTrue(text.contains("\"Board\" lines are single movements of a piece"), text);
    assertTrue(text.endsWith("Game: The game started.\n" + "Move 1, White to move:\n"
        + "  Board: White touched the pawn on e2.\n" + "  Move: White's move 1. e4 was accepted.\n"
        + "Move 1, Black to move:\n" + "  Board: Black touched the pawn on e7.\n"
        + "Result: Black resigns. White wins the game. (1-0, White wins.)\n"), text);
  }

  @Test
  void aLineOfTheActionThatEndedTheGameStandsBeforeTheResult() {
    final GameRecord record = new GameRecord();
    record.add(3, Side.WHITE, Kind.RESULT, "The game is drawn by agreement.");
    record.add(3, Side.WHITE, Kind.DRAW, "White accepted the draw offer.");
    assertEquals(List.of(Kind.DRAW, Kind.RESULT), record.entries().stream().map(GameRecord.Entry::kind).toList());
  }

  @Test
  void aFullRecordDropsTheOldestPieceMovementsAndKeepsCallsAndMoves() {
    final GameRecord record = new GameRecord(4);
    record.add(1, Side.WHITE, Kind.GAME, "start");
    record.add(1, Side.WHITE, Kind.BOARD, "first touch");
    record.add(1, Side.WHITE, Kind.ARBITER, "call");
    record.add(1, Side.WHITE, Kind.BOARD, "second touch");
    record.add(1, Side.WHITE, Kind.MOVE, "move");
    assertEquals(List.of("start", "call", "second touch", "move"),
        record.entries().stream().map(GameRecord.Entry::text).toList());
    assertEquals(1, record.omitted());
    assertTrue(record.toText().contains("The record was full: 1 of the oldest lines"), record.toText());

    record.add(1, Side.BLACK, Kind.MOVE, "next move");
    record.add(2, Side.WHITE, Kind.MOVE, "third move");
    // No piece movement is left to drop: the oldest other line goes, never the start of the game.
    assertEquals(List.of("start", "move", "next move", "third move"),
        record.entries().stream().map(GameRecord.Entry::text).toList());
  }

  // ===== What a game writes into it =====

  @Test
  void theStartNamesTheSettingsOfTheGame() {
    final GameSession session = started();
    assertEquals(List.of("GAME: The game started. Time control 15+10 • Rapid. A player loses the game with their"
        + " illegal move number 2 (setting of this game). After a restored position the arbiter restarts the clock by"
        + " itself. White has the first move, and their clock runs from the start of the game."), lines(session));
  }

  @Test
  void theStartNamesACustomPositionAndUnlimitedIllegalMoves() {
    final String fen = "4k3/8/8/8/8/8/8/4K2R b K - 0 1";
    final GameSession session = new GameSession(TIME, -1, false, Board.fromFenStrict(fen));
    session.startGame();
    final String start = session.getRecord().entries().get(0).text();
    assertTrue(start.contains("Illegal moves are penalised but never lose the game"), start);
    assertTrue(start.contains("restarts when both players have confirmed that they are ready"), start);
    assertTrue(start.contains("The game started from this position (FEN): " + fen + "."), start);
    assertTrue(start.contains("Black has the first move"), start);
  }

  @Test
  void anAcceptedMoveIsRecordedWithItsTouchesAndTheClockPress() {
    final GameSession session = started();
    session.recordEvent(Side.WHITE, BoardEvent.click(Square.G1, Piece.WHITE_KNIGHT, 0));
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED,
        play(session, Square.G1, Square.F3, Piece.WHITE_KNIGHT).type());
    play(session, Square.E7, Square.E5, Piece.BLACK_PAWN);

    final List<String> lines = lines(session);
    assertEquals(List.of("BOARD: White touched the knight on g1.", "BOARD: White moved the knight from g1 to f3.",
        "CLOCK: White pressed the clock.", "MOVE: White's move 1. Nf3 was accepted.",
        "BOARD: Black moved the pawn from e7 to e5.", "CLOCK: Black pressed the clock.",
        "MOVE: Black's move 1... e5 was accepted."), lines.subList(1, lines.size()));

    final var entries = session.getRecord().entries();
    // The move stands under the turn it was played in, not under the turn it started.
    assertEquals(Side.WHITE, entries.get(4).toMove());
    assertEquals(1, entries.get(4).moveNumber());
    assertEquals(Side.BLACK, entries.get(7).toMove());
  }

  /** E-01 of the advice test cases: e2 touched, then d2-d4 played and the clock pressed. */
  @Test
  void aTouchMoveCallIsRecordedWithWhatWasTouchedFirst() {
    final GameSession session = started();
    session.recordEvent(Side.WHITE, BoardEvent.click(Square.E2, Piece.WHITE_PAWN, 0));
    final ArbiterResponse call = play(session, Square.D2, Square.D4, Piece.WHITE_PAWN);
    assertEquals(ArbiterResponseType.TOUCH_MOVE_VIOLATION, call.type());

    final List<String> lines = lines(session);
    assertEquals(List.of("BOARD: White touched the pawn on e2.", "BOARD: White moved the pawn from d2 to d4.",
        "CLOCK: White pressed the clock.", "ARBITER: Touch-move - call against White. The board told White: \""
            + call.renderedPlayerMessage() + "\""),
        lines.subList(1, lines.size()));

    session.enterWaitingForRestoration();
    assertTrue(session.completeRestoration());
    assertTrue(session.resumeAfterRestorationDelay());
    final List<String> after = lines(session);
    assertEquals(List.of("BOARD: White restored the position as the arbiter required.",
        "CLOCK: The arbiter restarted the clock. White's clock is running."), after.subList(5, after.size()));
    // The explanation of the record and the call itself both reach the text the arbiter reads.
    assertTrue(session.getRecord().toText().contains("  Arbiter: Touch-move - call against White."),
        session.getRecord().toText());
  }

  @Test
  void anIllegalMoveIsRecordedWithItsNumberAndThePenalty() {
    final GameSession session = started();
    final ArbiterResponse call = play(session, Square.G1, Square.G3, Piece.WHITE_KNIGHT);
    assertEquals(ArbiterResponseType.ILLEGAL_MOVE, call.type());
    final String line = lines(session).get(3);
    assertTrue(line.startsWith("ARBITER: Illegal move - call against White. The board told White: \""), line);
    assertTrue(line.endsWith("This was illegal move number 1 of White; number 2 loses the game. Black received 2"
        + " minutes of extra time."), line);
  }

  @Test
  void theIllegalMoveThatLosesTheGameStandsBeforeTheResult() {
    final GameSession session = new GameSession(TIME, 1);
    session.startGame();
    assertEquals(ArbiterResponseType.ILLEGAL_MOVE_GAME_LOST,
        play(session, Square.G1, Square.G3, Piece.WHITE_KNIGHT).type());
    assertEquals(List.of(Kind.GAME, Kind.BOARD, Kind.CLOCK, Kind.ARBITER, Kind.RESULT), kinds(session));
    final List<String> lines = lines(session);
    assertTrue(lines.get(3).startsWith("ARBITER: Game lost - call against White."), lines.get(3));
    assertTrue(lines.get(4).endsWith("(0-1, Black wins.)"), lines.get(4));
  }

  @Test
  void aPressOfTheClockThatIsNotRuledOnIsNotRecorded() {
    final GameSession session = started();
    // Black's lever is down: nothing happens on the clock.
    session.pressClockButton(Side.BLACK, session.getBoard().getBitboardPosition());
    assertEquals(List.of(Kind.GAME), kinds(session));
  }

  @Test
  void aMovedOpponentPieceIsRecordedWithTheCall() {
    final GameSession session = started();
    final var call = session.recordEvent(Side.WHITE, BoardEvent.dragMove(Square.E7, Square.E5, Piece.BLACK_PAWN, 0));
    assertTrue(call.isPresent());
    final List<String> lines = lines(session);
    assertEquals("BOARD: White moved Black's pawn from e7 to e5.", lines.get(1));
    assertTrue(lines.get(2).startsWith("ARBITER: Position changed - call against White. The board told White: \""),
        lines.get(2));
  }

  @Test
  void aPressOfTheOpponentsClockIsRecordedWithItsCount() {
    final GameSession session = started();
    assertTrue(session.pressOpponentClock(Side.BLACK).offense());
    assertEquals("CLOCK: Black pressed White's clock while it was running. This was time number 1 for Black; time"
        + " number 3 loses the game. The arbiter stopped the clock, admonished Black and restarts the clock after a"
        + " short pause.", lines(session).get(1));
    assertEquals(Side.WHITE, session.resumeAfterWrongClockPress());
    assertEquals("CLOCK: The arbiter restarted the clock. White's clock is running.", lines(session).get(2));
  }

  @Test
  void drawOffersAndTheirAnswersAreRecorded() {
    final GameSession session = started();
    play(session, Square.E2, Square.E4, Piece.WHITE_PAWN);
    play(session, Square.E7, Square.E5, Piece.BLACK_PAWN);

    // White offers with the move made and the clock not yet pressed, Black declines.
    final BitboardPosition after = moved(session, Square.G1, Square.F3, Piece.WHITE_KNIGHT);
    session.recordEvent(Side.WHITE, BoardEvent.dragMove(Square.G1, Square.F3, Piece.WHITE_KNIGHT, 0));
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, session.offerDrawCorrectTime(Side.WHITE, after).type());
    session.rejectDraw(Side.BLACK);
    session.pressClockButton(Side.WHITE, after);

    final List<String> lines = lines(session);
    assertTrue(lines.contains("DRAW: White offered a draw after making a move on the board and before pressing the"
        + " clock. The offer was passed on to Black; the move still has to be completed with the clock."), lines.toString());
    assertTrue(lines.contains("DRAW: Black declined the draw offer."), lines.toString());

    // Black offers on their own move without having moved; White accepts.
    assertTrue(session.offerDrawWrongTime(Side.BLACK).accepted());
    assertTrue(session.acceptDraw(Side.WHITE).isPresent());
    final List<String> end = lines(session);
    assertTrue(end.get(end.size() - 3).startsWith("DRAW: Black offered a draw at another moment than after making a"
        + " move and before pressing the clock. The offer was passed on to White."), end.get(end.size() - 3));
    assertEquals("DRAW: White accepted the draw offer.", end.get(end.size() - 2));
    assertEquals("RESULT: The game is drawn by agreement. (1/2-1/2, a draw.)", end.get(end.size() - 1));
  }

  @Test
  void aDrawClaimIsRecordedWithItsAnswer() {
    final GameSession session = started();
    final var claim = session.claimDraw(Side.WHITE, DrawClaimType.THREEFOLD_ON_BOARD, null);
    assertFalse(claim.accepted());
    assertEquals("DRAW: White claimed a draw by threefold repetition on the position on the board. The claim was not"
        + " accepted. The board told White: \"" + claim.message() + "\"", lines(session).get(1));

    final var wrongTime = session.claimDraw(Side.BLACK, DrawClaimType.FIFTY_MOVE_WITH_MOVE, "e5");
    assertEquals("DRAW: Black claimed a draw under the 50-move rule with an intended move. The claim"
        + " was not accepted. The board told Black: \"" + wrongTime.message() + "\"", lines(session).get(2));
  }

  @Test
  void resignationAndAbandonmentAreRecordedBeforeTheResult() {
    final GameSession resigned = started();
    resigned.resign(Side.WHITE);
    assertEquals(List.of("GAME: White resigned.", "RESULT: White resigns. Black wins the game. (0-1, Black wins.)"),
        lines(resigned).subList(1, 3));

    final GameSession abandoned = started();
    abandoned.abandon(Side.BLACK);
    assertEquals(List.of("GAME: Black left the game and did not come back in time.",
        "RESULT: Black left the game. White wins the game. (1-0, White wins.)"), lines(abandoned).subList(1, 3));
  }

  @Test
  void aMoveThatEndsTheGameOnTheBoardIsRecordedWithoutAClockPress() {
    // Fool's mate: 1. f3 e5 2. g4 Qh4#
    final GameSession session = started();
    play(session, Square.F2, Square.F3, Piece.WHITE_PAWN);
    play(session, Square.E7, Square.E5, Piece.BLACK_PAWN);
    play(session, Square.G2, Square.G4, Piece.WHITE_PAWN);
    final BitboardPosition mate = moved(session, Square.D8, Square.H4, Piece.BLACK_QUEEN);
    session.recordEvent(Side.BLACK, BoardEvent.dragMove(Square.D8, Square.H4, Piece.BLACK_QUEEN, 0));
    assertTrue(session.evaluateForAutoEnd(Side.BLACK, mate).isPresent());

    final List<String> lines = lines(session);
    assertEquals("MOVE: Black's move 2... Qh4# ended the game on the board and was accepted without a press of the"
        + " clock.", lines.get(lines.size() - 2));
    assertEquals("RESULT: Black won the game by checkmate. (0-1, Black wins.)", lines.get(lines.size() - 1));
    assertEquals(Side.BLACK, session.getRecord().entries().get(lines.size() - 2).toMove());
  }

  @Test
  void aNewGameHasANewRecord() {
    final GameSession first = started();
    play(first, Square.E2, Square.E4, Piece.WHITE_PAWN);
    assertEquals(1, started().getRecord().entries().size());
  }
}
