// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The documents the advisers answer from. */
class TestAdviceKnowledge {

  @TempDir
  Path dir;

  @Test
  void appAdviceKnowsTheDocumentsOfThisVersion() {
    final List<AdviceKnowledge.Document> documents = AdviceKnowledge.app();

    assertEquals(List.of("README", "Manual", "Specification", "Arbiter policies and deviations"),
        documents.stream().map(AdviceKnowledge.Document::name).toList());
    // The documents themselves, as the repository has them - not a copy that could go stale.
    assertTrue(documents.get(1).text().contains("# "), "the manual");
    assertTrue(documents.get(2).text().contains("## Advice"), "the specification describes the advice feature");
    assertTrue(documents.get(3).text().contains("A-012"), "the arbiter policies");
  }

  @Test
  void theArbiterKnowsHowThisBoardReadsTheLaws() {
    assertEquals(List.of("Arbiter policies and deviations", "Specification of the application"),
        AdviceKnowledge.arbiterPolicies().stream().map(AdviceKnowledge.Document::name).toList());
  }

  @Test
  void theFideTextsAreTheTextFilesOfTheOwnersFolderInTheOrderOfTheirNames() throws Exception {
    Files.writeString(dir.resolve("02-arbiters_manual.md"), "The manual.\n");
    Files.writeString(dir.resolve("01-fide-laws-of-chess.txt"), "\nArticle 1: The nature of the game.\n");
    Files.writeString(dir.resolve("03-empty.txt"), "   \n");
    Files.writeString(dir.resolve("laws.pdf"), "%PDF");
    Files.writeString(dir.resolve(".hidden.txt"), "hidden");
    Files.createDirectory(dir.resolve("old.txt"));

    assertEquals(
        List.of(new AdviceKnowledge.Document("fide laws of chess", "Article 1: The nature of the game."),
            new AdviceKnowledge.Document("arbiters manual", "The manual.")),
        AdviceKnowledge.fideTexts(dir));
  }

  @Test
  void withoutAFolderThereAreNoFideTexts() {
    assertEquals(List.of(), AdviceKnowledge.fideTexts(null));
    assertEquals(List.of(), AdviceKnowledge.fideTexts(dir.resolve("missing")));
  }

  @Test
  void theDocumentsAreGivenToTheModelInNamedBlocks() {
    final String rendered = AdviceKnowledge.render(List.of(new AdviceKnowledge.Document("Laws \"2023\"", " One. "),
        new AdviceKnowledge.Document("Manual", "Two.")));

    assertEquals("# Documents\n\n<document name=\"Laws '2023'\">\nOne.\n</document>\n\n<document name=\"Manual\">\n"
        + "Two.\n</document>\n", rendered);
    assertEquals(10, AdviceKnowledge.size(List.of(new AdviceKnowledge.Document("a", "12345"),
        new AdviceKnowledge.Document("b", "12345"))));
  }
}
