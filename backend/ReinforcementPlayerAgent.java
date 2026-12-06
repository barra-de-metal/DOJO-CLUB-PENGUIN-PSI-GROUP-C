// ReinforcementPlayerAgent.java
// JADE wrapper around RLPolicy (see RLPolicy.java for the learning algorithm).
//
//  - In a training series ("train" command) it explores and keeps learning from every match.
//  - In normal matches it plays its best card and does not learn, unless it is started with
//    -Ddojo.rl.learn=always. Use -Ddojo.rl.learn=never to freeze it even during training.
//  - Weights are loaded at startup from <learning dir>/rl-<agent name>.properties; if that file
//    does not exist it falls back to <learning dir>/rl-policy.properties, which is what
//    HeadlessTrainer writes. They are saved every AUTOSAVE_MATCHES matches and when a train
//    series ends. Change the folder with -Ddojo.learning.dir=<path>.

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public class ReinforcementPlayerAgent extends PlayerAgent {

    private static final int AUTOSAVE_MATCHES = 500;

    private RLPolicy policy;
    private boolean trainingMatch = false;
    private int learnedSinceSave = 0;

    @Override
    protected String getStrategy() {
        return "reinforcement";
    }

    @Override
    protected void setup() {
        policy = RLPolicy.withPrior(System.nanoTime());
        loadPolicy();
        super.setup();
    }

    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile,
                             GameContext context) {
        return policy.choose(hand, ownPile, opponentPile, context);
    }

    @Override
    protected void onNewMatch(boolean training, List<Card> pool) {
        trainingMatch = training;
        String mode = System.getProperty("dojo.rl.learn", "training");
        boolean learn = !"never".equals(mode) && ("always".equals(mode) || training);
        policy.setLearning(learn);
        policy.setExplore(learn);
        policy.onMatchStart(myId, pool);
    }

    @Override
    protected void onRoundResult(Card ownCard, Card opponentCard) {
        policy.onRoundResult(ownCard, opponentCard);
    }

    @Override
    protected void onMatchOver(int winner) {
        boolean learned = policy.isLearning();
        policy.onMatchOver(winner);
        if (learned && ++learnedSinceSave >= AUTOSAVE_MATCHES) {
            savePolicy();
        }
    }

    @Override
    protected boolean onTrainingComplete() {
        policy.flush();
        return savePolicy();
    }

    /* ---- Persistence ---- */

    private Path directory() {
        return Paths.get(System.getProperty("dojo.learning.dir", "learning")).toAbsolutePath().normalize();
    }

    private Path agentFile() {
        String safeName = getLocalName().replaceAll("[^A-Za-z0-9._-]", "_");
        return directory().resolve("rl-" + safeName + ".properties");
    }

    private void loadPolicy() {
        Path own = agentFile();
        Path shared = directory().resolve("rl-policy.properties");
        Path source = Files.isRegularFile(own) ? own : (Files.isRegularFile(shared) ? shared : null);
        if (source == null) {
            System.out.println(getLocalName() + ": no saved RL policy, starting from the default prior.");
            return;
        }
        try {
            policy.load(source);
            System.out.println(getLocalName() + ": loaded RL policy from " + source);
        } catch (IOException | RuntimeException e) {
            System.err.println(getLocalName() + ": cannot load RL policy " + source
                    + " (" + e.getMessage() + "); starting from the default prior.");
            policy = RLPolicy.withPrior(System.nanoTime());
        }
    }

    private boolean savePolicy() {
        try {
            policy.save(agentFile());
            learnedSinceSave = 0;
            return true;
        } catch (IOException e) {
            System.err.println("Cannot save RL policy for " + getLocalName() + ": " + e.getMessage());
            return false;
        }
    }
}
