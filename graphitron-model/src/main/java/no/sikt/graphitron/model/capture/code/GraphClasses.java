package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.tables.records.CodeGraphClassRecord;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.MergeMatchedThenStep;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_DECLARED_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_EXIT;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_VERSION;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASS_READING;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASS_READING_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static org.jooq.impl.DSL.any;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.unnest;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.when;

/**
 * The writer of {@code code_graph_class}: the class each name on a graph's classpath resolves to,
 * the copy on the first of the graph's entries declaring it.
 *
 * <p>The code gatherer's anchor stage. Its reading writes every entry's classes keyed by the entry,
 * whatever else was read beside it, so a name two entries declare is two classes; which one the
 * graph sees is a question about the graph, answered here once from the graph's entries and their
 * positions, which the gatherers this one depends on have already written.
 *
 * <p>Run on every capture of the graph whose configuration, its classpath in order among it, is not
 * the one {@code code_graph_class_reading} says the rows were derived under, or whose claimed
 * entries and their {@code code_entry_version} are not the ones it recorded beside it, by this
 * graph's capture or another's: the order is the graph's, and a winning entry leaving hands its
 * names to the next entry declaring them, which no reading of the remaining entries would notice.
 * Any other capture leaves the rows as they are, an entry opened again with its classes as they
 * were among them. Staged: the rule's rows and both
 * reachabilities are computed in the stage table, the merge writes only a row whose declaring entry
 * or whose answer moved, and the prune deletes the names no entry declares any longer.
 *
 * <p>Then whether each class is a jOOQ record, which is a question about the graph for the same
 * reason: the chain above a class runs through whichever copy of each supertype name the graph
 * sees. Decided over the edges the reading stated, {@code code_class_declared_supertype}, and the
 * names {@link ClassExits} derived from them per entry, and never by reading a class the reading did
 * not read.
 */
public final class GraphClasses {

    private GraphClasses() {}

    /** The type every jOOQ record is, and the anchor the reachability grows down from. */
    private static final String JOOQ_RECORD = "org.jooq.Record";

    /** The graph's classes as this derivation stages them, which the reachabilities read and raise. */
    private static final no.sikt.graphitron.model.tables.CodeGraphClass STAGED = CODE_GRAPH_CLASS.rename(
        org.jooq.impl.DSL.name(RuleText.STAGE_PREFIX + CODE_GRAPH_CLASS.getName().toUpperCase(java.util.Locale.ROOT)));

    /** Far more rounds than any hierarchy is deep; reaching it means a round stopped converging. */
    private static final int ROUND_LIMIT = 1000;

    /** Stages every name the graph's classpath declares and what each is, then merges what moved. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A reading for no graph is the classpath census alone: there is no graph whose classes to
        // state, and no reading of them to record.
        if (graph == null) {
            return;
        }
        var g = STORE_GRAPH;
        String configuration = dsl.select(g.CONFIGURATION_STAMP).from(g)
            .where(g.GRAPH_NAME.eq(graph)).fetchOne(g.CONFIGURATION_STAMP);
        if (derivedFrom(dsl, graph, configuration)) {
            return;
        }
        var target = CODE_GRAPH_CLASS;
        // Each row staged once, as no record: the reachabilities below raise the records and the
        // classes reaching an unread name in the stage, and the merge writes only what moved.
        var key = target.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(target.GRAPH_NAME, target.CLASS_NAME, target.SOURCE_NAME,
            target.IS_JOOQ_RECORD, target.UNREAD_SUPERTYPE_NAME);
        RuleText.fill(dsl, target, key, columns, "code", "graph-classes", "code_graph_class_rule", graph);
        jooqRecords(dsl, graph, Entries.of(dsl, graph));
        RuleText.prune(dsl, target, key, noCondition(), graph);
        RuleText.merge(dsl, target, key, key, columns, graph);
        var r = CODE_GRAPH_CLASS_READING;
        var e = CODE_GRAPH_CLASS_READING_ENTRY;
        dsl.deleteFrom(r).where(r.GRAPH_NAME.eq(graph)).execute();
        dsl.insertInto(r, r.GRAPH_NAME, r.CONFIGURATION_STAMP)
            .values(graph, configuration)
            .execute();
        dsl.insertInto(e, e.GRAPH_NAME, e.SOURCE_NAME, e.RELATION_NAME, e.VERSION)
            .select(versions(dsl, graph))
            .execute();
    }

    /**
     * Whether the graph's rows were derived under {@code configuration} from the versions of the
     * classes the graph's entries now hold. Each entry's {@code code_entry_version} moves whenever its
     * classes or their supertypes are written, by whichever graph's capture, so the set of claimed
     * entries and their versions equal to the set the derivation recorded says nothing it read has
     * moved: an entry the graph stopped claiming leaves the set, one it newly claims joins it, and
     * an entry opened or verified with its classes as they were leaves it as it is. Compared as equal
     * values, never one capture's instant against another's. The configuration's stamp is committed
     * before this gatherer runs, so a capture stopped in between leaves a stamp the record does not
     * hold, and the next one derives.
     */
    private static boolean derivedFrom(DSLContext dsl, String graph, String configuration) {
        var r = CODE_GRAPH_CLASS_READING;
        var record = dsl.selectFrom(r).where(r.GRAPH_NAME.eq(graph)).fetchOne();
        if (configuration == null || record == null
                || !configuration.equals(record.getConfigurationStamp())) {
            return false;
        }
        var e = CODE_GRAPH_CLASS_READING_ENTRY;
        var recorded = dsl.select(e.SOURCE_NAME, e.RELATION_NAME, e.VERSION).from(e)
            .where(e.GRAPH_NAME.eq(graph))
            .fetchSet(row -> List.<Object>of(row.value1(), row.value2(), row.value3()));
        var current = dsl.fetch(versions(dsl, graph))
            .intoSet(row -> List.<Object>of(row.value2(), row.value3(), row.value4()));
        return recorded.equals(current);
    }

    /** The version of each versioned relation's rows of every entry the graph claims, under the graph. */
    private static org.jooq.Select<org.jooq.Record4<String, String, String, Long>> versions(DSLContext dsl,
                                                                                         String graph) {
        var m = STORE_GRAPH_SOURCE;
        var v = CODE_ENTRY_VERSION;
        return dsl.select(m.GRAPH_NAME, v.SOURCE_NAME, v.RELATION_NAME, v.VERSION).from(m)
            .join(v).on(v.SOURCE_NAME.eq(m.SOURCE_NAME))
            .where(m.GRAPH_NAME.eq(graph));
    }

    /**
     * The graph's entries split by whether the graph sees the entry's own copy of every class it
     * declares. A clean entry's chains run through the entry's copies until they leave it, so its
     * {@code code_class_exit} rows say what each chain reaches there; the rest are read edge by edge.
     */
    private record Entries(List<String> clean, List<String> unclean) {

        static Entries of(DSLContext dsl, String graph) {
            var c = STAGED;
            var k = CODE_CLASS;
            Field<Integer> n = count();
            Map<String, Integer> seen = dsl.select(c.SOURCE_NAME, n).from(c)
                .where(c.GRAPH_NAME.eq(graph))
                .groupBy(c.SOURCE_NAME)
                .fetchMap(c.SOURCE_NAME, n);
            Map<String, Integer> declared = seen.isEmpty() ? Map.of() : dsl.select(k.SOURCE_NAME, n).from(k)
                .where(k.SOURCE_NAME.eq(any(val(seen.keySet().toArray(String[]::new)))))
                .groupBy(k.SOURCE_NAME)
                .fetchMap(k.SOURCE_NAME, n);
            var clean = new ArrayList<String>();
            var unclean = new ArrayList<String>();
            seen.forEach((source, rows) -> (rows.equals(declared.get(source)) ? clean : unclean).add(source));
            return new Entries(List.copyOf(clean), List.copyOf(unclean));
        }
    }

    /**
     * Whether each of the graph's classes is a jOOQ record: TRUE where its chain reaches
     * {@code org.jooq.Record}, NULL with the least unread name where it reaches a name the graph
     * reads no class of, FALSE otherwise.
     *
     * <p>Two anchored reachabilities, each grown downward one hop per round until a round changes
     * nothing, and never an all-pairs closure: the classes reaching the record, then, among the rest,
     * the classes reaching a name the graph does not read. A hop is an edge of an unclean entry's
     * class, or a clean entry's class to a name its chain leaves the entry at: inside a clean entry
     * every name is one the graph reads as the entry's, so the record and the unread names lie at
     * those names or beyond them. Each round reaches only the classes naming what the round before
     * settled, so the work follows the records and the unread chains rather than the graph's
     * classes. Every row arrives written FALSE, with no unread name, so a class neither reachability
     * reaches is never written again. A round only ever raises a FALSE or lowers a name, so it
     * terminates on any edge set, a cycle a broken classpath could hold included; the round limit is
     * the guard should that ever fail. Recomputed whole on every capture, as the names it reads are.
     */
    private static void jooqRecords(DSLContext dsl, String graph, Entries entries) {
        var c = STAGED;
        dsl.update(c)
            .set(c.IS_JOOQ_RECORD, inline(true))
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.CLASS_NAME.eq(JOOQ_RECORD))
            .execute();
        // A class naming a record, or naming a class this graph already knows to be one, grown from
        // the names a round settled to the classes naming them and no further. The name is the anchor
        // rather than its row, so a class naming org.jooq.Record is one even where the graph reads no
        // jOOQ jar.
        var frontier = List.of(JOOQ_RECORD);
        for (int rounds = 0; !frontier.isEmpty(); rounds++) {
            guard("is_jooq_record", rounds);
            var reached = naming(dsl, graph, entries, frontier, c.IS_JOOQ_RECORD.isFalse());
            if (!reached.isEmpty()) {
                named(dsl, graph, reached, noCondition())
                    .thenUpdate()
                    .set(c.IS_JOOQ_RECORD, inline(true))
                    .execute();
            }
            frontier = reached;
        }
        // Among the rest, the least name the chain reaches that the graph reads no class of: a name
        // with no row here is that name itself, one with a row hands on what it reached.
        var unsettled = c.IS_JOOQ_RECORD.isFalse().or(c.IS_JOOQ_RECORD.isNull());
        // One pass settles every class naming an unread name itself, over a clean entry's classes
        // that leave it and every unclean entry's class; after it a class's name can only lower where
        // a supertype's did, so each later round reaches only the classes naming one the round before
        // touched, and stops when none lowers.
        if (!entries.clean().isEmpty()) {
            var x = CODE_CLASS_EXIT;
            List<String> leaving = dsl.selectDistinct(x.CLASS_NAME).from(x)
                .where(x.SOURCE_NAME.eq(any(val(entries.clean().toArray(String[]::new)))))
                .and(x.EXIT_NAME.ne(inline(JOOQ_RECORD)))
                .fetch(x.CLASS_NAME);
            lower(dsl, graph, entries, leaving, true, unsettled);
        }
        if (!entries.unclean().isEmpty()) {
            dsl.update(c)
                .set(c.IS_JOOQ_RECORD, (Boolean) null)
                .set(c.UNREAD_SUPERTYPE_NAME, leastDeclared())
                .where(c.GRAPH_NAME.eq(graph))
                .and(c.SOURCE_NAME.eq(any(val(entries.unclean().toArray(String[]::new)))))
                .and(lowerable(leastDeclared(), unsettled))
                .execute();
        }
        List<String> touched = dsl.select(c.CLASS_NAME).from(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.UNREAD_SUPERTYPE_NAME.isNotNull())
            .fetch(c.CLASS_NAME);
        for (int rounds = 0; !touched.isEmpty(); rounds++) {
            guard("unread_supertype_name", rounds);
            var reached = naming(dsl, graph, entries, touched, unsettled);
            int lowered = lower(dsl, graph, entries, reached, true, unsettled)
                + lower(dsl, graph, entries, reached, false, unsettled);
            touched = lowered == 0 ? List.of() : reached;
        }
    }

    /**
     * Gives {@code classes} of the clean entries, or of the unclean ones, the least unread name
     * their hops reach, where that lowers what they hold.
     */
    private static int lower(DSLContext dsl, String graph, Entries entries, List<String> classes,
                             boolean clean, org.jooq.Condition unsettled) {
        var sources = clean ? entries.clean() : entries.unclean();
        if (classes.isEmpty() || sources.isEmpty()) {
            return 0;
        }
        var c = STAGED;
        Field<String> least = clean ? leastExit() : leastDeclared();
        return named(dsl, graph, classes,
                c.SOURCE_NAME.eq(any(val(sources.toArray(String[]::new)))).and(lowerable(least, unsettled)))
            .thenUpdate()
            .set(c.IS_JOOQ_RECORD, (Boolean) null)
            .set(c.UNREAD_SUPERTYPE_NAME, least)
            .execute();
    }

    /**
     * The graph's staged classes among {@code classes} that meet {@code condition}, as the target of
     * an update. Driven from the names, so each is one lookup on the stage's key: the key leads with
     * the graph, so a list of names compared against the class name in an update's filter is checked
     * row by row over every class the graph holds, a scan each round pays whatever its frontier. The
     * names are distinct, so no staged row is matched twice.
     */
    private static MergeMatchedThenStep<CodeGraphClassRecord> named(DSLContext dsl, String graph,
                                                                     List<String> classes,
                                                                     org.jooq.Condition condition) {
        var c = STAGED;
        Field<String> name = field(org.jooq.impl.DSL.name("u", "n"), String.class);
        var names = selectDistinct(name)
            .from(unnest(val(classes.toArray(String[]::new))).as("u", "n"))
            .asTable("s", "n");
        return dsl.mergeInto(c)
            .using(names)
            .on(c.GRAPH_NAME.eq(graph)).and(c.CLASS_NAME.eq(names.field("n", String.class)))
            .whenMatchedAnd(condition);
    }

    /** Not a record, and {@code least} names an unread name below the one the class holds. */
    private static org.jooq.Condition lowerable(Field<String> least, org.jooq.Condition unsettled) {
        var c = STAGED;
        return unsettled.and(least.isNotNull())
            .and(c.UNREAD_SUPERTYPE_NAME.isNull().or(least.lt(c.UNREAD_SUPERTYPE_NAME)));
    }

    /** The least unread name over the class's own edges, a {@code java.} name never one. */
    private static Field<String> leastDeclared() {
        var c = STAGED;
        var p = STAGED.as("p");
        var e = CODE_CLASS_DECLARED_SUPERTYPE;
        return field(select(min(
                when(p.CLASS_NAME.isNull(), e.SUPERTYPE_NAME).otherwise(p.UNREAD_SUPERTYPE_NAME)))
            .from(e)
            .leftJoin(p).on(p.GRAPH_NAME.eq(c.GRAPH_NAME)).and(p.CLASS_NAME.eq(e.SUPERTYPE_NAME))
            .where(e.SOURCE_NAME.eq(c.SOURCE_NAME))
            .and(e.CLASS_NAME.eq(c.CLASS_NAME))
            .and(ClassExits.notPlatform(e.SUPERTYPE_NAME)));
    }

    /** The least unread name over the names the class's chain leaves its clean entry at. */
    private static Field<String> leastExit() {
        var c = STAGED;
        var p = STAGED.as("p");
        var x = CODE_CLASS_EXIT;
        return field(select(min(
                when(p.CLASS_NAME.isNull(), x.EXIT_NAME).otherwise(p.UNREAD_SUPERTYPE_NAME)))
            .from(x)
            .leftJoin(p).on(p.GRAPH_NAME.eq(c.GRAPH_NAME)).and(p.CLASS_NAME.eq(x.EXIT_NAME))
            .where(x.SOURCE_NAME.eq(c.SOURCE_NAME))
            .and(x.CLASS_NAME.eq(c.CLASS_NAME)));
    }

    /**
     * The graph's classes meeting {@code condition} that name one of {@code names}: an unclean
     * entry's class by its own edges, a clean entry's by the names its chain leaves the entry at.
     * Read by name, so a round costs what its frontier reaches rather than a pass over the graph's
     * classes; the names bind as one array, so each side of a round runs one statement.
     */
    private static List<String> naming(DSLContext dsl, String graph, Entries entries, List<String> names,
                                       org.jooq.Condition condition) {
        var c = STAGED;
        var bound = val(names.toArray(String[]::new));
        var reached = new LinkedHashSet<String>();
        if (!entries.unclean().isEmpty()) {
            var e = CODE_CLASS_DECLARED_SUPERTYPE;
            reached.addAll(dsl.selectDistinct(c.CLASS_NAME).from(e)
                .join(c).on(c.GRAPH_NAME.eq(graph)).and(c.SOURCE_NAME.eq(e.SOURCE_NAME))
                    .and(c.CLASS_NAME.eq(e.CLASS_NAME))
                .where(e.SUPERTYPE_NAME.eq(any(bound)))
                .and(e.SOURCE_NAME.eq(any(val(entries.unclean().toArray(String[]::new)))))
                .and(condition)
                .fetch(c.CLASS_NAME));
        }
        if (!entries.clean().isEmpty()) {
            var x = CODE_CLASS_EXIT;
            reached.addAll(dsl.selectDistinct(c.CLASS_NAME).from(x)
                .join(c).on(c.GRAPH_NAME.eq(graph)).and(c.SOURCE_NAME.eq(x.SOURCE_NAME))
                    .and(c.CLASS_NAME.eq(x.CLASS_NAME))
                .where(x.EXIT_NAME.eq(any(bound)))
                .and(x.SOURCE_NAME.eq(any(val(entries.clean().toArray(String[]::new)))))
                .and(condition)
                .fetch(c.CLASS_NAME));
        }
        return List.copyOf(reached);
    }

    /** Fails a reachability that has run more rounds than any hierarchy is deep. */
    private static void guard(String column, int rounds) {
        if (rounds == ROUND_LIMIT) {
            throw new IllegalStateException("code_graph_class." + column + " did not converge in "
                + ROUND_LIMIT + " rounds");
        }
    }
}
