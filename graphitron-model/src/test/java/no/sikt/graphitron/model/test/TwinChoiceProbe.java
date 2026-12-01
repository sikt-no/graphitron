package no.sikt.graphitron.model.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Whether a bound graph serves an index as a literal does: on the warm store of most graphs, one
 * graph's graphitron_entry_defect rows of one code read with the graph as a literal, a parameter and
 * a cast parameter, each as H2 chooses and with the primary key or the graph-led index forced; then
 * the key-column rule's merge as the capture ran it, its recorded text and binds. Each plan with the
 * rows it read. Inert unless {@value #ENABLED} is {@code true}.
 */
@EnabledIfSystemProperty(named = TwinChoiceProbe.ENABLED, matches = "true")
class TwinChoiceProbe {

    static final String ENABLED = "twin.probe";

    private static final Pattern SCAN_COUNT = Pattern.compile("scanCount:\\s*(\\d+)");
    private static final Pattern ACCESS = Pattern.compile("/\\*\\s*PUBLIC\\.([^*]*?)\\*/");

    @Test
    void reportsWhetherABoundGraphServesAnIndex() {
        var out = new StringBuilder();
        boolean[] done = {false};
        FactGraphs.eachCaptureStatement((dsl, statements) -> dsl.connection(conn -> {
            int graphs = value(conn, "SELECT COUNT(*) FROM store_graph");
            if (graphs < 20 || done[0]) {
                return;
            }
            done[0] = true;
            out.append("== store of ").append(graphs).append(" graphs, ")
                .append(value(conn, "SELECT COUNT(*) FROM graphitron_entry_defect")).append(" defects\n");
            String pk = string(conn, "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_SCHEMA = 'PUBLIC'"
                + " AND TABLE_NAME = 'GRAPHITRON_ENTRY_DEFECT' AND INDEX_TYPE_NAME = 'PRIMARY KEY'");
            String graph = string(conn, "SELECT graph_name FROM graphitron_entry_defect GROUP BY graph_name"
                + " ORDER BY COUNT(*) DESC LIMIT 1");
            String code = string(conn, "SELECT code FROM graphitron_entry_defect GROUP BY code ORDER BY COUNT(*) DESC LIMIT 1");
            out.append("   graph ").append(graph).append(", code ").append(code).append(", primary key ").append(pk).append('\n');
            for (var form : List.of("'" + graph + "'", "?", "CAST(? AS VARCHAR)")) {
                List<Object> binds = form.equals("'" + graph + "'") ? List.of() : List.of(graph);
                for (var hint : List.of("", " USE INDEX (" + pk + ")", " USE INDEX (graphitron_entry_defect_graph_code_ix)")) {
                    String sql = "SELECT * FROM graphitron_entry_defect d" + hint + " WHERE d.graph_name = " + form
                        + " AND d.code = '" + code + "'";
                    out.append(String.format("   %-22s %-48s %s%n", form.startsWith("'") ? "literal" : form,
                        hint.isEmpty() ? "chosen" : hint.trim(), summary(plan(conn, sql, binds))));
                }
            }
            statements.forEach((sql, binds) -> {
                if (sql.toLowerCase().startsWith("merge into \"public\".\"graphitron_entry_defect_key_column\"")) {
                    try {
                        boolean auto = conn.getAutoCommit();
                        conn.setAutoCommit(false);
                        try {
                            out.append("   key-column rule as run: ").append(summary(plan(conn, sql, binds))).append('\n');
                            out.append("   its text: ").append(sql.replaceAll("\\s+", " "), 0, Math.min(400, sql.length()))
                                .append('\n');
                        } finally {
                            conn.rollback();
                            conn.setAutoCommit(auto);
                        }
                    } catch (SQLException e) {
                        out.append("   key-column rule unplannable: ").append(e.getMessage()).append('\n');
                    }
                }
            });
        }));
        System.out.println("TWIN-PROBE\n" + out);
    }

    /** Each table reference's access and rows read. */
    private static String summary(String plan) {
        var access = ACCESS.matcher(plan);
        var parts = new StringBuilder();
        while (access.find()) {
            var count = SCAN_COUNT.matcher(plan.substring(access.end(), Math.min(plan.length(), access.end() + 200)));
            if (access.group(1).contains("ENTRY_DEFECT") || access.group(1).contains("3A282")) {
                parts.append('[').append(access.group(1).replaceAll("\\s+", " ").trim())
                    .append(count.find() ? " rows " + count.group(1) : "").append("] ");
            }
        }
        long rows = 0;
        var all = SCAN_COUNT.matcher(plan);
        while (all.find()) {
            rows += Long.parseLong(all.group(1));
        }
        return "total rows " + rows + " " + parts;
    }

    private static String plan(Connection conn, String sql, List<Object> binds) throws SQLException {
        var savepoint = conn.getAutoCommit() ? null : conn.setSavepoint();
        try (var s = conn.prepareStatement("EXPLAIN ANALYZE " + sql)) {
            for (int i = 0; i < binds.size(); i++) {
                Object value = binds.get(i);
                s.setObject(i + 1, value instanceof Enum<?> e ? e.name() : value);
            }
            try (var rs = s.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        } finally {
            if (savepoint != null) {
                conn.rollback(savepoint);
            }
        }
    }

    private static int value(Connection conn, String sql) throws SQLException {
        try (var s = conn.createStatement(); var rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String string(Connection conn, String sql) throws SQLException {
        try (var s = conn.createStatement(); var rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }
}
