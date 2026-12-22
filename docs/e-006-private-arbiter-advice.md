# E-006 — Private arbiter advice during either player's time

**Owner decision of 15 December 2026 · Implemented on `advice` on 15 December 2026** (Java and Playwright
tests as listed under Acceptance; the real model not yet asked about the new situations).

Either player may ask the arbiter a rules question while either clock runs. The conversation
is private and the game continues. When the arbiter pauses the game for a call, either player
may ask about that call only, and each player sees what the opponent asks the arbiter in that
pause and what the arbiter answers: both players are at the board while the arbiter has stopped
the clocks. Each player keeps their own chat; there is no group chat.

## Why

[FIDE Laws of Chess](https://handbook.fide.com/chapter/E012023), Article 11.9, gives players
the right to ask for an explanation of the Laws without specifying whose turn it must be.
Article 11.2.3.2 requires permission to leave the playing area when having the move. A player
can still approach an arbiter elsewhere in the playing area. A private conversation models
that situation and avoids distracting the opponent (Articles 11.5 and 12.2.4).

Under Articles 6.11.2–6.11.4 the arbiter judges whether a pause to seek assistance was justified.
OTB Chess keeps the clock running for ordinary questions. Formal claims and rulings follow
their own clock procedures. These are the owner's application decisions. Any subsequent
official clarification can be reviewed separately.

## When either player may ask

| State | Arbiter advice |
| --- | --- |
| Start screen or waiting for an opponent | General rules questions |
| White's or Black's clock running | General rules questions and explanations of calls in this game |
| Clocks paused by the arbiter for a call | Only the call that caused the current pause and its consequences; each player also sees the opponent's questions and the arbiter's answers of the pause |
| Game ended, including a reloaded result | General rules questions and explanations from the finished game |

The server decides access and the scope of each question using the game state at submission.
Keep the existing advice switch, authentication, conversation closures, usage limits and
one outstanding question per adviser. App advice keeps its existing application-only scope.

### While a clock runs

- The player requests advice using the arbiter icon. Keep the requirement for a granted
  request before sending a question. **Explain the call** requests advice and asks in one
  action, including when a call was made against a player during the opponent's turn.
- Keep an open conversation and its unsent draft through either player's clock press and
  turn changes. Never send a draft automatically. Deliver a pending answer even if the turn
  changes. A player can ask follow-up questions without requesting advice again each turn.
- Remove the own-move refusal, the wait for the player's turn, the automatic retry on that
  turn and the associated notices. Check both the request and the submission paths.
- Asking, waiting and answering leave clocks and play running normally. A flag can fall
  while an answer is pending. Keep existing adjudication and game-result handling.

### While the arbiter has paused the game

Build on [Q24](e-006-advice-test-cases.md) in commit `7d1d79d`. Preserve its restriction to
the current call and extend access to **both players**, including the opponent of the
player who received the ruling. Use the actual call and the asking player's side so that
the explanation identifies the correct player.

- Explain the applicable rule, what the board registered, the reason for the ruling,
  the consequences and how play continues, as relevant to the question.
- During a touch-move pause, answer “Why must I move the pawn I touched?”, “What if the
  touched piece has no legal move?” and “Why must I restore the position?” Decline
  “How do I castle?” and “How does threefold repetition work?” politely. An unrelated
  question by itself incurs no conduct penalty. Say it can be asked when play resumes.
- Apply this scope equally to a newly opened chat, an existing chat, a draft sent during
  the pause and **Explain the call**. An earlier grant cannot bypass the current scope.
  If a new call replaces the old one, use the new reason. Keep the scope of an already
  submitted question even if the answer arrives after the game resumes.
- A question must never prolong a pause, block restoration or delay an automatic restart.
  As soon as either clock runs again, both players may ask ordinary rules questions.

#### Both players see the exchanges of the pause

Owner decision of 15 December 2026, refining the above: in the pause both players sit at the
board, so each hears what the other asks the arbiter and what the arbiter explains. It is not a
group chat: each player asks in their own chat window, as at any other time.

- A question a player submits during the pause appears on the opponent's board too, with the
  arbiter's reply to it - the explanation, a decline, and a penalty stated for it. In the
  opponent's arbiter panel it stands in time order among the opponent's own messages, set apart
  and labelled, for example "White asked the arbiter" and "The arbiter to White". If that panel
  is closed, or shows App advice, it turns to the exchange; it gives no text box by itself, and
  a draft for App advice is kept. The arbiter's text box opens only on a request.
- For as long as the clocks are stopped for a call, the arbiter's panel of both players says that
  the opponent sees what is asked now - also on a grant from before the pause, and after the first
  question. A draft written while the chat was private is sent only after a second Send, with a
  notice; a question that the pause overtakes on its way is returned unsent with the same notice,
  and is neither passed to the arbiter nor judged for conduct (review of 22 December 2026).
- What counts is the moment of submission: a question submitted during the pause is shown with
  its reply even if the reply arrives after the clocks restart. A question submitted while a clock
  runs stays private, also its reply that arrives during a later pause.
- Nothing from before or after the pause is shown, and nothing of a player's private conversation
  outside the pause. A request without a question, opening or closing the panel and a draft that
  is not sent show nothing.
- The shown exchanges stay readable on both boards after the pause and survive a reload, as part of
  each player's chat. **Delete chat** removes them from that player's chat only, and a reply still
  on its way when the player deletes the chat is not shown in it. A reply goes to the chat that
  heard its question, also after a reload or a rematch with the colours changed. If that chat has
  expired, the exchange starts a new one for the tab; being shown an exchange counts as using it.
- The arbiter is given, besides the asker's own conversation, the other player's exchanges of the
  same pause - of the same game, a delayed reply counting for the pause its question was asked in,
  nothing of earlier pauses or games - so that it does not contradict what it explained to the
  opponent and does not repeat it at length.
- Conduct: an offensive message sent in the pause is seen by the opponent as written, as it would
  be heard at the board. The verdict, the count and the official notices stay as in A-013.

### Privacy, conduct and limits on assistance

Remove “Your opponent has asked the arbiter for advice.” While a clock runs, the opponent
receives no event or visible indication of requests, opening or closing the panel, questions,
answers or refusals. During a pause for a call the exchanges are shown to the opponent as
described above. Official disciplinary actions remain visible under A-013. Preserve ordinary game
notices.

Apply the same conduct assessment, escalation and penalties to either player during either
turn and during a call pause. Keep private chat content out of opponent messages. Explain
the Laws and actual rulings. Decline requests for move recommendations, position assessments,
strategy or a decision on whether a contemplated move is legal.

## Acceptance and documentation

Ship Java unit tests and Playwright tests with the implementation. Use both boards and the
local model stand-in. Cover these journeys and check the server's decisions as well as the UI.

1. Black asks while White thinks. White sees no request or chat activity. Repeat with
   colours reversed. A submission without a granted request is still refused.
2. Type a draft, press the clock, finish it on the opponent's turn and send it once.
   Let a reply arrive after another turn change. The conversation remains usable.
3. Ask for an immediate explanation of a wrong-time draw ruling. Verify ordinary clock
   operation, including flag fall while waiting for a delayed answer.
4. Start a chat before a touch-move violation. During the pause, test both players,
   including a newly opened chat. Explain touch-move and decline unrelated castling.
   Each board shows the other player's questions and the arbiter's replies of the pause,
   labelled, and nothing of the chat from before the pause; a reply that arrives after the
   restart is still shown, and both survive a reload. Verify restoration and automatic restart
   on schedule. Ask about castling as soon as play resumes, including from the player whose
   clock is idle, and check that this exchange is not shown to the opponent.
5. Verify conduct during the opponent's turn and a pause. Check private messages, official
   notices on both boards, counters and any resulting loss. Retain finished-game reload coverage.

Update `SPECIFICATION.md`, `MANUAL.md`, E-006 in [enhancements](enhancements.md),
[A-012](fide-deviations.md), the adviser instructions and the [test cases](e-006-advice-test-cases.md)
together with the implementation. Reconcile Q13, Q17, Q19 and Q24, especially G-04–G-10,
G-12, E-08–E-12 and L-12. Preserve historical trial results. Mark implementation complete
in [tasks.md](../tasks.md) after verification.

Run the full Java and Playwright suites because these changes affect shared game state,
clocks and both boards. Real-model trials require separate owner approval.
