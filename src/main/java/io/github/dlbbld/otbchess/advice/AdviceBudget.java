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
 * What the advisers cost in a day, and the owner's daily limit on it, if the owner sets one. Every answer is priced
 * from the tokens the model's provider reports. Without a limit the day's sum is only counted; with one, when the
 * sum has reached it no further question is passed on until the next day.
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
  public record Prices(double input, double output, double cacheRead, double cacheWrite, Prices overLongPrompt) {

    /** A prompt of more tokens than this is a long one, for a model whose prices differ for it. */
    public static final long LONG_PROMPT_TOKENS = 100_000;

    /** The same prices for every length of prompt. */
    public Prices(double input, double output, double cacheRead, double cacheWrite) {
      this(input, output, cacheRead, cacheWrite, null);
    }

    /** The prices of the models an owner is likely to choose, as published when this was written. */
    private static final Map<String, Prices> KNOWN = Map.of("claude-opus-5-5", new Prices(4, 20, 0.20, 5),
        "claude-sonnet-5-5", new Prices(2, 10, 0.10, 2.50), "claude-fable-5-2", new Prices(8, 40, 0.20, 10),
        // Haiku costs five times as much for a prompt of more than 100,000 tokens - the arbiter's, with the FIDE texts.
        "claude-haiku-5-5", new Prices(0.10, 0.50, 0.01, 0.125, new Prices(0.50, 2.50, 0.05, 0.625)));

    /**
     * @return the prices of {@code model} if they are known here; else the highest known ones, so that the limit
     *         errs on the side of stopping early
     */
    public static Prices of(String model) {
      return KNOWN.getOrDefault(model, KNOWN.get("claude-fable-5-2"));
    }

    /** @return these prices where the provider keeps the documents ready for an hour: keeping costs 1.6 times */
    public Prices keptAnHour() {
      return new Prices(input, output, cacheRead, cacheWrite * 1.6,
          overLongPrompt == null ? null : overLongPrompt.keptAnHour());
    }

    /**
     * @return these prices with each one the owner gives (not {@code null}) in place of the known one, for every
     *         length of prompt; the others keep the known ones, including those of a long prompt
     */
    public Prices withOwn(Double ownInput, Double ownOutput, Double ownCacheRead, Double ownCacheWrite) {
      return new Prices(ownInput != null ? ownInput : input, ownOutput != null ? ownOutput : output,
          ownCacheRead != null ? ownCacheRead : cacheRead, ownCacheWrite != null ? ownCacheWrite : cacheWrite,
          overLongPrompt == null ? null
              : overLongPrompt.withOwn(ownInput, ownOutput, ownCacheRead, ownCacheWrite));
    }

    public static boolean isKnown(String model) {
      return KNOWN.containsKey(model);
    }

    /** @return what a call that used {@code usage} cost, in US dollars */
    public double cost(AdviceModel.Usage usage) {
      if (overLongPrompt != null && usage.input() + usage.cacheRead() + usage.cacheWrite() > LONG_PROMPT_TOKENS) {
        return overLongPrompt.cost(usage);
      }
      return (usage.input() * input + usage.output() * output + usage.cacheRead() * cacheRead
          + usage.cacheWrite() * cacheWrite) / 1_000_000.0;
    }
  }

  /** The limit of a budget the owner has set none for: the day's sum is counted and never closes advice. */
  public static final double NO_LIMIT = Double.POSITIVE_INFINITY;

  private final double dailyLimitUsd;
  private final Prices prices;
  private final Clock clock;
  private final Path file;
  private LocalDate day;
  private double spentUsd;
  private int pendingCalls;

  /**
   * @param dailyLimitUsd the limit of a day in US dollars; a value that is not positive, or {@link #NO_LIMIT}, sets
   *                      none
   * @param file          where the day's sum is kept, or {@code null} to keep it in memory only
   */
  public AdviceBudget(double dailyLimitUsd, Prices prices, Clock clock, Path file) {
    this.dailyLimitUsd = dailyLimitUsd > 0 && Double.isFinite(dailyLimitUsd) ? dailyLimitUsd : NO_LIMIT;
    this.prices = prices;
    this.clock = clock;
    this.file = file;
    this.day = LocalDate.now(clock);
    load();
  }

  /** @return the limit of a day in US dollars, or {@link #NO_LIMIT} */
  public double dailyLimitUsd() {
    return dailyLimitUsd;
  }

  /** @return whether the owner has set a daily limit */
  public boolean hasLimit() {
    return dailyLimitUsd != NO_LIMIT;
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

  /**
   * Reserve the day on disk before contacting the provider. With a limit, a crash leaves the day closed until usage is
   * known, and a file that cannot be written refuses the call; without one, the call goes ahead.
   */
  public synchronized boolean beginCall() {
    if (isExhausted()) {
      return false;
    }
    pendingCalls++;
    if (store() || !hasLimit()) {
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
      if (!hasLimit()) {
        System.err.println("[advice] the file of the daily sum cannot be read (" + e.getClass().getSimpleName()
            + "): today's sum counts from zero.");
        store();
        return;
      }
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
        // With a limit, a call under way is written as the limit reached, so that a crash leaves the day closed.
        final double amount = pendingCalls == 0 || !hasLimit() ? spentUsd : Math.max(dailyLimitUsd, spentUsd);
        Files.writeString(tmp, day + " " + String.format(Locale.ROOT, "%.6f", amount) + System.lineSeparator(),
            StandardCharsets.UTF_8);
        Files.move(tmp, ledger, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
        Files.deleteIfExists(tmp);
      }
      return true;
    } catch (final IOException | SecurityException e) {
      if (hasLimit()) {
        spentUsd = Math.max(dailyLimitUsd, spentUsd);
      }
      System.err.println("[advice] the daily sum could not be written: " + e.getClass().getSimpleName());
      return false;
    }
  }
}
