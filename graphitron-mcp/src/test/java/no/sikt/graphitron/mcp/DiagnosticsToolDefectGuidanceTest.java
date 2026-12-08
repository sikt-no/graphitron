package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.reference.DefectReferencePage;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stored defect's diagnostics entry carries its code, a link to its entry on the defects
 * reference page and the fix guidance the store holds for it, the text the page shows.
 */
class DiagnosticsToolDefectGuidanceTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> diagnostics(String document, String coordinate) {
        return FACTS.read(document, graph -> {
            var result = DiagnosticsTool.diagnosticsResult(graph.handle(), Map.of("coordinate", coordinate));
            return (List<Map<String, Object>>) ((Map<String, Object>) result.structuredContent()).get("diagnostics");
        });
    }

    @Test
    @DisplayName("a non-deferral defect carries its code, its link and its guidance too")
    void everyDefectCarriesGuidance() {
        var conflict = diagnostics("defects/mutation-upsert", "Mutation.upsertOrService").stream()
            .filter(e -> "CLAIMS_CONFLICT".equals(e.get("defectCode")))
            .findFirst().orElseThrow();
        assertThat(conflict.get("reference")).isEqualTo(DefectReferencePage.link("CLAIMS_CONFLICT"));
        assertThat((String) conflict.get("guidance")).isNotBlank();
        assertThat(conflict).containsKey("guidanceReviewed");
    }
}
