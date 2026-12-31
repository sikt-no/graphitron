package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.sink.Progress;
import org.jooq.DSLContext;
import org.jooq.Records;

import java.sql.Connection;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_POSITION;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.jooq.impl.DSL.coalesce;

/**
 * A second connection onto a store somebody else is writing, for a consumer that answers questions
 * while a build fills the rows: the language server's shape.
 * {@link GraphitronModelStore#reader(ReadBudget)} mints it, because the store publishes no URL to
 * reconstruct (the in-memory name carries a private {@link java.util.UUID}) and a reader guessing a
 * path would open a different database than the one the session writes, look fine, and answer from
 * nothing.
 *
 * <p>Its own connection rather than the writer's. The store's {@code DSLContext} is single-threaded
 * by construction and a capture holds it for a whole transaction, so a reader sharing it would
 * either block behind the round or interleave with it, reading its rows before they commit. A
 * turn-based server is no exception: its turns come on its own threads, beside the writer's rounds
 * rather than between them, so the MCP server reads through readers of its own too.
 *
 * <p>Its two doors, {@link #read(String, Function)} and {@link #readStoreWide}, are each a
 * transaction. A handler assembling an answer from several queries would otherwise see one commit
 * for its first query and the next for its second, reporting a schema that never existed; one
 * transaction per answer makes the consistency claim
 * structural rather than a property of whatever isolation level H2 defaults to, which is why the
 * level is set explicitly at mint time and no bare query surface is exposed beside it. The
 * transaction ends in a commit, and a commit is safe because every query run here is written in
 * this code base and only reads, and the reader's database user, holding {@code SELECT} and nothing
 * else, refuses a write where one is issued: there is nothing to roll back. The grant alone would
 * not do for SQL from outside, which can still lock rows or change its own session, so such SQL
 * goes through {@link StoreQueryReader} and never through a reader of this type. A rollback would empty the session's prepared statements, and a reader that
 * re-prepared its statements on every read paid for the parser and optimizer far more than for
 * the query.
 *
 * <p>A capture commits gatherer by gatherer, so between two of its commits a graph's relations
 * hold part of one reading and part of another. A read of a graph therefore never reads it then:
 * {@link #read(String, Function)} first looks at the graph's capture row of
 * {@code store_graph_progress} in its own snapshot, and where that row is not {@code finished}, the
 * capture under way or stopped past the parse, it answers
 * {@link StoreAnswer.Unfinished} without running the query. {@link #readStoreWide} reads the store
 * across graphs and asks no graph's progress, so it is for questions about the store as a whole and
 * never for one graph's rows.
 *
 * <p>Reads serialize. One connection cannot carry two transactions, and requests arriving
 * concurrently would otherwise corrupt each other's; serializing them is the honest cost of the
 * single connection, and the remedy if it ever bites is a second reader per thread, which
 * {@link GraphitronModelStore#reader(ReadBudget)} mints as readily as the first. Nothing here pools.
 *
 * <p>Every reader states a {@link ReadBudget}, and it is a property of the session rather than of
 * each call. Serialized reads are exactly what makes an unbounded statement more than its own
 * caller's problem: one query that never returns is head-of-line blocking every request queued
 * behind it. The budget is what turns that into one request losing one answer. A consumer whose
 * grains want different budgets mints a reader per grain rather than bracketing each read, which
 * costs no statements and stops the two grains serializing behind each other besides.
 *
 * <p>Closing releases the connection and touches the database no further: an in-memory store's
 * database dies with its owner, a file-backed one is left on disk. A reader outliving its store is
 * a reader onto a closed database, and its next read fails as such rather than answering emptily.
 */
public final class StoreReader implements AutoCloseable {

    private final ReadSession session;

    StoreReader(Connection connection, ReadBudget budget) {
        this.session = new ReadSession(connection, budget);
    }

    /** The budget every statement this reader issues is held to. */
    public ReadBudget budget() {
        return session.budget();
    }

    /**
     * Runs {@code query} against {@code graphName}'s rows inside one transaction and returns what it
     * produced, {@link StoreAnswer.OutOfBudget} where a statement overran this reader's
     * {@link ReadBudget}, or {@link StoreAnswer.Unfinished} where the graph's capture row is
     * unfinished in the transaction's snapshot, in which case {@code query} is not run. A graph with
     * no capture row, never captured or written by a lone gatherer, is read as it stands.
     *
     * <p>The {@link DSLContext} handed to {@code query} is valid for that call only. Holding onto
     * it past the return puts a later query outside the transaction that made its predecessors
     * consistent, which is the failure this method exists to remove.
     *
     * <p>Only an expired budget becomes an arm. Every other failure propagates unchanged, because a
     * query the database refused is a defect in that query and an arm that swallowed it would turn
     * a build-breaking bug into a warning nobody reads. The transaction is ended on both
     * paths, which leaves the session usable for the next read: an aborted statement is the
     * statement's end, not the connection's.
     *
     * @throws IllegalStateException if the transaction cannot be opened, which means the database
     *         behind this reader is gone rather than that the query was wrong
     */
    public synchronized <T> StoreAnswer<T> read(String graphName, Function<DSLContext, T> query) {
        Objects.requireNonNull(graphName, "graphName");
        return read(dsl -> List.of(graphName), query);
    }

    /**
     * {@link #read(String, Function)} for a read whose graphs are known only inside its snapshot:
     * {@code graphsOf} names them from the same transaction {@code query} then runs in, and every
     * graph it names is checked. Where any of them has an unfinished capture, the first in name
     * order is answered as {@link StoreAnswer.Unfinished} and {@code query} is not run. A
     * {@code graphsOf} naming no graph runs {@code query} unguarded, there being no graph's rows
     * for it to read.
     *
     * <p>The door for a read that resolves documents to graphs before it reads them, where the
     * graph a document belongs to is itself a row of the snapshot.
     */
    public synchronized <T> StoreAnswer<T> read(
        Function<DSLContext, ? extends Collection<String>> graphsOf, Function<DSLContext, T> query
    ) {
        Objects.requireNonNull(graphsOf, "graphsOf");
        Objects.requireNonNull(query, "query");
        return session.transaction(dsl -> {
            StoreAnswer.Unfinished<T> refused = unfinished(dsl, graphsOf.apply(dsl));
            return refused != null ? refused : new StoreAnswer.Answered<>(query.apply(dsl));
        });
    }

    /**
     * Runs {@code query} against the store across graphs, inside one transaction and with no
     * graph's capture progress asked, and returns what it produced or
     * {@link StoreAnswer.OutOfBudget}. For questions about the store as a whole only: a query
     * reading one graph's rows here can read them between two gatherers' commits, which is what
     * {@link #read(String, Function)} refuses. {@code StoreWideReadCensusTest} holds its main-source
     * callers to a reasoned list.
     *
     * @throws IllegalStateException if the transaction cannot be opened
     */
    public synchronized <T> StoreAnswer<T> readStoreWide(Function<DSLContext, T> query) {
        Objects.requireNonNull(query, "query");
        return session.transaction(dsl -> new StoreAnswer.Answered<>(query.apply(dsl)));
    }

    /**
     * The first of {@code graphNames}, in name order, whose capture row is not finished, as
     * {@link StoreAnswer.Unfinished}, else {@code null}: where it stopped, the gatherer its failure
     * names or else its position, and why, in the one statement and so in the read's snapshot.
     */
    private static <T> StoreAnswer.Unfinished<T> unfinished(
        DSLContext dsl, Collection<String> graphNames
    ) {
        if (graphNames.isEmpty()) {
            return null;
        }
        var t = STORE_GRAPH_PROGRESS;
        var p = STORE_GRAPH_CAPTURE_POSITION;
        var f = STORE_GRAPH_CAPTURE_FAILURE;
        return dsl.select(t.GRAPH_NAME, t.LAST_STARTED, t.LAST_COMPLETED,
                coalesce(f.FAILED_GATHERER, p.GATHERER_NAME), f.FAILED_AT, f.FAILURE)
            .from(t)
            .leftJoin(p).on(p.GRAPH_NAME.eq(t.GRAPH_NAME))
            .leftJoin(f).on(f.GRAPH_NAME.eq(t.GRAPH_NAME))
            .where(t.GRAPH_NAME.in(graphNames))
            .and(t.GATHERER_NAME.eq(Progress.CAPTURE))
            .andNot(t.FINISHED)
            .orderBy(t.GRAPH_NAME)
            .limit(1)
            .fetchOne(Records.mapping(StoreAnswer.Unfinished<T>::new));
    }

    /** Releases the connection. The database itself is the store's to close, never a reader's. */
    @Override
    public void close() {
        session.close();
    }
}
