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
 * channel (and its {@link LengthCheck.Sink}). The walk classifies UPDATE and DELETE; an INSERT is the
 * store's whole, and so is the {@code dml-write-length-unrouted} advisory, which the
 * {@code scenarios/write-length-unrouted} fact document pins for both verbs. The generated check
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

    @Test
    void updateWithValidationMember_checksTheBoundedCell() {
        var schema = updateFilm(VALIDATION_ERROR, "errors: [FilmError]", FILM_UPDATE_INPUT);
        var f = recordField(schema, "updateFilm");

        var title = f.write().writtenCells().stream()
            .filter(c -> c.inputPath().equals(List.of("title"))).findFirst().orElseThrow();
        assertThat(title.bound()).isEqualTo(new ColumnWriteBound.Length(255));
        assertThat(title.column().sqlName()).isEqualTo("title");
        // An int column and a text column (no declared length) carry no bound.
        assertThat(f.write().writtenCells()).filteredOn(c -> !c.inputPath().equals(List.of("title")))
            .extracting(WrittenCell::bound).containsOnly(ColumnWriteBound.Unbounded.INSTANCE);
        assertThat(f.lengthCheck()).isInstanceOfSatisfying(LengthCheck.Checked.class, c -> {
            assertThat(c.bounded()).containsExactly(title);
            assertThat(c.sink()).isEqualTo(LengthCheck.Sink.CHANNEL);
        });
    }

    @Test
    void updateWithoutValidationMember_isUnrouted() {
        var schema = updateFilm(DATABASE_ERROR, "errors: [FilmError]", FILM_UPDATE_INPUT);
        var f = recordField(schema, "updateFilm");

        assertThat(f.lengthCheck()).isInstanceOfSatisfying(LengthCheck.Unrouted.class,
            u -> assertThat(paths(u.bounded())).containsExactly("title"));
    }

    @Test
    void payloadWithoutErrorsField_isCheckedTopLevel() {
        var schema = updateFilm("", "", FILM_UPDATE_INPUT);
        var f = recordField(schema, "updateFilm");

        assertThat(f.lengthCheck()).isInstanceOfSatisfying(LengthCheck.Checked.class, c -> {
            assertThat(paths(c.bounded())).containsExactly("title");
            assertThat(c.sink()).isEqualTo(LengthCheck.Sink.TOP_LEVEL);
        });
    }

    @Test
    void directReturnUpdate_isCheckedTopLevel_directReturnDelete_isNone() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId title: String }
            input FilmUpdateInput { filmId: Int! @field(name: "film_id") title: String }
            input FilmDeleteInput { filmId: Int! @field(name: "film_id") }
            type Query { x: String }
            type Mutation {
                updateFilm(in: FilmUpdateInput!): Film @mutation(typeName: UPDATE)
                deleteFilm(in: FilmDeleteInput!): ID @mutation(typeName: DELETE, table: "film")
            }
            """);

        var f = (MutationField.DmlTableField) classified(schema, "updateFilm");
        assertThat(f.errorChannel()).isEmpty();
        assertThat(f.lengthCheck()).isInstanceOfSatisfying(LengthCheck.Checked.class, c -> {
            assertThat(paths(c.bounded())).containsExactly("title");
            assertThat(c.sink()).isEqualTo(LengthCheck.Sink.TOP_LEVEL);
        });
        var delete = (MutationField.DmlTableField) classified(schema, "deleteFilm");
        assertThat(delete.lengthCheck()).isEqualTo(LengthCheck.None.INSTANCE);
    }

    @Test
    void update_writesTheSetCellsAndNotTheKey() {
        var schema = TestSchemaHelper.buildSchema(VALIDATION_ERROR + """
            type Film @table(name: "film") { title: String }
            input FilmUpdateInput { filmId: Int! @field(name: "film_id") title: String }
            type FilmPayload { film: Film errors: [FilmError] }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE, table: "film") }
            """);
        var f = recordField(schema, "updateFilm");

        assertThat(paths(f.write().writtenCells())).containsExactly("title");
        assertThat(f.write().whereKeyColumns()).extracting(k -> k.sdlFieldName()).containsExactly("filmId");
        assertThat(f.lengthCheck()).isInstanceOf(LengthCheck.Checked.class);
    }

    @Test
    void updateSetColumn_carriesTheBoundDecidedOnItsCarrier() {
        // SetColumn never decides a bound (UpdateRowsWalkerTest pins that it copies its carrier's),
        // so a Length here is the one BuildContext.writeBound minted on the title carrier.
        var schema = TestSchemaHelper.buildSchema(VALIDATION_ERROR + """
            type Film @table(name: "film") { title: String }
            input FilmUpdateInput { filmId: Int! @field(name: "film_id") title: String }
            type FilmPayload { film: Film errors: [FilmError] }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE, table: "film") }
            """);
        var f = recordField(schema, "updateFilm");
        var update = (OperationMember.Write.Update) f.write();

        assertThat(update.updateRows().setColumns()).singleElement()
            .satisfies(sc -> assertThat(sc.bound()).isEqualTo(new ColumnWriteBound.Length(255)));
    }

    @Test
    void delete_writesNothing() {
        var schema = TestSchemaHelper.buildSchema(DATABASE_ERROR + """
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId title: String }
            input FilmDeleteInput { filmId: Int! @field(name: "film_id") }
            type FilmPayload { id: ID @nodeId(typeName: "Film") errors: [FilmError] }
            type Query { x: String }
            type Mutation { deleteFilm(in: FilmDeleteInput!): FilmPayload @mutation(typeName: DELETE, table: "film") }
            """);
        var f = recordField(schema, "deleteFilm");

        assertThat(f.write().writtenCells()).isEmpty();
        assertThat(f.lengthCheck()).isEqualTo(LengthCheck.None.INSTANCE);
    }

    @Test
    void nestedLeaf_keepsItsBoundAndItsPath_onUpdate() {
        var schema = TestSchemaHelper.buildSchema(VALIDATION_ERROR + """
            type Film @table(name: "film") { title: String }
            input FilmNames { title: String }
            input FilmUpdateInput { filmId: Int! @field(name: "film_id") names: FilmNames }
            type FilmPayload { film: Film errors: [FilmError] }
            type Query { x: String }
            type Mutation {
                updateFilm(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE, table: "film")
            }
            """);
        assertThat(recordField(schema, "updateFilm").lengthCheck()).isInstanceOfSatisfying(LengthCheck.Checked.class, c ->
            assertThat(c.bounded()).singleElement().satisfies(cell -> {
                assertThat(cell.inputPath()).containsExactly("names", "title");
                assertThat(cell.bound()).isEqualTo(new ColumnWriteBound.Length(255));
            }));
        var update = (OperationMember.Write.Update)
            (recordField(schema, "updateFilm")).write();
        assertThat(update.updateRows().setColumns()).singleElement()
            .satisfies(sc -> assertThat(sc.extraction()).isInstanceOf(CallSiteExtraction.NestedInputField.class));
    }

    @Test
    void bulkCarrier_derivesTheSameCheckAsItsSingleRowTwin() {
        var schema = TestSchemaHelper.buildSchema(VALIDATION_ERROR + """
            type Film @table(name: "film") { title: String }
            input FilmUpdateInput { %s }
            type FilmPayload { film: Film errors: [FilmError] }
            type FilmsPayload { films: [Film!] errors: [FilmError] }
            type Query { x: String }
            type Mutation {
                updateFilm(in: FilmUpdateInput!): FilmPayload @mutation(typeName: UPDATE, table: "film")
                updateFilms(in: [FilmUpdateInput!]!): FilmsPayload @mutation(typeName: UPDATE, table: "film")
            }
            """.formatted(FILM_UPDATE_INPUT));
        var single = recordField(schema, "updateFilm");
        var bulk = (MutationField.MutationBulkDmlRecordField) classified(schema, "updateFilms");

        assertThat(bulk.lengthCheck()).isInstanceOfSatisfying(LengthCheck.Checked.class,
                c -> assertThat(c.sink()).isEqualTo(LengthCheck.Sink.CHANNEL))
            .isEqualTo(single.lengthCheck());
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
