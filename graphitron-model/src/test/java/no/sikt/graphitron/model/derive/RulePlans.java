package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.test.SchemaCatalog;
import org.jooq.DSLContext;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What H2 plans for each rule, a view or a file, as its stage reads it, filtered to one graph, and the lookups in
 * those plans that read a whole partition per row.
 *
 * <p>A plan prints each table it reads on a {@code FROM} or {@code JOIN} line, followed by a comment
 * naming how: {@code tableScan}, or an index with the columns the lookup binds. Every table carries
 * an index leading with {@code graph_name} or {@code source_name}, its primary key or the key into its
 * partition, so a lookup whose own index is missing does not scan: it probes that index with the
 * partition alone bound, which on a store holding one graph reads the whole table, once for every row
 * of whatever drives it. That is the shape every capture-time regression on sis has had.
 */
final class RulePlans {

    private RulePlans() {}

    /** One lookup that reads a partition per row: the rule it sits in, the table, and how. */
    record PartitionRead(String rule, String table, String how) {}

    private static final Set<String> PARTITION = Set.of("GRAPH_NAME", "SOURCE_NAME");
    private static final Pattern ITEM = Pattern.compile("(?:FROM|JOIN) \"?(?:PUBLIC\"?\\.\"?)?(\\w+)\"?");
    private static final Pattern ACCESS = Pattern.compile("/\\* PUBLIC\\.(\\w+?)(?:\\.(tableScan)| ?: (.*))$");
    private static final Pattern BOUND = Pattern.compile(
        "^\"?(\\w+)\"? (?:=|IN\\(|>=|<=|>|<|IS NOT DISTINCT FROM) ?(\"?\\w+\"?\\.\"?\\w+\"?)?");

    /**
     * Every rule a stage stores, by its name in upper case: each view whose name ends in
     * {@code _rule}, and each rule file a stage writes from, {@code <gatherer>/<stage>/<rule>.sql}
     * under {@link RuleText#ROOT}.
     */
    static List<String> rules(DSLContext dsl) {
        var rules = new ArrayList<>(dsl.fetch("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = 'PUBLIC' AND table_type = 'VIEW' AND table_name LIKE '%\\_RULE'
                 ORDER BY table_name""")
            .getValues(0, String.class));
        rules.addAll(FILES.keySet());
        return rules;
    }

    /** Each rule file by its rule's name in upper case, read off the classpath once. */
    private static final Map<String, String> FILES = files();

    private static Map<String, String> files() {
        var files = new java.util.TreeMap<String, String>();
        try {
            // Every classpath root holding the package, the test classes' among them, which hold none.
            var roots = RuleText.class.getClassLoader().getResources(RuleText.ROOT.substring(1));
            while (roots.hasMoreElements()) {
                var root = java.nio.file.Path.of(roots.nextElement().toURI());
                try (var walk = java.nio.file.Files.walk(root, 3)) {
                    walk.filter(f -> root.relativize(f).getNameCount() == 3 && f.toString().endsWith(".sql"))
                        .forEach(f -> {
                            var relative = root.relativize(f);
                            String rule = relative.getFileName().toString().replaceFirst("\\.sql$", "");
                            files.put(rule.toUpperCase(java.util.Locale.ROOT), RuleText.of(
                                relative.getName(0).toString(), relative.getName(1).toString(), rule));
                        });
                }
            }
        } catch (java.net.URISyntaxException | java.io.IOException e) {
            throw new IllegalStateException("the rule files under " + RuleText.ROOT + " could not be listed", e);
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("no rule file under " + RuleText.ROOT + " on the classpath");
        }
        return files;
    }

    /**
     * How many columns each unique index has, by name: a probe binding all of them is a key lookup,
     * and one binding fewer, or probing an index that is not unique, reads every row it matches. A
     * session's stage tables are no relation of the store, and an index the database named on one may
     * share its name with a relation's, so only base tables' indexes count.
     */
    static Map<String, Integer> keyWidths(DSLContext dsl) {
        var catalog = SchemaCatalog.of(dsl);
        var widths = new java.util.HashMap<String, Integer>();
        catalog.indexTypes().forEach((index, type) -> {
            String table = index.substring(0, index.indexOf('.'));
            if ((type.equals("PRIMARY KEY") || type.equals("UNIQUE INDEX"))
                    && "BASE TABLE".equals(catalog.tableTypes().get(table))) {
                widths.put(index.substring(index.indexOf('.') + 1), catalog.indexColumns().get(index).size());
            }
        });
        return widths;
    }

    /**
     * The plan for {@code rule} as its stage reads it, filtered to {@code graphName}: a view read
     * with the graph filter its stage adds, a file's text with the graph and an instant bound as its
     * stage binds them, and any further parameter, a depth, a hop or a stage, bound null: the plan
     * is the one the statement is prepared with, before any value is known.
     */
    static String plan(DSLContext dsl, String rule, String graphName) {
        var text = FILES.get(rule);
        if (text == null) {
            return dsl.fetchValue("EXPLAIN SELECT * FROM " + rule + " WHERE graph_name = ?", graphName)
                .toString();
        }
        return dsl.connectionResult(connection -> {
            try (var statement = connection.prepareStatement("EXPLAIN " + text)) {
                int parameters = statement.getParameterMetaData().getParameterCount();
                statement.setString(1, graphName);
                if (parameters > 1) {
                    statement.setTimestamp(2, java.sql.Timestamp.valueOf(java.time.LocalDateTime.now()));
                }
                for (int i = 3; i <= parameters; i++) {
                    statement.setObject(i, null);
                }
                try (var result = statement.executeQuery()) {
                    result.next();
                    return result.getString(1);
                }
            }
        });
    }

    /**
     * The lookups in {@code plan} that read a whole partition per row: a table scanned in a join, or
     * an index probed per row of another table with nothing but {@code graph_name} and
     * {@code source_name} bound, unless they are the whole of a unique index. A table driving its
     * block, its partition bound by the graph filter or not at all, is read once and is not one; nor
     * is a probe binding every column of a unique index, which is a key lookup.
     */
    static List<PartitionRead> partitionReads(String rule, String plan, Map<String, Integer> keyWidths) {
        var found = new ArrayList<PartitionRead>();
        String[] lines = plan.split("\n");
        for (int i = 1; i < lines.length; i++) {
            Matcher access = ACCESS.matcher(lines[i].trim());
            Matcher item = ITEM.matcher(lines[i - 1].trim());
            if (!access.find() || !item.find()) {
                continue;
            }
            String table = item.group(1);
            boolean join = lines[i - 1].contains("JOIN ");
            if (access.group(2) != null) {
                if (join) {
                    found.add(new PartitionRead(rule, table, "scanned in a join"));
                }
                continue;
            }
            var bound = new LinkedHashSet<String>();
            boolean perRow = false;
            for (String part : condition(lines, i, access.group(3)).split(" AND ")) {
                Matcher b = BOUND.matcher(part.trim());
                if (b.find()) {
                    bound.add(b.group(1));
                    perRow |= b.group(2) != null;
                }
            }
            boolean prefix = bound.size() < keyWidths.getOrDefault(access.group(1), Integer.MAX_VALUE);
            if ((join || perRow) && !bound.isEmpty() && PARTITION.containsAll(bound) && prefix) {
                found.add(new PartitionRead(rule, table, "probed by " + String.join(", ", bound)));
            }
        }
        return found;
    }

    /**
     * The lookups in {@code plan} that read a partition through an index bound on nothing but
     * {@code columns}, short of a unique index's whole width: per row or driving its block, since a
     * block driven from the wrong partition reads all of it once where the plan meant to seek a
     * handful of its rows. Which of those a rule means is a comparison between plans, not a property
     * of one: a rule enumerating a classpath's classes reads the partition in every plan.
     */
    static List<PartitionRead> prefixReads(String rule, String plan, Map<String, Integer> keyWidths,
                                           Set<String> columns) {
        var found = new ArrayList<PartitionRead>();
        String[] lines = plan.split("\n");
        for (int i = 1; i < lines.length; i++) {
            Matcher access = ACCESS.matcher(lines[i].trim());
            Matcher item = ITEM.matcher(lines[i - 1].trim());
            if (!access.find() || !item.find() || access.group(2) != null) {
                continue;
            }
            var bound = new LinkedHashSet<String>();
            for (String part : condition(lines, i, access.group(3)).split(" AND ")) {
                Matcher b = BOUND.matcher(part.trim());
                if (b.find()) {
                    bound.add(b.group(1));
                }
            }
            if (!bound.isEmpty() && columns.containsAll(bound)
                    && bound.size() < keyWidths.getOrDefault(access.group(1), Integer.MAX_VALUE)) {
                found.add(new PartitionRead(rule, item.group(1), "read by " + access.group(1)));
            }
        }
        return found;
    }

    /** An index condition, which H2 continues over lines of its own until the comment closes. */
    private static String condition(String[] lines, int at, String first) {
        var text = new StringBuilder(first);
        for (int k = at + 1; !text.toString().contains("*/") && k < lines.length; k++) {
            String more = lines[k].trim();
            if (more.startsWith("/*")) {
                break;
            }
            text.append(' ').append(more);
        }
        return text.toString().replace("*/", "").trim();
    }
}
