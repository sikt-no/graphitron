package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A split-delivered field whose return type is bound to its parent's table, with no
 * {@code @reference}, has an empty path and so no parent correlation, which the store refuses
 * before the walk runs. The remedies classify: the primary-key {@code @reference} batches on the
 * parent's own key, and a {@code condition:} states the correlation.
 */
@PipelineTier
class SplitQuerySameTableRejectionPipelineTest {

    private static final String DETAILS = """
        type FilmDetails @table(name: "film") { description: String }
        """;

    @Test
    void conditionReferenceRemedy_classifiesAsParentAnchoredBatch() {
        var schema = TestSchemaHelper.buildSchema(DETAILS + """
            type Film @table(name: "film") {
                title: String
                details: FilmDetails @splitQuery @reference(path: [
                    {condition: {className: "no.sikt.graphitron.rewrite.TestConditionStub", method: "join"}}
                ])
            }
            type Query { films: [Film!]! }
            """);

        assertThat(schema.field("Film", "details"))
            .isInstanceOfSatisfying(ChildField.BatchedTableField.class, f ->
                assertThat(f.parentCorrelation()).isInstanceOf(ParentCorrelation.OnParentJoin.class));
    }

    @Test
    void nestingRemedy_classifiesAsNestingField() {
        var schema = TestSchemaHelper.buildSchema("""
            type FilmDetails { description: String }
            type Film @table(name: "film") {
                title: String
                details: FilmDetails
            }
            type Query { films: [Film!]! }
            """);

        assertThat(schema.field("Film", "details")).isInstanceOf(ChildField.NestingField.class);
    }

    @Test
    void primaryKeyReferenceRemedy_classifiesAsABatchOnTheParentsKey() {
        var schema = TestSchemaHelper.buildSchema(DETAILS + """
            type Film @table(name: "film") {
                title: String
                details: FilmDetails @splitQuery @reference(path: [{key: "film_pkey"}])
            }
            type Query { films: [Film!]! }
            """);

        assertThat(schema.field("Film", "details"))
            .isInstanceOfSatisfying(ChildField.BatchedTableField.class, f -> {
                assertThat(f.parentCorrelation()).isInstanceOf(ParentCorrelation.OnFkSlots.class);
                assertThat(f.sourceKey().columns()).extracting(c -> c.sqlName()).containsExactly("film_id");
            });
    }
}
