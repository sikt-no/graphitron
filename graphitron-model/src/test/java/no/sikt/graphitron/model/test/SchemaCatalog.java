package no.sikt.graphitron.model.test;

import org.jooq.DSLContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The store schema's own catalog as a gate over the DDL reads it: its constraints, key columns,
 * columns, indexes and view definitions, each information schema table scanned once and on its own,
 * and joined here.
 *
 * <p>H2 answers a plain scan of one of its information schema tables in milliseconds and a join
 * between two of them in seconds, rebuilding the inner table for each outer row; over this
 * schema's thousand relations a gate written as a join spent most of its time there. So nothing
 * here joins in SQL. Every name is upper case, as the catalog spells it.
 */
public final class SchemaCatalog {

    /** A foreign key: the relation declaring it, its columns, and the relation it references. */
    public record ForeignKey(String table, String name, Set<String> columns, String referenced) {}

    private final Map<String, String> tableTypes = new TreeMap<>();
    private final Map<String, List<String>> columns = new TreeMap<>();
    private final Map<String, Set<String>> primaryKeys = new TreeMap<>();
    private final Map<String, List<ForeignKey>> foreignKeys = new TreeMap<>();
    private final Map<String, Set<String>> indexColumns = new TreeMap<>();
    private final Map<String, String> indexTypes = new TreeMap<>();
    private final Map<String, List<String>> checks = new TreeMap<>();
    private final Map<String, String> viewDefinitions = new TreeMap<>();

    private SchemaCatalog() {}

    /** The {@code PUBLIC} schema's catalog as {@code dsl} sees it now. */
    public static SchemaCatalog of(DSLContext dsl) {
        var catalog = new SchemaCatalog();
        dsl.fetch("SELECT table_name, table_type FROM information_schema.tables WHERE table_schema = 'PUBLIC'")
            .forEach(row -> catalog.tableTypes.put(row.get(0, String.class), row.get(1, String.class)));
        dsl.fetch("""
                SELECT table_name, column_name FROM information_schema.columns
                 WHERE table_schema = 'PUBLIC' ORDER BY table_name, ordinal_position""")
            .forEach(row -> catalog.columns.computeIfAbsent(row.get(0, String.class), t -> new ArrayList<>())
                .add(row.get(1, String.class)));
        var constraintTables = new HashMap<String, String>();
        var constraintTypes = new HashMap<String, String>();
        dsl.fetch("""
                SELECT constraint_name, table_name, constraint_type FROM information_schema.table_constraints
                 WHERE table_schema = 'PUBLIC'""")
            .forEach(row -> {
                constraintTables.put(row.get(0, String.class), row.get(1, String.class));
                constraintTypes.put(row.get(0, String.class), row.get(2, String.class));
            });
        var keyColumns = new HashMap<String, Set<String>>();
        dsl.fetch("""
                SELECT constraint_name, column_name FROM information_schema.key_column_usage
                 WHERE constraint_schema = 'PUBLIC'""")
            .forEach(row -> keyColumns.computeIfAbsent(row.get(0, String.class), c -> new TreeSet<>())
                .add(row.get(1, String.class)));
        var referenced = new HashMap<String, String>();
        dsl.fetch("""
                SELECT constraint_name, unique_constraint_name FROM information_schema.referential_constraints
                 WHERE constraint_schema = 'PUBLIC'""")
            .forEach(row -> referenced.put(row.get(0, String.class), row.get(1, String.class)));
        var clauses = new HashMap<String, String>();
        dsl.fetch("""
                SELECT constraint_name, check_clause FROM information_schema.check_constraints
                 WHERE constraint_schema = 'PUBLIC'""")
            .forEach(row -> clauses.put(row.get(0, String.class), row.get(1, String.class)));
        constraintTypes.forEach((constraint, type) -> {
            String table = constraintTables.get(constraint);
            var keyed = keyColumns.getOrDefault(constraint, Set.of());
            switch (type) {
                case "PRIMARY KEY" -> catalog.primaryKeys.put(table, keyed);
                case "FOREIGN KEY" -> catalog.foreignKeys.computeIfAbsent(table, t -> new ArrayList<>())
                    .add(new ForeignKey(table, constraint, keyed, constraintTables.get(referenced.get(constraint))));
                case "CHECK" -> {
                    if (clauses.containsKey(constraint)) {
                        catalog.checks.computeIfAbsent(table, t -> new ArrayList<>()).add(clauses.get(constraint));
                    }
                }
                default -> { }
            }
        });
        dsl.fetch("""
                SELECT table_name, index_name, index_type_name FROM information_schema.indexes
                 WHERE index_schema = 'PUBLIC'""")
            .forEach(row -> {
                String index = row.get(0, String.class) + "." + row.get(1, String.class);
                catalog.indexColumns.put(index, new TreeSet<>());
                catalog.indexTypes.put(index, row.get(2, String.class));
            });
        dsl.fetch("""
                SELECT table_name, index_name, column_name FROM information_schema.index_columns
                 WHERE index_schema = 'PUBLIC'""")
            .forEach(row -> catalog.indexColumns.computeIfAbsent(
                row.get(0, String.class) + "." + row.get(1, String.class), i -> new TreeSet<>())
                .add(row.get(2, String.class)));
        dsl.fetch("SELECT table_name, view_definition FROM information_schema.views WHERE table_schema = 'PUBLIC'")
            .forEach(row -> catalog.viewDefinitions.putIfAbsent(row.get(0, String.class), row.get(1, String.class)));
        return catalog;
    }

    /** Each relation's type, {@code BASE TABLE} or {@code VIEW}, by name. */
    public Map<String, String> tableTypes() {
        return tableTypes;
    }

    /** {@code table}'s columns in their order, none for a name the schema does not hold. */
    public List<String> columns(String table) {
        return columns.getOrDefault(upper(table), List.of());
    }

    /** The relations holding a column named {@code column}. */
    public Set<String> tablesWithColumn(String column) {
        var found = new TreeSet<String>();
        columns.forEach((table, names) -> {
            if (names.contains(column)) {
                found.add(table);
            }
        });
        return found;
    }

    /** {@code table}'s primary key columns, none where it has no primary key. */
    public Set<String> primaryKey(String table) {
        return primaryKeys.getOrDefault(upper(table), Set.of());
    }

    /** {@code table}'s foreign keys. */
    public List<ForeignKey> foreignKeys(String table) {
        return foreignKeys.getOrDefault(upper(table), List.of());
    }

    /** {@code table}'s check clauses. */
    public List<String> checks(String table) {
        return checks.getOrDefault(upper(table), List.of());
    }

    /** Each index as {@code TABLE.INDEX}, with its columns. */
    public Map<String, Set<String>> indexColumns() {
        return indexColumns;
    }

    /** Each index as {@code TABLE.INDEX}, with its type: {@code PRIMARY KEY}, {@code UNIQUE INDEX} and so on. */
    public Map<String, String> indexTypes() {
        return indexTypes;
    }

    /** {@code view}'s stored definition, null for a name that is no view. */
    public String viewDefinition(String view) {
        return viewDefinitions.get(upper(view));
    }

    private static String upper(String name) {
        return name.toUpperCase(Locale.ROOT);
    }
}
