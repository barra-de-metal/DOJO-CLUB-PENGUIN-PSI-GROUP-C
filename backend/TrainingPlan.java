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

    private static final class Profile {
        private final String name;
        private final GameConfig config;

        private Profile(String name, GameConfig config) {
            this.name = name;
            this.config = config;
        }
    }

    private final GameConfig current;
    private final List<Profile> profiles;
    private final Mode mode;
    private final Random random;

    private TrainingPlan(GameConfig current, List<Profile> profiles, Mode mode, long seed) {
        this.current = current;
        this.profiles = profiles;
        this.mode = mode;
        this.random = new Random(seed);
    }

    public static List<String> findPredefinedPools(GameConfig current) throws IOException {
        return profilePaths(current).stream()
                .map(path -> path.getFileName().toString())
                .collect(java.util.stream.Collectors.toList());
    }

    public static TrainingPlan create(GameConfig current, Mode mode, long seed) throws IOException {
        if (current == null || mode == null) {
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
        return new TrainingPlan(current, profiles, mode, seed);
    }

    public Selection next(int matchNumber) {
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
        List<Card> cards = new ArrayList<>();
        Card.Element[] elements = Card.Element.values();
        Card.Color[] colors = Card.Color.values();
        for (int i = 0; i < current.getPoolCards().size(); i++) {
            cards.add(new Card(
                    elements[random.nextInt(elements.length)],
                    1 + random.nextInt(9),
                    colors[random.nextInt(colors.length)]));
        }
        return new Selection("random", current.withPoolCards(cards));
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
