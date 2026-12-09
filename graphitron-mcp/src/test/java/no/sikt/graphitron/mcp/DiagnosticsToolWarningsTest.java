package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code diagnostics} tool's two warning arms and its summary line, over the standard
 * {@link DiagnosticsVolume}: a lint finding carries its rule's id onto the wire, a rule-less
 * advisory carries none, and the first line states the unpaged total, which the ambient
 * instructions promise an agent so it need not count the page.
 */
class DiagnosticsToolWarningsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aLintFindingCarriesItsRuleId() {
        DiagnosticsVolume.standard(FACTS, handle -> assertThat(entries(
                DiagnosticsTool.diagnosticsResult(handle, Map.of())))
            .anySatisfy(d -> assertThat(d)
                .containsEntry("severity", "warning")
                .containsEntry("lintRule", "redundant-record-directive")));
    }

    @Test
    void aRuleLessAdvisoryIsAWarningWithoutALintRule() {
        DiagnosticsVolume.standard(FACTS, handle -> assertThat(entries(
                DiagnosticsTool.diagnosticsResult(handle, Map.of())))
            .filteredOn(d -> !d.containsKey("lintRule"))
            .filteredOn(d -> "warning".equals(d.get("severity")))
            .singleElement()
            .satisfies(d -> assertThat(d).containsEntry("source", "schema")));
    }

    @Test
    void theFirstLineCarriesTheUnpagedTotal() {
        DiagnosticsVolume.standard(FACTS, handle -> {
            int total = entries(DiagnosticsTool.diagnosticsResult(handle, Map.of("limit", 1_000))).size();
            assertThat(total)
                .as("more than one entry, or a limit=1 call cannot tell the total from the page size")
                .isGreaterThan(1);
            var firstPage = DiagnosticsTool.diagnosticsResult(handle, Map.of("limit", 1));
            assertThat(entries(firstPage)).hasSize(1);
            assertThat(((McpSchema.TextContent) firstPage.content().getFirst()).text())
                .startsWith("diagnostics: " + total + " ");
        });
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(McpSchema.CallToolResult result) {
        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        return (List<Map<String, Object>>) ((Map<String, Object>) result.structuredContent()).get("diagnostics");
    }
}
