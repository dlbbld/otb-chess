// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.github.dlbbld.otbchess.advice.AdviceBudget;
import io.github.dlbbld.otbchess.advice.AdviceKnowledge;
import io.github.dlbbld.otbchess.advice.AdviceSettings;
import io.github.dlbbld.otbchess.advice.AdviceSource;
import io.github.dlbbld.otbchess.advice.AnthropicModel;
import io.github.dlbbld.otbchess.advice.ClaudeAdvice;
import io.github.dlbbld.otbchess.advice.NotConnectedAdvice;

/**
 * Builds the advisers from the owner's configuration: the environment of the server process.
 *
 * <ul>
 * <li>{@code ANTHROPIC_API_KEY_FILE} - a file that holds the owner's key of the Anthropic API and nothing else; or
 * {@code ANTHROPIC_API_KEY} - the key itself. Without a key the advisers are not connected: advice can be requested,
 * and answers that it is not connected.</li>
 * <li>{@code OTB_ADVICE_MODEL} - the model (default {@value AnthropicModel#DEFAULT_MODEL});
 * {@code OTB_ADVICE_EFFORT} - low, medium or high (default low); {@code OTB_ADVICE_TIMEOUT_MS} - how long an answer
 * is waited for; {@code OTB_ADVICE_KEEP_READY} - {@code 5m} (default) or {@code 1h}: how long the API keeps the
 * advisers' documents ready between questions.</li>
 * <li>{@code OTB_ADVICE_DAILY_LIMIT_USD} - what the advisers may cost in a day (default: no limit, the day's sum is
 * only counted);
 * {@code OTB_ADVICE_PRICE_INPUT}, {@code _OUTPUT}, {@code _CACHE_READ}, {@code _CACHE_WRITE} - the prices in US dollars
 * per million tokens, where they differ from those known for the model; {@code OTB_ADVICE_SPEND_FILE} - where the
 * day's sum is kept.</li>
 * <li>{@code OTB_ADVICE_FIDE_DIR} - the folder of the FIDE texts for the arbiter.</li>
 * </ul>
 *
 * What is logged at the start names the model, the limit and the size of the documents - never the key.
 */
final class AdviceSetup {

  static final String DEFAULT_SPEND_FILE = "logs/advice-spend.txt";

  private AdviceSetup() {
  }

  static AdviceSource fromEnvironment(AdviceSettings settings) {
    return source(settings, System::getenv, Clock.systemDefaultZone());
  }

  /**
   * @param env the environment: the value of a name, or {@code null}
   */
  static AdviceSource source(AdviceSettings settings, UnaryOperator<String> env, Clock clock) {
    // OTB_ADVICE_TEST_VERDICTS is for the tests of the penalties only: it lets a message name its own verdict.
    final boolean testVerdicts = AdviceSettings.isOn(env.apply("OTB_ADVICE_TEST_VERDICTS"));
    if (!settings.enabled() || testVerdicts) {
      return new NotConnectedAdvice(testVerdicts);
    }
    final String key = key(env);
    if (key == null) {
      System.err.println("[advice] on, but no key of the Anthropic API was found (ANTHROPIC_API_KEY_FILE or"
          + " ANTHROPIC_API_KEY is not set): the advisers are not connected.");
      return new NotConnectedAdvice();
    }
    final AnthropicModel.Settings model = new AnthropicModel.Settings(key, text(env, "ANTHROPIC_BASE_URL", null),
        text(env, "OTB_ADVICE_MODEL", null), text(env, "OTB_ADVICE_EFFORT", null), AnthropicModel.DEFAULT_MAX_TOKENS,
        Duration.ofMillis(settings.timeoutMs()),
        "1h".equalsIgnoreCase(text(env, "OTB_ADVICE_KEEP_READY", "5m")));

    final AdviceBudget.Prices listed = AdviceBudget.Prices.of(model.model());
    final AdviceBudget.Prices known = model.keepAnHour() ? listed.keptAnHour() : listed;
    // Each price the owner gives holds for every length of prompt; the others keep the known ones, which may differ
    // for a long prompt. A value that is not a valid number is no price of the owner's.
    final Double ownInput = price(env, "OTB_ADVICE_PRICE_INPUT");
    final Double ownOutput = price(env, "OTB_ADVICE_PRICE_OUTPUT");
    final Double ownCacheRead = price(env, "OTB_ADVICE_PRICE_CACHE_READ");
    final Double ownCacheWrite = price(env, "OTB_ADVICE_PRICE_CACHE_WRITE");
    final AdviceBudget.Prices prices = known.withOwn(ownInput, ownOutput, ownCacheRead, ownCacheWrite);
    final boolean ownPrices = ownInput != null && ownOutput != null && ownCacheRead != null && ownCacheWrite != null;
    if (!AdviceBudget.Prices.isKnown(model.model()) && !ownPrices) {
      System.err.println("[advice] no prices are known for the model " + model.model()
          + ": the day's sum counts with the highest known prices. Set OTB_ADVICE_PRICE_INPUT, _OUTPUT,"
          + " _CACHE_READ and _CACHE_WRITE.");
    }
    final AdviceBudget budget = new AdviceBudget(
        number(env, "OTB_ADVICE_DAILY_LIMIT_USD", AdviceBudget.NO_LIMIT), prices, clock,
        Path.of(text(env, "OTB_ADVICE_SPEND_FILE", DEFAULT_SPEND_FILE)));

    final List<AdviceKnowledge.Document> app = AdviceKnowledge.app();
    if (app.isEmpty()) {
      System.err.println("[advice] the application's documents are missing from this build: app advice has nothing"
          + " to answer from.");
    }
    final String fideDir = text(env, "OTB_ADVICE_FIDE_DIR", null);
    final List<AdviceKnowledge.Document> fide = AdviceKnowledge.fideTexts(fideDir == null ? null : Path.of(fideDir));
    if (fide.isEmpty()) {
      System.err.println("[advice] no FIDE texts" + (fideDir == null ? " (OTB_ADVICE_FIDE_DIR is not set)"
          : " in " + fideDir) + ": the arbiter answers from the model's own knowledge of the Laws of Chess.");
    }
    final List<AdviceKnowledge.Document> arbiter = new ArrayList<>(AdviceKnowledge.arbiterPolicies());
    arbiter.addAll(fide);

    System.out.println(String.format(Locale.ROOT,
        "[advice] connected: %s, %s (spent today $%.2f); app advice knows %d documents (%,d"
            + " characters), the arbiter %d (%,d characters, %d of them FIDE texts)",
        model, budget.hasLimit() ? String.format(Locale.ROOT, "daily limit $%.2f", budget.dailyLimitUsd())
            : "no daily limit",
        budget.spentTodayUsd(), app.size(), AdviceKnowledge.size(app), arbiter.size(),
        AdviceKnowledge.size(arbiter), fide.size()));
    return new ClaudeAdvice(new AnthropicModel(model), budget, app, arbiter);
  }

  /**
   * The owner's key: the content of the file named by {@code ANTHROPIC_API_KEY_FILE}, else the value of
   * {@code ANTHROPIC_API_KEY}. A file that only the user of the server can read is the better place: the
   * configuration of a service is often readable by every user of the machine.
   *
   * @return the key, or {@code null} when none is configured or the file cannot be read
   */
  private static String key(UnaryOperator<String> env) {
    final String file = text(env, "ANTHROPIC_API_KEY_FILE", null);
    if (file == null) {
      return text(env, "ANTHROPIC_API_KEY", null);
    }
    final Path path = Path.of(file);
    try {
      final String key = Files.readString(path, StandardCharsets.UTF_8).strip();
      if (key.isEmpty() || key.contains("\n")) {
        System.err.println("[advice] " + file + " does not hold a key: one line is expected.");
        return null;
      }
      warnIfReadableByOthers(path);
      return key;
    } catch (final IOException | RuntimeException e) {
      System.err.println("[advice] the key file " + file + " cannot be read: " + e.getClass().getSimpleName());
      return null;
    }
  }

  private static void warnIfReadableByOthers(Path path) {
    try {
      final Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path);
      if (permissions.contains(PosixFilePermission.GROUP_READ)
          || permissions.contains(PosixFilePermission.OTHERS_READ)) {
        System.err.println("[advice] warning: the key file " + path + " can be read by other users of this"
            + " machine. Restrict it: chmod 600.");
      }
    } catch (final IOException | UnsupportedOperationException e) {
      // No such permissions on this file system (Windows): nothing to check.
    }
  }

  private static String text(UnaryOperator<String> env, String name, String defaultValue) {
    final String raw = env.apply(name);
    return raw == null || raw.isBlank() ? defaultValue : raw.trim();
  }

  /** @return the owner's price per million tokens, or {@code null} when none is set or it is not a valid number */
  private static Double price(UnaryOperator<String> env, String name) {
    final String raw = text(env, name, null);
    if (raw == null) {
      return null;
    }
    try {
      final double value = Double.parseDouble(raw);
      if (Double.isFinite(value) && value >= 0) {
        return value;
      }
    } catch (final NumberFormatException e) {
      // reported below
    }
    System.err.println("Invalid number for " + name + "='" + raw + "', using the known price");
    return null;
  }

  private static double number(UnaryOperator<String> env, String name, double defaultValue) {
    final String raw = text(env, name, null);
    if (raw == null) {
      return defaultValue;
    }
    try {
      final double value = Double.parseDouble(raw);
      if (Double.isFinite(value) && value >= 0) {
        return value;
      }
    } catch (final NumberFormatException e) {
      // falls through to the default
    }
    System.err.println("Invalid number for " + name + "='" + raw + "', using default " + defaultValue);
    return defaultValue;
  }
}
