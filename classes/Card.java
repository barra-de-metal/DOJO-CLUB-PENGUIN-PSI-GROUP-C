public class Card {

    public enum Elements { FIRE, WATER, ICE }
    public enum Colors { RED, ORANGE, YELLOW, VIOLET }

    private final Elements element;
    private final Colors color;
    private final int numValue;

    public Card(Elements element, Colors color, int numValue) {
        this.element = element;
        this.color = color;
        this.numValue = numValue;
    }

    public Elements getElement() { return element; }
    public Colors getColor() { return color; }
    public int getNumValue() { return numValue; }

    /** true si el elemento 'a' vence al elemento 'b' */
    private static boolean elementBeats(Elements a, Elements b) {
        switch (a) {
            case FIRE:  return b == Elements.ICE;
            case WATER: return b == Elements.FIRE;
            case ICE:   return b == Elements.WATER;
            default:    return false;
        }
    }

    /** Devuelve 1 si esta carta gana, -1 si pierde, 0 si empata. */
    public int compareAgainst(Card rival) {
        if (elementBeats(this.element, rival.element)) return 1;
        if (elementBeats(rival.element, this.element)) return -1;
        // Mismo elemento: gana el número más alto
        return Integer.compare(this.numValue, rival.numValue);
    }

    @Override
    public String toString() {
        return element + "-" + numValue + "-" + color;
    }
}