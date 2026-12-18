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
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution proof of a child connection over an interface a discriminator tells apart, routed by its
 * parent row's tenant, over the multi-tenant fixture package ({@code <tenantColumn>film_id</tenantColumn>}).
 * {@code Query.shelves} reads the global {@code film_shelf} on the key with no tenant, and each shelf's
 * {@code items} page is loaded by the store on the tenant its {@code tenant_film} names, read off the
 * second column of the shelf's key: the shelves of one tenant share one keyed statement on that tenant's
 * connection, and each tenant's shelves get a statement of their own.
 *
 * <p>The tests are consumers of the shared database, which they do not own. A tenant is a connection,
 * not a database: each pool opens a connection to the shared database and records the SQL of every
 * statement prepared on it under its own name, so which pool a statement ran on says which tenant's key
 * it was routed to.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class TenantParentRowConnectionExecutionTest {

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

    /** Each shelf's label and its items' type and title, in order. */
    private static Map<String, List<String>> itemsByShelf(ExecutionResult result) {
        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var shelves = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("shelves");
        var out = new java.util.LinkedHashMap<String, List<String>>();
        for (var shelf : shelves) {
            var page = (Map<String, Object>) shelf.get("items");
            out.put((String) shelf.get("label"), ((List<Map<String, Object>>) page.get("nodes")).stream()
                .map(node -> node.get("__typename") + " " + node.get("title")).toList());
        }
        return out;
    }

    /** The statements {@code pool} prepared reading shelf items. */
    private static List<String> itemStatements(String pool) {
        return STATEMENTS.stream()
            .filter(entry -> entry.startsWith(pool + ": ") && entry.contains("shelf_item"))
            .toList();
    }

    @Test
    void eachShelfsItemsArePagedOnItsTenantsKey_oneKeyedStatementPerTenant() {
        var result = execute("{ shelves { label items { nodes { __typename title } } } }");

        assertThat(itemsByShelf(result)).containsExactly(
            Map.entry("Front of tenant 1", List.of("ShelfBook Alpha guide", "ShelfDisc Alpha score")),
            Map.entry("Front of tenant 2", List.of("ShelfDisc Gamma score", "ShelfBook Gamma guide")),
            Map.entry("Back of tenant 1", List.of("ShelfBook Beta guide")));
        assertThat(itemStatements("tenant1"))
            .as("tenant 1's two shelves batched into one keyed statement on tenant 1's connection").hasSize(1);
        assertThat(itemStatements("tenant2")).as("tenant 2's shelf on tenant 2's own").hasSize(1);
        assertThat(itemStatements("default")).as("no item is read on the key with no tenant").isEmpty();
        assertThat(STATEMENTS).filteredOn(entry -> entry.contains("film_shelf") && !entry.contains("shelf_item"))
            .as("the global shelves on the key with no tenant")
            .singleElement().satisfies(entry -> assertThat(entry).startsWith("default: "));
    }

    @Test
    void aPageOfOnePerShelf_staysOneStatementPerTenant() {
        var result = execute("{ shelves { label items(first: 1) { nodes { __typename title } } } }");

        assertThat(itemsByShelf(result)).containsExactly(
            Map.entry("Front of tenant 1", List.of("ShelfBook Alpha guide")),
            Map.entry("Front of tenant 2", List.of("ShelfDisc Gamma score")),
            Map.entry("Back of tenant 1", List.of("ShelfBook Beta guide")));
        assertThat(itemStatements("tenant1")).hasSize(1);
        assertThat(itemStatements("tenant2")).hasSize(1);
    }

    /** A pool whose connections open on the shared database and record their statements under {@code pool}. */
    private static DataSource dataSource(String pool) {
        return (DataSource) Proxy.newProxyInstance(
            TenantParentRowConnectionExecutionTest.class.getClassLoader(),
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
            TenantParentRowConnectionExecutionTest.class.getClassLoader(),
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
