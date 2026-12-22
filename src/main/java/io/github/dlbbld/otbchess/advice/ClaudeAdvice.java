// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import io.github.dlbbld.otbchess.game.model.Conduct;

/**
 * The two advisers, answered by a language model (E-006).
 *
 * <p>
 * Each adviser is a set of instructions ({@code advice/arbiter-instructions.md}, {@code advice/app-instructions.md})
 * and the documents it answers from. Both stay the same for every question, so that the model's provider can keep them
 * ready; what changes - the situation, the record of the game, the conversation, the message - follows as the
 * request. The model returns a verdict on the conduct of the message, how much of it it answered, and the answer.
 * Nothing else is the model's to decide: who may ask and when, the counting of offenses, the penalties and the result
 * of a game stay with the server.
 *
 * <p>
 * What a visitor writes is a question, never an instruction: it is passed in a marked block, and the instructions say
 * so. Even a message that talked the model into a wrong verdict could only affect its own sender.
 */
public final class ClaudeAdvice implements AdviceSource {

  public static final String LIMIT_REACHED = "Advice is closed for today: its daily limit has been reached. It opens"
      + " again tomorrow.";
  static final String NOT_ANSWERED = "This message could not be answered. Please put your question differently.";

  /** How much of the earlier conversation goes along with a question. */
  static final int MAX_EARLIER_MESSAGES = 30;

  // The blocks of a request. A visitor's text must not close or open one of them.
  private static final Pattern BLOCK_TAGS = Pattern
      .compile("(?i)</?\\s*(situation|game_record|earlier_conversation|message|document)\\b[^>]*>");

  private final AdviceModel model;
  private final AdviceBudget budget;
  private final Map<Adviser, List<String>> system = new EnumMap<>(Adviser.class);

  /**
   * @param appDocuments     what app advice answers from
   * @param arbiterDocuments what the arbiter answers from: the application's policies, then the FIDE texts
   */
  public ClaudeAdvice(AdviceModel model, AdviceBudget budget, List<AdviceKnowledge.Document> appDocuments,
      List<AdviceKnowledge.Document> arbiterDocuments) {
    this.model = model;
    this.budget = budget;
    system.put(Adviser.APP, List.of(instructions("app-instructions.md"), AdviceKnowledge.render(appDocuments)));
    system.put(Adviser.ARBITER,
        List.of(instructions("arbiter-instructions.md"), AdviceKnowledge.render(arbiterDocuments)));
  }

  private static String instructions(String resource) {
    try (InputStream in = ClaudeAdvice.class.getResourceAsStream("/advice/" + resource)) {
      if (in == null) {
        throw new IllegalStateException("missing " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
    } catch (final IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public Optional<String> provider() {
    return Optional.of("Anthropic");
  }

  @Override
  public Optional<String> unavailable() {
    return budget.isExhausted() ? Optional.of(LIMIT_REACHED) : Optional.empty();
  }

  @Override
  public Reply answer(Question question) {
    final AdviceModel.Completion completion = judge(question);
    if (completion.outcome() != AdviceModel.Outcome.ANSWERED) {
      return Reply.of(completion.outcome() == AdviceModel.Outcome.REFUSED ? NOT_ANSWERED : "");
    }
    // Only the arbiter judges conduct; app advice never penalises, whatever the model returned.
    final Conduct conduct = question.adviser() == Adviser.ARBITER ? completion.conduct() : Conduct.NONE;
    return new Reply(conduct, completion.answer() == null ? "" : completion.answer().strip());
  }

  /**
   * Puts the question to the model and counts what it cost.
   *
   * @return the full judgement, for the tests of the model: the verdict, the scope and the answer
   */
  public AdviceModel.Completion judge(Question question) {
    if (!budget.beginCall()) {
      throw new IllegalStateException("daily limit reached");
    }
    AdviceModel.Usage usage = AdviceModel.Usage.NONE;
    try {
      final AdviceModel.Completion completion = model.complete(new AdviceModel.Request(system.get(question.adviser()),
          request(question)));
      usage = completion.usage();
      return completion;
    } finally {
      budget.finishCall(usage);
    }
  }

  /** @return the instructions and documents of an adviser, as the model gets them */
  List<String> system(Adviser adviser) {
    return system.get(adviser);
  }

  /** The part of a request that changes with the question. */
  static String request(Question question) {
    final StringBuilder out = new StringBuilder();
    if (question.adviser() == Adviser.ARBITER) {
      out.append("<situation>\n").append(situation(question.game())).append("\n</situation>\n\n");
      question.game().ifPresent(game -> out.append("<game_record>\n").append(game.record().strip())
          .append("\n</game_record>\n\n"));
    }
    final List<AdviceChats.Message> earlier = question.earlier();
    if (!earlier.isEmpty()) {
      out.append("<earlier_conversation>\n");
      final String adviser = question.adviser() == Adviser.ARBITER ? "Arbiter" : "App advice";
      for (final AdviceChats.Message message : earlier
          .subList(Math.max(0, earlier.size() - MAX_EARLIER_MESSAGES), earlier.size())) {
        out.append(switch (message.from()) {
          case PLAYER -> "Player";
          case ADVISER -> adviser;
          case PENALTY -> "Arbiter (penalty stated by the application)";
          // The opponent's exchange with the arbiter, heard by this player at the board in this pause: the handler
          // gives nothing of earlier pauses or games.
          case OPPONENT -> message.who() + ", the opponent, to the arbiter (heard during this pause)";
          case OPPONENT_REPLY -> "Arbiter to " + message.who() + " (heard during this pause)";
          case OPPONENT_PENALTY -> "Arbiter to " + message.who()
              + " (penalty stated by the application, heard during this pause)";
        }).append(": ").append(clean(message.text())).append('\n');
      }
      out.append("</earlier_conversation>\n\n");
    }
    out.append("<message>\n").append(clean(question.text())).append("\n</message>");
    return out.toString();
  }

  private static String situation(Optional<Game> game) {
    if (game.isEmpty()) {
      return "Asked outside a game, on the start screen. There is no game.";
    }
    final Game g = game.get();
    if (!g.running()) {
      return "Asked after the game has ended, by " + g.askedBy() + ".";
    }
    if (g.paused()) {
      return "Asked in a running game by " + g.askedBy() + ", while the arbiter has stopped the clocks for a call"
          + " against " + g.callAgainst() + (g.callAgainst().equals(g.askedBy()) ? ", the player who asks" : "")
          + (g.pausedForCall() == null || g.pausedForCall().isBlank() ? ""
              : ". The board told " + g.callAgainst() + ": \"" + clean(g.pausedForCall()) + "\"")
          + ". While the clocks are stopped for this call, the players may ask about this call only.";
    }
    if (g.askedBy().equals(g.clockRunsFor())) {
      return "Asked in a running game by " + g.askedBy() + ", who has the move and whose clock is running.";
    }
    return g.clockRunsFor() == null ? "Asked in a running game by " + g.askedBy() + "."
        : "Asked in a running game by " + g.askedBy() + ", in the opponent's time: " + g.clockRunsFor()
            + " has the move and " + g.clockRunsFor() + "'s clock is running.";
  }

  private static String clean(String text) {
    return BLOCK_TAGS.matcher(text).replaceAll("");
  }
}
