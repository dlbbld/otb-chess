// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonObject;

import io.github.dlbbld.otbchess.advice.AdviceSettings;
import io.github.dlbbld.otbchess.advice.AdviceSource;
import io.github.dlbbld.otbchess.advice.Adviser;
import io.github.dlbbld.otbchess.advice.ClaudeAdvice;
import io.github.dlbbld.otbchess.advice.FakeAnthropicApi;
import io.github.dlbbld.otbchess.advice.NotConnectedAdvice;
import io.github.dlbbld.otbchess.game.model.Conduct;

/** The advisers as the owner's configuration - the environment of the server - builds them. */
class TestAdviceSetup {

  private static final String KEY = "test-key-not-a-real-one";
  private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

  @TempDir
  Path dir;

  private final Map<String, String> env = new HashMap<>();
  private final ByteArrayOutputStream logged = new ByteArrayOutputStream();
  private PrintStream out;
  private PrintStream err;

  @BeforeEach
  void captureTheLog() {
    out = System.out;
    err = System.err;
    final PrintStream capture = new PrintStream(logged, true, StandardCharsets.UTF_8);
    System.setOut(capture);
    System.setErr(capture);
    env.put("OTB_ADVICE_SPEND_FILE", dir.resolve("advice-spend.txt").toString());
  }

  @AfterEach
  void restoreTheLog() {
    System.setOut(out);
    System.setErr(err);
  }

  private AdviceSource source(AdviceSettings settings) {
    return AdviceSetup.source(settings, env::get, Clock.systemUTC());
  }

  private String log() {
    return logged.toString(StandardCharsets.UTF_8);
  }

  private static AdviceSource.Question question(Adviser adviser, String text) {
    return new AdviceSource.Question(adviser, text, List.of(), Optional.empty());
  }

  @Test
  void whileAdviceIsOffNoAdviserIsConnectedEvenWithAKey() {
    env.put("ANTHROPIC_API_KEY", KEY);

    assertInstanceOf(NotConnectedAdvice.class, source(AdviceSettings.off()));
    assertEquals("", log());
  }

  @Test
  void withoutAKeyTheAdvisersAreNotConnectedAndTheLogSaysSo() {
    assertInstanceOf(NotConnectedAdvice.class, source(AdviceSettings.on()));
    assertTrue(log().contains("ANTHROPIC_API_KEY is not set): the advisers are not connected"), log());

    env.put("ANTHROPIC_API_KEY", "   ");
    assertInstanceOf(NotConnectedAdvice.class, source(AdviceSettings.on()));
  }

  @Test
  void theKeyCanBeKeptInAFileOfItsOwn() throws Exception {
    final Path keyFile = Files.writeString(dir.resolve("anthropic-key"), KEY + "\n");
    if (POSIX) {
      Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------"));
    }
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      env.put("ANTHROPIC_API_KEY_FILE", keyFile.toString());
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());

      source(AdviceSettings.on()).answer(question(Adviser.APP, "How do I flip the board?"));

      assertEquals(KEY, api.calls().get(0).apiKey());
      assertFalse(log().contains("warning"), log());
      assertFalse(log().contains(KEY), "the key must never be logged");
    }
  }

  @Test
  void aKeyFileThatOthersCanReadIsReported() throws Exception {
    // Windows has no such permissions; there the check is skipped, and so is this test.
    assumeTrue(POSIX);
    final Path keyFile = Files.writeString(dir.resolve("anthropic-key"), KEY);
    Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-r--r--"));
    env.put("ANTHROPIC_API_KEY_FILE", keyFile.toString());
    env.put("ANTHROPIC_BASE_URL", "http://127.0.0.1:9");

    assertInstanceOf(ClaudeAdvice.class, source(AdviceSettings.on()));
    assertTrue(log().contains("can be read by other users of this machine. Restrict it: chmod 600."), log());
    assertFalse(log().contains(KEY), "the key must never be logged");
  }

  @Test
  void aKeyFileThatIsMissingOrEmptyLeavesTheAdvisersUnconnected() throws Exception {
    env.put("ANTHROPIC_API_KEY_FILE", dir.resolve("missing").toString());
    // The file is named, so the variable is not used instead: a mistake in the path must show.
    env.put("ANTHROPIC_API_KEY", KEY);
    assertInstanceOf(NotConnectedAdvice.class, source(AdviceSettings.on()));
    assertTrue(log().contains("cannot be read: NoSuchFileException"), log());

    env.put("ANTHROPIC_API_KEY_FILE", Files.writeString(dir.resolve("empty"), "  \n").toString());
    assertInstanceOf(NotConnectedAdvice.class, source(AdviceSettings.on()));
    assertTrue(log().contains("does not hold a key"), log());
  }

  @Test
  void theTestVerdictsKeepTheStandInEvenWithAKey() {
    env.put("ANTHROPIC_API_KEY", KEY);
    env.put("OTB_ADVICE_TEST_VERDICTS", "on");

    final AdviceSource source = source(AdviceSettings.on());
    assertInstanceOf(NotConnectedAdvice.class, source);
    assertEquals(Conduct.GROSS, source.answer(question(Adviser.ARBITER, "[conduct:gross]")).conduct());
  }

  @Test
  void withAKeyTheAdvisersAskClaudeWithTheOwnersSettings() throws Exception {
    final Path fide = Files.createDirectory(dir.resolve("fide"));
    Files.writeString(fide.resolve("01-laws-of-chess.txt"), "Article 4: The act of moving the pieces.");
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      api.respond(call -> FakeAnthropicApi.message("MODERATE", "ANSWERED", "The touch-move rule is Article 4."));
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_MODEL", "claude-sonnet-5-5");
      env.put("OTB_ADVICE_EFFORT", "medium");
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.5");
      env.put("OTB_ADVICE_FIDE_DIR", fide.toString());

      final AdviceSource source = source(AdviceSettings.on());
      assertInstanceOf(ClaudeAdvice.class, source);
      assertEquals(new AdviceSource.Reply(Conduct.MODERATE, "The touch-move rule is Article 4."),
          source.answer(question(Adviser.ARBITER, "What is the touch-move rule, you moron?")));

      final JsonObject body = api.calls().get(0).body();
      assertEquals(KEY, api.calls().get(0).apiKey());
      assertEquals("claude-sonnet-5-5", body.get("model").getAsString());
      assertEquals("medium", body.getAsJsonObject("output_config").get("effort").getAsString());
      // The arbiter answers from the policies of this board and from the owner's FIDE texts.
      final String documents = body.getAsJsonArray("system").get(1).getAsJsonObject().get("text").getAsString();
      assertTrue(documents.contains("<document name=\"Arbiter policies and deviations\">"));
      assertTrue(documents.contains("<document name=\"laws of chess\">\nArticle 4: The act of moving the pieces."));

      // The log names the model, the limit and the documents - never the key.
      assertTrue(log().contains("[advice] connected: model claude-sonnet-5-5, effort medium, documents kept ready"
          + " for five minutes, daily limit $0.50"), log());
      assertTrue(log().contains("1 of them FIDE texts"), log());
      assertFalse(log().contains(KEY), "the key must never be logged");
    }
  }

  @Test
  void appAdviceAnswersFromTheDocumentsOfTheApplication() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());

      source(AdviceSettings.on()).answer(question(Adviser.APP, "How do I flip the board?"));

      final JsonObject body = api.calls().get(0).body();
      assertEquals("claude-opus-5-5", body.get("model").getAsString());
      final String documents = body.getAsJsonArray("system").get(1).getAsJsonObject().get("text").getAsString();
      for (final String name : List.of("README", "Manual", "Specification", "Arbiter policies and deviations")) {
        assertTrue(documents.contains("<document name=\"" + name + "\">"), name);
      }
    }
  }

  @Test
  void withoutFideTextsTheLogSaysWhatTheArbiterAnswersFrom() throws Exception {
    env.put("ANTHROPIC_API_KEY", KEY);
    env.put("ANTHROPIC_BASE_URL", "http://127.0.0.1:9");

    assertInstanceOf(ClaudeAdvice.class, source(AdviceSettings.on()));
    assertTrue(log().contains("no FIDE texts (OTB_ADVICE_FIDE_DIR is not set): the arbiter answers from the model's"
        + " own knowledge"), log());
  }

  @Test
  void anUnknownModelWithoutPricesIsReported() {
    env.put("ANTHROPIC_API_KEY", KEY);
    env.put("ANTHROPIC_BASE_URL", "http://127.0.0.1:9");
    env.put("OTB_ADVICE_MODEL", "some-later-model");

    source(AdviceSettings.on());
    assertTrue(log().contains("no prices are known for the model some-later-model"), log());
  }

  @Test
  void withoutADailyLimitAdviceStaysOpenWhateverItCosts() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      // A million tokens read anew are four dollars at the prices of Opus: twice the former default limit.
      api.respond(call -> FakeAnthropicApi.reply("end_turn",
          "{\"conduct\":\"NONE\",\"scope\":\"ANSWERED\",\"text\":\"An answer.\"}", 1_000_000, 0, 0, 0));
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_MODEL", "claude-opus-5-5");

      final AdviceSource source = source(AdviceSettings.on());
      for (int i = 0; i < 3; i++) {
        source.answer(question(Adviser.APP, "Question " + i + "?"));
        assertEquals(Optional.empty(), source.unavailable());
      }
      assertTrue(log().contains("no daily limit (spent today $0.00)"), log());
      // The day's sum is still counted, and a restart carries it.
      source(AdviceSettings.on());
      assertTrue(log().contains("no daily limit (spent today $12.00)"), log());
    }
  }

  @Test
  void theDailyLimitOfTheOwnerClosesAdvice() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      // 1200 tokens read and 80 written are about 0.6 cents at the prices of the default model.
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.01");

      final AdviceSource source = source(AdviceSettings.on());
      source.answer(question(Adviser.APP, "One?"));
      assertEquals(Optional.empty(), source.unavailable());
      source.answer(question(Adviser.APP, "Two?"));
      assertEquals(Optional.of(ClaudeAdvice.LIMIT_REACHED), source.unavailable());

      // And a restart of the server does not open it again.
      assertEquals(Optional.of(ClaudeAdvice.LIMIT_REACHED), source(AdviceSettings.on()).unavailable());
    }
  }

  @Test
  void theOwnerCanHaveTheDocumentsKeptReadyForAnHour() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      // 10,000 tokens kept ready: 5 cents for five minutes, 8 cents for an hour, at the prices of the model.
      api.respond(call -> FakeAnthropicApi.reply("end_turn",
          "{\"conduct\":\"NONE\",\"scope\":\"ANSWERED\",\"text\":\"An answer.\"}", 0, 10_000, 0, 0));
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_KEEP_READY", "1h");
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.07");

      final AdviceSource source = source(AdviceSettings.on());
      source.answer(question(Adviser.APP, "One?"));

      assertEquals("1h", api.calls().get(0).body().getAsJsonArray("system").get(1).getAsJsonObject()
          .getAsJsonObject("cache_control").get("ttl").getAsString());
      assertEquals(Optional.of(ClaudeAdvice.LIMIT_REACHED), source.unavailable());
      assertTrue(log().contains("documents kept ready for an hour"), log());
    }
  }

  @Test
  void theOwnersPricesReplaceTheKnownOnes() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.01");
      env.put("OTB_ADVICE_PRICE_INPUT", "100");
      env.put("OTB_ADVICE_PRICE_OUTPUT", "not a number");

      final AdviceSource source = source(AdviceSettings.on());
      source.answer(question(Adviser.APP, "One?"));
      // 1200 tokens at 100 dollars a million are 12 cents: over the limit after one question.
      assertEquals(Optional.of(ClaudeAdvice.LIMIT_REACHED), source.unavailable());
      assertTrue(log().contains("Invalid number for OTB_ADVICE_PRICE_OUTPUT"), log());
    }
  }

  /** Review of 2026-12-22: a partial or invalid override undercounted Haiku's long prompts. */
  @ParameterizedTest
  @NullSource
  @ValueSource(strings = { "0.50", "not a number" })
  void aPartialPriceOverrideKeepsHaikusPricesForALongPrompt(String outputPrice) throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      // 150,000 tokens read anew: 7.5 cents at Haiku's prices for a long prompt, 1.5 at its short ones.
      api.respond(call -> FakeAnthropicApi.reply("end_turn",
          "{\"conduct\":\"NONE\",\"scope\":\"ANSWERED\",\"text\":\"An answer.\"}", 150_000, 0, 0, 0));
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_MODEL", "claude-haiku-5-5");
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.05");
      if (outputPrice != null) {
        env.put("OTB_ADVICE_PRICE_OUTPUT", outputPrice);
      }

      final AdviceSource source = source(AdviceSettings.on());
      source.answer(question(Adviser.ARBITER, "One?"));
      assertEquals(Optional.of(ClaudeAdvice.LIMIT_REACHED), source.unavailable());
      if ("not a number".equals(outputPrice)) {
        assertTrue(log().contains("Invalid number for OTB_ADVICE_PRICE_OUTPUT='not a number', using the known price"),
            log());
      }
    }
  }

  @Test
  void theOwnersInputPriceHoldsForALongPromptToo() throws Exception {
    try (FakeAnthropicApi api = new FakeAnthropicApi()) {
      api.respond(call -> FakeAnthropicApi.reply("end_turn",
          "{\"conduct\":\"NONE\",\"scope\":\"ANSWERED\",\"text\":\"An answer.\"}", 150_000, 0, 0, 0));
      env.put("ANTHROPIC_API_KEY", KEY);
      env.put("ANTHROPIC_BASE_URL", api.baseUrl());
      env.put("OTB_ADVICE_MODEL", "claude-haiku-5-5");
      env.put("OTB_ADVICE_DAILY_LIMIT_USD", "0.05");
      env.put("OTB_ADVICE_PRICE_INPUT", "0.10");

      final AdviceSource source = source(AdviceSettings.on());
      source.answer(question(Adviser.ARBITER, "One?"));
      // 150,000 tokens at the owner's 10 cents a million: 1.5 cents, under the limit.
      assertEquals(Optional.empty(), source.unavailable());
    }
  }

  @Test
  void anUnknownModelWithSomePricesIsStillReported() {
    env.put("ANTHROPIC_API_KEY", KEY);
    env.put("ANTHROPIC_BASE_URL", "http://127.0.0.1:9");
    env.put("OTB_ADVICE_MODEL", "some-later-model");
    env.put("OTB_ADVICE_PRICE_INPUT", "1");

    source(AdviceSettings.on());
    assertTrue(log().contains("no prices are known for the model some-later-model"), log());
  }
}
