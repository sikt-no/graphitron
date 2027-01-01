package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code @record} is deprecated and never read: reflection on the producer gives a type its class.
 * These pin that a type carrying it classifies as it would without it, whatever stands beside the
 * directive. The warning it draws is the {@code redundant-record-directive} rule's, pinned by the
 * fact document {@code scenarios/lint-ignored-directives}.
 */
@PipelineTier
class RecordDirectiveIgnoredTest {

    @Test
    void tableWithRecordOnInput_classifies() {
        // Neither directive gives an input its class: the service's parameter does.
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node { id: ID! }
            input FilmInput
                @table(name: "film")
                @record(record: {className: "no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord"})
            { filmId: ID! @nodeId(typeName: "Film") }
            type Query {
                modifyFilm(in: FilmInput!): String
                    @service(service: {className: "no.sikt.graphitron.rewrite.TestServiceStub", method: "modifyFilmRecord"})
            }
            """);

        assertThat(schema.type("FilmInput"))
            .as("the type classifies; @table decides nothing on an input")
            .isNotInstanceOf(GraphitronType.UnclassifiedType.class);
    }

    @Test
    void tableObjectWithRecord_recordIgnored_staysTableBackedNotConflict() {
        // Precedence: @record co-located with @table is not a DirectiveConflict; @table wins and
        // @record is ignored, so the type classifies table-backed rather than demoting to
        // UnclassifiedType. Reached via Query.c so the field-first walk classifies it; an
        // unreachable type is pruned, not classified.
        var schema = TestSchemaHelper.buildSchema("""
            type Query { c: Conflicted }
            type Conflicted @table(name: "film") @record(record: {className: "no.sikt.graphitron.rewrite.TestDtoStub"}) {
                title: String
            }
            """);

        assertThat(schema.type("Conflicted")).isNotInstanceOf(GraphitronType.UnclassifiedType.class);
    }

    @Test
    void recordOnErrorType_staysErrorType() {
        // D1 precedence: @record co-located with @error is not a conflict; @error wins and @record is
        // silently ignored. The type stays ErrorType.
        var schema = TestSchemaHelper.buildSchema("""
            type RecordIgnoredError
                @error(handlers: [{handler: VALIDATION}])
                @record(record: {className: "java.lang.Object"}) {
                path: [String!]!
                message: String!
            }
            type Query { err: RecordIgnoredError }
            """);

        assertThat(schema.type("RecordIgnoredError")).isInstanceOf(GraphitronType.ErrorType.class);
    }

    @Test
    void unreachableRecordType_noBinding() {
        // A type carrying @record that no producer reaches has no backing class to bind to (@record
        // drives no binding) and is left unclassified.
        var schema = TestSchemaHelper.buildSchema("""
            type FilmDetails @record(record: {className: "no.sikt.graphitron.codereferences.dummyreferences.DummyRecord"}) {
                title: String
            }
            type Query { x: String }
            """);

        assertThat(schema.type("FilmDetails")).isNull();
    }
}
