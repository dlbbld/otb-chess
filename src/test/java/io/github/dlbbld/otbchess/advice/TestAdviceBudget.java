// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The owner's daily limit on what the advisers cost. */
class TestAdviceBudget {

  /** A clock the test sets. */
  private static final class Day extends Clock {
    private Instant now = Instant.parse("2026-12-01T10:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private static final AdviceBudget.Prices OPUS = AdviceBudget.Prices.of("claude-opus-5-5");

  @TempDir
  Path dir;

  private final Day clock = new Day();

  @Test
  void aCallIsPricedFromItsTokens() {
    // One million of each kind: 4 + 5 + 0.20 + 20 dollars.
    assertEquals(29.2, OPUS.cost(new AdviceModel.Usage(1_000_000, 1_000_000, 1_000_000, 1_000_000)), 1e-9);
    // A first question with 40,000 tokens of documents, kept ready: about 21 cents.
    assertEquals(0.2118, OPUS.cost(new AdviceModel.Usage(200, 40_000, 0, 550)), 1e-9);
    // The next one takes them from what was kept ready: about 2 cents.
    assertEquals(0.0198, OPUS.cost(new AdviceModel.Usage(200, 0, 40_000, 550)), 1e-9);
  }

  @Test
  void keepingTheDocumentsReadyForAnHourCostsMoreOnce() {
    // 40,000 tokens kept ready: 20 cents for five minutes, 32 cents for an hour. Reading them is the same.
    assertEquals(0.20, OPUS.cost(new AdviceModel.Usage(0, 40_000, 0, 0)), 1e-9);
    assertEquals(0.32, OPUS.keptAnHour().cost(new AdviceModel.Usage(0, 40_000, 0, 0)), 1e-9);
    assertEquals(OPUS.cost(new AdviceModel.Usage(0, 0, 40_000, 0)),
        OPUS.keptAnHour().cost(new AdviceModel.Usage(0, 0, 40_000, 0)), 1e-9);
  }

  @Test
  void anUnknownModelCountsWithTheHighestKnownPrices() {
    assertTrue(AdviceBudget.Prices.isKnown("claude-opus-5-5"));
    assertFalse(AdviceBudget.Prices.isKnown("some-later-model"));
    assertEquals(AdviceBudget.Prices.of("claude-fable-5-2"), AdviceBudget.Prices.of("some-later-model"));
  }

  @Test
  void adviceClosesWhenTheDailyLimitIsReached() {
    final AdviceBudget budget = new AdviceBudget(0.05, OPUS, clock, null);
    assertFalse(budget.isExhausted());

    budget.spend(new AdviceModel.Usage(5_000, 0, 0, 500)); // 3 cents
    assertFalse(budget.isExhausted());
    assertEquals(0.03, budget.spentTodayUsd(), 1e-9);

    budget.spend(new AdviceModel.Usage(5_000, 0, 0, 500));
    assertTrue(budget.isExhausted());
  }

  @Test
  void theNextDayStartsAtZero() {
    final AdviceBudget budget = new AdviceBudget(0.05, OPUS, clock, null);
    budget.spend(new AdviceModel.Usage(0, 0, 0, 10_000));
    assertTrue(budget.isExhausted());

    clock.now = Instant.parse("2026-12-01T23:59:59Z");
    assertTrue(budget.isExhausted());
    clock.now = Instant.parse("2026-12-02T00:00:01Z");
    assertFalse(budget.isExhausted());
    assertEquals(0, budget.spentTodayUsd(), 1e-9);
  }

  @Test
  void aLimitThatIsNotPositiveIsTheDefault() {
    assertEquals(AdviceBudget.DEFAULT_DAILY_LIMIT_USD, new AdviceBudget(0, OPUS, clock, null).dailyLimitUsd());
    assertEquals(AdviceBudget.DEFAULT_DAILY_LIMIT_USD, new AdviceBudget(-3, OPUS, clock, null).dailyLimitUsd());
  }

  @Test
  void aRestartOfTheServerDoesNotResetTheDay() throws Exception {
    final Path file = dir.resolve("sub").resolve("advice-spend.txt");
    new AdviceBudget(0.05, OPUS, clock, file).spend(new AdviceModel.Usage(0, 0, 0, 10_000));

    // The file holds the date and the sum, and nothing else.
    assertEquals("2026-12-01 0.200000", Files.readString(file).strip());
    final AdviceBudget restarted = new AdviceBudget(0.05, OPUS, clock, file);
    assertEquals(0.2, restarted.spentTodayUsd(), 1e-9);
    assertTrue(restarted.isExhausted());
  }

  @Test
  void aDirectoryOrUnusableParentKeepsAdviceClosedOverRestart() throws Exception {
    final Path parentFile = Files.createFile(dir.resolve("not-a-directory"));
    for (final Path invalid : java.util.List.of(dir, parentFile.resolve("spend"))) {
      assertTrue(new AdviceBudget(2, OPUS, clock, invalid).isExhausted());
      assertFalse(new AdviceBudget(2, OPUS, clock, invalid).beginCall());
    }
  }

  @Test
  void anInterruptedCallLeavesTheDayReservedUntilAllUsageIsRecorded() {
    final Path file = dir.resolve("spend");
    final AdviceBudget budget = new AdviceBudget(2, OPUS, clock, file);
    assertTrue(budget.beginCall());
    assertTrue(budget.beginCall());
    budget.finishCall(AdviceModel.Usage.NONE);
    assertTrue(new AdviceBudget(2, OPUS, clock, file).isExhausted());
    budget.finishCall(new AdviceModel.Usage(5000, 0, 0, 500));
    assertEquals(0.03, new AdviceBudget(2, OPUS, clock, file).spentTodayUsd(), 1e-9);
  }

  @Test
  void aSumOfAnEarlierDayIsNotCarriedOver() throws Exception {
    final Path file = dir.resolve("advice-spend.txt");
    Files.writeString(file, "2026-11-30 1.500000\n");

    assertFalse(new AdviceBudget(0.05, OPUS, clock, file).isExhausted());
  }

  @Test
  void anUnreadableSumKeepsAdviceClosedForTheDay() throws Exception {
    final Path file = dir.resolve("advice-spend.txt");
    Files.writeString(file, "not a date and not a number\n");

    final AdviceBudget budget = new AdviceBudget(0.05, OPUS, clock, file);
    assertTrue(budget.isExhausted());
    clock.now = Instant.parse("2026-12-02T08:00:00Z");
    assertFalse(budget.isExhausted());
  }
}
