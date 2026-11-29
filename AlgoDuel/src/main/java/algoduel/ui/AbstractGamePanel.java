package algoduel.ui;

import algoduel.bots.Level;
import algoduel.i18n.I18n;
import algoduel.log.GameLogger;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * The gameplay screen that is the same for every game: player bars with clocks above and
 * below the board, and a side panel with the mode, bot levels, buttons and the list of steps.
 *
 * What a game must provide (chess, checkers): the board component, the rules model and how
 * a bot chooses a move. This class decides WHO moves (human or which bot), shows every step in
 * the log, runs the clocks and ends the game.
 *
 * Everything here runs on the Swing thread. Only the bot's thinking runs in a background thread,
 * and it works on a COPY of the game, so the screen never freezes and never reads half-changed data.
 *
 * All texts come from I18n. Texts that change while the game runs (status, result) are kept as
 * Suppliers, so they can be created again in another language when the person switches language.
 */
@SuppressWarnings("serial")
abstract class AbstractGamePanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** One entry of a combo box: the key of its text and a number (seconds or milliseconds). */
    private record Choice(String key, int value) {
        @Override
        public String toString() {
            return I18n.t(key);
        }
    }

    private final GameType type;
    private final List<Runnable> relabelers = new ArrayList<>(); // each one sets one caption again
    private final Runnable languageListener = this::refreshTexts;

    // ---- controls ----
    private final JComboBox<Mode> modeBox = Theme.style(new JComboBox<>(Mode.values()));
    private final JComboBox<Level> botLevelBox = Theme.style(new JComboBox<>(Level.values()));
    private final JComboBox<Level> whiteLevelBox = Theme.style(new JComboBox<>(Level.values()));
    private final JComboBox<Level> blackLevelBox = Theme.style(new JComboBox<>(Level.values()));
    private final JComboBox<Choice> colorBox = Theme.style(new JComboBox<>(new Choice[] {
            new Choice("panel.colour.white", 0), new Choice("panel.colour.black", 1)}));
    private final JComboBox<Choice> timeBox = Theme.style(new JComboBox<>(new Choice[] {
            new Choice("time.blitz", 300), new Choice("time.bullet", 60),
            new Choice("time.rapid", 600), new Choice("time.none", 0)}));
    private final JComboBox<Choice> speedBox = Theme.style(new JComboBox<>(new Choice[] {
            new Choice("speed.fast", 300), new Choice("speed.real", 1000), new Choice("speed.slow", 2500)}));

    private final JPanel modeRow = row("panel.mode", modeBox);
    private final JPanel botLevelRow = row("panel.botLevel", botLevelBox);
    private final JPanel whiteLevelRow = row("panel.whiteBot", whiteLevelBox);
    private final JPanel blackLevelRow = row("panel.blackBot", blackLevelBox);
    private final JPanel colorRow = row("panel.colour", colorBox);
    private final JPanel timeRow = row("panel.time", timeBox);
    private final JPanel speedRow = row("panel.speed", speedBox);

    private final JLabel titleLabel = Theme.label("", Font.BOLD, 15, Theme.TEXT);
    private final JLabel statusLabel = Theme.label("", Font.BOLD, 13, Theme.GOLD);
    private final JLabel stepsLabel = Theme.label("", Font.BOLD, 12, Theme.GOLD);
    private final JTextArea log = new JTextArea();
    private final JButton newButton = bind(Theme.button("", true), "btn.new");
    private final JButton pauseButton = Theme.button("", false);
    private final JButton resignButton = bind(Theme.button("", false), "btn.resign");
    private final JButton drawButton = bind(Theme.button("", false), "btn.draw");

    private final PlayerBar topBar = new PlayerBar();
    private final PlayerBar bottomBar = new PlayerBar();
    private final JPanel boardHolder = new JPanel(new BorderLayout());
    private final Timer clock = new Timer(1000, event -> tick());

    // ---- state of the running game ----
    private final List<String> steps = new ArrayList<>();
    private final int[] remaining = new int[2];
    private Mode mode = Mode.BOT_VS_PLAYER;
    private int humanSide;          // 0 = first player (white), 1 = second player (black); used in Bot vs Player
    private int bottomSide;         // which side sits at the bottom of the board
    private int timeLimit;
    private boolean running;
    private boolean paused;
    private boolean adjusting;      // true while we set the controls from code, so no listener restarts the game
    private int session;            // grows with every new game; late answers of old bots are ignored
    private Object pendingBotMove;  // a bot answer that arrived while the game was paused
    private Supplier<String> status = () -> "";
    private Supplier<String> result = () -> "";

    AbstractGamePanel(GameType type) {
        this.type = type;
        setBackground(Theme.BG);
        setLayout(new BorderLayout(16, 0));
        setBorder(new EmptyBorder(16, 16, 16, 16));

        boardHolder.setOpaque(false);
        JPanel left = new JPanel(new BorderLayout(0, 10));
        left.setOpaque(false);
        left.add(topBar, BorderLayout.NORTH);
        left.add(boardHolder, BorderLayout.CENTER);
        left.add(bottomBar, BorderLayout.SOUTH);
        add(left, BorderLayout.CENTER);
        add(buildSidePanel(), BorderLayout.EAST);

        botLevelBox.setSelectedItem(Level.PRO);
        whiteLevelBox.setSelectedItem(Level.MASTER);
        blackLevelBox.setSelectedItem(Level.PRO);
        speedBox.setSelectedIndex(1);

        modeBox.addActionListener(event -> restartFromControls());
        colorBox.addActionListener(event -> restartFromControls());
        timeBox.addActionListener(event -> restartFromControls());
        newButton.addActionListener(event -> startNewGame());
        pauseButton.addActionListener(event -> togglePause());
        resignButton.addActionListener(event -> resign());
        drawButton.addActionListener(event -> offerDraw());
        refreshTexts();
    }

    // ------------------------------------------------------------------
    // What each game must provide
    // ------------------------------------------------------------------

    /** Put the starting position into the rules model and the board. */
    protected abstract void resetModel();

    /** 0 = first player (white) to move, 1 = second player (black). */
    protected abstract int sideToMove();

    protected abstract boolean isGameOver();

    /** Sentence in the current language that tells how the game ended, for example "White wins by checkmate". */
    protected abstract String gameOverText();

    /**
     * Called on the Swing thread when a bot must move. Copy the game here and return a task that
     * works only on the copy. The task runs in a background thread and returns the chosen move.
     */
    protected abstract Callable<Object> botTask(Level level);

    /** Plays the bot's move in the model and on the board (Swing thread). Returns the text for the step list. */
    protected abstract String playBotMove(Object move);

    protected abstract void setBoardInteractive(boolean interactive);

    /** 0 = the first player's side is at the bottom of the screen, 1 = the second player's side is. */
    protected abstract void setBoardOrientation(int bottomSide);

    /** True if the bot (playing the side that does not move now) agrees to a draw. */
    protected abstract boolean botAcceptsDraw();

    /** Chess and checkers write two steps per line ("1. e2-e4  e7-e5"). */
    protected abstract boolean pairSteps();

    // ------------------------------------------------------------------
    // For the games
    // ------------------------------------------------------------------

    /** Call once at the end of the game's constructor to put the board into the layout. */
    protected final void installBoard(JComponent board) {
        boardHolder.add(board, BorderLayout.CENTER);
        revalidate();
    }

    /** A move was played (by a human or a bot): the game calls this with the text for the step list. */
    protected final void stepPlayed(String text) {
        steps.add(text);
        refreshLog();
        advance();
    }

    protected final int stepCount() {
        return steps.size();
    }

    protected final Mode currentMode() {
        return mode;
    }

    protected final boolean isBotSide(int side) {
        return switch (mode) {
            case BOT_VS_BOT -> true;
            case PLAYER_VS_PLAYER -> false;
            case BOT_VS_PLAYER -> side != humanSide;
        };
    }

    protected static String sideName(int side) {
        return I18n.t(side == 0 ? "side.white" : "side.black");
    }

    /** Opens the game the way a deep link says (mode and level), and starts a new game. */
    final void applyLink(DeepLink link) {
        adjusting = true;
        modeBox.setSelectedItem(link.mode());
        botLevelBox.setSelectedItem(link.level());
        whiteLevelBox.setSelectedItem(link.level());
        blackLevelBox.setSelectedItem(link.level());
        adjusting = false;
        startNewGame();
    }

    /** Stops the clock and ignores bots that are still thinking. Called when the window closes. */
    final void dispose() {
        running = false;
        session++;
        clock.stop();
        I18n.removeListener(languageListener);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        I18n.addListener(languageListener); // redraw the texts when the language is changed
        refreshTexts();
    }

    @Override
    public void removeNotify() {
        I18n.removeListener(languageListener);
        super.removeNotify();
    }

    // ------------------------------------------------------------------
    // Game flow
    // ------------------------------------------------------------------

    private void restartFromControls() {
        if (!adjusting) {
            startNewGame();
        }
    }

    final void startNewGame() {
        session++;
        running = true;
        paused = false;
        pendingBotMove = null;
        result = () -> "";
        mode = (Mode) modeBox.getSelectedItem();
        humanSide = ((Choice) colorBox.getSelectedItem()).value();
        timeLimit = ((Choice) timeBox.getSelectedItem()).value();
        remaining[0] = timeLimit;
        remaining[1] = timeLimit;
        steps.clear();

        resetModel();
        bottomSide = (mode == Mode.BOT_VS_PLAYER && humanSide == 1) ? 1 : 0;
        setBoardOrientation(bottomSide);

        status = () -> I18n.t("status.progress");
        updateControls();
        refreshTexts();
        if (timeLimit > 0) {
            clock.restart();
        } else {
            clock.stop();
        }
        GameLogger.getInstance().log(type.id() + " new game, " + mode.linkId());
        advance();
    }

    /** Decides who moves next: a human (board gets active) or a bot (starts thinking). */
    private void advance() {
        if (!running) {
            return;
        }
        if (isGameOver()) {
            finish(this::gameOverText);
            return;
        }
        updateBars();
        int side = sideToMove();
        if (isBotSide(side)) {
            setBoardInteractive(false);
            scheduleBot(side);
        } else {
            setBoardInteractive(!paused);
        }
    }

    /** Waits a moment (so the person can follow the game), then lets the bot think in a background thread. */
    private void scheduleBot(int side) {
        final int token = session;
        final Level level = levelOf(side);
        final Callable<Object> task = botTask(level);
        Timer wait = new Timer(((Choice) speedBox.getSelectedItem()).value(), event -> {
            if (token != session || !running) {
                return;
            }
            new SwingWorker<Object, Void>() {
                @Override
                protected Object doInBackground() throws Exception {
                    return task.call();
                }

                @Override
                protected void done() {
                    try {
                        deliverBotMove(token, get());
                    } catch (Exception e) {
                        if (token == session && running) {
                            String reason = String.valueOf(e.getMessage());
                            finish(() -> I18n.t("result.boterror", reason));
                        }
                    }
                }
            }.execute();
        });
        wait.setRepeats(false);
        wait.start();
    }

    private void deliverBotMove(int token, Object move) {
        if (token != session || !running) {
            return; // an old game: ignore the answer
        }
        if (move == null) {
            finish(() -> I18n.t("result.botnomove"));
        } else if (paused) {
            pendingBotMove = move; // played when the game is resumed
        } else {
            stepPlayed(playBotMove(move));
        }
    }

    private Level levelOf(int side) {
        if (mode == Mode.BOT_VS_BOT) {
            return (Level) (side == 0 ? whiteLevelBox : blackLevelBox).getSelectedItem();
        }
        return (Level) botLevelBox.getSelectedItem();
    }

    private void finish(Supplier<String> text) {
        running = false;
        clock.stop();
        result = text;
        status = text;
        setBoardInteractive(false);
        updateControls();
        refreshTexts();
        GameLogger.getInstance().log(type.id() + " " + mode.linkId() + " finished: " + text.get());
    }

    // ------------------------------------------------------------------
    // Clock, pause, resign, draw
    // ------------------------------------------------------------------

    private void tick() {
        if (!running || paused) {
            return;
        }
        int side = sideToMove();
        remaining[side]--;
        if (remaining[side] <= 0) {
            remaining[side] = 0;
            finish(() -> I18n.t("result.timeout", sideName(side), sideName(1 - side)));
        } else {
            updateBars();
        }
    }

    private void togglePause() {
        if (!running) {
            return;
        }
        paused = !paused;
        status = paused ? () -> I18n.t("status.paused") : () -> I18n.t("status.progress");
        refreshTexts();
        if (paused) {
            setBoardInteractive(false);
        } else if (pendingBotMove != null) {
            Object move = pendingBotMove;
            pendingBotMove = null;
            stepPlayed(playBotMove(move));
        } else {
            advance();
        }
    }

    private void resign() {
        if (!running || mode == Mode.BOT_VS_BOT) {
            return;
        }
        if (JOptionPane.showConfirmDialog(this, I18n.t("dialog.resign.text"), I18n.t("dialog.resign.title"),
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        int loser = (mode == Mode.BOT_VS_PLAYER) ? humanSide : sideToMove();
        finish(() -> I18n.t("result.resigned", sideName(loser), sideName(1 - loser)));
    }

    private void offerDraw() {
        if (!running || mode == Mode.BOT_VS_BOT) {
            return;
        }
        if (mode == Mode.PLAYER_VS_PLAYER) {
            if (JOptionPane.showConfirmDialog(this, I18n.t("dialog.draw.text"), I18n.t("dialog.draw.title"),
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                finish(() -> I18n.t("result.agreement"));
            }
        } else if (botAcceptsDraw()) {
            finish(() -> I18n.t("result.agreement"));
        } else {
            JOptionPane.showMessageDialog(this, I18n.t("dialog.draw.declined"), I18n.t("dialog.draw.title"),
                    JOptionPane.INFORMATION_MESSAGE);
        }
    }

    // ------------------------------------------------------------------
    // Showing the state
    // ------------------------------------------------------------------

    /** Writes every text again in the current language. */
    private void refreshTexts() {
        for (Runnable relabel : relabelers) {
            relabel.run();
        }
        pauseButton.setText(I18n.t(paused ? "btn.resume" : "btn.pause"));
        titleLabel.setText(type.title() + " - " + mode);
        statusLabel.setText(status.get());
        refreshLog();
        updateBars();
        for (JComboBox<?> box : List.of(modeBox, botLevelBox, whiteLevelBox, blackLevelBox, colorBox, timeBox, speedBox)) {
            box.repaint(); // the items draw their text from I18n
        }
        revalidate();
    }

    private void updateControls() {
        boolean botVsPlayer = mode == Mode.BOT_VS_PLAYER;
        boolean botVsBot = mode == Mode.BOT_VS_BOT;
        botLevelRow.setVisible(botVsPlayer);
        colorRow.setVisible(botVsPlayer);
        whiteLevelRow.setVisible(botVsBot);
        blackLevelRow.setVisible(botVsBot);
        speedRow.setVisible(mode != Mode.PLAYER_VS_PLAYER);
        pauseButton.setEnabled(running);
        resignButton.setEnabled(running && !botVsBot);
        drawButton.setEnabled(running && !botVsBot);
        updateBars();
    }

    private void updateBars() {
        updateBar(topBar, 1 - bottomSide);
        updateBar(bottomBar, bottomSide);
    }

    private void updateBar(PlayerBar bar, int side) {
        boolean bot = isBotSide(side);
        String name;
        if (bot) {
            name = I18n.t("bar.bot", levelOf(side).label());
        } else {
            name = mode == Mode.PLAYER_VS_PLAYER ? I18n.t("bar.player", side + 1) : I18n.t("bar.you");
        }
        name += " (" + sideName(side) + ")";
        boolean active = running && side == sideToMove();
        String text;
        if (!running) {
            text = I18n.t("bar.over");
        } else if (paused) {
            text = I18n.t("status.paused");
        } else if (active) {
            text = I18n.t(bot ? "bar.thinking" : "bar.yourmove");
        } else {
            text = I18n.t("bar.waiting");
        }
        String time = timeLimit > 0 ? String.format("%02d:%02d", remaining[side] / 60, remaining[side] % 60) : "--:--";
        bar.show(bot ? "AI" : "P" + (side + 1), name, text, time, active);
    }

    private void refreshLog() {
        StringBuilder text = new StringBuilder();
        if (pairSteps()) {
            for (int i = 0; i < steps.size(); i += 2) {
                text.append(String.format("%3d. %-10s", i / 2 + 1, steps.get(i)));
                if (i + 1 < steps.size()) {
                    text.append(' ').append(steps.get(i + 1));
                }
                text.append('\n');
            }
        } else {
            for (int i = 0; i < steps.size(); i++) {
                text.append(String.format("%3d. %s%n", i + 1, steps.get(i)));
            }
        }
        String resultText = result.get();
        if (!resultText.isEmpty()) {
            text.append('\n').append(resultText).append('\n');
        }
        log.setText(steps.isEmpty() && resultText.isEmpty() ? I18n.t("steps.empty") : text.toString());
        log.setCaretPosition(log.getDocument().getLength());
        stepsLabel.setText(I18n.t("steps.title", steps.size()));
    }

    // ------------------------------------------------------------------
    // Building the side panel
    // ------------------------------------------------------------------

    private JPanel buildSidePanel() {
        RoundPanel side = new RoundPanel(Theme.PANEL, Theme.LINE, 18);
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(new EmptyBorder(14, 16, 16, 16));
        side.setPreferredSize(new Dimension(340, 600));

        LanguageBar languages = new LanguageBar();
        languages.setAlignmentX(Component.LEFT_ALIGNMENT);
        languages.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        side.add(languages);
        side.add(Box.createRigidArea(new Dimension(0, 6)));
        addLeft(side, titleLabel);
        side.add(Box.createRigidArea(new Dimension(0, 2)));
        addLeft(side, statusLabel);
        side.add(Box.createRigidArea(new Dimension(0, 12)));
        side.add(modeRow);
        side.add(botLevelRow);
        side.add(whiteLevelRow);
        side.add(blackLevelRow);
        side.add(colorRow);
        side.add(timeRow);
        side.add(speedRow);
        side.add(Box.createRigidArea(new Dimension(0, 2)));

        JPanel buttons = new JPanel(new GridLayout(2, 2, 8, 8));
        buttons.setOpaque(false);
        buttons.add(newButton);
        buttons.add(pauseButton);
        buttons.add(resignButton);
        buttons.add(drawButton);
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        side.add(buttons);
        side.add(Box.createRigidArea(new Dimension(0, 14)));
        addLeft(side, stepsLabel);
        side.add(Box.createRigidArea(new Dimension(0, 6)));

        log.setEditable(false);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.setBackground(Theme.BG);
        log.setForeground(Theme.TEXT);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        log.setBorder(new EmptyBorder(8, 10, 8, 10));
        JScrollPane scroll = new JScrollPane(log);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        scroll.getViewport().setBackground(Theme.BG);
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(scroll);
        return side;
    }

    private static void addLeft(JPanel panel, JLabel label) {
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(label);
    }

    /** Sets the text of a button from a key now, and again whenever the language changes. */
    private <T extends AbstractButton> T bind(T button, String key) {
        relabelers.add(() -> button.setText(I18n.t(key)));
        return button;
    }

    /** A small caption (from a key) above a control. */
    private JPanel row(String captionKey, JComponent control) {
        JLabel caption = Theme.label("", Font.PLAIN, 11, Theme.MUTED);
        relabelers.add(() -> caption.setText(I18n.t(captionKey)));
        JPanel panel = new JPanel(new BorderLayout(0, 3));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(0, 0, 10, 0));
        panel.add(caption, BorderLayout.NORTH);
        panel.add(control, BorderLayout.CENTER);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height + 20));
        return panel;
    }
}
