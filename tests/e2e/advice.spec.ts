import { test, expect, APIRequestContext, Browser, BrowserContext, Page } from '@playwright/test';
import { createGame, joinGame, expectGameStarted, resign, expectGameResult, startTwoPlayerGame, clickRestore, expectGameResumed }
  from './helpers/app';
import { clickSquare, dragPiece, pressClock } from './helpers/board';
import { startIsolatedServer } from './helpers/isolated-server';

/**
 * Advice (E-006): requesting and asking the arbiter and app advice - cases G-01 to G-12 of
 * docs/e-006-advice-test-cases.md, as far as the page shows them. No adviser is connected yet:
 * a question is answered by a stand-in that says so. Who may ask and when is the server's
 * decision and does not depend on the adviser.
 */

const PAUSED_FOR_CALL = 'The clocks are stopped for a call. You can ask the arbiter about this call. Your'
  + ' opponent sees what you ask now and what the arbiter answers.';
const ARBITER_STAND_IN = "The arbiter's advice is not connected yet. Your question was received, but this"
  + ' version cannot answer it.';
const APP_STAND_IN = 'App advice is not connected yet. Your question was received, but this version cannot answer it.';

// A question written while the chat was private, about to be sent at the board (AdviceHandler.NOW_SHARED).
const CONFIRM_SHARED = 'The clocks were stopped for a call: your opponent would see this question and the'
  + " arbiter's answer. It was not sent. Press Send again to ask it at the board.";

const panel = (page: Page) => page.locator('#advicePanel');
const audience = (page: Page) => page.locator('#adviceAudience');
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

  test('G-03, G-10, G-12, G-06: either player asks the arbiter in either time, privately, and the draft stays through the clock', async ({ browser }) => {
    const { white, black } = await startGame(browser);

    // In the game the two requests are icons with a tooltip, like the other controls.
    await expect(white.locator('#arbiterAdviceBtn')).toHaveAttribute('data-tooltip', 'Request arbiter advice');
    await expect(white.locator('#appAdviceBtn')).toHaveAttribute('data-tooltip', 'Request app advice');
    await expect(white.getByRole('button', { name: 'Request arbiter advice' })).toBeVisible();
    await expect(panel(white)).toBeHidden();

    // Black asks while White thinks: White sees nothing of it.
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeVisible();
    await expect(notice(black)).toBeHidden();
    await ask(black, 'May I castle after my king was in check?');
    await expect(messages(black)).toHaveText(['May I castle after my king was in check?', ARBITER_STAND_IN]);
    await expect(white.locator('#opponentInfoPanel')).toBeHidden();
    await expect(panel(white)).toBeHidden();

    // White, on move, asks too; G-10: the text box stays open for a further question.
    await white.locator('#arbiterAdviceBtn').click();
    await expect(textBox(white)).toBeVisible();
    await ask(white, 'And after my rook has moved?');
    await expect(messages(white)).toHaveText(['And after my rook has moved?', ARBITER_STAND_IN]);
    await expect(textBox(white)).toBeVisible();

    // G-06: a draft, a move and the clock press. The text box and the draft stay; it is sent once,
    // in Black's time, and Black learns nothing of it.
    await dragPiece(white, 'e2', 'e4');
    await textBox(white).fill('What is the fifty-move');
    await pressClock(white);
    await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
    await expect(textBox(white)).toBeVisible();
    await expect(textBox(white)).toHaveValue('What is the fifty-move');
    await textBox(white).fill('What is the fifty-move rule?');
    await textBox(white).press('Enter');
    await expect(messages(white)).toHaveText(['And after my rook has moved?', ARBITER_STAND_IN,
      'What is the fifty-move rule?', ARBITER_STAND_IN]);
    await expect(black.locator('#opponentInfoPanel')).toBeHidden();
    // The other player's chat holds nothing of it.
    await expect(messages(black)).toHaveCount(2);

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

  test('G-07, G-11: a question without a request is refused; app advice can always be asked', async ({ browser }) => {
    const { white, black } = await startGame(browser);

    // G-11: app advice does not depend on the move or the clock.
    await black.locator('#appAdviceBtn').click();
    await expect(black.locator('#adviceTitle')).toHaveText('App advice');
    await expect(textBox(black)).toBeVisible();
    await ask(black, 'How do I offer a draw?');
    await expect(messages(black)).toHaveText(['How do I offer a draw?', APP_STAND_IN]);
    await expect(white.locator('#opponentInfoPanel')).toBeHidden();

    // G-07: a question sent to the arbiter without a request, by other means than the page, is refused.
    const refusal = await black.evaluate(() => new Promise<any>((resolve) => {
      const ws = (window as any).game.ws;
      ws.on('adviceRefused', resolve);
      ws.send({ type: 'adviceAsk', session: sessionStorage.getItem('otb.advice.session'), tab: window.name, adviser: 'arbiter',
        text: 'What should I play?' });
    }));
    expect(refusal).toMatchObject({ adviser: 'arbiter', message: 'Please request advice before you ask.', closed: true });
  });

  test('G-05, E-09: in the pause of a call both players may ask about it, and each sees the other\'s exchange', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    // Black talks to the arbiter before the pause: that stays private.
    await black.locator('#arbiterAdviceBtn').click();
    await ask(black, 'Before the pause');
    await expect(messages(black)).toHaveText(['Before the pause', ARBITER_STAND_IN]);

    // White touches the pawn on e2 and moves the d-pawn: the board calls touch-move and stops the clocks.
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    await expect(panel(white)).toBeHidden();
    // Black's open panel says, without a new request, that White now hears.
    await expect(audience(black)).toHaveText(PAUSED_FOR_CALL);

    // Black asks in the pause, with the grant from before. White, at the board, hears it: White's
    // closed panel opens to show it, labelled, without a text box.
    await ask(black, 'Why is the game paused?');
    await expect(messages(black)).toHaveCount(4);
    await expect(panel(white)).toBeVisible();
    await expect(textBox(white)).toBeHidden();
    await expect(messages(white)).toHaveCount(2);
    await expect(messages(white).nth(0).locator('.advice-message-label')).toHaveText('Black asked the arbiter');
    await expect(messages(white).nth(0)).toContainText('Why is the game paused?');
    await expect(messages(white).nth(1).locator('.advice-message-label')).toHaveText('The arbiter to Black');
    await expect(messages(white).nth(1)).toContainText(ARBITER_STAND_IN);
    await expect(messages(white).filter({ hasText: 'Before the pause' })).toHaveCount(0);

    // White, with a newly opened chat, asks too: the notice says what may be asked now, and Black hears it.
    await white.locator('#arbiterAdviceBtn').click();
    await expect(audience(white)).toHaveText(PAUSED_FOR_CALL);
    await ask(white, 'Why must I move the pawn I touched?');
    await expect(messages(white)).toHaveCount(4);
    await expect(messages(black)).toHaveCount(6);
    await expect(messages(black).nth(4).locator('.advice-message-label')).toHaveText('White asked the arbiter');
    await expect(messages(black).nth(4)).toContainText('Why must I move the pawn I touched?');
    await expect(white.locator('#opponentInfoPanel')).not.toContainText('asked the arbiter');

    // What was heard survives a reload, as part of the player's own chat.
    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(6);
    await expect(messages(black).nth(4).locator('.advice-message-label')).toHaveText('White asked the arbiter');

    // White restores; the clock restarts on schedule. Black, whose clock is idle, asks about castling:
    // play has resumed, so the conversation is private again.
    await clickRestore(white);
    await expectGameResumed(white);
    await expect(audience(black)).toBeHidden();
    await ask(black, 'How do I castle?');
    await expect(messages(black)).toHaveCount(8);
    await white.waitForTimeout(500);
    await expect(messages(white)).toHaveCount(4);
  });

  // Review of 2026-12-22, finding 1: the review's journey, literally.
  test('G-15: a private draft does not reach the opponent without confirmation when the clocks stop for a call', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    await black.locator('#arbiterAdviceBtn').click();
    await ask(black, 'Before the pause');
    await expect(messages(black)).toHaveText(['Before the pause', ARBITER_STAND_IN]);
    await expect(audience(black)).toBeHidden();
    // Black starts typing a sensitive question, and White makes the touch-move violation.
    await textBox(black).fill('Is my opponent allowed to look at my scoresheet?');
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    // Without a new request, Black's panel says that White now hears; the draft stays.
    await expect(audience(black)).toHaveText(PAUSED_FOR_CALL);
    await expect(textBox(black)).toHaveValue('Is my opponent allowed to look at my scoresheet?');

    // The first Enter does not send: it asks for confirmation.
    await textBox(black).press('Enter');
    await expect(notice(black)).toHaveText(CONFIRM_SHARED);
    await expect(textBox(black)).toHaveValue('Is my opponent allowed to look at my scoresheet?');
    await expect(messages(black)).toHaveCount(2);
    await white.waitForTimeout(500);
    await expect(panel(white)).toBeHidden();

    // The second sends it at the board.
    await textBox(black).press('Enter');
    await expect(messages(black)).toHaveCount(4);
    await expect(panel(white)).toBeVisible();
    await expect(messages(white).nth(0).locator('.advice-message-label')).toHaveText('Black asked the arbiter');
    await expect(messages(white).nth(0)).toContainText('Is my opponent allowed to look at my scoresheet?');

    // A further question in the same pause is sent at once; the line stays after the first question.
    await ask(black, 'And what happens now?');
    await expect(messages(black)).toHaveCount(6);
    await expect(messages(white)).toHaveCount(4);
    await expect(audience(black)).toHaveText(PAUSED_FOR_CALL);
    await white.locator('#arbiterAdviceBtn').click();
    await expect(audience(white)).toHaveText(PAUSED_FOR_CALL);

    // Shared to private: the line goes when the clocks start, and a question then stays private.
    await textBox(black).fill('Written in the pause');
    await clickRestore(white);
    await expectGameResumed(white);
    await expect(audience(black)).toBeHidden();
    await expect(audience(white)).toBeHidden();
    await textBox(black).press('Enter');
    await expect(messages(black)).toHaveCount(8);
    await white.waitForTimeout(500);
    await expect(messages(white)).toHaveCount(4);
  });

  test('G-14: a question the pause overtakes on its way is returned unsent', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeEditable();
    // Black's page does not learn of the pause before its question leaves: the window the server covers.
    await black.evaluate(() => { (window as any).game.advice.onAudience = () => {}; });
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');

    await ask(black, 'Sensitive question');
    await expect(notice(black)).toHaveText(CONFIRM_SHARED);
    await expect(textBox(black)).toHaveValue('Sensitive question');
    await expect(textBox(black)).toBeEditable();
    await expect(audience(black)).toHaveText(PAUSED_FOR_CALL);
    await expect(messages(black)).toHaveCount(0);
    await white.waitForTimeout(500);
    await expect(panel(white)).toBeHidden();

    await textBox(black).press('Enter');
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(white)).toHaveCount(2);
    await expect(messages(white).nth(0)).toContainText('Sensitive question');
  });

  // Review of the fixes: Explain asks its own question and leaves the player's draft alone.
  test('Explain the call keeps the player\'s unsent draft', async ({ browser }) => {
    const { white } = await startGame(browser);
    await white.locator('#arbiterAdviceBtn').click();
    await expect(textBox(white)).toBeEditable();
    await textBox(white).fill('My own unsent question');
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    await white.locator('#explainCallBtn').click();
    await expect(messages(white)).toHaveCount(2);
    await expect(messages(white).nth(0)).toContainText('Please explain this call');
    await expect(textBox(white)).toHaveValue('My own unsent question');
  });

  // Review of 2026-12-22, finding 6: the review's journey, with the player typing in App advice.
  test('G-16: the opponent asks in the pause while the player types in App advice: the arbiter panel shows it, the drafts stay, nothing is sent', async ({ browser }) => {
    const { white, black } = await startGame(browser);
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeEditable();
    await textBox(black).fill('Private arbiter draft');
    await black.locator('#appAdviceBtn').click();
    await expect(black.locator('#adviceTitle')).toHaveText('App advice');
    await expect(textBox(black)).toBeEditable();
    await textBox(black).fill('How do I flip the');

    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    await white.locator('#arbiterAdviceBtn').click();
    await expect(audience(white)).toHaveText(PAUSED_FOR_CALL);
    await ask(white, 'Why must I move the pawn I touched?');
    await expect(messages(white)).toHaveCount(2);

    // Black's panel turns to the arbiter and shows the exchange, without a text box.
    await expect(black.locator('#adviceTitle')).toHaveText('Arbiter advice');
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
    await expect(messages(black).nth(1).locator('.advice-message-label')).toHaveText('The arbiter to White');
    await expect(textBox(black)).toBeHidden();
    // A key press sends nothing.
    await black.keyboard.press('Enter');
    await white.waitForTimeout(500);
    await expect(messages(white)).toHaveCount(2);
    await expect(messages(black)).toHaveCount(2);

    // The App draft is kept, and the App chat holds nothing of the arbiter.
    await black.locator('#appAdviceBtn').click();
    await expect(black.locator('#adviceTitle')).toHaveText('App advice');
    await expect(textBox(black)).toHaveValue('How do I flip the');
    await expect(textBox(black)).toBeEditable();
    await expect(messages(black)).toHaveCount(0);

    // Only a request opens the arbiter's text box, with the draft and the line that White hears.
    await black.locator('#arbiterAdviceBtn').click();
    await expect(audience(black)).toHaveText(PAUSED_FOR_CALL);
    await expect(textBox(black)).toHaveValue('Private arbiter draft');
    await expect(messages(black)).toHaveCount(2);

    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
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

// ===== Review of 2026-12-22, finding 2: chats that expire during a game =====

test.describe('advice chats that expire during a game', () => {
  let isolated: Awaited<ReturnType<typeof startIsolatedServer>>;
  let api: APIRequestContext;
  let contexts: BrowserContext[] = [];

  test.beforeAll(async ({ playwright }) => {
    api = await playwright.request.newContext();
    isolated = await startIsolatedServer(api, { OTB_ADVICE: 'on', OTB_ADVICE_IDLE_MS: '6000', OTB_ADVICE_PURGE_MS: '500' });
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

  async function pausedGame(browser: Browser) {
    const white = await newPage(browser);
    const black = await newPage(browser);
    const gameId = await createGame(white);
    await joinGame(black, gameId);
    await expectGameStarted(white);
    await expectGameStarted(black);
    await black.locator('#arbiterAdviceBtn').click();
    await ask(black, 'Before the expiry');
    await expect(messages(black)).toHaveText(['Before the expiry', ARBITER_STAND_IN]);
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    return { white, black };
  }

  test('a question in the pause after both chats expired reaches the opponent and survives a reload', async ({ browser }) => {
    const { white, black } = await pausedGame(browser);
    // Both chats expire with the pages open.
    await white.waitForTimeout(6000 + 500 + 1500);

    await white.locator('#arbiterAdviceBtn').click();
    await expect(audience(white)).toHaveText(PAUSED_FOR_CALL);
    await ask(white, 'Why must I move the pawn I touched?');
    await expect(messages(white)).toHaveCount(2);
    // Live on Black's board: the exchange, and nothing of the expired chat.
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
    await expect(messages(black).nth(1).locator('.advice-message-label')).toHaveText('The arbiter to White');
    await expect(messages(black).filter({ hasText: 'Before the expiry' })).toHaveCount(0);

    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
    await expect(messages(black).filter({ hasText: 'Before the expiry' })).toHaveCount(0);

    // White, who has to restore, is shown that instead of the reconnection.
    await white.reload();
    await expect(white.locator('#arbiterMessage')).toContainText('Please restore the position');
    await white.locator('#arbiterAdviceBtn').click();
    await expect(messages(white)).toHaveCount(2);
  });

  test('a question sent into an expired chat comes back into the text box', async ({ browser }) => {
    const { black } = await pausedGame(browser);
    await black.waitForTimeout(6000 + 500 + 1500);
    // The grant went with the expired chat: the question is refused, and kept.
    await ask(black, 'Written after the expiry');
    await expect(notice(black)).toHaveText('Please request advice before you ask.');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toHaveValue('Written after the expiry');
  });

  test('being shown the opponent\'s exchange keeps the chat in use', async ({ browser }) => {
    const { white, black } = await pausedGame(browser);
    await white.waitForTimeout(6000 + 500 + 1500);
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'First');
    await expect(messages(black)).toHaveCount(2);
    await white.waitForTimeout(3500);
    await ask(white, 'Second');
    await expect(messages(black)).toHaveCount(4);
    // More than the idle time since Black's chat was renewed, less since Black was last shown something.
    await white.waitForTimeout(3500);
    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(4);
  });
});
