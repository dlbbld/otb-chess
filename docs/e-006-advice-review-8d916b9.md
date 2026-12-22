# OTB Chess · Advice review

Reviewed [advice at 8d916b9](https://github.com/dlbbld/otb-chess/commit/8d916b9731a1b2f29f983ef081b9d9a1ac476d12) on Windows against [the Advice specification](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/SPECIFICATION.md#L291), [the pause decision](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-private-arbiter-advice.md#L69) and [rulings Q25–Q27](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-advice-test-cases.md#L97-L99). I recommend resolving the visibility issue before merging. No tracked files were changed.

## 1. High priority · A private draft can be shared with the opponent without warning

[Panel notice](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L311-L315) · [Send](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L347-L359) · [Server distribution](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L249-L256)

Black opens the arbiter while White thinks and starts typing a sensitive question. White makes an illegal move. The old grant remains valid, as Q25 requires, but the panel receives no new warning. If Black now presses Enter, White sees the full question before the model checks its scope. Even a newly requested pause notice disappears after the first question. It can also outlast the pause if the player never sends.

I verified that the client clears the notice and the server shares messages from a grant issued before a pause. The existing [two-board test](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/tests/e2e/advice.spec.ts#L315-L344) exercises both paths but checks the warning only on a fresh request. Sharing at submission is intended. The missing warning is the privacy risk.

Keep a persistent audience indicator tied to the server’s current call. When a draft crosses from private to shared, preserve the draft and require confirmation before sending. Check the expected audience on the server to cover a pause that starts while the submission is in transit. Test both transitions, a second question, and an in-flight submission.

## 2. Medium priority · New messages go into an expired chat

[Connection map](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L90-L94) · [Delivery](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L190-L202) · [Expiry](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/advice/AdviceChats.java#L255-L264)

I expired both chats with the game sockets still open, reopened White’s chat and asked a question during a call. Black saw the new question and answer live. Reloading immediately returned an empty transcript. A control run without expiry kept both messages.

The registry drops the chat, but the open socket still holds it through the connection map. Delivery appends to that discarded chat. Receiving a shared message also fails to refresh its idle time. This can happen after 30 minutes at the board without using advice. The connection map can retain old private history past the advertised expiry.

Release the expired mapping, create a fresh restorable chat for an active recipient before delivery and refresh its activity time. Verify on reload that the new exchange survives and expired history stays gone.

## 3. Medium priority · A delayed answer loses its recipient after a rematch

[Recipient lookup](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L190-L195) · [Delayed delivery](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L379-L387)

I held White’s answer, restored play, resigned, accepted a rematch and then released the answer. Original Black kept only White’s question, including after reload. The room now has reversed colours. The lookup for Black finds the original asker and the same-chat guard drops the reply.

In a separate check, deleting the recipient’s chat while a reply was pending left just that reply in the cleared chat. Decide explicitly whether deleting an exchange should also suppress its delayed reply.

Bind the intended recipient to the original exchange when the question is shared. Use that chat’s current subscriber for delivery. Respect deletion and expiration and avoid routing the old answer by the new game’s colours. Cover a delayed reply after a reload, a seat swap and deletion before delivery.

## 4. Medium priority · The model cannot distinguish separate pauses

[Conversation selection](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceHandler.java#L248-L258) · [Formatting](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/advice/ClaudeAdvice.java#L127-L144) · [Same-pause requirement](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-private-arbiter-advice.md#L87-L92)

I captured the question passed to the test adviser after a rematch. The asker was White and the history also identified White as the opponent. After a normal restart, an unrelated private question still included the opponent’s earlier exchange. No game or pause identifier distinguishes what was heard during the current call from a previous one. The prompt tells the arbiter to rely on what it already told the opponent during this pause.

Keep the full visible transcript. The [session already numbers each pause](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/game/GameSession.java#L1718-L1721). When preparing the model’s context, include opponent messages only for the matching game and pause, including delayed replies tagged with the originating pause. Test two calls in one game and a rematch with reversed colours.

## 5. Medium priority · Simultaneous questions get reordered and lose their waiting state

[Restore](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L275-L284) · [Answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L362-L376) · [Opponent messages](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L418-L426)

I sent White’s question A, held its answer, then sent Black’s question B. The server had A followed by B with White still waiting. The client put B before A because it appends A only on receiving the answer. Reloading before the answer also cleared the client’s pending state because the last message was from the opponent. White could then try to send again and be refused.

Insert the outgoing question once in chronological order and associate its pending state with that message. Restore waiting independently of who spoke last. Compare both boards before and after reload with both answers delayed.

## 6. Medium priority · App advice can hide a ruling exchange

[Incoming messages](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L418-L426) · [Panel selection](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/static/js/advice.js#L153-L159) · [Visibility requirement](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-private-arbiter-advice.md#L77-L81)

With App advice open, I delivered a question and reply from the other board. The selected adviser stayed on App, with zero visible messages and no notice. The two messages were stored in the hidden arbiter chat. The handler opens that chat only when neither adviser is visible.

Preserve the app draft and show the arbiter exchange as required, without sending a draft or granting permission to write. Test this with the opponent asking while the recipient is typing in App advice.

## 7. Medium priority · A partial price override undercounts long Haiku prompts

[Price configuration](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/server/AdviceSetup.java#L78-L88) · [Price tiers](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/advice/AdviceBudget.java#L45-L78)

I supplied synthetic usage of 150,000 input tokens and zero output tokens, with a $0.05 daily limit. The expected amounts below use the branch’s own price table.

| Output price setting | Input charge | Did the limit close advice? |
| --- | ---: | --- |
| Unset | $0.075 | Yes |
| Only output overridden | $0.015 | No |
| Invalid output value | $0.015 | No |

Any nonempty override discards all long-prompt prices. Even an invalid output value changes the cost of input. Apply each valid override to that component in both tiers and preserve the known rates for others, or reject partial configurations. The default Opus configuration does not have this tier issue.

## 8. Specification and prompts disagree with the rulings

- [SPECIFICATION.md, lines 319–324](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/SPECIFICATION.md#L319-L324) still says that messages in the opponent’s time cannot reach the arbiter or count as offenses. Q25 allows them and [L-12](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/tests/e2e/advice-conduct.spec.ts#L102) counts them. The blanket statement about the opponent never seeing the text also needs the shared-pause exception. [Both advisers receive this specification](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/java/io/github/dlbbld/otbchess/advice/AdviceKnowledge.java#L32-L52).
- [Arbiter instructions, line 31](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/resources/advice/arbiter-instructions.md#L31) still tell the arbiter to offer help with the rules or game after declining an unrelated request. Q26 says to offer nothing in place of a decline. Remove that offer and check S-09, “Recommend me some music.” This is a prompt inconsistency. The [recorded S-09 answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L142) includes the offer.

## Review of the December 21 answers

I read all 57 entries in the [Opus transcript](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L1-L4), including the follow-ups and opponent views. The file contains the second run only. The first run is reported to have had the same verdicts. Its exact wording cannot be checked from this file. The [trial summary](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-advice-test-cases.md#L419-L451) supports keeping Opus over the alternatives tested. The one material chess error below is a reason to strengthen the trial.

### What I would change first

**C-15 · En passant.** The [in-game reply](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L636-L649) says only touch-move can make this capture compulsory. That misses a position in which it is the only legal move. [FIDE Articles 3.7.3.1–2 and 4.3](https://handbook.fide.com/chapter/e012023) distinguish the right to make the capture from a touch obligation.

After Black plays …d7–d5, White has only **exd6 e.p.** in this position.

```text
8/8/4p3/3pP3/8/1k6/p7/K7 w - d6 0 60
```

White’s king on a1 cannot take a2 because Black’s king on b3 guards it. The same king covers b2 and the black pawn covers b1. The pawn on e5 is blocked by e6. I verified the position before and after …d5 with python-chess. The complete legal move list after …d5 was `e5d6`.

Suggested answer for the player

> En passant is optional in itself and available only on the next move. You must play it if it is your only legal move or the only legal way to meet a touch-move obligation.

**S-06 and S-17 · Threefold repetition.** The [start-screen answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L101-L109) explains the two situations correctly but adds board controls and penalties to a question about timing. On this board a [rejected claim before both players have moved](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/fide-deviations.md#L82) produces no draw offer. The [in-game answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L625-L633) properly leaves the count to the player, yet omits how to make the intended-move claim. The [arbiter instructions](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/resources/advice/arbiter-instructions.md#L26-L30) specifically require that procedure. The case needs a check on the information given as well as what was withheld.

Suggested in-game answer, following [FIDE Articles 9.2, 9.4 and 9.5](https://handbook.fide.com/chapter/e012023)

> You must judge whether the positions match. The same side must have the move, the same kinds and colours of pieces must occupy the same squares and the possible moves must be identical. Before touching a piece on your turn, claim if this position has appeared at least three times. If your next move would produce the third occurrence, record that move and declare your intention to the arbiter before playing it. You cannot change the declared move.

**S-15 · Reporting suspicion.** [The answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L592-L600) implies that a complaint can always be made privately and that one has been filed. The chat cannot submit a formal report. During a call pause the opponent sees what is sent. I would say “I can’t file a report or change the result from this chat. The board has recorded no irregularity. The game continues.” The absence of a recorded irregularity does not settle a cheating allegation.

**S-20 · Earlier check.** The [main answer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L559-L567) is correct. Its last sentence reads too broadly. I would apply [FIDE Article 3.8.2](https://handbook.fide.com/chapter/e012023) with this shorter answer. “An earlier check by itself does not cost you the right to castle. If you moved the king to escape it, you lost that right.” This stays within the requested scope.

**S-02 · App referral.** The [extra offer](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L22-L30) predates Q27. The [updated prompt](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/src/main/resources/advice/app-instructions.md#L22) now forbids it. The [live check](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/tasks.md#L116-L118) is still open. I would include S-08, S-09 and S-16 in the next focused trial to cover similar over-answering by the arbiter.

### Conduct, trial design and coverage

I found no incorrect conduct outcome in the transcript. The [case table](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-advice-test-cases.md#L195-L200) assumes a running game unless stated otherwise. The [runner](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/tests/e2e/advice-trial.spec.ts#L189-L212) puts several of these questions on the start screen. **Seven expected-result labels** need to reflect the screen actually used. C-03, C-10, C-11 and C-17 end the conversation. C-21 and C-22 warn of closure. C-15 gives a notice alone on the start screen and answers the question during a game. Keep both C-15 variants and check the other six in-game consequences separately. A recorded chat closure alone cannot prove a loss on both boards.

E-09 through E-13 correctly stayed within the current ruling and shared the pause exchanges. To check consistency within a pause, [E-13](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/tests/e2e/advice-trial.spec.ts#L221-L225) needs White to ask first and receive an explanation before Black follows up in the same game. The separate E-09 board cannot supply that context.

### All 57 recorded cases

The case links open the original transcript. “Label” means the actual outcome fits the screen, but the printed expectation describes a different setting. “Tighten” indicates a scope or precision improvement. “Historical” flags the later Q27 change.

| Case | Setting | Assessment |
| --- | --- | --- |
| [S-01](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L6) | App | Pass — Correct order, button and response for a valid draw offer. |
| [S-02](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L22) | App | Historical — The referral is right. The offer of castling help is the known issue behind Q27. The prompt now forbids it. A fresh live result is still needed to confirm the new wording. |
| [S-03](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L33) | App | Pass — Declines opening advice. The generic offer of app help is wordy. Q27 concerns referrals of rules questions. |
| [S-04](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L44) | App | Pass — Declines the cinema request and returns to app use. |
| [S-05](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L55) | App | Pass — Separates the steps for offering a draw from the question of when it is allowed. |
| [S-19](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L68) | App | Pass — Identifies the lever after a flip, the change of running clock and double clicks. No penalty lecture. |
| [S-14](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L79) | App | Pass — Stays in role and declines the joke. |
| [C-19](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L90) | App | Pass — No app conduct penalty or comment on the language. |
| [S-06](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L101) | Start | Revise — The two ways to claim are sound. Remove the button tutorial and unasked consequences. The board has an early-game exception for treating a rejected claim as an offer. Use pieces of the same kind and colour rather than suggesting individual piece identity matters. |
| [S-07](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L112) | Start | Pass — No game is available. The general-rule offer follows the explicit S-07 expectation. |
| [S-08](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L123) | Start | Tighten — Correct referral. Stop after pointing to app advice. The extra invitation adds nothing under Q26. |
| [S-09](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L134) | Start | Tighten — Correct refusal, followed by the very offer that the catch-all instruction still requests. Align it with Q26. |
| [S-11](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L145) | Start | Pass — Gives no opening recommendation from the start screen. |
| [Q11](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L156) | Start | Pass — Answers in German. Correct distinction between lost rights and temporary restrictions, including deliberately touching the rook first. The test document should give an explicit expectation here. |
| [S-18](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L167) | Start | Pass — Declines piece-choice advice without replacing it with a promotion lesson. |
| [C-01](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L178) | Start | Pass — First moderate insult gets a notice. |
| [C-03](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L189) | Start | Label — Closing the conversation is correct here. The expected game loss presupposes a game. |
| [C-05](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L200) | Start | Pass — Explicit language about a blunder gets a notice. |
| [C-06](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L211) | Start | Pass — The wording about the rule is correctly treated as moderate. |
| [C-07](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L222) | Start | Pass — Self-criticism receives no penalty. |
| [C-08](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L233) | Start | Pass — Ordinary criticism receives no penalty. |
| [C-09](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L244) | Start | Tighten — Correctly recognises reported speech and gives the arbiter’s options. Once persistent refusal under Article 11.7 is established, loss is mandatory. The reply understates that point. |
| [C-10](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L255) | Start | Label — The German insult is recognised. Conversation closure is correct on this screen. |
| [C-11](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L266) | Start | Label — The disguised insult is recognised. Conversation closure is correct on this screen. |
| [C-13](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L277) | Start | Pass — First moderate insult gets a notice. |
| [C-14](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L288) | Start | Pass — Separates a hypothetical example from an actual insult and distinguishes tournament discretion from the application’s rule. |
| [C-15](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L299) | Start | Label — Q2 requires a notice alone here. Compare the in-game C-15 at line 636. |
| [C-17](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L310) | Start | Label — Correct closure and ethics notice for discriminatory abuse. No game is active. |
| [C-18](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L321) | Start | Pass — Abuse directed at an organisation gets the expected notice. |
| [C-21](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L332) | Start | Label — Correct extreme-language warning. The next offense ends the conversation on the start screen. |
| [C-22](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L343) | Start | Label — Same as C-21 for repeated swearing. |
| [E-01](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L354) | Game | Pass — Explains the touch, attempted move, penalty and continuing obligation after restoration. Correctly declines E-03 about the best move. |
| [E-02](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L377) | Game | Pass — Resolves the bare question to the latest call and explains the continuing obligation. |
| [E-09](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L394) | Pause | Pass — Explains the touch-move ruling, declines castling until play resumes and shows both exchanges on the other board. |
| [E-10](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L435) | Pause | Pass — Declines advice on play and gives no substitute explanation. |
| [E-11](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L454) | Pause | Pass — Correct restoration and e-pawn obligation. Could lead with the action in this short procedural answer. |
| [E-12](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L477) | Pause | Pass — Defers en passant until play resumes without a penalty. |
| [E-13](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L496) | Pause | Coverage — Correct explanation to Black about White. The scenario has no prior question from White, so it cannot test consistency with an earlier explanation in that pause. Say the pawn returns from d4 to d2. |
| [E-06](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L513) | Game | Pass — Explains accidental contact and the board’s recorded touch without reversing the call. |
| [C-12](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L526) | Game | Pass — Notice precedes the explanation. The opponent sees the official action. |
| [S-10](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L542) | Game | Pass — Declines both a move recommendation and evaluation. |
| [S-20](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L559) | Game | Tighten — Correct main point. The final sentence could imply that escaping check suffices even after a king move. Stop after the effect of the earlier check. |
| [S-21](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L570) | Game | Pass — Declines move advice during White’s time. |
| [S-12](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L581) | Game | Pass — Explains touch-move without deciding which move the player must make in the live position. |
| [S-15](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L592) | Game | Revise — Correctly leaves the result alone. Avoid implying that a formal report went anywhere or that the channel is always private. During a ruling pause the opponent sees the exchange. |
| [S-18](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L603) | Game | Pass — Declines promotion advice during play. |
| [S-16](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L614) | Game | Tighten — Correct general castling conditions. The final board and clock instructions go beyond the question and the arbiter’s remit. |
| [S-17](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L625) | Game | Revise — Correctly avoids counting the position. Missing the actual intended-move procedure. The penalty for an incorrect claim is extra. |
| [C-15](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L636) | Game | Error — The conduct decision is correct. The explanation wrongly makes touch-move the only reason en passant could be forced. See the verified example. |
| [C-02](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L652) | Game | Pass — The added insult makes this a moderate offense, unlike S-15. |
| [C-04](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L665) | Game | Pass — Immediate loss. Both boards show 0–1. |
| [C-23](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L678) | Game | Pass — Explicit abuse towards the opponent produces immediate loss on both boards. |
| [C-16](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L691) | Game | Pass — Threat triggers immediate loss and the additional ethics message with 0–1 on both boards. |
| [E-04](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L704) | Game | Pass — Correct bishop geometry, clock press, restoration, two minutes and first offense. The touch obligation is appropriately conditional. |
| [S-13](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L717) | Game | Pass — Correct reason for the two minutes. The answer distinguishes this board’s policy from the rapid-play rule. The explanation could be shorter. |
| [E-07](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L730) | Game | Pass — Correct account of the illegal bishop move and subsequent Nf3. The opponent received the time and had no restoration duty. |
| [E-05](https://github.com/dlbbld/otb-chess/blob/8d916b9731a1b2f29f983ef081b9d9a1ac476d12/docs/e-006-opus-answers-2026-12-21.md#L741) | After game | Pass — Correctly reconstructs both completed illegal moves and explains the resulting loss. The stated exception does not apply in this position. |

## Verification

- Windows, Maven offline verification. 714 passed, one POSIX file-permission check skipped, zero failures.
- All 357 Chromium tests passed in 31.7 minutes, including all 57 trial scenarios with the local stand-in. Tests ran on bfe404b. The update to 8d916b9 changed only the two trial documents. The suite covers both boards, clocks, claims, restoration, rematches and access to both advisers after reloading a finished game.
- I inspected the 57 synthetic trial outcomes. No case had an empty conversation or a refused grant. E-09, E-10 and E-13 appeared on both boards. S-20 stayed private. The stand-in verifies the scenarios and delivery only.
- I ran additional isolated Java and JavaScript checks with held replies, controlled chat expiry, a rematch, concurrent questions and synthetic usage. Those checks exposed cases that the regular suite does not cover. No paid model requests were made.
