// AdaptivePlayerAgent.java
// Adaptive AI: attacks (goes for its own win) and defends when the opponent gets ahead,
// and LEARNS from its results how early it should start defending.
//
// The "defend margin" (0..4) is how many cards ahead the opponent must be before it defends:
//   0 = defend unless we are the ones ahead   (very defensive)
//   1 = defend as soon as the opponent is closer to winning than we are
//   2-3 = defend only when the opponent is clearly ahead
//   4 = never defend                           (pure aggressive)
//
// Every margin has a weight, and each match it plays with one chosen at random in
// proportion to the weights. After the match, the weight of the margin it used goes up
// if it won and down if it lost, so winning behaviours get picked more often and losing
// ones less often. Weights are kept relative to each other (they always sum to MARGINS),
// so it still learns which margin is "less bad" when it loses against everything.
// Results persist while the agent is alive (they reset when the platform restarts).
// It extends DefensivePlayerAgent, so super.chooseCard() is the defensive behaviour.
 
import java.util.ArrayList;
import java.util.List;
 
public class AdaptivePlayerAgent extends DefensivePlayerAgent {
 
    private static final int MARGINS = 5;              // defend margins 0..4
    private static final double LEARNING_RATE = 0.1;   // win: weight x 1.1, loss: weight / 1.1
    private static final double MIN_WEIGHT = 0.05;     // no margin ever becomes impossible
 
    private final double[] weights = {1, 1, 1, 1, 1};  // one per margin, all equal at the start
    private int margin = 1;                            // margin used in the current match
    private int matches = 0;
    private int wins = 0;
 
    @Override
    protected String getStrategy() {
        return "adaptive";
    }
 
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        boolean opponentAhead =
                Rules.cardsToWin(ownPile) - Rules.cardsToWin(opponentPile) >= margin;
        if (opponentAhead) {
            return super.chooseCard(hand, ownPile, opponentPile);   // defend
        }
        return aggressiveChoice(hand, ownPile);                     // attack
    }
 
    /* Same logic as AgressivePlayerAgent: the card that leaves the own pile closest to a win;
       ties are broken by value */
    private int aggressiveChoice(List<Card> hand, List<Card> ownPile) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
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
 
    /* ---- Learning ---- */
 
    /* Before each match: pick a margin at random, in proportion to its weight */
    @Override
    protected void onNewMatch() {
        double total = 0;
        for (double w : weights) total += w;
 
        double r = random.nextDouble() * total;
        margin = MARGINS - 1;
        for (int m = 0; m < MARGINS; m++) {
            r -= weights[m];
            if (r <= 0) {
                margin = m;
                break;
            }
        }
    }
 
    /* After each match: reinforce the margin if we won, weaken it if we lost.
       A match without winner changes nothing. */
    @Override
    protected void onMatchOver(int winner) {
        matches++;
        if (winner == myId) {
            wins++;
            weights[margin] *= 1 + LEARNING_RATE;
        } else if (winner != 0) {
            weights[margin] /= 1 + LEARNING_RATE;
        }
        normalizeWeights();
 
        if (matches % 100 == 0) {   // DEBUG: shows what it has learned so far
            printStats();
        }
    }
 
    /* Keeps the weights relative: they always sum to MARGINS, with a minimum per margin */
    private void normalizeWeights() {
        double total = 0;
        for (double w : weights) total += w;
        for (int m = 0; m < MARGINS; m++) {
            weights[m] = Math.max(MIN_WEIGHT, weights[m] * MARGINS / total);
        }
    }
 
    // DEBUG
    private void printStats() {
        double total = 0;
        for (double w : weights) total += w;
 
        StringBuilder sb = new StringBuilder(getLocalName() + " after " + matches
                + " matches (" + wins + " won), chance of each margin:");
        for (int m = 0; m < MARGINS; m++) {
            sb.append(String.format("  %d: %.0f%%", m, 100.0 * weights[m] / total));
        }
        System.out.println(sb);
    }
}
 