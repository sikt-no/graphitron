package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.EachTestRolledBack;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ErrorType;
import graphql.ExecutionInput;
import graphql.GraphQL;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.schema.GraphitronContext;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.INTEGER;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.assertj.core.api.InstanceOfAssertFactories.map;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;

/**
 * End-to-end tests that execute GraphQL queries against a real PostgreSQL database
 * using the generated wiring, field resolvers, and table methods.
 *
 * <p>This verifies that the generated code actually works — not just that it compiles.
 */
@ExecutionTier
@ExtendWith(EachTestRolledBack.class)
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>; casts to typed shapes are inherent to the assertion style
class GraphQLQueryTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger QUERY_COUNT = new AtomicInteger();

    @BeforeAll
    static void startDatabase() throws Exception {
        dsl = SakilaDatabase.rolledBackDsl();

        // Count JDBC round-trips via an ExecuteListener. Tests that care (DataLoader batching)
        // call QUERY_COUNT.set(0) before executing and assert on the count afterward.
        dsl.configuration().set(COUNTING);

        graphql = Graphitron.newGraphQL().build();
    }

    /** Adds one to {@link #QUERY_COUNT} for every statement a context it is set on executes. */
    private static final org.jooq.ExecuteListenerProvider COUNTING = new org.jooq.impl.DefaultExecuteListenerProvider(
        new org.jooq.ExecuteListener() {
            @Override
            public void executeStart(org.jooq.ExecuteContext ctx) {
                QUERY_COUNT.incrementAndGet();
            }
        });

    /**
     * Runs {@code reads} in one REPEATABLE READ snapshot of the shared database, on a connection of
     * its own that writes nothing and is rolled back. Every statement of every request run through
     * {@link #executeOn} on the context it is handed reads the snapshot the first statement took, so
     * a sibling's commit cannot fall between two numbers the case compares; the context counts its
     * statements into {@link #QUERY_COUNT} as the class's own does. A committed foreign row is still
     * in the snapshot, so a case reading one asserts over rows it can name or relates one read to
     * another, never to a number over a range siblings write.
     */
    private static void inSnapshot(java.util.function.Consumer<DSLContext> reads) {
        try (var snapshot = SakilaDatabase.dsl()) {
            snapshot.configuration().set(COUNTING);
            snapshot.connection(c -> {
                c.setAutoCommit(false);
                c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            });
            try {
                reads.accept(snapshot);
            } finally {
                snapshot.connection(java.sql.Connection::rollback);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** {@link #execute(String)} on a context other than the class's own. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> executeOn(DSLContext context, String query) {
        var input = Graphitron.newExecutionInput(context, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query, Map<String, Object> variables) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).variables(variables).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /**
     * Executes a query and returns the {@link graphql.ExecutionResult} without asserting
     * on errors — for tests that expect a failure path (e.g. Relay first+last validation).
     */
    private graphql.ExecutionResult executeRaw(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }

    /**
     * Asserts a top-level field resolved to null. Tolerant of graphql-java's non-null propagation:
     * a {@code [T!]!} field returning null bubbles the null to the root, so {@code getData()} may be
     * null outright rather than a map carrying a null value. Either shape means the field did not
     * resolve, which is the point for an errored fetch.
     */
    @SuppressWarnings("unchecked")
    private static void assertFieldNullified(graphql.ExecutionResult result, String field) {
        Object data = result.getData();
        if (data != null) {
            assertThat(((Map<String, Object>) data).get(field)).isNull();
        }
    }

    // ===== The seeded film rows, and why a case narrows to them =====
    //
    // init.sql seeds five films at film_id 1 to 5. Eleven other test classes in this module write to
    // `film`, and on the local-db path (what CI and a contributor sandbox use) every class in the
    // module shares one database, so an unfiltered root field over `film` returns their rows too.
    //
    // "The query returned five films" and "the film table holds only the seed" are different claims.
    // A case here means the first, so it identifies the rows it is about (by id where the query
    // selects one, by title otherwise) and asserts over those. Asserting a row count over an
    // unfiltered root field means the second, and its symptom is this class failing on rows it never
    // wrote. Where a count is genuinely the subject, the query gains a filter that bounds it.

    /** The films {@code init.sql} seeds, in {@code film_id} order. */
    private static final List<Integer> SEEDED_FILM_IDS = List.of(1, 2, 3, 4, 5);

    /** The seeded films' titles, in {@code film_id} order. */
    private static final List<String> SEEDED_FILM_TITLES = List.of(
        "ACADEMY DINOSAUR", "ACE GOLDFINGER", "ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");

    /** The seeded rows of a film list, in the order the query returned them. Needs {@code filmId} selected. */
    private static List<Map<String, Object>> seededById(Map<String, Object> data, String field) {
        return seededById((List<Map<String, Object>>) data.get(field));
    }

    /** The seeded rows of a film list, in the order the query returned them. Needs {@code filmId} selected. */
    private static List<Map<String, Object>> seededById(List<Map<String, Object>> films) {
        return films.stream().filter(f -> SEEDED_FILM_IDS.contains(f.get("filmId"))).toList();
    }

    /**
     * The rows {@code init.sql} seeds into {@code content}, in {@code content_id} order: two FILM
     * and two SHORT. Two other classes in this module insert FILM-typed content rows, so a case
     * over {@code allContent} picks its own rows out by title for the same reason the film cases do.
     */
    private static final List<String> SEEDED_CONTENT_TITLES = List.of(
        "ACADEMY DINOSAUR (extended)", "ACE GOLDFINGER (extended)", "Sunrise", "Interlude");

    /** The seeded rows of a content list, in the order the query returned them. Needs {@code title} selected. */
    private static List<Map<String, Object>> seededContent(List<Map<String, Object>> items) {
        return items.stream().filter(i -> SEEDED_CONTENT_TITLES.contains(i.get("title"))).toList();
    }

    /** A connection field's {@code nodes} list. */
    private static List<Map<String, Object>> nodesOf(Map<String, Object> data, String field) {
        return (List<Map<String, Object>>) ((Map<String, Object>) data.get(field)).get("nodes");
    }

    /**
     * The seeded films' titles out of a node list, in the order the query returned them. For a case
     * whose subject is row order: the seeded rows' relative order is the query's doing, while which
     * other rows sit between them is not.
     */
    private static List<String> seededTitlesInOrder(List<Map<String, Object>> nodes) {
        return nodes.stream()
            .map(n -> (String) n.get("title"))
            .filter(SEEDED_FILM_TITLES::contains)
            .toList();
    }

    /** The seeded rows of a film list, in the order the query returned them. Needs {@code title} selected. */
    private static List<Map<String, Object>> seededByTitle(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream()
            .filter(f -> SEEDED_FILM_TITLES.contains(f.get("title")))
            .toList();
    }

    // ===== The test's own films, for a case about one film's whole cast or content =====
    //
    // Other classes may commit film_actor and content rows into the seeded films, so a case whose
    // claim is a film's whole cast or whole content list reads films of its own instead. They are
    // written on the class's context, whose writes no other connection sees and which
    // EachTestRolledBack rolls back after the test, so nothing another class commits reaches them.
    // Written before the case resets QUERY_COUNT, so a statement count stays the request's own.

    /** Writes a film of the test's own, cast with {@code actors}; returns its {@code film_id}. */
    private static int ownFilm(Integer... actors) {
        int film = ((Number) dsl.fetchValue("insert into film (title, language_id) values (?, 1) returning film_id",
            "GRAPHQL-QUERY-" + java.util.UUID.randomUUID())).intValue();
        for (var actor : actors) {
            dsl.execute("insert into film_actor (actor_id, film_id) values (?, ?)", actor, film);
        }
        return film;
    }

    /**
     * Writes a film of the test's own holding one FILM content row titled {@code title}, and beside
     * it a PODCAST row when {@code withPodcast}, as {@code init.sql} gives film 2; returns its
     * {@code film_id}.
     */
    private static int ownFilmWithContent(String title, boolean withPodcast) {
        int film = ownFilm();
        dsl.execute("insert into content (content_type, title, length, film_id) values ('FILM', ?, 90, ?)", title, film);
        if (withPodcast) {
            dsl.execute("insert into content (content_type, title, length, film_id) values ('PODCAST', ?, 30, ?)",
                title + " (podcast)", film);
        }
        return film;
    }

    /** Two films of the test's own, {@code one} written first. */
    private record OwnFilms(int one, int two) {
        /** Both ids as the elements of a {@code film_id} list argument. */
        String ids() {
            return "\"" + one + "\", \"" + two + "\"";
        }
    }

    /**
     * Two films of the test's own, cast as {@code init.sql} casts films 1 and 2: PENELOPE(1) and
     * NICK(2) in {@code one}, PENELOPE(1) and ED(3) in {@code two}.
     */
    private static OwnFilms castTwins() {
        return new OwnFilms(ownFilm(1, 2), ownFilm(1, 3));
    }

    // ===== Aliasing scalar build-through + execution =====

    @Test
    void aliasingScalar_registeredUnderSdlNameAndResolvesEndToEnd() {
        // The LocalDate scalar is an alias of ExtendedScalars.Date (intrinsic name "Date").
        // It must register under its SDL name, not the constant's name, or the
        // Customer.createDate typeRef("LocalDate") fails schema assembly.
        var assembled = graphql.getGraphQLSchema();
        assertThat(assembled.getType("LocalDate"))
            .as("aliasing scalar must register under its SDL name, not the constant's name")
            .isInstanceOf(graphql.schema.GraphQLScalarType.class);
        assertThat(assembled.getType("Date"))
            .as("the constant's intrinsic name must not leak into the schema")
            .isNull();

        // Execution proof: the field actually projects the customer.create_date DATE column and
        // serialises it through the Date coercing to an ISO-8601 date string.
        Map<String, Object> data = execute("{ customers { createDate } }");
        assertThat(data).extractingByKey("customers", as(LIST))
            .hasSize(5)
            .allSatisfy(c -> assertThat(((Map<String, Object>) c).get("createDate"))
                .asInstanceOf(STRING)
                .matches("\\d{4}-\\d{2}-\\d{2}"));
    }

    // ===== Multi-field root query =====

    @Test
    void multipleRootFields_eachGetsCorrectSelectionSet() {
        Map<String, Object> data = execute("""
            {
                customers { firstName }
                films { title }
            }
            """);

        assertThat(data).extractingByKey("customers", as(LIST))
            .hasSize(5)
            .first(as(MAP)).containsKey("firstName");
        assertThat(data).extractingByKey("films", as(LIST))
            .hasSizeGreaterThanOrEqualTo(5)
            .first(as(MAP)).containsOnlyKeys("title");
    }

    @Test
    void multipleRootFields_filmsColumnsNotLeakedIntoCustomers() {
        // If selection set scoping is wrong, customers might try to SELECT film columns
        Map<String, Object> data = execute("""
            {
                customers { firstName lastName }
                films { title rating }
            }
            """);
        assertThat(data).extractingByKey("customers", as(LIST))
            .hasSize(5)
            .first(as(MAP)).containsOnlyKeys("firstName", "lastName");
    }

    // ===== customers query =====

    @Test
    void customers_returnsAllCustomers() {
        Map<String, Object> data = execute("{ customers { customerId firstName lastName } }");
        assertThat(data).extractingByKey("customers", as(LIST)).hasSize(5);
    }

    @Test
    void customers_filteredByActive() {
        Map<String, Object> data = execute("{ customers(active: true) { customerId firstName } }");
        assertThat(data).extractingByKey("customers", as(list(Map.class)))
            .hasSize(3)
            .extracting(c -> c.get("firstName"))
            .containsExactlyInAnyOrder("Mary", "Patricia", "Linda");
    }

    // ===== FK-target @nodeId + @condition: the alias-binding family =====
    //
    // Every case below proves one thing about where the developer method's table parameter comes
    // from: graphitron wraps the call in a correlated EXISTS over the FK and hands the method an
    // alias for the FK-target table, never the row's own. Each supplies a real node id, which the
    // methods ignore (they are override: true and filter on a fixed value), because the wrapper is
    // ours and applies only when the filter field carries a value. The omitted-value sibling of
    // each case is the other half of that rule: no value, no conjunct, the whole collection back.

    private static final String ALBERTA_ADDRESS =
        no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Address", 1);
    private static final String ATLAS_PROJECT =
        no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Project", 1, 100);

    @Test
    void customersByAddressDistrict_fkTargetNodeIdOverrideCondition_filtersByForeignTable() {
        // CustomerAddressNodeFilter.addressId carries @nodeId(typeName: "Address") +
        // @condition(override: true). customer reaches address via customer_address_id_fkey, so the
        // condition method (addressDistrictAlberta) must receive the FK-target Address alias, not
        // the customer table, emitted as a correlated EXISTS. Seed: addresses 1 and 3 are 'Alberta',
        // held by customers Smith (addr 1), Williams (addr 3), and Jones (addr 1). The supplied id
        // is what puts the wrapper in the statement; override: true still drops the decoded-id
        // predicate, so the method owns the WHERE entirely and the rows follow only from it.
        Map<String, Object> data = execute(
            "{ customersByAddressDistrict(filter: { addressId: \"" + ALBERTA_ADDRESS + "\" }) { lastName } }");
        assertThat(data).extractingByKey("customersByAddressDistrict", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Williams", "Jones");
    }

    @Test
    void customersByAddressDistrict_omittedFilterValue_returnsTheWholeCollection() {
        // The EXISTS is a semi-join, so applying it for a value nobody supplied would silently
        // narrow the query to the customers that have an Alberta address. An absent field
        // contributes no conjunct, exactly as an absent implicit filter field does.
        Map<String, Object> data = execute("{ customersByAddressDistrict(filter: {}) { lastName } }");
        assertThat(data).extractingByKey("customersByAddressDistrict", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Johnson", "Williams", "Jones", "Brown");
    }

    @Test
    void customersByMultiFieldFilter_fkTargetAmongImplicitSiblings_emitsExists() {
        // The opptak SoknadsmangeltypeFilterInput shim shape: un-annotated implicit
        // siblings (firstName, activebool) produce a GeneratedConditionFilter and lift the `filter`
        // arg to a `filterMap` local, ALONGSIDE a non-null ID! FK-target @nodeId @condition(override).
        // The FK-target term must still emit a correlated EXISTS handing addressDistrictAlberta an
        // aliased Address. The implicit siblings are absent (no-op) and the override owns the
        // predicate, so this returns the Alberta customers.
        Map<String, Object> data = execute(
            "{ customersByMultiFieldFilter(filter: { addressId: \"" + ALBERTA_ADDRESS + "\" }) { lastName } }");
        assertThat(data).extractingByKey("customersByMultiFieldFilter", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Williams", "Jones");
    }

    @Test
    void customersByMultiFieldFilter_omittedFilterValue_returnsTheWholeCollection() {
        // Absent alongside absent implicit siblings: every conjunct in the row is guarded on its
        // own field, so an empty filter object narrows by nothing at all.
        Map<String, Object> data = execute("{ customersByMultiFieldFilter(filter: {}) { lastName } }");
        assertThat(data).extractingByKey("customersByMultiFieldFilter", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Johnson", "Williams", "Jones", "Brown");
    }

    @Test
    void projectNotesByProject_compositeKeyFkTargetOverride_filtersByForeignTable() {
        // Composite-key FK-target @nodeId + @condition(override): the common consumer
        // shape (composite NodeType keys). project_note reaches project via a composite FK
        // (org_id, project_id); projectNameAtlas receives an aliased Project inside a correlated
        // EXISTS whose correlation ANDs both composite-FK slots. Seed: project (1,100) is 'Atlas'
        // with notes Atlas-N1..N3; (1,101)=Beacon and (2,100)=Cipher are filtered out.
        Map<String, Object> data = execute(
            "{ projectNotesByProject(filter: { projectId: \"" + ATLAS_PROJECT + "\" }) { body } }");
        assertThat(data).extractingByKey("projectNotesByProject", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3");
    }

    @Test
    void projectNotesByProject_omittedFilterValue_returnsTheWholeCollection() {
        Map<String, Object> data = execute("{ projectNotesByProject(filter: {}) { body } }");
        assertThat(data).extractingByKey("projectNotesByProject", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3",
                "Beacon-N1", "Beacon-N2", "Cipher-N1");
    }

    @Test
    void projectNotesByPlainFilter_plainInputCompositeFkTargetOverride_filtersByForeignTable() {
        // The opptak SoknadsmangeltypeFilterInput shape exactly: an input carrying a composite
        // FK-target @nodeId + @condition(override) alongside a sibling implicit field. The input
        // declares no table of its own; its fields resolve against the consuming field's table
        // (project_note) per TypeBuilder.buildInputType, and the @condition(override) field
        // suppresses only that field's implicit condition.
        // projectNameAtlas receives an aliased Project inside a correlated EXISTS over the composite
        // (org_id, project_id) FK. Input fields are classified per consuming field rather than in a
        // registry type walk, so the execution tier is where a broken call surfaces as something
        // other than the consumer's javac.
        Map<String, Object> data = execute(
            "{ projectNotesByPlainFilter(filter: { projectId: \"" + ATLAS_PROJECT + "\" }) { body } }");
        assertThat(data).extractingByKey("projectNotesByPlainFilter", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3");
    }

    @Test
    void projectNotesByPlainFilter_omittedFilterValue_returnsTheWholeCollection() {
        Map<String, Object> data = execute("{ projectNotesByPlainFilter(filter: {}) { body } }");
        assertThat(data).extractingByKey("projectNotesByPlainFilter", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3",
                "Beacon-N1", "Beacon-N2", "Cipher-N1");
    }

    @Test
    void projectNotesByPlainFilterConnection_plainInputCompositeFkTargetOverride_filtersByForeignTable() {
        // The same plain-input composite FK-target shape on an @asConnection query,
        // mirroring soknadsmangeltyper(...): [Soknadsmangeltype!] @asConnection. The shim feeds the
        // same composite EXISTS into the connection fetcher.
        Map<String, Object> data = execute(
            "{ projectNotesByPlainFilterConnection(filter: { projectId: \"" + ATLAS_PROJECT + "\" })"
            + " { totalCount nodes { body } } }");
        var conn = assertThat(data)
            .extractingByKey("projectNotesByPlainFilterConnection", as(map(String.class, Object.class)));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3");
        conn.extractingByKey("totalCount", as(INTEGER)).isEqualTo(3);
    }

    @Test
    void projectNotesByPlainFilterConnection_omittedFilterValue_countsTheWholeCollection() {
        // The connection host is where the field report first noticed the drift: totalCount
        // composes the same condition, so an unguarded semi-join under-reports the collection.
        Map<String, Object> data = execute(
            "{ projectNotesByPlainFilterConnection(filter: {}) { totalCount nodes { body } } }");
        var conn = assertThat(data)
            .extractingByKey("projectNotesByPlainFilterConnection", as(map(String.class, Object.class)));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(c -> c.get("body"))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3",
                "Beacon-N1", "Beacon-N2", "Cipher-N1");
        conn.extractingByKey("totalCount", as(INTEGER)).isEqualTo(6);
    }

    @Test
    void store_customersByAddressDistrict_inlineFkTargetOverride_filtersByForeignTable() {
        // Inline child TableField path (InlineTableFieldEmitter). Store.customersByAddressDistrict
        // correlates store -> customer, then the FK-target @nodeId(Address) @condition(override) on the
        // filter is emitted as a correlated EXISTS handing addressDistrictAlberta an aliased Address,
        // never the customer alias (a method declaring Address cannot take it). Seed: store 1 holds
        // Smith + Jones (address 1, Alberta), store 2 holds Williams (address 3, Alberta).
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByAddressDistrict("
            + "filter: { addressId: \"" + ALBERTA_ADDRESS + "\" }) { lastName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrict"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Smith", "Jones");
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrict"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Williams");
            });
    }

    @Test
    void store_customersByAddressDistrict_omittedFilterValue_returnsEachStoresWholeCollection() {
        // The inline host's guard is the same field-presence read; the parent correlation is
        // untouched by it, so each store keeps its own customers and loses only the district
        // narrowing.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByAddressDistrict(filter: {}) { lastName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrict"))
                    .extracting(c -> c.get("lastName"))
                    .containsExactlyInAnyOrder("Smith", "Johnson", "Jones");
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrict"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Williams", "Brown");
            });
    }

    @Test
    void store_customersByAddressDistrictSplit_splitFkTargetOverride_filtersByForeignTable() {
        // @splitQuery child path (the store's child load, the third WHERE-emitting site). Same
        // FK-target EXISTS as the inline sibling, embedded in the batched rows-method instead.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByAddressDistrictSplit("
            + "filter: { addressId: \"" + ALBERTA_ADDRESS + "\" }) { lastName } } }");
        assertThat(QUERY_COUNT.get()).as("the store lookup and one batched child statement").isEqualTo(2);
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrictSplit"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Smith", "Jones");
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrictSplit"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Williams");
            });
    }

    @Test
    void store_customersByAddressDistrictSplit_omittedFilterValue_returnsEachStoresWholeCollection() {
        // The batched host's guard reads the same wire address; the VALUES-join correlation that
        // routes rows back to their parent is unaffected.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByAddressDistrictSplit(filter: {}) { lastName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrictSplit"))
                    .extracting(c -> c.get("lastName"))
                    .containsExactlyInAnyOrder("Smith", "Johnson", "Jones");
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                assertThat((List<Map<String, Object>>) s.get("customersByAddressDistrictSplit"))
                    .extracting(c -> c.get("lastName")).containsExactlyInAnyOrder("Williams", "Brown");
            });
    }

    // ===== Bean-typed @condition parameters: built from the delivered map =====

    @Test
    void filmsByTitleBean_recordBeanBoundByArgMapping_filtersByMember() {
        // The record arrives populated: a Map cast to the record used to throw ClassCastException.
        Map<String, Object> data = execute("{ filmsByTitleBean(by: {title: \"ACE GOLDFINGER\"}) { filmId } }");
        assertThat(data).extractingByKey("filmsByTitleBean", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactly(2);
    }

    @Test
    void filmsByTitleBean_absentInput_buildsNoBeanAndLeavesTheFieldUnfiltered() {
        Map<String, Object> data = execute("{ filmsByTitleBean { filmId } }");
        assertThat(seededById(data, "filmsByTitleBean"))
            .extracting(f -> f.get("filmId")).containsExactlyElementsOf(SEEDED_FILM_IDS);
    }

    @Test
    void customersByDistrictBean_fieldWithFieldNameAndReference_reachesTheBeanByItsGraphqlName() {
        // The bean's member is named after the GraphQL field; @field(name:) names the column. When
        // the member was looked up by the column name instead, the builder never set it, the method
        // saw null, and the filter returned every customer.
        Map<String, Object> data = execute(
            "{ customersByDistrictBean(filter: {addressDistrict: \"Lazio\"}) { lastName } }");
        assertThat(data).extractingByKey("customersByDistrictBean", as(list(Map.class)))
            .extracting(c -> c.get("lastName")).containsExactly("Johnson", "Brown");
    }

    @Test
    void customersByDistrictBean_valueThatMatchesNothing_returnsNoRows() {
        Map<String, Object> data = execute(
            "{ customersByDistrictBean(filter: {addressDistrict: \"Atlantis\"}) { lastName } }");
        assertThat(data).extractingByKey("customersByDistrictBean", as(list(Map.class))).isEmpty();
    }

    @Test
    void filmsByTitleBeans_listOfRecordBeansAtAnArgumentCondition_filtersByEachMember() {
        Map<String, Object> data = execute(
            "{ filmsByTitleBeans(titles: [{title: \"ACE GOLDFINGER\"}, {title: \"AGENT TRUMAN\"}]) { filmId } }");
        assertThat(data).extractingByKey("filmsByTitleBeans", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactly(2, 5);
    }

    @Test
    void filmTitleEchoSet_listOfBeansIntoASetAtAService_receivesEachOnce() {
        Map<String, Object> data = execute("{ filmTitleEchoSet(by: [{title: \"B\"}, {title: \"A\"}, {title: \"B\"}]) }");
        assertThat(data).containsEntry("filmTitleEchoSet", "2:A,B");
    }

    @Test
    void filmTitleSet_listOfStringsIntoASetAtAService_receivesEachOnce() {
        Map<String, Object> data = execute("{ filmTitleSet(titles: [\"B\", \"A\", \"B\"]) }");
        assertThat(data).containsEntry("filmTitleSet", "2:A,B");
    }

    @Test
    void filmsByTitlePrefix_argumentWithNoColumnOwnedByItsOverride_narrowsByTheMethodsPredicate() {
        Map<String, Object> data = execute("{ filmsByTitlePrefix(titlePrefix: \"AC\") { title } }");
        assertThat(data).extractingByKey("filmsByTitlePrefix", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("ACADEMY DINOSAUR", "ACE GOLDFINGER");
    }

    @Test
    void filmsByOwnedTitlePrefix_argumentWithNoColumnAndConditionWithoutOverride_isConsumedByItsCondition() {
        Map<String, Object> data = execute("{ filmsByOwnedTitlePrefix(titlePrefix: \"AC\") { title } }");
        assertThat(data).extractingByKey("filmsByOwnedTitlePrefix", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
    }

    @Test
    void filmsByOwnedTitlePrefixFilter_inputFieldWithNoColumnAndConditionWithoutOverride_isConsumedByItsCondition() {
        Map<String, Object> data = execute(
            "{ filmsByOwnedTitlePrefixFilter(filter: {titlePrefix: \"AG\"}) { title } }");
        assertThat(data).extractingByKey("filmsByOwnedTitlePrefixFilter", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("AGENT TRUMAN");
    }

    @Test
    void filmsByRelativeTitlePrefix_argMappingRelativeToTheArgument_bindsTheInputField() {
        Map<String, Object> data = execute(
            "{ filmsByRelativeTitlePrefix(filter: {prefix: \"AD\"}) { title } }");
        assertThat(data).extractingByKey("filmsByRelativeTitlePrefix", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("ADAPTATION HOLES");
    }

    @Test
    void filmsByRepeatedTitlePrefix_argMappingRepeatingTheArgumentsName_bindsTheSameInputField() {
        Map<String, Object> data = execute(
            "{ filmsByRepeatedTitlePrefix(filter: {prefix: \"AD\"}) { title } }");
        assertThat(data).extractingByKey("filmsByRepeatedTitlePrefix", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("ADAPTATION HOLES");
    }

    @Test
    void filmsByTitleRecordInput_inputASiblingServiceBuildsIntoARecord_isBuiltIntoTheConditionsBean() {
        Map<String, Object> data = execute(
            "{ filmsByTitleRecordInput(by: {title: \"ACE GOLDFINGER\"}) { filmId } }");
        assertThat(data).extractingByKey("filmsByTitleRecordInput", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactly(2);
    }

    @Test
    void saveFilmTitleRecord_inputAConditionBuildsIntoABean_isBuiltIntoTheServicesRecord() {
        Map<String, Object> data = execute(
            "mutation { saveFilmTitleRecord(in: {title: \"ACE GOLDFINGER\"}) }");
        assertThat(data).containsEntry("saveFilmTitleRecord", "film:null:title=ACE GOLDFINGER:year=null");
    }

    @Test
    void filmsByTitleChain_beanClassRecurringAlongAnAcyclicInputChain_buildsBothLevels() {
        // "A" alone keeps all five films; the inner "AC" keeps the two it starts, so the inner bean
        // arrived populated.
        Map<String, Object> data = execute(
            "{ filmsByTitleChain(chain: {titlePrefix: \"A\", inner: {titlePrefix: \"AC\"}}) { title } }");
        assertThat(data).extractingByKey("filmsByTitleChain", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
    }

    @Test
    void stockByLanguageName_referenceForOnAFilterInputFieldWithoutNodeId_followsEachParticipantsPath() {
        // Every seeded film is in English: the film branch reaches language over film.language_id, the
        // inventory branch through film. In Italian neither branch keeps a seeded row.
        assertThat(seededStock(execute(STOCK_BY_LANGUAGE.formatted("stockByLanguageName", "English"))
                .get("stockByLanguageName")))
            .contains("StockFilm:1", "StockFilm:5", "StockInventory:1", "StockInventory:3");
        assertThat(seededStock(execute(STOCK_BY_LANGUAGE.formatted("stockByLanguageName", "Italian"))
                .get("stockByLanguageName")))
            .isEmpty();
    }

    @Test
    void stockByLanguageNamePrefix_referenceForUnderTheFieldsOwnCondition_callsItOverEachParticipantsPath() {
        assertThat(seededStock(execute(STOCK_BY_LANGUAGE.formatted("stockByLanguageNamePrefix", "Eng"))
                .get("stockByLanguageNamePrefix")))
            .contains("StockFilm:1", "StockFilm:5", "StockInventory:1", "StockInventory:3");
        assertThat(seededStock(execute(STOCK_BY_LANGUAGE.formatted("stockByLanguageNamePrefix", "Ita"))
                .get("stockByLanguageNamePrefix")))
            .isEmpty();
    }

    private static final String STOCK_BY_LANGUAGE = """
        { %s(filter: {name: "%s"}) {
            __typename
            ... on StockFilm { filmId }
            ... on StockInventory { inventoryId }
        } }
        """;

    /** The seeded rows of a LanguageStock list, as type:id, rows other tests wrote left out. */
    @SuppressWarnings("unchecked")
    private static List<String> seededStock(Object rows) {
        return ((List<Map<String, Object>>) rows).stream()
            .map(r -> r.get("__typename") + ":" + (r.containsKey("filmId") ? r.get("filmId") : r.get("inventoryId")))
            .filter(k -> Integer.parseInt(k.substring(k.indexOf(':') + 1)) <= 5)
            .toList();
    }

    @Test
    void filmsBySearchBean_setterBeanWithNestedBeanThroughADottedPath_filtersByNestedMember() {
        // Titles starting "A" are all five films; the nested range (length 48..100) keeps
        // ACADEMY DINOSAUR (86), ACE GOLDFINGER (48) and ADAPTATION HOLES (50).
        Map<String, Object> data = execute(
            "{ filmsBySearchBean(wrap: {search: {title: \"A\", length: {min: 48, max: 100}}}) { filmId } }");
        assertThat(data).extractingByKey("filmsBySearchBean", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactly(1, 2, 3);
    }

    @Test
    void customersInCityTwice_repeatedReferenceOnAnArgument_comparesOnTheTableTheLastApplicationReaches() {
        // customer -> address -> city: Rome holds addresses 2, the home of Johnson and Brown.
        Map<String, Object> data = execute("{ customersInCityTwice(city: \"Rome\") { lastName } }");
        assertThat(data).extractingByKey("customersInCityTwice", as(list(Map.class)))
            .extracting(c -> c.get("lastName")).containsExactly("Johnson", "Brown");
    }

    @Test
    void customersByCityTwiceFilter_repeatedReferenceOnAnInputField_comparesOnTheTableTheLastApplicationReaches() {
        Map<String, Object> data = execute(
            "{ customersByCityTwiceFilter(filter: {city: \"Lethbridge\"}) { lastName } }");
        assertThat(data).extractingByKey("customersByCityTwiceFilter", as(list(Map.class)))
            .extracting(c -> c.get("lastName")).containsExactly("Smith", "Williams", "Jones");
    }

    @Test
    void filmTitleEcho_serviceTakingTheSameBeanAsACondition_receivesItPopulated() {
        Map<String, Object> data = execute("{ filmTitleEcho(by: {title: \"AGENT TRUMAN\"}) }");
        assertThat(data).containsEntry("filmTitleEcho", "AGENT TRUMAN");
    }

    @Test
    void store_customersByFirstName_inlineScalarCondition_narrowsByArgument() {
        // Inline (non-@splitQuery) @reference child list whose filter carries a scalar
        // @condition arg (customer.first_name = ?). The inline emitter must read the argument off
        // the inline field's own SelectedField; the ancestor fetcher's env.getArgument("filter") is
        // null there, which collapses the predicate to noCondition() and returns ALL of the store's
        // customers. Seed by store: store 1 = {Mary, Patricia, Barbara}, store 2 = {Linda, Elizabeth}.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByFirstName(filter: {firstName: \"Mary\"}) { firstName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                // Narrowed to exactly Mary, not the unfiltered {Mary, Patricia, Barbara}.
                assertThat((List<Map<String, Object>>) s.get("customersByFirstName"))
                    .extracting(c -> c.get("firstName")).containsExactly("Mary");
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                // Mary is not a store-2 customer, so empty; a collapsed predicate would instead
                // return store 2's unfiltered customers ("returns rows it did not ask for").
                assertThat((List<Map<String, Object>>) s.get("customersByFirstName")).isEmpty();
            });
    }

    @Test
    void store_customersByFirstName_inlineVsSplit_identicalResults() {
        // Inline/split parity: the @splitQuery sibling's env genuinely is the field's own
        // environment, so both paths must return identical rows for the identical filter.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1]) {"
            + " inlineList: customersByFirstName(filter: {firstName: \"Mary\"}) { firstName }"
            + " splitList: customersByFirstNameSplit(filter: {firstName: \"Mary\"}) { firstName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .singleElement(as(map(String.class, Object.class)))
            .satisfies(s -> {
                var inline = (List<Map<String, Object>>) s.get("inlineList");
                var split = (List<Map<String, Object>>) s.get("splitList");
                assertThat(inline).extracting(c -> c.get("firstName")).containsExactly("Mary");
                assertThat(split).extracting(c -> c.get("firstName")).containsExactly("Mary");
            });
    }

    @Test
    void store_customersFirstN_inlinePagination_limitsRows() {
        // Inline @reference list `first` pagination. The limit must come off the inline field's
        // SelectedField; read off the ancestor env it is null, `first` is silently ignored
        // (Integer.MAX_VALUE) and all rows come back. Store 1 has three customers ordered by
        // primary key (Mary, Patricia, Barbara); first: 2 keeps the first two.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1]) { customersFirstN(first: 2) { firstName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .singleElement(as(map(String.class, Object.class)))
            .satisfies(s ->
                assertThat((List<Map<String, Object>>) s.get("customersFirstN"))
                    .extracting(c -> c.get("firstName")).containsExactly("Mary", "Patricia"));
    }

    @Test
    void store_customersByNodeId_inlineDecodeNarrows_foreignNodeIdReturnsEmpty() {
        // Inline (non-@splitQuery) @reference child list whose filter carries a same-table
        // @nodeId field. The decoded predicate (customer.customer_id IN (decoded)) genuinely consumes
        // the argument, so this is the decode-with-value path (unlike customersByAddressDistrict,
        // whose @condition(override) ignores its addressId). The filter must come off the field's own
        // SelectedField; off the ancestor env it is null, the decode sees null and the collapsed
        // predicate returns ALL of the store's customers.
        // Seed: customer 3 (Linda) belongs to store 2. Filtering store 1's children by Linda's node id
        // must return empty (a node id NOT under the parent); the same filter under store 2 returns Linda,
        // proving the decode narrows rather than always-empties.
        String linda = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 3);
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId customersByNodeId(filter: {customerRefs: [\"" + linda + "\"]}) { firstName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(1);
                // Linda is a store-2 customer: not under store 1, so empty (not store 1's
                // unfiltered customers).
                assertThat((List<Map<String, Object>>) s.get("customersByNodeId")).isEmpty();
            })
            .anySatisfy(s -> {
                assertThat(s.get("storeId")).isEqualTo(2);
                assertThat((List<Map<String, Object>>) s.get("customersByNodeId"))
                    .extracting(c -> c.get("firstName")).containsExactly("Linda");
            });
    }

    @Test
    void store_customersByNodeId_inlineVsSplit_identicalResults() {
        // Inline/split parity for the @nodeId decode path: both must return identical rows for
        // the identical filter. Store 2 = {Linda (3), Elizabeth (5)}.
        String linda = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 3);
        String elizabeth = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 5);
        Map<String, Object> data = execute(
            "{ storeById(store_id: [2]) {"
            + " inlineList: customersByNodeId(filter: {customerRefs: [\"" + linda + "\", \"" + elizabeth + "\"]}) { firstName }"
            + " splitList: customersByNodeIdSplit(filter: {customerRefs: [\"" + linda + "\", \"" + elizabeth + "\"]}) { firstName } } }");
        assertThat(data).extractingByKey("storeById", as(list(Map.class)))
            .singleElement(as(map(String.class, Object.class)))
            .satisfies(s -> {
                var inline = (List<Map<String, Object>>) s.get("inlineList");
                var split = (List<Map<String, Object>>) s.get("splitList");
                assertThat(inline).extracting(c -> c.get("firstName")).containsExactly("Linda", "Elizabeth");
                assertThat(split).extracting(c -> c.get("firstName")).containsExactly("Linda", "Elizabeth");
            });
    }

    @Test
    void customersByAddressDistrictActive_fieldOverridePlusFkTarget_composesBothShimTerms() {
        // The opptak shim shape exactly: a field-level @condition(override) (customersActiveOnly,
        // against the root customer table) AND an FK-target @nodeId @condition(override)
        // (addressDistrictAlberta, against an aliased Address via EXISTS). The QueryConditions shim ANDs
        // both terms. Alberta customers are Smith, Williams, Jones; Jones is inactive, so the active
        // term drops it. Guards the multi-filter accumulation.
        Map<String, Object> data = execute(
            "{ customersByAddressDistrictActive(filter: { addressId: \"" + ALBERTA_ADDRESS + "\" })"
            + " { lastName } }");
        assertThat(data).extractingByKey("customersByAddressDistrictActive", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Williams");
    }

    @Test
    void customersByAddressDistrictActive_omittedFilterValue_keepsOnlyTheFieldLevelTerm() {
        // The composition pin for the doctrine boundary, both arms in one statement. The
        // field-level @condition is a same-table predicate: nothing of ours sits between its
        // return value and the WHERE clause, so it fires and the inactive customers stay out.
        // The FK-target term's EXISTS is ours and its field carries no value, so it contributes
        // nothing. Active customers are Smith, Johnson and Williams, regardless of district.
        Map<String, Object> data = execute("{ customersByAddressDistrictActive(filter: {}) { lastName } }");
        assertThat(data).extractingByKey("customersByAddressDistrictActive", as(list(Map.class)))
            .extracting(c -> c.get("lastName"))
            .containsExactlyInAnyOrder("Smith", "Johnson", "Williams");
    }

    // ===== films query =====

    @Test
    void films_returnsAllFilms() {
        Map<String, Object> data = execute("{ films { filmId title } }");
        assertThat(seededById(data, "films"))
            .extracting(f -> f.get("title"))
            .containsExactlyElementsOf(SEEDED_FILM_TITLES);
    }

    // Note: under gated correlation-key arms every service-child query is self-pinning — the
    // parent SELECT carries FILM_ID exactly because the selected @service field's own arm
    // projects it; the cast/castByKey @splitQuery siblings' arms fire only when those siblings
    // are themselves selected. The City fixtures (cities_cityUppercase_* /
    // cities_cityLowercase_* below) remain the deliberate no-sibling parent.
    @Test
    void films_titleLowercase_resolvesViaChildServiceDataLoader_row1Source() {
        // Identical wiring to titleUppercase but the developer-side method takes
        // Set<Row1<Integer>> (Wrap.Row source shape, vs Wrap.Record for the Record1 sibling)
        // and returns Map<Row1<Integer>, String>. Confirms the Row-keyed dispatch round-trips
        // through the SQL VALUES table and back, with value-based Row.equals/hashCode joining
        // the developer's response Map to the framework's input keys.
        Map<String, Object> data = execute("{ films { title titleLowercase } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.allSatisfy(f -> {
                var title = (String) f.get("title");
                var titleLowercase = (String) f.get("titleLowercase");
                assertThat(titleLowercase)
                    .as("titleLowercase must equal title.toLowerCase() for film '%s'", title)
                    .isEqualTo(title.toLowerCase());
            });
    }

    @Test
    void films_titleTitlecase_resolvesViaChildServiceDataLoader_tableRecordSource() {
        // Identical wiring to titleUppercase / titleLowercase but the developer-side method
        // takes Set<FilmRecord> (Wrap.TableRecord source shape) and returns
        // Map<FilmRecord, String>. Confirms the typed key round-trips through the DataLoader:
        // the framework's FilmRecord keys are the ones the returned Map is read back by. This
        // query also selects `title`, so it cannot tell a service that fetched its own data
        // from one that read the parent row; the unmasked case is
        // films_titleTitlecase_withoutSelectingTitle_serviceFetchesItsOwnColumn.
        Map<String, Object> data = execute("{ films { title titleTitlecase } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.allSatisfy(f -> {
                var title = (String) f.get("title");
                var titleTitlecase = (String) f.get("titleTitlecase");
                String expected = expectedTitleCase(title);
                assertThat(titleTitlecase)
                    .as("titleTitlecase must equal title-cased version for film '%s'", title)
                    .isEqualTo(expected);
            });
    }

    @Test
    void films_titleTitlecase_withoutSelectingTitle_serviceFetchesItsOwnColumn() {
        // The unmasked fixture for the typed-TableRecord source-shape contract. The query selects
        // ONLY the service child (no `title`, no `id`), so nothing in the client selection
        // projects either the key or the column the service needs. Two things have to hold for
        // this to come back non-null, and each is a live claim in handle-services.adoc: the
        // framework projects FILM_ID in Film.$project (the gated correlation-key arm) whenever a keyed child is selected, so
        // the key record is populated; and the service issues its own batched fetch for `title`
        // rather than expecting it on the key. Regress either and the field resolves to a
        // titlecased null, so this test is the behaviour behind the manual's claim rather than
        // the docs going quietly stale.
        // The query selects no key, so this case cannot identify its own rows among the ones other
        // classes insert concurrently. That the seeded five all resolved is the whole claim: a
        // regression on either half resolves them to a titlecased null.
        Map<String, Object> data = execute("{ films { titleTitlecase } }");
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("titleTitlecase"))
            .contains(
                "Academy Dinosaur",
                "Ace Goldfinger",
                "Adaptation Holes",
                "Affair Prejudice",
                "Agent Truman");
    }

    @Test
    @SuppressWarnings("unchecked")
    void films_titleTitlecase_withCollidingMultisetSibling_bothResolve_noMappingException() {
        // Multiset alias collision in key extraction. Film.Length is a multiset-backed object
        // field whose projection is aliased "Length", case-insensitively shadowing the physical
        // FILM.LENGTH (smallint) column. titleTitlecase is a Wrap.TableRecord @service child
        // that builds a FilmRecord key off the parent row. A by-column-name rebuild
        // (env.getSource().into(Tables.FILM)) lets the "Length" multiset Result shadow
        // FILM.LENGTH, fail the smallint conversion, and crash every film with a
        // MappingException; the key columns are therefore copied by jOOQ field identity, which
        // a shadowing alias cannot reach.
        // Selecting only the two colliding participants isolates the seam.
        Map<String, Object> data = execute("{ films { titleTitlecase Length { inventoryId } } }");
        var films = (java.util.List<Map<String, Object>>) data.get("films");
        assertThat(films)
            .as("every seeded film's titleTitlecase resolves — pre-fix this threw a MappingException "
                + "for every film, so the seeded five are enough to observe it")
            .extracting(f -> f.get("titleTitlecase"))
            .contains(
                "Academy Dinosaur", "Ace Goldfinger", "Adaptation Holes",
                "Affair Prejudice", "Agent Truman");
        // Selecting a key would defeat the fixture, so the seeded rows are picked out by the
        // titlecased title the service returned for them.
        var seededTitlecase = List.of("Academy Dinosaur", "Ace Goldfinger", "Adaptation Holes",
            "Affair Prejudice", "Agent Truman");
        int totalInventory = 0;
        for (var f : films) {
            if (seededTitlecase.contains(f.get("titleTitlecase"))) {
                totalInventory += ((java.util.List<?>) f.get("Length")).size();
            }
        }
        assertThat(totalInventory)
            .as("the colliding multiset sibling resolves too: films 1-3 each carry one inventory row")
            .isEqualTo(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmsByService_titleTitlecase_resolvesOnServiceReturnedProjectedParent() {
        // A batched child @service hanging off a root @service parent. The parent is now the
        // projected row the reentry companion re-selected, not the FilmRecord the service handed
        // back, so this is the pin that the child's Wrap.TableRecord key extraction reads the key
        // off whatever the parent's projection carries. It has one to read because the
        // companion's $project force-includes the key, the same force-inclusion every catalog
        // parent relies on. The SQL-parent kind of the same field stays pinned by
        // films_titleTitlecase_withCollidingMultisetSibling_bothResolve_noMappingException.
        Map<String, Object> data = execute("{ filmsByService(ids: [1, 2]) { titleTitlecase } }");
        var films = (java.util.List<Map<String, Object>>) data.get("filmsByService");
        assertThat(films)
            .as("titleTitlecase resolves on a service-returned FilmRecord parent")
            .extracting(f -> f.get("titleTitlecase"))
            .containsExactly("Academy Dinosaur", "Ace Goldfinger");
    }

    @Test
    void films_ratingByService_answersEachFilmTheEnumItsColumnHolds() {
        // A batched child @service whose field is an enum: the method answers a map from each film
        // record to the jOOQ enum its rating column holds, and the field hands that out as the
        // GraphQL enum value the column read gives. The seeded films carry both PG and the G
        // default, so a value answered for the wrong key shows.
        Map<String, Object> data = execute("{ films { title rating ratingByService } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.allSatisfy(f -> assertThat(f.get("ratingByService"))
            .as("ratingByService of '%s'", f.get("title"))
            .isNotNull()
            .isEqualTo(f.get("rating")));
        films.extracting(f -> f.get("ratingByService")).contains("G", "PG");
    }

    private static String expectedTitleCase(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean nextUpper = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                out.append(c);
                nextUpper = true;
            } else if (nextUpper) {
                out.append(Character.toUpperCase(c));
                nextUpper = false;
            } else {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    @Test
    void films_titleUppercase_resolvesViaChildServiceDataLoader() {
        // @service child field with a scalar return. The generator-emitted rows-method body
        // calls FilmService.titleUppercase via the parameterised ArgCallEmitter (Sources -> keys,
        // DslContext -> dsl local). Each key is one parent FILM_ID; the developer's method
        // returns Map<Row1<Integer>, String> with uppercased titles. End-to-end verification of
        // the KeyLift/SourceKey model and shared emitters against PostgreSQL.
        Map<String, Object> data = execute("{ films { title titleUppercase } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.allSatisfy(f -> {
                var title = (String) f.get("title");
                var titleUppercase = (String) f.get("titleUppercase");
                assertThat(titleUppercase)
                    .as("titleUppercase must equal title.toUpperCase() for film '%s'", title)
                    .isEqualTo(title.toUpperCase());
            });
    }

    @Test
    void films_languageName_resolvesViaScalarReference() {
        // ColumnReferenceField execution-tier fixture: Direct + FK-only single-hop scalar
        // @reference. The projection unit's $project() projects an aliased correlated subquery
        // (SELECT language.NAME FROM language WHERE language.LANGUAGE_ID = film.LANGUAGE_ID LIMIT 1)
        // aliased by the runtime result key (__rk_languageName here, unaliased); FetcherEmitter wires
        // an env-dependent read that picks the value off the result Record by
        // "__rk_" + env.getField().getResultKey(). All seeded films map to language_id=1 ("English").
        // The Sakila language.name column is char(20), so PostgreSQL pads — strip before compare.
        Map<String, Object> data = execute("{ films { title languageName } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.extracting(f -> ((String) f.get("languageName")).strip()).containsOnly("English");
        films.extracting(f -> f.get("title")).doesNotContainNull();
    }

    @Test
    void films_isEnglish_resolvesViaExternalFieldExpression() {
        // ComputedField execution-tier fixture: @externalField(reference: ...) inlines
        // FilmExtensions.isEnglish(table) (Field<Boolean>(LANGUAGE_ID = 1)) into Film.$project(),
        // aliased by the runtime result key. The env-dependent read picks the projected alias off
        // the result Record by "__rk_" + env.getField().getResultKey() at request time.
        // All seeded films have language_id=1, so the expression resolves to true for each.
        Map<String, Object> data = execute("{ films { title isEnglish } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.extracting(f -> f.get("isEnglish")).containsOnly(Boolean.TRUE);
        films.extracting(f -> f.get("title")).doesNotContainNull();
    }

    @Test
    void films_upperTitle_resolvesThePublicMethodBesideAPrivateOverload() {
        // FilmExtensions declares a private upperTitle(Field<String>) beside the public
        // upperTitle(Film): the reference names the public one, which the generator calls.
        Map<String, Object> data = execute("{ films { title upperTitle } }");
        var films = assertThat(seededByTitle(data, "films")).hasSize(5);
        films.allSatisfy(f -> assertThat(f.get("upperTitle"))
            .isEqualTo(((String) f.get("title")).strip().toUpperCase(java.util.Locale.ROOT)));
    }

    // ---------------------------------------------------------------------------------------------
    // Aliased duplicate reference selections (result-key-aware projection).
    //
    // Selecting the same inline reference / computed field twice under different aliases must not
    // mint two SELECT terms with the same field-named SQL alias (a duplicate-alias jOOQ error).
    // Projections are aliased by the runtime result key under the reserved "__rk_" prefix, and the
    // reads are env-dependent (env.getField().getResultKey()), so each alias resolves
    // independently. execute() already asserts zero GraphQL errors, so reaching the value
    // assertions proves no duplicate-alias crash.
    // ---------------------------------------------------------------------------------------------

    @Test
    void aliasedDuplicateScalarReference_mixedWithUnaliased_bothResolve() {
        // Direct ColumnReferenceField (languageName) and ComputedField (isEnglish), each selected
        // once unaliased and once aliased in the same query — the mixed case that kills any
        // source-only or record-probing read. The unaliased occurrence's result key is the field
        // name; the aliased one's is the alias. Both must resolve to the same value.
        // filmId rides along only so the case can pick out the rows it seeded from the ones other
        // classes insert while it runs; it is not part of the alias fixture.
        Map<String, Object> data = execute("{ films { filmId languageName a: languageName isEnglish x: isEnglish } }");
        var films = assertThat(seededById(data, "films")).hasSize(5);
        films.allSatisfy(f -> {
            assertThat(((String) f.get("languageName")).strip()).isEqualTo("English");
            assertThat(((String) f.get("a")).strip()).isEqualTo("English");
            assertThat(f.get("isEnglish")).isEqualTo(Boolean.TRUE);
            assertThat(f.get("x")).isEqualTo(Boolean.TRUE);
        });
    }

    @Test
    void aliasedDuplicateLookupTableField_divergentArgsAndSubselections_resolveIndependently() {
        // The inline lookup-keyed child (Film.actors) selected twice under two aliases with divergent
        // @lookupKey arguments AND divergent sub-selections. Film 1's cast is PENELOPE GUINESS (1)
        // and NICK WAHLBERG (2). Each alias must read its own actor_id argument (a→[1], b→[2]) and
        // its own sub-selection (a→firstName, b→lastName), proving per-result-key-bucket emission.
        Map<String, Object> data = execute("""
            { filmById(film_id: ["1"]) {
                filmId
                a: actors(actor_id: [1]) { actorId firstName }
                b: actors(actor_id: [2]) { actorId lastName }
            } }
            """);
        Map<String, Object> film1 = ((List<Map<String, Object>>) data.get("filmById")).get(0);
        assertThat(film1).extractingByKey("a", as(list(Map.class)))
            .singleElement(as(MAP))
            .satisfies(a -> {
                assertThat(a.get("actorId")).isEqualTo(1);
                assertThat(a.get("firstName")).isEqualTo("PENELOPE");
            });
        assertThat(film1).extractingByKey("b", as(list(Map.class)))
            .singleElement(as(MAP))
            .satisfies(b -> {
                assertThat(b.get("actorId")).isEqualTo(2);
                assertThat(b.get("lastName")).isEqualTo("WAHLBERG");
            });
    }

    @Test
    void aliasedDuplicateListTableField_resolveIndependently() {
        // Inline list-cardinality TableField (Film.Length -> [Inventory!]!) selected twice under
        // two aliases (the shape that mints duplicate DSL.multiset(...).as("Length") terms if
        // unbucketed). The two aliases carry the same sub-selection, so per film they must return
        // equal lists.
        Map<String, Object> data = execute("{ films { filmId a: Length { inventoryId } b: Length { inventoryId } } }");
        assertThat(seededById(data, "films"))
            .hasSize(5)
            .allSatisfy(f -> assertThat(f.get("a")).isEqualTo(f.get("b")));
    }

    @Test
    void aliasedDuplicateSingleCardinalityNestedReference_resolveIndependently() {
        // Single-cardinality inline TableField nested one level down (FilmInlineBundle.language ->
        // Language), selected twice under two aliases. Exercises both the single-record unwrap read
        // path and the NestingField-recursion depth. All seeded films map to language "English".
        Map<String, Object> data = execute("""
            { films { filmId inlineBundle { a: language { name } b: language { name } } } }
            """);
        assertThat(seededById(data, "films"))
            .hasSize(5)
            .allSatisfy(f -> {
                Map<String, Object> bundle = (Map<String, Object>) f.get("inlineBundle");
                // language.name is Sakila char(20) — PostgreSQL pads, so strip before compare.
                assertThat(((String) ((Map<String, Object>) bundle.get("a")).get("name")).strip()).isEqualTo("English");
                assertThat(((String) ((Map<String, Object>) bundle.get("b")).get("name")).strip()).isEqualTo("English");
            });
    }

    @Test
    void adversarialClientAlias_reservedPrefixSeparatesNamespaces() {
        // A client alias that itself starts with the reserved prefix ("__rk_foo") alongside a plain
        // alias ("foo") of the same field. Document aliases are unrestricted, so this is a legal
        // query; the write side mints __rk___rk_foo and __rk_foo — still distinct — so both resolve
        // rather than colliding. Pins that the prefix separates the client and generator namespaces.
        // filmId rides along only so the case can pick out the seeded rows; the two aliases are the
        // fixture.
        Map<String, Object> data = execute("{ films { filmId __rk_foo: languageName foo: languageName } }");
        assertThat(seededById(data, "films"))
            .hasSize(5)
            .allSatisfy(f -> {
                assertThat(((String) f.get("__rk_foo")).strip()).isEqualTo("English");
                assertThat(((String) f.get("foo")).strip()).isEqualTo("English");
            });
    }

    @Test
    void films_castMembers_referenceSubfieldResolvesViaChildServiceLift() {
        // Lift-back execution-tier primary net. Film.castMembers is a list-cardinality child
        // @service (mapped container) returning film_actor rows; FilmActor.actor is a @reference
        // (correlated multiset, not a stored column). The lift re-projects each returned PK through
        // FilmActor.$project so the multiset is present; a verbatim service return carries no
        // `actor` column and the reference fetcher throws
        // 'Field "actor" is not contained in row type'. The execute() helper asserts zero GraphQL
        // errors, so reaching the assertions already proves the reference does not throw.
        // In-tree analogue of opptak's Sak.saksdokumenter -> Saksdokument.dokument.
        var twins = castTwins();
        Map<String, Object> data = execute("""
            { films { filmId castMembers { actorId actor { firstName } } } }
            """);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");

        // Seeded film_actor: film 1 -> actors {1=PENELOPE, 2=NICK}; film 2 -> {1=PENELOPE, 3=ED}.
        // Asserting the exact per-film cast proves (a) the @reference resolves to the joined actor
        // row, (b) the mapped re-wrap keys each parent to its own records (no cross-parent leakage),
        // and (c) the lift re-projects exactly the service-returned PKs (film 1 has precisely two
        // cast members, no widening to the whole film_actor table).
        Map<String, Object> film1 = films.stream()
            .filter(f -> f.get("filmId").equals(twins.one())).findFirst().orElseThrow();
        assertThat(film1).extractingByKey("castMembers", as(list(Map.class)))
            .extracting(
                cm -> cm.get("actorId"),
                cm -> ((Map<String, Object>) cm.get("actor")).get("firstName"))
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(1, "PENELOPE"),
                org.assertj.core.groups.Tuple.tuple(2, "NICK"));

        Map<String, Object> film2 = films.stream()
            .filter(f -> f.get("filmId").equals(twins.two())).findFirst().orElseThrow();
        assertThat(film2).extractingByKey("castMembers", as(list(Map.class)))
            .extracting(cm -> ((Map<String, Object>) cm.get("actor")).get("firstName"))
            .containsExactlyInAnyOrder("PENELOPE", "ED");
    }

    @Test
    void inventoryById_filmRef_resolvesViaExternalFieldReturningFieldOfTableRecord() {
        // Execution-tier fixture: @externalField returning Field<TableRecord<?>>.
        // InventoryExtensions.filmRef(table) projects inventory.film_id via DSL.row(...).
        // convertFrom(...), constructing a FilmRecord with only the PK populated. The
        // GraphQL FilmCard type is record-backed by FilmRecord; FilmCard.filmId is read
        // from the lifted FilmRecord at request time. Confirms a Field<X> where X is a
        // jOOQ TableRecord round-trips end-to-end through the existing @externalField
        // resolver (no production change here) and the convertFrom trick lifts a typed
        // value at SQL time.
        Map<String, Object> data = execute(
            "{ inventoryById(inventory_id: [1, 2, 3]) { inventoryId filmRef { filmId } } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("inventoryById");
        assertThat(rows).hasSize(3);
        // Seed: inventory_id N -> film_id N for N in {1, 2, 3}.
        for (var row : rows) {
            int inventoryId = (Integer) row.get("inventoryId");
            @SuppressWarnings("unchecked")
            Map<String, Object> filmRef = (Map<String, Object>) row.get("filmRef");
            assertThat(filmRef).extractingByKey("filmId").isEqualTo(inventoryId);
        }
    }

    @Test
    void inventoryById_filmCardData_firesAccessorLiftThroughCustomJavaRecord() {
        // Execution-tier fixture: @externalField returning Field<CustomJavaRecord>
        // where the custom record (FilmCardData) carries a typed FilmRecord accessor.
        // The classifier picks the canonical film() accessor on FilmCardData and produces
        // a KeyLift.Accessor lift (Arity.ONE) for the GraphQL child field `film: Film`. The
        // framework batches dispatch via loader.load(key, env) keyed on the element table's
        // PK (Record1<Integer>) and returns one Film row per key — full columns this time,
        // so Film.title resolves from the framework-fetched record (the lifted FilmRecord
        // only carried the PK).
        //
        // Single-cardinality record-parent fields are admitted (the loader hands back one record
        // per key); this test exercises the
        // KeyLift.Accessor (Arity.ONE) path end-to-end against PostgreSQL.
        Map<String, Object> data = execute(
            "{ inventoryById(inventory_id: [1, 2, 3]) { inventoryId filmCardData { film { filmId title } } } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("inventoryById");
        assertThat(rows).hasSize(3);
        // Seeded film titles by film_id 1..3.
        Map<Integer, String> expectedTitleByFilmId = Map.of(
            1, "ACADEMY DINOSAUR",
            2, "ACE GOLDFINGER",
            3, "ADAPTATION HOLES");
        for (var row : rows) {
            int inventoryId = (Integer) row.get("inventoryId");
            @SuppressWarnings("unchecked")
            Map<String, Object> filmCardData = (Map<String, Object>) row.get("filmCardData");
            @SuppressWarnings("unchecked")
            Map<String, Object> film = (Map<String, Object>) filmCardData.get("film");
            assertThat(film).extractingByKey("filmId").isEqualTo(inventoryId);
            assertThat(film).extractingByKey("title").isEqualTo(expectedTitleByFilmId.get(inventoryId));
        }
    }

    @Test
    void inventoryById_filmCardDataNullAccessor_rendersFilmNullWithoutNpe() {
        // The load-bearing net for the accessor ONE-arm null guard: the record-backed parent
        // FilmCardData's film() accessor returns null for even film_ids (a nullable to-one @table
        // relation that resolves to NO row on an otherwise-successful parent).
        // buildAccessorKeySingle's null guard must render `film` as null for those rows rather
        // than raising
        //   Cannot invoke "...Record.into(...)" because "element" is null
        // execute(...) asserts result.getErrors() is empty, so the NPE is pinned out
        // behaviourally, not by grepping the emitted guard out of the fetcher body (banned per
        // the development principles).
        //
        // Mixed batch: with the seed inventory_id N -> film_id N, inventories 1 and 3 (odd film_ids)
        // still resolve their full Film row through the same accessor-keyed (Arity.ONE) loader, proving the
        // guard nulls only the absent arm and leaves present siblings untouched.
        Map<String, Object> data = execute(
            "{ inventoryById(inventory_id: [1, 2, 3]) { inventoryId filmCardDataMaybeMissing { film { filmId title } } } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("inventoryById");
        assertThat(rows).hasSize(3);
        Map<Integer, String> expectedTitleByFilmId = Map.of(
            1, "ACADEMY DINOSAUR",
            3, "ADAPTATION HOLES");
        for (var row : rows) {
            int inventoryId = (Integer) row.get("inventoryId");
            @SuppressWarnings("unchecked")
            Map<String, Object> wrapper = (Map<String, Object>) row.get("filmCardDataMaybeMissing");
            @SuppressWarnings("unchecked")
            Map<String, Object> film = (Map<String, Object>) wrapper.get("film");
            if (inventoryId % 2 == 0) {
                // Even film_id -> null embedded FilmRecord -> the guard renders the field null.
                assertThat(film).isNull();
            } else {
                // Odd film_id -> present record -> the loader resolves the full Film row by PK.
                assertThat(film).extractingByKey("filmId").isEqualTo(inventoryId);
                assertThat(film).extractingByKey("title").isEqualTo(expectedTitleByFilmId.get(inventoryId));
            }
        }
    }

    @Test
    void filmCardWrapper_recordExample_readsItsComponents() {
        // Execution-tier fixture: a Java-record-backed type whose SDL fields read its components,
        // fieldA() and fieldB() under their own names and rebound() through an @field(name:)
        // override. The classifier resolves each at validate-time, and the emitter switches on
        // the pre-resolved Method handles per FetcherEmitter.propertyOrRecordValue.
        Map<String, Object> data = execute(
            "{ inventoryById(inventory_id: [1]) { filmCardData { example { fieldA fieldB fieldC } } } }");
        @SuppressWarnings("unchecked")
        var rows = (List<Map<String, Object>>) data.get("inventoryById");
        assertThat(rows).hasSize(1);
        @SuppressWarnings("unchecked")
        var filmCardData = (Map<String, Object>) rows.get(0).get("filmCardData");
        @SuppressWarnings("unchecked")
        var example = (Map<String, Object>) filmCardData.get("example");
        assertThat(example).extractingByKey("fieldA").isEqualTo("alpha");
        assertThat(example).extractingByKey("fieldB").isEqualTo("B-alpha");
        assertThat(example).extractingByKey("fieldC").isEqualTo("rebound-alpha");
    }

    @Test
    void films_filteredBySameTableNodeId_returnsRowsMatchingDecodedIds() {
        // [ID!] @nodeId(typeName: "Film") on a film-bound input
        // → primary-key IN predicate. Encode 2 of the 5 PKs, expect exactly those 2 rows.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 4);
        Map<String, Object> data = execute(
            "{ filmsBySameTableNodeId(filter: {filmIds: [\"" + id1 + "\", \"" + id3 + "\"]}) "
            + "{ filmId title } }");
        assertThat(data).extractingByKey("filmsBySameTableNodeId", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactlyInAnyOrder(2, 4);
    }

    @Test
    void films_filteredByArgNodeId_returnsRowsMatchingDecodedIds() {
        // Argument-level same-table @nodeId classifies as QueryTableField with a
        // BodyParam.In filter against film.film_id (no lookup-promotion). Each opaque ID
        // decodes once via ThrowOnMismatch; well-formed ids decode cleanly and the
        // predicate emits as `WHERE film_id IN (?, ?)`. Result rows correspond to the supplied
        // ids (order is not guaranteed by SQL, hence containsExactlyInAnyOrder).
        String id2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        String id4 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 4);
        Map<String, Object> data = execute(
            "{ filmsByNodeIdArg(ids: [\"" + id2 + "\", \"" + id4 + "\"]) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByNodeIdArg");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactlyInAnyOrder(2, 4);
    }

    @Test
    void filmsByNodeIdArgWithTitleFilter_composesPkInWithSiblingFilter() {
        // Same-table @nodeId composed with a sibling scalar filter classifies as
        // a plain QueryTableField (no keyed lookup) with a BodyParam.In on film.film_id
        // alongside a BodyParam.Eq on film.title, so sibling filter args ride the same rail
        // instead of being dropped silently. Encode three film ids; only the one whose title
        // matches survives the AND.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String id2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        Map<String, Object> first = execute(
            "{ filmsByNodeIdArgWithTitleFilter(ids: [\"" + id1 + "\", \"" + id2 + "\", \"" + id3 + "\"]) "
            + "{ filmId title } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> firstFilms = (List<Map<String, Object>>) first.get("filmsByNodeIdArgWithTitleFilter");
        assertThat(firstFilms).extracting(f -> f.get("filmId")).containsExactlyInAnyOrder(1, 2, 3);

        String onlyTitle = (String) firstFilms.get(0).get("title");
        Map<String, Object> filtered = execute(
            "{ filmsByNodeIdArgWithTitleFilter(ids: [\"" + id1 + "\", \"" + id2 + "\", \"" + id3 + "\"], "
            + "title: \"" + onlyTitle + "\") { filmId title } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> filteredFilms = (List<Map<String, Object>>) filtered.get("filmsByNodeIdArgWithTitleFilter");
        assertThat(filteredFilms).hasSize(1);
        assertThat(filteredFilms.get(0).get("title")).isEqualTo(onlyTitle);
    }

    @Test
    void filmsByEffectiveNullability_omittedFilter_returnsUnfilteredBaseline() {
        // The nullable enclosing `filter: FilmIdListFilter` carries a non-null inner
        // `filmIds: [Int!]!`. The BodyParam must carry effective runtime nullability (AND of
        // the enclosing chain), not the inner field's own non-null declaration: without the
        // null guard the condition method emits an unguarded
        // `condition.and(film.film_id.in(null))` when the filter Map traversal returns null,
        // and jOOQ renders `.in(null)` as the literal `false`, silently producing an empty
        // result set. With the guard, the unfiltered baseline (all 5 sakila films) survives.
        //
        // This is the only tier that observes jOOQ's `.in(null)` -> `false` rendering:
        // pipeline tier asserts on the classified BodyParam.nonNull slot, compilation tier
        // proves the source compiles, but only execution against real Postgres catches the
        // silent wrong-answer.
        Map<String, Object> data = execute(
            "{ filmsByEffectiveNullability { filmId } }");
        assertThat(data).extractingByKey("filmsByEffectiveNullability", as(list(Map.class)))
            .as("omitting the nullable filter must return the unfiltered baseline, not the empty "
                + "set an unguarded `film_id IN (null)` renders as the literal false")
            .extracting(f -> f.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void filmsByNodeIdArg_malformedIds_surfacesClientErrorNotBaseline() {
        // An authored @nodeId filter throws on a malformed id rather than dropping it silently.
        // filmsByNodeIdArg is a top-level fetch field; the throw propagates out of the WHERE-IN
        // decode helper and the no-channel catch arm routes it through
        // ErrorRouter.surfaceClientErrorOrRedact, so the real client-facing message reaches the
        // response errors array and the field resolves to null. The all-malformed case must NOT
        // degrade into the empty-list baseline (silently dropped ids once returned the full table).
        graphql.ExecutionResult result = executeRaw(
            "{ filmsByNodeIdArg(ids: [\"garbage-1\", \"garbage-2\"]) { filmId title } }");
        assertThat(result.getErrors())
            .as("a malformed @nodeId filter id is a client error, surfaced not redacted")
            .isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("garbage-1")
            .contains("not a valid Film id")
            .doesNotContain("An error occurred. Reference:");
        assertFieldNullified(result, "filmsByNodeIdArg");
    }

    @Test
    void filmsByNodeIdArg_wrongTypeId_surfacesWrongTypeMessage() {
        // A well-formed id of a sibling NodeType (FilmActor) handed to a Film @nodeId filter
        // decodes to the wrong type. The message names the type it decoded to, distinct from the
        // malformed branch, so a consumer can tell a typo'd id from a right-shape-wrong-type id.
        String filmActorId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        graphql.ExecutionResult result = executeRaw(
            "{ filmsByNodeIdArg(ids: [\"" + filmActorId + "\"]) { filmId } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("decodes to type \"FilmActor\"")
            .contains("expected a Film id")
            .doesNotContain("An error occurred. Reference:");
        assertFieldNullified(result, "filmsByNodeIdArg");
    }

    @Test
    void filmsByNodeIdArg_mixedValidAndMalformed_surfacesClientError() {
        // The "any bad element" rule: one fat-fingered id fails the whole field even when a
        // sibling element is a valid Film id. No partial result; the field returns null with the
        // error naming the bad element.
        String validFilmId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        graphql.ExecutionResult result = executeRaw(
            "{ filmsByNodeIdArg(ids: [\"" + validFilmId + "\", \"not-a-real-id\"]) { filmId } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("not-a-real-id")
            .contains("not a valid Film id");
        assertFieldNullified(result, "filmsByNodeIdArg");
    }

    @Test
    void filmsBySameTableNodeId_malformedId_surfacesClientError() {
        // The other filter surface: an input-object-field [ID!] @nodeId filter (the
        // soknadId/HentSoknadInput shape). Exercises the BuildContext SameTable flip end-to-end:
        // the decode throw inside the filter helper surfaces through the no-channel catch arm.
        graphql.ExecutionResult result = executeRaw(
            "{ filmsBySameTableNodeId(filter: {filmIds: [\"IKKE_EN_ID\"]}) { filmId } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("IKKE_EN_ID")
            .contains("not a valid Film id")
            .doesNotContain("An error occurred. Reference:");
        assertFieldNullified(result, "filmsBySameTableNodeId");
    }

    // ===== Nullable-element @nodeId list filters: a null element matches nothing =====
    //
    // `[ID] @nodeId` admits a null element, which the decode helper turns into a key of nulls
    // rather than a malformed id or a dropped element: IN compares it as SQL NULL, so it matches no
    // row, and the list stays non-empty, so the empty-list "no filter" reading does not apply.
    // The shape follows a nullable-element scalar list and a list-of-input filter; one fixture per
    // decoded-key shape.

    /** Runs {@code query}, asserts no error, and returns the rows of {@code field}. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rowsWithoutError(String field, String query) {
        graphql.ExecutionResult result = executeRaw(query);
        assertThat(result.getErrors()).as("errors for %s", query).isEmpty();
        return (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get(field);
    }

    /** Asserts {@code query} fails {@code field} with the client error naming {@code badId}. */
    private void assertClientErrorNaming(String field, String query, String badId, String typeName) {
        graphql.ExecutionResult result = executeRaw(query);
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains(badId)
            .contains("not a valid " + typeName + " id")
            .doesNotContain("\"null\"")
            .doesNotContain("An error occurred. Reference:");
        assertFieldNullified(result, field);
    }

    @Test
    void filmsByNullableNodeIds_nullElement_matchesNothing() {
        String film2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        assertThat(rowsWithoutError("filmsByNullableNodeIds",
            "{ filmsByNullableNodeIds(filter: {filmIds: [null]}) { filmId } }")).isEmpty();
        assertThat(rowsWithoutError("filmsByNullableNodeIds",
            "{ filmsByNullableNodeIds(filter: {filmIds: [\"" + film2 + "\", null]}) { filmId } }"))
            .extracting(f -> f.get("filmId")).containsExactly(2);
    }

    @Test
    void filmsByNullableNodeIds_malformedBesideNull_failsNamingTheMalformedId() {
        assertClientErrorNaming("filmsByNullableNodeIds",
            "{ filmsByNullableNodeIds(filter: {filmIds: [\"garbage\", null]}) { filmId } }",
            "garbage", "Film");
    }

    @Test
    void filmsByNullableNodeIds_emptyList_appliesNoFilter() {
        assertThat(rowsWithoutError("filmsByNullableNodeIds",
            "{ filmsByNullableNodeIds(filter: {filmIds: []}) { filmId } }"))
            .extracting(f -> f.get("filmId")).containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void filmActorsByNullableNodeIds_nullElement_bindsATypedNullRowThatMatchesNothing() {
        // Composite key: the null element reaches `(actor_id, film_id) IN (...)` as a row of nulls
        // typed at the key columns, which PostgreSQL binds and compares as matching nothing.
        String pair = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 3, 2);
        assertThat(rowsWithoutError("filmActorsByNullableNodeIds",
            "{ filmActorsByNullableNodeIds(filter: {ids: [null]}) { actorId filmId } }")).isEmpty();
        assertThat(rowsWithoutError("filmActorsByNullableNodeIds",
            "{ filmActorsByNullableNodeIds(filter: {ids: [\"" + pair + "\", null]}) { actorId filmId } }"))
            .extracting(r -> r.get("actorId") + ":" + r.get("filmId"))
            .containsExactly("3:2");
    }

    @Test
    void filmActorsByNullableNodeIds_malformedBesideNull_failsNamingTheMalformedId() {
        assertClientErrorNaming("filmActorsByNullableNodeIds",
            "{ filmActorsByNullableNodeIds(filter: {ids: [\"garbage\", null]}) { actorId } }",
            "garbage", "FilmActor");
    }

    @Test
    void filmActorsByNullableNodeIds_emptyList_appliesNoFilter() {
        assertThat(rowsWithoutError("filmActorsByNullableNodeIds",
            "{ filmActorsByNullableNodeIds(filter: {ids: []}) { actorId filmId } }"))
            .extracting(r -> r.get("actorId") + ":" + r.get("filmId"))
            .contains("1:1", "2:1", "1:2", "3:2", "1:3", "2:4", "3:5");
    }

    @Test
    void customersByNullableAddressIds_nullElement_matchesNothing() {
        // The FK-target shape: the decoded Address key is compared against customer.address_id.
        String address1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Address", 1);
        assertThat(rowsWithoutError("customersByNullableAddressIds",
            "{ customersByNullableAddressIds(filter: {addressIds: [null]}) { firstName } }")).isEmpty();
        assertThat(rowsWithoutError("customersByNullableAddressIds",
            "{ customersByNullableAddressIds(filter: {addressIds: [\"" + address1 + "\", null]})"
            + " { firstName } }"))
            .extracting(r -> r.get("firstName")).containsExactlyInAnyOrder("Mary", "Barbara");
    }

    @Test
    void customersByNullableAddressIds_malformedBesideNull_failsNamingTheMalformedId() {
        assertClientErrorNaming("customersByNullableAddressIds",
            "{ customersByNullableAddressIds(filter: {addressIds: [\"garbage\", null]}) { firstName } }",
            "garbage", "Address");
    }

    @Test
    void customersByNullableAddressIds_emptyList_appliesNoFilter() {
        assertThat(names("customersByNullableAddressIds", "(filter: {addressIds: []})", "firstName"))
            .isEqualTo(ALL_CUSTOMERS);
    }

    // ===== Optional same-table @nodeId on @asConnection: composes =====

    @Test
    void filmsConnectionByOptionalIds_idsSupplied_paginatesBoundedSet() {
        // Acceptance: optional same-table @nodeId leaf composes with @asConnection. Three
        // ids supplied, first: 2 → page 1 has 2 of the 3 films and hasNextPage=true; following
        // the cursor returns the remaining 1 film with hasNextPage=false. The PK-IN filter
        // bounds the result; pagination runs over the bounded set.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        String id5 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 5);
        Map<String, Object> page1 = execute(
            "{ filmsConnectionByOptionalIds(ids: [\"" + id1 + "\", \"" + id3 + "\", \"" + id5 + "\"], first: 2) "
            + "{ nodes { filmId } pageInfo { hasNextPage endCursor } } }");
        var conn1 = assertThat(page1).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn1.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(2)
            .extracting(n -> n.get("filmId")).containsExactly(1, 3);
        String endCursor = (String) conn1.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true)
            .actual().get("endCursor");

        Map<String, Object> page2 = execute(
            "{ filmsConnectionByOptionalIds(ids: [\"" + id1 + "\", \"" + id3 + "\", \"" + id5 + "\"], "
            + "first: 2, after: \"" + endCursor + "\") { nodes { filmId } pageInfo { hasNextPage } } }");
        var conn2 = assertThat(page2).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn2.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(1)
            .extracting(n -> n.get("filmId")).containsExactly(5);
        conn2.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", false);
    }

    @Test
    void filmsConnectionByOptionalIds_idsOmitted_paginatesFullTable() {
        // Acceptance: caller-omitted optional @nodeId leaf drops the PK-IN filter; the
        // connection paginates the full film table. Test DB has 5 films; first: 3 returns 3
        // with hasNextPage=true.
        Map<String, Object> data = execute(
            "{ filmsConnectionByOptionalIds(first: 3) { nodes { filmId } pageInfo { hasNextPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(3)
            .extracting(n -> n.get("filmId")).containsExactly(1, 2, 3);
        conn.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", true);
    }

    @Test
    void filmsConnectionByOptionalIds_idsNullExplicit_paginatesFullTable() {
        // Acceptance: explicit ids: null behaves like the omitted case. The PK-IN filter
        // is gated on a non-null id list (caller-side), so a null arg drops the filter and the
        // connection paginates the full table.
        Map<String, Object> data = execute(
            "{ filmsConnectionByOptionalIds(ids: null, first: 3) "
            + "{ nodes { filmId } pageInfo { hasNextPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(3)
            .extracting(n -> n.get("filmId")).containsExactly(1, 2, 3);
        conn.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", true);
    }

    @Test
    void filmsConnectionByOptionalIds_idsEmptyList_paginatesFullTableAndCountsAll() {
        // An @asConnection query with a list @nodeId filter receiving an empty list [] must
        // paginate the full table and report the full total, not zero the query (Apollo Client
        // serialises an empty selection as []; an `IN ()` AND-ed into WHERE drops all rows).
        // The empty list drops to noCondition on the fetch path; the count path composes the
        // same condition method, so totalCount sees the full table too.
        Map<String, Object> data = execute(
            "{ filmsConnectionByOptionalIds(ids: [], first: 10) "
            + "{ totalCount nodes { filmId } } }");
        var conn = assertThat(data).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("filmId"))
            .as("the page walks the table from the start rather than being zeroed by `IN ()`")
            .containsSequence(1, 2, 3, 4, 5);
        conn.extractingByKey("totalCount", as(INTEGER))
            .as("and the count path composes the same identity condition rather than counting zero")
            .isNotNull()
            .isGreaterThanOrEqualTo(SEEDED_FILM_IDS.size());
    }

    @Test
    void filmsConnectionByOptionalIds_idsSuppliedWithSiblingFilter_composes() {
        // PK-IN filter from same-table @nodeId composes with a sibling condition-driven
        // filter on the connection rail (the "siblings compose" guarantee). Three ids span
        // films with three different titles; constrain by one of those titles and a single
        // film survives the AND.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String id2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        Map<String, Object> first = execute(
            "{ filmsConnectionByOptionalIds(ids: [\"" + id1 + "\", \"" + id2 + "\", \"" + id3 + "\"], first: 5) "
            + "{ nodes { filmId title } } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> firstFilms = (List<Map<String, Object>>)
            ((Map<String, Object>) first.get("filmsConnectionByOptionalIds")).get("nodes");
        String onlyTitle = (String) firstFilms.get(0).get("title");

        Map<String, Object> filtered = execute(
            "{ filmsConnectionByOptionalIds(ids: [\"" + id1 + "\", \"" + id2 + "\", \"" + id3 + "\"], "
            + "title: \"" + onlyTitle + "\", first: 5) { nodes { filmId title } } }");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> filteredFilms = (List<Map<String, Object>>)
            ((Map<String, Object>) filtered.get("filmsConnectionByOptionalIds")).get("nodes");
        assertThat(filteredFilms).hasSize(1);
        assertThat(filteredFilms.get(0).get("title")).isEqualTo(onlyTitle);
    }

    // ===== Per-field direction in @defaultOrder(fields:) =====

    @Test
    void filmsOrderedConnection_mixedOrderEnumValue_followsRuntimeDirection() {
        // An @order enum value with per-field directions (RATE_DESC_TITLE_ASC) follows the runtime
        // `direction:` like any other: ASC reads the written `rental_rate DESC, title ASC`, and DESC
        // turns each key from its written direction, `rental_rate ASC, title DESC`. The seed's
        // rental_rate column varies (4.99, a 2.99 three-way tie, 0.99), so both keys are observable
        // in both directions: ACE (4.99) leads ASC and trails DESC, and the 2.99 group is ordered by
        // title ASC under ASC and by title DESC under DESC. A regression to ignoring the runtime
        // direction returns the ASC order for DESC; one to flipping only the ascending keys keeps
        // the rate DESC; either fails the DESC assertion.
        //
        // The order is read off the seeded rows' relative positions rather than off a fixed page:
        // film.rental_rate carries DEFAULT 4.99, so a film another class inserts without naming a
        // rate leads a rate-DESC walk and would push the seed out of a `first: 5` page.
        Map<String, Object> ascResult = execute(
            "{ filmsOrderedConnection(order: {field: RATE_DESC_TITLE_ASC, direction: ASC}) "
            + "{ nodes { title } } }");
        Map<String, Object> descResult = execute(
            "{ filmsOrderedConnection(order: {field: RATE_DESC_TITLE_ASC, direction: DESC}) "
            + "{ nodes { title } } }");
        assertThat(seededTitlesInOrder(nodesOf(ascResult, "filmsOrderedConnection")))
            .containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES", "AFFAIR PREJUDICE",
                "AGENT TRUMAN", "ACADEMY DINOSAUR");
        assertThat(seededTitlesInOrder(nodesOf(descResult, "filmsOrderedConnection")))
            .containsExactly("ACADEMY DINOSAUR", "AGENT TRUMAN", "AFFAIR PREJUDICE",
                "ADAPTATION HOLES", "ACE GOLDFINGER");
    }

    @Test
    void filmsByRateDescTitleAsc_executesHeterogeneousOrder() {
        // Execution proof: @defaultOrder(fields: [{rental_rate DESC}, {title ASC}]) on the
        // filmsByRateDescTitleAsc connection emits per-entry direction in the generated jOOQ
        // call. The seed's rental_rate values are distinct enough to make both directions
        // observable: ACE GOLDFINGER (4.99) leads on the DESC primary, the 2.99 three-way tie
        // (ADAPTATION/AFFAIR/AGENT) is ordered by the ASC secondary, and ACADEMY DINOSAUR (0.99)
        // trails. This exact sequence differs from plain title ASC, from a primary-direction
        // regression (rate ASC would put ACADEMY first), and from a secondary-direction
        // regression (title DESC would reverse the 2.99 group) — so it independently pins both
        // per-entry directions, not just that the heterogeneous spec compiles and runs.
        // Read off the seeded rows' relative positions: rental_rate carries DEFAULT 4.99, so a film
        // another class inserts leads this walk and would push the seed out of a `first: 5` page.
        Map<String, Object> data = execute(
            "{ filmsByRateDescTitleAsc { nodes { filmId title } } }");
        assertThat(seededTitlesInOrder(nodesOf(data, "filmsByRateDescTitleAsc")))
            .containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES", "AFFAIR PREJUDICE",
                "AGENT TRUMAN", "ACADEMY DINOSAUR");
    }

    @Test
    void filmsConnectionDesc_executesDescendingPrimaryKeyOrder() {
        // Execution proof: @defaultOrder(primaryKey: true, direction: DESC) must thread the
        // directive-level direction onto the synthesised PK entries, so the emitted jOOQ runs
        // film_id.desc() and keyset pagination seeks descending. The five seeded films return in
        // film_id order 5..1 — the exact reverse of the filmsConnection PK-ASC baseline (1..5).
        // A resolution-layer regression that drops direction: for primaryKey-mode would emit ASC
        // and return 1..5, breaking this test. A pipeline assertion alone would not catch a
        // seek/emission regression.
        //
        // Addressed with `last` rather than `first`: the tail of a film_id-DESC walk is the five
        // lowest ids, which are the seeded rows whatever else the table holds, while its head is
        // whatever another class inserted most recently. Under ASC the same `last: 5` would return
        // the five highest ids ascending, so the direction is still what this assertion decides.
        Map<String, Object> data = execute(
            "{ filmsConnectionDesc(last: 5) { nodes { filmId } } }");
        var conn = assertThat(data).extractingByKey("filmsConnectionDesc", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(5)
            .extracting(n -> n.get("filmId"))
            .containsExactly(5, 4, 3, 2, 1);
    }

    @Test
    void filmsConnectionByRequiredIds_idsSupplied_paginatesBoundedSet() {
        // Production shape: required outer wrapper on a same-table @nodeId list arg
        // composed with @asConnection. The asconnection-same-table-pk-in lint
        // rule reports it; runtime ships the WHERE pk IN (decoded_ids)
        // connection consumers expect. Three ids supplied with first: 2 → page 1 returns 2 of
        // the 3 films with hasNextPage=true; page 2 (after the cursor) returns the remaining 1
        // with hasNextPage=false. Pins that the warn does not block runtime correctness.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        String id5 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 5);
        Map<String, Object> page1 = execute(
            "{ filmsConnectionByRequiredIds(ids: [\"" + id1 + "\", \"" + id3 + "\", \"" + id5 + "\"], first: 2) "
            + "{ nodes { filmId } pageInfo { hasNextPage endCursor } } }");
        var conn1 = assertThat(page1).extractingByKey("filmsConnectionByRequiredIds", as(MAP));
        conn1.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(2)
            .extracting(n -> n.get("filmId")).containsExactly(1, 3);
        String endCursor = (String) conn1.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true)
            .actual().get("endCursor");

        Map<String, Object> page2 = execute(
            "{ filmsConnectionByRequiredIds(ids: [\"" + id1 + "\", \"" + id3 + "\", \"" + id5 + "\"], "
            + "first: 2, after: \"" + endCursor + "\") { nodes { filmId } pageInfo { hasNextPage } } }");
        var conn2 = assertThat(page2).extractingByKey("filmsConnectionByRequiredIds", as(MAP));
        conn2.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(1)
            .extracting(n -> n.get("filmId")).containsExactly(5);
        conn2.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", false);
    }

    @Test
    void filmsByNodeIdArg_emptyList_returnsUnfilteredBaseline() {
        // filmsByNodeIdArg is a fetch field (the classifier lifts the argument-level same-table
        // @nodeId onto the `WHERE film_id IN (...)` rail). An empty list narrows by nothing
        // (DSL.noCondition() identity) rather than emitting `IN () = false`, so the field returns
        // the unfiltered baseline — the argument-level sibling of
        // films_filteredBySameTableNodeId_emptyListReturnsUnfilteredBaseline. An `IN () = false`
        // regression returns nothing, so the seeded rows being present is the discriminator.
        Map<String, Object> data = execute("{ filmsByNodeIdArg(ids: []) { filmId title } }");
        assertThat(data).extractingByKey("filmsByNodeIdArg", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void filmsByNodeIdArgWithLookupKey_isALookupNotAFilter_soAMissHoldsItsSlot() {
        // The @lookupKey opt-in on the same shape as filmsByNodeIdArg. The two coordinates differ
        // only by that directive, and the difference is the whole filter-vs-lookup distinction
        // batch-lookups.adoc draws: the filter above answers an empty list with the unfiltered
        // table and drops nothing into positions, while this one answers per key.
        String real = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        String missing = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 999999);
        Map<String, Object> data = execute(
            "{ filmsByNodeIdArgWithLookupKey(ids: [\"" + real + "\", \"" + missing + "\", \"" + real + "\"])"
            + " { filmId } }");
        assertThat(data).extractingByKey("filmsByNodeIdArgWithLookupKey", as(list(Map.class)))
            .as("three ids in, three slots out: the decodable-but-absent id holds null, and the "
                + "repeated id is answered twice rather than deduplicated")
            .extracting(f -> f == null ? null : f.get("filmId"))
            .containsExactly(2, null, 2);
    }

    @Test
    void filmsByNodeIdArgWithLookupKey_emptyList_shortCircuitsToEmpty() {
        // The lookup rail's empty-input answer, and the sharpest contrast with its filter sibling:
        // no keys asked means no slots, not the unfiltered table.
        Map<String, Object> data = execute("{ filmsByNodeIdArgWithLookupKey(ids: []) { filmId } }");
        assertThat(data).extractingByKey("filmsByNodeIdArgWithLookupKey", as(LIST)).isEmpty();
    }

    @Test
    void films_filteredBySameTableNodeId_emptyListReturnsUnfilteredBaseline() {
        // An empty list on a fetch-path list-IN filter narrows by nothing
        // (DSL.noCondition() identity) rather than emitting `IN ()`, which jOOQ renders as the
        // constant `false` and would zero the query. Apollo serialises an empty selection as [],
        // meaning "no filter". The null/omitted case already drops to noCondition; [] is its
        // list-arity sibling.
        Map<String, Object> data = execute(
            "{ filmsBySameTableNodeId(filter: {filmIds: []}) { filmId } }");
        assertThat(data).extractingByKey("filmsBySameTableNodeId", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void films_filteredByRating() {
        // Test data: ACADEMY DINOSAUR=PG, ACE GOLDFINGER=G, ADAPTATION HOLES=NC_17,
        //            AFFAIR PREJUDICE=G, AGENT TRUMAN=PG
        // PG rather than G, and this is load-bearing: film.rating carries DEFAULT 'G', so every
        // film another class in this module inserts without naming one is G-rated. No fixture sets
        // rating explicitly, so PG is the value that bounds this filter to the seed.
        Map<String, Object> data = execute("{ films(rating: PG) { title } }");
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("ACADEMY DINOSAUR", "AGENT TRUMAN");
    }

    @Test
    void films_filteredByTextRating() {
        // TextRating enum maps to varchar column via @field(name:) — NC_17 → "NC-17"
        Map<String, Object> data = execute("{ films(textRating: NC_17) { title } }");
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactly("ADAPTATION HOLES");
    }

    @Test
    void films_filteredByTextRating_simpleValue() {
        // G maps to "G" (no @field mapping needed)
        Map<String, Object> data = execute("{ films(textRating: G) { title } }");
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("ACE GOLDFINGER", "AFFAIR PREJUDICE");
    }

    @Test
    void films_textRating_readsUnmappedValueAsNullWithoutAnError() {
        // film.text_rating is varchar. ACADEMY DINOSAUR holds 'UNRATED', which TextRating does not
        // name: it reads as null and the response carries no error (execute asserts none). 'NC-17'
        // reads as NC_17, the first of the two values mapping to it (NC17 is a deprecated alias),
        // and 'PG' as its own name. Films other classes insert hold NULL and fall outside the seed.
        Map<String, Object> data = execute("{ films { title textRating } }");
        assertThat(seededByTitle(data, "films"))
            .extracting(f -> f.get("title"), f -> f.get("textRating"))
            .containsExactlyInAnyOrder(
                tuple("ACADEMY DINOSAUR", null),
                tuple("ACE GOLDFINGER", "G"),
                tuple("ADAPTATION HOLES", "NC_17"),
                tuple("AFFAIR PREJUDICE", "G"),
                tuple("AGENT TRUMAN", "PG"));
    }

    @Test
    void inventory_filmTextRating_readsThroughReferenceWithUnmappedValueAsNull() {
        // The same column reached through a scalar @reference: inventory 1 is ACADEMY DINOSAUR
        // ('UNRATED'), 2 is ACE GOLDFINGER ('G'), 3 is ADAPTATION HOLES ('NC-17').
        Map<String, Object> data = execute("{ inventoryById(inventory_id: [1, 2, 3]) { inventoryId filmTextRating } }");
        assertThat(data).extractingByKey("inventoryById", as(list(Map.class)))
            .extracting(i -> i.get("inventoryId"), i -> i.get("filmTextRating"))
            .containsExactlyInAnyOrder(tuple(1, null), tuple(2, "G"), tuple(3, "NC_17"));
    }

    @Test
    void films_orderedByFilmId() {
        Map<String, Object> data = execute("{ films { title } }");
        assertThat(seededTitlesInOrder((List<Map<String, Object>>) data.get("films")))
            .containsExactlyElementsOf(SEEDED_FILM_TITLES);
    }

    @Test
    void films_selectsOnlyRequestedFields() {
        // Only request 'title' — should still work even though filmId etc. are not selected
        Map<String, Object> data = execute("{ films { title } }");
        assertThat(data).extractingByKey("films", as(LIST))
            .isNotEmpty()
            .first(as(MAP)).containsKey("title");
    }

    // ===== filmById lookup query =====

    @Test
    void filmById_returnsRequestedFilms() {
        Map<String, Object> data = execute("{ filmById(film_id: [\"1\", \"3\"]) { filmId title } }");
        // containsExactly (not InAnyOrder) — VALUES+JOIN preserves input order by joining on the
        // derived table's idx column.
        assertThat(data).extractingByKey("filmById", as(list(Map.class)))
            .hasSize(2)
            .extracting(f -> f.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ADAPTATION HOLES");
    }

    @Test
    void filmById_preservesInputOrder() {
        // VALUES+JOIN ordering evidence: request IDs in a non-sorted order and assert output order
        // matches input order. This is the one thing IN/EQ could not do, so it's the
        // behaviour-level proof that the emitter uses ordered VALUES+JOIN.
        Map<String, Object> data = execute("{ filmById(film_id: [\"3\", \"1\", \"2\"]) { filmId title } }");
        assertThat(data).extractingByKey("filmById", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .containsExactly(3, 1, 2);
    }

    @Test
    void filmById_singleId_returnsOneFilm() {
        Map<String, Object> data = execute("{ filmById(film_id: [\"2\"]) { title } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .hasSize(1)
            .first(as(MAP)).containsEntry("title", "ACE GOLDFINGER");
    }

    // ===== languageByKey lookup query =====

    @Test
    void languageByKey_returnsRequestedLanguages() {
        Map<String, Object> data = execute("{ languageByKey(language_id: [1, 2]) { languageId } }");
        assertThat(data).extractingByKey("languageByKey", as(list(Map.class)))
            .hasSize(2)
            .extracting(l -> l.get("languageId"))
            .containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void languageByKey_singleId_returnsOneLanguage() {
        Map<String, Object> data = execute("{ languageByKey(language_id: [3]) { languageId } }");
        assertThat(data).extractingByKey("languageByKey", as(LIST))
            .hasSize(1)
            .first(as(MAP)).containsEntry("languageId", 3);
    }

    @Test
    void languageByKey_repeatedAndUnorderedKeys_areNeverDeduplicatedOrReordered() {
        // A lookup field is a plural identifying root field: each key is answered on its own, at
        // its own position. So a repeated key is answered as many times as it was asked, the
        // caller's order survives untouched, and a miss holds its slot among them. This is what
        // lets a client read the answer for key i at index i without matching anything up, and
        // it is a property of the VALUES table carrying one row per input position rather than a
        // set of distinct keys.
        Map<String, Object> data = execute("{ languageByKey(language_id: [2, 1, 2, 99, 1]) { languageId } }");
        assertThat(data).extractingByKey("languageByKey", as(list(Map.class)))
            .extracting(l -> l == null ? null : l.get("languageId"))
            .containsExactly(2, 1, 2, null, 1);
    }

    @Test
    void filmById_sameIdFiveTimes_returnsFiveInstances() {
        // The degenerate case of the same rule, spelled out because "batch lookup" invites the
        // assumption that the generator resolves a key set. It does not: five occurrences of one
        // id are five questions with five answers.
        Map<String, Object> data = execute("{ filmById(film_id: [\"1\", \"1\", \"1\", \"1\", \"1\"]) { title } }");
        assertThat(data).extractingByKey("filmById", as(list(Map.class)))
            .hasSize(5)
            .extracting(f -> f.get("title"))
            .containsOnly("ACADEMY DINOSAUR");
    }

    // A scalar key with a single return: one key, one answer, and a key matching no row answers
    // null. The pair is admitted by the root lookup validator, and no other field here reads it.

    @Test
    void languageBySingleKey_matchedKey_returnsTheRecord() {
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ languageBySingleKey(language_id: 3) { languageId } }");
        assertThat(data).extractingByKey("languageBySingleKey", as(MAP))
            .containsEntry("languageId", 3);
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
    }

    @Test
    void languageBySingleKey_unmatchedKey_returnsNull() {
        Map<String, Object> data = execute("{ languageBySingleKey(language_id: 99) { languageId } }");
        assertThat(data).containsEntry("languageBySingleKey", null);
    }

    // ===== single child lookup =====

    @Test
    void languageFilmByKey_answersTheNamedFilmOrNull() {
        Map<String, Object> data = execute("{ languageBySingleKey(language_id: 1) {"
            + " own: filmByKey(film_id: 1) { title } missing: filmByKey(film_id: 999999) { title } } }");
        var language = (Map<?, ?>) data.get("languageBySingleKey");
        assertThat(language.get("own")).isEqualTo(Map.of("title", "ACADEMY DINOSAUR"));
        assertThat(language.get("missing")).isNull();
    }

    // ===== customerById lookup query =====

    @Test
    void customerById_listKeyAndScalarKey_filtersCorrectly() {
        // Customers 1,2,4 are in store 1; 3,5 are in store 2
        Map<String, Object> data = execute(
            "{ customerById(customer_id: [\"1\", \"2\", \"4\", \"3\"], store_id: \"1\") { customerId } }");
        // Only IDs 1, 2, 4 are in store 1, so key "3" holds null at its own position rather than
        // shortening the list: four keys in, four slots out, in input order.
        assertThat(data).extractingByKey("customerById", as(list(Map.class)))
            .hasSize(4)
            .extracting(c -> c == null ? null : c.get("customerId"))
            .containsExactly(1, 2, 4, null);
    }

    @Test
    void customerById_noMatchForStore_returnsOneNullSlot() {
        // Customer 3 is in store 2, requesting store 1 → no match. One key in, one slot out,
        // holding null. An empty list would mean "no keys asked", which is a different answer.
        Map<String, Object> data = execute(
            "{ customerById(customer_id: [\"3\"], store_id: \"1\") { customerId } }");
        assertThat(data).extractingByKey("customerById", as(LIST)).containsExactly((Object) null);
    }

    // ===== filmsConnection — forward pagination =====

    @Test
    void filmsConnection_firstPage_returnsFirstNFilms() {
        Map<String, Object> data = execute(
            "{ filmsConnection(first: 2) { nodes { title } pageInfo { hasNextPage hasPreviousPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnection", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(2)
            .extracting(n -> n.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true)
            .containsEntry("hasPreviousPage", false);
    }

    @Test
    void filmsConnection_defaultPageSize_returnsUpToDefault() {
        // No `first` supplied: the default page size is 100, so the page is not trimmed below the
        // seeded rows. Asserting the page size itself would assert how many films the table holds.
        Map<String, Object> data = execute(
            "{ filmsConnection { nodes { filmId } } }");
        assertThat(data).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void filmsConnection_withAfterCursor_returnsNextPage() {
        // Get page 1 cursor, then use it to get page 2
        Map<String, Object> page1Data = execute(
            "{ filmsConnection(first: 2) { edges { cursor node { title } } pageInfo { endCursor } } }");
        String endCursor = assertThat(page1Data).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("pageInfo", as(MAP))
            .extractingByKey("endCursor", as(STRING))
            .isNotNull()
            .actual();

        Map<String, Object> page2Data = execute(
            "{ filmsConnection(first: 2, after: \"" + endCursor + "\") { nodes { title } pageInfo { hasNextPage } } }");
        var conn2 = assertThat(page2Data).extractingByKey("filmsConnection", as(MAP));
        conn2.extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title"))
            .containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE");
        conn2.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true);
    }

    @Test
    void filmsConnection_lastPage_hasNextPageFalse() {
        // Addressed from the end rather than by counting to it: `last` lands on the final page
        // whatever the table holds, and the claim is that the final page reports no next page.
        Map<String, Object> data = execute(
            "{ filmsConnection(last: 5) { nodes { title } pageInfo { hasNextPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnection", as(MAP));
        conn.extractingByKey("nodes", as(LIST)).hasSize(5);
        conn.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", false);
    }

    // ===== filmsConnection — backward pagination =====

    @Test
    void filmsConnection_rejectsFirstAndLastTogether() {
        // Relay spec: must reject when both first and last are supplied. The connection helper
        // throws GraphitronClientException, which the no-channel disposition surfaces with the
        // real message instead of redacting to a correlation-id 500: a client mistake reads as
        // a client error.
        var result = executeRaw(
            "{ filmsConnection(first: 2, last: 2) { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("first and last must not both be specified");
    }

    @Test
    void filmsConnection_negativeFirst_surfacesClientError() {
        // A negative page size is a client mistake and must not reach SQL LIMIT (which
        // would throw PostgreSQL's "LIMIT must not be negative" and redact into an opaque 500).
        // The pageRequest guard throws GraphitronClientException naming the argument and value.
        var result = executeRaw(
            "{ filmsConnection(first: -1) { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("first must not be negative (was: -1)")
            .doesNotContain("An error occurred. Reference:");
    }

    @Test
    void filmsConnection_negativeLast_surfacesClientError() {
        var result = executeRaw(
            "{ filmsConnection(last: -1) { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("last must not be negative (was: -1)");
    }

    @Test
    void filmsConnection_firstMaxInt_surfacesClientError() {
        // Derived-limit overflow guard: limit = pageSize + 1 wraps to Integer.MIN_VALUE at
        // Integer.MAX_VALUE, reaching SQL as a negative LIMIT, the same redacted-500 family as the
        // negative inputs, guarded at the derived value.
        var result = executeRaw(
            "{ filmsConnection(first: 2147483647) { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("page size must be less than 2147483647");
    }

    // ===== filmsConnection — malformed cursor decode =====
    // A malformed after/before cursor is the same "client handed us an opaque token" class of
    // mistake as a bad node id: decodeCursor collapses every wire-input decode failure into a
    // GraphitronClientException("cursor is not valid (was: \"<echo>\")") the no-channel disposition
    // surfaces, instead of letting the raw runtime exception redact into a correlation-id 500. Each
    // test pins the exact message and doesNotContain the redaction sentinel, mirroring
    // filmsConnection_negativeFirst_surfacesClientError.

    @Test
    void filmsConnection_malformedBase64AfterCursor_surfacesClientError() {
        // Failure mode 1: Base64.getDecoder().decode throws IllegalArgumentException on a token
        // that is not valid Base64.
        // The surfaced error carries the field's path and location, so it is the only error at
        // that path: graphql-java adds no non-null error beside it, though FilmsConnection! still
        // bubbles its null to the root.
        var result = executeRaw(
            "{ filmsConnection(first: 2, after: \"not-base64!!!\") { nodes { title } } }");
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage())
                .isEqualTo("cursor is not valid (was: \"not-base64!!!\")")
                .doesNotContain("An error occurred. Reference:");
            assertThat(error.getPath()).containsExactly("filmsConnection");
            assertThat(error.getLocations()).singleElement().satisfies(location -> {
                assertThat(location.getLine()).isEqualTo(1);
                assertThat(location.getColumn()).isEqualTo(3);
            });
        });
        Object data = result.getData();
        assertThat(data).isNull();
    }

    @Test
    void splitQueryConnection_malformedAfterCursor_surfacesOneClientErrorPerParentPath() {
        // The @splitQuery connection fails per parent through the DataLoader's .exceptionally arm;
        // each parent's error names that parent's element. Each non-null actorsConnection null
        // bubbles to its nullable Film element, and the client error at the same path suppresses
        // graphql-java's non-null error, so two errors rather than four.
        var result = executeRaw(
            "{ filmById(film_id: [\"1\", \"2\"]) { actorsConnection(first: 1, after: \"not-base64!!!\") "
                + "{ nodes { actorId } } } }");
        assertThat(result.getErrors()).hasSize(2).allSatisfy(error ->
            assertThat(error.getMessage()).isEqualTo("cursor is not valid (was: \"not-base64!!!\")"));
        assertThat(result.getErrors()).extracting(error -> error.getPath())
            .containsExactlyInAnyOrder(
                List.of("filmById", 0, "actorsConnection"),
                List.of("filmById", 1, "actorsConnection"));
        Map<String, Object> data = result.getData();
        assertThat(data).containsKey("filmById");
        assertThat((List<?>) data.get("filmById")).containsExactly(null, null);
    }

    @Test
    void filmsConnection_nonCoercibleTokenAfterCursor_surfacesClientError() {
        // Failure mode 3: a well-formed cursor whose single element ("abc") is no value of the
        // numeric FILM_ID order-by column. jOOQ 3.20.11's DataType.convert is lenient and returns
        // null rather than throwing DataTypeException, so decodeCursor's non-null guard on a
        // non-null element is what rejects it. filmsConnection genuinely exercises the coerce path
        // (a string column would round-trip).
        String cursor = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("[\"abc\"]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var result = executeRaw(
            "{ filmsConnection(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"" + cursor + "\")")
            .doesNotContain("An error occurred. Reference:");
    }

    @Test
    void filmsByRateDescTitleAsc_underSplitAfterCursor_surfacesClientError() {
        // Failure mode 2: too few elements. filmsByRateDescTitleAsc's cursor carries three columns
        // (RENTAL_RATE, TITLE, and the FILM_ID graphitron appends because rate and title do not
        // identify a film), but this cursor holds a single element: an arity mismatch (unguarded,
        // reading the second element throws IndexOutOfBoundsException and redacts).
        String cursor = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("[\"2.99\"]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var result = executeRaw(
            "{ filmsByRateDescTitleAsc(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"" + cursor + "\")")
            .doesNotContain("An error occurred. Reference:");
    }

    @Test
    void filmsConnection_overSplitAfterCursor_surfacesClientError() {
        // Too many elements: ["1","2"] against the single FILM_ID order-by column. Strict arity
        // rejects an over-long (forged/stale) cursor rather than silently ignoring the extra element.
        String cursor = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("[\"1\",\"2\"]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var result = executeRaw(
            "{ filmsConnection(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"" + cursor + "\")")
            .doesNotContain("An error occurred. Reference:");
    }

    @Test
    void filmsConnection_malformedBeforeCursor_surfacesClientError() {
        // The before variant: backward pagination selects cursor = before, feeding the same guard.
        var result = executeRaw(
            "{ filmsConnection(last: 2, before: \"not-base64!!!\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"not-base64!!!\")")
            .doesNotContain("An error occurred. Reference:");
    }

    // ===== filmsConnection — empty cursor =====
    // An empty or blank after/before reads as the argument omitted, as Graphitron 9 read it, so an
    // operation binding after to a String! variable fetches the first page by sending "". The
    // malformed-cursor tests above stay green, which is what shows the carve-out is no wider.

    private static void assertFirstTwoFilms(Map<String, Object> data) {
        var conn = assertThat(data).extractingByKey("filmsConnection", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
        // hasPreviousPage pins that the empty cursor never reaches the page flags as a cursor:
        // a forward page reports hasPreviousPage from afterCursor != null.
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true)
            .containsEntry("hasPreviousPage", false);
    }

    @Test
    void filmsConnection_emptyAfterCursor_returnsFirstPage() {
        assertFirstTwoFilms(execute(
            "{ filmsConnection(first: 2, after: \"\") { nodes { title } pageInfo { hasNextPage hasPreviousPage } } }"));
    }

    @Test
    void filmsConnection_emptyAfterCursorFromNonNullVariable_returnsFirstPage() {
        assertFirstTwoFilms(execute(
            "query($after: String!) { filmsConnection(first: 2, after: $after) "
                + "{ nodes { title } pageInfo { hasNextPage hasPreviousPage } } }",
            Map.of("after", "")));
    }

    @Test
    void filmsConnection_blankAfterCursor_returnsFirstPage() {
        assertFirstTwoFilms(execute(
            "{ filmsConnection(first: 2, after: \"   \") { nodes { title } pageInfo { hasNextPage hasPreviousPage } } }"));
    }

    @Test
    void filmsConnection_emptyBeforeCursor_returnsLastPage() {
        // Compared against the same query without before. Both reads run over the seeded films
        // (an ids filter), so a film another class inserts between them cannot move the window;
        // the unfiltered connection's tail is a property of the table and no read of it is stable.
        String ids = java.util.stream.Stream.of(1, 2, 3, 4, 5)
            .map(i -> "\"" + no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", i) + "\"")
            .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
        String selection = "{ nodes { filmId } pageInfo { hasNextPage hasPreviousPage } } }";
        Map<String, Object> absent = execute("{ filmsConnectionByOptionalIds(ids: " + ids + ", last: 2) " + selection);
        Map<String, Object> empty = execute("{ filmsConnectionByOptionalIds(ids: " + ids + ", last: 2, before: \"\") " + selection);
        assertThat(empty).isEqualTo(absent);
        var conn = assertThat(empty).extractingByKey("filmsConnectionByOptionalIds", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("filmId")).containsExactly(4, 5);
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasPreviousPage", true)
            .containsEntry("hasNextPage", false);
    }

    @Test
    void filmsConnection_emptyAfterCursorOnBackwardPage_reportsNoNextPage() {
        // A backward page reports hasNextPage from afterCursor != null; an empty after is no cursor.
        Map<String, Object> data = execute(
            "{ filmsConnection(last: 2, after: \"\") { nodes { filmId } pageInfo { hasNextPage } } }");
        assertThat(data).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", false);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_emptyAfterCursor_returnsFirstPagePerParent() {
        // The batched DataLoader path: each parent's page comes from the same pageRequest.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\", \"2\"]) { filmId actorsConnection(first: 1, after: \"\") "
                + "{ nodes { actorId } pageInfo { hasNextPage hasPreviousPage } } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(2).allSatisfy(film -> {
            var conn = (Map<String, Object>) film.get("actorsConnection");
            assertThat((List<Map<String, Object>>) conn.get("nodes"))
                .extracting(n -> n.get("actorId")).containsExactly(1);
            assertThat((Map<String, Object>) conn.get("pageInfo"))
                .extracting("hasNextPage", "hasPreviousPage").containsExactly(true, false);
        });
    }

    @Test
    void filmsConnection_firstZero_returnsEmptyPageWithoutError() {
        // first: 0 stays valid (the clamp fires only below zero): an empty page whose hasNextPage is
        // still computable from the limit+1 probe row.
        Map<String, Object> data = execute(
            "{ filmsConnection(first: 0) { nodes { title } pageInfo { hasNextPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnection", as(MAP));
        conn.extractingByKey("nodes", as(LIST)).isEmpty();
        conn.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", true);
    }

    @Test
    void filmsConnection_backward_returnsLastNFilms() {
        // `last` with no cursor addresses the end of the connection, so which rows come back is a
        // property of the table rather than of the query. What the query decides is the rest: two
        // rows, still in the connection's ascending film_id order (the emitted CTE inverts the
        // ORDER BY to take the tail and then restores it), at the end of the walk.
        Map<String, Object> data = execute(
            "{ filmsConnection(last: 2) { nodes { filmId } pageInfo { hasNextPage hasPreviousPage } } }");
        var conn = assertThat(data).extractingByKey("filmsConnection", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .hasSize(2)
            .extracting(n -> (Integer) n.get("filmId"))
            .isSortedAccordingTo(java.util.Comparator.naturalOrder());
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasPreviousPage", true)
            .containsEntry("hasNextPage", false);
    }

    @Test
    void filmsConnection_backward_withBeforeCursor_returnsPrevPage() {
        // The before cursor comes off a forward page rather than off `last: 2`, which would address
        // the end of the table and hand this case a cursor into whatever rows another class had
        // inserted. Four rows forward from the start is cursor(4) whatever the table holds.
        Map<String, Object> forwardData = execute(
            "{ filmsConnection(first: 4) { pageInfo { endCursor } } }");
        String startCursor = assertThat(forwardData).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("pageInfo", as(MAP))
            .extractingByKey("endCursor", as(STRING))
            .isNotNull()
            .actual();

        // Paginate backwards before that cursor
        Map<String, Object> prevPageData = execute(
            "{ filmsConnection(last: 2, before: \"" + startCursor + "\") { nodes { title } } }");
        // "2 items before cursor(4)" in ascending order = items 2, 3: ACE GOLDFINGER, ADAPTATION HOLES.
        assertThat(prevPageData).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title"))
            .containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES");
    }

    // ===== filmsConnection / stores — totalCount =====

    @Test
    void filmsConnection_totalCount_returnsTotalRowCount() {
        // Structural FilmsConnection declares totalCount: Int; root fetcher builds its connection
        // with a count over (table, condition), so totalCount issues SELECT count(*) on demand.
        // filmsConnection takes no filter, so the exact number is a property of the table, not of
        // the query: the exact-count claim lives on the bounded sibling
        // filmsOrderedConnection_totalCount_underFilter_appliesSamePredicate. What is asserted here
        // is that the field is wired at all and counts rows rather than resolving null or zero.
        Map<String, Object> data = execute(
            "{ filmsConnection { totalCount } }");
        assertThat(data).extractingByKey("filmsConnection", as(MAP))
            .extractingByKey("totalCount", as(INTEGER))
            .isNotNull()
            .isGreaterThanOrEqualTo(SEEDED_FILM_IDS.size());
    }

    @Test
    void filmsOrderedConnection_totalCount_underFilter_appliesSamePredicate() {
        // SELECT count(*) is run with the same Condition the page query used; the rating filter
        // restricts the count to the 2 PG-rated films in the seed data.
        //
        // PG rather than G, and this is load-bearing: film.rating carries DEFAULT 'G', so every
        // film another class in this module inserts without naming a rating is G-rated and would
        // inflate a G-filtered count. No fixture sets rating explicitly, so PG bounds the count to
        // the seed. A writer that starts inserting PG films has to revisit this.
        Map<String, Object> data = execute(
            "{ filmsOrderedConnection(rating: PG, first: 1) { totalCount nodes { title } } }");
        var conn = assertThat(data).extractingByKey("filmsOrderedConnection", as(MAP));
        conn.containsEntry("totalCount", 2);
        conn.extractingByKey("nodes", as(LIST)).hasSize(1); // page-trimmed by first:1
    }

    @Test
    void synthesisedConnection_totalCount_returnsRowCount() {
        // `stores: [Store!]! @asConnection` synthesises QueryStoresConnection which always carries
        // totalCount: Int. Two stores are seeded.
        Map<String, Object> data = execute(
            "{ stores { totalCount } }");
        assertThat(data).extractingByKey("stores", as(MAP))
            .containsEntry("totalCount", 2);
    }

    // ===== filmsFaceted — @asFacet facet counts =====
    //
    // Seed ratings: PG (ACADEMY DINOSAUR), G (ACE GOLDFINGER), NC-17 (ADAPTATION HOLES),
    // G (AFFAIR PREJUDICE), PG (AGENT TRUMAN); lengths 86, 48, 50, 117, 169. Each facet's
    // counts apply the connection filter minus that facet's own predicate, so a selected
    // rating still shows its sibling ratings' counts. The aggregate runs as one UNION ALL;
    // each facet's entries are sorted after decode: count DESC, then the typed value's
    // natural order (Int numerically, enums in declaration order), NULL bucket last.

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> facetValues(Map<String, Object> data, String facetField) {
        var conn = (Map<String, Object>) data.get("filmsFaceted");
        var facets = (Map<String, Object>) conn.get("facets");
        return (List<Map<String, Object>>) facets.get(facetField);
    }

    @Test
    void filmsFaceted_noFacetFilter_countsMatchPlainAggregates() {
        // A facet count is a count, so the query bounds the base it counts. `extra.lengthIs` is a
        // non-facet filter field: it belongs to every facet arm's base predicate and to none of
        // their own predicates, so it bounds all arms alike without standing in for a facet. The
        // five values are the seeded films' lengths, and film.length has no default, so every film
        // another class in this module inserts carries NULL there and falls outside the bound.
        Map<String, Object> data = execute(
            "{ filmsFaceted(extra: {lengthIs: [48, 50, 86, 117, 169]}) "
            + "{ facets { rating { value count } length { value count } } } }");
        // SELECT rating, COUNT(*) FROM film GROUP BY rating — enum values surface as the
        // GraphQL enum (NC-17's SDL name is NC_17), counts DESC then enum declaration order.
        assertThat(facetValues(data, "rating"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("G", 2),
                org.assertj.core.groups.Tuple.tuple("PG", 2),
                org.assertj.core.groups.Tuple.tuple("NC_17", 1));
        // All five lengths are distinct (one bucket each), so the order IS the value order:
        // numerically ascending, because entries sort on the decoded Int, not its text cast.
        assertThat(facetValues(data, "length"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(48, 1),
                org.assertj.core.groups.Tuple.tuple(50, 1),
                org.assertj.core.groups.Tuple.tuple(86, 1),
                org.assertj.core.groups.Tuple.tuple(117, 1),
                org.assertj.core.groups.Tuple.tuple(169, 1));
    }

    @Test
    void filmsFaceted_filterOnOneFacet_ownCountsUnchanged_siblingRestricted() {
        // rating: [G] — the rating facet ignores its own predicate (still shows all ratings
        // with their global counts, so the user can pivot), while the length facet applies it
        // (only the two G films' lengths remain). The page itself is filtered as usual.
        Map<String, Object> data = execute("""
            { filmsFaceted(filter: { rating: [G] },
                           extra: {lengthIs: [48, 50, 86, 117, 169]}) {
                facets { rating { value count } length { value count } }
                nodes { title }
            } }""");
        assertThat(facetValues(data, "rating"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("G", 2),
                org.assertj.core.groups.Tuple.tuple("PG", 2),
                org.assertj.core.groups.Tuple.tuple("NC_17", 1));
        assertThat(facetValues(data, "length"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(48, 1),
                org.assertj.core.groups.Tuple.tuple(117, 1));
        assertThat(data).extractingByKey("filmsFaceted", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title"))
            .containsExactly("ACE GOLDFINGER", "AFFAIR PREJUDICE");
    }

    @Test
    void filmsFaceted_multipleFacetsFiltered_eachIgnoresOnlyItsOwnPredicate() {
        // rating: [G] AND length: [86] — the rating facet applies only the length predicate
        // (film 1, length 86, is PG), the length facet applies only the rating predicate
        // (the two G films' lengths). Seeded, no film matches both, so the page is empty while the
        // facets still show where to pivot: PG 1, and 48 1 and 117 1. Other classes may commit
        // films of their own, rated G unless they say otherwise, with any length, so each answer
        // is held to the same read in the same snapshot, and to the seeded buckets it must hold.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot, """
                { filmsFaceted(filter: { rating: [G], length: [86] }) {
                    facets { rating { value count } length { value count } }
                    nodes { title }
                } }""");
            var ratings = buckets(facetValues(data, "rating"));
            assertThat(ratings).containsExactlyElementsOf(bucketsIn(snapshot, """
                select replace(f.rating::text, '-', '_'), count(*) from film f
                where f.length = 86 and f.rating is not null
                group by f.rating order by 2 desc, f.rating"""));
            assertThat(ratings).extracting(t -> t.toList().get(0)).contains("PG");
            var lengths = buckets(facetValues(data, "length"));
            assertThat(lengths).containsExactlyElementsOf(bucketsIn(snapshot, """
                select f.length::int, count(*) from film f
                where f.rating = 'G' and f.length is not null
                group by f.length order by 2 desc, 1"""));
            assertThat(lengths).extracting(t -> t.toList().get(0)).contains(48, 117);
            assertThat(data).extractingByKey("filmsFaceted", as(MAP))
                .extractingByKey("nodes", as(list(Map.class)))
                .extracting(n -> n.get("title"))
                .containsExactlyElementsOf(snapshot.fetch(
                    "select title from film where rating = 'G' and length = 86 order by film_id").getValues(0, String.class))
                .doesNotContainAnyElementsOf(SEEDED_FILM_TITLES);
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "filmsNumberedByArgument | number: [1, 2, 3]",
        "filmsNumberedByInput    | extra: {number: [1, 2, 3]}"})
    @SuppressWarnings("unchecked")
    void aFilterSharingAFacetsName_isItsOwnFilterAndRestrictsTheFacet(String field, String byId) {
        // The facet number is the length and the other number the id: of films 1, 2 and 3, whose
        // lengths are 86, 48 and 50, the page keeps the one of length 48. The number facet leaves its
        // own predicate out and keeps the other's, so it counts all three; length keeps both.
        Map<String, Object> data = execute("{ " + field + "(filter: {number: [48, 117]}, " + byId + ") {"
            + " facets { number { value count } length { value count } } nodes { title } } }");
        var connection = (Map<String, Object>) data.get(field);
        var facets = (Map<String, Object>) connection.get("facets");
        assertThat((List<Map<String, Object>>) facets.get("number"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(48, 1),
                org.assertj.core.groups.Tuple.tuple(50, 1),
                org.assertj.core.groups.Tuple.tuple(86, 1));
        assertThat((List<Map<String, Object>>) facets.get("length"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple(48, 1));
        assertThat((List<Map<String, Object>>) connection.get("nodes"))
            .extracting(n -> n.get("title"))
            .containsExactly("ACE GOLDFINGER");
    }

    @Test
    void filmsFaceted_nonFacetFilterInSameArg_restrictsEveryFacet() {
        // title is a plain (non-facet) filter field on the same input as the facets: it belongs
        // to every facet arm's base predicate, never to any facet's own fragment. This case also
        // exercises the lifted-local base-fragment shape at runtime (two retained non-facet
        // params share the `filter` outer arg, the finding-1 compile break).
        Map<String, Object> data = execute("""
            { filmsFaceted(filter: { title: ["ACE GOLDFINGER"] }) {
                facets { rating { value count } length { value count } }
            } }""");
        assertThat(facetValues(data, "rating"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple("G", 1));
        assertThat(facetValues(data, "length"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple(48, 1));
    }

    @Test
    void filmsFaceted_siblingArgFilterOverTheFacetsColumn_isBaseNotOwnPredicate() {
        // extra.lengthIs rides a second argument and binds the SAME column as the length facet:
        // filter-minus-self subtracts the facet's own FIELD, not every predicate over its column,
        // so extra.lengthIs stays in every arm's base and the length facet is restricted by it
        // too (86 is not the facet's own predicate). The finding-2 shape (a
        // same-NAMED filter on a sibling arg) is resolved as a build-time rejection instead,
        // since the generated condition method cannot key two same-named parameters; suppression
        // additionally matches on (argument, field) identity as defence in depth.
        Map<String, Object> data = execute("""
            { filmsFaceted(extra: { lengthIs: [86] }) {
                facets { rating { value count } length { value count } }
            } }""");
        assertThat(facetValues(data, "rating"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple("PG", 1));
        assertThat(facetValues(data, "length"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple(86, 1));
    }

    @Test
    void filmsFaceted_nullableFacet_preservesTheNullBucket() {
        // original_language_id is NULL for film 4 alone among the seeded films; the
        // nullable-element facet preserves that NULL group as its own bucket beside the three
        // languages, and the decoded value round-trips as null.
        // The non-facet `extra.lengthIs` bound keeps the bucket's count about the seeded films
        // rather than about every film in the table; see
        // filmsFaceted_noFacetFilter_countsMatchPlainAggregates.
        Map<String, Object> data = execute(
            "{ filmsFaceted(extra: {lengthIs: [48, 50, 86, 117, 169]}) "
            + "{ facets { originalLanguage { value count } } } }");
        assertThat(facetValues(data, "originalLanguage"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(1, 1),
                org.assertj.core.groups.Tuple.tuple(2, 2),
                org.assertj.core.groups.Tuple.tuple(3, 1),
                org.assertj.core.groups.Tuple.tuple(null, 1));
    }

    @Test
    void filmsFaceted_nonNullFacet_scrubsTheNullGroup() {
        // The non-null-element facet over the same column appends AND col IS NOT NULL to its
        // arm, so no NULL key can reach the non-null value field: film 4's NULL group is scrubbed
        // and only the three languages come back, with no GraphQL errors (execute() asserts
        // none). The extra.lengthIs bound keeps the counts about the seeded films.
        Map<String, Object> data = execute(
            "{ filmsFaceted(extra: {lengthIs: [48, 50, 86, 117, 169]}) "
            + "{ facets { originalLanguageRequired { value count } } } }");
        assertThat(facetValues(data, "originalLanguageRequired"))
            .extracting(v -> v.get("value"), v -> v.get("count"))
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(1, 1),
                org.assertj.core.groups.Tuple.tuple(2, 2),
                org.assertj.core.groups.Tuple.tuple(3, 1));
    }

    @Test
    void filmsFaceted_selectionGate_selectedFacetResolvesAlone() {
        Map<String, Object> data = execute(
            "{ filmsFaceted { facets { rating { value count } } } }");
        assertThat(facetValues(data, "rating")).hasSize(3);
    }

    // ===== @asFacet through @reference: facet counts over a joined table =====
    //
    // Seed: Lethbridge (United States; addresses 1 and 3 in Alberta, 4 in Tasmania), Rome
    // (Italy; address 2 in Lazio), Tokyo (Japan; no address). Film casts: film 1 GUINESS and
    // WAHLBERG, film 2 GUINESS and CHASE, film 3 GUINESS, film 4 WAHLBERG, film 5 CHASE (first
    // names PENELOPE GUINESS, NICK WAHLBERG, ED CHASE). film_actor holds seven rows. Each count is
    // the number of root rows selecting that value alone returns, so a path that fans out counts
    // distinct roots, and a facet's counts may sum past the root count.

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> facetValues(Map<String, Object> data, String connection,
            String facetField) {
        var conn = (Map<String, Object>) data.get(connection);
        var facets = (Map<String, Object>) conn.get("facets");
        return (List<Map<String, Object>>) facets.get(facetField);
    }

    /** A film joined through {@code film_actor} to its actors, as {@code f}, {@code fa} and {@code a}. */
    private static final String CAST_JOIN = """
        from film f
        join film_actor fa on fa.film_id = f.film_id
        join actor a on a.actor_id = fa.actor_id""";

    /**
     * The buckets {@code sql} answers, read on {@code snapshot}: each row a value and its count, in
     * the facets' own order. For holding a facet's buckets to the aggregate it means, read in the
     * same snapshot as the request.
     */
    private static List<org.assertj.core.groups.Tuple> bucketsIn(DSLContext snapshot, String sql) {
        return snapshot.fetch(sql).stream()
            .map(r -> org.assertj.core.groups.Tuple.tuple(r.get(0), ((Number) r.get(1)).intValue()))
            .toList();
    }

    private static List<org.assertj.core.groups.Tuple> buckets(List<Map<String, Object>> values) {
        return values.stream()
            .map(v -> org.assertj.core.groups.Tuple.tuple(v.get("value"), v.get("count")))
            .toList();
    }

    /**
     * The district buckets over the seeded addresses only. {@code AddressRecordService.upsertAddress},
     * exercised elsewhere in this class, inserts a Lethbridge address in "fixture district" that
     * outlives its test, so whether that bucket exists depends on test order; each seeded bucket's
     * count is unaffected by it.
     */
    private static List<org.assertj.core.groups.Tuple> seededDistricts(Map<String, Object> data) {
        return buckets(facetValues(data, "citiesFaceted", "district").stream()
            .filter(v -> List.of("Alberta", "Lazio", "Tasmania").contains(v.get("value")))
            .toList());
    }

    @Test
    void citiesFaceted_referenceFacets_countDistinctCities() {
        // district crosses city -> address, which fans out: Lethbridge's two Alberta addresses
        // count it once, where count(*) over the join would say 2. Tokyo has no address, so it
        // sits in no district bucket, just as no district filter value selects it.
        Map<String, Object> data = execute(
            "{ citiesFaceted { facets { country { value count } district { value count } } } }");
        assertThat(buckets(facetValues(data, "citiesFaceted", "country"))).containsExactly(
            org.assertj.core.groups.Tuple.tuple("Italy", 1),
            org.assertj.core.groups.Tuple.tuple("Japan", 1),
            org.assertj.core.groups.Tuple.tuple("United States", 1));
        assertThat(seededDistricts(data)).containsExactly(
            org.assertj.core.groups.Tuple.tuple("Alberta", 1),
            org.assertj.core.groups.Tuple.tuple("Lazio", 1),
            org.assertj.core.groups.Tuple.tuple("Tasmania", 1));
    }

    @Test
    void citiesFaceted_filterOnOneReferenceFacet_ownCountsUnchanged_siblingRestricted() {
        Map<String, Object> data = execute("""
            { citiesFaceted(filter: { country: ["United States"] }) {
                facets { country { value count } district { value count } }
            } }""");
        assertThat(buckets(facetValues(data, "citiesFaceted", "country"))).containsExactly(
            org.assertj.core.groups.Tuple.tuple("Italy", 1),
            org.assertj.core.groups.Tuple.tuple("Japan", 1),
            org.assertj.core.groups.Tuple.tuple("United States", 1));
        assertThat(seededDistricts(data)).containsExactly(
            org.assertj.core.groups.Tuple.tuple("Alberta", 1),
            org.assertj.core.groups.Tuple.tuple("Tasmania", 1));
    }

    @Test
    void citiesFaceted_bucketValueRoundTrips_toExactlyItsCount() {
        Map<String, Object> data = execute("""
            { citiesFaceted(filter: { district: ["Alberta"] }) {
                facets { country { value count } }
                nodes { cityName }
            } }""");
        assertThat(data).extractingByKey("citiesFaceted", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("cityName"))
            .containsExactly("Lethbridge");
        assertThat(buckets(facetValues(data, "citiesFaceted", "country"))).containsExactly(
            org.assertj.core.groups.Tuple.tuple("United States", 1));
    }

    @Test
    void filmsFaceted_junctionReferenceFacet_countsFilmsPerActor() {
        // Bounded to seeded films 1 and 2 by length (see filmsFaceted_noFacetFilter_countsMatchPlainAggregates).
        // Other classes may commit cast rows into those films, and films of their own with any
        // length, so the buckets are held to the same aggregate read in the same snapshot, and to
        // the seeded names. Seeded alone they are GUINESS 2, CHASE 1, WAHLBERG 1: the counts sum to
        // four over two films, since a film with two actors is in two buckets.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot,
                "{ filmsFaceted(extra: {lengthIs: [86, 48]}) "
                + "{ facets { actor { value count } } } }");
            var counted = buckets(facetValues(data, "filmsFaceted", "actor"));
            assertThat(counted).containsExactlyElementsOf(bucketsIn(snapshot, """
                select a.last_name, count(distinct f.film_id)
                %s
                where f.length in (86, 48)
                group by a.last_name order by 2 desc, a.last_name collate "C"
                """.formatted(CAST_JOIN)));
            assertThat(counted).extracting(t -> t.toList().get(0)).contains("GUINESS", "CHASE", "WAHLBERG");
        });
    }

    @Test
    void filmsFaceted_junctionReferenceFacet_restrictedBySiblingFacet() {
        // Bounded to films 1 and 2 by length; of those only film 2 is rated G, so seeded alone the
        // buckets are CHASE 1, GUINESS 1. Other classes may commit cast rows into film 2, and films
        // of their own (rated G unless they say otherwise) with any length, so the buckets are held
        // to the same aggregate read in the same snapshot, and to the seeded names.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot, """
                { filmsFaceted(filter: { rating: [G] }, extra: {lengthIs: [86, 48]}) {
                    facets { actor { value count } }
                } }""");
            var counted = buckets(facetValues(data, "filmsFaceted", "actor"));
            assertThat(counted).containsExactlyElementsOf(bucketsIn(snapshot, """
                select a.last_name, count(distinct f.film_id)
                %s
                where f.length in (86, 48) and f.rating = 'G'
                group by a.last_name order by 2 desc, a.last_name collate "C"
                """.formatted(CAST_JOIN)));
            assertThat(counted).extracting(t -> t.toList().get(0)).contains("CHASE", "GUINESS");
        });
    }

    @Test
    void filmsFaceted_junctionReferenceFacet_bucketValueRoundTrips() {
        Map<String, Object> data = execute("""
            { filmsFaceted(filter: { actor: ["CHASE"] }, extra: {lengthIs: [48, 169]}) {
                facets { rating { value count } }
                nodes { title }
            } }""");
        assertThat(data).extractingByKey("filmsFaceted", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title"))
            .containsExactly("ACE GOLDFINGER", "AGENT TRUMAN");
        assertThat(buckets(facetValues(data, "filmsFaceted", "rating"))).containsExactly(
            org.assertj.core.groups.Tuple.tuple("G", 1),
            org.assertj.core.groups.Tuple.tuple("PG", 1));
    }

    @Test
    void filmsFaceted_conditionJoinHopFacet_countsAndRoundTrips() {
        // Length bounds keep the read to films 1 and 2 for the counts, films 1 and 4 for the NICK
        // filter. Other classes may commit cast rows into those films, and films of their own with
        // any length, so each answer is held to the same aggregate read in the same snapshot, and
        // to the seeded rows it must hold: seeded alone, the buckets are PENELOPE 2, ED 1, NICK 1,
        // the page films 1 and 4, and the ratings G 1, PG 1.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot,
                "{ filmsFaceted(extra: {lengthIs: [86, 48]}) "
                + "{ facets { actorFirstName { value count } } } }");
            var counted = buckets(facetValues(data, "filmsFaceted", "actorFirstName"));
            assertThat(counted).containsExactlyElementsOf(bucketsIn(snapshot, """
                select a.first_name, count(distinct f.film_id)
                %s
                where f.length in (86, 48)
                group by a.first_name order by 2 desc, a.first_name collate "C"
                """.formatted(CAST_JOIN)));
            assertThat(counted).extracting(t -> t.toList().get(0)).contains("PENELOPE", "ED", "NICK");

            Map<String, Object> picked = executeOn(snapshot, """
                { filmsFaceted(filter: { actorFirstName: ["NICK"] }, extra: {lengthIs: [86, 117]}) {
                    facets { rating { value count } }
                    nodes { filmId }
                } }""");
            var castsNick = """
                from film f
                where f.length in (86, 117)
                  and exists (select 1 from film_actor fa join actor a on a.actor_id = fa.actor_id
                              where fa.film_id = f.film_id and a.first_name = 'NICK')
                """;
            var filmIds = assertThat(picked).extractingByKey("filmsFaceted", as(MAP))
                .extractingByKey("nodes", as(list(Map.class)))
                .extracting(n -> n.get("filmId"));
            filmIds.containsExactlyElementsOf(snapshot.fetch("select f.film_id " + castsNick + " order by f.film_id")
                .getValues(0, Integer.class));
            filmIds.containsSubsequence(1, 4);
            assertThat(buckets(facetValues(picked, "filmsFaceted", "rating"))).containsExactlyElementsOf(bucketsIn(snapshot,
                "select replace(f.rating::text, '-', '_'), count(*) " + castsNick
                    + " and f.rating is not null group by f.rating order by 2 desc, f.rating"));
        });
    }

    @Test
    void filmsFaceted_hopConditionFacet_conditionNarrowsTheJoin() {
        // The hop's condition keeps actors not named ED, so ED CHASE never joins and no CHASE
        // bucket appears; without it CHASE 1 would. The filter honours the same condition.
        // Counts are bounded to films 1 and 2 by length; other classes may commit cast rows into
        // those films, and films of their own with any length, so each answer is held to the same
        // read in the same snapshot, condition included, and to the seeded rows: seeded alone the
        // buckets are GUINESS 2 and WAHLBERG 1, and the page is empty. ED CHASE is cast in film 2,
        // so a facet that dropped the condition would answer a CHASE bucket the read does not.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot,
                "{ filmsFaceted(extra: {lengthIs: [86, 48]}) "
                + "{ facets { castExceptEd { value count } } } }");
            var counted = buckets(facetValues(data, "filmsFaceted", "castExceptEd"));
            assertThat(counted).containsExactlyElementsOf(bucketsIn(snapshot, """
                select a.last_name, count(distinct f.film_id)
                %s
                where f.length in (86, 48) and a.first_name <> 'ED'
                group by a.last_name order by 2 desc, a.last_name collate "C"
                """.formatted(CAST_JOIN)));
            assertThat(counted).extracting(t -> t.toList().get(0)).contains("GUINESS", "WAHLBERG");

            Map<String, Object> picked = executeOn(snapshot, """
                { filmsFaceted(filter: { castExceptEd: ["CHASE"] }, extra: {lengthIs: [48, 50, 86, 117, 169]}) {
                    nodes { title }
                } }""");
            assertThat(picked).extractingByKey("filmsFaceted", as(MAP))
                .extractingByKey("nodes", as(list(Map.class)))
                .extracting(n -> n.get("title"))
                .containsExactlyElementsOf(snapshot.fetch("""
                    select distinct f.film_id, f.title
                    %s
                    where f.length in (48, 50, 86, 117, 169) and a.last_name = 'CHASE' and a.first_name <> 'ED'
                    order by f.film_id""".formatted(CAST_JOIN)).getValues(1, String.class))
                .doesNotContainAnyElementsOf(SEEDED_FILM_TITLES);
        });
    }

    @Test
    void filmActorsFaceted_compositeKeyRoot_countsDistinctOverBothKeyColumns() {
        // The facet counts the whole film_actor table, which other classes may commit rows of their
        // own into, a seeded actor in a seeded film included. So each seeded title's bucket is held
        // to what filtering on that title returns in the same snapshot, and that page to the seeded
        // pairs it must and must not hold. Films 1 and 2 each seed two pairs under one title, so
        // their buckets count at least two: a count over the film column alone would say one.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot,
                "{ filmActorsFaceted { facets { filmTitle { value count } } } }");
            java.util.Map<Object, Object> counts = new java.util.HashMap<>();
            for (var b : facetValues(data, "filmActorsFaceted", "filmTitle")) {
                if (SEEDED_FILM_TITLES.contains(b.get("value"))) counts.put(b.get("value"), b.get("count"));
            }
            assertThat(counts).containsOnlyKeys(SEEDED_FILM_TITLES.toArray());
            for (int i = 0; i < SEEDED_FILM_TITLES.size(); i++) {
                String title = SEEDED_FILM_TITLES.get(i);
                int filmId = SEEDED_FILM_IDS.get(i);
                Map<String, Object> picked = executeOn(snapshot,
                    "{ filmActorsFaceted(filter: { filmTitle: [\"" + title + "\"] }) { nodes { filmId actorId } } }");
                var pairs = ((List<Map<String, Object>>) ((Map<String, Object>) picked.get("filmActorsFaceted"))
                    .get("nodes")).stream().map(n -> tuple(n.get("filmId"), n.get("actorId"))).toList();
                assertThat(pairs).as(title)
                    .containsAll(SEEDED_CASTS.get(filmId).stream().map(a -> tuple(filmId, a)).toList());
                SEEDED_CASTS.forEach((otherFilm, cast) -> {
                    if (otherFilm != filmId) {
                        assertThat(pairs).as(title)
                            .doesNotContainAnyElementsOf(cast.stream().map(a -> tuple(otherFilm, a)).toList());
                    }
                });
                assertThat(counts.get(title)).as(title).isEqualTo(pairs.size());
            }
            assertThat((Integer) counts.get("ACADEMY DINOSAUR")).isGreaterThanOrEqualTo(2);
            assertThat((Integer) counts.get("ACE GOLDFINGER")).isGreaterThanOrEqualTo(2);
        });
    }

    // ===== filmsOrderedConnection — dynamic ordering pagination =====

    @Test
    void filmsOrderedConnection_defaultOrder_paginatesById() {
        Map<String, Object> data = execute(
            "{ filmsOrderedConnection(first: 2) { nodes { filmId title } } }");
        assertThat(data).extractingByKey("filmsOrderedConnection", as(MAP))
            .extractingByKey("nodes", as(list(Map.class)))
            .hasSize(2)
            .extracting(n -> n.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
    }

    @Test
    void filmsOrderedConnection_orderByTitle_paginatesAlphabetically() {
        // Read off the seeded rows' relative positions in an untrimmed walk. A `first: 3` page is
        // not the seed's page once another class inserts a film whose title sorts ahead of it, and
        // any title starting 'A' followed by a space or a letter below 'C' is a short reach from
        // ACADEMY DINOSAUR.
        //
        // Worth knowing what this case can and cannot separate: the seed's titles happen to be in
        // the same order as its film_ids, so an authored TITLE order and the primary-key default
        // produce the same sequence over the seeded rows. What is pinned here is that the authored
        // `order:` argument resolves and runs, and that the rows come back alphabetically; telling
        // title order apart from id order would need a seed whose two orders disagree.
        Map<String, Object> data = execute(
            "{ filmsOrderedConnection(order: {field: TITLE, direction: ASC}) { nodes { title } } }");
        assertThat(seededTitlesInOrder(nodesOf(data, "filmsOrderedConnection")))
            .containsExactlyElementsOf(SEEDED_FILM_TITLES);
    }

    @Test
    void filmsOrderedConnection_filterPlusOrderPlusPagination_combinesAllThree() {
        // Exercises buildFilters + buildOrderBySpec + buildPaginationSpec on one field.
        // Seed data: two PG-rated films — ACADEMY DINOSAUR, AGENT TRUMAN.
        //
        // PG rather than G, for the reason its two siblings give: film.rating carries DEFAULT 'G',
        // so a G filter bounds nothing against the films other classes insert, and a page trimmed
        // to one row out of an unbounded set is not this query's row.
        Map<String, Object> data = execute(
            "{ filmsOrderedConnection(rating: PG, order: {field: TITLE, direction: ASC}, first: 1) { " +
            "nodes { title } pageInfo { hasNextPage } } }");
        var conn = assertThat(data).extractingByKey("filmsOrderedConnection", as(MAP));
        conn.extractingByKey("nodes", as(list(Map.class)))
            .extracting(n -> n.get("title")).containsExactly("ACADEMY DINOSAUR");
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true);
    }

    @Test
    void filmsOrderedConnection_orderByTitle_cursorNavigation() {
        // The whole walk in pages of two rather than a peek at page 2, because which titles fall on
        // a given page is not this query's doing: a film another class inserts sorts wherever its
        // title puts it, and shifts every page after that point. What the query decides is that the
        // title-keyed seek composes across page boundaries, and the seeded rows arriving exactly
        // once each and in order is what says so. A seek that dropped or repeated a row at a
        // boundary fails this; two pages of it might not.
        var titles = new java.util.ArrayList<Map<String, Object>>();
        String after = null;
        Map<String, Object> pageInfo;
        int pages = 0;
        do {
            String args = "order: {field: TITLE, direction: ASC}, first: 2"
                + (after == null ? "" : ", after: \"" + after + "\"");
            Map<String, Object> data = execute(
                "{ filmsOrderedConnection(" + args + ") { nodes { title } "
                + "pageInfo { endCursor hasNextPage } } }");
            var conn = (Map<String, Object>) data.get("filmsOrderedConnection");
            titles.addAll((List<Map<String, Object>>) conn.get("nodes"));
            pageInfo = (Map<String, Object>) conn.get("pageInfo");
            after = (String) pageInfo.get("endCursor");
        } while (Boolean.TRUE.equals(pageInfo.get("hasNextPage")) && ++pages < 100);

        assertThat(pages)
            .as("the walk crossed at least one page boundary, which is what the seek is for")
            .isGreaterThanOrEqualTo(1);
        assertThat(seededTitlesInOrder(titles))
            .as("every seeded row arrives exactly once, in title order, across the page boundaries")
            .containsExactlyElementsOf(SEEDED_FILM_TITLES);
    }

    // ===== G5 inline TableField — single-hop FK =====

    @Test
    void inlineTableField_singleHopFk_returnsNestedRecord() {
        // Customer 1 is in store 1, with address_id=1 → '47 MySakila Drive'
        Map<String, Object> data = execute(
            "{ customerById(customer_id: [\"1\"], store_id: \"1\") { customerId address { addressId address } } }");
        assertThat(data).extractingByKey("customerById", as(LIST))
            .hasSize(1)
            .first(as(MAP)).extractingByKey("address", as(MAP))
            .isNotNull()
            .containsEntry("addressId", 1)
            .containsEntry("address", "47 MySakila Drive");
    }

    // ===== G5 inline TableField — multi-hop FK =====

    @Test
    void inlineTableField_multiHopFk_walksTwoFkHops() {
        // customer 1, store 1, address 1 '47 MySakila Drive'; customer 2, store 1, address 2.
        Map<String, Object> data = execute(
            "{ customerById(customer_id: [\"1\", \"2\"], store_id: \"1\") { customerId storeAddress { address } } }");
        assertThat(data).extractingByKey("customerById", as(list(Map.class)))
            .hasSize(2)
            .filteredOn(c -> Integer.valueOf(1).equals(c.get("customerId")))
            .singleElement(as(MAP))
            .extractingByKey("storeAddress", as(MAP))
            .containsEntry("address", "47 MySakila Drive");
    }

    // ===== G5 inline TableField — single-hop FK, list cardinality =====

    @Test
    void inlineTableField_listCardinality_returnsAllChildren() {
        // Store 1 holds customers 1, 2, 4. Store 2 holds 3, 5. Order by customer_id (PK).
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1]) { storeId customers { customerId firstName } } }");
        assertThat(data).extractingByKey("storeById", as(LIST))
            .hasSize(1)
            .first(as(MAP)).extractingByKey("customers", as(list(Map.class)))
            .extracting(c -> c.get("customerId"))
            .containsExactly(1, 2, 4);
    }

    // ===== G5 inline TableField — self-referential recursion =====

    @Test
    void inlineTableField_selfRef_depth2_recursionTerminatesOnSelectionSet() {
        // Category tree:
        //   Genre (id=1)
        //   └── Action (id=2)
        //       └── Thriller (id=5)
        // Depth-2 query: start at Thriller, walk parent → parent. Verifies end-to-end that
        // recursion terminates on client selection depth.
        Map<String, Object> data = execute(
            "{ categoryById(category_id: [5]) { name parent { name parent { name } } } }");
        var thriller = assertThat(data).extractingByKey("categoryById", as(LIST))
            .hasSize(1)
            .first(as(MAP));
        thriller.containsEntry("name", "Thriller");
        thriller.extractingByKey("parent", as(MAP))
            .containsEntry("name", "Action")
            .extractingByKey("parent", as(MAP))
            .containsEntry("name", "Genre");
    }

    @Test
    void inlineTableField_selfRef_listCardinality_returnsChildren() {
        // Genre (id=1) has children: Action, Animation, Comedy (ids 2, 3, 4).
        Map<String, Object> data = execute(
            "{ categoryById(category_id: [1]) { name children { name } } }");
        var genre = assertThat(data).extractingByKey("categoryById", as(LIST))
            .hasSize(1)
            .first(as(MAP));
        genre.containsEntry("name", "Genre");
        genre.extractingByKey("children", as(list(Map.class)))
            .extracting(c -> c.get("name"))
            .containsExactly("Action", "Animation", "Comedy");
    }

    @Test
    void inlineTableField_selfRef_nonRootCategory_hasNoChildren() {
        // Thriller (id=5) is a leaf — children list is empty.
        Map<String, Object> data = execute(
            "{ categoryById(category_id: [5]) { name children { name } } }");
        assertThat(data).extractingByKey("categoryById", as(LIST))
            .first(as(MAP))
            .extractingByKey("children", as(LIST)).isEmpty();
    }

    @Test
    void inlineTableField_selfRef_optionalParent_nullable() {
        // Genre (id=1) has no parent — parent is null.
        Map<String, Object> data = execute(
            "{ categoryById(category_id: [1]) { name parent { name } } }");
        assertThat(data).extractingByKey("categoryById", as(LIST))
            .first(as(MAP))
            .extractingByKey("parent").isNull();
    }

    // ===== inline lookup-keyed child (Film.actors via film_actor junction) =====

    @Test
    void inlineLookupTableField_returnsMatchingActors() {
        // Film 1 (ACADEMY DINOSAUR) cast: PENELOPE (id=1), NICK (id=2).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { actors(actor_id: [1, 2]) { actorId firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactly("PENELOPE", "NICK");
    }

    @Test
    void inlineLookupTableField_preservesInputOrder() {
        // Input [2, 1] should return NICK before PENELOPE.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { actors(actor_id: [2, 1]) { firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactly("NICK", "PENELOPE");
    }

    @Test
    void inlineLookupTableField_actorNotInFilm_answersNullAtItsPosition() {
        // The film's cast: actors 1, 2. Actor 3 (ED) is not in it, so his key reaches no row from
        // this film and holds null at its position.
        int film = ownFilm(1, 2);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"" + film + "\"]) { actors(actor_id: [1, 3]) { firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a == null ? null : a.get("firstName")).containsExactly("PENELOPE", null);
    }

    @Test
    void inlineLookupTableField_repeatedKey_answersEachPosition() {
        // A key is answered at each of its positions, never deduplicated.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { actors(actor_id: [2, 1, 2]) { firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactly("NICK", "PENELOPE", "NICK");
    }

    @Test
    void inlineLookupTableField_emptyInput_returnsEmpty() {
        // The lookup side of the fetch/lookup empty-list divergence. On a lookup field the
        // input rows ARE the FROM-side of a VALUES…JOIN, so [] is an empty join domain (0 rows),
        // not "no filter". This stays empty even as fetch-path list-IN filters drop [] to
        // noCondition (see filmsConnectionByOptionalIds_idsEmptyList_paginatesFullTableAndCountsAll).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { actors(actor_id: []) { firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(LIST)).isEmpty();
    }

    @Test
    void inlineLookupTableField_nullInput_returnsEmpty() {
        // actor_id is optional; omitting it should short-circuit to an empty list (n=0 path).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { actors { firstName } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP)).extractingByKey("actors", as(LIST)).isEmpty();
    }

    @Test
    void inlineLookupTableField_acrossMultipleParents_perFilmPositions() {
        // Film 1 cast: PENELOPE (1), NICK (2). Film 2 cast: PENELOPE (1), ED (3). The two films
        // are the test's own, cast the same way (castTwins).
        // Same input [1, 3] on both: film 1 answers PENELOPE and null; film 2 answers both.
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actors(actor_id: [1, 3]) { firstName } } }");
        var films = assertThat(data).extractingByKey("filmById", as(list(Map.class))).hasSize(2);

        var film1 = films.element(0, as(MAP)).containsEntry("filmId", twins.one());
        film1.extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a == null ? null : a.get("firstName")).containsExactly("PENELOPE", null);

        var film2 = films.element(1, as(MAP)).containsEntry("filmId", twins.two());
        film2.extractingByKey("actors", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactly("PENELOPE", "ED");
    }

    // ===== @splitQuery Batched(Lookup)TableField DataLoader fan-out =====

    @Test
    void splitTableField_singleParent_returnsItsChildren() {
        // Language.films — language 1 has films 1-5 seeded.
        Map<String, Object> data = execute(
            "{ languageByKey(language_id: [1]) { languageId films { filmId } } }");
        assertThat(data).extractingByKey("languageByKey", as(LIST))
            .hasSize(1)
            .first(as(MAP)).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    void splitTableField_multipleParents_scatterPerParent() {
        // languages 1, 2, 3 — only language 1 has films in the seed. DataLoader batches the
        // three parent lookups into one SQL round-trip; the scatter correctly assigns all
        // films to language 1 and empty lists to languages 2 and 3 (no cross-contamination).
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ languageByKey(language_id: [1, 2, 3]) { languageId films { filmId } } }");
        // Expect 2 JDBC round-trips: 1 for languageByKey root + 1 batched for films. An
        // unbatched scatter would fire 1 + N=3 = 4. This is the primary proof that the
        // DataLoader fan-in works — the value assertions below only prove scatter correctness.
        assertThat(QUERY_COUNT.get()).isEqualTo(2);

        var langs = assertThat(data).extractingByKey("languageByKey", as(list(Map.class))).hasSize(3);
        langs.filteredOn(l -> Integer.valueOf(1).equals(l.get("languageId")))
            .singleElement(as(MAP))
            .extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsAll(SEEDED_FILM_IDS);
        langs.filteredOn(l -> Integer.valueOf(2).equals(l.get("languageId")))
            .singleElement(as(MAP))
            .extractingByKey("films", as(LIST)).isEmpty();
        langs.filteredOn(l -> Integer.valueOf(3).equals(l.get("languageId")))
            .singleElement(as(MAP))
            .extractingByKey("films", as(LIST)).isEmpty();
    }

    @Test
    void splitTableField_preservesParentInputOrder_scatterAlignsByIdx() {
        // Non-identity parent order: [3, 1, 2] — only language 1 has films. If the scatter
        // keyed children by parent-PK instead of __idx__, the films array would land on a
        // different slot than the language-1 slot. Asserts both (a) parent order preservation
        // from VALUES+JOIN on the root lookup, and (b) __idx__ scatter alignment on the child
        // DataLoader.
        Map<String, Object> data = execute(
            "{ languageByKey(language_id: [3, 1, 2]) { languageId films { filmId } } }");
        var langs = assertThat(data).extractingByKey("languageByKey", as(list(Map.class)));
        langs.extracting(l -> l.get("languageId")).containsExactly(3, 1, 2);
        langs.element(0, as(MAP)).extractingByKey("films", as(LIST)).isEmpty();
        langs.element(1, as(MAP)).extractingByKey("films", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsAll(SEEDED_FILM_IDS);
        langs.element(2, as(MAP)).extractingByKey("films", as(LIST)).isEmpty();
    }

    @Test
    void splitTableField_fkReferencesNonPkUniqueKey_returnsChildRows() {
        // SplitParent.tags (@splitQuery) whose FK split_parent_tag.parent_code references
        // split_parent.parent_code — a non-PK UNIQUE column, not the parent_id PK. The split-rows
        // fetcher must project parent_code (the FK's referenced column) into parentInput and
        // correlate on it; keyed by the parent PK instead, the correlation predicate references
        // an absent parentInput column, jOOQ resolves it to NULL, and every parent returns an
        // empty list. The seed gives ALPHA two tags and BETA one.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ splitParents { parentCode tags { tag } } }");
        // 2 round-trips: the splitParents root + one batched DataLoader fetch for tags. Proves the
        // batch fan-in still works while the per-parent scatter keys off the unique-key value.
        assertThat(QUERY_COUNT.get()).isEqualTo(2);

        var parents = assertThat(data).extractingByKey("splitParents", as(list(Map.class)));
        parents.filteredOn(p -> "ALPHA".equals(p.get("parentCode")))
            .singleElement(as(MAP))
            .extractingByKey("tags", as(list(Map.class)))
            .extracting(t -> t.get("tag"))
            // Order-sensitive now that the batched list carries its @defaultOrder, but this seed
            // stores the tags in key order, so it cannot fail on the sort alone; the biting
            // proof of the ordering contract is splitTableFieldList_honoursDefaultOrder_*.
            .containsExactly("a-one", "a-two");
        parents.filteredOn(p -> "BETA".equals(p.get("parentCode")))
            .singleElement(as(MAP))
            .extractingByKey("tags", as(list(Map.class)))
            .extracting(t -> t.get("tag"))
            .containsExactly("b-one");
    }

    @Test
    void splitTableFieldList_honoursDefaultOrder_onAKeylessTarget() {
        // The declared order of a list field holds wherever the rows are fetched from.
        // @splitQuery decides whether a child's rows ride the parent's statement or a batch of
        // their own; it is a fetch-strategy directive and does not change what the field returns.
        //
        // RoleHolder.roles is the population that cannot opt out: role_assignment has no primary
        // key, so the deterministic-order validator has no key to fall back on and compels
        // @defaultOrder on the field. The batch statement must therefore carry the sort. One
        // global ORDER BY suffices because the __idx__ scatter appends each row to its key's
        // bucket in fetch order, so the batch-wide sort reproduces the per-parent sort.
        //
        // The assertion can fail: the seed stores each holder's rows contradicting role_code
        // (holder 1 as ZETA, ALFA, MIKE), so an emission that drops the sort returns storage
        // order and these expectations reject it.
        Map<String, Object> data = execute("{ roleHolders { holderName roles { roleCode } } }");

        var holders = assertThat(data).extractingByKey("roleHolders", as(list(Map.class)));
        holders.element(0, as(MAP)).extractingByKey("roles", as(list(Map.class)))
            .extracting(r -> r.get("roleCode"))
            .containsExactly("ALFA", "MIKE", "ZETA");
        holders.element(1, as(MAP)).extractingByKey("roles", as(list(Map.class)))
            .extracting(r -> r.get("roleCode"))
            .containsExactly("BRAVO", "YOTA");
    }

    @Test
    void rootList_overAKeylessTable_readsInTheTableKey() {
        // role_assignment has no primary key, and Query.roleAssignments writes no order, so it is read
        // in #tableKey: holder_id, role_code, role_name. The seed stores each holder's rows against
        // role_code (holder 1 as ZETA, ALFA, MIKE), so an emission reading no order returns storage
        // order and this expectation rejects it.
        Map<String, Object> data = execute("{ roleAssignments { roleCode } }");

        assertThat(data).extractingByKey("roleAssignments", as(list(Map.class)))
            .extracting(r -> r.get("roleCode"))
            .containsExactly("ALFA", "MIKE", "ZETA", "BRAVO", "YOTA");
    }

    @Test
    void splitList_underAKeylessTable_isKeyedOnItsFirstHop() {
        // role_assignment has no primary key; RoleAssignment.peers goes to the holder and back, so its
        // batch is keyed on holder_id, the value each assignment holds: every assignment of a holder
        // reads that holder's assignments, in role_code order, and none of the other holder's.
        Map<String, Object> data = execute("{ roleAssignments { roleCode peers { roleCode } } }");

        var assignments = assertThat(data).extractingByKey("roleAssignments", as(list(Map.class)));
        assignments.extracting(r -> r.get("roleCode")).containsExactly("ALFA", "MIKE", "ZETA", "BRAVO", "YOTA");
        for (int i = 0; i < 3; i++) {
            assignments.element(i, as(MAP)).extractingByKey("peers", as(list(Map.class)))
                .extracting(r -> r.get("roleCode")).containsExactly("ALFA", "MIKE", "ZETA");
        }
        for (int i = 3; i < 5; i++) {
            assignments.element(i, as(MAP)).extractingByKey("peers", as(list(Map.class)))
                .extracting(r -> r.get("roleCode")).containsExactly("BRAVO", "YOTA");
        }
    }

    @Test
    void splitTableFieldList_underALookupKey_answersOnePositionPerKeyInKeyOrder() {
        // The @lookupKey sibling answers by position, not by its @defaultOrder: per holder one slot
        // per key, in key order, null where the key reaches none of that holder's rows, a repeated
        // key answered at each of its positions. Holder 1 stores ZETA, ALFA, MIKE and holder 2
        // BRAVO, YOTA, so key order contradicts both storage order and the declared sort.
        Map<String, Object> data = execute(
            "{ roleHolders { holderName "
                + "rolesByCode(role_code: [\"ZETA\", \"ALFA\", \"YOTA\", \"ZETA\"]) { roleCode } } }");

        var holders = assertThat(data).extractingByKey("roleHolders", as(list(Map.class)));
        holders.element(0, as(MAP)).extractingByKey("rolesByCode", as(list(Map.class)))
            .extracting(r -> r == null ? null : r.get("roleCode"))
            .containsExactly("ZETA", "ALFA", null, "ZETA");
        holders.element(1, as(MAP)).extractingByKey("rolesByCode", as(list(Map.class)))
            .extracting(r -> r == null ? null : r.get("roleCode"))
            .containsExactly(null, null, "YOTA", null);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_hop0ConditionFilter_appliesPerParentByParentPkGrain() {
        // SplitFilterParent.targetSplit is a single-cardinality @splitQuery whose hop-0
        // {key:, condition:} filter reads the parent's `include` column. Parents 1 and 2 point at
        // the SAME target row (target_id=1); the filter passes for parent 1 (include=true) and
        // fails for parent 2 (include=false). A slot-keyed batch would collapse both parents
        // onto key target_id=1 and hand them one shared verdict;
        // parent-PK keying (OnParentJoin) gives each its own. targetInline is the inline sibling —
        // asserting both proves the split form reproduces the inline form's per-parent rows exactly.
        Map<String, Object> data = execute(
            "{ splitFilterParents { parentId targetSplit { label } targetInline { label } } }");
        var parents = assertThat(data).extractingByKey("splitFilterParents", as(list(Map.class)));
        parents.filteredOn(p -> Integer.valueOf(1).equals(p.get("parentId")))
            .singleElement(as(MAP))
            .satisfies(
                p -> assertThat((Map<String, Object>) p.get("targetSplit"))
                    .as("filter passes for parent 1 → resolves the shared target")
                    .containsEntry("label", "shared-target"),
                p -> assertThat((Map<String, Object>) p.get("targetInline"))
                    .as("inline parity for parent 1")
                    .containsEntry("label", "shared-target"));
        parents.filteredOn(p -> Integer.valueOf(2).equals(p.get("parentId")))
            .singleElement(as(MAP))
            .satisfies(
                p -> assertThat(p.get("targetSplit"))
                    .as("filter fails for parent 2 → null despite sharing target_id=1 with parent 1")
                    .isNull(),
                p -> assertThat(p.get("targetInline"))
                    .as("inline parity for parent 2")
                    .isNull());
    }

    // ===== @splitQuery over a converter-backed domain key =====
    //
    // converter_campus.org_code -> converter_org.org_code is a BIGINT domain (org_code_domain)
    // whose jOOQ columns carry Converter<Long, String> (OrgCodeStringConverter), so the DataLoader
    // key is Row1<String> while the SQL type is the domain. The rows method's parent-input VALUES
    // cells must rebind each scalar at the column's Converter DataType; a raw key Field binds as
    // varchar and PostgreSQL rejects the correlation JOIN with "operator does not exist:
    // org_code_domain = character varying", nulling every child out.

    @SuppressWarnings("unchecked")
    @Test
    void splitSingle_converterBackedFkKey_bindsThroughConverterDataType() {
        // Single-cardinality parent-holds-FK: the reported Campus.organisasjon shape.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ converterCampuses { campusName organisation { orgName } } }");
        // 2 round-trips: converterCampuses root + one batched organisation fetch.
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        assertThat(data).extractingByKey("converterCampuses", as(list(Map.class)))
            .extracting(c -> c.get("campusName"),
                c -> ((Map<String, Object>) c.get("organisation")).get("orgName"))
            .containsExactly(
                tuple("Tromsø", "UiT"),
                tuple("Trondheim", "NTNU"),
                tuple("Gjøvik", "NTNU"));
    }

    @Test
    void splitList_converterBackedFkKey_bindsThroughConverterDataType() {
        // List-cardinality child-holds-FK over the same converter-backed key.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ converterOrgs { orgName campuses { campusName } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        var orgs = assertThat(data).extractingByKey("converterOrgs", as(list(Map.class)));
        orgs.filteredOn(o -> "UiT".equals(o.get("orgName")))
            .singleElement(as(MAP))
            .extractingByKey("campuses", as(list(Map.class)))
            .extracting(c -> c.get("campusName"))
            .containsExactly("Tromsø");
        orgs.filteredOn(o -> "NTNU".equals(o.get("orgName")))
            .singleElement(as(MAP))
            .extractingByKey("campuses", as(list(Map.class)))
            .extracting(c -> c.get("campusName"))
            .containsExactly("Trondheim", "Gjøvik");
    }

    // ===== Converter-diverged foreign key =====
    //
    // diverged_ref_child.org_code is plain bigint and escapes the type-selected forcedType, while
    // the converter_org.org_code it references is the org_code_domain that forcedType converts to
    // String. jOOQ therefore types the two ends of one foreign key as Field<Long> and
    // Field<String>, and a generated child.ORG_CODE.eq(parent.ORG_CODE) does not compile at all.
    // That the generated module compiles is the compilation tier's assertion, not these tests';
    // what these prove is the design's actual safety claim, that reconciling the Java types with
    // coerce did not disturb the SQL. Both columns are bigint in the database whatever converters
    // are registered, so the right rows must still come back, in the right shape, from the same
    // number of round-trips as an undiverged key.

    @SuppressWarnings("unchecked")
    @Test
    void divergedFkSingle_correlatedSubselect_resolvesAgainstUnchangedSql() {
        // The reported shape: a plain single-cardinality reference, no @splitQuery and no
        // @reference, resolved off the unambiguous foreign key. One round-trip, the reference
        // riding the root query as a correlated subselect.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ divergedRefChildren { childName organisation { orgName } } }");
        assertThat(QUERY_COUNT.get())
            .as("a correlated reference adds no round-trip of its own")
            .isEqualTo(1);
        assertThat(data).extractingByKey("divergedRefChildren", as(list(Map.class)))
            .extracting(c -> c.get("childName"),
                c -> ((Map<String, Object>) c.get("organisation")).get("orgName"))
            .containsExactly(
                tuple("Diverged Tromsø", "UiT"),
                tuple("Diverged Trondheim", "NTNU"),
                tuple("Diverged Gjøvik", "NTNU"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void divergedFkSingle_dataLoaderParentInput_resolvesAgainstUnchangedSql() {
        // The same key through a DataLoader instead, which reaches the parent-input VALUES-join
        // predicate rather than the correlated WHERE.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ divergedRefChildren { childName splitOrganisation { orgName } } }");
        assertThat(QUERY_COUNT.get())
            .as("root query plus one batched organisation fetch")
            .isEqualTo(2);
        assertThat(data).extractingByKey("divergedRefChildren", as(list(Map.class)))
            .extracting(c -> c.get("childName"),
                c -> ((Map<String, Object>) c.get("splitOrganisation")).get("orgName"))
            .containsExactly(
                tuple("Diverged Tromsø", "UiT"),
                tuple("Diverged Trondheim", "NTNU"),
                tuple("Diverged Gjøvik", "NTNU"));
    }

    @Test
    void divergedFkList_bothDirectionsGroupUnderTheRightParent() {
        // The list direction over the same diverged key, correlated and split side by side. Rows
        // landing under the wrong parent is the failure a coerce that changed the predicate's
        // meaning would produce, and it is invisible to a compile check.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ divergedRefOrgs { orgName children { childName } splitChildren { childName } } }");
        assertThat(QUERY_COUNT.get())
            .as("root query plus one batched splitChildren fetch; children rides the root")
            .isEqualTo(2);
        var orgs = assertThat(data).extractingByKey("divergedRefOrgs", as(list(Map.class)));
        for (String field : List.of("children", "splitChildren")) {
            orgs.filteredOn(o -> "UiT".equals(o.get("orgName")))
                .singleElement(as(MAP))
                .extractingByKey(field, as(list(Map.class)))
                .extracting(c -> c.get("childName"))
                .as("%s under UiT", field)
                .containsExactly("Diverged Tromsø");
            orgs.filteredOn(o -> "NTNU".equals(o.get("orgName")))
                .singleElement(as(MAP))
                .extractingByKey(field, as(list(Map.class)))
                .extracting(c -> c.get("childName"))
                .as("%s under NTNU", field)
                .containsExactly("Diverged Trondheim", "Diverged Gjøvik");
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void divergedFkUnderPolymorphicParent_bothCorrelationArmsResolve() {
        // The multi-table polymorphic emitter spells its parent correlation twice, and the two
        // spellings reconcile the divergence differently. The batched list arm compares the child
        // column against a parent-input VALUES cell; the single arm compares it against a value
        // read out of the parent record, which has to be bound at its source column's DataType
        // before anything can be coerced onto it. That bind is the only place in this item where
        // the reconciliation could change the SQL, so it is pinned against PostgreSQL rather than
        // only in a render assertion.
        //
        // Each org's polyChildren carries both participants: the diverged diverged_ref_child rows
        // and the undiverged converter_campus rows, whose emission must stay byte-identical.
        Map<String, Object> data = execute(
            "{ divergedRefOrgs { orgName polyChildren { ... on DivergedChildRef { label } "
                + "... on DivergedCampusRef { label } } } }");
        var orgs = assertThat(data).extractingByKey("divergedRefOrgs", as(list(Map.class)));
        orgs.filteredOn(o -> "UiT".equals(o.get("orgName")))
            .singleElement(as(MAP))
            .extractingByKey("polyChildren", as(list(Map.class)))
            .extracting(c -> c.get("label"))
            .as("the diverged participant and the undiverged one both land under UiT")
            .containsExactlyInAnyOrder("Diverged Tromsø", "Tromsø");
        orgs.filteredOn(o -> "NTNU".equals(o.get("orgName")))
            .singleElement(as(MAP))
            .extractingByKey("polyChildren", as(list(Map.class)))
            .extracting(c -> c.get("label"))
            .containsExactlyInAnyOrder(
                "Diverged Trondheim", "Diverged Gjøvik", "Trondheim", "Gjøvik");

        // The single arm: the value-bound parent correlation, resolving each child's own org.
        Map<String, Object> single = execute(
            "{ divergedRefChildren { childName polyOrg { title } } }");
        assertThat(single).extractingByKey("divergedRefChildren", as(list(Map.class)))
            .extracting(c -> c.get("childName"),
                c -> ((Map<String, Object>) c.get("polyOrg")).get("title"))
            .as("bind-then-coerce resolves the same org a plain reference does")
            .containsExactly(
                tuple("Diverged Tromsø", "UiT"),
                tuple("Diverged Trondheim", "NTNU"),
                tuple("Diverged Gjøvik", "NTNU"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitLookupTableField_filtersActorsPerFilm() {
        // Film 1 cast: PENELOPE (1), NICK (2). Film 2 cast: PENELOPE (1), ED (3).
        // Film 3 cast: PENELOPE (1). actor_id: [1, 2] → film 1 gets {1,2}; film 2 gets {1};
        // film 3 gets {1}.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId actorsBySplitLookup(actor_id: [1, 2]) { actorId } } }");
        // 5 parent films + 1 batched SplitLookup child = 2 round-trips. Unbatched: 1 + 5 = 6.
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");

        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (List<Map<String, Object>>) f.get("actorsBySplitLookup")));

        assertThat(byId.get(twins.one())).extracting(a -> a.get("actorId")).containsExactly(1, 2);
        assertThat(byId.get(twins.two())).extracting(a -> a == null ? null : a.get("actorId")).containsExactly(1, null);
        // Film 3 is cast by a sibling class too (actor 2 among others), so only the seeded actor is named.
        assertThat(byId.get(3)).hasSize(2).first().extracting(a -> a.get("actorId")).isEqualTo(1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitLookupTableField_filterExcludesActorsNotInFilm() {
        // actor_id: [3]: only films 2 and 5 have actor 3. Every film answers one position, holding
        // null where the film does not have actor 3.
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ films { filmId actorsBySplitLookup(actor_id: [3]) { actorId } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");

        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (List<Map<String, Object>>) f.get("actorsBySplitLookup")));

        // Films 3 and 4 are cast by a sibling class too (actor 3 among others), so for those two
        // the position is proven by no actor other than 3 coming back, whether it holds null or 3.
        assertThat(byId.get(twins.one())).containsExactly((Map<String, Object>) null);
        assertThat(byId.get(twins.two())).extracting(a -> a.get("actorId")).containsExactly(3);
        assertThat(byId.get(3)).hasSize(1).extracting(a -> a == null ? null : a.get("actorId")).isSubsetOf(3, null);
        assertThat(byId.get(4)).hasSize(1).extracting(a -> a == null ? null : a.get("actorId")).isSubsetOf(3, null);
        assertThat(byId.get(5)).extracting(a -> a.get("actorId")).containsExactly(3);
    }

    @Test
    void splitLookupTableField_emptyLookupInput_returnsEmptyPerFilm() {
        // Empty @lookupKey list → emptyScatter short-circuit. No DB round-trip for the
        // lookup join; every parent gets an empty sublist.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId actorsBySplitLookup(actor_id: []) { actorId } } }");
        // Parent query only — the empty-input short-circuit returns emptyScatter without
        // touching DSL, so no child round-trip fires.
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .allSatisfy(f -> assertThat(f.get("actorsBySplitLookup")).asInstanceOf(LIST).isEmpty());
    }

    @Test
    void splitLookupTableField_nullLookupInput_returnsEmptyPerFilm() {
        // Omitting the @lookupKey arg → null → env.getArgument returns null → rowCount=0 →
        // inputRows helper returns new Row[0] → emptyScatter short-circuit.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId actorsBySplitLookup { actorId } } }");
        // Same short-circuit as the empty-list case — parent query only.
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
        assertThat(data).extractingByKey("films", as(list(Map.class)))
            .allSatisfy(f -> assertThat(f.get("actorsBySplitLookup")).asInstanceOf(LIST).isEmpty());
    }

    // ===== single-cardinality @splitQuery =====

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_singleCardinality_returnsAddressPerCustomer() {
        // Customer.addressSplit (single cardinality, parent-holds-FK):
        // each customer resolves to its own address. Seeded customer→address mapping:
        //   c1→a1  c2→a2  c3→a3  c4→a1 (shared)  c5→a2 (shared)
        Map<String, Object> data = execute(
            "{ customers { customerId addressSplit { addressId } } }");
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        var byId = customers.stream().collect(java.util.stream.Collectors.toMap(
            c -> (Integer) c.get("customerId"),
            c -> (Map<String, Object>) c.get("addressSplit")));
        assertThat(byId.get(1).get("addressId")).isEqualTo(1);
        assertThat(byId.get(2).get("addressId")).isEqualTo(2);
        assertThat(byId.get(3).get("addressId")).isEqualTo(3);
        assertThat(byId.get(4).get("addressId")).isEqualTo(1);  // shared with c1
        assertThat(byId.get(5).get("addressId")).isEqualTo(2);  // shared with c2
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_singleCardinality_multiHop_bridgesToTerminalAddressPerCustomer() {
        // Customer.storeAddressSplit (single cardinality, multi-hop
        // parent-holds-FK: customer -> store -> address). The rows-method keys by customer.store_id,
        // bridges store -> address via store_address_id_fkey, and scatters the terminal Address 1:1.
        // Seeded chain: c1/c2/c4 -> store 1 -> address 1 (47 MySakila Drive);
        //               c3/c5    -> store 2 -> address 2 (28 MySQL Boulevard).
        // Must match the inline (non-split) Customer.storeAddress navigation exactly.
        Map<String, Object> data = execute(
            "{ customers { customerId storeAddressSplit { addressId address } } }");
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        var byId = customers.stream().collect(java.util.stream.Collectors.toMap(
            c -> (Integer) c.get("customerId"),
            c -> (Map<String, Object>) c.get("storeAddressSplit")));
        assertThat(byId.get(1)).containsEntry("addressId", 1).containsEntry("address", "47 MySakila Drive");
        assertThat(byId.get(2)).containsEntry("addressId", 1).containsEntry("address", "47 MySakila Drive");
        assertThat(byId.get(3)).containsEntry("addressId", 2).containsEntry("address", "28 MySQL Boulevard");
        assertThat(byId.get(4)).containsEntry("addressId", 1).containsEntry("address", "47 MySakila Drive");
        assertThat(byId.get(5)).containsEntry("addressId", 2).containsEntry("address", "28 MySQL Boulevard");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_singleCardinality_multiHop_dedupesSharedKey_oneBatchRoundTrip() {
        // Five customers hit the storeAddressSplit DataLoader, but only two distinct store_id keys
        // (store 1: c1,c2,c4; store 2: c3,c5). Caching-enabled dedup collapses to one batched
        // rows-method round-trip: 1 (customers) + 1 (batched storeAddressSplit) = 2. An un-batched
        // scatter would fire 1 + 5 = 6.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ customers { customerId storeAddressSplit { addressId } } }");
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        assertThat(customers).hasSize(5);
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
    }

    // ===== Condition-join execution-tier coverage =====

    @SuppressWarnings("unchecked")
    @Test
    void inlineTableField_conditionJoin_returnsAddressPerCustomer() {
        // Customer.addressByCondition (inline TableField + ConditionJoin first hop).
        // The condition method `customerToAddress` expresses customer.address_id =
        // address.address_id as a two-arg jOOQ predicate; the emitter routes step-0 correlation
        // through the condition method (DSL.multiset(...) wrapping a correlated SELECT whose
        // WHERE-side predicate IS the condition method's return value). Results must match the
        // FK-equivalent Customer.address navigation exactly.
        Map<String, Object> data = execute(
            "{ customers { customerId addressByCondition { addressId } address { addressId } } }");
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        assertThat(customers).hasSize(5);
        for (Map<String, Object> c : customers) {
            var byCondition = (Map<String, Object>) c.get("addressByCondition");
            var byFk = (Map<String, Object>) c.get("address");
            assertThat(byCondition)
                .as("Customer %s: addressByCondition (ConditionJoin) returns same row as address (FK)", c.get("customerId"))
                .isEqualTo(byFk);
        }
    }

    // ===== @reference join-subquery filter conditions =====

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_scalarArg_singleHop_filtersByJoinedColumn() {
        // Surface 2: citiesByCountryName(countryName) filters City by country.country reached
        // through city.country_id -> country, via a correlated EXISTS. Seed: Italy -> Rome only.
        Map<String, Object> data = execute("{ citiesByCountryName(countryName: \"Italy\") { cityName } }");
        List<Map<String, Object>> cities = (List<Map<String, Object>>) data.get("citiesByCountryName");
        assertThat(cities).extracting(c -> c.get("cityName")).containsExactly("Rome");
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_scalarArg_multiHop_filtersByTwoHopJoinedColumn() {
        // Surface 2, two-hop: addressesByCountryName filters Address by country.country through
        // address -> city -> country. Seed: only '28 MySQL Boulevard' (city Rome) is in Italy.
        Map<String, Object> data = execute("{ addressesByCountryName(countryName: \"Italy\") { address } }");
        List<Map<String, Object>> addresses = (List<Map<String, Object>>) data.get("addressesByCountryName");
        assertThat(addresses).extracting(a -> a.get("address")).containsExactly("28 MySQL Boulevard");
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_inputObjectField_filtersByJoinedColumn() {
        // Surface 1: the @reference filter field lives inside a @table input object; the
        // terminal column (country.country) is absent from the local city table, so the
        // condition must bind against the joined country table (a city-side mis-bind fails
        // the conditions class compile).
        Map<String, Object> data = execute(
            "{ citiesByCountryFilter(filter: {countryName: \"United States\"}) { cityName } }");
        List<Map<String, Object>> cities = (List<Map<String, Object>>) data.get("citiesByCountryFilter");
        assertThat(cities).extracting(c -> c.get("cityName")).containsExactly("Lethbridge");
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_terminalConditionHop_filtersThroughTheDevelopersPredicate() {
        // Hop 0 is a condition hop, so the correlation back to the filtered customer row is the
        // developer's method rather than the FK slots. Same answer as reaching address.district
        // through customer_address_id_fkey: customers 1, 3 and 4 live in Alberta.
        Map<String, Object> data = execute(
            "{ customersByConditionDistrict(district: \"Alberta\") { customerId } }");
        assertThat(data).extractingByKey("customersByConditionDistrict", as(list(Map.class)))
            .extracting(c -> c.get("customerId"))
            .containsExactlyInAnyOrder(1, 3, 4);
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_terminalConditionHopOnInputField_filtersAsTheArgumentDoes() {
        // The input-field surface of the case above: the same condition hop written on a filter
        // input's field gives the same customers.
        Map<String, Object> data = execute(
            "{ customersByConditionDistrictFilter(filter: {district: \"Alberta\"}) { customerId } }");
        assertThat(data).extractingByKey("customersByConditionDistrictFilter", as(list(Map.class)))
            .extracting(c -> c.get("customerId"))
            .containsExactlyInAnyOrder(1, 3, 4);
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_fkThenConditionBridge_matchesEachParentOnce() {
        // Both dispatch points in one path: an FK hop-0 correlation, then a bridging join whose ON
        // is the developer's predicate. Actor 1 plays in films 1, 2 and 3, and film 1 has two
        // actors, so the EXISTS must return film 1 exactly once: no row multiplication however
        // many junction rows the path reaches. A sibling class also casts actor 1 in film 4, so
        // film 4 is allowed but not required; film 5 never has actor 1.
        Map<String, Object> data = execute(
            "{ filmsByBridgedActorFirstName(firstName: \"PENELOPE\") { filmId } }");
        assertThat(seededById(data, "filmsByBridgedActorFirstName"))
            .extracting(f -> f.get("filmId"))
            .contains(1, 2, 3).doesNotHaveDuplicates().isSubsetOf(1, 2, 3, 4);
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_conditionHopNonMatch_dropsTheParentEntirely() {
        // The other half of the grain: a value nothing matches yields no rows rather than
        // unfiltered rows. An EXISTS whose correlation never holds excludes the parent, which is
        // what makes the condition hop's predicate a filter and not a projection.
        Map<String, Object> data = execute(
            "{ filmsByBridgedActorFirstName(firstName: \"NOBODY\") { filmId } }");
        assertThat(data).extractingByKey("filmsByBridgedActorFirstName", as(list(Map.class))).isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_reverseDirectionFkHop_matchesEachParentOnce() {
        // A reverse-direction FK hop: film reaches into film_actor, which holds the key, so the
        // path matches many rows per parent. Nothing pinned this grain, and the case for admitting
        // condition hops rests on it: foreign-key-ness was never buying at-most-one-row here
        // either. Actor 1 plays in films 1, 2 and 3, each returned once. A sibling class also casts
        // actor 1 in film 4, so film 4 is allowed but not required; film 5 never has actor 1.
        Map<String, Object> data = execute("{ filmsByJunctionActorId(actorId: 1) { filmId } }");
        assertThat(seededById(data, "filmsByJunctionActorId"))
            .extracting(f -> f.get("filmId"))
            .contains(1, 2, 3).doesNotHaveDuplicates().isSubsetOf(1, 2, 3, 4);
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_hopCarryingItsOwnCondition_excludesRowsTheKeyAloneWouldMatch() {
        // The hop-filter acceptance row. Both split_filter_parent rows point at target 1, so
        // filtering on that target's label matches both on the FK slot alone. The hop's own
        // predicate reads the parent's `include` column, which is true for parent 1 and false for
        // parent 2. Before the reach emitted its hops' filters this returned both parents: a
        // filter silently wider than the schema declares.
        Map<String, Object> data = execute(
            "{ splitFilterParentsByTargetLabel(label: \"shared-target\") { parentId } }");
        assertThat(data).extractingByKey("splitFilterParentsByTargetLabel", as(list(Map.class)))
            .extracting(p -> p.get("parentId"))
            .as("parent 2's include is false, so the hop's predicate excludes it")
            .containsExactly(1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void scalarLeafReference_terminalConditionHop_projectsTheJoinedColumn() {
        // The output-side scalar-leaf unlock, condition-only terminal shape. A scalar return type
        // declares no target table, so the terminal is read off the method signature; before the
        // terminal-table walk admitted condition hops this failed as an unknown column. The value
        // must agree with the same column reached through the FK.
        Map<String, Object> data = execute(
            "{ customers { customerId districtByCondition address { district } } }");
        for (var c : (List<Map<String, Object>>) data.get("customers")) {
            assertThat(c.get("districtByCondition"))
                .as("customer %s: condition-hop scalar leaf agrees with the FK-reached column",
                    c.get("customerId"))
                .isEqualTo(((Map<String, Object>) c.get("address")).get("district"));
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void scalarLeafReference_interiorConditionHop_projectsThroughTheBridge() {
        // The other scalar-leaf shape: the condition hop is interior (film -> film_actor) and an
        // FK hop lands on actor, where the column lives. Film 1 is cast by PENELOPE and NICK only
        // (no other class writes its cast), so the subselect's one-row cap yields one of the two;
        // a bridge reaching any other actor fails the membership check.
        Map<String, Object> data = execute("{ filmById(film_id: [\"1\"]) { filmId soleActorFirstName } }");
        assertThat(data).extractingByKey("filmById", as(list(Map.class)))
            .singleElement(as(map(String.class, Object.class)))
            .extractingByKey("soleActorFirstName").isIn("PENELOPE", "NICK");
    }

    @SuppressWarnings("unchecked")
    @Test
    void referenceFilter_absentArgument_returnsAllRows() {
        // Null arg contributes no predicate (the EXISTS term is guarded by the null check), so an
        // omitted countryName returns every city — proof the null/empty-list semantics carry through.
        Map<String, Object> data = execute("{ citiesByCountryName { cityName } }");
        List<Map<String, Object>> cities = (List<Map<String, Object>>) data.get("citiesByCountryName");
        assertThat(cities).extracting(c -> c.get("cityName"))
            .containsExactlyInAnyOrder("Lethbridge", "Rome", "Tokyo");
    }

    // ===== Unmasked @service-child SourceKey projection =====
    // City carries no @splitQuery sibling, so the selected @service child's own gated
    // correlation-key arm is the only reason CITY_ID lands in the parent SELECT. Both queries
    // deliberately select NO other field that maps to CITY_ID; if the arm regresses, neither
    // child can key its batch and both turn red. The pair covers two key wraps over one
    // guarantee: cityUppercase sources a typed CityRecord (Wrap.TableRecord), cityLowercase a
    // Row1 (Wrap.Row). Under the PK-only contract both read CITY_ID off the parent row by jOOQ
    // field identity, so the wraps differ in the shape of the key they build and not in what
    // the projection owes them.

    @SuppressWarnings("unchecked")
    @Test
    void cities_cityUppercase_withoutKeyFieldSelected_resolvesViaTableRecordSource() {
        // Wrap.TableRecord: the shape that surfaced the opptak federation bug.
        Map<String, Object> data = execute("{ citiesByCountryName { cityName cityUppercase } }");
        assertThat(data).extractingByKey("citiesByCountryName", as(list(Map.class)))
            .hasSize(3)
            .allSatisfy(c -> {
                var cityName = (String) c.get("cityName");
                assertThat((String) c.get("cityUppercase"))
                    .as("cityUppercase must resolve non-null for city '%s' even though no "
                        + "selected field maps to CITY_ID", cityName)
                    .isEqualTo(cityName.toUpperCase());
            });
    }

    @SuppressWarnings("unchecked")
    @Test
    void cities_cityLowercase_withoutKeyFieldSelected_resolvesViaRow1Source() {
        // Wrap.Row: the same guarantee reached through a different key shape.
        Map<String, Object> data = execute("{ citiesByCountryName { cityName cityLowercase } }");
        assertThat(data).extractingByKey("citiesByCountryName", as(list(Map.class)))
            .hasSize(3)
            .allSatisfy(c -> {
                var cityName = (String) c.get("cityName");
                assertThat((String) c.get("cityLowercase"))
                    .as("cityLowercase must resolve non-null for city '%s' even though no "
                        + "selected field maps to CITY_ID", cityName)
                    .isEqualTo(cityName.toLowerCase());
            });
    }

    @SuppressWarnings("unchecked")
    @Test
    void namedCities_servicesUnderNesting_resolvePerCityOffTheOuterRow() {
        // A plain object nested in the city's row, whose @service children batch over the outer
        // cities' keys: each city gets its own names back.
        Map<String, Object> data = execute(
            "{ namedCitiesByCountryName { cityName names { lowercase uppercase } } }");
        assertThat(data).extractingByKey("namedCitiesByCountryName", as(list(Map.class)))
            .hasSize(3)
            .allSatisfy(c -> {
                var cityName = (String) c.get("cityName");
                var names = (Map<String, Object>) c.get("names");
                assertThat(names).as("names of '%s'", cityName)
                    .containsEntry("lowercase", cityName.toLowerCase())
                    .containsEntry("uppercase", cityName.toUpperCase());
            });
    }

    @SuppressWarnings("unchecked")
    @Test
    void construct_oneStubUnderTwoParents_readsTheColumnEachMappingNames_inOneStatementEach() {
        // LanguageStub's language_id slot is filled from film.original_language_id under
        // ConstructFilm and from language.language_id under ConstructLanguage; film 4 has no
        // original language, so its stub is null. The owner id is the foreign encoder's encoding
        // of the same key.
        QUERY_COUNT.set(0);
        Map<String, Object> films = execute("{ constructFilms { title originalLanguage { languageId owner } } }");
        assertThat(QUERY_COUNT.get()).as("the stubs are read off the films' own rows").isEqualTo(1);
        // Read the seeded films only: other classes may commit films of their own into the table.
        assertThat(films).extractingByKey("constructFilms", as(list(Map.class)))
            .filteredOn(f -> SEEDED_FILM_TITLES.contains(f.get("title")))
            .extracting(f -> f.get("title"), f -> f.get("originalLanguage"))
            .containsExactly(
                tuple("ACADEMY DINOSAUR", Map.of("languageId", 3, "owner", ownerId(3))),
                tuple("ACE GOLDFINGER", Map.of("languageId", 2, "owner", ownerId(2))),
                tuple("ADAPTATION HOLES", Map.of("languageId", 2, "owner", ownerId(2))),
                tuple("AFFAIR PREJUDICE", null),
                tuple("AGENT TRUMAN", Map.of("languageId", 1, "owner", ownerId(1))));

        Map<String, Object> languages = execute("{ constructLanguages { name stub { languageId owner } } }");
        // Read the seeded languages only: other classes may commit languages of their own.
        assertThat(languages).extractingByKey("constructLanguages", as(list(Map.class)))
            .filteredOn(l -> List.of(1, 2, 3).contains(((Map<?, ?>) l.get("stub")).get("languageId")))
            .extracting(l -> ((String) l.get("name")).trim(), l -> l.get("stub"))
            .containsExactly(
                tuple("English", Map.of("languageId", 1, "owner", ownerId(1))),
                tuple("Italian", Map.of("languageId", 2, "owner", ownerId(2))),
                tuple("Japanese", Map.of("languageId", 3, "owner", ownerId(3))));
    }

    @SuppressWarnings("unchecked")
    @Test
    void construct_underAServicesObject_readsTheChainOfAccessorsEachMappingNames() {
        // LanguageHolderService hands back a LanguageHolder for language 2, Italian; HeldLanguage is
        // built off it, the key through ref().languageId(), the number off the primitive
        // languageNumber(), the label off label(). The service's own select is the only statement.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ constructHolder(languageId: 2) { label held { languageId number label } } }");
        assertThat(QUERY_COUNT.get()).as("the stub is read off the holder, not the database").isEqualTo(1);
        var held = (Map<String, Object>) ((Map<String, Object>) data.get("constructHolder")).get("held");
        assertThat(held).containsEntry("languageId", 2).containsEntry("number", 2);
        // language.name is char(20), so the label arrives padded.
        assertThat(((String) held.get("label")).trim()).isEqualTo("Italian");
    }

    @SuppressWarnings("unchecked")
    @Test
    void constructedNode_underARow_encodesItsIdFromTheKeySlotItsConstructFills() {
        // ConstructedLanguage carries @node and no @table: ConstructFilm builds it from the film's
        // original_language_id, and its own id encodes that key under its type id. Film 4 has no
        // original language, so its node, whose id is non-null, is null.
        QUERY_COUNT.set(0);
        Map<String, Object> films = execute("{ constructFilms { title originalLanguageNode { id } } }");
        assertThat(QUERY_COUNT.get()).as("the node is read off the films' own rows").isEqualTo(1);
        assertThat(films).extractingByKey("constructFilms", as(list(Map.class)))
            .filteredOn(f -> SEEDED_FILM_TITLES.contains(f.get("title")))
            .extracting(f -> f.get("title"), f -> f.get("originalLanguageNode"))
            .containsExactly(
                tuple("ACADEMY DINOSAUR", Map.of("id", constructedLanguageId(3))),
                tuple("ACE GOLDFINGER", Map.of("id", constructedLanguageId(2))),
                tuple("ADAPTATION HOLES", Map.of("id", constructedLanguageId(2))),
                tuple("AFFAIR PREJUDICE", null),
                tuple("AGENT TRUMAN", Map.of("id", constructedLanguageId(1))));
    }

    @SuppressWarnings("unchecked")
    @Test
    void constructedNode_underAServicesObject_encodesItsIdFromTheAccessorItsConstructNames() {
        // The same node built off the holder LanguageHolderService hands back for language 2: its key
        // slot is filled through ref().languageId(), and its id encodes it as under a row.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ constructHolder(languageId: 2) { node { id } } }");
        assertThat(QUERY_COUNT.get()).as("the node is read off the holder, not the database").isEqualTo(1);
        var node = (Map<String, Object>) ((Map<String, Object>) data.get("constructHolder")).get("node");
        assertThat(node).containsEntry("id", constructedLanguageId(2));
    }

    private static String constructedLanguageId(int languageId) {
        return no.sikt.graphitron.generated.util.NodeIdEncoder.encode("ConstructedLanguage", languageId);
    }

    private static String ownerId(int languageId) {
        return no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LangOwner", languageId);
    }

    @SuppressWarnings("unchecked")
    @Test
    void multiParentSharedNesting_inlineTableField_returnsAddressPerParent() {
        // OccupantLocation is a plain-object nested type shared across two @table parents,
        // Customer and Store, both of which FK to address. Its `address` field carries no
        // @reference; the one-hop FK joinPath is inferred against each outer parent's own table
        // (customer.address_id → address; store.address_id → address). This query exercises both
        // arms in one request — the shared TableField must resolve independently per parent.
        Map<String, Object> data = execute("""
            {
              customers { customerId address { addressId } location { address { addressId } } }
              storeById(store_id: [1, 2]) { storeId location { address { addressId district } } }
            }
            """);

        // Customer side: the nested location.address resolves the same row as the direct
        // Customer.address FK navigation (both go through customer_address_id_fkey).
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        assertThat(customers).hasSize(5);
        for (Map<String, Object> c : customers) {
            var direct = (Map<String, Object>) c.get("address");
            var viaNesting = (Map<String, Object>) ((Map<String, Object>) c.get("location")).get("address");
            assertThat(viaNesting)
                .as("Customer %s: location.address resolves the same row as the direct address FK", c.get("customerId"))
                .isEqualTo(direct);
        }

        // Store side: the same shared nested type resolves address through store's own FK,
        // proving the joinPath is per-parent. init.sql seeds store 1 → address 1, store 2 → address 2.
        List<Map<String, Object>> stores = (List<Map<String, Object>>) data.get("storeById");
        assertThat(stores).hasSize(2);
        for (Map<String, Object> s : stores) {
            var addr = (Map<String, Object>) ((Map<String, Object>) s.get("location")).get("address");
            assertThat(addr).as("Store %s: location.address is resolved through store.address_id", s.get("storeId")).isNotNull();
            assertThat(addr.get("addressId")).isNotNull();
            assertThat(addr.get("district")).isNotNull();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void multiParentSharedNesting_projectedLeaves_agreeWithTheirFlatSiblings() {
        // The two alias-projected leaves on the same shared OccupantLocation, under both anchors:
        // `district` is a scalar @field + @reference entering via {table: "address"} (each anchor
        // infers its own FK), `addressId` is an @externalField whose Table<?> helper reads the
        // host's own address_id column. Both are minted into the per-anchor projection unit and
        // read back by result-key alias, so a correlation that lost the anchor would diverge from
        // the flat sibling under one parent rather than fail loudly. `address { ... }` is the flat
        // sibling: the inline TableField on the same shared type, resolved through the same FK.
        Map<String, Object> data = execute("""
            {
              customers { customerId location { occupantAddressId occupantDistrict address { addressId district } } }
              storeById(store_id: [1, 2]) { storeId location { occupantAddressId occupantDistrict address { addressId district } } }
            }
            """);

        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        assertThat(customers).hasSize(5);
        for (Map<String, Object> c : customers) {
            assertProjectedLeavesAgree((Map<String, Object>) c.get("location"),
                "Customer " + c.get("customerId"));
        }

        List<Map<String, Object>> stores = (List<Map<String, Object>>) data.get("storeById");
        assertThat(stores).hasSize(2);
        for (Map<String, Object> s : stores) {
            assertProjectedLeavesAgree((Map<String, Object>) s.get("location"),
                "Store " + s.get("storeId"));
        }
    }

    @SuppressWarnings("unchecked")
    private static void assertProjectedLeavesAgree(Map<String, Object> location, String who) {
        var flat = (Map<String, Object>) location.get("address");
        assertThat(location.get("occupantAddressId"))
            .as("%s: the @externalField leaf reads this anchor's own address_id", who)
            .isNotNull()
            .isEqualTo(flat.get("addressId"));
        assertThat(location.get("occupantDistrict"))
            .as("%s: the @reference leaf terminates on the same address row the inline "
                + "TableField navigates to", who)
            .isNotNull()
            .isEqualTo(flat.get("district"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_conditionJoin_returnsActorsPerFilm() {
        // Film.actorsByCondition (ConditionJoin first hop).
        // The condition method `filmActorsViaCondition` expresses the film_actor junction
        // as an EXISTS predicate; the split-rows emitter routes step-0 correlation through
        // the condition method (FROM actor JOIN film ON cond(film, actor) JOIN parentInput
        // ON film.film_id = parentInput.film_id). Total round-trips: 1 (films root) + 1
        // (batched actorsByCondition rows method) = 2.
        // Seeded film→actors mapping (init.sql):
        //   film 1 → {1,2}  film 2 → {1,3}  film 3 → {1}  film 4 → {2}  film 5 → {3}
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId actorsByCondition { actorId } } }");
        assertThat(QUERY_COUNT.get())
            .as("1 root films query + 1 batched DataLoader call for actorsByCondition")
            .isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) f.get("actorsByCondition")));
        assertThat(byId.get(twins.one())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 2);
        assertThat(byId.get(twins.two())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 3);
        // Films 3 to 5 are cast by a sibling class too, so those name their seeded actor only.
        assertThat(byId.get(3)).extracting(a -> a.get("actorId")).contains(1);
        assertThat(byId.get(4)).extracting(a -> a.get("actorId")).contains(2);
        assertThat(byId.get(5)).extracting(a -> a.get("actorId")).contains(3);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_bridgingConditionJoin_returnsActorsPerFilm() {
        // Bridging-hop ConditionJoin regression (mirrors opptak's samordnaOrganisasjoner):
        // Film.actorsViaJunctionCondition navigates an FK first hop (film -> film_actor) then a
        // terminal @condition hop (film_actor -> actor) via filmActorJunctionToActor(FilmActor,
        // Actor). The split-rows emitter joins the junction with .on(filmActorJunctionToActor(
        // film_actor_alias, actor_alias)) -- source first. The concrete incompatible parameter
        // types make a reversed-argument emit a compile error in compile-spec; this test adds the
        // runtime check that the bridging join selects the same actors as the FK / condition-only
        // navigations. Same seeded film->actors mapping and same 1 + 1 = 2 round-trip shape as
        // splitTableField_conditionJoin_returnsActorsPerFilm above.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId actorsViaJunctionCondition { actorId } } }");
        assertThat(QUERY_COUNT.get())
            .as("1 root films query + 1 batched DataLoader call for actorsViaJunctionCondition")
            .isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) f.get("actorsViaJunctionCondition")));
        assertThat(byId.get(twins.one())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 2);
        assertThat(byId.get(twins.two())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 3);
        // Films 3 to 5 are cast by a sibling class too, so those name their seeded actor only.
        assertThat(byId.get(3)).extracting(a -> a.get("actorId")).contains(1);
        assertThat(byId.get(4)).extracting(a -> a.get("actorId")).contains(2);
        assertThat(byId.get(5)).extracting(a -> a.get("actorId")).contains(3);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_singleCardinality_dedupesSharedFk_oneBatchRoundTrip() {
        // Five customers hit the addressSplit DataLoader; caching-enabled dedup collapses the
        // 5 loads to 3 distinct keys (addresses 1, 2, 3). Total round-trips: 1 (customers root)
        // + 1 (batched addressSplit rows method) = 2. An un-batched scatter would fire 1 + 5 = 6.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ customers { customerId addressSplit { addressId district } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        assertThat(customers).hasSize(5);
        // Customers 1 and 4 share address 1 → the same district value resolves for both.
        var byId = customers.stream().collect(java.util.stream.Collectors.toMap(
            c -> (Integer) c.get("customerId"),
            c -> (Map<String, Object>) c.get("addressSplit")));
        assertThat(byId.get(1).get("district")).isEqualTo(byId.get(4).get("district"));
        assertThat(byId.get(2).get("district")).isEqualTo(byId.get(5).get("district"));
    }

    @Test
    void splitTableField_singleCardinality_nullFk_resolvesToNull() {
        // Store 2 has manager_staff_id = NULL in init.sql. The store's load keys the batch on the
        // foreign key as it stands, so the null key goes into the one child statement, matches no
        // staff row, and answers null: the parent query and that statement.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ storeById(store_id: [2]) { storeId manager { staffId } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        assertThat(data).extractingByKey("storeById", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .containsEntry("storeId", 2)
            .containsEntry("manager", null);
    }

    @Test
    void splitTableField_singleCardinality_nonNullFk_resolvesManager() {
        // Store 1 has manager_staff_id = 1 → Mike Hillyer. Covers the happy path for
        // Store.manager alongside the null-FK test above.
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1]) { storeId manager { staffId firstName } } }");
        assertThat(data).extractingByKey("storeById", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .extractingByKey("manager", as(MAP))
            .isNotNull()
            .containsEntry("staffId", 1)
            .containsEntry("firstName", "Mike");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_singleCardinality_mixedNullAndNonNullFk_scatterAlignsByIdx() {
        // Both stores queried in one batch: store 1 (manager_staff_id=1), store 2 (NULL).
        // Store 2's null short-circuit fires before loader.load, so only store 1 reaches the
        // DataLoader — 1 parent + 1 batched child (for keys=[Row(1)]) = 2 round-trips.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ storeById(store_id: [1, 2]) { storeId manager { staffId } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> stores = (List<Map<String, Object>>) data.get("storeById");
        var byId = stores.stream().collect(java.util.stream.Collectors.toMap(
            s -> (Integer) s.get("storeId"), s -> s));
        assertThat(((Map<String, Object>) byId.get(1).get("manager")).get("staffId")).isEqualTo(1);
        assertThat(byId.get(2).get("manager")).isNull();
    }

    // ===== argres Phase 3 — composite-key @lookupKey via @table input type =====

    @Test
    void compositeKeyLookup_returnsMatchingPairs() {
        // film_actor seed: (film 1, actor 1), (film 1, actor 2), (film 2, actor 1), (film 2, actor 3),
        // (film 3, actor 1), (film 4, actor 2), (film 5, actor 3). Composite-key join on both
        // film_id AND actor_id — query two existing pairs.
        Map<String, Object> data = execute(
            "{ filmActorsByKey(key: [{filmId: 1, actorId: 2}, {filmId: 2, actorId: 3}]) { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorsByKey", as(list(Map.class)))
            .hasSize(2)
            .extracting(r -> r.get("filmId") + ":" + r.get("actorId"))
            .containsExactly("1:2", "2:3");
    }

    @Test
    void compositeKeyLookup_preservesInputOrder() {
        // VALUES+JOIN preserves input order via the derived table's idx column, even for composite
        // keys. Reverse the input to prove ordering is not coincidentally PK-sorted.
        Map<String, Object> data = execute(
            "{ filmActorsByKey(key: [{filmId: 3, actorId: 1}, {filmId: 1, actorId: 2}, {filmId: 2, actorId: 1}]) { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorsByKey", as(list(Map.class)))
            .extracting(r -> r.get("filmId") + ":" + r.get("actorId"))
            .containsExactly("3:1", "1:2", "2:1");
    }

    @Test
    void compositeKeyLookup_mismatchedPairExcluded() {
        // (film 5, actor 1) is NOT a row in film_actor (film 5's seeded cast is actor 3 only, and no
        // class writes this pair). Both film 5 and actor 1 exist individually, but the composite JOIN
        // rejects the pair, so its slot holds null. (film 1, actor 1) is a real pair and lands at its
        // own index.
        Map<String, Object> data = execute(
            "{ filmActorsByKey(key: [{filmId: 5, actorId: 1}, {filmId: 1, actorId: 1}]) { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorsByKey", as(LIST))
            .hasSize(2)
            .satisfies(rows -> assertThat(rows.get(0)).as("the rejected pair keeps its slot").isNull())
            .element(1, as(MAP))
            .containsEntry("filmId", 1)
            .containsEntry("actorId", 1);
    }

    @Test
    void compositeKeyLookup_emptyInput_returnsEmpty() {
        Map<String, Object> data = execute(
            "{ filmActorsByKey(key: []) { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorsByKey", as(LIST)).isEmpty();
    }

    // ===== Composite-PK NodeId @lookupKey via DecodedRecord =====
    //
    // FilmActor is a composite-PK NodeType (PK columns ACTOR_ID, FILM_ID per init.sql). Each
    // opaque ID decodes once per row at the arg layer to a Record2<Integer,Integer> and the
    // generator emits a VALUES(idx, actor_id, film_id) derived table joined on the full
    // composite key. Carrier-driven ThrowOnMismatch surfaces typeId mismatches as
    // GraphqlErrorException. The output is one slot per input id, holding null where the id
    // matched no row: the scatter over the input's idx places each row at its own id's position,
    // so output length always equals input length.

    @Test
    void compositeNodeIdLookup_listIds_returnsRowsInInputOrder() {
        // Encode three real film_actor pairs out of seed order to prove (idx) preservation:
        // (actor=2, film=1), (actor=3, film=2), (actor=2, film=4). The dispatcher decodes each
        // base64 ID to Record2(actor_id, film_id), then orderBy(idx) preserves input position.
        String id1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 2, 1);
        String id2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 3, 2);
        String id3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 2, 4);
        Map<String, Object> data = execute(
            "{ filmActorByNodeId(id: [\"" + id1 + "\", \"" + id2 + "\", \"" + id3 + "\"])"
            + " { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorByNodeId", as(list(Map.class)))
            .extracting(r -> r.get("actorId") + ":" + r.get("filmId"))
            .containsExactly("2:1", "3:2", "2:4");
    }

    @Test
    void compositeNodeIdLookup_malformedId_failsWithTheDecodeClientError() {
        graphql.ExecutionResult result = executeRaw("{ filmActorByNodeId(id: [\"not-a-node-id\"]) { filmId } }");
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"not-a-node-id\"")
                .contains("not a valid FilmActor id")
                .doesNotContain("Reference:"));
    }

    @Test
    void compositeNodeIdLookup_emptyInput_returnsEmpty() {
        Map<String, Object> data = execute("{ filmActorByNodeId(id: []) { filmId } }");
        assertThat(data).extractingByKey("filmActorByNodeId", as(LIST)).isEmpty();
    }

    @Test
    void compositeNodeIdLookup_unknownKey_holdsItsSlot() {
        // (actor=99, film=99) decodes successfully but no such film_actor row exists, so it holds
        // null at index 0 rather than dropping out. Output length equals input length, which is
        // what lets a caller pair an opaque id back to its answer by position.
        String real    = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 1);
        String missing = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 99, 99);
        Map<String, Object> data = execute(
            "{ filmActorByNodeId(id: [\"" + missing + "\", \"" + real + "\"]) { filmId actorId } }");
        assertThat(data).extractingByKey("filmActorByNodeId", as(LIST))
            .hasSize(2)
            .satisfies(rows -> assertThat(rows.get(0)).as("the unmatched id keeps its slot").isNull())
            .element(1, as(MAP))
            .containsEntry("actorId", 1)
            .containsEntry("filmId", 1);
    }

    @Test
    void compositeNodeIdLookup_typeMismatch_raisesError() {
        // ThrowOnMismatch contract: a NodeId encoded for the wrong typeId must surface as an error
        // rather than silently producing degenerate VALUES rows. A Customer-prefixed id reaches
        // decodeFilmActor, which returns null on prefix-mismatch; the lookup VALUES row-builder
        // (LookupRows) then throws the client error every @nodeId site raises, so the client reads
        // why rather than a redacted reference.
        String wrongType = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        graphql.ExecutionResult result = executeRaw(
            "{ filmActorByNodeId(id: [\"" + wrongType + "\"]) { filmId actorId } }");
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"" + wrongType + "\"")
                .contains("decodes to type \"Customer\", expected a FilmActor id")
                .doesNotContain("Reference:"));
    }

    // ===== Record-sourced BatchedTableField: record parent + DataLoader language batch =====

    @Test
    void recordTableField_singleFilm_returnsLanguage() {
        // Film 1 (ACADEMY DINOSAUR) has language_id=1 (English).
        // filmDetails is a same-table NestingField pass-through; language is a record-sourced
        // BatchedTableField DataLoader.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { languageId filmDetails { title language { name } } } }");
        var details = assertThat(data).extractingByKey("filmById", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .extractingByKey("filmDetails", as(MAP));
        details.containsEntry("title", "ACADEMY DINOSAUR");
        String langName = details.extractingByKey("language", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .extractingByKey("name", as(STRING)).actual();
        assertThat(langName.trim()).isEqualTo("English");
    }

    @Test
    void classBackedParent_serviceChild_batchesDeduplicatedSparseKeysInOneCall() {
        // The author-declared batch key on a class-backed parent, end to end. FilmKeySummary is a Java
        // record aggregated by Query.filmKeySummaries; its keyCensus child takes Set<FilmRecord>, so the
        // batch keys on the `film` table, and the key comes off the sole zero-arg accessor returning a
        // film record. The service answers with facts about the batch it was handed rather than with
        // data, which is what makes all three contract claims observable from one query and without a
        // static counter in the fixture:
        //
        //   "2|null" on all three rows means one dispatch (a per-parent call would report 1), a
        //   deduplicated key set (three rows over two distinct films report 2, not 3), and sparse keys
        //   (the title read off the key is null even though the accessor returned a fully populated
        //   record — a pass-through would report a real title).
        //
        // Neither claim is observable at the pipeline tier: both are runtime properties of the
        // DataLoader dispatch and of the key records the emitted fetcher builds.
        Map<String, Object> data = execute("{ filmKeySummaries { label keyCensus } }");
        assertThat(data).extractingByKey("filmKeySummaries", as(list(Map.class)))
            .hasSize(3)
            .allSatisfy(row -> assertThat(row.get("keyCensus"))
                .as("row '%s' sees the whole deduplicated batch, and its key carries no title",
                    row.get("label"))
                .isEqualTo("2|null"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void oneTypeHandedOverAndHeld_answersItsIdInBothPlaces() {
        // FilmKeyRow is the record a service returns at filmKeyHanded and the one FilmKeySummary holds at
        // filmKeySummaries, so its one filmRef fetcher reads the id off either. Aliases do not decide which.
        Map<String, Object> data = execute("""
            {
                filmKeySummaries: filmKeyHanded(id: 1) { filmRef title }
                filmKeyHanded: filmKeySummaries { film { filmRef title } }
            }
            """);
        var handed = (Map<String, Object>) data.get("filmKeySummaries");
        assertThat((String) handed.get("filmRef")).isNotNull();
        assertThat(handed.get("title")).isNotNull();
        assertThat((List<Map<String, Object>>) data.get("filmKeyHanded"))
            .allSatisfy(row -> assertThat(((Map<?, ?>) row.get("film")).get("filmRef")).isNotNull())
            .extracting(row -> row.get("film")).contains(handed);
    }

    @Test
    @SuppressWarnings("unchecked")
    void nodeIdOverAHeldRecordsForeignKey_isTheNodesOwnId() {
        Map<String, Object> data = execute("{ filmKeySummaries { spoken { languageRef } } }");
        var ids = ((List<Map<String, Object>>) data.get("filmKeySummaries")).stream()
            .map(row -> (String) ((Map<?, ?>) row.get("spoken")).get("languageRef")).toList();
        assertThat(ids).hasSize(3).doesNotContainNull();
        Map<String, Object> node = execute("{ node(id: \"" + ids.getFirst() + "\") { __typename id } }");
        assertThat(node).extractingByKey("node", as(MAP))
            .containsEntry("__typename", "LanguageNode").containsEntry("id", ids.getFirst());
    }

    @Test
    void nodeIdOnARecordRead_putsTheEncodedIdOnTheWire() {
        // The read-family encode, end to end. FilmKeyRow is the FilmRecord FilmKeySummary holds,
        // reached through the parent accessor, so filmRef's value arrives through a typed column
        // read off an in-memory record and never through a SELECT-side projection. What the
        // directive has to guarantee is the same there as at a projection: the consumer gets the
        // node id, never the raw key. Only the runtime can say which, since the classified leaf
        // carries an encode either way and the raw key would have been a legal Int on the wire.
        //
        // Three rows over two distinct films, so the pairing also shows the encode is per row
        // rather than per dispatch.
        Map<String, Object> data = execute("{ filmKeySummaries { label film { filmRef title } } }");
        assertThat(data).extractingByKey("filmKeySummaries", as(list(Map.class)))
            .extracting(row -> (String) ((Map<?, ?>) row.get("film")).get("filmRef"))
            .containsExactly(
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1));
    }

    @Test
    void classBackedRecordParent_serviceChild_readsTheKeyOffTheHeldRecord() {
        // The held-record arm: FilmDetailsCarrier's backing class IS a FilmRecord, so the same
        // Set<FilmRecord> service the @table-parent Film.titleTitlecase child uses works here with no
        // change to its Java signature and no accessor in between. The parent hands the fetcher a fully
        // populated record; the key the framework builds off it still carries FILM_ID only, which is why
        // the service's own batched fetch is what supplies the title.
        Map<String, Object> data = execute("{ filmDetailsBatch(ids: [1, 2]) { titleTitlecase } }");
        assertThat(data).extractingByKey("filmDetailsBatch", as(list(Map.class)))
            .extracting(f -> f.get("titleTitlecase"))
            .containsExactly("Academy Dinosaur", "Ace Goldfinger");
    }

    @Test
    void recordTableField_multipleParents_batchesIntoOneSqlRoundTrip() {
        // FilmDetailsCarrier is record-backed (Query.filmDetailsBatch returns List<FilmRecord>), so
        // language is a record-sourced BatchedTableField. 5 films all have language_id=1; the DataLoader should
        // batch all 5 language lookups into 1 SQL SELECT (the rowsLanguage method) rather than
        // firing 5 separate queries. Expected: 2 round-trips — 1 for the service query + 1 for the
        // batched language rows.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmDetailsBatch(ids: [1, 2, 3, 4, 5]) { language { name } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        // Every film maps to English (language_id=1 for all test-data films).
        assertThat(data).extractingByKey("filmDetailsBatch", as(list(Map.class)))
            .hasSize(5)
            .allSatisfy(f -> {
                String langName = assertThat(f.get("language")).asInstanceOf(LIST)
                    .hasSize(1)
                    .first(as(MAP))
                    .extractingByKey("name", as(STRING)).actual();
                assertThat(langName.trim()).isEqualTo("English");
            });
    }

    @SuppressWarnings("unchecked")
    @Test
    void recordTableField_recordRead_resolvedFromSameRecord() {
        // FilmDetails is nested in the film's own row, so title is read off the same Film record.
        Map<String, Object> data = execute(
            "{ films { filmDetails { title } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");
        assertThat(films).extracting(f -> ((Map<String, Object>) f.get("filmDetails")).get("title"))
            .containsAll(SEEDED_FILM_TITLES);
    }

    // ===== Record-sourced lookup-keyed batched read: record parent + @splitQuery + @lookupKey =====

    @Test
    void recordLookupTableField_singleFilm_returnsFilteredActors() {
        // FilmDetails.actorsByLookup: record-sourced lookup-keyed batched read, DataLoader-batched and keyed by
        // the Film record's film_id, one position per caller actor_id via the VALUES join.
        // Film 1 (ACADEMY DINOSAUR) cast: PENELOPE (1), NICK (2).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { filmDetails { actorsByLookup(actor_id: [1, 2]) { actorId firstName } } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("filmDetails", as(MAP))
            .extractingByKey("actorsByLookup", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactlyInAnyOrder("PENELOPE", "NICK");
    }

    @Test
    void recordLookupTableField_fkFilter_excludesActorsNotInFilm() {
        // actor_id: [1, 3] on Film 1 → actor 3 (ED) is not in film 1's cast; FK chain drops him.
        int film = ownFilm(1, 2);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"" + film + "\"]) { filmDetails { actorsByLookup(actor_id: [1, 3]) { firstName } } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("filmDetails", as(MAP))
            .extractingByKey("actorsByLookup", as(list(Map.class)))
            .extracting(a -> a == null ? null : a.get("firstName")).containsExactly("PENELOPE", null);
    }

    @SuppressWarnings("unchecked")
    @Test
    void recordLookupTableField_multipleParents_batchesIntoOneRoundTrip() {
        // FilmDetailsCarrier is record-backed (Query.filmDetailsBatch returns List<FilmRecord>), so
        // actorsByLookup is a record-sourced lookup-keyed batched read. 3 carriers + 1 batched
        // lookup child = 2 round-trips. Unbatched: 1 + 3 = 4.
        // Film 2 cast: PENELOPE (1), ED (3). Film 3 cast: PENELOPE (1). actor_id: [1, 3]: film 1
        // answers 1 and null; film 2 answers 1 and 3; film 3 answers 1 and, at the second, 3 or null.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmDetailsBatch(ids: [" + twins.one() + ", " + twins.two() + ", 3]) { filmId actorsByLookup(actor_id: [1, 3]) { actorId } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> carriers = (List<Map<String, Object>>) data.get("filmDetailsBatch");

        var byId = carriers.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) f.get("actorsByLookup")));

        assertThat(byId.get(twins.one())).extracting(a -> a == null ? null : a.get("actorId")).containsExactly(1, null);
        assertThat(byId.get(twins.two())).extracting(a -> a.get("actorId")).containsExactly(1, 3);
        // A sibling class may also cast actor 3 in film 3, so film 3 names its seeded actor and the second position's bound.
        assertThat(byId.get(3)).hasSize(2).first().extracting(a -> a.get("actorId")).isEqualTo(1);
        assertThat(byId.get(3).get(1)).satisfiesAnyOf(
            a -> assertThat(a).isNull(), a -> assertThat(a).containsEntry("actorId", 3));
    }

    @SuppressWarnings("unchecked")
    @Test
    void handedRecord_inferredFirstHop_readsWhatTheSelectedTwinReads() {
        // FilmDetailsCarrier.inventories names only the table, so its one step rides
        // inventory_film_id_fkey as an inferred key. Off a handed film record it is reached and keyed
        // as Film.Length, the same key written, is off a selected film row: each film's inventory is
        // the same, and the three carriers' inventories are one batched round trip after the
        // service's.
        QUERY_COUNT.set(0);
        Map<String, Object> handed = execute(
            "{ filmDetailsBatch(ids: [1, 2, 3]) { filmId inventories { inventoryId } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        Map<String, Object> selected = execute(
            "{ filmById(film_id: [\"1\", \"2\", \"3\"]) { filmId Length { inventoryId } } }");

        var handedById = ((List<Map<String, Object>>) handed.get("filmDetailsBatch")).stream()
            .collect(java.util.stream.Collectors.toMap(f -> (Integer) f.get("filmId"),
                f -> ((List<Map<String, Object>>) f.get("inventories")).stream().map(i -> i.get("inventoryId")).toList()));
        var selectedById = ((List<Map<String, Object>>) selected.get("filmById")).stream()
            .collect(java.util.stream.Collectors.toMap(f -> (Integer) f.get("filmId"),
                f -> ((List<Map<String, Object>>) f.get("Length")).stream().map(i -> i.get("inventoryId")).toList()));
        assertThat(handedById).hasSize(3).isEqualTo(selectedById);
        assertThat(handedById.get(1)).contains(1);
    }

    @Test
    void handedRecordHoldingOnlyItsKey_pathIsKeyedOnThePrimaryKey() {
        // filmKeysBatch hands back film records holding film_id and nothing else, all a handed table
        // record is sure to hold. language rides film_language_id_fkey, whose columns on film's side
        // are language_id, which these records do not hold: the path is keyed on film_id and walks
        // film to language. Every seeded film is in English.
        Map<String, Object> data = execute("{ filmKeysBatch(ids: [1, 2]) { filmId language { name } } }");
        assertThat(data).extractingByKey("filmKeysBatch", as(list(Map.class)))
            .extracting(f -> f.get("filmId")).containsExactly(1, 2);
        assertThat(data).extractingByKey("filmKeysBatch", as(list(Map.class)))
            .allSatisfy(f -> assertThat(f.get("language")).asInstanceOf(LIST)
                .singleElement(as(MAP))
                .extractingByKey("name", as(STRING))
                .satisfies(name -> assertThat(name.trim()).isEqualTo("English")));
    }

    @SuppressWarnings("unchecked")
    @Test
    void handedRecord_selfReferencingKey_followedBothWays() {
        // categoryKeys hands back category records holding category_id alone. children follows
        // category_parent_category_id_fkey back to the categories naming each as their parent, parent
        // forward to the one it names: Genre (1) parents Action, Animation and Comedy (2, 3, 4), and
        // Action parents Thriller (5).
        Map<String, Object> data = execute(
            "{ categoryKeys(ids: [1, 2, 5]) { categoryId parent { categoryId } children { categoryId } } }");
        var byId = ((List<Map<String, Object>>) data.get("categoryKeys")).stream()
            .collect(java.util.stream.Collectors.toMap(c -> (Integer) c.get("categoryId"), c -> c));
        assertThat(byId.get(1).get("parent")).isNull();
        assertThat((List<Map<String, Object>>) byId.get(1).get("children"))
            .extracting(c -> c.get("categoryId")).containsExactly(2, 3, 4);
        assertThat(byId.get(2).get("parent")).asInstanceOf(MAP).containsEntry("categoryId", 1);
        assertThat((List<Map<String, Object>>) byId.get(2).get("children"))
            .extracting(c -> c.get("categoryId")).containsExactly(5);
        assertThat(byId.get(5).get("parent")).asInstanceOf(MAP).containsEntry("categoryId", 2);
        assertThat((List<Map<String, Object>>) byId.get(5).get("children")).isEmpty();
    }

    @Test
    void recordLookupTableField_emptyLookupInput_shortCircuitsNoChildQuery() {
        // Empty @lookupKey → inputRows helper returns new Row[0] → emptyScatter short-circuit.
        // No child round-trip fires.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId filmDetails { actorsByLookup(actor_id: []) { actorId } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
        assertThat(data).extractingByKey("films", as(list(Map.class))).allSatisfy(f ->
            assertThat(f.get("filmDetails")).asInstanceOf(MAP)
                .extractingByKey("actorsByLookup", as(LIST)).isEmpty());
    }

    @Test
    void recordLookupTableField_nullLookupInput_shortCircuitsNoChildQuery() {
        // Omitting @lookupKey arg → null → rowCount=0 path → emptyScatter short-circuit.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ films { filmId filmDetails { actorsByLookup { actorId } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
        assertThat(data).extractingByKey("films", as(list(Map.class))).allSatisfy(f ->
            assertThat(f.get("filmDetails")).asInstanceOf(MAP)
                .extractingByKey("actorsByLookup", as(LIST)).isEmpty());
    }

    // ===== NestingField — plain-object nested types =====

    @Test
    void nestingField_nestedScalars_returnCorrectValues() {
        // Film 1 (ACADEMY DINOSAUR) was seeded with release_year 2006.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { summary { title releaseYear } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("summary", as(MAP))
            .containsEntry("title", "ACADEMY DINOSAUR")
            .containsEntry("releaseYear", 2006);
    }

    @Test
    void nestingField_fieldNameRemap_resolvesToParentColumn() {
        // FilmSummary.originalTitle @field(name: "TITLE") resolves to FILM.TITLE despite
        // the distinct GraphQL field name. Locks the @field(name:) remap at nested depth.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { summary { originalTitle } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("summary", as(MAP))
            .containsEntry("originalTitle", "ACADEMY DINOSAUR");
    }

    @Test
    void nestingField_multiLevelNesting_resolvesThroughTransparentNesting() {
        // Film.info.meta.title + Film.info.meta.length both resolve against the outer
        // Film table. ACADEMY DINOSAUR / 86 minutes in the seed data.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { info { releaseYear meta { title length } } } }");
        var info = assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("info", as(MAP));
        info.containsEntry("releaseYear", 2006);
        info.extractingByKey("meta", as(MAP))
            .containsEntry("title", "ACADEMY DINOSAUR")
            .containsEntry("length", 86);
    }

    @Test
    void nestingField_onlyRequestedColumnsSelected() {
        // Requesting only summary.title must project FILM.TITLE — not releaseYear —
        // since $project is selection-aware. The correct value is returned.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { summary { title } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("summary", as(MAP))
            .containsOnlyKeys("title")
            .containsEntry("title", "ACADEMY DINOSAUR");
    }

    @Test
    void nestingField_projectedLeaves_agreeWithTheirFlatSiblings() {
        // The two projected leaves admitted at nested depth, each also declared flat on Film:
        // a scalar @field + @reference projection (languageName) and an @externalField expression
        // (isEnglish). Nested and flat must agree, which is the parent-correlation assertion —
        // the nested unit's $project receives the anchor's own table local, so a correlation that
        // lost the parent would diverge from the flat sibling rather than fail loudly.
        //
        // Also pins two things the nested path could get wrong on its own: the aliased duplicate
        // selection (a: languageName) resolves through the "__rk_" + resultKey read rather than
        // colliding on a field-named SQL alias, and the second level of nesting projects against
        // the inner anchor.
        Map<String, Object> data = execute("""
            { films {
                filmId
                languageName
                isEnglish
                projected {
                    languageName
                    a: languageName
                    isEnglish
                    inner { languageName isEnglish }
                }
            } }
            """);
        var films = assertThat(seededById(data, "films")).hasSize(5);
        films.allSatisfy(f -> {
            // language.name is char(20) in Sakila, so PostgreSQL pads — strip before compare.
            var flatLanguageName = ((String) f.get("languageName")).strip();
            assertThat(flatLanguageName).isEqualTo("English");
            assertThat(f.get("isEnglish")).isEqualTo(Boolean.TRUE);

            var projected = assertThat(f.get("projected")).asInstanceOf(MAP);
            projected.extractingByKey("languageName", as(STRING))
                .satisfies(v -> assertThat(v.strip()).isEqualTo(flatLanguageName));
            projected.extractingByKey("a", as(STRING))
                .satisfies(v -> assertThat(v.strip()).isEqualTo(flatLanguageName));
            projected.containsEntry("isEnglish", f.get("isEnglish"));

            var inner = projected.extractingByKey("inner", as(MAP));
            inner.extractingByKey("languageName", as(STRING))
                .satisfies(v -> assertThat(v.strip()).isEqualTo(flatLanguageName));
            inner.containsEntry("isEnglish", f.get("isEnglish"));
        });
    }

    @Test
    void nestingField_outerListOfFilms_nestedResolvesPerRow() {
        // Requesting summary across the films root list: each row carries its own
        // FilmSummary projection, including the per-row release_year.
        Map<String, Object> data = execute("{ films { filmId summary { releaseYear } } }");
        assertThat(seededById(data, "films")).hasSize(5).allSatisfy(f ->
            // All seeded films carry release_year 2006
            assertThat(f.get("summary")).asInstanceOf(MAP)
                .containsKey("releaseYear")
                .containsEntry("releaseYear", 2006));
    }

    @Test
    void nestingField_siblingOfTableFields_doesNotDisrupt() {
        // Nesting field projects via $project on the same outer row as sibling column
        // fields; both must come back correctly on the same query.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { filmId title summary { releaseYear } } }");
        var film = assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP));
        film.containsEntry("filmId", 1)
            .containsEntry("title", "ACADEMY DINOSAUR");
        film.extractingByKey("summary", as(MAP))
            .containsEntry("releaseYear", 2006);
    }

    // ===== NestingField: nested inline table children, plain and lookup-keyed (sfName threading) =====

    @Test
    void nestingField_withNestedInlineTableField_resolvesViaOuterTableAlias() {
        // Film.inlineBundle.language is an inline TableField nested inside a NestingField.
        // The switch arm at depth 1 references sf1.getSelectionSet() (not sf), proving the
        // sfName parameter is threaded through InlineTableFieldEmitter. Without it the
        // generated code would fail to compile (undefined sf at depth 1).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { inlineBundle { language { languageId name } } } }");
        var language = assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("inlineBundle", as(MAP))
            .extractingByKey("language", as(MAP));
        language.containsEntry("languageId", 1);
        String name = language.extractingByKey("name", as(STRING)).actual();
        assertThat(name.trim()).isEqualTo("English");
    }

    @Test
    void nestingField_withNestedInlineLookupTableField_appliesLookupKey() {
        // Film.inlineBundle.actorsByKey is an inline lookup-keyed child nested inside a
        // NestingField. Exercises the sf1-threaded path through the LookupMultiset render arm
        // (inputRows call, empty-input short-circuit, buildInnerSelect all use sfName).
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { inlineBundle { actorsByKey(actor_id: [1, 2]) { actorId firstName } } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("inlineBundle", as(MAP))
            .extractingByKey("actorsByKey", as(list(Map.class)))
            .extracting(a -> a.get("firstName"))
            .containsExactlyInAnyOrder("PENELOPE", "NICK");
    }

    @Test
    void nestingField_withNestedInlineLookupTableField_emptyInputShortCircuit() {
        // Empty @lookupKey list hits the rows.length == 0 short-circuit branch in
        // the LookupMultiset render arm, which also uses sfName in the falseCondition
        // multiset. Parent row still carries the slot, populated as an empty list.
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\"]) { inlineBundle { actorsByKey(actor_id: []) { actorId } } } }");
        assertThat(data).extractingByKey("filmById", as(LIST))
            .first(as(MAP))
            .extractingByKey("inlineBundle", as(MAP))
            .extractingByKey("actorsByKey", as(LIST)).isEmpty();
    }

    // ===== Faceted batched child and @table interface connections =====
    // Seeded, film 1 casts PENELOPE GUINESS and NICK WAHLBERG, film 2 PENELOPE GUINESS and ED CHASE.
    // Other classes may commit film_actor rows of their own, a seeded actor in a seeded film
    // included, so a film's buckets are held to the film's own page read in the same snapshot
    // (bucketsOf), and the page to the seeded cast it must contain.

    @SuppressWarnings("unchecked")
    private static Map<Integer, Map<String, Object>> connectionsByFilm(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get("filmById")).stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (Map<String, Object>) f.get(field)));
    }

    @SuppressWarnings("unchecked")
    private static List<org.assertj.core.groups.Tuple> facetBuckets(Map<String, Object> connection, String facet) {
        return buckets((List<Map<String, Object>>) ((Map<String, Object>) connection.get("facets")).get(facet));
    }

    /** One column of a connection's {@code nodes}, in page order. */
    @SuppressWarnings("unchecked")
    private static List<Object> column(Map<String, Object> connection, String column) {
        return ((List<Map<String, Object>>) connection.get("nodes")).stream().map(n -> n.get(column)).toList();
    }

    /** One column of the nodes whose {@code where} column holds {@code value}, in page order. */
    @SuppressWarnings("unchecked")
    private static List<Object> column(Map<String, Object> connection, String column, String where, Object value) {
        return ((List<Map<String, Object>>) connection.get("nodes")).stream()
            .filter(n -> value.equals(n.get(where))).map(n -> n.get(column)).toList();
    }

    /**
     * The buckets a facet over {@code values} answers, in the facets' own order: count descending,
     * then value. For holding a parent's buckets to its whole page, read in the same snapshot.
     */
    private static List<org.assertj.core.groups.Tuple> bucketsOf(List<Object> values) {
        var counts = values.stream().map(String.class::cast).collect(java.util.stream.Collectors.groupingBy(
            v -> v, java.util.TreeMap::new, java.util.stream.Collectors.counting()));
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
            .map(e -> org.assertj.core.groups.Tuple.tuple(e.getKey(), e.getValue().intValue()))
            .toList();
    }

    @Test
    void actorsFaceted_countsPerParent_inOneFacetStatementPerBatch() {
        // One statement for the films, one for the batch's pages, one for every film's facets.
        inSnapshot(snapshot -> {
            QUERY_COUNT.set(0);
            Map<String, Object> data = executeOn(snapshot, """
                { filmById(film_id: ["1", "2"]) { filmId actorsFaceted {
                    nodes { actorId lastName firstName } pageInfo { hasNextPage }
                    facets { lastName { value count } firstName { value count } }
                } } }""");
            assertThat(QUERY_COUNT.get()).isEqualTo(3);
            var byFilm = connectionsByFilm(data, "actorsFaceted");
            assertThat(column(byFilm.get(1), "actorId")).containsSubsequence(1, 2);
            assertThat(column(byFilm.get(2), "actorId")).containsSubsequence(1, 3);
            for (var film : List.of(1, 2)) {
                var connection = byFilm.get(film);
                assertThat((Map<String, Object>) connection.get("pageInfo")).containsEntry("hasNextPage", false);
                assertThat(facetBuckets(connection, "lastName")).as("film " + film)
                    .containsExactlyElementsOf(bucketsOf(column(connection, "lastName")));
                assertThat(facetBuckets(connection, "firstName")).as("film " + film)
                    .containsExactlyElementsOf(bucketsOf(column(connection, "firstName")));
            }
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void castFaceted_underNestingType_countsPerParentFilm() {
        // The faceted child sits in FilmInfo, a plain object bound to the film row: its facets are
        // counted per parent film just as Film.actorsFaceted's are.
        inSnapshot(snapshot -> {
            QUERY_COUNT.set(0);
            Map<String, Object> data = executeOn(snapshot, """
                { filmById(film_id: ["1", "2"]) { filmId info { castFaceted {
                    nodes { actorId lastName } pageInfo { hasNextPage }
                    facets { lastName { value count } }
                } } } }""");
            assertThat(QUERY_COUNT.get()).isEqualTo(3);
            var byFilm = ((List<Map<String, Object>>) data.get("filmById")).stream().collect(
                java.util.stream.Collectors.toMap(f -> (Integer) f.get("filmId"),
                    f -> (Map<String, Object>) ((Map<String, Object>) f.get("info")).get("castFaceted")));
            assertThat(column(byFilm.get(1), "actorId")).containsSubsequence(1, 2);
            assertThat(column(byFilm.get(2), "actorId")).containsSubsequence(1, 3);
            for (var film : List.of(1, 2)) {
                var connection = byFilm.get(film);
                assertThat((Map<String, Object>) connection.get("pageInfo")).containsEntry("hasNextPage", false);
                assertThat(facetBuckets(connection, "lastName")).as("film " + film)
                    .containsExactlyElementsOf(bucketsOf(column(connection, "lastName")));
            }
        });
    }

    @Test
    void actorsFaceted_filterOnOneFacet_ownCountsUnchanged_siblingRestrictedPerParent() {
        // Filtering on lastName leaves lastName's own buckets as the unfiltered page makes them and
        // restricts firstName's, and the page, to each film's GUINESS rows.
        inSnapshot(snapshot -> {
            var unfiltered = connectionsByFilm(executeOn(snapshot, """
                { filmById(film_id: ["1", "2"]) { filmId actorsFaceted {
                    nodes { lastName firstName } pageInfo { hasNextPage }
                } } }"""), "actorsFaceted");
            var byFilm = connectionsByFilm(executeOn(snapshot, """
                { filmById(film_id: ["1", "2"]) { filmId actorsFaceted(filter: { lastName: ["GUINESS"] }) {
                    nodes { lastName firstName }
                    facets { lastName { value count } firstName { value count } }
                } } }"""), "actorsFaceted");
            assertThat(column(unfiltered.get(1), "lastName")).contains("GUINESS", "WAHLBERG");
            for (var film : List.of(1, 2)) {
                var all = unfiltered.get(film);
                var filtered = byFilm.get(film);
                assertThat((Map<String, Object>) all.get("pageInfo")).containsEntry("hasNextPage", false);
                assertThat(facetBuckets(filtered, "lastName")).as("film " + film)
                    .containsExactlyElementsOf(bucketsOf(column(all, "lastName")));
                assertThat(facetBuckets(filtered, "firstName")).as("film " + film)
                    .containsExactlyElementsOf(bucketsOf(column(all, "firstName", "lastName", "GUINESS")));
                assertThat(column(filtered, "firstName")).as("film " + film)
                    .isEqualTo(column(all, "firstName", "lastName", "GUINESS"))
                    .contains("PENELOPE");
                assertThat(column(filtered, "lastName")).as("film " + film).containsOnly("GUINESS");
            }
        });
    }

    @Test
    void actorsFaceted_referenceFacet_countsEachParentsActorsOncePerTitle() {
        // filmTitle runs from each actor to every film they play in, and a bucket counts the
        // parent's actors who play in a film of that title, which is what filtering the parent's
        // actors on that title returns. Its own title holds every actor of the film once; the
        // other seeded film's title holds at least the actors the two films share, PENELOPE among
        // them, and no actor outside the film.
        inSnapshot(snapshot -> {
            var casts = connectionsByFilm(executeOn(snapshot, """
                { filmById(film_id: ["1", "2"]) { filmId actorsFaceted {
                    nodes { actorId } pageInfo { hasNextPage }
                    facets { filmTitle { value count } }
                } } }"""), "actorsFaceted");
            var shared = column(casts.get(1), "actorId").stream()
                .filter(column(casts.get(2), "actorId")::contains).toList();
            for (var film : List.of(1, 2)) {
                var connection = casts.get(film);
                var cast = column(connection, "actorId");
                assertThat((Map<String, Object>) connection.get("pageInfo")).containsEntry("hasNextPage", false);
                String own = SEEDED_FILM_TITLES.get(film - 1);
                String other = SEEDED_FILM_TITLES.get(2 - film);
                var buckets = facetBuckets(connection, "filmTitle");
                assertThat(buckets).as("film " + film)
                    .contains(org.assertj.core.groups.Tuple.tuple(own, cast.size()));
                for (var bucket : buckets) {
                    Object title = bucket.toList().get(0);
                    if (!SEEDED_FILM_TITLES.contains(title)) continue;
                    var filtered = column(connectionsByFilm(executeOn(snapshot,
                        "{ filmById(film_id: [\"" + film + "\"]) { filmId actorsFaceted(filter: { filmTitle: [\""
                            + title + "\"] }) { nodes { actorId } } } }"), "actorsFaceted").get(film), "actorId");
                    assertThat(bucket.toList().get(1)).as("film " + film + ", " + title).isEqualTo(filtered.size());
                    assertThat(cast).as("film " + film + ", " + title).containsAll(filtered);
                    if (title.equals(other)) {
                        assertThat(filtered).as("film " + film + ", " + title).containsAll(shared).contains(1);
                    }
                }
                assertThat(buckets).extracting(t -> t.toList().get(0)).as("film " + film).contains(other);
            }
        });
    }

    @Test
    void actorsExceptEdFaceted_facetBaseCarriesTheHopFilter() {
        // The path's last hop narrows to actors not named ED, so film 2's page holds its cast but ED
        // CHASE, PENELOPE GUINESS among them, and its facets count that page: no bucket for ED.
        inSnapshot(snapshot -> {
            var cast = connectionsByFilm(executeOn(snapshot, """
                { filmById(film_id: ["2"]) { filmId actorsFaceted {
                    nodes { actorId firstName lastName } pageInfo { hasNextPage }
                } } }"""), "actorsFaceted").get(2);
            assertThat((Map<String, Object>) cast.get("pageInfo")).containsEntry("hasNextPage", false);
            assertThat(column(cast, "actorId")).containsSubsequence(1, 3);
            Map<String, Object> data = executeOn(snapshot, """
                { filmById(film_id: ["2"]) { filmId actorsExceptEdFaceted {
                    nodes { actorId lastName }
                    facets { lastName { value count } }
                } } }""");
            var film2 = connectionsByFilm(data, "actorsExceptEdFaceted").get(2);
            var notEd = ((List<Map<String, Object>>) cast.get("nodes")).stream()
                .filter(n -> !"ED".equals(n.get("firstName"))).toList();
            assertThat(column(film2, "actorId"))
                .isEqualTo(notEd.stream().map(n -> n.get("actorId")).toList())
                .contains(1)
                .doesNotContain(3);
            assertThat(facetBuckets(film2, "lastName"))
                .containsExactlyElementsOf(bucketsOf(notEd.stream().map(n -> n.get("lastName")).toList()));
        });
    }

    @SuppressWarnings("unchecked")
    @Test
    void allContentFaceted_countsOnlyRowsOfAKnownDiscriminatorValue() {
        // The seeded PODCAST row names no participant: it is on no page, so it is in no bucket.
        // Each bucket counts what filtering on its value returns.
        //
        // The property is over the whole table: the field takes no argument that narrows it to the
        // seeded rows, and "the buckets sum to totalCount" is only a claim when both cover the same
        // rows. Other classes may commit content rows of their own, so every number compared here
        // comes from one snapshot (inSnapshot): a sibling's commit cannot fall between two of them.
        inSnapshot(snapshot -> {
            Map<String, Object> data = executeOn(snapshot,
                "{ allContentFaceted { totalCount facets { contentType { value count } } } }");
            var connection = (Map<String, Object>) data.get("allContentFaceted");
            var buckets = (List<Map<String, Object>>) ((Map<String, Object>) connection.get("facets")).get("contentType");
            assertThat(buckets).extracting(b -> b.get("value")).containsExactlyInAnyOrder("FILM", "SHORT");
            assertThat(buckets.stream().mapToInt(b -> (Integer) b.get("count")).sum())
                .isEqualTo(connection.get("totalCount"));
            for (var bucket : buckets) {
                Map<String, Object> filtered = executeOn(snapshot, "{ allContentFaceted(filter: { contentType: ["
                    + bucket.get("value") + "] }) { totalCount } }");
                assertThat(((Map<String, Object>) filtered.get("allContentFaceted")).get("totalCount"))
                    .isEqualTo(bucket.get("count"));
            }
        });
    }

    @Test
    void filmContentsFaceted_countsPerParent_andDropsTheUnknownDiscriminatorValue() {
        // Film 2's content is a FILM row and a PODCAST row; only the FILM row is on its page and in
        // its buckets. Other classes may commit content on films 1 and 2, so the case reads films of
        // its own holding the rows init.sql gives those two.
        int one = ownFilmWithContent("ACADEMY DINOSAUR (extended)", false);
        int two = ownFilmWithContent("ACE GOLDFINGER (extended)", true);
        Map<String, Object> data = execute("""
            { filmById(film_id: ["%d", "%d"]) { filmId filmContentsFaceted {
                totalCount
                facets { contentType { value count } }
            } } }""".formatted(one, two));
        var byFilm = connectionsByFilm(data, "filmContentsFaceted");
        assertThat(facetBuckets(byFilm.get(two), "contentType")).containsExactly(
            org.assertj.core.groups.Tuple.tuple("FILM", 1));
        assertThat(byFilm.get(two).get("totalCount")).isEqualTo(1);
        assertThat(facetBuckets(byFilm.get(one), "contentType")).containsExactly(
            org.assertj.core.groups.Tuple.tuple("FILM", 1));
    }

    // ===== Film.actorsConnection — @splitQuery + @asConnection =====

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_firstPagePerParent_batchesInOneRowsRoundTrip() {
        // film_actor seed: film 1 -> {1, 2}, film 2 -> {1, 3}. Two parent films request
        // actorsConnection(first: 1); the rows method partitions by parent idx, each parent
        // gets its own over-fetched top-2 slice via ROW_NUMBER() OVER (PARTITION BY idx).
        // Total round-trips: 1 (films root) + 1 (batched rowsActorsConnection).
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\", \"2\"]) { filmId actorsConnection(first: 1) "
                + "{ nodes { actorId } pageInfo { hasNextPage hasPreviousPage } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(2);
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (Map<String, Object>) f.get("actorsConnection")));
        List<Map<String, Object>> film1Nodes = (List<Map<String, Object>>) byId.get(1).get("nodes");
        List<Map<String, Object>> film2Nodes = (List<Map<String, Object>>) byId.get(2).get("nodes");
        assertThat(film1Nodes).hasSize(1);
        assertThat(film1Nodes.get(0).get("actorId")).isEqualTo(1);
        assertThat(film2Nodes).hasSize(1);
        assertThat(film2Nodes.get(0).get("actorId")).isEqualTo(1);
        assertThat((Map<String, Object>) byId.get(1).get("pageInfo"))
            .extracting("hasNextPage", "hasPreviousPage").containsExactly(true, false);
        assertThat((Map<String, Object>) byId.get(2).get("pageInfo"))
            .extracting("hasNextPage", "hasPreviousPage").containsExactly(true, false);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_withAfterCursor_pagesForwardPerParent() {
        // Page 1: actorsConnection(first: 1) → actor 1 for film 1, actor 1 for film 2.
        // Use the endCursor from film 1 to page forward; because both parents share the
        // same arg shape, the second query still batches them into one rows round-trip,
        // and each parent's WHERE (cols) > (cursor_vals) filter plays out inside ROW_NUMBER.
        var twins = castTwins();
        Map<String, Object> page1 = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsConnection(first: 1) "
                + "{ edges { cursor } pageInfo { endCursor } } } }");
        String endCursorFilm1 = (String) ((Map<String, Object>) ((Map<String, Object>)
            ((List<Map<String, Object>>) page1.get("filmById")).get(0).get("actorsConnection")).get("pageInfo")).get("endCursor");
        assertThat(endCursorFilm1).isNotNull();
        QUERY_COUNT.set(0);
        Map<String, Object> page2 = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsConnection(first: 10, after: \""
                + endCursorFilm1 + "\") { nodes { actorId } pageInfo { hasNextPage } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) page2.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (Map<String, Object>) f.get("actorsConnection")));
        // Film 1 after actor_id=1 has just actor_id=2; film 2 after actor_id=1 has just actor_id=3.
        assertThat((List<Map<String, Object>>) byId.get(twins.one()).get("nodes"))
            .extracting(n -> n.get("actorId")).containsExactly(2);
        assertThat((List<Map<String, Object>>) byId.get(twins.two()).get("nodes"))
            .extracting(n -> n.get("actorId")).containsExactly(3);
        assertThat(((Map<String, Object>) byId.get(twins.one()).get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_dynamicOrderByArg_sortsEachPartitionByNamedField() {
        // @splitQuery + @asConnection with a dynamic @orderBy
        // argument. The emitted OrderBy helper accepts the FK-chain terminal alias so column refs
        // bind to the aliased jOOQ Actor table. Order by LAST_NAME descending, then take the first
        // row per parent — that's the actor with the latest last_name in each film.
        // Film 1 actors: {PENELOPE GUINESS, NICK WAHLBERG} → last-desc-first = NICK (WAHLBERG).
        // Film 2 actors: {PENELOPE GUINESS, ED CHASE}      → last-desc-first = PENELOPE (GUINESS).
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsOrderedConnection("
                + "order: {field: LAST_NAME, direction: DESC}, first: 1) "
                + "{ nodes { actorId firstName lastName } } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) ((Map<String, Object>) f.get("actorsOrderedConnection")).get("nodes")));
        assertThat(byId.get(twins.one())).hasSize(1);
        assertThat(byId.get(twins.one()).get(0).get("lastName")).isEqualTo("WAHLBERG");
        assertThat(byId.get(twins.two())).hasSize(1);
        assertThat(byId.get(twins.two()).get(0).get("lastName")).isEqualTo("GUINESS");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_dynamicOrderByArgLeftOut_readsEachPartitionInItsDefaultOrder() {
        // The same connection with no order argument reads each film's actors in its @defaultOrder,
        // the primary key ascending: actor 1, PENELOPE GUINESS, comes first in both films.
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsOrderedConnection(first: 1) "
                + "{ nodes { actorId lastName } } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).allSatisfy(film -> assertThat(
            (List<Map<String, Object>>) ((Map<String, Object>) film.get("actorsOrderedConnection")).get("nodes"))
            .extracting(actor -> actor.get("lastName")).containsExactly("GUINESS"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_dynamicOrderByArg_pagesOnInThePickedOrder() {
        // A cursor handed out under the picked order reads the next page in it: film 1's actors by
        // last name descending are WAHLBERG then GUINESS, so the page after the first holds GUINESS.
        var twins = castTwins();
        String query = "{ filmById(film_id: [\"" + twins.one() + "\"]) { actorsOrderedConnection("
            + "order: {field: LAST_NAME, direction: DESC}, first: 1%s) "
            + "{ nodes { lastName } pageInfo { endCursor hasNextPage } } } }";
        Map<String, Object> first = (Map<String, Object>) ((List<Map<String, Object>>) execute(
            String.format(query, "")).get("filmById")).get(0).get("actorsOrderedConnection");
        assertThat((List<Map<String, Object>>) first.get("nodes")).extracting(a -> a.get("lastName"))
            .containsExactly("WAHLBERG");
        var pageInfo = (Map<String, Object>) first.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);
        Map<String, Object> next = (Map<String, Object>) ((List<Map<String, Object>>) execute(
            String.format(query, ", after: \"" + pageInfo.get("endCursor") + "\"")).get("filmById")).get(0)
            .get("actorsOrderedConnection");
        assertThat((List<Map<String, Object>>) next.get("nodes")).extracting(a -> a.get("lastName"))
            .containsExactly("GUINESS");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryList_dynamicOrderByArg_sortsEachParentsRowsByNamedField() {
        // The list-cardinality twin of the connection case above: the same dynamic @orderBy
        // argument on a @splitQuery child that is a plain list. The batched list arm projects
        // the coordinate's ordering into its command row, so the rows method calls the same
        // per-field OrderBy helper; a helper emitted only for connections would leave this
        // coordinate calling a method the fetchers class never wrote.
        // Descending last_name inverts the primary-key default on film 1, so the assertion
        // fails if the argument is ignored and the @defaultOrder fallback runs instead.
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsOrderedBySplit("
                + "order: {field: LAST_NAME, direction: DESC}) { actorId lastName } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) f.get("actorsOrderedBySplit")));
        assertThat(byId.get(twins.one())).extracting(a -> a.get("lastName"))
            .as("film 1's actors by last name descending, not by the primary-key default")
            .containsExactly("WAHLBERG", "GUINESS");
        assertThat(byId.get(twins.two())).extracting(a -> a.get("lastName"))
            .containsExactly("GUINESS", "CHASE");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_backwardPagination_returnsLastNAscending() {
        // last: 1 with no cursor: the CTE inverts the ORDER BY (actor_id DESC) so ROW_NUMBER()
        // picks the largest actor_id per partition, then ConnectionHelper.trim
        // re-reverses back to ascending for the GraphQL client.
        var twins = castTwins();
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsConnection(last: 1) "
                + "{ nodes { actorId } pageInfo { hasNextPage hasPreviousPage } } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (Map<String, Object>) f.get("actorsConnection")));
        // Film 1 last actor is 2; film 2 last actor is 3.
        assertThat((List<Map<String, Object>>) byId.get(twins.one()).get("nodes"))
            .extracting(n -> n.get("actorId")).containsExactly(2);
        assertThat((List<Map<String, Object>>) byId.get(twins.two()).get("nodes"))
            .extracting(n -> n.get("actorId")).containsExactly(3);
        assertThat(((Map<String, Object>) byId.get(twins.one()).get("pageInfo")).get("hasPreviousPage")).isEqualTo(true);
    }

    // ===== Film.actorsConnection — per-parent totalCount =====

    /** The film_actor rows {@code init.sql} seeds, as each seeded film's actor ids in key order. */
    private static final Map<Integer, List<Integer>> SEEDED_CASTS = Map.of(
        1, List.of(1, 2), 2, List.of(1, 3), 3, List.of(1), 4, List.of(2), 5, List.of(3));

    /** Each film of a {@code filmById} answer, by id, to its {@code actorsConnection}'s whole page of actor ids. */
    private static Map<Integer, List<Object>> castPages(Map<String, Object> data) {
        return ((List<Map<String, Object>>) data.get("filmById")).stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> ((List<Map<String, Object>>) ((Map<String, Object>) f.get("actorsConnection")).get("nodes"))
                .stream().map(n -> n.get("actorId")).toList()));
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_totalCount_isParentScoped() {
        // The rows method emits a shared cursor-independent countSource derived table; the
        // batch's one BatchCounts groups it by __idx__ and each per-parent connection's count reads
        // its own slot, so totalCount counts the whole per-parent connection independent of the
        // page size. first: 1 distinguishes the connection count from the page size.
        //
        // Other classes may commit film_actor rows of their own, a seeded actor in a seeded film
        // included, so each film's count is held to that film's whole page read in the same
        // snapshot, and the page to the seeded cast it must contain. Seed: film 1 -> {1, 2},
        // film 2 -> {1, 3}, film 3 -> {1}, film 4 -> {2}, film 5 -> {3}.
        inSnapshot(snapshot -> {
            QUERY_COUNT.set(0);
            Map<String, Object> data = executeOn(snapshot,
                "{ filmById(film_id: [\"1\", \"2\", \"3\", \"4\", \"5\"]) { filmId "
                    + "actorsConnection(first: 1) { totalCount } } }");
            assertThat(QUERY_COUNT.get())
                .as("the root and one grouped count, as for two films; nothing reads the page, so no page statement")
                .isEqualTo(2);
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
            var byId = films.stream().collect(java.util.stream.Collectors.toMap(
                f -> (Integer) f.get("filmId"),
                f -> ((Map<String, Object>) f.get("actorsConnection")).get("totalCount")));

            var pages = castPages(executeOn(snapshot,
                "{ filmById(film_id: [\"1\", \"2\", \"3\", \"4\", \"5\"]) { filmId "
                    + "actorsConnection(first: 100) { nodes { actorId } } } }"));
            assertThat(byId).containsOnlyKeys(SEEDED_CASTS.keySet());
            SEEDED_CASTS.forEach((film, cast) -> {
                assertThat(pages.get(film)).as("film " + film).containsSubsequence(cast.toArray());
                assertThat(byId.get(film)).as("film " + film).isEqualTo(pages.get(film).size());
            });
        });
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_totalCount_isCursorIndependent() {
        // The countSource has no orderBy/seek, so paging past a cursor still reports the full
        // per-parent connection count. Page 1 of a film cast as film 1 yields a cursor; paging
        // after it still reports totalCount 2.
        int film = ownFilm(1, 2);
        Map<String, Object> page1 = execute(
            "{ filmById(film_id: [\"" + film + "\"]) { actorsConnection(first: 1) "
                + "{ totalCount pageInfo { endCursor } } } }");
        Map<String, Object> conn1 = (Map<String, Object>)
            ((List<Map<String, Object>>) page1.get("filmById")).get(0).get("actorsConnection");
        assertThat(conn1.get("totalCount")).isEqualTo(2);
        String endCursor = (String) ((Map<String, Object>) conn1.get("pageInfo")).get("endCursor");
        assertThat(endCursor).isNotNull();

        Map<String, Object> page2 = execute(
            "{ filmById(film_id: [\"" + film + "\"]) { actorsConnection(first: 1, after: \"" + endCursor
                + "\") { totalCount nodes { actorId } } } }");
        Map<String, Object> conn2 = (Map<String, Object>)
            ((List<Map<String, Object>>) page2.get("filmById")).get(0).get("actorsConnection");
        assertThat((List<Map<String, Object>>) conn2.get("nodes"))
            .extracting(n -> n.get("actorId")).containsExactly(2);
        assertThat(conn2.get("totalCount")).isEqualTo(2);
    }

    @Test
    void splitQueryConnection_totalCount_isLazyOnSelection() {
        // graphql-java only invokes the registered totalCount resolver on selection: nothing
        // extra when the field is unselected, one grouped count for the batch when it is.
        QUERY_COUNT.set(0);
        execute("{ filmById(film_id: [\"1\", \"2\"]) { filmId actorsConnection(first: 1) "
            + "{ nodes { actorId } } } }");
        assertThat(QUERY_COUNT.get())
            .as("the root and one batched page statement; no count")
            .isEqualTo(2);

        QUERY_COUNT.set(0);
        execute("{ filmById(film_id: [\"1\", \"2\"]) { filmId actorsConnection(first: 1) "
            + "{ nodes { actorId } totalCount } } }");
        assertThat(QUERY_COUNT.get())
            .as("the same two plus one grouped count statement for the batch")
            .isEqualTo(3);
    }

    @Test
    void splitQueryConnection_negativeFirst_surfacesClientErrorThroughAsyncArm() {
        // Load-bearing test for the async no-channel arm: the nested (DataLoader-based)
        // connection's pageRequest guard throws inside the batch lambda, DataLoader wraps it in
        // a CompletionException, and the fetcher's .exceptionally arm
        // (surfaceClientErrorOrRedact) must unwrap the cause chain and surface the real message.
        // A root-connection test alone would not cover this arm; the sync catch arm surfaces
        // client errors independently.
        var result = executeRaw(
            "{ filmById(film_id: [\"1\"]) { actorsConnection(first: -1) { nodes { lastName } } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("first must not be negative (was: -1)");
    }

    // ===== A connection whose selection reads no rows runs no page query =====

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_countOnly_runsNoPageStatement() {
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId actorsConnection(first: 1) { totalCount } } }");
        assertThat(QUERY_COUNT.get()).as("the root and the grouped count").isEqualTo(2);
        var films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).extracting(f -> ((Map<String, Object>) f.get("actorsConnection")).get("totalCount"))
            .containsExactlyInAnyOrder(2, 2);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_pageInfoAlone_stillRunsThePageStatement() {
        // pageInfo reads the page: hasNextPage is answered from the over-fetched row, which is
        // why first: 0 is not the trigger either. Seeded, film 1 has two actors and film 4 one;
        // other classes may commit film_actor rows of their own, so each film's hasNextPage is held
        // to its whole page read in the same snapshot: there is a next page exactly when the film
        // has more actors than first.
        inSnapshot(snapshot -> {
            var pages = castPages(executeOn(snapshot, "{ filmById(film_id: [\"1\", \"4\"]) { filmId "
                + "actorsConnection(first: 100) { nodes { actorId } } } }"));
            assertThat(pages.get(1)).containsSubsequence(SEEDED_CASTS.get(1).toArray());
            assertThat(pages.get(4)).containsSubsequence(SEEDED_CASTS.get(4).toArray());
            for (var first : List.of(1, 0)) {
                QUERY_COUNT.set(0);
                Map<String, Object> data = executeOn(snapshot, "{ filmById(film_id: [\"1\", \"4\"]) { filmId "
                    + "actorsConnection(first: " + first + ") { pageInfo { hasNextPage } } } }");
                assertThat(QUERY_COUNT.get()).as("the root and the batched page, first: " + first).isEqualTo(2);
                var byId = ((List<Map<String, Object>>) data.get("filmById")).stream()
                    .collect(java.util.stream.Collectors.toMap(f -> (Integer) f.get("filmId"),
                        f -> ((Map<String, Object>) ((Map<String, Object>) f.get("actorsConnection"))
                            .get("pageInfo")).get("hasNextPage")));
                assertThat(byId).as("first: " + first)
                    .containsEntry(1, pages.get(1).size() > first)
                    .containsEntry(4, pages.get(4).size() > first);
            }
        });
    }

    @Test
    void splitQueryConnection_negativeFirst_countOnly_surfacesTheSameClientError() {
        // The page request runs before the guard, so its argument checks hold on a selection
        // that reads no page.
        var result = executeRaw(
            "{ filmById(film_id: [\"1\"]) { actorsConnection(first: -1) { totalCount } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("first must not be negative (was: -1)");
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitQueryConnection_aliasesWithDifferentSelections_neverShareABatch() {
        // Two aliased occurrences batch apart, each on its own selection: a reads only its count
        // and b only its rows, so one page statement (b) and one grouped count (a) run.
        // Seed: film 1 -> {1, 2}, film 2 -> {1, 3}.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ filmById(film_id: [" + twins.ids() + "]) { filmId "
            + "a: actorsConnection(first: 0) { totalCount } "
            + "b: actorsConnection(first: 2) { edges { node { actorId } } } } }");
        assertThat(QUERY_COUNT.get()).as("the root, b's page and a's grouped count").isEqualTo(3);
        var byId = ((List<Map<String, Object>>) data.get("filmById")).stream()
            .collect(java.util.stream.Collectors.toMap(f -> (Integer) f.get("filmId"), f -> f));
        for (var film : List.of(twins.one(), twins.two())) {
            var a = (Map<String, Object>) byId.get(film).get("a");
            assertThat(a.get("totalCount")).as("film " + film).isEqualTo(2);
        }
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) byId.get(twins.one()).get("b")).get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("actorId")).containsExactly(1, 2);
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) byId.get(twins.two()).get("b")).get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("actorId")).containsExactly(1, 3);
    }

    @Test
    void rootConnection_countOnly_runsOnlyTheCount() {
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ filmsOrderedConnection(rating: PG) { totalCount } }");
        assertThat(QUERY_COUNT.get()).as("the count alone").isEqualTo(1);
        assertThat(data).extractingByKey("filmsOrderedConnection", as(MAP))
            .containsEntry("totalCount", 2);
    }

    @Test
    void facetedRootConnection_countOrFacetsOnly_runsNoPageStatement() {
        // A faceted root renders through the launcher's connection body, the other root body.
        QUERY_COUNT.set(0);
        execute("{ filmsFaceted { totalCount } }");
        assertThat(QUERY_COUNT.get()).as("the count alone").isEqualTo(1);

        var facets = "facets { rating { value count } }";
        QUERY_COUNT.set(0);
        execute("{ filmsFaceted { " + facets + " } }");
        int facetsOnly = QUERY_COUNT.get();
        QUERY_COUNT.set(0);
        execute("{ filmsFaceted { " + facets + " nodes { title } } }");
        assertThat(facetsOnly).as("the facets alone run one statement fewer than beside the rows")
            .isEqualTo(QUERY_COUNT.get() - 1);
    }

    @Test
    void discriminatedRootConnection_countOnly_runsOnlyTheCount() {
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ allPartiesConnection(first: 2) { totalCount } }");
        assertThat(QUERY_COUNT.get()).as("the count alone").isEqualTo(1);
        assertThat(data).extractingByKey("allPartiesConnection", as(MAP))
            .containsEntry("totalCount", 3);
    }

    @Test
    void polymorphicRootConnection_countOnly_runsOnlyTheCount() {
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ searchConnection(first: 1) { totalCount } }");
        assertThat(QUERY_COUNT.get()).as("the count alone").isEqualTo(1);
        assertThat(data).extractingByKey("searchConnection", as(MAP))
            .extractingByKey("totalCount", as(INTEGER)).isGreaterThanOrEqualTo(8);
    }

    @SuppressWarnings("unchecked")
    @Test
    void polymorphicChildConnection_countOnly_runsNoPageStatement() {
        var query = """
            { customerById(customer_id: ["2"], store_id: "1") {
                address { addressId occupantsConnection { totalCount %s } }
            } }
            """;
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(query.formatted(""));
        int countOnly = QUERY_COUNT.get();
        assertThat(countOnly).as("the parent read and the grouped count; no stage-1 keys, no participant rows")
            .isEqualTo(2);
        QUERY_COUNT.set(0);
        execute(query.formatted("nodes { __typename }"));
        assertThat(QUERY_COUNT.get())
            .as("beside the rows: stage 1's keys and one statement per participant type, Customer and Staff")
            .isEqualTo(countOnly + 3);
        var address = (Map<String, Object>) ((List<Map<String, Object>>) data.get("customerById"))
            .get(0).get("address");
        assertThat(((Map<String, Object>) address.get("occupantsConnection")).get("totalCount")).isEqualTo(3);
    }

    // ===== Batched reads (plain and lookup-keyed) under NestingField =====

    @SuppressWarnings("unchecked")
    @Test
    void splitTableField_nestedUnderNestingField_batchesPerOuterParent() {
        // FilmInfo.cast is a @splitQuery inside a plain-object NestingField. The outer Film
        // Record is passed through by the NestingField wiring, so key extraction reads
        // FILM_ID off env.getSource() just like at non-nested depth. Two parent films should
        // produce exactly one batched rowsCast invocation.
        // Seed: film 1 → {1, 2}, film 2 → {1, 3}.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId info { cast { actorId } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) ((Map<String, Object>) f.get("info")).get("cast")));
        assertThat(byId.get(twins.one())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 2);
        assertThat(byId.get(twins.two())).extracting(a -> a.get("actorId")).containsExactlyInAnyOrder(1, 3);
    }

    // ===== @condition on INPUT_FIELD_DEFINITION =====

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_tableInput_filtersByFilmId() {
        // FilmConditionInput.filmId carries @condition → condition is classified, wired,
        // and called at runtime. Nested-arg extraction is threaded through ArgCallEmitter,
        // so filmId arrives as the actual String passed in the Map; filmIdCondition builds a
        // real Film.FILM_ID = ? predicate. Expect exactly one row matching filmId == 1.
        Map<String, Object> data = execute(
            "{ filmsWithInputFieldCondition(filter: {filmId: \"1\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsWithInputFieldCondition");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_nestedArgInferredByName_filtersSameAsExplicitArgMapping() {
        // rentalRateRange(table, fra, til) carries no argMapping; the fra/til params bind one
        // level into RentalRateRange.{fra,til} by name. The range [2.00, 3.00] selects exactly the
        // three 2.99 films (ADAPTATION HOLES, AFFAIR PREJUDICE, AGENT TRUMAN): >= 2.0 excludes
        // ACADEMY DINOSAUR (0.99) and <= 3.0 excludes ACE GOLDFINGER (4.99). The unique 3-film
        // result proves BOTH bounds bind to the right nested field — a swapped or dropped bound
        // would yield 0 or 4 films.
        String query = "{ %s(filter: {rentalRateRange: {fra: 2.0, til: 3.0}}) { title } }";
        List<Map<String, Object>> inferred = (List<Map<String, Object>>) execute(
            query.formatted("filmsByRentalRateRange")).get("filmsByRentalRateRange");
        List<Map<String, Object>> explicit = (List<Map<String, Object>>) execute(
            query.formatted("filmsByRentalRateRangeExplicit")).get("filmsByRentalRateRangeExplicit");

        assertThat(inferred).extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");
        // The no-argMapping form filters identically to the explicit-argMapping form.
        assertThat(inferred).containsExactlyInAnyOrderElementsOf(explicit);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldConditionRecord_takesTheInputObjectAsARecord() {
        // RentalRateRange built into RentalRateBand at the input field's @condition: [2.00, 3.00]
        // selects exactly the three 2.99 films, as the scalar-parameter form does.
        List<Map<String, Object>> films = (List<Map<String, Object>>) execute(
            "{ filmsByRecordFilter(filter: {rentalRateRange: {fra: 2.0, til: 3.0}}) { title } }")
            .get("filmsByRecordFilter");

        assertThat(films).extracting(f -> f.get("title"))
            .containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldConditionRecord_takesAListOfRecordsWithMappedEnumValues() {
        // Each TextRatingChoiceInput built into a TextRatingChoice, its rating the database string
        // TextRating maps the value to: NC_17 arrives as "NC-17" and G as "G", selecting
        // ADAPTATION HOLES (NC-17) and the two G films; the GraphQL name "NC_17" would select none.
        List<Map<String, Object>> films = (List<Map<String, Object>>) execute(
            "{ filmsByRecordFilter(filter: {ratings: [{rating: NC_17}, {rating: G}]}) { title } }")
            .get("filmsByRecordFilter");

        assertThat(films).extracting(f -> f.get("title"))
            .containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES", "AFFAIR PREJUDICE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_argMappingNamesFieldsApartFromParameters_bindsEachBound() {
        // RentalRateBounds.{fraVerdi,tilVerdi} share no name with rentalRateRange's fra and til,
        // so only the argMapping binds them. [2.00, 3.00] selects exactly the three 2.99 films; a
        // swapped binding reads [3.00, 2.00] and selects none, an unbound one all.
        List<Map<String, Object>> films = (List<Map<String, Object>>) execute(
            "{ filmsByRentalRateBounds(filter: {bounds: {fraVerdi: 2.0, tilVerdi: 3.0}}) { title } }")
            .get("filmsByRentalRateBounds");

        assertThat(films).extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_customScalarDefaults_bindAsBigDecimalBounds() {
        // The argument default spells bounds [4, 5], which selects ACE GOLDFINGER (4.99) alone;
        // the input fields default to [0, 1], which selects ACADEMY DINOSAUR (0.99) alone. Distinct
        // bounds keep each path honest: had the argument default's BigDecimals not arrived, the
        // field defaults would fill in and the omitted-argument query would answer [0, 1] instead.
        // Bounded to the seed: film.rental_rate defaults to 4.99, so a film another class in this
        // module inserts without naming a rate falls inside [4, 5] while that class runs.
        List<Map<String, Object>> viaArgumentDefault = seededByTitle(execute(
            "{ filmsByRentalRateRangeDefaulted { title } }"), "filmsByRentalRateRangeDefaulted");
        List<Map<String, Object>> viaFieldDefaults = seededByTitle(execute(
            "{ filmsByRentalRateRangeDefaulted(filter: {rentalRateRange: {}}) { title } }"),
            "filmsByRentalRateRangeDefaulted");

        assertThat(viaArgumentDefault).extracting(f -> f.get("title")).containsExactly("ACE GOLDFINGER");
        assertThat(viaFieldDefaults).extracting(f -> f.get("title")).containsExactly("ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void customScalarDefaults_introspectAsTheAuthoredLiterals() {
        // Custom-scalar defaults are wired as the authored literal and coerced by the real scalar,
        // so introspection prints them as written; an AST toString ("IntValue{value=0}") never
        // reaches the runtime schema. Covers the three emission sites (input field, field argument,
        // directive-definition argument) and a list default, beside an undefaulted field and the
        // synthesised connection `first` default. One request per introspection root, since
        // graphql-java's bad-faith guard rejects a repeated __type.
        assertThat(defaultsByName(inputFieldsOf("RentalRateRangeDefaulted")))
            .containsExactlyInAnyOrderEntriesOf(Map.of("fra", "0", "til", "1"));
        assertThat(inputFieldsOf("RentalRateRange")).extracting(f -> f.get("defaultValue")).containsOnlyNulls();

        var queryFields = (List<Map<String, Object>>) ((Map<String, Object>) execute(
            "{ __type(name: \"Query\") { fields { name args { name defaultValue } } } }")
            .get("__type")).get("fields");
        assertThat(defaultsByName(argsOf(queryFields, "filmsByRentalRateRangeDefaulted")))
            .containsExactlyEntriesOf(Map.of("filter", "{rentalRateRange : {fra : 4, til : 5}}"));
        assertThat(defaultsByName(argsOf(queryFields, "actorsByFilmFilterConnection")))
            .containsEntry("first", "10");

        Map<String, Object> data = execute(
            "{ __schema { directives { name args { name type { name ofType { name } } defaultValue } } } }");
        var directives = (List<Map<String, Object>>) ((Map<String, Object>) data.get("__schema")).get("directives");
        var rateTolerance = directives.stream().filter(d -> "rateTolerance".equals(d.get("name"))).findFirst().orElseThrow();
        var rateArgs = (List<Map<String, Object>>) rateTolerance.get("args");
        assertThat(defaultsByName(rateArgs))
            .containsExactlyInAnyOrderEntriesOf(Map.of("min", "0", "steps", "[1, 2]"));
        // The definition's argument types name the real scalar, not a String placeholder, which is
        // what lets the literal defaults validate against BigDecimal at schema build.
        assertThat(rateArgs).extracting(a -> {
                var type = (Map<String, Object>) a.get("type");
                return type.get("name") != null ? type.get("name") : ((Map<String, Object>) type.get("ofType")).get("name");
            })
            .containsOnly("BigDecimal");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> inputFieldsOf(String typeName) {
        return (List<Map<String, Object>>) ((Map<String, Object>) execute(
            "{ __type(name: \"" + typeName + "\") { inputFields { name defaultValue } } }")
            .get("__type")).get("inputFields");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> argsOf(List<Map<String, Object>> fields, String fieldName) {
        return (List<Map<String, Object>>) fields.stream()
            .filter(f -> fieldName.equals(f.get("name")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no field " + fieldName))
            .get("args");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> defaultsByName(Object namedValues) {
        var out = new java.util.LinkedHashMap<String, Object>();
        for (var v : (List<Map<String, Object>>) namedValues) out.put((String) v.get("name"), v.get("defaultValue"));
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_plainInput_filmTable_filtersByFilmId() {
        // PlainFilmIdInput → PojoInputType → PlainInputArg at the call site. filmId resolves
        // against film → ColumnField with condition is classified, walkInputFieldConditions
        // collects it, and nested-arg extraction delivers the value to filmIdCondition.
        Map<String, Object> data = execute(
            "{ filmsByPlainInput(filter: {filmId: \"2\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByPlainInput");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_tableInput_overrideFlagOnRealColumn_explicitMethodStillFires() {
        // FilmConditionInputWithOverrideField.filmId carries @condition(override:true).
        // On a field that carries only an explicit @condition with no un-annotated siblings,
        // there's no implicit predicate to suppress, so the override flag is a no-op here;
        // the explicit method still fires. Runtime effect: filter by the passed filmId.
        Map<String, Object> data = execute(
            "{ filmsWithInputFieldOverride(filter: {filmId: \"3\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsWithInputFieldOverride");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_tableInput_outerOverride_preservesInnerExplicitMethod() {
        // Divergence-pinning: outer @condition(override:true) composed with inner
        // @condition on FilmConditionInput.filmId. Legacy "outer owns everything" would
        // drop filmIdCondition and return films 2..5 (outerOverrideMethod is film_id >= 2).
        // Rewrite preserves inner explicit methods across the boundary, producing
        // (film_id >= 2) AND (film_id = 1) → no rows. A regression to legacy semantics
        // would make films non-empty and break this test by name.
        Map<String, Object> data = execute(
            "{ filmsOuterOverrideFilterInput(filter: {filmId: \"1\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsOuterOverrideFilterInput");
        assertThat(films).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_nestedTwoLevel_pathWalksThroughNestingField() {
        // NestedFilmInput (outer @table) contains NestingField 'inner' (plain InnerFilmInput);
        // InnerFilmInput.filmId carries @condition. walkInputFieldConditions recurses with
        // leafPath=["inner", "filmId"]; ArgCallEmitter emits a two-level instanceof-Map
        // ternary chain to reach env.getArgument("filter").get("inner").get("filmId").
        Map<String, Object> data = execute(
            "{ filmsNestedInput(filter: {inner: {filmId: \"3\"}}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsNestedInput");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(3);
    }

    // ===== Filter field typed as a list of input objects =====

    @SuppressWarnings("unchecked")
    private List<String> filmActorPairs(String field, String argument) {
        Map<String, Object> data = execute("{ " + field + argument + " { actorId filmId } }");
        var rows = (List<Map<String, Object>>) data.get(field);
        return rows.stream().map(r -> r.get("actorId") + "/" + r.get("filmId")).sorted().toList();
    }

    /** The film_actor pairs {@code init.sql} seeds, as actor/film, sorted. */
    private static final List<String> SEEDED_FILM_ACTOR_PAIRS =
        List.of("1/1", "1/2", "1/3", "2/1", "2/4", "3/2", "3/5");

    private static List<String> seededPairs(List<String> pairs) {
        return pairs.stream().filter(SEEDED_FILM_ACTOR_PAIRS::contains).toList();
    }

    @Test
    void listOfInputFilter_matchesRowsEqualToAnElement() {
        // (actor_id, film_id) IN ((1, 1), (3, 2)). Two independent IN lists would also admit
        // (1, 2), which is a seed row no element names.
        assertThat(filmActorPairs("filmActorsByPairs",
            "(filter: {pairs: [{actorId: 1, filmId: 1}, {actorId: 3, filmId: 2}]})"))
            .containsExactly("1/1", "3/2");
    }

    @Test
    void listOfInputFilter_singleObjectIsCoercedToOneElement() {
        assertThat(filmActorPairs("filmActorsByPairs", "(filter: {pairs: {actorId: 2, filmId: 4}})"))
            .containsExactly("2/4");
    }

    @Test
    void listOfInputFilter_emptyNullOrAbsentListAppliesNoFilter() {
        // The seeded pairs only: a sibling class also writes film_actor rows, so the unfiltered read
        // is narrowed to the pairs init.sql seeds before it is compared.
        var all = SEEDED_FILM_ACTOR_PAIRS;
        assertThat(seededPairs(filmActorPairs("filmActorsByPairs", "(filter: {pairs: []})"))).isEqualTo(all);
        assertThat(seededPairs(filmActorPairs("filmActorsByPairs", "(filter: {pairs: null})"))).isEqualTo(all);
        assertThat(seededPairs(filmActorPairs("filmActorsByPairs", "(filter: {})"))).isEqualTo(all);
        assertThat(seededPairs(filmActorPairs("filmActorsByPairs", ""))).isEqualTo(all);
    }

    @Test
    void listOfInputFilter_nullElementMatchesNothing() {
        assertThat(filmActorPairs("filmActorsByPairs",
            "(filter: {pairs: [{actorId: 1, filmId: 1}, null]})")).containsExactly("1/1");
        // Not dropped: [null] is a filter that matches nothing, not an empty list.
        assertThat(filmActorPairs("filmActorsByPairs", "(filter: {pairs: [null]})")).isEmpty();
    }

    @Test
    void listOfInputFilter_asTheArgumentItself() {
        assertThat(filmActorPairs("filmActorsByPairList",
            "(pairs: [{actorId: 1, filmId: 1}, {actorId: 3, filmId: 2}])"))
            .containsExactly("1/1", "3/2");
    }

    // ===== A nullable element field does not constrain when left out =====

    /** The seeded films the query returned, sorted by id; other classes' films are not this case's. */
    @SuppressWarnings("unchecked")
    private List<Integer> filmIdsOf(String field, String argument) {
        Map<String, Object> data = execute("{ " + field + argument + " { filmId } }");
        var rows = (List<Map<String, Object>>) data.get(field);
        return seededById(rows).stream().map(r -> (Integer) r.get("filmId")).sorted().toList();
    }

    @Test
    void partialListOfInputFilter_leftOutCellMatchesEveryValueIncludingNull() {
        // Every film is in language 1; film 4 has no original language and still matches.
        assertThat(filmIdsOf("filmsByLanguagePairs", "(filter: {pairs: [{languageId: 1}]})"))
            .containsExactly(1, 2, 3, 4, 5);
        assertThat(filmIdsOf("filmsByLanguagePairs",
            "(filter: {pairs: [{languageId: 1, originalLanguageId: 2}]})"))
            .containsExactly(2, 3);
    }

    @Test
    void partialListOfInputFilter_explicitNullReadsAsAbsent() {
        assertThat(filmIdsOf("filmsByLanguagePairs",
            "(filter: {pairs: [{languageId: 1, originalLanguageId: null}]})"))
            .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void partialListOfInputFilter_isTheUnionOverElements() {
        // No film is in language 2, so the partial element widens nothing.
        assertThat(filmIdsOf("filmsByLanguagePairs",
            "(filter: {pairs: [{languageId: 2}, {languageId: 1, originalLanguageId: 3}]})"))
            .containsExactly(1);
    }

    @Test
    void partialListOfInputFilter_nullElementMatchesNothing() {
        assertThat(filmIdsOf("filmsByLanguagePairs",
            "(filter: {pairs: [{languageId: 1, originalLanguageId: 3}, null]})"))
            .containsExactly(1);
        assertThat(filmIdsOf("filmsByLanguagePairs", "(filter: {pairs: [null]})")).isEmpty();
    }

    @Test
    void allOptionalListOfInputFilter_elementGivingNothingMatchesEveryRow() {
        assertThat(filmIdsOf("filmsByOptionalLanguages", "(filter: {languages: [{}]})"))
            .containsExactly(1, 2, 3, 4, 5);
        // Beside an element that matches nothing, the empty element must still match every film:
        // read as jOOQ's noCondition() it would drop out of the OR and leave language 2 alone.
        assertThat(filmIdsOf("filmsByOptionalLanguages", "(filter: {languages: [{languageId: 2}, {}]})"))
            .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void partialListOfInputFilter_absentOrEmptyListAppliesNoFilter() {
        assertThat(filmIdsOf("filmsByLanguagePairs", "")).containsExactly(1, 2, 3, 4, 5);
        assertThat(filmIdsOf("filmsByLanguagePairs", "(filter: {})")).containsExactly(1, 2, 3, 4, 5);
        assertThat(filmIdsOf("filmsByLanguagePairs", "(filter: {pairs: []})")).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void allOptionalListOfInputFilter_readsThroughANullableNestedInput() {
        assertThat(filmIdsOf("filmsByOptionalLanguages", "(filter: {languages: [{original: {id: 2}}]})"))
            .containsExactly(2, 3);
        assertThat(filmIdsOf("filmsByOptionalLanguages", "(filter: {languages: [{languageId: 2, original: null}]})"))
            .isEmpty();
        assertThat(filmIdsOf("filmsByOptionalLanguages",
            "(filter: {languages: [{original: {id: 1}}, {original: {id: 3}}]})"))
            .containsExactly(1, 5);
    }

    @Test
    void reachedPartialListOfInputFilter_comparesTheCellsAnElementGives() {
        // Italian is language 2 (films 2 and 3), English language 1 (film 5).
        assertThat(filmIdsOf("filmsByOriginalLanguages", "(filter: {languages: [{name: \"Italian\"}]})"))
            .containsExactly(2, 3);
        assertThat(filmIdsOf("filmsByOriginalLanguages",
            "(filter: {languages: [{languageId: 3}, {name: \"English\"}]})"))
            .containsExactly(1, 5);
    }

    @Test
    void reachedPartialListOfInputFilter_elementGivingNothingMatchesRowsThatReachOne() {
        // Film 4 reaches no original language, so no reached row can equal even the empty element.
        assertThat(filmIdsOf("filmsByOriginalLanguages", "(filter: {languages: [{}]})"))
            .containsExactly(1, 2, 3, 5);
    }

    @SuppressWarnings("unchecked")
    private List<String> names(String field, String argument, String nameField) {
        Map<String, Object> data = execute("{ " + field + argument + " { " + nameField + " } }");
        var rows = (List<Map<String, Object>>) data.get(field);
        return rows.stream().map(r -> (String) r.get(nameField)).sorted().toList();
    }

    @SuppressWarnings("unchecked")
    private List<Integer> filmIds(String argument) {
        Map<String, Object> data = execute("{ filmsByCastNames" + argument + " { filmId } }");
        var rows = (List<Map<String, Object>>) data.get("filmsByCastNames");
        return rows.stream().map(r -> (Integer) r.get("filmId")).sorted().toList();
    }

    private static final List<String> ALL_CUSTOMERS =
        List.of("Barbara", "Elizabeth", "Linda", "Mary", "Patricia");

    @Test
    void reachedListOfInputFilter_matchesCustomersWhoseAddressEqualsAnElement() {
        // (district, city_id) IN (...) on the joined address row. Alberta is city 1 (addresses 1
        // and 3), Lazio city 2 and Tasmania city 1, so only the first element names an address.
        // Comparing the fields independently would admit every customer.
        assertThat(names("customersByAddresses", "(filter: {addresses: ["
            + "{district: \"Alberta\", cityId: \"1\"}, {district: \"Tasmania\", cityId: \"2\"},"
            + " {district: \"Lazio\", cityId: \"1\"}]})", "firstName"))
            .containsExactly("Barbara", "Linda", "Mary");
    }

    @Test
    void reachedListOfInputFilter_singleObjectIsCoercedToOneElement() {
        assertThat(names("customersByAddresses",
            "(filter: {addresses: {district: \"Lazio\", cityId: \"2\"}})", "firstName"))
            .containsExactly("Elizabeth", "Patricia");
    }

    @Test
    void reachedListOfInputFilter_emptyNullOrAbsentListAppliesNoFilter() {
        assertThat(names("customersByAddresses", "(filter: {addresses: []})", "firstName"))
            .isEqualTo(ALL_CUSTOMERS);
        assertThat(names("customersByAddresses", "(filter: {addresses: null})", "firstName"))
            .isEqualTo(ALL_CUSTOMERS);
        assertThat(names("customersByAddresses", "", "firstName")).isEqualTo(ALL_CUSTOMERS);
    }

    @Test
    void reachedListOfInputFilter_nullElementMatchesNothing() {
        assertThat(names("customersByAddresses",
            "(filter: {addresses: [{district: \"Lazio\", cityId: \"2\"}, null]})", "firstName"))
            .containsExactly("Elizabeth", "Patricia");
        assertThat(names("customersByAddresses", "(filter: {addresses: [null]})", "firstName")).isEmpty();
    }

    @Test
    void reachedScalarIdFilter_readsTheTerminalColumn() {
        // The single-valued twins: an ID lifted at address.city_id's type, as an argument and as
        // a nested input field.
        assertThat(names("customersByCityId", "(cityId: \"2\")", "firstName"))
            .containsExactly("Elizabeth", "Patricia");
        assertThat(names("customersByCityFilter", "(filter: {cityId: \"2\"})", "firstName"))
            .containsExactly("Elizabeth", "Patricia");
    }

    @Test
    void reachedListOfInputFilter_oneReachedRowMustMatchTheWholeElement() {
        // Film 1's cast holds a PENELOPE GUINESS and a NICK WAHLBERG, but no PENELOPE WAHLBERG.
        // One EXISTS per field would return film 1.
        assertThat(filmIds("(names: [{firstName: \"PENELOPE\", lastName: \"WAHLBERG\"}])")).isEmpty();
    }

    @Test
    void reachedListOfInputFilter_returnsEachMatchingParentOnce() {
        // Film 1 matches both elements, through two different cast rows, and comes back once.
        assertThat(filmIds("(names: [{firstName: \"PENELOPE\", lastName: \"GUINESS\"},"
            + " {firstName: \"NICK\", lastName: \"WAHLBERG\"}])"))
            .containsExactly(1, 2, 3, 4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputFieldCondition_plainInput_outerOverride_preservesInnerExplicitMethod() {
        // Production shape: outer @condition(override:true) composed with a plain
        // (non-@table) input whose field carries @condition. Same divergence-pinning
        // assertion as the @table case: (film_id >= 2) AND (film_id = 1) → no rows.
        Map<String, Object> data = execute(
            "{ filmsOuterOverridePlainInput(filter: {filmId: \"1\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsOuterOverridePlainInput");
        assertThat(films).isEmpty();
    }

    // ===== Implicit column conditions for @table input types =====

    @Test
    @SuppressWarnings("unchecked")
    void implicitInputCondition_filtersByColumn() {
        // FilmImplicitInput.filmId has no @condition — the implicit column-equality predicate
        // (film.FILM_ID = ?) is emitted by walkInputFieldConditions. filmId: "3" → one row.
        Map<String, Object> data = execute(
            "{ filmsWithImplicitInput(filter: {filmId: \"3\"}) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsWithImplicitInput");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void implicitInputCondition_nullField_omitsPredicate_returnsAll() {
        // filmId: null → DSL.val(null, table.FILM_ID) null-guard skips the predicate →
        // no WHERE filter → every film comes back, the seeded five among them. "Absent means
        // unconstrained" semantics; the sibling that supplies a filmId narrows to one row.
        Map<String, Object> data = execute(
            "{ filmsWithImplicitInput(filter: {filmId: null}) { filmId } }");
        assertThat(data).extractingByKey("filmsWithImplicitInput", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .containsAll(SEEDED_FILM_IDS);
    }

    @Test
    @SuppressWarnings("unchecked")
    void implicitInputCondition_parentFieldOverride_suppressesImplicit() {
        // filmsWithImplicitInputOuterOverride has @condition(override:true) → enclosingOverride=true
        // → implicit predicate for filmId is suppressed. Only outerOverrideMethod fires
        // (film_id >= 2). Query with filmId:"1" would return 0 rows if implicit were active
        // ((film_id >= 2) AND (film_id = 1)), but with suppression it returns 4 rows (2..5).
        Map<String, Object> data = execute(
            "{ filmsWithImplicitInputOuterOverride(filter: {filmId: \"1\"}) { filmId } }");
        assertThat(data).extractingByKey("filmsWithImplicitInputOuterOverride", as(list(Map.class)))
            .extracting(f -> f.get("filmId"))
            .contains(2, 3, 4, 5)
            .as("film 1 is excluded by the override's own film_id >= 2")
            .doesNotContain(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void implicitInputCondition_twoFields_andsProperly() {
        // Two un-annotated fields: both emit implicit predicates, AND-ed in the GCF.
        // film 3 is ADAPTATION HOLES → match; filmId=3 + title="ACE GOLDFINGER" → no rows
        // (AND, not OR: the two predicates must agree).
        Map<String, Object> both = execute(
            "{ filmsWithMultiImplicit(filter: {filmId: \"3\", title: \"ADAPTATION HOLES\"}) { filmId } }");
        assertThat((List<Map<String, Object>>) both.get("filmsWithMultiImplicit"))
            .extracting(f -> f.get("filmId")).containsExactly(3);

        Map<String, Object> mismatch = execute(
            "{ filmsWithMultiImplicit(filter: {filmId: \"3\", title: \"ACE GOLDFINGER\"}) { filmId } }");
        assertThat((List<Map<String, Object>>) mismatch.get("filmsWithMultiImplicit")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void implicitInputCondition_nestedTwoLevel_firesAtLeaf() {
        // NestedImplicitInput @table wraps InnerImplicitInput (plain) whose filmId has no
        // @condition. Implicit predicate binds to the outer @table's film_id column; the
        // NestedInputField path ["inner", "filmId"] drives call-site extraction.
        Map<String, Object> data = execute(
            "{ filmsWithNestedImplicit(filter: {inner: {filmId: \"2\"}}) { filmId } }");
        assertThat((List<Map<String, Object>>) data.get("filmsWithNestedImplicit"))
            .extracting(f -> f.get("filmId")).containsExactly(2);
    }

    @SuppressWarnings("unchecked")
    @Test
    void splitLookupTableField_nestedUnderNestingField_batchesPerOuterParent() {
        // FilmInfo.castByKey exercises the table-sourced lookup-keyed batched arm under NestingField:
        // classifier, emitter, and wiring all route via BatchKeyField uniformly, so
        // @splitQuery + @lookupKey at nested depth takes the same path as the top-level
        // Film.actorsBySplitLookup.
        // actor_id: [1, 2]: film 1 answers 1 and 2; film 2 answers 1 and null.
        var twins = castTwins();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [" + twins.ids() + "]) { filmId info { castByKey(actor_id: [1, 2]) { actorId } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"),
            f -> (List<Map<String, Object>>) ((Map<String, Object>) f.get("info")).get("castByKey")));
        assertThat(byId.get(twins.one())).extracting(a -> a.get("actorId")).containsExactly(1, 2);
        assertThat(byId.get(twins.two())).extracting(a -> a == null ? null : a.get("actorId")).containsExactly(1, null);
    }

    // ===== stores — directive-driven @asConnection (emit-time synthesis) =====

    @Test
    void stores_synthesisedConnection_returnsEdgesAndPageInfo() {
        // The QueryStoresConnection / QueryStoresConnectionEdge types are synthesised at emit time
        // (not hand-written). This test proves SDL → classifier → synthesis → programmatic
        // schema → fetcher runtime compose end-to-end.
        // The test DB has 2 stores; request first:1 so hasNextPage is true.
        Map<String, Object> data = execute(
            "{ stores(first: 1) { edges { cursor node { storeId } } pageInfo { hasNextPage hasPreviousPage } } }");
        var conn = assertThat(data).extractingByKey("stores", as(MAP));
        var firstEdge = conn.extractingByKey("edges", as(LIST))
            .hasSize(1)
            .first(as(MAP));
        firstEdge.containsKey("cursor");
        firstEdge.extractingByKey("node", as(MAP)).extractingByKey("storeId").isNotNull();
        conn.extractingByKey("pageInfo", as(MAP))
            .containsEntry("hasNextPage", true)
            .containsEntry("hasPreviousPage", false);
    }

    // ===== Query.node — Relay Global Object Identification =====

    @Test
    void node_customerById_roundTripsThroughDispatcher() {
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ node(id: \"" + id + "\") { __typename ... on Customer { firstName lastName } } }");
        assertThat(data).extractingByKey("node", as(MAP))
            .isNotNull()
            .containsEntry("__typename", "Customer")
            .containsEntry("firstName", "Mary")
            .containsEntry("lastName", "Smith");
    }

    @Test
    void node_filmById_dispatchesByTypeIdPrefix() {
        // Different NodeType (Film) — verifies the dispatcher routes by typeId prefix.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        Map<String, Object> data = execute(
            "{ node(id: \"" + id + "\") { __typename ... on Film { title } } }");
        assertThat(data).extractingByKey("node", as(MAP))
            .isNotNull()
            .containsEntry("__typename", "Film")
            .containsEntry("title", "ACADEMY DINOSAUR");
    }

    @Test
    void node_unknownTypeId_returnsNull() {
        // A well-formed id of a type this subgraph does not serve by id → null, no error: another
        // subgraph may own the type, so the id is not judged malformed.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("NotARegisteredType", "1");
        Map<String, Object> data = execute("{ node(id: \"" + id + "\") { __typename } }");
        assertThat(data.get("node")).isNull();
    }

    @Test
    void node_garbageInput_isTheUndecodableClientError() {
        // An id that cannot be read as a node id at all fails the field with the client error.
        graphql.ExecutionResult result = executeRaw("{ node(id: \"not-a-valid-base64-id\") { __typename } }");
        assertMalformedNodeId(result, "node", "not-a-valid-base64-id", "not a valid node id");
    }

    @Test
    void node_customerIdWithAKeyNoColumnHolds_isTheMalformedCustomerIdError() {
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", "abc");
        graphql.ExecutionResult result = executeRaw("{ node(id: \"" + id + "\") { __typename } }");
        assertMalformedNodeId(result, "node", id, "not a valid Customer id");
    }

    @Test
    void node_compositeKeyWrongArityId_isTheMalformedFilmActorIdError() {
        // A well-formed id for the composite-key @node FilmActor (PK actor_id, film_id) whose
        // decoded key has only one part: its type is served here, so its key is judged and refused
        // (an arity-blind decode would read past the decoded parts).
        String underArity = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1);
        graphql.ExecutionResult result = executeRaw("{ node(id: \"" + underArity + "\") { __typename } }");
        assertMalformedNodeId(result, "node", underArity, "not a valid FilmActor id");
    }

    @Test
    void internalNode_aConsumerShapedNodeField_refusesAMalformedIdToo() {
        // Any root field returning Node is a node fetcher by its signature, whatever it is called.
        graphql.ExecutionResult result = executeRaw("{ internalNode(id: \"ikke-en-id\") { __typename } }");
        assertMalformedNodeId(result, "internalNode", "ikke-en-id", "not a valid node id");
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ internalNode(id: \"" + c1 + "\") { __typename ... on Customer { firstName } } }");
        assertThat(data).extractingByKey("internalNode", as(MAP)).containsEntry("firstName", "Mary");
    }

    @Test
    void node_aStubsId_answersNull_wellFormedOrNot() {
        // StudyLevel is @node(resolvable: false): another subgraph owns it, so this one serves no id of
        // it, and never judges its key.
        for (String id : List.of(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("StudyLevel", "BACHELOR"),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("StudyLevel", "a", "b", "c"))) {
            Map<String, Object> data = execute("{ node(id: \"" + id + "\") { __typename } }");
            assertThat(data.get("node")).as(id).isNull();
        }
    }

    /**
     * The malformed node id client error on {@code field}: one error naming {@code id} with the
     * {@code reason} text, never redacted, and the field nullified.
     */
    private static void assertMalformedNodeId(graphql.ExecutionResult result, String field, String id,
                                              String reason) {
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage())
                .isEqualTo("Invalid node id \"" + id + "\" for this argument: " + reason)
                .doesNotContain("Reference:");
            assertThat(error.getPath()).containsExactly(field);
        });
        assertFieldNullified(result, field);
    }

    /**
     * The malformed node id client error at {@code nodes}' element {@code index}: exactly one error,
     * at that element's path, naming {@code id} with the {@code reason} text.
     */
    private static void assertMalformedNodeIdAt(graphql.ExecutionResult result, int index, String id,
                                                String reason) {
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage())
                .isEqualTo("Invalid node id \"" + id + "\" for this argument: " + reason);
            assertThat(error.getPath()).containsExactly("nodes", index);
        });
    }

    @Test
    void node_referenceField_encodesFromFkMirrorThenRoundTrips() {
        // Customer.addressNodeId references Address.id via the customer_address_id_fkey FK
        // (FK-mirror collapse: customer.address_id mirrors address.address_id). The dispatcher
        // encodes the FK column on the parent and the resulting opaque ID round-trips through
        // Query.node back to the matching Address row — without ever loading the Address table
        // during the projection.
        Map<String, Object> data = execute(
            "{ customers { customerId addressNodeId } }");
        String addressNodeId = assertThat(data).extractingByKey("customers", as(LIST))
            .isNotEmpty()
            .first(as(MAP))
            .extractingByKey("addressNodeId", as(STRING))
            .isNotNull()
            .actual();

        Map<String, Object> nodeData = execute(
            "{ node(id: \"" + addressNodeId + "\") { __typename ... on Address { addressId district } } }");
        var node = assertThat(nodeData).extractingByKey("node", as(MAP)).isNotNull();
        node.containsEntry("__typename", "Address");
        node.extractingByKey("addressId").isNotNull();
        node.extractingByKey("district").isNotNull();
    }

    @Test
    void node_validPrefixNoSuchRow_returnsNull() {
        // Registered typeId but the row doesn't exist — null, not error.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 999999);
        Map<String, Object> data = execute("{ node(id: \"" + id + "\") { __typename } }");
        assertThat(data.get("node")).isNull();
    }

    // ===== A key value that is not a value of its column =====
    //
    // customer_id and film_id are int4. 4294967297 is 2^32 + 1, which a lenient coercion wraps to 1,
    // so an id carrying it would name one row and reach another. The decoder accepts exactly the
    // encoder's image, so a wrapped, non-numeric or padded key value makes the id malformed.

    private static final String WRAPS_TO_ONE = "4294967297";

    @Test
    void node_keyValueWrapsItsColumn_isTheMalformedIdErrorNotTheWrappedRow() {
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", WRAPS_TO_ONE);
        assertThat(id).isEqualTo("Q3VzdG9tZXI6NDI5NDk2NzI5Nw");
        graphql.ExecutionResult result = executeRaw(
            "{ node(id: \"" + id + "\") { __typename ... on Customer { customerId } } }");
        assertMalformedNodeId(result, "node", id, "not a valid Customer id");
    }

    @Test
    void node_nonNumericOrPaddedKeyValue_isTheMalformedIdError() {
        for (String key : List.of("abc", " 1", "01", "1.0")) {
            String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", key);
            graphql.ExecutionResult result = executeRaw(
                "{ node(id: \"" + id + "\") { __typename ... on Customer { customerId } } }");
            assertMalformedNodeId(result, "node", id, "not a valid Customer id");
        }
    }

    @Test
    void nodes_undecodableKeyValues_nullSlotsWithAnErrorEachWhileTheRestResolve() {
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String wrapped = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", WRAPS_TO_ONE);
        String text = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", "abc");
        graphql.ExecutionResult result = executeRaw(
            "{ nodes(ids: [\"" + c1 + "\", \"" + wrapped + "\", \"" + text + "\"]) {"
            + " __typename ... on Customer { customerId } } }");
        var nodes = assertThat((Map<String, Object>) result.getData()).extractingByKey("nodes", as(LIST)).hasSize(3);
        nodes.element(0, as(MAP)).containsEntry("customerId", 1);
        nodes.element(1).isNull();
        nodes.element(2).isNull();
        assertThat(result.getErrors()).extracting(e -> e.getPath()).containsExactlyInAnyOrder(
            List.of("nodes", 1), List.of("nodes", 2));
        assertThat(result.getErrors()).extracting(e -> e.getMessage()).containsExactlyInAnyOrder(
            "Invalid node id \"" + wrapped + "\" for this argument: not a valid Customer id",
            "Invalid node id \"" + text + "\" for this argument: not a valid Customer id");
    }

    @Test
    void filmsByNodeIdArg_keyValueWrapsItsColumn_surfacesMalformedIdClientError() {
        String wrapped = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", WRAPS_TO_ONE);
        graphql.ExecutionResult result = executeRaw(
            "{ filmsByNodeIdArg(ids: [\"" + wrapped + "\"]) { filmId } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains(wrapped)
            .contains("not a valid Film id")
            .doesNotContain("An error occurred. Reference:");
        assertFieldNullified(result, "filmsByNodeIdArg");
    }

    // ===== nodeId durability / opacity invariants =====
    //
    // The wire format must stay frozen across releases: an ID issued by release N must still
    // resolve under release N+k. These tests pin specific encoded forms and assert the
    // dispatcher can decode them, so any change to NodeIdEncoder (encoding scheme, escape
    // policy, column-order normalisation) breaks loudly here before it can silently
    // invalidate IDs already in circulation.

    @Test
    void node_pinnedSingleKeyId_stillResolves() {
        // base64-url-no-pad of UTF-8 "Customer:1". If the encoder ever switches to standard
        // base64, padding, a different separator, or any other format change, this exact
        // string stops resolving and the test fails. Treat the literal as a release contract.
        String pinnedId = "Q3VzdG9tZXI6MQ";
        assertThat(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1))
            .isEqualTo(pinnedId);

        Map<String, Object> data = execute(
            "{ node(id: \"" + pinnedId + "\") { __typename ... on Customer { firstName lastName } } }");
        assertThat(data).extractingByKey("node", as(MAP))
            .isNotNull()
            .containsEntry("__typename", "Customer")
            .containsEntry("firstName", "Mary")
            .containsEntry("lastName", "Smith");
    }

    @Test
    void node_compositeKeyEncoding_isFrozen() {
        // The execution-tier schema only exposes single-key NodeTypes, but the encoder is
        // used for composite keys too (see NodeIdPipelineTest's `bar` fixture). Pin the
        // composite wire format directly so a "tidy up the CSV" refactor that, say, switches
        // the separator from ',' to '|' or drops the comma escape rule is caught here.
        String pinned = "Rm9vOjEsMg";  // base64-url-no-pad of "Foo:1,2"
        assertThat(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Foo", "1", "2"))
            .isEqualTo(pinned);
    }

    @Test
    void node_keyColumnsOrder_isLoadBearing() {
        // Composite keys encode positionally: encoder and decoder must agree on column order.
        // If anyone ever "normalises" by sorting args alphabetically, every previously-issued
        // composite ID stops matching. Asserting (1,2) ≠ (2,1) keeps the positional contract
        // honest.
        String fwd = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Foo", "1", "2");
        String rev = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Foo", "2", "1");
        assertThat(fwd).isNotEqualTo(rev);
    }

    // ===== Query.nodes — Relay batch dispatch =====

    @Test
    void nodes_emptyIds_returnsEmptyList() {
        Map<String, Object> data = execute("{ nodes(ids: []) { __typename } }");
        assertThat((List<?>) data.get("nodes")).isEmpty();
    }

    @Test
    void nodes_mixedTypeIds_resolvesEachAndPreservesOrder() {
        // Mixing typeIds in one call exercises the per-typeId hasIds branch in rowsNodes:
        // each typeId becomes one query, results scatter back to original positions.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String f1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String c2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 2);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + c1 + "\", \"" + f1 + "\", \"" + c2 + "\"]) {"
            + " __typename ... on Customer { firstName } ... on Film { title } } }");
        var nodes = assertThat(data).extractingByKey("nodes", as(LIST)).hasSize(3);
        nodes.element(0, as(MAP)).containsEntry("__typename", "Customer").containsEntry("firstName", "Mary");
        nodes.element(1, as(MAP)).containsEntry("__typename", "Film").containsEntry("title", "ACADEMY DINOSAUR");
        nodes.element(2, as(MAP)).containsEntry("__typename", "Customer").containsEntry("firstName", "Patricia");
    }

    @Test
    void nodes_garbageId_nullEntryWithTheErrorAtItsPosition() {
        // Malformed base64: that position is null with the client error at its path, the other id
        // resolves, and the field is not nullified.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        graphql.ExecutionResult result = executeRaw(
            "{ nodes(ids: [\"" + c1 + "\", \"not-a-valid-base64-id\"]) {"
            + " __typename ... on Customer { firstName } } }");
        var nodes = assertThat((Map<String, Object>) result.getData()).extractingByKey("nodes", as(LIST)).hasSize(2);
        nodes.element(0, as(MAP)).containsEntry("firstName", "Mary");
        nodes.element(1).isNull();
        assertMalformedNodeIdAt(result, 1, "not-a-valid-base64-id", "not a valid node id");
    }

    @Test
    void nodes_unknownTypeMissingRowAndValidId_resolvePerPositionWithNoError() {
        String unknown = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("NotARegisteredType", "1");
        String missing = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 999999);
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + unknown + "\", \"" + missing + "\", \"" + c1 + "\"]) {"
            + " __typename ... on Customer { firstName } } }");
        var nodes = assertThat(data).extractingByKey("nodes", as(LIST)).hasSize(3);
        nodes.element(0).isNull();
        nodes.element(1).isNull();
        nodes.element(2, as(MAP)).containsEntry("firstName", "Mary");
    }

    @Test
    void nodes_compositeKeyWrongArityIds_nullSlotsWithAnErrorEachPreservePositions() {
        // A batch mixing a correct-arity FilmActor id (actor=1, film=1, a real row) with
        // an under-arity id (one key part) and an over-arity id (three key parts). Both wrong-arity
        // ids must yield null in their positions, each with the client error at its path; the valid
        // one still resolves. The over-arity id's 2-part prefix (1,1) IS a real row, so without the
        // != N guard it would silently resolve the wrong row; this pins the refusal for both modes.
        String valid      = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 1);
        String underArity = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1);
        String overArity  = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 1, 999);
        graphql.ExecutionResult result = executeRaw(
            "{ nodes(ids: [\"" + valid + "\", \"" + underArity + "\", \"" + overArity + "\"]) {"
            + " __typename ... on FilmActor { actorId filmId } } }");
        var nodes = assertThat((Map<String, Object>) result.getData()).extractingByKey("nodes", as(LIST)).hasSize(3);
        nodes.element(0, as(MAP)).containsEntry("actorId", 1).containsEntry("filmId", 1);
        nodes.element(1).isNull();
        nodes.element(2).isNull();
        assertThat(result.getErrors()).extracting(e -> e.getPath()).containsExactlyInAnyOrder(
            List.of("nodes", 1), List.of("nodes", 2));
        assertThat(result.getErrors()).allSatisfy(e ->
            assertThat(e.getMessage()).endsWith("for this argument: not a valid FilmActor id"));
    }

    @Test
    void nodes_unknownTypeId_returnsNullEntry() {
        // A type this subgraph does not serve by id: null at that position, no error.
        String unknown = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("NotARegisteredType", "1");
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + unknown + "\", \"" + c1 + "\"]) {"
            + " __typename ... on Customer { firstName } } }");
        var nodes = assertThat(data).extractingByKey("nodes", as(LIST)).hasSize(2);
        nodes.element(0).isNull();
        nodes.element(1, as(MAP)).containsEntry("firstName", "Mary");
    }

    @Test
    void nodes_validPrefixNoSuchRow_returnsNullEntry() {
        // Registered typeId but the row doesn't exist — null at that position.
        String missing = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 999999);
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + c1 + "\", \"" + missing + "\"]) {"
            + " __typename ... on Customer { firstName } } }");
        var nodes = assertThat(data).extractingByKey("nodes", as(LIST)).hasSize(2);
        nodes.element(0, as(MAP)).containsEntry("firstName", "Mary");
        nodes.element(1).isNull();
    }

    @Test
    void nodes_paddedBase64Id_canonicalizesAndResolves() {
        // Canonicalisation: the encoder emits no-padding URL base64, but the decoder accepts
        // padded input where the total length is 4-byte-aligned.
        // "Customer:1" (10 bytes) encodes to 14 chars unpadded; padding to 16 chars adds "==".
        // Without canonicalize, rowsNodes keys positions by the literal padded id but encode()
        // produces the no-padding form, so the result row never matches the requested position,
        // result[i] stays null, and nodes(ids:) silently disagrees with node(id:) on inputs the
        // decoder accepts.
        String canonical = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String padded = canonical + "==";
        // Sanity: the padded form must round-trip via node(id:) too — pre-existing decoder
        // leniency. If this assertion fails, the encoder changed and the test premise no
        // longer holds.
        Map<String, Object> nodeData = execute(
            "{ node(id: \"" + padded + "\") { __typename ... on Customer { firstName } } }");
        assertThat(nodeData).extractingByKey("node", as(MAP))
            .containsEntry("firstName", "Mary");

        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + padded + "\"]) {"
            + " __typename ... on Customer { firstName } } }");
        assertThat(data).extractingByKey("nodes", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .as("padded id must resolve under nodes(ids:)")
            .isNotNull()
            .containsEntry("__typename", "Customer")
            .containsEntry("firstName", "Mary");
    }

    @Test
    void nodes_duplicateIds_recordRepeatsAtAllPositions() {
        // ids = [c1, c2, c1] — DataLoader caching dedups into the batch so the SQL hits the
        // row once; the result fans back to all three positions. Asserts both shape (length 3,
        // matching records) and that the duplicate slot is the same record value.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String c2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 2);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + c1 + "\", \"" + c2 + "\", \"" + c1 + "\"]) {"
            + " __typename ... on Customer { firstName lastName } } }");
        var nodes = assertThat(data).extractingByKey("nodes", as(LIST)).hasSize(3);
        nodes.element(0, as(MAP)).containsEntry("firstName", "Mary");
        nodes.element(1, as(MAP)).containsEntry("firstName", "Patricia");
        nodes.element(2, as(MAP)).containsEntry("firstName", "Mary");
    }

    @Test
    void nodes_idAndOtherFieldsTogether_resolvesBothFromSingleProjection() {
        // Locks down the duplicate-projection invariant: when the GraphQL selection includes
        // `id`, $project adds the nodeKey columns, and rowsNodes also needs them for the
        // result-scatter encode. The generator dedups so each key column is projected once;
        // both the generated `id` resolver (NodeIdEncoder.encode(typeId, r.get(t.<col>))) and
        // the encode call inside rowsNodes read the same column. Asserting the encoded id
        // equals the canonical encode of the seeded customer_id verifies both reads agree.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ nodes(ids: [\"" + c1 + "\"]) {"
            + " __typename id ... on Customer { firstName customerId } } }");
        assertThat(data).extractingByKey("nodes", as(LIST))
            .hasSize(1)
            .first(as(MAP))
            .containsEntry("__typename", "Customer")
            .containsEntry("id", c1)
            .containsEntry("firstName", "Mary")
            .containsEntry("customerId", 1);
    }

    @Test
    void nodes_singleTenant_oneSqlQueryPerTypeId() {
        // 3 customer ids + 2 film ids in the default empty-tenant loader: expect exactly 2
        // SQL queries (one Customer batch + one Film batch). N+1 / per-id dispatch would be
        // 5; cross-typeId merge would be 1 against an impossible UNION query.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String c2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 2);
        String c3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 3);
        String f1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String f2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);

        QUERY_COUNT.set(0);
        execute("{ nodes(ids: [\"" + c1 + "\", \"" + f1 + "\", \"" + c2 + "\", \"" + f2 + "\", \"" + c3 + "\"]) { __typename } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
    }

    @Test
    void node_twoAliasedFieldsWithDifferentSelections_eachAnswersItsOwnSelection() {
        // Each node field reads through its own loader, named by the field's path: one batch
        // projects from its first field's selection, so two aliases selecting different fields of
        // the same node must never share one.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "{ a: node(id: \"" + c1 + "\") { ... on Customer { firstName } }"
            + " b: node(id: \"" + c1 + "\") { ... on Customer { lastName } } }");
        assertThat(data).extractingByKey("a", as(MAP))
            .containsExactly(Map.entry("firstName", "Mary"));
        assertThat(data).extractingByKey("b", as(MAP))
            .containsExactly(Map.entry("lastName", "Smith"));
    }

    @Test
    void nodeAndNodes_aSourceRefusingTheKey_answerNullWithNoError() {
        // On the owned path a source refusing the key with no parts reads like an id that names
        // no row: null, no error, so a refused key cannot be told from an absent one.
        String c1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        String f1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        var engine = Graphitron.runtime(org.jooq.SQLDialect.POSTGRES)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
        var refusing = Sources.mainOrRefusing("{}", null);
        var result = engine.execute(Graphitron.newOwnedExecutionInput(refusing, "{}", "test-user")
            .query("{ node(id: \"" + c1 + "\") { __typename }"
                + " nodes(ids: [\"" + f1 + "\", \"" + c1 + "\"]) { __typename } }")
            .build());
        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("node", null);
        assertThat(data).extractingByKey("nodes", as(LIST)).containsExactly(null, null);
    }

    // The per-tenant partition proof lives with the multi-tenant fixture: a nodes(ids:) batch
    // spanning tenants issues one tenant-homogeneous group per decoded tenant, proven with inferred
    // bindings (no getTenantId override) in
    // TenantDivinedRoutingExecutionTest.nodes_batchSpanningTenants_partitionsPerDecodedTenant.

    @Test
    void stores_synthesisedConnection_cursorRoundTrip() {
        // Fetch page 1 cursor, use it for page 2, assert hasNextPage is false (2 stores total).
        Map<String, Object> page1 = execute(
            "{ stores(first: 1) { pageInfo { endCursor } } }");
        String endCursor = assertThat(page1).extractingByKey("stores", as(MAP))
            .extractingByKey("pageInfo", as(MAP))
            .extractingByKey("endCursor", as(STRING))
            .isNotNull()
            .actual();

        Map<String, Object> page2 = execute(
            "{ stores(first: 1, after: \"" + endCursor + "\") { nodes { storeId } pageInfo { hasNextPage } } }");
        var conn2 = assertThat(page2).extractingByKey("stores", as(MAP));
        conn2.extractingByKey("nodes", as(LIST)).hasSize(1);
        conn2.extractingByKey("pageInfo", as(MAP)).containsEntry("hasNextPage", false);
    }

    // ===== Service root fetchers =====

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_keyOnlyServiceRecords_resolveFullColumnData() {
        // The contract this coordinate states, exercised at its minimum:
        // SampleQueryService.filmsByService selects FILM_ID and nothing else, so `title` and
        // `rentalRate` are null on every record it returns. They resolve anyway, because the
        // fetcher reads the records as key carriers and re-selects the requested fields from
        // `film` keyed on the FILM_ID it lifted. Before this behaviour, the same query answered
        // a whole column of nulls with nothing thrown, which is the bug this pins shut.
        Map<String, Object> data = execute(
            "{ filmsByService(ids: [1, 2]) { filmId title rentalRate } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByService");
        assertThat(films).extracting(f -> f.get("title"))
            .as("a column the service never selected still resolves from the table")
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
        assertThat(films).extracting(f -> f.get("rentalRate"))
            .as("and so does a second one, so this is projection and not a lucky record read")
            .doesNotContainNull();
        assertThat(films).extracting(f -> f.get("filmId"))
            .as("input order is preserved: the companion orders the re-select by the key's index")
            .containsExactly(1, 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_fullySelectedServiceRecords_resolveUnchanged() {
        // The sibling contract: a service that selects every column (what authors were told to
        // write before the key-only rule) keeps working untouched. It pays one extra keyed
        // SELECT for the re-projection and answers the same rows.
        Map<String, Object> data = execute(
            "{ filmsByServiceRenamed(ids: [1, 2]) { filmId title rentalRate } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByServiceRenamed");
        assertThat(films).extracting(f -> f.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
        assertThat(films).extracting(f -> f.get("rentalRate")).doesNotContainNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_serviceRunningNoQuery_resolvesFromTheKeyAlone() {
        // The strongest form of the contract: filmsByServiceUnchecked builds FilmRecords in
        // memory with only FILM_ID set and never touches the database. Every selected field
        // resolves, because the key is all the framework needs.
        Map<String, Object> data = execute(
            "{ filmsByServiceUnchecked(ids: [2, 1]) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByServiceUnchecked");
        assertThat(films).extracting(f -> f.get("title"))
            .as("resolved from the table, in the order the service handed the keys over")
            .containsExactly("ACE GOLDFINGER", "ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_keyWithNoLiveRow_isNullInItsPlace() {
        // The missing-row contract, the plain-shape version of what the discriminated service
        // return already pins with its record 999: a lifted key the table has no row for is null
        // in its place, never left out and never an error. film_id 999999 is unseeded, and the
        // unchecked service hands it over without checking.
        Map<String, Object> data = execute(
            "{ filmsByServiceUnchecked(ids: [1, 999999, 2]) { filmId } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByServiceUnchecked");
        assertThat(films).extracting(f -> f == null ? null : f.get("filmId"))
            .as("the unmatched key null in its place, in the service's order")
            .containsExactly(1, null, 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTableSingle_keyOnlyServiceRecord_resolvesFullColumnData() {
        // The single-cardinality arm of the contract: one key carrier rather than a container of
        // them. filmByServiceUnchecked runs no query and sets only FILM_ID, and the fetcher lifts
        // that key into a bare RecordN rather than the list arm's Result.
        Map<String, Object> data = execute(
            "{ filmByServiceUnchecked(id: 1) { filmId title rentalRate } }");
        Map<String, Object> film = (Map<String, Object>) data.get("filmByServiceUnchecked");
        assertThat(film)
            .as("columns the service never selected resolve from the table, single arm included")
            .containsEntry("filmId", 1)
            .containsEntry("title", "ACADEMY DINOSAUR");
        assertThat(film).extractingByKey("rentalRate").isNotNull();
    }

    @Test
    void queryServiceTableSingle_keyWithNoLiveRow_resolvesNull() {
        // The other half of the missing-row contract, the half the list arm answers by dropping
        // the element: at single cardinality there is no element to drop, so the field resolves
        // null. film_id 999999 is unseeded and the unchecked service hands it over unchecked.
        Map<String, Object> data = execute(
            "{ filmByServiceUnchecked(id: 999999) { filmId title } }");
        assertThat(data)
            .as("a lifted key the table has no row for nulls the field rather than erroring")
            .containsEntry("filmByServiceUnchecked", null);
    }

    @Test
    void queryServiceTableSingle_serviceReturningNoRecord_resolvesNull() {
        // The same null by the other route: the service returns nothing, so the fetcher's own
        // null gate answers before any key is lifted. Both routes have to reach null, and only
        // this one exercises the gate.
        Map<String, Object> data = execute(
            "{ filmByServiceUnchecked { filmId } }");
        assertThat(data)
            .as("a service that returns no record nulls the field without a re-select")
            .containsEntry("filmByServiceUnchecked", null);
    }

    @Test
    void queryServiceRecord_filmCount_returnsScalar() {
        // SampleQueryService.filmCount returns Integer; graphql-java coerces to Int!. The service
        // counts the film table, and other classes in this module insert films, so the assertion is
        // that a count came back at all rather than what it counted to.
        Map<String, Object> data = execute("{ filmCount }");
        assertThat(data).extractingByKey("filmCount", as(INTEGER))
            .isNotNull()
            .isGreaterThanOrEqualTo(SEEDED_FILM_IDS.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_filmsByServiceRenamed_overrideBindsArgToDifferentlyNamedJavaParam() {
        // GraphQL arg `ids` is bound to the Java parameter `filmIds` via argMapping
        // ("filmIds: ids" on the @service directive). Generated fetcher must read
        // env.getArgument("ids") (the GraphQL key) and pass it to the service method's `filmIds`
        // parameter; proves the GraphQL-slot / Java-identifier split wires through end-to-end.
        Map<String, Object> data = execute(
            "{ filmsByServiceRenamed(ids: [1, 2]) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByServiceRenamed");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(1, 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_filmsByPath_argMappingWalksIntoNestedInputField() {
        // argMapping right-hand side is a dot-path (`input.ids`). The Relay-style wrapper
        // input pattern: GraphQL takes one `input` argument carrying typed sub-fields; the Java
        // service signature stays GraphQL-input-shape-agnostic. Generated fetcher must walk
        // `env.getArgument("input")` into the `ids` key and pass the resulting List<Integer>
        // to the service method's `filmIds` parameter — proves the path-expression machinery
        // wires through end-to-end (parser → schema-walk → ParamSource.Arg.path → emit).
        Map<String, Object> data = execute(
            "{ filmsByPath(input: {ids: [1, 2]}) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByPath");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(1, 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_filmsByListPath_argMappingWalksThroughIntermediateList() {
        // argMapping `filmIds: input.items.id` has an intermediate list
        // segment (`items: [FilmIdItem!]!`). The generated fetcher must `.stream().map(...)`
        // each item, project its `id`, and `.toList()` to produce the List<Integer> the
        // service expects. Proves element-wise list traversal at emit time.
        Map<String, Object> data = execute(
            "{ filmsByListPath(input: {items: [{id: 1}, {id: 3}]}) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByListPath");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(1, 3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryServiceTable_filmsByNestedListPath_argMappingWalksTwoIntermediateLists() {
        // Two-list-deep: argMapping `filmIdGroups: input.groups.items.id`
        // streams once over `groups` and once over each group's `items`, producing a
        // List<List<Integer>>. The service flattens before the SQL `IN (...)`.
        Map<String, Object> data = execute(
            "{ filmsByNestedListPath(input: {groups: ["
            + "{items: [{id: 2}, {id: 4}]}, "
            + "{items: [{id: 5}]}"
            + "]}) { filmId title } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmsByNestedListPath");
        assertThat(films).extracting(f -> f.get("filmId")).containsExactly(2, 4, 5);
    }

    @Test
    void queryServiceRecord_filmRecordByPickedId_aDescendedNodeIdLandsWholeInTheRecord() {
        // `in: pick.film` descends onto a film id and names no key column, so the id is handed over
        // whole and decoded into the FilmRecord the method takes, not projected to film_id.
        Map<String, Object> data = execute(
            "{ filmRecordByPickedId(pick: {film: \"%s\"}) }"
                .formatted(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 7)));
        assertThat(data).containsEntry("filmRecordByPickedId", "7");
    }

    // ===== TableInterfaceType =====

    @Test
    @SuppressWarnings("unchecked")
    void allContent_returnsAllRowsWithTypeName() {
        // allContent selects from the shared 'content' table and routes each row to FilmContent
        // or ShortContent via the TypeResolver. init.sql seeds 2 FILM rows and 2 SHORT rows.
        Map<String, Object> data = execute(
            "{ allContent { __typename contentId title } }");
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allContent");
        assertThat(seededContent(items))
            .as("each seeded row routes to the participant its discriminator names")
            .extracting(i -> i.get("__typename"))
            .containsExactlyInAnyOrder("FilmContent", "FilmContent", "ShortContent", "ShortContent");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContent_typeRouting_filmContentHasLength() {
        // FilmContent-typed rows expose the 'length' field; ShortContent rows do not.
        // This exercises inline fragment dispatch and confirms that the TypeResolver
        // correctly routes FILM rows to FilmContent.
        Map<String, Object> data = execute("""
            { allContent {
                __typename
                title
                ... on FilmContent { length }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allContent");
        var filmItems = seededContent(items).stream()
            .filter(i -> "FilmContent".equals(i.get("__typename")))
            .toList();
        assertThat(filmItems).hasSize(2);
        assertThat(filmItems).allSatisfy(i ->
            assertThat(i.get("length")).as("FilmContent.length").isNotNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContent_onlyReturnsKnownDiscriminatorValues() {
        // The generated WHERE IN ('FILM','SHORT') filter must exclude any rows with unknown
        // discriminator values that cannot be routed by the TypeResolver. If the filter is
        // missing, those rows would cause a null type resolution and an opaque runtime error.
        // init.sql seeds one PODCAST row, so this test confirms it does not appear.
        Map<String, Object> data = execute("{ allContent { __typename } }");
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allContent");
        assertThat(items).extracting(i -> i.get("__typename"))
            .allSatisfy(t -> assertThat(t).isIn("FilmContent", "ShortContent"));
    }

    /**
     * A film of the calling test's own, written on the class's rolled-back context so no other class
     * ever sees it or attaches a row to it, with one content row per {@code types}/{@code titles}
     * pair. Returns its id.
     */
    private static int ownFilmWithContent(List<String> types, List<String> titles) {
        Integer filmId = dsl.insertInto(DSL.table("film"),
                DSL.field("title", String.class), DSL.field("language_id", Integer.class))
            .values("OWN-CONTENT-" + java.util.UUID.randomUUID(), 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne(0, Integer.class);
        for (int i = 0; i < types.size(); i++) {
            dsl.insertInto(DSL.table("content"))
                .set(DSL.field("content_type", String.class),
                    DSL.field("CAST('" + types.get(i) + "' AS content_kind)", String.class))
                .set(DSL.field("title"), titles.get(i))
                .set(DSL.field("film_id"), filmId)
                .execute();
        }
        return filmId;
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContent_singleValue_routesToFilmContent() {
        // A film with a content entry with CONTENT_TYPE='FILM' and a PODCAST entry beside it.
        // filmContent is a ChildField.TableInterfaceField on Film, resolved via the FK
        // content.film_id → film.film_id. The TypeResolver must route it to FilmContent.
        //
        // filmContent is single-cardinality, so a second FILM row on the same film makes the fetch
        // throw TooManyRows, and any class may attach content to a seeded film. The film is this
        // test's own, so the rows on it are exactly the two it writes; only the discriminator filter
        // keeps the PODCAST row out of this fetch.
        int filmId = ownFilmWithContent(List.of("FILM", "PODCAST"), List.of("OWN (extended)", "OWN (podcast)"));
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"" + filmId + "\"]) { filmContent { __typename contentId title } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(1);
        var film = films.get(0);
        var content = (Map<String, Object>) film.get("filmContent");
        assertThat(content).isNotNull();
        assertThat(content.get("__typename")).isEqualTo("FilmContent");
        assertThat(content.get("title")).isEqualTo("OWN (extended)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContent_filmWithNoContent_returnsNull() {
        // A film with no linked content entry; the FK join produces no match so the single-value
        // fetcher must return null (not an error). The film is this test's own: any class may
        // attach content to a seeded film, so a seeded film's lack of content is no fact to read.
        int filmId = ownFilmWithContent(List.of(), List.of());
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"" + filmId + "\"]) { filmContent { __typename } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(1);
        var content = films.get(0).get("filmContent");
        assertThat(content).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContent_twoFilmRows_failsTheFieldRatherThanAnsweringTheFirst() {
        // Two FILM rows on one film leave filmContent no one row to answer, so the field fails at
        // run time and neither title reaches the answer; the film itself still answers.
        int filmId = ownFilmWithContent(List.of("FILM", "FILM"), List.of("OWN (first)", "OWN (second)"));
        var result = executeRaw(
            "{ filmById(film_id: [\"" + filmId + "\"]) { filmId filmContent { __typename title } } }");
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getPath()).contains("filmContent"));
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).singleElement().satisfies(film -> {
            assertThat(film.get("filmId")).isEqualTo(filmId);
            assertThat(film.get("filmContent")).isNull();
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContent_acrossSeveralFilms_runsOneChildStatement() {
        // Each film answers its own FILM row, or null where it has none, out of one statement for the
        // whole batch rather than one per film.
        int withContent = ownFilmWithContent(List.of("FILM", "PODCAST"), List.of("OWN (batched)", "OWN (podcast)"));
        int without = ownFilmWithContent(List.of(), List.of());
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ filmById(film_id: [\"" + withContent + "\", \"" + without + "\"]) {"
            + " filmId filmContent { __typename title } } }");
        assertThat(QUERY_COUNT.get()).as("the parent lookup and one child statement for both films").isEqualTo(2);
        var films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(2);
        for (var film : films) {
            if (Integer.valueOf(withContent).equals(film.get("filmId"))) {
                assertThat((Map<String, Object>) film.get("filmContent"))
                    .containsEntry("__typename", "FilmContent").containsEntry("title", "OWN (batched)");
            } else {
                assertThat(film.get("filmContent")).isNull();
            }
        }
    }

    // ===== the discriminated single child, filtered =====
    //
    // filmContentTitled and filmContentByPrefix are filmContent narrowed by an argument on the shared
    // table's column and by an argument's @condition. The filter is folded into the load, so each film
    // answers the one row left once its rows are filtered: two FILM rows the filter tells apart answer
    // the one it keeps, a filter keeping none answers null, and a filter keeping both fails the field.

    @Test
    @SuppressWarnings("unchecked")
    void filmContentTitled_twoFilmRows_answersTheOneTheFilterKeeps() {
        int filmId = ownFilmWithContent(List.of("FILM", "FILM"), List.of("OWN (kept)", "OWN (dropped)"));
        var result = executeRaw("{ filmById(film_id: [\"" + filmId + "\"]) {"
            + " filmContentTitled(title: \"OWN (kept)\") { __typename title } } }");
        assertThat(result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).singleElement().satisfies(film ->
            assertThat((Map<String, Object>) film.get("filmContentTitled"))
                .containsEntry("__typename", "FilmContent").containsEntry("title", "OWN (kept)"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContentTitled_filterKeepingNoParticipantRow_answersNull() {
        // The filter keeps the PODCAST row alone, which no participant names, and a title no row has
        // keeps nothing: both answer null, not an error, and not the film's FILM row.
        int filmId = ownFilmWithContent(List.of("FILM", "PODCAST"), List.of("OWN (film)", "OWN (podcast)"));
        var result = executeRaw("{ filmById(film_id: [\"" + filmId + "\"]) {"
            + " podcast: filmContentTitled(title: \"OWN (podcast)\") { title }"
            + " none: filmContentTitled(title: \"OWN (absent)\") { title } } }");
        assertThat(result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).singleElement().satisfies(film -> {
            assertThat(film).containsKeys("podcast", "none");
            assertThat(film.get("podcast")).isNull();
            assertThat(film.get("none")).isNull();
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContentByPrefix_conditionNarrowsTwoFilmRowsToOne_inOneChildStatement() {
        // The argument's @condition runs in the load: each film answers the row whose title starts with
        // the prefix, out of one statement for both films.
        String prefix = "OWN-" + java.util.UUID.randomUUID() + " ";
        int one = ownFilmWithContent(List.of("FILM", "FILM"), List.of(prefix + "one", "OTHER one"));
        int two = ownFilmWithContent(List.of("FILM", "FILM"), List.of("OTHER two", prefix + "two"));
        no.sikt.graphitron.rewrite.test.conditions.InputFieldConditionFixtures.resetCalls();
        QUERY_COUNT.set(0);
        var result = executeRaw("{ filmById(film_id: [\"" + one + "\", \"" + two + "\"]) { filmId"
            + " filmContentByPrefix(contentPrefix: \"" + prefix + "\") { title } } }");
        assertThat(result.getErrors()).isEmpty();
        assertThat(QUERY_COUNT.get()).as("the parent lookup and one child statement for both films").isEqualTo(2);
        assertThat(no.sikt.graphitron.rewrite.test.conditions.InputFieldConditionFixtures.calls("contentTitlePrefix"))
            .as("the argument's condition method").isPositive();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).hasSize(2).allSatisfy(film -> {
            String expected = prefix + (Integer.valueOf(one).equals(film.get("filmId")) ? "one" : "two");
            assertThat((Map<String, Object>) film.get("filmContentByPrefix")).containsEntry("title", expected);
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContentByPrefix_conditionKeepingTwoRows_failsTheFieldRatherThanAnsweringTheFirst() {
        String prefix = "OWN-" + java.util.UUID.randomUUID() + " ";
        int filmId = ownFilmWithContent(List.of("FILM", "FILM"), List.of(prefix + "first", prefix + "second"));
        var result = executeRaw("{ filmById(film_id: [\"" + filmId + "\"]) { filmId"
            + " filmContentByPrefix(contentPrefix: \"" + prefix + "\") { title } } }");
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getPath()).contains("filmContentByPrefix"));
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).singleElement().satisfies(film -> {
            assertThat(film.get("filmId")).isEqualTo(filmId);
            assertThat(film.get("filmContentByPrefix")).isNull();
        });
    }

    // ===== the discriminated interface child, batched =====
    //
    // filmContents is the list-cardinality sibling of filmContent above, so it classifies
    // ChildField.BatchedTableInterfaceField and delivers through a DataLoader. The claim these
    // cases exist for is a statement count, which no other tier can observe: one child statement
    // for the whole batch of films, not one per film.

    @Test
    @SuppressWarnings("unchecked")
    void filmContents_acrossSeveralParents_runsOneChildStatement() {
        // Three films in one request: #1 and #2 each have a content row, #3 has none. Unbatched
        // this arm ran one SELECT per parent; batched it runs one, keyed on the whole batch, and
        // a parent with no match still gets its (empty) bucket rather than dropping out.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\", \"2\", \"3\"]) { filmId filmContents { __typename title } } }");
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        assertThat(films).hasSize(3);
        assertThat(QUERY_COUNT.get())
            .as("the root and one batched child statement for all three films")
            .isEqualTo(2);

        // Buckets narrowed to the seeded content rows: the other classes that write `content`
        // attach their rows to a film, so a bucket can hold rows this case did not seed.
        var byFilmId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> String.valueOf(f.get("filmId")),
            f -> seededContent((List<Map<String, Object>>) f.get("filmContents"))));
        assertThat(byFilmId.get("1")).extracting(c -> c.get("title"))
            .containsExactly("ACADEMY DINOSAUR (extended)");
        assertThat(byFilmId.get("2")).extracting(c -> c.get("title"))
            .containsExactly("ACE GOLDFINGER (extended)");
        assertThat(byFilmId.get("3")).as("a parent with no match keeps an empty bucket").isEmpty();
        assertThat(byFilmId.get("1")).allSatisfy(c ->
            assertThat(c.get("__typename")).isEqualTo("FilmContent"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContents_crossTableParticipantField_survivesTheLoaderScatter() {
        // The re-projection folds FilmContent.rating into the select list as a discriminator-gated
        // capped subselect aliased "filmcontent_rating", and the participant's per-field fetcher
        // reads it back by that alias. Under batching the Record arrives from the scatter rather
        // than from a per-parent fetch, and no classification or delivery-fact tier can see
        // whether the alias survived that hop.
        //
        // A second FILM row on film 1, seeded in a transaction that rolls back, gives the bucket
        // more than one row so its order means something.
        final class RolledBack extends RuntimeException {
            private static final long serialVersionUID = 1L;
        }
        try {
            dsl.transaction(cfg -> {
                var tx = DSL.using(cfg);
                tx.insertInto(DSL.table("content"))
                    .set(DSL.field("content_type", String.class),
                        DSL.field("CAST('FILM' AS content_kind)", String.class))
                    .set(DSL.field("title"), "ACADEMY DINOSAUR (second cut)")
                    .set(DSL.field("length"), 100)
                    .set(DSL.field("film_id"), 1)
                    .execute();
                QUERY_COUNT.set(0);
                var result = graphql.execute(Graphitron.newExecutionInput(tx, "{}", "test-user").query("""
                    { filmById(film_id: ["1", "2"]) { filmContents {
                        __typename
                        contentId
                        title
                        ... on FilmContent { rating }
                    } } }
                    """).build());
                assertThat(result.getErrors()).isEmpty();
                assertThat(QUERY_COUNT.get())
                    .as("the root and one batched child statement for both films")
                    .isEqualTo(2);
                Map<String, Object> data = result.getData();
                List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
                // Other classes may attach content to film 1 too, so the seeded rows are picked
                // out by title and the order is checked as a property.
                var contents = seededContent(films.stream()
                    .flatMap(f -> ((List<Map<String, Object>>) f.get("filmContents")).stream())
                    .toList());
                assertThat(contents).hasSize(2);
                assertThat(contents).allSatisfy(c ->
                    assertThat(c.get("rating"))
                        .as("the cross-table alias resolves off the scattered record").isNotNull());
                assertThat((List<Map<String, Object>>) films.get(0).get("filmContents"))
                    .as("film 1 holds the seeded row and the second cut")
                    .hasSizeGreaterThanOrEqualTo(2);
                assertThat(films).allSatisfy(f ->
                    assertThat(((List<Map<String, Object>>) f.get("filmContents")).stream()
                            .map(c -> (Integer) c.get("contentId")).toList())
                        .as("each bucket keeps content_id order through the scatter")
                        .isSorted());
                throw new RolledBack();
            });
        } catch (RolledBack expected) {
            // every run ends here; the rollback is the cleanup
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContents_unknownDiscriminatorRow_isExcludedFromBothBatchedShapes() {
        // init.sql attaches a PODCAST row to film 2 beside its FILM row. No participant type names
        // PODCAST, so the list and the connection must both drop it rather than fail to route it.
        // Other classes may commit content on film 2, so the case reads a film of its own holding
        // the same two rows, and compares that film's content whole.
        int filmId = ownFilmWithContent("ACE GOLDFINGER (extended)", true);
        Map<String, Object> data = execute("""
            { filmById(film_id: ["%d"]) {
                filmContents { __typename title }
                filmContentsConnection { totalCount edges { node { __typename title } } }
            } }
            """.formatted(filmId));
        var film = ((List<Map<String, Object>>) data.get("filmById")).get(0);

        assertThat((List<Map<String, Object>>) film.get("filmContents"))
            .extracting(c -> c.get("__typename") + ":" + c.get("title"))
            .containsExactly("FilmContent:ACE GOLDFINGER (extended)");

        var connection = (Map<String, Object>) film.get("filmContentsConnection");
        assertThat((List<Map<String, Object>>) connection.get("edges"))
            .extracting(e -> {
                var node = (Map<String, Object>) e.get("node");
                return node.get("__typename") + ":" + node.get("title");
            })
            .containsExactly("FilmContent:ACE GOLDFINGER (extended)");
        assertThat(connection.get("totalCount"))
            .as("the count leaves out the row the page leaves out")
            .isEqualTo(1);
    }

    // ===== TableInterfaceType cross-table participant fields =====
    //
    // FilmContent.rating lives on the film table one @reference hop away (FK content.film_id →
    // film.film_id). ShortContent.description lives on the content table itself but is populated
    // only on SHORT rows. The interface query projects a discriminator-gated correlated subselect
    // per cross-table participant field, the same shape a plain scalar @reference takes; the
    // per-field DataFetcher reads the projected value back from the result Record by alias.

    @Test
    @SuppressWarnings("unchecked")
    void allContent_crossTableField_returnsRatingForFilmContent() {
        // FilmContent.rating reaches the film row via content_film_id_fkey. The
        // film rows seeded in init.sql carry ratings, so requesting the inline-fragment field
        // must return a non-null value for every FilmContent and a null for every ShortContent
        // (whose discriminator gate never matches).
        Map<String, Object> data = execute("""
            { allContent {
                __typename
                title
                ... on FilmContent { rating }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allContent");
        var filmItems = seededContent(items).stream()
            .filter(i -> "FilmContent".equals(i.get("__typename")))
            .toList();
        assertThat(filmItems).hasSize(2);
        assertThat(filmItems).allSatisfy(i ->
            assertThat(i.get("rating")).as("FilmContent.rating sourced from the film row").isNotNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContent_filmContentOnly_isolatesLengthFromShortDescription() {
        // FilmContent.length lives on the content table; ShortContent.description also lives on
        // the content table but in a different column. Per-participant projection (FilmContent.$project
        // vs ShortContent.$project) plus the type-routing TypeResolver guarantee FILM rows expose
        // length only and SHORT rows expose description only — even though both sit on the same row.
        Map<String, Object> data = execute("""
            { allContent {
                __typename
                title
                ... on FilmContent { length }
                ... on ShortContent { description }
            } }
            """);
        List<Map<String, Object>> items = seededContent(
            (List<Map<String, Object>>) data.get("allContent"));
        var filmItems = items.stream()
            .filter(i -> "FilmContent".equals(i.get("__typename")))
            .toList();
        var shortItems = items.stream()
            .filter(i -> "ShortContent".equals(i.get("__typename")))
            .toList();
        assertThat(filmItems).hasSize(2);
        assertThat(shortItems).hasSize(2);
        assertThat(filmItems).allSatisfy(i ->
            assertThat(i.get("length")).as("FilmContent.length populated").isNotNull());
        assertThat(filmItems).allSatisfy(i ->
            assertThat(i.containsKey("description"))
                .as("FilmContent rows do not surface ShortContent.description").isFalse());
        assertThat(shortItems).allSatisfy(i ->
            assertThat(i.get("description")).as("ShortContent.description populated").isNotNull());
        assertThat(shortItems).allSatisfy(i ->
            assertThat(i.containsKey("length"))
                .as("ShortContent rows do not surface FilmContent.length").isFalse());
    }

    // ===== the discriminated interface root, paginated =====
    //
    // The same composition the list roots run, cut into pages. What has to hold is that one base
    // row is one entity: the cursor walks base-table ordering columns, so a statement that
    // multiplied rows would page wrongly and count wrongly at once. The cross-table participant
    // field rides the select list as a subselect and the joined-detail edge is PK=FK, so it does
    // not. Seed volume is thin (content 4 rows, party 3), so the walks use small pages.

    @Test
    @SuppressWarnings("unchecked")
    void allContentConnection_forwardWalk_pagesThroughEveryRowInPkOrder() {
        var titles = new java.util.ArrayList<String>();
        String after = null;
        for (int page = 0; page < 4; page++) {
            String args = after == null ? "first: 1" : "first: 1, after: \"" + after + "\"";
            Map<String, Object> data = execute(
                "{ allContentConnection(" + args + ") { totalCount pageInfo { hasNextPage endCursor } "
                + "edges { node { __typename title } } } }");
            var connection = (Map<String, Object>) data.get("allContentConnection");
            // allContentConnection takes no filter and two other classes insert into `content`, so
            // the exact count is a property of the table. The claim that totalCount counts the base
            // rather than a joined row set is held by allPartiesConnection's walk below, on the
            // joined shape where it can go wrong and over a table nothing in this module writes.
            assertThat(connection).extractingByKey("totalCount", as(INTEGER))
                .isNotNull()
                .isGreaterThanOrEqualTo(SEEDED_CONTENT_TITLES.size());
            var edges = (List<Map<String, Object>>) connection.get("edges");
            assertThat(edges).hasSize(1);
            var node = (Map<String, Object>) edges.get(0).get("node");
            titles.add((String) node.get("title"));
            var pageInfo = (Map<String, Object>) connection.get("pageInfo");
            after = (String) pageInfo.get("endCursor");
            if (!Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) break;
        }
        assertThat(titles)
            .as("every content row appears exactly once, in PK order; a page boundary lands "
                + "between the two FILM rows and again at the FILM/SHORT transition")
            .containsExactly(
                "ACADEMY DINOSAUR (extended)", "ACE GOLDFINGER (extended)", "Sunrise", "Interlude");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContentConnection_backwardPage_takesTheLastRowsInForwardOrder() {
        // first: null is required, not incidental: @asConnection synthesises `first` carrying the
        // default page size, and the helper rejects a request that specifies both ends.
        //
        // `last` with no cursor addresses the end of the table, so which rows come back is not this
        // query's doing; that the page is returned in forward order is, which is the name of the
        // case. The before-cursor sibling below pins the row identities on a bounded page.
        Map<String, Object> data = execute(
            "{ allContentConnection(first: null, last: 2) { edges { node { contentId } } } }");
        var connection = (Map<String, Object>) data.get("allContentConnection");
        var edges = (List<Map<String, Object>>) connection.get("edges");
        assertThat(edges)
            .hasSize(2)
            .extracting(e -> (Integer) ((Map<String, Object>) e.get("node")).get("contentId"))
            .isSortedAccordingTo(java.util.Comparator.naturalOrder());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContentConnection_beforeCursorPage_takesTheRowsPrecedingTheCursor() {
        // The before-cursor seek runs the ordering reversed and re-reverses the page, which makes
        // it the arm most likely to expose a cursor bug; the forward walk alone never runs it.
        Map<String, Object> forward = execute(
            "{ allContentConnection(first: 3) { pageInfo { endCursor } } }");
        var endCursor = (String) ((Map<String, Object>)
            ((Map<String, Object>) forward.get("allContentConnection")).get("pageInfo")).get("endCursor");

        Map<String, Object> data = execute(
            "{ allContentConnection(first: null, last: 2, before: \"" + endCursor + "\") { "
            + "edges { node { title } } } }");
        var edges = (List<Map<String, Object>>)
            ((Map<String, Object>) data.get("allContentConnection")).get("edges");
        assertThat(edges)
            .as("last: 2 before the third row's cursor is exactly the first two rows, in forward "
                + "order; the cursor row itself is excluded")
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("title"))
            .containsExactly("ACADEMY DINOSAUR (extended)", "ACE GOLDFINGER (extended)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContentConnection_crossTableParticipantField_resolvesInsideThePage() {
        Map<String, Object> data = execute("""
            { allContentConnection(first: 2) { edges { node {
                __typename
                ... on FilmContent { rating }
            } } } }
            """);
        var connection = (Map<String, Object>) data.get("allContentConnection");
        var edges = (List<Map<String, Object>>) connection.get("edges");
        assertThat(edges)
            .as("two FILM rows, not two of one row multiplied by its subselect")
            .hasSize(2);
        assertThat(edges).allSatisfy(edge -> {
            var node = (Map<String, Object>) edge.get("node");
            assertThat(node.get("__typename")).isEqualTo("FilmContent");
            assertThat(node.get("rating")).isNotNull();
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void allPartiesConnection_walk_carriesTheDetachedBaseRowThroughNullDetail() {
        // party_id 3 is an INDIVIDUAL base row with no party_individual detail row. It sits last
        // in PK order, so a two-page walk puts it on the second page: the gated LEFT JOIN's
        // NULL-through has to survive the seek.
        Map<String, Object> first = execute(
            "{ allPartiesConnection(first: 2) { totalCount pageInfo { hasNextPage endCursor } "
            + "edges { node { __typename displayName ... on Individual { birthDate } } } } }");
        var firstPage = (Map<String, Object>) first.get("allPartiesConnection");
        assertThat(firstPage.get("totalCount")).isEqualTo(3);
        var firstEdges = (List<Map<String, Object>>) firstPage.get("edges");
        assertThat(firstEdges).extracting(e -> ((Map<String, Object>) e.get("node")).get("displayName"))
            .containsExactly("Grace Hopper", "Sikt");
        var pageInfo = (Map<String, Object>) firstPage.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);

        Map<String, Object> second = execute(
            "{ allPartiesConnection(first: 2, after: \"" + pageInfo.get("endCursor") + "\") { "
            + "edges { node { __typename displayName ... on Individual { birthDate } } } } }");
        var secondEdges = (List<Map<String, Object>>)
            ((Map<String, Object>) second.get("allPartiesConnection")).get("edges");
        assertThat(secondEdges).hasSize(1);
        var detached = (Map<String, Object>) secondEdges.get(0).get("node");
        assertThat(detached.get("__typename")).isEqualTo("Individual");
        assertThat(detached.get("displayName")).isEqualTo("Detached Individual");
        assertThat(detached.get("birthDate"))
            .as("no detail row, so the detail-exclusive field is null rather than the row missing")
            .isNull();
    }

    // ===== the cross-table participant field over a fanning hop =====
    //
    // FanAlpha.note reaches fan_detail, which holds several rows per fan_base row. Nothing in the
    // schema, the classifier or the producer rejects that hop; the emission is what answers it,
    // by projecting the value as a capped correlated subselect instead of joining fan_detail into
    // the statement that produces the entities. Only this tier can observe row semantics, so this
    // is where the property is pinned.

    @Test
    @SuppressWarnings("unchecked")
    void fanItems_fanningCrossTableHop_oneEntityPerBaseRow() {
        // fan_base holds 4 rows; fan_detail holds 3 rows for the first and 2 for the second
        // (none for the rest). A join would hand back 7 entities with the first ALPHA row
        // repeated three times.
        Map<String, Object> data = execute("""
            { allFanItems {
                __typename
                fanBaseId
                label
                ... on FanAlpha { note }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allFanItems");
        assertThat(items)
            .as("one entity per fan_base row, whatever each row's fan_detail count")
            .hasSize(4);
        // allFanItems carries no @defaultOrder, so the row order is not SQL-determined either:
        // assert the typename multiset, and key every per-row assertion by fanBaseId.
        assertThat(items).extracting(i -> i.get("__typename"))
            .containsExactlyInAnyOrder("FanAlpha", "FanBeta", "FanAlpha", "FanBeta");
        var alpha = byFanBaseId(items, 1);
        assertThat(alpha.get("note"))
            .as("the subselect resolves the reference to one of the detail rows; WHICH row is "
                + "not SQL-determined (the cap carries no ORDER BY), so the pin is membership")
            .isIn("alpha-note-1", "alpha-note-2", "alpha-note-3");
        assertThat(byFanBaseId(items, 3).get("note"))
            .as("base row 3 is an ALPHA with no fan_detail row, so the subselect projects NULL")
            .isNull();
        assertThat(byFanBaseId(items, 2).containsKey("note"))
            .as("FanBeta declares no cross-table field, so the gated term contributes nothing to it")
            .isFalse();
    }

    // ===== an object-typed participant @reference named like a base column =====
    //
    // milestone_event.milestone is the discriminator and the FK to the milestone code table, and
    // each participant's 'milestone' field returns that row. The code and the label differ, so a
    // read of the base column where the row was asked for, or the row of another participant, is
    // visible.

    @Test
    @SuppressWarnings("unchecked")
    void milestoneEvents_objectReferenceNamedLikeBaseColumn_readsTheCodeTableRow() {
        Map<String, Object> data = execute("""
            { allMilestoneEvents {
                __typename
                milestoneEventId
                milestone { code label }
                ... on CaseClosed { milestoneLabel }
            } }
            """);
        List<Map<String, Object>> events = (List<Map<String, Object>>) data.get("allMilestoneEvents");
        assertThat(events).extracting(e -> e.get("__typename"))
            .containsExactly("CaseOpened", "CaseClosed", "CaseOpened");
        assertThat(events).extracting(e -> e.get("milestone"))
            .containsExactly(
                Map.of("code", "OPENED", "label", "Case opened"),
                Map.of("code", "CLOSED", "label", "Case closed"),
                Map.of("code", "OPENED", "label", "Case opened"));
        assertThat(events.get(1).get("milestoneLabel"))
            .as("the scalar over the same FK stays a cross-table read of the code table's label")
            .isEqualTo("Case closed");
    }

    /**
     * The {@code fanItemsConnection} payload for one owner. {@code allFanOwners} declares no
     * ordering, so the owner is picked by name rather than by position.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fanItemsConnectionOf(Map<String, Object> data, String ownerName) {
        return ((List<Map<String, Object>>) data.get("allFanOwners")).stream()
            .filter(o -> ownerName.equals(o.get("ownerName")))
            .map(o -> (Map<String, Object>) o.get("fanItemsConnection"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no allFanOwners row named " + ownerName));
    }

    /** The one {@code allFanItems} row for a given base PK; the fixture declares no ordering. */
    private static Map<String, Object> byFanBaseId(List<Map<String, Object>> items, int fanBaseId) {
        return items.stream()
            .filter(i -> Integer.valueOf(fanBaseId).equals(i.get("fanBaseId")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no allFanItems row for fan_base_id " + fanBaseId));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> allFanItems(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("allFanItems");
    }

    // ===== same-named participant fields over different join paths =====
    //
    // FanAlpha.target and FanBeta.target are two fields with one name, each resolving its own FK
    // out of fan_base. Both projections have to reach the interface's one statement, so each is
    // aliased by the type that declares it; a shared alias would let the fold's select-list set
    // drop one of the two (an aliased jOOQ field compares equal on its alias alone) and the losing
    // type's rows would read the winner's column. Only this tier can see whose value each type
    // resolved, so this is where the property is pinned.

    @Test
    void fanItems_sameNamedParticipantFields_eachResolvesItsOwnPath() {
        Map<String, Object> data = execute("""
            { allFanItems {
                __typename
                fanBaseId
                ... on FanAlpha { target { fanTargetId targetLabel } }
                ... on FanBeta  { target { fanTargetId targetLabel } }
            } }
            """);
        var items = allFanItems(data);
        assertThat(items).hasSize(4);
        assertThat(target(items, 1))
            .as("the ALPHA row resolves its own alpha_target_id, not the beta FK (which is NULL)")
            .containsEntry("fanTargetId", 1)
            .containsEntry("targetLabel", "Alpha target");
        assertThat(target(items, 2))
            .as("the BETA row resolves its own beta_target_id; under one shared alias its "
                + "projection would be the dropped one and this would be null")
            .containsEntry("fanTargetId", 2)
            .containsEntry("targetLabel", "Beta target");
        assertThat(target(items, 3)).containsEntry("targetLabel", "Alpha target");
        assertThat(target(items, 4)).containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_sameNamedParticipantFields_divergingSubSelectionsResolvePerType() {
        // Each arm sees only its own occurrences of a participant-local key, so the two types'
        // sub-selections do not have to agree. Merged, one of them would select columns the other
        // type's row type does not carry.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { target { fanTargetId } }
                ... on FanBeta  { target { targetLabel } }
            } }
            """);
        var items = allFanItems(data);
        assertThat(target(items, 1)).containsOnlyKeys("fanTargetId").containsEntry("fanTargetId", 1);
        assertThat(target(items, 2)).containsOnlyKeys("targetLabel")
            .containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_sameNamedParticipantFields_divergingArgumentsDoNotRaiseTheConsistencyError() {
        // The occurrence guard exists because one arm serves the canonical occurrence's arguments
        // to every occurrence in its bucket. With the bucket scoped per participant there is
        // nothing to serve across types, so per-type argument divergence on a participant-local
        // key is no longer a client error.
        //
        // 'marks' is the field that can show it: participant-local, so its alias and therefore its
        // occurrence bucket are per type, and a paginated list, so its arm reads the runtime
        // 'first' off the canonical occurrence and carries the guard. On the pre-change tree both
        // occurrences share one bucket and this query raises GraphitronClientException; execute()
        // asserting no errors is the pin on the relaxation. 'details' cannot stand in: the
        // interface declares it, so every arm keeps every occurrence by construction and the
        // divergence stays an error there, which the boundary test below pins.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { marks(first: 1) { markLabel } }
                ... on FanBeta  { marks(first: 2) { markLabel } }
            } }
            """);
        var items = allFanItems(data);
        // The counts are what separate a per-type page from the two ways of getting it wrong: an
        // arm served the sibling's argument reads the other's page size, and an arm that lost the
        // limit reads all three of its own rows.
        assertThat(marks(items, 1))
            .as("the ALPHA row resolves its own first: 1, out of three alpha marks")
            .extracting(m -> m.get("markLabel"))
            .containsExactly("alpha-mark-1");
        assertThat(marks(items, 2))
            .as("and the BETA row its own first: 2, out of three beta marks off its own FK")
            .extracting(m -> m.get("markLabel"))
            .containsExactly("beta-mark-1", "beta-mark-2");
    }

    @Test
    void fanItems_aliasedDuplicatesInOneFragment_stayDistinct() {
        // The owner qualifier is a prefix on the result-key namespace, not a replacement for it:
        // two client aliases of one participant field still read their own terms.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanBeta { a: target { fanTargetId } b: target { targetLabel } }
            } }
            """);
        var beta = byFanBaseId(allFanItems(data), 2);
        assertThat(asMap(beta.get("a"))).containsOnlyKeys("fanTargetId").containsEntry("fanTargetId", 2);
        assertThat(asMap(beta.get("b"))).containsOnlyKeys("targetLabel")
            .containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_clientAliasSpellingAnOwnerQualifier_cannotReachAnotherTypesTerm() {
        // GraphQL names admit no '$', so a client alias cannot spell an owner qualifier and the
        // qualified namespace stays injective. The adversarial spelling is the closest a client
        // can get: a result key that reads like another participant's qualifier.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanBeta { FanAlpha_target: target { targetLabel } }
            } }
            """);
        assertThat(asMap(byFanBaseId(allFanItems(data), 2).get("FanAlpha_target")))
            .as("the alias lands in FanBeta's own qualified namespace, so it resolves the beta FK")
            .containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_splitQueryOnSameNamedParticipantFields_staysGreen() {
        // The DataLoader route keys off the parent's FK column projected by base name rather than
        // a shared result-key alias, which is why it was already correct and is the consumer
        // workaround for the inline shape. It must stay correct under the qualified namespace.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { targetLoaded { targetLabel } }
                ... on FanBeta  { targetLoaded { targetLabel } }
            } }
            """);
        var items = allFanItems(data);
        assertThat(asMap(byFanBaseId(items, 1).get("targetLoaded")))
            .containsEntry("targetLabel", "Alpha target");
        assertThat(asMap(byFanBaseId(items, 2).get("targetLoaded")))
            .containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_interfaceDeclaredKey_divergingSubSelectionsReturnTheMergedUnion() {
        // The contrasting half. 'details' is declared on FanItem, so every participant's arm
        // mints the one interface-qualified alias and the fold carries a single term. A shared
        // alias requires a shared occurrence set, so the restriction leaves this key whole in
        // every arm and the surviving term selects the union of both types' sub-selections.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { details { note } }
                ... on FanBeta  { details { fanDetailId } }
            } }
            """);
        var items = allFanItems(data);
        // The sizes are fan_detail's seed: three rows under ALPHA row 1, two under BETA row 2. An
        // empty list satisfies allSatisfy, so without them a BETA row reading an ALPHA-gated term
        // would pass.
        assertThat(details(items, 1))
            .as("the ALPHA row's own sub-selection resolves off the union term")
            .hasSize(3)
            .allSatisfy(d -> assertThat(d).containsKey("note"));
        assertThat(details(items, 2))
            .as("and so does the BETA row's, from the same term")
            .hasSize(2)
            .allSatisfy(d -> assertThat(d).containsKey("fanDetailId"));
    }

    @Test
    void fanItems_interfaceDeclaredKey_selectedOnTheInterfaceReadsEveryRowsDetails() {
        // The same interface-owned term, selected without fragments: one term serves every
        // participant's rows, so none of them may be gated to one participant.
        Map<String, Object> data = execute("""
            { allFanItems { fanBaseId details { note } } }
            """);
        var items = allFanItems(data);
        assertThat(details(items, 1)).as("ALPHA row 1's details").hasSize(3);
        assertThat(details(items, 2)).as("BETA row 2's details").hasSize(2);
    }

    @Test
    void fanItems_participantOwnedSubqueriesRunOnlyForThatParticipantsRows() {
        // Each participant's probedTarget joins through fan_kind_probe, which raises when it runs
        // for another participant's row. Selecting both over mixed rows succeeds only while each
        // participant's correlated subquery is gated by its own discriminator value.
        Map<String, Object> data = execute("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { probedTarget { targetLabel } }
                ... on FanBeta  { probedTarget { targetLabel } }
            } }
            """);
        var items = allFanItems(data);
        assertThat(asMap(byFanBaseId(items, 1).get("probedTarget")))
            .as("the ALPHA row reads its own target").containsEntry("targetLabel", "Alpha target");
        assertThat(asMap(byFanBaseId(items, 2).get("probedTarget")))
            .as("the BETA row reads its own target").containsEntry("targetLabel", "Beta target");
    }

    @Test
    void fanItems_interfaceDeclaredKey_divergingArgumentsStillRaiseTheConsistencyError() {
        // The argument relaxation above is participant-local-only, and this is the boundary: on an
        // interface-declared key every arm merges every occurrence, so the arm would have to serve
        // one occurrence's arguments to the other type's rows. That stays a loud client error.
        var result = executeRaw("""
            { allFanItems {
                fanBaseId
                ... on FanAlpha { details(first: 1) { note } }
                ... on FanBeta  { details(first: 2) { note } }
            } }
            """);
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("Field 'details'")
            .contains("conflicting arguments across selection paths merged into one projection");
    }

    /** The {@code target} payload of the {@code allFanItems} row with this base PK. */
    private static Map<String, Object> target(List<Map<String, Object>> items, int fanBaseId) {
        return asMap(byFanBaseId(items, fanBaseId).get("target"));
    }

    /** The {@code details} payload of the {@code allFanItems} row with this base PK. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> details(List<Map<String, Object>> items, int fanBaseId) {
        return (List<Map<String, Object>>) byFanBaseId(items, fanBaseId).get("details");
    }

    /** The {@code marks} payload of the {@code allFanItems} row with this base PK. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> marks(List<Map<String, Object>> items, int fanBaseId) {
        return (List<Map<String, Object>>) byFanBaseId(items, fanBaseId).get("marks");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    // ===== the discriminated interface child, paginated =====
    //
    // The store's keyed page over a discriminated interface: one statement serves every parent's
    // page, each a LATERAL read correlated with its parent's key, and each parent's carrier counts
    // its own slot of one count grouped by parent.

    @Test
    @SuppressWarnings("unchecked")
    void fanOwners_fanItemsConnection_perParentPagesRideOneBatchStatement() {
        // fan_owner 1 holds fan items {1, 2, 3}, owner 2 holds {4}: a first: 2 page splits
        // owner 1's bucket and leaves owner 2's whole, and totalCount is per bucket, not the
        // batch total (the batch's one grouped count resolves lazily, so no round-trip pin
        // here; the sibling filmContentsConnection test pins the batch round-trip count).
        Map<String, Object> data = execute(
            "{ allFanOwners { ownerName fanItemsConnection(first: 2) "
                + "{ totalCount pageInfo { hasNextPage endCursor } "
                + "edges { node { __typename label } } } } }");
        List<Map<String, Object>> owners = (List<Map<String, Object>>) data.get("allFanOwners");
        assertThat(owners).hasSize(2);
        var byName = owners.stream().collect(java.util.stream.Collectors.toMap(
            o -> (String) o.get("ownerName"), o -> (Map<String, Object>) o.get("fanItemsConnection")));

        var ownerA = byName.get("Owner A");
        assertThat(ownerA.get("totalCount"))
            .as("owner A's carrier counts its own three-item bucket")
            .isEqualTo(3);
        assertThat((List<Map<String, Object>>) ownerA.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("label"))
            .containsExactly("Alpha one", "Beta one");
        assertThat(((Map<String, Object>) ownerA.get("pageInfo")).get("hasNextPage")).isEqualTo(true);

        var ownerB = byName.get("Owner B");
        assertThat(ownerB.get("totalCount")).isEqualTo(1);
        assertThat((List<Map<String, Object>>) ownerB.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("__typename"))
            .containsExactly("FanBeta");
        assertThat(((Map<String, Object>) ownerB.get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void fanOwners_fanItemsConnection_afterCursorWalksTheSplitBucketToItsEnd() {
        Map<String, Object> page1 = execute(
            "{ allFanOwners { ownerName fanItemsConnection(first: 2) "
                + "{ pageInfo { endCursor } } } }");
        String ownerACursor = (String) ((Map<String, Object>)
            fanItemsConnectionOf(page1, "Owner A").get("pageInfo")).get("endCursor");
        assertThat(ownerACursor).isNotNull();

        Map<String, Object> page2 = execute(
            "{ allFanOwners { ownerName fanItemsConnection(first: 2, after: \"" + ownerACursor
                + "\") { pageInfo { hasNextPage } edges { node { label } } } } }");
        var ownerA = fanItemsConnectionOf(page2, "Owner A");
        assertThat((List<Map<String, Object>>) ownerA.get("edges"))
            .as("owner A's second page is the bucket's remainder")
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("label"))
            .containsExactly("Alpha two");
        assertThat(((Map<String, Object>) ownerA.get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void fanOwners_fanItemsConnection_beforeCursorWalksTheSplitBucketBackward() {
        // The reversed seek through the keyed page: each parent's page is read from its end and
        // handed back ascending to the client. @asConnection synthesises `first` carrying the
        // default page size and the helper rejects a request specifying both ends, so a backward
        // page over a shorthand coordinate has to null the synthesised argument out.
        Map<String, Object> tail = execute(
            "{ allFanOwners { ownerName fanItemsConnection(first: null, last: 2) "
                + "{ pageInfo { hasPreviousPage startCursor } edges { node { label } } } } }");
        var ownerATail = fanItemsConnectionOf(tail, "Owner A");
        assertThat((List<Map<String, Object>>) ownerATail.get("edges"))
            .as("owner A's bucket is {Alpha one, Beta one, Alpha two} in PK order, so its tail "
                + "two come back ascending")
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("label"))
            .containsExactly("Beta one", "Alpha two");
        var tailPageInfo = (Map<String, Object>) ownerATail.get("pageInfo");
        assertThat(tailPageInfo.get("hasPreviousPage")).isEqualTo(true);
        String beforeCursor = (String) tailPageInfo.get("startCursor");
        assertThat(beforeCursor).isNotNull();

        Map<String, Object> data = execute(
            "{ allFanOwners { ownerName fanItemsConnection(first: null, last: 2, before: \""
                + beforeCursor + "\") { pageInfo { hasPreviousPage } edges { node { label } } } } }");
        var ownerA = fanItemsConnectionOf(data, "Owner A");
        assertThat((List<Map<String, Object>>) ownerA.get("edges"))
            .as("only the bucket's head remains before that cursor")
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("label"))
            .containsExactly("Alpha one");
        assertThat(((Map<String, Object>) ownerA.get("pageInfo")).get("hasPreviousPage"))
            .isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmContentsConnection_crossTableFieldSurvivesTheWindowedScatter() {
        // The paginated twin of filmContents: the cross-table participant field rides the
        // windowed select list as its gated subselect, so it must come back per page node
        // exactly as it does under the list shape, and both parents' pages ride one batch
        // statement (1 films root + 1 windowed batch round-trip).
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\", \"2\"]) { filmId filmContentsConnection(first: 2) "
                + "{ edges { node { __typename title ... on FilmContent { rating } } } } } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(2);
        List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmById");
        var byId = films.stream().collect(java.util.stream.Collectors.toMap(
            f -> (Integer) f.get("filmId"), f -> (Map<String, Object>) f.get("filmContentsConnection")));

        for (int filmId : new int[] {1, 2}) {
            var connection = byId.get(filmId);
            var edges = (List<Map<String, Object>>) connection.get("edges");
            // The page is bounded by `first`, but which content rows fall in it is not: the other
            // classes that write `content` attach to a film too. Narrow to the seeded row, which
            // sorts first on the content primary key.
            var nodes = seededContent(edges.stream()
                .map(e -> (Map<String, Object>) e.get("node"))
                .toList());
            assertThat(nodes).hasSize(1);
            var node = nodes.get(0);
            assertThat(node.get("__typename")).isEqualTo("FilmContent");
            assertThat(node.get("rating"))
                .as("the gated subselect's alias survives the windowed staging and the scatter")
                .isNotNull();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void fanItem_singleFetchOverFanningCrossTableHop_returnsTheRow() {
        // The single-cardinality shape fetchOne()s the same statement. Under a join the fanning
        // hop would make it raise TooManyRowsException; the subselect keeps it one row.
        Map<String, Object> data = execute(
            "{ fanItem(fanBaseId: 1) { __typename label ... on FanAlpha { note } } }");
        Map<String, Object> item = (Map<String, Object>) data.get("fanItem");
        assertThat(item).isNotNull();
        assertThat(item.get("__typename")).isEqualTo("FanAlpha");
        assertThat(item.get("label")).isEqualTo("Alpha one");
        assertThat(item.get("note")).isIn("alpha-note-1", "alpha-note-2", "alpha-note-3");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allContent_allParticipantFieldsTogether_routePerType() {
        // Triple-axis projection: FilmContent.length (same-table), ShortContent.description
        // (same-table, different column), and FilmContent.rating (cross-table, via the gated
        // subselect over film). Each row carries the field appropriate to its type and not the
        // others.
        Map<String, Object> data = execute("""
            { allContent {
                __typename
                title
                ... on FilmContent { length rating }
                ... on ShortContent { description }
            } }
            """);
        List<Map<String, Object>> items = seededContent(
            (List<Map<String, Object>>) data.get("allContent"));
        var filmItems = items.stream()
            .filter(i -> "FilmContent".equals(i.get("__typename")))
            .toList();
        var shortItems = items.stream()
            .filter(i -> "ShortContent".equals(i.get("__typename")))
            .toList();
        assertThat(filmItems).hasSize(2);
        assertThat(shortItems).hasSize(2);
        assertThat(filmItems).allSatisfy(i -> {
            assertThat(i.get("length")).isNotNull();
            assertThat(i.get("rating")).isNotNull();
        });
        assertThat(shortItems).allSatisfy(i ->
            assertThat(i.get("description")).isNotNull());
    }

    // ===== Multi-table polymorphic InterfaceType / UnionType =====
    //
    // Searchable is implemented by Film (table: film) and Actor (table: actor) on
    // heterogeneous tables. The generated fetcher is two-stage: stage 1 is a narrow
    // UNION ALL projecting (typename, pk0, sort) per branch; stage 2 dispatches per
    // typename over a keyed VALUES table. Records carry a synthetic __typename column
    // so the schema-class TypeResolver routes each row back to its concrete type.

    @Test
    @SuppressWarnings("unchecked")
    void search_returnsAllParticipantTypes() {
        // init.sql seeds 5 films + 4 actors. The search fetcher returns 5 Film rows and 4
        // Actor rows under the Searchable interface contract; __typename resolves per row.
        Map<String, Object> data = execute("{ search { __typename name } }");
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("search");
        long films = items.stream().filter(i -> "Film".equals(i.get("__typename"))).count();
        long actors = items.stream().filter(i -> "Actor".equals(i.get("__typename"))).count();
        // Both branches of the union have to be present, which is the claim. Both counts are
        // floors: other classes may commit films and actors of their own.
        assertThat(films).isGreaterThanOrEqualTo(5);
        assertThat(actors).isGreaterThanOrEqualTo(4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_inlineFragmentsResolvePerType() {
        // Inline fragments must dispatch per concrete type: Film rows have filmId+title,
        // Actor rows have actorId+firstName. The schema-class TypeResolver reads __typename
        // off each Record and returns the matching ObjectType so graphql-java picks the
        // correct field arm per row.
        Map<String, Object> data = execute("""
            { search {
                __typename
                ... on Film { filmId title }
                ... on Actor { actorId firstName }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("search");
        var filmRows = items.stream()
            .filter(i -> "Film".equals(i.get("__typename")))
            .toList();
        var actorRows = items.stream()
            .filter(i -> "Actor".equals(i.get("__typename")))
            .toList();
        assertThat(filmRows).hasSizeGreaterThanOrEqualTo(5);
        assertThat(actorRows).extracting(i -> i.get("actorId")).as("the seeded actors").contains(1, 2, 3, 4);
        assertThat(filmRows).allSatisfy(i -> {
            assertThat(i.get("filmId")).as("Film.filmId").isNotNull();
            assertThat(i.get("title")).as("Film.title").isNotNull();
        });
        assertThat(actorRows).allSatisfy(i -> {
            assertThat(i.get("actorId")).as("Actor.actorId").isNotNull();
            assertThat(i.get("firstName")).as("Actor.firstName").isNotNull();
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_interfaceFieldName_resolvesPerParticipantColumn() {
        // Searchable.name remaps to FILM.TITLE on Film and ACTOR.FIRST_NAME on Actor.
        // Stage 2's per-typename SELECT projects each participant's $project(sel, t, env)
        // contribution, so the typed Record carries the right column under the interface
        // alias on each row.
        Map<String, Object> data = execute("{ search { __typename name } }");
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("search");
        // ACADEMY DINOSAUR is the first film seeded in init.sql; PENELOPE is the first actor.
        // The interface field 'name' must surface those values, sourced from each
        // participant's distinct concrete column.
        assertThat(items).filteredOn(i -> "Film".equals(i.get("__typename")))
            .extracting(i -> i.get("name"))
            .contains("ACADEMY DINOSAUR");
        assertThat(items).filteredOn(i -> "Actor".equals(i.get("__typename")))
            .extracting(i -> i.get("name"))
            .contains("PENELOPE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void documents_unionVariant_returnsSameShape() {
        // Document = Film | Actor exercises the union variant's wiring. The store reads a root
        // over an interface's participants and a union's members alike; this asserts the union form returns the
        // same row count and __typename routing as the interface form.
        Map<String, Object> data = execute("""
            { documents {
                __typename
                ... on Film { filmId }
                ... on Actor { actorId }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("documents");
        assertThat(items).hasSizeGreaterThanOrEqualTo(8);
        assertThat(items).extracting(i -> (String) i.get("__typename"))
            .allSatisfy(tn -> assertThat(tn).isIn("Film", "Actor"))
            .contains("Film", "Actor");
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_orderedBySortKey_acrossParticipants() {
        // Stage 1's ORDER BY runs database-side on the projected key column __pk0__, so the
        // result interleaves Film and Actor rows by their PK values. Actor PKs cap at 4 while the film table reaches past it, so
        // the leading rows carry both types and the highest sort key belongs to a Film.
        Map<String, Object> data = execute("""
            { search {
                __typename
                ... on Film { filmId }
                ... on Actor { actorId }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("search");
        assertThat(items.get(items.size() - 1))
            .as("the trailing row carries the highest sort key, which no actor can reach")
            .extracting(i -> i.get("__typename")).isEqualTo("Film");
    }

    // ===== Multi-table polymorphic Connection =====
    //
    // searchConnection wraps the same Searchable interface as Query.search but in @asConnection
    // form. The emitter wraps the per-branch UNION ALL in a derived table 'pages' so cursor
    // decode + .seek + LIMIT N+1 apply uniformly across the union; each typed stage-2 Record
    // carries both __typename and its key column so ConnectionHelper.encodeCursor can read the
    // cursor values on each edge. Default page size is 5 (set in fixture) so a default-args query
    // returns exactly 5 of the 8 total rows. The emitter orders by (key ASC, __typename ASC) so
    // rows tied on the key (e.g. Film(1)/Actor(1)) order deterministically.

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_firstPage_returnsFirstNAcrossParticipants() {
        // first: 3 returns the 3 lowest sort keys: Actor(1), Film(1), Actor(2). Tie order uses
        // typename ASC so 'Actor' precedes 'Film' on shared sort keys.
        Map<String, Object> data = execute("""
            { searchConnection(first: 3) {
                nodes { __typename ... on Film { filmId } ... on Actor { actorId } }
                pageInfo { hasNextPage hasPreviousPage }
            } }
            """);
        var conn = (Map<String, Object>) data.get("searchConnection");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(3);
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);
        assertThat(pageInfo.get("hasPreviousPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_defaultPageSize_returnsFiveOfEight() {
        // Fixture sets defaultFirstValue: 5. With 5 films + 3 actors = 8 rows total, an
        // unargumented query returns the first 5 by sort key and reports hasNextPage=true.
        Map<String, Object> data = execute("""
            { searchConnection { nodes { __typename } pageInfo { hasNextPage } } }
            """);
        var conn = (Map<String, Object>) data.get("searchConnection");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(5);
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_withAfterCursor_returnsNextPage() {
        // Page 1 (first: 3) + after cursor → page 2 (first: 3) returns the next 3 by sort key.
        Map<String, Object> page1Data = execute("""
            { searchConnection(first: 3) {
                edges { cursor }
                pageInfo { endCursor }
            } }
            """);
        var conn1 = (Map<String, Object>) page1Data.get("searchConnection");
        var pageInfo1 = (Map<String, Object>) conn1.get("pageInfo");
        String endCursor = (String) pageInfo1.get("endCursor");
        assertThat(endCursor).isNotNull();

        Map<String, Object> page2Data = execute(
            "{ searchConnection(first: 3, after: \"" + endCursor + "\") { "
            + "nodes { __typename } pageInfo { hasNextPage } } }");
        var conn2 = (Map<String, Object>) page2Data.get("searchConnection");
        List<Map<String, Object>> nodes2 = (List<Map<String, Object>>) conn2.get("nodes");
        assertThat(nodes2).hasSize(3);
        var pageInfo2 = (Map<String, Object>) conn2.get("pageInfo");
        // 8 total - 3 (page1) - 3 (page2) = 2 remaining → hasNextPage true.
        assertThat(pageInfo2.get("hasNextPage")).isEqualTo(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_lastPage_hasNextPageFalse() {
        // Walked to the end rather than sized to it. searchConnection synthesises forward
        // pagination only, so the last page cannot be addressed directly, and a `first` sized to
        // the seed stops being the last page the moment another class inserts a film. What the
        // claim needs is a page with nothing past it, wherever that falls: hasNextPage is false
        // there because the limit+1 over-fetch probe comes back short.
        String after = null;
        Map<String, Object> pageInfo;
        int walked = 0;
        do {
            String args = after == null ? "first: 8" : "first: 8, after: \"" + after + "\"";
            Map<String, Object> data = execute("{ searchConnection(" + args + ") "
                + "{ nodes { __typename } pageInfo { hasNextPage endCursor } } }");
            var conn = (Map<String, Object>) data.get("searchConnection");
            walked += ((List<Map<String, Object>>) conn.get("nodes")).size();
            pageInfo = (Map<String, Object>) conn.get("pageInfo");
            after = (String) pageInfo.get("endCursor");
        } while (Boolean.TRUE.equals(pageInfo.get("hasNextPage")) && walked < 200);

        assertThat(pageInfo.get("hasNextPage"))
            .as("the walk reached a page with nothing past it")
            .isEqualTo(false);
        assertThat(walked)
            .as("and got there over the seeded rows rather than by finding the union empty")
            .isGreaterThanOrEqualTo(8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_inlineFragmentsResolvePerTypeOnConnectionPath() {
        // Confirms the connection path retains TypeResolver routing: inline fragments dispatch
        // per concrete type so Film rows have filmId+title, Actor rows have actorId+firstName.
        // The page is wide enough to hold both branches whatever the film table holds; a page
        // sized to the seed would drop rows once another class inserted a film.
        Map<String, Object> data = execute("""
            { searchConnection(first: 100) {
                nodes {
                    __typename
                    ... on Film { filmId title }
                    ... on Actor { actorId firstName }
                }
            } }
            """);
        var conn = (Map<String, Object>) data.get("searchConnection");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        var filmRows = nodes.stream().filter(i -> "Film".equals(i.get("__typename"))).toList();
        var actorRows = nodes.stream().filter(i -> "Actor".equals(i.get("__typename"))).toList();
        assertThat(filmRows).hasSizeGreaterThanOrEqualTo(5);
        assertThat(actorRows).extracting(i -> i.get("actorId")).as("the seeded actors").contains(1, 2, 3, 4);
        assertThat(filmRows).allSatisfy(i -> {
            assertThat(i.get("filmId")).as("Film.filmId").isNotNull();
            assertThat(i.get("title")).as("Film.title").isNotNull();
        });
        assertThat(actorRows).allSatisfy(i -> {
            assertThat(i.get("actorId")).as("Actor.actorId").isNotNull();
            assertThat(i.get("firstName")).as("Actor.firstName").isNotNull();
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void documentsConnection_unionVariant_works() {
        // Union variant equivalent: documentsConnection wraps `Document = Film | Actor` in
        // @asConnection. Same emitter path as searchConnection; this test pins parity.
        Map<String, Object> data = execute("""
            { documentsConnection(first: 4) {
                nodes { __typename ... on Film { filmId } ... on Actor { actorId } }
                pageInfo { hasNextPage }
            } }
            """);
        var conn = (Map<String, Object>) data.get("documentsConnection");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(4);
        assertThat(nodes).extracting(i -> (String) i.get("__typename"))
            .allSatisfy(tn -> assertThat(tn).isIn("Film", "Actor"));
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_totalCount_returnsTotalRowCountAcrossParticipants() {
        // The connection's count closes over the UNION-ALL derived table 'pages', so totalCount
        // runs SELECT count(*) FROM (UNION ALL Film + Actor) AS pages.
        // The seed is 5 films + 3 actors; searchConnection takes no filter and other classes in
        // this module insert films, so the count is asserted as a floor. What that still
        // discriminates is the failure this case is for: a count over one branch of the union
        // instead of both reports 3 or 5, and an unwired count reports null.
        Map<String, Object> data = execute("""
            { searchConnection(first: 1) { totalCount } }
            """);
        var conn = (Map<String, Object>) data.get("searchConnection");
        assertThat(conn).extractingByKey("totalCount", as(INTEGER))
            .isNotNull()
            .isGreaterThanOrEqualTo(8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchConnection_totalCount_independentOfAfterCursor() {
        // The count is over the full UNION ALL, not the page window: paging past the start with an
        // after cursor must not shrink it.
        //
        // Read on the *last* page, which is what makes one number enough. There the rows after the
        // cursor number at most the page size, so a count that inherited the seek predicate reports
        // three or fewer while the whole union is at least the seed's eight. Comparing two pages'
        // counts instead would be the more direct statement of the claim and is not available: they
        // are two requests, and a film another class inserts between them fails the comparison for
        // a reason that is not this query's.
        String after = null;
        Map<String, Object> conn;
        Map<String, Object> pageInfo;
        int walked = 0;
        do {
            String args = after == null ? "first: 3" : "first: 3, after: \"" + after + "\"";
            Map<String, Object> data = execute("{ searchConnection(" + args + ") "
                + "{ totalCount nodes { __typename } pageInfo { hasNextPage endCursor } } }");
            conn = (Map<String, Object>) data.get("searchConnection");
            walked += ((List<Map<String, Object>>) conn.get("nodes")).size();
            pageInfo = (Map<String, Object>) conn.get("pageInfo");
            after = (String) pageInfo.get("endCursor");
        } while (Boolean.TRUE.equals(pageInfo.get("hasNextPage")) && walked < 200);

        assertThat(conn).extractingByKey("totalCount", as(INTEGER))
            .as("the count on the final page still spans the whole union, not the rows past its cursor")
            .isNotNull()
            .isGreaterThanOrEqualTo(8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void documentsConnection_totalCount_unionVariant_returnsTotalRowCount() {
        // Union variant parity: same emitter path, same totalCount shape.
        Map<String, Object> data = execute("""
            { documentsConnection(first: 1) { totalCount } }
            """);
        var conn = (Map<String, Object>) data.get("documentsConnection");
        assertThat(conn).extractingByKey("totalCount", as(INTEGER))
            .isNotNull()
            .isGreaterThanOrEqualTo(8);
    }

    // ===== Composite-PK participants in connection mode =====
    //
    // pagedItems wraps `interface PagedItem` (PagedA + PagedB, both composite (Integer, Integer)
    // PK) in @asConnection. Stage 1 orders and seeks the union in Graphitron 9.4's order, by
    // __typename and then the key columns (k1, k2), and the cursor is 9.4's: the type's name and
    // one value per key column.
    //
    // Seed (init.sql):
    //   paged_a (k1, k2, name): (1,1,'A-1-1'), (1,2,'A-1-2'), (2,1,'A-2-1')
    //   paged_b (k1, k2, name): (1,1,'B-1-1'), (1,3,'B-1-3'), (1,10,'B-1-10'), (3,1,'B-3-1')
    // Key order compares column by column, numerically: (1,1) < (1,2) < (1,3) < (1,10) < (2,1)
    // < (3,1). After the type's name, the global order is:
    //   PagedA[1,1], PagedA[1,2], PagedA[2,1], PagedB[1,1], PagedB[1,3], PagedB[1,10], PagedB[3,1].

    @Test
    @SuppressWarnings("unchecked")
    void pagedItemsConnection_firstPage_returnsFirstThreeAcrossCompositePkParticipants() {
        // first: 3 returns every PagedA row, PagedA sorting before PagedB.
        Map<String, Object> data = execute("""
            { pagedItems(first: 3) {
                nodes {
                    __typename
                    ... on PagedA { k1 k2 name }
                    ... on PagedB { k1 k2 name }
                }
                pageInfo { hasNextPage hasPreviousPage }
            } }
            """);
        var conn = (Map<String, Object>) data.get("pagedItems");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(3);
        assertThat(nodes).extracting(i -> i.get("__typename") + ":" + i.get("k1") + "," + i.get("k2"))
            .containsExactly("PagedA:1,1", "PagedA:1,2", "PagedA:2,1");
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);
        assertThat(pageInfo.get("hasPreviousPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pagedItemsConnection_afterCursor_returnsNextPage() {
        // Page 1 (first: 3) + after endCursor → page 2 (first: 3) returns the next 3.
        // The cursor encodes the last row's type name and key columns, base64-wrapped via
        // ConnectionHelper.encodeTypedCursor; decodeTypedCursor parses them back for the seek.
        Map<String, Object> page1Data = execute("""
            { pagedItems(first: 3) { pageInfo { endCursor } } }
            """);
        String endCursor = (String) ((Map<String, Object>) ((Map<String, Object>) page1Data.get("pagedItems")).get("pageInfo")).get("endCursor");
        assertThat(endCursor).isNotNull();

        Map<String, Object> page2Data = execute(
            "{ pagedItems(first: 3, after: \"" + endCursor + "\") { "
            + "nodes { __typename ... on PagedA { k1 k2 } ... on PagedB { k1 k2 } } "
            + "pageInfo { hasNextPage } } }");
        var conn2 = (Map<String, Object>) page2Data.get("pagedItems");
        List<Map<String, Object>> nodes2 = (List<Map<String, Object>>) conn2.get("nodes");
        assertThat(nodes2).hasSize(3);
        assertThat(nodes2).extracting(i -> i.get("__typename") + ":" + i.get("k1") + "," + i.get("k2"))
            .as("(1,10) sorts after (1,3), by key rather than by the text of the key")
            .containsExactly("PagedB:1,1", "PagedB:1,3", "PagedB:1,10");
        var pageInfo2 = (Map<String, Object>) conn2.get("pageInfo");
        // 7 total - 3 (page1) - 3 (page2) = 1 remaining → hasNextPage true.
        assertThat(pageInfo2.get("hasNextPage")).isEqualTo(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pagedItemsConnection_lastPage_hasNextPageFalse() {
        // first: 7 returns all 7 rows; over-fetch sees 7 rows (< pageSize+1 = 8) → hasNextPage false.
        Map<String, Object> data = execute("""
            { pagedItems(first: 7) {
                nodes { __typename }
                pageInfo { hasNextPage }
            } }
            """);
        var conn = (Map<String, Object>) data.get("pagedItems");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(7);
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pagedItemsConnection_totalCount_returnsTotalAcrossCompositePkParticipants() {
        // totalCount runs SELECT count(*) FROM (UNION ALL paged_a + paged_b) AS pages,
        // independent of the page window. 3 + 4 = 7.
        Map<String, Object> data = execute("""
            { pagedItems(first: 1) { totalCount } }
            """);
        var conn = (Map<String, Object>) data.get("pagedItems");
        assertThat(conn.get("totalCount")).isEqualTo(7);
    }

    // ===== Union child =====
    //
    // Address.occupants returns a union of Customer + Staff rows whose address_id matches
    // the parent Address record. Stage-1 narrow UNION ALL adds a per-branch
    // .where(<participant>.address_id = parentRecord.address_id) predicate; stage-2
    // dispatches per typename, the same shape as the root polymorphic case.

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupants_returnsCustomersAndStaffForAddress() {
        // init.sql seeds:
        //   address_id=1: Customers Mary + Barbara (2), no staff
        //   address_id=3: Customer Linda (1), Staff Mike (1) — mixed types
        // Linda is Customer 3 with store_id=2; navigate Customer.address to reach Address(3).
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["3"], store_id: "2") {
                firstName
                address {
                    addressId
                    occupants {
                        __typename
                        ... on Customer { firstName }
                        ... on Staff { firstName }
                    }
                }
            } }
            """);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customerById");
        assertThat(customers).hasSize(1);
        var address = (Map<String, Object>) customers.get(0).get("address");
        assertThat(address.get("addressId")).isEqualTo(3);
        var occupants = (List<Map<String, Object>>) address.get("occupants");
        // Graphitron 9.4's order: by type name, then key, so Customer 3 (Linda) before Staff 1 (Mike).
        assertThat(occupants).extracting(o -> o.get("__typename"))
            .containsExactly("Customer", "Staff");
        assertThat(occupants).extracting(o -> o.get("firstName"))
            .containsExactly("Linda", "Mike");
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupants_homogeneousAddress_returnsOnlyOneType() {
        // Address(1) has only Customers (Mary, Barbara) — the Staff branch's stage-1 SELECT
        // returns no rows, and the per-typename dispatch skips selectStaffForOccupants
        // because byType.containsKey("Staff") is false. Mary is Customer 1 in store 1.
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["1"], store_id: "1") {
                address {
                    addressId
                    occupants { __typename }
                }
            } }
            """);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customerById");
        var address = (Map<String, Object>) customers.get(0).get("address");
        assertThat(address.get("addressId")).isEqualTo(1);
        var occupants = (List<Map<String, Object>>) address.get("occupants");
        assertThat(occupants).hasSize(2);
        assertThat(occupants).extracting(o -> o.get("__typename"))
            .containsOnly("Customer");
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupants_asymmetricFragment_responsePayloadDropsInactiveBranch() {
        // Behavioural pin: an asymmetric inline fragment over the union projects firstName
        // only on Customer. graphql-java drops unselected fields at serialisation, so the wire
        // payload alone cannot catch SQL over-selection; the per-typename wrapper restricts
        // the selection at the SQL layer, and the SQL-layer proof lives in
        // PolymorphicProjectionQueryTest. This test pins the response shape: a regression that
        // under-selects active branches fails loudly here as a null firstName on active
        // Customer rows.
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["3"], store_id: "2") {
                address {
                    addressId
                    occupants {
                        __typename
                        ... on Customer { firstName }
                    }
                }
            } }
            """);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customerById");
        var address = (Map<String, Object>) customers.get(0).get("address");
        var occupants = (List<Map<String, Object>>) address.get("occupants");
        var byType = occupants.stream()
            .collect(java.util.stream.Collectors.groupingBy(o -> (String) o.get("__typename")));
        assertThat((String) byType.get("Customer").get(0).get("firstName")).isEqualTo("Linda");
        // Staff branch must still resolve (the union member exists in the result), but its
        // firstName key is absent from the projected map because no Staff fragment requested it.
        assertThat(byType.get("Staff").get(0))
            .doesNotContainKey("firstName")
            .containsKey("__typename");
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupants_perBranchWhereScopesToAddress() {
        // Two independent address parents must each scope their UNION ALL branches to their
        // own address_id. Mary (address 1, all-customer occupants) and Linda (address 3,
        // mixed occupants) have disjoint occupant sets; the per-branch parentRecord-FK
        // predicate is what keeps those scopes independent.
        Map<String, Object> data = execute("""
            { customers(active: true) {
                customerId
                firstName
                address {
                    addressId
                    occupants { __typename ... on Customer { firstName } ... on Staff { firstName } }
                }
            } }
            """);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) data.get("customers");
        var byCustomerId = customers.stream()
            .collect(java.util.stream.Collectors.toMap(
                c -> (Integer) c.get("customerId"),
                c -> (Map<String, Object>) c.get("address")));
        var addressOfMary = byCustomerId.get(1);
        var addressOfLinda = byCustomerId.get(3);
        assertThat(addressOfMary.get("addressId")).isEqualTo(1);
        assertThat(addressOfLinda.get("addressId")).isEqualTo(3);
        var maryOccupants = (List<Map<String, Object>>) addressOfMary.get("occupants");
        var lindaOccupants = (List<Map<String, Object>>) addressOfLinda.get("occupants");
        assertThat(maryOccupants).extracting(o -> o.get("firstName"))
            .as("address 1 occupants are only Customers (Mary, Barbara), in key order")
            .containsExactly("Mary", "Barbara");
        assertThat(lindaOccupants).extracting(o -> o.get("firstName"))
            .as("address 3 occupants are mixed, by type name then key (Customer 3 Linda, Staff 1 Mike)")
            .containsExactly("Linda", "Mike");
    }

    // ===== Union child + @asConnection =====
    //
    // Address.occupantsConnection wraps the same union as Address.occupants but in connection
    // mode. The per-branch parent-FK WHERE lives inside each UNION ALL branch; the outer
    // pagesTable derived table feeds .seek/.limit and the connection's count, so totalCount
    // counts only this parent's occupants.

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_returnsParentScopedRows() {
        // Address(3) has Linda (Customer) + Mike (Staff). The connection returns both nodes;
        // hasNextPage is false because pageSize 5 over-fetches and only 2 rows exist.
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["3"], store_id: "2") {
                address {
                    addressId
                    occupantsConnection {
                        nodes { __typename ... on Customer { firstName } ... on Staff { firstName } }
                        pageInfo { hasNextPage hasPreviousPage }
                    }
                }
            } }
            """);
        var customers = (List<Map<String, Object>>) data.get("customerById");
        var address = (Map<String, Object>) customers.get(0).get("address");
        assertThat(address.get("addressId")).isEqualTo(3);
        var conn = (Map<String, Object>) address.get("occupantsConnection");
        var nodes = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(nodes).hasSize(2);
        assertThat(nodes).extracting(n -> n.get("firstName"))
            .containsExactlyInAnyOrder("Linda", "Mike");
        var pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(false);
        assertThat(pageInfo.get("hasPreviousPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_totalCount_isParentScoped() {
        // The per-branch parentRecord-FK WHERE inside each UNION ALL branch is what makes
        // totalCount count only this parent's occupants. Address(2) has 2 customers
        // (Patricia, Elizabeth) + 1 staff (Jon) = 3; Address(3) has 1 customer (Linda) +
        // 1 staff (Mike) = 2. If the WHERE were dropped the count would collapse to the
        // global occupant total.
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["2"], store_id: "1") {
                address { addressId occupantsConnection { totalCount } }
            } }
            """);
        var customers = (List<Map<String, Object>>) data.get("customerById");
        var address = (Map<String, Object>) customers.get(0).get("address");
        assertThat(address.get("addressId")).isEqualTo(2);
        var conn = (Map<String, Object>) address.get("occupantsConnection");
        assertThat(conn.get("totalCount")).isEqualTo(3);

        Map<String, Object> data3 = execute("""
            { customerById(customer_id: ["3"], store_id: "2") {
                address { addressId occupantsConnection { totalCount } }
            } }
            """);
        var address3 = (Map<String, Object>) ((List<Map<String, Object>>) data3.get("customerById"))
            .get(0).get("address");
        assertThat(((Map<String, Object>) address3.get("occupantsConnection")).get("totalCount"))
            .isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_paginationWithAfterCursor() {
        // Address(2) has 3 occupants. Sort keys: Customer 2 (Patricia), Customer 5 (Elizabeth),
        // Staff 2 (Jon). Tie order with __typename ASC at sort=2 places Customer before Staff.
        // first: 2 returns the first 2 by sort key; after-cursor advances to the third.
        Map<String, Object> page1Data = execute("""
            { customerById(customer_id: ["2"], store_id: "1") {
                address { occupantsConnection(first: 2) {
                    edges { cursor node { __typename ... on Customer { firstName } ... on Staff { firstName } } }
                    pageInfo { endCursor hasNextPage }
                } }
            } }
            """);
        var page1Conn = (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>) page1Data
            .get("customerById")).get(0).get("address")).get("occupantsConnection");
        var edges1 = (List<Map<String, Object>>) page1Conn.get("edges");
        assertThat(edges1).hasSize(2);
        var pageInfo1 = (Map<String, Object>) page1Conn.get("pageInfo");
        assertThat(pageInfo1.get("hasNextPage")).isEqualTo(true);
        String endCursor = (String) pageInfo1.get("endCursor");
        assertThat(endCursor).isNotNull();

        Map<String, Object> page2Data = execute(
            "{ customerById(customer_id: [\"2\"], store_id: \"1\") { "
            + "address { occupantsConnection(first: 2, after: \"" + endCursor + "\") { "
            + "nodes { __typename ... on Customer { firstName } ... on Staff { firstName } } "
            + "pageInfo { hasNextPage } } } } }");
        var page2Conn = (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>) page2Data
            .get("customerById")).get(0).get("address")).get("occupantsConnection");
        var nodes2 = (List<Map<String, Object>>) page2Conn.get("nodes");
        assertThat(nodes2).hasSize(1);
        assertThat(((Map<String, Object>) page2Conn.get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    /**
     * Graphitron 9.4's page over participants each on a table of its own, its expectations read off
     * v9.4.4's FetchMultiTableDBMethodGenerator and QueryHelper: ordered by the participant's name, then
     * its row's key; the cursor the URL-safe Base64, without padding, of
     * {"typeName":"&lt;name&gt;","fields":[&lt;key&gt;]}; an after cursor seeks past its row across the
     * participants, so a cursor 9.4 issued keeps its place. Address(2) holds Customer 2 (Patricia),
     * Customer 5 (Elizabeth) and Staff 2 (Jon).
     */
    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_pagesAsGraphitron94() {
        var first = occupantsPage("first: 2");
        assertThat((List<Map<String, Object>>) first.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("firstName"), e -> e.get("cursor"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("Patricia", cursor94("{\"typeName\":\"Customer\",\"fields\":[2]}")),
                org.assertj.core.groups.Tuple.tuple("Elizabeth", cursor94("{\"typeName\":\"Customer\",\"fields\":[5]}")));
        assertThat(((Map<String, Object>) first.get("pageInfo")).get("hasNextPage")).isEqualTo(true);

        // A cursor in the middle of a participant's rows, and one at its last row, the next page
        // starting on the next participant's.
        assertThat(names(occupantsPage("first: 5, after: \"" + cursor94("{\"typeName\":\"Customer\",\"fields\":[2]}") + "\"")))
            .containsExactly("Elizabeth", "Jon");
        var boundary = occupantsPage("first: 5, after: \"" + cursor94("{\"typeName\":\"Customer\",\"fields\":[5]}") + "\"");
        assertThat(names(boundary)).containsExactly("Jon");
        assertThat(((Map<String, Object>) boundary.get("pageInfo")).get("hasPreviousPage")).isEqualTo(true);
        // The object as a database renders it, spaced, reads the same.
        assertThat(names(occupantsPage("first: 5, after: \"" + cursor94("{\"typeName\" : \"Customer\", \"fields\" : [5]}") + "\"")))
            .containsExactly("Jon");
    }

    /**
     * A root over participants each on a table of its own pages as a child's does, its expectations
     * read off v9.4.4's FetchMultiTableDBMethodGenerator and QueryHelper, which generate a root's
     * page and a child's alike: ordered by the participant's name, then its row's key, column by
     * column; the cursor 9.4's object. PagedA holds (1,1), (1,2), (2,1); PagedB (1,1), (1,3), (1,10),
     * (3,1).
     */
    @Test
    @SuppressWarnings("unchecked")
    void pagedItemsConnection_pagesAsGraphitron94() {
        var first = pagedItemsPage("first: 2");
        assertThat((List<Map<String, Object>>) first.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("name"), e -> e.get("cursor"))
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("A-1-1", cursor94("{\"typeName\":\"PagedA\",\"fields\":[1,1]}")),
                org.assertj.core.groups.Tuple.tuple("A-1-2", cursor94("{\"typeName\":\"PagedA\",\"fields\":[1,2]}")));
        // A cursor at a participant's last row, the next page starting on the next participant's,
        // and one in the middle of its rows, (1,10) after (1,3).
        assertThat(itemNames(pagedItemsPage("first: 2, after: \""
                + cursor94("{\"typeName\":\"PagedA\",\"fields\":[2,1]}") + "\"")))
            .containsExactly("B-1-1", "B-1-3");
        assertThat(itemNames(pagedItemsPage("first: 5, after: \""
                + cursor94("{\"typeName\" : \"PagedB\", \"fields\" : [1, 3]}") + "\"")))
            .containsExactly("B-1-10", "B-3-1");
        assertThat(itemNames(pagedItemsPage("last: 2, before: \""
                + cursor94("{\"typeName\":\"PagedB\",\"fields\":[1,1]}") + "\"")))
            .containsExactly("A-1-2", "A-2-1");
    }

    /**
     * A root list over participants each on a table of its own, in Graphitron 9.4's order, by the
     * participant's name and then the key: store 1 holds customers 1, 2 and 4 and staff 1, so the
     * customers come first though staff 1 shares customer 1's key value.
     */
    @Test
    @SuppressWarnings("unchecked")
    void occupantsByStoreId_listsAsGraphitron94() {
        var rows = (List<Map<String, Object>>) execute("{ occupantsByStoreId(storeId: [\"1\"]) { __typename"
            + " ... on Customer { customerId } ... on Staff { staffId } } }").get("occupantsByStoreId");
        assertThat(rows).extracting(r -> r.get("__typename") + ":" + (r.containsKey("customerId")
                ? r.get("customerId") : r.get("staffId")))
            .containsExactly("Customer:1", "Customer:2", "Customer:4", "Staff:1");
    }

    /**
     * A root answering one participant's row, as Graphitron 9.4 read it: a store reaching several
     * rows is refused rather than answered with one of them.
     */
    @Test
    @SuppressWarnings("unchecked")
    void occupantByStoreId_refusesASecondRow() {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query("{ occupantByStoreId(storeId: \"1\") { __typename } }").build());
        assertThat(result.getErrors()).as("a second row is refused").isNotEmpty();
        assertThat(((Map<String, Object>) result.getData()).get("occupantByStoreId")).isNull();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> pagedItemsPage(String arguments) {
        return (Map<String, Object>) execute("{ pagedItems(" + arguments + ") { edges { cursor node {"
            + " ... on PagedA { name } ... on PagedB { name } } } } }").get("pagedItems");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> itemNames(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("edges")).stream()
            .map(e -> ((Map<String, Object>) e.get("node")).get("name")).toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> occupantsPage(String arguments) {
        var data = execute("{ customerById(customer_id: [\"2\"], store_id: \"1\") { address { occupantsConnection("
            + arguments + ") { edges { cursor node { ... on Customer { firstName } ... on Staff { firstName } } }"
            + " pageInfo { hasNextPage hasPreviousPage } } } } }");
        return (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>) data.get("customerById"))
            .get(0).get("address")).get("occupantsConnection");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> names(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("edges")).stream()
            .map(e -> ((Map<String, Object>) e.get("node")).get("firstName")).toList();
    }

    private static String cursor94(String json) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_dataLoaderBatchesAcrossParents() {
        // Batching ratchet: the statement count does not grow with the number of parents. Each
        // batch's pages are one statement and each participant a page reaches one lookup more, so
        // three active customers and two inactive ones each add at most three statements to the
        // same query without the connection; a per-parent shape would fire one page query per
        // parent. Selecting totalCount adds the batch's one grouped count.
        for (boolean active : List.of(true, false)) {
            int base = statements(active, "");
            int paged = statements(active, "occupantsConnection(first: 1) { edges { node { __typename } } }");
            int counted = statements(active,
                "occupantsConnection(first: 1) { edges { node { __typename } } totalCount }");
            assertThat(paged - base)
                .as("the pages and their lookups, active: " + active)
                .isBetween(2, 3);
            assertThat(counted)
                .as("totalCount adds one statement, active: " + active)
                .isEqualTo(paged + 1);
        }
    }

    @SuppressWarnings("unchecked")
    private int statements(boolean active, String occupants) {
        QUERY_COUNT.set(0);
        var customers = (List<Map<String, Object>>) execute("{ customers(active: " + active
            + ") { customerId address { addressId " + occupants + " } } }").get("customers");
        assertThat(customers).as("the fixture's active and inactive customers").hasSize(active ? 3 : 2);
        return QUERY_COUNT.get();
    }

    // ===== Composite-PK parent for child interface @asConnection =====
    //
    // Project's PK is (org_id, project_id); ProjectNote and ProjectEvent FK back via
    // composite (org_id, project_id) → project. The RowN widening (Row1 → Row2) is pinned at
    // the unit tier (TypeFetcherGeneratorTest); these tests carry it through to PostgreSQL.
    //
    // Seed (init.sql):
    //   project (org_id, project_id, name): (1,100,'Atlas'), (1,101,'Beacon'), (2,100,'Cipher')
    //   project_note (note_id auto, org_id, project_id, body):
    //     (1, 1, 100, 'Atlas-N1'), (2, 1, 100, 'Atlas-N2'), (3, 1, 100, 'Atlas-N3'),
    //     (4, 1, 101, 'Beacon-N1'), (5, 1, 101, 'Beacon-N2'), (6, 2, 100, 'Cipher-N1')
    //   project_event (event_id auto, org_id, project_id, summary):
    //     (1, 1, 100, 'Atlas-E1'),
    //     (2, 1, 101, 'Beacon-E1'), (3, 1, 101, 'Beacon-E2'),
    //     (4, 2, 100, 'Cipher-E1')
    // Per-parent counts: Atlas 3+1=4, Beacon 2+2=4, Cipher 1+1=2.

    @Test
    @SuppressWarnings("unchecked")
    void projectItemsConnection_returnsParentScopedRows() {
        // Each parent's connection counts only its own children. Atlas has 4 items, Cipher has 2.
        // The parent PK columns (orgId, projectId) must be projected so the child fetcher can
        // extract them from env.getSource() — selecting them explicitly satisfies the framework's
        // jOOQ row-type contract on the parent Record.
        Map<String, Object> data = execute("""
            { projects { name orgId projectId items { nodes { __typename } } } }
            """);
        var projects = (List<Map<String, Object>>) data.get("projects");
        var byName = projects.stream()
            .collect(java.util.stream.Collectors.toMap(p -> (String) p.get("name"), java.util.function.Function.identity()));
        var atlasItems = (List<Map<String, Object>>) ((Map<String, Object>) byName.get("Atlas").get("items")).get("nodes");
        var beaconItems = (List<Map<String, Object>>) ((Map<String, Object>) byName.get("Beacon").get("items")).get("nodes");
        var cipherItems = (List<Map<String, Object>>) ((Map<String, Object>) byName.get("Cipher").get("items")).get("nodes");
        assertThat(atlasItems).hasSize(4);
        assertThat(beaconItems).hasSize(4);
        assertThat(cipherItems).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectItemsConnection_totalCount_isParentScoped() {
        // Each per-parent connection's count reads slot i of the batch's grouped count over the
        // union, so totalCount restricts to the carrier parent's slice. Cipher should report
        // exactly 2; Atlas exactly 4. The count costs one statement for the three projects.
        QUERY_COUNT.set(0);
        execute("""
            { projects { name orgId projectId items { __typename } } }
            """);
        int uncounted = QUERY_COUNT.get();
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { projects { name orgId projectId items { totalCount } } }
            """);
        assertThat(QUERY_COUNT.get())
            .as("one grouped count statement for the batch of three projects")
            .isEqualTo(uncounted + 1);
        var projects = (List<Map<String, Object>>) data.get("projects");
        var byName = projects.stream()
            .collect(java.util.stream.Collectors.toMap(p -> (String) p.get("name"), java.util.function.Function.identity()));
        assertThat(((Map<String, Object>) byName.get("Atlas").get("items")).get("totalCount")).isEqualTo(4);
        assertThat(((Map<String, Object>) byName.get("Beacon").get("items")).get("totalCount")).isEqualTo(4);
        assertThat(((Map<String, Object>) byName.get("Cipher").get("items")).get("totalCount")).isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectItemsConnection_paginationWithAfterCursor() {
        // Sort order within a parent is (sortField ASC, __typename ASC). Beacon has Notes 4, 5
        // and Events 2, 3. PK ASC interleave: Event(2), Event(3), Note(4), Note(5). first: 2
        // returns the first two Events; after-cursor advances to the two Notes.
        Map<String, Object> page1Data = execute("""
            { projects {
                name orgId projectId
                items(first: 2) {
                    edges { node { __typename ... on ProjectNote { noteId } ... on ProjectEvent { eventId } } }
                    pageInfo { endCursor hasNextPage }
                }
            } }
            """);
        var projects = (List<Map<String, Object>>) page1Data.get("projects");
        var beacon = projects.stream().filter(p -> "Beacon".equals(p.get("name"))).findFirst().orElseThrow();
        var page1Conn = (Map<String, Object>) beacon.get("items");
        var pageInfo1 = (Map<String, Object>) page1Conn.get("pageInfo");
        assertThat(pageInfo1.get("hasNextPage")).isEqualTo(true);
        String endCursor = (String) pageInfo1.get("endCursor");
        assertThat(endCursor).isNotNull();

        // Page 2: filter to Beacon only via the after cursor on the second projects fetch.
        // Since `projects` returns all parents, we re-fetch with after cursor and filter again.
        Map<String, Object> page2Data = execute(
            "{ projects { name orgId projectId items(first: 2, after: \"" + endCursor + "\") { "
            + "nodes { __typename ... on ProjectNote { noteId } ... on ProjectEvent { eventId } } "
            + "pageInfo { hasNextPage } } } }");
        var projects2 = (List<Map<String, Object>>) page2Data.get("projects");
        var beacon2 = projects2.stream().filter(p -> "Beacon".equals(p.get("name"))).findFirst().orElseThrow();
        var page2Conn = (Map<String, Object>) beacon2.get("items");
        var nodes2 = (List<Map<String, Object>>) page2Conn.get("nodes");
        assertThat(nodes2).extracting(n -> n.get("__typename"))
            .as("Beacon page 2 should be the two Notes after the two Events")
            .containsExactly("ProjectNote", "ProjectNote");
        assertThat(((Map<String, Object>) page2Conn.get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectItemsConnection_inlineFragmentResolvesPerType() {
        // Inline fragments dispatch per concrete type so ProjectNote rows expose noteId+body and
        // ProjectEvent rows expose eventId+summary. The TypeResolver routes via __typename on
        // each typed Record.
        Map<String, Object> data = execute("""
            { projects {
                name orgId projectId
                items {
                    nodes {
                        __typename
                        ... on ProjectNote { noteId body }
                        ... on ProjectEvent { eventId summary }
                    }
                }
            } }
            """);
        var projects = (List<Map<String, Object>>) data.get("projects");
        var atlas = projects.stream().filter(p -> "Atlas".equals(p.get("name"))).findFirst().orElseThrow();
        var atlasItems = (List<Map<String, Object>>) ((Map<String, Object>) atlas.get("items")).get("nodes");
        var noteRows = atlasItems.stream().filter(n -> "ProjectNote".equals(n.get("__typename"))).toList();
        var eventRows = atlasItems.stream().filter(n -> "ProjectEvent".equals(n.get("__typename"))).toList();
        assertThat(noteRows).hasSize(3);
        assertThat(eventRows).hasSize(1);
        assertThat(noteRows).allSatisfy(n -> {
            assertThat(n.get("noteId")).as("ProjectNote.noteId").isNotNull();
            assertThat((String) n.get("body")).as("ProjectNote.body").startsWith("Atlas-N");
        });
        assertThat(eventRows).allSatisfy(e -> {
            assertThat(e.get("eventId")).as("ProjectEvent.eventId").isNotNull();
            assertThat((String) e.get("summary")).as("ProjectEvent.summary").isEqualTo("Atlas-E1");
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectItemsConnection_dataLoaderBatchesAcrossParents() {
        // Batching ratchet for composite-PK parents: with 3 parents (Atlas, Beacon, Cipher)
        // fetching items in one request, the DataLoader collapses the per-branch UNION-ALL
        // page-rows query to ONE invocation. parentInput VALUES is keyed Row3<Integer,
        // Integer, Integer> (idx + composite parent PK) and the per-branch JOIN ON emits an
        // AND-chain over (org_id, project_id). Without the RowN widening this fails to
        // compile; unbatched it fires 3 separate UNION-ALLs.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { projects {
                name orgId projectId
                items(first: 1) {
                    edges { node { __typename } }
                }
            } }
            """);
        var projects = (List<Map<String, Object>>) data.get("projects");
        assertThat(projects).hasSize(3);
        // Root, one batched page statement, and one per-typename SELECT each for ProjectNote and
        // ProjectEvent. Unbatched, the page statement alone would run once per parent.
        assertThat(QUERY_COUNT.get())
            .as("statements for three composite-PK parents")
            .isEqualTo(4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addressOccupantsConnection_inlineFragmentResolvesPerType() {
        // Connection-path TypeResolver routing: inline fragments dispatch per concrete type so
        // Customer rows expose customerId+firstName and Staff rows expose staffId+firstName.
        Map<String, Object> data = execute("""
            { customerById(customer_id: ["3"], store_id: "2") {
                address { occupantsConnection {
                    nodes {
                        __typename
                        ... on Customer { customerId firstName }
                        ... on Staff { staffId firstName }
                    }
                } }
            } }
            """);
        var address = (Map<String, Object>) ((List<Map<String, Object>>) data.get("customerById"))
            .get(0).get("address");
        var conn = (Map<String, Object>) address.get("occupantsConnection");
        var nodes = (List<Map<String, Object>>) conn.get("nodes");
        var customerRow = nodes.stream().filter(n -> "Customer".equals(n.get("__typename"))).findFirst().orElseThrow();
        var staffRow = nodes.stream().filter(n -> "Staff".equals(n.get("__typename"))).findFirst().orElseThrow();
        assertThat(customerRow.get("customerId")).isNotNull();
        assertThat(customerRow.get("firstName")).isEqualTo("Linda");
        assertThat(staffRow.get("staffId")).isNotNull();
        assertThat(staffRow.get("firstName")).isEqualTo("Mike");
    }

    // ===== INSERT emitter (DML mutation, TableBoundReturnType) =====

    @Test
    @SuppressWarnings("unchecked")
    void createFilm_insertsRowAndReturnsProjectedFilm() {
        // INSERT mutation with @table return: the write commits with a PK-only RETURNING
        // inside a transaction, the rows companion re-fetches the selected columns by that
        // key, and graphql-java walks the returned Record. It counts only rows carrying its own
        // marker, so the count says what this mutation did and nothing else.
        String marker = "R22-PHASE-2-FILM-" + java.util.UUID.randomUUID();
        var ownRow = org.jooq.impl.DSL.field("title").eq(marker);
        int countBefore = dsl.fetchCount(org.jooq.impl.DSL.table("film"), ownRow);
        Map<String, Object> data = execute("""
            mutation {
                createFilm(in: { title: "%s", languageId: 1 }) {
                    title
                    languageId
                    rentalRate
                }
            }
            """.formatted(marker));

        Map<String, Object> created = (Map<String, Object>) data.get("createFilm");
        assertThat(created).containsEntry("title", marker);
        assertThat(created).containsEntry("languageId", 1);
        // rental_rate has a DB-side default of 4.99 that flows back through the RETURNING
        // projection, even though the input does not supply it.
        assertThat(((Number) created.get("rentalRate")).doubleValue()).isEqualTo(4.99);

        int countAfter = dsl.fetchCount(org.jooq.impl.DSL.table("film"), ownRow);
        assertThat(countAfter)
            .as("createFilm inserted exactly one row")
            .isEqualTo(countBefore + 1);
    }

    // ===== Root @routine reads taking the mpaa_rating enum, one value or an array =====

    /** The ids of the films rated one of {@code ratings}, read off {@code context} in film_id order. */
    private static List<Integer> filmIdsRated(DSLContext context, String... ratings) {
        return context.select(DSL.field("film_id", Integer.class)).from(DSL.table("film"))
            .where(DSL.field("rating::text").in((Object[]) ratings))
            .orderBy(DSL.field("film_id")).fetch(0, Integer.class);
    }

    private static List<Object> filmIds(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream().map(f -> f.get("filmId")).toList();
    }

    @Test
    void filmsRatedAny_aListOfTwoRatingsAnswersTheFilmsOfThoseRatings() {
        // G and NC_17 reach films_rated_any as an array of MpaaRating constants, NC_17 the constant
        // of the GraphQL value's name, whose literal is 'NC-17': the seed's films 2 and 4 (G) and 3
        // (NC-17), and neither PG film.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRatedAny(ratings: [G, NC_17]) { filmId } }");
            var expected = filmIdsRated(snapshot, "G", "NC-17");
            assertThat(expected).contains(2, 3, 4).doesNotContain(1, 5);
            assertThat(filmIds(data, "filmsRatedAny")).containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    @Test
    void filmsRated_oneRatingAnswersTheFilmsOfThatRating() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRated(rating: PG) { filmId } }");
            var expected = filmIdsRated(snapshot, "PG");
            assertThat(expected).contains(1, 5).doesNotContain(2, 3, 4);
            assertThat(filmIds(data, "filmsRated")).containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    @Test
    void filmsRatedAny_anEmptyListAnswersNoFilms() {
        inSnapshot(snapshot -> assertThat(filmIds(executeOn(snapshot, "{ filmsRatedAny(ratings: []) { filmId } }"),
            "filmsRatedAny")).isEmpty());
    }

    // ===== A list of enum values bound to a Java list or array of the enum =====

    /** Each element reaches a @service's List of the Java enum as its constant, in the list's order. */
    @Test
    void enumList_serviceTakingAListOfTheJavaEnum() {
        assertThat(execute("{ ratingsViaList(ratings: [G, NC_17]) }"))
            .containsEntry("ratingsViaList", "MpaaRating:G,MpaaRating:NC-17");
    }

    /** The same into an array of the Java enum. */
    @Test
    void enumList_serviceTakingAnArrayOfTheJavaEnum() {
        assertThat(execute("{ ratingsViaArray(ratings: [G, NC_17]) }"))
            .containsEntry("ratingsViaArray", "MpaaRating[],MpaaRating:G,MpaaRating:NC-17");
    }

    /** The same into a List member of the bean a @service's input object is built into. */
    @Test
    void enumList_serviceTakingABeanWithAListOfTheJavaEnum() {
        assertThat(execute("{ ratingsViaBean(filter: {ratings: [G, NC_17]}) }"))
            .containsEntry("ratingsViaBean", "MpaaRating:G,MpaaRating:NC-17");
    }

    /** A @condition taking a List of the Java enum filters on each element's constant. */
    @Test
    void enumList_conditionTakingAListOfTheJavaEnum() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRatedInCondition(ratings: [G, NC_17]) { filmId } }");
            assertThat(filmIds(data, "filmsRatedInCondition"))
                .containsExactlyInAnyOrderElementsOf(filmIdsRated(snapshot, "G", "NC-17"));
        });
    }

    /** The same into an array of the Java enum. */
    @Test
    void enumList_conditionTakingAnArrayOfTheJavaEnum() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRatedInArray(ratings: [G, NC_17]) { filmId } }");
            assertThat(filmIds(data, "filmsRatedInArray"))
                .containsExactlyInAnyOrderElementsOf(filmIdsRated(snapshot, "G", "NC-17"));
        });
    }

    /** The same into a List member of the bean a @condition's input object is built into. */
    @Test
    void enumList_conditionTakingABeanWithAListOfTheJavaEnum() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRatedInBean(filter: {ratings: [G, NC_17]}) { filmId } }");
            assertThat(filmIds(data, "filmsRatedInBean"))
                .containsExactlyInAnyOrderElementsOf(filmIdsRated(snapshot, "G", "NC-17"));
        });
    }

    // ===== Set parameters: a list argument copied into the Set a @service or @condition takes =====

    /** Film ids titled any of {@code titles}, in film id order. */
    private static List<Integer> filmIdsTitled(DSLContext context, String... titles) {
        return context.select(DSL.field("film_id", Integer.class)).from(DSL.table("film"))
            .where(DSL.field("title").in((Object[]) titles))
            .orderBy(DSL.field("film_id")).fetch(0, Integer.class);
    }

    /** Two titles of the seed's films, in the order a client sends them. */
    private List<String> twoTitles() {
        var titles = dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
            .orderBy(DSL.field("film_id")).limit(2).fetch(0, String.class);
        return List.of(titles.get(1), titles.get(0));
    }

    /** A list of strings reaches a @service's Set<String> as a LinkedHashSet, in the list's order. */
    @Test
    void setParameter_serviceTakingASetOfStrings() {
        var titles = twoTitles();
        assertThat(execute("{ titlesViaSet(titles: [\"" + titles.get(0) + "\", \"" + titles.get(1) + "\", \""
                + titles.get(0) + "\"]) }"))
            .containsEntry("titlesViaSet", "LinkedHashSet:" + titles.get(0) + "," + titles.get(1));
    }

    /** A list of enum values reaches a @service's Set of the Java enum, each element its constant. */
    @Test
    void setParameter_serviceTakingASetOfTheJavaEnum() {
        assertThat(execute("{ ratingsViaSet(ratings: [NC_17, G]) }"))
            .containsEntry("ratingsViaSet", "LinkedHashSet:NC-17,G");
    }

    /** A list of input objects reaches a @service's Set of beans, each built, each with a Set member. */
    @Test
    void setParameter_serviceTakingASetOfBeans() {
        assertThat(execute("{ filtersViaSet(filters: [{titles: [\"b\", \"a\"]}, {titles: [\"c\"]}]) }"))
            .containsEntry("filtersViaSet", "LinkedHashSet:LinkedHashSet:b,a;LinkedHashSet:c");
    }

    /** A list reaches the Set member of the bean a @service's input object is built into. */
    @Test
    void setParameter_serviceTakingABeanWithASetMember() {
        assertThat(execute("{ titlesViaBean(filter: {titles: [\"b\", \"a\"]}) }"))
            .containsEntry("titlesViaBean", "LinkedHashSet:b,a");
    }

    /** A @condition taking a Set<String> filters on its titles. */
    @Test
    void setParameter_conditionTakingASetOfStrings() {
        var titles = twoTitles();
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsTitledInSet(titles: [\"" + titles.get(0) + "\", \""
                + titles.get(1) + "\"]) { filmId } }");
            assertThat(filmIds(data, "filmsTitledInSet"))
                .containsExactlyInAnyOrderElementsOf(filmIdsTitled(snapshot, titles.toArray(String[]::new)));
        });
    }

    /** A @condition taking a Set of the Java enum filters on each element's constant. */
    @Test
    void setParameter_conditionTakingASetOfTheJavaEnum() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsRatedInSet(ratings: [G, NC_17]) { filmId } }");
            assertThat(filmIds(data, "filmsRatedInSet"))
                .containsExactlyInAnyOrderElementsOf(filmIdsRated(snapshot, "G", "NC-17"));
        });
    }

    /** A @condition taking a Set of beans built from a list of input objects filters on all their titles. */
    @Test
    void setParameter_conditionTakingASetOfBeans() {
        var titles = twoTitles();
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsTitledInAnySet(filters: [{titles: [\"" + titles.get(0)
                + "\"]}, {titles: [\"" + titles.get(1) + "\"]}]) { filmId } }");
            assertThat(filmIds(data, "filmsTitledInAnySet"))
                .containsExactlyInAnyOrderElementsOf(filmIdsTitled(snapshot, titles.toArray(String[]::new)));
        });
    }

    /** A @condition taking a bean with a Set member filters on the member's titles. */
    @Test
    void setParameter_conditionTakingABeanWithASetMember() {
        var titles = twoTitles();
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ filmsTitledInBeanSet(filter: {titles: [\"" + titles.get(0)
                + "\"]}) { filmId } }");
            assertThat(filmIds(data, "filmsTitledInBeanSet"))
                .containsExactlyInAnyOrderElementsOf(filmIdsTitled(snapshot, titles.get(0)));
        });
    }

    // ===== Routine write: @routine on Mutation commits before the follow-up query =====

    /** Rentals of one (inventory, customer) pair: a count over rows the calling test names, not the table. */
    private int rentalCount(int inventoryId, int customerId) {
        return dsl.fetchCount(org.jooq.impl.DSL.table("rental"),
            org.jooq.impl.DSL.field("inventory_id", Integer.class).eq(inventoryId)
                .and(org.jooq.impl.DSL.field("customer_id", Integer.class).eq(customerId)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilm_routineWriteCommitsAndReturnsReReadRow() {
        // The routine call IS the write: step 1 runs rent_film (a VOLATILE set-returning
        // function inserting a rental row) inside dsl.transactionResult(...) and captures the
        // returned rental_id; step 2 re-reads the committed row from the rental table after the
        // commit. The response row and the independent jOOQ read below both observe the
        // committed state.
        int countBefore = rentalCount(2, 3);
        Integer rentalId = null;
        Map<String, Object> data = execute("""
            mutation {
                rentFilm(inventoryId: 2, customerId: 3) {
                    rentalId
                    inventoryId
                    customerId
                }
            }
            """);

        var rentals = (java.util.List<Map<String, Object>>) data.get("rentFilm");
        assertThat(rentals).hasSize(1);
        var rental = rentals.get(0);
        assertThat(rental).containsEntry("inventoryId", 2);
        assertThat(rental).containsEntry("customerId", 3);
        rentalId = (Integer) rental.get("rentalId");
        assertThat(rentalId).isNotNull();

        // Independent read on the same DSLContext, outside the mutation's transaction:
        // the row is committed, not merely visible inside a still-open transaction.
        int countAfter = rentalCount(2, 3);
        assertThat(countAfter)
            .as("rentFilm committed exactly one rental row")
            .isEqualTo(countBefore + 1);
        assertThat(dsl.fetchExists(org.jooq.impl.DSL.table("rental"),
                org.jooq.impl.DSL.field("rental_id").eq(rentalId)))
            .as("the committed row is independently readable by its returned key")
            .isTrue();
    }

    @Test
    void rentFilm_failingRoutineRollsBackAndSurfacesError() {
        // An SQL error from the routine (an FK violation: inventory 999999 does not exist)
        // rolls the transaction back at the transactionResult boundary and surfaces on the
        // mutation field through the same channel as DML errors; no row is committed.
        int countBefore = rentalCount(999999, 3);

        graphql.ExecutionResult result = executeRaw(
            "mutation { rentFilm(inventoryId: 999999, customerId: 3) { rentalId } }");

        // No payload carrier to route into, so the database error is redacted to a reference: the
        // client sees the correlation id and nothing of the constraint that fired.
        assertThat(result.getErrors())
            .as("a failing routine call surfaces one redacted error on the mutation field")
            .singleElement()
            .satisfies(error -> {
                assertThat(error.getMessage())
                    .matches("An error occurred\\. Reference: [0-9a-f-]{36}\\.");
                assertThat(error.getPath()).containsExactly("rentFilm");
            });
        int countAfter = rentalCount(999999, 3);
        assertThat(countAfter)
            .as("the failed routine write committed nothing")
            .isEqualTo(countBefore);
    }

    // ===== Routine payload carrier: the hop-less @routine write with a typed errors channel =====
    //
    // rentFilmPayload classifies as MutationRoutineWriteRecordField: the same rent_film write as
    // rentFilm above, returning a payload carrier instead of the chained @table. The fetcher owns
    // step 1 alone (the routine call plus the key capture inside transactionResult); the payload's
    // `rental` data field runs the post-commit re-read, and the errors field reads the typed
    // Outcome the fetcher returns, exactly as on createFilmWithErrors' DML pillar.

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmPayload_happyPath_dataFieldReReadsCommittedRow() {
        // Outcome: the routine succeeded and the row is visible. The data field's post-commit
        // SELECT projects the committed rental; errors stays null (the Outcome is a Success).
        int countBefore = rentalCount(2, 3);
        Integer rentalId = null;
        var rawResult = executeRaw("""
            mutation {
                rentFilmPayload(inventoryId: 2, customerId: 3) {
                    rental { rentalId inventoryId customerId }
                    errors { __typename }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("rentFilmPayload", as(MAP));
        payload.containsEntry("errors", null);
        var rental = (Map<String, Object>) ((Map<String, Object>) data.get("rentFilmPayload")).get("rental");
        assertThat(rental).containsEntry("inventoryId", 2).containsEntry("customerId", 3);
        rentalId = (Integer) rental.get("rentalId");
        assertThat(rentalId).isNotNull();

        // Committed, not merely visible inside a still-open transaction.
        assertThat(rentalCount(2, 3))
            .as("rentFilmPayload committed exactly one rental row")
            .isEqualTo(countBefore + 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmPayloadNested_dotPathArgMappingReachesTheRoutine() {
        // The same write with its arguments inside a wrapper input and argMapping walking into
        // it. Proves the dot-path descent end to end: the emitted helper reads each value out of
        // the input map, the routine commits, and the post-commit re-read observes the row the
        // nested bindings produced. A descent that walked wrongly would bind null and the write
        // would fail on the NOT NULL columns rather than return a rental.
        int countBefore = rentalCount(2, 3);
        Integer rentalId = null;
        var rawResult = executeRaw("""
            mutation {
                rentFilmPayloadNested(input: { inventoryId: 2, customerId: 3 }) {
                    rental { rentalId inventoryId customerId }
                    errors { __typename }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("rentFilmPayloadNested", as(MAP));
        payload.containsEntry("errors", null);
        var rental = (Map<String, Object>) ((Map<String, Object>) data.get("rentFilmPayloadNested")).get("rental");
        assertThat(rental).containsEntry("inventoryId", 2).containsEntry("customerId", 3);
        rentalId = (Integer) rental.get("rentalId");
        assertThat(rentalId).isNotNull();

        assertThat(rentalCount(2, 3))
            .as("rentFilmPayloadNested committed exactly one rental row")
            .isEqualTo(countBefore + 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmPayloadProjected_nodeIdArgMappingReachesTheRoutineAsAKey() {
        // The key-column projection, end to end. customerId arrives as a Customer node id and
        // argMapping opens it with customer_id, so the fetcher decodes the id into a CustomerRecord
        // and hands p_customer_id the integer key. Before the projection existed this binding had two
        // possible fates and neither was this one: an Int-typed parameter rejected the ID at
        // classification, and a text-typed one shipped the base64 string to the database in silence.
        //
        // The assertion that the decode actually happened is the committed row: rental.customer_id
        // must be 3, the key the node id encodes. A binding that passed the wire form through would
        // fail the insert on the integer column rather than write the wrong number, so a green
        // round trip here is the decode working and not merely the call arriving.
        int countBefore = rentalCount(2, 3);
        Integer rentalId = null;
        var rawResult = executeRaw("""
            mutation {
                rentFilmPayloadProjected(input: { inventoryId: 2, customerId: "%s" }) {
                    rental { rentalId inventoryId customerId }
                    errors { __typename }
                }
            }
            """.formatted(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 3)));
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("rentFilmPayloadProjected", as(MAP));
        payload.containsEntry("errors", null);
        var rental = (Map<String, Object>) ((Map<String, Object>) data.get("rentFilmPayloadProjected")).get("rental");
        assertThat(rental)
            .as("the projected key reached the database as a key, not as the base64 node id")
            .containsEntry("inventoryId", 2)
            .containsEntry("customerId", 3);
        rentalId = (Integer) rental.get("rentalId");
        assertThat(rentalId).isNotNull();

        assertThat(rentalCount(2, 3))
            .as("rentFilmPayloadProjected committed exactly one rental row")
            .isEqualTo(countBefore + 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmPayloadArgumentNodeId_anArgumentsKeyColumnReachesTheRoutine() {
        // The same projection with the node id at the field's own argument, so the binding opens the
        // id with no descent before it.
        //
        // A pass here is the decode and not merely the call arriving: p_customer_id is an integer
        // parameter, so a base64 string reaching it fails the call rather than writing a wrong number.
        int countBefore = rentalCount(2, 3);
        Integer rentalId = null;
        var rawResult = executeRaw("""
            mutation {
                rentFilmPayloadArgumentNodeId(inventoryId: 2, customerId: "%s") {
                    rental { rentalId inventoryId customerId }
                    errors { __typename }
                }
            }
            """.formatted(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 3)));
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        assertThat(data).extractingByKey("rentFilmPayloadArgumentNodeId", as(MAP))
            .containsEntry("errors", null);
        var rental = (Map<String, Object>) ((Map<String, Object>) data.get("rentFilmPayloadArgumentNodeId")).get("rental");
        assertThat(rental)
            .as("the projected key reached the database, not the base64 node id")
            .containsEntry("inventoryId", 2)
            .containsEntry("customerId", 3);
        rentalId = (Integer) rental.get("rentalId");
        assertThat(rentalId).isNotNull();

        assertThat(rentalCount(2, 3))
            .as("rentFilmPayloadArgumentNodeId committed exactly one rental row")
            .isEqualTo(countBefore + 1);
    }

    @Test
    void rentFilmPayloadProjected_badNodeIdIsARequestErrorAndCommitsNothing() {
        // The behavioral half of "the decode precedes the write transaction". The routine write's
        // frame routes what its body throws through the payload's errors field where a mapping claims
        // it (rentFilmPayload_failingRoutine below); a bad node id must not arrive there, because it
        // is a client error about an argument rather than a failure of the write. Decoded before the
        // write's transaction opens and claimed by no mapping, it surfaces as a request-level error,
        // the data field renders null, and nothing is committed. Both bad shapes take that path: a
        // string that is not a node id at all, and a well-formed id encoding another type.
        int countBefore = rentalCount(2, 3);
        for (String customerId : new String[] {
                "not-a-node-id",
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3)}) {
            graphql.ExecutionResult result = executeRaw("""
                mutation {
                    rentFilmPayloadProjected(input: { inventoryId: 2, customerId: "%s" }) {
                        rental { rentalId }
                        errors { __typename }
                    }
                }
                """.formatted(customerId));
            assertThat(result.getErrors())
                .as("a bad node id is a request error, not a write routed through the error channel")
                .isNotEmpty();
            Map<String, Object> data = result.getData();
            assertThat(data == null ? null : data.get("rentFilmPayloadProjected"))
                .as("the payload renders null; its errors field never sees the decode")
                .isNull();
        }
        assertThat(rentalCount(2, 3))
            .as("nothing was committed")
            .isEqualTo(countBefore);
    }

    @Test
    void rentFilmWhenStocked_aWriteReturningNoRowAnswersAPayloadWithNoRentalAndNullErrors() {
        // The routine writes nothing for an inventory id the inventory does not hold and returns no
        // row: the field succeeds, the payload holds no rental, and its nullable errors field is null.
        var result = executeRaw("""
            mutation {
                rentFilmWhenStocked(inventoryId: 999999, customerId: 3) {
                    rental { rentalId }
                    errors { __typename }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("rentFilmWhenStocked", as(MAP));
        payload.containsEntry("rental", null);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmPayload_failingRoutine_routesThroughErrorChannel() {
        // Outcome (a): the routine raised (FK violation: inventory 999999 does not exist). The
        // catch arm returns Outcome.ErrorList, so graphql-java traverses into the errors field;
        // the data field renders null on the error arm, and the typed error surfaces inside
        // data, not as a top-level field error. Nothing is committed.
        int countBefore = rentalCount(999999, 3);
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                rentFilmPayload(inventoryId: 999999, customerId: 3) {
                    rental { rentalId }
                    errors {
                        __typename
                        ... on RentFilmConstraintViolation { path message }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("rentFilmPayload", as(MAP));
        payload.containsEntry("rental", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "RentFilmConstraintViolation");
        only.extractingByKey("path", as(LIST))
            .containsExactly("rentFilmPayload");
        only.extractingByKey("message", as(STRING))
            .containsIgnoringCase("foreign key");
        assertThat(rentalCount(999999, 3))
            .as("the failed routine write committed nothing")
            .isEqualTo(countBefore);
    }

    // ===== Routine write shapes beyond the one-hop list chain and the single carrier =====
    //
    // Every rental these write is deleted afterwards. A test's own are the rows above the highest id
    // seen before it wrote, to one of the customers this class rents to: another class commits
    // rentals beside this one, to a customer of its own.

    /** The customers this class's routine writes rent to. */
    private static final List<Integer> RENTING_CUSTOMERS = List.of(2, 3, 4);

    private int maxRentalId() {
        Integer max = dsl.select(org.jooq.impl.DSL.max(org.jooq.impl.DSL.field("rental_id", Integer.class)))
            .from(org.jooq.impl.DSL.table("rental"))
            .fetchOne(0, Integer.class);
        return max == null ? 0 : max;
    }

    /** The (inventory_id, customer_id) of every rental written after {@code afterId}, by id. */
    private List<List<Integer>> rentalsAfter(int afterId) {
        return dsl.select(org.jooq.impl.DSL.field("inventory_id", Integer.class),
                org.jooq.impl.DSL.field("customer_id", Integer.class))
            .from(org.jooq.impl.DSL.table("rental"))
            .where(org.jooq.impl.DSL.field("rental_id", Integer.class).gt(afterId))
            .and(org.jooq.impl.DSL.field("customer_id", Integer.class).in(RENTING_CUSTOMERS))
            .orderBy(org.jooq.impl.DSL.field("rental_id"))
            .fetch(r -> List.of(r.value1(), r.value2()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmCustomer_aTwoHopChainReReadsTheRowAtItsTerminus() {
        // The re-read departs from the rental the routine wrote and follows rental -> customer, so
        // the answer is the renting customer, not the rental. Customer 3 is Linda.
        int before = maxRentalId();
        var result = executeRaw("""
            mutation { rentFilmCustomer(inventoryId: 2, customerId: 3) { customerId firstName } }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var customers = (List<Map<String, Object>>) ((Map<String, Object>) result.getData())
            .get("rentFilmCustomer");
        assertThat(customers)
            .extracting(c -> c.get("customerId"), c -> c.get("firstName"))
            .containsExactly(tuple(3, "Linda"));
        assertThat(rentalsAfter(before))
            .as("the write committed one rental, of inventory 2 to customer 3")
            .containsExactly(List.of(2, 3));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmActiveCustomer_aTailHopFilterNarrowsTheReReadAndNotTheWrite() {
        // customerIsActive filters the rental -> customer hop. Customer 3 is active and is read
        // back; customer 4 is inactive, so the re-read finds nothing, yet both rentals commit.
        int before = maxRentalId();
        var active = executeRaw("""
            mutation { rentFilmActiveCustomer(inventoryId: 2, customerId: 3) { customerId } }
            """);
        var inactive = executeRaw("""
            mutation { rentFilmActiveCustomer(inventoryId: 2, customerId: 4) { customerId } }
            """);
        assertThat(active.getErrors()).as("top-level errors: %s", active.getErrors()).isEmpty();
        assertThat(inactive.getErrors()).as("top-level errors: %s", inactive.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) active.getData())
                .get("rentFilmActiveCustomer"))
            .as("an active customer passes the filter")
            .extracting(c -> c.get("customerId"))
            .containsExactly(3);
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) inactive.getData())
                .get("rentFilmActiveCustomer"))
            .as("an inactive customer is filtered out of the re-read")
            .isEmpty();
        assertThat(rentalsAfter(before))
            .as("the filter reads after the commit, so both writes landed")
            .containsExactly(List.of(2, 3), List.of(2, 4));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmSingle_aSingleValuedChainReturnsTheOneRowItWrote() {
        int before = maxRentalId();
        var result = executeRaw("""
            mutation { rentFilmSingle(inventoryId: 2, customerId: 3) { rentalId inventoryId customerId } }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var rental = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rentFilmSingle");
        assertThat(rental)
            .as("one object, not a list")
            .containsEntry("inventoryId", 2)
            .containsEntry("customerId", 3);
        assertThat(rental.get("rentalId"))
            .as("the row returned is the row the routine wrote")
            .isEqualTo(maxRentalId())
            .isNotEqualTo(before);
        assertThat(rentalsAfter(before)).containsExactly(List.of(2, 3));
    }

    @Test
    @SuppressWarnings("unchecked")
    void actorFilmsPayload_aQueryRoutinesPayloadReReadsTheFilmsItsRowsName_inTheirOrder() {
        // films_for_actor's rows name film ids; the payload's data field reads those films off film,
        // in a statement of its own, in the order the routine returned its rows.
        var expected = dsl.fetch("select film_id, title from films_for_actor(1, 1) with ordinality order by ordinality")
            .map(r -> List.<Object>of(r.get(0, Integer.class), r.get(1, String.class)));
        assertThat(expected).as("actor 1 has films in the seeded catalog").isNotEmpty();
        var result = executeRaw("{ actorFilmsPayload(actorId: 1, minLength: 1) { films { id title } } }");
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) ((Map<String, Object>)
            result.getData()).get("actorFilmsPayload")).get("films");
        assertThat(films).hasSize(expected.size());
        assertThat(films).extracting(f -> f.get("title"))
            .containsExactlyElementsOf(expected.stream().map(r -> r.get(1)).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharedFilmsPayload_aPayloadARoutineReadAndAServiceReturnLoadsEachOccurrenceOnItsOwn() {
        // One request reaching SharedFilmsPayload.films through both producers: under the routine the
        // films its rows name, in its order; under the service the films each object's accessor hands.
        var expected = dsl.fetch("select film_id from films_for_actor(1, 1) with ordinality order by ordinality")
            .map(r -> (Object) r.get(0, Integer.class));
        assertThat(expected).as("actor 1 has films in the seeded catalog").isNotEmpty();
        var result = executeRaw("""
            {
                routine: sharedFilmsPayloadOfActor(actorId: 1, minLength: 1) { films { filmId } }
                service: sharedFilmsPayloads { films { filmId } }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var data = (Map<String, Object>) result.getData();
        var routine = (List<Map<String, Object>>) ((Map<String, Object>) data.get("routine")).get("films");
        assertThat(routine).extracting(f -> f.get("filmId")).containsExactlyElementsOf(expected);
        var service = (List<Map<String, Object>>) data.get("service");
        assertThat(service).extracting(p -> ((List<Map<String, Object>>) p.get("films")).stream()
                .map(f -> f.get("filmId")).toList())
            .containsExactly(List.of(1, 2), List.of(3));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilms_aListCarrierReReadsEveryCapturedKeyInTheRoutinesOrder() {
        // rent_films writes one rental per inventory id, first then second. The payload's list data
        // field re-reads each captured key, in the order the routine returned them.
        int before = maxRentalId();
        var result = executeRaw("""
            mutation {
                rentFilms(firstInventoryId: 3, secondInventoryId: 1, customerId: 2) {
                    rentals { rentalId inventoryId customerId }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var rentals = (List<Map<String, Object>>) ((Map<String, Object>) ((Map<String, Object>)
            result.getData()).get("rentFilms")).get("rentals");
        assertThat(rentals)
            .extracting(r -> r.get("inventoryId"), r -> r.get("customerId"))
            .containsExactly(tuple(3, 2), tuple(1, 2));
        assertThat(rentals)
            .extracting(r -> r.get("rentalId"))
            .as("each returned row is one the routine wrote, none read twice")
            .doesNotHaveDuplicates()
            .allSatisfy(id -> assertThat((Integer) id).isGreaterThan(before));
        assertThat(rentalsAfter(before))
            .as("the one call committed both rentals")
            .containsExactly(List.of(3, 2), List.of(1, 2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmsReversed_aListChainAnswersTheRowsInTheOrderTheRoutineDeliversThem() {
        // rent_films_reversed writes one rental per inventory id, first then second, and delivers
        // them newest first. The field reads them back along its path in that order, so the second
        // inventory's rental, written last, answers first.
        int before = maxRentalId();
        var result = executeRaw("""
            mutation {
                rentFilmsReversed(firstInventoryId: 3, secondInventoryId: 1, customerId: 2) {
                    rentalId inventoryId customerId
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var rentals = (List<Map<String, Object>>) ((Map<String, Object>) result.getData())
            .get("rentFilmsReversed");
        assertThat(rentals)
            .extracting(r -> r.get("inventoryId"), r -> r.get("customerId"))
            .as("the routine's delivered order, the last written first")
            .containsExactly(tuple(1, 2), tuple(3, 2));
        assertThat(rentals)
            .extracting(r -> (Integer) r.get("rentalId"))
            .as("descending rental id, which is the order delivered and not the key's")
            .isSortedAccordingTo(java.util.Comparator.reverseOrder())
            .doesNotHaveDuplicates()
            .allSatisfy(id -> assertThat(id).isGreaterThan(before));
        assertThat(rentalsAfter(before))
            .as("the one call committed both rentals")
            .containsExactly(List.of(3, 2), List.of(1, 2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmsInOrder_aPluralWriteAnswersInTheOrderOfItsInput() {
        // rent_films_in_order writes one rental per inventory id and delivers them last position
        // first. The field states its order on the routine's position column, so the rentals answer
        // in the order the ids were given, 3, 1, 2, and not in the order delivered or by key.
        int before = maxRentalId();
        var result = executeRaw("""
            mutation {
                rentFilmsInOrder(inventoryIds: [3, 1, 2], customerId: 2) {
                    rentalId inventoryId customerId
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var rentals = (List<Map<String, Object>>) ((Map<String, Object>) result.getData())
            .get("rentFilmsInOrder");
        assertThat(rentals)
            .extracting(r -> r.get("inventoryId"), r -> r.get("customerId"))
            .as("one rental per inventory id, in the order of the input")
            .containsExactly(tuple(3, 2), tuple(1, 2), tuple(2, 2));
        assertThat(rentals)
            .extracting(r -> (Integer) r.get("rentalId"))
            .doesNotHaveDuplicates()
            .allSatisfy(id -> assertThat(id).isGreaterThan(before));
        assertThat(rentalsAfter(before))
            .as("the one call committed all three rentals")
            .containsExactlyInAnyOrder(List.of(3, 2), List.of(1, 2), List.of(2, 2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rentFilmCopy_anAuthoredAndAnInferredNodeIdEachReachTheirOwnParameter() {
        // filmId spells film_id past its node id; customerId stops on its node id and the build
        // infers customer_id. Film 3 and customer 2 are both valid keys of the other kind too, so
        // a decode aimed at the wrong leaf would rent film 2's copy to customer 3 rather than fail.
        // Film 3's one copy is inventory 3.
        int before = maxRentalId();
        var result = executeRaw("""
            mutation {
                rentFilmCopy(input: { filmId: "%s", customerId: "%s" }) { inventoryId customerId }
            }
            """.formatted(
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 2)));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("rentFilmCopy"))
            .extracting(r -> r.get("inventoryId"), r -> r.get("customerId"))
            .containsExactly(tuple(3, 2));
        assertThat(rentalsAfter(before))
            .as("the committed rental is film 3's copy, to customer 2")
            .containsExactly(List.of(3, 2));
    }

    // email's key is (mailbox_id, message_no). This class owns message_no 900-999 in mailboxes 5
    // and 9; each test seeds decoys sharing one key column with the row it writes.

    private void deletePostedEmails() {
        dsl.deleteFrom(org.jooq.impl.DSL.table("email"))
            .where(org.jooq.impl.DSL.field("mailbox_id", Integer.class).in(5, 9))
            .and(org.jooq.impl.DSL.field("message_no", Integer.class).between(900, 999))
            .execute();
    }

    private void seedEmail(int mailboxId, int messageNo, String subject) {
        dsl.insertInto(org.jooq.impl.DSL.table("email"),
                org.jooq.impl.DSL.field("mailbox_id"), org.jooq.impl.DSL.field("message_no"),
                org.jooq.impl.DSL.field("subject"))
            .values(mailboxId, messageNo, subject)
            .execute();
    }

    private String subjectOfEmail(int mailboxId, int messageNo) {
        return dsl.select(org.jooq.impl.DSL.field("subject", String.class))
            .from(org.jooq.impl.DSL.table("email"))
            .where(org.jooq.impl.DSL.field("mailbox_id", Integer.class).eq(mailboxId))
            .and(org.jooq.impl.DSL.field("message_no", Integer.class).eq(messageNo))
            .fetchOne(0, String.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void postEmail_aCompositeCapturedKeyReReadsExactlyTheRowItWrote() {
        // The routine writes (9, 901). The decoys share one key column each, so a re-read keyed on
        // either column alone returns a decoy beside it.
        deletePostedEmails();
        seedEmail(5, 901, "decoy-other-mailbox");
        seedEmail(9, 902, "decoy-same-mailbox");
        var result = executeRaw("""
            mutation { postEmail(mailboxId: 9, messageNo: 901, subject: "posted") { id messageNo subject } }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("postEmail"))
            .extracting(e -> e.get("id"), e -> e.get("messageNo"), e -> e.get("subject"))
            .containsExactly(tuple(
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Email", 9, 901), 901, "posted"));
        assertThat(subjectOfEmail(9, 901)).as("the write committed").isEqualTo("posted");
    }

    @Test
    @SuppressWarnings("unchecked")
    void postEmailPayload_aCarrierCapturesBothKeyColumnsForItsDataField() {
        deletePostedEmails();
        seedEmail(5, 903, "decoy-other-mailbox");
        seedEmail(9, 904, "decoy-same-mailbox");
        var result = executeRaw("""
            mutation {
                postEmailPayload(mailboxId: 9, messageNo: 903, subject: "posted") {
                    email { id messageNo subject }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        var email = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
            result.getData()).get("postEmailPayload")).get("email");
        assertThat(email)
            .containsEntry("id", no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Email", 9, 903))
            .containsEntry("messageNo", 903)
            .containsEntry("subject", "posted");
        assertThat(subjectOfEmail(9, 903)).as("the write committed").isEqualTo("posted");
    }

    @Test
    void assignFilmRecord_decodesNodeIdIntoJooqRecordMember() {
        // A @service input bean whose member is a jOOQ FilmRecord backed by
        // `ID! @nodeId(typeName: "Film")`. The fetcher decodes the wire id into a FilmRecord via
        // decodeFilmRecord (NodeIdEncoder.decodeValues + record.fromArray) instead of casting the
        // wire String to FilmRecord; the service reads the populated film_id back. Round-trips the
        // decode-and-materialize end-to-end against PostgreSQL.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        Map<String, Object> data = execute(
            "mutation { assignFilmRecord(in: {film: \"" + filmId3 + "\"}) }");
        assertThat(data).extractingByKey("assignFilmRecord").isEqualTo("film:3");
    }

    @Test
    void assignFilmRecord_wrongTypeNodeId_failsWithTheDecodeClientError() {
        // Runtime decode-mismatch: a NodeId whose embedded type id is not "Film" (here a
        // FilmActor id) fails the decodeColumns("Film", …) type check, so decodeFilmRecord throws
        // instead of materialising a wrong record. The throw is the generated client exception
        // every @nodeId site raises, so the client reads why rather than a redacted reference, and
        // the mutation returns no value.
        String wrongTypeId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        graphql.ExecutionResult result = executeRaw(
            "mutation { assignFilmRecord(in: {film: \"" + wrongTypeId + "\"}) }");
        assertThat(result.getErrors())
            .as("a wrong-type NodeId in a jOOQ-record member is an authored-input error, not a silent decode")
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"" + wrongTypeId + "\"")
                .contains("decodes to type \"FilmActor\", expected a Film id")
                .doesNotContain("Reference:"));
        Map<String, Object> data = result.getData();
        assertThat(data.get("assignFilmRecord"))
            .as("the mutation does not succeed with a wrong-type NodeId")
            .isNull();
    }

    @Test
    void assignFilmRecord_malformedNodeId_failsWithTheDecodeClientError() {
        graphql.ExecutionResult result = executeRaw(
            "mutation { assignFilmRecord(in: {film: \"not-a-node-id\"}) }");
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"not-a-node-id\"")
                .contains("not a valid Film id")
                .doesNotContain("Reference:"));
    }

    @Test
    void assignLanguagePair_eachFieldDecodesItsOwnType() {
        // Two @node types over `language`, one @nodeId input field naming each. Both members are
        // LanguageRecords, so the decode cannot be identified by the record class; each field
        // decodes through the helper of the type its own typeName names, and the two ids belong to
        // two different types and two different rows.
        String languageNode1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageNode", 1);
        String languageAlias2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageAlias", 2);
        Map<String, Object> data = execute(
            "mutation { assignLanguagePair(in: {language: \"" + languageNode1
            + "\", alias: \"" + languageAlias2 + "\"}) }");
        assertThat(data).extractingByKey("assignLanguagePair").isEqualTo("language:1,alias:2");
    }

    @Test
    void assignLanguagePair_nodeIdAtAliasField_refuses() {
        // The silent half of the shared-helper defect: with one helper checking every id against
        // "LanguageNode", a LanguageNode id handed to the `alias` field was accepted and the
        // mutation succeeded, so a schema mid-rename looked migrated while the mutation was not.
        // Each field checking its own type turns that into the refusal it always was, naming the
        // type the field expects.
        String languageNode1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageNode", 1);
        String languageNode2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageNode", 2);
        graphql.ExecutionResult result = executeRaw(
            "mutation { assignLanguagePair(in: {language: \"" + languageNode1
            + "\", alias: \"" + languageNode2 + "\"}) }");
        assertThat(result.getErrors())
            .as("a LanguageNode id at a field declared @nodeId(typeName: \"LanguageAlias\") is refused")
            .isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("Invalid node id \"" + languageNode2 + "\"")
            .contains("expected a LanguageAlias id");
        Map<String, Object> data = result.getData();
        assertThat(data.get("assignLanguagePair"))
            .as("and the mutation does not succeed")
            .isNull();
    }

    @Test
    void assignLanguagePair_aliasIdAtLanguageField_refuses() {
        // The mirror image, which the shared helper also refused but for the wrong reason: whichever
        // type won the dedup was the one every id was checked against, so this refusal was an
        // accident of iteration order. It survives now because the `language` field checks
        // LanguageNode on its own account.
        String languageAlias1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageAlias", 1);
        String languageAlias2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("LanguageAlias", 2);
        graphql.ExecutionResult result = executeRaw(
            "mutation { assignLanguagePair(in: {language: \"" + languageAlias1
            + "\", alias: \"" + languageAlias2 + "\"}) }");
        assertThat(result.getErrors())
            .as("a LanguageAlias id at a field declared @nodeId(typeName: \"LanguageNode\") is refused")
            .isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("Invalid node id \"" + languageAlias1 + "\"")
            .contains("expected a LanguageNode id");
        Map<String, Object> data = result.getData();
        assertThat(data.get("assignLanguagePair")).isNull();
    }

    @Test
    void assignFilmActorRecord_decodesCompositeNodeIdIntoBothKeyColumns() {
        // Composite key: a @service input bean whose member is a composite-PK FilmActorRecord
        // backed by `ID! @nodeId(typeName: "FilmActor")`. decodeFilmActorRecord materialises both
        // key columns (actor_id, film_id) in one fromArray call; the service reads both back.
        // Proves fromArray fills every key column positionally, round-tripping against PostgreSQL.
        String filmActorId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        Map<String, Object> data = execute(
            "mutation { assignFilmActorRecord(in: {filmActor: \"" + filmActorId + "\"}) }");
        assertThat(data).extractingByKey("assignFilmActorRecord").isEqualTo("filmActor:1:2");
    }

    @Test
    void assignFilmRecordList_decodesListOfNodeIdsIntoListOfRecords() {
        // List member: a @service input bean whose member is List<FilmRecord> backed by
        // `[ID!] @nodeId(typeName: "Film")`. decodeFilmRecordList materialises one FilmRecord per
        // wire id; the service reads each film_id back. Round-trips against PostgreSQL.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        String filmId5 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 5);
        Map<String, Object> data = execute(
            "mutation { assignFilmRecordList(in: {films: [\"" + filmId3 + "\", \"" + filmId5 + "\"]}) }");
        assertThat(data).extractingByKey("assignFilmRecordList").isEqualTo("films:3,5");
    }

    @Test
    void assignFilmActorRecordList_decodesListOfCompositeNodeIds() {
        // Both-dimensions corner: a List<FilmActorRecord> member backed by
        // `[ID!] @nodeId(typeName: "FilmActor")`. decodeFilmActorRecordList wraps the composite-key
        // per-element decode; the service reads each element's (actor_id, film_id) back.
        String fa12 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        String fa24 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 2, 4);
        Map<String, Object> data = execute(
            "mutation { assignFilmActorRecordList(in: {filmActors: [\"" + fa12 + "\", \"" + fa24 + "\"]}) }");
        assertThat(data).extractingByKey("assignFilmActorRecordList").isEqualTo("filmActors:1:2,2:4");
    }

    @Test
    void filmActorsByIds_decodesAListArgumentIntoAListOfRecords() {
        // A root @service argument `[ID!]! @nodeId(typeName: "FilmActor")` at a
        // List<FilmActorRecord> parameter: the list decode hands the service one composite-key
        // record per wire id, and the rows come back in id order.
        String fa12 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        String fa24 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 2, 4);
        Map<String, Object> data = execute(
            "{ filmActorsByIds(ids: [\"" + fa24 + "\", \"" + fa12 + "\"]) { actorId filmId } }");
        assertThat((List<Map<String, Object>>) data.get("filmActorsByIds"))
            .extracting(fa -> fa.get("actorId") + ":" + fa.get("filmId"))
            .containsExactly("2:4", "1:2");
    }

    @Test
    void filmsByNodeIdService_decodesAListArgumentIntoAListOfKeyTuples() {
        // The arity-one sibling: a List<Record1<Integer>> parameter takes one decoded key per wire id.
        String film1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String film2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        Map<String, Object> data = execute(
            "{ filmsByNodeIdService(ids: [\"" + film2 + "\", \"" + film1 + "\"]) { title } }");
        assertThat((List<Map<String, Object>>) data.get("filmsByNodeIdService"))
            .extracting(f -> f.get("title"))
            .containsExactly("ACADEMY DINOSAUR", "ACE GOLDFINGER");
    }

    @Test
    void filmsByProjectedIds_handsTheServiceEachIdsKeyColumn() {
        // argMapping "ids: ids.film_id": each wire id decodes into a FilmRecord and the service
        // takes its film_id, a List<Integer> in id order; a null id is a null element, matching no film.
        String film1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        String film2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 2);
        Map<String, Object> data = execute(
            "{ filmsByProjectedIds(ids: [\"" + film2 + "\", null, \"" + film1 + "\"]) { title } }");
        assertThat((List<Map<String, Object>>) data.get("filmsByProjectedIds"))
            .extracting(f -> f.get("title"))
            .containsExactly("ACE GOLDFINGER", "ACADEMY DINOSAUR");
    }

    @Test
    void filmsByIdSet_aListArgumentIsCopiedIntoTheSetTheServiceTakesInTheListsOrder() {
        // The service takes a Set<Integer>; graphql-java hands the argument over as a List, which the
        // fill copies into a LinkedHashSet, so the repeated 2 collapses and the order holds.
        Map<String, Object> data = execute("{ filmsByIdSet(ids: [2, 1, 2]) { title } }");
        assertThat((List<Map<String, Object>>) data.get("filmsByIdSet"))
            .extracting(f -> f.get("title"))
            .containsExactly("ACE GOLDFINGER", "ACADEMY DINOSAUR");
    }

    @Test
    void filmsByIdsAsIterable_anIterableThatIsNoCollectionIsLiftedInItsOrder() {
        // The service hands back an Iterable that is no collection; the body copies it into a list
        // once and lifts the films onto their rows in the order it iterates them.
        Map<String, Object> data = execute("{ filmsByIdsAsIterable(ids: [2, 1]) { title } }");
        assertThat((List<Map<String, Object>>) data.get("filmsByIdsAsIterable"))
            .extracting(f -> f.get("title"))
            .containsExactly("ACE GOLDFINGER", "ACADEMY DINOSAUR");
    }

    @Test
    void copiesAtStores_handsEachFilmTheSecondKeyColumnOfEachCompositeId() {
        // argMapping "storeIds: units.store_id": store_id is the second of InventoryUnit's
        // (inventory_id, store_id) key, so each id hands the child service the store it names. The
        // three copies in the seed data are films 1 to 3, all at store 1.
        String atStore1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("InventoryUnit", 1, 1);
        String atStore2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("InventoryUnit", 1, 2);
        Map<String, Object> store1 = execute(
            "{ films { filmId copiesAtStores(units: [\"" + atStore1 + "\", null]) } }");
        assertThat((List<Map<String, Object>>) store1.get("films"))
            .filteredOn(f -> ((Integer) f.get("filmId")) <= 4)
            .extracting(f -> f.get("filmId") + ":" + f.get("copiesAtStores"))
            .containsExactlyInAnyOrder("1:1", "2:1", "3:1", "4:0");
        Map<String, Object> store2 = execute(
            "{ films { filmId copiesAtStores(units: [\"" + atStore2 + "\"]) } }");
        assertThat((List<Map<String, Object>>) store2.get("films"))
            .extracting(f -> f.get("copiesAtStores"))
            .containsOnly(0);
    }

    // ===== A polymorphic @nodeId at a @service slot (record-supertype destination) =====

    @Test
    void assignOccupantRecord_decodesACustomerIdIntoACustomerRecord() {
        // The reported shape: one input field takes the id of any member of AddressOccupant, the
        // Java member is UpdatableRecord<?>, and the service dispatches on the record's runtime
        // class. Reporting the class back is the assertion that matters: a decode that delivered the
        // key alone would leave the service unable to say which member it was, which is the
        // hand-rolled peekTypeId this shape removes.
        String customerId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 4);
        Map<String, Object> data = execute(
            "mutation { assignOccupantRecord(in: {occupant: \"" + customerId + "\"}) }");
        assertThat(data).extractingByKey("assignOccupantRecord").isEqualTo("occupant:Customer:4");
    }

    @Test
    void assignOccupantRecord_decodesAStaffIdIntoAStaffRecord() {
        // The other member through the same slot and the same helper, which is what says the
        // dispatch is on the wire id's own prefix rather than on anything settled at build time.
        String staffId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Staff", 1);
        Map<String, Object> data = execute(
            "mutation { assignOccupantRecord(in: {occupant: \"" + staffId + "\"}) }");
        assertThat(data).extractingByKey("assignOccupantRecord").isEqualTo("occupant:Staff:1");
    }

    @Test
    void assignOccupantRecord_refusesAnIdOfATypeOutsideTheUnion() {
        // A well-formed id of a type the union does not hold: the request fails naming every
        // candidate, before the service runs. The same wording the read side gives the same fault,
        // which is the parity this fixture pins rather than asserting in prose.
        String filmId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 42);
        var result = executeRaw(
            "mutation { assignOccupantRecord(in: {occupant: \"" + filmId + "\"}) }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("decodes to type \"Film\"")
            .contains("expected an id of one of: Customer, Staff");
        Map<String, Object> data = result.getData();
        assertThat(data.get("assignOccupantRecord"))
            .as("the mutation does not succeed with an id of a foreign type")
            .isNull();
    }

    @Test
    void assignOccupantRecord_refusesAMalformedId() {
        // Not base64, or no colon after the prefix: the peek answers null and the message reads as
        // malformed rather than as a wrong type, exactly as the single-type decode classifies it.
        var result = executeRaw(
            "mutation { assignOccupantRecord(in: {occupant: \"not-a-node-id\"}) }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("not a valid id, expected an id of one of: Customer, Staff");
    }

    @Test
    void assignOccupantRecord_refusesARightPrefixIdOfTheWrongArity() {
        // A Customer-prefixed id carrying two key values where the key is one column. The
        // per-candidate helper stands aside rather than raising its own arity error, so the id falls
        // through to the dispatch's own message and is classified as malformed, which is what the
        // read side calls it too.
        String wrongArity = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 4, 9);
        var result = executeRaw(
            "mutation { assignOccupantRecord(in: {occupant: \"" + wrongArity + "\"}) }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .contains("not a valid id, expected an id of one of: Customer, Staff");
    }

    @Test
    void assignOccupantRecordList_decodesEachElementOnItsOwnPrefix() {
        // One request carrying ids of both members: the list helper delegates to the container
        // helper per element, so each element resolves its own record class.
        String customerId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 4);
        String staffId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Staff", 2);
        Map<String, Object> data = execute(
            "mutation { assignOccupantRecordList(in: {occupants: [\"" + customerId + "\", \""
                + staffId + "\"]}) }");
        assertThat(data).extractingByKey("assignOccupantRecordList")
            .isEqualTo("occupants:Customer:4,Staff:2");
    }

    @Test
    void assignOccupantByArgument_decodesAtAProducerParameterToo() {
        // The producer-parameter twin: no bean, the parameter named for the argument takes the
        // decoded record. The two slot kinds reach one helper, which is what makes the rule one rule.
        String staffId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Staff", 1);
        Map<String, Object> data = execute(
            "mutation { assignOccupantByArgument(occupant: \"" + staffId + "\") }");
        assertThat(data).extractingByKey("assignOccupantByArgument").isEqualTo("occupant:Staff:1");
    }

    // ===== A jOOQ TableRecord bound directly as a @service input param =====

    @Test
    void modifyFilmRecord_decodesNodeIdIdentityAndSetsColumnsOnRecordParam() {
        // Root singular: the @service param IS a jOOQ FilmRecord (not a bean member).
        // createFilmRecord decodes the `filmId` @nodeId into film_id (NodeIdEncoder.decodeValues +
        // fromArray) AND fromArray-loads the @field columns `title`/`release_year` from the wire Map.
        // The service reads all three back — the identity decode and the column SET land together.
        // Round-trips the column-axis + scalar-key construction end-to-end against PostgreSQL.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        Map<String, Object> data = execute(
            "mutation { modifyFilmRecord(in: {filmId: \"" + filmId3
            + "\", title: \"Reissued\", releaseYear: 2021}) }");
        assertThat(data).extractingByKey("modifyFilmRecord").isEqualTo("film:3:title=Reissued:year=2021");
    }

    @Test
    void modifyFilmRecord_wrongTypeNodeId_throwsDecodeMismatch() {
        // The lifted throw-on-mismatch: a NodeId whose embedded type id is not "Film" (here a
        // FilmActor id) fails the decodeValues("Film", …) type check inside createFilmRecord, so the
        // record's identity decode throws rather than materialising a wrong record. The mutation
        // returns no value.
        String wrongTypeId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        graphql.ExecutionResult result = executeRaw(
            "mutation { modifyFilmRecord(in: {filmId: \"" + wrongTypeId + "\", title: \"X\"}) }");
        assertThat(result.getErrors())
            .as("a wrong-type NodeId at a jOOQ-record param's identity is an authored-input error")
            .isNotEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data.get("modifyFilmRecord"))
            .as("the mutation does not succeed with a wrong-type NodeId")
            .isNull();
    }

    @Test
    void describeFilmRecords_twoShapesOfOneRecord_eachWritesOnlyItsOwnColumns() {
        // Two list inputs of different shapes build the same FilmRecord: the wide one writes
        // release_year when sent, the narrow one, which has no such field, never touches it.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        Map<String, Object> wide = execute(
            "mutation { describeFilmRecords(in: [{filmId: \"" + filmId3 + "\", title: \"A\", releaseYear: 2001}]) }");
        assertThat(wide).extractingByKey("describeFilmRecords")
            .isEqualTo("title[changed=true,val=A] year[changed=true,val=2001]");
        Map<String, Object> narrow = execute(
            "mutation { describeFilmRecordTitles(in: [{filmId: \"" + filmId3 + "\", title: \"A\"}]) }");
        assertThat(narrow).extractingByKey("describeFilmRecordTitles")
            .isEqualTo("title[changed=true,val=A] year[changed=false,val=null]");
    }

    @Test
    void modifyFilmRecords_listParam_constructsOneRecordPerElement() {
        // Root list (the consumer's motivating shape): a List<FilmRecord> @service param against
        // [ModifyFilmRecordInput!]!. createFilmRecordList maps the singular createFilmRecord over each
        // element — two distinct Film NodeIds decode to two constructed records, each carrying its set
        // title. Proves the one shared construction site serves both cardinalities.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        String filmId5 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 5);
        Map<String, Object> data = execute(
            "mutation { modifyFilmRecords(in: ["
            + "{filmId: \"" + filmId3 + "\", title: \"A\"}, "
            + "{filmId: \"" + filmId5 + "\", title: \"B\"}]) }");
        assertThat(data).extractingByKey("modifyFilmRecords").isEqualTo("films:3@A,5@B");
    }

    @Test
    void modifyFilmActorRecord_decodesCompositeIdentityIntoBothKeyColumns() {
        // Composite-key root: createFilmActorRecord materialises a composite-PK FilmActorRecord
        // (actor_id, film_id) in one fromArray call from a single FilmActor NodeId. The service reads
        // both key columns back.
        String filmActorId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", 1, 2);
        Map<String, Object> data = execute(
            "mutation { modifyFilmActorRecord(in: {id: \"" + filmActorId + "\"}) }");
        assertThat(data).extractingByKey("modifyFilmActorRecord").isEqualTo("filmActor:1:2");
    }

    @Test
    void modifyFilmActorRecord_wrongTypeNodeId_failsWithTheDecodeClientError() {
        // The jOOQ-record family decodes inline in createFilmActorRecord rather than through a
        // decode<Type>Record helper, and fails with the same client error.
        String filmId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        graphql.ExecutionResult result = executeRaw(
            "mutation { modifyFilmActorRecord(in: {id: \"" + filmId + "\"}) }");
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"" + filmId + "\"")
                .contains("decodes to type \"Film\", expected a FilmActor id")
                .doesNotContain("Reference:"));
    }

    @Test
    void modifyFilmActorRecord_malformedNodeId_failsWithTheDecodeClientError() {
        graphql.ExecutionResult result = executeRaw(
            "mutation { modifyFilmActorRecord(in: {id: \"not-a-node-id\"}) }");
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage())
                .contains("Invalid node id \"not-a-node-id\"")
                .contains("not a valid FilmActor id")
                .doesNotContain("Reference:"));
    }

    // ===== FK-reference @nodeId on a jOOQ-record @service param (cross-table) =====

    @Test
    void endorseFilm_fkReferenceLandsOnRenamedChildColumn() {
        // End-to-end: createFilmEndorsementRecord decodes the FK-reference `filmId` @nodeId
        // (typeName "Film") and — through the film_endorsement → film FK — loads it onto the renamed
        // child column endorsed_film (NOT a same-named film_id). The serial PK endorsement_id is never
        // in the input, so it stays unset (changed=false) and the service-owned INSERT lets the database
        // assign it. The service reads endorsed_film back from the persisted row: the decoded Film id (3)
        // landed on the FK child column.
        String filmId3 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 3);
        String note = "great-" + java.util.UUID.randomUUID();
        Map<String, Object> data = execute(
            "mutation { endorseFilm(in: {filmId: \"" + filmId3 + "\", note: \"" + note + "\"}) }");
        assertThat(data).extractingByKey("endorseFilm").isEqualTo("endorsed_film=3");
    }

    @Test
    void describeEndorsement_omittedKeys_leaveColumnsUnwritten() {
        // Null semantics: an omitted nullable FK reference and an omitted nullable plain column
        // are not loaded — changed=false — so they would be excluded from the INSERT/UPDATE. The only
        // tier that can observe changed=false exclusion.
        Map<String, Object> data = execute("mutation { describeEndorsement(in: {}) }");
        assertThat(data).extractingByKey("describeEndorsement")
            .isEqualTo("endorsedFilm[changed=false,val=null] note[changed=false,val=null]");
    }

    @Test
    void describeEndorsement_explicitNull_writesNull() {
        // Null semantics: an explicit null on the nullable FK reference and the nullable plain
        // column is present (changed=true) and loaded as NULL — distinct from omitted.
        Map<String, Object> data = execute(
            "mutation { describeEndorsement(in: {filmId: null, note: null}) }");
        assertThat(data).extractingByKey("describeEndorsement")
            .isEqualTo("endorsedFilm[changed=true,val=null] note[changed=true,val=null]");
    }

    @Test
    void describeEndorsement_setValues_decodeAndLoad() {
        // Null semantics: a present nullable FK reference decodes-and-loads onto the FK child
        // column (endorsed_film = the decoded Film id), and a present plain value loads — the most direct
        // pin of the generalization that nullable FK-reference decodes follow the same conditional-load
        // path as plain columns.
        String filmId5 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 5);
        Map<String, Object> data = execute(
            "mutation { describeEndorsement(in: {filmId: \"" + filmId5 + "\", note: \"set\"}) }");
        assertThat(data).extractingByKey("describeEndorsement")
            .isEqualTo("endorsedFilm[changed=true,val=5] note[changed=true,val=set]");
    }

    @Test
    void upsertAddress_omittedSameTableIdentity_serviceInsertAssignsPk() {
        // Nullable same-table identity, omitted: addressId @nodeId(typeName: "Address") resolves
        // to AddressRecord's own PK (address_id). Omitting it leaves address_id unset
        // (changed=false) rather than throwing on the null identity (skip-not-throw). The
        // @service owns the INSERT; the database assigns the serial PK, which jOOQ refreshes
        // back. The only tier that can observe the changed=false → unset PK → DB-assigned outcome.
        Map<String, Object> data = execute("mutation { upsertAddress(in: {}) }");
        assertThat(data).extractingByKey("upsertAddress").isEqualTo("omitted: pkAssignedByDb=true");
    }

    @Test
    void upsertAddress_setSameTableIdentity_decodeLandsOnPk() {
        // Nullable same-table identity, set: a present addressId decodes and
        // lands on the record's own PK address_id (the update path) — the same conditional-load path the
        // nullable FK reference and plain column take, here for the record's own identity.
        String addressId2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Address", 2);
        Map<String, Object> data = execute(
            "mutation { upsertAddress(in: {addressId: \"" + addressId2 + "\"}) }");
        assertThat(data).extractingByKey("upsertAddress").isEqualTo("set: pk=2");
    }

    // ===== Nested input-object fields flatten onto the param record's column axis =====

    @Test
    void customerUpsert_nestedLeafSet_landsOnColumn_omittedSiblingUntouched() {
        // Transparent unpack: details.firstName is present and set (lands on first_name, changed=true),
        // details.lastName is omitted within the same group (changed=false, untouched — the partial-update
        // contract). The nested identity.customerId decodes into customer_id. Proves a nested leaf binds
        // exactly as a top-level one would, with the value landing on the right column.
        String customerId1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        Map<String, Object> data = execute(
            "mutation { customerUpsert(in: {identity: {customerId: \"" + customerId1
            + "\"}, details: {firstName: \"Ada\"}}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=true,val=1] first[changed=true,val=Ada] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_explicitNullNestedLeaf_besideADecodedNodeId_writesNull() {
        // A nested explicit null alongside a PRESENT identity group is written as NULL
        // (changed=true): graphql-java retains the nested null (variables, used here, and inline
        // literals alike), and the identity group's key decode does not drop it.
        // customerUpsert_explicitNullNestedLeaf_noIdentityDecode_writesNull is the counterpart
        // without the decode.
        String customerId1 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 1);
        var details = new java.util.HashMap<String, Object>();
        details.put("firstName", null);
        var in = java.util.Map.<String, Object>of(
            "identity", java.util.Map.of("customerId", customerId1),
            "details", details);
        Map<String, Object> data = execute(
            "mutation($in: CustomerUpsertInput!) { customerUpsert(in: $in) }",
            java.util.Map.of("in", in));
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=true,val=1] first[changed=true,val=null] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_explicitNullNestedLeaf_noIdentityDecode_writesNull() {
        // Counterpart of customerUpsert_explicitNullNestedLeaf_besideADecodedNodeId_writesNull, with
        // no identity group and so no decode. graphql-java RETAINS a nested explicit-null (inline
        // literal and variables alike), so the leaf is written as NULL: changed=true, val=null.
        Map<String, Object> data = execute(
            "mutation { customerUpsert(in: {details: {firstName: null}}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=false,val=null] first[changed=true,val=null] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_explicitNullNestedLeaf_besideALaterPlainValue_writesNull() {
        // The null first and a plain value after it in declaration order, with no identity group and
        // so no decode. customer.first_name is NOT NULL, and the value loaded for last_name does not
        // clear its touched flag. RecordBuildEmitterTest holds the helper to that on a flat input;
        // this is the same rule read through a grouping, from the request to the service's record.
        Map<String, Object> data = execute(
            "mutation { customerUpsert(in: {details: {firstName: null, lastName: \"X\"}}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=false,val=null] first[changed=true,val=null] last[changed=true,val=X]");
    }

    @Test
    void customerUpsert_nullNestedGroup_leavesEveryColumnUnderItUntouched() {
        // A null nullable `details` group is treated identically to absent: every column under it
        // stays changed=false. The present identity group still decodes customer_id.
        String customerId2 = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Customer", 2);
        Map<String, Object> data = execute(
            "mutation { customerUpsert(in: {identity: {customerId: \"" + customerId2 + "\"}, details: null}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=true,val=2] first[changed=false,val=null] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_omittedNullableIdentityGroup_skipsNonNullIdentity_noThrow() {
        // Skip-not-throw: the @nodeId identity (customer_id) is non-null (ID!) but lives inside a
        // NULLABLE `identity` group. Omitting the group skips the identity entirely (changed=false) with NO
        // decode error raised — graphql-java never coerces the absent group, so its non-null field is never
        // required, and the generated helper's throw-on-mismatch lives in a descent block that is never entered.
        // The nested details leaf still binds.
        Map<String, Object> data = execute(
            "mutation { customerUpsert(in: {details: {firstName: \"Grace\"}}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=false,val=null] first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_emptyInput_everythingUntouched_noThrow() {
        // Both nullable groups omitted (in: {}): customer_id skipped (skip-not-throw), all columns
        // untouched. The most direct proof that an absent group descends into nothing and raises nothing.
        Map<String, Object> data = execute("mutation { customerUpsert(in: {}) }");
        assertThat(data).extractingByKey("customerUpsert")
            .isEqualTo("customerId[changed=false,val=null] first[changed=false,val=null] last[changed=false,val=null]");
    }

    @Test
    void customerUpsert_malformedIdInPresentIdentityGroup_throwsDecodeMismatch() {
        // Skip-not-throw is about an ABSENT group, not a free pass. When the identity group IS present,
        // a wrong-type NodeId (a Film id, not a Customer id) fails the decodeValues("Customer", …) type check
        // inside the entered descent block and throws. The mutation returns no value.
        String filmId = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        graphql.ExecutionResult result = executeRaw(
            "mutation { customerUpsert(in: {identity: {customerId: \"" + filmId + "\"}}) }");
        assertThat(result.getErrors())
            .as("a wrong-type NodeId in a present identity group is an authored-input error")
            .isNotEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data.get("customerUpsert"))
            .as("the mutation does not succeed with a wrong-type NodeId").isNull();
    }

    // ===== One write column reached through two names (@deprecated alias on a jOOQ-record param) =====
    // StaffAliasInput declares first_name twice: `firstName` live, `givenName` @deprecated. The
    // classifier merges the pair into one column binding with ordered read paths (live first), so the
    // helper emits ONE presence-guarded assignment that takes the first present path. Only the
    // execution tier can read the resolved value and the per-column changed flag back out.

    @Test
    void staffAlias_deprecatedNameOnly_writesTheColumn() {
        // The whole point of the pattern: a client still on the old name keeps working. `givenName` is
        // the only path present, so it wins by being the only present one.
        Map<String, Object> data = execute(
            "mutation { staffAliasUpsert(in: {givenName: \"Ada\"}) }");
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=true,val=Ada] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_liveNameOnly_writesTheColumn() {
        // A client migrated to the new name writes the same column through the live path.
        Map<String, Object> data = execute(
            "mutation { staffAliasUpsert(in: {firstName: \"Grace\"}) }");
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_bothNamesSent_liveWins() {
        // Both paths present: precedence decides, and it is live-first, NOT last-write-wins over the
        // wire order and not an agreement error about the two disagreeing. A client mid-migration
        // sending both gets the value it sent under the current name.
        Map<String, Object> data = execute(
            "mutation { staffAliasUpsert(in: {givenName: \"Ada\", firstName: \"Grace\"}) }");
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_bothNamesSent_liveWinsRegardlessOfWireOrder() {
        // The same input with the live name FIRST on the wire. Precedence is a property of the schema,
        // not of the order the client happened to serialise the fields in.
        Map<String, Object> data = execute(
            "mutation { staffAliasUpsert(in: {firstName: \"Grace\", givenName: \"Ada\"}) }");
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_deprecatedNameDeclaredFirst_liveStillWins() {
        // The deprecated name comes first in the input type: declaration order does not make it win.
        Map<String, Object> data = execute(
            "mutation { staffAliasDeclaredFirstUpsert(in: {givenName: \"Ada\", firstName: \"Grace\"}) }");
        assertThat(data).extractingByKey("staffAliasDeclaredFirstUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_twoDeprecatedNames_newestDeclaredWinsWhenTheLiveOneIsAbsent() {
        // Live first, then the deprecated names newest-declared first: forename, declared after
        // givenName, wins over it; and with the live name sent too, the live one wins over both.
        Map<String, Object> aliasesOnly = execute(
            "mutation { staffTwoAliasesUpsert(in: {givenName: \"Ada\", forename: \"Augusta\"}) }");
        assertThat(aliasesOnly).extractingByKey("staffTwoAliasesUpsert")
            .isEqualTo("first[changed=true,val=Augusta] last[changed=false,val=null]");
        Map<String, Object> all = execute(
            "mutation { staffTwoAliasesUpsert(in: {givenName: \"Ada\", forename: \"Augusta\", firstName: \"Grace\"}) }");
        assertThat(all).extractingByKey("staffTwoAliasesUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_onlyDeprecatedNames_laterDeclaredWins() {
        // With no live name at all, the later-declared deprecated name is the newest and wins.
        Map<String, Object> data = execute(
            "mutation { staffDeprecatedOnlyUpsert(in: {givenName: \"Ada\", forename: \"Augusta\"}) }");
        assertThat(data).extractingByKey("staffDeprecatedOnlyUpsert")
            .isEqualTo("first[changed=true,val=Augusta] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_deprecatedNameNestedInAGrouping_liveTopLevelNameWins() {
        // The pair is split across nesting: the live name at the top level, the deprecated one in a
        // grouping under it. Each writes alone, and with both sent the live one wins.
        Map<String, Object> nestedOnly = execute(
            "mutation { staffNestedAliasUpsert(in: {former: {givenName: \"Ada\"}}) }");
        assertThat(nestedOnly).extractingByKey("staffNestedAliasUpsert")
            .isEqualTo("first[changed=true,val=Ada] last[changed=false,val=null]");
        Map<String, Object> both = execute(
            "mutation { staffNestedAliasUpsert(in: {firstName: \"Grace\", former: {givenName: \"Ada\"}}) }");
        assertThat(both).extractingByKey("staffNestedAliasUpsert")
            .isEqualTo("first[changed=true,val=Grace] last[changed=false,val=null]");
    }

    @Test
    void staffAlias_neitherNameSent_columnUntouched() {
        // Neither path present: the column stays changed=false, so the @service's own INSERT/UPDATE
        // excludes it. The jOOQ changed-flag contract holds per COLUMN, not per alias: two aliases do
        // not make one omitted column look touched.
        Map<String, Object> data = execute(
            "mutation { staffAliasUpsert(in: {lastName: \"Lovelace\"}) }");
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=false,val=null] last[changed=true,val=Lovelace]");
    }

    @Test
    void staffAlias_explicitNullOnLiveName_writesNullNotTheAliasValue() {
        // Presence is containsKey, not non-null. The live name carries an explicit null and the
        // deprecated alias carries a value: the live path is still present, so it wins and the column is
        // written NULL. Falling through to the alias would silently resurrect a value the client
        // explicitly cleared.
        var in = new java.util.HashMap<String, Object>();
        in.put("firstName", null);
        in.put("givenName", "Ada");
        Map<String, Object> data = execute(
            "mutation($in: StaffAliasInput!) { staffAliasUpsert(in: $in) }",
            java.util.Map.of("in", in));
        assertThat(data).extractingByKey("staffAliasUpsert")
            .isEqualTo("first[changed=true,val=null] last[changed=false,val=null]");
    }

    // ===== missing-vs-null on single-row INSERT (an absent field's column is left out) =====

    @Test
    @SuppressWarnings("unchecked")
    void createFilm_omittedFieldUsesColumnDefault() {
        // An omitted field's column is left out of the INSERT, not bound to typed null (typed
        // null surfaces a NOT-NULL constraint violation here). Sakila's `rental_duration` is
        // `smallint NOT NULL DEFAULT 3`; omitting it from the input lets the DB default land.
        String marker = "R77-PHASE-B-OMIT-" + java.util.UUID.randomUUID();
        Map<String, Object> data = execute("""
            mutation {
                createFilm(in: { title: "%s", languageId: 1 }) {
                    filmId
                    rentalDuration
                }
            }
            """.formatted(marker));

        Map<String, Object> created = (Map<String, Object>) data.get("createFilm");
        assertThat(((Number) created.get("rentalDuration")).intValue()).isEqualTo(3);
    }

    @Test
    void createFilm_explicitNullRaisesError() {
        // Explicit null is preserved by Map.containsKey == true and binds typed
        // null via DSL.val(null, dataType). On `rental_duration` (NOT NULL no default) this
        // surfaces an IntegrityConstraintViolationException; the fetcher's try/catch routes
        // through ErrorRouter.redact (no error channel on createFilm), producing a single
        // redacted error and null data. Locks in the explicit-null branch of the
        // missing-vs-null semantics.
        String marker = "R77-PHASE-B-NULL-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilm(in: { title: "%s", languageId: 1, rentalDuration: null }) {
                    filmId
                }
            }
            """.formatted(marker));
        assertThat(result.getErrors()).isNotEmpty();
    }

    // ===== UPDATE emitter (DML mutation, TableBoundReturnType) =====

    @Test
    @SuppressWarnings("unchecked")
    void updateFilm_updatesRowAndReturnsProjectedFilm() {
        // UPDATE mutation with @table return: the write commits with a PK-only RETURNING
        // inside a transaction and the rows companion re-fetches the selected columns by that
        // key. Verifies the SET clause writes, the WHERE clause matches, and the re-fetched
        // row flows back through graphql-java for the selected columns.
        // Pre-inserts a marker row by jOOQ so the test does not depend on (or mutate) any
        // pre-existing Sakila row.
        String originalMarker = "R22-PHASE-4-FILM-" + java.util.UUID.randomUUID();
        String updatedMarker  = "R22-PHASE-4-FILM-UPDATED-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        Integer filmId = dsl.insertInto(filmTable)
            .set(org.jooq.impl.DSL.field("title"), originalMarker)
            .set(org.jooq.impl.DSL.field("language_id"), (short) 1)
            .returningResult(filmIdCol)
            .fetchOne()
            .value1();
        Map<String, Object> data = execute("""
            mutation {
                updateFilm(in: { filmId: %d, title: "%s" }) {
                    title
                    languageId
                }
            }
            """.formatted(filmId, updatedMarker));

        Map<String, Object> updated = (Map<String, Object>) data.get("updateFilm");
        assertThat(updated).containsEntry("title", updatedMarker);
        // languageId was not in the SET clause, so it carries through unchanged.
        assertThat(updated).containsEntry("languageId", 1);

        // Re-read by PK to confirm the SET clause actually wrote, not just that RETURNING
        // returned the projected shape.
        String dbTitle = dsl.select(org.jooq.impl.DSL.field("title", String.class))
            .from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).isEqualTo(updatedMarker);
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmReturnDerived_withNoTableOnInput_roundTrips() {
        // Field-relative UPDATE write target: FilmUpdateReturnDerivedInput carries no @table, so the
        // write target is derived from the Film return type. Proves an UPDATE round-trips end-to-end
        // with @table dropped from the input (the deprecated bridge is not needed).
        String originalMarker = "R97-UPDATE-RETURN-DERIVED-" + java.util.UUID.randomUUID();
        String updatedMarker  = "R97-UPDATE-RETURN-DERIVED-UPDATED-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        Integer filmId = dsl.insertInto(filmTable)
            .set(org.jooq.impl.DSL.field("title"), originalMarker)
            .set(org.jooq.impl.DSL.field("language_id"), (short) 1)
            .returningResult(filmIdCol)
            .fetchOne()
            .value1();
        Map<String, Object> data = execute("""
            mutation {
                updateFilmReturnDerived(in: { filmId: %d, title: "%s" }) {
                    title
                    languageId
                }
            }
            """.formatted(filmId, updatedMarker));

        Map<String, Object> updated = (Map<String, Object>) data.get("updateFilmReturnDerived");
        assertThat(updated).containsEntry("title", updatedMarker);
        assertThat(updated).containsEntry("languageId", 1);

        String dbTitle = dsl.select(org.jooq.impl.DSL.field("title", String.class))
            .from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).isEqualTo(updatedMarker);
    }

    // ===== UPSERT emitter (DML mutation, TableBoundReturnType) =====

    @Test
    @SuppressWarnings("unchecked")
    @org.junit.jupiter.api.Disabled("R144 retires UPSERT generation pending R145 (mutation-cardinality-safety-upsert); the upsertFilm fixture no longer exists.")
    void upsertFilm_updateBranch_writesAndReturnsProjectedFilm() {
        // UPSERT-on-existing-row: emitter runs `dsl.insertInto(film, ...).values(...)
        // .onConflict(film_id).doUpdate().set(title, ...).set(language_id, ...)
        // .returningResult($project).fetchOne(r -> r)`. The pre-inserted row triggers the
        // ON CONFLICT branch; verifies the SET clause writes and RETURNING projects.
        String originalMarker = "R22-PHASE-5-UPSERT-" + java.util.UUID.randomUUID();
        String upsertedMarker = "R22-PHASE-5-UPSERTED-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        Integer filmId = dsl.insertInto(filmTable)
            .set(org.jooq.impl.DSL.field("title"), originalMarker)
            .set(org.jooq.impl.DSL.field("language_id"), (short) 1)
            .returningResult(filmIdCol)
            .fetchOne()
            .value1();
        Map<String, Object> data = execute("""
            mutation {
                upsertFilm(in: { filmId: %d, title: "%s", languageId: 1 }) {
                    title
                    languageId
                }
            }
            """.formatted(filmId, upsertedMarker));

        Map<String, Object> upserted = (Map<String, Object>) data.get("upsertFilm");
        assertThat(upserted).containsEntry("title", upsertedMarker);
        assertThat(upserted).containsEntry("languageId", 1);

        String dbTitle = dsl.select(org.jooq.impl.DSL.field("title", String.class))
            .from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).isEqualTo(upsertedMarker);
    }

    @Test
    @SuppressWarnings("unchecked")
    @org.junit.jupiter.api.Disabled("R144 retires UPSERT generation pending R145.")
    void upsertFilm_insertBranch_writesAndReturnsProjectedFilm() {
        // UPSERT-on-novel-row: the supplied filmId does not exist, so the INSERT branch fires.
        // Pick an id well above the Sakila max (~1000) to avoid collisions with other tests.
        // We can't simply omit filmId because the schema marks it non-null; the INSERT branch
        // therefore exercises the user-supplied-PK shape, which is the canonical UPSERT case.
        int filmId = 999_001;
        String marker = "R22-PHASE-5-INSERT-BRANCH-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        // Pre-clean in case a prior failed run left the row behind.
        dsl.deleteFrom(filmTable).where(filmIdCol.eq(filmId)).execute();
        Map<String, Object> data = execute("""
            mutation {
                upsertFilm(in: { filmId: %d, title: "%s", languageId: 1 }) {
                    title
                    languageId
                }
            }
            """.formatted(filmId, marker));

        Map<String, Object> upserted = (Map<String, Object>) data.get("upsertFilm");
        assertThat(upserted).containsEntry("title", marker);
        assertThat(upserted).containsEntry("languageId", 1);

        String dbTitle = dsl.select(org.jooq.impl.DSL.field("title", String.class))
            .from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).isEqualTo(marker);
    }

    // ===== missing-vs-null on single-row UPDATE / UPSERT-update-branch =====

    @Test
    @SuppressWarnings("unchecked")
    void updateFilm_omittedFieldLeavesColumnAlone_explicitNullWritesNull() {
        // Dynamic SET: the runtime SET clause is built from `in.keySet()` so omitted fields
        // drop out of the UPDATE entirely (PATCH semantics; preserves the existing row's
        // value), while explicit-null fields bind typed null and write SQL NULL to the
        // column. A static SET writing typed null for every setFields() entry would silently
        // null out omitted columns.
        String originalTitle       = "R77-PHASE-C-FILM-" + java.util.UUID.randomUUID();
        String originalDescription = "R77-PHASE-C-DESC-" + java.util.UUID.randomUUID();
        String updatedTitle        = "R77-PHASE-C-FILM-UPDATED-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        var titleCol = org.jooq.impl.DSL.field("title", String.class);
        var descCol = org.jooq.impl.DSL.field("description", String.class);
        Integer filmId = dsl.insertInto(filmTable)
            .set(titleCol, originalTitle)
            .set(descCol, originalDescription)
            .set(org.jooq.impl.DSL.field("language_id"), (short) 1)
            .returningResult(filmIdCol)
            .fetchOne()
            .value1();
        // Step 1: omit `description`. Only `title` is in the SET clause; description
        // survives untouched.
        execute("""
            mutation {
                updateFilm(in: { filmId: %d, title: "%s" }) { filmId }
            }
            """.formatted(filmId, updatedTitle));
        String dbDesc = dsl.select(descCol).from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbDesc).as("omitted description preserved").isEqualTo(originalDescription);
        String dbTitle = dsl.select(titleCol).from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).as("present title written").isEqualTo(updatedTitle);

        // Step 2: explicit null on `description`. The key is present, the value is null;
        // typed null binds and the UPDATE writes SQL NULL to the column.
        execute("""
            mutation {
                updateFilm(in: { filmId: %d, title: "%s", description: null }) { filmId }
            }
            """.formatted(filmId, updatedTitle));
        String dbDesc2 = dsl.select(descCol).from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbDesc2).as("explicit-null description written as SQL NULL").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    @org.junit.jupiter.api.Disabled("R144 retires UPSERT generation pending R145.")
    void upsertFilm_omittedFieldOnUpdateBranchLeavesColumnAlone() {
        // UPSERT update-branch shares UPDATE's dynamic SET. When the conflict
        // branch fires, the SET map walks `in`'s present-key set with `DSL.excluded(col)` as
        // the value. An omitted column drops out of `DO UPDATE SET` entirely (PATCH semantics
        // on the update branch), so the existing row's value survives the upsert. Without
        // dynamic SET, a naive `c = EXCLUDED.c` for every setFields() column would resolve
        // EXCLUDED.c to the table default whenever the proposed INSERT row used DEFAULT,
        // overwriting the existing value with the default — silent data loss.
        //
        // Sakila's `rental_duration` is `smallint NOT NULL DEFAULT 3`. We pre-insert the row
        // with `rental_duration = 7`, then upsert *without* `rentalDuration` in the input.
        // The conflict fires; the dynamic SET map contains only the supplied keys (title,
        // languageId), so rental_duration drops out of DO UPDATE SET and stays at 7.
        String originalTitle = "R77-PHASE-C-UPSERT-" + java.util.UUID.randomUUID();
        String upsertedTitle = "R77-PHASE-C-UPSERTED-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        var rentalCol = org.jooq.impl.DSL.field("rental_duration", Integer.class);
        Integer filmId = dsl.insertInto(filmTable)
            .set(org.jooq.impl.DSL.field("title"), originalTitle)
            .set(org.jooq.impl.DSL.field("language_id"), (short) 1)
            .set(rentalCol, 7)
            .returningResult(filmIdCol)
            .fetchOne()
            .value1();
        execute("""
            mutation {
                upsertFilm(in: { filmId: %d, title: "%s", languageId: 1 }) { filmId }
            }
            """.formatted(filmId, upsertedTitle));
        Integer dbRental = dsl.select(rentalCol).from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbRental).as("omitted rentalDuration preserved on upsert update branch").isEqualTo(7);
        String dbTitle = dsl.select(org.jooq.impl.DSL.field("title", String.class))
            .from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbTitle).as("present title written on upsert update branch").isEqualTo(upsertedTitle);
    }

    @Test
    @SuppressWarnings("unchecked")
    @org.junit.jupiter.api.Disabled("R144 retires UPSERT generation pending R145.")
    void upsertFilm_omittedFieldOnInsertBranchUsesColumnDefault() {
        // When the upsert hits the INSERT branch (no conflict), an omitted field's column is
        // left out of the INSERT. Sakila's `rental_duration` is NOT NULL DEFAULT 3, so omitting
        // `rentalDuration` from the input lets the DB default land.
        int filmId = 999_002;
        String marker = "R77-PHASE-C-UPSERT-INSERT-BRANCH-" + java.util.UUID.randomUUID();
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        var rentalCol = org.jooq.impl.DSL.field("rental_duration", Integer.class);
        // Pre-clean in case a prior failed run left the row behind.
        dsl.deleteFrom(filmTable).where(filmIdCol.eq(filmId)).execute();
        execute("""
            mutation {
                upsertFilm(in: { filmId: %d, title: "%s", languageId: 1 }) { filmId }
            }
            """.formatted(filmId, marker));
        Integer dbRental = dsl.select(rentalCol).from(filmTable).where(filmIdCol.eq(filmId)).fetchOne().value1();
        assertThat(dbRental).as("omitted rentalDuration takes column default on upsert insert branch").isEqualTo(3);
    }

    // ===== UPSERT no-set-fields-present runtime check, single-row analogue =====

    @Test
    @org.junit.jupiter.api.Disabled("R144 retires UPSERT generation pending R145.")
    void upsertFilm_onlyLookupKeyFields_raisesError() {
        // Single-row analogue of upsertFilms_onlyLookupKeyFields_raisesError. FilmUpsertInput
        // has non-lookup setFields (title, languageId, rentalDuration), but the input map
        // carries only filmId — the dynamic doUpdate SET walk gates each setField on
        // in.containsKey(name) and produces an empty setsUpdate map; the no-set-fields-
        // present check throws before any SQL dispatch.
        int filmId = 999_701;
        var filmTable = org.jooq.impl.DSL.table("film");
        var filmIdCol = org.jooq.impl.DSL.field("film_id", Integer.class);
        dsl.deleteFrom(filmTable).where(filmIdCol.eq(filmId)).execute();
        graphql.ExecutionResult result = executeRaw(
            "mutation { upsertFilm(in: { filmId: " + filmId + " }) { filmId } }");
        assertThat(result.getErrors())
            .as("no-set-fields-present guard surfaces via the routed error envelope on UPSERT .doUpdate() mode")
            .isNotEmpty();
    }

    // ===== @error end-to-end =====
    //
    // The query-side @error fixture exists for visibility, not for exhaustive coverage of every
    // handler shape. Without an end-to-end driver the @error codepath in
    // GraphitronSchemaClassGenerator (per-@error-type path/message DataFetchers, the union's
    // TypeResolver) is invisible to compile-spec and execute-spec, which is what
    // let an ambiguous-overload + removed-DataFetchingEnvironment.getObject() bug ship to
    // production. The three tests below drive the full pipeline against the real graphql-java
    // engine: the per-fetcher catch arm into ErrorRouter.claim, the union's TypeResolver
    // re-running the members' dispatch mappings into the right @error type, and the synthesized path/message fetchers
    // populating the SDL's [String!]! / String! contract. The happy-path test pins the
    // outcome's data slot ('title' = null only on the error arm; populated on the success arm).
    //
    // The fixture intentionally uses two GENERIC handlers (over a DATABASE/VALIDATION mix): the
    // shipped bug fired on every @error type the loop emitted, regardless of handler kind, and
    // two GENERIC entries exercise the per-@error DataFetcher loop and the union TypeResolver's
    // multi-branch dispatch without dragging in jOOQ's SQLException semantics or the Jakarta
    // validation pre-step (which has its own dependency footprint).

    @Test
    @SuppressWarnings("unchecked")
    void filmLookup_invalidId_routesThroughInvalidIdErrorType() {
        // id < 0 throws FilmLookupInvalidIdException; ErrorRouter.claim matches on the
        // ErrorMappings.FILM_LOOKUP_PAYLOAD ExceptionMapping for that class, places the throwable
        // into the errors list, and constructs new FilmLookupPayload(null, errors). graphql-java
        // then walks the union via its TypeResolver and resolves to FilmLookupInvalid.
        Map<String, Object> data = execute("""
            {
                filmLookup(id: -7) {
                    title
                    errors {
                        __typename
                        ... on FilmLookupInvalid { path message attempted attemptedFilm }
                        ... on FilmLookupNotFound { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("filmLookup", as(MAP));
        // The catch arm constructs the payload with the title slot defaulted (defaultLiteralFor
        // String == "null"); the dispatch route never produces a non-null title.
        payload.containsEntry("title", null);
        var errors = payload.extractingByKey("errors", as(list(Map.class)));
        errors.hasSize(1);
        var only = errors.element(0, as(MAP));
        only.containsEntry("__typename", "FilmLookupInvalid");
        // The `attempted: Int @field(name: "attemptedId")` extra field reads the divergently
        // named getAttemptedId() accessor off the matched throwable through a remapped
        // PropertyDataFetcher, round-tripping the attempted id (-7) end-to-end.
        only.containsEntry("attempted", -7);
        // The @nodeId sibling reads the same accessor and publishes Film's node id instead of the
        // raw key. Only the runtime can say which reached the client: the classified leaf carries
        // an encode either way, and -7 would have been a legal ID on the wire. The pair also fixes
        // what the encode is of, the two fields being one value in two forms.
        only.containsEntry("attemptedFilm",
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", -7));
        // Synthesized path DataFetcher answers a Throwable source with the response path of the
        // field whose payload holds the error, so the [String!]! contract holds even though
        // Throwable has no getPath() accessor, and the client reads which field the error
        // belongs to rather than where it is reading.
        only.extractingByKey("path", as(LIST))
            .containsExactly("filmLookup");
        // FilmLookupInvalid's handler is the one in this union carrying description:, so the
        // message DataFetcher's dispatch-table walk matches the source and returns the authored
        // string instead of the exception's own "invalid id: -7". The `attempted` assertion above
        // is what makes this a message-only override: the extra field still reads the live
        // exception, so nothing wrapped or substituted the source object to deliver the message.
        only.containsEntry("message", "The film id could not be used for a lookup.");
    }

    private static final String RETRIED = """
        { title errors { message } retry { title errors { message } retry { title errors { message } } } }
        """;

    /** The errors of a lookup that holds the lookup it retried are its own at every depth. */
    @Test
    void retriedLookup_errorsAreEachObjectsOwnAtEveryDepth() {
        var attempts = execute("{ retriedLookup(id: 1) " + RETRIED + " retriedLookupReport(id: 1) { lookup "
            + RETRIED + " } }");
        var second = Map.of("title", "second attempt", "errors", List.of(Map.of("message", "second attempt refused")),
            "retry", Map.of("title", "first attempt", "errors", List.of(Map.of("message", "first attempt refused"))));
        assertThat(attempts).extractingByKey("retriedLookup", as(MAP))
            .containsEntry("title", "third attempt").containsEntry("retry", second)
            .containsEntry("errors", null);
        assertThat(attempts).extractingByKey("retriedLookupReport", as(MAP)).extractingByKey("lookup", as(MAP))
            .containsEntry("title", "third attempt").containsEntry("retry", second)
            .containsEntry("errors", List.of());
    }

    /** What the service throws is the returned lookup's errors, and no held lookup is there to have any. */
    @Test
    void retriedLookup_thrownErrorsAreTheReturnedLookups() {
        var thrown = execute("{ retriedLookup(id: -7) " + RETRIED + " }");
        assertThat(thrown).extractingByKey("retriedLookup", as(MAP))
            .containsEntry("title", null).containsEntry("retry", null)
            .containsEntry("errors", List.of(Map.of("message", "lookup refused for film -7")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookup_bothShapesSource_prefersAuthoredDescriptionOverGraphQLErrorMessage() {
        // FilmLookupClientFacingException is a Throwable and a graphql.GraphQLError at once, so
        // the emitted message() body can reach it through either its dispatch-table walk or its
        // GraphQLError arm, and the two return different strings. The walk runs first, so the
        // authored description: wins. This is the precedence decision the arm order encodes; with
        // the GraphQLError arm first the assertion below reads back the raw getMessage() instead.
        Map<String, Object> data = execute("""
            {
                filmLookup(id: 777) {
                    title
                    errors {
                        __typename
                        ... on FilmLookupClientFacing { path message }
                    }
                }
            }
            """);
        var only = assertThat(data).extractingByKey("filmLookup", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmLookupClientFacing");
        only.containsEntry("message", "The film lookup was refused.");
        // The source implements GraphQLError, but getPath() is null on this fixture, so `path`
        // answers the holder of the error like any Throwable source: the field whose payload
        // carries it.
        only.extractingByKey("path", as(LIST)).containsExactly("filmLookup");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookupValidated_validationChannel_dispatchesAndResolvesMessages() {
        // A channel carrying {handler: VALIDATION} beside a dispatch handler: every @error type on
        // the channel gets a message() body carrying the GraphQLError arm the validation path lands
        // on. The service binds no class, so nothing is validated and the dispatch sibling routes the
        // throw.
        Map<String, Object> data = execute("""
            {
                filmLookupValidated(id: -3) {
                    title
                    errors {
                        __typename
                        ... on FilmValidatedLookupMissing { path message }
                        ... on FilmLookupValidationFailed { path message }
                    }
                }
            }
            """);
        var only = assertThat(data).extractingByKey("filmLookupValidated", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmValidatedLookupMissing");
        // No description: on this handler, so message keeps reading the source's own message.
        only.containsEntry("message", "validated lookup found no film -3");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookupValidated_validationPreStepLetsTheHappyPathThrough() {
        // A VALIDATION channel whose field binds no class must not perturb the success return.
        Map<String, Object> data = execute("{ filmLookupValidated(id: 5) { title errors { __typename } } }");
        assertThat(data).extractingByKey("filmLookupValidated", as(MAP))
            .containsEntry("title", "THE VALIDATED FILM");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookupRefused_throwableThatIsAlsoAGraphQLError_resolvesToTheTypeDispatchChose() {
        // The union lists a {handler: VALIDATION} member ahead of the GENERIC member naming the
        // thrown class, which extends graphql.GraphqlErrorException. Dispatch claims the throw for
        // the GENERIC member, since VALIDATION mints no mapping; the type resolver runs every
        // member's mappings before the VALIDATION member's GraphQLError test, so it agrees.
        Map<String, Object> data = execute("""
            {
                filmLookupRefused(id: -3) {
                    title
                    errors {
                        __typename
                        ... on FilmRefusedLookupRefused { message }
                        ... on FilmRefusedLookupValidationFailed { message }
                    }
                }
            }
            """);
        var only = assertThat(data).extractingByKey("filmLookupRefused", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmRefusedLookupRefused");
        only.containsEntry("message", "The film lookup was refused");
    }

    @Test
    void oneTypeHandedOverAndHeld_answersTheErrorsOfEachPlace() {
        // The service at filmLookupRefused throws, and its errors are what it threw, described as the
        // handler claiming it says. The report at filmLookupReport holds a lookup with an error of its own,
        // which no handler claims: it answers its own message, and, being a GraphQLError, the member
        // listing VALIDATION.
        Map<String, Object> data = execute("""
            {
                filmLookupRefused(id: -3) { title errors { ...told } }
                filmLookupReport(id: 3) { lookup { title errors { ...told } } }
            }
            fragment told on FilmRefusedLookupError {
                __typename
                ... on FilmRefusedLookupRefused { message }
                ... on FilmRefusedLookupValidationFailed { message }
            }
            """);
        assertThat(data).extractingByKey("filmLookupRefused", as(MAP))
            .containsEntry("title", null)
            .containsEntry("errors", List.of(Map.of("__typename", "FilmRefusedLookupRefused",
                "message", "The film lookup was refused")));
        assertThat(data).extractingByKey("filmLookupReport", as(MAP)).extractingByKey("lookup", as(MAP))
            .containsEntry("title", "THE HELD FILM")
            .containsEntry("errors", List.of(Map.of("__typename", "FilmRefusedLookupValidationFailed",
                "message", "held refusal for film 3")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmDrafts_listInputUnderValidationChannel_runsTheService() {
        // A list of input objects on a @service field whose channel carries {handler: VALIDATION}.
        // The validation pre-step reads the argument as a list and validates each element; it once
        // read it as one input object, so every call failed with a ClassCastException before the
        // service ran.
        var rawResult = executeRaw("""
            mutation {
                countFilmDrafts(in: [{ title: "DRAFT ONE" }, { title: "DRAFT TWO" }]) {
                    count
                    errors { __typename }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmDrafts", as(MAP));
        payload.containsEntry("count", 2);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countDistinctFilmDrafts_aListOfInputObjectsIsBuiltIntoTheSetTheServiceTakes() {
        // The service takes a Set<FilmDraft>: the drafts are built as a list, validated, and copied
        // into a set, so the two equal drafts count once.
        var rawResult = executeRaw("""
            mutation {
                countDistinctFilmDrafts(in: [{ title: "ONE" }, { title: "TWO" }, { title: "ONE" }]) {
                    count
                    errors { __typename }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countDistinctFilmDrafts", as(MAP));
        payload.containsEntry("count", 2);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countNotedFilmDraft_anInputFieldTheBuiltClassHasNoMemberForReachesItsOwnParameter() {
        // The input is built into a FilmDraft, which has no member for the note, and the note is
        // handed to its own parameter: the service answers the note's length.
        var rawResult = executeRaw("""
            mutation {
                countNotedFilmDraft(in: { title: "ONE", note: "four" }) {
                    count
                    errors { __typename }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countNotedFilmDraft", as(MAP));
        payload.containsEntry("count", 4);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmDrafts_emptyList_runsTheServiceWithNoErrors() {
        // An empty list has no element to validate, so the pre-step finds nothing and the service runs.
        var rawResult = executeRaw("mutation { countFilmDrafts(in: []) { count errors { __typename } } }");
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmDrafts", as(MAP));
        payload.containsEntry("count", 0);
        payload.containsEntry("errors", null);
    }

    @Test
    void countFilmDrafts_failureInsideValidation_isHandledByTheFetchersCatchArm() {
        // The validation pre-step is the only reader of the GraphitronContext in this fetcher (the
        // service is static and takes no DSLContext), so an input carrying none fails inside the
        // pass and nowhere else. The pass runs inside the fetcher's try, so the throw reaches the
        // channel's catch arm and is redacted behind a correlation id; were it ahead of the try, it
        // would escape the fetcher and graphql-java would surface the raw exception message.
        ExecutionInput input = ExecutionInput.newExecutionInput()
            .query("mutation { countFilmDrafts(in: [{ title: \"DRAFT ONE\" }]) { count } }")
            .graphQLContext(b -> b.put(DSLContext.class, dsl))
            .dataLoaderRegistry(new org.dataloader.DataLoaderRegistry())
            .build();

        var result = graphql.execute(input);

        assertThat(result.getErrors()).singleElement().satisfies(error -> assertThat(error.getMessage())
            .as("the catch arm's redaction, not the raw exception")
            .startsWith("An error occurred. Reference: ")
            .doesNotContain("NullPointerException"));
        assertThat(result.<Map<String, Object>>getData()).extractingByKey("countFilmDrafts").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmDrafts_blankTitle_isAValidationErrorAndTheServiceIsNotCalled() {
        // FilmDraft declares @NotBlank on title; the VALIDATION handler checks each FilmDraft the
        // service would receive, so the blank second draft is a typed error under its SDL path and
        // the service does not run (count is only ever set by the service).
        var rawResult = executeRaw("""
            mutation {
                countFilmDrafts(in: [{ title: "DRAFT ONE" }, { title: "" }]) {
                    count
                    errors {
                        __typename
                        ... on FilmWriteInvalid { path message }
                    }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmDrafts", as(MAP));
        payload.containsEntry("count", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP));
        only.containsEntry("__typename", "FilmWriteInvalid");
        only.containsEntry("path", List.of("countFilmDrafts", "in", "1", "title"));
        only.containsEntry("message", constraintMessage(
            no.sikt.graphitron.rewrite.test.services.FilmDraft.class, "title", ""));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmBundleDraft_violationPaths_nameTheSdlInputFields() {
        // FilmBundleDraft binds capacity out of the grouping input `limits`, a List<@Valid FilmDraft>
        // as `films`, and carries a class-level constraint. Each violation's path names what the
        // client sent: the grouping field kept, the element index present, and the class-level one
        // ending at the argument.
        var rawResult = executeRaw("""
            mutation {
                countFilmBundleDraft(in: {
                    name: "BUNDLE", limits: { capacity: 0 }, films: [{ title: "DRAFT ONE" }, { title: "" }]
                }) {
                    count
                    errors { ... on FilmWriteInvalid { path message } }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmBundleDraft", as(MAP));
        payload.containsEntry("count", null);
        payload.extractingByKey("errors", as(list(Map.class)))
            .extracting(e -> e.get("path"), e -> e.get("message"))
            .containsExactlyInAnyOrder(
                tuple(List.of("countFilmBundleDraft", "in", "limits", "capacity"), constraintMessage(
                    no.sikt.graphitron.rewrite.test.services.FilmBundleDraft.class, "capacity", 0)),
                tuple(List.of("countFilmBundleDraft", "in", "films", "1", "title"), constraintMessage(
                    no.sikt.graphitron.rewrite.test.services.FilmDraft.class, "title", "")),
                tuple(List.of("countFilmBundleDraft", "in"), "the films do not fit the bundle"));
    }

    @Test
    void filmRecordBundle_aRecordListMember_isBuiltColumnByColumn() {
        // FilmRecordBundle's films member is a List<FilmRecord>: each element is built from its input
        // object on the column axis, the title written and marked touched.
        Map<String, Object> data = execute("""
            {
                filmRecordBundle(in: { name: "BUNDLE", films: [{ title: "ONE" }, { title: "TWO" }] })
            }
            """);
        assertThat(data).containsEntry("filmRecordBundle", "BUNDLE:ONE,TWO");
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmBundleDraft_validBundle_runsTheService() {
        Map<String, Object> data = execute("""
            mutation {
                countFilmBundleDraft(in: {
                    name: "BUNDLE", limits: { capacity: 2 }, films: [{ title: "DRAFT ONE" }, { title: "DRAFT TWO" }]
                }) {
                    count
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("countFilmBundleDraft", as(MAP));
        payload.containsEntry("count", 2);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_blankTitle_isAValidationErrorAndTheServiceIsNotCalled() {
        // FilmRecordConstraints maps @NotBlank onto FilmRecord's title getter; the VALIDATION handler
        // checks each column a record writes against its property's constraints, so the blank title
        // of the second record is a typed error under its SDL path and the service does not run.
        var rawResult = executeRaw("""
            mutation {
                countFilmRecordDrafts(in: [{ title: "DRAFT ONE", description: "ONE" }, { title: "", description: "TWO" }]) {
                    count
                    errors {
                        __typename
                        ... on FilmWriteInvalid { path message }
                    }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP));
        only.containsEntry("__typename", "FilmWriteInvalid");
        only.containsEntry("path", List.of("countFilmRecordDrafts", "in", "1", "title"));
        only.containsEntry("message", constraintMessage(FILM_RECORD, "title", ""));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_overLongTitle_isTheSizeViolationJooqWouldGenerate() {
        // The @Size(max = 255) mapped onto title is what jOOQ's <validationAnnotations> generates from
        // film.title's varchar(255): a 256-character title answers the size message.
        String title = "T".repeat(256);
        var rawResult = executeRaw("mutation { countFilmRecordDrafts(in: [{ title: \"" + title
            + "\", description: \"ONE\" }]) { count errors { ... on FilmWriteInvalid { path message } } } }");
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP));
        only.containsEntry("path", List.of("countFilmRecordDrafts", "in", "0", "title"));
        only.containsEntry("message", constraintMessage(FILM_RECORD, "title", title));
        assertThat(constraintMessage(FILM_RECORD, "title", title)).contains("255");
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_validBatch_runsTheService() {
        Map<String, Object> data = execute("""
            mutation {
                countFilmRecordDrafts(in: [{ title: "DRAFT ONE", description: "ONE" }, { title: "DRAFT TWO", description: "TWO" }]) {
                    count
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", 2);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_omittedColumn_isNeitherWrittenNorChecked() {
        // @NotNull is mapped onto description. A record the request sends no description for leaves
        // the column unwritten (changed=false), so its constraints are not run and the service does.
        Map<String, Object> data = execute("""
            mutation {
                countFilmRecordDrafts(in: [{ title: "DRAFT ONE" }]) {
                    count
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", 1);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_explicitNull_isWrittenAndChecked() {
        // An explicit null is a value the record writes as NULL, so the @NotNull on description runs.
        var rawResult = executeRaw("""
            mutation {
                countFilmRecordDrafts(in: [{ title: "DRAFT ONE", description: null }]) {
                    count
                    errors { ... on FilmWriteInvalid { path message } }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP));
        only.containsEntry("path", List.of("countFilmRecordDrafts", "in", "0", "description"));
        only.containsEntry("message", constraintMessage(FILM_RECORD, "description", null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_nullForANotNullColumnBesideADecodedNodeId_isWrittenAndChecked() {
        // A null sent for film.title, which the database declares NOT NULL, is written beside a
        // decoded node id like any other explicit null: every value is loaded before the nulls, so no
        // later load clears its touched flag. The check follows the write, so the @NotBlank mapped
        // onto title runs and the draft is refused.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        var rawResult = executeRaw("mutation { countFilmRecordDrafts(in: [{ id: \"" + id
            + "\", title: null }]) { count errors { ... on FilmWriteInvalid { path } } } }");
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP))
            .containsEntry("path", List.of("countFilmRecordDrafts", "in", "0", "title"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_nullForANotNullColumnBesideALaterPlainValue_isWrittenAndChecked() {
        // The same null beside a plain value sent after it, with no node id: the description loaded
        // for the nullable column does not clear the touched flag on title, so the @NotBlank mapped
        // onto title still runs and the draft is refused. The description alone would be admitted.
        var rawResult = executeRaw("""
            mutation {
                countFilmRecordDrafts(in: [{ title: null, description: "ONE" }]) {
                    count
                    errors { ... on FilmWriteInvalid { path } }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP))
            .containsEntry("path", List.of("countFilmRecordDrafts", "in", "0", "title"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_nullForANullableColumnBesideADecodedNodeId_isWrittenAndChecked() {
        // The reset spares a column the database lets be null: film.description keeps its NULL write
        // beside a decoded id, so the @NotNull mapped onto it runs.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        var rawResult = executeRaw("mutation { countFilmRecordDrafts(in: [{ id: \"" + id
            + "\", title: \"DRAFT ONE\", description: null }]) { count errors { ... on FilmWriteInvalid { path } } } }");
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", null);
        payload.extractingByKey("errors", as(list(Map.class))).singleElement(as(MAP))
            .containsEntry("path", List.of("countFilmRecordDrafts", "in", "0", "description"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDrafts_decodedKey_isNotChecked() {
        // @Null is mapped onto filmId, which a decoded node id sets. Graphitron decoded that value
        // itself, so a key decode is not a column check and the service runs.
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 1);
        Map<String, Object> data = execute("mutation { countFilmRecordDrafts(in: [{ id: \"" + id
            + "\", title: \"DRAFT ONE\", description: \"ONE\" }]) { count errors { __typename } } }");
        var payload = assertThat(data).extractingByKey("countFilmRecordDrafts", as(MAP));
        payload.containsEntry("count", 1);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countFilmRecordDraft_classAndRecord_reportBothViolations() {
        // One call binding a class (FilmDraft) and a record (FilmRecord): both are validated into one
        // errors list, each violation at its own argument.
        var rawResult = executeRaw("""
            mutation {
                countFilmRecordDraft(draft: { title: "" }, film: { title: "", description: "ONE" }) {
                    count
                    errors { ... on FilmWriteInvalid { path message } }
                }
            }
            """);
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("countFilmRecordDraft", as(MAP));
        payload.containsEntry("count", null);
        payload.extractingByKey("errors", as(list(Map.class)))
            .extracting(e -> e.get("path"), e -> e.get("message"))
            .containsExactlyInAnyOrder(
                tuple(List.of("countFilmRecordDraft", "draft", "title"), constraintMessage(
                    no.sikt.graphitron.rewrite.test.services.FilmDraft.class, "title", "")),
                tuple(List.of("countFilmRecordDraft", "film", "title"), constraintMessage(FILM_RECORD, "title", "")));
    }

    private static final Class<?> FILM_RECORD =
        no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord.class;

    @Test
    void filmLookupValidated_bindsNoClass_soNoValidatorIsAskedFor() {
        // The mirror of countFilmDrafts_failureInsideValidation_isHandledByTheFetchersCatchArm:
        // filmLookupValidated's channel carries a VALIDATION handler, but its service takes a scalar,
        // so there is nothing to validate and no pre-step. An input carrying no GraphitronContext,
        // which would fail the Validator lookup, therefore succeeds.
        ExecutionInput input = ExecutionInput.newExecutionInput()
            .query("{ filmLookupValidated(id: 5) { title } }")
            .graphQLContext(b -> b.put(DSLContext.class, dsl))
            .dataLoaderRegistry(new org.dataloader.DataLoaderRegistry())
            .build();

        var result = graphql.execute(input);

        assertThat(result.getErrors()).as("errors: %s", result.getErrors()).isEmpty();
        assertThat(result.<Map<String, Object>>getData()).extractingByKey("filmLookupValidated", as(MAP))
            .containsEntry("title", "THE VALIDATED FILM");
    }

    /**
     * The message the validation provider interpolates for {@code value} at {@code property} of
     * {@code beanClass}, so an assertion on a violation's message does not depend on the locale's
     * message bundle.
     */
    private static String constraintMessage(Class<?> beanClass, String property, Object value) {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validateValue(beanClass, property, value)
                .iterator().next().getMessage();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookup_zeroId_routesThroughNotFoundErrorType() {
        // The second handler in source order: FilmLookupNotFoundException → FilmLookupNotFound.
        // Confirms the TypeResolver's mapping walk dispatches to the right branch, and that
        // the per-@error path/message DataFetchers are wired for both @error types (not only the
        // first one in declaration order).
        Map<String, Object> data = execute("""
            {
                filmLookup(id: 0) {
                    title
                    errors {
                        __typename
                        ... on FilmLookupNotFound { path message }
                        ... on FilmLookupInvalid { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("filmLookup", as(MAP));
        payload.containsEntry("title", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmLookupNotFound");
        // This handler carries no description:, so message keeps reading the source's own message
        // while its FilmLookupInvalid sibling on the same channel returns an authored string. The
        // pair is what proves the override is per-handler rather than per-channel.
        only.containsEntry("message", "film 0 not found");
        only.extractingByKey("path", as(LIST))
            .containsExactly("filmLookup");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmLookup_validId_returnsHappyPathPayload() {
        // Happy path: the service returns FilmLookupPayload directly (NoAssembly), no catch arm
        // fires, errors resolves null on the Success arm (null, not [], honouring the
        // nullable errors field). Confirms the per-fetcher try/catch wrapper doesn't perturb
        // non-error returns.
        Map<String, Object> data = execute("""
            { filmLookup(id: 5) { title errors { __typename } } }
            """);
        var payload = assertThat(data).extractingByKey("filmLookup", as(MAP));
        payload.containsEntry("title", "THE LOOKED-UP FILM");
        payload.containsEntry("errors", null);
    }

    // ===== Mutation-side @error end-to-end =====
    //
    // Mirrors the query-side filmLookup tests on the mutation pillar. The submitFilmReview
    // mutation is a root @service returning a record payload (the same shape that the production
    // BehandleSakPayload bug fired on) and shares its fetcher shape with the query
    // side, but the dispatch arm is wired through MutationFetchers rather than QueryFetchers.
    // Pinning the codepath at execute-tier means a future regression in the mutation switch's
    // try/catch wrapper or the per-fetcher dispatch fork lands as a build failure rather than
    // a production schema break.
    //
    // DML mutation @error coverage (insert/update/upsert/delete payload assemblies) is out of
    // this fixture's scope: those variants share the channel slot but emit different bodies
    // (the DML payload-assembly arm).

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReview_invalidRating_routesThroughBadRatingErrorType() {
        // rating outside [1,10] throws FilmReviewBadRatingException; ErrorRouter.claim
        // matches the ExceptionMapping for that class on ErrorMappings.FILM_REVIEW_PAYLOAD,
        // places the throwable into the errors list, and constructs new FilmReviewPayload(
        // null, errors). graphql-java walks the union via its TypeResolver and
        // resolves to FilmReviewBadRating.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReview(filmId: 1, rating: 11) {
                    reviewId
                    errors {
                        __typename
                        ... on FilmReviewBadRating { path message }
                        ... on FilmReviewMissingFilm { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReview", as(MAP));
        // Catch arm constructs the payload with the reviewId slot defaulted (defaultLiteralFor
        // boxed Integer == "null"); the dispatch route never produces a non-null reviewId.
        payload.containsEntry("reviewId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewBadRating");
        only.containsEntry("message", "rating must be in [1, 10]; got 11");
        only.extractingByKey("path", as(LIST))
            .containsExactly("submitFilmReview");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReview_unknownFilm_routesThroughMissingFilmErrorType() {
        // Second handler in source order: FilmReviewMissingFilmException → FilmReviewMissingFilm.
        // Confirms multi-branch dispatch on the mutation pillar.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReview(filmId: 999, rating: 5) {
                    reviewId
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { path message }
                        ... on FilmReviewBadRating { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReview", as(MAP));
        payload.containsEntry("reviewId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
        only.extractingByKey("path", as(LIST))
            .containsExactly("submitFilmReview");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReview_validInput_returnsHappyPathPayload() {
        // Happy path: service returns FilmReviewPayload directly; no catch arm fires. Confirms
        // the per-fetcher try/catch wrapper on the mutation switch doesn't perturb non-error
        // returns. reviewId = rating * 10000 + filmId = 5 * 10000 + 42 = 50042.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReview(filmId: 42, rating: 5) { reviewId errors { __typename } }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReview", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    // ===== @service record-composite payload carrier =====
    //
    // createFilmsWithActors returns List<FilmWithActors> — a consumer composite bundling one FilmRecord
    // plus a List<ActorRecord>. The payload's `results` data field is a source-passthrough projection of
    // that list (no re-fetch); the intermediate result type's @field-mapped
    // @table children re-fetch Film / Actor through the record-backed accessor path off the composite's
    // filmRecord() / actorRecords(). A filmId of -1 throws, exercising the Outcome error arm.

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActors_listCompositeProjection_roundTrips() {
        // Happy path: the producer returns two composites; graphql-java maps each onto
        // FilmWithActorsResult and re-fetches the film + its actors off the composite's records.
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActors(filmIds: [1, 2]) {
                    results { film { title } actors { firstName } }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmsWithActors", as(MAP));
        payload.containsEntry("errors", null);
        var results = payload.extractingByKey("results", as(list(Map.class))).hasSize(2);
        var first = results.element(0, as(MAP));
        first.extractingByKey("film", as(MAP)).extractingByKey("title").isNotNull();
        first.extractingByKey("actors", as(LIST)).isNotEmpty();
    }

    @Test
    void aListAServiceReturns_keepsTheServicesOrder() {
        // The service hands the films back in the order of the ids it is given, not their key's.
        assertThat(execute("{ filmsByIdsAsIterable(ids: [3, 1, 2]) { filmId } }"))
            .containsEntry("filmsByIdsAsIterable",
                List.of(Map.of("filmId", 3), Map.of("filmId", 1), Map.of("filmId", 2)));
    }

    @Test
    void recentlyCreatedFilmsOutOfKeyOrder_aFilteredListLeavesOutTheExcludedFilm_andKeepsTheAccessorsOrder() {
        // The accessor hands films [2, 3, 1]; film 3, ADAPTATION HOLES, is the one the prefix excludes.
        Map<String, Object> data = execute("""
            { recentlyCreatedFilmsOutOfKeyOrder {
                all: filmsPrefixed { filmId }
                kept: filmsPrefixed(titlePrefix: "AC") { filmId }
                none: filmsPrefixed(titlePrefix: "No such film") { filmId }
            } }
            """);
        assertThat(data).containsEntry("recentlyCreatedFilmsOutOfKeyOrder", List.of(Map.of(
            "all", List.of(Map.of("filmId", 2), Map.of("filmId", 3), Map.of("filmId", 1)),
            "kept", List.of(Map.of("filmId", 2), Map.of("filmId", 1)),
            "none", List.of())));
    }

    @Test
    void recentlyCreatedFilmsBatchedWithMissingRow_aFilteredListLeavesOutTheMissingFilm_suppliedAValueOrNot() {
        // Film 999999 has no row. An unfiltered list answers null in its place; one with a filter
        // answers only the rows it finds, whether or not the request supplies the filter a value.
        Map<String, Object> data = execute("""
            { recentlyCreatedFilmsBatchedWithMissingRow {
                unsupplied: filmsPrefixed { filmId }
                supplied: filmsPrefixed(titlePrefix: "ACADEMY") { filmId }
            } }
            """);
        assertThat(data).containsEntry("recentlyCreatedFilmsBatchedWithMissingRow", List.of(Map.of(
            "unsupplied", List.of(Map.of("filmId", 1), Map.of("filmId", 2)),
            "supplied", List.of(Map.of("filmId", 1)))));
    }

    @Test
    void createFilmWithActors_aFilterOnRecordsTheObjectHandsOver_leavesOutThoseItExcludes() {
        // The records are read by the keys the composite's accessors hand over, under the field's own
        // filter: film 1 is ACADEMY DINOSAUR, its actors PENELOPE and NICK.
        Map<String, Object> data = execute("""
            mutation {
                createFilmWithActors(filmId: 1) {
                    result {
                        titled: filmTitled(title: "ACADEMY DINOSAUR") { title }
                        notTitled: filmTitled(title: "ACE GOLDFINGER") { title }
                        unfiltered: filmTitled { title }
                        argument: filmArgumentConditioned(titlePrefix: "ACADEMY") { title }
                        notArgument: filmArgumentConditioned(titlePrefix: "ACE") { title }
                        field: filmConditioned(titlePrefix: "ACADEMY") { title }
                        notField: filmConditioned(titlePrefix: "ACE") { title }
                        named: actorsNamed(firstName: "NICK") { firstName }
                        allNamed: actorsNamed { firstName }
                    }
                }
            }
            """);
        var result = assertThat(data).extractingByKey("createFilmWithActors", as(MAP))
            .extractingByKey("result", as(MAP));
        var film = Map.of("title", "ACADEMY DINOSAUR");
        result.containsEntry("titled", film).containsEntry("notTitled", null).containsEntry("unfiltered", film)
            .containsEntry("argument", film).containsEntry("notArgument", null)
            .containsEntry("field", film).containsEntry("notField", null)
            .containsEntry("named", List.of(Map.of("firstName", "NICK")))
            .containsEntry("allNamed", List.of(Map.of("firstName", "PENELOPE"), Map.of("firstName", "NICK")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithActors_singleComposite_roundTrips() {
        // The single arm: one composite onto one result, its film and actors re-fetched off it.
        Map<String, Object> data = execute("""
            mutation {
                createFilmWithActors(filmId: 1) {
                    result { film { title } actors { firstName } }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmWithActors", as(MAP));
        payload.containsEntry("errors", null);
        var result = payload.extractingByKey("result", as(MAP));
        result.extractingByKey("film", as(MAP)).extractingByKey("title").isNotNull();
        result.extractingByKey("actors", as(LIST)).isNotEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActorsBare_noErrorsField_readsTheListDirectly() {
        // No errors field, so no outcome to narrow: the results read the producer's list as it is.
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActorsBare(filmIds: [1, 2]) {
                    results { film { title } actors { firstName } }
                }
            }
            """);
        var results = assertThat(data).extractingByKey("createFilmsWithActorsBare", as(MAP))
            .extractingByKey("results", as(list(Map.class))).hasSize(2);
        results.element(0, as(MAP)).extractingByKey("film", as(MAP)).extractingByKey("title").isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActors_errorArm_rendersResultsNull() {
        // filmId -1 throws IllegalArgumentException; the mutation fetcher's try/catch ships
        // Outcome.ErrorList. The `results` passthrough narrows Outcome.Success, sees the ErrorList arm,
        // and returns null (data: null); the sibling errors field reads ErrorList.errors().
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActors(filmIds: [-1]) {
                    results { film { title } }
                    errors { __typename ... on FilmsWithActorsError { message } }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmsWithActors", as(MAP));
        payload.containsEntry("results", null);
        payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP))
            .containsEntry("__typename", "FilmsWithActorsError")
            .containsEntry("message", "invalid film id: -1");
    }

    // The non-null list sibling of createFilmsWithActors, and a non-null scalar list read inline off
    // the producer object.

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActorsNonNull_errorArm_rendersEmptyResults() {
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActorsNonNull(filmIds: [-1]) {
                    results { film { title } }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmsWithActorsNonNull", as(MAP));
        payload.extractingByKey("results", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmsWithActorsError");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActorsNonNull_producerReturnsNull_rendersEmptyResults() {
        // An empty filmIds list makes the producer return null: Success(null), which a nullable
        // composite list would render null and this non-null one renders [].
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActorsNonNull(filmIds: []) {
                    results { film { title } }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmsWithActorsNonNull", as(MAP));
        payload.extractingByKey("results", as(LIST)).isEmpty();
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithActorsNonNull_successArm_projectsComposites() {
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithActorsNonNull(filmIds: [1, 2]) {
                    results { film { title } }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("createFilmsWithActorsNonNull", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("results", as(LIST)).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewScores_errorArm_rendersEmptyScores() {
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewScores(filmId: 999, rating: 3) {
                    scores
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewScores", as(MAP));
        payload.extractingByKey("scores", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmReviewMissingFilm");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewScores_successArm_readsTheScores() {
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewScores(filmId: 1, rating: 3) {
                    scores
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewScores", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("scores", as(LIST)).containsExactly(3, 6);
    }

    // ===== Arm-switch: @table DataLoader data field under a root @service Outcome payload =====
    //
    // submitFilmReviewWithFilm returns a FilmReviewWithFilmPayload whose `film` field is a
    // @table-bound DataLoader lookup (record-sourced BatchedTableField keyed off the primary key of the
    // FilmRecord the payload carries) sibling to the WrapperArm errors field. Both arms run
    // against the real generated fetchers: the success arm batch-loads the Film off
    // Outcome.Success.value(); the error arm narrows Success, sees the ErrorList arm, and returns
    // completedFuture(null) before key extraction (no NPE on a missing key), rendering film: null
    // while the sibling errors field stays reachable.

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewWithFilm_validInput_armSwitchLoadsFilmAndNullErrors() {
        // Happy path: service returns the payload (reviewId = 5 * 10000 + 1 = 50001, film 1's key).
        // The film fetcher narrows Outcome.Success, takes the key off success.value()'s film, and
        // batch-loads film 1 (ACADEMY DINOSAUR); errors resolves null on the Success arm
        // (null, not [], so the wire honours the nullable errors field's SDL nullability).
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewWithFilm(filmId: 1, rating: 5) {
                    reviewId
                    film { filmId title }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewWithFilm", as(MAP));
        payload.containsEntry("reviewId", 50001);
        payload.containsEntry("errors", null);
        var film = payload.extractingByKey("film", as(MAP));
        film.containsEntry("filmId", 1);
        film.containsEntry("title", "ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewWithFilm_invalidRating_armSwitchRendersFilmNull() {
        // Error arm: rating outside [1,10] throws; the throwable lands on Outcome.ErrorList. The
        // @table-bound film fetcher arm-switches to completedFuture(null) before touching the
        // DataLoader (an un-arm-switched @table child reads a property off the Outcome object or
        // NPEs on a missing key). film renders null, the sibling errors field stays reachable,
        // and reviewId resolves null on the error arm.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewWithFilm(filmId: 1, rating: 11) {
                    reviewId
                    film { filmId title }
                    errors {
                        __typename
                        ... on FilmReviewBadRating { path message }
                        ... on FilmReviewMissingFilm { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewWithFilm", as(MAP));
        payload.containsEntry("reviewId", null);
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewBadRating");
        only.containsEntry("message", "rating must be in [1, 10]; got 11");
        only.extractingByKey("path", as(LIST))
            .containsExactly("submitFilmReviewWithFilm");
    }

    // ===== Source-record carrier with an error channel end-to-end =====
    //
    // serviceFilmByIdWithErrors returns a bare FilmRecord into { film: Film, errors: [...] }. The
    // producer wraps the record in Outcome; the `film` field is a record-sourced BatchedTableField with the
    // OUTCOME_SUCCESS envelope, so its fetcher narrows Outcome.Success and reads off success.value()
    // (success arm) or returns null (ErrorList arm). An envelope-blind fetcher casts the Outcome
    // source straight to FilmRecord and throws ClassCastException (the opptak defect).

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmByIdWithErrors_validId_armSwitchReadsFilmOffSuccessValue() {
        // Success arm: the service returns FilmRecord(1); the producer emits Outcome.Success. The
        // film fetcher narrows Success, casts success.value() to FilmRecord, and re-selects the full
        // row; errors resolves null on the success arm (null, not []).
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmByIdWithErrors(id: 1) {
                    film { filmId title }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmByIdWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        var film = payload.extractingByKey("film", as(MAP));
        film.containsEntry("filmId", 1);
        film.containsEntry("title", "ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmByIdWithErrors_missingFilm_armSwitchRendersFilmNull() {
        // Error arm: id 999 throws the mapped @error; the producer routes it onto Outcome.ErrorList.
        // The film fetcher narrows Success, sees the error arm, and resolves null before any key
        // read (no ClassCastException, no NPE); the typed error lands in the errors union.
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmByIdWithErrors(id: 999) {
                    film { filmId title }
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmByIdWithErrors", as(MAP));
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
    }

    // serviceFilmTitleByIdWithErrors hands the same FilmRecord into an outcome payload whose data
    // field is a child @service: its frame reads the key off the outcome's value on the success arm
    // and answers null on the error arm, rather than casting the Outcome to a record.

    @Test
    void serviceFilmTitleByIdWithErrors_validId_childServiceReadsKeyOffOutcomeValue() {
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmTitleByIdWithErrors(id: 1) {
                    titleUppercase
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmTitleByIdWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.containsEntry("titleUppercase", "ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmTitleByIdWithErrors_missingFilm_childServiceAnswersNull() {
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmTitleByIdWithErrors(id: 999) {
                    titleUppercase
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmTitleByIdWithErrors", as(MAP));
        payload.containsEntry("titleUppercase", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
    }

    // ===== @service list-data-field source-record carrier end-to-end =====
    //
    // serviceFilmsByIdsWithErrors returns List<FilmRecord> into { films: [Film!], errors: [...] }
    // — the opptak leggTilTagger shape. The films fetcher exercises the MANY + OUTCOME_SUCCESS
    // combination: narrow Outcome.Success, cast success.value() to List<FilmRecord>, re-select by
    // PK in input order. (The tolerated-redundant @splitQuery advisory path is pinned at
    // pipeline tier by SingleRecordTableFieldServiceProducerPipelineTest, not here.)

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmsByIdsWithErrors_validIds_projectsFilmsInInputOrder() {
        // Success arm: the producer emits Outcome.Success(List<FilmRecord>); the films fetcher
        // projects the rows by PK preserving input order; errors resolves null on the success arm.
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmsByIdsWithErrors(ids: [2, 1]) {
                    films { filmId title }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmsByIdsWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        var films = payload.extractingByKey("films", as(list(Map.class))).hasSize(2);
        films.element(0, as(MAP)).containsEntry("filmId", 2).containsEntry("title", "ACE GOLDFINGER");
        films.element(1, as(MAP)).containsEntry("filmId", 1).containsEntry("title", "ACADEMY DINOSAUR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmsByIdsWithErrors_missingFilm_armSwitchRendersFilmsNull() {
        // Error arm: an unknown id throws the mapped @error; the producer routes it onto
        // Outcome.ErrorList. The films fetcher narrows Success, sees the error arm, and resolves
        // null before any key read; the typed error lands in the errors union.
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmsByIdsWithErrors(ids: [1, 999]) {
                    films { filmId }
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmsByIdsWithErrors", as(MAP));
        payload.containsEntry("films", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
    }

    // ===== @nodeId-from-record source-record carrier end-to-end =====
    //
    // serviceDeleteFilmByIdWithErrors / serviceDeleteFilmsByIdsWithErrors return bare
    // FilmRecord(s) into { filmId: ID @nodeId, errors } / { filmIds: [ID] @nodeId, errors } —
    // the opptak fjernSakTagg / fjernSakTagger shapes. The data field is a SingleRecordIdField
    // with the OUTCOME_SUCCESS envelope: it narrows Outcome.Success and encodes the node-key
    // column(s) straight off the in-memory record(s) through the Film @node encoder, with no
    // follow-up SELECT. The producer synthesizes records whose ids (9001, 9002) exist in no
    // table, so a regression that reintroduces a re-fetch resolves null/empty here and fails.

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmByIdWithErrors_validId_encodesNodeIdOffInMemoryRecord() {
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmByIdWithErrors(id: 9001) {
                    filmId
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmByIdWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.containsEntry("filmId",
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmById_noErrorsField_encodesNodeIdOffTheRecord() {
        // The carrier has no errors field, so there is no outcome to narrow: the data field reads
        // the producer's record directly and encodes its node id.
        Map<String, Object> data = execute("""
            mutation { serviceDeleteFilmById(id: 9001) { filmId } }
            """);
        assertThat(data).extractingByKey("serviceDeleteFilmById", as(MAP))
            .containsEntry("filmId", no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIds_noErrorsField_encodesNodeIdsInProducerOrder() {
        Map<String, Object> data = execute("""
            mutation { serviceDeleteFilmsByIds(ids: [9002, 9001]) { filmIds } }
            """);
        assertThat(data).extractingByKey("serviceDeleteFilmsByIds", as(MAP))
            .extractingByKey("filmIds", as(LIST)).containsExactly(
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9002),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIdsAsSet_aSetIsReadAsTheProducerHandedIt() {
        Map<String, Object> data = execute("""
            mutation { serviceDeleteFilmsByIdsAsSet(ids: [9002, 9001]) { filmIds } }
            """);
        assertThat(data).extractingByKey("serviceDeleteFilmsByIdsAsSet", as(MAP))
            .extractingByKey("filmIds", as(LIST)).containsExactly(
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9002),
                no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmByIdWithErrors_missingFilm_armSwitchRendersIdNull() {
        // Error arm: id 999 throws the mapped @error; the producer routes it onto
        // Outcome.ErrorList. The id fetcher narrows Success, sees the error arm, and resolves
        // null before any encode; the typed error lands in the errors union.
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmByIdWithErrors(id: 999) {
                    filmId
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmByIdWithErrors", as(MAP));
        payload.containsEntry("filmId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIdsWithErrors_validIds_encodesNodeIdsInProducerOrder() {
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmsByIdsWithErrors(ids: [9002, 9001]) {
                    filmIds
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmsByIdsWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("filmIds", as(LIST)).containsExactly(
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9002),
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIdsWithErrors_missingFilm_armSwitchRendersIdsNull() {
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmsByIdsWithErrors(ids: [9001, 999]) {
                    filmIds
                    errors {
                        __typename
                        ... on FilmReviewMissingFilm { message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmsByIdsWithErrors", as(MAP));
        payload.containsEntry("filmIds", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewMissingFilm");
        only.containsEntry("message", "film 999 not found");
    }

    // The non-null list siblings of the two list carriers above.

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmsByIdsNonNullWithErrors_missingFilm_rendersEmptyFilms() {
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmsByIdsNonNullWithErrors(ids: [1, 999]) {
                    films { filmId }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmsByIdsNonNullWithErrors", as(MAP));
        payload.extractingByKey("films", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmReviewMissingFilm");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmsByIdsNonNullWithErrors_validIds_projectsFilmsInInputOrder() {
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmsByIdsNonNullWithErrors(ids: [2, 1]) {
                    films { filmId }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmsByIdsNonNullWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("films", as(list(Map.class)))
            .extracting(m -> m.get("filmId"))
            .containsExactly(2, 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFilmsByIdsWithNullsNonNullWithErrors_producerReturnsNull_rendersEmptyFilms() {
        // An empty id list makes the producer return null: Success(null), nothing was produced, so
        // the non-null list renders [] and errors stays null.
        Map<String, Object> data = execute("""
            mutation {
                serviceFilmsByIdsWithNullsNonNullWithErrors(ids: []) {
                    films { filmId }
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceFilmsByIdsWithNullsNonNullWithErrors", as(MAP));
        payload.extractingByKey("films", as(LIST)).isEmpty();
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIdsNonNullWithErrors_missingFilm_rendersEmptyIds() {
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmsByIdsNonNullWithErrors(ids: [9001, 999]) {
                    filmIds
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmsByIdsNonNullWithErrors", as(MAP));
        payload.extractingByKey("filmIds", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmReviewMissingFilm");
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceDeleteFilmsByIdsNonNullWithErrors_validIds_encodesNodeIdsInProducerOrder() {
        Map<String, Object> data = execute("""
            mutation {
                serviceDeleteFilmsByIdsNonNullWithErrors(ids: [9002, 9001]) {
                    filmIds
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("serviceDeleteFilmsByIdsNonNullWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("filmIds", as(LIST)).containsExactly(
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9002),
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", 9001));
    }

    // ===== DML error channel end-to-end =====
    //
    // Mirrors the @service-backed submitFilmReview tests on the DML pillar. The
    // createFilmWithErrors mutation's payload carries an errors field, so its fetcher returns the
    // typed Outcome: the
    // catch arm returns Outcome.ErrorList around the matched throwable, the carrier's errors
    // field reads that list off its source, and the data field (Film) renders null on the error
    // arm, so the SDL response renders { film: null, errors: [{ __typename, path, message }] }.

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithErrors_validLanguage_returnsHappyPathPayload() {
        // Happy path: valid language_id round-trips through the carrier-walk DML fetcher. The
        // catch arm doesn't fire; the data field's follow-up SELECT projects the inserted row.
        // Confirms the Outcome wrapper doesn't perturb non-error returns.
        String title = "R12-LC-HAPPY-" + java.util.UUID.randomUUID();
        var rawResult = executeRaw("""
            mutation {
                createFilmWithErrors(in: { title: "%s", languageId: 1 }) {
                    film { filmId title languageId }
                    errors { __typename }
                }
            }
            """.formatted(title));
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("createFilmWithErrors", as(MAP));
        payload.extractingByKey("film", as(MAP))
            .containsEntry("title", title)
            .containsEntry("languageId", 1);
        // The errors field resolves null on the Success arm, honouring the nullable
        // [FilmCreateError] list on the wire.
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithErrors_invalidLanguageId_routesThroughErrorChannel() {
        // Invalid FK reference: language_id 99999 doesn't exist in `language`. PostgreSQL raises
        // SQLSTATE 23503 (foreign_key_violation); jOOQ surfaces it as
        // org.jooq.exception.IntegrityConstraintViolationException, which the @error
        // GENERIC-handler mapping on FilmCreateConstraintViolation matches.
        // The catch arm returns Outcome.ErrorList around the throwable; the data field (Film)
        // renders null on that arm and the errors field reads the list back. graphql-java's
        // TypeResolver dispatches the union arm.
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmWithErrors(in: { title: "R12-LC-FK-ERR", languageId: 99999 }) {
                    film { title }
                    errors {
                        __typename
                        ... on FilmCreateConstraintViolation { path message }
                    }
                }
            }
            """);
        // No top-level errors: the catch arm produced a DataFetcherResult; the field error
        // surfaces inside `data.createFilmWithErrors.errors` instead.
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmWithErrors", as(MAP));
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmCreateConstraintViolation");
        // Path follows the same convention as the @service mutation tests: the field whose
        // payload carries the error.
        only.extractingByKey("path", as(LIST))
            .containsExactly("createFilmWithErrors");
        // Message routes through Throwable.getMessage(); jOOQ wraps the PG message which names
        // the violated FK constraint. Liberal contains() check insulates against PG-version
        // formatting drift.
        only.extractingByKey("message", as(STRING))
            .containsIgnoringCase("foreign key");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithErrors_aliased_pathNamesTheAlias() {
        // path is the response path of the field holding the payload, so an aliased field
        // answers its alias, the key the client reads the payload under.
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                made: createFilmWithErrors(in: { title: "R12-LC-FK-ERR", languageId: 99999 }) {
                    film { title }
                    errors {
                        ... on FilmCreateConstraintViolation { path }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).extractingByKey("made", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP))
            .extractingByKey("path", as(LIST))
            .containsExactly("made");
    }

    @Test
    @SuppressWarnings("unchecked")
    void childServicePayload_underAList_pathNamesTheChildFieldWithTheFilmsIndex() {
        // Film.titleCheck is a child @service whose payload carries an errors field. Its batch
        // holds both films and throws for film 3, so each film's payload answers the error; the
        // path is the response path of the payload-holding field, so it carries the list index of
        // the film it hangs off rather than a fixed depth.
        graphql.ExecutionResult result = executeRaw("""
            {
                filmById(film_id: ["1", "3"]) {
                    titleCheck {
                        title
                        errors { ... on FilmLookupNotFound { path message } }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var films = assertThat(data).extractingByKey("filmById", as(list(Map.class))).hasSize(2);
        for (int i = 0; i < 2; i++) {
            var check = films.element(i, as(MAP)).extractingByKey("titleCheck", as(MAP));
            check.containsEntry("title", null);
            var only = check.extractingByKey("errors", as(list(Map.class)))
                .hasSize(1)
                .element(0, as(MAP));
            only.containsEntry("message", "film 3 refused the title check");
            only.extractingByKey("path", as(LIST))
                .containsExactly("filmById", String.valueOf(i), "titleCheck");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void childServicePayload_successArm_readsThePayload() {
        // The success arm of the fixture above: a batch without film 3 returns the payload and
        // the errors field resolves null.
        Map<String, Object> data = execute("""
            { filmById(film_id: ["1"]) { titleCheck { title errors { __typename } } } }
            """);
        var check = assertThat(data).extractingByKey("filmById", as(list(Map.class)))
            .singleElement(as(MAP))
            .extractingByKey("titleCheck", as(MAP));
        check.containsEntry("title", "checked 1");
        check.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithErrors_invalidLanguageId_rendersNullListDataField() {
        // The bulk form of the error arm: one row of the batch violates the language FK, the
        // whole transaction rolls back, and the list data field renders null rather than an
        // empty list. Nothing from the batch is committed, the valid first row included.
        String title = "BULK-ERR-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmsWithErrors(in: [
                    { title: "%s", languageId: 1 },
                    { title: "%s", languageId: 99999 }
                ]) {
                    films { title }
                    errors {
                        __typename
                        ... on FilmCreateConstraintViolation { path message }
                    }
                }
            }
            """.formatted(title, title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmsWithErrors", as(MAP));
        payload.containsEntry("films", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmCreateConstraintViolation");
        only.extractingByKey("message", as(STRING))
            .containsIgnoringCase("foreign key");
        // Counted by the batch's own title: other test classes write films concurrently.
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).eq(title)))
            .as("the failed batch committed nothing")
            .isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithErrors_validRows_returnRowsInInputOrder() {
        // The bulk success arm: the list data field projects every inserted row and errors is null.
        String title = "BULK-OK-" + java.util.UUID.randomUUID();
        var rawResult = executeRaw("""
            mutation {
                createFilmsWithErrors(in: [
                    { title: "%s-a", languageId: 1 },
                    { title: "%s-b", languageId: 2 }
                ]) {
                    films { title languageId }
                    errors { __typename }
                }
            }
            """.formatted(title, title));
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("createFilmsWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("films", as(list(Map.class)))
            .extracting(m -> m.get("title"))
            .containsExactly(title + "-a", title + "-b");
    }

    // ===== Non-null list data fields on the error arm =====
    //
    // The non-null halves of the minimal pairs above and below: a list data field declared non-null
    // beside an errors field renders [] where its nullable sibling renders null, both on the error
    // arm and when the producer returned null; the success arm reads the ordinary list.

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithErrorsNonNull_invalidLanguageId_rendersEmptyListDataField() {
        String title = "BULK-NN-ERR-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmsWithErrorsNonNull(in: [
                    { title: "%s", languageId: 1 },
                    { title: "%s", languageId: 99999 }
                ]) {
                    films { title }
                    errors { __typename }
                }
            }
            """.formatted(title, title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmsWithErrorsNonNull", as(MAP));
        payload.extractingByKey("films", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmCreateConstraintViolation");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithErrorsNonNull_validRows_returnRowsInInputOrder() {
        String title = "BULK-NN-OK-" + java.util.UUID.randomUUID();
        Map<String, Object> data = execute("""
            mutation {
                createFilmsWithErrorsNonNull(in: [
                    { title: "%s-a", languageId: 1 },
                    { title: "%s-b", languageId: 2 }
                ]) {
                    films { title }
                    errors { __typename }
                }
            }
            """.formatted(title, title));
        var payload = assertThat(data).extractingByKey("createFilmsWithErrorsNonNull", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("films", as(list(Map.class)))
            .extracting(m -> m.get("title"))
            .containsExactly(title + "-a", title + "-b");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteFilmsIdCarrierWithErrors_referencedFilm_rendersEmptyIdList() {
        // Film 1 is referenced from film_actor, so the DELETE violates a foreign key and the
        // whole batch rolls back; the RETURNING-sourced id list renders [] beside the error.
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                deleteFilmsIdCarrierWithErrors(in: [{ filmId: 1 }]) {
                    deletedIds
                    errors { __typename }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("deleteFilmsIdCarrierWithErrors", as(MAP));
        payload.extractingByKey("deletedIds", as(LIST)).isEmpty();
        payload.extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmCreateConstraintViolation");
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("film_id", Integer.class).eq(1)))
            .as("the refused delete removed nothing")
            .isOne();
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteFilmsIdCarrierWithErrors_unreferencedFilm_encodesTheDeletedId() {
        String title = "DEL-NN-OK-" + java.util.UUID.randomUUID();
        Integer filmId = dsl.insertInto(DSL.table("film"),
                DSL.field("title", String.class), DSL.field("language_id", Integer.class))
            .values(title, 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne(0, Integer.class);
        Map<String, Object> data = execute("""
            mutation {
                deleteFilmsIdCarrierWithErrors(in: [{ filmId: %d }]) {
                    deletedIds
                    errors { __typename }
                }
            }
            """.formatted(filmId));
        var payload = assertThat(data).extractingByKey("deleteFilmsIdCarrierWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("deletedIds", as(LIST))
            .containsExactly(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", filmId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmIdsShared_insert_answersTheInsertedIds() {
        // FilmIdsSharedPayload is returned by an INSERT and a DELETE alike; under the insert its ids
        // are the inserted rows', in input order.
        String title = "SHARED-INS-" + java.util.UUID.randomUUID();
        Map<String, Object> data = execute("""
            mutation {
                createFilmsSharingIds(in: [
                    { title: "%s-a", languageId: 1 },
                    { title: "%s-b", languageId: 1 }
                ]) {
                    ids
                    errors { __typename }
                }
            }
            """.formatted(title, title));
        var inserted = dsl.select(DSL.field("film_id", Integer.class)).from(DSL.table("film"))
            .where(DSL.field("title", String.class).in(title + "-a", title + "-b"))
            .orderBy(DSL.field("title"))
            .fetch(0, Integer.class);
        assertThat(inserted).hasSize(2);
        var payload = assertThat(data).extractingByKey("createFilmsSharingIds", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("ids", as(LIST)).containsExactly(
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", inserted.get(0)),
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", inserted.get(1)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filmIdsShared_delete_answersEveryInputKeyAMissedOneIncluded() {
        // Under the delete the same payload answers the deleted rows' ids, and a key that matches no
        // row counts as already deleted: the call commits and the key is echoed in input order.
        String title = "SHARED-DEL-" + java.util.UUID.randomUUID();
        Integer filmId = dsl.insertInto(DSL.table("film"),
                DSL.field("title", String.class), DSL.field("language_id", Integer.class))
            .values(title, 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne(0, Integer.class);
        int missing = 999_999;
        Map<String, Object> data = execute("""
            mutation {
                deleteFilmsSharingIds(in: [{ filmId: %d }, { filmId: %d }]) {
                    ids
                    errors { __typename }
                }
            }
            """.formatted(missing, filmId));
        var payload = assertThat(data).extractingByKey("deleteFilmsSharingIds", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("ids", as(LIST)).containsExactly(
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", missing),
            no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", filmId));
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("film_id", Integer.class).eq(filmId)))
            .as("the existing row was deleted")
            .isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmWithErrors_existingFilm_returnsTheUpdatedRow() {
        // A single-row UPDATE whose key matches a row: the payload carries the updated row and
        // a null errors list. The row is this test's own, so seeded film 1 stays read-only.
        String title = "UPD-OK-" + java.util.UUID.randomUUID();
        Integer filmId = dsl.insertInto(DSL.table("film"),
                DSL.field("title", String.class), DSL.field("language_id", Integer.class))
            .values("UPD-OK-BEFORE-" + title, 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne(0, Integer.class);
        var rawResult = executeRaw("""
            mutation {
                updateFilmWithErrors(in: { filmId: %d, title: "%s" }) {
                    film { filmId title }
                    errors { __typename }
                }
            }
            """.formatted(filmId, title));
        assertThat(rawResult.getErrors()).as("top-level errors: %s", rawResult.getErrors()).isEmpty();
        Map<String, Object> data = rawResult.getData();
        var payload = assertThat(data).extractingByKey("updateFilmWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("film", as(MAP))
            .containsEntry("filmId", filmId)
            .containsEntry("title", title);
    }

    // ===== Column-length check on the DML carriers =====
    //
    // FilmCreateError carries FilmWriteInvalid, whose {handler: VALIDATION} turns on the
    // pre-execution length check on all three *WithErrors carriers: a title longer than
    // film.title's varchar(255) comes back as a typed error with an input path, and the
    // statement never runs. Without the member it reached PostgreSQL (22001) and came back as a
    // redacted top-level error.

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithErrors_overLongTitle_isRejectedBeforeTheStatement() {
        String title = "LEN-" + "x".repeat(252);
        assertThat(title).hasSize(256);
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmWithErrors(in: { title: "%s", languageId: 1 }) {
                    film { title }
                    errors { __typename ... on FilmWriteInvalid { path message } }
                }
            }
            """.formatted(title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmWithErrors", as(MAP));
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).hasSize(1).element(0, as(MAP));
        only.containsEntry("__typename", "FilmWriteInvalid");
        only.containsEntry("message", "size must be between 0 and 255");
        only.extractingByKey("path", as(LIST)).containsExactly("createFilmWithErrors", "in", "title");
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).eq(title)))
            .as("nothing was written").isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmsWithErrors_overLongTitleOnOneRow_rejectsTheWholeBatch() {
        String prefix = "LEN-BULK-" + java.util.UUID.randomUUID();
        String tooLong = prefix + "x".repeat(256 - prefix.length());
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmsWithErrors(in: [
                    { title: "%s-ok", languageId: 1 },
                    { title: "%s", languageId: 1 }
                ]) {
                    films { title }
                    errors { __typename ... on FilmWriteInvalid { path message } }
                }
            }
            """.formatted(prefix, tooLong));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmsWithErrors", as(MAP));
        payload.containsEntry("films", null);
        var only = payload.extractingByKey("errors", as(list(Map.class))).hasSize(1).element(0, as(MAP));
        only.containsEntry("__typename", "FilmWriteInvalid");
        only.extractingByKey("path", as(LIST)).containsExactly("createFilmsWithErrors", "in", "1", "title");
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).startsWith(prefix)))
            .as("neither row was inserted, the valid first one included").isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmWithErrors_overLongTitle_leavesTheRowUnchanged() {
        String original = dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
            .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class);
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmWithErrors(in: { filmId: 1, title: "%s" }) {
                    film { title }
                    errors { __typename ... on FilmWriteInvalid { path message } }
                }
            }
            """.formatted("y".repeat(256)));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("updateFilmWithErrors", as(MAP));
        var only = payload.extractingByKey("errors", as(list(Map.class))).hasSize(1).element(0, as(MAP));
        only.containsEntry("__typename", "FilmWriteInvalid");
        only.extractingByKey("path", as(LIST)).containsExactly("updateFilmWithErrors", "in", "title");
        assertThat(dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
                .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class))
            .as("the row's title is unchanged").isEqualTo(original);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createFilmWithErrors_titleOf255SupplementaryCharacters_isAccepted() {
        // 255 code points outside the Basic Multilingual Plane are 510 UTF-16 units. PostgreSQL's
        // varchar(255) counts characters, so it accepts the value; so must the check, which counts
        // code points rather than String.length().
        String title = "\uD83C\uDFAC".repeat(255);
        assertThat(title.codePointCount(0, title.length())).isEqualTo(255);
        var result = executeRaw("""
            mutation {
                createFilmWithErrors(in: { title: "%s", languageId: 1 }) {
                    film { title }
                    errors { __typename }
                }
            }
            """.formatted(title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("createFilmWithErrors", as(MAP));
        payload.containsEntry("errors", null);
        payload.extractingByKey("film", as(MAP)).containsEntry("title", title);
    }

    // A carrier without an errors field, and a mutation returning its @table type directly, run
    // the same check and answer with the violations as top-level errors classified
    // ValidationError. Without the check the value reached PostgreSQL (22001) and came back as a
    // redacted top-level error.

    private static String overLongTitle(String prefix) {
        return prefix + "x".repeat(256 - prefix.length());
    }

    private static void assertTitleTooLong(graphql.GraphQLError error, Object... path) {
        assertThat(error.getMessage()).isEqualTo("size must be between 0 and 255");
        assertThat(error.getPath()).containsExactly(path);
        assertThat(error.getErrorType()).isEqualTo(ErrorType.ValidationError);
        assertThat(error.toSpecification()).extractingByKey("extensions", as(MAP))
            .containsEntry("classification", "ValidationError")
            .containsEntry("constraint", "Size");
    }

    private int filmsTitled(String prefix) {
        return dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).startsWith(prefix));
    }

    @Test
    void createFilmPayload_overLongTitle_isATopLevelValidationError() {
        String prefix = "LEN-TOP-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation { createFilmPayload(in: { title: "%s", languageId: 1 }) { film { title } } }
            """.formatted(overLongTitle(prefix)));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("createFilmPayload", null);
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertTitleTooLong(e, "createFilmPayload", "in", "title"));
        assertThat(filmsTitled(prefix)).as("nothing was written").isZero();
    }

    @Test
    void createFilmsPayload_overLongTitleOnOneRow_rejectsTheWholeBatch() {
        String prefix = "LEN-TOP-BULK-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilmsPayload(in: [
                    { title: "%s-ok", languageId: 1 },
                    { title: "%s", languageId: 1 }
                ]) { films { title } }
            }
            """.formatted(prefix, overLongTitle(prefix)));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("createFilmsPayload", null);
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertTitleTooLong(e, "createFilmsPayload", "in", 1, "title"));
        assertThat(filmsTitled(prefix)).as("neither row was inserted, the valid first one included").isZero();
    }

    @Test
    void updateFilmPayload_overLongTitle_leavesTheRowUnchanged() {
        String original = dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
            .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class);
        graphql.ExecutionResult result = executeRaw("""
            mutation { updateFilmPayload(in: { filmId: 1, title: "%s" }) { film { title } } }
            """.formatted("y".repeat(256)));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("updateFilmPayload", null);
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertTitleTooLong(e, "updateFilmPayload", "in", "title"));
        assertThat(dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
                .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class))
            .as("the row's title is unchanged").isEqualTo(original);
    }

    @Test
    void createFilm_overLongTitle_isATopLevelValidationError() {
        String prefix = "LEN-DIRECT-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation { createFilm(in: { title: "%s", languageId: 1 }) { title } }
            """.formatted(overLongTitle(prefix)));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("createFilm", null);
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertTitleTooLong(e, "createFilm", "in", "title"));
        assertThat(filmsTitled(prefix)).as("nothing was written").isZero();
    }

    @Test
    void updateFilm_overLongTitle_leavesTheRowUnchanged() {
        String original = dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
            .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class);
        graphql.ExecutionResult result = executeRaw("""
            mutation { updateFilm(in: { filmId: 1, title: "%s" }) { title } }
            """.formatted("y".repeat(256)));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("updateFilm", null);
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertTitleTooLong(e, "updateFilm", "in", "title"));
        assertThat(dsl.select(DSL.field("title", String.class)).from(DSL.table("film"))
                .where(DSL.field("film_id", Integer.class).eq(1)).fetchOne(0, String.class))
            .as("the row's title is unchanged").isEqualTo(original);
    }

    @Test
    void createFilmPayloadRequired_overLongTitle_nullsData() {
        // A top-level error on a non-null root field nulls data; graphql-java may add its own
        // non-null error beside the violation, so the violation is asserted among the errors.
        String prefix = "LEN-REQ-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation { createFilmPayloadRequired(in: { title: "%s", languageId: 1 }) { film { title } } }
            """.formatted(overLongTitle(prefix)));
        Object data = result.getData();
        assertThat(data).isNull();
        assertThat(result.getErrors())
            .filteredOn(e -> e.getErrorType() == ErrorType.ValidationError)
            .singleElement()
            .satisfies(e -> assertTitleTooLong(e, "createFilmPayloadRequired", "in", "title"));
        assertThat(filmsTitled(prefix)).as("nothing was written").isZero();
    }

    @Test
    void createFilms_overLongTitleOnOneRow_nullsData() {
        String prefix = "LEN-DIRECT-BULK-" + java.util.UUID.randomUUID();
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                createFilms(in: [
                    { title: "%s-ok", languageId: 1 },
                    { title: "%s", languageId: 1 }
                ]) { title }
            }
            """.formatted(prefix, overLongTitle(prefix)));
        Object data = result.getData();
        assertThat(data).isNull();
        assertThat(result.getErrors())
            .filteredOn(e -> e.getErrorType() == ErrorType.ValidationError)
            .singleElement()
            .satisfies(e -> assertTitleTooLong(e, "createFilms", "in", 1, "title"));
        assertThat(filmsTitled(prefix)).as("neither row was inserted, the valid first one included").isZero();
    }

    @Test
    void createFilm_titleOf255SupplementaryCharacters_isAccepted() {
        // The direct-return twin of createFilmWithErrors_titleOf255SupplementaryCharacters_isAccepted:
        // the check counts code points, as PostgreSQL's varchar(255) counts characters.
        String title = "\uD83C\uDFAC".repeat(255);
        var result = executeRaw("""
            mutation { createFilm(in: { title: "%s", languageId: 1 }) { title } }
            """.formatted(title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).extractingByKey("createFilm", as(MAP)).containsEntry("title", title);
    }

    @Test
    void updateFilmWithErrors_noMatchingRow_rendersTheWholePayloadNull() {
        // A single-row UPDATE whose key matches nothing: fetchOne() answers null and the fetcher
        // returns null data ahead of the Outcome wrap, so the mutation field renders null with no
        // top-level error, exactly as on a payload without an errors field.
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmWithErrors(in: { filmId: 999999, title: "UPD-NO-ROW" }) {
                    film { filmId }
                    errors { __typename }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("updateFilmWithErrors", null);
    }

    // ===== DATABASE matches against jOOQ's SQL text =====
    //
    // PostgreSQL's 22003 ("numeric field overflow") names no column; only the UPDATE statement jOOQ
    // puts in its DataAccessException does. The two @error types on FilmPriceOverflowError share the
    // sqlState and differ only in matches, so dispatch, the union's type resolver and each type's
    // message() all have to read the wrapper's text to agree on the type. Each request sends one
    // price field, so the UPDATE's SET clause, and with it the failing statement, names only that
    // column; the selection reads back nothing that would name the other. A failed UPDATE changes
    // no row, so these cases need no cleanup.

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmPrice_rentalRateOverflow_mapsToTheRentalRateType() {
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmPrice(in: { filmId: 1, rentalRate: 1000 }) {
                    film { filmId }
                    errors {
                        __typename
                        ... on FilmRentalRateOverflow { message }
                        ... on FilmReplacementCostOverflow { message }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("updateFilmPrice", as(MAP));
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmRentalRateOverflow");
        only.containsEntry("message", "The rental rate is too large");
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmPrice_replacementCostOverflow_mapsToTheReplacementCostType() {
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmPrice(in: { filmId: 1, replacementCost: 100000 }) {
                    film { filmId }
                    errors {
                        __typename
                        ... on FilmRentalRateOverflow { message }
                        ... on FilmReplacementCostOverflow { message }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var payload = assertThat(data).extractingByKey("updateFilmPrice", as(MAP));
        payload.containsEntry("film", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReplacementCostOverflow");
        only.containsEntry("message", "The replacement cost is too large");
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmRentalRateGuarded_rentalRateOverflow_isClaimedByTheDatabaseMember_aheadOfTheCatchAllDeclaredFirst() {
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmRentalRateGuarded(in: { filmId: 1, rentalRate: 1000 }) {
                    film { filmId }
                    errors {
                        __typename
                        ... on FilmUpdateFailed { message }
                        ... on FilmRentalRateOverflow { message }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var only = assertThat(data).extractingByKey("updateFilmRentalRateGuarded", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmRentalRateOverflow");
        only.containsEntry("message", "The rental rate is too large");
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateFilmRentalRateGuarded_aDatabaseErrorNoDatabaseHandlerClaims_reachesTheCatchAll() {
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmRentalRateGuarded(in: { filmId: 1, replacementCost: 100000 }) {
                    film { filmId }
                    errors {
                        __typename
                        ... on FilmUpdateFailed { message }
                        ... on FilmRentalRateOverflow { message }
                    }
                }
            }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        var only = assertThat(data).extractingByKey("updateFilmRentalRateGuarded", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmUpdateFailed");
        only.containsEntry("message", "The film could not be updated");
    }

    @Test
    void updateFilmRentalRate_replacementCostOverflow_redacts() {
        // This carrier's union holds only the rental-rate type, and the failing statement does not
        // name rental_rate, so no mapping claims the throw and the field redacts.
        graphql.ExecutionResult result = executeRaw("""
            mutation {
                updateFilmRentalRate(in: { filmId: 1, replacementCost: 100000 }) {
                    film { filmId }
                    errors { __typename }
                }
            }
            """);
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(error -> assertThat(error.getMessage())
                .startsWith("An error occurred. Reference: ")
                .doesNotContain("replacement_cost"));
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("updateFilmRentalRate", null);
    }

    // ===== Mutable-bean payload shape end-to-end =====
    //
    // submitSetterShapeFilmReview returns a SetterShapeFilmReviewPayload (no-arg ctor + setters,
    // and a getErrors() of its own). Graphitron never constructs it: the fetcher returns an
    // Outcome, the service's instance on success and the claimed errors on a throw, and the
    // payload's errors field reads the Outcome, never the class's getErrors().

    @Test
    @SuppressWarnings("unchecked")
    void submitSetterShapeFilmReview_validInput_returnsHappyPathPayload() {
        Map<String, Object> data = execute("""
            mutation {
                submitSetterShapeFilmReview(filmId: 42, rating: 5) { reviewId errors { __typename } }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSetterShapeFilmReview", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSetterShapeFilmReview_invalidRating_routesThroughBadRatingErrorType() {
        // The bad-rating throwable is claimed into the Outcome's error arm, which errors reads;
        // reviewId reads null on that arm.
        Map<String, Object> data = execute("""
            mutation {
                submitSetterShapeFilmReview(filmId: 1, rating: 11) {
                    reviewId
                    errors {
                        __typename
                        ... on FilmReviewBadRating { path message }
                        ... on FilmReviewMissingFilm { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSetterShapeFilmReview", as(MAP));
        payload.containsEntry("reviewId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewBadRating");
        only.containsEntry("message", "rating must be in [1, 10]; got 11");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSetterShapeFilmReview_backingClassHasErrorsAccessor_claimedThrowIsTypedData() {
        // The payload class has getErrors(), and the channel wins over it: a claimed throw arrives
        // as a typed entry under errors, not as a redacted top-level error (execute asserts none).
        Map<String, Object> data = execute("""
            mutation {
                submitSetterShapeFilmReview(filmId: 1, rating: 0) {
                    errors { __typename ... on FilmReviewBadRating { message } }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSetterShapeFilmReview", as(MAP));
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewBadRating");
        only.containsEntry("message", "rating must be in [1, 10]; got 0");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSetterShapeFilmReview_accessorPopulatedOnSuccess_isNotRead() {
        // The service fills the payload's getErrors() on success; Graphitron does not read it, so
        // errors is null on the wire while the data field reads the service's value.
        Map<String, Object> data = execute("""
            mutation {
                submitSetterShapeFilmReviewWithErrors(filmId: 42, rating: 5) {
                    reviewId
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSetterShapeFilmReviewWithErrors", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    // ===== A single @error type as the errors field's element end-to-end =====
    //
    // SingleErrorFilmReviewPayload.errors lists FilmReviewBadRating directly, with no union. It is
    // an error channel all the same: the claimed throw arrives under errors as data.

    @Test
    @SuppressWarnings("unchecked")
    void submitSingleErrorFilmReview_invalidRating_isTypedDataUnderErrors() {
        Map<String, Object> data = execute("""
            mutation {
                submitSingleErrorFilmReview(filmId: 1, rating: 11) {
                    reviewId
                    errors { path message }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSingleErrorFilmReview", as(MAP));
        payload.containsEntry("reviewId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("message", "rating must be in [1, 10]; got 11");
        only.containsEntry("path", List.of("submitSingleErrorFilmReview"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSingleErrorFilmReview_validInput_returnsData() {
        Map<String, Object> data = execute("""
            mutation {
                submitSingleErrorFilmReview(filmId: 42, rating: 5) { reviewId errors { message } }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitSingleErrorFilmReview", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    // ===== @field(name:) on a setter-shape payload end-to-end =====
    //
    // submitFieldRenamedSetterShapeFilmReview returns a FieldRenamedSetterShapeFilmReviewPayload
    // whose Java member names (reviewIdentifier / problems) diverge from the SDL field names
    // (reviewId / errors). @field(name:) bridges the divergence for the data field's read. The
    // error path proves the claimed throw lands on errors and the data field reads null.

    @Test
    @SuppressWarnings("unchecked")
    void submitFieldRenamedSetterShapeFilmReview_validInput_returnsHappyPathPayload() {
        Map<String, Object> data = execute("""
            mutation {
                submitFieldRenamedSetterShapeFilmReview(filmId: 42, rating: 5) { reviewId errors { __typename } }
            }
            """);
        var payload = assertThat(data)
            .extractingByKey("submitFieldRenamedSetterShapeFilmReview", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFieldRenamedSetterShapeFilmReview_invalidRating_errorOnErrorsFieldDataDefaulted() {
        // The bad-rating throwable lands on `errors` through the Outcome's error arm, and
        // `reviewId` reads null on that arm.
        Map<String, Object> data = execute("""
            mutation {
                submitFieldRenamedSetterShapeFilmReview(filmId: 1, rating: 11) {
                    reviewId
                    errors {
                        __typename
                        ... on FilmReviewBadRating { path message }
                        ... on FilmReviewMissingFilm { path message }
                    }
                }
            }
            """);
        var payload = assertThat(data)
            .extractingByKey("submitFieldRenamedSetterShapeFilmReview", as(MAP));
        payload.containsEntry("reviewId", null);
        var only = payload.extractingByKey("errors", as(list(Map.class)))
            .hasSize(1)
            .element(0, as(MAP));
        only.containsEntry("__typename", "FilmReviewBadRating");
        only.containsEntry("message", "rating must be in [1, 10]; got 11");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewWithDetails_routesThroughInstantiatedInputBean() {
        // Execution-tier proof: GraphQL mutation hands an input-object map to the fetcher,
        // which routes it through createFilmReviewDetails (record canonical-ctor instantiation
        // + recursive createFilmReviewTagList for the nested list). The service body reads the
        // typed bean's scalar fields and computes reviewId = rating * 10000 + filmId; if the
        // helper failed to populate, the body would NullPointerException on autoboxing. The
        // nested-list helper is exercised by passing two tags; the service ignores them, but
        // exercising the recursive helper at runtime pins the createFilmReviewTagList emit path.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewWithDetails(details: {
                    filmId: 42, rating: 5, comment: "ok",
                    tags: [{ name: "good", weight: 1 }, { name: "fast", weight: 2 }]
                }) {
                    reviewId
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewWithDetails", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitGroupedReview_flattensTheGroupOntoTheBean() {
        // Execution-tier proof for grouping inputs, every arm in one shape. Neither `assessment` nor
        // the `remark` inside it names a component of FilmReviewGrouped, so both are descended and
        // rating/comment land on the flat components; `headline` does name one, so it still arrives
        // as a nested bean. If the descent failed, rating and comment would come back null while the
        // build stayed green, which is exactly the defect this shape exists to catch.
        Map<String, Object> present = execute("""
            mutation {
                submitGroupedReview(in: {
                    filmId: 42,
                    assessment: { rating: 5, remark: { comment: "ok" } },
                    headline: { name: "great", weight: 3 }
                })
            }
            """);
        assertThat(present).containsEntry("submitGroupedReview",
            "filmId=42,rating=5,comment=ok,headline=great");

        // An absent group leaves every field hoisted out of it null — the same outcome omitting
        // those fields at the top level of a flat input already produces. The descent must bind an
        // empty map rather than dereference a missing one.
        Map<String, Object> absent = execute("""
            mutation {
                submitGroupedReview(in: { filmId: 42 })
            }
            """);
        assertThat(absent).containsEntry("submitGroupedReview",
            "filmId=42,rating=null,comment=null,headline=null");

        // A present outer group with the inner one absent: the empty-map default has to hold per
        // level, not just at the root, so `rating` binds while `comment` stays null. This is the arm
        // that fails if the deeper descent reads through a null parent instead of an empty map.
        Map<String, Object> innerAbsent = execute("""
            mutation {
                submitGroupedReview(in: { filmId: 42, assessment: { rating: 5 } })
            }
            """);
        assertThat(innerAbsent).containsEntry("submitGroupedReview",
            "filmId=42,rating=5,comment=null,headline=null");

        // An explicitly-null group is the same outcome as an absent one: a bean member has only a
        // value, so there is no omitted-versus-null tri-state to preserve on this axis.
        Map<String, Object> explicitNull = execute("""
            mutation {
                submitGroupedReview(in: { filmId: 42, assessment: null })
            }
            """);
        assertThat(explicitNull).containsEntry("submitGroupedReview",
            "filmId=42,rating=null,comment=null,headline=null");
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitFilmReviewSummary_routesThroughFieldRenamedRecordBean() {
        // Execution-tier proof: the SDL input fields filmId/rating diverge from the record
        // components film/stars, bridged by @field(name:). The fetcher must read env.getArgument by
        // the SDL field name (filmId/rating) and bind positionally to the canonical constructor
        // FilmReviewSummary(film, stars). If @field were ignored, classification would reject (no
        // component matches filmId/rating); if the binding mis-positioned, reviewId would differ.
        // The round-trip delegates to submit(), computing reviewId = stars * 10000 + film.
        Map<String, Object> data = execute("""
            mutation {
                submitFilmReviewSummary(summary: { filmId: 42, rating: 5 }) {
                    reviewId
                    errors { __typename }
                }
            }
            """);
        var payload = assertThat(data).extractingByKey("submitFilmReviewSummary", as(MAP));
        payload.containsEntry("reviewId", 50042);
        payload.containsEntry("errors", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSubjects_returnsDiscriminatorPerRow() {
        // Composite-shared-key joined-table fixture. Subject exposes its discriminator
        // (subjectKind) as a plain interface field; with no inline fragment no detail join fires, so
        // this exercises the base projection (shared-key subjectId / subjectKind off the base, the
        // inherited displayName off the base aliased as the field name) and the WHERE IN filter in
        // isolation. init.sql seeds two APP subjects then two PERSON subjects (ordered by id).
        Map<String, Object> data = execute("{ allSubjects { subjectId subjectKind displayName } }");
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allSubjects");
        assertThat(items).hasSize(4);
        assertThat(items).extracting(i -> i.get("subjectKind"))
            .containsExactly("APP", "APP", "PERSON", "PERSON");
        assertThat(items).extracting(i -> i.get("displayName"))
            .containsExactly("Billing service", "Reporting service", "Ada Lovelace", "Alan Turing");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSubjects_inlineFragmentDetail_joinsWithoutAmbiguousColumn() {
        // Composite case. Each concrete
        // type declares its own detail @table (jti_app_account / jti_person); the interface fetcher
        // LEFT JOINs each detail table on the composite child->parent key, gated by the discriminator
        // value, and projects the participant's detail-exclusive column off the detail alias. The
        // discriminator qualification stress carries over: subject_kind is re-declared on the detail
        // tables via the composite key, so a bare discriminator reference in the SELECT projection,
        // the LEFT JOIN ON-clause, or the WHERE filter makes PostgreSQL reject the query as ambiguous
        // once the join fires. execute() asserts no GraphQL errors, so reaching the data assertions
        // already proves the ambiguous-column failure is gone. The detail value is non-null for
        // matching discriminator rows and null for the others (the LEFT JOIN is discriminator-gated).
        Map<String, Object> data = execute("""
            { allSubjects {
                __typename
                subjectKind
                ... on AppAccount { clientId }
                ... on Person { fullName }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allSubjects");
        assertThat(items).hasSize(4);

        var apps = items.stream().filter(i -> "AppAccount".equals(i.get("__typename"))).toList();
        assertThat(apps).hasSize(2);
        assertThat(apps).extracting(i -> i.get("clientId"))
            .containsExactlyInAnyOrder("billing-client-001", "reporting-client-002");
        assertThat(apps).allSatisfy(i ->
            assertThat(i.get("fullName")).as("Person-only field is null on AppAccount rows").isNull());

        var persons = items.stream().filter(i -> "Person".equals(i.get("__typename"))).toList();
        assertThat(persons).hasSize(2);
        assertThat(persons).extracting(i -> i.get("fullName"))
            .containsExactlyInAnyOrder("Ada Lovelace (full)", "Alan Turing (full)");
        assertThat(persons).allSatisfy(i ->
            assertThat(i.get("clientId")).as("AppAccount-only field is null on Person rows").isNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSubjects_discriminatorFieldInsideFragment_routesViaSyntheticAlias() {
        // Regression: the discriminator field (subjectKind) selected INSIDE an inline fragment,
        // alongside a cross-table detail field. The interface exposes subjectKind as a queryable field,
        // so the participant $project projects the real subject_kind column; without a synthetic routing
        // alias the discriminated TypeResolver's bare read of "subject_kind" matches both that projection
        // and the routing copy ("Ambiguous match found", resolved by luck). The routing copy is
        // projected as "__discriminator__" and the TypeResolver reads that alias, so routing is
        // unambiguous and the user-facing subjectKind field still resolves from its own column.
        Map<String, Object> data = execute("""
            { allSubjects {
                subjectId
                ... on AppAccount { subjectKind clientId }
                ... on Person     { subjectKind fullName }
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allSubjects");
        assertThat(items).hasSize(4);

        var apps = items.stream().filter(i -> "billing-client-001".equals(i.get("clientId"))
            || "reporting-client-002".equals(i.get("clientId"))).toList();
        assertThat(apps).hasSize(2);
        // The user-facing discriminator field resolves correctly for the routed type.
        assertThat(apps).allSatisfy(i -> assertThat(i.get("subjectKind")).isEqualTo("APP"));

        var persons = items.stream().filter(i -> "Ada Lovelace (full)".equals(i.get("fullName"))
            || "Alan Turing (full)".equals(i.get("fullName"))).toList();
        assertThat(persons).hasSize(2);
        assertThat(persons).allSatisfy(i -> assertThat(i.get("subjectKind")).isEqualTo("PERSON"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allParties_joinedTableInheritance_routesAndProjectsPerParticipantTable() {
        // Acceptance gate (single-column shared-PK fixture). Party is first-class discriminated
        // joined-table inheritance: each participant declares its OWN detail @table and its inherited
        // displayName via @reference back to the base. The root reads a page of party, then looks
        // each participant on the page up on its detail table: three statements. Correctness is a
        // runtime property (key orientation, discriminator gating, a base row with no detail row), so
        // execute() carrying no errors plus the per-row assertions below are the proof.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { allParties {
                __typename
                partyId
                displayName
                ... on Individual { birthDate }
                ... on Company { orgNumber }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the page, Individual's lookup and Company's").isEqualTo(3);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allParties");
        assertThat(items).hasSize(3);

        var grace = items.stream().filter(i -> Integer.valueOf(1).equals(i.get("partyId"))).findFirst().orElseThrow();
        assertThat(grace.get("__typename")).isEqualTo("Individual");
        assertThat(grace.get("displayName")).as("inherited base field resolves off the base").isEqualTo("Grace Hopper");
        assertThat(grace.get("birthDate")).asString().startsWith("1906");
        assertThat(grace.get("orgNumber")).as("the sibling participant's own column is absent on Individual rows").isNull();

        var sikt = items.stream().filter(i -> Integer.valueOf(2).equals(i.get("partyId"))).findFirst().orElseThrow();
        assertThat(sikt.get("__typename")).isEqualTo("Company");
        assertThat(sikt.get("displayName")).isEqualTo("Sikt");
        assertThat(sikt.get("orgNumber")).isEqualTo("NO-919477822");
        assertThat(sikt.get("birthDate")).as("the sibling participant's own column is absent on Company rows").isNull();

        // The INDIVIDUAL base row with no matching party_individual detail row still routes
        // correctly and resolves its base fields, with the detail column NULL.
        var detached = items.stream().filter(i -> Integer.valueOf(3).equals(i.get("partyId"))).findFirst().orElseThrow();
        assertThat(detached.get("__typename")).isEqualTo("Individual");
        assertThat(detached.get("displayName")).isEqualTo("Detached Individual");
        assertThat(detached.get("birthDate")).as("no detail row, so the detail column is NULL").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void happenings_twoParticipantsOnOneDetailTableAndADeclaredJoinEachReadTheirOwnRows() {
        // Happening's participants: HappeningNote and HappeningMinutes both on jti_event_note, both
        // selecting its note, and HappeningFlag on jti_event_flag over its declared join. Each with
        // rows on the page is looked up once, and a note is read only for the participant whose kind
        // its row carries.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { happenings {
                __typename
                eventId
                title
                ... on HappeningNote { note }
                ... on HappeningMinutes { note }
                ... on HappeningFlag { flagged }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the page and one lookup per participant on it").isEqualTo(4);
        var byId = ((List<Map<String, Object>>) data.get("happenings")).stream()
            .collect(java.util.stream.Collectors.toMap(i -> (Integer) i.get("eventId"), i -> i));
        assertThat(byId).containsOnlyKeys(1, 4, 6, 7);
        assertThat(byId.get(1)).containsEntry("__typename", "HappeningNote").containsEntry("note", "Agenda first");
        assertThat(byId.get(4)).containsEntry("__typename", "HappeningNote").containsEntry("note", null);
        assertThat(byId.get(6)).containsEntry("__typename", "HappeningMinutes").containsEntry("title", "Minutes of kickoff")
            .containsEntry("note", "Decisions recorded");
        assertThat(byId.get(7)).containsEntry("__typename", "HappeningFlag").containsEntry("title", "Flagged launch")
            .containsEntry("flagged", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void happenings_aConditionArgumentNarrowsThePageAndTheLookupsFollowIt() {
        // The @condition argument narrows the page; only the participant left on it is looked up.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { happenings(titlePrefix: "Minutes") {
                __typename
                eventId
                ... on HappeningNote { note }
                ... on HappeningMinutes { note }
                ... on HappeningFlag { flagged }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the page and HappeningMinutes' lookup").isEqualTo(2);
        assertThat((List<Map<String, Object>>) data.get("happenings")).singleElement()
            .satisfies(i -> assertThat(i).containsEntry("__typename", "HappeningMinutes").containsEntry("eventId", 6)
                .containsEntry("note", "Decisions recorded"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void entries_aBaseRowReachesOnlyTheDetailRowThatSpecialisesIt() {
        // jti_entry holds entry_no 1 as an ALPHA and a BETA row; jti_entry_detail holds entry_no 1 for
        // ALPHA only. The BETA row with entry_no 1 has no detail row, though one shares its entry_no.
        Map<String, Object> data = execute("""
            { entries {
                __typename
                entryNo
                label
                ... on EntryAlpha { detail }
                ... on EntryBeta { detail }
            } }
            """);
        var byLabel = ((List<Map<String, Object>>) data.get("entries")).stream()
            .collect(java.util.stream.Collectors.toMap(i -> (String) i.get("label"), i -> i));
        assertThat(byLabel.get("first alpha")).containsEntry("__typename", "EntryAlpha").containsEntry("detail", "alpha detail");
        assertThat(byLabel.get("first beta")).containsEntry("__typename", "EntryBeta").containsEntry("entryNo", 1)
            .containsEntry("detail", null);
        assertThat(byLabel.get("second beta")).containsEntry("__typename", "EntryBeta").containsEntry("detail", "beta detail");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allEvents_aParticipantsOwnRowAnswersConstructNodeIdExternalAndReferenceFields() {
        // Every one of these is read off EventNote's own row, looked up after the page: a stub its
        // language_id fills, an id its event_id encodes, a helper over its note, the base's title over
        // a join hop carrying a condition, and a stream a condition reaches off jti_event_note.
        Map<String, Object> data = execute("""
            { allEvents {
                eventId
                ... on EventNote { language { languageId } noteRef noteLength kickoffTitle streamName }
            } }
            """);
        var byId = ((List<Map<String, Object>>) data.get("allEvents")).stream()
            .collect(java.util.stream.Collectors.toMap(i -> (Integer) i.get("eventId"), i -> i));
        assertNoteFields(byId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_aParticipantsOwnRowAnswersTheSameFieldsUnderAChildConnection() {
        Map<String, Object> data = execute("""
            { eventStreams { events { nodes {
                eventId
                ... on EventNote { language { languageId } noteRef noteLength kickoffTitle streamName }
            } } } }
            """);
        var byId = new java.util.HashMap<Integer, Map<String, Object>>();
        for (var stream : (List<Map<String, Object>>) data.get("eventStreams")) {
            for (var node : (List<Map<String, Object>>) ((Map<String, Object>) stream.get("events")).get("nodes")) {
                byId.put((Integer) node.get("eventId"), node);
            }
        }
        assertNoteFields(byId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_aJoinedTableChildConnectionReadsInItsDefaultOrder() {
        // Planning's events by title descending, against their key's order: Retro (plain), Launch (a
        // badge), Kickoff (a note), each answering its own participant's fields after the page.
        Map<String, Object> data = execute("""
            { eventStreams { streamName eventsByTitle { nodes {
                __typename
                title
                ... on EventNote { note }
                ... on EventBadge { badge }
            } } } }
            """);
        var planning = ((List<Map<String, Object>>) data.get("eventStreams")).stream()
            .filter(s -> "Planning".equals(s.get("streamName"))).findFirst().orElseThrow();
        var nodes = (List<Map<String, Object>>) ((Map<String, Object>) planning.get("eventsByTitle")).get("nodes");
        assertThat(nodes).extracting(n -> n.get("title")).containsExactly("Retro", "Launch", "Kickoff");
        assertThat(nodes.get(1)).containsEntry("badge", "gold");
        assertThat(nodes.get(2)).containsEntry("note", "Agenda first");
    }

    private static void assertNoteFields(Map<Integer, Map<String, Object>> byId) {
        assertThat(byId.get(1))
            .containsEntry("language", Map.of("languageId", 2))
            .containsEntry("noteRef", no.sikt.graphitron.generated.util.NodeIdEncoder.encode("EventNoteRef", 1))
            .containsEntry("noteLength", 12)
            .containsEntry("kickoffTitle", "Kickoff")
            .containsEntry("streamName", "Planning");
        assertThat(byId.get(4)).as("a note with no note row: its id is its key, which the page row carries")
            .containsEntry("language", null)
            .containsEntry("noteRef", no.sikt.graphitron.generated.util.NodeIdEncoder.encode("EventNoteRef", 4))
            .containsEntry("noteLength", null)
            .containsEntry("kickoffTitle", null)
            .containsEntry("streamName", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allEvents_looksUpEachDetailParticipantOnThePageOnce() {
        // Event's participants: EventPlain on jti_event itself, EventNote and EventBadge on detail
        // tables joined by keys beyond their own primary key. The page reads jti_event, the row of a
        // kind no participant states (ARCHIVED) left off; EventNote and EventBadge are each looked up
        // once after it. Event 4 is a NOTE with no note row: it still routes and answers eventId and
        // title off the page row, its note null.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { allEvents {
                __typename
                eventId
                title
                ... on EventNote { note }
                ... on EventBadge { badge }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the page, EventNote's lookup and EventBadge's").isEqualTo(3);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allEvents");
        assertThat(items).extracting(i -> i.get("eventId")).containsExactlyInAnyOrder(1, 2, 3, 4);
        var byId = items.stream().collect(java.util.stream.Collectors.toMap(i -> (Integer) i.get("eventId"), i -> i));
        assertThat(byId.get(1)).containsEntry("__typename", "EventNote").containsEntry("title", "Kickoff")
            .containsEntry("note", "Agenda first");
        assertThat(byId.get(2)).containsEntry("__typename", "EventBadge").containsEntry("title", "Launch")
            .containsEntry("badge", "gold");
        assertThat(byId.get(3)).containsEntry("__typename", "EventPlain").containsEntry("title", "Retro");
        assertThat(byId.get(4)).containsEntry("__typename", "EventNote").containsEntry("title", "Detached note")
            .containsEntry("note", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allEvents_aSelectionThePageAnswersRunsOneStatement() {
        // Every selected field is read off the page row: the shared ones and each participant's
        // title through its join. No participant is looked up.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ allEvents { __typename eventId title } }");
        assertThat(QUERY_COUNT.get()).isEqualTo(1);
        assertThat((List<Map<String, Object>>) data.get("allEvents"))
            .extracting(i -> i.get("title")).containsExactlyInAnyOrder("Kickoff", "Launch", "Retro", "Detached note");
    }

    @Test
    @SuppressWarnings("unchecked")
    void allEventsConnection_pagesTheBaseAndLooksUpEachPage() {
        // Two pages of two: the first holds events 1 and 2, a NOTE and a BADGE, so both are looked
        // up; the second holds 3 and 4, a PLAIN and the NOTE with no note row, so only EventNote is.
        QUERY_COUNT.set(0);
        Map<String, Object> first = execute("""
            { allEventsConnection(first: 2) {
                edges { cursor node { __typename eventId ... on EventNote { note } ... on EventBadge { badge } } }
                pageInfo { hasNextPage endCursor }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the page, EventNote's lookup and EventBadge's").isEqualTo(3);
        var connection = (Map<String, Object>) first.get("allEventsConnection");
        var edges = (List<Map<String, Object>>) connection.get("edges");
        assertThat(edges).extracting(e -> ((Map<String, Object>) e.get("node")).get("eventId")).containsExactly(1, 2);
        assertThat((Map<String, Object>) edges.get(0).get("node")).containsEntry("note", "Agenda first");
        assertThat((Map<String, Object>) edges.get(1).get("node")).containsEntry("badge", "gold");
        var pageInfo = (Map<String, Object>) connection.get("pageInfo");
        assertThat(pageInfo.get("hasNextPage")).isEqualTo(true);

        QUERY_COUNT.set(0);
        Map<String, Object> second = execute("""
            { allEventsConnection(first: 2, after: "%s") {
                edges { node { __typename eventId ... on EventNote { note } ... on EventBadge { badge } } }
                pageInfo { hasNextPage }
            } }
            """.formatted(pageInfo.get("endCursor")));
        assertThat(QUERY_COUNT.get()).as("the page and EventNote's lookup").isEqualTo(2);
        var secondConnection = (Map<String, Object>) second.get("allEventsConnection");
        var nodes = ((List<Map<String, Object>>) secondConnection.get("edges")).stream()
            .map(e -> (Map<String, Object>) e.get("node")).toList();
        assertThat(nodes).extracting(n -> n.get("__typename")).containsExactly("EventPlain", "EventNote");
        assertThat(nodes.get(1)).containsEntry("eventId", 4).containsEntry("note", null);
        assertThat(((Map<String, Object>) secondConnection.get("pageInfo")).get("hasNextPage")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_pageEveryStreamsEventsInOneStatementAndLookEachParticipantUpOnce() {
        // Three streams, each paging its own events: stream 1's first page of two holds a NOTE and a
        // BADGE, stream 2's its NOTE with no note row (its ARCHIVED row is no participant's), stream 3's
        // nothing. One statement for the streams, one keyed page for all three, and one lookup each for
        // EventNote and EventBadge across every stream's page.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { eventStreams {
                streamId
                events(first: 2) {
                    edges { node { __typename eventId title ... on EventNote { note } ... on EventBadge { badge } } }
                    pageInfo { hasNextPage }
                }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the streams, the keyed page, EventNote's lookup and EventBadge's")
            .isEqualTo(4);
        var byStream = ((List<Map<String, Object>>) data.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> (Map<String, Object>) s.get("events")));
        Function<Integer, List<Map<String, Object>>> nodes = stream -> ((List<Map<String, Object>>)
            byStream.get(stream).get("edges")).stream().map(e -> (Map<String, Object>) e.get("node")).toList();
        assertThat(nodes.apply(1)).extracting(n -> n.get("eventId")).containsExactly(1, 2);
        assertThat(nodes.apply(1).get(0)).containsEntry("__typename", "EventNote").containsEntry("note", "Agenda first")
            .containsEntry("title", "Kickoff");
        assertThat(nodes.apply(1).get(1)).containsEntry("__typename", "EventBadge").containsEntry("badge", "gold");
        assertThat(((Map<String, Object>) byStream.get(1).get("pageInfo")).get("hasNextPage")).isEqualTo(true);
        assertThat(nodes.apply(2)).extracting(n -> n.get("eventId")).containsExactly(4);
        assertThat(nodes.apply(2).get(0)).containsEntry("note", null);
        assertThat(((Map<String, Object>) byStream.get(2).get("pageInfo")).get("hasNextPage")).isEqualTo(false);
        assertThat(nodes.apply(3)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_countEveryStreamsEventsInOneStatement() {
        // Each stream's totalCount reads its slot of one count grouped by stream: stream 1 holds three
        // events, stream 2 one a participant states, stream 3 none. A page reading only PLAIN events'
        // fields looks no participant up.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { eventStreams { streamId events(first: 1) { totalCount edges { node { eventId } } } } }
            """);
        assertThat(QUERY_COUNT.get()).as("the streams, the keyed page and the grouped count").isEqualTo(3);
        var counts = ((List<Map<String, Object>>) data.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> ((Map<String, Object>) s.get("events")).get("totalCount")));
        assertThat(counts).containsEntry(1, 3).containsEntry(2, 1).containsEntry(3, 0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_seekEachStreamPastItsCursor() {
        Map<String, Object> first = execute("""
            { eventStreams { streamId events(first: 2) { pageInfo { endCursor } } } }
            """);
        var cursor = ((List<Map<String, Object>>) first.get("eventStreams")).stream()
            .filter(s -> Integer.valueOf(1).equals(s.get("streamId")))
            .map(s -> ((Map<String, Object>) ((Map<String, Object>) s.get("events")).get("pageInfo")).get("endCursor"))
            .findFirst().orElseThrow();
        Map<String, Object> second = execute("""
            { eventStreams { streamId events(first: 2, after: "%s") { edges { node { eventId } } } } }
            """.formatted(cursor));
        var ids = ((List<Map<String, Object>>) second.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> ((List<Map<String, Object>>) ((Map<String, Object>) s.get("events"))
                .get("edges")).stream().map(e -> ((Map<String, Object>) e.get("node")).get("eventId")).toList()));
        assertThat(ids.get(1)).as("stream 1 past its second event").containsExactly(3);
        assertThat(ids.get(2)).as("stream 2 past the same cursor").containsExactly(4);
        assertThat(ids.get(3)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_filterEachStreamsPageAndCountByTheFieldsOwnCondition() {
        // EventStream.eventsTitled's own @condition drops the PLAIN events inside each stream's page and
        // its count: stream 1 keeps its NOTE and BADGE, stream 2 its NOTE, stream 3 nothing. One
        // statement for the streams, one keyed page for all three, one grouped count.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { eventStreams { streamId eventsTitled { totalCount edges { node { eventId } } } } }
            """);
        assertThat(QUERY_COUNT.get()).as("the streams, the keyed page and the grouped count").isEqualTo(3);
        var byStream = titledByStream(data, "eventsTitled");
        assertThat(byStream.get(1)).containsExactly(1, 2);
        assertThat(byStream.get(2)).containsExactly(4);
        assertThat(byStream.get(3)).isEmpty();
        var counts = ((List<Map<String, Object>>) data.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> ((Map<String, Object>) s.get("eventsTitled")).get("totalCount")));
        assertThat(counts).containsEntry(1, 2).containsEntry(2, 1).containsEntry(3, 0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_filterEachStreamsPageByAnArgumentsAnInputFieldsAndAPathsCondition() {
        // An argument's @condition, an input field's, and one on the note row a path from the event
        // reaches, each called on jti_event inside every stream's page beside the field's own.
        Map<String, Object> prefixed = execute("""
            { eventStreams { streamId eventsTitled(titlePrefix: "L") { totalCount edges { node { eventId } } } } }
            """);
        assertThat(titledByStream(prefixed, "eventsTitled")).containsEntry(1, List.of(2)).containsEntry(2, List.of())
            .containsEntry(3, List.of());
        var counts = ((List<Map<String, Object>>) prefixed.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> ((Map<String, Object>) s.get("eventsTitled")).get("totalCount")));
        assertThat(counts).as("each count under the argument's condition").containsEntry(1, 1).containsEntry(2, 0);
        Map<String, Object> filtered = execute("""
            { eventStreams { streamId eventsTitled(filter: {titlePrefix: "D"}) { edges { node { eventId } } } } }
            """);
        assertThat(titledByStream(filtered, "eventsTitled")).containsEntry(1, List.of()).containsEntry(2, List.of(4));
        Map<String, Object> noted = execute("""
            { eventStreams { streamId eventsTitled(notePrefix: "Agenda") { edges { node { eventId } } } } }
            """);
        assertThat(titledByStream(noted, "eventsTitled")).as("event 4, a NOTE with no note row, reaches none")
            .containsEntry(1, List.of(1)).containsEntry(2, List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventStreams_readEachAliasWithItsOwnArguments() {
        // Two aliases of one field with different arguments are two loaders, each batching every
        // stream under its own arguments: one keyed page each.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("""
            { eventStreams {
                streamId
                k: eventsTitled(titlePrefix: "K") { edges { node { eventId } } }
                l: eventsTitled(titlePrefix: "L") { edges { node { eventId } } }
            } }
            """);
        assertThat(QUERY_COUNT.get()).as("the streams and one keyed page per alias").isEqualTo(3);
        assertThat(titledByStream(data, "k")).containsEntry(1, List.of(1)).containsEntry(2, List.of());
        assertThat(titledByStream(data, "l")).containsEntry(1, List.of(2)).containsEntry(2, List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventsTitled_filtersTheRootPageByAnArgumentsAndAnInputFieldsCondition() {
        // At the root an argument's and an input field's @condition land on jti_event and are called
        // there; with neither, every event a participant states, the ARCHIVED one left out.
        QUERY_COUNT.set(0);
        Map<String, Object> prefixed = execute("{ eventsTitled(titlePrefix: \"K\") { eventId } }");
        assertThat(QUERY_COUNT.get()).as("the page alone").isEqualTo(1);
        assertThat((List<Map<String, Object>>) prefixed.get("eventsTitled")).extracting(e -> e.get("eventId"))
            .containsExactly(1);
        Map<String, Object> filtered = execute("{ eventsTitled(filter: {titlePrefix: \"D\"}) { eventId } }");
        assertThat((List<Map<String, Object>>) filtered.get("eventsTitled")).extracting(e -> e.get("eventId"))
            .containsExactly(4);
        Map<String, Object> all = execute("{ eventsTitled { eventId } }");
        assertThat((List<Map<String, Object>>) all.get("eventsTitled")).extracting(e -> e.get("eventId"))
            .containsExactlyInAnyOrder(1, 2, 3, 4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void partiesWhere_filtersTheRootPageByTheFieldsOwnConditionOnTheSharedTable() {
        // Query.partiesWhere's own @condition is called once, on party, though the root also binds
        // party_individual and party_company: Sikt, the company, is left out of the page. Its
        // argument's @condition is called beside it.
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ partiesWhere { partyId displayName } }");
        assertThat(QUERY_COUNT.get()).as("the page alone, every selected field on the page row").isEqualTo(1);
        assertThat((List<Map<String, Object>>) data.get("partiesWhere")).extracting(p -> p.get("partyId"))
            .containsExactlyInAnyOrder(1, 3);
        Map<String, Object> prefixed = execute("{ partiesWhere(namePrefix: \"D\") { partyId } }");
        assertThat((List<Map<String, Object>>) prefixed.get("partiesWhere")).extracting(p -> p.get("partyId"))
            .containsExactly(3);
        Map<String, Object> company = execute("{ partiesWhere(namePrefix: \"S\") { partyId } }");
        assertThat((List<Map<String, Object>>) company.get("partiesWhere"))
            .as("the company the field's own condition leaves out, whatever the argument admits").isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void partyCircles_filterEachCirclesMembersByTheFieldsOwnAndAnArgumentsCondition() {
        // PartyCircle.members is a list of the joined-table Party interface under a parent, which
        // the schema walk reads in one batched statement for every circle. Its own @condition and
        // its argument's are called on party: circle 1 holds Grace Hopper and Sikt, and Sikt, the
        // company, is left out; circle 2 holds the detached individual; circle 3 none.
        Map<String, Object> data = execute("""
            { partyCircles { circleId members { __typename partyId displayName ... on Individual { birthDate } } } }
            """);
        var byCircle = membersByCircle(data);
        assertThat(byCircle.get(1)).as("Sikt, party 2, is a company the field's condition excludes")
            .containsExactly(1);
        assertThat(byCircle.get(2)).containsExactly(3);
        assertThat(byCircle.get(3)).isEmpty();
        var grace = ((List<Map<String, Object>>) data.get("partyCircles")).stream()
            .filter(c -> Integer.valueOf(1).equals(c.get("circleId")))
            .flatMap(c -> ((List<Map<String, Object>>) c.get("members")).stream()).findFirst().orElseThrow();
        assertThat(grace.get("__typename")).isEqualTo("Individual");
        assertThat(grace.get("displayName")).isEqualTo("Grace Hopper");
        assertThat(grace.get("birthDate")).asString().startsWith("1906");

        Map<String, Object> prefixed = execute("{ partyCircles { circleId members(namePrefix: \"D\") { partyId } } }");
        assertThat(membersByCircle(prefixed)).containsEntry(1, List.of()).containsEntry(2, List.of(3))
            .containsEntry(3, List.of());
        Map<String, Object> company = execute("{ partyCircles { circleId members(namePrefix: \"S\") { partyId } } }");
        assertThat(membersByCircle(company)).as("Sikt matches the argument, and the field's condition still excludes it")
            .containsEntry(1, List.of()).containsEntry(2, List.of());
    }

    /** Each circle's member ids, by circle. */
    @SuppressWarnings("unchecked")
    private static Map<Integer, List<Object>> membersByCircle(Map<String, Object> data) {
        return ((List<Map<String, Object>>) data.get("partyCircles")).stream().collect(Collectors.toMap(
            c -> (Integer) c.get("circleId"), c -> ((List<Map<String, Object>>) c.get("members")).stream()
                .map(m -> m.get("partyId")).toList()));
    }

    /** Each stream's event ids under {@code key}, a connection of {@code eventStreams}, by stream. */
    @SuppressWarnings("unchecked")
    private static Map<Integer, List<Object>> titledByStream(Map<String, Object> data, String key) {
        return ((List<Map<String, Object>>) data.get("eventStreams")).stream().collect(Collectors.toMap(
            s -> (Integer) s.get("streamId"), s -> ((List<Map<String, Object>>) ((Map<String, Object>) s.get(key))
                .get("edges")).stream().map(e -> ((Map<String, Object>) e.get("node")).get("eventId")).toList()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allEventsFaceted_countsTheBaseUnderItsKnownValuesAndAFacetReachedOnADetailTable() {
        // The eventKind facet counts jti_event under the page's known-value restriction: the ARCHIVED
        // row no participant states is on no page and in no bucket, and the buckets sum to totalCount.
        // The note facet is reached from jti_event through jti_event_note_event_fk: event 1's note row
        // is the one note, and event 4, a NOTE with no note row, reaches none.
        Map<String, Object> data = execute("""
            { allEventsFaceted {
                totalCount
                facets { eventKind { value count } note { value count } }
            } }
            """);
        var connection = (Map<String, Object>) data.get("allEventsFaceted");
        var facets = (Map<String, Object>) connection.get("facets");
        var kinds = (List<Map<String, Object>>) facets.get("eventKind");
        assertThat(kinds).extracting(b -> b.get("value"), b -> b.get("count"))
            .containsExactlyInAnyOrder(tuple("NOTE", 2), tuple("BADGE", 1), tuple("PLAIN", 1));
        assertThat(kinds.stream().mapToInt(b -> (Integer) b.get("count")).sum())
            .isEqualTo(connection.get("totalCount"));
        assertThat((List<Map<String, Object>>) facets.get("note")).extracting(b -> b.get("value"), b -> b.get("count"))
            .containsExactly(tuple("Agenda first", 1));

        // Filtering on a facet narrows the page and the other facet, and leaves its own buckets whole.
        Map<String, Object> notes = execute("""
            { allEventsFaceted(filter: { eventKind: ["NOTE"] }) {
                totalCount
                edges { node { eventId } }
                facets { eventKind { value count } note { value count } }
            } }
            """);
        var noted = (Map<String, Object>) notes.get("allEventsFaceted");
        assertThat(noted.get("totalCount")).isEqualTo(2);
        assertThat((List<Map<String, Object>>) noted.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("eventId")).containsExactlyInAnyOrder(1, 4);
        var notedFacets = (Map<String, Object>) noted.get("facets");
        assertThat((List<Map<String, Object>>) notedFacets.get("eventKind")).extracting(b -> b.get("value"))
            .containsExactlyInAnyOrder("NOTE", "BADGE", "PLAIN");
        assertThat((List<Map<String, Object>>) notedFacets.get("note")).extracting(b -> b.get("count"))
            .containsExactly(1);
        Map<String, Object> agenda = execute("""
            { allEventsFaceted(filter: { note: ["Agenda first"] }) { totalCount edges { node { eventId } } } }
            """);
        var agendaConnection = (Map<String, Object>) agenda.get("allEventsFaceted");
        assertThat(agendaConnection.get("totalCount")).isEqualTo(1);
        assertThat((List<Map<String, Object>>) agendaConnection.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("eventId")).containsExactly(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allIndividuals_standalone_resolvesInheritedFieldViaParentReference() {
        // Standalone use: the joined-table concrete type queried outside its interface. The
        // fetcher selects FROM party_individual; displayName (inherited, base-resident) resolves
        // through the parent @reference join back to party, while partyId / birthDate read directly
        // off the detail table. Regression guard for standalone inherited-field resolution.
        Map<String, Object> data = execute("""
            { allIndividuals {
                partyId
                displayName
                birthDate
            } }
            """);
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("allIndividuals");
        // FROM party_individual: only the one row with a detail row (Grace Hopper); the detached
        // INDIVIDUAL base row has no party_individual row and so is absent from the standalone query.
        assertThat(items).hasSize(1);
        var grace = items.get(0);
        assertThat(grace.get("partyId")).isEqualTo(1);
        assertThat(grace.get("displayName")).as("inherited field resolved via the parent reference join to party").isEqualTo("Grace Hopper");
        assertThat(grace.get("birthDate")).asString().startsWith("1906");
    }
    // ===== The insert shapes the store renders off the rows an insert wrote =====

    @Test
    @SuppressWarnings("unchecked")
    void insertShape_idPayloadField_encodesTheWrittenFilmsNodeId() {
        String title = "INSERT-ID-PAYLOAD-" + java.util.UUID.randomUUID();
        var result = executeRaw("""
            mutation { createFilmIdPayload(in: { title: "%s", languageId: 1 }) { id } }
            """.formatted(title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        String id = (String) ((Map<String, Object>) data.get("createFilmIdPayload")).get("id");
        Integer filmId = dsl.select(DSL.field("film_id", Integer.class)).from(DSL.table("film"))
            .where(DSL.field("title", String.class).eq(title)).fetchOne(0, Integer.class);
        assertThat(id).isEqualTo(no.sikt.graphitron.generated.util.NodeIdEncoder.encode("Film", filmId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void insertShape_twoDataFields_eachReadTheWrittenRow() {
        String title = "INSERT-TWICE-PAYLOAD-" + java.util.UUID.randomUUID();
        Map<String, Object> data = execute("""
            mutation { createFilmTwicePayload(in: { title: "%s", languageId: 1 }) { film { filmId title } again { filmId title } } }
            """.formatted(title));
        var payload = (Map<String, Object>) data.get("createFilmTwicePayload");
        assertThat((Map<String, Object>) payload.get("film")).containsEntry("title", title);
        assertThat(payload.get("again")).as("both fields read the one row written").isEqualTo(payload.get("film"));
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).eq(title)))
            .as("one statement, one row").isEqualTo(1);
    }

    @Test
    void insertShape_errorsOnlyPayload_writesAndAnswersNullErrors() {
        String title = "INSERT-ERRORS-PAYLOAD-" + java.util.UUID.randomUUID();
        var result = executeRaw("""
            mutation { createFilmErrorsPayload(in: { title: "%s", languageId: 1 }) { errors { __typename } } }
            """.formatted(title));
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).extractingByKey("createFilmErrorsPayload", as(MAP)).containsEntry("errors", null);
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title", String.class).eq(title)))
            .as("the write runs though the payload reads none of it").isEqualTo(1);
    }

    @Test
    void insertShape_errorsOnlyPayload_routesADatabaseFailureIntoItsErrors() {
        var result = executeRaw("""
            mutation { createFilmErrorsPayload(in: { title: "INSERT-ERRORS-FK", languageId: 99999 }) { errors { __typename } } }
            """);
        assertThat(result.getErrors()).as("top-level errors: %s", result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).extractingByKey("createFilmErrorsPayload", as(MAP))
            .extractingByKey("errors", as(list(Map.class)))
            .singleElement(as(MAP))
            .containsEntry("__typename", "FilmCreateConstraintViolation");
    }

    @Test
    void insertShape_compositeNodeIdCarrier_writesTheRowItsIdNames() {
        int actorId = 1;
        Integer filmId = dsl.select(DSL.field("film_id", Integer.class)).from(DSL.table("film"))
            .where(DSL.field("film_id", Integer.class).notIn(DSL.select(DSL.field("film_id", Integer.class))
                .from(DSL.table("film_actor")).where(DSL.field("actor_id", Integer.class).eq(actorId))))
            .orderBy(DSL.field("film_id")).limit(1).fetchOne(0, Integer.class);
        String id = no.sikt.graphitron.generated.util.NodeIdEncoder.encode("FilmActor", actorId, filmId);
        Map<String, Object> data = execute("""
            mutation { createFilmActor(in: { id: "%s" }) { id actorId filmId } }
            """.formatted(id));
        assertThat(data).extractingByKey("createFilmActor", as(MAP))
            .containsEntry("id", id)
            .containsEntry("actorId", actorId)
            .containsEntry("filmId", filmId);
    }
}
