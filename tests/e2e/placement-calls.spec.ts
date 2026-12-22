import { test, expect, Page } from '@playwright/test';
import { startTwoPlayerGame, TwoPlayerGame, clickRestore, expectGameResult } from './helpers/app';
import { pressClock, dragFromSideArea } from './helpers/board';
import {
  freePiece, unclearPiece, pointOn, releaseAt, dragFree, placements, expectSamePlacements, sidePieces,
} from './helpers/free';

// Free placement of the pieces (E-005), the owner's change of 2026-12-21: the calls about how the
// pieces are placed and handled. A piece that is on its square but over a line (R1); the squares
// the arbiter names for a piece between squares, with no word on legality (R2); a piece handled
// without J'adoube after the move is made (R3, R4); a piece knocked off the board; J'adoube in a
// pause and an adjustment that leaves the piece worse placed. Both boards are watched throughout.
//
// Offsets are shares of a square from its centre: up to 0.28 the piece is inside the square, up
// to 0.39 it is over the line and still on the square, beyond that it lies between squares.

let game: TwoPlayerGame;

test.afterEach(async () => {
  for (const context of game?.contexts ?? []) {
    await context.close();
  }
});

const arbiter = (page: Page) => page.locator('#arbiterMessage');
const info = (page: Page) => page.locator('#opponentInfoPanel');
const jadoube = (page: Page) => page.locator('#jadoubeBtn');

const PAUSED = ' The game is paused and will continue shortly.';
const RESTARTED = ' The clock has restarted.';
const ACCEPTED = "Move accepted. Opponent's turn.";
/** King e2, rook a1: the rook reaches every square of the first rank. */
const ROOK = '4k3/8/8/8/8/8/4K3/R7 w - - 0 1';

/** The arbiter makes this call to White, pauses the game, and restarts the clock. */
async function expectCallAndRestart(white: Page, call: string): Promise<void> {
  await expect(arbiter(white)).toHaveText(call + PAUSED);
  await expect(arbiter(white)).toHaveClass(/error/);
  await expect(white.locator('#chessClock')).toHaveClass(/paused/);
  await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });
}

/** The point on the line between two neighbouring squares, as this player sees the board. */
async function between(page: Page, first: string, second: string) {
  const a = await pointOn(page, first);
  const b = await pointOn(page, second);
  return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 };
}

/** Where the piece that stands on `square` lies, in units. */
async function placementOn(page: Page, square: string): Promise<{ x: number; y: number }> {
  const id = Number(await freePiece(page, square).getAttribute('data-id'));
  const placed = (await placements(page)).find((p) => p.id === id)!;
  return { x: placed.x, y: placed.y };
}

/** The squares circled in blue, sorted. */
async function blueSquares(page: Page): Promise<string[]> {
  return page.locator('#board .square.mark-blue').evaluateAll(
    (squares) => squares.map((square) => (square as HTMLElement).dataset.square as string).sort());
}

test('a piece over the line: the move is made, but the turn passes only once the piece is inside its square',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    // The pawn is let go on e4 a little over the line to e5: everybody takes it to be on e4.
    await dragFree(white, 'e2', 'e4', { dy: -0.34 });
    for (const page of [white, black]) {
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-piece', 'WHITE_PAWN');
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-inside', 'false');
    }
    // Nothing is said before the clock press: J'adoube could still correct it.
    await expect(arbiter(white)).not.toContainText('inside the square');

    const call = 'Your pawn is on e4. Place it inside the square.';
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(call + PAUSED);
    await expect(info(black)).toContainText("Your opponent's pawn is on e4, but not inside the square.");
    await expect(arbiter(black)).not.toHaveText('Your turn.');
    await expect(white.locator('#arbiterButtons button')).toHaveCount(0); // nothing is restored
    await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });
    // The clock did not pass: White corrects the placement on their own running clock.
    await expect(white.locator('#bottomClockDisplay')).toHaveClass(/active/);
    await expect(black.locator('#topClockDisplay')).toHaveClass(/active/);

    // Pressed again with the pawn still over the line: the same call again.
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(call + PAUSED);
    await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });

    // Correcting the pawn the arbiter named needs no J'adoube and is no adjustment. It need not be centred.
    await dragFree(white, 'e4', 'e4', { dx: 0.15, dy: -0.1 });
    for (const page of [white, black]) {
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-inside', 'true');
    }
    await expect(arbiter(white)).toHaveText(call + RESTARTED); // no new call
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expect(arbiter(black)).toHaveText('Your turn.');
    await expectSamePlacements(white, black);
  });

test('a piece between squares: the arbiter names every free square and says nothing about legality',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser, { fen: ROOK });
    const { white, black } = game;
    // The rook from a1 reaches c1, not c2. Both are free.
    await releaseAt(white, freePiece(white, 'a1'), await between(white, 'c1', 'c2'));
    await pressClock(white);
    const call = 'It is not clear on which square your rook is. Place it on c1 or on c2, and place your pieces'
      + ' more carefully.';
    await expect(arbiter(white)).toHaveText(call + PAUSED);
    for (const page of [white, black]) {
      await expect.poll(() => blueSquares(page)).toEqual(['c1', 'c2']);
    }
    await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });

    // The rook is placed on c2, as the arbiter allowed. He does not send it to c1: it is an illegal move.
    await releaseAt(white, unclearPiece(white, 'c1 c2'), await pointOn(white, 'c2'));
    await pressClock(white);
    await expect(arbiter(white)).toContainText('Illegal move');
    await expect(arbiter(white)).not.toContainText('It is not clear');
    await expect(white.locator('#arbiterButtons button', { hasText: 'Revert' })).toBeVisible();
  });

test('a square with a spare own piece is named when the piece set there completes a legal move', async ({
  browser,
}) => {
  // Found by the fuzzer: the squares were named without c4, and none of them gave a legal move.
  game = await startTwoPlayerGame(browser, { fen: '4k3/p7/8/8/8/8/P7/4KB2 w - - 0 1' });
  const { white, black } = game;
  await dragFromSideArea(white, 'WHITE_ROOK', 'c4'); // a spare rook from the side
  // The bishop from f1 is let go in the corner of c3, c4, d3 and d4.
  await releaseAt(white, freePiece(white, 'f1'), await pointOn(white, 'c3', { dx: 0.5, dy: -0.5 }));
  await pressClock(white);
  await expectCallAndRestart(white, 'It is not clear on which square your bishop is. Place it on c3, on c4, on d3'
    + ' or on d4, and place your pieces more carefully.');
  // Set on c4 the bishop puts the rook to the side, and the board shows Bc4.
  await releaseAt(white, unclearPiece(white, 'c3 c4 d3 d4'), await pointOn(white, 'c4'));
  await pressClock(white);
  await expect(arbiter(white)).toHaveText(ACCEPTED);
  await expect(arbiter(black)).toHaveText('Your turn.');
  await expect(freePiece(black, 'c4')).toHaveAttribute('data-piece', 'WHITE_BISHOP');
});

test('after the move is made a piece handled without J\'adoube is called at once, by what happened to it',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4');

    // Touched: the knight on b1 is picked up and set down where it stands.
    const box = (await freePiece(white, 'b1').boundingBox())!;
    await white.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
    await white.mouse.down();
    await white.mouse.up();
    await expectCallAndRestart(white, "You cannot touch pieces without saying J'adoube.");
    await expect(info(black)).toContainText("Your opponent touched a piece without saying J'adoube.");

    // Displaced: shifted on b1, away from the centre. It stays where it was put.
    await dragFree(white, 'b1', 'b1', { dx: 0.2 });
    await expectCallAndRestart(white, 'You may not displace pieces.');
    await expect(info(black)).toContainText('Your opponent displaced a piece.');
    await expectSamePlacements(white, black);
    expect((await placementOn(white, 'b1')).x).toBeGreaterThan(1024 + 512 + 150);

    // Adjusted: shifted back towards the centre, without J'adoube.
    await dragFree(white, 'b1', 'b1', { dx: 0.03 });
    await expectCallAndRestart(white, "You cannot adjust pieces without saying J'adoube.");
    await expect(info(black)).toContainText("Your opponent adjusted a piece without saying J'adoube.");

    // Pushed off its square: the second displacement, with the warning. The knight has to be put back.
    await dragFree(white, 'b1', 'a3');
    const putBack = 'You may not displace pieces. Put your knight back on b1. Warning: the next time you lose'
      + ' the game.';
    await expectCallAndRestart(white, putBack);
    await expect(info(black)).toContainText('Your opponent has been warned');
    // Putting it back is done at the arbiter's request: it is not ruled on.
    await dragFree(white, 'a3', 'b1');
    await expect(arbiter(white)).toHaveText(putBack + RESTARTED);

    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED); // the move stands
    await expect(arbiter(black)).toHaveText('Your turn.');
    await expectSamePlacements(white, black);
  });

test('the piece that was moved, let go between squares after the move, was released already',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4');
    await releaseAt(white, freePiece(white, 'e4'), await between(white, 'e4', 'e5'));
    await expectCallAndRestart(white, 'You have already released your pawn on e4. Put it back on e4.');
    await releaseAt(white, unclearPiece(white, 'e4 e5'), await pointOn(white, 'e4'));
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expect(arbiter(black)).toHaveText('Your turn.');
  });

test('a piece knocked off goes to the side on both boards, is called at once, and is put back', async ({
  browser,
}) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;
  // The knight from g1 is let go between f2 and g2, over the foot of the pawn on f2.
  await releaseAt(white, freePiece(white, 'g1'), await pointOn(white, 'f2', { dx: 0.41 }));
  const call = 'You knocked your pawn off f2. Put it back on f2.';
  await expect(arbiter(white)).toHaveText(call + PAUSED);
  await expect(info(black)).toContainText('Your opponent knocked a piece off the board.');
  for (const page of [white, black]) {
    await expect(freePiece(page, 'f2')).toHaveCount(0);
    await expect(sidePieces(page, 'WHITE_PAWN')).toHaveCount(1); // not captured: it lies at the side
    await expect(page.locator('#board .free-piece')).toHaveCount(31);
  }
  await expectSamePlacements(white, black);
  await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });

  // The knight, which was touched, goes to f3. Pressed without the pawn being back: the call again.
  await releaseAt(white, unclearPiece(white, 'f2 g2'), await pointOn(white, 'f3'));
  await pressClock(white);
  await expect(arbiter(white)).toHaveText(call + PAUSED);
  await expect(arbiter(white)).not.toContainText('Illegal move');
  await expect(arbiter(white)).toHaveText(call + RESTARTED, { timeout: 15_000 });

  await dragFromSideArea(white, 'WHITE_PAWN', 'f2');
  for (const page of [white, black]) {
    await expect(freePiece(page, 'f2')).toHaveAttribute('data-piece', 'WHITE_PAWN');
    await expect(sidePieces(page, 'WHITE_PAWN')).toHaveCount(0);
  }
  await pressClock(white);
  await expect(arbiter(white)).toHaveText(ACCEPTED);
  await expect(arbiter(black)).toHaveText('Your turn.');
  await expect(freePiece(black, 'f3')).toHaveAttribute('data-piece', 'WHITE_KNIGHT');
});

test('J\'adoube in a pause: the arbiter answers that pieces are adjusted only while the clock is running',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await pressClock(white); // a press without a move: the arbiter pauses the game
    await expect(white.locator('#chessClock')).toHaveClass(/paused/);
    const answer = 'The game is paused. You can only adjust pieces while your clock is running.';
    await jadoube(black).click();
    await expect(arbiter(black)).toHaveText(answer);
    await jadoube(white).click();
    await expect(arbiter(white)).toHaveText(answer);
    for (const page of [white, black]) {
      await expect(jadoube(page)).toBeEnabled(); // nothing is said
    }
    await expect(info(white)).not.toContainText("J'adoube");
  });

test('an adjustment with J\'adoube that leaves the piece worse placed is undone', async ({ browser }) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;
  const before = await placementOn(white, 'g1');
  await jadoube(white).click();
  await expect(arbiter(white)).toHaveText("White: J'adoube.");
  await dragFree(white, 'g1', 'g1', { dx: 0.2, dy: -0.1 }); // from the centre to the side
  await expect(arbiter(white)).toHaveText(
    'The adjustment is undone: an adjusted piece must not stand worse than before.');
  await expect.poll(() => placementOn(white, 'g1')).toEqual(before);
  await expectSamePlacements(white, black);
  await expect(jadoube(white)).toBeEnabled(); // used up, without penalty

  // The knight was not touched: a pawn move is accepted.
  await dragFree(white, 'e2', 'e4');
  await pressClock(white);
  await expect(arbiter(white)).toHaveText(ACCEPTED);
});

test('the entry screen offers no setting for the ladders of free placement', async ({ page }) => {
  await page.goto('/');
  await expect(page.locator('#freePlacement')).toBeChecked();
  await expect(page.locator('#maxUnclearPlacements')).toHaveCount(0);
  await page.locator('#createGameBtn').click();
  await expect(page).not.toHaveURL(/maxUnclear/);
  await expect(page).not.toHaveURL(/free=false/);
  await expect(page.locator('#board .free-piece')).toHaveCount(32);
});

// ---- Found by the follow-up review (docs/e-005-placement-review.md) ----------------------------

test('a piece the arbiter asked to be placed inside its square may be brought there in several steps',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4', { dx: 0.37 });
    await pressClock(white);
    const call = 'Your pawn is on e4. Place it inside the square.';
    await expectCallAndRestart(white, call);

    // Nearer to the centre, but still over the line: the arbiter asked for this, and it is not done yet.
    await dragFree(white, 'e4', 'e4', { dx: 0.31 });
    await expect(freePiece(white, 'e4')).toHaveAttribute('data-inside', 'false');
    await dragFree(white, 'e4', 'e4');
    for (const page of [white, black]) {
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-inside', 'true');
    }
    await expect(arbiter(white)).toHaveText(call + RESTARTED); // no call for an adjustment
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expect(arbiter(black)).toHaveText('Your turn.');
  });

test('a piece the arbiter asked to be placed inside its square may not be taken to another square',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4', { dx: 0.37 });
    await pressClock(white);
    await expectCallAndRestart(white, 'Your pawn is on e4. Place it inside the square.');
    await dragFree(white, 'e4', 'e5');
    const putBack = 'You have already released your pawn on e4. Put it back on e4.';
    await expectCallAndRestart(white, putBack);
    await expect(info(black)).toContainText('Your opponent displaced a piece.');
    await dragFree(white, 'e5', 'e4');
    await expect(arbiter(white)).toHaveText(putBack + RESTARTED);
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expectSamePlacements(white, black);
  });

test('in the pause after a clock press without a move a piece knocked off is called as at any time',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await pressClock(white);
    await expect(white.locator('#chessClock')).toHaveClass(/paused/);
    await releaseAt(white, freePiece(white, 'g1'), await pointOn(white, 'f2', { dx: 0.41 }));
    await expectCallAndRestart(white, 'You knocked your pawn off f2. Put it back on f2.');
    await expect(info(black)).toContainText('Your opponent knocked a piece off the board.');
    await expectSamePlacements(white, black);
  });

test('in the pause after a clock press without a move a piece displaced after the move is called',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await pressClock(white);
    await expect(white.locator('#chessClock')).toHaveClass(/paused/);
    // The move itself is allowed in the pause and is not called.
    await dragFree(white, 'e2', 'e4');
    await expect(freePiece(black, 'e4')).toHaveCount(1);
    await expect(arbiter(white)).not.toContainText('pieces');
    await dragFree(white, 'b1', 'b1', { dx: 0.2 });
    await expectCallAndRestart(white, 'You may not displace pieces.');
    await expect(info(black)).toContainText('Your opponent displaced a piece.');
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expect(arbiter(black)).toHaveText('Your turn.');
  });

for (const knightFirst of [false, true]) {
  test(`between squares with a capture owed only its square is named (the knight touched ${
    knightFirst ? 'before' : 'after'} the release)`, async ({ browser }) => {
    // Rook a1, a black knight on c1: once the knight is touched, Rxc1 is compulsory.
    game = await startTwoPlayerGame(browser, { fen: '4k3/8/8/8/8/8/6K1/R1n5 w - - 0 1' });
    const { white, black } = game;
    const touchKnight = async () => {
      // On its lower half: the rook lies over the upper one.
      const at = await pointOn(white, 'c1', { dy: 0.25 });
      await white.mouse.move(at.x, at.y);
      await white.mouse.down();
      await white.mouse.up();
    };
    if (knightFirst) await touchKnight();
    await releaseAt(white, freePiece(white, 'a1'), await between(white, 'c1', 'c2'));
    if (!knightFirst) await touchKnight();
    await pressClock(white);
    await expect(arbiter(white)).toHaveText('It is not clear on which square your rook is. Place it on c1, and'
      + ' place your pieces more carefully.' + PAUSED);
    for (const page of [white, black]) {
      await expect.poll(() => blueSquares(page)).toEqual(['c1']);
    }
    await expect(arbiter(white)).toContainText(RESTARTED, { timeout: 15_000 });
    await releaseAt(white, unclearPiece(white, 'c1 c2'), await pointOn(white, 'c1'));
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
    await expect(freePiece(black, 'c1')).toHaveAttribute('data-piece', 'WHITE_ROOK');
  });
}

test('a position restored by hand is complete only when the piece knocked off is back on the board',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await releaseAt(white, freePiece(white, 'g1'), await pointOn(white, 'f2', { dx: 0.41 }));
    await expectCallAndRestart(white, 'You knocked your pawn off f2. Put it back on f2.');
    await releaseAt(white, unclearPiece(white, 'f2 g2'), await pointOn(white, 'f3'));
    await dragFree(white, 'd7', 'd6');
    await expect(arbiter(white)).toContainText("You moved an opponent's piece.");

    // The black pawn goes back. The own pawn is still at the side, on both boards: nothing jumps back.
    await dragFree(white, 'd6', 'd7');
    await expect(freePiece(black, 'd7')).toHaveCount(1);
    await expect(arbiter(white)).toContainText("You moved an opponent's piece.");
    for (const page of [white, black]) {
      await expect(page.locator('#board .free-piece')).toHaveCount(31);
      await expect(sidePieces(page, 'WHITE_PAWN')).toHaveCount(1);
    }
    await dragFromSideArea(white, 'WHITE_PAWN', 'f2');
    await expect(arbiter(white)).toContainText('Your move is final', { timeout: 15_000 });
    for (const page of [white, black]) {
      await expect(page.locator('#board .free-piece')).toHaveCount(32);
    }
    await expectSamePlacements(white, black);
    await pressClock(white);
    await expect(arbiter(white)).toHaveText(ACCEPTED);
  });

test('Revert puts a piece knocked off back together with the rest', async ({ browser }) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;
  await releaseAt(white, freePiece(white, 'g1'), await pointOn(white, 'f2', { dx: 0.41 }));
  await expectCallAndRestart(white, 'You knocked your pawn off f2. Put it back on f2.');
  await dragFree(white, 'd7', 'd6');
  await expect(arbiter(white)).toContainText("You moved an opponent's piece.");
  await clickRestore(white);
  for (const page of [white, black]) {
    await expect(page.locator('#board .free-piece')).toHaveCount(32);
    await expect(freePiece(page, 'f2')).toHaveAttribute('data-piece', 'WHITE_PAWN');
  }
  await expectSamePlacements(white, black);
});

test('a piece knocked off once and never put back loses the game at the fifth call, and the reason fits',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await releaseAt(white, freePiece(white, 'g1'), await pointOn(white, 'f2', { dx: 0.41 }));
    const call = 'You knocked your pawn off f2. Put it back on f2.';
    await expectCallAndRestart(white, call);
    await releaseAt(white, unclearPiece(white, 'f2 g2'), await pointOn(white, 'f3'));
    for (const warning of ['', ' The next time you will be warned.', ' Warning: the next time you lose the game.']) {
      await pressClock(white);
      await expectCallAndRestart(white, call + warning);
    }
    await pressClock(white);
    await expectGameResult(white, '0-1');
    await expectGameResult(black, '0-1');
    await expect(arbiter(white)).toHaveText('You have been warned that you will lose the game when you knock a piece'
      + ' off the board again or do not put it back. As it has happened again, you lose the game.');
    await expect(arbiter(black)).toHaveText('Your opponent has, despite the warnings, repeatedly knocked pieces off'
      + ' the board or not put them back, and so has lost the game.');
    await expect(black.locator('#gameResultReason')).toContainText(
      'White loses the game by repeatedly knocking pieces off the board or not putting them back.');
  });
