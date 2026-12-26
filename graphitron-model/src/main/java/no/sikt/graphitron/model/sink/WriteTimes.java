package no.sikt.graphitron.model.sink;

import no.sikt.graphitron.model.rules.RuleText;

import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_READ;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE_STAGE;
import static org.jooq.impl.DSL.noCondition;

/**
 * How long a capture spends on each statement it runs, recorded in {@code store_graph_write} for the
 * tables it writes and {@code store_graph_read} for the relations it reads.
 *
 * <p>A listener on the writing connection: every insert, merge, update and delete a capture runs is
 * added to the table it names, and every query to the first relation it reads from, under the
 * gatherer {@link Progress} last started, so no stage times itself and a statement outside any stage
 * class is timed all the same. A stage that writes from its rule evaluates the rule inside its write;
 * one that fetches its rule into Java and inserts the rows evaluates it inside the read, which is why
 * reads are timed too, through their fetch. A read under a millisecond in a capture is not recorded:
 * the many small lookups would multiply the rows and say nothing.
 *
 * <p>Preparing a statement, where H2 parses and plans it, is timed apart from running it: a rule
 * with many arms can cost more to plan than to evaluate, and the cache of a capture's session holds
 * few statements, so a statement run once per depth is planned every time.
 *
 * <p>Counted only between the capture's own start and finish, held in memory meanwhile and written
 * once the capture finishes under the instant it began, so a capture that stops partway writes
 * nothing. A finished capture replaces the graph's rows whole: they are a record of the graph's
 * latest reading, not a history, so a graph recaptured round after round holds one capture's rows.
 * The progress rows and these relations' own are not counted.
 */
public final class WriteTimes implements ExecuteListener {

    private static final long serialVersionUID = 1L;

    private static final Pattern WRITE = Pattern.compile(
        "^\\s*(?:insert\\s+into|merge\\s+into|update|delete\\s+from)\\s+(?:\"?PUBLIC\"?\\s*\\.\\s*)?\"?(\\w+)\"?",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern READ = Pattern.compile(
        "(?s)^\\s*(?:select|with)\\b.*?\\bfrom\\s+(?:\"?PUBLIC\"?\\s*\\.\\s*)?\"?(\\w+)\"?",
        Pattern.CASE_INSENSITIVE);
    private static final Set<String> UNCOUNTED = Set.of("STORE_GRAPH_PROGRESS",
        "STORE_GRAPH_CAPTURE_FAILURE", "STORE_GRAPH_WRITE", "STORE_GRAPH_WRITE_STAGE", "STORE_GRAPH_READ");
    private static final String STARTED = WriteTimes.class.getName() + ".started";
    private static final String PREPARING = WriteTimes.class.getName() + ".preparing";
    private static final String PREPARED = WriteTimes.class.getName() + ".prepared";

    public record Traced(String gatherer, String stage, String sql, long rows, long nanos, long prepare) {}
    public static volatile List<Traced> TRACE;

    private record Key(String gatherer, String table) {}

    private record StageKey(String gatherer, String table, String stage) {}

    private static final class Total {
        int statements;
        long rows;
        long nanos;
        long prepareNanos;
    }

    private final transient Map<Key, Total> totals = new LinkedHashMap<>();
    private final transient Map<Key, Total> reads = new LinkedHashMap<>();
    private final transient Map<StageKey, Total> stageTotals = new LinkedHashMap<>();

    /** The tables a statement changed a row of since the capture last analysed them. */
    private final transient java.util.Set<String> changed = new java.util.LinkedHashSet<>();
    /** Whether a relation, or a stage table of this session, holds a row of the graph being read. */
    private final transient Map<String, Boolean> held = new java.util.HashMap<>();
    public static volatile int PROBES, SKIPS;

    /** Whether {@code relation} may hold a row {@code graphName}'s rules read: true where this cannot say. */
    public static boolean held(DSLContext dsl, String graphName, String relation) {
        var times = of(dsl);
        if (times == null) return true;
        synchronized (times) {
            if (!graphName.equals(times.graph)) return true;
            var known = times.held.get(relation);
            if (known != null) return known;
        }
        if (relation.startsWith(RuleText.STAGE_PREFIX)) return true;
        var table = no.sikt.graphitron.model.Public.PUBLIC.getTable(relation);
        if (table == null || table.getTableType() != org.jooq.TableOptions.TableType.TABLE) return true;
        PROBES++;
        var g = table.field("GRAPH_NAME", String.class);
        boolean holds = dsl.selectOne().from(table).where(g == null ? noCondition() : g.eq(graphName)).limit(1).fetchOne() != null;
        synchronized (times) { times.held.put(relation, holds); }
        return holds;
    }

    private String graph;
    private LocalDateTime capturedAt;
    private String gatherer = Progress.CAPTURE;
    private String stage;

    /** Whether a statement wrote the relation it names or read from it. */
    public enum Kind { WRITE, READ }

    /**
     * What one capture of a graph spent on one relation: written or read, by which gatherer, in how
     * many statements, over how many rows, how long running them took and how long preparing them.
     */
    public record Statement(String graph, Kind kind, String relation, String gatherer, int statements,
                            long rows, long millis, long prepareMillis) {}

    /**
     * The {@code limit} relations {@code graphName}'s latest finished capture spent longest on,
     * preparing and running statements that wrote or read them, or, where {@code graphName} is null,
     * the slowest across every graph's latest capture.
     */
    public static List<Statement> slowest(DSLContext dsl, String graphName, int limit) {
        var w = STORE_GRAPH_WRITE;
        var statements = new ArrayList<Statement>(dsl
            .select(w.GRAPH_NAME, w.TABLE_NAME, w.GATHERER_NAME, w.STATEMENTS, w.ROWS_WRITTEN,
                w.TIME_SPENT_MS, w.PREPARE_MS)
            .from(w)
            .where(graphName == null ? noCondition() : w.GRAPH_NAME.eq(graphName))
            .fetch(row -> new Statement(row.value1(), Kind.WRITE, row.value2(), row.value3(),
                row.value4(), row.value5(), row.value6(), row.value7())));
        var r = STORE_GRAPH_READ;
        statements.addAll(dsl
            .select(r.GRAPH_NAME, r.RELATION_NAME, r.GATHERER_NAME, r.STATEMENTS, r.ROWS_READ,
                r.TIME_SPENT_MS, r.PREPARE_MS)
            .from(r)
            .where(graphName == null ? noCondition() : r.GRAPH_NAME.eq(graphName))
            .fetch(row -> new Statement(row.value1(), Kind.READ, row.value2(), row.value3(),
                row.value4(), row.value5(), row.value6(), row.value7())));
        statements.sort(Comparator.comparingLong((Statement s) -> s.millis() + s.prepareMillis()).reversed()
            .thenComparing(Statement::graph).thenComparing(Statement::relation)
            .thenComparing(Statement::kind));
        return statements.subList(0, Math.min(limit, statements.size()));
    }

    /** The listener {@code dsl} writes through, or null where its store was built without one. */
    static WriteTimes of(DSLContext dsl) {
        for (var provider : dsl.configuration().executeListenerProviders()) {
            if (provider.provide() instanceof WriteTimes times) {
                return times;
            }
        }
        return null;
    }

    /**
     * A capture of {@code graphName} begins at {@code startedAt}: what an earlier one counted and did
     * not write goes.
     */
    synchronized void begin(String graphName, LocalDateTime startedAt) {
        totals.clear();
        reads.clear();
        stageTotals.clear();
        changed.clear();
        held.clear();
        graph = graphName;
        capturedAt = startedAt;
        gatherer = Progress.CAPTURE;
        stage = null;
    }

    /** {@code name} is the gatherer now writing; {@link Progress#CAPTURE} between gatherers. */
    synchronized void gatherer(String name) {
        gatherer = name;
        stage = null;
    }

    /**
     * {@code stage}, a {@code meta_stage} key, is the stage of the running gatherer now writing, or
     * null between stages; what it writes is also counted under it in
     * {@code store_graph_write_stage}. Nothing where {@code dsl}'s store was built without the
     * listener.
     */
    public static void stage(DSLContext dsl, String stage) {
        var times = of(dsl);
        if (times != null) {
            times.stage(stage);
        }
    }

    private synchronized void stage(String name) {
        stage = name;
    }

    /**
     * The tables a statement of the running capture changed a row of since the last call, which
     * empties the set: what the capture's next {@code ANALYZE} has to restate, every other table's
     * statistics describing rows it did not touch. Empty where {@code dsl}'s store was built without
     * the listener, which cannot say what changed.
     */
    public static java.util.Optional<java.util.Set<String>> takeChanged(DSLContext dsl) {
        var times = of(dsl);
        if (times == null) {
            return java.util.Optional.empty();
        }
        synchronized (times) {
            var tables = java.util.Set.copyOf(times.changed);
            times.changed.clear();
            return java.util.Optional.of(tables);
        }
    }

    /**
     * The capture finished: its totals replace the graph's, written under the instant it began, in
     * one transaction so a reader sees the earlier capture's rows or this one's.
     */
    void finish(DSLContext dsl) {
        String graphName;
        LocalDateTime at;
        Map<Key, Total> written;
        Map<Key, Total> read;
        Map<StageKey, Total> staged;
        synchronized (this) {
            graphName = graph;
            at = capturedAt;
            graph = null;
            written = new LinkedHashMap<>(totals);
            read = new LinkedHashMap<>(reads);
            staged = new LinkedHashMap<>(stageTotals);
            totals.clear();
            reads.clear();
            stageTotals.clear();
        }
        if (graphName == null) {
            return;
        }
        dsl.transaction(tx -> write(tx.dsl(), graphName, at, written, read, staged));
    }

    private static void write(DSLContext dsl, String graphName, LocalDateTime at, Map<Key, Total> written,
                              Map<Key, Total> read, Map<StageKey, Total> staged) {
        // The stage rows go with their write rows by cascade.
        dsl.deleteFrom(STORE_GRAPH_WRITE).where(STORE_GRAPH_WRITE.GRAPH_NAME.eq(graphName)).execute();
        dsl.deleteFrom(STORE_GRAPH_READ).where(STORE_GRAPH_READ.GRAPH_NAME.eq(graphName)).execute();
        if (!written.isEmpty()) {
            var t = STORE_GRAPH_WRITE;
            var insert = dsl.insertInto(t, t.GRAPH_NAME, t.CAPTURED_AT, t.GATHERER_NAME, t.TABLE_NAME,
                t.STATEMENTS, t.ROWS_WRITTEN, t.TIME_SPENT_MS, t.PREPARE_MS);
            written.forEach((key, total) -> insert.values(graphName, at, key.gatherer(), key.table(),
                total.statements, total.rows, total.nanos / 1_000_000, total.prepareNanos / 1_000_000));
            insert.execute();
        }
        if (!staged.isEmpty()) {
            var t = STORE_GRAPH_WRITE_STAGE;
            var insert = dsl.insertInto(t, t.GRAPH_NAME, t.CAPTURED_AT, t.GATHERER_NAME, t.TABLE_NAME,
                t.STAGE_NAME, t.STATEMENTS, t.ROWS_WRITTEN, t.TIME_SPENT_MS, t.PREPARE_MS);
            staged.forEach((key, total) -> insert.values(graphName, at, key.gatherer(), key.table(),
                key.stage(), total.statements, total.rows, total.nanos / 1_000_000,
                total.prepareNanos / 1_000_000));
            insert.execute();
        }
        // The floor on what is written, each figure in whole milliseconds.
        read.values().removeIf(total -> total.nanos / 1_000_000 + total.prepareNanos / 1_000_000 < 1);
        if (!read.isEmpty()) {
            var t = STORE_GRAPH_READ;
            var insert = dsl.insertInto(t, t.GRAPH_NAME, t.CAPTURED_AT, t.GATHERER_NAME,
                t.RELATION_NAME, t.STATEMENTS, t.ROWS_READ, t.TIME_SPENT_MS, t.PREPARE_MS);
            read.forEach((key, total) -> insert.values(graphName, at, key.gatherer(), key.table(),
                total.statements, total.rows, total.nanos / 1_000_000, total.prepareNanos / 1_000_000));
            insert.execute();
        }
    }

    @Override
    public synchronized void prepareStart(ExecuteContext ctx) {
        if (graph != null) {
            ctx.data(PREPARING, System.nanoTime());
        }
    }

    @Override
    public void prepareEnd(ExecuteContext ctx) {
        if (ctx.data(PREPARING) instanceof Long preparing) {
            ctx.data(PREPARED, System.nanoTime() - preparing);
        }
    }

    @Override
    public synchronized void executeStart(ExecuteContext ctx) {
        if (graph != null) {
            ctx.data(STARTED, System.nanoTime());
        }
    }

    /** After any fetch, so a read's time is the time its rows took to produce as well. */
    @Override
    public void end(ExecuteContext ctx) {
        if (!(ctx.data(STARTED) instanceof Long started)) {
            return;
        }
        long nanos = System.nanoTime() - started;
        long prepareNanos = ctx.data(PREPARED) instanceof Long prepared ? prepared : 0;
        String[] batch = ctx.batchSQL();
        String sql = ctx.sql() != null ? ctx.sql() : batch.length > 0 ? batch[0] : null;
        if (sql == null) {
            return;
        }
        if (TRACE != null) {
            long n = ctx.batchRows().length > 0 ? java.util.Arrays.stream(ctx.batchRows()).asLongStream().filter(v -> v > 0).sum()
                : ctx.result() != null ? ctx.result().size() : Math.max(ctx.rows(), 0);
            TRACE.add(new Traced(gatherer, stage, sql, n, nanos, prepareNanos));
        }
        var write = WRITE.matcher(sql);
        boolean writes = write.find();
        var read = writes ? null : READ.matcher(sql);
        if (!writes && !read.find()) {
            return;
        }
        String relation = (writes ? write.group(1) : read.group(1)).toUpperCase();
        if (writes) {
            long n = ctx.batchRows().length > 0 ? java.util.Arrays.stream(ctx.batchRows()).asLongStream().filter(v -> v != 0).count() : ctx.rows();
            boolean deletes = sql.stripLeading().regionMatches(true, 0, "delete", 0, 6);
            synchronized (this) {
                if (deletes) {
                    if (relation.startsWith(RuleText.STAGE_PREFIX) && !sql.toLowerCase(java.util.Locale.ROOT).contains(" where ")) held.put(relation, false);
                } else if (n != 0) held.put(relation, true);
            }
        }
        if (UNCOUNTED.contains(relation)) {
            return;
        }
        // A stage table's statement is its relation's write, the rule evaluated inside it: its time
        // counts there, and no row of it, the stage table being no relation of the store.
        boolean staging = relation.startsWith(RuleText.STAGE_PREFIX);
        if (staging) {
            relation = relation.substring(RuleText.STAGE_PREFIX.length());
            // A source's stage is its supertype's write, as RuleText.source names it.
            int source = relation.indexOf(RuleText.SOURCE_SEPARATOR);
            if (source > 0) {
                relation = relation.substring(0, source);
            }
        }
        long rows = 0;
        if (staging) {
            rows = 0;
        } else if (!writes) {
            rows = ctx.result() == null ? 0 : ctx.result().size();
        } else if (ctx.batchRows().length > 0) {
            for (int n : ctx.batchRows()) {
                rows += Math.max(n, 0);
            }
        } else {
            rows = Math.max(ctx.rows(), 0);
        }
        synchronized (this) {
            if (graph == null) {
                return;
            }
            var total = (writes ? totals : reads).computeIfAbsent(new Key(gatherer, relation),
                k -> new Total());
            total.statements++;
            total.rows += rows;
            total.nanos += nanos;
            total.prepareNanos += prepareNanos;
            if (writes && rows > 0) {
                changed.add(relation);
            }
            if (writes && stage != null) {
                var staged = stageTotals.computeIfAbsent(new StageKey(gatherer, relation, stage),
                    k -> new Total());
                staged.statements++;
                staged.rows += rows;
                staged.nanos += nanos;
                staged.prepareNanos += prepareNanos;
            }
        }
    }
}
