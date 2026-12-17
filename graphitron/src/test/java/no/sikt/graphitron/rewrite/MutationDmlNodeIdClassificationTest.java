package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.model.MutationField;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static no.sikt.graphitron.rewrite.DmlWriteReads.updateRowsOf;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import no.sikt.graphitron.model.diagnostics.MatchedKey;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.UpdateRowsError;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * Phase 1 mutation classifier coverage that depends on KjerneJooqGenerator-synthesised NodeId
 * metadata ({@code __NODE_TYPE_ID} / {@code __NODE_KEY_COLUMNS} on the table class). The default
 * Sakila test catalog is plain jOOQ-generated and does not carry these constants, so these cases
 * use the {@code nodeidfixture} catalog where {@code Bar} is hand-instrumented with both a
 * single-key path and a composite-key path (id_1, id_2) for the same fixture table.
 */
@PipelineTier
class MutationDmlNodeIdClassificationTest {

    private static final RunContext NODEID_CTX = new RunContext(
        List.of(),
        Path.of(""), "MutationDmlNodeIdClassificationTest",
        Path.of(""),
        "fake.code.generated",
        DEFAULT_JOOQ_PACKAGE
    );

    // ===== FK-target @nodeId input fields on @mutation UPDATE =====
    //
    // An ID input field carrying @nodeId(typeName:) for an FK-target NodeType is admitted on
    // UPDATE (an INSERT or a DELETE is the store's whole); UPSERT is refused outright. The carrier classifies as
    // InputField.ColumnBackedReferenceField whose FilterBinding.Local tuple is the FK child columns
    // (arity matches the target NodeType's key arity). EnumMappingResolver.buildLookupBindings
    // emits MapGroup / DecodedRecordGroup over that tuple so PK-coverage counts the reference
    // contribution.

    // ===== self-FK @nodeId @reference on @mutation UPDATE inputs =====

    // ===== straddling cross-table @nodeId reference on @mutation UPDATE inputs =====

    /**
     * The SDL every straddle case classifies from: {@code catalogue_item} keyed
     * {@code (tenant_id, item_no)} with a foreign key {@code (tenant_id, catalog_code)} to
     * {@code catalogue}, so {@code catalogueId} lifts one column into the matched key and one
     * outside it. {@code payloadTypes} and {@code mutations} are spliced in so all four
     * carrier-consuming emit shapes (direct-return and payload-returning, single-row and bulk)
     * classify from one input type.
     */
    private static String straddleSchema(String payloadTypes, String mutations) {
        return """
            type Catalogue implements Node @table(name: "catalogue") @node { id: ID! @nodeId }
            type CatalogueItem implements Node @table(name: "catalogue_item") @node {
                id: ID! @nodeId
                itemName: String @field(name: "item_name")
            }
            input UpdateCatalogueItemInput {
                id: ID! @nodeId(typeName: "CatalogueItem")
                itemName: String @field(name: "item_name")
                catalogueId: ID! @nodeId(typeName: "Catalogue")
            }
            %s
            type Query { x: String }
            type Mutation {
            %s
            }
            """.formatted(payloadTypes, mutations);
    }

    /** The partition and obligation facts every carrier-consuming emit shape must see. */
    private static void assertStraddlePartition(no.sikt.graphitron.rewrite.model.UpdateRows.Identified updateRows) {
        // WHERE: the item's own PK, both columns from `id`. The straddler pins neither.
        assertThat(updateRows.keyColumns()).extracting(k -> k.sdlFieldName() + ":" + k.targetColumn().sqlName())
            .containsExactlyInAnyOrder("id:tenant_id", "id:item_no");
        // SET: item_name plus the straddler's out-of-key column only. tenant_id is not written.
        assertThat(updateRows.setColumns()).extracting(s -> s.sdlFieldName() + ":" + s.targetColumn().sqlName())
            .containsExactlyInAnyOrder("itemName:item_name", "catalogueId:catalog_code");
        // The slot-hostile bit: catalog_code is the SECOND column of the Catalogue decode record,
        // so a positional read of the one-column SET partition would emit value1() and write the
        // decoded tenant id into catalog_code.
        assertThat(updateRows.setColumns()).filteredOn(s -> s.sdlFieldName().equals("catalogueId"))
            .singleElement().satisfies(s -> assertThat(s.decodeSlot()).isEqualTo(1));
        // tenant_id is decoded by both fields, so it carries an agreement obligation naming both.
        assertThat(updateRows.agreementObligations()).singleElement().satisfies(ob -> {
            assertThat(ob.column().sqlName()).isEqualTo("tenant_id");
            assertThat(ob.keySide().sdlFieldName()).isEqualTo("id");
            assertThat(ob.keySide().decodeSlot()).isEqualTo(0);
            assertThat(ob.referenceSide().sdlFieldName()).isEqualTo("catalogueId");
            assertThat(ob.referenceSide().decodeSlot()).isEqualTo(0);
        });
        // What an explicit null means is the second fact a consumer can silently drop, so it is
        // asserted on all four alongside the partition. Both carriers here are spelled non-null.
        assertThat(nullRuleOf(updateRows, "catalogueId"))
            .isInstanceOf(no.sikt.graphitron.rewrite.model.CarrierNullRule.OnExplicitNull.CannotArrive.class);
        assertThat(nullRuleOf(updateRows, "itemName"))
            .isInstanceOf(no.sikt.graphitron.rewrite.model.CarrierNullRule.OnExplicitNull.Clears.class);
    }

    /** The stated explicit-null rule for one SET carrier of an UPDATE carrier. */
    private static no.sikt.graphitron.rewrite.model.CarrierNullRule.OnExplicitNull nullRuleOf(
            no.sikt.graphitron.rewrite.model.UpdateRows.Identified updateRows, String sdlFieldName) {
        var rules = updateRows.nullRules().stream()
            .filter(r -> r.sdlFieldName().equals(sdlFieldName)).toList();
        assertThat(rules).as("one null rule for SET carrier '" + sdlFieldName + "'").hasSize(1);
        return rules.getFirst().rule();
    }

}
