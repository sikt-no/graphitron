package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which units flip where a nesting type is reached inside another nesting type, decided from the
 * {@code scenarios/nesting-field-occurrences} fact document: Customer and Store reach PremisesSite
 * inside Premises, and Staff reaches it at its top level. A unit flips with every nesting type it nests
 * at any depth, since each of their fields has one fetcher serving every unit reaching it, so holding
 * Staff back holds Customer and Store with it, though neither shares a top-level nesting type with Staff.
 */
@PipelineTier
class ProjectionFlipNestingTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private record Read(Map<String, ProjectionQuery.Unit> units, Map<String, RootQuery.Result> roots,
                        Map<String, List<String>> reaches, ConstructEmission constructs) {
        ProjectionFlip flip(Map<String, ProjectionEmitter.Result> results) {
            return ProjectionFlip.of(units, results, roots, reaches, constructs, ChildLoadQuery.Loads.none());
        }
    }

    private static Read read;

    @BeforeAll
    static void read() {
        read = FACTS.read("scenarios/nesting-field-occurrences", graph -> new Read(ProjectionQuery.read(graph.handle()),
            RootQuery.read(graph.handle()), ProjectionQuery.reaches(graph.handle()),
            ConstructEmission.read(graph.handle())));
    }

    @Test
    @DisplayName("every unit emitted: an inner nesting field holds no unit back")
    void innerNestingHoldsNothing() {
        var flip = read.flip(ProjectionEmitter.emitAll(read.units(), "flip"));
        assertThat(flip.units().keySet()).containsExactlyInAnyOrder("Customer", "Staff", "Store");
        assertThat(flip.nestingTypes()).containsExactly("Premises", "PremisesLoose", "PremisesSite");
    }

    @Test
    @DisplayName("a unit reaching an inner nesting type waits on every unit reaching it, at any depth")
    void innerNestingTypeWaitsOnEveryUnitReachingIt() {
        var results = new java.util.LinkedHashMap<>(ProjectionEmitter.emitAll(read.units(), "flip"));
        results.put("Staff", new ProjectionEmitter.Result.NotYet(List.of(
            new ProjectionEmitter.Refusal("Staff.site", ProjectionEmitter.Reason.UNSTATED))));
        var flip = read.flip(results);
        assertThat(flip.units()).isEmpty();
        assertThat(flip.hold("Customer")).hasValue(new ProjectionFlip.NestingTypeHeld());
        assertThat(flip.hold("Store")).hasValue(new ProjectionFlip.NestingTypeHeld());
        assertThat(flip.held()).containsEntry("PremisesSite", ProjectionFlip.Reason.UNIT_NOT_EMITTED)
            .containsEntry("Premises", ProjectionFlip.Reason.UNIT_NOT_FLIPPED);
    }
}
