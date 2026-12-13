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

/** Compact on-policy actor-critic strategy with a small recurrent state trace. */
public final class ActorCriticPolicy implements Strategy {

    private static final String FORMAT_VERSION = "1";
    private static final int HIDDEN = 48;
    private static final int MEMORY_FEATURES = RLPolicy.STATE_FEATURES;
    private static final int ACTOR_INPUTS = RLPolicy.STATE_FEATURES
            + RLPolicy.CARD_FEATURES + MEMORY_FEATURES;
    private static final int CRITIC_INPUTS = RLPolicy.STATE_FEATURES + MEMORY_FEATURES;
    private static final double GAMMA = 0.99;
    private static final double MEMORY_DECAY = 0.8;

    private final Random random;
    private final RLPolicy featureSource;
    private Network actor;
    private Network critic;
    private final List<Step> steps = new ArrayList<>();
    private final List<List<Step>> batch = new ArrayList<>();
    private final double[] memory = new double[MEMORY_FEATURES];

    private boolean learning;
    private boolean explore;
    private boolean hasLastScore;
    private int myId = -1;
    private int lastOwnScore;
    private int lastOppScore;
    private int batchSize = 16;
    private double learningRate = 0.001;
    private double entropyBonus = 0.005;
    private long matches;
    private long wins;
    private long losses;
    private long updates;

    private static final class Step {
        final double[][] actorInputs;
        final double[] probabilities;
        final double[] criticInput;
        final int action;
        double reward;

        Step(double[][] actorInputs, double[] probabilities, double[] criticInput, int action) {
            this.actorInputs = actorInputs;
            this.probabilities = probabilities;
            this.criticInput = criticInput;
            this.action = action;
        }
    }

    private static final class TrainingExample {
        final Step step;
        final double target;

        TrainingExample(Step step, double target) {
            this.step = step;
            this.target = target;
        }
    }

    public ActorCriticPolicy(long seed) {
        random = new Random(seed);
        featureSource = RLPolicy.withPrior(seed ^ 0x6A09E667F3BCC909L);
        actor = new Network(ACTOR_INPUTS, HIDDEN, random);
        critic = new Network(CRITIC_INPUTS, HIDDEN, random);
    }

    /** A frozen, exploratory copy for headless self-play. */
    public ActorCriticPolicy snapshot(long seed) {
        ActorCriticPolicy copy = new ActorCriticPolicy(seed);
        copy.actor = actor.copy();
        copy.critic = critic.copy();
        copy.explore = true;
        return copy;
    }

    public void setLearning(boolean learning) { this.learning = learning; }
    public void setExplore(boolean explore) { this.explore = explore; }
    public boolean isLearning() { return learning; }
    public void setBatchSize(int size) { batchSize = Math.max(1, size); }
    public void setLearningRate(double rate) {
        if (!(rate > 0) || Double.isInfinite(rate)) {
            throw new IllegalArgumentException("Learning rate must be finite and positive");
        }
        learningRate = rate;
    }
    public void setEntropyBonus(double bonus) {
        if (bonus < 0 || Double.isNaN(bonus) || Double.isInfinite(bonus)) {
            throw new IllegalArgumentException("Entropy bonus must be finite and non-negative");
        }
        entropyBonus = bonus;
    }
    public long getMatches() { return matches; }
    public long getWins() { return wins; }

    @Override
    public void onMatchStart(int id) {
        onMatchStart(id, new ArrayList<Card>());
    }

    @Override
    public void onMatchStart(int id, List<Card> pool) {
        myId = id;
        steps.clear();
        hasLastScore = false;
        for (int i = 0; i < memory.length; i++) memory[i] = 0;
        featureSource.onMatchStart(id, pool);
    }

    @Override
    public void onRoundResult(Card ownCard, Card opponentCard) {
        featureSource.onRoundResult(ownCard, opponentCard);
    }

    @Override
    public int choose(List<Card> hand, List<Card> own, List<Card> opp, GameContext ctx) {
        if (hand.isEmpty()) return 0;
        if (hasLastScore) {
            int delta = (ctx.ownScore - lastOwnScore) - (ctx.oppScore - lastOppScore);
            if (delta != 0) addReward((double) delta / ctx.pointsToWin);
        }
        lastOwnScore = ctx.ownScore;
        lastOppScore = ctx.oppScore;
        hasLastScore = true;

        double[] state = new double[RLPolicy.STATE_FEATURES];
        double[][] cardFeatures = featureSource.features(hand, own, opp, ctx, state);
        double[] criticInput = criticInput(state);
        double[][] actorInputs = new double[hand.size()][ACTOR_INPUTS];
        double[] logits = new double[hand.size()];
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < hand.size(); i++) {
            actorInputs[i] = actorInput(state, memory, cardFeatures[i]);
            logits[i] = actor.output(actorInputs[i]);
            max = Math.max(max, logits[i]);
        }
        double[] probabilities = softmax(logits, max);
        int action = explore ? sample(probabilities) : best(probabilities);
        if (learning) {
            steps.add(new Step(actorInputs, probabilities, criticInput, action));
        }
        updateMemory(state);
        return action;
    }

    @Override
    public void onMatchOver(int winner) {
        if (learning) {
            matches++;
            if (winner == myId) wins++;
            else if (winner != 0) losses++;
            if (!steps.isEmpty()) {
                addReward(winner == 0 ? 0 : winner == myId ? 1 : -1);
                batch.add(new ArrayList<>(steps));
                if (batch.size() >= batchSize) update();
            }
        }
        steps.clear();
        hasLastScore = false;
    }

    public void flush() {
        if (!batch.isEmpty()) update();
    }

    private void updateMemory(double[] state) {
        for (int i = 0; i < memory.length; i++) {
            memory[i] = MEMORY_DECAY * memory[i] + (1 - MEMORY_DECAY) * state[i];
        }
    }

    private double[] criticInput(double[] state) {
        double[] input = new double[CRITIC_INPUTS];
        System.arraycopy(state, 0, input, 0, state.length);
        System.arraycopy(memory, 0, input, state.length, memory.length);
        return input;
    }

    private static double[] actorInput(double[] state, double[] memory, double[] cardFeatures) {
        double[] input = new double[ACTOR_INPUTS];
        System.arraycopy(state, 0, input, 0, state.length);
        System.arraycopy(cardFeatures, 0, input, state.length, cardFeatures.length);
        System.arraycopy(memory, 0, input, state.length + cardFeatures.length, memory.length);
        return input;
    }

    private static double[] softmax(double[] logits, double max) {
        double[] probabilities = new double[logits.length];
        double sum = 0;
        for (int i = 0; i < logits.length; i++) {
            probabilities[i] = Math.exp(logits[i] - max);
            sum += probabilities[i];
        }
        for (int i = 0; i < probabilities.length; i++) probabilities[i] /= sum;
        return probabilities;
    }

    private int sample(double[] probabilities) {
        double value = random.nextDouble();
        for (int i = 0; i < probabilities.length; i++) {
            value -= probabilities[i];
            if (value <= 0) return i;
        }
        return probabilities.length - 1;
    }

    private static int best(double[] probabilities) {
        int best = 0;
        for (int i = 1; i < probabilities.length; i++) {
            if (probabilities[i] > probabilities[best]) best = i;
        }
        return best;
    }

    private void addReward(double reward) {
        if (!steps.isEmpty()) steps.get(steps.size() - 1).reward += reward;
    }

    private void update() {
        List<TrainingExample> examples = new ArrayList<>();
        for (List<Step> episode : batch) {
            double target = 0;
            for (int i = episode.size() - 1; i >= 0; i--) {
                Step step = episode.get(i);
                target = step.reward + GAMMA * target;
                examples.add(new TrainingExample(step, target));
            }
        }
        batch.clear();
        if (examples.isEmpty()) return;

        double[][] actorGradient = actor.newGradient();
        double[][] criticGradient = critic.newGradient();
        int decisions = examples.size();
        for (TrainingExample example : examples) {
            Step step = example.step;
            double value = critic.output(step.criticInput);
            double advantage = clamp(example.target - value, -5, 5);
            double entropy = 0;
            for (double probability : step.probabilities) {
                if (probability > 0) entropy -= probability * Math.log(probability);
            }
            for (int i = 0; i < step.probabilities.length; i++) {
                double probability = step.probabilities[i];
                double policyGradient = advantage
                        * ((i == step.action ? 1 : 0) - probability);
                if (probability > 0) {
                    policyGradient += entropyBonus * probability
                            * (-Math.log(probability) - entropy);
                }
                actor.accumulateGradient(step.actorInputs[i], policyGradient, actorGradient);
            }
            double valueGradient = clamp(2 * (example.target - value), -10, 10);
            critic.accumulateGradient(step.criticInput, valueGradient, criticGradient);
        }
        actor.applyGradient(actorGradient, learningRate / decisions, true);
        critic.applyGradient(criticGradient, 0.01 / decisions, true);
        updates++;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public String describe() {
        return "matches=" + matches + ", wins=" + wins + ", updates=" + updates
                + ", actor=" + ACTOR_INPUTS + "x" + HIDDEN + ", critic=" + CRITIC_INPUTS + "x" + HIDDEN;
    }

    public void save(Path file) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("version", FORMAT_VERSION);
        actor.write(properties, "actor");
        critic.write(properties, "critic");
        properties.setProperty("matches", Long.toString(matches));
        properties.setProperty("wins", Long.toString(wins));
        properties.setProperty("losses", Long.toString(losses));
        properties.setProperty("updates", Long.toString(updates));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        properties.store(buffer, "Actor-critic policy");

        Path absolute = file.toAbsolutePath().normalize();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "actor-critic-", ".tmp");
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

    public void load(Path file) throws IOException {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        }
        if (!FORMAT_VERSION.equals(properties.getProperty("version"))) {
            throw new IllegalArgumentException("Actor-critic policy has an unsupported format version");
        }
        Network newActor = actor.read(properties, "actor");
        Network newCritic = critic.read(properties, "critic");
        long newMatches = readLong(properties, "matches");
        long newWins = readLong(properties, "wins");
        long newLosses = readLong(properties, "losses");
        long newUpdates = readLong(properties, "updates");
        actor = newActor;
        critic = newCritic;
        matches = newMatches;
        wins = newWins;
        losses = newLosses;
        updates = newUpdates;
    }

    private static long readLong(Properties properties, String key) {
        String value = properties.getProperty(key, "0");
        long parsed = Long.parseLong(value);
        if (parsed < 0) throw new IllegalArgumentException("Invalid '" + key + "' in actor-critic policy");
        return parsed;
    }

    private static final class Network {
        private final int inputs;
        private final int hidden;
        private final double[][] weights;
        private final double[] biases;
        private final double[] outputWeights;
        private double outputBias;
        private final double[][] firstMoment;
        private final double[][] secondMoment;
        private long adamStep;

        Network(int inputs, int hidden, Random random) {
            this.inputs = inputs;
            this.hidden = hidden;
            weights = new double[hidden][inputs];
            biases = new double[hidden];
            outputWeights = new double[hidden];
            firstMoment = new double[hidden + 1][Math.max(inputs, hidden) + 1];
            secondMoment = new double[hidden + 1][Math.max(inputs, hidden) + 1];
            double scale = Math.sqrt(2.0 / inputs);
            for (int h = 0; h < hidden; h++) {
                for (int i = 0; i < inputs; i++) weights[h][i] = random.nextGaussian() * scale;
                outputWeights[h] = random.nextGaussian() / Math.sqrt(hidden);
            }
        }

        private Network(Network source) {
            inputs = source.inputs;
            hidden = source.hidden;
            weights = copy(source.weights);
            biases = source.biases.clone();
            outputWeights = source.outputWeights.clone();
            outputBias = source.outputBias;
            firstMoment = new double[hidden + 1][inputs + 1];
            secondMoment = new double[hidden + 1][inputs + 1];
        }

        double output(double[] input) {
            double value = outputBias;
            for (int h = 0; h < hidden; h++) value += outputWeights[h] * activation(input, h);
            return value;
        }

        private double activation(double[] input, int h) {
            double value = biases[h];
            for (int i = 0; i < inputs; i++) value += weights[h][i] * input[i];
            return Math.tanh(value);
        }

        double[][] newGradient() {
            return new double[hidden + 1][Math.max(inputs, hidden) + 1];
        }

        void accumulateGradient(double[] input, double outputGradient, double[][] gradient) {
            double[] activations = new double[hidden];
            for (int h = 0; h < hidden; h++) {
                activations[h] = activation(input, h);
                gradient[hidden][h] += outputGradient * activations[h];
            }
            gradient[hidden][hidden] += outputGradient;
            for (int h = 0; h < hidden; h++) {
                double hiddenGradient = outputGradient * outputWeights[h]
                        * (1 - activations[h] * activations[h]);
                for (int i = 0; i < inputs; i++) {
                    gradient[h][i] += hiddenGradient * input[i];
                }
                gradient[h][inputs] += hiddenGradient;
            }
        }

        void applyGradient(double[][] gradient, double rate, boolean ascent) {
            adamStep++;
            for (int h = 0; h < hidden; h++) {
                for (int i = 0; i <= inputs; i++) {
                    double current = parameter(h, i);
                    double g = gradient[h][i] * (ascent ? 1 : -1);
                    double first = 0.9 * firstMoment[h][i] + 0.1 * g;
                    double second = 0.999 * secondMoment[h][i] + 0.001 * g * g;
                    firstMoment[h][i] = first;
                    secondMoment[h][i] = second;
                    double correctedFirst = first / (1 - Math.pow(0.9, adamStep));
                    double correctedSecond = second / (1 - Math.pow(0.999, adamStep));
                    setParameter(h, i, clamp(current + rate * correctedFirst
                            / (Math.sqrt(correctedSecond) + 1e-8), -10, 10));
                }
            }
            for (int i = 0; i <= hidden; i++) {
                double current = parameter(hidden, i);
                double g = gradient[hidden][i] * (ascent ? 1 : -1);
                double first = 0.9 * firstMoment[hidden][i] + 0.1 * g;
                double second = 0.999 * secondMoment[hidden][i] + 0.001 * g * g;
                firstMoment[hidden][i] = first;
                secondMoment[hidden][i] = second;
                double correctedFirst = first / (1 - Math.pow(0.9, adamStep));
                double correctedSecond = second / (1 - Math.pow(0.999, adamStep));
                setParameter(hidden, i, clamp(current + rate * correctedFirst
                        / (Math.sqrt(correctedSecond) + 1e-8), -10, 10));
            }
        }

        private double parameter(int h, int i) {
            if (h == hidden) return i == hidden ? outputBias : outputWeights[i];
            return i == inputs ? biases[h] : weights[h][i];
        }

        private void setParameter(int h, int i, double value) {
            if (h == hidden) {
                if (i == hidden) outputBias = value;
                else outputWeights[i] = value;
            } else if (i == inputs) {
                biases[h] = value;
            } else {
                weights[h][i] = value;
            }
        }

        Network copy() {
            return new Network(this);
        }

        void write(Properties properties, String prefix) {
            properties.setProperty(prefix + ".inputs", Integer.toString(inputs));
            properties.setProperty(prefix + ".hidden", Integer.toString(hidden));
            for (int h = 0; h < hidden; h++) {
                properties.setProperty(prefix + ".b." + h, Double.toString(biases[h]));
                properties.setProperty(prefix + ".out." + h, Double.toString(outputWeights[h]));
                for (int i = 0; i < inputs; i++) {
                    properties.setProperty(prefix + ".w." + h + "." + i,
                            Double.toString(weights[h][i]));
                }
            }
            properties.setProperty(prefix + ".outBias", Double.toString(outputBias));
        }

        Network read(Properties properties, String prefix) {
            if (Integer.parseInt(properties.getProperty(prefix + ".inputs", "-1")) != inputs
                    || Integer.parseInt(properties.getProperty(prefix + ".hidden", "-1")) != hidden) {
                throw new IllegalArgumentException("Invalid " + prefix + " dimensions in actor-critic policy");
            }
            Network result = new Network(inputs, hidden, new Random(0));
            for (int h = 0; h < hidden; h++) {
                result.biases[h] = readDouble(properties, prefix + ".b." + h);
                result.outputWeights[h] = readDouble(properties, prefix + ".out." + h);
                for (int i = 0; i < inputs; i++) {
                    result.weights[h][i] = readDouble(properties, prefix + ".w." + h + "." + i);
                }
            }
            result.outputBias = readDouble(properties, prefix + ".outBias");
            return result;
        }

        private static double readDouble(Properties properties, String key) {
            String text = properties.getProperty(key);
            if (text == null) throw new IllegalArgumentException("Missing '" + key + "' in actor-critic policy");
            double value = Double.parseDouble(text);
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("Invalid '" + key + "' in actor-critic policy");
            }
            return value;
        }

        private static double[][] copy(double[][] source) {
            double[][] result = new double[source.length][];
            for (int i = 0; i < source.length; i++) result[i] = source[i].clone();
            return result;
        }
    }
}
