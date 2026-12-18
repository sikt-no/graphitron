package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.CarrierDsl;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A batched rows method calls its condition method as the store's signature says the method is
 * defined: where a {@code @condition} takes the batch's parent keys, the call passes them, on every
 * batched rail, the run's own and a nesting-reached type's alike, and a field whose condition takes
 * none passes none. Read over the {@code scenarios/condition-parent-keys} fact document.
 */
@PipelineTier
class BatchedGlueKeysTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String C = "no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures";

    /** The parts of the document's schema the launchers are produced for, which the walk classifies. */
    private static final String SDL = """
        type Actor @table(name: "actor") {
          actorId: Int! @field(name: "actor_id")
          categoryFilmCounts: [ActorCategoryFilmCount!]! @splitQuery
            @reference(path: [{condition: {className: "%1$s", method: "countsOfActor"}}])
            @condition(condition: {className: "%1$s", method: "countsOfBatch", argMapping: "actors: $parentKeys"})
            @defaultOrder(fields: [{name: "category_id"}])
          categoryFilmCountsConnection: [ActorCategoryFilmCount!]! @asConnection(defaultFirstValue: 2)
            @reference(path: [{condition: {className: "%1$s", method: "countsOfActor"}}])
            @condition(condition: {className: "%1$s", method: "countsOfBatchRows", argMapping: "actors: $parentKeys"})
            @defaultOrder(fields: [{name: "category_id"}])
          categoryCounts: ActorCategoryCounts
          categoryFilmCountsIn(categoryId: Int @field(name: "category_id")): [ActorCategoryFilmCount!]! @splitQuery
            @reference(path: [{condition: {className: "%1$s", method: "countsOfActor"}}])
            @defaultOrder(fields: [{name: "category_id"}])
        }
        type ActorCategoryCounts {
          counts: [ActorCategoryFilmCount!]! @splitQuery
            @reference(path: [{condition: {className: "%1$s", method: "countsOfActor"}}])
            @condition(condition: {className: "%1$s", method: "countsOfBatchRecords", argMapping: "actors: $parentKeys"})
            @defaultOrder(fields: [{name: "category_id"}])
        }
        type ActorCategoryFilmCount @table(name: "actor_category_film_count") {
          categoryId: Int! @field(name: "category_id")
          filmCount: Int! @field(name: "film_count")
        }
        type Query { actors: [Actor!]! }
        """.formatted(C);

    private static GraphitronSchema schema;
    private static LauncherRelation launchers;

    @BeforeAll
    static void produce() {
        schema = TestSchemaHelper.buildSchema(SDL);
        var conditions = ConditionCommands.produce(schema, DEFAULT_OUTPUT_PACKAGE);
        launchers = FACTS.read("scenarios/condition-parent-keys",
            graph -> LauncherCommands.produce(schema, conditions, DEFAULT_OUTPUT_PACKAGE, graph.handle()));
    }

    private static LauncherCommand row(LauncherRelation relation, String type, String field) {
        return relation.rowFor(type, field).orElseThrow(() -> new AssertionError(type + "." + field));
    }

    @Test
    void aSplitField_passesTheKeys_andItsConnectionTwinIsTheStores() {
        var where = row(launchers, "Actor", "categoryFilmCounts").where();
        assertThat(where).isNotNull();
        assertThat(where.takesKeys()).isTrue();
        assertThat(where.takesEnv()).isFalse();
        assertThat(where.takesDsl()).isFalse();
        // The connection twin is loaded by the store's keyed page, which hands its condition the batch's keys.
        assertThat(launchers.rowFor("Actor", "categoryFilmCountsConnection")).isEmpty();
    }

    @Test
    void aFieldWhoseConditionTakesNoKeys_passesNone() {
        var where = row(launchers, "Actor", "categoryFilmCountsIn").where();
        assertThat(where).isNotNull();
        assertThat(where.takesKeys()).isFalse();
    }

    @Test
    void aSplitFieldUnderANestingType_passesTheKeysToo() {
        var nesting = (ChildField.NestingField) schema.fieldsOf("Actor").stream()
            .filter(f -> f.name().equals("categoryCounts")).findFirst().orElseThrow();
        List<GraphitronField> nested = List.copyOf(nesting.nestedFields());
        var reached = LauncherCommands.produceWithoutSchema(nested, DEFAULT_OUTPUT_PACKAGE,
            CarrierDsl.ENV_ACQUIRED, schema, launchers.connections(), launchers.batchedGlue(), launchers.facets());
        var where = row(reached, "ActorCategoryCounts", "counts").where();
        assertThat(where).isNotNull();
        assertThat(where.takesKeys()).isTrue();
    }
}
