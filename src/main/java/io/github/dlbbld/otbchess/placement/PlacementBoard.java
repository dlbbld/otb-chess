// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.placement;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.dlbbld.ashlarchess.bitboard.BitboardPosition;
import io.github.dlbbld.ashlarchess.board.enums.Piece;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.core.BitboardPositions;
import io.github.dlbbld.otbchess.core.UpdateSquare;
import io.github.dlbbld.otbchess.event.BoardEvent;
import io.github.dlbbld.otbchess.placement.PlacementMeasure.Kind;
import io.github.dlbbld.otbchess.placement.PlacementMeasure.Measured;

/**
 * The pieces of a game with free placement (E-005), exactly where they lie, and the layer that turns each release
 * into an event the rules know.
 *
 * <p>
 * Every piece on the board has a number, a placement and the square it <em>counts on</em> for the rules:
 * <ul>
 * <li>A piece in a clear placement counts on the square it lies on.</li>
 * <li>A piece let go in an unclear placement keeps counting on the square it stood on before, as a piece that was
 * touched. It is "still on the board" there until it is placed clearly or taken off. So the rules never see a
 * square as empty only because its piece lies across a border. The event of an own piece also carries the squares
 * it was let go across; what they bind the player to is decided by the rules.</li>
 * <li>A piece counts on no square when it came from the side and was let go unclearly, or when another piece was
 * placed clearly on the square it counted on - for the rules that was its capture, although it still lies there.</li>
 * </ul>
 * The position the rules look at is {@link #countedPosition()}. It must not be ruled on while a piece lies unclear
 * ({@link #hasUnclearPiece()}): the caller checks that first.
 */
public final class PlacementBoard {

  /** The largest number a piece from the side may bring; far above what a game uses. */
  public static final int MAX_PIECE_ID = 100_000;
  /** The width of the board in units; a release far outside it is no release of a hand. */
  public static final int MAX_COORDINATE = PlacementMeasure.BOARD_UNITS;

  /**
   * A piece on the board.
   *
   * @param id     its number
   * @param square the square it counts on for the rules, {@link Square#NONE} for none
   * @param origin the square it last stood on in a clear placement, {@link Square#NONE} for a piece that came from
   *               the side and has not stood clearly since. A piece that lies unclear keeps it until it is placed
   *               clearly or taken off, also when it no longer counts on that square.
   * @param clear  whether it lies in a clear placement
   * @param liesOn the squares its inner circle lies on: its square for a clear placement, up to four otherwise
   */
  public record PlacedPiece(int id, Piece piece, int x, int y, Square square, Square origin, boolean clear,
      List<Square> liesOn) {
  }

  /**
   * What a release did.
   *
   * @param event      the event for the rules; empty when the release is none for them
   * @param id         the number of the piece
   * @param offBoard   the piece left the board
   * @param capturedId the number of the piece that this release put to the side, or 0
   * @param shifted    the piece stood clearly on a square and was set down clearly on the same square at another
   *                   spot: for the rules a touch, and once the move is made an adjustment without J'adoube
   */
  public record Release(Optional<BoardEvent> event, int id, Piece piece, int x, int y, boolean offBoard,
      int capturedId, boolean shifted) {
  }

  /**
   * What became of an adjustment with J'adoube.
   *
   * @param accepted   whether the piece was adjusted; otherwise it lies where it lay
   * @param x          where the piece lies now
   * @param wasUnclear the piece lay in an unclear placement and therefore could not be adjusted
   */
  public record Adjustment(boolean accepted, int id, Piece piece, int x, int y, boolean wasUnclear) {
  }

  private static final class Entry {
    private final int id;
    private final Piece piece;
    private int x;
    private int y;
    private Square square;
    private Square origin;
    private boolean clear;

    private Entry(int id, Piece piece, int x, int y, Square square, boolean clear) {
      this.id = id;
      this.piece = piece;
      this.x = x;
      this.y = y;
      this.square = square;
      this.origin = square;
      this.clear = clear;
    }

    private PlacedPiece view(int radius) {
      return new PlacedPiece(id, piece, x, y, square, origin, clear,
          PlacementMeasure.measure(x, y, radius).squares());
    }
  }

  private final int radius;
  // In the order the pieces were set down: a later piece is drawn over an earlier one.
  private final List<Entry> entries = new ArrayList<>();

  public PlacementBoard(int radius, BitboardPosition position) {
    this.radius = radius;
    reset(position);
  }

  public int radius() {
    return radius;
  }

  /** Sets up the position of a new game: every piece centred on its square, numbered anew. */
  public synchronized void reset(BitboardPosition position) {
    entries.clear();
    int id = 1;
    for (final Square square : Square.REAL) {
      final Piece piece = position.get(square);
      if (piece != Piece.NONE) {
        entries.add(new Entry(id++, piece, PlacementMeasure.centreOfFile(square),
            PlacementMeasure.centreOfRank(square), square, true));
      }
    }
  }

  /**
   * Puts the pieces as in a position the arbiter restores (E-005). A piece that stands in a clear placement on a
   * square where the position has this piece stays exactly where it lies, also off the centre: nobody moves it.
   * Every other piece of the position is put on its square by the arbiter, centred - one that was moved away, lies
   * across a border or was taken off. What the position does not have leaves the board.
   */
  public synchronized void arrange(BitboardPosition position) {
    entries.removeIf(
        entry -> !entry.clear || entry.square == Square.NONE || position.get(entry.square) != entry.piece);
    int id = entries.stream().mapToInt(entry -> entry.id).max().orElse(0) + 1;
    for (final Square square : Square.REAL) {
      final Piece piece = position.get(square);
      if (piece != Piece.NONE && entries.stream().noneMatch(entry -> entry.square == square)) {
        entries.add(new Entry(id++, piece, PlacementMeasure.centreOfFile(square),
            PlacementMeasure.centreOfRank(square), square, true));
      }
    }
  }

  /** @return the pieces on the board, the one drawn on top last */
  public synchronized List<PlacedPiece> pieces() {
    return entries.stream().map(entry -> entry.view(radius)).toList();
  }

  /** @return the position the rules look at: every piece on the square it counts on */
  public synchronized BitboardPosition countedPosition() {
    final List<UpdateSquare> updates = new ArrayList<>();
    for (final Entry entry : entries) {
      if (entry.square != Square.NONE) {
        updates.add(new UpdateSquare(entry.square, entry.piece));
      }
    }
    return updates.isEmpty() ? BitboardPosition.EMPTY_POSITION
        : BitboardPositions.withUpdates(BitboardPosition.EMPTY_POSITION, updates);
  }

  public synchronized boolean hasUnclearPiece() {
    return entries.stream().anyMatch(entry -> !entry.clear);
  }

  public synchronized List<PlacedPiece> unclearPieces() {
    return entries.stream().filter(entry -> !entry.clear).map(entry -> entry.view(radius)).toList();
  }

  /** @return whether the pieces stand, all in clear placements, exactly as in this position */
  public synchronized boolean showsClearly(BitboardPosition position) {
    return !hasUnclearPiece() && countedPosition().equals(position);
  }

  /**
   * An opponent's piece that the player to move set down halfway through taking it: it lies unclear with its inner
   * circle still on the square it stood on. It stays one when the capturing piece is placed on that square before
   * it is taken off.
   */
  public synchronized Optional<PlacedPiece> halfRemovedPiece(Side mover) {
    return entries.stream().filter(entry -> !entry.clear && entry.origin != Square.NONE
        && entry.piece.getSide() != mover
        && PlacementMeasure.measure(entry.x, entry.y, radius).liesOn(entry.origin)).map(entry -> entry.view(radius))
        .findFirst();
  }

  public synchronized boolean isOnBoard(int id) {
    return find(id) != null;
  }

  /**
   * The player to move let go of a piece of the board.
   *
   * @throws IllegalArgumentException when no piece on the board has this number
   */
  public synchronized Release release(Side mover, int id, int x, int y) {
    final Entry entry = find(id);
    if (entry == null) {
      throw new IllegalArgumentException("no piece " + id + " on the board");
    }
    return settle(mover, entry, x, y);
  }

  /**
   * The player to move let go of a piece from the side over the board. The page gives it the next free number.
   *
   * @throws IllegalArgumentException when the number is in use or out of range
   */
  public synchronized Release placeFromSide(Side mover, int id, Piece piece, int x, int y) {
    if (id < 1 || id > MAX_PIECE_ID || find(id) != null || piece == Piece.NONE) {
      throw new IllegalArgumentException("piece number " + id + " cannot be used");
    }
    final Entry entry = new Entry(id, piece, x, y, Square.NONE, false);
    entries.add(entry);
    return settle(mover, entry, x, y);
  }

  /**
   * The player to move said J'adoube and let go of this piece. It is adjusted when it stood clearly on a square
   * and is let go clearly on the same square; otherwise it lies where it lay - on another square, across a border
   * or off the board nothing is moved, and a piece that lay unclear cannot be adjusted. Nothing is touched.
   *
   * @throws IllegalArgumentException when no piece on the board has this number
   */
  public synchronized Adjustment adjust(int id, int x, int y) {
    final Entry entry = find(id);
    if (entry == null) {
      throw new IllegalArgumentException("no piece " + id + " on the board");
    }
    final Measured measured = PlacementMeasure.measure(x, y, radius);
    // The piece was picked up and set down, also when it is put back where it lay: it lies on top, on both boards.
    entries.remove(entry);
    entries.add(entry);
    if (!entry.clear || measured.kind() != Kind.CLEAR || measured.square() != entry.square) {
      return new Adjustment(false, entry.id, entry.piece, entry.x, entry.y, !entry.clear);
    }
    entry.x = x;
    entry.y = y;
    return new Adjustment(true, entry.id, entry.piece, x, y, false);
  }

  private Release settle(Side mover, Entry entry, int x, int y) {
    final long now = System.currentTimeMillis();
    final Square from = entry.square;
    final boolean wasClear = entry.clear;
    final int oldX = entry.x;
    final int oldY = entry.y;
    final Piece piece = entry.piece;
    final Measured measured = PlacementMeasure.measure(x, y, radius);
    // The square an opponent's piece belongs to: the one it counts on, or - a victim that was set down halfway
    // through its capture and counts on no square since the capturing piece was placed there - the square it
    // stood on. Carried off that square it is a moved opponent's piece, also on this second release.
    final Square home = from != Square.NONE ? from : piece.getSide() != mover ? entry.origin : Square.NONE;

    if (measured.kind() == Kind.OFF_BOARD) {
      entries.remove(entry);
      // A piece that counted on no square was off the board for the rules already.
      final Optional<BoardEvent> event = from == Square.NONE ? Optional.empty()
          : Optional.of(BoardEvent.remove(from, piece, now));
      return new Release(event, entry.id, piece, x, y, true, 0, false);
    }

    // The piece set down last lies on top.
    entries.remove(entry);
    entries.add(entry);
    entry.x = x;
    entry.y = y;

    if (measured.kind() == Kind.UNCLEAR) {
      entry.clear = false;
      if (piece.getSide() != mover && home != Square.NONE && !measured.liesOn(home)) {
        // An opponent's piece carried off its square is a moved piece, wherever it was let go.
        entry.square = Square.NONE;
        entry.origin = Square.NONE;
        return new Release(Optional.of(BoardEvent.dragMove(home, measured.square(), piece, now)), entry.id, piece, x,
            y, false, 0, false);
      }
      if (from == Square.NONE) {
        return new Release(Optional.empty(), entry.id, piece, x, y, false, 0, false);
      }
      // It keeps counting on its square. An own piece is touched and says where it was let go, every time: the
      // first such release that can bind the player does (E-005). Lifting an opponent's piece was a touch, once.
      final Optional<BoardEvent> event;
      if (piece.getSide() == mover) {
        event = Optional.of(BoardEvent.releaseUnclear(from, piece, measured.squares(), now));
      } else {
        event = wasClear ? Optional.of(BoardEvent.click(from, piece, now)) : Optional.empty();
      }
      return new Release(event, entry.id, piece, x, y, false, 0, false);
    }

    final Square target = measured.square();
    entry.clear = true;
    entry.origin = target;
    if (from == target) {
      // Back on its own square: a touch if it stood there clearly, nothing new if it lay unclear.
      final Optional<BoardEvent> event = wasClear ? Optional.of(BoardEvent.click(from, piece, now))
          : Optional.empty();
      return new Release(event, entry.id, piece, x, y, false, 0, wasClear && (x != oldX || y != oldY));
    }

    // The piece that counts on the target square, if any. A clear one leaves the board as today; one that lies
    // unclear stays where it lies and counts on no square from now on.
    final Entry occupant = entries.stream().filter(other -> other != entry && other.square == target).findFirst()
        .orElse(null);
    int capturedId = 0;
    if (occupant != null) {
      if (occupant.clear) {
        entries.remove(occupant);
        capturedId = occupant.id;
      } else {
        occupant.square = Square.NONE;
      }
    }
    entry.square = target;
    final Piece displaced = occupant == null ? Piece.NONE : occupant.piece;
    final BoardEvent event;
    // A half-removed victim set down clearly on another square came from the square it stood on, not from the
    // side: it was moved.
    final Square cameFrom = from != Square.NONE ? from : home != target ? home : Square.NONE;
    if (cameFrom == Square.NONE) {
      event = occupant == null ? BoardEvent.restoreToEmpty(target, piece, now)
          : BoardEvent.restoreToOccupied(target, piece, displaced, now);
    } else {
      event = occupant == null ? BoardEvent.dragMove(cameFrom, target, piece, now)
          : BoardEvent.dragCapture(cameFrom, target, piece, displaced, now);
    }
    return new Release(Optional.of(event), entry.id, piece, x, y, false, capturedId, false);
  }

  private Entry find(int id) {
    return entries.stream().filter(entry -> entry.id == id).findFirst().orElse(null);
  }
}
