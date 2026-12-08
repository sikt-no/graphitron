package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.rewrite.model.PolymorphicOrdering;
import no.sikt.graphitron.rewrite.model.PolymorphicOrderingField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connection over several tables pages by a cursor encoding the columns its order sorts by, so a
 * client holding a cursor the walk's fetcher handed out reads its next page from the store's only
 * where both state the one order: the same key slots and order slots, each the same column per
 * participant at the same Java type, and the same orders on them. Compared on what the cursor and
 * the seek read, the participants by type. The schema is the
 * {@code scenarios/multitable-connection-order} fact document, walked and read once for the class.
 */
@PipelineTier
class MultiTableConnectionOrderParityTest {

    private static final String DOCUMENT = "scenarios/multitable-connection-order";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final List<String> FIELDS = List.of("occupants", "occupantsByName", "occupantsChosen");

    private static GraphitronSchema walk;
    private static Map<String, RootQuery.Result> verdicts;
    private static Map<String, PolymorphicOrdering> store;

    @BeforeAll
    static void readBoth() {
        walk = TestSchemaHelper.buildSchema(Scenario.load(DOCUMENT).composed());
        verdicts = new HashMap<>();
        store = new HashMap<>();
        FACTS.read(DOCUMENT, graph -> {
            var roots = RootQuery.read(graph.handle());
            for (var name : FIELDS) {
                var result = roots.get("Query." + name);
                verdicts.put(name, result);
                if (result instanceof RootQuery.MultiTable root) {
                    var byType = new LinkedHashMap<String, ParticipantRef.TableBound>();
                    root.branches().forEach(branch -> byType.put(branch.typeName(),
                        new ParticipantRef.TableBound(branch.typeName(), branch.table(), null, List.of())));
                    store.put(name, TypeFetcherGenerator.orderingOf(root.ordered(), byType));
                }
            }
            return null;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"occupants", "occupantsByName", "occupantsChosen"})
    void theStoreStatesTheOrderTheWalksCursorEncodes(String fieldName) {
        assertThat(verdicts.get(fieldName)).as("the store's verdict on Query." + fieldName)
            .isInstanceOf(RootQuery.MultiTable.class);
        var walked = ((PolymorphicOrderingField) walk.field("Query", fieldName)).ordering().orElseThrow();
        assertThat(cursorShape(store.get(fieldName))).isEqualTo(cursorShape(walked));
    }

    /** What a cursor and its seek read of an ordering, participants named by type. */
    private static List<String> cursorShape(PolymorphicOrdering ordering) {
        var out = new java.util.ArrayList<String>();
        out.add("surface " + ordering.surface());
        ordering.key().forEach(slot -> out.add("key " + slotShape(slot)));
        ordering.slots().forEach(slot -> out.add("slot " + slotShape(slot)));
        ordering.namedOrders().forEach(order -> out.add("named " + order));
        out.add("base " + ordering.base());
        return out;
    }

    private static String slotShape(PolymorphicOrdering.Slot slot) {
        return slot.ordinal() + " " + slot.slotClass() + " " + slot.nullable() + " "
            + slot.columnByParticipant().entrySet().stream()
                .map(e -> e.getKey().typeName() + "=" + e.getValue().sqlName() + "/" + e.getValue().javaName())
                .collect(Collectors.joining(",", "[", "]"));
    }
}
