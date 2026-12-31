package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.LocalDateTime;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code status} says while its graph's capture is unfinished: the server is live, and the
 * capture's progress stands where the lifecycle axes would, read through the reader a dev session
 * serves tools from. The store is lent from the pool, the one the fixture catalog's documents are
 * captured into, so the case boots no store of its own; the capture is left unfinished the way a
 * capture does it, by {@link Progress} starting it again after it once completed.
 */
class StatusUnfinishedCaptureTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("status answers with the unfinished capture's graph, start, gatherer, and where and why it failed")
    @SuppressWarnings("unchecked")
    void statusNamesTheUnfinishedCapture() {
        FACTS.lend(CatalogInput.of(TestRunContext.of()), ClasspathCorpus.entries(), lent -> {
            var dsl = lent.dsl();
            String graphName = lent.graphName();
            dsl.insertInto(STORE_GRAPH)
                .set(STORE_GRAPH.GRAPH_NAME, graphName)
                .set(STORE_GRAPH.BASE_DIR, lent.directory().toString())
                .set(STORE_GRAPH.LAST_CAPTURED, LocalDateTime.now())
                .execute();
            Progress.started(dsl, graphName, Progress.CAPTURE);
            Progress.completed(dsl, graphName, Progress.CAPTURE);
            Progress.started(dsl, graphName, Progress.CAPTURE);
            Progress.started(dsl, graphName, "jooq");
            var p = STORE_GRAPH_PROGRESS;
            // The first capture completed at the instant this one started, as a coarse clock reads it.
            dsl.update(p).set(p.LAST_COMPLETED, p.LAST_STARTED)
                .where(p.GRAPH_NAME.eq(graphName)).and(p.GATHERER_NAME.eq(Progress.CAPTURE))
                .execute();
            LocalDateTime lastStarted = dsl.select(p.LAST_STARTED).from(p)
                .where(p.GRAPH_NAME.eq(graphName)).and(p.GATHERER_NAME.eq(Progress.CAPTURE))
                .fetchOne(p.LAST_STARTED);

            var result = GraphitronMcpServer.statusCall(
                GraphitronMcpServer.Handles.reading(lent.reader(), graphName), false);

            assertThat(result.isError())
                .as("a capture under way is what status is for, not an error")
                .isNotEqualTo(Boolean.TRUE);
            var fields = (Map<String, Object>) result.structuredContent();
            assertThat(fields).containsEntry("toolsReady", true);
            var capture = (Map<String, Object>) fields.get("capture");
            assertThat(capture)
                .containsEntry("graph", graphName)
                .containsEntry("lastStarted", lastStarted.toString())
                .containsEntry("stoppedAt", "jooq")
                .containsEntry("failed", false)
                .containsKey("lastCompleted");

            Progress.failed(dsl, graphName, "jooq", new IllegalStateException("the catalog broke"));
            var failed = GraphitronMcpServer.statusCall(
                GraphitronMcpServer.Handles.reading(lent.reader(), graphName), false);

            var failedCapture = (Map<String, Object>)
                ((Map<String, Object>) failed.structuredContent()).get("capture");
            assertThat(failedCapture)
                .containsEntry("failed", true)
                .containsEntry("stoppedAt", "jooq")
                .containsEntry("failure", "java.lang.IllegalStateException: the catalog broke")
                .containsKey("lastFailed");
            assertThat(failed.content().toString())
                .contains("graph " + graphName + "'s last capture failed at jooq");
            return null;
        });
    }
}
