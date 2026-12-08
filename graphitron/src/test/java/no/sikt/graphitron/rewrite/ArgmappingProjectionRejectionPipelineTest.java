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
 * The one {@code argMapping} refusal the store does not state: at a path-step {@code @condition} no
 * GraphQL argument is in scope, so the walk refuses the head before the tail is read, and that refusal
 * fails the build.
 *
 * <p>The rest is claimed in fact documents: a path naming no key column
 * ({@code defects/node-id-column-unnamed}), an unknown key column at each site that spells an
 * argMapping ({@code defects/argmapping-key-column-unresolved}), a key column a parameter cannot take
 * ({@code defects/routine-node-id-slot}), an ID filling a write routine's Integer parameter with no
 * decode ({@code defects/value-slot-misfit}, its near miss {@code scenarios/routine-write}'s
 * {@code Mutation.rentFilmByInput}), and what each binding opening past what it bound is judged
 * ({@code defects/argmapping-projection-defect}).
 */
@PipelineTier
class ArgmappingProjectionRejectionPipelineTest {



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
