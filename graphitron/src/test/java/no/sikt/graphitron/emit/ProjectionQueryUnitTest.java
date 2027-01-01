package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which units a run writes, one per table type and named for it, and what {@link ProjectionQuery}
 * states for a type whose rows only the node dispatch hands it, for one a
 * connection over a routine's rows reaches, and for a node id whose one foreign key is inferred: each a
 * unit whose every occurrence reads what the store states, which {@link ProjectionEmitter} renders.
 */
@PipelineTier
class ProjectionQueryUnitTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("a node no field returns is live through the node dispatch, a table nothing reaches is not, and the live unit reads its row")
    void aNodeReachedOnlyByTheNodeDispatchIsStated() {
        FACTS.read("scenarios/result-node-dispatch", graph -> {
            assertThat(ProjectionQuery.read(graph.handle())).containsKey("Customer");
            var units = ProjectionQuery.live(graph.handle());
            assertThat(units).containsKeys("Language", "Film").doesNotContainKey("Customer");
            assertThat(units.get("Language").arms())
                .extracting(ProjectionQuery.Arm::field, ProjectionQuery.Arm::reads)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("id", "COLUMN"),
                    org.assertj.core.groups.Tuple.tuple("name", "COLUMN"));
            assertThat(ProjectionEmitter.emitAll(units, "projections").get("Language"))
                .isInstanceOf(ProjectionEmitter.Result.Emitted.class);
            return null;
        });
    }

    @Test
    @DisplayName("a run writes a unit per table type, named for the type, two types on one table two units, none for a nesting type or the root")
    void aRunWritesOneUnitPerTableType() {
        FACTS.read("scenarios/nesting-name-beside-table-type", graph -> {
            assertThat(ProjectionEmitter.emitEvery(ProjectionQuery.live(graph.handle()), "projections"))
                .containsOnlyKeys("Film", "FilmMeta")
                .allSatisfy((type, unit) -> assertThat(unit.name()).isEqualTo(type));
            return null;
        });
    }

    @Test
    @DisplayName("a type of a routine's rows read under a connection's node level has a unit binding the function's columns")
    void aRoutineRowTypeUnderAConnectionIsStated() {
        FACTS.read("scenarios/routine-child-connection", graph -> {
            var units = ProjectionQuery.read(graph.handle());
            var unit = units.get("ActorFilm");
            assertThat(unit).isNotNull();
            assertThat(unit.bound()).isFalse();
            assertThat(unit.key().name()).isEqualTo("films_for_actor");
            assertThat(unit.arms()).extracting(ProjectionQuery.Arm::field).containsExactly("filmId", "title");
            assertThat(unit.arms()).allSatisfy(arm -> assertThat(arm.columns())
                .extracting(column -> column.table().name()).containsExactly("films_for_actor"));
            assertThat(ProjectionEmitter.emitAll(units, "projections").get("ActorFilm"))
                .isInstanceOf(ProjectionEmitter.Result.Emitted.class);
            return null;
        });
    }

    @Test
    @DisplayName("a node id onto another table with no path written packs the key its one foreign key carries to the row")
    void anInferredNodeIdPacksTheCarriedColumn() {
        FACTS.read("scenarios/projection-node-id-carried", graph -> {
            var units = ProjectionQuery.read(graph.handle());
            var arm = units.get("Customer").arms().stream()
                .filter(a -> a.field().equals("addressNodeIdInferred")).findFirst().orElseThrow();
            assertThat(arm.nodeKeys()).extracting(ProjectionQuery.Column::sqlName).containsExactly("address_id");
            assertThat(arm.nodeKeys()).extracting(column -> column.table().name()).containsExactly("customer");
            assertThat(ProjectionEmitter.emitAll(units, "projections").get("Customer"))
                .isInstanceOf(ProjectionEmitter.Result.Emitted.class);
            return null;
        });
    }
}
