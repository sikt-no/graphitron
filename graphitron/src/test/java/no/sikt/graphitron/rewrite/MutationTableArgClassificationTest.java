package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.model.MutationField.MutationBulkDmlRecordField;
import no.sikt.graphitron.rewrite.model.MutationField.DmlTableField;
import no.sikt.graphitron.rewrite.model.MutationField.MutationDmlRecordField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;
import static no.sikt.graphitron.rewrite.DmlWriteReads.updateArgOf;
import static no.sikt.graphitron.rewrite.DmlWriteReads.updateRowsOf;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * The field-relative DML write-target precedence. For INSERT and UPDATE it pins the two-rung lattice: the return-derived rung (preferred),
 * then {@code @mutation(table:)} (the encoded-ID / scalar-return shape), with the must-agree
 * cross-check between the rungs. INSERT and UPDATE share one resolver, so the cross-check
 * semantics are identical across the two verbs.
 */
@PipelineTier
class MutationTableArgClassificationTest {

    /**
     * Cases whose ids resolve against the write target's {@code @node}. The default Sakila catalog is plain jOOQ-generated and
     * carries no NodeId metadata, so those cases use the {@code nodeidfixture} catalog where {@code Baz}
     * (single {@code id} PK) and {@code Bar} (composite {@code id_1, id_2} PK) are hand-instrumented,
     * mirroring {@code MutationDmlNodeIdClassificationTest}.
     */
    private static final RunContext NODEID_CTX = new RunContext(
        List.of(),
        Path.of(""), "MutationTableArgClassificationTest",
        Path.of(""),
        "fake.code.generated",
        DEFAULT_JOOQ_PACKAGE
    );

    @Test
    void mutationTableArg_namesTheDeleteWriteTarget() {
        // A DELETE with a bare ID return classifies because @mutation(table:) names the write
        // target; the input carries no table fact of its own.
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId filmId: Int! @field(name: "film_id") }
            input FilmDeleteInput { filmId: Int! @field(name: "film_id") }
            type Query { x: String }
            type Mutation { deleteFilm(in: FilmDeleteInput!): ID @mutation(typeName: DELETE, table: "film") }
            """);
        assertThat(schema.field("Mutation", "deleteFilm"))
            .as("@mutation(table:) on DELETE names the write target and the store owns the field")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField.class);
        assertThat(validate(schema))
            .extracting(ValidationError::message)
            .as("the field-relative DELETE write target raises no error against the mutation or its input")
            .noneMatch(m -> m.contains("deleteFilm") || m.contains("FilmDeleteInput") || m.contains("write target"));
    }

    @Test
    void mutationTableArg_onInsert_classifiesViaRung2() {
        // INSERT is in TABLE_ARG_SUPPORTED_VERBS: @mutation(table:) is the rung-2 write target for
        // the encoded-ID / scalar-return shape whose return names no table. No @table on the input.
        var schema = TestSchemaHelper.buildSchema("""
            type Bar implements Node @table(name: "bar") @node { id: ID! @nodeId name: String }
            input BarInput { name: String }
            type Query { x: String }
            type Mutation { createBar(in: BarInput!): ID @mutation(typeName: INSERT, table: "bar") }
            """, NODEID_CTX);
        assertThat(schema.field("Mutation", "createBar"))
            .as("@mutation(table:) on INSERT names the write target and the store owns the field")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField.class);
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void mutationTableArg_onUpdate_classifiesViaRung2() {
        // UPDATE is in TABLE_ARG_SUPPORTED_VERBS: @mutation(table:) is the rung-2 write target for
        // the encoded-ID / scalar-return shape whose return names no table. No @table on the input.
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId filmId: Int! @field(name: "film_id") title: String }
            input FilmInput { filmId: Int! @field(name: "film_id") title: String }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmInput!): ID @mutation(typeName: UPDATE, table: "film") }
            """);
        assertThat(schema.field("Mutation", "updateFilm"))
            .as("@mutation(table:) on UPDATE names the rung-2 write target and classifies")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.MutationField.DmlTableField.class);
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void validatorMirror_nonOverrideUnboundField_rejectsOnTheFieldDerivedPath() {
        // Validator-bypass pin: a @condition(override: false) field with no resolving column is a
        // validator-side input-field rejection. Input fields are resolved per consuming field
        // (never in a registry type walk), so without the call-site mirror
        // (GraphitronSchemaValidator.collectInputFieldRejections) the rule would slip through.
        String fieldDerivedSdl = """
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId filmId: Int! @field(name: "film_id") }
            input FilmUpdateInput {
              filmId: Int! @field(name: "film_id")
              title: String
              syntheticName: String
                @condition(condition: {className: "no.sikt.graphitron.rewrite.TestConditionStub", method: "syntheticNameCondition"}, override: false)
            }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmUpdateInput!): ID @mutation(typeName: UPDATE, table: "film") }
            """;

        assertThat(validate(TestSchemaHelper.buildSchema(fieldDerivedSdl)))
            .extracting(ValidationError::message)
            .as("field-derived path surfaces the @condition(override: false) rule")
            .anyMatch(m -> m.contains("syntheticName") && m.contains("@condition(override: false)"));
    }

    // ===== INSERT write target derived from the return type =====
    //
    // The INSERT lattice: rung 1 (the return's own @table, preferred), rung 2 (@mutation(table:)),
    // with the must-agree cross-check. An INSERT whose return names the write target (a @table
    // return, or a carrier payload's @table-element data field) needs nothing else.

    @Test
    void insertPayload_bulk_returnDerived_classifies() {
        // A bulk payload-returning INSERT (list input, list @table-element data field): the
        // payload's data field derives the write target; the input needs no directive.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmsPayload { films: [Film!] }
            type Query { x: String }
            input FilmInput {
              title: String
            }
            type Mutation { createFilms(in: [FilmInput!]!): FilmsPayload @mutation(typeName: INSERT) }
            """);

        assertThat(schema.field("Mutation", "createFilms"))
            .as("the store owns an INSERT whose payload's data field names the write target")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField.class);
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void insertPayload_single_returnDerived_classifies() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmPayload { film: Film }
            type Query { x: String }
            input FilmInput {
              title: String
            }
            type Mutation { createFilm(in: FilmInput!): FilmPayload @mutation(typeName: INSERT) }
            """);

        assertThat(schema.field("Mutation", "createFilm"))
            .as("the store owns an INSERT whose payload's data field names the write target")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField.class);
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void insertDirectTableReturn_returnDerived_classifies() {
        // A direct @table return (createFilm(...): Film) names the write target on the return type.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type Query { x: String }
            input FilmInput {
              title: String
            }
            type Mutation { createFilm(in: FilmInput!): Film @mutation(typeName: INSERT) }
            """);

        assertThat(schema.field("Mutation", "createFilm"))
            .as("the store owns an INSERT whose @table return names the write target")
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField.class);
        assertThat(schema.diagnostics()).isEmpty();
    }

    // ===== UPDATE write target derived from the return type =====
    //
    // The UPDATE lattice is the INSERT lattice (they share resolveReturnCapableWriteTarget):
    // rung 1 (the return's own @table, preferred), rung 2 (@mutation(table:)), with the
    // must-agree cross-check. Assertions read the classified-model carriers (InputArgRef,
    // UpdateRows), never a string diff of emitted bodies.

    @Test
    void updateDirectTableReturn_returnDerived_classifies() {
        // A direct @table return (updateFilm(...): Film) names the write target on the return
        // type. The input covers the film PK (film_id) so the walker's PK-or-UK identification
        // succeeds.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { filmId: Int! @field(name: "film_id") title: String }
            type Query { x: String }
            input FilmUpdateInput {
              filmId: Int! @field(name: "film_id")
              title: String @field(name: "title")
            }
            type Mutation { updateFilm(in: FilmUpdateInput!): Film @mutation(typeName: UPDATE) }
            """);

        var mut = (DmlTableField) schema.field("Mutation", "updateFilm");
        assertThat(updateArgOf(mut).table().tableName())
            .as("the write target derives from the @table return type")
            .isEqualTo("film");
        assertThat(updateRowsOf(mut))
            .as("the walker produced the SET/WHERE carrier against the derived table")
            .isNotNull();
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void updatePayload_single_returnDerived_classifies() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { filmId: Int! @field(name: "film_id") title: String }
            type FilmPayload { film: Film }
            type Query { x: String }
            input FilmUpdateInput {
              filmId: Int! @field(name: "film_id")
              title: String @field(name: "title")
            }
            type Mutation { updateFilmPayload(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE) }
            """);

        var mut = (MutationDmlRecordField) schema.field("Mutation", "updateFilmPayload");
        assertThat(updateArgOf(mut).table().tableName())
            .as("the write target derives from the payload's @table data field")
            .isEqualTo("film");
        assertThat(updateRowsOf(mut)).isNotNull();
        assertThat(schema.diagnostics()).isEmpty();
    }

    @Test
    void updatePayload_bulk_returnDerived_classifies() {
        // A bulk payload-returning UPDATE (list input, list @table-element data field).
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { filmId: Int! @field(name: "film_id") title: String }
            type FilmsPayload { films: [Film!] }
            type Query { x: String }
            input FilmUpdateInput {
              filmId: Int! @field(name: "film_id")
              title: String @field(name: "title")
            }
            type Mutation { updateFilms(in: [FilmUpdateInput!]!): FilmsPayload @mutation(typeName: UPDATE) }
            """);

        var mut = (MutationBulkDmlRecordField) schema.field("Mutation", "updateFilms");
        assertThat(updateArgOf(mut).table().tableName())
            .as("the write target derives from the payload's @table-element data field")
            .isEqualTo("film");
        assertThat(mut.write().listInput()).isTrue();
        assertThat(updateRowsOf(mut)).isNotNull();
        assertThat(schema.diagnostics()).isEmpty();
    }
}
