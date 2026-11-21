// AgressivePlayerAgent.java
// Aggressive AI: always plays the card that brings its OWN pile closest to a win,
// ignoring what the opponent needs. Ties are broken by value (higher = more likely
// to win the round).
 
import java.util.ArrayList;
import java.util.List;
 
public class AgressivePlayerAgent extends PlayerAgent {
 
    @Override
    protected String getStrategy() {
        return "aggressive";
    }
 
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            // How many cards would the own pile still need if this card won the round?
            List<Card> pileIfWon = new ArrayList<>(ownPile);
            pileIfWon.add(hand.get(i));
            int distance = Rules.cardsToWin(pileIfWon);
 
            if (distance < bestDistance
                    || (distance == bestDistance && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestDistance = distance;
            }
        }
        return best;
    }
}
 