import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** Selects the card pool to use for each match in a training series. */
public final class TrainingPlan {

    public enum Mode {
        CURRENT, RANDOM, PREDEFINED, MIXED
    }

    public static final class Selection {
        private final String name;
        private final GameConfig config;

        private Selection(String name, GameConfig config) {
            this.name = name;
            this.config = config;
        }

        public String getName() {
            return name;
        }

        public GameConfig getConfig() {
            return config;
        }
    }

    /** Optional variation of the match settings. A range of 0..0 keeps the value from the pool's config. */
    public static final class Options {
        private final int pointsMin;
        private final int pointsMax;
        private final int poolSizeMin;
        private final int poolSizeMax;

        private Options(int pointsMin, int pointsMax, int poolSizeMin, int poolSizeMax) {
            this.pointsMin = pointsMin;
            this.pointsMax = pointsMax;
            this.poolSizeMin = poolSizeMin;
            this.poolSizeMax = poolSizeMax;
        }

        public static Options defaults() {
            return new Options(0, 0, 0, 0);
        }

        /** Points needed to win a match, drawn uniformly from [min, max] each match. */
        public Options withPoints(int min, int max) {
            return new Options(min, max, poolSizeMin, poolSizeMax);
        }

        /** Size of generated random pools, drawn uniformly from [min, max] each match. */
        public Options withPoolSize(int min, int max) {
            return new Options(pointsMin, pointsMax, min, max);
        }
    }

    /** "5" -> {5, 5}; "3-6" -> {3, 6}; blank -> null (keep the configured value). */
    public static int[] parseRange(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String[] parts = text.trim().split("-", -1);
        try {
            if (parts.length == 1) {
                int value = Integer.parseInt(parts[0].trim());
                if (value < 1) throw new IllegalArgumentException("Value must be at least 1: " + text);
                return new int[] {value, value};
            }
            if (parts.length == 2) {
                int min = Integer.parseInt(parts[0].trim());
                int max = Integer.parseInt(parts[1].trim());
                if (min < 1 || max < min) {
                    throw new IllegalArgumentException("Invalid range: " + text);
                }
                return new int[] {min, max};
            }
        } catch (NumberFormatException e) {
            // handled below
        }
        throw new IllegalArgumentException("Expected a number or a range like 3-6, got: " + text);
    }

    private static final class Profile {
        private final String name;
        private final GameConfig config;

        private Profile(String name, GameConfig config) {
            this.name = name;
            this.config = config;
        }
    }

    private static final int MIN_POOL_SIZE = 10;      // two starting hands of five
    private static final int MAX_POOL_ATTEMPTS = 200;

    private final GameConfig current;
    private final List<Profile> profiles;
    private final Mode mode;
    private final Random random;
    private final Options options;

    private TrainingPlan(GameConfig current, List<Profile> profiles, Mode mode, long seed,
                         Options options) {
        this.current = current;
        this.profiles = profiles;
        this.mode = mode;
        this.random = new Random(seed);
        this.options = options;
    }

    public static List<String> findPredefinedPools(GameConfig current) throws IOException {
        return profilePaths(current).stream()
                .map(path -> path.getFileName().toString())
                .collect(java.util.stream.Collectors.toList());
    }

    public static TrainingPlan create(GameConfig current, Mode mode, long seed) throws IOException {
        return create(current, mode, seed, Options.defaults());
    }

    public static TrainingPlan create(GameConfig current, Mode mode, long seed, Options options)
            throws IOException {
        if (current == null || mode == null || options == null) {
            throw new IllegalArgumentException("Current config and training mode are required");
        }

        List<Profile> profiles = new ArrayList<>();
        for (Path path : profilePaths(current)) {
            GameConfig config = GameConfig.load(path);
            profiles.add(new Profile(path.getFileName().toString(), config));
        }
        if (mode == Mode.PREDEFINED && profiles.isEmpty()) {
            throw new IllegalStateException("No predefined pools found in "
                    + current.getSource().getParent().resolve("pools"));
        }
        return new TrainingPlan(current, profiles, mode, seed, options);
    }

    public Selection next(int matchNumber) {
        Selection selection = nextByMode(matchNumber);
        if (options.pointsMax > 0) {
            int points = options.pointsMin + random.nextInt(options.pointsMax - options.pointsMin + 1);
            GameConfig base = selection.getConfig();
            return new Selection(selection.getName(), base.withLimits(points, base.getMaxRounds()));
        }
        return selection;
    }

    private Selection nextByMode(int matchNumber) {
        switch (mode) {
            case CURRENT:
                return new Selection(current.getSource().getFileName().toString(), current);
            case RANDOM:
                return randomSelection();
            case PREDEFINED:
                return profileSelection((matchNumber - 1) % profiles.size());
            case MIXED:
                if (profiles.isEmpty()) {
                    return randomSelection();
                }
                int choice = random.nextInt(profiles.size() + 1);
                return choice == profiles.size() ? randomSelection() : profileSelection(choice);
            default:
                throw new IllegalStateException("Unsupported training mode: " + mode);
        }
    }

    public void shuffle(List<Card> cards) {
        Collections.shuffle(cards, random);
    }

    private Selection randomSelection() {
        int size = current.getPoolCards().size();
        if (options.poolSizeMax > 0) {
            size = options.poolSizeMin + random.nextInt(options.poolSizeMax - options.poolSizeMin + 1);
        }
        size = Math.max(MIN_POOL_SIZE, size);

        // A random pool can be impossible to win (e.g. only two colors of every element).
        // Reject those so training matches are not wasted on 200-round draws.
        for (int attempt = 0; attempt < MAX_POOL_ATTEMPTS; attempt++) {
            List<Card> cards = generateCards(size);
            if (Rules.isWin(cards)) {
                return new Selection("random", current.withPoolCards(cards));
            }
        }
        return new Selection("random-fallback", current);
    }

    private List<Card> generateCards(int size) {
        List<Card> cards = new ArrayList<>();
        Card.Element[] elements = Card.Element.values();
        Card.Color[] colors = Card.Color.values();
        for (int i = 0; i < size; i++) {
            cards.add(new Card(
                    elements[random.nextInt(elements.length)],
                    1 + random.nextInt(9),
                    colors[random.nextInt(colors.length)]));
        }
        return cards;
    }

    private Selection profileSelection(int index) {
        Profile profile = profiles.get(index);
        return new Selection(profile.name, profile.config);
    }

    private static List<Path> profilePaths(GameConfig current) throws IOException {
        Path directory = current.getSource().getParent().resolve("pools");
        if (!Files.isDirectory(directory)) {
            return Collections.emptyList();
        }
        try (java.util.stream.Stream<Path> files = Files.list(directory)) {
            List<Path> paths = new ArrayList<>();
            files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".properties"))
                    .forEach(paths::add);
            paths.sort(Comparator.comparing(path -> path.getFileName().toString()));
            return paths;
        }
    }
}
