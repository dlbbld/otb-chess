// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.game;

import java.util.ArrayList;
import java.util.List;

import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.event.BoardEvent;

/**
 * What the board registered in one game, in the order it happened: every piece that was touched, moved, taken off or
 * put on, every press of the clock, every call of the arbiter in the words the players were shown, the offers and
 * claims, and the result. The counters of the game (illegal moves, warnings) say how often; this record says what and
 * when.
 *
 * <p>
 * It is written for the arbiter's advice (E-006): {@link #toText()} gives it as plain text with an explanation of its
 * lines, to be read by a model. It is kept in memory with the game and is never written to a file or a log.
 */
public final class GameRecord {

  /** What a line of the record is about. */
  public enum Kind {
    /** The start of the game and its settings. */
    GAME("Game"),
    /** One movement of a piece on the board, before the clock is pressed. */
    BOARD("Board"),
    /** A press of the clock, or the arbiter restarting it. */
    CLOCK("Clock"),
    /** A move that was accepted. */
    MOVE("Move"),
    /** A call of the arbiter. */
    ARBITER("Arbiter"),
    /** A draw offer or a draw claim and its answer. */
    DRAW("Draw"),
    /** How the game ended. */
    RESULT("Result");

    private final String label;

    Kind(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /**
   * @param moveNumber the number of the move that was being played
   * @param toMove     the side that had the move
   * @param kind       what the line is about
   * @param text       what happened, as a sentence in the third person
   */
  public record Entry(int moveNumber, Side toMove, Kind kind, String text) {
  }

  /**
   * As many lines as are kept. A game does not come near it; the limit keeps a scripted client from growing the
   * record without end. Past it the oldest piece movements go first: the calls, the moves and the result stay.
   */
  public static final int MAX_ENTRIES = 3000;

  private final int maxEntries;
  private final List<Entry> entries = new ArrayList<>();
  private int omitted;

  public GameRecord() {
    this(MAX_ENTRIES);
  }

  GameRecord(int maxEntries) {
    this.maxEntries = maxEntries;
  }

  /**
   * Adds a line. Nothing happens in a game after its result, so a line that arrives after the result belongs to the
   * action that ended the game - the call that lost it, the acceptance that drew it - and is placed before the
   * result.
   */
  public synchronized void add(int moveNumber, Side toMove, Kind kind, String text) {
    final Entry entry = new Entry(moveNumber, toMove, kind, text);
    final int last = entries.size() - 1;
    if (kind != Kind.RESULT && last >= 0 && entries.get(last).kind() == Kind.RESULT) {
      entries.add(last, entry);
    } else {
      entries.add(entry);
    }
    if (entries.size() > maxEntries) {
      dropOldest();
    }
  }

  private void dropOldest() {
    for (int i = 0; i < entries.size(); i++) {
      if (entries.get(i).kind() == Kind.BOARD) {
        entries.remove(i);
        omitted++;
        return;
      }
    }
    // Only calls and moves are left: the oldest of them goes, but never the start of the game.
    entries.remove(Math.min(1, entries.size() - 1));
    omitted++;
  }

  public synchronized List<Entry> entries() {
    return List.copyOf(entries);
  }

  /** @return how many lines were dropped because the record was full */
  public synchronized int omitted() {
    return omitted;
  }

  /**
   * The record as text for the arbiter: an explanation of the lines, then the lines under the move they belong to.
   */
  public synchronized String toText() {
    final StringBuilder text = new StringBuilder();
    text.append("RECORD OF THE GAME - what the board registered, in the order it happened.\n");
    text.append("How to read it:\n");
    text.append("- The lines stand under the move that was being played and the side that had the move.\n");
    text.append("- \"Board\" lines are single movements of a piece before the clock was pressed: a piece touched\n");
    text.append("  (picked up and put back on its square), moved to another square, taken off the board or put on\n");
    text.append("  it. They are what the touch-move and released-piece rules are applied to. A piece movement is\n");
    text.append("  not yet a move: the move is completed with the press of the clock.\n");
    text.append("- \"Clock\" lines are presses of the clock, and the arbiter restarting the clock after a pause.\n");
    text.append("- \"Move\" lines are moves the arbiter accepted, in algebraic notation.\n");
    text.append("- \"Arbiter\" lines are calls of the arbiter, with the words the player was shown on the board.\n");
    text.append("  After such a call the clocks are stopped until the position is restored and play continues.\n");
    text.append("- \"Draw\" lines are draw offers and draw claims with their answer. \"Result\" is how the game ended.\n");
    if (omitted > 0) {
      text.append("- The record was full: ").append(omitted)
          .append(" of the oldest lines, piece movements first, are no longer in it.\n");
    }
    text.append('\n');
    int moveNumber = -1;
    Side toMove = null;
    for (final Entry entry : entries) {
      if (entry.kind() == Kind.GAME || entry.kind() == Kind.RESULT) {
        text.append(entry.kind().label()).append(": ").append(entry.text()).append('\n');
        moveNumber = -1;
        continue;
      }
      if (entry.moveNumber() != moveNumber || entry.toMove() != toMove) {
        moveNumber = entry.moveNumber();
        toMove = entry.toMove();
        text.append("Move ").append(moveNumber).append(", ").append(sideName(toMove)).append(" to move:\n");
      }
      text.append("  ").append(entry.kind().label()).append(": ").append(entry.text()).append('\n');
    }
    return text.toString();
  }

  // ===== Wording =====

  /** One movement of a piece as a sentence, e.g. "White touched the pawn on e2." */
  public static String describe(Side side, BoardEvent event) {
    final String actor = sideName(side);
    final String piece = pieceOf(side, event.piece());
    return switch (event.type()) {
      case CLICK -> actor + " touched " + piece + " on " + name(event.square()) + ".";
      case DRAG_MOVE ->
          actor + " moved " + piece + " from " + name(event.square()) + " to " + name(event.targetSquare()) + ".";
      case DRAG_CAPTURE -> actor + " moved " + piece + " from " + name(event.square()) + " onto "
          + name(event.targetSquare()) + ", where " + pieceOf(side, event.displacedPiece())
          + " stood; that piece went to the side of the board.";
      case REMOVE -> actor + " took " + piece + " on " + name(event.square()) + " off the board.";
      case RESTORE_TO_EMPTY ->
          actor + " put " + piece + " from the side of the board on " + name(event.targetSquare()) + ".";
      case RESTORE_TO_OCCUPIED -> actor + " put " + piece + " from the side of the board on "
          + name(event.targetSquare()) + ", where " + pieceOf(side, event.displacedPiece())
          + " stood; that piece went to the side of the board.";
    };
  }

  /** "the pawn" for an own piece, "Black's pawn" for a piece of the opponent. */
  private static String pieceOf(Side actor, Piece piece) {
    if (piece == null || piece == Piece.NONE) {
      return "a piece";
    }
    final String type = switch (piece.getPieceType()) {
      case KING -> "king";
      case QUEEN -> "queen";
      case ROOK -> "rook";
      case BISHOP -> "bishop";
      case KNIGHT -> "knight";
      case PAWN -> "pawn";
      default -> "piece";
    };
    return piece.getSide() == actor ? "the " + type : sideName(piece.getSide()) + "'s " + type;
  }

  private static String name(Square square) {
    return square == null || square == Square.NONE ? "an unknown square" : square.name().toLowerCase();
  }

  static String sideName(Side side) {
    return switch (side) {
      case WHITE -> "White";
      case BLACK -> "Black";
      default -> "Nobody";
    };
  }
}
