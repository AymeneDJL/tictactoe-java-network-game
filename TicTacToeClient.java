import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;

// ═══════════════════════════════════════════════════════════════
//  TicTacToeClient
//  EF-C01: IP/Port connection screen + status/error display
//  EF-C02: 3x3 interactive grid, disabled when not our turn
//  EF-C03: all UI updates via SwingUtilities.invokeLater()
//  EF-C04: contextual status messages
//  EF-C05: winning cells highlighted in green (souhaitée)
//  EF-S04: uses ObjectOutputStream / ObjectInputStream
// ═══════════════════════════════════════════════════════════════
public class TicTacToeClient extends JFrame {

    // ── UI panels (swapped via CardLayout) ──
    private static final String PANEL_CONNECT = "connect";
    private static final String PANEL_GAME    = "game";
    private final CardLayout  cardLayout  = new CardLayout();
    private final JPanel      mainPanel   = new JPanel(cardLayout);

    // ── Connection panel (EF-C01) ──
    private JTextField ipField;
    private JTextField portField;
    private JLabel     connStatusLabel;

    // ── Game panel ──
    private final JButton[] cells      = new JButton[9];
    private final JLabel    statusLabel;
    private final JLabel    roleLabel;
    private final JLabel    scoreLabel;
    private final JButton   findGameBtn;

    // ── Network ──
    private Socket             socket;
    private ObjectOutputStream out;

    // ── Game state ──
    private char    myRole = ' ';
    private boolean myTurn = false;
    private boolean inGame = false;

    // ── EF-C06: Chat ──
    private JTextArea chatArea;
    private JTextField chatInput;

    // ─────────────────────────────────────────────
    //  Build the window
    // ─────────────────────────────────────────────
    public TicTacToeClient() {
        setTitle("Tic Tac Toe");
        setSize(420, 560);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout());
        getContentPane().setBackground(new Color(30, 30, 30));

        // Clean shutdown on window close
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                closeConnection();
                dispose();
                System.exit(0);
            }
        });

        // ═══════════════════════════════════════
        //  Panel 1 — Connection Screen (EF-C01)
        // ═══════════════════════════════════════
        JPanel connectPanel = new JPanel();
        connectPanel.setLayout(new BoxLayout(connectPanel, BoxLayout.Y_AXIS));
        connectPanel.setBackground(new Color(40, 50, 65));
        connectPanel.setBorder(BorderFactory.createEmptyBorder(40, 50, 40, 50));

        JLabel titleLabel = new JLabel("Tic Tac Toe");
        titleLabel.setFont(new Font("Arial", Font.BOLD, 28));
        titleLabel.setForeground(Color.WHITE);
        titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitleLabel = new JLabel("Network Game");
        subtitleLabel.setFont(new Font("Arial", Font.PLAIN, 14));
        subtitleLabel.setForeground(new Color(160, 180, 210));
        subtitleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        // IP field
        JLabel ipLabel = makeFieldLabel("Server IP Address:");
        ipField = makeTextField("localhost");

        // Port field
        JLabel portLbl = makeFieldLabel("Port:");
        portField = makeTextField("5000");

        // Connect button
        JButton connectBtn = new JButton("Connect & Find Game");
        connectBtn.setFont(new Font("Arial", Font.BOLD, 15));
        connectBtn.setBackground(new Color(60, 130, 200));
        connectBtn.setForeground(Color.WHITE);
        connectBtn.setFocusPainted(false);
        connectBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        connectBtn.setMaximumSize(new Dimension(280, 44));
        connectBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        connectBtn.setBorder(BorderFactory.createEmptyBorder(10, 20, 10, 20));
        connectBtn.addActionListener(e -> attemptConnect(connectBtn));

        // Allow pressing Enter in port field to connect
        portField.addActionListener(e -> attemptConnect(connectBtn));
        ipField.addActionListener(e -> portField.requestFocus());

        // Status/error label (EF-C01: indicator for errors)
        connStatusLabel = new JLabel(" ", SwingConstants.CENTER);
        connStatusLabel.setFont(new Font("Arial", Font.PLAIN, 12));
        connStatusLabel.setForeground(new Color(255, 100, 100));
        connStatusLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        connectPanel.add(titleLabel);
        connectPanel.add(Box.createVerticalStrut(4));
        connectPanel.add(subtitleLabel);
        connectPanel.add(Box.createVerticalStrut(30));
        connectPanel.add(ipLabel);
        connectPanel.add(Box.createVerticalStrut(4));
        connectPanel.add(ipField);
        connectPanel.add(Box.createVerticalStrut(14));
        connectPanel.add(portLbl);
        connectPanel.add(Box.createVerticalStrut(4));
        connectPanel.add(portField);
        connectPanel.add(Box.createVerticalStrut(22));
        connectPanel.add(connectBtn);
        connectPanel.add(Box.createVerticalStrut(12));
        connectPanel.add(connStatusLabel);

        // ═══════════════════════════════════════
        //  Panel 2 — Game Screen
        // ═══════════════════════════════════════
        JPanel gamePanel = new JPanel(new BorderLayout(0, 0));
        gamePanel.setBackground(new Color(240, 240, 245));

        // ── Top info bar ──
        JPanel topPanel = new JPanel(new GridLayout(3, 1));
        topPanel.setBackground(new Color(50, 60, 80));
        topPanel.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));

        statusLabel = new JLabel("Connecting...", SwingConstants.CENTER);
        statusLabel.setFont(new Font("Arial", Font.BOLD, 14));
        statusLabel.setForeground(Color.WHITE);

        roleLabel = new JLabel(" ", SwingConstants.CENTER);
        roleLabel.setFont(new Font("Arial", Font.BOLD, 13));
        roleLabel.setForeground(new Color(180, 220, 255));

        scoreLabel = new JLabel(" ", SwingConstants.CENTER);
        scoreLabel.setFont(new Font("Arial", Font.BOLD, 13));
        scoreLabel.setForeground(new Color(255, 215, 0));

        topPanel.add(statusLabel);
        topPanel.add(roleLabel);
        topPanel.add(scoreLabel);

        // ── Board (EF-C02: 3x3 interactive grid) ──
        JPanel boardPanel = new JPanel(new GridLayout(3, 3, 6, 6));
        boardPanel.setBackground(new Color(50, 60, 80));
        boardPanel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        for (int i = 0; i < 9; i++) {
            final int idx = i;
            cells[i] = new JButton("");
            cells[i].setFont(new Font("Arial", Font.BOLD, 52));
            cells[i].setBackground(Color.WHITE);
            cells[i].setFocusPainted(false);
            cells[i].setBorder(BorderFactory.createLineBorder(new Color(200, 200, 210), 1));
            cells[i].setEnabled(false);
            cells[i].setOpaque(true);
            cells[i].setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            cells[i].addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    if (cells[idx].isEnabled() && cells[idx].getText().isEmpty())
                        cells[idx].setBackground(new Color(220, 240, 255));
                }
                public void mouseExited(MouseEvent e) {
                    if (cells[idx].getText().isEmpty())
                        cells[idx].setBackground(Color.WHITE);
                }
            });
            // EF-C02: send Move object on click
            cells[i].addActionListener(e -> makeMove(idx));
            boardPanel.add(cells[i]);
        }

        // ── EF-C06: Chat panel ──
        JPanel chatPanel = new JPanel(new BorderLayout(4, 0));
        chatPanel.setBackground(new Color(240, 240, 245));
        chatPanel.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(180, 180, 200)), "Chat",
                javax.swing.border.TitledBorder.LEFT,
                javax.swing.border.TitledBorder.TOP,
                new Font("Arial", Font.BOLD, 11), new Color(80, 80, 100)));

        chatArea = new JTextArea(4, 1);
        chatArea.setEditable(false);
        chatArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
        chatArea.setBackground(new Color(250, 250, 255));
        chatArea.setForeground(new Color(40, 40, 80));
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);
        JScrollPane chatScroll = new JScrollPane(chatArea);
        chatScroll.setBorder(BorderFactory.createEmptyBorder());

        chatInput = new JTextField();
        chatInput.setFont(new Font("Arial", Font.PLAIN, 12));
        chatInput.setBackground(new Color(60, 70, 90));
        chatInput.setForeground(Color.WHITE);
        chatInput.setCaretColor(Color.WHITE);
        chatInput.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(100, 120, 160)),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        chatInput.setEnabled(false);
        chatInput.addActionListener(e -> sendChat());

        JButton sendBtn = new JButton("Send");
        sendBtn.setFont(new Font("Arial", Font.BOLD, 12));
        sendBtn.setBackground(new Color(60, 130, 200));
        sendBtn.setForeground(Color.WHITE);
        sendBtn.setFocusPainted(false);
        sendBtn.setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
        sendBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sendBtn.addActionListener(e -> sendChat());

        JPanel chatInputRow = new JPanel(new BorderLayout(4, 0));
        chatInputRow.setBackground(new Color(240, 240, 245));
        chatInputRow.add(chatInput, BorderLayout.CENTER);
        chatInputRow.add(sendBtn, BorderLayout.EAST);

        chatPanel.add(chatScroll, BorderLayout.CENTER);
        chatPanel.add(chatInputRow, BorderLayout.SOUTH);

        // ── Bottom button ──
        findGameBtn = new JButton("[ Find Game ]");
        findGameBtn.setFont(new Font("Arial", Font.BOLD, 15));
        findGameBtn.setBackground(new Color(60, 130, 200));
        findGameBtn.setForeground(Color.WHITE);
        findGameBtn.setFocusPainted(false);
        findGameBtn.setBorder(BorderFactory.createEmptyBorder(12, 22, 12, 22));
        findGameBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        findGameBtn.setEnabled(false);
        findGameBtn.addActionListener(e -> findGame());

        JPanel bottomPanel = new JPanel();
        bottomPanel.setBackground(new Color(240, 240, 245));
        bottomPanel.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        bottomPanel.add(findGameBtn);

        JPanel southArea = new JPanel(new BorderLayout(0, 0));
        southArea.setBackground(new Color(240, 240, 245));
        southArea.add(chatPanel, BorderLayout.CENTER);
        southArea.add(bottomPanel, BorderLayout.SOUTH);

        gamePanel.add(topPanel,    BorderLayout.NORTH);
        gamePanel.add(boardPanel,  BorderLayout.CENTER);
        gamePanel.add(southArea,   BorderLayout.SOUTH);

        // ── Assemble card layout ──
        mainPanel.add(connectPanel, PANEL_CONNECT);
        mainPanel.add(gamePanel,    PANEL_GAME);
        add(mainPanel, BorderLayout.CENTER);

        cardLayout.show(mainPanel, PANEL_CONNECT);
        setVisible(true);
    }

    // ─────────────────────────────────────────────
    //  Connection panel helpers
    // ─────────────────────────────────────────────
    private JLabel makeFieldLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(new Font("Arial", Font.BOLD, 13));
        l.setForeground(new Color(200, 210, 225));
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        return l;
    }

    private JTextField makeTextField(String defaultVal) {
        JTextField f = new JTextField(defaultVal);
        f.setFont(new Font("Arial", Font.PLAIN, 14));
        f.setBackground(new Color(60, 70, 90));
        f.setForeground(Color.WHITE);
        f.setCaretColor(Color.WHITE);
        f.setMaximumSize(new Dimension(280, 36));
        f.setAlignmentX(Component.CENTER_ALIGNMENT);
        f.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(100, 120, 160)),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        return f;
    }

    // ─────────────────────────────────────────────
    //  Attempt to connect to server (EF-C01)
    // ─────────────────────────────────────────────
    private void attemptConnect(JButton btn) {
        String host = ipField.getText().trim();
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            connStatusLabel.setText("Invalid port number.");
            return;
        }
        if (host.isEmpty()) {
            connStatusLabel.setText("Please enter a server IP address.");
            return;
        }

        btn.setEnabled(false);
        btn.setText("Connecting...");
        connStatusLabel.setText("Connecting to " + host + ":" + port + "...");
        connStatusLabel.setForeground(new Color(180, 220, 255));

        final int finalPort = port;
        new Thread(() -> {
            try {
                socket = new Socket(host, finalPort);
                // EF-S04: ObjectOutputStream first, then flush, then ObjectInputStream
                out = new ObjectOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                out.flush();
                ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(socket.getInputStream()));

                // Switch to game panel on success
                SwingUtilities.invokeLater(() -> {
                    setStatus("Connected! Waiting for opponent...");
                    cardLayout.show(mainPanel, PANEL_GAME);
                });

                // EF-C03: message loop — all UI calls inside invokeLater
                GameMessage msg;
                while ((msg = (GameMessage) in.readObject()) != null) {
                    handleMessage(msg);
                }

            } catch (IOException | ClassNotFoundException e) {
                SwingUtilities.invokeLater(() -> {
                    connStatusLabel.setText("Could not connect: " + e.getMessage());
                    connStatusLabel.setForeground(new Color(255, 100, 100));
                    btn.setEnabled(true);
                    btn.setText("Connect & Find Game");
                });
            } finally {
                inGame = false;
                SwingUtilities.invokeLater(() -> {
                    findGameBtn.setEnabled(true);
                    findGameBtn.setText("[ Back to Lobby ]");
                    disableAllCells();
                });
            }
        }, "client-listener").start();
    }

    // ─────────────────────────────────────────────
    //  Find/re-join a game from game panel
    // ─────────────────────────────────────────────
    private void findGame() {
        // Go back to connection screen to find a new game
        closeConnection();
        resetGamePanel();
        cardLayout.show(mainPanel, PANEL_CONNECT);
        SwingUtilities.invokeLater(() -> connStatusLabel.setText(" "));
    }

    // ─────────────────────────────────────────────
    //  Handle all incoming messages (EF-C03, EF-C04)
    // ─────────────────────────────────────────────
    private void handleMessage(GameMessage msg) {
        switch (msg.type) {

            case GameMessage.WAIT:
                // EF-C04: waiting status
                setStatus("Waiting for an opponent...");
                break;

            case GameMessage.ROLE:
                myRole = msg.symbol.charAt(0);
                inGame = true;
                String roleText = "You are " + msg.symbol
                        + " (" + (myRole == 'X' ? "you go first" : "opponent goes first") + ")"
                        + (msg.label != null ? "  -  " + msg.label : "");
                SwingUtilities.invokeLater(() -> {
                    roleLabel.setText(roleText);
                    findGameBtn.setEnabled(false);
                    findGameBtn.setText("Playing...");
                });
                setStatus("Game found! Get ready...");
                SwingUtilities.invokeLater(() -> {
                    if (chatInput != null) {
                        chatInput.setEnabled(true);
                        chatArea.setText("");
                    }
                });
                break;

            case GameMessage.BOARD:
                // EF-C03: update UI via invokeLater
                updateBoard(msg.board, msg.turn, msg.status);
                break;

            case GameMessage.SCORE:
                int mine = msg.myScore != null ? msg.myScore : 0;
                int opp  = msg.oppScore != null ? msg.oppScore : 0;
                SwingUtilities.invokeLater(() ->
                    scoreLabel.setText("Score - You: " + mine + "  |  Opponent: " + opp)
                );
                break;

            case GameMessage.ERROR:
                // EF-C04: show error from server (invalid move, etc.)
                setStatus("Error: " + msg.errorMsg + " - try again.");
                SwingUtilities.invokeLater(() -> {
                    // Re-enable cells so player can retry
                    myTurn = true;
                    for (int i = 0; i < 9; i++)
                        if (cells[i].getText().isEmpty()) cells[i].setEnabled(true);
                });
                break;

            case GameMessage.CHAT:
                // EF-C06: incoming chat message
                appendChat(msg.errorMsg != null ? msg.errorMsg : "");
                break;

            case GameMessage.DISCONNECTED:
                // EF-S05: opponent disconnected — clear notification
                inGame = false;
                myTurn = false;
                SwingUtilities.invokeLater(() -> {
                    disableAllCells();
                    if (chatInput != null) chatInput.setEnabled(false);
                    findGameBtn.setEnabled(true);
                    findGameBtn.setText("[ Find New Game ]");
                    JOptionPane.showMessageDialog(TicTacToeClient.this,
                            "Your opponent disconnected.\nThe game has been cancelled.",
                            "Opponent Left", JOptionPane.INFORMATION_MESSAGE);
                });
                setStatus("Opponent disconnected. Game cancelled.");
                break;

            case GameMessage.REMATCH_OFFER:
                SwingUtilities.invokeLater(this::showRematchDialog);
                break;

            case GameMessage.REMATCH_START:
                inGame = true;
                myTurn = false;
                SwingUtilities.invokeLater(() -> {
                    for (JButton cell : cells) {
                        cell.setText("");
                        cell.setBackground(Color.WHITE);
                        cell.setBorder(BorderFactory.createLineBorder(new Color(200, 200, 210), 1));
                        cell.setEnabled(false);
                    }
                    roleLabel.setText(" ");
                    scoreLabel.setText(" ");
                    findGameBtn.setEnabled(false);
                    findGameBtn.setText("Playing...");
                    statusLabel.setText("Rematch! Get ready...");
                });
                break;

            case GameMessage.REMATCH_DECLINED:
                setStatus("Rematch declined.");
                SwingUtilities.invokeLater(() -> {
                    findGameBtn.setEnabled(true);
                    findGameBtn.setText("[ Find New Game ]");
                });
                break;
        }
    }

    // ─────────────────────────────────────────────
    //  Redraw board + determine whose turn it is
    //  EF-C02: disable cells when not our turn
    //  EF-C03: runs inside invokeLater
    //  EF-C05: highlight winning cells in green
    // ─────────────────────────────────────────────
    private void updateBoard(String boardStr, String currentTurn, String status) {
        myTurn = status.equals("PLAYING") && currentTurn.charAt(0) == myRole;

        SwingUtilities.invokeLater(() -> {
            // Draw each cell
            for (int i = 0; i < 9; i++) {
                char c = boardStr.charAt(i);
                if (c == 'X') {
                    cells[i].setText("X");
                    cells[i].setForeground(new Color(210, 50, 50));
                    cells[i].setBackground(Color.WHITE);
                    cells[i].setEnabled(false);
                } else if (c == 'O') {
                    cells[i].setText("O");
                    cells[i].setForeground(new Color(40, 100, 210));
                    cells[i].setBackground(Color.WHITE);
                    cells[i].setEnabled(false);
                } else {
                    cells[i].setText("");
                    cells[i].setBackground(Color.WHITE);
                    // EF-C02: only enable empty cells when it's our turn
                    cells[i].setEnabled(myTurn);
                }
            }

            // EF-C05: highlight winning line in green
            if (status.startsWith("WIN_")) {
                char winner = status.charAt(4);
                int[] winLine = findWinLine(boardStr, winner);
                if (winLine != null) {
                    Color highlight = new Color(80, 200, 120);
                    for (int idx : winLine) {
                        cells[idx].setBackground(highlight);
                        cells[idx].setForeground(Color.WHITE);
                    }
                }
            }

            // EF-C04: contextual status messages
            switch (status) {
                case "PLAYING":
                    setStatus(myTurn ? "Your turn! (" + myRole + ")"
                                     : "Opponent's turn (" + currentTurn + ")...");
                    break;
                case "DRAW":
                    setStatus("It's a draw!");
                    endGame();
                    break;
                case "LEFT":
                    setStatus("Opponent disconnected.");
                    endGame();
                    break;
                default:   // WIN_X or WIN_O
                    char winner = status.charAt(4);
                    setStatus(winner == myRole ? "You WIN!" : "You lose. Better luck next time.");
                    endGame();
                    break;
            }
        });
    }

    // ─────────────────────────────────────────────
    //  Find the winning line for EF-C05 highlight
    // ─────────────────────────────────────────────
    private static final int[][] WIN_LINES = {
        {0,1,2},{3,4,5},{6,7,8},
        {0,3,6},{1,4,7},{2,5,8},
        {0,4,8},{2,4,6}
    };

    private int[] findWinLine(String board, char symbol) {
        for (int[] line : WIN_LINES) {
            if (board.charAt(line[0]) == symbol
             && board.charAt(line[1]) == symbol
             && board.charAt(line[2]) == symbol)
                return line;
        }
        return null;
    }

    // ─────────────────────────────────────────────
    //  EF-C06: Send chat message
    // ─────────────────────────────────────────────
    private void sendChat() {
        if (out == null || chatInput == null) return;
        String text = chatInput.getText().trim();
        if (text.isEmpty()) return;
        sendMessage(GameMessage.chat(text));
        appendChat("[You] " + text);
        chatInput.setText("");
    }

    private void appendChat(String msg) {
        SwingUtilities.invokeLater(() -> {
            chatArea.append(msg + "\n");
            chatArea.setCaretPosition(chatArea.getDocument().getLength());
        });
    }

    // ─────────────────────────────────────────────
    //  Send move to server (EF-C02, EF-S04)
    // ─────────────────────────────────────────────
    private void makeMove(int pos) {
        if (!myTurn || !inGame || out == null) return;
        myTurn = false;
        disableAllCells();
        sendMessage(GameMessage.move(pos));
    }

    // ─────────────────────────────────────────────
    //  Game over — wait for rematch offer
    // ─────────────────────────────────────────────
    private void endGame() {
        inGame = false;
        myTurn = false;
        disableAllCells();
        findGameBtn.setEnabled(false);
        findGameBtn.setText("Waiting...");
        // Keep chat enabled so players can still talk after game ends
    }

    // ─────────────────────────────────────────────
    //  Rematch dialog
    // ─────────────────────────────────────────────
    private void showRematchDialog() {
        int choice = JOptionPane.showConfirmDialog(
                this, "Game over! Rematch?", "Rematch?",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        boolean yes = (choice == JOptionPane.YES_OPTION);
        sendMessage(GameMessage.rematchReply(yes));
        if (yes) {
            setStatus("Waiting for opponent's answer...");
            findGameBtn.setEnabled(false);
            findGameBtn.setText("Waiting...");
        } else {
            setStatus("You declined the rematch.");
            findGameBtn.setEnabled(true);
            findGameBtn.setText("[ Find New Game ]");
        }
    }

    // ─────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────
    private void sendMessage(GameMessage msg) {
        if (out == null) return;
        try {
            out.writeObject(msg);
            out.flush();
            out.reset();
        } catch (IOException ignored) {}
    }

    private void closeConnection() {
        try {
            if (socket != null && !socket.isClosed()) socket.close();
        } catch (IOException ignored) {}
    }

    private void resetGamePanel() {
        inGame = false; myTurn = false; myRole = ' ';
        if (chatInput != null) { chatInput.setEnabled(false); chatInput.setText(""); }
        if (chatArea  != null) chatArea.setText("");
        for (JButton cell : cells) {
            cell.setText("");
            cell.setBackground(Color.WHITE);
            cell.setBorder(BorderFactory.createLineBorder(new Color(200, 200, 210), 1));
            cell.setEnabled(false);
        }
        roleLabel.setText(" ");
        scoreLabel.setText(" ");
        statusLabel.setText("Connect to start...");
        findGameBtn.setText("[ Find Game ]");
        findGameBtn.setEnabled(false);
    }

    private void disableAllCells() {
        for (JButton cell : cells) cell.setEnabled(false);
    }

    // EF-C03: always update UI via invokeLater
    private void setStatus(String msg) {
        SwingUtilities.invokeLater(() -> statusLabel.setText(msg));
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(TicTacToeClient::new);
    }
}