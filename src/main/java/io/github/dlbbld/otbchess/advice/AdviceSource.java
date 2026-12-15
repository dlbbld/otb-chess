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
   * The game a question to the arbiter belongs to.
   *
   * @param record  what the board registered, as text ({@link io.github.dlbbld.otbchess.game.GameRecord#toText()})
   * @param askedBy the player who asks, as the record names them: "White" or "Black"
   * @param running whether the game is running; otherwise it has ended
   * @param pausedForCall the call the arbiter has stopped the clocks for, when it was made against the player who asks
   *                      and the clocks are still stopped for it (empty when its wording is not known); {@code null}
   *                      otherwise. Then only that call may be asked about.
   */
  record Game(String record, String askedBy, boolean running, String pausedForCall) {

    public Game(String record, String askedBy, boolean running) {
      this(record, askedBy, running, null);
    }
  }

  /**
   * @param adviser who is asked
   * @param text    the question
   * @param earlier the conversation with this adviser before the question, oldest first
   * @param game    for the arbiter in or after a game: the game; empty on the start screen and for the app adviser
   */
  record Question(Adviser adviser, String text, List<AdviceChats.Message> earlier, Optional<Game> game) {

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

  /**
   * @return why no question can be answered at the moment - then none is taken and nobody raises a hand for nothing
   *         - or empty. Asked on a thread of the game: it must not take time
   */
  default Optional<String> unavailable() {
    return Optional.empty();
  }

  /**
   * @return the company the questions are sent to to be answered, for the note to the visitor; empty when nothing
   *         leaves the server
   */
  default Optional<String> provider() {
    return Optional.empty();
  }
}
