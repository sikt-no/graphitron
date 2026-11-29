package no.sikt.graphitron.rewrite.maven.watch;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Coalesces a burst of triggers into a single delayed task. Each {@link #schedule(Runnable)}
 * call cancels any pending task and reschedules it {@code windowMs} milliseconds in the future,
 * so a stream of events fired closer than the window apart fires the task exactly once after
 * the burst settles.
 *
 * <p>Single-threaded by design: the watch loop is the only producer, and one thread runs this
 * executor's tasks one after another. That orders one corpus's triggers and nothing else: the dev
 * loop keeps one executor per corpus it watches, so tasks of two executors run at once unless
 * their own bodies take turns, as the dev loop's rounds do.
 */
public final class DebounceExecutor implements AutoCloseable {

    private final ScheduledExecutorService executor;
    private final long windowMs;
    private ScheduledFuture<?> pending;

    public DebounceExecutor(long windowMs) {
        this.windowMs = windowMs;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "graphitron-dev-debounce");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Schedules {@code task} to run {@code windowMs} from now, cancelling any previously
     * scheduled task that has not yet started. A task already running is not interrupted; the
     * incoming trigger is queued behind it on the same single-thread executor.
     */
    public synchronized void schedule(Runnable task) {
        if (pending != null) {
            pending.cancel(false);
        }
        pending = executor.schedule(task, windowMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Drops a pending task and lets one already running finish rather than interrupting it. The
     * task regenerates, writing the fact store, and an interrupt that reaches a thread inside the
     * store's file I/O is the store's to survive, not this executor's to send.
     */
    @Override
    public synchronized void close() {
        if (pending != null) {
            pending.cancel(false);
            pending = null;
        }
        executor.shutdown();
        try {
            executor.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
