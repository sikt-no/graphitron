package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.catalog.GraphPartition;
import org.jooq.DSLContext;

import java.util.Set;

/**
 * H2's per-column statistics, as the operations a fact-store fixture needs: put a store back to
 * knowing nothing, and ask whether one relation has been analysed. Its own type because several
 * callers ask the same questions of the same engine metadata, and a second spelling of
 * "unanalysed" would let one of them pass while another failed.
 *
 * <p>It lives beside {@link ThreadConfinedStore} rather than beside the measurements because the
 * clear is its first caller and the most important one. A borrowed store is truncated of its rows
 * between cases, and selectivity survives a truncate, so a store cold in its rows and warm in its
 * statistics is what a case would otherwise be handed. That is the residue the clear's own leak
 * guard exists to refuse, and it fails the same way: quietly, and only when some other case ran
 * first.
 *
 * <p>{@link #UNANALYSED} is the value H2 assumes for a column it has never looked at, and it is a
 * real stored value rather than an absence: {@code ALTER TABLE ... ALTER COLUMN ... SELECTIVITY 0}
 * is the reset, and H2 stores that as fifty rather than as zero, so the reset states "no statistics"
 * rather than a third state of its own. Verified on 2.4.240: a hundred-row table reports fifty on
 * every column before {@code ANALYZE} and its real distinctness after, one for a single-valued
 * column and a hundred for a unique one.
 *
 * <p><b>The partition columns are never in that state, and both operations here turn on them.</b> A
 * created store declares {@link GraphPartition#DECLARED_SELECTIVITY} on each of
 * {@link GraphPartition#COLUMNS} on every base table carrying it, before any capture and before any {@code ANALYZE}, because a derivation stage
 * planning inside a transaction has no other way to be told what such a column holds. So a
 * partition column reports a stated value on a store that has never been analysed, and it reports
 * it again after the reset below.
 */
public final class StoreStatistics {

    /** What H2 reports for a column no {@code ANALYZE} has looked at, on every base table. */
    public static final int UNANALYSED = 50;

    private StoreStatistics() {}

    /** One bind marker per partition column, for an {@code IN} over {@link GraphPartition#COLUMNS}. */
    private static final String PARTITION_MARKERS =
        String.join(", ", java.util.Collections.nCopies(GraphPartition.COLUMNS.size(), "?"));

    /** The partition columns, then {@code rest}: the bindings of a statement naming them first. */
    private static Object[] partitionedThen(Object... rest) {
        var bindings = new java.util.ArrayList<Object>(GraphPartition.COLUMNS);
        bindings.addAll(java.util.List.of(rest));
        return bindings.toArray();
    }

    /** {@code first}, then the partition columns: the bindings of a statement naming them last. */
    private static Object[] partitionedAfter(Object first) {
        var bindings = new java.util.ArrayList<Object>();
        bindings.add(first);
        bindings.addAll(GraphPartition.COLUMNS);
        return bindings.toArray();
    }

    /**
     * Puts every empty base table's every column back to the state a created store carries, touching
     * only the columns that have left it: {@link #UNANALYSED} everywhere except the partition columns,
     * {@link GraphPartition#COLUMNS}, which go back to {@link GraphPartition#DECLARED_SELECTIVITY}. Views are skipped because a
     * view has no selectivity of its own to state. A table holding rows is left alone: after a clear
     * those are the tables creation seeded, which creation analyses, so analysing their unchanged rows
     * again states the values a created store carries.
     *
     * <p>One catalog read finds the drifted columns and one {@code ALTER} per hit puts each back, so
     * a case whose writes never crossed H2's own analysis threshold, which is nearly every case,
     * pays that read and the base-table list beside it and issues nothing. The end state is exactly
     * what putting every column back to {@link #UNANALYSED} followed by the creation-time
     * declaration over {@link GraphPartition#declared} leave, at a fraction of the
     * statements: walking every column instead cost about three quarters of a second per clear on a
     * schema past two thousand columns, and was most of the store-heavy modules' test time.
     *
     * <p>The restatement is what makes this a cold <em>store</em> rather than a state no store can
     * be in. A bare reset models a store created before the declaration existed: every plan measured
     * against it is a plan no run can get, and a regime built on one would report the declaration's
     * own effect as the baseline.
     *
     * <p>The base tables are read apart from the columns and filtered here rather than joined in
     * the statement, because H2 charges for that join per surviving row: after a capture's
     * {@code ANALYZE} it was nearly the reset's whole cost, ten times what the {@code ALTER}s took.
     */
    public static void reset(DSLContext dsl) {
        restate(dsl, " AND ROW_COUNT_ESTIMATE = 0");
    }

    /**
     * Puts every base table's every column back to the state a created store carries, whether it
     * holds rows or not: the statistics a store filled without an {@code ANALYZE} plans from, which is
     * a cold capture's, with its rows. {@link #reset} keeps a table holding rows as it is, those being
     * the rows creation seeded and analysed; a plan claim about a cold store wants them cold too.
     */
    public static void unanalyse(DSLContext dsl) {
        restate(dsl, "");
    }

    /** {@link #reset} and {@link #unanalyse}, over the base tables {@code tables} narrows to. */
    private static void restate(DSLContext dsl, String tables) {
        Set<String> baseTables = Set.copyOf(dsl.fetch("""
            SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES
            WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE = 'BASE TABLE'""" + tables)
            .getValues(0, String.class));
        dsl.fetch("""
            SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = 'PUBLIC'
              AND SELECTIVITY <> CASE WHEN COLUMN_NAME IN (%s) THEN ? ELSE ? END
            ORDER BY TABLE_NAME, ORDINAL_POSITION
            """.formatted(PARTITION_MARKERS), partitionedThen(GraphPartition.DECLARED_SELECTIVITY, UNANALYSED))
            .stream()
            .filter(row -> baseTables.contains(row.get(0, String.class)))
            .forEach(row -> {
                String column = row.get(1, String.class);
                int selectivity = GraphPartition.COLUMNS.contains(column)
                    ? GraphPartition.DECLARED_SELECTIVITY : 0;
                dsl.execute("ALTER TABLE \"" + row.get(0) + "\" ALTER COLUMN \"" + column
                    + "\" SELECTIVITY " + selectivity);
            });
    }

    /**
     * Whether {@code relation} carries statistics: whether any column of it other than a partition
     * column reports something other than the value H2 assumes for a column it has never analysed.
     *
     * <p>Asked of the whole relation rather than of one chosen column, because which column moves is
     * the relation's business and a test naming one would be pinning its shape. The partition columns
     * are excluded for the opposite reason: they are the columns whose value is stated rather than
     * measured, so they report a non-default value from the instant the schema is created and would
     * make every never-analysed partitioned relation read as analysed. Read through
     * {@link GraphPartition#COLUMNS} rather than spelled here, that being the whole point of the
     * columns having one home.
     *
     * <p>With that exclusion the reading is exact in the direction that matters: an unanalysed
     * relation reports {@link #UNANALYSED} on every remaining column, so a false "analysed" is
     * impossible. The other direction has a theoretical hole, a relation whose every column
     * genuinely analyses to fifty, which would fail loudly rather than pass wrongly.
     */
    public static boolean analysed(DSLContext dsl, String relation) {
        return dsl.fetch("""
            SELECT SELECTIVITY FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = ? AND COLUMN_NAME NOT IN (%s)
            """.formatted(PARTITION_MARKERS), partitionedAfter(relation.toUpperCase()))
            .stream()
            .anyMatch(row -> row.get(0, Integer.class) != UNANALYSED);
    }
}
