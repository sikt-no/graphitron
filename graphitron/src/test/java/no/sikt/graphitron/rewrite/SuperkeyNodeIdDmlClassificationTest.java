package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.DmlWriteField;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.Returning;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static no.sikt.graphitron.rewrite.DmlWriteReads.updateRowsOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Classification of an UPDATE over a node whose key is the primary key plus more columns (a
 * superkey), on the shape {@code graphitron-sakila-example}'s execution fixtures run: what the
 * statement filters on, what it drops, and what its {@code RETURNING} captures.
 */
@PipelineTier
class SuperkeyNodeIdDmlClassificationTest {

    private static final String SDL = """
        type InventoryUnit implements Node @table(name: "inventory") @node(keyColumns: ["inventory_id", "store_id"]) {
            id: ID! @nodeId
            storeId: Int! @field(name: "store_id")
        }
        input InventoryUnitUpdateInput { id: ID! @nodeId(typeName: "InventoryUnit") storeId: Int @field(name: "store_id") }
        type InventoryUnitsPayload { inventoryUnits: [InventoryUnit!] }
        type Query { x: String }
        type Mutation {
            updateInventoryUnits(in: [InventoryUnitUpdateInput!]!): InventoryUnitsPayload @mutation(typeName: UPDATE)
        }
        """;

    private static final GraphitronSchema SCHEMA = TestSchemaHelper.buildSchema(SDL);

    private static Returning returningOf(String field) {
        return switch (SCHEMA.field("Mutation", field)) {
            case MutationField.MutationDmlRecordField f -> f.returning();
            case MutationField.MutationBulkDmlRecordField f -> f.returning();
            default -> throw new AssertionError("not a record carrier: " + field);
        };
    }

    private static List<String> sqlNames(List<ColumnRef> columns) {
        return columns.stream().map(ColumnRef::sqlName).toList();
    }

    @Test
    void superkeyUpdatePayload_capturesThePrimaryKeyAlone() {
        // InventoryUnit's id needs store_id, but an UPDATE payload re-reads its rows by primary
        // key, so it captures no more.
        assertThat(sqlNames(returningOf("updateInventoryUnits").primaryKey())).containsExactly("inventory_id");
    }

    @Test
    void superkeyUpdate_filtersOnThePrimaryKeyAndDropsTheRest() {
        var updateRows = updateRowsOf((DmlWriteField) SCHEMA.field("Mutation", "updateInventoryUnits"));
        assertThat(updateRows.keyColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("inventory_id");
        assertThat(updateRows.droppedColumns()).singleElement().satisfies(kc -> {
            assertThat(kc.targetColumn().sqlName()).isEqualTo("store_id");
            assertThat(kc.decodeSlot()).isEqualTo(1);
        });
        assertThat(updateRows.setColumns()).extracting(s -> s.sdlFieldName()).containsExactly("storeId");
    }
}
