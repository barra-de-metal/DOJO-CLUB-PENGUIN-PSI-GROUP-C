// AgressivePlayerAgent.java
// Aggressive AI: always plays the card that brings its OWN pile closest to a win,
// ignoring what the opponent needs. Ties are broken by value (higher = more likely
// to win the round).
 
import java.util.List;
 
public class AgressivePlayerAgent extends PlayerAgent {
 
    @Override
    protected String getStrategy() {
        return "aggressive";
    }
 
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        return Strategies.aggressiveChoice(hand, ownPile);
    }
}
