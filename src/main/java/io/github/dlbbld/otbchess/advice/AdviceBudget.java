// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;

/**
 * The owner's daily limit on what the advisers cost. Every answer is priced from the tokens the model's provider
 * reports, and when the day's sum has reached the limit no further question is passed on until the next day.
 *
 * <p>
 * The limit is a brake, not an invoice: the prices are those configured here, a call that is under way when the limit
 * is reached still completes, and a call that failed without a report of its tokens is not counted. The provider's own
 * spending limit on the API key stays the hard stop.
 *
 * <p>
 * The day's sum - a date and an amount, nothing else - is kept in a small file, so that a restart of the server does
 * not reset it.
 */
public final class AdviceBudget {

  /**
   * US dollars per million tokens.
   *
   * @param input      tokens read anew
   * @param output     tokens written
   * @param cacheRead  tokens taken from what the provider kept ready
   * @param cacheWrite tokens read anew and kept ready, for five minutes
   */
  public record Prices(double input, double output, double cacheRead, double cacheWrite) {

    /** The prices of the models an owner is likely to choose, as published when this was written. */
    private static final Map<String, Prices> KNOWN = Map.of("claude-opus-5-5", new Prices(4, 20, 0.20, 5),
        "claude-sonnet-5-5", new Prices(2, 10, 0.10, 2.50), "claude-fable-5-2", new Prices(8, 40, 0.20, 10));

    /**
     * @return the prices of {@code model} if they are known here; else the highest known ones, so that the limit
     *         errs on the side of stopping early
     */
    public static Prices of(String model) {
      return KNOWN.getOrDefault(model, KNOWN.get("claude-fable-5-2"));
    }

    /** @return these prices where the provider keeps the documents ready for an hour: keeping costs 1.6 times */
    public Prices keptAnHour() {
      return new Prices(input, output, cacheRead, cacheWrite * 1.6);
    }

    public static boolean isKnown(String model) {
      return KNOWN.containsKey(model);
    }

    /** @return what a call that used {@code usage} cost, in US dollars */
    public double cost(AdviceModel.Usage usage) {
      return (usage.input() * input + usage.output() * output + usage.cacheRead() * cacheRead
          + usage.cacheWrite() * cacheWrite) / 1_000_000.0;
    }
  }

  public static final double DEFAULT_DAILY_LIMIT_USD = 2.0;

  private final double dailyLimitUsd;
  private final Prices prices;
  private final Clock clock;
  private final Path file;
  private LocalDate day;
  private double spentUsd;
  private int pendingCalls;

  /**
   * @param dailyLimitUsd the limit of a day in US dollars; a value that is not positive stands for the default
   * @param file          where the day's sum is kept, or {@code null} to keep it in memory only
   */
  public AdviceBudget(double dailyLimitUsd, Prices prices, Clock clock, Path file) {
    this.dailyLimitUsd = dailyLimitUsd > 0 ? dailyLimitUsd : DEFAULT_DAILY_LIMIT_USD;
    this.prices = prices;
    this.clock = clock;
    this.file = file;
    this.day = LocalDate.now(clock);
    load();
  }

  public double dailyLimitUsd() {
    return dailyLimitUsd;
  }

  /** @return whether the limit of today has been reached */
  public synchronized boolean isExhausted() {
    rollOver();
    return spentUsd >= dailyLimitUsd;
  }

  /** @return the sum of today, in US dollars */
  public synchronized double spentTodayUsd() {
    rollOver();
    return spentUsd;
  }

  /** Reserve the day on disk before contacting the provider. A crash leaves the day closed until usage is known. */
  public synchronized boolean beginCall() {
    if (isExhausted()) {
      return false;
    }
    pendingCalls++;
    if (store()) {
      return true;
    }
    pendingCalls--;
    return false;
  }

  public synchronized void finishCall(AdviceModel.Usage usage) {
    pendingCalls--;
    spend(usage);
  }

  /** Counts what a call used. */
  public synchronized void spend(AdviceModel.Usage usage) {
    rollOver();
    spentUsd += prices.cost(usage);
    store();
  }

  private void rollOver() {
    final LocalDate today = LocalDate.now(clock);
    if (!today.equals(day)) {
      day = today;
      spentUsd = 0;
      store();
    }
  }

  private void load() {
    if (file == null) {
      return;
    }
    try {
      final String[] parts = Files.readString(file, StandardCharsets.UTF_8).trim().split("\\s+");
      if (parts.length != 2) {
        throw new IllegalArgumentException("not a date and a sum");
      }
      final double sum = Double.parseDouble(parts[1]);
      if (!Double.isFinite(sum) || sum < 0) {
        throw new IllegalArgumentException("invalid daily sum");
      }
      if (LocalDate.parse(parts[0]).equals(day)) {
        spentUsd = sum;
      }
      store();
    } catch (final NoSuchFileException e) {
      store();
    } catch (final IOException | RuntimeException e) {
      // An unreadable file must not unlock the day: better no advice than no limit.
      System.err.println("[advice] the file of the daily sum cannot be read (" + e.getClass().getSimpleName()
          + "): advice stays closed today. Delete " + file + " to reset.");
      spentUsd = dailyLimitUsd;
    }
  }

  private boolean store() {
    if (file == null) {
      return true;
    }
    try {
      if (file.getParent() != null) {
        Files.createDirectories(file.getParent());
      }
      final Path ledger = file.toAbsolutePath();
      final Path tmp = Files.createTempFile(ledger.getParent(), ".advice-spend-", ".tmp");
      try {
        final double amount = pendingCalls == 0 ? spentUsd : Math.max(dailyLimitUsd, spentUsd);
        Files.writeString(tmp, day + " " + String.format(Locale.ROOT, "%.6f", amount) + System.lineSeparator(),
            StandardCharsets.UTF_8);
        Files.move(tmp, ledger, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
        Files.deleteIfExists(tmp);
      }
      return true;
    } catch (final IOException | SecurityException e) {
      spentUsd = Math.max(dailyLimitUsd, spentUsd);
      System.err.println("[advice] the daily sum could not be written: " + e.getClass().getSimpleName());
      return false;
    }
  }
}
