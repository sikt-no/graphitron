package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.read.SourceUri;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the editor replays a defect the store holds: a defect naming several things is one diagnostic
 * worded as the build words it, and its code links to its entry on the defects reference page. Which
 * defects a document has, and their parts, are the documents' claims; what is pinned here is the
 * translation into a diagnostic.
 */
class DefectReplayTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("a defect with two details is one diagnostic worded as the build words it")
    void aDefectWithTwoPartsIsOneDiagnostic() {
        var code = "ARGMAPPING_PATH_UNRESOLVED";
        FACTS.read("defects/outbox-defects", graph -> {
            var handle = graph.handle();
            var lspCode = handle.dsl().select(DIAGNOSTIC.LSP_CODE).from(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(handle.graphName()), DIAGNOSTIC.DEFECT_CODE.eq(code))
                .fetchSingle(DIAGNOSTIC.LSP_CODE);
            var build = EntryDefectVerdict.rows(handle.dsl(), handle.graphName()).stream()
                .filter(row -> row.code().equals(code))
                .findFirst().orElseThrow();
            assertThat(replay(graph, lspCode))
                .filteredOn(d -> d.getCode() != null && lspCode.equals(d.getCode().getLeft()))
                .singleElement()
                .satisfies(d -> assertThat(d.getMessage())
                    .startsWith(build.statement() + " (" + build.detail() + ")"));
            return null;
        });
    }

    /**
     * The defect is a deferral, a write graphitron does not generate yet, and it is an Error all the
     * same: every rejection fails the build, so the editor shows the finality the console does.
     */
    @Test
    @DisplayName("a stored defect's diagnostic is an Error linking its code to its defects reference entry")
    void defectLinksItsReferenceEntry() {
        var lspCode = "GRAPHITRON_MUTATION_UPSERT";
        var diagnostics = FACTS.read("defects/mutation-upsert", graph -> replay(graph, lspCode));
        assertThat(diagnostics)
            .filteredOn(d -> d.getCode() != null && lspCode.equals(d.getCode().getLeft()))
            .isNotEmpty()
            .allSatisfy(d -> {
                assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
                assertThat(d.getCodeDescription().getHref())
                    .isEqualTo("https://graphitron.sikt.no/manual/reference/defects.html#mutation-upsert");
            });
    }

    /** Every diagnostic the last build recorded in the file holding {@code lspCode}'s finding. */
    private static List<Diagnostic> replay(FactGraphs.FactGraph graph, String lspCode) {
        var handle = graph.handle();
        String file = handle.dsl().select(DIAGNOSTIC.FILE).from(DIAGNOSTIC)
            .where(DIAGNOSTIC.GRAPH_NAME.eq(handle.graphName()), DIAGNOSTIC.LSP_CODE.eq(lspCode))
            .limit(1)
            .fetchSingle(DIAGNOSTIC.FILE);
        String source;
        try {
            source = Files.readString(Path.of(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Diagnostics.compute(BundledVocabulary.get(FACTS), SourceUri.of(file),
            WorkspaceFileTestSupport.snapshot(source), Optional.of(handle));
    }
}
