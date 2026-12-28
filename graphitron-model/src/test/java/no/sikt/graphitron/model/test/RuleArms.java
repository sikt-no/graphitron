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

    static void ask(Connection connection, String sql, List<Object> values) {
        for (var held : HELD.computeIfAbsent(sql, RuleArms::held)) {
            for (var arm : held.rule().arms()) {
                var yield = YIELD.computeIfAbsent(arm, a -> new AtomicInteger(-1));
                if (yield.get() == 1) {
                    continue;
                }
                try (var statement = connection.prepareStatement(arm.sql())) {
                    for (int i = 0; i < arm.binds().size(); i++) {
                        int place = held.rule().binds().indexOf(arm.binds().get(i));
                        statement.setObject(i + 1, values.get(held.offset() + place));
                    }
                    try (var rows = statement.executeQuery()) {
                        yield.set(rows.next() ? 1 : Math.max(0, yield.get()));
                    }
                } catch (SQLException | RuntimeException e) {
                    FAILURES.putIfAbsent(arm, String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
                }
            }
        }
    }

    static String report() {
        var out = new StringBuilder();
        YIELD.forEach((arm, yield) -> out.append(arm.rule()).append('\t').append(arm.index()).append('\t')
            .append(yield.get()).append('\t').append(FAILURES.getOrDefault(arm, "")).append('\n'));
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
                if (texts.size() == 1) {
                    continue;
                }
                String with = with(texts.getFirst());
                var found = new ArrayList<Arm>();
                for (int i = 0; i < texts.size(); i++) {
                    String arm = (i == 0 ? "" : with) + texts.get(i).strip().replaceFirst("(?i)^ALL\\b", "");
                    found.add(new Arm(file.gatherer() + "/" + file.stage() + "/" + file.rule(), i + 1,
                        PLACEHOLDER.matcher(arm).replaceAll(m -> m.group(1).equals("1") ? "CAST(? AS VARCHAR)" : "?"),
                        binds(arm)));
                }
                rules.add(new Rule(key(text), binds(text), found));
            }
            return rules;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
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
