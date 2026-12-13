// HeadlessTrainer.java
// Trains and evaluates AIs without JADE: thousands of matches per second instead of ACL messages.
// Usage: java -cp . HeadlessTrainer [training-schedule.properties]
// See training-schedule.properties for the stage format.

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;

public final class HeadlessTrainer {

    private final Properties props;
    private final GameConfig base;
    private final long seed;
    private final RLPolicy policy;
    private final ActorCriticPolicy actorCritic;
    private final TreePolicy tree;
    private final Path treeOut;
    private final Path policyOut;
    private final Path actorCriticOut;
    private final int selfRefresh;
    private final Random opponentRandom;
    private RLPolicy frozen;
    private ActorCriticPolicy frozenActorCritic;
    private TreePolicy frozenTree;

    private HeadlessTrainer(Properties props) throws IOException {
        this.props = props;
        String configPath = props.getProperty("config", "").trim();
        this.base = configPath.isEmpty() ? GameConfig.load() : GameConfig.load(Paths.get(configPath));
        this.seed = Long.parseLong(props.getProperty("seed", Long.toString(System.nanoTime())).trim());
        this.opponentRandom = new Random(seed ^ 0x5DEECE66DL);
        this.selfRefresh = Integer.parseInt(props.getProperty("selfplay.refresh", "2000").trim());

        String learningDir = System.getProperty("dojo.learning.dir", "learning");
        this.policyOut = Paths.get(props.getProperty("rl.out", learningDir + "/rl-policy.properties").trim());

        boolean prior = Boolean.parseBoolean(props.getProperty("rl.prior", "true").trim());
        this.policy = prior ? RLPolicy.withPrior(seed) : new RLPolicy(seed);
        String in = props.getProperty("rl.in", "").trim();
        if (!in.isEmpty()) {
            policy.load(Paths.get(in));
            System.out.println("Loaded policy from " + in);
        }
        policy.setLearningRate(Double.parseDouble(props.getProperty("rl.lr", "0.02").trim()));
        policy.setBatchSize(Integer.parseInt(props.getProperty("rl.batch", "32").trim()));
        policy.setEntropyBonus(Double.parseDouble(props.getProperty("rl.entropy", "0.01").trim()));
        this.frozen = policy.snapshot(seed + 1);

        this.actorCriticOut = Paths.get(props.getProperty("actorcritic.out",
                learningDir + "/actor-critic-policy.properties").trim());
        this.actorCritic = new ActorCriticPolicy(seed + 3);
        String actorCriticIn = props.getProperty("actorcritic.in", "").trim();
        Path actorCriticSource = actorCriticIn.isEmpty()
                ? actorCriticOut : Paths.get(actorCriticIn);
        if (!actorCriticIn.isEmpty() || Files.isRegularFile(actorCriticSource)) {
            actorCritic.load(actorCriticSource);
            System.out.println("Loaded actor-critic policy from " + actorCriticSource);
        } else {
            System.out.println("No saved actor-critic policy at " + actorCriticSource
                    + "; starting with initialized weights.");
        }
        actorCritic.setLearningRate(Double.parseDouble(
                props.getProperty("actorcritic.lr", "0.001").trim()));
        actorCritic.setBatchSize(Integer.parseInt(props.getProperty("actorcritic.batch", "16").trim()));
        actorCritic.setEntropyBonus(Double.parseDouble(
                props.getProperty("actorcritic.entropy", "0.005").trim()));
        this.frozenActorCritic = actorCritic.snapshot(seed + 4);

        this.treeOut = Paths.get(props.getProperty("tree.out", learningDir + "/tree-policy.properties").trim());
        this.tree = new TreePolicy(seed + 7);
        String treeIn = props.getProperty("tree.in", "").trim();
        if (!treeIn.isEmpty()) {
            tree.load(Paths.get(treeIn));
            System.out.println("Loaded tree from " + treeIn);
        }
        tree.setEpsilon(Double.parseDouble(props.getProperty("tree.epsilon", "0.10").trim()));
        tree.setMaxDepth(Integer.parseInt(props.getProperty("tree.depth", "8").trim()));
        tree.setMinLeaf(Integer.parseInt(props.getProperty("tree.minLeaf", "40").trim()));
        tree.setRefitEvery(Integer.parseInt(props.getProperty("tree.refit", "1000").trim()));
        tree.setAdvantage(Boolean.parseBoolean(props.getProperty("tree.advantage", "true").trim()));
        tree.setExcluded(props.getProperty("tree.exclude", ""));
        this.frozenTree = tree.snapshot(seed + 2);
    }

    public static void main(String[] args) throws Exception {
        Path file = Paths.get(args.length > 0 ? args[0] : "training-schedule.properties");
        Properties props = new Properties();
        try (java.io.Reader reader = Files.newBufferedReader(file)) {
            props.load(reader);
        }
        new HeadlessTrainer(props).run();
    }

    private void run() throws IOException {
        System.out.println("Seed " + seed + "; base config " + base.getSource());
        System.out.println("\n=== Evaluation before training ===");
        evaluate();

        for (int stage = 1; props.getProperty("stage." + stage + ".matches") != null; stage++) {
            runStage(stage);
            policy.flush();
            policy.save(policyOut);
            System.out.println("Policy saved to " + policyOut + "  (" + policy.describe() + ")");
            actorCritic.flush();
            actorCritic.save(actorCriticOut);
            System.out.println("Actor-critic saved to " + actorCriticOut
                    + "  (" + actorCritic.describe() + ")");
            tree.flush();
            tree.save(treeOut);
            System.out.println("Tree saved to " + treeOut + "  (" + tree.describe() + ")");
            System.out.println("\n=== Evaluation after stage " + stage + " ===");
            evaluate();
        }
    }

    /* ---------- Training ---------- */

    private void runStage(int stage) throws IOException {
        String prefix = "stage." + stage + ".";
        String name = props.getProperty(prefix + "name", "stage " + stage).trim();
        int matches = Integer.parseInt(props.getProperty(prefix + "matches").trim());
        TrainingPlan.Mode mode = TrainingPlan.Mode.valueOf(
                props.getProperty(prefix + "pool", "current").trim().toUpperCase());
        TrainingPlan.Options options = options(prefix);
        List<String[]> pairs = parsePairs(props.getProperty(prefix + "pairs", "rl/random"));

        TrainingPlan plan = TrainingPlan.create(base, mode, seed + stage, options);
        boolean writeLog = Boolean.parseBoolean(props.getProperty("log", "true").trim());
        TrainingLog log = writeLog
                ? TrainingLog.create(base.getSource().getParent().resolve("training-results")) : null;

        System.out.println("\n=== Stage " + stage + ": " + name + " (" + matches + " matches, pool="
                + mode + ", pairs=" + props.getProperty(prefix + "pairs", "rl/random") + ") ===");
        if (log != null) System.out.println("Per-match results: " + log.getPath());

        String stageRate = props.getProperty(prefix + "lr");
        if (stageRate != null) policy.setLearningRate(Double.parseDouble(stageRate.trim()));
        policy.setLearning(true);
        policy.setExplore(true);
        actorCritic.setLearning(true);
        actorCritic.setExplore(true);
        tree.setLearning(true);
        tree.setExplore(true);
        frozen = policy.snapshot(seed + 1000L * stage);
        frozenActorCritic = actorCritic.snapshot(seed + 1000L * stage);
        frozenTree = tree.snapshot(seed + 1000L * stage);

        int[][] window = new int[pairs.size()][3];   // [pair][first wins, second wins, no winner]
        int step = Math.max(1, matches / 10);
        long started = System.nanoTime();
        try {
            for (int m = 1; m <= matches; m++) {
                int pairIndex = (m - 1) % pairs.size();
                String[] pair = pairs.get(pairIndex);
                boolean swapped = m % 2 == 0;
                TrainingPlan.Selection selection = plan.next(m);
                GameConfig config = selection.getConfig();

                Strategy first = strategy(pair[0]);
                Strategy second = strategy(pair[1]);
                Strategy s1 = swapped ? second : first;
                Strategy s2 = swapped ? first : second;
                MatchSimulator.Result result = MatchSimulator.play(config, s1, s2, plan::shuffle);

                int pairWinner = swapped && result.winner != 0 ? 3 - result.winner : result.winner;
                window[pairIndex][pairWinner == 0 ? 2 : pairWinner - 1]++;
                if (log != null) {
                    log.write(m, selection.getName(), pair[swapped ? 1 : 0], pair[swapped ? 0 : 1],
                            result.winner, result.winner == 0 ? "No winner"
                                    : pair[(result.winner == 1) != swapped ? 0 : 1],
                            result.rounds, result.player1Points, result.player2Points, seed,
                            config.getPoolCards().size(), config.getPointsToWin());
                }
                if (selfRefresh > 0 && m % selfRefresh == 0) {
                    frozen = policy.snapshot(seed + 1000L * stage + m);
                    frozenActorCritic = actorCritic.snapshot(seed + 1000L * stage + m);
                    frozenTree = tree.snapshot(seed + 1000L * stage + m);
                }
                if (m % step == 0) {
                    printWindow(m, matches, pairs, window);
                    window = new int[pairs.size()][3];
                }
            }
        } finally {
            if (log != null) log.close();
        }
        double seconds = (System.nanoTime() - started) / 1e9;
        System.out.printf("Stage finished in %.1f s (%.0f matches/s)%n", seconds, matches / seconds);
    }

    private TrainingPlan.Options options(String prefix) {
        TrainingPlan.Options options = TrainingPlan.Options.defaults();
        int[] points = TrainingPlan.parseRange(props.getProperty(prefix + "points"));
        if (points != null) options = options.withPoints(points[0], points[1]);
        int[] size = TrainingPlan.parseRange(props.getProperty(prefix + "poolSize"));
        if (size != null) options = options.withPoolSize(size[0], size[1]);
        return options;
    }

    private static List<String[]> parsePairs(String text) {
        List<String[]> pairs = new ArrayList<>();
        for (String entry : text.split(",")) {
            String[] sides = entry.trim().split("/");
            if (sides.length != 2) {
                throw new IllegalArgumentException("Pairs must look like rl/aggressive, got: " + entry);
            }
            sides[0] = sides[0].trim();
            sides[1] = sides[1].trim();
            if (sides[0].equals("rl") && sides[1].equals("rl")) {
                throw new IllegalArgumentException("Use rl/self for self-play, not rl/rl");
            }
            if (sides[0].equals("tree") && sides[1].equals("tree")) {
                throw new IllegalArgumentException("Use tree/treeself for self-play, not tree/tree");
            }
            if (sides[0].equals("ac") && sides[1].equals("ac")) {
                throw new IllegalArgumentException("Use ac/acself for self-play, not ac/ac");
            }
            pairs.add(sides);
        }
        return pairs;
    }

    /* Learner names select trainable policies; *self selects frozen exploratory copies. */
    private Strategy strategy(String spec) {
        switch (spec) {
            case "rl": return policy;
            case "self": return frozen;
            case "ac": return actorCritic;
            case "acself": return frozenActorCritic;
            case "tree": return tree;
            case "treeself": return frozenTree;
            default:
                Strategy s = Strategies.parse(spec, opponentRandom);
                if (s == null) throw new IllegalArgumentException("Unknown player '" + spec
                        + "' (use rl/self, ac/acself, tree/treeself, random, aggressive, defensive "
                        + "or adaptive:<margin>)");
                return s;
        }
    }

    private void printWindow(int done, int total, List<String[]> pairs, int[][] window) {
        StringBuilder sb = new StringBuilder(String.format("  %6d/%d", done, total));
        for (int i = 0; i < pairs.size(); i++) {
            int decided = window[i][0] + window[i][1];
            sb.append(String.format("   %s/%s: %s", pairs.get(i)[0], pairs.get(i)[1],
                    decided == 0 ? "n/a" : String.format("%.1f%%", 100.0 * window[i][0] / decided)));
        }
        System.out.println(sb);
    }

    /* ---------- Evaluation ---------- */

    private void evaluate() {
        int matches = Integer.parseInt(props.getProperty("eval.matches", "1000").trim());
        if (matches <= 0) return;
        long evalSeed = Long.parseLong(props.getProperty("eval.seed", Long.toString(seed + 999)).trim());
        String[] opponents = props.getProperty("eval.opponents",
                "random,aggressive,defensive,adaptive:1,adaptive:2").split(",");
        String[] pools = props.getProperty("eval.pools", "current,random").split(",");

        String[] learners = props.getProperty("eval.learners", "rl,ac,tree").split(",");
        boolean wasLearning = policy.isLearning();
        boolean actorCriticWasLearning = actorCritic.isLearning();
        boolean treeWasLearning = tree.isLearning();
        policy.setLearning(false);
        actorCritic.setLearning(false);
        policy.setExplore(false);
        actorCritic.setExplore(false);
        tree.setLearning(false);
        tree.setExplore(false);
        try {
          for (String learnerName : learners) {
            Strategy learner = strategy(learnerName.trim());
            for (String poolName : pools) {
                TrainingPlan.Mode mode = TrainingPlan.Mode.valueOf(poolName.trim().toUpperCase());
                for (String opponentName : opponents) {
                    String opponent = opponentName.trim();
                    TrainingPlan plan;
                    try {
                        plan = TrainingPlan.create(base, mode, evalSeed);
                    } catch (IOException | IllegalStateException e) {
                        System.out.println("  (pool mode " + mode + " skipped: " + e.getMessage() + ")");
                        break;
                    }
                    Strategy rival = Strategies.parse(opponent, new Random(evalSeed));
                    if (rival == null) {
                        throw new IllegalArgumentException("Unknown evaluation opponent: " + opponent);
                    }
                    int[] result = new int[3];   // wins, losses, draws
                    for (int m = 1; m <= matches; m++) {
                        boolean swapped = m % 2 == 0;
                        GameConfig config = plan.next(m).getConfig();
                        MatchSimulator.Result r = MatchSimulator.play(config,
                                swapped ? rival : learner, swapped ? learner : rival, plan::shuffle);
                        int rlWinner = swapped && r.winner != 0 ? 3 - r.winner : r.winner;
                        result[rlWinner == 1 ? 0 : rlWinner == 2 ? 1 : 2]++;
                    }
                    System.out.printf("  %-4s vs %-11s pool=%-8s  win %5.1f%%  loss %5.1f%%  draw %4.1f%%%n",
                            learnerName.trim(), opponent, mode.name().toLowerCase(), 100.0 * result[0] / matches,
                            100.0 * result[1] / matches, 100.0 * result[2] / matches);
                }
            }
          }
          evaluateLearnerMatchups(learners, pools, matches, evalSeed);
        } finally {
            policy.setLearning(wasLearning);
            actorCritic.setLearning(actorCriticWasLearning);
            tree.setLearning(treeWasLearning);
        }
    }

    private void evaluateLearnerMatchups(String[] learners, String[] pools, int matches, long evalSeed) {
        List<String> trainable = new ArrayList<>();
        for (String learner : learners) {
            String name = learner.trim();
            if (isTrainableLearner(name) && !trainable.contains(name)) {
                trainable.add(name);
            }
        }

        for (int i = 0; i < trainable.size(); i++) {
            for (int j = i + 1; j < trainable.size(); j++) {
                String firstName = trainable.get(i);
                String secondName = trainable.get(j);
                for (String poolName : pools) {
                    TrainingPlan.Mode mode = TrainingPlan.Mode.valueOf(poolName.trim().toUpperCase());
                    TrainingPlan plan;
                    try {
                        plan = TrainingPlan.create(base, mode, evalSeed);
                    } catch (IOException | IllegalStateException e) {
                        System.out.println("  (pool mode " + mode + " skipped: " + e.getMessage() + ")");
                        continue;
                    }

                    Strategy first = evaluationSnapshot(firstName, evalSeed + i * 31L + j);
                    Strategy second = evaluationSnapshot(secondName, evalSeed + j * 31L + i);
                    int[] result = new int[3];
                    for (int m = 1; m <= matches; m++) {
                        boolean swapped = m % 2 == 0;
                        GameConfig config = plan.next(m).getConfig();
                        MatchSimulator.Result r = MatchSimulator.play(config,
                                swapped ? second : first, swapped ? first : second, plan::shuffle);
                        int firstWinner = swapped && r.winner != 0 ? 3 - r.winner : r.winner;
                        result[firstWinner == 1 ? 0 : firstWinner == 2 ? 1 : 2]++;
                    }
                    System.out.printf("  %-4s vs %-4s pool=%-8s  win %5.1f%%  loss %5.1f%%  draw %4.1f%%%n",
                            firstName, secondName, mode.name().toLowerCase(),
                            100.0 * result[0] / matches, 100.0 * result[1] / matches,
                            100.0 * result[2] / matches);
                }
            }
        }
    }

    private static boolean isTrainableLearner(String name) {
        return "rl".equals(name) || "ac".equals(name) || "tree".equals(name);
    }

    private Strategy evaluationSnapshot(String learner, long snapshotSeed) {
        switch (learner) {
            case "rl": {
                RLPolicy copy = policy.snapshot(snapshotSeed);
                copy.setLearning(false);
                copy.setExplore(false);
                return copy;
            }
            case "ac": {
                ActorCriticPolicy copy = actorCritic.snapshot(snapshotSeed);
                copy.setLearning(false);
                copy.setExplore(false);
                return copy;
            }
            case "tree": {
                TreePolicy copy = tree.snapshot(snapshotSeed);
                copy.setLearning(false);
                copy.setExplore(false);
                return copy;
            }
            default:
                throw new IllegalArgumentException("Cannot create evaluation snapshot for '" + learner + "'");
        }
    }
}