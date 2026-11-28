// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

/**
 * The source of answers while no adviser is connected: it says so. It stands in until the advisers are connected,
 * so that requesting, asking, the chat and its deletion can be used and tested without a cost.
 */
public final class NotConnectedAdvice implements AdviceSource {

  public static final String APP_ANSWER = "App advice is not connected yet. Your question was received, but this"
      + " version cannot answer it.";
  public static final String ARBITER_ANSWER = "The arbiter's advice is not connected yet. Your question was"
      + " received, but this version cannot answer it.";

  @Override
  public String answer(Question question) {
    return question.adviser() == Adviser.APP ? APP_ANSWER : ARBITER_ANSWER;
  }
}
