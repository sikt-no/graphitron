package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.boot.GraphitronModelStore;
import no.sikt.graphitron.model.boot.StoreUnavailableException;
import no.sikt.graphitron.model.boot.StoreUse;
import no.sikt.graphitron.model.config.ClasspathEntry;
import org.jooq.exception.DataAccessException;

import java.nio.file.Path;
import java.sql.SQLTimeoutException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

/**
 * Opening a store and filling it, for a caller that owns both.
 *
 * <p>Ownership is binary: a caller opens a store, uses it and closes it, and which store it has is
 * settled by which method it called. A run wanting no file gets a private in-memory store that
 * contends with nothing; a run wanting a file names one and gets it or fails.
 *
 * <p>The gatherers find their own inputs from the configuration, so nothing is read before the
 * store is opened and the store's lifetime is the caller's block.
 */
public final class GraphitronStore {

    private GraphitronStore() {}

    /**
     * A private store nothing else can reach, discarded when the caller closes it.
     *
     * <p>What a one-shot run should want: its facts are its own, and a run sharing nothing cannot
     * be delayed by or disagree with another.
     */
    public static GraphitronModelStore inMemory() {
        return inMemory(StoreUse.ONE_CAPTURE);
    }

    /** A private store as {@link #inMemory()} hands back, for the use {@code use} names. */
    public static GraphitronModelStore inMemory(StoreUse use) {
        return GraphitronModelStore.open(use);
    }

    /**
     * A store on disk at {@code directory}, for a run whose product is the store itself.
     *
     * <p>Nothing to check on the way out any more. This used to open and then ask whether the
     * answer was a file, because the open would hand back a private in-memory store rather than
     * refuse; a caller that asked for a file and got memory would report success and leave nothing
     * behind, so this caught it. The open says so itself now.
     *
     * @throws StoreUnavailableException if the store cannot be opened
     */
    public static GraphitronModelStore at(Path directory) {
        return at(directory, StoreUse.ONE_CAPTURE);
    }

    /**
     * A store on disk as {@link #at(Path)} hands back, for the use {@code use} names. A host that
     * keeps the store open and captures or reads again and again says {@link StoreUse#LONG_LIVED}.
     *
     * @throws StoreUnavailableException if the store cannot be opened
     */
    public static GraphitronModelStore at(Path directory, StoreUse use) {
        return GraphitronModelStore.openAt(directory, use);
    }

    /**
     * A store for {@code ctx}, captured and handed back open.
     *
     * <p>Every argument the capture needs is already the run's: the graph it writes under, the
     * corpus it reads, the classpath it scans and the catalog it resolves against are all stated
     * once in the context and derived the same way by everyone who captures. Deriving them here
     * rather than at each caller is what keeps two callers from deriving them differently.
     *
     * <p>Where the store lives is {@link RunContext#storeDirectory}'s to say: in memory where the
     * context names no home, which is what a run that wants facts and keeps none asks for, and in a
     * file under the home where it names one.
     *
     * @throws StoreUnavailableException if the store cannot be opened
     */
    public static CapturedGraph captured(RunContext ctx) {
        return captured(ctx.storeDirectory(), new GraphIdentity(ctx.graphName(), ctx.basedir()),
            SubjectConfig.of(ctx), ctx.classpathRoots(), ctx.codegenLoader());
    }

    /**
     * {@link #captured(RunContext)} into a store that holds other projects' graphs too, opened by
     * their captures and a tool server in turn: a graph name recorded against another directory is
     * refused rather than taken over.
     *
     * @throws StoreUnavailableException if the store cannot be opened
     * @throws GraphNameHeldException if another directory's graph has the name
     */
    public static CapturedGraph capturedAmongOthers(RunContext ctx) {
        return captured(at(ctx.storeDirectory(), StoreUse.CAPTURE_IN_TURN),
            new GraphIdentity(ctx.graphName(), ctx.basedir()), SubjectConfig.of(ctx),
            ctx.classpathRoots(), ctx.codegenLoader(), HeldGraphName.REFUSE);
    }

    /**
     * A store at {@code directory} with {@code graph} captured into it, handed back open.
     *
     * <p>The two calls a run makes, as the one call it makes them in: opening a store and filling
     * it are the same act from outside, and a caller that wants facts to read wants both. It hands
     * the store back rather than closing it, because reading is what the caller opened it for and
     * the reads happen after.
     *
     * <p>A null {@code directory} names no home, and the store is a private in-memory one that dies
     * when the caller closes it; a named home that cannot be opened fails rather than falling back.
     *
     * <p>Whoever calls this owns the store. That is a mojo or a test and never a pass: a pass is
     * handed a {@link no.sikt.graphitron.model.read.StoreHandle} over somebody else's store, so it
     * has no home to name and nothing to open.
     *
     * @throws StoreUnavailableException if the store cannot be opened
     */
    public static CapturedGraph captured(Path directory, GraphIdentity graph,
                                         SubjectConfig config,
                                         List<ClasspathEntry> classpath, ClassLoader loader) {
        return captured(opened(directory), graph, config, classpath, loader, HeldGraphName.TAKE_OVER);
    }

    private static CapturedGraph captured(GraphitronModelStore store, GraphIdentity graph,
                                          SubjectConfig config, List<ClasspathEntry> classpath,
                                          ClassLoader loader, HeldGraphName held) {
        try {
            return new CapturedGraph(store, graph,
                capture(store, graph, config, classpath, loader, null, held));
        } catch (RuntimeException | Error failure) {
            store.close();
            throw failure;
        }
    }

    /** The store a capture goes into: {@link #inMemory()} for no home, {@link #at(Path)} for one. */
    private static GraphitronModelStore opened(Path directory) {
        return directory == null ? inMemory() : at(directory);
    }

    /**
     * Fills {@code store} with what {@code graph}'s inputs say, for a caller whose whole business
     * with the store is this.
     *
     * <p>What each gatherer reads, and why the two compiled-code inputs are separate, is
     * {@link ModelCapture}'s, and so is how the reading commits: gatherer by gatherer and step by
     * step, so a run that stops partway leaves on disk how far it got, and
     * {@code store_graph_progress} says which gatherer it got to. This adds the instant, so every
     * relation dates the same reading.
     *
     * @return the two schemas the capture built, as {@link ModelCapture} hands them back
     */
    public static CapturedSchema capture(GraphitronModelStore store, GraphIdentity graph,
                                         SubjectConfig config, List<ClasspathEntry> classpath,
                                         ClassLoader loader) {
        return capture(store, graph, config, classpath, loader, null);
    }

    /**
     * {@link #capture(GraphitronModelStore, GraphIdentity, SubjectConfig, List, ClassLoader)} under
     * a dev session's observation, which lets the capture skip what the session saw nothing move
     * under; null for a run watching nothing.
     */
    public static CapturedSchema capture(GraphitronModelStore store, GraphIdentity graph,
                                         SubjectConfig config, List<ClasspathEntry> classpath,
                                         ClassLoader loader,
                                         no.sikt.graphitron.model.sources.Observation observation) {
        return capture(store, graph, config, classpath, loader, observation, HeldGraphName.TAKE_OVER);
    }

    private static CapturedSchema capture(GraphitronModelStore store, GraphIdentity graph,
                                          SubjectConfig config, List<ClasspathEntry> classpath,
                                          ClassLoader loader,
                                          no.sikt.graphitron.model.sources.Observation observation,
                                          HeldGraphName held) {
        var readAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        return capture(graph.name(), () ->
            ModelCapture.capture(store.dsl(), graph, config, classpath, loader, readAt, observation, held));
    }

    /**
     * Runs {@code body} as a capture of {@code graphName}, saying in the person's words when it
     * could not take a lock.
     *
     * <p>Here rather than at one caller, because it is a rule about capturing into a store and not
     * about any one way of doing it. It lived at one of three call paths for a while and the other
     * two handed back the driver's own exception, which put the good message on the one-shot goal
     * and the bad one on the session that recaptures, exactly the wrong way round: a long-lived
     * store is the one with something to contend with.
     *
     * <p>A contended lock is the one write failure a person can act on. Everything else keeps the
     * driver's words, there being nothing to advise.
     */
    public static <T> T capture(String graphName, Supplier<T> body) {
        try {
            return body.get();
        } catch (DataAccessException failure) {
            if (!contendedLock(failure)) {
                throw failure;
            }
            throw new StoreUnavailableException(("graphitron: could not take a lock on the fact "
                + "store while capturing graph '%s'. Another graphitron process is writing the "
                + "same store; let it finish and run again.").formatted(graphName), failure);
        }
    }

    /**
     * Whether {@code failure} is a writer that could not take a lock, anywhere in its cause chain.
     * jOOQ wraps the driver's exception and H2 wraps its own store's, so the shape that survives
     * both is the JDBC contract: a lock timeout arrives as a {@link SQLTimeoutException} (H2 raises
     * error 50200, SQL state {@code HYT00}). Keying on that rather than on a message or a vendor
     * code also keeps a deadlock out, which arrives as a
     * {@link java.sql.SQLTransactionRollbackException} and is a different thing to say.
     *
     * <p>The message names no particular row, deliberately. Nothing waits for a lock now, so any
     * row can be the one that refused, and a message naming the anchor would be a confident wrong
     * answer on a store where a clear met a held row instead.
     *
     * <p>That the type is enough holds only while no writer session carries a statement budget. An
     * expired {@link no.sikt.graphitron.model.boot.ReadBudget} raises the same
     * {@link SQLTimeoutException} with vendor code 57014, and this predicate would read it as lock
     * contention and blame a query that was merely too slow. The read side therefore keys on the
     * vendor code rather than the type; whoever gives a writer a budget has to do the same here.
     */
    public static boolean contendedLock(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
