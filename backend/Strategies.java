// Strategies.java
// The heuristic AIs (random, aggressive, defensive, fixed-margin adaptive) as plain Java,
// shared by the JADE agents and the headless trainer.

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class Strategies {

    /* Highest card value in the usual pools (1-9); used to estimate the chance of winning a tie-break. */
    static final double MAX_VALUE = 9.0;

    private Strategies() {}

    public static Strategy random(Random random) {
        return (hand, own, opp, ctx) -> random.nextInt(hand.size());
    }

    public static Strategy aggressive() {
        return (hand, own, opp, ctx) -> aggressiveChoice(hand, own);
    }

    public static Strategy defensive() {
        return (hand, own, opp, ctx) -> defensiveChoice(hand, own, opp);
    }

    /* Same rule as AdaptivePlayerAgent with a fixed margin (0..4), but without learning or files. */
    public static Strategy adaptive(int margin) {
        return (hand, own, opp, ctx) -> {
            boolean opponentAhead = Rules.cardsToWin(own) - Rules.cardsToWin(opp) >= margin;
            return opponentAhead ? defensiveChoice(hand, own, opp) : aggressiveChoice(hand, own);
        };
    }

    /* "random", "aggressive", "defensive" or "adaptive:<margin>". Returns null for any other name. */
    public static Strategy parse(String spec, Random random) {
        String s = spec.trim().toLowerCase();
        switch (s) {
            case "random": return random(random);
            case "aggressive": return aggressive();
            case "defensive": return defensive();
            default:
                if (s.startsWith("adaptive:")) {
                    int margin = Integer.parseInt(s.substring("adaptive:".length()).trim());
                    return adaptive(margin);
                }
                return null;
        }
    }

    /* The card that leaves the own pile closest to a win; ties are broken by value. */
    static int aggressiveChoice(List<Card> hand, List<Card> ownPile) {
        int ownMask = Rules.pileMask(ownPile);
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            int distance = Rules.cardsToWinMask(ownMask | Rules.cardBit(hand.get(i)));
            if (distance < bestDistance
                    || (distance == bestDistance && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestDistance = distance;
            }
        }
        return best;
    }

    /* The card expected to stop most of what the opponent needs; ties are broken by value. */
    static int defensiveChoice(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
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
    static double[] elementThreat(List<Card> opponentPile) {
        double[] threat = new double[Card.Element.values().length];
        int mask = Rules.pileMask(opponentPile);
        int current = Rules.cardsToWinMask(mask);
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                int after = Rules.cardsToWinMask(mask | Rules.cardBit(new Card(e, 1, c)));
                if (after < current) {
                    threat[e.ordinal()] += Math.pow(10, 2 - after);
                }
            }
        }
        return threat;
    }

    /* Probability that this card stops (beats or ties) an opponent card of element e:
       beaten element -> always, beating element -> never, same element -> value / MAX_VALUE. */
    static double stopChance(Card card, Card.Element e) {
        if (card.element == e) return Math.min(1.0, card.value / MAX_VALUE);
        return card.element.beats(e) ? 1.0 : 0.0;
    }

    /* How much threat this card is expected to stop. */
    static double protection(Card card, double[] threat) {
        double score = 0;
        for (Card.Element e : Card.Element.values()) {
            score += threat[e.ordinal()] * stopChance(card, e);
        }
        return score;
    }
}
