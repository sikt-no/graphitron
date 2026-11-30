package no.sikt.graphitron.model.boot;

import java.time.LocalDateTime;

/**
 * What a {@link StoreReader} read produced: either the answer, the news that the statement ran out
 * of its {@link ReadBudget} before it could produce one, or the news that the graph asked about is
 * mid-capture and so was not read at all.
 *
 * <p>An arm rather than an absence, and the distinction is the point. Every read path already has
 * shapes for "nothing to say": no graph has captured this file, the census holds no such class, the
 * type declares no fields. A read that did not <em>finish</em> is a fourth outcome whose right
 * response is not the same as any of those, because the consumer holds something better than an
 * empty answer, namely whatever it was already showing. Folding the two would make a timeout
 * indistinguishable from a fact's absence, which is exactly the confusion
 * {@link no.sikt.graphitron.model.read.SourceGraph.Uncaptured} exists one level up to prevent.
 *
 * <p>Sealed, so the compiler is the enforcer. A surface added later cannot inherit a posture by
 * saying nothing; it either states one in a switch or does not compile.
 *
 * <p>Deliberately carries no {@code orElse}. A convenience unwrap would let a caller take the
 * absence-shaped path without stating that it had chosen to, which is the whole failure this type
 * exists to make impossible.
 *
 * @param <T> what the read would have produced
 */
public sealed interface StoreAnswer<T> {

    /** The read finished, and {@code value} is what it produced, absences and emptiness included. */
    record Answered<T>(T value) implements StoreAnswer<T> {}

    /**
     * Every outcome that is not an answer. A surface whose response is the same for each of them,
     * keeping what it showed or refusing the call, states that once over this type and still has
     * the compiler name the cases where it switches on them.
     *
     * @param <T> what the read would have produced
     */
    sealed interface Unanswered<T> extends StoreAnswer<T> {}

    /**
     * The statement was aborted for overrunning {@code budget}, so there is no answer at all.
     *
     * @param sql the statement the database killed, which is what makes the resulting warning
     *     diagnostic rather than merely present: it is the one thing a bug report needs and the one
     *     thing nobody can reconstruct after the fact
     * @param budget the budget it overran, so a warning can name the number without the surface
     *     that renders it having to know which reader answered
     */
    record OutOfBudget<T>(String sql, ReadBudget budget) implements Unanswered<T> {}

    /**
     * The graph's capture row in {@code store_graph_progress} was unfinished in the read's
     * snapshot, completed never or before it last started, so the query was not run: what it would
     * have read is part of one reading and part of another, or of none. Two cases, told apart by
     * {@link #failed()}: a capture started and neither completed nor recorded a failure, under way
     * or stopped without one being written, the process dying or the record itself failing; and a
     * capture that failed, its {@code store_graph_capture_failure} row naming the gatherer it failed
     * in and the error. Readers refuse both the same way. The name covers both, the graph's reading
     * being unfinished either way.
     *
     * @param graphName the graph the read was scoped to
     * @param lastStarted when its capture last started
     * @param lastCompleted when its capture last completed, or {@code null} where none ever has
     * @param stoppedAt the gatherer its progress stops at: the gatherer the capture failed in where
     *     it failed, else among the gatherer rows this capture started the most recently started
     *     one that is itself unfinished, else the most recently started one, or {@code null} where
     *     the capture has begun no gatherer
     * @param lastFailed when the capture failed, or {@code null} where it has not
     * @param failure the error it failed with, its class and message, or {@code null} where it has
     *     not failed
     */
    record Unfinished<T>(
        String graphName, LocalDateTime lastStarted, LocalDateTime lastCompleted, String stoppedAt,
        LocalDateTime lastFailed, String failure
    ) implements Unanswered<T> {

        /** Whether the capture failed, rather than being under way or stopped without a word. */
        public boolean failed() {
            return lastFailed != null;
        }
    }
}
