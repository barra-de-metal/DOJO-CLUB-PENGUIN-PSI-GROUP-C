// GameContext.java
// Match information (besides hand and piles) that a player may use to decide.
// Sent by MainAgent as optional trailing fields of the "Hand#" message.

public final class GameContext {

    public final int ownScore;
    public final int oppScore;
    public final int pointsToWin;
    public final int round;
    public final int maxRounds;
    public final int deckRemaining;   // cards left in the pool (not counting hands)

    public GameContext(int ownScore, int oppScore, int pointsToWin,
                       int round, int maxRounds, int deckRemaining) {
        this.ownScore = ownScore;
        this.oppScore = oppScore;
        this.pointsToWin = Math.max(1, pointsToWin);
        this.round = round;
        this.maxRounds = Math.max(1, maxRounds);
        this.deckRemaining = deckRemaining;
    }

    /* Used when the referee does not send context (older MainAgent, human GUI...). */
    public static GameContext neutral() {
        return new GameContext(0, 0, 5, 1, 200, 0);
    }

    /* Message format: ownScore#oppScore#pointsToWin#round#maxRounds#deckRemaining */
    public String toMessage() {
        return ownScore + "#" + oppScore + "#" + pointsToWin + "#" + round + "#"
                + maxRounds + "#" + deckRemaining;
    }

    /* Reads the six context fields starting at parts[offset]; neutral if they are missing or invalid. */
    public static GameContext fromParts(String[] parts, int offset) {
        if (parts.length < offset + 6) return neutral();
        try {
            return new GameContext(
                    Integer.parseInt(parts[offset]), Integer.parseInt(parts[offset + 1]),
                    Integer.parseInt(parts[offset + 2]), Integer.parseInt(parts[offset + 3]),
                    Integer.parseInt(parts[offset + 4]), Integer.parseInt(parts[offset + 5]));
        } catch (NumberFormatException e) {
            return neutral();
        }
    }
}
