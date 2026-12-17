package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.ColumnWriteBound;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.LengthCheck;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.OperationMember;
import no.sikt.graphitron.rewrite.model.WrittenCell;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline-tier coverage of the column-length check on DML carriers: which written cells
 * {@link ColumnWriteBound} marks {@link ColumnWriteBound.Length}, what
 * {@link OperationMember.Write.Dml#writtenCells()} reads off each write plan, how
 * {@link no.sikt.graphitron.rewrite.model.DmlWriteField#lengthCheck()} combines that with the error
 * channel (and its {@link LengthCheck.Sink}). The walk classifies UPDATE; an INSERT and a DELETE are
 * the store's whole, and so is the {@code dml-write-length-unrouted} advisory, which the
 * {@code scenarios/write-length-unrouted} fact document pins for every verb, a DELETE writing no
 * column and drawing none. The generated check
 * itself is exercised at the execution tier against PostgreSQL.
 */
@PipelineTier
class DmlWriteLengthCheckClassificationTest {

    private static final String VALIDATION_ERROR = """
        type FilmInvalid @error(handlers: [{handler: VALIDATION}]) { path: [String!]! message: String! }
        union FilmError = FilmInvalid
        """;
    private static final String DATABASE_ERROR = """
        type FilmDbError @error(handlers: [{handler: DATABASE, sqlState: "22001"}]) { path: [String!]! message: String! }
        union FilmError = FilmDbError
        """;

    private static GraphitronSchema updateFilm(String errorTypes, String errorsField, String inputBody) {
        return TestSchemaHelper.buildSchema(errorTypes + """
            type Film @table(name: "film") { title: String }
            input FilmUpdateInput { %s }
            type FilmPayload { film: Film %s }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE, table: "film") }
            """.formatted(inputBody, errorsField));
    }

    private static final String FILM_UPDATE_INPUT =
        "filmId: Int! @field(name: \"film_id\") title: String languageId: Int @field(name: \"language_id\") description: String";

    private static List<String> paths(List<WrittenCell> cells) {
        return cells.stream().map(c -> String.join(".", c.inputPath())).toList();
    }

    private static GraphitronField classified(GraphitronSchema schema, String field) {
        GraphitronField f = schema.field("Mutation", field);
        if (f instanceof GraphitronField.UnclassifiedField u) {
            throw new AssertionError(field + " did not classify: " + u.rejection().message());
        }
        return f;
    }

    private static MutationField.MutationDmlRecordField recordField(GraphitronSchema schema, String field) {
        return (MutationField.MutationDmlRecordField) classified(schema, field);
    }
}
