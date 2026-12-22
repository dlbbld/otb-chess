// Game controller — ties together board, websocket, and UI
class Game {
  constructor() {
    this.board = null;
    this.ws = new GameWebSocket();
    // The piece and clock sounds, as the player set them on the entry screen.
    this.sounds = new GameSounds();
    this.side = null; // 'white' or 'black'
    // Whether the player turned the board with Flip board (the opponent's colour is at the bottom).
    this.boardTurnedByPlayer = false;
    this.gameId = null;
    this.isMyTurn = false;
    // FIDE 9.2 / 9.3: at most one draw claim per move. Set when the server reports a
    // non-invalid claim outcome; reset whenever a new turn starts on this side.
    this.claimMadeThisTurn = false;
    // FIDE 9.4: touching any piece this turn forfeits the right to claim. Mirrors the server's
    // action-sequence check so a doomed claim goes straight to the arbiter (no SAN prompt).
    this.touchedThisTurn = false;
    // Free placement (E-005): J'adoube is said and not yet used (by either player); this player
    // said it; and the piece in this player's hand is the one being adjusted.
    this.jadoubeSaid = false;
    this.jadoubeArmed = false;
    this.adjusting = false;
    // The button was pressed and the server has not answered yet. A piece picked up meanwhile is
    // taken as adjusted; if the answer says that J'adoube was not said, it was a touch after all.
    this.jadoubePending = false;
    this.adjustmentUnconfirmed = false;
    this.pendingClaimWithMoveType = null;
    // Claims with a move sent without asking for the move, not answered yet (see beginClaimWithMove).
    this.claimsSentWithoutMove = [];
    this.gameActive = false;
    this.sideAreaPieces = [];
    this.draggedSidePieceIndex = -1;
    this.clockRunning = 'none';

    this.init();
  }

  async init() {
    const params = new URLSearchParams(window.location.search);
    this.gameId = params.get('gameId');
    this.side = params.get('side');
    const isCreator = params.get('creator') === 'true';
    // Whether THIS client created the game (and waited) vs joined it. Fixed for the page's lifetime;
    // drives the "who joined" half of the game-start message (see gameStartedMessage).
    this.isCreator = isCreator;

    // Does this page already have a seat? See seats.js for what is kept where.
    const seat = await this.findSeat(isCreator);

    if (!isCreator && !this.gameId && !seat) {
      this.showGameUnavailable('No game code was provided.');
      return;
    }

    this.board = new ChessBoard(
      document.getElementById('board'),
      this.side || 'white'
    );
    this.board.onEvent((event) => this.onBoardEvent(event));
    // A piece set down on the board is heard at once: the own one at the release, the opponent's
    // when this board shows it. A position the server sets makes no sound.
    this.board.onPiecePlaced(() => this.sounds.play('piece'));

    // Surface reconnection to the player; the resync handler clears it once state is restored.
    this.ws.onReconnecting = () => this.showArbiterMessage('Connection lost — reconnecting…');

    await this.ws.connect();
    this.setupMessageHandlers();

    // With a seat the page takes it again (the server answers with the state of the game, or with
    // how it ended) instead of creating or joining.
    if (seat) {
      this.resumeSeat(seat);
    } else if (isCreator) {
      const initialTimeMs = parseInt(params.get('time') || '1800000');
      const incrementMs = parseInt(params.get('inc') || '0');
      // maxIllegal: 1..10 = limit, -1 = unlimited, missing = FIDE default (2)
      const maxIllegalMoves = parseInt(params.get('maxIllegal') || '2');
      const autoResumeAfterRestore = params.get('autoResumeAfterRestore') !== 'false';
      const fen = params.get('fen') || '';
      // Free placement of the pieces (E-005) unless the creator switched it off. The number of
      // unclear placements that loses the game is fixed at 3 for the players; the entry screen
      // offers no setting, and "maxUnclear" in the address is for tests only.
      const freePlacement = params.get('free') !== 'false';
      const maxUnclearPlacements = parseInt(params.get('maxUnclear') || '3');
      this.ws.createGame(this.side, initialTimeMs, incrementMs, maxIllegalMoves,
          autoResumeAfterRestore, fen, freePlacement, maxUnclearPlacements);
    } else {
      this.ws.joinGame(this.gameId);
    }

    this.setupButtons();
    this.setupClockButtons();
    this.setupDevConsoleControls();
  }

  // Two clicks on the same clock lever within this time are one press (a double click).
  static LEVER_REPEAT_MS = 400;

  // === The player's seat (see seats.js) ===

  // The seat this page takes, or null when it is to create or join a game.
  async findSeat(isCreator) {
    // A reload of this page, or a return to it in the tab's history: exactly the seat it had -
    // never the seat of another tab of this browser, which may be the opponent's.
    const own = OtbSeats.pageSeat();
    if (own && (!this.gameId || OtbSeats.sameGame(this.gameId, own.gameId))) {
      return own;
    }
    // A page opened anew. Seats that an open tab holds are that tab's: with the code of such a
    // game in the address this page joins it as the opponent.
    const free = await OtbSeats.returnable();
    if (this.gameId) {
      return free.find((s) => OtbSeats.sameGame(s.gameId, this.gameId)) || null;
    }
    if (isCreator) {
      // A new game - unless this is a reload whose history entry lost the page's seat.
      const reloaded = (performance.getEntriesByType('navigation')[0] || {}).type === 'reload';
      return reloaded ? (free.find((s) => s.isCreator) || null) : null;
    }
    // A bare /game.html - the start screen's "Return to game": the newest running game that is
    // not open in a tab, else the newest running game.
    return free[0] || OtbSeats.all().find((s) => !s.ended) || null;
  }

  resumeSeat(seat) {
    this.seatToken = seat.token;
    this.isCreator = !!seat.isCreator;
    this.side = seat.side || this.side;
    this.ws.sessionToken = seat.token;
    this.ws.sessionGameId = seat.gameId;
    this.ws.send({ type: 'resume', gameId: seat.gameId, token: seat.token });
  }

  // The server gave this page a seat (created, joined, resumed, or a rematch changed its colour).
  keepSeat(gameId, token) {
    if (!token) return;
    const seat = { gameId, token, side: this.side, isCreator: !!this.isCreator };
    this.seatToken = token;
    OtbSeats.save(seat);
    OtbSeats.setPageSeat(seat);
    OtbSeats.hold(token);
  }

  // The seat is of no use any more (game aborted, gone, or refused).
  dropSeat() {
    OtbSeats.remove(this.seatToken);
    OtbSeats.setPageSeat(null);
    this.seatToken = null;
  }

  // Renders the waiting creator's actions together: the share code, a copy button, and an explicit
  // way to abort the unstarted game and return to the lobby. Keeping Abort beside the code makes it
  // discoverable at the exact point where the creator waits for an opponent; it disappears with
  // the rest of the waiting actions as soon as the game starts.
  renderShareCode(gameId) {
    const codeContainer = document.createElement('div');
    codeContainer.className = 'game-code-display';
    const codeLabel = document.createElement('span');
    codeLabel.textContent = 'Share this code: ';
    const codeValue = document.createElement('span');
    codeValue.className = 'game-code-value';
    codeValue.textContent = gameId;
    const copyBtn = document.createElement('button');
    copyBtn.className = 'action-btn';
    copyBtn.textContent = 'Copy code';
    copyBtn.addEventListener('click', () => {
      navigator.clipboard.writeText(gameId);
      copyBtn.textContent = 'Copied!';
      setTimeout(() => { copyBtn.textContent = 'Copy code'; }, 2000);
    });
    const abortBtn = document.createElement('button');
    abortBtn.id = 'abortBtn';
    abortBtn.className = 'action-btn abort-game-btn';
    abortBtn.textContent = 'Abort game';
    abortBtn.addEventListener('click', () => {
      this.ws.sendAbort();
    });
    codeContainer.appendChild(codeLabel);
    codeContainer.appendChild(codeValue);
    document.getElementById('arbiterButtons').appendChild(codeContainer);
    document.getElementById('arbiterButtons').appendChild(copyBtn);
    document.getElementById('arbiterButtons').appendChild(abortBtn);
  }

  // === Clock buttons ===
  // The clock rotates with the board for testing, so the lever nearest the
  // player's pieces is always treated as that player's clock.

  setupClockButtons() {
    document.getElementById('topClockBtn').addEventListener('click', () => {
      this.onClockButtonPressed('top');
    });
    document.getElementById('bottomClockBtn').addEventListener('click', () => {
      this.onClockButtonPressed('bottom');
    });
    document.getElementById('topClockBtn').classList.add('neutral');
    document.getElementById('bottomClockBtn').classList.add('neutral');
    // Anything the player does elsewhere between two presses of a lever - a piece, a button -
    // makes the next press a press of its own, however quickly it follows.
    document.addEventListener('mousedown', (event) => {
      const target = event.target;
      if (!target.closest || !target.closest('#topClockBtn, #bottomClockBtn')) this.lastLeverPress = null;
    }, true);
  }

  updateClockLabels() {
    // The bottom lever is always near the pieces at the bottom of the board.
    // When board is NOT flipped: White pieces at bottom → bottom lever = White
    // When board IS flipped: Black pieces at bottom → bottom lever = Black
    const whiteOnBottom = !this.board.flipped;

    this.bottomClockColor = whiteOnBottom ? 'white' : 'black';
    this.topClockColor = whiteOnBottom ? 'black' : 'white';

    document.getElementById('bottomClockLabel').textContent =
      this.bottomClockColor === 'white' ? 'White' : 'Black';
    document.getElementById('topClockLabel').textContent =
      this.topClockColor === 'white' ? 'White' : 'Black';

    const bottomDisplay = document.getElementById('bottomClockDisplay');
    const topDisplay = document.getElementById('topClockDisplay');
    if (bottomDisplay && topDisplay) {
      bottomDisplay.classList.toggle('own-clock', this.bottomClockColor === this.side);
      bottomDisplay.classList.toggle('opponent-clock', this.bottomClockColor !== this.side);
      topDisplay.classList.toggle('own-clock', this.topClockColor === this.side);
      topDisplay.classList.toggle('opponent-clock', this.topClockColor !== this.side);
    }

    // Physical clock position: always on White's right side of the board.
    // White view keeps the clock on the right; Black view moves it to the left.
    // Top/bottom DOM positions stay fixed while their assigned colors change,
    // so the far lever stays far and the near lever stays near.
    const whiteView = !this.board.flipped;
    const gameLayout = document.querySelector('.game-layout');
    if (gameLayout) {
      gameLayout.classList.toggle('clock-on-left-view', !whiteView);
    }
  }

  // Ambient game info below the clock: the time control plus its FIDE discipline, e.g.
  // "5+3 • Blitz". Server-rendered (see TimeControl.displayLabel) and identical for both players.
  setTimeControlLabel(label) {
    const el = document.getElementById('timeControlLabel');
    if (el && label) el.textContent = label;
  }

  // === Passive info window (below the clock) ===
  // Information about the opponent's actions that requires NO reaction (face-to-face principle:
  // at a real board the player would see it happen). Action-relevant messages — game end, "you
  // must correct the move", draw offers — go to the arbiter window above the clock instead.

  showOpponentInfo(message) {
    const el = document.getElementById('opponentInfoPanel');
    if (!el) return;
    el.textContent = message;
    el.style.display = 'block';
  }

  clearOpponentInfo() {
    const el = document.getElementById('opponentInfoPanel');
    if (!el) return;
    el.textContent = '';
    el.style.display = 'none';
  }

  // === Disconnect countdown (opponent gone) ===
  // After the server's disconnect notice, count down to the abandonment adjudication and offer
  // "Claim victory" (same adjudication, just immediately). Cleared on reconnect / game end.

  startDisconnectCountdown(baseMessage, abandonInMs) {
    this.stopDisconnectCountdown();
    if (!abandonInMs || abandonInMs <= 0) {
      this.showArbiterMessage(baseMessage, 'info');
      return;
    }
    const deadline = Date.now() + abandonInMs;
    const render = () => {
      const secondsLeft = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
      this.showArbiterMessage(`${baseMessage} The game will be ended in ${secondsLeft}s.`, 'info');
      if (secondsLeft <= 0) this.stopDisconnectCountdown(); // the gameEnded broadcast takes over
    };
    render();
    this._disconnectCountdownTimer = setInterval(render, 1000);
    this.clearArbiterButtons();
    this.showArbiterButton('Claim victory', () => {
      this.ws.send({ type: 'claimVictory' });
    });
  }

  stopDisconnectCountdown() {
    if (this._disconnectCountdownTimer) {
      clearInterval(this._disconnectCountdownTimer);
      this._disconnectCountdownTimer = null;
    }
  }

  onClockButtonPressed(position) {
    if (!this.gameActive) return;

    // A lever that has just gone down cannot go down again at once: the second click of a double
    // click is no second press. Without this it would be sent before the answer to the first one
    // has arrived, and ruled on as a press of its own. (See setupClockButtons for what ends this.)
    const now = Date.now();
    const lastPress = this.lastLeverPress || {};
    if (lastPress.position === position && now - lastPress.at < Game.LEVER_REPEAT_MS) return;
    this.lastLeverPress = { position, at: now };

    const pressedColor = position === 'bottom' ? this.bottomClockColor : this.topClockColor;

    if (pressedColor !== this.side) {
      // Real-world modeling: on a physical clock the OPPONENT's lever CAN be pressed. The
      // server decides whether it registers (only while the opponent's clock is running —
      // their lever up; otherwise it is a physical no-op) and escalates: pause + admonishment,
      // pause + warning, loss of the game on the third press.
      this.ws.send({ type: 'opponentClockPressed' });
      return;
    }
    // A press of the player's own lever when it is not their turn is a physical no-op
    // (the lever is already down) — silence, exactly like a real clock.
    if (!this.isMyTurn) return;

    this.ws.sendClockPress(this.board.getBoardState());
  }

  setupMessageHandlers() {
    this.ws.on('gameCreated', (data) => {
      this.gameId = data.gameId;
      // The server may override the requested side when a custom FEN is supplied
      // (the side-to-move from the FEN wins so the creator can play first).
      this.side = data.side;
      if (this.side === 'black' && !this.board.flipped) {
        this.board.flip();
      }
      try {
        localStorage.setItem('lastGameId', data.gameId);
      } catch (e) {
        /* storage unavailable: the board is set up all the same */
      }
      this.showBoard(data);
      this.board.renderAll();
      this.updateClockLabels();
      this.setTimeControlLabel(data.timeControlLabel);
      this.setupExtraQueens();
      this.showArbiterMessage('Game created. Waiting for opponent...');
      this.clearArbiterButtons();
      // While no opponent has joined, the creator can abort the challenge (like Lichess),
      // not resign. The explicit abort action is rendered beside the share code below.
      document.getElementById('resignBtn').style.display = 'none';
      // Persist so a page refresh resumes THIS game (same code) instead of creating a new one.
      this.isCreator = true;
      this.keepSeat(data.gameId, data.token);
      this.renderShareCode(data.gameId);
    });

    this.ws.on('gameJoined', (data) => {
      this.gameId = data.gameId;
      this.side = data.side;
      if (this.side === 'black' && !this.board.flipped) {
        this.board.flip();
      }
      this.showBoard(data);
      this.board.renderAll();
      this.updateClockLabels();
      this.setTimeControlLabel(data.timeControlLabel);
      this.setupExtraQueens();
      // Persist so a refresh resumes this joined game rather than re-joining (which would fail).
      this.keepSeat(data.gameId, data.token);
      this.showArbiterMessage('Joined game. Waiting to start...');
    });

    this.ws.on('gameStarted', (data) => {
      this.gameActive = true;
      // The opponent has joined: clear the waiting actions (including Abort) and show Resign.
      document.getElementById('resignBtn').style.display = '';
      // Use the server-supplied side to move (necessary for custom-FEN games where
      // Black may be to move first); fall back to White for the normal case.
      const havingMove = data.havingMove || 'white';
      this.isMyTurn = havingMove === this.side;
      this.board.setEnabled(this.isMyTurn);
      this.updateButtons();
      // The event itself is a transient banner (Lichess-style); the arbiter message keeps only
      // the two short facts: who joined, whose clock runs.
      this.showGameBanner('Game started');
      this.showArbiterMessage(Game.gameStartedMessage(this.isCreator, this.isMyTurn,
        this.side === 'white' ? 'Black' : 'White'));
      this.clearArbiterButtons();
    });

    // Reconnect: the server resent the authoritative state after our socket dropped and re-attached.
    // Rebuild the board/clock/turn from it so the game continues instead of staying frozen.
    this.ws.on('resync', (data) => {
      // A socket reconnect can reuse this page. Clear stale offers before the server
      // replays the current offer (if any) after the authoritative snapshot.
      document.getElementById('drawOfferPanel').style.display = 'none';
      // The same for the arbiter's circles: the server sends the current ones after this snapshot.
      this.board.setMarks([]);
      // What the opponent held when the connection dropped was let go meanwhile, or is told again.
      this.board.clearOpponentDragVisuals();
      this.claimsSentWithoutMove = []; // an answer that was lost with the connection does not come any more
      const changedSeat = this.side !== data.side;
      this.gameId = data.gameId;
      this.side = data.side;
      // The board shows the player's colour at the bottom unless the player turned it (Flip board):
      // a reconnect on this page keeps the board as the player has it. A new colour (a rematch
      // missed while away) starts from the own side again.
      if (changedSeat) this.boardTurnedByPlayer = false;
      if (((this.side === 'black') !== this.boardTurnedByPlayer) !== this.board.flipped) {
        this.board.flip();
      }
      this.showBoard(data);
      this.board.renderAll();
      this.board.clearHighlights();
      this.updateClockLabels();
      this.setTimeControlLabel(data.timeControlLabel);
      this.setupExtraQueens();

      // gameEnded marked the stored seat as ended, and the socket may have dropped before
      // rematchStarted. Persist the recovered seat so a later refresh returns to this game too.
      this.keepSeat(data.gameId, data.token);

      const started = data.state !== 'WAITING_FOR_PLAYERS';
      if (started) {
        this.gameActive = data.state !== 'ENDED';
        if (this.gameActive) {
          this.clearResultPanel();
          this.stopDisconnectCountdown();
          this.clearOpponentInfo();
          if (changedSeat) this.resetClaimUiForNewTurn();
        }
        document.getElementById('resignBtn').style.display = '';
        this.clearArbiterButtons();
        this.isMyTurn = data.havingMove === this.side;
        // Only let the player move when the game is actually in progress.
        this.board.setEnabled(this.isMyTurn && data.state === 'IN_PROGRESS');
        this.updateButtons();
      } else {
        // Still waiting for an opponent — re-render the share code and explicit abort action.
        document.getElementById('resignBtn').style.display = 'none';
        // Refreshed creator: re-show the (unchanged) shareable code.
        if (this.isCreator) {
          this.clearArbiterButtons();
          this.renderShareCode(this.gameId);
        }
      }
      if (data.clock) {
        this.updateClocks(data.clock);
      }
      this.showArbiterMessage(started ? 'Reconnected.' : 'Reconnected. Waiting for opponent…');
    });

    // Reconnect token no longer valid (game ended/expired/server restart): drop the saved session
    // so a refresh won't loop trying to resume a dead game, and offer a path back to the lobby.
    this.ws.on('resumeFailed', (data) => {
      this.showGameUnavailable(data.message || 'This game is no longer available.');
    });

    // The same player opened this game in another window, which now holds the seat. This window
    // is out of the game: freeze it and say so, instead of leaving a board that looks alive while
    // the server takes nothing from it. The saved session stays - it belongs to the other window.
    this.ws.on('sessionReplaced', (data) => {
      this.ws.shouldReconnect = false;
      this.gameActive = false;
      this.stopDisconnectCountdown();
      document.querySelectorAll('.game-layout button').forEach((btn) => { btn.disabled = true; });
      document.getElementById('drawOfferPanel').style.display = 'none';
      if (this.board) this.board.setEnabled(false);
      const clockEl = document.getElementById('chessClock');
      if (clockEl) clockEl.classList.remove('paused');
      this.clearOpponentInfo();
      this.clearArbiterButtons();
      this.showArbiterMessage(data.message || 'This game is now open in another window.', 'info');
    });

    // Tried to join a game with no free seat (not found, already full, or already ended). Same
    // friendly treatment as a failed resume: a clear message and a way back to the lobby.
    this.ws.on('joinFailed', (data) => {
      // No free seat, but this browser has one of its own in that game - its tab is open (this
      // page then takes the seat over) or the game has ended (this page shows how). Take it.
      const mine = !this.seatToken && (data.reason === 'full' || data.reason === 'ended')
        ? OtbSeats.all().find((s) => OtbSeats.sameGame(s.gameId, this.gameId)) : null;
      if (mine) {
        this.resumeSeat(mine);
        return;
      }
      this.showGameUnavailable(data.message || 'This game is no longer available.');
    });

    // After OUR move is accepted by the server
    this.ws.on('move_accepted', (data) => {
      // Our move was accepted — it's now the opponent's turn
      this.isMyTurn = false;
      this.board.setEnabled(false);
      this.updateButtons();
      this.recomputeSideArea();
      this.showArbiterMessage("Move accepted. Opponent's turn.");
      document.getElementById('drawOfferPanel').style.display = 'none';
      this.clearArbiterButtons();
      // The move closes the episode the passive info reported on.
      this.clearOpponentInfo();
    });

    // After the OPPONENT's move is accepted — we receive the new board state
    this.ws.on('opponentMoved', (data) => {
      if (data.board) {
        // setPosition already calls renderSquare on every entry in data.board
        // (the server sends all 64 squares), so a follow-up renderAll is pure
        // redundant DOM work. Skip it.
        this.showBoard(data);
        this.board.clearHighlights();
        this.recomputeSideArea();
      }
      if (data.havingMove) {
        this.isMyTurn = data.havingMove === this.side;
        this.board.setEnabled(this.isMyTurn);
        this.resetClaimUiForNewTurn();
      }
      this.showArbiterMessage('Your turn.');
      this.clearArbiterButtons();
      // A new turn starts: whatever the passive info reported is over.
      this.clearOpponentInfo();
    });

    // Real-time opponent board events (see opponent manipulate pieces)
    this.ws.on('opponentBoardEvent', (data) => {
      if (!this.gameActive) return;
      // Only show when it's NOT our turn (opponent is moving)
      if (this.isMyTurn) return;
      this.board.applyOpponentEvent(data.event);
      this.recomputeSideArea();
    });

    this.ws.on('boardUpdate', (data) => {
      // setPosition renders every server-supplied square; the explicit
      // renderAll afterwards is redundant.
      this.showBoard(data);
      this.board.clearHighlights();
      this.recomputeSideArea();
      this.isMyTurn = data.havingMove === this.side;
      this.board.setEnabled(this.isMyTurn);
      this.resetClaimUiForNewTurn();
      this.clearOpponentInfo();
    });

    this.ws.on('clockUpdate', (data) => {
      this.updateClocks(data);
    });

    this.ws.on('illegal_move', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('touch_move_violation', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('released_piece_violation', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    // Free placement (E-005): a call about how the pieces are placed or handled - a piece between
    // squares or not inside its square at the clock press, a piece handled without J'adoube after
    // the move, a piece knocked off. The arbiter has stopped the clock for the call; the board is
    // locked until it restarts.
    this.ws.on('unclear_placement', (data) => {
      this.showArbiterMessage(data.message, 'error');
      this.board.setEnabled(false);
    });

    this.ws.on('unclear_placement_game_lost', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    // An opponent's piece was set down halfway through taking it: the arbiter tells the player
    // at once what to do with it, and the opponent what happened. An empty message ends it.
    this.ws.on('placementNotice', (data) => {
      const mine = this.isMyTurn;
      if (data.message) {
        this.placementNotice = data.message;
        if (mine) this.showArbiterMessage(data.message, 'info');
        else this.showOpponentInfo(data.message);
        return;
      }
      // Only what the notice itself put there is taken away again.
      if (mine && document.getElementById('arbiterMessage').textContent === this.placementNotice) {
        this.clearArbiterMessage();
      } else if (!mine
          && document.getElementById('opponentInfoPanel').textContent === this.placementNotice) {
        this.clearOpponentInfo();
      }
      this.placementNotice = null;
    });

    // J'adoube (E-005). Said in the own time, both players are told and the button is disabled
    // until the adjustment is over; "armed: false" says that it is over or ended unused.
    this.ws.on('jadoube', (data) => {
      this.jadoubeSaid = !!data.armed;
      this.jadoubeArmed = !!data.armed && data.by === this.side;
      // J'adoube ended while a piece is in the hand that was taken as adjusted: it is touched.
      if (!data.armed && this.adjusting && !this.adjustmentUnconfirmed) this.touchedThisTurn = true;
      if (!data.armed) this.adjusting = false;
      // The answer to the own press. Said: a piece picked up before the answer came was adjusted.
      // Not said (pressed in a pause, or with a piece in the hand): that piece was touched.
      this.jadoubePending = false;
      this.settleUnconfirmedAdjustment(this.jadoubeArmed);
      this.updateButtons();
      if (data.message) {
        if (data.by === this.side) this.showArbiterMessage(data.message, 'info');
        else this.showOpponentInfo(data.message);
      }
    });

    // The button was pressed in the opponent's time: nothing is armed, the arbiter admonishes.
    this.ws.on('jadoubeWrongTime', (data) => {
      this.jadoubePending = false;
      this.settleUnconfirmedAdjustment(false);
      this.showArbiterMessage(data.message, 'error');
    });

    // The button was pressed while the game is paused: no clock is running, so nobody may adjust
    // (FIDE 6.2.5). Nothing is armed and nothing is counted.
    this.ws.on('jadoubePaused', (data) => {
      this.jadoubePending = false;
      this.settleUnconfirmedAdjustment(false);
      this.showArbiterMessage(data.message, 'info');
    });

    // The adjusted piece was let go on another square or across a border: it is put back (the
    // pieces follow in placementsSync), without penalty.
    this.ws.on('adjustmentUndone', (data) => {
      this.showArbiterMessage(data.message, 'info');
    });

    // The server did not take a release (the board was locked, or the frame was not valid): the
    // pieces go back to where they lie for the server.
    this.ws.on('placementsSync', (data) => {
      this.showBoard(data);
      this.recomputeSideArea();
    });

    this.ws.on('restoreRequired', (data) => {
      this.showArbiterMessage(data.message, data.style || 'info');
      this.clearArbiterButtons();
      this.showArbiterButton('Revert', () => {
        this.ws.send({ type: 'restorePosition' });
      });
    });

    this.ws.on('positionRestored', (data) => {
      if (data.board) {
        // setPosition already re-renders every supplied square.
        this.showBoard(data);
        this.board.clearHighlights();
        this.recomputeSideArea();
      }
      this.showArbiterMessage(data.message, 'info');
      this.clearArbiterButtons();
      if (data.autoResumePending) {
        this.board.setEnabled(false);
      }
    });

    this.ws.on('waitingForReady', (data) => {
      this.board.setEnabled(false);
      this.showArbiterMessage(data.message, 'info');
      this.clearArbiterButtons();
      this.showArbiterButton('Ready to continue', () => {
        this.ws.send({ type: 'readyToContinue' });
        this.showArbiterMessage('Waiting for your opponent...', 'info');
        this.clearArbiterButtons();
      });
    });

    this.ws.on('waitingForOpponentReady', (data) => {
      this.board.setEnabled(false);
      this.showArbiterMessage(data.message, 'info');
    });

    this.ws.on('gameResumed', (data) => {
      this.showArbiterMessage(data.message, data.style || undefined);
      this.clearArbiterButtons();
      if (data.havingMove) {
        this.isMyTurn = data.havingMove === this.side;
        this.board.setEnabled(this.isMyTurn);
        this.updateButtons();
      }
    });

    this.ws.on('incomplete_move', (data) => {
      this.showArbiterMessage(data.message, 'info');
    });

    this.ws.on('illegal_move_game_lost', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('revert_opponent_piece', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('revert_restoration', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('position_change', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('opponentClockPressed', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    // A lever that was up went down - the own one or the opponent's, pressed by either player.
    // Only the server knows that a press registered, so the clock sound waits for this message
    // also for the player's own press; no other message makes it.
    this.ws.on('clockPressHeard', () => {
      this.sounds.play('clock');
    });

    // The squares the arbiter points at with its ruling, the same on both boards. The server
    // sends every change, also the removal, so the page only draws what it is sent.
    this.ws.on('boardMarks', (data) => {
      this.board.setMarks(data.marks);
    });

    // The pause after a wrong clock press is over. Only the message changes: buttons and the
    // turn are as they were, and the clock itself comes with the clock update that follows.
    this.ws.on('clockRestarted', (data) => {
      this.showArbiterMessage(data.message, data.style || null);
    });

    this.ws.on('wrongTimeDrawOffer', (data) => {
      this.showArbiterMessage(data.message, 'info');
    });

    this.ws.on('repeatedDrawOffer', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('drawAcceptRejected', (data) => {
      this.showArbiterMessage(data.message, 'error');
    });

    this.ws.on('drawOffered', (data) => {
      const message = data.message || 'Your opponent offers a draw.';
      document.getElementById('drawOfferMessage').textContent = message;
      document.getElementById('drawOfferPanel').style.display = 'flex';
      // Server-rendered: a plain offer says "Your opponent offers a draw."; a rejected claim
      // converted per FIDE 9.5 explains the claim. Keep it in the offer panel so the
      // arbiter/status area can remain dedicated to turn-flow messages.
    });

    // Bare acknowledgment to the offering player after a correct-time draw offer:
    // the move was validated and the offer forwarded to the opponent. No reminder
    // to press the clock — see design-principles P-003 (board never gives
    // procedural instructions). If the offerer forgets, time keeps running on
    // their clock while the opponent considers the offer.
    this.ws.on('drawOfferSent', (data) => {
      this.showArbiterMessage(data.message, 'info');
    });

    // The on-move player just touched a piece while a draw offer was pending.
    // Per FIDE 9.1.2.1 the right to accept is lost, but the GUI keeps the
    // offer visible until the player tries to act on it or completes the move.
    this.ws.on('drawOfferInvalidated', (data) => {
      // Intentionally no visible update here.
    });

    // Our own offer replaced an offer of the opponent that was still shown although we could no
    // longer accept it: the panel no longer stands for anything.
    this.ws.on('drawOfferExpired', () => {
      document.getElementById('drawOfferPanel').style.display = 'none';
    });

    this.ws.on('drawRejected', (data) => {
      document.getElementById('drawOfferPanel').style.display = 'none';
      // Personalised by the server ("You rejected..." / "Your opponent rejected...").
      this.showArbiterMessage(data.message);
    });

    this.ws.on('drawClaimResult', (data) => {
      const claimWithoutMove = this.claimsSentWithoutMove.shift();
      this.showArbiterMessage(data.message, data.invalidMove || data.wrongTime || data.repeatClaim ? 'error' : null);
      if (data.invalidMove && claimWithoutMove && this.pendingClaimWithMoveType === claimWithoutMove.type) {
        // The second click of a double click: the move is asked for already.
      } else if (data.invalidMove) {
        // No legal intended move was presented, so the draw claim is not considered. Return
        // the player to normal move play instead of keeping them in a SAN correction loop.
        this.claimMadeThisTurn = false;
        this.pendingClaimWithMoveType = null;
        this.hideSanInput();
        // The page took the claim for one the arbiter turns down whatever the move is, and sent it
        // without asking for the move. The arbiter considers it: now the move is asked for.
        if (claimWithoutMove) this.beginClaimWithMove(claimWithoutMove.type, claimWithoutMove.label, true);
      } else if (data.wrongTime) {
        // Claim while not having the move: not a completed claim — the once-per-move flag stays
        // off (also covers the race where the client thought it was on move but the server
        // disagreed). Buttons remain enabled; the arbiter escalation does the teaching.
        this.claimMadeThisTurn = false;
        this.pendingClaimWithMoveType = null;
        this.hideSanInput();
      } else if (data.repeatClaim) {
        // Second claim on the same move: the flag stays ON (a further press goes straight to
        // the arbiter, which will end the game). Buttons deliberately remain enabled.
        this.claimMadeThisTurn = true;
        this.pendingClaimWithMoveType = null;
        this.hideSanInput();
      } else {
        // The claim resolved (accepted or rejected on the merits). Remember it so further
        // presses this turn skip the SAN prompt and go straight to the arbiter's escalation —
        // the buttons stay enabled (teaching philosophy), only the server counts violations.
        this.claimMadeThisTurn = true;
        this.pendingClaimWithMoveType = null;
        this.updateButtons();
        this.hideSanInput();
      }
    });

    // Opponent broadcast: the other side made a claim event we need to display.
    this.ws.on('drawClaimOpponent', (data) => {
      this.showArbiterMessage(data.message);
    });

    // Passive information about the opponent's actions (e.g. a wrong-time draw claim): shown in
    // the info window below the clock — the player should see it, like at a real board, but no
    // action is required, so it stays out of the arbiter message window.
    this.ws.on('opponentInfo', (data) => {
      if (data.clearArbiterMessage) {
        this.clearArbiterMessage();
      }
      this.showOpponentInfo(data.message);
    });

    this.ws.on('pgn', (data) => {
      document.getElementById('pgnText').value = data.pgn;
      document.getElementById('pgnDialog').style.display = 'block';
    });

    this.ws.on('gameEnded', (data) => {
      this.showGameResult(data);
    });

    // The player came back to their finished game (a reload after the end, or the leaver of a game
    // adjudicated as abandoned): the server gives no seat back, but says how the game ended. Show
    // the board as it stood, the final times and the result; nothing on the page acts any more.
    this.ws.on('resumeEnded', (data) => {
      this.board.clearHands(); // before the final position is shown, which has every piece where it lies
      this.gameId = data.gameId;
      this.side = data.side;
      this.board.setMarks([]);
      // As on a reconnect: the own colour at the bottom, unless the player turned the board.
      if (((this.side === 'black') !== !!this.boardTurnedByPlayer) !== this.board.flipped) {
        this.board.flip();
      }
      this.showBoard(data);
      this.board.renderAll();
      this.board.clearHighlights();
      this.updateClockLabels();
      this.setTimeControlLabel(data.timeControlLabel);
      if (data.clock) {
        this.updateClocks(data.clock);
      }
      if (!this.showGameResult(data.result)) {
        this.showArbiterMessage(data.message || 'This game has already ended.');
      }
      // No seat, so no rematch from here; and every other control is dead as well.
      document.getElementById('rematchBtn').style.display = 'none';
      document.querySelectorAll('.game-layout button').forEach((btn) => { btn.disabled = true; });
      this.clearArbiterButtons();
      this.showArbiterButton('Back to lobby', () => { window.location.href = '/'; });
    });

    // Own rematch offer acknowledged: freeze the button so the offer can't be spammed; the
    // opponent's button is blinking now.
    this.ws.on('rematchOfferSent', (data) => {
      const btn = document.getElementById('rematchBtn');
      btn.disabled = true;
      btn.textContent = 'Rematch offered';
      this.showArbiterMessage(data.message);
    });

    // The opponent offered a rematch: THIS player's button starts blinking (Lichess-style);
    // clicking it accepts.
    this.ws.on('rematchOffered', (data) => {
      document.getElementById('rematchBtn').classList.add('rematch-blink');
      this.showArbiterMessage(data.message);
    });

    this.ws.on('rematchUnavailable', (data) => {
      this.markRematchUnavailable(data.message);
    });

    // Rematch accepted: a fresh game in the same room — same time control and starting
    // position, colours swapped. Reset the whole client state as a combined created+started.
    this.ws.on('rematchStarted', (data) => {
      this.gameId = data.gameId;
      this.side = data.side;
      this.board.clearHands();
      this.jadoubeSaid = false;
      this.jadoubeArmed = false;
      this.adjusting = false;
      this.jadoubePending = false;
      this.adjustmentUnconfirmed = false;
      // The circles of the finished game do not belong on the new board.
      this.board.setMarks([]);
      // The seats swapped: orient the board absolutely for the NEW colour (flip() only toggles).
      this.boardTurnedByPlayer = false;
      if ((this.side === 'black') !== this.board.flipped) {
        this.board.flip();
      }
      this.showBoard(data);
      this.board.renderAll();
      this.board.clearHighlights();
      this.updateClockLabels();
      this.setTimeControlLabel(data.timeControlLabel);
      this.setupExtraQueens();

      this.gameActive = true;
      this.isMyTurn = data.havingMove === this.side;
      this.board.setEnabled(this.isMyTurn);
      this.resetClaimUiForNewTurn();
      this.clearOpponentInfo();

      // The reconnect token stays with its player; persist the newly assigned colour.
      this.keepSeat(data.gameId, data.token);

      // Result panel (and its rematch state) belongs to the finished game — reset for this one.
      this.clearResultPanel();
      document.getElementById('drawOfferPanel').style.display = 'none';
      document.getElementById('resignBtn').style.display = '';
      this.updateButtons();
      this.stopDisconnectCountdown();
      this.showGameBanner('Rematch started');
      this.showArbiterMessage(data.message);
      this.clearArbiterButtons();
    });

    this.ws.on('gameAborted', () => {
      // Challenge cancelled before it started — drop the saved session and go back to the lobby to
      // create a new one (which will then get a fresh code).
      this.dropSeat();
      window.location.href = '/';
    });

    this.ws.on('opponentDisconnected', (data) => {
      // Drop any in-flight opponent drag visualisation — no more events will arrive.
      this.board.clearOpponentDragVisuals();
      if (!this.gameActive) {
        this.markRematchUnavailable(data.message || 'Your opponent has disconnected.');
        return;
      }
      // Countdown to the abandonment adjudication (Lichess-style), plus the option to end it
      // now: "Claim victory" applies the same adjudication immediately (win — or draw when no
      // mate is possible). A reconnect (opponentReconnected) or the game end clears all of it.
      this.startDisconnectCountdown(data.message, data.abandonInMs);
    });

    this.ws.on('opponentReconnected', (data) => {
      this.stopDisconnectCountdown();
      this.clearArbiterButtons();
      this.showArbiterMessage(data.message, 'info');
    });

    this.ws.on('error', (data) => {
      // The user sees only the friendly server-supplied message. Raw technical
      // detail (exception class, message, calling context) lives in `devDetail`
      // and is routed to the developer console at the bottom of the page —
      // never into the arbiter message area.
      this.showArbiterMessage(data.message, 'error');
      if (data.devDetail) {
        this.appendDevConsole(data.devDetail);
      }
    });
  }

  // Shows the end of the game: board and buttons locked, score and reason in the result panel, and
  // for some endings a message of the arbiter in the second person. Returns whether it wrote such a
  // message; otherwise the arbiter's last message stays.
  showGameResult(data) {
    this.gameActive = false;
    // Game over. The saved seat stays, marked as ended: nothing can be resumed with it, but a
    // reload of this page then shows how the game ended instead of an empty board.
    OtbSeats.markEnded(this.seatToken);
    this.board.setEnabled(false);
    // The game can end with a piece in a hand (a flag, a resignation): it goes back where it stood.
    this.board.clearHands();
    this.recomputeSideArea();
    this.updateButtons();
    // A pending draw offer dies with the game (e.g. a rejected claim was forwarded as an
    // offer and the claimer then lost by escalation) — no Accept/Reject on a finished game.
    document.getElementById('drawOfferPanel').style.display = 'none';
    // The game-ending message goes to the arbiter window; stale passive info disappears, and
    // a running disconnect countdown (plus its Claim-victory button) stops.
    this.clearOpponentInfo();
    this.stopDisconnectCountdown();
    this.clearArbiterButtons();
    // Game has ended — drop the PAUSE overlay because no further clockUpdate
    // will arrive to clear it via the updateClocks path.
    const clockEl = document.getElementById('chessClock');
    if (clockEl) clockEl.classList.remove('paused');
    const scoreText = data.winner === 'none' ? '\u00BD-\u00BD'
      : (data.winner === 'white' ? '1-0' : '0-1');
    document.getElementById('gameResultScore').textContent = scoreText;
    document.getElementById('gameResultReason').textContent = data.description;
    // No rematch after an abandonment \u2014 the opponent is gone, there is nobody to accept
    // (and the server refuses such offers too). Reset to visible for every other ending,
    // since the panel is reused across rematch chains.
    document.getElementById('rematchBtn').style.display =
      data.resultType === 'ABANDONMENT' ? 'none' : '';
    document.getElementById('gameResultPanel').style.display = 'block';

    // Personalise the arbiter message for moves that immediately end the game instead of
    // leaving the generic "Move accepted" / "Your turn" from that move. The mover (data.mover)
    // is the side that played it; the other player is the recipient.
    if (data.resultType === 'CHECKMATE') {
      this.showArbiterMessage(data.mover === this.side
        ? 'Your last move delivered checkmate.'
        : 'You have been checkmated.');
    } else if (data.resultType === 'STALEMATE') {
      this.showArbiterMessage(data.mover === this.side
        ? 'Your last move resulted in stalemate.'
        : "Your opponent's last move resulted in stalemate.");
    } else if (data.resultType === 'SEVENTY_FIVE_MOVE') {
      this.showArbiterMessage(data.mover === this.side
        ? 'Your last move led to 75 moves each without a capture or pawn move.'
        : "Your opponent's last move led to 75 moves each without a capture or pawn move.");
    } else if (data.resultType === 'FIVEFOLD_REPETITION') {
      this.showArbiterMessage(data.mover === this.side
        ? 'Your last move led to a fivefold repetition.'
        : "Your opponent's last move led to a fivefold repetition.");
    } else if ((data.resultType === 'RESIGNATION' || data.resultType === 'FLAG_FALL'
        || data.resultType === 'ABANDONMENT') && data.winner === 'none') {
      // FIDE draw exception: the actor resigned/flagged/left but the opponent cannot mate.
      // Phrase it in the second person for each player.
      const verb = data.resultType === 'RESIGNATION' ? 'resigned'
        : (data.resultType === 'FLAG_FALL' ? 'flagged' : 'left the game');
      const reason = data.drawReason === 'INSUFFICIENT_MATERIAL'
        ? 'insufficient material to mate'
        : 'no potential mate';
      const msg = data.actor === this.side
        ? `You ${verb}, but because your opponent has ${reason}, the game is a draw.`
        : `Your opponent ${verb}, but because you have ${reason}, the game is a draw.`;
      this.showArbiterMessage(msg);
      document.getElementById('gameResultReason').textContent = msg;
    } else if (data.resultType === 'ABANDONMENT') {
      // Abandonment loss: the leaver is gone (their client won't render this); phrase for the
      // remaining player. The actor check keeps it correct should the leaver ever see it.
      this.showArbiterMessage(data.actor === this.side
        ? 'You left the game and lose.'
        : 'Your opponent left the game. You win.');
    } else if (data.resultType === 'WRONG_CLOCK_PRESS_GAME_LOST') {
      // Third press of the opponent's clock despite the warning (see A-006).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you press your opponent\'s clock again.'
          + ' As you have pressed it again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly pressed your clock, and so has lost the game.');
    } else if (data.resultType === 'WRONG_TIME_OFFER_GAME_LOST') {
      // Third wrong-time draw offer on the same move despite the warning (see A-001).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you offer a draw again on this move.'
          + ' As you have offered again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly offered a draw at the wrong time,'
          + ' and so has lost the game.');
    } else if (data.resultType === 'UNCLEAR_PLACEMENT_GAME_LOST') {
      // The unclear placement that reached the limit of the game (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'A piece was not clearly on a square, and the number of unclear placements that loses this'
          + ' game was reached. You lose the game.'
        : 'Your opponent left a piece not clearly on a square, and the number of unclear placements'
          + ' that loses this game was reached. Your opponent has lost the game.');
    } else if (data.resultType === 'JADOUBE_WRONG_TIME_GAME_LOST') {
      // Third J'adoube in the opponent's time despite the warning (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you say J\'adoube in your opponent\'s'
          + ' time again. As you have said it again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly said J\'adoube in your time, and so has'
          + ' lost the game.');
    } else if (data.resultType === 'ADJUSTED_WITHOUT_JADOUBE_GAME_LOST') {
      // A piece handled without J'adoube after the move, despite the warning (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you handle a piece without saying'
          + ' J\'adoube again. As you have done it again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly handled pieces without saying J\'adoube,'
          + ' and so has lost the game.');
    } else if (data.resultType === 'NOT_INSIDE_SQUARE_GAME_LOST') {
      // A piece left over a line at the clock press, despite the warning (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you press the clock again with a'
          + ' piece that is not inside its square. As you have done it again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly left pieces not inside their squares,'
          + ' and so has lost the game.');
    } else if (data.resultType === 'DISPLACED_PIECE_GAME_LOST') {
      // A piece displaced after the move, despite the warning (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you displace a piece again. As you'
          + ' have done it again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly displaced pieces, and so has lost the'
          + ' game.');
    } else if (data.resultType === 'KNOCKED_OFF_PIECE_GAME_LOST') {
      // A piece knocked off the board or not put back, despite the warning (E-005).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you knock a piece off the board'
          + ' again or do not put it back. As it has happened again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly knocked pieces off the board or not'
          + ' put them back, and so has lost the game.');
    } else if (data.resultType === 'MOVED_OPPONENT_PIECE_GAME_LOST') {
      // Third moved opponent piece despite the warning (see A-007).
      this.showArbiterMessage(data.actor === this.side
        ? 'You have been warned that you will lose the game when you move an opponent\'s piece again.'
          + ' As you have moved one again, you lose the game.'
        : 'Your opponent has, despite the warnings, repeatedly moved your pieces, and so has lost the game.');
    } else if (data.resultType === 'DRAW_AGREEMENT' && data.winner === 'none') {
      // Who accepted goes on top (arbiter message); the result panel keeps the canonical
      // "The game is drawn by agreement." after the ½-½ score.
      this.showArbiterMessage(data.actor === this.side
        ? 'You accepted the draw offer.'
        : 'Your opponent accepted the draw offer.');
    } else {
      return false;
    }
    return true;
  }

  clearResultPanel() {
    document.getElementById('gameResultPanel').style.display = 'none';
    const rematchBtn = document.getElementById('rematchBtn');
    rematchBtn.disabled = false;
    rematchBtn.textContent = 'Rematch';
    rematchBtn.classList.remove('rematch-blink');
  }

  // === Developer console ===

  /**
   * Appends a technical error detail to the dev-console pane and reveals the
   * pane on first use. Out of band from the arbiter message area — the user-
   * visible UI does not see this text.
   */
  appendDevConsole(detail) {
    const console = document.getElementById('devConsole');
    const body = document.getElementById('devConsoleBody');
    if (!console || !body) return;
    const entry = document.createElement('div');
    entry.className = 'dev-console-entry';
    const ts = document.createElement('span');
    ts.className = 'ts';
    const now = new Date();
    ts.textContent = now.toTimeString().slice(0, 8);
    const text = document.createElement('span');
    text.className = 'detail';
    text.textContent = detail;
    entry.appendChild(ts);
    entry.appendChild(text);
    body.appendChild(entry);
    body.scrollTop = body.scrollHeight;
    console.style.display = 'flex';
    console.classList.remove('collapsed');
  }

  setupDevConsoleControls() {
    const console = document.getElementById('devConsole');
    const body = document.getElementById('devConsoleBody');
    const clearBtn = document.getElementById('devConsoleClearBtn');
    const toggleBtn = document.getElementById('devConsoleToggleBtn');
    if (!console || !body || !clearBtn || !toggleBtn) return;
    clearBtn.addEventListener('click', () => {
      body.innerHTML = '';
    });
    toggleBtn.addEventListener('click', () => {
      const collapsed = console.classList.toggle('collapsed');
      toggleBtn.textContent = collapsed ? 'show' : 'hide';
    });
  }

  setupButtons() {
    document.getElementById('offerDrawBtn').addEventListener('click', () => {
      if (!this.gameActive) return;
      this.ws.sendOfferDraw(this.board.getBoardState());
    });

    document.getElementById('jadoubeBtn').addEventListener('click', () => {
      // With a piece in the hand it is too late to say J'adoube for it (FIDE 4.2.1): the button,
      // reached with the keyboard, does nothing. The server rules the same.
      if (this.board.isHolding()) return;
      this.jadoubePending = true;
      this.ws.send({ type: 'jadoube' });
    });

    document.getElementById('resignBtn').addEventListener('click', () => {
      if (!this.gameActive) return;
      this.ws.sendResign();
    });

    document.getElementById('acceptDrawBtn').addEventListener('click', () => {
      this.ws.sendAcceptDraw();
    });

    document.getElementById('rejectDrawBtn').addEventListener('click', () => {
      this.ws.sendRejectDraw();
    });

    document.getElementById('claimThreefoldOnBoardBtn').addEventListener('click', () => {
      this.sendClaimOnBoard('THREEFOLD_ON_BOARD');
    });

    document.getElementById('claimThreefoldWithMoveBtn').addEventListener('click', () => {
      this.beginClaimWithMove('THREEFOLD_WITH_MOVE', 'Threefold move:');
    });

    document.getElementById('claimFiftyMoveOnBoardBtn').addEventListener('click', () => {
      this.sendClaimOnBoard('FIFTY_MOVE_ON_BOARD');
    });

    document.getElementById('claimFiftyMoveWithMoveBtn').addEventListener('click', () => {
      this.beginClaimWithMove('FIFTY_MOVE_WITH_MOVE', '50-move rule move:');
    });

    document.getElementById('submitClaimMoveBtn').addEventListener('click', () => {
      const san = document.getElementById('sanInput').value.trim();
      if (!san) { this.showArbiterMessage('Please enter a move in SAN notation.'); return; }
      if (!this.pendingClaimWithMoveType) return;
      this.ws.sendClaimDraw(this.pendingClaimWithMoveType, san);
    });

    document.getElementById('cancelClaimMoveBtn').addEventListener('click', () => {
      if (!this.pendingClaimWithMoveType) return;
      this.ws.sendCancelDrawClaim();
    });

    document.getElementById('sanInput').addEventListener('keydown', (event) => {
      if (event.key !== 'Enter') return;
      event.preventDefault();
      document.getElementById('submitClaimMoveBtn').click();
    });

    document.getElementById('exportPgnBtn').addEventListener('click', () => {
      const pgnDialog = document.getElementById('pgnDialog');
      if (pgnDialog.style.display !== 'none') {
        pgnDialog.style.display = 'none';
        return;
      }
      this.ws.sendRequestPgn();
    });

    document.getElementById('closePgnBtn').addEventListener('click', () => {
      document.getElementById('pgnDialog').style.display = 'none';
    });

    document.getElementById('flipBoardBtn').addEventListener('click', () => {
      this.board.flip();
      this.boardTurnedByPlayer = !this.boardTurnedByPlayer;
      // After a flip the floating piece's screen position is stale; clearing it
      // keeps the visual coherent. Next opponent DRAG_HOVER will not respawn it
      // (DRAG_START is what spawns), but on the dragger's next square change a
      // hover event still fires; the small visual gap until the next drag is
      // acceptable. Most flips happen between turns anyway.
      this.board.clearOpponentDragVisuals();
      this.renderSideAreas();
      this.updateClockLabels();
      if (this._lastClockData) {
        this.updateClocks(this._lastClockData);
      }
    });

    document.getElementById('rematchBtn').addEventListener('click', () => {
      // First click = offer; a click while the button blinks (opponent offered) = accept.
      // The server resolves both through the same message.
      this.ws.send({ type: 'rematchOffer' });
    });

    document.getElementById('newGameBtn').addEventListener('click', () => {
      window.location.href = '/';
    });

    document.getElementById('requestPieceBtn').addEventListener('click', () => {
      this.showPromotionSelection();
    });

    document.getElementById('confirmYesBtn').addEventListener('click', () => {
      const cb = this._confirmCallback;
      this.hideConfirmation();
      if (cb) cb();
    });

    document.getElementById('confirmNoBtn').addEventListener('click', () => {
      this.hideConfirmation();
    });
  }

  // Shows the position a message of the server carries: in a game with free placement where
  // every piece lies, otherwise the pieces on their squares.
  showBoard(data) {
    if (data.placements) {
      this.board.setPlacements(data.placements, data.placementRadius);
    } else {
      this.board.setPosition(data.board);
    }
  }

  onBoardEvent(event) {
    // With J'adoube said, the piece of the board that is picked up next is adjusted, not touched
    // (FIDE 4.2.1): from the press of the mouse button until the release. A piece from the side
    // (number 0) is handled as always and leaves J'adoube said.
    // The button may have been pressed a moment ago, with the server's answer still on its way:
    // the piece is taken as adjusted until the answer says otherwise (settleUnconfirmedAdjustment).
    if ((this.jadoubeArmed || this.jadoubePending) && event.eventType === 'DRAG_START' && event.id > 0) {
      this.adjusting = true;
      this.adjustmentUnconfirmed = !this.jadoubeArmed;
    }
    const adjusting = this.adjusting;
    if (adjusting && event.eventType === 'RELEASE') {
      this.adjusting = false;
      this.jadoubeArmed = false;
    }
    // Any other board interaction counts as a touch (FIDE 9.4) — the right to claim is gone for this
    // move, so claim presses from here on skip the SAN prompt and go straight to the arbiter. A piece
    // from the side is not one of the position: taking it in the hand is no touch, placing it is.
    if (!adjusting && !this.board.isHoldingSidePiece()) this.touchedThisTurn = true;
    // Send the current physical board state with every event so the server can detect
    // game-ending moves (checkmate/stalemate/etc.) without waiting for a clock press.
    this.ws.sendBoardEvent(event, this.board.getBoardState());
  }

  // A piece was picked up between the press of J'adoube and the server's answer. If J'adoube was
  // said, it was adjusted, as assumed. If not, the server took it as touched, and so does the page:
  // the right to claim is gone for this move (FIDE 9.4).
  settleUnconfirmedAdjustment(said) {
    if (!this.adjustmentUnconfirmed) return;
    this.adjustmentUnconfirmed = false;
    if (said) return;
    this.adjusting = false;
    this.touchedThisTurn = true;
    this.pendingClaimWithMoveType = null;
    this.hideSanInput();
  }

  // === Side area management ===

  static INITIAL_PIECES = [
    'WHITE_ROOK', 'WHITE_KNIGHT', 'WHITE_BISHOP', 'WHITE_QUEEN', 'WHITE_KING',
    'WHITE_BISHOP', 'WHITE_KNIGHT', 'WHITE_ROOK',
    'WHITE_PAWN', 'WHITE_PAWN', 'WHITE_PAWN', 'WHITE_PAWN',
    'WHITE_PAWN', 'WHITE_PAWN', 'WHITE_PAWN', 'WHITE_PAWN',
    'BLACK_ROOK', 'BLACK_KNIGHT', 'BLACK_BISHOP', 'BLACK_QUEEN', 'BLACK_KING',
    'BLACK_BISHOP', 'BLACK_KNIGHT', 'BLACK_ROOK',
    'BLACK_PAWN', 'BLACK_PAWN', 'BLACK_PAWN', 'BLACK_PAWN',
    'BLACK_PAWN', 'BLACK_PAWN', 'BLACK_PAWN', 'BLACK_PAWN',
  ];

  setupExtraQueens() {
    // Both extra queens for both sides — mirrors the physical board
    this.extraPieces = ['WHITE_QUEEN', 'BLACK_QUEEN'];
    this.recomputeSideArea();
  }

  recomputeSideArea() {
    const onBoard = this.board.getOnBoardPieces();

    const onBoardCounts = {};
    for (const p of onBoard) {
      onBoardCounts[p] = (onBoardCounts[p] || 0) + 1;
    }
    // A piece lifted off its square is in a player's hand, not captured.
    for (const p of this.board.getLiftedBoardPieces()) {
      onBoardCounts[p] = (onBoardCounts[p] || 0) + 1;
    }

    const initialCounts = {};
    for (const p of Game.INITIAL_PIECES) {
      initialCounts[p] = (initialCounts[p] || 0) + 1;
    }

    this.sideAreaPieces = [];
    for (const [piece, initialCount] of Object.entries(initialCounts)) {
      const boardCount = onBoardCounts[piece] || 0;
      const offBoard = Math.max(0, initialCount - boardCount);
      for (let i = 0; i < offBoard; i++) {
        this.sideAreaPieces.push({ piece, originalSquare: 'NONE' });
      }
    }

    for (const p of (this.extraPieces || [])) {
      this.sideAreaPieces.push({ piece: p, originalSquare: 'NONE' });
    }

    const whitePieces = this.sideAreaPieces.filter(p => p.piece.startsWith('WHITE')).map(p => p.piece);
    const blackPieces = this.sideAreaPieces.filter(p => p.piece.startsWith('BLACK')).map(p => p.piece);
    console.log('[SIDE-AREA] recompute: WHITE=[' + whitePieces.join(',') + '] BLACK=[' + blackPieces.join(',') + '] extras=[' + (this.extraPieces||[]).join(',') + ']');
    // Trace who called this
    console.trace('[SIDE-AREA] recompute caller');
    this.renderSideAreas();
  }

  addToSideArea(piece, originalSquare) {
    this.sideAreaPieces.push({ piece, originalSquare });
    this.renderSideAreas();
  }

  removeFromSideArea(index) {
    this.sideAreaPieces.splice(index, 1);
    this.renderSideAreas();
  }

  consumeDraggedSidePiece() {
    if (this.draggedSidePieceIndex >= 0) {
      this.removeFromSideArea(this.draggedSidePieceIndex);
      this.draggedSidePieceIndex = -1;
    }
  }

  renderSideAreas() {
    // The side areas follow the current board view.
    // White view: left = Black pieces, right = White pieces.
    // Black view: left = White pieces, right = Black pieces.
    const isWhiteView = !this.board.flipped;
    const leftColor = isWhiteView ? 'BLACK' : 'WHITE';
    const rightColor = isWhiteView ? 'WHITE' : 'BLACK';

    document.getElementById('leftSideLabel').textContent = leftColor === 'WHITE' ? 'White' : 'Black';
    document.getElementById('rightSideLabel').textContent = rightColor === 'WHITE' ? 'White' : 'Black';

    const leftEl = document.getElementById('leftSidePieces');
    const rightEl = document.getElementById('rightSidePieces');

    if (!leftEl || !rightEl) {
      console.error('[SIDE-AREA] DOM elements not found! leftEl=' + !!leftEl + ' rightEl=' + !!rightEl);
      return;
    }

    leftEl.innerHTML = '';
    rightEl.innerHTML = '';

    let leftCount = 0;
    let rightCount = 0;

    this.sideAreaPieces.forEach((item, index) => {
      const el = document.createElement('div');
      el.className = 'side-piece';
      el.innerHTML = getPieceSvg(item.piece);
      el.title = item.piece;
      el.dataset.index = index;
      el.addEventListener('mousedown', (e) => {
        if (!this.board.enabled) return;
        e.stopPropagation();
        this.draggedSidePieceIndex = index;
        this.board.startSideAreaDrag(item.piece, e);
      });
      if (item.piece.startsWith(leftColor)) {
        leftEl.appendChild(el);
        leftCount++;
      } else {
        rightEl.appendChild(el);
        rightCount++;
      }
    });

    console.log('[SIDE-AREA] render: view=' + (isWhiteView ? 'White' : 'Black') +
      ' left(' + leftColor + ')=' + leftCount + ' right(' + rightColor + ')=' + rightCount);
  }

  // === Inline panels ===

  showPromotionSelection() {
    const panel = document.getElementById('promotionPanel');
    const container = document.getElementById('promotionPieces');
    container.innerHTML = '';
    const side = this.side === 'white' ? 'WHITE' : 'BLACK';
    ['PAWN', 'KNIGHT', 'BISHOP', 'ROOK', 'QUEEN', 'KING'].forEach(pieceType => {
      const fullPiece = side + '_' + pieceType;
      const el = document.createElement('div');
      el.className = 'promo-piece';
      el.innerHTML = getPieceSvg(fullPiece);
      el.title = pieceType;
      el.addEventListener('click', () => {
        if (!this.extraPieces) this.extraPieces = [];
        this.extraPieces.push(fullPiece);
        this.recomputeSideArea();
        panel.style.display = 'none';
      });
      container.appendChild(el);
    });
    panel.style.display = 'block';
  }

  sendClaimOnBoard(claimType) {
    if (!this.gameActive) return;
    if (!this.isMyTurn || this.claimMadeThisTurn || this.touchedThisTurn) {
      // Procedural fault — claiming while not having the move, after touching a piece this
      // move (FIDE 9.4), or a second claim on the same move: deliberately let it through — our
      // philosophy is to let the player make the fault and learn from the arbiter's escalation
      // (rejection/warning, then loss of the game).
      this.ws.sendClaimDraw(claimType);
      return;
    }
    this.pendingClaimWithMoveType = null;
    this.hideSanInput();
    this.ws.sendClaimDraw(claimType);
  }

  beginClaimWithMove(claimType, label, considered = false) {
    if (!this.gameActive) return;
    if (!considered && (!this.isMyTurn || this.claimMadeThisTurn || this.touchedThisTurn)) {
      // Procedural fault (wrong time / after touching a piece / repeat on the same move): no
      // SAN prompt — the claim is rejected regardless of any move — send it straight to the
      // arbiter so the escalation can play out.
      this.claimsSentWithoutMove.push({ type: claimType, label: label });
      this.ws.sendClaimDraw(claimType);
      return;
    }
    this.pendingClaimWithMoveType = claimType;
    this.showSanInput(label);
  }

  showSanInput(label) {
    const panel = document.getElementById('sanInputPanel');
    document.getElementById('sanClaimLabel').textContent = label;
    panel.style.display = 'flex';
    document.getElementById('sanInput').value = '';
    document.getElementById('sanInput').focus();
  }

  hideSanInput() { document.getElementById('sanInputPanel').style.display = 'none'; }

  resetClaimUiForNewTurn() {
    this.claimMadeThisTurn = false;
    this.touchedThisTurn = false;
    this.adjustmentUnconfirmed = false;
    this.pendingClaimWithMoveType = null;
    this.hideSanInput();
    this.updateButtons();
  }

  showConfirmation(message, callback) {
    document.getElementById('confirmMessage').textContent = message;
    document.getElementById('confirmPanel').style.display = 'flex';
    this._confirmCallback = callback;
  }

  hideConfirmation() {
    document.getElementById('confirmPanel').style.display = 'none';
    this._confirmCallback = null;
  }

  markRematchUnavailable(message) {
    const btn = document.getElementById('rematchBtn');
    if (btn) {
      btn.classList.remove('rematch-blink');
      btn.disabled = true;
      btn.textContent = 'Rematch unavailable';
    }
    this.showArbiterMessage(message, 'info');
  }

  // === Clock display ===

  updateClocks(data) {
    this._lastClockData = data;
    this.clockRunning = data.running;

    const bottomColor = this.bottomClockColor || this.side || 'white';
    const topColor = this.topClockColor || (this.side === 'white' ? 'black' : 'white');

    const topTimeMs = topColor === 'white' ? data.whiteTimeMs : data.blackTimeMs;
    const bottomTimeMs = bottomColor === 'white' ? data.whiteTimeMs : data.blackTimeMs;

    document.getElementById('topClockTime').textContent = this.formatTime(topTimeMs);
    document.getElementById('bottomClockTime').textContent = this.formatTime(bottomTimeMs);

    const topActive = data.running === topColor;
    const bottomActive = data.running === bottomColor;
    const neutral = data.running === 'none';

    // Show the PAUSE indicator and flip the time displays when the clock is stopped
    // mid-game (arbiter intervention, restoration handshake, etc.). Skipped when the
    // game is not active so the indicator does not show before the game starts or
    // after it has ended.
    const clockEl = document.getElementById('chessClock');
    if (clockEl) {
      clockEl.classList.toggle('paused', neutral && this.gameActive);
    }

    const bottomLever = document.getElementById('bottomClockBtn');
    const topLever = document.getElementById('topClockBtn');
    const bottomDisplay = document.getElementById('bottomClockDisplay');
    const topDisplay = document.getElementById('topClockDisplay');

    for (const el of [bottomLever, topLever]) {
      el.classList.remove('pressed', 'unpressed', 'low-time', 'neutral');
    }
    for (const el of [bottomDisplay, topDisplay]) {
      el.classList.remove('active', 'low-time');
    }

    if (neutral) {
      bottomLever.classList.add('neutral');
      topLever.classList.add('neutral');
    } else {
      if (bottomActive) {
        bottomLever.classList.add('unpressed');
        topLever.classList.add('pressed');
        bottomDisplay.classList.add('active');
        if (bottomTimeMs < 30000 && bottomTimeMs > 0) {
          bottomLever.classList.add('low-time');
          bottomDisplay.classList.add('low-time');
        }
      }
      if (topActive) {
        topLever.classList.add('unpressed');
        bottomLever.classList.add('pressed');
        topDisplay.classList.add('active');
        if (topTimeMs < 30000 && topTimeMs > 0) {
          topLever.classList.add('low-time');
          topDisplay.classList.add('low-time');
        }
      }
    }
  }

  formatTime(ms) {
    if (ms <= 0) return '0:00';
    const totalSeconds = Math.ceil(ms / 1000);
    const minutes = Math.floor(totalSeconds / 60);
    const seconds = totalSeconds % 60;
    return minutes + ':' + (seconds < 10 ? '0' : '') + seconds;
  }

  // === UI updates ===

  updateButtons() {
    document.getElementById('offerDrawBtn').disabled = !this.gameActive;
    document.getElementById('resignBtn').disabled = !this.gameActive;
    document.getElementById('requestPieceBtn').disabled = !this.gameActive;
    // J'adoube exists only in a game with free placement. It can always be pressed - also in the
    // opponent's time, where the arbiter answers - except while one is said and not yet used.
    const jadoubeBtn = document.getElementById('jadoubeBtn');
    jadoubeBtn.style.display = this.board.free ? '' : 'none';
    jadoubeBtn.disabled = !this.gameActive || this.jadoubeSaid;
    // Claim buttons stay enabled for the whole game (teaching philosophy: faults are allowed
    // and the arbiter escalates — see A-003/A-004 in docs/fide-deviations.md). They only die
    // with the game itself.
    const claimsAllowed = this.gameActive;
    document.getElementById('claimThreefoldOnBoardBtn').disabled = !claimsAllowed;
    document.getElementById('claimThreefoldWithMoveBtn').disabled = !claimsAllowed;
    document.getElementById('claimFiftyMoveOnBoardBtn').disabled = !claimsAllowed;
    document.getElementById('claimFiftyMoveWithMoveBtn').disabled = !claimsAllowed;
  }

  /**
   * Builds the game-start arbiter message from two INDEPENDENT facts:
   *   - isCreator:    the creator opened the game and waited, so their *opponent* is the one who
   *                   joined (named by colour, e.g. "Black joined."); the joiner is the one who
   *                   joined ("You joined the game.").
   *   - hasFirstMove: only the side to move has a running clock at the start of the game.
   * These coincide in a standard creator-plays-White game, but NOT when the creator chose Black or a
   * custom FEN starts with Black to move -- so each clause is keyed to its own fact, never to colour.
   * Deliberately SHORT: the "Game started" event itself is shown as a banner over the board, and no
   * "your turn" coaching is appended — a chess player whose clock runs knows they must move.
   * Pure (no DOM / no `this`) so the four creator/joiner x first-move combinations are exhaustively
   * testable; the four cases are pinned in tests/e2e/game-start-message.spec.ts.
   */
  static gameStartedMessage(isCreator, hasFirstMove, opponentColourName) {
    const joined = isCreator ? `${opponentColourName} joined.` : 'You joined the game.';
    const clock = hasFirstMove ? 'Your clock has been started.' : "Opponent's clock has been started.";
    return `${joined} ${clock}`;
  }

  showArbiterMessage(message, style) {
    const el = document.getElementById('arbiterMessage');
    el.textContent = message;
    el.className = 'arbiter-message';
    if (style) el.classList.add(style);
  }

  clearArbiterMessage() {
    const el = document.getElementById('arbiterMessage');
    if (!el) return;
    el.textContent = '';
    el.className = 'arbiter-message';
  }

  // Transient Lichess-style banner over the board for game-level events ("Game started",
  // "Rematch started"). Fades away on its own; details stay in the arbiter message window.
  showGameBanner(text) {
    const el = document.getElementById('gameBanner');
    if (!el) return;
    el.textContent = text;
    el.style.display = 'block';
    clearTimeout(this._gameBannerTimer);
    this._gameBannerTimer = setTimeout(() => { el.style.display = 'none'; }, 3000);
  }

  // Shown when there is no active game to open for this id — a code that wasn't found, expired,
  // was already full, the game already ended, or a stale resume token. Replaces the old raw
  // technical error with a calm message and an explicit path back to the lobby. The saved session
  // is dropped so a refresh doesn't loop trying to reopen a game that no longer exists.
  showGameUnavailable(message) {
    this.dropSeat();
    this.gameActive = false;
    // Nothing on this page is actionable except the way back. Disable every game control (Display
    // PGN, Flip Board, etc. aren't covered by updateButtons) and freeze the board. The Back-to-lobby
    // button is added AFTER this, so it stays enabled.
    document.querySelectorAll('.game-layout button').forEach((btn) => { btn.disabled = true; });
    if (this.board) this.board.setEnabled(false);
    this.showArbiterMessage(message);
    this.clearArbiterButtons();
    this.showArbiterButton('Back to lobby', () => { window.location.href = '/'; });
  }

  showArbiterButton(label, callback) {
    const container = document.getElementById('arbiterButtons');
    const btn = document.createElement('button');
    btn.className = 'action-btn';
    btn.textContent = label;
    btn.addEventListener('click', callback);
    container.appendChild(btn);
  }

  clearArbiterButtons() {
    document.getElementById('arbiterButtons').innerHTML = '';
  }
}

// Initialize
window.game = new Game();
