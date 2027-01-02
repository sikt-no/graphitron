package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.Public;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spike: {@code RulePlanGateTest}'s question, whether a statement a capture runs reads another graph's
 * rows, asked of SQLite's {@code EXPLAIN QUERY PLAN}. Each read a plan makes is one line, a {@code SEARCH}
 * naming the columns it seeks by or a {@code SCAN} of everything; a read of a graph-keyed table that
 * does not seek by the graph is a finding.
 */
class CaptureGraphReadsTest {

    private static final Pattern SEARCH = Pattern.compile("^SEARCH .*?INDEX (\\S+) (\\(.*)$");

    @Test
    @DisplayName("no statement a capture runs reads another graph's rows of a graph-keyed table")
    void noCaptureStatementReadsAnotherGraphsRows(@TempDir Path directory) {
        try (var store = FactStores.inMemory()) {
            var statements = Collections.synchronizedSet(new LinkedHashSet<String>());
            capture(store.dsl(), directory, "first", 20);
            var recording = recording(store.dsl(), statements);
            capture(recording, directory, "other", 20);
            capture(recording, directory, "other", 19);
            var findings = new TreeMap<String, Set<String>>();
            int[] planned = new int[1];
            store.dsl().connection(c -> {
                var tables = tables(c);
                for (String sql : statements) {
                    if (!sql.matches("(?is)\\s*(SELECT|WITH|INSERT|UPDATE|DELETE).*")) {
                        continue;
                    }
                    planned[0]++;
                    for (String finding : findings(c, sql, tables)) {
                        findings.computeIfAbsent(finding, f -> new TreeSet<>()).add(brief(sql));
                    }
                }
            });
            System.out.println("planned " + planned[0] + " statements");
            assertThat(planned[0]).isGreaterThan(500);
            assertThat(findings.entrySet().stream().map(e -> e.getKey() + "\n      " + String.join("\n      ", e.getValue())))
                .isEmpty();
        }
    }

    @Test
    @DisplayName("an unfiltered read, and one by an index the graph does not lead, are findings")
    void theReadingTellsThemApart() {
        try (var store = FactStores.inMemory()) {
            store.dsl().connection(c -> {
                var tables = tables(c);
                assertThat(findings(c, "SELECT * FROM graphitron_field", tables)).hasSize(1);
                assertThat(findings(c, "SELECT * FROM graphitron_field f WHERE f.graph_name = ?", tables)).isEmpty();
                assertThat(findings(c, "SELECT * FROM graphitron_field f WHERE f.graph_name <> ?", tables)).hasSize(1);
                assertThat(findings(c, "SELECT * FROM graphitron_occurrence_source_claim c WHERE c.rule = ?", tables)).hasSize(1);
                assertThat(findings(c, "SELECT * FROM graphitron_field f JOIN graphitron_type t ON t.graph_name = f.graph_name"
                    + " AND t.type_name = f.type_name WHERE t.graph_name = ?", tables)).isEmpty();
            });
        }
    }

    /**
     * The searches off the plan, each naming its index, and the whole reads off the program: a cursor
     * rewound to its first row, whose table is the one the cursor was opened on. The plan names a whole
     * read by its alias alone, which the statement may give two tables.
     */
    private static List<String> findings(Connection c, String sql, Map<String, String> tables) throws SQLException {
        var out = new ArrayList<String>();
        try (var s = c.prepareStatement("EXPLAIN QUERY PLAN " + sql); var rows = s.executeQuery()) {
            while (rows.next()) {
                var read = SEARCH.matcher(rows.getString("detail"));
                if (read.find() && !read.group(2).toUpperCase(Locale.ROOT).matches(".*(GRAPH_NAME|GRAPH_REF)=\\?.*")) {
                    graphKeyed(tables.get(read.group(1).toUpperCase(Locale.ROOT)))
                        .ifPresent(table -> out.add(table + ": " + read.group()));
                }
            }
        }
        var opened = new HashMap<Integer, String>();
        try (var s = c.prepareStatement("EXPLAIN " + sql); var rows = s.executeQuery()) {
            while (rows.next()) {
                String opcode = rows.getString("opcode");
                int cursor = rows.getInt("p1");
                if (opcode.equals("OpenRead") && rows.getInt("p3") == 0) {
                    opened.put(cursor, tables.get("#" + rows.getInt("p2")));
                } else if (opcode.startsWith("Open")) {
                    opened.remove(cursor);
                } else if ((opcode.equals("Rewind") || opcode.equals("Last")) && opened.get(cursor) != null) {
                    graphKeyed(opened.get(cursor)).ifPresent(table -> out.add(table + ": read whole"));
                }
            }
        }
        return out;
    }

    private static Optional<String> graphKeyed(String table) {
        var known = table == null ? null : Public.PUBLIC.getTable(table.toUpperCase(Locale.ROOT));
        return known != null && known.fieldsRow().fieldStream().anyMatch(f -> f.getName().equalsIgnoreCase("GRAPH_NAME"))
            ? Optional.of(known.getName()) : Optional.empty();
    }

    /** Each table by the names of its indexes, and by the pages the program opens it and them at. */
    private static Map<String, String> tables(Connection c) throws SQLException {
        var out = new HashMap<String, String>();
        try (var s = c.createStatement();
             var rows = s.executeQuery("SELECT name, tbl_name, rootpage FROM sqlite_schema WHERE type IN ('table', 'index')")) {
            while (rows.next()) {
                out.put(rows.getString(1).toUpperCase(Locale.ROOT), rows.getString(2));
                out.put("#" + rows.getInt(3), rows.getString(2));
            }
        }
        return out;
    }

    private static String brief(String sql) {
        String text = sql.replaceAll("\\s+", " ").strip();
        return text.substring(0, Math.min(220, text.length()));
    }

    private static void capture(DSLContext dsl, Path directory, String graph, int units) {
        var file = CapturedStore.writeSource(directory, graph, ScaledSchemaFixture.scaledSdl(units));
        CapturedStore.capture(dsl, CapturedStore.graph(directory, graph),
            CapturedStore.corpusOf(List.of(file), directory), CatalogInput.of(TestRunContext.of()),
            ClasspathCorpus.entries());
    }

    private static DSLContext recording(DSLContext dsl, Set<String> statements) {
        return dsl.configuration().deriveAppending(new DefaultExecuteListenerProvider(new ExecuteListener() {
            @Override
            public void executeEnd(ExecuteContext ctx) {
                if (ctx.sql() != null) {
                    statements.add(ctx.sql());
                }
            }
        })).dsl();
    }
}
