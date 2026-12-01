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

## Resolution

Checked and addressed on 2026-12-01, on `jadoube` after `095280f`. Every finding was confirmed against the code. Each fix has a Java test and a browser journey that replays the reproduction above.

| Finding | Outcome | Pinned by |
|---|---|---|
| P1 — A late J'adoube cancels a touch | Fixed. The server decides at the pickup (`DRAG_START`) whether a piece is adjusted (`GameRoom.pickUp`). J'adoube with a piece in the hand arms nothing and is not announced. The page ignores the button while a piece is held. | `TestFreePlacementServer.jadoubeSaidWithThePieceAlreadyInTheHandComesTooLate`, `jadoube.spec.ts` |
| P2 — The arbiter offers a square it will reject | Fixed. With a move owed, `GameSession.bindingInForce` keeps only that move and its square. The call and the blue circle name d1 alone. A rook set on d2 all the same gets the existing ruling for a move that is not the owed one, with Revert. | `TestUnclearBindingRulings.withAMoveOwedTheCallNamesOnlyTheSquareOfThatMove`, `free-placement.spec.ts` |
| P2 — A half-removed victim carried farther | Fixed. `PlacementBoard.settle` judges such a piece by the square it stood on: carried off it, the release is a moved opponent's piece, ruled on at once. The capture was made when the capturing piece was set down, so the Revert leaves the board as the capture does and the clock press accepts it. | `TestPlacementBoard`, `TestFreePlacementServer.theVictimCarriedFartherAfterTheCapturerStandsOnItsSquareIsAMovedOpponentPiece`, `free-placement.spec.ts` |
| P2 — A delayed acknowledgement prevents a valid draw claim | Fixed. The page takes a piece picked up between the press and the answer as adjusted and settles it when the answer arrives (`Game.settleUnconfirmedAdjustment`). The server answers every press, also one that arms nothing. | `TestFreePlacementServer.aJadoubeThatIsNotTakenIsAnsweredAllTheSame`, `jadoube.spec.ts` (answers delayed by 650 ms) |
| P2 — A reconnect leaves the J'adoube button disabled | Fixed. Every free-placement resync carries the state, also when nothing is said. | `TestFreePlacementServer.aPageThatOnlyLostItsConnectionIsToldThatJadoubeIsOver`, `jadoube.spec.ts` |
| P3 — The loss message misstates what the player did | Fixed. The three texts say that the number of unclear placements that loses the game was reached; none speaks of a repetition or of the clock. | `TestUnclearBindingRulings.theLossForUnclearPlacementsSaysThatTheLimitWasReached`, `free-placement.spec.ts` |
| Fuzzer seed 26325 | Confirmed as a fault of the fuzzer. `RuleFuzzer.plan` kept a square it had just repaired among the squares to take pieces from. Corrected; the seed is clean. | the run below |

The fuzzer now also plays what the review found by hand: J'adoube said with a piece in the hand, and a page that lost only its connection and kept what it showed.

### Found while checking the review

Two faults of the same kind as the findings, not in the review:

| Fault | Outcome | Pinned by |
|---|---|---|
| A page that reconnects or is reloaded inside the short pause for a call had a usable board: the snapshot unlocked it, and the server refused every release. (Listed as a known gap until now.) | Fixed. After the snapshot the player to move is sent the call again, which locks the board until the clock restarts. | `TestFreePlacementServer.aPageThatComesBackInsideThePauseForACallIsToldTheCallAndStaysLocked`, `free-placement.spec.ts` |
| A call that came with a draw offer told the opponent *"Your opponent pressed the clock ..."*. No clock was pressed, and the offer is dropped without a word. | Fixed. The opponent reads *"Your opponent left a piece not clearly on a square."* | `TestFreePlacementServer.aDrawOfferWithAnUnclearPieceIsRuledOnLikeAClockPress`, `free-placement.spec.ts` |

### Verification after the fixes (macOS)

| Check | Result |
|---|---|
| Java suite | 674 run, 0 failures, 4 skipped (the Windows-only launcher tests) |
| Touch-move oracle | 33,793 cases, zero differences |
| Fuzzer, centred pieces | 20,000 games, no finding |
| Fuzzer, centred versus clear free placement | 10,000 games, 4,189,065 messages, zero differences |
| Fuzzer, free placement | 30,000 games, no finding |
| Playwright against the rebuilt server, both projects | 349 passed, 1 skipped (the Windows launcher spec), no retries |

The figures are those of the last run, with the two further faults fixed as well. Nothing of this was run on Windows after the fixes.
