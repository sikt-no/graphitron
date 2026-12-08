package no.sikt.graphitron.model.diagnostics;

import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_SITE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the {@code diagnostic} surface holds of a captured graph: the arms a capture fills, the
 * written-entry arm and the SDL toolchain's, lose no defect and spell no file as a URI. Both hold
 * graph by graph, so each is checked per graph over the documents that reach those arms rather than
 * over the whole population. The loaders' arms, which only a dev session fills, are
 * {@link DiagnosticFactsTest}'s.
 */
class DiagnosticSurfaceTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The documents whose graphs reach the capture's arms: entry defects of a write, a claim
     * conflict, a warning the configuration suppresses, and a schema problem from the SDL toolchain.
     */
    private static final List<String> DOCUMENTS = List.of("defects/entry-defect-write-rules",
        "defects/claims-conflict", "defects/warning-disabled", "defects/base-less-extension");

    /**
     * A code the vocabulary does not declare cannot reach the surface, the arm's join being an
     * inner one. Asserted as the equality rather than by provoking an undeclared code, which the
     * DDL makes unwritable: what is worth holding is that the arm loses nothing, since an inner
     * join is also how a row would silently vanish if a code were ever added to the view without
     * being added to the vocabulary. A defect the author's lint configuration silences is left out
     * on purpose, as the build logs none, so it is set aside on both sides. The entry arm's rows are
     * the schema's; a configuration defect is on an arm of its own.
     */
    @Test
    @DisplayName("every entry defect reaches the surface, the vocabulary join dropping none")
    void theVocabularyJoinDropsNothing() {
        var e = GRAPHITRON_ENTRY_DEFECT;
        var s = GRAPHITRON_ENTRY_DEFECT_SITE;
        Set<List<?>> written = new HashSet<>();
        Set<List<?>> suppressed = new HashSet<>();
        Set<List<?>> surfaced = new HashSet<>();
        for (var document : DOCUMENTS) {
            FACTS.read(document, graph -> {
                var dsl = graph.handle().dsl();
                var name = graph.handle().graphName();
                dsl.selectDistinct(e.GRAPH_NAME, e.SOURCE_NAME, e.SOURCE_LINE, e.SOURCE_COLUMN, e.CODE)
                    .from(e).where(e.GRAPH_NAME.eq(name))
                    .forEach(r -> written.add(r.intoList()));
                dsl.select(s.GRAPH_NAME, s.SOURCE_NAME, s.SOURCE_LINE, s.SOURCE_COLUMN, s.CODE)
                    .from(s).where(s.GRAPH_NAME.eq(name), s.SUPPRESSED.isTrue())
                    .forEach(r -> suppressed.add(r.intoList()));
                dsl.select(DIAGNOSTIC.GRAPH_NAME, DIAGNOSTIC.FILE, DIAGNOSTIC.SOURCE_LINE,
                        DIAGNOSTIC.SOURCE_COLUMN, DIAGNOSTIC.DEFECT_CODE)
                    .from(DIAGNOSTIC).where(DIAGNOSTIC.GRAPH_NAME.eq(name), DIAGNOSTIC.DEFECT_CODE.isNotNull(),
                        DIAGNOSTIC.SOURCE.eq("schema"))
                    .forEach(r -> surfaced.add(r.intoList()));
                return null;
            });
        }
        assertThat(suppressed)
            .as("a suppressed defect is among them, so the set-aside below is exercised")
            .isNotEmpty();
        assertThat(written)
            .as("the documents reach the arm, so the comparison below is not between two empty sets")
            .isNotEmpty();
        written.removeAll(suppressed);
        assertThat(surfaced).as("entry defects by graph, position and code, as the surface holds them")
            .isEqualTo(written);
    }

    /**
     * The file axis is a path wherever the view projects one, which for a capture is the entry arm's
     * source name and the SDL toolchain's; the loaders' columns are asserted where they are written.
     */
    @Test
    @DisplayName("no file a capture puts on the surface is spelled as a URI")
    void noFileColumnSpellsAUri() {
        var files = new ArrayList<String>();
        for (var document : DOCUMENTS) {
            files.addAll(FACTS.read(document, graph -> graph.handle().dsl().select(DIAGNOSTIC.FILE)
                .from(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(graph.handle().graphName()), DIAGNOSTIC.FILE.isNotNull())
                .fetch(DIAGNOSTIC.FILE)));
        }
        assertThat(files)
            .as("the file axis is a path wherever it is stored or projected; a wire that names a "
                + "document by URI renders one at its own boundary")
            .isNotEmpty()
            .allSatisfy(file -> assertThat(file).doesNotStartWith("file:"));
    }
}
