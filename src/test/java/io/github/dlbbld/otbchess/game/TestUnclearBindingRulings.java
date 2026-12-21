// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.Board;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponse;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponseType;
import io.github.dlbbld.otbchess.arbiter.BoardMark;
import io.github.dlbbld.otbchess.core.BitboardPositions;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.game.model.DrawClaimType;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.game.model.TimeControl;
import io.github.dlbbld.otbchess.placement.PlacementBoard.PlacedPiece;

/**
 * The rulings at the clock press for a piece let go in an unclear placement (free placement, E-005), in the order
 * the arbiter applies them: first a piece that lies unclear - he names the squares it is bound to - then a bound
 * piece that stands clearly on a square it is not bound to. Only the first counts.
 */
class TestUnclearBindingRulings {

  /** King e2, rook a1: the rook reaches every square of the first rank. */
  private static final String ROOK = "4k3/8/8/8/8/8/4K3/R7 w - - 0 1";
  private static final String ROOK_RELEASED = "Your rook was released on d1 and e1. Place it on d1 or on e1.";

  private GameSession session;
  private long time;

  private void start(String fen) {
    session = new GameSession(new TimeControl(600000, 0), 3, true, Board.fromFenStrict(fen));
    session.startGame();
  }

  private static Square sq(String name) {
    return Square.parse(name);
  }

  private static List<Square> squares(String... names) {
    return List.of(names).stream().map(Square::parse).toList();
  }

  /** The piece counting on {@code on} is let go across the border of {@code across}; it lies there from now on. */
  private List<PlacedPiece> letGoAcross(String on, Piece piece, String... across) {
    session.recordEvent(Side.WHITE, BoardEvent.releaseUnclear(sq(on), piece, squares(across), time++));
    return List.of(new PlacedPiece(1, piece, 0, 0, sq(on), sq(on), false, squares(across), false));
  }

  private void move(String from, String to, Piece piece) {
    session.recordEvent(Side.WHITE, BoardEvent.dragMove(sq(from), sq(to), piece, time++));
  }

  private BitboardPosition with(Piece piece, String from, String to) {
    return BitboardPositions.from(session.getPositionBeforeTurn()).createChangedPosition(sq(from), Piece.NONE)
        .createChangedPosition(sq(to), piece).build();
  }

  private ArbiterResponse press(BitboardPosition position, List<PlacedPiece> unclear) {
    return session.pressClockButton(Side.WHITE, position, unclear);
  }

  private ArbiterResponse pressUnclear(List<PlacedPiece> unclear) {
    return press(session.getPositionBeforeTurn(), unclear);
  }

  private void restartClock() {
    assertTrue(session.isUnclearPlacementPause(), "the board is locked for the call");
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    assertTrue(session.resumeAfterPressWithoutMove(session.getPressWithoutMovePauseId()));
    assertEquals(Side.WHITE, session.getClock().getRunningFor());
  }

  private static List<BoardMark> blue(String... names) {
    return List.of(names).stream().map(name -> BoardMark.blue(sq(name))).toList();
  }

  // ===== The call for a piece that lies unclear names the squares it is bound to =====

  @Test
  void theCallNamesTheTwoSquaresTheRookIsBoundTo() {
    start(ROOK);
    final ArbiterResponse call = pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1"));
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, call.type());
    assertEquals("It is not clear on which square your rook is. Place it on d1 or on e1, and place your pieces more"
        + " carefully.", call.renderedPlayerMessage());
    assertEquals(1, session.getUnclearPlacementCount(Side.WHITE));
    assertEquals(blue("d1", "e1"), session.getBoardMarks(), "the squares to choose from are circled");
    restartClock();
  }

  @Test
  void theCallNamesEveryFreeSquareAndSaysNothingAboutLegality() {
    // The rook from a1 reaches c1, not c2. Both are free: both are named, and the arbiter does not say which one
    // gives a legal move (the owner's change of 2026-12-21, in place of Q1).
    start(ROOK);
    final ArbiterResponse call = pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "c1", "c2"));
    assertEquals("It is not clear on which square your rook is. Place it on c1 or on c2, and place your pieces more"
        + " carefully.", call.renderedPlayerMessage());
    assertEquals(blue("c1", "c2"), session.getBoardMarks());
    restartClock();
    // The rook is placed on c2, as the arbiter allowed: he does not send it to c1. It is an illegal move.
    move("a1", "c2", Piece.WHITE_ROOK);
    final ArbiterResponse ruling = press(with(Piece.WHITE_ROOK, "a1", "c2"), List.of());
    assertEquals(ArbiterResponseType.ILLEGAL_MOVE, ruling.type());
    assertEquals(1, session.getUnclearPlacementCount(Side.WHITE), "only the unclear placement counted on its ladder");
  }

  @Test
  void aSquareThatHoldsAnOpponentsPieceIsNamedToo() {
    // Black bishop on c2: the rook from a1 cannot capture it, but the square is named like a free one.
    start("4k3/8/8/8/8/8/2b1K3/R7 w - - 0 1");
    assertEquals("It is not clear on which square your rook is. Place it on c1 or on c2, and place your pieces more"
        + " carefully.", pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "c1", "c2")).renderedPlayerMessage());
  }

  @Test
  void theCallNamesNoSquareOnWhichAnOwnPieceStands() {
    start("4k3/8/8/8/8/8/8/R3K3 w - - 0 1"); // the king is on e1
    final ArbiterResponse call = pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1"));
    assertEquals("It is not clear on which square your rook is. Place it on d1, and place your pieces more"
        + " carefully.", call.renderedPlayerMessage());
    assertEquals(blue("d1"), session.getBoardMarks());
  }

  @Test
  void theCallNamesNoSquareWhenThePieceIsBoundToNothing() {
    start("4k3/8/8/8/8/8/4K3/2B5 w - - 0 1");
    final List<PlacedPiece> bishop = letGoAcross("c1", Piece.WHITE_BISHOP, "c4", "d4");
    assertEquals("It is not clear on which square your bishop is. Place your pieces more carefully.",
        pressUnclear(bishop).renderedPlayerMessage());
    assertTrue(session.getBoardMarks().isEmpty());
    restartClock();

    // Any legal bishop move remains.
    move("c1", "e3", Piece.WHITE_BISHOP);
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED,
        press(with(Piece.WHITE_BISHOP, "c1", "e3"), List.of()).type());
  }

  @Test
  void aPieceLetGoAcrossTheBorderOfItsOwnSquareIsOnlyTouched() {
    start("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
    final List<PlacedPiece> pawn = letGoAcross("e2", Piece.WHITE_PAWN, "e2", "e3");
    assertEquals("It is not clear on which square your pawn is. Place your pieces more carefully.",
        pressUnclear(pawn).renderedPlayerMessage());
    restartClock();
    // Any legal move of the pawn remains - and only of the pawn: it was touched.
    move("e2", "e4", Piece.WHITE_PAWN);
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_PAWN, "e2", "e4"), List.of()).type());
  }

  @Test
  void aSecondUnclearReleaseElsewhereGetsTheCallForTheFirstBinding() {
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    final List<PlacedPiece> rook = letGoAcross("a1", Piece.WHITE_ROOK, "f1", "g1");
    assertEquals("It is not clear on which square your rook is. It was released on d1 and e1. Place it on d1 or on"
        + " e1. Place your pieces more carefully.", pressUnclear(rook).renderedPlayerMessage());
    assertEquals(blue("d1", "e1"), session.getBoardMarks());
  }

  @Test
  void aReleasedPiecePickedUpAgainGetsTheCallForTheSquareItWasReleasedOn() {
    start(ROOK);
    move("a1", "d1", Piece.WHITE_ROOK); // released on d1 (FIDE 4.7)
    session.recordEvent(Side.WHITE,
        BoardEvent.releaseUnclear(sq("d1"), Piece.WHITE_ROOK, squares("f1", "g1"), time++));
    final List<PlacedPiece> rook = List.of(
        new PlacedPiece(1, Piece.WHITE_ROOK, 0, 0, sq("d1"), sq("d1"), false, squares("f1", "g1"), false));
    assertEquals("It is not clear on which square your rook is. It was released on d1. Place it on d1. Place your"
        + " pieces more carefully.", press(with(Piece.WHITE_ROOK, "a1", "d1"), rook).renderedPlayerMessage());
  }

  @Test
  void severalUnclearPiecesAreNamedInOneCallThatCountsOnce() {
    start(ROOK);
    final PlacedPiece rook = letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1").get(0);
    final PlacedPiece king = new PlacedPiece(2, Piece.WHITE_KING, 0, 0, sq("e2"), sq("e2"), false,
        squares("e2", "f2"), false);
    assertEquals("It is not clear on which square your rook is. Place it on d1 or on e1. It is not clear on which"
        + " square your king is. Place your pieces more carefully.",
        pressUnclear(List.of(rook, king)).renderedPlayerMessage());
    assertEquals(1, session.getUnclearPlacementCount(Side.WHITE));
  }

  // ===== A bound piece on a square it is not bound to =====

  @Test
  void theBoundRookPutOnAnotherSquareIsSentToItsSquaresAtEveryPressWithoutCounting() {
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    move("a1", "b1", Piece.WHITE_ROOK); // clearly on b1: the arbiter had not named the squares yet
    final BitboardPosition onB1 = with(Piece.WHITE_ROOK, "a1", "b1");

    for (int press = 1; press <= 4; press++) {
      final ArbiterResponse call = press(onB1, List.of());
      assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, call.type());
      assertEquals(ROOK_RELEASED, call.renderedPlayerMessage());
      assertEquals(Optional.of("Your opponent's rook was released on d1 and e1. It has to be placed on one of"
          + " them."), call.renderedOpponentMessage());
      assertEquals(blue("d1", "e1"), session.getBoardMarks());
      restartClock();
    }
    assertEquals(0, session.getUnclearPlacementCount(Side.WHITE), "it does not count, like a released piece");
    assertEquals(GameState.IN_PROGRESS, session.getState());
    assertEquals(Side.WHITE, session.getHavingMove(), "Rb1 was not made");

    // Taken to one of its squares: the circles go, and the move is ruled on as any other.
    move("b1", "d1", Piece.WHITE_ROOK);
    assertTrue(session.getBoardMarks().isEmpty());
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "a1", "d1"), List.of()).type());
    assertEquals(Side.BLACK, session.getHavingMove());
    assertTrue(session.exportPgn().contains("Rd1"), session.exportPgn());
  }

  @Test
  void theBoundRookPutBackOnItsSquareIsNotAPressWithoutAMove() {
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    // Put back clearly on a1: no event for the rules, the board shows the position of the turn start.
    final ArbiterResponse call = press(session.getPositionBeforeTurn(), List.of());
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, call.type(), "no illegal move is counted");
    assertEquals(ROOK_RELEASED, call.renderedPlayerMessage());
  }

  @Test
  void aMoveOfAnotherPieceIsNotRuledOnWhileTheRookIsBound() {
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    move("e2", "e3", Piece.WHITE_KING);
    assertEquals(ROOK_RELEASED, press(with(Piece.WHITE_KING, "e2", "e3"), List.of()).renderedPlayerMessage());
    assertEquals(Side.WHITE, session.getHavingMove());
  }

  @Test
  void theBoundRookPlacedClearlyOnOneOfItsSquaresIsAnOrdinaryMove() {
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    move("a1", "e1", Piece.WHITE_ROOK);
    assertTrue(session.hasReleasedPieceCommitment(), "released on e1, as in every game");
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "a1", "e1"), List.of()).type());
  }

  @Test
  void aNewTurnStartsWithoutBindingAndWithoutCircles() {
    start(ROOK);
    pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1"));
    restartClock();
    move("a1", "d1", Piece.WHITE_ROOK);
    press(with(Piece.WHITE_ROOK, "a1", "d1"), List.of());
    assertEquals(Side.BLACK, session.getHavingMove());
    assertTrue(session.getBoardMarks().isEmpty());
  }

  // ===== Other moments that read the board =====

  @Test
  void aMoveThatBreaksTheBindingDoesNotEndTheGame() {
    // Qg7 is mate, and so is Ra8.
    final String mateInOne = "7k/1Q6/6K1/8/8/8/8/R7 w - - 0 1";
    start(mateInOne);
    letGoAcross("a1", Piece.WHITE_ROOK, "a2", "a3");
    move("b7", "g7", Piece.WHITE_QUEEN);
    assertTrue(session.evaluateForAutoEnd(Side.WHITE, with(Piece.WHITE_QUEEN, "b7", "g7")).isEmpty(),
        "the queen's move is not made while the rook is bound to a2 and a3");
    assertEquals(GameState.IN_PROGRESS, session.getState());

    // The control: without the binding the same release ends the game.
    start(mateInOne);
    move("b7", "g7", Piece.WHITE_QUEEN);
    assertTrue(session.evaluateForAutoEnd(Side.WHITE, with(Piece.WHITE_QUEEN, "b7", "g7")).isPresent());
    assertEquals(GameState.ENDED, session.getState());

    // And the bound piece placed clearly on a square it is bound to ends it as well.
    start(mateInOne);
    letGoAcross("a1", Piece.WHITE_ROOK, "a7", "a8");
    move("a1", "a8", Piece.WHITE_ROOK);
    assertTrue(session.evaluateForAutoEnd(Side.WHITE, with(Piece.WHITE_ROOK, "a1", "a8")).isPresent());
    assertEquals(GameState.ENDED, session.getState());
  }

  @Test
  void aDrawOfferWithTheBoundPieceElsewhereGetsTheCallAndIsNotMade() {
    start(ROOK);
    assertTrue(session.offerDrawWithPlacementCall(Side.WHITE, List.of()).isEmpty(), "nothing to call");
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    move("a1", "b1", Piece.WHITE_ROOK);
    final ArbiterResponse call = session.offerDrawWithPlacementCall(Side.WHITE, List.of()).orElseThrow();
    assertEquals(ROOK_RELEASED, call.renderedPlayerMessage());
    assertFalse(session.getDrawOfferManager().isDrawOffered());
    assertEquals(0, session.getUnclearPlacementCount(Side.WHITE));
    assertTrue(session.offerDrawWithPlacementCall(Side.BLACK, List.of()).isEmpty(), "only the player to move");
  }

  @Test
  void aMoveOwedAfterARejectedClaimComesBeforeTheBinding() {
    start(ROOK);
    assertFalse(session.claimDraw(Side.WHITE, DrawClaimType.THREEFOLD_WITH_MOVE, "Rb1").accepted());
    assertNotNull(session.getMustExecuteMove(), "Rb1 is owed");
    final List<PlacedPiece> rook = letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    assertEquals("It is not clear on which square your rook is. Place your pieces more carefully.",
        pressUnclear(rook).renderedPlayerMessage(), "a binding that does not allow the owed move binds to nothing");
    assertTrue(session.getBoardMarks().isEmpty());
    restartClock();
    move("a1", "b1", Piece.WHITE_ROOK);
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "a1", "b1"), List.of()).type());
  }
  // ===== Found by the fuzzer's mode for free placement =====

  @Test
  void aPawnLetGoAcrossItsEnPassantSquareIsToldBothSquaresAndMayStillCapture() {
    start("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1");
    final ArbiterResponse call = pressUnclear(letGoAcross("e5", Piece.WHITE_PAWN, "d6", "e6"));
    assertEquals("It is not clear on which square your pawn is. Place it on d6 or on e6, and place your pieces more"
        + " carefully.", call.renderedPlayerMessage());
    assertEquals(blue("d6", "e6"), session.getBoardMarks());
    restartClock();

    move("e5", "d6", Piece.WHITE_PAWN);
    session.recordEvent(Side.WHITE, BoardEvent.remove(sq("d5"), Piece.BLACK_PAWN, time++));
    final BitboardPosition captured = BitboardPositions.from(with(Piece.WHITE_PAWN, "e5", "d6"))
        .createChangedPosition(sq("d5"), Piece.NONE).build();
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(captured, List.of()).type());
  }

  @Test
  void aReleasedPieceSetDownElsewhereAndThenLetGoUnclearlyIsToldItsSquare() {
    // Rd1 is made; the rook is then put on b1 and left across the border to c1.
    start(ROOK);
    move("a1", "d1", Piece.WHITE_ROOK);
    move("d1", "b1", Piece.WHITE_ROOK);
    final ArbiterResponse call = pressUnclear(letGoAcross("b1", Piece.WHITE_ROOK, "b1", "c1"));
    assertEquals("It is not clear on which square your rook is. It was released on d1. Place it on d1. Place your"
        + " pieces more carefully.", call.renderedPlayerMessage());
  }

  @Test
  void aRookOfTheSameKindOnTheBoundSquareEndsTheCallForTheBoundRook() {
    // The bound rook is taken off; a rook from the side, set on g5 before, is played to d1: the board shows Rd1.
    start(ROOK);
    letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1");
    session.recordEvent(Side.WHITE, BoardEvent.restoreToEmpty(sq("g5"), Piece.WHITE_ROOK, time++));
    session.recordEvent(Side.WHITE, BoardEvent.remove(sq("a1"), Piece.WHITE_ROOK, time++));
    move("g5", "d1", Piece.WHITE_ROOK);
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "a1", "d1"), List.of()).type(),
        "before, the arbiter asked for the rook on d1 for ever");
  }
  @Test
  void afterATouchOfAnOpponentPieceTheCallNoLongerNamesTheSquareThatWouldBreakTouchMove() {
    start("4k2r/8/8/8/8/8/4K3/7R w - - 0 1");
    final List<PlacedPiece> rook = letGoAcross("h1", Piece.WHITE_ROOK, "g3", "h3");
    session.recordEvent(Side.WHITE, BoardEvent.click(sq("h8"), Piece.BLACK_ROOK, time++));
    assertEquals("It is not clear on which square your rook is. Place your pieces more carefully.",
        pressUnclear(rook).renderedPlayerMessage());
    assertTrue(session.getBoardMarks().stream().noneMatch(mark -> mark.color() == BoardMark.Color.BLUE));
    restartClock();

    // The capture the touch asks for is accepted.
    session.recordEvent(Side.WHITE,
        BoardEvent.dragCapture(sq("h1"), sq("h8"), Piece.WHITE_ROOK, Piece.BLACK_ROOK, time++));
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "h1", "h8"), List.of()).type());
  }
  @Test
  void aMoveOwedAfterARejectedClaimComesBeforeTheSquareOfAnEarlierRelease() {
    // Rb1 is owed. The rook is released on d1, put back on a1 and left across a border: d1 is not named.
    start(ROOK);
    assertFalse(session.claimDraw(Side.WHITE, DrawClaimType.THREEFOLD_WITH_MOVE, "Rb1").accepted());
    move("a1", "d1", Piece.WHITE_ROOK);
    move("d1", "a1", Piece.WHITE_ROOK);
    assertEquals("It is not clear on which square your rook is. Place your pieces more carefully.",
        pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "c3", "d3")).renderedPlayerMessage(),
        "the arbiter must not send the rook to d1 and then ask for Rb1");
  }
  // ===== Found by the review of the implementation =====

  @Test
  void withAMoveOwedTheCallNamesOnlyTheSquareOfThatMove() {
    // P2: Rd1 is owed after a rejected claim; the rook is let go across d1 and d2, which both give a legal move.
    start("4k3/8/8/8/3R4/8/8/4K3 w - - 0 1");
    assertFalse(session.claimDraw(Side.WHITE, DrawClaimType.FIFTY_MOVE_WITH_MOVE, "Rd1").accepted());
    final List<PlacedPiece> rook = letGoAcross("d4", Piece.WHITE_ROOK, "d1", "d2");
    assertEquals("It is not clear on which square your rook is. Place it on d1, and place your pieces more"
        + " carefully.", pressUnclear(rook).renderedPlayerMessage());
    assertEquals(blue("d1"), session.getBoardMarks(), "d2 would be refused: Rd1 is owed");
    restartClock();

    move("d4", "d1", Piece.WHITE_ROOK);
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, press(with(Piece.WHITE_ROOK, "d4", "d1"), List.of()).type());
  }

  @Test
  void withAMoveOwedARookSetOnTheOtherSquareIsRuledOnAsEveryMoveThatIsNotTheOwedOne() {
    start("4k3/8/8/8/3R4/8/8/4K3 w - - 0 1");
    assertFalse(session.claimDraw(Side.WHITE, DrawClaimType.FIFTY_MOVE_WITH_MOVE, "Rd1").accepted());
    letGoAcross("d4", Piece.WHITE_ROOK, "d1", "d2");
    move("d4", "d2", Piece.WHITE_ROOK);
    final ArbiterResponse notTheOwedMove = press(with(Piece.WHITE_ROOK, "d4", "d2"), List.of());
    assertEquals(ArbiterResponseType.INCOMPLETE_MOVE, notTheOwedMove.type());
    assertTrue(notTheOwedMove.renderedPlayerMessage().startsWith("The specified move, Rd1, was not executed."));
  }

  @Test
  void theLossForUnclearPlacementsSaysThatTheLimitWasReached() {
    // P3: with a limit of one the first unclear placement loses; nothing was done "repeatedly".
    start(ROOK);
    session.setMaxUnclearPlacements(1);
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST,
        pressUnclear(letGoAcross("a1", Piece.WHITE_ROOK, "d1", "e1")).type());
    assertEquals("White loses the game: the number of unclear placements that loses this game was reached.",
        session.getResult().description());
  }
}
