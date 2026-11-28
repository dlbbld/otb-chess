// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.util.Locale;
import java.util.Map;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * The source of answers while no adviser is connected: it says so. It stands in until the advisers are connected,
 * so that requesting, asking, the chat and its deletion can be used and tested without a cost.
 *
 * <p>
 * For the tests of the penalties it can also stand in for the verdict on conduct: with {@code testVerdicts} a message
 * that begins with a marker such as {@code [conduct:moderate]} gets that verdict. A deployment leaves this off
 * ({@code OTB_ADVICE_TEST_VERDICTS}); it judges nothing, it only lets a test name the verdict.
 */
public final class NotConnectedAdvice implements AdviceSource {

  public static final String APP_ANSWER = "App advice is not connected yet. Your question was received, but this"
      + " version cannot answer it.";
  public static final String ARBITER_ANSWER = "The arbiter's advice is not connected yet. Your question was"
      + " received, but this version cannot answer it.";

  private static final Map<String, Conduct> MARKERS = Map.of("[conduct:none]", Conduct.NONE, "[conduct:moderate]",
      Conduct.MODERATE, "[conduct:extreme]", Conduct.EXTREME, "[conduct:gross]", Conduct.GROSS,
      "[conduct:reportable]", Conduct.GROSS_REPORTABLE);

  private final boolean testVerdicts;

  public NotConnectedAdvice() {
    this(false);
  }

  public NotConnectedAdvice(boolean testVerdicts) {
    this.testVerdicts = testVerdicts;
  }

  @Override
  public Reply answer(Question question) {
    final String answer = question.adviser() == Adviser.APP ? APP_ANSWER : ARBITER_ANSWER;
    if (testVerdicts) {
      final String text = question.text().toLowerCase(Locale.ROOT);
      for (final var marker : MARKERS.entrySet()) {
        if (text.startsWith(marker.getKey())) {
          // A message of nothing but the marker stands for a bare insult: there is nothing to answer.
          return new Reply(marker.getValue(), text.length() == marker.getKey().length() ? "" : answer);
        }
      }
    }
    return Reply.of(answer);
  }
}
