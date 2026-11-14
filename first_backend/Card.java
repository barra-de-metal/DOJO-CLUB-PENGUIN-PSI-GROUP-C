// Card.java
// Una carta: elemento + valor + color. Inmutable.

public class Card {

    public enum Element {
        FIRE, ICE, WATER;

        // Fuego vence a hielo, hielo vence a agua, agua vence a fuego
        public boolean beats(Element other) {
            return (this == FIRE && other == ICE)
                || (this == ICE && other == WATER)
                || (this == WATER && other == FIRE);
        }
    }

    public enum Color { RED, ORANGE, YELLOW, VIOLET }

    public final Element element;
    public final int value;      // 1-9 normales, 10+ especiales
    public final Color color;

    public Card(Element element, int value, Color color) {
        this.element = element;
        this.value = value;
        this.color = color;
    }

    public boolean isSpecial() {
        return value >= 10;
    }

    // Formato para mandar la carta en un mensaje ACL: FIRE-7-RED
    @Override
    public String toString() {
        return element + "-" + value + "-" + color;
    }

    public static Card parse(String s) {
        String[] p = s.split("-");
        return new Card(Element.valueOf(p[0]), Integer.parseInt(p[1]), Color.valueOf(p[2]));
    }
}
