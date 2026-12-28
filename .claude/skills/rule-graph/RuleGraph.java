import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Who writes and who reads a relation of the fact store, read from the working tree: the DDL, the rule
 * files and the Java that names the relations. Run it from anywhere in the repository; it builds nothing
 * and keeps no index, so it answers for the files as they are now.
 *
 * <pre>
 * java .claude/skills/rule-graph/RuleGraph.java graphitron_occurrence            who writes and reads it
 * java .claude/skills/rule-graph/RuleGraph.java graphitron_occurrence.kind       who reads one column
 * java .claude/skills/rule-graph/RuleGraph.java --impact graphitron_node         all that follows from it
 * java .claude/skills/rule-graph/RuleGraph.java --upstream graphitron_node       all it follows from
 * java .claude/skills/rule-graph/RuleGraph.java --path graphitron_node graphitron_fetcher   how one reaches the other
 * java .claude/skills/rule-graph/RuleGraph.java some_rule                        what one rule reads and writes
 * </pre>
 */
public class RuleGraph {

    static final String MODEL = "graphitron-model/src/main/resources/no/sikt/graphitron/model/";
    static final String DDL = MODEL + "graphitron-model.sql";

    /** One table or view: its columns in order, and for a view what its body reads. */
    record Relation(String name, boolean view, int line, List<String> columns, Reads reads, Set<String> references) {}
    /** What a query reads: its relations, and {@code relation.column} for the columns it names. */
    record Reads(Set<String> relations, Set<String> columns) {}
    /** One rule file; {@code target} is null where nothing gives one, and a guess unless {@code told}. */
    record Rule(String path, String stage, String name, String target, boolean told, Reads reads) {}
    /** One Java file: the relations it names, those of them it writes, and the columns it names. */
    record Source(String path, String module, Set<String> names, Set<String> writes, Set<String> columns, Set<String> reads, Set<List<String>> pairs) {}
    /** A step of the graph: {@code to} is written from {@code from} by the file {@code by} at {@code time}, -1 for a view, which runs as it is read. */
    record Edge(String from, String to, String by, int time) {}

    final Path root;
    final Map<String, Relation> relations = new TreeMap<>();
    final Map<String, String> comments = new HashMap<>();
    final Map<String, Set<String>> stagesWriting = new HashMap<>();
    final Map<String, String> owner = new HashMap<>();
    /** Each stage's gatherer and place in it, and the gatherers each gatherer may read. */
    final Map<String, List<String>> stages = new HashMap<>();
    final Map<String, Set<String>> upstream = new HashMap<>();
    final List<Rule> rules = new ArrayList<>();
    final List<Source> sources = new ArrayList<>();
    final List<Edge> edges = new ArrayList<>();

    RuleGraph(Path root) throws IOException {
        this.root = root;
        ddl(Files.readString(root.resolve(DDL)));
        java();
        ruleFiles();
        for (var rule : rules) if (rule.target() != null) rule.reads().relations().forEach(r -> edge(r, rule.target(), rule.path(), List.of(stage(rule.stage()))));
        for (var v : relations.values()) if (v.view()) v.reads().relations().forEach(r -> edge(r, v.name(), DDL + ":" + v.line(), List.of(-1)));
        for (var s : sources) if (s.module().equals("graphitron-model")) for (var pair : s.pairs()) {
            int first = written(pair.get(0)).stream().min(Integer::compare).orElse(0);
            edge(pair.get(0), pair.get(1), s.path(), written(pair.get(1)).stream().filter(t -> t >= first).toList());
        }
    }

    /**
     * When things run: a gatherer after those it is declared to read, its stages in their stated order
     * after its own capture. Every write and every step of the graph has such a time, so a chain is
     * followed only forwards: what the fortieth stage writes changes nothing the fifth derived.
     */
    int gatherer(String name) {
        return 1000 * (1 + upstream.getOrDefault(name, Set.of()).stream().mapToInt(u -> gatherer(u) / 1000).max().orElse(0));
    }

    int stage(String name) { return stages.containsKey(name) ? gatherer(stages.get(name).get(0)) + 1 + Integer.parseInt(stages.get(name).get(1)) : -1; }

    /** When {@code relation} is written: by each stage declared to, or by its owner's capture. */
    Set<Integer> written(String relation) {
        var at = stagesWriting.getOrDefault(relation, Set.of()).stream().map(this::stage).filter(t -> t >= 0).collect(Collectors.toCollection(TreeSet::new));
        if (at.isEmpty() && owner.containsKey(relation)) at.add(gatherer(owner.get(relation)));
        return at;
    }

    void edge(String from, String to, String by, Collection<Integer> times) { for (int t : times) edges.add(new Edge(from, to, by, t)); }

    // ---- reading the tree

    static final Pattern CREATE = Pattern.compile("^CREATE (TABLE|VIEW) (\\w+)", Pattern.MULTILINE);

    void ddl(String text) {
        var bodies = new LinkedHashMap<String, String>();
        var lines = new HashMap<String, Integer>();
        var views = new TreeSet<String>();
        var m = CREATE.matcher(text);
        while (m.find()) {
            String name = m.group(2).toLowerCase(Locale.ROOT);
            bodies.put(name, statement(text, m.end()));
            lines.put(name, 1 + (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count());
            if (m.group(1).equals("VIEW")) views.add(name);
        }
        // Tables first, so a view's columns resolve; a view over views needs them in order, which the DDL is in.
        for (var e : bodies.entrySet()) if (!views.contains(e.getKey())) table(e.getKey(), lines.get(e.getKey()), e.getValue());
        for (var name : bodies.keySet()) if (views.contains(name)) {
            var tokens = tokens(bodies.get(name));
            int at = 0;
            var columns = new ArrayList<String>();
            if (tokens.get(0).equals("(")) {
                at = closing(tokens, 0);
                for (int i = 1; i < at; i++) if (!tokens.get(i).equals(",")) columns.add(tokens.get(i));
                at++;
            }
            relations.put(name, new Relation(name, true, lines.get(name), columns, new Query(tokens.subList(at + 1, tokens.size())).read(), Set.of()));
        }
        var c = Pattern.compile("^COMMENT ON (?:TABLE|VIEW) (\\w+) IS\\s+'((?:[^']|'')*)'", Pattern.MULTILINE).matcher(text);
        while (c.find()) comments.put(c.group(1).toLowerCase(Locale.ROOT), c.group(2).replace("''", "'"));
        for (var row : rows(text, "meta_stage_write", 2)) stagesWriting.computeIfAbsent(row.get(1), k -> new TreeSet<>()).add(row.get(0));
        var stage = Pattern.compile("^\\s*\\('([a-z0-9-]+)', '([a-z-]+)', (\\d+), 'no\\.sikt", Pattern.MULTILINE).matcher(text);
        while (stage.find()) stages.put(stage.group(1), List.of(stage.group(2), stage.group(3)));
        for (var row : rows(text, "meta_gatherer_dependency", 2)) upstream.computeIfAbsent(row.get(0), k -> new TreeSet<>()).add(row.get(1));
        for (var row : rows(text, "meta_relation", 3)) owner.put(row.get(0), row.get(2));
    }

    void table(String name, int line, String body) {
        var tokens = tokens(body);
        var columns = new ArrayList<String>();
        var references = new TreeSet<String>();
        int depth = 0;
        boolean start = false;
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (start && depth == 1 && !Set.of("primary", "foreign", "unique", "check", "constraint").contains(t)) columns.add(t);
            start = false;
            if (t.equals("(")) start = ++depth == 1;
            else if (t.equals(")")) depth--;
            else if (t.equals(",")) start = depth == 1;
            else if (t.equals("references")) references.add(tokens.get(i + 1));
        }
        relations.put(name, new Relation(name, false, line, columns, null, references));
    }

    /** The leading {@code n} string literals of each row a roster's {@code INSERT INTO ... VALUES} states. */
    static List<List<String>> rows(String text, String table, int n) {
        var out = new ArrayList<List<String>>();
        var m = Pattern.compile("^INSERT INTO " + table + " VALUES", Pattern.MULTILINE).matcher(text);
        var row = Pattern.compile("^\\s*\\(" + "'([^']*)'".concat(",\\s*'([^']*)'".repeat(n - 1)), Pattern.MULTILINE);
        while (m.find()) {
            var r = row.matcher(statement(text, m.end()));
            while (r.find()) out.add(java.util.stream.IntStream.rangeClosed(1, n).mapToObj(r::group).toList());
        }
        return out;
    }

    /** From {@code from} to the semicolon ending the statement, past those in literals and comments. */
    static String statement(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') i = text.indexOf('\'', i + 1);
            else if (c == '-' && text.startsWith("--", i)) i = text.indexOf('\n', i);
            else if (c == ';') return text.substring(from, i);
        }
        return text.substring(from);
    }

    void ruleFiles() throws IOException {
        Path model = root.resolve(MODEL);
        try (Stream<Path> files = Files.walk(model)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".sql")).sorted().toList()) {
                var parts = model.relativize(file);
                if (parts.getNameCount() != 3) continue;
                String name = parts.getName(2).toString().replace(".sql", ""), stage = parts.getName(1).toString();
                var tokens = tokens(Files.readString(file));
                rules.add(new Rule(root.relativize(file).toString(), stage, name, target(name, stage, yields(tokens)), targets.getOrDefault(name, Set.of()).size() == 1 || relations.containsKey(name.replaceFirst("_rule$", "")) || name.endsWith("_entry_defect_rule"), new Query(tokens).read()));
            }
        }
    }

    /**
     * The relation a rule's rows go to: the one the Java call naming the rule is handed, or the one it is
     * named after; else a guess, {@link Rule#told} telling which: of what its stage is declared to write and
     * what its name starts with, the one whose columns are nearest those the rule yields.
     */
    String target(String rule, String stage, Collection<String> yields) {
        var called = targets.getOrDefault(rule, Set.of());
        if (called.size() == 1) return called.iterator().next();
        if (relations.containsKey(rule.replaceFirst("_rule$", ""))) return rule.replaceFirst("_rule$", "");
        if (rule.endsWith("_entry_defect_rule")) return "graphitron_entry_defect";
        if (stage.equals("lint-findings")) return "lint_finding_entry";
        var words = new TreeSet<>(List.of(rule.split("_")));
        return relations.keySet().stream().filter(t -> !relations.get(t).view())
            .filter(t -> called.isEmpty() ? stagesWriting.getOrDefault(t, Set.of()).contains(stage) || rule.startsWith(t + "_") : called.contains(t))
            .map(t -> Map.entry(t, likeness(t, yields) + 0.3 * Stream.of(t.split("_")).filter(words::contains).count() / t.split("_").length))
            .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    double likeness(String table, Collection<String> yields) {
        var all = new TreeSet<>(yields);
        all.addAll(relations.get(table).columns());
        return relations.get(table).columns().stream().filter(yields::contains).count() / (double) all.size();
    }

    /** The names of the columns a query yields: its last SELECT list's, every arm of a union yielding the same. */
    static Set<String> yields(List<String> t) {
        var out = new TreeSet<String>();
        int select = -1, depth = 0;
        for (int i = 0; i < t.size(); i++) { if (t.get(i).equals("(")) depth++; if (t.get(i).equals(")")) depth--; if (depth == 0 && t.get(i).equals("select")) select = i; }
        for (int i = select + 1; select >= 0 && i < t.size(); i++) {
            if (t.get(i).equals("(")) depth++; else if (t.get(i).equals(")")) depth--;
            if (depth == 0 && (t.get(i).equals(",") || t.get(i).equals("from"))) { out.add(t.get(i - 1)); if (t.get(i).equals("from")) break; }
        }
        return out;
    }

    /** What each rule's name is handed with in the Java: the relations its call names first. */
    final Map<String, Set<String>> targets = new HashMap<>();

    void java() throws IOException {
        var constant = Pattern.compile("(?<![\\w.])(?:Tables\\.)?([A-Z][A-Z0-9_]+)(?:\\.([A-Z][A-Z0-9_]*))?\\b");
        var alias = Pattern.compile("\\b(\\w+)\\s*=\\s*(?:Tables\\.)?([A-Z][A-Z0-9_]+)(?:\\.as\\([^)]*\\))?\\s*[;,)]");
        var write = Pattern.compile("(?:RuleText\\.(?:write|add|sweep|stage|fill|fillMerging|prune|merge|insert)\\(\\s*\\w+\\s*,|insertInto\\(|mergeInto\\(|deleteFrom\\(|\\.update\\(|truncate\\()\\s*(?:Tables\\.)?(\\w+)");
        var read = Pattern.compile("(?:\\b(?:from|[jJ]oin|select\\w*|fetch\\w*|exists|staged|with|leftJoin|innerJoin|crossJoin)\\()\\s*(?:RuleText\\.)?(?:staged\\()?\\s*(?:Tables\\.)?(\\w+)");
        try (Stream<Path> files = Files.walk(root)) {
            var java = files.filter(f -> f.toString().endsWith(".java")).filter(f -> {
                String p = "/" + root.relativize(f);
                return p.contains("/src/main/") && !p.contains("/target/") && !p.startsWith("/.");
            }).sorted().toList();
            for (Path file : java) {
                String text = Files.readString(file);
                if (!text.contains("graphitron.model.Tables")) continue;
                text = uncommented(text);
                var names = new TreeSet<String>();
                var columns = new TreeSet<String>();
                var writes = new TreeSet<String>();
                var reads = new TreeSet<String>();
                var aliases = new HashMap<String, Set<String>>();
                var a = alias.matcher(text);
                while (a.find()) if (relations.containsKey(low(a.group(2)))) aliases.computeIfAbsent(a.group(1), k -> new TreeSet<>()).add(low(a.group(2)));
                var c = constant.matcher(text);
                while (c.find()) if (relations.containsKey(low(c.group(1)))) {
                    names.add(low(c.group(1)));
                    if (c.group(2) != null) columns.add(low(c.group(1)) + "." + low(c.group(2)));
                }
                var q = Pattern.compile("\\b([a-z]\\w*)\\.([A-Z][A-Z0-9_]*)\\b").matcher(text);
                while (q.find()) for (var r : aliases.getOrDefault(q.group(1), Set.of())) columns.add(r + "." + low(q.group(2)));
                collect(write.matcher(text), aliases, writes);
                collect(read.matcher(text), aliases, reads);
                var call = Pattern.compile("RuleText\\.(?:write|add|stage|fill|fillMerging)\\(\\s*\\w+\\s*,\\s*(?:Tables\\.)?(\\w+)([^;]*);").matcher(text);
                while (call.find()) {
                    var into = new TreeSet<String>();
                    if (relations.containsKey(low(call.group(1)))) into.add(low(call.group(1))); else into.addAll(aliases.getOrDefault(call.group(1), Set.of()));
                    var named = Pattern.compile("\"(\\w+_rule)\"").matcher(call.group(2));
                    while (named.find()) if (!into.isEmpty()) targets.computeIfAbsent(named.group(1), k -> new TreeSet<>()).addAll(into);
                }
                // Each method's writes with what it and the methods it calls here read; the fields are every method's.
                var methods = methods(text);
                var pairs = new java.util.HashSet<List<String>>();
                for (var method : methods.entrySet()) {
                    var into = new TreeSet<String>();
                    collect(write.matcher(method.getValue()), aliases(alias, method.getValue()), into);
                    if (into.isEmpty()) continue;
                    var called = new TreeSet<>(Set.of(method.getKey()));
                    for (var todo = new ArrayDeque<>(called); !todo.isEmpty(); ) { String body = methods.get(todo.poll()); for (var other : methods.keySet()) if (!called.contains(other) && body.contains(other.split("#")[0] + "(")) { called.add(other); todo.add(other); } }
                    var from = new TreeSet<String>();
                    for (var one : called) { var n = constant.matcher(methods.get(one)); while (n.find()) if (relations.containsKey(low(n.group(1)))) from.add(low(n.group(1))); }
                    for (var f : from) for (var w : into) if (!f.equals(w)) pairs.add(List.of(f, w));
                }
                sources.add(new Source(root.relativize(file).toString(), root.relativize(file).getName(0).toString(), names, writes, columns, reads, pairs));
            }
        }
    }

    Map<String, Set<String>> aliases(Pattern alias, String text) {
        var out = new HashMap<String, Set<String>>();
        var a = alias.matcher(text);
        while (a.find()) if (relations.containsKey(low(a.group(2)))) out.computeIfAbsent(a.group(1), k -> new TreeSet<>()).add(low(a.group(2)));
        return out;
    }

    /** The class's members that have a body, by name and place. */
    static Map<String, String> methods(String java) {
        var out = new LinkedHashMap<String, String>();
        var head = Pattern.compile("(\\w+)\\s*\\([^;{}]*\\)\\s*(?:throws [\\w., ]+)?\\{").matcher(java);
        int at = 0;
        while (head.find(at)) {
            String before = java.substring(Math.max(0, head.start() - 200), head.start());
            at = head.end();
            if (!before.matches("[\\s\\S]*[\\w>\\]]\\s+") || before.matches("[\\s\\S]*\\b(new|return|else)\\s+")) continue;
            int depth = 0, end = head.end() - 1;
            for (; end < java.length(); end++) {
                char c = java.charAt(end);
                if (c == '"') { end = java.startsWith("\"\"\"", end) ? java.indexOf("\"\"\"", end + 3) + 2 : literal(java, end); continue; }
                if (c == '{') depth++;
                if (c == '}' && --depth == 0) break;
            }
            out.put(head.group(1) + "#" + head.start(), java.substring(head.start(), Math.min(end + 1, java.length())));
            at = Math.min(end + 1, java.length());
        }
        return out;
    }

    static int literal(String java, int open) {
        int i = open + 1;
        while (java.charAt(i) != '"') i += java.charAt(i) == '\\' ? 2 : 1;
        return i;
    }

    void collect(Matcher m, Map<String, Set<String>> aliases, Set<String> into) {
        while (m.find()) {
            if (relations.containsKey(low(m.group(1))) && m.group(1).equals(m.group(1).toUpperCase(Locale.ROOT))) into.add(low(m.group(1)));
            else into.addAll(aliases.getOrDefault(m.group(1), Set.of()));
        }
    }

    static String uncommented(String java) {
        var out = new StringBuilder();
        var m = Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\n])*\"|'(?:\\\\.|[^'\\\\\n])+'|//[^\n]*|/\\*[\\s\\S]*?\\*/|^import [^\n]*", Pattern.MULTILINE).matcher(java);
        while (m.find()) m.appendReplacement(out, m.group().startsWith("/") || m.group().startsWith("import") ? " " : Matcher.quoteReplacement(m.group()));
        return m.appendTail(out).toString();
    }

    static String low(String s) { return s.toLowerCase(Locale.ROOT); }

    // ---- reading a query

    static List<String> tokens(String sql) {
        var out = new ArrayList<String>();
        var m = Pattern.compile("--[^\n]*|/\\*[\\s\\S]*?\\*/|'(?:[^']|'')*'|\"([^\"]*)\"|\\w+|[^\\s\\w]").matcher(sql);
        while (m.find()) {
            String t = m.group();
            if (t.startsWith("--") || t.startsWith("/*")) continue;
            out.add(t.startsWith("'") ? "''" : low(m.group(1) != null ? m.group(1) : t));
        }
        return out;
    }

    static int closing(List<String> t, int open) {
        int depth = 0;
        for (int i = open; i < t.size(); i++) if (t.get(i).equals("(")) depth++; else if (t.get(i).equals(")") && --depth == 0) return i;
        return t.size();
    }

    /** A SELECT's names: what each alias stands for, null being a derived table, and the SELECT around it. */
    static class Scope {
        final Scope outer;
        final Map<String, String> bound = new LinkedHashMap<>();
        Scope(Scope outer) { this.outer = outer; }
    }

    /** One query's reads: its aliases bound per SELECT first, then each column resolved from the innermost out. */
    class Query {
        static final Set<String> KEYWORDS = Set.of("on", "where", "join", "left", "right", "inner", "outer", "cross", "full", "natural", "group", "order",
            "having", "union", "except", "intersect", "minus", "limit", "using", "qualify", "window", "fetch", "offset", "select", "from", "set", "when");
        static final Set<String> SETS = Set.of("union", "except", "intersect", "minus");
        final List<String> t;
        final Scope[] at;
        final Set<String> ctes = new TreeSet<>();
        final Reads reads = new Reads(new TreeSet<>(), new TreeSet<>());

        Query(List<String> tokens) {
            t = tokens;
            at = new Scope[t.size()];
            for (int i = 0; i + 1 < t.size(); i++) if (t.get(i).equals("as") && t.get(i + 1).equals("(")) {
                int n = i - 1;
                if (n >= 0 && t.get(n).equals(")")) { int d = 0; while (n >= 0) { if (t.get(n).equals(")")) d++; if (t.get(n).equals("(") && --d == 0) break; n--; } n--; }
                if (n >= 0) ctes.add(t.get(n));
            }
        }

        Reads read() {
            bind(0, t.size(), null);
            for (int i = 0; i < t.size(); i++) column(i);
            return reads;
        }

        void bind(int from, int to, Scope outer) {
            var scope = new Scope(outer);
            boolean clause = false;
            for (int i = from; i < to; i++) {
                String w = t.get(i);
                at[i] = scope;
                if (SETS.contains(w)) { scope = new Scope(outer); clause = false; }
                else if (w.equals("from") && !(i > 1 && t.get(i - 1).equals("distinct"))) { clause = true; i = item(i + 1, scope) - 1; }
                else if (clause && w.equals("join")) i = item(i + 1, scope) - 1;
                else if (clause && w.equals(",")) i = item(i + 1, scope) - 1;
                else if (Set.of("where", "group", "having", "order", "qualify", "window", "on").contains(w)) clause = clause && w.equals("on");
                else if (w.equals("(")) {
                    int end = closing(t, i);
                    boolean query = i + 1 < end && (t.get(i + 1).equals("select") || t.get(i + 1).equals("with") || t.get(i + 1).equals("("));
                    if (query) bind(i + 1, end, scope);
                    else inline(i + 1, end, scope);
                    i = end;
                    if (end < t.size()) at[end] = scope;
                }
            }
        }

        /** A bracket that is no query of its own, a query inside it still being one. */
        void inline(int from, int to, Scope scope) {
            for (int i = from; i < to; i++) {
                at[i] = scope;
                if (!t.get(i).equals("(")) continue;
                int end = closing(t, i);
                if (i + 1 < end && Set.of("select", "with").contains(t.get(i + 1))) bind(i + 1, end, scope); else inline(i + 1, end, scope);
                i = end;
            }
        }

        /** One item of a FROM clause, bound to its alias; the index after it. */
        int item(int i, Scope scope) {
            String relation = null;
            if (i < t.size() && t.get(i).equals("lateral")) i++;
            if (i >= t.size()) return i;
            String name = t.get(i);
            if (name.equals("(")) {
                int end = closing(t, i);
                if (Set.of("select", "with", "values", "(").contains(t.get(i + 1))) bind(i + 1, end, scope); else { item(i + 1, scope); bindJoins(i + 1, end, scope); }
                i = end + 1;
            } else {
                if (relations.containsKey(name) && !ctes.contains(name)) { relation = name; reads.relations().add(name); }
                i++;
                if (i < t.size() && t.get(i).equals("(")) { int end = closing(t, i); inline(i + 1, end, scope); i = end + 1; }
            }
            if (i < t.size() && t.get(i).equals("as")) i++;
            if (i < t.size() && t.get(i).matches("[a-z_]\\w*") && !KEYWORDS.contains(t.get(i))) scope.bound.put(t.get(i++), relation);
            else scope.bound.put(name, relation);
            if (i < t.size() && t.get(i).equals("(")) i = closing(t, i) + 1;
            return i;
        }

        void bindJoins(int from, int to, Scope scope) {
            for (int i = from; i < to; i++) {
                at[i] = scope;
                if (t.get(i).equals("join")) i = item(i + 1, scope) - 1;
            }
        }

        void column(int i) {
            String name = t.get(i);
            Scope scope = at[i];
            if (scope == null || !name.matches("[a-z_]\\w*")) return;
            if (i > 0 && t.get(i - 1).equals(".")) return;
            if (i + 2 < t.size() && t.get(i + 1).equals(".")) {
                String column = t.get(i + 2);
                for (Scope s = scope; s != null; s = s.outer) if (s.bound.containsKey(name)) {
                    String r = s.bound.get(name);
                    if (r != null) { if (column.equals("*")) relations.get(r).columns().forEach(c -> reads.columns().add(r + "." + c)); else reads.columns().add(r + "." + column); }
                    return;
                }
                return;
            }
            if (i + 1 < t.size() && t.get(i + 1).equals("(")) return;
            if (i > 0 && t.get(i - 1).equals("as")) return;
            for (Scope s = scope; s != null; s = s.outer) {
                boolean found = false;
                for (var r : s.bound.values()) if (r != null && relations.get(r).columns().contains(name)) { reads.columns().add(r + "." + name); found = true; }
                if (found) return;
            }
        }
    }

    // ---- answering

    static Path root() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) if (Files.exists(p.resolve(DDL))) return p;
        throw new IllegalStateException("run this from inside the graphitron repository");
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) { System.out.println("usage: RuleGraph <relation | relation.column | rule>\n       RuleGraph --impact|--upstream <relation>\n       RuleGraph --path <from> <to>\n       RuleGraph --edges"); return; }
        var g = new RuleGraph(root());
        switch (args[0]) {
            case "--impact" -> g.reach(g.known(args[1]), true);
            case "--upstream" -> g.reach(g.known(args[1]), false);
            case "--path" -> g.path(g.known(args[1]), g.known(args[2]));
            case "--edges" -> { g.edges.forEach(e -> System.out.println("EDGE " + e.from() + " " + e.to() + " " + e.by()));
                g.rules.forEach(r -> System.out.println("RULE " + r.name() + " " + r.target() + " " + String.join(",", r.reads().relations()) + (r.told() ? " told" : " guess"))); }
            case "--columns" -> { g.rules.forEach(r -> System.out.println(r.name() + " " + String.join(",", r.reads().columns()))); g.relations.values().forEach(r -> r.columns().forEach(c -> System.err.println(r.name() + " " + c))); }
            case "--reach" -> { for (var r : g.relations.keySet()) System.out.println("REACH " + r + " " + String.join(",", g.walk(r, true, true).keySet())); }
            default -> g.show(low(args[0]));
        }
    }

    String known(String name) {
        if (relations.containsKey(low(name))) return low(name);
        System.out.println("no relation " + name + "; nearest: " + near(name));
        System.exit(1);
        return null;
    }

    String near(String name) {
        var words = new TreeSet<>(List.of(low(name).split("[_.]")));
        return relations.keySet().stream().sorted(java.util.Comparator.comparing((String r) -> -List.of(r.split("_")).stream().filter(words::contains).count()).thenComparing(String::length)).limit(6).collect(Collectors.joining(", "));
    }

    void show(String name) {
        var rule = rules.stream().filter(r -> r.name().equals(name)).findFirst();
        if (rule.isPresent()) {
            var r = rule.get();
            System.out.println(r.name() + "  [stage " + r.stage() + "]\n  " + r.path() + "\nwrites " + (r.target() == null ? "unknown: see the Java naming it" : r.target() + (r.told() ? "" : "  (guessed from its columns)")) + "\nreads");
            for (var read : r.reads().relations()) System.out.println("  " + read + "  (" + r.reads().columns().stream().filter(c -> c.startsWith(read + ".")).map(c -> c.substring(read.length() + 1)).collect(Collectors.joining(", ")) + ")");
            return;
        }
        String table = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
        var relation = relations.get(known(table));
        if (!table.equals(name)) { if (!relation.columns().isEmpty() && !relation.columns().contains(name.substring(table.length() + 1))) { System.out.println(table + " has no such column; it has " + relation.columns()); return; }
            readers("reads the column", r -> r.columns().contains(name), s -> s.columns().contains(name)); return; }
        System.out.println(table + "  [" + (relation.view() ? "view" : "table") + ", owner " + owner.getOrDefault(table, "?") + "]  " + DDL + ":" + relation.line());
        if (comments.containsKey(table)) System.out.println("  " + comments.get(table).replaceAll("(?<=[.:]) .*", ""));
        System.out.println("  columns: " + String.join(", ", relation.columns()));
        if (!relation.references().isEmpty()) System.out.println("  references: " + String.join(", ", relation.references()));
        var hanging = relations.values().stream().filter(r -> r.references().contains(table)).map(Relation::name).toList();
        if (!hanging.isEmpty()) System.out.println("  referenced by: " + String.join(", ", hanging));
        System.out.println("written by stages: " + stagesWriting.getOrDefault(table, Set.of("none declared, so its gatherer's capture")));
        rules.stream().filter(r -> table.equals(r.target())).forEach(r -> System.out.println("  rule " + r.stage() + "/" + r.name()));
        sources.stream().filter(s -> s.writes().contains(table)).forEach(s -> System.out.println("  java " + s.path()));
        readers("read by", r -> r.relations().contains(table), s -> s.reads().contains(table));
    }

    void readers(String title, java.util.function.Predicate<Reads> sql, java.util.function.Predicate<Source> java) {
        var views = relations.values().stream().filter(r -> r.view() && sql.test(r.reads())).map(Relation::name).toList();
        var byStage = new TreeMap<String, List<String>>();
        rules.stream().filter(r -> sql.test(r.reads())).forEach(r -> byStage.computeIfAbsent(r.stage(), k -> new ArrayList<>()).add(r.name()));
        var byModule = new TreeMap<String, List<String>>();
        sources.stream().filter(java).forEach(s -> byModule.computeIfAbsent(s.module(), k -> new ArrayList<>()).add(s.path().replaceAll(".*/(\\w+)\\.java", "$1")));
        System.out.println(title + ": " + views.size() + " views, " + byStage.values().stream().mapToInt(List::size).sum() + " rules, " + byModule.values().stream().mapToInt(List::size).sum() + " Java files");
        if (!views.isEmpty()) System.out.println("  views: " + String.join(", ", views));
        byStage.forEach((s, r) -> System.out.println("  " + s + ": " + String.join(", ", r)));
        byModule.forEach((m, f) -> System.out.println("  " + m + " (Java): " + String.join(", ", f)));
    }

    /** One relation reached, and when: the earliest its changed rows are there, or going up, the latest it is read. */
    record Reached(String relation, int time, int steps, Edge by, Reached from) {}

    /** Everything reached from {@code start}, each relation once, by its fewest steps. */
    Map<String, Reached> walk(String start, boolean down, boolean java) {
        var next = new HashMap<String, List<Edge>>();
        for (var e : edges) if (java || !e.by().endsWith(".java")) next.computeIfAbsent(down ? e.from() : e.to(), k -> new ArrayList<>()).add(e);
        var best = new HashMap<String, Integer>();
        var found = new LinkedHashMap<String, Reached>();
        int begin = down ? written(start).stream().min(Integer::compare).orElse(0) : Integer.MAX_VALUE;
        var queue = new ArrayDeque<>(List.of(new Reached(start, begin, 0, null, null)));
        found.put(start, queue.peek());
        while (!queue.isEmpty()) {
            var at = queue.poll();
            for (var e : next.getOrDefault(at.relation(), List.of())) {
                int time = e.time() < 0 ? at.time() : e.time();
                if (down ? time < at.time() : time > at.time()) continue;
                String to = down ? e.to() : e.from();
                var known = best.get(to);
                if (known != null && (down ? known <= time : known >= time)) continue;
                best.put(to, time);
                var reached = new Reached(to, time, at.steps() + 1, e, at);
                found.putIfAbsent(to, reached);
                queue.add(reached);
            }
        }
        return found;
    }

    void reach(String start, boolean down) {
        var depth = new LinkedHashMap<String, Integer>();
        walk(start, down, false).forEach((r, w) -> depth.put(r, w.steps()));
        var possible = new TreeSet<>(walk(start, down, true).keySet());
        possible.removeAll(depth.keySet());
        var levels = new TreeMap<Integer, List<String>>();
        depth.forEach((r, d) -> { if (d > 0) levels.computeIfAbsent(d, k -> new ArrayList<>()).add(r); });
        System.out.println((down ? "follows from " : "feeds ") + start + ": " + (depth.size() - 1) + " relations through rules and views");
        levels.forEach((d, r) -> System.out.println("  step " + d + " (" + r.size() + "): " + String.join(", ", new TreeSet<>(r))));
        if (!possible.isEmpty()) System.out.println("possibly " + possible.size() + " more through Java, a method's reads paired with all it writes: " + String.join(", ", possible));
        if (!down) return;
        var stages = depth.keySet().stream().flatMap(r -> stagesWriting.getOrDefault(r, Set.of()).stream()).collect(Collectors.toCollection(TreeSet::new));
        System.out.println("stages writing them: " + String.join(", ", stages));
        var readers = new TreeMap<String, Set<String>>();
        sources.stream().filter(s -> !s.module().equals("graphitron-model") && !java.util.Collections.disjoint(s.reads(), depth.keySet())).forEach(s -> readers.computeIfAbsent(s.module(), k -> new TreeSet<>()).add(s.path().replaceAll(".*/(\\w+)\\.java", "$1") + (s.reads().contains(start) ? "*" : "")));
        System.out.println("Java outside the model reading any of them, * reading " + start + " itself:");
        readers.forEach((m, f) -> System.out.println("  " + m + " (" + f.size() + "): " + String.join(", ", f)));
    }

    void path(String from, String to) {
        var end = walk(from, true, false).get(to);
        if (end == null) { end = walk(from, true, true).get(to); if (end != null) System.out.println("only through Java, so possibly:"); }
        if (end == null) { System.out.println(to + " does not follow from " + from); return; }
        var steps = new ArrayDeque<Reached>();
        for (var r = end; r.by() != null; r = r.from()) steps.push(r);
        System.out.println(from);
        steps.forEach(r -> System.out.println("  -> " + r.relation() + "\n       by " + r.by().by()));
    }
}
