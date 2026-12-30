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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Which nesting fields reaching a type a {@code @construct} builds the store emits, decided while
 * building from the {@code scenarios/construct-slot} fact document: Film and Language each reach
 * LanguageStub and OwnerStub through a construct, and both units flip. A construct under a unit the
 * store holds back is a bug in the model, which admits nothing the generator cannot emit, so the flip
 * throws; the guard is reached by varying one input of the verdict, the types whose projection reads
 * the session, since a document stating the bug fits no folder until the verdict is stored: it would
 * throw under {@code scenarios} and stores no defect for {@code defects}. With Film reading the session its unit is held, and so
 * is Language's, since the types its constructs build are reached by Film's held unit.
 */
@PipelineTier
class ProjectionFlipConstructTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private record Read(Map<String, ProjectionQuery.Unit> units, Map<String, RootQuery.Result> roots,
                        Map<String, List<String>> reaches, ConstructEmission constructs) {
        ProjectionFlip flip() {
            return flip(ProjectionEmitter.emitAll(units, "flip"));
        }

        ProjectionFlip flip(Map<String, ProjectionEmitter.Result> results) {
            return ProjectionFlip.of(units, results, roots, reaches, constructs, ChildLoadQuery.Loads.none());
        }

        /** The type the nesting field at {@code coordinate} of a unit {@code flip} flips builds, read as its fetcher's emitter reads it. */
        java.util.Optional<ConstructEmission.Type> builds(ProjectionFlip flip, String coordinate) {
            return NestingFetchers.of(units, flip::flips, constructs).field(coordinate)
                .flatMap(field -> field.occurrences().getFirst().builds());
        }
    }

    private static Read read;

    @BeforeAll
    static void read() {
        read = FACTS.read("scenarios/construct-slot", graph -> new Read(ProjectionQuery.read(graph.handle()),
            RootQuery.read(graph.handle()),
            ProjectionQuery.reaches(graph.handle()), ConstructEmission.read(graph.handle())));
    }

    @Test
    @DisplayName("under parents whose units flip, every construct field builds its type's record and none is refused")
    void flippedParentsBuild() {
        var flip = read.flip();
        assertThat(List.of("Film.originalLanguage", "Film.originalOwner", "Language.stub", "Language.owner"))
            .allSatisfy(coordinate -> assertThat(read.builds(flip, coordinate)).as(coordinate).isPresent());
        assertThat(read.builds(flip, "Film.originalLanguage").orElseThrow().name()).isEqualTo("LanguageStub");
        assertThat(read.builds(flip, "Language.owner").orElseThrow().name()).isEqualTo("OwnerStub");
    }

    @Test
    @DisplayName("a field that reaches no constructed type builds nothing")
    void plainFieldBuildsNothing() {
        assertThat(read.builds(read.flip(), "Film.title")).isEmpty();
    }

    @Test
    @DisplayName("a construct under a service's object needs no unit for its parent: the flip admits it beside the row's")
    void objectParentNeedsNoUnit() {
        var object = FACTS.read("scenarios/construct-object-parent", graph -> new Read(ProjectionQuery.read(graph.handle()),
            RootQuery.read(graph.handle()),
            ProjectionQuery.reaches(graph.handle()), ConstructEmission.read(graph.handle())));
        assertThat(object.units()).doesNotContainKey("LanguageHolder");
        assertThat(object.constructs().objectConstructs()).containsKey("LanguageHolder.stub");
        var flip = object.flip();
        assertThat(object.builds(flip, "Language.stub")).isPresent();
    }

    @Test
    @DisplayName("a construct under a held unit is a model bug: the flip throws, naming every construct it holds and why")
    void heldParentIsAModelBug() {
        // Film's unit refused, as the emitter would refuse a child it cannot read inline yet.
        var results = new java.util.LinkedHashMap<>(ProjectionEmitter.emitAll(read.units(), "flip"));
        results.put("Film", new ProjectionEmitter.Result.NotYet(List.of(
            new ProjectionEmitter.Refusal("Film.title", ProjectionEmitter.Reason.UNSTATED))));
        assertThatThrownBy(() -> read.flip(results))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("Graphitron model bug (construct)")
            .hasMessageContaining("Film.originalLanguage reaches LanguageStub in the unit of Film, held since the emitter refuses Film.title (UNSTATED)")
            .hasMessageContaining("Film.originalOwner reaches OwnerStub in the unit of Film")
            .hasMessageContaining("Language.stub reaches LanguageStub in the unit of Language, held since a nesting type it nests")
            .hasMessageContaining("Language.owner reaches OwnerStub in the unit of Language");
    }
}
