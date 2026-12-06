import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/** Loads the deck and match limits from a Java properties file. */
public final class GameConfig {

    private static final String CONFIG_PROPERTY = "dojo.config";
    private static final int INITIAL_HAND_SIZE = 5;

    private final Path source;
    private final List<Card> poolCards;
    private final int pointsToWin;
    private final int maxRounds;

    private GameConfig(Path source, List<Card> poolCards, int pointsToWin, int maxRounds) {
        this.source = source;
        this.poolCards = Collections.unmodifiableList(new ArrayList<>(poolCards));
        this.pointsToWin = pointsToWin;
        this.maxRounds = maxRounds;
    }

    public static GameConfig load() {
        String configuredPath = System.getProperty(CONFIG_PROPERTY, "game.properties");
        return load(Paths.get(configuredPath));
    }

    public static GameConfig load(Path configPath) {
        Path source = configPath.toAbsolutePath().normalize();
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot read game configuration file " + source + ": " + e.getMessage(), e);
        }

        try {
            List<Card> cards = parsePool(required(properties, "pool.cards"));
            if (cards.size() < INITIAL_HAND_SIZE * 2) {
                throw new IllegalArgumentException(
                        "pool.cards must contain at least " + (INITIAL_HAND_SIZE * 2) + " cards");
            }
            int pointsToWin = positiveInt(properties, "match.pointsToWin");
            int maxRounds = positiveInt(properties, "match.maxRounds");
            return new GameConfig(source, cards, pointsToWin, maxRounds);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "Invalid game configuration in " + source + ": " + e.getMessage(), e);
        }
    }

    private static List<Card> parsePool(String value) {
        String[] entries = value.split(",", -1);
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < entries.length; i++) {
            String token = entries[i].trim();
            if (token.isEmpty()) {
                throw new IllegalArgumentException(
                        "pool.cards has an empty entry at position " + (i + 1));
            }
            try {
                if (token.split("-", -1).length != 3) {
                    throw new IllegalArgumentException("card must have exactly three fields");
                }
                Card card = Card.parse(token);
                if (card.value < 1) {
                    throw new IllegalArgumentException("card value must be positive");
                }
                cards.add(card);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                        "invalid pool.cards entry '" + token
                                + "' at position " + (i + 1)
                                + "; expected ELEMENT-VALUE-COLOR, for example FIRE-7-RED",
                        e);
            }
        }
        return cards;
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing required property '" + key + "'");
        }
        return value.trim();
    }

    private static int positiveInt(Properties properties, String key) {
        String value = required(properties, key);
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < 1) {
                throw new IllegalArgumentException("'" + key + "' must be greater than zero");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + key + "' must be an integer: " + value, e);
        }
    }

    public Path getSource() {
        return source;
    }

    public List<Card> getPoolCards() {
        return poolCards;
    }

    public int getPointsToWin() {
        return pointsToWin;
    }

    public int getMaxRounds() {
        return maxRounds;
    }

    public GameConfig withPoolCards(List<Card> cards) {
        if (cards == null || cards.size() < INITIAL_HAND_SIZE * 2) {
            throw new IllegalArgumentException(
                    "A game pool must contain at least " + (INITIAL_HAND_SIZE * 2) + " cards");
        }
        for (Card card : cards) {
            if (card == null || card.value < 1) {
                throw new IllegalArgumentException("A game pool can only contain cards with positive values");
            }
        }
        return new GameConfig(source, cards, pointsToWin, maxRounds);
    }

    /* Same pool with different match limits (used by training to vary the points needed). */
    public GameConfig withLimits(int newPointsToWin, int newMaxRounds) {
        if (newPointsToWin < 1 || newMaxRounds < 1) {
            throw new IllegalArgumentException("Match limits must be greater than zero");
        }
        return new GameConfig(source, poolCards, newPointsToWin, newMaxRounds);
    }
}
