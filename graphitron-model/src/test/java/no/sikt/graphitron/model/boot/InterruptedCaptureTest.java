package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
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
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A capture whose process ended before it finished is recorded as interrupted when the store's file
 * is next opened by a first handle, and never by a handle opened beside one already held, which
 * could have a live capture behind it.
 *
 * <p>On a store of its own: what it checks is how a store file is opened and closed.
 */
class InterruptedCaptureTest {

    private static final String GRAPH = "interrupted";

    @Test
    @DisplayName("the first handle on a file records an unfinished capture as interrupted where its progress stops")
    void theFirstHandleRecordsAnInterruptedCapture(@TempDir Path tmp) {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            leaveUnfinished(store.dsl());
        }
        assertInterruptedAt("jooq", tmp);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 60})
    @DisplayName("a second capture is recorded as interrupted where it stopped, whatever the clock did before it")
    void theClockDoesNotHideAnInterruptedCapture(long minutesBack, @TempDir Path tmp) {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            var dsl = store.dsl();
            graph(dsl);
            for (String gatherer : List.of(Progress.CAPTURE, "graphitron", "jooq")) {
                Progress.started(dsl, GRAPH, gatherer);
                Progress.completed(dsl, GRAPH, gatherer);
            }
            Progress.started(dsl, GRAPH, Progress.CAPTURE);
            Progress.started(dsl, GRAPH, "jooq");
            // The first reading completed at the instant the second started, or an hour ahead of it.
            var t = STORE_GRAPH_PROGRESS;
            var started = dsl.select(t.LAST_STARTED).from(t).where(t.GATHERER_NAME.eq("jooq"))
                .fetchSingle(t.LAST_STARTED);
            dsl.update(t).set(t.LAST_COMPLETED, started.plusMinutes(minutesBack)).execute();
        }
        assertInterruptedAt("jooq", tmp);
    }

    @Test
    @DisplayName("a capture whose gatherers all finished is recorded at the last of them")
    void aCaptureStoppedAfterItsGatherersIsRecordedAtTheLast(@TempDir Path tmp) {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            graph(store.dsl());
            Progress.started(store.dsl(), GRAPH, Progress.CAPTURE);
            for (String gatherer : List.of("jooq", "graphitron")) {
                Progress.started(store.dsl(), GRAPH, gatherer);
                Progress.completed(store.dsl(), GRAPH, gatherer);
            }
        }
        assertInterruptedAt("graphitron", tmp);
    }

    @Test
    @DisplayName("a capture that had begun no gatherer is recorded at the capture itself")
    void aCaptureThatBeganNoGathererIsRecordedAtItself(@TempDir Path tmp) {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            graph(store.dsl());
            Progress.started(store.dsl(), GRAPH, Progress.CAPTURE);
        }
        assertInterruptedAt(Progress.CAPTURE, tmp);
    }

    @Test
    @DisplayName("a handle opened beside one already held records nothing")
    void aSecondHandleRecordsNothing(@TempDir Path tmp) {
        try (var first = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            leaveUnfinished(first.dsl());
            try (var second = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
                var f = STORE_GRAPH_CAPTURE_FAILURE;
                assertThat(second.dsl().fetchCount(f, f.GRAPH_NAME.eq(GRAPH)))
                    .as("the capture may be live behind the first handle")
                    .isZero();
            }
        }
    }

    /** A capture of {@link #GRAPH} begun, its jooq gatherer begun, and neither finished. */
    private static void leaveUnfinished(DSLContext dsl) {
        graph(dsl);
        Progress.started(dsl, GRAPH, Progress.CAPTURE);
        Progress.started(dsl, GRAPH, "jooq");
    }

    private static void graph(DSLContext dsl) {
        var g = STORE_GRAPH;
        dsl.insertInto(g, g.GRAPH_NAME, g.BASE_DIR, g.LAST_CAPTURED)
            .values(GRAPH, "/w/" + GRAPH, LocalDateTime.now())
            .execute();
    }

    /** Opens the file {@code tmp} holds as a first handle and reads what it recorded. */
    private static void assertInterruptedAt(String gatherer, Path tmp) {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            var f = STORE_GRAPH_CAPTURE_FAILURE;
            var row = store.dsl().selectFrom(f).where(f.GRAPH_NAME.eq(GRAPH)).fetchOne();
            assertThat(row).as("the capture the closed process left is recorded").isNotNull();
            assertThat(row.getFailedGatherer()).as("where its progress stops").isEqualTo(gatherer);
            assertThat(row.getFailure()).isEqualTo(Progress.INTERRUPTED);
        }
    }
}
