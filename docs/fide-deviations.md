# FIDE Deviations and Arbiter Policy Encodings

This document tracks where the otb-chess's behaviour intentionally departs from the FIDE Laws of Chess (2023 edition), and where it encodes specific arbiter judgments that FIDE leaves to the human arbiter.

It complements [`SPECIFICATION.md`](../SPECIFICATION.md), which describes what the system does. This file describes how that behaviour relates to FIDE — for the audience of advanced players, arbiters, and programmers who care about the exact gap.

Two sections:

- **Deviations** (D-###) — places we behave differently from FIDE.
- **Arbiter Policy Encodings** (A-###) — places where FIDE delegates to arbiter judgment, and we have encoded a specific policy.

Each deviation entry includes a *Path to compliance* sub-section so the route to closing the gap (if and when worth it) lives next to the rationale for the gap.

---

## Deviations

### D-001 — Clock-press as the move boundary

**FIDE**: Article 4.7 / 6.2.1 — a move is *made* when the piece is released on a legal square. Pressing the clock *completes* the move (a later, distinct event). The opponent's rights ("having the move") begin at *made*, not at *completed*.

**What we do**: The system conflates *made* and *completed* into a single event = clock-press. The window between piece-release and clock-press doesn't exist in our state model.

**Consequences**:

- **C1** — During the gap between piece-release and clock-press, the opponent's board is frozen. Black cannot start their move while White is mid-clock-press.
- **C2** — During the same gap, the opponent cannot make a draw claim (threefold or 50-move). FIDE allows the opponent's "having the move" rights — including these claims — to begin at piece-release. We don't.

**Practical impact**: Matters only in seconds-tight blitz, where the gap is large enough relative to remaining time to be exploited. Negligible in classical and rapid; non-existent in correspondence.

**Rationale**: Implementing the FIDE boundary requires a `pendingClockPress` state between "move made" and "clock pressed", with all of FIDE's "having the move" rights transitioning at the earlier event. The cost — a state-model branch in every relevant component (clock, move handler, draw machinery) — is high relative to the practical benefit.

**Path to compliance**:

1. Introduce a `pendingClockPress` state per side that becomes active when the piece is released on a legal square.
2. All "having the move" rights flip at this state transition (board unfreezes for opponent, claim window opens, etc.).
3. Clock-press remains the time-accounting boundary — no change there.
4. Decide whether to honour FIDE compliance only for legal-pending-moves or also during illegal-move correction windows. The legal-only case is enough to be FIDE-compliant in spirit; the illegal-being-corrected case is genuinely UX-only.

**Beyond practical scope**: Even with full implementation, FIDE's physical-board freedom permits things our digital system never models. Example: Black moving a piece while White is mid-correction of an illegal move — Article 11.5 territory ("annoying the opponent"), no specific rule against. Our system prevents this by construction. **It's a deliberate scope limit, not a deviation we're trying to fix.** Full FIDE faithfulness for OTB *physical* behaviour is out of reach for any digital system.

---

### D-004 — J'adoube / piece adjustment

**FIDE**:

- Article 4.2.1 — *"Only the player having the move may adjust one or more pieces on their squares, provided that he/she first expresses his/her intention (for example by saying 'j'adoube' or 'I adjust')."*
- Article 4.2.2 — Any other physical contact (except clearly accidental) is intent-to-move.

**What we do** (since 0.6.0, in a game with free placement of the pieces; requirement [E-005](enhancements.md#e-005--free-placement-of-the-pieces-and-jadoube)): the player to move presses the **J'adoube** button. Both players read *"White: J'adoube."* The next piece the player picks up - an own one or one of the opponent - is adjusted on its square and is not touched. Every other pick-up is a touch, as before. See [`SPECIFICATION.md`](../SPECIFICATION.md), *J'adoube*.

Until 0.5.1 no J'adoube existed: every contact with a piece was a touch, and there was nothing to adjust, because every piece was centred on its square.

**What remains of the deviation**:

- **One J'adoube, one piece.** FIDE allows "one or more pieces" after one announcement. We ask for the button before each piece, so that it is always clear which contact is the adjustment.
- **An adjustment must not leave the piece worse placed** (the owner, 2026-12-21). One that would leave it farther from the centre of its square than it was, or with its foot over the foot of another piece, is undone without penalty. The Arbiters' Manual says the same of what J'adoube is for: Article 4.2.1 may only be used to correct displaced pieces, normally to centre a piece. FIDE does not make the arbiter undo anything.
- **In a pause nobody can adjust**; the arbiter says so to the player who presses the button. This is no deviation: only the player whose clock is running may adjust the pieces (Article 6.2.5), and in a pause no clock is running.
- **A piece that lies across a border cannot be adjusted.** The adjusted piece has to stand clearly on a square and stay on it. A piece that lies between squares is no adjustment but an unfinished placement, ruled on by [A-012](#a-012--a-piece-that-is-not-clearly-on-a-square). At a real board J'adoube is exactly how such a piece is put right.
- **"Clearly accidental contact" does not exist.** The board cannot tell an accident from intent: without J'adoube every pick-up is a touch.
- **The announcement is a button**, shown to both players as a line of text. Nothing is spoken.
- **With free placement switched off** there is no J'adoube. The pieces are centred, so there is nothing to adjust, and every contact is a touch as until 0.5.1.

**Where the Laws leave the penalty to the arbiter** - J'adoube in the opponent's time, and adjusting without J'adoube - see [A-013](#a-013--jadoube-at-the-wrong-time-and-adjusting-without-jadoube).

**Path to compliance**: allow one J'adoube to cover several pieces until the next move or touch, and allow it for a piece that lies across a border. Both were left out on purpose for the first version; neither is planned.

---

## Arbiter Policy Encodings

FIDE's Article 11.5 and 12.9 give the arbiter judgment over distraction, annoying offers, and similar behaviours, with a list of permitted penalties. A digital system has no human arbiter — these judgments must be encoded as policy. This section documents those encodings.

### A-001 — Draw-offer abuse threshold

**FIDE**: Article 11.5 forbids "unreasonable offers of a draw"; Article 12.9 lists penalties (warning → time penalty → opponent point increase → game lost), with the choice and threshold left to the arbiter.

**Our policy**: Wrong-time presses of the draw-offer button (i.e., outside the gap between making one's own move and pressing the clock) escalate — **counted per player PER MOVE**, never carrying over to the next move (a wrong-time offer is only *semi*-illegal: per FIDE 9.1.2.1 the offer itself is valid, only the timing is admonishable — unlike the explicitly forbidden wrong-time *claims* of A-003, whose counts persist):

1. **First wrong-time offer of the move**: a REAL offer — forwarded to the opponent (who can accept or reject it), with a procedural note to the offerer ("…The offer still counts as a draw offer.").
2. **Second on the same move**: **not considered** — NOT forwarded (the opponent already had the first one). Offerer: *"You are again offering a draw at the wrong time. This offer was not considered. Warning: your next draw offer on this move loses the game."* The opponent sees it passively (info window): offered again, not considered, warned.
3. **Third on the same move**: **loss of the game** (`WRONG_TIME_OFFER_GAME_LOST`), with the A-00x-style personalised messages.

**Rationale**: Arbiter judgment must be encoded into a digital system; an explicit threshold is more transparent than a fuzzy heuristic. The per-move reset reflects the semi-legal nature of the offence: every move starts with a fresh, genuine right to offer.

**Offers before both players have made a move**: FIDE 5.2.3 allows a draw by agreement only *"provided both players have made at least one move"*. An offer made before that is not valid at all, so the arbiter declares it not valid at once to both players and does not forward it - an arbiter at the board would intervene the same way rather than let the opponent answer an offer that cannot be accepted. Such offers are counted on the same per-move ladder: the first is declared not valid, the second on the same move is not considered and brings the warning, the third loses the game (`WRONG_TIME_OFFER_GAME_LOST`). This holds also for an early offer made the right way, with the move before the clock press. A rejected draw claim (FIDE 9.5) is likewise no draw offer before both players have moved.

**Note**: Apart from that, this policy applies only to wrong-time offers. Repeated offers at the recommended time are not currently penalized — see [E-002](enhancements.md#e-002) for the open question of whether they should be.

---

### A-002 — Draw-offer invalidation: asymmetric policy for correct-time vs. wrong-time offers

**FIDE**: Article 9.1.2.1 — *"the offer cannot be withdrawn and remains valid until the opponent accepts it, rejects it orally, rejects it by touching a piece with the intention of moving or capturing it, or the game is concluded in some other way."*

The trigger is **"touching a piece with the intention of moving or capturing it."** Intention is unknowable to a digital system, so we encode two heuristics — one for each offer-time class.

**Our policy (asymmetric)**:

| Offer made at | Invalidated by | Rationale |
|---|---|---|
| **Correct time** (after opponent's own move, before clock-press) | First TOUCH (CLICK or DRAG_*) on any piece | The recipient was waiting on a clean board state. Any piece interaction marks the resumption of their own move-formation, which FIDE treats as rejection. |
| **Wrong time** (anytime else, e.g. mid-thinking on the recipient's own move) | Move MADE — i.e. a legal release per FIDE 4.7 | The recipient was already mid-deliberation when the offer arrived; touching pieces while deciding is normal play, not rejection. Only completing a move actually constitutes a response. |

**Where in code**: [`GameWebSocketServer.java`](../src/main/java/io/github/dlbbld/otbchess/server/GameWebSocketServer.java) (search "Correct-time offer" / "Wrong-time offer").

**Rationale**: The asymmetry encodes "intention to move" reasonably for the two contexts. A correct-time offer interrupts a moment of stillness; the recipient's first touch is intentional and committal. A wrong-time offer arrives during active play; the recipient may touch many pieces while thinking before committing, and only a *completed* move signals decision.

**Acknowledged tension**: A wrong-time offer plus a recipient who has already released a move (per FIDE 4.7) but hasn't pressed the clock is currently rejected by the system as "too late to accept." This is a side effect of [D-001](#d-001-clock-press-as-the-move-boundary): in our model the move is "made" only at clock-press, so the post-release / pre-clock-press window is unreachable for offer acceptance. A FIDE-strict implementation would allow acceptance up to clock-press.

---

### A-003 — Wrong-time draw-claim escalation

**FIDE**: Articles 9.2 / 9.3 — a draw claim (threefold repetition / 50-move rule) can only be made by the player **having the move**. (An *offer* is different: possible at any time, covered by A-001/A-002.) FIDE itself has no penalty ladder for claiming out of turn; an arbiter would simply say "it's not your move" and, on repetition, escalate under Articles 11.5 / 12.9.

**Our policy**: Mirrors [A-001](#a-001-draw-offer-abuse-threshold). The claim buttons stay **enabled** for the player not having the move (teaching philosophy: the player may make the fault and learn from the response). Wrong-time claims then escalate, counted per player across the whole game:

1. First claim: rejected — "You cannot claim a draw when not having the move."
2. Second claim: same rejection plus a warning — the next wrong-time claim loses the game.
3. Third claim: **loss of the game**. The offender is told they were warned; the opponent is told the game was lost by repeated wrong-time claims despite warnings.

**The count accumulates across different moves.** The three claims need not happen during the same opponent move: e.g. Black claims while White is on move 10 (rejection), again while White is on move 12 (warning), and again while White is on move 15 — Black loses. The counter never resets during the game; a warning, once given, stands.

The first two presses inform the opponent **passively** (face-to-face principle: at a real board they would see the claim happen) via the info window below the clock — visible, but requiring no action. Only the game-ending third press produces a message in the standard arbiter window.

**Where in code**: [`GameSession.claimDraw`](../src/main/java/io/github/dlbbld/otbchess/game/GameSession.java) (search "WRONG_TIME_CLAIM_LIMIT"); the client keeps the buttons enabled via the `wrongTime` flag on `drawClaimResult`; the passive notification travels as `opponentInfo`.

**Rationale**: Same as A-001 — arbiter judgment must be encoded, an explicit three-strike threshold is transparent, and disabling the buttons would prevent the fault instead of teaching from it.

---

### A-004 — Repeat-claim (same move) escalation

**FIDE**: Articles 9.2 / 9.3 — one draw claim per move. FIDE has no penalty ladder for claiming twice on the same move; an arbiter would refuse and, on repetition, escalate under Articles 11.5 / 12.9.

**Our policy**: Mirrors [A-003](#a-003--wrong-time-draw-claim-escalation), with one step less: the player's FIRST claim on the move was legitimate, so the first repeat already carries the warning.

1. First claim on a move: processed on the merits (FIDE 9.2/9.3). If rejected, it is forwarded to the opponent as a draw offer per FIDE 9.5 — announced to the opponent with what actually happened ("your opponent claimed a draw by …, but the claim is not valid. It still counts as a draw offer. Do you accept the draw?"), not a bare "your opponent offers a draw".
2. Second claim on the same move: rejected with a warning — the next repeat loses the game.
3. Next repeat (any move; the warning, once given, stands): **loss of the game**. The offender is told they were warned; the opponent is told the game was lost by repeated claims on the same move.

The claim buttons stay **enabled** throughout; violations are counted per player across the whole game. A legitimate single claim on a later move is never a violation. The warning informs the opponent **passively** (info window below the clock, no action required); only the game-ending repeat produces a message in the standard arbiter window.

**Where in code**: [`GameSession.claimDraw`](../src/main/java/io/github/dlbbld/otbchess/game/GameSession.java) (search "REPEAT_CLAIM_VIOLATION_LIMIT"); the client keeps the buttons enabled via the `repeatClaim` flag on `drawClaimResult`; the passive notification travels as `opponentInfo`.

**Rationale**: Same as A-001/A-003. The warning comes one step earlier than in A-003 because the player has already exercised their legitimate claim on that move — the repeat is unambiguous.

---

### A-005 — Claim-after-touch escalation (FIDE 9.4)

**FIDE**: Article 9.4 — the player loses the right to claim under 9.2/9.3 once they have touched a piece with the intention of moving it. In our model, any board interaction this turn (CLICK, DRAG, REMOVE, RESTORE) counts as a touch, so this also covers the window where the player has already **made their move on the board but not yet pressed the clock**. FIDE has no penalty ladder for insisting; an arbiter would refuse and, on repetition, escalate under Articles 11.5 / 12.9.

**Our policy**: EXACTLY the [A-003](#a-003--wrong-time-draw-claim-escalation) ladder, applied to the on-move player who claims after touching a piece:

1. First claim: rejected — "You cannot claim a draw after touching or moving a piece on this move (FIDE 9.4). Claims must be made before any piece interaction."
2. Second claim: same rejection plus a warning — the next claim after touching a piece loses the game.
3. Third claim: **loss of the game**. The offender is told they were warned; the opponent is told the game was lost by repeated claims after touching a piece.

As with A-003, **the count accumulates across different moves** and never resets. The claim buttons stay **enabled**; the first two presses inform the opponent **passively** (info window below the clock); only the game-ending third press produces a message in the standard arbiter window. With-move claim buttons skip the SAN prompt once a piece has been touched (the claim is rejected regardless of any move).

**Where in code**: [`GameSession.claimDraw`](../src/main/java/io/github/dlbbld/otbchess/game/GameSession.java) (search "AFTER_TOUCH_CLAIM_LIMIT"); the client routes it via the same `wrongTime` flag as A-003 and tracks `touchedThisTurn` to skip the SAN prompt.

**Rationale**: Same as A-003 — the two are the same offence ("claiming at a procedurally wrong moment") on either side of the clock press.

---

### A-006 — Wrong clock press (pressing the opponent's clock) escalation

**FIDE**: Article 6.2.4 forbids operating the opponent's clock ("A player must press his/her clock with the same hand…"; handling the clock improperly falls under 12.9 penalties). On a physical clock, pressing the opponent's lever is *possible* — and this board models the real world, so the press is allowed and the arbiter reacts.

**Physical semantics**: the press registers only while the opponent's clock is RUNNING (their lever up). If their lever is already down, pressing it does nothing — silence, exactly like the real clock (this also covers presses during a pause).

**Our policy** (same three-step ladder as A-003/A-005, counted per player across the whole game):

1. First press: the arbiter **pauses the game** — offender: *"Please do not press your opponent's clock. The game is paused and will continue shortly."*; the opponent sees what happened passively (info window). After the admonishment pause (`OTB_WRONG_CLOCK_PAUSE_MS`, default 5 s) the interrupted clock restarts, and both players are told: the offender reads *"Clock restarted. Game continues."*, the opponent's info window says *"Your opponent pressed your clock. Your clock has restarted."*
2. Second press: same pause plus the warning — the next press loses the game. The warning is repeated in the restart message.
3. Third press: **loss of the game** (`WRONG_CLOCK_PRESS_GAME_LOST`). Offender: told they were warned and lose; opponent: *"Your opponent has, despite the warnings, repeatedly pressed your clock, and so has lost the game."*

While the admonishment pause lasts nothing is adjudicated, as in a restoration pause: a draw claim or a draw offer by either player is answered with *"The game is paused. Please wait until the clock restarts."* — no penalty time, no offer for the opponent, no step on a claim or offer ladder, and the one claim of the move is not used up.

**Where in code**: [`GameSession.pressOpponentClock`](../src/main/java/io/github/dlbbld/otbchess/game/GameSession.java) (search "WRONG_CLOCK_PRESS_LIMIT"); the server schedules the clock restart after the pause.

**Rationale**: Same as the other ladders — model the fault, teach through the arbiter's escalating response, encode the arbiter judgment as an explicit transparent threshold.

---

### A-007 — Moving an opponent's piece: escalation

**FIDE**: Article 4.1 — a player may only move their own pieces ("Each move must be played with one hand only"; touching/moving the opponent's pieces improperly falls under the arbiter's Article 11.5 / 12.9 judgment). Dragging an opponent's piece from square to square is never part of a legal move sequence in our event model (capture-by-removal uses REMOVE, restoration uses RESTORE_*).

**Our policy** (same three-step ladder as A-003/A-005/A-006, counted per player across the whole game):

1. First time: the arbiter **pauses the game** — offender: *"Position change: You moved an opponent's piece. That is not allowed. Please restore the position."* with the **Revert** flow; the clock restarts after the restoration (standard auto-resume). The opponent sees what happened passively (info window).
2. Second time: same, plus the warning — *"Warning: the next time you move an opponent's piece, you lose the game."*
3. Third time: **loss of the game** (`MOVED_OPPONENT_PIECE_GAME_LOST`). Offender: told they were warned and lose; opponent: *"Your opponent has, despite the warnings, repeatedly moved your pieces, and so has lost the game."*

**Where in code**: [`GameSession.escalateMovedOpponentPiece`](../src/main/java/io/github/dlbbld/otbchess/game/GameSession.java) (search "MOVED_OPPONENT_PIECE_LIMIT"), hooked into the mid-play validation; the passive opponent notice travels as `opponentInfo`.

**Rationale**: Same as the other ladders — the board models the physical world where the fault is possible; the arbiter teaches through escalation instead of making the fault impossible.

### A-008 — King and rook touched around an illegal king placement (FIDE 4.4.1 vs. 7.5.1)

**FIDE**: Article 4.4.1 — touching the king and a rook obliges castling on that side if it is legal. Article 7.5.1 — after an illegal move the position before it is reinstated, and "Articles 4.3 and 4.7" apply to the replacing move; 4.4 is not named. The Laws also do not say whether *moving* a piece counts as touching it for 4.4.1.

**The case**: after 1. b3 b6 2. Bb2 Bb7 3. Nc3 Nc6 4. e4 e5 5. Qh5 Qh4, a beginner "castles" with Ke1-b1, then Ra1-c1, and presses the clock.

**Our policy**:

1. The clock press is **one illegal move** with the standard penalty. The king's release on b1 is neither a legal move nor a castling start (the king was not released on c1), and the rook release on c1 is no legal move either, because the rook jumped the king already standing on b1. Nothing was committed under 4.7, and the Laws judge only the move completed by the clock press, so there is no separate "illegal king movement".
2. After the restoration, the king and rook touches still bind under **4.4.1**: White must castle queenside. A plain king move (Kd1, Ke2) is a touch-move violation.

**Rationale**: once the king's release on b1 has no effect of its own, what remains is the touch record — king first, then rook — with castling legal, which is exactly 4.4.1. Moving a piece includes touching it, and the specification already counts a drag as a touch for the king-then-rook rule. The literal reading of 7.5.1 (only 4.3: any king move, castling included) would need an exception no article mentions. Castling queenside is what the player was trying to do, so the stricter reading costs them nothing they intended.

**Where in code**: the 4.7 check is [`ArbiterEngine.isReleasePartOfLegalMove`](../src/main/java/io/github/dlbbld/otbchess/arbiter/ArbiterEngine.java) (a release binds only when the whole board matches the legal move); the castling obligation is [`TouchMoveEvaluator.findCastlingObligation`](../src/main/java/io/github/dlbbld/otbchess/touchmove/TouchMoveEvaluator.java). Pinned by `TestGameSessionFlow.beginnerCastlingWithKingOnB1IsIllegalMoveThenQueensideCastlingIsRequired` and the matching `rules-extra.spec.ts` journey.

---

### A-009 — Counter offer, and who may answer a draw offer

**FIDE**: Article 9.1.2.1 — an offer "cannot be withdrawn and remains valid until the opponent accepts it, rejects it orally, rejects it by touching a piece with the intention of moving or capturing it, or the game is concluded in some other way." The Laws do not say what happens when the opponent answers an offer with an offer of their own.

**Our policy**:

1. An offer made while the opponent's offer can still be accepted **is the acceptance** of that offer. The game is drawn by agreement. This holds at any moment at which Accept would work - also while the arbiter has stopped the clocks (a restoration, the pause after a wrong clock press), when a new offer of one's own is otherwise not considered. This includes the offer implied by a rejected draw claim (FIDE 9.5), and the answer to an offer the opponent made together with a move whose clock press is still outstanding.
2. Only the player the offer was made to can accept or reject it. The offering player can do neither, whatever button reaches the server.
3. A new offer that comes with an invalid move is not registered and leaves any pending offer alone.

**Rationale**: at a board, "I offer a draw" answered by "I offer a draw" is an agreement; no arbiter would let the second sentence cancel the first. The earlier behaviour kept one offer slot and overwrote it, so that each player waited for the other, the second player's panel accepted nothing ("You cannot accept your own draw offer"), and its Reject button withdrew the player's own offer while the opponent was told it had been rejected. An offer that can no longer be accepted (A-002) is different: there the second player has declined by moving, and their offer is a new one.

**Where in code**: `GameSession.answerOfferWithOffer`, `DrawOfferManager.canAccept` / `rejectDraw`. Pinned by `TestFourthPassRegressions`, `TestFourthPassServerRegressions` and `fourth-pass.spec.ts`; the offer-with-a-move case by `TestCloudReviewServerRegressions` and `cloud-review.spec.ts`.

---

### A-010 — A release and a touch are judged in the order they happened

**FIDE**: Article 4.3 (the first touched piece that can be moved or captured must be), 4.4.1 / 4.4.2 (king and rook), 4.7 (a piece released as a legal move or part of one cannot be moved to another square). The Laws state each rule on its own and do not rank them.

**Our policy**: the two rules are applied in the order in which the player acted.

1. A release binds under 4.7 only if it **honours the touch-move obligation already in force**. A pawn move made after another piece was touched, or a king put on c1 after the a1 rook was touched (4.4.2), commits to nothing: the touched piece still has to be moved, and the arbiter says so from the first ruling on. Such a king placement is answered with the touch-move ruling, not counted as an illegal move — the same leniency as for any started castling.
2. Once a release binds, **later touches change nothing**. A king released on g1 means kingside castling even if the a1 rook is touched or moved afterwards.
3. "Your move is final. Press the clock." is said only when the restored position is the completed move, so that the clock press is accepted. A started castling is restored without it.

**Rationale**: evaluated independently, the two rules could give opposite orders within one turn — "complete the castling by moving the rook from h1 to f1", then, when the player did exactly that, "please perform the castling move" meaning the other side. Whatever the ruling, the player must be able to follow it.

**Where in code**: `ArbiterEngine.findReleaseRuling` / `findBindingObligation`, `GameSession.isRestoredMoveFinal`. Pinned by `TestFourthPassRegressions` and `fourth-pass.spec.ts`; `RuleFuzzer` checks on random games that every instruction of the arbiter is accepted when followed.

### A-011 — Another piece moved instead of the touched one, illegally

**FIDE**: Article 4.3 — the first touched piece that can be moved must be moved. Article 7.5.1 — an illegal move is completed once the clock is pressed; the position before it is reinstated, and "Articles 4.3 and 4.7 apply to the move replacing the illegal move". Article 7.5.5 — the second completed illegal move loses the game. The Laws do not rank the two when a player touches one piece and then completes an illegal move with another: the move breaks 4.3, and with the clock pressed it is also a completed illegal move.

**The cases**, after 1. e4:

1. Black touches the knight on g8, plays the knight from b8 to b6 and presses the clock.
2. Black plays the knight from g8 to g6 and presses the clock (illegal move, 1st). The position is restored. Black now plays the knight from b8 to b6 and presses the clock.

**Our policy** (decided by the project owner on 2026-11-25): the touch came first, so the touch-move rule comes first. The knight on g8 was touched first and can move; a move of another piece is a **touch-move violation**, whether or not it would have been legal. The illegal move as such does not count: no illegal move is recorded, no time is added, and the arbiter asks for the knight on g8, which is circled in green. Until then both cases were counted as an illegal move - in case 2 the second one, which lost a default game.

**Limits**: an illegal move of the touched piece itself is an illegal move. A touch that binds to nothing - the touched piece has no legal move - leaves the legality of the move to decide. Whether a fresh illegal attempt in the same turn counts separately is not affected: it does (two presses without a move, or an illegal move of the touched piece repeated after the restoration).

**Where in code**: `ArbiterEngine.evaluateClockPress` (`leavesObligationUntouched`). Pinned by `TestArbiterEngine`, `TestTouchMoveAfterRestoration`, `TestBoardMarks` and `touch-move-after-revert.spec.ts`.

### A-012 — A piece that is not clearly on a square

**FIDE**: Article 7.4 — *"If a player displaces one or more pieces, he/she shall re-establish the correct position in his/her own time."* (7.4.1); if necessary the clock is paused and the arbiter is asked for assistance (7.4.2); *"The arbiter may penalise the player who displaces the pieces."* (7.4.3). FIDE's glossary gives "a rook partway between d1 and e1" as an example of a displaced piece (as printed in the Arbiters' Manual 2026). Article 4.7 — a piece released on a square, as a legal move or part of one, cannot be moved to another square on this move. The Laws do not say what a piece released *between* two squares binds the player to, nor how often a player may displace pieces before it costs more than a warning.

**Our policy** (decided by the project owner on 2026-11-25 and 2026-11-26, and changed by him on 2026-12-21; in a game with free placement of the pieces). Each piece stands on a foot, a circle of a fifth of the area of its image. There are three zones: the foot **inside** a square; the foot over a border by no more than a quarter of its width, where the piece is still **on its square**; and the foot farther over a border, where the piece lies **between squares** and is on none.

1. **The release between squares binds.** An own piece let go between squares counts as released on the squares its foot lies on: the player may only place it on one of them. If none of the squares gives a legal move, or one of them is the square the piece came from, the release binds to nothing and the piece is only touched. The first such release stands, as the first release does under 4.7.
2. **The arbiter speaks at the clock press**, not before: the board stays silent while the player handles the pieces. With a piece still between squares, the move is not made. The arbiter pauses the game, names the squares the piece may be placed on, and restarts the clock; the player places the piece properly **in their own time** (7.4.1) and presses again.
3. **The arbiter gives no hint on legality** (2026-12-21; before, he named only the squares that give a legal move). He names every square the piece lies on that is free or holds an opponent's piece - when at least one of them gives a legal move - and does not say which. A piece placed on a named square that gives no legal move is an illegal move (7.5). A square of an own piece is not named: everybody sees that the piece cannot stand there. That he names squares at all tells the player that one of them is legal; with none he names none.
4. **Every such clock press is a step on a ladder of three**, per player for the whole game: the call, the call with a warning, the loss of the game (`UNCLEAR_PLACEMENT_GAME_LOST`). No time is added and no illegal move is counted.
5. **A bound piece placed on a square that was not named** is called in the same way at the clock press, but does not count: it is the released-piece rule applied to the binding.
6. **An opponent's piece set down between squares while it is being captured** gets an instruction at once (*"Black's pawn is still on the board. To capture it, take it off the board. Otherwise put it back on d5."*), without pause and without a step. An exception to point 2: the opponent must not be left to think the piece was captured.
7. **A piece on its square, but not inside it** (2026-12-21). The move is made. At the clock press - when the move would be accepted - the arbiter pauses the game: *"Your pawn is on e4. Place it inside the square."* The turn does not pass; the player places the piece inside its square in their own time (7.4.1), without J'adoube because the arbiter asked for it, and presses again. A ladder of five: the call, the call, the call with the notice that the next time is a warning, the warning, the loss of the game (`NOT_INSIDE_SQUARE_GAME_LOST`). So every piece stands inside its square when a turn begins, and no player has to play around the other's careless placement.
8. **A piece knocked off** (2026-12-21). Two feet never overlap on the board, and nothing is pushed. A piece set down over the foot of another piece, without standing on its square, knocks that piece off: it goes to the side and is not captured. This is 7.4's displaced piece in its plainest form. The arbiter intervenes at once - a second exception to point 2, because a piece has left the board - pauses the game and asks for it to be put back (7.4.1): *"You knocked your pawn off d3. Put it back on d3."* A clock press without it being back gets the call again, and every call counts. A ladder of five (`KNOCKED_OFF_PIECE_GAME_LOST`): even an accident, repeated, disturbs the opponent.

**Where in code**: `PlacementMeasure`, `PlacementBoard`, `ArbiterEngine.findUnclearBinding`, `GameSession.ruleOnPlacement` (search "ruleOnUnclearPlacement", "ruleOnPiecesOverTheLine", "knockedOffCall"). Pinned by `TestPlacementMeasure`, `TestPlacementBoard`, `TestUnclearBinding`, `TestUnclearBindingRulings`, `TestJadoube`, `TestFreePlacementServer` and `free-placement.spec.ts`.

**Rationale**: 7.4.3 gives the arbiter the penalty and no scale. A ladder is the form every other repeated fault has here (A-003 to A-007). Losing the game for careless placement is harder than most arbiters would be; the ladders of five leave room for accidents. The lines between the zones are ours: a human arbiter would judge by eye. The middle zone exists so that a piece everybody takes to be on e4 is on e4, while its owner is still made to place it properly. The ladders have no setting; the numbers are the owner's.

### A-013 — J'adoube at the wrong time, and adjusting without J'adoube

**FIDE**: Article 4.2.1 — only the player having the move may adjust pieces, and only after expressing the intention. Article 4.2.2 — any other contact, unless clearly accidental, is intent. Article 4.3 — the touched piece must be moved or captured. The Arbiters' Manual adds that without the announcement the normal touch-move rules apply. The Laws name no penalty for saying J'adoube in the opponent's time, and none for handling a piece after the move is made, when touch-move has nothing left to bind; both fall to the arbiter (Articles 11.5, 12.9).

**Our policy** (decided by the project owner on 2026-11-25, and changed by him on 2026-12-21):

1. **J'adoube in the opponent's time**: nothing is adjusted and the game is not paused. A ladder of three, per player for the whole game: *"You can only adjust pieces in your own time."*, the same with *"Warning: the next time you lose the game."*, the loss of the game (`JADOUBE_WRONG_TIME_GAME_LOST`).
2. **A piece handled without J'adoube before the move is made** is touched (4.3), however badly it stood. Nothing is new here. This includes J'adoube said with the piece already in the hand: 4.2.1 asks the player to *first* express the intention, so nothing is armed and the piece is touched.
3. **A piece handled without J'adoube after the move is made** - the piece that was moved, another own one or one of the opponent: the arbiter intervenes at once and pauses the game for the call; the move stands. He judges what happened to the piece:
   - **touched** (picked up, or shifted by no more than 5 pixels), **adjusted** (shifted nearer to the centre of its square) or **moved around** (as far from the centre as before): *"You cannot touch pieces without saying J'adoube."*, *"You cannot adjust pieces without saying J'adoube."*, *"Do not move your pieces around."* The piece stays. A ladder of five (`ADJUSTED_WITHOUT_JADOUBE_GAME_LOST`).
   - **displaced** (shifted farther from the centre, or pushed off its square): *"You may not displace pieces."*, with *"Put your knight back on b1."* for a piece that is off its square, and *"You have already released your pawn on e4. Put it back on e4."* for the piece that was moved (4.7). This is unsporting - there is no reason to do it, and J'adoube would not have allowed it either: a ladder of three of its own (`DISPLACED_PIECE_GAME_LOST`).

"After the move is made" means: a legal move is completed on the board and only the clock press is left (the latched final move of the released-piece rule). This is FIDE's *made*, which [D-001](#d-001--clock-press-as-the-move-boundary) otherwise folds into the clock press. Under the Laws touch-move has nothing left to bind at that moment; that the arbiter intervenes against a mere touch is ours.

**Where in code**: `GameSession.pressJadoube`, `GameSession.ruleOnHandling`, `PlacementBoard.Release.handling`. Pinned by `TestJadoube`, `TestPlacementBoard`, `TestFreePlacementServer` and `jadoube.spec.ts`.

**Rationale**: until 0.5.1 a touch after the move was made had no consequence at all. With free placement it would become a way to straighten pieces without ever saying J'adoube, so the announcement would mean nothing. Point 1 follows the wrong-clock-press ladder (A-006) without its pause: nothing happened on the board that the opponent would have to be protected from.
