// Strategy.java
// Decision logic independent from JADE. PlayerAgents wrap a Strategy for real games and
// the HeadlessTrainer uses it directly, so thousands of matches can be played per second.

import java.util.List;

public interface Strategy {

    /* Returns the index (in hand) of the card to play. */
    int choose(List<Card> hand, List<Card> ownPile, List<Card> opponentPile, GameContext context);

    /* myId is 1 or 2. */
    default void onMatchStart(int myId) { }

    /* Same, plus the pool the match is played with (empty if unknown). Override this one to use it. */
    default void onMatchStart(int myId, List<Card> pool) { onMatchStart(myId); }

    /* After every round in which both players played: the own card and the opponent's card. */
    default void onRoundResult(Card ownCard, Card opponentCard) { }

    /* winner is 1, 2 or 0 (no winner). */
    default void onMatchOver(int winner) { }
}
