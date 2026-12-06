// MetaTrainingPlan.java
// Schedule and league table of a meta-training: every selected AI plays every other one.
// Independent from JADE, so it can be tested on its own.
//
// With 3 AIs (A, B, C) and 10000 matches per pair, each pair plays 10000 matches in total:
// A-B, A-C and B-C. The matches of a pair can be split into several cycles (blocks); every
// cycle plays all the pairs once before the next cycle starts. With cycles = 1 each pair
// plays all its matches in a single block. More cycles mix the opponents, so a learning AI
// does not spend a long stretch against only one of them and forget how to beat the others.

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MetaTrainingPlan {

    /** A block of consecutive matches between two AIs (indices into the list of selected AIs). */
    public static final class Fixture {
        public final int cycle;     // 1-based
        public final int first;     // plays as player 1 in odd matches, as player 2 in even ones
        public final int second;
        public final int matches;

        private Fixture(int cycle, int first, int second, int matches) {
            this.cycle = cycle;
            this.first = first;
            this.second = second;
            this.matches = matches;
        }
    }

    private final int players;
    private final int matchesPerPair;
    private final int cycles;
    private final List<Fixture> fixtures;

    private MetaTrainingPlan(int players, int matchesPerPair, int cycles, List<Fixture> fixtures) {
        this.players = players;
        this.matchesPerPair = matchesPerPair;
        this.cycles = cycles;
        this.fixtures = Collections.unmodifiableList(fixtures);
    }

    /**
     * @param players        number of AIs (at least 2)
     * @param matchesPerPair matches every pair of AIs plays in total
     * @param cycles         how many blocks the matches of each pair are split into (1..matchesPerPair)
     */
    public static MetaTrainingPlan create(int players, int matchesPerPair, int cycles) {
        if (players < 2) {
            throw new IllegalArgumentException("Meta-training needs at least two AIs");
        }
        if (matchesPerPair < 1) {
            throw new IllegalArgumentException("Matches per pair must be at least 1");
        }
        if (cycles < 1 || cycles > matchesPerPair) {
            throw new IllegalArgumentException("Cycles must be between 1 and " + matchesPerPair);
        }
        long total = (long) players * (players - 1) / 2 * matchesPerPair;
        if (total > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Too many matches in total (" + total + ")");
        }

        List<Fixture> fixtures = new ArrayList<>();
        for (int c = 0; c < cycles; c++) {
            // The matches of a pair are split as evenly as possible among the cycles.
            int size = matchesPerPair / cycles + (c < matchesPerPair % cycles ? 1 : 0);
            for (int i = 0; i < players; i++) {
                for (int j = i + 1; j < players; j++) {
                    fixtures.add(new Fixture(c + 1, i, j, size));
                }
            }
        }
        return new MetaTrainingPlan(players, matchesPerPair, cycles, fixtures);
    }

    public List<Fixture> fixtures() { return fixtures; }
    public int players() { return players; }
    public int matchesPerPair() { return matchesPerPair; }
    public int cycles() { return cycles; }
    public int pairCount() { return players * (players - 1) / 2; }
    public int totalMatches() { return pairCount() * matchesPerPair; }

    /** Results of the whole meta-training. */
    public static final class League {
        private final List<String> names;
        private final List<String> details;
        private final int[][] wins;     // wins[i][j]: matches of i against j won by i
        private final int[][] played;   // played[i][j]: matches between i and j (symmetric)

        public League(List<String> names, List<String> details) {
            if (names.size() != details.size()) {
                throw new IllegalArgumentException("names and details must have the same size");
            }
            this.names = new ArrayList<>(names);
            this.details = new ArrayList<>(details);
            this.wins = new int[names.size()][names.size()];
            this.played = new int[names.size()][names.size()];
        }

        /** Adds the result of a block of matches between two AIs. */
        public void record(int first, int second, int firstWins, int secondWins, int noWinner) {
            wins[first][second] += firstWins;
            wins[second][first] += secondWins;
            int total = firstWins + secondWins + noWinner;
            played[first][second] += total;
            played[second][first] += total;
        }

        public int wins(int player) {
            int sum = 0;
            for (int j = 0; j < names.size(); j++) sum += wins[player][j];
            return sum;
        }

        public int losses(int player) {
            int sum = 0;
            for (int j = 0; j < names.size(); j++) sum += wins[j][player];
            return sum;
        }

        public int played(int player) {
            int sum = 0;
            for (int j = 0; j < names.size(); j++) sum += played[player][j];
            return sum;
        }

        /** Player indices from best to worst: most wins first, then fewest losses. */
        public List<Integer> ranking() {
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) order.add(i);
            order.sort((a, b) -> {
                if (wins(a) != wins(b)) return Integer.compare(wins(b), wins(a));
                if (losses(a) != losses(b)) return Integer.compare(losses(a), losses(b));
                return Integer.compare(a, b);
            });
            return order;
        }

        /** Multi-line text: ranking plus head-to-head table (row AI against column AI). */
        public String format() {
            int width = 4;
            for (String name : names) width = Math.max(width, name.length());
            int detailWidth = 0;
            for (String detail : details) detailWidth = Math.max(detailWidth, detail.length());

            StringBuilder sb = new StringBuilder();
            sb.append("Ranking (most wins first):\n");
            int position = 1;
            for (int i : ranking()) {
                int p = played(i);
                sb.append(String.format("  %2d. %-" + width + "s %-" + detailWidth + "s  wins %d  losses %d"
                                + "  no winner %d  win rate %s%n",
                        position++, names.get(i), details.get(i), wins(i), losses(i),
                        p - wins(i) - losses(i), percent(wins(i), p)));
            }

            sb.append("\nHead-to-head (row beats column, % of the matches they played):\n");
            sb.append(String.format("  %-" + width + "s", ""));
            for (String name : names) sb.append(String.format("  %" + Math.max(7, width) + "s", name));
            sb.append('\n');
            for (int i = 0; i < names.size(); i++) {
                sb.append(String.format("  %-" + width + "s", names.get(i)));
                for (int j = 0; j < names.size(); j++) {
                    String cell = i == j ? "-" : percent(wins[i][j], played[i][j]);
                    sb.append(String.format("  %" + Math.max(7, width) + "s", cell));
                }
                sb.append('\n');
            }
            return sb.toString();
        }

        private static String percent(int part, int whole) {
            return whole == 0 ? "n/a" : String.format("%.1f%%", 100.0 * part / whole);
        }
    }

    public League newLeague(List<String> names, List<String> details) {
        if (names.size() != players) {
            throw new IllegalArgumentException("Expected " + players + " names, got " + names.size());
        }
        return new League(names, details);
    }
}
