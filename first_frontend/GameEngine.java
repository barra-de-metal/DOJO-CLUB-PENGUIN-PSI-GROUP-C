package frontend;

// GameEngine.java
// The same match loop as first_backend/MainAgent.java, but without JADE and without
// the terminal, so the game window (DojoGame.java) can call it directly.
//
//   Player 1 = computer (c1 in Rules.resolve)  -> Result.ENEMY means the computer won
//   Player 2 = you      (c2 in Rules.resolve)  -> Result.YOU   means you won
//
// The computer picks a random card, exactly like PlayerAgent does today.
// When the backend is connected, chooseComputerCard() is the place to swap in the agent.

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
    private final List<Card> pool = Rules.buildPool();   // never runs out: drawing does not remove
    private final List<Card> computerHand = new ArrayList<>();
    private final List<Card> playerHand = new ArrayList<>();
    private final List<Card> computerPile = new ArrayList<>();
    private final List<Card> playerPile = new ArrayList<>();

    private int round;
    private int winner;
    private boolean over;

    public GameEngine() {
        this(new Random());
    }

    public GameEngine(Random random) {
        this.random = random;
        newGame();
    }

    public void newGame() {
        computerHand.clear();
        playerHand.clear();
        computerPile.clear();
        playerPile.clear();
        for (int i = 0; i < HAND_SIZE; i++) {
            computerHand.add(draw());
            playerHand.add(draw());
        }
        round = 0;
        winner = NO_WINNER;
        over = false;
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

        // The played card is consumed and a new one is drawn
        Card c1 = computerHand.remove(computerIndex);
        Card c2 = playerHand.remove(playerIndex);
        computerHand.add(draw());
        playerHand.add(draw());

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

        return new RoundResult(round, c1, c2, result);
    }

    /** Random choice, like PlayerAgent. Replace this to use a smarter agent. */
    private int chooseComputerCard() {
        return random.nextInt(computerHand.size());
    }

    private Card draw() {
        return pool.get(random.nextInt(pool.size()));
    }

    public List<Card> getPlayerHand()   { return Collections.unmodifiableList(playerHand); }
    public List<Card> getPlayerPile()   { return Collections.unmodifiableList(playerPile); }
    public List<Card> getComputerPile() { return Collections.unmodifiableList(computerPile); }
    public int getRound()               { return round; }
    public boolean isOver()             { return over; }
    public int getWinner()              { return winner; }
}
