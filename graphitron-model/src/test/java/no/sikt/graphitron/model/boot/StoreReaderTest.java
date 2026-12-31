package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.diagnostics.ReportFacts;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static no.sikt.graphitron.model.test.StoreAnswers.answered;
import static no.sikt.graphitron.model.test.SeededStore.seedGraph;
import static no.sikt.graphitron.model.test.SeededStore.seedGraphSource;
import static no.sikt.graphitron.model.test.SeededStore.seedSource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reader a store mints for a consumer that answers questions while somebody else writes: what
 * it can see, and when it can see it.
 *
 * <p>One property is about the boundary itself. One read is one snapshot, so a handler running
 * several queries cannot report a schema that never existed by seeing one commit for its first
 * query and the next for its second. It does not rest on an isolation default: the reader sets its
 * level when it is minted, and this is the case that fails if it stops.
 *
 * <p>Another is about which graph it reads: a read of one graph never runs between two gatherers'
 * commits of its capture, answering that the capture is unfinished instead.
 *
 * <p>The other two are about which connection a reader holds. It is minted onto the store's own
 * database, which for a persisted store means the file that store actually opened rather than one
 * a reader recomputed a path to and found empty. And it owns nothing but itself, so closing one
 * leaves the store and any sibling reader reading.
 *
 * <p>Rows arrive here by seeding, in transactions this class opens itself, because what a reader
 * must not see mid-round is a set of inserts rather than a document somebody parsed. That the
 * generator's own capture writes a whole graph in one such round is its property and
 * was never this class's claim.
 */
class StoreReaderTest {

    /**
     * Every case here is about which rows a reader sees, never about how long a read took, so each
     * one names its budget structurally as the absence of one. What a budget does is
     * {@link StoreBudgetTest}'s subject.
     */
    private static final ReadBudget UNBOUNDED = new ReadBudget.Unbounded();

    @Test
    void oneReadIsOneSnapshot() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "first");

            // Both queries belong to one read, with a whole round committing between them: the
            // shape of a handler that asks about a type and then about its fields.
            List<List<String>> asked = answered(reader.readStoreWide(dsl -> {
                List<String> before = graphNames(dsl);
                seedRound(store.dsl(), "second");
                return List.of(before, graphNames(dsl));
            }));

            assertThat(asked.getFirst()).containsExactly("first");
            assertThat(asked.getLast())
                .as("the second query answers from the snapshot the first one did")
                .containsExactly("first");
            assertThat(answered(reader.readStoreWide(StoreReaderTest::graphNames)))
                .as("the commit is not lost, only deferred to the next read")
                .containsExactly("first", "second");
        }
    }

    @Test
    void aPersistedStoreMintsAReaderOntoItsOwnFile(@TempDir Path tmp) {
        try (var store = FactStores.fileBacked(tmp.resolve("store-home"));
             var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "persisted");

            assertThat(store.location())
                .as("the file-backed shape, so the reader resolved a path rather than a memory name")
                .isPresent();
            assertThat(answered(reader.readStoreWide(StoreReaderTest::graphNames)))
                .containsExactly("persisted");
        }
    }

    @Test
    void closingOneReaderLeavesTheStoreAndItsSiblingsReadable() {
        try (var store = FactStores.inMemory()) {
            seedRound(store.dsl(), "shared");
            var first = store.reader(UNBOUNDED);
            var second = store.reader(UNBOUNDED);

            first.close();

            assertThat(answered(second.readStoreWide(StoreReaderTest::graphNames))).containsExactly("shared");
            assertThat(graphNames(store.dsl())).containsExactly("shared");
            second.close();
            assertThat(graphNames(store.dsl()))
                .as("a reader closing is not the database closing")
                .containsExactly("shared");
        }
    }

    @Test
    void aGraphWhoseCaptureIsUnfinishedAnswersThatWithoutRunningTheQuery() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "stopped");
            var completed = LocalDateTime.of(2026, 11, 30, 9, 0);
            var started = completed.plusMinutes(5);
            started(store.dsl(), "stopped", Progress.CAPTURE, completed.minusMinutes(1));
            // An earlier reading's row, which says nothing about where the next one stops.
            started(store.dsl(), "stopped", "federation", completed.minusSeconds(30));
            completed(store.dsl(), "stopped", Progress.CAPTURE, completed);
            started(store.dsl(), "stopped", Progress.CAPTURE, started);
            started(store.dsl(), "stopped", "jooq", started.plusSeconds(1));
            completed(store.dsl(), "stopped", "jooq", started.plusSeconds(2));
            started(store.dsl(), "stopped", "graphitron", started.plusSeconds(3));

            assertThat(refused(reader, "stopped")).isEqualTo(
                new StoreAnswer.Unfinished<>("stopped", started, completed, "graphitron", null, null));
        }
    }

    /** The clock read the same instant twice, or was set back an hour between the two readings. */
    @ParameterizedTest
    @ValueSource(longs = {0, 60})
    void aSecondCaptureIsUnfinishedWhateverTheClockDid(long minutesBack) {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "clocked");
            var completed = LocalDateTime.of(2026, 11, 30, 9, 0);
            var started = completed.minusMinutes(minutesBack);
            started(store.dsl(), "clocked", Progress.CAPTURE, completed.minusMinutes(1));
            started(store.dsl(), "clocked", "graphitron", completed.minusSeconds(30));
            completed(store.dsl(), "clocked", "graphitron", completed);
            completed(store.dsl(), "clocked", Progress.CAPTURE, completed);
            started(store.dsl(), "clocked", Progress.CAPTURE, started);
            started(store.dsl(), "clocked", "jooq", started);

            assertThat(refused(reader, "clocked")).isEqualTo(
                new StoreAnswer.Unfinished<>("clocked", started, completed, "jooq", null, null));
        }
    }

    /** The report's progress row is written by the round and not by the capture, which stopped before it. */
    @Test
    void aWithheldReportIsNotWhereTheCaptureStopped() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "withheld");
            Progress.started(store.dsl(), "withheld", Progress.CAPTURE);
            Progress.started(store.dsl(), "withheld", "jooq");
            new ReportFacts(store.dsl(), new GraphIdentity("withheld", Path.of("/w/withheld"))).withhold();

            assertThat(refused(reader, "withheld").stoppedAt()).isEqualTo("jooq");
        }
    }

    @Test
    void aCaptureThatNeverCompletedNamesTheLastGathererStarted() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "first-reading");
            var started = LocalDateTime.of(2026, 11, 30, 9, 0);
            started(store.dsl(), "first-reading", Progress.CAPTURE, started);
            started(store.dsl(), "first-reading", "graphql-ast", started.plusSeconds(1));
            completed(store.dsl(), "first-reading", "graphql-ast", started.plusSeconds(2));
            started(store.dsl(), "first-reading", "jooq", started.plusSeconds(3));
            completed(store.dsl(), "first-reading", "jooq", started.plusSeconds(4));

            assertThat(refused(reader, "first-reading"))
                .as("every gatherer finished, so the progress stops after the latest of them")
                .isEqualTo(new StoreAnswer.Unfinished<>("first-reading", started, null, "jooq", null, null));
        }
    }

    @Test
    void aFailedCaptureAnswersWhereAndWhyItFailed() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "broken");
            var completed = LocalDateTime.of(2026, 11, 30, 9, 0);
            var started = completed.plusMinutes(5);
            started(store.dsl(), "broken", Progress.CAPTURE, completed.minusMinutes(1));
            completed(store.dsl(), "broken", Progress.CAPTURE, completed);
            started(store.dsl(), "broken", Progress.CAPTURE, started);
            started(store.dsl(), "broken", "graphitron", started.plusSeconds(3));
            Progress.failed(store.dsl(), "broken", "graphitron", new IllegalStateException("no such relation"));
            var f = STORE_GRAPH_CAPTURE_FAILURE;
            var failedAt = store.dsl().select(f.FAILED_AT).from(f).fetchSingle(f.FAILED_AT);

            var answer = refused(reader, "broken");

            assertThat(answer).isEqualTo(new StoreAnswer.Unfinished<>("broken", started, completed,
                "graphitron", failedAt, "java.lang.IllegalStateException: no such relation"));
            assertThat(answer.failed()).isTrue();
        }
    }

    @Test
    void aGraphWhoseCaptureCompletedIsRead() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "whole");
            seedRound(store.dsl(), "stopped");
            Progress.started(store.dsl(), "whole", Progress.CAPTURE);
            Progress.completed(store.dsl(), "whole", Progress.CAPTURE);
            Progress.started(store.dsl(), "stopped", Progress.CAPTURE);

            assertThat(answered(reader.read("whole", StoreReaderTest::graphNames)))
                .as("another graph's unfinished capture is no concern of this graph's read")
                .containsExactly("stopped", "whole");
        }
    }

    @Test
    void aGraphNoCaptureHasRecordedIsRead() {
        try (var store = FactStores.inMemory(); var reader = store.reader(UNBOUNDED)) {
            seedRound(store.dsl(), "seeded");

            assertThat(answered(reader.read("seeded", StoreReaderTest::graphNames)))
                .containsExactly("seeded");
        }
    }

    private static List<String> graphNames(DSLContext dsl) {
        return dsl.select(STORE_GRAPH.GRAPH_NAME).from(STORE_GRAPH)
            .orderBy(STORE_GRAPH.GRAPH_NAME)
            .fetch(STORE_GRAPH.GRAPH_NAME);
    }

    /** SQL from outside is answered beside such a graph instead, since no one can tell it is about it. */
    @Test
    void sqlFromOutsideIsAnsweredNamingEveryGraphWhoseCaptureIsUnfinished() {
        try (var store = FactStores.inMemory(); var reader = store.queryReader(UNBOUNDED)) {
            for (String graph : List.of("running", "failed", "whole")) {
                seedRound(store.dsl(), graph);
                Progress.started(store.dsl(), graph, Progress.CAPTURE);
                Progress.completed(store.dsl(), graph, Progress.CAPTURE);
            }
            Progress.started(store.dsl(), "running", Progress.CAPTURE);
            Progress.started(store.dsl(), "failed", Progress.CAPTURE);
            Progress.failed(store.dsl(), "failed", "jooq", new IllegalStateException("stopped"));

            assertThat(answered(reader.query("SELECT graph_name FROM store_graph", 10)))
                .isInstanceOfSatisfying(StoreQueryReader.Rows.class, rows -> {
                    assertThat(rows.unfinishedGraphs()).containsExactly("failed", "running");
                    assertThat(rows.rows()).as("beside the rows, not in their place").hasSize(3);
                });
        }
    }

    /**
     * Several rows and one commit, which is all a reader can tell about a capture round from its
     * own side: rows that are not there, and then all of them at once.
     */
    private static void seedRound(DSLContext dsl, String graphName) {
        dsl.transaction(tx -> {
            seedGraph(tx.dsl(), graphName);
            seedSource(tx.dsl(), graphName + ".graphqls", "SCHEMA_FILE");
            seedGraphSource(tx.dsl(), graphName, graphName + ".graphqls");
        });
    }

    /** What a read of {@code graphName} is refused with, its query never having run. */
    private static StoreAnswer.Unfinished<?> refused(StoreReader reader, String graphName) {
        StoreAnswer<Object> answer = reader.read(graphName, dsl -> {
            throw new AssertionError("the query ran against a graph whose capture is unfinished");
        });
        assertThat(answer).isInstanceOf(StoreAnswer.Unfinished.class);
        return (StoreAnswer.Unfinished<?>) answer;
    }

    /** A start as {@link Progress} writes it, the clock having read {@code at}. */
    private static void started(DSLContext dsl, String graphName, String gatherer, LocalDateTime at) {
        Progress.started(dsl, graphName, gatherer);
        clock(dsl, graphName, gatherer, STORE_GRAPH_PROGRESS.LAST_STARTED, at);
    }

    /** A completion as {@link Progress} writes it, the clock having read {@code at}. */
    private static void completed(DSLContext dsl, String graphName, String gatherer, LocalDateTime at) {
        Progress.completed(dsl, graphName, gatherer);
        clock(dsl, graphName, gatherer, STORE_GRAPH_PROGRESS.LAST_COMPLETED, at);
    }

    private static void clock(DSLContext dsl, String graphName, String gatherer,
                              Field<LocalDateTime> time, LocalDateTime at) {
        var t = STORE_GRAPH_PROGRESS;
        dsl.update(t).set(time, at)
            .where(t.GRAPH_NAME.eq(graphName)).and(t.GATHERER_NAME.eq(gatherer))
            .execute();
    }
}
