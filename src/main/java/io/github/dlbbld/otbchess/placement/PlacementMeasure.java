// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.placement;

import java.util.ArrayList;
import java.util.List;

import io.github.dlbbld.ashlarchess.board.enums.Square;

/**
 * The measure of free placement (E-005): where a piece lies is the centre of its image, in whole units with
 * {@value #UNITS_PER_SQUARE} to a square, {@code x} along the files from a to h and {@code y} along the ranks from 1
 * to 8. The inner circle around that centre - the foot of the piece - decides. There are three zones (the owner's
 * change of 2026-12-21): the foot inside one square; the foot over a border by no more than the margin, where the
 * piece still counts for its square; and the foot farther over a border, where the piece lies between squares and
 * counts for none. With the centre outside the board the piece is off the board.
 *
 * <p>
 * A piece that counts for its square is {@link Kind#CLEAR}, with {@link Measured#inside()} saying whether its foot
 * is inside the square; a piece between squares is {@link Kind#UNCLEAR}.
 *
 * <p>
 * The page draws a border around the 64 squares that is as wide as the radius of the inner circle. So a piece can
 * hang over the squares by half its circle, lying unclear on the squares at the rim, and it is off the board exactly
 * when its circle goes over the outer edge of the border: that is when its centre leaves the squares. The border
 * therefore needs no measure of its own.
 *
 * <p>
 * Everything is whole-number arithmetic, so that the page ({@code static/js/placement.js}) computes exactly the same.
 * The two are held together by {@code tests/placement-samples.json}, which both read in their tests.
 */
public final class PlacementMeasure {

  public static final int UNITS_PER_SQUARE = 1024;
  public static final int BOARD_UNITS = 8 * UNITS_PER_SQUARE;
  /** The placement exactness: the area of the inner circle as a percentage of the area of the piece image. */
  public static final int DEFAULT_EXACTNESS_PERCENT = 20;
  // The piece image is 56 of the 64 pixels of a square in each direction (static/css/board.css).
  private static final double PIECE_IMAGE_SHARE = 56.0 / 64.0;

  public enum Kind {
    CLEAR, UNCLEAR, OFF_BOARD
  }

  /** A shift of a piece on its square by no more than this is a touch, not a shift: 5 pixels of a square of 64. */
  public static final int TOUCH_UNITS = 80;

  /**
   * @param kind    clear (the piece counts for its square), unclear (between squares) or off the board
   * @param square  the square the centre is on; {@link Square#NONE} off the board
   * @param squares the squares of the board the inner circle lies on, by file and then by rank; exactly the one
   *                square of a clear placement, none off the board
   * @param inside  whether the inner circle lies completely inside the square; a clear placement that is not
   *                inside is over the line by no more than the margin
   */
  public record Measured(Kind kind, Square square, List<Square> squares, boolean inside) {

    public boolean liesOn(Square other) {
      return squares.contains(other);
    }
  }

  private PlacementMeasure() {
  }

  /** @return the radius of the inner circle in units, for an exactness in percent of the piece's area */
  public static int radiusFor(int exactnessPercent) {
    if (exactnessPercent < 1 || exactnessPercent > 100) {
      throw new IllegalArgumentException("exactness must be 1 to 100 percent");
    }
    return (int) Math.round(PIECE_IMAGE_SHARE * Math.sqrt(exactnessPercent / 100.0 / Math.PI) * UNITS_PER_SQUARE);
  }

  /** @return the margin in units: how far the inner circle may reach over a border while the piece still counts
   *         for its square - a quarter of the circle's width */
  public static int marginFor(int radius) {
    return radius / 2;
  }

  /**
   * The values depend on each other: a piece that is over the line by the margin must never reach the foot of a
   * centred piece on the neighbouring square, or that piece could not be centred with J'adoube. So radius and
   * margin together must stay below half a square.
   *
   * @throws IllegalStateException when they do not
   */
  public static void verify(int radius) {
    if (radius < 1 || radius + marginFor(radius) >= UNITS_PER_SQUARE / 2) {
      throw new IllegalStateException("placement measure: radius " + radius + " and margin " + marginFor(radius)
          + " must together stay below half a square (" + UNITS_PER_SQUARE / 2 + " units)");
    }
  }

  /** @return whether two inner circles of this radius overlap; circles that only touch do not */
  public static boolean overlap(int x1, int y1, int x2, int y2, int radius) {
    final long dx = x1 - x2;
    final long dy = y1 - y2;
    return dx * dx + dy * dy < 4L * radius * radius;
  }

  /** @return the squared distance of a placement to the centre of a square, in units */
  public static long squaredDistanceToCentre(int x, int y, Square square) {
    final long dx = x - centreOfFile(square);
    final long dy = y - centreOfRank(square);
    return dx * dx + dy * dy;
  }

  public static int centreOfFile(Square square) {
    return fileIndex(square) * UNITS_PER_SQUARE + UNITS_PER_SQUARE / 2;
  }

  public static int centreOfRank(Square square) {
    return rankIndex(square) * UNITS_PER_SQUARE + UNITS_PER_SQUARE / 2;
  }

  public static Measured measure(int x, int y, int radius) {
    if (x < 0 || x >= BOARD_UNITS || y < 0 || y >= BOARD_UNITS) {
      return new Measured(Kind.OFF_BOARD, Square.NONE, List.of(), false);
    }
    final int file = x / UNITS_PER_SQUARE;
    final int rank = y / UNITS_PER_SQUARE;
    final int left = x % UNITS_PER_SQUARE;
    final int right = UNITS_PER_SQUARE - left;
    final int below = y % UNITS_PER_SQUARE;
    final int above = UNITS_PER_SQUARE - below;
    final Square square = squareAt(file, rank);
    // A centre exactly the radius away from a border is inside: the circle touches the border, it does not cross
    // it. Up to the margin over the border the piece still counts for its square.
    final int nearest = Math.min(Math.min(left, right), Math.min(below, above));
    if (nearest >= radius - marginFor(radius)) {
      return new Measured(Kind.CLEAR, square, List.of(square), nearest >= radius);
    }
    final List<Square> squares = new ArrayList<>();
    for (int f = file - 1; f <= file + 1; f++) {
      for (int r = rank - 1; r <= rank + 1; r++) {
        if (f < 0 || f > 7 || r < 0 || r > 7) {
          continue;
        }
        // The distance from the centre to the neighbouring square, per direction: none to the own file or rank.
        final long dx = f == file ? 0 : f < file ? left : right;
        final long dy = r == rank ? 0 : r < rank ? below : above;
        if (dx * dx + dy * dy < (long) radius * radius) {
          squares.add(squareAt(f, r));
        }
      }
    }
    return new Measured(Kind.UNCLEAR, square, List.copyOf(squares), false);
  }

  static Square squareAt(int file, int rank) {
    return Square.parse("" + (char) ('a' + file) + (char) ('1' + rank));
  }

  static int fileIndex(Square square) {
    return square.getName().charAt(0) - 'a';
  }

  static int rankIndex(Square square) {
    return square.getName().charAt(1) - '1';
  }
}
