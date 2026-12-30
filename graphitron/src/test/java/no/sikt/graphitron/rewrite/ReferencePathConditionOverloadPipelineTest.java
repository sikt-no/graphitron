package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A condition hop on a {@code @reference} path picks its method among the overloads the generated
 * call can reach; an overload the call cannot reach is no candidate, so it never makes the
 * condition ambiguous.
 */
@PipelineTier
class ReferencePathConditionOverloadPipelineTest {

    private static final String OVERLOADED_CONDITION =
        "{className: \"no.sikt.graphitron.rewrite.TestConditionStub\", method: \"overloadedPathCondition\"}";

    @Test
    void referencePathCondition_anOverloadTheCallCannotReachIsNoCandidate() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { filmId: Int @field(name: "film_id") }
            type Language @table(name: "language") {
              films: [Film!]! @reference(path: [{condition: %s}])
            }
            type Query { language: Language }
            """.formatted(OVERLOADED_CONDITION));
        assertThat(schema.field("Language", "films")).isNotInstanceOf(UnclassifiedField.class);
    }
}
