package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronTransactionProvider.CommitPolicy;
import no.sikt.graphitron.generated.multitenant.schema.OwnedConnections;
import no.sikt.graphitron.generated.multitenant.schema.OwnedConnections.Outcome;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier proof of the {@code OwnedConnections.scatter} substrate against real PostgreSQL,
 * over the multi-tenant fixture package (compiled with {@code <tenantColumn>film_id</tenantColumn>}):
 * genuinely parallel execution under the cap, per-tenant connection identity intact under
 * concurrency, an empty-result tenant coming back {@code Success}-empty (distinct from
 * {@code Failed}), and {@code releaseAll} after a concurrent scatter leaking nothing (asserted via
 * open/close connection counts). The unit-tier sibling ({@code TenantScatterSubstrateTest} in the
 * generator module) pins the cap, deadline, ordering, re-entrancy, and straggler contracts over
 * fake JDBC; this class proves the same helper drives real connections.
 *
 * <p>The tests are consumers of the shared database, which they do not own, and assume other
 * classes write to it at the same moment. A tenant is a connection, not a database: each tenant's
 * {@code DataSource} opens a connection to the shared database and names it with
 * {@code application_name}, so what a worker reads off its connection says which tenant's connection
 * it ran on.
 */
@ExecutionTier
class TenantScatterExecutionTest {

    static String jdbcUrl, jdbcUser, jdbcPassword;

    /** What each tenant's connection names itself, and so what a worker reads back on it. */
    private static final String TENANT_1 = "scatter_t1";
    private static final String TENANT_2 = "scatter_t2";

    @BeforeAll
    static void startDatabase() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();
    }

    @Test
    void scatter_runsTenantsGenuinelyInParallel_eachWorkerOnItsOwnTenantsConnection() {
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES, null, 2, Duration.ofSeconds(10));
        var source = Sources.multitenant("{}", dataSource(null, null, null),
            Map.of(1, dataSource(TENANT_1, null, null), 2, dataSource(TENANT_2, null, null)));
        var tenants = new OwnedConnections(runtime, CommitPolicy.COMMIT, source);
        try {
            var spans = Collections.synchronizedList(new ArrayList<long[]>());
            List<Outcome<String>> outcomes = tenants.scatter(List.of(1, 2), perTenant -> {
                long start = System.nanoTime();
                String connection = perTenant.fetchOne("select current_setting('application_name') from pg_sleep(0.5)")
                    .get(0, String.class);
                spans.add(new long[] {start, System.nanoTime()});
                return connection;
            }, false);

            // Two 500ms sleeps under a cap of 2 overlap: each worker's sleep starts before the
            // other's ends, which a serial run cannot do however slow the machine is.
            assertThat(spans).hasSize(2);
            assertThat(Math.max(spans.get(0)[0], spans.get(1)[0]))
                .as("the per-tenant sleeps overlap: the later start precedes the earlier end")
                .isLessThan(Math.min(spans.get(0)[1], spans.get(1)[1]));
            assertThat(outcomes)
                .as("each worker ran on its own tenant's connection, under concurrency")
                .allSatisfy(o -> assertThat(o).isInstanceOf(Outcome.Success.class));
            assertThat(((Outcome.Success<String>) outcomes.get(0)).value()).isEqualTo(TENANT_1);
            assertThat(((Outcome.Success<String>) outcomes.get(1)).value()).isEqualTo(TENANT_2);
        } finally {
            tenants.releaseAll();
        }
    }

    @Test
    void scatter_emptyResultTenantIsSuccessCarryingAnEmptyValue_distinctFromFailed() {
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        var source = Sources.multitenant("{}", dataSource(null, null, null),
            Map.of(1, dataSource(TENANT_1, null, null), 2, dataSource(TENANT_2, null, null)));
        var tenants = new OwnedConnections(runtime, CommitPolicy.COMMIT, source);
        try {
            // Each worker reads the rows its tenant is scoped to, the way row-level security scopes
            // them: tenant 1's connection is scoped to the seeded film ACADEMY DINOSAUR, tenant 2's
            // to nothing, so tenant 2's read legitimately yields no rows.
            List<Outcome<List<String>>> outcomes = tenants.scatter(List.of(1, 2), perTenant ->
                perTenant.fetch("select title from film where film_id = 1"
                    + " and current_setting('application_name') = ?", TENANT_1).getValues("title", String.class), false);

            assertThat(outcomes.get(0)).isInstanceOf(Outcome.Success.class);
            assertThat(((Outcome.Success<List<String>>) outcomes.get(0)).value())
                .containsExactly("ACADEMY DINOSAUR");
            assertThat(outcomes.get(1))
                .as("RLS-style row scoping legitimately yields nothing: Success-empty, never Failed")
                .isInstanceOf(Outcome.Success.class);
            assertThat(((Outcome.Success<List<String>>) outcomes.get(1)).value()).isEmpty();
        } finally {
            tenants.releaseAll();
        }
    }

    @Test
    void releaseAll_afterAConcurrentScatter_leaksNoConnections() {
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        var source = Sources.multitenant("{}", dataSource(null, opened, closed),
            Map.of(1, dataSource(TENANT_1, opened, closed), 2, dataSource(TENANT_2, opened, closed)));
        var tenants = new OwnedConnections(runtime, CommitPolicy.COMMIT, source);

        List<Outcome<Integer>> outcomes = tenants.scatter(List.of(1, 2), perTenant ->
            perTenant.fetchOne("select 1").get(0, Integer.class), true);
        assertThat(outcomes).allSatisfy(o -> assertThat(o).isInstanceOf(Outcome.Success.class));
        assertThat(closed.get()).as("read after the scatter: every connection is held").isZero();
        tenants.releaseAll();

        assertThat(opened.get()).as("one pin per distinct tenant, nothing for the default source").isEqualTo(2);
        assertThat(closed.get())
            .as("releaseAll after a concurrent scatter returns every pinned connection")
            .isEqualTo(opened.get());
    }

    @Test
    void scatter_nothingReadAfter_eachWorkerReturnsItsConnectionBeforeTheJoinReturns() {
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        var source = Sources.multitenant("{}", dataSource(null, opened, closed),
            Map.of(1, dataSource(TENANT_1, opened, closed), 2, dataSource(TENANT_2, opened, closed)));
        var tenants = new OwnedConnections(runtime, CommitPolicy.COMMIT, source);
        try {
            List<Outcome<Integer>> outcomes = tenants.scatter(List.of(1, 2), perTenant ->
                perTenant.fetchOne("select 1").get(0, Integer.class), false);

            assertThat(outcomes).allSatisfy(o -> assertThat(o).isInstanceOf(Outcome.Success.class));
            assertThat(opened.get()).isEqualTo(2);
            assertThat(closed.get())
                .as("each worker released the connection it minted as it finished")
                .isEqualTo(2);
        } finally {
            tenants.releaseAll();
        }
        assertThat(closed.get()).as("releaseAll had nothing left to return").isEqualTo(2);
    }

    // ===== helpers =====

    /**
     * A DataSource over the shared database whose connections name themselves {@code tenant} (or
     * {@code default} when null), optionally counting physical opens and closes so the leak
     * assertion reads straight off the counters.
     */
    private static DataSource dataSource(String tenant, AtomicInteger opened, AtomicInteger closed) {
        String name = tenant == null ? "default" : tenant;
        return (DataSource) Proxy.newProxyInstance(
            TenantScatterExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    if (opened != null) opened.incrementAndGet();
                    // The connection's startup value, so a reset to it on release or mount keeps the name.
                    String url = jdbcUrl + (jdbcUrl.contains("?") ? "&" : "?") + "ApplicationName=" + name;
                    Connection real = SakilaDatabase.connect(url, jdbcUser, jdbcPassword);
                    return closed == null ? real : countingClose(real, closed);
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "dataSource:" + name;
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
    }

    private static Connection countingClose(Connection real, AtomicInteger closed) {
        return (Connection) Proxy.newProxyInstance(
            TenantScatterExecutionTest.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                if (method.getName().equals("close") || method.getName().equals("abort")) {
                    if (!real.isClosed()) closed.incrementAndGet();
                }
                try {
                    return method.invoke(real, args);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }
}
