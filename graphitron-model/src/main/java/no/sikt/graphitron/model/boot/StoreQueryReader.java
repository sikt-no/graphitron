package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.sink.Progress;
import org.h2.jdbc.JdbcException;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;

/**
 * A connection onto a store that runs one SQL query written outside this code base and answers with
 * its rows: the door an agent's question comes through.
 * {@link GraphitronModelStore#queryReader(ReadBudget)} mints it.
 *
 * <p>A type of its own rather than a third door on {@link StoreReader}, so that no holder of a
 * reader is handed a way to run SQL from outside. It connects as the same user, so the database
 * refuses writes, DDL and every function that reaches a file or another database. {@link ReaderSql}
 * refuses, before anything runs, what that grant lets through.
 *
 * <p>SQL the database will not run is an answer here, {@link Refused} with the database's own
 * message, where {@link StoreReader} propagates it: a mistake in the caller's SQL is the caller's
 * to read and correct, not a defect in this code.
 *
 * <p>A graph whose capture is unfinished is named beside the rows rather than refused, because the
 * store cannot tell which graphs a query is about.
 */
public final class StoreQueryReader implements AutoCloseable {

    /** What a query produced, where it finished within its budget. */
    public sealed interface Result {}

    /**
     * The query ran.
     *
     * @param columns the columns in the order the query names them, two of which may share a name
     * @param rows each row's values in column order: strings, numbers, booleans and nulls, any other
     *     type as the database spells it
     * @param more whether the query had more rows than were asked for
     * @param unfinishedGraphs the graphs whose capture was unfinished in the same snapshot, under
     *     way or failed, in name order
     */
    public record Rows(
        List<Column> columns, List<List<Object>> rows, boolean more, List<String> unfinishedGraphs
    ) implements Result {}

    /** A column's name and its type, as the database spells both. */
    public record Column(String name, String type) {}

    /** The query was not run, or the database refused it, and why. */
    public record Refused(String reason) implements Result {}

    private final ReadSession session;

    StoreQueryReader(Connection connection, ReadBudget budget) {
        this.session = new ReadSession(connection, budget);
    }

    /**
     * Runs {@code sql} in one read transaction and answers with at most {@code maxRows} of its rows.
     * Never {@link StoreAnswer.Unfinished}: an unfinished graph is named in {@link Rows} instead.
     *
     * @throws IllegalStateException if the transaction cannot be opened
     */
    public synchronized StoreAnswer<Result> query(String sql, int maxRows) {
        Objects.requireNonNull(sql, "sql");
        if (maxRows < 1) {
            throw new IllegalArgumentException("maxRows must be at least 1, was " + maxRows);
        }
        Optional<String> refusal = ReaderSql.refusal(sql);
        if (refusal.isPresent()) {
            return new StoreAnswer.Answered<>(new Refused(refusal.get()));
        }
        return session.transaction(dsl -> new StoreAnswer.Answered<>(run(dsl, sql, maxRows)));
    }

    private Result run(DSLContext dsl, String sql, int maxRows) {
        try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
            ResultSetMetaData shape = statement.getMetaData();
            if (shape == null) {
                return new Refused("the statement returns no rows, and only a statement that reads is run");
            }
            var columns = new ArrayList<Column>();
            for (int i = 1; i <= shape.getColumnCount(); i++) {
                columns.add(new Column(shape.getColumnLabel(i), shape.getColumnTypeName(i)));
            }
            // One row past the limit is what tells a full answer from a cut one.
            statement.setMaxRows(maxRows + 1);
            var rows = new ArrayList<List<Object>>();
            boolean more = false;
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (rows.size() == maxRows) {
                        more = true;
                        break;
                    }
                    rows.add(row(result, columns.size()));
                }
            }
            return new Rows(List.copyOf(columns), Collections.unmodifiableList(rows), more, unfinishedGraphs(dsl));
        } catch (SQLException e) {
            if (ReadSession.ranOutOfBudget(e)) {
                throw new DataAccessException("the query ran out of its budget", e);
            }
            // A session that still answers refused the caller's SQL. One that does not is a store
            // that is gone, and this throws that instead.
            dsl.selectOne().fetch();
            return new Refused(messageOf(e));
        }
    }

    private static List<Object> row(ResultSet result, int columns) throws SQLException {
        var row = new ArrayList<>(columns);
        for (int i = 1; i <= columns; i++) {
            Object value = result.getObject(i);
            row.add(value == null || value instanceof String || value instanceof Number || value instanceof Boolean
                ? value : result.getString(i));
        }
        return Collections.unmodifiableList(row);
    }

    private static List<String> unfinishedGraphs(DSLContext dsl) {
        var t = STORE_GRAPH_PROGRESS;
        return dsl.select(t.GRAPH_NAME)
            .from(t)
            .where(t.GATHERER_NAME.eq(Progress.CAPTURE))
            .andNot(t.FINISHED)
            .orderBy(t.GRAPH_NAME)
            .fetch(t.GRAPH_NAME);
    }

    /** The database's message without the statement, which the caller wrote and has. */
    private static String messageOf(SQLException failure) {
        return failure instanceof JdbcException jdbc ? jdbc.getOriginalMessage() : failure.getMessage();
    }

    /** Releases the connection. The database itself is the store's to close, never a reader's. */
    @Override
    public void close() {
        session.close();
    }
}
