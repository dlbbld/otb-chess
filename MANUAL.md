# Manual

OTB Chess is played by two people in a browser. One player creates a game and shares the game code; the other player opens the same website and joins with that code. You play as at a real board: you move the pieces by hand, you press the clock yourself, and an arbiter watches and makes the calls.

This manual goes through everything you see and do, in the order you meet it.

## What you need

A browser on a computer with a mouse or trackpad. Pieces are moved by dragging them with the mouse. The board has not been made for touch screens: dragging a piece with a finger on a phone or tablet is not expected to work.

## The start page

From top to bottom:

- **OTB Chess** and, under it in small grey type, the version of the application (for example `v0.5.1`).
- **Game in progress**, with the button **Return to game** - only if this browser has a running game that is not open in any tab. See *Coming back to a game*.
- **Create a Game**
- **Join a Game**
- **Advice** - only if the host has switched advice on.
- **Sounds**

### Create a Game

1. Choose the settings (below).
2. Click **Create Game**.
3. The game page opens. Share the game code shown there with the second player.
4. Wait until the second player joins.

**Play as** - White or Black. White is chosen at first.

**Time Control** - seven buttons: `3+0`, `3+2`, `5+0`, `5+3`, `15+0`, `15+10`, `30+0`. The first number is the minutes each player has for the whole game; the second is the seconds added to your time after every move you complete. `15+10` is chosen at first. The chosen button is highlighted.

Below the buttons are two fields, **Minutes** and **Increment (sec)**, for a time control of your own. A button fills in the two fields; changing a field takes the highlight off the buttons, and the fields count. The time must be at least 1 minute, otherwise you read *"Minimum time is 1 minute."*; the increment may be 0.

**Number of illegal moves causing game loss** - a list from 1 to 10 and **Unlimited**. It says which illegal move loses the game for a player. `2 (FIDE default)` is chosen at first: the second illegal move loses. With **Unlimited** no number of illegal moves loses the game; each one still gives the opponent two extra minutes.

**Continue clock without confirmation after restored position** - **Yes** or **No**. When a position had to be put back after a call of the arbiter, **Yes** (chosen at first) restarts the clock by itself after a short moment; with **No** both players click **Ready to continue** first.

**Starting position FEN** - leave it empty for the normal starting position, or enter a FEN to start from a position of your own. The side to move in the FEN plays first, and the player who creates the game is given that side, whatever was chosen under *Play as*. The FEN is checked when you click **Create Game**; if it is not valid the reason appears in red above the button and no game is created.

### Join a Game

1. Open the same OTB Chess page.
2. Type the game code into the field **Game Code**. It is the code shown on the first player's game page: 12 letters and digits.
3. Click **Join Game**, or press Enter.

The game starts when both players are connected. If the field is empty, its border turns red and nothing happens.

If joining fails, the game page says why and offers **Back to lobby**:

- *"This game code wasn't found. It may have expired, ended, or been entered incorrectly."*
- *"This game already has two players."*
- *"This game has already ended."*

### Playing both sides yourself

To try OTB Chess alone, open it twice, once for each player. Two tabs or two windows of the same browser are enough:

1. Create the game in the first tab and copy the code.
2. Open the start page in a second tab, enter the code, and select **Join Game**.

Each tab keeps its own side, also after a reload of the page. A private (incognito) window, a second browser, or a second device work as well, but are not needed.

While the game is open in a tab, the start page does not offer **Return to game** for it: there is nothing to return to. It offers it once the tab with the game is closed.

Both boards of a computer use the same loudspeaker. If the sounds are on in one of them, you hear the pieces and clock presses of both players from it. Two tabs of the same browser share the sound options, so with the sounds on each sound is played by both tabs.

### Sounds

At the bottom of the start page there are two options, both switched on at first:

- **Sound for a moved piece** — a sound when a piece is set down on a square of the board.
- **Sound for the clock press** — a sound when a clock lever is pressed down.

You hear your own pieces and clock presses and your opponent's. The options are yours alone: they are saved in your browser, apply to every game you create, join or return to, and do not change what your opponent hears. Set them before you open a game; there is no switch during the game. The volume is that of your device.

A browser plays sounds on a page only after you have clicked or touched that page. If your opponent moves before you have touched the game page, that first move can be silent. On a phone the same can happen after the screen was locked: touch the page once and the sounds are back.

## Waiting for your opponent

After **Create Game** you are on the game page, alone. The dark box beside the board - the arbiter's box - says *"Game created. Waiting for opponent..."* and shows:

- **Share this code:** followed by the game code, in yellow.
- **Copy code** - copies the code, so that you can paste it into a message to your opponent. The button reads *"Copied!"* for two seconds.
- **Abort game** - gives the game up and takes you back to the start page. This is only possible while nobody has joined.

The **Resign** button is not there yet: there is nobody to resign to. When your opponent joins, the code and these buttons disappear and the game starts.

## The game page at a glance

- **In the middle: the board.** Your own colour is at the bottom. The letters of the files stand small in the bottom row of squares, the numbers of the ranks in the left column.
- **Left and right of the board: two side areas** with dashed frames, labelled **White** and **Black**. They hold the pieces that are off the board. Your own are on the right, your opponent's on the left.
- **Under the board: the buttons**, in one line of icons in titled groups, with the version of the application at its end, and the advice below it. See *The buttons under the board*.
- **Beside the board, from top to bottom:**
  - the **arbiter's box**, dark, with the arbiter's message and sometimes a button;
  - below it, when there is something to show: the result of the game, a draw offer, the field for a claim, the pieces to request, the PGN;
  - the **clock**, red, at the middle of the board's height;
  - just under the clock, small, the time control of the game, for example `15+10 • Rapid`;
  - below it a pale **info window** that tells you what the arbiter has done about your *opponent*.

This column is on the right of the board when White is at the bottom of your screen, and on the left when Black is. That is the side of the player's right hand, where the clock stands at a real board.

## The start of the game

A banner **Game started** appears over the board for a few seconds. The arbiter's box says who joined and whose clock runs, for example *"Black joined. Your clock has been started."* or *"You joined the game. Opponent's clock has been started."* The clock of the player who has the first move runs at once.

During the game the arbiter's box tells you whose move it is: *"Your turn."* when your opponent's move has been accepted, and *"Move accepted. Opponent's turn."* after your own.

## Moving the pieces

Important differences from most online chess sites:

- The board does not check your move while you make it. You can put any piece anywhere.
- Touch-move matters.
- An illegal move can be made, and is then ruled on by the arbiter.
- The clock must be pressed by hand; only then is your move judged.
- Draw offers, draw claims, resignations, and clock presses are part of the procedure, not just shortcuts.

### When you can move

The pieces react only while you have the move in a running game. Before the game has started, in your opponent's time, and while the board waits for both players to click **Ready to continue**, nothing happens when you press on a piece.

### Moving a piece

Press the mouse button on the piece, drag it to its square, and release. There is no moving by clicking first the piece and then the square. Then press your clock.

**A click is a touch.** If you press on a piece of your own and release it on the same square, you have touched it, and the touch-move rule applies. There is no way to say "j'adoube" on this board: every contact counts.

Your opponent sees your hand: the piece you are holding moves on their board, half transparent, while you drag it. When you only click a piece, its square gets a blue frame on their board for about a second. You see the same of your opponent.

### Capturing

Either way is accepted:

- Drag your piece onto the opponent's piece and release. The captured piece goes to the side area by itself.
- Or take the opponent's piece off the board first (drag it off the board and release), then move your piece onto its square.

Then press your clock.

### Castling

1. Drag the **king** two squares to its castling square.
2. Drag the **rook** to the square the king crossed.
3. Press your clock.

Nothing is moved for you: you move both pieces. The king has to be moved first. If you move the rook first, it is not castling.

### Capturing en passant

Move your pawn diagonally to the empty square behind the opponent's pawn, and take that pawn off the board by dragging it off. The order does not matter. Then press your clock.

### Promoting a pawn

1. Move the pawn to the last rank.
2. Put the new piece on that square. You can drag the pawn off the board and then drag the new piece from your side area onto the square; or drag the new piece straight onto the pawn, which then goes to the side.
3. Press your clock.

A spare queen of each colour lies in the side areas from the start. For another piece - or if you want to see the choice - click **Request Piece** (the icon **+**): the panel **Select a piece:** opens beside the board with the six pieces of your colour. Click one, and it lies in your side area, ready to be dragged onto the board.

### Taking a piece off and putting it back

Drag a piece off the board and release it anywhere outside the 64 squares: it goes to the side area. Drag a piece from a side area onto a square to put it on the board; a piece standing on that square goes to the side.

### Touch-move comes first

You have to move the piece you touched first, if it can move - also after an illegal move was taken back. If you move another piece instead, the arbiter rules a touch-move violation, whether or not that move would have been legal, and asks for the touched piece. This is not counted as an illegal move. An illegal move with the touched piece itself is an illegal move. If you touch a piece of your opponent that can be captured, you have to capture it.

### Moves that end the game

A move that gives checkmate or stalemate, or brings about another automatic end of the game, ends the game as soon as it stands on the board. You need not press the clock.

## The clock

The clock is red, with two time displays one above the other and, beside them, a white lever in two halves, one beside each display.

- **Which is yours.** The lower display and the lower half of the lever belong to the colour at the bottom of your screen - normally yours. If you turn the board with **Flip Board**, yours are the upper ones. The clock has no labels.
- **Pressing.** After your move, click **your half** of the lever. Your move is judged at that moment, your time stops and your opponent's starts.
- **Whose time is running.** The half of the lever that is raised belongs to the player whose time runs. Before the start and during a pause both halves are grey.
- **PAUSE.** While the arbiter has stopped both clocks, the word **PAUSE** lies across the clock.
- **Little time.** With less than 30 seconds left, your time is shown in red.
- **The increment** of the time control is added to your time when your move is accepted.

**Pressing the clock without a move** is an illegal move (FIDE 7.5.3). The arbiter stops the clock, tells you so, and restarts the clock after a few seconds; with confirmation switched on, both players confirm that they are ready instead. A double click on the clock counts once. Once the clock runs again, the next press without a move is the next illegal move.

**Pressing your opponent's half** of the lever while their time is running is not allowed: the arbiter stops the clocks and admonishes you; the second time you are warned, and the third time you lose the game.

If your time runs out you lose the game - unless your opponent could not checkmate you by any series of legal moves, in which case it is a draw.

## The arbiter's messages

The arbiter speaks in the dark box above the clock.

- **Red and bold**: a call against you, for example an illegal move or a touch-move violation.
- **Yellow**: an instruction or a notice, for example that the position has been restored.
- **White**: the state of the game, for example *"Your turn."*

The pale **info window under the clock** is for what happens to your *opponent*: that the arbiter has made a call against them, that they have been warned, that they have asked the arbiter for advice. You need not do anything about it.

**Circles on the board** show what the arbiter's ruling is about, on both boards: green for what you have to play - the piece you have to move or capture, or the start and end square of a move you had already made when you changed the position again - and red for the start and end square of an illegal move.

### Putting the position back

After an illegal move, a touch-move violation or a similar call, the position has to be put back before the game goes on. The arbiter's message says so, and a button **Revert** appears in the arbiter's box: one click puts the position back for you. You may also put the pieces back by hand.

What follows depends on the setting of the game:

- **Without confirmation** (the usual case): you read *"Position restored. Restarting the clock shortly. Please be ready."*, and a moment later *"Clock restarted. Game continues."* The board does not react during that moment.
- **With confirmation**: you read *"Position restored. Are you ready to continue?"* with the button **Ready to continue**. The clock restarts when both players have clicked it. After your own click you read *"Waiting for your opponent..."* until your opponent has clicked too.

An illegal move gives your opponent two extra minutes and is counted. The message tells you which illegal move it was and which one will lose the game.

## The buttons under the board

The buttons show an icon and no text. Hold the mouse over a button to read its name. They stand in one line, in groups with a small title above each; the version of the application, for example `v0.5.1`, ends the line. Before the game has started and after it has ended, the buttons of **End** and **Claim draw** and **Request Piece** are greyed out; **Display PGN** and **Flip Board** can be used at any time. From left to right:

**End**

- **Offer Draw**: the icon **1/2**. See *Draws*.
- **Resign**: the icon of a **king lying on its side**. One click resigns the game at once; you are not asked to confirm.

**Claim draw**

- **Claim threefold repetition on the current position**: **3x** with a small chessboard.
- **Claim threefold repetition with a move**: **3x** with an arrow.
- **Claim the 50-move rule on the current position**: **50** with a small chessboard.
- **Claim the 50-move rule with a move**: **50** with an arrow.

**Other**

- **Request Piece**: the icon **+**. Gives you a piece that is not on the board, for a promotion.
- **Display PGN**: the icon **PGN**. Shows the moves of the game as text.
- **Flip Board**: the icon of **two arrows pointing apart**. Turns the board round on your screen only. The clock and the side areas change sides with it, and your half of the clock is then the upper one.

**Advice**, on its own line below (only if the host has switched advice on)

- **Request arbiter advice**: a chessboard with a question mark.
- **Request app advice**: a window with a question mark.

## Draws

### Offering a draw

Make your move on the board, click **Offer Draw**, then press your clock. You read *"Draw offer sent."*

An offer made at another moment - in your opponent's time, or before you have made your move - still counts as an offer the first time, and the arbiter tells you how it should be done. A second such offer on the same move is not considered and you are warned; a third one on the same move loses the game. Repeating an offer is treated in the same way: first a remark, then a warning, then the loss of the game. Before both players have made a move, a draw cannot be agreed and an offer is not valid.

### Answering a draw offer

When your opponent offers a draw, the offer appears under the arbiter's box - *"Your opponent offers a draw."* - with two buttons, **Accept** and **Reject**. If you touch a piece instead, you have declined: an offer made at the right time can then no longer be accepted, although the two buttons stay on the screen until your move is completed.

### Claiming a draw

A draw by threefold repetition or by the 50-move rule has to be claimed; the board does not give it by itself. Claim with one of the four buttons of the second row:

- **On the current position** - if the position on the board already fulfils the rule. One click makes the claim.
- **With a move** - if the move you are about to play will fulfil it. A field opens beside the board, labelled **Threefold move:** or **50-move rule move:**. Type the move in chess notation, for example `Nf3`, and click **Submit** or press Enter. **Do not play the move on the board first.**

What to know before you claim:

- You can claim only while you have the move, and only **before you touch a piece** on that move.
- You have **one claim per move**. **Cancel** in the field for the move takes the claim back but uses it up.
- A claim that is examined and found wrong gives your opponent two extra minutes, and it counts as a draw offer that your opponent may accept. After a wrong claim with a move you have to play the move you named.
- A claim at the wrong moment - without the move, after touching a piece, or a second one on the same move - is not considered. The arbiter says so the first time, warns you the next time, and after that you lose the game.

Fivefold repetition and 75 moves without a capture or a pawn move end the game by themselves, without a claim.

## The PGN

**Display PGN** opens a panel beside the board with the moves of the game as text. You can select the text and copy it. Close the panel with **Close** or with another click on the PGN button. It works before, during and after the game.

## The end of the game

The result appears under the arbiter's box: the score - `1-0`, `0-1`, or `½-½` for a draw - and the reason. The pieces can no longer be moved. Two buttons stand under the result:

- **Rematch** - offers your opponent another game with the same settings and the colours swapped. Your button then reads *"Rematch offered"*. If your opponent has offered one, your **Rematch** button blinks: click it to accept. There is no button to decline; leave it. When both have clicked, a banner **Rematch started** appears and the new game begins. If your opponent has left, the button reads *"Rematch unavailable"*.
- **New Game** - takes you back to the start page.

## Connection and coming back

- **Your own connection is lost**: the arbiter's box says *"Connection lost — reconnecting…"* and then *"Reconnected."* You need not do anything. The game, the position and the clocks are kept on the server.
- **You reload the page**: you are back in your game, on your side.
- **You closed the tab or the browser**: open the start page. If the game is still running, **Game in progress** stands at the top with the button **Return to game**.
- **Your opponent's connection is lost**: after a few seconds you read *"Your opponent has disconnected. The game will be ended in …s."* with a countdown, and a button **Claim victory**. If your opponent comes back in time you read *"Your opponent has reconnected."* and the game goes on. If not, the game ends when the countdown reaches zero, or at once if you click **Claim victory**: you win - or it is a draw, if you could not checkmate by any series of legal moves.
- **The same game opened in a second window**: the older window stops and says *"This game is now open in another window."* Go on playing in the new one.
- **A game that is gone**: *"This game is no longer available — it may have ended or expired."*, with **Back to lobby**. A game nobody joined is given up after a while, and a finished game is kept for a limited time.
- **A finished game opened again**: you see the final position and the result, with **Back to lobby**. The gameplay buttons are switched off there. If advice is enabled, you can still ask both advisers. The arbiter can explain the finished game.

## Advice

If the host has switched advice on, two advisers can be asked, each by its own icon - on the start page in the section **Advice**, in a game in the group **Advice** under the other buttons:

- **Arbiter advice** (a chessboard with a question mark): the rules of chess and the arbiter's calls in your game. The arbiter gives no advice on how to play - no moves, openings or strategy - also not before or after a game.
- **App advice** (a window with a question mark): how to use this application.

Advice is requested first, as you would raise your hand at a board: click the icon. A chat panel opens - in a game below the buttons, as wide as the board, inside the section **Advice** on the start page - with a text box. Each adviser answers only its own subject, and each has its own conversation.

**The chat panel.** Write your question and press Enter, or click **Send**. Shift and Enter together start a new line. A question may have up to 1000 characters. While the answer is on its way you read *"Waiting for the answer…"*. **Close** closes the panel; to ask again, request advice again. **Delete chat** deletes the conversation shown. A yellow line in the panel is a notice from the application, for example why you cannot ask at the moment. One browser tab can ask a limited number of questions in all.

**The arbiter in a game** can be asked by either player, in your own time and in your opponent's. The clocks are not stopped: they run on while you ask and read, and a flag can fall meanwhile. While the clocks run, the conversation is private - your opponent sees nothing of it, not even that you asked. Once requested, the text box stays open for the rest of the game, also when you press your clock, and what you have typed stays until you send it. Before and after the game the arbiter can be asked at any time. App advice can always be asked.

**When the arbiter has stopped the clocks for a call** - for example after a touch-move violation, until the position is restored - both players are at the board with the arbiter. Either of you can ask, about this call only: the arbiter explains it and declines other questions until play resumes. What you ask in this pause and what the arbiter answers is shown to your opponent, in their own chat panel, and you see what your opponent asks and is told, marked *"Black asked the arbiter"* and *"The arbiter to Black"* (or White). Your panel opens by itself to show it. As soon as a clock runs again, your questions are private again.

**The arbiter explains, it does not advise on the game.** It explains a rule but does not apply it to your position - it tells you how castling works, not whether you may castle now - and it never says what to play or who stands better.

**Explain the call.** When the arbiter has made a call against you - for example a touch-move violation - the button **Explain the call** appears below the arbiter's message. One click asks the arbiter to explain that call in more detail, at once - also in your opponent's time, and during the pause the call caused, where your opponent sees the explanation too. The button stays until you have completed your move.

**Offensive language** towards the arbiter or about your opponent is penalised by the arbiter: a notice, then a warning, then the loss of the game; a gross insult loses the game at once.

**Your data.** The questions are answered by an AI model (Claude, by Anthropic): what you write, and for the arbiter the record of your game, is sent there for the answer, without your address or other data about you. Do not enter personal data. The chat is kept only in the memory of the server, for your browser tab; **Delete chat** deletes it at once, and it is deleted after 30 minutes without use. Advice may be closed if the host has set a daily limit and it is reached.

## Things that may look odd

- **A greyed-out button** cannot be used at the moment - before the game has started, or after it has ended.
- **Nothing happens when you press on a piece**: it is not your move, the game has not started or has ended, or the board is waiting for **Ready to continue**.
- **The first move was silent**: the browser plays sounds only after you have clicked on the page once.
- **A bar "Developer log" at the bottom of the page** appears only if something went wrong inside the application. It holds technical details for the developer; you can ignore or hide it. The arbiter's box then says that the arbiter lost his concentration for a moment: try again.
- **A queen in the side area from the start**: the spare queen for a promotion, as at a real board.
