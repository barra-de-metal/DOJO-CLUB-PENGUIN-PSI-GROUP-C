import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.SimpleBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.concurrent.ThreadLocalRandom;

import java.io.PrintStream;
import java.util.ArrayList;

public class MainAgent extends Agent {

    /**
     * This agent acts as the central coordinator of the repeated prisoner's dilemma matches.
     * It discovers players, sends setup information, runs games, and updates the GUI.
     */

    // Reference to the graphical interface.
    private GUI gui;
    // List of players registered in the directory facilitator.
    private AID[] playerAgents;


    // Active configuration used in the current game series.
    private int P = 3;
    private int R = 10;
    private float N = 0.1f;

    // Control flags that manage pause/resume and game execution state.
    private volatile boolean gameStopped = false;
    private volatile boolean gameRunning = false;
    private int gamesPlayed = 0;

    @Override
    protected void setup() {
        // Create and attach the GUI before continuing.
        gui = new GUI(this);
        System.setOut(new PrintStream(gui.getLoggingOutputStream()));

        // Discover registered players and initialize the interface.
        setInicialPlayers();
        gui.logLine("Agent " + getAID().getName() + " is ready.");
    }

    // Searches the DF (yellow pages) for agents registered as players and updates the GUI list.
    public int setInicialPlayers() {
        if (gameRunning) {
            gui.showBlockedResetMessage("modify players");
            gui.logLine("Cannot reset players while a game is running.");
            return -1;
        }
        gui.logLine("Setting initial player list");
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        template.addServices(sd);
        try {
            DFAgentDescription[] result = DFService.search(this, template);
            if (result.length > 0) {
                gui.logLine("Found " + result.length + " players");
            }
            playerAgents = new AID[result.length];
            for (int i = 0; i < result.length; ++i) {
                playerAgents[i] = result[i].getName();
            }
        } catch (FIPAException fe) {
            gui.logLine(fe.getMessage());
        }

        String[] playerNames = new String[playerAgents.length];
        for (int i = 0; i < playerAgents.length; i++) {
            playerNames[i] = playerAgents[i].getName();
        }

        gamesPlayed=0;
        gui.setPlayersUI(playerNames);
        gui.resetGameHistory();
        refreshGameInfo();
        gui.logLine("Initial player list set");
        return 0;
    }

    // Removes a player from the active list and refreshes the UI state.
    public boolean removePlayer(String playerName) {
        if (gameRunning) {
            gui.showBlockedResetMessage("remove players");
            gui.logLine("Cannot remove players while a game is running.");
            return false;
        }
        if (playerName == null || playerAgents == null) {
            return false;
        }

        ArrayList<AID> remaining = new ArrayList<>();
        for (AID aid : playerAgents) {
            if (!aid.getName().equals(playerName)) {
                remaining.add(aid);
            }
        }

        if (remaining.size() == playerAgents.length) {
            return false;
        }

        playerAgents = remaining.toArray(new AID[0]);
        String[] playerNames = new String[playerAgents.length];
        for (int i = 0; i < playerAgents.length; i++) {
            playerNames[i] = playerAgents[i].getName();
        }

        gamesPlayed=0;
        gui.setPlayersUI(playerNames);
        gui.resetGameHistory();
        refreshGameInfo();
        gui.logLine("Player " + playerName + " removed from the list.");
        return true;
    }

    // Starts a new match cycle as a JADE behaviour.
    public int newGame() {
        if (gameRunning) {
            gui.showBlockedResetMessage("start a new game");
            gui.logLine("Cannot start a new game while a game is already running.");
            return -1;
        }
        addBehaviour(new GameManager());
        return 0;
    }

    // Resets the list of players to the DF-discovered initial set.
    public boolean resetPlayers() {
        if (gameRunning) {
            gui.showBlockedResetMessage("reset players");
            gui.logLine("Cannot reset players while a game is running.");
            return false;
        }
        setInicialPlayers();
        gui.logLine("Player list reset to initial state.");
        return true;
    }


    // Updates the number of rounds.
    public boolean setRounds(int R) {
        this.R = R;
        refreshGameInfo();
        gui.logLine("Number of rounds set to " + R);
        return true;
    }

    // Updates the number of players (no used in this implementation, but kept for compatibility).
    public boolean setPlayers(int P) {
        this.P = P;
        refreshGameInfo();
        gui.logLine("Number of players set to " + P);
        return true;
    }

    // Updates the noise parameter.
    public boolean setNoise(float N) {
        this.N = N;
        refreshGameInfo();
        gui.logLine("Noise parameter set to " + N);
        return true;
    }

    // Pauses the match while keeping the behavior alive.
    public boolean stopGame() {
        gameStopped = true;
        if (gui != null) {
            gui.setGameRunningState(false);
        }
        gui.logLine("Game paused");
        return true;
    }

    // Resumes the match after a pause.
    public boolean continueGame() {
        gameStopped = false;
        if (gui != null) {
            gui.setGameRunningState(true);
        }
        gui.logLine("Game resumed");
        return true;
    }

    // Refreshes the status panel using the current configuration and score totals.
    private void refreshGameInfo() {
        if (gui == null || playerAgents == null) {
            return;
        }

        String[] names = new String[playerAgents.length];
        int[] scores = new int[playerAgents.length];
        for (int i = 0; i < playerAgents.length; i++) {
            names[i] = playerAgents[i].getName();
        }

        gui.updateGameInfo(gamesPlayed, playerAgents.length, R, N, names, scores);
        gui.logLine("Game info refreshed: " + playerAgents.length + " players, " + R + " rounds, noise=" + N);
    }

    // Refreshes the current score panel while a match is in progress.
    private void refreshCurrentScores(ArrayList<PlayerInformation> players) {
        if (gui == null || players == null || players.isEmpty()) {
            return;
        }
        String[] names = new String[players.size()];
        int[] scores = new int[players.size()];
        for (int i = 0; i < players.size(); i++) {
            names[i] = players.get(i).aid.getName();
            scores[i] = players.get(i).score;
        }
        gui.updateGameInfo(gamesPlayed, players.size(), R, N, names, scores);
        gui.logLine("Current scores refreshed for " + players.size() + " players.");
    }

    /**
     * Manages a full series of games between the current players.
     * It assigns identifiers, sends setup messages, runs pairwise encounters, and records results.
     */
    private class GameManager extends SimpleBehaviour {

        @Override
        public void action() {
            gameRunning = true;
            try {
                //Assign the IDs
                ArrayList<PlayerInformation> players = new ArrayList<>();
                int lastId = 0;
                for (AID a : playerAgents) {
                    players.add(new PlayerInformation(a, lastId++));
                }

                //Initialize (inform ID + parameters). Format: Id#<id>#P,R,N
                for (PlayerInformation player : players) {
                    ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
                    msg.setContent("Id#" + player.id + "#" + P + "," + R + "," + N);
                    msg.addReceiver(player.aid);
                    send(msg);
                }
                refreshCurrentScores(players);

                int real_R;
                if (R < 5) {
                    real_R = R;
                } else {
                    int min_R =(9 * R)/10;
                    real_R = min_R + (int) (Math.random() * (R - min_R + 1));
                }
                gui.logLine("Starting a new series of games with " + players.size() + " players, " + R + " rounds, " + real_R + " real rounds, noise=" + N);

                for (int i = 0; i < players.size(); i++) {
                    for (int j = i + 1; j < players.size(); j++) {
                        playGame(players, players.get(i), players.get(j), real_R);
                    }
                }

                gamesPlayed++;
                String[] names = new String[players.size()];
                int[] scores = new int[players.size()];
                for (int i = 0; i < players.size(); i++) {
                    names[i] = players.get(i).aid.getName();
                    scores[i] = players.get(i).score;
                }
                gui.updateGameInfo(gamesPlayed, players.size(), R, N, names, scores);
                gui.recordGameResults(names, scores);
                
                gui.logLine("Main: All games finished, final scores:");
                for (PlayerInformation player : players) {
                    gui.logLine("Player " + player.id + " (" + player.aid.getName() + ") final score: " + player.score);
                }
            } finally {
                gameRunning = false;
            }
        }

        // Runs a single match between two agents for a number of rounds.
        private void playGame(ArrayList<PlayerInformation> allPlayers, PlayerInformation player1, PlayerInformation player2, int real_R) {

            //Assuming player1.id < player2.id
            informBoth(player1, player2, "NewGame#" + player1.id + "#" + player2.id);
            refreshCurrentScores(allPlayers);

            int p1GameScore = 0;
            int p2GameScore = 0;


            for (int round = 0; round < real_R; round++) {
                while (gameStopped==true) { // Wait until the game is resumed
                    try { Thread.sleep(100); // Sleep to avoid busy waiting
						
                        }catch(InterruptedException e) { e.printStackTrace(); }
                }

                gui.logLine("Main: Starting round " + (round + 1) + "/" + real_R);
                gui.updateGameProgress(round + 1, real_R, player1.aid.getName(), player2.aid.getName());

                String pos1 = requestPosition(player1); // "C" or "D"
                String pos2 = requestPosition(player2);

                if (pos1 == null || pos2 == null) {
                    gui.logLine("Main: invalid or missing move, game " + player1.id + " vs " + player2.id + " aborted");
                    informBoth(player1, player2, "EndGame");
                    return;
                }

                gui.logLine("Main: moves received: " + pos1 + " vs " + pos2);

                switch (pos1 + pos2) {
                    case "CC":
                        player1.score += 3;
                        player2.score += 3;
                        p1GameScore += 3;
                        p2GameScore += 3;
                        break;

                    case "CD":
                        player1.score += 0;
                        player2.score += 5;
                        p1GameScore += 0;
                        p2GameScore += 5;
                        break;

                    case "DC":
                        player1.score += 5;
                        player2.score += 0;
                        p1GameScore += 5;
                        p2GameScore += 0;
                        break;

                    case "DD":
                        player1.score += 1;
                        player2.score += 1;
                        p1GameScore += 1;
                        p2GameScore += 1;
                        break;
                
                    default:
                        break;
                }

                informBoth(player1, player2, "Results#" + player1.id + "#" + player2.id + "#" + pos1 + "," + pos2 + '#' + p1GameScore + ',' + p2GameScore);
                refreshCurrentScores(allPlayers);
            }

            informBoth(player1, player2, "GameOver#" + player1.id + "," + player2.id + "#" + p1GameScore/(float)real_R + "," + p2GameScore/(float)real_R);
            gui.logLine("Main: Game finished between player " + player1.id + " and player " + player2.id + ", final scores: " + p1GameScore/(float)real_R + " vs " + p2GameScore/(float)real_R);
            refreshCurrentScores(allPlayers);
        }

        /**
         * Requests the action from one agent and waits for its reply.
         *
         * @return "C" for cooperate, "D" for defect, or null if the response is invalid or missing.
         */
        private String requestPosition(PlayerInformation player) {
            ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
            request.setContent("Action");
            request.addReceiver(player.aid);
            send(request);

            gui.logLine("Main waiting for position from player " + player.id);
            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchSender(player.aid),
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM));
            ACLMessage reply = blockingReceive();

            if (reply == null) {
                gui.logLine("Main: timeout waiting for player " + player.id);
                return null;
            }
            gui.logLine("Main received " + reply.getContent() + " from " + reply.getSender().getName());
            try {
                String move = reply.getContent().split("#")[1].trim();
                if (move.equals("C") || move.equals("D")) {
                    return move;
                }
            } catch (NullPointerException | ArrayIndexOutOfBoundsException e) {
                // Falls through to the log below.
            }
            gui.logLine("Main: bad message from player " + player.id + ": " + reply.getContent());
            return null;
        }

        // Sends a single INFORM message to both players in the current encounter.
        private void informBoth(PlayerInformation p1, PlayerInformation p2, String content) {
            ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
            msg.addReceiver(p1.aid);
            msg.addReceiver(p2.aid);
            msg.setContent(content);
            send(msg);
        }

        @Override
        public boolean done() {
            return true;
        }
    }

    // Stores an agent, its generated identity, and its cumulative score within the tournament.
    public class PlayerInformation {

        AID aid;
        int id;
        int score;

        public PlayerInformation(AID a, int i) {
            aid = a;
            id = i;
            score = 0;
        }
        

        @Override
        public boolean equals(Object o) {
            return aid.equals(o);
        }
    }
}
