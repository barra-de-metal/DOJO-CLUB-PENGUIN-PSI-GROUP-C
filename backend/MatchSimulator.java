// MatchSimulator.java
// Plays a full match between two Strategies without JADE. It follows the same rules as
// MainAgent.playMatch (finite pool, hands of five, ties discard both cards, pile cleared
// when a point is scored, reshuffle when pool and hands are empty).

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

public final class MatchSimulator {

    private static final int HAND_SIZE = 5;

    private MatchSimulator() {}

    public static final class Result {
        public final int winner;   // 1, 2 or 0 (no winner)
        public final int rounds;
        public final int player1Points;
        public final int player2Points;

        Result(int winner, int rounds, int player1Points, int player2Points) {
            this.winner = winner;
            this.rounds = rounds;
            this.player1Points = player1Points;
            this.player2Points = player2Points;
        }
    }

    public static Result play(GameConfig config, Strategy s1, Strategy s2,
                              Consumer<List<Card>> shuffler) {
        List<Card> poolCards = config.getPoolCards();
        s1.onMatchStart(1, poolCards);
        s2.onMatchStart(2, poolCards);

        List<Card> pool = Rules.buildDeck(config);
        shuffler.accept(pool);
        List<Card> hand1 = new ArrayList<>();
        List<Card> hand2 = new ArrayList<>();
        deal(pool, hand1, hand2);
        List<Card> pile1 = new ArrayList<>();
        List<Card> pile2 = new ArrayList<>();

        int[] scores = new int[3];
        int winner = 0;
        int roundsPlayed = 0;

        for (int round = 1; round <= config.getMaxRounds(); round++) {
            roundsPlayed = round;
            if (pool.isEmpty() && hand1.isEmpty() && hand2.isEmpty()) {
                pool.addAll(Rules.buildDeck(config));
                shuffler.accept(pool);
                deal(pool, hand1, hand2);
            }

            int i1 = -1;
            int i2 = -1;
            if (!hand1.isEmpty()) {
                GameContext ctx = new GameContext(scores[1], scores[2], config.getPointsToWin(),
                        round, config.getMaxRounds(), pool.size());
                i1 = validIndex(s1.choose(Collections.unmodifiableList(hand1),
                        Collections.unmodifiableList(pile1), Collections.unmodifiableList(pile2), ctx),
                        hand1.size());
            }
            if (!hand2.isEmpty()) {
                GameContext ctx = new GameContext(scores[2], scores[1], config.getPointsToWin(),
                        round, config.getMaxRounds(), pool.size());
                i2 = validIndex(s2.choose(Collections.unmodifiableList(hand2),
                        Collections.unmodifiableList(pile2), Collections.unmodifiableList(pile1), ctx),
                        hand2.size());
            }

            Card c1 = i1 >= 0 ? hand1.remove(i1) : null;
            Card c2 = i2 >= 0 ? hand2.remove(i2) : null;
            if (c1 != null && !pool.isEmpty()) hand1.add(pool.remove(pool.size() - 1));
            if (c2 != null && !pool.isEmpty()) hand2.add(pool.remove(pool.size() - 1));

            if (c1 != null && c2 != null) {
                s1.onRoundResult(c1, c2);
                s2.onRoundResult(c2, c1);
                Rules.Result result = Rules.resolve(c1, c2);
                if (result == Rules.Result.ENEMY) {
                    pile1.add(c1);
                    if (Rules.isWin(pile1)) {
                        scores[1]++;
                        pile1.clear();
                        if (scores[1] >= config.getPointsToWin()) winner = 1;
                    }
                } else if (result == Rules.Result.YOU) {
                    pile2.add(c2);
                    if (Rules.isWin(pile2)) {
                        scores[2]++;
                        pile2.clear();
                        if (scores[2] >= config.getPointsToWin()) winner = 2;
                    }
                }
            }
            if (winner != 0) break;
        }

        s1.onMatchOver(winner);
        s2.onMatchOver(winner);
        return new Result(winner, roundsPlayed, scores[1], scores[2]);
    }

    private static void deal(List<Card> pool, List<Card> hand1, List<Card> hand2) {
        for (int i = 0; i < HAND_SIZE; i++) {
            if (!pool.isEmpty()) hand1.add(pool.remove(pool.size() - 1));
            if (!pool.isEmpty()) hand2.add(pool.remove(pool.size() - 1));
        }
    }

    /* MainAgent plays card 0 when a player answers with an invalid index. */
    private static int validIndex(int index, int handSize) {
        return index >= 0 && index < handSize ? index : 0;
    }
}
