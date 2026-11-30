package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.derive.StageProgress;
import no.sikt.graphitron.model.capture.FactCapture;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.sink.WriteTimes;
import no.sikt.graphitron.model.capture.sdl.SdlFactCapture;
import no.sikt.graphitron.model.capture.code.ClasspathSourceCapture;
import no.sikt.graphitron.model.capture.code.CodeCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture.AssemblyReading;
import no.sikt.graphitron.model.read.StoreHandle;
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
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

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
        return capture(dsl, graph, config, classpath, loader, readAt, null, null);
    }

    /**
     * {@link #capture(DSLContext, GraphIdentity, SubjectConfig, List, ClassLoader, LocalDateTime)}
     * reporting the derivations to {@code progress}, or to the log where it is null.
     *
     * <p>Each gatherer commits its own work, in transactions of its own choosing, and records how
     * far it got through {@link Progress}.
     *
     * @param observation what a dev session watches and has seen move, which lets the classpath
     *                    reading leave an entry nothing moved under without looking at it; null for
     *                    a run watching nothing
     */
    @SuppressWarnings("deprecation")
    public static CapturedSchema capture(DSLContext dsl, GraphIdentity graph, SubjectConfig config,
                                         List<ClasspathEntry> classpath, ClassLoader loader,
                                         LocalDateTime readAt, StageProgress progress,
                                         Observation observation) {
        refuseReusedInstant(dsl, graph.name(), readAt);
        // The schema is parsed before any gatherer writes, so a document that will not parse ends
        // the reading with the store still at the last complete one: only the parse problems are
        // written, and no capture is begun for a reader to find unfinished.
        var parsed = GraphQLSourceCapture.parse(graph, config);
        if (!parsed.failures().isEmpty()) {
            refuseUnparsed(dsl, graph, parsed.failures(), readAt);
        }
        writeGraph(dsl, graph, readAt);
        Progress.started(dsl, graph.name(), Progress.CAPTURE);
        // A capture that throws records where and why before the failure goes on. What the
        // gatherers, the failing one included, committed before the throw stands; the record names
        // the gatherer, and tells a reader the graph is unfinished because it broke rather than
        // because it is under way.
        try {
            boolean configured = StoreEntries.write(dsl, graph.name(), config, classpath, readAt);

            boolean catalogued = JooqFactCapture.capture(dsl, graph.name(),
                config.jooqPackage().orElse(null), loader, classpath, observation, readAt);
            var classes = ClasspathSourceCapture.capture(dsl, graph.name(), classpath, readAt,
                observation);
            CodeCapture.capture(dsl, classes, loader, readAt);
            // Each stamp after the rows it vouches for: a capture stopped before this leaves the
            // entries unvouched, and the next one reads them again rather than skipping on their word.
            ClasspathSourceCapture.vouch(dsl, classes);

            var reading = GraphQLSourceCapture.capture(dsl, graph, readAt, parsed);
            var documents = reading.documents();
            GraphQLAstCapture.capture(dsl, graph, documents, readAt);
            FederationCapture.capture(dsl, graph.name(), readAt);

            // The decode reads only the corpus as written, so it runs ahead of the anchor.
            SdlFactCapture.decode(dsl, graph.name(), GraphQLAssemblyCapture.corpus(documents), readAt);
            GraphitronAstCapture.capture(dsl, graph, documents, readAt);
            // The last gatherer that transcribes one document at a time has committed.
            GraphQLSourceCapture.vouch(dsl, graph.name(), documents);
            // The composition hands federation-jvm the link the anchor just settled.
            var assembled = GraphQLAssemblyCapture.capture(dsl, graph, reading, readAt);
            GraphQLSourceCapture.reclaim(dsl, documents);
            // The post-synthesis schema, as soon as the anchor has resolved what the macros mint.
            var schemas = schemas(dsl, graph, assembled);
            // The store does not analyse itself, and ANALYZE commits: it runs outside the
            // derivations, never between a step's delete and its inserts. A reading every gatherer
            // vouched unchanged derives the rows the store's statistics were last taken over, and
            // H2 keeps those statistics across a reopen, so it skips both.
            boolean unchanged = configured && catalogued
                && classes.sources().stream().allMatch(ModelCapture::unchanged)
                && documents.stream().allMatch(ModelCapture::unchanged);
            if (!unchanged) {
                analyze(dsl);
            }
            if (progress == null) {
                FactCapture.derive(dsl, graph, assembled.assembly());
            } else {
                FactCapture.derive(dsl, graph, assembled.assembly(), progress);
            }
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
    private static void analyze(DSLContext dsl) {
        var changed = WriteTimes.takeChanged(dsl);
        if (changed.isEmpty()) {
            dsl.execute("ANALYZE");
            return;
        }
        for (var table : changed.get()) {
            dsl.execute("ANALYZE TABLE \"" + table + "\" SAMPLE_SIZE " + ANALYZE_SAMPLE);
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
                                          AssemblyReading written) {
        if (!(written.composition() instanceof LoadingRewrites.Outcome.Applied composed)) {
            return new CapturedSchema(written, Optional.empty(), List.of());
        }
        var emitted = EmittedRegistry.derive(composed.registry(), new StoreHandle(dsl, graph.name()));
        return new CapturedSchema(written, Optional.of(SchemaAssembly.of(emitted.registry())),
            emitted.narrowings());
    }

    /**
     * Records in {@code store_graph_capture_failure} that {@code graph}'s capture failed with
     * {@code failure}, naming the gatherer that was running: the gatherer row this capture started
     * that is still open, the latest started where several are, or the capture itself where none
     * is. A failure to record it is added to {@code failure} rather than thrown in its place, which
     * leaves only the unfinished capture row, refused by readers as one in progress or died.
     */
    private static void recordFailure(DSLContext dsl, String graph, Throwable failure) {
        try {
            var t = STORE_GRAPH_PROGRESS;
            var started = dsl.select(t.LAST_STARTED).from(t)
                .where(t.GRAPH_NAME.eq(graph)).and(t.GATHERER_NAME.eq(Progress.CAPTURE))
                .fetchOne(t.LAST_STARTED);
            String running = started == null ? null : dsl.select(t.GATHERER_NAME).from(t)
                .where(t.GRAPH_NAME.eq(graph))
                .and(t.GATHERER_NAME.ne(Progress.CAPTURE))
                .and(t.LAST_STARTED.ge(started))
                .and(t.LAST_COMPLETED.isNull().or(t.LAST_COMPLETED.lt(t.LAST_STARTED)))
                .orderBy(t.LAST_STARTED.desc(), t.GATHERER_NAME)
                .limit(1)
                .fetchOne(t.GATHERER_NAME);
            Progress.failed(dsl, graph, running == null ? Progress.CAPTURE : running, failure);
        } catch (RuntimeException | Error recording) {
            failure.addSuppressed(recording);
        }
    }

    /**
     * Refuses a reading of {@code graph} dated no later than its last. Every relation sweeps the
     * rows a reading did not mark by their instant, so a reading sharing its last one's instant
     * takes that reading's rows for its own and keeps the ones it no longer states, and an earlier
     * one marks rows a later reading already holds as older than they are. The instant is the
     * caller's to choose, and a caller choosing one twice is a bug in that caller.
     *
     * <p>The last reading is the later of {@code store_graph.last_captured} and the newest
     * {@code touched_at} of the graph's schema problems, any stage's. A reading refused at the parse
     * writes its problems and leaves {@code last_captured} where it was, so the row alone would let
     * the next reading take the refused one's instant and keep its problems through the sweep.
     */
    private static void refuseReusedInstant(DSLContext dsl, String graph, LocalDateTime readAt) {
        var t = STORE_GRAPH;
        var p = GRAPHQL_SCHEMA_PROBLEM;
        var captured = dsl.select(t.LAST_CAPTURED).from(t).where(t.GRAPH_NAME.eq(graph))
            .fetchOne(t.LAST_CAPTURED);
        var problems = dsl.select(DSL.max(p.TOUCHED_AT)).from(p).where(p.GRAPH_NAME.eq(graph))
            .fetchOne(0, LocalDateTime.class);
        var last = captured == null ? problems
            : problems == null || !problems.isAfter(captured) ? captured : problems;
        if (last != null && !readAt.isAfter(last)) {
            throw new IllegalStateException("Graphitron generator bug (capture): graph " + graph
                + " is read at " + readAt + ", no later than its last reading at " + last
                + "; every relation sweeps by a reading's instant, so each reading takes one after the last");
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
