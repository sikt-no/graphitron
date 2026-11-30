package no.sikt.graphitron.model.sink;

import org.jooq.DSLContext;

import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * One gatherer's run of a capture, recorded in {@code store_graph_progress} so the store says how
 * far a reading got.
 *
 * <p>A capture commits as it goes: each gatherer commits its own work in whatever transactions
 * suit it, so a reading that stops partway leaves the gatherers it finished committed and the rest
 * as the previous reading left them. Mark and sweep is what makes that safe: a row still true is
 * never deleted, only one the reading no longer finds. This records the run and nothing else, and
 * opens a transaction only around the capture's own start and failure, which touch two relations.
 *
 * <p>A gatherer calls {@link #started} before it touches anything, so one that never returns has
 * already named itself, and {@link #completed} once its work is committed. One that throws never
 * reaches the second call, which is what leaves its row unfinished; a capture that throws also
 * records, through {@link #failed}, which gatherer was running and why it stopped, in
 * {@code store_graph_capture_failure}, and the capture's next start deletes that row, which is its
 * sweep. The instants are the wall clock's, the reading's own staying on
 * {@code store_graph.last_captured} and on every row it marks.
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
        var t = STORE_GRAPH_PROGRESS;
        if (CAPTURE.equals(gatherer)) {
            // A capture starting again says nothing yet about how it ends, so the last one's
            // failure goes with its start, in the one commit.
            dsl.transaction(tx -> {
                var f = STORE_GRAPH_CAPTURE_FAILURE;
                tx.dsl().deleteFrom(f).where(f.GRAPH_NAME.eq(graphName)).execute();
                tx.dsl().insertInto(t, t.GRAPH_NAME, t.GATHERER_NAME, t.LAST_STARTED)
                    .values(graphName, gatherer, now)
                    .onDuplicateKeyUpdate()
                    .set(t.LAST_STARTED, now)
                    .execute();
            });
            return;
        }
        dsl.insertInto(t, t.GRAPH_NAME, t.GATHERER_NAME, t.LAST_STARTED)
            .values(graphName, gatherer, now)
            .onDuplicateKeyUpdate()
            .set(t.LAST_STARTED, now)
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
     * that its process ended there: {@link #INTERRUPTED}, at the gatherer the capture's progress
     * stops at. Only for a store no capture can be writing at the time;
     * {@code GraphitronModelStore} calls it when it opens the first handle on a file, which one
     * process holds at a time.
     */
    public static void interrupted(DSLContext dsl) {
        var t = STORE_GRAPH_PROGRESS;
        var f = STORE_GRAPH_CAPTURE_FAILURE;
        var unfinished = dsl.select(t.GRAPH_NAME, t.LAST_STARTED).from(t)
            .where(t.GATHERER_NAME.eq(CAPTURE))
            .and(t.LAST_COMPLETED.isNull().or(t.LAST_COMPLETED.lt(t.LAST_STARTED)))
            .andNotExists(selectOne().from(f).where(f.GRAPH_NAME.eq(t.GRAPH_NAME)))
            .fetch();
        for (var capture : unfinished) {
            var g = STORE_GRAPH_PROGRESS.as("g");
            var open = g.LAST_COMPLETED.isNull().or(g.LAST_COMPLETED.lt(g.LAST_STARTED));
            // The gatherer still open in this capture, else the last one it started.
            String at = dsl.select(g.GATHERER_NAME).from(g)
                .where(g.GRAPH_NAME.eq(capture.value1()))
                .and(g.GATHERER_NAME.ne(CAPTURE))
                .and(g.LAST_STARTED.ge(capture.value2()))
                .orderBy(when(open, inline(0)).otherwise(inline(1)), g.LAST_STARTED.desc(), g.GATHERER_NAME)
                .limit(1)
                .fetchOne(g.GATHERER_NAME);
            dsl.insertInto(f, f.GRAPH_NAME, f.FAILED_AT, f.FAILED_GATHERER, f.FAILURE)
                .values(capture.value1(), LocalDateTime.now(), at == null ? CAPTURE : at, INTERRUPTED)
                .onDuplicateKeyIgnore()
                .execute();
        }
    }

    /** Records that {@code gatherer} finished reading {@code graphName}, its work committed. */
    public static void completed(DSLContext dsl, String graphName, String gatherer) {
        if (graphName == null) {
            return;
        }
        var t = STORE_GRAPH_PROGRESS;
        dsl.update(t)
            .set(t.LAST_COMPLETED, LocalDateTime.now())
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
