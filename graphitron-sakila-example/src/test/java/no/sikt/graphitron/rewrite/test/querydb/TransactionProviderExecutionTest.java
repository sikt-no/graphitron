package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider.CommitPolicy;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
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
 * savepoint, leaving the enclosing scope to roll back as itself. The provider's bookkeeping is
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

    private static List<Integer> markers() {
        return dsl.fetch("select id from tx_provider.marker order by id").getValues("id", Integer.class);
    }
}
