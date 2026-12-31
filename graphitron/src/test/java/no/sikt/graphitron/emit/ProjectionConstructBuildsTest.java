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
 * Which nesting fields reaching a type a {@code @construct} builds the record of that type, read from
 * the {@code scenarios/construct-slot} fact document: Film and Language each reach LanguageStub and
 * OwnerStub through a construct.
 */
@PipelineTier
class ProjectionConstructBuildsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private record Read(Map<String, ProjectionQuery.Unit> units, ConstructEmission constructs) {
        /** The type the nesting field at {@code coordinate} builds, read as its fetcher's emitter reads it. */
        java.util.Optional<ConstructEmission.Type> builds(String coordinate) {
            return NestingFetchers.of(units, constructs).field(coordinate)
                .flatMap(field -> field.occurrences().getFirst().builds());
        }
    }

    private static Read read;

    @BeforeAll
    static void read() {
        read = FACTS.read("scenarios/construct-slot", graph -> new Read(ProjectionQuery.read(graph.handle()),
            ConstructEmission.read(graph.handle())));
    }

    @Test
    @DisplayName("every construct field builds its type's record and none is refused")
    void parentsBuild() {
        assertThat(ProjectionEmitter.emitAll(read.units(), "constructs").values())
            .allSatisfy(result -> assertThat(result).isInstanceOf(ProjectionEmitter.Result.Emitted.class));
        assertThat(List.of("Film.originalLanguage", "Film.originalOwner", "Language.stub", "Language.owner"))
            .allSatisfy(coordinate -> assertThat(read.builds(coordinate)).as(coordinate).isPresent());
        assertThat(read.builds("Film.originalLanguage").orElseThrow().name()).isEqualTo("LanguageStub");
        assertThat(read.builds("Language.owner").orElseThrow().name()).isEqualTo("OwnerStub");
    }

    @Test
    @DisplayName("a field that reaches no constructed type builds nothing")
    void plainFieldBuildsNothing() {
        assertThat(read.builds("Film.title")).isEmpty();
    }

    @Test
    @DisplayName("a construct under a service's object needs no unit for its parent, beside the row's")
    void objectParentNeedsNoUnit() {
        var object = FACTS.read("scenarios/construct-object-parent", graph -> new Read(ProjectionQuery.read(graph.handle()),
            ConstructEmission.read(graph.handle())));
        assertThat(object.units()).doesNotContainKey("LanguageHolder");
        assertThat(object.constructs().objectConstructs()).containsKey("LanguageHolder.stub");
        assertThat(object.builds("Language.stub")).isPresent();
    }
}
