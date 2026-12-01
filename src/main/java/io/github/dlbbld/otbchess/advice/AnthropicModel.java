// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.StructuredOutputConfig;
import com.anthropic.models.messages.TextBlockParam;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * Claude, through the Anthropic API with the owner's key.
 *
 * <p>
 * The key is read from the environment of the server process and is passed to the client only: it is never logged,
 * never sent to a page and never part of a request's text. The shape of the reply - verdict, scope, answer - is
 * enforced by the API (structured outputs), so a reply is either complete or counts as no answer. The adviser's
 * instructions and documents are marked to be kept ready by the API (prompt caching): they are the large and
 * unchanging part of every request.
 */
public final class AnthropicModel implements AdviceModel {

  public static final String DEFAULT_MODEL = "claude-opus-5-5";
  public static final String DEFAULT_EFFORT = "low";
  public static final long DEFAULT_MAX_TOKENS = 6000;
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

  /**
   * @param apiKey    the owner's key of the Anthropic API
   * @param baseUrl   another address of the API, or {@code null} for Anthropic's; the tests name a local stand-in
   * @param model     the id of the model
   * @param effort    how much the model reasons before it answers: low, medium or high. More is slower and costs
   *                  more, and in a game the player's clock runs while they wait
   * @param maxTokens the most a reply may take, the model's reasoning included
   * @param timeout   how long a reply is waited for
   * @param keepAnHour whether the API keeps an adviser's instructions and documents ready for an hour instead of
   *                  five minutes. Keeping them costs more once, and every question within that time far less
   */
  public record Settings(String apiKey, String baseUrl, String model, String effort, long maxTokens,
      Duration timeout, boolean keepAnHour) {

    public Settings(String apiKey, String baseUrl, String model, String effort, long maxTokens, Duration timeout) {
      this(apiKey, baseUrl, model, effort, maxTokens, timeout, false);
    }

    public Settings {
      model = model == null || model.isBlank() ? DEFAULT_MODEL : model.strip();
      effort = effort == null ? DEFAULT_EFFORT : effort.strip().toLowerCase(Locale.ROOT);
      if (!List.of("low", "medium", "high").contains(effort)) {
        effort = DEFAULT_EFFORT;
      }
      if (maxTokens < 1000) {
        maxTokens = DEFAULT_MAX_TOKENS;
      }
      if (timeout == null || timeout.isZero() || timeout.isNegative()) {
        timeout = DEFAULT_TIMEOUT;
      }
    }

    /** Never shows the key. */
    @Override
    public String toString() {
      return "model " + model + ", effort " + effort + ", documents kept ready for "
          + (keepAnHour ? "an hour" : "five minutes");
    }
  }

  /** The levels of the verdict, as the model names them. */
  public enum Level {
    NONE(Conduct.NONE),
    MODERATE(Conduct.MODERATE),
    EXTREME(Conduct.EXTREME),
    GROSS(Conduct.GROSS),
    REPORTABLE(Conduct.GROSS_REPORTABLE);

    private final Conduct conduct;

    Level(Conduct conduct) {
      this.conduct = conduct;
    }
  }

  /**
   * The reply the model has to give. The API enforces this shape, and writes the fields in the order of their names:
   * the verdict stands before the text of the answer.
   */
  public record Judgement(Level conduct, Scope scope, String text) {
  }

  private final Settings settings;
  private final AnthropicClient client;

  public AnthropicModel(Settings settings) {
    this.settings = settings;
    final AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().apiKey(settings.apiKey())
        .timeout(settings.timeout()).maxRetries(1);
    if (settings.baseUrl() != null && !settings.baseUrl().isBlank()) {
      builder.baseUrl(settings.baseUrl().strip());
    }
    this.client = builder.build();
  }

  /** The request as the API gets it. */
  StructuredMessageCreateParams<Judgement> params(Request request) {
    final List<TextBlockParam> system = new ArrayList<>();
    for (int i = 0; i < request.system().size(); i++) {
      final TextBlockParam.Builder block = TextBlockParam.builder().text(request.system().get(i));
      if (i == request.system().size() - 1) {
        // Everything up to here is the same for every question to this adviser.
        block.cacheControl(CacheControlEphemeral.builder()
            .ttl(settings.keepAnHour() ? CacheControlEphemeral.Ttl.TTL_1H : CacheControlEphemeral.Ttl.TTL_5M)
            .build());
      }
      system.add(block.build());
    }
    return MessageCreateParams.builder().model(settings.model()).maxTokens(settings.maxTokens())
        .systemOfTextBlockParams(system)
        .outputConfig(StructuredOutputConfig.<Judgement>builder().format(Judgement.class)
            .effort(OutputConfig.Effort.of(settings.effort())).build())
        .addUserMessage(request.user()).build();
  }

  @Override
  public Completion complete(Request request) {
    final StructuredMessage<Judgement> message = client.messages().create(params(request));
    final com.anthropic.models.messages.Usage used = message.usage();
    final Usage usage = new Usage(used.inputTokens(), used.cacheCreationInputTokens().orElse(0L),
        used.cacheReadInputTokens().orElse(0L), used.outputTokens());
    final Optional<StopReason> stop = message.stopReason();
    if (stop.isPresent() && StopReason.REFUSAL.equals(stop.get())) {
      return Completion.failed(Outcome.REFUSED, usage);
    }
    if (stop.isEmpty() || !StopReason.END_TURN.equals(stop.get())) {
      return Completion.failed(Outcome.CUT_OFF, usage);
    }
    final Judgement judgement;
    try {
      judgement = message.content().stream().flatMap(block -> block.text().stream()).map(text -> text.text())
          .findFirst().orElse(null);
    } catch (final RuntimeException e) {
      // Not the shape that was asked for. What it cost is counted all the same.
      return Completion.failed(Outcome.CUT_OFF, usage);
    }
    if (judgement == null || judgement.conduct() == null) {
      return Completion.failed(Outcome.CUT_OFF, usage);
    }
    return Completion.answered(judgement.conduct().conduct,
        judgement.scope() == null ? Scope.ANSWERED : judgement.scope(),
        judgement.text() == null ? "" : judgement.text(), usage);
  }
}
