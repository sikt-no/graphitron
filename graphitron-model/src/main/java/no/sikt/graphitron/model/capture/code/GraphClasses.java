package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.tables.records.CodeClasspathClassRecord;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.MergeMatchedThenStep;
import org.jooq.exception.DataAccessException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_ENTRY;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_READING_ENTRY;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_DECLARED_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_EXIT;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_VERSION;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.any;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.unnest;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.when;

/**
 * The writer of {@code code_classpath_class}: the class each name on an ordered classpath resolves
 * to, the copy on the first of the classpath's entries declaring it; and of the ordered classpath a
 * graph reads, {@code code_classpath}, its entries and the graph's {@code code_graph_classpath}.
 *
 * <p>The code gatherer's anchor stage. Its reading writes every entry's classes keyed by the entry,
 * whatever else was read beside it, so a name two entries declare is two classes. Which one a graph
 * sees is decided by its entries and their order and by nothing else about the graph, so it is
 * answered once per ordered classpath, from the entries and positions the gatherers this one
 * depends on have already written: graphs reading the same entries in the same order name one
 * classpath and share its rows.
 *
 * <p>Run on every capture of a graph. The graph's classpath is stated again from its entries and
 * their positions, a graph whose order moved naming another; the classpath's classes are derived
 * again where the versions of its entries' code rows are not the ones
 * {@code code_classpath_reading_entry} says they were derived from, by this graph's capture or
 * another's, since a winning entry written since may hand its names on, which no reading of the
 * other entries would notice. Any other capture leaves the rows as they are, an entry opened again
 * with its classes as they were among them. Staged: the rule's rows and both reachabilities are
 * computed in the stage table, the merge writes only a row whose declaring entry or whose answer
 * moved, and the prune deletes the names no entry declares any longer; a classpath whose row this
 * capture inserted holds no class yet, so its rows are inserted from the stage with no prune and no
 * merge. Last, a classpath no graph names any longer is deleted, its rows going with it.
 *
 * <p>Then whether each class is a jOOQ record, which is a question about the classpath for the same
 * reason: the chain above a class runs through whichever copy of each supertype name the classpath
 * sees. Decided over the edges the reading stated, {@code code_class_declared_supertype}, and the
 * names {@link ClassExits} derived from them per entry, and never by reading a class the reading did
 * not read.
 */
public final class GraphClasses {

    private GraphClasses() {}

    /** The type every jOOQ record is, and the anchor the reachability grows down from. */
    private static final String JOOQ_RECORD = "org.jooq.Record";

    /** The source kinds a classpath is made of, as {@link ClassExits} reads them. */
    private static final List<String> CLASSPATH_KINDS = List.of("JAR", "DIRECTORY", "PLATFORM");

    /** The classpath's classes as this derivation stages them, which the reachabilities read and raise. */
    private static final no.sikt.graphitron.model.tables.CodeClasspathClass STAGED = CODE_CLASSPATH_CLASS.rename(
        org.jooq.impl.DSL.name(RuleText.STAGE_PREFIX + CODE_CLASSPATH_CLASS.getName().toUpperCase(java.util.Locale.ROOT)));

    /** Far more rounds than any hierarchy is deep; reaching it means a round stopped converging. */
    private static final int ROUND_LIMIT = 1000;

    /**
     * States the graph's ordered classpath and, where its entries' code rows moved since its classes
     * were derived, stages every name the classpath declares and what each is, then merges what
     * moved; then deletes the classpaths no graph names.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A reading for no graph is the classpath census alone: there is no graph whose classpath to
        // state.
        if (graph == null) {
            return;
        }
        List<String> entries = entries(dsl, graph);
        String classpath = idOf(entries);
        boolean inserted = !RuleText.insertable(dsl, enter(dsl, classpath, entries)).isEmpty();
        var gc = CODE_GRAPH_CLASSPATH;
        String named = dsl.select(gc.CLASSPATH_ID).from(gc).where(gc.GRAPH_NAME.eq(graph))
            .fetchOne(gc.CLASSPATH_ID);
        if (!classpath.equals(named)) {
            dsl.insertInto(gc, gc.GRAPH_NAME, gc.CLASSPATH_ID)
                .values(graph, classpath)
                .onDuplicateKeyUpdate()
                .set(gc.CLASSPATH_ID, classpath)
                .execute();
        }
        if (!derivedFrom(dsl, classpath)) {
            derive(dsl, classpath, inserted);
        }
        forget(dsl);
    }

    /**
     * The graph's classpath entries in the order a classloader searches them: by
     * {@code store_graph_dependency.position}, an entry with none after every entry with one, and
     * two with none by name.
     */
    private static List<String> entries(DSLContext dsl, String graph) {
        var m = STORE_GRAPH_SOURCE;
        var s = STORE_SOURCE;
        var d = STORE_GRAPH_DEPENDENCY;
        return dsl.select(m.SOURCE_NAME).from(m)
            .join(s).on(s.SOURCE_NAME.eq(m.SOURCE_NAME))
            .leftJoin(d).on(d.GRAPH_NAME.eq(m.GRAPH_NAME)).and(d.SOURCE_NAME.eq(m.SOURCE_NAME))
            .where(m.GRAPH_NAME.eq(graph))
            .and(s.SOURCE_KIND.in(CLASSPATH_KINDS))
            .orderBy(coalesce(d.POSITION, inline(Integer.MAX_VALUE)), m.SOURCE_NAME)
            .fetch(m.SOURCE_NAME);
    }

    /**
     * The key of an ordered list of entries: the SHA-256 of each entry's rank and name, a line each,
     * so the same entries in the same order are one key whichever graph states them.
     */
    static String idOf(List<String> entries) {
        var text = new StringBuilder();
        for (int rank = 0; rank < entries.size(); rank++) {
            text.append(rank).append('|').append(entries.get(rank)).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The classpath's row and its entries, where no capture wrote them yet, and the row locked for
     * the rest of the gatherer's transaction: a capture of another graph on the same classpath waits
     * here until this one has derived and committed, and then finds the classes derived.
     *
     * @return the classpath, where this capture's insert wrote its row, and nothing otherwise: a
     *         classpath whose row is this capture's holds no class yet, every relation keyed by it
     *         hanging a foreign key on the row, and the lock keeps any other capture from writing one
     */
    private static Set<String> enter(DSLContext dsl, String classpath, List<String> entries) {
        var c = CODE_CLASSPATH;
        boolean inserted = false;
        if (!dsl.fetchExists(c, c.CLASSPATH_ID.eq(classpath))) {
            try {
                inserted = dsl.insertInto(c, c.CLASSPATH_ID).values(classpath).onDuplicateKeyIgnore().execute() > 0;
            } catch (DataAccessException raced) {
                // Another capture inserted the row between this one's look and its insert, and
                // committed: the row is there, which is all the insert was for.
                if (!"23505".equals(raced.sqlState())) {
                    throw raced;
                }
            }
        }
        dsl.selectFrom(c).where(c.CLASSPATH_ID.eq(classpath)).forUpdate().fetch();
        var e = CODE_CLASSPATH_ENTRY;
        if (!entries.isEmpty() && !dsl.fetchExists(e, e.CLASSPATH_ID.eq(classpath))) {
            var insert = dsl.insertInto(e, e.CLASSPATH_ID, e.RANK, e.SOURCE_NAME);
            for (int rank = 0; rank < entries.size(); rank++) {
                insert = insert.values(classpath, rank, entries.get(rank));
            }
            insert.execute();
        }
        return inserted ? Set.of(classpath) : Set.of();
    }

    /**
     * Stages every name the classpath declares and what each is, then prunes and merges what moved;
     * where this capture {@code inserted} the classpath's row, inserts every staged row instead, the
     * classpath holding none to prune or merge with.
     */
    private static void derive(DSLContext dsl, String classpath, boolean inserted) {
        var target = CODE_CLASSPATH_CLASS;
        // Each row staged once, as no record: the reachabilities below raise the records and the
        // classes reaching an unread name in the stage, and the merge writes only what moved.
        var key = target.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(target.CLASSPATH_ID, target.CLASS_NAME, target.SOURCE_NAME,
            target.IS_JOOQ_RECORD, target.UNREAD_SUPERTYPE_NAME);
        RuleText.fill(dsl, target, key, columns, "code", "graph-classes", "code_classpath_class_rule", classpath);
        jooqRecords(dsl, classpath, Entries.of(dsl, classpath));
        if (!inserted) {
            RuleText.prune(dsl, target, key, target.CLASSPATH_ID.eq(classpath));
        }
        RuleText.merge(dsl, target, key, key, columns, target.CLASSPATH_ID,
            inserted ? List.of(classpath) : List.of(), inserted ? List.of() : List.of(classpath));
        var r = CODE_CLASSPATH_READING_ENTRY;
        dsl.deleteFrom(r).where(r.CLASSPATH_ID.eq(classpath)).execute();
        dsl.insertInto(r, r.CLASSPATH_ID, r.SOURCE_NAME, r.RELATION_NAME, r.VERSION)
            .select(versions(dsl, classpath))
            .execute();
    }

    /**
     * Whether the classpath's rows were derived from the versions of the classes its entries now
     * hold. Each entry's {@code code_entry_version} moves whenever its classes or their supertypes
     * are written, by whichever graph's capture, so the set of the entries' versions equal to the set
     * the derivation recorded says nothing it read has moved, and an entry opened or verified with its
     * classes as they were leaves it as it is. Compared as equal values, never one capture's instant
     * against another's. The entries cannot have moved, being what the classpath's key hashes; and a
     * classpath none of whose entries holds a versioned row has no class to derive.
     */
    private static boolean derivedFrom(DSLContext dsl, String classpath) {
        var r = CODE_CLASSPATH_READING_ENTRY;
        var recorded = dsl.select(r.SOURCE_NAME, r.RELATION_NAME, r.VERSION).from(r)
            .where(r.CLASSPATH_ID.eq(classpath))
            .fetchSet(row -> List.<Object>of(row.value1(), row.value2(), row.value3()));
        var current = dsl.fetch(versions(dsl, classpath))
            .intoSet(row -> List.<Object>of(row.value2(), row.value3(), row.value4()));
        return recorded.equals(current);
    }

    /** The version of each versioned relation's rows of every entry on the classpath, under the classpath. */
    private static org.jooq.Select<org.jooq.Record4<String, String, String, Long>> versions(DSLContext dsl,
                                                                                         String classpath) {
        var e = CODE_CLASSPATH_ENTRY;
        var v = CODE_ENTRY_VERSION;
        return dsl.select(e.CLASSPATH_ID, v.SOURCE_NAME, v.RELATION_NAME, v.VERSION).from(e)
            .join(v).on(v.SOURCE_NAME.eq(e.SOURCE_NAME))
            .where(e.CLASSPATH_ID.eq(classpath));
    }

    /**
     * Deletes every classpath no graph names, its entries, classes and reading going with it by
     * cascade. Each is locked first, so a capture that has just named one and holds its row is waited
     * for; the delete then reads the graphs' names as they stand, and keeps a classpath that capture
     * named.
     */
    private static void forget(DSLContext dsl) {
        var c = CODE_CLASSPATH;
        var gc = CODE_GRAPH_CLASSPATH;
        var unnamed = notExists(selectOne().from(gc).where(gc.CLASSPATH_ID.eq(c.CLASSPATH_ID)));
        List<String> orphans = dsl.select(c.CLASSPATH_ID).from(c).where(unnamed).fetch(c.CLASSPATH_ID);
        if (orphans.isEmpty()) {
            return;
        }
        dsl.selectFrom(c).where(c.CLASSPATH_ID.in(orphans)).forUpdate().fetch();
        dsl.deleteFrom(c).where(c.CLASSPATH_ID.in(orphans)).and(unnamed).execute();
    }

    /**
     * The classpath's entries split by whether the classpath sees the entry's own copy of every class it
     * declares. A clean entry's chains run through the entry's copies until they leave it, so its
     * {@code code_class_exit} rows say what each chain reaches there; the rest are read edge by edge.
     */
    private record Entries(List<String> clean, List<String> unclean) {

        static Entries of(DSLContext dsl, String classpath) {
            var c = STAGED;
            var k = CODE_CLASS;
            Field<Integer> n = count();
            Map<String, Integer> seen = dsl.select(c.SOURCE_NAME, n).from(c)
                .where(c.CLASSPATH_ID.eq(classpath))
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
     * Whether each of the classpath's classes is a jOOQ record: TRUE where its chain reaches
     * {@code org.jooq.Record}, NULL with the least unread name where it reaches a name the classpath
     * reads no class of, FALSE otherwise.
     *
     * <p>Two anchored reachabilities, each grown downward one hop per round until a round changes
     * nothing, and never an all-pairs closure: the classes reaching the record, then, among the rest,
     * the classes reaching a name the classpath does not read. A hop is an edge of an unclean entry's
     * class, or a clean entry's class to a name its chain leaves the entry at: inside a clean entry
     * every name is one the classpath reads as the entry's, so the record and the unread names lie at
     * those names or beyond them. Each round reaches only the classes naming what the round before
     * settled, so the work follows the records and the unread chains rather than the classpath's
     * classes. Every row arrives written FALSE, with no unread name, so a class neither reachability
     * reaches is never written again. A round only ever raises a FALSE or lowers a name, so it
     * terminates on any edge set, a cycle a broken classpath could hold included; the round limit is
     * the guard should that ever fail. Recomputed whole on every capture, as the names it reads are.
     */
    private static void jooqRecords(DSLContext dsl, String classpath, Entries entries) {
        var c = STAGED;
        dsl.update(c)
            .set(c.IS_JOOQ_RECORD, inline(true))
            .where(c.CLASSPATH_ID.eq(classpath))
            .and(c.CLASS_NAME.eq(JOOQ_RECORD))
            .execute();
        // A class naming a record, or naming a class this classpath already knows to be one, grown from
        // the names a round settled to the classes naming them and no further. The name is the anchor
        // rather than its row, so a class naming org.jooq.Record is one even where the classpath reads no
        // jOOQ jar.
        var frontier = List.of(JOOQ_RECORD);
        for (int rounds = 0; !frontier.isEmpty(); rounds++) {
            guard("is_jooq_record", rounds);
            var reached = naming(dsl, classpath, entries, frontier, c.IS_JOOQ_RECORD.isFalse());
            if (!reached.isEmpty()) {
                named(dsl, classpath, reached, noCondition())
                    .thenUpdate()
                    .set(c.IS_JOOQ_RECORD, inline(true))
                    .execute();
            }
            frontier = reached;
        }
        // Among the rest, the least name the chain reaches that the classpath reads no class of: a name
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
            lower(dsl, classpath, entries, leaving, true, unsettled);
        }
        if (!entries.unclean().isEmpty()) {
            dsl.update(c)
                .set(c.IS_JOOQ_RECORD, (Boolean) null)
                .set(c.UNREAD_SUPERTYPE_NAME, leastDeclared())
                .where(c.CLASSPATH_ID.eq(classpath))
                .and(c.SOURCE_NAME.eq(any(val(entries.unclean().toArray(String[]::new)))))
                .and(lowerable(leastDeclared(), unsettled))
                .execute();
        }
        List<String> touched = dsl.select(c.CLASS_NAME).from(c)
            .where(c.CLASSPATH_ID.eq(classpath))
            .and(c.UNREAD_SUPERTYPE_NAME.isNotNull())
            .fetch(c.CLASS_NAME);
        for (int rounds = 0; !touched.isEmpty(); rounds++) {
            guard("unread_supertype_name", rounds);
            var reached = naming(dsl, classpath, entries, touched, unsettled);
            int lowered = lower(dsl, classpath, entries, reached, true, unsettled)
                + lower(dsl, classpath, entries, reached, false, unsettled);
            touched = lowered == 0 ? List.of() : reached;
        }
    }

    /**
     * Gives {@code classes} of the clean entries, or of the unclean ones, the least unread name
     * their hops reach, where that lowers what they hold.
     */
    private static int lower(DSLContext dsl, String classpath, Entries entries, List<String> classes,
                             boolean clean, org.jooq.Condition unsettled) {
        var sources = clean ? entries.clean() : entries.unclean();
        if (classes.isEmpty() || sources.isEmpty()) {
            return 0;
        }
        var c = STAGED;
        Field<String> least = clean ? leastExit() : leastDeclared();
        return named(dsl, classpath, classes,
                c.SOURCE_NAME.eq(any(val(sources.toArray(String[]::new)))).and(lowerable(least, unsettled)))
            .thenUpdate()
            .set(c.IS_JOOQ_RECORD, (Boolean) null)
            .set(c.UNREAD_SUPERTYPE_NAME, least)
            .execute();
    }

    /**
     * The classpath's staged classes among {@code classes} that meet {@code condition}, as the target of
     * an update. Driven from the names, so each is one lookup on the stage's key: the key leads with
     * the classpath, so a list of names compared against the class name in an update's filter is checked
     * row by row over every class the classpath holds, a scan each round pays whatever its frontier. The
     * names are distinct, so no staged row is matched twice.
     */
    private static MergeMatchedThenStep<CodeClasspathClassRecord> named(DSLContext dsl, String classpath,
                                                                     List<String> classes,
                                                                     org.jooq.Condition condition) {
        var c = STAGED;
        Field<String> name = field(org.jooq.impl.DSL.name("u", "n"), String.class);
        var names = selectDistinct(name)
            .from(unnest(val(classes.toArray(String[]::new))).as("u", "n"))
            .asTable("s", "n");
        return dsl.mergeInto(c)
            .using(names)
            .on(c.CLASSPATH_ID.eq(classpath)).and(c.CLASS_NAME.eq(names.field("n", String.class)))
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
            .leftJoin(p).on(p.CLASSPATH_ID.eq(c.CLASSPATH_ID)).and(p.CLASS_NAME.eq(e.SUPERTYPE_NAME))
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
            .leftJoin(p).on(p.CLASSPATH_ID.eq(c.CLASSPATH_ID)).and(p.CLASS_NAME.eq(x.EXIT_NAME))
            .where(x.SOURCE_NAME.eq(c.SOURCE_NAME))
            .and(x.CLASS_NAME.eq(c.CLASS_NAME)));
    }

    /**
     * The classpath's classes meeting {@code condition} that name one of {@code names}: an unclean
     * entry's class by its own edges, a clean entry's by the names its chain leaves the entry at.
     * Read by name, so a round costs what its frontier reaches rather than a pass over the classpath's
     * classes; the names bind as one array, so each side of a round runs one statement.
     */
    private static List<String> naming(DSLContext dsl, String classpath, Entries entries, List<String> names,
                                       org.jooq.Condition condition) {
        var c = STAGED;
        var bound = val(names.toArray(String[]::new));
        var reached = new LinkedHashSet<String>();
        if (!entries.unclean().isEmpty()) {
            var e = CODE_CLASS_DECLARED_SUPERTYPE;
            reached.addAll(dsl.selectDistinct(c.CLASS_NAME).from(e)
                .join(c).on(c.CLASSPATH_ID.eq(classpath)).and(c.SOURCE_NAME.eq(e.SOURCE_NAME))
                    .and(c.CLASS_NAME.eq(e.CLASS_NAME))
                .where(e.SUPERTYPE_NAME.eq(any(bound)))
                .and(e.SOURCE_NAME.eq(any(val(entries.unclean().toArray(String[]::new)))))
                .and(condition)
                .fetch(c.CLASS_NAME));
        }
        if (!entries.clean().isEmpty()) {
            var x = CODE_CLASS_EXIT;
            reached.addAll(dsl.selectDistinct(c.CLASS_NAME).from(x)
                .join(c).on(c.CLASSPATH_ID.eq(classpath)).and(c.SOURCE_NAME.eq(x.SOURCE_NAME))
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
            throw new IllegalStateException("code_classpath_class." + column + " did not converge in "
                + ROUND_LIMIT + " rounds");
        }
    }
}
