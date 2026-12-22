# OTB Chess -- Specification

## Context

The chess library (Ashlar Chess) has two validation pipelines: SAN (for PGN import) and MoveSpecification (for programmatic moves). **OTB Chess** is a third pipeline -- an educational electronic chessboard that simulates over-the-board play. The player must execute all actions manually. The board acts as a silent observer during play and evaluates at clock press.

### Companion docs

This file describes what the system does. Several companion documents under [`docs/`](docs/) cover the relationship to the FIDE Laws of Chess and ideas not yet committed to scope:

- [`docs/fide-deviations.md`](docs/fide-deviations.md) — places where our behaviour deviates from FIDE, plus arbiter-judgment policies the system encodes (where FIDE delegates to a human arbiter).
- [`docs/enhancements.md`](docs/enhancements.md) — non-deviation improvements planned or under consideration.
- [`docs/design-principles.md`](docs/design-principles.md) — cross-cutting design rules that don't fit the operational Core Principles list below.
- [`docs/future-ideas.md`](docs/future-ideas.md) — speculative directions ("crazy chessboard" scope).

---

## Core Principles

1. **The board never leaks information through its behavior.** The board must not reveal whether a move is legal or illegal through restrictions or behavior differences.
2. **The arbiter is reactive, not proactive.** The arbiter does not preemptively warn, hint, or teach. It speaks only in response to something the player actually did -- a violation, a commitment, a claim, or a clock press. Within that reactive scope it may state what must happen next (restore the position, complete the castling by moving the rook, play the must-execute move after a rejected claim), because those instructions are consequences of the player's own prior action -- not unsolicited advice.
3. **The arbiter escalates one step at a time.** Minimum information at each intervention. Rules are only revealed when violated.
4. **The player does everything.** Like a physical board -- no automatic piece removal, no automatic rook moves for castling, no inference.
5. **The player learns by making mistakes.** The board allows errors so it can educate afterwards.
6. **Complete freedom with own pieces during play.** The player can move their own pieces freely -- including moving them back to the origin square. No freezing, no restrictions. All evaluation happens at clock press.
7. **One mid-play intervention exists for opponent pieces: dragging them across the board.** The player may **remove** opponent pieces from the board (capture-by-removal -- see below) and may **click** them (touch-move tracking only). Dragging an opponent piece from one square to another is never part of a legal sequence and triggers an immediate arbiter intervention.
8. **Respect the player's sphere of control.** The player is always in control of their own pieces. The board and arbiter never intrude into this sphere. Even when a specific move must be executed (e.g. after a rejected draw claim), the player physically makes the move themselves.
9. **The player has standing.** Beyond control over their own pieces (#8), the player has the right to push back — to flag distractions, dispute decisions, invoke an arbiter on complaint. This principle is partly aspirational: the current scope honours #1–#8, while the structured complaint channels under "Future Vision" are the path toward fully realising it.

---

## Game Setup

### Start screen

The player configures the game on a single screen before clicking **Create**:

1. **Side selection** -- White or Black.
2. **Time control:**
   - **Presets:** 3+0, 3+2, 5+0, 5+3, 15+0, 15+10, 30+0 (default: **30+0**).
   - **Custom:** manual time and increment. The initial time must be **at least 1 minute** — 0 is rejected on the start screen (the side to move would otherwise flag the instant the opponent joins, before ever moving). The increment may be 0.
3. **Maximum illegal moves before game loss** -- dropdown with values **1, 2, 3, ..., 10, Unlimited**. Default **2** (FIDE rule).
   - "Unlimited" disables the game-loss escalation; illegal moves still incur the per-move penalty time.
4. **Restoration mode** -- radio choice for what happens after a position has to be restored following an arbiter intervention:
   - **Auto-resume after restoration (default).** When the position is restored to the start of the turn (either via the player's manual restoration or the "Revert" button), the clock resumes immediately on the side that has the move.
   - **Manual continue (ready-handshake).** After restoration, both players must click **Ready to continue** before the clock restarts. Used when the players want to confirm they have agreed on the position.

5. **Starting position FEN** (optional). A text field on the start screen accepts an
   arbitrary FEN. Behaviour:
   - **Empty:** standard initial position; the player's chosen side is honoured.
   - **Valid FEN:** the game starts from that position. The side to move in the FEN
     plays first, so the **creator is given that side**, **silently overriding**
     the colour they originally selected -- they will be the first to move; the
     second player to join gets the other colour. The override is silent today; a
     visible UX cue (disabling the side selector or showing a small note when a
     FEN is entered) is tracked under "Spec-driven implementation follow-ups".
   - **Invalid FEN:** the start screen validates the FEN via `/api/validateFen`
     (Ashlar Chess) **before** navigating. An invalid FEN is rejected in place: the
     validation reason ("Invalid FEN: ...") is shown on the start screen, no game is
     created, and the player stays on the start screen to correct it -- they are never
     sent to a board they cannot leave. The WebSocket create path validates again as
     defence in depth.

   Validation is performed by the chess library (`Board.fromFenStrict(fenString)` ->
   `StrictFenParser` -> `StrictFenSemanticValidationException`); the
   exception's message is forwarded verbatim. This is consistent with the
   "no-leak" rule for unexpected exceptions (see *Internal Errors* below):
   Ashlar Chess validation messages -- whether for FEN, SAN, or move legality --
   are deliberately user-facing strings produced by the library as user feedback,
   not technical exception text. The "no-leak" rule applies to **unexpected**
   server-side exceptions (NPEs, programming mistakes, JVM jargon), which are
   wrapped behind a friendly generic line.

6. **Free placement of the pieces** -- checkbox, **on by default**. With it a piece stays where it is let go, and the game has the J'adoube button and the rulings of *Free Placement of the Pieces and J'adoube*. Switched off, the game has centred pieces.

The ladders of free placement have **no setting** (the owner, 2026-12-21): the start screen keeps only the most important settings. Their numbers are fixed (see *The ladders of free placement*).

**Sounds.** Below *Join a Game* the start screen has a section **Sounds** with two checkboxes,
**Sound for a moved piece** and **Sound for the clock press**, both on by default. They are the
player's own options, not settings of the game: they are saved in this browser, are not sent to
the server, and hold for every game the player creates, joins or returns to. See *Sounds*.

### Joining

8. The creator receives an **8-character game code** with a **Copy code** button.
9. The second player opens the join page; the **game code field auto-fills** from the URL or from the creator's clipboard share, so the second player only confirms.
   - **Also from the same browser.** A second tab of the browser that created the game can join it by its code; the two tabs then play each other. The server cannot tell two tabs of one browser from two players, and need not. What keeps the tabs apart is where the page keeps its seat (`static/js/seats.js`):
     - **The page's own seat** is noted in the history entry of the page (`history.state.otbSeat`: game code, token, colour). A reload of the page, or a return to it in the tab's history, takes exactly that seat again - never the seat of another tab. A page that is opened anew has none.
     - **The seats of the browser** are stored in `localStorage` (`otbSeats`, a list; all tabs share it, and it survives a restart of the browser): the way back into a game from a new tab. A seat is removed when its game was aborted or is gone; the seat of a finished game is marked as ended and kept for a day, running ones for a week, thirty at most.
     - **Which seats are open in a tab** is told by the Web Locks API: a page holds a lock named after its token for as long as it lives. A seat that an open tab holds belongs to that tab and is not offered to another one. Without the Locks API (a page served neither over HTTPS nor from localhost) nothing counts as held.
     - **A page opened anew** therefore does this. With a game code in the address: it takes a seat of this browser in that game that no tab holds (the player lost the tab and comes back), else it joins the game - also a game that another tab of this browser created. If the join is refused because the game is full or has ended, and the browser has a seat in it, the page takes that seat (see *One connection per seat* and *Returning to a finished game*). With the creator's address: it creates a new game. With a bare `/game.html` (the start screen's **Return to game**): the newest running game that no tab holds, else the newest running game.
     - **The start screen** shows *Game in progress* / **Return to game** only when the browser has a seat in a running game that no tab holds. A game that is open in another tab is not offered.
     - Up to 0.4.0 there was one seat per browser (`otbSession`), shared by all tabs: a second tab that joined the creator's game overwrote it, and a reload of the creator's tab then came back as the joiner, shut the other tab out and left one colour without a player. (For a short time the start screen refused such a join and asked for a private window.)
10. Both browsers connect via WebSocket -- the game begins.

### Aborting (before the opponent joins)

While the creator is alone in the room -- the game has been created but nobody has joined -- the board shows an **Abort Game** button in place of **Resign** (which is meaningless with no opponent). Aborting discards the challenge and returns the creator to the start screen to create a new one. This mirrors Lichess, where an open challenge can be cancelled until someone accepts it.

- The swap is colour-agnostic: a Black creator waiting for White gets the same Abort button.
- Once the opponent joins and the game starts, Abort disappears and Resign takes its place; from then on the game can only end by play, resignation, draw, or flag fall.
- Server-side, abort is rejected once the game has started (state is no longer `WAITING_FOR_PLAYERS`), so a raced/stale abort cannot cancel a live game.

---

## Layout (final)

```
+------------------------------+--------+
|                              | info   |
|                              | panel  |
|           BOARD              |--------|
|      (8 x 8 in a border      | clock  |
|   with rank/file labels)     |        |
|                              |--------|
|                              | bottom |
|                              | spacer |
+------------------------------+--------+
        action buttons row
```

- **Board on the left**, with a border around the 64 squares that carries the file letters (bottom) and the rank numbers (left), as the player sees the board. See *The border of the board*.
- **Right column** is a CSS grid `1fr auto 1fr`: top spacer (info/messages), clock (middle), bottom spacer. The clock sits at the **vertical middle of the board** by construction.
- **Clock side depends on view (FIDE positioning):**
  - **White's view:** clock on the **right** of the board (= White's right hand).
  - **Black's view:** clock on the **left** of the board (= Black's right hand).
  - Achieved by toggling the class `clock-on-left-view` on `.game-layout` when the board is flipped.
- **Game messages (info panel)** sit in the upper spacer of the right column, **directly above the clock**, hugging the clock's top edge.
- **Action buttons** (Offer Draw, Resign, J'adoube - only with free placement -, Request Piece, Claim Threefold Position, Claim Threefold Move, Claim 50-Move Position, Claim 50-Move Move, Display PGN, Flip Board) live beneath the board.
- **Flip Board** is the player's own view and stays as the player set it when the connection is lost and comes back on the same page. A page loaded anew, and a rematch (the colours swap), start with the player's own colour at the bottom.

The board must always remain visible. There is no popup overlay for the game result -- the result is shown inline (e.g. `1-0`, `0-1`, `1/2-1/2`) with reason text in the info panel.

### Off-board side areas

Both players see all off-board pieces from both sides. From each player's perspective, **own off-board pieces are on the right, opponent's are on the left** -- like a real board.

| | Left of board | Right of board |
|---|---|---|
| White's view | Black's off-board pieces | White's off-board pieces |
| Black's view | White's off-board pieces | Black's off-board pieces |

Pieces in the side area are draggable back onto the board.

---

## Clock -- visual & behavioural

### Visual design (DGT 3000-inspired)

- **Red wedge body**, viewed mostly head-on with a slight forward tilt (`perspective` + `rotateX`) for a 3D feel; no exposed side face. Subtle vertical gradient (highlight on top, recessed at bottom) plus inset shadows give the wedge depth.
- **Two LCD displays** stacked vertically inside the wedge: one for each player's remaining time. Greenish-yellow LCD background, dark monospace digits.
- **One central rocker (lever) between the displays**, drawn in white/cream with a vertical seam, to evoke the DGT 3000 mechanical button. Pressing the rocker on either side acts as that side's clock-press button.
- **Time display orientation:** both LCDs render the time **horizontally** -- `30:00` reads left-to-right on each display, in both views, regardless of which side owns the LCD. (Earlier 90 deg/180 deg/270 deg rotations were removed.)
- **Active state:** the active half is highlighted (lighter LCD).
- **Low time (<30 s):** the active half flashes red (`pulse-red` keyframes).
- **Pause overlay:** when the clock is paused (arbiter intervention, restoration handshake, between turns), a large translucent **PAUSE** label is drawn as an absolute overlay over the wedge body. The time digits themselves stay in their normal horizontal orientation.

### Position relative to the board

Always physically on White's right side of the board:

- White's view -> right column.
- Black's view -> left column (achieved by reordering: `flex-direction: row-reverse` on the wedge plus moving the `.right-column` to the left of the board via `order: -1`).

The two LCDs and the rocker keep the same relative placement so that "the LCD nearest the board" stays nearest the board after the flip.

### Time control

- Standard time + per-move increment, Fischer-style.
- Default: **30+0**.
- Presets and custom values, see "Game Setup".
- Tick at 1 Hz (`scheduledAtFixedRate(1000ms)` in `GameWebSocketServer`).

### Clock state

- **Running on side X** during X's thinking time.
- **Switched** atomically when X's clock-press is accepted (`MOVE_ACCEPTED`).
- **Stopped** during arbiter interventions (illegal move, touch-move violation, released-piece violation, restoration handshake).
- **Paused** (visual PAUSE overlay) whenever the clock is stopped between turns.
- **No player-initiated pause.**
- **Flag fall:** the LCD shows `0:00` (final clock update is sent before the `gameEnded` message so the client doesn't display a stale `0:01`).
- **Final clock values:** every ending sends the final `clockUpdate` exactly once, directly before `gameEnded`. The action that decides the game (an accepted move, a mate on the board) sends no clock update of its own.

### Clock-press semantics

- A press of the player's **own** lever on their **own turn** triggers full move evaluation (see "Two-Layer Evaluation at Clock Press").
- **Pressing the clock without having made a move** (board unchanged at the press) is considered and penalised **as an illegal move** per FIDE 7.5.3: standard penalty time to the opponent, counts toward the illegal-move limit (default 2 → the second such press loses the game). There is nothing to restore, so the message asks the player to make a move. The arbiter stops the clock for this ruling as for every other one, and the game goes on as it does after a restoration:
  - with *Continue clock without confirmation* (the default), the clock restarts by itself after the arbiter's pause (`OTB_WRONG_CLOCK_PAUSE_MS`, 5 s). The ruling ends with *"The game is paused and will continue shortly."*; at the restart (`clockRestarted`) only that last sentence changes, to *"The clock has restarted."*, so the count of illegal moves stays in view. The opponent's info window says *"…The game is paused; the clock will restart shortly."*, then *"…The clock has restarted."* The board stays usable: a move made in the pause is accepted with a press after the restart. With free placement what the player does to the pieces is ruled on in this pause as while the clock runs (see *J'adoube* and *Captures, and a piece knocked off*): a call takes the place of the pause, and the clock restarts once, after the call. The same holds for the pause after the opponent pressed the player's clock.
  - without it, both players are asked *"Are you ready to continue?"* (`waitingForReady`); the player who pressed reads the ruling before the question.
  - A press of the own lever in this pause is not ruled on and not answered: the second click of a double click is no second illegal move, and the ruling stays where it is. After the restart the lever is up again - a further press without a move is the next illegal move.
- **A press that reaches the server when the player's lever is down** - it is not their turn, or the game is over - is not answered either. This is the second click of a double click that was sent before the answer to the first one arrived; an answer would replace *"Move accepted. Opponent's turn."*. The page itself treats two clicks on the same lever within 400 ms as one press, unless the player did something else in between.
- A press of the **opponent's** lever registers only while the opponent's clock is running (their lever up) and escalates per [A-006](docs/fide-deviations.md#a-006--wrong-clock-press-pressing-the-opponents-clock-escalation): pause + admonishment, pause + warning, loss on the third press. With the opponent's lever already down (or one's own lever pressed out of turn) the press is a physical no-op — silence, like the real clock.
- Every press that registers - the own lever when the move is evaluated, the opponent's lever while their clock is running - is heard by both players (`clockPressHeard`, see *Sounds*). A press that is a no-op is silent.
- When the arbiter restarts the clock after that pause, the restart is announced (`clockRestarted`): the offender reads *"Clock restarted. Game continues."* in place of the admonishment, after the second press with the warning repeated; the opponent's info window changes from *"…your clock will restart shortly."* to *"…Your clock has restarted."* The opponent's arbiter window is changed only if the arbiter had answered them *"The game is paused. Please wait until the clock restarts."* during the pause — an instruction standing there otherwise (for example a touch-move ruling) stays.

---

## GUI Events

The board records a sequence of events during a player's turn:

| Event | Description |
|---|---|
| **Click** | Player clicks a piece and releases on the same square (touch) |
| **Drag-move** | Player drags a piece from square A to empty square B, releases |
| **Drag-capture** | Player drags a piece from square A to occupied square B, releases (displaced piece goes to side area) |
| **Remove** | Player drags a piece off the board (piece goes to side area) |
| **Restore-to-empty** | Player drags a piece from side area onto an empty square |
| **Restore-to-occupied** | Player drags a piece from side area onto an occupied square (displaced piece goes to side area) |
| **Drag-start** | (Cosmetic, real-time mirroring only.) Player begins a drag -- emitted on the wire so the opponent's screen can mirror the lifted piece. |
| **Drag-hover** | (Cosmetic, real-time mirroring only.) The dragged piece's mouse position has changed to a different square. Throttled per-square -- the wire receives at most one event per (square, piece) transition. |
| **Clock press** | Player presses the clock to signal turn is complete |

`Drag-start` and `Drag-hover` are **display-only** -- they are not run through the arbiter, the move recorder, or the auto-end check.

**With free placement** the page does not send these events itself: it sends where each piece was let go, and the server turns that into the events above (see *What the rules see*). No event was added.

### Capture mechanics

- When a piece is dragged onto an occupied square, the displaced piece is automatically moved to a side area.
- Pieces in the side area can be dragged back onto the board.
- A piece can be removed from the board by dragging it off the board edge.
- With free placement only a piece let go **clearly** on an occupied square displaces the piece there (see *Captures, and a piece knocked off*).

### Real-time opponent drag mirroring

While the opponent is moving, the player sees a translucent floating piece following the opponent's cursor on the player's own screen -- the digital equivalent of seeing your opponent hover their hand over the board.

- `DRAG_START` empties the source square on the observer's side and spawns a floating piece.
- `DRAG_HOVER` (square-throttled) moves the floating piece to the centre of the new square on the observer's screen. Look-up is by square name in the observer's own DOM, so it works correctly even when the two players have flipped boards.
- Any non-cosmetic event (`DRAG_MOVE`, `DRAG_CAPTURE`, `REMOVE`, `RESTORE_*`, `CLICK`) ends the floating-piece visualisation on the observer's side and applies the new state.
- Forwarded events are suppressed during restoration-resume-pending (the moving player has agreed to a restored position; the observer has already updated).
- The release that ends the game is shown on the observer's board before the result. A game that ends with a piece in a hand (a flag, a resignation) puts it back where it was picked up, on both boards; no floating piece is left at the end or in a rematch.
- With free placement the piece is set down on the observer's board exactly where it was let go, mirrored on a turned board. An adjustment with J'adoube is shown without the mark of a touch.
- A lifted piece is in the player's hand, not captured: while its source square shows empty (on either screen), the side areas still count it as on the board and do not list it among the off-board pieces.

### Sounds

Two sounds, as at a real board: a piece set down, and a clock lever pressed. Both players hear
both, each on their own board, unless a player has switched a sound off on the start screen
(*Start screen*). One sound per kind: a capture sounds like any other piece set down, and nothing
else makes a sound (game start, game end, draw offers, low time, arbiter messages). There is no
control during the game and no volume setting.

**Piece sound** -- when a held piece is set down on a square of the board:

| Event | Sound |
|---|---|
| Drag-move, Drag-capture | yes |
| Restore-to-empty, Restore-to-occupied (a piece brought back from the side) | yes |
| Click (a piece touched, or put back on its own square) | no |
| Remove, Drag-start, Drag-hover | no |
| A position set by the server (Revert, a restored position, a reconnect, a rematch) | no -- nobody set a piece down |

The player's own board plays it at the release, without waiting for the server. The opponent's
board plays it when it shows the same event (*Real-time opponent drag mirroring*). A piece put
back by hand during a restoration is heard on both boards; castling makes two sounds.

With free placement the piece sound is played whenever a piece is set down on the board at another
spot than it was picked up from: also across a border, and also when it is only shifted on its
square. A piece put down exactly where it was, and a piece taken off, make no sound.

**Clock sound** -- when a lever that is up is pressed down. The server decides this and sends
`clockPressHeard` to both players, before anything else the press causes; the client plays the
sound on this message and on no other, also for the player's own press.

- Heard: the player's own lever when the move is evaluated (accepted, illegal, a press without a
  move, an incomplete move), including the press that ends the game; the opponent's lever while
  their clock is running (*Clock-press semantics*), including the third press that loses the game.
- Silent: a lever that is already down; a press while the game is paused (the position is to be
  restored, both players are asked whether they are ready, the pause after a wrong clock press or
  after a press without a move);
  a press after the game or with the time expired. The clock restarted by the arbiter or by the
  automatic resume is no press. A press during the short delay before the automatic resume
  restarts the clock itself and is evaluated, so it is heard.
- A move that ends the game without a clock press (checkmate and the other automatic endings) has
  the piece sound and no clock sound.
- A player who is not connected when the lever is pressed does not hear it later.

**Playback.** `static/js/sounds.js` plays two short WAV samples (`static/sounds/piece.wav`,
`static/sounds/clock.wav`) with the Web Audio API. The options are `otbSoundPiece` and
`otbSoundClock` in `localStorage` (`on` / `off`, missing = on; on as well where storage cannot be
used), read once when the game page loads. With both off, the page opens no audio output and
fetches no sample.

A browser gives a page its audio output only after the player has acted on that page, and a phone
takes it away again in the background. The page asks for it on every mouse press, end of a touch,
and key. A sound that is due before the first such gesture, or before its sample is loaded, is
dropped, not played later; so the opponent's first move can be silent for a player who has not yet
touched the game page. No failure of the audio output or of a sample affects the game.

### Freedom of movement

- The player can move their own pieces freely during their turn -- including moving a piece back to its origin square.
- No board freezing, no restrictions on own piece movement.
- Dragging an opponent piece from one square to another is the only mid-play intervention on opponent pieces. Removing an opponent piece off the board is allowed (used for capture-by-removal, see "Capture mechanics" above).

---

## Touch-Move Rules

Touch-move is evaluated by scanning the action sequence at clock press. There are two **independent obligations**, each established by the first qualifying touch in the sequence; both can be active at the same turn. A separate, stronger obligation -- the **king-then-rook castling commitment** (FIDE 4.4.a) -- can take precedence over the own-piece obligation when its trigger condition is met (see [King-then-rook combined touch](#king-then-rook-combined-touch-fide-44a) below).

### Own-piece obligation

- The **first** own piece touched (clicked or grabbed) that has at least one legal move establishes a "must move that piece" obligation.
- If the touched piece has no legal moves, no obligation is established -- the scan continues until a touched own piece with legal moves is found, or no further touches exist.
- Once established, the own-piece obligation persists for the rest of the turn (subsequent own-piece touches do not override it).
- **Violation message variant:** if the binding piece was reached only after the player touched one or more of their **own pieces that had no legal moves**, the violation message no longer calls it the "first touched piece" (which would be misleading -- those earlier pieces were touched first). Instead it names it as the **first touched piece that can move**. This is tracked by the `precededByUnmovableOwnTouch` flag on the obligation and selects the `arbiter.touch_move.own.preceded.*` messages instead of `arbiter.touch_move.own.*`. Earlier touches of *opponent* pieces (that cannot be captured) do not trigger the variant.

### Opponent-piece obligation

- The **first** opponent piece touched that can be legally captured establishes a "must capture that piece" obligation.
- The arbiter does not specify which of the player's pieces must do the capturing (unless an own-piece obligation also exists -- see combination below).

### Combination of obligations

The two obligations co-exist independently. At clock press, the arbiter checks them together:

- **Only own-piece obligation:** the matched move must move the touched piece.
- **Only opponent-piece obligation:** the matched move must capture the touched opponent piece (with any of the player's pieces that can).
- **Both obligations, and the touched own piece can capture the touched opponent piece:** the matched move must be that specific capture (touched own piece captures touched opponent piece).
- **Both obligations, and the touched own piece cannot capture the touched opponent piece:** the move must satisfy the own-piece obligation (move the touched own piece). The opponent-piece obligation is dropped because it cannot be satisfied without violating the own-piece one.

When the opponent piece is touched first, the opponent-piece obligation can later narrow to a specific capture: the
first subsequently touched own piece that can capture that opponent piece must make the capture. This applies across
restore/ready cycles inside the same move; unrelated own-piece touches that cannot capture the touched opponent piece do
not prevent the later narrowing. The message preserves the actual order: opponent piece first, own piece second. A later
own-piece release on a legal square does not convert the case into a released-piece violation if the touched opponent
piece still was not captured. Example: White rook b3, black rook b6, White removes the rook on b6 and releases the rook
on b5; the clock press is a touch-move violation requiring the rook capture on b6, not a released-piece commitment to
b5.

### Violation message

When the player presses the clock without satisfying the obligation(s), the message names the **piece type and square** that was touched, e.g.

> _"You touched the white knight on g1 -- you must make a legal move with that piece."_
>
> _"You touched the black bishop on c8 -- you must capture it."_

### King-then-rook combined touch (FIDE 4.4.a)

If the player **first touches their own king on its starting square and then touches their own rook on a starting rook square**, and **castling on the touched rook's side is legal**, a **CASTLING obligation** is established: the player must perform that castling move on that side. Any other move -- including a plain king move that would have satisfied the underlying own-piece obligation -- is rejected.

- **Trigger:** any kind of touch counts (CLICK, DRAG_MOVE, DRAG_CAPTURE, REMOVE) on the king at its starting square, then any touch on a rook at a starting rook square. Touches in between are ignored. Drag-pickups count as touches at the source square (the same way they do for the existing rules).
- **Order:** king must be touched first. Rook-then-king does **not** trigger this rule (consistent with our [King-first rule](#king-first-rule) for castling execution).
- **Side selection:** the touched rook's starting square determines the side -- kingside if h1/h8, queenside if a1/a8. If both sides would be legal but the player touched only one rook, the touched rook decides; the other side does **not** satisfy the obligation.
- **Legality precondition:** the rule activates **only if castling on that side is legal in the current position**. If castling on the touched rook's side is not legal, the new rule does **not** fire and the existing rules apply (king touch establishes a normal own-piece obligation; the rook touch may add another own-piece obligation under those existing rules).
- **Precedence:** the CASTLING obligation supersedes the OWN_PIECE obligation that the king touch would otherwise have created. They cannot both apply -- castling is the strictly more specific commitment.
- **Moving is touching:** a drag counts as a touch even if the king was first released on a square it cannot reach. After 1. b3 b6 2. Bb2 Bb7 3. Nc3 Nc6 4. e4 e5 5. Qh5 Qh4, `Ke1-b1`, `Ra1-c1` and the clock is one illegal move; after the restoration White must castle queenside. The Laws leave this open (7.5.1 names only 4.3 and 4.7 for the replacing move); see [A-008](docs/fide-deviations.md#a-008--king-and-rook-touched-around-an-illegal-king-placement-fide-441-vs-751).
- **Earlier binding touch wins:** the rule only replaces the king touch's own obligation. If, before touching the king, the player touched an own piece that can move or an opponent piece that can be captured, that earlier touch stays binding (FIDE 4.3) and no castling commitment arises -- castling is then a touch-move violation. This includes a touch made during an earlier illegal move in the same turn (see [Persistence across interventions](#persistence-across-interventions)). Example: after 1. g3 e5 2. Bg2 d5 3. Nf3 Nc6, White plays `Nb1-b3`, presses the clock (illegal move), puts the knight back and castles short: rejected, the knight on b1 must move.
- **Completed move:** this obligation cannot replace a legal move already completed by release. For example,
  releasing Black's king from e8 on f8 commits Kf8; touching or moving the h8 rook afterwards cannot require castling.
- **Started castling:** the same holds for a king released on its castling square. `Ke1-g1` commits White to kingside
  castling (FIDE 4.7); touching or moving the a1 rook afterwards cannot turn this into "castle queenside". The arbiter
  asks for `Rh1-f1`, and that is then accepted. See [A-010](docs/fide-deviations.md#a-010--a-release-and-a-touch-are-judged-in-the-order-they-happened).
- **Rook touched first:** by FIDE 4.4.2 castling with that rook is not available on this move. A king then put on the
  castling square commits to nothing: at the clock press the ruling is the touch-move violation naming the rook, not
  "castling has been started", and it is not counted as an illegal move. The same applies to any other earlier touch
  that the castling would break.

#### Violation message (CASTLING)

The message names the touched rook and the side, so that it is unambiguous when both castlings are possible. Example for the a1 rook:

> _"Because you touched the king and the rook on a1, and queenside castling is legal, please perform the queenside castling move."_

The opponent is told:

> _"Your opponent touched the king and the rook on a1, and queenside castling is legal. They are requested to restore the position and perform the queenside castling move."_

### Persistence across interventions

Touch-move obligations persist across arbiter interventions and restorations. If a player touched a piece, made an illegal move, restored the position, and resumed -- the touch-move obligation from the original touch still applies.

**The touch came first, so the touch-move rule comes first** ([A-011](docs/fide-deviations.md#a-011--another-piece-moved-instead-of-the-touched-one-illegally)). If the player moves another piece than the one a touch obliges them to move - the touched piece stands where it was touched, or the piece that has to be captured was not taken - the ruling is a **touch-move violation**, whether or not the other move would have been legal: no illegal move is counted, no time is added, and the arbiter asks for the touched piece. Examples, after 1. e4:
- Black touches the knight on g8, plays the knight from b8 to b6 and presses the clock - touch-move violation for the knight on g8.
- Black plays the knight from g8 to g6 (illegal move, 1st), reverts, plays the knight from b8 to b6 and presses the clock - touch-move violation for the knight on g8, not a 2nd illegal move.

An illegal move of the touched piece itself (g8 to g6, or to g5 after the Revert) is an illegal move. So is an illegal move after a touch that binds to nothing, because the touched piece cannot move. The touched piece is followed through the board events of the turn: picked up and put back, it stands where it was touched; moved away, it does not, also when another piece of the same kind was put on its square.

### Released-piece rule (FIDE 4.7)

Touching is one step short of committing. **Releasing a piece on a legal target square** commits the player to that move (or to one of the moves consistent with that release):

- After the player drops a piece on a square that completes a legal move, the *committed move set* is the set of legal moves that end with that piece on that square.
- A drop completes a legal move only if the **whole board** right after it is the position that legal move produces (for castling: the king-first intermediate). If another piece is still displaced -- e.g. `Ke1-b1` then `Ra1-c1`, or `Bf1-b5` jumping the e2 pawn then `Ng1-f3` -- the drop is no legal move in that position and commits nothing; the clock press is then one illegal move. A displacement that was undone before the drop does not matter.
- Any subsequent manipulation that would change the final position to something **not** in the committed move set is a **released-piece violation**.
- Restoration after a released-piece violation restores the board to the **release position** (not the start of the turn) -- the player must complete a legal move from the committed set.
- The recovery message distinguishes what must be restored: if the released piece itself was later picked up or displaced,
  the player is told to put that piece back on its release square; if the released piece stayed on its release square
  and some other later position change caused the violation, the player is told to revert the position change after that
  release.
- A castling attempt is treated as a multi-step legal move: the king's release on its castled square commits to castling; the rook drag then completes the move.
- The committed-release detection is scoped per turn: it resets at the start of each turn and after any restoration that legitimately rewinds back to the start of the turn.
- A completed legal move that satisfied the obligations at release is latched separately for the remainder of the
  turn. Revert, readiness handshakes and later touches cannot erase or replace it. Restoration preserves that final
  position, and pressing the clock accepts the committed move. Every session path that applies a move checks this
  commitment before changing the official board, including automatic endings and specified draw-claim moves; a
  conflicting acceptance is blocked even if arbiter evaluation incorrectly approved it.
- With free placement only a release in a **clear** placement is a release in this sense. A piece let go in an unclear placement is bound to the squares it lies on instead (see *An own piece let go in an unclear placement: the binding*).
- Released-piece does not override an earlier opponent-piece touch obligation. If the player touched a capturable opponent piece and later released their own piece on a legal non-capturing square, the arbiter reports the unsatisfied touch-move obligation.

### Draw claims and touch-move

- Draw claims on the board must be rejected if the player has already touched a piece.

---

## Castling

### Mechanics on the board

Castling is performed physically as **two consecutive piece movements**:

1. The player **drags the king first** from its starting square to the castled square (g1/c1 for White, g8/c8 for Black).
2. The player **then drags the rook** from its starting square to its castled square (f1/d1 or f8/d8).
3. The player **presses the clock**.

If the final board position matches the legal castled position, the move is accepted as castling.

### King-first rule

The king **must** be moved first. If the player moves the rook first and then the king, the move **is not accepted as castling**. If the rook release is itself a legal move, that rook move is the committed move; a later king move is treated as a displaced-piece restoration problem, not as a second move or an illegal king move.

Example for legal White kingside castling where the player instead plays rook first (`Rh1-f1`, then `Ke1-g1`, then clock):

> _"Castling cannot be performed rook first. Because the rook was released on f1 as a legal move, the move is the rook move from h1 to f1. Please put the king back on e1 and press the clock."_

The restore target is the position after the committed rook move: king on e1, rook on f1. Pressing the clock from that restored position accepts `Rf1`.

### Illegal castling attempts

When the king-first physical pattern is detected but the castling itself is not legal, the arbiter reports **"castling is not possible"** prefixed to the concrete reason from the chess library, e.g.:

- "castling is not possible: the king is in check"
- "castling is not possible: the king would travel over a field that is in check"
- "castling is not possible: the king would end in check"
- "castling is not possible: the squares between king and rook are not empty"
- "castling is not possible: castling rights are missing"

### Touch-move consequence of an illegal castling attempt

Because castling counts as a king move, an illegal castling attempt counts as **touching the king**.

- After the position is restored:
  - If the king has any legal move -> the player **must make a legal move with the king**. The arbiter message says so explicitly.
  - **Special case:** if the king has **no** legal moves, the player is **not** forced to move the rook just because the rook was also moved as part of the failed castling attempt. The player may make any legal move with any piece. The arbiter message reflects this.

### Touch-move commitment to castle (FIDE 4.4.a)

If the player **touches their king first and then a rook on a starting rook square**, and **castling on that side is legal**, the player is bound to perform that castling move; any other move is rejected. See [King-then-rook combined touch](#king-then-rook-combined-touch-fide-44a) under Touch-Move Rules for the full rule, message, and edge cases.

### Released-piece interaction

To avoid double-punishment for a failed castling attempt, the released-piece rule is **bypassed** when:

- a king-then-rook drag pattern is detected, **and**
- the would-be castling is illegal, **and**
- the king's release square is not itself the destination of a legal regular king move.

In every other case the released-piece rule applies normally.

### Castling-specific incomplete-castling message

When the king's release on its castled square commits the player to a castling that **is** legal but the rook hasn't been moved (or was placed wrongly), the message is castling-specific rather than the generic "put the piece back" or "released-piece violation" wording. Example for kingside white:

> _"Castling has been started. Because the king was released on g1 and kingside castling is legal, you must complete the castling move by moving the rook from h1 to f1."_

If the same incomplete physical position follows an earlier king-then-rook touch sequence, the earlier FIDE 4.4.a commitment supplies the reason instead:

> _"Because you touched the king and the rook on h1, and kingside castling is legal, please perform the kingside castling move."_

The king is not moved back -- it stays on the castled square because that's where it belongs in the committed move. The player is told exactly which rook move completes the castling. If the physical board already equals that required intermediate position (king on g1, rook still on h1), no **Revert** button is shown: there is nothing to restore, the player's clock resumes, and the player must complete castling by moving the rook and pressing the clock. If the player has also moved another piece after the king release, **Revert** restores the board to the required intermediate position.

Opponent-side castling-start notices are passive information only. They are shown in the opponent info panel below the clock, not in the opponent's main arbiter message above the clock.

---

## En Passant

- The player moves their pawn diagonally to the empty square behind the opponent pawn.
- The player removes the opponent pawn from the board (drags it off the board to the side area).
- The position check at clock press validates the en passant move; the order in which the two manipulations are made does not matter.
- If the player moves the capturing pawn to the en-passant square but leaves the captured pawn on its square, the move is
  an illegal move, not a released-piece violation. The pawn release alone does not create a released-piece commitment for
  en passant because the capture is physically incomplete until the captured pawn is removed.
- If the opponent pawn is removed first, that touch is satisfied by the en passant move because the touched pawn is the
  captured piece even though the moving pawn lands on the en passant square.

---

## Promotion

### Piece supply

- At game start, **one extra queen of each color** is placed in the side area.
- No automatic replacement when used.

### Request Piece button

- Displays all 6 piece types (pawn, rook, knight, bishop, queen, king) -- no filtering, no hints. The player chooses the piece they need; the arbiter does not police the choice (e.g. promoting to a king is rejected by ordinary move validation, not by the request UI).
- The requested piece appears in the side area for the player to drag onto the board.

### Execution

- Player moves the pawn to the promotion rank, removes the pawn from the board, places the requested piece on the promotion square.
- Or: the player drags a piece from the side area directly onto the pawn's square (the pawn is displaced to the side).

---

## Free Placement of the Pieces and J'adoube

On a board on the table a piece does not jump to the middle of a square. In a game with **free placement of the pieces** a piece stays exactly where the player lets go of it, the arbiter rules on a piece that is not clearly on a square, and a **J'adoube** button lets the player adjust a piece without it counting as touched. The option is on by default (see *Start screen*). The requirement is [E-005](docs/enhancements.md#e-005--free-placement-of-the-pieces-and-jadoube); its relation to the Laws is in [D-004, A-012 and A-013](docs/fide-deviations.md).

Free placement is a **layer in front of the rules**. Every placement is turned into "on square X" or "on no square" before the rules look at it. A piece that is on its square is ruled on exactly as with centred pieces: legal moves, touch-move, the released piece, restoration, claims and offers do not change for it. New are the binding of a piece let go between squares, the calls about how the pieces are placed and handled, and J'adoube.

**With the option off** the game is the game with centred pieces: a piece is centred on the square under the pointer, there is no J'adoube button, and none of the rulings of this section exists. Only the border of the board is the same in both games.

### The measure

- **Where a piece lies** is the centre of its image, in whole units with 1024 to a square. The same holds for every piece, whatever its shape.
- **The inner circle** is a circle around that centre: the **foot** of the piece, the part that stands on the board. Its area is the *placement exactness*: 20% of the area of the piece image (56 of the 64 pixels of a square in each direction). That gives a radius of 226 units: 0.22 of a square, 14 pixels. The images of two pieces may overlap, as the heads of real pieces do; their feet never do (see *Captures, and a piece knocked off*).
- **The margin** is how far the foot may reach over a border while the piece still counts for its square: a quarter of the foot's width, 113 units, 7 pixels.
- There are **three zones** (the owner's change of 2026-12-21):
  - **Inside the square**: the foot lies inside one square (touching a border is still inside). The piece is on that square, and there is nothing to say, however far off the centre it is.
  - **On the square, but over the line**: the foot reaches over a border by no more than the margin. The piece is on that square - a move to it is made - but the arbiter asks for it to be placed inside before the turn passes (see *At the clock press*).
  - **Between squares**: the foot reaches farther over a border. The piece is on no square. The squares it *lies on* are the ones the foot reaches: two across a border, three or four near a corner, fewer at the rim of the board, down to one.
- **Off the board**: the centre of the piece is outside the 64 squares. The piece goes to the side area like every piece taken off.
- In this document and in the code a placement **on a square** is called *clear* (inside or over the line) and one between squares *unclear*.

In pixels: a piece is inside its square while its centre is at least 14 pixels away from every border, that is shifted by at most 18 pixels from the centre of the square in each direction; it is on its square while its centre is at least 7 pixels away from every border.

**The values depend on each other.** A piece that is over the line by the margin must never reach the foot of a centred piece on the neighbouring square, or that piece could not be centred with J'adoube. So radius and margin together must stay below half a square (226 + 113 = 339 of 512 units). `PlacementMeasure.verify` checks this, and the server refuses to start with values that break it.

The server decides (`PlacementMeasure`). The page computes the same at once (`static/js/placement.js`), for the capture and the sound. Both work in whole numbers and read the same sample points (`tests/placement-samples.json`) in their tests, so that they cannot drift apart.

### The border of the board

The board has a border around the 64 squares, as a board on the table has. It is **as wide as the radius of the inner circle** - half the circle a piece stands on, 14 pixels.

- A piece can hang over the squares by half its circle. Over the edge by no more than the margin it is still on its square, over the line; farther over it lies unclear on the squares at the rim, on one square in the middle of a side.
- A piece is off the board when its circle goes over the outer edge of the border. With this width that is exactly when its centre leaves the squares, so the border needs no measure of its own.
- No piece can stand wholly on the border: it is narrower than the circle.
- The file letters and the rank numbers stand on the border, under the files and left of the ranks as the player sees the board. A piece that hangs over the border covers them.
- The game with centred pieces has the same border. There a piece let go on it is off the board, as outside the board before.

With free placement the page sets the width from the radius the server sends (`--board-rim`, `ChessBoard.setPlacements`); otherwise the style sheet's own value, the same, applies.

### What the rules see

Every piece on the board has a number, a placement and the square it **counts on** for the rules (`PlacementBoard`):

- A piece in a clear placement counts on the square it lies on.
- A piece let go in an unclear placement **keeps counting on the square it stood on before**, as a piece that was touched there. For the rules it is still on the board on that square until it is placed clearly or taken off. The rules therefore never see a square as empty only because its piece lies across a border.
- A piece counts on no square when it came from the side and was let go unclearly, or when another piece was placed clearly on the square it counted on.
- A piece that was **knocked off** the board keeps counting on its square until it is put back, although it lies at the side (see *Captures, and a piece knocked off*). So the position does not change and nothing looks captured.

So no new event exists. What the player does arrives at the rules as the events of *GUI Events*:

| The player lets go of a piece ... | Event for the rules |
|---|---|
| clearly on its own square, where it stood clearly | Click (a touch) |
| clearly on another square | Drag-move or Drag-capture from the square it counted on |
| off the board | Remove |
| from the side, clearly on a square | Restore-to-empty or Restore-to-occupied |
| unclearly, an own piece | Click on the square it counts on. The event also carries the squares the piece was let go across; only the binding reads them. |
| unclearly, an opponent's piece whose circle is still on its square | Click on that square, once |
| unclearly, an opponent's piece carried off its square | Drag-move: an opponent's piece was moved (see *Mid-Play Interventions*) |
| clearly on its own square, after it lay unclear | none: it is back |
| from the side on the square it was knocked off | none: it is back |

The opponent sees every piece exactly where it lies, mirrored on a turned board.

### An own piece let go in an unclear placement: the binding

A release in an unclear placement is no move yet: nothing is captured, nothing ends. The piece is touched, and it counts as **released on the squares its inner circle lies on**. From then on, already before the clock press, it may only be placed on one of them.

- **Only legal moves bind.** The player is bound to the legal moves that end with the piece on one of these squares and that honour the touch-move obligation. *Example: the rook from a1 is let go across d1 and e1; only Rd1 and Re1 remain, Rb1 does not.*
- **The arbiter names the squares and says nothing about legality** (the owner's change of 2026-12-21; before, he named only the squares that give a legal move). When at least one of the squares gives a legal move, the piece may be placed on every one of them that was free or held an opponent's piece when it was let go, and the arbiter names them all. Check, pins and the way the piece moves are not looked at. A piece placed on a named square that gives no legal move is an **illegal move** at the clock press, ruled on as any other. *Example: the rook from a1 is let go across c1 and c2, both free; both are named, and Rc2 is an illegal move.*
- **A square on which an own piece stands is not named**: everybody sees that the piece cannot stand there. *Example: the bishop from f1 is let go across c4 and d3 with an own pawn on d3; only c4 is named.* The one exception is a square where the piece, set down, completes a legal move all the same - a spare piece from the side stands there and gives way.
- **No square gives a legal move: the release binds to nothing**, and no square is named. The player decides alone: one of the squares, which is an illegal move, or another legal move with the piece. Touch-move remains. *Example: the bishop from c1 is let go across c4 and d4 and can reach neither; any legal bishop move remains.*
- **The square the piece came from is among the squares: the release binds to nothing.** The piece is touched, as after a click, and it lies unclear. The arbiter cannot tell a piece put back carelessly from a move. *Example: the pawn from e2 is let go across e2 and e3; any legal move of the pawn remains.*
- **The first binding stands**, as the first release does (FIDE 4.7). *Example: the rook is let go across d1 and e1, picked up and let go across f1 and g1; it remains bound to d1 and e1.*
- **An opponent's piece is never bound.**
- **The move has to end with the piece on the square.** A piece let go over a piece of its own colour is not bound to that square, although setting it there could make the board look like another legal move.
- **En passant binds like any other move**, also while the pawn it captures still stands: the capture ends with the pawn on that square and stays open to the player. *Example: the pawn from e5 is let go across d6 and e6 with exd6 en passant legal; both exd6 and e6 remain.* (A pawn let go across squares of the last rank is bound to nothing: a pawn set on the last rank commits to nothing in any game.)

The binding is in force until a clear release honours it; from then on the released-piece rule decides as always. A clear release that breaks the binding commits to nothing, and a move that breaks it is not a made move and ends no game. The binding ends, with the releases of the turn, when a restoration after an illegal move or a touch-move ruling sets the board back; touch-move remains.

What else the player owes comes before the binding. These are obligations the arbiter imposed, not a hint on legality, so here he names only the squares that honour them:

- **A capture or castling owed** (touch-move) leaves no choice of the square: only its square is named, whether the piece was touched before the release or after it. *Example: rook a1, a black knight on c1; the rook is let go across c1 and c2 and the knight is touched. Rxc1 is compulsory, and only c1 is named.* An own piece that merely has to move narrows nothing.
- **A touch after the unclear release** can change the touch-move obligation - an opponent's piece is touched that the bound piece can capture. Only the bound moves that honour it remain, with their squares; with none left the release binds to nothing. *Example: the rook from h1 is let go across g3 and h3 and bound to h3; then the rook on h8 is touched. The rook has to capture it, and h3 is named no more.*
- **A move owed after a rejected draw claim**: of the binding only that move remains, with its square. A binding that does not allow the owed move binds to nothing. *Example: Rd1 is owed and the rook is let go across d1 and d2; only d1 is named and circled.*

Pieces of a kind cannot be told apart. When the bound piece is not on one of its squares and the board shows exactly one of the moves the player is bound to, the piece of that kind on the bound square is the bound piece, whichever one it is. *Example: the bound rook is taken off the board and a rook that came from the side stands on d1; the board shows Rd1, and the move is accepted.*

The binding is computed where the released-piece rule is (`ArbiterEngine.findUnclearBinding`), from what a clear release on each of the squares would commit to at that moment.

### An opponent's piece let go in an unclear placement

- **Its inner circle still lies on its own square**: it is touched and lies unclear. The arbiter says so at once, because a piece set down halfway through a capture must never look captured. The player reads *"Black's pawn is still on the board. To capture it, take it off the board. Otherwise put it back on d5."*, the opponent *"Your opponent lifted your pawn on d5 and set it down between squares. It is still on the board."* (`placementNotice`). No clock stops and nothing is counted. The instruction ends when the piece is taken off or put back.
- **Its inner circle no longer lies on its own square**: it was moved. The arbiter rules on it at once as on every moved opponent's piece ([A-007](docs/fide-deviations.md#a-007--moving-an-opponents-piece-escalation)): the position has to be restored. This also holds for a victim that was set down halfway and counts on no square any more because the capturing piece was placed on its square: carried on from there, it is judged by the square it stood on. For the rules that capture was made when the capturing piece was set down, so the restoration leaves the board as the capture does.

### Captures, and a piece knocked off

Nothing is pushed and nothing falls: a piece is lifted, carried in the air and set down, and the path of the mouse in between does not count. **Two feet never overlap on the board** (the owner's change of 2026-12-21).

- A piece let go **on a square** where another piece stands captures it, as with centred pieces: that piece goes to the side. This mirrors a capture made with one hand. On a piece of its own colour the same happens, and the clock press is an illegal move.
- A piece let go with its foot **over the foot of another piece**, without standing on that piece's square, has **knocked that piece off**: it goes to the side, on both boards, and is not captured. It keeps counting on its square for the rules. The arbiter intervenes **at once** and pauses the game for the call (as for a call about a placement): *"You knocked your pawn off d3. Put it back on d3."*, for a piece of the opponent *"You knocked your opponent's pawn off d3. Put it back on d3."* The opponent reads *"Your opponent knocked a piece off the board."*
  - The piece is back when a piece of its kind from the side is placed on that square. A piece placed on that square instead takes it, as a piece standing there: for an opponent's piece that is its capture.
  - **A clock press, or a draw offer with a move, while a knocked-off piece is not back**: the same call again, and it counts again. It is no illegal move.
  - A ladder of five of its own (`KNOCKED_OFF_PIECE_GAME_LOST`): even an accident, repeated, disturbs the opponent. Pieces knocked off anew and pieces still not put back at a clock press count alike; reason text *"{Side} loses the game by repeatedly knocking pieces off the board or not putting them back."*
  - **A release that ends the game** - the move is checkmate, for example - ends it also when it knocks a piece off: the game is over, the knocked-off piece counts on its square in the final position, and there is no call.
  - A piece that counted on no square - captured for the rules already, or from the side and let go between squares - simply goes to the side, without a call.
- Two pieces inside neighbouring squares can never overlap with their feet. Every piece is inside its square when a turn begins (see *At the clock press*), so only the player to move can cause an overlap.
- **The capture that begins with the opponent's piece** works as in *Capture-by-Removal*: take the piece off the board, then place the own piece on its square. If the opponent's piece is set down between squares on the way, it is still on the board (above). If the own piece is then placed on the square with its foot over that piece's foot, the piece goes to the side: for the rules it was captured when the own piece was set down.
- The images of two pieces on neighbouring squares can still overlap on the screen. That is allowed; J'adoube is there to straighten them.

### At the clock press

The arbiter rules on the placement of the pieces around the move (see *Two-Layer Evaluation at Clock Press*), in this order:

1. **A piece lies between squares.** The move is not made. The arbiter stops the clock for the call, names the squares the piece may be placed on, and asks the player to place it properly. This is a step on the ladder for unclear placements.
2. **A bound piece stands on a square that was not named** (or was taken off). The arbiter stops the clock and names the squares the piece may go to. The piece stays where the player put it. This does **not** count, like a released-piece violation.
3. **A piece that was knocked off is not back on its square.** The call for it again, counted again (see *Captures, and a piece knocked off*).
4. **The move is ruled on as always**: an illegal move, a touch-move or released-piece violation, or a move that is accepted.
5. **The move would be accepted, but a piece that is on its square is not inside it** (R1). This is the last gate before the turn passes: the move is made and stands, but it is not yet taken, and the clock does not pass to the opponent. The arbiter stops the clock for the call: *"Your pawn is on e4. Place it inside the square."* With several pieces: *"Your pawn is on e4 and your knight is on f3. Place them inside their squares."* The opponent reads *"Your opponent's pawn is on e4, but not inside the square."*
   - The player places the piece inside its square on their own running clock and presses again. It need not be centred. The arbiter does not place it for the player.
   - **Correcting a piece the arbiter named needs no J'adoube** and is no adjustment: it is done at his request. This holds until the piece is inside its square, in as many steps as it takes; from then on it is a piece like any other. It covers only shifting the piece on its square: taken off the square it is called as a displaced piece, and once back it may still be placed inside. Handling any other piece is ruled on as usual.
   - Pressed again with the piece still over the line: the same call, and it counts again. A ladder of five of its own (`NOT_INSIDE_SQUARE_GAME_LOST`).
   - The call is made at the clock press and not at the release: until then the player can still correct the placement with J'adoube.
   - A move that ends the game without a clock press (checkmate, ...) ends it at the release, also with the piece over the line. A draw offer with a move does not pass the turn and is not held up; the call follows at the clock press.

So **the turn passes only when every piece stands inside its square**. A reverted or restored position keeps a piece that is on its square but over the line; it is called at the next clock press.

The pause is the one after a clock press without a move (see *Clock-press semantics*): the board cannot be used; with *Continue clock without confirmation* the clock restarts by itself after the arbiter's pause and the last sentence of the call changes from *"The game is paused and will continue shortly."* to *"The clock has restarted."*; without it both players confirm that they are ready. The player then corrects the placement **on their own running clock** and presses again. Nothing has to be restored, no time is added, and no illegal move is counted.

**The calls for an unclear placement** (`unclear_placement`):

| The piece ... | The player reads |
|---|---|
| is bound and lies where it was let go | *"It is not clear on which square your rook is. Place it on d1 or on e1, and place your pieces more carefully."* |
| is bound to one square | *"It is not clear on which square your rook is. Place it on d1, and place your pieces more carefully."* |
| was bound by an earlier release and lies elsewhere now | *"It is not clear on which square your rook is. It was released on d1 and e1. Place it on d1 or on e1. Place your pieces more carefully."* |
| was released clearly before (FIDE 4.7) and picked up again | *"It is not clear on which square your rook is. It was released on d1. Place it on d1. Place your pieces more carefully."* |
| is bound to nothing | *"It is not clear on which square your bishop is. Place your pieces more carefully."* |
| is an opponent's piece | *"It is not clear on which square your opponent's pawn is. Put it back on d5 or take it off the board. Place your pieces more carefully."* |

The squares named are those of the binding (see *An own piece let go in an unclear placement: the binding*), also in *"It was released on ..."*. With several unclear pieces the call has one part per piece and the reminder once, and it counts once. The opponent reads in the info window *"Your opponent pressed the clock while a piece was not clearly on a square."*

**The ladder for unclear placements** - per player, for the whole game; every clock press with a piece in an unclear placement is a step, also when the same piece still lies unclear:

- The ladder has **three steps**. There is no setting for it (see *The ladders of free placement*).
- The step before the last one adds *"Warning: the next time you press the clock with a piece placed unclearly, you lose the game."*; the opponent reads *"... and has been warned: the next time loses them the game."*
- The last step loses the game (`UNCLEAR_PLACEMENT_GAME_LOST`): *"A piece was not clearly on a square, and the number of unclear placements that loses this game was reached. You lose the game."* / *"Your opponent left a piece not clearly on a square, and the number of unclear placements that loses this game was reached. Your opponent has lost the game."* Reason text: *"{Side} loses the game: the number of unclear placements that loses this game was reached."* The texts name the limit and not a repetition or a clock press: a draw offer made with the move is ruled on like a clock press.

**The call for a bound piece on a square that was not named**: *"Your rook was released on d1 and e1. Place it on d1 or on e1."* The opponent reads *"Your opponent's rook was released on d1 and e1. It has to be placed on one of them."* (with one square: *"... It has to be placed there."*). The arbiter intervenes at every clock press until the piece stands on one of the squares.

**A draw offer made together with a move** is ruled on like a clock press: with a call about the placement the offer is dropped without a word, as every offer with an invalid move. No clock was pressed and the opponent learns of no offer, so their info window says *"Your opponent left a piece not clearly on a square."*

### J'adoube

The **J'adoube** button is in the row of game actions, only in a game with free placement.

- **In the own time** the press says J'adoube: both players read *"White: J'adoube."* The next piece of the board the player picks up is the adjusted piece - an own one or one of the opponent (FIDE 4.2.1). It is **not touched**, and the adjustment is no board event. One J'adoube covers one piece; every further adjustment needs a new one. There is no limit.
- **The piece must be let go on the square it stands on.** Let go on another square, between squares or off the board, the adjustment is **undone**: the piece lies where it lay, on both boards, without penalty and without a move. The player reads *"The adjustment is undone: an adjusted piece stays on its square."* A piece that lies between squares cannot be adjusted: *"The adjustment is undone: a piece that is not clearly on a square cannot be adjusted."*
- **J'adoube is for placing a piece better** (the owner's change of 2026-12-21). An adjustment that would leave the piece farther from the centre of its square than it was is undone: *"The adjustment is undone: an adjusted piece must not stand worse than before."* So is one that would put its foot over the foot of another piece: *"The adjustment is undone: the piece would stand on another piece."* Nothing is pushed; the player straightens the pieces in the order a hand would - J'adoube, the piece in the way; J'adoube again, the other piece. As far from the centre as before is accepted.
- **When**: at any moment of the own time while no piece is held, also after a piece was touched or moved in this turn.
- **Before the piece is picked up.** Whether a piece is adjusted is decided when it is taken in hand (the page reports the pickup, `DRAG_START`). J'adoube said with a piece already in the hand - the button can be reached with the keyboard - comes too late: nothing is armed, the opponent is told nothing, and the piece is touched. The page ignores the button while a piece is held; the server rules the same.
- **Let go where it lay or not, the adjusted piece lies on top**, on both boards, also when the adjustment is undone.
- **Not used**, it ends with the clock press or with a ruling that pauses the game. A piece already in the hand for the adjustment is still adjusted when the opponent stops the clock meanwhile by pressing it.
- **In a pause** the button can be pressed, and the arbiter answers the player who pressed: *"The game is paused. You can only adjust pieces while your clock is running."* (`jadoubePaused`). Nothing is armed and nothing is counted, for either player. The rule is the Laws' own: only the player whose clock is running may adjust the pieces (FIDE 6.2.5), and in a pause no clock is running.
- **While J'adoube is said and not used** the button is disabled for both players.
- **The page waits for the server's answer.** Every press of the button is answered with the current state (`jadoube`), also a press that arms nothing. A piece picked up between the press and the answer is taken as adjusted; if the answer says that J'adoube was not said, the page takes it as touched after all - as the server did. A page that comes back is told the state with every resync, also that nothing is said: a page that only lost its connection may still show a J'adoube that was used meanwhile.
- **In the opponent's time** nothing is armed, and nothing is paused. A ladder of three, per player for the whole game: *"You can only adjust pieces in your own time."*, then the same with *"Warning: the next time you lose the game."*, then the loss of the game (`JADOUBE_WRONG_TIME_GAME_LOST`; reason text *"{Side} loses the game by repeatedly saying J'adoube in the opponent's time."*). The opponent reads *"Your opponent said J'adoube in your time."*

### Handling a piece after the move is made

- **Before the move is made** nothing is new: a piece that is picked up and set down on its square is touched and has to be moved or captured, however badly it stands.
- **After the move is made** - a legal move is completed and only the clock press is left - the arbiter intervenes **at once** when the player handles a piece of the board without J'adoube: the piece that was moved, another own one, or one of the opponent (the owner's change of 2026-12-21). He judges what happened to the piece, not what the player meant. The game is paused for the call as for a call about a placement, and the move stands.

| What the hand did | The player reads | Ladder |
|---|---|---|
| **Touched**: picked up and set down where it lay, or shifted by no more than 5 pixels (80 units) | *"You cannot touch pieces without saying J'adoube."* | handling |
| **Adjusted**: shifted farther, ending nearer the centre of its square | *"You cannot adjust pieces without saying J'adoube."* | handling |
| **Moved around**: shifted farther, ending as far from the centre as before | *"Do not move your pieces around."* | handling |
| **Displaced**: shifted farther, ending farther from the centre, still on its square | *"You may not displace pieces."* | displacing |
| **Pushed off its square**: between squares, onto another square or off the board | *"You may not displace pieces. Put your knight back on b1."* | displacing |
| **The moved piece** pushed off its square | *"You have already released your pawn on e4. Put it back on e4."* | displacing |

- In the first four cases the piece stays where it was put. A piece that is to be put back is then corrected at the arbiter's request: handling it is not ruled on until it stands on its square again. For a piece that is to be placed inside its square see *At the clock press*.
- **Handling** - touching, adjusting, moving around - is the lesser offence: a ladder of five (`ADJUSTED_WITHOUT_JADOUBE_GAME_LOST`; reason text *"{Side} loses the game by repeatedly handling pieces without saying J'adoube."*).
- **Displacing** a piece is unsporting; there is no reason to do it, and J'adoube would not have allowed it either, so the call does not mention J'adoube. A ladder of three of its own (`DISPLACED_PIECE_GAME_LOST`; reason text *"{Side} loses the game by repeatedly displacing pieces."*).
- The opponent reads *"Your opponent touched a piece without saying J'adoube."*, *"... adjusted a piece without saying J'adoube."*, *"... moved a piece around on its square."* or *"... displaced a piece."*
- A release that is ruled on at once in every game - an opponent's piece moved to another square - gets that ruling only. One release that also knocks a piece off is one call with both parts, each counted on its ladder.
- A displaced piece that ends over a line is, in addition, called at the clock press (see *At the clock press*). What the board shows at the clock press is ruled on as always.

### The ladders of free placement

Each ladder is separate, per player for the whole game. None has a setting on the start screen (the owner, 2026-12-21); the numbers can be set per game by the code that creates it, for tests (`GameSession.setPlacementLadderSteps`, `maxUnclearPlacements` in `createGame`).

| Ruling | Steps |
|---|---|
| A piece on its square, but not inside it, at the clock press | five |
| A piece between squares at the clock press | three |
| A piece touched, adjusted or moved around without J'adoube, after the move | five |
| A piece displaced, after the move | three |
| A piece knocked off | five |
| J'adoube in the opponent's time | three |

- **Five steps**: the call; the call; the call with *"The next time you will be warned."*; the call with *"Warning: the next time you lose the game."*; the loss of the game.
- **Three steps**: the call; the call with the warning; the loss of the game.
- With the warning the opponent reads in addition *"Your opponent has been warned: the next time loses them the game."*

### Positions the arbiter sets up

- **A new game and a rematch** start with every piece centred. A rematch keeps the option.
- **A reverted or restored position**: only the pieces that are put back are centred - one that was moved away, lies between squares, was taken off or was knocked off. A piece that is on its square of that position stays exactly where it lies, also off the centre and also over a line (`PlacementBoard.arrange`).
- **Restoring by hand**: a piece let go between squares is simply not yet on its square, and a piece whose foot is overlapped goes to the side and has to be put back like any other. So does a piece that was knocked off before and is still at the side: the position is not complete without it. There is no call and no step on a ladder; the position counts as restored when every piece is on the square where it belongs.
- **A page that is reloaded** is sent every piece where it lies, the unclear ones too. Inside the short pause for a call the player to move is sent the call again after the snapshot (`unclear_placement`), so the board stays locked until the clock restarts.

### Known gaps

- A piece from the side (a promoted piece) let go unclearly counts on no square and is bound to nothing; the call names no square for it.
- A pawn let go across a border of its promotion square is bound to nothing and no square is named; the promotion is accepted once it is finished.
- The board is made for the mouse. Playing by touch on a phone is not part of this.

---

## Two-Layer Evaluation at Clock Press

With free placement the arbiter first rules on the placement of the pieces (see *At the clock press* under *Free Placement of the Pieces and J'adoube*). The two layers below are reached only when every piece lies clearly and no bound piece stands on a square it is not bound to.

### Layer 1 -- Board-state comparison (legality)

- Compare the board position before the move to the board position after.
- Enumerate all legal moves, compute the resulting position for each, compare with the player's board state (`PositionComparator.findMatchingMoves`).
- If a match is found -> the move is identified.
- If no match -> illegal move.

### Layer 2 -- Action sequence (touch-move)

- If a touch-move obligation exists, the matched move must satisfy it.
- If not satisfied -> touch-move violation (not counted as illegal move).
- **The touch-move obligation is looked at first when no legal move matches**: if the piece that has to be moved stands where it was touched (or the piece that has to be captured was not taken), another piece was moved, and the ruling is a touch-move violation - the illegal move as such is not counted (see *Persistence across interventions*). Layer 1 decides "illegal move" only when no obligation exists or the touched piece itself was moved.

### Touch-move safety net (fail closed)

The touch-move obligation is chosen by ordered special rules (castling commitment, specific capture, first touch). A wrong choice would be silent: the move satisfies the wrong obligation and is accepted. So before a move is accepted, `FirstTouchInvariant` independently re-checks the FIDE 4.3 core from the raw action sequence: the first touched own piece that can move must be the moving piece (castling counts as a king move), and the first touched opponent piece that can be captured must be captured. The only exemption is the specified failed-castling case where the king has no legal move. Every special rule narrows this core but never overrides it.

- **Clock press / correct-time draw offer / latched final move:** if the arbiter accepted a move that breaks the core rule, the check throws. A latched final move (see the released-piece rule) is exempt from *later* touches, never from the touch that bound the player when the move was completed. The move is not recorded; the player gets the generic internal-error message and the server logs the violation. The game never continues on a move the arbiter cannot justify.
- **Auto-end:** a game-ending move that breaks the core rule is not auto-accepted; the clock press then hits the check above.

### Restore-target safety net (fail closed)

Every position the arbiter asks the player to restore must be the turn-start position, the position after one legal move (a released-piece commitment), or the king-first intermediate of a legal castling move. `RestoreTargetInvariant` checks this before the session acts on a violation response or enters the restoration state; anything else throws, so the game stops instead of continuing from a position the arbiter cannot justify.

### Released-piece check (FIDE 4.7)

- If the player has committed to a released-piece move set (see "Released-piece rule") and the final position is **not** in that set -> released-piece violation. Restoration target is the release position.

### Auto-end on game-ending moves

To match the experience of a real board, certain game-ending moves end the game **without waiting for the clock press**:

- **Triggers:** checkmate, stalemate, dead position, fivefold repetition, 75-move rule.
- After every non-cosmetic board event, if the current physical position matches a legal move and that move would result in a game-ending position, the move is accepted and the game is ended immediately.
- The auto-end path **must not have side effects** on the illegal-move counter -- only the clock-press path goes through the full arbiter pipeline.
- Released-piece violations and unsatisfied touch-move obligations still suppress auto-end (they go through the standard clock-press flow so the player gets the proper feedback).
- With free placement the game ends this way when the piece is let go in a **clear** placement. Nothing ends while a piece lies in an unclear placement, and not for a move that breaks a binding.

### After invalid evaluation

1. The arbiter explains the violation with a prominent message (red for errors, yellow for instructions).
2. The arbiter instructs the player to restore the position to the **required reference position** for the violation. The reference position is one of two cases:
   - **Start of turn** -- for illegal moves, touch-move violations, opponent-piece movement, position-change-after-restoration. The board returns to the position before the player's first event of this turn.
   - **Release position** -- for released-piece violations. The board returns to the position immediately after the player legally released a piece on a square; the player must then complete a legal move from the committed move set (typically just placing the rook for a castling commitment).
3. A **"Revert"** button is available -- restores the position automatically.
4. After restoration:
   - **Auto-resume mode (default):** the clock resumes immediately; the player just plays.
   - **Manual mode:** both players see _"Are you ready to continue?"_ with a **Ready to continue** button. Both must click before the clock restarts.

### Circles on the board

With a ruling on the move — the move shown with a clock press, or with a draw offer made before the clock is pressed — the arbiter points at the squares it speaks of, by circles drawn on **both** boards in the style of Lichess (a ring just inside the square's edge, over the piece). Only the clear cases are marked.

- **Green — the piece that must be moved or captured** (touch-move violation):
  - own piece: the first touched piece that can move — not the pieces touched after it, and not a piece touched before it that has no legal move;
  - opponent piece: the first touched opponent piece that can be captured;
  - an own piece together with the opponent piece it can capture: both;
  - king and rook touched for castling: both, where they stand once the board is as the ruling asks for — a king that was put on its castling square already is circled there (only the rook is still to be moved), not on the empty square it left.
- **Green as well — the move that was already made** (released-piece violation; one colour for everything that is owed): the start and the end square of the move that was completed with the release, when the piece came from a square of the board. Example: 1. e4, Black plays the knight from g8 to f6, puts it back, plays the pawn from e7 to e6 and presses the clock - g8 and f6 are circled. A promotion piece set down from the side, and a king released on its castling square (the rook is still to be moved), are not marked; a rook moved before the king is, on the rook's squares.
- **Blue — where a piece has to be placed** (free placement): the squares a piece is bound to after it was let go across a border. They are circled from the call that named them until the piece stands on one of them.
- **Red — the illegal move**: its start and end square, when the board shows exactly one move — one own piece that left its square and stands on another one while nothing else changed (a pawn may stand on the last rank as the piece it was promoted to), or a castling attempt (the king's start square and the square the king was put on). An illegal position with several displaced pieces, and the clock pressed without a move, are not marked. Neither are two pieces of the same kind that both moved although the board looks like one move (the knight from g1 put on g3, the one from b1 on g1): the server follows each piece through the board events and marks a move only when every other piece stands on its own square. What counts is what was done since the board was last set back by a restoration, so an illegal move — also an illegal castling — that is repeated in the same turn is marked again.

How long they stay:

- Green stays through the restoration, because the obligation does: until the move is accepted. An illegal move of the touched piece made meanwhile does not end it: its red circles are added, and the green one is there again after the restoration. A square has one circle — where the illegal move of the touched piece started, red covers green until the position is restored. Blue covers green, and red covers both. (A move of another piece after a restoration is a touch-move violation and leaves only the green circle.)
- Red stays while the illegal move is on the board: until the position is restored.
- The green circles of a move that was already made stay in the same way: the Revert puts that move on the board again, and they stay on its start and end square until the clock press accepts it.
- A new ruling on what was touched or released replaces the circles of the previous one. A press that is not ruled on (not the player's turn, a pause) and a press without a move leave them.
- The end of the game takes the circles off, whichever way it ends (resignation, flag fall, agreed draw, ...): nothing is owed any more. Only the illegal move that loses the game stays marked, in red, and alone.
- A rematch starts without circles. A page that reconnects is sent the current ones.

The server decides the circles (`GameSession.getBoardMarks`, from `ArbiterResponse.boardMarks`) and sends every change once to both players as `boardMarks`; the client only draws them (`ChessBoard.setMarks`).

### Touch-move violation vs. illegal move

- **Touch-move violation** -> no penalty, does not count toward the illegal move rule.
- **Released-piece violation** -> no penalty, does not count toward the illegal move rule.
- **Illegal move** -> penalty time is added to the **opponent's** clock; counts toward the illegal-move limit.

### Illegal-move counter and messaging

- The configured limit (start screen, default **2**) determines when an illegal move ends the game.
- The arbiter message reports the cumulative count and the consequence of the next illegal move, e.g.
  > _"This is your 1st illegal move. Your next illegal move will lose the game."_ (limit 2)
  >
  > _"This is your 3rd illegal move. Your 5th illegal move will lose the game."_ (limit 5)
- When the limit is reached, the message is _"You have made N illegal moves. You lose the game."_
- When the limit is **Unlimited**, the message stops at the count and never threatens game loss.
- The chess library phrases its reasons conditionally ("it would ..."), which fits a move that was only proposed. The player has made this move on the board, so the arbiter states what the move does:
  > _"Illegal move because it leaves the own king in check."_ (the move does not answer an existing check)
  >
  > _"Illegal move because it exposes the own king to check."_ (the move takes a shielding piece off the king's line)
- The reason is given when the board shows one move (or a castling attempt), read from what was done since the board was last set back by a restoration. An illegal move repeated after the Revert is therefore given its reason again, also when it loses the game; otherwise the message is the plain _"Illegal move."_

---

## Game Endings

### Automatic (after every valid move, in order)

1. **Checkmate** -> "White/Black won the game by checkmate."
2. **Stalemate** -> "The game is drawn by stalemate."
3. **Insufficient material** -> "The game is drawn by insufficient material. Neither player can checkmate." (Ashlar Chess `isInsufficientMaterial()`, a fast structural test -- FIDE 9.4 / 5.2.2).
4. **Fivefold repetition** -> "The game is drawn by fivefold repetition."
5. **75-move rule** -> "The game is drawn by the 75-move rule."

Beyond the result-panel description above, a move that immediately ends the game personalises the arbiter message box for each player -- replacing the generic _"Move accepted. Opponent's turn."_ / _"Your turn."_ the ending move would otherwise leave:

| Ending | Mover (played it) | Opponent |
|---|---|---|
| Checkmate | _"Your last move delivered checkmate."_ | _"You have been checkmated."_ |
| Stalemate | _"Your last move resulted in stalemate."_ | _"Your opponent's last move resulted in stalemate."_ |
| 75-move rule | _"Your last move led to 75 moves each without a capture or pawn move."_ | _"Your opponent's last move led to 75 moves each without a capture or pawn move."_ |
| Fivefold repetition | _"Your last move led to a fivefold repetition."_ | _"Your opponent's last move led to a fivefold repetition."_ |

Symmetric for both colours. The server tags the `gameEnded` message with the `mover` side (who made the final move) and the client selects each player's line. Insufficient-material draws and the non-move endings (resignation, flag fall, draw agreement, claims) keep their generic / own messages.

Threefold repetition and the 50-move rule are deliberately **not** in this list -- under FIDE 9.2 / 9.3 they are *claimable* by a player, not automatic. They appear under *Draw Claims* below. Fivefold and 75-move are the automatic counterparts (FIDE 9.6).

The full unwinnability search (`UnwinnableFullAnalyzer`, the deep CUA helpmate search) is **not** used in the in-game pipeline. Positions that are dead by exhaustive search but not by insufficient material continue, and the players resolve them via stalemate / fivefold / 75-move / claim -- consistent with the board's "evaluate at clock press" model.

### Resignation

- No confirmation. Resign is final.
- Adjudicated via `Adjudicator.adjudicateResignationQuick` (FIDE 5.1.2): a loss unless the opponent cannot checkmate by any series of legal moves, in which case it is a draw.
- **Draw message — personalised per player** (each player sees their own line). With «reason» being _"insufficient material to mate"_ (a material shortage) or _"no potential mate"_ (unwinnable despite sufficient material):
  - To the player who resigned: _"You resigned, but because your opponent has «reason», the game is a draw."_
  - To the opponent: _"Your opponent resigned, but because you have «reason», the game is a draw."_
- Loss message: _"{Side} resigns. {Opponent} wins the game."_

### Flag fall

- Adjudicated via `Adjudicator.adjudicateFlagfallQuick` (FIDE 6.9): the same draw exception as resignation.
- **Draw message — personalised per player**, with «reason» as above:
  - To the player who flagged: _"You flagged, but because your opponent has «reason», the game is a draw."_
  - To the opponent: _"Your opponent flagged, but because you have «reason», the game is a draw."_
- Loss message: _"{Side} loses on time. {Opponent} wins the game."_
- Final clock update is sent **before** the `gameEnded` message so the LCD shows `0:00`, not `0:01`.

### Illegal move game loss

- When the configured illegal-move limit is reached (default 2) -> game lost.

### Losses of free placement

The ladders of *Free Placement of the Pieces and J'adoube* end in the loss of the game:

- pressing the clock with a piece between squares, for the third time -> `UNCLEAR_PLACEMENT_GAME_LOST`;
- pressing the clock with a piece that is on its square but not inside it, for the fifth time -> `NOT_INSIDE_SQUARE_GAME_LOST`;
- touching, adjusting or moving a piece around without J'adoube, after the move is made, for the fifth time -> `ADJUSTED_WITHOUT_JADOUBE_GAME_LOST`;
- displacing a piece after the move is made, for the third time -> `DISPLACED_PIECE_GAME_LOST`;
- knocking a piece off the board, for the fifth time -> `KNOCKED_OFF_PIECE_GAME_LOST`;
- saying J'adoube in the opponent's time for the third time -> `JADOUBE_WRONG_TIME_GAME_LOST`.

---

## Draw Claims

### Threefold repetition / 50-move rule -- two variants each

The claim action itself is made through four top-level buttons:

- **Claim Threefold Position**
- **Claim Threefold Move**
- **Claim 50-Move Position**
- **Claim 50-Move Move**

Claim-on-board buttons commit immediately when pressed. For the two **Move** variants, pressing the button opens an inline SAN input for the claimed move with **Submit** and **Cancel** buttons.

#### "Claim on board"

- The current position already qualifies -> arbiter accepts.
- Otherwise rejected with a specific reason (e.g. _"Threefold repetition claim rejected. The position has not occurred three times."_).

#### "Claim with move"

The player enters a move in **SAN notation** in an inline panel. The server processes the claim in this fixed order:

1. **SAN validation first.** The supplied SAN is validated against the current position via Ashlar Chess's `LenientSanParser.parse(...)` -- the lenient pipeline, which accepts canonical SAN plus the library's defined tolerances (e.g. case slips, missing or spurious check/mate marks) as long as the input uniquely identifies one legal move. The move is **not performed** for validation -- the parser leaves the board unchanged. If the SAN cannot be resolved to a legal move:
   - Result: `invalidMove`. Message: _"The claim was not considered because the presented move «SAN» is not legal: «Ashlar Chess reason». You may make any legal move."_
   - The SAN-input panel closes; the player returns to normal move play.
   - No legal intended move was presented, so the claim is **not considered**. It does **not** consume the server-side once-per-turn allowance, does **not** trigger the incorrect-claim penalty, does **not** convert to a draw offer, and creates no `mustExecuteMove`.
2. **Cancel before submitting SAN.** If the player clicks **Cancel**, the player has retracted the started claim. Message: _"You retracted your draw claim. The claim was not considered, but it counts as your claim on this move."_ The SAN panel closes. There is no 9.5.3 penalty, no draw offer, and no `mustExecuteMove`, but the move's one claim is consumed; a further claim on the same move goes through the repeat-claim ladder.
3. **Feasibility short-circuit.** If the SAN is legal, ask Ashlar Chess whether **any** legal move from the current position could possibly satisfy the rule:
   - `board.canClaimThreefoldRepetitionRuleWithOwnMove()` for threefold,
   - `board.canClaimFiftyMoveRuleWithOwnMove()` for the 50-move rule.
   If neither -> reject the claim immediately, without performing the player's move. Message: _"Claim rejected, because no move from the current position can lead to a threefold repetition. Please play."_ (or the 50-move equivalent).
4. **Per-move check.** Otherwise, perform the move speculatively on the internal board, check the rule, and unperform -- the board state is restored regardless of outcome.

#### Outcomes (after both filters pass)

The player's SAN is echoed verbatim in the message so both players see exactly which move was claimed:

| Outcome | Claimer message | Opponent message | Game-end description |
|---|---|---|---|
| **Accepted** | _"Your claim was accepted after your move «SAN»."_ | _"Your opponent requested a draw for threefold repetition after the move «SAN»."_ (or 50-move variant) | _"The game is drawn by threefold repetition."_ (in the result panel -- short, no duplication of the long claim text) |
| **Rejected -- legal SAN but rule not satisfied** | _"Claim rejected, because there is no threefold repetition after the mentioned move «SAN». Please play."_ + `mustExecuteMove` | _"Your opponent claimed a draw by threefold repetition with the move «SAN», but the claim is not valid. It still counts as a draw offer. Do you accept the draw?"_ (arrives with the Accept/Reject panel via `drawOffered`) | (none -- game continues; the player must still play the specified move) |
| **Rejected -- short-circuit** (no move could satisfy) | _"Claim rejected, because no move from the current position can lead to a threefold repetition. Please play."_ | same as above | (none) |

The arbiter **never silently accepts an illegal SAN** -- the player learns from Ashlar Chess's exact reason.

When a with-move claim is rejected, the player must still make the specified move (FIDE 9.5); the clock restarts on them. If they then press the clock with the board in any other state, the arbiter responds _"The specified move, «SAN», was not executed. Please revert the position and play the specified move."_ together with a **Revert** button that restores the board to the start of the turn. The move is still owed after reverting -- the player reverts, plays the specified move, and presses the clock.

#### Procedurally wrong claims: three escalation ladders

Claims made at a procedurally wrong moment do **not** disable the claim buttons — the buttons stay enabled for the whole game (teaching philosophy: faults are allowed and the arbiter escalates). Three separate ladders exist, each **counted per player across the whole game — the count accumulates over different moves and never resets** (a warning, once given, stands). The non-game-ending steps inform the opponent **passively** via the info window below the clock (`opponentInfo`; face-to-face principle — no action required); only the game-ending step arrives in the standard arbiter window. With-move claim buttons skip the SAN prompt for all three (the claim is rejected regardless of any move). Should the arbiter consider such a claim after all, the page asks for the move.

**1. Wrong time — not having the move (FIDE 9.2/9.3; policy [A-003](docs/fide-deviations.md#a-003--wrong-time-draw-claim-escalation))**

| Press | Claimer (arbiter window) | Opponent |
|---|---|---|
| 1st | _"You cannot claim a draw when not having the move."_ | passive info: _"… claimed a draw while not having the move. The claim was not considered."_ |
| 2nd | same + _"Warning: your next draw claim when not having the move loses the game."_ | passive info: claimed again, not considered + warned |

Wording note: procedurally refused claims are **"not considered"** — only a claim that actually reached the rule machinery and was examined on the merits can be **"rejected"**. This applies to all three ladders (wrong time, after touch, repeat on the same move).
| 3rd | _"You have been warned … you lose the game."_ | arbiter window: _"… repeatedly requested to claim a draw while not having the move, and so has lost the game."_ |

Result type `WRONG_TIME_CLAIM_GAME_LOST`. Example across moves: Black claims while White is on move 10 (rejection), on move 12 (warning), on move 15 — Black loses.

**2. After touching a piece — same side of the move, before the clock press (FIDE 9.4; policy [A-005](docs/fide-deviations.md#a-005--claim-after-touch-escalation-fide-94))**

A player **loses the right to claim** once they have touched any piece on the current move — any event in the turn's action sequence (CLICK, DRAG_MOVE, DRAG_CAPTURE, REMOVE, RESTORE_*) counts. This covers in particular the window where the player has already made their move on the board but **not yet pressed the clock**. The ladder is EXACTLY as for wrong-time claims: rejection (_"You cannot claim a draw after touching or moving a piece on this move (FIDE 9.4). Claims must be made before any piece interaction."_), then + warning, then loss (`CLAIM_AFTER_TOUCH_GAME_LOST`) — accumulated across moves, opponent informed passively on the first two. These rejections never reach the claim machinery, so they consume no once-per-move allowance and trigger no 9.5.3 penalty. A piece taken from the side area and put down beside the board again is no touch: it is none of the position, and the server records nothing. Placed on a square it is.

**3. Repeat claim on the same move (FIDE 9.2/9.3 allow one claim per move; policy [A-004](docs/fide-deviations.md#a-004--repeat-claim-same-move-escalation))**

The first considered claim on a move is the legitimate one (an invalid-SAN submission does **not** consume it because no legal intended move was presented). A second claim on the same move is a violation and — since the legitimate claim was already used — carries the warning immediately: _"You cannot make more than one draw claim on your move. You are warned: the next draw claim on a move you have already claimed on loses the game."_ (opponent: passive info). The next repeat violation — on that move or any later one — loses the game (`REPEAT_CLAIM_GAME_LOST`). A legitimate single claim on a later move is never a violation.

#### Penalty for rejected claims (FIDE 9.5.3)

A claim that is **completed but incorrect** (rejected on-board, or rejected with-move) adds **2 minutes** to the opponent's clock. This applies to:

- **Rejected on-board**: position has not actually occurred 3 times / 50-move counter not at threshold.
- **Rejected with-move**: legal SAN, but the resulting position doesn't satisfy the rule.

It does **not** apply to:

- **Accepted** claims (the player was correct).
- **Invalid-SAN** attempts (no legal intended move was presented; the claim is not considered).
- **Touched-piece** rejections under 9.4 (the claim never reached the rule machinery).
- **Once-per-turn** rejections (the penalty already fired on the first rejected attempt).

Note: FIDE Appendix A.3 reduces this penalty to 1 minute in rapid play, but our system does not currently differentiate by time-control category — it always applies 2 minutes. Tracked as a documentation note rather than a deviation entry; revisit if rapid-mode UX deviates further.

#### Rejected claim becomes a draw offer (FIDE 9.5)

A rejected claim that came through the proper FIDE channel (claim-on-board, or claim-with-move with a legal SAN) is treated as a regular draw offer to the opponent:

- The session registers the offer via the standard `DrawOfferManager` correct-time path (no escalation penalty -- the player had the move).
- The opponent receives the standard **drawOffered** broadcast with Accept/Reject buttons. Touch-piece invalidation works as for any other correct-time draw offer.
- Cases that do **not** convert to a draw offer: `invalidMove` (no legal intended move was presented), retracted claims, pre-claim errors (game not in progress, not on move), and second-claim-on-same-move rejections.

### Draw offer (FIDE 9.1.2.1)

#### Correct-time offer

- Made **after the player has executed their move and before pressing the clock**.
- Travels to the opponent normally; the opponent gets an Accept/Reject panel.
- The offerer receives a bare acknowledgment (*"Draw offer sent."*) — **no reminder to press the clock**, per [P-003](docs/design-principles.md#p-003). If the offerer forgets to press the clock, their own time continues to run while the opponent considers the offer; that consequence is part of the rules and the board does not coach the offerer around it.

#### Wrong-time offers

- Made at any other moment (opponent's turn, or the player's own turn before they've made a move).
- Escalation is **counted per player PER MOVE** and never carries over to the next move (policy [A-001](docs/fide-deviations.md#a-001--draw-offer-abuse-threshold)): a wrong-time offer is only *semi*-illegal — per FIDE 9.1.2.1 the offer itself is valid, only the timing is admonishable — unlike the explicitly forbidden wrong-time *claims* (A-003), whose counts persist across moves.
  1. **First wrong-time offer of the move:** a REAL offer, forwarded to the opponent (Accept/Reject panel). The offerer's message is worded depending on whether they have the move:
     - If the offerer has the move (case A): _"...the draw offer should be made after making your move and before pressing the clock. Not following this procedure could lead to a warning. The offer still counts as a draw offer."_
     - If not on move (case B): _"...the draw offer should be made on your own turn. Not following this procedure could lead to a warning. The offer still counts as a draw offer."_
  2. **Second on the same move:** **not considered** — NOT forwarded (the opponent already had the first one). Offerer: _"You are again offering a draw at the wrong time. This offer was not considered. Warning: your next draw offer on this move loses the game."_ The opponent sees it passively (info window below the clock): offered again, not considered, warned.
  3. **Third on the same move:** game lost (`WRONG_TIME_OFFER_GAME_LOST`), with personalised messages via `gameEnded` — offerer: _"You have been warned that you will lose the game when you offer a draw again on this move. As you have offered again, you lose the game."_; opponent: _"Your opponent has, despite the warnings, repeatedly offered a draw at the wrong time, and so has lost the game."_

#### Repeated offers

Independently of wrong-time tracking, **repeated offers on the same draw** escalate:

1. **Repeat 1 (info):** _"You cannot repeat the draw offer on the same move."_
2. **Repeat 2 (warning):** _"You cannot repeat the draw offer. The next repeated draw offer will lose the game."_
3. **Repeat 3:** game lost.

#### Loss of right to accept

The opponent loses the right to accept the offer when they "do something equivalent to a move" -- but the trigger depends on how the offer was made:

- **Offer made at the correct time** -> opponent's **first piece touch** invalidates the offer (FIDE 9.1.2.1).
- **Offer made at the wrong time** -> invalidation only when the opponent has **legally released a piece** (i.e. completed the released-piece commitment) -- merely touching pieces while deciding their move shouldn't penalise them, since they were already mid-thinking when the offer arrived.

When the trigger fires, the **recipient's** Accept/Reject panel is removed and replaced with a single message stating why the offer is no longer valid:

- Correct-time path: *"The draw offer is no longer valid because you touched a piece."*
- Wrong-time path: *"The draw offer is no longer valid because you made the move."*

The offerer currently receives no separate notification of invalidation -- their UI has no element waiting on the response, and surfacing the invalidation to them would also flirt with [P-003](docs/design-principles.md#p-003) territory. Whether the offerer should be told ("your offer was declined by your opponent's piece touch") is an open UX question; not changing today.

#### Offer-with-invalid-move

If the player offers a draw together with a clock-press but their move is invalid (illegal, touch-move, released-piece), the draw offer is **silently dropped**. It does not count as a repeated offer.

Only this new offer is dropped. An offer that is already pending stays: the opponent's is not the player's to cancel, and an earlier one of their own is on the opponent's screen and cannot be withdrawn (FIDE 9.1.2.1).

#### Counter offer

An offer made while the opponent's offer **can still be accepted** is the acceptance of that offer: the game is drawn by agreement, with the usual personalised messages (the player who pressed second "accepted"). This covers both players pressing *Offer draw* at about the same time, and a rejected draw claim (which counts as an offer, FIDE 9.5) made while the opponent's offer is on the table. Policy [A-009](docs/fide-deviations.md#a-009--counter-offer-and-who-may-answer-a-draw-offer).

If the opponent's offer can **no longer** be accepted (the player touched a piece or made the move, see *Loss of right to accept*), the new offer takes its place, and the panel that still showed the old offer is closed on the new offerer's side (`drawOfferExpired`).

The same holds while the arbiter has stopped the clocks (a restoration, the pause after a wrong clock press): a draw can be agreed at any time, by *Accept* and equally by an answering offer; only an offer with nothing to answer is not considered during a pause.

#### When a draw can be agreed (FIDE 5.2.3)

A game is drawn upon agreement *"provided both players have made at least one move"*. A move made on the board counts although its clock press is still outstanding - that is exactly the moment at which an offer is to be made (9.1.2.1). In practice: White's first move with an offer is too early (Black has not moved); Black's first move with an offer is not.

**An offer made before that is not valid, and the arbiter says so at once to both players.** It is not passed on: the opponent gets no Accept/Reject panel for an offer that could not be accepted, and nothing stays on the table.

- Offerer (arbiter window): _"The draw offer is not valid: a draw can be agreed only after both players have made at least one move (FIDE 5.2.3)."_
- Opponent (info window below the clock, no action required): _"Your opponent offered a draw. The offer is not valid: a draw can be agreed only after both players have made at least one move (FIDE 5.2.3)."_
- This holds for every way of offering: on the own move without a move, with the move before the clock press, and while the opponent has the move. A move shown with the offer is not affected - it is completed with the clock press as usual. An offer shown with an **invalid** move is ruled on as that move (see *Offer-with-invalid-move*).
- **Counting:** early offers are counted on the same ladder as the wrong-time offers, per player and per move. The second early offer on the same move is not considered and brings the warning (_"You are again offering a draw before both players have made a move. This offer was not considered. Warning: your next draw offer on this move loses the game."_; the opponent is informed passively), the third loses the game (`WRONG_TIME_OFFER_GAME_LOST`). The count starts again with the next move.
- **A rejected draw claim** counts as a draw offer (FIDE 9.5) only once a draw can be agreed. Before that the claim is examined and rejected as usual (two minutes for the opponent, the one claim of the move is used, a move named with the claim must be played), but it is no offer: the claimer's message ends with _"It does not count as a draw offer: a draw can be agreed only after both players have made at least one move (FIDE 5.2.3)."_, and the opponent reads the same in the info window instead of being asked to accept.

*Accept* and an answering offer keep their own check of the rule and would be refused with *"A draw can be agreed only after both players have made at least one move (FIDE 5.2.3)."* - a safeguard only, since no offer is on the table before both players have moved.

#### The game record of an agreed draw

The move the offering player made on the board before offering belongs to the game, whether or not the clock was pressed before the opponent accepted: it is performed when the draw is agreed, so the record ends with it. After a rejected draw claim this is the move the claimer owes (and has put on the board) - never a different one. The PGN export ends with the result of the game (`1-0`, `0-1`, `1/2-1/2`) once it is decided, and with `*` while it runs.

#### Accepting or rejecting

Both outcomes are **personalised per player** so it is always clear who did what:

- **Accepted** -> the result panel keeps `½-½` and _"The game is drawn by agreement."_ (the canonical result). On top, the arbiter message names the actor: _"You accepted the draw offer."_ to the accepter, _"Your opponent accepted the draw offer."_ to the offerer.
- **Rejected** (the game continues) -> _"You rejected the draw offer."_ to the rejecter, _"Your opponent rejected the draw offer."_ to the offerer.

Only the player the offer was made to can answer it. A reject or accept from the offering player -- possible only through a button pressed at the same instant or a modified client -- changes nothing: _"You cannot reject your own draw offer."_ / _"You cannot accept your own draw offer."_

---

## Mid-Play Interventions

These are checked during play (not only at clock press):

| Intervention | Trigger | Behaviour |
|---|---|---|
| **Opponent-piece drag (square -> square)** | Player drags an opponent piece from one square to another (DRAG_MOVE / DRAG_CAPTURE) | Arbiter intervenes immediately with a "you may only move your own pieces" message + restoration. |
| **Opponent-piece removal** | Player drags an opponent piece off the board | **No intervention.** The board observes silently; this is the first step of a capture-by-removal sequence. The square is added to `removedSquaresThisTurn` so it can be restored from the side area later if the player changes their mind. |
| **Released-piece commitment violation** | Player has committed a release and a subsequent manipulation moves them off all positions consistent with the committed move set | Restore to release position. |
| **Position change after restoration** | After a "Revert" or manual restoration, the player makes a board change that drifts away from the agreed restored position before resuming | Arbiter intervenes; restoration is repeated. |

---

## Restoration Flow

1. Player commits a violation (illegal, touch-move, released-piece).
2. The arbiter shows a red error message explaining what happened.
3. The arbiter instructs the player to restore the position.
4. **"Revert"** button -- clicking sends the original (or release-) position to the client which restores it automatically. The opponent is told the restoration happened. With free placement only the pieces that are put back are centred; every other piece stays where it lies (see *Positions the arbiter sets up*).
5. Once the physical board matches the target restoration position:
   - **Auto-resume mode:** clock resumes immediately. The arbiter shows _"Position restored. Continue."_
   - **Manual mode:** _"Position restored. Are you ready to continue?"_ with a **Ready to continue** button. Both players must click before the clock restarts. The clock stays paused (PAUSE overlay) until both have confirmed.

---

## Opponent Disconnect

- When one side's WebSocket closes, the remaining player is told _"Your opponent disconnected."_
- Any in-flight opponent-drag visualisations are dropped on the surviving side.
- The game state is preserved server-side; reconnection (future) would resume from where it stopped.

---

## Internal Errors & Developer Console

User-visible messages must never leak technical detail (exception class names, stack traces, JVM jargon). The server distinguishes two error categories:

### Intentional user errors
Expected outcomes routed through `sendError(conn, message)` -- game not found, game is full, "you are not in a game", unknown message type, invalid FEN. The player sees the direct text, since it's actionable.

### Unexpected exceptions
Anything that escapes a handler (the catch-all in `onMessage`, the clock-tick swallow, etc.) goes through `sendInternalError(conn, e, context)`:

- **Server side:** the full stack trace is logged to stderr.
- **Wire:** the `error` message carries two fields:
  - `message` -- a friendly generic line: _"We are sorry -- the arbiter lost his concentration for a moment and could not handle the situation. Please try again."_
  - `devDetail` -- `"<context>: <exception class + message>"`, for diagnostics.

### Developer console (frontend)

A small `#devConsole` panel pinned to the bottom of the viewport. Hidden by default; appears the first time a `devDetail` arrives and stays. Distinct from the arbiter panel: dim background, monospace, timestamped. Has **clear** and **hide/show** controls.

The error-message handler renders the friendly line in the arbiter panel and routes any `devDetail` exclusively to the developer console. Technical text never enters the user-visible UI.

---

## Capture-by-Removal

> **Important rule (not yet enforced as an immediate intervention):** the **king cannot be captured**. If the player drags the **opponent's king** off the board at any moment, the arbiter must intervene **immediately** with:
>
> > _"You are not allowed to remove the opponent's king from the board. Please restore."_
>
> Today, the king-removal case falls through to the generic illegal-move flow at clock press because the immediate-intervention check is not yet implemented. This is a known gap; see **Spec-driven implementation follow-ups** below.

The board allows the **physical capture sequence**: lift the opponent piece off the board, then move your own piece onto the now-empty square. Both events are observed silently during play -- there is no mid-play intervention. At clock press the position is evaluated as usual:

- The resulting position equals the position after the legal capture move -> accepted as a normal capture (the same outcome as a single DRAG_CAPTURE).
- The position does not match any legal move -> standard illegal-move flow (restoration, counter increment, penalty).

This complements the existing capture path where the player drags their own piece onto the opponent's square (DRAG_CAPTURE auto-displaces the opponent piece).

**En passant** uses the same physical sequence: lift the opponent pawn off the board, then move the capturing pawn diagonally onto the now-empty target square (the en passant square, which is empty in any case).

### Side note -- piece-displacement detection (deferred)

The current rule allows the player to remove an opponent piece without subsequently moving onto its square. The position at clock press will then not match any legal move and the standard illegal-move flow fires -- but the message wording is generic (it does not specifically point out that an opponent piece was removed without a corresponding capture). A future refinement should:

- Detect "piece displacement" -- opponent pieces removed during the turn that are not consistent with a single legal move from the starting position.
- Surface a more specific message ("You removed the {piece} on {square} but did not capture it. Please restore.").

Tracked in **Spec-driven implementation follow-ups** below.

---

## WebSocket Protocol

### Inbound (client -> server)

`createGame`, `joinGame`, `boardEvent` (incl. cosmetic `DRAG_START` / `DRAG_HOVER`), `clockPress`, `opponentClockPressed` (the player pressed the OPPONENT's lever — see *Wrong clock press*), `offerDraw`, `acceptDraw`, `rejectDraw`, `claimDraw`, `cancelDrawClaim`, `resign`, `claimVictory` (see *Abandonment*), `rematchOffer`, `requestPgn`, `restorePosition`, `readyToContinue`, `jadoube` (the J'adoube button).

With free placement: `createGame` carries `freePlacement` (a message without it creates a game with centred pieces; the page sends `true` unless the address has `free=false`) (`maxUnclearPlacements` - 1 to 10, or -1 for unlimited - is still read by the server, for tests: the page sends it only when the address carries `maxUnclear`, and the start screen never puts it there). The page sends a `boardEvent` of type `RELEASE` with the number of the piece and where it was let go (`id`, `x`, `y` in units; `fromSide` with the piece for one that comes from the side), and `DRAG_START` with the number of the piece.

### Outbound (server -> client)

`gameCreated`, `gameJoined`, `gameStarted`, `move_accepted`, `opponentMoved` (with full board state), `boardUpdate`, `clockUpdate` (white time, black time, side currently running), `opponentBoardEvent` (for real-time mirroring), `illegal_move`, `touch_move_violation`, `released_piece_violation`, `incomplete_move`, `illegal_move_game_lost`, `revert_opponent_piece`, `revert_restoration`, `position_change`, `restoreRequired`, `positionRestored`, `waitingForReady`, `waitingForOpponentReady`, `gameResumed`, `drawOffered`, `drawOfferInvalidated`, `drawOfferExpired` (to a player whose own offer replaced an outdated offer of the opponent: close the panel), `drawRejected`, `drawAcceptRejected`, `wrongTimeDrawOffer`, `repeatedDrawOffer`, `drawClaimResult` (incl. `invalidMove` / `mustExecuteMove` / `wrongTime` / `repeatClaim` — the latter two mark procedural rejections after which the client keeps the claim buttons enabled, see A-003/A-004 in `docs/fide-deviations.md`), `drawClaimOpponent` (per-player split: opponent-side notification of the claim event; NOT sent when a rejected claim converts to a draw offer — then `drawOffered` carries the claim-specific message instead), `opponentInfo` (PASSIVE opponent notification — face-to-face principle: things the opponent would see happen at a real board but must not act on, e.g. a wrong-time draw claim, an illegal/touch/released-piece intervention against the player on move, or its warning; rendered in the info window below the clock, never in the arbiter message window), `gameEnded`, `rematchOfferSent` / `rematchOffered` / `rematchStarted` (see *Rematch* below), `pgn`, `error` (with optional `devDetail` for unexpected exceptions), `opponentDisconnected` (with `abandonInMs` — the client shows a countdown plus the Claim-victory button), `opponentReconnected` (clears the countdown), `sessionReplaced` (to a window whose seat was taken over by another window of the same player, see *One connection per seat*), `clockRestarted` (the pause after a wrong clock press is over; only the arbiter message changes, with `style: "error"` when it repeats the warning), `boardMarks` (`marks`: list of `{square, color}` with `color` `green`, `red` or `blue`; the complete set of circles on the board, an empty list removes them — see *Circles on the board*), `clockPressHeard` (no content; a lever that was up was pressed down, sent to both players before everything else the press causes — see *Sounds*).

With free placement: every message that carries a board also carries `placements` (a list of `{id, piece, x, y}`, the piece drawn on top last) and `placementRadius`. `placementsSync` (where every piece lies; sent when the server did not take a release, after an adjustment that was undone, and to both pages when a release took another piece off the board because their feet overlapped), `placementNotice` (the instruction for an opponent's piece set down between squares; an empty message ends it), `unclear_placement` / `unclear_placement_game_lost` (every call of free placement that pauses the game: a piece between squares, a piece not inside its square, a piece handled without J'adoube after the move, a piece knocked off), `jadoube` (`armed`, `by` while it is said, and `message` when it was just said; the answer to every press of the button and part of every resync), `jadoubeWrongTime` (the ladder for J'adoube in the opponent's time), `jadoubePaused` (the answer to J'adoube in a pause), `adjustmentUndone`. The mirrored `RELEASE` in `opponentBoardEvent` carries `x`, `y`, `capturedId` and, for an adjustment, `adjusted`.

#### Guards on what a connection may do

- **One game per connection.** A `createGame` from a connection that still waits alone in a room gives that room up (the old code is then *not found*); from a connection that sits in a running game it is refused (*"You are already playing a game."*). Without this one connection could take every room up to `OTB_MAX_GAMES`, each parked until it expires.
- **A resignation needs a running game.** `resign` before an opponent has joined is refused (*"The game has not started."*); the creator leaves a waiting room with `abort`. A room can be joined only while its session still waits for players, and a session is started once.
- **A turn records at most 500 board events** (`GameSession.MAX_BOARD_EVENTS_PER_TURN`). The arbiter weighs every event of a turn again when ruling, so the cost of a ruling grows with the square of the turn's length; no hand comes near that number. A further event is not recorded and not forwarded, the sender is told *"Too many piece movements in one move. Further movements are not recorded."*, and it counts against the connection's violation budget. The clock press is still ruled on from what was recorded and the position on the board; the next turn starts at zero.

#### Abandonment (player leaves the game)

When a socket drops during a RUNNING game and the player does not resume, two timers run (both from the moment of disconnect):

1. **`OTB_DISCONNECT_GRACE_MS`** (default 12 s): the opponent is informed — `opponentDisconnected` with `abandonInMs`. The client shows a live **countdown** (*"Your opponent has disconnected. The game will be ended in «N»s."*) and a **Claim victory** button.
2. **`OTB_ABANDON_MS`** (default 60 s): the game is **adjudicated as abandoned**, as chess servers do — the leaver loses (`gameEnded`, type `ABANDONMENT`, *"«Side» left the game. «Side» wins the game."*), **unless** the remaining player could not checkmate by any series of legal moves (same helpmate adjudication as resignation/flag fall, FIDE 5.1.2-style), in which case it is a **draw** with the insufficient-material / no-potential-mate reason. A resume within the window defuses both timers (the opponent then receives `opponentReconnected`, clearing the countdown); a game already decided meanwhile (e.g. the leaver's flag fell first) is left as it ended.

**Absent when the game starts**: a creator whose socket dropped while waiting for the opponent can still be joined - the game starts, and the creator can resume it. Their absence then counts **from the start of the game**, not from the drop: the joiner gets the notice after the grace and the abandonment is adjudicated after the full window. (Timers of a drop that preceded the game are void: they could end the game seconds after its start, or - once spent - never.)

**Reconnecting while the opponent is away**: the reconnecting player's own countdown is cleared by the reconnect, so the server sends `opponentDisconnected` again after `resync`, with the time that is left. Inside the grace nothing is sent (the pending notice reaches the new socket); during an arbiter pause the player's own prompt (Revert, Ready) keeps the window.

**Claim victory** (`claimVictory`): the remaining player may end the game immediately instead of waiting out the countdown — the SAME adjudication is applied at once (so it may also resolve as a draw). The server accepts the claim only when the opponent's seat has been disconnected for at least the grace period and has not resumed; otherwise the claim is rejected with an error.

**Returning to a finished game**: a `resume` into an ENDED game gives no seat back - the connection is not attached to the room, the opponent is told nothing, and whatever it sends is answered with *"You are not in a game."* (so no rematch from it). Instead of the former refusal it is answered with `resumeEnded`: the game code, the player's colour, the board as it stood at the end, the final clock times, the time control, and under `result` the same announcement both players got with `gameEnded`. The page shows the board, the times and the result panel, the arbiter's sentence for the ending where there is one (*"You left the game and lose."*, *"You have been checkmated."*) and else *"This game has already ended."*, with every control disabled and a **Back to lobby** button. This serves the player who reloads the page after the game (before, the joiner's page came back with an empty board and the creator's page created a new game) and the leaver of an adjudicated game, whose closed tab never received `gameEnded`. The page marks the stored seat as ended, which takes the game off the start screen's "Return to game". A wrong token still gets `resumeFailed`; so does a game that the server has removed (30 minutes after the end, once both players are gone). Reconnects into RUNNING games are unaffected.

**One connection per seat**: a `resume` attaches the new socket to the seat. If the previous socket of that seat is still open - the same player opened the game in a second window - it leaves the game: it receives `sessionReplaced` (*"This game is now open in another window. This window no longer takes part."*), the client freezes that window (board and every button disabled, no automatic reconnect; the stored seat stays, it belongs to the other window), and the server answers anything it still sends with *"You are not in a game."* The window opened last holds the seat. No game action is accepted from a connection that holds no seat, and a draw offer can be accepted or rejected only by the player it was made to - never for "no side".

#### Rematch (Lichess-style)

After a game has ENDED normally (any result — not an aborted challenge), both result panels show a **Rematch** button. `rematchOffer` from one player marks the offer on the room and acks the offerer (`rematchOfferSent` — button frozen as "Rematch offered"); the opponent receives `rematchOffered` and their button starts **blinking**. When the opponent presses their button too (the same `rematchOffer` message — the server resolves offer-then-accept, race-safe per room), the rematch starts: `rematchStarted` goes to each player with their NEW side, their existing reconnect token, board, `havingMove`, and `timeControlLabel`. The token follows its player across the colour swap, so losing that message during a connection drop does not prevent resuming the new game. `resync` includes the current side and token; the client saves that identity and restores the active game UI. The rematch reuses the room and game id: **same time control and settings, same starting position (original FEN for custom games), colours swapped**. It counts as a new game in the usage log (create + join). A `rematchOffer` before the game has ended is rejected with an error. **No rematch after an abandonment**: the opponent is gone, so the client hides the Rematch button for `ABANDONMENT` endings and the server refuses such offers ("A rematch is not available - your opponent left the game.").

For `move_accepted`, the `move` block carries `from`, `to`, `piece`. **Castling moves** additionally carry `castling: KING_SIDE | QUEEN_SIDE`; their `from`/`to` are resolved to the king's actual squares (the `MoveSpecification` from/to of a castling move are `Square.NONE`, which would otherwise crash on `getName()`).

For `gameJoined` and `gameStarted`, a `havingMove` field carries the side to move at game start (necessary for custom-FEN games where Black may be to move first).

For `gameCreated`, `gameJoined`, and `resync`, a `timeControlLabel` field carries the server-rendered display label of the game's time control with its FIDE discipline, e.g. `5+3 • Blitz` (FIDE Appendices A/B: initial time + 60× increment — blitz ≤ 10 min, rapid < 60 min, classical otherwise). The client shows it verbatim below the clock.

### Severity / `style` field

The `style` field on outbound messages drives the colour of the arbiter panel: `error` (red), `warning` (yellow), `info` (default), `success` (green). Messages that carry a `style` field today:

- All arbiter response broadcasts (`illegal_move`, `touch_move_violation`, `released_piece_violation`, `incomplete_move`, `illegal_move_game_lost`, `position_change`, `move_accepted`).
- The opponent-side broadcast for the same events (carrying the opponent-rendered text).

Messages without a `style` field are interpreted by the client at default (info) severity. The typed `MessageKey` infrastructure (slice 1) carries `MessageSeverity` per key so the server's `style` value is derived rather than hard-coded.

---

## Architecture

- **Separate Maven project** (`otb-chess`) depending on **ashlar-chess** (the version is set in `pom.xml`).
- **All business logic in Java.** Frontend is thin presentation only.
- **Java built-in `HttpServer`** on port **8080** for static files.
- **Java-WebSocket library** on port **8081** for two-player real-time communication.
- **Gson** for JSON serialization.
- The server is single-process; sessions are kept in memory and identified by the 8-character game code.

### Centralised messages (slice 1: arbiter + opponent)

User-visible rule messages flow through a typed message infrastructure rather than freeform string literals scattered across the code:

- `MessageKey` -- type-safe enum of message keys; each constant carries its property key and `MessageSeverity` (INFO / WARNING / ERROR / SUCCESS).
- `MessageSeverity` -- colour/severity contract used by the frontend.
- `Messages.get(key, args...)` -- single English `messages.properties` loaded explicitly as UTF-8; fail-loud on missing keys.
- `ArbiterResponse` carries structured records (`IllegalMoveDetail`, `ReleasedPieceContext`, `ReleasedPieceCastlingContext`) and renders both player-facing and opponent-facing messages from the same data -- no string surgery.
- The `CUSTOM_INFO` / `CUSTOM_WARNING` / `CUSTOM_ERROR` keys are transitional escape hatches for messages not yet migrated; severity is preserved.
- `IllegalMoveReasons.asStatement(reason)` -- the chess library's illegal-move reasons restated for a move that has been played, from `messages/illegal-move-reasons.properties`. Each entry pairs the library's text with the arbiter's wording; an unpaired entry fails at startup, and a reason without an entry is passed through unchanged. New library reasons are added to the file, not to the arbiter.

Slice 1 covers all arbiter messages (touch-move, released-piece, illegal-move, position-change). Game-flow / draw-offer / draw-claim messages are still inline literals -- slated for a follow-up slice.

### Three planned modes (future)

1. **Practice board** -- immediate, helpful feedback. Educational.
2. **Tournament board with arbiter** -- current mode; evaluation at clock press.
3. **Tournament board without arbiter** -- player must claim illegal moves; touch-move self-enforced.

---

## Key Implementation Classes

| Class | Responsibility |
|---|---|
| `PositionComparator` | Enumerates legal moves, compares resulting positions with the player's board state. |
| `TouchMoveEvaluator` | Scans action sequence for the first touch-move obligation; recognises failed castling attempts where the king has no legal moves (via `CastlingAttemptDetector`); detects the king-then-rook combined touch (FIDE 4.4.a) and emits a `CASTLING` obligation when castling on the touched rook's side is legal. |
| `CastlingAttemptDetector` | Shared helper that recognises a king-then-rook drag pattern; used by `TouchMoveEvaluator` and `ArbiterEngine`. |
| `IllegalMoveReasons` | Restates the chess library's illegal-move reasons as statements about the move played; pairs live in `messages/illegal-move-reasons.properties`. |
| `RestoreTargetInvariant` | Fail-closed safety net: every restore target must be the turn start, one legal move from it, or a legal castling intermediate; otherwise it throws. |
| `FirstTouchInvariant` | Fail-closed safety net: independently re-checks that an accepted move honours the first binding touch (FIDE 4.3) and throws if not, so an evaluator bug stops the move instead of recording it. |
| `ArbiterEngine` | Two-layer evaluation: position comparison + touch-move + released-piece + castling-attempt explanation. Builds structured `IllegalMoveDetail` / `ReleasedPieceContext` records used by typed message rendering. |
| `IllegalMoveTracker` | Tracks illegal-move count per side; configurable limit (1-10 or unlimited, default 2). |
| `MidPlayValidator` | Validates opponent-piece movement and piece-restoration during play. Allows opponent-piece **removal** (capture-by-removal); blocks opponent-piece drag-on-board. |
| `DrawOfferManager` | Draw-offer lifecycle: correct-time, wrong-time A/B, repeat counter, wrong-time counter, escalating penalties (info -> warning -> game lost). |
| `DrawClaimManager` | Threefold and 50-move claims. Validates SAN first (Ashlar Chess `LenientSanParser`), then short-circuits via `canClaim...WithOwnMove()`, then performs/checks. Returns per-player + opponent + game-end messages. |
| `GameSession` | Central orchestrator: board, clock, arbiter, draw, resign, ready-to-continue, restoration state machine, must-execute-move, **per-turn claim ledger** (FIDE 9.2/9.3 once-per-turn limit), rejected-claim -> draw-offer conversion. |
| `ClockManager` | Time control with increment, nanoTime precision. |
| `PlacementMeasure` | Free placement: the measure in whole units - clear, unclear with the squares the inner circle lies on, off the board. Mirrored by `static/js/placement.js`. |
| `PlacementBoard` | Free placement: where every piece lies and which square it counts on; turns each release into a board event; the adjustment with J'adoube; the pieces of a restored position. |
| `GameRoom` | Two WebSocket connections + the session; routes messages by side. |
| `GameWebSocketServer` | WebSocket server handling all message types. `sendInternalError` routes friendly text to the user and `devDetail` to the developer console. |
| `MessageConverter` | JSON to/from domain types (`BitboardPosition`, `BoardEvent`). |
| `MessageKey` / `MessageSeverity` / `Messages` | Typed message infrastructure (slice 1: arbiter + opponent); UTF-8 properties + `MessageFormat`. |

---

## Test Coverage

The canonical test count and per-class breakdown are in `src/test/java/...`; that source is the authority and exact numbers will drift faster than the spec is updated. The test layout is:

- `TestPositionComparator` / `...EdgeCases` -- basic move types, multi-piece moves, missing-piece and castling variants.
- `TestTouchMoveEvaluator` -- touch-move scanning, castling-attempt detection, obligation satisfaction, failed-castling-without-legal-king-moves, king-then-rook combined touch (FIDE 4.4.a) including order-sensitivity, side-selection from touched rook, and illegal-side fall-back.
- `TestArbiterEngine` / `...EdgeCases` -- two-layer evaluation, all response types, released-piece (castling, back-to-origin, first-release-wins, castling-specific message, rook-on-wrong-square), illegal-move count messaging, illegal-castling reason and king obligation, fumbling, counter tracking.
- `TestGameSession` -- end-to-end game flow, checkmate, draw claims (both variants and all outcomes), resignation, custom-FEN starting position, capture-by-removal, threefold/50-move short-circuits, SAN-validation-before-short-circuit ordering, accepted-claim per-player messages + short game-end description, second-claim-on-same-move rejection, rejected-claim registers draw offer, invalid-SAN claims are not considered and do not consume the server-side claim allowance.
- `TestGameSessionFlow` -- ready-to-continue, illegal-then-valid, touch-move persistence, released-piece restoration, touch-move-after-restoration.
- `TestPlacementMeasure` / `TestPlacementBoard` -- free placement: the measure (shared sample points, the rim), the events of each release, the adjustment, a restored position.
- `TestUnclearBinding` / `TestUnclearBindingRulings` / `TestJadoube` / `TestFreePlacementServer` -- the binding, the two calls at the clock press and their ladder, J'adoube and its two ladders, the messages on the wire.
- `TestMessageConverter` -- round-trip serialization, edge cases.
- `TestGameWebSocketServer` -- typed `ArbiterResponse` rendering, opponent-message-not-derived-from-player-prose regression test.

---

## Known Regression Prevention

Each row names a verification path: an automated test (where applicable) or a manual check. Frontend-only or wire-shape issues are flagged "manual" because there is no headless browser harness today.

| Bug | Root cause | Verification |
|---|---|---|
| Board flip loses pieces | `buildBoard()` replaced state before saving | Manual (frontend) |
| Second player can't see moves | Lobby created the game on a separate WebSocket | Manual (frontend flow fix) |
| `NONE`-to-`NONE` update error | Old `StaticPosition.createChangedPosition` rejected no-op updates; the post-Ashlar `BitboardPositions` overlay applies them harmlessly | Automated -- `TestMessageConverter.testRoundTripPositionWithManyEmptySquares` |
| Touch-move not recognising castling | Castling `fromSquare` is `NONE` | Automated -- `TestTouchMoveEvaluator.testCastlingSatisfiesKingTouchObligation` |
| Failed castling double-punishment | Released-piece rule fired on king release in addition to failed-castling | Automated -- `TestArbiterEngine.testFailedAdjacentCastlingAttemptWithNoKingMovesDoesNotBindRook` |
| Castling broadcast crash with `NonePointerException` | `MoveSpecification.from/toSquare` are `Square.NONE` for castling; `Square.NONE.getName()` throws | Manual -- safeguarded by `CastlingUtility.isCastlingMove` branch in `sendArbiterResponse` |
| Flag-fall LCD shows `0:01` | Final `clockUpdate` was sent after `gameEnded` | Manual |
| Auto-end incremented illegal-move counter | `evaluateForAutoEnd` was reusing `evaluateClockPress` | Automated -- `TestGameSessionFlow` (released-piece interaction tests) |
| Invalid SAN in a claim leaked parser wording or trapped the player in the SAN panel | Draw claim manager strips parser internals; client closes the SAN panel because no legal intended move was presented and the claim is not considered | Automated -- `TestDrawClaimManager.testInvalidClaimMoveMessageHidesParserInternals`, `TestGameSession.testInvalidSanClaimIsNotConsideredAndDoesNotLockClaimsForThisTurn`, focused claims e2e |
| Misleading "put the king back" on castling-released-piece | Generic released-piece message used regardless of castling commitment | Automated -- `TestArbiterEngine.testReleasedPieceViolationCastlingRookMovedToWrongSquare` |
| Asymmetric clock-press latency on opening | `isDeadPositionFull()` (deep CUA) ran on every legal-completing event and clock press | Automated -- replaced with `isInsufficientMaterial()`; visible speed-up in `TestGameSession` |
| Opponent claim message derived from player text | `formatOpponentIllegalMove` did `String.replace`-based pronoun rewriting on already-rendered prose | Automated -- `TestGameWebSocketServer.testOpponentIllegalMoveMessageUsesOpponentReasonNotPlayerMessage` |
| Claim-accepted text duplicated under result panel | `GameResult.description` reused the long claim-accepted text | Automated -- `TestGameSession.testAcceptedClaimCarriesShortGameEndDescriptionAndPerPlayerMessages` |
| Second draw claim on same move silently allowed | No per-turn ledger | Automated -- `TestGameSession.testSecondClaimOnSameMoveIsRejected` |
| Rejected claim didn't become a draw offer | No conversion path from `DrawClaimResult` to `DrawOfferManager` | Automated -- `TestGameSession.testRejectedClaimRegistersDrawOfferToOpponent` |
| Castling accepted after an earlier touch of another piece | King-then-rook castling commitment ignored own/opponent touches made before the king (only rook-first was guarded); no independent check of accepted moves | Automated -- `TestGameSessionFlow.knightTouchedInIllegalMoveStillBindsWhenCastlingAfterRestoration`, `TestTouchMoveEvaluator`, `TestFirstTouchInvariant`, touch-move e2e |
| Held piece listed as captured on the opponent's screen | `DRAG_START` empties the source square on the observer's board and `recomputeSideArea` derives off-board pieces from the board | Automated -- `opponent-drag.spec.ts` (client-only fix) |
| Illegal move hidden behind a released-piece violation | A release counted as a legal move when only the released piece matched it, ignoring a piece displaced earlier (`Ke1-b1` then `Ra1-c1`); the restore target was the illegal board itself, so no penalty and nothing to revert | Automated -- `TestArbiterEngine` (release-binding tests), `TestGameSessionFlow.beginnerCastlingWithKingOnB1IsIllegalMoveThenQueensideCastlingIsRequired`, `TestRestoreTargetInvariant`, `rules-extra.spec.ts` |
| Internal exceptions leaked technical text into the arbiter panel | Catch-all sent raw `e.getMessage()` to the client | Manual -- `sendInternalError` separates friendly `message` from `devDetail`; verified via dev console |

---

## Spec-driven implementation follow-ups

These are gaps where the **specification above already prescribes a behaviour** that the implementation does not yet match. Each item is a code-change TODO, not a spec ambiguity.

1. **King-cannot-be-captured immediate intervention.** *(Capture-by-Removal section.)* Today, dragging the opponent's king off the board is silently allowed; the resulting position fires the generic illegal-move flow only at clock press. The arbiter should intervene immediately on king removal with: _"You are not allowed to remove the opponent's king from the board. Please restore."_
2. **Piece-displacement detection.** *(Capture-by-Removal -- "Side note".)* When the player removes an opponent piece without subsequently moving onto its square, the spec calls for a specific message naming the removed piece and asking the player to either complete the capture or restore. Today the generic illegal-move message fires.
3. **Custom-FEN UX cue.** *(Game Setup -- "Starting position FEN".)* When a valid FEN is entered, the side-to-move from the FEN silently overrides the creator's selected side. The spec asks for a visible cue (disabling the side selector or showing a short note) so the override isn't surprising.
4. **Touch-move accumulation -- verification.** *(Touch-Move Rules.)* The spec defines two **independent** obligations (own-piece + opponent-piece) that combine. Confirm that `TouchMoveEvaluator` does not collapse to a single first-touched obligation; add coverage for the both-active combinations if missing.
5. **Reconnect after disconnect.** *(Opponent Disconnect.)* State is preserved server-side; the reconnection handshake is not yet implemented. The remaining player today only sees "Your opponent disconnected." and the game stalls.
6. **Centralised messages -- slice 2.** *(Architecture -- "Centralised messages".)* Game-flow / draw-offer / draw-claim / game-result strings are still inline literals. The follow-up slice finishes the migration and removes the transitional `CUSTOM_*` keys.

## Open Items (future modes / nice-to-haves)

These are not gaps against the current spec but planned future work.

1. **Practice mode** -- more lenient, immediate helpful feedback.
2. **Tournament mode without arbiter** -- player must claim illegal moves; touch-move self-enforced.
3. **Move history display** -- step-through with arbiter interventions.
