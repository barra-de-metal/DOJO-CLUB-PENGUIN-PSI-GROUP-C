// Rules.java
// Game rules, without any JADE code: they can be tested separately.

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class Rules {

    private Rules() {}

    public enum Result { ENEMY, YOU, TIE }

    // Balanced deck: 3 elements x 4 colors x (1..9 + a 10) = 120 cards.
    // Cards valued 10 exist but currently have no special effect (only high value).
    public static List<Card> buildPool() {
        List<Card> pool = new ArrayList<>();
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                for (int v = 1; v <= 10; v++) {
                    pool.add(new Card(e, v, c));
                }
            }
        }
        return pool;
    }

    // Different element: the higher hierarchy wins. Same element: the higher value wins.
    public static Result resolve(Card c1, Card c2) {
        if (c1.element != c2.element) { // different elements: hierarchy decides
            return c1.element.beats(c2.element) ? Result.ENEMY : Result.YOU;
        }
        
        //same element: the higher value wins
        if (c1.value > c2.value) return Result.ENEMY;
        if (c1.value < c2.value) return Result.YOU;

        // same element and same value: tie
        return Result.TIE;
    }

    // Win condition: 3 different colors of the same element, or one card of each element
    // with 3 different colors. The pile can contain more than 3 cards.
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
}
