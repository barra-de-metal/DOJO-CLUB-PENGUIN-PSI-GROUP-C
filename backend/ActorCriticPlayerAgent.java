import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/** JADE wrapper for the trainable ActorCriticPolicy. */
public class ActorCriticPlayerAgent extends PlayerAgent {

    private static final int AUTOSAVE_MATCHES = 500;

    private ActorCriticPolicy policy;
    private int learnedSinceSave;

    @Override
    protected String getStrategy() {
        return "actor-critic";
    }

    @Override
    protected void setup() {
        policy = new ActorCriticPolicy(System.nanoTime());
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
        String mode = System.getProperty("dojo.actorcritic.learn", "training");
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

    private Path directory() {
        return Paths.get(System.getProperty("dojo.learning.dir", "learning"))
                .toAbsolutePath().normalize();
    }

    private Path agentFile() {
        String safeName = getLocalName().replaceAll("[^A-Za-z0-9._-]", "_");
        return directory().resolve("actor-critic-" + safeName + ".properties");
    }

    private void loadPolicy() {
        Path own = agentFile();
        Path shared = directory().resolve("actor-critic-policy.properties");
        Path source = Files.isRegularFile(own) ? own : (Files.isRegularFile(shared) ? shared : null);
        if (source == null) {
            System.out.println(getLocalName() + ": no saved actor-critic policy, using initialized weights.");
            return;
        }
        try {
            policy.load(source);
            System.out.println(getLocalName() + ": loaded actor-critic policy from " + source);
        } catch (IOException | RuntimeException e) {
            System.err.println(getLocalName() + ": cannot load actor-critic policy " + source
                    + " (" + e.getMessage() + "); using initialized weights.");
            policy = new ActorCriticPolicy(System.nanoTime());
        }
    }

    private boolean savePolicy() {
        try {
            policy.save(agentFile());
            learnedSinceSave = 0;
            return true;
        } catch (IOException e) {
            System.err.println("Cannot save actor-critic policy for " + getLocalName()
                    + ": " + e.getMessage());
            return false;
        }
    }
}
