package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.UpdateRows;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.rewrite.DmlWriteReads.updateRowsOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @nodeId(typeName: T)} leaf on a DML input, a filter input or a filter argument, where
 * {@code T} is a node this subgraph does not resolve, {@code @node(resolvable: false)}, over a table
 * carrying catalog node metadata. It is a node like any other, so the leaf decodes against its id
 * through the {@code decode<T>} helper named for it; which helpers {@code NodeIdEncoder} carries is
 * {@code NodeIdEncoderQueryTest}'s.
 *
 * <p>Fixture: {@code idreffixture.studieprogram} carries metadata (type id {@code Studieprogram},
 * key {@code studieprogram_id}), and {@code studierett} has two non-key foreign keys to it, the
 * shape of a child table pointing twice at a code table owned by another subgraph.
 */
@PipelineTier
class TableOnlyNodeIdLeafPipelineTest {

    private static final String STUDIEPROGRAM = """
        type Studieprogram @table(name: "studieprogram") @node(resolvable: false) {
            kode: String @field(name: "studieprogram_id")
        }
        type Studierett @table(name: "studierett") { studierettId: Int @field(name: "studierett_id") }
        """;

    @Test
    void filterInputField_scalarId() {
        var schema = TestSchemaHelper.buildSchema(STUDIEPROGRAM + """
            input StudierettFilter { studieprogram: ID @nodeId(typeName: "Studieprogram")
                @reference(path: [{key: "studierett_studieprogram_id_fkey"}]) }
            type Query { studieretter(filter: StudierettFilter): [Studierett!]! }
            """);

        assertClassifies(schema, "Query", "studieretter");
    }

    @Test
    void filterInputField_idList() {
        var schema = TestSchemaHelper.buildSchema(STUDIEPROGRAM + """
            input StudierettFilter { studieprogrammer: [ID!] @nodeId(typeName: "Studieprogram")
                @reference(path: [{key: "studierett_studieprogram_id_fkey"}]) }
            type Query { studieretter(filter: StudierettFilter): [Studierett!]! }
            """);

        assertClassifies(schema, "Query", "studieretter");
    }

    @Test
    void topLevelFilterArgument_idList() {
        var schema = TestSchemaHelper.buildSchema(STUDIEPROGRAM + """
            type Query {
                studieretter(studieprogrammer: [ID!] @nodeId(typeName: "Studieprogram")
                    @reference(path: [{key: "studierett_registrar_studieprogram_fkey"}])): [Studierett!]!
            }
            """);

        assertClassifies(schema, "Query", "studieretter");
    }

    @Test
    void aStubPinningItsTypeIdDecodesAgainstThatId() {
        var schema = TestSchemaHelper.buildSchema("""
            type Studieprogram @table(name: "studieprogram") @node(typeId: "SP", resolvable: false) {
                kode: String @field(name: "studieprogram_id")
            }
            type Studierett @table(name: "studierett") { studierettId: Int @field(name: "studierett_id") }
            input StudierettFilter { studieprogram: ID @nodeId(typeName: "Studieprogram")
                @reference(path: [{key: "studierett_studieprogram_id_fkey"}]) }
            type Query { studieretter(filter: StudierettFilter): [Studierett!]! }
            """);

        assertClassifies(schema, "Query", "studieretter");
    }

    @Test
    void aNodeThisSubgraphDoesNotResolveIsANode() {
        var schema = TestSchemaHelper.buildSchema(STUDIEPROGRAM + """
            type Query { studieprogrammer: [Studieprogram!]! }
            """);

        // That this subgraph does not resolve it is the store's graphitron_node.resolvable, which
        // the fact document defects/node-stub.graphqls pins.
        assertThat(schema.type("Studieprogram"))
            .isInstanceOf(no.sikt.graphitron.rewrite.model.GraphitronType.NodeType.class);
    }

    private static void assertClassifies(GraphitronSchema schema, String type, String field) {
        assertThat(schema.field(type, field)).as(type + "." + field)
            .isNotNull()
            .isNotInstanceOf(UnclassifiedField.class);
        assertThat(TestSchemaHelper.diagnosticMessages(schema)).doesNotContain("is not a node type");
    }
}
