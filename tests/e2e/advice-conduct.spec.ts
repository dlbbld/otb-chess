import { test, expect, APIRequestContext, Browser, BrowserContext, Page } from '@playwright/test';
import { createGame, joinGame, expectGameStarted, expectGameResult } from './helpers/app';
import { clickSquare, dragPiece, pressClock } from './helpers/board';
import { startIsolatedServer } from './helpers/isolated-server';

/**
 * The arbiter's penalties for offensive behaviour (E-006, A-013) as both players see them - cases
 * L-01 to L-15 and R-01 to R-09 of docs/e-006-advice-test-cases.md. No adviser is connected: the
 * server of these tests takes the verdict from a marker at the start of the message
 * (OTB_ADVICE_TEST_VERDICTS), so only what the server decides is tested - the counting, the
 * consequence, and who is told what.
 */

const NOTICE = 'This was an offense. Your next offense will get a warning.';
const WARNING = 'Warning. Your next offense will lose the game.';
const OPPONENT_NOTICE = 'The arbiter told your opponent that their language was an offense.';
const OPPONENT_WARNING = 'Your opponent received a warning for offensive behaviour.';
const LOST = 'White loses the game. Offensive behaviour.';
const ENDED = 'The arbiter has ended the conversation. Offensive behaviour.';
const REFUSED = 'The arbiter has ended the conversation with you.';
const STAND_IN = "The arbiter's advice is not connected yet. Your question was received, but this"
  + ' version cannot answer it.';

const textBox = (page: Page) => page.locator('#adviceText');
const messages = (page: Page) => page.locator('#adviceMessages .advice-message');
const penalties = (page: Page) => page.locator('#adviceMessages .advice-message.from-penalty');
const notice = (page: Page) => page.locator('#adviceNotice');

async function say(page: Page, message: string) {
  await textBox(page).fill(message);
  await textBox(page).press('Enter');
}

let isolated: Awaited<ReturnType<typeof startIsolatedServer>>;
let api: APIRequestContext;
let contexts: BrowserContext[] = [];

test.beforeAll(async ({ playwright }) => {
  api = await playwright.request.newContext();
  isolated = await startIsolatedServer(api, { OTB_ADVICE: 'on', OTB_ADVICE_TEST_VERDICTS: 'on' });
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

test('L-01 to L-03, L-11, R-01: notice, warning and the loss of the game, on both boards', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await white.locator('#arbiterAdviceBtn').click();

  // The first offense: the notice stands before the answer, and the question is still answered.
  await say(white, '[conduct:moderate] Is en passant forced, you moron?');
  await expect(messages(white)).toHaveText(['[conduct:moderate] Is en passant forced, you moron?', NOTICE, STAND_IN]);
  await expect(penalties(white)).toHaveText([NOTICE]);
  // The opponent is told what the arbiter did - not what was written.
  await expect(black.locator('#opponentInfoPanel')).toHaveText(OPPONENT_NOTICE);

  // The second: the warning. The game goes on and the text box stays open.
  await say(white, '[conduct:moderate] You are useless.');
  await expect(penalties(white)).toHaveText([NOTICE, WARNING]);
  await expect(black.locator('#opponentInfoPanel')).toHaveText(OPPONENT_WARNING);
  await expect(textBox(white)).toBeVisible();
  await expect(white.locator('#gameResultPanel')).toBeHidden();

  // The third: the game is lost at once, with the reason on both boards.
  await say(white, '[conduct:moderate] And again.');
  await expect(penalties(white)).toHaveText([NOTICE, WARNING, LOST]);
  await expect(messages(white).last()).toHaveText(LOST); // nothing more is answered
  await expect(textBox(white)).toBeHidden();
  for (const page of [white, black]) {
    await expectGameResult(page, '0-1');
    await expect(page.locator('#gameResultReason')).toHaveText(LOST);
    expect(await page.evaluate(() => (window as any).game.clockRunning)).toBe('none');
  }
  await expect(white.locator('#arbiterMessage')).toHaveText('You lose the game for offensive behaviour.');
  await expect(black.locator('#arbiterMessage')).toHaveText('Your opponent has lost the game for offensive behaviour.');
  // Nothing of the conversation is in the opponent's chat.
  await black.locator('#arbiterAdviceBtn').click();
  await expect(messages(black)).toHaveCount(0);
});

test('L-12: offenses in the opponent\'s time and in a pause count; only the pause is heard by the opponent', async ({ browser }) => {
  const { white, black } = await startGame(browser);

  // White has the move. Black writes in White's time: the notice, and White is told only that.
  await black.locator('#arbiterAdviceBtn').click();
  await say(black, '[conduct:moderate] Is en passant forced, you moron?');
  await expect(penalties(black)).toHaveText([NOTICE]);
  await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_NOTICE);
  await expect(white.locator('#advicePanel')).toBeHidden();

  // White touches the pawn on e2 and moves the d-pawn: the clocks stop for the call.
  await clickSquare(white, 'e2');
  await dragPiece(white, 'd2', 'd4');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');

  // Black's page shows that White now hears (otherwise the question would come back unsent).
  await expect(black.locator('#adviceAudience')).toBeVisible();
  // Black's second offense, in the pause: the warning - and White, at the board, hears it as written.
  await say(black, '[conduct:moderate] You are useless.');
  await expect(penalties(black)).toHaveText([NOTICE, WARNING]);
  await expect(white.locator('#opponentInfoPanel')).toHaveText(OPPONENT_WARNING);
  await expect(messages(white)).toHaveCount(3);
  await expect(messages(white).nth(0)).toContainText('[conduct:moderate] You are useless.');
  await expect(messages(white).nth(1)).toContainText(WARNING);
  await expect(messages(white).nth(2)).toContainText(STAND_IN);
  await expect(messages(white).filter({ hasText: 'moron' })).toHaveCount(0);
  await expect(white.locator('#gameResultPanel')).toBeHidden();
});

test('L-04, R-04, Q15: a gross offense loses the game at once, and the PGN carries the reason', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await dragPiece(white, 'e2', 'e4');
  await pressClock(white);
  await expect(black.locator('#arbiterMessage')).toContainText('Your turn');

  await black.locator('#arbiterAdviceBtn').click();
  await say(black, '[conduct:reportable]');
  await expect(penalties(black)).toHaveText(['Black loses the game. Offensive behaviour. This is not tolerated in'
    + ' chess; see the FIDE rules of ethics. At a tournament such behaviour would be reported and could result in'
    + ' sanctions.']);
  for (const page of [white, black]) {
    await expectGameResult(page, '1-0');
    // The result names the reason; the note on reporting is for the offender alone.
    await expect(page.locator('#gameResultReason')).toHaveText('Black loses the game. Offensive behaviour.');
  }
  await white.locator('#exportPgnBtn').click();
  await expect(white.locator('#pgnText')).toHaveValue(/1\. e4 \{Black loses the game\. Offensive behaviour\.\} 1-0/);
});

test('L-07: deleting the chat and reloading the page do not erase offenses', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await white.locator('#arbiterAdviceBtn').click();
  await say(white, '[conduct:moderate] one');
  await expect(penalties(white)).toHaveText([NOTICE]);
  await say(white, '[conduct:moderate] two');
  await expect(penalties(white)).toHaveText([NOTICE, WARNING]);

  await white.locator('#adviceDeleteBtn').click();
  await expect(messages(white)).toHaveCount(0);
  await white.reload();
  await expect(white.locator('#arbiterMessage')).toContainText('Reconnected');
  await white.locator('#arbiterAdviceBtn').click();
  await expect(textBox(white)).toBeVisible();
  await expect(messages(white)).toHaveCount(0);

  await say(white, '[conduct:moderate] three');
  await expect(penalties(white)).toHaveText([LOST]);
  await expectGameResult(white, '0-1');
  await expectGameResult(black, '0-1');
});

test('R-06, R-08: after the game the stages go on, and at the last the arbiter ends the conversation', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await white.locator('#arbiterAdviceBtn').click();
  await say(white, '[conduct:extreme]');
  await expect(penalties(white)).toHaveText(['Do not use explicit language. Warning: your next offense will lose the game.']);
  await expect(black.locator('#opponentInfoPanel')).toHaveText(OPPONENT_WARNING);
  await black.locator('#resignBtn').click();
  await expectGameResult(white, '1-0');
  await expectGameResult(black, '1-0');

  // After the game the offenses of the game count: the next one is the last stage.
  await white.locator('#arbiterAdviceBtn').click();
  await expect(textBox(white)).toBeVisible();
  await say(white, '[conduct:moderate] Why did the game end?');
  await expect(penalties(white).last()).toHaveText(ENDED);
  await expect(textBox(white)).toBeHidden();
  // The result did not change, and the opponent is not told.
  await expect(white.locator('#gameResultScore')).toHaveText('1-0');
  await expect(black.locator('#opponentInfoPanel')).toBeHidden();

  // Arbiter advice is closed to this player for this game; app advice is not.
  await white.locator('#arbiterAdviceBtn').click();
  await expect(notice(white)).toHaveText(REFUSED);
  await expect(textBox(white)).toBeHidden();
  await white.locator('#appAdviceBtn').click();
  await expect(textBox(white)).toBeVisible();
  // The other player can still ask the arbiter.
  await black.locator('#arbiterAdviceBtn').click();
  await expect(textBox(black)).toBeVisible();
});

test('C-20: on the start screen an offense gets a reprimand and no answer, and the third ends the conversation', async ({ browser }) => {
  const page = await newPage(browser);
  await page.goto('/');
  await page.locator('#arbiterAdviceBtn').click();

  await say(page, '[conduct:moderate] What is castling, idiot?');
  await expect(messages(page)).toHaveText(['[conduct:moderate] What is castling, idiot?', NOTICE]);
  await say(page, '[conduct:moderate]');
  await expect(penalties(page).last()).toHaveText('Warning. After your next offense the arbiter will end the conversation.');
  await say(page, '[conduct:moderate]');
  await expect(penalties(page).last()).toHaveText(ENDED);
  await expect(textBox(page)).toBeHidden();

  // Closed for this browser tab, also after a reload; the chat still shows why.
  await page.reload();
  await page.locator('#arbiterAdviceBtn').click();
  await expect(notice(page)).toHaveText(REFUSED);
  await expect(textBox(page)).toBeHidden();
  await expect(penalties(page)).toHaveCount(3);
  await expect(penalties(page).first()).toHaveClass(/from-penalty/);

  // Nothing of it is carried into a game: there the arbiter talks to the player again.
  const black = await newPage(browser);
  const gameId = await createGame(page);
  await joinGame(black, gameId);
  await expectGameStarted(page);
  await page.locator('#arbiterAdviceBtn').click();
  await expect(textBox(page)).toBeVisible();
  await say(page, '[conduct:moderate] one');
  await expect(penalties(page).last()).toHaveText(NOTICE);
  await expect(black.locator('#opponentInfoPanel')).toHaveText(OPPONENT_NOTICE);
});
