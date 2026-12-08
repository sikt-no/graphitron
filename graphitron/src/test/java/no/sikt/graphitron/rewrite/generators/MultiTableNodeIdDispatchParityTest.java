package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.emit.NodeIdHelperNames;
import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.NodeIdArgDispatch;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A root over several tables whose node-id argument its participants decode as different node types
 * guards the id before any branch reads, by the decoders the guard tries in turn: the store states the
 * argument, whether it takes a list, and each participant's decoder as the walk does, so the guard the
 * fetcher emits is the walk's. The schema is the {@code scenarios/multitable-node-id-dispatch} fact
 * document, walked and read once for the class.
 */
@PipelineTier
class MultiTableNodeIdDispatchParityTest {

    private static final String DOCUMENT = "scenarios/multitable-node-id-dispatch";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final List<String> FIELDS = List.of("occupant", "occupants", "occupantsPage", "occupantsAt");

    private static Map<String, List<List<String>>> walk;
    private static Map<String, RootQuery.Result> store;

    @BeforeAll
    static void readBoth() {
        var schema = TestSchemaHelper.buildSchema(Scenario.load(DOCUMENT).composed());
        walk = FIELDS.stream().collect(Collectors.toMap(name -> name,
            name -> ((QueryField.QueryUnionField) schema.field("Query", name)).nodeIdArgDispatches().stream()
                .map(MultiTableNodeIdDispatchParityTest::walkShape).toList()));
        store = FACTS.read(DOCUMENT, graph -> {
            var roots = RootQuery.read(graph.handle());
            var byField = new HashMap<String, RootQuery.Result>();
            FIELDS.forEach(name -> byField.put(name, roots.get("Query." + name)));
            return byField;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"occupant", "occupants", "occupantsPage", "occupantsAt"})
    void theStoreStatesTheDispatchTheWalksGuardReads(String fieldName) {
        var result = store.get(fieldName);
        assertThat(result).as("the store's verdict on Query." + fieldName).isInstanceOf(RootQuery.MultiTable.class);
        assertThat(((RootQuery.MultiTable) result).dispatches().stream()
            .map(MultiTableNodeIdDispatchParityTest::storeShape).toList()).isEqualTo(walk.get(fieldName));
    }

    private static List<String> walkShape(NodeIdArgDispatch dispatch) {
        var out = new ArrayList<String>();
        out.add(dispatch.argName() + " list=" + dispatch.list());
        dispatch.decodeByParticipant().forEach((participant, decode) -> out.add(participant + " "
            + decode.methodName() + " " + decode.typeId() + " " + decode.table().tableName() + " "
            + decode.outputColumnShape().stream().map(ColumnRef::sqlName).toList()));
        return out;
    }

    private static List<String> storeShape(RootQuery.Dispatch dispatch) {
        var out = new ArrayList<String>();
        out.add(dispatch.argument() + " list=" + dispatch.list());
        dispatch.byParticipant().forEach((participant, decode) -> out.add(participant + " "
            + NodeIdHelperNames.decode(decode.nodeType()) + " " + decode.typeId() + " " + decode.table().tableName()
            + " " + decode.keyColumns().stream().map(ColumnRef::sqlName).toList()));
        return out;
    }
}
