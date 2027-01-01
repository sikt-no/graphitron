package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.StageRuleFiles.RuleFile;
import org.jooq.DSLContext;
import org.jooq.tools.StringUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Who writes and who reads one relation of the store, or one column of it, asked before changing it.
 * The command is in {@code .claude/skills/relation-lookup}; {@link #ask} is the same answer as rows.
 *
 * <p>No SQL is parsed here. {@link ViewReferences} says which rules and views read the relation. For
 * a column, a relation of the same name that lacks the column is put ahead of it, in a schema of its
 * own that the session looks in first, and each of those is prepared again: one the database then
 * refuses reads the column. A subquery can spell the column without a qualifier and, the column
 * gone, resolve it to a table outside the subquery; such a one still prepares, so any that spells
 * the column unqualified is listed as possible rather than left out. What reads the column only
 * through another view reads that view, and is found by asking about the view's own column.
 */
public final class RelationLookup {

    private static final String SHADOW = "relation_lookup";

    private static final String RESOURCES = "graphitron-model/src/main/resources";

    private static final String MODEL = "no/sikt/graphitron/model/";

    /** What jOOQ generates: the package's own classes, and the tables and records below it. */
    private static final Pattern GENERATED = Pattern.compile(MODEL + "([^/]+|tables/.+)");

    private RelationLookup() {}

    /**
     * The answer for one name.
     *
     * @param writers the owner and the stages that write it, a sentence each
     * @param readers the rules, by path, and the views that read it
     * @param possible those that read the relation and may read the column
     * @param broken rule files that name the relation and do not prepare as they stand
     * @param references the constraints and generated columns that use it
     * @param classes the Java classes that name it, by module
     * @param unread the modules the classes cannot speak for: not compiled, or changed since
     */
    public record Answer(
        String asked, List<String> writers, Set<String> readers, Set<String> possible, Set<String> broken,
        Set<String> references, Map<String, Set<String>> classes, Set<String> unread
    ) {

        /** The answer as the command prints it. */
        public String text() {
            var out = new StringBuilder(asked).append('\n');
            section(out, "Written by", writers);
            section(out, "Rules and views that read it", readers);
            section(out, "Possible: spells the column without saying whose it is", possible);
            section(out, "Broken: names the relation and does not prepare", broken);
            section(out, "Keys, checks and generated columns that use it", references);
            out.append("\nJava classes that name it (")
                .append(classes.values().stream().mapToInt(Set::size).sum()).append(")\n");
            classes.forEach((module, names) -> {
                out.append("  ").append(module).append('\n');
                names.forEach(name -> out.append("    ").append(name).append('\n'));
            });
            unread.forEach(line -> out.append("  Not read: ").append(line).append('\n'));
            out.append("\nNot seen: a name held in a string, a use in test sources, a column read only as part of *,")
                .append("\nand what reads it through another view: ask about that view's own column.\n");
            return out.toString();
        }

        private static void section(StringBuilder out, String title, Collection<String> lines) {
            if (!lines.isEmpty() || !title.contains(":")) {
                out.append('\n').append(title).append(" (").append(lines.size()).append(")\n");
                lines.forEach(line -> out.append("  ").append(line).append('\n'));
            }
        }
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.out.println("ask about one relation, or one column as relation.column");
            return;
        }
        try (var store = FactStores.inMemory()) {
            System.out.println(ask(store.dsl(), args[0]).text());
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    /**
     * The answer for {@code name}, a relation or {@code relation.column}, in any case.
     *
     * @throws IllegalArgumentException for a name the store does not hold
     */
    public static Answer ask(DSLContext dsl, String name) {
        Path root = repository();
        // A rule deleted since the last compile lies on in the classes directory.
        return ask(dsl, name, modules(root), StageRuleFiles.all().stream()
            .filter(file -> Files.exists(root.resolve(path(file)))).toList());
    }

    static Answer ask(DSLContext dsl, String name, List<Path> modules, List<RuleFile> files) {
        String[] parts = name.strip().toLowerCase(Locale.ROOT).split("\\.", 2);
        String relation = parts[0];
        String column = parts.length > 1 ? parts[1] : null;
        var columns = dsl.connectionResult(c -> columns(c, relation, column));

        var named = Pattern.compile("(?i)\\b" + relation + "\\b");
        var naming = files.stream().filter(file -> named.matcher(file.text()).find()).toList();
        var broken = new ArrayList<RuleFile>(naming);
        dsl.connection(c -> broken.removeIf(file -> prepares(c, file.text())));
        var sound = new ArrayList<>(naming);
        sound.removeAll(broken);
        var bodies = new TreeMap<String, String>();
        StageRuleFiles.withViews(dsl, sound, () -> {
            for (var file : sound) {
                if (ViewReferences.relationsReadBy(dsl, file.rule()).contains(relation)) {
                    bodies.put(path(file), file.text());
                }
            }
        });
        var views = dsl.connectionResult(c -> rows(c, """
            SELECT LOWER(table_name), view_definition FROM information_schema.views
            WHERE table_schema = 'PUBLIC' AND POSITION('"' || UPPER(?) || '"', view_definition) > 0
            """, relation));
        for (var view : views) {
            if (ViewReferences.relationsReadBy(dsl, view.get(0)).contains(relation)) {
                // A stored definition names its schema, which would reach past the one put ahead.
                bodies.put("view " + view.get(0), view.get(1).replace("\"PUBLIC\".", ""));
            }
        }

        var readers = new TreeSet<String>();
        var possible = new TreeSet<String>();
        if (column == null) {
            readers.addAll(bodies.keySet());
        } else {
            var bare = Pattern.compile("(?i)(?<![\\w.\"])(?<!\\bAS )" + column + "\\b");
            dsl.connection(c -> without(c, relation, column, columns, () -> bodies.forEach((reader, text) -> {
                if (!prepares(c, text)) {
                    readers.add(reader);
                } else if (bare.matcher(text.replaceAll("--[^\\n]*", "")).find()) {
                    possible.add(reader);
                }
            })));
        }

        var unread = new TreeSet<String>();
        return new Answer(column == null ? relation : relation + "." + column,
            dsl.connectionResult(c -> writers(c, relation)), readers, possible,
            broken.stream().map(RelationLookup::path).collect(Collectors.toCollection(TreeSet::new)),
            dsl.connectionResult(c -> references(c, relation, column)),
            classes(modules, relation, column, unread), unread);
    }

    /** The relation's columns as declared, both names having been found to exist. */
    private static List<String> columns(Connection c, String relation, String column) throws SQLException {
        var columns = first(rows(c, """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = 'PUBLIC' AND table_name = UPPER(?) ORDER BY ordinal_position
            """, relation));
        if (columns.isEmpty()) {
            throw unknown("relation", relation, first(rows(c, """
                SELECT LOWER(table_name) FROM information_schema.tables
                WHERE table_schema = 'PUBLIC' AND POSITION(UPPER(?), table_name) > 0 ORDER BY table_name
                """, relation)));
        }
        if (column != null && columns.stream().noneMatch(column::equalsIgnoreCase)) {
            throw unknown("column", relation + "." + column, columns.stream()
                .map(held -> held.toLowerCase(Locale.ROOT)).filter(held -> held.contains(column)).toList());
        }
        return columns;
    }

    /** The refusal of a name the store does not hold, naming those that contain it. */
    private static IllegalArgumentException unknown(String what, String name, List<String> similar) {
        return new IllegalArgumentException("the store has no " + what + " " + name
            + (similar.isEmpty() ? "" : "; those containing it: " + String.join(", ", similar)));
    }

    /**
     * Runs {@code body} on a session that finds {@code relation} without {@code column}, and leaves
     * the store's own schema untouched throughout.
     */
    private static void without(
        Connection c, String relation, String column, List<String> columns, Runnable body
    ) throws SQLException {
        execute(c, "CREATE SCHEMA " + SHADOW);
        try {
            execute(c, "CREATE VIEW " + SHADOW + "." + relation + " AS SELECT " + columns.stream()
                .map(held -> held.equalsIgnoreCase(column) ? "1 AS \"(asked for)\"" : '"' + held + '"')
                .collect(Collectors.joining(", ")) + " FROM public." + relation);
            execute(c, "SET SCHEMA " + SHADOW);
            execute(c, "SET SCHEMA_SEARCH_PATH " + SHADOW + ", public");
            body.run();
        } finally {
            execute(c, "SET SCHEMA public");
            execute(c, "SET SCHEMA_SEARCH_PATH public");
            execute(c, "DROP SCHEMA " + SHADOW + " CASCADE");
        }
    }

    private static List<String> writers(Connection c, String relation) throws SQLException {
        var writers = new ArrayList<String>();
        boolean view = !rows(c, """
            SELECT 1 FROM information_schema.views WHERE table_schema = 'PUBLIC' AND table_name = UPPER(?)
            """, relation).isEmpty();
        var declared = rows(c, """
            SELECT r.owner_name, g.gatherer_class, r.grain_text
            FROM meta_relation r JOIN meta_gatherer g ON g.gatherer_name = r.owner_name
            WHERE r.relation_name = ?
            """, relation);
        for (var row : declared) {
            writers.add("owner " + row.get(0) + " (" + row.get(1) + "): " + row.get(2));
        }
        if (declared.isEmpty()) {
            writers.add("no owner is declared in meta_relation");
        }
        if (view) {
            writers.add("a view, so nothing writes it: its definition is in graphitron-model.sql");
        } else if (relation.startsWith("meta_")) {
            writers.add("filled by graphitron-model.sql itself");
        } else {
            for (var row : rows(c, """
                SELECT s.gatherer_name, s.stage_name, s.stage_class
                FROM meta_stage_write w JOIN meta_stage s ON s.stage_name = w.stage_name
                WHERE w.relation_name = ? ORDER BY s.gatherer_name, s.position
                """, relation)) {
                writers.add("stage " + row.get(0) + "/" + row.get(1) + " (" + row.get(2) + ")");
            }
            writers.add("the owner's own capture may write it too, which no row states");
        }
        return writers;
    }

    private static Set<String> references(Connection c, String relation, String column) throws SQLException {
        var references = new TreeSet<String>();
        for (var row : rows(c, """
            SELECT DISTINCT LOWER(t.constraint_type), LOWER(t.table_name), t.constraint_name, k.check_clause
            FROM information_schema.constraint_column_usage u
            JOIN information_schema.table_constraints t
              ON t.constraint_schema = u.constraint_schema AND t.constraint_name = u.constraint_name
            LEFT JOIN information_schema.check_constraints k
              ON k.constraint_schema = u.constraint_schema AND k.constraint_name = u.constraint_name
            WHERE u.table_schema = 'PUBLIC' AND u.table_name = UPPER(?1)
              AND (u.column_name = UPPER(?2) OR ?2 IS NULL AND t.table_name <> UPPER(?1))
            """, relation, column)) {
            String detail = row.get(3) != null
                ? row.get(3).replaceAll("\\s+", " ")
                : String.join(", ", first(rows(c, """
                    SELECT LOWER(column_name) FROM information_schema.key_column_usage
                    WHERE constraint_schema = 'PUBLIC' AND constraint_name = ? ORDER BY ordinal_position
                    """, row.get(2))));
            references.add(row.get(0) + " of " + row.get(1) + " (" + detail + ")"
                + (row.get(0).equals("foreign key") ? " to " + String.join(", ", first(rows(c, """
                    SELECT LOWER(t.table_name) FROM information_schema.referential_constraints r
                    JOIN information_schema.table_constraints t
                      ON t.constraint_schema = r.unique_constraint_schema
                     AND t.constraint_name = r.unique_constraint_name
                    WHERE r.constraint_schema = 'PUBLIC' AND r.constraint_name = ?
                    """, row.get(2)))) : ""));
        }
        if (column != null) {
            first(rows(c, """
                SELECT LOWER(column_name) FROM information_schema.columns
                WHERE table_schema = 'PUBLIC' AND table_name = UPPER(?)
                  AND POSITION('"' || UPPER(?) || '"', generation_expression) > 0
                """, relation, column)).forEach(generated -> references.add("generated column " + generated));
        }
        return references;
    }

    /**
     * The classes, by module, whose constant pool names what jOOQ generated for the relation or the
     * column. A class that holds the name in a string alone is not among them.
     */
    private static Map<String, Set<String>> classes(
        List<Path> modules, String relation, String column, Set<String> unread
    ) {
        var found = new TreeMap<String, Set<String>>();
        try {
            for (Path module : modules) {
                String name = module.getFileName().toString();
                var compiled = files(module.resolve("target/classes"), ".class");
                if (compiled.isEmpty()) {
                    unread.add(name + " is not compiled");
                    continue;
                }
                if (newest(files(module.resolve("src/main/java"), ".java")) > newest(compiled)) {
                    unread.add(name + " has changed since it was compiled, and is read as it was then");
                }
                for (Path file : compiled) {
                    var read = ClassFile.of().parse(Files.readAllBytes(file));
                    String self = read.thisClass().asInternalName();
                    if (!GENERATED.matcher(self).matches() && names(read, relation, column)) {
                        found.computeIfAbsent(name, ignored -> new TreeSet<>())
                            .add(self.replace('/', '.').replaceFirst("\\$.*", ""));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return found;
    }

    private static boolean names(ClassModel read, String relation, String column) {
        String type = StringUtils.toCamelCase(relation);
        String table = MODEL + "tables/" + type;
        String record = MODEL + "tables/records/" + type + "Record";
        for (var entry : read.constantPool()) {
            boolean names = switch (entry) {
                case ClassEntry used when column == null ->
                    used.asInternalName().equals(table) || used.asInternalName().equals(record);
                case MemberRefEntry used when column == null ->
                    used.owner().asInternalName().matches(MODEL + "(Tables|Public)")
                        && used.name().equalsString(relation.toUpperCase(Locale.ROOT));
                case MemberRefEntry used -> used.owner().asInternalName().equals(table)
                        && used.name().equalsString(column.toUpperCase(Locale.ROOT))
                    || used.owner().asInternalName().equals(record)
                        && used.name().stringValue().matches("[gs]et" + StringUtils.toCamelCase(column));
                default -> false;
            };
            if (names) {
                return true;
            }
        }
        return false;
    }

    /** The modules the root pom declares that have sources of their own. */
    private static List<Path> modules(Path root) {
        try {
            return Pattern.compile("<module>([^<]+)</module>").matcher(Files.readString(root.resolve("pom.xml")))
                .results().map(declared -> root.resolve(declared.group(1)))
                .filter(module -> Files.isDirectory(module.resolve("src/main/java"))).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> files(Path directory, String suffix) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            return walk.filter(file -> file.toString().endsWith(suffix)).toList();
        }
    }

    private static long newest(List<Path> files) throws IOException {
        long newest = 0;
        for (Path file : files) {
            newest = Math.max(newest, Files.getLastModifiedTime(file).toMillis());
        }
        return newest;
    }

    private static String path(RuleFile file) {
        return RESOURCES + RuleText.ROOT + file.gatherer() + "/" + file.stage() + "/" + file.rule() + ".sql";
    }

    /** The repository this module's classes were compiled in. */
    private static Path repository() {
        try {
            return Path.of(RuleText.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .resolve("../../..").normalize();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("this module's classes are not in a directory", e);
        }
    }

    private static boolean prepares(Connection c, String sql) {
        try {
            c.prepareStatement(sql).close();
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (var statement = c.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> first(List<List<String>> rows) {
        return rows.stream().map(List::getFirst).toList();
    }

    private static List<List<String>> rows(Connection c, String sql, String... values) throws SQLException {
        try (var statement = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i]);
            }
            var result = statement.executeQuery();
            var rows = new ArrayList<List<String>>();
            while (result.next()) {
                var row = new ArrayList<String>();
                for (int i = 1; i <= result.getMetaData().getColumnCount(); i++) {
                    row.add(result.getString(i));
                }
                rows.add(row);
            }
            return rows;
        }
    }
}
