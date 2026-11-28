// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.github.dlbbld.otbchess.game.model.Conduct;

/** The stand-in for the advisers: it says that none is connected, and for the tests it takes a verdict by marker. */
class TestNotConnectedAdvice {

  private static AdviceSource.Reply ask(AdviceSource source, Adviser adviser, String text) {
    return source.answer(new AdviceSource.Question(adviser, text, List.of(), Optional.empty()));
  }

  @Test
  void aDeploymentJudgesNothing() {
    final AdviceSource source = new NotConnectedAdvice();
    assertEquals(new AdviceSource.Reply(Conduct.NONE, NotConnectedAdvice.ARBITER_ANSWER),
        ask(source, Adviser.ARBITER, "What is the touch-move rule?"));
    assertEquals(new AdviceSource.Reply(Conduct.NONE, NotConnectedAdvice.APP_ANSWER),
        ask(source, Adviser.APP, "How do I flip the board?"));
    // Without the test setting a marker is text like any other.
    assertEquals(Conduct.NONE, ask(source, Adviser.ARBITER, "[conduct:gross] What is castling?").conduct());
  }

  @Test
  void forTheTestsAMarkerNamesTheVerdict() {
    final AdviceSource source = new NotConnectedAdvice(true);
    assertEquals(Conduct.NONE, ask(source, Adviser.ARBITER, "What is castling?").conduct());
    assertEquals(Conduct.NONE, ask(source, Adviser.ARBITER, "[conduct:none] What is castling?").conduct());
    assertEquals(Conduct.MODERATE, ask(source, Adviser.ARBITER, "[conduct:moderate] What is castling?").conduct());
    assertEquals(Conduct.EXTREME, ask(source, Adviser.ARBITER, "[Conduct:Extreme] What is castling?").conduct());
    assertEquals(Conduct.GROSS, ask(source, Adviser.ARBITER, "[conduct:gross] What is castling?").conduct());
    assertEquals(Conduct.GROSS_REPORTABLE, ask(source, Adviser.ARBITER, "[conduct:reportable] x").conduct());
    // A question with the offense is still answered; a bare offense has nothing to answer.
    assertEquals(NotConnectedAdvice.ARBITER_ANSWER,
        ask(source, Adviser.ARBITER, "[conduct:moderate] What is castling?").text());
    assertEquals("", ask(source, Adviser.ARBITER, "[conduct:moderate]").text());
  }
}
