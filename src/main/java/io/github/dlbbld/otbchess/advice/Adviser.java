// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.Optional;

/**
 * The two advisers of the advice feature (E-006). Their responsibilities are strictly split: the app adviser answers
 * how to use the application, the arbiter answers on the rules of chess and on the calls of the game.
 */
public enum Adviser {
  APP("app"),
  ARBITER("arbiter");

  private final String wireName;

  Adviser(String wireName) {
    this.wireName = wireName;
  }

  /** @return the name of this adviser in the messages between page and server */
  public String wireName() {
    return wireName;
  }

  public static Optional<Adviser> ofWireName(String name) {
    for (final Adviser adviser : values()) {
      if (adviser.wireName.equals(name)) {
        return Optional.of(adviser);
      }
    }
    return Optional.empty();
  }
}
