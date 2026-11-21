// DefensivePlayerAgent.java
// Defensive AI: tries to stop the OPPONENT from filling their pile, ignoring its own pile.
// The opponent only gets a card when it wins the round, so this AI plays the card that is
// most likely to win (or tie) against the cards the opponent needs most.
// Ties between equally protective cards are broken by value (higher = safer).
 
import java.util.ArrayList;
import java.util.List;
 
public class DefensivePlayerAgent extends PlayerAgent {
 
    private static final double MAX_VALUE = 10.0;   // highest card value in the pool
 
    @Override
    protected String getStrategy() {
        return "defensive";
    }
 
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        double[] threat = elementThreat(opponentPile);
 
        int best = 0;
        double bestScore = -1;
        for (int i = 0; i < hand.size(); i++) {
            double score = protection(hand.get(i), threat);
            if (score > bestScore
                    || (score == bestScore && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestScore = score;
            }
        }
        return best;
    }
 
    /* How dangerous it is to let the opponent win a card of each element (indexed by ordinal).
       A card is dangerous if it brings the opponent's pile closer to winning, and it weighs
       10 times more for every step it gets closer (a card that completes the pile weighs 100). */
    private double[] elementThreat(List<Card> opponentPile) {
        double[] threat = new double[Card.Element.values().length];
        int current = Rules.cardsToWin(opponentPile);
 
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                List<Card> pileIfTheyWin = new ArrayList<>(opponentPile);
                pileIfTheyWin.add(new Card(e, 1, c));
                int after = Rules.cardsToWin(pileIfTheyWin);
                if (after < current) {
                    threat[e.ordinal()] += Math.pow(10, 2 - after);
                }
            }
        }
        return threat;
    }
 
    /* How much threat this card is expected to stop. The opponent's card is unknown, so for
       each element we take the chance that this card beats or ties it (a tie also stops them,
       since both cards are discarded):
         - opponent element is beaten by ours  -> always stopped
         - opponent element beats ours         -> never stopped
         - same element                        -> stopped if our value is >= theirs (uniform 1-10) */
    private double protection(Card card, double[] threat) {
        double score = 0;
        for (Card.Element e : Card.Element.values()) {
            double stops;
            if (card.element == e) {
                stops = card.value / MAX_VALUE;
            } else if (card.element.beats(e)) {
                stops = 1.0;
            } else {
                stops = 0.0;
            }
            score += threat[e.ordinal()] * stops;
        }
        return score;
    }
}
 