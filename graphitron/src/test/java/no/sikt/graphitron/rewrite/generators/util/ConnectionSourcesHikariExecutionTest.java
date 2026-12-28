package no.sikt.graphitron.rewrite.generators.util;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import no.sikt.graphitron.rewrite.session.SessionIdentityFixtures;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.SQLDialect;
import org.jooq.conf.Settings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The generated {@code ConnectionSources.discard} and {@code ConnectionSources.mounting} over a real
 * HikariCP pool of one, against PostgreSQL. HikariCP passes {@code abort} to the driver and does
 * nothing else, so a connection only aborted keeps its slot for good; the pool of one makes that a
 * borrow that times out. Each case ends on the same two facts: no slot is in use, and the next borrow
 * is a live session of its own with no identity on it.
 */
@ExecutionTier
class ConnectionSourcesHikariExecutionTest {

    private static final String SCHEMA_PACKAGE = "com.example.schema";
    private static final String IDENTITY = "app.user_id";

    private static EmittedCodeHarness harness;
    private static Class<?> pinnedConnectionClass;

    private HikariDataSource pool;
    private final AtomicInteger unmounts = new AtomicInteger();

    @BeforeAll
    static void compileEmittedRuntime() {
        harness = ConnectionRuntimeClassGeneratorTest.compile(SessionIdentityFixtures.recording());
        pinnedConnectionClass = harness.load(SCHEMA_PACKAGE + ".PinnedConnection");
    }

    @AfterAll
    static void close() {
        if (harness != null) {
            harness.close();
        }
    }

    @BeforeEach
    void openPool() {
        var config = new HikariConfig();
        config.setDataSource(TestDatabase.ownDataSource());
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(5_000);
        config.setPoolName("discard-test");
        pool = new HikariDataSource(config);
        unmounts.set(0);
    }

    @AfterEach
    void closePool() {
        pool.close();
    }

    @Test
    void discard_endsTheSessionAndGivesTheSlotBack() throws Throwable {
        Connection connection = pool.getConnection();
        int pid = backendPid(connection);
        mountIdentity(connection, "caller");

        assertThat(discard(connection)).isTrue();

        assertSlotFreeAndNextBorrowClean(pid);
    }

    @Test
    void rejectedMount_givesTheSlotBack_andLeavesNoIdentity() throws Throwable {
        int[] pid = {0};
        Object source = RecordingSource.mounting(harness, SCHEMA_PACKAGE, key -> pool,
            (connection, key) -> {
                pid[0] = backendPid(connection);
                mountIdentity(connection, "caller");
                throw new IllegalStateException("the caller is not entitled");
            },
            (connection, key, handle) -> unmounts.incrementAndGet());

        assertThatThrownBy(() -> acquire(source))
            .satisfies(t -> assertThat(t.getClass().getSimpleName()).isEqualTo("AcquisitionFailedException"));

        assertSlotFreeAndNextBorrowClean(pid[0]);
    }

    @Test
    void throwingUnmount_givesTheSlotBack_andLeavesNoIdentity() throws Throwable {
        Object source = RecordingSource.mounting(harness, SCHEMA_PACKAGE, key -> pool,
            (connection, key) -> {
                mountIdentity(connection, "caller");
                return "handle";
            },
            (connection, key, handle) -> {
                unmounts.incrementAndGet();
                throw new IllegalStateException("the clear failed");
            });
        Object pinned = acquire(source);
        int pid = backendPid(connection(pinned));

        assertThatThrownBy(() -> invoke(pinned, "release")).hasMessageContaining("the clear failed");

        assertThat(unmounts).hasValue(1);
        assertSlotFreeAndNextBorrowClean(pid);
    }

    @Test
    void pinnedAbort_onAnIdleConnection_givesTheSlotBack_withoutAnUnmount() throws Throwable {
        Object pinned = acquire(mountingSource());
        int pid = backendPid(connection(pinned));

        invoke(pinned, "abort");

        assertThat(unmounts).as("the consumer's unmount never runs on a discarded connection").hasValue(0);
        assertSlotFreeAndNextBorrowClean(pid);
    }

    @Test
    void pinnedAbort_withAWorkerMidStatement_givesTheSlotBack_withoutAnUnmount() throws Throwable {
        Object pinned = acquire(mountingSource());
        Connection connection = connection(pinned);
        int pid = backendPid(connection);
        var worker = CompletableFuture.runAsync(() -> {
            try (var statement = connection.createStatement()) {
                statement.execute("select pg_sleep(30)");
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
        awaitRunning(pid);

        invoke(pinned, "abort");

        assertThatThrownBy(() -> worker.get(10, TimeUnit.SECONDS))
            .as("the worker's statement ends with the session").hasCauseInstanceOf(SQLException.class);
        assertThat(unmounts).as("the consumer's unmount never runs under the worker").hasValue(0);
        assertSlotFreeAndNextBorrowClean(pid);
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Object mountingSource() throws Exception {
        return RecordingSource.mounting(harness, SCHEMA_PACKAGE, key -> pool,
            (connection, key) -> {
                mountIdentity(connection, "caller");
                return "handle";
            },
            (connection, key, handle) -> {
                unmounts.incrementAndGet();
                mountIdentity(connection, "");
            });
    }

    /** No slot in use, and the next borrow is a fresh, live session with no identity on it. */
    private void assertSlotFreeAndNextBorrowClean(int discardedPid) throws Exception {
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).as("no slot in use").isZero();
        try (Connection next = pool.getConnection()) {
            assertThat(backendPid(next)).as("a session of its own").isNotEqualTo(discardedPid);
            try (var statement = next.createStatement();
                 var rows = statement.executeQuery("select coalesce(current_setting('" + IDENTITY + "', true), '')")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).as("no identity inherited").isEmpty();
            }
        }
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
    }

    private static void mountIdentity(Connection connection, String value) throws SQLException {
        try (var statement = connection.prepareStatement("select set_config('" + IDENTITY + "', ?, false)")) {
            statement.setString(1, value);
            statement.execute();
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("select pg_backend_pid()")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    /** Waits until {@code pid}'s statement is running, asked of another session. */
    private static void awaitRunning(int pid) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            try (Connection observer = TestDatabase.dataSource().getConnection();
                 var statement = observer.prepareStatement(
                     "select 1 from pg_stat_activity where pid = ? and state = 'active' and query like '%pg_sleep%'")) {
                statement.setInt(1, pid);
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        return;
                    }
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the worker's statement never started");
    }

    private Object acquire(Object source) throws Throwable {
        Class<?> keyClass = harness.load(SCHEMA_PACKAGE + ".ConnectionKey");
        var acquire = Accessible.method(pinnedConnectionClass, "acquire",
            harness.load(SCHEMA_PACKAGE + ".ConnectionSource"), keyClass, SQLDialect.class, Settings.class);
        try {
            return acquire.invoke(null, source, keyClass.getMethod("defaultSource").invoke(null),
                SQLDialect.POSTGRES, new Settings());
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Connection connection(Object pinned) throws Throwable {
        return (Connection) invoke(pinned, "connection");
    }

    private static Object invoke(Object pinned, String method) throws Throwable {
        try {
            return Accessible.method(pinnedConnectionClass, method).invoke(pinned);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static boolean discard(Connection connection) throws Throwable {
        try {
            return (Boolean) harness.load(SCHEMA_PACKAGE + ".ConnectionSources")
                .getMethod("discard", Connection.class).invoke(null, connection);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
