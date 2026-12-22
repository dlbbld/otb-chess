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
  // Shown in the arbiter's panel for as long as the clocks are stopped for a call: the opponent hears.
  static PAUSED_FOR_CALL = 'The clocks are stopped for a call. You can ask the arbiter about this call. Your'
    + ' opponent sees what you ask now and what the arbiter answers.';
  // A question written while the chat was private, about to be sent at the board: it waits for a second Send.
  // The server says the same of one that a pause overtook on its way (AdviceHandler.NOW_SHARED).
  static CONFIRM_SHARED = 'The clocks were stopped for a call: your opponent would see this question and the'
    + " arbiter's answer. It was not sent. Press Send again to ask it at the board.";
  // The labels of the opponent's exchange with the arbiter, shown during a pause (adviceShown).
  static OPPONENT_LABELS = {
    opponent: (who) => who + ' asked the arbiter',
    'opponent-reply': (who) => 'The arbiter to ' + who,
    'opponent-penalty': (who) => 'The arbiter to ' + who,
  };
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
    // The question that was sent and is not answered yet: { text, inChat }, inChat once the server has
    // put it into the chat (adviceAsked) - from then on it stands there, in the server's order.
    this.pending = { arbiter: null, app: null };
    // Whether the opponent hears what is asked of the arbiter now (the clocks are stopped for a call), and
    // whether a draft written while it was private must be confirmed before it is sent.
    this.shared = false;
    this.confirmShared = false;
    this.notice = { arbiter: '', app: '' };
    this.drafts = { arbiter: '', app: '' };
    // The question that is sent as soon as the request for the arbiter is granted (the Explain button).
    this.askOnGrant = null;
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
      <div class="advice-audience" id="adviceAudience" style="display:none;"></div>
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
    const add = (from, text, extraClass, who) => {
      const item = document.createElement('div');
      item.className = 'advice-message from-' + from + (extraClass ? ' ' + extraClass : '');
      // The opponent's exchange with the arbiter, heard during a pause: set apart and labelled.
      const label = OtbAdvice.OPPONENT_LABELS[from];
      if (label) {
        item.classList.add('of-opponent');
        const head = document.createElement('div');
        head.className = 'advice-message-label';
        head.textContent = label(who || 'Your opponent');
        item.appendChild(head);
      }
      // Never as HTML: the text is a visitor's or an adviser's.
      item.appendChild(document.createTextNode(text));
      list.appendChild(item);
    };
    for (const message of this.chats[adviser]) add(message.from, message.text, '', message.who);
    const pending = this.pending[adviser];
    // A question on its way stands last until the server has put it into the chat; the answer comes last.
    if (pending && !pending.inChat) add('player', pending.text, 'sending');
    if (pending) add('adviser', 'Waiting for the answer…', 'waiting');
    if (!list.children.length) {
      const empty = document.createElement('div');
      empty.className = 'advice-empty';
      empty.textContent = OtbAdvice.EMPTY[adviser];
      list.appendChild(empty);
    }
    list.scrollTop = list.scrollHeight;

    const audience = this.el('adviceAudience');
    const heard = adviser === 'arbiter' && this.shared;
    audience.textContent = heard ? OtbAdvice.PAUSED_FOR_CALL : '';
    audience.style.display = heard ? '' : 'none';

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
      // No connection to the server: say so instead of leaving a panel that does nothing. A question
      // that never reached the server goes back into the text box.
      if (this.shown) {
        const pending = this.pending[this.shown];
        if (pending && !pending.inChat && pending.draft) {
          this.drafts[this.shown] = pending.text;
          this.el('adviceText').value = pending.text;
        }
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
      ws.on('adviceAsked', (data) => this.onAsked(data));
      ws.on('adviceAudience', (data) => this.onAudience(data));
      ws.on('adviceAnswer', (data) => this.onAnswer(data));
      ws.on('adviceRefused', (data) => this.onRefused(data));
      ws.on('adviceDeleted', (data) => this.onDeleted(data));
      ws.on('adviceShown', (data) => this.onShown(data));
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
  // a visitor who never asks never gets a chat on the server - except in a game (always): there
  // the chat holds what the opponent asks the arbiter while the clocks are stopped for a call.
  async restore(always = false) {
    if (always || this.sessionKey()) await this.socket().catch(() => null);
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
    // What the server has is the chat, the outstanding question in its place. Whether an answer is still
    // awaited is the server's to say, whoever spoke last.
    // A question sent and not yet taken or refused by the server stays on its way: its fate comes next.
    for (const adviser of ['arbiter', 'app']) {
      this.chats[adviser] = (data.chats && data.chats[adviser]) || [];
      const pending = this.pending[adviser];
      if (data.waiting?.[adviser]) this.pending[adviser] = { text: null, inChat: true };
      else if (!(pending && !pending.inChat)) this.pending[adviser] = null;
    }
    this.setAudience(!!data.shared);
    this.render();
    for (const resolve of this.sessionWaiters.splice(0)) resolve();
  }

  // === Requesting ===

  async request(adviser, askOnGrant = null) {
    // The panel shows the earlier conversation at once; the text box waits for the server.
    const epoch = this.arbiterEpoch;
    this.askOnGrant = askOnGrant;
    if (this.shown) {
      // As on close(): the draft stays, and the text box of the adviser left is requested anew.
      this.drafts[this.shown] = this.el('adviceText').value;
      this.canWrite[this.shown] = false;
    }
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
    // Whether the opponent hears is the server's announcement to say (adviceAudience), which a grant
    // computed a moment earlier must not override.
    this.notice[adviser] = data.granted ? '' : (data.message || '');
    const question = adviser === 'arbiter' ? this.askOnGrant : null;
    if (adviser === 'arbiter') this.askOnGrant = null;
    this.render();
    if (!data.granted || this.shown !== adviser) return;
    if (question && this.pending[adviser] === null) {
      // The explanation of a call, asked with one click: the player's draft is neither sent nor lost.
      this.ask({ text: question });
    } else {
      this.el('adviceText').focus();
    }
  }

  // The player's right to have a call explained: one click on "Explain" beside the arbiter's call
  // requests arbiter advice and asks for the explanation, in either player's time and in the pause
  // the call has caused. The arbiter explains from the record of the game, not from the text sent
  // here.
  explain(call) {
    const text = String(call || '').trim();
    if (!text) return;
    this.request('arbiter', ('Please explain this call: "' + text + '"').slice(0, this.maxChars));
  }

  endArbiterGrant() {
    this.arbiterEpoch++;
    this.askOnGrant = null;
    this.canWrite.arbiter = false;
    this.shared = false;
    this.confirmShared = false;
    this.render();
  }

  onAudience(data) {
    this.setAudience(!!data.shared);
  }

  // The opponent starts or stops hearing the arbiter (the clocks were stopped for a call, or started).
  // A draft for the arbiter written while it was private is then sent only after a second Send.
  setAudience(shared) {
    if (this.shared === shared) return;
    this.shared = shared;
    if (shared) {
      const draft = this.shown === 'arbiter' ? this.el('adviceText').value : this.drafts.arbiter;
      this.confirmShared = !!draft.trim();
    } else {
      this.confirmShared = false;
    }
    this.render();
  }

  // === Asking ===

  // text: a question of the page's own (the Explain button); else the draft in the text box is sent.
  async ask({ text: given = null } = {}) {
    const adviser = this.shown;
    if (!adviser || !this.canWrite[adviser] || this.pending[adviser] !== null) return;
    const draft = given === null;
    const text = (draft ? this.el('adviceText').value : given).trim();
    if (!text) return;
    if (draft && adviser === 'arbiter' && this.confirmShared) {
      // Written in private, the opponent now hears: the draft stays, and a second Send asks it at the board.
      this.confirmShared = false;
      this.notice.arbiter = OtbAdvice.CONFIRM_SHARED;
      this.render();
      this.el('adviceText').focus();
      return;
    }
    // What this page showed when the question left: the server returns it unsent if a pause has begun since.
    const shared = adviser === 'arbiter' && this.shared;
    if (draft) {
      this.drafts[adviser] = '';
      this.el('adviceText').value = '';
      // The draft the confirmation was about is gone.
      if (adviser === 'arbiter') this.confirmShared = false;
    }
    this.pending[adviser] = { text, inChat: false, draft };
    this.notice[adviser] = '';
    this.render();
    const ws = await this.socket().catch(() => null);
    if (!ws) return;
    ws.send({ type: 'adviceAsk', session: this.sessionKey(), tab: window.name, adviser, text, shared });
  }

  // The server has put the question into the chat: it stands there in the server's order.
  onAsked(data) {
    this.chats[data.adviser].push({ from: 'player', text: data.text });
    this.pending[data.adviser] = { text: data.text, inChat: true };
    this.render();
  }

  onAnswer(data) {
    const adviser = data.adviser;
    const pending = this.pending[adviser];
    if (pending === null) {
      // An answer to a question this page no longer waits for (it was reloaded meanwhile).
      this.refresh();
      return;
    }
    if (!pending.inChat) this.chats[adviser].push({ from: 'player', text: pending.text });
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
    const pending = this.pending[adviser];
    // A refused question never entered the chat: a draft goes back into the text box.
    const question = pending && !pending.inChat && pending.draft ? pending.text : null;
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
    if (data.shared) {
      // A pause began while the question was on its way: the notice is the warning, the next Send the consent.
      this.setAudience(true);
      this.confirmShared = false;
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
    if (data.adviser === 'arbiter') this.confirmShared = false;
    if (this.shown === data.adviser) this.el('adviceText').value = '';
    this.pending[data.adviser] = null;
    this.notice[data.adviser] = 'The chat was deleted.';
    this.render();
  }

  // The opponent's question to the arbiter, or the arbiter's reply to it, sent while the clocks were
  // stopped for a call: both players are at the board, so it is shown here, in the player's own chat.
  // The arbiter's chat comes to the front - from a closed panel and from App advice alike, whose draft is
  // kept. Being shown an exchange grants nothing: the text box stays closed until the player requests
  // the arbiter, so no draft can be sent from here.
  onShown(data) {
    this.chats.arbiter.push({ from: data.from, text: data.text, who: data.who });
    if (this.shown !== 'arbiter') {
      if (this.shown) {
        this.drafts[this.shown] = this.el('adviceText').value;
        this.canWrite[this.shown] = false;
      }
      this.shown = 'arbiter';
      // No text box by itself: a grant flag left from before, or a request result still on its way, opens none.
      this.arbiterEpoch++;
      this.askOnGrant = null;
      this.canWrite.arbiter = false;
      this.el('adviceText').value = this.drafts.arbiter;
      this.notice.arbiter = '';
    }
    this.render();
  }

  onUnavailable() {
    this.shown = null;
    this.render();
  }
}
