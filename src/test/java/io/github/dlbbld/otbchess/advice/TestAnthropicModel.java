// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * The connection to Claude, against a stand-in for the Anthropic API on this machine: what the SDK really sends, and
 * what is made of what comes back. No key, no cost.
 */
class TestAnthropicModel {

  private static final String KEY = "test-key-not-a-real-one";

  private FakeAnthropicApi api;

  @BeforeEach
  void start() throws Exception {
    api = new FakeAnthropicApi();
  }

  @AfterEach
  void stop() {
    api.close();
  }

  private AnthropicModel model(String modelId, String effort) {
    return new AnthropicModel(
        new AnthropicModel.Settings(KEY, api.baseUrl(), modelId, effort, 0, Duration.ofSeconds(10)));
  }

  private static AdviceModel.Request request() {
    return new AdviceModel.Request(List.of("The instructions.", "The documents."), "<message>\nA question?\n</message>");
  }

  @Test
  void theRequestCarriesTheModelTheInstructionsAndTheQuestion() {
    model(null, null).complete(request());

    assertEquals(1, api.calls().size());
    final FakeAnthropicApi.Call call = api.calls().get(0);
    assertEquals("/v1/messages", call.path());
    assertEquals(KEY, call.apiKey());
    final JsonObject body = call.body();
    assertEquals(AnthropicModel.DEFAULT_MODEL, body.get("model").getAsString());
    assertEquals(AnthropicModel.DEFAULT_MAX_TOKENS, body.get("max_tokens").getAsLong());

    final JsonArray system = body.getAsJsonArray("system");
    assertEquals(2, system.size());
    assertEquals("The instructions.", system.get(0).getAsJsonObject().get("text").getAsString());
    assertEquals("The documents.", system.get(1).getAsJsonObject().get("text").getAsString());

    final JsonArray messages = body.getAsJsonArray("messages");
    assertEquals(1, messages.size());
    assertEquals("user", messages.get(0).getAsJsonObject().get("role").getAsString());
    assertTrue(messages.get(0).getAsJsonObject().get("content").toString().contains("A question?"));
  }

  @Test
  void theUnchangingPartIsMarkedToBeKeptReady() {
    model(null, null).complete(request());

    final JsonArray system = api.calls().get(0).body().getAsJsonArray("system");
    assertFalse(system.get(0).getAsJsonObject().has("cache_control"));
    final JsonObject kept = system.get(1).getAsJsonObject().getAsJsonObject("cache_control");
    assertEquals("ephemeral", kept.get("type").getAsString());
    assertEquals("5m", kept.get("ttl").getAsString());
  }

  @Test
  void theOwnerCanHaveItKeptReadyForAnHour() {
    new AnthropicModel(new AnthropicModel.Settings(KEY, api.baseUrl(), null, null, 0, Duration.ofSeconds(10), true))
        .complete(request());

    assertEquals("1h", api.calls().get(0).body().getAsJsonArray("system").get(1).getAsJsonObject()
        .getAsJsonObject("cache_control").get("ttl").getAsString());
  }

  @Test
  void theShapeOfTheReplyIsAskedOfTheApi() {
    model(null, "medium").complete(request());

    final JsonObject output = api.calls().get(0).body().getAsJsonObject("output_config");
    assertEquals("medium", output.get("effort").getAsString());
    final JsonObject format = output.getAsJsonObject("format");
    assertEquals("json_schema", format.get("type").getAsString());
    final JsonObject properties = format.getAsJsonObject("schema").getAsJsonObject("properties");
    // The verdict stands before the answer.
    assertEquals(List.of("conduct", "scope", "text"), List.copyOf(properties.keySet()));
    final String conduct = properties.get("conduct").toString();
    for (final String level : List.of("NONE", "MODERATE", "EXTREME", "GROSS", "REPORTABLE")) {
      assertTrue(conduct.contains("\"" + level + "\""), conduct);
    }
  }

  @Test
  void theModelAndTheEffortAreTheOwnersSettings() {
    model("claude-sonnet-5-5", "HIGH").complete(request());

    final JsonObject body = api.calls().get(0).body();
    assertEquals("claude-sonnet-5-5", body.get("model").getAsString());
    assertEquals("high", body.getAsJsonObject("output_config").get("effort").getAsString());
  }

  @Test
  void anUnknownEffortIsTheDefault() {
    model(null, "enormous").complete(request());

    assertEquals(AnthropicModel.DEFAULT_EFFORT,
        api.calls().get(0).body().getAsJsonObject("output_config").get("effort").getAsString());
  }

  @Test
  void aReplyIsReadWithItsVerdictScopeAndCost() {
    api.respond(call -> FakeAnthropicApi.reply("end_turn",
        "{\"conduct\":\"MODERATE\",\"scope\":\"PARTLY\",\"text\":\"En passant is never forced.\"}", 150, 30000,
        2000, 90));

    final AdviceModel.Completion completion = model(null, null).complete(request());

    assertEquals(AdviceModel.Outcome.ANSWERED, completion.outcome());
    assertEquals(Conduct.MODERATE, completion.conduct());
    assertEquals(AdviceModel.Scope.PARTLY, completion.scope());
    assertEquals("En passant is never forced.", completion.answer());
    assertEquals(new AdviceModel.Usage(150, 30000, 2000, 90), completion.usage());
  }

  @Test
  void reportableIsTheGrossOffenseThatWouldBeReported() {
    api.respond(call -> FakeAnthropicApi.message("REPORTABLE", "DECLINED", ""));

    assertEquals(Conduct.GROSS_REPORTABLE, model(null, null).complete(request()).conduct());
  }

  @Test
  void aRefusalOfTheProviderIsNoAnswerButIsCounted() {
    api.respond(call -> FakeAnthropicApi.reply("refusal", null, 900, 0, 0, 5));

    final AdviceModel.Completion completion = model(null, null).complete(request());

    assertEquals(AdviceModel.Outcome.REFUSED, completion.outcome());
    assertEquals(Conduct.NONE, completion.conduct());
    assertEquals(new AdviceModel.Usage(900, 0, 0, 5), completion.usage());
  }

  @Test
  void aReplyThatWasCutOffIsNoAnswerButIsCounted() {
    api.respond(call -> FakeAnthropicApi.reply("max_tokens", "{\"conduct\":\"NONE\",\"scope\":\"ANS", 900, 0, 0,
        6000));

    final AdviceModel.Completion completion = model(null, null).complete(request());

    assertEquals(AdviceModel.Outcome.CUT_OFF, completion.outcome());
    assertEquals(6000, completion.usage().output());
  }

  @Test
  void aReplyOfAnotherShapeIsNoAnswerButIsCounted() {
    api.respond(call -> FakeAnthropicApi.reply("end_turn", "Not the shape that was asked for.", 900, 0, 0, 12));

    final AdviceModel.Completion completion = model(null, null).complete(request());

    assertEquals(AdviceModel.Outcome.CUT_OFF, completion.outcome());
    assertEquals(12, completion.usage().output());
  }

  @Test
  void anErrorOfTheApiIsAFailureAfterOneMoreTry() {
    api.respond(call -> FakeAnthropicApi.error(500, "api_error"));

    assertThrows(RuntimeException.class, () -> model(null, null).complete(request()));
    assertEquals(2, api.calls().size());
  }

  @Test
  void aWrongKeyIsAFailureAtOnce() {
    api.respond(call -> FakeAnthropicApi.error(401, "authentication_error"));

    assertThrows(RuntimeException.class, () -> model(null, null).complete(request()));
    assertEquals(1, api.calls().size());
  }

  @Test
  void theSettingsNeverShowTheKey() {
    final AnthropicModel.Settings settings = new AnthropicModel.Settings(KEY, null, null, null, 0, null);

    assertFalse(settings.toString().contains(KEY));
    assertEquals(AnthropicModel.DEFAULT_TIMEOUT, settings.timeout());
  }
}
