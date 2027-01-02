package no.sikt.graphitron.model.boot;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Spike: the part of INFORMATION_SCHEMA the store reads, kept as ordinary tables written once when a
 * store is created, SQLite having no catalog of comments, checks or named constraints.
 */
final class SqliteCatalog {

    private SqliteCatalog() {}

    static void tables(Statement s) throws SQLException {
        for (String table : List.of(
            "TABLES (TABLE_SCHEMA, TABLE_NAME, TABLE_TYPE, REMARKS)",
            "VIEWS (TABLE_SCHEMA, TABLE_NAME, VIEW_DEFINITION)",
            "COLUMNS (TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, ORDINAL_POSITION, DATA_TYPE, IS_NULLABLE,"
                + " IS_GENERATED, GENERATION_EXPRESSION, REMARKS)",
            "TABLE_CONSTRAINTS (TABLE_SCHEMA, TABLE_NAME, CONSTRAINT_NAME, CONSTRAINT_TYPE, CONSTRAINT_SCHEMA)",
            "KEY_COLUMN_USAGE (TABLE_SCHEMA, TABLE_NAME, CONSTRAINT_NAME, COLUMN_NAME, ORDINAL_POSITION, CONSTRAINT_SCHEMA)",
            "REFERENTIAL_CONSTRAINTS (CONSTRAINT_SCHEMA, CONSTRAINT_NAME, UNIQUE_CONSTRAINT_NAME)",
            "INDEXES (INDEX_SCHEMA, TABLE_NAME, INDEX_NAME, INDEX_TYPE_NAME)",
            "INDEX_COLUMNS (INDEX_SCHEMA, TABLE_NAME, INDEX_NAME, COLUMN_NAME, ORDINAL_POSITION)",
            "CHECK_CONSTRAINTS (CONSTRAINT_SCHEMA, CONSTRAINT_NAME, CHECK_CLAUSE)")) {
            s.execute("CREATE TABLE INFORMATION_SCHEMA_" + table);
        }
        s.execute("CREATE INDEX INFORMATION_SCHEMA_KCU ON INFORMATION_SCHEMA_KEY_COLUMN_USAGE (CONSTRAINT_NAME)");
        s.execute("CREATE INDEX INFORMATION_SCHEMA_CC ON INFORMATION_SCHEMA_CHECK_CONSTRAINTS (CONSTRAINT_NAME)");
    }

    private static String upper(String s) {
        return s.toUpperCase(Locale.ROOT).replace("\"", "");
    }

    static void fill(Connection c, SqliteSql.Schema schema) throws SQLException {
        try (var tables = insert(c, "TABLES", 4); var views = insert(c, "VIEWS", 3);
             var columns = insert(c, "COLUMNS", 9); var constraints = insert(c, "TABLE_CONSTRAINTS", 5);
             var usage = insert(c, "KEY_COLUMN_USAGE", 6); var references = insert(c, "REFERENTIAL_CONSTRAINTS", 3);
             var checks = insert(c, "CHECK_CONSTRAINTS", 3); var indexes = insert(c, "INDEXES", 4);
             var indexed = insert(c, "INDEX_COLUMNS", 5); Statement s = c.createStatement()) {
            var relations = new java.util.LinkedHashMap<String, String>();
            try (var rows = s.executeQuery("SELECT name, type, sql FROM sqlite_master"
                + " WHERE type IN ('table', 'view') AND name NOT LIKE 'INFORMATION_SCHEMA_%'"
                + " AND name NOT LIKE 'sqlite_%'")) {
                while (rows.next()) {
                    String name = upper(rows.getString(1));
                    boolean view = rows.getString(2).equals("view");
                    relations.put(name, rows.getString(1));
                    add(tables, "PUBLIC", name, view ? "VIEW" : "BASE TABLE", schema.comments().get("TABLE " + name) != null
                        ? schema.comments().get("TABLE " + name) : schema.comments().get("VIEW " + name));
                    if (view) {
                        String sql = rows.getString(3);
                        add(views, "PUBLIC", name, sql.substring(sql.indexOf(" AS") + 3).strip());
                    }
                }
            }
            for (var relation : relations.entrySet()) {
                String name = relation.getKey();
                var table = schema.tables().get(name);
                var key = new HashSet<String>();
                if (table != null) {
                    key.addAll(table.primaryKey);
                }
                try (var rows = s.executeQuery("PRAGMA table_xinfo(\"" + relation.getValue() + "\")")) {
                    int ordinal = 1;
                    while (rows.next()) {
                        String column = rows.getString("name").toLowerCase(Locale.ROOT);
                        String generated = table == null ? null : table.generated.get(column);
                        add(columns, "PUBLIC", name, upper(column), ordinal++, table == null ? viewType(name, column) : type(rows.getString("type")),
                            rows.getInt("notnull") == 1 || key.contains(column) ? "NO" : "YES",
                            generated == null ? "NEVER" : "ALWAYS", generated,
                            schema.comments().get("COLUMN " + name + "." + upper(column)));
                    }
                }
                if (table == null) {
                    continue;
                }
                var names = new java.util.LinkedHashMap<String, String>();
                try (var rows = s.executeQuery("PRAGMA index_list(\"" + relation.getValue() + "\")")) {
                    while (rows.next()) {
                        names.put(rows.getString("name"), switch (rows.getString("origin")) {
                            case "pk" -> "PRIMARY KEY";
                            case "u" -> "UNIQUE INDEX";
                            default -> "INDEX";
                        });
                    }
                }
                for (var index : names.entrySet()) {
                    add(indexes, "PUBLIC", name, upper(index.getKey()), index.getValue());
                    try (var rows = s.executeQuery("PRAGMA index_info(\"" + index.getKey() + "\")")) {
                        while (rows.next()) {
                            if (rows.getString("name") != null) {
                                add(indexed, "PUBLIC", name, upper(index.getKey()), upper(rows.getString("name")),
                                    rows.getInt("seqno") + 1);
                            }
                        }
                    }
                }
                if (!table.primaryKey.isEmpty()) {
                    key(constraints, usage, name, name + "__PK", "PRIMARY KEY", table.primaryKey);
                }
                for (int i = 0; i < table.uniques.size(); i++) {
                    key(constraints, usage, name, name + "__UQ" + i, "UNIQUE", table.uniques.get(i));
                }
                for (int i = 0; i < table.foreignKeys.size(); i++) {
                    var foreign = table.foreignKeys.get(i);
                    key(constraints, usage, name, name + "__FK" + i, "FOREIGN KEY", foreign.columns());
                    add(references, "PUBLIC", name + "__FK" + i, referenced(schema.tables(), foreign));
                }
                int check = 0;
                for (String clause : table.checks()) {
                    add(constraints, "PUBLIC", name, name + "__CK" + check, "CHECK", "PUBLIC");
                    add(checks, "PUBLIC", name + "__CK" + check++, clause);
                }
            }
            for (var batch : List.of(tables, views, columns, constraints, usage, references, checks, indexes, indexed)) {
                batch.executeBatch();
            }
        }
    }

    private static String referenced(Map<String, SqliteSql.Table> tables, SqliteSql.ForeignKey foreign) {
        var parent = tables.get(foreign.parent());
        var columns = foreign.parentColumns().isEmpty() ? parent.primaryKey : foreign.parentColumns();
        if (new HashSet<>(parent.primaryKey).equals(new HashSet<>(columns))) {
            return foreign.parent() + "__PK";
        }
        for (int i = 0; i < parent.uniques.size(); i++) {
            if (new HashSet<>(parent.uniques.get(i)).equals(new HashSet<>(columns))) {
                return foreign.parent() + "__UQ" + i;
            }
        }
        throw new IllegalStateException("no key of " + foreign.parent() + " over " + columns);
    }

    private static void key(PreparedStatement constraints, PreparedStatement usage, String table, String name,
                            String type, List<String> columns) throws SQLException {
        add(constraints, "PUBLIC", table, name, type, "PUBLIC");
        for (int i = 0; i < columns.size(); i++) {
            add(usage, "PUBLIC", table, name, upper(columns.get(i)), i + 1, "PUBLIC");
        }
    }

    /** A view's column has no type in SQLite, so it takes the one the generated tables give it. */
    private static String viewType(String view, String column) {
        var table = no.sikt.graphitron.model.Public.PUBLIC.getTable(view);
        var field = table == null ? null : table.field(upper(column));
        return field == null ? "CHARACTER VARYING" : type(field.getDataType().getTypeName());
    }

    private static String type(String declared) {
        String type = declared.toUpperCase(Locale.ROOT).replace(" GENERATED ALWAYS", "").strip();
        return switch (type) {
            case "VARCHAR", "TEXT", "" -> "CHARACTER VARYING";
            case "CHAR(1)" -> "CHARACTER";
            case "INT" -> "INTEGER";
            default -> type;
        };
    }

    private static PreparedStatement insert(Connection c, String table, int columns) throws SQLException {
        return c.prepareStatement("INSERT INTO INFORMATION_SCHEMA_" + table + " VALUES (?"
            + ", ?".repeat(columns - 1) + ")");
    }

    private static void add(PreparedStatement statement, Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
        statement.addBatch();
    }
}
