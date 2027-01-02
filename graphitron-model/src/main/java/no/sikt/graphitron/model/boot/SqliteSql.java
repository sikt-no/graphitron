package no.sikt.graphitron.model.boot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Spike: rewrites the store's SQL, written for H2, into SQLite's dialect. Token based, and knows only
 * the constructs the store's own files use.
 */
public final class SqliteSql {

    private SqliteSql() {}

    // ---- tokens -----------------------------------------------------------------------------

    enum Kind { SPACE, WORD, QUOTED, STRING, NUMBER, PUNCT }

    record Token(Kind kind, String text) {
        boolean is(String word) {
            return kind != Kind.STRING && kind != Kind.QUOTED && text.equalsIgnoreCase(word);
        }
    }

    static List<Token> tokens(String sql) {
        var out = new ArrayList<Token>();
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            int s = i;
            if (Character.isWhitespace(c)) {
                while (i < n && Character.isWhitespace(sql.charAt(i))) i++;
                out.add(new Token(Kind.SPACE, sql.substring(s, i)));
            } else if (c == '-' && sql.startsWith("--", i)) {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? n : end;
                out.add(new Token(Kind.SPACE, sql.substring(s, i)));
            } else if (c == '\'' || c == '"' || c == '`') {
                i++;
                while (i < n) {
                    if (sql.charAt(i) == c) {
                        if (i + 1 < n && sql.charAt(i + 1) == c) {
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    i++;
                }
                i = Math.min(n, i + 1);
                out.add(new Token(c == '\'' ? Kind.STRING : Kind.QUOTED, sql.substring(s, i)));
            } else if (Character.isLetter(c) || c == '_') {
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_')) i++;
                out.add(new Token(Kind.WORD, sql.substring(s, i)));
            } else if (Character.isDigit(c)) {
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '.')) i++;
                out.add(new Token(Kind.NUMBER, sql.substring(s, i)));
            } else {
                i++;
                out.add(new Token(Kind.PUNCT, String.valueOf(c)));
            }
        }
        return out;
    }

    private static String text(List<Token> tokens) {
        var out = new StringBuilder();
        tokens.forEach(t -> out.append(t.text()));
        return out.toString();
    }

    private static int next(List<Token> t, int from) {
        int i = from;
        while (i < t.size() && t.get(i).kind() == Kind.SPACE) i++;
        return i;
    }

    private static boolean before(List<Token> t, int from, String word) {
        int i = from - 1;
        while (i >= 0 && t.get(i).kind() == Kind.SPACE) i--;
        return i >= 0 && t.get(i).is(word);
    }

    private static boolean at(List<Token> t, int i, String word) {
        return i < t.size() && t.get(i).is(word);
    }

    /** The index of the parenthesis closing the one at {@code open}. */
    private static int close(List<Token> t, int open) {
        int depth = 0;
        for (int i = open; i < t.size(); i++) {
            if (t.get(i).is("(")) depth++;
            else if (t.get(i).is(")") && --depth == 0) return i;
        }
        throw new IllegalArgumentException("unbalanced: " + text(t.subList(open, Math.min(t.size(), open + 40))));
    }

    /** {@code t} cut at each depth-zero occurrence of {@code word}. */
    private static List<List<Token>> cut(List<Token> t, String word) {
        var out = new ArrayList<List<Token>>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < t.size(); i++) {
            if (t.get(i).is("(")) depth++;
            else if (t.get(i).is(")")) depth--;
            else if (depth == 0 && t.get(i).is(word)) {
                out.add(t.subList(start, i));
                start = i + 1;
            }
        }
        out.add(t.subList(start, t.size()));
        return out;
    }

    // ---- statements ---------------------------------------------------------------------------

    /** One query or statement in SQLite's dialect. */
    public static String translate(String sql) {
        return rewrite(tokens(sql));
    }

    private static final Set<String> NOT_ALIAS = Set.of("AND", "OR", "IN", "WHERE", "THEN", "ELSE", "WHEN", "END",
        "UNION", "EXCEPT", "ON", "GROUP", "ORDER", "HAVING", "LIMIT", "NOT", "IS", "JOIN", "SELECT", "VALUES", "OVER",
        "FILTER", "REFERENCES", "CHECK", "USING", "BETWEEN");

    private static String rewrite(List<Token> t) {
        var out = new StringBuilder();
        int i = 0;
        while (i < t.size()) {
            Token token = t.get(i);
            int open = next(t, i + 1);
            if (token.kind() == Kind.WORD && at(t, open, "(")) {
                String call = call(t, token.text().toUpperCase(Locale.ROOT), open);
                if (call != null) {
                    out.append(call);
                    i = close(t, open) + 1;
                    continue;
                }
            }
            if (token.is("INFORMATION_SCHEMA") || token.text().equals("\"INFORMATION_SCHEMA\"") || token.text().equals("`INFORMATION_SCHEMA`")) {
                out.append("INFORMATION_SCHEMA_").append(t.get(i + 2).text().replace("\"", "").replace("`", ""));
                i += 3;
                continue;
            }
            if (token.is("FETCH") || token.is("OFFSET") && at(t, next(t, next(t, i + 1) + 1), "ROWS")) {
                String offset = "";
                int fetch = i;
                if (token.is("OFFSET")) {
                    int skipped = next(t, i + 1);
                    offset = " OFFSET " + t.get(skipped).text();
                    fetch = next(t, next(t, skipped + 1) + 1);
                }
                // FETCH FIRST|NEXT n ROW|ROWS ONLY
                int count = next(t, next(t, fetch + 1) + 1);
                int only = next(t, next(t, count + 1) + 1);
                out.append("LIMIT ").append(t.get(count).text()).append(offset);
                i = only + 1;
                continue;
            }
            if (token.is("LIKE") && t.get(next(t, i + 1)).kind() == Kind.STRING) {
                // LIKE folds case here, and GLOB does not.
                int pattern = next(t, i + 1);
                out.append("GLOB ").append(t.get(pattern).text().replace("[", "[[]").replace("*", "[*]").replace("?", "[?]")
                    .replace('%', '*').replace('_', '?'));
                i = pattern + 1;
                continue;
            }
            if (token.is("COLLATE")) {
                out.append("\"collate\"");
                i++;
                continue;
            }
            if (token.is("(")) {
                int close = close(t, i);
                List<Token> body = t.subList(i + 1, close);
                // SQLite takes no bracketed arm, and every union in the store is of one kind throughout.
                boolean after = at(t, next(t, close + 1), "UNION");
                boolean start = next(t, 0) == i;
                boolean whole = start && next(t, close + 1) >= t.size() && cut(body, "UNION").size() > 1;
                if (before(t, i, "UNION") || before(t, i, "ALL") || start && after || whole
                    || before(t, i, ")") && (at(body, next(body, 0), "SELECT") || at(body, next(body, 0), "("))) {
                    out.append(rewrite(body));
                    i = close + 1;
                    continue;
                }
                int first = next(t, i + 1);
                if (at(t, first, "SELECT") || at(t, first, "VALUES") || at(t, first, "WITH")
                    || at(t, first, "(")) {
                    int alias = next(t, close + 1);
                    if (at(t, alias, "AS")) alias = next(t, alias + 1);
                    int list = next(t, alias + 1);
                    if (alias < t.size() && t.get(alias).kind() == Kind.WORD && at(t, list, "(")
                        && !NOT_ALIAS.contains(t.get(alias).text().toUpperCase(Locale.ROOT))) {
                        int end = close(t, list);
                        String name = t.get(alias).text();
                        out.append("(WITH ").append(name).append("__c").append(rewrite(t.subList(list, end + 1)))
                            .append(" AS (").append(rewrite(body)).append(") SELECT * FROM ").append(name)
                            .append("__c) ").append(name);
                        i = end + 1;
                        continue;
                    }
                }
                out.append('(').append(rewrite(body)).append(')');
                i = close + 1;
                continue;
            }
            // A result's columns are named as the text spells them here, where H2 folds an unquoted name.
            out.append(token.kind() == Kind.WORD ? token.text().toUpperCase(Locale.ROOT) : token.text());
            i++;
        }
        return out.toString();
    }

    /** The call named {@code name} whose arguments open at {@code open}, or null where it stands. */
    private static String call(List<Token> t, String name, int open) {
        List<Token> body = t.subList(open + 1, close(t, open));
        switch (name) {
            case "CHAR_LENGTH" -> {
                return "LENGTH(" + rewrite(body) + ")";
            }
            case "SUBSTRING" -> {
                var from = cut(body, "FROM");
                if (from.size() == 1) {
                    return "SUBSTR(" + rewrite(body) + ")";
                }
                var length = cut(from.get(1), "FOR");
                return "SUBSTR(" + rewrite(from.get(0)) + ", " + rewrite(length.get(0))
                    + (length.size() > 1 ? ", " + rewrite(length.get(1)) : "") + ")";
            }
            case "POSITION" -> {
                var in = cut(body, "IN");
                if (in.size() != 2) return null;
                return "INSTR(" + rewrite(in.get(1)).strip() + ", " + rewrite(in.get(0)).strip() + ")";
            }
            case "LOCATE" -> {
                var args = cut(body, ",");
                return "INSTR(" + rewrite(args.get(1)).strip() + ", " + rewrite(args.get(0)).strip() + ")";
            }
            case "LEFT" -> {
                var args = cut(body, ",");
                return "SUBSTR(" + rewrite(args.get(0)) + ", 1, " + rewrite(args.get(1)).strip() + ")";
            }
            case "RIGHT" -> {
                var args = cut(body, ",");
                return "SUBSTR(" + rewrite(args.get(0)) + ", -(" + rewrite(args.get(1)).strip() + "))";
            }
            case "TO_CHAR" -> {
                return "STRFTIME('%Y-%m-%d %H:%M', " + rewrite(cut(body, ",").get(0)) + ")";
            }
            case "DATEDIFF" -> {
                var args = cut(body, ",");
                return "CAST(ROUND((JULIANDAY(" + rewrite(args.get(2)).strip() + ") - JULIANDAY("
                    + rewrite(args.get(1)).strip() + ")) * 86400000) AS INTEGER)";
            }
            default -> {
                return null;
            }
        }
    }

    // ---- the DDL ------------------------------------------------------------------------------

    /** A foreign key as declared: the child's columns, the parent, its columns or none. */
    public record ForeignKey(List<String> columns, String parent, List<String> parentColumns, String text) {}

    /** A table being gathered: its column and check items in order, its keys, and its foreign keys. */
    public static final class Table {
        public final String name;
        public final List<String> columns = new ArrayList<>();
        public final Map<String, String> generated = new LinkedHashMap<>();
        public List<String> primaryKey = List.of();
        public final List<List<String>> uniques = new ArrayList<>();
        public final List<ForeignKey> foreignKeys = new ArrayList<>();
        boolean inlineKey;
        final List<String> items = new ArrayList<>();

        final List<String> checks = new ArrayList<>();

        Table(String name) {
            this.name = name;
        }

        /** Each check's clause, the column's own ones among them. */
        List<String> checks() {
            return checks;
        }
    }

    /** The fact schema in SQLite's dialect, and what the statements declare that SQLite does not keep. */
    public record Schema(List<String> statements, Map<String, Table> tables, Map<String, String> comments) {}

    /** {@code statements}, the H2 DDL already split, as SQLite's. */
    public static Schema schema(List<String> statements, boolean withoutRowid, boolean foreignKeyIndexes) {
        var tables = new LinkedHashMap<String, Table>();
        var comments = new LinkedHashMap<String, String>();
        var rest = new ArrayList<Object>();
        for (String sql : statements) {
            var t = new ArrayList<Token>();
            // Comments stripped: nothing past this point reads one, and an item is judged by its first word.
            tokens(sql).stream().map(x -> x.kind() == Kind.SPACE ? new Token(Kind.SPACE, " ") : x).forEach(t::add);
            var w = t.stream().filter(x -> x.kind() != Kind.SPACE).toList();
            String head = w.get(0).text().toUpperCase(Locale.ROOT) + " "
                + (w.size() > 1 ? w.get(1).text().toUpperCase(Locale.ROOT) : "");
            switch (head) {
                case "CREATE TABLE" -> {
                    var table = table(t);
                    tables.put(table.name.toUpperCase(Locale.ROOT), table);
                    rest.add(table);
                }
                case "CREATE USER", "GRANT SELECT", "CREATE ALIAS" -> { }
                case "COMMENT ON" -> {
                    int is = 0;
                    while (!w.get(is).is("IS")) is++;
                    comments.put(text(w.subList(2, 3)).toUpperCase(Locale.ROOT) + " "
                        + text(w.subList(3, is)).toUpperCase(Locale.ROOT), literal(w.subList(is + 1, w.size())));
                }
                case "ALTER TABLE" -> {
                    var table = tables.get(w.get(2).text().toUpperCase(Locale.ROOT));
                    int add = 0;
                    while (!t.get(add).is("ADD")) add++;
                    item(table, t.subList(next(t, add + 1), t.size()));
                }
                default -> rest.add(rewrite(t));
            }
        }
        var out = new ArrayList<String>();
        for (Object o : rest) {
            if (o instanceof Table table) {
                out.add(render(table, withoutRowid));
                if (foreignKeyIndexes) {
                    var covered = new ArrayList<List<String>>(table.uniques);
                    covered.add(table.primaryKey);
                    int n = 0;
                    var distinct = new LinkedHashSet<>(table.foreignKeys.stream().map(ForeignKey::columns).toList());
                    for (var columns : distinct) {
                        boolean served = covered.stream().anyMatch(k -> k.size() >= columns.size()
                            && k.subList(0, columns.size()).equals(columns));
                        if (!served) {
                            out.add("CREATE INDEX " + table.name + "__fk" + (n++) + " ON " + table.name + " ("
                                + String.join(", ", columns) + ")");
                            covered.add(columns);
                        }
                    }
                }
            } else {
                out.add((String) o);
            }
        }
        return new Schema(out, tables, comments);
    }

    private static String literal(List<Token> tokens) {
        var out = new StringBuilder();
        for (Token token : tokens) {
            if (token.kind() == Kind.STRING) {
                out.append(token.text(), 1, token.text().length() - 1);
            }
        }
        return out.toString().replace("''", "'");
    }

    private static Table table(List<Token> t) {
        int name = next(t, next(t, next(t, 0) + 1) + 1);
        var table = new Table(t.get(name).text());
        int open = next(t, name + 1);
        for (var item : cut(t.subList(open + 1, close(t, open)), ",")) {
            item(table, item);
        }
        return table;
    }

    private static List<String> names(List<Token> t, int open) {
        return t.subList(open + 1, close(t, open)).stream()
            .filter(x -> x.kind() == Kind.WORD || x.kind() == Kind.QUOTED).map(Token::text)
            .map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    private static void item(Table table, List<Token> raw) {
        int start = next(raw, 0);
        var t = raw.subList(start, raw.size());
        if (at(t, 0, "CONSTRAINT")) {
            t = t.subList(next(t, next(t, 1) + 1), t.size());
        }
        int second = next(t, 1);
        if (at(t, 0, "PRIMARY")) {
            table.primaryKey = names(t, next(t, second + 1));
        } else if (at(t, 0, "UNIQUE")) {
            table.uniques.add(names(t, second));
        } else if (at(t, 0, "FOREIGN")) {
            int open = next(t, second + 1);
            var columns = names(t, open);
            int references = next(t, close(t, open) + 1);
            int parent = next(t, references + 1);
            int list = next(t, parent + 1);
            table.foreignKeys.add(new ForeignKey(columns, t.get(parent).text().toUpperCase(Locale.ROOT),
                at(t, list, "(") ? names(t, list) : List.of(), text(t).strip()));
        } else if (at(t, 0, "CHECK")) {
            table.items.add(rewrite(t));
            table.checks.add(rewrite(t.subList(second + 1, close(t, second))));
        } else {
            String column = t.get(0).text();
            table.columns.add(column.toLowerCase(Locale.ROOT));
            for (int i = 0; i < t.size(); i++) {
                if (at(t, i, "CHECK")) {
                    int clause = next(t, i + 1);
                    table.checks.add(rewrite(t.subList(clause + 1, close(t, clause))));
                }
                if (i > 0 && at(t, i, "GENERATED")) {
                    int open = i;
                    while (!t.get(open).is("(")) open++;
                    int close = close(t, open);
                    table.generated.put(column.toLowerCase(Locale.ROOT), rewrite(t.subList(open + 1, close)));
                    table.items.add(rewrite(t.subList(0, i)) + "GENERATED ALWAYS AS ("
                        + rewrite(t.subList(open + 1, close)) + ") STORED" + rewrite(t.subList(close + 1, t.size())));
                    return;
                }
                if (at(t, i, "REFERENCES")) {
                    throw new IllegalArgumentException("inline reference: " + text(t));
                }
                if (at(t, i, "PRIMARY")) {
                    table.inlineKey = true;
                    table.primaryKey = List.of(column.toLowerCase(Locale.ROOT));
                }
            }
            table.items.add(rewrite(t));
        }
    }

    private static String render(Table table, boolean withoutRowid) {
        var items = new ArrayList<>(table.items);
        boolean generatedKey = table.primaryKey.stream().anyMatch(table.generated::containsKey);
        if (!table.primaryKey.isEmpty() && !table.inlineKey) {
            // SQLite takes no generated column in a primary key; the columns are NOT NULL, so unique says it.
            items.add((generatedKey ? "UNIQUE (" : "PRIMARY KEY (") + String.join(", ", table.primaryKey) + ")");
        }
        table.uniques.forEach(u -> items.add("UNIQUE (" + String.join(", ", u) + ")"));
        table.foreignKeys.forEach(f -> items.add(f.text()));
        boolean clustered = withoutRowid && !table.primaryKey.isEmpty() && !generatedKey;
        return "CREATE TABLE " + table.name + " (\n  " + String.join(",\n  ", items) + "\n)"
            + (clustered ? " WITHOUT ROWID" : "");
    }
}
