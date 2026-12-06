import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Writes per-match training results to a CSV file. */
public final class TrainingLog implements AutoCloseable {

    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path path;
    private final BufferedWriter writer;

    private TrainingLog(Path path, BufferedWriter writer) {
        this.path = path;
        this.writer = writer;
    }

    public static TrainingLog create(Path directory) throws IOException {
        Files.createDirectories(directory);
        String fileName = "training-" + LocalDateTime.now().format(FILE_TIME)
                + "-" + Long.toUnsignedString(System.nanoTime()) + ".csv";
        Path path = directory.resolve(fileName);
        BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            writer.write("match,pool,player1,player2,winner_id,winner,rounds,player1_points,player2_points,seed,pool_size,points_to_win");
            writer.newLine();
            writer.flush();
            return new TrainingLog(path, writer);
        } catch (IOException e) {
            try {
                writer.close();
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }

    public Path getPath() {
        return path;
    }

    public void write(int match, String pool, String player1, String player2,
                      int winnerId, String winnerName, int rounds,
                      int player1Points, int player2Points, long seed,
                      int poolSize, int pointsToWin) throws IOException {
        writer.write(match + "," + csv(pool) + "," + csv(player1) + "," + csv(player2)
                + "," + winnerId + "," + csv(winnerName) + "," + rounds
                + "," + player1Points + "," + player2Points + "," + seed
                + "," + poolSize + "," + pointsToWin);
        writer.newLine();
        writer.flush();
    }

    @Override
    public void close() throws IOException {
        writer.close();
    }

    private static String csv(String value) {
        String escaped = value.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }
}
