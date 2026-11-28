// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.List;
import java.util.Optional;

/** Where the answers come from. The server decides who may ask and when; the source only answers. */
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

  /** @return the answer; may take seconds, and is never called on a thread of the game */
  String answer(Question question);
}
