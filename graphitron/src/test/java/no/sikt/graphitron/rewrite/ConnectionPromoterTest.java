package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLTypeReference;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.rewrite.model.ConnectionSynthesis;
import no.sikt.graphitron.rewrite.model.FacetSpec;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GraphitronType.ConnectionType;
import no.sikt.graphitron.rewrite.model.GraphitronType.EdgeType;
import no.sikt.graphitron.rewrite.model.GraphitronType.FacetsType;
import no.sikt.graphitron.rewrite.model.GraphitronType.FacetValueType;
import no.sikt.graphitron.rewrite.model.GraphitronType.PageInfoType;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.schema.AttributedRegistry;
import no.sikt.graphitron.model.grammar.ConnectionDefaults;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * Resolver-tier coverage for {@link ConnectionPromoter}: asserts that promotion synthesises
 * {@link ConnectionType} / {@link EdgeType} / {@link PageInfoType} entries on the registry and
 * produces the appropriate {@link ConnectionSynthesis} rows, across the directive-driven and
 * structural arms plus the dedup, item-nullability, and SDL-PageInfo enrich edges.
 *
 * <p>Wiring: {@link GraphitronSchemaBuilder#buildContextForTests} runs the schema generator and
 * {@code TypeBuilder} but stops before field classification, returning the same fully-wired
 * {@link BuildContext} the orchestrator hands to {@link FieldBuilder}. The {@link #promoteAll} helper
 * drives {@link ConnectionPromoter#synthesiseForField} over every object field of that context,
 * standing in for the field-first walk so each carrier is promoted exactly once, and returns the
 * built {@link ConnectionSynthesisRelation}, the same product the real walk produces.
 */
@UnitTier
class ConnectionPromoterTest {

    private static final RunContext FIXTURE_CTX = new RunContext(
        List.of(), Path.of(""), "ConnectionPromoterTest", Path.of(""),
        DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE
    );

    @Test
    void directiveDrivenBareList_emitsCarrierAndSynthesisesTypes() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows().values()).singleElement().satisfies(row ->
            assertThat(row).isInstanceOfSatisfying(ConnectionSynthesis.DirectiveDriven.class, dd -> {
                assertThat(dd.parentTypeName()).isEqualTo("Query");
                assertThat(dd.fieldName()).isEqualTo("customers");
                assertThat(dd.connectionName()).isEqualTo("QueryCustomersConnection");
                assertThat(dd.defaultPageSize()).isEqualTo(ConnectionDefaults.DEFAULT_PAGE_SIZE);
                assertThat(dd.outerNonNull()).isTrue();
                assertThat(dd.rewritesCarrierReturnType()).isTrue();
            }));
        assertThat(bctx.types.get("QueryCustomersConnection")).isInstanceOf(ConnectionType.class);
        assertThat(bctx.types.get("QueryCustomersConnectionEdge")).isInstanceOf(EdgeType.class);
        assertThat(bctx.types.get("PageInfo")).isInstanceOf(PageInfoType.class);
        // The row carries the absent-from-assembled discriminator per minted name; the shared
        // PageInfo is a schema-grain slot on the relation, not a row entry.
        assertThat(relation.row("Query", "customers").mintedNames())
            .extracting(ConnectionSynthesis.MintedName::name, ConnectionSynthesis.MintedName::absentFromAssembled)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("QueryCustomersConnection", true),
                org.assertj.core.groups.Tuple.tuple("QueryCustomersConnectionEdge", true));
        assertThat(relation.sharedMinted())
            .extracting(ConnectionSynthesis.MintedName::name, ConnectionSynthesis.MintedName::absentFromAssembled)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("PageInfo", true));
    }

    @Test
    void directiveDrivenSynthesis_carriesRelayDescriptionsOnTypesAndFields() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var connection = ((ConnectionType) bctx.types.get("QueryCustomersConnection")).schemaType();
        assertThat(connection.getDescription()).isEqualTo("A connection to a list of items.");
        assertThat(connection.getFieldDefinition("edges").getDescription()).isEqualTo("A list of edges.");
        assertThat(connection.getFieldDefinition("nodes").getDescription()).isEqualTo("A list of nodes.");
        assertThat(connection.getFieldDefinition("pageInfo").getDescription()).isEqualTo("Information to aid in pagination.");
        assertThat(connection.getFieldDefinition("totalCount").getDescription())
            .isEqualTo("Identifies the total count of items in the connection.");

        var edge = ((EdgeType) bctx.types.get("QueryCustomersConnectionEdge")).schemaType();
        assertThat(edge.getDescription()).isEqualTo("An edge in a connection.");
        assertThat(edge.getFieldDefinition("cursor").getDescription()).isEqualTo("A cursor for use in pagination.");
        assertThat(edge.getFieldDefinition("node").getDescription()).isEqualTo("The item at the end of the edge.");

        var pageInfo = ((PageInfoType) bctx.types.get("PageInfo")).schemaType();
        assertThat(pageInfo.getDescription()).isEqualTo("Information about pagination in a connection.");
        assertThat(pageInfo.getFieldDefinition("hasNextPage").getDescription())
            .isEqualTo("When paginating forwards, are there more items?");
        assertThat(pageInfo.getFieldDefinition("hasPreviousPage").getDescription())
            .isEqualTo("When paginating backwards, are there more items?");
        assertThat(pageInfo.getFieldDefinition("startCursor").getDescription())
            .isEqualTo("When paginating backwards, the cursor to continue.");
        assertThat(pageInfo.getFieldDefinition("endCursor").getDescription())
            .isEqualTo("When paginating forwards, the cursor to continue.");
    }

    @Test
    void directiveDrivenWithExplicitConnectionName_overridesAutoDerivedName() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection(connectionName: "MyCustomerConnection")
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows().values()).singleElement().satisfies(row ->
            assertThat(row.connectionName()).isEqualTo("MyCustomerConnection"));
        assertThat(bctx.types.get("MyCustomerConnection")).isInstanceOf(ConnectionType.class);
        assertThat(bctx.types.get("MyCustomerConnectionEdge")).isInstanceOf(EdgeType.class);
    }

    @Test
    void directiveDrivenWithExplicitDefaultFirstValue_overridesDefault() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection(defaultFirstValue: 42)
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows().values()).singleElement().satisfies(row ->
            assertThat(((ConnectionSynthesis.DirectiveDriven) row).defaultPageSize()).isEqualTo(42));
    }

    @Test
    void structuralConnectionTypedReturn_enrichesPlainObjectEntries_noRewriteFacts() {
        // SDL declares the Connection / Edge object types itself; the carrier field returns
        // CustomerConnection without @asConnection. Promotion should enrich the
        // NestingType entries to typed ConnectionType / EdgeType and produce a Structural row,
        // which carries no rewrite facts (the return type already names the Connection).
        String sdl = """
            type Customer { id: ID! }
            type CustomerEdge {
                cursor: String!
                node: Customer
            }
            type CustomerConnection {
                edges: [CustomerEdge!]!
                nodes: [Customer]!
                pageInfo: PageInfo!
                totalCount: Int
            }
            type PageInfo {
                hasNextPage: Boolean!
                hasPreviousPage: Boolean!
                startCursor: String
                endCursor: String
            }
            type Query {
                customers: CustomerConnection!
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows().values()).singleElement()
            .isInstanceOf(ConnectionSynthesis.Structural.class);
        assertThat(bctx.types.get("CustomerConnection")).isInstanceOf(ConnectionType.class);
        assertThat(bctx.types.get("CustomerEdge")).isInstanceOf(EdgeType.class);
        assertThat(bctx.types.get("PageInfo")).isInstanceOf(PageInfoType.class);
        // SDL-declared names carry a false absent-from-assembled discriminator, so the rebuild
        // adds nothing for them.
        assertThat(relation.absentMinted()).isEmpty();
    }

    @Test
    void sdlDeclaredPageInfoWithShareable_enrichesAndPreservesShareableFlag() {
        String sdl = """
            directive @shareable on OBJECT | FIELD_DEFINITION
            type Customer { id: ID! }
            type PageInfo @shareable {
                hasNextPage: Boolean!
                hasPreviousPage: Boolean!
                startCursor: String
                endCursor: String
            }
            type Query {
                customers: [Customer!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows()).hasSize(1);
        var pageInfo = bctx.types.get("PageInfo");
        assertThat(pageInfo).isInstanceOf(PageInfoType.class);
        assertThat(((PageInfoType) pageInfo).shareable()).isTrue();
        // The SDL-declared PageInfo lands on the relation's schema-grain slot, present in the
        // assembled schema already.
        assertThat(relation.sharedMinted())
            .extracting(ConnectionSynthesis.MintedName::name, ConnectionSynthesis.MintedName::absentFromAssembled)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("PageInfo", false));
    }

    @Test
    void twoCarriersSameConnectionName_dedupsToOneSynthesisedEntry() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                first: [Customer!]! @asConnection(connectionName: "CustomerConnection")
                second: [Customer!]! @asConnection(connectionName: "CustomerConnection")
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows()).hasSize(2);
        assertThat(relation.rows().values())
            .allSatisfy(row -> assertThat(row.connectionName()).isEqualTo("CustomerConnection"));
        assertThat(bctx.types.get("CustomerConnection")).isInstanceOf(ConnectionType.class);
        assertThat(bctx.types.get("CustomerConnectionEdge")).isInstanceOf(EdgeType.class);
        // Two rows agreeing on the minted shape pass the name-axis check: no diagnostic.
        assertThat(bctx.diagnostics()).isEmpty();
        // The rebuild set dedups by name: one Connection, one Edge (plus the shared PageInfo).
        assertThat(relation.absentMinted())
            .extracting(ConnectionSynthesis.MintedName::name)
            .containsExactly("CustomerConnection", "CustomerConnectionEdge", "PageInfo");
    }

    @Test
    void asConnectionOnAlreadyConnectionTypedReturn_emitsNoRewriteFacts() {
        // When the SDL return type already names the Connection (here "CustomerConnection"),
        // @asConnection alongside routes through the structural arm: no rewrite facts exist,
        // there is no return-type swap to make. The synthesised type entries still get
        // registered (enrich path).
        String sdl = """
            type Customer { id: ID! }
            type CustomerEdge {
                cursor: String!
                node: Customer
            }
            type CustomerConnection {
                edges: [CustomerEdge!]!
                nodes: [Customer]!
                pageInfo: PageInfo!
                totalCount: Int
            }
            type PageInfo {
                hasNextPage: Boolean!
                hasPreviousPage: Boolean!
                startCursor: String
                endCursor: String
            }
            type Query {
                customers: CustomerConnection! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(relation.rows().values()).singleElement()
            .isInstanceOf(ConnectionSynthesis.Structural.class);
        assertThat(bctx.types.get("CustomerConnection")).isInstanceOf(ConnectionType.class);
    }

    @Test
    void itemNullabilityPropagation_matchesCarrierShape() {
        String sdl = """
            type Customer { id: ID! }
            type Query {
                nullable: [Customer]! @asConnection(connectionName: "NullableCustomerConnection")
                nonNull:  [Customer!]! @asConnection(connectionName: "NonNullCustomerConnection")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(((ConnectionType) bctx.types.get("NullableCustomerConnection")).itemNullable()).isTrue();
        assertThat(((ConnectionType) bctx.types.get("NonNullCustomerConnection")).itemNullable()).isFalse();
    }

    @Test
    void rebuildAssembledForConnections_shortCircuitsWhenNoRewritesAndNoSynthesisedTypes() {
        // The empty-set short-circuit: no synthesised types and no rewriting rows must return the
        // original GraphQLSchema instance by reference.
        String sdl = """
            type Foo { id: ID! }
            type Query { foo: Foo }
            """;
        var bctx = buildBuildContext(sdl);

        var rebuilt = ConnectionPromoter.rebuildAssembledForConnections(
            bctx.schema, List.of(), ConnectionSynthesisRelation.EMPTY);

        assertThat(rebuilt).isSameAs(bctx.schema);
    }

    @Test
    void structuralEdgeName_isReadOffTheEdgesFieldsActualType() {
        // The author owns a structural Connection's shape, so the Edge entry is keyed by the
        // edges field's actual element type, not by a <X>Connection -> <X>Edge naming formula.
        String sdl = """
            type Customer { id: ID! }
            type CustomerLink {
                cursor: String!
                node: Customer
            }
            type CustomerConnection {
                edges: [CustomerLink!]!
                nodes: [Customer]!
                totalCount: Int
            }
            type Query {
                customers: CustomerConnection!
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        assertThat(bctx.types.get("CustomerLink")).isInstanceOf(EdgeType.class);
        assertThat(((ConnectionType) bctx.types.get("CustomerConnection")).edgeTypeName())
            .isEqualTo("CustomerLink");
        assertThat(relation.row("Query", "customers").mintedNames())
            .extracting(ConnectionSynthesis.MintedName::name)
            .containsExactly("CustomerConnection", "CustomerLink");
    }

    @Test
    void authoredAndMintedCarriersSameConnectionNameDifferentShape_registersNameAxisDiagnostic() {
        // The minted-name axis enforcer where one carrier returns an authored connection type: the
        // registry merge would silently keep the first shape, so the disagreement is a typed build
        // diagnostic naming both coordinates. Two @asConnection carriers disagreeing on one name are
        // the store's MINTED_NAME_CONTESTED instead (defects/connection-mint-collision.graphqls).
        String sdl = """
            type Customer { id: ID! }
            type Film { id: ID! }
            type CustomerConnection {
                edges: [CustomerConnectionEdge!]!
                nodes: [Customer!]!
                totalCount: Int
            }
            type CustomerConnectionEdge { node: Customer! cursor: String! }
            type Query {
                first: CustomerConnection!
                second: [Film!]! @asConnection(connectionName: "CustomerConnection")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(bctx.diagnostics()).anySatisfy(e -> {
            assertThat(e.message()).contains("Query.first");
            assertThat(e.message()).contains("Query.second");
            assertThat(e.message()).contains("CustomerConnection");
            assertThat(e.message()).contains("disagree");
        });
    }

    // ---- federation @tag inheritance on synthesised connection types ----

    private static final String TAG_DIRECTIVE_DECL =
        "directive @tag(name: String!) repeatable on FIELD_DEFINITION | OBJECT\n";

    private static final String SHAREABLE_DIRECTIVE_DECL =
        "directive @shareable repeatable on FIELD_DEFINITION | OBJECT\n";

    @Test
    void directiveDrivenWithTag_synthesisedConnectionEdgePageInfoInheritTag() {
        String sdl = TAG_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection @tag(name: "x")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(tagNames(connSchema(bctx, "QueryCustomersConnection"))).containsExactly("x");
        assertThat(tagNames(edgeSchema(bctx, "QueryCustomersConnectionEdge"))).containsExactly("x");
        assertThat(tagNames(pageInfoSchema(bctx))).containsExactly("x");
        // The carrier field on the original schema keeps its own @tag (promotion does not strip it).
        var carrier = ((GraphQLObjectType) bctx.schema.getType("Query")).getFieldDefinition("customers");
        assertThat(carrier.getAppliedDirectives("tag")).hasSize(1);
    }

    @Test
    void repeatableTags_allValuesAppearOnSynthesisedTypes() {
        String sdl = TAG_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type Query {
                customers: [Customer!]! @asConnection @tag(name: "a") @tag(name: "b")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(tagNames(connSchema(bctx, "QueryCustomersConnection"))).containsExactlyInAnyOrder("a", "b");
        assertThat(tagNames(edgeSchema(bctx, "QueryCustomersConnectionEdge"))).containsExactlyInAnyOrder("a", "b");
        assertThat(tagNames(pageInfoSchema(bctx))).containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void sharedConnectionName_synthesisedTypesCarryTagIntersection() {
        // A type several carriers mint carries only the tags every one of them carries, so a
        // contract excluding one carrier's tag keeps the shared type for the other.
        String sdl = TAG_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type Query {
                first: [Customer!]! @asConnection(connectionName: "CustomerConnection") @tag(name: "public") @tag(name: "a")
                second: [Customer!]! @asConnection(connectionName: "CustomerConnection") @tag(name: "public") @tag(name: "b")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(tagNames(connSchema(bctx, "CustomerConnection"))).containsExactly("public");
        assertThat(tagNames(edgeSchema(bctx, "CustomerConnectionEdge"))).containsExactly("public");
        assertThat(tagNames(pageInfoSchema(bctx))).containsExactly("public");
    }

    @Test
    void sharedConnectionName_oneShareableCarrierMakesTheSharedTypesShareable() {
        // @shareable is a composition requirement, not a contract filter, so it is the union over
        // the carriers even though the tags beside it are intersected; neither carrier's order of
        // visit decides it.
        String sdl = TAG_DIRECTIVE_DECL + SHAREABLE_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type Query {
                first: [Customer!]! @asConnection(connectionName: "CustomerConnection") @tag(name: "a")
                second: [Customer!]! @asConnection(connectionName: "CustomerConnection") @tag(name: "b") @shareable
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        assertThat(connSchema(bctx, "CustomerConnection").hasAppliedDirective("shareable")).isTrue();
        assertThat(((ConnectionType) bctx.types.get("CustomerConnection")).shareable()).isTrue();
        assertThat(edgeSchema(bctx, "CustomerConnectionEdge").hasAppliedDirective("shareable")).isTrue();
        assertThat(pageInfoSchema(bctx).hasAppliedDirective("shareable")).isTrue();
        assertThat(tagNames(connSchema(bctx, "CustomerConnection"))).isEmpty();
        assertThat(connSchema(bctx, "CustomerConnection").getAppliedDirectives())
            .as("@shareable once, not once per carrier")
            .hasSize(1);
    }

    @Test
    void sharedFacetValueType_carriesTagIntersectionAndShareableUnion() {
        // <Scalar>FacetValue is schema-wide, shared across carriers exactly as PageInfo is, so it
        // follows the same two rules; each carrier's own Facets container keeps its carrier's.
        String sdl = TAG_DIRECTIVE_DECL + SHAREABLE_DIRECTIVE_DECL + """
            type Film { id: ID! }
            input FilmFilter {
                title: [String!] @field(name: "title") @asFacet
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection @tag(name: "public") @tag(name: "stable") @shareable
                shorts(filter: FilmFilter): [Film!]! @asConnection @tag(name: "public") @tag(name: "experimental")
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var facetValue = ((FacetValueType) bctx.types.get("StringFacetValue")).schemaType();
        assertThat(tagNames(facetValue)).containsExactly("public");
        assertThat(facetValue.hasAppliedDirective("shareable")).isTrue();
        var filmsFacets = ((FacetsType) bctx.types.get("QueryFilmsConnectionFacets")).schemaType();
        assertThat(tagNames(filmsFacets)).containsExactly("public", "stable");
        assertThat(filmsFacets.hasAppliedDirective("shareable")).isTrue();
        var shortsFacets = ((FacetsType) bctx.types.get("QueryShortsConnectionFacets")).schemaType();
        assertThat(tagNames(shortsFacets)).containsExactly("public", "experimental");
        assertThat(shortsFacets.hasAppliedDirective("shareable")).isFalse();
    }

    @Test
    void structuralConnectionWithNoPageInfoField_registersNoPageInfo() {
        // isConnectionType only requires edges -> node; a structural Connection without a
        // pageInfo field builds and returns no PageInfo, so it mints none: a type that returns no
        // PageInfo has no say in its tags. One with a pageInfo field forces PageInfo to be
        // declared, so a structural carrier never reaches the synthesised arm.
        String sdl = TAG_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type CustomerEdge {
                cursor: String!
                node: Customer
            }
            type CustomerConnection @tag(name: "x") {
                edges: [CustomerEdge!]!
                nodes: [Customer]!
                totalCount: Int
            }
            type Query {
                customers: CustomerConnection!
            }
            """;
        var bctx = buildBuildContext(sdl);

        var relation = promoteAll(bctx);

        // The author-declared Connection keeps its own tag; nothing mints a PageInfo for it.
        assertThat(tagNames(connSchema(bctx, "CustomerConnection"))).containsExactly("x");
        assertThat(bctx.types.get("PageInfo")).isNull();
        assertThat(relation.sharedMinted())
            .extracting(ConnectionSynthesis.MintedName::name)
            .doesNotContain("PageInfo");
    }

    @Test
    void sdlDeclaredPageInfo_isNeverTaggedByPromotion() {
        // Negative pin: an author-declared PageInfo is "not touched". Even though the structural
        // Connection is tagged @tag(name: "conn"), that tag does not leak onto the SDL-declared
        // PageInfo — the author owns it.
        String sdl = TAG_DIRECTIVE_DECL + """
            type Customer { id: ID! }
            type CustomerEdge {
                cursor: String!
                node: Customer
            }
            type CustomerConnection @tag(name: "conn") {
                edges: [CustomerEdge!]!
                nodes: [Customer]!
                pageInfo: PageInfo!
                totalCount: Int
            }
            type PageInfo @tag(name: "author") {
                hasNextPage: Boolean!
                hasPreviousPage: Boolean!
                startCursor: String
                endCursor: String
            }
            type Query {
                customers: CustomerConnection!
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        // The Connection keeps its author tag; the SDL PageInfo keeps only its own, unchanged.
        assertThat(tagNames(connSchema(bctx, "CustomerConnection"))).containsExactly("conn");
        assertThat(tagNames(pageInfoSchema(bctx))).containsExactly("author");
    }

    // ===== @asFacet synthesis =====

    @Test
    void asFacetOnFilterInput_synthesisesFacetSpecsAndTypes() {
        String sdl = """
            enum Rating { G PG }
            type Film { id: ID! }
            input FilmFilter {
                rating: [Rating!] @field(name: "rating") @asFacet
                length: [Int] @field(name: "length") @asFacet
                title: String @field(name: "title")
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var conn = (ConnectionType) bctx.types.get("QueryFilmsConnection");
        assertThat(conn.facets()).containsExactly(
            new FacetSpec("filter", "rating", "rating", "Rating", false, "RatingFacetValue", false),
            new FacetSpec("filter", "length", "length", "Int", true, "IntFacetValueOrNull", false));
        assertThat(bctx.types.get("QueryFilmsConnectionFacets")).isInstanceOf(FacetsType.class);
        assertThat(bctx.types.get("RatingFacetValue")).isInstanceOf(FacetValueType.class);
        assertThat(bctx.types.get("IntFacetValueOrNull")).isInstanceOf(FacetValueType.class);
    }

    @Test
    void asFacetThroughReference_isSynthesisedAndFlaggedReferenceBound() {
        // A direct facet and a reference facet side by side: both synthesise, and only the one
        // carrying @reference is flagged, the definition-keyed fact the planner's backstop reads.
        String sdl = """
            type Film { id: ID! }
            input FilmFilter {
                title: [String!] @field(name: "title") @asFacet
                languageName: [String!] @field(name: "name")
                    @reference(path: [{key: "film_language_id_fkey"}]) @asFacet
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var conn = (ConnectionType) bctx.types.get("QueryFilmsConnection");
        assertThat(conn.facets()).containsExactly(
            new FacetSpec("filter", "title", "title", "String", false, "StringFacetValue", false),
            new FacetSpec("filter", "languageName", "name", "String", false, "StringFacetValue", true));
    }

    @Test
    void facetFieldNullability_isTheFailureFirewall() {
        // Pins the "Facet failure semantics" contract structurally: the facets field on the
        // Connection and every per-facet field on <Conn>Facets are nullable, so a facet failure
        // can never propagate through GraphQL non-null bubbling; only the list elements and the
        // inner count stay non-null.
        String sdl = """
            enum Rating { G PG }
            type Film { id: ID! }
            input FilmFilter {
                rating: [Rating!] @field(name: "rating") @asFacet
                length: [Int] @field(name: "length") @asFacet
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var facetsField = connSchema(bctx, "QueryFilmsConnection").getFieldDefinition("facets");
        assertThat(facetsField).isNotNull();
        assertThat(facetsField.getType())
            .as("the facets field itself must be nullable")
            .isInstanceOfSatisfying(GraphQLTypeReference.class,
                ref -> assertThat(ref.getName()).isEqualTo("QueryFilmsConnectionFacets"));

        var facetsSchema = ((FacetsType) bctx.types.get("QueryFilmsConnectionFacets")).schemaType();
        for (var fieldName : List.of("rating", "length")) {
            var perFacet = facetsSchema.getFieldDefinition(fieldName);
            assertThat(perFacet.getType())
                .as("per-facet field '%s' must be a nullable list (no field-level NonNull)", fieldName)
                .isInstanceOf(GraphQLList.class);
            assertThat(((GraphQLList) perFacet.getType()).getWrappedType())
                .as("per-facet list elements stay non-null")
                .isInstanceOf(GraphQLNonNull.class);
        }
    }

    @Test
    void facetValueTypes_mirrorTheFilterElementScalarAndNullability() {
        String sdl = """
            enum Rating { G PG }
            type Film { id: ID! }
            input FilmFilter {
                rating: [Rating!] @field(name: "rating") @asFacet
                length: [Int] @field(name: "length") @asFacet
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var nonNullValue = (FacetValueType) bctx.types.get("RatingFacetValue");
        assertThat(nonNullValue.valueTypeName()).isEqualTo("Rating");
        assertThat(nonNullValue.valueNullable()).isFalse();
        assertThat(nonNullValue.schemaType().getFieldDefinition("value").getType())
            .as("a non-null filter element yields a non-null facet value")
            .isInstanceOf(GraphQLNonNull.class);
        assertThat(nonNullValue.schemaType().getFieldDefinition("count").getType())
            .isInstanceOf(GraphQLNonNull.class);

        var nullableValue = (FacetValueType) bctx.types.get("IntFacetValueOrNull");
        assertThat(nullableValue.valueTypeName()).isEqualTo("Int");
        assertThat(nullableValue.valueNullable()).isTrue();
        assertThat(nullableValue.schemaType().getFieldDefinition("value").getType())
            .as("a nullable filter element yields a nullable facet value (the NULL bucket round-trips)")
            .isInstanceOf(GraphQLTypeReference.class);
    }

    @Test
    void filterWithoutAsFacet_synthesisesNoFacetSurface() {
        String sdl = """
            type Film { id: ID! }
            input FilmFilter {
                title: String @field(name: "title")
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var conn = (ConnectionType) bctx.types.get("QueryFilmsConnection");
        assertThat(conn.facets()).isEmpty();
        assertThat(conn.schemaType().getFieldDefinition("facets")).isNull();
        assertThat(bctx.types.get("QueryFilmsConnectionFacets")).isNull();
    }

    @Test
    void malformedAsFacet_isSkippedByTheSynthesisWalk() {
        // The walk projects only well-formed facets; each malformed application is rejected with a
        // named build diagnostic by GraphitronSchemaBuilder's facet-misuse reduction (pipeline-tier
        // coverage in FacetedConnectionPipelineTest), so nothing half-synthesised reaches the model.
        String sdl = """
            type Film { id: ID! }
            input FilmFilter {
                noColumn: [String!] @asFacet
                conditionBound: [String!] @field(name: "title") @condition @asFacet
            }
            type Query {
                films(filter: FilmFilter): [Film!]! @asConnection
            }
            """;
        var bctx = buildBuildContext(sdl);

        promoteAll(bctx);

        var conn = (ConnectionType) bctx.types.get("QueryFilmsConnection");
        assertThat(conn.facets()).isEmpty();
        assertThat(conn.schemaType().getFieldDefinition("facets")).isNull();
        assertThat(bctx.types.get("QueryFilmsConnectionFacets")).isNull();
    }

    private static GraphQLObjectType connSchema(BuildContext bctx, String name) {
        return ((ConnectionType) bctx.types.get(name)).schemaType();
    }

    private static GraphQLObjectType edgeSchema(BuildContext bctx, String name) {
        return ((EdgeType) bctx.types.get(name)).schemaType();
    }

    private static GraphQLObjectType pageInfoSchema(BuildContext bctx) {
        return ((PageInfoType) bctx.types.get("PageInfo")).schemaType();
    }

    private static List<String> tagNames(GraphQLObjectType type) {
        return type.getAppliedDirectives("tag").stream()
            .map(d -> (String) d.getArgument("name").getValue())
            .toList();
    }

    /**
     * Drives {@link ConnectionPromoter#synthesiseForField} over every object-type field of the
     * context, standing in for the field-first walk that the real builder runs, and returns the
     * built {@link ConnectionSynthesisRelation}, the walk's own product (no second path).
     */
    private static ConnectionSynthesisRelation promoteAll(BuildContext bctx) {
        var builder = new ConnectionSynthesisRelation.Builder();
        for (var t : bctx.schema.getAllTypesAsList()) {
            if (t.getName().startsWith("_")) continue;
            if (!(t instanceof GraphQLObjectType objType)) continue;
            for (var fieldDef : objType.getFieldDefinitions()) {
                ConnectionPromoter.synthesiseForField(bctx, objType, fieldDef, builder);
            }
        }
        return builder.build(bctx.types);
    }

    private static BuildContext buildBuildContext(String sdl) {
        TypeDefinitionRegistry registry = new SchemaParser().parse(prelude() + sdl);
        return GraphitronSchemaBuilder.buildContextForTests(AttributedRegistry.from(registry), FIXTURE_CTX);
    }

    private static String prelude() {
        try (InputStream is = SchemaLoader.class.getResourceAsStream("directives.graphqls")) {
            if (is == null) throw new IllegalStateException("directives.graphqls not found on classpath");
            return new String(is.readAllBytes(), StandardCharsets.UTF_8) + "\n";
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
