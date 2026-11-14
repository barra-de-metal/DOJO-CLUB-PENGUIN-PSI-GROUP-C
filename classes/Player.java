import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Player {

    public Deck playerDeck = new Deck(false);
    public ArrayList<Card> winningPile = new ArrayList<>();

    public Player(Deck playerDeck) {
        this.playerDeck = playerDeck;
    }
}