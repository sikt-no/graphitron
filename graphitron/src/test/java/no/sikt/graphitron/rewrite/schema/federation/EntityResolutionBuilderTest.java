package no.sikt.graphitron.rewrite.schema.federation;

import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.GraphitronType.UnclassifiedType;
import no.sikt.graphitron.rewrite.model.KeyAlternative;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import no.sikt.graphitron.model.schema.federation.KeyNodeSynthesiser;

/**
 * Classify-time behavior of {@link EntityResolutionBuilder}: how {@code @key} directives
 * translate into {@link no.sikt.graphitron.rewrite.model.EntityResolution} entries on the
 * {@code entitiesByType} sidecar. Only a keyed type is an entity; a node with no key is not.
 *
 * <p>Tests use real tables from the {@code TestConfiguration} jOOQ catalog (e.g.
 * {@code customer}, {@code film}). They declare {@code @key} inline since
 * {@code TestSchemaHelper} does not run {@link KeyNodeSynthesiser} (that lives in
 * the capture's attribution, which the helper bypasses); {@link #buildFederated} runs it, as a
 * federation-linked graph's attribution does.
 */
@UnitTier
class EntityResolutionBuilderTest {

    private static final String FEDERATION_DIRECTIVES = """
        directive @key(fields: String!, resolvable: Boolean = true) repeatable on OBJECT | INTERFACE
        """;

    /** {@code sdl} as a federation-linked graph's walk reads it: every resolvable node keyed by its id. */
    private static GraphitronSchema buildFederated(String sdl) {
        var registry = TestSchemaHelper.parseRegistryWithPrelude(FEDERATION_DIRECTIVES + sdl);
        KeyNodeSynthesiser.apply(registry, TestSchemaHelper.nodeDeclaration());
        return GraphitronSchemaBuilder.build(registry, TestConfiguration.testContext());
    }

    @Test
    void nodeType_withoutAKey_isNoEntity() {
        var schema = TestSchemaHelper.buildSchema("""
            type Query { customer: Customer }
            type Customer implements Node @table(name: "customer") @node {
                id: ID! @nodeId
            }
            """);
        assertThat(schema.entityResolution("Customer"))
            .as("a node with no key is Query.node's, not an entity")
            .isNull();
    }

    @Test
    void nodeType_inAFederationLinkedGraph_isKeyedByItsId() {
        var schema = buildFederated("""
            type Query { customer: Customer }
            type Customer implements Node @table(name: "customer") @node {
                id: ID! @nodeId
            }
            """);
        var resolution = schema.entityResolution("Customer");
        assertThat(resolution).as("the minted id key makes the node an entity").isNotNull();
        assertThat(resolution.alternatives()).hasSize(1);
        var alt = resolution.alternatives().get(0);
        assertThat(alt).isInstanceOf(KeyAlternative.NodeId.class);
        assertThat(alt.requiredFields()).containsExactly("id");
        assertThat(alt.resolvable()).isTrue();
        assertThat(((KeyAlternative.NodeId) alt).expectedTypeId())
            .as("expectedTypeId carries the @node(typeId:) value (default: type name)")
            .isEqualTo("Customer");
    }

    @Test
    void nodeType_withExplicitTypeId_carriesItInResolution() {
        var schema = buildFederated("""
            type Query { customer: Customer }
            type Customer implements Node @table(name: "customer") @node(typeId: "C") {
                id: ID! @nodeId
            }
            """);
        var resolution = schema.entityResolution("Customer");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives()).hasSize(1);
        var alt = resolution.alternatives().get(0);
        assertThat(alt).isInstanceOf(KeyAlternative.NodeId.class);
        assertThat(((KeyAlternative.NodeId) alt).expectedTypeId())
            .as("explicit @node(typeId:) flows into expectedTypeId; dispatcher passes this to NodeIdEncoder.decodeValues")
            .isEqualTo("C");
    }

    @Test
    void tableType_withExplicitKey_getsDirectAlternative() {
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { language: Language }
            type Language @table(name: "language") @key(fields: "languageId") {
                languageId: Int @field(name: "language_id")
                name: String
            }
            """);
        var resolution = schema.entityResolution("Language");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives()).hasSize(1);
        var alt = resolution.alternatives().get(0);
        assertThat(alt).isInstanceOf(KeyAlternative.Direct.class);
        assertThat(alt.requiredFields()).containsExactly("languageId");
        assertThat(alt.columns()).hasSize(1);
        assertThat(alt.columns().get(0).sqlName()).isEqualToIgnoringCase("language_id");
        var binding = ((KeyAlternative.Direct) alt).bindings().get(0);
        assertThat(binding.repField()).isEqualTo("languageId");
        assertThat(binding.column().sqlName()).isEqualToIgnoringCase("language_id");
        assertThat(resolution.alternatives())
            .as("a non-NodeType @key type carries no NodeId alternative")
            .noneMatch(a -> a instanceof KeyAlternative.NodeId);
        assertThat(resolution.resolvable())
            .as("a resolvable alternative makes the entity resolvable by this subgraph")
            .isTrue();
    }

    private static final String FILM_WITH_TWO_KEYS = """
        type Query { film: Film }
        type Film implements Node @table(name: "film") @node @key(fields: "filmId") @key(fields: "title") {
            id: ID! @nodeId
            filmId: Int @field(name: "film_id")
            title: String
        }
        """;

    @Test
    void multipleKeyDirectives_produceMultipleAlternatives() {
        var resolution = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + FILM_WITH_TWO_KEYS)
            .entityResolution("Film");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives())
            .as("a node's authored keys alone are its alternatives where no id key is minted")
            .extracting(a -> a.requiredFields().toString())
            .containsExactly("[filmId]", "[title]");
        assertThat(resolution.alternatives()).noneMatch(a -> a instanceof KeyAlternative.NodeId);
    }

    @Test
    void multipleKeyDirectives_onANodeInAFederationLinkedGraph_addTheMintedIdKeyLast() {
        var resolution = buildFederated(FILM_WITH_TWO_KEYS).entityResolution("Film");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives())
            .extracting(a -> a.requiredFields().toString())
            .containsExactly("[filmId]", "[title]", "[id]");
        assertThat(resolution.alternatives().get(2)).isInstanceOf(KeyAlternative.NodeId.class);
    }

    @Test
    void nodeTypeWithExplicitIdKey_dedupes() {
        // When a @node type also carries an explicit @key(fields: "id"), the explicit one
        // produces the NODE_ID alternative (via buildAlternative's id-field check) and none is
        // minted beside it. Plus carries through the consumer's resolvable value if set.
        var schema = buildFederated("""
            type Query { customer: Customer }
            type Customer implements Node @table(name: "customer") @node @key(fields: "id", resolvable: false) {
                id: ID! @nodeId
            }
            """);
        var resolution = schema.entityResolution("Customer");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives())
            .as("@node + explicit @key(fields: \"id\") dedups to one alternative")
            .hasSize(1);
        var alt = resolution.alternatives().get(0);
        assertThat(alt)
            .as("explicit @key(fields: \"id\") on @node still gets a NodeId alternative")
            .isInstanceOf(KeyAlternative.NodeId.class);
        assertThat(alt.resolvable())
            .as("consumer's resolvable: false carries through, dispatcher will skip this alt")
            .isFalse();
        assertThat(resolution.resolvable())
            .as("the opted-out id key is the only alternative, so _entities does not dispatch it")
            .isFalse();
    }

    @Test
    void compoundKey_producesAlternativeWithMultipleColumns() {
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { rental: Rental }
            type Rental @table(name: "rental") @key(fields: "rentalId inventoryId") {
                rentalId: Int @field(name: "rental_id")
                inventoryId: Int @field(name: "inventory_id")
            }
            """);
        var resolution = schema.entityResolution("Rental");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives()).hasSize(1);
        var alt = resolution.alternatives().get(0);
        assertThat(alt).isInstanceOf(KeyAlternative.Direct.class);
        assertThat(alt.requiredFields()).containsExactly("rentalId", "inventoryId");
        assertThat(alt.columns()).hasSize(2);
        // Direct's requiredFields()/columns() unzip bindings in declaration order.
        var bindings = ((KeyAlternative.Direct) alt).bindings();
        assertThat(bindings).extracting(KeyAlternative.RepBinding::repField)
            .containsExactly("rentalId", "inventoryId");
        assertThat(bindings).extracting(b -> b.column().sqlName().toLowerCase())
            .containsExactly("rental_id", "inventory_id");
    }

    @Test
    void nodeIdAlternative_requiredFieldsIsAlwaysIdSingleton() {
        var schema = buildFederated("""
            type Query { customer: Customer }
            type Customer implements Node @table(name: "customer") @node {
                id: ID! @nodeId
            }
            """);
        var alt = schema.entityResolution("Customer").alternatives().get(0);
        assertThat(alt).isInstanceOf(KeyAlternative.NodeId.class);
        assertThat(alt.requiredFields())
            .as("NodeId.requiredFields() is the derived constant [id], not stored state")
            .containsExactly("id");
    }

    @Test
    void keyNotResolvable_carriesResolvableFalseThrough() {
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { language: Language }
            type Language @table(name: "language") @key(fields: "languageId", resolvable: false) {
                languageId: Int @field(name: "language_id")
            }
            """);
        var resolution = schema.entityResolution("Language");
        assertThat(resolution).isNotNull();
        assertThat(resolution.alternatives()).hasSize(1);
        assertThat(resolution.alternatives().get(0).resolvable())
            .as("@key(resolvable: false) carries through; dispatcher will skip this alt at match time")
            .isFalse();
        assertThat(resolution.resolvable())
            .as("no resolvable alternative, so this subgraph does not resolve the entity")
            .isFalse();
    }

    @Test
    void keyNotResolvable_overNoColumn_isPassedOverAndTheTypeStaysAnEntity() {
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { film: Film }
            type Film @table(name: "film")
                @key(fields: "filmId")
                @key(fields: "filmId languageName", resolvable: false)
                @key(fields: "language { name }", resolvable: false) {
                filmId: Int @field(name: "film_id")
                language: Language @reference(path: [{key: "film_language_id_fkey"}])
                languageName: String @field(name: "name") @reference(path: [{key: "film_language_id_fkey"}])
            }
            type Language @table(name: "language") {
                name: String
            }
            """);
        var resolution = schema.entityResolution("Film");
        assertThat(resolution)
            .as("a key another subgraph resolves by, over a path field or a nested selection, keeps the type an entity")
            .isNotNull();
        assertThat(resolution.alternatives())
            .as("the non-resolvable keys over no column of film's are no alternative; the resolvable key alone is")
            .singleElement()
            .satisfies(alt -> {
                assertThat(alt).isInstanceOf(KeyAlternative.Direct.class);
                assertThat(alt.requiredFields()).containsExactly("filmId");
                assertThat(alt.resolvable()).isTrue();
            });
    }

    @Test
    void typeWithoutKeyOrNode_hasNoEntityResolution() {
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { language: Language }
            type Language @table(name: "language") {
                languageId: Int @field(name: "language_id")
            }
            """);
        assertThat(schema.entityResolution("Language")).isNull();
    }

    @Test
    void keyOnTypeWithUnresolvableTable_preservesUnknownTableRejection() {
        // When a type is already UnclassifiedType from upstream (here: TypeBuilder's
        // unknownTableRejection), EntityResolutionBuilder must pass it through unchanged
        // rather than overwriting it with a misleading "no @table directive" message.
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { x: T }
            type T implements Node @key(fields: "id") @node @table(name: "no_such_table") {
                id: ID! @nodeId
            }
            """);
        assertThat(schema.type("T")).isInstanceOf(UnclassifiedType.class);
        var unclassified = (UnclassifiedType) schema.type("T");
        assertThat(unclassified.reason())
            .contains("could not be resolved in the jOOQ catalog")
            .doesNotContain("has no @table directive");
    }

    @Test
    void keyOnNodeTypeWithUnresolvableKeyColumn_preservesUnresolvedColumnRejection() {
        // A @node(keyColumns: [...]) referencing an unknown column makes TypeBuilder
        // produce an UnclassifiedType carrying the key-column-error message. The downstream
        // EntityResolutionBuilder must not overwrite that with its own guess.
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Query { customer: Customer }
            type Customer implements Node @key(fields: "id") @node(keyColumns: ["definitely_not_a_column"]) @table(name: "customer") {
                id: ID! @nodeId
            }
            """);
        assertThat(schema.type("Customer")).isInstanceOf(UnclassifiedType.class);
        var unclassified = (UnclassifiedType) schema.type("Customer");
        assertThat(unclassified.reason())
            .contains("key column 'definitely_not_a_column' in @node could not be resolved")
            .doesNotContain("has no @table directive");
    }

    @Test
    void resolvableFalseKeyOnRecordType_isAcceptedAsReferenceOnlyStub() {
        // A @key(resolvable: false) declares a reference-only entity stub — this subgraph
        // does not own its resolution and emits no _entities handler, so it needs no backing
        // table. The record-backed type must survive classification (not demote to UnclassifiedType)
        // and produce no EntityResolution (the dispatcher never sees it).
        var schema = TestSchemaHelper.buildSchema(FEDERATION_DIRECTIVES + """
            type Inventory @table(name: "inventory") {
                film: FooRec @externalField(reference: {className: "no.sikt.graphitron.rewrite.test.extensions.InventoryExtensions", method: "filmRef"})
            }
            type Query { inventories: [Inventory!]! }
            type FooRec @key(fields: "filmId", resolvable: false) {
                filmId: Int @field(name: "film_id")
            }
            """);
        assertThat(schema.type("FooRec"))
            .as("reference-only stub stays classified, not demoted")
            .isNotInstanceOf(UnclassifiedType.class);
        assertThat(schema.entityResolution("FooRec"))
            .as("no entity resolution is built for a reference-only stub")
            .isNull();
    }

}
