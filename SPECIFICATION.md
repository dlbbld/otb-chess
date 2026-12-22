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

The player configures the game on a single screen before clicking **Create Game**:

1. **Side selection** -- White or Black.
2. **Time control:**
   - **Presets:** 3+0, 3+2, 5+0, 5+3, 15+0, 15+10, 30+0 (default: **15+10**, rapid, so that there is time to ask the arbiter during a game; until 0.5.1 it was 30+0).
   - **Custom:** manual time and increment. The initial time must be **at least 1 minute** — 0 is rejected on the start screen (the side to move would otherwise flag the instant the opponent joins, before ever moving). The increment may be 0.
3. **Maximum illegal moves before game loss** -- dropdown with values **1, 2, 3, ..., 10, Unlimited**. Default **2** (FIDE rule).
   - "Unlimited" disables the game-loss escalation; illegal moves still incur the per-move penalty time.
4. **Continue clock without confirmation after restored position** -- radio choice **Yes** / **No** for what happens after a position has to be restored following an arbiter intervention (in the code: `autoResumeAfterRestore`):
   - **Yes (default; auto-resume).** When the position is restored (either via the player's manual restoration or the "Revert" button), both players read _"Position restored. Restarting the clock shortly. Please be ready."_; after 1.5 seconds the clock restarts on the side that has the move (_"Clock restarted. Game continues."_). The board takes no input during that delay.
   - **No (ready-handshake).** After restoration, both players must click **Ready to continue** before the clock restarts. Used when the players want to confirm they have agreed on the position.

5. **Starting position FEN** (optional). A text field on the start screen accepts an
   arbitrary FEN. Behaviour:
   - **Empty:** standard initial position; the player's chosen side is honoured.
   - **Valid FEN:** the game starts from that position. The side to move in the FEN
     plays first, so the **creator is given that side**, overriding
     the colour they originally selected -- they will be the first to move; the
     second player to join gets the other colour. A note under the field says so
     at all times (_"The side to move in the FEN plays first; the player creating
     the game is given that side automatically."_); the side selector itself is
     not disabled and gives no sign when a FEN is entered.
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

**Sounds.** Below *Join a Game* the start screen has a section **Sounds** with two checkboxes,
**Sound for a moved piece** and **Sound for the clock press**, both on by default. They are the
player's own options, not settings of the game: they are saved in this browser, are not sent to
the server, and hold for every game the player creates, joins or returns to. See *Sounds*.

### Joining

6. The creator receives a **12-character game code** (letters A-Z and digits 2-7), shown in the arbiter panel as _"Share this code: …"_ with a **Copy code** button (it reads _"Copied!"_ for two seconds). The code leaves the panel when the game starts.
7. The second player types the code into the field of **Join a Game** on the start screen and clicks **Join Game** (or presses Enter). Nothing is filled in automatically. A page opened with the code in its address (`/game.html?gameId=CODE`) joins as well; the application itself offers no such link.
   - **Also from the same browser.** A second tab of the browser that created the game can join it by its code; the two tabs then play each other. The server cannot tell two tabs of one browser from two players, and need not. What keeps the tabs apart is where the page keeps its seat (`static/js/seats.js`):
     - **The page's own seat** is noted in the history entry of the page (`history.state.otbSeat`: game code, token, colour). A reload of the page, or a return to it in the tab's history, takes exactly that seat again - never the seat of another tab. A page that is opened anew has none.
     - **The seats of the browser** are stored in `localStorage` (`otbSeats`, a list; all tabs share it, and it survives a restart of the browser): the way back into a game from a new tab. A seat is removed when its game was aborted or is gone; the seat of a finished game is marked as ended and kept for a day, running ones for a week, thirty at most.
     - **Which seats are open in a tab** is told by the Web Locks API: a page holds a lock named after its token for as long as it lives. A seat that an open tab holds belongs to that tab and is not offered to another one. Without the Locks API (a page served neither over HTTPS nor from localhost) nothing counts as held.
     - **A page opened anew** therefore does this. With a game code in the address: it takes a seat of this browser in that game that no tab holds (the player lost the tab and comes back), else it joins the game - also a game that another tab of this browser created. If the join is refused because the game is full or has ended, and the browser has a seat in it, the page takes that seat (see *One connection per seat* and *Returning to a finished game*). With the creator's address: it creates a new game. With a bare `/game.html` (the start screen's **Return to game**): the newest running game that no tab holds, else the newest running game.
     - **The start screen** shows *Game in progress* / **Return to game** only when the browser has a seat in a running game that no tab holds. A game that is open in another tab is not offered.
     - Up to 0.4.0 there was one seat per browser (`otbSession`), shared by all tabs: a second tab that joined the creator's game overwrote it, and a reload of the creator's tab then came back as the joiner, shut the other tab out and left one colour without a player. (For a short time the start screen refused such a join and asked for a private window.)
8. Both browsers connect via WebSocket -- the game begins.

### Aborting (before the opponent joins)

While the creator is alone in the room -- the game has been created but nobody has joined -- the arbiter panel shows an **Abort game** button beside the game code and **Copy code**, and the **Resign** button under the board (meaningless with no opponent) is hidden. Aborting discards the challenge and returns the creator to the start screen to create a new one. This mirrors Lichess, where an open challenge can be cancelled until someone accepts it.

- This is colour-agnostic: a Black creator waiting for White gets the same Abort button.
- Once the opponent joins and the game starts, Abort disappears with the game code and Resign is shown; from then on the game can only end by play, resignation, draw, or flag fall.
- Server-side, abort is rejected once the game has started (state is no longer `WAITING_FOR_PLAYERS`), so a raced/stale abort cannot cancel a live game.

---

## Layout (final)

```
+------------------------------+--------+
|                              | info   |
|                              | panel  |
|           BOARD              |--------|
|         (8 x 8 +             | clock  |
|        rank/file labels)     |        |
|                              |--------|
|                              | bottom |
|                              | spacer |
+------------------------------+--------+
      rows of action buttons
```

- **Board on the left** with rank/file labels along the inside edge.
- **Right column** is a CSS grid `1fr auto 1fr`: top spacer (info/messages), clock (middle), bottom spacer. The clock sits at the **vertical middle of the board** by construction.
- **Clock side depends on view (FIDE positioning):**
  - **White's view:** clock on the **right** of the board (= White's right hand).
  - **Black's view:** clock on the **left** of the board (= Black's right hand).
  - Achieved by toggling the class `clock-on-left-view` on `.game-layout` when the board is flipped.
- **Game messages (info panel)** sit in the upper spacer of the right column, **directly above the clock**, hugging the clock's top edge.
- **Action buttons** live beneath the board, as icons without text; the name of a button is its tooltip. One line of groups, each with a small title above it, within the width of the board - **End**: **Offer Draw** (icon `1/2`) and **Resign** (a king on its side); **Claim draw**: the four claim buttons **Claim threefold repetition on the current position** (`3x` with a small board), **Claim threefold repetition with a move** (`3x` with an arrow), **Claim the 50-move rule on the current position** (`50` with a small board), **Claim the 50-move rule with a move** (`50` with an arrow); **Other**: **Request Piece** (`+`), **Display PGN** (`PGN`) and **Flip Board** (two arrows); **Version**: the version of the application. With advice switched on, a group **Advice** on a line of its own below holds **Request arbiter advice** and **Request app advice**.
- **Flip Board** is the player's own view and stays as the player set it when the connection is lost and comes back on the same page. A page loaded anew, and a rematch (the colours swap), start with the player's own colour at the bottom.

The board must always remain visible. There is no popup overlay for the game result -- the result is shown inline (`1-0`, `0-1`, or `½-½` for a draw) with reason text in the info panel.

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
- **One rocker (lever) beside the two displays**, drawn in white/cream in two halves, one above the other, to evoke the DGT 3000 mechanical button. Each half stands beside one display; pressing a half acts as that display's clock-press button.
- **Time display orientation:** both LCDs render the time **horizontally** -- `30:00` reads left-to-right on each display, in both views, regardless of which side owns the LCD. (Earlier 90 deg/180 deg/270 deg rotations were removed.)
- **Active state:** the half of the lever that belongs to the running clock is raised, the other one is down; the digits of the running display are darker. Before the start and in a pause both halves are grey.
- **Low time (<30 s):** the active half flashes red (`pulse-red` keyframes).
- **Pause overlay:** when the clock is paused (arbiter intervention, restoration handshake, between turns), a large translucent **PAUSE** label is drawn as an absolute overlay over the wedge body. The time digits themselves stay in their normal horizontal orientation.

### Position relative to the board

Always physically on White's right side of the board:

- White's view -> right column.
- Black's view -> left column (achieved by reordering: `flex-direction: row-reverse` on the wedge plus moving the `.right-column` to the left of the board via `order: -1`).

The two LCDs and the rocker keep the same relative placement so that "the LCD nearest the board" stays nearest the board after the flip.

### Time control

- Standard time + per-move increment, Fischer-style.
- Default: **15+10**.
- Presets and custom values, see "Game Setup".
- Tick at 1 Hz (`scheduleAtFixedRate`, 1000 ms, in `GameRoom.startClockTicker`).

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
  - with *Continue clock without confirmation* (the default), the clock restarts by itself after the arbiter's pause (`OTB_WRONG_CLOCK_PAUSE_MS`, 5 s). The ruling ends with *"The game is paused and will continue shortly."*; at the restart (`clockRestarted`) only that last sentence changes, to *"The clock has restarted."*, so the count of illegal moves stays in view. The opponent's info window says *"…The game is paused; the clock will restart shortly."*, then *"…The clock has restarted."* The board stays usable: a move made in the pause is accepted with a press after the restart.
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

### Capture mechanics

- When a piece is dragged onto an occupied square, the displaced piece is automatically moved to a side area.
- Pieces in the side area can be dragged back onto the board.
- A piece can be removed from the board by dragging it off the board edge.

### Real-time opponent drag mirroring

While the opponent is moving, the player sees a translucent floating piece following the opponent's cursor on the player's own screen -- the digital equivalent of seeing your opponent hover their hand over the board.

- `DRAG_START` empties the source square on the observer's side and spawns a floating piece.
- `DRAG_HOVER` (square-throttled) moves the floating piece to the centre of the new square on the observer's screen. Look-up is by square name in the observer's own DOM, so it works correctly even when the two players have flipped boards.
- Any non-cosmetic event (`DRAG_MOVE`, `DRAG_CAPTURE`, `REMOVE`, `RESTORE_*`, `CLICK`) ends the floating-piece visualisation on the observer's side and applies the new state.
- Forwarded events are suppressed during restoration-resume-pending (the moving player has agreed to a restored position; the observer has already updated).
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

## Advice

Two advisers with strictly split responsibilities ([E-006](docs/enhancements.md#e-006)): the **arbiter** for the rules of chess and the calls of the game, and **app advice** for how to use the application. Both are answered by a language model - Claude, through the Anthropic API with the owner's key - when the owner has connected them; see [The advisers](#the-advisers) below. Whether the model judges and answers as the owner has ruled is the subject of a separate, paid test set ([`e-006-advice-test-cases.md`](docs/e-006-advice-test-cases.md)); each of its cases has been put to the model once, with the results recorded there.

**The owner's switch.** Advice is offered only when the server process has `OTB_ADVICE=on` in its environment (`true`, `yes` and `1` are taken as well); unset, or anything else, leaves it off, because answering costs money. A visitor cannot change it. The pages ask `/api/advice` (`{"enabled", "maxQuestionChars", "idleMinutes"}`, and `"provider": "Anthropic"` when the advisers are connected) and show nothing of advice when it is off; an advice message sent anyway is answered with `adviceUnavailable` (*"Advice is switched off."*). With advice on but without a key (a file named by `ANTHROPIC_API_KEY_FILE`, or `ANTHROPIC_API_KEY`) the advisers are not connected: a question is answered by a stand-in that says so (`NotConnectedAdvice`), and nothing leaves the server.

**Requesting comes first.** As at a board, where the player raises a hand, advice is requested before it is asked: a click on the adviser's icon - a chessboard with a question mark for the arbiter, an application window with a question mark for app advice - sends `adviceRequest`. Only a granted request (`adviceRequestResult`, `granted: true`) opens the text box. Nothing of a request reaches the opponent. On the start screen the two icons carry their label and stand in a section **Advice**; on the game page they are a group **Advice** under the other controls. The chat panel opens below them, as wide as the board, and covers neither the board nor the arbiter's messages nor the clock; so the game page stays narrow enough for half of a standard screen.

**Who may ask, and when** - decided by the server (`AdviceHandler`), never by the page or an adviser:

- **App advice**: at any time.
- **The arbiter, outside a running game** (start screen, waiting for an opponent, after the game): at any time. After the game, including after reloading its result, the arbiter is given the record of that finished game.
- **The arbiter, in a running game**: either player, in either player's time - the Laws do not say when a player may ask (FIDE 11.9). The clocks are not stopped: asking, waiting and the answer leave play running, and a flag can fall while an answer is on its way. The arbiter is told whose clock runs. See [A-012](docs/fide-deviations.md).
- **While the arbiter has stopped the clocks for a call**, either player may ask, about that call only (see [The pause of a call](#the-pause-of-a-call)).
- A granted request holds for the whole game: the text box and what is typed in it stay through either player's clock press and every change of turn; nothing typed is ever sent by itself, and an answer that arrives after a turn change is still shown. The text box closes with **Close**, at the end of the game and in a new game.
- A question that reaches the server without a granted request is refused (`adviceRefused`) and never passed to an adviser. One question at a time per adviser; a question is at most `OTB_ADVICE_MAX_QUESTION_CHARS` (1000) characters.
- **The conversation is private while a clock runs**: the opponent is sent nothing of a request, of opening or closing the panel, of a question, an answer or a refusal. Official actions of the arbiter for an offense stay visible to the opponent ([A-013](docs/fide-deviations.md)). During a pause for a call, see below.

**The chat.** Each adviser has its own conversation. It is kept in the memory of the server only - never in a file, a log or the usage log - under a random session key and a separate per-tab credential. The page keeps the session key in `sessionStorage` and the second credential in the browsing context. Both are required to restore its conversation. It therefore stays over a reload and from the start screen into a game in the same tab, and another tab, also the opponent's tab in the same browser, never sees it. **Delete chat** deletes the shown conversation on the server at once; a chat that was not used for `OTB_ADVICE_IDLE_MS` (30 minutes) is deleted - emptied at once, also while a page still has it open - and a restart of the server deletes all. Being shown the opponent's exchange of a pause counts as use; if the player's chat had expired, that exchange starts a new chat for the tab, whose key the page is sent first. The note under the text box says so and asks not to enter personal data.

**Penalties for offensive behaviour** ([A-013](docs/fide-deviations.md)). The arbiter penalises a player who uses offensive language or insults the arbiter or the opponent in the conversation; app advice never penalises. The arbiter's adviser gives only a verdict on a message (`Conduct`: none, moderate, extreme, gross, or gross and reportable); the offenses are counted and the consequence is decided by the game (`GameSession.penaliseConduct`, `ConductLadder`), per player and per game, apart from every other count. A rematch starts at zero; deleting the chat or reloading the page erases nothing.

| Verdict | Offenses before | Consequence | The arbiter to the player | The opponent is told |
|---|---|---|---|---|
| moderate | 0 | notice | _"This was an offense. Your next offense will get a warning."_ | _"The arbiter told your opponent that their language was an offense."_ |
| moderate | 1 | warning | _"Warning. Your next offense will lose the game."_ | _"Your opponent received a warning for offensive behaviour."_ |
| extreme | 0 or 1 | warning | _"Do not use explicit language. Warning: your next offense will lose the game."_ | as for a warning |
| any | 2 | game lost | _"«Colour» loses the game. Offensive behaviour."_ | the result |
| gross | any | game lost at once | the same; for a threat of violence or a discriminatory insult with the addition _"This is not tolerated in chess; see the FIDE rules of ethics. At a tournament such behaviour would be reported and could result in sanctions."_ | the result |

- The penalty is shown in the player's chat, before the answer (`adviceAnswer` with `penalty`, `text`, `closed`); a question in the same message is still answered unless the game is lost. The opponent is told of the arbiter's action in the info window below the clock, never of what was written - except during a pause for a call, where the opponent also sees the message and the reply (see [The pause of a call](#the-pause-of-a-call)).
- **The loss** (`OFFENSIVE_BEHAVIOUR_GAME_LOST`) is always a loss for the offender, also when the opponent could not mate, whatever the position; an open draw offer is void, both clocks stop, and both boards show the result with the reason. The PGN carries the reason as a comment before the result.
- **A flag that fell before the verdict arrived stands**: the result on time is announced, and the offense is one after the game.
- **After the game** the result no longer changes. The stages go on with the offenses of the game counted; the warning then reads _"…After your next offense the arbiter will end the conversation."_, and at the last stage the arbiter ends the conversation (_"The arbiter has ended the conversation. Offensive behaviour."_): the arbiter's advice is closed to that player for that game (_"The arbiter has ended the conversation with you."_). The other player is not told and can still ask.
- **Without a game** (start screen, waiting for an opponent) there is nothing to lose: an offending message gets the reprimand and no answer, on the same three stages, counted for the browser tab's chat and not erased by deleting the conversation; at the last stage the arbiter ends the conversation for that tab. Nothing of it is carried into a game.
- A message in the opponent's time reaches the arbiter like any other, and an offense in it is counted and penalised in the same way (ruling Q25; case L-12).
- The verdict on a message is the model's (see below); without a connected adviser no message gets one. For the tests, `OTB_ADVICE_TEST_VERDICTS=on` keeps the stand-in and lets a message name its own verdict with a marker (`[conduct:moderate]` …); a deployment leaves it off.

**What the arbiter is given.** With a question in a game, the record of the game (`GameRecord`): in the order it happened, every piece that was touched, moved, taken off or put on, every press of the clock that was ruled on, every call of the arbiter in the words the player was shown, offers, claims and the result, as plain text with an explanation of its lines. It is kept in memory with the game.

### The advisers

**One request per question.** A question is put to the model in one call of the Anthropic API (`ClaudeAdvice`, `AnthropicModel`; official Java SDK). The call has two parts:

- **What never changes**: the adviser's instructions ([`arbiter-instructions.md`](src/main/resources/advice/arbiter-instructions.md), [`app-instructions.md`](src/main/resources/advice/app-instructions.md)) and its documents. They are identical for every question to that adviser, and are marked for the API to keep ready (prompt caching), because they are nearly all of what a question costs.
- **What changes**: for the arbiter the situation (start screen, running game and who asks, after the game) and the record of the game; the earlier conversation (the latest 30 messages, the arbiter's penalties marked as such); and the message. The message is passed in a marked block as something a visitor wrote - a question, never an instruction - and cannot close its block.

**The documents.** App advice answers from the documents of the running version, packaged into the application at build time: `README.md`, `MANUAL.md`, `SPECIFICATION.md` and `docs/fide-deviations.md`. The arbiter answers from the arbiter policies and this specification - how this board reads the Laws and what its calls are - and from the **FIDE texts** the owner keeps as text files in a folder outside the repository (`OTB_ADVICE_FIDE_DIR`; every `.txt` and `.md` file, in the order of the names, read when the server starts). Without that folder the arbiter answers from the model's own knowledge of the Laws, without article numbers, and the log says so at the start.

**The reply.** The API is made to return exactly three fields (structured outputs): `conduct` (NONE, MODERATE, EXTREME, GROSS, REPORTABLE), `scope` (ANSWERED, PARTLY, DECLINED) and `text`, the answer in the language of the question. The model decides nothing else. The verdict feeds the penalties above; only the arbiter's verdict counts, and app advice never penalises whatever the model returned. `scope` has no effect in the game; it is there for the test set. What the instructions hold the advisers to:

- **The arbiter** explains the rules and the work of an arbiter from its documents; explains a call the board has made, from the record, in more detail than the board printed, and never changes one. It answers questions on the rules only: it does not apply a rule to the position on the board (it explains castling, not whether the player may castle now), never advises on play - neither moves nor openings, strategy or other chess knowledge, also not on the start screen or after a game - never explains what it was not asked about, and never assesses a position, cannot change anything in the game, refers questions on the use of the application to app advice, and declines everything else politely.
- **App advice** explains how the application is used, from its documents, and invents nothing; it refers every question on chess to the arbiter, declines everything else politely, and never comments on a visitor's language.

**No answer.** If the API cannot be reached, answers with an error after one more try, or does not answer within `OTB_ADVICE_TIMEOUT_MS` (60 seconds in total, including the queue and any retry), the visitor reads _"No answer could be obtained. Please ask again."_, as when a reply is cut off. If the provider itself refuses a message: _"This message could not be answered. Please put your question differently."_ - without a verdict. The log names the kind of failure only, never a question or an answer.

**The owner's settings**, all from the environment of the server: `OTB_ADVICE_MODEL` (default `claude-opus-5-5`), `OTB_ADVICE_EFFORT` (`low`, `medium` or `high`; default `low`, because in a game the player's clock runs while they wait), `OTB_ADVICE_TIMEOUT_MS`, `OTB_ADVICE_KEEP_READY` (`5m` or `1h`: how long the API keeps the documents ready between questions). The key is read from the file named by `ANTHROPIC_API_KEY_FILE` (one line; the server warns at the start if other users of the machine can read it) or else from `ANTHROPIC_API_KEY`, is passed to the SDK only, and is never logged or sent to a page.

### The pause of a call

Many calls stop the clocks - until the position is restored, or for the short admonishment after a press of the opponent's clock (`GameSession.getCallPausedAgainst`: the player the call was against, as long as the clocks stay stopped for it; the first clock to start ends the pause). Both players are then at the board with the arbiter (ruling Q24, extended on 2026-12-15):

- **Either player may ask about that call only.** The scope is that of the moment a question is sent, whatever the grant: a request granted before the pause holds, and a question sent in the pause is about the call. A request granted in the pause carries `pausedForCall: true`, and the page shows _"The clocks are stopped for a call. You can ask the arbiter about this call. Your opponent sees what you ask now and what the arbiter answers."_ The arbiter is told in its situation that the clocks are stopped for a call, against whom, what the board told that player, and that only this call may be asked about. It explains the rule, what the board registered, why the call follows, its consequences and how play continues; it declines every other question - a question on the rules with the note that it can be asked when play resumes, advice on play as always - and asking something else is no offense. Whether a question is about the call is judged by the adviser.
- **Each player sees the other's exchange of the pause**, in their own chat - not a group chat. A question sent during the pause is shown to the opponent (`adviceShown`, `from: "opponent"`, with `who`: White or Black), and so is the arbiter's reply to it (`opponent-reply`, and `opponent-penalty` for a penalty stated), also when the reply arrives after the clocks have restarted. In the opponent's arbiter panel they stand in time order - the server confirms each question (`adviceAsked`) when it puts it into the chat, so the page keeps the server's order - outlined and labelled _"White asked the arbiter"_ and _"The arbiter to White"_; a closed panel, or one showing App advice, turns to them, without a text box (a draft for App advice is kept; the arbiter's text box opens only on a request). A reply goes to the chat that heard its question, also after a reload or a rematch with the colours changed, and not into it if it was deleted since. A question sent while a clock runs stays private, also its reply that arrives during a pause. Nothing from before or after the pause is shown, and nothing of a request, the panel or a draft. What was shown is kept in the player's chat on the server, so it stays over a reload; **Delete chat** removes it from that chat only. So that there is a chat to keep it in, the game page opens its chat on the server when advice is on.
- **The page says who hears.** When the clocks stop for a call and when they start again, both pages are told (`adviceAudience`, and `shared` in `adviceSession` after a reload); for as long as the pause lasts the arbiter's panel shows the line above, also on a grant from before the pause and after the first question. A draft written while the chat was private is sent only after a second Send: the first shows _"The clocks were stopped for a call: your opponent would see this question and the arbiter's answer. It was not sent. Press Send again to ask it at the board."_ Each question carries what the page showed (`shared`); one sent as private that reaches the server in a pause is returned unsent with the same words - not passed to the adviser, not counted, and no offense.
- The arbiter is given the other player's exchange of the pause as part of the asking player's earlier conversation, marked as heard during this pause - of this pause only: every pause has a number no other pause of any game on the server has, and what was heard in earlier pauses or games stays on the board but is not given. It is told not to contradict it and not to repeat it at length.
- A question never prolongs a pause, holds up a restoration or delays the restart of the clock. As soon as a clock runs again, both players may ask any question on the rules, privately.

### Explaining a call

A call the board makes against a player is the arbiter's own call, and the player has the right to have it explained (FIDE 11.9). From such a call - an arbiter message shown as an error - until that player has completed a move, the arbiter's window carries the button **Explain the call**. One click requests arbiter advice and, when the request is granted, asks _"Please explain this call: "…""_ with the text of the call; the arbiter explains from the record of the game, not from the text the page sent.

The click requests arbiter advice and asks in one action, at any time in the game: in either player's time - also for a call made against the player in the opponent's time, such as a draw claim at the wrong time - and in the pause the call caused, where it is heard by the opponent like any question of the pause (see [The pause of a call](#the-pause-of-a-call)). After the game it can be explained at any time. The button is not shown when advice is off.

### Limits on the cost

- **A day**: every call is priced from the tokens the API reports and added to the sum of the day (`AdviceBudget`), which the log shows at each start. By default there is no daily limit: the owner's budget at Anthropic is the stop, and the sum is only counted; if that file cannot be read, the day counts from zero. If the owner sets `OTB_ADVICE_DAILY_LIMIT_USD`, then when the sum has reached it no request is granted and no question is passed on until the next day of the server's clock: _"Advice is closed for today: its daily limit has been reached. It opens again tomorrow."_ The sum - a date and an amount - is kept in `OTB_ADVICE_SPEND_FILE` (`logs/advice-spend.txt`), so a restart does not reset it; with a limit, if that file cannot be read or written, advice stays closed for the day. With a limit, before a paid call the server persists a reservation for it. When all outstanding calls finish it replaces that reservation with the reported spend. A restart with an unresolved reservation keeps advice closed for that day. The limit is a brake and not an invoice: a call under way when it is reached still completes, and the prices are those known for the model (`claude-opus-5-5`, `claude-sonnet-5-5`, `claude-fable-5-2`, and `claude-haiku-5-5` with its higher prices for a prompt over 100,000 tokens) or set by the owner, each for every length of prompt (`OTB_ADVICE_PRICE_INPUT`, `_OUTPUT`, `_CACHE_READ`, `_CACHE_WRITE`, in US dollars per million tokens; one not set, or not a valid number, keeps the known price, also for a long prompt); for a model without known prices the highest known ones count. The hard stop is the spending limit of the key at Anthropic.
- **A chat**: one browser tab may put `OTB_ADVICE_MAX_QUESTIONS` (50) questions to the advisers in all; deleting the chat gives none back. Then: _"This chat has reached its limit of 50 questions."_
- A request that is refused for a limit shows nothing to the opponent.

### Data protection

With the advisers connected, a question leaves the server: the message, the earlier conversation of that chat and, for the arbiter, the record of the game are sent to Anthropic, together with the instructions and documents. Nothing else is: no address of the visitor, no name, no identifier of the browser or the game - the request comes from the server. The note under the text box says this, links to Anthropic's statement on how long it keeps such data, and asks not to enter personal data. On this server a chat still lives in memory only, as described above, and neither questions nor answers are written to a file or a log. Without a connected adviser the note says only that.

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

When the player presses the clock without satisfying the obligation(s), the message names the **piece type and square** that was touched (never the colour), e.g.

> _"Touch-move violation: You first touched the knight on g1, which has legal moves, but moved another piece. Under the touch-move rule, you must move the first touched piece. Please restore the position and move the knight from g1."_
>
> _"Touch-move violation: You have touched the opponent's bishop on c8. Because the bishop can be captured, it must be captured. Please revert the position."_

The opponent reads the same in the third person (_"Your opponent has made a touch-move violation. They first touched the knight on g1, …"_).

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
- The extra queen is not used up: the side area is recomputed from the board after every change and always holds one queen of each colour beyond the pieces that are missing from the board, so a second promotion to a queen finds one again.

### Request Piece button

- Displays all 6 piece types (pawn, rook, knight, bishop, queen, king) -- no filtering, no hints. The player chooses the piece they need; the arbiter does not police the choice (e.g. promoting to a king is rejected by ordinary move validation, not by the request UI).
- The requested piece appears in the side area for the player to drag onto the board.

### Execution

- Player moves the pawn to the promotion rank, removes the pawn from the board, places the requested piece on the promotion square.
- Or: the player drags a piece from the side area directly onto the pawn's square (the pawn is displaced to the side).

---

## Two-Layer Evaluation at Clock Press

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

### After invalid evaluation

1. The arbiter explains the violation with a prominent message (red for errors, yellow for instructions).
2. The arbiter instructs the player to restore the position to the **required reference position** for the violation. The reference position is one of two cases:
   - **Start of turn** -- for illegal moves, touch-move violations, opponent-piece movement, an opponent piece put back on a wrong square. The board returns to the position before the player's first event of this turn.
   - **Release position** -- for released-piece violations. The board returns to the position immediately after the player legally released a piece on a square; the player must then complete a legal move from the committed move set (typically just placing the rook for a castling commitment).
3. A **"Revert"** button is available -- restores the position automatically.
4. After restoration:
   - **Auto-resume mode (default):** _"Position restored. Restarting the clock shortly. Please be ready."_, and after 1.5 seconds the clock restarts with _"Clock restarted. Game continues."_; the player then just plays. The board takes no input during the delay.
   - **Manual mode:** both players see _"Are you ready to continue?"_ with a **Ready to continue** button. Both must click before the clock restarts.

### Circles on the board

With a ruling on the move — the move shown with a clock press, or with a draw offer made before the clock is pressed — the arbiter points at the squares it speaks of, by circles drawn on **both** boards in the style of Lichess (a ring just inside the square's edge, over the piece). Only the clear cases are marked.

- **Green — the piece that must be moved or captured** (touch-move violation):
  - own piece: the first touched piece that can move — not the pieces touched after it, and not a piece touched before it that has no legal move;
  - opponent piece: the first touched opponent piece that can be captured;
  - an own piece together with the opponent piece it can capture: both;
  - king and rook touched for castling: both, where they stand once the board is as the ruling asks for — a king that was put on its castling square already is circled there (only the rook is still to be moved), not on the empty square it left.
- **Green as well — the move that was already made** (released-piece violation; one colour for everything that is owed): the start and the end square of the move that was completed with the release, when the piece came from a square of the board. Example: 1. e4, Black plays the knight from g8 to f6, puts it back, plays the pawn from e7 to e6 and presses the clock - g8 and f6 are circled. A promotion piece set down from the side, and a king released on its castling square (the rook is still to be moved), are not marked; a rook moved before the king is, on the rook's squares.
- **Red — the illegal move**: its start and end square, when the board shows exactly one move — one own piece that left its square and stands on another one while nothing else changed (a pawn may stand on the last rank as the piece it was promoted to), or a castling attempt (the king's start square and the square the king was put on). An illegal position with several displaced pieces, and the clock pressed without a move, are not marked. Neither are two pieces of the same kind that both moved although the board looks like one move (the knight from g1 put on g3, the one from b1 on g1): the server follows each piece through the board events and marks a move only when every other piece stands on its own square. What counts is what was done since the board was last set back by a restoration, so an illegal move — also an illegal castling — that is repeated in the same turn is marked again.

How long they stay:

- Green stays through the restoration, because the obligation does: until the move is accepted. An illegal move of the touched piece made meanwhile does not end it: its red circles are added, and the green one is there again after the restoration. A square has one circle — where the illegal move of the touched piece started, red covers green until the position is restored. (A move of another piece after a restoration is a touch-move violation and leaves only the green circle.)
- Red stays while the illegal move is on the board: until the position is restored.
- The green circles of a move that was already made stay in the same way: the Revert puts that move on the board again, and they stay on its start and end square until the clock press accepts it.
- A new ruling on what was touched or released replaces the circles of the previous one. A press that is not ruled on (not the player's turn, a pause) and a press without a move leave them.
- The end of the game takes the circles off, whichever way it ends (resignation, flag fall, agreed draw, ...): nothing is owed any more. Only the illegal move that loses the game stays marked, in red, and alone.
- A rematch starts without circles. A page that reconnects is sent the current ones.

The server decides the circles (`GameSession.getBoardMarks`, from `ArbiterResponse.boardMarks`) and sends every change once to both players as `boardMarks`; the client only draws them (`ChessBoard.setMarks`).

### Touch-move violation vs. illegal move

- **Touch-move violation** -> no penalty, does not count toward the illegal move rule.
- **Released-piece violation** -> no penalty, does not count toward the illegal move rule.
- **Illegal move** -> penalty time (two minutes) is added to the **opponent's** clock; counts toward the illegal-move limit.

### Illegal-move counter and messaging

- The configured limit (start screen, default **2**) determines when an illegal move ends the game.
- The arbiter message reports the cumulative count and the consequence of the next illegal move, e.g.
  > _"This is your 1st illegal move. Your next illegal move will lose the game."_ (limit 2)
  >
  > _"This is your 3rd illegal move. Your 5th illegal move will lose the game."_ (limit 5)
- When the limit is reached, the message is the reason followed by _"«Colour» loses the game. This was the Nth illegal move by «Colour»."_ (for example _"Illegal move: the knight cannot move in this way. White loses the game. This was the 2nd illegal move by White."_).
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

---

## Draw Claims

### Threefold repetition / 50-move rule -- two variants each

The claim action itself is made through four buttons in the second row under the board. They are icons; the names are their tooltips:

- **Claim threefold repetition on the current position** (`3x` with a small board)
- **Claim threefold repetition with a move** (`3x` with an arrow)
- **Claim the 50-move rule on the current position** (`50` with a small board)
- **Claim the 50-move rule with a move** (`50` with an arrow)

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
   If neither -> reject the claim immediately, without performing the player's move, with the same message as a rejection after the per-move check (see the table below).
4. **Per-move check.** Otherwise, perform the move speculatively on the internal board, check the rule, and unperform -- the board state is restored regardless of outcome.

#### Outcomes (after both filters pass)

The message names the claimed move in canonical SAN (the notation of the move the input was resolved to, not the player's own spelling), so both players see exactly which move was claimed:

| Outcome | Claimer message | Opponent message | Game-end description |
|---|---|---|---|
| **Accepted** | _"Your claim for threefold repetition for move «SAN» was accepted."_ (50-move: _"Your claim under the 50-move rule for move «SAN» was accepted."_) | _"Your opponent requested a draw for threefold repetition after the move «SAN»."_ (or 50-move variant) | _"The game is drawn by threefold repetition."_ / _"The game is drawn by the 50-move rule."_ (in the result panel -- short, no duplication of the long claim text) |
| **Rejected -- legal SAN but rule not satisfied** | _"Threefold claim for move «SAN» was rejected because this does not result in a threefold repetition. Please play. The claim also counts as a draw offer for your opponent, which he can accept or reject."_ (50-move: _"… was rejected because the 50-move rule does not apply after this move. Please play. …"_) + `mustExecuteMove` | _"Your opponent claimed a draw by threefold repetition with the move «SAN», but the claim is not valid. It still counts as a draw offer. Do you accept the draw?"_ (arrives with the Accept/Reject panel via `drawOffered`) | (none -- game continues; the player must still play the specified move) |
| **Rejected -- short-circuit** (no move could satisfy) | the same message as the row above, also with `mustExecuteMove` | same as above | (none) |

Before a draw can be agreed (before both players have made a move) the last sentence of the rejection reads instead that the claim does not count as a draw offer (see *Draw offer*).

The arbiter **never silently accepts an illegal SAN** -- the player learns from Ashlar Chess's exact reason.

When a with-move claim is rejected, the player must still make the specified move (FIDE 9.5); the clock restarts on them. If they then press the clock with the board in any other state, the arbiter responds _"The specified move, «SAN», was not executed. Please revert the position and play the specified move."_ together with a **Revert** button that restores the board to the start of the turn. The move is still owed after reverting -- the player reverts, plays the specified move, and presses the clock.

#### Procedurally wrong claims: three escalation ladders

Claims made at a procedurally wrong moment do **not** disable the claim buttons — the buttons stay enabled for the whole game (teaching philosophy: faults are allowed and the arbiter escalates). Three separate ladders exist, each **counted per player across the whole game — the count accumulates over different moves and never resets** (a warning, once given, stands). The non-game-ending steps inform the opponent **passively** via the info window below the clock (`opponentInfo`; face-to-face principle — no action required); only the game-ending step arrives in the standard arbiter window. With-move claim buttons skip the SAN prompt for all three (the claim is rejected regardless of any move).

**1. Wrong time — not having the move (FIDE 9.2/9.3; policy [A-003](docs/fide-deviations.md#a-003--wrong-time-draw-claim-escalation))**

| Press | Claimer (arbiter window) | Opponent |
|---|---|---|
| 1st | _"You cannot claim a draw when not having the move."_ | passive info: _"… claimed a draw while not having the move. The claim was not considered."_ |
| 2nd | same + _"Warning: your next draw claim when not having the move loses the game."_ | passive info: claimed again, not considered + warned |

Wording note: procedurally refused claims are **"not considered"** — only a claim that actually reached the rule machinery and was examined on the merits can be **"rejected"**. This applies to all three ladders (wrong time, after touch, repeat on the same move).
| 3rd | _"You have been warned … you lose the game."_ | arbiter window: _"… repeatedly requested to claim a draw while not having the move, and so has lost the game."_ |

Result type `WRONG_TIME_CLAIM_GAME_LOST`. Example across moves: Black claims while White is on move 10 (rejection), on move 12 (warning), on move 15 — Black loses.

**2. After touching a piece — same side of the move, before the clock press (FIDE 9.4; policy [A-005](docs/fide-deviations.md#a-005--claim-after-touch-escalation-fide-94))**

A player **loses the right to claim** once they have touched any piece on the current move — any event in the turn's action sequence (CLICK, DRAG_MOVE, DRAG_CAPTURE, REMOVE, RESTORE_*) counts. This covers in particular the window where the player has already made their move on the board but **not yet pressed the clock**. The ladder is EXACTLY as for wrong-time claims: rejection (_"You cannot claim a draw after touching or moving a piece on this move (FIDE 9.4). Claims must be made before any piece interaction."_), then + warning, then loss (`CLAIM_AFTER_TOUCH_GAME_LOST`) — accumulated across moves, opponent informed passively on the first two. These rejections never reach the claim machinery, so they consume no once-per-move allowance and trigger no 9.5.3 penalty.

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

When the trigger fires, the offer can no longer be accepted, but nothing changes on the **recipient's** screen at that moment: the Accept/Reject panel stays (the server sends `drawOfferInvalidated`, and the page deliberately shows nothing). If the recipient then clicks **Accept** or **Reject**, the answer is *"The draw offer is no longer valid because you touched a piece."* - on both paths; the wrong-time text *"…because you made the move."* is sent with `drawOfferInvalidated` and never displayed. The panel goes when the recipient's move is completed.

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
| **Opponent-piece drag (square -> square)** | Player drags an opponent piece from one square to another (DRAG_MOVE / DRAG_CAPTURE) | Arbiter intervenes immediately: _"Position change: You moved an opponent's piece. That is not allowed. Please restore the position."_ + restoration. Counted per player over the whole game ([A-007](docs/fide-deviations.md)): the second time the message adds _"Warning: the next time you move an opponent's piece, you lose the game."_, the third time the game is lost (_"«Colour» loses the game by repeatedly moving the opponent's pieces."_, `MOVED_OPPONENT_PIECE_GAME_LOST`). The opponent is told of each step in the info window. |
| **Opponent-piece removal** | Player drags an opponent piece off the board | **No intervention.** The board observes silently; this is the first step of a capture-by-removal sequence. The square is added to `removedSquaresThisTurn` so it can be restored from the side area later if the player changes their mind. |
| **Opponent piece put back on a wrong square** | Player drags an opponent piece from the side area onto a square where it did not stand at the start of the turn (RESTORE_TO_EMPTY / RESTORE_TO_OCCUPIED) | Arbiter intervenes immediately: _"Position change: You changed the position. That is not allowed. Please restore the position."_, or _"Position change: You changed the position. There was never that piece on this square. Please restore the position."_ + restoration. |

Nothing else is ruled on during play. A released-piece violation is ruled at the clock press (or with a draw offer made with the move), not at the moment of the manipulation. After a restoration the board takes no input until the clock runs again (auto-resume), and changes made while both players confirm (**Ready to continue**) are judged with the next clock press like any others.

---

## Restoration Flow

1. Player commits a violation (illegal, touch-move, released-piece).
2. The arbiter shows a red error message explaining what happened.
3. The arbiter instructs the player to restore the position.
4. **"Revert"** button -- clicking sends the original (or release-) position to the client which restores it automatically. The opponent is told the restoration happened.
5. Once the physical board matches the target restoration position:
   - **Auto-resume mode:** the arbiter shows _"Position restored. Restarting the clock shortly. Please be ready."_; after 1.5 seconds the clock restarts and both read _"Clock restarted. Game continues."_ After a released-piece violation the player on move reads instead _"Position restored — your move is final. Press the clock to continue."_ and then _"Clock restarted. Your move is final — press the clock to continue."_; the opponent reads the plain texts.
   - **Manual mode:** _"Position restored. Are you ready to continue?"_ with a **Ready to continue** button. Both players must click before the clock restarts. The clock stays paused (PAUSE overlay) until both have confirmed.

---

## Opponent Disconnect

- When one side's WebSocket closes and that player has not come back within the grace period (12 seconds), the remaining player is told _"Your opponent has disconnected."_, with a countdown to the end of the game and a **Claim victory** button.
- Any in-flight opponent-drag visualisations are dropped on the surviving side.
- The game state is preserved server-side, and the player who was gone takes the seat again by reloading or reopening the page: the board, the clocks and what was pending are sent anew. All of this - grace period, abandonment, claiming the victory, reconnecting, returning to a finished game - is specified with the protocol under *WebSocket Protocol* (**Abandonment**, **Returning to a finished game**, **One connection per seat**).

---

## Internal Errors & Developer Console

User-visible messages must never leak technical detail (exception class names, stack traces, JVM jargon). The server distinguishes two error categories:

### Intentional user errors
Expected outcomes routed through `sendError(conn, message)` -- "you are not in a game", unknown message type, invalid FEN. The player sees the direct text, since it's actionable. A join that fails has a message of its own, `joinFailed`, with the reason and its text: _"This game code wasn't found. It may have expired, ended, or been entered incorrectly."_, _"This game already has two players."_ or _"This game has already ended."_; the game page shows it with a **Back to lobby** button.

### Unexpected exceptions
Anything that escapes a handler (the catch-all in `onMessage`) goes through `sendInternalError(conn, e, context)` (an exception in the clock tick is only logged on the server):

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

`createGame`, `joinGame`, `abort` (the creator gives up a game nobody has joined - see *Aborting*), `resume` (a page takes its seat again, with `gameId` and `token` - see *One connection per seat*), `keepalive` (sent by the page every 25 seconds and answered with `pong`, so that an idle connection is not closed on the way), `boardEvent` (incl. cosmetic `DRAG_START` / `DRAG_HOVER`), `clockPress`, `opponentClockPressed` (the player pressed the OPPONENT's lever — see *Wrong clock press*), `offerDraw`, `acceptDraw`, `rejectDraw`, `claimDraw`, `cancelDrawClaim`, `resign`, `claimVictory` (see *Abandonment*), `rematchOffer`, `requestPgn`, `restorePosition`, `readyToContinue`; for advice, also from the start screen: `adviceOpen`, `adviceRequest`, `adviceAsk`, `adviceDelete` (see *Advice*).

### Outbound (server -> client)

`gameCreated`, `gameJoined`, `joinFailed` (`reason` `not_found` / `full` / `ended` with its text - see *Intentional user errors*), `gameAborted` (after `abort`: _"Game aborted."_; and to a creator whose waiting room expired: _"Game expired (no opponent joined)."_), `gameStarted`, `resync` (the whole state of the game to a page that has taken its seat again), `resumeFailed` / `resumeEnded` (the seat cannot be taken: the game is gone, or it has ended - see *Returning to a finished game*), `pong`, `move_accepted`, `opponentMoved` (with full board state), `clockUpdate` (white time, black time, side currently running), `opponentBoardEvent` (for real-time mirroring), `illegal_move`, `touch_move_violation`, `released_piece_violation`, `incomplete_move`, `illegal_move_game_lost`, `restoreRequired` (also the form in which a ruling during play - see *Mid-Play Interventions* - reaches the player), `positionRestored`, `waitingForReady`, `waitingForOpponentReady`, `gameResumed`, `opponentClockPressed` (to the player who pressed the opponent's lever: the admonishment), `drawOffered`, `drawOfferSent` (to the offerer: _"Draw offer sent."_), `drawOfferInvalidated`, `drawOfferExpired` (to a player whose own offer replaced an outdated offer of the opponent: close the panel), `drawRejected`, `drawAcceptRejected`, `wrongTimeDrawOffer`, `repeatedDrawOffer`, `drawClaimResult` (incl. `invalidMove` / `mustExecuteMove` / `wrongTime` / `repeatClaim` — the latter two mark procedural rejections after which the client keeps the claim buttons enabled, see A-003/A-004 in `docs/fide-deviations.md`), `drawClaimOpponent` (per-player split: opponent-side notification of the claim event; NOT sent when a rejected claim converts to a draw offer — then `drawOffered` carries the claim-specific message instead), `opponentInfo` (PASSIVE opponent notification — face-to-face principle: things the opponent would see happen at a real board but must not act on, e.g. a wrong-time draw claim, an illegal/touch/released-piece intervention against the player on move, or its warning; rendered in the info window below the clock, never in the arbiter message window), `gameEnded`, `rematchOfferSent` / `rematchOffered` / `rematchStarted` / `rematchUnavailable` (see *Rematch* below; the last one when the opponent has left: _"A rematch is no longer available - your opponent left the game."_), `pgn`, `error` (with optional `devDetail` for unexpected exceptions), `opponentDisconnected` (with `abandonInMs` — the client shows a countdown plus the Claim-victory button), `opponentReconnected` (clears the countdown), `sessionReplaced` (to a window whose seat was taken over by another window of the same player, see *One connection per seat*), `clockRestarted` (the pause after a wrong clock press is over; only the arbiter message changes, with `style: "error"` when it repeats the warning), `boardMarks` (`marks`: list of `{square, color}` with `color` `green` or `red`; the complete set of circles on the board, an empty list removes them — see *Circles on the board*), `clockPressHeard` (no content; a lever that was up was pressed down, sent to both players before everything else the press causes — see *Sounds*). For advice: `adviceSession`, `adviceRequestResult`, `adviceAnswer`, `adviceRefused`, `adviceDeleted`, `adviceUnavailable` (see *Advice*).

Three names that older versions of this list carried are not sent: `boardUpdate`, `revert_opponent_piece` and `revert_restoration` (the page still has handlers for them), and `position_change`, which is the internal type of a ruling during play and goes out as `restoreRequired`.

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

**Returning to a finished game**: a `resume` into an ENDED game gives no seat back - the connection is not attached to the room, the opponent is told nothing, and the returning player cannot move, request a rematch or take any other gameplay action. Instead of the former refusal it is answered with `resumeEnded`: the game code, the player's colour, the board as it stood at the end, the final clock times, the time control, and under `result` the same announcement both players got with `gameEnded`. The page shows the board, the times and the result panel, the arbiter's sentence for the ending where there is one (*"You left the game and lose."*, *"You have been checkmated."*) and else *"This game has already ended."*, with gameplay and rematch controls disabled and a **Back to lobby** button. When advice is enabled, both advisers remain available on this reloaded board. App advice works as usual. The arbiter receives the authenticated player's side and the finished game's record. The server continues to enforce that player's conduct count and any conversation closure from the same game. Advice grants no gameplay seat and sends no notification to the opponent. This serves the player who reloads the page after the game (before, the joiner's page came back with an empty board and the creator's page created a new game) and the leaver of an adjudicated game, whose closed tab never received `gameEnded`. The page marks the stored seat as ended, which takes the game off the start screen's "Return to game". A wrong token still gets `resumeFailed`; so does a game that the server has removed (30 minutes after the end, once both players are gone). Reconnects into RUNNING games are unaffected.

**One connection per seat**: a `resume` attaches the new socket to the seat. If the previous socket of that seat is still open - the same player opened the game in a second window - it leaves the game: it receives `sessionReplaced` (*"This game is now open in another window. This window no longer takes part."*), the client freezes that window (board and every button disabled, no automatic reconnect; the stored seat stays, it belongs to the other window), and the server answers anything it still sends with *"You are not in a game."* The window opened last holds the seat. No game action is accepted from a connection that holds no seat, and a draw offer can be accepted or rejected only by the player it was made to - never for "no side".

#### Rematch (Lichess-style)

After a game has ENDED normally (any result — not an aborted challenge), both result panels show a **Rematch** button. `rematchOffer` from one player marks the offer on the room and acks the offerer (`rematchOfferSent` — button frozen as "Rematch offered"); the opponent receives `rematchOffered` and their button starts **blinking**. When the opponent presses their button too (the same `rematchOffer` message — the server resolves offer-then-accept, race-safe per room), the rematch starts: `rematchStarted` goes to each player with their NEW side, their existing reconnect token, board, `havingMove`, and `timeControlLabel`. The token follows its player across the colour swap, so losing that message during a connection drop does not prevent resuming the new game. `resync` includes the current side and token; the client saves that identity and restores the active game UI. The rematch reuses the room and game id: **same time control and settings, same starting position (original FEN for custom games), colours swapped**. It counts as a new game in the usage log (create + join). A `rematchOffer` before the game has ended is rejected with an error. **No rematch after an abandonment**: the opponent is gone, so the client hides the Rematch button for `ABANDONMENT` endings and the server refuses such offers ("A rematch is not available - your opponent left the game.").

For `move_accepted`, the `move` block carries `from`, `to`, `piece`. **Castling moves** additionally carry `castling: KING_SIDE | QUEEN_SIDE`; their `from`/`to` are resolved to the king's actual squares (the `MoveSpecification` from/to of a castling move are `Square.NONE`, which would otherwise crash on `getName()`).

For `gameJoined` and `gameStarted`, a `havingMove` field carries the side to move at game start (necessary for custom-FEN games where Black may be to move first).

For `gameCreated`, `gameJoined`, and `resync`, a `timeControlLabel` field carries the server-rendered display label of the game's time control with its FIDE discipline, e.g. `5+3 • Blitz` (FIDE Appendices A/B: initial time + 60× increment — blitz ≤ 10 min, rapid < 60 min, classical otherwise). The client shows it verbatim below the clock.

### Severity / `style` field

The colour of the arbiter panel has two marked states: `error` (red, bold) for a call against the player, and `info` (yellow) for an instruction; everything else is shown in the plain colour of the panel. (`warning` and `success` are named in the code, but the page has no colour for them.) The arbiter responses to the player on move (`illegal_move`, `touch_move_violation`, `released_piece_violation`, `incomplete_move`, `illegal_move_game_lost`, `move_accepted`) carry a `style` field; for most of them the page sets the colour itself from the type of the message. The opponent is told of these rulings with `opponentInfo`, in the info window below the clock, which has no `style`. The typed `MessageKey` infrastructure (slice 1) carries `MessageSeverity` per key so the server's `style` value is derived rather than hard-coded.

---

## Architecture

- **Separate Maven project** (`otb-chess`) depending on **ashlar-chess** (the version is set in `pom.xml`).
- **All business logic in Java.** Frontend is thin presentation only.
- **Java built-in `HttpServer`** on port **8080** (`OTB_HTTP_PORT`) for static files and the small endpoints `/api/validateFen`, `/api/advice`, `/api/health` and `/api/version`.
- **Java-WebSocket library** on port **8081** (`OTB_WS_PORT`) for two-player real-time communication.
- **Gson** for JSON serialization.
- The server is single-process; sessions are kept in memory and identified by the 12-character game code.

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
- `TestMessageConverter` -- round-trip serialization, edge cases.
- `TestGameWebSocketServer` -- typed `ArbiterResponse` rendering, opponent-message-not-derived-from-player-prose regression test.

---

## Known Regression Prevention

Each row names a verification path: an automated test (where applicable) or a manual check. The rows flagged "manual" are from the time before the browser suite existed (Playwright, `tests/e2e/*.spec.ts`); they have not been given a browser test since.

| Bug | Root cause | Verification |
|---|---|---|
| Board flip loses pieces | `buildBoard()` replaced state before saving | Manual (frontend) |
| Second player can't see moves | Lobby created the game on a separate WebSocket | Manual (frontend flow fix) |
| `NONE`-to-`NONE` update error | Old `StaticPosition.createChangedPosition` rejected no-op updates; the post-Ashlar `BitboardPositions` overlay applies them harmlessly | Automated -- `TestMessageConverter.testRoundTripPositionWithManyEmptySquares` |
| Touch-move not recognising castling | Castling `fromSquare` is `NONE` | Automated -- `TestTouchMoveEvaluator.testCastlingSatisfiesKingTouchObligation` |
| Failed castling double-punishment | Released-piece rule fired on king release in addition to failed-castling | Automated -- `TestTouchMoveEvaluator.testFailedCastlingAttemptWithNoKingMovesDoesNotBindRook`, `TestArbiterEngine.testFailedCastlingAttemptWithNoKingMovesAllowsAnyLegalMoveEvenWhenRookCanMove` |
| Castling broadcast crash with `NonePointerException` | `MoveSpecification.from/toSquare` are `Square.NONE` for castling; `Square.NONE.getName()` throws | Manual -- safeguarded by the `spec.isCastling()` branch in `sendArbiterResponse` |
| Flag-fall LCD shows `0:01` | Final `clockUpdate` was sent after `gameEnded` | Manual |
| Auto-end incremented illegal-move counter | `evaluateForAutoEnd` was reusing `evaluateClockPress` | Automated -- `TestGameSessionFlow` (released-piece interaction tests) |
| Invalid SAN in a claim leaked parser wording or trapped the player in the SAN panel | Draw claim manager strips parser internals; client closes the SAN panel because no legal intended move was presented and the claim is not considered | Automated -- `TestDrawClaimManager.testInvalidClaimMoveMessageHidesParserInternals`, `TestGameSession.testInvalidSanClaimIsNotConsideredAndDoesNotLockClaimsForThisTurn`, focused claims e2e |
| Misleading "put the king back" on castling-released-piece | Generic released-piece message used regardless of castling commitment | Automated -- `TestArbiterEngine.testReleasedPieceViolationCastlingRookMovedToWrongSquare` |
| Asymmetric clock-press latency on opening | `isDeadPositionFull()` (deep CUA) ran on every legal-completing event and clock press | Automated -- replaced with `isInsufficientMaterial()`; visible speed-up in `TestGameSession` |
| Opponent claim message derived from player text | `formatOpponentIllegalMove` did `String.replace`-based pronoun rewriting on already-rendered prose | Automated -- `TestGameWebSocketServer.testOpponentIllegalMoveMessageUsesOpponentReasonNotPlayerMessage` |
| Claim-accepted text duplicated under result panel | `GameResult.description` reused the long claim-accepted text | Automated -- `TestGameSession.testAcceptedClaimCarriesShortGameEndDescriptionAndPerPlayerMessages` |
| Second draw claim on same move silently allowed | No per-turn ledger | Automated -- `TestGameSession.testRepeatClaimOnSameMoveEscalatesToGameLoss` |
| Rejected claim didn't become a draw offer | No conversion path from `DrawClaimResult` to `DrawOfferManager` | Automated -- `TestGameSession.testRejectedClaimRegistersDrawOfferToOpponent` |
| Castling accepted after an earlier touch of another piece | King-then-rook castling commitment ignored own/opponent touches made before the king (only rook-first was guarded); no independent check of accepted moves | Automated -- `TestGameSessionFlow.knightTouchedInIllegalMoveStillBindsWhenCastlingAfterRestoration`, `TestTouchMoveEvaluator`, `TestFirstTouchInvariant`, touch-move e2e |
| Held piece listed as captured on the opponent's screen | `DRAG_START` empties the source square on the observer's board and `recomputeSideArea` derives off-board pieces from the board | Automated -- `opponent-drag.spec.ts` (client-only fix) |
| Illegal move hidden behind a released-piece violation | A release counted as a legal move when only the released piece matched it, ignoring a piece displaced earlier (`Ke1-b1` then `Ra1-c1`); the restore target was the illegal board itself, so no penalty and nothing to revert | Automated -- `TestArbiterEngine` (release-binding tests), `TestGameSessionFlow.beginnerCastlingWithKingOnB1IsIllegalMoveThenQueensideCastlingIsRequired`, `TestRestoreTargetInvariant`, `rules-extra.spec.ts` |
| Internal exceptions leaked technical text into the arbiter panel | Catch-all sent raw `e.getMessage()` to the client | Manual -- `sendInternalError` separates friendly `message` from `devDetail`; verified via dev console |

---

## Spec-driven implementation follow-ups

These are gaps where the **specification above already prescribes a behaviour** that the implementation does not yet match. Each item is a code-change TODO, not a spec ambiguity. (Two earlier items are done and were taken off this list on 2026-12-01: the combined touch-move obligations, `TouchMoveType.SPECIFIC_CAPTURE` with its tests in `TestTouchMoveEvaluator`, and the reconnect after a disconnect, see *One connection per seat* and *Abandonment*.)

1. **King-cannot-be-captured immediate intervention.** *(Capture-by-Removal section.)* Today, dragging the opponent's king off the board is silently allowed; the resulting position fires the generic illegal-move flow only at clock press. The arbiter should intervene immediately on king removal with: _"You are not allowed to remove the opponent's king from the board. Please restore."_
2. **Piece-displacement detection.** *(Capture-by-Removal -- "Side note".)* When the player removes an opponent piece without subsequently moving onto its square, the spec calls for a specific message naming the removed piece and asking the player to either complete the capture or restore. Today the generic illegal-move message fires.
3. **Custom-FEN UX cue** - partly done. *(Game Setup -- "Starting position FEN".)* A note under the FEN field now always says that the creator is given the side to move. Still open: a sign at the side selector itself when a FEN is entered (disabling it, or marking the choice as overridden).
4. **Centralised messages -- slice 2.** *(Architecture -- "Centralised messages".)* Game-flow / draw-offer / draw-claim / game-result strings are still inline literals. The follow-up slice finishes the migration and removes the transitional `CUSTOM_*` keys.

## Open Items (future modes / nice-to-haves)

These are not gaps against the current spec but planned future work.

1. **Practice mode** -- more lenient, immediate helpful feedback.
2. **Tournament mode without arbiter** -- player must claim illegal moves; touch-move self-enforced. The owner's vision of it is written down in [`docs/future-ideas.md`](docs/future-ideas.md) (*Playing without an arbiter, and calling one*).
3. **Move history display** -- step-through with arbiter interventions.
