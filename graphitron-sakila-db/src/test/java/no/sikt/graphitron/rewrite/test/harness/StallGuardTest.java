package no.sikt.graphitron.rewrite.test.harness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ServiceLoader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request;

/**
 * The guard against a test JVM that stops making progress. The trigger is pinned over a clock and a
 * processor-time source the case moves by hand; one real launch shows a test that never finishes
 * reported by name and the JVM halted.
 */
class StallGuardTest {

    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);

    /** Set only while a case here launches {@link Stuck}, which a run selecting it any other way skips. */
    private static volatile CountDownLatch release;

    /** A clock and processor-time source moved by hand: the processor runs at {@code load} processors. */
    private static final class Machine {
        long now;
        long cpu;

        void advance(long minutes, double load) {
            now += minutes * MINUTE;
            cpu += (long) (minutes * MINUTE * load);
        }
    }

    private static StallGuard guard(Machine machine, Path reports, AtomicInteger halts) {
        return new StallGuard(Duration.ofMinutes(5), Duration.ZERO, reports, halts::incrementAndGet,
            () -> machine.now, () -> machine.cpu);
    }

    @Test
    void anIdleJvmIsHaltedOnceNoTestHasFinishedForTheBound(@TempDir Path reports) throws Exception {
        var machine = new Machine();
        var halts = new AtomicInteger();
        var guard = guard(machine, reports, halts);
        guard.testPlanExecutionStarted(null);
        for (int minute = 1; minute <= 4; minute++) {
            machine.advance(1, 0.01);
            guard.check();
        }
        assertThat(halts).hasValue(0);
        machine.advance(1, 0.01);
        guard.check();
        assertThat(halts).hasValue(1);
        assertThat(Files.readString(reports.resolve("stall-" + ProcessHandle.current().pid() + ".txt")))
            .startsWith("No test finished for 5 min 0 s, and this JVM used")
            .contains("it is idle, not slow");
    }

    @Test
    void aBusyJvmIsGivenFourTimesTheBound(@TempDir Path reports) throws Exception {
        var machine = new Machine();
        var halts = new AtomicInteger();
        var guard = guard(machine, reports, halts);
        guard.testPlanExecutionStarted(null);
        for (int minute = 1; minute < 20; minute++) {
            machine.advance(1, 1.0);
            guard.check();
        }
        assertThat(halts).as("a slow JVM is busy, and is left to finish").hasValue(0);
        machine.advance(1, 1.0);
        guard.check();
        assertThat(halts).hasValue(1);
        assertThat(Files.readString(reports.resolve("stall-" + ProcessHandle.current().pid() + ".txt")))
            .contains("4 times the bound, and this JVM was not idle");
    }

    @Test
    void aFinishedTestStartsTheBoundAgain(@TempDir Path reports) {
        var machine = new Machine();
        var halts = new AtomicInteger();
        var guard = guard(machine, reports, halts);
        guard.testPlanExecutionStarted(null);
        var test = bareLauncher().discover(request().selectors(selectClass(Quick.class)).build())
            .getRoots().iterator().next();
        guard.executionStarted(test);
        machine.advance(4, 0.01);
        guard.check();
        guard.executionFinished(test, TestExecutionResult.successful());
        machine.advance(4, 0.01);
        guard.check();
        assertThat(halts).hasValue(0);
        machine.advance(1, 0.01);
        guard.check();
        assertThat(halts).hasValue(1);
    }

    @Test
    void anUnsetBoundWatchesNothing(@TempDir Path reports) {
        var machine = new Machine();
        var halts = new AtomicInteger();
        var guard = new StallGuard(Duration.ZERO, Duration.ZERO, reports, halts::incrementAndGet,
            () -> machine.now, () -> machine.cpu);
        guard.testPlanExecutionStarted(null);
        machine.advance(600, 0.0);
        guard.check();
        assertThat(halts).hasValue(0);
    }

    @Test
    void aLaunchInWhichNoTestFinishesIsReportedAndHalted(@TempDir Path reports) throws Exception {
        release = new CountDownLatch(1);
        var halted = new CountDownLatch(1);
        var guard = new StallGuard(Duration.ofMillis(300), Duration.ofMillis(50), reports, halted::countDown,
            System::nanoTime, () -> -1);
        var launch = new Thread(() -> bareLauncher().execute(request().selectors(selectClass(Stuck.class)).build(), guard));
        launch.start();
        try {
            assertThat(halted.await(60, TimeUnit.SECONDS)).as("the guard halts").isTrue();
        } finally {
            release.countDown();
            release = null;
            launch.join(TimeUnit.SECONDS.toMillis(30));
        }
        assertThat(Files.readString(reports.resolve("stall-" + ProcessHandle.current().pid() + ".txt")))
            .contains(Stuck.class.getName() + ".waits(")
            .contains("Started, not finished")
            .contains("[class:" + Stuck.class.getName() + "]/[method:waits()]");
    }

    @Test
    void theGuardIsRegisteredWithTheJUnitPlatform() {
        assertThat(ServiceLoader.load(TestExecutionListener.class).stream().map(ServiceLoader.Provider::type))
            .contains(StallGuard.class);
    }

    /** A launcher with none of the listeners the classpath registers, so only the guard under test watches. */
    private static Launcher bareLauncher() {
        return LauncherFactory.create(LauncherConfig.builder()
            .enableTestExecutionListenerAutoRegistration(false)
            .enableLauncherSessionListenerAutoRegistration(false)
            .build());
    }

    /** Blocks only inside the launch above; selected any other way, it finds no latch and skips. */
    static class Stuck {
        @Test
        void waits() throws InterruptedException {
            var latch = release;
            assumeTrue(latch != null, "Stuck blocks only inside StallGuardTest's own launch");
            latch.await();
        }
    }

    /** Discovered, never run, for a test identifier the guard can track. */
    static class Quick {
        @Test
        void finishes() {
        }
    }
}
