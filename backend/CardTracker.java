// CardTracker.java
// Card counting for one match. Knows the pool the match started with and sees every card that
// is played (both players' cards are revealed after each round), so it can tell which cards are
// still unseen: pool - cards already played - own hand. The opponent's hand and the rest of the
// deck are drawn from those unseen cards.
// If the pool is unknown (older MainAgent), it falls back to a generic deck:
// every element and color with values 1-9, all equally likely.

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CardTracker {

    private static final List<Card> GENERIC = genericDeck();

    private final List<Card> pool = new ArrayList<>();
    private final Map<Integer, Integer> played = new HashMap<>();
    private int playedCount = 0;

    /* Call when a match starts. An empty or null pool means "unknown". */
    public void reset(List<Card> poolCards) {
        pool.clear();
        if (poolCards != null) pool.addAll(poolCards);
        played.clear();
        playedCount = 0;
    }

    public boolean knowsPool() {
        return !pool.isEmpty();
    }

    public int poolSize() {
        return pool.size();
    }

    /* Call after every round in which both players played a card. */
    public void observe(Card first, Card second) {
        played.merge(code(first), 1, Integer::sum);
        played.merge(code(second), 1, Integer::sum);
        playedCount += 2;
        // The referee reshuffles the full pool once every card has been played. With an odd pool
        // size one card is played without an opponent card, which is never announced.
        if (!pool.isEmpty() && playedCount >= pool.size() - 1) {
            played.clear();
            playedCount = 0;
        }
    }

    /* Cards that may still be in the opponent's hand or in the deck. */
    public List<Card> unseen(List<Card> ownHand) {
        if (pool.isEmpty()) return GENERIC;
        Map<Integer, Integer> toSkip = new HashMap<>(played);
        for (Card c : ownHand) toSkip.merge(code(c), 1, Integer::sum);
        List<Card> result = new ArrayList<>();
        for (Card c : pool) {
            Integer skip = toSkip.get(code(c));
            if (skip != null && skip > 0) {
                toSkip.put(code(c), skip - 1);
            } else {
                result.add(c);
            }
        }
        return result.isEmpty() ? GENERIC : result;
    }

    private static int code(Card c) {
        return (c.element.ordinal() * 100 + c.value) * 8 + c.color.ordinal();
    }

    private static List<Card> genericDeck() {
        List<Card> cards = new ArrayList<>();
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                for (int v = 1; v <= 9; v++) cards.add(new Card(e, v, c));
            }
        }
        return cards;
    }
}
