// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.Board;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.event.BoardEventType;
import io.github.dlbbld.otbchess.placement.PlacementBoard.Adjustment;
import io.github.dlbbld.otbchess.placement.PlacementBoard.Handling;
import io.github.dlbbld.otbchess.placement.PlacementBoard.PlacedPiece;
import io.github.dlbbld.otbchess.placement.PlacementBoard.Release;

/**
 * The layer of free placement (E-005): what each release is for the rules, and which piece counts on which square
 * while pieces lie across borders. The position is the one after 1.e4 d5, White to move.
 */
class TestPlacementBoard {

  private static final int RADIUS = PlacementMeasure.radiusFor(20);
  private static final String AFTER_E4_D5 = "rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 2";

  private BitboardPosition start;
  private PlacementBoard board;

  @BeforeEach
  void setUp() {
    start = Board.fromFenStrict(AFTER_E4_D5).getBitboardPosition();
    board = new PlacementBoard(RADIUS, start);
  }

  private static int x(String square) {
    return PlacementMeasure.centreOfFile(Square.parse(square));
  }

  private static int y(String square) {
    return PlacementMeasure.centreOfRank(Square.parse(square));
  }

  private int idOn(String square) {
    return board.pieces().stream().filter(piece -> piece.square() == Square.parse(square)).findFirst().orElseThrow()
        .id();
  }

  private PlacedPiece piece(int id) {
    return board.pieces().stream().filter(piece -> piece.id() == id).findFirst().orElseThrow();
  }

  private Release releaseOn(int id, String square) {
    return board.release(Side.WHITE, id, x(square), y(square));
  }

  /** On the line between two squares of a rank: the left border of the second one. */
  private Release releaseOnLeftBorderOf(int id, String square) {
    return board.release(Side.WHITE, id, x(square) - 512, y(square));
  }

  private static void assertEvent(Release release, BoardEventType type, String square, String target, Piece piece,
      Piece displaced) {
    final BoardEvent event = release.event().orElseThrow(() -> new AssertionError("no event"));
    assertEquals(type, event.type());
    assertEquals(square == null ? Square.NONE : Square.parse(square), event.square());
    assertEquals(target == null ? Square.NONE : Square.parse(target), event.targetSquare());
    assertEquals(piece, event.piece());
    assertEquals(displaced, event.displacedPiece());
  }

  @Test
  void aPositionSetUpIsCentredAndClear() {
    assertEquals(32, board.pieces().size());
    assertTrue(board.showsClearly(start));
    assertFalse(board.hasUnclearPiece());
    final PlacedPiece pawn = piece(idOn("e4"));
    assertEquals(4 * 1024 + 512, pawn.x());
    assertEquals(3 * 1024 + 512, pawn.y());
  }

  @Test
  void aPieceShiftedOnItsSquareIsATouch() {
    final int knight = idOn("g1");
    final Release release = board.release(Side.WHITE, knight, x("g1") + 200, y("g1") - 100);
    assertEvent(release, BoardEventType.CLICK, "g1", null, Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(x("g1") + 200, piece(knight).x());
    assertTrue(board.showsClearly(start), "the position is unchanged, the piece only lies off the centre");
  }

  @Test
  void aClearReleaseOnAnotherSquareIsTheMoveOfToday() {
    final Release release = releaseOn(idOn("g1"), "f3");
    assertEvent(release, BoardEventType.DRAG_MOVE, "g1", "f3", Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(Piece.WHITE_KNIGHT, board.countedPosition().get(Square.F3));
    assertEquals(Piece.NONE, board.countedPosition().get(Square.G1));
  }

  @Test
  void aClearReleaseOnAnOccupiedSquareCaptures() {
    final int victim = idOn("d5");
    final Release release = releaseOn(idOn("e4"), "d5");
    assertEvent(release, BoardEventType.DRAG_CAPTURE, "e4", "d5", Piece.WHITE_PAWN, Piece.BLACK_PAWN);
    assertEquals(victim, release.capturedId());
    assertFalse(board.isOnBoard(victim));
    assertEquals(31, board.pieces().size());
  }

  @Test
  void aPieceLetGoOutsideTheBoardIsRemoved() {
    final int victim = idOn("d5");
    final Release release = board.release(Side.WHITE, victim, -300, y("d5"));
    assertEvent(release, BoardEventType.REMOVE, "d5", null, Piece.BLACK_PAWN, Piece.NONE);
    assertTrue(release.offBoard());
    assertFalse(board.isOnBoard(victim));
  }

  @Test
  void aPieceFromTheSideIsPlacedLikeToday() {
    board.release(Side.WHITE, idOn("d5"), -300, 0);
    final Release onEmpty = board.placeFromSide(Side.WHITE, 40, Piece.BLACK_PAWN, x("d5"), y("d5"));
    assertEvent(onEmpty, BoardEventType.RESTORE_TO_EMPTY, null, "d5", Piece.BLACK_PAWN, Piece.NONE);
    final Release onOccupied = board.placeFromSide(Side.WHITE, 41, Piece.WHITE_QUEEN, x("d5"), y("d5"));
    assertEvent(onOccupied, BoardEventType.RESTORE_TO_OCCUPIED, null, "d5", Piece.WHITE_QUEEN, Piece.BLACK_PAWN);
    assertEquals(40, onOccupied.capturedId());
    assertThrows(IllegalArgumentException.class,
        () -> board.placeFromSide(Side.WHITE, 41, Piece.WHITE_QUEEN, x("a3"), y("a3")), "a number in use");
    assertThrows(IllegalArgumentException.class, () -> board.release(Side.WHITE, 999, 0, 0), "an unknown number");
  }

  @Test
  void anOwnPieceLetGoAcrossABorderIsTouchedAndStillCountsOnItsSquare() {
    final int knight = idOn("g1");
    final Release release = releaseOnLeftBorderOf(knight, "g3"); // across f3 and g3
    assertEvent(release, BoardEventType.CLICK, "g1", null, Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(List.of(Square.F3, Square.G3), release.event().orElseThrow().releasedOn(),
        "the touch says where the piece was let go: the rules decide what that binds it to");
    assertEquals(List.of(Square.F3, Square.G3), piece(knight).liesOn());
    assertTrue(board.hasUnclearPiece());
    assertEquals(start, board.countedPosition(), "the rules still see the knight on g1");
    assertFalse(board.showsClearly(start));

    // Let go unclearly again, elsewhere: again a touch with the squares it lies on now.
    final Release again = board.release(Side.WHITE, knight, x("h3") - 512, y("h3") + 512);
    assertEvent(again, BoardEventType.CLICK, "g1", null, Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(List.of(Square.G3, Square.G4, Square.H3, Square.H4), again.event().orElseThrow().releasedOn());

    // Placed clearly: the move from the square it counted on.
    assertEvent(releaseOn(knight, "f3"), BoardEventType.DRAG_MOVE, "g1", "f3", Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(List.of(Square.F3), piece(knight).liesOn());
    assertFalse(board.hasUnclearPiece());
  }

  @Test
  void anOpponentsPieceLetGoAcrossABorderIsATouchWithoutSquares() {
    final int victim = idOn("d5");
    final Release release = releaseOnLeftBorderOf(victim, "e5");
    assertEvent(release, BoardEventType.CLICK, "d5", null, Piece.BLACK_PAWN, Piece.NONE);
    assertTrue(release.event().orElseThrow().releasedOn().isEmpty(), "only an own piece can be bound");
    assertTrue(board.release(Side.WHITE, victim, x("e5") - 500, y("d5")).event().isEmpty(), "touched once");
  }

  @Test
  void anUnclearPiecePutBackClearlyOnItsSquareIsNoSecondTouch() {
    final int knight = idOn("g1");
    board.release(Side.WHITE, knight, x("g1") - 500, y("g1"));
    assertTrue(releaseOn(knight, "g1").event().isEmpty());
    assertTrue(board.showsClearly(start));
  }

  @Test
  void aHalfRemovedOpponentPieceIsTouchedAndStillOnItsSquare() {
    final int victim = idOn("d5");
    final Release release = releaseOnLeftBorderOf(victim, "e5"); // on the line between d5 and e5
    assertEvent(release, BoardEventType.CLICK, "d5", null, Piece.BLACK_PAWN, Piece.NONE);
    assertEquals(0, release.capturedId());
    assertEquals(32, board.pieces().size(), "both pawns are still in play");
    assertEquals(Piece.BLACK_PAWN, board.countedPosition().get(Square.D5));
    final PlacedPiece halfRemoved = board.halfRemovedPiece(Side.WHITE).orElseThrow();
    assertEquals(victim, halfRemoved.id());
    assertEquals(Square.D5, halfRemoved.origin());
    assertTrue(board.halfRemovedPiece(Side.BLACK).isEmpty(), "it is Black's own piece");
  }

  @Test
  void theHalfRemovedPieceTakenOffIsRemovedFromItsOriginalSquareOnce() {
    final int victim = idOn("d5");
    releaseOnLeftBorderOf(victim, "e5");
    final Release off = board.release(Side.WHITE, victim, x("d5"), 9000);
    assertEvent(off, BoardEventType.REMOVE, "d5", null, Piece.BLACK_PAWN, Piece.NONE);
    assertTrue(board.halfRemovedPiece(Side.WHITE).isEmpty());
    assertEvent(releaseOn(idOn("e4"), "d5"), BoardEventType.DRAG_MOVE, "e4", "d5", Piece.WHITE_PAWN, Piece.NONE);
    assertFalse(board.hasUnclearPiece());
  }

  @Test
  void theHalfRemovedPiecePutBackKeepsOnlyItsTouch() {
    final int victim = idOn("d5");
    releaseOnLeftBorderOf(victim, "e5");
    assertTrue(releaseOn(victim, "d5").event().isEmpty());
    assertTrue(board.halfRemovedPiece(Side.WHITE).isEmpty());
    assertTrue(board.showsClearly(start));
  }

  @Test
  void anOpponentPieceCarriedOffItsSquareIsAMovedPieceAlsoWhenLetGoUnclearly() {
    final int victim = idOn("d5");
    // Clear of d5: across e5 and f5.
    final Release unclear = releaseOnLeftBorderOf(victim, "f5");
    assertEvent(unclear, BoardEventType.DRAG_MOVE, "d5", "f5", Piece.BLACK_PAWN, Piece.NONE);
    assertTrue(board.halfRemovedPiece(Side.WHITE).isEmpty());
  }

  @Test
  void anOpponentPieceCarriedClearlyToAnotherSquareIsAMovedPiece() {
    assertEvent(releaseOn(idOn("d5"), "d4"), BoardEventType.DRAG_MOVE, "d5", "d4", Piece.BLACK_PAWN, Piece.NONE);
  }

  @Test
  void theCapturerPlacedBeforeTheVictimIsTakenOffKeepsBothPiecesOnTheBoard() {
    final int victim = idOn("d5");
    releaseOnLeftBorderOf(victim, "e5");
    final Release capture = releaseOn(idOn("e4"), "d5");
    assertEvent(capture, BoardEventType.DRAG_CAPTURE, "e4", "d5", Piece.WHITE_PAWN, Piece.BLACK_PAWN);
    assertEquals(0, capture.capturedId(), "the victim lies where it was let go");
    assertTrue(board.isOnBoard(victim));
    assertEquals(Square.NONE, piece(victim).square(), "for the rules it is captured");
    assertEquals(Piece.WHITE_PAWN, board.countedPosition().get(Square.D5));
    assertTrue(board.hasUnclearPiece());
    assertEquals(victim, board.halfRemovedPiece(Side.WHITE).orElseThrow().id(), "it is still to be taken off");

    // Taking it off is nothing new for the rules: its removal was the capture.
    final Release off = board.release(Side.WHITE, victim, -200, -200);
    assertTrue(off.event().isEmpty());
    assertTrue(off.offBoard());
    assertFalse(board.hasUnclearPiece());
    assertEquals(31, board.pieces().size());
  }

  @Test
  void anUnclearReleaseBesideAPieceRemovesNothing() {
    // On the line between d5 and e5: the images overlap, the feet do not.
    final int pawn = idOn("e4");
    final Release release = board.release(Side.WHITE, pawn, x("d5") + 512, y("d5"));
    assertEquals(0, release.capturedId());
    assertTrue(release.knockedOff().isEmpty());
    assertFalse(release.othersLeft());
    assertEquals(32, board.pieces().size());
    assertEquals(pawn, board.pieces().get(31).id(), "the piece set down last lies on top");
  }

  @Test
  void aPositionSetUpAgainIsCentredAndNumberedAnew() {
    releaseOnLeftBorderOf(idOn("d5"), "e5");
    board.reset(start);
    assertTrue(board.showsClearly(start));
    assertTrue(board.halfRemovedPiece(Side.WHITE).isEmpty());
  }

  @Test
  void anAdjustmentThatIsUndoneLeavesThePieceWhereItLayButOnTop() {
    // It was picked up and set down: the opponent's board draws it on top, so the server must too.
    final int knight = idOn("g1");
    final Adjustment undone = board.adjust(knight, x("f3"), y("f3"));
    assertFalse(undone.accepted());
    assertEquals(x("g1"), piece(knight).x());
    assertEquals(y("g1"), piece(knight).y());
    assertEquals(knight, board.pieces().get(board.pieces().size() - 1).id());
  }

  @Test
  void aVictimThatCountsOnNoSquareAnyMoreIsStillMovedWhenItIsCarriedOffItsSquare() {
    // The pawn from d5 lies across d5 and e5; the capturing pawn is set on d5; the victim is carried on.
    final int victim = idOn("d5");
    releaseOnLeftBorderOf(victim, "e5");
    releaseOn(idOn("e4"), "d5");
    assertEquals(Square.NONE, piece(victim).square());
    assertEquals(Square.D5, piece(victim).origin());

    final Release across = board.release(Side.WHITE, victim, x("g5") - 512, y("g5"));
    assertEvent(across, BoardEventType.DRAG_MOVE, "d5", "g5", Piece.BLACK_PAWN, Piece.NONE);
  }

  @Test
  void aVictimSetDownClearlyOnAnotherSquareCameFromItsSquareNotFromTheSide() {
    final int victim = idOn("d5");
    releaseOnLeftBorderOf(victim, "e5");
    releaseOn(idOn("e4"), "d5");
    final Release clear = board.release(Side.WHITE, victim, x("f5"), y("f5"));
    assertEvent(clear, BoardEventType.DRAG_MOVE, "d5", "f5", Piece.BLACK_PAWN, Piece.NONE);
  }

  // ===== A position the arbiter restores: only the pieces that are put back are centred =====

  @Test
  void restoringLeavesAPieceOffTheCentreWhereItLiesAndCentresTheOnePutBack() {
    final int knight = idOn("g1");
    board.release(Side.WHITE, knight, x("g1") + 150, y("g1") - 120);
    final int pawn = idOn("a2");
    releaseOn(pawn, "a4");

    board.arrange(start);

    assertTrue(board.showsClearly(start));
    assertEquals(x("g1") + 150, piece(knight).x(), "nobody moved the knight");
    assertEquals(y("g1") - 120, piece(knight).y());
    final PlacedPiece back = piece(idOn("a2"));
    assertEquals(x("a2"), back.x(), "the arbiter puts the pawn back, centred");
    assertEquals(y("a2"), back.y());
    assertEquals(32, board.pieces().stream().map(PlacedPiece::id).distinct().count());
  }

  @Test
  void restoringAShownPositionMovesNothing() {
    board.release(Side.WHITE, idOn("g1"), x("g1") + 150, y("g1") - 120);
    board.release(Side.WHITE, idOn("d5"), x("d5") - 200, y("d5") + 90);
    final List<PlacedPiece> before = board.pieces();

    board.arrange(start);

    assertEquals(before, board.pieces());
  }

  @Test
  void restoringCentresAPieceThatLiesAcrossABorder() {
    final int pawn = idOn("d5");
    releaseOnLeftBorderOf(pawn, "e5");

    board.arrange(start);

    assertTrue(board.showsClearly(start));
    assertTrue(board.halfRemovedPiece(Side.WHITE).isEmpty());
    final PlacedPiece back = piece(idOn("d5"));
    assertEquals(x("d5"), back.x());
    assertEquals(y("d5"), back.y());
  }

  @Test
  void restoringPutsBackCentredAPieceThatWasTakenOffAlsoWhenItStoodOffTheCentre() {
    final int pawn = idOn("a2");
    board.release(Side.WHITE, pawn, x("a2") + 100, y("a2") + 100);
    assertTrue(board.release(Side.WHITE, pawn, -200, -200).offBoard());

    board.arrange(start);

    assertTrue(board.showsClearly(start));
    final PlacedPiece back = piece(idOn("a2"));
    assertEquals(x("a2"), back.x());
    assertEquals(y("a2"), back.y());
  }

  @Test
  void restoringACaptureCentresBothPiecesAndLeavesTheRest() {
    final int bishop = idOn("f1");
    board.release(Side.WHITE, bishop, x("f1") - 120, y("f1") + 60);
    final int capturer = idOn("e4");
    board.release(Side.WHITE, capturer, x("d5") + 130, y("d5"));
    assertEquals(31, board.pieces().size());

    board.arrange(start);

    assertTrue(board.showsClearly(start));
    assertEquals(32, board.pieces().size());
    assertEquals(Piece.WHITE_PAWN, piece(idOn("e4")).piece());
    assertEquals(x("e4"), piece(idOn("e4")).x());
    assertEquals(Piece.BLACK_PAWN, piece(idOn("d5")).piece());
    assertEquals(x("d5"), piece(idOn("d5")).x(), "not where the capturing pawn was let go");
    assertEquals(x("f1") - 120, piece(bishop).x());
  }

  // ===== What the hand did to a piece that stood on a square =====

  @Test
  void aPieceSetDownOnItsSquareIsTouchedAdjustedMovedAroundOrDisplaced() {
    final int knight = idOn("g1");
    final Release click = releaseOn(knight, "g1");
    assertEvent(click, BoardEventType.CLICK, "g1", null, Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(Handling.TOUCHED, click.handling(), "set down exactly where it stood");
    assertEquals(Handling.TOUCHED, board.release(Side.WHITE, knight, x("g1") + 80, y("g1")).handling(),
        "a shift of five pixels is a touch");

    final Release displaced = board.release(Side.WHITE, knight, x("g1") + 200, y("g1") - 100);
    assertEvent(displaced, BoardEventType.CLICK, "g1", null, Piece.WHITE_KNIGHT, Piece.NONE);
    assertEquals(Handling.DISPLACED, displaced.handling(), "farther from the centre than before");
    assertEquals(Handling.MOVED_AROUND, board.release(Side.WHITE, knight, x("g1") - 200, y("g1") + 100).handling(),
        "as far from the centre as before");
    assertEquals(Handling.ADJUSTED, board.release(Side.WHITE, knight, x("g1") + 20, y("g1")).handling(),
        "nearer to the centre than before");
  }

  @Test
  void aPieceTakenOffItsSquareIsPushedOffWithTheSquareItStoodOn() {
    final Release moved = releaseOn(idOn("g1"), "f3");
    assertEquals(Handling.PUSHED_OFF, moved.handling(), "onto another square");
    assertEquals(Square.parse("g1"), moved.home());
    final Release across = releaseOnLeftBorderOf(idOn("f2"), "g2");
    assertEquals(Handling.PUSHED_OFF, across.handling(), "between squares");
    assertEquals(Square.parse("f2"), across.home());
    final Release off = board.release(Side.WHITE, idOn("a2"), -300, y("a2"));
    assertEquals(Handling.PUSHED_OFF, off.handling(), "off the board");
    assertEquals(Square.parse("a2"), off.home());

    final int pawn = idOn("d2");
    board.release(Side.WHITE, pawn, x("d2") - 500, y("d2"));
    assertEquals(Handling.NONE, releaseOn(pawn, "d2").handling(),
        "a piece that lay between squares stood on no square");
    assertEquals(Handling.NONE, board.placeFromSide(Side.WHITE, 200, Piece.WHITE_QUEEN, x("d4"), y("d4")).handling(),
        "a piece from the side");
  }

  @Test
  void aPieceTheArbiterAskedToBeCorrectedIsNotRuledOnUntilItStandsOnItsSquareAgain() {
    final int knight = idOn("g1");
    releaseOn(knight, "f3");
    board.excuse(knight, Square.parse("g1"));
    assertEquals(Handling.NONE, releaseOn(knight, "h3").handling(), "still on its way back");
    assertEquals(Handling.NONE, releaseOn(knight, "g1").handling(), "back on its square");
    assertEquals(Handling.TOUCHED, releaseOn(knight, "g1").handling(), "from now on it is ruled on again");

    board.excuse(knight, Square.parse("g1"));
    board.startTurn();
    assertEquals(Handling.TOUCHED, releaseOn(knight, "g1").handling(), "a new turn: nothing is left to correct");
  }

  @Test
  void aPieceOverTheLineCountsForItsSquareAndIsReported() {
    final int pawn = idOn("c2");
    // Over the line to c5 by a little: the move c2-c4 for the rules, and a piece that is not inside its square.
    final Release move = board.release(Side.WHITE, pawn, x("c4"), y("c4") + 512 - RADIUS + 100);
    assertEvent(move, BoardEventType.DRAG_MOVE, "c2", "c4", Piece.WHITE_PAWN, Piece.NONE);
    assertTrue(piece(pawn).clear());
    assertFalse(piece(pawn).inside());
    assertFalse(board.hasUnclearPiece());
    assertEquals(List.of(pawn), board.piecesOverTheLine().stream().map(PlacedPiece::id).toList());
    // Placed inside the square, not centred: nothing is left to say.
    board.release(Side.WHITE, pawn, x("c4") + 250, y("c4") + 250);
    assertTrue(piece(pawn).inside());
    assertTrue(board.piecesOverTheLine().isEmpty());
  }

  // ===== A piece knocked off: two feet never overlap =====

  @Test
  void aPieceSetDownOverTheFootOfAnotherKnocksItOffAndItKeepsCountingOnItsSquare() {
    // The knight from g1 is let go between f2 and g2, nearer to f2: over the foot of the pawn on f2.
    final int knight = idOn("g1");
    final int pawn = idOn("f2");
    final Release release = board.release(Side.WHITE, knight, x("f2") + 420, y("f2"));
    assertEquals(List.of(new PlacementBoard.KnockedOff(pawn, Piece.WHITE_PAWN, Square.parse("f2"))), release.knockedOff());
    assertTrue(release.othersLeft());
    assertFalse(board.isOnBoard(pawn), "it lies at the side");
    assertEquals(31, board.pieces().size());
    assertEquals(Piece.WHITE_PAWN, board.countedPosition().get(Square.parse("f2")), "for the rules it still stands on f2");
    assertEquals(1, board.knockedOff().size());

    // The knight is taken away and the pawn is put back from the side: nothing happened for the rules.
    releaseOn(knight, "g1");
    final Release back = board.placeFromSide(Side.WHITE, 100, Piece.WHITE_PAWN, x("f2") + 50, y("f2"));
    assertTrue(back.event().isEmpty());
    assertTrue(back.knockedOff().isEmpty());
    assertTrue(board.knockedOff().isEmpty());
    assertTrue(board.showsClearly(start));
    assertEquals(32, board.pieces().size());
  }

  @Test
  void twoPiecesInsideNeighbouringSquaresNeverKnockEachOtherOff() {
    // As close as two feet inside their squares can be: both touch the line between f2 and g2.
    final Release pawn = board.release(Side.WHITE, idOn("f2"), x("f2") + 512 - RADIUS, y("f2"));
    assertTrue(pawn.knockedOff().isEmpty());
    final Release other = board.release(Side.WHITE, idOn("g2"), x("g2") - 512 + RADIUS, y("g2"));
    assertTrue(other.knockedOff().isEmpty());
    assertFalse(other.othersLeft());
    assertEquals(32, board.pieces().size());
  }

  @Test
  void aPiecePlacedOnTheSquareOfAnotherPieceCapturesItAndKnocksNothingOff() {
    final Release capture = releaseOn(idOn("e4"), "d5");
    assertEvent(capture, BoardEventType.DRAG_CAPTURE, "e4", "d5", Piece.WHITE_PAWN, Piece.BLACK_PAWN);
    assertTrue(capture.knockedOff().isEmpty());
    assertTrue(board.knockedOff().isEmpty());
  }

  @Test
  void aPiecePlacedOnTheSquareOfAKnockedOffOpponentsPieceCapturesIt() {
    // The bishop from f1 is let go between c5 and d5 over the foot of the black pawn on d5: knocked off.
    final int bishop = idOn("f1");
    final int victim = idOn("d5");
    final Release knocking = board.release(Side.WHITE, bishop, x("d5") - 420, y("d5"));
    assertEquals(List.of(new PlacementBoard.KnockedOff(victim, Piece.BLACK_PAWN, Square.parse("d5"))), knocking.knockedOff());
    // The bishop is then placed on d5: for the rules the capture of the pawn that still counted there.
    final Release capture = releaseOn(bishop, "d5");
    assertEvent(capture, BoardEventType.DRAG_CAPTURE, "f1", "d5", Piece.WHITE_BISHOP, Piece.BLACK_PAWN);
    assertTrue(board.knockedOff().isEmpty());
    assertEquals(Piece.WHITE_BISHOP, board.countedPosition().get(Square.parse("d5")));
  }

  @Test
  void aPieceThatCountsOnNoSquareSimplyGoesToTheSide() {
    // A queen from the side is let go between d4 and e4; a rook set down over her foot puts her to the side.
    board.placeFromSide(Side.WHITE, 200, Piece.WHITE_QUEEN, x("e4") - 512, y("e4") - 300);
    final Release rook = board.release(Side.WHITE, idOn("a1"), x("e4") - 512, y("e4") - 512);
    assertTrue(rook.knockedOff().isEmpty(), "nothing to put back");
    assertTrue(rook.othersLeft(), "the boards are shown that she left");
    assertFalse(board.isOnBoard(200));
    assertTrue(board.knockedOff().isEmpty());
  }

  @Test
  void whileAPositionIsRestoredAnOverlappedPieceGoesToTheSideAndNothingIsRuledOn() {
    final int knight = idOn("g1");
    final Release release = board.release(Side.WHITE, knight, x("f2") + 420, y("f2"), true);
    assertTrue(release.knockedOff().isEmpty());
    assertTrue(release.othersLeft());
    assertEquals(Handling.NONE, release.handling());
    assertEquals(Piece.NONE, board.countedPosition().get(Square.parse("f2")), "it does not count on its square");
    assertTrue(board.knockedOff().isEmpty());
  }

  @Test
  void aRestoredPositionPutsAKnockedOffPieceBackAndKeepsAPieceOverTheLine() {
    board.release(Side.WHITE, idOn("g1"), x("f2") + 420, y("f2"));
    final int pawn = idOn("c2");
    board.release(Side.WHITE, pawn, x("c2"), y("c2") + 512 - RADIUS + 100);
    board.arrange(start);
    assertTrue(board.knockedOff().isEmpty());
    assertTrue(board.showsClearly(start));
    assertEquals(32, board.pieces().size());
    assertEquals(y("c2") + 512 - RADIUS + 100, piece(pawn).y(), "on its square, though over the line: it stays");
  }

  // ===== J'adoube: the adjustment =====

  @Test
  void anAdjustmentMovesThePieceOnItsSquareAndIsNoEvent() {
    final int knight = idOn("g1");
    // Off the centre first, by an ordinary release; then straightened with J'adoube.
    board.release(Side.WHITE, knight, x("g1") + 200, y("g1") - 100);
    final PlacementBoard.Adjustment adjusted = board.adjust(knight, x("g1") + 30, y("g1") - 10);
    assertTrue(adjusted.accepted());
    assertEquals(x("g1") + 30, piece(knight).x());
    assertEquals(y("g1") - 10, piece(knight).y());
    assertTrue(piece(knight).clear());
    assertEquals(knight, board.pieces().get(board.pieces().size() - 1).id(), "set down last, it lies on top");
    assertTrue(board.showsClearly(start), "nothing changed for the rules");

    // An opponent's piece can be adjusted as well; as far from the centre as before is no worse.
    final int theirs = idOn("d5");
    board.release(Side.WHITE, theirs, x("d5") - 150, y("d5"));
    assertTrue(board.adjust(theirs, x("d5") + 150, y("d5")).accepted());
    assertTrue(board.adjust(theirs, x("d5"), y("d5")).accepted());
  }

  @Test
  void anAdjustmentThatLeavesThePieceWorseCentredIsUndone() {
    final int knight = idOn("g1");
    final PlacementBoard.Adjustment undone = board.adjust(knight, x("g1") + 200, y("g1") - 100);
    assertFalse(undone.accepted());
    assertEquals(PlacementBoard.Undone.WORSE, undone.undone());
    assertEquals(x("g1"), piece(knight).x(), "it lies where it lay");
    assertEquals(y("g1"), piece(knight).y());
  }

  @Test
  void anAdjustmentThatWouldPutTheFootOnAnotherFootIsUndone() {
    // The pawn on f2 lies over the line towards g2; the pawn on g2, off its centre towards f2, cannot be centred
    // better by a spot that touches it.
    final int f2 = idOn("f2");
    board.release(Side.WHITE, f2, x("f2") + 512 - RADIUS + 100, y("f2"));
    final int g2 = idOn("g2");
    board.release(Side.WHITE, g2, x("g2") - 100, y("g2") + 280);
    final PlacementBoard.Adjustment undone = board.adjust(g2, x("g2") - 250, y("g2"));
    assertFalse(undone.accepted());
    assertEquals(PlacementBoard.Undone.ON_ANOTHER_PIECE, undone.undone());
    assertEquals(32, board.pieces().size(), "nothing is pushed and nothing is knocked off");
    // Centred it is clear of the other foot, as the measure guarantees.
    assertTrue(board.adjust(g2, x("g2"), y("g2")).accepted());
  }

  @Test
  void anAdjustmentThatLeavesTheSquareIsUndone() {
    final int knight = idOn("g1");
    for (final int[] to : new int[][] { { x("f3"), y("f3") }, { x("g1") - 500, y("g1") }, { -300, y("g1") } }) {
      final PlacementBoard.Adjustment undone = board.adjust(knight, to[0], to[1]);
      assertFalse(undone.accepted());
      assertEquals(PlacementBoard.Undone.OFF_ITS_SQUARE, undone.undone());
      assertEquals(x("g1"), undone.x(), "it lies where it lay");
      assertEquals(y("g1"), undone.y());
      assertEquals(x("g1"), piece(knight).x());
    }
    assertEquals(32, board.pieces().size());
    assertTrue(board.showsClearly(start));
  }

  @Test
  void aPieceThatLiesUnclearCannotBeAdjusted() {
    final int knight = idOn("g1");
    releaseOnLeftBorderOf(knight, "g3");
    final PlacementBoard.Adjustment undone = board.adjust(knight, x("g1"), y("g1"));
    assertFalse(undone.accepted());
    assertEquals(PlacementBoard.Undone.UNCLEAR_PIECE, undone.undone());
    assertEquals(x("g3") - 512, piece(knight).x(), "it lies where it lay, across the border");
    assertThrows(IllegalArgumentException.class, () -> board.adjust(999, 0, 0), "an unknown number");
  }

  // ===== A piece the arbiter asked to be placed inside its square =====

  /** Just over the line: less than the margin. */
  private static final int OVER = 512 - RADIUS + 100;

  private int askedInsideOnE4() {
    final int pawn = idOn("e4");
    board.release(Side.WHITE, pawn, x("e4") + OVER, y("e4"));
    board.askInside(piece(pawn));
    assertTrue(board.isExcused(pawn));
    return pawn;
  }

  @Test
  void shiftingAPieceAskedInsideIsNotRuledOnUntilItIsInside() {
    final int pawn = askedInsideOnE4();
    assertEquals(Handling.NONE, board.release(Side.WHITE, pawn, x("e4") + OVER - 60, y("e4")).handling());
    assertTrue(board.isExcused(pawn), "still over the line");
    assertEquals(Handling.NONE, board.release(Side.WHITE, pawn, x("e4") + 200, y("e4")).handling());
    assertFalse(board.isExcused(pawn), "inside: that was asked for");
    assertEquals(Handling.ADJUSTED, board.release(Side.WHITE, pawn, x("e4"), y("e4")).handling());
  }

  @Test
  void takingAPieceAskedInsideOffItsSquareIsRuledOnAndTheRequestStays() {
    final int pawn = askedInsideOnE4();
    assertEquals(Handling.PUSHED_OFF, releaseOn(pawn, "e5").handling());
    board.excuse(pawn, Square.parse("e4"));
    assertEquals(Handling.NONE, releaseOn(pawn, "e6").handling(), "on its way back");
    assertEquals(Handling.NONE, board.release(Side.WHITE, pawn, x("e4") + OVER, y("e4")).handling());
    assertEquals(Handling.NONE, releaseOn(pawn, "e4").handling(), "back, and still to be placed inside");
    assertEquals(Handling.TOUCHED, releaseOn(pawn, "e4").handling());
  }

  @Test
  void theRequestToPlaceAPieceInsideOutlivesARestorationAndEndsWithTheTurnAndWithJadoube() {
    final int pawn = askedInsideOnE4();
    board.arrange(start);
    assertTrue(board.isExcused(pawn), "the restoration left the pawn over the line");
    assertTrue(board.adjust(pawn, x("e4"), y("e4")).accepted());
    assertFalse(board.isExcused(pawn));

    final int again = askedInsideOnE4();
    board.startTurn();
    assertFalse(board.isExcused(again));
  }

  @Test
  void whileAPositionIsRestoredOnlyWhatStandsOnTheBoardCounts() {
    final int knight = idOn("g1");
    board.release(Side.WHITE, knight, x("f2") + 420, y("f2"));
    assertEquals(1, board.knockedOff().size());
    board.startRestoring();
    assertTrue(board.knockedOff().isEmpty());
    board.release(Side.WHITE, knight, x("g1"), y("g1"), true);
    assertFalse(board.showsClearly(start), "the pawn from f2 is at the side");
    board.placeFromSide(Side.WHITE, 100, Piece.WHITE_PAWN, x("f2"), y("f2"), true);
    assertTrue(board.showsClearly(start));
  }
}
