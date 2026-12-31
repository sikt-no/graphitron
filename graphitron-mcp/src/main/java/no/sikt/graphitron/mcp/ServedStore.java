package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.mcp.CaptureTool.Outcome;
import no.sikt.graphitron.model.boot.GraphitronModelStore;
import no.sikt.graphitron.model.boot.ReadBudget;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreQueryReader;
import no.sikt.graphitron.model.boot.StoreReader;
import no.sikt.graphitron.model.boot.StoreUnavailableException;
import no.sikt.graphitron.model.boot.StoreUse;
import no.sikt.graphitron.model.run.GraphitronStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The store {@link AgentServer} answers from, and the one owner of its being open.
 *
 * <p>One process at a time can hold a store's file, and a capture is another process. So the store
 * is either open, with every reader the tools use minted from it, or lent to a capture. {@link #lend}
 * lets the reads in progress finish, closes the readers and then the store, runs the capture, and
 * opens it all again however the capture ended. A tool called meanwhile is told which project is
 * being captured and since when, rather than kept waiting.
 *
 * <p>What a capture is lent is a copy, which becomes the store once its process has ended by itself.
 * A process killed while it writes can leave a file that never opens again, and one that outlives the
 * launcher it was started by, as a Maven daemon does, goes on writing; either way the store the
 * agent had is untouched.
 */
final class ServedStore implements ToolStore, AutoCloseable {

    /** What a call can find the store doing. */
    private sealed interface State {

        /** Open, with one reader per kind of read, for the reason each of {@code DevMojo}'s has its own. */
        record Open(GraphitronModelStore store, StoreReader handles, StoreReader reader, StoreQueryReader queries)
            implements State {}

        /** Lent to the capture of {@code project}, begun at {@code since}. */
        record Lent(String project, Instant since) implements State {}

        /** Closed, for {@code reason}, and not opened again. */
        record Shut(String reason) implements State {}
    }

    /** How long one statement may run: an agent asked one question and waits for its answer. */
    private static final ReadBudget BUDGET = new ReadBudget.Bounded(60_000);

    private final Path root;

    /** The directory under {@link #root} the store is in, a new one after every capture taken up. */
    private volatile Path home;

    /** Read while a call reads the store, written while the state changes, and free during a capture. */
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile State state;
    private volatile boolean closed;

    /** The capture that has the store or is about to, which is what a second one is refused by. */
    private final AtomicReference<State.Lent> capture = new AtomicReference<>();
    private int copies;

    /**
     * Opens a new store under {@code root}, a directory of its own.
     *
     * @throws StoreUnavailableException if it cannot be
     */
    ServedStore(Path root) {
        this.root = root;
        this.home = root.resolve("0");
        this.state = open(home);
    }

    @Override
    public McpSchema.CallToolResult call(
        String tool, Map<String, Object> args, Function<Open, McpSchema.CallToolResult> body
    ) {
        return whileOpen(tool, open -> {
            var handles = GraphitronMcpServer.Handles.reading(open.handles(), null);
            return switch (handles.graphNames()) {
                case StoreAnswer.Unanswered<List<String>> refused -> DiagnosticFacets.unanswered(tool, refused);
                case StoreAnswer.Answered<List<String>> names -> {
                    var asked = McpWire.stringArg(args, "graph");
                    if (names.value().isEmpty()) {
                        yield DiagnosticFacets.error(tool + ": nothing has been captured yet. Call capture "
                            + "with the path of a Maven module that uses graphitron.");
                    }
                    if (asked.isPresent() && !names.value().contains(asked.get())) {
                        yield ToolStore.unknownGraph(tool, asked.get(), names.value());
                    }
                    if (asked.isEmpty() && names.value().size() > 1) {
                        yield DiagnosticFacets.error(tool + ": the store holds several graphs, so name one with "
                            + "graph: " + String.join(", ", names.value()) + ".");
                    }
                    String graph = asked.orElse(names.value().getFirst());
                    yield ToolStore.naming(graph, body.apply(new Open(handles.forGraph(graph), open.reader())));
                }
            };
        });
    }

    @Override
    public McpSchema.CallToolResult withQueryReader(
        String tool, Function<StoreQueryReader, McpSchema.CallToolResult> body
    ) {
        return whileOpen(tool, open -> body.apply(open.queries()));
    }

    /** Runs {@code body} for {@code tool} over the reader, for a call that is not about one named graph. */
    McpSchema.CallToolResult read(String tool, Function<StoreReader, McpSchema.CallToolResult> body) {
        return whileOpen(tool, open -> body.apply(open.reader()));
    }

    /**
     * Lends the store to {@code tool}'s capture of {@code project}: {@code run} is handed the home of
     * a copy of it, and {@code answer} then reads what the store holds, before another capture can
     * begin.
     */
    McpSchema.CallToolResult lend(
        String tool, String project, Function<Path, Outcome> run, BiFunction<Outcome, StoreReader, McpSchema.CallToolResult> answer
    ) {
        var mine = new State.Lent(project, Instant.now().truncatedTo(ChronoUnit.SECONDS));
        var other = capture.compareAndExchange(null, mine);
        if (other != null) {
            return busy(tool, other);
        }
        try {
            change(() -> {
                if (state instanceof State.Open open) {
                    close(open);
                    state = mine;
                }
            });
            if (state != mine) {
                return whileOpen(tool, _ -> null);
            }
            Outcome outcome;
            try {
                outcome = captured(run);
            } finally {
                change(() -> {
                    if (state == mine) {
                        state = reopened();
                    }
                });
            }
            return whileOpen(tool, open -> answer.apply(outcome, open.reader()));
        } finally {
            capture.set(null);
        }
    }

    /** Runs the capture on a copy of the store, and takes the copy up where its process ended by itself. */
    private Outcome captured(Function<Path, Outcome> run) {
        Path copy = root.resolve(String.valueOf(++copies));
        try {
            copy(home, copy);
        } catch (IOException e) {
            return new Outcome.Failed(List.of("The store could not be copied for it: " + e));
        }
        var outcome = run.apply(copy);
        if (outcome instanceof Outcome.Stopped) {
            remove(copy);
            return outcome;
        }
        try {
            change(() -> {
                if (!closed) {
                    state = open(copy);
                    remove(home);
                    home = copy;
                }
            });
            return outcome;
        } catch (StoreUnavailableException e) {
            remove(copy);
            var said = new ArrayList<>(outcome instanceof Outcome.Failed failed ? failed.errors() : List.of());
            said.add("The store it left cannot be opened, so the one from before it is kept: " + e.getMessage());
            return new Outcome.Failed(said);
        }
    }

    /** {@code body} over the open store, or why it is not open. */
    private McpSchema.CallToolResult whileOpen(String tool, Function<State.Open, McpSchema.CallToolResult> body) {
        lock.readLock().lock();
        try {
            return switch (state) {
                case State.Open open -> body.apply(open);
                case State.Lent lent -> busy(tool, lent);
                case State.Shut shut -> DiagnosticFacets.error(tool + ": the store cannot be opened. " + shut.reason());
            };
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Runs {@code change} once no call is reading. */
    private void change(Runnable change) {
        lock.writeLock().lock();
        try {
            change.run();
        } finally {
            lock.writeLock().unlock();
        }
    }

    private State reopened() {
        if (closed) {
            return new State.Shut("The server is stopping.");
        }
        try {
            return open(home);
        } catch (StoreUnavailableException e) {
            return new State.Shut("Start the server again. " + e.getMessage());
        }
    }

    private static State.Open open(Path home) {
        var store = GraphitronStore.at(home, StoreUse.SERVED_IN_TURN);
        return new State.Open(store, store.reader(BUDGET), store.reader(BUDGET), store.queryReader(BUDGET));
    }

    private static void close(State.Open open) {
        open.queries().close();
        open.reader().close();
        open.handles().close();
        open.store().close();
    }

    private static McpSchema.CallToolResult busy(String tool, State.Lent lent) {
        return DiagnosticFacets.error(tool + ": " + lent.project() + " is being captured, since " + lent.since()
            + ", and nothing can be read meanwhile. Ask again when it is done; a capture usually takes "
            + "well under a minute.");
    }

    private static void copy(Path from, Path to) throws IOException {
        try (var files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Files.copy(file, to.resolve(from.relativize(file)));
            }
        }
    }

    /** Removes {@code directory}, or what of it can be: all of this is under a temporary directory. */
    private static void remove(Path directory) {
        try (var files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
        } catch (IOException | UncheckedIOException e) {
            // Left for the system to clear, as temporary files are.
        }
    }

    /** Closes the store and removes it. */
    @Override
    public void close() {
        closed = true;
        change(() -> {
            if (state instanceof State.Open open) {
                close(open);
                state = reopened();
            }
        });
        remove(root);
    }
}
