package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.multitenant.Graphitron;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronRuntime;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which connection a read below a tenant's row runs on, over the multi-tenant fixture package
 * ({@code <tenantColumn>film_id</tenantColumn>}): a global table's rows on the key with no tenant, a page
 * of them as a single one, and the tenant's own records an {@code @externalField} hands over on the tenant's.
 *
 * <p>The tests are consumers of the shared database, which they do not own. A tenant is a connection,
 * not a database: each pool opens a connection to the shared database and records the SQL of every
 * statement prepared on it under its own name, so which pool a statement ran on says which key it was
 * routed to.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class TenantRowToGlobalExecutionTest {

    static String jdbcUrl, jdbcUser, jdbcPassword;
    static GraphQL graphql;

    /** The statements each pool prepared in one test, as {@code pool: sql}. */
    static final List<String> STATEMENTS = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void start() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();
        graphql = new GraphitronRuntime(SQLDialect.POSTGRES).newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @BeforeEach
    void forget() {
        STATEMENTS.clear();
    }

    private static ExecutionResult execute(String query) {
        var source = Sources.multitenant("{}", dataSource("default"),
            Map.of(1, dataSource("tenant1"), 2, dataSource("tenant2")));
        return graphql.execute(Graphitron.newOwnedExecutionInput(source).query(query).build());
    }

    /** What {@code field} answers on each inventory of film 1 and of film 2, one tenant each. */
    private static List<Object> belowEachTenantsInventories(String field, String selection) {
        var result = execute("{ a: films(filmId: 1) { inventories { " + field + " " + selection + " } }"
            + " b: films(filmId: 2) { inventories { " + field + " " + selection + " } } }");
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var data = (Map<String, Object>) result.getData();
        return Stream.of("a", "b")
            .flatMap(alias -> ((List<Map<String, Object>>) data.get(alias)).stream())
            .flatMap(film -> ((List<Map<String, Object>>) film.get("inventories")).stream())
            .map(inventory -> inventory.get(field)).toList();
    }

    /** The pools a statement holding every one of {@code texts} was prepared on. */
    private static List<String> poolsReading(String... texts) {
        return STATEMENTS.stream().filter(entry -> Arrays.stream(texts).allMatch(entry::contains))
            .map(entry -> entry.substring(0, entry.indexOf(": "))).distinct().sorted().toList();
    }

    @Test
    void aGlobalRowBelowATenantsRow_isReadWithNoTenant_singleAndPaged() {
        assertThat(belowEachTenantsInventories("store", "{ storeId }"))
            .containsExactly(Map.of("storeId", 1), Map.of("storeId", 1));
        assertThat(poolsReading("from \"public\".\"store\"")).containsExactly("default");

        STATEMENTS.clear();
        assertThat(belowEachTenantsInventories("storesConnection", "{ nodes { storeId } }"))
            .containsExactly(Map.of("nodes", List.of(Map.of("storeId", 1))), Map.of("nodes", List.of(Map.of("storeId", 1))));
        assertThat(poolsReading("from \"public\".\"store\"")).containsExactly("default");
    }

    @Test
    void recordsAnExternalFieldHandsOver_areReReadAtTheTenantOfTheRowHandingThem() {
        assertThat(belowEachTenantsInventories("filmCardData", "{ film { title } }")).containsExactly(
            Map.of("film", Map.of("title", "ACADEMY DINOSAUR")), Map.of("film", Map.of("title", "ACE GOLDFINGER")));
        assertThat(poolsReading("\"filmInput\"")).containsExactly("tenant1", "tenant2");

        STATEMENTS.clear();
        assertThat(belowEachTenantsInventories("filmBundle", "{ films { title } }")).containsExactly(
            Map.of("films", List.of(Map.of("title", "ACADEMY DINOSAUR"))),
            Map.of("films", List.of(Map.of("title", "ACE GOLDFINGER"))));
        assertThat(poolsReading("\"filmsInput\"")).containsExactly("tenant1", "tenant2");

        STATEMENTS.clear();
        assertThat(belowEachTenantsInventories("filmRef", "{ actors { actorId } }")).containsExactly(
            Map.of("actors", List.of(Map.of("actorId", 1), Map.of("actorId", 2))),
            Map.of("actors", List.of(Map.of("actorId", 1), Map.of("actorId", 3))));
        assertThat(poolsReading("\"actorsInput\"")).containsExactly("tenant1", "tenant2");
    }

    /** A pool whose connections open on the shared database and record their statements under {@code pool}. */
    private static DataSource dataSource(String pool) {
        return (DataSource) Proxy.newProxyInstance(
            TenantRowToGlobalExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> recording(pool, SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword));
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "dataSource:" + pool;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static Connection recording(String pool, Connection real) {
        return (Connection) Proxy.newProxyInstance(
            TenantRowToGlobalExecutionTest.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                if (method.getName().equals("prepareStatement")) {
                    STATEMENTS.add(pool + ": " + args[0]);
                }
                try {
                    return method.invoke(real, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }
}
