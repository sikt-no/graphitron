package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.boot.StatementObserver;
import org.h2.jdbc.JdbcConnection;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Records every distinct statement a store executes during the run, for the census of which views a
 * test reads, and what each statement cost to prepare and to run. Off unless {@value #PROPERTY} names
 * a directory, so an ordinary build pays one property lookup per class and nothing else.
 *
 * <p>Registered and autodetected as {@link StoreCostExtension} is, so it reaches every module that
 * puts this module's test-jar on its test classpath. It installs its listener before the first
 * class's own callbacks, so a store a class opens in its {@code @BeforeAll} is seen; one opened in a
 * static initializer ahead of that is not. The statements are written once as the JVM exits, to
 * {@code statements-<module>-<pid>.tsv} in the directory, one {@code origin count sql} line per
 * distinct statement text and origin, the module being the working directory's name as surefire sets
 * it.
 *
 * <p>The origin is where the statement was issued from: the first frame outside jOOQ, H2 and the
 * JDK, {@code main} where its class was compiled from main source and {@code test} where from test
 * source. A view read only by a test's own statement, a fact document's claim among them, is tested
 * model that no main code reads, which the census reports apart.
 *
 * <p>Beside it, {@code prepares-<module>-<pid>.tsv} holds what each text and origin cost, one
 * {@code origin executions prepares prepare_ms cold_prepares cold_prepare_ms execute_ms sql} line
 * each. Preparing is where H2 parses and plans a statement, timed from jOOQ's prepare start to its
 * end; running is timed from execute start to the statement's end, its fetch included. A prepare is
 * cold when it is the first of its text in its H2 session, which has to plan it; a later one is a
 * hit in the session's statement cache, or a re-plan after the text was evicted from it, and the
 * difference between {@code prepare_ms} and {@code cold_prepare_ms} is what those cost. Planning H2
 * does while it runs a statement, for a view under the index conditions of a join, counts as running.
 */
public final class StatementCensusExtension implements BeforeAllCallback {

    /** The system property naming the directory the statements are written to. */
    public static final String PROPERTY = "graphitron.statementCensus";

    private static final AtomicBoolean INSTALLED = new AtomicBoolean();

    private static final Map<String, LongAdder> STATEMENTS = new ConcurrentHashMap<>();

    /** What one statement text from one origin cost, keyed as {@link #STATEMENTS} is. */
    private static final Map<String, Cost> COSTS = new ConcurrentHashMap<>();

    /**
     * The statements each H2 session has prepared, by their cost record, so a session's first prepare
     * of a text counts as cold. Weak on the session, so a closed one's set goes with it.
     */
    private static final Map<Object, Set<Cost>> PREPARED = Collections.synchronizedMap(new WeakHashMap<>());

    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** Whether a class was compiled from test source: its classes directory or jar is a test one. */
    private static final ClassValue<Boolean> FROM_TEST = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            var source = type.getProtectionDomain().getCodeSource();
            var location = source == null || source.getLocation() == null ? "" : source.getLocation().getPath();
            return location.contains("test-classes") || location.endsWith("-tests.jar");
        }
    };

    /** Each distinct statement text from each place: how often it ran and the most rows it touched. */
    private static final Map<String, Trace> TRACES = new ConcurrentHashMap<>();

    private static final class Trace {
        final LongAdder executions = new LongAdder();
        final java.util.concurrent.atomic.AtomicInteger rows = new java.util.concurrent.atomic.AtomicInteger();
    }

    private static final class Cost {
        final LongAdder executions = new LongAdder();
        final LongAdder prepares = new LongAdder();
        final LongAdder prepareNanos = new LongAdder();
        final LongAdder coldPrepares = new LongAdder();
        final LongAdder coldPrepareNanos = new LongAdder();
        final LongAdder executeNanos = new LongAdder();
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        String directory = System.getProperty(PROPERTY);
        if (directory == null || directory.isBlank() || !INSTALLED.compareAndSet(false, true)) {
            return;
        }
        StatementObserver.install(new Recorder());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> write(Path.of(directory))));
    }

    private static final class Recorder implements ExecuteListener {

        private static final long serialVersionUID = 1L;

        private static final String PREPARING = StatementCensusExtension.class.getName() + ".preparing";
        private static final String EXECUTING = StatementCensusExtension.class.getName() + ".executing";
        private static final String TRACED = StatementCensusExtension.class.getName() + ".traced";
        private static final String COST = StatementCensusExtension.class.getName() + ".cost";

        @Override
        public void prepareStart(ExecuteContext ctx) {
            ctx.data(PREPARING, System.nanoTime());
        }

        @Override
        public void prepareEnd(ExecuteContext ctx) {
            if (!(ctx.data(PREPARING) instanceof Long started) || ctx.sql() == null) {
                return;
            }
            long spent = System.nanoTime() - started;
            var cost = cost(origin(), ctx.sql());
            cost.prepares.increment();
            cost.prepareNanos.add(spent);
            Object session = session(ctx);
            if (session != null
                && PREPARED.computeIfAbsent(session,
                        s -> Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>())))
                    .add(cost)) {
                cost.coldPrepares.increment();
                cost.coldPrepareNanos.add(spent);
            }
        }

        @Override
        public void executeStart(ExecuteContext ctx) {
            String origin = origin();
            String text = ctx.sql() != null ? ctx.sql() : ctx.batchSQL().length > 0 ? ctx.batchSQL()[0] : null;
            if (text != null) {
                var trace = TRACES.computeIfAbsent(origin + "\t" + site() + "\t"
                    + text.replaceAll("--[^\n]*", " ").replaceAll("\\s+", " "), s -> new Trace());
                trace.executions.increment();
                if (origin.equals("main") && ctx.query() != null && text.indexOf('?') >= 0) {
                    RuleArms.ask(ctx.connection(), text, ctx.query().getBindValues());
                }
                ctx.data(TRACED, trace);
            }
            if (ctx.batchSQL().length > 1) {
                for (String sql : ctx.batchSQL()) {
                    record(origin, sql);
                }
            } else {
                record(origin, ctx.sql());
            }
            if (ctx.sql() != null) {
                var cost = cost(origin, ctx.sql());
                cost.executions.increment();
                ctx.data(COST, cost);
                ctx.data(EXECUTING, System.nanoTime());
            }
        }

        @Override
        public void resultEnd(ExecuteContext ctx) {
            if (ctx.data(TRACED) instanceof Trace trace && ctx.result() != null) {
                trace.rows.accumulateAndGet(ctx.result().size(), Math::max);
            }
        }

        @Override
        public void end(ExecuteContext ctx) {
            if (ctx.data(TRACED) instanceof Trace trace) {
                trace.rows.accumulateAndGet(ctx.rows(), Math::max);
                for (int rows : ctx.batchRows()) {
                    trace.rows.accumulateAndGet(rows, Math::max);
                }
            }
            if (ctx.data(COST) instanceof Cost cost && ctx.data(EXECUTING) instanceof Long started) {
                cost.executeNanos.add(System.nanoTime() - started);
            }
        }

        /** The statement's place: the first two frames outside the libraries and the rule writer. */
        private static String site() {
            return WALKER.walk(frames -> frames
                .filter(frame -> !library(frame.getClassName())
                    && !frame.getClassName().startsWith("no.sikt.graphitron.model.rules.RuleText"))
                .limit(2)
                .map(frame -> frame.getClassName() + "#" + frame.getMethodName() + ":" + frame.getLineNumber())
                .collect(java.util.stream.Collectors.joining(" ")));
        }

        private static String origin() {
            return WALKER.walk(frames -> frames
                .map(StackWalker.StackFrame::getDeclaringClass)
                .filter(type -> !library(type.getName()))
                .findFirst()
                .map(type -> FROM_TEST.get(type) ? "test" : "main")
                .orElse("main"));
        }

        private static boolean library(String name) {
            return name.startsWith("org.jooq.") || name.startsWith("org.h2.") || name.startsWith("java.")
                || name.startsWith("jdk.") || name.startsWith("sun.")
                || name.startsWith(StatementCensusExtension.class.getName());
        }

        private static void record(String origin, String sql) {
            if (sql != null) {
                STATEMENTS.computeIfAbsent(origin + "\t" + sql.replaceAll("\\s+", " "), s -> new LongAdder())
                    .increment();
            }
        }

        private static Cost cost(String origin, String sql) {
            return COSTS.computeIfAbsent(origin + "\t" + sql.replaceAll("\\s+", " "), s -> new Cost());
        }

        /** The H2 session behind the statement's connection, or null where it cannot be had. */
        private static Object session(ExecuteContext ctx) {
            try {
                var connection = ctx.connection();
                return connection == null ? null : connection.unwrap(JdbcConnection.class).getSession();
            } catch (SQLException | RuntimeException e) {
                return null;
            }
        }
    }

    private static void write(Path directory) {
        var lines = new StringBuilder();
        STATEMENTS.forEach((key, count) -> {
            int tab = key.indexOf('\t');
            lines.append(key, 0, tab).append('\t').append(count.sum()).append(key, tab, key.length()).append('\n');
        });
        var costs = new StringBuilder();
        COSTS.forEach((key, cost) -> {
            int tab = key.indexOf('\t');
            costs.append(key, 0, tab)
                .append('\t').append(cost.executions.sum())
                .append('\t').append(cost.prepares.sum())
                .append('\t').append(cost.prepareNanos.sum() / 1_000_000)
                .append('\t').append(cost.coldPrepares.sum())
                .append('\t').append(cost.coldPrepareNanos.sum() / 1_000_000)
                .append('\t').append(cost.executeNanos.sum() / 1_000_000)
                .append(key, tab, key.length()).append('\n');
        });
        var traces = new StringBuilder();
        TRACES.forEach((key, trace) -> traces.append(trace.executions.sum()).append('\t').append(trace.rows.get())
            .append('\t').append(key).append('\n'));
        String module = Path.of(System.getProperty("user.dir")).getFileName().toString();
        String suffix = module + "-" + ProcessHandle.current().pid() + ".tsv";
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("traces-" + suffix), traces, StandardCharsets.UTF_8);
            Files.writeString(directory.resolve("arms-" + suffix), RuleArms.report(), StandardCharsets.UTF_8);
            Files.writeString(directory.resolve("statements-" + suffix), lines, StandardCharsets.UTF_8);
            Files.writeString(directory.resolve("prepares-" + suffix), costs, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
