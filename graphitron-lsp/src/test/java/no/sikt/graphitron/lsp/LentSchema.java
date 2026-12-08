package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.state.StoreAccess;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.FactWriters;

import java.util.List;
import java.util.function.Consumer;

/**
 * A graph of a case's own in a store the pool lends, its schema captured from one file, for a case
 * whose subject is what a build writes beside a graph (findings, validation errors) and how a session
 * reads it back. Writing is no reason for a store of one's own, so the case borrows a pool store
 * holding the store's lock, and the rows it writes are this graph's alone.
 */
record LentSchema(FactGraphs.LentGraph lent, String sourceName) {

    private static final String STEM = "schema";

    /** Runs {@code body} over {@code sdl} captured as the lent graph's one schema file. */
    static void in(FactGraphs.Reader facts, String sdl, Consumer<LentSchema> body) {
        facts.lend(null, List.of(), lent -> {
            var schema = new LentSchema(lent,
                SchemaSource.file(CapturedStore.fixtureFile(lent.directory(), STEM)).sourceName());
            schema.capture(lent.graphName(), sdl);
            body.accept(schema);
            return null;
        });
    }

    /** Captures {@code sdl} under {@code graphName} from this graph's one schema file, as a second graph sharing it. */
    void capture(String graphName, String sdl) {
        CapturedStore.captureInline(lent.dsl(), lent.directory(), STEM, graphName, sdl, null, List.of());
    }

    /** The graph's handle over the writing connection. */
    StoreHandle handle() {
        return new StoreHandle(lent.dsl(), lent.graphName());
    }

    void withValidationErrors(List<ValidationError> errors) {
        FactWriters.rejectionFacts(lent.dsl(), lent.graphName(), lent.directory()).write(errors);
    }

    void withBuildWarnings(List<BuildWarning> warnings) {
        withBuildWarnings(lent.graphName(), warnings);
    }

    void withBuildWarnings(String graphName, List<BuildWarning> warnings) {
        FactWriters.buildWarningFacts(lent.dsl(), graphName, lent.directory()).write(warnings);
    }

    /**
     * Read access as a session holds it, over the store's reader. Never closed: the reader is the
     * pool's, which closes it with the store.
     */
    StoreAccess access() {
        return new StoreAccess(lent.reader(), lent.reader(), lent.reader(), lent.graphName());
    }
}
