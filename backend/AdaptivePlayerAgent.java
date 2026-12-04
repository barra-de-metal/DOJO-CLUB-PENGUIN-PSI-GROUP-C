// AdaptivePlayerAgent.java
// Adaptive AI: attacks (goes for its own win) and defends when the opponent gets ahead,
// and LEARNS from its results how early it should start defending.
//
// The "defend margin" (0..4) is how many cards ahead the opponent must be before it defends:
//   0 = defend unless we are the ones ahead   (very defensive)
//   1 = defend as soon as the opponent is closer to winning than we are
//   2-3 = defend only when the opponent is clearly ahead
//   4 = never defend                           (pure aggressive)
//
// Every margin has a weight, and each match it plays with one chosen at random in
// proportion to the weights. After the match, the weight of the margin it used goes up
// if it won and down if it lost, so winning behaviours get picked more often and losing
// ones less often. Weights are kept relative to each other (they always sum to MARGINS),
// so it still learns which margin is "less bad" when it loses against everything.
// Learning state is saved per agent so it survives platform restarts.
// It extends DefensivePlayerAgent, so super.chooseCard() is the defensive behaviour.
 
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.Stream;
 
public class AdaptivePlayerAgent extends DefensivePlayerAgent {
 
    private static final int MARGINS = 5;              // defend margins 0..4
    private static final double LEARNING_RATE = 0.1;   // win: weight x 1.1, loss: weight / 1.1
    private static final double MIN_WEIGHT = 0.05;     // no margin ever becomes impossible
 
    private final double[] weights = {1, 1, 1, 1, 1};  // one per margin, all equal at the start
    private int margin = 1;                            // margin used in the current match
    private int matches = 0;
    private int wins = 0;
    private Path learningJournal;
    private Path currentStatePath;

    private static final class LearningState {
        final int matches;
        final int wins;
        final double[] weights;

        LearningState(int matches, int wins, double[] weights) {
            this.matches = matches;
            this.wins = wins;
            this.weights = weights;
        }
    }
 
    @Override
    protected String getStrategy() {
        return "adaptive";
    }

    @Override
    protected void setup() {
        loadLearningState();
        super.setup();
    }
 
    @Override
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        boolean opponentAhead =
                Rules.cardsToWin(ownPile) - Rules.cardsToWin(opponentPile) >= margin;
        if (opponentAhead) {
            return super.chooseCard(hand, ownPile, opponentPile);   // defend
        }
        return aggressiveChoice(hand, ownPile);                     // attack
    }
 
    /* Same logic as AgressivePlayerAgent: the card that leaves the own pile closest to a win;
       ties are broken by value */
    private int aggressiveChoice(List<Card> hand, List<Card> ownPile) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            List<Card> pileIfWon = new ArrayList<>(ownPile);
            pileIfWon.add(hand.get(i));
            int distance = Rules.cardsToWin(pileIfWon);
 
            if (distance < bestDistance
                    || (distance == bestDistance && hand.get(i).value > hand.get(best).value)) {
                best = i;
                bestDistance = distance;
            }
        }
        return best;
    }
 
    /* ---- Learning ---- */
 
    /* Before each match: pick a margin at random, in proportion to its weight */
    @Override
    protected void onNewMatch() {
        double total = 0;
        for (double w : weights) total += w;
 
        double r = random.nextDouble() * total;
        margin = MARGINS - 1;
        for (int m = 0; m < MARGINS; m++) {
            r -= weights[m];
            if (r <= 0) {
                margin = m;
                break;
            }
        }
    }
 
    /* After each match: reinforce the margin if we won, weaken it if we lost.
       A match without winner changes nothing. */
    @Override
    protected void onMatchOver(int winner) {
        matches++;
        if (winner == myId) {
            wins++;
            weights[margin] *= 1 + LEARNING_RATE;
        } else if (winner != 0) {
            weights[margin] /= 1 + LEARNING_RATE;
        }
        normalizeWeights();
        saveLearningState();
 
        if (matches % 100 == 0) {   // DEBUG: shows what it has learned so far
            printStats();
        }
    }

    @Override
    protected boolean onTrainingComplete() {
        Path directory = learningDirectory();
        try {
            Files.createDirectories(directory);
            saveCurrentLearningState(directory);
            return true;
        } catch (IOException e) {
            System.err.println("Cannot save final adaptive state for " + getLocalName()
                    + ": " + e.getMessage());
            return false;
        }
    }
 
    /* Keeps the weights relative: they always sum to MARGINS, with a minimum per margin */
    private void normalizeWeights() {
        double total = 0;
        for (double w : weights) total += w;
        for (int m = 0; m < MARGINS; m++) {
            weights[m] = Math.max(MIN_WEIGHT, weights[m] * MARGINS / total);
        }
    }
 
    private Path learningFile() {
        return learningDirectory().resolve(journalPrefix() + ".properties");
    }

    private Path learningDirectory() {
        String directory = System.getProperty("dojo.learning.dir", "learning");
        return Paths.get(directory).toAbsolutePath().normalize();
    }

    private String journalPrefix() {
        String safeName = getLocalName().replaceAll("[^A-Za-z0-9._-]", "_");
        return "adaptive-" + safeName;
    }

    private void loadLearningState() {
        Path directory = learningDirectory();
        List<Path> journals = findLearningJournals(directory);
        List<Path> currentFiles = findCurrentStateFiles(directory);
        LearningState latest = null;
        Path latestJournal = null;
        for (Path journal : journals) {
            LearningState candidate;
            try {
                candidate = readJournal(journal);
            } catch (IllegalStateException e) {
                if (!(e.getCause() instanceof IOException)) {
                    throw e;
                }
                System.err.println("Cannot read adaptive journal " + journal
                        + "; checking other saved states: " + e.getCause().getMessage());
                continue;
            }
            if (candidate != null && (latest == null || candidate.matches >= latest.matches)) {
                latest = candidate;
                latestJournal = journal;
            }
        }

        LearningState latestCurrent = null;
        Path latestCurrentPath = null;
        for (Path currentFile : currentFiles) {
            try {
                LearningState candidate = readPropertiesState(currentFile);
                if (latestCurrent == null || candidate.matches >= latestCurrent.matches) {
                    latestCurrent = candidate;
                    latestCurrentPath = currentFile;
                }
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("Cannot read current adaptive state " + currentFile
                        + ": " + e.getMessage());
            }
        }

        if (latest != null || latestCurrent != null) {
            if (latestCurrent != null
                    && (latest == null || latestCurrent.matches > latest.matches)) {
                applyLearningState(latestCurrent);
                learningJournal = latestJournal != null ? latestJournal
                        : directory.resolve(journalPrefix() + ".journal");
            } else {
                applyLearningState(latest);
                learningJournal = latestJournal;
            }
            currentStatePath = latestCurrentPath != null ? latestCurrentPath
                    : directory.resolve(journalPrefix() + ".current.properties");
            return;
        }

        Path legacyFile = learningFile();
        if (Files.notExists(legacyFile)) {
            if (!journals.isEmpty() || !currentFiles.isEmpty()) {
                throw new IllegalStateException(
                        "No valid adaptive learning state was found for " + getLocalName());
            }
            learningJournal = directory.resolve(journalPrefix() + ".journal");
            currentStatePath = directory.resolve(journalPrefix() + ".current.properties");
            return;
        }
        try {
            applyLearningState(readPropertiesState(legacyFile));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot load adaptive learning state from "
                    + legacyFile, e);
        }
        learningJournal = directory.resolve(journalPrefix() + ".journal");
        currentStatePath = directory.resolve(journalPrefix() + ".current.properties");
    }

    private void saveLearningState() {
        Path directory = learningDirectory();
        try {
            Files.createDirectories(directory);
            if (learningJournal == null) {
                learningJournal = directory.resolve(journalPrefix() + ".journal");
            }
            byte[] record = journalRecord();
            try {
                appendLearningRecord(learningJournal, record);
            } catch (IOException appendError) {
                Path snapshot = createLearningSnapshot(directory);
                try {
                    Files.write(snapshot, record,
                            StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    learningJournal = snapshot;
                    System.err.println(getLocalName() + " saved learning state to recovery journal "
                            + snapshot + " after the active journal could not be appended: "
                            + appendError.getMessage());
                } catch (IOException snapshotError) {
                    snapshotError.addSuppressed(appendError);
                    throw snapshotError;
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot append adaptive learning state for " + getLocalName()
                            + " in " + directory, e);
        }
    }

    private void appendLearningRecord(Path journal, byte[] record) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                Files.write(journal, record, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                return;
            } catch (FileSystemException e) {
                if (attempt == 3) {
                    throw e;
                }
                try {
                    Thread.sleep(25L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    IOException failure = new IOException("Interrupted while saving adaptive state",
                            interrupted);
                    failure.addSuppressed(e);
                    throw failure;
                }
            }
        }
    }

    private byte[] journalRecord() {
        StringBuilder record = new StringBuilder().append(matches).append(',').append(wins);
        for (double weight : weights) {
            record.append(',').append(weight);
        }
        return record.append('\n').toString().getBytes(StandardCharsets.UTF_8);
    }

    private Path createLearningSnapshot(Path directory) {
        return directory.resolve(journalPrefix() + "-state-" + matches
                + "-" + Long.toUnsignedString(System.nanoTime()) + ".journal");
    }

    private List<Path> findLearningJournals(Path directory) {
        if (Files.notExists(directory)) {
            return new ArrayList<>();
        }
        String prefix = journalPrefix();
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return (name.equals(prefix + ".journal")
                                || name.startsWith(prefix + "-"))
                                && name.endsWith(".journal");
                    })
                    .collect(Collectors.toList());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot list adaptive learning journals in "
                    + directory, e);
        }
    }

    private List<Path> findCurrentStateFiles(Path directory) {
        if (Files.notExists(directory)) {
            return new ArrayList<>();
        }
        String prefix = journalPrefix();
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return (name.equals(prefix + ".current.properties")
                                || name.startsWith(prefix + ".current-state-"))
                                && name.endsWith(".properties");
                    })
                    .collect(Collectors.toList());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot list current adaptive state files in "
                    + directory, e);
        }
    }

    private void saveCurrentLearningState(Path directory) throws IOException {
        Path currentFile = directory.resolve(journalPrefix() + ".current.properties");
        Path target = currentFile;
        Properties state = new Properties();
        for (int i = 0; i < MARGINS; i++) {
            state.setProperty("weight." + i, Double.toString(weights[i]));
        }
        state.setProperty("matches", Integer.toString(matches));
        state.setProperty("wins", Integer.toString(wins));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        state.store(buffer, "Current adaptive learning state");
        byte[] content = buffer.toByteArray();
        Path temporary = Files.createTempFile(directory, journalPrefix() + "-current-", ".tmp");
        try {
            Files.write(temporary, content,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
                currentStatePath = target;
                cleanupCurrentStateSnapshots(directory, target);
                return;
            } catch (IOException atomicError) {
                try {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                    currentStatePath = target;
                    cleanupCurrentStateSnapshots(directory, target);
                    return;
                } catch (IOException replaceError) {
                    replaceError.addSuppressed(atomicError);
                    Path snapshot = createCurrentStateSnapshot(directory);
                    try {
                        Files.write(snapshot, content,
                                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                        currentStatePath = snapshot;
                        cleanupCurrentStateSnapshots(directory, snapshot);
                        System.err.println(getLocalName()
                                + " saved current learning state to recovery file " + snapshot
                                + " because the previous file could not be replaced: "
                                + replaceError.getMessage());
                    } catch (IOException snapshotError) {
                        snapshotError.addSuppressed(replaceError);
                        throw snapshotError;
                    }
                }
            }
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException e) {
                System.err.println("Cannot remove temporary current adaptive state " + temporary
                        + ": " + e.getMessage());
            }
        }
    }

    private void cleanupCurrentStateSnapshots(Path directory, Path keep) {
        String prefix = journalPrefix() + ".current-state-";
        List<Path> oldSnapshots;
        try (Stream<Path> files = Files.list(directory)) {
            oldSnapshots = files.filter(Files::isRegularFile)
                    .filter(candidate -> candidate.getFileName().toString().startsWith(prefix))
                    .filter(candidate -> !candidate.equals(keep))
                    .collect(Collectors.toList());
        } catch (IOException e) {
            System.err.println("Cannot clean old current-state snapshots in " + directory
                    + ": " + e.getMessage());
            return;
        }
        for (Path path : oldSnapshots) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                System.err.println("Cannot remove old current-state snapshot " + path
                        + ": " + e.getMessage());
            }
        }
    }

    private Path createCurrentStateSnapshot(Path directory) {
        return directory.resolve(journalPrefix() + ".current-state-" + matches
                + "-" + Long.toUnsignedString(System.nanoTime()) + ".properties");
    }

    private LearningState readJournal(Path journal) {
        LearningState latest = null;
        int invalidRecords = 0;
        try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                try {
                    LearningState candidate = parseJournalRecord(line);
                    if (latest == null || candidate.matches >= latest.matches) {
                        latest = candidate;
                    }
                } catch (IllegalArgumentException e) {
                    invalidRecords++;
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read adaptive learning journal " + journal, e);
        }
        if (invalidRecords > 0) {
            System.err.println("Ignored " + invalidRecords + " invalid record(s) in " + journal);
        }
        return latest;
    }

    private LearningState parseJournalRecord(String record) {
        String[] fields = record.split(",", -1);
        if (fields.length != MARGINS + 2) {
            throw new IllegalArgumentException("Invalid adaptive journal record");
        }
        int loadedMatches = Integer.parseInt(fields[0]);
        int loadedWins = Integer.parseInt(fields[1]);
        double[] loadedWeights = new double[MARGINS];
        for (int i = 0; i < MARGINS; i++) {
            loadedWeights[i] = Double.parseDouble(fields[i + 2]);
            validateWeight(loadedWeights[i], i);
        }
        validateStatistics(loadedMatches, loadedWins);
        return new LearningState(loadedMatches, loadedWins, loadedWeights);
    }

    private LearningState readPropertiesState(Path file) throws IOException {
        Properties state = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            state.load(input);
        }
        double[] loadedWeights = new double[MARGINS];
        for (int i = 0; i < MARGINS; i++) {
            String value = state.getProperty("weight." + i);
            if (value == null) {
                throw new IllegalArgumentException("Missing adaptive weight " + i);
            }
            loadedWeights[i] = Double.parseDouble(value);
            validateWeight(loadedWeights[i], i);
        }
        int loadedMatches = Integer.parseInt(state.getProperty("matches", "0"));
        int loadedWins = Integer.parseInt(state.getProperty("wins", "0"));
        validateStatistics(loadedMatches, loadedWins);
        return new LearningState(loadedMatches, loadedWins, loadedWeights);
    }

    private void validateWeight(double weight, int index) {
        if (Double.isNaN(weight) || Double.isInfinite(weight) || weight <= 0) {
            throw new IllegalArgumentException("Invalid adaptive weight " + index);
        }
    }

    private void validateStatistics(int loadedMatches, int loadedWins) {
        if (loadedMatches < 0 || loadedWins < 0 || loadedWins > loadedMatches) {
            throw new IllegalArgumentException("Invalid adaptive match statistics");
        }
    }

    private void applyLearningState(LearningState state) {
        System.arraycopy(state.weights, 0, weights, 0, MARGINS);
        matches = state.matches;
        wins = state.wins;
    }

    // DEBUG
    private void printStats() {
        double total = 0;
        for (double w : weights) total += w;
 
        StringBuilder sb = new StringBuilder(getLocalName() + " after " + matches
                + " matches (" + wins + " won), chance of each margin:");
        for (int m = 0; m < MARGINS; m++) {
            sb.append(String.format("  %d: %.0f%%", m, 100.0 * weights[m] / total));
        }
        System.out.println(sb);
    }
}
 