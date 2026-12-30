package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider.CommitPolicy;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Isolation;
import org.jooq.Readonly;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Execution-tier coverage of the emitted {@link GraphitronTransactionProvider}'s nested scopes
 * against real PostgreSQL, the half no fake connection can pin: how a savepoint meets a transaction
 * pgjdbc has aborted. A nested scope whose statement fails rolls back to its savepoint, which clears
 * the abort, so code that catches the failure carries on and the enclosing transaction commits its
 * other writes; and a nested scope opened over a transaction already aborted is refused at its
 * savepoint, leaving the enclosing scope to roll back as itself. And what PostgreSQL makes of the
 * read-only and isolation properties a caller asks for, outermost, nested and under
 * {@code ROLLBACK_ONLY}. The provider's bookkeeping is
 * pinned at the unit tier in {@code GraphitronTransactionProviderGeneratorTest}.
 *
 * <p>Writes go to a throwaway {@code tx_provider.marker} table, dropped after the class, since the
 * transactions under test commit for real.
 */
@ExecutionTier
class TransactionProviderExecutionTest {

    @AutoClose
    static DSLContext dsl;                 // out-of-band setup, observation and cleanup
    static String jdbcUrl, jdbcUser, jdbcPassword;

    @BeforeAll
    static void startDatabase() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();

        dsl = SakilaDatabase.dsl();

        dsl.execute("drop schema if exists tx_provider cascade");
        dsl.execute("create schema tx_provider");
        dsl.execute("create table tx_provider.marker (id int primary key)");
    }

    @AfterAll
    static void stopDatabase() {
        if (dsl != null) {
            dsl.execute("drop schema if exists tx_provider cascade");
        }
    }

    @Test
    void aCaughtNestedSqlFailure_onPostgres_rollsBackToTheSavepoint_andTheEnclosingTransactionCommitsItsOtherWrites()
            throws SQLException {
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            var provider = new GraphitronTransactionProvider(connection, CommitPolicy.COMMIT, caller -> { }, Runnable::run);
            DSLContext ctx = DSL.using(new DefaultConfiguration()
                .set(connection)
                .set(SQLDialect.POSTGRES)
                .set(provider));

            ctx.transaction(outer -> {
                outer.dsl().execute("insert into tx_provider.marker values (1)");
                try {
                    outer.dsl().transaction(nested -> {
                        nested.dsl().execute("insert into tx_provider.marker values (2)");
                        nested.dsl().execute("select 1 / 0");
                    });
                } catch (DataAccessException caughtByServiceCode) {
                    // The service catches the nested failure and carries on.
                }
                outer.dsl().execute("insert into tx_provider.marker values (3)");
            });

            assertThat(markers())
                .as("the nested row is gone with its savepoint; the rows around it committed, the one after"
                    + " the catch included, so the abort was cleared")
                .containsExactly(1, 3);
            assertThat(connection.getAutoCommit()).isTrue();
        } finally {
            dsl.execute("delete from tx_provider.marker");
        }
    }

    @Test
    void nestedBegin_overAnAbortedTransaction_isRefusedAtTheSavepoint_andTheEnclosingScopeRollsBack() throws SQLException {
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            var provider = new GraphitronTransactionProvider(connection, CommitPolicy.COMMIT, caller -> { }, Runnable::run);
            DSLContext ctx = DSL.using(new DefaultConfiguration()
                .set(connection)
                .set(SQLDialect.POSTGRES)
                .set(provider));

            Throwable thrown = catchThrowable(() -> ctx.transaction(outer -> {
                outer.dsl().execute("insert into tx_provider.marker values (1)");
                try {
                    outer.dsl().execute("select 1 / 0");
                } catch (DataAccessException swallowedByServiceCode) {
                    // The service catches a failed statement outside any nested scope, leaving the
                    // transaction aborted, and then opens a nested transaction.
                }
                outer.dsl().transaction(nested -> nested.dsl().execute("insert into tx_provider.marker values (3)"));
            }));

            assertThat(thrown)
                .as("the savepoint is refused on the aborted transaction, and the failure leaves the outer"
                    + " scope as itself")
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Could not begin transaction");
            assertThat(thrown.getCause())
                .isInstanceOf(SQLException.class)
                .extracting(e -> ((SQLException) e).getSQLState())
                .isEqualTo("25P02");
            assertThat(markers())
                .as("the enclosing transaction rolled back, once, as itself")
                .isEmpty();

            ctx.transaction(second -> second.dsl().execute("insert into tx_provider.marker values (2)"));

            assertThat(markers())
                .as("the provider's scope stack came back consistent for the next transaction")
                .containsExactly(2);
            assertThat(connection.getAutoCommit()).isTrue();
        } finally {
            dsl.execute("delete from tx_provider.marker");
        }
    }

    /** What {@code body} does with a context over a fresh connection, whose rows are deleted after. */
    private interface OnAConnection {
        void run(DSLContext ctx) throws SQLException;
    }

    private static void over(CommitPolicy policy, OnAConnection body) throws SQLException {
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            var provider = new GraphitronTransactionProvider(connection, policy, caller -> { }, Runnable::run);
            body.run(DSL.using(new DefaultConfiguration().set(connection).set(SQLDialect.POSTGRES).set(provider)));
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
        } finally {
            dsl.execute("delete from tx_provider.marker");
        }
    }

    private static void insert(DSLContext ctx, int id) {
        ctx.execute("insert into tx_provider.marker values (" + id + ")");
    }

    private static String shown(DSLContext ctx, String setting) {
        return ctx.fetchValue("show " + setting).toString();
    }

    @Test
    void anOutermostTransaction_hasWhatItAskedFor_andTheNextOneIsOrdinary() throws SQLException {
        over(CommitPolicy.COMMIT, ctx -> {
            var shown = ctx.transactionResult(tx ->
                List.of(shown(tx.dsl(), "transaction_read_only"), shown(tx.dsl(), "transaction_isolation")),
                Readonly.READONLY, Isolation.SERIALIZABLE);
            assertThat(shown).containsExactly("on", "serializable");
            var refused = catchThrowable(() -> ctx.transaction(tx -> insert(tx.dsl(), 9), Readonly.READONLY));
            assertThat(refused).isInstanceOfSatisfying(DataAccessException.class, e ->
                assertThat(e.sqlState()).as("read_only_sql_transaction").isEqualTo("25006"));

            ctx.transaction(tx -> {
                assertThat(shown(tx.dsl(), "transaction_read_only")).isEqualTo("off");
                assertThat(shown(tx.dsl(), "transaction_isolation")).isEqualTo("read committed");
                insert(tx.dsl(), 1);
            });
            assertThat(markers()).containsExactly(1);
        });
    }

    @Test
    void aNestedReadOnlyTransaction_endsWithItsSavepoint_releasedOrRolledBack() throws SQLException {
        over(CommitPolicy.COMMIT, ctx -> {
            ctx.transaction(outer -> {
                insert(outer.dsl(), 1);
                String readOnly = outer.dsl().transactionResult(
                    nested -> shown(nested.dsl(), "transaction_read_only"), Readonly.READONLY);
                assertThat(readOnly).isEqualTo("on");
                insert(outer.dsl(), 2);
                assertThat(catchThrowable(() -> outer.dsl().transaction(nested -> insert(nested.dsl(), 3),
                    Readonly.READONLY))).isInstanceOf(DataAccessException.class);
                insert(outer.dsl(), 4);
            });
            assertThat(markers()).containsExactly(1, 2, 4);
        });
    }

    @Test
    void aNestedLevel_isGivenWhereTheTransactionHasIt_andRefusedWithoutHarmWhereNot() throws SQLException {
        over(CommitPolicy.COMMIT, ctx -> {
            ctx.transaction(outer -> {
                insert(outer.dsl(), 1);
                String isolation = outer.dsl().transactionResult(
                    nested -> shown(nested.dsl(), "transaction_isolation"), Isolation.REPEATABLE_READ);
                assertThat(isolation).isEqualTo("repeatable read");
                assertThat(catchThrowable(() -> outer.dsl().transaction(nested -> insert(nested.dsl(), 2),
                    Isolation.SERIALIZABLE)))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("Isolation.SERIALIZABLE")
                    .hasMessageContaining("inside a transaction that has another level");
                insert(outer.dsl(), 3);
            }, Isolation.REPEATABLE_READ);
            assertThat(markers()).as("the service that caught the refusal carried on").containsExactly(1, 3);
        });
    }

    @Test
    void underRollbackOnly_readOnlyIsGiven_andALevelTheOperationLacksIsRefusedNamingTheDevMode() throws SQLException {
        over(CommitPolicy.ROLLBACK_ONLY, ctx -> {
            assertThat(catchThrowable(() -> ctx.transaction(tx -> insert(tx.dsl(), 1), Readonly.READONLY)))
                .isInstanceOf(DataAccessException.class);
            assertThat(catchThrowable(() -> ctx.transaction(tx -> insert(tx.dsl(), 2), Isolation.SERIALIZABLE)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("dev mode");
            ctx.transaction(tx -> insert(tx.dsl(), 3), Isolation.READ_COMMITTED);
            assertThat(ctx.fetchValue("select id from tx_provider.marker"))
                .as("the operation goes on, and sees only its own write").isEqualTo(3);
            assertThat(markers()).as("and nothing is committed").isEmpty();
        });
    }

    private static List<Integer> markers() {
        return dsl.fetch("select id from tx_provider.marker order by id").getValues("id", Integer.class);
    }
}
