package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.diagnostics.ReportFacts;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.sink.Progress;

import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.selectOne;

/**
 * The two axes every store-backed answer reports alongside itself: whether the store holds this
 * graph at all, and whether the newest read of its schema refused anything. Two orthogonal
 * questions rather than one tri-state, so a reader can tell "nothing has captured this graph" from
 * "the facts are here and the newest edit did not parse".
 *
 * <p>Both are rows. Availability is a completed capture of the graph: its capture row of
 * {@code store_graph_progress} carrying a {@code last_completed}. Not the {@code store_graph}
 * anchor's presence, which a reading refused at the parse enters for a new graph with nothing
 * captured under it, and which a diagnostics loader enters before any capture. Freshness is the emptiness of
 * {@code graphql_schema_problem} over the graph's partition: it is written on every pass, on either
 * outcome, so no rows means the document was read clean and rows mean the newest read refused
 * something while the transcription families hold the last facts transcribed: the parseable
 * sources' where the registry refused the document, and the last clean reading's where a file would
 * not parse, that reading ending at the parse. That is what {@code Previous} means.
 *
 * <p>One statement carrying two {@code EXISTS} predicates, one per axis. The freshness axis was an
 * or over two relations while the parser's refusals and the document-wide stages' were kept apart;
 * one relation records every stage now, the parse, the reduce, the loading rewrites and the
 * assembly, with the stage a column, and which stage refused is no business of this record's. A
 * federation {@code @link} the rewrites could not apply reads {@code Previous} like any other
 * refusal, which is what it is. Nothing here needs a count either: the axes turn on whether a partition
 * is empty, and a reader that counted refusals would be paying for a number the {@code diagnostics}
 * tools already answer properly.
 *
 * <p>Two readings of the axes are worth stating because a caller could expect otherwise. A graph
 * whose anchor exists but whose capture never completed reads as unavailable, whatever else the
 * store holds under it: no reading of its schema has finished, so there are no schema facts to be
 * current or previous about. And a graph that once completed a capture and whose newest pass met a
 * refusal reads as available with previous facts: the store genuinely holds the last facts it
 * transcribed, so answering as well as the facts allow and saying how current they are beats
 * declining to answer.
 *
 * <p>What is deliberately not an axis is whether a capture is running this instant. That is process
 * state with a crash-shaped failure mode, no tool's answer turns on it beyond "may refresh
 * shortly", so no relation carries it and nothing hands it in either. Server liveness is not an
 * axis for the opposite reason: a tool that answers has proved it.
 *
 * @param captured whether a capture of this graph has ever completed
 * @param refused whether the newest read of this graph's schema refused a source or a document
 * @param withheld whether the last dev round failed before it could report, its findings swept
 */
record SchemaLifecycle(boolean captured, boolean refused, boolean withheld) {

    /**
     * Reads both axes for the handle's graph in one statement.
     *
     * <p>Takes the handle rather than a {@code DSLContext} and a name, so a caller reading inside a
     * reader's transaction (the {@code schema} tool's shape) reports axes from the same commit its
     * payload came from, and a caller whose answer is one query off the session handle reads them
     * beside it.
     */
    static SchemaLifecycle read(StoreHandle store) {
        var row = store.dsl()
            .select(
                field(exists(selectOne()
                    .from(STORE_GRAPH_PROGRESS)
                    .where(STORE_GRAPH_PROGRESS.GRAPH_NAME.eq(store.graphName()))
                    .and(STORE_GRAPH_PROGRESS.GATHERER_NAME.eq(Progress.CAPTURE))
                    .and(STORE_GRAPH_PROGRESS.LAST_COMPLETED.isNotNull()))),
                field(exists(selectOne()
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(store.graphName())))),
                // The last round started reporting and did not complete, so its report is withheld.
                field(exists(selectOne()
                    .from(STORE_GRAPH_PROGRESS)
                    .where(STORE_GRAPH_PROGRESS.GRAPH_NAME.eq(store.graphName()))
                    .and(STORE_GRAPH_PROGRESS.GATHERER_NAME.eq(ReportFacts.GATHERER))
                    .and(STORE_GRAPH_PROGRESS.LAST_COMPLETED.isNull()
                        .or(STORE_GRAPH_PROGRESS.LAST_COMPLETED.lt(STORE_GRAPH_PROGRESS.LAST_STARTED))))))
            .fetchSingle();
        return new SchemaLifecycle(row.value1(), row.value2(), row.value3());
    }

    /**
     * Whether the last round's report stands, as the wire spells it: {@code Withheld} where a round
     * failed before it could report and its findings were swept rather than left on lines the edit
     * moved, {@code Current} otherwise.
     */
    String report() {
        return withheld ? "Withheld" : "Current";
    }

    /** The availability axis as the wire spells it. */
    String availability() {
        return captured ? "Built" : "Unavailable";
    }

    /**
     * The freshness axis as the wire spells it, absent where nothing has captured this graph: there
     * is no freshness of facts that are not there, which is why every caller omits the field rather
     * than sending it null.
     */
    Optional<String> freshness() {
        return captured ? Optional.of(refused ? "Previous" : "Current") : Optional.empty();
    }
}
