package no.sikt.graphitron.rewrite.test;

import org.jooq.CloseableDSLContext;
import org.jooq.impl.DSL;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Where an execution test gets its database: the one place that reads {@code test.db.*},
 * constructs a {@link PostgreSQLContainer} or composes a JDBC URL.
 *
 * <p>One database per test JVM, shared by every class and never reset. With {@code test.db.url}
 * set (the {@code local-db} profile) it is the database that property names; otherwise one
 * container is started on first use, seeded from {@code init.sql}, and stopped with the JVM.
 * Tests are consumers of this database, not its owners, and assume concurrent writers: a test
 * changes only rows it created and reads only rows it can name. It may commit, and
 * {@link #rolledBackDsl} is the convenient way to leave nothing behind. A test that needs several
 * tenants opens several connections to this one database. {@code docs/architecture/how-to/testing.adoc},
 * Execution tier, states the rule.
 */
public final class SakilaDatabase {

    private static final String RUN_TOKEN = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

    private static volatile Server server;

    private record Server(String url, String user, String password) {}

    private SakilaDatabase() {}

    /** The JDBC URL of the shared database. */
    public static String url() {
        return server().url();
    }

    public static String user() {
        return server().user();
    }

    public static String password() {
        return server().password();
    }

    /**
     * A fresh autocommit context over the shared database, for out-of-band setup, assertions and
     * cleanup. It holds one open connection until it is closed, and the caller closes it: a fixture
     * field with {@code @AutoClose}, or try-with-resources around an inline use. Every class runs in
     * one JVM, so a context nobody closes holds its connection until the JVM exits.
     */
    public static CloseableDSLContext dsl() {
        var s = server();
        return DSL.using(s.url(), s.user(), s.password());
    }

    /**
     * A context over the shared database whose writes no other connection ever sees: its one
     * connection is held in a transaction that is never committed, and a transaction opened on it,
     * a mutation fetcher's {@code transactionResult} among them, is a savepoint in that one. Rows it
     * writes are rolled back when it is closed, which the caller does as with {@link #dsl}. A class
     * extended with {@link EachTestRolledBack} also rolls back what each test wrote when the test
     * ends, so {@code @BeforeAll} fixtures written on it stand for the class and each test starts
     * from them.
     *
     * <p>The convenient way for an execution test to write: nothing it writes needs deleting, and no
     * sibling ever sees it. A test may also commit rows it created under keys it chose and delete them
     * by key; a committed row is visible to every class running at the same moment, which is why a
     * reader asserts only over rows it can name.
     */
    public static CloseableDSLContext rolledBackDsl() {
        var context = dsl();
        var connection = context.connectionResult(c -> c);
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            context.close();
            throw new IllegalStateException("could not open the rolled-back transaction", e);
        }
        context.configuration().set(new SavepointTransactions(connection));
        context.configuration().data(ROLLED_BACK, connection);
        return context;
    }

    /**
     * Runs {@code reads} in one read-only REPEATABLE READ snapshot of the shared database, on a
     * connection of its own that is rolled back when {@code reads} returns. Every statement run on the
     * context it is handed, a GraphQL request's included, sees the rows the first statement saw, so a
     * sibling's commit cannot fall between two reads a case compares: a page and the rows it is held
     * to, or a count and the page it counts. A committed foreign row is still in the snapshot, so the
     * case asserts over rows it can name or relates one read to another.
     */
    public static void inSnapshot(java.util.function.Consumer<org.jooq.DSLContext> reads) {
        try (var snapshot = dsl()) {
            snapshot.connection(c -> {
                c.setAutoCommit(false);
                c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                c.setReadOnly(true);
            });
            try {
                reads.accept(snapshot);
            } finally {
                snapshot.connection(Connection::rollback);
            }
        }
    }

    /** The connection {@code context} holds in its never-committed transaction, or {@code null} if {@link #rolledBackDsl} did not make it. */
    static Connection rolledBackConnection(org.jooq.DSLContext context) {
        return context.configuration().data(ROLLED_BACK) instanceof Connection c ? c : null;
    }

    /** The configuration data key {@link #rolledBackDsl} marks its context with. */
    private static final Object ROLLED_BACK = new Object();

    /**
     * Every transaction a {@link #rolledBackDsl} context opens is a savepoint in the connection's one
     * open transaction, so committing it releases the savepoint and never commits.
     */
    private static final class SavepointTransactions implements org.jooq.TransactionProvider {
        private static final Object SAVEPOINT = new Object();
        private final Connection connection;

        SavepointTransactions(Connection connection) {
            this.connection = connection;
        }

        @Override
        public void begin(org.jooq.TransactionContext ctx) {
            try {
                ctx.data(SAVEPOINT, connection.setSavepoint());
            } catch (SQLException e) {
                throw new org.jooq.exception.DataAccessException("Could not begin transaction", e);
            }
        }

        @Override
        public void commit(org.jooq.TransactionContext ctx) {
            try {
                connection.releaseSavepoint((java.sql.Savepoint) ctx.data(SAVEPOINT));
            } catch (SQLException e) {
                throw new org.jooq.exception.DataAccessException("Could not commit transaction", e);
            }
        }

        @Override
        public void rollback(org.jooq.TransactionContext ctx) {
            var savepoint = (java.sql.Savepoint) ctx.data(SAVEPOINT);
            if (savepoint == null) {
                return;
            }
            try {
                connection.rollback(savepoint);
            } catch (SQLException e) {
                throw new org.jooq.exception.DataAccessException("Could not roll back transaction", e);
            }
        }
    }

    /**
     * Runs {@code ddl}, a test's creation or removal of its probe role and that role's grants, in one
     * transaction holding the database's role lock. Classes run concurrently against this database, and a
     * grant or {@code DROP OWNED} on a table several probe roles hold rights on rewrites that table's ACL
     * row: two at once fail with "tuple concurrently updated". Taking the lock first makes every class's
     * role DDL take turns, across classes and across runs sharing a server; the lock is released when the
     * transaction ends.
     */
    public static void roleDdl(java.util.function.Consumer<org.jooq.DSLContext> ddl) {
        try (var admin = dsl()) {
            admin.transaction(configuration -> {
                var tx = configuration.dsl();
                tx.execute("select pg_advisory_xact_lock(" + ROLE_LOCK + ")");
                ddl.accept(tx);
            });
        }
    }

    /** The advisory lock key {@link #roleDdl} takes, one for every class's role DDL. */
    private static final long ROLE_LOCK = 0x67726170_726f6c65L;

    /** A plain JDBC connection to {@code url}, for a test that opens connections itself (a counting {@code DataSource}, a probe role). */
    public static Connection connect(String url, String user, String password) throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    /**
     * The name of the database a test knows as {@code stem}: {@code <stem>_<run token>}, so two
     * runs against one server do not collide on a fixed cluster-scoped name.
     *
     * <p>A database a test creates is a departure from the rule that tests are consumers of the
     * shared database: a tenant is a connection, and tenant tests open several connections to the
     * shared database. The two classes still calling {@link #createTenantDatabase} read rows that
     * differ per tenant through generated SQL with no tenant predicate, which one database cannot
     * show two connections, and wait on a ruling for per-connection row visibility.
     */
    public static String tenantName(String stem) {
        return stem + "_" + RUN_TOKEN;
    }

    /** The JDBC URL of the database {@link #tenantName} names. */
    public static String tenantUrl(String stem) {
        return withDatabase(url(), tenantName(stem));
    }

    /** Creates the database {@link #tenantName} names, empty, replacing one a dead run left behind. */
    public static void createTenantDatabase(String stem) {
        try (var admin = dsl()) {
            admin.execute("drop database if exists " + tenantName(stem) + " with (force)");
            admin.execute("create database " + tenantName(stem));
        }
    }

    /** Drops the database {@link #tenantName} names; the class that created it calls this. */
    public static void dropTenantDatabase(String stem) {
        try (var admin = dsl()) {
            admin.execute("drop database if exists " + tenantName(stem) + " with (force)");
        }
    }

    private static String withDatabase(String jdbcUrl, String database) {
        return jdbcUrl.replaceFirst("(jdbc:postgresql://[^/]+/)[^?]*", "$1" + database);
    }

    private static Server server() {
        var s = server;
        if (s == null) {
            synchronized (SakilaDatabase.class) {
                s = server;
                if (s == null) {
                    server = s = start();
                }
            }
        }
        return s;
    }

    private static Server start() {
        var localUrl = System.getProperty("test.db.url");
        if (localUrl != null) {
            return new Server(localUrl,
                System.getProperty("test.db.username", "postgres"),
                System.getProperty("test.db.password", "postgres"));
        }
        var container = new PostgreSQLContainer("postgres:18-alpine").withInitScript("init.sql");
        container.start();
        Runtime.getRuntime().addShutdownHook(new Thread(container::stop));
        return new Server(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }
}
