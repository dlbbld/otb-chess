// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.server;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import org.java_websocket.WebSocket;
import org.junit.jupiter.api.Test;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.dlbbld.ashlarchess.board.LegalMove;
import io.github.dlbbld.ashlarchess.board.enums.Side;
import io.github.dlbbld.ashlarchess.board.enums.Square;
import io.github.dlbbld.otbchess.game.GameSession;
import io.github.dlbbld.otbchess.game.model.GameState;
import io.github.dlbbld.otbchess.placement.PlacementBoard;
import io.github.dlbbld.otbchess.placement.PlacementMeasure;
import io.github.dlbbld.otbchess.server.message.MessageConverter;
import io.github.dlbbld.otbchess.server.model.GameRoom;

/**
 * Exploratory rule fuzzer, not part of the regular suite (the class name keeps Surefire from picking it up).
 *
 * <p>
 * Two simulated clients - mirroring what {@code game.js} does with each server message - drive the real
 * {@link GameWebSocketServer} with random legal moves, half-made moves, stray touches, clock presses, offers, claims,
 * Revert/Ready clicks, page refreshes and timer firings. After every action it checks that no handler failed, that
 * clocks and pause flags agree, that the player whose clock runs can use the board, that both boards and the server
 * show the same position, that a pending draw offer is visible to its recipient, and - from time to time - that an
 * untouched legal move is accepted, that what the arbiter told the player to do is then accepted, and that honest play
 * always gets a move accepted again.
 *
 * <p>
 * Run: {@code mvn -o -q test -Dtest=RuleFuzzer -Dfuzz.count=3000}. Options: {@code -Dfuzz.from} (first seed),
 * {@code -Dfuzz.steps} (actions per game), {@code -Dfuzz.verbose=true -Dfuzz.tail=400} (print the action log of each
 * finding), {@code -Dfuzz.skip=FINAL,COMPLETE,STALE,PENDINGREFRESH} (silence single checks, so that a known
 * finding does not hide further ones; the findings these were added for are fixed, and a run without them is clean).
 *
 * <p>
 * {@code -Dfuzz.mode} chooses the game (E-005):
 * <ul>
 * <li>{@code centred} (the default): the game with centred pieces, as before.</li>
 * <li>{@code free}: free placement of the pieces. The clients keep every piece where it lies, as {@code board.js}
 * does, and let go of pieces anywhere: clearly off the centre, across borders, in corners, on the rim, off the
 * board; they say J'adoube in the own and in the opponent's time and adjust pieces. Checked in addition: both
 * boards and the server have every piece on the same spot, the J'adoube button of both pages follows the server,
 * of the squares the arbiter names in a call about a placement at least one gives a legal move, and such a square
 * gives a move that is accepted (he names every free square and says nothing about legality), a call that names no
 * square leaves a move of the piece that is accepted, and a legal move whose piece is let go across a border of
 * its target square is called, with that square named, and accepted once the piece is placed there. A move that
 * has to be accepted is pressed through the arbiter's last gate: a piece over a line is placed inside its square
 * and a knocked-off piece is put back, then the clock is pressed again.</li>
 * <li>{@code compare}: every seed is played twice, with centred pieces and with free placement in which every
 * release is clear (off the centre, inside the square). Both games must get the same messages, word for word:
 * free placement is a layer in front of the rules and must not change a ruling. Once the move is made nothing more
 * is handled in either game, because only the game with free placement rules on that.</li>
 * </ul>
 */
class RuleFuzzer {
  private static final Gson GSON = new Gson();
  private static final String[] FENS = { "",
      "r3k2r/pppq1ppp/2n2n2/3pp3/3PP3/2N2N2/PPPQ1PPP/R3K2R w KQkq - 0 8",
      "4k3/P6p/8/3pP3/8/8/p6P/4K2R w K d6 0 1", "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1",
      "4k3/1P6/8/8/8/8/6p1/4K3 w - - 0 1", "4k3/4r3/8/8/8/8/4R3/4K3 w - - 99 80",
      "4k3/4r3/8/8/8/8/4R3/4K3 w - - 147 120", "6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1", "rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq - 1 2" };

  static class Tasks {
    final List<Runnable> pending = new ArrayList<>();
    final ScheduledExecutorService executor = (ScheduledExecutorService) Proxy.newProxyInstance(
        ScheduledExecutorService.class.getClassLoader(), new Class<?>[] { ScheduledExecutorService.class },
        (proxy, method, args) -> switch (method.getName()) {
          case "schedule" -> {
            pending.add((Runnable) args[0]);
            yield future();
          }
          case "scheduleAtFixedRate", "scheduleWithFixedDelay" -> future();
          case "shutdownNow" -> List.of();
          case "hashCode" -> System.identityHashCode(proxy);
          case "equals" -> proxy == args[0];
          default -> null;
        });

    static ScheduledFuture<?> future() {
      return (ScheduledFuture<?>) Proxy.newProxyInstance(ScheduledFuture.class.getClassLoader(),
          new Class<?>[] { ScheduledFuture.class }, (p, m, a) -> switch (m.getName()) {
            case "cancel", "isDone", "isCancelled" -> false;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "compareTo", "getDelay" -> m.getReturnType() == int.class ? (Object) 0 : (Object) 0L;
            default -> null;
          });
    }
  }

  class Client {
    final String name;
    String side;
    boolean enabled;
    boolean myTurn;
    boolean active;
    boolean revert;
    boolean ready;
    boolean offerPanel;
    boolean toldFinal;
    String toldCastle;
    String toldTouched;
    boolean toldCastleAny;
    String toldCastleTouchSide;
    String token;
    String gameId;
    Map<String, String> board = new LinkedHashMap<>();
    // Free placement: every piece where it lies, the one on top last (board.js: placements).
    List<Placed> placements = new ArrayList<>();
    int radius;
    boolean jadoubeSaid;
    int otherRulings;
    long adjustmentsUndone;
    // What a call about a placement told the player: the piece, and the squares it has to go to (none named: empty).
    String toldPlacePiece;
    List<String> toldPlaceSquares;
    final List<String> internalErrors = new ArrayList<>();
    final WebSocket socket;

    Client(String name) {
      this.name = name;
      socket = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(), new Class<?>[] { WebSocket.class },
          (proxy, method, args) -> switch (method.getName()) {
            case "send" -> {
              on(JsonParser.parseString((String) args[0]).getAsJsonObject());
              yield null;
            }
            case "isOpen" -> true;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> null;
          });
    }

    void setBoard(JsonObject data) {
      if (data.has("placements")) {
        placements = new ArrayList<>();
        for (final var e : data.getAsJsonArray("placements")) {
          final JsonObject piece = e.getAsJsonObject();
          placements.add(new Placed(piece.get("id").getAsInt(), piece.get("piece").getAsString(),
              piece.get("x").getAsInt(), piece.get("y").getAsInt()));
        }
        radius = data.get("placementRadius").getAsInt();
        deriveBoard();
      } else if (data.has("board")) {
        board = new LinkedHashMap<>();
        for (final var e : data.getAsJsonObject("board").entrySet()) {
          board.put(e.getKey(), e.getValue().getAsString());
        }
      }
    }

    /** board.js getBoardState: the pieces in a clear placement, by square. */
    void deriveBoard() {
      board = new LinkedHashMap<>();
      for (final Square square : Square.REAL) {
        board.put(square.getName(), "NONE");
      }
      for (final Placed placed : placements) {
        final var measured = PlacementMeasure.measure(placed.x, placed.y, radius);
        if (measured.kind() == PlacementMeasure.Kind.CLEAR) {
          board.put(measured.square().getName(), placed.piece);
        }
      }
    }

    /** board.js applyRelease. @return the piece that the release put to the side, or null */
    String applyRelease(int id, String piece, int x, int y) {
      placements.removeIf(placed -> placed.id == id);
      final var measured = PlacementMeasure.measure(x, y, radius);
      String captured = null;
      if (measured.kind() != PlacementMeasure.Kind.OFF_BOARD) {
        if (measured.kind() == PlacementMeasure.Kind.CLEAR) {
          for (final Placed other : placements) {
            final var there = PlacementMeasure.measure(other.x, other.y, radius);
            if (there.kind() == PlacementMeasure.Kind.CLEAR && there.square() == measured.square()) {
              captured = other.piece;
              placements.remove(other);
              break;
            }
          }
        }
        placements.add(new Placed(id, piece, x, y));
      }
      deriveBoard();
      return captured;
    }

    Placed clearOn(String square) {
      for (final Placed placed : placements) {
        final var measured = PlacementMeasure.measure(placed.x, placed.y, radius);
        if (measured.kind() == PlacementMeasure.Kind.CLEAR && measured.square().getName().equals(square)) {
          return placed;
        }
      }
      return null;
    }

    void forgetPlacementCall() {
      toldPlacePiece = null;
      toldPlaceSquares = null;
    }

    /** Reads a call about a placement that speaks of one own piece: which piece, and the squares named for it. */
    void readPlacementCall(String text) {
      forgetPlacementCall();
      final var unclear = java.util.regex.Pattern.compile("It is not clear on which square your (opponent's )?(\\w+) is\\.")
          .matcher(text);
      final var bound = java.util.regex.Pattern.compile("^Your (\\w+) was released on ").matcher(text);
      String piece = null;
      if (unclear.find()) {
        if (unclear.group(1) != null || unclear.find()) {
          return; // an opponent's piece, or several pieces: nothing this check follows
        }
        unclear.reset();
        unclear.find();
        piece = unclear.group(2);
      } else if (bound.find()) {
        piece = bound.group(1);
      }
      if (piece == null) {
        return;
      }
      final List<String> squares = new ArrayList<>();
      final int at = text.indexOf("Place it on ");
      if (at >= 0) {
        final String sentence = text.substring(at, text.indexOf('.', at) < 0 ? text.length() : text.indexOf('.', at));
        final var named = java.util.regex.Pattern.compile("\\b[a-h][1-8]\\b").matcher(sentence);
        while (named.find()) {
          squares.add(named.group());
        }
      }
      toldPlacePiece = piece;
      toldPlaceSquares = squares;
    }

    void turn(JsonObject data) {
      if (data.has("havingMove")) {
        myTurn = data.get("havingMove").getAsString().equals(side);
        enabled = myTurn;
      }
    }

    void on(JsonObject m) {
      final String type = m.get("type").getAsString();
      log.add("    <" + name + " " + type + (m.has("message") ? " \"" + clip(m.get("message").getAsString()) + "\"" : ""));
      if (!FREE_ONLY_MESSAGES.contains(type)) {
        transcript.add(name + " " + type + (m.has("message") ? " \"" + m.get("message").getAsString() + "\"" : "")
            + (m.has("marks") ? " " + m.get("marks") : ""));
      }
      switch (type) {
        case "gameCreated", "gameJoined" -> {
          side = m.get("side").getAsString();
          token = m.get("token").getAsString();
          gameId = m.get("gameId").getAsString();
          setBoard(m);
        }
        case "rematchStarted" -> {
          side = m.get("side").getAsString();
          token = m.get("token").getAsString();
          setBoard(m);
          active = true;
          turn(m);
          offerPanel = false;
          revert = false;
          ready = false;
          toldFinal = false;
          toldCastle = null;
          // A game can end while a ruling is still open (a draw agreed during the restoration pause):
          // what the arbiter asked for in the old game says nothing about the new one.
          toldTouched = null;
          toldCastleAny = false;
          forgetPlacementCall();
          jadoubeSaid = false;
        }
        case "placementsSync" -> setBoard(m);
        case "adjustmentUndone" -> adjustmentsUndone++;
        case "jadoube" -> jadoubeSaid = m.get("armed").getAsBoolean();
        case "unclear_placement" -> {
          // game.js locks the board for the call; gameResumed or the Ready handshake unlocks it.
          enabled = false;
          placementCalls++;
          readPlacementCall(m.get("message").getAsString());
        }
        case "resync" -> {
          side = m.get("side").getAsString();
          setBoard(m);
          final String state = m.get("state").getAsString();
          active = !state.equals("ENDED");
          offerPanel = false;
          revert = false;
          ready = false;
          myTurn = m.get("havingMove").getAsString().equals(side);
          enabled = myTurn && state.equals("IN_PROGRESS");
        }
        case "gameStarted" -> {
          active = true;
          turn(m);
        }
        case "move_accepted" -> {
          toldFinal = false;
          toldCastle = null;
          toldTouched = null;
          toldCastleAny = false;
          forgetPlacementCall();
          myTurn = false;
          enabled = false;
          revert = false;
          ready = false;
          offerPanel = false;
        }
        case "opponentMoved", "boardUpdate" -> {
          setBoard(m);
          turn(m);
          if (type.equals("opponentMoved")) {
            revert = false;
            ready = false;
          }
        }
        case "opponentBoardEvent" -> {
          if (active && !myTurn) {
            final JsonObject event = m.getAsJsonObject("event");
            if (event.get("eventType").getAsString().equals("RELEASE")) {
              applyRelease(event.get("id").getAsInt(), event.get("piece").getAsString(), event.get("x").getAsInt(),
                  event.get("y").getAsInt());
            } else if (!free) {
              apply(board, event);
            }
          }
        }
        case "touch_move_violation", "released_piece_violation" -> {
          otherRulings++;
          revert = false;
          ready = false;
          final String text = m.get("message").getAsString();
          toldFinal = false;
          toldCastle = !text.startsWith("Castling has been started") ? null
              : text.contains("queenside") ? "QUEEN_SIDE" : text.contains("kingside") ? "KING_SIDE" : null;
          final var touched = java.util.regex.Pattern
              .compile("You first touched the \\w+ on ([a-h][1-8]), which has legal moves").matcher(text);
          toldTouched = type.equals("touch_move_violation") && touched.find() ? touched.group(1) : null;
          toldCastleAny = type.equals("touch_move_violation") && text.contains("castling move.");
          toldCastleTouchSide = !toldCastleAny ? null
              : text.contains("perform the queenside castling move") ? "QUEEN_SIDE"
                  : text.contains("perform the kingside castling move") ? "KING_SIDE" : "UNNAMED";
        }
        case "restoreRequired" -> {
          ready = false;
          revert = true;
        }
        case "positionRestored" -> {
          toldFinal = m.get("message").getAsString().contains("your move is final");
          setBoard(m);
          revert = false;
          ready = false;
          if (m.get("autoResumePending").getAsBoolean()) {
            enabled = false;
          }
        }
        case "waitingForReady" -> {
          enabled = false;
          revert = false;
          ready = true;
        }
        case "waitingForOpponentReady" -> enabled = false;
        case "gameResumed" -> {
          revert = false;
          ready = false;
          turn(m);
        }
        case "gameEnded" -> {
          if (m.has("resultType") && name.equals("A")) {
            endings.merge(m.get("resultType").getAsString(), 1, Integer::sum);
          }
          active = false;
          enabled = false;
          offerPanel = false;
        }
        case "drawOffered" -> offerPanel = true;
        case "drawRejected", "drawOfferExpired" -> offerPanel = false;
        case "error" -> {
          if (m.has("devDetail")) {
            internalErrors.add(m.get("devDetail").getAsString());
          }
        }
        default -> {
        }
      }
    }
  }

  /** A piece on a board with free placement. */
  record Placed(int id, String piece, int x, int y) {
  }

  /** Messages that only a game with free placement has; they are no ruling and are left out of the comparison. */
  static final List<String> FREE_ONLY_MESSAGES = List.of("placementsSync", "placementNotice", "jadoube");

  static final int UNIT = PlacementMeasure.UNITS_PER_SQUARE;
  static final int BOARD = PlacementMeasure.BOARD_UNITS;

  static int centreX(String square) {
    return (square.charAt(0) - 'a') * UNIT + UNIT / 2;
  }

  static int centreY(String square) {
    return (square.charAt(1) - '1') * UNIT + UNIT / 2;
  }

  static String clip(String s) {
    return s.length() > 110 ? s.substring(0, 110) + "…" : s;
  }

  static void apply(Map<String, String> board, JsonObject e) {
    final String type = e.get("eventType").getAsString();
    final String sq = e.get("square").getAsString();
    final String target = e.get("targetSquare").getAsString();
    final String piece = e.get("piece").getAsString();
    switch (type) {
      case "DRAG_MOVE", "DRAG_CAPTURE" -> {
        board.put(sq, "NONE");
        board.put(target, piece);
      }
      case "REMOVE" -> board.put(sq, "NONE");
      case "RESTORE_TO_EMPTY", "RESTORE_TO_OCCUPIED" -> board.put(target, piece);
      default -> {
      }
    }
  }

  // ---- per-game state ----
  GameWebSocketServer server;
  Tasks resumeTasks;
  Tasks wrongClockTasks;
  Client a;
  Client b;
  GameRoom room;
  Random rnd;
  List<String> log;
  List<String> sideArea;
  String finding;
  // Free placement (E-005): the game has it; it is played as such (unclear releases, J'adoube); where a piece is
  // let go on its square - a stream of its own, so that both games of a comparison draw the same actions.
  boolean free;
  boolean wild;
  // The comparison of the two games: once the move is made nothing more is handled in either of them, because
  // only the game with free placement rules on that (a piece handled without J'adoube, E-005).
  final boolean comparing = System.getProperty("fuzz.mode", "centred").equals("compare");
  Random spots;
  List<String> transcript;
  // What a run did, for the last line of the output: it shows that the mode was really played.
  long releases;
  long unclearReleases;
  long placementCalls;
  long comparedMessages;
  long sloppyMovesAccepted;
  long namedSquaresFollowed;
  long callsWithoutSquareFollowed;
  long adjustmentsCalled;
  long lateJadoubes;
  final Map<String, Integer> endings = new TreeMap<>();

  GameSession session() {
    return room.getSession();
  }

  Client client(Side side) {
    return side.name().toLowerCase().equals(a.side) ? a : b;
  }

  Client mover() {
    return client(session().getHavingMove());
  }

  Client other() {
    return client(session().getHavingMove().getOppositeSide());
  }

  void send(Client c, JsonObject msg) {
    log.add(c.name + "> " + clip(describe(msg)));
    server.onMessage(c.socket, msg.toString());
  }

  static String describe(JsonObject msg) {
    final JsonObject copy = msg.deepCopy();
    copy.remove("boardState");
    return copy.toString();
  }

  void send(Client c, String type) {
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", type);
    send(c, msg);
  }

  void sendWithBoard(Client c, String type) {
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", type);
    msg.add("boardState", GSON.toJsonTree(c.board));
    send(c, msg);
  }

  void event(Client c, String type, String sq, String target, String piece, String displaced) {
    if (session().isRestorationResumePending() && skip("PENDINGREFRESH")) {
      return; // known: a page refresh inside the 1.5 s resume delay re-enables the board although events are dropped
    }
    if (comparing && session().isMoveMade()) {
      return;
    }
    if (type.equals("REMOVE")) {
      sideArea.add(piece);
    } else if (!displaced.equals("NONE")) {
      sideArea.add(displaced);
    }
    if (free) {
      // The same handling of the pieces, said as the page of a game with free placement says it: which piece
      // was let go, and where - clearly on the square, off its centre.
      final Placed held = c.clearOn(sq);
      if (held == null && !sq.equals("NONE")) {
        return; // the server put the pieces back meanwhile (a release it did not take): the plan is outdated
      }
      switch (type) {
        case "CLICK" -> release(c, held.id(), held.piece(), held.x(), held.y(), false);
        case "DRAG_MOVE", "DRAG_CAPTURE" -> release(c, held.id(), held.piece(), spot(centreX(target)),
            spot(centreY(target)), false);
        case "REMOVE" -> release(c, held.id(), held.piece(), -600, held.y(), false);
        default -> release(c, nextId(c), piece, spot(centreX(target)), spot(centreY(target)), true);
      }
      return;
    }
    final JsonObject e = new JsonObject();
    e.addProperty("eventType", type);
    e.addProperty("square", sq);
    e.addProperty("targetSquare", target);
    e.addProperty("piece", piece);
    e.addProperty("displacedPiece", displaced);
    apply(c.board, e);
    c.toldFinal = false; // the instruction referred to the board as it was
    c.toldCastle = null;
    c.toldTouched = null;
    c.toldCastleAny = false;
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", "boardEvent");
    msg.add("event", e);
    msg.add("boardState", GSON.toJsonTree(c.board));
    send(c, msg);
  }

  /** A spot on a square that is still a clear placement: up to 280 units from the centre in each direction. */
  int spot(int centre) {
    return centre + spots.nextInt(561) - 280;
  }

  int nextId(Client c) {
    return c.placements.stream().mapToInt(Placed::id).max().orElse(0) + 1;
  }

  /** The page of a game with free placement: the piece lies where it was let go, and the server is told. */
  String release(Client c, int id, String piece, int x, int y, boolean fromSide) {
    final String captured = c.applyRelease(id, piece, x, y);
    releases++;
    if (PlacementMeasure.measure(x, y, c.radius).kind() == PlacementMeasure.Kind.UNCLEAR) {
      unclearReleases++;
    }
    c.toldFinal = false; // the instruction referred to the board as it was
    c.toldCastle = null;
    c.toldTouched = null;
    c.toldCastleAny = false;
    c.forgetPlacementCall();
    final JsonObject e = new JsonObject();
    e.addProperty("eventType", "RELEASE");
    e.addProperty("id", id);
    e.addProperty("x", x);
    e.addProperty("y", y);
    if (fromSide) {
      e.addProperty("fromSide", piece);
    }
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", "boardEvent");
    msg.add("event", e);
    msg.add("boardState", GSON.toJsonTree(c.board));
    send(c, msg);
    return captured;
  }

  /**
   * A player who wants to make a move first takes every piece that lies across a border where it belongs: back on
   * the square it counts on, or off the board when it counts on none.
   */
  void tidy(Client c) {
    if (!free) {
      return;
    }
    for (final PlacementBoard.PlacedPiece unclear : room.getPlacements().unclearPieces()) {
      if (!c.enabled || !c.active) {
        return;
      }
      if (unclear.square() == Square.NONE) {
        release(c, unclear.id(), unclear.piece().name(), -600, unclear.y(), false);
      } else {
        final String square = unclear.square().getName();
        release(c, unclear.id(), unclear.piece().name(), centreX(square), centreY(square), false);
      }
    }
    // A piece that was knocked off the board is put back on its square from the side.
    for (final PlacementBoard.KnockedOff off : room.getPlacements().knockedOff()) {
      if (!c.enabled || !c.active) {
        return;
      }
      final String square = off.square().getName();
      release(c, nextId(c), off.piece().name(), centreX(square), centreY(square), true);
    }
    // A piece that is over a line is placed inside its square: with J'adoube, so that it is not touched.
    for (final PlacementBoard.PlacedPiece over : room.getPlacements().piecesOverTheLine()) {
      if (!c.enabled || !c.active || session().getState() != GameState.IN_PROGRESS) {
        return;
      }
      if (!session().isJadoubeArmed()) {
        send(c, "jadoube");
      }
      if (session().isJadoubeArmed()) {
        final String square = over.square().getName();
        release(c, over.id(), over.piece().name(), centreX(square), centreY(square), false);
      }
    }
  }

  /** Lets go of a piece of the board anywhere: this is what free placement adds to the game. */
  void wildRelease(Client c) {
    if (c.placements.isEmpty()) {
      return;
    }
    final Placed held = pick(c.placements);
    final String square = pick(List.of("a1", "h8", "d4", "e5", "a5", "h4", "e1", "d8", "c3", "f6", "b7", "g2"));
    int x;
    int y;
    switch (rnd.nextInt(8)) {
      case 0 -> { // shifted where it lies
        x = held.x() + rnd.nextInt(241) - 120;
        y = held.y() + rnd.nextInt(241) - 120;
      }
      case 1 -> { // clearly on a square
        x = spot(centreX(square));
        y = spot(centreY(square));
      }
      case 2 -> { // across the border to the next file
        x = centreX(square) + UNIT / 2 + rnd.nextInt(401) - 200;
        y = centreY(square) + rnd.nextInt(501) - 250;
      }
      case 3 -> { // across the border to the next rank
        x = centreX(square) + rnd.nextInt(501) - 250;
        y = centreY(square) + UNIT / 2 + rnd.nextInt(401) - 200;
      }
      case 4 -> { // in a corner of four squares
        x = centreX(square) + UNIT / 2 + rnd.nextInt(301) - 150;
        y = centreY(square) + UNIT / 2 + rnd.nextInt(301) - 150;
      }
      case 5 -> { // on the rim, half on the border of the board
        x = rnd.nextBoolean() ? rnd.nextInt(226) : BOARD - 1 - rnd.nextInt(226);
        y = rnd.nextInt(BOARD);
      }
      case 6 -> { // off the board
        x = rnd.nextBoolean() ? -1 - rnd.nextInt(700) : BOARD + rnd.nextInt(700);
        y = rnd.nextInt(BOARD);
      }
      default -> { // anywhere
        x = rnd.nextInt(BOARD + 600) - 300;
        y = rnd.nextInt(BOARD + 600) - 300;
      }
    }
    final String captured = release(c, held.id(), held.piece(), x, y, false);
    if (PlacementMeasure.measure(x, y, c.radius).kind() == PlacementMeasure.Kind.OFF_BOARD) {
      sideArea.add(held.piece());
    } else if (captured != null) {
      sideArea.add(captured);
    }
  }

  /** What only a game with free placement has: releases anywhere, pieces from the side set down anywhere, J'adoube. */
  void wildStep() {
    final Client m = mover();
    final Client o = other();
    if (session().isMoveMade() && rnd.nextInt(3) == 0) {
      adjustAfterTheMove();
      return;
    }
    final int r = rnd.nextInt(20);
    if (r < 9) {
      if (m.enabled) {
        wildRelease(m);
      }
    } else if (r < 11) {
      if (m.enabled) {
        final String piece = (rnd.nextBoolean() ? "WHITE" : "BLACK") + "_" + pick(List.of("QUEEN", "ROOK", "KNIGHT"));
        release(m, nextId(m), piece, rnd.nextInt(BOARD), rnd.nextInt(BOARD), true);
      }
    } else if (r < 14) {
      send(m, "jadoube");
    } else if (r < 15) {
      send(o, "jadoube");
    } else if (r < 18) {
      send(m, "jadoube");
      if (m.enabled) {
        wildRelease(m);
      }
    } else if (m.enabled) {
      lateJadoube();
    }
  }

  /**
   * A piece is taken in hand and J'adoube is said only then: too late. The piece is handled as in every game -
   * nothing is armed, and the release is no adjustment that could be undone.
   */
  void lateJadoube() {
    final var s = session();
    final Client m = mover();
    if (m.placements.isEmpty() || s.isJadoubeArmed() || s.getClock().getRunningFor() != s.getHavingMove()) {
      return;
    }
    final Placed held = pick(m.placements);
    final JsonObject e = new JsonObject();
    e.addProperty("eventType", "DRAG_START");
    e.addProperty("id", held.id());
    e.addProperty("piece", held.piece());
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", "boardEvent");
    msg.add("event", e);
    send(m, msg);
    send(m, "jadoube");
    if (s.getState() != GameState.IN_PROGRESS) {
      return;
    }
    if (s.isJadoubeArmed()) {
      fail("JADOUBE_SAID_WITH_A_PIECE_IN_THE_HAND_IS_ARMED");
      return;
    }
    final long undone = m.adjustmentsUndone;
    final int[] to = { spot(centreX("e4")), spot(centreY("e4")) };
    final String captured = release(m, held.id(), held.piece(), to[0], to[1], false);
    if (captured != null) {
      sideArea.add(captured);
    }
    if (m.adjustmentsUndone != undone) {
      fail("PIECE_PICKED_UP_BEFORE_JADOUBE_WAS_TREATED_AS_ADJUSTED");
    } else {
      lateJadoubes++;
    }
  }

  /**
   * The move is made and only the clock press is left: a piece shifted on its square without J'adoube is called at
   * once, and after the call the clock press is accepted - the move stands.
   */
  void adjustAfterTheMove() {
    final var s = session();
    final Client m = mover();
    // The clock runs, or it stands still after a press without a move: the board is used in that pause as well.
    final boolean usable = s.getClock().getRunningFor() == s.getHavingMove() || s.isPressWithoutMovePause();
    if (!m.enabled || !usable || room.getPlacements().hasUnclearPiece()
        || s.isJadoubeArmed() || m.placements.isEmpty()) {
      return;
    }
    // The board still shows a move: the one that was made, or another one, which is then a released-piece ruling.
    boolean showsAMove = false;
    for (final LegalMove move : s.getBoard().getLegalMoves()) {
      showsAMove |= s.getPositionBeforeTurn().afterMove(move.moveSpecification(), s.getHavingMove())
          .equals(room.getPlacements().countedPosition());
    }
    if (!showsAMove) {
      return;
    }
    final Placed held = pick(m.placements);
    if (room.getPlacements().isExcused(held.id())) {
      return; // the arbiter asked for this piece to be corrected: handling it is not ruled on
    }
    final String square = PlacementMeasure.measure(held.x(), held.y(), m.radius).square().getName();
    final int x = spot(centreX(square));
    final int y = spot(centreY(square));
    final int before = ply();
    final long calls = placementCalls;
    final int rulings = m.otherRulings;
    log.add("--- the move is made; a piece is handled on " + square + " without J'adoube ---");
    release(m, held.id(), held.piece(), x, y, false);
    if (s.getState() != GameState.IN_PROGRESS) {
      return; // the last step of a ladder
    }
    if (placementCalls == calls) {
      fail("PIECE_HANDLED_AFTER_THE_MOVE_WITHOUT_JADOUBE_AND_NO_CALL");
      return;
    }
    if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
      return;
    }
    final long callsBeforeThePress = placementCalls;
    sendWithBoard(mover(), "clockPress");
    if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
      adjustmentsCalled++;
    } else if (placementCalls != callsBeforeThePress) {
      // A piece is over a line, or one was knocked off and is not back: the arbiter's last gate before the turn
      // passes. The move stands; it is taken once the pieces are in order.
      adjustmentsCalled++;
    } else if (mover().otherRulings == rulings) {
      // Otherwise the position was changed after the move was made, before the shift: the released-piece rule.
      fail("THE_MOVE_WAS_MADE_BUT_THE_CLOCK_PRESS_AFTER_THE_CALL_IS_REJECTED");
    }
  }

  /**
   * A legal move at the untouched start of a turn whose piece is let go across a border of its target square: the
   * clock press is called, the call names the target square, and placed there the move is accepted.
   */
  void sloppyMove() {
    final var s = session();
    final Client m = mover();
    if (s.getClock().getRunningFor() != s.getHavingMove() || !m.enabled || s.getMustExecuteMove() != null
        || room.getPlacements().hasUnclearPiece()) {
      return;
    }
    final List<LegalMove> moves = s.getBoard().getLegalMoves();
    if (moves.isEmpty()) {
      return;
    }
    final LegalMove move = pick(moves);
    // The piece that is moved first: for castling the king, for a promotion the pawn.
    final String from = move.moveSpecification().isCastling() ? "e" + (s.getHavingMove() == Side.WHITE ? "1" : "8")
        : move.moveSpecification().fromSquare().getName();
    final String to = landingSquare(move, s.getHavingMove());
    final Placed held = m.clearOn(from);
    // Across the border to a neighbouring file or rank that is on the board and is not the square it came from.
    final List<int[]> spotsAcross = new ArrayList<>();
    for (final int[] d : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
      final int file = to.charAt(0) - 'a' + d[0];
      final int rank = to.charAt(1) - '1' + d[1];
      if (file < 0 || file > 7 || rank < 0 || rank > 7
          || from.equals("" + (char) ('a' + file) + (char) ('1' + rank))) {
        continue;
      }
      spotsAcross.add(new int[] { centreX(to) + d[0] * UNIT / 2, centreY(to) + d[1] * UNIT / 2 });
    }
    if (held == null || spotsAcross.isEmpty()) {
      return;
    }
    final int[] across = pick(spotsAcross);
    final int before = ply();
    log.add("--- sloppy move " + move.moveSpecification() + " ---");
    final long callsBefore = placementCalls;
    release(m, held.id(), held.piece(), across[0], across[1], false);
    if (placementCalls != callsBefore) {
      return; // let go over the foot of another piece: that piece is knocked off and the arbiter calls it at once
    }
    if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
      fail("UNCLEAR_RELEASE_MADE_A_MOVE_OR_ENDED_THE_GAME");
      return;
    }
    sendWithBoard(m, "clockPress");
    if (s.getState() != GameState.IN_PROGRESS) {
      return; // the last step of the ladder
    }
    if (ply() != before) {
      fail("MOVE_ACCEPTED_WITH_A_PIECE_ACROSS_A_BORDER");
      return;
    }
    // A pawn set on the last rank commits to nothing in any game, so let go across a border there it is bound to
    // nothing and no square is named; the promotion must still be accepted once it is finished.
    if (!move.isPromotion() && (m.toldPlaceSquares == null || !m.toldPlaceSquares.contains(to))) {
      fail("CALL_DOES_NOT_NAME_THE_LEGAL_TARGET_SQUARE named=" + m.toldPlaceSquares + " castling=" + move.isCastling()
          + " promotion=" + move.isPromotion() + " ep=" + move.isEnPassant() + " capture=" + move.isCapture());
      return;
    }
    if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
      return;
    }
    release(mover(), held.id(), held.piece(), spot(centreX(to)), spot(centreY(to)), false);
    // What else the move needs: the pawn captured en passant is taken off.
    play(mover(), plan(mover(), move, 0), 99);
    if (s.getState() == GameState.IN_PROGRESS && ply() == before) {
      pressThroughTheGate();
    }
    if (s.getState() == GameState.IN_PROGRESS && ply() == before) {
      fail("PLACED_ON_THE_NAMED_SQUARE_BUT_THE_MOVE_IS_REJECTED castling=" + move.isCastling() + " promotion="
          + move.isPromotion() + " ep=" + move.isEnPassant() + " capture=" + move.isCapture());
    } else {
      sloppyMovesAccepted++;
    }
  }

  /** The piece the arbiter speaks of: the one that stands on the square after the move. */
  static String pieceOf(LegalMove move) {
    return (move.isPromotion() ? move.moveSpecification().promotionPieceType().name()
        : move.movingPiece().getPieceType().name()).toLowerCase();
  }

  /** The square the moving piece stands on after the move; for castling the king's. */
  static String landingSquare(LegalMove move, Side side) {
    final var spec = move.moveSpecification();
    if (!spec.isCastling()) {
      return spec.toSquare().getName();
    }
    return (spec.castlingMove().name().equals("KING_SIDE") ? "g" : "c") + (side == Side.WHITE ? "1" : "8");
  }

  /**
   * What a call about a placement told the player must then be accepted: a named square gives a move of that piece
   * that is accepted; with no square named, some move of that piece is - unless a touch of another piece comes
   * first.
   */
  void obeyPlacementCall() {
    final var s = session();
    final String piece = mover().toldPlacePiece;
    final List<String> named = mover().toldPlaceSquares;
    final int before = ply();
    // The arbiter names every free square the piece lies on and says nothing about legality (E-005, the change
    // of 2026-12-21): only the named squares that give a legal move are followed here, and at least one must.
    // The moves the player is bound to, as the server holds them: pieces of a kind cannot be told apart by the
    // text of the call.
    final List<LegalMove> bound = new ArrayList<>();
    for (final LegalMove move : s.getUnclearBinding().map(binding -> binding.moves()).orElse(java.util.Set.of())) {
      if (pieceOf(move).equals(piece)) {
        bound.add(move);
      }
    }
    final List<String> squares = new ArrayList<>();
    for (final String candidate : named) {
      for (final LegalMove move : bound.isEmpty() ? s.getBoard().getLegalMoves() : bound) {
        if (pieceOf(move).equals(piece) && landingSquare(move, s.getHavingMove()).equals(candidate)) {
          squares.add(candidate);
          break;
        }
      }
    }
    if (!named.isEmpty() && squares.isEmpty()) {
      if (s.getMustExecuteMove() == null && !s.isMoveMade()) {
        fail("PLACEMENT_CALL_NAMES_SQUARES_BUT_NONE_GIVES_A_LEGAL_MOVE named=" + named);
      }
      return;
    }
    final String square = squares.isEmpty() ? null : pick(squares);
    log.add("--- obey: placement call, " + piece + (square == null ? " with no square named" : " to " + square)
        + " (named " + named + ", legal " + squares + ") ---");
    if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
      return;
    }
    final int rulings = mover().otherRulings;
    if (square == null && s.getMustExecuteMove() != null) {
      return; // the move owed after a rejected claim comes first
    }
    if (square == null && s.isMoveMade()) {
      // The move is made already; the piece only lies badly. Put back, the clock press is accepted.
      tidy(mover());
      if (s.getState() == GameState.IN_PROGRESS && ply() == before && !s.isWaitingForRestoration()) {
        pressThroughTheGate();
      }
      if (s.getState() == GameState.IN_PROGRESS && ply() == before && mover().otherRulings == rulings) {
        fail("MOVE_IS_MADE_AND_THE_PIECE_PUT_BACK_BUT_THE_CLOCK_PRESS_IS_REJECTED");
      }
      return;
    }
    final long callsAtTheStart = placementCalls;
    final List<LegalMove> candidates = new ArrayList<>();
    for (final LegalMove move : square == null || bound.isEmpty() ? s.getBoard().getLegalMoves() : bound) {
      if (pieceOf(move).equals(piece)
          && (square == null || landingSquare(move, s.getHavingMove()).equals(square))) {
        candidates.add(move);
      }
    }
    if (square != null) {
      // First to the letter: the one piece of that kind that lies across a border is set on the named square.
      // (The move this makes need not be a move of that piece to that square: set on a piece of its own colour it
      // takes its place, and the board can show another legal move.)
      PlacementBoard.PlacedPiece lying = null;
      int ofThatKind = 0;
      for (final PlacementBoard.PlacedPiece unclear : room.getPlacements().unclearPieces()) {
        if (unclear.piece().getSide() == s.getHavingMove()
            && unclear.piece().getPieceType().name().toLowerCase().equals(piece)) {
          lying = unclear;
          ofThatKind++;
        }
      }
      if (ofThatKind == 1 && mover().enabled) {
        release(mover(), lying.id(), lying.piece().name(), centreX(square), centreY(square), false);
        if (s.getState() == GameState.IN_PROGRESS && ply() == before && !s.isWaitingForRestoration()) {
          pressThroughTheGate();
        }
        if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
          namedSquaresFollowed++;
          return;
        }
      }
    }
    if (candidates.isEmpty()) {
      if (square != null) {
        fail("PLACEMENT_CALL_NAMES_A_SQUARE_THAT_GIVES_NO_LEGAL_MOVE");
      }
      return;
    }
    for (final LegalMove move : candidates) {
      if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
        return;
      }
      tidy(mover());
      play(mover(), plan(mover(), move, 0), 99);
      if (s.getState() == GameState.IN_PROGRESS && ply() == before && !s.isWaitingForRestoration()) {
        pressThroughTheGate();
      }
      if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
        if (square == null) {
          callsWithoutSquareFollowed++;
        } else {
          namedSquaresFollowed++;
        }
        return;
      }
      if (square == null && (mover().otherRulings != rulings || placementCalls != callsAtTheStart)) {
        // A piece touched or released earlier comes first, or the arbiter has a call about another piece - one
        // bound by an earlier release that stands elsewhere: the call left the move of this one open, no more.
        return;
      }
    }
    fail(square == null ? "CALL_NAMED_NO_SQUARE_BUT_NO_MOVE_OF_THE_PIECE_IS_ACCEPTED"
        : "TOLD_WHERE_TO_PLACE_THE_PIECE_BUT_NO_SUCH_MOVE_IS_ACCEPTED");
  }

  List<String> squares(Client c, boolean occupied) {
    final List<String> result = new ArrayList<>();
    for (final var e : new TreeMap<>(c.board).entrySet()) {
      if (e.getValue().equals("NONE") != occupied) {
        result.add(e.getKey());
      }
    }
    return result;
  }

  <T> T pick(List<T> list) {
    return list.get(rnd.nextInt(list.size()));
  }

  void garbage(Client c) {
    final List<String> occ = squares(c, true);
    final List<String> empty = squares(c, false);
    if (occ.isEmpty()) {
      return;
    }
    final String from = pick(occ);
    final String piece = c.board.get(from);
    switch (rnd.nextInt(10)) {
      case 0, 1, 2, 3 -> event(c, "CLICK", from, "NONE", piece, "NONE");
      case 4, 5 -> event(c, "DRAG_MOVE", from, pick(empty), piece, "NONE");
      case 6 -> {
        final String to = pick(occ);
        if (!to.equals(from)) {
          event(c, "DRAG_CAPTURE", from, to, piece, c.board.get(to));
        }
      }
      case 7 -> event(c, "REMOVE", from, "NONE", piece, "NONE");
      default -> {
        final String color = rnd.nextBoolean() ? "WHITE" : "BLACK";
        final String p = !sideArea.isEmpty() && rnd.nextBoolean() ? sideArea.remove(rnd.nextInt(sideArea.size()))
            : color + "_" + pick(List.of("QUEEN", "ROOK", "BISHOP", "KNIGHT"));
        final String to = rnd.nextInt(3) == 0 ? pick(occ) : pick(empty);
        if (c.board.get(to).equals("NONE")) {
          event(c, "RESTORE_TO_EMPTY", "NONE", to, p, "NONE");
        } else {
          event(c, "RESTORE_TO_OCCUPIED", "NONE", to, p, c.board.get(to));
        }
      }
    }
  }

  /** Events that turn the client's board into the position after {@code move}; king first. */
  List<String[]> plan(Client c, LegalMove move, boolean promotionByDrag) {
    return plan(c, move, promotionByDrag ? 1 : 0);
  }

  /** mode 0 natural, 1 promotion by dragging the pawn first, 2 captured piece removed first, 3 promoted piece placed first. */
  List<String[]> plan(Client c, LegalMove move, int mode) {
    final boolean promotionByDrag = mode == 1;
    final Map<String, String> target = MessageConverter.fromStaticPosition(
        session().getPositionBeforeTurn().afterMove(move.moveSpecification(), session().getHavingMove()));
    final Map<String, String> cur = new LinkedHashMap<>(c.board);
    final List<String[]> events = new ArrayList<>();
    if (promotionByDrag && move.isPromotion() && !move.moveSpecification().isCastling()) {
      final String from = move.moveSpecification().fromSquare().getName();
      final String to = move.moveSpecification().toSquare().getName();
      final String pawn = cur.get(from);
      if (!pawn.equals("NONE") && pawn.endsWith("PAWN")) {
        final String there = cur.get(to);
        events.add(new String[] { there.equals("NONE") ? "DRAG_MOVE" : "DRAG_CAPTURE", from, to, pawn, there });
        cur.put(from, "NONE");
        cur.put(to, pawn);
      }
    }
    if (mode == 2 && move.isCapture() && !move.moveSpecification().isCastling()) {
      final String sq = move.isEnPassant() ? move.enPassantCapturedPawnSquare().getName()
          : move.moveSpecification().toSquare().getName();
      if (!cur.get(sq).equals("NONE")) {
        events.add(new String[] { "REMOVE", sq, "NONE", cur.get(sq), "NONE" });
        cur.put(sq, "NONE");
      }
    }
    if (mode == 3 && move.isPromotion()) {
      final String to = move.moveSpecification().toSquare().getName();
      final String there = cur.get(to);
      events.add(new String[] { there.equals("NONE") ? "RESTORE_TO_EMPTY" : "RESTORE_TO_OCCUPIED", "NONE", to,
          target.get(to), there });
      cur.put(to, target.get(to));
    }
    final List<String> sources = new ArrayList<>();
    final List<String> sinks = new ArrayList<>();
    for (final String sq : new TreeMap<>(target).keySet()) {
      if (!cur.get(sq).equals(target.get(sq))) {
        if (!cur.get(sq).equals("NONE")) {
          sources.add(sq);
        }
        if (!target.get(sq).equals("NONE")) {
          sinks.add(sq);
        }
      }
    }
    sinks.sort((x, y) -> Boolean.compare(!target.get(x).endsWith("KING"), !target.get(y).endsWith("KING")));
    final List<String> restores = new ArrayList<>();
    for (final String sink : sinks) {
      final String need = target.get(sink);
      String from = null;
      for (final String s : sources) {
        if (cur.get(s).equals(need) && !s.equals(sink)) {
          from = s;
          break;
        }
      }
      if (from == null) {
        restores.add(sink);
        continue;
      }
      sources.remove(from);
      // The square is right from now on: the piece just set there must not be taken for another square later
      // (seed 26325 of the free mode: a pawn was put on d4 and carried on while another square was repaired).
      sources.remove(sink);
      final String there = cur.get(sink);
      events.add(new String[] { there.equals("NONE") ? "DRAG_MOVE" : "DRAG_CAPTURE", from, sink, need, there });
      cur.put(from, "NONE");
      cur.put(sink, need);
    }
    for (final String s : sources) {
      if (!cur.get(s).equals(target.get(s)) && !cur.get(s).equals("NONE") && !restores.contains(s)) {
        events.add(new String[] { "REMOVE", s, "NONE", cur.get(s), "NONE" });
        cur.put(s, "NONE");
      }
    }
    for (final String sink : restores) {
      final String there = cur.get(sink);
      events.add(new String[] { there.equals("NONE") ? "RESTORE_TO_EMPTY" : "RESTORE_TO_OCCUPIED", "NONE", sink,
          target.get(sink), there });
      cur.put(sink, target.get(sink));
    }
    return events;
  }

  void play(Client c, List<String[]> events, int limit) {
    for (int i = 0; i < events.size() && i < limit; i++) {
      if (!c.enabled || !c.active) {
        return;
      }
      final String[] e = events.get(i);
      event(c, e[0], e[1], e[2], e[3], e[4]);
    }
  }

  void runTask(Tasks tasks) {
    if (!tasks.pending.isEmpty()) {
      log.add("timer fires (" + (tasks == resumeTasks ? "restoration resume" : "wrong-clock resume") + ")");
      tasks.pending.remove(0).run();
    }
  }

  static boolean skip(String key) {
    return System.getProperty("fuzz.skip", "").contains(key);
  }

  void reconnect(boolean first) {
    final Client old = first ? a : b;
    final Client fresh = new Client(old.name);
    fresh.side = old.side;
    fresh.token = old.token;
    fresh.gameId = old.gameId;
    // Half the time only the connection was lost and the page stayed open: what it showed, it still shows, until
    // the server says otherwise. (In the game with centred pieces a resync says everything.)
    if (wild && rnd.nextBoolean()) {
      fresh.jadoubeSaid = old.jadoubeSaid;
    }
    if (first) {
      a = fresh;
    } else {
      b = fresh;
    }
    log.add(old.name + " refreshes the page");
    final JsonObject msg = new JsonObject();
    msg.addProperty("type", "resume");
    msg.addProperty("gameId", fresh.gameId);
    msg.addProperty("token", fresh.token);
    send(fresh, msg);
  }

  boolean fail(String what) {
    if (finding == null) {
      finding = what;
    }
    return false;
  }

  boolean check() {
    for (final Client c : new Client[] { a, b }) {
      if (!c.internalErrors.isEmpty()) {
        return fail("INTERNAL_ERROR " + c.internalErrors.get(0));
      }
    }
    final var s = session();
    if (s.getState() != GameState.IN_PROGRESS) {
      return true;
    }
    final boolean paused = s.isWaitingForRestoration() || s.isWaitingForReady() || s.isRestorationResumePending();
    final Side running = s.getClock().getRunningFor();
    if (paused && running != Side.NONE) {
      return fail("CLOCK_RUNS_WHILE_PAUSED running=" + running + " restoring=" + s.isWaitingForRestoration()
          + " ready=" + s.isWaitingForReady() + " pending=" + s.isRestorationResumePending());
    }
    if (!paused && running == Side.NONE && wrongClockTasks.pending.isEmpty()) {
      return fail("CLOCK_STOPPED_FOREVER (no pause flag, no timer pending)");
    }
    if (!paused && running != Side.NONE && running != s.getHavingMove()) {
      return fail("CLOCK_RUNS_FOR_WRONG_SIDE running=" + running + " havingMove=" + s.getHavingMove());
    }
    if (s.isRestorationResumePending() && resumeTasks.pending.isEmpty()) {
      return fail("RESUME_PENDING_WITHOUT_TIMER");
    }
    final Client m = mover();
    final Client o = other();
    if (!paused && running != Side.NONE) {
      if (!m.enabled || !m.myTurn) {
        return fail("MOVER_BOARD_LOCKED while the mover's clock runs (enabled=" + m.enabled + " myTurn=" + m.myTurn + ")");
      }
      if (o.enabled || o.myTurn) {
        return fail("OPPONENT_BOARD_ENABLED while the mover's clock runs");
      }
    }
    if (s.isWaitingForRestoration() && !m.revert && !m.enabled) {
      return fail("RESTORATION_WITHOUT_REVERT_BUTTON_OR_BOARD");
    }
    if (s.isWaitingForRestoration() && !m.revert) {
      return fail("RESTORATION_WITHOUT_REVERT_BUTTON (board enabled=" + m.enabled + ")");
    }
    if (s.isWaitingForReady()) {
      for (final Client c : new Client[] { a, b }) {
        final Side cs = c.side.equals("white") ? Side.WHITE : Side.BLACK;
        if (!s.isReady(cs) && !c.ready) {
          return fail("READY_WAIT_WITHOUT_READY_BUTTON for " + c.side);
        }
      }
    }
    final var offers = s.getDrawOfferManager();
    for (final Client c : new Client[] { a, b }) {
      final Side cs = c.side.equals("white") ? Side.WHITE : Side.BLACK;
      final boolean pendingForMe = offers.isDrawOffered() && offers.getOfferingSide() == cs.getOppositeSide();
      if (pendingForMe && !offers.hasOpponentTouchedPiece() && !c.offerPanel) {
        return fail("DRAW_OFFER_PENDING_BUT_NOT_SHOWN to " + c.side);
      }
      if (!pendingForMe && c.offerPanel && !skip("STALE")) {
        return fail("STALE_DRAW_OFFER_PANEL on " + c.side);
      }
    }
    if (free) {
      // Every piece lies on the same spot for both players and for the server, the one on top last.
      final List<Placed> lies = new ArrayList<>();
      for (final PlacementBoard.PlacedPiece placed : room.getPlacements().pieces()) {
        lies.add(new Placed(placed.id(), placed.piece().name(), placed.x(), placed.y()));
      }
      if (!m.placements.equals(lies)) {
        return fail("MOVER_SEES_PIECES_ELSEWHERE_THAN_THE_SERVER paused=" + paused);
      }
      if (!o.placements.equals(lies)) {
        return fail("OPPONENT_SEES_PIECES_ELSEWHERE_THAN_THE_SERVER paused=" + paused);
      }
      if (!room.getPhysicalPosition().equals(room.getPlacements().countedPosition())) {
        return fail("PHYSICAL_POSITION_DRIFT (free placement) paused=" + paused);
      }
      final boolean armed = s.isJadoubeArmed();
      if (m.jadoubeSaid != armed || o.jadoubeSaid != armed) {
        return fail("JADOUBE_BUTTON_OUT_OF_STEP armed=" + armed + " mover=" + m.jadoubeSaid + " opponent="
            + o.jadoubeSaid);
      }
      return true;
    }
    if (!o.board.equals(m.board)) {
      return fail("OPPONENT_SEES_A_DIFFERENT_BOARD paused=" + paused);
    }
    if (!m.board.equals(MessageConverter.fromStaticPosition(room.getPhysicalPosition()))) {
      // The server's notion of the physical board must follow the mover's board.
      return fail("PHYSICAL_POSITION_DRIFT paused=" + paused);
    }
    return true;
  }

  /** Honest recovery: restore, get ready, then some legal move must be accepted. */
  boolean rescue() {
    log.add("--- rescue ---");
    final var s = session();
    final List<LegalMove> moves = new ArrayList<>(s.getBoard().getLegalMoves());
    final int plyBefore = s.getBoard().getPerformedMovesAsSan().size();
    final int perPass = moves.size() * 4;
    for (int round = -1; round < perPass * 3; round++) {
      // Every second round only presses the clock: after a restoration the move may already be final.
      // Three passes over the moves: a rejected attempt can lift a lock that blocked earlier candidates.
      final int attempt = round < 0 || round % 2 == 1 ? -1 : (round % perPass) / 2;
      for (int guard = 0; guard < 20; guard++) {
        if (s.getState() != GameState.IN_PROGRESS) {
          return true;
        }
        if (s.isWaitingForRestoration()) {
          if (!mover().revert) {
            return fail("RESCUE: restoration without Revert button");
          }
          send(mover(), "restorePosition");
        } else if (s.isWaitingForReady()) {
          send(a, "readyToContinue");
          send(b, "readyToContinue");
        } else if (s.isRestorationResumePending()) {
          if (resumeTasks.pending.isEmpty()) {
            return fail("RESCUE: resume pending without timer");
          }
          while (!resumeTasks.pending.isEmpty()) {
            runTask(resumeTasks);
          }
        } else if (s.getClock().getRunningFor() == Side.NONE) {
          if (wrongClockTasks.pending.isEmpty()) {
            return fail("RESCUE: clock stopped, nothing pending");
          }
          while (!wrongClockTasks.pending.isEmpty()) {
            runTask(wrongClockTasks);
          }
        } else {
          break;
        }
        if (!check()) {
          return false;
        }
      }
      if (s.getState() != GameState.IN_PROGRESS || s.getBoard().getPerformedMovesAsSan().size() != plyBefore) {
        return true;
      }
      final Client m = mover();
      if (attempt >= 0) {
        final LegalMove move = moves.get(attempt / 2);
        final boolean byDrag = attempt % 2 == 1;
        if (byDrag && !move.isPromotion()) {
          continue;
        }
        log.add("rescue tries " + move.moveSpecification() + (byDrag ? " (promotion by drag)" : ""));
        tidy(m);
        play(m, plan(m, move, byDrag), 99);
        if (!check()) {
          return false;
        }
      } else {
        log.add("rescue presses the clock as is");
        tidy(m);
      }
      if (s.getState() == GameState.IN_PROGRESS && s.getBoard().getPerformedMovesAsSan().size() == plyBefore
          && !s.isWaitingForRestoration()) {
        sendWithBoard(m, "clockPress");
      }
      if (!check()) {
        return false;
      }
      if (s.getState() != GameState.IN_PROGRESS || s.getBoard().getPerformedMovesAsSan().size() != plyBefore) {
        return true;
      }
    }
    return fail("DEADLOCK: no legal move is accepted after honest recovery");
  }

  int ply() {
    return session().getBoard().getPerformedMovesAsSan().size();
  }

  boolean settle() {
    final var s = session();
    for (int guard = 0; guard < 20; guard++) {
      if (s.getState() != GameState.IN_PROGRESS) {
        return true;
      }
      if (s.isWaitingForRestoration()) {
        if (!mover().revert) {
          return fail("SETTLE: restoration without Revert button");
        }
        send(mover(), "restorePosition");
      } else if (s.isWaitingForReady()) {
        send(a, "readyToContinue");
        send(b, "readyToContinue");
      } else if (s.isRestorationResumePending()) {
        while (!resumeTasks.pending.isEmpty()) {
          runTask(resumeTasks);
        }
      } else if (s.getClock().getRunningFor() == Side.NONE) {
        while (!wrongClockTasks.pending.isEmpty()) {
          runTask(wrongClockTasks);
        }
      } else {
        return check();
      }
      if (!check()) {
        return false;
      }
    }
    return fail("SETTLE: the game does not come back to play");
  }

  /**
   * Presses the clock for a move that has to be accepted. The arbiter's last gate may hold it up (E-005, the change
   * of 2026-12-21): a piece that is on its square but over a line, or a piece that was knocked off and is not back.
   * The move stands; the pieces are put in order and the clock is pressed again.
   */
  void pressThroughTheGate() {
    final var s = session();
    final int before = ply();
    for (int tries = 0; tries < 3; tries++) {
      final long calls = placementCalls;
      sendWithBoard(mover(), "clockPress");
      if (!free || placementCalls == calls || s.getState() != GameState.IN_PROGRESS || ply() != before
          || room.getPlacements().hasUnclearPiece()) {
        return;
      }
      if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
        return;
      }
      tidy(mover());
    }
  }

  /** What the arbiter told the player to do must then be accepted. */
  void obey() {
    final var s = session();
    final Client m = mover();
    final int before = ply();
    if (free && s.isJadoubeArmed()) {
      return; // the next piece picked up would be adjusted, not moved
    }
    if (m.toldFinal && !skip("FINAL")) {
      log.add("--- obey: the arbiter said the move is final, press the clock ---");
      if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before || !m.toldFinal) {
        return;
      }
      pressThroughTheGate();
      if (s.getState() == GameState.IN_PROGRESS && ply() == before) {
        fail("TOLD_MOVE_IS_FINAL_BUT_CLOCK_PRESS_REJECTED");
      }
    } else if (m.toldCastle != null && !skip("COMPLETE")) {
      final String side = m.toldCastle;
      log.add("--- obey: the arbiter said castling must be completed (" + side + ") ---");
      if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before || !side.equals(m.toldCastle)) {
        return;
      }
      for (final LegalMove move : s.getBoard().getLegalMoves()) {
        if (move.moveSpecification().isCastling() && move.moveSpecification().castlingMove().name().equals(side)) {
          tidy(m);
          play(m, plan(m, move, 0), 99);
          if (s.getState() == GameState.IN_PROGRESS && ply() == before && !s.isWaitingForRestoration()) {
            pressThroughTheGate();
          }
          if (s.getState() == GameState.IN_PROGRESS && ply() == before) {
            fail("TOLD_TO_COMPLETE_CASTLING_BUT_COMPLETION_REJECTED");
          }
          return;
        }
      }
      fail("TOLD_TO_COMPLETE_CASTLING_BUT_CASTLING_IS_NOT_LEGAL");
    } else if (m.toldTouched != null || m.toldCastleAny) {
      final String from = m.toldTouched;
      final boolean castle = m.toldCastleAny;
      final String castleSide = m.toldCastleTouchSide;
      log.add("--- obey: touch-move ruling, " + (castle ? "castle" : "move the piece on " + from) + " ---");
      if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
        return;
      }
      final List<LegalMove> candidates = new ArrayList<>();
      for (final LegalMove move : s.getBoard().getLegalMoves()) {
        final var spec = move.moveSpecification();
        if (castle ? spec.isCastling() && spec.castlingMove().name().equals(castleSide)
            : !spec.isCastling() && spec.fromSquare().getName().equals(from)) {
          candidates.add(move);
        }
      }
      if (candidates.isEmpty()) {
        fail("TOUCH_MOVE_RULING_NAMES_A_PIECE_WITHOUT_LEGAL_MOVES castle=" + castle);
        return;
      }
      // The castling ruling names its side, so exactly that castling is tried. A named piece is tried with one
      // random move.
      final List<LegalMove> tries = castle ? candidates : List.of(pick(candidates));
      for (final LegalMove move : tries) {
        if (!settle() || s.getState() != GameState.IN_PROGRESS || ply() != before) {
          return;
        }
        tidy(mover());
        play(mover(), plan(mover(), move, 0), 99);
        if (s.getState() == GameState.IN_PROGRESS && ply() == before && !s.isWaitingForRestoration()) {
          pressThroughTheGate();
        }
        if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
          return;
        }
      }
      fail(castle ? "TOLD_TO_CASTLE_BUT_CASTLING_REJECTED" : "TOLD_TO_MOVE_TOUCHED_PIECE_BUT_ITS_MOVE_REJECTED");
    } else if (m.toldPlacePiece != null && !skip("PLACE")) {
      obeyPlacementCall();
    }
  }

  /** At the untouched start of a turn any legal move, physically executed in any FIDE-conform order, is accepted. */
  void cleanMove() {
    final var s = session();
    final Client m = mover();
    if (s.getClock().getRunningFor() != s.getHavingMove() || !m.enabled || s.getMustExecuteMove() != null) {
      return;
    }
    final List<LegalMove> moves = s.getBoard().getLegalMoves();
    if (moves.isEmpty()) {
      return;
    }
    final LegalMove move = pick(moves);
    final int mode = rnd.nextInt(4);
    final int before = ply();
    log.add("--- clean move " + move.moveSpecification() + " mode " + mode + " ---");
    play(m, plan(m, move, mode), 99);
    if (s.getState() != GameState.IN_PROGRESS || ply() != before) {
      return;
    }
    sendWithBoard(m, "clockPress");
    if (s.getState() == GameState.IN_PROGRESS && ply() == before) {
      fail("CLEAN_LEGAL_MOVE_REJECTED mode=" + mode + " capture=" + move.isCapture() + " ep=" + move.isEnPassant()
          + " promotion=" + move.isPromotion() + " castling=" + move.isCastling());
    }
  }

  void step() {
    final var s = session();
    final Client m = mover();
    final Client o = other();
    if (wild && rnd.nextInt(3) == 0) {
      wildStep();
      return;
    }
    final int r = rnd.nextInt(100);
    if (r < 22) {
      if (m.enabled) {
        final List<LegalMove> moves = s.getBoard().getLegalMoves();
        if (!moves.isEmpty()) {
          play(m, plan(m, pick(moves), rnd.nextInt(4) == 0), rnd.nextInt(3) == 0 ? 1 : 99);
        }
      }
    } else if (r < 40) {
      if (m.enabled) {
        garbage(m);
      }
    } else if (r < 60) {
      if (m.myTurn) {
        sendWithBoard(m, "clockPress");
      }
    } else if (r < 70) {
      if (m.revert) {
        send(m, "restorePosition");
      }
    } else if (r < 78) {
      final Client c = rnd.nextBoolean() ? a : b;
      if (c.ready) {
        c.ready = false;
        send(c, "readyToContinue");
      }
    } else if (r < 83) {
      runTask(resumeTasks);
    } else if (r < 86) {
      runTask(wrongClockTasks);
    } else if (r < 89) {
      sendWithBoard(rnd.nextBoolean() ? a : b, "offerDraw");
    } else if (r < 91) {
      final Client c = rnd.nextBoolean() ? a : b;
      if (c.offerPanel) {
        send(c, rnd.nextInt(4) == 0 ? "acceptDraw" : "rejectDraw");
      }
    } else if (r < 94) {
      final Client c = rnd.nextBoolean() ? a : b;
      final JsonObject msg = new JsonObject();
      msg.addProperty("type", "claimDraw");
      final String claim = pick(List.of("THREEFOLD_ON_BOARD", "THREEFOLD_WITH_MOVE", "FIFTY_MOVE_ON_BOARD",
          "FIFTY_MOVE_WITH_MOVE"));
      msg.addProperty("claimType", claim);
      if (claim.endsWith("WITH_MOVE") && rnd.nextInt(3) != 0) {
        final List<String> sans = s.getBoard().getLegalMovesAsSan();
        msg.addProperty("san", sans.isEmpty() || rnd.nextInt(5) == 0 ? "Qh7" : pick(sans));
      }
      send(c, msg);
    } else if (r < 96) {
      send(o, "opponentClockPressed");
    } else if (r < 98) {
      if (!skip("RECONNECT")) {
        reconnect(rnd.nextBoolean());
      }
    } else {
      rescue();
    }
  }

  void runGame(long seed, int steps, boolean freePlacement, boolean playedWild) throws Exception {
    rnd = new Random(seed);
    spots = new Random(seed ^ 0x5EEDL);
    free = freePlacement;
    wild = playedWild;
    transcript = new ArrayList<>();
    log = new ArrayList<>();
    sideArea = new ArrayList<>();
    finding = null;
    server = new GameWebSocketServer("127.0.0.1", 0);
    resumeTasks = new Tasks();
    wrongClockTasks = new Tasks();
    for (final String[] f : new String[][] { { "clockExecutor", "r" }, { "maintenance", "w" } }) {
      final var field = GameWebSocketServer.class.getDeclaredField(f[0]);
      field.setAccessible(true);
      ((java.util.concurrent.ExecutorService) field.get(server)).shutdownNow();
      field.set(server, f[1].equals("r") ? resumeTasks.executor : wrongClockTasks.executor);
    }
    a = new Client("A");
    b = new Client("B");
    final JsonObject create = new JsonObject();
    create.addProperty("type", "createGame");
    create.addProperty("side", rnd.nextBoolean() ? "white" : "black");
    create.addProperty("initialTimeMs", 3_600_000);
    create.addProperty("incrementMs", 0);
    create.addProperty("maxIllegalMoves", -1);
    create.addProperty("autoResumeAfterRestore", rnd.nextBoolean());
    final String fen = FENS[rnd.nextInt(FENS.length)];
    if (!fen.isEmpty()) {
      create.addProperty("fen", fen);
    }
    if (free) {
      create.addProperty("freePlacement", true);
      // Mostly without a limit, so that a game is not over after three careless releases.
      create.addProperty("maxUnclearPlacements", wild && rnd.nextInt(6) == 0 ? 1 + rnd.nextInt(3) : -1);
    }
    send(a, create);
    final var roomsField = GameWebSocketServer.class.getDeclaredField("gameRooms");
    roomsField.setAccessible(true);
    @SuppressWarnings("unchecked") final Map<String, GameRoom> rooms = (Map<String, GameRoom>) roomsField.get(server);
    final String id = rooms.keySet().iterator().next();
    room = rooms.get(id);
    final JsonObject join = new JsonObject();
    join.addProperty("type", "joinGame");
    join.addProperty("gameId", id);
    send(b, join);
    int lastPly = -1;
    for (int i = 0; i < steps && finding == null; i++) {
      if (session().getState() != GameState.IN_PROGRESS) {
        for (final Client c : new Client[] { a, b }) {
          send(c, "requestPgn");
          if (c.active || c.enabled) {
            fail("CLIENT_STILL_ACTIVE_AFTER_GAME_END " + c.side);
          }
        }
        check();
        if (finding != null || rnd.nextBoolean()) {
          break;
        }
        send(a, "rematchOffer");
        send(b, "rematchOffer");
        if (session().getState() != GameState.IN_PROGRESS) {
          fail("REMATCH_DID_NOT_START");
          break;
        }
        sideArea.clear();
        lastPly = -1;
        check();
        continue;
      }
      try {
        final boolean fresh = ply() != lastPly;
        lastPly = ply();
        if (fresh && rnd.nextInt(3) == 0) {
          cleanMove();
        } else if (fresh && wild && rnd.nextInt(4) == 0) {
          sloppyMove();
        } else if (rnd.nextInt(12) == 0 && !skip("OBEY")) {
          obey();
        } else {
          step();
        }
      } catch (final RuntimeException e) {
        fail("HARNESS_OR_SERVER_EXCEPTION " + e);
      }
      if (finding == null) {
        check();
      }
    }
    if (finding == null && session().getState() == GameState.IN_PROGRESS) {
      rescue();
    }
  }

  /** The game with free placement in which every release is clear must have got the same messages. */
  void compare(List<String> centred, List<String> centredLog) {
    for (int i = 0; i < Math.max(centred.size(), transcript.size()); i++) {
      comparedMessages++;
      final String with = i < transcript.size() ? transcript.get(i) : "(nothing more)";
      final String without = i < centred.size() ? centred.get(i) : "(nothing more)";
      if (!with.equals(without)) {
        finding = "FREE_PLACEMENT_CHANGES_A_RULING centred: " + clip(without) + " | free: " + clip(with);
        final List<String> both = new ArrayList<>();
        both.add("=== the game with centred pieces ===");
        both.addAll(centredLog);
        both.add("=== the game with free placement ===");
        both.addAll(log);
        log = both;
        return;
      }
    }
  }

  @Test
  void fuzz() throws Exception {
    final long from = Long.getLong("fuzz.from", 1);
    final long count = Long.getLong("fuzz.count", 2000);
    final int steps = Integer.getInteger("fuzz.steps", 120);
    final boolean verbose = Boolean.getBoolean("fuzz.verbose");
    final Map<String, List<Long>> findings = new TreeMap<>();
    final java.io.PrintStream out = System.out;
    final java.io.PrintStream err = System.err;
    final var sink = new java.io.PrintStream(java.io.OutputStream.nullOutputStream());
    final String mode = System.getProperty("fuzz.mode", "centred");
    if (!List.of("centred", "free", "compare").contains(mode)) {
      throw new IllegalArgumentException("fuzz.mode is centred, free or compare");
    }
    for (long seed = from; seed < from + count; seed++) {
      System.setOut(sink);
      System.setErr(sink);
      try {
        if (mode.equals("compare")) {
          runGame(seed, steps, false, false);
          final List<String> centred = transcript;
          final List<String> centredLog = log;
          if (finding == null) {
            runGame(seed, steps, true, false);
            if (finding != null) {
              finding = "WITH_FREE_PLACEMENT " + finding;
            } else {
              compare(centred, centredLog);
            }
          }
        } else {
          runGame(seed, steps, mode.equals("free"), mode.equals("free"));
        }
      } finally {
        System.setOut(out);
        System.setErr(err);
      }
      if (finding != null) {
        final String key = finding.replaceAll("[A-Z0-9]{12}", "ID").replaceAll("\\d+", "N");
        findings.computeIfAbsent(clip(key), k -> new ArrayList<>()).add(seed);
        if (verbose) {
          out.println("FUZZ seed " + seed + " -> " + finding);
          final int start = Long.getLong("fuzz.tail", 60) >= log.size() ? 0 : log.size() - (int) (long) Long.getLong("fuzz.tail", 60);
          log.subList(start, log.size()).forEach(l -> out.println("FUZZLOG " + l));
        }
      }
    }
    for (final var e : findings.entrySet()) {
      out.println("FUZZ " + e.getValue().size() + "x " + e.getKey() + " seeds=" + e.getValue().subList(0, Math.min(8, e.getValue().size())));
    }
    out.println("FUZZ done mode=" + mode + " seeds " + from + ".." + (from + count - 1) + " findings="
        + findings.size() + (mode.equals("centred") ? "" : " releases=" + releases + " unclear=" + unclearReleases
            + " calls=" + placementCalls + (mode.equals("compare") ? " comparedMessages=" + comparedMessages
                : " sloppyMovesAccepted=" + sloppyMovesAccepted + " namedSquaresFollowed=" + namedSquaresFollowed
                    + " callsWithoutSquareFollowed=" + callsWithoutSquareFollowed + " adjustmentsCalled="
                    + adjustmentsCalled + " lateJadoubes=" + lateJadoubes)));
    if (mode.equals("free")) {
      out.println("FUZZ endings " + endings);
    }
  }
}
