package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.rewrite.TypeFetcherRenderTestSupport;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * A condition-only filter input (no {@code @nodeId}/key fields) used as the {@code filter:} argument
 * of a reference/list child field must generate its fetchers. A same-table field with no path, which
 * once reached the renderer as an empty join path, is now refused at classification, its filter
 * notwithstanding. A filter mixing a {@code @nodeId} field with an override {@code @condition} is the
 * fact document {@code scenarios/inline-read-narrowing}.
 *
 * <p>Uses the {@code nodeidfixture} jOOQ catalog so the composite-key {@code Bar} NodeType
 * (PK {@code (id_1, id_2)}, FK {@code bar_id_1_fkey} → {@code baz}) is reachable from SDL.
 */
@PipelineTier
class NodeIdReferenceFilterPipelineTest {

    private static final RunContext FIXTURE_CTX = new RunContext(
        List.of(), Path.of(""), "NodeIdReferenceFilterPipelineTest", Path.of(""),
        DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE
    );

    private static final String CONDITION_ONLY_INPUT = """
        input BarFilter {
            cityNames: String @condition(condition: {className: "no.sikt.graphitron.rewrite.TestConditionStub", method: "argCondition"}, override: true)
        }
        """;

    @Test
    void inlineReferenceField_conditionOnlyFilter_generatesWithRealFk() {
        // Part B regression guard: a condition-only filter on a real-FK @reference generates fine
        // (green before the Part A wiring landed; pins that adding it did not regress it).
        var sdl = CONDITION_ONLY_INPUT + """
            type Bar implements Node @table(name: "bar") @node { id: ID! name: String }
            type Baz implements Node @table(name: "baz") @node {
                id: ID! @nodeId
                bars(filter: BarFilter): [Bar!] @reference(path: [{key: "bar_id_1_fkey"}])
            }
            type Query { baz: Baz }
            """;
        var schema = TestSchemaHelper.buildSchema(sdl, FIXTURE_CTX);

        // The fetchers leg only: a capture here does not read TestConditionStub
        // (CODE_REFERENCE_CLASS_NOT_READ), so the store refuses the schema and has no projection unit
        // to render for it.
        assertThatCode(() -> TypeFetcherRenderTestSupport.generate(schema, DEFAULT_OUTPUT_PACKAGE))
            .doesNotThrowAnyException();
    }
}
