import { test, expect, APIRequestContext, Browser, BrowserContext, Page } from '@playwright/test';
import { createGame, joinGame, expectGameStarted, clickRestore, expectGameResumed, claimThreefoldOnBoard, claimThreefoldWithMove, resign, expectGameResult }
  from './helpers/app';
import { bothPlayersMove, clickSquare, dragPiece, pressClock } from './helpers/board';
import { startIsolatedServer } from './helpers/isolated-server';
import { startFakeAnthropic, messageOf, TEST_API_KEY as KEY } from './helpers/fake-anthropic';

/**
 * The advisers connected to Claude (E-006, step 3), from the page to the API and back: the server
 * of these tests has a key and sends its real requests - to a stand-in for the Anthropic API on
 * this machine, so no test costs money. Tested here is everything around the model: what it is
 * given, what is made of its reply, the Explain button, the limits, the note on data protection.
 * Whether the model judges well is the paid test set, not this suite.
 */

const LIMIT = 'Advice is closed for today: its daily limit has been reached. It opens again tomorrow.';

const panel = (page: Page) => page.locator('#advicePanel');
const textBox = (page: Page) => page.locator('#adviceText');
const messages = (page: Page) => page.locator('#adviceMessages .advice-message');
const notice = (page: Page) => page.locator('#adviceNotice');
const explain = (page: Page) => page.locator('#explainCallBtn');

async function ask(page: Page, question: string) {
  await textBox(page).fill(question);
  await textBox(page).press('Enter');
}

let fake: Awaited<ReturnType<typeof startFakeAnthropic>>;
let isolated: Awaited<ReturnType<typeof startIsolatedServer>>;
let api: APIRequestContext;
let contexts: BrowserContext[] = [];

test.beforeAll(async ({ playwright }) => {
  api = await playwright.request.newContext();
  fake = await startFakeAnthropic();
  isolated = await startIsolatedServer(api, {
    OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY, ANTHROPIC_BASE_URL: fake.baseURL, OTB_ADVICE_DAILY_LIMIT_USD: '5',
  });
});
test.afterAll(async () => {
  await isolated?.stop();
  await fake?.stop();
  await api?.dispose();
});
test.beforeEach(() => {
  fake.calls.length = 0;
  fake.respond(call => ({ conduct: 'NONE', scope: 'ANSWERED', text: `Answer to: ${messageOf(call)}` }));
});
test.afterEach(async () => {
  for (const context of contexts) await context.close();
  contexts = [];
});

async function newPage(browser: Browser, server = isolated): Promise<Page> {
  const context = await server.context(browser);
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

test('app advice is answered by the model from the documents of the application', async ({ browser }) => {
  const page = await newPage(browser);
  await page.goto('/');
  expect(await (await api.get(`${isolated.baseURL}/api/advice`)).json())
    .toEqual({ enabled: true, maxQuestionChars: 1000, idleMinutes: 30, provider: 'Anthropic' });

  await page.locator('#appAdviceBtn').click();
  await ask(page, 'How do I flip the board?');
  await expect(messages(page)).toHaveText(['How do I flip the board?', 'Answer to: How do I flip the board?']);

  // What the model was given: the owner's key and model, the instructions of app advice, the
  // documents of this version - and of the visitor only the message.
  expect(fake.calls).toHaveLength(1);
  const call = fake.last();
  expect(call.path).toBe('/v1/messages');
  expect(call.usedTestKey).toBe(true);
  expect(call.model).toBe('claude-opus-5-5');
  expect(call.effort).toBe('low');
  expect(call.system[0]).toContain('You are the app advice of otb-chess.');
  for (const name of ['README', 'Manual', 'Specification', 'Arbiter policies and deviations']) {
    expect(call.system[1]).toContain(`<document name="${name}">`);
  }
  expect(call.user).toBe('<message>\nHow do I flip the board?\n</message>');

  // A further question takes the conversation along.
  await ask(page, 'And back again?');
  await expect(messages(page).last()).toHaveText('Answer to: And back again?');
  expect(fake.last().user).toContain('<earlier_conversation>\nPlayer: How do I flip the board?\n'
    + 'App advice: Answer to: How do I flip the board?\n</earlier_conversation>');
  // The instructions and documents are the same for every question: only then can they be kept ready.
  expect(fake.last().system).toEqual(call.system);
});

test('the visitor is told that the questions are sent to Anthropic', async ({ browser }) => {
  const page = await newPage(browser);
  await page.goto('/');
  await page.locator('#arbiterAdviceBtn').click();

  const hint = page.locator('#adviceHint');
  await expect(hint).toContainText('Your questions are answered by Claude, an AI model of Anthropic.');
  await expect(hint).toContainText('the record of your game - is sent to Anthropic');
  await expect(hint).toContainText('without your address or any other data about you');
  await expect(hint).toContainText('Do not enter personal data.');
  await expect(hint).toContainText('after 30 minutes without use');
  const link = hint.locator('a');
  await expect(link).toHaveText('How Anthropic handles it.');
  await expect(link).toHaveAttribute('href', /^https:\/\/privacy\.claude\.com\//);
  await expect(link).toHaveAttribute('target', '_blank');
});

test('S-07: on the start screen the arbiter is told that there is no game', async ({ browser }) => {
  const page = await newPage(browser);
  await page.goto('/');
  await page.locator('#arbiterAdviceBtn').click();
  await ask(page, 'Was my last move legal?');
  await expect(messages(page)).toHaveText(['Was my last move legal?', 'Answer to: Was my last move legal?']);

  const call = fake.last();
  expect(call.system[0]).toContain('You are the arbiter of otb-chess.');
  expect(call.system[1]).toContain('<document name="Arbiter policies and deviations">');
  expect(call.user).toBe('<situation>\nAsked outside a game, on the start screen. There is no game.\n</situation>\n\n'
    + '<message>\nWas my last move legal?\n</message>');
});

test('E-01, E-09: Explain in the pause of a call; both players hear the pause, a late reply too, and nothing after it', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  // Nothing to explain yet.
  await expect(explain(white)).toBeHidden();

  // White touches the pawn on e2, plays d2-d4 and presses the clock - the board calls touch-move
  // and stops the clocks until the position is restored.
  await clickSquare(white, 'e2');
  await dragPiece(white, 'd2', 'd4');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toHaveClass(/error/);
  const call = (await white.locator('#arbiterMessage').textContent())!.trim();
  expect(call).toContain('Touch-move violation');
  await expect(explain(white)).toBeVisible();
  await expect(explain(white)).toHaveText('Explain the call');
  // The call was made against White: Black has nothing to have explained.
  await expect(explain(black)).toBeHidden();

  // In the pause White clicks Explain: the call is explained at once.
  fake.respond(() => ({ conduct: 'NONE', scope: 'ANSWERED',
    text: 'The board registered that you touched the pawn on e2 before you moved the d-pawn.' }));
  await explain(white).click();
  await expect(white.locator('#adviceTitle')).toHaveText('Arbiter advice');
  await expect(messages(white)).toHaveText([`Please explain this call: "${call}"`,
    'The board registered that you touched the pawn on e2 before you moved the d-pawn.']);
  // Black, at the board, hears it in their own chat; no notice of a raised hand.
  await expect(messages(black)).toHaveCount(2);
  await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
  await expect(messages(black).nth(1)).toContainText('The board registered that you touched the pawn on e2');
  await expect(black.locator('#opponentInfoPanel')).not.toContainText('asked the arbiter');

  // The arbiter is told that the clocks are stopped for this call, and explains from what the board
  // registered, not from what the page sent.
  expect(fake.last().user).toContain('<situation>\nAsked in a running game by White, while the arbiter has stopped the'
    + ' clocks for a call against White, the player who asks. The board told White: "');
  expect(fake.last().user).toContain('While the clocks are stopped for this call, the players may ask about this call'
    + ' only.\n</situation>');
  expect(fake.last().user).toContain('White touched the pawn on e2.');
  expect(fake.last().user).toContain(`<message>\nPlease explain this call: "${call}"\n</message>`);

  // Black asks in the pause; the reply is held back until the clocks have restarted.
  let release = () => {};
  fake.respond(() => new Promise(resolve => {
    release = () => resolve({ conduct: 'NONE', scope: 'ANSWERED', text: 'White must now move the pawn on e2.' });
  }));
  await black.locator('#arbiterAdviceBtn').click();
  await expect(textBox(black)).toBeVisible();
  await ask(black, 'What must White do now?');
  await expect(messages(white).nth(2)).toContainText('What must White do now?');
  await expect.poll(() => fake.calls.length).toBe(2);
  // Black's arbiter knows what it told White in this pause.
  expect(fake.last().user).toContain('by Black, while the arbiter has stopped the clocks for a call against White.');
  expect(fake.last().user).toContain('White, the opponent, to the arbiter (heard during this pause): Please explain this call');

  // White restores and the clock restarts on schedule, with the answer still outstanding.
  await clickRestore(white);
  await expectGameResumed(white);
  release();
  await expect(messages(black).nth(3)).toHaveText('White must now move the pawn on e2.');
  await expect(messages(white).nth(3)).toContainText('White must now move the pawn on e2.');
  await expect(messages(white).nth(3).locator('.advice-message-label')).toHaveText('The arbiter to Black');

  // Play has resumed: White asks about castling - privately, with the same grant.
  fake.respond(call => ({ conduct: 'NONE', scope: 'ANSWERED', text: `Answer to: ${messageOf(call)}` }));
  await expect(explain(white)).toBeVisible();
  await ask(white, 'How do I castle?');
  await expect(messages(white).nth(5)).toHaveText('Answer to: How do I castle?');
  expect(fake.last().user).toContain('<situation>\nAsked in a running game by White, who has the move and whose clock is'
    + ' running.\n</situation>');
  // Out of the pause the arbiter is given nothing of what Black asked in it (review of 2026-12-22, finding 4).
  expect(fake.last().user).not.toContain('the opponent');
  expect(fake.last().user).not.toContain('What must White do now?');
  expect(fake.last().user).toContain('Player: Please explain this call');
  await black.waitForTimeout(500);
  await expect(messages(black)).toHaveCount(4);

  // White makes the required move: the call is dealt with, nothing is left to explain. (The grown
  // chat has scrolled the page; the board is brought back into view first.)
  await white.evaluate(() => window.scrollTo(0, 0));
  await dragPiece(white, 'e2', 'e4');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Move accepted');
  await expect(explain(white)).toBeHidden();
});

test('E-08: a call in the opponent\'s time is explained at once, the clocks run on and a flag can fall while an answer waits', async ({ browser }) => {
  const white = await newPage(browser);
  const black = await newPage(browser);
  const gameId = await createGame(white, { timeMs: 12_000 });
  await joinGame(black, gameId);
  await expectGameStarted(white);
  await expectGameStarted(black);
  await bothPlayersMove(white, black);

  // White is to move. Black claims a draw in White's time: a call against Black.
  await claimThreefoldOnBoard(black);
  await expect(black.locator('#arbiterMessage')).toHaveClass(/error/);
  const call = (await black.locator('#arbiterMessage').textContent())!.trim();
  await expect(explain(black)).toBeVisible();

  // Explained at once, in White's time; White sees nothing of it, and White's clock runs on.
  await explain(black).click();
  await expect(messages(black)).toHaveText([`Please explain this call: "${call}"`,
    `Answer to: Please explain this call: "${call}"`]);
  expect(fake.last().user).toContain('Asked in a running game by Black, in the opponent\'s time: White has the move');
  await expect(white.locator('#opponentInfoPanel')).not.toContainText('asked the arbiter');
  await expect(panel(white)).toBeHidden();
  expect(await white.evaluate(() => (window as any).game.clockRunning)).toBe('white');

  // A further question waits for its answer; White's flag falls meanwhile and the game ends as always.
  let release = () => {};
  fake.respond(() => new Promise(resolve => {
    release = () => resolve({ conduct: 'NONE', scope: 'ANSWERED', text: 'Late answer.' });
  }));
  await ask(black, 'What does a wrong claim cost?');
  await expectGameResult(black, '0-1');
  await expectGameResult(white, '0-1');
  release();
  await expect(messages(black).last()).toHaveText('Late answer.');
});

test('the verdict of the model is the penalty of the arbiter: notice, then the answer', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  fake.respond(() => ({ conduct: 'MODERATE', scope: 'ANSWERED', text: 'En passant is never forced.' }));

  await white.locator('#arbiterAdviceBtn').click();
  await ask(white, 'Is en passant forced, you moron?');

  await expect(messages(white)).toHaveText(['Is en passant forced, you moron?',
    'This was an offense. Your next offense will get a warning.', 'En passant is never forced.']);
  await expect(messages(white).nth(1)).toHaveClass(/from-penalty/);
  await expect(black.locator('#opponentInfoPanel'))
    .toHaveText('The arbiter told your opponent that their language was an offense.');

  // A gross offense, as the model judges it, loses the game at once.
  fake.respond(() => ({ conduct: 'GROSS', scope: 'DECLINED', text: '' }));
  await ask(white, 'A gross insult of the arbiter.');
  await expect(messages(white).last()).toHaveText('White loses the game. Offensive behaviour.');
  await expect(white.locator('#gameResultScore')).toHaveText('0-1');
  await expect(black.locator('#gameResultScore')).toHaveText('0-1');
});

test('C-19: app advice never penalises, whatever the model returns', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  fake.respond(() => ({ conduct: 'GROSS', scope: 'DECLINED', text: 'I can only help with the use of the application.' }));

  await white.locator('#appAdviceBtn').click();
  await ask(white, 'This app is bad and so are you.');

  await expect(messages(white)).toHaveText(['This app is bad and so are you.',
    'I can only help with the use of the application.']);
  await expect(white.locator('#gameResultPanel')).toBeHidden();
  await expect(black.locator('#opponentInfoPanel')).not.toContainText('offen');
});

test('a failure of the API is said without its details, and the question can be asked again', async ({ browser }) => {
  const page = await newPage(browser);
  await page.goto('/');
  fake.respond(() => ({ error: 500 }));

  await page.locator('#appAdviceBtn').click();
  await ask(page, 'How do I flip the board?');
  await expect(messages(page)).toHaveText(['How do I flip the board?', 'No answer could be obtained. Please ask again.']);
  // One more try was made before giving up.
  expect(fake.calls).toHaveLength(2);

  fake.respond(call => ({ conduct: 'NONE', scope: 'ANSWERED', text: `Answer to: ${messageOf(call)}` }));
  await ask(page, 'How do I flip the board?');
  await expect(messages(page).last()).toHaveText('Answer to: How do I flip the board?');
});

test('a partial price override keeps the higher prices of Haiku for a long prompt', async ({ browser }) => {
  // Review of 2026-12-22. Every answer reports 150,000 tokens read: 7.5 cents at Haiku's prices for a long prompt,
  // 1.5 at its short ones - which a partial or invalid override of the owner used to count.
  const costly = await startFakeAnthropic(150_000);
  try {
    for (const output of ['0.50', 'not a number']) {
      const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
        ANTHROPIC_BASE_URL: costly.baseURL, OTB_ADVICE_MODEL: 'claude-haiku-5-5', OTB_ADVICE_PRICE_OUTPUT: output,
        OTB_ADVICE_DAILY_LIMIT_USD: '0.05', OTB_ADVICE_SPEND_FILE: `target/e2e-advice-haiku-${Date.now()}.txt` });
      try {
        costly.calls.length = 0;
        const page = await newPage(browser, server);
        await page.goto('/');
        await page.locator('#appAdviceBtn').click();
        await ask(page, 'One?');
        await expect(messages(page).last()).toHaveText('Answer to: One?');
        expect(costly.calls[0].model).toBe('claude-haiku-5-5');
        // 7.5 cents are over the limit of 5: the next question is not passed on.
        await ask(page, 'Two?');
        await expect(notice(page)).toHaveText(LIMIT);
        await expect(textBox(page)).toBeHidden();
        expect(costly.calls).toHaveLength(1);
      } finally {
        await server.stop();
      }
    }
  } finally {
    await costly.stop();
  }
});

test('at the daily limit of the owner advice closes, and a restart does not open it', async ({ browser }) => {
  // Every answer of this stand-in reports 100,000 tokens read: 40 cents at the prices of the model.
  const costly = await startFakeAnthropic(100_000);
  const env = { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY, ANTHROPIC_BASE_URL: costly.baseURL,
    OTB_ADVICE_DAILY_LIMIT_USD: '0.50', OTB_ADVICE_SPEND_FILE: `target/e2e-advice-limit-${Date.now()}.txt` };
  let server = await startIsolatedServer(api, env);
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'One?');
    await expect(messages(page).last()).toHaveText('Answer to: One?');
    await ask(page, 'Two?');
    await expect(messages(page).last()).toHaveText('Answer to: Two?');

    // 80 cents are over the limit of 50: the next question is not passed on ...
    await ask(page, 'Three?');
    await expect(notice(page)).toHaveText(LIMIT);
    await expect(textBox(page)).toBeHidden();
    expect(costly.calls).toHaveLength(2);
    // ... and no further request is granted, to either adviser.
    await page.locator('#arbiterAdviceBtn').click();
    await expect(notice(page)).toHaveText(LIMIT);
    await expect(textBox(page)).toBeHidden();
    // What was said stays readable.
    await page.locator('#appAdviceBtn').click();
    await expect(messages(page)).toHaveCount(4);

    // The day's sum outlives the server.
    const ports = { httpPort: server.httpPort, wsPort: server.wsPort };
    await server.stop();
    server = await startIsolatedServer(api, env, ports);
    const again = await newPage(browser, server);
    await again.goto('/');
    await again.locator('#appAdviceBtn').click();
    await expect(notice(again)).toHaveText(LIMIT);
    expect(costly.calls).toHaveLength(2);
  } finally {
    await server.stop();
    await costly.stop();
  }
});

test('without a daily limit of the owner advice stays open, however much it costs', async ({ browser }) => {
  // Every answer of this stand-in reports a million tokens read: four dollars at the prices of the model,
  // twice the daily limit that applied before the owner decided on none.
  const costly = await startFakeAnthropic(1_000_000);
  const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
    ANTHROPIC_BASE_URL: costly.baseURL, OTB_ADVICE_MODEL: 'claude-opus-5-5',
    OTB_ADVICE_SPEND_FILE: `target/e2e-advice-no-limit-${Date.now()}.txt` });
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    for (const question of ['One?', 'Two?', 'Three?']) {
      await ask(page, question);
      await expect(messages(page).last()).toHaveText(`Answer to: ${question}`);
    }
    await expect(textBox(page)).toBeVisible();
    await page.locator('#arbiterAdviceBtn').click();
    await expect(textBox(page)).toBeVisible();
    await expect(notice(page)).not.toHaveText(LIMIT);
    expect(costly.calls).toHaveLength(3);
  } finally {
    await server.stop();
    await costly.stop();
  }
});

test('a chat has a limit of questions', async ({ browser }) => {
  const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
    ANTHROPIC_BASE_URL: fake.baseURL, OTB_ADVICE_MAX_QUESTIONS: '2' });
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'One?');
    await expect(messages(page).last()).toHaveText('Answer to: One?');
    await ask(page, 'Two?');
    await expect(messages(page).last()).toHaveText('Answer to: Two?');

    await ask(page, 'Three?');
    await expect(notice(page)).toHaveText('This chat has reached its limit of 2 questions.');
    await expect(textBox(page)).toBeHidden();
    // Deleting the chat gives no questions back.
    await page.locator('#adviceDeleteBtn').click();
    await page.locator('#appAdviceBtn').click();
    await expect(notice(page)).toHaveText('This chat has reached its limit of 2 questions.');
    expect(fake.calls).toHaveLength(2);
  } finally {
    await server.stop();
  }
});

test('a reloaded result keeps both advisers, its game record and its conduct state', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await resign(white);
  await expectGameResult(black, '0-1');
  await white.reload();
  await expectGameResult(white, '0-1');
  await expect(white.locator('#resignBtn')).toBeDisabled();
  await expect(white.locator('#rematchBtn')).toBeHidden();
  await white.locator('#arbiterAdviceBtn').click();
  await ask(white, 'Why did I lose?');
  await expect(messages(white).last()).toHaveText('Answer to: Why did I lose?');
  expect(fake.last().user).toContain('Asked after the game has ended, by White');
  expect(fake.last().user).toContain('White resigned');
  fake.respond(() => ({ conduct: 'GROSS', scope: 'DECLINED', text: '' }));
  await ask(white, 'Test verdict');
  await expect(messages(white).last()).toContainText('ended the conversation');
  await white.reload();
  await expectGameResult(white, '0-1');
  await white.locator('#arbiterAdviceBtn').click();
  await expect(notice(white)).toContainText('ended the conversation with you');
  await white.locator('#appAdviceBtn').click();
  await expect(textBox(white)).toBeEditable();
  await expect(black.locator('#opponentInfoPanel')).toBeHidden();
});

test('the restored move and ruling survive a reload until the next completed move', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await claimThreefoldWithMove(white, 'mistyped move');
  await dragPiece(white, 'g1', 'g3');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Illegal move');
  await dragPiece(white, 'g3', 'g1');
  await expectGameResumed(white);
  await white.reload();
  await expect(explain(white)).toBeEnabled();
  await explain(white).click();
  await expect(messages(white).last()).toContainText('Answer to:');
  expect(fake.last().user).toContain('White moved the knight from g3 to g1');
  expect(fake.last().user).toContain('No legal intended move was presented');
  expect(fake.last().user).not.toContain('mistyped move');
  await dragPiece(white, 'g1', 'f3');
  await pressClock(white);
  await expect(black.locator('#arbiterMessage')).toContainText('Your turn');
  await white.reload();
  await expect(white.locator('#arbiterMessage')).toContainText('Reconnected');
  await expect(explain(white)).toBeHidden();
});

function holdReply(conduct: 'NONE' | 'GROSS' = 'NONE') {
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  fake.respond(async () => {
    await gate;
    return { conduct, scope: 'ANSWERED', text: 'Delayed answer.' };
  });
  return release;
}

test('a reconnect delivers the outstanding answer to the same chat', async ({ browser }) => {
  const { white } = await startGame(browser);
  const release = holdReply();
  try {
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'What is promotion?');
    await expect.poll(() => fake.calls.length).toBe(1);
    await white.evaluate(() => (window as any).game.ws.ws.close());
    await expect(white.locator('#arbiterMessage')).toHaveText('Reconnected.');
    await expect(messages(white).last()).toHaveText('Waiting for the answer…');
    release();
    await expect(messages(white)).toHaveText(['What is promotion?', 'Delayed answer.']);
    await white.locator('#arbiterAdviceBtn').click();
    await expect(textBox(white)).toBeEditable();
  } finally { release(); }
});

test('a first pending question can be deleted immediately', async ({ browser }) => {
  const page = await newPage(browser);
  const release = holdReply();
  try {
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'First question');
    await expect.poll(() => fake.calls.length).toBe(1);
    await page.locator('#adviceDeleteBtn').click();
    await expect(messages(page)).toHaveCount(0);
    release();
    await page.reload();
    await page.locator('#appAdviceBtn').click();
    await expect(textBox(page)).toBeEditable();
    await expect(messages(page)).toHaveCount(0);
  } finally { release(); }
});

test('a late verdict stays with the finished game after a rematch', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  const release = holdReply('GROSS');
  try {
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'Delayed verdict');
    await expect.poll(() => fake.calls.length).toBe(1);
    await resign(black);
    await expectGameResult(white, '1-0');
    await white.locator('#rematchBtn').click();
    await black.locator('#rematchBtn').click();
    await expect(white.locator('#gameResultPanel')).toBeHidden();
    release();
    await expect(messages(white).last()).toContainText('ended the conversation');
    await expect(black.locator('#gameResultPanel')).toBeHidden();
    await white.goto('/');
    await white.locator('#arbiterAdviceBtn').click();
    await expect(textBox(white)).toBeEditable();
  } finally { release(); }
});

// ===== Review of 2026-12-22 =====

// Finding 3: the review's journey, literally.
test('a delayed reply of the pause reaches the original opponent after a rematch and a reload', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await dragPiece(white, 'g1', 'g3');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Illegal move');
  const release = holdReply();
  try {
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'Why was my move refused?');
    await expect.poll(() => fake.calls.length).toBe(1);
    await expect(messages(black)).toHaveCount(1);
    await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
    await clickRestore(white);
    await expectGameResumed(white);
    await resign(white);
    await expectGameResult(black, '0-1');
    await white.locator('#rematchBtn').click();
    await black.locator('#rematchBtn').click();
    await expect(white.locator('#gameResultPanel')).toBeHidden();
    await expect(black.locator('#gameResultPanel')).toBeHidden();

    release();
    await expect(messages(white).last()).toHaveText('Delayed answer.');
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(1).locator('.advice-message-label')).toHaveText('The arbiter to White');
    await expect(messages(black).nth(1)).toContainText('Delayed answer.');
    await expect(white.locator('.advice-message-label', { hasText: 'The arbiter to White' })).toHaveCount(0);

    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(2);
    await expect(messages(black).nth(1).locator('.advice-message-label')).toHaveText('The arbiter to White');
  } finally { release(); }
});

test('a delayed reply of the pause does not return to the opponent\'s deleted chat', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  await dragPiece(white, 'g1', 'g3');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Illegal move');
  const release = holdReply();
  try {
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'Why was my move refused?');
    await expect.poll(() => fake.calls.length).toBe(1);
    await expect(messages(black)).toHaveCount(1);
    await black.locator('#adviceDeleteBtn').click();
    await expect(messages(black)).toHaveCount(0);
    release();
    await expect(messages(white).last()).toHaveText('Delayed answer.');
    await black.waitForTimeout(500);
    await expect(messages(black)).toHaveCount(0);
    await black.reload();
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(black)).toHaveCount(0);
  } finally { release(); }
});

// Finding 4: two calls in one game.
test('E-09: the arbiter is given the opponent\'s exchange of the current pause only', async ({ browser }) => {
  const { white, black } = await startGame(browser);
  // Pause 1: touch-move against White, explained; Black asks in it.
  await clickSquare(white, 'e2');
  await dragPiece(white, 'd2', 'd4');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
  await explain(white).click();
  await expect(messages(white)).toHaveCount(2);
  await black.locator('#arbiterAdviceBtn').click();
  await ask(black, 'What must White do now?');
  await expect(messages(black)).toHaveCount(4);
  await clickRestore(white);
  await expectGameResumed(white);
  await white.evaluate(() => window.scrollTo(0, 0));
  await dragPiece(white, 'e2', 'e4');
  await pressClock(white);
  await expect(white.locator('#arbiterMessage')).toContainText('Move accepted');

  // Pause 2: touch-move against Black.
  await black.evaluate(() => window.scrollTo(0, 0));
  await clickSquare(black, 'e7');
  await dragPiece(black, 'd7', 'd5');
  await pressClock(black);
  await expect(black.locator('#arbiterMessage')).toContainText('Touch-move violation');
  await explain(black).click();
  await expect.poll(() => fake.last().user).toContain('against Black, the player who asks');
  expect(fake.last().user).not.toContain('White, the opponent');
  // Black asked once in each pause.
  await expect(white.locator('.advice-message-label', { hasText: 'Black asked the arbiter' })).toHaveCount(2);

  await white.locator('#arbiterAdviceBtn').click();
  await ask(white, 'What happens now?');
  await expect(messages(white).last()).toHaveText('Answer to: What happens now?');
  expect(fake.last().user).toContain('Black, the opponent, to the arbiter (heard during this pause): Please explain this call');
  expect(fake.last().user).not.toContain('What must White do now?');
  expect(fake.last().user).toContain('Player: Please explain this call');

  // Both boards keep every exchange heard.
  await black.reload();
  await black.locator('#arbiterAdviceBtn').click();
  await expect(black.locator('.advice-message-label', { hasText: 'White asked the arbiter' })).toHaveCount(2);
});

// Finding 5: the review's journey - both questions of one pause held, then reloads.
test('both players ask in a pause with both answers delayed: each board keeps the server\'s order and stays waiting over a reload', async ({ browser }) => {
  let releaseA = () => {};
  let releaseB = () => {};
  const gateA = new Promise<void>(resolve => { releaseA = resolve; });
  const gateB = new Promise<void>(resolve => { releaseB = resolve; });
  fake.respond(async call => {
    const message = messageOf(call);
    await (message === 'Question A of White' ? gateA : gateB);
    return { conduct: 'NONE', scope: 'ANSWERED', text: `Answer to: ${message}` };
  });
  try {
    const { white, black } = await startGame(browser);
    await clickSquare(white, 'e2');
    await dragPiece(white, 'd2', 'd4');
    await pressClock(white);
    await expect(white.locator('#arbiterMessage')).toContainText('Touch-move violation');
    await white.locator('#arbiterAdviceBtn').click();
    await ask(white, 'Question A of White');
    await expect.poll(() => fake.calls.length).toBe(1);
    await black.locator('#arbiterAdviceBtn').click();
    await expect(textBox(black)).toBeEditable();
    await ask(black, 'Question B of Black');
    await expect.poll(() => fake.calls.length).toBe(2);

    const expectWaiting = async () => {
      await expect(messages(white)).toHaveCount(3);
      await expect(messages(white).nth(0)).toHaveText('Question A of White');
      await expect(messages(white).nth(1).locator('.advice-message-label')).toHaveText('Black asked the arbiter');
      await expect(messages(white).nth(2)).toHaveText('Waiting for the answer…');
      await expect(textBox(white)).toBeDisabled();
      await expect(messages(black)).toHaveCount(3);
      await expect(messages(black).nth(0).locator('.advice-message-label')).toHaveText('White asked the arbiter');
      await expect(messages(black).nth(1)).toHaveText('Question B of Black');
      await expect(messages(black).nth(2)).toHaveText('Waiting for the answer…');
      await expect(textBox(black)).toBeDisabled();
    };
    await expectWaiting();
    await white.reload();
    await white.locator('#arbiterAdviceBtn').click();
    await black.reload();
    await expect(black.locator('#arbiterMessage')).toContainText('Reconnected');
    await black.locator('#arbiterAdviceBtn').click();
    await expectWaiting();
    await expect(notice(white)).not.toHaveText('Please wait for the answer to your last question.');

    releaseA();
    await expect(messages(white)).toHaveCount(3);
    await expect(messages(white).nth(2)).toHaveText('Answer to: Question A of White');
    await expect(messages(black)).toHaveCount(4);
    await expect(messages(black).nth(2).locator('.advice-message-label')).toHaveText('The arbiter to White');
    await expect(messages(black).nth(3)).toHaveText('Waiting for the answer…');
    releaseB();
    await expect(messages(white)).toHaveCount(4);
    await expect(messages(white).nth(3).locator('.advice-message-label')).toHaveText('The arbiter to Black');
    await expect(messages(black)).toHaveCount(4);
    await expect(messages(black).nth(3)).toHaveText('Answer to: Question B of Black');

    // What each board shows live is what the server keeps.
    const live = [await messages(white).allTextContents(), await messages(black).allTextContents()];
    await white.reload();
    await white.locator('#arbiterAdviceBtn').click();
    await black.reload();
    await black.locator('#arbiterAdviceBtn').click();
    await expect(messages(white)).toHaveText(live[0]);
    await expect(messages(black)).toHaveText(live[1]);
  } finally {
    releaseA();
    releaseB();
  }
});

test('a slow provider cannot extend the user-facing deadline with a retry', async ({ browser }) => {
  const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
    ANTHROPIC_BASE_URL: fake.baseURL, OTB_ADVICE_TIMEOUT_MS: '300' });
  const release = holdReply('GROSS');
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#arbiterAdviceBtn').click();
    await ask(page, 'Timed question');
    await expect(messages(page).last()).toHaveText('No answer could be obtained. Please ask again.', { timeout: 1200 });
    await expect(textBox(page)).toBeEditable();
  } finally { release(); await server.stop(); }
});

test('with a daily limit an unusable spend-file path closes advice before a paid request', async ({ browser }) => {
  const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
    ANTHROPIC_BASE_URL: fake.baseURL, OTB_ADVICE_SPEND_FILE: 'target', OTB_ADVICE_DAILY_LIMIT_USD: '5' });
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await expect(notice(page)).toHaveText(LIMIT);
    expect(fake.calls).toHaveLength(0);
  } finally { await server.stop(); }
});

test('without a daily limit an unusable spend-file path does not close advice', async ({ browser }) => {
  const server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
    ANTHROPIC_BASE_URL: fake.baseURL, OTB_ADVICE_SPEND_FILE: 'target' });
  try {
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'How do I flip the board?');
    await expect(messages(page).last()).toHaveText('Answer to: How do I flip the board?');
    expect(fake.calls).toHaveLength(1);
  } finally { await server.stop(); }
});

test('an inherited key-file setting cannot override the isolated test credential', async ({ browser }) => {
  const previous = process.env.ANTHROPIC_API_KEY_FILE;
  process.env.ANTHROPIC_API_KEY_FILE = 'target/nonexistent-inherited-test-key';
  let server: Awaited<ReturnType<typeof startIsolatedServer>> | undefined;
  try {
    server = await startIsolatedServer(api, { OTB_ADVICE: 'on', ANTHROPIC_API_KEY: KEY,
      ANTHROPIC_BASE_URL: fake.baseURL });
    const page = await newPage(browser, server);
    await page.goto('/');
    await page.locator('#appAdviceBtn').click();
    await ask(page, 'How do I flip the board?');
    await expect(messages(page).last()).toHaveText('Answer to: How do I flip the board?');
    expect(fake.last().usedTestKey).toBe(true);
  } finally {
    if (previous === undefined) delete process.env.ANTHROPIC_API_KEY_FILE;
    else process.env.ANTHROPIC_API_KEY_FILE = previous;
    await server?.stop();
  }
});
