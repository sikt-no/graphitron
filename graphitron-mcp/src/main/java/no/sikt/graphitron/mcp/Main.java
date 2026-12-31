package no.sikt.graphitron.mcp;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;

/**
 * Starts the MCP server an agent runs for itself, {@link AgentServer}, on standard input and
 * output, until the agent closes the input. Takes no arguments: which projects it reads is the
 * agent's to say, by calling {@code capture}, and the directory it starts in plays no part.
 */
public final class Main {

    private Main() {}

    public static void main(String[] args) throws Exception {
        // Standard output is the protocol's alone. Anything else that prints goes to standard error.
        var protocol = System.out;
        System.setOut(System.err);

        var ended = new CountDownLatch(1);
        var server = new AgentServer(new Ending(System.in, ended::countDown), protocol, MavenCapturer.ofEnvironment());
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "graphitron-mcp-close"));
        ended.await();
        System.exit(0);
    }

    /** An input that says when it ends, which is how a client says it is done with a server. */
    private static final class Ending extends FilterInputStream {

        private final Runnable ended;

        Ending(InputStream in, Runnable ended) {
            super(in);
            this.ended = ended;
        }

        @Override
        public int read() throws IOException {
            return seen(super.read());
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            return seen(super.read(bytes, offset, length));
        }

        private int seen(int read) {
            if (read < 0) {
                ended.run();
            }
            return read;
        }
    }
}
