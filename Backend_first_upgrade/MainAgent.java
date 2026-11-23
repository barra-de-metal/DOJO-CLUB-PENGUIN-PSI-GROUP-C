import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.SimpleBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.Property;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/* MAIN AGENT: acts as the referee for the Dojo. Deals hands, resolves rounds, and determines the match winner.
   Available commands:
        - new: play against an AI or let two AIs play each other.
        - players: list all available players.
        - debug: toggle debug mode to show or hide AI-vs-AI match messages. */

public class MainAgent extends Agent {

    /* PARAMETERS */
    private static final long REPLY_TIMEOUT_MS = 5000; // Prevent a non-responsive agent from blocking execution.
    private static final int MAX_MATCHES = 1000000;
    private static final int MAX_ROUNDS = 200;   // safety limit per match (normally it ends earlier)

    /* DATA TYPE: AI player */
    private static class PlayerInfo {
        final AID aid;
        final String strategy;
        PlayerInfo(AID aid, String strategy) {
            this.aid = aid;
            this.strategy = strategy;
        }
        String name() { return aid.getLocalName(); }
    }

    /* Cancel the wizard */
    private static class WizardCancelled extends RuntimeException { }

    private final List<PlayerInfo> players = new ArrayList<>();
    private final TerminalUI terminal = new TerminalUI();

    /* FLAGS */
    private volatile boolean running = false;
    private volatile boolean awaitingHumanInput = false;
    private volatile boolean debug = false;   // DEBUG

    /* SETUP */
    @Override
    protected void setup() {
        updatePlayers();
        terminal.print("Agent " + getAID().getName() + " is ready.");
        terminal.print("Type 'new' to start a match, 'players' to list the AIs or 'debug' to change debug's mode.");
        addBehaviour(new TickerBehaviour(this, 100) {
            @Override
            protected void onTick() {
                if (awaitingHumanInput) {
                    return;
                }
                String command = terminal.poll();
                if (command == null) {
                    return;
                }
                handleCommand(command);
            }
        });
    }

    /* CONSOLE COMMANDS */
    // Actions for each command
    private void handleCommand(String line) {
        String cmd = line.trim().toLowerCase();
        if (cmd.isEmpty()) {
            return;
        }
        switch (cmd) {
            case "new":
                newGame();
                break;
            case "debug":   // DEBUG: toggle debug mode
                debug = !debug;
                terminal.print("Debug mode " + (debug ? "ON" : "OFF"));
                break;
            case "players":
                updatePlayers();
                for (PlayerInfo p : players) {
                    terminal.print("  " + p.name() + "  [" + p.strategy + "]");
                }
                break;
            default:
                terminal.print("Unknown command. Type 'new' to start a match, 'players' to list the AIs.");
        }
    }

    /* PLAYER DISCOVERY */
    // Update the player list.
    private void updatePlayers() {
        terminal.print("Updating player list");
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        template.addServices(sd);

        try {
            DFAgentDescription[] result = DFService.search(this, template);
            terminal.print("Found " + result.length + " players");
            players.clear();
            for (DFAgentDescription d : result) {
                players.add(new PlayerInfo(d.getName(), readStrategy(d)));
            }
        } catch (FIPAException fe) {
            terminal.error(fe.getMessage());
        }
    }

    // Get the strategy of a discovered AI player.
    private String readStrategy(DFAgentDescription d) {
        Iterator<?> services = d.getAllServices();
        while (services.hasNext()) {
            ServiceDescription sd = (ServiceDescription) services.next();
            Iterator<?> props = sd.getAllProperties();
            while (props.hasNext()) {
                Property p = (Property) props.next();
                if ("strategy".equals(p.getName())) {
                    return String.valueOf(p.getValue());
                }
            }
        }
        return "unknown";
    }

    /* NEW GAME */
    // Every prompt allows the user to cancel.
    private String readLine(String prompt) {
        terminal.printNoLine(prompt);
        String line;
        try {
            line = terminal.readLine().trim();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WizardCancelled();
        }
        if (line.equalsIgnoreCase("cancel")) {
            throw new WizardCancelled();
        }
        return line;
    }
    // Ask whether the user wants to play against an AI or watch two AIs play.
    private boolean askYesNo(String prompt) {
        while (true) {
            String in = readLine(prompt).toLowerCase();
            if (in.equals("y") || in.equals("yes") || in.equals("s") || in.equals("si")) return true;
            if (in.equals("n") || in.equals("no")) return false;
            terminal.print("Please answer y or n.");
        }
    }
    // Ask for the number of matches.
    private int askInt(String prompt, int min, int max) {
        while (true) {
            try {
                int n = Integer.parseInt(readLine(prompt));
                if (n >= min && n <= max) return n;
            } catch (NumberFormatException e) {
            }
            terminal.print("Please enter a number from " + min + " to " + max + ".");
        }
    }
    // Select an AI by list number, name, or strategy.
    private PlayerInfo askPlayer(String title, PlayerInfo exclude) {
        List<PlayerInfo> options = new ArrayList<>(players);
        options.remove(exclude);
        if (options.size() == 1) {
            terminal.print(title + ": only one available -> " + options.get(0).name()
                    + " [" + options.get(0).strategy + "]");
            return options.get(0);
        }
        while (true) {
            terminal.print(title + ":");
            for (int i = 0; i < options.size(); i++) {
                terminal.print("  " + (i + 1) + ") " + options.get(i).name() + " [" + options.get(i).strategy + "]");
            }
            String in = readLine("Choose (number, name or strategy): ");
            try {
                int idx = Integer.parseInt(in);
                if (idx >= 1 && idx <= options.size()) return options.get(idx - 1);
            } catch (NumberFormatException e) {
                for (PlayerInfo p : options) {
                    if (p.name().equalsIgnoreCase(in)) return p;
                }
                for (PlayerInfo p : options) {
                    if (p.strategy.equalsIgnoreCase(in)) return p;
                }
            }
            terminal.print("Invalid choice.");
        }
    }

    // Start a new game.
    private void newGame() {
        if (running) {
            terminal.print("There's already a match going on...");
            return;
        }
        updatePlayers();
        if (players.isEmpty()) {
            terminal.print("A PlayerAgent is needed to start a match");
            return;
        }

        awaitingHumanInput = true;   // the wizard reads from the console
        try {
            Participant p1;
            Participant p2;
            if (askYesNo("Do you want to play against an AI yourself? (y/n): ")) {
                PlayerInfo ai = askPlayer("AI opponent", null);
                p1 = new AgentParticipant(ai);
                p2 = new HumanParticipant();
            } else {
                if (players.size() < 2) {
                    terminal.print("Two PlayerAgents are needed for AI vs AI (found " + players.size() + ")");
                    return;
                }
                PlayerInfo a = askPlayer("AI number 1", null);
                PlayerInfo b = askPlayer("AI number 2", a);
                p1 = new AgentParticipant(a);
                p2 = new AgentParticipant(b);
            }
            int matches = askInt("Number of matches (1-" + MAX_MATCHES + "): ", 1, MAX_MATCHES);

            running = true;
            addBehaviour(new MatchManager(p1, p2, matches));
        } catch (WizardCancelled e) {
            terminal.print("\nCancelled.");
        } finally {
            awaitingHumanInput = false;
        }
    }

    /* PARTICIPANTS (AI or human) */
    private abstract class Participant {
        abstract String name();
        String describe() { return name(); }
        void onMatchStart(int id) { }
        void inform(String content) { }
        void requestPlay(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) { }
        abstract int receivePlay(List<Card> hand);
    }

    // Any PlayerAgent that communicates through ACL messages
    private class AgentParticipant extends Participant {
        private final PlayerInfo info;

        AgentParticipant(PlayerInfo info) { this.info = info; }

        @Override String name() { return info.name(); }

        @Override String describe() { return info.name() + " [" + info.strategy + "]"; }

        @Override void onMatchStart(int id) { inform("Id#" + id); }

        @Override void inform(String content) { sendTo(info.aid, ACLMessage.INFORM, content); }

        // "Hand#<hand>#<own pile>#<opponent pile>", each one a comma-separated card list
        @Override void requestPlay(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
            sendTo(info.aid, ACLMessage.REQUEST,
                    "Hand#" + join(hand) + "#" + join(ownPile) + "#" + join(opponentPile));
        }

        // Wait for "Play#<index>". If it does not arrive or is invalid, play card 0.
        @Override int receivePlay(List<Card> hand) {
            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchSender(info.aid),
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM));
            ACLMessage reply = blockingReceive(mt, REPLY_TIMEOUT_MS);
            if (reply == null) {
                terminal.print(name() + " did not answer: playing card 0");
                return 0;
            }
            try {
                int index = Integer.parseInt(reply.getContent().split("#")[1]);
                if (index >= 0 && index < hand.size()) return index;
            } catch (RuntimeException e) {
                // Fall through to the warning below.
            }
            terminal.print(name() + " sent an invalid play (" + reply.getContent() + "): playing card 0");
            return 0;
        }
    }

    // The person plays through the console.
    private class HumanParticipant extends Participant {
        @Override String name() { return "You"; }

        @Override int receivePlay(List<Card> hand) {
            awaitingHumanInput = true;
            try {
                while (true) {
                    terminal.print("Your hand:");
                    for (int i = 0; i < hand.size(); i++) {
                        terminal.print(i + ": " + hand.get(i));
                    }
                    terminal.printNoLine("Choose a card index (0-" + (hand.size() - 1) + "): ");

                    String input;
                    try {
                        input = terminal.readLine().trim();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        terminal.print("\nInput interrupted; playing card 0");
                        return 0;
                    }

                    try {
                        int index = Integer.parseInt(input);
                        if (index >= 0 && index < hand.size()) {
                            return index;
                        }
                    } catch (NumberFormatException e) {
                    }
                    terminal.print("Invalid card index. Please choose a number from 0 to " + (hand.size() - 1) + ".");
                }
            } finally {
                awaitingHumanInput = false;
            }
        }
    }

    /* MULTIPLE MATCHES */
    private class MatchManager extends SimpleBehaviour {

        private final Participant p1;
        private final Participant p2;
        private final int iterations;
        private final boolean vsHuman;
        private final boolean quiet; 

        MatchManager(Participant p1, Participant p2, int iterations) {
            this.p1 = p1;
            this.p2 = p2;
            this.iterations = iterations;
            this.vsHuman = (p1 instanceof HumanParticipant) || (p2 instanceof HumanParticipant);
            this.quiet = !vsHuman && iterations > 1 && !debug;   // DEBUG
        }

        @Override
        public void action() {
            try {
                playSeries();
            } finally {
                running = false;  
            }
        }

        @Override
        public boolean done() {
            return true;
        }

        /* FINAL STATISTICS */
        private void playSeries() {
            int[] wins = new int[3];   // [0] no winner, [1] p1 wins, [2] p2 wins
            int step = Math.max(1, iterations / 10);

            if (quiet) {
                terminal.print("\nPlaying " + iterations + " matches: " + p1.describe() + " vs " + p2.describe());
            }
            for (int m = 1; m <= iterations; m++) {
                if (iterations > 1 && !quiet) {
                    terminal.print("\n=== Match " + m + "/" + iterations + " ===");
                }
                wins[playMatch()]++;
                if (quiet && m % step == 0) {
                    terminal.print("Progress: " + m + "/" + iterations);
                }
            }
            if (iterations > 1) {
                printStats(wins);
            }
        }

        private void printStats(int[] wins) {
            terminal.print("\n=== Results after " + iterations + " matches ===");
            terminal.print(statLine(p1.describe(), wins[1]));
            terminal.print(statLine(p2.describe(), wins[2]));
            terminal.print(statLine("No winner", wins[0]));
            int decided = wins[1] + wins[2];
            if (decided > 0) {
                terminal.print(String.format("Among decided matches: %s %.1f%% - %s %.1f%%",
                        p1.name(), 100.0 * wins[1] / decided, p2.name(), 100.0 * wins[2] / decided));
            }
        }

        private String statLine(String label, int count) {
            return String.format("  %s: %d (%.1f%%)", label, count, 100.0 * count / iterations);
        }

        /* SINGLE MATCH */
        private int playMatch() {
            say("\nNew match: " + p1.name() + " (1) vs " + p2.name() + " (2)\n");

            p1.onMatchStart(1);
            p2.onMatchStart(2);
            broadcast("NewMatch#1#2");

            // Finite pool: all cards are dealt once and removed from the pool when drawn.
            List<Card> pool = Rules.buildDeck();
            Collections.shuffle(pool);
            List<Card> hand1 = new ArrayList<>();
            List<Card> hand2 = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                hand1.add(draw(pool));
                hand2.add(draw(pool));
            }
            List<Card> pile1 = new ArrayList<>();
            List<Card> pile2 = new ArrayList<>();

            int winner = 0;   // 0 = round limit reached without a winner
            boolean exhausted = false;

            for (int round = 1; round <= MAX_ROUNDS; round++) {
                if (pool.isEmpty() && hand1.isEmpty() && hand2.isEmpty()) {
                    say("\nThe deck and both hands are empty: draw.");
                    exhausted = true;
                    break;
                }

                say("\nRound " + round + ":");

                if (!vsHuman) {
                    say(p1.name() + " hand: " + hand1);
                    say(p2.name() + " hand: " + hand2);
                }

                int i1 = -1;
                int i2 = -1;

                if (!hand1.isEmpty()) {
                    p1.requestPlay(hand1, pile1, pile2);
                    i1 = p1.receivePlay(hand1);
                }

                say(pileLine(p2, pile2));
                say(pileLine(p1, pile1));

                if (!hand2.isEmpty()) {
                    p2.requestPlay(hand2, pile2, pile1);
                    i2 = p2.receivePlay(hand2);
                }

                // Played cards are consumed and replaced only while the pool has cards.
                Card c1 = i1 >= 0 ? hand1.remove(i1) : null;
                Card c2 = i2 >= 0 ? hand2.remove(i2) : null;
                if (c1 != null) {
                    Card replacement = draw(pool);
                    if (replacement != null) hand1.add(replacement);
                }
                if (c2 != null) {
                    Card replacement = draw(pool);
                    if (replacement != null) hand2.add(replacement);
                }

                if (c1 != null && c2 != null) {
                    Rules.Result result = Rules.resolve(c1, c2);
                    switch (result) {
                        case ENEMY: pile1.add(c1); break;
                        case YOU: pile2.add(c2); break;
                        default: break;   // tie: both cards are discarded
                    }

                    say("Round " + round + ": " + c1 + " vs " + c2 + " -> " + result);
                    broadcast("Results#" + round + "#" + c1 + "," + c2 + "#" + result);

                    if (result == Rules.Result.ENEMY && Rules.isWin(pile1)) { winner = 1; break; }
                    if (result == Rules.Result.YOU && Rules.isWin(pile2)) { winner = 2; break; }
                } else {
                    if (c1 != null) say("Round " + round + ": " + p1.name() + " plays " + c1 + " with no opponent card");
                    if (c2 != null) say("Round " + round + ": " + p2.name() + " plays " + c2 + " with no opponent card");
                }
            }

            broadcast("MatchOver#" + winner);

            say("\n" + pileLine(p2, pile2));
            say(pileLine(p1, pile1));
            if (winner == 0) {
                if (exhausted) {
                    say("Draw: no cards remain");
                } else {
                    say("No winner after " + MAX_ROUNDS + " rounds");
                }
            } else {
                say("The winner is... " + winnerLabel(winner == 1 ? p1 : p2));
            }
            return winner;
        }

        /* MESSAGES */
        private void say(String s) {
            if (!quiet) terminal.print(s);
        }
        private void broadcast(String content) {
            p1.inform(content);
            p2.inform(content);
        }
        private String pileLine(Participant p, List<Card> pile) {
            if (p instanceof HumanParticipant) return "Your pile: " + pile;
            if (vsHuman) return "Herbert the polar bear: " + pile;
            return p.name() + " pile: " + pile;
        }
        private String winnerLabel(Participant p) {
            if (p instanceof HumanParticipant) return "You";
            if (vsHuman) return "Herbert the polar bear";
            return p.name();
        }
    }

    private void sendTo(AID receiver, int performative, String content) {
        ACLMessage msg = new ACLMessage(performative);
        msg.addReceiver(receiver);
        msg.setContent(content);
        send(msg);
    }

    private static String join(List<Card> cards) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(cards.get(i));
        }
        return sb.toString();
    }

    private Card draw(List<Card> pool) {
        if (pool.isEmpty()) return null;
        return pool.remove(pool.size() - 1);
    }
}