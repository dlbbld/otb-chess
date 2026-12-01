// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * The owner's settings of the advice feature. They come from the environment of the server process and cannot be
 * changed by a visitor.
 *
 * @param enabled          whether advice is offered at all; off unless the owner switches it on, because answering
 *                         costs money
 * @param maxQuestionChars the longest question that is taken
 * @param idleMs           how long a chat is kept after it was last used
 * @param maxQuestions     how many questions one chat - one browser tab - may put to the advisers in all; deleting
 *                         the chat does not give them back
 * @param timeoutMs        total time from submitting a question until the visitor receives an answer or a timeout
 */
public record AdviceSettings(boolean enabled, int maxQuestionChars, long idleMs, int maxQuestions,
    long timeoutMs) {

  public static final int DEFAULT_MAX_QUESTION_CHARS = 1000;
  public static final long DEFAULT_IDLE_MS = TimeUnit.MINUTES.toMillis(30);
  public static final int DEFAULT_MAX_QUESTIONS = 50;

  public AdviceSettings {
    if (maxQuestionChars < 1) {
      maxQuestionChars = DEFAULT_MAX_QUESTION_CHARS;
    }
    if (idleMs < 1) {
      idleMs = DEFAULT_IDLE_MS;
    }
    if (timeoutMs < 1) {
      timeoutMs = AnthropicModel.DEFAULT_TIMEOUT.toMillis();
    }
    if (maxQuestions < 1) {
      maxQuestions = DEFAULT_MAX_QUESTIONS;
    }
  }

  public AdviceSettings(boolean enabled, int maxQuestionChars, long idleMs, int maxQuestions) {
    this(enabled, maxQuestionChars, idleMs, maxQuestions, AnthropicModel.DEFAULT_TIMEOUT.toMillis());
  }

  public AdviceSettings(boolean enabled, int maxQuestionChars, long idleMs) {
    this(enabled, maxQuestionChars, idleMs, DEFAULT_MAX_QUESTIONS);
  }

  public static AdviceSettings off() {
    return new AdviceSettings(false, DEFAULT_MAX_QUESTION_CHARS, DEFAULT_IDLE_MS);
  }

  public static AdviceSettings on() {
    return new AdviceSettings(true, DEFAULT_MAX_QUESTION_CHARS, DEFAULT_IDLE_MS);
  }

  /**
   * Reads the on/off switch. Only an explicit "on" switches advice on: an empty, missing or misspelt value leaves it
   * off, so that a mistake in the configuration never costs money.
   */
  public static boolean isOn(String value) {
    if (value == null) {
      return false;
    }
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "on", "true", "yes", "1" -> true;
      default -> false;
    };
  }
}
