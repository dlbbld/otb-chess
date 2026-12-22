import { test, expect, Page } from '@playwright/test';
import { startTwoPlayerGame, TwoPlayerGame, expectGameResult, SCORE_DRAW } from './helpers/app';
import { pressClock } from './helpers/board';
import {
  freePiece, pointOn, carry, releaseAt, dragFree, placements, expectSamePlacements,
} from './helpers/free';

// J'adoube (E-005; FIDE 4.2.1), in a game with free placement of the pieces: the button announces
// the adjustment of one piece, which is then not touched. Said in the opponent's time, and a piece
// adjusted without it once the move is made, are ruled on by the arbiter on ladders of their own.
// Both boards are watched throughout.

let game: TwoPlayerGame;

test.afterEach(async () => {
  for (const context of game?.contexts ?? []) {
    await context.close();
  }
});

const arbiter = (page: Page) => page.locator('#arbiterMessage');
const info = (page: Page) => page.locator('#opponentInfoPanel');
const jadoube = (page: Page) => page.locator('#jadoubeBtn');

const NO_ADJUSTING = "You cannot adjust pieces without saying J'adoube.";
const NO_DISPLACING = 'You may not displace pieces.';

/**
 * 1.e4 e5, with White's pawn let go on e4 off its centre but inside the square: a piece that can be
 * straightened. J'adoube is for placing a piece better, so an adjustment needs a piece that stands badly.
 */
async function playE4OffCentreAndE5(white: Page, black: Page): Promise<void> {
  await dragFree(white, 'e2', 'e4', { dx: 0.2 });
  await pressClock(white);
  await expect(arbiter(black)).toHaveText('Your turn.');
  await dragFree(black, 'e7', 'e5');
  await pressClock(black);
  await expect(arbiter(white)).toHaveText('Your turn.');
}
const PAUSED = ' The game is paused and will continue shortly.';
const RESTARTED = ' The clock has restarted.';

/** Where the piece that stands clearly on `square` lies, in units. */
async function placementOn(page: Page, square: string): Promise<{ x: number; y: number }> {
  const id = Number(await freePiece(page, square).getAttribute('data-id'));
  const placed = (await placements(page)).find((p) => p.id === id)!;
  return { x: placed.x, y: placed.y };
}

test('J\'adoube adjusts one piece on its square: both boards show it, and the piece is not touched',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await expect(jadoube(white)).toBeVisible();
    await expect(jadoube(white)).toBeEnabled();
    await expect(jadoube(white)).toHaveAttribute('aria-label', "J'adoube");
    await playE4OffCentreAndE5(white, black);
    const before = await placementOn(white, 'e4');

    await jadoube(white).click();
    await expect(arbiter(white)).toHaveText("White: J'adoube.");
    await expect(info(black)).toHaveText("White: J'adoube.");
    await expect(jadoube(white)).toBeDisabled();

    // The pawn, which stands a fifth of a square off the centre of e4, is straightened.
    await dragFree(white, 'e4', 'e4', { dx: 0.03 });
    await expect(jadoube(white)).toBeEnabled(); // one J'adoube, one piece
    for (const page of [white, black]) {
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-piece', 'WHITE_PAWN');
    }
    await expect.poll(async () => (await placementOn(white, 'e4')).x).toBeLessThan(before.x - 100);
    await expectSamePlacements(white, black);
    await expect(arbiter(white)).not.toHaveClass(/error/);
    await expect(arbiter(white)).toHaveText("White: J'adoube."); // not undone

    // The pawn on e4 was not touched: another pawn's move is accepted.
    await dragFree(white, 'd2', 'd4');
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
    await expect(arbiter(black)).toHaveText('Your turn.');
  });

test('without J\'adoube the same shift before the move is a touch, and the knight has to move',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white } = game;
    await dragFree(white, 'g1', 'g1', { dx: 0.2, dy: -0.1 });
    await expect(arbiter(white)).not.toContainText('adjust'); // no call: the move is not made yet
    await dragFree(white, 'e2', 'e4');
    await pressClock(white);
    await expect(arbiter(white)).toContainText('knight');
    await expect(arbiter(white)).toHaveClass(/error/);
  });

test('an adjustment that leaves the square is undone on both boards, without a move and without penalty',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    const before = await placements(white);

    await jadoube(white).click();
    await expect(jadoube(white)).toBeDisabled();
    await dragFree(white, 'g1', 'f3'); // carried to f3: no move can be made this way
    await expect(arbiter(white)).toHaveText('The adjustment is undone: an adjusted piece stays on its square.');
    for (const page of [white, black]) {
      await expect(freePiece(page, 'g1')).toHaveAttribute('data-piece', 'WHITE_KNIGHT');
      await expect(freePiece(page, 'f3')).toHaveCount(0);
    }
    expect(await placements(white)).toEqual(before);
    await expectSamePlacements(white, black);
    // The knight was picked up and set down: it is drawn on top on both boards (found by the fuzzer: only the
    // opponent's board drew it on top).
    const drawn = (page: Page) => page.evaluate(() => (window as any).game.board.placements.map((p: any) => p.id));
    await expect.poll(() => drawn(black)).toEqual(await drawn(white));
    const knight = before.find((p) => p.piece === 'WHITE_KNIGHT' && p.x === 6656)!.id;
    expect((await drawn(white)).at(-1)).toBe(knight);
    await expect(jadoube(white)).toBeEnabled();

    // Neither moved nor touched: a pawn move is accepted.
    await dragFree(white, 'e2', 'e4');
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
  });

test('a J\'adoube that is not used ends with the clock press', async ({ browser }) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;
  await dragFree(white, 'e2', 'e4');
  await jadoube(white).click(); // said after the move is made
  await expect(jadoube(white)).toBeDisabled();
  await pressClock(white);
  await expect(arbiter(black)).toHaveText('Your turn.');
  await expect(jadoube(white)).toBeEnabled();
  await expect(jadoube(black)).toBeEnabled();

  // It did not pass to Black: a shifted piece is a touch for Black.
  await dragFree(black, 'g8', 'g8', { dx: 0.2 });
  await dragFree(black, 'e7', 'e5');
  await pressClock(black);
  await expect(arbiter(black)).toContainText('knight');
});

test('J\'adoube in the opponent\'s time: admonition, warning, and the third time loses the game',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;

    await jadoube(black).click();
    await expect(arbiter(black)).toHaveText('You can only adjust pieces in your own time.');
    await expect(arbiter(black)).toHaveClass(/error/);
    await expect(info(white)).toHaveText("Your opponent said J'adoube in your time.");
    await expect(jadoube(black)).toBeEnabled(); // nothing is armed
    await expect(white.locator('#chessClock')).not.toHaveClass(/paused/); // no pause

    await jadoube(black).click();
    await expect(arbiter(black)).toHaveText(
      'You can only adjust pieces in your own time. Warning: the next time you lose the game.');
    await expect(info(white)).toContainText('has been warned');

    await jadoube(black).click();
    for (const page of [white, black]) {
      await expectGameResult(page, '1-0');
      await expect(jadoube(page)).toBeDisabled();
    }
    await expect(arbiter(black)).toContainText("As you have said it again, you lose the game.");
    await expect(arbiter(white)).toContainText("repeatedly said J'adoube in your time");
  });

test('after the move is made a piece adjusted without J\'adoube is called at once; the move stands',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4', { dx: 0.2 });

    // The pawn stands on e4 off its centre and is set down again on e4, nearer to the centre.
    await dragFree(white, 'e4', 'e4', { dx: 0.03 });
    await expect(arbiter(white)).toHaveText(NO_ADJUSTING + PAUSED);
    await expect(arbiter(white)).toHaveClass(/error/);
    await expect(info(black)).toContainText("Your opponent adjusted a piece without saying J'adoube.");
    await expect(white.locator('#chessClock')).toHaveClass(/paused/);
    await expect(black.locator('#chessClock')).toHaveClass(/paused/);
    await expect(white.locator('#arbiterButtons button')).toHaveCount(0); // nothing is restored
    await expectSamePlacements(white, black); // the pawn stays where it was shifted to

    await expect(arbiter(white)).toHaveText(NO_ADJUSTING + RESTARTED, { timeout: 15_000 });
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
    await expect(arbiter(black)).toHaveText('Your turn.');
    for (const page of [white, black]) {
      await expect(freePiece(page, 'e4')).toHaveAttribute('data-piece', 'WHITE_PAWN');
    }
  });

test('the third displacement after the move loses the game, whatever piece is displaced', async ({ browser }) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;
  await dragFree(white, 'e2', 'e4');

  // Each piece stands in the middle of its square and is left worse placed: displaced, not adjusted.
  await dragFree(white, 'e4', 'e4', { dx: 0.2 }); // the piece that was moved
  await expect(arbiter(white)).toHaveText(NO_DISPLACING + RESTARTED, { timeout: 15_000 });
  await dragFree(white, 'g1', 'g1', { dx: -0.2 }); // another own piece
  const warned = NO_DISPLACING + ' Warning: the next time you lose the game.';
  await expect(arbiter(white)).toHaveText(warned + PAUSED);
  await expect(arbiter(white)).toHaveText(warned + RESTARTED, { timeout: 15_000 });
  await dragFree(white, 'e7', 'e7', { dy: 0.2 }); // a piece of the opponent

  for (const page of [white, black]) {
    await expectGameResult(page, '0-1');
  }
  await expect(arbiter(white)).toContainText('As you have done it again, you lose the game.');
  await expect(arbiter(black)).toContainText('repeatedly displaced pieces');
});

test('with J\'adoube a piece can be adjusted after the move is made', async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4', { dx: 0.2 });
    await jadoube(white).click();
    await expect(jadoube(white)).toBeDisabled();
    await dragFree(white, 'e4', 'e4', { dx: 0.03 });
    await expect(jadoube(white)).toBeEnabled();
    await expect(arbiter(white)).toHaveText("White: J'adoube."); // no call
    await expectSamePlacements(white, black);
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
  });

test('a game with centred pieces has no J\'adoube button', async ({ browser }) => {
  game = await startTwoPlayerGame(browser, { free: false });
  await expect(game.white.locator('#resignBtn')).toBeVisible();
  await expect(jadoube(game.white)).toBeHidden();
  await expect(jadoube(game.black)).toBeHidden();
});

// The next three journeys were found by the review of the implementation
// (docs/e-005-implementation-review.md).

test('J\'adoube pressed with the piece already in the hand comes too late: the piece is touched and moved',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    // The button has the keyboard focus; the knight is picked up and carried to f3.
    await jadoube(white).focus();
    await carry(white, freePiece(white, 'g1'), await pointOn(white, 'f3'));
    expect(await white.evaluate(() => document.activeElement?.id)).toBe('jadoubeBtn');
    await white.keyboard.press('Space'); // J'adoube, with the knight in the hand
    await white.mouse.up();

    // The knight is not put back: it stands on f3 on both boards, and nobody read "J'adoube".
    for (const page of [white, black]) {
      await expect(freePiece(page, 'f3')).toHaveAttribute('data-piece', 'WHITE_KNIGHT');
      await expect(freePiece(page, 'g1')).toHaveCount(0);
      await expect(jadoube(page)).toBeEnabled();
    }
    await expect(arbiter(white)).not.toContainText('adjustment is undone');
    await expect(info(black)).not.toContainText("J'adoube");

    // Nf3 is the move that was made.
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
    await expect(arbiter(black)).toHaveText('Your turn.');
  });

test('a piece adjusted before the answer to J\'adoube arrives is not taken as touched: the claim asks for the move',
  async ({ browser }) => {
    // One move short of the fifty-move rule.
    game = await startTwoPlayerGame(browser, { fen: '4k3/8/8/8/3R4/8/8/4K3 w - - 99 51' });
    const { white } = game;
    // Everything the server sends White arrives 650 ms late.
    await white.evaluate(() => {
      const socket = (window as any).game.ws.ws;
      const deliver = socket.onmessage;
      socket.onmessage = (event: MessageEvent) => setTimeout(() => deliver(event), 650);
    });

    await jadoube(white).click();
    await dragFree(white, 'd4', 'd4'); // picked up and set down where it stands, before any answer
    await expect(arbiter(white)).toHaveText("White: J'adoube."); // the answer has arrived ...
    await expect(jadoube(white)).toBeEnabled(); // ... and the word that it was used
    expect(await white.evaluate(() => (window as any).game.jadoubeSaid)).toBe(false);

    // The rook was adjusted, not touched: the claim with a move asks for the move.
    await white.locator('#claimFiftyMoveWithMoveBtn').click();
    await expect(white.locator('#sanInputPanel')).toBeVisible();
    await white.locator('#sanInput').fill('Rd1');
    await white.locator('#submitClaimMoveBtn').click();
    await expectGameResult(white, SCORE_DRAW);
  });

test('a page that lost its connection while J\'adoube was said has its button back after it was used',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await jadoube(white).click();
    await expect(info(black)).toHaveText("White: J'adoube.");
    await expect(jadoube(black)).toBeDisabled();

    // Black's connection breaks; the page stays open.
    await black.evaluate(() => {
      const ws = (window as any).game.ws;
      ws.shouldReconnect = false;
      ws.ws.close();
    });
    await dragFree(white, 'g1', 'g1'); // White picks the knight up and sets it down meanwhile
    await expect(jadoube(white)).toBeEnabled();

    // Black is back.
    await black.evaluate(() => {
      const ws = (window as any).game.ws;
      ws.shouldReconnect = true;
      ws._open(null, null, true);
    });
    await expect(jadoube(black)).toBeEnabled();

    await dragFree(white, 'e2', 'e4');
    await pressClock(white);
    await expect(arbiter(black)).toHaveText('Your turn.');
    await expect(jadoube(black)).toBeEnabled();
    await expectSamePlacements(white, black);
  });

test('a piece in the hand for an adjustment is adjusted although the opponent presses the player\'s clock',
  async ({ browser }) => {
    game = await startTwoPlayerGame(browser);
    const { white, black } = game;
    await dragFree(white, 'e2', 'e4', { dx: 0.2 });
    await jadoube(white).click();
    await expect(info(black)).toHaveText("White: J'adoube.");
    await carry(white, freePiece(white, 'e4'), await pointOn(white, 'e4'));
    await black.locator('#topClockBtn').click();
    await expect(white.locator('#chessClock')).toHaveClass(/paused/);
    await white.mouse.up();
    await expect(white.locator('#chessClock')).not.toHaveClass(/paused/, { timeout: 15_000 });
    await expect(arbiter(white)).not.toContainText('You cannot adjust');
    expect(Math.abs((await placementOn(white, 'e4')).x - (4 * 1024 + 512))).toBeLessThan(40);
    await expectSamePlacements(white, black);
    await pressClock(white);
    await expect(arbiter(white)).toHaveText("Move accepted. Opponent's turn.");
  });
