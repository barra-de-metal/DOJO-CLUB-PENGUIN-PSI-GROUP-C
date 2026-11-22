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

    /** true if element 'a' beats element 'b' */
    private static boolean elementBeats(Elements a, Elements b) {
        switch (a) {
            case FIRE:  return b == Elements.ICE;
            case WATER: return b == Elements.FIRE;
            case ICE:   return b == Elements.WATER;
            default:    return false;
        }
    }

    /** Returns 1 if this card wins, -1 if it loses, 0 if it draws. */
    public int compareAgainst(Card rival) {
        if (elementBeats(this.element, rival.element)) return 1;
        if (elementBeats(rival.element, this.element)) return -1;
        // Same element: the higher number wins
        return Integer.compare(this.numValue, rival.numValue);
    }

    @Override
    public String toString() {
        return element + "-" + numValue + "-" + color;
    }
}