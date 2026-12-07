package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The federation encoded-{@code @key} sub-case of a {@code @nodeId}: the canonical single-id
 * {@code @key} on a {@code @node} type is a legitimate coordinate and must keep passing. A
 * {@code @nodeId} on a coordinate whose type is not {@code ID} is the store's
 * {@code NODE_ID_NOT_ID_TYPE}, pinned by its fact document.
 */
@PipelineTier
class RejectNonIdNodeIdPipelineTest {

    private static final String FEDERATION_DIRECTIVES = """
        directive @key(fields: String!, resolvable: Boolean = true) repeatable on OBJECT | INTERFACE
        """;

    @Test
    void federationNodeIdHappyPath_notRejected() {
        // The canonical single-id @key on a @node type resolves to a KeyAlternative.NodeId (the
        // rep's id is decoded by NodeIdEncoder at runtime), not the Direct path, so the encoded-key
        // refusal must not fire.
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Customer implements Node @table(name: "customer") @node @key(fields: "id") {
                id: ID! @nodeId
            }
            type Query { customer: Customer }
            """);

        assertThat(schema.diagnostics())
            .as("the federation NODE_ID happy path (single id @key on a @node type) must not be rejected")
            .noneMatch(e -> e.message().contains("@nodeId-encoded reference"));
    }
}
