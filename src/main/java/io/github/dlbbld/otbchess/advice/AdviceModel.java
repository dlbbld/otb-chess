// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.List;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * The language model behind the advisers, reduced to what they need of it: one request, one judged answer and what it
 * cost. {@link AnthropicModel} calls Claude; the tests put a stand-in here, so that nothing of the advisers' own logic
 * - the prompts, the limits, the reading of a reply - needs a paid call to be tested.
 */
public interface AdviceModel {

  /**
   * @param system the instructions and the documents of the adviser, in order. They are the same for every question
   *               to this adviser, so that the model's provider can keep them ready (prompt caching)
   * @param user   what changes with the question: the situation, the record of the game, the conversation so far and
   *               the message itself
   */
  record Request(List<String> system, String user) {

    public Request {
      system = List.copyOf(system);
    }
  }

  /** How much of a question the adviser answered. */
  enum Scope {
    /** The question was answered. */
    ANSWERED,
    /** A part was answered, the rest declined or referred to the other adviser. */
    PARTLY,
    /** Nothing was answered: outside the adviser's scope, or there was nothing to answer. */
    DECLINED
  }

  /**
   * What a call used, in tokens, as the provider bills them.
   *
   * @param input      read anew
   * @param cacheWrite read anew and kept ready for later questions
   * @param cacheRead  taken from what was kept ready
   * @param output     written, the model's own reasoning included
   */
  record Usage(long input, long cacheWrite, long cacheRead, long output) {

    public static final Usage NONE = new Usage(0, 0, 0, 0);
  }

  /** How a call ended. */
  enum Outcome {
    ANSWERED,
    /** The model declined to produce anything (a safety refusal of the provider). */
    REFUSED,
    /** The answer was cut off before it was complete. */
    CUT_OFF
  }

  /**
   * @param outcome how the call ended; conduct, scope and answer are set only for {@link Outcome#ANSWERED}
   * @param conduct the verdict on the conduct of the message
   * @param scope   how much of it was answered
   * @param answer  what the visitor reads; may be empty
   * @param usage   what the call used, also when nothing was answered
   */
  record Completion(Outcome outcome, Conduct conduct, Scope scope, String answer, Usage usage) {

    public static Completion answered(Conduct conduct, Scope scope, String answer, Usage usage) {
      return new Completion(Outcome.ANSWERED, conduct, scope, answer, usage);
    }

    public static Completion failed(Outcome outcome, Usage usage) {
      return new Completion(outcome, Conduct.NONE, Scope.DECLINED, "", usage);
    }
  }

  /**
   * @return the judged answer
   * @throws RuntimeException when the model could not be reached or answered with an error
   */
  Completion complete(Request request);
}
