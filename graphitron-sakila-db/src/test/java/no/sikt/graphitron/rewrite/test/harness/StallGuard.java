package no.sikt.graphitron.rewrite.test.harness;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Halts a test JVM that has stopped making progress, after writing down why.
 *
 * <p>A test JVM can stop for good without failing. Two threads that each wait on a class the other
 * is initializing never wake: no JUnit timeout can interrupt them, and the JVM's deadlock detector
 * does not report them. Such a JVM holds the build until something outside it gives up, which on
 * CI was once the job's six-hour limit. This listener gives up first, on the sign that tells a hang
 * from slowness: no test has finished for {@value #PROPERTY} minutes, and in that time the JVM has
 * used less than a tenth of one processor. A slow JVM is busy. A JVM that keeps a processor busy
 * without finishing a test gets {@value #BUSY_FACTOR} times as long.
 *
 * <p>Before halting, it writes {@code target/surefire-reports/stall-<pid>.txt}. A line saying why
 * comes first. Then comes a thread dump with the locks each thread holds and waits on, taken with
 * {@code jcmd}, because only that dump names a wait on another thread's class initialization. Then
 * come the tests that started and did not finish, a list that leaves out a class stuck in its static
 * initializer, since JUnit runs that before it reports the class started. Last come the collectors'
 * counts and the heap. The JVM halts even when writing the report fails. Surefire then reports a fork
 * that ended without saying goodbye, and the build fails.
 *
 * <p>Off unless {@value #PROPERTY} is set, which the root pom does for every surefire run (an IDE
 * that takes surefire's settings, as IntelliJ does by default, sets it too), and off under a
 * debugger, whose breakpoints stop tests on purpose. Registered with the JUnit Platform
 * through {@code META-INF/services}, so it watches every module that takes this module's test-jar.
 */
public final class StallGuard implements TestExecutionListener {

    /** The system property bounding, in minutes, how long an idle JVM may go without a test finishing. */
    public static final String PROPERTY = "graphitron.test.stallMinutes";

    /** How many times the bound a busy JVM may go without a test finishing. */
    static final int BUSY_FACTOR = 4;

    /** The share of one processor below which a JVM counts as idle. */
    static final double IDLE_SHARE = 0.1;

    private record Sample(long at, long cpu) {}

    private final Duration bound;
    private final Duration poll;
    private final Path reports;
    private final Runnable halt;
    private final LongSupplier clock;
    private final LongSupplier cpu;

    private final Map<TestIdentifier, Long> running = new ConcurrentHashMap<>();
    private final Deque<Sample> samples = new ArrayDeque<>();
    private final AtomicBoolean fired = new AtomicBoolean();
    private volatile long lastFinished;
    private volatile Thread watcher;

    /** The guard the JUnit Platform registers: the bound from {@value #PROPERTY}, halting the JVM. */
    public StallGuard() {
        this(configuredBound(), Duration.ofSeconds(30), Path.of(System.getProperty("user.dir"), "target", "surefire-reports"),
            () -> Runtime.getRuntime().halt(1), System::nanoTime, StallGuard::processCpuNanos);
    }

    /**
     * A guard over the given clock and processor-time source, in nanoseconds. A zero {@code poll}
     * starts no watcher thread, and the caller looks with {@link #check()} instead.
     */
    StallGuard(Duration bound, Duration poll, Path reports, Runnable halt, LongSupplier clock, LongSupplier cpu) {
        this.bound = bound;
        this.poll = poll;
        this.reports = reports;
        this.halt = halt;
        this.clock = clock;
        this.cpu = cpu;
        this.lastFinished = clock.getAsLong();
    }

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        if (!bound.isPositive()) {
            return;
        }
        lastFinished = clock.getAsLong();
        synchronized (samples) {
            samples.addLast(new Sample(lastFinished, cpu.getAsLong()));
        }
        if (poll.isPositive()) {
            var thread = new Thread(this::watch, "stall-guard");
            thread.setDaemon(true);
            watcher = thread;
            thread.start();
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        var thread = watcher;
        watcher = null;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public void executionStarted(TestIdentifier test) {
        running.put(test, clock.getAsLong());
    }

    @Override
    public void executionSkipped(TestIdentifier test, String reason) {
        lastFinished = clock.getAsLong();
    }

    @Override
    public void executionFinished(TestIdentifier test, TestExecutionResult result) {
        running.remove(test);
        lastFinished = clock.getAsLong();
    }

    private void watch() {
        try {
            while (watcher == Thread.currentThread() && !fired.get()) {
                Thread.sleep(poll);
                check();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    /** Takes one look, and halts the JVM when it has stalled. */
    void check() {
        if (!bound.isPositive() || fired.get()) {
            return;
        }
        synchronized (samples) {
            look();
        }
    }

    private void look() {
        long now = clock.getAsLong();
        long window = bound.toNanos();
        samples.addLast(new Sample(now, cpu.getAsLong()));
        // Keep one sample at or before the window's start, so the window spans the whole bound.
        while (samples.size() > 1) {
            var second = samples.stream().skip(1).findFirst().orElseThrow();
            if (second.at() > now - window) {
                break;
            }
            samples.removeFirst();
        }
        var first = samples.getFirst();
        long quiet = now - lastFinished;
        long used = samples.getLast().cpu() - first.cpu();
        boolean idle = first.at() <= now - window && first.cpu() >= 0 && used < IDLE_SHARE * (now - first.at());
        if ((quiet >= window && idle) || quiet >= BUSY_FACTOR * window) {
            if (fired.compareAndSet(false, true)) {
                try {
                    report(Duration.ofNanos(quiet), idle ? Duration.ofNanos(used) : null, Duration.ofNanos(now - first.at()));
                } finally {
                    halt.run();
                }
            }
        }
    }

    private void report(Duration quiet, Duration used, Duration over) {
        long pid = ProcessHandle.current().pid();
        Path file = reports.resolve("stall-" + pid + ".txt");
        var err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        String why = used != null
            ? "No test finished for " + span(quiet) + ", and this JVM used " + span(used) + " of processor time in the last "
                + span(over) + ": it is idle, not slow."
            : "No test finished for " + span(quiet) + ", " + BUSY_FACTOR + " times the bound, and this JVM was not idle.";
        try {
            Files.createDirectories(reports);
            Files.writeString(file, why + " " + PROPERTY + " is " + bound.toMinutes() + ". Halting pid " + pid + ".\n\n");
            threadDump(pid, file);
            Files.writeString(file, afterTheDump(), StandardOpenOption.APPEND);
            err.println("StallGuard: " + why + " A thread dump and the tests still running are in " + file + ". Halting this JVM.");
        } catch (IOException | RuntimeException e) {
            err.println("StallGuard: " + why + " Writing the report to " + file + " failed (" + e + "). Halting this JVM.");
        }
    }

    private String afterTheDump() {
        var out = new StringBuilder("\nStarted, not finished, longest first:\n");
        long now = clock.getAsLong();
        running.entrySet().stream()
            .sorted(Map.Entry.comparingByValue())
            .forEach(e -> out.append("  ").append(span(Duration.ofNanos(now - e.getValue()))).append("  ")
                .append(e.getKey().getUniqueId()).append('\n'));
        out.append("A class can be stuck without appearing here: JUnit runs a class's static initializer before it")
            .append(" reports the class started.\n\nCollectors:\n");
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            out.append("  ").append(gc.getName()).append(": ").append(gc.getCollectionCount()).append(" collections, ")
                .append(gc.getCollectionTime()).append(" ms\n");
        }
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        out.append("  heap: ").append(heap.getUsed() >> 20).append(" MB used of ").append(heap.getMax() >> 20).append(" MB\n");
        return out.toString();
    }

    private static void threadDump(long pid, Path file) throws IOException {
        var bin = Path.of(System.getProperty("java.home"), "bin");
        var jcmd = Files.isExecutable(bin.resolve("jcmd")) ? bin.resolve("jcmd") : bin.resolve("jcmd.exe");
        if (Files.isExecutable(jcmd)) {
            var builder = new ProcessBuilder(jcmd.toString(), Long.toString(pid), "Thread.print", "-l")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(file.toFile()));
            // Options meant for the build's JVMs, a flight recording among them, are not jcmd's.
            builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"));
            var process = builder.start();
            try {
                if (process.waitFor(2, TimeUnit.MINUTES) && process.exitValue() == 0) {
                    return;
                }
                process.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Files.writeString(file, platformThreadDump(), StandardOpenOption.APPEND);
    }

    private static String platformThreadDump() {
        var out = new StringBuilder("jcmd could not be run; the platform's thread dump, which does not name")
            .append(" class-initialization waits:\n\n");
        for (ThreadInfo info : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
            out.append('"').append(info.getThreadName()).append("\" ").append(info.getThreadState());
            if (info.getLockName() != null) {
                out.append(" on ").append(info.getLockName());
            }
            if (info.getLockOwnerName() != null) {
                out.append(" owned by \"").append(info.getLockOwnerName()).append('"');
            }
            out.append('\n');
            var stack = info.getStackTrace();
            for (int depth = 0; depth < stack.length; depth++) {
                out.append("\tat ").append(stack[depth]).append('\n');
                for (MonitorInfo monitor : info.getLockedMonitors()) {
                    if (monitor.getLockedStackDepth() == depth) {
                        out.append("\t- locked ").append(monitor).append('\n');
                    }
                }
            }
            for (LockInfo lock : info.getLockedSynchronizers()) {
                out.append("\t- holds ").append(lock).append('\n');
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static String span(Duration span) {
        return span.toMinutes() > 0
            ? span.toMinutes() + " min " + span.toSecondsPart() + " s"
            : String.format(Locale.ROOT, "%.1f s", span.toMillis() / 1000.0);
    }

    private static Duration configuredBound() {
        String minutes = System.getProperty(PROPERTY);
        if (minutes == null || minutes.isBlank() || debugged()) {
            return Duration.ZERO;
        }
        return Duration.ofMinutes(Long.parseLong(minutes.strip()));
    }

    private static long processCpuNanos() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
            ? os.getProcessCpuTime()
            : -1;
    }

    private static boolean debugged() {
        return ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
            .anyMatch(arg -> arg.startsWith("-agentlib:jdwp") || arg.startsWith("-Xrunjdwp") || arg.equals("-Xdebug"));
    }
}
