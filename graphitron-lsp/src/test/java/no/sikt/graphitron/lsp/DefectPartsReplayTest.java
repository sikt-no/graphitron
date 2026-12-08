package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.read.SourceUri;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stored defect naming several things is one finding: the editor shows it as one diagnostic whose
 * message quotes its details joined in their order, worded as the build words it.
 */
class DefectPartsReplayTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String CODE = "ARGMAPPING_PATH_UNRESOLVED";

    @Test
    @DisplayName("a defect with two details is one diagnostic worded as the build words it")
    void aDefectWithTwoPartsIsOneDiagnostic() {
        FACTS.read("defects/outbox-defects", graph -> {
            var handle = graph.handle();
            var dsl = handle.dsl();
            var located = dsl.select(DIAGNOSTIC.FILE, DIAGNOSTIC.LSP_CODE).from(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(handle.graphName()), DIAGNOSTIC.DEFECT_CODE.eq(CODE))
                .fetchSingle();
            String source;
            try {
                source = Files.readString(Path.of(located.value1()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            var diagnostics = Diagnostics.compute(BundledVocabulary.get(), SourceUri.of(located.value1()),
                WorkspaceFileTestSupport.snapshot(source), Optional.of(handle));
            var build = EntryDefectVerdict.rows(dsl, handle.graphName()).stream()
                .filter(row -> row.code().equals(CODE))
                .findFirst().orElseThrow();
            assertThat(build.detail()).isEqualTo("nosuch; $result.nosuch");
            assertThat(diagnostics)
                .filteredOn(d -> d.getCode() != null && located.value2().equals(d.getCode().getLeft()))
                .singleElement()
                .satisfies(d -> assertThat(d.getMessage())
                    .startsWith(build.statement() + " (" + build.detail() + ")"));
            return null;
        });
    }
}
