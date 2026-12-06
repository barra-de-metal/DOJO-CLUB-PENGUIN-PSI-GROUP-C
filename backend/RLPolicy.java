// RLPolicy.java
// Reinforcement-learning player, independent from JADE.
//
//  - Policy: softmax over the cards in hand. Every card is scored with a linear function of
//    CARD_FEATURES features that describe (state, card): progress towards the own win,
//    chance of winning the round, how much the opponent would gain if it wins, value, score pressure...
//  - Card counting: CardTracker knows the pool of the match and every card already played, so the
//    chance of winning a round is computed against the cards the opponent can really still have.
//  - Learning: REINFORCE with a learned baseline (advantage = return - V(state)), advantage
//    normalization per batch, entropy bonus and Adam. Updates happen every `batchSize` matches.
//  - Reward: +1 / -1 at the end of the match (0 if nobody wins), plus a dense signal
//    (own points - opponent points) / pointsToWin each time the score changes.
//
// Flags: `learning` records decisions and updates the weights; `explore` samples from the
// softmax instead of taking the best card. Training uses both; real games use neither.

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;

public final class RLPolicy implements Strategy {

    public static final int CARD_FEATURES = 18;
    public static final int STATE_FEATURES = 9;
    private static final String FORMAT_VERSION = "3";

    private static final double GAMMA = 0.99;
    private static final double WEIGHT_LIMIT = 25.0;

    /* ---- Hyperparameters (adjustable) ---- */
    private double learningRate = 0.02;
    private double valueLearningRate = 0.05;
    private double entropyBonus = 0.01;
    private int batchSize = 32;

    private final double[] w = new double[CARD_FEATURES];   // policy weights
    private final double[] v = new double[STATE_FEATURES];  // baseline weights
    private final Adam adam = new Adam(CARD_FEATURES);
    private final Random random;
    private final CardTracker tracker = new CardTracker();

    private boolean learning = false;
    private boolean explore = false;

    /* ---- Statistics ---- */
    private long matches = 0;
    private long wins = 0;
    private long losses = 0;
    private long updates = 0;

    /* ---- Current match ---- */
    private int myId = -1;
    private final List<Step> steps = new ArrayList<>();
    private boolean hasLastScore = false;
    private int lastOwnScore;
    private int lastOppScore;
    private final List<List<Step>> batch = new ArrayList<>();

    private static final class Step {
        final double[][] features;   // one row per card in hand
        final double[] state;
        final int action;
        double reward;

        Step(double[][] features, double[] state, int action) {
            this.features = features;
            this.state = state;
            this.action = action;
        }
    }

    public RLPolicy(long seed) {
        this.random = new Random(seed);
    }

    /* Starting point close to the aggressive heuristic: progress and finishing are good. */
    public static RLPolicy withPrior(long seed) {
        RLPolicy p = new RLPolicy(seed);
        p.w[0] = 1.0;   // progress
        p.w[1] = 1.0;   // completes a pile
        p.w[2] = 0.5;   // value
        p.w[3] = 0.5;   // chance of winning the round
        p.w[5] = -1.0;  // opponent progress if it wins the round
        return p;
    }

    /* Copy for self-play: same weights, samples actions, does not learn. */
    public RLPolicy snapshot(long seed) {
        RLPolicy copy = new RLPolicy(seed);
        System.arraycopy(w, 0, copy.w, 0, w.length);
        System.arraycopy(v, 0, copy.v, 0, v.length);
        copy.explore = true;
        return copy;
    }

    /* ---- Configuration ---- */

    public void setLearning(boolean learning) { this.learning = learning; }
    public void setExplore(boolean explore) { this.explore = explore; }
    public boolean isLearning() { return learning; }
    public void setLearningRate(double rate) { this.learningRate = rate; }
    public void setBatchSize(int size) { this.batchSize = Math.max(1, size); }
    public void setEntropyBonus(double bonus) { this.entropyBonus = bonus; }
    public long getMatches() { return matches; }
    public long getWins() { return wins; }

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

        double[] state = new double[STATE_FEATURES];
        double[][] features = features(hand, own, opp, ctx, state);
        double[] probs = softmax(features);

        int action;
        if (explore) {
            action = sample(probs);
        } else {
            action = 0;
            for (int i = 1; i < probs.length; i++) {
                if (probs[i] > probs[action]) action = i;
            }
        }
        if (learning) {
            steps.add(new Step(features, state, action));
        }
        return action;
    }

    @Override
    public void onMatchOver(int winner) {
        double terminal = 0;
        if (winner != 0) terminal = winner == myId ? 1 : -1;
        if (learning) {   // statistics only count training matches
            matches++;
            if (terminal > 0) wins++;
            if (terminal < 0) losses++;
            if (!steps.isEmpty()) {
                addReward(terminal);
                batch.add(new ArrayList<>(steps));
                if (batch.size() >= batchSize) update();
            }
        }
        steps.clear();
        hasLastScore = false;
    }

    /* Applies the pending batch (call it when a training series ends). */
    public void flush() {
        if (!batch.isEmpty()) update();
    }

    private void addReward(double reward) {
        if (!steps.isEmpty()) steps.get(steps.size() - 1).reward += reward;
    }

    /* ---- Features ---- */

    /* Fills `state` (baseline features) and returns one feature row per card in hand. */
    double[][] features(List<Card> hand, List<Card> own, List<Card> opp,
                        GameContext ctx, double[] state) {
        int ownMask = Rules.pileMask(own);
        int oppMask = Rules.pileMask(opp);
        int before = Rules.cardsToWinMask(ownMask);
        int oppDistance = Rules.cardsToWinMask(oppMask);
        double ownClose = 1.0 - before / 3.0;
        double oppClose = 1.0 - oppDistance / 3.0;
        double ownFrac = (double) ctx.ownScore / ctx.pointsToWin;
        double oppFrac = (double) ctx.oppScore / ctx.pointsToWin;

        // Cards the opponent may still have (hand + deck), according to the card counter
        List<Card> unseen = tracker.unseen(hand);
        int unseenCount = unseen.size();
        boolean[] oppProgress = new boolean[unseenCount];   // would this card bring the opponent closer?
        boolean[] oppComplete = new boolean[unseenCount];   // would it complete the opponent's pile?
        for (int u = 0; u < unseenCount; u++) {
            int after = Rules.cardsToWinMask(oppMask | Rules.cardBit(unseen.get(u)));
            oppProgress[u] = after < oppDistance;
            oppComplete[u] = after == 0;
        }

        double poolSize = tracker.knowsPool() ? tracker.poolSize() : 36;
        state[0] = 1.0;
        state[1] = ownFrac;
        state[2] = oppFrac;
        state[3] = ownClose;
        state[4] = oppClose;
        state[5] = ownFrac - oppFrac;
        state[6] = Math.min(1.0, (double) ctx.round / ctx.maxRounds);
        state[7] = Math.min(1.0, ctx.deckRemaining / poolSize);
        state[8] = Math.min(1.0, poolSize / 50.0);

        double meanValue = 0;
        for (Card c : hand) meanValue += c.value;
        meanValue /= hand.size();

        double[][] rows = new double[hand.size()][CARD_FEATURES];
        for (int i = 0; i < hand.size(); i++) {
            Card c = hand.get(i);
            int pileMask = ownMask | Rules.cardBit(c);
            int after = Rules.cardsToWinMask(pileMask);
            double progress = (before - after) / 3.0;

            // Outcome of this card against every card the opponent may still hold
            double wins = 0;
            double ties = 0;
            double leak = 0;            // opponent wins the round with a card that helps its pile
            double leakComplete = 0;    // ... and that card completes its pile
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
            double winProb = (wins + 0.5 * ties) / unseenCount;
            leak /= unseenCount;
            leakComplete /= unseenCount;

            // How likely a later card helps the own pile once this card is in it
            double ownAvail = 0;
            if (after > 0) {
                for (int u = 0; u < unseenCount; u++) {
                    if (Rules.cardsToWinMask(pileMask | Rules.cardBit(unseen.get(u))) < after) ownAvail++;
                }
                ownAvail /= unseenCount;
            }

            // Elements still in hand once this card is gone (flexibility for later rounds)
            boolean[] left = new boolean[Card.Element.values().length];
            int distinct = 0;
            for (int j = 0; j < hand.size(); j++) {
                if (j != i && !left[hand.get(j).element.ordinal()]) {
                    left[hand.get(j).element.ordinal()] = true;
                    distinct++;
                }
            }

            double completes = after == 0 ? 1.0 : 0.0;
            double[] f = rows[i];
            f[0] = progress;
            f[1] = completes;
            f[2] = c.value / 10.0;
            f[3] = winProb;
            f[4] = winProb * progress;
            f[5] = leak;
            f[6] = leakComplete;
            f[7] = leak * oppFrac;
            f[8] = leakComplete * oppFrac;
            f[9] = progress * ownFrac;
            f[10] = winProb * oppClose;
            f[11] = (c.value - meanValue) / 10.0;
            f[12] = distinct / 3.0;
            f[13] = completes * winProb;
            f[14] = ownAvail;
            f[15] = progress * oppClose;
            f[16] = leak * ownFrac;
            f[17] = progress * oppFrac;
        }
        return rows;
    }

    private double[] softmax(double[][] features) {
        double[] logits = new double[features.length];
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < features.length; i++) {
            logits[i] = dot(w, features[i]);
            max = Math.max(max, logits[i]);
        }
        double sum = 0;
        for (int i = 0; i < logits.length; i++) {
            logits[i] = Math.exp(logits[i] - max);
            sum += logits[i];
        }
        for (int i = 0; i < logits.length; i++) logits[i] /= sum;
        return logits;
    }

    private int sample(double[] probs) {
        double r = random.nextDouble();
        for (int i = 0; i < probs.length; i++) {
            r -= probs[i];
            if (r <= 0) return i;
        }
        return probs.length - 1;
    }

    private static double dot(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    /* ---- Learning ---- */

    private void update() {
        // 1. Discounted returns and advantages for every decision of the batch
        List<Step> all = new ArrayList<>();
        List<Double> returns = new ArrayList<>();
        for (List<Step> episode : batch) {
            double g = 0;
            double[] episodeReturns = new double[episode.size()];
            for (int t = episode.size() - 1; t >= 0; t--) {
                g = episode.get(t).reward + GAMMA * g;
                episodeReturns[t] = g;
            }
            for (int t = 0; t < episode.size(); t++) {
                all.add(episode.get(t));
                returns.add(episodeReturns[t]);
            }
        }
        batch.clear();
        int n = all.size();
        if (n == 0) return;

        double[] advantages = new double[n];
        double mean = 0;
        for (int k = 0; k < n; k++) {
            advantages[k] = returns.get(k) - dot(v, all.get(k).state);
            mean += advantages[k];
        }
        mean /= n;
        double variance = 0;
        for (double a : advantages) variance += (a - mean) * (a - mean);
        double std = Math.sqrt(variance / n);
        if (std < 1e-8) std = 1;

        // 2. Policy gradient (+ entropy bonus) and baseline regression
        double[] gradient = new double[CARD_FEATURES];
        double[] valueGradient = new double[STATE_FEATURES];
        for (int k = 0; k < n; k++) {
            Step step = all.get(k);
            double advantage = (advantages[k] - mean) / std;
            double[] probs = softmax(step.features);

            double[] expected = new double[CARD_FEATURES];
            double entropy = 0;
            for (int i = 0; i < probs.length; i++) {
                if (probs[i] > 0) entropy -= probs[i] * Math.log(probs[i]);
                for (int f = 0; f < CARD_FEATURES; f++) expected[f] += probs[i] * step.features[i][f];
            }
            for (int f = 0; f < CARD_FEATURES; f++) {
                gradient[f] += advantage * (step.features[step.action][f] - expected[f]);
            }
            for (int i = 0; i < probs.length; i++) {
                if (probs[i] <= 0) continue;
                double entropyWeight = -probs[i] * (Math.log(probs[i]) + entropy);
                for (int f = 0; f < CARD_FEATURES; f++) {
                    gradient[f] += entropyBonus * entropyWeight * step.features[i][f];
                }
            }
            double error = returns.get(k) - dot(v, step.state);
            for (int f = 0; f < STATE_FEATURES; f++) valueGradient[f] += error * step.state[f];
        }
        for (int f = 0; f < CARD_FEATURES; f++) gradient[f] /= n;
        adam.step(w, gradient, learningRate);
        for (int f = 0; f < CARD_FEATURES; f++) {
            w[f] = Math.max(-WEIGHT_LIMIT, Math.min(WEIGHT_LIMIT, w[f]));
        }
        for (int f = 0; f < STATE_FEATURES; f++) v[f] += valueLearningRate * valueGradient[f] / n;
        updates++;
    }

    private static final class Adam {
        private final double[] m;
        private final double[] s;
        private long t = 0;

        Adam(int size) {
            m = new double[size];
            s = new double[size];
        }

        /* Gradient ASCENT step. */
        void step(double[] params, double[] gradient, double rate) {
            t++;
            for (int i = 0; i < params.length; i++) {
                m[i] = 0.9 * m[i] + 0.1 * gradient[i];
                s[i] = 0.999 * s[i] + 0.001 * gradient[i] * gradient[i];
                double mHat = m[i] / (1 - Math.pow(0.9, t));
                double sHat = s[i] / (1 - Math.pow(0.999, t));
                params[i] += rate * mHat / (Math.sqrt(sHat) + 1e-8);
            }
        }
    }

    /* ---- Persistence ---- */

    public String describe() {
        StringBuilder sb = new StringBuilder("weights:");
        for (int i = 0; i < CARD_FEATURES; i++) sb.append(String.format(" %.2f", w[i]));
        return sb.toString();
    }

    public void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("version", FORMAT_VERSION);
        for (int i = 0; i < CARD_FEATURES; i++) p.setProperty("w." + i, Double.toString(w[i]));
        for (int i = 0; i < STATE_FEATURES; i++) p.setProperty("v." + i, Double.toString(v[i]));
        p.setProperty("matches", Long.toString(matches));
        p.setProperty("wins", Long.toString(wins));
        p.setProperty("losses", Long.toString(losses));
        p.setProperty("updates", Long.toString(updates));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        p.store(buffer, "Reinforcement learning policy");

        Path absolute = file.toAbsolutePath().normalize();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "rl-", ".tmp");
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

    /* Loads weights and statistics; throws IOException or IllegalArgumentException if invalid. */
    public void load(Path file) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        if (!FORMAT_VERSION.equals(p.getProperty("version"))) {
            throw new IllegalArgumentException("Policy file has format version '"
                    + p.getProperty("version") + "'; expected " + FORMAT_VERSION
                    + " (retrain, the features changed)");
        }
        double[] newW = new double[CARD_FEATURES];
        double[] newV = new double[STATE_FEATURES];
        for (int i = 0; i < CARD_FEATURES; i++) newW[i] = readDouble(p, "w." + i);
        for (int i = 0; i < STATE_FEATURES; i++) newV[i] = readDouble(p, "v." + i);
        System.arraycopy(newW, 0, w, 0, CARD_FEATURES);
        System.arraycopy(newV, 0, v, 0, STATE_FEATURES);
        matches = Long.parseLong(p.getProperty("matches", "0"));
        wins = Long.parseLong(p.getProperty("wins", "0"));
        losses = Long.parseLong(p.getProperty("losses", "0"));
        updates = Long.parseLong(p.getProperty("updates", "0"));
    }

    private static double readDouble(Properties p, String key) {
        String value = p.getProperty(key);
        if (value == null) throw new IllegalArgumentException("Missing '" + key + "' in policy file");
        double d = Double.parseDouble(value);
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw new IllegalArgumentException("Invalid '" + key + "' in policy file");
        }
        return d;
    }
}
