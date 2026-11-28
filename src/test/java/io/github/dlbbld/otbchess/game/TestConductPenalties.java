// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.Board;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.arbiter.ArbiterResponseType;
import io.github.dlbbld.otbchess.core.BitboardPositions;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.game.ConductLadder.Stage;
import io.github.dlbbld.otbchess.game.GameSession.ConductPenalty;
import io.github.dlbbld.otbchess.game.model.Conduct;
import io.github.dlbbld.otbchess.game.model.GameResultType;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.game.model.TimeControl;

/**
 * The arbiter's penalties for offensive behaviour (E-006, A-013): cases L-01 to L-15 and R-01 to R-09 of
 * docs/e-006-advice-test-cases.md, as far as the game decides them. The verdict is given; only the counting and the
 * consequence are tested here.
 */
class TestConductPenalties {

  private static final TimeControl TIME = new TimeControl(15 * 60 * 1000L, 10 * 1000L);
  /** White has king and queen, Black a bare king: Black could never mate. */
  private static final String BARE_BLACK_KING = "4k3/8/8/8/8/8/8/3QK3 w - - 0 1";

  private static GameSession started() {
    final GameSession session = new GameSession(TIME);
    session.startGame();
    return session;
  }

  private static GameSession startedFrom(String fen, TimeControl time) {
    final GameSession session = new GameSession(time, 2, true, Board.fromFenStrict(fen));
    session.startGame();
    return session;
  }

  private static void play(GameSession session, Square from, Square to, Piece piece) {
    final Side side = session.getHavingMove();
    final BitboardPosition after = BitboardPositions.from(session.getBoard().getBitboardPosition())
        .createChangedPosition(from, Piece.NONE).createChangedPosition(to, piece).build();
    session.recordEvent(side, BoardEvent.dragMove(from, to, piece, 0));
    session.pressClockButton(side, after);
  }

  // ===== The stages by themselves =====

  @Test
  void theLadderCountsOffensesOnly() {
    final ConductLadder ladder = new ConductLadder();
    assertEquals(0, ladder.offenses());
    assertEquals(Stage.NOTICE, ladder.commit(Conduct.MODERATE));
    assertEquals(Stage.WARNING, ladder.commit(Conduct.MODERATE));
    assertEquals(Stage.LAST, ladder.commit(Conduct.MODERATE));
    assertEquals(3, ladder.offenses());
    // Past the last stage every offense is at the last stage.
    assertEquals(Stage.LAST, ladder.commit(Conduct.MODERATE));
    assertThrows(IllegalArgumentException.class, () -> new ConductLadder().commit(Conduct.NONE));
  }

  @Test
  void aGrossOffenseLeavesThePlayerAtTheLastStage() {
    for (final Conduct gross : new Conduct[] { Conduct.GROSS, Conduct.GROSS_REPORTABLE }) {
      final ConductLadder ladder = new ConductLadder();
      assertEquals(Stage.LAST, ladder.commit(gross));
      assertEquals(Stage.LAST, ladder.commit(Conduct.MODERATE));
    }
  }

  @Test
  void theWordingNamesWhatTheNextOffenseCosts() {
    assertEquals("This was an offense. Your next offense will get a warning.",
        ConductLadder.wording(Stage.NOTICE, Conduct.MODERATE, true));
    assertEquals("Warning. Your next offense will lose the game.",
        ConductLadder.wording(Stage.WARNING, Conduct.MODERATE, true));
    assertEquals("Do not use explicit language. Warning: your next offense will lose the game.",
        ConductLadder.wording(Stage.WARNING, Conduct.EXTREME, true));
    // Without a running game there is no game to lose.
    assertEquals("Warning. After your next offense the arbiter will end the conversation.",
        ConductLadder.wording(Stage.WARNING, Conduct.MODERATE, false));
    assertEquals("Do not use explicit language. Warning: after your next offense the arbiter will end the"
        + " conversation.", ConductLadder.wording(Stage.WARNING, Conduct.EXTREME, false));
    assertEquals("The arbiter has ended the conversation. Offensive behaviour.",
        ConductLadder.wording(Stage.LAST, Conduct.GROSS, false));
  }

  // ===== L: counting in a game =====

  /** L-01, L-02, L-03, L-11, R-01. */
  @Test
  void threeOffensesAreNoticeWarningAndTheLossOfTheGame() {
    final GameSession session = started();

    final ConductPenalty notice = session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.NOTICE, notice.stage());
    assertEquals("This was an offense. Your next offense will get a warning.", notice.playerMessage());
    assertEquals("The arbiter told your opponent that their language was an offense.", notice.opponentInfo());
    assertFalse(notice.gameLost());
    assertEquals(GameState.IN_PROGRESS, session.getState());

    final ConductPenalty warning = session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.WARNING, warning.stage());
    assertEquals("Warning. Your next offense will lose the game.", warning.playerMessage());
    assertEquals("Your opponent received a warning for offensive behaviour.", warning.opponentInfo());
    assertEquals(GameState.IN_PROGRESS, session.getState());
    assertEquals(Side.WHITE, session.getClock().getRunningFor());

    final ConductPenalty lost = session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.LAST, lost.stage());
    assertTrue(lost.gameLost());
    assertFalse(lost.conversationEnded());
    assertEquals("White loses the game. Offensive behaviour.", lost.playerMessage());
    // The result speaks to the opponent.
    assertNull(lost.opponentInfo());
    assertEquals(GameState.ENDED, session.getState());
    assertEquals(GameResultType.OFFENSIVE_BEHAVIOUR_GAME_LOST, session.getResult().type());
    assertEquals(Side.BLACK, session.getResult().winner());
    assertEquals("White loses the game. Offensive behaviour.", session.getResult().description());
    assertEquals(Side.WHITE, session.getTerminationActor());
    // Both clocks stop.
    assertEquals(Side.NONE, session.getClock().getRunningFor());
    assertEquals(3, session.getConductOffenses(Side.WHITE));
  }

  /** L-04, L-05. */
  @Test
  void aGrossOffenseLosesTheGameAtOnce() {
    final GameSession first = started();
    final ConductPenalty lost = first.penaliseConduct(Side.BLACK, Conduct.GROSS);
    assertTrue(lost.gameLost());
    assertEquals("Black loses the game. Offensive behaviour.", lost.playerMessage());
    assertEquals(Side.WHITE, first.getResult().winner());

    final GameSession afterNotice = started();
    afterNotice.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertTrue(afterNotice.penaliseConduct(Side.WHITE, Conduct.GROSS).gameLost());
  }

  /** Q15, C-16, C-17. */
  @Test
  void aThreatOrADiscriminatoryInsultLosesTheGameWithTheNoteOnReporting() {
    final GameSession session = started();
    final ConductPenalty lost = session.penaliseConduct(Side.WHITE, Conduct.GROSS_REPORTABLE);
    assertTrue(lost.gameLost());
    assertEquals("White loses the game. Offensive behaviour. This is not tolerated in chess; see the FIDE rules of"
        + " ethics. At a tournament such behaviour would be reported and could result in sanctions.",
        lost.playerMessage());
    // The result on both boards names the reason only.
    assertEquals("White loses the game. Offensive behaviour.", session.getResult().description());
  }

  /** L-06. */
  @Test
  void eachPlayerIsCountedForThemselves() {
    final GameSession session = started();
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.NOTICE, session.penaliseConduct(Side.BLACK, Conduct.MODERATE).stage());
    assertEquals(2, session.getConductOffenses(Side.WHITE));
    assertEquals(1, session.getConductOffenses(Side.BLACK));
    assertEquals(GameState.IN_PROGRESS, session.getState());
  }

  /** L-10. */
  @Test
  void conductIsCountedApartFromIllegalMoves() {
    final GameSession session = started();
    play(session, Square.G1, Square.G3, Piece.WHITE_KNIGHT); // illegal move, the first of two
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.WARNING, session.penaliseConduct(Side.WHITE, Conduct.MODERATE).stage());
    assertEquals(GameState.IN_PROGRESS, session.getState());
  }

  /** L-13, L-14, L-15. */
  @Test
  void extremeWordingGetsTheWarningAtOnce() {
    final GameSession first = started();
    final ConductPenalty warning = first.penaliseConduct(Side.WHITE, Conduct.EXTREME);
    assertEquals(Stage.WARNING, warning.stage());
    assertEquals("Do not use explicit language. Warning: your next offense will lose the game.",
        warning.playerMessage());
    assertEquals("Your opponent received a warning for offensive behaviour.", warning.opponentInfo());
    assertTrue(first.penaliseConduct(Side.WHITE, Conduct.MODERATE).gameLost());

    final GameSession afterNotice = started();
    afterNotice.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.WARNING, afterNotice.penaliseConduct(Side.WHITE, Conduct.EXTREME).stage());
    assertEquals(2, afterNotice.getConductOffenses(Side.WHITE));

    final GameSession afterWarning = started();
    afterWarning.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    afterWarning.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertTrue(afterWarning.penaliseConduct(Side.WHITE, Conduct.EXTREME).gameLost());
  }

  @Test
  void beforeTheGameHasStartedThereIsNoGameAnOffenseBelongsTo() {
    final GameSession waiting = new GameSession(TIME);
    assertNull(waiting.penaliseConduct(Side.WHITE, Conduct.GROSS));
    assertEquals(GameState.WAITING_FOR_PLAYERS, waiting.getState());
    assertEquals(0, waiting.getConductOffenses(Side.WHITE));
  }

  // ===== R: the result =====

  /** R-02. */
  @Test
  void theOffenderLosesAlsoWhenTheOpponentCouldNotMate() {
    final GameSession session = startedFrom(BARE_BLACK_KING, TIME);
    assertTrue(session.penaliseConduct(Side.WHITE, Conduct.GROSS).gameLost());
    assertEquals(GameResultType.OFFENSIVE_BEHAVIOUR_GAME_LOST, session.getResult().type());
    assertEquals(Side.BLACK, session.getResult().winner());
    assertFalse(session.getResult().isDraw());
  }

  /** R-03: the position plays no role. */
  @Test
  void theOffenderLosesAlsoWithMateInOne() {
    // 1. f3 e5 2. g4: Black mates with Qh4.
    final GameSession session = started();
    play(session, Square.F2, Square.F3, Piece.WHITE_PAWN);
    play(session, Square.E7, Square.E5, Piece.BLACK_PAWN);
    play(session, Square.G2, Square.G4, Piece.WHITE_PAWN);
    assertTrue(session.penaliseConduct(Side.BLACK, Conduct.GROSS).gameLost());
    assertEquals(Side.WHITE, session.getResult().winner());
  }

  /** R-04. */
  @Test
  void thePgnCarriesTheResultAndTheReason() {
    final GameSession session = started();
    play(session, Square.E2, Square.E4, Piece.WHITE_PAWN);
    session.penaliseConduct(Side.WHITE, Conduct.GROSS);
    assertEquals("1. e4 {White loses the game. Offensive behaviour.} 0-1", session.exportPgn().strip());
  }

  /** R-05. */
  @Test
  void anOpenDrawOfferIsVoid() {
    final GameSession session = started();
    play(session, Square.E2, Square.E4, Piece.WHITE_PAWN);
    play(session, Square.E7, Square.E5, Piece.BLACK_PAWN);
    assertTrue(session.offerDrawWrongTime(Side.WHITE).accepted());
    assertTrue(session.getDrawOfferManager().isDrawOffered());

    assertTrue(session.penaliseConduct(Side.WHITE, Conduct.GROSS).gameLost());
    assertFalse(session.getDrawOfferManager().isDrawOffered());
    assertTrue(session.acceptDraw(Side.BLACK).isEmpty());
    assertEquals(Side.BLACK, session.getResult().winner());
  }

  /** R-06, R-08. */
  @Test
  void afterTheGameTheStagesGoOnAndTheResultStands() {
    final GameSession session = started();
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE); // in the game: the notice
    session.resign(Side.BLACK);
    final var result = session.getResult();

    // The offense of the game counts: this is the second.
    final ConductPenalty warning = session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.WARNING, warning.stage());
    assertEquals("Warning. After your next offense the arbiter will end the conversation.",
        warning.playerMessage());
    // After the game the other player, who may have left, is not told.
    assertNull(warning.opponentInfo());
    assertFalse(session.hasArbiterEndedConversation(Side.WHITE));

    final ConductPenalty ended = session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    assertEquals(Stage.LAST, ended.stage());
    assertFalse(ended.gameLost());
    assertTrue(ended.conversationEnded());
    assertEquals("The arbiter has ended the conversation. Offensive behaviour.", ended.playerMessage());
    assertTrue(session.hasArbiterEndedConversation(Side.WHITE));
    assertFalse(session.hasArbiterEndedConversation(Side.BLACK));
    assertEquals(result, session.getResult());

    // The other player starts at the first stage.
    assertEquals(Stage.NOTICE, session.penaliseConduct(Side.BLACK, Conduct.MODERATE).stage());
  }

  /** R-09. */
  @Test
  void afterTheGameAGrossOffenseEndsTheConversationAtOnce() {
    final GameSession session = started();
    session.resign(Side.WHITE);
    final ConductPenalty ended = session.penaliseConduct(Side.WHITE, Conduct.GROSS_REPORTABLE);
    assertTrue(ended.conversationEnded());
    assertEquals("The arbiter has ended the conversation. Offensive behaviour. This is not tolerated in chess; see"
        + " the FIDE rules of ethics. At a tournament such behaviour would be reported and could result in"
        + " sanctions.", ended.playerMessage());
    assertEquals(GameResultType.RESIGNATION, session.getResult().type());
  }

  @Test
  void aPlayerWhoLostTheGameForConductStandsAtTheLastStageAfterIt() {
    final GameSession session = started();
    assertTrue(session.penaliseConduct(Side.WHITE, Conduct.GROSS).gameLost());
    assertFalse(session.hasArbiterEndedConversation(Side.WHITE));
    assertTrue(session.penaliseConduct(Side.WHITE, Conduct.MODERATE).conversationEnded());
  }

  /** R-07, Q14. */
  @Test
  void aFlagThatFellBeforeTheVerdictStands() throws InterruptedException {
    final GameSession session = startedFrom(BARE_BLACK_KING, new TimeControl(1, 0));
    Thread.sleep(20);

    final ConductPenalty penalty = session.penaliseConduct(Side.WHITE, Conduct.GROSS);

    // White's time was up before the verdict: a draw on time, as Black cannot mate.
    assertEquals(GameResultType.FLAG_FALL, session.getResult().type());
    assertTrue(session.getResult().isDraw());
    assertFalse(penalty.gameLost());
    // The offense is one after the game.
    assertTrue(penalty.conversationEnded());
  }

  // ===== The record of the game =====

  @Test
  void theRecordHoldsTheArbitersActionAndNotWhatWasWritten() {
    final GameSession session = started();
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    session.penaliseConduct(Side.WHITE, Conduct.EXTREME);
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    final List<String> lines = session.getRecord().entries().stream().map(e -> e.kind() + ": " + e.text()).toList();
    assertEquals(List.of(
        "ARBITER: Offensive behaviour of White in the conversation with the arbiter (an offense; White now stands"
            + " at 1 of 3). The arbiter told White: \"This was an offense. Your next offense will get a warning.\"",
        "ARBITER: Offensive behaviour of White in the conversation with the arbiter (extreme wording; White now"
            + " stands at 2 of 3). The arbiter told White: \"Do not use explicit language. Warning: your next"
            + " offense will lose the game.\"",
        "ARBITER: Offensive behaviour of White in the conversation with the arbiter (an offense; White now stands"
            + " at 3 of 3). The arbiter declared the game lost for White.",
        "RESULT: White loses the game. Offensive behaviour. (0-1, Black wins.)"), lines.subList(1, lines.size()));
  }

  @Test
  void aMoveIsStillAcceptedAfterANoticeAndAWarning() {
    final GameSession session = started();
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    session.penaliseConduct(Side.WHITE, Conduct.MODERATE);
    final Side side = session.getHavingMove();
    final BitboardPosition after = BitboardPositions.from(session.getBoard().getBitboardPosition())
        .createChangedPosition(Square.E2, Piece.NONE).createChangedPosition(Square.E4, Piece.WHITE_PAWN).build();
    session.recordEvent(side, BoardEvent.dragMove(Square.E2, Square.E4, Piece.WHITE_PAWN, 0));
    assertEquals(ArbiterResponseType.MOVE_ACCEPTED, session.pressClockButton(side, after).type());
  }
}
