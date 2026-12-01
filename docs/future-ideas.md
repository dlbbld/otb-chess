# Future Ideas (Speculative)

Directions OTB Chess could grow beyond currently-planned scope. Distinct from [`enhancements.md`](enhancements.md) (smaller, more committed improvements) and from [`SPECIFICATION.md`](../SPECIFICATION.md)'s "Spec-driven implementation follow-ups" / "Open Items (future modes / nice-to-haves)" sections (concrete, scheduled work). This file is where ideas live before they earn a "yes, let's do that" decision.

Companion: [`SPECIFICATION.md`](../SPECIFICATION.md) for current behaviour, [`design-principles.md`](design-principles.md) for the project values these ideas express.

---

## A permissive "crazy chessboard" mode

OTB Chess models the board's *technical posture*: it observes silently and doesn't enforce rules during play. As scope grows toward modelling more of over-the-board chess's untidy social reality (distraction, complaint, arbiter judgement, freak cases), one speculative direction is a **"crazy chessboard"** mode — a board that lets players do everything, including the weird and unwise things that physical chess silently permits and FIDE only loosely constrains.

Such a mode would mark a shift in framing: from "minimal enforcement" toward "celebrated freedom + structured consequence." Not decided, just on the table.

---

## Distraction and complaint mechanics

Today the board handles distraction passively: FIDE Article 11.5 ("It is forbidden to distract or annoy the opponent") is encoded only via the wrong-time-draw-offer escalation ([A-001](fide-deviations.md#a-001)). A richer model would put distraction itself into the player's hands — and matching counter-tools into the opponent's.

### Distraction actions (offender side)

- **Knock piece on table** — button plays a knock sound on the opponent's audio output.
- **Repeated knocking** — rhythmic action with accumulating audible loudness.
- **Foot-tapping** — alternative sound, same shape.
- Each action carries (or accumulates) a **loudness** value.

### Complaint (target side)

- **"I'm being distracted"** button summons the virtual arbiter.
- The arbiter reads the offender's recent loudness history and decides:
  - Below threshold: complaint dismissed ("the arbiter doesn't see anything wrong").
  - At threshold: warning to the offender.
  - Above threshold: escalating Article 12.9 penalties — time penalty, point loss, game forfeit.

### Configurability

- Thresholds adjustable per game: "strict arbitration" vs "tolerant."
- Off by default in tournament-style play; opt-in for "crazy chessboard" mode.

### Rationale

Most chess software treats the player as a move-input device; rules happen *to* them. Modelling distraction-and-complaint as first-class actions surfaces the social fabric of OTB play and gives the player explicit standing (Core Principle #9 in [`SPECIFICATION.md`](../SPECIFICATION.md)) — the right to push back, to dispute, to call the arbiter. Whether or not this ships, the framing is what distinguishes the otb-chess from every other digital chess UI.

If injustice happens, the player has standing to insist on redress. That's the underlying value.

---

## Playing without an arbiter, and calling one (the owner's vision)

Written down on 2026-12-01 as the project owner dictated it. It is a dream, not a plan: one point is not solved, and it does not have to be perfect.

### The idea

Entering a game, the players choose: **with arbiter** or **without arbiter**.

- **With arbiter** is the application as it is today: the board watches everything and makes the arbiter's calls by itself.
- **Without arbiter** mirrors over-the-board chess as it is mostly played: two players, a board, a clock, and nobody watching. The board lets everything happen and says nothing. When there is a problem, a player **stops the clock and calls the arbiter**.

### What it is for

The point is psychological, and it is why this interests the owner so much: **if something goes wrong, you have to complain, and at the right moment.** Whoever does not claim in time gets into trouble that cannot be undone. Chess can teach that - to bring a problem to an authority, which then has to judge by the rules. Over the board this is a real skill; an application that makes every call by itself never asks for it.

### How a claim is handled

The arbiter who is called has **seen nothing**: it has not watched the game and knows nothing of it.

Example, touch-move. A player sees the opponent touch a piece and move another one.

1. The player stops the clock and calls the arbiter: "My opponent touched that piece. He must move it."
2. The arbiter asks the other player: "Is that true?"
3. If the player **admits** it, the piece must be moved. If the player **denies** it, it need not - the arbiter has only the word of the two.
4. The claimant can then request a **"video consultation"**. That is the board's own record of the game: everything the board registered, which is complete knowledge of what happened.
5. The ruling follows the record. If the piece was touched, it must be moved - and the player who denied it has **lied**: a warning, and the next such offense loses the game. Lying is always a major offense, but one lie does not end the game; that would also be boring.

The same routine for an illegal move: first the players are asked whether they admit to having made this and that move, and the ruling follows; if they cannot say, do not know or disagree, there is the video proof.

### The unsolved point: without an arbiter, anything can be played

Without an arbiter the players can move the pieces in any way. In reality they do nothing crazy, but they can. A player can capture the opponent's king; then there is one king on the board, or none, and the position is illegal.

What makes this hard is how the Laws treat an illegal move that nobody claims:

- In standard chess an illegal move is undone and play resumes from the position before it, with the penalty (Article 7.5).
- In rapid and blitz without adequate supervision, an illegal move that the opponent does not claim **before making their own next move stands**, and the game goes on (Appendix A.5.2, and B.3 for blitz). The same holds for a clock pressed without a move (7.5.3): unclaimed, it is gone. In the owner's judgement FIDE decided this so that rapid and blitz games make progress.

So illegal positions can be on the board and stay there, and it can become chaotic. If the king is captured and the opponent does not complain, the situation is absurd and cannot be managed; if the opponent complains, it is put right and the game continues normally. That is exactly the lesson: **it is so important to claim.**

How the application should deal with a game that has run into an illegal position nobody claimed is not known yet.

### Why it is technically hard

The two modes behave differently in their logic, yet they share almost all of it: the board, the record, the rules by which a claim is judged. Building them as two branches of one application is the difficult part.

### Notes for whoever takes this up (not decisions)

- The "video" exists already: the record of the game ([`GameRecord`](../src/main/java/io/github/dlbbld/otbchess/game/GameRecord.java)) holds every touch, move, clock press and call, and the arbiter adviser of E-006 is given it. The rulings exist as well: the arbiter engine decides today what a claim would be judged by. What is new is *when* it speaks - only when called - and the hearing of the two players before the record is consulted.
- The ladder for lying could follow the one for offensive behaviour ([A-013](fide-deviations.md)): a warning, then the loss of the game, counted per player and per game.
- Stopping the clock to call the arbiter is what the Laws provide (Article 6.11.2); the mode with arbiter deliberately does not allow it ([A-012](fide-deviations.md)).
- For positions the Laws did not foresee they give two footholds: the arbiter who finds both kings in check, or a pawn on its last rank, waits for the next move and then declares the game drawn if the position is still illegal (Appendix A.5.4); and the Preface asks for a decision by analogy where no article fits. A game without a king is not covered by either.
- The rules engine works on legal positions. A game that continues from an illegal position needs a board that can hold any position, and a decision on which rules still apply to it.
- Related ideas above: the permissive "crazy chessboard" mode, and the complaint mechanics.

