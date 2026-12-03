package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The schema's reach bounds the {@code @nodeId} decode census and the {@code @referenceFor}
 * argument arm: a field on a type nothing leads to gets no fetcher, so nothing is decoded there and
 * neither check reports on it. Asked of {@code defects/node-id-unreached-owner}, whose unreached
 * node type carries the same two instructions as the reached root beside it.
 */
class UnreachedOwnerDetectionsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String DOCUMENT = "defects/node-id-unreached-owner";

    @Test
    void theCensusHoldsTheReachedInstructionAndNotTheUnreachedOne() {
        var owners = FACTS.read(DOCUMENT, graph -> NodeIdDecodeCoverageFacts
            .read(graph.handle().dsl(), graph.handle().graphName()).census().stream()
            .map(instruction -> instruction.coordinate().errorCoordinate())
            .toList());
        assertThat(owners)
            .as("the reached root's instruction")
            .contains("Query.films");
        assertThat(owners)
            .as("an instruction on the type the schema does not reach")
            .noneMatch(coordinate -> coordinate.startsWith("Language."));
    }

    @Test
    void theArgumentArmRefusesTheReachedMisspellingAndNotTheUnreachedOne() {
        var refused = FACTS.read(DOCUMENT, graph -> ReferenceForParticipantDefects
            .detect(graph.handle().dsl(), graph.handle().graphName()).defects().stream()
            .map(ReferenceForParticipantDefects.Defect::coordinate)
            .toList());
        assertThat(refused).containsExactly("Query.stock");
    }
}
