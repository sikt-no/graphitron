package no.sikt.graphitron.model.sink;

import no.sikt.graphitron.model.Public;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.ReadsWholePopulation;
import org.jooq.TableOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No statement a capture runs scans a graph-keyed table without comparing that table's graph name:
 * one graph's capture reads its own rows, whatever else the store holds.
 *
 * <p>Read from plans, not timed. Every statement the fact documents' captures ran is planned with
 * {@code EXPLAIN ANALYZE} and the binds it first ran with there, on the store of most graphs that ran
 * it, each rolled back before the next: a store of a few graphs rightly plans a read by a key it alone
 * holds as cheap, so only a store of many shows a read crossing graphs. Texts differing only in how
 * many values an IN list binds are one statement there. A statement reading a graph-keyed table that
 * no store of {@link #FLOOR} graphs or more ran is planned and judged in the store that ran it, and
 * named in the report. Each finding names its store and
 * how many graphs it held; executed rather than only explained, because H2 optimises a view per set of
 * index conditions when it runs, so a bare {@code EXPLAIN} over a view can show a plan the
 * statement never ran. A statement that meets a key in the warm store, an insert whose rows are
 * already there or a delete whose dependents still are, cannot be executed again, so for one of
 * those the query it reads from, the {@code SELECT} of an {@code INSERT ... SELECT}, the source of a
 * {@code MERGE ... USING} or a delete's own {@code FROM ... WHERE}, is planned on its own with its
 * share of the binds, which executes without writing. Only a statement with no such query to lift out, and so no executed
 * plan to read, is explained bare, and counted.
 *
 * <p>A plan is read one table reference at a time, within its own query block and arm: a block is a
 * parenthesis opening a {@code SELECT} or {@code WITH}, or the whole plan, and an arm what lies
 * between its set operators. A full scan of a graph-keyed table, of the table itself or of an index
 * walked with no condition (which is how H2 reads a disjunction it cannot split), is filtered when
 * its arm narrows that reference's graph name to one graph, and a finding when it does not. An
 * alias is narrowed where its graph name is compared by equality or {@code IN} to a bind or a
 * literal, or equal to the graph name of an alias narrowed in the same arm or in a block enclosing
 * it; a join equality to an alias bound to no graph narrows nothing. A filtered full scan is the
 * planner passing over an index, a cost rather than a leak, and is not this gate's to fail. An index
 * read whose condition names no graph, an index led by another column, is a finding however its arm
 * narrows the alias: it reads the rows of every graph the condition matches before the graph is
 * compared.
 *
 * <p>As wide as the documents: a branch no document's binds take is a plan nobody ran.
 */
@ReadsWholePopulation
class GraphKeyedScanGateTest {

    /**
     * A table reference in a plan: the table, its alias if any, an index hint if any, and the access
     * comment H2 writes after it, {@code PUBLIC.T.tableScan} or an index with its condition.
     */
    private static final Pattern REFERENCE = Pattern.compile(
        "\"?PUBLIC\"?\\.\"?(\\w+)\"?(?:\\s+(?!USE\\b)\"?(\\w+)\"?)?(?:\\s+USE\\s+INDEX\\s*\\([^)]*\\))?"
            + "\\s*/\\*\\s*PUBLIC\\.([^*]*?)\\s*\\*/");

    private static final Set<String> PLANNED = Set.of("SELECT", "WITH", "INSERT", "MERGE", "UPDATE", "DELETE");

    /**
     * H2's SQL states for a unique or primary key violation and for the two foreign key ones: what a
     * statement meets when the warm store already holds the rows it wrote, still holds rows its
     * capture had removed first, or no longer holds a parent a later capture of its graph removed.
     */
    private static final Set<String> KEY_CONFLICTS = Set.of("23505", "23503", "23506");

    /**
     * A read of a graph-keyed table no index confines to one graph: a full scan, {@code filtered}
     * where its block narrows it to one graph anyway, or an index read whose condition names no
     * graph, {@code acrossGraphs}, which reads every graph's rows the condition matches.
     */
    record Scan(String table, String alias, boolean filtered, boolean acrossGraphs, String access) {

        Scan(String table, String alias, boolean filtered, boolean acrossGraphs) {
            this(table, alias, filtered, acrossGraphs, "");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Scan s && s.table.equals(table) && s.alias.equals(alias)
                && s.filtered == filtered && s.acrossGraphs == acrossGraphs;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(table, alias, filtered, acrossGraphs);
        }
    }

    /**
     * The reads a capture makes across graphs by what it means, as {@code TABLE in TARGET}, the table
     * read and the relation the statement writes, with why it reads every graph. Each is still
     * planned, and a listed read no statement makes any longer fails the gate, as an unlisted one does.
     */
    private static final Map<String, String> ACROSS_GRAPHS = Map.of(
        "STORE_GRAPH_SOURCE in STORE_SOURCE",
        "a source row is deleted only when no graph still holds it, so the delete asks every graph",
        "STORE_GRAPH_SESSION_HANDLE in SELECT",
        "a classpath entry's rows are every graph's, so the reading that opens one reads every graph's"
            + " session handle from it, or its prune takes a handle another graph reads there");

    /**
     * A rule's shape check, {@code select * from (rule) q where 1 = 0}: run by the tests' stores alone
     * to read the rule's columns, it returns no row and is no statement of a capture.
     */
    private static final Pattern SHAPE_CHECK = Pattern.compile("(?is).*\\)\\s*q\\s+where\\s+1\\s*=\\s*0\\s*");

    /** The relation a statement writes, or {@code SELECT} for a read. */
    private static final Pattern TARGET = Pattern.compile(
        "(?is)^\\s*(?:insert\\s+into|merge\\s+into|delete\\s+from|update)\\s+(?:\"?PUBLIC\"?\\.)?\"?(\\w+)");


    @Test
    @DisplayName("no statement a capture runs scans a graph-keyed table without comparing its graph name")
    void noCaptureStatementScansAnotherGraphsRows() {
        var graphKeyed = graphKeyed();
        var findings = new java.util.TreeMap<String, String>();
        var passedOver = new TreeSet<String>();
        int[] counts = new int[4]; // planned, lifted, bare, unplannable
        long[] rowsRead = new long[1];
        var unplannable = new java.util.TreeMap<String, String>();
        var held = new ArrayList<String>();
        // Each statement is planned once, in the store of most graphs that ran it, its texts differing
        // only in how many values an IN list binds being one statement: a store of a few graphs plans a
        // read by a key it alone holds as cheap, and only a store of many shows a read crossing them.
        var plannedIn = new java.util.HashMap<String, String>();
        var graphsOf = new java.util.HashMap<String, Integer>();
        FactGraphs.eachStoreCaptureStatements((dsl, store, graphs, statements) -> {
            graphsOf.put(store, graphs);
            statements.keySet().forEach(sql -> plannedIn.merge(shape(sql), store,
                (kept, offered) -> graphsOf.get(offered) > graphsOf.get(kept) ? offered : kept));
        });
        var planned = new java.util.HashSet<String>();
        var belowFloor = new java.util.TreeMap<String, String>();
        FactGraphs.eachStoreCaptureStatements((dsl, store, graphs, statements) -> dsl.connection(conn -> {
            // What the recording keeps: two bytes a character of text, and a rough sixteen a bind.
            long bytes = statements.entrySet().stream()
                .mapToLong(e -> 2L * e.getKey().length() + 16L * e.getValue().size()).sum();
            held.add(store + ": " + graphs + " graphs, " + statements.size() + " texts ~" + bytes / 1024 + " KiB");
            boolean auto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                new java.util.TreeMap<>(statements).forEach((sql, binds) -> {
                    if (!store.equals(plannedIn.get(shape(sql))) || !planned.add(shape(sql))
                        || !PLANNED.contains(firstWord(sql)) || SHAPE_CHECK.matcher(sql).matches()) {
                        return;
                    }
                    staged(conn, sql, statements, unplannable);
                    String plan = plan(conn, sql, binds, counts, unplannable);
                    if (plan == null) {
                        return;
                    }
                    // A statement only a store of few graphs ran is judged there all the same, and named:
                    // one binding its graph and passing in its own store hides no read crossing graphs.
                    // Only a read of a graph-keyed table could; the catalog's and classpath's relations
                    // are no graph's.
                    if (graphs < FLOOR && readsGraphKeyed(plan, graphKeyed)) {
                        belowFloor.put(brief(sql), store + ", " + graphs + " graphs");
                    }
                    rowsRead[0] += scanned(plan);
                    for (var scan : read(plan, graphKeyed)) {
                        if (scan.filtered()) {
                            passedOver.add(scan.table() + " in " + brief(sql));
                        } else {
                            findings.merge(scan.table() + " in " + target(sql),
                                (scan.acrossGraphs() ? "index " : "scan ") + scan.alias() + " "
                                    + scan.access().replaceAll("\\s+", " ") + " in " + store + " of " + graphs
                                    + " graphs :: " + brief(sql),
                                (a, b) -> a + "\n      " + b);
                        }
                    }
                });
            } finally {
                conn.rollback();
                conn.setAutoCommit(auto);
            }
        }));
        System.out.println("graph-keyed scans: planned " + counts[0] + ", lifted " + counts[1] + ", bare "
            + counts[2] + ", unplannable " + counts[3] + "; rows the plans read " + rowsRead[0]
            + "; filtered full scans " + passedOver.size() + "; below the floor " + belowFloor.size()
            + "; recorded per store: " + held);
        belowFloor.forEach((sql, store) -> System.out.println("  judged below the floor, in " + store + ": " + sql));

        assertThat(counts[0]).as("the captures' statements reached the gate at all").isPositive();
        var unlisted = new java.util.TreeMap<>(findings);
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

    /**
     * The fewest graphs a store must hold for its plan of a statement to show a read crossing graphs:
     * the population keeps the corpus's graphs in stores of hundreds and a classpath fixture's in
     * stores of a handful, and only the former is the store a build grows.
     */
    private static final int FLOOR = 50;

    @Test
    @DisplayName("an unfiltered read of a graph-keyed table is a finding, and the same read filtered is not")
    void theReadingTellsAFilteredScanFromAnUnfilteredOne() {
        var graphKeyed = graphKeyed();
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
        var unplannable = new java.util.TreeMap<String, String>();
        FactGraphs.eachCaptureStatement((dsl, statements) -> {
            if (readings.isEmpty()) {
                dsl.connection(conn -> {
                    conn.setAutoCommit(false);
                    readings.add(read(plan(conn, unfiltered, List.of(), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, filtered, List.of("g"), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, other, List.of("g"), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, walked, List.of("g", "f"), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, joined, List.of(), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, joinedToBound, List.of("g"), new int[4], unplannable), graphKeyed));
                    readings.add(read(plan(conn, acrossGraphs, List.of("r"), new int[4], unplannable), graphKeyed));
                    conn.rollback();
                    conn.setAutoCommit(true);
                });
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

    /** A stage table a statement names, {@code RuleText}'s per-session staging of a relation. */
    private static final Pattern STAGE = Pattern.compile("\"?(STAGE_\\w+)\"?", Pattern.CASE_INSENSITIVE);

    /**
     * Puts each stage table {@code sql} names into this session as the capture had it before running
     * {@code sql}: created, emptied and filled by the capture's own statements, with the binds they
     * ran with and in the order they first ran, since a stage filled in tiers has each tier read what
     * the earlier ones staged. A stage table is local to the session that wrote it, so a replay in
     * another session has none until its write is replayed too.
     */
    private static void staged(Connection conn, String sql, Map<String, List<Object>> statements,
                               Map<String, String> unplannable) {
        // A name counts where the capture created a stage table of it; a column may be named alike.
        var names = new TreeSet<String>();
        var m = STAGE.matcher(sql);
        while (m.find()) {
            String candidate = "create local temporary table if not exists \"" + m.group(1).toUpperCase() + "\"";
            if (statements.keySet().stream().anyMatch(s -> s.startsWith(candidate))) {
                names.add(m.group(1).toUpperCase());
            }
        }
        for (String name : names) {
            String quoted = "\"" + name + "\"";
            try {
                for (var e : statements.entrySet()) {
                    if (e.getKey().startsWith("create local temporary table if not exists " + quoted)) {
                        try (var s = conn.createStatement()) {
                            s.execute(e.getKey());
                        }
                    }
                }
                if (sql.startsWith("insert into " + quoted)) {
                    continue;
                }
                try (var s = conn.createStatement()) {
                    s.execute("delete from " + quoted);
                }
                for (var e : statements.entrySet()) {
                    if (e.getKey().startsWith("insert into " + quoted)) {
                        try (var fill = conn.prepareStatement(e.getKey())) {
                            for (int i = 0; i < e.getValue().size(); i++) {
                                Object value = e.getValue().get(i);
                                fill.setObject(i + 1, value instanceof Enum<?> en ? en.name() : value);
                            }
                            fill.execute();
                        }
                    }
                }
            } catch (SQLException e) {
                unplannable.put(brief(sql), "stage " + name + " not replayed: " + e.getMessage());
            }
        }
    }

    /** The base tables keyed by graph name. */
    private static Set<String> graphKeyed() {
        var tables = new TreeSet<String>();
        for (var table : Public.PUBLIC.getTables()) {
            if (table.field("GRAPH_NAME") != null && table.getOptions().type() != TableOptions.TableType.VIEW) {
                tables.add(table.getName().toUpperCase());
            }
        }
        return tables;
    }

    /**
     * {@code sql}'s executed plan, rolled back after: the whole statement, or the query an insert
     * reads from where the statement's own rows are already in the store, or failing that the bare
     * plan. Null where none of the three could be had, counted in {@code counts[3]} and said why in
     * {@code unplannable}.
     */
    private static String plan(Connection conn, String sql, List<Object> binds, int[] counts,
                               Map<String, String> unplannable) {
        try {
            String plan = explain(conn, "EXPLAIN ANALYZE ", sql, binds);
            counts[0]++;
            return plan;
        } catch (SQLException executed) {
            if (!KEY_CONFLICTS.contains(executed.getSQLState())) {
                counts[3]++;
                unplannable.put(brief(sql), String.valueOf(executed.getMessage()));
                return null;
            }
            int[] source = source(sql);
            try {
                if (source != null) {
                    String read = source[0] == 0 ? "SELECT * " + sql.substring("DELETE ".length())
                        : sql.substring(source[0], source[1]);
                    String plan = explain(conn, "EXPLAIN ANALYZE ", read,
                        binds.subList(markersBefore(sql, source[0]), markersBefore(sql, source[1])));
                    counts[0]++;
                    counts[1]++;
                    return plan;
                }
                String plan = explain(conn, "EXPLAIN ", sql, binds);
                counts[0]++;
                counts[2]++;
                return plan;
            } catch (SQLException lifted) {
                counts[3]++;
                unplannable.put(brief(sql), String.valueOf(lifted.getMessage()));
                return null;
            }
        }
    }

    private static String explain(Connection conn, String prefix, String sql, List<Object> binds)
        throws SQLException {
        var savepoint = conn.setSavepoint();
        try (var statement = conn.prepareStatement(prefix + sql)) {
            for (int i = 0; i < binds.size(); i++) {
                Object value = binds.get(i);
                statement.setObject(i + 1, value instanceof Enum<?> e ? e.name() : value);
            }
            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        } finally {
            conn.rollback(savepoint);
        }
    }

    /**
     * Where the query {@code sql} reads from starts and ends: the {@code SELECT} after an insert's
     * column list, the parenthesised source of a {@code MERGE ... USING}, or the whole of a
     * {@code DELETE}, whose read is its own {@code FROM ... WHERE}. Null for anything else, an insert
     * of literal values among them.
     */
    static int[] source(String sql) {
        String upper = sql.toUpperCase();
        if (upper.startsWith("DELETE FROM ")) {
            return new int[] {0, sql.length()};
        }
        if (upper.startsWith("INSERT")) {
            int columns = upper.indexOf('(');
            int after = columns < 0 ? -1 : closing(sql, columns) + 1;
            if (after <= 0) {
                return null;
            }
            String rest = upper.substring(after).stripLeading();
            if (!rest.startsWith("SELECT") && !rest.startsWith("WITH")) {
                return null;
            }
            int start = upper.indexOf(rest.substring(0, 4), after);
            int end = upper.indexOf(" ON CONFLICT", start);
            return new int[] {start, end < 0 ? sql.length() : end};
        }
        if (upper.startsWith("MERGE")) {
            int using = upper.indexOf(" USING ");
            if (using < 0) {
                return null;
            }
            int open = upper.indexOf('(', using);
            if (open < 0 || !upper.substring(using + 7, open).isBlank()) {
                return null;
            }
            int close = closing(sql, open);
            return close < 0 ? null : new int[] {open + 1, close};
        }
        return null;
    }

    /** The parenthesis closing the one at {@code open}, skipping quoted text; -1 when there is none. */
    private static int closing(String sql, int open) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** How many bind markers {@code sql} holds before {@code end}, outside quoted text. */
    private static int markersBefore(String sql, int end) {
        int markers = 0;
        char quote = 0;
        for (int i = 0; i < end; i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '?') {
                markers++;
            }
        }
        return markers;
    }

    /**
     * Each read of a graph-keyed table in {@code plan} that is not confined to one graph by the index
     * it walks: a full scan, of the table or of an index walked with no condition, or an index read
     * whose condition never names the graph. A full scan is filtered when its own block and arm
     * narrow its alias's graph name; see the class comment for what narrowing is.
     */
    static List<Scan> read(String plan, Set<String> graphKeyed) {
        if (plan == null) {
            return List.of();
        }
        // Each character's block and arm: a block opens at a parenthesis opening a SELECT or WITH,
        // and an arm at each set operator inside it.
        String[] part = new String[plan.length()];
        var own = new java.util.LinkedHashMap<String, StringBuilder>();
        var parent = new HashMap<String, String>();
        var open = new ArrayDeque<int[]>(); // each block's id, its unclosed plain parentheses, its arm
        open.push(new int[] {0, 0, 0});
        int blocks = 1;
        char quote = 0;
        for (int i = 0; i < plan.length(); i++) {
            char c = plan.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                String ahead = plan.substring(i + 1, Math.min(plan.length(), i + 12)).stripLeading().toUpperCase();
                if (ahead.startsWith("SELECT") || ahead.startsWith("WITH")) {
                    String from = key(open.peek());
                    open.push(new int[] {blocks++, 0, 0});
                    parent.put(key(open.peek()), from);
                } else {
                    open.peek()[1]++;
                }
            } else if (c == ')') {
                if (open.peek()[1] > 0) {
                    open.peek()[1]--;
                } else if (open.size() > 1) {
                    part[i] = key(open.peek());
                    own.computeIfAbsent(part[i], k -> new StringBuilder()).append(c);
                    open.pop();
                    continue;
                }
            } else if (open.peek()[1] == 0 && Character.isLetter(c)
                && (i == 0 || !Character.isLetterOrDigit(plan.charAt(i - 1)))
                && SET_OPERATOR.matcher(plan).region(i, plan.length()).lookingAt()) {
                String from = parent.get(key(open.peek()));
                open.peek()[2]++;
                if (from != null) {
                    parent.put(key(open.peek()), from);
                }
            }
            part[i] = key(open.peek());
            own.computeIfAbsent(part[i], k -> new StringBuilder()).append(c);
        }
        // The aliases each block and arm narrows to one graph: compared to a bind or a literal, or
        // equal to one narrowed there or in a block enclosing it, until nothing more is added.
        var narrowed = new HashMap<String, Set<String>>();
        for (var entry : own.entrySet()) {
            var aliases = new java.util.HashSet<String>(
                narrowed.getOrDefault(parent.get(entry.getKey()), Set.of()));
            String text = entry.getValue().toString();
            var seeded = SEEDED.matcher(text);
            while (seeded.find()) {
                aliases.add((seeded.group(1) != null ? seeded.group(1) : seeded.group(2)).toUpperCase());
            }
            boolean grew = true;
            while (grew) {
                grew = false;
                var joined = JOINED.matcher(text);
                while (joined.find()) {
                    String a = joined.group(1).toUpperCase();
                    String b = joined.group(2).toUpperCase();
                    if (aliases.contains(a) != aliases.contains(b)) {
                        aliases.add(a);
                        aliases.add(b);
                        grew = true;
                    }
                }
            }
            narrowed.put(entry.getKey(), aliases);
        }
        var scans = new ArrayList<Scan>();
        var m = REFERENCE.matcher(plan);
        while (m.find()) {
            String table = m.group(1).toUpperCase();
            if (!graphKeyed.contains(table)) {
                continue;
            }
            String access = m.group(3);
            // A condition H2 folded to FALSE, an empty IN list among them, reads no row of any graph.
            if (FOLDED_FALSE.matcher(access).matches()) {
                continue;
            }
            String alias = m.group(2) == null ? table : m.group(2).toUpperCase();
            boolean whole = access.endsWith(".tableScan") || !access.contains(":");
            if (whole) {
                scans.add(new Scan(table, alias, narrowed.get(part[m.start()]).contains(alias), false, access));
            } else if (!access.substring(access.indexOf(':')).toUpperCase().contains("GRAPH_NAME")) {
                scans.add(new Scan(table, alias, false, true, access));
            }
        }
        return scans;
    }

    private static String key(int[] block) {
        return block[0] + ":" + block[2];
    }

    /** An access whose condition H2 folded to a constant false, {@code PUBLIC.T.tableScan: FALSE}. */
    private static final Pattern FOLDED_FALSE = Pattern.compile("(?i).*:\\s*FALSE");

    /** A set operator starting an arm. */
    private static final Pattern SET_OPERATOR = Pattern.compile("(?i)(UNION|EXCEPT|INTERSECT|MINUS)\\b");

    /** An equality as H2 writes it: {@code =}, or {@code IS NOT DISTINCT FROM} for one it pushed into a view. */
    private static final String EQUALS = "(?:=|IS\\s+NOT\\s+DISTINCT\\s+FROM)";

    /** A column reference's alias, past a schema where the plan names the table in full. */
    private static final String ALIAS = "(?:\"?\\w+\"?\\.)?\"?(\\w+)\"?\\.\"?GRAPH_NAME\"?";

    /** An alias's graph name compared to a bind or a literal, either way round, or in a list of them. */
    private static final Pattern SEEDED = Pattern.compile(
        "(?i)" + ALIAS + "\\s*(?:" + EQUALS + "\\s*(?:\\?\\d*|'[^']*')|IN\\s*\\(\\s*(?:\\?|'))"
            + "|(?:\\?\\d*|'[^']*')\\s*" + EQUALS + "\\s*" + ALIAS);

    /** Two aliases' graph names compared equal. */
    private static final Pattern JOINED = Pattern.compile("(?i)" + ALIAS + "\\s*" + EQUALS + "\\s*" + ALIAS);

    /** {@code sql} with each list of bound values in parentheses as one, so arities of one statement meet. */
    static String shape(String sql) {
        return BOUND_LIST.matcher(sql).replaceAll("(?)");
    }

    private static final Pattern BOUND_LIST = Pattern.compile(
        "(?i)\\(\\s*(?:cast\\(\\?\\s+as\\s+[\\w ]+\\)|\\?)(?:\\s*,\\s*(?:cast\\(\\?\\s+as\\s+[\\w ]+\\)|\\?))*\\s*\\)");

    /** Whether {@code plan} reads any graph-keyed table, by whatever access. */
    static boolean readsGraphKeyed(String plan, Set<String> graphKeyed) {
        var m = REFERENCE.matcher(plan);
        while (m.find()) {
            if (graphKeyed.contains(m.group(1).toUpperCase())) {
                return true;
            }
        }
        return false;
    }

    /** The relation {@code sql} writes, upper-cased, or {@code SELECT} for a read. */
    static String target(String sql) {
        var m = TARGET.matcher(sql);
        return m.find() ? m.group(1).toUpperCase() : "SELECT";
    }

    /** The rows an executed plan read, summed over its table references; a bare plan reads none. */
    static long scanned(String plan) {
        long rows = 0;
        var m = SCAN_COUNT.matcher(plan);
        while (m.find()) {
            rows += Long.parseLong(m.group(1));
        }
        return rows;
    }

    private static final Pattern SCAN_COUNT = Pattern.compile("scanCount:\\s*(\\d+)");

    private static String firstWord(String sql) {
        String upper = sql.stripLeading().toUpperCase();
        int end = 0;
        while (end < upper.length() && Character.isLetter(upper.charAt(end))) {
            end++;
        }
        return upper.substring(0, end);
    }

    private static String brief(String sql) {
        String flat = sql.replaceAll("\\s+", " ");
        return flat.substring(0, Math.min(160, flat.length()));
    }
}
