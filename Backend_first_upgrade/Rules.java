// Rules.java
// Game rules, independent of JADE: they can be tested separately.
 
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
 
public final class Rules {
 
    private Rules() {}
 
    public enum Result { ENEMY, YOU, TIE }
 

    public static List<Card> buildDeck() { //here we can build the pool of cards with all the combinations of elements, colors, and values we want
        List<Card> pool = new ArrayList<>();
        

        /* 
        // Balanced pool: 3 elements x 4 colors x (1..9 plus one 10) = 120 cards.
        // Value-10 cards exist, but currently have no special effect (only a high value).
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                for (int v = 1; v <= 10; v++) {
                    pool.add(new Card(e, v, c));
                }
            }
        }*/


        // Reduced and balanced pool: 36 cards in total.
        // - 12 cards per Element
        // - 9 cards per Color
        // - 4 cards per Value (from 1 to 9)
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                // Each (Element, Color) pair receives 3 balanced values
                for (int k = 0; k < 3; k++) {
                    int value = ((e.ordinal() + c.ordinal() + k * 3) % 9) + 1;
                    pool.add(new Card(e, value, c));
                }
            }
        }

        return pool;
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
 
    // Win condition: three different colors of the same element, or one card of each
    // element with three different colors. The pile may contain more than three cards.
    public static boolean isWin(List<Card> pile) {
        // Three different colors of the same element
        for (Card.Element e : Card.Element.values()) {
            Set<Card.Color> colors = EnumSet.noneOf(Card.Color.class);
            for (Card c : pile) {
                if (c.element == e) colors.add(c.color);
            }
            if (colors.size() >= 3) return true;
        }
        // One card of each element with three different colors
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
 
    // Minimum number of extra cards a pile needs to become a winning pile (0 = already winning).
    // Only element and color matter for the win condition, so card values are ignored here.
    public static int cardsToWin(List<Card> pile) {
        if (isWin(pile)) return 0;
 
        List<Card> all = new ArrayList<>();   // the 12 possible element/color combinations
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
        return 3;   // three cards of one element with three different colors always win
    }
    
    private static boolean winsWith(List<Card> pile, Card... extra) {
        List<Card> test = new ArrayList<>(pile);
        test.addAll(Arrays.asList(extra));
        return isWin(test);
    }
}
 