// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponse;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponseType;
import io.github.dlbbld.otbchess.core.BitboardPositions;
import io.github.dlbbld.otbchess.core.UpdateSquare;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.game.GameSession.JadoubeKind;
import io.github.dlbbld.otbchess.game.GameSession.JadoubeOutcome;
import io.github.dlbbld.otbchess.game.GameSession.PlacementLadder;
import io.github.dlbbld.otbchess.game.model.GameResultType;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.game.model.TimeControl;
import io.github.dlbbld.otbchess.placement.PlacementBoard;
import io.github.dlbbld.otbchess.placement.PlacementBoard.PlacedPiece;

/**
 * J'adoube (free placement, E-005; FIDE 4.2.1): the button in the own time and in the opponent's time, when a
 * J'adoube that was not used ends, and the ruling for a piece adjusted without it once the move is made.
 */
class TestJadoube {

  private GameSession session;
  private long time;

  @BeforeEach
  void start() {
    session = new GameSession(new TimeControl(600000, 0), 3, true);
    session.startGame();
  }

  private BitboardPosition afterE4() {
    return BitboardPositions.from(session.getPositionBeforeTurn()).createChangedPosition(Square.E2, Piece.NONE)
        .createChangedPosition(Square.E4, Piece.WHITE_PAWN).build();
  }

  private void playE4WithoutPressing() {
    session.recordEvent(Side.WHITE, BoardEvent.dragMove(Square.E2, Square.E4, Piece.WHITE_PAWN, time++));
    assertTrue(session.isMoveMade());
  }

  private void restartClock() {
    assertTrue(session.isUnclearPlacementPause(), "the board is locked for the call");
    assertTrue(session.resumeAfterPressWithoutMove(session.getPressWithoutMovePauseId()));
    assertEquals(Side.WHITE, session.getClock().getRunningFor());
  }

  // ===== The button =====

  @Test
  void inTheOwnTimeJadoubeIsSaidOnceAndUsedUpByOnePiece() {
    final JadoubeOutcome said = session.pressJadoube(Side.WHITE);
    assertEquals(JadoubeKind.ARMED, said.kind());
    assertEquals("White: J'adoube.", said.message());
    assertTrue(session.isJadoubeArmed());
    assertEquals(JadoubeKind.IGNORED, session.pressJadoube(Side.WHITE).kind(), "it is said already");

    assertFalse(session.useJadoube(Side.BLACK), "only the player to move adjusts");
    assertTrue(session.useJadoube(Side.WHITE));
    assertFalse(session.isJadoubeArmed(), "one J'adoube, one piece");
    assertFalse(session.useJadoube(Side.WHITE));

    assertEquals(JadoubeKind.ARMED, session.pressJadoube(Side.WHITE).kind(), "every adjustment needs a new one");
  }

  @Test
  void jadoubeCanBeSaidAfterAPieceWasTouchedOrMoved() {
    session.recordEvent(Side.WHITE, BoardEvent.click(Square.E2, Piece.WHITE_PAWN, time++));
    assertEquals(JadoubeKind.ARMED, session.pressJadoube(Side.WHITE).kind());
    assertTrue(session.useJadoube(Side.WHITE));
    playE4WithoutPressing();
    assertEquals(JadoubeKind.ARMED, session.pressJadoube(Side.WHITE).kind());
  }

  @Test
  void anUnusedJadoubeEndsWithTheClockPress() {
    session.pressJadoube(Side.WHITE);
    playE4WithoutPressing();
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, session.pressClockButton(Side.WHITE, afterE4()).type());
    assertFalse(session.isJadoubeArmed());
    assertFalse(session.useJadoube(Side.BLACK), "it does not pass to the opponent");
  }

  @Test
  void anUnusedJadoubeEndsWithARulingThatPausesTheGame() {
    session.pressJadoube(Side.WHITE);
    // A clock press without a move: the arbiter stops the clock.
    assertEquals(ArbiterResponseType.ILLEGAL_MOVE,
        session.pressClockButton(Side.WHITE, session.getPositionBeforeTurn()).type());
    assertFalse(session.isJadoubeArmed());

    assertTrue(session.resumeAfterPressWithoutMove(session.getPressWithoutMovePauseId()));
    session.pressJadoube(Side.WHITE);
    // The opponent presses White's clock: the arbiter stops it for the admonishment.
    assertTrue(session.pressOpponentClock(Side.BLACK).offense());
    assertFalse(session.isJadoubeArmed());
  }

  @Test
  void theButtonArmsNothingWhileTheGameIsPaused() {
    session.pressClockButton(Side.WHITE, session.getPositionBeforeTurn()); // press without a move: paused
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    assertEquals(JadoubeKind.PAUSED, session.pressJadoube(Side.WHITE).kind());
    assertFalse(session.isJadoubeArmed());
    assertEquals(JadoubeKind.PAUSED, session.pressJadoube(Side.BLACK).kind(), "and costs the opponent nothing");
    assertEquals(0, session.getJadoubeWrongTimeCount(Side.BLACK));
  }

  @Test
  void inTheOpponentsTimeNothingIsArmedAndTheThirdPressLosesTheGame() {
    final JadoubeOutcome first = session.pressJadoube(Side.BLACK);
    assertEquals(JadoubeKind.WRONG_TIME, first.kind());
    assertEquals("You can only adjust pieces in your own time.", first.message());
    assertEquals("Your opponent said J'adoube in your time.", first.opponentInfo());
    assertFalse(session.isJadoubeArmed());
    assertEquals(Side.WHITE, session.getClock().getRunningFor(), "no pause");

    final JadoubeOutcome second = session.pressJadoube(Side.BLACK);
    assertEquals("You can only adjust pieces in your own time. Warning: the next time you lose the game.",
        second.message());
    assertEquals("Your opponent said J'adoube in your time and has been warned: the next time loses them the"
        + " game.", second.opponentInfo());
    assertEquals(GameState.IN_PROGRESS, session.getState());

    final JadoubeOutcome third = session.pressJadoube(Side.BLACK);
    assertEquals(JadoubeKind.WRONG_TIME_GAME_LOST, third.kind());
    assertNull(third.message());
    assertEquals(GameState.ENDED, session.getState());
    assertEquals(GameResultType.JADOUBE_WRONG_TIME_GAME_LOST, session.getResult().type());
    assertEquals(Side.WHITE, session.getResult().winner());
    assertEquals(Side.BLACK, session.getTerminationActor());
    assertEquals(JadoubeKind.IGNORED, session.pressJadoube(Side.WHITE).kind(), "the game is over");
  }

  @Test
  void theLadderForTheOpponentsTimeIsPerPlayer() {
    session.pressJadoube(Side.BLACK);
    session.pressJadoube(Side.BLACK);
    playE4WithoutPressing();
    session.pressClockButton(Side.WHITE, afterE4());
    assertEquals(JadoubeKind.WRONG_TIME, session.pressJadoube(Side.WHITE).kind());
    assertEquals(1, session.getJadoubeWrongTimeCount(Side.WHITE));
    assertEquals(2, session.getJadoubeWrongTimeCount(Side.BLACK));
    assertEquals(JadoubeKind.ARMED, session.pressJadoube(Side.BLACK).kind(), "in the own time it is said");
  }

  // ===== Handling a piece without J'adoube, after the move is made (R3, R4) =====

  private Optional<ArbiterResponse> handle(Side side, boolean moveWasMade, PlacementBoard.Handling handling,
      Piece piece, Square square) {
    return session.ruleOnHandling(side, moveWasMade, handling, piece, square, List.of());
  }

  private Optional<ArbiterResponse> adjustWithoutJadoube() {
    return handle(Side.WHITE, true, PlacementBoard.Handling.ADJUSTED, Piece.WHITE_PAWN, Square.NONE);
  }

  @Test
  void beforeTheMoveIsMadeAHandledPieceIsNotRuledOn() {
    assertFalse(session.isMoveMade());
    assertTrue(handle(Side.WHITE, false, PlacementBoard.Handling.ADJUSTED, Piece.WHITE_PAWN, Square.NONE).isEmpty(),
        "it is a touch, as in every game");
    assertEquals(0, session.getAdjustedWithoutJadoubeCount(Side.WHITE));
  }

  @Test
  void afterTheMoveIsMadeAdjustingWithoutJadoubeIsCalledAtOnceOnALadderOfFive() {
    playE4WithoutPressing();
    final ArbiterResponse first = adjustWithoutJadoube().orElseThrow();
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, first.type());
    assertEquals("You cannot adjust pieces without saying J'adoube.", first.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent adjusted a piece without saying J'adoube."),
        first.renderedOpponentMessage());
    assertEquals(Side.NONE, session.getClock().getRunningFor(), "the game is paused for the call");
    assertTrue(adjustWithoutJadoube().isEmpty(), "nothing is ruled on in the pause");
    restartClock();
    assertTrue(session.isMoveMade(), "the move stands");

    assertEquals("You cannot adjust pieces without saying J'adoube.",
        adjustWithoutJadoube().orElseThrow().renderedPlayerMessage());
    restartClock();
    final ArbiterResponse third = adjustWithoutJadoube().orElseThrow();
    assertEquals("You cannot adjust pieces without saying J'adoube. The next time you will be warned.",
        third.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent adjusted a piece without saying J'adoube."),
        third.renderedOpponentMessage());
    restartClock();
    final ArbiterResponse fourth = adjustWithoutJadoube().orElseThrow();
    assertEquals("You cannot adjust pieces without saying J'adoube. Warning: the next time you lose the game.",
        fourth.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent adjusted a piece without saying J'adoube. Your opponent has been warned:"
        + " the next time loses them the game."), fourth.renderedOpponentMessage());
    restartClock();

    final ArbiterResponse fifth = adjustWithoutJadoube().orElseThrow();
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST, fifth.type());
    assertEquals(GameResultType.ADJUSTED_WITHOUT_JADOUBE_GAME_LOST, session.getResult().type());
    assertEquals(Side.BLACK, session.getResult().winner());
    assertEquals(Side.WHITE, session.getTerminationActor());
    assertEquals(0, session.getUnclearPlacementCount(Side.WHITE), "a ladder of its own");
    assertEquals(0, session.getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));
  }

  @Test
  void aTouchAnAdjustmentAndAPieceMovedAroundShareTheLadderAndHaveACallEach() {
    playE4WithoutPressing();
    assertEquals("You cannot touch pieces without saying J'adoube.",
        handle(Side.WHITE, true, PlacementBoard.Handling.TOUCHED, Piece.WHITE_KNIGHT, Square.NONE).orElseThrow()
            .renderedPlayerMessage());
    restartClock();
    final ArbiterResponse around = handle(Side.WHITE, true, PlacementBoard.Handling.MOVED_AROUND,
        Piece.BLACK_PAWN, Square.NONE).orElseThrow();
    assertEquals("Do not move your pieces around.", around.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent moved a piece around on its square."), around.renderedOpponentMessage());
    restartClock();
    assertEquals(2, session.getPlacementLadderCount(PlacementLadder.HANDLING, Side.WHITE));
  }

  @Test
  void displacingAPieceIsCalledOnALadderOfThree() {
    playE4WithoutPressing();
    final ArbiterResponse first = handle(Side.WHITE, true, PlacementBoard.Handling.DISPLACED, Piece.WHITE_KNIGHT,
        Square.NONE).orElseThrow();
    assertEquals("You may not displace pieces.", first.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent displaced a piece."), first.renderedOpponentMessage());
    restartClock();
    // Pushed off its square, it has to be put back: another piece, and the piece that was moved.
    assertEquals("You may not displace pieces. Put your knight back on b1. Warning: the next time you lose the"
        + " game.", handle(Side.WHITE, true, PlacementBoard.Handling.PUSHED_OFF, Piece.WHITE_KNIGHT, Square.B1)
            .orElseThrow().renderedPlayerMessage());
    restartClock();
    final ArbiterResponse third = handle(Side.WHITE, true, PlacementBoard.Handling.PUSHED_OFF, Piece.WHITE_PAWN,
        Square.E4).orElseThrow();
    assertEquals("You have already released your pawn on e4. Put it back on e4.", third.renderedPlayerMessage());
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST, third.type());
    assertEquals(GameResultType.DISPLACED_PIECE_GAME_LOST, session.getResult().type());
    assertEquals(0, session.getAdjustedWithoutJadoubeCount(Side.WHITE), "a ladder of its own");
  }

  @Test
  void anOpponentsPiecePushedOffItsSquareIsNamedAsTheirs() {
    playE4WithoutPressing();
    assertEquals("You may not displace pieces. Put your opponent's knight back on b8.",
        handle(Side.WHITE, true, PlacementBoard.Handling.PUSHED_OFF, Piece.BLACK_KNIGHT, Square.B8).orElseThrow()
            .renderedPlayerMessage());
  }

  @Test
  void aKnockedOffPieceIsCalledAtOnceAlsoBeforeTheMoveOnALadderOfFive() {
    final List<PlacementBoard.KnockedOff> pawn = List
        .of(new PlacementBoard.KnockedOff(12, Piece.WHITE_PAWN, Square.D2));
    final ArbiterResponse first = session.ruleOnHandling(Side.WHITE, false, PlacementBoard.Handling.NONE,
        Piece.WHITE_BISHOP, Square.NONE, pawn).orElseThrow();
    assertEquals("You knocked your pawn off d2. Put it back on d2.", first.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent knocked a piece off the board."), first.renderedOpponentMessage());
    assertEquals(Side.NONE, session.getClock().getRunningFor(), "the game is paused for the call");
    restartClock();
    // Still not back at the clock press: the call again, and it counts again.
    final ArbiterResponse atThePress = session.pressClockButton(Side.WHITE, session.getPositionBeforeTurn(),
        new GameSession.PlacementReport(List.of(), List.of(), pawn));
    assertEquals("You knocked your pawn off d2. Put it back on d2.", atThePress.renderedPlayerMessage());
    assertEquals(2, session.getPlacementLadderCount(PlacementLadder.KNOCKED_OFF, Side.WHITE));
    restartClock();
    final List<PlacementBoard.KnockedOff> theirs = List
        .of(new PlacementBoard.KnockedOff(20, Piece.BLACK_PAWN, Square.D5));
    assertEquals("You knocked your opponent's pawn off d5. Put it back on d5. The next time you will be warned.",
        session.ruleOnHandling(Side.WHITE, false, PlacementBoard.Handling.NONE, Piece.WHITE_BISHOP, Square.NONE,
            theirs).orElseThrow().renderedPlayerMessage());
  }

  @Test
  void oneReleaseThatDisplacesAndKnocksOffIsOneCallThatCountsOnBothLadders() {
    playE4WithoutPressing();
    final ArbiterResponse call = session.ruleOnHandling(Side.WHITE, true, PlacementBoard.Handling.DISPLACED,
        Piece.WHITE_KNIGHT, Square.NONE,
        List.of(new PlacementBoard.KnockedOff(12, Piece.WHITE_PAWN, Square.D2))).orElseThrow();
    assertEquals("You may not displace pieces. You knocked your pawn off d2. Put it back on d2.",
        call.renderedPlayerMessage());
    assertEquals(1, session.getPlacementLadderCount(PlacementLadder.DISPLACING, Side.WHITE));
    assertEquals(1, session.getPlacementLadderCount(PlacementLadder.KNOCKED_OFF, Side.WHITE));
  }

  @Test
  void afterTheCallTheMoveIsAcceptedWithTheClockPress() {
    playE4WithoutPressing();
    adjustWithoutJadoube();
    restartClock();
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, session.pressClockButton(Side.WHITE, afterE4()).type());
    assertEquals(1, session.getAdjustedWithoutJadoubeCount(Side.WHITE), "the count stays for the whole game");
  }

  @Test
  void onlyThePlayerToMoveIsRuledOn() {
    playE4WithoutPressing();
    assertTrue(handle(Side.BLACK, true, PlacementBoard.Handling.ADJUSTED, Piece.BLACK_PAWN, Square.NONE).isEmpty());
  }

  // ===== R1: a piece that counts for its square but is not inside it =====

  private static PlacedPiece overTheLine(int id, Piece piece, Square square) {
    return new PlacedPiece(id, piece, 0, 0, square, square, true, List.of(square), false);
  }

  private ArbiterResponse pressWithOverTheLine(BitboardPosition position, PlacedPiece... pieces) {
    return session.pressClockButton(Side.WHITE, position,
        new GameSession.PlacementReport(List.of(), List.of(pieces), List.of()));
  }

  @Test
  void aPieceOverTheLineIsCalledAtTheClockPressAndTheTurnDoesNotPass() {
    playE4WithoutPressing();
    final ArbiterResponse call = pressWithOverTheLine(afterE4(), overTheLine(13, Piece.WHITE_PAWN, Square.E4));
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, call.type());
    assertEquals("Your pawn is on e4. Place it inside the square.", call.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent's pawn is on e4, but not inside the square."),
        call.renderedOpponentMessage());
    assertEquals(Side.NONE, session.getClock().getRunningFor(), "the game is paused for the call");
    assertEquals(Side.WHITE, session.getHavingMove(), "the turn has not passed");
    assertTrue(session.isMoveMade(), "the move stands");
    restartClock();
    assertEquals(Side.WHITE, session.getClock().getRunningFor(), "corrected on the own running clock");
    // Inside the square now: the move is taken.
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, session.pressClockButton(Side.WHITE, afterE4()).type());
    assertEquals(1, session.getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.WHITE));
    assertEquals(0, session.getUnclearPlacementCount(Side.WHITE), "a ladder of its own");
  }

  @Test
  void everyPressWithAPieceStillOverTheLineCountsAndTheFifthLosesTheGame() {
    playE4WithoutPressing();
    final PlacedPiece pawn = overTheLine(13, Piece.WHITE_PAWN, Square.E4);
    final String call = "Your pawn is on e4. Place it inside the square.";
    assertEquals(call, pressWithOverTheLine(afterE4(), pawn).renderedPlayerMessage());
    restartClock();
    assertEquals(call, pressWithOverTheLine(afterE4(), pawn).renderedPlayerMessage());
    restartClock();
    assertEquals(call + " The next time you will be warned.",
        pressWithOverTheLine(afterE4(), pawn).renderedPlayerMessage());
    restartClock();
    final ArbiterResponse fourth = pressWithOverTheLine(afterE4(), pawn);
    assertEquals(call + " Warning: the next time you lose the game.", fourth.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent's pawn is on e4, but not inside the square. Your opponent has been"
        + " warned: the next time loses them the game."), fourth.renderedOpponentMessage());
    restartClock();
    final ArbiterResponse fifth = pressWithOverTheLine(afterE4(), pawn);
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST, fifth.type());
    assertEquals(GameResultType.NOT_INSIDE_SQUARE_GAME_LOST, session.getResult().type());
    assertEquals(Side.BLACK, session.getResult().winner());
  }

  @Test
  void severalPiecesOverTheLineAreNamedInOneCallAlsoAnOpponentsPiece() {
    playE4WithoutPressing();
    final ArbiterResponse call = pressWithOverTheLine(afterE4(), overTheLine(13, Piece.WHITE_PAWN, Square.E4),
        overTheLine(20, Piece.BLACK_PAWN, Square.D7));
    assertEquals("Your pawn is on e4 and your opponent's pawn is on d7. Place them inside their squares.",
        call.renderedPlayerMessage());
    assertEquals(Optional.of("Your opponent's pawn is on e4 and your pawn is on d7, but not inside their squares."),
        call.renderedOpponentMessage());
    assertEquals(1, session.getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.WHITE), "it counts once");
  }

  @Test
  void anIllegalMoveIsRuledOnBeforeAPieceOverTheLine() {
    // The pawn from e2 stands on e5: no legal move. The ruling is the illegal move; nothing is said about the line.
    session.recordEvent(Side.WHITE, BoardEvent.dragMove(Square.E2, Square.E5, Piece.WHITE_PAWN, 1));
    final BitboardPosition illegal = BitboardPositions.withUpdates(session.getPositionBeforeTurn(),
        List.of(new UpdateSquare(Square.E2, Piece.NONE), new UpdateSquare(Square.E5, Piece.WHITE_PAWN)));
    final ArbiterResponse ruling = pressWithOverTheLine(illegal, overTheLine(13, Piece.WHITE_PAWN, Square.E5));
    assertEquals(ArbiterResponseType.ILLEGAL_MOVE, ruling.type());
    assertEquals(0, session.getPlacementLadderCount(PlacementLadder.OVER_THE_LINE, Side.WHITE));
  }

  @Test
  void theStepsOfALadderCanBeSetForATest() {
    session.setPlacementLadderSteps(PlacementLadder.OVER_THE_LINE, 1);
    playE4WithoutPressing();
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST,
        pressWithOverTheLine(afterE4(), overTheLine(13, Piece.WHITE_PAWN, Square.E4)).type());
    assertEquals(5, PlacementLadder.OVER_THE_LINE.defaultSteps());
    assertEquals(5, PlacementLadder.HANDLING.defaultSteps());
    assertEquals(3, PlacementLadder.DISPLACING.defaultSteps());
    assertEquals(5, PlacementLadder.KNOCKED_OFF.defaultSteps());
  }

  // ===== J'adoube in a pause =====

  @Test
  void jadoubeInAPauseIsAnsweredAndArmsNothingForEitherPlayer() {
    playE4WithoutPressing();
    adjustWithoutJadoube();
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    for (final Side side : new Side[] { Side.WHITE, Side.BLACK }) {
      final GameSession.JadoubeOutcome outcome = session.pressJadoube(side);
      assertEquals(JadoubeKind.PAUSED, outcome.kind());
      assertEquals("The game is paused. You can only adjust pieces while your clock is running.",
          outcome.message());
    }
    assertFalse(session.isJadoubeArmed());
    assertEquals(0, session.getJadoubeWrongTimeCount(Side.BLACK), "nothing is counted");
    restartClock();
    assertEquals(JadoubeKind.ARMED, session.pressJadoube(Side.WHITE).kind(), "with the clock running it is said");
  }

  // ===== The pause after a clock press without a move =====

  @Test
  void aCallInThePauseAfterAPressWithoutAMoveCountsAndTakesThePlaceOfThatPause() {
    session.setPlacementLadderSteps(PlacementLadder.HANDLING, 2);
    session.pressClockButton(Side.WHITE, session.getPositionBeforeTurn());
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    final long firstPause = session.getPressWithoutMovePauseId();
    playE4WithoutPressing(); // the board stays usable, and the move counts
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, adjustWithoutJadoube().orElseThrow().type());
    assertFalse(session.resumeAfterPressWithoutMove(firstPause), "the timer of the first pause does nothing");
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    restartClock();
    assertTrue(session.pressOpponentClock(Side.BLACK).offense());
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT_GAME_LOST, adjustWithoutJadoube().orElseThrow().type());
    assertEquals(GameResultType.ADJUSTED_WITHOUT_JADOUBE_GAME_LOST, session.getResult().type());
  }

  @Test
  void withTheReadyQuestionACallInThePauseAsksItAnew() {
    session = new GameSession(new TimeControl(600000, 0), 3, false);
    session.startGame();
    session.pressClockButton(Side.WHITE, session.getPositionBeforeTurn());
    assertTrue(session.isWaitingForReady());
    session.playerReady(Side.BLACK);
    playE4WithoutPressing();
    assertEquals(ArbiterResponseType.UNCLEAR_PLACEMENT, adjustWithoutJadoube().orElseThrow().type());
    assertTrue(session.isWaitingForReady());
    session.playerReady(Side.WHITE);
    assertEquals(Side.NONE, session.getClock().getRunningFor(), "Black has to say it again");
    session.playerReady(Side.BLACK);
    assertEquals(Side.WHITE, session.getClock().getRunningFor());
  }
}
