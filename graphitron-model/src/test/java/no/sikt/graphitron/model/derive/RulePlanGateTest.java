package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.derive.GraphScans.Scan;
import no.sikt.graphitron.model.derive.RulePlans.PartitionRead;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.model.test.ScaledSchemaFixture;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every rule a stage stores looks a row up through an index, so its cost follows its answer rather
 * than its input; and no statement a capture runs reads another graph's rows.
 *
 * <p>Each capture-time regression on sis has been one lookup reading a whole partition per row of
 * what drives it, which a small fixture hides and a large schema turns into minutes. The plan says
 * so before any row exists: {@link RulePlans} reads every rule's plan as its stage reads it and
 * names those lookups. A partition read on a table that holds a handful of rows per graph costs
 * nothing and is exempt by name; one known when this gate landed is listed with where it sits, and
 * the list only shrinks.
 *
 * <p>A capture reading another graph's rows of a graph-keyed table costs more with every graph the
 * store holds, which in a long-lived store is every module a developer has built. The store this
 * class reads holds a second graph of the same schema, captured after the first, and every statement
 * that capture ran, and a second reading of it with one unit fewer ran, is planned as it ran, one
 * plan per statement shape, and read by {@link GraphScans}. Two graphs are enough: a store of few
 * graphs makes the graph name the least selective column the planner knows, so it takes any other
 * index it can, which is the read this names.
 *
 * <p>Over a capture of {@link ScaledSchemaFixture} rather than a hand-seeded store, because H2 plans
 * from the row counts it sees and a store of a dozen rows plans differently from sis; at this size
 * its plans match a sis capture's.
 */
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class RulePlanGateTest {

    /** The units each graph's schema repeats. */
    private static final int UNITS = 20;

    /** The second graph, whose captures' statements are planned. */
    private static final String OTHER = "other";

    /**
     * The store every case reads, holding {@link CapturedStore#GRAPH} and {@link #OTHER}; the case
     * that drops indexes runs last and drops them here, the store being this class's alone and read
     * by no case after it.
     */
    private static AutoCloseable store;

    /** The store's connection, which every case reads. */
    private static DSLContext dsl;

    /** Each statement text {@link #OTHER}'s captures ran, with the binds it first ran with, in the order each first ran. */
    private static final Map<String, List<Object>> STATEMENTS = Collections.synchronizedMap(new LinkedHashMap<>());

    @BeforeAll
    static void capture(@TempDir Path directory) {
        var opened = FactStores.inMemory();
        store = opened;
        dsl = opened.dsl();
        capture(dsl, directory, CapturedStore.GRAPH, UNITS);
        var recording = recording(dsl);
        capture(recording, directory, OTHER, UNITS);
        capture(recording, directory, OTHER, UNITS - 1);
        plan();
    }

    @AfterAll
    static void release() {
        STATEMENTS.clear();
        PLANS.clear();
        try {
            store.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Tables a partition read is free on, each with why. */
    private static final Map<String, String> SMALL = Map.of(
        "STORE_GRAPH_SOURCE", "one row per source a graph claims, tens on sis",
        "GRAPHQL_ROOT_OPERATION", "at most one row per root operation, three a graph",
        "FEDERATION_WRITTEN_VERSION", "one row per federation library",
        "GRAPHITRON_FEDERATION_LINK_IMPORT", "the names one link imports, a handful",
        "STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY", "one row per entry of the configured common and begin payloads, a handful",
        "GRAPHITRON_VOUCHER_VOUCHED_FOR", "one row per field an @issue or @accept vouches for, a handful a graph",
        "STORE_GRAPH_LINT_EXCLUDED_TYPE", "one row per excludedTypes glob a graph configures, a handful a graph");

    /**
     * Partition reads that are the rule's answer rather than a lookup, keyed as the known list is,
     * each with why: every row of the partition read is a row out, so the cost follows the answer.
     */
    private static final Map<String, String> ENUMERATED = Map.of(
        "CODE_CLASSPATH_CLASS_RULE CODE_CLASS",
        "every class of each of the classpath's entries is a candidate for the name it declares, and all"
            + " but the shadowed copies are rows of the answer",
        "GRAPHITRON_CALL_PARAMETER_TABLE_RULE SQL_TABLE",
        "every table of each of the graph's catalogs is a candidate for a named method's parameters"
            + " declared as its class, and a parameter declared as one of jOOQ's table types fits each of them",
        "GRAPHITRON_RECORD_CLASS_RULE SQL_TABLE",
        "every table of each of the graph's catalogs names its record class, and each the classpath does not"
            + " state to be a record is a row of the answer",
        "GRAPHITRON_SCALAR_ENUM_LITERAL_RULE SQL_ENUM_BINDING",
        "every enum class jOOQ generated for a database type in each of the graph's catalogs is read as its"
            + " literal by each text scalar, so each such class is a row of the answer once per String and ID");

    /** Partition reads on trunk when this gate landed, each to be indexed or exempted. */
    private static final Set<String> KNOWN = Set.of();

    /**
     * The reads a capture makes across graphs by what it means, as {@code TABLE in TARGET}, the table
     * read and the relation the statement writes, with why it reads every graph. Each is still
     * planned, and a listed read no statement makes any longer fails the gate, as an unlisted one does.
     */
    private static final Map<String, String> ACROSS_GRAPHS = Map.of(
        "CODE_GRAPH_CLASSPATH in SELECT",
        "the graph-classes stage deletes the ordered classpaths no graph names, which is a question"
            + " about every graph's classpath by what it means; one row per graph, read by its index on"
            + " the classpath");

    @Test
    @DisplayName("no rule reads a partition per row outside the small tables and the known list")
    void everyRuleProbesAnIndexWhereItLooksARowUp() {
        assertThat(unexplained())
            .as("a lookup reading a whole partition per row: index the columns it looks up by")
            .isEmpty();
    }

    @Test
    @DisplayName("every known read still reads a partition, so the list only shrinks")
    void theKnownListHoldsNothingFixed() {
        assertThat(KNOWN)
            .as("a known read that no longer reads a partition: take it off the list")
            .isSubsetOf(keys(reads(PLANS)));
    }

    @Test
    @DisplayName("no statement a capture runs reads another graph's rows of a graph-keyed table")
    void noCaptureStatementReadsAnotherGraphsRows() {
        var graphKeyed = GraphScans.graphKeyed();
        var statements = new LinkedHashMap<>(STATEMENTS);
        var findings = new TreeMap<String, String>();
        var unplannable = new TreeMap<String, String>();
        int[] counts = new int[4]; // planned, lifted, bare, unplannable
        var planned = new HashSet<String>();
        dsl.connection(conn -> {
            boolean auto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                new TreeMap<>(statements).forEach((sql, binds) -> {
                    if (!GraphScans.readsRows(sql) || !planned.add(GraphScans.shape(sql))) {
                        return;
                    }
                    GraphScans.staged(conn, sql, statements, unplannable);
                    for (var scan : GraphScans.read(GraphScans.plan(conn, sql, binds, counts, unplannable), graphKeyed)) {
                        if (!scan.filtered()) {
                            findings.merge(scan.table() + " in " + GraphScans.target(sql),
                                (scan.acrossGraphs() ? "index " : "scan ") + scan.alias() + " "
                                    + scan.access().replaceAll("\\s+", " ") + " :: " + GraphScans.brief(sql),
                                (a, b) -> a + "\n      " + b);
                        }
                    }
                });
            } finally {
                conn.rollback();
                conn.setAutoCommit(auto);
            }
        });

        assertThat(counts[0]).as("the capture's statements reached the check at all").isPositive();
        var unlisted = new TreeMap<>(findings);
        unlisted.keySet().removeAll(ACROSS_GRAPHS.keySet());
        assertThat(unlisted)
            .as("reads of a graph-keyed table confined to no one graph: full scans no condition in"
                + " their block and arm narrows to a bound graph, and index reads whose condition names"
                + " no graph; carry the graph into the statement, or into the index, or list a read"
                + " across graphs by meaning in ACROSS_GRAPHS with its reason")
            .isEmpty();
        assertThat(ACROSS_GRAPHS.keySet())
            .as("reads listed as across graphs that no statement makes any longer")
            .isSubsetOf(findings.keySet());
        assertThat(unplannable).as("statements neither executed, lifted nor explained, with why").isEmpty();
    }

    @Test
    @DisplayName("an unfiltered read of a graph-keyed table is a finding, and the same read filtered is not")
    void theReadingTellsAFilteredScanFromAnUnfilteredOne() {
        var graphKeyed = GraphScans.graphKeyed();
        String unfiltered = "SELECT * FROM graphitron_field";
        // The hint keeps the index out of the plan, so the read is a full scan the condition narrows.
        String filtered = "SELECT * FROM graphitron_field f USE INDEX () WHERE f.graph_name = ?";
        String other = "SELECT * FROM graphitron_field f USE INDEX () WHERE f.graph_name <> ?";
        // A disjunction over two columns walks the primary key whole rather than scanning the table.
        String walked = "SELECT * FROM graphitron_field f WHERE f.graph_name = ? OR f.field_name = ?";
        // A join equality on the graph narrows nothing unless one side is bound to a graph.
        String joined = "SELECT * FROM graphitron_field f USE INDEX ()"
            + " JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.type_name";
        String joinedToBound = joined + " WHERE t.graph_name = ?";
        // The claim's foreign key to its precedence row is an index led by the rule, not the graph.
        String acrossGraphs = "SELECT * FROM graphitron_occurrence_source_claim c WHERE c.rule = ?";
        var readings = new ArrayList<List<Scan>>();
        var unplannable = new TreeMap<String, String>();
        dsl.connection(conn -> {
            conn.setAutoCommit(false);
            try {
                readings.add(GraphScans.read(GraphScans.plan(conn, unfiltered, List.of(), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, filtered, List.of("g"), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, other, List.of("g"), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, walked, List.of("g", "f"), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, joined, List.of(), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, joinedToBound, List.of("g"), new int[4], unplannable), graphKeyed));
                readings.add(GraphScans.read(GraphScans.plan(conn, acrossGraphs, List.of("r"), new int[4], unplannable), graphKeyed));
            } finally {
                conn.rollback();
                conn.setAutoCommit(true);
            }
        });
        assertThat(unplannable).as("the controls planned").isEmpty();
        assertThat(readings.get(0)).as("an unfiltered read")
            .singleElement().isEqualTo(new Scan("GRAPHITRON_FIELD", "GRAPHITRON_FIELD", false, false));
        assertThat(readings.get(1)).as("the same read narrowed to one graph")
            .singleElement().isEqualTo(new Scan("GRAPHITRON_FIELD", "F", true, false));
        assertThat(readings.get(2)).as("and narrowed to every graph but one")
            .singleElement().isEqualTo(new Scan("GRAPHITRON_FIELD", "F", false, false));
        assertThat(readings.get(3)).as("an index walked whole is a full scan too")
            .singleElement().extracting(Scan::table).isEqualTo("GRAPHITRON_FIELD");
        assertThat(readings.get(4)).as("a scan joined on the graph to a table bound to none")
            .filteredOn(scan -> scan.alias().equals("F"))
            .singleElement().extracting(Scan::filtered).isEqualTo(false);
        assertThat(readings.get(5)).as("the same scan joined to a table bound to one graph")
            .filteredOn(scan -> scan.alias().equals("F"))
            .singleElement().extracting(Scan::filtered).isEqualTo(true);
        assertThat(readings.get(6)).as("an index read whose condition names no graph")
            .singleElement().isEqualTo(new Scan("GRAPHITRON_OCCURRENCE_SOURCE_CLAIM", "C", false, true));
    }

    /**
     * A cold store plans a classpath's rows as an analysed one does. An ordered classpath is a
     * partition as a graph is, every graph's classes in a store being one classpath's or a few, and
     * a never-analysed {@code classpath_id} prices as nearly unique: a rule then drives its block from
     * every class of the classpath, or seeks them per row, where the analysed plan seeks a graph's
     * handful by key, which was most of what a cold capture spent past a warm one. The declaration
     * {@link no.sikt.graphitron.model.catalog.GraphPartition#CLASSPATH_COLUMN} is what holds it off;
     * this replans every rule reading a classpath-keyed relation on a created store's statistics,
     * its rows kept, and names a read of a classpath partition the analysed plan does not make. Runs
     * after the cases that read {@link #PLANS} and analyses the store again before the one that
     * drops an index, which replans.
     */
    @Test
    @org.junit.jupiter.api.Order(Integer.MAX_VALUE - 1)
    @DisplayName("a cold store reads no classpath partition the analysed store does not")
    void aColdStorePlansTheClasspathAsAnAnalysedOneDoes() {
        String column = no.sikt.graphitron.model.catalog.GraphPartition.CLASSPATH_COLUMN;
        // Read off the catalog rather than the declaration, which is what this case checks.
        var classpathKeyed = Set.copyOf(dsl.fetch("""
            SELECT C.TABLE_NAME FROM INFORMATION_SCHEMA.COLUMNS C
            JOIN INFORMATION_SCHEMA.TABLES T ON T.TABLE_SCHEMA = C.TABLE_SCHEMA AND T.TABLE_NAME = C.TABLE_NAME
            WHERE C.TABLE_SCHEMA = 'PUBLIC' AND C.COLUMN_NAME = ? AND T.TABLE_TYPE = 'BASE TABLE'
            """, column).getValues(0, String.class));
        var reading = new LinkedHashMap<String, String>();
        PLANS.forEach((rule, plan) -> {
            if (classpathKeyed.stream().anyMatch(plan::contains)) {
                reading.put(rule, plan);
            }
        });
        assertThat(reading).as("the rules reading a classpath-keyed relation").isNotEmpty();
        var columns = Set.of(column);
        var analysed = classpathReads(reading, columns);
        var cold = new LinkedHashMap<String, String>();
        try {
            no.sikt.graphitron.model.test.StoreStatistics.unanalyse(dsl);
            reading.keySet().forEach(rule -> cold.put(rule, RulePlans.plan(dsl, rule, CapturedStore.GRAPH)));
        } finally {
            dsl.execute("ANALYZE");
        }
        var unexplained = classpathReads(cold, columns);
        unexplained.removeAll(analysed);
        assertThat(unexplained)
            .as("reads of a classpath partition through an index prefix a cold store plans and an analysed"
                + " one does not: the classpath column is priced as nearly unique")
            .isEmpty();
    }

    /** Each read of a partition of {@code columns} in {@code plans}, as {@code RULE TABLE by INDEX}. */
    private static Set<String> classpathReads(Map<String, String> plans, Set<String> columns) {
        return plans.entrySet().stream()
            .flatMap(entry -> RulePlans.prefixReads(entry.getKey(), entry.getValue(), KEY_WIDTHS, columns).stream())
            .map(read -> read.rule() + " " + read.table() + " " + read.how())
            .collect(Collectors.toCollection(java.util.TreeSet::new));
    }

    /**
     * The index a sis regression was fixed by, dropped: the gate names the lookup it served. The
     * written key's folded-name index no longer serves a lookup per row once the path element's key
     * rule reads its graph alone, and the federation imports were a join order the plan does not
     * show. Only the rules whose plan read the dropped index's table are planned again: a plan that
     * never touched the table cannot change when one of its indexes goes.
     */
    @Test
    @org.junit.jupiter.api.Order(Integer.MAX_VALUE)
    @DisplayName("a lookup index dropped is a partition read the gate names")
    void aMissingLookupIndexFails() {
        dsl.execute("DROP INDEX graphql_ast_element_entry_coordinate_ix");
        var replanned = new LinkedHashMap<String, String>();
        PLANS.forEach((rule, plan) -> {
            if (plan.contains("GRAPHQL_AST_ELEMENT_ENTRY")) {
                replanned.put(rule, RulePlans.plan(dsl, rule, CapturedStore.GRAPH));
            }
        });
        assertThat(replanned).as("the rules reading the table whose index is dropped").isNotEmpty();
        assertThat(keys(unexplainedReads(reads(replanned))))
            .as("a field's declaration looked up by coordinate")
            .anyMatch(key -> key.endsWith(" GRAPHQL_AST_ELEMENT_ENTRY"));
    }

    @Test
    @DisplayName("the scaled fixture draws no defect, so the gates price well-formed work")
    void theFixtureDrawsNoDefect() {
        Map<String, Integer> nonEmpty = new LinkedHashMap<>();
        for (String relation : DEFECT_RELATIONS) {
            int rows = ((Number) dsl.fetchValue("SELECT count(*) FROM " + relation
                + " WHERE graph_name = ?", CapturedStore.GRAPH)).intValue();
            if (rows > 0) {
                nonEmpty.put(relation, rows);
            }
        }
        assertThat(nonEmpty).as("defect relations holding rows for the scaled fixture").isEmpty();
    }

    /** The relations that record something wrong with a schema, which hold nothing for the fixture. */
    private static final List<String> DEFECT_RELATIONS = List.of(
        "graphitron_entry_defect",
        "graphql_schema_problem",
        "graphitron_minted_conflict",
        "rejection_validation_error",
        "rejection_validation_error_directive");

    private static List<String> unexplained() {
        return unexplainedReads(reads(PLANS)).stream().map(RulePlanGateTest::describe).toList();
    }

    private static List<PartitionRead> unexplainedReads(List<PartitionRead> reads) {
        return reads.stream()
            .filter(read -> !SMALL.containsKey(read.table()))
            .filter(read -> !KNOWN.contains(key(read)))
            .filter(read -> !ENUMERATED.containsKey(key(read)))
            .toList();
    }

    /** The partition reads of each rule's plan, by the key widths of the intact schema. */
    private static List<PartitionRead> reads(Map<String, String> plans) {
        return plans.entrySet().stream()
            .flatMap(entry -> RulePlans.partitionReads(entry.getKey(), entry.getValue(), KEY_WIDTHS).stream())
            .toList();
    }

    /** Every rule's plan over the intact store, planned once in {@link #capture} for every case. */
    private static final Map<String, String> PLANS = new LinkedHashMap<>();

    private static Map<String, Integer> KEY_WIDTHS;

    private static void plan() {
        KEY_WIDTHS = RulePlans.keyWidths(dsl);
        var rules = RulePlans.rules(dsl);
        assertThat(rules).as("the rules, views and files").isNotEmpty();
        rules.forEach(rule -> PLANS.put(rule, RulePlans.plan(dsl, rule, CapturedStore.GRAPH)));
    }

    private static Set<String> keys(List<PartitionRead> reads) {
        return reads.stream().map(RulePlanGateTest::key).collect(Collectors.toSet());
    }

    private static String key(PartitionRead read) {
        return read.rule() + " " + read.table();
    }

    private static String describe(PartitionRead read) {
        return read.rule() + " reads " + read.table() + ", " + read.how();
    }

    /** {@link ScaledSchemaFixture} of {@code units} captured under {@code graph}, its schema file keyed by the graph. */
    private static void capture(DSLContext dsl, Path directory, String graph, int units) {
        var file = CapturedStore.writeSource(directory, graph, ScaledSchemaFixture.scaledSdl(units));
        CapturedStore.capture(dsl, CapturedStore.graph(directory, graph),
            CapturedStore.corpusOf(List.of(file), directory), CatalogInput.of(TestRunContext.of()),
            ClasspathCorpus.entries());
    }

    /** {@code dsl}, recording into {@link #STATEMENTS} what it executes. */
    private static DSLContext recording(DSLContext dsl) {
        var listener = new ExecuteListener() {
            @Override
            public void executeEnd(ExecuteContext ctx) {
                if (ctx.sql() != null && ctx.query() != null) {
                    STATEMENTS.computeIfAbsent(ctx.sql(), sql -> new ArrayList<>(ctx.query().getBindValues()));
                }
            }
        };
        return dsl.configuration().deriveAppending(new DefaultExecuteListenerProvider(listener)).dsl();
    }
}
