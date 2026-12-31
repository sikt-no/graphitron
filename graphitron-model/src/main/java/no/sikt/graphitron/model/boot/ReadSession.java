package no.sikt.graphitron.model.boot;

import org.h2.jdbc.JdbcException;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultConfiguration;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * One read-only session on a store: its connection, its isolation level, its {@link ReadBudget} and
 * the transaction each read is. What {@link StoreReader} and {@link StoreQueryReader} have in
 * common, held by each rather than inherited, so neither offers the other's doors. Not
 * synchronized: the reader holding it serializes its own reads.
 */
final class ReadSession implements AutoCloseable {

    /**
     * H2's snapshot level, set per session before any transaction begins. Repeatable read would
     * hold the rows a read already touched; snapshot holds the whole database as of the
     * transaction's start, which is what an answer assembled from several relations needs.
     */
    private static final String ISOLATION =
        "SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL SNAPSHOT";

    /**
     * H2's vendor code for a statement the database cancelled, which is what an expired
     * {@code QUERY_TIMEOUT} raises. Keyed on the code rather than on the exception type because a
     * <em>lock</em> timeout is the same {@link java.sql.SQLTimeoutException} with a different code
     * (50200), wants the opposite remedy, and belongs to the write path.
     */
    private static final int STATEMENT_CANCELLED = 57014;

    private final Connection connection;
    private final DSLContext dsl;
    private final ReadBudget budget;

    ReadSession(Connection connection, ReadBudget budget) {
        this.connection = connection;
        this.dsl = DSL.using(StatementObserver.observed(
            new DefaultConfiguration().set(connection).set(SQLDialect.H2)));
        this.budget = Objects.requireNonNull(budget, "budget");
        Optional<String> command = budget.sessionCommand();
        try (Statement statement = connection.createStatement()) {
            statement.execute(ISOLATION);
            if (command.isPresent()) {
                statement.execute(command.get());
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                "the store reader could not prepare its session: " + e.getMessage(), e);
        }
    }

    /** The budget every statement on this session is held to. */
    ReadBudget budget() {
        return budget;
    }

    /** The connection itself, for a body that runs SQL it was handed rather than SQL jOOQ built. */
    Connection connection() {
        return connection;
    }

    /**
     * Runs {@code body} inside one snapshot transaction and returns what it answered, or
     * {@link StoreAnswer.OutOfBudget} where a statement in it overran the {@link ReadBudget}. Every
     * other failure propagates.
     *
     * @throws IllegalStateException if the transaction cannot be opened
     */
    <T> StoreAnswer<T> transaction(Function<DSLContext, StoreAnswer<T>> body) {
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw new IllegalStateException(
                "the store reader could not open a read transaction: " + e.getMessage(), e);
        }
        try {
            return body.apply(dsl);
        } catch (DataAccessException e) {
            if (!ranOutOfBudget(e)) {
                throw e;
            }
            return new StoreAnswer.OutOfBudget<>(statementOf(e), budget);
        } finally {
            endTransaction();
        }
    }

    /**
     * Whether {@code failure} carries an aborted statement anywhere in its cause chain. jOOQ wraps
     * the driver's exception, so the shape that survives is the vendor code on the {@link SQLException}
     * underneath rather than anything about the wrapper.
     *
     * <p>Not a capture's lock-timeout predicate, and not merely because
     * {@code graphitron-model} declares no dependency on the module that holds it. That one keys on
     * {@link java.sql.SQLTimeoutException} in general, deliberately, so that it catches a writer out
     * of lock budget while letting a deadlock keep its retry. An expired statement is the same type
     * with an opposite remedy, so one predicate cannot answer both questions.
     */
    static boolean ranOutOfBudget(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == STATEMENT_CANCELLED) {
                return true;
            }
        }
        return false;
    }

    /**
     * The statement the database killed, as H2 recorded it on the exception. Falls back to the
     * wrapper's own message where the chain carries no statement text, a warning naming something
     * being the point rather than naming SQL specifically.
     */
    private static String statementOf(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof JdbcException jdbc && jdbc.getSQL() != null) {
                return jdbc.getSQL();
            }
        }
        return String.valueOf(failure.getMessage());
    }

    /**
     * Ends the read transaction. A failure here is swallowed deliberately: there is nothing of
     * record to lose, and the caller is either receiving an answer already assembled or handling
     * the query's own failure, neither of which this improves by throwing a second exception.
     */
    private void endTransaction() {
        try {
            connection.commit();
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            // The next read opens its own transaction and fails there if the connection is gone.
        }
    }

    /** Releases the connection. The database itself is the store's to close, never a reader's. */
    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException e) {
            // Nothing survives the connection, so a failure closing it has no consequence.
        }
    }
}
