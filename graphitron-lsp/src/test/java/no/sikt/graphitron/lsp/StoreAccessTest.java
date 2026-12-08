package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.state.StoreAccess;
import no.sikt.graphitron.lsp.state.StoreRead;
import no.sikt.graphitron.model.read.SourceUri;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

import static no.sikt.graphitron.model.test.StoreAnswers.answered;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The session's read boundary: which graph answers for a document, and what happens when none does.
 *
 * <p>The interesting case is the file two modules both read. The store refuses to pick, because at
 * that layer both memberships are true; the session picks, because it knows which project the editor
 * has open. These cases pin that the choice is made on that knowledge and not on row order, and that
 * a session with no claim on a document says nothing rather than guessing.
 *
 * <p>A file one graph read is the census document's; a file two graphs read is captured twice into a
 * store the pool lends, since no document's graph shares its file with another.
 */
class StoreAccessTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String SDL = "type Query { films: Int }\n";

    /** The schema file's name in the lent graph's directory, which both graphs read. */
    private static final String STEM = "schema";

    @Test
    void aDocumentOneGraphReadResolvesToThatGraph() {
        try (var access = StoreFixture.access(FACTS, StoreFixture.CENSUS)) {
            assertThat(graphAnswering(access, censusSourceName())).contains(StoreFixture.CENSUS);
        }
    }

    @Test
    void aDocumentTwoGraphsReadResolvesToTheSessionsOwn() {
        withASharedFile((lent, sourceName) -> {
            String sibling = siblingOf(lent);
            // Both graphs read this file, so both rows are true and neither is the answer on its own.
            // The session was started for the sibling, which is what settles it.
            assertThat(graphAnswering(access(lent, sibling), sourceName)).contains(sibling);
        });
    }

    @Test
    void aDocumentOnlyOtherGraphsReadAnswersAbsent() {
        withASharedFile((lent, sourceName) -> {
            // The file belongs to two modules, neither of them this session's. Reporting either one's
            // classification would be answering a question nobody asked.
            assertThat(graphAnswering(access(lent, lent.graphName() + ".a-third-module"), sourceName))
                .isEmpty();
        });
    }

    @Test
    void aDocumentNoGraphHasReadAnswersAbsent() {
        try (var access = StoreFixture.access(FACTS, StoreFixture.CENSUS)) {
            String unread = FACTS.folder(StoreFixture.CENSUS)
                .resolve("written-since-the-last-capture.graphqls").toString();

            assertThat(graphAnswering(access, unread)).isEmpty();
        }
    }

    @Test
    void anEditorUriAndACapturedRowMeetOnOneSpelling() {
        // The trip an LSP request makes: the store's source name is rendered as the URI a client
        // sends, and has to come back as the same string or every lookup misses silently.
        String sourceName = censusSourceName();
        String uri = SourceUri.of(sourceName);

        assertThat(StoreAccess.sourceNameOf(uri)).contains(sourceName);
    }

    @Test
    void aUriNamingNoLocalFileHasNoSourceName() {
        assertThat(StoreAccess.sourceNameOf("untitled:Untitled-1")).isEmpty();
        assertThat(StoreAccess.sourceNameOf("https://example.com/schema.graphqls")).isEmpty();
        assertThat(StoreAccess.sourceNameOf(null)).isEmpty();
    }

    /** The graph whose handle {@code access} hands an answer, or empty when it hands none. */
    private static Optional<String> graphAnswering(StoreAccess access, String sourceName) {
        return answered(access.answering(StoreRead.HOVER, sourceName,
            handle -> handle.map(StoreHandle::graphName)));
    }

    /** A schema file of the census document's graph, as the store's {@code source_name} spells it. */
    private static String censusSourceName() {
        return StoreFixture.documentFiles(FACTS, StoreFixture.CENSUS).getFirst().toString();
    }

    /**
     * Runs {@code body} over a store the pool lends in which the lent graph and its sibling both
     * read one schema file, handing it the file's source name.
     */
    private static void withASharedFile(BiConsumer<FactGraphs.LentGraph, String> body) {
        FACTS.lend(null, List.of(), lent -> {
            for (String graph : List.of(lent.graphName(), siblingOf(lent))) {
                CapturedStore.captureInline(lent.dsl(), lent.directory(), STEM, graph, SDL, null,
                    List.of());
            }
            body.accept(lent,
                SchemaSource.file(CapturedStore.fixtureFile(lent.directory(), STEM)).sourceName());
            return null;
        });
    }

    private static String siblingOf(FactGraphs.LentGraph lent) {
        return lent.graphName() + ".sibling";
    }

    /**
     * A session's access to the lent store, started for {@code graphName}. Never closed: the reader
     * is the pool's, which closes it with the store.
     */
    private static StoreAccess access(FactGraphs.LentGraph lent, String graphName) {
        return new StoreAccess(lent.reader(), lent.reader(), lent.reader(), graphName);
    }
}
