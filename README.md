# Tic-Tac-Toe Network Game (Java)

A multiplayer Tic-Tac-Toe game with a **client-server architecture**, written in **Java** with a **Swing** graphical interface. Built for the Network Programming module.

Players connect to the server and wait in a **queue**. The server pairs the first two waiting players and starts a game between them, with every game running in its own thread.

## Features

**Server**
- Configurable port and a live status bar (IP, port, games played, players waiting).
- **Automatic matchmaking:** players wait in a queue and the first two are paired.
- **One thread per game session**, so several games run at the same time.
- The server is the authority for the game: it validates every move, rejects invalid ones, and detects wins and draws.
- A watchdog thread removes disconnected players from the queue.
- Monitoring window with an event log, an active games table, a live board preview, an admin **Force End Game** button, and a game history that can be exported to **JSON or TXT**.

**Client**
- Connection screen (server IP and port) with error messages.
- 3x3 interactive grid, disabled when it is not your turn.
- Status messages, score tracking, and winning cells highlighted in green.
- In-game **chat** with your opponent.
- **Rematch** negotiation after each game, and a clear message if the opponent disconnects.

**Networking**
- TCP sockets (`Socket` / `ServerSocket`).
- Messages are serialized `GameMessage` objects sent over `ObjectOutputStream` / `ObjectInputStream`.
- All UI updates go through `SwingUtilities.invokeLater()`.

## Run it

Requires a JDK (Java 11 or newer).

```bash
# 1. Compile (both files together, they share the GameMessage class)
javac TicTacToeServer.java TicTacToeClient.java

# 2. Start the server, choose a port (default 5000), click "Start Server"
java TicTacToeServer

# 3. Start two clients (in two terminals), enter the server IP and port, click "Connect & Find Game"
java TicTacToeClient
java TicTacToeClient
```

Use `localhost` as the IP if the server and clients run on the same computer. On a local network, use the IP address shown in the server's status bar.

## Files

| File | Content |
|------|---------|
| `TicTacToeServer.java` | Server window, matchmaking queue, `GameSession` (game logic), `ClientHandler`, `GameMessage` and `GameRecord` classes |
| `TicTacToeClient.java` | Client window (connection screen, game board, chat) |

## Author

**Aymene Djelata**, telecommunications and IP networks engineering student at ENSTTIC, Oran.
[LinkedIn](https://linkedin.com/in/aymene-djelata)
