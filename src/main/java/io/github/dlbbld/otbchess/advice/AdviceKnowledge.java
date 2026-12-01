// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * What the advisers know: the documents they answer from.
 *
 * <ul>
 * <li><b>The application's own documents</b> - the README, the manual, the specification and the arbiter policies -
 * are put into the application when it is built (see {@code pom.xml}), so an adviser always knows the version it runs
 * in, and nothing else.</li>
 * <li><b>The FIDE texts</b> - the Laws of Chess, the Arbiters' Manual, the rules on ethics and conduct - are not part
 * of the repository. The owner keeps them as text files in a folder of the server ({@code OTB_ADVICE_FIDE_DIR}); they
 * are read once, when the server starts.</li>
 * </ul>
 */
public final class AdviceKnowledge {

  /**
   * @param name what the document is, as the adviser is told
   * @param text its text
   */
  public record Document(String name, String text) {
  }

  private static final String RESOURCES = "/advice/app/";

  private AdviceKnowledge() {
  }

  /** @return the documents of app advice: how the application is used and what it does */
  public static List<Document> app() {
    final List<Document> documents = new ArrayList<>();
    add(documents, "README", "README.md");
    add(documents, "Manual", "MANUAL.md");
    add(documents, "Specification", "SPECIFICATION.md");
    add(documents, "Arbiter policies and deviations", "fide-deviations.md");
    return documents;
  }

  /**
   * @return the application's own documents for the arbiter: how this board reads the Laws and what its calls are.
   *         They stand before the FIDE texts
   */
  public static List<Document> arbiterPolicies() {
    final List<Document> documents = new ArrayList<>();
    add(documents, "Arbiter policies and deviations", "fide-deviations.md");
    add(documents, "Specification of the application", "SPECIFICATION.md");
    return documents;
  }

  private static void add(List<Document> documents, String name, String resource) {
    try (InputStream in = AdviceKnowledge.class.getResourceAsStream(RESOURCES + resource)) {
      if (in != null) {
        documents.add(new Document(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
      }
    } catch (final IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * @param directory the owner's folder of FIDE texts, or {@code null}
   * @return its text files ({@code .txt}, {@code .md}), in the order of their names; empty without a folder
   */
  public static List<Document> fideTexts(Path directory) {
    if (directory == null || !Files.isDirectory(directory)) {
      return List.of();
    }
    try (Stream<Path> files = Files.list(directory)) {
      final List<Document> documents = new ArrayList<>();
      for (final Path file : files.filter(Files::isRegularFile).filter(AdviceKnowledge::isText).sorted().toList()) {
        final String text = Files.readString(file, StandardCharsets.UTF_8).strip();
        if (!text.isEmpty()) {
          documents.add(new Document(title(file.getFileName().toString()), text));
        }
      }
      return documents;
    } catch (final IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static boolean isText(Path file) {
    final String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    return !name.startsWith(".") && (name.endsWith(".txt") || name.endsWith(".md"));
  }

  /** "01-fide-laws-of-chess.txt" is the document "fide laws of chess": a leading number only gives the order. */
  static String title(String fileName) {
    final String base = fileName.replaceFirst("\\.[^.]+$", "").replaceFirst("^\\d+[-_ .]*", "");
    final String title = base.replaceAll("[-_]+", " ").strip();
    return title.isEmpty() ? fileName : title;
  }

  /** @return the documents as one text, each in its own named block */
  public static String render(List<Document> documents) {
    final StringBuilder out = new StringBuilder("# Documents\n");
    for (final Document document : documents) {
      out.append("\n<document name=\"").append(document.name().replace('"', '\'')).append("\">\n")
          .append(document.text().strip()).append("\n</document>\n");
    }
    return out.toString();
  }

  /** @return the size of the documents in characters; a token is about four of them */
  public static long size(List<Document> documents) {
    return documents.stream().mapToLong(document -> document.text().length()).sum();
  }
}
