import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/* Terminal input and output. Independent from JADE and match logic. */
public class TerminalUI {

    private final BlockingQueue<String> input = new LinkedBlockingQueue<>();

    public TerminalUI() {
        Thread reader = new Thread(() -> {
            BufferedReader console = new BufferedReader(new InputStreamReader(System.in));
            try {
                String line;
                while ((line = console.readLine()) != null) {
                    input.offer(line);
                }
            } catch (IOException e) {
                error("Unable to read commands from the terminal: " + e.getMessage());
            }
        }, "terminal-ui-reader");
        reader.setDaemon(true);
        reader.start();
    }

    public void print(String message) {
        System.out.println(message);
    }

    public void printNoLine(String message) {
        System.out.print(message);
        System.out.flush();
    }

    public void error(String message) {
        System.err.println(message);
    }

    public String poll() {
        return input.poll();
    }

    public String readLine() throws InterruptedException {
        return input.take();
    }
}
