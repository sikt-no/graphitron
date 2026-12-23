package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.generated.federated.Graphitron;
import no.sikt.graphitron.generated.federated.schema.FetcherErrorResponse;
import no.sikt.graphitron.generated.federated.schema.GraphitronClientException;
import no.sikt.graphitron.generated.federated.schema.GraphitronContext;
import no.sikt.graphitron.generated.federated.util.NodeIdEncoder;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;

/**
 * End-to-end tests that exercise the federation entity dispatcher (the generated
 * {@code EntityFetcherDispatch}) against a real PostgreSQL database. Verifies the
 * runtime path: representation → most-specific resolvable alternative → per-tenant SELECT
 * via {@code VALUES (idx, ...)} derived table → scatter back to original positions.
 */
@ExecutionTier
class FederationEntitiesDispatchTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final java.util.concurrent.atomic.AtomicInteger QUERY_COUNT = new java.util.concurrent.atomic.AtomicInteger();

    @BeforeAll
    static void startDatabase() throws Exception {
        dsl = SakilaDatabase.dsl();
        // Counts JDBC round-trips: the tests that care reset it before executing.
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    QUERY_COUNT.incrementAndGet();
                }
            }));

        graphql = Graphitron.newGraphQL().build();
    }


    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query, Map<String, Object> variables) {
        var input = Graphitron.newExecutionInput(dsl)
            .query(query)
            .variables(variables)
            .build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** Executes without asserting on errors, for the cases that answer with one. */
    private ExecutionResult executeRaw(String query, Map<String, Object> variables) {
        return graphql.execute(Graphitron.newExecutionInput(dsl)
            .query(query)
            .variables(variables)
            .build());
    }

    private static final String TYPENAME_ONLY =
        "query Q($reps: [_Any!]!) { _entities(representations: $reps) { __typename } }";

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entitiesOf(ExecutionResult result) {
        return (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
    }

    /** The one error {@code result} carries, asserted to sit at slot {@code index}, unredacted. */
    private static GraphQLError singleErrorAt(ExecutionResult result, int index) {
        assertThat(result.getErrors()).hasSize(1);
        var error = result.getErrors().get(0);
        assertThat(error.getPath()).containsExactly("_entities", index);
        assertThat(error.getMessage()).doesNotContain("Reference:");
        return error;
    }

    /**
     * Happy path for a {@code @node} type's {@code NODE_ID}-shape alternative: the rep
     * carries a base64 NodeId; the dispatcher decodes it, runs a single SELECT via the
     * derived-table join, and returns the row with the requested fields plus the
     * synthetic {@code __typename}.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_resolveSingleNodeIdRep_returnsHydratedRow() {
        String customerId = NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Customer { firstName lastName } } }",
            Map.of("reps", List.of(Map.of("__typename", "Customer", "id", customerId))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "Customer");
        assertThat(entities.get(0)).containsKey("firstName");
        assertThat(entities.get(0)).containsKey("lastName");
    }

    /**
     * A node another subgraph owns, which this one contributes {@code name} to: its authored
     * {@code @key(fields: "id")} makes {@code _entities} resolve a representation here, the id decoded
     * with the stub's own type id over its key columns, while {@code Query.node} answers the same id
     * with {@code null}, the stub being no node this subgraph serves by its id.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_resolveAStubByItsAuthoredNodeIdKey_whileQueryNodeAnswersNull() {
        String id = NodeIdEncoder.encode("LS", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!, $id: ID!) { _entities(representations: $reps) {"
            + " __typename ... on LanguageStub { name } } node(id: $id) { id } }",
            Map.of("reps", List.of(Map.of("__typename", "LanguageStub", "id", id)), "id", id));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).singleElement().satisfies(entity -> {
            assertThat(entity).containsEntry("__typename", "LanguageStub");
            assertThat(((String) entity.get("name")).strip()).isEqualTo("English");
        });
        assertThat(data).containsEntry("node", null);
    }

    /**
     * Address carries a legacy key shape, {@code (address_id, city_id)}: a rep whose id was minted
     * in it resolves to the row, the conversion running inside the dispatcher's decode, and the id
     * the entity answers is the current form.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_resolveARepWhoseIdIsInTheLegacyKeyShape() {
        String legacy = NodeIdEncoder.encode("Address", 1, 300);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Address { id addressId } } }",
            Map.of("reps", List.of(Map.of("__typename", "Address", "id", legacy))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).singleElement().satisfies(entity -> {
            assertThat(entity).containsEntry("addressId", 1);
            assertThat(entity).containsEntry("id", NodeIdEncoder.encode("Address", 1));
        });
    }

    /**
     * Order preservation under federation's exact-position contract: a single
     * {@code _entities} call with three reps of mixed {@code __typename} returns results
     * in the same order. Carrying {@code idx} through SQL makes order a SQL property,
     * not a Java post-processing step.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_mixedTypenames_preserveOrder() {
        String customer1 = NodeIdEncoder.encode("Customer", 1);
        String film1 = NodeIdEncoder.encode("Film", 1);
        String customer2 = NodeIdEncoder.encode("Customer", 2);

        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename"
            + " ... on Customer { firstName }"
            + " ... on Film { title }"
            + " } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Customer", "id", customer1),
                Map.of("__typename", "Film", "id", film1),
                Map.of("__typename", "Customer", "id", customer2))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).containsEntry("__typename", "Customer");
        assertThat(entities.get(1)).containsEntry("__typename", "Film");
        assertThat(entities.get(2)).containsEntry("__typename", "Customer");
    }

    /**
     * Empty representations list returns an empty list cleanly, with no SELECT issued and
     * no NPE.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_emptyRepresentations_returnsEmptyList() {
        Map<String, Object> data = execute(
            "{ _entities(representations: []) { __typename } }",
            Map.of());
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).isEmpty();
    }

    /**
     * A {@code __typename} this subgraph does not declare means the supergraph and the subgraph
     * disagree: the slot is {@code null} and a client error, unredacted and naming the type as
     * received, sits at that slot's path. A {@code null} element of {@code [_Entity]!} is a legal
     * answer, so nothing downstream would report it otherwise.
     */
    @Test
    void entities_unknownTypename_nullSlotWithAnErrorAtItsPath() {
        var result = executeRaw(TYPENAME_ONLY,
            Map.of("reps", List.of(Map.of("__typename", "DoesNotExist", "id", "garbage"))));
        assertThat(entitiesOf(result)).containsExactly((Map<String, Object>) null);
        assertThat(singleErrorAt(result, 0).getMessage())
            .isEqualTo("Cannot resolve entity with __typename 'DoesNotExist'.");
    }

    /**
     * The goal's example: an unknown type in the middle of a batch errors its own slot while the
     * representations around it resolve as they would alone.
     */
    @Test
    void entities_unknownTypenameInABatch_errorsItsSlotWhileTheRestResolve() {
        var result = executeRaw(TYPENAME_ONLY,
            Map.of("reps", List.of(
                Map.of("__typename", "Customer", "id", NodeIdEncoder.encode("Customer", 1)),
                Map.of("__typename", "DoesNotExist", "id", "x"),
                Map.of("__typename", "Film", "id", NodeIdEncoder.encode("Film", 1)))));
        var entities = entitiesOf(result);
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).containsEntry("__typename", "Customer");
        assertThat(entities.get(1)).isNull();
        assertThat(entities.get(2)).containsEntry("__typename", "Film");
        assertThat(singleErrorAt(result, 1).getMessage())
            .isEqualTo("Cannot resolve entity with __typename 'DoesNotExist'.");
    }

    /**
     * A representation with no {@code __typename} names no type to dispatch to: {@code null} with
     * an error at its slot, the valid representation beside it resolving.
     */
    @Test
    void entities_representationWithoutTypename_nullSlotWithAnError() {
        var result = executeRaw(TYPENAME_ONLY,
            Map.of("reps", List.of(
                Map.of("__typename", "Film", "id", NodeIdEncoder.encode("Film", 1)),
                Map.of("id", NodeIdEncoder.encode("Film", 2)))));
        var entities = entitiesOf(result);
        assertThat(entities).hasSize(2);
        assertThat(entities.get(0)).containsEntry("__typename", "Film");
        assertThat(entities.get(1)).isNull();
        assertThat(singleErrorAt(result, 1).getMessage())
            .isEqualTo("Cannot resolve entity: the representation has no __typename.");
    }

    /**
     * The slot error is a client error, so the configured {@code FetcherErrorResponse} rewords it
     * through {@code clientErrorMessage} like any other.
     */
    @Test
    void entities_unknownTypename_errorIsRewordedByTheConfiguredResponse() {
        FetcherErrorResponse rewording = new FetcherErrorResponse() {
            @Override
            public String clientErrorMessage(GraphitronClientException error, DataFetchingEnvironment env) {
                return "reworded: " + error.getMessage();
            }
        };
        var result = graphql.execute(Graphitron.newExecutionInput(dsl)
            .query(TYPENAME_ONLY)
            .variables(Map.of("reps", List.of(Map.of("__typename", "DoesNotExist", "id", "x"))))
            .graphQLContext(b -> b.put(FetcherErrorResponse.class, rewording))
            .build());
        assertThat(entitiesOf(result)).containsExactly((Map<String, Object>) null);
        assertThat(singleErrorAt(result, 0).getMessage())
            .isEqualTo("reworded: Cannot resolve entity with __typename 'DoesNotExist'.");
    }

    /**
     * Garbage NodeId (fails to decode through {@link NodeIdEncoder#decodeValues}) yields a
     * null slot, not an NPE or wrong-row return.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_garbageNodeId_yieldsNullSlot() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename } }",
            Map.of("reps", List.of(Map.of("__typename", "Customer", "id", "not-a-base64-id"))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).isNull();
    }

    /**
     * A well-formed NodeId whose decoded key has too few parts for a composite-key
     * {@code @node} type ({@code FilmActor}, PK actor_id + film_id) yields a null slot,
     * not a 500: the dispatcher's arity guard skips the rep instead of indexing past the
     * decoded array, whose out-of-bounds message would leak unredacted through the federation
     * error surface. Since the {@link #execute} helper asserts the errors list is empty, a
     * null slot with no error is exactly the contract.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_compositeNodeIdUnderArity_yieldsNullSlotNoError() {
        String underArity = NodeIdEncoder.encode("FilmActor", 1); // one key part; FilmActor needs two
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on FilmActor { filmId actorId } } }",
            Map.of("reps", List.of(Map.of("__typename", "FilmActor", "id", underArity))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).isNull();
    }

    /**
     * Over-arity companion: a NodeId with too many key parts whose valid 2-part prefix
     * ({@code actor_id=1, film_id=1}) IS an existing row. The {@code != N} arity guard rejects
     * it rather than dropping the extra part and resolving the prefix row: the rep is skipped
     * and its slot stays null, so a client cannot address a row by a longer id than the type's
     * key admits.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_compositeNodeIdOverArity_yieldsNullNotWrongRow() {
        String overArity = NodeIdEncoder.encode("FilmActor", 1, 1, 999); // 2-part prefix (1,1) is real
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on FilmActor { filmId actorId } } }",
            Map.of("reps", List.of(Map.of("__typename", "FilmActor", "id", overArity))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0))
            .as("over-arity id must not silently resolve its valid 2-part prefix row")
            .isNull();
    }

    /**
     * A node-id representation whose key value is not a value of its column, wrapped
     * ({@code 4294967297} is 2^32 + 1, which a lenient coercion turns into customer 1) or
     * non-numeric, beside a valid one: the undecodable rep's slot is null with no error, and the
     * valid rep resolves. Nothing is bound into SQL for the refused rep.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_nodeIdKeyValueNotOfItsColumn_yieldsNullSlotBesideAValidRep() {
        for (String key : List.of("4294967297", "abc")) {
            String bad = NodeIdEncoder.encode("Customer", key);
            String valid = NodeIdEncoder.encode("Customer", 2);
            Map<String, Object> data = execute(
                "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
                + " __typename ... on Customer { customerId } } }",
                Map.of("reps", List.of(
                    Map.of("__typename", "Customer", "id", bad),
                    Map.of("__typename", "Customer", "id", valid))));
            List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
            assertThat(entities).as("key value '%s'", key).hasSize(2);
            assertThat(entities.get(0)).as("key value '%s'", key).isNull();
            assertThat(entities.get(1)).containsEntry("customerId", 2);
        }
    }

    /**
     * A {@code @key} representation whose authored key value would wrap its {@code int4} column
     * onto city 1: a null slot with no error, not city 1. The documented coercion stays for a
     * value that does not wrap, which the valid sibling rep shows.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_directKeyValueWrapsItsColumn_yieldsNullSlotNotTheWrappedRow() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on City { cityId } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "City", "cityId", 4294967297L),
                Map.of("__typename", "City", "cityId", 2))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(2);
        assertThat(entities.get(0)).isNull();
        assertThat(entities.get(1)).containsEntry("cityId", 2);
    }

    /**
     * DIRECT-shape alternative: Film carries {@code @key(fields: "filmId")} and a rep with
     * {@code filmId: 1} resolves through the column-value path (not NodeId decode). Same
     * SQL shape as the NODE_ID path; only the rep-to-column-values translation differs.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_directShapeKey_resolvesViaColumnValue() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Film { title } } }",
            Map.of("reps", List.of(Map.of("__typename", "Film", "filmId", 1))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "Film");
        assertThat(entities.get(0)).containsKey("title");
    }

    /**
     * A same-table child over the primary-key reference under an entity: three representations for
     * three films each get
     * their own film's title under {@code sameRow}, never one row shared by the batch.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_sameRowChild_readsEachEntitysOwnRow() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " ... on Film { filmId title sameRow { title } } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Film", "filmId", 1),
                Map.of("__typename", "Film", "filmId", 2),
                Map.of("__typename", "Film", "filmId", 3))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).extracting(e -> e.get("filmId")).containsExactly(1, 2, 3);
        assertThat(entities).allSatisfy(e ->
            assertThat((Map<String, Object>) e.get("sameRow")).containsEntry("title", e.get("title")));
        assertThat(entities).extracting(e -> ((Map<String, Object>) e.get("sameRow")).get("title"))
            .doesNotHaveDuplicates();
    }

    /**
     * Type-scoped selection set: a single _entities call with two __typenames and inline
     * fragments resolves each entity with its own fragment's fields. graphql-java's
     * {@code DataFetchingFieldSelectionSet} is type-scoped at the {@code _entities} DFE
     * call site, so {@code <TypeName>.$project} walking it picks up only the inline
     * fragment scoped to that __typename.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_typeScopedSelectionSet_resolvesEachTypesOwnFields() {
        String customerId = NodeIdEncoder.encode("Customer", 1);
        String filmId = NodeIdEncoder.encode("Film", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename"
            + " ... on Customer { firstName lastName }"
            + " ... on Film { title rentalRate }"
            + " } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Customer", "id", customerId),
                Map.of("__typename", "Film", "id", filmId))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(2);
        assertThat(entities.get(0))
            .containsOnlyKeys("__typename", "firstName", "lastName")
            .containsEntry("__typename", "Customer")
            .containsEntry("firstName", "Mary")
            .containsEntry("lastName", "Smith");
        assertThat(entities.get(1))
            .containsOnlyKeys("__typename", "title", "rentalRate")
            .containsEntry("__typename", "Film")
            .containsEntry("title", "ACADEMY DINOSAUR");
        assertThat(((Number) entities.get(1).get("rentalRate")).doubleValue()).isEqualTo(0.99);
    }

    // The per-tenant partition proof lives with the multi-tenant fixture: a batch spanning tenants
    // issues one SELECT per tenant-homogeneous group, proven with inferred bindings (no getTenantId
    // override) in TenantDivinedRoutingExecutionTest.nodes_batchSpanningTenants_partitionsPerDecodedTenant
    // for Query.nodes, which reads apart from _entities, through loaders per node type and tenant.

    /**
     * Multi-alternative dispatch: Film carries both a synthesised NODE_ID alternative
     * (from {@code @node}) and a DIRECT alternative (from {@code @key(fields: "filmId")}).
     * Reps that supply only {@code id} pick the NODE_ID alternative; reps that supply only
     * {@code filmId} pick the DIRECT alternative. Each rep resolves its own film, in rep order.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_multipleAlternatives_dispatchPerRep() {
        String filmId1 = NodeIdEncoder.encode("Film", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Film { title } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Film", "id", filmId1),
                Map.of("__typename", "Film", "filmId", 2))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(2);
        assertThat(entities).extracting(e -> e.get("__typename"), e -> e.get("title"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("Film", "ACADEMY DINOSAUR"),
                org.assertj.core.groups.Tuple.tuple("Film", "ACE GOLDFINGER"));
    }

    /**
     * Empty selection-set sanity: querying only {@code __typename} on an entity returns
     * the type discriminator without requesting any actual columns. The synthetic
     * {@code __typename} literal is always projected, so the rep still resolves.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_typenameOnly_resolvesWithoutFieldProjection() {
        String customerId = NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) { __typename } }",
            Map.of("reps", List.of(Map.of("__typename", "Customer", "id", customerId))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "Customer");
    }

    /**
     * Compound key: {@code FilmActor @key(fields: "filmId actorId")} resolves a rep
     * carrying both column values via a {@code VALUES (idx, film_id, actor_id) JOIN
     * film_actor ON ...} derived-table SELECT. Verifies the dispatcher's multi-column
     * Row arity emission.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_compoundKey_resolvesWithBothColumnValues() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on FilmActor { filmId actorId } } }",
            Map.of("reps", List.of(Map.of(
                "__typename", "FilmActor",
                "filmId", 1,
                "actorId", 2))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "FilmActor");
        assertThat(entities.get(0)).containsEntry("filmId", 1);
        assertThat(entities.get(0)).containsEntry("actorId", 2);
    }

    /**
     * Compound key partial match: a rep that omits one of the two required fields does
     * not match the alternative, so federation surfaces a resolution failure (null slot)
     * rather than silently picking up a different match.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_compoundKey_partialMatchYieldsNullSlot() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename } }",
            Map.of("reps", List.of(Map.of(
                "__typename", "FilmActor",
                "filmId", 1)))); // actorId missing
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).isNull();
    }

    /**
     * City's {@code @key(fields: "cityId countryName", resolvable: false)} selects a field read
     * through a {@code @reference} path, which only a key this subgraph does not resolve by may. City
     * stays an entity by its {@code cityId} key: a representation carrying both fields resolves
     * through it, the dispatch skipping the non-resolvable alternative, so {@code countryName} is
     * never matched, here a value that is not the city's country at all.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_nonResolvableKeyOverAPathField_resolvesThroughTheResolvableKeyItCovers() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on City { cityId cityName } } }",
            Map.of("reps", List.of(Map.of(
                "__typename", "City", "cityId", 1, "countryName", "NOT ITS COUNTRY"))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0))
            .containsEntry("__typename", "City")
            .containsEntry("cityId", 1)
            .containsKey("cityName");
    }

    /**
     * A City representation carrying only the non-resolvable key's path field matches no
     * alternative this subgraph resolves by: a {@code null} slot with no error, as for a resolvable
     * entity whose keys the representation does not cover, unlike Language, which has no
     * resolvable key at all and answers with an error.
     */
    @Test
    void entities_onlyANonResolvableKeysPathField_yieldsNullSlotWithNoError() {
        var result = executeRaw(TYPENAME_ONLY,
            Map.of("reps", List.of(Map.of("__typename", "City", "countryName", "Canada"))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(entitiesOf(result)).containsExactly((Map<String, Object>) null);
    }

    /**
     * Most-specific tie-break: Film carries {@code @key(fields: "filmId")} and
     * {@code @key(fields: "filmId title")}. A representation that supplies both fields must
     * select the compound alternative (more required fields wins; ties broken by declaration
     * order). The compound alternative matches on {@code title} as well, so a rep whose title
     * disagrees with the row resolves to null where the simple alternative would have found
     * film 1.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_mostSpecificTieBreak_selectsCompoundOverSimple() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Film { title } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Film", "filmId", 1, "title", "ACADEMY DINOSAUR"),
                Map.of("__typename", "Film", "filmId", 1, "title", "NOT THIS FILM"))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(2);
        assertThat(entities.get(0))
            .containsEntry("__typename", "Film")
            .containsEntry("title", "ACADEMY DINOSAUR");
        assertThat(entities.get(1))
            .as("the title is part of the match, so a wrong title finds no film")
            .isNull();
    }

    /**
     * {@code @key(fields: "languageId", resolvable: false)} on a non-{@code @node} type:
     * Language declares its only key for reference, so this subgraph resolves no Language. The
     * router never sends one here, so receiving one is the same disagreement as an unknown type:
     * {@code null} with the same error, even for a rep that matches the declared key.
     */
    @Test
    void entities_typeWithNoResolvableKey_nullSlotWithAnError() {
        var result = executeRaw(TYPENAME_ONLY,
            Map.of("reps", List.of(Map.of("__typename", "Language", "languageId", 1))));
        assertThat(entitiesOf(result)).containsExactly((Map<String, Object>) null);
        assertThat(singleErrorAt(result, 0).getMessage())
            .isEqualTo("Cannot resolve entity with __typename 'Language'.");
    }

    /**
     * A federation customizer that calls {@code fb.fetchEntities(...)} replaces the default
     * dispatcher entirely: the subsequent {@code _entities} call hits the consumer's fetcher,
     * never the generated one. Locks the documented customizer order ("federation customizer
     * runs after Graphitron's defaults attach").
     */
    @Test
    void entities_customizerReplacesDefaultFetchEntities() {
        var customCalled = new java.util.concurrent.atomic.AtomicBoolean();
        GraphQLSchema customised = Graphitron.buildSchema(b -> {}, fed -> fed.fetchEntities(env -> {
            customCalled.set(true);
            return java.util.concurrent.CompletableFuture.completedFuture(java.util.List.of());
        }));
        var customGraphql = GraphQL.newGraphQL(customised).build();
        var input = Graphitron.newExecutionInput(dsl)
            .query("{ _entities(representations: [{__typename: \"Film\", filmId: 1}]) { __typename } }")
            .build();
        customGraphql.execute(input);
        assertThat(customCalled.get())
            .as("custom fetchEntities must run when registered via the federation customizer")
            .isTrue();
    }

    /**
     * A federated {@code _entities} query that selects both {@code id} (the NodeId-encoded
     * primary key) and a sibling SDL field whose {@code @field(name:)} resolves to the same
     * underlying column resolves both fields.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_nodeIdAndOverlappingSiblingField_resolves() {
        String customerNodeId = NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Customer { id customerId firstName } } }",
            Map.of("reps", List.of(Map.of("__typename", "Customer", "id", customerNodeId))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "Customer");
    }

    /**
     * A representations-driven {@code _entities} fetch that selects <em>only</em> a
     * {@code @service} child: the key arrives via the representation ({@code cityId}) and is
     * deliberately not re-selected in the sub-selection (the Apollo Router shape: the router
     * selects just the fields it needs and supplies key columns through the representation).
     * The entity dispatch SELECT goes through {@code City.$project}, which must force-project
     * {@code CITY_ID} (the service child's SourceKey column) so the DataLoader key extraction
     * finds it on the row; without it the extraction's {@code source.get(Tables.CITY.CITY_ID)}
     * reads a field the SELECT omitted, which jOOQ rejects, and the request fails before the
     * batch is dispatched. City is the unmasked fixture: no other child of City force-projects
     * the key column.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_serviceChildOnly_keyNotReselected_resolvesNonNull() {
        // Seed: city_id 1 = 'Lethbridge' (first row of the city INSERT in init.sql).
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on City { cityUppercase } } }",
            Map.of("reps", List.of(Map.of("__typename", "City", "cityId", 1))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "City");
        assertThat((String) entities.get(0).get("cityUppercase"))
            .as("service child must resolve non-null when the key is supplied only via the representation")
            .isEqualTo("LETHBRIDGE");
    }

    /**
     * A representations-driven {@code _entities} fetch that selects <em>only</em> a
     * typed-{@code TableRecord}-sourced {@code @service} child whose body needs a column the
     * framework does not supply. This is the PK-only contract end to end: the framework hands over
     * {@code FILM_ID} and nothing else, and the service batch-fetches the {@code title} it needs
     * through the injected {@code DSLContext}.
     *
     * <p>Both children are {@code SourceKey.Wrap.TableRecord} and both services fetch their own
     * non-key data, so neither the wrap nor the fetch separates this from its sibling
     * ({@link #entities_serviceChildOnly_keyNotReselected_resolvesNonNull}). The method does:
     * {@code titleTitlecase} is the example the reverted full-row premise was introduced for, having
     * read {@code film.getTitle()} straight off the parent record instead of fetching it. Pinning
     * its corrected form here, with {@code title} deliberately unselected, is the direct check that
     * the revert holds under federation. No federation fixture pins the {@code Wrap.Row} arm and
     * none needs to: the gated correlation-key arms take {@code sourceKey().columns()} for every
     * wrap alike, so the projection this test guards cannot vary by wrap, and the Row arm's own
     * resolution is pinned at the execution tier by
     * {@link GraphQLQueryTest#cities_cityLowercase_withoutKeyFieldSelected_resolvesViaRow1Source}.
     *
     * <p>The federation scenario is what makes it worth pinning separately: the key arrives in the
     * representation rather than in the client's selection, so the selected service field's own
     * arm is the only thing projecting {@code FILM_ID}. If it stopped doing so, the entity
     * dispatch SELECT would omit it and the extraction's
     * {@code source.get(Tables.FILM.FILM_ID)} would read a field absent from the row type, which
     * jOOQ rejects. No key record is built and the service is never entered; the request fails
     * through {@code ErrorRouter} rather than resolving against a partial key.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_tableRecordServiceChildOnly_serviceFetchedColumnResolvesNonNull() {
        // Seed: film_id 1 = 'ACADEMY DINOSAUR' (first row of the film INSERT in init.sql).
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Film { titleTitlecase } } }",
            Map.of("reps", List.of(Map.of("__typename", "Film", "filmId", 1))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0)).containsEntry("__typename", "Film");
        assertThat((String) entities.get(0).get("titleTitlecase"))
            .as("TableRecord-sourced service child resolves when its key is supplied only via the "
                + "representation and its own batched fetch supplies the non-key data")
            .isEqualTo("Academy Dinosaur");
    }

    /**
     * Compound key batching: multiple reps of the same {@code (typename, alternative,
     * tenantId)} batch through the {@code VALUES (idx, ...)} derived table and scatter back to
     * their rep positions.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_compoundKeyBatch_resolvesEachRepInPosition() {
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on FilmActor { filmId actorId } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "FilmActor", "filmId", 1, "actorId", 1),
                Map.of("__typename", "FilmActor", "filmId", 1, "actorId", 2),
                Map.of("__typename", "FilmActor", "filmId", 2, "actorId", 1))));
        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).extracting(e -> e.get("filmId"), e -> e.get("actorId"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(1, 1),
                org.assertj.core.groups.Tuple.tuple(1, 2),
                org.assertj.core.groups.Tuple.tuple(2, 1));
    }
    /**
     * Entities are read through a loader per (type, key alternative, connection key): representations
     * of two types and two alternatives, interleaved, answer in representation order, and each
     * (type, alternative) group is one statement however many representations it holds.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_twoTypesTwoAlternatives_answerInOrderWithOneStatementPerGroup() {
        String film1 = NodeIdEncoder.encode("Film", 1);
        String film3 = NodeIdEncoder.encode("Film", 3);
        String customer1 = NodeIdEncoder.encode("Customer", 1);
        String customer2 = NodeIdEncoder.encode("Customer", 2);

        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Film { filmId } ... on Customer { customerId } } }",
            Map.of("reps", List.of(
                Map.of("__typename", "Film", "id", film1),
                Map.of("__typename", "Customer", "id", customer2),
                Map.of("__typename", "Film", "filmId", 2),
                Map.of("__typename", "Film", "id", film3),
                Map.of("__typename", "Customer", "id", customer1),
                Map.of("__typename", "Film", "filmId", 4))));

        List<Map<String, Object>> entities = (List<Map<String, Object>>) data.get("_entities");
        assertThat(entities).extracting(e -> e.get("__typename"), e -> e.get("filmId"), e -> e.get("customerId"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("Film", 1, null),
                org.assertj.core.groups.Tuple.tuple("Customer", null, 2),
                org.assertj.core.groups.Tuple.tuple("Film", 2, null),
                org.assertj.core.groups.Tuple.tuple("Film", 3, null),
                org.assertj.core.groups.Tuple.tuple("Customer", null, 1),
                org.assertj.core.groups.Tuple.tuple("Film", 4, null));
        assertThat(QUERY_COUNT.get())
            .as("one statement per (type, alternative): Film by id, Film by filmId, Customer by id")
            .isEqualTo(3);
    }

    /**
     * A failed batch nulls only its own slots: the Customer batch's statement fails (its listener
     * throws), its two slots answer null with an error at each one's own path, and the Film slots
     * between them still answer their rows.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_aFailingBatch_nullsOnlyItsOwnSlots() {
        DSLContext failing = dsl.configuration().derive(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    if (ctx.sql() != null && ctx.sql().contains("\"customer\"")) {
                        throw new IllegalStateException("customer batch failed on purpose");
                    }
                }
            })).dsl();
        var result = graphql.execute(Graphitron.newExecutionInput(failing)
            .query("query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
                + " __typename ... on Film { filmId } ... on Customer { customerId } } }")
            .variables(Map.of("reps", List.of(
                Map.of("__typename", "Customer", "id", NodeIdEncoder.encode("Customer", 1)),
                Map.of("__typename", "Film", "id", NodeIdEncoder.encode("Film", 1)),
                Map.of("__typename", "Customer", "id", NodeIdEncoder.encode("Customer", 2)))))
            .build());

        List<Map<String, Object>> entities = entitiesOf(result);
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).isNull();
        assertThat(entities.get(1)).containsEntry("filmId", 1);
        assertThat(entities.get(2)).isNull();
        assertThat(result.getErrors()).extracting(GraphQLError::getPath)
            .containsExactlyInAnyOrder(List.of("_entities", 0), List.of("_entities", 2));
    }

    /**
     * A list past the operation's limit on representations fails the field with one client error,
     * before any representation is read: the malformed id in it is never decoded and no statement runs.
     * On the escape hatch the limit is the request's context entry under its class.
     */
    @Test
    void entities_aListPastTheRepresentationLimit_failsTheFieldBeforeAnyKeyIsRead() {
        no.sikt.graphitron.generated.federated.schema.RepresentationLimit limit = env -> 2;
        QUERY_COUNT.set(0);
        var result = graphql.execute(Graphitron.newExecutionInput(dsl)
            .query(TYPENAME_ONLY)
            .variables(Map.of("reps", List.of(
                Map.of("__typename", "Film", "id", NodeIdEncoder.encode("Film", 1)),
                Map.of("__typename", "Film", "id", "not-a-node-id"),
                Map.of("__typename", "Film", "filmId", 2))))
            .graphQLContext(b -> b.put(no.sikt.graphitron.generated.federated.schema.RepresentationLimit.class, limit))
            .build());

        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getPath()).isEqualTo(List.of("_entities"));
            assertThat(error.getMessage()).isEqualTo("_entities takes at most 2 representations in one request,"
                + " and this request gives more. Ask for fewer entities in one request.");
        });
        Object data = result.getData();
        assertThat(data).as("_entities is [_Entity]!, so the refusal reaches data").isNull();
        assertThat(QUERY_COUNT.get()).as("no statement runs for a refused field").isZero();
    }

    /**
     * A source that refuses the key with no parts answers every representation null with no error
     * on the owned path, exactly as a representation that names no row: a refused key cannot be
     * told from an absent one.
     */
    @Test
    @SuppressWarnings("unchecked")
    void entities_aSourceRefusingTheKey_answersNullWithNoError() {
        var runtime = Graphitron.runtime(org.jooq.SQLDialect.POSTGRES);
        var engine = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
        no.sikt.graphitron.generated.federated.schema.ConnectionSource refusing = key -> {
            throw new no.sikt.graphitron.generated.federated.schema.KeyNotPermitted("not for this request");
        };

        var result = engine.execute(Graphitron.newOwnedExecutionInput(refusing)
            .query("query Q($reps: [_Any!]!) { _entities(representations: $reps) {"
                + " __typename ... on Film { filmId } ... on Customer { customerId } } }")
            .variables(Map.of("reps", List.of(
                Map.of("__typename", "Film", "id", NodeIdEncoder.encode("Film", 1)),
                Map.of("__typename", "Film", "filmId", 2),
                Map.of("__typename", "Customer", "id", NodeIdEncoder.encode("Customer", 1))))));

        assertThat(result.getErrors()).isEmpty();
        assertThat(entitiesOf(result)).containsExactly(null, null, null);
    }
}
