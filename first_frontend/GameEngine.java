package frontend;

// GameEngine.java
// The frontend's board-state model. Backend matches are resolved by MainAgent;
// external events update this model without independently deciding any rounds.
//
//   Player 1 = backend agent (c1 in Rules.resolve) -> Result.ENEMY means Player 1 won
//   Player 2 = human or backend agent (c2)         -> Result.YOU means Player 2 won
//
// Local rule helpers remain available, but the Swing UI requires backend PlayerAgents
// and does not fall back to local strategies when those agents are unavailable.

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class GameEngine {

    public static final int HAND_SIZE = 5;
    public static final int MAX_ROUNDS = 200;   // same safety limit as MainAgent (parameters.R)

    public static final int NO_WINNER = 0;
    public static final int COMPUTER = 1;
    public static final int PLAYER = 2;

    /**
     * Strategy identifiers corresponding to backend PlayerAgent strategy names.
     * These are used to interpret discovered-agent metadata, not offered as
     * standalone frontend opponents.
     */
    public enum Strategy {
        RANDOM("random", "Random - chooses a card uniformly at random"),
        AGGRESSIVE("aggressive", "Aggressive - pursues the quickest winning pile"),
        DEFENSIVE("defensive", "Defensive - tries to block the opponent"),
        ADAPTIVE("adaptive", "Adaptive - switches between attacking and defending");

        private final String backendName;
        private final String description;

        Strategy(String backendName, String description) {
            this.backendName = backendName;
            this.description = description;
        }

        public String getBackendName() {
            return backendName;
        }

        public String getDescription() {
            return description;
        }

        @Override
        public String toString() {
            return description;
        }
    }

    /** What happened in one round, so the screen can show it. */
    public static class RoundResult {
        public final int round;
        public final Card computerCard;
        public final Card playerCard;
        public final Rules.Result result;

        RoundResult(int round, Card computerCard, Card playerCard, Rules.Result result) {
            this.round = round;
            this.computerCard = computerCard;
            this.playerCard = playerCard;
            this.result = result;
        }
    }

    private final Random random;
    private final List<Card> pool = new ArrayList<>();
    private final List<Card> computerHand = new ArrayList<>();
    private final List<Card> playerHand = new ArrayList<>();
    private final List<Card> computerPile = new ArrayList<>();
    private final List<Card> playerPile = new ArrayList<>();

    private int round;
    private int winner;
    private boolean over;
    private boolean exhausted;
    private final Strategy computerStrategy;
    private final Strategy playerAIStrategy;
    private int adaptiveMargin = 1;
    private final double[] adaptiveWeights = {1, 1, 1, 1, 1};
    private int adaptiveMatches;
    private int adaptiveWins;

    public GameEngine() {
        this(new Random(), Strategy.RANDOM);
    }

    public GameEngine(Random random, Strategy computerStrategy) {
        this(random, computerStrategy, Strategy.RANDOM);
    }

    /**
     * Creates an engine for human versus AI or AI versus AI play.
     *
     * @param random reproducible/random source used for cards and adaptive choices
     * @param computerStrategy strategy for side 1, shown on the left in the UI
     * @param playerAIStrategy strategy for side 2 when it is controlled by an AI;
     *                         RANDOM is used/ignored in normal human play
     */
    public GameEngine(Random random, Strategy computerStrategy, Strategy playerAIStrategy) {
        this.random = random;
        this.computerStrategy = computerStrategy;
        this.playerAIStrategy = playerAIStrategy;
        newGame();
    }

    public void newGame() {
        computerHand.clear();
        playerHand.clear();
        computerPile.clear();
        playerPile.clear();
        pool.clear();
        pool.addAll(Rules.buildPool());
        Collections.shuffle(pool, random);

        // Adaptive agents in the backend select a weighted margin at the start
        // of every match. This frontend now maintains the same weight array and
        // reinforces/weakens the selected margin after each result.
        adaptiveMargin = weightedAdaptiveMargin();
        for (int i = 0; i < HAND_SIZE; i++) {
            computerHand.add(draw());
            playerHand.add(draw());
        }
        round = 0;
        winner = NO_WINNER;
        over = false;
        exhausted = false;
    }

    /**
     * Clears local state before the MainAgent begins an authoritative match.
     * No local cards are dealt or resolved in this mode.
     */
    public void beginExternalMatch() {
        pool.clear();
        computerHand.clear();
        playerHand.clear();
        computerPile.clear();
        playerPile.clear();
        round = 0;
        winner = NO_WINNER;
        over = false;
        exhausted = false;
    }

    /**
     * Applies the human hand and current piles sent by MainAgent before a
     * human-controlled turn, without drawing or resolving any local cards.
     */
    public void applyExternalTurn(List<Card> humanHand, List<Card> ownPile,
                                  List<Card> opponentPile, int roundNumber) {
        playerHand.clear();
        playerHand.addAll(humanHand);
        playerPile.clear();
        playerPile.addAll(ownPile);
        computerPile.clear();
        computerPile.addAll(opponentPile);
        round = roundNumber;
        winner = NO_WINNER;
        over = false;
        exhausted = false;
    }

    /**
     * Applies one round received from MainAgent without independently resolving it.
     * The backend's cards, piles, winner, and exhaustion flag become the UI model.
     */
    public RoundResult applyExternalRound(int roundNumber, Card computerCard,
                                          Card playerCard, Rules.Result result,
                                          List<Card> playerHandState,
                                          List<Card> computerPileState,
                                          List<Card> playerPileState,
                                          boolean matchOver, int matchWinner,
                                          boolean deckExhausted) {
        computerHand.clear();
        playerHand.clear();
        if (playerHandState != null) playerHand.addAll(playerHandState);
        computerPile.clear();
        computerPile.addAll(computerPileState);
        playerPile.clear();
        playerPile.addAll(playerPileState);
        round = roundNumber;
        winner = matchWinner;
        over = matchOver;
        exhausted = deckExhausted;
        return new RoundResult(roundNumber, computerCard, playerCard, result);
    }

    /** You play the card at playerIndex of your hand; the computer answers. */
    public RoundResult playRound(int playerIndex) {
        if (over) {
            throw new IllegalStateException("The match is over. Start a new game.");
        }
        if (playerIndex < 0 || playerIndex >= playerHand.size()) {
            throw new IllegalArgumentException("Invalid card index: " + playerIndex);
        }

        int computerIndex = chooseComputerCard();
        return resolveRound(computerIndex, playerIndex);
    }

    /**
     * Resolves a round after both card indices have been selected. Keeping card
     * consumption and win detection here ensures human and AI modes follow exactly
     * the same rules and produce the same RoundResult used by the Swing UI.
     */
    public RoundResult resolveRound(int computerIndex, int playerIndex) {
        if (computerIndex < 0 || computerIndex >= computerHand.size()) {
            throw new IllegalArgumentException("Invalid computer card index: " + computerIndex);
        }
        if (playerIndex < 0 || playerIndex >= playerHand.size()) {
            throw new IllegalArgumentException("Invalid player card index: " + playerIndex);
        }

        // Cards are consumed and replacements are drawn only while the finite
        // backend-compatible pool still contains cards.
        Card c1 = computerHand.remove(computerIndex);
        Card c2 = playerHand.remove(playerIndex);
        Card replacement1 = draw();
        if (replacement1 != null) computerHand.add(replacement1);
        Card replacement2 = draw();
        if (replacement2 != null) playerHand.add(replacement2);

        round++;
        Rules.Result result = Rules.resolve(c1, c2);
        switch (result) {
            case ENEMY: computerPile.add(c1); break;
            case YOU:   playerPile.add(c2);   break;
            default:    break;   // tie: both cards are discarded
        }

        if (result == Rules.Result.ENEMY && Rules.isWin(computerPile)) {
            winner = COMPUTER;
            over = true;
        } else if (result == Rules.Result.YOU && Rules.isWin(playerPile)) {
            winner = PLAYER;
            over = true;
        } else if (round >= MAX_ROUNDS) {
            over = true;   // no winner after the maximum number of rounds
        }
        if (!over && pool.isEmpty() && computerHand.isEmpty() && playerHand.isEmpty()) {
            over = true;
            exhausted = true;
        }

        return new RoundResult(round, c1, c2, result);
    }

    /**
     * Plays one round with both participants controlled by AI strategies.
     * The backend identifies the first participant as player 1 and the second as
     * player 2, so this method maps computerHand/playerHand to exactly those roles.
     */
    public RoundResult playAIRound() {
        if (over) {
            throw new IllegalStateException("The match is over. Start a new game.");
        }
        int computerIndex = chooseComputerCard();
        int playerIndex = choosePlayerAICard();
        return resolveRound(computerIndex, playerIndex);
    }

    /**
     * Uses the configured backend-compatible strategy to choose the AI card.
     * The returned value is always a valid index inside computerHand.
     */
    private int chooseComputerCard() {
        return chooseCard(computerStrategy, computerHand, computerPile, playerPile);
    }

    /**
     * Uses the second AI strategy in AI-versus-AI matches. In human-versus-AI
     * matches this method is never called.
     */
    private int choosePlayerAICard() {
        return chooseCard(playerAIStrategy, playerHand, playerPile, computerPile);
    }

    /**
     * Central strategy dispatcher. It mirrors the behavior documented in the
     * upgraded backend agent classes:
     *
     * random -> uniform random card
     * aggressive -> card that makes the own pile closest to victory
     * defensive -> card that gives the opponent the smallest opportunity
     * adaptive -> choose between defensive and aggressive based on a learned margin
     */
    private int chooseCard(Strategy strategy, List<Card> hand,
                           List<Card> ownPile, List<Card> opponentPile) {
        switch (strategy) {
            case AGGRESSIVE:
                return aggressiveChoice(hand, ownPile);
            case DEFENSIVE:
                return defensiveChoice(hand, opponentPile);
            case ADAPTIVE:
                boolean opponentAhead =
                        Rules.cardsToWin(ownPile) - Rules.cardsToWin(opponentPile) >= adaptiveMargin;
                return opponentAhead
                        ? defensiveChoice(hand, opponentPile)
                        : aggressiveChoice(hand, ownPile);
            case RANDOM:
            default:
                return random.nextInt(hand.size());
        }
    }

    /**
     * Aggressive policy: prefer the card that leaves the smallest number of cards
     * until this side's pile wins. Equal distances are broken by higher card value,
     * as in AgressivePlayerAgent in the backend.
     */
    private int aggressiveChoice(List<Card> hand, List<Card> ownPile) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            List<Card> pileIfWon = new ArrayList<>(ownPile);
            pileIfWon.add(hand.get(i));
            int distance = Rules.cardsToWin(pileIfWon);
            if (distance < bestDistance
                    || (distance == bestDistance && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestDistance = distance;
            }
        }
        return best;
    }

    /**
     * Defensive policy: estimate how strongly each element threatens the opponent,
     * then rank own cards by how much of that threat they are likely to stop.
     * This is the frontend equivalent of DefensivePlayerAgent.
     */
    private int defensiveChoice(List<Card> hand, List<Card> opponentPile) {
        double[] threat = elementThreat(opponentPile);
        int best = 0;
        double bestScore = -1;
        for (int i = 0; i < hand.size(); i++) {
            double score = protection(hand.get(i), threat);
            if (score > bestScore
                    || (score == bestScore && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestScore = score;
            }
        }
        return best;
    }

    /**
     * Calculates an element-based threat from all cards that would reduce the
     * opponent's distance to a win. Closer winning states receive much larger
     * weights, matching the backend defensive implementation.
     */
    private double[] elementThreat(List<Card> opponentPile) {
        double[] threat = new double[Card.Element.values().length];
        int current = Rules.cardsToWin(opponentPile);

        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                List<Card> pileIfTheyWin = new ArrayList<>(opponentPile);
                pileIfTheyWin.add(new Card(e, 1, c));
                int after = Rules.cardsToWin(pileIfTheyWin);
                if (after < current) {
                    threat[e.ordinal()] += Math.pow(10, 2 - after);
                }
            }
        }
        return threat;
    }

    /**
     * Estimates the fraction of opponent cards of each element that this card would
     * beat or tie. Equal elements use the card value as a uniform probability.
     */
    private double protection(Card card, double[] threat) {
        double score = 0;
        for (Card.Element e : Card.Element.values()) {
            double stops;
            if (card.element == e) {
                stops = card.value / 10.0;
            } else if (card.element.beats(e)) {
                stops = 1.0;
            } else {
                stops = 0.0;
            }
            score += threat[e.ordinal()] * stops;
        }
        return score;
    }

    /**
     * Selects an adaptive defensive margin in proportion to its learned weight.
     * This mirrors the weighted margin selection used by AdaptivePlayerAgent.
     */
    private int weightedAdaptiveMargin() {
        double total = 0;
        for (double weight : adaptiveWeights) total += weight;

        double randomPoint = random.nextDouble() * total;
        int margin = adaptiveWeights.length - 1;
        for (int i = 0; i < adaptiveWeights.length; i++) {
            randomPoint -= adaptiveWeights[i];
            if (randomPoint <= 0) {
                margin = i;
                break;
            }
        }
        return margin;
    }

    /**
     * Updates adaptive learning after a match. Wins reinforce the selected
     * margin, losses weaken it, and draws leave the weights unchanged.
     * Values are normalized so that every margin remains possible.
     */
    public void onMatchOver(int matchWinner) {
        adaptiveMatches++;
        if (matchWinner == NO_WINNER) {
            return;
        }
        if (matchWinner == COMPUTER) {
            adaptiveWins++;
            adaptiveWeights[adaptiveMargin] *= 1.1;
        } else if (matchWinner == PLAYER) {
            adaptiveWeights[adaptiveMargin] /= 1.1;
        }

        double total = 0;
        for (double weight : adaptiveWeights) total += weight;
        for (int i = 0; i < adaptiveWeights.length; i++) {
            adaptiveWeights[i] = Math.max(0.05, adaptiveWeights[i] * 5 / total);
        }
    }

    public int getAdaptiveMargin() {
        return adaptiveMargin;
    }

    private Card draw() {
        if (pool.isEmpty()) {
            return null;
        }
        return pool.remove(random.nextInt(pool.size()));
    }

    public List<Card> getPlayerHand()   { return Collections.unmodifiableList(playerHand); }
    public List<Card> getComputerHand() { return Collections.unmodifiableList(computerHand); }
    public List<Card> getPlayerPile()   { return Collections.unmodifiableList(playerPile); }
    public List<Card> getComputerPile() { return Collections.unmodifiableList(computerPile); }
    public int getRound()               { return round; }
    public boolean isOver()             { return over; }
    public int getWinner()              { return winner; }
    public boolean isExhausted()         { return exhausted; }
    public int getPoolSize()             { return pool.size(); }
    public int getAdaptiveMatches()      { return adaptiveMatches; }
    public int getAdaptiveWins()         { return adaptiveWins; }
}
