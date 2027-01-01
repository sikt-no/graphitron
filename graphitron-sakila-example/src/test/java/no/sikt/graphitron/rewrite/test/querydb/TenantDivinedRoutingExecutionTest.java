package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.generated.multitenant.Graphitron;
import no.sikt.graphitron.generated.multitenant.schema.FetcherErrorResponse;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronClientException;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.multitenant.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.services.SakilaTenantSessionIdentity;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier proof of operation-divined tenant routing against real PostgreSQL, over the
 * multi-tenant fixture package (compiled with {@code <tenantColumn>film_id</tenantColumn>}; see
 * {@code multitenant.graphqls}). Database-per-tenant is real here: two extra databases
 * ({@code tenant_1}, {@code tenant_2}) each carry the tenant-scoped tables with disjoint rows,
 * behind counting {@code DataSource}s keyed by the <em>typed</em> tenant key (the
 * {@code Map<Integer, DataSource>} below compiling against the generated constructor is itself
 * the typed-key proof); the container's main database is the default source, serving the global
 * {@code language} reference data. Each tenant database also carries slim {@code language} and
 * {@code store} tables whose rows tell the databases apart (languages named after their database,
 * a different row count per database), so a source that picks a tenant's pool for the key whose
 * tenant part is empty can be seen reading its global tables there.
 *
 * <p>The sibling {@code TenantRoutingExecutionTest} proved routing given a caller-known tenant
 * (test-supplied keys, no divination); this class proves the divined bindings: the tenant is
 * read off the operation itself, per the classified {@code TenantBinding} arm, with no tenant
 * parameter anywhere in the request.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class TenantDivinedRoutingExecutionTest {

    @AutoClose
    static DSLContext dsl;                 // default database, out-of-band setup/assertions
    static String jdbcUrl, jdbcUser, jdbcPassword;

    static final AtomicInteger TENANT_1_OPENED = new AtomicInteger();
    static final AtomicInteger TENANT_2_OPENED = new AtomicInteger();
    static final AtomicInteger DEFAULT_OPENED = new AtomicInteger();
    static GraphQL graphql;
    static DataSource defaultPool;
    static Map<Integer, DataSource> byTenant;
    /** The same runtime given {@link #REFUSAL_REWORDING}, so its tenant refusals read sis's Graphitron 9 text. */
    static GraphQL rewordingGraphql;

    private static final Pattern TENANT_REFUSAL = Pattern.compile("Tenant '(.*)' is not permitted for this request\\.");

    /** Rewords the tenant refusal to sis's Graphitron 9 text and leaves every other client error alone. */
    private static final FetcherErrorResponse REFUSAL_REWORDING = new FetcherErrorResponse() {
        @Override
        public String clientErrorMessage(GraphitronClientException error, DataFetchingEnvironment env) {
            var refusal = TENANT_REFUSAL.matcher(error.getMessage());
            return refusal.matches()
                ? "You do not have access to data from institusjonsnrEier = " + refusal.group(1)
                : FetcherErrorResponse.super.clientErrorMessage(error, env);
        }
    };

    static final String ENDORSEMENT_NOTE =
        no.sikt.graphitron.rewrite.test.conditions.ReferencePathConditionFixtures.TENANT_ENDORSEMENT_NOTE;
    /** The endorsement tenant 1's own database holds, beside the default source's. */
    static final String OWN_DATABASE_ENDORSEMENT_NOTE = "endorsement in tenant 1's own database";
    /** The note this class's global-write case writes under, told apart from the read fixture's. */
    static final String WRITTEN_ENDORSEMENT_NOTE = ENDORSEMENT_NOTE + " (global write)";
    /** The note this class's global routine write writes under. */
    static final String ROUTINE_ENDORSEMENT_NOTE = ENDORSEMENT_NOTE + " (global routine write)";
    /** Bookmarks of each tenant's film. */
    static final String ROUTED_BOOKMARK_NOTE = "parent-row tenant fixture (routed)";
    /** A bookmark of no film, whose reference names no tenant. */
    static final String UNSET_BOOKMARK_NOTE = "parent-row tenant fixture (unset)";
    /**
     * The id of an inventory row in tenant 1's database that names film 2, standing in for a
     * shared database holding another tenant's row.
     */
    static int foreignInventoryId;

    @BeforeAll
    static void startDatabase() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();

        dsl = SakilaDatabase.dsl();

        // Real database-per-tenant: the generated SQL schema-qualifies table names
        // ("public"."film"), so isolation comes from separate databases, not search_path.
        for (String db : List.of("tenant_1", "tenant_2")) {
            SakilaDatabase.createTenantDatabase(db);
            try (var tenant = DSL.using(SakilaDatabase.tenantUrl(db), jdbcUser, jdbcPassword)) {
                // The empty-title check gives the errors-payload cases a database error to route.
                tenant.execute("create table film (film_id int primary key,"
                    + " title text not null check (title <> ''))");
                // An insert hands back every column of the row it wrote, so inventory carries each
                // column its jOOQ table declares.
                tenant.execute("create table inventory (inventory_id serial primary key,"
                    + " film_id int not null, store_id int not null, last_update timestamp not null default now())");
                tenant.execute("create table film_actor (actor_id int not null, film_id int not null,"
                    + " primary key (actor_id, film_id))");
                // The routine Query.filmsOfTenant calls, over this database's own films: a tenant's
                // database holds its own copy, as it holds its own tables.
                tenant.execute("create function films_for_actor(p_actor_id integer, p_min_length integer)"
                    + " returns table(film_id integer, title text) language sql stable as $$"
                    + " select f.film_id, f.title from film f join film_actor fa on fa.film_id = f.film_id"
                    + " where fa.actor_id = p_actor_id order by f.film_id $$");
                tenant.execute("create table film_actor_note (actor_id int not null, film_id int not null,"
                    + " lang_code varchar(3) not null, note_txt varchar(255),"
                    + " primary key (actor_id, film_id, lang_code))");
                tenant.execute("create table film_scene (film_id int not null, scene_no int not null,"
                    + " parent_scene_no int, label varchar(100), primary key (film_id, scene_no),"
                    + " constraint film_scene_parent_fk foreign key (film_id, parent_scene_no)"
                    + " references film_scene (film_id, scene_no))");
                // Slim copies of the global tables a default tenant serves, keyed like the
                // default source's so the generated statements resolve unchanged.
                tenant.execute("create table language (language_id int primary key,"
                    + " name varchar(20) not null, last_update timestamp not null default now())");
                tenant.execute("create table store (store_id int primary key, address_id int,"
                    + " last_update timestamp not null default now())");
                tenant.execute("create table film_endorsement (endorsement_id serial primary key,"
                    + " endorsed_film int not null, note varchar(255))");
                TenantSessionFixture.installSessionObjects(tenant);
            }
        }
        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            t1.execute("insert into film values (1, 'Tenant One Film')");
            t1.execute("insert into inventory (film_id, store_id) values (1, 1), (1, 2)");
            foreignInventoryId = t1.fetchSingle(
                "insert into inventory (film_id, store_id) values (2, 1) returning inventory_id").get(0, Integer.class);
            t1.execute("insert into film_actor values (10, 1)");
            t1.execute("insert into film_scene (film_id, scene_no) values (1, 1)");
            t1.execute("insert into language (language_id, name) values (1, 'tenant_1')");
            t1.execute("insert into store (store_id) values (1), (2)");
            t1.execute("insert into film_endorsement (endorsed_film, note) values (1, ?)",
                OWN_DATABASE_ENDORSEMENT_NOTE);
        }
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            t2.execute("insert into film values (2, 'Tenant Two Film')");
            t2.execute("insert into film_actor values (20, 2)");
            t2.execute("insert into film_actor_note values (20, 2, 'nob', 'Before')");
            t2.execute("insert into film_scene (film_id, scene_no) values (2, 1), (2, 2), (2, 3)");
            t2.execute("insert into language (language_id, name) values (1, 'tenant_2'), (2, 'tenant_2')");
            // Store 2 only on tenant 1 and the default source, so a store read from tenant 2
            // answers null for it.
            t2.execute("insert into store (store_id) values (1)");
        }

        // Global endorsements on the default source, one of each tenant's film, told apart from
        // concurrent classes' rows by the fixture note.
        dsl.execute("delete from film_endorsement where note in (?, ?, ?)", ENDORSEMENT_NOTE,
            WRITTEN_ENDORSEMENT_NOTE, ROUTINE_ENDORSEMENT_NOTE);
        dsl.execute("insert into film_endorsement (endorsed_film, note) values (1, ?), (2, ?)",
            ENDORSEMENT_NOTE, ENDORSEMENT_NOTE);
        dsl.execute("delete from film_bookmark where note in (?, ?)", ROUTED_BOOKMARK_NOTE, UNSET_BOOKMARK_NOTE);
        dsl.execute("insert into film_bookmark (bookmarked_film, note) values (1, ?), (2, ?), (null, ?)",
            ROUTED_BOOKMARK_NOTE, ROUTED_BOOKMARK_NOTE, UNSET_BOOKMARK_NOTE);

        // Typed tenant key: the connection key's tenant is an Integer because the catalog's
        // film_id column types every tenant-keyed surface, so the source's pools key on it.
        byTenant = Map.of(
            1, countingDataSource("tenant_1", TENANT_1_OPENED),
            2, countingDataSource("tenant_2", TENANT_2_OPENED));
        defaultPool = countingDataSource(null, DEFAULT_OPENED);
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        graphql = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
        rewordingGraphql = runtime.withFetcherErrorResponse(REFUSAL_REWORDING)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @AfterAll
    static void stopDatabase() {
        if (dsl != null) {
            dsl.execute("delete from film_endorsement where note in (?, ?, ?)", ENDORSEMENT_NOTE,
                WRITTEN_ENDORSEMENT_NOTE, ROUTINE_ENDORSEMENT_NOTE);
            dsl.execute("delete from film_bookmark where note in (?, ?)", ROUTED_BOOKMARK_NOTE,
                UNSET_BOOKMARK_NOTE);
            SakilaDatabase.dropTenantDatabase("tenant_1");
            SakilaDatabase.dropTenantDatabase("tenant_2");
        }
    }

    @BeforeEach
    void resetCounters() {
        TENANT_1_OPENED.set(0);
        TENANT_2_OPENED.set(0);
        DEFAULT_OPENED.set(0);
    }

    @AfterEach
    void resetScenes() {
        for (String db : List.of("tenant_1", "tenant_2")) {
            try (var tenant = DSL.using(SakilaDatabase.tenantUrl(db), jdbcUser, jdbcPassword)) {
                tenant.execute("update film_scene set parent_scene_no = null, label = null");
            }
        }
    }

    private static ExecutionResult execute(String query) {
        // The source permits both hosted tenants, so these tests see routing alone.
        return execute(query, List.of(1, 2));
    }

    private static ExecutionResult execute(String query, java.util.Collection<Integer> tenants) {
        return executeAs(query, tenants, "test-user");
    }

    private static ExecutionResult executeAs(String query, java.util.Collection<Integer> tenants, String sub) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"" + sub + "\"}", tenants))
            .query(query).build());
    }

    /**
     * Executes under a source that picks {@code emptyKeyPool} for the key whose tenant part is empty,
     * the one every global read and write runs on.
     */
    private static ExecutionResult executeWithEmptyKeyOn(String query, DataSource emptyKeyPool, String sub) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(
                Sources.multitenant("{\"sub\":\"" + sub + "\"}", emptyKeyPool, byTenant, List.of(1, 2)))
            .query(query).build());
    }

    /** The request's connection source over the class's pools, mounting {@code claims}, permitting both tenants. */
    private static no.sikt.graphitron.generated.multitenant.schema.ConnectionSource source(String claims) {
        return source(claims, List.of(1, 2));
    }

    /**
     * The request's connection source over the class's pools, mounting {@code claims}: it names
     * {@code tenants} and refuses any other tenant with {@link Sources#notPermitted}, the way a
     * consumer's source refuses a tenant the caller's claims do not reach.
     */
    private static no.sikt.graphitron.generated.multitenant.schema.ConnectionSource source(
            String claims, java.util.Collection<Integer> tenants) {
        return Sources.multitenant(claims, defaultPool, byTenant, tenants);
    }

    private static Object data(ExecutionResult result, String field) {
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        return ((Map<String, Object>) result.getData()).get(field);
    }

    private static String defaultDatabase() {
        return dsl.fetchValue(DSL.field("current_database()", String.class));
    }

    /** The tenants this test's own mounts received, told apart from concurrent classes by {@code sub}. */
    private static List<java.util.Optional<Integer>> mountedTenants(String sub) {
        return SakilaTenantSessionIdentity.MOUNTS.stream()
            .filter(m -> sub.equals(m.sub()))
            .map(SakilaTenantSessionIdentity.Mount::tenant)
            .toList();
    }

    // ===== ArgumentBound: the filter argument routes the whole subtree =====

    @Test
    void argumentBound_sameQueryTwoTenantValues_seesDisjointRows() {
        var one = execute("{ films(filmId: 1) { title } }");
        assertThat(one.getErrors()).as("errors: " + one.getErrors()).isEmpty();
        assertThat(((Map<String, Object>) one.getData()).get("films"))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .extracting(m -> m.get("title"))
            .containsExactly("Tenant One Film");

        var two = execute("{ films(filmId: 2) { title } }");
        assertThat(two.getErrors()).isEmpty();
        assertThat(((Map<String, Object>) two.getData()).get("films"))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .extracting(m -> m.get("title"))
            .containsExactly("Tenant Two Film");
    }

    // ===== A Query routine: the argument written @tenant routes the call =====

    @Test
    void queryRoutine_routesByItsMarkedArgument_toEachTenantsDatabase() {
        var one = execute("{ filmsOfTenant(tenant: 1, actorId: 10, minLength: 0) { title } }");
        assertThat(data(one, "filmsOfTenant"))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .extracting(m -> m.get("title"))
            .containsExactly("Tenant One Film");
        assertThat(TENANT_1_OPENED.get()).as("tenant 1's database is called").isPositive();
        assertThat(TENANT_2_OPENED.get()).as("the other tenant's database is not").isZero();
        assertThat(DEFAULT_OPENED.get()).as("nor is the default source").isZero();

        resetCounters();
        var two = execute("{ filmsOfTenant(tenant: 2, actorId: 20, minLength: 0) { title } }");
        assertThat(data(two, "filmsOfTenant"))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .extracting(m -> m.get("title"))
            .containsExactly("Tenant Two Film");
        assertThat(TENANT_2_OPENED.get()).isPositive();
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    @Test
    void queryRoutine_readsOnlyTheMarkedTenantsRows() {
        // Actor 10 is tenant 1's: called on tenant 2's database, the routine finds no film of theirs.
        var result = execute("{ filmsOfTenant(tenant: 2, actorId: 10, minLength: 0) { title } }");
        assertThat(data(result, "filmsOfTenant"))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .isEmpty();
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    @Test
    void queryRoutine_aTenantTheSourceRefusesFailsTheField() {
        var result = execute("{ filmsOfTenant(tenant: 2, actorId: 20, minLength: 0) { title } }", List.of(1));
        // The field is non-null, so its client error nulls the whole answer.
        assertThat(result.getErrors())
            .as("errors: " + result.getErrors())
            .singleElement()
            .satisfies(e -> {
                assertThat(e.getMessage()).contains(Sources.notPermitted(2));
                assertThat(e.getPath()).containsExactly("filmsOfTenant");
            });
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    @Test
    void inheritedChild_routesItsBatchToTheDivinedTenant() {
        var result = execute("{ films(filmId: 1) { title inventories { inventoryId } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("films");
        assertThat(films).hasSize(1);
        assertThat((List<Map<String, Object>>) films.get(0).get("inventories"))
            .as("the batched child reads tenant 1's rows through the handed-down tenant")
            .hasSize(2);
        assertThat(TENANT_2_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    @Test
    void childOverATenantsTableAndAGlobalOne_readsBothInTheTenantsDatabase() {
        var result = execute("{ films(filmId: 1) { following { __typename"
            + " ... on Inventory { inventoryId } ... on FilmEndorsement { note } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("films");
        assertThat((List<Map<String, Object>>) films.get(0).get("following"))
            .as("tenant 1's two inventory rows and the endorsement its own database holds, not the"
                + " default source's")
            .extracting(row -> row.get("__typename") + ":" + row.getOrDefault("note", ""))
            .containsExactlyInAnyOrder("Inventory:", "Inventory:", "FilmEndorsement:" + OWN_DATABASE_ENDORSEMENT_NOTE);
        assertThat(TENANT_2_OPENED.get()).isZero();
        assertThat(DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void multiTableRoot_overTenantTables_readsEachParticipantOnTheDivinedTenant() {
        var result = execute("{ filmHoldings(filmId: 1) { __typename } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var holdings = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmHoldings");
        assertThat(holdings).extracting(row -> row.get("__typename"))
            .as("tenant 1's film and its two inventory rows")
            .containsExactlyInAnyOrder("Film", "Inventory", "Inventory");
        assertThat(TENANT_2_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    // ===== A nesting type's fields route as they would on the enclosing @table type =====

    @Test
    void nestedInheritedChild_routesItsBatchToTheDivinedTenant() {
        var films = (List<Map<String, Object>>) data(
            execute("{ films(filmId: 1) { stock { inventories { inventoryId } } } }"), "films");
        assertThat(films).hasSize(1);
        var stock = (Map<String, Object>) films.get(0).get("stock");
        assertThat((List<?>) stock.get("inventories"))
            .as("the nested batched child reads tenant 1's rows, not the default source's")
            .hasSize(2);
        assertThat(TENANT_2_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    @Test
    void nestedInheritedChild_neverSharesOneBatchBetweenTwoTenants() {
        // Each endorsement's film comes from the tenant its row names, so the two films' nested
        // scenes sit at one path under two tenants. Each tenant's database holds only its own
        // film's scenes (one for film 1, three for film 2), so a batch shared between the
        // tenants, run on either database, would answer the other film with no scenes.
        var result = execute("{ endorsements(note: \"" + ENDORSEMENT_NOTE + "\")"
            + " { film { title stock { scenes { id } } } } }");
        var films = endorsedFilms(result);
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant One Film");
            assertThat((List<?>) ((Map<String, Object>) f.get("stock")).get("scenes"))
                .as("tenant 1's batch").hasSize(1);
        });
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant Two Film");
            assertThat((List<?>) ((Map<String, Object>) f.get("stock")).get("scenes"))
                .as("tenant 2's batch").hasSize(3);
        });
    }

    // ===== A parent that already has a tenant outranks the child's own tenant-naming argument =====

    private static List<?> scenesWhere(Map<String, Object> film) {
        return (List<?>) ((Map<String, Object>) film.get("stock")).get("scenesWhere");
    }

    @Test
    void nestedChildWithAnOmittedTenantFilter_routesOnTheInheritedTenant() {
        // The filter's scene id embeds the tenant column; were it the router, omitting it would
        // leave the field with no tenant to run on.
        var films = (List<Map<String, Object>>) data(
            execute("{ films(filmId: 2) { stock { scenesWhere { id } } } }"), "films");
        assertThat(films).hasSize(1);
        assertThat(scenesWhere(films.get(0)))
            .as("tenant 2's three scenes, read on the tenant the film was fetched under")
            .hasSize(3);
        assertThat(TENANT_1_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    @Test
    void nestedChildWithATenantFilter_filtersInsideTheInheritedTenant() {
        String scene = NodeIdEncoder.encodeFilmScene(2, 2);
        var films = (List<Map<String, Object>>) data(
            execute("{ films(filmId: 2) { stock { scenesWhere(filter: { scene: \"" + scene + "\" })"
                + " { id } } } }"), "films");
        assertThat(films).hasSize(1);
        assertThat(scenesWhere(films.get(0)))
            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Map.class))
            .extracting(m -> m.get("id"))
            .containsExactly(scene);
    }

    @Test
    void nestedChildWithAnOmittedTenantFilter_routesEachParentOnItsOwnTenant() {
        // Each endorsement's film names its own tenant, so within one request the two films'
        // scenesWhere batches run on two databases; an argument-routed field could not run here.
        var result = execute("{ endorsements(note: \"" + ENDORSEMENT_NOTE + "\")"
            + " { film { title stock { scenesWhere { id } } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var films = endorsedFilms(result);
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant One Film");
            assertThat(scenesWhere(f)).as("tenant 1's batch").hasSize(1);
        });
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant Two Film");
            assertThat(scenesWhere(f)).as("tenant 2's batch").hasSize(3);
        });
    }

    @Test
    void nestedInheritedConnection_totalCountAggregatesOnTheDivinedTenantSource() {
        var films = (List<Map<String, Object>>) data(execute("{ films(filmId: 1) { stock {"
            + " inventoriesConnection(first: 10) { totalCount edges { node { inventoryId } } } } } }"),
            "films");
        var connection = (Map<String, Object>)
            ((Map<String, Object>) films.get(0).get("stock")).get("inventoriesConnection");
        assertThat((List<?>) connection.get("edges")).hasSize(2);
        assertThat(connection.get("totalCount"))
            .as("the lazy aggregate runs on the routed dsl, against tenant 1's rows rather than"
                + " the default source's")
            .isEqualTo(2);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    // ===== @service: divined from the arguments, handed down to the returned rows =====

    private static Map<String, Object> rateFilms(String rows) {
        var result = execute("mutation { rateFilms(in: [" + rows + "]) {"
            + " ranOn films { title inventories { inventoryId } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        return (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilms");
    }

    @Test
    void service_runsOnTheTenantItsIdsName_andHandsItDownToTheReturnedRows() {
        var payload = rateFilms("{ film: \"" + NodeIdEncoder.encodeFilm(1) + "\" }");
        assertThat(payload.get("ranOn")).as("the service's DSLContext is tenant 1's").isEqualTo(SakilaDatabase.tenantName("tenant_1"));
        var films = (List<Map<String, Object>>) payload.get("films");
        assertThat(films).extracting(f -> f.get("title")).containsExactly("Tenant One Film");
        assertThat((List<?>) films.get(0).get("inventories"))
            .as("the tenant-scoped child under the wrapper inherits tenant 1").hasSize(2);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_anAfterCommitActionOnTheTenantsContext_runsOnceThatConnectionCommitted() {
        String note = "after-commit-" + java.util.UUID.randomUUID();
        var seen = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        try (var tenant1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            no.sikt.graphitron.rewrite.test.services.AfterCommitService.watch(note, Graphitron::afterCommit,
                label -> seen.add(label + ":"
                    + tenant1.fetchCount(DSL.table("film_actor_note"), DSL.field("note_txt").eq(note))));
            try {
                var result = execute("mutation { rateFilmsAfterCommit(in: [{ film: \"" + NodeIdEncoder.encodeFilm(1)
                    + "\", rating: \"" + note + "\" }]) { ranOn } }");

                assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
                assertThat(seen).as("another connection to tenant 1's database saw the note when the action ran")
                    .containsExactly("noted:1");
            } finally {
                no.sikt.graphitron.rewrite.test.services.AfterCommitService.forget(note);
                tenant1.execute("delete from film_actor_note where note_txt = ?", note);
            }
        }
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_batchNamingTwoTenants_isRefusedBeforeTheServiceRuns() {
        var result = execute("mutation { rateFilms(in: [{ film: \"" + NodeIdEncoder.encodeFilm(1)
            + "\" }, { film: \"" + NodeIdEncoder.encodeFilm(2) + "\" }]) { ranOn } }");
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the service needs a connection, and none was acquired").isZero();
    }

    @Test
    void service_optionalSecondIdJoinsTheAgreementOnlyWhenSent() {
        var agreeing = rateFilms("{ film: \"" + NodeIdEncoder.encodeFilm(1) + "\", alsoFilm: \""
            + NodeIdEncoder.encodeFilm(1) + "\" }");
        assertThat(agreeing.get("ranOn")).isEqualTo(SakilaDatabase.tenantName("tenant_1"));

        var result = execute("mutation { rateFilms(in: [{ film: \"" + NodeIdEncoder.encodeFilm(1)
            + "\", alsoFilm: \"" + NodeIdEncoder.encodeFilm(2) + "\" }]) { ranOn } }");
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_bindingNoConnection_stillHandsTheTenantDown() {
        var result = execute("mutation { rateFilmsOffline(in: [{ film: \""
            + NodeIdEncoder.encodeFilm(1) + "\" }]) { films { inventories { inventoryId } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmsOffline");
        assertThat((List<Map<String, Object>>) payload.get("films"))
            .singleElement()
            .satisfies(film -> assertThat((List<?>) film.get("inventories"))
                .as("the child reads tenant 1 through the stamped tenant").hasSize(2));
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_onTheErrorChannel_routesAndHandsTheTenantDown() {
        var result = execute("mutation { rateFilmsChecked(in: [{ film: \""
            + NodeIdEncoder.encodeFilm(2) + "\" }]) { ranOn films { inventories { inventoryId } } errors { __typename } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmsChecked");
        assertThat(payload.get("ranOn")).isEqualTo(SakilaDatabase.tenantName("tenant_2"));
        assertThat((List<Map<String, Object>>) payload.get("films"))
            .singleElement()
            .satisfies(film -> assertThat((List<?>) film.get("inventories"))
                .as("tenant 2 holds no inventory, so an empty list is tenant 2's answer").isEmpty());
        assertThat(TENANT_1_OPENED.get()).as("nothing reads tenant 1's inventory").isZero();
    }

    @Test
    void dmlPayload_onTheErrorChannel_routesAndHandsTheTenantDown() {
        // The successful write: the payload's data field re-reads the updated row from the tenant
        // the decoded id names, its inherited child reads that tenant through the handed-down
        // key, and the errors field reads the Outcome rather than the tenant slot.
        try {
            var result = execute("mutation { retitleFilmsChecked(in: [{ id: \""
                + NodeIdEncoder.encodeFilm(2) + "\", title: \"Retitled Checked\" }])"
                + " { films { title inventories { inventoryId } } errors { __typename } } }");
            assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
            var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("retitleFilmsChecked");
            assertThat(payload).containsEntry("errors", null);
            assertThat((List<Map<String, Object>>) payload.get("films"))
                .singleElement()
                .satisfies(film -> {
                    assertThat(film.get("title")).isEqualTo("Retitled Checked");
                    assertThat((List<?>) film.get("inventories"))
                        .as("tenant 2 holds no inventory, so an empty list is tenant 2's answer").isEmpty();
                });
            assertThat(TENANT_1_OPENED.get()).as("the other tenant's database is never opened").isZero();
        } finally {
            try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
                t2.execute("update film set title = 'Tenant Two Film' where film_id = 2");
            }
        }
    }

    @Test
    void dmlPayload_onTheErrorChannel_aDatabaseErrorRendersTheTypedError() {
        // The failed write: the tenant's check constraint refuses the empty title, the batch
        // rolls back, and the payload carries the typed error with a null data field and no
        // top-level error, on the tenant the input names.
        var result = execute("mutation { retitleFilmsChecked(in: [{ id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"\" }])"
            + " { films { title } errors { __typename } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("retitleFilmsChecked");
        assertThat(payload).containsEntry("films", null);
        assertThat((List<Map<String, Object>>) payload.get("errors"))
            .singleElement()
            .satisfies(error -> assertThat(error.get("__typename")).isEqualTo("FilmWriteDbError"));
        assertThat(TENANT_2_OPENED.get()).as("the write ran on the tenant the input names").isPositive();
        assertThat(TENANT_1_OPENED.get()).as("the other tenant's database is never opened").isZero();
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchValue("select title from film where film_id = 2"))
                .as("the refused batch committed nothing").isEqualTo("Tenant Two Film");
        }
    }

    @Test
    void dmlPayload_aGenericHandlerOnTheGeneratedClientException_claimsTheTenantRefusal() {
        // The payload's union claims GraphitronClientException through a GENERIC handler, so the
        // refusal of a tenant outside the request's set renders as the typed error inside the
        // payload, with a null data field and no top-level error, before any tenant is opened.
        var result = execute("mutation { retitleFilmsClaimed(in: [{ id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Never Written\" }])"
            + " { films { title } errors { __typename ... on FilmWriteClientError { path message } } } }",
            List.of(1));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("retitleFilmsClaimed");
        assertThat(payload).containsEntry("films", null);
        assertThat((List<Map<String, Object>>) payload.get("errors"))
            .singleElement()
            .satisfies(error -> {
                assertThat(error.get("__typename")).isEqualTo("FilmWriteClientError");
                assertThat(error.get("message")).isEqualTo("Tenant '2' is not permitted for this request.");
                // The client exception is a GraphQLError built without a path of its own, so path
                // answers the field whose payload holds it.
                assertThat(error.get("path")).isEqualTo(List.of("retitleFilmsClaimed"));
            });
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    @Test
    void dmlPayload_onTheErrorChannel_anUnclaimedClientErrorSurfacesAsOnAFieldWithoutAChannel() {
        // The channel's only handler is DATABASE, so nothing claims the tenant refusal; it reaches
        // the client with its own message, exactly as on a channel-less field, not as a redacted
        // correlation id.
        var result = execute("mutation { retitleFilmsChecked(in: [{ id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Refused\" }])"
            + " { films { title } errors { __typename } } }", List.of(1));
        assertUnclaimedClientErrorSurfaced(result, "retitleFilmsChecked", "'2' is not permitted for this request");
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    @Test
    void service_onTheErrorChannel_anUnclaimedClientErrorSurfacesAsOnAFieldWithoutAChannel() {
        var result = execute("mutation { rateFilmsChecked(in: [{ film: \""
            + NodeIdEncoder.encodeFilm(2) + "\" }]) { ranOn errors { __typename } } }", List.of(1));
        assertUnclaimedClientErrorSurfaced(result, "rateFilmsChecked", "'2' is not permitted for this request");
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    private static void assertUnclaimedClientErrorSurfaced(ExecutionResult result, String field, String message) {
        assertThat(result.getErrors())
            .as("errors: " + result.getErrors())
            .anySatisfy(e -> {
                assertThat(e.getMessage()).contains(message);
                assertThat(e.getPath()).as("the surfaced error names its field").containsExactly(field);
            })
            .noneSatisfy(e -> assertThat(e.getMessage()).contains("An error occurred. Reference:"));
        assertThat((Map<String, Object>) result.getData()).containsEntry(field, null);
    }

    @Test
    void service_jooqRecordParameter_routesOnTheCompositeKeysTenantSlot() {
        var result = execute("mutation { rateFilmActors(in: [{ id: \""
            + NodeIdEncoder.encodeFilmActor(20, 2) + "\" }]) { ranOn films { title } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmActors");
        assertThat(payload.get("ranOn")).isEqualTo(SakilaDatabase.tenantName("tenant_2"));
        assertThat((List<Map<String, Object>>) payload.get("films"))
            .extracting(f -> f.get("title")).containsExactly("Tenant Two Film");
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    private static final String UNDECODABLE_FILM = "Invalid node id \"abc!!\" for this argument: not a valid Film id";

    @Test
    void service_undecodableIdAfterAGoodOne_isTheDecodeFailure_beforeAnyConnectionOrAgreement() {
        // The first id names tenant 1, yet tenant 1 is never opened: every slot is read before a
        // connection is acquired, and the bad slot is a decode failure, not a disagreeing tenant.
        var result = execute("mutation { rateFilms(in: [{ film: \"" + NodeIdEncoder.encodeFilm(1)
            + "\" }, { film: \"abc!!\" }]) { ranOn } }");
        assertThat(result.getErrors())
            .as("errors: " + result.getErrors())
            .singleElement()
            .satisfies(e -> {
                assertThat(e.getMessage()).isEqualTo(UNDECODABLE_FILM);
                assertThat(e.getPath()).containsExactly("rateFilms");
            });
        assertThat((Map<String, Object>) result.getData()).containsEntry("rateFilms", null);
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the service did not run, and no tenant connection was acquired").isZero();
    }

    @Test
    void service_undecodableIdOnTheListAnswerArm_isTheError_notTheEmptyAnswerOfNoTenant() {
        // rateFilmsAsRecords answers a batch naming no tenant with an empty list without calling
        // the service; a refused id must not take that arm, where skipping the error looks like success.
        var result = execute("mutation { rateFilmsAsRecords(in: [{ film: \"abc!!\" }])"
            + " { films { title } errors { __typename } } }");
        assertThat(result.getErrors())
            .as("errors: " + result.getErrors())
            .singleElement()
            .satisfies(e -> {
                assertThat(e.getMessage()).isEqualTo(UNDECODABLE_FILM);
                assertThat(e.getPath()).containsExactly("rateFilmsAsRecords");
            });
        assertThat((Map<String, Object>) result.getData())
            .as("the data field is null, not an empty list").containsEntry("rateFilmsAsRecords", null);
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).as("no tenant database is opened").isZero();
    }

    private static Map<String, Object> claimedClientError(ExecutionResult result) {
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmsClaimed");
        assertThat(payload).containsEntry("ranOn", null).containsEntry("films", null);
        var errors = (List<Map<String, Object>>) payload.get("errors");
        assertThat(errors).hasSize(1);
        var error = errors.get(0);
        assertThat(error.get("__typename")).isEqualTo("FilmWriteClientError");
        // The client exception carries no path of its own, so path answers the payload's field.
        assertThat(error.get("path")).isEqualTo(List.of("rateFilmsClaimed"));
        return error;
    }

    @Test
    void service_aGenericHandlerOnTheGeneratedClientException_claimsTheUndecodableTenantSlot() {
        var result = execute("mutation { rateFilmsClaimed(in: [{ film: \"abc!!\" }])"
            + " { ranOn films { title } errors { __typename ... on FilmWriteClientError { path message } } } }");
        assertThat(claimedClientError(result).get("message")).isEqualTo(UNDECODABLE_FILM);
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).as("no tenant database is opened").isZero();
    }

    @Test
    void service_aGenericHandlerOnTheGeneratedClientException_claimsTheTenantRefusal() {
        var result = execute("mutation { rateFilmsClaimed(in: [{ film: \"" + NodeIdEncoder.encodeFilm(2) + "\" }])"
            + " { ranOn films { title } errors { __typename ... on FilmWriteClientError { path message } } } }",
            List.of(1));
        assertThat(claimedClientError(result).get("message"))
            .isEqualTo("Tenant '2' is not permitted for this request.");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).as("no tenant database is opened").isZero();
    }

    // ===== @service routed on a @tenant-marked scalar: no row or id names the tenant =====

    @Test
    void service_routesOnATenantMarkedScalar_andHandsItDownToTheReturnedRows() {
        var result = execute("mutation { rateFilmsByFilmId(in: [{ filmId: 1, rating: 5 }]) {"
            + " ranOn films { title inventories { inventoryId } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmsByFilmId");
        assertThat(payload.get("ranOn")).as("the marked value names tenant 1").isEqualTo(SakilaDatabase.tenantName("tenant_1"));
        var films = (List<Map<String, Object>>) payload.get("films");
        assertThat(films).extracting(f -> f.get("title")).containsExactly("Tenant One Film");
        assertThat((List<?>) films.get(0).get("inventories"))
            .as("the tenant-scoped child under the wrapper inherits tenant 1").hasSize(2);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_tenantPairInArgMapping_routesAsTheMarkerDoes() {
        var result = execute("mutation { rateFilmsByPairedFilmId(in: [{ filmId: 1, rating: 5 }]) {"
            + " ranOn films { title inventories { inventoryId } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("rateFilmsByPairedFilmId");
        assertThat(payload.get("ranOn")).as("the paired value names tenant 1").isEqualTo(SakilaDatabase.tenantName("tenant_1"));
        var films = (List<Map<String, Object>>) payload.get("films");
        assertThat(films).extracting(f -> f.get("title")).containsExactly("Tenant One Film");
        assertThat((List<?>) films.get(0).get("inventories"))
            .as("the tenant-scoped child under the wrapper inherits tenant 1").hasSize(2);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void service_batchOfPairedValuesNamingTwoTenants_isRefusedBeforeTheServiceRuns() {
        var result = execute("mutation { rateFilmsByPairedFilmId(in: [{ filmId: 1 }, { filmId: 2 }]) { ranOn } }");
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the service needs a connection, and none was acquired").isZero();
    }

    @Test
    void service_batchOfMarkedScalarsNamingTwoTenants_isRefusedBeforeTheServiceRuns() {
        var result = execute("mutation { rateFilmsByFilmId(in: [{ filmId: 1 }, { filmId: 2 }]) { ranOn } }");
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the service needs a connection, and none was acquired").isZero();
    }

    @Test
    void service_markedScalarDisagreeingWithASiblingNodeId_isRefused() {
        var refused = execute("mutation { rateFilmsByFilmIdAndFilm(in: [{ filmId: 1, film: \""
            + NodeIdEncoder.encodeFilm(2) + "\" }]) { ranOn } }");
        assertThat(refused.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).isZero();

        var agreeing = execute("mutation { rateFilmsByFilmIdAndFilm(in: [{ filmId: 1, film: \""
            + NodeIdEncoder.encodeFilm(1) + "\" }]) { ranOn } }");
        assertThat(agreeing.getErrors()).as("errors: " + agreeing.getErrors()).isEmpty();
        assertThat(((Map<String, Object>) ((Map<String, Object>) agreeing.getData())
                .get("rateFilmsByFilmIdAndFilm")).get("ranOn"))
            .as("the marked Integer and the decoded key compare equal").isEqualTo(SakilaDatabase.tenantName("tenant_1"));
    }

    @Test
    void service_markedScalarOutsideTheRequestTenantSet_isRefused() {
        var result = execute("mutation { rateFilmsByFilmId(in: [{ filmId: 1 }]) { ranOn } }", List.of(2));
        assertThat(result.getErrors())
            .anySatisfy(e -> assertThat(e.getMessage()).contains("'1' is not permitted for this request"));
        assertThat(TENANT_1_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    @Test
    void connectionBindingChildServices_runOnTheParentsTenant() {
        var result = execute("{ films(filmId: 2) { servedBy servedByHolder } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("films"))
            .singleElement()
            .satisfies(film -> {
                assertThat(film.get("servedBy")).as("the DSLContext parameter").isEqualTo(SakilaDatabase.tenantName("tenant_2"));
                assertThat(film.get("servedByHolder")).as("the holder's constructor").isEqualTo(SakilaDatabase.tenantName("tenant_2"));
            });
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    // ===== ROUTED carrier: the connection launcher's carrier rides the routed dsl =====

    @Test
    void argumentBoundConnection_totalCountAggregatesOnTheDivinedTenantSource() {
        var result = execute(
            "{ filmsConnectionScoped(filmId: 2, first: 10) { totalCount edges { node { title } } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var connection = (Map<String, Object>)
            ((Map<String, Object>) result.getData()).get("filmsConnectionScoped");
        assertThat((List<Map<String, Object>>) connection.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("title"))
            .containsExactly("Tenant Two Film");
        assertThat(connection.get("totalCount"))
            .as("the lazy aggregate runs on the routed dsl the carrier carries, against the "
                + "divined tenant's rows under the page predicate")
            .isEqualTo(1);
        assertThat(TENANT_1_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    // ===== Global reads: the empty key, here on the default source =====

    @Test
    void untenanted_readsTheDefaultSource_touchingNoTenantDatabase() {
        var result = execute("{ languages { name } }");
        assertThat(result.getErrors()).isEmpty();
        assertThat((List<?>) ((Map<String, Object>) result.getData()).get("languages")).isNotEmpty();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("global reference data acquires only the default source")
            .isZero();
        assertThat(DEFAULT_OPENED.get()).isEqualTo(1);
    }

    @Test
    void untenantedMultiTableRoot_readsTheDefaultSource_touchingNoTenantDatabase() {
        var result = execute("{ globalThings { __typename } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) data(result, "globalThings"))
            .extracting(m -> m.get("__typename")).contains("Language", "Store");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("a root over global participants acquires only the default source")
            .isZero();
        assertThat(DEFAULT_OPENED.get()).isEqualTo(1);
    }

    // ===== The empty key: every global read and write runs on the pool the source picks for it =====

    @Test
    void emptyKey_globalMultiTableRoot_readsEveryParticipantOnThePoolTheSourcePicks() {
        String sub = "empty-key-" + java.util.UUID.randomUUID();
        var result = executeWithEmptyKeyOn("{ globalThings { __typename ... on Language { name } "
            + "... on Store { storeId } } }", byTenant.get(2), sub);
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) data(result, "globalThings"))
            .as("tenant 2's two language rows and its one store, in 9.4's order, by type name and then key")
            .extracting(m -> m.get("__typename") + ":" + (m.containsKey("name") ? m.get("name") : m.get("storeId")))
            .containsExactly("Language:tenant_2", "Language:tenant_2", "Store:1");
        assertThat(TENANT_2_OPENED.get()).as("the page and its lookups ride one connection").isEqualTo(1);
        assertThat(TENANT_1_OPENED.get() + DEFAULT_OPENED.get()).isZero();
        assertThat(mountedTenants(sub)).containsExactly(java.util.Optional.empty());
    }

    @Test
    void emptyKey_globalRoot_readsThePoolTheSourcePicks_mountedForTheEmptyKey() {
        String sub = "empty-key-" + java.util.UUID.randomUUID();
        var result = executeWithEmptyKeyOn("{ languages { name } }", byTenant.get(2), sub);
        assertThat((List<Map<String, Object>>) data(result, "languages"))
            .as("tenant 2's two language rows, not the default source's three")
            .extracting(m -> m.get("name"))
            .containsExactly("tenant_2", "tenant_2");
        assertThat(TENANT_2_OPENED.get()).isEqualTo(1);
        assertThat(TENANT_1_OPENED.get() + DEFAULT_OPENED.get()).isZero();
        assertThat(mountedTenants(sub))
            .as("the global read rides the empty key's connection and mount")
            .containsExactly(java.util.Optional.empty());
    }

    @Test
    void emptyKey_globalBatchedChildOfATenantsRow_readsTheEmptyKey_notTheRowsTenant() {
        String sub = "empty-key-" + java.util.UUID.randomUUID();
        var result = executeWithEmptyKeyOn(
            "{ films(filmId: 1) { inventories { inventoryId store { storeId } } } }", byTenant.get(2), sub);
        var inventories = (List<Map<String, Object>>)
            ((List<Map<String, Object>>) data(result, "films")).get(0).get("inventories");
        assertThat(inventories).as("the inventories come from tenant 1").hasSize(2);
        assertThat(inventories)
            .as("the stores come from the empty key's pool, tenant 2's database, which holds store 1 only")
            .extracting(i -> i.get("store") == null ? null : ((Map<String, Object>) i.get("store")).get("storeId"))
            .containsExactlyInAnyOrder(1, null);
        assertThat(TENANT_1_OPENED.get()).isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).isEqualTo(1);
        assertThat(DEFAULT_OPENED.get()).isZero();
        assertThat(mountedTenants(sub))
            .as("the tenant's key and the empty key are two connections, even on one database's data")
            .containsExactlyInAnyOrder(java.util.Optional.of(1), java.util.Optional.empty());
    }

    @Test
    void emptyKey_servicesAndGlobalReadsShareOneConnection() {
        var result = executeWithEmptyKeyOn("{ languages { name servedBy } }", byTenant.get(2),
            "test-user");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var data = (Map<String, Object>) result.getData();
        assertThat((List<Map<String, Object>>) data.get("languages"))
            .as("the child service on a global parent runs on the empty key, as its parent does")
            .isNotEmpty()
            .allSatisfy(l -> assertThat(l.get("servedBy")).isEqualTo(SakilaDatabase.tenantName("tenant_2")));
        assertThat(TENANT_2_OPENED.get()).as("one connection for the empty key").isEqualTo(1);
        assertThat(TENANT_1_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void emptyKey_theSourceRefuses_answersAsAClientErrorBeforeAnyDatabaseIsOpened() {
        // A source with no pool for the empty key refuses it, and the refusal's own message answers
        // at the global field.
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(
                Sources.multitenant("{\"sub\":\"test-user\"}", null, byTenant, List.of(1, 2)))
            .query("{ languages { name } }").build());

        assertThat(result.getErrors().toString()).contains("No pool hosts the default connection.");
        Map<String, Object> data = result.getData();
        assertThat(data == null ? null : data.get("languages")).isNull();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    // ===== The escape hatch: a caller-supplied DSLContext serves the key with no parts =====

    @Test
    void escapeHatch_globalRoot_readsTheSuppliedContext() {
        // A global root runs on the empty key, which the caller's own DSLContext serves when the
        // operation is built and run on the escape hatch.
        var result = Graphitron.newGraphQL().build()
            .execute(Graphitron.newExecutionInput(dsl).query("{ languages { name } }").build());

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<?>) ((Map<String, Object>) result.getData()).get("languages")).isNotEmpty();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get())
            .as("the supplied context answers; no pool is opened")
            .isZero();
    }

    @Test
    void mixedModes_globalRoot_isRefused() {
        // An owned operation whose context also carries a caller's DSLContext: two ways to reach a
        // connection, one operation, so the global root refuses rather than picking one.
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}"))
            .graphQLContext(b -> b.put(DSLContext.class, dsl))
            .query("{ languages { name } }").build());

        assertThat(result.getErrors()).as("the field fails").hasSize(1);
        Map<String, Object> data = result.getData();
        assertThat(data == null ? null : data.get("languages")).isNull();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    // ===== ParentRowBound: the parent row names the tenant of the row it references =====

    private static final String ENDORSED_FILMS = "{ endorsements(note: \"" + ENDORSEMENT_NOTE + "\")"
        + " { film { title inventories { inventoryId } } } }";

    private static List<Map<String, Object>> endorsedFilms(ExecutionResult result) {
        return ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("endorsements"))
            .stream().map(e -> (Map<String, Object>) e.get("film")).toList();
    }

    @Test
    void parentRowBound_eachEndorsementsFilmComesFromTheTenantItsRowNames() {
        var result = execute(ENDORSED_FILMS);
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var films = endorsedFilms(result);
        assertThat(films).extracting(f -> f.get("title"))
            .containsExactlyInAnyOrder("Tenant One Film", "Tenant Two Film");
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant One Film");
            assertThat((List<?>) f.get("inventories"))
                .as("the film's child inherits the tenant its endorsement named").hasSize(2);
        });
        assertThat(films).anySatisfy(f -> {
            assertThat(f.get("title")).isEqualTo("Tenant Two Film");
            assertThat((List<?>) f.get("inventories")).as("tenant 2 holds no inventory").isEmpty();
        });
        assertThat(TENANT_1_OPENED.get()).as("one acquisition for tenant 1's batch").isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).as("one acquisition for tenant 2's batch").isEqualTo(1);
    }

    @Test
    void parentRowBound_aRowNamingATenantOutsideTheSet_failsThatElementOnly() {
        var result = execute(ENDORSED_FILMS, List.of(1));
        assertThat(result.getErrors())
            .anySatisfy(e -> assertThat(e.getMessage()).contains("'2' is not permitted for this request"));
        assertThat(endorsedFilms(result))
            .as("tenant 1's endorsement resolves; tenant 2's film is the refused element")
            .anySatisfy(f -> assertThat(f).isNotNull().containsEntry("title", "Tenant One Film"))
            .anySatisfy(f -> assertThat(f).isNull());
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    private static final String ENDORSED_FILMS_UNDER_TENANT_1 = "{ films(filmId: 1) { inventories {"
        + " store { endorsements { film { title } } } } } }";

    /** Every endorsed film title reached below the tenant-1-bound root, null for a refused one. */
    private static List<Object> titlesUnderTenant1(ExecutionResult result) {
        var titles = new java.util.ArrayList<Object>();
        for (var film : (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("films")) {
            for (var inventory : (List<Map<String, Object>>) film.get("inventories")) {
                var store = (Map<String, Object>) inventory.get("store");
                for (var endorsement : (List<Map<String, Object>>) store.get("endorsements")) {
                    var endorsed = (Map<String, Object>) endorsement.get("film");
                    titles.add(endorsed == null ? null : endorsed.get("title"));
                }
            }
        }
        return titles;
    }

    @Test
    void parentRowBound_theRowDecidesUnderAnotherBoundTenant() {
        // Reached under tenant 1, the endorsement of film 2 still finds film 2 in tenant 2's
        // database: tenant 1's database holds only rows carrying tenant 1.
        var result = execute(ENDORSED_FILMS_UNDER_TENANT_1);
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(titlesUnderTenant1(result))
            .contains("Tenant One Film", "Tenant Two Film")
            .doesNotContainNull();
        assertThat(TENANT_2_OPENED.get()).as("the row named tenant 2, so tenant 2 serves it").isEqualTo(1);
    }

    @Test
    void parentRowBound_underAnotherBoundTenant_aRowNamingATenantOutsideTheSetIsRefused() {
        var result = execute(ENDORSED_FILMS_UNDER_TENANT_1, List.of(1));
        assertThat(result.getErrors())
            .anySatisfy(e -> assertThat(e.getMessage()).contains("'2' is not permitted for this request"));
        assertThat(titlesUnderTenant1(result)).contains("Tenant One Film").containsNull();
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    private static String bookmarks(String note, String selection) {
        return "{ bookmarks(note: \"" + note + "\") { " + selection + " } }";
    }

    /** Each bookmark's selected value, keyed by the title of the film it bookmarks. */
    private static Map<String, Object> byBookmarkedTitle(ExecutionResult result, String field) {
        var out = new java.util.HashMap<String, Object>();
        for (var bookmark : (List<Map<String, Object>>) data(result, "bookmarks")) {
            out.put((String) ((Map<String, Object>) bookmark.get("film")).get("title"), bookmark.get(field));
        }
        return out;
    }

    @Test
    void parentRowBound_aListFieldReadsEachRowsTenant() {
        // Tenant 1 holds film 1's two inventories and tenant 2 holds none, so a list read on the
        // wrong tenant shows as a size mismatch, and the acquisitions show one batch per tenant.
        var result = execute(bookmarks(ROUTED_BOOKMARK_NOTE, "inventories { inventoryId }"));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var sizes = ((List<Map<String, Object>>) data(result, "bookmarks")).stream()
            .map(b -> ((List<?>) b.get("inventories")).size()).toList();
        assertThat(sizes).containsExactlyInAnyOrder(2, 0);
        assertThat(TENANT_1_OPENED.get()).as("one acquisition for tenant 1's batch").isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).as("one acquisition for tenant 2's batch").isEqualTo(1);

        var withTitles = execute(bookmarks(ROUTED_BOOKMARK_NOTE, "film { title } inventories { inventoryId }"));
        assertThat(byBookmarkedTitle(withTitles, "inventories"))
            .hasEntrySatisfying("Tenant One Film", inv -> assertThat((List<?>) inv).hasSize(2))
            .hasEntrySatisfying("Tenant Two Film", inv -> assertThat((List<?>) inv).isEmpty());
    }

    @Test
    void parentRowBound_aConnectionFieldPagesEachRowsTenant() {
        var result = execute(bookmarks(ROUTED_BOOKMARK_NOTE,
            "film { title } inventoriesConnection(first: 10) { edges { node { inventoryId } } }"));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(byBookmarkedTitle(result, "inventoriesConnection"))
            .hasEntrySatisfying("Tenant One Film",
                page -> assertThat((List<?>) ((Map<String, Object>) page).get("edges")).hasSize(2))
            .hasEntrySatisfying("Tenant Two Film",
                page -> assertThat((List<?>) ((Map<String, Object>) page).get("edges")).isEmpty());
    }

    @Test
    void parentRowBound_aRowWithNoTenantAnswersTheEmptyValueWithoutAConnection() {
        var result = execute(bookmarks(UNSET_BOOKMARK_NOTE, "film { title } inventories { inventoryId }"
            + " inventoriesConnection(first: 10) { edges { node { inventoryId } } pageInfo { hasNextPage } }"));
        var bookmarks = (List<Map<String, Object>>) data(result, "bookmarks");
        assertThat(bookmarks).singleElement().satisfies(bookmark -> {
            assertThat(bookmark.get("film")).as("single: null").isNull();
            assertThat((List<?>) bookmark.get("inventories")).as("list: empty").isEmpty();
            var page = (Map<String, Object>) bookmark.get("inventoriesConnection");
            assertThat((List<?>) page.get("edges")).as("connection: an empty page").isEmpty();
            assertThat((Map<String, Object>) page.get("pageInfo")).containsEntry("hasNextPage", false);
        });
        assertThat(TENANT_1_OPENED.get()).as("no tenant is named, so none is acquired").isZero();
        assertThat(TENANT_2_OPENED.get()).as("no tenant is named, so none is acquired").isZero();
    }

    // ===== Unknown divined tenant: request-level error before any SQL =====

    @Test
    void unknownDivinedTenant_errorsBeforeAnyTenantAcquisition() {
        // Tenant 99 is in the request set but hosted by no DataSource here: the hosting check.
        var result = execute("{ films(filmId: 99) { title } }", List.of(1, 2, 99));
        assertThat(result.getErrors())
            .as("an unconfigured tenant key is a request-level error")
            .isNotEmpty();
        // films is [Film!]!, so the field error nulls the whole data payload.
        Map<String, Object> data = result.getData();
        assertThat(data == null ? null : data.get("films")).isNull();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the error fires before any tenant connection is acquired")
            .isZero();
    }

    // ===== A wire-form tenant value: the key follows the column's own coercion =====

    private static List<Object> filmTitles(ExecutionResult result, String field) {
        return ((List<Map<String, Object>>) data(result, field)).stream().map(f -> f.get("title")).toList();
    }

    @Test
    void wireValue_theColumnCannotStore_isAClientErrorBeforeAnyConnection() {
        var result = execute("{ filmsByWireId(filmId: \"abc\") { title } }");
        assertThat(result.getErrors().toString())
            .contains("Tenant value 'abc' is not a value of the tenant column");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void wireValue_theColumnCannotStore_inANarrowedFanOut_isTheSameClientErrorNotAnEmptyList() {
        var result = execute("{ filmsNarrowableByWireId(filmId: \"abc\") { title } }");
        assertThat(result.getErrors().toString())
            .contains("Tenant value 'abc' is not a value of the tenant column");
        assertThat(((Map<String, Object>) result.getData()).get("filmsNarrowableByWireId")).isNull();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void wireValue_theColumnBindsByCoercion_routesToTheTenantTheSqlReads() {
        // film_id binds "1.5" as 1 in the WHERE clause; the router agrees with it.
        assertThat(filmTitles(execute("{ filmsByWireId(filmId: \"1.5\") { title } }"), "filmsByWireId"))
            .containsExactly("Tenant One Film");
        assertThat(TENANT_1_OPENED.get()).isPositive();
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void wireValue_theColumnBindsByCoercion_narrowsTheFanOutToThatTenant() {
        assertThat(filmTitles(execute("{ filmsNarrowableByWireId(filmId: \"1.5\") { title } }"),
                "filmsNarrowableByWireId"))
            .containsExactly("Tenant One Film");
        assertThat(TENANT_1_OPENED.get()).isPositive();
        assertThat(TENANT_2_OPENED.get()).as("the narrowing names tenant 1 only").isZero();
    }

    @Test
    void wireValue_aNumberThatWrapsTheColumn_isAClientErrorNotAnotherTenant() {
        // 4294967297 is 2^32 + 1: film_id is an int4, so a lenient coercion would route to tenant 1.
        var result = execute("{ filmsByWireId(filmId: \"4294967297\") { title } }");
        assertThat(result.getErrors().toString())
            .contains("Tenant value '4294967297' is not a value of the tenant column");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void wireValue_aPaddedNumber_keepsTheColumnsCoercion() {
        // jOOQ trims before it parses, and an authored tenant value keeps that documented coercion.
        assertThat(filmTitles(execute("{ filmsByWireId(filmId: \" 1\") { title } }"), "filmsByWireId"))
            .containsExactly("Tenant One Film");
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    // ===== A node id whose tenant slot does not decode is a malformed id =====

    /** A FilmActor id (actor 10, tenant 1's row) whose tenant slot, film_id, is not a film id. */
    private static final String TENANT_SLOT_ABC = NodeIdEncoder.encode("FilmActor", 10, "abc");

    @Test
    void node_tenantSlotThatDoesNotDecode_isTheMalformedIdError_withoutAConnection() {
        var result = execute("{ node(id: \"" + TENANT_SLOT_ABC + "\") { id } }");
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage()).isEqualTo(
                "Invalid node id \"" + TENANT_SLOT_ABC + "\" for this argument: not a valid FilmActor id");
            assertThat(error.getPath()).containsExactly("node");
        });
        assertThat(((Map<String, Object>) result.getData()).get("node")).isNull();
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get()).isZero();
    }

    @Test
    void nodes_tenantSlotThatDoesNotDecode_nullsThatSlotWithTheError_andTheRestResolves() {
        var result = execute("{ nodes(ids: [\"" + TENANT_SLOT_ABC + "\", \""
            + NodeIdEncoder.encodeFilmActor(20, 2) + "\"]) { ... on FilmActor { actorId } } }");
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage()).isEqualTo(
                "Invalid node id \"" + TENANT_SLOT_ABC + "\" for this argument: not a valid FilmActor id");
            assertThat(error.getPath()).containsExactly("nodes", 0);
        });
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("nodes"))
            .as("nodes is [Node]!: one bad id nulls its own element, not the field")
            .extracting(m -> m == null ? null : m.get("actorId"))
            .containsExactly(null, 20);
        assertThat(TENANT_1_OPENED.get()).as("the refused id names no tenant to open").isZero();
    }

    @Test
    void nodes_anUndecodableId_nullsItsElementWithTheError_andTheRestResolves() {
        var result = execute("{ nodes(ids: [\"" + NodeIdEncoder.encodeFilmActor(20, 2)
            + "\", \"ikke-en-id\"]) { ... on FilmActor { actorId } } }");
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage()).isEqualTo(
                "Invalid node id \"ikke-en-id\" for this argument: not a valid node id");
            assertThat(error.getPath()).containsExactly("nodes", 1);
        });
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("nodes"))
            .extracting(m -> m == null ? null : m.get("actorId"))
            .containsExactly(20, null);
    }

    @Test
    void entities_tenantSlotThatDoesNotDecode_nullsThatSlot_andTheRestResolves() {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}"))
            .query(INVENTORY_ENTITIES)
            .variables(Map.of("reps", List.of(
                Map.of("__typename", "FilmActor", "id", TENANT_SLOT_ABC),
                Map.of("__typename", "FilmActor", "id", NodeIdEncoder.encodeFilmActor(20, 2)))))
            .build());
        var entities = (List<Map<String, Object>>) data(result, "_entities");
        assertThat(entities)
            .as("a decode failure no longer throws out of the dispatch, so data survives")
            .extracting(m -> m == null ? null : m.get("actorId"))
            .containsExactly(null, 20);
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    @Test
    void deleteByNodeId_aKeyThatWrapsOntoAnExistingRow_writesNothing() {
        // 4294967306 is 2^32 + 10, which a lenient coercion wraps onto tenant 1's actor 10.
        String wrapped = NodeIdEncoder.encode("FilmActor", "4294967306", 1);
        var result = execute("mutation { deleteFilmActorByNodeId(in: { id: \"" + wrapped + "\" }) }");
        assertThat(result.getErrors()).as("an id that does not decode is the malformed-id failure").isNotEmpty();
        assertThat(result.getErrors().toString()).contains("not a valid FilmActor id");
        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            assertThat(t1.fetchCount(DSL.table("film_actor"), DSL.field("actor_id").eq(10)))
                .as("the row the key wraps onto is untouched").isEqualTo(1);
        }
    }

    // ===== A tenant the source refuses: an error where it was named, null in a lookup =====

    @Test
    void argumentRoutedTenantOutsideTheSet_isRefused_andItsDatabaseNeverOpened() {
        var result = execute("{ films(filmId: 2) { title } }", List.of(1));
        assertThat(result.getErrors())
            .as("the caller named a tenant the source refuses, so the refusal is an error, surfaced to the"
                + " client at the field's path (films is [Film!]!, and the refusal at that path is its only error)")
            .singleElement()
            .satisfies(e -> {
                assertThat(e.getMessage()).contains("'2' is not permitted for this request");
                assertThat(e.getPath()).containsExactly("films");
                assertThat(e.getLocations()).singleElement().satisfies(location -> {
                    assertThat(location.getLine()).isEqualTo(1);
                    assertThat(location.getColumn()).isEqualTo(3);
                });
            });
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    // ===== FetcherErrorResponse.clientErrorMessage rewords an unclaimed client error =====

    private static ExecutionResult executeReworded(String query, java.util.Collection<Integer> tenants) {
        return rewordingGraphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}", tenants))
            .query(query).build());
    }

    @Test
    void query_tenantOutsideTheSet_readsTheConfiguredClientErrorMessage() {
        var result = executeReworded("{ films(filmId: 2) { title } }", List.of(1));
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> {
                assertThat(e.getMessage()).isEqualTo("You do not have access to data from institusjonsnrEier = 2");
                assertThat(e.getPath()).containsExactly("films");
            });
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    @Test
    void dmlPayload_onTheErrorChannel_anUnclaimedClientErrorReadsTheConfiguredClientErrorMessage() {
        var result = executeReworded("mutation { retitleFilmsChecked(in: [{ id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Refused\" }])"
            + " { films { title } errors { __typename } } }", List.of(1));
        assertUnclaimedClientErrorSurfaced(result, "retitleFilmsChecked",
            "You do not have access to data from institusjonsnrEier = 2");
        assertThat(result.getErrors())
            .noneSatisfy(e -> assertThat(e.getMessage()).contains("is not permitted for this request"));
    }

    @Test
    void dmlPayload_aClaimedClientError_isNotReadThroughClientErrorMessage() {
        var result = executeReworded("mutation { retitleFilmsClaimed(in: [{ id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Never Written\" }])"
            + " { films { title } errors { __typename ... on FilmWriteClientError { path message } } } }",
            List.of(1));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("retitleFilmsClaimed");
        assertThat((List<Map<String, Object>>) payload.get("errors"))
            .singleElement()
            .satisfies(error -> assertThat(error.get("message"))
                .as("a claimed client error goes through matchedMessage, which this response leaves alone")
                .isEqualTo("Tenant '2' is not permitted for this request."));
    }

    @Test
    void nodeIdArgumentDecodedToATenantOutsideTheSet_isRefused() {
        var result = execute("mutation { updateFilmByNodeId(in: { id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Never Written\" }) { title } }", List.of(1));
        assertThat(result.getErrors())
            .as("the decoded key reaches the source as the boxed Integer it permits by, so this is the"
                + " source's refusal, not a silent pass")
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage()).contains("'2' is not permitted for this request"));
        assertThat(TENANT_2_OPENED.get()).isZero();
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchValue("select title from film where film_id = 2")).isEqualTo("Tenant Two Film");
        }
    }

    @Test
    void node_idOfATenantOutsideTheSet_answersNull_likeAnUnknownId() {
        var result = execute("{ node(id: \"" + NodeIdEncoder.encodeFilm(2) + "\") { id } }", List.of(1));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(((Map<String, Object>) result.getData()).get("node")).isNull();
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void nodes_batchSpanningTheSetsEdge_resolvesThePermittedTenant_andNullsTheOther() {
        String t1Actor = NodeIdEncoder.encodeFilmActor(10, 1);
        String t2Actor = NodeIdEncoder.encodeFilmActor(20, 2);

        var result = execute("{ nodes(ids: [\"" + t1Actor + "\", \"" + t2Actor + "\"]) {"
            + " ... on FilmActor { actorId } } }", List.of(1));
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("nodes"))
            .extracting(m -> m == null ? null : m.get("actorId"))
            .containsExactly(10, null);
        assertThat(TENANT_1_OPENED.get()).isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).as("the refused group takes no connection").isZero();
    }

    // ===== Node dispatch hands each resolved node its decoded tenant =====

    @Test
    void node_inheritedChildOfTheResolvedNode_readsTheDecodedTenant() {
        var node = (Map<String, Object>) data(execute("{ node(id: \"" + NodeIdEncoder.encodeFilm(1)
            + "\") { ... on Film { inventories { inventoryId } } } }"), "node");
        assertThat((List<?>) node.get("inventories"))
            .as("the batched child reads tenant 1's rows through the tenant the decoded id names")
            .hasSize(2);
        assertThat(TENANT_2_OPENED.get())
            .as("nothing in the operation touches the other tenant's database")
            .isZero();
    }

    @Test
    void nodes_batchSpanningTenants_eachNodesSubtreeReadsItsOwnTenant() {
        // Each tenant's database holds only its own film's scenes (one for film 1, three for
        // film 2), so a child batch shared between the two nodes, or run on the wrong tenant,
        // would answer one of them with the wrong count.
        var nodes = (List<Map<String, Object>>) data(execute("{ nodes(ids: [\""
            + NodeIdEncoder.encodeFilm(1) + "\", \"" + NodeIdEncoder.encodeFilm(2) + "\"])"
            + " { ... on Film { title stock { scenes { id } } } } }"), "nodes");
        assertThat(nodes).hasSize(2);
        assertThat(nodes.get(0).get("title")).isEqualTo("Tenant One Film");
        assertThat((List<?>) ((Map<String, Object>) nodes.get(0).get("stock")).get("scenes"))
            .as("tenant 1's batch").hasSize(1);
        assertThat(nodes.get(1).get("title")).isEqualTo("Tenant Two Film");
        assertThat((List<?>) ((Map<String, Object>) nodes.get(1).get("stock")).get("scenes"))
            .as("tenant 2's batch").hasSize(3);
    }

    @Test
    void nodes_refusedTenantsSlot_staysNullAndItsSubtreeNeverRuns() {
        var nodes = (List<Map<String, Object>>) data(execute("{ nodes(ids: [\""
            + NodeIdEncoder.encodeFilm(1) + "\", \"" + NodeIdEncoder.encodeFilm(2) + "\"])"
            + " { ... on Film { inventories { inventoryId } } } }", List.of(1)), "nodes");
        assertThat(nodes).hasSize(2);
        assertThat((List<?>) nodes.get(0).get("inventories"))
            .as("the permitted node's child resolves on its own tenant").hasSize(2);
        assertThat(nodes.get(1)).as("the refused tenant's node answers null").isNull();
        assertThat(TENANT_2_OPENED.get()).as("the refused node's subtree takes no connection").isZero();
    }

    // ===== The tenant slot: each mount learns the tenant it is mounting for =====

    @Test
    void mount_receivesEachRoutedTenant_andEmptyForTheDefaultSource() {
        String sub = "mount-probe-" + java.util.UUID.randomUUID();
        var result = executeAs("{ a: films(filmId: 1) { title } b: films(filmId: 2) { title }"
            + " languages { name } }", List.of(1, 2), sub);
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(mountedTenants(sub))
            .as("one mount per pinned connection, each told its own tenant")
            .containsExactlyInAnyOrder(java.util.Optional.of(1), java.util.Optional.of(2), java.util.Optional.empty());
    }

    @Test
    void mount_tenantsSharingOneDataSource_getOneMountEach_withTheirOwnKey() {
        DataSource shared = countingDataSource("tenant_1", null);
        String sub = "mount-probe-" + java.util.UUID.randomUUID();
        var source = Sources.multitenant("{\"sub\":\"" + sub + "\"}", countingDataSource(null, null), Map.of(1, shared, 2, shared));

        var result = graphql.execute(Graphitron.newOwnedExecutionInput(source)
            .query("{ a: films(filmId: 1) { title } b: films(filmId: 2) { title } }").build());
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(mountedTenants(sub))
            .as("session identity is per (connection, tenant): two keys on one pool are two mounts")
            .containsExactlyInAnyOrder(java.util.Optional.of(1), java.util.Optional.of(2));
    }

    // ===== ArgumentBound mutation: the input's tenant field routes the write =====

    @Test
    void mutation_routedByItsInputTenantField_writesOnlyThatTenantsDatabase() {
        var result = execute(
            "mutation { createInventory(in: { filmId: 2, storeId: 7 }) { inventoryId filmId film { title } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((Map<String, Object>) ((Map<String, Object>) result.getData()).get("createInventory"))
            .as("the row the write committed, read back from the tenant it was written to")
            .containsEntry("filmId", 2)
            .containsEntry("film", Map.of("title", "Tenant Two Film"))
            .extracting(m -> m.get("inventoryId"))
            .isNotNull();
        assertThat(TENANT_2_OPENED.get())
            .as("the write commits before its read-back and its payload's batched read, which run on the"
                + " same tenant connection")
            .isEqualTo(1);

        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchCount(DSL.table("inventory"), DSL.field("store_id").eq(7)))
                .as("the write landed in tenant 2's database")
                .isEqualTo(1);
            t2.execute("delete from inventory where store_id = 7");
        }
        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            assertThat(t1.fetchCount(DSL.table("inventory"), DSL.field("store_id").eq(7)))
                .as("no cross-tenant write")
                .isZero();
        }
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    // ===== Query.nodes: a batch spanning tenants partitions per decoded tenant =====

    @Test
    void nodes_batchSpanningTenants_partitionsPerDecodedTenant() {
        String t1Actor = NodeIdEncoder.encodeFilmActor(10, 1);
        String t2Actor = NodeIdEncoder.encodeFilmActor(20, 2);

        var result = execute("{ nodes(ids: [\"" + t1Actor + "\", \"" + t2Actor + "\"]) {"
            + " ... on FilmActor { actorId } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("nodes"))
            .as("each id resolves against its own tenant's database; a batch routed to one"
                + " tenant would null the other's slot")
            .extracting(m -> m == null ? null : m.get("actorId"))
            .containsExactly(10, 20);
        assertThat(TENANT_1_OPENED.get())
            .as("one tenant-homogeneous group pins one connection on tenant 1")
            .isEqualTo(1);
        assertThat(TENANT_2_OPENED.get())
            .as("one tenant-homogeneous group pins one connection on tenant 2")
            .isEqualTo(1);
    }

    // ===== Decoded-slot routing: the tenant sits inside the node id the write already decodes =====

    @Test
    void bulkDeleteByNodeId_idsAgreeingOnOneTenant_deletesOnlyThere() {
        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            t1.execute("insert into film_actor values (11, 1), (12, 1)");
        }
        String first = NodeIdEncoder.encodeFilmActor(11, 1);
        String second = NodeIdEncoder.encodeFilmActor(12, 1);

        var result = execute("mutation { deleteFilmActorsByNodeId(in: ["
            + "{ id: \"" + first + "\" }, { id: \"" + second + "\" }]) }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<?>) ((Map<String, Object>) result.getData()).get("deleteFilmActorsByNodeId"))
            .as("the mutation names no tenant; the routing decodes it out of the ids")
            .hasSize(2);
        assertThat(TENANT_2_OPENED.get())
            .as("the tenant is slot 1 of the decoded key, so the other database is never opened")
            .isZero();

        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            assertThat(t1.fetchCount(DSL.table("film_actor"),
                    DSL.field("actor_id").in(11, 12)))
                .as("the rows went from the divined tenant's database")
                .isZero();
        }
    }

    @Test
    void bulkDeleteByNodeId_idsMixingTenants_refusedBeforeAnySql() {
        String t1Actor = NodeIdEncoder.encodeFilmActor(10, 1);
        String t2Actor = NodeIdEncoder.encodeFilmActor(20, 2);

        var result = execute("mutation { deleteFilmActorsByNodeId(in: ["
            + "{ id: \"" + t1Actor + "\" }, { id: \"" + t2Actor + "\" }]) }");
        assertThat(result.getErrors())
            .as("a write is one statement on one connection, so a batch spanning tenants has no"
                + " correct execution and is refused rather than partitioned")
            .isNotEmpty();
        assertThat(result.getErrors().toString())
            .as("the refusal names the disagreement")
            .contains("disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the disagreement is found before any connection is acquired")
            .isZero();

        try (var t1 = DSL.using(SakilaDatabase.tenantUrl("tenant_1"), jdbcUser, jdbcPassword)) {
            assertThat(t1.fetchCount(DSL.table("film_actor"), DSL.field("actor_id").eq(10)))
                .as("neither tenant's row was touched").isEqualTo(1);
        }
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchCount(DSL.table("film_actor"), DSL.field("actor_id").eq(20)))
                .isEqualTo(1);
        }
    }

    @Test
    void malformedNodeId_surfacesTheOneDecodeFailureMessage() {
        var result = execute(
            "mutation { deleteFilmActorByNodeId(in: { id: \"not-a-node-id\" }) }");
        assertThat(result.getErrors())
            .as("routing decodes before the carrier does, so its failure is what the client sees;"
                + " it must be the same message the carrier's own decode would have raised")
            .isNotEmpty();
        assertThat(result.getErrors().toString())
            .contains("not a valid FilmActor id");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void updateKeyedByNodeId_routesOnTheArityOneDecodedKey() {
        var result = execute("mutation { updateFilmByNodeId(in: { id: \""
            + NodeIdEncoder.encodeFilm(2) + "\", title: \"Retitled Two\" }) { title } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((Map<String, Object>) ((Map<String, Object>) result.getData()).get("updateFilmByNodeId"))
            .extracting(m -> m.get("title")).isEqualTo("Retitled Two");
        assertThat(TENANT_1_OPENED.get())
            .as("the decoded key is the tenant itself; the other database is never opened")
            .isZero();

        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            t2.execute("update film set title = 'Tenant Two Film' where film_id = 2");
        }
    }

    @Test
    void updateKeyedByNodeId_routesOnTheCompositeKeysMiddleSlot() {
        var result = execute("mutation { updateFilmActorNoteByNodeId(in: { id: \""
            + NodeIdEncoder.encodeFilmActorNote(20, 2, "nob") + "\", noteTxt: \"After\" }) }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(TENANT_1_OPENED.get())
            .as("the tenant is slot 1 of a three-column key; the other database is never opened")
            .isZero();

        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchValue("select note_txt from film_actor_note where actor_id = 20"))
                .as("the row was updated in the divined tenant's database").isEqualTo("After");
            t2.execute("update film_actor_note set note_txt = 'Before' where actor_id = 20");
        }
    }

    // ===== An empty patch (only the key sent) reads the row back on the tenant the key names =====

    /** A tenant-2 row's version: {@code xmin} moves on any UPDATE, so an unchanged one means no write. */
    private static String tenant2RowVersion(String table, String where) {
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            return t2.fetchValue("select xmin::text from " + table + " where " + where).toString();
        }
    }

    @Test
    void updateEmptyPatch_readsTheRowBackOnTheDivinedTenant() {
        String version = tenant2RowVersion("film", "film_id = 2");
        var result = execute("mutation { updateFilmByNodeId(in: { id: \""
            + NodeIdEncoder.encodeFilm(2) + "\" }) { title } }");
        assertThat((Map<String, Object>) data(result, "updateFilmByNodeId"))
            .as("the row is echoed from the tenant its key names").containsEntry("title", "Tenant Two Film");
        assertThat(TENANT_2_OPENED.get()).as("the key read ran on the divined tenant").isPositive();
        assertThat(TENANT_1_OPENED.get()).as("the other tenant's database is never opened").isZero();
        assertThat(tenant2RowVersion("film", "film_id = 2")).as("no UPDATE touched the row").isEqualTo(version);
    }

    @Test
    void updateEmptyPatch_encodedReturn_echoesTheIdOnTheDivinedTenant() {
        String id = NodeIdEncoder.encodeFilmActorNote(20, 2, "nob");
        String version = tenant2RowVersion("film_actor_note", "actor_id = 20");
        var result = execute("mutation { updateFilmActorNoteByNodeId(in: { id: \"" + id + "\" }) }");
        assertThat(data(result, "updateFilmActorNoteByNodeId")).isEqualTo(id);
        assertThat(TENANT_1_OPENED.get()).isZero();
        assertThat(tenant2RowVersion("film_actor_note", "actor_id = 20")).isEqualTo(version);
    }

    @Test
    void bulkUpdateEmptyPatch_encodedReturn_echoesEveryIdThroughTheValuesJoin() {
        String scene2 = NodeIdEncoder.encodeFilmScene(2, 2);
        String scene3 = NodeIdEncoder.encodeFilmScene(2, 3);
        String version2 = tenant2RowVersion("film_scene", "film_id = 2 and scene_no = 2");
        String version3 = tenant2RowVersion("film_scene", "film_id = 2 and scene_no = 3");
        var result = execute("mutation { updateFilmSceneParents(in: ["
            + "{ id: \"" + scene2 + "\" }, { id: \"" + scene3 + "\" }]) }");
        assertThat((List<Object>) data(result, "updateFilmSceneParents")).containsExactlyInAnyOrder(scene2, scene3);
        assertThat(TENANT_1_OPENED.get()).isZero();
        assertThat(tenant2RowVersion("film_scene", "film_id = 2 and scene_no = 2")).isEqualTo(version2);
        assertThat(tenant2RowVersion("film_scene", "film_id = 2 and scene_no = 3")).isEqualTo(version3);
    }

    @Test
    void insertWithFkTargetNodeIdReference_routesOnTheLiftedColumn() {
        var result = execute("mutation { createInventoryByFilmRef(in: { filmRef: \""
            + NodeIdEncoder.encodeFilm(2) + "\", storeId: 9 }) { inventoryId } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();

        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchCount(DSL.table("inventory"), DSL.field("store_id").eq(9)))
                .as("the decoded Film key lifted onto inventory.film_id, which is the tenant")
                .isEqualTo(1);
            t2.execute("delete from inventory where store_id = 9");
        }
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    @Test
    void readFilteredByNodeIds_routesOnTheDecodedSlot() {
        var result = execute("{ filmActorsByNodeId(ids: [\""
            + NodeIdEncoder.encodeFilmActor(20, 2) + "\"]) { actorId } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>)
                ((Map<String, Object>) result.getData()).get("filmActorsByNodeId"))
            .extracting(m -> m.get("actorId"))
            .containsExactly(20);
        assertThat(TENANT_1_OPENED.get())
            .as("before the projection axis this handed the base64 id to the tenant lookup and"
                + " failed at request time")
            .isZero();
    }

    @Test
    void readFilteredByNodeIds_idsNamingTwoTenants_isRefusedBeforeAnyConnection() {
        // Nothing but the ids names the tenant, so there is no one tenant to read: still refused.
        var result = execute("{ filmActorsByNodeId(ids: [\"" + NodeIdEncoder.encodeFilmActor(10, 1)
            + "\", \"" + NodeIdEncoder.encodeFilmActor(20, 2) + "\"]) { actorId } }");
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the disagreement precedes acquisition")
            .isZero();
    }

    // ===== A filter id beside a required tenant value is one more value that must agree =====

    private static ExecutionResult filmActorsWhere(String filter, java.util.Collection<Integer> tenants) {
        return execute("{ filmActorsWhere(filter: " + filter + ", first: 10)"
            + " { totalCount edges { node { actorId } } } }", tenants);
    }

    private static List<Object> actorIds(Map<String, Object> connection) {
        return ((List<Map<String, Object>>) connection.get("edges")).stream()
            .map(e -> ((Map<String, Object>) e.get("node")).get("actorId"))
            .toList();
    }

    @Test
    void filterIdsBesideTheTenantValue_agreeing_readTheListedRowsOfThatTenant() {
        var connection = (Map<String, Object>) data(filmActorsWhere("{ filmId: 1, actors: [\""
            + NodeIdEncoder.encodeFilmActor(10, 1) + "\"] }", List.of(1, 2)), "filmActorsWhere");
        assertThat(actorIds(connection)).containsExactly(10);
        assertThat(connection.get("totalCount"))
            .as("the aggregate runs under the same filter, on the same tenant")
            .isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void filterIdsBesideTheTenantValue_aForeignId_isRefusedBeforeAnyConnection() {
        // Before, the id naming tenant 2 matched no row and the field answered tenant 1's actor.
        var result = filmActorsWhere("{ filmId: 1, actors: [\"" + NodeIdEncoder.encodeFilmActor(10, 1)
            + "\", \"" + NodeIdEncoder.encodeFilmActor(20, 2) + "\"] }", List.of(1, 2));
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the disagreement precedes acquisition")
            .isZero();
    }

    @Test
    void filterIdsBesideTheTenantValue_onlyForeignIds_areRefusedBeforeAnyConnection() {
        // Before, this answered an empty page.
        var result = filmActorsWhere("{ filmId: 1, actors: [\""
            + NodeIdEncoder.encodeFilmActor(20, 2) + "\"] }", List.of(1, 2));
        assertThat(result.getErrors().toString()).contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void filterIdsBesideTheTenantValue_aTenantOutsideTheSet_isStillRefused() {
        // The values agree on tenant 2, which the request may not read.
        var result = filmActorsWhere("{ filmId: 2, actors: [\""
            + NodeIdEncoder.encodeFilmActor(20, 2) + "\"] }", List.of(1));
        assertThat(result.getErrors())
            .singleElement()
            .satisfies(e -> assertThat(e.getMessage()).contains("'2' is not permitted for this request"));
        assertThat(TENANT_2_OPENED.get()).as("no connection to a refused tenant is taken").isZero();
    }

    // ===== An id of several node types beside a value that routes the call agrees with it =====

    private static ExecutionResult occupantBesideFilm(int filmId, String occupant) {
        return execute("{ occupantBesideFilm(filmId: " + filmId + ", occupant: \"" + occupant + "\") }");
    }

    @Test
    void severalTypesIdBesideTheTenantValue_agreeing_routesTheCall() {
        // Before, the union's id refused the field at build time whatever else named its tenant.
        assertThat(data(occupantBesideFilm(1, NodeIdEncoder.encodeFilmActor(10, 1)), "occupantBesideFilm"))
            .isEqualTo("film_actor:10,1");
        assertThat(data(occupantBesideFilm(2, NodeIdEncoder.encodeFilm(2)), "occupantBesideFilm"))
            .isEqualTo("film:2");
    }

    @Test
    void severalTypesIdBesideTheTenantValue_namingAnotherTenant_isRefusedBeforeAnyConnection() {
        assertThat(occupantBesideFilm(1, NodeIdEncoder.encodeFilmActor(20, 2)).getErrors().toString())
            .as("an id of the member keyed by actor and film")
            .contains("Tenant bindings disagree");
        assertThat(occupantBesideFilm(1, NodeIdEncoder.encodeFilm(2)).getErrors().toString())
            .as("an id of the member keyed by film")
            .contains("Tenant bindings disagree");
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("the disagreement precedes acquisition")
            .isZero();
    }

    @Test
    void nestedChildUnderAnInheritedTenant_aForeignFilterIdMatchesNothing() {
        // The parent fixes the tenant ahead of any argument, so the filter id was always filter-only.
        var films = (List<Map<String, Object>>) data(
            execute("{ films(filmId: 1) { stock { scenesWhere(filter: { scene: \""
                + NodeIdEncoder.encodeFilmScene(2, 2) + "\" }) { id } } } }"), "films");
        assertThat(films).hasSize(1);
        assertThat(scenesWhere(films.get(0))).isEmpty();
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    // ===== A self-FK reference whose key embeds the tenant: co-bound, agreement-checked =====

    @Test
    void updateSceneParent_sameTenantParent_repointsTheRowInItsOwnTenant() {
        var result = execute("mutation { updateFilmSceneParent(in: { id: \""
            + NodeIdEncoder.encodeFilmScene(2, 2) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(2, 1) + "\" }) }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(TENANT_1_OPENED.get())
            .as("id and parent agree on tenant 2; the other database is never opened")
            .isZero();

        assertThat(tenant2SceneParent(2)).isEqualTo(1);
    }

    @Test
    void updateSceneParent_crossTenantParent_refusedBeforeAnythingIsWritten() {
        var result = execute("mutation { updateFilmSceneParent(in: { id: \""
            + NodeIdEncoder.encodeFilmScene(2, 2) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(1, 1) + "\" }) }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().toString())
            .as("the id and the parent both bind film_id, the tenant column, and must agree: the write's"
                + " agreement check refuses it, not the per-tenant foreign key")
            .contains("Conflicting values supplied for");
        assertThat(TENANT_1_OPENED.get())
            .as("the write routes on the id's tenant; the parent's database is never opened")
            .isZero();

        assertThat(tenant2SceneParent(2)).isNull();
    }

    @Test
    void updateSceneParent_omittedParent_routesOnTheIdAlone() {
        var result = execute("mutation { updateFilmSceneParent(in: { id: \""
            + NodeIdEncoder.encodeFilmScene(2, 2) + "\", label: \"x\" }) }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(TENANT_1_OPENED.get()).isZero();

        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            assertThat(t2.fetchValue("select label from film_scene where film_id = 2 and scene_no = 2"))
                .isEqualTo("x");
        }
    }

    @Test
    void bulkUpdateSceneParents_anyRowNamingAnotherTenant_refusesTheWholeCall() {
        var result = execute("mutation { updateFilmSceneParents(in: ["
            + "{ id: \"" + NodeIdEncoder.encodeFilmScene(2, 2) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(2, 1) + "\" },"
            + "{ id: \"" + NodeIdEncoder.encodeFilmScene(2, 3) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(1, 1) + "\" }]) }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().toString()).contains("Conflicting values supplied for");
        assertThat(TENANT_1_OPENED.get()).isZero();
        assertThat(tenant2SceneParent(2)).as("neither row changed").isNull();
        assertThat(tenant2SceneParent(3)).isNull();

        var agreeing = execute("mutation { updateFilmSceneParents(in: ["
            + "{ id: \"" + NodeIdEncoder.encodeFilmScene(2, 2) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(2, 1) + "\" },"
            + "{ id: \"" + NodeIdEncoder.encodeFilmScene(2, 3) + "\", parent: \""
            + NodeIdEncoder.encodeFilmScene(2, 1) + "\" }]) }");
        assertThat(agreeing.getErrors()).as("errors: " + agreeing.getErrors()).isEmpty();
        assertThat(TENANT_1_OPENED.get()).isZero();
        assertThat(tenant2SceneParent(2)).isEqualTo(1);
        assertThat(tenant2SceneParent(3)).isEqualTo(1);
    }

    // ===== A keyed entity: each representation resolves on the tenant its key names =====

    private static final String INVENTORY_ENTITIES = "query Q($reps: [_Any!]!) {"
        + " _entities(representations: $reps) { __typename"
        + " ... on Inventory { inventoryId film { title } store { storeId } }"
        + " ... on FilmActor { actorId } } }";

    private static Map<String, Object> inventoryRep(int inventoryId, int filmId) {
        return Map.of("__typename", "Inventory", "inventoryId", inventoryId, "filmId", filmId);
    }

    private static List<Map<String, Object>> entities(java.util.Collection<Integer> tenants,
                                                      List<Map<String, Object>> reps) {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}", tenants))
            .query(INVENTORY_ENTITIES).variables(Map.of("reps", reps)).build());
        return (List<Map<String, Object>>) data(result, "_entities");
    }

    @Test
    void keyedEntity_resolvesOnTheTenantItsKeyNames_andItsSubtreeReadsThere() {
        var entities = entities(List.of(1, 2),
            List.of(inventoryRep(1, 1), inventoryRep(foreignInventoryId, 1), inventoryRep(999, 1)));
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).containsEntry("inventoryId", 1);
        assertThat((Map<String, Object>) entities.get(0).get("film"))
            .as("the batched child reads tenant 1's film through the tenant the key named")
            .containsEntry("title", "Tenant One Film");
        assertThat((Map<String, Object>) entities.get(0).get("store"))
            .as("the global child reads the empty key, the default source, which holds store 1")
            .containsEntry("storeId", 1);
        assertThat(entities.get(1))
            .as("tenant 1's database holds the row, but it names film 2, so it is not tenant 1's")
            .isNull();
        assertThat(entities.get(2)).as("an unknown id").isNull();
        assertThat(TENANT_1_OPENED.get()).as("one connection serves the entities and the film").isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void keyedEntity_aTenantTheSourceRefuses_answersNull_andTheRestOfTheBatchResolves() {
        var entities = entities(List.of(1), List.of(
            inventoryRep(1, 1),
            Map.of("__typename", "FilmActor", "id", NodeIdEncoder.encodeFilmActor(20, 2)),
            inventoryRep(1, 2)));
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).containsEntry("inventoryId", 1);
        assertThat(entities.get(1)).as("the refused tenant's representation reads like an unknown id").isNull();
        assertThat(entities.get(2)).isNull();
        assertThat(TENANT_1_OPENED.get()).isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).as("no connection is taken for the refused tenant").isZero();
    }

    @Test
    void keyedEntity_aKeyWithoutTheTenantColumn_readsOnTheKeyWithNoTenant() {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}", List.of(1, 2)))
            .query("query Q($reps: [_Any!]!) { _entities(representations: $reps) { __typename"
                + " ... on Inventory { inventoryId } } }")
            .variables(Map.of("reps", List.of(
                Map.of("__typename", "Inventory", "inventoryId", 1),
                inventoryRep(1, 1))))
            .build());
        var entities = (List<Map<String, Object>>) data(result, "_entities");
        assertThat(entities).hasSize(2);
        assertThat(entities.get(0)).as("the key names no tenant, so the default source answers")
            .containsEntry("inventoryId", 1);
        assertThat(entities.get(1)).containsEntry("inventoryId", 1);
        assertThat(DEFAULT_OPENED.get()).as("the tenant-less key reads the default source").isEqualTo(1);
        assertThat(TENANT_1_OPENED.get()).as("the keyed representation reads its own tenant").isEqualTo(1);
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void keyedEntity_aListPastTheRepresentationLimitFailsTheField_beforeAnyKeyIsRead() {
        var limited = new GraphitronRuntime(SQLDialect.POSTGRES).withRepresentationLimit(env -> 2)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
        var result = limited.execute(Graphitron.newOwnedExecutionInput(source("{\"sub\":\"test-user\"}", List.of(1, 2)))
            .query(INVENTORY_ENTITIES)
            .variables(Map.of("reps", List.of(inventoryRep(1, 1),
                Map.of("__typename", "FilmActor", "id", "not-a-node-id"), inventoryRep(1, 2))))
            .build());
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getPath()).isEqualTo(List.of("_entities"));
            assertThat(error.getMessage()).startsWith("_entities takes at most 2 representations in one request");
        });
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get() + DEFAULT_OPENED.get())
            .as("no connection is taken for a refused field").isZero();
    }

    // ===== An empty list names no tenant: an empty answer, or a readable refusal =====

    private static void assertNoTenantOpened() {
        assertThat(TENANT_1_OPENED.get() + TENANT_2_OPENED.get())
            .as("an empty request names no tenant, so no tenant database is opened").isZero();
    }

    @Test
    void emptyList_directReturnDelete_answersEmptyWithoutRouting() {
        assertThat((List<?>) data(execute("mutation { deleteFilmActorsByNodeId(in: []) }"),
            "deleteFilmActorsByNodeId")).isEmpty();
        assertNoTenantOpened();
    }

    @Test
    void emptyList_bulkUpdate_answersEmptyAheadOfItsDialectGuard() {
        assertThat((List<?>) data(execute("mutation { updateFilmSceneParents(in: []) }"),
            "updateFilmSceneParents")).isEmpty();
        assertNoTenantOpened();
    }

    @Test
    void emptyList_dmlPayloadOnTheErrorChannel_answersAnEmptyPayload() {
        var payload = (Map<String, Object>) data(execute(
            "mutation { retitleFilmsChecked(in: []) { films { title } errors { __typename } } }"),
            "retitleFilmsChecked");
        assertThat((List<?>) payload.get("films")).isEmpty();
        assertThat(payload).containsEntry("errors", null);
        assertNoTenantOpened();
    }

    @Test
    void emptyList_projectedBulkDml_answersEmpty_andANonEmptyBatchStillRoutes() {
        assertThat((List<?>) data(execute("mutation { retitleFilms(in: []) { title } }"), "retitleFilms"))
            .isEmpty();
        assertNoTenantOpened();

        try {
            var films = (List<Map<String, Object>>) data(execute("mutation { retitleFilms(in: [{ id: \""
                + NodeIdEncoder.encodeFilm(2) + "\", title: \"Retitled\" }]) { title } }"), "retitleFilms");
            assertThat(films).extracting(f -> f.get("title")).containsExactly("Retitled");
            assertThat(TENANT_1_OPENED.get()).isZero();
            assertThat(TENANT_2_OPENED.get()).isPositive();
        } finally {
            try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
                t2.execute("update film set title = 'Tenant Two Film' where film_id = 2");
            }
        }
    }

    @Test
    void emptyList_listAnswerServiceOnTheErrorChannel_answersAnEmptyPayloadWithoutCallingIt() {
        // The service throws on an empty batch, so a clean answer proves it was not called.
        var payload = (Map<String, Object>) data(execute(
            "mutation { rateFilmsAsRecords(in: []) { films { title } errors { __typename } } }"),
            "rateFilmsAsRecords");
        assertThat((List<?>) payload.get("films")).isEmpty();
        assertThat(payload).containsEntry("errors", null);
        assertNoTenantOpened();

        var routed = (Map<String, Object>) data(execute("mutation { rateFilmsAsRecords(in: [{ film: \""
            + NodeIdEncoder.encodeFilm(1) + "\" }]) { films { title } errors { __typename } } }"),
            "rateFilmsAsRecords");
        assertThat((List<Map<String, Object>>) routed.get("films"))
            .extracting(f -> f.get("title")).containsExactly("Tenant One Film");
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void emptyList_tableReturningService_answersEmptyWithoutCallingIt() {
        assertThat((List<?>) data(execute("mutation { rateFilmsAsFilms(in: []) { title } }"),
            "rateFilmsAsFilms")).isEmpty();
        assertNoTenantOpened();

        var films = (List<Map<String, Object>>) data(execute("mutation { rateFilmsAsFilms(in: [{ film: \""
            + NodeIdEncoder.encodeFilm(2) + "\" }]) { title } }"), "rateFilmsAsFilms");
        assertThat(films).extracting(f -> f.get("title")).containsExactly("Tenant Two Film");
        assertThat(TENANT_1_OPENED.get()).isZero();
    }

    @Test
    void emptyList_keyedLookup_answersEmpty() {
        assertThat((List<?>) data(execute("{ filmsByKey(filmId: []) { title } }"), "filmsByKey")).isEmpty();
        assertNoTenantOpened();

        var films = (List<Map<String, Object>>) data(execute("{ filmsByKey(filmId: [1]) { title } }"),
            "filmsByKey");
        assertThat(films).extracting(f -> f.get("title")).containsExactly("Tenant One Film");
        assertThat(TENANT_2_OPENED.get()).isZero();
    }

    @Test
    void emptyList_serviceReturningItsOwnPayloadClass_isRefusedReadably() {
        var result = execute("mutation { rateFilms(in: []) { films { title } } }");
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getMessage()).isEqualTo("Mutation.rateFilms names no"
                + " tenant: its tenant is read from the elements of 'in', which is empty."));
        assertNoTenantOpened();
    }

    @Test
    void emptyList_listFilter_isRefusedReadably() {
        var result = execute("{ filmActorsByNodeId(ids: []) { actorId } }");
        // The field is non-null; the refusal carries its path, so graphql-java adds no null-bubbling
        // error beside it.
        assertThat(result.getErrors()).extracting(GraphQLError::getMessage)
            .containsExactly("Query.filmActorsByNodeId names no tenant: its tenant is read from the"
                + " elements of 'ids', which is empty.");
        assertNoTenantOpened();
    }

    // ===== helpers =====

    private static Object tenant2SceneParent(int sceneNo) {
        try (var t2 = DSL.using(SakilaDatabase.tenantUrl("tenant_2"), jdbcUser, jdbcPassword)) {
            return t2.fetchValue(
                "select parent_scene_no from film_scene where film_id = 2 and scene_no = " + sceneNo);
        }
    }

    /**
     * A DataSource over one database, optionally counting acquisitions. {@code database} null
     * targets the container's main database (the default source).
     */
    private static DataSource countingDataSource(String database, AtomicInteger counter) {
        String url = database == null ? jdbcUrl : SakilaDatabase.tenantUrl(database);
        return (DataSource) Proxy.newProxyInstance(
            TenantDivinedRoutingExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    if (counter != null) counter.incrementAndGet();
                    return SakilaDatabase.connect(url, jdbcUser, jdbcPassword);
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "tenantDataSource:" + (database == null ? "default" : database);
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
    }
}
