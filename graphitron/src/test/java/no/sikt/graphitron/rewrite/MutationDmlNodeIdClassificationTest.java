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

    @Test
    void twoPlainFieldsOnOneUpdateSetColumn_rejected() {
        // The UPDATE path rejects on its own two mechanisms: two plain @field's on one SET column would
        // silently clobber in the single-row map, and the bulk VALUES-join cannot name one derived
        // column twice, which is what makes the @service path's @deprecated-alias relaxation unsound
        // here. id_1/id_2 cover the PK (the WHERE); name/alias are the colliding SET writers.
        var schema = TestSchemaHelper.buildSchema("""
            type Bar implements Node @table(name: "bar") @node(typeId: "Bar", keyColumns: ["id_1", "id_2"]) {
                id: ID! @nodeId
                name: String
            }
            input BarUpdateCollisionInput {
                idOne: Int! @field(name: "id_1")
                idTwo: Int! @field(name: "id_2")
                name: String @field(name: "name")
                alias: String @field(name: "name")
            }
            type Query { bar: Bar }
            type Mutation { updateBar(in: BarUpdateCollisionInput!): Bar @mutation(typeName: UPDATE) }
            """, NODEID_CTX);

        var f = (UnclassifiedField) schema.field("Mutation", "updateBar");
        assertThat(f.reason())
            .contains("the single-row SET map holds one value per column")
            .contains("VALUES join cannot name one derived column twice")
            .contains("column 'name'")
            .contains("'alias'");
    }

    @Test
    void nodeIdFieldInInput_keyOnly_rejectedNoSetFields() {
        var schema = TestSchemaHelper.buildSchema("""
            type Bar implements Node @table(name: "bar") @node(keyColumns: ["id_1", "id_2"]) {
                id: ID! @nodeId
                name: String
            }
            input BarInput {
                id: ID! @nodeId
            }
            type Query { x: String }
            type Mutation { updateBar(in: BarInput!): ID @mutation(typeName: UPDATE, table: "bar") }
            """, NODEID_CTX);

        var f = (UnclassifiedField) schema.field("Mutation", "updateBar");
        // The composite-NodeId key covers the PK exactly, leaving nothing to SET; the walker
        // rejects with UpdateRowsError.NoSetFields.
        assertThat(f.rejection()).isInstanceOf(
            no.sikt.graphitron.model.diagnostics.UpdateRowsError.NoSetFields.class);
        assertThat(f.reason()).contains("nothing to set");
    }

    @Test
    void ukCoveringUpdate_matchesByUniqueKey() {
        // An UPDATE whose input covers a UNIQUE key (not the PK) is identified by that UK.
        // parent_node has PK pk_id and a separate UNIQUE on alt_key.
        var updateSchema = TestSchemaHelper.buildSchema("""
            type ParentNode @table(name: "parent_node") { pkId: String! @field(name: "pk_id") }
            input UpdateParentNodeInput {
                altKey: String! @field(name: "alt_key")
                name: String @field(name: "name")
            }
            type Query { x: String }
            type Mutation { updateParentNode(in: UpdateParentNodeInput!): ParentNode @mutation(typeName: UPDATE) }
            """, NODEID_CTX);
        var upd = (MutationField.DmlTableField) updateSchema.field("Mutation", "updateParentNode");
        var updateRows = (no.sikt.graphitron.rewrite.model.UpdateRows.Identified) updateRowsOf(upd);
        assertThat(updateRows.matchedKey()).isInstanceOf(no.sikt.graphitron.model.diagnostics.MatchedKey.UniqueKey.class);
        assertThat(updateRows.matchedKey().columns()).extracting(c -> c.sqlName()).containsExactly("alt_key");
    }

    @Test
    void compositePkNodeIdLookupKey_update_admitted() {
        var schema = TestSchemaHelper.buildSchema("""
            type Bar implements Node @table(name: "bar") @node(keyColumns: ["id_1", "id_2"]) {
                id: ID! @nodeId
                name: String
            }
            input UpdateBarInput {
                id: ID! @nodeId
                name: String
            }
            type Query { x: String }
            type Mutation { updateBar(in: UpdateBarInput!): ID @mutation(typeName: UPDATE, table: "bar") }
            """, NODEID_CTX);

        // The composite-NodeId key field projects to two KeyColumn entries sharing the SDL
        // field name "id"; name falls outside the matched key and partitions to SET.
        var f = (MutationField.DmlTableField) schema.field("Mutation", "updateBar");
        var updateRows = (no.sikt.graphitron.rewrite.model.UpdateRows.Identified) updateRowsOf(f);
        assertThat(updateRows.matchedKey()).isInstanceOf(
            no.sikt.graphitron.model.diagnostics.MatchedKey.PrimaryKey.class);
        assertThat(updateRows.keyColumns()).hasSize(2);
        assertThat(updateRows.keyColumns()).extracting(k -> k.sdlFieldName()).containsOnly("id");
        assertThat(updateRows.keyColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactly("id_1", "id_2");
        assertThat(updateRows.setColumns()).hasSize(1);
        assertThat(updateRows.setColumns().get(0).sdlFieldName()).isEqualTo("name");
        assertThat(updateRows.setColumns().get(0).targetColumn().sqlName()).isEqualTo("name");
    }

    // ===== FK-target @nodeId input fields on @mutation UPDATE =====
    //
    // An ID input field carrying @nodeId(typeName:) for an FK-target NodeType is admitted on
    // UPDATE (an INSERT or a DELETE is the store's whole); UPSERT is refused outright. The carrier classifies as
    // InputField.ColumnBackedReferenceField whose FilterBinding.Local tuple is the FK child columns
    // (arity matches the target NodeType's key arity). EnumMappingResolver.buildLookupBindings
    // emits MapGroup / DecodedRecordGroup over that tuple so PK-coverage counts the reference
    // contribution.

    @Test
    void fkTargetNodeIdRef_arity1_update_admitted() {
        // UPDATE on `bar`: bazRef (lifts id_1) and id2 cover the PK (id_1, id_2) as filters;
        // name falls outside the matched key and partitions to SET.
        var schema = TestSchemaHelper.buildSchema("""
            type Baz implements Node @table(name: "baz") @node(keyColumns: ["id"]) {
                id: ID! @nodeId
            }
            type Bar implements Node @table(name: "bar") @node(keyColumns: ["id_1", "id_2"]) {
                id: ID! @nodeId
                name: String
            }
            input UpdateBarInput {
                bazRef: ID! @nodeId(typeName: "Baz")
                id2: String! @field(name: "id_2")
                name: String
            }
            type Query { x: String }
            type Mutation { updateBar(in: UpdateBarInput!): ID @mutation(typeName: UPDATE, table: "bar") }
            """, NODEID_CTX);

        var f = (MutationField.DmlTableField) schema.field("Mutation", "updateBar");
        var updateRows = (no.sikt.graphitron.rewrite.model.UpdateRows.Identified) updateRowsOf(f);
        assertThat(updateRows.keyColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactlyInAnyOrder("id_1", "id_2");
        assertThat(updateRows.setColumns()).hasSize(1);
        assertThat(updateRows.setColumns().get(0).sdlFieldName()).isEqualTo("name");
        assertThat(updateRows.setColumns().get(0).targetColumn().sqlName()).isEqualTo("name");
    }

    // ===== self-FK @nodeId @reference on @mutation UPDATE inputs =====

    @Test
    void selfFkNodeIdReference_update_routesSelfFkToSet_sharedColumnInBothPartitions() {
        // A self-FK on an UPDATE: `id` (own @nodeId) identifies the row,
        // giving WHERE (mailbox_id, message_no). `inReplyTo`'s lifted child columns (mailbox_id,
        // in_reply_to_no) route wholly to SET: a self-FK writes "who this row points at", never
        // identity, so the shared mailbox_id stays a SET write. mailbox_id thus appears in BOTH
        // keyColumns (from id) and setColumns (from inReplyTo); emit-side cross-partition
        // agreement reconciles it.
        var schema = TestSchemaHelper.buildSchema("""
            type Mailbox implements Node @table(name: "mailbox") @node { id: ID! @nodeId }
            type Email implements Node @table(name: "email") @node {
                id: ID! @nodeId
                inReplyToNo: Int @field(name: "in_reply_to_no")
                subject: String @field(name: "subject")
            }
            input UpdateEmailReplyInput {
                id: ID! @nodeId(typeName: "Email")
                subject: String @field(name: "subject")
                inReplyTo: ID @nodeId(typeName: "Email") @reference(path: [{key: "email_in_reply_to_fk"}])
            }
            type Query { x: String }
            type Mutation { updateEmailReply(in: UpdateEmailReplyInput!): Email @mutation(typeName: UPDATE) }
            """);

        var f = (MutationField.DmlTableField) schema.field("Mutation", "updateEmailReply");
        var updateRows = (no.sikt.graphitron.rewrite.model.UpdateRows.Identified) updateRowsOf(f);

        // WHERE: id's own PK columns.
        assertThat(updateRows.keyColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactlyInAnyOrder("mailbox_id", "message_no");
        assertThat(updateRows.keyColumns()).extracting(k -> k.sdlFieldName()).containsOnly("id");
        // SET: inReplyTo's whole lifted tuple (mailbox_id, in_reply_to_no) plus subject.
        var inReplyToSet = updateRows.setColumns().stream()
            .filter(s -> s.sdlFieldName().equals("inReplyTo")).toList();
        assertThat(inReplyToSet).extracting(s -> s.targetColumn().sqlName())
            .containsExactly("mailbox_id", "in_reply_to_no");
        assertThat(updateRows.setColumns()).extracting(s -> s.targetColumn().sqlName())
            .contains("subject");
        // mailbox_id present in both partitions.
        assertThat(updateRows.keyColumns()).anyMatch(k -> k.targetColumn().sqlName().equals("mailbox_id"));
        assertThat(updateRows.setColumns()).anyMatch(s -> s.targetColumn().sqlName().equals("mailbox_id"));
    }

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

    @Test
    void straddlingReference_update_allFourCarrierConsumers_seeTheSamePartitionAndObligations() {
        // The carrier has four emit consumers, and only two of them used to intersect the partitions
        // for themselves; the other two shipped with no cross-partition agreement check at all. A
        // component a consumer can silently drop is exactly what this pins, so every shape is
        // classified and asserted against the same expectation.
        var schema = TestSchemaHelper.buildSchema(straddleSchema(
            """
            type CatalogueItemPayload { item: CatalogueItem }
            type CatalogueItemsPayload { items: [CatalogueItem!] }
            """,
            """
                updateCatalogueItem(in: UpdateCatalogueItemInput!): CatalogueItem @mutation(typeName: UPDATE)
                updateCatalogueItems(in: [UpdateCatalogueItemInput!]!): [CatalogueItem!]! @mutation(typeName: UPDATE)
                updateCatalogueItemPayload(in: UpdateCatalogueItemInput!): CatalogueItemPayload @mutation(typeName: UPDATE)
                updateCatalogueItemsPayload(in: [UpdateCatalogueItemInput!]!): CatalogueItemsPayload @mutation(typeName: UPDATE)
            """));

        assertThat(schema.diagnostics()).isEmpty();

        // Direct-return, single-row and bulk.
        assertStraddlePartition((no.sikt.graphitron.rewrite.model.UpdateRows.Identified)
            updateRowsOf((MutationField.DmlTableField) schema.field("Mutation", "updateCatalogueItem")));
        assertStraddlePartition((no.sikt.graphitron.rewrite.model.UpdateRows.Identified)
            updateRowsOf((MutationField.DmlTableField) schema.field("Mutation", "updateCatalogueItems")));

        // Payload-returning, single-row and bulk.
        var singlePayload = (MutationField.MutationDmlRecordField)
            schema.field("Mutation", "updateCatalogueItemPayload");
        assertStraddlePartition((no.sikt.graphitron.rewrite.model.UpdateRows.Identified)
            ((no.sikt.graphitron.rewrite.model.OperationMember.Write.Update) singlePayload.write()).updateRows());
        var bulkPayload = (MutationField.MutationBulkDmlRecordField)
            schema.field("Mutation", "updateCatalogueItemsPayload");
        assertStraddlePartition((no.sikt.graphitron.rewrite.model.UpdateRows.Identified)
            ((no.sikt.graphitron.rewrite.model.OperationMember.Write.Update) bulkPayload.write()).updateRows());
    }

    @Test
    void nullableStraddlingReference_pinnedByTheIdentityField_isAdmittedAndClears() {
        // The nullable spelling of the admitted shape, which used to reject. `id` is a whole-key
        // carrier, so tenant_id has an identity contributor and the reference neither filters nor
        // writes it; catalog_code is its only write, and an explicit null clears exactly that.
        var schema = TestSchemaHelper.buildSchema("""
            type Catalogue implements Node @table(name: "catalogue") @node { id: ID! @nodeId }
            type CatalogueItem implements Node @table(name: "catalogue_item") @node {
                id: ID! @nodeId
                itemName: String @field(name: "item_name")
            }
            input UpdateCatalogueItemInput {
                id: ID! @nodeId(typeName: "CatalogueItem")
                itemName: String @field(name: "item_name")
                catalogueId: ID @nodeId(typeName: "Catalogue")
            }
            type Query { x: String }
            type Mutation { updateCatalogueItem(in: UpdateCatalogueItemInput!): CatalogueItem @mutation(typeName: UPDATE) }
            """);

        assertThat(schema.diagnostics()).isEmpty();
        var updateRows = (no.sikt.graphitron.rewrite.model.UpdateRows.Identified)
            updateRowsOf((MutationField.DmlTableField) schema.field("Mutation", "updateCatalogueItem"));
        assertThat(updateRows.setColumns()).extracting(s -> s.sdlFieldName() + ":" + s.targetColumn().sqlName())
            .containsExactlyInAnyOrder("itemName:item_name", "catalogueId:catalog_code");
        assertThat(nullRuleOf(updateRows, "catalogueId"))
            .isInstanceOf(no.sikt.graphitron.rewrite.model.CarrierNullRule.OnExplicitNull.Clears.class);
    }

    @Test
    void nullableStraddlingReference_soleContributorOfAKeyColumn_rejectsAtBuildTime() {
        // The surviving reject, narrowed to the one shape that cannot work. Without `id` nothing but
        // the reference supplies tenant_id, so an omitted value would leave no way to find the row.
        var schema = TestSchemaHelper.buildSchema("""
            type Catalogue implements Node @table(name: "catalogue") @node { id: ID! @nodeId }
            type CatalogueItem implements Node @table(name: "catalogue_item") @node {
                id: ID! @nodeId
                itemName: String @field(name: "item_name")
            }
            input UpdateCatalogueItemInput {
                itemNo: Int! @field(name: "item_no")
                itemName: String @field(name: "item_name")
                catalogueId: ID @nodeId(typeName: "Catalogue")
            }
            type Query { x: String }
            type Mutation { updateCatalogueItem(in: UpdateCatalogueItemInput!): CatalogueItem @mutation(typeName: UPDATE) }
            """);

        var f = (UnclassifiedField) schema.field("Mutation", "updateCatalogueItem");
        assertThat(f.reason())
            .contains("optional cross-table @nodeId reference")
            .contains("catalogueId")
            .contains("tenant_id")
            .contains("ID!");
    }

}
