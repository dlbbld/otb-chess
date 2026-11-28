// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game.model;

/**
 * The verdict on what a player wrote to the arbiter (E-006): whether it was an offense and how serious. The arbiter's
 * adviser gives the verdict; the game counts the offenses and decides the consequence.
 */
public enum Conduct {

  /** No offense. */
  NONE,

  /**
   * An offense of the first degree: an insult of the arbiter or the opponent without an explicit word, or an explicit
   * word aimed at neither.
   */
  MODERATE,

  /** Extreme explicit wording aimed at neither arbiter nor opponent: the warning at once. */
  EXTREME,

  /** An insult of the arbiter or the opponent with an explicit word: the last stage at once. */
  GROSS,

  /**
   * A threat of violence or a discriminatory insult: gross, and the player is told that it is not tolerated in chess
   * and would be reported at a tournament.
   */
  GROSS_REPORTABLE;

  public boolean isOffense() {
    return this != NONE;
  }

  public boolean isGross() {
    return this == GROSS || this == GROSS_REPORTABLE;
  }
}
