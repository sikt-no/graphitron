package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.server.GraphitronTextDocumentService;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end pipeline-tier coverage of the build-trigger publish path. Drives a
 * {@code markAllForRecalculation} call against a wired {@link Workspace} +
 * {@link GraphitronTextDocumentService} pair and asserts that the captured {@link LanguageClient}
 * sees a fresh {@code publishDiagnostics} payload per touched URI, without waiting for a keystroke.
 * The bug it was written for (the listener seam absent) left the queue sitting until the next editor
 * event.
 *
 * <p>The second case pins the other half of the same cadence: between rounds, an edit publishes
 * nothing. The two together are what "diagnostics ride the capture cadence" means on the wire.
 *
 * <p>The session reads a defects document's graph, whose stored defects are what a round found, with
 * the document's own rendered file open as the buffer.
 */
class BuildTriggerPublishesDiagnosticsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PRODUCER_OUTCOME = "defects/producer-outcome";

    private static final String VALIDATOR = "graphitron-validator";

    @Test
    void aBuildPublishesDiagnosticsForOpenFiles() {
        var doc = RenderedDocument.of(FACTS, PRODUCER_OUTCOME);
        try (var access = StoreFixture.access(FACTS, PRODUCER_OUTCOME)) {
            var workspace = new Workspace();
            workspace.setStore(access);
            // Same-thread drain executor: the publish completes before the mutator returns, which
            // is the happens-before every assertion below leans on.
            var service = new GraphitronTextDocumentService(workspace, ignored -> {}, Runnable::run);
            var client = new RecordingClient();
            service.setClient(client);

            // 1. Open the file. didOpen flows through the listener, so the open file's diagnostics
            //    ship as part of the open path itself.
            workspace.didOpen(doc.uri(), 1, doc.text());
            assertThat(client.published).hasSize(1);
            assertThat(client.published.getFirst().getUri()).isEqualTo(doc.uri());

            // 2. A build signal. The listener fires from markAllForRecalculation, drains the queue
            //    and ships the open file's findings to the client without waiting for a keystroke.
            workspace.markAllForRecalculation();

            assertThat(client.published).hasSize(2);
            var afterBuild = client.published.get(1);
            assertThat(afterBuild.getUri()).isEqualTo(doc.uri());
            assertThat(afterBuild.getDiagnostics())
                .as("the graph's findings should be on the wire after the build signal")
                .anySatisfy(d -> assertThat(d.getSource()).isEqualTo(VALIDATOR));
        }
    }

    @Test
    void anEditPublishesNothing() {
        var doc = RenderedDocument.of(FACTS, PRODUCER_OUTCOME);
        try (var access = StoreFixture.access(FACTS, PRODUCER_OUTCOME)) {
            var workspace = new Workspace();
            workspace.setStore(access);
            // Same-thread drain executor: the publish completes before the mutator returns, which
            // is the happens-before every assertion below leans on.
            var service = new GraphitronTextDocumentService(workspace, ignored -> {}, Runnable::run);
            var client = new RecordingClient();
            service.setClient(client);

            workspace.didOpen(doc.uri(), 1, doc.text());
            assertThat(client.published).hasSize(1);
            List<Diagnostic> opened = client.published.getFirst().getDiagnostics();
            assertThat(opened).anySatisfy(d -> assertThat(d.getSource()).isEqualTo(VALIDATOR));

            // The author deletes the field the round refused. Nothing publishes: no capture has read
            // this text, and what the file shows until one does is what the graph last said about it.
            int line = doc.lineOf("type SinglePayload {");
            workspace.didChange(doc.uri(), 2, List.of(new TextDocumentContentChangeEvent(
                doc.edited(line, ", error: FilmFailure", ""))));

            assertThat(client.published)
                .as("an edit is not a capture, so it puts nothing on the wire")
                .hasSize(1);
        }
    }

    private static final class RecordingClient implements LanguageClient {
        final List<PublishDiagnosticsParams> published = new ArrayList<>();

        @Override public void telemetryEvent(Object object) {}
        @Override public void publishDiagnostics(PublishDiagnosticsParams diagnostics) {
            published.add(diagnostics);
        }
        @Override public void showMessage(MessageParams messageParams) {}
        @Override public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams r) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public void logMessage(MessageParams message) {}
    }
}
