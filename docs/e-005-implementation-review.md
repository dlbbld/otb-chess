# Free placement and J'adoube implementation review

Reviewed `jadoube` at `af95fa7` on 2026-12-01. Keep the feature in beta while the findings below are open. The ordinary capture-first journey and board rim passed their browser tests. Six additional journeys reproduced the following problems on Windows.

## Player-visible findings

### P1 — A late J'adoube cancels a touch

Focus the J'adoube button with the keyboard. Pick up White's g1 knight, carry it to f3, then press Space while still holding it. On release, the knight goes back to g1 and the arbiter accepts e2–e4. The declaration came after the touch, so White owes a knight move. In `GameWebSocketServer.handleFreeBoardEvent`, decide whether the pickup is an adjustment when the player takes the piece in hand. Ignore a declaration made while it is held.

### P2 — The arbiter offers a square it will reject

Use starting FEN `4k3/8/8/8/3R4/8/8/4K3 w - - 0 1`. Claim the fifty-move rule with Rd1. After the rejection, release the d4 rook across d1 and d2 and press the clock. The arbiter offers both squares. Place the rook on d2 as instructed and press again. The arbiter requires Revert because White owes Rd1. In `GameSession.bindingInForce`, restrict the returned moves and squares to the owed move. The instruction and blue circles should identify only d1.

### P2 — A half-removed capture victim can be carried farther without a ruling

After 1.e4 d5, leave Black's pawn across d5 and e5, then place White's e4 pawn on d5. Pick up the black pawn again and release it across f5 and g5. Both players see it there and White's clock keeps running. Once White's pawn occupies d5, `PlacementBoard.settle` sees no counted square for the black pawn and skips the immediate moved-opponent-piece ruling. Use the victim's recorded origin, d5, to adjudicate the second release.

### P2 — A delayed acknowledgement prevents a valid draw claim

Use starting FEN `4k3/8/8/8/3R4/8/8/4K3 w - - 99 51`. With incoming messages to White delayed by 650 ms, click J'adoube and immediately straighten the d4 rook. The server accepts the adjustment. Now claim the fifty-move rule with an intended move. White is asked to enter the move in SAN, but the input stays hidden. In `Game.onBoardEvent`, the page records a touch before the declaration acknowledgement arrives. Reconcile that state with the server's adjustment decision so White can enter the move.

### P2 — A reconnect leaves the J'adoube button disabled

Let Black see White announce J'adoube, then interrupt Black's connection while keeping the page open. White uses the adjustment before Black reconnects. When White plays e4 and presses the clock, Black sees “Your turn” with J'adoube still disabled. `GameWebSocketServer.resumeSeat` sends the armed state only when it is true. Include the current value on every free-placement resync so the returning page can also clear it.

### P3 — The loss message misstates what the player did

Set the unclear-placement limit to one. Release White's e2 pawn across e4 and f4 and offer a draw. The score is correctly 0–1. Both players are told White repeatedly pressed the clock, although this was the first unclear placement and White only pressed Offer Draw. `Game.showGameResult` and the session result description should describe the triggering action and count, or simply say the configured limit was reached.

## Fuzzer seed 26325

The free-placement fuzzer reproduced its reported recovery loop. During recovery it put a black pawn on d4, then moved that pawn away while repairing another square. Starting from the same position, the server accepted …exd4 when the misplaced pieces were cleared before the required pieces were put back. Correct the order of operations in `RuleFuzzer.plan` and replay this seed.

## Verification at the reviewed commit

| Check | Result |
|---|---|
| Java suite on Windows | 664 passed |
| Playwright against the rebuilt server | 336 passed on the full run. A test-server outage interrupted six cases. All six passed on rerun. |
| Additional two-player browser journeys | Reproduced all six player-visible findings above |
| Touch-move oracle | 33,793 cases, zero differences |
| Centred versus clear free-placement comparison | 10,000 games and 4,186,395 messages, zero differences |
| Free-placement fuzzer | 30,000 games, with seed 26325 the sole finding |
