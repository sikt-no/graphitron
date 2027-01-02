package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.sink.WriteTimes;
import no.sikt.graphitron.model.capture.code.ClasspathSourceCapture;
import no.sikt.graphitron.model.capture.code.CodeCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture.AssemblyReading;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.schema.EmittedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.LoadingRewrites;
import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLSourceCapture;
import no.sikt.graphitron.model.capture.document.GraphitronAstCapture;
import no.sikt.graphitron.model.capture.federation.FederationCapture;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.capture.jooq.JooqFactCapture;
import no.sikt.graphitron.model.capture.store.StoreEntries;
import no.sikt.graphitron.model.sources.Observation;
import no.sikt.graphitron.model.boot.GraphitronModelStore;
import org.jooq.DSLContext;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_POSITION;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The gatherers a run runs, against a store somebody else opened. Each reads its inputs from
 * {@code config}, except the classpath, which the build tool assembles, and the loader over it, for
 * the readings that have to run code: the jOOQ catalog and a scalar constant's coercing.
 */
public final class ModelCapture {

    private ModelCapture() {}

    /**
     * Writes what {@code graph}'s inputs now say, and hands back the two schemas the capture
     * built: the documents as written, and the post-synthesis schema the macros' rows make of them.
     *
     * <p>They are returned because they are built here and nowhere else: a run that goes on to
     * generate renders from them rather than building them again.
     *
     * @param readAt one instant per reading: every relation sweeps by it, so two readings sharing
     *     one could not tell each other's rows apart
     */
    public static CapturedSchema capture(DSLContext dsl, GraphIdentity graph, SubjectConfig config,
                                         List<ClasspathEntry> classpath, ClassLoader loader,
                                         LocalDateTime readAt) {
        return capture(dsl, graph, config, classpath, loader, readAt, null);
    }

    /**
     * {@link #capture(DSLContext, GraphIdentity, SubjectConfig, List, ClassLoader, LocalDateTime)}
     * for a run that watches its inputs.
     *
     * <p>Each gatherer commits its own work, in transactions of its own choosing, and records how
     * far it got through {@link Progress}.
     *
     * @param observation what a dev session watches and has seen move, which lets the classpath
     *                    reading leave an entry nothing moved under without looking at it; null for
     *                    a run watching nothing
     */
    public static CapturedSchema capture(DSLContext dsl, GraphIdentity graph, SubjectConfig config,
                                         List<ClasspathEntry> classpath, ClassLoader loader,
                                         LocalDateTime readAt, Observation observation) {
        return capture(dsl, graph, config, classpath, loader, readAt, observation, HeldGraphName.TAKE_OVER);
    }

    /**
     * {@link #capture(DSLContext, GraphIdentity, SubjectConfig, List, ClassLoader, LocalDateTime, Observation)}
     * for a caller that says what {@code held}, the graph's name recorded against another
     * directory, means in its store.
     *
     * @throws GraphNameHeldException if it is and the caller refuses it, before a row is written
     */
    public static CapturedSchema capture(DSLContext dsl, GraphIdentity graph, SubjectConfig config,
                                         List<ClasspathEntry> classpath, ClassLoader loader,
                                         LocalDateTime readAt, Observation observation, HeldGraphName held) {
        if (held == HeldGraphName.REFUSE) {
            refuseHeldName(dsl, graph);
        }
        // The schema is parsed before any gatherer writes, so a document that will not parse ends
        // the reading with the store still at the last complete one: only the parse problems are
        // written, and no capture is begun for a reader to find unfinished.
        var parsed = GraphQLSourceCapture.parse(graph, config);
        if (!parsed.failures().isEmpty()) {
            refuseUnparsed(dsl, graph, parsed.failures(), readAt);
        }
        // A graph the store holds no row of has nothing for a stage to prune or merge with, every
        // relation keying its rows by graph hanging a foreign key on the graph's row: its reading
        // inserts where a later one stages.
        boolean first = !Boolean.TRUE.equals(dsl.configuration().data(RuleText.ALWAYS_STAGE))
            && !dsl.fetchExists(STORE_GRAPH, STORE_GRAPH.GRAPH_NAME.eq(graph.name()));
        writeGraph(dsl, graph, readAt);
        var writing = first ? RuleText.firstReading(dsl, graph.name()) : dsl;
        Progress.started(dsl, graph.name(), Progress.CAPTURE);
        // A capture that throws records where and why before the failure goes on. What the
        // gatherers, the failing one included, committed before the throw stands; the record names
        // the gatherer, and tells a reader the graph is unfinished because it broke rather than
        // because it is under way.
        try {
            boolean configured = StoreEntries.write(writing, graph.name(), config, classpath);

            var catalogued = JooqFactCapture.capture(writing, graph.name(),
                config.jooqPackage().orElse(null), loader, classpath, observation);
            var classes = ClasspathSourceCapture.capture(writing, graph.name(), classpath, readAt,
                observation);
            CodeCapture.capture(writing, classes, loader, readAt);
            // Each stamp after the rows it vouches for: a capture stopped before this leaves the
            // entries unvouched, and the next one reads them again rather than skipping on their word.
            ClasspathSourceCapture.vouch(writing, classes);
            // The workspace modules read stale, once the classes the reading found are written.
            ClasspathSourceCapture.anchor(writing, graph.name(), readAt);

            var reading = GraphQLSourceCapture.capture(writing, graph, readAt, parsed);
            var documents = reading.documents();
            GraphQLAstCapture.capture(writing, graph, documents);
            FederationCapture.capture(writing, graph.name(), readAt);

            GraphitronAstCapture.capture(writing, graph, documents, readAt);
            // The last gatherer that transcribes one document at a time has committed.
            GraphQLSourceCapture.vouch(writing, graph.name(), documents);
            // The composition hands federation-jvm the link the anchor just settled.
            var assembled = GraphQLAssemblyCapture.capture(writing, graph, reading, readAt);
            GraphQLSourceCapture.reclaim(writing, documents);
            // The post-synthesis schema, as soon as the anchor has resolved what the macros mint.
            var schemas = schemas(dsl, graph, assembled, catalogued.warnings());
            // The store does not analyse itself, and ANALYZE commits: it runs once every gatherer has
            // committed, never inside one's transaction. A reading every gatherer vouched unchanged
            // derives the rows the store's statistics were last taken over, and H2 keeps those
            // statistics across a reopen, so it skips it.
            boolean unchanged = configured && catalogued.unchanged()
                && classes.sources().stream().allMatch(ModelCapture::unchanged)
                && documents.stream().allMatch(ModelCapture::unchanged);
            if (!unchanged) {
                analyze(dsl);
            }
            Progress.completed(dsl, graph.name(), Progress.CAPTURE);
            return schemas;
        } catch (RuntimeException | Error failure) {
            recordFailure(dsl, graph.name(), failure);
            throw failure;
        }
    }

    /**
     * Whether no row comes from {@code source} that did not last time: unchanged, or skipped, which
     * writes no row of its own on any reading.
     */
    private static boolean unchanged(ClasspathSourceCapture.ClasspathSource source) {
        return switch (source) {
            case ClasspathSourceCapture.ClasspathSource.Unchanged _,
                 ClasspathSourceCapture.ClasspathSource.Skipped _ -> true;
            case ClasspathSourceCapture.ClasspathSource.Read _ -> false;
        };
    }

    /**
     * The rows {@code ANALYZE TABLE} reads of a table, from its start in key order. H2's own default
     * reads ten times as many, and in a store holding many graphs every changed table reaches it, so
     * analysing grew with the store; a sample of this size keeps it flat and plans no worse, the key
     * leading with the graph so that any prefix sample sees the first graphs alone.
     */
    static final int ANALYZE_SAMPLE = 1_000;

    /**
     * Restates the statistics of the tables the capture changed since it last did, one
     * {@code ANALYZE TABLE} each over {@link #ANALYZE_SAMPLE} of its rows: the rest describe rows this
     * reading did not touch. A whole-store {@code ANALYZE} would re-read every graph's rows in a
     * store holding many, and would reset the partition column's declared selectivity on every table
     * still empty, which a table it skips keeps. A store built without the write listener cannot say
     * what changed, and is analysed whole.
     */
    @SuppressWarnings("unchecked")
    private static void analyze(DSLContext dsl) {
        var changed = WriteTimes.takeChanged(dsl);
        if (changed.isEmpty()) {
            dsl.execute("ANALYZE");
            return;
        }
        // In a session of the store's own where it offers one, whose statement cache an analysis
        // does not have to walk (GraphitronModelStore.ANALYZER).
        Consumer<String> apart = dsl::execute;
        dsl.execute("PRAGMA analysis_limit=" + ANALYZE_SAMPLE);
        if (!Boolean.getBoolean("graphitron.sqlite.analyzeEach")) {
            if (Boolean.getBoolean("graphitron.sqlite.analyze")) {
                dsl.execute("PRAGMA optimize=0x10002");
            }
            return;
        }
        for (var table : changed.get()) {
            apart.accept("ANALYZE \"" + table + "\"");
        }
    }

    /** Whether {@code document} is what this graph's rows were already derived from, in place. */
    private static boolean unchanged(GraphQLSourceCapture.SourceDocument document) {
        return switch (document) {
            case GraphQLSourceCapture.SourceDocument.Unchanged same -> !same.moved();
            case GraphQLSourceCapture.SourceDocument.UnchangedSpecification _ -> true;
            default -> false;
        };
    }

    /**
     * The written schema and the post-synthesis one, which is the written composition with what
     * the anchor minted applied to it.
     */
    private static CapturedSchema schemas(DSLContext dsl, GraphIdentity graph,
                                          AssemblyReading written,
                                          List<String> catalogWarnings) {
        if (!(written.composition() instanceof LoadingRewrites.Outcome.Applied composed)) {
            return new CapturedSchema(written, Optional.empty(), List.of(), catalogWarnings);
        }
        var emitted = EmittedRegistry.derive(composed.registry(), new StoreHandle(dsl, graph.name()));
        return new CapturedSchema(written, Optional.of(SchemaAssembly.of(emitted.registry())),
            emitted.narrowings(), catalogWarnings);
    }

    /**
     * Records in {@code store_graph_capture_failure} that {@code graph}'s capture failed with
     * {@code failure}, naming the gatherer that was running: the capture's position where that gatherer
     * has not finished, or the capture itself where it has or none was started. A failure to record it is added to {@code failure} rather than thrown in its place, which
     * leaves only the unfinished capture row, refused by readers as one in progress or died.
     */
    private static void recordFailure(DSLContext dsl, String graph, Throwable failure) {
        try {
            var p = STORE_GRAPH_CAPTURE_POSITION;
            var t = STORE_GRAPH_PROGRESS;
            String running = dsl.select(p.GATHERER_NAME).from(p)
                .join(t).on(t.GRAPH_NAME.eq(p.GRAPH_NAME)).and(t.GATHERER_NAME.eq(p.GATHERER_NAME))
                .where(p.GRAPH_NAME.eq(graph))
                .andNot(t.FINISHED)
                .fetchOne(p.GATHERER_NAME);
            Progress.failed(dsl, graph, running == null ? Progress.CAPTURE : running, failure);
        } catch (RuntimeException | Error recording) {
            failure.addSuppressed(recording);
        }
    }

    /**
     * Records why {@code graph}'s reading stopped at the parse and ends it. The problems are written
     * in one transaction, under the graph's row, which is entered only where the graph is new so
     * its last reading stays the one {@code store_graph} names; nothing else is written, and no
     * capture is begun.
     */
    private static void refuseUnparsed(DSLContext dsl, GraphIdentity graph,
                                       List<SchemaLoader.SyntaxFailure> failures, LocalDateTime readAt) {
        dsl.transaction(tx -> {
            var t = STORE_GRAPH;
            tx.dsl().insertInto(t, t.GRAPH_NAME, t.BASE_DIR, t.LAST_CAPTURED)
                .values(graph.name(), graph.baseDir().toString(), readAt)
                .onDuplicateKeyIgnore()
                .execute();
            GraphQLSourceCapture.writeParseProblems(tx.dsl(), graph.name(), failures, readAt);
        });
        SchemaLoader.throwIfUnparsed(failures);
    }

    private static void refuseHeldName(DSLContext dsl, GraphIdentity graph) {
        var t = STORE_GRAPH;
        String holder = dsl.select(t.BASE_DIR).from(t).where(t.GRAPH_NAME.eq(graph.name())).fetchOne(t.BASE_DIR);
        String asked = graph.baseDir().toString();
        if (holder != null && !holder.equals(asked)) {
            throw new GraphNameHeldException(graph.name(), holder, asked);
        }
    }

    /**
     * The row every relation this run writes hangs a foreign key on. Public because a fixture
     * running the gatherers itself still owes it first.
     */
    public static void writeGraph(DSLContext dsl, GraphIdentity graph, LocalDateTime readAt) {
        var t = STORE_GRAPH;
        dsl.insertInto(t, t.GRAPH_NAME, t.BASE_DIR, t.LAST_CAPTURED)
            .values(graph.name(), graph.baseDir().toString(), readAt)
            .onDuplicateKeyUpdate()
            .set(t.BASE_DIR, graph.baseDir().toString())
            .set(t.LAST_CAPTURED, readAt)
            .execute();
    }
}
