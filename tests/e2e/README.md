# End-to-end tests (Playwright)

Two-player browser tests for the OTB Chess web app. Each test opens **two isolated
browser contexts** (white + black = two real sessions) against one shared Java server.

## Prerequisites

- **Node.js** (LTS) and npm.
- **JDK 17+** and Maven on PATH (the same toolchain that runs the app).

## One-time setup

```bash
npm install
npx playwright install chromium
```

## Running

```bash
npm run e2e          # headless; trace + video saved only on failure
npm run e2e:headed   # watch both browser windows play live
npm run e2e:ui       # interactive runner — step, inspect locators, time-travel (best for debugging)
npm run e2e:debug    # Playwright Inspector, pause per action
npm run e2e:report   # open the HTML report of the last run
```

The Java server is started automatically by Playwright (`webServer` in
[`playwright.config.ts`](../../playwright.config.ts)) on the **dedicated e2e ports
`18080`/`18081`** — deliberately NOT the normal dev ports, so a dev server on
`8080`/`8081` (e.g. `start.bat`) can keep running while the suite executes. The suite
tests the packaged jar (`npm run e2e` rebuilds it; after Java changes rebuild before
`npx playwright test`). Inspect a failed run with:

```bash
npx playwright show-trace test-results/<...>/trace.zip
```

## Layout

```
playwright.config.ts     # runner config + auto-start of the Java server
tests/e2e/
  helpers/app.ts         # createGame(), joinGame(), startTwoPlayerGame()
  helpers/board.ts       # dragPiece(), pressClock(), expectPiece(), expectEmpty()
  helpers/sounds.ts      # entry-screen create/join, the observer on the audio output
  smoke.spec.ts          # create -> join -> white e2-e4 -> black sees it
  free-placement.spec.ts # E-005: pieces stay where they are let go; capture-first; the binding
  helpers/free.ts        # free placement: letting go of a piece at a point of a square
  jadoube.spec.ts        # E-005: J'adoube, in the own and in the opponent's time, and adjusting without it
  board-rim.spec.ts      # E-005: the border of the board, the coordinates on it, a piece let go on it
  placement-calls.spec.ts # E-005, change of 2026-12-21: a piece over the line, the named squares, a piece
                         # handled after the move, a piece knocked off, J'adoube in a pause
  opponent-piece.spec.ts # A-007: moving an opponent's piece; what both boards show when a game ends with a
                         # release or with a piece in a hand, and in the rematch
```

The suite runs as two projects. `chromium` is what the players get: free placement of the pieces
is on, as on the entry screen, and `dragPiece` lets go at the centre of a square. `centred` runs
`smoke`, `rules`, `touch-move`, `released-piece-commitment` and `promotion` once more with the
option off, because that game must stay exactly as it was. `createGame` picks the option from the
project; a test that needs one of the two passes `free: true` or `free: false`. Run one project
with `npx playwright test --project=chromium`.

## Notes

- Tests run **serially** (`workers: 1`): the game server is stateful (shared game rooms).
  Each test creates its own game and reads the code from the DOM (`.game-code-value`), so
  games stay isolated.
- The board is a custom mouse-drag widget, so `dragPiece` drives real `page.mouse` events.
- **Sounds are off in every test** except `sounds.spec.ts`: `playwright.config.ts` starts each
  browser context with both sound options switched off, so a game page opens no audio output. A
  test with a server of its own passes `soundsOff(origin)` (`helpers/sounds-off.ts`) to its contexts.
  `sounds.spec.ts` starts its contexts as first-time visitors (`helpers/sounds.ts`) and reads what
  each page really started on its audio output. It prints the audio mode it runs in:
  `'real'` is the browser's own Web Audio on the default output device. `'no-device'` is the
  browser's own Web Audio opened without an output device (`sinkId: { type: 'none' }`), chosen
  where the default device makes the browser wait for seconds (a virtual output device can block
  `new AudioContext()` for 20 s). `'stand-in'` is a stand-in audio context with the same rules,
  for a browser that can do neither. `OTB_E2E_AUDIO=real`, `=no-device` or `=stand-in` decides it
  by hand.
- Use a **custom FEN** (`createGame({ fen })`) to start rule scenarios one move away from the
  thing under test — short scenarios are fast and stable.
