# Manual

OTB Chess is played by two people in a browser. One player creates a game and shares the game code; the other player opens the same website and joins with that code.

## Create a Game

1. Open the OTB Chess page.
2. Choose the game settings.
3. Select **Create Game**.
4. Share the displayed game code with the second player.
5. Wait until the second player joins.

## Settings

**Play as**

Choose whether the creating player should play White or Black. If a custom FEN is used, the side to move in the FEN decides who moves first, and the creating player is assigned that side automatically.

**Time control**

Choose a preset such as `3+0`, `5+3`, or `30+0`, or enter custom minutes and increment. The clock behaves like a chess clock: after making a move, press your clock manually.

**Number of illegal moves causing game loss**

Choose which illegal move loses the game for a player. `2` is the FIDE default: the second illegal move loses. `Unlimited` removes automatic loss by illegal-move count.

**Continue clock without confirmation after restored position**

When an illegal or incomplete action requires the position to be restored, this controls whether play resumes automatically after restoration or waits for explicit confirmation.

**Starting position FEN**

Leave empty for the normal starting position. Enter a FEN to start from a custom position. The FEN is validated before the game starts.

## Sounds

Below **Join a Game** there are two options, both switched on at first:

- **Sound for a moved piece** — a sound when a piece is set down on a square of the board.
- **Sound for the clock press** — a sound when a clock lever is pressed down.

You hear your own pieces and clock presses and your opponent's. The options are yours alone: they are saved in your browser, apply to every game you create, join or return to, and do not change what your opponent hears. Set them before you open a game; there is no switch during the game. The volume is that of your device.

A browser plays sounds on a page only after you have clicked or touched that page. If your opponent moves before you have touched the game page, that first move can be silent. On a phone the same can happen after the screen was locked: touch the page once and the sounds are back.

## Join a Game

1. Open the same OTB Chess page.
2. Enter the game code shown on the first player's board.
3. Select **Join Game**.

The game starts when both players are connected.

## Playing both sides yourself

To try OTB Chess alone, open it twice, once for each player. Two tabs or two windows of the same browser are enough:

1. Create the game in the first tab and copy the code.
2. Open the start page in a second tab, enter the code, and select **Join Game**.

Each tab keeps its own side, also after a reload of the page. A private (incognito) window, a second browser, or a second device work as well, but are not needed.

While the game is open in a tab, the start page does not offer **Return to game** for it: there is nothing to return to. It offers it once the tab with the game is closed.

Both boards of a computer use the same loudspeaker. If the sounds are on in one of them, you hear the pieces and clock presses of both players from it. Two tabs of the same browser share the sound options, so with the sounds on each sound is played by both tabs.

## Playing

Move pieces on the board as if using a physical chessboard. Your opponent sees your board actions in real time.

Important differences from most online chess sites:

- Legal moves are not pre-filtered by the board.
- Touch-move matters.
- Illegal moves can be made physically, then ruled on by the arbiter.
- The clock must be pressed manually.
- Draw offers, draw claims, resignations, and clock presses are part of the procedure, not just UI shortcuts.

The arbiter intervenes when a supported rule requires it. If the position must be restored, follow the arbiter message and restore the board.

**Pressing the clock without a move** is an illegal move (FIDE 7.5.3). The arbiter stops the clock, tells you so, and restarts the clock after a few seconds; with confirmation switched on, both players confirm that they are ready instead. A double click on the clock counts once. Once the clock runs again, the next press without a move is the next illegal move.

**Touch-move comes first.** You have to move the piece you touched first, if it can move - also after an illegal move was taken back. If you move another piece instead, the arbiter rules a touch-move violation, whether or not that move would have been legal, and asks for the touched piece. This is not counted as an illegal move. An illegal move with the touched piece itself is an illegal move.

**Circles on the board** show what the arbiter's ruling is about, on both boards: green for what you have to play - the piece you have to move or capture, or the start and end square of a move you had already made when you changed the position again - and red for the start and end square of an illegal move.

## The buttons under the board

The buttons show an icon and no text. Hold the mouse over a button to read its name. A button that cannot be used at the moment is greyed out. From top to bottom:

**First row - the game**

- **Offer Draw**: the icon **1/2**. Make your move on the board, click the button, then press your clock.
- **Resign**: the icon of a **king lying on its side**. One click resigns the game at once; you are not asked to confirm.

**Second row - draw claims**

- **Claim threefold repetition on the current position**: **3x** with a small chessboard.
- **Claim threefold repetition with a move**: **3x** with an arrow. A field opens in which you enter the move you intend to play.
- **Claim the 50-move rule on the current position**: **50** with a small chessboard.
- **Claim the 50-move rule with a move**: **50** with an arrow.

**Third row - the board**

- **Request Piece**: the icon **+**. Gives you a piece that is not on the board, for example the queen for a promotion.
- **Display PGN**: the icon **PGN**. Shows the moves of the game as text.
- **Flip Board**: the icon of **two arrows pointing apart**. Turns the board round on your screen only.

**Fourth row - advice** (only if the host has switched advice on)

- **Request arbiter advice**: a chessboard with a question mark.
- **Request app advice**: a window with a question mark.

The clock stands beside the board: on the right when White is at the bottom of your screen, on the left when Black is. Press your half of its lever after every move.

## Advice

If the host has switched advice on, two advisers can be asked, each by its own icon - on the start page in the section **Advice**, in a game in the row of buttons under the board:

- **Arbiter advice** (a chessboard with a question mark): the rules of chess and the arbiter's calls in your game.
- **App advice** (a window with a question mark): how to use this application.

Advice is requested first, as you would raise your hand at a board: click the icon, and a text box opens beside the board. Write your question and press Enter. Each adviser answers only its own subject, and each has its own conversation.

**The arbiter in a game** can be asked only while you have the move and your clock is running. The clock is not stopped: asking costs your own time. Your opponent sees that you have asked the arbiter, but nothing of what is said. When you press your clock the text box closes; on your next move you request advice again. Before and after the game the arbiter can be asked at any time. App advice can always be asked.

**The arbiter explains, it does not advise on the game.** It explains a rule but does not apply it to your position - it tells you how castling works, not whether you may castle now - and it never says what to play or who stands better.

**Explain the call.** When the arbiter has made a call against you - for example a touch-move violation - the button **Explain the call** appears below the arbiter's message. One click asks the arbiter to explain that call in more detail. If the clocks are stopped, restore the position first: the arbiter answers as soon as your clock runs again. The button stays until you have completed your move.

**Offensive language** towards the arbiter or about your opponent is penalised by the arbiter: a notice, then a warning, then the loss of the game; a gross insult loses the game at once.

**Your data.** The questions are answered by an AI model (Claude, by Anthropic): what you write, and for the arbiter the record of your game, is sent there for the answer, without your address or other data about you. Do not enter personal data. The chat is kept only in the memory of the server, for your browser tab; **Delete chat** deletes it at once, and it is deleted after 30 minutes without use. Advice may be closed when the host's daily limit is reached.
