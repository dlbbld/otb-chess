import { test, expect, APIRequestContext, Browser, BrowserContext, Page } from '@playwright/test';
import { createGame, joinGame, expectGameStarted, resign, expectGameResult, startTwoPlayerGame } from './helpers/app';
import { dragPiece, pressClock, pressOpponentClock } from './helpers/board';
import { startIsolatedServer } from './helpers/isolated-server';

/**
 * Advice (E-006): requesting and asking the arbiter and app advice - cases G-01 to G-12 of
 * docs/e-006-advice-test-cases.md, as far as the page shows them. No adviser is connected yet:
 * a question is answered by a stand-in that says so. Who may ask and when is the server's
 * decision and does not depend on the adviser.
 */

const ONLY_ON_YOUR_MOVE = 'You can only ask the arbiter while you have the move and your clock is running.';
const OPPONENT_ASKED = 'Your opponent has asked the arbiter for advice.';
const PAUSED_FOR_CALL = 'The clocks are stopped for the call against you. You can ask the arbiter about this call.';
const ARBITER_STAND_IN = "The arbiter's advice is not connected yet. Your question was received, but this"
  + ' version cannot answer it.';
const APP_STAND_IN = 'App advice is not connected yet. Your question was received, but this version cannot answer it.';

const panel = (page: Page) => page.locator('#advicePanel');
const textBox = (page: Page) => page.locator('#adviceText');
const messages = (page: Page) => page.locator('#adviceMessages .advice-message');
const notice = (page: Page) => page.locator('#adviceNotice');

async function ask(page: Page, question: string) {
  await textBox(page).fill(question);
  await textBox(page).press('Enter');
}

// ===== G-01: advice is off unless the owner switches it on (the server of the whole suite) =====

test.describe('advice switched off', () => {
  test('the start screen and the game show nothing of advice, and a request is refused', async ({ browser, request }) => {
    expect(await (await request.get('/api/advice')).json()).toMatchObject({ enabled: false });

    const game = await startTwoPlayerGame(browser);
    try {
      const { white } = game;
      await expect(white.locator('#adviceActions')).toBeHidden();
      await expect(white.locator('#arbiterAdviceBtn')).toBeHidden();
      await expect(white.locator('#appAdviceBtn')).toBeHidden();
      await expect(panel(white)).toHaveCount(0);

      // A request sent to the server anyway, by other means than the page.
      const refusal = await white.evaluate(() => new Promise<any>((resolve) => {
        const ws = (window as any).game.ws;
        ws.on('adviceUnavailable', resolve);
        ws.send({ type: 'adviceRequest', adviser: 'arbiter' });
      }));
      expect(refusal.message).toBe('Advice is switched off.');

      const lobby = await game.contexts[0].newPage();
      await lobby.goto('/');
      await expect(lobby.locator('#createGameBtn')).toBeVisible();
      await expect(lobby.locator('#adviceSection')).toBeHidden();
      await expect(panel(lobby)).toHaveCount(0);
    } finally {
      for (const context of game.contexts) await context.close();
    }
  });
});

// ===== Advice switched on: a server of its own =====

test.describe('advice switched on', () => {
  let isolated: Awaited<ReturnType<typeof startIsolatedServer>>;
  let api: APIRequestContext;
  let contexts: BrowserContext[] = [];

  test.beforeAll(async ({ playwright }) => {
    api = await playwright.request.newContext();
    isolated = await startIsolatedServer(api, { OTB_ADVICE: 'on' });
  });
  test.afterAll(async () => {
    await isolated?.stop();
    await api?.dispose();
  });
  test.afterEach(async () => {
    for (const context of contexts) await context.close();
    contexts = [];
  });

  async function newPage(browser: Browser): Promise<Page> {
    const context = await isolated.context(browser);
    contexts.push(context);
    return context.newPage();
  }

  async function startGame(browser: Browser) {
    const white = await newPage(browser);
    const black = await newPage(browser);
    const gameId = await createGame(white);
    await joinGame(black, gameId);
    await expectGameStarted(white);
    await expectGameStarted(black);
    return { white, black };
  }

  test('G-02: the start screen offers both advisers, and a text box only after the request', async ({ browser }) => {
    const page = await newPage(browser);
    await page.goto('/');
    expect(await (await api.get(`${isolated.baseURL}/api/advice`)).json())
      .toEqual({ enabled: true, maxQuestionChars: 1000, idleMinutes: 30 });

    // Two icons with their purpose; no chat and no text box until one is clicked.
    await expect(page.locator('#arbiterAdviceBtn span')).toHaveText('Request arbiter advice');
    await expect(page.locator('#appAdviceBtn span')).toHaveText('Request app advice');
    await expect(page.locator('#arbiterAdviceBtn svg')).toBeVisible();
    await expect(page.locator('#appAdviceBtn svg')).toBeVisible();
    await expect(panel(page)).toBeHidden();
    await expect(textBox(page)).toBeHidden();

    // App advice: requested, granted, asked.
    await page.locator('#appAdviceBtn').click();
    await expect(page.locator('#adviceTitle')).toHaveText('App advice');
    await expect(textBox(page)).toBeVisible();
    await expect(textBox(page)).toBeFocused();
    await expect(page.locator('#adviceHint')).toContainText('Do not enter personal data.');
    await expect(page.locator('#adviceHint')).toContainText('after 30 minutes without use');
    // No adviser is connected on this server: nothing leaves it, and the note says nothing else.
    await expect(page.locator('#adviceHint')).not.toContainText('Anthropic');
    await ask(page, 'How do I flip the board?');
    await expect(messages(page)).toHaveText(['How do I flip the board?', APP_STAND_IN]);
    await expect(messages(page).nth(0)).toHaveClass(/from-player/);
    await expect(messages(page).nth(1)).toHaveClass(/from-adviser/);
    // The text box stays open for a further question.
    await expect(textBox(page)).toBeVisible();
    await expect(textBox(page)).toHaveValue('');

    // The arbiter: its own request, its own conversation.
    await page.locator('#arbiterAdviceBtn').click();
    await expect(page.locator('#adviceTitle')).toHaveText('Arbiter advice');
    await expect(messages(page)).toHaveCount(0);
    await expect(textBox(page)).toBeVisible();
    await ask(page, 'What is the touch-move rule?');
    await expect(messages(page)).toHaveText(['What is the touch-move rule?', ARBITER_STAND_IN]);

    // Closing the panel closes the text box; the conversation is there again with the next request.
    await page.locator('#adviceCloseBtn').click();
    await expect(panel(page)).toBeHidden();
    await page.locator('#appAdviceBtn').click();
    await expect(messages(page)).toHaveText(['How do I flip the board?', APP_STAND_IN]);
  });

  test('the chat stays for the browser tab: over a reload and from the start screen into the game', async ({ browser }) => {
    const page = await newPage(browser);
    await page.goto('/');
    await page.locator('#arbiterAdviceBtn').click();
    await ask(page, 'What is castling?');
    await expect(messages(page)).toHaveCount(2);

    await page.reload();
    await expect(panel(page)).toBeHidden();
    await page.locator('#arbiterAdviceBtn').click();
    await expect(messages(page)).toHaveText(['What is castling?', ARBITER_STAND_IN]);

    // Into a game in the same tab: waiting for an opponent, the arbiter still answers in general.
    await createGame(page);
    await expect(page.locator('#adviceActions')).toBeVisible();
    await expect(panel(page)).toBeHidden();
    await page.locator('#arbiterAdviceBtn').click();
    await expect(messages(page)).toHaveText(['What is castling?', ARBITER_STAND_IN]);
    await expect(textBox(page)).toBeVisible();

    // Another tab of the same browser has a chat of its own.
    const other = await page.context().newPage();
    await other.goto('/');
    await other.locator('#arbiterAdviceBtn').click();
    await expect(textBox(other)).toBeVisible();
    await expect(messages(other)).toHaveCount(0);
  });

  test('a second window opened from a chat starts with its own conversation', async ({ browser }) => {
    const page = await newPage(browser);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'How do I flip the board?');
    await expect(messages(page)).toHaveCount(2);
    const popup = page.waitForEvent('popup');
    await page.evaluate(() => { window.open('/', '_blank'); });
    const other = await popup;
    await other.locator('#appAdviceBtn').click();
    await expect(textBox(other)).toBeEditable();
    await expect(messages(other)).toHaveCount(0);
    await expect(messages(page)).toHaveCount(2);
  });

  test('a waiting creator loses the lobby grant and advisers keep separate drafts', async ({ browser }) => {
    const black = await newPage(browser);
    const white = await newPage(browser);
    const id = await createGame(black, { side: 'black' });
    await black.locator('#appAdviceBtn').click();
    await textBox(black).fill('How do I flip the board?');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toHaveValue('');
    await textBox(black).fill('What is castling?');
    await joinGame(white, id);
    await expectGameStarted(black);
    await expect(textBox(black)).toBeHidden();
    await black.locator('#appAdviceBtn').click();
    await expect(textBox(black)).toHaveValue('How do I flip the board?');
    await dragPiece(white, 'e2', 'e4');
    await pressClock(white);
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeEditable();
    await expect(textBox(black)).toHaveValue('What is castling?');
  });

  test('Delete chat removes the conversation, also for a later visit of the tab', async ({ browser }) => {
    const page = await newPage(browser);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await expect(page.locator('#adviceDeleteBtn')).toBeDisabled(); // nothing to delete yet
    await ask(page, 'How do I resign?');
    await expect(messages(page)).toHaveCount(2);
    await page.locator('#arbiterAdviceBtn').click();
    await ask(page, 'What is stalemate?');
    await expect(messages(page)).toHaveCount(2);

    await page.locator('#adviceDeleteBtn').click();
    await expect(messages(page)).toHaveCount(0);
    await expect(notice(page)).toHaveText('The chat was deleted.');

    await page.reload();
    await page.locator('#arbiterAdviceBtn').click();
    await expect(textBox(page)).toBeVisible();
    await expect(messages(page)).toHaveCount(0);
    // Only the conversation that was shown was deleted.
    await page.locator('#appAdviceBtn').click();
    await expect(messages(page)).toHaveText(['How do I resign?', APP_STAND_IN]);
  });

  test('G-03, G-10, G-12, G-06: the player on move asks the arbiter, the opponent sees the request, the clock press closes the text box', async ({ browser }) => {
    const { white, black } = await startGame(browser);

    // In the game the two requests are icons with a tooltip, like the other controls.
    await expect(white.locator('#arbiterAdviceBtn')).toHaveAttribute('data-tooltip', 'Request arbiter advice');
    await expect(white.locator('#appAdviceBtn')).toHaveAttribute('data-tooltip', 'Request app advice');
    await expect(white.getByRole('button', { name: 'Request arbiter advice' })).toBeVisible();
    await expect(panel(white)).toBeHidden();

    await white.locator('#arbiterAdviceBtn').click();
    await expect(textBox(white)).toBeVisible();
    await expect(notice(white)).toBeHidden();
    // G-12: the opponent sees the raised hand - and nothing else.
    await expect(black.locator('#opponentInfoPanel')).toHaveText(OPPONENT_ASKED);
    await expect(panel(black)).toBeHidden();

    await ask(white, 'May I castle after my king was in check?');
    await expect(messages(white)).toHaveText(['May I castle after my king was in check?', ARBITER_STAND_IN]);
    // G-10: the text box stays open for a further question on the same move.
    await expect(textBox(white)).toBeVisible();
    await ask(white, 'And after my rook has moved?');
    await expect(messages(white)).toHaveCount(4);

    // G-06: a move, something typed but not sent, the clock.
    await dragPiece(white, 'e2', 'e4');
    await textBox(white).fill('This is never sent');
    await pressClock(white);
    await expect(textBox(white)).toBeHidden();
    await expect(notice(white)).toContainText('Request arbiter advice again on your next move.');
    await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
    await expect(messages(white)).toHaveCount(4);

    // The opponent's own chat with the arbiter holds nothing of it.
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeVisible();
    await expect(messages(black)).toHaveCount(0);
    await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_ASKED);

    // The panel opens below the board and its buttons, as wide as the board: it covers neither
    // the board nor the clock, and the page fits half of a standard screen.
    const panelBox = (await panel(black).boundingBox())!;
    for (const id of ['#board', '#chessClock', '#arbiterPanel', '#adviceActions']) {
      const box = (await black.locator(id).boundingBox())!;
      const apart = panelBox.x >= box.x + box.width || panelBox.x + panelBox.width <= box.x
        || panelBox.y >= box.y + box.height || panelBox.y + panelBox.height <= box.y;
      expect(apart, `the advice panel must not cover ${id}`).toBe(true);
    }
    const boardBox = (await black.locator('#board').boundingBox())!;
    const buttonsBox = (await black.locator('#adviceActions').boundingBox())!;
    expect(panelBox.y).toBeGreaterThanOrEqual(buttonsBox.y + buttonsBox.height);
    expect(Math.abs(panelBox.x - boardBox.x)).toBeLessThan(2);
    expect(Math.abs(panelBox.width - boardBox.width)).toBeLessThan(2);
    await black.setViewportSize({ width: 960, height: 900 });
    expect(await black.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(960);
  });

  test('G-04, G-11: in the opponent\'s time the arbiter cannot be asked, app advice can', async ({ browser }) => {
    const { white, black } = await startGame(browser);

    await black.locator('#arbiterAdviceBtn').click();
    await expect(panel(black)).toBeVisible();
    await expect(notice(black)).toHaveText(ONLY_ON_YOUR_MOVE);
    await expect(textBox(black)).toBeHidden();
    // A refused request shows nothing to the opponent.
    await expect(white.locator('#opponentInfoPanel')).toBeHidden();

    // G-11: app advice does not depend on the move or the clock.
    await black.locator('#appAdviceBtn').click();
    await expect(black.locator('#adviceTitle')).toHaveText('App advice');
    await expect(textBox(black)).toBeVisible();
    await expect(notice(black)).toBeHidden();
    await ask(black, 'How do I offer a draw?');
    await expect(messages(black)).toHaveText(['How do I offer a draw?', APP_STAND_IN]);
    await expect(white.locator('#opponentInfoPanel')).toBeHidden();

    // G-07: a question sent to the arbiter anyway, by other means than the page, is refused.
    const refusal = await black.evaluate(() => new Promise<any>((resolve) => {
      const ws = (window as any).game.ws;
      ws.on('adviceRefused', resolve);
      ws.send({ type: 'adviceAsk', session: sessionStorage.getItem('otb.advice.session'), tab: window.name, adviser: 'arbiter',
        text: 'What should I play?' });
    }));
    expect(refusal).toMatchObject({ adviser: 'arbiter', message: ONLY_ON_YOUR_MOVE, closed: true });

    // On their own move the same player is granted the request.
    await dragPiece(white, 'e2', 'e4');
    await pressClock(white);
    await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeVisible();
    await expect(notice(black)).toBeHidden();
    await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_ASKED);
  });

  test('G-04: a request refused in the opponent\'s time opens the text box when the move comes', async ({ browser }) => {
    const { white, black } = await startGame(browser);

    // The user's journey: Black asks in White's time and is refused; White moves and presses the clock.
    await black.locator('#arbiterAdviceBtn').click();
    await expect(notice(black)).toHaveText(ONLY_ON_YOUR_MOVE);
    await expect(textBox(black)).toBeHidden();
    await dragPiece(white, 'e2', 'e4');
    await pressClock(white);

    await expect(textBox(black)).toBeVisible();
    await expect(notice(black)).toHaveText('You have the move now. You can ask your question.');
    await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_ASKED);
    await ask(black, 'May I castle after my king was in check?');
    await expect(messages(black)).toHaveText(['May I castle after my king was in check?', ARBITER_STAND_IN]);
    await expect(notice(black)).toBeHidden();

    // A refused request whose panel was closed is not made again: the panel stays closed.
    await dragPiece(black, 'e7', 'e5');
    await pressClock(black);
    await black.locator('#arbiterAdviceBtn').click();
    await expect(notice(black)).toHaveText(ONLY_ON_YOUR_MOVE);
    await black.locator('#adviceCloseBtn').click();
    await dragPiece(white, 'g1', 'f3');
    await pressClock(white);
    await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
    await black.waitForTimeout(500);
    await expect(panel(black)).toBeHidden();
  });

  test('G-05, E-09: while the clocks are stopped for a call, only the player it was against may ask', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    // Black presses White's clock while it runs: the arbiter stops the clocks for a call against Black.
    await pressOpponentClock(black);
    await expect(black.locator('#arbiterMessage')).toContainText("Please do not press your opponent's clock");

    // White has the move, but no clock runs and the call was not against White: refused.
    await white.locator('#arbiterAdviceBtn').click();
    await expect(notice(white)).toHaveText(ONLY_ON_YOUR_MOVE);
    await expect(textBox(white)).toBeHidden();

    // Black may ask in the pause the call caused, and White sees the raised hand.
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeVisible();
    await expect(notice(black)).toHaveText(PAUSED_FOR_CALL);
    await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_ASKED);
    await ask(black, 'Why was the game paused?');
    await expect(messages(black)).toHaveText(['Why was the game paused?', ARBITER_STAND_IN]);

    // The arbiter restarts White's clock: the pause is over and Black's text box closes, with a word
    // why. White, refused in the pause, has the move with the clock running and can ask.
    await expect(textBox(black)).toBeHidden({ timeout: 15_000 });
    await expect(notice(black)).toHaveText('The clock runs again. You can ask the arbiter again on your move.');
    await expect(textBox(white)).toBeVisible();
    await expect(notice(white)).toHaveText('You have the move now. You can ask your question.');
  });

  test('after the game both players can ask the arbiter', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    await resign(white);
    await expectGameResult(white, '0-1');
    await expectGameResult(black, '0-1');

    for (const page of [white, black]) {
      await page.locator('#arbiterAdviceBtn').click();
      await expect(textBox(page)).toBeVisible();
      await ask(page, 'Why did the game end?');
      await expect(messages(page)).toHaveText(['Why did the game end?', ARBITER_STAND_IN]);
    }
    // After the game the other player is not told of a request.
    await expect(white.locator('#opponentInfoPanel')).toBeHidden();
    await expect(black.locator('#opponentInfoPanel')).toBeHidden();
  });
});
