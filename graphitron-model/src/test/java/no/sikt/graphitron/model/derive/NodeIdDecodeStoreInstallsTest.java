package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.diagnostics.NodeIdDecodeCoordinate;
import no.sikt.graphitron.model.diagnostics.NodeIdDecodeCoordinate.Argument;
import no.sikt.graphitron.model.diagnostics.NodeIdDecodeCoordinate.InputField;
import no.sikt.graphitron.model.diagnostics.NodeIdDecodeCoordinate.Step;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the store installs a {@code @nodeId} decode for the coverage rule: every slot projection an
 * {@code argMapping} pair states at the parameter of a call whose emitter reads one, keyed at the use
 * site the census keys by. Read off {@link NodeIdDecodeCoverageFacts#read}, whose
 * {@code projectedInstalls} the coverage check folds into the walk's ledger before subtracting.
 */
class NodeIdDecodeStoreInstallsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void everyCallKindWhoseEmitterReadsAProjectionInstallsAtTheUseSite() {
        var installs = installs("scenarios/argmapping-key-column");
        assertThat(installs)
            .as("a root @routine read: the filter's Actor id, projected into pActorId")
            .contains(input("Query", "actorFilmsFiltered", "filter", "ActorFilmLeafFilter", "actorRef"));
        assertThat(installs)
            .as("a root @routine write: the Customer id, projected into pCustomerId")
            .contains(new Argument("Mutation", "rentFilmProjected", "customerId"));
        assertThat(installs)
            .as("a field's @condition: an argument's id, and an id an input object leads onto")
            .contains(new Argument("Query", "filmsByNamed", "id"),
                input("Query", "filmsByPicked", "pick", "FilmPick", "film"));
        assertThat(installs)
            .as("an argument's own @condition")
            .contains(new Argument("Query", "filmsByKeyList", "ids"));
        assertThat(installs)
            .as("an input field's own @condition, at its use under the consuming field")
            .contains(input("Query", "filmsByKeys", "filter", "FilmKeysFilter", "films"));
    }

    @Test
    void aServiceParameterInstallsWhereTheStoreStatesADecodeShape() {
        var installs = installs("defects/node-id-decode-defect-slot-verdicts");
        assertThat(installs)
            .as("one id, and a list of composite ids, each projecting a key column")
            .contains(new Argument("Query", "filmByProjection", "ref"),
                new Argument("Film", "copiesAtStores", "units"));
        assertThat(installs)
            .as("a projection into an element of another type, which the store gives no decode shape")
            .doesNotContain(new Argument("Query", "rateFilmsByProjection", "ratings"));
    }

    private static Set<NodeIdDecodeCoordinate> installs(String document) {
        return FACTS.read(document, graph -> NodeIdDecodeCoverageFacts
            .read(graph.handle().dsl(), graph.handle().graphName()).projectedInstalls());
    }

    private static InputField input(String type, String field, String argument,
                                    String container, String inputField) {
        return new InputField(type, field, argument, List.of(new Step(container, inputField)));
    }
}
