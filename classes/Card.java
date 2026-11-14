public class Card {

    enum Elements {FIRE, WATER, ICE};
    enum Colors {RED, ORANGE, YELLOW, VIOLET};

    private Elements element;
    private Colors color;
    private int numValue;

    public Card(Elements element, Colors color, int numValue) {
        this.element = element;
        this.color = color;
        this.numValue = numValue;
    }

    public boolean doesPlayer1Win(Elements playerElement, Elements rivalElement) {
        switch (playerElement) {
            case FIRE:
                return rivalElement == Elements.ICE;
            case WATER:
                return rivalElement == Elements.FIRE;
            case ICE:
                return rivalElement == Elements.WATER;
            default:
                return false;
        }
    }
}