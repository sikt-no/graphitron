package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.assertj.core.groups.Tuple;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Nodes and their key columns are a graph's own, which is the one thing a fact document cannot
 * state, a document being one graph. Three graphs share a store here: two read the fixture
 * catalog and bind the same table, one inferring its key from the published metadata
 * ({@code node-key-published}) and one pinning another column ({@code node-key-pinned}), and the
 * third is the pinned document again read against no catalog at all, binding a table the store
 * holds only for the others. The documents claim each graph's own rows; what is asked here is only
 * that the graphs keep them apart.
 */
class NodeGraphScopeTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** What each graph holds, read inside the one lend that captured the three. */
    private record Answers(List<Tuple> inferredKeys, List<Tuple> pinnedKeys, List<String> inferredNodes,
                           List<String> uncataloguedNodes, List<Tuple> uncataloguedKeys) {}

    private static Answers answers;

    @BeforeAll
    static void threeGraphs() {
        var jooq = CatalogInput.of(TestRunContext.of());
        // No classpath: nothing these graphs ask is read off one, and the capture is cheaper without.
        var classpath = List.<ClasspathEntry>of();
        answers = FACTS.lend(jooq, classpath, lent -> {
            String inferred = lent.document("scenarios/node-key-published", "inferred", jooq, classpath);
            String pinned = lent.document("scenarios/node-key-pinned", "pinned", jooq, classpath);
            // A null fixture is a run that declared no catalog, the document naming none of its own.
            String uncatalogued = lent.document("scenarios/node-key-pinned", "uncatalogued", null, classpath);
            var dsl = lent.dsl();
            return new Answers(keys(dsl, inferred), keys(dsl, pinned), nodes(dsl, inferred),
                nodes(dsl, uncatalogued), keys(dsl, uncatalogued));
        });
    }

    @Test
    void aSiblingGraphsPinnedListDoesNotAnswerHere() {
        assertThat(answers.inferredKeys())
            .as("this graph keeps its own tier rather than borrowing the sibling's pinned list")
            .contains(tuple("code", "JOOQ_METADATA"))
            .allSatisfy(key -> assertThat(key.toList().get(1)).isEqualTo("JOOQ_METADATA"));
        assertThat(answers.pinnedKeys())
            .contains(tuple("code", "SDL_PINNED"))
            .allSatisfy(key -> assertThat(key.toList().get(1)).isEqualTo("SDL_PINNED"));
    }

    @Test
    void aTableInACatalogThisGraphDidNotReadMakesNoNode() {
        assertThat(answers.inferredNodes()).contains("Keyed");
        assertThat(answers.uncataloguedNodes())
            .as("the store holds the table, for the other graphs; this one never read it")
            .isEmpty();
        assertThat(answers.uncataloguedKeys()).isEmpty();
    }

    private static List<String> nodes(DSLContext dsl, String graph) {
        return dsl.select(GRAPHITRON_NODE.TYPE_NAME).from(GRAPHITRON_NODE)
            .where(GRAPHITRON_NODE.GRAPH_NAME.eq(graph))
            .orderBy(GRAPHITRON_NODE.TYPE_NAME)
            .fetch(GRAPHITRON_NODE.TYPE_NAME);
    }

    private static List<Tuple> keys(DSLContext dsl, String graph) {
        var k = GRAPHITRON_NODE_KEYCOLUMN;
        return dsl.select(k.COLUMN_NAME, k.COLUMN_ORIGIN).from(k)
            .where(k.GRAPH_NAME.eq(graph))
            .orderBy(k.TYPE_NAME, k.POSITION)
            .fetch(r -> tuple(r.value1(), r.value2()));
    }
}
