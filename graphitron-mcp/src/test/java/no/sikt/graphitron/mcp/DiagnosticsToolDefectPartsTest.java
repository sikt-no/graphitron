package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stored defect naming several things is one finding: its diagnostics entry is one, and its message
 * quotes the defect's details joined in their order, worded as the build words it.
 */
class DiagnosticsToolDefectPartsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The document's entries of {@code code}, and the build's row for the same defect. */
    @SuppressWarnings("unchecked")
    private static Map.Entry<List<Map<String, Object>>, EntryDefectVerdict.Row> read(String document,
                                                                                    String code) {
        return FACTS.read(document, graph -> {
            var result = DiagnosticsTool.diagnosticsResult(graph.handle(), Map.of());
            var entries = ((List<Map<String, Object>>) ((Map<String, Object>) result.structuredContent())
                .get("diagnostics")).stream()
                .filter(e -> code.equals(e.get("defectCode")))
                .toList();
            var build = EntryDefectVerdict.rows(graph.handle().dsl(), graph.handle().graphName()).stream()
                .filter(row -> row.code().equals(code))
                .findFirst().orElseThrow();
            return Map.entry(entries, build);
        });
    }

    @Test
    @DisplayName("an argMapping string's defect with two refused entries is one entry quoting both")
    void anEntryDefectWithTwoPartsIsOneEntry() {
        var read = read("defects/outbox-defects", "ARGMAPPING_PATH_UNRESOLVED");
        assertThat(read.getValue().detail()).isEqualTo("nosuch; $result.nosuch");
        assertThat(read.getKey()).singleElement()
            .satisfies(e -> assertThat((String) e.get("message"))
                .startsWith(read.getValue().statement() + " (" + read.getValue().detail() + ")"));
    }

    @Test
    @DisplayName("a configuration defect with two parts is one entry quoting both, as the build does")
    void aConfigurationDefectWithTwoPartsIsOneEntry() {
        var read = read("defects/tenant-column-case-twins", "TENANT_COLUMN_AMBIGUOUS");
        assertThat(read.getKey()).singleElement()
            .satisfies(e -> assertThat(e.get("message")).isEqualTo("<tenantColumn>: "
                + read.getValue().statement() + " (nodeidfixture.case_twins.Code; nodeidfixture.case_twins.code)"));
    }

    @Test
    @DisplayName("an unknown disabled id's entry lists the ids that may be disabled, as the build does")
    void anUnknownDisabledIdListsTheAlternatives() {
        var read = read("defects/disabled-rule-unknown", "DISABLED_RULE_UNKNOWN");
        assertThat(read.getKey()).singleElement()
            .satisfies(e -> assertThat(e.get("message")).isEqualTo("<lint><disabledRules>: "
                + read.getValue().statement() + " (" + read.getValue().detail() + ")"));
        assertThat(read.getValue().detail()).startsWith("no-such-rule; the lint rules are ");
    }
}
