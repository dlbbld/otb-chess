// Advice (E-006): the two advisers of the app - the arbiter (the rules of chess, the calls of the
// game) and app advice (how to use this application) - on the start screen and on the game page.
//
// Advice is requested first, like raising a hand at the board: a click on an adviser's icon sends
// the request, and only a granted request opens the text box. Who may ask and when is decided by
// the server alone (see AdviceHandler); this page only shows what the server answered.
//
// The chat is kept in the server's memory for this browser tab. The tab holds the key to it
// (sessionStorage), so a reload or the way from the start screen into a game keeps the chat, and
// another tab - also the opponent's tab in the same browser - never sees it.
class OtbAdvice {
  static SESSION_KEY = 'otb.advice.session';
  static TITLES = { arbiter: 'Arbiter advice', app: 'App advice' };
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
    return new OtbAdvice(buttons, panelHost, connect, config);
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
    // The question that is sent as soon as the request for the arbiter is granted (the Explain button).
    this.askOnGrant = null;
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
    this.el('adviceDeleteBtn').disabled = this.chats[adviser].length === 0;
  }

  // Closes the panel. An open text box closes with it: advice is then requested anew.
  close() {
    if (this.shown) this.canWrite[this.shown] = false;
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
      this.openedSocket = ws.ws;
      const opened = new Promise((resolve) => this.sessionWaiters.push(resolve));
      ws.send({ type: 'adviceOpen', session: this.sessionKey() });
      await opened;
    }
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
      if (this.pending[adviser] !== null && last && last.from === 'player'
          && last.text === this.pending[adviser]) {
        this.chats[adviser].pop();
      } else {
        this.pending[adviser] = null;
      }
    }
    this.render();
    for (const resolve of this.sessionWaiters.splice(0)) resolve();
  }

  // === Requesting ===

  async request(adviser, askOnGrant = null) {
    // The panel shows the earlier conversation at once; the text box waits for the server.
    this.askOnGrant = askOnGrant;
    this.shown = adviser;
    this.notice[adviser] = '';
    this.canWrite[adviser] = false;
    this.render();
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceRequest', session: this.sessionKey(), adviser });
  }

  onRequestResult(data) {
    const adviser = data.adviser;
    this.canWrite[adviser] = !!data.granted;
    this.notice[adviser] = data.granted ? '' : (data.message || '');
    const question = adviser === 'arbiter' ? this.askOnGrant : null;
    if (adviser === 'arbiter') this.askOnGrant = null;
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
  // requests arbiter advice and asks for the explanation. The same condition holds as for any
  // question to the arbiter - the server refuses the request while the player is not on move - and
  // the arbiter explains from the record of the game, not from the text sent here.
  explain(call) {
    const text = String(call || '').trim();
    if (!text) return;
    this.request('arbiter', ('Please explain this call: "' + text + '"').slice(0, this.maxChars));
  }

  // The player pressed their clock: the text box of the arbiter closes at once, and what was typed
  // is not sent. On the next move the advice must be requested again.
  onOwnClockPress() {
    if (!this.canWrite.arbiter) return;
    this.canWrite.arbiter = false;
    if (this.shown === 'arbiter') this.el('adviceText').value = '';
    this.notice.arbiter = 'You pressed the clock. Request arbiter advice again on your next move.';
    this.render();
  }

  // === Asking ===

  async ask() {
    const adviser = this.shown;
    if (!adviser || !this.canWrite[adviser] || this.pending[adviser] !== null) return;
    const text = this.el('adviceText').value.trim();
    if (!text) return;
    this.pending[adviser] = text;
    this.notice[adviser] = '';
    this.el('adviceText').value = '';
    this.render();
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceAsk', session: this.sessionKey(), adviser, text });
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
    if (data.closed) {
      // The question did not reach the adviser and the text box closes.
      this.canWrite[adviser] = false;
    } else if (question !== null && this.shown === adviser) {
      this.el('adviceText').value = question; // to be corrected and sent again
    }
    this.render();
  }

  // === Deleting ===

  async deleteChat() {
    const adviser = this.shown;
    if (!adviser) return;
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceDelete', session: this.sessionKey(), adviser });
  }

  onDeleted(data) {
    this.chats[data.adviser] = [];
    this.pending[data.adviser] = null;
    this.notice[data.adviser] = 'The chat was deleted.';
    this.render();
  }

  onUnavailable() {
    this.shown = null;
    this.render();
  }
}
