package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link ProjectionEmitter} renders a unit from, for the units the {@code scenarios/projection-unit}
 * and {@code scenarios/projection-condition-step} fact documents state, and the condition method each
 * step carries. What a step's condition renders to is run against PostgreSQL in
 * {@link ProjectionStepConditionExecutionTest}.
 */
@UnitTier
class ProjectionEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String FIXTURES = "no.sikt.graphitron.rewrite.test.conditions.ReferencePathConditionFixtures";

    @Test
    @DisplayName("a hop a condition narrows beside its key is rendered with both, the unit emitted")
    void aHopNarrowedByAConditionIsRendered() {
        // Every unit of the document emitted together, so the target's own unit is there to call.
        var emitted = FACTS.read("scenarios/projection-unit",
            graph -> ProjectionEmitter.emitAll(ProjectionQuery.read(graph.handle()), "projections"));
        assertThat(emitted.get("SplitFilterTarget")).isInstanceOf(ProjectionEmitter.Result.Emitted.class);
        assertThat(emitted.get("SplitFilterParent")).isInstanceOf(ProjectionEmitter.Result.Emitted.class);
    }

    @Test
    @DisplayName("each step of a path carries the method the store states for it, and none where it states none")
    void eachStepCarriesItsMethod() {
        assertThat(steps("Film", "soleActorFirstName"))
            .extracting(ProjectionQuery.Step::method)
            .containsExactly(new ProjectionQuery.StepMethod(FIXTURES, "filmToFilmActor"), null);
        assertThat(steps("Film", "castLead"))
            .extracting(ProjectionQuery.Step::method)
            .containsExactly(null, new ProjectionQuery.StepMethod(FIXTURES, "filmActorJunctionToActor"));
    }

    @Test
    @DisplayName("every unit whose paths step by a condition method is emitted")
    void everyConditionStepUnitIsEmitted() {
        var emitted = FACTS.read("scenarios/projection-condition-step",
            graph -> ProjectionEmitter.emitAll(ProjectionQuery.read(graph.handle()), "projections"));
        assertThat(emitted).allSatisfy((type, result) ->
            assertThat(result).as(type).isInstanceOf(ProjectionEmitter.Result.Emitted.class));
    }

    private static List<ProjectionQuery.Step> steps(String type, String field) {
        return FACTS.read("scenarios/projection-condition-step", graph -> ProjectionQuery.read(graph.handle()).get(type)
            .arms().stream().filter(arm -> arm.field().equals(field)).findFirst().orElseThrow().steps());
    }
}
