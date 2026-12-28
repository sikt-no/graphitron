import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;
import java.util.stream.Collectors;
import org.h2.command.dml.DataChangeStatement;
import org.h2.engine.SessionLocal;
import org.h2.expression.ExpressionColumn;
import org.h2.jdbc.JdbcConnection;
import org.h2.table.*;

/**
 * What the tests ran of the fact store's SQL: which rule files, with what yield, and what every
 * recorded statement reads and writes. H2 itself parses each statement over the store's own DDL, so
 * nothing here knows any SQL. Needs H2 and graphitron-store-functions on the classpath and the
 * {@code traces-*.tsv} files a run with {@code -Dgraphitron.statementCensus=<directory>} leaves.
 *
 * <pre>java -cp h2.jar:store-functions.jar Census.java traces-directory report.html</pre>
 */
public class Census {

    static final Path MODEL = Path.of("graphitron-model/src/main/resources/no/sikt/graphitron/model");

    record Trace(long executions, int rows, String origin, String site, String sql) {}
    record Rule(String stage, String name, String text, String key) {}
    /** What one statement reads, as relations and as {@code relation.column}, and the relation it writes. */
    record Lineage(String target, Set<String> relations, Set<String> columns) {}

    /** A statement's text as rules are matched by it: jOOQ casts what a rule's placeholders bind. */
    static String key(String sql) { return commented(sql.replaceAll("--[^\\n]*", " ")); }

    /** The same with its comments left in, as the cost records hold a statement, on one line. */
    static String commented(String sql) {
        String key = sql.replaceAll("\\?\\d+", "?").replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        for (String before = null; !key.equals(before); ) key = (before = key).replaceAll("cast\\(\\?as\\w+(\\(\\d+\\))?\\)", "?");
        return key;
    }

    static String unstaged(String name) {
        return name.toLowerCase(Locale.ROOT).replaceFirst("^stage_", "").replaceFirst("__.*$", "");
    }

    static final Map<Class<?>, List<Field>> FIELDS = new HashMap<>();

    static List<Field> fields(Class<?> type) {
        return FIELDS.computeIfAbsent(type, k -> {
            var out = new ArrayList<Field>();
            for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass()) for (var f : c.getDeclaredFields()) {
                String t = f.getType().getName();
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || t.startsWith("org.h2.engine")
                    || t.startsWith("org.h2.value") || t.startsWith("java.lang.S")) continue;
                f.setAccessible(true);
                out.add(f);
            }
            return out;
        });
    }

    static Lineage lineage(SessionLocal session, String sql) throws Exception {
        var prepared = session.prepare(sql);
        String target = prepared instanceof DataChangeStatement d ? unstaged(d.getTable().getName()) : null;
        var relations = new TreeSet<String>();
        var columns = new TreeSet<String>();
        var seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var todo = new ArrayDeque<Object>(List.of(prepared));
        while (!todo.isEmpty()) {
            Object o = todo.poll();
            if (!seen.add(o) || o instanceof Column) continue;
            if (o instanceof Object[] a) { for (var x : a) if (x != null) todo.add(x); continue; }
            if (o instanceof Collection<?> c) { for (var x : c) if (x != null) todo.add(x); continue; }
            if (o instanceof ExpressionColumn e && e.getColumn() != null && stored(e.getColumn().getTable())) {
                columns.add(unstaged(e.getColumn().getTable().getName()) + "." + e.getColumn().getName().toLowerCase(Locale.ROOT));
            }
            if (o instanceof Table t && stored(t)) { relations.add(unstaged(t.getName())); continue; }
            String n = o.getClass().getName();
            if (!n.startsWith("org.h2.command.") && !n.startsWith("org.h2.expression.") && !n.startsWith("org.h2.table.")) continue;
            for (var f : fields(o.getClass())) { var v = f.get(o); if (v != null) todo.add(v); }
        }
        if (target != null) relations.remove(target);
        return new Lineage(target, relations, columns);
    }

    static boolean stored(Table t) { return t != null && !(t instanceof DerivedTable) && !(t instanceof CTE) && !(t instanceof FunctionTable) && !(t instanceof DualTable) && !(t instanceof RangeTable); }

    static String weight(long[] w) { return w == null ? "" : " [joins " + w[0] + ", plan weight " + w[1] + "]"; }

    static String deadOf(List<String> dead, Rule r) {
        String arms = dead.stream().filter(d -> d.startsWith(r.stage() + "/" + r.name() + " arm ")).map(d -> d.substring(d.indexOf(" arm ") + 5)).collect(Collectors.joining(", "));
        return arms.isEmpty() ? "" : ", never a row from arm " + arms;
    }

    static String html(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }

    public static void main(String[] args) throws Exception {
        var traces = new ArrayList<Trace>();
        try (var files = Files.list(Path.of(args[0]))) {
            for (var f : files.filter(p -> p.getFileName().toString().startsWith("traces-")).toList()) for (var line : Files.readAllLines(f)) {
                var c = line.split("\t", 5);
                traces.add(new Trace(Long.parseLong(c[0]), Integer.parseInt(c[1]), c[2], c[3], c[4]));
            }
        }
        var rules = new ArrayList<Rule>();
        try (var files = Files.walk(MODEL)) {
            for (var f : files.filter(p -> p.toString().endsWith("_rule.sql")).sorted().toList()) {
                String text = Files.readString(f).strip();
                rules.add(new Rule(MODEL.relativize(f.getParent()).toString(), f.getFileName().toString().replace(".sql", ""), text, key(text)));
            }
        }
        // Each arm of a union: 1 where it yielded in any module's run, 0 where it never did, -1 unasked.
        var arms = new TreeMap<String, TreeMap<Integer, Integer>>();
        try (var files = Files.list(Path.of(args[0]))) {
            for (var f : files.filter(p -> p.getFileName().toString().startsWith("arms-")).toList()) for (var line : Files.readAllLines(f)) {
                var c = line.split("\t", 4);
                arms.computeIfAbsent(c[0], k -> new TreeMap<>()).merge(Integer.parseInt(c[1]), Integer.parseInt(c[2]), Math::max);
            }
        }
        // What ViewComplexityTest measured of each arm, on every build of graphitron-model: its arms count from 0.
        var weights = new HashMap<String, TreeMap<Integer, long[]>>();
        var measured = Path.of("graphitron-model/target/view-complexity/arms.tsv");
        if (Files.exists(measured)) for (var line : Files.readAllLines(measured).stream().skip(1).toList()) {
            var c = line.split("\t", -1);
            weights.computeIfAbsent(c[0].replaceFirst(".*[/ .]", ""), k -> new TreeMap<>()).put(Integer.parseInt(c[1]) + 1, new long[] {Long.parseLong(c[4]), Long.parseLong(c[8])});
        }
        var dead = new ArrayList<String>();
        arms.forEach((rule, yields) -> yields.forEach((arm, y) -> { if (y < 1) dead.add(rule + " arm " + arm + " of " + yields.size() + (y < 0 ? " (could not be asked)" : "")
            + weight(weights.getOrDefault(rule.replaceFirst(".*/", ""), new TreeMap<>()).get(arm))); }));
        // Which rules ran, by their text inside a statement main code sent.
        var main = traces.stream().filter(t -> t.origin().equals("main")).toList();
        var byText = new HashMap<String, int[]>();
        for (var t : main) byText.merge(key(t.sql()), new int[] {(int) t.executions(), t.rows()}, (a, b) -> new int[] {a[0] + b[0], Math.max(a[1], b[1])});
        var ran = new TreeMap<String, int[]>();
        rules.parallelStream().forEach(r -> {
            int[] sum = null;
            for (var e : byText.entrySet()) if (e.getKey().contains(r.key())) sum = sum == null ? e.getValue().clone() : new int[] {sum[0] + e.getValue()[0], Math.max(sum[1], e.getValue()[1])};
            if (sum != null) synchronized (ran) { ran.put(r.name(), sum); }
        });
        var never = rules.stream().filter(r -> !ran.containsKey(r.name())).toList();
        var empty = rules.stream().filter(r -> ran.containsKey(r.name()) && ran.get(r.name())[1] == 0).toList();
        System.out.printf("%d rules: %d ran with rows, %d ran and never yielded one, %d never ran%n", rules.size(), rules.size() - never.size() - empty.size(), empty.size(), never.size());
        empty.forEach(r -> System.out.println("  \u001b[33mno rows\u001b[0m   " + r.stage() + "/" + r.name()));
        never.forEach(r -> System.out.println("  \u001b[31mnever ran\u001b[0m " + r.stage() + "/" + r.name()));

        System.out.printf("%d union arms in %d rules, %d never yielded a row%n", arms.values().stream().mapToInt(Map::size).sum(), arms.size(), dead.size());
        dead.forEach(a -> System.out.println("  \u001b[33mdead arm\u001b[0m  " + a));

        // What planning and running each rule cost under test, beside what its text says it should.
        var cost = new HashMap<String, double[]>();
        try (var files = Files.list(Path.of(args[0]))) {
            for (var f : files.filter(p -> p.getFileName().toString().startsWith("prepares-")).toList()) for (var line : Files.readAllLines(f)) {
                var c = line.split("\t", 8);
                if (c[0].equals("main")) cost.merge(commented(c[7]), new double[] {Double.parseDouble(c[4]), Double.parseDouble(c[5]), Double.parseDouble(c[1]), Double.parseDouble(c[6])}, (a, b) -> new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3]});
            }
        }
        var table = new ArrayList<String>(List.of("rule\tmaxInputs\tplanWeight\tcoldPlanMs\trunMs\truns"));
        rules.parallelStream().forEach(r -> {
            var sum = new double[4];
            String text = commented(r.text());
            cost.forEach((sql, c) -> { if (sql.contains(text)) for (int i = 0; i < 4; i++) sum[i] += c[i]; });
            var w = weights.getOrDefault(r.name(), new TreeMap<>()).values();
            synchronized (table) { table.add(r.name() + "\t" + w.stream().mapToLong(x -> x[0]).max().orElse(0) + "\t" + w.stream().mapToLong(x -> x[1]).sum() + "\t"
                + String.format(Locale.ROOT, "%.2f\t%.3f\t%.0f", sum[0] == 0 ? 0 : sum[1] / sum[0], sum[2] == 0 ? 0 : sum[3] / sum[2], sum[2])); }
        });
        Files.write(Path.of(args[1] + ".cost.tsv"), table);

        var connection = DriverManager.getConnection("jdbc:h2:mem:census");
        try (var st = connection.createStatement()) {
            var script = new org.h2.util.ScriptReader(new StringReader(Files.readString(MODEL.resolve("graphitron-model.sql"))));
            for (String s; (s = script.readStatement()) != null; ) if (!s.isBlank()) st.execute(s);
            for (var s : main.stream().map(Trace::sql).filter(s -> s.toLowerCase(Locale.ROOT).startsWith("create local temporary")).collect(Collectors.toCollection(TreeSet::new))) st.execute(s);
        }
        var session = (SessionLocal) connection.unwrap(JdbcConnection.class).getSession();
        int ok = 0;
        var failed = new TreeMap<String, Integer>();
        var edges = new TreeSet<String>();
        var reads = new TreeSet<String>();
        var readers = new TreeMap<String, Set<String>>();
        var statements = main.stream().collect(Collectors.groupingBy(Trace::sql, TreeMap::new, Collectors.mapping(Trace::site, Collectors.toCollection(TreeSet::new))));
        for (var s : statements.entrySet()) {
            if (!s.getKey().toLowerCase(Locale.ROOT).matches("(insert|merge|update|delete|select|with|\\().*")) continue;
            try {
                var l = lineage(session, s.getKey());
                ok++;
                reads.addAll(l.relations());
                if (l.target() != null) l.relations().forEach(r -> edges.add(r + " " + l.target()));
                else l.columns().forEach(c -> readers.computeIfAbsent(c, k -> new TreeSet<>()).addAll(s.getValue()));
            } catch (Exception | StackOverflowError e) {
                failed.merge(String.valueOf(e.getMessage()).replaceAll("\"[^\"]*\"", "…").lines().findFirst().orElse("").replaceAll("^(.{90}).*", "$1"), 1, Integer::sum);
            }
        }
        System.out.printf("%d distinct statements read by H2, %d refused %s%n%d written-from links, %d columns read by a query%n", ok, failed.values().stream().mapToInt(i -> i).sum(), failed, edges.size(), readers.size());
        var unread = new ArrayList<String>();
        try (var rs = connection.createStatement().executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE LIKE '%TABLE%' ORDER BY 1")) {
            while (rs.next()) { String t = rs.getString(1).toLowerCase(Locale.ROOT); if (!reads.contains(t)) unread.add(t); }
        }
        System.out.printf("%d tables no statement of main code reads%n", unread.size());
        unread.forEach(t -> System.out.println("  unread    " + t));
        Files.write(Path.of(args[1] + ".edges"), edges);
        Files.write(Path.of(args[1] + ".readers"), readers.entrySet().stream().map(e -> e.getKey() + "\t" + String.join(", ", e.getValue())).toList());

        var page = new StringBuilder("<!doctype html><meta charset=utf-8><title>Rule coverage</title><style>:root{color-scheme:light dark}body{font:15px system-ui;margin:2rem auto;max-width:70rem;padding:0 1rem}"
            + "summary{cursor:pointer;padding:.25rem .6rem;border-left:.5rem solid;margin:2px 0}pre{overflow:auto;font-size:13px;margin:.3rem 0 .8rem 1.4rem}.r{border-color:#c62828;background:#c6282822}.g{border-color:#2e7d32}.y{border-color:#f9a825;background:#f9a82522}h2{font-size:1rem;margin:1.4rem 0 .3rem}</style>");
        page.append("<h1>Rule coverage</h1><p>").append(never.size()).append(" never ran (red), ").append(empty.size()).append(" ran but never yielded a row, ").append(dead.size()).append(" union arms never yielded one (both yellow), ")
            .append(rules.size() - never.size() - empty.size()).append(" yielded rows (green).</p>");
        String stage = "";
        for (var r : rules) {
            if (!r.stage().equals(stage)) page.append("<h2>").append(stage = r.stage()).append("</h2>");
            int[] n = ran.get(r.name());
            page.append("<details class=x><summary class=").append(n == null ? "r" : n[1] == 0 || !deadOf(dead, r).isEmpty() ? "y" : "g").append('>').append(r.name()).append(" · ")
                .append(n == null ? "never ran" : n[0] + " runs, at most " + n[1] + " rows" + deadOf(dead, r)).append("</summary><pre>").append(html(r.text())).append("</pre></details>");
        }
        Files.writeString(Path.of(args[1]), page);
    }
}
