// Rules.java
// Game rules, independent of JADE: they can be tested separately.
 
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
 
public final class Rules {
 
    private Rules() {}
 
    public enum Result { ENEMY, YOU, TIE }
 

    public static List<Card> buildDeck() {
        return buildDeck(GameConfig.load());
    }

    public static List<Card> buildDeck(GameConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("Game configuration must not be null");
        }
        return new ArrayList<>(config.getPoolCards());
    }
 
    // Different elements: the element hierarchy determines the winner. Same element: the higher value wins.
    public static Result resolve(Card c1, Card c2) {
        if (c1.element != c2.element) {
            return c1.element.beats(c2.element) ? Result.ENEMY : Result.YOU;
        }
        if (c1.value > c2.value) return Result.ENEMY;
        if (c1.value < c2.value) return Result.YOU;
        return Result.TIE;
    }
 
    private static final int COLORS = Card.Color.values().length;
    private static final int COMBOS = Card.Element.values().length * COLORS;
    // Memoized cardsToWin per set of (element, color) combinations present in a pile; -1 = not computed yet.
    private static final byte[] DISTANCE = newDistanceCache();

    private static byte[] newDistanceCache() {
        byte[] cache = new byte[1 << COMBOS];
        Arrays.fill(cache, (byte) -1);
        return cache;
    }

    /* Bit of an (element, color) combination. Values never matter for the win condition. */
    public static int cardBit(Card c) {
        return 1 << (c.element.ordinal() * COLORS + c.color.ordinal());
    }

    /* Set of (element, color) combinations present in a pile. */
    public static int pileMask(List<Card> pile) {
        int mask = 0;
        for (Card c : pile) mask |= cardBit(c);
        return mask;
    }

    // Win condition: three different colors of the same element, or one card of each
    // element with three different colors. The pile may contain more than three cards.
    public static boolean isWin(List<Card> pile) {
        return isWinMask(pileMask(pile));
    }

    public static boolean isWinMask(int mask) {
        int[] byElement = new int[Card.Element.values().length];
        for (Card.Element e : Card.Element.values()) {
            int colors = (mask >> (e.ordinal() * COLORS)) & ((1 << COLORS) - 1);
            // Three different colors of the same element
            if (Integer.bitCount(colors) >= 3) return true;
            byElement[e.ordinal()] = colors;
        }
        // One card of each element with three different colors
        int fire = byElement[Card.Element.FIRE.ordinal()];
        int ice = byElement[Card.Element.ICE.ordinal()];
        int water = byElement[Card.Element.WATER.ordinal()];
        for (int f = 0; f < COLORS; f++) {
            if ((fire & (1 << f)) == 0) continue;
            for (int i = 0; i < COLORS; i++) {
                if (i == f || (ice & (1 << i)) == 0) continue;
                for (int w = 0; w < COLORS; w++) {
                    if (w != f && w != i && (water & (1 << w)) != 0) return true;
                }
            }
        }
        return false;
    }

    // Minimum number of extra cards a pile needs to become a winning pile (0 = already winning).
    // Only element and color matter for the win condition, so card values are ignored here.
    public static int cardsToWin(List<Card> pile) {
        return cardsToWinMask(pileMask(pile));
    }

    public static int cardsToWinMask(int mask) {
        byte cached = DISTANCE[mask];
        if (cached >= 0) return cached;
        int distance = computeDistance(mask);
        DISTANCE[mask] = (byte) distance;
        return distance;
    }

    private static int computeDistance(int mask) {
        if (isWinMask(mask)) return 0;
        for (int a = 0; a < COMBOS; a++) {
            if (isWinMask(mask | (1 << a))) return 1;
        }
        for (int a = 0; a < COMBOS; a++) {
            for (int b = a + 1; b < COMBOS; b++) {
                if (isWinMask(mask | (1 << a) | (1 << b))) return 2;
            }
        }
        return 3;   // three cards of one element with three different colors always win
    }
}
