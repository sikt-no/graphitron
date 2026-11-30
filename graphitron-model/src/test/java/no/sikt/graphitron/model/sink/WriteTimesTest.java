package no.sikt.graphitron.model.sink;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.TestRunContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_READ;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE_STAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A finished capture replaces the graph's timing rows whole, so a graph read again and again keeps
 * its latest capture's rows alone. What holds of any one capture's timings, which gatherer a write is
 * timed under, how a read is recorded and that the slowest statements are the latest capture's,
 * {@code CapturedGraphInvariantsTest} holds of every fact document's graph.
 *
 * <p>On a store of the test's own: a capture is timed by the wall clock rather than the scenario
 * clock, so which capture a graph's rows came from is no row a document can claim. The stepped
 * scenario is read here in its three readings, one after another, as its claims see them.
 */
class WriteTimesTest {

    @TempDir
    Path tmp;

    private static final String GRAPH = "write-times";

    @Test
    @DisplayName("a graph read three times keeps the latest capture's rows alone")
    void theLatestCaptureReplacesTheRows() {
        try (var store = CapturedStore.ownStoreOfDocument(tmp, "scenarios/minted-element-sweep", GRAPH,
                CatalogInput.of(TestRunContext.of()), List.<ClasspathEntry>of())) {
            var dsl = store.dsl();
            var p = STORE_GRAPH_PROGRESS;
            var latest = dsl.select(p.LAST_STARTED).from(p)
                .where(p.GRAPH_NAME.eq(GRAPH), p.GATHERER_NAME.eq(Progress.CAPTURE))
                .fetchSingle(p.LAST_STARTED);
            var w = STORE_GRAPH_WRITE;
            var s = STORE_GRAPH_WRITE_STAGE;
            var r = STORE_GRAPH_READ;
            assertThat(dsl.selectDistinct(w.CAPTURED_AT).from(w).where(w.GRAPH_NAME.eq(GRAPH)).fetch(w.CAPTURED_AT))
                .as("the writes of the third reading alone").containsExactly(latest);
            assertThat(dsl.selectDistinct(s.CAPTURED_AT).from(s).where(s.GRAPH_NAME.eq(GRAPH)).fetch(s.CAPTURED_AT))
                .as("the stage writes of the third reading alone").containsExactly(latest);
            assertThat(dsl.selectDistinct(r.CAPTURED_AT).from(r).where(r.GRAPH_NAME.eq(GRAPH)).fetch(r.CAPTURED_AT))
                .as("the reads of the third reading alone, if it read anything for a millisecond")
                .allMatch(latest::equals);
        }
    }
}
