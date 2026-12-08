package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A conflicted coordinate on the {@code schema} tool's wire: the field entry carries the verdict at
 * its position with no directive list of its own, the rival claims stay under it each named by the
 * kind it claims, and the parent type carries no conflict, the relation marking the type grain by a
 * null field name. The conflict itself is the document's claim; what is tested here is its rendering.
 */
class SchemaConflictTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @SuppressWarnings("unchecked")
    void aConflictedFieldCarriesTheVerdictAndBothRivalClaims() {
        var view = FACTS.view("defects/mutation-upsert");
        var result = view.read(handle ->
            SchemaView.schemaResult(handle, view.reader(), Map.of("type", "Mutation")));
        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        var types = (List<Map<String, Object>>) ((Map<String, Object>) result.structuredContent()).get("types");
        var mutation = types.stream().filter(t -> "Mutation".equals(t.get("typeRef")))
            .findFirst().orElseThrow();
        var field = ((List<Map<String, Object>>) mutation.get("fields")).stream()
            .filter(f -> "Mutation.upsertOrService".equals(f.get("fieldRef")))
            .findFirst().orElseThrow();

        assertThat((Map<String, Object>) field.get("conflict"))
            .containsEntry("verdict", "CONFLICT")
            .containsKeys("message", "location")
            .doesNotContainKey("directives");
        assertThat((List<Map<String, Object>>) field.get("claims"))
            .extracting(claim -> claim.get("classifier"))
            .containsExactlyInAnyOrder("UPSERT", "SERVICE");
        assertThat(mutation).doesNotContainKey("conflict");
    }
}
