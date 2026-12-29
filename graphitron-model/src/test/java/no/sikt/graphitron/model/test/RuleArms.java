package no.sikt.graphitron.model.test;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Which arms of the rule files' unions ever yield a row. A rule can yield while one of its arms never
 * does, so each arm is asked on its own, just before the statement holding its rule runs, with that
 * statement's values and over the rows it is about to read, until it has yielded once.
 */
final class RuleArms {

    /** An arm by its rule and place: its text with plain placeholders, and the number each one binds. */
    private record Arm(String rule, int index, String sql, List<Integer> binds) {}

    /** A rule's text as a statement holds it, and the number each of its placeholders binds in turn. */
    private record Rule(String key, List<Integer> binds, List<Arm> arms) {}

    private record Held(Rule rule, int offset) {}

    private static final Pattern PLACEHOLDER = Pattern.compile("\\?(\\d+)");

    /** Per arm: 1 once it has yielded, 0 where it was asked and has not, -1 where it could not be asked. */
    static final Map<Arm, AtomicInteger> YIELD = new ConcurrentHashMap<>();
    static final Map<Arm, String> FAILURES = new ConcurrentHashMap<>();

    private static final Map<String, List<Held>> HELD = new ConcurrentHashMap<>();
    private static final List<Rule> RULES = rules();

    private RuleArms() {}

    private static final java.util.concurrent.atomic.LongAdder NANOS = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder ASKED = new java.util.concurrent.atomic.LongAdder();

    static void ask(Connection connection, String sql, List<Object> values) {
        long started = System.nanoTime();
        asked(connection, sql, values);
        NANOS.add(System.nanoTime() - started);
    }

    private static void asked(Connection connection, String sql, List<Object> values) {
        for (var held : HELD.computeIfAbsent(sql, RuleArms::held)) {
            for (var arm : held.rule().arms()) {
                var yield = YIELD.computeIfAbsent(arm, a -> new AtomicInteger(-1));
                if (yield.get() == 1) {
                    continue;
                }
                ASKED.increment();
                try (var statement = connection.prepareStatement(arm.sql())) {
                    for (int i = 0; i < arm.binds().size(); i++) {
                        int place = held.rule().binds().indexOf(arm.binds().get(i));
                        statement.setObject(i + 1, values.get(held.offset() + place));
                    }
                    try (var rows = statement.executeQuery()) {
                        yield.set(rows.next() ? 1 : Math.max(0, yield.get()));
                    }
                } catch (SQLException | RuntimeException e) {
                    FAILURES.putIfAbsent(arm, String.valueOf(e.getMessage()).lines().findFirst().orElse("").replaceAll("^(.{0,60}).*?(.{0,200})$", "$1 … $2"));
                }
            }
        }
    }

    static String report() {
        var out = new StringBuilder();
        YIELD.forEach((arm, yield) -> out.append(arm.rule()).append('\t').append(arm.index()).append('\t')
            .append(yield.get()).append('\t').append(FAILURES.getOrDefault(arm, "")).append('\t')
            .append(yield.get() == 1 ? "" : arm.sql().replaceAll("\\s+", " ")).append('\n'));
        out.append("#cost\t").append(ASKED.sum()).append("\t1\t").append(NANOS.sum() / 1_000_000).append(" ms\n");
        return out.toString();
    }

    private static List<Held> held(String sql) {
        String key = key(sql);
        var held = new ArrayList<Held>();
        for (var rule : RULES) {
            int at = key.indexOf(rule.key());
            if (at >= 0) {
                held.add(new Held(rule, (int) key.substring(0, at).chars().filter(c -> c == '?').count()));
            }
        }
        return held;
    }

    private static String key(String sql) {
        String key = PLACEHOLDER.matcher(sql.replaceAll("--[^\\n]*", " ")).replaceAll("?")
            .replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        for (String before = null; !key.equals(before);) {
            before = key;
            key = key.replaceAll("cast\\(\\?as\\w+(\\(\\d+\\))?\\)", "?");
        }
        return key;
    }

    private static List<Integer> binds(String text) {
        return PLACEHOLDER.matcher(text).results().map(m -> Integer.valueOf(m.group(1))).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Rule> rules() {
        try {
            Method arms = Class.forName("no.sikt.graphitron.model.rules.RuleText").getDeclaredMethod("arms", String.class);
            arms.setAccessible(true);
            var rules = new ArrayList<Rule>();
            for (var file : StageRuleFiles.all()) {
                String text = file.text().replaceAll("--[^\\n]*", " ");
                var texts = (List<String>) arms.invoke(null, text);
                String with = with(texts.getFirst());
                var found = new ArrayList<Arm>();
                for (int i = 0; i < texts.size(); i++) {
                    String arm = (i == 0 ? "" : with) + texts.get(i).strip().replaceFirst("(?i)^ALL\\b", "");
                    found.add(new Arm(file.gatherer() + "/" + file.stage() + "/" + file.rule(), i + 1,
                        plain(arm),
                        binds(arm)));
                }
                // Inside one top-level arm at a time, the others gone, or their rows would answer for it.
                int[] nested = {1000};
                for (int n = 0; n < texts.size(); n++) {
                    String arm = texts.get(n).strip().replaceFirst("(?i)^(ALL|DISTINCT)\\b", "");
                    nested(arm, 0, arm.length(), t -> t, (operand, at) -> found.add(new Arm(
                        file.gatherer() + "/" + file.stage() + "/" + file.rule(), nested[0]++, plain(operand),
                        binds(operand))), arms);
                }
                rules.add(new Rule(key(text), binds(text), found));
            }
            return rules;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String plain(String arm) {
        return PLACEHOLDER.matcher(arm).replaceAll(m -> m.group(1).equals("1") ? "CAST(? AS VARCHAR)" : "?");
    }

    /**
     * Every operand of every union inside brackets, each as the rule with its union, and each union
     * around it, reduced to it. The union's first operand stays, yielding nothing, for it names the
     * columns the text around it reads.
     */
    @SuppressWarnings("unchecked")
    private static void nested(String text, int from, int to, java.util.function.UnaryOperator<String> around,
                               java.util.function.BiConsumer<String, Integer> found, Method split) throws ReflectiveOperationException {
        String part = text.substring(from, to);
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c == '\'') {
                i = part.indexOf('\'', i + 1);
                continue;
            }
            if (c != '(') {
                continue;
            }
            int depth = 0;
            int end = i;
            for (; end < part.length(); end++) {
                char d = part.charAt(end);
                if (d == '\'') {
                    end = part.indexOf('\'', end + 1);
                } else if (d == '(') {
                    depth++;
                } else if (d == ')' && --depth == 0) {
                    break;
                }
            }
            String before = part.substring(0, i + 1);
            String after = part.substring(end);
            String inner = part.substring(i + 1, end);
            java.util.function.UnaryOperator<String> outer = t -> around.apply(before + t + after);
            var operands = (List<String>) split.invoke(null, inner);
            if (operands.size() == 1) {
                nested(inner, 0, inner.length(), outer, found, split);
            } else {
                String none = none(operands.getFirst(), split);
                for (int n = 0; n < operands.size(); n++) {
                    String operand = operands.get(n).strip().replaceFirst("(?i)^(ALL|DISTINCT)\\b", "");
                    java.util.function.UnaryOperator<String> alone = n == 0 ? outer
                        : t -> outer.apply(none + " UNION ALL " + t);
                    boolean bracketed = operand.strip().startsWith("(");
                    if (!bracketed) {
                        found.accept(alone.apply(operand), n);
                    }
                    nested(operand, 0, operand.length(), alone, found, split);
                }
            }
            i = end;
        }
    }

    /** The leftmost select of {@code operand}, made to yield nothing: its columns' names and no rows. */
    @SuppressWarnings("unchecked")
    private static String none(String operand, Method split) throws ReflectiveOperationException {
        String text = operand.strip();
        while (text.startsWith("(")) {
            int depth = 0;
            int end = 0;
            do {
                char c = text.charAt(end);
                if (c == '\'') {
                    end = text.indexOf('\'', end + 1);
                }
                depth += c == '(' ? 1 : c == ')' ? -1 : 0;
                end++;
            } while (depth > 0);
            text = ((List<String>) split.invoke(null, text.substring(1, end - 1))).getFirst().strip();
        }
        int where = clause(text, "WHERE");
        int group = clause(text, "GROUP BY");
        int stop = group < 0 ? text.length() : group;
        return where < 0 ? text.substring(0, stop) + " WHERE 1 = 0 " + text.substring(stop)
            : text.substring(0, where) + "WHERE 1 = 0 AND (" + text.substring(where + 5, stop) + ") " + text.substring(stop);
    }

    /** Where {@code word} stands in {@code text} outside brackets and strings, or -1. */
    private static int clause(String text, String word) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') {
                i = text.indexOf('\'', i + 1);
            }
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
            if (depth == 0 && i > 0 && Character.isWhitespace(text.charAt(i - 1)) && text.regionMatches(true, i, word, 0, word.length())) {
                return i;
            }
        }
        return -1;
    }

    /** The {@code WITH} list a union's first arm opens with, which its later arms read too, or empty. */
    private static String with(String first) {
        if (!first.strip().toUpperCase(Locale.ROOT).startsWith("WITH")) {
            return "";
        }
        int depth = 0;
        for (int i = 0; i < first.length(); i++) {
            char c = first.charAt(i);
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
            if (depth == 0 && first.regionMatches(true, i, "SELECT", 0, 6)) {
                return first.substring(0, i);
            }
        }
        return "";
    }
}
