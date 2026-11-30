package frontend;

// DojoGame.java
// The game window (Java Swing). It only shows things and reacts to clicks:
// all the game logic lives in GameEngine / Rules.
//
// Run it from the first_frontend folder:
//   javac -d out frontend/*.java
//   java -cp out frontend.DojoGame

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.JComboBox;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import jade.core.AID;

public class DojoGame {

    /**
     * Match modes supported by the frontend setup wizard.
     *
     * HUMAN_VS_AI mirrors the human participant in MainAgent.
     * AI_VS_AI mirrors the option to watch two discovered PlayerAgents compete.
     */
    private enum MatchMode {
        HUMAN_VS_AI("Human vs AI"),
        AI_VS_AI("AI vs AI");

        private final String label;

        MatchMode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            // Start the JADE bridge; matches require registered backend agents and MainAgent.
            JadeGameBridge.start();
            GameEngine engine = new GameEngine();
            JFrame frame = new JFrame("Dojo Club Penguin");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setContentPane(new GamePanel(engine));
            frame.pack();
            frame.setLocationRelativeTo(null);   // center of the screen
            frame.setVisible(true);
        });
    }

    // ===================================================================== colors

    static final Color BACKGROUND = new Color(0xF3E9D2);
    static final Color HAND_AREA  = new Color(0xE6D3AE);
    static final Color TEXT       = new Color(0x3E2C1C);
    static final Color SUBTEXT    = new Color(0x6B5644);

    static Color cardColor(Card.Color c) {
        switch (c) {
            case RED:    return new Color(0xE53935);
            case ORANGE: return new Color(0xFB8C00);
            case YELLOW: return new Color(0xFDD835);
            default:     return new Color(0x8E24AA);   // VIOLET
        }
    }

    static Color elementTint(Card.Element e) {
        switch (e) {
            case FIRE: return new Color(0xFFE3D9);
            case ICE:  return new Color(0xE8F7FF);
            default:   return new Color(0xDCE6FF);    // WATER
        }
    }

    static Color elementInk(Card.Element e) {
        switch (e) {
            case FIRE: return new Color(0xC62828);
            case ICE:  return new Color(0x0277BD);
            default:   return new Color(0x283593);    // WATER
        }
    }

    // ===================================================================== screen

    /**
     * The whole game screen, top to bottom:
     *   0. Score bar: which game this is + how many games each side has won
     *      Points bar: points in the current match (3 different colors = 1 point)
     *   1. Computer's winning pile
     *   2. Battle area: the two cards played this round + the result
     *   3. Your winning pile
     *   4. Your hand (click a card to play it)
     *   5. New game button
     */
    static class GamePanel extends JPanel {

        private static final int NORMAL_AI_ROUND_DELAY_MS = 500;
        private static final int FAST_AI_ROUND_DELAY_MS = 35;
        private static final int NORMAL_NEXT_MATCH_DELAY_MS = 900;
        private static final int FAST_NEXT_MATCH_DELAY_MS = 100;
        private static final int FAST_SERIES_THRESHOLD = 10;

        private GameEngine engine;
        private boolean aiVsAi;
        private String player1Name;
        private String player2Name;
        private MatchMode selectedMode = MatchMode.HUMAN_VS_AI;
        private GameEngine.Strategy firstStrategy = GameEngine.Strategy.RANDOM;
        private GameEngine.Strategy secondStrategy = GameEngine.Strategy.RANDOM;
        private Timer aiTimer;

        private final JPanel computerPile = pileRow();
        private final JPanel playerPile = pileRow();
        private final JPanel hand = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 10));
        private final JPanel computerSlot = cardSlot();
        private final JPanel playerSlot = cardSlot();
        private final JLabel roundLabel = label("Round 0", 14, false, SUBTEXT);
        private final JLabel resultLabel =
                label("Select backend agents and click Apply.", 18, true, TEXT);
        private final JLabel scoreLabel = label("", 16, true, Color.WHITE);
        private final JLabel pointsLabel = label("", 16, true, TEXT);

        // Points in the current match. A player scores a point when their pile has
        // 3 different colors (Rules.isWin); the first to pointsToWin wins the match.
        // MainAgent sends GUI_SCORE#session#match#<player 1 points>#<player 2 points>.
        private int player1Points = 0;
        private int player2Points = 0;
        private final int pointsToWin = loadPointsToWin();   // 0 = unknown
        private String lastRoundMessage = "";

        // Counted across games, while the window stays open
        private int gameNumber = 1;
        private int playerWins = 0;
        private int computerWins = 0;
        private int draws = 0;
        private int targetMatches = 1;
        private int completedMatches = 0;
        private int[] seriesWins = {0, 0, 0};
        private int autoAdvanceRound = 0;
        private boolean currentMatchCounted = false;
        private AID jadeFirstAID;
        private AID jadeSecondAID;
        private boolean awaitingExternalPlay = false;
        private boolean mainAgentMode = false;
        private boolean remoteSeriesActive = false;
        private String remoteSession;
        private int remoteMatchNumber;
        private int remoteRoundNumber;
        private final JadeGameBridge.GuiEventListener mainAgentListener =
                content -> SwingUtilities.invokeLater(() -> handleMainAgentEvent(content));

        GamePanel(GameEngine engine) {
            this(engine, false, GameEngine.Strategy.RANDOM, GameEngine.Strategy.RANDOM);
        }

        /**
         * Builds the board for a configured match.
         *
         * @param engine shared game rules and strategy implementation
         * @param aiVsAi true when both participants are AI-controlled
         * @param firstStrategy strategy for the side labelled Player 1
         * @param secondStrategy strategy for the side labelled Player 2
         */
        GamePanel(GameEngine engine, boolean aiVsAi,
                  GameEngine.Strategy firstStrategy,
                  GameEngine.Strategy secondStrategy) {
            this.engine = engine;
            this.aiVsAi = aiVsAi;
            this.firstStrategy = firstStrategy;
            this.secondStrategy = secondStrategy;
            this.selectedMode = aiVsAi ? MatchMode.AI_VS_AI : MatchMode.HUMAN_VS_AI;
            // Display names: the opponent is simply "AI" ("AI 1" / "AI 2" when two AIs play)
            this.player1Name = aiVsAi ? "AI 1" : "AI";
            this.player2Name = aiVsAi
                    ? "AI 2"
                    : "You";
            engine.beginExternalMatch();
            JadeGameBridge.addGuiEventListener(mainAgentListener);
            buildBoard();
        }

        /**
         * Builds or rebuilds the complete board after a configuration dropdown
         * changes. The setup controls remain visible above the game while the
         * board layout, participant names, and AI timer are updated together.
         */
        private void buildBoard() {
            if (aiTimer != null) {
                aiTimer.stop();
            }
            removeAll();
            setLayout(new BorderLayout(0, 10));
            setBackground(BACKGROUND);
            setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
            // Reserve enough height for the full three-line series summary without layout jumps.
            resultLabel.setPreferredSize(new Dimension(520, 76));
            resultLabel.setMaximumSize(new Dimension(520, 76));

            JPanel top = new JPanel(new BorderLayout(0, 10));
            top.setOpaque(false);
            JPanel header = new JPanel();
            header.setOpaque(false);
            header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
            header.add(configurationBar());
            header.add(Box.createVerticalStrut(4));
            header.add(scoreBar());
            header.add(Box.createVerticalStrut(4));
            header.add(pointsBar());
            top.add(header, BorderLayout.NORTH);
            top.add(section(player1Name, computerPile), BorderLayout.CENTER);
            add(top, BorderLayout.NORTH);
            add(battleArea(), BorderLayout.CENTER);

            JPanel bottom = new JPanel();
            bottom.setOpaque(false);
            bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
            bottom.add(section(aiVsAi ? player2Name + " pile" : "Your pile", playerPile));
            bottom.add(Box.createVerticalStrut(10));

            hand.setBackground(HAND_AREA);
            bottom.add(section(aiVsAi
                    ? "AI hands are played automatically"
                    : "Your hand (click a card to play it)", hand));
            bottom.add(Box.createVerticalStrut(10));

            JButton newGame = new JButton("New game");
            newGame.setAlignmentX(Component.LEFT_ALIGNMENT);
            newGame.setFont(newGame.getFont().deriveFont(Font.BOLD, 14f));
            newGame.addActionListener(e -> startNewGame());
            bottom.add(newGame);

            add(bottom, BorderLayout.SOUTH);
            refreshBoard();

            // AI-versus-AI matches are animated with a Swing Timer. The timer is
            // stopped automatically when the engine reaches a terminal state.
            // Large series use a short delay so they complete much faster while
            // still allowing the board to show each round.
            if (aiVsAi && !mainAgentMode) {
                int roundDelay = getAIRoundDelay();
                aiTimer = new Timer(roundDelay, e -> {
                    if (engine.isOver()) {
                        aiTimer.stop();
                    } else {
                        playAIRound();
                    }
                });
                aiTimer.setInitialDelay(roundDelay);
                aiTimer.start();
            }
        }

        /**
         * Keeps single matches at the original animation pace, but speeds up
         * AI series from ten matches onward to avoid long waits.
         */
        private int getAIRoundDelay() {
            return targetMatches >= FAST_SERIES_THRESHOLD
                    ? FAST_AI_ROUND_DELAY_MS
                    : NORMAL_AI_ROUND_DELAY_MS;
        }

        /** Uses a shorter pause between matches when the configured series is large. */
        private int getNextMatchDelay() {
            return targetMatches >= FAST_SERIES_THRESHOLD
                    ? FAST_NEXT_MATCH_DELAY_MS
                    : NORMAL_NEXT_MATCH_DELAY_MS;
        }

        /**
         * Creates the in-game match configuration controls.
         *
         * Mode and registered backend-agent selections stay in dropdowns above the
         * board. Applying a valid configuration starts a fresh MainAgent-owned series.
         */
        private void fillAgentChoices(JComboBox<Object> box) {
            refreshAgentChoices(box, null);
        }

        /** Rebuilds a choice list using registered backend agents only. */
        private void refreshAgentChoices(JComboBox<Object> box, Object previousChoice) {
            box.removeAllItems();
            List<JadeGameBridge.DiscoveredAgent> agents =
                    JadeGameBridge.getDiscoveredAgents();
            if (agents.isEmpty()) {
                box.addItem("No backend agents found");
                return;
            }

            for (JadeGameBridge.DiscoveredAgent agent : agents) {
                box.addItem(agent);
            }
            if (previousChoice instanceof JadeGameBridge.DiscoveredAgent) {
                AID previousAID = ((JadeGameBridge.DiscoveredAgent) previousChoice).aid;
                for (int i = 0; i < box.getItemCount(); i++) {
                    Object item = box.getItemAt(i);
                    if (item instanceof JadeGameBridge.DiscoveredAgent
                            && ((JadeGameBridge.DiscoveredAgent) item).aid.equals(previousAID)) {
                        box.setSelectedIndex(i);
                        return;
                    }
                }
            }
            if (box.getSelectedIndex() < 0) box.setSelectedIndex(0);
        }

        /** Converts a discovered JADE strategy name to the local engine enum. */
        private GameEngine.Strategy strategyFromChoice(Object choice) {
            if (choice instanceof GameEngine.Strategy) {
                return (GameEngine.Strategy) choice;
            }
            if (choice instanceof JadeGameBridge.DiscoveredAgent) {
                JadeGameBridge.DiscoveredAgent agent =
                        (JadeGameBridge.DiscoveredAgent) choice;
                for (GameEngine.Strategy strategy : GameEngine.Strategy.values()) {
                    if (strategy.getBackendName().equalsIgnoreCase(agent.strategy)) {
                        return strategy;
                    }
                }
            }
            return GameEngine.Strategy.RANDOM;
        }

        /** Returns a real JADE agent AID for a discovered dropdown choice. */
        private AID aidFromChoice(Object choice) {
            if (choice instanceof JadeGameBridge.DiscoveredAgent) {
                return ((JadeGameBridge.DiscoveredAgent) choice).aid;
            }
            return null;
        }

        private String nameFromChoice(Object choice, GameEngine.Strategy fallback) {
            if (choice instanceof JadeGameBridge.DiscoveredAgent) {
                return ((JadeGameBridge.DiscoveredAgent) choice).name;
            }
            return "AI " + fallback.getBackendName();
        }

        /**
         * Starts a backend-owned match series. The local engine is only a display
         * model in this mode; MainAgent deals cards and determines every result.
         */
        private void startRemoteSeries() {
            JadeGameBridge bridge = JadeGameBridge.getInstance();
            if (bridge == null) {
                resultLabel.setText("JADE bridge is unavailable");
                refreshBoard();
                return;
            }
            try {
                engine.beginExternalMatch();
                remoteSession = bridge.startMainAgentSeries(
                        !aiVsAi, jadeFirstAID, jadeSecondAID, targetMatches);
                remoteSeriesActive = true;
                awaitingExternalPlay = false;
                resultLabel.setText("Waiting for MainAgent...");
                refreshBoard();
            } catch (RuntimeException e) {
                remoteSeriesActive = false;
                resultLabel.setText("Unable to start MainAgent series: " + e.getMessage());
                refreshBoard();
            }
        }

        private JPanel configurationBar() {
            JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
            bar.setOpaque(false);

            JComboBox<MatchMode> modeBox = new JComboBox<>(MatchMode.values());
            JComboBox<Object> firstBox = new JComboBox<>();
            JComboBox<Object> secondBox = new JComboBox<>();
            fillAgentChoices(firstBox);
            fillAgentChoices(secondBox);
            JSpinner matchesSpinner = new JSpinner(
                    new SpinnerNumberModel(targetMatches, 1, 1000000, 1));
            JButton refreshAgents = new JButton("Refresh agents");
            JButton apply = new JButton("Apply");

            modeBox.setSelectedItem(selectedMode);
            secondBox.setEnabled(selectedMode == MatchMode.AI_VS_AI);

            modeBox.addActionListener(e ->
                    secondBox.setEnabled(modeBox.getSelectedItem() == MatchMode.AI_VS_AI));
            refreshAgents.addActionListener(e -> {
                Object previousFirst = firstBox.getSelectedItem();
                Object previousSecond = secondBox.getSelectedItem();
                JadeGameBridge.requestDiscoveryRefresh();
                Timer refreshTimer = new Timer(150, event -> {
                    refreshAgentChoices(firstBox, previousFirst);
                    refreshAgentChoices(secondBox, previousSecond);
                    ((Timer) event.getSource()).stop();
                });
                refreshTimer.setRepeats(false);
                refreshTimer.start();
            });
            apply.addActionListener(e -> {
                if (mainAgentMode && remoteSeriesActive) {
                    JOptionPane.showMessageDialog(this,
                            "Wait for the current MainAgent series to finish before changing settings.",
                            "Series in progress", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }

                MatchMode requestedMode = (MatchMode) modeBox.getSelectedItem();
                Object firstChoice = firstBox.getSelectedItem();
                Object secondChoice = secondBox.getSelectedItem();
                boolean firstIsJadeAgent =
                        firstChoice instanceof JadeGameBridge.DiscoveredAgent;
                boolean secondIsJadeAgent =
                        secondChoice instanceof JadeGameBridge.DiscoveredAgent;
                boolean requestedAiVsAi = requestedMode == MatchMode.AI_VS_AI;
                if (!firstIsJadeAgent || (requestedAiVsAi && !secondIsJadeAgent)) {
                    JOptionPane.showMessageDialog(this,
                            "Select registered backend PlayerAgents. Start the JADE backend, then press Refresh agents.",
                            "Backend agents required", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                if (requestedAiVsAi
                        && aidFromChoice(firstChoice).equals(aidFromChoice(secondChoice))) {
                    JOptionPane.showMessageDialog(this,
                            "Select two different backend PlayerAgents for AI vs AI.",
                            "Duplicate agent selection", JOptionPane.WARNING_MESSAGE);
                    return;
                }

                selectedMode = requestedMode;
                aiVsAi = requestedAiVsAi;
                mainAgentMode = true;
                jadeFirstAID = aidFromChoice(firstChoice);
                jadeSecondAID = aiVsAi ? aidFromChoice(secondChoice) : null;
                firstStrategy = strategyFromChoice(firstChoice);
                secondStrategy = strategyFromChoice(secondChoice);
                // Show "AI" instead of the agent's JADE name (p1, p4, ...)
                player1Name = aiVsAi ? "AI 1" : "AI";
                player2Name = aiVsAi ? "AI 2" : "You";
                targetMatches = ((Number) matchesSpinner.getValue()).intValue();

                engine = new GameEngine(
                        new java.util.Random(),
                        firstStrategy,
                        aiVsAi ? secondStrategy : GameEngine.Strategy.RANDOM);
                gameNumber = 1;
                playerWins = 0;
                computerWins = 0;
                draws = 0;
                completedMatches = 0;
                seriesWins = new int[] {0, 0, 0};
                currentMatchCounted = false;
                awaitingExternalPlay = false;
                remoteSeriesActive = false;
                remoteMatchNumber = 0;
                remoteRoundNumber = 0;
                computerSlot.removeAll();
                playerSlot.removeAll();
                roundLabel.setText("Round 0");
                engine.beginExternalMatch();
                resultLabel.setText("Connecting to MainAgent...");
                buildBoard();
                if (JadeGameBridge.getMainAgentAID() == null) {
                    JOptionPane.showMessageDialog(this,
                            "The MainAgent controller has not been discovered. Start it, refresh agents, and try again.",
                            "MainAgent unavailable", JOptionPane.ERROR_MESSAGE);
                    resultLabel.setText("MainAgent unavailable - refresh agents to retry.");
                    refreshBoard();
                    return;
                }
                startRemoteSeries();
            });

            bar.add(new JLabel("Mode"));
            bar.add(modeBox);
            bar.add(new JLabel("Player 1"));
            bar.add(firstBox);
            bar.add(new JLabel("Player 2"));
            bar.add(secondBox);
            bar.add(new JLabel("Matches"));
            bar.add(matchesSpinner);
            bar.add(refreshAgents);
            bar.add(apply);
            return bar;
        }

        // ------------------------------------------------------------- actions

        void startNewGame() {
            if (!mainAgentMode) {
                resultLabel.setText("Select backend agents and click Apply first.");
                refreshBoard();
                return;
            }
            if (remoteSeriesActive) {
                resultLabel.setText("The MainAgent series is still running.");
                return;
            }
            gameNumber = 1;
            playerWins = 0;
            computerWins = 0;
            draws = 0;
            completedMatches = 0;
            seriesWins = new int[] {0, 0, 0};
            currentMatchCounted = false;
            startRemoteSeries();
        }

        /**
         * Schedules the next match in a configured series. AI-versus-AI matches
         * advance automatically; human matches require the existing New game button.
         * A final match leaves the board in its completed state and prints totals.
         */
        private void scheduleNextMatch() {
            if (completedMatches >= targetMatches) {
                if (aiTimer != null) aiTimer.stop();
                return;
            }
            if (aiVsAi) {
                if (autoAdvanceRound == 0) {
                    autoAdvanceRound++;
                    Timer next = new Timer(getNextMatchDelay(), e -> {
                        autoAdvanceRound = 0;
                        if (engine.isOver() && completedMatches < targetMatches) {
                            gameNumber++;
                            engine.newGame();
                            currentMatchCounted = false;
                            computerSlot.removeAll();
                            playerSlot.removeAll();
                            resultLabel.setText("AI match " + (completedMatches + 1)
                                    + "/" + targetMatches + " started");
                            refreshBoard();
                            if (aiTimer != null) aiTimer.restart();
                        }
                    });
                    next.setRepeats(false);
                    next.start();
                }
            }
        }

        /**
         * Executes one complete round in AI-versus-AI mode. The engine receives
         * no human card index and asks both configured strategies to select a card.
         * The board rendering is shared with human-versus-AI play.
         */
        void playAIRound() {
            if (mainAgentMode || engine.isOver()) {
                return;
            }
            GameEngine.RoundResult r = engine.playAIRound();
            displayRoundResult(r);
        }

        void playCard(int index) {
            if (!mainAgentMode) {
                resultLabel.setText("Select backend agents and click Apply first.");
                refreshBoard();
                return;
            }
            if (engine.isOver() || awaitingExternalPlay) {
                return;
            }
            JadeGameBridge bridge = JadeGameBridge.getInstance();
            if (bridge == null || remoteSession == null) {
                resultLabel.setText("The MainAgent connection is unavailable.");
                return;
            }
            awaitingExternalPlay = true;
            resultLabel.setText("Waiting for MainAgent...");
            try {
                bridge.submitHumanPlay(
                        remoteSession, remoteMatchNumber, remoteRoundNumber, index);
            } catch (RuntimeException e) {
                awaitingExternalPlay = false;
                resultLabel.setText("Unable to submit play: " + e.getMessage());
            }
            refreshBoard();
        }

        /**
         * Applies an event emitted by MainAgent. These events are authoritative:
         * the frontend only updates its display model and never resolves a remote
         * round independently.
         */
        private void handleMainAgentEvent(String content) {
            if (content == null) return;
            String[] parts = content.split("#", -1);
            if (parts.length < 2) return;
            if (!parts[1].isEmpty()
                    && (remoteSession == null || !remoteSession.equals(parts[1]))) {
                return;
            }

            try {
                switch (parts[0]) {
                    case "GUI_SERIES_STARTED":
                        if (parts.length != 5) return;
                        targetMatches = Integer.parseInt(parts[2]);
                        // parts[3] / parts[4] are the JADE agent names; we keep the
                        // display names "AI" / "You" (or "AI 1" / "AI 2") instead.
                        remoteSeriesActive = true;
                        refreshBoard();
                        break;

                    case "GUI_MATCH_STARTED":
                        if (parts.length != 6) return;
                        remoteMatchNumber = Integer.parseInt(parts[2]);
                        gameNumber = remoteMatchNumber;
                        currentMatchCounted = false;
                        player1Points = 0;
                        player2Points = 0;
                        engine.beginExternalMatch();
                        computerSlot.removeAll();
                        playerSlot.removeAll();
                        resultLabel.setText("Match " + parts[2] + "/" + parts[3] + " started");
                        refreshBoard();
                        break;

                    case "GUI_TURN":
                        if (parts.length != 7) return;
                        remoteMatchNumber = Integer.parseInt(parts[2]);
                        remoteRoundNumber = Integer.parseInt(parts[3]);
                        engine.applyExternalTurn(
                                parseCards(parts[4]),
                                parseCards(parts[5]),
                                parseCards(parts[6]),
                                remoteRoundNumber);
                        awaitingExternalPlay = false;
                        resultLabel.setText("Your turn - choose a card");
                        refreshBoard();
                        break;

                    case "GUI_ROUND":
                        if (parts.length != 13) return;
                        remoteMatchNumber = Integer.parseInt(parts[2]);
                        remoteRoundNumber = Integer.parseInt(parts[3]);
                        Card computerCard = parseOptionalCard(parts[4]);
                        Card playerCard = parseOptionalCard(parts[5]);
                        Rules.Result result = "NONE".equals(parts[6])
                                ? null : Rules.Result.valueOf(parts[6]);
                        GameEngine.RoundResult round = engine.applyExternalRound(
                                remoteRoundNumber,
                                computerCard,
                                playerCard,
                                result,
                                parseCards(parts[9]),
                                parseCards(parts[7]),
                                parseCards(parts[8]),
                                Boolean.parseBoolean(parts[10]),
                                Integer.parseInt(parts[11]),
                                Boolean.parseBoolean(parts[12]));
                        awaitingExternalPlay = false;
                        displayRoundResult(round);
                        break;

                    case "GUI_SCORE": {
                        if (parts.length != 5) return;
                        if (Integer.parseInt(parts[2]) != remoteMatchNumber) return;
                        int newP1 = Integer.parseInt(parts[3]);
                        int newP2 = Integer.parseInt(parts[4]);
                        String scorer = newP1 > player1Points ? player1Name
                                : newP2 > player2Points ? player2Name : null;
                        player1Points = newP1;
                        player2Points = newP2;
                        // The match-over message is more important: only announce
                        // the point while the match is still going.
                        if (scorer != null && !engine.isOver()) {
                            String who = (!aiVsAi && scorer.equals(player2Name)) ? "You score" : scorer + " scores";
                            resultLabel.setText("<html><center>" + lastRoundMessage + "<br>"
                                    + "\u2605 " + who + " a point! (pile reset)</center></html>");
                        }
                        refreshBoard();
                        break;
                    }

                    case "GUI_PROGRESS":
                        if (parts.length != 7) return;
                        completedMatches = Integer.parseInt(parts[2]);
                        targetMatches = Integer.parseInt(parts[3]);
                        seriesWins = new int[] {
                                Integer.parseInt(parts[4]),
                                Integer.parseInt(parts[5]),
                                Integer.parseInt(parts[6])
                        };
                        draws = seriesWins[0];
                        computerWins = seriesWins[1];
                        playerWins = seriesWins[2];
                        refreshBoard();
                        break;

                    case "GUI_SERIES_DONE":
                        if (parts.length != 6) return;
                        completedMatches = Integer.parseInt(parts[2]);
                        targetMatches = completedMatches;
                        seriesWins = new int[] {
                                Integer.parseInt(parts[3]),
                                Integer.parseInt(parts[4]),
                                Integer.parseInt(parts[5])
                        };
                        draws = seriesWins[0];
                        computerWins = seriesWins[1];
                        playerWins = seriesWins[2];
                        remoteSeriesActive = false;
                        awaitingExternalPlay = false;
                        int decided = playerWins + computerWins;
                        String stats = decided == 0
                                ? "No decided matches"
                                : String.format("Decided matches: %s %.1f%% - %s %.1f%%",
                                        player1Name, 100.0 * computerWins / decided,
                                        player2Name, 100.0 * playerWins / decided);
                        resultLabel.setText("<html><center>Series complete: "
                                + completedMatches + " matches<br>"
                                + player1Name + ": " + computerWins + ", "
                                + player2Name + ": " + playerWins + ", draws: "
                                + draws + "<br>" + stats + "</center></html>");
                        refreshBoard();
                        break;

                    case "GUI_ERROR":
                        awaitingExternalPlay = false;
                        resultLabel.setText(parts.length > 2
                                ? parts[2] : "MainAgent rejected the request");
                        refreshBoard();
                        break;

                    case "GUI_REJECTED":
                        remoteSeriesActive = false;
                        awaitingExternalPlay = false;
                        resultLabel.setText(parts.length > 2
                                ? parts[2] : "MainAgent rejected the request");
                        refreshBoard();
                        break;

                    default:
                        break;
                }
            } catch (IllegalArgumentException e) {
                remoteSeriesActive = false;
                awaitingExternalPlay = false;
                resultLabel.setText("Invalid event from MainAgent: " + e.getMessage());
                refreshBoard();
            }
        }

        /** Parses the comma-separated card representation shared with backend ACL. */
        private List<Card> parseCards(String cards) {
            if (cards == null || cards.isEmpty()) return Collections.emptyList();
            List<Card> parsed = new ArrayList<>();
            for (String card : cards.split(",")) {
                parsed.add(Card.parse(card));
            }
            return parsed;
        }

        /** The backend sends NONE when a participant has no card to play. */
        private Card parseOptionalCard(String card) {
            return "NONE".equals(card) ? null : Card.parse(card);
        }

        /**
         * Updates the battle slots and result text from a shared RoundResult.
         * Centralizing this rendering prevents human and AI match modes from
         * interpreting round outcomes differently.
         */
        private void displayRoundResult(GameEngine.RoundResult r) {
            computerSlot.removeAll();
            playerSlot.removeAll();
            if (r.computerCard != null) {
                computerSlot.add(new CardView(r.computerCard, CardView.BIG));
            }
            if (r.playerCard != null) {
                playerSlot.add(new CardView(r.playerCard, CardView.BIG));
            }

            String message = "No cards were played this round.";
            if (r.result != null) {
                switch (r.result) {
                    case YOU:
                        message = aiVsAi ? player2Name + " wins the round!" : "You win the round!";
                        break;
                    case ENEMY:
                        message = player1Name + " wins the round!";
                        break;
                    default:
                        message = "Tie!";
                        break;
                }
            }
            if (engine.isOver()) {
                if (engine.getWinner() == GameEngine.PLAYER) {
                    playerWins++;
                    seriesWins[2]++;
                    message = aiVsAi
                            ? player2Name + " wins the match!"
                            : "You win the match!";
                } else if (engine.getWinner() == GameEngine.COMPUTER) {
                    computerWins++;
                    seriesWins[1]++;
                    message = player1Name + " wins the match...";
                } else {
                    draws++;
                    seriesWins[0]++;
                    message = engine.isExhausted()
                            ? "Draw: the deck and both hands are empty"
                            : "No winner after " + GameEngine.MAX_ROUNDS + " rounds";
                }
                if (!currentMatchCounted) {
                    currentMatchCounted = true;
                    if (!mainAgentMode) {
                        engine.onMatchOver(engine.getWinner());
                        completedMatches++;
                        scheduleNextMatch();
                    }
                }
                message = "<html><center>" + message
                        + (mainAgentMode
                                ? "<br>Waiting for MainAgent series progress"
                                : "<br>Press New game to play again")
                        + "</center></html>";
            }
            lastRoundMessage = message;
            resultLabel.setText(message);
            refreshBoard();
        }

        // ------------------------------------------------------------- drawing

        /** Redraws the round number, both piles and your hand. */
        private void refreshBoard() {
            String score = "Game " + gameNumber + "     |     Games won: "
                    + player2Name + " " + playerWins
                    + "  -  " + computerWins + " " + player1Name;
            if (draws > 0) {
                score += "  (" + draws + (draws == 1 ? " draw)" : " draws)");
            }
            if (targetMatches > 1) {
                score += "     |     Series " + completedMatches + "/" + targetMatches;
                if (completedMatches == targetMatches) {
                    score += "     |     Totals: " + player1Name + " " + seriesWins[1]
                            + " - " + seriesWins[2] + " " + player2Name
                            + ", draws " + seriesWins[0];
                }
            }
            scoreLabel.setText(score);
            pointsLabel.setText("<html>Points" + (pointsToWin > 0 ? " (first to " + pointsToWin + ")" : "")
                    + ":&nbsp;&nbsp;&nbsp;" + player2Name + " " + pointsText(player2Points)
                    + "&nbsp;&nbsp;&nbsp;|&nbsp;&nbsp;&nbsp;" + player1Name + " " + pointsText(player1Points)
                    + "</html>");
            roundLabel.setText("Round " + engine.getRound());
            fillPile(computerPile, engine.getComputerPile());
            fillPile(playerPile, engine.getPlayerPile());

            hand.removeAll();
            List<Card> cards = engine.getPlayerHand();
            for (int i = 0; i < cards.size(); i++) {
                CardView view = new CardView(cards.get(i), CardView.MEDIUM);
                if (engine.isOver() || aiVsAi || awaitingExternalPlay) {
                    view.setFaded(true);   // greyed out: the match is finished
                } else {
                    final int index = i;
                    view.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    view.setToolTipText("Play " + cards.get(i));
                    view.addMouseListener(new MouseAdapter() {
                        @Override
                        public void mouseClicked(MouseEvent e) {
                            playCard(index);
                        }
                    });
                }
                hand.add(view);
            }
            revalidate();
            repaint();
        }

        private void fillPile(JPanel pile, List<Card> cards) {
            pile.removeAll();
            for (Card c : cards) {
                pile.add(new CardView(c, CardView.SMALL));
            }
        }

        /** Dark bar at the very top: match number and accumulated player scores. */
        private JPanel scoreBar() {
            JPanel bar = new JPanel(new BorderLayout());
            bar.setBackground(new Color(0x5D4037));
            bar.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            bar.add(scoreLabel, BorderLayout.CENTER);
            return bar;
        }

        /** Light bar under the score bar: points in the current match, e.g. "You ●●○○○ 2". */
        private JPanel pointsBar() {
            JPanel bar = new JPanel(new BorderLayout());
            bar.setBackground(new Color(0xE6D3AE));
            bar.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
            bar.add(pointsLabel, BorderLayout.CENTER);
            return bar;
        }

        /** Filled dots for points won, empty dots for points still needed, then the number. */
        private String pointsText(int points) {
            if (pointsToWin <= 0 || pointsToWin > 10) {
                return String.valueOf(points);   // unknown or too many to draw as dots
            }
            StringBuilder dots = new StringBuilder("<font color='#C62828'>");
            for (int i = 0; i < pointsToWin; i++) {
                if (i == points) dots.append("</font><font color='#A1887F'>");
                dots.append(i < points ? "\u25CF" : "\u25CB");
            }
            return dots.append("</font> ").append(points).toString();
        }

        /**
         * Reads match.pointsToWin from the backend's game.properties so the GUI can show
         * "first to N". Looks in: -Ddojo.config, the current folder, and the backend folder.
         * Returns 0 if no file is found (the points are still shown, just without "first to").
         */
        private static int loadPointsToWin() {
            List<String> candidates = new ArrayList<>();
            String configured = System.getProperty("dojo.config");
            if (configured != null) candidates.add(configured);
            candidates.add("game.properties");
            candidates.add("../Backend_second_upgrade/game.properties");
            candidates.add("Backend_second_upgrade/game.properties");
            for (String candidate : candidates) {
                Path path = Paths.get(candidate);
                if (!Files.isRegularFile(path)) continue;
                Properties properties = new Properties();
                try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    properties.load(reader);
                    String value = properties.getProperty("match.pointsToWin");
                    if (value != null) return Math.max(0, Integer.parseInt(value.trim()));
                } catch (IOException | NumberFormatException e) {
                    // Try the next location; the GUI works without this number.
                }
            }
            return 0;
        }

        private JPanel battleArea() {
            JPanel area = new JPanel();
            area.setOpaque(false);
            area.setLayout(new BoxLayout(area, BoxLayout.Y_AXIS));

            roundLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            resultLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

            JPanel duel = new JPanel(new FlowLayout(FlowLayout.CENTER, 24, 0));
            duel.setOpaque(false);
            duel.add(namedSlot(player1Name, computerSlot));
            duel.add(label("VS", 24, true, TEXT));
            duel.add(namedSlot(player2Name, playerSlot));

            area.setBorder(BorderFactory.createEmptyBorder(16, 0, 16, 0));
            area.add(Box.createVerticalGlue());
            area.add(roundLabel);
            area.add(Box.createVerticalStrut(8));
            area.add(duel);
            area.add(Box.createVerticalStrut(12));
            area.add(resultLabel);
            area.add(Box.createVerticalGlue());
            return area;
        }

        // ------------------------------------------------------------- small helpers

        private static JPanel pileRow() {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            row.setOpaque(false);
            return row;
        }

        private static JPanel cardSlot() {
            JPanel slot = new JPanel(new BorderLayout());
            slot.setOpaque(false);
            slot.setPreferredSize(CardView.BIG);
            return slot;
        }

        private static JPanel namedSlot(String name, JPanel slot) {
            JPanel box = new JPanel(new BorderLayout(0, 4));
            box.setOpaque(false);
            box.add(label(name, 14, false, TEXT), BorderLayout.NORTH);
            box.add(slot, BorderLayout.CENTER);
            return box;
        }

        /** A bold title with something under it. */
        private static JPanel section(String title, JComponent content) {
            JPanel box = new JPanel(new BorderLayout(0, 4));
            box.setOpaque(false);
            box.setAlignmentX(Component.LEFT_ALIGNMENT);
            box.add(label(title, 15, true, TEXT), BorderLayout.NORTH);
            if (content == null) {
                return box;
            }
            if (content.getLayout() instanceof FlowLayout
                    && ((FlowLayout) content.getLayout()).getAlignment() == FlowLayout.LEFT) {
                // piles can get long: let them scroll sideways
                JScrollPane scroll = new JScrollPane(content,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
                scroll.setBorder(null);
                scroll.setOpaque(false);
                scroll.getViewport().setOpaque(false);
                scroll.setPreferredSize(new Dimension(100, CardView.SMALL.height + 26));   // room for the scrollbar
                box.add(scroll, BorderLayout.CENTER);
            } else {
                box.add(content, BorderLayout.CENTER);
            }
            return box;
        }

        private static JLabel label(String text, int size, boolean bold, Color color) {
            JLabel l = new JLabel(text, SwingConstants.CENTER);
            l.setFont(new Font("SansSerif", bold ? Font.BOLD : Font.PLAIN, size));
            l.setForeground(color);
            return l;
        }
    }

    // ===================================================================== one card

    /**
     * One card drawn as a rounded box:
     *   border = card color (red / orange / yellow / violet)
     *   fill   = element tint, with the element name on top
     *   number = big in the middle (a star marks special cards, 10+)
     */
    static class CardView extends JComponent {

        static final Dimension SMALL  = new Dimension(44, 60);
        static final Dimension MEDIUM = new Dimension(84, 118);
        static final Dimension BIG    = new Dimension(100, 140);

        private final Card card;
        private boolean faded;

        CardView(Card card, Dimension size) {
            this.card = card;
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(size);
        }

        void setFaded(boolean faded) {
            this.faded = faded;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            boolean small = w < 60;
            int border = small ? 3 : 5;
            int arc = small ? 8 : 14;

            // fill + colored border
            g2.setColor(elementTint(card.element));
            g2.fillRoundRect(0, 0, w - 1, h - 1, arc, arc);
            g2.setColor(cardColor(card.color));
            g2.setStroke(new BasicStroke(border));
            g2.drawRoundRect(border / 2, border / 2, w - border, h - border, arc, arc);

            // element name on top
            String element = small ? card.element.name().substring(0, 1) : card.element.name();
            g2.setColor(elementInk(card.element));
            g2.setFont(new Font("SansSerif", Font.BOLD, small ? 11 : 13));
            drawCentered(g2, element, w, small ? h / 3 + 2 : h / 4 + 4);

            // big number in the middle
            String number = card.isSpecial() ? card.value + "★" : String.valueOf(card.value);
            g2.setColor(new Color(0x2B2B2B));
            g2.setFont(new Font("SansSerif", Font.BOLD, small ? 18 : (w >= 100 ? 40 : 34)));
            drawCentered(g2, number, w, small ? h - 12 : h * 2 / 3 + 8);

            if (faded) {
                g2.setColor(new Color(255, 255, 255, 150));
                g2.fillRoundRect(0, 0, w - 1, h - 1, arc, arc);
            }
            g2.dispose();
        }

        private static void drawCentered(Graphics2D g2, String text, int width, int baseline) {
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (width - fm.stringWidth(text)) / 2, baseline);
        }
    }
}
