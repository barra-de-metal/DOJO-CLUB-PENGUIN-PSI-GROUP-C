import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.SimpleBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/* MAIN AGENT: referee of the Dojo. Deals cards, resolves rounds, and decides the winner of the match. */

public class MainAgent extends Agent {

    private static final long REPLY_TIMEOUT_MS = 5000;

    private AID[] playerAgents;
    private GameParametersStruct parameters = new GameParametersStruct();
    private final BlockingQueue<String> consoleCommands = new LinkedBlockingQueue<>();

    private volatile boolean paused = false;
    private volatile boolean running = false;
    private volatile boolean awaitingHumanInput = false;
    private final Random random = new Random();

    @Override
    protected void setup() {
        updatePlayers();
        System.out.println("Agent " + getAID().getName() + " is ready.");
        System.out.println("Type 'new' to start a match.");
        startConsoleReader();
        addBehaviour(new TickerBehaviour(this, 100) {
            @Override
            protected void onTick() {
                if (awaitingHumanInput) {
                    return;
                }
                String command = consoleCommands.poll();
                if (command == null) {
                    return;
                }
                if ("new".equalsIgnoreCase(command.trim())) {
                    newGame();
                } else {
                    System.out.println("Unknown command. Type 'new' to start a match.");
                }
            }
        });
    }

    private void startConsoleReader() {
        Thread reader = new Thread(() -> {
            BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
            try {
                String command;
                while ((command = input.readLine()) != null) {
                    consoleCommands.offer(command);
                }
            } catch (IOException e) {
                System.err.println("Unable to read commands from the terminal: " + e.getMessage());
            }
        }, "main-agent-console-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /* PLAYER UPDATE */
    public int updatePlayers() {
        System.out.println("Updating player list");
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        template.addServices(sd);

        try {
            DFAgentDescription[] result = DFService.search(this, template);
            System.out.println("Found " + result.length + " players");
            playerAgents = new AID[result.length];
            for (int i = 0; i < result.length; ++i) {
                playerAgents[i] = result[i].getName();
            }
        } catch (FIPAException fe) {
            System.out.println(fe.getMessage());
        }
        return 0;
    }

    /* BUTTONS */
    public int newGame() {
        if (running) {
            System.out.println("There's already a match going on...");
            return 0;
        }
        updatePlayers();
        if (playerAgents == null || playerAgents.length < 1) {
            System.out.println("A PlayerAgent is needed to start a match");
            return 0;
        }
        if (playerAgents.length > 1) {
            System.out.println("More than one PlayerAgent found: using the first one");
        }

        running = true;
        paused = false;
        addBehaviour(new MatchManager(playerAgents[0]));
        return 0;
    }

    public int stopGame() {
        paused = true;
        System.out.println("\nPaused...\n");
        return 0;
    }

    public int continueGame() {
        paused = false;
        System.out.println("\nContinue...\n");
        return 0;
    }

    /* A COMPLETE MATCH */
    private class MatchManager extends SimpleBehaviour {

        private final AID computerPlayer;

        MatchManager(AID computerPlayer) {
            this.computerPlayer = computerPlayer;
        }

        @Override
        public void action() {
            try {
                playMatch();
            } finally {
                running = false;   // whatever happens, we do not get stuck
            }
        }

        private void playMatch() {
            System.out.println("\nNew match: " + computerPlayer.getLocalName() + " (1) vs You (2)\n");

            sendTo(computerPlayer, ACLMessage.INFORM, "Id#1");
            sendTo(null, ACLMessage.INFORM, "NewMatch#1#2");

            // Circular deck: cards are drawn at random with replacement, so it never runs out
            List<Card> pool = Rules.buildPool();
            List<Card> hand1 = new ArrayList<>();
            List<Card> hand2 = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                hand1.add(draw(pool));
                hand2.add(draw(pool));
            }
            List<Card> pile1 = new ArrayList<>();
            List<Card> pile2 = new ArrayList<>();

            int winner = 0;   // 0 = maximum number of rounds reached without a winner

            for (int round = 1; round <= parameters.R; round++) {
                waitWhilePaused();

                System.out.println("\nRound " + round + ":");

                requestPlay(computerPlayer, hand1);
                int i1 = receivePlay(computerPlayer, hand1.size());

                System.out.println("Your pile: " + pile2);
                System.out.println("Herbert the polar bear: " + pile1);

                int i2 = receiveHumanPlay(hand2);

                // The played card is discarded and another one is drawn
                Card c1 = hand1.remove(i1);
                Card c2 = hand2.remove(i2);
                hand1.add(draw(pool));
                hand2.add(draw(pool));


                Rules.Result result = Rules.resolve(c1, c2);
                switch (result) {
                    case ENEMY: pile1.add(c1); break;
                    case YOU: pile2.add(c2); break;
                    default: break;   // draw: both cards are discarded
                }

                System.out.println("Round " + round + ": " + c1 + " vs " + c2 + " -> " + result);
                sendTo(null, ACLMessage.INFORM, "Results#" + round + "#" + c1 + "," + c2 + "#" + result);

                if (result == Rules.Result.ENEMY && Rules.isWin(pile1)) { winner = 1; break; }
                if (result == Rules.Result.YOU && Rules.isWin(pile2)) { winner = 2; break; }
            }

            sendTo(null, ACLMessage.INFORM, "MatchOver#" + winner);

            System.out.println("\nYour pile: " + pile2);
            System.out.println("Herbert the polar bear: " + pile1);
            if (winner == 0) {
                System.out.println("No winner after " + parameters.R + " rounds");
            } else {
                String winnerName = winner == 1 ? "Herbert the polar bear" : "You";
                System.out.println("The winner is... " + winnerName);
            }
        }

        /* Sends the hand to the player: "Hand#FIRE-7-RED,ICE-3-YELLOW,..." */
        private void requestPlay(AID player, List<Card> hand) {
            StringBuilder sb = new StringBuilder("Hand#");
            for (int i = 0; i < hand.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append(hand.get(i));
            }
            sendTo(player, ACLMessage.REQUEST, sb.toString());
        }

        /* Waits for "Play#<index>". If it does not arrive or is invalid, the first card is played. */
        private int receivePlay(AID player, int handSize) {
            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchSender(player),
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM));
            ACLMessage reply = blockingReceive(mt, REPLY_TIMEOUT_MS);
            if (reply == null) {
                System.out.println(player.getLocalName() + " did not answer: playing card 0");
                return 0;
            }
            try {
                int index = Integer.parseInt(reply.getContent().split("#")[1]);
                if (index >= 0 && index < handSize) return index;
            } catch (RuntimeException e) {
                // falls through to the warning below
            }
            System.out.println(player.getLocalName() + " sent an invalid play (" + reply.getContent() + "): playing card 0");
            return 0;
        }

        private int receiveHumanPlay(List<Card> hand) {
            awaitingHumanInput = true;
            try {
                while (true) {
                    System.out.println("Your hand:");
                    for (int i = 0; i < hand.size(); i++) {
                        System.out.println(i + ": " + hand.get(i));
                    }
                    System.out.print("Choose a card index (0-" + (hand.size() - 1) + "): ");
                    System.out.flush();

                    String input;
                    try {
                        input = consoleCommands.take().trim();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        System.out.println("\nInput interrupted; playing card 0");
                        return 0;
                    }

                    try {
                        int index = Integer.parseInt(input);
                        if (index >= 0 && index < hand.size()) {
                            return index;
                        }
                    } catch (NumberFormatException e) {
                        // Show the same prompt again for invalid input.
                    }
                    System.out.println("Invalid card index. Please choose a number from 0 to " + (hand.size() - 1) + ".");
                }
            } finally {
                awaitingHumanInput = false;
            }
        }

        /* receiver == null -> to PlayerAgent */
        private void sendTo(AID receiver, int performative, String content) {
            ACLMessage msg = new ACLMessage(performative);
            if (receiver == null) {
                msg.addReceiver(computerPlayer);
            } else {
                msg.addReceiver(receiver);
            }
            msg.setContent(content);
            send(msg);
        }

        private Card draw(List<Card> pool) {
            return pool.get(random.nextInt(pool.size()));
        }

        @Override
        public boolean done() {
            return true;
        }
    }

    /* PARAMETERS */
    public class GameParametersStruct {
        int R = 200;   // maximum rounds per match (safety; usually ends earlier)
        int P = 2;     // players per match
    }

    private void waitWhilePaused() {
        while (paused) {
            try { Thread.sleep(100); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    /* PARAMETERS */
    public boolean setRounds(int rounds) {
        if (running) {
            System.out.println("Can't change rounds during a match");
            return false;
        } else if (rounds < 3) {
            System.out.println("A match needs at least 3 rounds");
            return false;
        }
        parameters.R = rounds;
        System.out.println("Max rounds set to: " + rounds);
        return true;
    }
    public int getRounds() { return parameters.R; }

    public boolean setNoise(double noise) {
        System.out.println("Noise is not used in the Dojo");
        return false;
    }
    public double getNoise() { return 0; }

    public int getNumPlayers() { return parameters.P; }

    public int resetPlayers() {
        System.out.println("Nothing to reset (no tournament stats)");
        return 0;
    }
}
