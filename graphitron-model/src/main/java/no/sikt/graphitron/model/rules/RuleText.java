package no.sikt.graphitron.model.rules;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.QueryPart;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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

    /**
     * The configuration key a store's handle sets to have a graph's first reading write through its
     * stage tables as every later reading does, rather than as {@link #firstReading} lets it: what a
     * test comparing the two ways sets on one of its stores.
     */
    public static final String ALWAYS_STAGE = "graphitron.alwaysStage";

    /** The configuration key {@link #firstReading} sets, to the reading's {@link FirstReading}. */
    private static final String FIRST_READING = "graphitron.firstReading";

    private static final ConcurrentHashMap<String, String> TEXTS = new ConcurrentHashMap<>();

    private static final Set<String> VERIFIED = ConcurrentHashMap.newKeySet();

    private static final Set<String> FILTERED = ConcurrentHashMap.newKeySet();
    /** A generated key column's expression, by {@code TABLE.COLUMN}, fixed by the store's DDL. */
    private static final ConcurrentHashMap<String, String> GENERATED = new ConcurrentHashMap<>();

    private RuleText() {}

    /**
     * {@code dsl} for the first reading of {@code graph}, a graph the store holds no row of: a
     * relation no write of this reading has reached yet holds no row of the graph, so the
     * graph-sliced {@link #prune} would delete nothing and {@link #merge} would insert every staged
     * row, and they are skipped and written as one {@code INSERT} instead. {@link #stage} inserts
     * the rule's rows straight into the target, with no stage table; a relation whose rows a later
     * step reads from its stage, a supertype derived from it or a level the next step of a stepped
     * relation reads, is still filled through {@link #fill}, and its merge inserts from the stage.
     *
     * <p>Only the first write of a relation in the reading takes that path. A relation the reading
     * writes again, the next depth of a stepped relation, a second owner's slice, a pass updating
     * rows an earlier pass wrote, prunes and merges as every later reading does, since what it holds
     * by then is this reading's own rows.
     *
     * <p>The slices keyed by no graph, a classpath entry's, a catalog source's, an ordered
     * classpath's, take the same decision one grain up, through the overloads that take no graph:
     * the writer that inserts the parent row learns from the insert's own outcome that the reading
     * inserted it, and the relations keyed by it hold nothing of it, so their first write inserts
     * ({@link #merge(DSLContext, org.jooq.Table, List, List, List, Field, java.util.Collection,
     * java.util.Collection)}, {@link #insert}). A parent the reading did not insert is staged, pruned
     * and merged, whichever graph's reading it is.
     */
    public static DSLContext firstReading(DSLContext dsl, String graph) {
        var configuration = dsl.configuration().derive();
        configuration.data(FIRST_READING, new FirstReading(graph));
        return DSL.using(configuration);
    }

    /**
     * What a first reading has written: every relation a write of it reached, and those whose stage
     * table the first write of the relation opened and whose prune and merge are still to come.
     */
    private record FirstReading(String graph, Set<String> written, Set<String> inserting) {

        FirstReading(String graph) {
            this(graph, ConcurrentHashMap.newKeySet(), ConcurrentHashMap.newKeySet());
        }

        /** Notes a stage table opened for {@code relation}: inserting only where nothing wrote it before. */
        void opened(String relation) {
            if (written.add(relation)) {
                inserting.add(relation);
            } else {
                inserting.remove(relation);
            }
        }

        /** Notes a write of {@code relation} other than through its stage table. */
        void wrote(String relation) {
            written.add(relation);
            inserting.remove(relation);
        }
    }

    /** The first reading {@code dsl} writes for {@code graph}, or null where it is not one. */
    private static FirstReading reading(DSLContext dsl, String graph) {
        return dsl.configuration().data(FIRST_READING) instanceof FirstReading reading
            && reading.graph().equals(graph) ? reading : null;
    }

    /** Whether {@code target}'s staged rows go in by a plain insert, its prune and merge skipped. */
    private static boolean inserting(DSLContext dsl, org.jooq.Table<?> target, String graph) {
        var reading = reading(dsl, graph);
        return reading != null && reading.inserting().contains(relation(target));
    }

    private static String relation(org.jooq.Table<?> target) {
        return target.getName().toUpperCase(Locale.ROOT);
    }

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
        var text = prepared(gatherer, stage, rule);
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        if (Boolean.TRUE.equals(dsl.configuration().data(VERIFY_SHAPES))
                && VERIFIED.add(path + " " + names(columns))) {
            verify(dsl, path, text.templated(), columns, values);
        }
        if (dsl.configuration().data(FIRST_READING) instanceof FirstReading reading) {
            reading.wrote(relation(target));
        }
        String head = head(new Shape(Rendering.of(dsl), "write", target, names(key, false), List.of(),
                names(columns, false), null),
            () -> (key.isEmpty() ? "insert into " : "merge into ") + dsl.render(target)
                + " (" + quoted(dsl, columns) + ")"
                + (key.isEmpty() ? "" : " key (" + quoted(dsl, key) + ")") + "\n");
        return dsl.query(text.template(), text.parts(head, "", values)).execute();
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
        var text = prepared(gatherer, stage, rule);
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        return DSL.table(text.template(), (Object[]) text.parts("(\n", "\n)", values));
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
        if (dsl.configuration().data(FIRST_READING) instanceof FirstReading reading) {
            reading.wrote(relation(target));
        }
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
     * reading states again unchanged is not written at all: {@link #fill} stages the rule's rows,
     * {@link #prune} deletes the target's rows in the graph {@code parameters} binds first, among
     * those {@code only} admits, that the stage lacks by {@code key}, and {@link #merge} merges the
     * stage in. {@code columns} are the target's, which carry no mark, in the rule's select list's
     * order, leaving out a generated key column, which the stage generates as {@link #fill} says;
     * {@code parameters} bind {@code ?1} and on as {@link #write} binds them.
     *
     * <p>The one-relation case. A supertype with subtypes keyed into it calls the three apart, every
     * level filled first, then pruned leaf to root, then merged root to leaf. In a
     * {@linkplain #firstReading first reading} that has not yet written {@code target}, the rule's
     * rows are inserted into it directly, since no step reads this stage table.
     *
     * @return the rows deleted, updated and inserted
     */
    public static int stage(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> columns, org.jooq.Condition only, String gatherer,
                            String stage, String rule, Object... parameters) {
        String graph = (String) parameters[0];
        var reading = reading(dsl, graph);
        if (reading != null && reading.written().add(relation(target))) {
            return write(dsl, target, List.of(), columns, gatherer, stage, rule, parameters);
        }
        fill(dsl, target, key, columns, gatherer, stage, rule, parameters);
        return prune(dsl, target, key, only, graph) + merge(dsl, target, key, key, columns, graph);
    }

    /**
     * The session's stage table for {@code target}, {@code stage_<target>}, by name: what
     * {@link #fill} writes and {@link #prune} and {@link #merge} read, and what a stage deriving one
     * stage table from another selects from.
     */
    public static org.jooq.Table<org.jooq.Record> staged(org.jooq.Table<?> target) {
        return DSL.table(DSL.name(STAGE_PREFIX + target.getName().toUpperCase(Locale.ROOT)));
    }

    /**
     * What a {@linkplain #source source stage}'s name puts between its supertype's and the source's,
     * which no relation's name holds.
     */
    public static final String SOURCE_SEPARATOR = "__";

    /**
     * A stage no relation backs: the rows one source of {@code supertype} states, staged by that
     * source's rule and read through {@link #staged} by the step deriving the supertype's stage from
     * them, where the source holds nothing a reader needs beyond the supertype's row and so has no
     * table of its own. Its stage table is {@code stage_<supertype>__<source>}; it is
     * {@linkplain #fill filled} and never pruned or merged, there being no relation to prune or merge,
     * and {@code WriteTimes} counts its statements under the supertype. Its key lies within the
     * columns it is filled with, no relation's DDL generating one.
     */
    public static org.jooq.Table<org.jooq.Record> source(org.jooq.Table<?> supertype, String source) {
        return DSL.table(DSL.name(supertype.getName() + SOURCE_SEPARATOR + source));
    }

    /**
     * Stages the rows {@code rule} yields for {@code target}: its stage table, created where the
     * session has none, emptied, and filled from the rule's text. {@code columns} name the stage's
     * columns, typed as the fields given, in the rule's select list's order, and {@code key} its
     * primary key; they may be wider than the target's, a stage table carrying everything the levels
     * derived from it need. An empty {@code key} gives the stage none: a hierarchy's wide stage, whose
     * rows hold nullable columns of several levels and which only the levels derived from it read. A key column outside {@code columns} is one the target generates, and the
     * stage table generates it by the same expression, so nothing writes it. {@code parameters} bind
     * {@code ?1} and on as {@link #write} binds them.
     *
     * <p>The stage table is created {@code LOCAL TEMPORARY}, so no other session sees it, {@code NOT
     * PERSISTENT}, so its rows never reach the store's file, and {@code TRANSACTIONAL}, so creating it
     * commits nothing of the gatherer's open transaction; it is never dropped, since dropping a table
     * empties every session's statement cache. It is emptied with {@code DELETE}, since
     * {@code TRUNCATE} would commit. Two stages staging for one target share the table by its name,
     * so they declare the same columns.
     *
     * @return the rows staged
     * @throws IllegalStateException where an arm of the rule names no {@code ?1}, or where the store
     *         checks rule shapes and the rule's output columns are not {@code columns}
     */
    public static int fill(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                           List<? extends Field<?>> columns, String gatherer, String stage, String rule,
                           Object... parameters) {
        return insert(dsl, filling(dsl, target, key, columns), columns, gatherer, stage, rule, parameters);
    }

    /**
     * {@link #fill(DSLContext, org.jooq.Table, List, List, String, String, String, Object...)} from
     * several of {@code stage}'s rules, the stage table emptied once and each rule inserted by a
     * statement of its own, so H2 plans each alone: a level stated one rule file per rule, as a
     * claim relation is. {@code parameters} holds each rule's, in {@code rules}' order; no rule
     * leaves the stage empty.
     *
     * @return the rows staged
     */
    public static int fill(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                           List<? extends Field<?>> columns, String gatherer, String stage, List<String> rules,
                           List<Object[]> parameters) {
        String head = filling(dsl, target, key, columns);
        int rows = 0;
        for (int i = 0; i < rules.size(); i++) {
            rows += insert(dsl, head, columns, gatherer, stage, rules.get(i), parameters.get(i));
        }
        return rows;
    }

    /**
     * {@link #fill(DSLContext, org.jooq.Table, List, List, String, String, List, List)} where two of
     * the rules may state one row: each rule's rows are merged into the stage on {@code key} rather
     * than inserted, so a row a second rule states again is the row the first staged and not a key
     * collision. A level whose rows several kinds of site state, each kind a rule, is the case: one
     * name written at two kinds of site is one row. Every rule binds {@code parameters}.
     *
     * @return the rows the rules stated, a row two of them state counted once for each
     * @throws IllegalArgumentException where {@code key} is empty, a stage without one having
     *         nothing to merge on
     */
    public static int fillMerging(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                                  List<? extends Field<?>> columns, String gatherer, String stage,
                                  List<String> rules, Object... parameters) {
        if (key.isEmpty()) {
            throw new IllegalArgumentException("a stage merging " + rules + " needs a key to merge on");
        }
        String staged = open(dsl, target, key, columns);
        String head = head(new Shape(Rendering.of(dsl), "fill merging", target, names(key, false), List.of(),
                names(columns, false), null),
            () -> "merge into " + staged + " (" + quoted(dsl, columns) + ") key (" + quoted(dsl, key) + ")\n");
        int rows = 0;
        for (String rule : rules) {
            rows += insert(dsl, head, columns, gatherer, stage, rule, parameters);
        }
        return rows;
    }

    /**
     * Writes {@code rule}'s rows into an open stage table through {@code head}, the statement's
     * {@code insert into} or {@code merge into} with its column list, checked as {@link #fill} says.
     */
    private static int insert(DSLContext dsl, String head, List<? extends Field<?>> columns, String gatherer,
                              String stage, String rule, Object... parameters) {
        String path = gatherer + "/" + stage + "/" + rule;
        var text = prepared(gatherer, stage, rule);
        QueryPart[] values = new QueryPart[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            values[i] = DSL.val(parameters[i]);
        }
        if (Boolean.TRUE.equals(dsl.configuration().data(VERIFY_SHAPES))
                && VERIFIED.add(path + " " + names(columns))) {
            verify(dsl, path, text.templated(), columns, values);
        }
        return dsl.query(text.template(), text.parts(head, "", values)).execute();
    }

    /**
     * {@code target}'s stage table, {@linkplain #open opened}, and the head of a statement inserting
     * into it: {@code insert into} the stage with its column list, ending in a line break.
     */
    private static String filling(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                                  List<? extends Field<?>> columns) {
        String staged = open(dsl, target, key, columns);
        return head(new Shape(Rendering.of(dsl), "fill", target, List.of(), List.of(), names(columns, false), null),
            () -> "insert into " + staged + " (" + quoted(dsl, columns) + ")\n");
    }

    /**
     * {@link #fill(DSLContext, org.jooq.Table, List, List, String, String, String, Object...)} from
     * {@code rows} rather than a rule: a supertype's stage derived from its subtypes' staged rows,
     * which hold only this reading's graph, or a level whose rows a stage composes itself.
     *
     * @return the rows staged
     */
    public static int fill(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                           List<? extends Field<?>> columns, org.jooq.Select<?> rows) {
        open(dsl, target, key, columns);
        // A typed insert, which jOOQ renders once: a plain-SQL statement it renders a second time to
        // tell what kind of statement it is, which for this one means rendering the whole select again.
        @SuppressWarnings({"unchecked", "rawtypes"})
        var insert = dsl.insertInto(staged(target)).columns(columns).select((org.jooq.Select) rows);
        return insert.execute();
    }

    /**
     * {@link #fill(DSLContext, org.jooq.Table, List, List, String, String, String, Object...)} from
     * {@code rows} a stage computed in Java, each holding {@code columns}' values in their order: one
     * insert bound once per row.
     *
     * @return the rows staged
     */
    public static int fill(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                           List<? extends Field<?>> columns, List<Object[]> rows) {
        open(dsl, target, key, columns);
        if (rows.isEmpty()) {
            return 0;
        }
        var insert = dsl.insertInto(staged(target)).columns(columns)
            .values(Collections.nCopies(columns.size(), null));
        return IntStream.of(dsl.batch(insert, rows.toArray(new Object[0][])).execute()).sum();
    }

    /**
     * Deletes the rows of {@code target} in {@code graph}, among those {@code only} admits, that no row
     * of its stage table matches on {@code identity}: the rows of this owner's slice the reading no
     * longer states. {@code identity} is the key, or the key and the columns a row cannot change in
     * place, so a row whose kind changed is deleted here, its dependents with it, and inserted again by
     * {@link #merge}. Nothing, in a {@linkplain #firstReading first reading} whose first write of
     * {@code target} this is, the target holding no row of the graph.
     *
     * @return the rows deleted
     */
    public static int prune(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> identity,
                            org.jooq.Condition only, String graph) {
        if (inserting(dsl, target, graph)) {
            return 0;
        }
        return prune(dsl, target, identity, target.field("GRAPH_NAME", String.class).eq(graph).and(only));
    }

    /**
     * Deletes the rows of {@code target} that {@code slice} admits and no row of its stage table matches
     * on {@code identity}: {@link #prune(DSLContext, org.jooq.Table, List, org.jooq.Condition, String)}
     * for an owner whose slice is not a graph's, such as a capture's, whose slice is the sources its
     * reading opened. {@code slice} is a condition on {@code target} and names every row this owner
     * states, so a row outside it is another owner's or a reading's that did not run, and stays.
     *
     * @return the rows deleted
     */
    public static int prune(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> identity,
                            org.jooq.Condition slice) {
        return dsl.deleteFrom(target)
            .where(slice)
            .andNotExists(DSL.selectOne().from(staged(target).as("s")).where(sameRow(identity, target, "s")))
            .execute();
    }

    /**
     * Merges {@code target}'s stage table into it on {@code key}, within {@code graph}: a staged row
     * the target lacks is inserted, and one it holds is updated only where a column outside
     * {@code identity} differs, so a row the reading states again unchanged is not written. Only
     * those staged rows reach the merge at all, since H2 locks every row a merge's ON condition
     * matches, logging an undo entry and rewriting the row's page, before it tests a WHEN MATCHED
     * condition. A column in {@code identity} is never updated, {@link #prune} having deleted the
     * row where it changed. {@code columns} are the target's, by name, a subset of the stage's.
     *
     * <p>In a {@linkplain #firstReading first reading} whose first write of {@code target} this is,
     * every staged row is inserted, the target holding none of the graph's; a later merge of the
     * target in the reading merges.
     *
     * @return the rows updated and inserted
     */
    public static int merge(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> identity, List<? extends Field<?>> columns, String graph) {
        if (inserting(dsl, target, graph)) {
            reading(dsl, graph).wrote(relation(target));
            return insertStaged(dsl, target, columns, null);
        }
        return mergeWithin(dsl, target, key, identity, columns, true, null, DSL.val(graph));
    }

    /**
     * {@link #merge(DSLContext, org.jooq.Table, List, List, List, String)} for the staged rows whose
     * {@code round}, a column of the stage beside the target's, is {@code at}: a relation whose rows
     * key into its own, or into a level merged with it, merged a round at a time, the outermost
     * first. H2 checks a foreign key row by row, so a row inserted before the row it names is refused
     * however the statement ends. In a {@linkplain #firstReading first reading} whose first write of
     * {@code target} this stage is, each round is inserted, the rounds being disjoint.
     *
     * @return the rows updated and inserted
     */
    public static int merge(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> identity, List<? extends Field<?>> columns, String graph,
                            Field<Integer> round, int at) {
        if (inserting(dsl, target, graph)) {
            return insertStaged(dsl, target, columns, round, DSL.val(at));
        }
        return mergeWithin(dsl, target, key, identity, columns, true, round, DSL.val(graph), DSL.val(at));
    }

    /**
     * Merges {@code target}'s stage table into it on {@code key}, the target's whole primary key:
     * {@link #merge(DSLContext, org.jooq.Table, List, List, List, String)} for an owner whose slice is
     * not a graph's. The stage holds only the owner's rows, so matching on the whole key reaches no
     * other owner's row and the merge needs no slice of its own.
     *
     * @return the rows updated and inserted
     */
    public static int merge(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> identity, List<? extends Field<?>> columns) {
        return mergeWithin(dsl, target, key, identity, columns, false, null);
    }

    /**
     * {@link #merge(DSLContext, org.jooq.Table, List, List, List)} for an owner whose slice is a set
     * of parent rows, sources or a classpath, some of which this reading inserted: the staged rows
     * whose {@code parent} is one of {@code inserted} are inserted, and those whose parent is one of
     * {@code held} are merged. A parent row the reading inserted has nothing keyed by it, every
     * relation keyed by one hanging a foreign key on it with {@code ON DELETE CASCADE}, so its slice
     * holds nothing to prune or merge with; the caller prunes {@code held}'s slice alone. Where either
     * set is empty its statement is not issued at all, so a reading that inserted every parent it
     * opened plans no merge, and one that inserted none runs the merge it always did.
     *
     * <p>Only the first write of a relation's slices of a new parent inserts: a second owner's slice
     * of the same relation, or a second pass over it, merges as any later write does, since the
     * relation may by then hold the first owner's row on the key. {@code inserted} is decided where
     * the parent row is inserted, from that insert's own outcome, and reaches here through
     * {@link #insertable}.
     *
     * @return the rows updated and inserted
     */
    public static int merge(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                            List<? extends Field<?>> identity, List<? extends Field<?>> columns,
                            Field<String> parent, java.util.Collection<String> inserted,
                            java.util.Collection<String> held) {
        if (inserted.isEmpty()) {
            return held.isEmpty() ? 0 : merge(dsl, target, key, identity, columns);
        }
        if (held.isEmpty()) {
            return insertStaged(dsl, target, columns, null);
        }
        return insertStagedAmong(dsl, target, columns, parent, inserted)
            + mergeWithin(dsl, target, key, identity, columns, false, null, parent, held);
    }

    /**
     * {@code inserted} as the parents whose slices a reading may insert rather than stage, prune and
     * merge: all of them, or none where the store's handle sets {@link #ALWAYS_STAGE}, so a test
     * comparing the two ways switches every writer at one place.
     */
    public static Set<String> insertable(DSLContext dsl, java.util.Collection<String> inserted) {
        return Boolean.TRUE.equals(dsl.configuration().data(ALWAYS_STAGE)) ? Set.of() : Set.copyOf(inserted);
    }

    /**
     * Inserts {@code rows} into {@code target} itself, each holding {@code columns}' values in their
     * order, one insert bound once per row: the write a slice whose parent row this reading inserted
     * takes where no step reads its stage table, as {@link #stage} writes a first reading's rule
     * straight into its target.
     *
     * @return the rows inserted
     */
    public static int insert(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> columns,
                             List<Object[]> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        @SuppressWarnings({"unchecked", "rawtypes"})
        var insert = dsl.insertInto((org.jooq.Table) target).columns(columns)
            .values(Collections.nCopies(columns.size(), null));
        return IntStream.of(dsl.batch(insert, rows.toArray(new Object[0][])).execute()).sum();
    }

    /** Inserts {@code target}'s staged rows whose {@code parent} is one of {@code parents}, {@code columns} by name. */
    private static int insertStagedAmong(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> columns,
                                         Field<String> parent, java.util.Collection<String> parents) {
        var text = composed(new Shape(Rendering.of(dsl), "insert staged among " + parent.getName(), target,
                List.of(), List.of(), names(columns, false), null),
            () -> "insert into " + dsl.render(target) + " (" + quoted(dsl, columns) + ") select "
                + columns.stream().map(c -> "s." + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(", "))
                + " from " + dsl.render(DSL.name(STAGE_PREFIX + relation(target))) + " s"
                + " where s." + dsl.render(DSL.name(parent.getName())) + " = any({0})");
        return run(dsl, text, DSL.val(parents.toArray(String[]::new)));
    }

    /**
     * Inserts {@code target}'s staged rows, {@code columns} by name: all of them, or where {@code round}
     * is given those whose {@code round} is the one {@code bindings} binds.
     */
    private static int insertStaged(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> columns,
                                    Field<Integer> round, QueryPart... bindings) {
        var text = composed(new Shape(Rendering.of(dsl), "insert staged", target, List.of(), List.of(),
                names(columns, false), round == null ? null : round.getName()),
            () -> "insert into " + dsl.render(target) + " (" + quoted(dsl, columns) + ") select "
                + columns.stream().map(c -> "s." + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(", "))
                + " from " + dsl.render(DSL.name(STAGE_PREFIX + relation(target))) + " s"
                + (round == null ? "" : " where s." + dsl.render(DSL.name(round.getName())) + " = {0}"));
        return run(dsl, text, bindings);
    }

    /**
     * Merges {@code target}'s staged rows that differ from the target's into it on {@code key}: within
     * the graph {@code bindings} binds first where {@code sliced}, and of those only the round
     * {@code bindings} binds second where {@code round} is given.
     */
    private static int mergeWithin(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                                   List<? extends Field<?>> identity, List<? extends Field<?>> columns,
                                   boolean sliced, Field<Integer> round, QueryPart... bindings) {
        return mergeWithin(dsl, target, key, identity, columns, sliced, round, null, null, bindings);
    }

    /**
     * {@link #mergeWithin(DSLContext, org.jooq.Table, List, List, List, boolean, Field, QueryPart...)}
     * over the staged rows whose {@code parent} is one of {@code parents} alone, where both are given:
     * an owner merging its held parents' rows beside the rows of the parents it inserted. Never with
     * a graph's slice or a round, so the parents bind first.
     */
    private static int mergeWithin(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                                   List<? extends Field<?>> identity, List<? extends Field<?>> columns,
                                   boolean sliced, Field<Integer> round, Field<String> parent,
                                   java.util.Collection<String> parents, QueryPart... bindings) {
        if (parent != null && (sliced || round != null)) {
            throw new IllegalArgumentException("a merge among parents is no graph's slice and steps no round");
        }
        QueryPart[] bound = parent == null ? bindings : new QueryPart[] {DSL.val(parents.toArray(String[]::new))};
        var rest = columns.stream().filter(c -> !identity.contains(c)).toList();
        var text = composed(new Shape(Rendering.of(dsl),
                (sliced ? "merge sliced" : "merge") + (parent == null ? "" : " among " + parent.getName()), target,
                names(key, false), names(rest, false), names(columns, false),
                round == null ? null : round.getName()),
            () -> {
                String within = sliced ? "t." + dsl.render(DSL.name("GRAPH_NAME")) + " = {0} and " : "";
                String rows = round == null
                    ? parent == null ? "" : "s." + dsl.render(DSL.name(parent.getName())) + " = any({0}) and "
                    : "s." + dsl.render(DSL.name(round.getName())) + " = {1} and ";
                String staged = dsl.render(DSL.name(STAGE_PREFIX + target.getName().toUpperCase(Locale.ROOT)));
                String table = dsl.render(target);
                String keyed = key.stream()
                    .map(k -> "s." + dsl.render(DSL.name(k.getName())) + " = t." + dsl.render(DSL.name(k.getName())))
                    .collect(Collectors.joining(" and "));
                String unchanged = keyed + rest.stream().map(c -> " and t." + dsl.render(DSL.name(c.getName()))
                    + " is not distinct from s." + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining());
                String changed = "(select s.* from " + staged + " s where " + rows + "not exists (select 1 from "
                    + table + " t where " + within + unchanged + "))";
                String update = rest.isEmpty() ? "" : " when matched then update set "
                    + rest.stream().map(c -> dsl.render(DSL.name(c.getName())) + " = s."
                        + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(", "));
                return "merge into " + table + " t using " + changed + " s on (" + within
                    + keyed + ")" + update + " when not matched then insert (" + quoted(dsl, columns) + ") values ("
                    + columns.stream().map(c -> "s." + dsl.render(DSL.name(c.getName()))).collect(Collectors.joining(", "))
                    + ")";
            });
        return run(dsl, text, bound);
    }

    /**
     * How a context renders a name, which a composed statement's text depends on beside its
     * {@link Shape}: the module's contexts all render alike, and one that did not would compose its own.
     */
    private record Rendering(org.jooq.SQLDialect dialect, org.jooq.conf.RenderQuotedNames quoted,
                             org.jooq.conf.RenderNameCase nameCase, Boolean schema, Boolean catalog,
                             org.jooq.conf.RenderMapping mapping) {

        static Rendering of(DSLContext dsl) {
            var settings = dsl.settings();
            return new Rendering(dsl.dialect(), settings.getRenderQuotedNames(), settings.getRenderNameCase(),
                settings.isRenderSchema(), settings.isRenderCatalog(), settings.getRenderMapping());
        }
    }

    /**
     * What a statement this class composes from a target's names, rather than reads from a rule file,
     * is composed from: its {@code kind}, the target, and the names of the columns it lists.
     */
    private record Shape(Rendering rendering, String kind, org.jooq.Table<?> target, List<String> key,
                         List<String> rest, List<String> columns, String round) {}

    /** Each composed statement, cut at its parameters as a rule's text is, by its {@link Shape}. */
    private static final ConcurrentHashMap<Shape, Prepared> COMPOSED = new ConcurrentHashMap<>();

    /** Each composed head a rule's text is appended to, by its {@link Shape}. */
    private static final ConcurrentHashMap<Shape, String> HEADS = new ConcurrentHashMap<>();

    /**
     * The statement {@code shape} names, composed by {@code text} the first time and cut once, so
     * neither the names are rendered nor the text scanned for its placeholders at each execution.
     */
    private static Prepared composed(Shape shape, java.util.function.Supplier<String> text) {
        var prepared = COMPOSED.get(shape);
        if (prepared == null) {
            prepared = cut(text.get());
            COMPOSED.putIfAbsent(shape, prepared);
        }
        return prepared;
    }

    /** The head {@code shape} names, composed by {@code text} the first time. */
    private static String head(Shape shape, java.util.function.Supplier<String> text) {
        var head = HEADS.get(shape);
        if (head == null) {
            head = text.get();
            HEADS.putIfAbsent(shape, head);
        }
        return head;
    }

    /** Runs a composed statement, its placeholders bound to {@code bindings} in order. */
    private static int run(DSLContext dsl, Prepared text, QueryPart... bindings) {
        return dsl.query(text.template(), (Object[]) text.parts("", "", bindings)).execute();
    }

    /**
     * The stage table for {@code target}, created where the session has none, and emptied. A key
     * column outside {@code columns} is one the database generates on {@code target}, a nullable
     * column folded into a key a primary key can hold: the stage generates it by the target's own
     * expression, so the stage is keyed as the target is and {@link #prune} and {@link #merge} match
     * on it, while {@link #fill} and the merge's insert name only {@code columns}, never writing it.
     * Keying the stage on the generating columns instead would put a nullable column in its primary
     * key.
     *
     * @throws IllegalStateException where a key column outside {@code columns} is not generated
     */
    private static String open(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                               List<? extends Field<?>> columns) {
        if (dsl.configuration().data(FIRST_READING) instanceof FirstReading reading) {
            reading.opened(relation(target));
        }
        String name = STAGE_PREFIX + target.getName().toUpperCase(Locale.ROOT);
        var rendering = Rendering.of(dsl);
        String staged = head(new Shape(rendering, "stage", target, List.of(), List.of(), List.of(), null),
            () -> dsl.render(DSL.name(name)));
        // Two stages staging for one target declare the same columns, so the first declaration
        // stands for the name, as the first open in a session always has.
        var signature = signature(key, columns);
        var declaration = DECLARED.get(name);
        if (declaration == null || !declaration.signature().equals(signature)) {
            var stated = new Declaration(signature, declaration(dsl, target, key, columns, name, staged));
            var first = DECLARED.putIfAbsent(name, stated);
            declaration = first == null ? stated : first;
        }
        create(dsl, name, declaration.ddl());
        run(dsl, composed(new Shape(rendering, "empty stage", target, List.of(), List.of(), List.of(), null),
            () -> "delete from " + staged));
        return staged;
    }

    /** A stage table's columns and key as a stage states them, and the statement creating it. */
    private record Declaration(List<Object> signature, String ddl) {}

    /**
     * Every stage table this JVM has declared, by name: what a session that has none of them yet
     * creates all at once ({@link #create}).
     */
    private static final ConcurrentHashMap<String, Declaration> DECLARED = new ConcurrentHashMap<>();

    /**
     * The stage tables each connection's session holds, so a stage table is created once in a
     * session rather than asked for at every open. A session's local temporary tables outlive a
     * rollback and are never dropped, so the set only grows. Weak on the connection, so a closed
     * one's set goes with it.
     */
    private static final Map<Connection, Set<String>> CREATED =
        Collections.synchronizedMap(new WeakHashMap<>());

    /** What a stage table's statement is made from: each column's name and type, then the key's names. */
    private static List<Object> signature(List<? extends Field<?>> key, List<? extends Field<?>> columns) {
        var signature = new ArrayList<Object>(2 * columns.size() + key.size() + 1);
        for (Field<?> c : columns) {
            signature.add(c.getName());
            signature.add(c.getDataType());
        }
        signature.add("key");
        for (Field<?> k : key) {
            signature.add(k.getName());
            signature.add(k.getDataType());
        }
        return signature;
    }

    /** The statement creating {@code name}, the stage table {@code staged} for {@code target}. */
    private static String declaration(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> key,
                                      List<? extends Field<?>> columns, String name, String staged) {
        var declared = new ArrayList<String>();
        for (Field<?> c : columns) {
            declared.add(dsl.render(DSL.name(c.getName())) + " "
                + c.getDataType().getCastTypeName(dsl.configuration()));
        }
        for (Field<?> k : key) {
            if (!names(columns).contains(k.getName().toUpperCase(Locale.ROOT))) {
                declared.add(dsl.render(DSL.name(k.getName())) + " "
                    + k.getDataType().getCastTypeName(dsl.configuration())
                    + " generated always as (" + generation(dsl, target, k) + ")");
            }
        }
        // The key named, since a name the database picks may be one a store relation's key holds.
        return "create local temporary table if not exists " + staged + " ("
            + String.join(", ", declared)
            + (key.isEmpty() ? "" : ", constraint " + dsl.render(DSL.name(name + "_PK"))
                + " primary key (" + quoted(dsl, key) + ")")
            + ") not persistent transactional";
    }

    /**
     * Creates {@code name} in {@code dsl}'s session where the session has not got it, and with it
     * every other stage table declared so far that the session lacks. Creating a table with a key
     * moves H2's schema modification id, which empties the statement cache of every session on the
     * database, so a session that created its stage tables one at a time, as its stages first
     * reached each, planned everything it had cached again after each one; creating them together
     * empties the caches once.
     */
    private static void create(DSLContext dsl, String name, String ddl) {
        Connection connection = connection(dsl);
        if (connection == null) {
            dsl.execute(ddl);
            return;
        }
        Set<String> created;
        synchronized (CREATED) {
            created = CREATED.computeIfAbsent(connection, c -> new HashSet<>());
        }
        synchronized (created) {
            if (created.contains(name)) {
                return;
            }
            dsl.execute(ddl);
            created.add(name);
            for (var declared : DECLARED.entrySet()) {
                if (!created.contains(declared.getKey())) {
                    dsl.execute(declared.getValue().ddl());
                    created.add(declared.getKey());
                }
            }
        }
    }

    /** The JDBC connection behind {@code dsl}, unwrapped, or null where it cannot be had. */
    private static Connection connection(DSLContext dsl) {
        try {
            return dsl.connectionResult(c -> c.unwrap(Connection.class));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code column}'s generation expression on {@code target}, as the store's DDL declares it. */
    private static String generation(DSLContext dsl, org.jooq.Table<?> target, Field<?> column) {
        String table = target.getName().toUpperCase(Locale.ROOT);
        String name = column.getName().toUpperCase(Locale.ROOT);
        return GENERATED.computeIfAbsent(table + "." + name, k -> {
            String expression = dsl.select(DSL.field(DSL.name("GENERATION_EXPRESSION"), String.class))
                .from(DSL.table(DSL.name("INFORMATION_SCHEMA", "COLUMNS")))
                .where(DSL.field(DSL.name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
                .and(DSL.field(DSL.name("TABLE_NAME"), String.class).eq(table))
                .and(DSL.field(DSL.name("COLUMN_NAME"), String.class).eq(name))
                .and(DSL.field(DSL.name("IS_GENERATED"), String.class).eq("ALWAYS"))
                .fetchOne(0, String.class);
            if (expression == null) {
                throw new IllegalStateException(k + " is in the stage's key but not among its columns, and the"
                    + " database does not generate it");
            }
            return expression;
        });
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
     * The text, once each arm of it is seen to name {@code ?1}, an arm that does not reading every
     * graph's rows, and to hold no {@code LIKE}, {@code ILIKE} or {@code REGEXP}: H2 marks a
     * statement holding one to be planned again at every execution, cached or not, so a rule
     * spelling a prefix or suffix test that way pays its whole plan each time its stage runs.
     * {@code LEFT}, {@code RIGHT} and {@code POSITION} say the same and plan once.
     */
    private static String filtered(String path, String text) {
        if (FILTERED.add(path)) {
            var replanned = replanning(text);
            if (replanned != null) {
                FILTERED.remove(path);
                throw new IllegalStateException("rule " + path + " holds " + replanned + ", which H2 plans"
                    + " again at every execution; spell the test with LEFT, RIGHT or POSITION");
            }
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

    /**
     * The first of {@code LIKE}, {@code ILIKE} or {@code REGEXP} the text holds as a word outside a
     * string literal or a comment, or null where it holds none.
     */
    static String replanning(String text) {
        var upper = text.toUpperCase(Locale.ROOT);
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
            if (boundary(text, i - 1)) {
                for (String word : REPLANNING) {
                    if (upper.startsWith(word, i) && boundary(text, i + word.length())) {
                        return word;
                    }
                }
            }
            i++;
        }
        return null;
    }

    private static final List<String> REPLANNING = List.of("LIKE", "ILIKE", "REGEXP");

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
        return names(fields, true);
    }

    /** The fields' names, folded to upper case as H2 folds them where {@code folded}, else as given. */
    private static List<String> names(List<? extends Field<?>> fields, boolean folded) {
        return fields.stream().map(f -> folded ? f.getName().toUpperCase(Locale.ROOT) : f.getName()).toList();
    }

    private static String quoted(DSLContext dsl, List<? extends Field<?>> fields) {
        return fields.stream().map(f -> dsl.render(DSL.name(f.getName()))).collect(Collectors.joining(", "));
    }

    /**
     * A rule's text as it runs, checked as {@link #filtered} checks it and cut once at the places its
     * parameters bind: {@code chunks} are the text between them, each rendered as it stands
     * ({@link DSL#raw}), and {@code slots} the parameter each place binds, so a statement renders
     * as the template jOOQ would have made of the whole text, without jOOQ scanning the text for its
     * placeholders, character by character, at each execution and again when it classifies the
     * statement. The statement is the same text either way.
     *
     * @param templated the text, each {@code ?n} written as {@code {n-1}} ({@link #templated})
     * @param chunks    the text around the placeholders, one more than there are slots
     * @param slots     the parameter index of each placeholder, in order
     * @param template  the short template the parts fill, one placeholder a part
     */
    record Prepared(String templated, List<String> chunks, int[] slots, String template) {

        Prepared(String templated, List<String> chunks, int[] slots) {
            this(templated, chunks, slots, template(chunks.size() + slots.length));
        }

        private static String template(int parts) {
            var template = new StringBuilder();
            for (int i = 0; i < parts; i++) {
                template.append('{').append(i).append('}');
            }
            return template.toString();
        }

        /** The parts, {@code before} the first chunk and {@code after} the last, each slot its value. */
        QueryPart[] parts(String before, String after, QueryPart[] values) {
            var parts = new QueryPart[chunks.size() + slots.length];
            for (int i = 0; i < chunks.size(); i++) {
                String chunk = chunks.get(i);
                if (i == 0) {
                    chunk = before + chunk;
                }
                if (i == chunks.size() - 1) {
                    chunk = chunk + after;
                }
                parts[2 * i] = DSL.raw(chunk);
                if (i < slots.length) {
                    if (slots[i] >= values.length) {
                        throw new IllegalArgumentException("the rule binds ?" + (slots[i] + 1) + " and is given "
                            + values.length + " parameters");
                    }
                    parts[2 * i + 1] = values[slots[i]];
                }
            }
            return parts;
        }
    }

    /** Each rule's {@link Prepared} text, by path, made the first time a stage runs it. */
    private static final ConcurrentHashMap<String, Prepared> PREPARED = new ConcurrentHashMap<>();

    /** {@code rule}'s text from {@code stage}'s folder, checked and cut at its parameters. */
    private static Prepared prepared(String gatherer, String stage, String rule) {
        String path = gatherer + "/" + stage + "/" + rule;
        var prepared = PREPARED.get(path);
        if (prepared == null) {
            prepared = cut(templated(filtered(path, of(gatherer, stage, rule))));
            PREPARED.putIfAbsent(path, prepared);
        }
        return prepared;
    }

    /**
     * {@code templated} cut at each {@code {n}} outside a string literal or a comment, where
     * {@link #templated} put them.
     */
    static Prepared cut(String templated) {
        var chunks = new ArrayList<String>();
        var slots = new ArrayList<Integer>();
        int start = 0;
        int i = 0;
        while (i < templated.length()) {
            char c = templated.charAt(i);
            if (c == '\'') {
                int end = i + 1;
                while (end < templated.length()) {
                    if (templated.charAt(end) == '\'') {
                        if (end + 1 < templated.length() && templated.charAt(end + 1) == '\'') {
                            end += 2;
                            continue;
                        }
                        break;
                    }
                    end++;
                }
                i = end + 1;
            } else if (c == '-' && templated.startsWith("--", i)) {
                int end = templated.indexOf('\n', i);
                i = end < 0 ? templated.length() : end;
            } else if (c == '{' && i + 1 < templated.length() && Character.isDigit(templated.charAt(i + 1))) {
                int end = i + 1;
                while (end < templated.length() && Character.isDigit(templated.charAt(end))) {
                    end++;
                }
                if (end < templated.length() && templated.charAt(end) == '}') {
                    chunks.add(templated.substring(start, i));
                    slots.add(Integer.parseInt(templated.substring(i + 1, end)));
                    start = end + 1;
                    i = end + 1;
                } else {
                    i = end;
                }
            } else {
                i++;
            }
        }
        chunks.add(templated.substring(start));
        return new Prepared(templated, List.copyOf(chunks),
            slots.stream().mapToInt(Integer::intValue).toArray());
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
