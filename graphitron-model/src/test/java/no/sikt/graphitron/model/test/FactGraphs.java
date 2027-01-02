package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.boot.GraphitronModelStore;
import no.sikt.graphitron.model.boot.ReadBudget;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreReader;
import no.sikt.graphitron.model.boot.StoreUse;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.run.CapturedSchema;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.GraphitronStore;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.rules.RuleArms;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;


/**
 * The fact documents' graphs, each captured once per test run and read by every class that names
 * it, through a connection that can only select.
 *
 * <p>A test states the schema it reads as a fact document under {@code src/test/resources/facts}
 * and reads that document's graph from here rather than capturing inline SDL for itself. A document
 * is named by its {@linkplain FactDocuments#path path}, and its graph is captured the first time any
 * class asks for it, by running its {@link Scenario} into {@link CapturedStore#captureFolder}, the one reading of a document, against
 * the catalog the document names and the classpath corpus, or the classpath fixture it names. A class
 * declares the population as an extension and reads inside a transaction:
 *
 * <pre>{@code
 * @RegisterExtension
 * static final FactGraphs.Reader FACTS = FactGraphs.reader();
 *
 * @Test void aCase() {
 *     var rows = FACTS.read("scenarios/field-key-row", graph -> FrameQuery.read(graph.handle()));
 *     ...
 * }
 * }</pre>
 *
 * <p><b>Rows above, not beside, {@link FactStores}.</b> That class never puts rows in a store, which
 * every harness above it relies on; this one exists to. It opens its stores through
 * {@link FactStores#fileBacked(Path, StoreUse)}, so they are counted with every other boot. They are
 * on disk because they accumulate graphs, every document's and every inline schema's of the run, and
 * a graph's rows on disk cost the heap nothing beyond H2's page cache; what an open store does cost
 * the heap, its schema and its statement cache, is why there are few of them.
 *
 * <p><b>Shards.</b> A store has one writing connection, which every gatherer of a capture shares,
 * each committing its own transactions on it, so a capture holds the store's lock from its first
 * gatherer to its last and the captures into one store run one at a time. Each store also keeps a statement
 * cache with room for a whole capture's statements, which lets a capture reuse what the store's
 * earlier captures prepared, most of what a capture costs, and that cache is paid on the heap per
 * store. Each catalog and classpath gets one store unless the system property
 * {@code graphitron.populationShards} asks for more, a graph's store then chosen by its name, and a
 * whole run's ({@link CapturedGraphs#read}) by which store has the fewest runs capturing into it or
 * waiting to. A run reads what it captured after the capture lets go of the lock, through a reader
 * lent to that read alone, so the next capture into the store goes on beside it. A second
 * store buys concurrent captures at the heap cost of a second statement cache, so a module that wants
 * it states the store count and the heap together in its pom, as graphitron-model's does at 6 GB; a
 * 4 GB fork has no room for it. Graphs share a store only when they share a catalog and a classpath, the
 * {@linkplain ClasspathFixtures fixture} their document names or the corpus: a relation keyed by no
 * graph (the catalog and classpath families) holds every row its store's captures wrote, so keeping
 * one catalog and one classpath per store keeps those rows the same in every store a graph can land
 * in, whichever classes ran first. The one exception is a mixed key {@link Reader#lendMixed} lends,
 * a store of its own for a test whose subject is graphs of several classpaths, which no document's
 * graph is captured into. A store's lock is fair, so a class asking for a graph not yet captured
 * waits for the captures asked for before it and no others; a class asking for a graph already
 * captured takes no part in the lock.
 * The count is a constant rather than read from {@code junit-platform.properties}, which a module
 * may or may not see.
 *
 * <p><b>Read-only.</b> A reader connects as the store's select-only database user, so a write from a
 * test is refused where it is issued. A test whose subject needs to write is lent a pool store
 * through {@link Reader#lend}: the store's writing connection, under its lock, under a graph name of
 * its own, kept apart from the documents' graphs. A test that only counts what a read costs
 * reads the population through a handle whose configuration counts the statements it executes.
 *
 * <p><b>Inline schemas.</b> Inline SDL is deprecated: a test's schema becomes a fact document. Until
 * it has, a test hands the SDL to {@link Reader#readInline}, and a helper to {@link #inline()}. The
 * graph goes in under a name of its own, into the store a document of the same catalog and classpath
 * would land in, so inline schemas cost no stores beyond the documents' own; it is kept apart from
 * the documents' graphs. The capture and the read hold the
 * store's lock, so two inline schemas never share its writing connection at once. A store an
 * inline schema boots first takes a {@linkplain #BALLAST ballast graph} before it, so a read that
 * forgets to filter on its graph meets rows that are not its own on every run. The system property
 * {@value #INLINE_PROPERTY} set to {@code false} captures each inline schema into a fresh store
 * instead, for a measurement.
 *
 * <p><b>One document at a time.</b> A document is self-contained, so a test reads one document's
 * graph and nothing about any other: there is no read over every graph, and no document is captured
 * before a test asks for it. A check that holds of every document is a case per document, as
 * {@code FactExpectationTest} is, over {@link FactDocuments#paths()}, so {@code -Dfacts} narrows it
 * and its cases run concurrently. That order puts neighbouring documents in different stores
 * ({@link #acrossStores}), so the concurrent cases capture into every store at once; a class
 * checking several things of every document checks them in one case per document, so that its
 * concurrent cases ask for different documents rather than the same one.
 *
 * <p><b>Lifetime.</b> One population per test JVM, so a static helper with no extension context of
 * its own reaches the same stores a class does, through {@link #inline()}. The first class that
 * registers a {@link Reader} puts it in the root {@link ExtensionContext}'s store, which closes it
 * when the run ends, and with them their files. Each store's file lives in this JVM's own directory
 * under the module's {@code target}, so concurrent test JVMs never share one, and a population sweeps
 * away the directories of JVMs that are no longer running.
 */
public final class FactGraphs implements AutoCloseable {

    /** How many stores each catalog and classpath's graphs are spread over. */
    static final int SHARDS_PER_CATALOG = Integer.getInteger("graphitron.populationShards", 1);

    /** The system property that, set to {@code false}, captures each inline schema into a fresh store. */
    static final String INLINE_PROPERTY = "graphitron.inlineShards";

    /**
     * The graph every inline store holds before its first test's, so an unscoped read sees rows of
     * another graph on every run rather than only when another test happened to capture first.
     */
    static final String BALLAST = "ballast";

    private static final String BALLAST_SDL = """
        type Query { ballast: Ballast ballasts: [Ballast] }
        type Ballast { ballastField: String ballastKind: BallastKind }
        enum BallastKind { BALLAST }
        input BallastInput { ballastField: String }
        """;

    private static final AtomicLong INLINE = new AtomicLong();

    private static final ExtensionContext.Namespace NAMESPACE =
        ExtensionContext.Namespace.create(FactGraphs.class);

    private static final AtomicLong BOOTS = new AtomicLong();

    /** Every scenario, by path; building blocks are pulled in rather than run. */
    private final Map<String, CorpusDocuments.Document> documents;

    private final CatalogInput fixture;
    private final List<ClasspathEntry> classpath;
    private final Path directory;
    /** This JVM's store files, one directory per store. */
    private final Path stores;
    private final Map<ShardKey, Shard> shards = new ConcurrentHashMap<>();

    /**
     * One store's key: its catalog, its classpath, the Java source roots it read at boot, and its
     * index among the stores of those three.
     */
    private record ShardKey(Optional<String> catalog, Optional<String> classpath, List<String> sources,
                            int index) {

        private ShardKey(Optional<String> catalog, Optional<String> classpath, int index) {
            this(catalog, classpath, List.of(), index);
        }
    }


    private FactGraphs() {
        this(Path.of("target", "fact-scenarios"));
    }

    private FactGraphs(Path directory) {
        var plain = new LinkedHashMap<String, CorpusDocuments.Document>();
        FactDocuments.claimed().forEach((document, claim) ->
            plain.put(FactDocuments.path(claim, document), document));
        this.documents = Map.copyOf(plain);
        this.fixture = CatalogInput.of(TestRunContext.of());
        this.classpath = ClasspathCorpus.entries();
        // Under the module's own build output, and kept: a failing scenario's rendered folder is
        // where its expanded schema is read.
        this.directory = directory.toAbsolutePath();
        var homes = directory.resolve("stores");
        sweepStoreHomes(homes);
        this.stores = homes.resolve(Long.toString(ProcessHandle.current().pid()));
    }

    /** The JVM's population, while it is open. */
    private static FactGraphs shared;

    /** The JVM's population, opened by the first class or helper that asks for it. */
    private static synchronized FactGraphs shared() {
        if (shared == null) {
            shared = new FactGraphs();
        }
        return shared;
    }

    /** The run's population, registered with the root context so the run's end closes it. */
    static FactGraphs of(ExtensionContext context) {
        return context.getRoot().getStore(NAMESPACE)
            .computeIfAbsent(FactGraphs.class, key -> shared(), FactGraphs.class);
    }

    /**
     * The population's inline route for a caller with no extension context, a static test helper
     * capturing the schema a test hands it: the same pooled stores {@link Reader#readInline} uses.
     */
    public static Inline inline() {
        return new Inline(shared());
    }

    /** The JVM's population, for a harness beside this one that lends from it. */
    static FactGraphs population() {
        return shared();
    }

    /**
     * A whole run's inline schema, captured as a goal captures {@code ctx} into the store of its
     * catalog and classpath with the fewest runs capturing ({@link #runKeyOf}), under a graph name of
     * its own, and read through a select-only reader of that store lent to this read alone. The
     * capture holds the store's lock and the read does not, so a run's body, the generator for a
     * generating run, goes on beside the next run's capture into the same store. For
     * {@link CapturedGraphs#read}.
     */
    <T> T readRun(RunContext run, Function<RunGraph, T> body) {
        var ctx = CapturedGraphs.withClasspath(run);
        var graphName = "run-" + INLINE.incrementAndGet();
        var catalog = ctx.jooqPackage() == null ? null : CatalogInput.of(ctx);
        var key = runKeyOf(catalog, ctx.classpathRoots());
        CapturedRun captured;
        try {
            captured = holding(key, shard -> new CapturedRun(shard,
                shard.ensureRun(new GraphIdentity(graphName, ctx.basedir()), ctx, catalog,
                    inlineDirectory(BALLAST + "-" + INLINE.incrementAndGet()))));
        } finally {
            runCaptured(key);
        }
        return reading(key, captured.shard(), reader -> Reader.answer(reader.read(graphName,
            dsl -> body.apply(new RunGraph(new StoreHandle(dsl, graphName), captured.schema())))));
    }

    /** A run's graph as its capture left it, and the store holding it. */
    private record CapturedRun(Shard shard, CapturedSchema schema) {}

    /** How many runs are capturing into each store or waiting to, guarded by itself. */
    private final Map<ShardKey, Integer> runsCapturing = new HashMap<>();

    /**
     * The store a whole run is captured into: of the stores its catalog and classpath may land in,
     * the one with the fewest runs capturing into it or waiting to, the lowest index on a tie, so
     * runs that come one at a time all land in the first store and concurrent runs spread over as
     * many stores as there are runs at once. Counted as one more run until {@link #runCaptured}. Any
     * index of the key keeps one catalog and one classpath per store; a classpath other than the
     * corpus takes one store, as {@link #inlineKeyOf} gives it.
     */
    private ShardKey runKeyOf(CatalogInput catalog, List<ClasspathEntry> entries) {
        var first = inlineKeyOf("", catalog, entries);
        int stores = first.classpath().isEmpty() ? SHARDS_PER_CATALOG : 1;
        synchronized (runsCapturing) {
            var chosen = first;
            int least = Integer.MAX_VALUE;
            for (int index = 0; index < stores; index++) {
                var key = new ShardKey(first.catalog(), first.classpath(), index);
                int runs = runsCapturing.getOrDefault(key, 0);
                if (runs < least) {
                    chosen = key;
                    least = runs;
                }
            }
            runsCapturing.merge(chosen, 1, Integer::sum);
            return chosen;
        }
    }

    /** Counts a run {@link #runKeyOf} chose {@code key} for as done capturing. */
    private void runCaptured(ShardKey key) {
        synchronized (runsCapturing) {
            runsCapturing.merge(key, -1, (runs, done) -> runs + done == 0 ? null : runs + done);
        }
    }

    /** A class's handle on the population, to register as an extension. */
    public static Reader reader() {
        return new Reader();
    }

    /**
     * A population of its own under {@code target/fact-scenarios-}{@code name}, which no other class
     * captures into: for a test whose subject needs a document nobody has captured yet, which the
     * run's population cannot promise once the corpus has been read. The caller closes it.
     */
    static FactGraphs ownPopulation(String name) {
        return new FactGraphs(Path.of("target", "fact-scenarios-" + name));
    }

    /**
     * A handle on {@code population} rather than the run's, for a test holding a population of its
     * own; not registered as an extension, so the caller ends it with {@link Reader#closeReaders}.
     */
    static Reader readerOver(FactGraphs population) {
        var reader = new Reader();
        reader.population = population;
        return reader;
    }

    /** How many stores populations have opened in this JVM, for a module accounting for its boots. */
    public static long boots() {
        return BOOTS.get();
    }

    /**
     * How many stores this population has opened for inline graphs of {@code catalog} and
     * {@code classpath}: a count no capture under another key moves, whatever runs beside it.
     */
    long inlineBoots(CatalogInput catalog, List<ClasspathEntry> classpath) {
        var key = inlineKeyOf("", catalog, classpath);
        return bootsByKey.entrySet().stream()
            .filter(e -> e.getKey().catalog().equals(key.catalog()) && e.getKey().classpath().equals(key.classpath()))
            .mapToLong(e -> e.getValue().get())
            .sum();
    }

    private final Map<ShardKey, AtomicLong> bootsByKey = new ConcurrentHashMap<>();

    /** {@code path}'s graph, captured on first use; the schemas the capture built. */
    CapturedSchema ensure(String path) {
        var document = documents.get(path);
        if (document == null) {
            throw new IllegalArgumentException("no plain fact document has the path '" + path
                + "'; a path is a folder under facts and a name, as scenarios/field-key-row, and a"
                + " building block is pulled in by a scenario rather than read alone");
        }
        return shardOf(path, document).ensure(path, document);
    }

    private Shard shardOf(String path, CorpusDocuments.Document document) {
        return shards.computeIfAbsent(keyOf(path, document, fixture), Shard::new);
    }

    /** The store {@code path}'s graph is captured into: its catalog's and classpath's, then its name's. */
    private static ShardKey keyOf(String path, CorpusDocuments.Document document, CatalogInput fixture) {
        return new ShardKey(FactDocuments.catalogPackage(document, fixture),
            FactDocuments.classpathFixture(document), FactDocuments.sourceRoots(document),
            Math.floorMod(path.hashCode(), SHARDS_PER_CATALOG));
    }

    /**
     * {@code documents}' paths ordered so that neighbours are captured into different stores: one
     * path from each store in turn, each store's own in the order given. Concurrent cases over this
     * order start on neighbouring paths, so they capture into different stores at once rather than
     * queue on one store's lock while the others idle.
     */
    static List<String> acrossStores(Map<String, CorpusDocuments.Document> documents) {
        var fixture = CatalogInput.of(TestRunContext.of());
        var byStore = new LinkedHashMap<ShardKey, ArrayDeque<String>>();
        documents.forEach((path, document) -> byStore
            .computeIfAbsent(keyOf(path, document, fixture), key -> new ArrayDeque<>()).add(path));
        var queues = new ArrayList<>(byStore.values());
        var ordered = new ArrayList<String>(documents.size());
        while (!queues.isEmpty()) {
            for (var turn = queues.iterator(); turn.hasNext(); ) {
                var queue = turn.next();
                ordered.add(queue.poll());
                if (queue.isEmpty()) {
                    turn.remove();
                }
            }
        }
        return ordered;
    }

    /** How many times {@code path}'s graph has been captured in this population: none, then one. */
    int captures(String path) {
        return shards.values().stream().mapToInt(shard -> shard.captures(path)).sum();
    }

    /** As {@link Reader#uncapturedBeside} states. */
    Optional<String> uncapturedBeside(String path) {
        var key = keyOf(path, documents.get(path), fixture);
        return documents.entrySet().stream()
            .filter(entry -> !entry.getKey().equals(path))
            .filter(entry -> keyOf(entry.getKey(), entry.getValue(), fixture).equals(key))
            .map(Map.Entry::getKey)
            .filter(other -> captures(other) == 0)
            .sorted()
            .findFirst();
    }

    @Override
    public void close() {
        synchronized (FactGraphs.class) {
            if (shared == this) {
                shared = null;
            }
        }
        shards.values().forEach(Shard::close);
        deleteTree(stores);
    }

    /**
     * Captures {@code sdl} into an inline store for {@code catalog} and {@code classpath} that no
     * other capture holds, under a graph name of its own and the configuration {@code configuration}
     * states, and runs {@code body} over it in one read transaction through that store's own
     * select-only reader, which only the capture holding the store uses.
     */
    <T> T readInline(String stem, String sdl, CatalogInput catalog, List<ClasspathEntry> classpath,
                     SubjectConfig configuration, Function<InlineGraph, T> body) {
        var graphName = "inline-" + INLINE.incrementAndGet();
        var folder = inlineDirectory(graphName);
        if ("false".equals(System.getProperty(INLINE_PROPERTY))) {
            try (var store = FactStores.inMemory(StoreUse.ONE_CAPTURE)) {
                var schema = CapturedStore.captureInline(store.dsl(), folder, stem, graphName, sdl,
                    catalog, classpath, configuration);
                var registry = registryOf(folder, stem);
                try (var reader = store.reader(new ReadBudget.Unbounded())) {
                    return Reader.answer(reader.read(graphName, dsl -> body.apply(
                        new InlineGraph(new StoreHandle(dsl, graphName), schema, registry))));
                }
            }
        }
        return holding(inlineKeyOf(graphName, catalog, classpath), shard -> {
            var schema = shard.ensureInline(graphName, folder, stem, sdl, catalog, classpath,
                configuration, inlineDirectory(BALLAST + "-" + INLINE.incrementAndGet()));
            var registry = registryOf(folder, stem);
            return Reader.answer(shard.inlineReader().read(graphName, dsl -> body.apply(
                new InlineGraph(new StoreHandle(dsl, graphName), schema, registry))));
        });
    }

    /**
     * Lends the store an inline graph of {@code catalog} and {@code classpath} lands in, writable,
     * under a graph name of its own, and runs {@code body} over it holding the store's lock: a test
     * whose subject writes takes a store from the pool rather than opening one. The graph is kept
     * apart from the documents' as an inline graph is; the store holds other graphs, so
     * {@code body} scopes every write and read to its graph.
     */
    <T> T lend(CatalogInput catalog, List<ClasspathEntry> classpath, Function<LentGraph, T> body) {
        var graphName = "lent-" + INLINE.incrementAndGet();
        return holding(inlineKeyOf(graphName, catalog, classpath), shard -> body.apply(new LentGraph(
            shard.lend(graphName, catalog, classpath, inlineDirectory(BALLAST + "-" + INLINE.incrementAndGet())),
            graphName, inlineDirectory(graphName), shard.inlineReader())));
    }

    /**
     * Lends a store for graphs of more than one classpath, under a mixed key of its own named
     * {@code key}: what the store never otherwise holds, one classpath being one store's everywhere
     * else, for a test whose subject is graphs of several classpaths reading shared entries in one
     * store (Alf, 2026-11-30: a pool key for graphs of more than one classpath rather than a store
     * of the test's own). Each key is its own store, created on its first lend and closed with the
     * pool, so a test that orders its graphs keys the order; its ballast reads no classpath, so it
     * reads no entry ahead of them. The body names its graphs after the lent one.
     */
    <T> T lendMixed(String key, CatalogInput catalog, Function<LentGraph, T> body) {
        var graphName = "lent-" + INLINE.incrementAndGet();
        var shardKey = new ShardKey(Optional.ofNullable(catalog).map(CatalogInput::jooqPackage),
            Optional.of("mixed:" + key), 0);
        return holding(shardKey, shard -> body.apply(new LentGraph(
            shard.lend(graphName, catalog, List.of(), inlineDirectory(BALLAST + "-" + INLINE.incrementAndGet())),
            graphName, inlineDirectory(graphName), shard.inlineReader())));
    }

    private static TypeDefinitionRegistry registryOf(Path folder, String stem) {
        return SchemaLoader.load(List.of(SchemaSource.file(CapturedStore.fixtureFile(folder, stem))));
    }

    /**
     * The inline route as {@link #inline()} hands it out, for a static helper: each call captures
     * the SDL it is given into a pooled store and reads it there.
     */
    public static final class Inline {

        private final FactGraphs population;

        private Inline(FactGraphs population) {
            this.population = population;
        }

        /**
         * {@code sdl} captured as {@link Reader#readInline(String, String, CatalogInput, List,
         * Function)} captures it, under the configuration {@code configuration} states.
         */
        public <T> T read(String stem, String sdl, CatalogInput catalog,
                          List<ClasspathEntry> classpath, SubjectConfig configuration,
                          Function<InlineGraph, T> body) {
            return population.readInline(stem, sdl, catalog, classpath, configuration, body);
        }

        /** The same with no configuration stated. */
        public <T> T read(String stem, String sdl, CatalogInput catalog,
                          List<ClasspathEntry> classpath, Function<InlineGraph, T> body) {
            return read(stem, sdl, catalog, classpath, SubjectConfig.none(), body);
        }
    }

    /**
     * The store an inline graph lands in: the shard a document of the same catalog and classpath
     * would, a classpath other than the corpus keyed by its entries rather than by a fixture's name.
     */
    private ShardKey inlineKeyOf(String graphName, CatalogInput catalog, List<ClasspathEntry> entries) {
        var classpathKey = entries.equals(classpath) ? Optional.<String>empty()
            : Optional.of("inline:" + List.copyOf(entries).hashCode());
        // A classpath no document states takes one store, so each adds a single database.
        var index = classpathKey.isEmpty() ? Math.floorMod(graphName.hashCode(), SHARDS_PER_CATALOG) : 0;
        return new ShardKey(Optional.ofNullable(catalog).map(CatalogInput::jooqPackage), classpathKey, index);
    }

    /** How many stores populations in this JVM have retired because they stopped answering. */
    private static final AtomicLong RETIRED = new AtomicLong();

    /** How many stores populations in this JVM have retired, for a test of the retirement. */
    static long retired() {
        return RETIRED.get();
    }

    /**
     * Runs {@code capture} holding {@code key}'s store and, when it fails in the store, retires the
     * store if it no longer answers, so the next capture gets a fresh one rather than meeting the
     * same failure. A database H2 has shut down after running out of memory is the case: every graph
     * it held would fail every read after it. A store that refused one statement and still answers is
     * kept.
     */
    private <T> T holding(ShardKey key, Function<Shard, T> capture) {
        var shard = shards.computeIfAbsent(key, Shard::new);
        return shard.locked(() -> {
            try {
                return capture.apply(shard);
            } catch (RuntimeException | Error failure) {
                retireIfGone(key, shard, failure);
                throw failure;
            }
        });
    }

    /**
     * Runs {@code read} on a reader of {@code shard} lent to it alone, without the store's lock,
     * retiring the store as {@link #holding} does when the read fails in a store that no longer
     * answers.
     */
    private <T> T reading(ShardKey key, Shard shard, Function<StoreReader, T> read) {
        try {
            return shard.lending(read);
        } catch (RuntimeException | Error failure) {
            retireIfGone(key, shard, failure);
            throw failure;
        }
    }

    /** Retires {@code key}'s {@code shard} when {@code failure} came out of it and it no longer answers. */
    private void retireIfGone(ShardKey key, Shard shard, Throwable failure) {
        if (inTheStore(failure) && !shard.answers()) {
            if (shards.remove(key, shard)) {
                RETIRED.incrementAndGet();
            }
            try {
                shard.close();
            } catch (RuntimeException closing) {
                failure.addSuppressed(closing);
            }
        }
    }

    /** Whether {@code failure} came out of the database rather than out of the test's own code. */
    private static boolean inTheStore(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.jooq.exception.DataAccessException
                || cause instanceof java.sql.SQLException || cause instanceof VirtualMachineError) {
                return true;
            }
        }
        return false;
    }

    /**
     * Shuts down the database {@code graphName}'s inline graph is held in, as H2 does when it runs out
     * of memory, for a test of the retirement.
     */
    void shutDownStoreOf(String graphName) {
        for (var shard : shards.values()) {
            if (shard.holdsInline(graphName)) {
                shard.shutDown();
                return;
            }
        }
        throw new IllegalArgumentException("no store holds the inline graph " + graphName);
    }

    /** A fresh directory for one store's file, under this JVM's own. */
    private Path storeHome() {
        try {
            return Files.createTempDirectory(Files.createDirectories(stores), "store-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Removes the store files of test JVMs that are no longer running. */
    private static void sweepStoreHomes(Path root) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> jvms = Files.list(root)) {
            jvms.filter(dir -> {
                    var pid = dir.getFileName().toString();
                    return !pid.chars().allMatch(Character::isDigit)
                        || ProcessHandle.of(Long.parseLong(pid)).isEmpty();
                })
                .forEach(FactGraphs::deleteTree);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Where an inline graph's file is written: kept for the run, since its store outlives the test. */
    private Path inlineDirectory(String graphName) {
        return directory.resolve("inline").resolve(graphName);
    }

    /** What running a scenario found: each claim's block, and how the store disagreed with it then. */
    record Verification(String scenario, List<CorpusExpectations.Block> blocks, List<String> divergences) {

        Verification(String scenario) {
            this(scenario, new ArrayList<>(), new ArrayList<>());
        }

        /** Checks {@code claim} against the store {@code dsl} writes, as the last capture left it. */
        void check(DSLContext dsl, Scenario.Claim claim) {
            var claimed = CorpusExpectations.declaredBlocks(
                org.jooq.impl.DSL.using(org.jooq.SQLDialect.SQLITE), scenario, claim.sdl());
            blocks.addAll(claimed);
            CorpusExpectations.divergences(dsl, claimed).stream()
                .map(divergence -> "line " + claim.line() + " " + divergence)
                .forEach(divergences::add);
        }
    }

    /**
     * One store and the graphs captured into it, every write under its fair lock. A read of a graph
     * already captured takes no part in that lock: the bookkeeping is held in synchronized
     * collections, so a test reading a graph waits only while that graph is still to be captured,
     * never behind the capture of another; the read itself runs on a reader of its own, which H2
     * serves beside the writer.
     */
    private final class Shard {

        private final ShardKey key;
        private final ReentrantLock lock = new ReentrantLock(true);
        /** Booted under the lock and read without it, a reader of a booted store needing none. */
        private volatile GraphitronModelStore store;
        private Path home;
        /** Inline graphs held beside the documents', which the population's checks do not iterate. */
        private final Set<String> inlineGraphs = Collections.synchronizedSet(new LinkedHashSet<>());
        /** The documents' graphs, a graph entered only once everything about it is recorded. */
        private final Map<String, CapturedSchema> graphs = Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, Verification> verifications =
            Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, Integer> captures = Collections.synchronizedMap(new LinkedHashMap<>());

        Shard(ShardKey key) {
            this.key = key;
        }

        /** Runs {@code body} holding the store, after every thread that asked for it first. */
        <T> T locked(Supplier<T> body) {
            lock.lock();
            try {
                return body.get();
            } finally {
                lock.unlock();
            }
        }

        CapturedSchema ensure(String path, CorpusDocuments.Document document) {
            var captured = graphs.get(path);
            if (captured != null) {
                return captured;
            }
            return locked(() -> {
                var schema = graphs.get(path);
                if (schema != null) {
                    return schema;
                }
                boot();
                // The scenario run: its renders captured into this store as a build reads a folder,
                // under the configuration its own file states, and each claim checked as it arrives.
                var scenario = Scenario.load(path);
                var keyed = FactDocuments.catalogPackage(document, fixture);
                var keyedClasspath = FactDocuments.classpathFixture(document);
                var verification = new Verification(path);
                var built = new CapturedSchema[1];
                var dsl = RuleArms.observed(store.dsl());
                scenario.run(directory.resolve(path), (folder, at, first, stated) -> {
                        var texts = stated.isEmpty() ? List.<String>of() : List.of(stated);
                        var catalog = FactDocuments.StatedConfiguration.catalog(texts, fixture);
                        if (!Optional.ofNullable(catalog).map(CatalogInput::jooqPackage).equals(keyed)) {
                            throw new IllegalArgumentException(path + " changes its catalog between steps;"
                                + " a scenario keeps the catalog its first configuration names");
                        }
                        built[0] = CapturedStore.captureFolder(dsl, folder, path, catalog,
                            FactDocuments.classpath(path, keyedClasspath, stated, classpath),
                            FactDocuments.StatedConfiguration.of(texts),
                            FactDocuments.StatedConfiguration.fileAnnotations(texts), at, !first);
                    },
                    // On a reader, which sees what each capture committed: the writer's session
                    // keeps only what a capture runs, and every write a capture makes walks the
                    // writer's cached queries, so a claim's queries cached there cost every capture.
                    claim -> lending(reader -> Reader.answer(reader.readStoreWide(read -> {
                        verification.check(read, claim);
                        return Boolean.TRUE;
                    }))));
                if (built[0] == null) {
                    throw new IllegalStateException(path + " renders nothing to capture");
                }
                schema = built[0];
                verifications.put(path, verification);
                captures.merge(path, 1, Integer::sum);
                graphs.put(path, schema);
                return schema;
            });
        }

        /**
         * Captures {@code sdl} under {@code graphName}, booting the store and capturing the ballast
         * first if this is its first graph. Every inline graph has a name of its own, so nothing is
         * captured twice.
         */
        CapturedSchema ensureInline(String graphName, Path folder, String stem,
                                    String sdl, CatalogInput catalog,
                                    List<ClasspathEntry> classpath,
                                    SubjectConfig configuration, Path ballastFolder) {
            return locked(() -> {
                if (graphs.isEmpty() && inlineGraphs.isEmpty()) {
                    boot();
                    CapturedStore.captureInline(store.dsl(), ballastFolder, BALLAST, BALLAST, BALLAST_SDL,
                        catalog, classpath);
                    inlineGraphs.add(BALLAST);
                }
                var schema = CapturedStore.captureInline(store.dsl(), folder, stem, graphName, sdl,
                    catalog, classpath, configuration);
                inlineGraphs.add(graphName);
                return schema;
            });
        }

        /** Captures a whole run's {@code ctx} under {@code graph}, as {@link #ensureInline} does SDL. */
        CapturedSchema ensureRun(GraphIdentity graph, RunContext ctx, CatalogInput catalog,
                                 Path ballastFolder) {
            return locked(() -> {
                if (graphs.isEmpty() && inlineGraphs.isEmpty()) {
                    boot();
                    CapturedStore.captureInline(store.dsl(), ballastFolder, BALLAST, BALLAST, BALLAST_SDL,
                        catalog, ctx.classpathRoots());
                    inlineGraphs.add(BALLAST);
                }
                var schema = GraphitronStore.capture(store, graph, SubjectConfig.of(ctx),
                    CatalogInput.declaredOn(catalog, ctx.classpathRoots()), ctx.codegenLoader());
                inlineGraphs.add(graph.name());
                return schema;
            });
        }

        /**
         * The store, writable, with {@code graphName} held as an inline graph, booting it and
         * capturing the ballast first if this is its first graph.
         */
        DSLContext lend(String graphName, CatalogInput catalog, List<ClasspathEntry> classpath,
                        Path ballastFolder) {
            return locked(() -> {
                if (graphs.isEmpty() && inlineGraphs.isEmpty()) {
                    boot();
                    CapturedStore.captureInline(store.dsl(), ballastFolder, BALLAST, BALLAST, BALLAST_SDL,
                        catalog, classpath);
                    inlineGraphs.add(BALLAST);
                }
                inlineGraphs.add(graphName);
                return store.dsl();
            });
        }

        boolean holdsInline(String graphName) {
            return inlineGraphs.contains(graphName);
        }

        /** Whether the store still runs a statement. */
        boolean answers() {
            return locked(() -> {
                if (store == null) {
                    return true;
                }
                try {
                    store.dsl().selectOne().fetch();
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            });
        }

        void shutDown() {
            locked(() -> {
                store.dsl().execute("SHUTDOWN");
                return null;
            });
        }

        /** Opens the store on first use, on disk under a home of its own. */
        private void boot() {
            if (store != null) {
                return;
            }
            home = storeHome();
            store = FactStores.fileBacked(home, StoreUse.POPULATION);
            if (!key.sources().isEmpty()) {
                // The roots a classpath's documents read beside it, read once for the store as its
                // classpath is: java_ rows are keyed by file, and every graph here names these roots.
                FactWriters.refreshJavaSources(store.dsl(),
                    key.sources().stream().map(FactDocuments::sourceRoot).toList());
            }
            BOOTS.incrementAndGet();
            bootsByKey.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
        }

        Verification verification(String path) {
            return verifications.get(path);
        }

        int captures(String path) {
            return captures.getOrDefault(path, 0);
        }

        StoreReader reader() {
            var booted = store;
            if (booted != null) {
                return booted.reader(new ReadBudget.Unbounded());
            }
            return locked(() -> store.reader(new ReadBudget.Unbounded()));
        }

        /** An inline store's own reader, used only by the capture that has borrowed the store. */
        private StoreReader inlineReader;

        /**
         * Readers for whole runs' reads and for a document read nested inside another read of this
         * store, each lent to one read at a time, so as many are minted as such reads ever run on
         * this store at once, and each keeps its session's prepared statements.
         */
        private final Deque<StoreReader> runReaders = new ConcurrentLinkedDeque<>();
        private volatile boolean closed;

        /** Runs {@code read} on a reader no other read holds while it runs; the store is booted. */
        <T> T lending(Function<StoreReader, T> read) {
            var reader = runReaders.pollFirst();
            if (reader == null) {
                reader = reader();
            }
            try {
                return read.apply(reader);
            } finally {
                runReaders.addFirst(reader);
                // Closed while the read ran: close() may have drained the readers before this one returned.
                if (closed && runReaders.remove(reader)) {
                    reader.close();
                }
            }
        }

        StoreReader inlineReader() {
            return locked(() -> {
                if (inlineReader == null) {
                    inlineReader = reader();
                }
                return inlineReader;
            });
        }

        void close() {
            locked(() -> {
                closed = true;
                for (StoreReader reader; (reader = runReaders.pollFirst()) != null; ) {
                    reader.close();
                }
                if (inlineReader != null) {
                    inlineReader.close();
                }
                if (store != null) {
                    store.close();
                }
                if (home != null) {
                    deleteTree(home);
                }
                return null;
            });
        }
    }

    /**
     * One graph as a read sees it: the handle scoped to the graph, valid only inside the read that
     * handed it out, and the two schemas its capture built, which a generating run needs beside the
     * store and which are values a read may keep.
     */
    public record FactGraph(StoreHandle handle, CapturedSchema schema) {}

    /**
     * A document's graph held open for a whole class, as {@link Reader#view} hands it over, for a
     * consumer that is handed readers rather than run inside one read: a server answering tool calls
     * over the store, each call its own read transaction. Two select-only readers of the store the
     * document was captured into, each a connection of its own, shaped as such a consumer takes them:
     * {@code handleReader} for the single-query calls, {@code reader} for the reads assembled from
     * several queries, so neither read runs inside the other's transaction. Both close when the class
     * is done; the caller never closes them.
     */
    public record DocumentView(String graphName, StoreReader handleReader, StoreReader reader) {

        /** {@code body} over the graph's handle, in one read transaction on {@link #handleReader}. */
        public <T> T read(Function<StoreHandle, T> body) {
            return Reader.answer(handleReader.read(graphName, dsl -> body.apply(new StoreHandle(dsl, graphName))));
        }
    }

    /**
     * A store lent for writing, as {@link Reader#lend} hands it over: the store's writing
     * connection, valid only inside the lend, the graph name the test writes under, a directory
     * of its own for any file it writes, and the store's select-only reader, for a test whose
     * subject reads what it wrote through the reader a consumer holds. The reader outlives the
     * lend and is the pool's to close.
     */
    public record LentGraph(DSLContext dsl, String graphName, Path directory, StoreReader reader) {

        /**
         * Runs {@code path}'s fact document into the lent store as a further graph, named after the
         * lent one and {@code name}, as {@link CapturedStore#captureDocument} runs it, and returns the
         * graph's name: for a test whose subject is several graphs in one store keeping apart.
         */
        public String document(String path, String name, CatalogInput fixture, List<ClasspathEntry> classpath) {
            String graph = graphName + "." + name;
            CapturedStore.captureDocument(dsl, directory.resolve(name), path, graph, fixture, classpath);
            return graph;
        }
    }

    /**
     * An inline schema's graph as a read sees it: the handle scoped to the graph, valid only inside
     * the read that handed it out, what the capture built, and the registry of the one file the SDL
     * was written to, which a test comparing the written schema with a derived one reads.
     */
    public record InlineGraph(StoreHandle handle, CapturedSchema schema,
                              TypeDefinitionRegistry registry) {}

    /**
     * A whole run's graph as a read sees it: the handle scoped to the graph, valid only inside the
     * read that handed it out, and what the capture built, which the generator takes beside it.
     */
    public record RunGraph(StoreHandle handle, CapturedSchema schema) {}

    /**
     * A class's handle on the population, registered as an extension so the readers it mints close
     * when the class is done. One reader per store the class reads from, minted on first use: a
     * class's methods run one at a time, so a reader per class never makes two classes queue behind
     * each other.
     *
     * <p>Every read is one transaction ({@link StoreReader#read(String, Function)}), so an answer
     * assembled from several queries sees one state of the store, and a graph's read refuses a
     * graph whose capture is unfinished. There is no way to a handle outside one.
     *
     * <p>A read inside another read of the same store, a helper reading a document of its own from
     * within a test's read, runs on a reader the store lends it rather than the class's. The
     * class's reader is one connection already inside the outer read's transaction: a read nested
     * on it would run in the outer snapshot, which does not hold a graph its own call captured, and
     * so would see that graph empty, and its end would end the outer transaction too. The lent
     * reader is one of the store's pooled readers, minted once and kept, so a nested read costs no
     * new connection after the first and an unnested read none at all.
     */
    public static final class Reader implements BeforeAllCallback, AfterAllCallback {

        private FactGraphs population;
        private final Map<Shard, StoreReader> readers = new LinkedHashMap<>();
        /** The stores this thread is inside a read of through this class's readers. */
        private final ThreadLocal<Set<Shard>> reading = ThreadLocal.withInitial(HashSet::new);
        private final Map<String, DocumentView> views = new LinkedHashMap<>();

        private Reader() {}

        @Override
        public void beforeAll(ExtensionContext context) {
            population = FactGraphs.of(context);
        }

        @Override
        public void afterAll(ExtensionContext context) {
            closeReaders();
        }

        /** Closes the readers this handle minted, as the end of its class does. */
        synchronized void closeReaders() {
            readers.values().forEach(StoreReader::close);
            readers.clear();
            views.values().forEach(view -> {
                view.handleReader().close();
                view.reader().close();
            });
            views.clear();
        }

        /**
         * Runs {@code body} over {@code path}'s graph in one read transaction, capturing the graph
         * first if no class has yet, and returns what it produced.
         */
        public <T> T read(String path, Function<FactGraph, T> body) {
            var schema = population().ensure(path);
            var shard = population.shardOf(path, population.documents.get(path));
            Function<StoreReader, StoreAnswer<T>> read = reader -> reader.read(path, dsl -> body.apply(
                new FactGraph(new StoreHandle(dsl, path), schema)));
            var open = reading.get();
            if (!open.add(shard)) {
                return answer(shard.lending(read));
            }
            try {
                return answer(read.apply(readerOf(shard)));
            } finally {
                open.remove(shard);
            }
        }

        /**
         * {@code path}'s graph held open until the class is done, capturing it first if no class has
         * yet: for a consumer handed readers, as an MCP server is, rather than run inside one read.
         * Its readers are this view's alone, one pair per document however often a class asks, and
         * close with the class.
         */
        public synchronized DocumentView view(String path) {
            var existing = views.get(path);
            if (existing != null) {
                return existing;
            }
            var view = new DocumentView(path, storeReader(path), storeReader(path));
            views.put(path, view);
            return view;
        }

        /**
         * A select-only reader of the store {@code path}'s graph is in, capturing the graph first if
         * no class has yet; the graph's name in it is {@code path}. For a test whose subject is a
         * consumer that takes readers rather than one read, a session holding its own; the caller
         * closes it.
         */
        public StoreReader storeReader(String path) {
            population().ensure(path);
            return population.shardOf(path, population.documents.get(path)).reader();
        }

        /**
         * The folder {@code path}'s scenario was rendered into and its graph captured from, capturing
         * it first if no class has yet: where the files whose names the graph's rows carry are.
         */
        public Path folder(String path) {
            population().ensure(path);
            return population.directory.resolve(path);
        }

        /**
         * Captures {@code sdl} into an inline store for {@code catalog} and {@code classpath} that no
         * other capture holds, under a graph name of its own, and runs {@code body} over it in one
         * read transaction. The schema file is named {@code stem}{@code .graphqls}. A null
         * {@code catalog} is a run that declared no catalog.
         */
        public <T> T readInline(String stem, String sdl, CatalogInput catalog,
                                List<ClasspathEntry> classpath, Function<InlineGraph, T> body) {
            return population().readInline(stem, sdl, catalog, classpath, SubjectConfig.none(), body);
        }

        /** {@link #readInline(String, String, CatalogInput, List, Function)} with no classpath. */
        public <T> T readInline(String stem, String sdl, CatalogInput catalog,
                                Function<InlineGraph, T> body) {
            return readInline(stem, sdl, catalog, List.of(), body);
        }

        /**
         * Lends a pool store for writing, as {@link FactGraphs#lend} states: for a test whose subject
         * writes, a store that already holds other graphs rather than one of its own. A null
         * {@code catalog} is a run that declared no catalog.
         */
        public <T> T lend(CatalogInput catalog, List<ClasspathEntry> classpath, Function<LentGraph, T> body) {
            return population().lend(catalog, classpath, body);
        }

        /** A store for graphs of more than one classpath, as {@link FactGraphs#lendMixed} lends it. */
        public <T> T lendMixed(String key, CatalogInput catalog, Function<LentGraph, T> body) {
            return population().lendMixed(key, catalog, body);
        }

        /** How many times {@code path}'s graph has been captured in this run: none, then one. */
        public int captures(String path) {
            return population().captures(path);
        }

        /**
         * The first document, by path, captured into the same store as {@code path} and not captured
         * yet in this run, if any is left: for a test whose subject is a capture made while a read of
         * that store is open.
         */
        Optional<String> uncapturedBeside(String path) {
            return population().uncapturedBeside(path);
        }

        /**
         * What running {@code path}'s scenario found, capturing its graph first if no class has
         * yet: each claim's block, and how the store disagreed with it then.
         */
        Verification verification(String path) {
            var population = population();
            population.ensure(path);
            return population.shardOf(path, population.documents.get(path)).verification(path);
        }

        private FactGraphs population() {
            if (population == null) {
                throw new IllegalStateException("FactGraphs.Reader is used before its class started;"
                    + " register it with @RegisterExtension on a static field");
            }
            return population;
        }

        private synchronized StoreReader readerOf(Shard shard) {
            return readers.computeIfAbsent(shard, Shard::reader);
        }

        static <T> T answer(StoreAnswer<T> answer) {
            return switch (answer) {
                case StoreAnswer.Answered<T> answered -> answered.value();
                case StoreAnswer.OutOfBudget<T> out -> throw new IllegalStateException(
                    "an unbounded fact-graph reader ran out of budget on " + out.sql());
                case StoreAnswer.Unfinished<T> unfinished -> throw new IllegalStateException(
                    "graph " + unfinished.graphName() + " was read before its capture finished "
                        + "(last started " + unfinished.lastStarted() + ", stopped at "
                        + unfinished.stoppedAt()
                        + (unfinished.failed() ? ", failed: " + unfinished.failure() : "") + ")");
            };
        }
    }
}
