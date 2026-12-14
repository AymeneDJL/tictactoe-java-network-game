import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

// ═══════════════════════════════════════════════════════════════
//  GameMessage  — serializable object sent over the network
//  EF-S04: ObjectOutputStream / ObjectInputStream
// ═══════════════════════════════════════════════════════════════
class GameMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    // Types
    public static final String WAIT             = "WAIT";
    public static final String ROLE             = "ROLE";
    public static final String BOARD            = "BOARD";
    public static final String SCORE            = "SCORE";
    public static final String REMATCH_OFFER    = "REMATCH_OFFER";
    public static final String REMATCH_START    = "REMATCH_START";
    public static final String REMATCH_DECLINED = "REMATCH_DECLINED";
    public static final String MOVE             = "MOVE";
    public static final String REMATCH_REPLY    = "REMATCH_REPLY";
    public static final String ERROR            = "ERROR";
    public static final String CHAT             = "CHAT";
    public static final String DISCONNECTED     = "DISCONNECTED";

    public final String type;

    // Optional payload fields (null when not used)
    public final String  symbol;    // "X" or "O"
    public final String  label;     // "Player 1" / "Player 2"
    public final String  board;     // 9-char board string
    public final String  turn;      // whose turn next
    public final String  status;    // PLAYING / WIN_X / WIN_O / DRAW / LEFT
    public final Integer move;      // cell index 0-8
    public final Integer myScore;
    public final Integer oppScore;
    public final boolean accepted;  // for REMATCH_REPLY
    public final String  errorMsg;

    // ── Factory methods ──

    public static GameMessage waiting() {
        return new GameMessage(WAIT, null, null, null, null, null, null, null, null, false, null);
    }
    public static GameMessage role(String symbol, String label) {
        return new GameMessage(ROLE, symbol, label, null, null, null, null, null, null, false, null);
    }
    public static GameMessage board(String board, String turn, String status) {
        return new GameMessage(BOARD, null, null, board, turn, status, null, null, null, false, null);
    }
    public static GameMessage score(int mine, int opp) {
        return new GameMessage(SCORE, null, null, null, null, null, null, mine, opp, false, null);
    }
    public static GameMessage rematchOffer() {
        return new GameMessage(REMATCH_OFFER, null, null, null, null, null, null, null, null, false, null);
    }
    public static GameMessage rematchStart() {
        return new GameMessage(REMATCH_START, null, null, null, null, null, null, null, null, false, null);
    }
    public static GameMessage rematchDeclined() {
        return new GameMessage(REMATCH_DECLINED, null, null, null, null, null, null, null, null, false, null);
    }
    public static GameMessage move(int pos) {
        return new GameMessage(MOVE, null, null, null, null, null, pos, null, null, false, null);
    }
    public static GameMessage rematchReply(boolean accepted) {
        return new GameMessage(REMATCH_REPLY, null, null, null, null, null, null, null, null, accepted, null);
    }
    public static GameMessage error(String msg) {
        return new GameMessage(ERROR, null, null, null, null, null, null, null, null, false, msg);
    }
    public static GameMessage chat(String text) {
        return new GameMessage(CHAT, null, null, null, null, null, null, null, null, false, text);
    }
    public static GameMessage disconnected() {
        return new GameMessage(DISCONNECTED, null, null, null, null, null, null, null, null, false,
                "Your opponent disconnected. The game has been cancelled.");
    }

    private GameMessage(String type, String symbol, String label,
                        String board, String turn, String status,
                        Integer move, Integer myScore, Integer oppScore,
                        boolean accepted, String errorMsg) {
        this.type = type; this.symbol = symbol; this.label = label;
        this.board = board; this.turn = turn; this.status = status;
        this.move = move; this.myScore = myScore; this.oppScore = oppScore;
        this.accepted = accepted; this.errorMsg = errorMsg;
    }
}

// ═══════════════════════════════════════════════════════════════
//  GameRecord  — stored in history after a game finishes
//  EF-M03: game history kept in memory, sorted by date
// ═══════════════════════════════════════════════════════════════
class GameRecord {
    final int    gameId;
    final String player1Ip;
    final String player2Ip;
    final String result;      // "Player 1 wins", "Player 2 wins", "Draw", "Abandoned"
    final int    moves;
    final Date   finishedAt;

    GameRecord(int gameId, String p1Ip, String p2Ip, String result, int moves) {
        this.gameId = gameId; this.player1Ip = p1Ip; this.player2Ip = p2Ip;
        this.result = result; this.moves = moves; this.finishedAt = new Date();
    }
}

// ═══════════════════════════════════════════════════════════════
//  TicTacToeServer  — main window
//  EF-S01: configurable port + show IP
//  EF-S02: automatic pairing + queue
//  EF-S03: each session in its own thread
//  EF-M01: active games table (real-time)
//  EF-M03: history table
//  EF-M04: timestamped event log
// ═══════════════════════════════════════════════════════════════
public class TicTacToeServer extends JFrame {

    // ── Active-games table model ──
    private final String[] ACTIVE_COLS = {"Game #", "Player 1 IP", "Player 2 IP", "Status", "Moves"};
    final DefaultTableModel activeModel = new DefaultTableModel(ACTIVE_COLS, 0) {
        public boolean isCellEditable(int r, int c) { return false; }
    };

    // ── History table model ──
    private final String[] HIST_COLS = {"Game #", "Player 1", "Player 2", "Result", "Moves", "Finished"};
    final DefaultTableModel historyModel = new DefaultTableModel(HIST_COLS, 0) {
        public boolean isCellEditable(int r, int c) { return false; }
    };

    // ── In-memory history list (EF-M03) ──
    final CopyOnWriteArrayList<GameRecord> gameHistory = new CopyOnWriteArrayList<>();

    private JTextArea logArea;
    private JLabel    statusLabel;
    private JLabel[]  miniCells;   // EF-M02: live board preview
    final ConcurrentLinkedQueue<ClientHandler> waitingQueue = new ConcurrentLinkedQueue<>();
    final java.util.concurrent.ConcurrentHashMap<Integer, GameSession> activeSessions =
            new java.util.concurrent.ConcurrentHashMap<>();  // EF-M06: for force-end
    int gameCount = 0;
    private int port = 5000;  // default, overrideable by user (EF-S01)

    private static final SimpleDateFormat TS = new SimpleDateFormat("HH:mm:ss");

    // ── Build the server window ──
    public TicTacToeServer() {
        setTitle("Tic Tac Toe - Server");
        setSize(780, 580);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout(0, 0));
        getContentPane().setBackground(new Color(30, 30, 30));

        // ── Status bar (top) ──
        statusLabel = new JLabel("  [STOPPED] Server is not running", SwingConstants.LEFT);
        statusLabel.setFont(new Font("Monospaced", Font.BOLD, 13));
        statusLabel.setForeground(new Color(255, 80, 80));
        statusLabel.setOpaque(true);
        statusLabel.setBackground(new Color(45, 45, 45));
        statusLabel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        add(statusLabel, BorderLayout.NORTH);

        // ── Centre: tabbed pane ──
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBackground(new Color(40, 40, 40));
        tabs.setForeground(Color.WHITE);
        tabs.setFont(new Font("Monospaced", Font.BOLD, 12));

        // Tab 1 — Event log
        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
        logArea.setBackground(new Color(20, 20, 20));
        logArea.setForeground(new Color(180, 255, 150));
        logArea.setMargin(new Insets(6, 8, 6, 8));
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createEmptyBorder());
        tabs.addTab("Event Log", logScroll);

        // Tab 2 — Active games (EF-M01) + mini-board (EF-M02) + force-end (EF-M06)
        JTable activeTable = new JTable(activeModel);
        styleTable(activeTable);
        activeTable.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        JScrollPane activeScroll = new JScrollPane(activeTable);
        activeScroll.getViewport().setBackground(new Color(25, 25, 35));

        // EF-M02: mini-board panel (read-only live view)
        JPanel miniBoardPanel = new JPanel(new GridLayout(3, 3, 3, 3));
        miniBoardPanel.setBackground(new Color(50, 60, 80));
        miniBoardPanel.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(100, 120, 160)), "Live Board",
                javax.swing.border.TitledBorder.CENTER,
                javax.swing.border.TitledBorder.TOP,
                new Font("Monospaced", Font.BOLD, 11), Color.WHITE));
        miniBoardPanel.setPreferredSize(new Dimension(155, 155));
        miniCells = new JLabel[9];
        for (int i = 0; i < 9; i++) {
            miniCells[i] = new JLabel(" ", SwingConstants.CENTER);
            miniCells[i].setFont(new Font("Arial", Font.BOLD, 20));
            miniCells[i].setOpaque(true);
            miniCells[i].setBackground(new Color(35, 40, 55));
            miniCells[i].setForeground(Color.WHITE);
            miniCells[i].setBorder(BorderFactory.createLineBorder(new Color(70, 80, 100)));
            miniBoardPanel.add(miniCells[i]);
        }

        // EF-M06: Force-end button
        JButton forceEndBtn = new JButton("Force End Game");
        forceEndBtn.setFont(new Font("Monospaced", Font.BOLD, 12));
        forceEndBtn.setBackground(new Color(180, 50, 50));
        forceEndBtn.setForeground(Color.WHITE);
        forceEndBtn.setFocusPainted(false);
        forceEndBtn.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));
        forceEndBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        forceEndBtn.addActionListener(e -> {
            int row = activeTable.getSelectedRow();
            if (row < 0) {
                JOptionPane.showMessageDialog(this, "Select a game first.", "No selection", JOptionPane.WARNING_MESSAGE);
                return;
            }
            int gameId = (int) activeModel.getValueAt(row, 0);
            int confirm = JOptionPane.showConfirmDialog(this,
                    "Force-end game #" + gameId + "? Both players will be disconnected.",
                    "Confirm", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (confirm == JOptionPane.YES_OPTION) {
                GameSession session = activeSessions.get(gameId);
                if (session != null) {
                    session.forceEnd();
                    log("ADMIN: Force-ended game #" + gameId);
                }
            }
        });

        // Selection listener update mini-board (EF-M02)
        activeTable.getSelectionModel().addListSelectionListener(ev -> {
            if (ev.getValueIsAdjusting()) return;
            int row = activeTable.getSelectedRow();
            if (row >= 0) {
                int gameId = (int) activeModel.getValueAt(row, 0);
                GameSession session = activeSessions.get(gameId);
                if (session != null) updateMiniBoard(session.getBoardSnapshot());
                else clearMiniBoard();
            } else clearMiniBoard();
        });

        JPanel activeRightPanel = new JPanel(new BorderLayout(0, 8));
        activeRightPanel.setBackground(new Color(30, 30, 40));
        activeRightPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        activeRightPanel.add(miniBoardPanel, BorderLayout.CENTER);
        activeRightPanel.add(forceEndBtn, BorderLayout.SOUTH);

        JPanel activeTabPanel = new JPanel(new BorderLayout(6, 0));
        activeTabPanel.setBackground(new Color(25, 25, 35));
        activeTabPanel.add(activeScroll, BorderLayout.CENTER);
        activeTabPanel.add(activeRightPanel, BorderLayout.EAST);
        tabs.addTab("Active Games", activeTabPanel);

        // Tab 3 — History (EF-M03) + Export (EF-M05)
        JTable histTable = new JTable(historyModel);
        styleTable(histTable);
        JScrollPane histScroll = new JScrollPane(histTable);
        histScroll.getViewport().setBackground(new Color(25, 25, 35));

        // EF-M05: export button
        JButton exportBtn = new JButton("Export History");
        exportBtn.setFont(new Font("Monospaced", Font.BOLD, 12));
        exportBtn.setBackground(new Color(50, 120, 180));
        exportBtn.setForeground(Color.WHITE);
        exportBtn.setFocusPainted(false);
        exportBtn.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));
        exportBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        exportBtn.addActionListener(e -> exportHistory());

        JPanel histTabPanel = new JPanel(new BorderLayout(0, 4));
        histTabPanel.setBackground(new Color(25, 25, 35));
        JPanel exportBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        exportBar.setBackground(new Color(30, 30, 40));
        exportBar.add(exportBtn);
        histTabPanel.add(exportBar, BorderLayout.NORTH);
        histTabPanel.add(histScroll, BorderLayout.CENTER);
        tabs.addTab("Game History", histTabPanel);

        add(tabs, BorderLayout.CENTER);

        // ── Bottom: port field + start button (EF-S01) ──
        JPanel bottomPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 8));
        bottomPanel.setBackground(new Color(40, 40, 40));

        JLabel portLabel = new JLabel("Port:");
        portLabel.setForeground(Color.WHITE);
        portLabel.setFont(new Font("Monospaced", Font.BOLD, 13));

        JTextField portField = new JTextField("5000", 6);
        portField.setFont(new Font("Monospaced", Font.PLAIN, 13));
        portField.setBackground(new Color(60, 60, 60));
        portField.setForeground(Color.WHITE);
        portField.setCaretColor(Color.WHITE);
        portField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(100, 100, 120)),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));

        JButton startBtn = new JButton(">> Start Server");
        startBtn.setFont(new Font("Monospaced", Font.BOLD, 13));
        startBtn.setBackground(new Color(50, 160, 80));
        startBtn.setForeground(Color.WHITE);
        startBtn.setFocusPainted(false);
        startBtn.setBorder(BorderFactory.createEmptyBorder(8, 18, 8, 18));
        startBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        startBtn.addActionListener(e -> {
            // Parse port from field (EF-S01)
            try {
                port = Integer.parseInt(portField.getText().trim());
                if (port < 1 || port > 65535) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this,
                        "Invalid port. Enter a number between 1 and 65535.",
                        "Bad Port", JOptionPane.ERROR_MESSAGE);
                return;
            }
            portField.setEnabled(false);
            startBtn.setEnabled(false);
            startBtn.setText("[ON] Running...");
            startBtn.setBackground(new Color(80, 80, 80));
            startServer();
        });

        bottomPanel.add(portLabel);
        bottomPanel.add(portField);
        bottomPanel.add(startBtn);
        add(bottomPanel, BorderLayout.SOUTH);

        setVisible(true);
    }

    private void styleTable(JTable t) {
        t.setBackground(new Color(25, 25, 35));
        t.setForeground(new Color(210, 210, 220));
        t.setFont(new Font("Monospaced", Font.PLAIN, 12));
        t.setGridColor(new Color(60, 60, 70));
        t.setRowHeight(22);
        t.getTableHeader().setBackground(new Color(50, 60, 80));
        t.getTableHeader().setForeground(Color.WHITE);
        t.getTableHeader().setFont(new Font("Monospaced", Font.BOLD, 12));
        t.setSelectionBackground(new Color(70, 90, 130));
    }

    // ── Accept connections indefinitely ──
    private void startServer() {
        new Thread(() -> {
            try (ServerSocket serverSocket = new ServerSocket(port)) {
                // EF-S01: display IP and port
                String ip = InetAddress.getLocalHost().getHostAddress();
                log("Server started on IP: " + ip + "  Port: " + port);
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText("  [ON]  " + ip + ":" + port + "  |  waiting for players...");
                    statusLabel.setForeground(new Color(80, 220, 80));
                });
                startQueueCleanupThread();
                while (true) {
                    Socket socket = serverSocket.accept();
                    String clientIp = socket.getInetAddress().getHostAddress();
                    log("Client connected from " + clientIp);
                    try {
                        ClientHandler handler = new ClientHandler(socket);
                        handler.send(GameMessage.waiting());
                        addToQueue(handler);
                    } catch (IOException ex) {
                        log("Could not set up client: " + ex.getMessage());
                    }
                }
            } catch (IOException e) {
                log("Server error: " + e.getMessage());
            }
        }, "server-accept").start();
    }

    // ── Ghost-player watchdog ──
    private void startQueueCleanupThread() {
        Thread t = new Thread(() -> {
            while (true) {
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                int removed = 0;
                for (ClientHandler h : waitingQueue) {
                    if (!h.isAlive()) {
                        waitingQueue.remove(h);
                        h.close();
                        removed++;
                    }
                }
                if (removed > 0) {
                    log("Removed " + removed + " disconnected player(s) from queue.");
                    updateStatusLabel();
                }
            }
        }, "queue-cleanup");
        t.setDaemon(true);
        t.start();
    }

    // ── Add client to queue, try to pair  (EF-S02) ──
    synchronized void addToQueue(ClientHandler handler) {
        waitingQueue.add(handler);
        log("Player queued. Waiting: " + waitingQueue.size());
        updateStatusLabel();

        if (waitingQueue.size() >= 2) {
            ClientHandler p1 = waitingQueue.poll();
            ClientHandler p2 = waitingQueue.poll();

            if (!p1.isAlive() || !p2.isAlive()) {
                if (p1.isAlive()) waitingQueue.add(p1);
                else { p1.close(); log("Dropped dead player from queue."); }
                if (p2.isAlive()) waitingQueue.add(p2);
                else { p2.close(); log("Dropped dead player from queue."); }
                updateStatusLabel();
                return;
            }

            int id = ++gameCount;
            log("=== Game #" + id + " starting! ===");
            // EF-S03: each session in its own dedicated thread
            GameSession session = new GameSession(p1, p2, id, this);
            new Thread(session, "game-" + id).start();
            updateStatusLabel();
        }
    }

    // ── Active games table (EF-M01) ──
    void addActiveGame(int id, String p1Ip, String p2Ip, GameSession session) {
        activeSessions.put(id, session);
        SwingUtilities.invokeLater(() ->
            activeModel.addRow(new Object[]{id, p1Ip, p2Ip, "Playing", 0})
        );
    }

    void updateActiveGame(int id, String status, int moves) {
        SwingUtilities.invokeLater(() -> {
            for (int r = 0; r < activeModel.getRowCount(); r++) {
                if (Integer.valueOf(id).equals(activeModel.getValueAt(r, 0))) {
                    activeModel.setValueAt(status, r, 3);
                    activeModel.setValueAt(moves,  r, 4);
                    return;
                }
            }
        });
    }

    void removeActiveGame(int id) {
        activeSessions.remove(id);
        SwingUtilities.invokeLater(() -> {
            for (int r = 0; r < activeModel.getRowCount(); r++) {
                if (Integer.valueOf(id).equals(activeModel.getValueAt(r, 0))) {
                    activeModel.removeRow(r);
                    return;
                }
            }
        });
    }

    // ── History (EF-M03) ──
    void addHistory(GameRecord rec) {
        gameHistory.add(rec);
        String ts = new SimpleDateFormat("HH:mm:ss").format(rec.finishedAt);
        SwingUtilities.invokeLater(() ->
            historyModel.insertRow(0, new Object[]{
                rec.gameId, rec.player1Ip, rec.player2Ip,
                rec.result, rec.moves, ts
            })
        );
    }

    private void updateStatusLabel() {
        SwingUtilities.invokeLater(() ->
            statusLabel.setText("  [ON]  Port " + port
                    + "  |  games: " + gameCount
                    + "  |  waiting: " + waitingQueue.size())
        );
    }

    // EF-M02: update mini-board from board snapshot string
    void updateMiniBoard(String boardStr) {
        if (miniCells == null || boardStr == null) return;
        SwingUtilities.invokeLater(() -> {
            for (int i = 0; i < 9 && i < boardStr.length(); i++) {
                char c = boardStr.charAt(i);
                if (c == 'X') {
                    miniCells[i].setText("X");
                    miniCells[i].setForeground(new Color(210, 80, 80));
                } else if (c == 'O') {
                    miniCells[i].setText("O");
                    miniCells[i].setForeground(new Color(80, 160, 255));
                } else {
                    miniCells[i].setText(" ");
                    miniCells[i].setForeground(Color.WHITE);
                }
            }
        });
    }

    void clearMiniBoard() {
        if (miniCells == null) return;
        SwingUtilities.invokeLater(() -> {
            for (JLabel cell : miniCells) cell.setText(" ");
        });
    }

    // EF-M05: export game history to text or JSON file
    private void exportHistory() {
        if (gameHistory.isEmpty()) {
            JOptionPane.showMessageDialog(this, "No game history to export.", "Empty", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Export History");
        chooser.addChoosableFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("JSON file", "json"));
        chooser.addChoosableFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Text file", "txt"));
        chooser.setAcceptAllFileFilterUsed(false);
        int result = chooser.showSaveDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) return;
        java.io.File file = chooser.getSelectedFile();
        String name = file.getName().toLowerCase();
        boolean isJson = name.endsWith(".json") ||
                (chooser.getFileFilter() instanceof javax.swing.filechooser.FileNameExtensionFilter &&
                 ((javax.swing.filechooser.FileNameExtensionFilter)chooser.getFileFilter()).getExtensions()[0].equals("json"));
        if (isJson && !name.endsWith(".json")) file = new java.io.File(file.getAbsolutePath() + ".json");
        if (!isJson && !name.endsWith(".txt"))  file = new java.io.File(file.getAbsolutePath() + ".txt");
        try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(file))) {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            if (isJson) {
                pw.println("[");
                for (int i = 0; i < gameHistory.size(); i++) {
                    GameRecord r = gameHistory.get(i);
                    pw.println("  {");
                    pw.println("    \"gameId\": " + r.gameId + ",");
                    pw.println("    \"player1Ip\": \"" + r.player1Ip + "\",");
                    pw.println("    \"player2Ip\": \"" + r.player2Ip + "\",");
                    pw.println("    \"result\": \"" + r.result + "\",");
                    pw.println("    \"moves\": " + r.moves + ",");
                    pw.println("    \"finishedAt\": \"" + sdf.format(r.finishedAt) + "\"");
                    pw.print("  }");
                    if (i < gameHistory.size() - 1) pw.print(",");
                    pw.println();
                }
                pw.println("]");
            } else {
                pw.println("=== Tic Tac Toe Game History ===");
                pw.println("Exported: " + sdf.format(new Date()));
                pw.println();
                for (GameRecord r : gameHistory) {
                    pw.printf("Game #%-3d | P1: %-15s | P2: %-15s | Result: %-20s | Moves: %2d | Finished: %s%n",
                            r.gameId, r.player1Ip, r.player2Ip, r.result, r.moves, sdf.format(r.finishedAt));
                }
            }
            log("History exported to: " + file.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Exported " + gameHistory.size() + " records to:\n" + file.getName(),
                    "Export OK", JOptionPane.INFORMATION_MESSAGE);
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this, "Export failed: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // EF-M04: timestamped log
    void log(String msg) {
        String stamped = "[" + TS.format(new Date()) + "]  " + msg;
        SwingUtilities.invokeLater(() -> {
            logArea.append(stamped + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(TicTacToeServer::new);
    }
}

// ═══════════════════════════════════════════════════════════════
//  ClientHandler  — wraps ObjectStream socket
//  EF-S04: uses ObjectOutputStream / ObjectInputStream
// ═══════════════════════════════════════════════════════════════
class ClientHandler {
    private final Socket             socket;
    private final ObjectOutputStream out;
    private final ObjectInputStream  in;
    final String ip;

    ClientHandler(Socket socket) throws IOException {
        this.socket = socket;
        this.ip = socket.getInetAddress().getHostAddress();
        socket.setKeepAlive(true);
        // IMPORTANT: create output first, then input (both sides must do same order)
        out = new ObjectOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        out.flush();  // send header so the other side's ObjectInputStream can init
        in  = new ObjectInputStream(new BufferedInputStream(socket.getInputStream()));
    }

    void send(GameMessage msg) {
        try {
            out.writeObject(msg);
            out.flush();
            out.reset();   // prevent memory leak from caching serialized objects
        } catch (IOException ignored) {}
    }

    GameMessage receive() throws IOException, ClassNotFoundException {
        return (GameMessage) in.readObject();
    }

    boolean isAlive() {
        if (socket.isClosed() || !socket.isConnected()) return false;
        if (socket.isInputShutdown() || socket.isOutputShutdown()) return false;
        try {
            // Send a zero-byte OOB probe to detect broken pipe
            socket.sendUrgentData(0);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    void close() {
        try { socket.close(); } catch (IOException ignored) {}
    }
}

// ═══════════════════════════════════════════════════════════════
//  GameSession  — runs one full game (+ rematches) in its thread
//  EF-J01: server is the authority for turns
//  EF-J02: invalid moves rejected, error sent back
//  EF-J03: win/draw detection + final board notification
//  EF-J04: X always first (assigned randomly per round)
//  EF-J05: rematch negotiation (souhaitée, but implemented)
//  EF-S05: graceful disconnect notification
// ═══════════════════════════════════════════════════════════════
class GameSession implements Runnable {

    private final ClientHandler p1, p2;
    private volatile char[] board = new char[9];
    private final TicTacToeServer server;
    private final int gameId;
    private final Random rng = new Random();
    private volatile boolean forcedEnd = false;

    private int scoreP1 = 0;
    private int scoreP2 = 0;

    // EF-M06: admin force-end
    void forceEnd() {
        forcedEnd = true;
        p1.send(GameMessage.error("The game was terminated by the server administrator."));
        p2.send(GameMessage.error("The game was terminated by the server administrator."));
        p1.close();
        p2.close();
    }

    // EF-M02: snapshot of current board for mini-board display
    String getBoardSnapshot() { return new String(board); }

    private static final int[][] WIN_LINES = {
        {0,1,2}, {3,4,5}, {6,7,8},
        {0,3,6}, {1,4,7}, {2,5,8},
        {0,4,8}, {2,4,6}
    };

    GameSession(ClientHandler p1, ClientHandler p2, int id, TicTacToeServer server) {
        this.p1 = p1; this.p2 = p2;
        this.gameId = id; this.server = server;
    }

    @Override
    public void run() {
        // Register in active-games table (EF-M01)
        server.addActiveGame(gameId, p1.ip, p2.ip, this);

        boolean keepPlaying = true;
        int rematchRound = 0;

        while (keepPlaying) {
            rematchRound++;
            Arrays.fill(board = new char[9], '-');

            // EF-J04: X always goes first; randomly rotate who gets X each round
            boolean p1IsX    = rng.nextBoolean();
            ClientHandler xPlayer = p1IsX ? p1 : p2;
            ClientHandler oPlayer = p1IsX ? p2 : p1;
            String xLabel = p1IsX ? "Player 1" : "Player 2";
            String oLabel = p1IsX ? "Player 2" : "Player 1";

            server.log("Game #" + gameId
                    + (rematchRound > 1 ? " (rematch #" + (rematchRound - 1) + ")" : "")
                    + " | " + xLabel + "=X  " + oLabel + "=O");

            // Send roles to both players
            xPlayer.send(GameMessage.role("X", xLabel));
            oPlayer.send(GameMessage.role("O", oLabel));
            broadcast(xPlayer, oPlayer, "X", "PLAYING");
            // Send initial scores
            p1.send(GameMessage.score(scoreP1, scoreP2));
            p2.send(GameMessage.score(scoreP2, scoreP1));

            ClientHandler current       = xPlayer;   // EF-J01: server controls whose turn
            ClientHandler other         = oPlayer;
            char          currentSymbol = 'X';
            int           moveCount     = 0;
            boolean       abandoned     = false;
            String        resultStr     = "Abandoned";

            gameLoop:
            while (true) {
                server.updateActiveGame(gameId, "Playing - " + currentSymbol + "'s turn", moveCount);
                try {
                    GameMessage msg = current.receive();  // EF-S04: object receive

                    // EF-S05: client disconnected — notify opponent clearly
                    if (msg == null) {
                        server.log("Game #" + gameId + ": player disconnected.");
                        other.send(GameMessage.disconnected());
                        logFinalBoard(rematchRound, "Game ended - player disconnected");
                        abandoned = true;
                        break gameLoop;
                    }

                    // EF-C06: relay chat messages to the other player
                    if (GameMessage.CHAT.equals(msg.type)) {
                        other.send(GameMessage.chat("[Opponent] " + msg.errorMsg));
                        continue;
                    }

                    // EF-J01: only accept MOVE messages from the current player
                    if (GameMessage.MOVE.equals(msg.type)) {
                        int pos = (msg.move != null) ? msg.move : -1;

                        // EF-J02: validate move — reject invalid ones with ERROR
                        if (pos < 0 || pos > 8 || board[pos] != '-') {
                            current.send(GameMessage.error("Invalid move: cell " + (pos + 1) + " is already taken or out of range."));
                            continue;  // do NOT change turn, wait for valid move
                        }

                        board[pos] = currentSymbol;
                        moveCount++;

                        String moverLabel = (current == p1) ? "Player 1" : "Player 2";
                        server.log("Game #" + gameId
                                + " | Move " + moveCount
                                + " | " + moverLabel + " (" + currentSymbol + ")"
                                + " -> cell " + (pos + 1)
                                + " (row " + (pos / 3 + 1) + ", col " + (pos % 3 + 1) + ")");

                        // EF-J03: check win / draw after every move
                        String status   = checkStatus();
                        char nextSymbol = (currentSymbol == 'X') ? 'O' : 'X';
                        String nextTurn = status.equals("PLAYING")
                                ? String.valueOf(nextSymbol)
                                : String.valueOf(currentSymbol);

                        // EF-J03: notify both clients of new board + result
                        broadcast(xPlayer, oPlayer, nextTurn, status);
                        // EF-M02: update live mini-board in server monitor
                        server.updateMiniBoard(boardStr());

                        if (!status.equals("PLAYING")) {
                            if (status.equals("DRAW")) {
                                resultStr = "Draw";
                                logFinalBoard(rematchRound, "RESULT: Draw!");
                                server.log("=== Game #" + gameId + " finished: Draw ===");
                            } else {
                                char winnerSymbol = status.charAt(4);
                                ClientHandler winnerHandler = (winnerSymbol == 'X') ? xPlayer : oPlayer;
                                String winnerLabel = (winnerHandler == p1) ? "Player 1" : "Player 2";
                                if (winnerHandler == p1) scoreP1++; else scoreP2++;
                                resultStr = winnerLabel + " wins";
                                logFinalBoard(rematchRound, "RESULT: " + winnerLabel + " wins! (" + winnerSymbol + ")");
                                server.log("=== Game #" + gameId + " finished: " + winnerLabel + " wins! ===");
                            }
                            server.log("Score -> P1:" + scoreP1 + "  P2:" + scoreP2);
                            p1.send(GameMessage.score(scoreP1, scoreP2));
                            p2.send(GameMessage.score(scoreP2, scoreP1));
                            break gameLoop;
                        }

                        // Switch turn (EF-J01)
                        ClientHandler tmp = current; current = other; other = tmp;
                        currentSymbol = nextSymbol;
                    }

                } catch (IOException | ClassNotFoundException e) {
                    if (forcedEnd) {
                        server.log("Game #" + gameId + " force-ended by admin.");
                        resultStr = "Abandoned (admin)";
                    } else {
                        server.log("Game #" + gameId + " I/O error: " + e.getMessage());
                        // EF-S05: notify remaining player if one disconnected
                        if (p1.isAlive()) p1.send(GameMessage.disconnected());
                        else if (p2.isAlive()) p2.send(GameMessage.disconnected());
                        resultStr = "Abandoned";
                    }
                    abandoned = true;
                    break gameLoop;
                }
            } // end gameLoop

            // ── Save to history (EF-M03) ──
            server.addHistory(new GameRecord(gameId, p1.ip, p2.ip, resultStr, moveCount));
            server.updateActiveGame(gameId, "Finished: " + resultStr, moveCount);

            // ── Rematch phase (EF-J05) ──
            keepPlaying = !abandoned && offerRematch();
        }

        server.removeActiveGame(gameId);
        p1.close();
        p2.close();
    }

    // ── Rematch negotiation ──
    private boolean offerRematch() {
        p1.send(GameMessage.rematchOffer());
        p2.send(GameMessage.rematchOffer());
        server.log("Game #" + gameId + ": rematch offer sent.");

        final String[] ans   = {null, null};
        final Object   lock  = new Object();

        Thread t1 = new Thread(() -> {
            try {
                GameMessage m = p1.receive();
                synchronized (lock) {
                    ans[0] = (m != null && GameMessage.REMATCH_REPLY.equals(m.type) && m.accepted)
                            ? "YES" : "NO";
                    lock.notifyAll();
                }
            } catch (Exception e) {
                synchronized (lock) { ans[0] = "NO"; lock.notifyAll(); }
            }
        }, "rematch-p1");

        Thread t2 = new Thread(() -> {
            try {
                GameMessage m = p2.receive();
                synchronized (lock) {
                    ans[1] = (m != null && GameMessage.REMATCH_REPLY.equals(m.type) && m.accepted)
                            ? "YES" : "NO";
                    lock.notifyAll();
                }
            } catch (Exception e) {
                synchronized (lock) { ans[1] = "NO"; lock.notifyAll(); }
            }
        }, "rematch-p2");

        t1.setDaemon(true); t2.setDaemon(true);
        t1.start(); t2.start();

        long deadline = System.currentTimeMillis() + 30_000;
        synchronized (lock) {
            while ((ans[0] == null || ans[1] == null) && System.currentTimeMillis() < deadline) {
                try { lock.wait(1000); } catch (InterruptedException ignored) {}
            }
            if (ans[0] == null) ans[0] = "NO";
            if (ans[1] == null) ans[1] = "NO";
        }

        boolean bothYes = "YES".equals(ans[0]) && "YES".equals(ans[1]);
        if (bothYes) {
            server.log("Game #" + gameId + ": Rematch accepted by both!");
            p1.send(GameMessage.rematchStart());
            p2.send(GameMessage.rematchStart());
        } else {
            server.log("Game #" + gameId + ": Rematch declined. P1=" + ans[0] + " P2=" + ans[1]);
            p1.send(GameMessage.rematchDeclined());
            p2.send(GameMessage.rematchDeclined());
        }
        return bothYes;
    }

    // ── Log final board to event log ──
    private void logFinalBoard(int round, String resultLabel) {
        String sep = "  +---+---+---+";
        server.log("");
        server.log("  [ Game #" + gameId
                + (round > 1 ? " rematch #" + (round - 1) : "") + " final board ]");
        server.log(sep);
        for (int row = 0; row < 3; row++) {
            StringBuilder line = new StringBuilder("  |");
            for (int col = 0; col < 3; col++) {
                char c = board[row * 3 + col];
                line.append(c == '-' ? "   " : " " + c + " ").append("|");
            }
            server.log(line.toString());
            server.log(sep);
        }
        server.log("  " + resultLabel);
        server.log("");
    }

    private void broadcast(ClientHandler x, ClientHandler o, String turn, String status) {
        GameMessage msg = GameMessage.board(boardStr(), turn, status);
        x.send(msg);
        o.send(msg);
    }

    private String boardStr() { return new String(board); }

    // EF-J03: check all 8 win lines, then draw
    private String checkStatus() {
        for (int[] line : WIN_LINES) {
            char a = board[line[0]], b = board[line[1]], c = board[line[2]];
            if (a != '-' && a == b && b == c) return "WIN_" + a;
        }
        for (char cell : board) if (cell == '-') return "PLAYING";
        return "DRAW";
    }
}