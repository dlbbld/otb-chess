// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.placement;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 *
 * <p>
 * Since the owner's change of 2026-12-21 two feet never overlap on the board. A piece set down with its foot over
 * the foot of another piece, without standing on that piece's square, has <em>knocked that piece off</em>: it leaves
 * the board and is shown at the side, but keeps counting on its square for the rules until it is put back
 * ({@link #knockedOff()}). Nothing is pushed.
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
   * @param clear  whether it lies in a clear placement: it counts for the square it lies on
   * @param liesOn the squares its inner circle lies on: its square for a clear placement, up to four otherwise
   * @param inside whether its inner circle lies completely inside its square; a clear piece that is not inside is
   *               over the line by no more than the margin
   */
  public record PlacedPiece(int id, Piece piece, int x, int y, Square square, Square origin, boolean clear,
      List<Square> liesOn, boolean inside) {
  }

  /** What the hand did to a piece that stood on a square, apart from what the release is for the rules. */
  public enum Handling {
    /** Nothing to say: the piece did not stand on a square, or the arbiter had asked for it to be corrected. */
    NONE,
    /** Picked up and set down on its square where it lay, or shifted by no more than a touch. */
    TOUCHED,
    /** Shifted on its square and nearer to its centre than before. */
    ADJUSTED,
    /** Shifted on its square, neither nearer to its centre nor farther from it. */
    MOVED_AROUND,
    /** Shifted on its square and farther from its centre than before. */
    DISPLACED,
    /** Taken off its square: between squares, on another square, or off the board. */
    PUSHED_OFF
  }

  /**
   * A piece that was knocked off the board by a piece set down over its foot. It counts on its square until it is
   * put back.
   */
  public record KnockedOff(int id, Piece piece, Square square) {
  }

  /**
   * What a release did.
   *
   * @param event      the event for the rules; empty when the release is none for them
   * @param id         the number of the piece
   * @param offBoard   the piece left the board
   * @param capturedId the number of the piece that this release put to the side, or 0
   * @param handling   what the hand did to a piece that stood on a square; ruled on once the move is made
   * @param home       the square the piece stood on, for {@link Handling#PUSHED_OFF}
   * @param knockedOff the pieces this release knocked off the board and that count on their square still
   * @param othersLeft whether any other piece left the board through this release, knocked off or simply put to
   *                   the side: both pages are then sent where the pieces lie
   */
  public record Release(Optional<BoardEvent> event, int id, Piece piece, int x, int y, boolean offBoard,
      int capturedId, Handling handling, Square home, List<KnockedOff> knockedOff, boolean othersLeft) {
  }

  /** Why an adjustment with J'adoube was undone. */
  public enum Undone {
    NO,
    /** The piece lay between squares: it stands on no square and cannot be adjusted. */
    UNCLEAR_PIECE,
    /** It was let go on another square, between squares or off the board. */
    OFF_ITS_SQUARE,
    /** It would stand farther from the centre of its square than before. */
    WORSE,
    /** Its foot would stand on the foot of another piece. */
    ON_ANOTHER_PIECE
  }

  /**
   * What became of an adjustment with J'adoube.
   *
   * @param accepted whether the piece was adjusted; otherwise it lies where it lay
   * @param x        where the piece lies now
   * @param undone   why it was not adjusted
   */
  public record Adjustment(boolean accepted, int id, Piece piece, int x, int y, Undone undone) {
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
      final Measured measured = PlacementMeasure.measure(x, y, radius);
      return new PlacedPiece(id, piece, x, y, square, origin, clear, measured.squares(), clear && measured.inside());
    }
  }

  private final int radius;
  // In the order the pieces were set down: a later piece is drawn over an earlier one.
  private final List<Entry> entries = new ArrayList<>();
  // Knocked off the board and not yet put back: they count on their square, and lie at the side.
  private final List<KnockedOff> knockedOff = new ArrayList<>();
  // Pieces the arbiter asked the player to put back, with the square they belong on: handling them is not ruled on
  // until they stand on it again, or the turn ends.
  private final Map<Integer, Square> excused = new HashMap<>();
  // Pieces the arbiter asked the player to place inside the square they stand on: shifting one on its square is not
  // ruled on until it is inside, or the turn ends. Taking it off the square is. The request is for the piece on this
  // square, whatever its number: a piece put back from the side gets a new one.
  private final Map<Square, Piece> toPlaceInside = new EnumMap<>(Square.class);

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
    knockedOff.clear();
    excused.clear();
    toPlaceInside.clear();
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
    knockedOff.clear();
    excused.clear();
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
    // A piece that is still over the line after the restoration is still to be placed inside its square.
    toPlaceInside.entrySet().removeIf(request -> entries.stream().noneMatch(entry -> isAskedInside(entry)
        && entry.square == request.getKey() && !PlacementMeasure.measure(entry.x, entry.y, radius).inside()));
  }

  /**
   * A position is going to be restored, by hand or by the arbiter: from now on only what stands on the board
   * counts. A piece that was knocked off is one of the pieces at the side, and the position is complete once it is
   * back.
   */
  public synchronized void startRestoring() {
    knockedOff.clear();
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
    for (final KnockedOff knocked : knockedOff) {
      updates.add(new UpdateSquare(knocked.square(), knocked.piece()));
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

  /** @return the pieces that count for their square but are over a line: not inside the square */
  public synchronized List<PlacedPiece> piecesOverTheLine() {
    return entries.stream().map(entry -> entry.view(radius)).filter(piece -> piece.clear() && !piece.inside())
        .toList();
  }

  /** @return the pieces that were knocked off the board and are not back on their square */
  public synchronized List<KnockedOff> knockedOff() {
    return List.copyOf(knockedOff);
  }

  /**
   * The arbiter asked the player to put this piece back: handling it is not ruled on until it stands on the square
   * again, or the turn ends.
   */
  public synchronized void excuse(int id, Square square) {
    excused.put(id, square);
  }

  /**
   * The arbiter asked the player to place this piece, which stands on its square but over a line, inside the
   * square: shifting it there is not ruled on until it is inside, or the turn ends.
   */
  public synchronized void askInside(PlacedPiece piece) {
    toPlaceInside.put(piece.square(), piece.piece());
  }

  /** @return whether the arbiter asked for this piece to be corrected and that is not done yet */
  public synchronized boolean isExcused(int id) {
    final Entry entry = find(id);
    return excused.containsKey(id) || entry != null && isAskedInside(entry);
  }

  private boolean isAskedInside(Entry entry) {
    return entry.clear && entry.square != Square.NONE && toPlaceInside.get(entry.square) == entry.piece;
  }

  /** The piece was set down: when it is inside the square now, what the arbiter asked for is done. */
  private void settleAskedInside(Entry entry) {
    if (isAskedInside(entry) && PlacementMeasure.measure(entry.x, entry.y, radius).inside()) {
      toPlaceInside.remove(entry.square);
    }
  }

  /** A new turn begins: nothing is left to correct. */
  public synchronized void startTurn() {
    excused.clear();
    toPlaceInside.clear();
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
    return release(mover, id, x, y, false);
  }

  /**
   * @param restoring a position is being restored by hand: nothing is ruled on, and a piece whose foot is
   *                  overlapped simply goes to the side
   */
  public synchronized Release release(Side mover, int id, int x, int y, boolean restoring) {
    final Entry entry = find(id);
    if (entry == null) {
      throw new IllegalArgumentException("no piece " + id + " on the board");
    }
    return settle(mover, entry, x, y, restoring);
  }

  /**
   * The player to move let go of a piece from the side over the board. The page gives it the next free number.
   *
   * @throws IllegalArgumentException when the number is in use or out of range
   */
  public synchronized Release placeFromSide(Side mover, int id, Piece piece, int x, int y) {
    return placeFromSide(mover, id, piece, x, y, false);
  }

  public synchronized Release placeFromSide(Side mover, int id, Piece piece, int x, int y, boolean restoring) {
    if (id < 1 || id > MAX_PIECE_ID || find(id) != null || piece == Piece.NONE) {
      throw new IllegalArgumentException("piece number " + id + " cannot be used");
    }
    final Entry entry = new Entry(id, piece, x, y, Square.NONE, false);
    entries.add(entry);
    return settle(mover, entry, x, y, restoring);
  }

  /**
   * The player to move said J'adoube and let go of this piece. It is adjusted when it stood clearly on a square
   * and is let go clearly on the same square; otherwise it lies where it lay - on another square, across a border
   * or off the board nothing is moved, and a piece that lay unclear cannot be adjusted. J'adoube is for placing a
   * piece better: an adjustment that would leave it farther from the centre of its square, or with its foot on the
   * foot of another piece, is undone as well. Nothing is touched, and nothing is pushed.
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
    Undone undone = Undone.NO;
    if (!entry.clear) {
      undone = Undone.UNCLEAR_PIECE;
    } else if (measured.kind() != Kind.CLEAR || measured.square() != entry.square) {
      undone = Undone.OFF_ITS_SQUARE;
    } else if (PlacementMeasure.squaredDistanceToCentre(x, y, entry.square) > PlacementMeasure
        .squaredDistanceToCentre(entry.x, entry.y, entry.square)) {
      undone = Undone.WORSE;
    } else if (entries.stream()
        .anyMatch(other -> other != entry && PlacementMeasure.overlap(x, y, other.x, other.y, radius))) {
      undone = Undone.ON_ANOTHER_PIECE;
    }
    if (undone != Undone.NO) {
      return new Adjustment(false, entry.id, entry.piece, entry.x, entry.y, undone);
    }
    entry.x = x;
    entry.y = y;
    settleAskedInside(entry);
    return new Adjustment(true, entry.id, entry.piece, x, y, Undone.NO);
  }

  /**
   * What the hand did to a piece that stood clearly on {@code from} and now lies at {@code x}, {@code y}.
   *
   * @param stays whether it still counts for that square
   */
  private static Handling handlingOf(Square from, int oldX, int oldY, int x, int y, boolean stays) {
    if (!stays) {
      return Handling.PUSHED_OFF;
    }
    final long dx = x - oldX;
    final long dy = y - oldY;
    if (dx * dx + dy * dy <= (long) PlacementMeasure.TOUCH_UNITS * PlacementMeasure.TOUCH_UNITS) {
      return Handling.TOUCHED;
    }
    final long before = PlacementMeasure.squaredDistanceToCentre(oldX, oldY, from);
    final long after = PlacementMeasure.squaredDistanceToCentre(x, y, from);
    return after < before ? Handling.ADJUSTED : after == before ? Handling.MOVED_AROUND : Handling.DISPLACED;
  }

  /**
   * Every piece whose foot the piece just set down overlaps leaves the board. One that counts on a square keeps
   * counting there and is to be put back; one that counts on no square - captured for the rules already, or from
   * the side and never placed - simply goes to the side, as does every piece while a position is restored by hand.
   *
   * @return the pieces that are to be put back
   */
  private List<KnockedOff> knockOff(Entry placed, boolean restoring, boolean[] othersLeft) {
    final List<KnockedOff> knocked = new ArrayList<>();
    for (final Entry other : List.copyOf(entries)) {
      if (other == placed || !PlacementMeasure.overlap(placed.x, placed.y, other.x, other.y, radius)) {
        continue;
      }
      entries.remove(other);
      excused.remove(other.id);
      othersLeft[0] = true;
      if (!restoring && other.square != Square.NONE) {
        final KnockedOff off = new KnockedOff(other.id, other.piece, other.square);
        knockedOff.add(off);
        knocked.add(off);
      }
    }
    return knocked;
  }

  private Release settle(Side mover, Entry entry, int x, int y, boolean restoring) {
    final Release release = setDown(mover, entry, x, y, restoring);
    if (!release.offBoard()) {
      settleAskedInside(entry);
    }
    return release;
  }

  private Release setDown(Side mover, Entry entry, int x, int y, boolean restoring) {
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
    // What the hand did to a piece that stood on a square. A piece the arbiter asked to be put back is not ruled on
    // until it stands clearly on its square again; one he asked to be placed inside its square is not ruled on as
    // long as it stays on the square.
    final boolean stoodOnSquare = wasClear && from != Square.NONE && !restoring;
    final boolean staysOnSquare = measured.kind() == Kind.CLEAR && measured.square() == from;
    final Square excusedFor = excused.get(entry.id);
    if (excusedFor != null && measured.kind() == Kind.CLEAR && measured.square() == excusedFor) {
      excused.remove(entry.id);
    }
    final boolean corrected = excusedFor != null || staysOnSquare && isAskedInside(entry);
    final Handling handling = !stoodOnSquare || corrected ? Handling.NONE
        : handlingOf(from, oldX, oldY, x, y, staysOnSquare);
    final Square stoodOn = handling == Handling.PUSHED_OFF ? from : Square.NONE;
    final boolean[] othersLeft = { false };

    if (measured.kind() == Kind.OFF_BOARD) {
      entries.remove(entry);
      excused.remove(entry.id);
      // A piece that counted on no square was off the board for the rules already.
      final Optional<BoardEvent> event = from == Square.NONE ? Optional.empty()
          : Optional.of(BoardEvent.remove(from, piece, now));
      return new Release(event, entry.id, piece, x, y, true, 0, handling, stoodOn, List.of(), false);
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
        final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
        return new Release(Optional.of(BoardEvent.dragMove(home, measured.square(), piece, now)), entry.id, piece, x,
            y, false, 0, handling, stoodOn, knocked, othersLeft[0]);
      }
      if (from == Square.NONE) {
        final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
        return new Release(Optional.empty(), entry.id, piece, x, y, false, 0, handling, stoodOn, knocked,
            othersLeft[0]);
      }
      // It keeps counting on its square. An own piece is touched and says where it was let go, every time: the
      // first such release that can bind the player does (E-005). Lifting an opponent's piece was a touch, once.
      final Optional<BoardEvent> event;
      if (piece.getSide() == mover) {
        event = Optional.of(BoardEvent.releaseUnclear(from, piece, measured.squares(), now));
      } else {
        event = wasClear ? Optional.of(BoardEvent.click(from, piece, now)) : Optional.empty();
      }
      final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
      return new Release(event, entry.id, piece, x, y, false, 0, handling, stoodOn, knocked, othersLeft[0]);
    }

    final Square target = measured.square();
    entry.clear = true;
    entry.origin = target;
    if (from == target) {
      // Back on its own square: a touch if it stood there clearly, nothing new if it lay unclear.
      final Optional<BoardEvent> event = wasClear ? Optional.of(BoardEvent.click(from, piece, now))
          : Optional.empty();
      final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
      return new Release(event, entry.id, piece, x, y, false, 0, handling, stoodOn, knocked, othersLeft[0]);
    }

    // A piece that was knocked off this square still counts on it.
    final KnockedOff knockedHere = knockedOff.stream().filter(off -> off.square() == target).findFirst()
        .orElse(null);
    if (knockedHere != null && from == Square.NONE && home == Square.NONE && knockedHere.piece() == piece) {
      // The knocked-off piece is put back: it stands on its square again, and nothing happened for the rules.
      knockedOff.remove(knockedHere);
      entry.square = target;
      final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
      return new Release(Optional.empty(), entry.id, piece, x, y, false, 0, Handling.NONE, Square.NONE, knocked,
          othersLeft[0]);
    }

    // The piece that counts on the target square, if any. A clear one leaves the board as today; one that lies
    // unclear stays where it lies and counts on no square from now on.
    final Entry occupant = entries.stream().filter(other -> other != entry && other.square == target).findFirst()
        .orElse(null);
    int capturedId = 0;
    if (occupant != null) {
      if (occupant.clear) {
        entries.remove(occupant);
        excused.remove(occupant.id);
        capturedId = occupant.id;
      } else {
        occupant.square = Square.NONE;
      }
    } else if (knockedHere != null) {
      // A piece placed on the square of a knocked-off piece takes it, as a piece standing there: it lies at the
      // side already.
      knockedOff.remove(knockedHere);
    }
    entry.square = target;
    final Piece displaced = occupant != null ? occupant.piece : knockedHere != null ? knockedHere.piece() : Piece.NONE;
    final boolean occupied = displaced != Piece.NONE;
    final BoardEvent event;
    // A half-removed victim set down clearly on another square came from the square it stood on, not from the
    // side: it was moved.
    final Square cameFrom = from != Square.NONE ? from : home != target ? home : Square.NONE;
    if (cameFrom == Square.NONE) {
      event = !occupied ? BoardEvent.restoreToEmpty(target, piece, now)
          : BoardEvent.restoreToOccupied(target, piece, displaced, now);
    } else {
      event = !occupied ? BoardEvent.dragMove(cameFrom, target, piece, now)
          : BoardEvent.dragCapture(cameFrom, target, piece, displaced, now);
    }
    final List<KnockedOff> knocked = knockOff(entry, restoring, othersLeft);
    return new Release(Optional.of(event), entry.id, piece, x, y, false, capturedId, handling, stoodOn, knocked,
        othersLeft[0]);
  }

  private Entry find(int id) {
    return entries.stream().filter(entry -> entry.id == id).findFirst().orElse(null);
  }
}
