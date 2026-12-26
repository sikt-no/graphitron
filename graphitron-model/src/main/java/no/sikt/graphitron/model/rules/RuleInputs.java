package no.sikt.graphitron.model.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What a rule needs rows in to yield any, read from its text: an arm needs every relation it joins
 * inwardly or tests with a conjoined EXISTS or IN, and a rule needs one arm. Anything the reading does
 * not recognise needs nothing, so the answer errs towards running the rule.
 */
sealed interface RuleInputs {

    record Always() implements RuleInputs {}
    record Never() implements RuleInputs {}
    record Rows(String relation) implements RuleInputs {}
    record All(List<RuleInputs> of) implements RuleInputs {}
    record Any(List<RuleInputs> of) implements RuleInputs {}

    RuleInputs ALWAYS = new Always();
    RuleInputs NEVER = new Never();

    /** Whether the rule may yield a row, {@code held} saying whether a relation holds one. */
    default boolean mayYield(Predicate<String> held) {
        return switch (this) {
            case Always a -> true;
            case Never n -> false;
            case Rows r -> held.test(r.relation());
            case All all -> all.of().stream().allMatch(i -> i.mayYield(held));
            case Any any -> any.of().stream().anyMatch(i -> i.mayYield(held));
        };
    }

    static RuleInputs of(String text) {
        try {
            var reader = new Reader(tokens(text));
            var read = reader.query(Map.of());
            return reader.at == reader.t.size() ? read : ALWAYS;
        } catch (Unread e) {
            return ALWAYS;
        }
    }

    final class Unread extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Unread() { super(null, null, false, false); }
    }

    static List<String> tokens(String text) {
        var tokens = new ArrayList<String>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'') {
                int end = text.indexOf('\'', i + 1);
                if (end < 0) throw new Unread();
                tokens.add("'");
                i = end + 1;
            } else if (c == '-' && text.startsWith("--", i)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? text.length() : end;
            } else if (text.startsWith("/*", i)) {
                throw new Unread();
            } else if (c == '"') {
                int end = text.indexOf('"', i + 1);
                tokens.add(text.substring(i + 1, end).toUpperCase(Locale.ROOT));
                i = end + 1;
            } else if (Character.isLetterOrDigit(c) || c == '_' || c == '?') {
                int end = i + 1;
                while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) end++;
                tokens.add(text.substring(i, end).toUpperCase(Locale.ROOT));
                i = end;
            } else {
                if (!Character.isWhitespace(c)) tokens.add(String.valueOf(c));
                i++;
            }
        }
        return tokens;
    }

    final class Reader {
        private static final Set<String> SET = Set.of("UNION", "EXCEPT", "MINUS", "INTERSECT");
        private static final Set<String> AFTER_FROM = Set.of("WHERE", "GROUP", "HAVING", "WINDOW", "QUALIFY",
            "ORDER", "LIMIT", "OFFSET", "FETCH", "UNION", "EXCEPT", "MINUS", "INTERSECT");
        private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "MIN", "MAX", "AVG", "LISTAGG",
            "ARRAY_AGG", "JSON_ARRAYAGG", "JSON_OBJECTAGG", "BOOL_OR", "BOOL_AND", "ANY_VALUE", "EVERY", "ANY", "SOME", "STRING_AGG", "GROUP_CONCAT");
        final List<String> t;
        int at;

        Reader(List<String> t) { this.t = t; }

        String peek(int n) { return at + n < t.size() ? t.get(at + n) : ""; }
        boolean is(String s) { return peek(0).equals(s); }
        void take(String s) { if (!is(s)) throw new Unread(); at++; }

        /** Past the bracket opening here to just after the one closing it. */
        int closing(int open) {
            int depth = 0;
            for (int i = open; i < t.size(); i++) {
                if (t.get(i).equals("(")) depth++;
                else if (t.get(i).equals(")") && --depth == 0) return i;
            }
            throw new Unread();
        }

        RuleInputs query(Map<String, RuleInputs> ctes) {
            if (is("WITH")) {
                at++;
                if (is("RECURSIVE")) at++;
                ctes = new HashMap<>(ctes);
                while (true) {
                    String name = peek(0);
                    at++;
                    if (is("(")) at = closing(at) + 1;
                    take("AS");
                    take("(");
                    ctes.put(name, NEVER);
                    var body = query(ctes);
                    take(")");
                    ctes.put(name, body);
                    if (!is(",")) break;
                    at++;
                }
            }
            var read = term(ctes);
            while (SET.contains(peek(0))) {
                String op = peek(0);
                at++;
                if (is("ALL") || is("DISTINCT")) at++;
                var right = term(ctes);
                read = switch (op) {
                    case "UNION" -> new Any(List.of(read, right));
                    case "INTERSECT" -> new All(List.of(read, right));
                    default -> read;
                };
            }
            if (is("ORDER") || is("LIMIT") || is("FETCH") || is("OFFSET")) skipTo(Set.of());
            return read;
        }

        RuleInputs term(Map<String, RuleInputs> ctes) {
            if (is("(")) {
                at++;
                var read = query(ctes);
                take(")");
                return read;
            }
            return select(ctes);
        }

        /** Past tokens, brackets and CASE whole, to one of {@code stops} or the end of this query. */
        void skipTo(Set<String> stops) {
            int cases = 0;
            while (at < t.size() && !is(")")) {
                if (cases == 0 && stops.contains(peek(0))) return;
                if (is("(")) { at = closing(at) + 1; continue; }
                if (is("CASE")) cases++;
                if (is("END") && cases > 0) cases--;
                at++;
            }
        }

        RuleInputs select(Map<String, RuleInputs> ctes) {
            take("SELECT");
            boolean aggregated = false;
            while (!is("FROM") || t.get(at - 1).equals("DISTINCT")) {
                if (at >= t.size() || is(")") || SET.contains(peek(0))) return ALWAYS;
                if (is("(")) {
                    int end = closing(at);
                    aggregated |= aggregates(at + 1, end);
                    at = end + 1;
                    continue;
                }
                aggregated |= aggregate(at);
                at++;
            }
            at++;
            var needs = new ArrayList<RuleInputs>();
            from(ctes, needs);
            if (is("WHERE")) {
                at++;
                where(ctes, needs);
            }
            boolean grouped = is("GROUP");
            if (is("HAVING")) aggregated = true;
            if (!is(")")) skipTo(Set.of("UNION", "EXCEPT", "MINUS", "INTERSECT"));
            return aggregated && !grouped ? ALWAYS : new All(needs);
        }

        boolean aggregates(int from, int to) {
            for (int i = from; i < to; i++) {
                if (t.get(i).equals("(") && i + 1 < to && (t.get(i + 1).equals("SELECT") || t.get(i + 1).equals("WITH"))) {
                    i = closing(i);
                    continue;
                }
                if (aggregate(i)) return true;
            }
            return false;
        }

        /** Whether an aggregate not turned into a window function by OVER is called at {@code i}. */
        boolean aggregate(int i) {
            if (!AGGREGATES.contains(t.get(i)) || i + 1 >= t.size() || !t.get(i + 1).equals("(")) return false;
            int end = closing(i + 1) + 1;
            while (end < t.size() && Set.of("FILTER", "WITHIN").contains(t.get(end))) {
                end = closing(t.get(end).equals("FILTER") ? end + 1 : end + 2) + 1;
            }
            return end >= t.size() || !t.get(end).equals("OVER");
        }

        void from(Map<String, RuleInputs> ctes, List<RuleInputs> needs) {
            needs.add(item(ctes));
            while (at < t.size() && !is(")") && !AFTER_FROM.contains(peek(0))) {
                boolean outer = false;
                boolean condition = true;
                if (is(",")) {
                    at++;
                    condition = false;
                } else {
                    if (is("CROSS")) { condition = false; at++; }
                    else if (is("INNER")) at++;
                    else if (is("LEFT")) { outer = true; at++; if (is("OUTER")) at++; }
                    else if (!is("JOIN")) throw new Unread();
                    take("JOIN");
                }
                var item = item(ctes);
                if (!outer) needs.add(item);
                if (condition) {
                    take("ON");
                    onCondition();
                }
            }
        }

        void onCondition() {
            int cases = 0;
            while (at < t.size() && !is(")")) {
                if (cases == 0 && (AFTER_FROM.contains(peek(0)) || is(",") || is("JOIN") || is("INNER") || is("CROSS")
                        || (is("LEFT") || is("RIGHT") || is("FULL")) && (peek(1).equals("JOIN") || peek(1).equals("OUTER")))) return;
                if (is("(")) { at = closing(at) + 1; continue; }
                if (is("CASE")) cases++;
                if (is("END") && cases > 0) cases--;
                at++;
            }
        }

        RuleInputs item(Map<String, RuleInputs> ctes) {
            RuleInputs read;
            if (is("(")) {
                at++;
                int first = at;
                while (t.get(first).equals("(")) first++;
                if (t.get(first).equals("SELECT") || t.get(first).equals("WITH")) {
                    read = query(ctes);
                } else if (is("VALUES")) {
                    at = closing(at - 1);
                    read = ALWAYS;
                } else {
                    var needs = new ArrayList<RuleInputs>();
                    from(ctes, needs);
                    read = new All(needs);
                }
                take(")");
            } else {
                String name = peek(0);
                if (name.isEmpty() || !Character.isLetter(name.charAt(0))) throw new Unread();
                at++;
                boolean qualified = false;
                while (is(".")) { at++; name = peek(0); at++; qualified = true; }
                if (is("(")) {
                    at = closing(at) + 1;
                    read = ALWAYS;
                } else {
                    var cte = qualified ? null : ctes.get(name);
                    read = cte != null ? cte : new Rows(name);
                }
            }
            if (is("AS")) at++;
            if (!is("") && Character.isLetter(peek(0).charAt(0)) && !AFTER_FROM.contains(peek(0))
                    && !Set.of("ON", "JOIN", "INNER", "LEFT", "CROSS", "RIGHT", "FULL", "NATURAL", "USE").contains(peek(0))) {
                at++;
                if (is("(")) at = closing(at) + 1;
            }
            return read;
        }

        void where(Map<String, RuleInputs> ctes, List<RuleInputs> needs) {
            var found = new ArrayList<RuleInputs>();
            boolean or = false;
            int cases = 0;
            boolean start = true;
            while (at < t.size() && !is(")") && !(cases == 0 && AFTER_FROM.contains(peek(0)))) {
                if (is("OR") && cases == 0) or = true;
                boolean query = is("(") && (peek(1).equals("SELECT") || peek(1).equals("WITH"));
                String before = t.get(at - 1);
                String earlier = t.get(at - 2);
                if (cases == 0 && query && (before.equals("EXISTS") && !earlier.equals("NOT")
                        && (earlier.equals("AND") || earlier.equals("WHERE"))
                        || before.equals("IN") && !earlier.equals("NOT") && !negated(at - 1))) {
                    int end = closing(at);
                    at++;
                    found.add(query(ctes));
                    if (at != end) throw new Unread();
                    at++;
                    continue;
                }
                if (is("(")) { at = closing(at) + 1; continue; }
                if (is("CASE")) cases++;
                if (is("END") && cases > 0) cases--;
                at++;
            }
            if (!or) needs.addAll(found);
        }

        /** Whether the conjunct holding {@code i} opens with NOT, or compares the IN's answer. */
        boolean negated(int i) {
            for (int j = i; j > 0; j--) {
                if (t.get(j).equals("AND") || t.get(j).equals("WHERE")) return false;
                if (t.get(j).equals("NOT")) return true;
            }
            return true;
        }
    }
}
