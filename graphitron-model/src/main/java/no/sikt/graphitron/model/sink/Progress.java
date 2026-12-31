package no.sikt.graphitron.model.sink;

import org.jooq.DSLContext;

import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_POSITION;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * One gatherer's run of a capture, recorded in {@code store_graph_progress} so the store says how
 * far a reading got.
 *
 * <p>A capture commits as it goes: each gatherer commits its own work in whatever transactions
 * suit it, so a reading that stops partway leaves the gatherers it finished committed and the rest
 * as the previous reading left them. Mark and sweep is what makes that safe: a row still true is
 * never deleted, only one the reading no longer finds. This records the run and nothing else, in
 * transactions of its own.
 *
 * <p>A gatherer calls {@link #started} before it touches anything, so one that never returns has
 * already named itself, there and as the capture's position in {@code store_graph_capture_position},
 * and {@link #completed} once its work is committed. The row's {@code finished} is false from the
 * first call to the second, so one that throws leaves it false, whatever the clock read at either; a
 * capture that throws also
 * records, through {@link #failed}, which gatherer was running and why it stopped, in
 * {@code store_graph_capture_failure}, and the capture's next start deletes that row and the
 * position, which is their sweep. The instants are the wall clock's, the reading's own staying on
 * {@code store_graph.last_captured}.
 *
 * <p>A run for no graph records nothing: the classpath families are store-global, and a reading
 * claimed for no graph is no graph's capture to report on.
 */
public final class Progress {

    /** The row spanning the whole capture, which the capture records itself. */
    public static final String CAPTURE = "capture";

    /** The longest failure text {@code store_graph_capture_failure} holds, as its check states. */
    static final int FAILURE_LENGTH = 2000;

    private Progress() {
    }

    /** Records that {@code gatherer} began reading {@code graphName}. */
    public static void started(DSLContext dsl, String graphName, String gatherer) {
        if (graphName == null) {
            return;
        }
        var now = LocalDateTime.now();
        var times = WriteTimes.of(dsl);
        if (times != null) {
            if (CAPTURE.equals(gatherer)) {
                times.begin(graphName, now);
            } else {
                times.gatherer(gatherer);
            }
        }
        // A capture starting again says nothing yet about where it stops or how it ends, so the last
        // one's position and failure go with its start, and a gatherer's start is the capture's new
        // position, each in the one commit.
        dsl.transaction(tx -> {
            var p = STORE_GRAPH_CAPTURE_POSITION;
            if (CAPTURE.equals(gatherer)) {
                var f = STORE_GRAPH_CAPTURE_FAILURE;
                tx.dsl().deleteFrom(f).where(f.GRAPH_NAME.eq(graphName)).execute();
                tx.dsl().deleteFrom(p).where(p.GRAPH_NAME.eq(graphName)).execute();
                start(tx.dsl(), graphName, gatherer, now);
            } else {
                start(tx.dsl(), graphName, gatherer, now);
                tx.dsl().insertInto(p, p.GRAPH_NAME, p.GATHERER_NAME)
                    .values(graphName, gatherer)
                    .onDuplicateKeyUpdate()
                    .set(p.GATHERER_NAME, gatherer)
                    .execute();
            }
        });
    }

    /**
     * Records that {@code writer}, which writes about {@code graphName} outside its capture, began:
     * its own row alone, where the capture stopped and why being no business of it.
     */
    public static void startedOutsideCapture(DSLContext dsl, String graphName, String writer) {
        start(dsl, graphName, writer, LocalDateTime.now());
    }

    private static void start(DSLContext dsl, String graphName, String gatherer, LocalDateTime now) {
        var t = STORE_GRAPH_PROGRESS;
        dsl.insertInto(t, t.GRAPH_NAME, t.GATHERER_NAME, t.LAST_STARTED, t.FINISHED)
            .values(graphName, gatherer, now, false)
            .onDuplicateKeyUpdate()
            .set(t.LAST_STARTED, now)
            .set(t.FINISHED, false)
            .execute();
    }

    /**
     * Records in {@code store_graph_capture_failure} that {@code graphName}'s capture failed with
     * {@code failure} while {@code gatherer} ran, or {@link #CAPTURE} where no gatherer was running,
     * replacing any earlier failure of the graph. In a transaction of its own, so the record stands
     * whatever the failing gatherer left open; the text is the error's class and message, cut to
     * what the column holds.
     */
    public static void failed(DSLContext dsl, String graphName, String gatherer, Throwable failure) {
        if (graphName == null) {
            return;
        }
        String text = failure.getClass().getName()
            + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        String bounded = text.length() <= FAILURE_LENGTH ? text : text.substring(0, FAILURE_LENGTH);
        var f = STORE_GRAPH_CAPTURE_FAILURE;
        var at = LocalDateTime.now();
        dsl.transaction(tx -> tx.dsl()
            .insertInto(f, f.GRAPH_NAME, f.FAILED_AT, f.FAILED_GATHERER, f.FAILURE)
            .values(graphName, at, gatherer, bounded)
            .onDuplicateKeyUpdate()
            .set(f.FAILED_AT, at)
            .set(f.FAILED_GATHERER, gatherer)
            .set(f.FAILURE, bounded)
            .execute());
    }

    /** What a capture whose process ended before it finished, or before it could say why it stopped, records. */
    public static final String INTERRUPTED = "interrupted: the capture's process ended";

    /**
     * Records, for every graph whose capture started and neither completed nor recorded a failure,
     * that its process ended there: {@link #INTERRUPTED}, at the capture's position, or at
     * {@link #CAPTURE} where it had started no gatherer. Only for a store no capture can be writing at the time;
     * {@code GraphitronModelStore} calls it when it opens the first handle on a file, which one
     * process holds at a time.
     */
    public static void interrupted(DSLContext dsl) {
        var t = STORE_GRAPH_PROGRESS;
        var p = STORE_GRAPH_CAPTURE_POSITION;
        var f = STORE_GRAPH_CAPTURE_FAILURE;
        dsl.insertInto(f, f.GRAPH_NAME, f.FAILED_AT, f.FAILED_GATHERER, f.FAILURE)
            .select(select(t.GRAPH_NAME, val(LocalDateTime.now()),
                    coalesce(p.GATHERER_NAME, inline(CAPTURE)), val(INTERRUPTED))
                .from(t)
                .leftJoin(p).on(p.GRAPH_NAME.eq(t.GRAPH_NAME))
                .where(t.GATHERER_NAME.eq(CAPTURE))
                .andNot(t.FINISHED)
                .andNotExists(selectOne().from(f).where(f.GRAPH_NAME.eq(t.GRAPH_NAME))))
            .execute();
    }

    /** Records that {@code gatherer} finished reading {@code graphName}, its work committed. */
    public static void completed(DSLContext dsl, String graphName, String gatherer) {
        if (graphName == null) {
            return;
        }
        var t = STORE_GRAPH_PROGRESS;
        dsl.update(t)
            .set(t.LAST_COMPLETED, LocalDateTime.now())
            .set(t.FINISHED, true)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.GATHERER_NAME.eq(gatherer))
            .execute();
        var times = WriteTimes.of(dsl);
        if (times != null) {
            if (CAPTURE.equals(gatherer)) {
                times.finish(dsl);
            } else {
                times.gatherer(CAPTURE);
            }
        }
    }
}
