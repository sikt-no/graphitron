package no.sikt.graphitron.model;

import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.model.Tables.LINT_VIOLATION;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * One store, two graphs, and the rules staying inside the one they are about.
 *
 * <p>Worth its own case because the conversion from a writer to a view moved where the partition is
 * enforced. A statement bound the graph as a literal and ran once per graph, so a missing predicate
 * could not reach another partition. The view selects across every graph in the store and carries
 * {@code graph_name} as a column, so an arm that drops it, or a join that matches on everything but
 * it, silently mixes two consumers together.
 *
 * <p>The exclusion is where that would hurt most and show least: one consumer's
 * {@code excludedTypes} suppressing another consumer's findings is a rule going quiet, which reads
 * exactly like a schema with nothing wrong in it. What each graph holds alone is claimed by the
 * lint-input-object-name-suffix and lint-excluded-type scenarios; a document being one graph, the
 * two read into one lent store are stated here.
 */
class LintViolationScopeTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("one graph's exclusion does not silence another graph's findings")
    void theExclusionStaysInsideItsGraph() {
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lend(catalog, classpath, lent -> {
            var dsl = lent.dsl();
            // The same offending declaration in both graphs, so only the partition tells them apart;
            // only the first graph asks for the type to be left alone.
            String mine = lent.document("scenarios/lint-excluded-type", "mine", catalog, classpath);
            String theirs = lent.document("scenarios/lint-input-object-name-suffix", "theirs", catalog,
                classpath);

            // Scoped to the rule the excluded type breaks. Both graphs may break other rules on
            // types the glob does not match, so a whole-graph emptiness claim would have been
            // about the fixture rather than the scope.
            assertThat(rulesOf(dsl, mine))
                .as("the graph that excluded the type sees nothing about that type")
                .doesNotContain("input-object-name-suffix");
            assertThat(rulesOf(dsl, theirs))
                .as("the graph that excluded nothing still sees its own finding; a join matching on"
                    + " everything but the partition would have silenced this one too")
                .contains("input-object-name-suffix");
            return null;
        });
    }

    private static List<String> rulesOf(DSLContext dsl, String graph) {
        return dsl.select(LINT_VIOLATION.LINT_RULE).from(LINT_VIOLATION)
            .where(LINT_VIOLATION.GRAPH_NAME.eq(graph))
            .fetch(LINT_VIOLATION.LINT_RULE);
    }
}
