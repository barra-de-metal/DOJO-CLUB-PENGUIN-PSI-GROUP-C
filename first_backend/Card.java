// Card.java
// A card: element + value + color. Immutable.

public class Card {

    public enum Element {
        FIRE, ICE, WATER;

        // Fire beats ice, ice beats water, water beats fire
        public boolean beats(Element other) {
            return (this == FIRE && other == ICE)
                || (this == ICE && other == WATER)
                || (this == WATER && other == FIRE);
        }
    }

    public enum Color { RED, ORANGE, YELLOW, VIOLET }

    public final Element element;
    public final int value;      // 1-9 normal cards, 10+ special cards
    public final Color color;

    public Card(Element element, int value, Color color) {
        this.element = element;
        this.value = value;
        this.color = color;
    }

    public boolean isSpecial() {
        return value >= 10;
    }

    // Format used to send the card in an ACL message: FIRE-7-RED
    @Override
    public String toString() {
        return element + "-" + value + "-" + color;
    }

    public static Card parse(String s) {
        String[] p = s.split("-");
        return new Card(Element.valueOf(p[0]), Integer.parseInt(p[1]), Color.valueOf(p[2]));
    }
}
