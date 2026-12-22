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

**Free placement of the pieces**

Switched on at first. A piece then stays exactly where you let go of it, as on a board on the table, and the game has a **J'adoube** button. See *Free placement of the pieces* below. Switched off, every piece is centred on its square and there is no J'adoube.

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

**Circles on the board** show what the arbiter's ruling is about, on both boards: green for what you have to play - the piece you have to move or capture, or the start and end square of a move you had already made when you changed the position again - red for the start and end square of an illegal move, and blue for the squares on which you have to place a piece that you let go across a border.

## Free placement of the pieces

With this option a piece is not centred for you. It stays where you let go of it, and your opponent sees it exactly there.

**Inside the square, over the line, or between squares.** Each piece stands on a foot: a circle around its middle, a little less than half a square wide.

- **Inside the square**: the foot lies inside one square. All is well, also when the piece does not stand in the middle.
- **Over the line**: the foot reaches a little over a border, by no more than a quarter of its width. The piece is still on its square and your move is made, but you have to place the piece inside the square before the turn passes.
- **Between squares**: the foot reaches farther over a border. The piece is on no square, and your move is not made.

**The border of the board.** The board has a border, and a piece can stand partly on it: up to half of its foot. Further out the piece is off the board and goes to the side, like a piece you take off.

**Letting go between squares binds you.** If you let go of your piece between two squares, you may then only place it on one of them. Example: you let go of the rook from a1 between d1 and e1; you can play Rd1 or Re1, but no longer Rb1. If neither square is a legal move, or one of them is the square the piece came from, you are bound to nothing; the piece is touched, as always.

**At the clock press** the arbiter looks at how the pieces stand:

- **A piece lies between squares**: the arbiter stops the clock and says so, for example *"It is not clear on which square your rook is. Place it on d1 or on e1, and place your pieces more carefully."* The squares are circled in blue. The arbiter names every free square the piece lies on and does **not** say which of them is a legal move: if you choose one that is not, it is an illegal move. If you owe the capture of a piece you touched, he names only its square. The clock restarts after a few seconds; you place the piece on your own time and press again. Every such clock press counts: the second brings a warning, the third loses the game.
- **A bound piece stands on another square**: the arbiter names the squares it has to go to. This does not count.
- **Your move is fine, but a piece is over a line**: *"Your pawn is on e4. Place it inside the square."* The move stands, but your clock keeps running after the short pause: place the piece inside its square - it need not be in the middle - and press again. For this you need no J'adoube, also if it takes you more than one try; only leave the piece on its square. Each such clock press counts, on a ladder of five: the third says that the next time brings a warning, the fourth is the warning, the fifth loses the game.

**Capturing.** Place your piece on the square of the piece you capture; that piece then goes to the side. If you prefer to take the opponent's piece off first, take it all the way off the board. Set down between squares it is still on the board, and the arbiter tells you so at once.

**Do not knock pieces off.** Two pieces never stand on each other's foot. If you set a piece down over the foot of another piece without standing on its square, that piece is knocked off: it goes to the side, and the arbiter says at once *"You knocked your pawn off d3. Put it back on d3."* It is not captured; take it from the side and put it back. If you press the clock without having put it back, the arbiter says it again. Every call counts, for a new accident as well as for a piece that is still not back: the third says that the next time brings a warning, the fourth is the warning, the fifth loses the game. Pieces that stand inside their squares can never knock each other off.

**After a Revert** only the pieces that are put back stand in the middle of their square. The others stay where they were.

## J'adoube

Only with free placement. Without J'adoube, a piece you pick up is touched and has to be moved or captured.

- **To adjust a piece**, select **J'adoube** in your own time. Both players read *"White: J'adoube."* Then pick up the piece - your own or one of your opponent's - and set it down again on its square. It is not touched.
- **One J'adoube, one piece.** For the next piece select J'adoube again.
- **The piece stays on its square.** If you let go of it anywhere else, it is put back where it was, without penalty. You cannot make a move this way, and you cannot adjust a piece that lies between squares.
- **J'adoube is for placing a piece better.** If you set the piece down farther from the middle of its square than it was, or onto the foot of another piece, it is put back as well.
- **Say it first.** J'adoube counts for a piece you pick up afterwards. If you already hold the piece, it is too late: the piece is touched.
- **Only in your own time.** In your opponent's time the arbiter says *"You can only adjust pieces in your own time."* The second time comes with a warning, the third time loses the game.
- **Only while your clock is running.** While the game is paused nobody can adjust; the arbiter says *"The game is paused. You can only adjust pieces while your clock is running."*
- **Not after your move without saying it.** Once you have made your move and only the clock press is left, you may not handle a piece without J'adoube - the piece you moved, another one of yours or one of your opponent's. The arbiter says so at once, and the game is paused for a moment:
  - picking a piece up, adjusting it or moving it around on its square: *"You cannot touch pieces without saying J'adoube."*, *"You cannot adjust pieces without saying J'adoube."* or *"Do not move your pieces around."* A ladder of five, as above.
  - leaving a piece worse placed than it was, or pushing it off its square: *"You may not displace pieces."* A piece pushed off its square has to be put back. This is unsporting: the second time comes with a warning, the third time loses the game.
