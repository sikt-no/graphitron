package no.sikt.graphitron.model.rules;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.QueryPart;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * A stage's rule as SQL text, which is the stage's own implementation and not model: a file
 * {@code <gatherer>/<stage>/<rule>.sql} under {@value #ROOT} on this module's classpath, read by the
 * stage that runs it and by nothing else. The text is the query its stage writes from, unwrapped:
 * {@link #write} names the target's columns explicitly and appends the text, which runs as written,
 * never parsed into jOOQ's model. A derived table around it would be one more query H2 keeps a copy
 * of its tokens for in every cached write.
 *
 * <p>The text filters every arm by the graph, {@code ?1}, and ends each select list with the
 * reading's instant, {@code ?2}, the target's mark. Its select list names the target's columns in
 * the order its stage lists them. An arm that names no {@code ?1} would read every graph, so writing
 * from such a text fails.
 *
 * <p>A rule not yet moved is still a view in {@code graphitron-model.sql}; the stage reading it names
 * its generated table as before.
 */
public final class RuleText {

    /** The classpath directory the gatherers' folders live in. */
    public static final String ROOT = "/no/sikt/graphitron/model/";

    /**
     * The configuration key a store's handle sets to have every rule's output columns checked
     * against its stage's column list on the rule's first write in this JVM. Off in production,
     * where the check would prepare each rule twice; the test harness sets it on every store.
     */
    public static final String VERIFY_SHAPES = "graphitron.verifyRuleShapes";

    private static final ConcurrentHashMap<String, String> TEXTS = new ConcurrentHashMap<>();

    private static final Set<String> VERIFIED = ConcurrentHashMap.newKeySet();

    private static final Set<String> FILTERED = ConcurrentHashMap.newKeySet();

    private RuleText() {}

    /**
     * The rule's text, from its stage's folder.
     *
     * @throws IllegalStateException where the stage's folder holds no such file, a stage naming a
     *         rule it has not written being a defect in this module
     */
    public static String of(String gatherer, String stage, String rule) {
        return TEXTS.computeIfAbsent(gatherer + "/" + stage + "/" + rule + ".sql", RuleText::read);
    }

    /**
     * Writes the rows {@code rule} yields into {@code target}: {@code MERGE INTO target (columns)
     * KEY (key)} followed by the rule's text, or {@code INSERT INTO} where {@code key} is empty and
     * nothing the rule yields can already be there. {@code parameters} bind {@code ?1}, {@code ?2}
     * and on, the graph and the reading's instant first.
     *
     * @return the rows written
     * @throws IllegalStateException where an arm of the rule names no {@code ?1}, or where the store
     *         checks rule shapes and the rule's output columns are not {@code columns}, name for name
     *         and in order
     */
    public static int write(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> columns, String gatherer, String stage, String rule,
                            Object... parameters) {
        String path = gatherer + "/" + stage + "/" + rule;
        String text = templated(filtered(path, of(gatherer, stage, rule)));
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        if (Boolean.TRUE.equals(dsl.configuration().data(VERIFY_SHAPES))
                && VERIFIED.add(path + " " + names(columns))) {
            verify(dsl, path, text, columns, values);
        }
        String head = (key.isEmpty() ? "insert into " : "merge into ") + dsl.render(target)
            + " (" + quoted(dsl, columns) + ")"
            + (key.isEmpty() ? "" : " key (" + quoted(dsl, key) + ")");
        return dsl.query(head + "\n" + text, values).execute();
    }

    /**
     * The rule's rows as a derived table, for a stage that does more with them than one write: merges
     * a round at a time to a fixpoint, or writes one rule into several relations. {@code parameters}
     * bind {@code ?1} and on as {@link #write} binds them; the text is checked the same way, every arm
     * naming {@code ?1}. Its columns are read by name, in upper case as H2 folds them.
     *
     * @throws IllegalStateException where an arm of the rule names no {@code ?1}
     */
    public static org.jooq.Table<org.jooq.Record> table(String gatherer, String stage, String rule,
                                                        Object... parameters) {
        String path = gatherer + "/" + stage + "/" + rule;
        String text = templated(filtered(path, of(gatherer, stage, rule)));
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        return DSL.table("(\n" + text + "\n)", (Object[]) values);
    }

    /**
     * {@code row}'s {@code columns} equal to the rule row's of the same names under {@code alias}, a
     * nullable column compared as not distinct: the match a stage sweeping its rows against
     * {@link #table} and inserting the rule's missing ones reads, where no upsert key fits.
     */
    public static org.jooq.Condition sameRow(List<? extends Field<?>> columns, org.jooq.Table<?> row,
                                             String alias) {
        org.jooq.Condition same = DSL.noCondition();
        for (Field<?> column : columns) {
            same = same.and(matching(row.field(column), DSL.field(DSL.name(alias, column.getName()))));
        }
        return same;
    }

    /**
     * The rule rows {@link #table} yields under {@code alias} for {@code columns}, by name, in the
     * order given: the select a stage inserts from where it writes only the rows not yet there.
     */
    public static List<Field<?>> columns(List<? extends Field<?>> columns, String alias) {
        var named = new ArrayList<Field<?>>();
        for (Field<?> column : columns) {
            named.add(DSL.field(DSL.name(alias, column.getName()), column.getDataType()));
        }
        return named;
    }

    /**
     * Inserts the rows {@code rule} yields whose {@code key} {@code target} does not hold yet, the rule
     * read as {@link #table} reads it and matched by {@link #sameRow}; a row already there is left as it
     * is, its mark with it. With {@link #sweep} before it, the write where no upsert should touch a row
     * the reading states again.
     *
     * @return the rows inserted
     */
    public static int add(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                          List<? extends Field<?>> columns, String gatherer, String stage, String rule,
                          Object... parameters) {
        var present = target.as("present");
        return dsl.insertInto(target).columns(columns)
            .select(DSL.select(columns(columns, "r")).from(table(gatherer, stage, rule, parameters).as("r"))
                .whereNotExists(DSL.selectOne().from(present).where(sameRow(key, present, "r"))))
            .execute();
    }

    /**
     * Deletes the rows of {@code target} in the graph {@code parameters} binds first, among those
     * {@code only} admits, whose {@code key} none of {@code rule}'s rows state, the rule read as
     * {@link #table} reads it and matched by {@link #sameRow}: what a reading no longer finds, so a row
     * the reading states again is left as it is rather than deleted and written anew.
     *
     * @return the rows deleted
     */
    public static int sweep(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            org.jooq.Condition only, String gatherer, String stage, String rule,
                            Object... parameters) {
        return sweep(dsl, target, only, sameRow(key, target, "r"), gatherer, stage, rule, parameters);
    }

    /**
     * {@link #sweep(DSLContext, org.jooq.Table, List, org.jooq.Condition, String, String, String, Object...)}
     * where {@code stated}, over {@code target} and the rule's rows under the alias {@code r}, says which
     * rule row states a target row: for a rule naming the key otherwise, or one whose rows must still
     * state a row before a row it hangs on is rewritten, as a parameter binding its fill.
     */
    public static int sweep(DSLContext dsl, org.jooq.Table<?> target, org.jooq.Condition only,
                            org.jooq.Condition stated, String gatherer, String stage, String rule,
                            Object... parameters) {
        return dsl.deleteFrom(target)
            .where(target.field("GRAPH_NAME", String.class).eq((String) parameters[0]), only)
            .andNotExists(DSL.selectOne().from(table(gatherer, stage, rule, parameters).as("r")).where(stated))
            .execute();
    }

    /**
     * Writes the rows {@code rule} yields into {@code target} through a stage table, so a row the
     * reading states again unchanged is not written at all. The rule's rows go into the session's own
     * {@code stage_<target>}, emptied first; the target's rows in the graph {@code parameters} binds
     * first, among those {@code only} admits, that the stage lacks by {@code key} are deleted; and the
     * stage is merged in, a row updated only where a column outside {@code key} differs and inserted
     * where it is new. {@code columns} are the target's, which carry no mark, in the rule's select
     * list's order; {@code parameters} bind {@code ?1} and on as {@link #write} binds them.
     *
     * <p>The stage table is created {@code LOCAL TEMPORARY}, so no other session sees it, {@code NOT
     * PERSISTENT}, so its rows never reach the store's file, and {@code TRANSACTIONAL}, so creating it
     * commits nothing of the gatherer's open transaction; it is created where the session has none and
     * never dropped, since dropping a table empties every session's statement cache. It is emptied
     * with {@code DELETE}, since {@code TRUNCATE} would commit.
     *
     * @return the rows deleted, updated and inserted
     */
    public static int stage(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> columns, org.jooq.Condition only, String gatherer,
                            String stage, String rule, Object... parameters) {
        String path = gatherer + "/" + stage + "/" + rule;
        String text = templated(filtered(path, of(gatherer, stage, rule)));
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        if (Boolean.TRUE.equals(dsl.configuration().data(VERIFY_SHAPES))
                && VERIFIED.add(path + " " + names(columns))) {
            verify(dsl, path, text, columns, values);
        }
        String name = STAGE_PREFIX + target.getName().toUpperCase(Locale.ROOT);
        String staged = dsl.render(DSL.name(name));
        // The key named, since a name the database picks may be one a store relation's key holds.
        dsl.execute("create local temporary table if not exists " + staged + " ("
            + columns.stream().map(c -> dsl.render(DSL.name(c.getName())) + " "
                + c.getDataType().getCastTypeName(dsl.configuration()))
                .collect(Collectors.joining(", "))
            + ", constraint " + dsl.render(DSL.name(name + "_PK")) + " primary key (" + quoted(dsl, key) + "))"
            + " not persistent transactional");
        dsl.execute("delete from " + staged);
        dsl.query("insert into " + staged + " (" + quoted(dsl, columns) + ")\n" + text, values).execute();
        String table = dsl.render(target);
        String graph = dsl.render(DSL.name("GRAPH_NAME"));
        String keyed = key.stream()
            .map(k -> "s." + dsl.render(DSL.name(k.getName())) + " = t." + dsl.render(DSL.name(k.getName())))
            .collect(Collectors.joining(" and "));
        int changed = dsl.query("delete from " + table + " t where t." + graph + " = {0} and {1}"
                + " and not exists (select 1 from " + staged + " s where " + keyed + ")",
            DSL.val(parameters[0]), only).execute();
        var rest = columns.stream().filter(c -> !key.contains(c)).toList();
        String update = rest.isEmpty() ? "" : " when matched and ("
            + rest.stream().map(c -> "t." + dsl.render(DSL.name(c.getName())) + " is distinct from s."
                + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(" or "))
            + ") then update set "
            + rest.stream().map(c -> dsl.render(DSL.name(c.getName())) + " = s." + dsl.render(DSL.name(c.getName())))
                .collect(Collectors.joining(", "));
        changed += dsl.query("merge into " + table + " t using " + staged + " s on (t." + graph + " = {0} and "
                + keyed + ")" + update + " when not matched then insert (" + quoted(dsl, columns) + ") values ("
                + columns.stream().map(c -> "s." + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(", "))
                + ")",
            DSL.val(parameters[0])).execute();
        return changed;
    }

    /**
     * The prefix of a stage table's name: {@code WriteTimes} counts a stage table's statements under
     * the relation it stages for, and no rows of it.
     */
    public static final String STAGE_PREFIX = "STAGE_";

    @SuppressWarnings("unchecked")
    private static <T> org.jooq.Condition matching(Field<T> stored, Field<?> rule) {
        Field<T> typed = (Field<T>) rule;
        return stored.getDataType().nullable() ? stored.isNotDistinctFrom(typed) : stored.eq(typed);
    }

    /**
     * The text, once each arm of it is seen to name {@code ?1}: an arm that does not reads every
     * graph's rows.
     */
    private static String filtered(String path, String text) {
        if (FILTERED.add(path)) {
            var arms = arms(text);
            for (int i = 0; i < arms.size(); i++) {
                if (!templated(arms.get(i)).contains("{0}")) {
                    FILTERED.remove(path);
                    throw new IllegalStateException("rule " + path + " arm " + i + " names no ?1: an arm"
                        + " filters by the graph, or it reads every graph's rows");
                }
            }
        }
        return text;
    }

    /** The rule's output columns against the stage's list, read off a run that yields no row. */
    private static void verify(DSLContext dsl, String path, String text, List<? extends Field<?>> columns,
                               QueryPart[] values) {
        var yielded = dsl.resultQuery("select * from (\n" + text + "\n) q where 1 = 0", values)
            .fetch().fields();
        var got = new ArrayList<String>();
        for (var field : yielded) {
            got.add(field.getName().toUpperCase(Locale.ROOT));
        }
        if (!got.equals(names(columns))) {
            throw new IllegalStateException("rule " + path + " yields " + got + " where its stage writes "
                + names(columns) + "; a rule's select list names its target's columns in its stage's order");
        }
    }

    private static List<String> names(List<? extends Field<?>> fields) {
        return fields.stream().map(f -> f.getName().toUpperCase(Locale.ROOT)).toList();
    }

    private static String quoted(DSLContext dsl, List<? extends Field<?>> fields) {
        return fields.stream().map(f -> dsl.render(DSL.name(f.getName()))).collect(Collectors.joining(", "));
    }

    /**
     * The text with each {@code ?n} outside a string literal or a comment written as jOOQ's
     * {@code {n-1}}, so the parameters bind through the template and the statement stays one jOOQ
     * runs and times.
     */
    static String templated(String text) {
        var out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'') {
                int end = i + 1;
                while (end < text.length()) {
                    if (text.charAt(end) == '\'') {
                        if (end + 1 < text.length() && text.charAt(end + 1) == '\'') {
                            end += 2;
                            continue;
                        }
                        break;
                    }
                    end++;
                }
                out.append(text, i, Math.min(end + 1, text.length()));
                i = end + 1;
            } else if (c == '-' && text.startsWith("--", i)) {
                int end = text.indexOf('\n', i);
                end = end < 0 ? text.length() : end;
                out.append(text, i, end);
                i = end;
            } else if (c == '?' && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) {
                int end = i + 1;
                while (end < text.length() && Character.isDigit(text.charAt(end))) {
                    end++;
                }
                out.append('{').append(Integer.parseInt(text.substring(i + 1, end)) - 1).append('}');
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** The text's top-level arms, split at each {@code UNION} outside brackets, strings and comments. */
    static List<String> arms(String text) {
        var arms = new ArrayList<String>();
        var upper = text.toUpperCase(Locale.ROOT);
        int depth = 0;
        int start = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'') {
                i = text.indexOf('\'', i + 1);
                i = i < 0 ? text.length() : i + 1;
                continue;
            }
            if (c == '-' && text.startsWith("--", i)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? text.length() : end;
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && upper.startsWith("UNION", i) && boundary(text, i - 1)
                && boundary(text, i + 5)) {
                arms.add(text.substring(start, i));
                start = i + 5;
            }
            i++;
        }
        arms.add(text.substring(start));
        return arms;
    }

    private static boolean boundary(String text, int at) {
        return at < 0 || at >= text.length()
            || !(Character.isLetterOrDigit(text.charAt(at)) || text.charAt(at) == '_');
    }

    private static String read(String path) {
        String text;
        try (InputStream in = RuleText.class.getResourceAsStream(ROOT + path)) {
            if (in == null) {
                throw new IllegalStateException("no rule file " + ROOT + path + " on the classpath");
            }
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("could not read " + ROOT + path, e);
        }
        return text;
    }
}
