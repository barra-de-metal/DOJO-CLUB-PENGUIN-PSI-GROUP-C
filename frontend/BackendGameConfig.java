package frontend;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/** Reads the backend's game.properties for frontend display only. */
public final class BackendGameConfig {

    private static final String CONFIG_PROPERTY = "dojo.config";
    private static final int MIN_POOL_SIZE = 10;

    private final Path source;
    private final int poolSize;
    private final int pointsToWin;
    private final int maxRounds;
    private final String problem;

    private BackendGameConfig(Path source, int poolSize, int pointsToWin,
                              int maxRounds, String problem) {
        this.source = source;
        this.poolSize = poolSize;
        this.pointsToWin = pointsToWin;
        this.maxRounds = maxRounds;
        this.problem = problem;
    }

    /**
     * Reads an explicitly configured path if present. Otherwise, checks common
     * working directories for the repository's backend/game.properties file.
     */
    public static BackendGameConfig load() {
        String configuredPath = System.getProperty(CONFIG_PROPERTY);
        if (configuredPath != null && !configuredPath.trim().isEmpty()) {
            try {
                return load(Paths.get(configuredPath));
            } catch (InvalidPathException e) {
                return unavailable(null, "Invalid -Ddojo.config path: " + e.getMessage());
            }
        }

        Path[] candidates = {
            Paths.get("backend", "game.properties"),
            Paths.get("..", "backend", "game.properties"),
            Paths.get("game.properties")
        };
        for (Path candidate : candidates) {
            Path source = candidate.toAbsolutePath().normalize();
            if (Files.isRegularFile(source)) {
                return load(source);
            }
        }
        return unavailable(null,
                "No game.properties found; set -Ddojo.config to the same file used by MainAgent");
    }

    private static BackendGameConfig load(Path configuredPath) {
        Path source = configuredPath.toAbsolutePath().normalize();
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            properties.load(reader);
            int poolSize = validatePool(properties.getProperty("pool.cards"));
            int pointsToWin = positiveInt(properties, "match.pointsToWin");
            int maxRounds = positiveInt(properties, "match.maxRounds");
            return new BackendGameConfig(source, poolSize, pointsToWin, maxRounds, null);
        } catch (IOException | IllegalArgumentException e) {
            return unavailable(source, e.getMessage());
        }
    }

    private static int validatePool(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing required property 'pool.cards'");
        }
        String[] cards = value.split(",", -1);
        if (cards.length < MIN_POOL_SIZE) {
            throw new IllegalArgumentException(
                    "'pool.cards' must contain at least " + MIN_POOL_SIZE + " cards");
        }
        for (int i = 0; i < cards.length; i++) {
            String token = cards[i].trim();
            if (token.isEmpty()) {
                throw new IllegalArgumentException(
                        "'pool.cards' has an empty entry at position " + (i + 1));
            }
            String[] fields = token.split("-", -1);
            if (fields.length != 3) {
                throw new IllegalArgumentException(
                        "invalid card '" + token + "'; expected ELEMENT-VALUE-COLOR");
            }
            try {
                Card card = Card.parse(token);
                if (card.value < 1) {
                    throw new IllegalArgumentException("card values must be positive");
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                        "invalid pool.cards entry '" + token + "' at position " + (i + 1), e);
            }
        }
        return cards.length;
    }

    private static int positiveInt(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing required property '" + key + "'");
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed < 1) {
                throw new IllegalArgumentException("'" + key + "' must be greater than zero");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + key + "' must be a positive integer", e);
        }
    }

    private static BackendGameConfig unavailable(Path source, String problem) {
        return new BackendGameConfig(source, 0, 0, 0,
                problem == null || problem.isEmpty() ? "Unknown configuration error" : problem);
    }

    public boolean isAvailable() {
        return problem == null;
    }

    public int getPoolSize() {
        return poolSize;
    }

    public int getPointsToWin() {
        return pointsToWin;
    }

    public int getMaxRounds() {
        return maxRounds;
    }

    public Path getSource() {
        return source;
    }

    public String getProblem() {
        return problem;
    }

    public String getDisplaySummary() {
        if (!isAvailable()) {
            return "Rules file not mirrored; set frontend -Ddojo.config to MainAgent's file";
        }
        return "Mirrored rules: " + poolSize + " cards | first to "
                + pointsToWin + " | max " + maxRounds + " rounds";
    }

    public String getDetails() {
        if (!isAvailable()) {
            return "The frontend could not read the backend game configuration"
                    + (source == null ? "" : " at " + source)
                    + ": " + problem
                    + ". If MainAgent uses a custom file, launch the frontend with the same "
                    + "-Ddojo.config path.";
        }
        return "Display settings read from " + source
                + ". MainAgent must use this same file for the displayed settings to match.";
    }
}
