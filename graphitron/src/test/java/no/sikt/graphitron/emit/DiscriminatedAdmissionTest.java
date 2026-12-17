package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link DiscriminatedAdmission}'s answer: which reads over participants a discriminator tells apart
 * the store loads, at a root and under an object, read off {@code scenarios/discriminated-child-connection}
 * and {@code scenarios/discriminated-root-lookups}.
 */
@PipelineTier
class DiscriminatedAdmissionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aChildConnectionWhoseLiftStartsAtItsHopIsAdmitted() {
        Map<String, DiscriminatedAdmission.Verdict> verdicts = FACTS.read("scenarios/discriminated-child-connection",
            graph -> DiscriminatedAdmission.read(graph.handle()));
        var events = verdicts.get("Stream.events");
        assertThat(events.admitted()).as("a connection over participants with tables of their own").isTrue();
        assertThat(events.root()).isFalse();
        assertThat(verdicts.get("Film.contents").admitted())
            .as("a connection whose participants share their table").isTrue();
    }

    @Test
    void aChildConnectionWhoseConditionsAreOnTheSharedTableIsAdmitted() {
        var verdicts = FACTS.read("scenarios/discriminated-child-connection",
            graph -> DiscriminatedAdmission.read(graph.handle()));
        assertThat(verdicts.get("Stream.eventsWhere").admitted())
            .as("a field's own @condition, an argument's, an input field's, a compared column and a path's call,"
                + " all on the table the participants share")
            .isTrue();
        assertThat(verdicts.get("Stream.eventsOfBatch").admitted())
            .as("a condition taking the batch's keys, the parent table's primary key the page holds them by")
            .isTrue();
    }

    @Test
    void aLoadedChildCallsTheConditionMethodItsSharedTableHas() {
        var loads = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ChildLoadQuery.read(graph.handle()));
        var where = loads.loadFor("Stream", "eventsWhere").orElseThrow();
        assertThat(where.page().condition()).isEqualTo(new RootQuery.Signature(false, false, false));
        assertThat(loads.loadFor("Stream", "eventsOfBatch").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, true));
        assertThat(loads.loadFor("Stream", "events").orElseThrow().page().condition())
            .as("a field filtering nothing calls no condition").isNull();
    }

    @Test
    void aListChildIsNoConnectionAndStaysOnTheWalk() {
        var verdict = FACTS.read("scenarios/discriminated-child-connection",
            graph -> DiscriminatedAdmission.read(graph.handle()).get("Film.contentList"));
        assertThat(verdict.admitted()).isFalse();
        assertThat(verdict.exclusion()).isEqualTo(DiscriminatedAdmission.Exclusion.NOT_A_CONNECTION);
    }

    @Test
    void theChildLoadsAreTheAdmittedChildrenKeyedOnTheirParentAndCorrelatedByTheirHop() {
        var loads = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ChildLoadQuery.read(graph.handle()));
        assertThat(loads.coordinates()).containsExactlyInAnyOrder("Stream.events", "Stream.eventsWhere",
            "Stream.eventsOfBatch", "Film.contents");
        assertThat(loads.excluded()).containsEntry("Film.contentList",
            DiscriminatedAdmission.Exclusion.NOT_A_CONNECTION);
        var events = loads.loadFor("Stream", "events").orElseThrow();
        assertThat(events.page().table().tableName()).isEqualTo("jti_event");
        assertThat(events.page().discriminated().participantTypes()).containsExactlyInAnyOrder("Plain", "Note", "Badge");
        assertThat(events.frame().parent().orElseThrow().key()).extracting(FrameQuery.KeyColumn::sqlName)
            .containsExactly("stream_id");
        assertThat(events.page().order()).as("read in the field's default order").isNotEmpty();
        assertThat(events.parentTable().tableName()).isEqualTo("jti_event_stream");
        assertThat(events.correlation())
            .extracting(c -> c.key().sqlName(), c -> c.base().sqlName())
            .containsExactly(tuple("stream_id", "stream_id"));
        var contents = loads.loadFor("Film", "contents").orElseThrow();
        assertThat(contents.frame().parent().orElseThrow().key()).extracting(FrameQuery.KeyColumn::sqlName)
            .containsExactly("film_id");
        assertThat(contents.correlation())
            .extracting(c -> c.key().sqlName(), c -> c.base().sqlName())
            .containsExactly(tuple("film_id", "film_id"));
    }

    @Test
    void everyDiscriminatedRootTheRootReadStatesIsOneTheAdmissionAdmits() {
        List<String> disagreements = FACTS.read("scenarios/discriminated-root-lookups", graph -> {
            var verdicts = DiscriminatedAdmission.read(graph.handle());
            var roots = RootQuery.read(graph.handle());
            return verdicts.values().stream().filter(DiscriminatedAdmission.Verdict::root)
                .filter(v -> v.admitted() != (roots.get(v.coordinate()) instanceof RootQuery.Emitted e
                    && DiscriminatedPageQuery.admits(e)))
                .map(DiscriminatedAdmission.Verdict::coordinate)
                .toList();
        });
        assertThat(disagreements).isEmpty();
    }
}
