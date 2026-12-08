package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.TypeBackingClass;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reader behind every surface that has to name the class standing for an SDL type. The store
 * states each class it can reach and prefers none of them, so what is under test here is the two
 * rules the reader adds: a class a producer of the type's own delivers beats one an accessor hop
 * reached, and a type still answered two ways after that is answered not at all.
 *
 * <p>Reads {@code scenarios/producer-backing-shapes}, whose {@code graphitron_type_backing} claim
 * states the rows each case decides between: {@code Detail} is grounded on {@code TitleRecord} by a
 * producer of its own and reached as {@code TitleBean} by {@code CardWithDetail}'s hop, and
 * {@code Contested} is grounded on both.
 */
class TypeBackingClassTest {

    private static final String DOCUMENT = "scenarios/producer-backing-shapes";
    private static final String BACKING = "no.sikt.graphitron.rewrite.test.backing.";
    private static final String RECORD = BACKING + "TitleRecord";
    private static final String CARD = BACKING + "TitleCard";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aProducerGroundsTheTypeItReturns() {
        assertThat(backing("FilmCard")).contains(RECORD);
    }

    @Test
    void aGroundingBeatsAHopOntoAnotherClass() {
        assertThat(backing("CardWithDetail")).contains(CARD);
        assertThat(backing("Detail"))
            .as("the closure carries the hop's class too, and the grounding is what answers")
            .contains(RECORD);
    }

    @Test
    void twoProducersNamingDifferentClassesLeaveNoAnswer() {
        assertThat(backing("Contested"))
            .as("both classes are grounded, so the grounding rule settles nothing")
            .isEmpty();
    }

    @Test
    void aTypeNothingReachesHasNoAnswer() {
        assertThat(backing("Unbacked")).isEmpty();
        assertThat(backing("NoSuchType")).isEmpty();
    }

    private static Optional<String> backing(String typeName) {
        return FACTS.read(DOCUMENT, graph -> TypeBackingClass.of(graph.handle(), typeName));
    }
}
