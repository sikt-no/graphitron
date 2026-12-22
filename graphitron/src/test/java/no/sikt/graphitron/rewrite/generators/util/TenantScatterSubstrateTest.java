package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.session.SessionIdentityFixtures;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.SQLDialect;
import org.jooq.conf.Settings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Direct-carrier concurrency proofs for the {@code OwnedConnections.scatter} substrate: compiles
 * the real emitted multi-tenant runtime and drives it over fake JDBC (the
 * {@link OwnedConnectionsGeneratorTest} pattern), so every concurrency invariant has a named
 * enforcer here before any fan-out emitter rides on the helper. Covered: the concurrency cap, the
 * join deadline, failure isolation, outcome ordering, per-key single acquisition under contention,
 * the re-entrancy guard, the straggler contract (a timed-out worker's connection is aborted, never
 * closed under a live statement nor handed out again, a later ask of its key mints a connection of its
 * own, and its eventual completion lands harmlessly), and the worker's early release of the connection
 * it minted where nothing reads on it after the scatter.
 */
@UnitTier
class TenantScatterSubstrateTest {

    private static final String PACKAGE = "com.example";
    private static final String SCHEMA_PACKAGE = PACKAGE + ".schema";

    /**
     * The join deadline for a case where one worker is held past it. Every case that holds a worker
     * also needs that worker to have pinned its connection, and enlisted on any active field, before
     * the deadline expires, which a worker started late on a loaded build agent can miss; the held
     * worker is the only one that waits it out, but the join waits it out too, so every case that
     * holds a worker pays it in full: a second, twice what the cases timing out a pinned or queued
     * worker already run at, leaves a late worker room without making each case a five-second wait.
     */
    private static final Duration STRAGGLER_DEADLINE = Duration.ofSeconds(1);

    private static EmittedCodeHarness harness;
    private static Class<?> runtimeClass;
    private static Class<?> ownedConnectionsClass;
    private static Class<?> commitPolicyClass;
    private static Object commitPolicyCommit;
    private static Class<?> successClass;
    private static Class<?> failedClass;
    private static Class<?> timedOutClass;
    private static Class<?> providerClass;

    private final List<String> events = java.util.Collections.synchronizedList(new ArrayList<>());
    /** Labels whose fake connection fails {@code commit()}, after recording it. */
    private final java.util.Set<String> failCommitFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Labels whose probe statement fails as an aborted PostgreSQL transaction does. */
    private final java.util.Set<String> failProbeFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Labels whose commit fails with an unchecked exception, as a pool wrapper's might. */
    private final java.util.Set<String> uncheckedCommitFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Labels whose {@code setAutoCommit(false)} fails, after recording it. */
    private final java.util.Set<String> failOpenFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /**
     * Labels whose {@code abort} is refused, after recording it, as IronJacamar refuses one while another
     * thread's statement holds its lock.
     */
    private final java.util.Set<String> refuseAbortFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Labels whose {@code setAutoCommit(false)} blocks until the latch is released, after recording it. */
    private final Map<String, CountDownLatch> stallOpenFor = new java.util.concurrent.ConcurrentHashMap<>();

    @BeforeAll
    static void compile() {
        var hooks = SessionIdentityFixtures.recording();
        Map<String, TypeSpec> units = new LinkedHashMap<>();
        for (TypeSpec spec : ConnectionRuntimeClassGenerator.generate(PACKAGE, hooks, ClassName.get(String.class),
                TenantColumnFixtures.STRING_KEY_COLUMN)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronConnectionInstrumentationGenerator.generate(PACKAGE, ClassName.get(String.class), hooks)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        // The tenant-agreement guard raises the client-error type, which a real build always
        // emits beside the runtime.
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.generate()) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        // The fan-out failure path hands its throw to the router's log guard.
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        // The tenant key's canonical form is the column trip, held by the util package's ColumnValues.
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        runtimeClass = harness.load(SCHEMA_PACKAGE + ".GraphitronRuntime");
        ownedConnectionsClass = harness.load(SCHEMA_PACKAGE + ".OwnedConnections");
        successClass = harness.load(SCHEMA_PACKAGE + ".OwnedConnections$Outcome$Success");
        failedClass = harness.load(SCHEMA_PACKAGE + ".OwnedConnections$Outcome$Failed");
        timedOutClass = harness.load(SCHEMA_PACKAGE + ".OwnedConnections$Outcome$TimedOut");
        providerClass = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider");
        commitPolicyClass = java.util.Arrays.stream(providerClass.getDeclaredClasses())
            .filter(c -> c.getSimpleName().equals("CommitPolicy"))
            .findFirst().orElseThrow();
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object commit = Enum.valueOf((Class) commitPolicyClass, "COMMIT");
        commitPolicyCommit = commit;
        // Warm jOOQ's static initialization (first-ever DSL.using in a JVM costs hundreds of ms):
        // the deadline tests below hold one worker past a short join deadline and need the OTHER
        // worker's dslFor to be fast, not paying one-time class-init inside the measured window.
        org.jooq.impl.DSL.using(SQLDialect.POSTGRES);
    }

    @AfterAll
    static void close() {
        if (harness != null) {
            harness.close();
        }
    }

    @BeforeEach
    void resetEvents() {
        events.clear();
        failCommitFor.clear();
        failProbeFor.clear();
        uncheckedCommitFor.clear();
        failOpenFor.clear();
        refuseAbortFor.clear();
        stallOpenFor.clear();
    }

    @Test
    void scatter_runsWorkersInParallel_boundedByTheConcurrencyCap() throws Throwable {
        Object runtime = newRuntime(sources("A", "B", "C", "D"), 2, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);

        // With a cap of 2 and four keys, exactly two workers can be in flight: a barrier of two
        // proves genuine parallelism (a serial run would deadlock the barrier, tripping its
        // timeout into a Failed outcome), and the active counter proves the bound holds.
        var barrier = new CyclicBarrier(2);
        var active = new AtomicInteger();
        var maxActive = new AtomicInteger();
        Function<Object, Object> perTenant = dsl -> {
            int now = active.incrementAndGet();
            maxActive.accumulateAndGet(now, Math::max);
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                active.decrementAndGet();
            }
            return "ok";
        };

        List<?> outcomes = scatter(tc, List.of("A", "B", "C", "D"), perTenant);

        assertThat(outcomes).hasSize(4).allSatisfy(o -> assertThat(o).isInstanceOf(successClass));
        assertThat(maxActive.get())
            .as("two workers genuinely overlap (parallelism), and never more than the cap")
            .isEqualTo(2);
        releaseAll(tc);
    }

    @Test
    void scatter_joinDeadline_yieldsTimedOutForTheStragglerAndSuccessForTheRest() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, STRAGGLER_DEADLINE);
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl ->
            "A-conn".equals(connectionLabel(dsl)) ? awaitThen(hold, "late") : "ok");

        assertThat(outcomes.get(0)).as("the held worker misses the deadline").isInstanceOf(timedOutClass);
        assertThat(outcomes.get(1)).isInstanceOf(successClass);
        assertThat(key(outcomes.get(0))).isEqualTo("A");
        hold.countDown();
        releaseAll(tc);
    }

    @Test
    void scatter_failureIsolation_oneThrowingWorkerCarriesItsCauseWhileSiblingsSucceed() throws Throwable {
        Object runtime = newRuntime(sources("A", "B", "C"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        var boom = new IllegalArgumentException("tenant B exploded");

        List<?> outcomes = scatter(tc, List.of("A", "B", "C"), dsl -> {
            if ("B-conn".equals(connectionLabel(dsl))) {
                throw boom;
            }
            return "ok";
        });

        assertThat(outcomes.get(0)).isInstanceOf(successClass);
        assertThat(outcomes.get(1)).isInstanceOf(failedClass);
        assertThat(cause(outcomes.get(1))).as("the cause is carried, never swallowed").isSameAs(boom);
        assertThat(outcomes.get(2)).isInstanceOf(successClass);
        releaseAll(tc);
    }

    @Test
    void scatter_outcomesComeBackInKeyIterationOrder_withValuesAttached() throws Throwable {
        Object runtime = newRuntime(sources("A", "B", "C"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);

        List<?> outcomes = scatter(tc, List.of("C", "A", "B"), dsl -> connectionLabel(dsl));

        assertThat(outcomes).extracting(TenantScatterSubstrateTest::key)
            .as("outcome order is the keys' iteration order, not completion order")
            .containsExactly("C", "A", "B");
        assertThat(outcomes).extracting(TenantScatterSubstrateTest::value)
            .as("each worker saw its own tenant's connection")
            .containsExactly("C-conn", "A-conn", "B-conn");
        assertThat(events)
            .as("per-tenant session identity mounted once per acquisition, also under concurrency")
            .contains("connect:A", "connect:B", "connect:C");
        releaseAll(tc);
    }

    @Test
    void dslFor_pinsExactlyOncePerKeyUnderContention() throws Throwable {
        Object runtime = newRuntime(sources("A"), 8, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);

        int contenders = 8;
        var start = new CyclicBarrier(contenders);
        var done = new CountDownLatch(contenders);
        var failures = java.util.Collections.synchronizedList(new ArrayList<Throwable>());
        for (int i = 0; i < contenders; i++) {
            new Thread(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    dslFor(tc, "A");
                } catch (Throwable t) {
                    failures.add(t);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(failures).isEmpty();
        assertThat(events.stream().filter(e -> e.equals("getConnection:A")).count())
            .as("many threads racing the same key acquire exactly one pin")
            .isEqualTo(1);
        releaseAll(tc);
    }

    @Test
    void scatter_isNotReentrant_aPerTenantBodyCallingScatterFailsImmediately() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);

        List<?> outcomes = scatter(tc, List.of("A"), dsl -> {
            try {
                return scatter(tc, List.of("B"), inner -> "never");
            } catch (Throwable t) {
                throw new RuntimeException(t);
            }
        });

        assertThat(outcomes.get(0)).isInstanceOf(failedClass);
        Throwable cause = cause(outcomes.get(0));
        while (cause.getCause() != null && !(cause instanceof IllegalStateException)) {
            cause = cause.getCause();
        }
        assertThat(cause)
            .as("the nested scatter throws the guard immediately rather than deadlocking the pool")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not re-entrant");
        assertThat(events).as("the inner scatter never pinned tenant B").doesNotContain("getConnection:B");
        releaseAll(tc);
    }

    @Test
    void acquisitionAfterRelease_isRefused_withoutBorrowingOrMounting() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        dslFor(tc, "A");
        releaseAll(tc);
        events.clear();

        assertThatThrownBy(() -> dslFor(tc, "A"))
            .as("a key the operation pinned and released is not pinned again")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("A connection for tenant 'A' was requested after the operation had released its connections.");
        assertThatThrownBy(() -> dslFor(tc, "B"))
            .as("nor is a key it never touched")
            .isInstanceOf(IllegalStateException.class);
        assertThat(events)
            .as("the refusal comes before the pool: nothing is borrowed, so nothing is left mounted")
            .isEmpty();
    }

    @Test
    void pinInFlightAcrossRelease_isAbortedAndRefused() throws Throwable {
        var entered = new CountDownLatch(1);
        var gate = new CountDownLatch(1);
        var sources = new LinkedHashMap<String, DataSource>();
        sources.put("A", gated(fakeDataSource("A", false), entered, gate));
        Object runtime = newRuntime(sources, 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);

        var late = java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                dslFor(tc, "A");
            } catch (Throwable e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).as("the acquisition is parked inside the pin").isTrue();
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    releaseAll(tc);
                } catch (Throwable e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            }).get(5, TimeUnit.SECONDS);
        } finally {
            gate.countDown();
        }

        assertThatThrownBy(() -> late.get(5, TimeUnit.SECONDS))
            .as("the pin that completed after release is never handed out")
            .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(events)
            .filteredOn(e -> !e.startsWith("setAutoCommit:"))
            .as("the late pin aborts its own connection before the pool is told, never unmounted "
                + "(the fake arrives with autocommit off, so acquire rolls back before forcing it on)")
            .containsExactly("getConnection:A", "rollback:A", "connect:A", "abort:A", "close:A");
    }

    @Test
    void straggler_releaseAllAbortsItsConnection_neverReusesIt_andCompletionLandsHarmlessly() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, STRAGGLER_DEADLINE);
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);
        var workerDone = new CountDownLatch(1);

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl -> {
            if ("A-conn".equals(connectionLabel(dsl))) {
                try {
                    return awaitThen(hold, "late");
                } finally {
                    workerDone.countDown();
                }
            }
            return "ok";
        });
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        events.clear();
        releaseAll(tc);
        assertThat(events)
            .as("the settled tenant releases normally; the straggler's connection is aborted before the"
                + " pool is told, and its identity is never 'unmounted' concurrently")
            .contains("disconnect:B", "close:B")
            .containsSubsequence("abort:A", "close:A")
            .doesNotContain("disconnect:A");

        // The straggler's eventual completion neither throws into the void nor pins anything new.
        events.clear();
        hold.countDown();
        assertThat(workerDone.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(events).as("no new pin, no release-path activity from the late completion").isEmpty();
    }

    @Test
    void straggler_whoseAbortIsRefused_isLeftToItsWorker_whichFinishesTheJobWithoutAnUnmount() throws Throwable {
        // The pool refuses the abort while the worker's statement runs. Closing then could lend the
        // live session to the next borrower, and releasing the lease would run the unmount under the
        // worker; so releaseAll leaves the connection to the worker, whose own abort ends it.
        Object runtime = newRuntime(sources("A", "B"), 4, STRAGGLER_DEADLINE);
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);
        refuseAbortFor.add("A");

        List<?> outcomes = scatter(tc, List.of("A", "B"),
            dsl -> "A-conn".equals(connectionLabel(dsl)) ? awaitThen(hold, "late") : "ok");
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        events.clear();
        releaseAll(tc);
        assertThat(events)
            .as("releaseAll returns: the refused connection is neither closed nor unmounted, the other released")
            .contains("abort-refused:A", "disconnect:B", "close:B")
            .doesNotContain("abort:A", "close:A", "disconnect:A");

        refuseAbortFor.remove("A");
        hold.countDown();
        awaitEvent("close:A");
        assertThat(events).as("the worker's own abort ends the session, still without the unmount")
            .doesNotContain("disconnect:A");
        assertAbortedBeforeThePoolIsTold("A");
    }

    @Test
    void interruptedJoin_timesOutWorkersLikeTheDeadline_soReleaseAbortsNotCloses() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);
        var pinned = new CountDownLatch(2);
        var outcomes = new java.util.concurrent.atomic.AtomicReference<List<?>>();
        var scatterFailure = new java.util.concurrent.atomic.AtomicReference<Throwable>();

        Thread dispatch = new Thread(() -> {
            try {
                // Both workers hold, so neither future is complete when the interrupt lands:
                // the first get throws on the interrupt, and the re-set flag makes the second
                // get throw immediately too (a completed future would return its value instead).
                outcomes.set(scatter(tc, List.of("A", "B"), dsl -> {
                    pinned.countDown();
                    return awaitThen(hold, "late");
                }));
            } catch (Throwable t) {
                scatterFailure.set(t);
            }
        });
        dispatch.start();
        // Interrupt only once both workers are parked in their per-tenant body, bound to the
        // connection they run on, so the join's time-out takes each connection out of the map and
        // releaseAll, running while the workers are still held, is the aborter. (The workers themselves are never interrupted; the interrupt lands in the join,
        // since nothing stops a JDBC call safely.)
        assertThat(pinned.await(5, TimeUnit.SECONDS)).as("both workers reach their body").isTrue();
        dispatch.interrupt();
        dispatch.join(5_000);

        assertThat(dispatch.isAlive()).isFalse();
        assertThat(scatterFailure.get()).as("the join reports outcomes, it does not throw").isNull();
        assertThat(outcomes.get()).hasSize(2);
        assertThat(outcomes.get()).allSatisfy(o -> assertThat(o).isInstanceOf(failedClass));

        // Both workers are timed out: release aborts rather than closes under a possibly-live worker.
        events.clear();
        releaseAll(tc);
        assertThat(events)
            .containsSubsequence("abort:A", "close:A")
            .containsSubsequence("abort:B", "close:B")
            .doesNotContain("disconnect:A", "disconnect:B");
        assertAbortedBeforeThePoolIsTold("A");
        assertAbortedBeforeThePoolIsTold("B");
        hold.countDown();
    }

    @Test
    void rejectedExecutionMidSubmit_timesOutAlreadySubmittedWorkers_andPropagates() throws Throwable {
        // A consumer-supplied executor that accepts the first worker and rejects the second: the
        // first worker may already be running, so it is timed out before the rejection propagates
        // and its connection is aborted, never closed; the never-submitted key has no worker.
        var delegate = java.util.concurrent.Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "test-fanout");
            thread.setDaemon(true);
            return thread;
        });
        var submits = new AtomicInteger();
        var pinned = new CountDownLatch(1);
        Executor rejecting = task -> {
            if (submits.incrementAndGet() > 1) {
                // Hold the rejection until worker A is parked in its per-tenant body, bound to its
                // connection, so the time-out below takes that connection out of the map and
                // releaseAll, running while A is still held, aborts it. This await runs
                // on the submitting thread while the accepted worker runs on the delegate pool, so
                // it cannot self-block.
                try {
                    if (!pinned.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("worker A never reached its per-tenant body");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                throw new java.util.concurrent.RejectedExecutionException("saturated");
            }
            delegate.execute(task);
        };
        Object runtime = hosted(runtimeClass
            .getConstructor(SQLDialect.class, Settings.class, Executor.class, Duration.class)
            .newInstance(SQLDialect.POSTGRES, new Settings(), rejecting, Duration.ofSeconds(10)), sources("A", "B"));
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);

        assertThatThrownBy(() -> scatter(tc, List.of("A", "B"), dsl -> {
            pinned.countDown();
            return awaitThen(hold, "late");
        }))
            .as("the fanned field fails as one unit; the rejection is not swallowed")
            .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);

        dslFor(tc, "B"); // never submitted, no worker: pinned as any key is

        events.clear();
        releaseAll(tc);
        assertThat(events)
            .as("the submitted key aborts (worker possibly live); the pinned-but-unsubmitted key releases")
            .contains("disconnect:B", "close:B")
            .doesNotContain("disconnect:A");
        assertAbortedBeforeThePoolIsTold("A");
        hold.countDown();
    }

    // --- a worker's connection, released as it finishes ---------------------------------------------

    @Test
    void scatter_nothingReadAfter_eachWorkerReleasesItsConnectionBeforeTheJoinReturns() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10)));

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl -> "ok", false);

        assertThat(outcomes).allSatisfy(o -> assertThat(o).isInstanceOf(successClass));
        assertThat(events)
            .as("each worker unmounted and returned the connection it minted before the join returned")
            .contains("disconnect:A", "close:A", "disconnect:B", "close:B");
        events.clear();
        releaseAll(tc);
        assertThat(events).as("nothing was left for the operation's end").isEmpty();
    }

    @Test
    void scatter_readAfter_holdsEveryConnectionToTheOperationsEnd() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10)));

        scatter(tc, List.of("A", "B"), dsl -> "ok", true);

        assertThat(events).noneMatch(e -> e.startsWith("close:") || e.startsWith("disconnect:"));
        releaseAll(tc);
        assertThat(events).contains("disconnect:A", "close:A", "disconnect:B", "close:B");
    }

    @Test
    void scatter_aConnectionHeldBeforeTheScatter_isLeftForReleaseAll() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10)));
        Object before = dslFor(tc, "A");

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl -> dsl, false);

        assertThat(value(outcomes.get(0))).as("the worker ran on the connection the operation held").isSameAs(before);
        assertThat(events).as("only the connection the scatter minted goes back")
            .contains("close:B").doesNotContain("close:A");
        assertThat(dslFor(tc, "A")).isSameAs(before);
        releaseAll(tc);
        assertThat(events).contains("disconnect:A", "close:A");
    }

    @Test
    void scatter_dispatchedUnderAMutationField_holdsThoughNothingReadsAfter() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A"), 4, Duration.ofSeconds(10)));
        beginField(tc, "m");

        scatter(tc, List.of("A"), dsl -> "ok", false);

        assertThat(events).as("the worker's connection carries the field's transaction")
            .contains("setAutoCommit:A:false").doesNotContain("close:A");
        assertThat(settleField(tc, false)).isNull();
        assertThat(events).contains("commit:A").doesNotContain("close:A");
        releaseAll(tc);
        assertThat(events).contains("close:A");
    }

    @Test
    void aKeyReleasedEarly_isAskedOfTheSourceAgain_neverWhileItsLeaseIsHeld() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A"), 4, Duration.ofSeconds(10)));

        scatter(tc, List.of("A"), dsl -> "ok", false);
        scatter(tc, List.of("A"), dsl -> "ok", false);
        dslFor(tc, "A");

        assertThat(events).filteredOn(e -> e.startsWith("getConnection:") || e.startsWith("close:"))
            .as("each acquisition after the first follows the release of the one before it")
            .containsExactly("getConnection:A", "close:A", "getConnection:A", "close:A", "getConnection:A");
        releaseAll(tc);
    }

    // --- a straggler's connection --------------------------------------------------------------------

    @Test
    void straggler_aLaterAskOfItsKeyMintsAConnectionOfItsOwn_andTheStragglerIsAbortedWhenItsWorkerReturns()
            throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A"), 4, STRAGGLER_DEADLINE));
        var hold = new CountDownLatch(1);

        List<?> outcomes = scatter(tc, List.of("A"), dsl -> awaitThen(hold, "late"), false);
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        Object fresh = dslFor(tc, "A");
        assertThat(events).filteredOn("getConnection:A"::equals)
            .as("the timed-out connection left the map at the join, so the key is asked for again")
            .hasSize(2);

        events.clear();
        hold.countDown();
        awaitEvent("close:A");
        assertThat(events).as("the straggler is aborted before the pool is told, never unmounted")
            .doesNotContain("disconnect:A");
        assertAbortedBeforeThePoolIsTold("A");
        assertThat(dslFor(tc, "A")).as("the fresh connection stays the key's").isSameAs(fresh);

        events.clear();
        releaseAll(tc);
        assertThat(events).as("only the fresh connection is left, and it is released")
            .contains("disconnect:A", "close:A").doesNotContain("abort:A");
    }

    @Test
    void straggler_timedOutBeforeItsWorkerResolved_neverAcquires() throws Throwable {
        // One worker at a time: B waits behind A, which holds past the deadline, so B's slot times
        // out before B starts.
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "test-fanout");
            thread.setDaemon(true);
            return thread;
        });
        Object runtime = hosted(runtimeClass
            .getConstructor(SQLDialect.class, Settings.class, Executor.class, Duration.class)
            .newInstance(SQLDialect.POSTGRES, new Settings(), pool, Duration.ofMillis(500)), sources("A", "B"));
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl -> awaitThen(hold, "late"), false);
        assertThat(outcomes).allSatisfy(o -> assertThat(o).isInstanceOf(timedOutClass));

        hold.countDown();
        // The pool runs its tasks in order, so this one runs after B's worker has returned.
        pool.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertThat(events).as("B's worker returned without acquiring").doesNotContain("getConnection:B");
        releaseAll(tc);
        pool.shutdown();
    }

    @Test
    void straggler_timedOutWhileItsWorkerPinned_leavesNoEntry_soALaterAskMintsItsOwn() throws Throwable {
        var entered = new CountDownLatch(1);
        var gate = new CountDownLatch(1);
        var tenantSources = new LinkedHashMap<String, DataSource>();
        tenantSources.put("A", gated(fakeDataSource("A", false), entered, gate));
        Object tc = newOwnedConnections(newRuntime(tenantSources, 4, Duration.ofMillis(500)));

        List<?> outcomes = scatter(tc, List.of("A"), dsl -> "ok", false);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        gate.countDown();
        awaitEvent("close:A");
        assertThat(events).as("the pin the join no longer waited for is aborted, never unmounted")
            .doesNotContain("disconnect:A");
        assertAbortedBeforeThePoolIsTold("A");

        events.clear();
        dslFor(tc, "A");
        assertThat(events).as("the map recorded nothing for the key").contains("getConnection:A");
        releaseAll(tc);
        assertThat(events).contains("disconnect:A", "close:A");
    }

    // --- driving helpers -------------------------------------------------------------------------

    /**
     * {@code label}'s connection was aborted, ending its session, before the close that tells the pool,
     * and closed once: a close first would return a session another thread may still be running on.
     */
    private void assertAbortedBeforeThePoolIsTold(String label) {
        List<String> seen;
        synchronized (events) {
            seen = List.copyOf(events);
        }
        assertThat(seen).as("aborted, then closed once").containsOnlyOnce("close:" + label);
        assertThat(seen.indexOf("abort:" + label)).as("the abort comes first")
            .isNotNegative().isLessThan(seen.indexOf("close:" + label));
    }

    /** Waits for {@code event}: a worker's own settle runs as it returns, off the test's thread. */
    private void awaitEvent(String event) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!events.contains(event)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no " + event + " in " + events);
            }
            Thread.sleep(10);
        }
    }

    // --- a mutation field's transaction across scatter workers -----------------------------------

    @Test
    void mutationField_aTimedOutTenantsScope_isNeverEnded_andFailsTheField() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, STRAGGLER_DEADLINE);
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);
        beginField(tc, "m");

        // Each worker enlists on the field before its unit of work runs, so A's connection holds an
        // open field transaction when its worker misses the deadline.
        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl ->
            "A-conn".equals(connectionLabel(dsl)) ? awaitThen(hold, "late") : "ok");
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        events.clear();
        Throwable cause = settleField(tc, false);

        assertThat(cause)
            .as("settling discovered the failure, so it is reported at the field")
            .hasMessageContaining("Tenant 'A' timed out");
        assertThat(events)
            .as("the field fails, so the responsive tenant rolls back; the straggler's connection is"
                + " neither probed nor ended while its worker may still run on it")
            .contains("rollback:B", "setAutoCommit:B:true")
            .doesNotContain("commit:B", "probe:A", "rollback:A", "commit:A", "setAutoCommit:A:true");

        hold.countDown();
        awaitEvent("close:A");
        assertAbortedBeforeThePoolIsTold("A");
        releaseAll(tc);
    }

    @Test
    void mutationField_thatFailed_rollsBackEveryConnectionItTouched() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        dslFor(tc, "A");
        dslFor(tc, "B");

        events.clear();
        assertThat(settleField(tc, true))
            .as("the field had already failed, so settling reports nothing of its own")
            .isNull();
        assertThat(events)
            .contains("rollback:A", "rollback:B")
            .doesNotContain("commit:A", "commit:B", "probe:A", "probe:B");
        releaseAll(tc);
    }

    @Test
    void mutationField_aFailedCommitOnTheSecondConnection_keepsTheFirstsCommit_andFailsTheField() throws Throwable {
        Object runtime = newRuntime(sources("A", "B", "C"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        dslFor(tc, "A");
        dslFor(tc, "B");
        dslFor(tc, "C");
        failCommitFor.add("B");

        events.clear();
        Throwable cause = settleField(tc, false);

        assertThat(cause).isInstanceOf(SQLException.class).hasMessageContaining("deferred");
        assertThat(events)
            .as("every connection is probed before any of them commits, then they commit in the order"
                + " opened: A commits, B's commit fails and rolls back, and C, after the field failed,"
                + " rolls back")
            .containsSubsequence("probe:A", "probe:B", "probe:C", "commit:A", "commit:B", "rollback:B", "rollback:C")
            .doesNotContain("rollback:A", "commit:C");
        releaseAll(tc);
    }

    @Test
    void mutationField_aStragglerAfterItsFieldSettled_isRefused_andWritesNothing() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, STRAGGLER_DEADLINE);
        Object tc = newOwnedConnections(runtime);
        var hold = new CountDownLatch(1);
        var workerDone = new CountDownLatch(1);
        var straggler = new java.util.concurrent.atomic.AtomicReference<Object>();
        beginField(tc, "first");

        List<?> outcomes = scatter(tc, List.of("A"), dsl -> {
            awaitThen(hold, null);
            try {
                // A straggler that resumes after its field settled and acquires another key.
                return dslFor(tc, "B");
            } catch (Throwable e) {
                straggler.set(e);
                return e;
            } finally {
                workerDone.countDown();
            }
        });
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);
        settleField(tc, false);
        beginField(tc, "second");

        events.clear();
        hold.countDown();
        assertThat(workerDone.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat((Throwable) straggler.get())
            .as("the acquisition is refused, so the straggler can write nothing")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("has settled");
        assertThat(events)
            .as("B is pinned, but the settled first field opens nothing on it, and the second field"
                + " never sees the straggler")
            .contains("getConnection:B")
            .doesNotContain("setAutoCommit:B:false");

        events.clear();
        assertThat(settleField(tc, false)).as("the second field has nothing to fail for").isNull();
        assertThat(events).doesNotContain("commit:B", "rollback:B");
        releaseAll(tc);
    }

    @Test
    void mutationField_refusesAFreshConnectionForATimedOutKey_andALaterFieldMintsItAfreshAsItsOwn() throws Throwable {
        Object tc = newOwnedConnections(newRuntime(sources("A"), 4, STRAGGLER_DEADLINE));
        var hold = new CountDownLatch(1);
        beginField(tc, "first");

        List<?> outcomes = scatter(tc, List.of("A"), dsl -> awaitThen(hold, "late"), false);
        assertThat(outcomes.get(0)).isInstanceOf(timedOutClass);

        assertThatThrownBy(() -> dslFor(tc, "A"))
            .as("the field opened A's connection and it timed out: one field never holds two for one key")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("timed out while mutation field");
        assertThat(settleField(tc, false)).hasMessageContaining("Tenant 'A' timed out");

        beginField(tc, "second");
        events.clear();
        dslFor(tc, "A");
        assertThat(settleField(tc, false)).as("the second field's own connection commits").isNull();
        assertThat(events).as("the connection minted after the timeout is the second field's")
            .containsSubsequence("setAutoCommit:A:false", "probe:A", "commit:A");

        hold.countDown();
        releaseAll(tc);
    }

    // --- nested transactions are savepoints, and settle scans before it commits -----------------------

    @Test
    void mutationField_aCaughtNestedFailure_commitsEveryConnection() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        var a = (org.jooq.DSLContext) dslFor(tc, "A");
        dslFor(tc, "B");
        events.clear();
        try {
            a.transactionResult(tx -> { throw new IllegalStateException("boom"); });
        } catch (IllegalStateException caught) {
            // the consumer's code decides the nested failure is not fatal
        }
        assertThat(events).as("the nested scope rolled back to its own savepoint only")
            .containsExactly("setSavepoint:A", "rollbackToSavepoint:A");

        events.clear();
        Throwable report = settleField(tc, false);

        assertThat(report).as("nothing failed the field").isNull();
        assertThat(events).contains("commit:A", "commit:B").doesNotContain("rollback:A", "rollback:B");
        releaseAll(tc);
    }

    @Test
    void mutationField_aFailedOwnWrite_runsInTheFieldsTransaction_andTheRouterFailsTheField() throws Throwable {
        Object runtime = newRuntime(sources("A"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        var a = (org.jooq.DSLContext) dslFor(tc, "A");
        events.clear();
        try {
            providerClass.getMethod("inTransaction", org.jooq.DSLContext.class, org.jooq.TransactionalCallable.class)
                .invoke(null, a, (org.jooq.TransactionalCallable<Object>) tx -> {
                    throw new IllegalStateException("fetcher failed");
                });
        } catch (java.lang.reflect.InvocationTargetException caught) {
            // propagates to the router in a real field, which marks the field failed
        }
        assertThat(events).as("graphitron's own write takes no savepoint inside the field").isEmpty();

        Throwable report = settleField(tc, true);

        assertThat(report).as("the router's error is the report; no second one").isNull();
        assertThat(events).contains("rollback:A").doesNotContain("commit:A");
        releaseAll(tc);
    }

    @Test
    void mutationField_aProbeThatFailsOnTheSecondConnection_leavesTheFirstUncommitted() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        dslFor(tc, "A");
        dslFor(tc, "B");
        failProbeFor.add("B");

        events.clear();
        Throwable cause = settleField(tc, false);

        assertThat(cause).isInstanceOf(SQLException.class).hasMessageContaining("aborted");
        assertThat(events).contains("probe:A", "probe:B", "rollback:A", "rollback:B")
            .doesNotContain("commit:A", "commit:B");
        releaseAll(tc);
    }

    @Test
    void mutationField_anUncheckedFailureSettlingOneConnection_failsTheField_andTheOthersStillSettle() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        beginField(tc, "m");
        dslFor(tc, "A");
        dslFor(tc, "B");
        uncheckedCommitFor.add("A");

        events.clear();
        Throwable cause = settleField(tc, false);

        assertThat(cause).isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("pool wrapper");
        assertThat(events).as("A's commit failed, so A and B roll back; B is not left unsettled")
            .contains("commit:A", "rollback:A", "rollback:B").doesNotContain("commit:B");
        releaseAll(tc);
    }

    @Test
    void mutationField_aWorkerWhoseOpenStalls_blocksNeitherAnotherWorkersEnlistNorTheSettle() throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofMillis(400));
        Object tc = newOwnedConnections(runtime);
        var stall = new CountDownLatch(1);
        stallOpenFor.put("A", stall);
        beginField(tc, "m");

        List<?> outcomes = scatter(tc, List.of("A", "B"), dsl -> dsl);

        assertThat(outcomes.stream().map(o -> o.getClass().getName()).toList())
            .as("B enlisted and finished while A's open was stalled; A missed the deadline")
            .containsExactly(timedOutClass.getName(), successClass.getName());
        events.clear();
        Throwable cause = settleField(tc, false);

        assertThat(cause).as("settle returned without waiting for the stalled open")
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("still opening");
        assertThat(events).contains("rollback:B").doesNotContain("commit:B", "commit:A", "rollback:A");
        stall.countDown();
        releaseAll(tc);
    }

    @Test
    void mutationField_aSecondAcquirerOfAKey_waitsForTheOpen_andFailsWhenTheOpenFailed() throws Throwable {
        Object runtime = newRuntime(sources("A"), 4, Duration.ofSeconds(10));
        Object tc = newOwnedConnections(runtime);
        var stall = new CountDownLatch(1);
        stallOpenFor.put("A", stall);
        failOpenFor.add("A");
        beginField(tc, "m");
        var results = new java.util.concurrent.ConcurrentLinkedQueue<Object>();
        var done = new CountDownLatch(2);
        for (int i = 0; i < 2; i++) {
            new Thread(() -> {
                try {
                    results.add(dslFor(tc, "A"));
                } catch (Throwable e) {
                    results.add(e);
                } finally {
                    done.countDown();
                }
            }).start();
        }

        assertThat(done.await(300, TimeUnit.MILLISECONDS))
            .as("neither acquirer is handed a context while the open is still running").isFalse();
        stall.countDown();
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(results).as("the waiter fails the way the first acquirer did")
            .hasSize(2).allSatisfy(r -> assertThat(r).isInstanceOf(SQLException.class));
        settleField(tc, false);
        releaseAll(tc);
    }

    // --- release on a synchronous abort, driven through the engine, connections on two keys ----

    /** Runs a query whose fields {@code a} and {@code b} pin tenants A and B, aborting at {@code c}. */
    private java.util.concurrent.CompletableFuture<graphql.ExecutionResult> queryAbortingAtThirdField(
            SynchronousAbortDriver.Abort abort) throws Throwable {
        Object runtime = newRuntime(sources("A", "B"), 4, Duration.ofSeconds(10));
        Method dslFor = ownedConnectionsClass.getMethod("dslFor", String.class);
        Map<String, String> keyOf = Map.of("a", "A", "b", "B");
        var fields = List.of("a", "b", "c");
        var engine = SynchronousAbortDriver.engine(((Hosted) runtime).runtime(), fields, ownedConnectionsClass,
            field -> carrier -> {
                if (keyOf.containsKey(field)) {
                    dslFor.invoke(carrier, keyOf.get(field));
                }
            },
            new SynchronousAbortDriver.AbortAt("c", abort));
        Map<Object, Object> context = new java.util.HashMap<>();
        context.put(no.sikt.graphitron.emit.SessionIdentityRows.CONTEXT_KEY, ((Hosted) runtime).source());
        return SynchronousAbortDriver.execute(engine, "query", fields, context);
    }

    private void assertBothTenantsUnmountedAndReturned() {
        assertThat(events).contains("disconnect:A", "close:A", "disconnect:B", "close:B");
        assertThat(events.indexOf("disconnect:A")).isLessThan(events.indexOf("close:A"));
        assertThat(events.indexOf("disconnect:B")).isLessThan(events.indexOf("close:B"));
        assertThat(events).noneMatch(e -> e.startsWith("abort:"));
    }

    @Test
    void engine_query_cancelledBeforeALaterRootFieldDispatches_releasesEveryTenantsConnection() throws Throwable {
        graphql.ExecutionResult result = queryAbortingAtThirdField(SynchronousAbortDriver.Abort.CANCEL).get();

        assertThat(result.getErrors()).singleElement()
            .isInstanceOf(graphql.execution.AbortExecutionException.class);
        assertBothTenantsUnmountedAndReturned();
    }

    @Test
    void engine_query_exceptionDuringDispatchOfALaterRootField_releasesEveryTenantsConnection() throws Throwable {
        var future = queryAbortingAtThirdField(SynchronousAbortDriver.Abort.THROW);

        assertThatThrownBy(future::get)
            .isInstanceOf(java.util.concurrent.ExecutionException.class)
            .hasCauseInstanceOf(SynchronousAbortDriver.InjectedFailure.class);
        assertBothTenantsUnmountedAndReturned();
    }

    private Map<String, DataSource> sources(String... labels) {
        var sources = new LinkedHashMap<String, DataSource>();
        for (String label : labels) {
            sources.put(label, fakeDataSource(label, false));
        }
        return sources;
    }

    /**
     * A runtime with a bounded fan-out pool, paired with the request source over
     * {@code tenantSources} and a default pool. Returned as {@code Object} so the cases read as they
     * did when the runtime held the pools.
     */
    private Object newRuntime(Map<String, DataSource> tenantSources, int cap, Duration timeout) throws Throwable {
        return hosted(runtimeClass.getConstructor(SQLDialect.class, Settings.class, int.class, Duration.class)
            .newInstance(SQLDialect.POSTGRES, new Settings(), cap, timeout), tenantSources);
    }

    private Hosted hosted(Object runtime, Map<String, DataSource> tenantSources) throws Exception {
        var pools = new LinkedHashMap<String, DataSource>(tenantSources);
        pools.put(RecordingSource.DEFAULT, fakeDataSource(RecordingSource.DEFAULT, false));
        return new Hosted(runtime, RecordingSource.create(harness, SCHEMA_PACKAGE, "{}", pools),
            List.copyOf(tenantSources.keySet()));
    }

    /** A runtime, the request's source, and the tenants that source hosts, in the order given. */
    private record Hosted(Object runtime, Object source, List<String> tenants) {}

    private Object newOwnedConnections(Object runtime) throws Throwable {
        Hosted hosted = (Hosted) runtime;
        Class<?> sourceClass = harness.load(SCHEMA_PACKAGE + ".ConnectionSource");
        return ownedConnectionsClass.getConstructor(runtimeClass, commitPolicyClass, sourceClass)
            .newInstance(hosted.runtime(), commitPolicyCommit, hosted.source());
    }

    /** A scatter whose connections the request reads afterwards, so each is held to the operation's end. */
    private List<?> scatter(Object tc, Collection<String> keys, Function<Object, Object> perTenant) throws Throwable {
        return scatter(tc, keys, perTenant, true);
    }

    private List<?> scatter(Object tc, Collection<String> keys, Function<Object, Object> perTenant,
                            boolean readAfter) throws Throwable {
        return (List<?>) invoke(() -> ownedConnectionsClass
            .getMethod("scatter", Collection.class, Function.class, boolean.class)
            .invoke(tc, keys, perTenant, readAfter));
    }

    private void beginField(Object tc, String resultKey) throws Throwable {
        invoke(() -> ownedConnectionsClass.getMethod("beginField", List.class).invoke(tc, List.of(resultKey)));
    }

    private Throwable settleField(Object tc, boolean failed) throws Throwable {
        return (Throwable) invoke(() -> ownedConnectionsClass.getMethod("settleField", boolean.class).invoke(tc, failed));
    }

    private Object dslFor(Object tc, Object key) throws Throwable {
        return invoke(() -> ownedConnectionsClass.getMethod("dslFor", String.class).invoke(tc, key));
    }

    private void releaseAll(Object tc) throws Throwable {
        invoke(() -> ownedConnectionsClass.getMethod("releaseAll").invoke(tc));
    }

    private static Object invoke(ThrowingSupplier body) throws Throwable {
        try {
            return body.get();
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object key(Object outcome) {
        return read(outcome, "key");
    }

    private static Object value(Object outcome) {
        return read(outcome, "value");
    }

    private static Throwable cause(Object outcome) {
        return (Throwable) read(outcome, "cause");
    }

    private static Object read(Object outcome, String accessor) {
        try {
            return outcome.getClass().getMethod(accessor).invoke(outcome);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** The tenant label baked into the fake connection a worker's {@code DSLContext} wraps. */
    private static String connectionLabel(Object dsl) {
        // The harness loader is parented to this test's loader, so jOOQ types are shared and the
        // emitted DSLContext casts directly.
        return String.valueOf(((org.jooq.DSLContext) dsl).configuration().connectionProvider().acquire());
    }

    private static Object awaitThen(CountDownLatch latch, Object result) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
        return result;
    }

    @FunctionalInterface
    private interface ThrowingSupplier {
        Object get() throws Exception;
    }

    // --- recording fakes -------------------------------------------------------------------------

    private DataSource fakeDataSource(String label, boolean failDisconnect) {
        return (DataSource) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    events.add("getConnection:" + label);
                    return fakeConnection(label, failDisconnect);
                }
                return objectMethodOrDefault(proxy, method, args, "fakeDataSource:" + label);
            });
    }

    /**
     * Wraps {@code inner} so {@code getConnection} signals {@code entered}, then parks until
     * {@code gate} opens: an acquisition held inside the pin, for racing it against release.
     */
    private DataSource gated(DataSource inner, CountDownLatch entered, CountDownLatch gate) {
        return (DataSource) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    entered.countDown();
                    if (!gate.await(10, TimeUnit.SECONDS)) {
                        throw new SQLException("gate never opened");
                    }
                }
                return method.invoke(inner, args);
            });
    }

    private Connection fakeConnection(String label, boolean failDisconnect) {
        boolean[] autoCommit = {false};
        boolean[] closed = {false};
        return (Connection) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                // The <variables> hook runs prepareStatement for both connect and disconnect; the disconnect
                // SQL is the one that clears to the empty string. Label the hook phase off the SQL. The
                // reset release issues after the unmount is answered quietly.
                case "prepareStatement" -> {
                    if (FakeSessionSettings.isReset((String) args[0])) {
                        yield fakePreparedStatement(false);
                    }
                    boolean disconnect = ((String) args[0]).contains("'', false");
                    // The connect event fires mid-pin, before the worker binds its slot:
                    // it is not a worker-is-settled signal, so never synchronize a test on it.
                    events.add((disconnect ? "disconnect:" : "connect:") + label);
                    yield fakePreparedStatement(disconnect && failDisconnect);
                }
                // A mutation field's transaction on this connection, as the carrier opens and ends it.
                case "setAutoCommit" -> {
                    events.add("setAutoCommit:" + label + ":" + args[0]);
                    if (Boolean.FALSE.equals(args[0])) {
                        var stall = stallOpenFor.get(label);
                        if (stall != null) stall.await();
                        if (failOpenFor.contains(label)) throw new SQLException("autocommit refused", "08003");
                    }
                    autoCommit[0] = (Boolean) args[0];
                    yield null;
                }
                case "getAutoCommit" -> autoCommit[0];
                case "commit" -> {
                    events.add("commit:" + label);
                    if (uncheckedCommitFor.contains(label)) throw new UnsupportedOperationException("pool wrapper failed");
                    if (failCommitFor.contains(label)) throw new SQLException("deferred constraint violated", "23503");
                    yield null;
                }
                case "createStatement" -> fakeStatement(label);
                case "rollback" -> {
                    events.add((args != null && args.length == 1 ? "rollbackToSavepoint:" : "rollback:") + label);
                    yield null;
                }
                // A nested transaction inside the field's: a savepoint.
                case "setSavepoint" -> {
                    events.add("setSavepoint:" + label);
                    yield Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{java.sql.Savepoint.class},
                        (sp, m, a) -> objectMethodOrDefault(sp, m, a, label + "-savepoint"));
                }
                case "releaseSavepoint" -> { events.add("releaseSavepoint:" + label); yield null; }
                case "getMetaData" -> FakeSessionSettings.postgres(harness.classLoader());
                case "isClosed" -> closed[0];
                case "close" -> { closed[0] = true; events.add("close:" + label); yield null; }
                case "abort" -> {
                    if (refuseAbortFor.contains(label)) {
                        events.add("abort-refused:" + label);
                        throw new SQLException("lock wait timed out", "HY000");
                    }
                    events.add("abort:" + label);
                    yield null;
                }
                case "toString" -> label + "-conn";
                default -> objectMethodOrDefault(proxy, method, args, label);
            });
    }

    private java.sql.Statement fakeStatement(String label) {
        return (java.sql.Statement) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{java.sql.Statement.class},
            (proxy, method, args) -> {
                // The acquire-time capture of session settings reads an empty result.
                if (method.getName().equals("executeQuery")) {
                    return FakeSessionSettings.resultSet(harness.classLoader(), List.of());
                }
                // A mutation field's settle probe.
                if (method.getName().equals("execute")) {
                    events.add("probe:" + label);
                    if (failProbeFor.contains(label)) {
                        throw new SQLException("current transaction is aborted", "25P02");
                    }
                }
                return objectMethodOrDefault(proxy, method, args, "fakeStatement");
            });
    }

    private PreparedStatement fakePreparedStatement(boolean throwOnExecute) {
        return (PreparedStatement) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{PreparedStatement.class}, (proxy, method, args) -> switch (method.getName()) {
                case "execute" -> {
                    if (throwOnExecute) {
                        throw new SQLException("disconnect failed");
                    }
                    yield false;
                }
                default -> objectMethodOrDefault(proxy, method, args, "fakePreparedStatement");
            });
    }

    private static Object objectMethodOrDefault(Object proxy, Method method, Object[] args, String label) {
        return switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == (args == null ? null : args[0]);
            case "toString" -> label;
            default -> defaultValue(method.getReturnType());
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == void.class) {
            return null;
        }
        if (type == char.class) {
            return '\0';
        }
        return 0;
    }
}
