package no.sikt.graphitron.rewrite.compile;

import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Set;

import static no.sikt.graphitron.common.configuration.TestConfiguration.testContext;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The roots the store states over several tables or as a node fetcher, in the dev loop's recompile
 * graph projected from a store-backed plan: an edit to what a root's fetcher calls recompiles that
 * fetcher, a participant's projection class and the condition class its branches call for a union or
 * interface root, the node dispatch unit for a node root, and an edit to a class the fetcher does not
 * call does not. The schema is the {@code scenarios/multitable-node-roots} fact document.
 */
@PipelineTier
class StoreRootRecompileTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final GeneratedUnits UNITS = new GeneratedUnits(testContext().outputPackage());

    private static CompileDependencyGraph graph;

    @BeforeAll
    static void projectGraph() {
        graph = TestSchemaHelper.documentCompileGraph(FACTS, "scenarios/multitable-node-roots").graph();
    }

    /** What an edit to {@code edited}'s signature recompiles. */
    private static Set<String> recompiledBy(String edited) {
        return RecompileSet.compute(graph, Set.of(edited), Set.of(edited));
    }

    private static final String QUERY_FETCHERS = UNITS.fetchers("Query").fqcn();

    @Test
    void anEditToAParticipantsProjectionRecompilesTheUnionAndInterfaceRoots() {
        assertThat(recompiledBy(UNITS.typeClass("Customer").fqcn())).contains(QUERY_FETCHERS);
        assertThat(recompiledBy(UNITS.typeClass("Staff").fqcn())).contains(QUERY_FETCHERS);
    }

    @Test
    void anEditToTheConditionClassABranchCallsRecompilesTheUnionRoot() {
        assertThat(recompiledBy(UNITS.conditions("Query").fqcn())).contains(QUERY_FETCHERS);
    }

    @Test
    void anEditToTheNodeDispatchRecompilesTheNodeRoot() {
        assertThat(recompiledBy(UNITS.queryNodeFetcher().fqcn())).contains(QUERY_FETCHERS);
    }

    @Test
    void anEditToAServedNodesProjectionRecompilesTheNodeDispatchUnit() {
        // The node lookup's row carries the nodes served by id, read off the store, so its edges to
        // their projection classes are its own and not the entity dispatch's.
        assertThat(recompiledBy(UNITS.typeClass("Customer").fqcn())).contains(UNITS.queryNodeFetcher().fqcn());
        assertThat(recompiledBy(UNITS.typeClass("Staff").fqcn())).contains(UNITS.queryNodeFetcher().fqcn());
    }

    @Test
    void anEditToAClassTheFetcherDoesNotCallLeavesItAlone() {
        assertThat(recompiledBy(UNITS.rootUnit("Graphitron").fqcn())).doesNotContain(QUERY_FETCHERS);
    }
}
