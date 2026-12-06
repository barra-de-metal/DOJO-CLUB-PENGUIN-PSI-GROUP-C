import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.SimpleBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.Property;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.IntConsumer;

/* MAIN AGENT: acts as the referee for the Dojo. Deals hands, resolves rounds, and determines the match winner.
   Available commands:
        - new: play against an AI or let two AIs play each other.
        - train: run AI training matches with configurable card pools.
        - meta: meta-training; every selected AI plays every other one (round robin) so they train each other.
        - players: list all available players.
        - debug: toggle debug mode to show or hide AI-vs-AI match messages. */

public class MainAgent extends Agent {

    /* PARAMETERS */
    private static final long REPLY_TIMEOUT_MS = 5000; // Prevent a non-responsive agent from blocking execution.
    private static final int MAX_MATCHES = 1000000;
    private static final String GUI_SERVICE_TYPE = "DojoController";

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

    private static class MatchOutcome {
        final int winner;
        final int rounds;
        final int player1Points;
        final int player2Points;

        MatchOutcome(int winner, int rounds, int player1Points, int player2Points) {
            this.winner = winner;
            this.rounds = rounds;
            this.player1Points = player1Points;
            this.player2Points = player2Points;
        }
    }

    /* Cancel the wizard */
    private static class WizardCancelled extends RuntimeException { }

    private final List<PlayerInfo> players = new ArrayList<>();
    private final TerminalUI terminal = new TerminalUI();
    private GameConfig gameConfig;

    /* FLAGS */
    private volatile boolean running = false;
    private volatile boolean awaitingHumanInput = false;
    private volatile boolean debug = false;   // DEBUG

    /* SETUP */
    @Override
    protected void setup() {
        try {
            gameConfig = GameConfig.load();
        } catch (IllegalStateException e) {
            terminal.error(e.getMessage());
            doDelete();
            return;
        }
        terminal.print("Loaded game configuration from " + gameConfig.getSource()
                + " (" + gameConfig.getPoolCards().size() + " cards, "
                + gameConfig.getPointsToWin() + " points to win, "
                + gameConfig.getMaxRounds() + " max rounds).");
        updatePlayers();
        registerGuiController();
        terminal.print("Agent " + getAID().getName() + " is ready.");
        terminal.print("Type 'new' for a match, 'train' for AI training, 'meta' for all-vs-all"
                + " meta-training, 'players' to list AIs, or 'debug' to toggle debug mode.");
        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                ACLMessage request = myAgent.receive(
                        MessageTemplate.MatchPerformative(ACLMessage.SUBSCRIBE));
                if (request == null) {
                    block();
                    return;
                }
                handleGuiStart(request);
            }
        });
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

    /**
     * Publishes the GUI control service so the Swing frontend can discover this
     * MainAgent instead of sending game decisions directly to PlayerAgents.
     */
    private void registerGuiController() {
        DFAgentDescription description = new DFAgentDescription();
        description.setName(getAID());
        ServiceDescription service = new ServiceDescription();
        service.setType(GUI_SERVICE_TYPE);
        service.setName(getLocalName());
        description.addServices(service);
        try {
            DFService.register(this, description);
        } catch (FIPAException e) {
            terminal.error("Unable to register GUI controller service: " + e.getMessage());
        }
    }

    /**
     * Accepts GUI_START#<session>#<mode>#<player1-aid>#<player2-aid>#<matches>.
     * Mode is HUMAN_AI or AI_AI. The existing terminal wizard remains available
     * and shares the same MatchManager and game rules.
     */
    private void handleGuiStart(ACLMessage request) {
        String[] parts = request.getContent().split("#", -1);
        if (parts.length != 6 || !"GUI_START".equals(parts[0])) {
            sendGuiEvent(request.getSender(), "GUI_REJECTED##Invalid GUI_START request");
            return;
        }
        if (running || awaitingHumanInput) {
            sendGuiEvent(request.getSender(),
                    "GUI_REJECTED#" + parts[1] + "#A match or terminal setup is already active");
            return;
        }

        final int matches;
        try {
            matches = Integer.parseInt(parts[5]);
        } catch (NumberFormatException e) {
            sendGuiEvent(request.getSender(),
                    "GUI_REJECTED#" + parts[1] + "#Match count must be a number");
            return;
        }
        if (matches < 1 || matches > MAX_MATCHES) {
            sendGuiEvent(request.getSender(),
                    "GUI_REJECTED#" + parts[1] + "#Match count is outside the supported range");
            return;
        }

        updatePlayers();
        PlayerInfo first = findPlayer(parts[3]);
        if (first == null) {
            sendGuiEvent(request.getSender(),
                    "GUI_REJECTED#" + parts[1] + "#Player 1 is no longer registered");
            return;
        }

        Participant p1 = new AgentParticipant(first);
        Participant p2;
        if ("HUMAN_AI".equals(parts[2])) {
            p2 = new GuiHumanParticipant(request.getSender(), parts[1]);
        } else if ("AI_AI".equals(parts[2])) {
            PlayerInfo second = findPlayer(parts[4]);
            if (second == null || first.aid.equals(second.aid)) {
                sendGuiEvent(request.getSender(),
                        "GUI_REJECTED#" + parts[1] + "#Choose two different registered PlayerAgents");
                return;
            }
            p2 = new AgentParticipant(second);
        } else {
            sendGuiEvent(request.getSender(),
                    "GUI_REJECTED#" + parts[1] + "#Unknown match mode");
            return;
        }

        running = true;
        addBehaviour(new MatchManager(p1, p2, matches, request.getSender(), parts[1]));
    }

    /** Resolves a fully qualified AID name against the current DF player list. */
    private PlayerInfo findPlayer(String aidName) {
        for (PlayerInfo player : players) {
            if (player.aid.getName().equals(aidName)) {
                return player;
            }
        }
        return null;
    }

    /** Sends one informational event to the GUI bridge. */
    private void sendGuiEvent(AID receiver, String content) {
        if (receiver != null) {
            sendTo(receiver, ACLMessage.INFORM, content);
        }
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            terminal.error("Unable to deregister GUI controller service: " + e.getMessage());
        }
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
            case "train":
                trainGames();
                break;
            case "meta":
                metaTrainGames();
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
                terminal.print("Unknown command. Type 'new', 'train', 'meta', 'players' or 'debug'.");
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

    // Select several AIs (at least two) by list number or name, or "all".
    private List<PlayerInfo> askPlayers(String title) {
        while (true) {
            terminal.print(title + ":");
            for (int i = 0; i < players.size(); i++) {
                terminal.print("  " + (i + 1) + ") " + players.get(i).name()
                        + " [" + players.get(i).strategy + "]");
            }
            String in = readLine("Choose at least two (numbers or names separated by commas, or 'all'): ");
            List<PlayerInfo> chosen = new ArrayList<>();
            boolean valid = true;
            if (in.equalsIgnoreCase("all")) {
                chosen.addAll(players);
            } else {
                for (String token : in.split("[,\\s]+")) {
                    if (token.isEmpty()) continue;
                    PlayerInfo found = null;
                    try {
                        int idx = Integer.parseInt(token);
                        if (idx >= 1 && idx <= players.size()) found = players.get(idx - 1);
                    } catch (NumberFormatException e) {
                        for (PlayerInfo p : players) {
                            if (p.name().equalsIgnoreCase(token)) found = p;
                        }
                    }
                    if (found == null || chosen.contains(found)) {
                        valid = false;
                        break;
                    }
                    chosen.add(found);
                }
            }
            if (valid && chosen.size() >= 2) return chosen;
            terminal.print("Invalid choice: pick at least two different AIs from the list.");
        }
    }

    // Ask into how many blocks (cycles) the matches of every pair are split.
    private int askCycles(int matchesPerPair) {
        int suggested = Math.min(10, matchesPerPair);
        while (true) {
            String in = readLine("Cycles through all the pairs (blank = " + suggested
                    + ", 1 = each pair plays all its matches in one block): ");
            if (in.isEmpty()) return suggested;
            try {
                int n = Integer.parseInt(in);
                if (n >= 1 && n <= matchesPerPair) return n;
            } catch (NumberFormatException e) {
            }
            terminal.print("Please enter a number from 1 to " + matchesPerPair + ".");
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

    private void trainGames() {
        if (running) {
            terminal.print("There's already a match or training series running.");
            return;
        }
        updatePlayers();
        if (players.size() < 2) {
            terminal.print("Two PlayerAgents are needed for training (found " + players.size() + ")");
            return;
        }

        awaitingHumanInput = true;
        try {
            PlayerInfo first = askPlayer("Training AI number 1", null);
            PlayerInfo second = askPlayer("Training AI number 2", first);
            int matches = askInt("Number of training matches (1-" + MAX_MATCHES + "): ",
                    1, MAX_MATCHES);

            TrainingSetup setup = askTrainingSetup();
            if (setup == null) {
                return;
            }

            TrainingPlan plan = TrainingPlan.create(gameConfig, setup.mode, setup.seed, setup.options);
            Path outputDirectory = gameConfig.getSource().getParent().resolve("training-results");
            TrainingLog log = TrainingLog.create(outputDirectory);
            running = true;
            terminal.print("Starting training with seed " + setup.seed + ".");
            terminal.print("Per-match results will be saved to " + log.getPath());
            addBehaviour(new MatchManager(new AgentParticipant(first), new AgentParticipant(second),
                    matches, null, null, plan, log, setup.seed));
        } catch (WizardCancelled e) {
            terminal.print("\nTraining cancelled.");
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            terminal.error("Unable to start training: " + e.getMessage());
        } finally {
            awaitingHumanInput = false;
        }
    }

    /* POOL, SEED AND LIMITS: the questions shared by 'train' and 'meta' */
    private static final class TrainingSetup {
        final TrainingPlan.Mode mode;
        final long seed;
        final TrainingPlan.Options options;

        TrainingSetup(TrainingPlan.Mode mode, long seed, TrainingPlan.Options options) {
            this.mode = mode;
            this.seed = seed;
            this.options = options;
        }
    }

    // Returns null if the chosen pool mode cannot be used.
    private TrainingSetup askTrainingSetup() throws IOException {
        List<String> predefinedPools = TrainingPlan.findPredefinedPools(gameConfig);
        terminal.print(predefinedPools.isEmpty()
                ? "No custom pools found; the current game.properties remains available."
                : "Predefined pools: " + String.join(", ", predefinedPools));
        terminal.print("Pool mode: 1) current game.properties  2) random each match"
                + "  3) cycle predefined pools  4) mix predefined and random");
        int selectedMode = askInt("Choose pool mode (1-4): ", 1, 4);
        TrainingPlan.Mode mode = TrainingPlan.Mode.values()[selectedMode - 1];
        if (mode == TrainingPlan.Mode.PREDEFINED && predefinedPools.isEmpty()) {
            terminal.print("Add at least one .properties file under the pools folder first.");
            return null;
        }

        long seed;
        while (true) {
            String value = readLine("Random seed (blank for a new seed): ");
            if (value.isEmpty()) {
                seed = new Random().nextLong();
                break;
            }
            try {
                seed = Long.parseLong(value);
                break;
            } catch (NumberFormatException e) {
                terminal.print("Please enter a valid integer seed or leave it blank.");
            }
        }

        TrainingPlan.Options options = TrainingPlan.Options.defaults();
        while (true) {
            try {
                int[] points = TrainingPlan.parseRange(readLine(
                        "Points to win (blank = from config, N or MIN-MAX, e.g. 3-6): "));
                if (points != null) options = options.withPoints(points[0], points[1]);
                if (mode == TrainingPlan.Mode.RANDOM || mode == TrainingPlan.Mode.MIXED) {
                    int[] size = TrainingPlan.parseRange(readLine(
                            "Random pool size (blank = from config, N or MIN-MAX, e.g. 24-48): "));
                    if (size != null) options = options.withPoolSize(size[0], size[1]);
                }
                break;
            } catch (IllegalArgumentException e) {
                terminal.print(e.getMessage());
                options = TrainingPlan.Options.defaults();
            }
        }

        return new TrainingSetup(mode, seed, options);
    }

    /* META-TRAINING: every selected AI plays every other one. With 3 AIs and 10000 matches per pair,
       A-B, A-C and B-C play 10000 matches each (30000 in total) and the AIs learn from each other. */
    private void metaTrainGames() {
        if (running) {
            terminal.print("There's already a match or training series running.");
            return;
        }
        updatePlayers();
        if (players.size() < 2) {
            terminal.print("Two PlayerAgents are needed for meta-training (found " + players.size() + ")");
            return;
        }

        awaitingHumanInput = true;
        try {
            List<PlayerInfo> selected = askPlayers("Meta-training AIs");
            int matchesPerPair = askInt("Training matches for EACH pair of AIs (1-" + MAX_MATCHES + "): ",
                    1, MAX_MATCHES);
            int cycles = askCycles(matchesPerPair);
            TrainingSetup setup = askTrainingSetup();
            if (setup == null) {
                return;
            }

            MetaTrainingPlan schedule = MetaTrainingPlan.create(selected.size(), matchesPerPair, cycles);
            Path outputDirectory = gameConfig.getSource().getParent().resolve("training-results");
            TrainingLog log = TrainingLog.create(outputDirectory);
            running = true;
            addBehaviour(new MetaTrainingManager(selected, schedule, setup, log));
        } catch (WizardCancelled e) {
            terminal.print("\nMeta-training cancelled.");
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            terminal.error("Unable to start meta-training: " + e.getMessage());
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
        boolean finishTraining() { return true; }
        void requestPlay(List<Card> hand, List<Card> ownPile, List<Card> opponentPile,
                         String guiSession, int matchNumber, int roundNumber,
                         GameContext context) { }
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

        @Override
        boolean finishTraining() {
            String replyId = "training-complete-" + Long.toUnsignedString(System.nanoTime());
            ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
            request.addReceiver(info.aid);
            request.setReplyWith(replyId);
            request.setContent("TrainingComplete");
            send(request);
            MessageTemplate template = MessageTemplate.and(
                    MessageTemplate.MatchSender(info.aid),
                    MessageTemplate.MatchInReplyTo(replyId));
            ACLMessage response = blockingReceive(template, REPLY_TIMEOUT_MS);
            if (response == null || response.getPerformative() != ACLMessage.INFORM
                    || !"TrainingSaved".equals(response.getContent())) {
                terminal.error(name() + " did not confirm saving its final training state");
                return false;
            }
            return true;
        }

        // "Hand#<hand>#<own pile>#<opponent pile>#<context>", card lists comma-separated;
        // the context fields are described in GameContext.
        @Override void requestPlay(List<Card> hand, List<Card> ownPile, List<Card> opponentPile,
                                   String guiSession, int matchNumber, int roundNumber,
                                   GameContext context) {
            sendTo(info.aid, ACLMessage.REQUEST,
                    "Hand#" + join(hand) + "#" + join(ownPile) + "#" + join(opponentPile)
                            + "#" + context.toMessage());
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

    /**
     * Human participant controlled by the Swing frontend. The frontend receives
     * the same hand/pile information as the terminal participant and answers with
     * GUI_PLAY#<session>#<match>#<round>#<index>.
     */
    private class GuiHumanParticipant extends Participant {
            private final AID frontend;
            private final String session;
            private int currentMatch;
            private int currentRound;
            private List<Card> currentHand;
            private List<Card> currentOwnPile;
            private List<Card> currentOpponentPile;

            GuiHumanParticipant(AID frontend, String session) {
                this.frontend = frontend;
                this.session = session;
            }

            @Override String name() { return "You"; }

            @Override
            void requestPlay(List<Card> hand, List<Card> ownPile, List<Card> opponentPile,
                             String guiSession, int matchNumber, int roundNumber,
                             GameContext context) {
                currentMatch = matchNumber;
                currentRound = roundNumber;
                currentHand = new ArrayList<>(hand);
                currentOwnPile = new ArrayList<>(ownPile);
                currentOpponentPile = new ArrayList<>(opponentPile);
                sendGuiEvent(frontend, "GUI_TURN#" + session + "#" + matchNumber + "#"
                        + roundNumber + "#" + join(hand) + "#" + join(ownPile)
                        + "#" + join(opponentPile));
            }

            @Override
            int receivePlay(List<Card> hand) {
                MessageTemplate template = MessageTemplate.and(
                        MessageTemplate.MatchSender(frontend),
                        MessageTemplate.MatchPerformative(ACLMessage.INFORM));
                while (true) {
                    ACLMessage reply = blockingReceive(template);
                    if (reply == null) {
                        continue;
                    }
                    String[] parts = reply.getContent().split("#", -1);
                    if (parts.length != 5 || !"GUI_PLAY".equals(parts[0])
                            || !session.equals(parts[1])
                            || !String.valueOf(currentMatch).equals(parts[2])
                            || !String.valueOf(currentRound).equals(parts[3])) {
                        continue;
                    }
                    try {
                        int index = Integer.parseInt(parts[4]);
                        if (index >= 0 && index < hand.size()) {
                            return index;
                        }
                    } catch (NumberFormatException ignored) {
                        // Report the bad input below and allow the human to choose again.
                    }

                    sendGuiEvent(frontend, "GUI_ERROR#" + session
                            + "#Invalid card selection; choose a card from the current hand");
                    sendGuiEvent(frontend, "GUI_TURN#" + session + "#" + currentMatch + "#"
                            + currentRound + "#" + join(currentHand) + "#"
                            + join(currentOwnPile) + "#" + join(currentOpponentPile));
            }
        }
    }

    /* MULTIPLE MATCHES */
    private class MatchManager extends SimpleBehaviour {

        private Participant p1;
        private Participant p2;
        private final int iterations;
        private final boolean vsHuman;
        private boolean quiet;
        private final AID guiController;
        private final String guiSession;
        private final TrainingPlan trainingPlan;
        private final TrainingLog trainingLog;
        private final long trainingSeed;
        private boolean metaSeries = false;        // one block of a meta-training: no per-series output
        private int logOffset = 0;                 // match numbers in the shared log continue after this one
        private IntConsumer matchListener = null;  // called with the match number after every match

        MatchManager(Participant p1, Participant p2, int iterations) {
            this(p1, p2, iterations, null, null, null, null, 0L);
        }

        MatchManager(Participant p1, Participant p2, int iterations,
                     AID guiController, String guiSession) {
            this(p1, p2, iterations, guiController, guiSession, null, null, 0L);
        }

        MatchManager(Participant p1, Participant p2, int iterations,
                     AID guiController, String guiSession,
                     TrainingPlan trainingPlan, TrainingLog trainingLog, long trainingSeed) {
            this.p1 = p1;
            this.p2 = p2;
            this.iterations = iterations;
            this.guiController = guiController;
            this.guiSession = guiSession;
            this.trainingPlan = trainingPlan;
            this.trainingLog = trainingLog;
            this.trainingSeed = trainingSeed;
            this.vsHuman = (p1 instanceof HumanParticipant)
                    || (p2 instanceof HumanParticipant)
                    || (p1 instanceof GuiHumanParticipant)
                    || (p2 instanceof GuiHumanParticipant);
            this.quiet = guiController != null || (!vsHuman && iterations > 1 && !debug);
        }

        @Override
        public void action() {
            try {
                playSeries();
            } catch (IOException e) {
                terminal.error("Training results could not be written: " + e.getMessage());
            } finally {
                running = false;  
            }
        }

        @Override
        public boolean done() {
            return true;
        }

        /* Marks this series as one block of a meta-training: it prints nothing by itself, does not close
           the (shared) log and numbers its matches after `logOffset`. `listener` receives the match
           number (1..iterations) after every match. */
        MatchManager asMetaSeries(int logOffset, IntConsumer listener) {
            this.metaSeries = true;
            this.quiet = true;
            this.logOffset = logOffset;
            this.matchListener = listener;
            return this;
        }

        /* Plays the whole series in the calling thread. Returns the wins: [0] no winner, [1] p1, [2] p2. */
        int[] runSeries() throws IOException {
            return playSeriesWithLog();
        }

        /* FINAL STATISTICS */
        private void playSeries() throws IOException {
            try (TrainingLog ignored = trainingLog) {
                playSeriesWithLog();
            }
            if (trainingLog != null) {
                terminal.print("Training results saved to " + trainingLog.getPath());
            }
        }

        private int[] playSeriesWithLog() throws IOException {
            int[] wins = new int[3];   // [0] no winner, [1] p1 wins, [2] p2 wins
            int step = Math.max(1, iterations / 10);

            sendGuiEvent("GUI_SERIES_STARTED#" + guiSession + "#" + iterations + "#"
                    + p1.name() + "#" + p2.name());
            if (quiet && !metaSeries) {
                terminal.print("\nPlaying " + iterations + " matches: " + p1.describe() + " vs " + p2.describe());
            }
            for (int m = 1; m <= iterations; m++) {
                if (iterations > 1 && !quiet) {
                    terminal.print("\n=== Match " + m + "/" + iterations + " ===");
                }
                Participant seriesPlayer1 = p1;
                Participant seriesPlayer2 = p2;
                boolean swapped = trainingPlan != null && m % 2 == 0;
                if (swapped) {
                    p1 = seriesPlayer2;
                    p2 = seriesPlayer1;
                }

                GameConfig matchConfig = gameConfig;
                String poolName = gameConfig.getSource().getFileName().toString();
                if (trainingPlan != null) {
                    TrainingPlan.Selection selection = trainingPlan.next(m);
                    matchConfig = selection.getConfig();
                    poolName = selection.getName();
                }
                try {
                    MatchOutcome outcome = playMatch(m, matchConfig);
                    int seriesWinner = swapped && outcome.winner != 0
                            ? 3 - outcome.winner : outcome.winner;
                    wins[seriesWinner]++;
                    if (trainingLog != null) {
                        trainingLog.write(logOffset + m, poolName, seriesPlayer1.name(), seriesPlayer2.name(),
                                seriesWinner, seriesWinner == 0 ? "No winner"
                                        : seriesWinner == 1 ? seriesPlayer1.name() : seriesPlayer2.name(),
                                outcome.rounds,
                                swapped ? outcome.player2Points : outcome.player1Points,
                                swapped ? outcome.player1Points : outcome.player2Points,
                                trainingSeed, matchConfig.getPoolCards().size(),
                                matchConfig.getPointsToWin());
                    }
                } finally {
                    p1 = seriesPlayer1;
                    p2 = seriesPlayer2;
                }
                sendGuiEvent("GUI_PROGRESS#" + guiSession + "#" + m + "#" + iterations
                        + "#" + wins[0] + "#" + wins[1] + "#" + wins[2]);
                if (quiet && !metaSeries && m % step == 0) {
                    terminal.print("Progress: " + m + "/" + iterations);
                }
                if (matchListener != null) {
                    matchListener.accept(m);
                }
            }
            if (trainingPlan != null) {
                boolean firstSaved = p1.finishTraining();
                boolean secondSaved = p2.finishTraining();
                if (!firstSaved || !secondSaved) {
                    terminal.error("Training finished, but one or more AI current-state files were not confirmed."
                            + " Per-match journal entries remain saved.");
                }
            }
            if (iterations > 1 && !metaSeries) {
                printStats(wins);
            }
            sendGuiEvent("GUI_SERIES_DONE#" + guiSession + "#" + iterations + "#"
                    + wins[0] + "#" + wins[1] + "#" + wins[2]);
            return wins;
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
        private MatchOutcome playMatch(int matchNumber, GameConfig matchConfig) {
            say("\nNew match: " + p1.name() + " (1) vs " + p2.name() + " (2)\n");
            sendGuiEvent("GUI_MATCH_STARTED#" + guiSession + "#" + matchNumber + "#"
                    + iterations + "#" + p1.name() + "#" + p2.name());

            p1.onMatchStart(1);
            p2.onMatchStart(2);
            broadcast("NewMatch#1#2#" + (trainingPlan != null ? "train" : "play")
                    + "#" + join(matchConfig.getPoolCards()));

            // Finite pool: all cards are dealt once and removed from the pool when drawn.
            List<Card> pool = Rules.buildDeck(matchConfig);
            shuffle(pool);
            List<Card> hand1 = new ArrayList<>();
            List<Card> hand2 = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                hand1.add(draw(pool));
                hand2.add(draw(pool));
            }
            List<Card> pile1 = new ArrayList<>();
            List<Card> pile2 = new ArrayList<>();

            int[] scores = new int[3];   // [1] p1 points, [2] p2 points
            int winner = 0;   // 0 = round limit reached without a winner
            int roundsPlayed = 0;

            for (int round = 1; round <= matchConfig.getMaxRounds(); round++) {
                roundsPlayed = round;
                if (pool.isEmpty() && hand1.isEmpty() && hand2.isEmpty()) {
                    say("\nThe deck is exhausted; reshuffling and dealing again.");
                    pool.addAll(Rules.buildDeck(matchConfig));
                    shuffle(pool);
                    for (int i = 0; i < 5; i++) {
                        hand1.add(draw(pool));
                        hand2.add(draw(pool));
                    }
                }

                say("\nRound " + round + ":");

                if (!vsHuman) {
                    say(p1.name() + " hand: " + hand1);
                    say(p2.name() + " hand: " + hand2);
                }

                int i1 = -1;
                int i2 = -1;

                if (!hand1.isEmpty()) {
                    p1.requestPlay(hand1, pile1, pile2, guiSession, matchNumber, round,
                            new GameContext(scores[1], scores[2], matchConfig.getPointsToWin(),
                                    round, matchConfig.getMaxRounds(), pool.size()));
                    i1 = p1.receivePlay(hand1);
                }

                say(pileLine(p2, pile2));
                say(pileLine(p1, pile1));

                if (!hand2.isEmpty()) {
                    p2.requestPlay(hand2, pile2, pile1, guiSession, matchNumber, round,
                            new GameContext(scores[2], scores[1], matchConfig.getPointsToWin(),
                                    round, matchConfig.getMaxRounds(), pool.size()));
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

                Rules.Result roundResult = null;
                boolean pointScored = false;
                if (c1 != null && c2 != null) {
                    roundResult = Rules.resolve(c1, c2);
                    switch (roundResult) {
                        case ENEMY: pile1.add(c1); break;
                        case YOU: pile2.add(c2); break;
                        default: break;   // tie: both cards are discarded
                    }

                    say("Round " + round + ": " + c1 + " vs " + c2 + " -> " + roundResult);
                    broadcast("Results#" + round + "#" + c1 + "," + c2 + "#" + roundResult);

                    if (roundResult == Rules.Result.ENEMY && Rules.isWin(pile1)) {
                        scores[1]++;
                        pile1.clear();
                        pointScored = true;
                        say(p1.name() + " scores a point (" + scores[1] + "/"
                                + matchConfig.getPointsToWin() + "). " + p2.name() + ": "
                                + scores[2] + "/" + matchConfig.getPointsToWin());
                        if (scores[1] >= matchConfig.getPointsToWin()) winner = 1;
                    } else if (roundResult == Rules.Result.YOU && Rules.isWin(pile2)) {
                        scores[2]++;
                        pile2.clear();
                        pointScored = true;
                        say(p2.name() + " scores a point (" + scores[2] + "/"
                                + matchConfig.getPointsToWin() + "). " + p1.name() + ": "
                                + scores[1] + "/" + matchConfig.getPointsToWin());
                        if (scores[2] >= matchConfig.getPointsToWin()) winner = 2;
                    }
                } else {
                    if (c1 != null) say("Round " + round + ": " + p1.name() + " plays " + c1 + " with no opponent card");
                    if (c2 != null) say("Round " + round + ": " + p2.name() + " plays " + c2 + " with no opponent card");
                }

                boolean matchOver = winner != 0 || round == matchConfig.getMaxRounds();
                sendGuiRound(matchNumber, round, c1, c2, roundResult,
                        pile1, pile2, hand2, matchOver, winner, false);
                if (pointScored) {
                    sendGuiEvent("GUI_SCORE#" + guiSession + "#" + matchNumber + "#"
                            + scores[1] + "#" + scores[2]);
                }
                if (matchOver) break;
            }

            broadcast("MatchOver#" + winner);

            say("\n" + pileLine(p2, pile2));
            say(pileLine(p1, pile1));
            if (winner == 0) {
                say("No winner after " + matchConfig.getMaxRounds() + " rounds");
            } else {
                say("The winner is... " + winnerLabel(winner == 1 ? p1 : p2));
            }
            return new MatchOutcome(winner, roundsPlayed, scores[1], scores[2]);
        }

        private void shuffle(List<Card> pool) {
            if (trainingPlan == null) {
                Collections.shuffle(pool);
            } else {
                trainingPlan.shuffle(pool);
            }
        }

        /**
         * Sends authoritative round data to the frontend. The frontend receives
         * the human hand only; AI hands remain private in human-versus-AI mode.
         */
        private void sendGuiRound(int matchNumber, int roundNumber, Card c1, Card c2,
                                  Rules.Result result, List<Card> pile1, List<Card> pile2,
                                  List<Card> hand2, boolean matchOver, int winner,
                                  boolean exhausted) {
            if (guiController == null) return;
            List<Card> visibleHand = p2 instanceof GuiHumanParticipant
                    ? hand2 : Collections.<Card>emptyList();
            sendGuiEvent("GUI_ROUND#" + guiSession + "#" + matchNumber + "#"
                    + roundNumber + "#" + cardToken(c1) + "#" + cardToken(c2) + "#"
                    + (result == null ? "NONE" : result.name()) + "#"
                    + join(pile1) + "#" + join(pile2) + "#" + join(visibleHand) + "#"
                    + matchOver + "#" + winner + "#" + exhausted);
        }

        private String cardToken(Card card) {
            return card == null ? "NONE" : card.toString();
        }

        private void sendGuiEvent(String content) {
            if (guiController != null) {
                MainAgent.this.sendGuiEvent(guiController, content);
            }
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
            if (p instanceof HumanParticipant || p instanceof GuiHumanParticipant) {
                return "Your pile: " + pile;
            }
            if (vsHuman) return "Herbert the polar bear: " + pile;
            return p.name() + " pile: " + pile;
        }
        private String winnerLabel(Participant p) {
            if (p instanceof HumanParticipant || p instanceof GuiHumanParticipant) return "You";
            if (vsHuman) return "Herbert the polar bear";
            return p.name();
        }
    }

    /* META-TRAINING MANAGER: plays the schedule of a MetaTrainingPlan block by block.
       Each block is a normal training series (MatchManager) between two of the selected AIs. */
    private class MetaTrainingManager extends SimpleBehaviour {

        private final List<PlayerInfo> selected;
        private final MetaTrainingPlan schedule;
        private final TrainingSetup setup;
        private final TrainingLog log;

        MetaTrainingManager(List<PlayerInfo> selected, MetaTrainingPlan schedule,
                            TrainingSetup setup, TrainingLog log) {
            this.selected = selected;
            this.schedule = schedule;
            this.setup = setup;
            this.log = log;
        }

        @Override
        public void action() {
            try {
                playLeague();
            } catch (IOException e) {
                terminal.error("Training results could not be written: " + e.getMessage());
            } finally {
                running = false;
            }
        }

        @Override
        public boolean done() {
            return true;
        }

        private void playLeague() throws IOException {
            List<String> names = new ArrayList<>();
            List<String> details = new ArrayList<>();
            for (PlayerInfo p : selected) {
                names.add(p.name());
                details.add("[" + p.strategy + "]");
            }
            MetaTrainingPlan.League league = schedule.newLeague(names, details);
            final int total = schedule.totalMatches();
            final int progressStep = Math.max(1, total / 10);

            terminal.print("\nMeta-training: " + selected.size() + " AIs, " + schedule.pairCount()
                    + (schedule.pairCount() == 1 ? " pair x " : " pairs x ") + schedule.matchesPerPair()
                    + " matches = " + total + " matches in "
                    + schedule.cycles() + (schedule.cycles() == 1 ? " cycle" : " cycles")
                    + ", seed " + setup.seed + ".");
            terminal.print("Per-match results will be saved to " + log.getPath());

            long started = System.nanoTime();
            int done = 0;
            try (TrainingLog ignored = log) {
                List<MetaTrainingPlan.Fixture> fixtures = schedule.fixtures();
                for (int f = 0; f < fixtures.size(); f++) {
                    final MetaTrainingPlan.Fixture fixture = fixtures.get(f);
                    final int before = done;
                    PlayerInfo a = selected.get(fixture.first);
                    PlayerInfo b = selected.get(fixture.second);

                    // Every block gets its own pool sequence; the seed column of the CSV holds this seed.
                    long blockSeed = setup.seed + f;
                    TrainingPlan plan = TrainingPlan.create(gameConfig, setup.mode, blockSeed, setup.options);
                    int[] wins = new MatchManager(new AgentParticipant(a), new AgentParticipant(b),
                            fixture.matches, null, null, plan, log, blockSeed)
                            .asMetaSeries(before, m -> {
                                int global = before + m;
                                if (m < fixture.matches && global % progressStep == 0) {
                                    terminal.print(String.format("Progress: %d/%d (%.0f%%)",
                                            global, total, 100.0 * global / total));
                                }
                            })
                            .runSeries();

                    league.record(fixture.first, fixture.second, wins[1], wins[2], wins[0]);
                    done += fixture.matches;
                    terminal.print(String.format(
                            "[cycle %d/%d] %s vs %s: %d matches -> %s %d, %s %d, no winner %d   (%d/%d, %.0f%%)",
                            fixture.cycle, schedule.cycles(), a.name(), b.name(), fixture.matches,
                            a.name(), wins[1], b.name(), wins[2], wins[0],
                            done, total, 100.0 * done / total));
                }
            }

            double seconds = (System.nanoTime() - started) / 1e9;
            terminal.print(String.format("%n=== Meta-training finished: %d matches in %.1f s ===", total, seconds));
            terminal.print(league.format());
            terminal.print("Training results saved to " + log.getPath());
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