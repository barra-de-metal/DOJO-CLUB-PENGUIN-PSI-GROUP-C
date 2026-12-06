// DefensivePlayerAgent.java
// Defensive AI: tries to stop the OPPONENT from filling their pile, ignoring its own pile.
// The opponent only gets a card when it wins the round, so this AI plays the card that is
// most likely to win (or tie) against the cards the opponent needs most.
// Ties between equally protective cards are broken by value (higher = safer).
 
import java.util.List;
 
public class DefensivePlayerAgent extends PlayerAgent {
 
    @Override
    protected String getStrategy() {
        return "defensive";
    }

    // The logic lives in Strategies.defensiveChoice (shared with the headless trainer).
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        return Strategies.defensiveChoice(hand, ownPile, opponentPile);
    }
}
