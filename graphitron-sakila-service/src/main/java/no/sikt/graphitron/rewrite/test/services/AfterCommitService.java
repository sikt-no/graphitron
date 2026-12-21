package no.sikt.graphitron.rewrite.test.services;

import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Fixture for running code after a real commit: {@code @service} mutations that write marker rows
 * into {@code mutation_scope_marker} and register an action after each write. They register through
 * {@link AfterCommit}, an interface of this module's own, which is how the user documentation
 * advises a consumer to call the generated {@code Graphitron.afterCommit}: this module cannot name
 * the generated facade, so the test that owns a marker wires it, and is told each time an action
 * for that marker runs.
 */
public final class AfterCommitService {

    /** Where a service registers code to run once the transaction it is in has committed. */
    @FunctionalInterface
    public interface AfterCommit {
        void afterCommit(DSLContext ctx, Runnable action);
    }

    private record Watch(AfterCommit afterCommit, Consumer<String> ran) {}

    private static final Map<String, Watch> WATCHES = new ConcurrentHashMap<>();

    private AfterCommitService() {}

    /**
     * Wires the services writing {@code marker} to {@code afterCommit}, and tells {@code ran} the
     * label of each of their actions as it runs. Keyed by marker, so test classes running at once
     * each wire their own build's facade.
     */
    public static void watch(String marker, AfterCommit afterCommit, Consumer<String> ran) {
        WATCHES.put(marker, new Watch(afterCommit, ran));
    }

    /** Unwires {@code marker}. */
    public static void forget(String marker) {
        WATCHES.remove(marker);
    }

    /** Writes a marker row, and registers an action labelled {@code written}. */
    public static String writeThenAfterCommit(DSLContext dsl, String marker) {
        insert(dsl, marker);
        afterCommit(dsl, marker, "written", () -> { });
        return marker;
    }

    /** Writes a marker row, registers an action, then throws an exception no {@code @error} channel claims. */
    public static String writeAfterCommitThenThrow(DSLContext dsl, String marker) {
        insert(dsl, marker);
        afterCommit(dsl, marker, "written", () -> { });
        throw new IllegalStateException("after-commit fixture: failing after the write");
    }

    /**
     * Commits two transactions of its own, one marker row in each, each registering an action
     * labelled {@code first} or {@code second} inside it; then registers one labelled
     * {@code returned} with no transaction open, once both have returned.
     */
    public static String commitTwiceThenAfterCommit(DSLContext dsl, String marker) {
        dsl.transaction(tx -> {
            insert(tx.dsl(), marker);
            afterCommit(tx.dsl(), marker, "first", () -> { });
        });
        dsl.transaction(tx -> {
            insert(tx.dsl(), marker);
            afterCommit(tx.dsl(), marker, "second", () -> { });
        });
        afterCommit(dsl, marker, "returned", () -> { });
        return marker;
    }

    /**
     * Writes a marker row in a transaction of its own, whose action writes a second marker row in a
     * transaction the action opens on the context the service was handed.
     */
    public static String commitThenAnActionCommitsItsOwn(DSLContext dsl, String marker) {
        dsl.transaction(tx -> {
            insert(tx.dsl(), marker);
            afterCommit(tx.dsl(), marker, "own transaction", () -> dsl.transaction(own -> insert(own.dsl(), marker)));
        });
        return marker;
    }

    /** Registers an action on {@code ctx} labelled {@code label}, for the test watching {@code marker}. */
    public static void afterCommit(DSLContext ctx, String marker, String label) {
        afterCommit(ctx, marker, label, () -> { });
    }

    private static void afterCommit(DSLContext ctx, String marker, String label, Runnable then) {
        Watch watch = Objects.requireNonNull(WATCHES.get(marker), () -> "no test watches " + marker);
        watch.afterCommit().afterCommit(ctx, () -> {
            then.run();
            watch.ran().accept(label);
        });
    }

    private static void insert(DSLContext dsl, String marker) {
        dsl.insertInto(DSL.table("mutation_scope_marker"), DSL.field("marker", String.class))
            .values(marker)
            .execute();
    }
}
