// Advice (E-006): the two advisers of the app - the arbiter (the rules of chess, the calls of the
// game) and app advice (how to use this application) - on the start screen and on the game page.
//
// Advice is requested first, like raising a hand at the board: a click on an adviser's icon sends
// the request, and only a granted request opens the text box. Who may ask and when is decided by
// the server alone (see AdviceHandler); this page only shows what the server answered.
//
// The server keeps each tab's chat in memory. Restoring it requires the key in sessionStorage
// and the credential held by the same browsing context across reloads and navigation.
class OtbAdvice {
  static SESSION_KEY = 'otb.advice.session';
  static TITLES = { arbiter: 'Arbiter advice', app: 'App advice' };
  // Shown when the text box opens because the move has come to a player who asked before (onOwnMove).
  static YOUR_MOVE_NOW = 'You have the move now. You can ask your question.';
  // Shown when the arbiter is asked in the pause of a call against the player (pausedForCall).
  static PAUSED_FOR_CALL = 'The clocks are stopped for the call against you. You can ask the arbiter about this call.';
  // Shown when the clock restarts for the opponent while the text box of such a pause was open.
  static PAUSE_OVER = 'The clock runs again. You can ask the arbiter again on your move.';
  static EMPTY = {
    arbiter: 'Ask the arbiter about the rules of chess and about the calls made in your game.',
    app: 'Ask how to use this application.',
  };

  // Shows the advice buttons if the owner has switched advice on, and returns the advice of the
  // page - or null, when advice is off: then nothing of it is on the page.
  //   buttons:   the element holding the two request buttons (hidden until advice is known to be on)
  //   panelHost: where the chat panel is put
  //   connect:   async () => a connected GameWebSocket
  static async start({ buttons, panelHost, connect }) {
    let config;
    try {
      const response = await fetch('/api/advice', { cache: 'no-store' });
      config = response.ok ? await response.json() : null;
    } catch (e) {
      config = null;
    }
    if (!config || !config.enabled) return null;
    await OtbAdvice.claimTab();
    return new OtbAdvice(buttons, panelHost, connect, config);
  }

  // A window opened from this one can inherit sessionStorage. Keep the second half of the
  // chat credential in the browsing context itself. A separate lock detects duplicated tabs.
  static async claimTab() {
    const identityKey = 'otb.advice.tab';
    const nonce = () => crypto.getRandomValues(new Uint32Array(4)).join('-');
    const fresh = () => {
      sessionStorage.removeItem(OtbAdvice.SESSION_KEY);
      window.name = 'otb-advice-' + nonce();
      sessionStorage.setItem(identityKey, 'otb-chat-lock-' + nonce());
    };
    if (!window.name.startsWith('otb-advice-') || !sessionStorage.getItem(identityKey)) fresh();
    if (!navigator.locks) return;
    const hold = () => new Promise((resolve, reject) => {
      navigator.locks.request(sessionStorage.getItem(identityKey), { ifAvailable: true }, lock => {
        resolve(!!lock);
        if (lock) return new Promise(release => window.addEventListener('pagehide', release, { once: true }));
      }).catch(reject);
    });
    if (!await hold()) {
      fresh();
      await hold();
    }
  }

  constructor(buttons, panelHost, connect, config) {
    this.connect = connect;
    this.maxChars = config.maxQuestionChars || 1000;
    this.idleMinutes = config.idleMinutes || 30;
    // To whom the questions are sent to be answered; empty while no adviser is connected.
    this.provider = config.provider || '';
    this.chats = { arbiter: [], app: [] };
    // Whether the text box of an adviser is open: a request was granted and still holds.
    this.canWrite = { arbiter: false, app: false };
    // The question that was sent and is not answered yet.
    this.pending = { arbiter: null, app: null };
    this.notice = { arbiter: '', app: '' };
    this.drafts = { arbiter: '', app: '' };
    // The question that is sent as soon as the request for the arbiter is granted (the Explain button).
    this.askOnGrant = null;
    // The notice shown when the request for the arbiter is granted.
    this.noticeOnGrant = '';
    // The request for the arbiter was refused only because the opponent had the move: it is made
    // again when the player's clock starts.
    this.requestOnMove = false;
    // The request for the arbiter was granted for the pause of a call against the player only: it
    // ends with the pause, and is made again when the player's clock starts.
    this.grantedInPause = false;
    this.arbiterEpoch = 0;
    this.arbiterRequests = [];
    this.shown = null;
    this.openedSocket = null;
    this.sessionWaiters = [];

    this.buildPanel(panelHost);
    for (const button of buttons.querySelectorAll('[data-adviser]')) {
      button.addEventListener('click', () => this.request(button.dataset.adviser));
    }
    buttons.style.display = '';
  }

  // === The panel ===

  buildPanel(host) {
    const panel = document.createElement('div');
    panel.id = 'advicePanel';
    panel.className = 'advice-panel';
    panel.style.display = 'none';
    panel.innerHTML = `
      <div class="advice-header">
        <span class="advice-title" id="adviceTitle"></span>
        <button type="button" class="advice-header-btn" id="adviceDeleteBtn">Delete chat</button>
        <button type="button" class="advice-header-btn" id="adviceCloseBtn" aria-label="Close advice">Close</button>
      </div>
      <div class="advice-messages" id="adviceMessages" aria-live="polite"></div>
      <div class="advice-notice" id="adviceNotice" style="display:none;"></div>
      <form class="advice-form" id="adviceForm" style="display:none;">
        <textarea id="adviceText" rows="2" aria-label="Your question" placeholder="Write your question"></textarea>
        <button type="submit" class="action-btn" id="adviceSendBtn">Send</button>
      </form>
      <div class="advice-hint" id="adviceHint"></div>`;
    host.appendChild(panel);
    this.panel = panel;
    this.el = (id) => panel.querySelector('#' + id);
    this.el('adviceText').maxLength = this.maxChars;
    // The note on data protection. With an adviser connected, what is written leaves this server.
    const hint = this.el('adviceHint');
    if (this.provider) {
      hint.append('Your questions are answered by Claude, an AI model of ' + this.provider + '. What you'
        + ' write here - and for the arbiter the record of your game - is sent to ' + this.provider
        + ' for that, without your address or any other data about you. ');
      const link = document.createElement('a');
      link.href = 'https://privacy.claude.com/en/articles/7996866-how-long-do-you-store-my-organization-s-data';
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      link.textContent = 'How ' + this.provider + ' handles it.';
      hint.append(link, ' ');
    }
    hint.append('Do not enter personal data. On this server the chat is kept only in memory, for this'
      + ' browser tab. It is deleted when you delete it, and after ' + this.idleMinutes
      + ' minutes without use.');

    this.el('adviceForm').addEventListener('submit', (event) => {
      event.preventDefault();
      this.ask();
    });
    // Enter sends, Shift+Enter starts a new line.
    this.el('adviceText').addEventListener('keydown', (event) => {
      if (event.key === 'Enter' && !event.shiftKey) {
        event.preventDefault();
        this.ask();
      }
    });
    this.el('adviceDeleteBtn').addEventListener('click', () => this.deleteChat());
    this.el('adviceCloseBtn').addEventListener('click', () => this.close());
  }

  render() {
    const adviser = this.shown;
    this.panel.style.display = adviser ? '' : 'none';
    if (!adviser) return;
    this.panel.dataset.adviser = adviser;
    this.el('adviceTitle').textContent = OtbAdvice.TITLES[adviser];

    const list = this.el('adviceMessages');
    list.innerHTML = '';
    const add = (from, text, extraClass) => {
      const item = document.createElement('div');
      item.className = 'advice-message from-' + from + (extraClass ? ' ' + extraClass : '');
      item.textContent = text; // never as HTML: the text is a visitor's or an adviser's
      list.appendChild(item);
    };
    for (const message of this.chats[adviser]) add(message.from, message.text);
    if (this.pending[adviser] !== null) {
      add('player', this.pending[adviser]);
      add('adviser', 'Waiting for the answer…', 'waiting');
    }
    if (!list.children.length) {
      const empty = document.createElement('div');
      empty.className = 'advice-empty';
      empty.textContent = OtbAdvice.EMPTY[adviser];
      list.appendChild(empty);
    }
    list.scrollTop = list.scrollHeight;

    const notice = this.el('adviceNotice');
    notice.textContent = this.notice[adviser];
    notice.style.display = this.notice[adviser] ? '' : 'none';

    const waiting = this.pending[adviser] !== null;
    this.el('adviceForm').style.display = this.canWrite[adviser] ? '' : 'none';
    this.el('adviceText').disabled = waiting;
    this.el('adviceSendBtn').disabled = waiting;
    this.el('adviceDeleteBtn').disabled = this.chats[adviser].length === 0 && !waiting;
  }

  // Closes the panel. An open text box closes with it: advice is then requested anew.
  close() {
    if (this.shown) {
      this.drafts[this.shown] = this.el('adviceText').value;
      this.canWrite[this.shown] = false;
    }
    this.shown = null;
    this.render();
  }

  // === Connection and chat ===

  // The socket, with this page's chat opened on it. Every new connection opens the chat first, so
  // that the server knows the tab's key and the page shows what the server has.
  async socket() {
    let ws;
    try {
      ws = await this.connect();
    } catch (e) {
      ws = null;
    }
    if (!ws || !ws.connected) {
      // No connection to the server: say so instead of leaving a panel that does nothing.
      if (this.shown) {
        this.pending[this.shown] = null;
        this.canWrite[this.shown] = false;
        this.notice[this.shown] = 'Advice cannot be reached at the moment. Please try again.';
        this.render();
      }
      throw new Error('advice: no connection');
    }
    if (this.handlersOn !== ws) {
      this.handlersOn = ws;
      ws.on('adviceSession', (data) => this.onSession(data));
      ws.on('adviceRequestResult', (data) => this.onRequestResult(data));
      ws.on('adviceAnswer', (data) => this.onAnswer(data));
      ws.on('adviceRefused', (data) => this.onRefused(data));
      ws.on('adviceDeleted', (data) => this.onDeleted(data));
      ws.on('adviceUnavailable', () => this.onUnavailable());
    }
    if (this.openedSocket !== ws.ws) {
      this.arbiterRequests = [];
      this.openedSocket = ws.ws;
      this.opening = new Promise((resolve) => this.sessionWaiters.push(resolve));
      ws.send({ type: 'adviceOpen', session: this.sessionKey(), tab: window.name });
    }
    await this.opening;
    return ws;
  }

  sessionKey() {
    return sessionStorage.getItem(OtbAdvice.SESSION_KEY) || undefined;
  }

  // Loads the chat of this tab if it has one, e.g. after a reload. Without one nothing is sent:
  // a visitor who never asks never gets a chat on the server.
  async restore() {
    if (this.sessionKey()) await this.socket().catch(() => null);
  }

  // After the game page has reconnected: an answer may have been sent to the lost connection.
  async refresh() {
    if (!this.sessionKey()) return;
    this.openedSocket = null;
    await this.socket().catch(() => null);
  }

  onSession(data) {
    sessionStorage.setItem(OtbAdvice.SESSION_KEY, data.session);
    this.maxChars = data.maxQuestionChars || this.maxChars;
    this.el('adviceText').maxLength = this.maxChars;
    // What the server has is the chat. A question that is still being answered stays pending.
    for (const adviser of ['arbiter', 'app']) {
      this.chats[adviser] = (data.chats && data.chats[adviser]) || [];
      const last = this.chats[adviser][this.chats[adviser].length - 1];
      if (data.waiting?.[adviser] && last?.from === 'player') {
        this.pending[adviser] = this.chats[adviser].pop().text;
      } else {
        this.pending[adviser] = null;
      }
    }
    this.render();
    for (const resolve of this.sessionWaiters.splice(0)) resolve();
  }

  // === Requesting ===

  async request(adviser, askOnGrant = null, noticeOnGrant = '') {
    // The panel shows the earlier conversation at once; the text box waits for the server.
    const epoch = this.arbiterEpoch;
    this.askOnGrant = askOnGrant;
    if (adviser === 'arbiter') {
      this.noticeOnGrant = noticeOnGrant;
      this.requestOnMove = false;
    }
    if (this.shown) this.drafts[this.shown] = this.el('adviceText').value;
    this.shown = adviser;
    this.el('adviceText').value = this.drafts[adviser];
    this.notice[adviser] = '';
    this.canWrite[adviser] = false;
    this.render();
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    if (adviser === 'arbiter') {
      if (epoch !== this.arbiterEpoch) return;
      this.arbiterRequests.push(epoch);
    }
    ws.send({ type: 'adviceRequest', session: this.sessionKey(), tab: window.name, adviser });
  }

  onRequestResult(data) {
    const adviser = data.adviser;
    if (adviser === 'arbiter' && this.arbiterRequests.shift() !== this.arbiterEpoch) return;
    this.canWrite[adviser] = !!data.granted;
    const grantNotice = adviser !== 'arbiter' ? ''
      : this.noticeOnGrant || (data.pausedForCall ? OtbAdvice.PAUSED_FOR_CALL : '');
    this.notice[adviser] = data.granted ? grantNotice : (data.message || '');
    const question = adviser === 'arbiter' ? this.askOnGrant : null;
    if (adviser === 'arbiter') {
      this.askOnGrant = null;
      this.noticeOnGrant = '';
      this.requestOnMove = !data.granted && !!data.onYourMove;
      this.grantedInPause = !!data.granted && !!data.pausedForCall;
    }
    this.render();
    if (!data.granted || this.shown !== adviser) return;
    if (question && this.pending[adviser] === null) {
      this.el('adviceText').value = question;
      this.ask();
    } else {
      this.el('adviceText').focus();
    }
  }

  // The player's right to have a call explained: one click on "Explain" beside the arbiter's call
  // requests arbiter advice and asks for the explanation. The server decides as for any question to
  // the arbiter: on the player's move, or in the pause the call has caused - and refuses it in the
  // opponent's time. The arbiter explains from the record of the game, not from the text sent here.
  explain(call) {
    const text = String(call || '').trim();
    if (!text) return;
    this.request('arbiter', ('Please explain this call: "' + text + '"').slice(0, this.maxChars));
  }

  // The player's clock has started: the move has come to them. A request for the arbiter that was
  // refused only because the opponent had the move is made again while its panel is open, and the
  // text box opens with a word why - as a hand raised at the board is seen when the player is on move.
  // A text box opened in the pause of a call holds for that pause only: it is requested again in
  // the same way.
  onOwnMove() {
    const pauseGrant = this.grantedInPause && this.canWrite.arbiter;
    this.grantedInPause = false;
    if (pauseGrant) {
      if (this.shown === 'arbiter') this.request('arbiter', null, OtbAdvice.YOUR_MOVE_NOW);
      else this.endArbiterGrant();
      return;
    }
    if (!this.requestOnMove || this.shown !== 'arbiter' || this.canWrite.arbiter) return;
    this.request('arbiter', null, OtbAdvice.YOUR_MOVE_NOW);
  }

  // The clocks have changed and do not run for the player: they stopped, or the opponent's runs.
  // The grant of the player's move ends; a grant for the pause of a call holds while the clocks stay
  // stopped (the stop can be reported after the grant), and closes with a word why when the
  // opponent's clock starts.
  onClockNotOwn(running) {
    const clockRuns = running === 'white' || running === 'black';
    if (!clockRuns && this.grantedInPause) return;
    this.endArbiterGrant(clockRuns);
  }

  // clockRuns: the grant ends because the opponent's clock has started.
  endArbiterGrant(clockRuns = false) {
    const pauseOver = clockRuns && this.grantedInPause && this.canWrite.arbiter;
    this.grantedInPause = false;
    this.arbiterEpoch++;
    this.askOnGrant = null;
    this.canWrite.arbiter = false;
    if (pauseOver) this.notice.arbiter = OtbAdvice.PAUSE_OVER;
    this.render();
  }

  // The player pressed their clock: the text box of the arbiter closes at once, and what was typed
  // is not sent. On the next move the advice must be requested again.
  onOwnClockPress() {
    this.drafts.arbiter = '';
    const wasOpen = this.canWrite.arbiter;
    this.endArbiterGrant();
    if (this.shown === 'arbiter') this.el('adviceText').value = '';
    if (!wasOpen) return;
    this.notice.arbiter = 'You pressed the clock. Request arbiter advice again on your next move.';
    this.render();
  }

  // === Asking ===

  async ask() {
    const adviser = this.shown;
    if (!adviser || !this.canWrite[adviser] || this.pending[adviser] !== null) return;
    const text = this.el('adviceText').value.trim();
    if (!text) return;
    this.drafts[adviser] = '';
    this.pending[adviser] = text;
    this.notice[adviser] = '';
    this.el('adviceText').value = '';
    this.render();
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceAsk', session: this.sessionKey(), tab: window.name, adviser, text });
  }

  onAnswer(data) {
    const adviser = data.adviser;
    if (this.pending[adviser] === null) {
      // An answer to a question this page no longer waits for (it was reloaded meanwhile).
      this.refresh();
      return;
    }
    this.chats[adviser].push({ from: 'player', text: this.pending[adviser] });
    // The arbiter's penalty for an offense stands before the answer; either may be missing.
    if (data.penalty) this.chats[adviser].push({ from: 'penalty', text: data.penalty });
    if (data.text) this.chats[adviser].push({ from: 'adviser', text: data.text });
    this.pending[adviser] = null;
    // The game is lost for the offense, or the arbiter has ended the conversation.
    if (data.closed) this.canWrite[adviser] = false;
    this.render();
    if (this.shown === adviser && this.canWrite[adviser]) this.el('adviceText').focus();
  }

  onRefused(data) {
    const adviser = data.adviser;
    const question = this.pending[adviser];
    this.pending[adviser] = null;
    this.notice[adviser] = data.message || '';
    if (question !== null) {
      this.drafts[adviser] = question;
      if (this.shown === adviser) this.el('adviceText').value = question;
    }
    if (data.closed) {
      // The question did not reach the adviser and the text box closes.
      this.canWrite[adviser] = false;
    }
    this.render();
  }

  // === Deleting ===

  async deleteChat() {
    const adviser = this.shown;
    if (!adviser) return;
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceDelete', session: this.sessionKey(), tab: window.name, adviser });
  }

  onDeleted(data) {
    this.chats[data.adviser] = [];
    this.drafts[data.adviser] = '';
    if (this.shown === data.adviser) this.el('adviceText').value = '';
    this.pending[data.adviser] = null;
    this.notice[data.adviser] = 'The chat was deleted.';
    this.render();
  }

  onUnavailable() {
    this.shown = null;
    this.render();
  }
}
