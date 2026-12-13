// TreePlayerAgent.java
// JADE wrapper around TreePolicy (see TreePolicy.java for the learning algorithm).
//
//  - In a training series ("train" command) it explores (epsilon-greedy) and keeps collecting data;
//    the tree is refitted every few hundred matches and when the series ends.
//  - In normal matches it plays the best card and does not learn, unless it is started with
//    -Ddojo.tree.learn=always. Use -Ddojo.tree.learn=never to freeze it even during training.
//  - The tree is loaded at startup from <learning dir>/tree-<agent name>.properties; if that file
//    does not exist it falls back to <learning dir>/tree-policy.properties, which is what
//    HeadlessTrainer writes. Change the folder with -Ddojo.learning.dir=<path>.

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public class TreePlayerAgent extends PlayerAgent {

    private static final int AUTOSAVE_MATCHES = 2000;

    private TreePolicy policy;
    private int learnedSinceSave = 0;

    @Override
    protected String getStrategy() {
        return "tree";
    }

    @Override
    protected void setup() {
        policy = new TreePolicy(System.nanoTime());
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
        String mode = System.getProperty("dojo.tree.learn", "training");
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
            policy.flush();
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
        return directory().resolve("tree-" + safeName + ".properties");
    }

    private void loadPolicy() {
        Path own = agentFile();
        Path shared = directory().resolve("tree-policy.properties");
        Path source = Files.isRegularFile(own) ? own : (Files.isRegularFile(shared) ? shared : null);
        if (source == null) {
            System.out.println(getLocalName() + ": no saved tree, starting with the aggressive bootstrap.");
            return;
        }
        try {
            policy.load(source);
            System.out.println(getLocalName() + ": loaded tree from " + source + " (" + policy.describe() + ")");
        } catch (IOException | RuntimeException e) {
            System.err.println(getLocalName() + ": cannot load tree " + source
                    + " (" + e.getMessage() + "); starting with the aggressive bootstrap.");
            policy = new TreePolicy(System.nanoTime());
        }
    }

    private boolean savePolicy() {
        try {
            policy.save(agentFile());
            learnedSinceSave = 0;
            return true;
        } catch (IOException e) {
            System.err.println("Cannot save tree for " + getLocalName() + ": " + e.getMessage());
            return false;
        }
    }
}
