// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * The stages of the penalty for offensive behaviour towards the arbiter or the opponent (E-006, A-013), for one
 * player: a notice for the first offense, a warning for the second, and the last stage for the third - in a running
 * game the loss of the game, otherwise the arbiter ends the conversation. Extreme wording gets the warning at once,
 * a gross offense the last stage at once.
 *
 * <p>
 * Only offenses are counted. Decent questions in between change nothing, and so does deleting the chat.
 */
public final class ConductLadder {

  /** What an offense leads to. */
  public enum Stage {
    NOTICE,
    WARNING,
    /** The game is lost, or - when there is no running game - the arbiter ends the conversation. */
    LAST
  }

  public static final String NOTICE = "This was an offense. Your next offense will get a warning.";
  public static final String WARNING = "Warning. Your next offense will lose the game.";
  public static final String WARNING_EXTREME = "Do not use explicit language. Warning: your next offense will lose"
      + " the game.";
  /** Without a running game there is no game to lose: the last stage ends the conversation. */
  public static final String WARNING_NO_GAME = "Warning. After your next offense the arbiter will end the"
      + " conversation.";
  public static final String WARNING_EXTREME_NO_GAME = "Do not use explicit language. Warning: after your next"
      + " offense the arbiter will end the conversation.";
  public static final String CONVERSATION_ENDED = "The arbiter has ended the conversation. Offensive behaviour.";
  /** Added for a threat of violence or a discriminatory insult. The application itself cannot report a player. */
  public static final String REPORTABLE = "This is not tolerated in chess; see the FIDE rules of ethics. At a"
      + " tournament such behaviour would be reported and could result in sanctions.";

  public static final String OPPONENT_NOTICE = "The arbiter told your opponent that their language was an offense.";
  public static final String OPPONENT_WARNING = "Your opponent received a warning for offensive behaviour.";

  /** The offenses that lead to the last stage: the third. */
  public static final int LIMIT = 3;

  private int offenses;

  /**
   * Counts an offense.
   *
   * @param conduct the verdict; not {@link Conduct#NONE}
   * @return the stage it leads to
   */
  public synchronized Stage commit(Conduct conduct) {
    if (!conduct.isOffense()) {
      throw new IllegalArgumentException("Not an offense: " + conduct);
    }
    if (conduct.isGross() || offenses >= LIMIT - 1) {
      // A gross offense leaves the player at the last stage, whatever came before.
      offenses = Math.max(offenses + 1, LIMIT);
      return Stage.LAST;
    }
    if (conduct == Conduct.EXTREME) {
      offenses = LIMIT - 1;
      return Stage.WARNING;
    }
    offenses++;
    return offenses == 1 ? Stage.NOTICE : Stage.WARNING;
  }

  public synchronized int offenses() {
    return offenses;
  }

  /**
   * What the arbiter says to the player for a notice or a warning.
   *
   * @param gameToLose whether a game is running that the next offense would lose
   */
  public static String wording(Stage stage, Conduct conduct, boolean gameToLose) {
    return switch (stage) {
      case NOTICE -> NOTICE;
      case WARNING -> conduct == Conduct.EXTREME ? (gameToLose ? WARNING_EXTREME : WARNING_EXTREME_NO_GAME)
          : (gameToLose ? WARNING : WARNING_NO_GAME);
      case LAST -> CONVERSATION_ENDED;
    };
  }
}
