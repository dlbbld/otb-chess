// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.List;
import java.util.Optional;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * Where the answers come from. The server decides who may ask and when, counts the offenses and ends a game; the
 * source only answers, and gives its verdict on the conduct of what was written.
 */
public interface AdviceSource {

  /**
   * @param adviser    who is asked
   * @param text       the question
   * @param earlier    the conversation with this adviser before the question, oldest first
   * @param gameRecord for the arbiter in a game: what the board registered, as text ({@link
   *                   io.github.dlbbld.otbchess.game.GameRecord#toText()}); empty on the start screen and for the app
   *                   adviser
   */
  record Question(Adviser adviser, String text, List<AdviceChats.Message> earlier, Optional<String> gameRecord) {

    public Question {
      earlier = List.copyOf(earlier);
    }
  }

  /**
   * @param conduct the verdict on what the player wrote: whether it was an offense, and how serious. Only the
   *                arbiter's verdict has a consequence; app advice never penalises
   * @param text    the answer; may be empty when there was nothing to answer, e.g. a bare insult
   */
  record Reply(Conduct conduct, String text) {

    public Reply {
      conduct = conduct == null ? Conduct.NONE : conduct;
    }

    /** An answer to a message that was no offense. */
    public static Reply of(String text) {
      return new Reply(Conduct.NONE, text);
    }
  }

  /** @return the answer and the verdict; may take seconds, and is never called on a thread of the game */
  Reply answer(Question question);
}
