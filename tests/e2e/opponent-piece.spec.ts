import { test, expect, Page } from '@playwright/test';
import {
  startTwoPlayerGame,
  TwoPlayerGame,
  expectGameResult,
  clickRestore,
  resign,
} from './helpers/app';
import { dragPiece, pressClock, expectPiece, expectEmpty } from './helpers/board';

// Moving an OPPONENT's piece — never legal, arbiter escalation per A-007:
// notice + restore, notice + warning + restore, loss of the game on the third time.

let game: TwoPlayerGame;

test.afterEach(async () => {
  for (const context of game?.contexts ?? []) {
    await context.close();
  }
});

test('moving an opponent\'s piece escalates: restore, restore + warning, then loss', async ({ browser }) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;

  // First time: White (to move) drags BLACK's e7 pawn. The arbiter pauses the game and requires
  // a restore; Black sees what happened passively below the clock.
  await dragPiece(white, 'e7', 'e5');
  await expect(white.locator('#arbiterMessage')).toContainText('You moved an opponent');
  await expect(white.locator('#arbiterMessage')).not.toContainText('Warning');
  await expect(black.locator('#opponentInfoPanel')).toContainText('moved one of your pieces');
  await expect(white.locator('#chessClock')).toHaveClass(/paused/);

  // The player reverts; the clock restarts (auto-resume) and the pawn is back on e7.
  await clickRestore(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Game continues', { timeout: 15_000 });
  await expectPiece(white, 'e7', 'BLACK_PAWN');

  // Second time: same intervention plus the warning.
  await dragPiece(white, 'e7', 'e5');
  await expect(white.locator('#arbiterMessage')).toContainText(
    'Warning: the next time you move an opponent\'s piece, you lose the game');
  await expect(black.locator('#opponentInfoPanel')).toContainText('been warned');
  await clickRestore(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Game continues', { timeout: 15_000 });

  // Third time: White loses the game.
  await dragPiece(white, 'e7', 'e5');
  await expect(white.locator('#arbiterMessage')).toContainText('you lose the game');
  await expect(black.locator('#arbiterMessage')).toContainText('repeatedly moved your pieces');
  await expectGameResult(white, '0-1');
  await expectGameResult(black, '0-1');
  await expect(black.locator('#gameResultReason')).toContainText(
    'White loses the game by repeatedly moving the opponent\'s pieces.');
});

test('revert after a completed move preserves that move and only undoes later piece displacement', async ({
  browser,
}) => {
  game = await startTwoPlayerGame(browser);
  const { white, black } = game;

  await dragPiece(white, 'e2', 'e4');
  await dragPiece(white, 'e7', 'e5');

  await expect(white.locator('#arbiterMessage')).toContainText('You moved an opponent');
  await clickRestore(white);

  await expectPiece(white, 'e4', 'WHITE_PAWN');
  await expectEmpty(white, 'e2');
  await expectPiece(white, 'e7', 'BLACK_PAWN');
  await expectEmpty(white, 'e5');
  await expectPiece(black, 'e4', 'WHITE_PAWN');
  await expectPiece(black, 'e7', 'BLACK_PAWN');

  await expect(white.locator('#arbiterMessage')).toContainText('Your move is final', { timeout: 15_000 });
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Move accepted');
  await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
});

/** The pieces on the board, as the page draws them. */
const drawnPieces = (page: Page) => page.locator('#board .piece');
/** The piece in the opponent's hand. */
const inTheAir = (page: Page) => page.locator('.opponent-floating-piece');

for (const free of [true, false]) {
  const pieces = free ? 'free placement' : 'centred pieces';

  // docs/e-005-placement-review.md, finding 7: the release that lost the game never reached the opponent.
  test(`the piece whose release loses the game lies on both boards, and none is left in the air (${pieces})`, async ({
    browser,
  }) => {
    game = await startTwoPlayerGame(browser, { free });
    const { white, black } = game;
    for (let i = 0; i < 2; i++) {
      await dragPiece(white, 'e7', 'e5');
      await expect(white.locator('#arbiterMessage')).toContainText('You moved an opponent');
      await clickRestore(white);
      await expect(white.locator('#arbiterMessage')).toContainText('Game continues', { timeout: 15_000 });
    }
    await dragPiece(white, 'e7', 'e5');
    for (const page of [white, black]) {
      await expectGameResult(page, '0-1');
      await expectPiece(page, 'e5', 'BLACK_PAWN');
      await expectEmpty(page, 'e7');
      await expect(drawnPieces(page)).toHaveCount(32);
      await expect(inTheAir(page)).toHaveCount(0);
    }

    await white.locator('#rematchBtn').click();
    await expect(black.locator('#arbiterMessage')).toContainText('offers a rematch');
    await black.locator('#rematchBtn').click();
    for (const page of [white, black]) {
      await expect(page.locator('#arbiterMessage')).toContainText('Rematch started');
      await expectPiece(page, 'e7', 'BLACK_PAWN');
      await expect(drawnPieces(page)).toHaveCount(32);
      await expect(inTheAir(page)).toHaveCount(0);
    }
  });

  test(`a game that ends with a piece in the hand puts it back on both boards (${pieces})`, async ({ browser }) => {
    game = await startTwoPlayerGame(browser, { free });
    const { white, black } = game;
    const e2 = (await white.locator('#board .square[data-square="e2"]').boundingBox())!;
    await white.mouse.move(e2.x + e2.width / 2, e2.y + e2.height / 2);
    await white.mouse.down();
    await white.mouse.move(e2.x + e2.width / 2, e2.y - e2.height, { steps: 5 });
    await expect(inTheAir(black)).toBeVisible();
    await resign(black);
    for (const page of [white, black]) {
      await expectGameResult(page, '1-0');
    }
    await white.mouse.up(); // the hand opens after the end: nothing is moved any more
    for (const page of [white, black]) {
      await expectPiece(page, 'e2', 'WHITE_PAWN');
      await expect(drawnPieces(page)).toHaveCount(32);
      await expect(page.locator('.floating-piece')).toHaveCount(0);
    }
  });
}

for (const free of [true, false]) {
  test(`a player who comes back to a finished game sees every piece once (${
    free ? 'free placement' : 'centred pieces'})`, async ({ browser }) => {
    // Black's connection breaks while White holds the pawn; White lets it go on e4 and resigns.
    game = await startTwoPlayerGame(browser, { free });
    const { white, black } = game;
    const e2 = (await white.locator('#board .square[data-square="e2"]').boundingBox())!;
    await white.mouse.move(e2.x + e2.width / 2, e2.y + e2.height / 2);
    await white.mouse.down();
    await white.mouse.move(e2.x + e2.width / 2, e2.y - e2.height * 1.5, { steps: 5 });
    await expect(inTheAir(black)).toBeVisible();
    await black.evaluate(() => {
      const ws = (window as any).game.ws;
      ws.shouldReconnect = false;
      ws.ws.close();
    });
    await white.mouse.up();
    await expectPiece(white, 'e4', 'WHITE_PAWN');
    await resign(white);
    await expectGameResult(white, '0-1');
    await black.evaluate(() => {
      const ws = (window as any).game.ws;
      ws.shouldReconnect = true;
      ws._open(null, null, true);
    });
    await expectGameResult(black, '0-1');
    await expectPiece(black, 'e4', 'WHITE_PAWN');
    await expectEmpty(black, 'e2');
    await expect(drawnPieces(black)).toHaveCount(32);
    await expect(inTheAir(black)).toHaveCount(0);
  });
}
