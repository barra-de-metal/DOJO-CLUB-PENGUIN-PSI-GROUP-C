// Strategy.java
// Decision logic independent from JADE. PlayerAgents wrap a Strategy for real games and
// the HeadlessTrainer uses it directly, so thousands of matches can be played per second.

import java.util.List;

public interface Strategy {

    /* Returns the index (in hand) of the card to play. */
    int choose(List<Card> hand, List<Card> ownPile, List<Card> opponentPile, GameContext context);

    /* myId is 1 or 2. */
    default void onMatchStart(int myId) { }

    /* winner is 1, 2 or 0 (no winner). */
    default void onMatchOver(int winner) { }
}
