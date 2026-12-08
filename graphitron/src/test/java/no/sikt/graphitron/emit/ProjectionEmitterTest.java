package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link ProjectionEmitter} renders a unit from, or refuses, for the units the
 * {@code scenarios/projection-unit} fact document states.
 */
@UnitTier
class ProjectionEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("a hop a condition narrows beside its key is refused, never rendered on its key alone")
    void aHopNarrowedByAConditionIsRefused() {
        // Every unit of the document emitted together, so the target's own unit is there to call.
        var emitted = FACTS.read("scenarios/projection-unit",
            graph -> ProjectionEmitter.emitAll(ProjectionQuery.read(graph.handle()), "projections"));
        assertThat(emitted.get("SplitFilterTarget")).isInstanceOf(ProjectionEmitter.Result.Emitted.class);
        assertThat(emitted.get("SplitFilterParent"))
            .isEqualTo(new ProjectionEmitter.Result.NotYet(List.of(
                new ProjectionEmitter.Refusal("SplitFilterParent.targetLabel", ProjectionEmitter.Reason.SCALAR_PATH),
                new ProjectionEmitter.Refusal("SplitFilterParent.target", ProjectionEmitter.Reason.INLINE_CHILD))));
    }
}
