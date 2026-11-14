import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class Deck {

    private final List<Card> cards = new ArrayList<>();
    private final Random random = new Random();
    private final boolean withReplacement;

    /**
     * @param withReplacement true: drawing does not consume the card (effectively infinite pool).
     *                        false: the card is removed from the deck when drawn.
     */
    public Deck(boolean withReplacement) {
        this.withReplacement = withReplacement;
        buildStandardDeck();
    }

    /** Every element x color x value (1-9) combination: 3 x 4 x 9 = 108 cards. */
    private void buildStandardDeck() {
        for (Card.Elements e : Card.Elements.values()) {
            for (Card.Colors c : Card.Colors.values()) {
                for (int v = 1; v <= 9; v++) {
                    cards.add(new Card(e, c, v));
                }
            }
        }
    }

    public int size() { return cards.size(); }

    public boolean isEmpty() { return cards.isEmpty(); }

    public void shuffle() { Collections.shuffle(cards, random); }

    /** Draws a random card. Returns null if the deck is empty. */
    public Card draw() {
        if (cards.isEmpty()) return null;
        int index = random.nextInt(cards.size());
        return withReplacement ? cards.get(index) : cards.remove(index);
    }
}