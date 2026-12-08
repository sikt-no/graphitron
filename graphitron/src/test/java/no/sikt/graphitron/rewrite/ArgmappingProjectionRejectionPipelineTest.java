package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.test.CapturedGraphs;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.diagnostics.ValidationFailedException;

/**
 * That the {@code argMapping} node-id rejections actually fail the build, which is the only claim
 * the tiers below this one cannot make. {@code ArgmappingProjectionDefectsTest} proves the
 * detection mints the violation from a captured store, and the model module's suite proves the view
 * finds the coordinate; neither says the violation reaches
 * {@link GraphQLRewriteGenerator#validate()}'s verdict. A store-backed family whose violations do
 * not is a rule nobody is subject to, and this test is the wiring's gate.
 *
 * <p>Both halves of that wiring matter, so both are asserted: a defective binding throws, and an
 * ordinary one over the same shape does not, which is what keeps the gate from passing because
 * everything fails.
 *
 * <p>What a fact document already claims is not repeated here: a path naming no key column
 * ({@code defects/node-id-column-unnamed}), an unknown key column at a field {@code @condition}
 * ({@code defects/argmapping-key-column-unresolved}), and a key column a parameter cannot take, at a
 * root {@code @routine} ({@code defects/routine-node-id-slot}) and at a {@code @condition}
 * ({@code defects/argmapping-key-column-unresolved}).
 */
@PipelineTier
class ArgmappingProjectionRejectionPipelineTest {

    /**
     * The routine parameter's type gate, which stands aside on a {@code @nodeId} leaf, that value being
     * decoded before the parameter sees it, still rejects where no decode is in play. An {@code ID!}
     * bound to an {@code Integer} routine parameter with no {@code @nodeId} on it is the mismatch the
     * gate exists for, which the store refuses at a root routine as {@code PARAMETER_MISMATCH}.
     */
    @Test
    void anIdBoundToAnIntegerParameterWithNoDecodeStillFailsTheBuild(@TempDir Path tmp)
            throws IOException {
        assertThatThrownBy(() -> validate(tmp, """
            type Rental @table(name: "rental") { rentalId: Int! @field(name: "rental_id") }
            type Query { rental: Rental }
            input RentFilmInput { inventoryId: ID!, customerId: Int! }
            type Mutation {
                rentFilm(input: RentFilmInput!): [Rental!]!
                    @routine(name: "rent_film",
                             argMapping: "pInventoryId: input.inventoryId, pCustomerId: input.customerId")
                    @reference(path: [{table: "rental"}])
            }
            """))
            .isInstanceOf(ValidationFailedException.class)
            .satisfies(e -> assertThat(((ValidationFailedException) e).errors())
                .extracting(ValidationError::message)
                .as("the coercion gate is intact where the leaf carries no decode")
                .anyMatch(m -> m.contains("Mutation.rentFilm") && m.contains("[PARAMETER_MISMATCH]")));
    }

    /**
     * The same shape with no {@code @nodeId} on the bound input field builds clean. Without this the
     * case above would pass for any schema the walk happens to reject, and the gate would say
     * nothing about the rule it is meant to guard.
     */
    @Test
    void theSameShapeWithoutANodeIdBuildsClean(@TempDir Path tmp) throws IOException {
        assertThatCode(() -> validate(tmp, """
            type Rental @table(name: "rental") { rentalId: Int! @field(name: "rental_id") }
            type Query { rental: Rental }
            input RentFilmInput { inventoryId: Int!, customerId: Int! }
            type Mutation {
                rentFilm(input: RentFilmInput!): [Rental!]!
                    @routine(name: "rent_film",
                             argMapping: "pInventoryId: input.inventoryId, pCustomerId: input.customerId")
                    @reference(path: [{table: "rental"}])
            }
            """)).doesNotThrowAnyException();
    }

    // ===== The widening's blast radius: one case per ArgBindingMap.of call site =====

    /*
     * The grammar widening admits one segment past a node id at every site that spells an argMapping,
     * and the audit of the six call sites found no site-local gate that would stop an uninterpreted
     * one: each site's post-resolution leaf check reads ServiceCatalog.resolvePathLeafType, which
     * returns null the moment a path descends through a non-input-object, and every consumer of a
     * null leaf type passes through rather than rejecting. So the widening's safety is entirely the
     * store detections', and these are the cases that hold them to it.
     *
     * Each fixture spells a key column the node type does not have, which is one of six things the
     * store decides about such a path. The walk decides none of them: it carries every segment it
     * cannot resolve against SDL, so each of these reaches capture and is rejected by a view arm.
     *
     * The sixth site resolves against an empty slot map and so mints no binding at all, which is the
     * same obligation met one step earlier. The output-field @condition site is the fact document
     * defects/argmapping-key-column-unresolved's, so it has no case here.
     */

    /** The node type every fixture below opens, and the one key column it actually resolves. */
    private static final String INVENTORY_NODE = """
        interface Node { id: ID! }
        type Inventory implements Node @table(name: "inventory") @node(keyColumns: ["inventory_id"]) {
            id: ID! @nodeId
        }
        """;

    /** The {@code @routine} site, and the motivating case's own shape. */
    @Test
    void anUnknownKeyColumnFailsTheBuildAtTheRoutineSite(@TempDir Path tmp) throws IOException {
        assertUnknownColumn(tmp, INVENTORY_NODE + """
            type Rental @table(name: "rental") { rentalId: Int! @field(name: "rental_id") }
            type Query { rental: Rental, inventory: Inventory }
            input RentFilmInput { inventoryId: ID! @nodeId(typeName: "Inventory"), customerId: Int! }
            type Mutation {
                rentFilm(input: RentFilmInput!): [Rental!]!
                    @routine(name: "rent_film", argMapping: "pInventoryId: input.inventoryId.inventry_id, pCustomerId: input.customerId")
                    @reference(path: [{table: "rental"}])
            }
            """);
    }

    /** The {@code @service} site. */
    @Test
    void anUnknownKeyColumnFailsTheBuildAtTheServiceSite(@TempDir Path tmp) throws IOException {
        assertUnknownColumn(tmp, INVENTORY_NODE + """
            input GreetInput { inventoryId: ID! @nodeId(typeName: "Inventory") }
            type Query {
                inventory: Inventory
                greeting(in: GreetInput!): String @service(service: {
                    className: "no.sikt.graphitron.rewrite.test.services.UserGreetingService",
                    method: "greet",
                    argMapping: "userId: in.inventoryId.inventry_id"
                })
            }
            """);
    }

    /** The argument-site {@code @condition}, whose one slot is the argument the directive sits on. */
    @Test
    void anUnknownKeyColumnFailsTheBuildAtTheArgumentConditionSite(@TempDir Path tmp)
            throws IOException {
        assertUnknownColumn(tmp, INVENTORY_NODE + """
            type Film @table(name: "film") { title: String }
            input FilmPick { inventoryId: ID! @nodeId(typeName: "Inventory") }
            type Query {
                inventory: Inventory
                films(in: FilmPick! @condition(condition: {
                    className: "no.sikt.graphitron.rewrite.test.conditions.InputFieldConditionFixtures",
                    method: "filmIdCondition",
                    argMapping: "filmId: in.inventoryId.inventry_id"
                })): [Film!]!
            }
            """);
    }

    /** The input-field {@code @condition}, whose one slot is the input field itself. */
    @Test
    void anUnknownKeyColumnFailsTheBuildAtTheInputFieldConditionSite(@TempDir Path tmp)
            throws IOException {
        assertUnknownColumn(tmp, INVENTORY_NODE + """
            type Film @table(name: "film") { title: String }
            input FilmPick {
                inventoryId: ID! @nodeId(typeName: "Inventory") @condition(condition: {
                    className: "no.sikt.graphitron.rewrite.test.conditions.InputFieldConditionFixtures",
                    method: "filmIdCondition",
                    argMapping: "filmId: inventoryId.inventry_id"
                })
            }
            type Query { inventory: Inventory, films(in: FilmPick!): [Film!]! }
            """);
    }

    /**
     * The path-step {@code @condition}, the sixth call site, which resolves against an empty slot
     * map. No head can name a slot there, so the widened tail is never reached and no binding is
     * minted: the obligation is met by the walk's own unknown-slot rejection rather than by the
     * store, which sees a pair row with no leaf and correctly says nothing about it.
     */
    @Test
    void aPathStepConditionRejectsTheHeadBeforeTheTailIsReached(@TempDir Path tmp)
            throws IOException {
        assertThatThrownBy(() -> validate(tmp, """
            type Film @table(name: "film") { title: String }
            type Actor @table(name: "actor") {
                films: [Film!]! @reference(path: [{table: "film_actor", condition: {
                    className: "no.sikt.graphitron.rewrite.test.conditions.ReferencePathConditionFixtures",
                    method: "filmActorsViaCondition",
                    argMapping: "filmId: in.filmId.film_id"
                }}, {table: "film"}])
            }
            type Query { actor: Actor }
            """))
            .isInstanceOf(ValidationFailedException.class)
            .satisfies(e -> assertThat(((ValidationFailedException) e).errors())
                .extracting(ValidationError::message)
                .as("no GraphQL arguments are in scope at a path-step @condition, so the head is"
                    + " what fails and the tail is never interpreted")
                .anyMatch(m -> m.contains("references GraphQL argument 'in'")));
    }

    /**
     * That the unknown-key-column verdict reaches the build's own verdict, whatever the site. The
     * walk admits the path and cannot judge the spelling, so this is the store's answer arriving.
     */
    private static void assertUnknownColumn(Path tmp, String sdl) {
        assertThatThrownBy(() -> validate(tmp, sdl))
            .isInstanceOf(ValidationFailedException.class)
            .satisfies(e -> assertThat(((ValidationFailedException) e).errors())
                .extracting(ValidationError::message)
                .as("the widened segment is admitted by the walk and resolved by the store")
                .anyMatch(m -> m.contains("which is not a key column of 'Inventory'")));
    }

    /** Runs the build-time validate pass over one SDL fixture, capture and detections included. */
    private static void validate(Path tmp, String sdl) throws IOException {
        Path schema = tmp.resolve("schema.graphqls");
        Files.writeString(schema, sdl);
        var ctx = new RunContext(
            List.of(new SchemaInput(SchemaSource.file(schema), Optional.empty(), Optional.empty())),
            tmp, "ArgmappingProjectionRejectionPipelineTest",
            tmp,
            DEFAULT_OUTPUT_PACKAGE,
            DEFAULT_JOOQ_PACKAGE
        );
        CapturedGraphs.run(ctx, store -> {
            new GraphQLRewriteGenerator(ctx, store.handle(), store.schema())
                .validate();
        });
    }
}
