package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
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
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            var f = STORE_GRAPH_CAPTURE_FAILURE;
            var row = store.dsl().selectFrom(f).where(f.GRAPH_NAME.eq(GRAPH)).fetchOne();
            assertThat(row).as("the capture the closed process left is recorded").isNotNull();
            assertThat(row.getFailedGatherer()).as("where its progress stops").isEqualTo("jooq");
            assertThat(row.getFailure()).isEqualTo(Progress.INTERRUPTED);
        }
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
        var g = STORE_GRAPH;
        dsl.insertInto(g, g.GRAPH_NAME, g.BASE_DIR, g.LAST_CAPTURED)
            .values(GRAPH, "/w/" + GRAPH, LocalDateTime.now())
            .execute();
        Progress.started(dsl, GRAPH, Progress.CAPTURE);
        Progress.started(dsl, GRAPH, "jooq");
    }
}
