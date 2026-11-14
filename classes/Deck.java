import java.util.Random;

public class Deck {

    private final Random random = new Random();

    public Card draw() {
        Card.Elements element = Card.Elements.values()[random.nextInt(Card.Elements.values().length)];
        Card.Colors color = Card.Colors.values()[random.nextInt(Card.Colors.values().length)];
        int value = random.nextInt(9) + 1; // 1-9
        return new Card(element, color, value);
    }
}