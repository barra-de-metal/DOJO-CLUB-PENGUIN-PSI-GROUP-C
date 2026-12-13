// TreePolicy.java
// Decision-tree learning player, independent from JADE.
//
//  - Model: a regression tree (CART, variance reduction) that predicts Q(state, card), the
//    discounted return expected after playing that card. The AI plays the card of its hand with
//    the highest prediction. Unlike the linear RLPolicy, the tree can capture "if the opponent is
//    one card from winning AND I cannot win the round, then ..." rules without hand-made products
//    of features, and it can be printed as readable rules (see toText()).
//  - Learning: trees cannot be updated by gradient, so the AI works in rounds (fitted Monte Carlo
//    policy iteration): play matches with the current tree (epsilon-greedy), store one sample
//    (features of the chosen card -> discounted return) per decision in a bounded replay buffer,
//    and every `refitEvery` matches fit a NEW tree on the buffer. The buffer is a ring, so old
//    data from older policies is forgotten and the samples stay roughly on-policy.
//  - Options (see setAdvantage / setExcluded): the tree can be trained on the ADVANTAGE of a card
//    (return minus what a small baseline tree predicts for the situation) instead of the raw
//    return, so it spends its splits telling cards apart instead of predicting who is winning;
//    and features can be excluded by name (training only; a saved tree already knows what it uses).
//  - Bootstrap: until the first tree exists the AI plays the aggressive heuristic (plus
//    exploration), so the first data set is already reasonable.
//  - Rewards: identical to RLPolicy (+1/-1 at the end, plus (own - opponent points)/pointsToWin
//    whenever the score changes), so both learners can be compared.
//  - Card counting: CardTracker, like RLPolicy.
//
// Flags: `learning` stores samples and refits; `explore` enables epsilon-greedy.

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Random;

public final class TreePolicy implements Strategy {

    private static final String FORMAT_VERSION = "1";
    private static final double GAMMA = 0.99;

    static final String[] FEATURE_NAMES = {
        "progress",          // 0  how many steps closer to winning the card brings the own pile (0..1)
        "afterDistance",     // 1  cards still needed after playing it (0 = completes the pile)
        "beforeDistance",    // 2  cards needed now
        "oppDistance",       // 3  cards the opponent needs now
        "value",             // 4  card value / 10
        "valueVsHand",       // 5  value minus the mean value of the hand
        "winProb",           // 6  chance of winning the round vs the cards the opponent may hold
        "leak",              // 7  chance of losing the round to a card that helps the opponent
        "leakComplete",      // 8  ... that completes the opponent's pile
        "ownAvail",          // 9  chance that a later card keeps helping the pile after this one
        "protection",        // 10 defensive score of the card, relative to the best card in hand
        "isAggressivePick",  // 11 1 if the aggressive heuristic would play this card
        "isDefensivePick",   // 12 1 if the defensive heuristic would play this card
        "distinctLeft",      // 13 distinct elements left in hand without this card
        "ownFrac",           // 14 own score / points to win
        "oppFrac",           // 15 opponent score / points to win
        "pointsToWin",       // 16 points needed to win the match / 10
        "roundFrac",         // 17 round / max rounds
        "deckFrac"           // 18 cards left in the deck / pool size
    };
    public static final int FEATURES = FEATURE_NAMES.length;

    /* Features that describe the situation, not the card (same for every card of a hand). */
    private static final int[] STATE_FEATURES = {2, 3, 14, 15, 16, 17, 18};

    /* ---- Hyperparameters (adjustable) ---- */
    private int maxDepth = 8;
    private int minLeaf = 40;
    private int bins = 24;
    private int bufferCapacity = 150_000;
    private int refitEvery = 1000;        // training matches between two refits
    private int minSamples = 2000;        // do not fit with less data than this
    private double epsilon = 0.10;
    private boolean advantage = true;          // train on (return - baseline(state))
    private int baselineDepth = 5;
    private int baselineMinLeaf = 200;
    private final boolean[] excluded = new boolean[FEATURES];

    private final Random random;
    private final CardTracker tracker = new CardTracker();
    private Node root = null;

    private boolean learning = false;
    private boolean explore = false;

    /* ---- Replay buffer (ring) ---- */
    private float[] bufferX = new float[0];
    private float[] bufferY = new float[0];
    private int bufferSize = 0;
    private int bufferHead = 0;

    /* ---- Statistics ---- */
    private long matches = 0;
    private long wins = 0;
    private long losses = 0;
    private long fits = 0;
    private int matchesSinceFit = 0;

    /* ---- Current match ---- */
    private int myId = -1;
    private final List<Step> steps = new ArrayList<>();
    private boolean hasLastScore = false;
    private int lastOwnScore;
    private int lastOppScore;

    private static final class Step {
        final float[] row;
        double reward;
        Step(float[] row) { this.row = row; }
    }

    /* Immutable tree node: a leaf when feature < 0. */
    private static final class Node {
        final int feature;
        final double threshold;   // x[feature] <= threshold goes left
        final Node left;
        final Node right;
        final double value;
        final int samples;

        Node(double value, int samples) {
            this.feature = -1; this.threshold = 0; this.left = null; this.right = null;
            this.value = value; this.samples = samples;
        }

        Node(int feature, double threshold, Node left, Node right, int samples) {
            this.feature = feature; this.threshold = threshold; this.left = left; this.right = right;
            this.value = 0; this.samples = samples;
        }

        boolean isLeaf() { return feature < 0; }
    }

    public TreePolicy(long seed) {
        this.random = new Random(seed);
    }

    /* Copy for self-play: shares the (immutable) tree, keeps exploring, does not learn. */
    public TreePolicy snapshot(long seed) {
        TreePolicy copy = new TreePolicy(seed);
        copy.root = root;
        copy.epsilon = epsilon;
        copy.explore = true;
        return copy;
    }

    /* ---- Configuration ---- */

    public void setLearning(boolean learning) { this.learning = learning; }
    public void setExplore(boolean explore) { this.explore = explore; }
    public boolean isLearning() { return learning; }
    public void setEpsilon(double epsilon) { this.epsilon = Math.max(0, Math.min(1, epsilon)); }
    public void setMaxDepth(int depth) { this.maxDepth = Math.max(1, depth); }
    public void setMinLeaf(int samples) { this.minLeaf = Math.max(1, samples); }
    public void setRefitEvery(int matches) { this.refitEvery = Math.max(1, matches); }
    public void setAdvantage(boolean on) { this.advantage = on; }

    /* Comma-separated feature names the tree must not use (see FEATURE_NAMES). Empty = use all. */
    public void setExcluded(String names) {
        Arrays.fill(excluded, false);
        if (names == null) return;
        for (String raw : names.split(",")) {
            String name = raw.trim();
            if (name.isEmpty()) continue;
            int found = -1;
            for (int f = 0; f < FEATURES; f++) {
                if (FEATURE_NAMES[f].equalsIgnoreCase(name)) found = f;
            }
            if (found < 0) throw new IllegalArgumentException("Unknown tree feature '" + name
                    + "'. Valid: " + String.join(", ", FEATURE_NAMES));
            excluded[found] = true;
        }
    }

    public void setBufferCapacity(int samples) {
        this.bufferCapacity = Math.max(1000, samples);
        bufferX = new float[0]; bufferY = new float[0]; bufferSize = 0; bufferHead = 0;
    }
    public long getMatches() { return matches; }
    public long getWins() { return wins; }
    public boolean hasTree() { return root != null; }

    /* ---- Strategy ---- */

    @Override
    public void onMatchStart(int id) {
        onMatchStart(id, new ArrayList<Card>());
    }

    @Override
    public void onMatchStart(int id, List<Card> pool) {
        myId = id;
        steps.clear();
        hasLastScore = false;
        tracker.reset(pool);
    }

    @Override
    public void onRoundResult(Card ownCard, Card opponentCard) {
        tracker.observe(ownCard, opponentCard);
    }

    @Override
    public int choose(List<Card> hand, List<Card> own, List<Card> opp, GameContext ctx) {
        if (hasLastScore) {
            int delta = (ctx.ownScore - lastOwnScore) - (ctx.oppScore - lastOppScore);
            if (delta != 0) addReward((double) delta / ctx.pointsToWin);
        }
        lastOwnScore = ctx.ownScore;
        lastOppScore = ctx.oppScore;
        hasLastScore = true;

        if (hand.size() == 1) return 0;

        float[][] rows = features(hand, own, opp, ctx);
        int action;
        if (explore && random.nextDouble() < epsilon) {
            action = random.nextInt(hand.size());
        } else if (root == null) {
            action = Strategies.aggressiveChoice(hand, own);   // bootstrap until the first tree
        } else {
            action = 0;
            double best = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < rows.length; i++) {
                double q = predict(root, rows[i]);
                if (q > best || (q == best && hand.get(i).value > hand.get(action).value)) {
                    best = q;
                    action = i;
                }
            }
        }
        if (learning) steps.add(new Step(rows[action]));
        return action;
    }

    @Override
    public void onMatchOver(int winner) {
        double terminal = 0;
        if (winner != 0) terminal = winner == myId ? 1 : -1;
        if (learning) {
            matches++;
            if (terminal > 0) wins++;
            if (terminal < 0) losses++;
            if (!steps.isEmpty()) {
                addReward(terminal);
                store();
                if (++matchesSinceFit >= refitEvery) refit();
            }
        }
        steps.clear();
        hasLastScore = false;
    }

    /* Fits a tree with the data collected so far (call it when a training series ends). */
    public void flush() {
        if (matchesSinceFit > 0) refit();
    }

    private void addReward(double reward) {
        if (!steps.isEmpty()) steps.get(steps.size() - 1).reward += reward;
    }

    /* ---- Features ---- */

    /* One feature row per card in hand. */
    float[][] features(List<Card> hand, List<Card> own, List<Card> opp, GameContext ctx) {
        int ownMask = Rules.pileMask(own);
        int oppMask = Rules.pileMask(opp);
        int before = Rules.cardsToWinMask(ownMask);
        int oppDistance = Rules.cardsToWinMask(oppMask);
        double ownFrac = (double) ctx.ownScore / ctx.pointsToWin;
        double oppFrac = (double) ctx.oppScore / ctx.pointsToWin;

        List<Card> unseen = tracker.unseen(hand);
        int unseenCount = unseen.size();
        boolean[] oppProgress = new boolean[unseenCount];
        boolean[] oppComplete = new boolean[unseenCount];
        for (int u = 0; u < unseenCount; u++) {
            int after = Rules.cardsToWinMask(oppMask | Rules.cardBit(unseen.get(u)));
            oppProgress[u] = after < oppDistance;
            oppComplete[u] = after == 0;
        }

        double poolSize = tracker.knowsPool() ? tracker.poolSize() : 36;
        double meanValue = 0;
        for (Card c : hand) meanValue += c.value;
        meanValue /= hand.size();

        int aggressivePick = Strategies.aggressiveChoice(hand, own);
        int defensivePick = Strategies.defensiveChoice(hand, own, opp);
        double[] threat = Strategies.elementThreat(opp);
        double[] protection = new double[hand.size()];
        double maxProtection = 0;
        for (int i = 0; i < hand.size(); i++) {
            protection[i] = Strategies.protection(hand.get(i), threat);
            maxProtection = Math.max(maxProtection, protection[i]);
        }

        float[][] rows = new float[hand.size()][FEATURES];
        for (int i = 0; i < hand.size(); i++) {
            Card c = hand.get(i);
            int pileMask = ownMask | Rules.cardBit(c);
            int after = Rules.cardsToWinMask(pileMask);

            double wins = 0, ties = 0, leak = 0, leakComplete = 0;
            for (int u = 0; u < unseenCount; u++) {
                Rules.Result result = Rules.resolve(c, unseen.get(u));
                if (result == Rules.Result.ENEMY) {
                    wins++;
                } else if (result == Rules.Result.TIE) {
                    ties++;
                } else {
                    if (oppProgress[u]) leak++;
                    if (oppComplete[u]) leakComplete++;
                }
            }
            double ownAvail = 0;
            if (after > 0) {
                for (int u = 0; u < unseenCount; u++) {
                    if (Rules.cardsToWinMask(pileMask | Rules.cardBit(unseen.get(u))) < after) ownAvail++;
                }
                ownAvail /= unseenCount;
            }
            boolean[] left = new boolean[Card.Element.values().length];
            int distinct = 0;
            for (int j = 0; j < hand.size(); j++) {
                if (j != i && !left[hand.get(j).element.ordinal()]) {
                    left[hand.get(j).element.ordinal()] = true;
                    distinct++;
                }
            }

            float[] f = rows[i];
            f[0] = (float) ((before - after) / 3.0);
            f[1] = after;
            f[2] = before;
            f[3] = oppDistance;
            f[4] = (float) (c.value / 10.0);
            f[5] = (float) ((c.value - meanValue) / 10.0);
            f[6] = (float) ((wins + 0.5 * ties) / unseenCount);
            f[7] = (float) (leak / unseenCount);
            f[8] = (float) (leakComplete / unseenCount);
            f[9] = (float) ownAvail;
            f[10] = maxProtection > 0 ? (float) (protection[i] / maxProtection) : 0f;
            f[11] = i == aggressivePick ? 1f : 0f;
            f[12] = i == defensivePick ? 1f : 0f;
            f[13] = distinct;
            f[14] = (float) ownFrac;
            f[15] = (float) oppFrac;
            f[16] = (float) (ctx.pointsToWin / 10.0);
            f[17] = (float) Math.min(1.0, (double) ctx.round / ctx.maxRounds);
            f[18] = (float) Math.min(1.0, ctx.deckRemaining / poolSize);
        }
        return rows;
    }

    /* ---- Replay buffer ---- */

    private void store() {
        if (bufferX.length == 0) {
            bufferX = new float[bufferCapacity * FEATURES];
            bufferY = new float[bufferCapacity];
        }
        double g = 0;
        double[] returns = new double[steps.size()];
        for (int t = steps.size() - 1; t >= 0; t--) {
            g = steps.get(t).reward + GAMMA * g;
            returns[t] = g;
        }
        for (int t = 0; t < steps.size(); t++) {
            System.arraycopy(steps.get(t).row, 0, bufferX, bufferHead * FEATURES, FEATURES);
            bufferY[bufferHead] = (float) returns[t];
            bufferHead = (bufferHead + 1) % bufferCapacity;
            if (bufferSize < bufferCapacity) bufferSize++;
        }
    }

    /* ---- Tree fitting (CART, variance reduction, histogram splits) ---- */

    private void refit() {
        matchesSinceFit = 0;
        if (bufferSize < minSamples) return;
        int n = bufferSize;

        // Candidate cuts per feature: midpoints between distinct values at roughly equal quantiles
        double[][] cuts = new double[FEATURES][];
        float[] column = new float[n];
        for (int f = 0; f < FEATURES; f++) {
            for (int s = 0; s < n; s++) column[s] = bufferX[s * FEATURES + f];
            Arrays.sort(column);
            List<Double> list = new ArrayList<>();
            int nextQ = 1;
            for (int j = 0; j < n - 1; j++) {
                if (column[j] < column[j + 1] && (long) (j + 1) * bins >= (long) nextQ * n) {
                    list.add((column[j] + (double) column[j + 1]) / 2.0);
                    while ((long) (j + 1) * bins >= (long) nextQ * n) nextQ++;
                }
            }
            cuts[f] = new double[list.size()];
            for (int k = 0; k < cuts[f].length; k++) cuts[f][k] = list.get(k);
        }

        // Bin index of every sample for every feature
        short[] binned = new short[n * FEATURES];
        for (int s = 0; s < n; s++) {
            for (int f = 0; f < FEATURES; f++) {
                double x = bufferX[s * FEATURES + f];
                int b = 0;
                while (b < cuts[f].length && x > cuts[f][b]) b++;
                binned[s * FEATURES + f] = (short) b;
            }
        }

        float[] target = Arrays.copyOf(bufferY, n);
        if (advantage) {
            // Baseline: a small tree that only sees the situation, not the card
            boolean[] stateOnly = new boolean[FEATURES];
            for (int f : STATE_FEATURES) stateOnly[f] = !excluded[f];
            int[] all = new int[n];
            for (int s = 0; s < n; s++) all[s] = s;
            Node baseline = build(all, 0, n, 0, cuts, binned, bufferY, stateOnly, baselineDepth, baselineMinLeaf);
            float[] row = new float[FEATURES];
            for (int s = 0; s < n; s++) {
                System.arraycopy(bufferX, s * FEATURES, row, 0, FEATURES);
                target[s] = bufferY[s] - (float) predict(baseline, row);
            }
        }

        boolean[] allowed = new boolean[FEATURES];
        for (int f = 0; f < FEATURES; f++) allowed[f] = !excluded[f];
        int[] index = new int[n];
        for (int s = 0; s < n; s++) index[s] = s;
        root = build(index, 0, n, 0, cuts, binned, target, allowed, maxDepth, minLeaf);
        fits++;
    }

    private Node build(int[] idx, int lo, int hi, int depth, double[][] cuts, short[] binned,
                       float[] y, boolean[] allowed, int depthLimit, int leafMin) {
        int count = hi - lo;
        double sum = 0;
        for (int k = lo; k < hi; k++) sum += y[idx[k]];
        if (depth >= depthLimit || count < 2 * leafMin) return new Node(sum / count, count);

        double parentScore = sum * sum / count;
        double bestGain = 1e-9;
        int bestFeature = -1;
        int bestBin = -1;
        double[] binSum = new double[bins + 2];
        int[] binCount = new int[bins + 2];
        for (int f = 0; f < FEATURES; f++) {
            if (!allowed[f]) continue;
            int nb = cuts[f].length + 1;
            if (nb < 2) continue;
            Arrays.fill(binSum, 0, nb, 0);
            Arrays.fill(binCount, 0, nb, 0);
            for (int k = lo; k < hi; k++) {
                int s = idx[k];
                int b = binned[s * FEATURES + f];
                binSum[b] += y[s];
                binCount[b]++;
            }
            double leftSum = 0;
            int leftCount = 0;
            for (int b = 0; b < nb - 1; b++) {
                leftSum += binSum[b];
                leftCount += binCount[b];
                int rightCount = count - leftCount;
                if (leftCount < leafMin || rightCount < leafMin) continue;
                double rightSum = sum - leftSum;
                double gain = leftSum * leftSum / leftCount + rightSum * rightSum / rightCount - parentScore;
                if (gain > bestGain) {
                    bestGain = gain;
                    bestFeature = f;
                    bestBin = b;
                }
            }
        }
        if (bestFeature < 0) return new Node(sum / count, count);

        // Partition idx[lo, hi) so that samples with bin <= bestBin come first
        int i = lo;
        int j = hi - 1;
        while (i <= j) {
            if (binned[idx[i] * FEATURES + bestFeature] <= bestBin) {
                i++;
            } else {
                int tmp = idx[i]; idx[i] = idx[j]; idx[j] = tmp;
                j--;
            }
        }
        Node left = build(idx, lo, i, depth + 1, cuts, binned, y, allowed, depthLimit, leafMin);
        Node right = build(idx, i, hi, depth + 1, cuts, binned, y, allowed, depthLimit, leafMin);
        return new Node(bestFeature, cuts[bestFeature][bestBin], left, right, count);
    }

    private static double predict(Node node, float[] x) {
        while (!node.isLeaf()) node = x[node.feature] <= node.threshold ? node.left : node.right;
        return node.value;
    }

    /* ---- Inspection ---- */

    public String describe() {
        if (root == null) return "no tree yet (aggressive bootstrap); buffer " + bufferSize + " samples";
        return "tree: depth " + depth(root) + ", " + leaves(root) + " leaves, fits " + fits
                + ", buffer " + bufferSize
                + (advantage ? ", advantage targets" : ", raw-return targets");
    }

    private static int depth(Node n) { return n.isLeaf() ? 0 : 1 + Math.max(depth(n.left), depth(n.right)); }
    private static int leaves(Node n) { return n.isLeaf() ? 1 : leaves(n.left) + leaves(n.right); }

    /* Human-readable rules: shows what the AI has learned. */
    public String toText() {
        if (root == null) return "(no tree yet)";
        StringBuilder sb = new StringBuilder();
        text(root, 0, sb);
        return sb.toString();
    }

    private static void text(Node n, int indent, StringBuilder sb) {
        StringBuilder padBuilder = new StringBuilder();
        for (int k = 0; k < indent; k++) padBuilder.append("  ");
        String pad = padBuilder.toString();
        if (n.isLeaf()) {
            sb.append(String.format("%svalue = %.3f  (%d samples)%n", pad, n.value, n.samples));
            return;
        }
        sb.append(String.format("%sif %s <= %.3f:%n", pad, FEATURE_NAMES[n.feature], n.threshold));
        text(n.left, indent + 1, sb);
        sb.append(pad).append("else:\n");
        text(n.right, indent + 1, sb);
    }

    /* ---- Persistence (nodes in pre-order) ---- */

    public void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("version", FORMAT_VERSION);
        p.setProperty("features", Integer.toString(FEATURES));
        p.setProperty("matches", Long.toString(matches));
        p.setProperty("wins", Long.toString(wins));
        p.setProperty("losses", Long.toString(losses));
        p.setProperty("fits", Long.toString(fits));
        if (root != null) {
            int[] counter = {0};
            write(root, p, counter);
            p.setProperty("nodes", Integer.toString(counter[0]));
        } else {
            p.setProperty("nodes", "0");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        p.store(buffer, "Decision tree policy");

        Path absolute = file.toAbsolutePath().normalize();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "tree-", ".tmp");
        try {
            Files.write(temporary, buffer.toByteArray());
            try {
                Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicError) {
                Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static int write(Node n, Properties p, int[] counter) {
        int id = counter[0]++;
        if (n.isLeaf()) {
            p.setProperty("n." + id, "L," + n.value + "," + n.samples);
        } else {
            int left = write(n.left, p, counter);
            int right = write(n.right, p, counter);
            p.setProperty("n." + id, "S," + n.feature + "," + n.threshold + "," + left + "," + right
                    + "," + n.samples);
        }
        return id;
    }

    /* Loads the tree and statistics; throws IOException or IllegalArgumentException if invalid. */
    public void load(Path file) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        if (!FORMAT_VERSION.equals(p.getProperty("version"))
                || !Integer.toString(FEATURES).equals(p.getProperty("features"))) {
            throw new IllegalArgumentException("Tree file has version '" + p.getProperty("version")
                    + "' and " + p.getProperty("features") + " features; expected version "
                    + FORMAT_VERSION + " and " + FEATURES + " features (retrain, the features changed)");
        }
        int nodes = Integer.parseInt(p.getProperty("nodes", "0"));
        Node loaded = null;
        if (nodes > 0) {
            Node[] built = new Node[nodes];
            // Nodes are written in pre-order, so every child has a higher id than its parent:
            // building from the highest id down guarantees the children exist.
            for (int id = nodes - 1; id >= 0; id--) {
                String[] t = require(p, "n." + id).split(",");
                if (t[0].equals("L")) {
                    built[id] = new Node(finite(t[1]), Integer.parseInt(t[2]));
                } else {
                    int feature = Integer.parseInt(t[1]);
                    int left = Integer.parseInt(t[3]);
                    int right = Integer.parseInt(t[4]);
                    if (feature < 0 || feature >= FEATURES || left <= id || right <= id
                            || left >= nodes || right >= nodes || built[left] == null || built[right] == null) {
                        throw new IllegalArgumentException("Corrupt node " + id + " in tree file");
                    }
                    built[id] = new Node(feature, finite(t[2]), built[left], built[right],
                            Integer.parseInt(t[5]));
                }
            }
            loaded = built[0];
        }
        root = loaded;
        matches = Long.parseLong(p.getProperty("matches", "0"));
        wins = Long.parseLong(p.getProperty("wins", "0"));
        losses = Long.parseLong(p.getProperty("losses", "0"));
        fits = Long.parseLong(p.getProperty("fits", "0"));
    }

    private static String require(Properties p, String key) {
        String v = p.getProperty(key);
        if (v == null) throw new IllegalArgumentException("Missing '" + key + "' in tree file");
        return v;
    }

    private static double finite(String s) {
        double d = Double.parseDouble(s);
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("Invalid number " + s);
        return d;
    }
}