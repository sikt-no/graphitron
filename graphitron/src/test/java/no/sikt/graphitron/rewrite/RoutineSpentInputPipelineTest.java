package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.diagnostics.NodeIdDecodeCoordinate;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.rewrite.model.BodyParam;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a {@code @routine} spends, and what survives it. A {@code @routine} binds its IN parameters
 * from the field's arguments, and the question this pins is at which grain that consumption
 * happens: the leaves the {@code argMapping} names, or the whole arguments those leaves sit in.
 *
 * <p>The distinction is not academic. At argument grain every other field of an input object one
 * binding reaches into is published in the emitted SDL, accepted from a client, and discarded
 * without a verdict, so a client that filters gets rows the filter named. At leaf grain only the
 * bound leaves are spent, every other leaf is an ordinary filter against the chain terminus, and a
 * leaf naming no column of it fails the build exactly as it would on a table-backed field.
 *
 * <p>The first case below is the shape the whole design turns on, and it is written first because
 * every plan that drops the spent leaves <em>after</em> classification fails it: a spent
 * {@code @nodeId} leaf cannot key against a routine result table, which is neither a node type's
 * table nor foreign-key-reachable from one, so classifying it and dropping it afterwards rejects
 * the whole argument before anything is dropped. What the cases assert is therefore not only the
 * verdicts but that the withholding happens before the gate.
 *
 * <p>Emission is asked of the classified filter set rather than of rendered code: whether the
 * predicate reaches SQL and excludes rows is a row-level fact and belongs to the execution tier,
 * where {@code RoutineFieldExecutionTest} asks it of a running query.
 */
@PipelineTier
class RoutineSpentInputPipelineTest {

    /**
     * The node type the projected binding decodes against, and the routine's own result as a
     * {@code @table} type. With no {@code @reference} hop the chain terminus is the function
     * result, so {@code film_id} and {@code title} are the columns a surviving leaf can name.
     */
    private static final String PRELUDE = """
        type Actor implements Node @table(name: "actor") @node(keyColumns: ["actor_id"]) { id: ID! }

        type ActorFilm {
          filmId: Int @field(name: "film_id")
          title:  String
        }
        """;

    // ===== Reads =====

    /**
     * The Goal's own schema, asserted green. Two leaves are spent and they are spent two different
     * ways: {@code actorId} by the key projection that hands {@code pActorId} a decoded
     * {@code actor_id}, {@code minLength} as an ordinary scalar read into {@code pMinLength}. The
     * third leaf survives and filters the function's result by name.
     */
    @Test
    void spentLeavesLeaveTheirSiblingsToFilterTheResult() {
        var bundle = TestSchemaHelper.buildBundle(PRELUDE + """
            input ActorFilmFilter {
              actorId:   ID! @nodeId(typeName: "Actor")
              minLength: Int
              title:     String
            }
            type Query {
              actorFilms(filter: ActorFilmFilter!): [ActorFilm!]
                @routine(name: "films_for_actor",
                         argMapping: "pActorId: filter.actorId.actor_id, pMinLength: filter.minLength")
                @defaultOrder(fields: [{name: "film_id"}])
            }
            """);

        assertThat(bundle.model().diagnostics())
            .as("the spent @nodeId leaf never meets the result table, so nothing is rejected")
            .isEmpty();
        assertThat(field(bundle, "Query", "actorFilms"))
            .isInstanceOf(QueryField.QueryTableField.class);
        assertThat(filteredColumns(bundle, "Query", "actorFilms"))
            .as("the survivor's predicate, and only the survivor's")
            .containsExactly("title");
    }

    /** A surviving leaf whose name differs from its column binds through {@code @field(name:)}. */
    @Test
    void aSurvivingLeafBindsThroughFieldName() {
        var bundle = TestSchemaHelper.buildBundle(PRELUDE + """
            input ActorFilmFilter {
              actorId:   ID! @nodeId(typeName: "Actor")
              minLength: Int
              named:     String @field(name: "title")
            }
            type Query {
              actorFilms(filter: ActorFilmFilter!): [ActorFilm!]
                @routine(name: "films_for_actor",
                         argMapping: "pActorId: filter.actorId.actor_id, pMinLength: filter.minLength")
                @defaultOrder(fields: [{name: "film_id"}])
            }
            """);

        assertThat(bundle.model().diagnostics()).isEmpty();
        assertThat(filteredColumns(bundle, "Query", "actorFilms")).containsExactly("title");
    }

    /**
     * A leaf bound one level below the argument is withheld too, which is what pins the nesting
     * enumerator's skip rather than only the argument's own top level. The input tree expands as
     * deep as it nests and an author may reach into any of it.
     */
    @Test
    void aSpentLeafNestedBelowTheArgumentIsWithheldToo() {
        var bundle = TestSchemaHelper.buildBundle(PRELUDE + """
            input Bounds { minLength: Int }
            input ActorFilmFilter {
              actorId: ID! @nodeId(typeName: "Actor")
              bounds:  Bounds
              title:   String
            }
            type Query {
              actorFilms(filter: ActorFilmFilter!): [ActorFilm!]
                @routine(name: "films_for_actor",
                         argMapping: "pActorId: filter.actorId.actor_id, pMinLength: filter.bounds.minLength")
                @defaultOrder(fields: [{name: "film_id"}])
            }
            """);

        assertThat(bundle.model().diagnostics())
            .as("the nested leaf names no result column, and is not asked to")
            .isEmpty();
        assertThat(filteredColumns(bundle, "Query", "actorFilms")).containsExactly("title");
    }

    /**
     * {@code @nodeId} on a spent leaf is no filter asked for and dropped, which the store refuses as
     * {@code ROUTINE_BOUND_INPUT_FILTERED}, the projection being its consumer
     * rather than a filter it never gets. Asserted on a field that otherwise classifies, so the
     * case cannot pass by the argument having been rejected for some other reason.
     */
    @Test
    void aSpentLeafCarryingNodeIdIsNotAConflict() {
        var bundle = TestSchemaHelper.buildBundle(PRELUDE + """
            input ActorFilmFilter {
              actorId:   ID! @nodeId(typeName: "Actor")
              minLength: Int
              title:     String
            }
            type Query {
              actorFilms(filter: ActorFilmFilter!): [ActorFilm!]
                @routine(name: "films_for_actor",
                         argMapping: "pActorId: filter.actorId.actor_id, pMinLength: filter.minLength")
                @defaultOrder(fields: [{name: "film_id"}])
            }
            """);

        assertThat(field(bundle, "Query", "actorFilms"))
            .isInstanceOf(QueryField.QueryTableField.class);
        assertThat(bundle.model().diagnostics()).isEmpty();
    }

    /**
     * The other direction of the same change. An <em>unspent</em> {@code @nodeId} leaf is no
     * longer hidden behind the argument-grain skip: it meets the result table like any other
     * filter leaf, cannot key against it, and rejects the argument. That is the honest verdict (a
     * {@code @nodeId} leaf that cannot key a table cannot filter it), and it is the same gate the
     * spent leaf is withheld from, so both directions are pinned rather than left to be noticed.
     */
    @Test
    void anUnspentNodeIdLeafThatKeysNothingRejectsTheArgument() {
        var bundle = TestSchemaHelper.buildBundle(PRELUDE + """
            input ActorFilmFilter {
              actorId:   ID! @nodeId(typeName: "Actor")
              minLength: Int
              other:     ID  @nodeId(typeName: "Actor")
            }
            type Query {
              actorFilms(filter: ActorFilmFilter!): [ActorFilm!]
                @routine(name: "films_for_actor",
                         argMapping: "pActorId: filter.actorId.actor_id, pMinLength: filter.minLength")
                @defaultOrder(fields: [{name: "film_id"}])
            }
            """);

        assertThat(field(bundle, "Query", "actorFilms")).isInstanceOf(UnclassifiedField.class);
        assertThat(bundle.model().diagnostics())
            .anySatisfy(d -> assertThat(d.coordinate()).isEqualTo("ActorFilmFilter.other"));
        assertThat(bundle.decodeLedger().rows())
            .as("the sibling the argument-grain skip hid now has a disposition of its own")
            .containsKey(new NodeIdDecodeCoordinate.InputField("Query", "actorFilms", "filter",
                List.of(new NodeIdDecodeCoordinate.Step("ActorFilmFilter", "other"))));
    }

    // ===== Helpers =====

    private static GraphitronField field(GraphitronSchemaBuilder.Bundle bundle,
                                        String typeName, String fieldName) {
        return bundle.model().field(typeName, fieldName);
    }

    private static Rejection rejectionOf(GraphitronSchemaBuilder.Bundle bundle,
                                         String typeName, String fieldName) {
        return ((UnclassifiedField) field(bundle, typeName, fieldName)).rejection();
    }

    /** The SQL column names the field's classified filters compare, in declaration order. */
    private static List<String> filteredColumns(GraphitronSchemaBuilder.Bundle bundle,
                                                String typeName, String fieldName) {
        return ((QueryField.QueryTableField) field(bundle, typeName, fieldName)).filters().stream()
            .flatMap(f -> ((no.sikt.graphitron.rewrite.model.GeneratedConditionFilter) f)
                .bodyParams().stream())
            .map(b -> ((BodyParam.Eq) b).column().sqlName())
            .toList();
    }
}
