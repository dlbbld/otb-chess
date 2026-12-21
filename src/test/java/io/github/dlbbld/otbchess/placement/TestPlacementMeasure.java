// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.placement.PlacementMeasure.Measured;

/**
 * The measure of free placement (E-005): the inner circle, and what it makes of a placement. The sample placements
 * are the ones the page's own measure is tested against, so the two cannot drift apart.
 */
class TestPlacementMeasure {

  /** Shared with the browser test of {@code static/js/placement.js}. */
  static final Path SAMPLES = Path.of("tests", "placement-samples.json");

  @Test
  void theRadiusFollowsFromTheShareOfThePieceArea() {
    // 0.875 of a square is the piece image; the inner circle has the given share of its area.
    assertEquals(160, PlacementMeasure.radiusFor(10));
    assertEquals(226, PlacementMeasure.radiusFor(20));
    assertEquals(277, PlacementMeasure.radiusFor(30));
    assertThrows(IllegalArgumentException.class, () -> PlacementMeasure.radiusFor(0));
    assertThrows(IllegalArgumentException.class, () -> PlacementMeasure.radiusFor(101));
  }

  /**
   * The board has a border as wide as the radius of the inner circle. A piece is on the board as long as its circle
   * stays on the squares and the border; that is as long as its centre is on a square.
   */
  @Test
  void aPieceIsOnTheBoardUntilItsCircleGoesOverTheOuterEdgeOfTheBorder() {
    final int radius = PlacementMeasure.radiusFor(PlacementMeasure.DEFAULT_EXACTNESS_PERCENT);
    final int a3 = 2 * PlacementMeasure.UNITS_PER_SQUARE + PlacementMeasure.UNITS_PER_SQUARE / 2;

    // The centre on the edge of the squares: half the circle is on the border and reaches its outer edge.
    final Measured half = PlacementMeasure.measure(0, a3, radius);
    assertEquals(PlacementMeasure.Kind.UNCLEAR, half.kind());
    assertEquals(List.of(Square.A3), half.squares(), "it lies on a3 and on the border, on no other square");

    // One unit further the circle is over the outer edge: off the board.
    assertEquals(PlacementMeasure.Kind.OFF_BOARD, PlacementMeasure.measure(-1, a3, radius).kind());
    assertEquals(PlacementMeasure.Kind.OFF_BOARD, PlacementMeasure.measure(a3, -1, radius).kind());
    assertEquals(PlacementMeasure.Kind.OFF_BOARD,
        PlacementMeasure.measure(PlacementMeasure.BOARD_UNITS, a3, radius).kind());
    assertEquals(PlacementMeasure.Kind.OFF_BOARD,
        PlacementMeasure.measure(a3, PlacementMeasure.BOARD_UNITS, radius).kind());

    // In a corner the piece hangs over two sides of the border and lies on the corner square only.
    final Measured corner = PlacementMeasure.measure(0, 0, radius);
    assertEquals(PlacementMeasure.Kind.UNCLEAR, corner.kind());
    assertEquals(List.of(Square.A1), corner.squares());
    final Measured farCorner = PlacementMeasure.measure(PlacementMeasure.BOARD_UNITS - 1,
        PlacementMeasure.BOARD_UNITS - 1, radius);
    assertEquals(List.of(Square.H8), farCorner.squares());
  }

  @Test
  void theSamplePlacementsAreMeasuredAsWritten() throws Exception {
    final JsonObject file = JsonParser.parseString(Files.readString(SAMPLES)).getAsJsonObject();
    final int radius = file.get("radius").getAsInt();
    assertEquals(PlacementMeasure.radiusFor(PlacementMeasure.DEFAULT_EXACTNESS_PERCENT), radius);
    int checked = 0;
    for (final JsonElement element : file.getAsJsonArray("samples")) {
      final JsonObject sample = element.getAsJsonObject();
      final String name = sample.get("name").getAsString();
      final Measured measured = PlacementMeasure.measure(sample.get("x").getAsInt(), sample.get("y").getAsInt(),
          radius);
      assertEquals(sample.get("kind").getAsString(), measured.kind().name(), name);
      assertEquals(sample.get("square").isJsonNull() ? "NONE" : sample.get("square").getAsString(),
          measured.square() == Square.NONE ? "NONE" : measured.square().getName(), name);
      final List<String> squares = new ArrayList<>();
      sample.getAsJsonArray("squares").forEach(square -> squares.add(square.getAsString()));
      assertEquals(squares, measured.squares().stream().map(Square::getName).toList(), name);
      assertEquals(sample.get("inside").getAsBoolean(), measured.inside(), name);
      checked++;
    }
    assertTrue(checked >= 20, "the sample file was read");
  }

  @Test
  void theMarginIsAQuarterOfTheWidthOfTheFoot() {
    final int radius = PlacementMeasure.radiusFor(20);
    assertEquals(226, radius);
    assertEquals(113, PlacementMeasure.marginFor(radius));
    // e4: the foot over the line to e5 by the margin still counts for e4, but is not inside it.
    final int file = PlacementMeasure.centreOfFile(Square.E4);
    final int upperBorder = 4 * PlacementMeasure.UNITS_PER_SQUARE;
    final Measured atTheMargin = PlacementMeasure.measure(file, upperBorder - radius + 113, radius);
    assertEquals(PlacementMeasure.Kind.CLEAR, atTheMargin.kind());
    assertEquals(Square.E4, atTheMargin.square());
    assertEquals(false, atTheMargin.inside());
    final Measured beyond = PlacementMeasure.measure(file, upperBorder - radius + 114, radius);
    assertEquals(PlacementMeasure.Kind.UNCLEAR, beyond.kind());
    assertEquals(List.of(Square.E4, Square.E5), beyond.squares());
  }

  @Test
  void theValuesMustLeaveRoomToCentreANeighbour() {
    // Today: 226 + 113 = 339 of 512 units. A piece over the line by the margin reaches 113 units into the
    // neighbouring square; a centred piece there keeps its foot 286 units away from the line.
    PlacementMeasure.verify(PlacementMeasure.radiusFor(PlacementMeasure.DEFAULT_EXACTNESS_PERCENT));
    PlacementMeasure.verify(341); // 341 + 170 = 511
    assertThrows(IllegalStateException.class, () -> PlacementMeasure.verify(342)); // 342 + 171 = 513
    assertThrows(IllegalStateException.class, () -> PlacementMeasure.verify(0));
    final int radius = 226;
    final int centredFootEdge = PlacementMeasure.UNITS_PER_SQUARE / 2 - radius;
    assertTrue(PlacementMeasure.marginFor(radius) < centredFootEdge);
  }

  @Test
  void twoFeetOverlapWhenTheirCentresAreLessThanTwoRadiiApart() {
    final int radius = 226;
    assertTrue(PlacementMeasure.overlap(1000, 1000, 1451, 1000, radius));
    assertEquals(false, PlacementMeasure.overlap(1000, 1000, 1452, 1000, radius), "touching is no overlap");
    assertTrue(PlacementMeasure.overlap(1000, 1000, 1300, 1300, radius));
    // Two pieces inside neighbouring squares can never overlap.
    assertEquals(false, PlacementMeasure.overlap(4096 - radius, 3584, 4096 + radius, 3584, radius));
  }

  @Test
  void aCentredPieceIsClearOnEverySquare() {
    final int radius = PlacementMeasure.radiusFor(20);
    for (final Square square : Square.REAL) {
      final Measured measured = PlacementMeasure.measure(PlacementMeasure.centreOfFile(square),
          PlacementMeasure.centreOfRank(square), radius);
      assertEquals(PlacementMeasure.Kind.CLEAR, measured.kind());
      assertEquals(square, measured.square());
    }
  }
}
