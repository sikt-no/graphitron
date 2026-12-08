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
 * <p>The ordinary binding over the same shape, which keeps the gate from passing because everything
 * fails, is {@code scenarios/routine-write}'s {@code Mutation.rentFilmByInput}, which the population
 * generates clean.
 *
 * <p>What a fact document already claims is not repeated here: a path naming no key column
 * ({@code defects/node-id-column-unnamed}), an unknown key column at each site that spells an
 * argMapping, a field or argument or input-field {@code @condition}, a {@code @routine} and a
 * {@code @service} ({@code defects/argmapping-key-column-unresolved}), and a key column a parameter
 * cannot take, at a root {@code @routine} ({@code defects/routine-node-id-slot}) and at a
 * {@code @condition} ({@code defects/argmapping-key-column-unresolved}).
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


    // ===== The widening's blast radius: one case per ArgBindingMap.of call site =====

    /**
     * The path-step {@code @condition}, the one call site spelling an argMapping that resolves
     * against an empty slot map. No head can name a slot there, so the widened tail is never reached and no binding is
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
