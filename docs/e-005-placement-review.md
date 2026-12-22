# E-005 follow-up review of free placement and J'adoube

Reviewed `jadoube` at `2bb7839` on Windows, 2026-12-22. Scope covers the changes since the
[first implementation review](e-005-implementation-review.md), especially `5487004` and
`2bb7839`. I used the [revised rules](../SPECIFICATION.md#free-placement-of-the-pieces-and-jadoube),
the [owner's December decisions](enhancements.md) and [section 9 of the plan](e-005-implementation-plan.md).
Line numbers refer to the reviewed commit.

**Hold the release.** One case can cost a player the game for following the arbiter's instruction.
Another lets a player avoid a loss for repeated handling.
Three further findings concern the new placement rules. Two more affect existing interactions
with claims and rematches. I reproduced all seven in Chromium using two players and the packaged
server. This report leaves the implementation unchanged.

## 1. P1 — Finishing a requested correction can lose the game

1. Play e2–e4, releasing the pawn 24 pixels to the right of the centre of e4 on a 64-pixel square.
2. For the loss case, click the g1 knight four times without J'adoube, waiting for each restart.
   White receives the handling warning. Skip this step to see just the erroneous call.
3. Press the clock. The arbiter asks White to place the pawn inside e4 (R1).
4. After the restart, move it five pixels towards the centre. Both points are over the line.
   The page still reports `data-inside="false"`. Now centre the pawn without pressing the clock again.

The last action counts as an adjustment without J'adoube (R3). With the warning, White loses
0–1. Both releases were part of the correction the arbiter requested. The player should be
able to press the clock and pass the turn.

`PlacementBoard.settle` (426–431) removes the exemption on any clear placement on e4.
R1 already starts with a clear placement. The same exemption also suppresses displacement
when the pawn goes to a different square. I moved it e4–e5–e6–e5–e4 after the R1 call
without a single R4 call, and the server accepted e4.

**Fix and test.** Distinguish a request to come fully inside the square from a request to
return to a square. Keep the R1 exemption through the partial correction, end it inside e4,
and apply the ordinary displacement rule when the pawn is carried to e5. Test both directions.

## 2. P1 — A usable board during a pause bypasses the penalties

Press the clock without moving from the starting position. During the five-second pause,
play e4 and click g1 five times. Wait for the restart and press the clock. White gets
the original illegal-move warning and e4 is accepted. In a control game with the clock
running, those same five clicks after e4 lose the game.

I also dropped the g1 knight 0.41 squares to the right of the centre of f2 during this pause.
The pawn went to the side on both boards. No knock-off call followed. I moved the knight to f3,
put the pawn back and the server accepted Nf3 after the restart.

The specification deliberately keeps the board usable in this pause. `GameWebSocketServer`
(734, 822–827) processes the releases. `GameSession.ruleOnHandling` (753) skips them because
`isPausedForARuling` (1056–1058) includes every stopped clock.

**Fix and test.** Keep the permitted move during the pause. Apply the handling and knock-off
rules to each accepted release. When a new call supersedes the original pause, verify that
the old timer cannot restart the clock early. Check the first call, both panels and the
eventual loss as well as a clean e4 during the pause.

## 3. P2 — The arbiter names a square forbidden by touch-move

Start from `4k3/8/8/8/8/8/6K1/R1n5 w - - 0 1`. Release Ra1 halfway between c1 and c2.
Click Black's knight on c1, then press the clock. The arbiter names c1 and c2 and both
are circled. Follow the instruction by placing the rook on c2. The next press gives a
touch-move violation requiring Rxc1 and restoration. Touching the knight first also produces
both choices. Choosing c1 succeeds.

The revised R2 deliberately includes illegal destinations when legality alone distinguishes
them. Here the separate obligation to capture the knight determines the destination.
`ArbiterEngine.bind` (738–784) and `bindingUnder` (820–843) look for a reduction in the
set of legal moves. Rxc1 was already the only legal candidate, so that set stays the same.

**Fix and test.** Apply a compulsory capture to the named squares and blue circles even
when the set of legal moves is unchanged. Cover both touch orders. Retain the existing
empty c1/c2 test, where both squares should be named.

## 4. P2 — Manual restoration replaces a missing pawn automatically

Knock the f2 pawn off with the g1 knight as in finding 2, this time with the clock running.
After the call, place the knight on f3. Leave f2 at the side. Move Black's d7 pawn to
d6 to trigger restoration. Return only that pawn to d7 by hand. Without pressing Revert,
both boards jump from 31 to 32 pieces and the arbiter says the position is restored.

`PlacementBoard.countedPosition` (217–228) correctly includes the missing pawn for chess
purposes. `GameWebSocketServer` (810–816, 1922–1929) uses that position to complete manual
restoration and `arrange` supplies the pawn. The manual restoration rule requires every
piece to be physically back.

**Fix and test.** Require an empty knock-off list as well as a matching clear position
before completing restoration by hand. Check that returning f2 completes it and that
explicit Revert can still put all missing pieces back immediately.

## 5. P3 — One knock-off is reported as repeated accidents

Knock the f2 pawn off once, finish Nf3 and leave the pawn at the side. Press the clock four times,
waiting for the restarts. The five calls and the loss are correct under the revised rule.
Both players are told White repeatedly knocked pieces off the board, although only one
piece was knocked off once. The manual also omits the repeated presses from its explanation.

**Fix and test.** In `GameSession` (565–567, 585–586), `static/js/game.js` (1084–1090)
and `MANUAL.md` (113), explain that each renewed call for an outstanding piece counts.
Use wording that covers both repeated accidents and leaving a piece off. Check the reason
and both messages after one accident followed by four presses or offers.

## Two additional findings in existing code paths

### 6. P2 — Returning a spare to the side prevents a valid claim

From `4k3/8/8/8/3R4/8/8/4K3 w - - 99 51`, pick up a white pawn from the side and
release it outside the board. Choose the fifty-move claim **with a move**. The arbiter
asks for a move in SAN but the input is hidden. In the control game, entering Rd1 draws.

`static/js/board.js` (417, 437–446) sends a pickup for the spare and returns without a
release. `static/js/game.js` (1291–1305, 1484–1491) records a touch and skips the prompt.
The server received no chess action. Defer counting a spare until it is actually placed.
Test the cancelled drag followed by Rd1 and keep the restriction for a genuine touch.

### 7. P2 — A floating pawn survives into the rematch

As White, move Black's e7 pawn to e5 three times, using Revert and waiting for the restart
after each of the first two. White correctly loses. White shows 32 board pieces, Black
shows 31 and a floating pawn. Start a rematch. The former Black player sees 32 board
pieces **plus** the floating pawn, still visible after playing e4 and pressing the clock.

`GameWebSocketServer.ruleOnBoardEvent` (1081–1089, 1142) returns on game end before
forwarding the release. The previous pickup remains on the other page. Clear the drag
and synchronize the final position on both pages. Clear any floating piece before a
rematch replaces the board. Extend `opponent-piece.spec.ts` to check actual rendered
pieces and zero visible `.opponent-floating-piece` elements through the rematch.

## Checks and scope

- All six original regressions passed. The touch-move case in
  finding 3 is separate from the earlier rejected-claim case. Finding 6 involves a
  cancelled spare, independently of the delayed J'adoube acknowledgement.
- I replayed the half-removed victim from `4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1`.
  Releasing Black's pawn 0.41 squares towards e5 gave both players the immediate notice.
  Placing White's pawn on d5 overlapped the victim and completed the capture correctly.
- For a game-ending release, I played b6, ...h6 and Qb7# from
  `k7/4Q2p/2K5/1P6/8/8/8/8 w - - 0 1`. The queen overlapped the b6 pawn
  (b6 shifted 0.26 towards b7, Qb7 shifted 0.36 towards b6). The server gave mate
  immediately and put the pawn back. I would keep mate first and document that priority
  for simultaneous knock-offs. I have treated this as a policy clarification.
- Windows `mvn -o -B package` passed all 712 tests with no skips. The touch-move oracle
  found no mismatches in 33,793 trials. The earlier free-placement fuzzer seed 26325
  completed without a finding. This was a targeted replay of the seed.
- Windows `npx playwright test --reporter=line` passed all 359 tests against the rebuilt
  server in 31.8 minutes, including both placement modes and the Windows launcher test.
  I ran both suites because the changes span clock handover, restoration and shared board state.
- The extra two-player probes were exploratory. Each fix should include a Java regression
  and a Playwright journey exercising the steps above. Manual testing through
  `start.bat` remains a separate release check.
