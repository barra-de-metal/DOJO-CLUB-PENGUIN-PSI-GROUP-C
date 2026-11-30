package frontend;

// Rules.java
// Copied from first_backend/Rules.java (only the package line was added).
// Game rules, no JADE: can be tested on their own.

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class Rules {

    private Rules() {}

    // Result of resolve(c1, c2): ENEMY = c1 wins, YOU = c2 wins, TIE = draw.
    public enum Result { ENEMY, YOU, TIE }

    // Reduced and balanced pool used by the upgraded backend:
    // 3 elements x 4 colors x 3 cards = 36 cards.
    // Values from 1 to 9 are distributed as a balanced Latin-style pattern.
    public static List<Card> buildPool() {
        List<Card> pool = new ArrayList<>();
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                for (int k = 0; k < 3; k++) {
                    int value = ((e.ordinal() + c.ordinal() + k * 3) % 9) + 1;
                    pool.add(new Card(e, value, c));
                }
            }
        }
        return pool;
    }

    // Different element: hierarchy decides. Same element: higher value wins.
    public static Result resolve(Card c1, Card c2) {
        if (c1.element != c2.element) {
            return c1.element.beats(c2.element) ? Result.ENEMY : Result.YOU;
        }
        if (c1.value > c2.value) return Result.ENEMY;
        if (c1.value < c2.value) return Result.YOU;
        return Result.TIE;
    }

    // Win: 3 different colors of the same element, or one card of each element
    // with 3 different colors. The pile can have more than 3 cards.
    public static boolean isWin(List<Card> pile) {
        // Three of the same element with three different colors
        for (Card.Element e : Card.Element.values()) {
            Set<Card.Color> colors = EnumSet.noneOf(Card.Color.class);
            for (Card c : pile) {
                if (c.element == e) colors.add(c.color);
            }
            if (colors.size() >= 3) return true;
        }
        // One of each element with three different colors
        for (Card f : pile) {
            if (f.element != Card.Element.FIRE) continue;
            for (Card i : pile) {
                if (i.element != Card.Element.ICE) continue;
                for (Card w : pile) {
                    if (w.element != Card.Element.WATER) continue;
                    if (f.color != i.color && f.color != w.color && i.color != w.color) return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns the minimum number of additional cards needed to complete one of the
     * supported winning combinations. Only element and color matter for this check;
     * card values are intentionally ignored.
     *
     * This method mirrors the win-distance calculation used by the upgraded backend
     * defensive and adaptive agents, so the standalone frontend can make equivalent
     * strategic decisions.
     */
    public static int cardsToWin(List<Card> pile) {
        if (isWin(pile)) return 0;

        // The 12 possible element/color combinations are the building blocks of
        // every winning pile in this game.
        List<Card> all = new ArrayList<>();
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                all.add(new Card(e, 1, c));
            }
        }

        for (Card a : all) {
            if (winsWith(pile, a)) return 1;
        }
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                if (winsWith(pile, all.get(i), all.get(j))) return 2;
            }
        }
        return 3;
    }

    /**
     * Builds a temporary pile containing the original cards plus the supplied cards,
     * then checks whether that hypothetical pile would satisfy a win condition.
     */
    private static boolean winsWith(List<Card> pile, Card... extra) {
        List<Card> test = new ArrayList<>(pile);
        test.addAll(Arrays.asList(extra));
        return isWin(test);
    }
}
