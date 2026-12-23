package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The occurrences stage's per-depth stop: a graph whose occurrences pass the budget is refused
 * between two depths, naming the graph, the depth and the types its growing paths run through,
 * before a further step writes rows. Read over {@code shapes/occurrence-table-less-cycle}, types with
 * no {@code @table} reaching each other densely, with the budget lowered so the test does not have to
 * write the rows the stop guards against. A store is lent because the stage writes.
 */
class OccurrenceBudgetTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String CYCLE = "shapes/occurrence-table-less-cycle";

    @Test
    @DisplayName("a graph whose occurrences pass the budget is refused at the depth that passed it")
    void aGraphPassingTheBudgetIsRefused() {
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lend(catalog, classpath, lent -> {
            var dsl = lent.dsl();
            String graph = lent.document(CYCLE, "cycle", catalog, classpath);
            var o = GRAPHITRON_OCCURRENCE;
            int whole = dsl.fetchCount(o, o.GRAPH_NAME.eq(graph));
            int deepest = dsl.select(org.jooq.impl.DSL.max(o.DEPTH)).from(o)
                .where(o.GRAPH_NAME.eq(graph)).fetchSingle().value1();
            assertThat(deepest).as("the cycle grows past its starts, so a step has rows to count")
                .isGreaterThan(1);

            // Query.start at depth 0 and A's four fields at depth 1 are five; the three fields of each
            // of B, C and D at depth 2 make fourteen, the first count past ten.
            assertThatThrownBy(() -> Occurrences.derive(dsl, graph, 10))
                .as("refused at the first depth whose step passes the budget")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(graph)
                .hasMessageContaining("passed 10 occurrences at depth 2 (14 written)")
                .hasMessageContaining("run through B, C, D.");

            Occurrences.derive(dsl, graph, whole);
            assertThat(dsl.fetchCount(o, o.GRAPH_NAME.eq(graph)))
                .as("a budget the graph's occurrences fit in writes them all").isEqualTo(whole);
            return null;
        });
    }
}
