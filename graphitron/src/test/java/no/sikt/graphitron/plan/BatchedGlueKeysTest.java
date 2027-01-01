package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.CarrierDsl;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.emit.ChildLoadQuery;
import no.sikt.graphitron.emit.RootQuery;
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
 * A batched read calls its condition method as the store's signature says the method is defined:
 * where a {@code @condition} takes the batch's parent keys, the call passes them, and a field whose
 * condition takes none passes none. A child list or connection the store loads reads the signature
 * off its load and launches through no row; the walk's batched rows method, reached here through a
 * nesting type, passes the keys too. Read over the {@code scenarios/condition-parent-keys} fact
 * document.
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
    private static ChildLoadQuery.Loads loads;

    @BeforeAll
    static void produce() {
        schema = TestSchemaHelper.buildSchema(SDL);
        var conditions = ConditionCommands.produce(schema, DEFAULT_OUTPUT_PACKAGE);
        launchers = FACTS.read("scenarios/condition-parent-keys",
            graph -> LauncherCommands.produce(schema, conditions, DEFAULT_OUTPUT_PACKAGE, graph.handle()));
        loads = FACTS.read("scenarios/condition-parent-keys", graph -> ChildLoadQuery.read(graph.handle()));
    }

    private static LauncherCommand row(LauncherRelation relation, String type, String field) {
        return relation.rowFor(type, field).orElseThrow(() -> new AssertionError(type + "." + field));
    }

    @Test
    void aSplitList_passesTheKeys_andSoDoesItsConnectionTwin() {
        // Both are loaded by the store, which hands their condition the batch's keys.
        for (var field : List.of("categoryFilmCounts", "categoryFilmCountsConnection")) {
            assertThat(launchers.rowFor("Actor", field)).as(field).isEmpty();
            assertThat(loads.loadFor("Actor", field).orElseThrow().page().condition()).as(field)
                .isEqualTo(new RootQuery.Signature(false, false, true));
        }
    }

    @Test
    void aFieldWhoseConditionTakesNoKeys_passesNone() {
        assertThat(launchers.rowFor("Actor", "categoryFilmCountsIn")).isEmpty();
        assertThat(loads.loadFor("Actor", "categoryFilmCountsIn").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, false));
    }

    @Test
    void aSplitFieldUnderANestingType_passesTheKeysToo() {
        var nesting = (ChildField.NestingField) schema.fieldsOf("Actor").stream()
            .filter(f -> f.name().equals("categoryCounts")).findFirst().orElseThrow();
        List<GraphitronField> nested = List.copyOf(nesting.nestedFields());
        var reached = LauncherCommands.produceWithoutSchema(nested, DEFAULT_OUTPUT_PACKAGE,
            CarrierDsl.ENV_ACQUIRED, launchers.connections(), launchers.facets());
        assertThat(reached.rowFor("ActorCategoryCounts", "counts")).isEmpty();
        assertThat(loads.loadFor("ActorCategoryCounts", "counts").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, true));
    }
}
