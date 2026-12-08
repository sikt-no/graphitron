package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A defect in a graph's configuration is part of the store's verdict as an entry defect is: an error
 * one stops {@code validate} and {@code generate} through {@link EntryDefectVerdict#rows}, attached to
 * the parameter it is at. The rows themselves are pinned by the configuration-defect fact documents.
 */
class ConfigurationDefectVerdictTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void anErrorInTheConfigurationIsABuildErrorAtItsParameter() {
        FACTS.read("defects/tenant-column-unmatched", graph -> {
            var rows = EntryDefectVerdict.rows(graph.handle().dsl(), graph.handle().graphName());
            assertThat(rows).filteredOn(row -> row.code().equals("TENANT_COLUMN_UNMATCHED"))
                .singleElement()
                .satisfies(row -> {
                    var error = EntryDefectVerdict.error(row);
                    assertThat(error.coordinate()).isEqualTo("<tenantColumn>");
                    assertThat(error.location()).isNull();
                    assertThat(error.message())
                        .isEqualTo(row.statement() + " (film_idd) [TENANT_COLUMN_UNMATCHED]");
                });
            return null;
        });
    }

    @Test
    void aDefectNamingSeveralThingsQuotesItsPartsInTheirOrder() {
        FACTS.read("defects/tenant-column-case-twins", graph -> {
            assertThat(EntryDefectVerdict.rows(graph.handle().dsl(), graph.handle().graphName()))
                .filteredOn(row -> row.code().equals("TENANT_COLUMN_AMBIGUOUS"))
                .singleElement()
                .extracting(EntryDefectVerdict.Row::detail)
                .isEqualTo("nodeidfixture.case_twins.Code; nodeidfixture.case_twins.code");
            return null;
        });
    }

    @Test
    void anUnknownDisabledIdsMessageListsTheIdsThatMayBeDisabled() {
        FACTS.read("defects/disabled-rule-unknown", graph -> {
            assertThat(EntryDefectVerdict.rows(graph.handle().dsl(), graph.handle().graphName()))
                .filteredOn(row -> row.code().equals("DISABLED_RULE_UNKNOWN"))
                .singleElement()
                .extracting(EntryDefectVerdict.Row::detail).asString()
                .startsWith("no-such-rule; the lint rules are ")
                .contains("field-names-camel-case", ", and the warning codes ", "NODE_METADATA_UNREADABLE");
            return null;
        });
    }
}
