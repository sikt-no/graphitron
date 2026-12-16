package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Select;

import java.util.List;

import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCESSOR_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCESSOR_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static no.sikt.graphitron.model.derive.Paths.at;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectCount;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;

/**
 * The writer of the accessor paths: how each need that starts on an object is met, by the members it
 * calls on that object, a depth at a time.
 *
 * <p>A step of {@link OccurrenceDepths}, after the depth's needs and before the next depth's
 * sources, a child's object source being where its parent's accessor path ends. Two rules. The
 * field's bound name finds exactly one member on the start class in the graph's classpath, as
 * {@link AccessorChains} resolves a chain of one, and the path calls it, origin {@code INFERRED},
 * reaching the class it delivers. Or it finds none and the field's type is backed by the start class,
 * and the object passes through, origin {@code EMPTY}, reaching its start. A {@code @construct} field
 * builds its object from the start class's members its mapping names, so its object passes through
 * whatever the class has, and its fields, bound by the mapping, have no path of their own. A producer taking its keys through a member, its one candidate in
 * {@link OccurrenceLifts}, lifts onto a table there and its need has no accessor path. Staged a
 * depth at a time, the steps and the accessor path filled, the path of kind {@code ACCESSOR} derived
 * from the staged accessor path, whose stage carries its origin besides, the three pruned of the
 * depth's rows of that kind leaf to root and merged root to leaf.
 */
public final class AccessorPaths {

    private AccessorPaths() {}

    private static final String ACCESSOR = "ACCESSOR";
    private static final String INFERRED = "INFERRED";
    private static final String EMPTY = "EMPTY";
    private static final String CONSTRUCT = "CONSTRUCT";

    /** The accessor path's columns and key, and its stage's columns, which carry the path's origin last. */
    private static final List<Field<?>> ACCESSOR_COLUMNS = List.of(GRAPHITRON_ACCESSOR_PATH.GRAPH_NAME,
        GRAPHITRON_ACCESSOR_PATH.COORDINATE, GRAPHITRON_ACCESSOR_PATH.TARGET_TYPE, GRAPHITRON_ACCESSOR_PATH.KIND,
        GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_NAME, GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_SOURCE_REF,
        GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_NAME_REF);
    private static final List<Field<?>> ACCESSOR_KEY = List.of(GRAPHITRON_ACCESSOR_PATH.GRAPH_NAME,
        GRAPHITRON_ACCESSOR_PATH.COORDINATE, GRAPHITRON_ACCESSOR_PATH.TARGET_TYPE);
    private static final List<Field<?>> ACCESSOR_STAGED = List.of(GRAPHITRON_ACCESSOR_PATH.GRAPH_NAME,
        GRAPHITRON_ACCESSOR_PATH.COORDINATE, GRAPHITRON_ACCESSOR_PATH.TARGET_TYPE, GRAPHITRON_ACCESSOR_PATH.KIND,
        GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_NAME, GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_SOURCE_REF,
        GRAPHITRON_ACCESSOR_PATH.TARGET_CLASS_NAME_REF, GRAPHITRON_PATH.ORIGIN);

    /** The step's columns and key. */
    private static final List<Field<?>> STEP_COLUMNS = List.of(GRAPHITRON_ACCESSOR_PATH_STEP.GRAPH_NAME,
        GRAPHITRON_ACCESSOR_PATH_STEP.COORDINATE, GRAPHITRON_ACCESSOR_PATH_STEP.TARGET_TYPE,
        GRAPHITRON_ACCESSOR_PATH_STEP.POSITION, GRAPHITRON_ACCESSOR_PATH_STEP.SLOT_SOURCE_NAME,
        GRAPHITRON_ACCESSOR_PATH_STEP.SLOT_CLASS_NAME, GRAPHITRON_ACCESSOR_PATH_STEP.SLOT_METHOD_NAME,
        GRAPHITRON_ACCESSOR_PATH_STEP.SLOT_DESCRIPTOR);
    private static final List<Field<?>> STEP_KEY = List.of(GRAPHITRON_ACCESSOR_PATH_STEP.GRAPH_NAME,
        GRAPHITRON_ACCESSOR_PATH_STEP.COORDINATE, GRAPHITRON_ACCESSOR_PATH_STEP.TARGET_TYPE,
        GRAPHITRON_ACCESSOR_PATH_STEP.POSITION);

    /** States the accessor paths meeting the object needs of the occurrences at {@code depth}. */
    public static void writeDepth(DSLContext dsl, String graph, int depth) {
        var c = member(graph, depth).unionAll(passesThrough(graph, depth)).unionAll(construct(graph, depth))
            .asTable("c");
        Field<String> cGraph = c.field("graph_name", String.class);
        Field<String> cCoordinate = c.field("coordinate", String.class);
        Field<String> cTarget = c.field("target_type", String.class);
        Field<String> cOrigin = c.field("origin", String.class);
        Field<String> cClass = c.field("target_class", String.class);

        // A path that passes through calls nothing, so a step it took before goes by the prune.
        var s = GRAPHITRON_ACCESSOR_PATH_STEP;
        RuleText.fill(dsl, s, STEP_KEY, STEP_COLUMNS, selectDistinct(cGraph, cCoordinate, cTarget, inline(0),
                c.field("slot_source_name", String.class), c.field("slot_class_name", String.class),
                c.field("slot_method_name", String.class), c.field("slot_descriptor", String.class))
            .from(c)
            .where(cOrigin.eq(INFERRED)));

        // The class reached is referenced in the graph's own classpath entries, the first by name
        // where two entries declare it.
        var a = GRAPHITRON_ACCESSOR_PATH;
        var cc = CODE_CLASSPATH_CLASS.as("cc");
        RuleText.fill(dsl, a, ACCESSOR_KEY, ACCESSOR_STAGED, selectDistinct(cGraph, cCoordinate, cTarget,
                inline(ACCESSOR), cClass, cc.SOURCE_NAME, cc.CLASS_NAME, cOrigin)
            .from(c)
            .leftJoin(cc).on(cc.CLASSPATH_ID.eq(AccessorChains.classpathOf(graph)), cc.CLASS_NAME.eq(cClass)));

        var p = GRAPHITRON_PATH;
        RuleText.fill(dsl, p, Paths.PATH_KEY, Paths.PATH_COLUMNS, select(at("a", p.GRAPH_NAME),
                at("a", p.COORDINATE), at("a", p.TARGET_TYPE), at("a", p.KIND), at("a", p.ORIGIN))
            .from(RuleText.staged(a).as("a")));

        RuleText.prune(dsl, s, STEP_KEY, atDepth(s.GRAPH_NAME, s.COORDINATE, depth), graph);
        RuleText.prune(dsl, a, ACCESSOR_KEY, atDepth(a.GRAPH_NAME, a.COORDINATE, depth), graph);
        RuleText.prune(dsl, p, Paths.PATH_IDENTITY, atDepth(p.GRAPH_NAME, p.COORDINATE, depth)
            .and(p.KIND.eq(ACCESSOR)), graph);
        RuleText.merge(dsl, p, Paths.PATH_KEY, Paths.PATH_IDENTITY, Paths.PATH_COLUMNS, graph);
        RuleText.merge(dsl, a, ACCESSOR_KEY, ACCESSOR_KEY, ACCESSOR_COLUMNS, graph);
        RuleText.merge(dsl, s, STEP_KEY, STEP_KEY, STEP_COLUMNS, graph);
    }

    /** The one member the field's bound name finds on the start class. */
    private static Select<org.jooq.Record9<String, String, String, String, String, String, String, String, String>> member(String graph, int depth) {
        var n = GRAPHITRON_PATH_NEED_OBJECT.as("n");
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var f = GRAPHITRON_FIELD.as("f");
        var step = AccessorChains.Step.at("", 0);
        var c = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE.as("c");
        var c2 = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE.as("c2");
        var sl = step.member();
        return select(n.GRAPH_NAME.as("graph_name"), n.COORDINATE.as("coordinate"),
                n.TARGET_TYPE.as("target_type"), inline(INFERRED).as("origin"),
                step.delivers().as("target_class"),
                sl.SOURCE_NAME.as("slot_source_name"), sl.CLASS_NAME.as("slot_class_name"),
                sl.METHOD_NAME.as("slot_method_name"), sl.DESCRIPTOR.as("slot_descriptor"))
            .from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            // The start class as the graph resolves its name, and the one member the bound name finds.
            .join(step.owner()).on(step.owns(n.START_CLASS, graph))
            .join(sl).on(step.named(f.BOUND_NAME))
            .where(n.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth))
            .and(boundByOwnName(o, f))
            // A producer that takes its keys through its one candidate member reads them there; its
            // member is the lift's, not a path's.
            .and(notExists(selectOne().from(c)
                .where(c.GRAPH_NAME.eq(n.GRAPH_NAME), c.COORDINATE.eq(n.COORDINATE))
                .and(notExists(selectOne().from(c2)
                    .where(c2.GRAPH_NAME.eq(c.GRAPH_NAME), c2.COORDINATE.eq(c.COORDINATE))
                    .and(c2.SLOT_SOURCE_NAME.ne(c.SLOT_SOURCE_NAME).or(c2.SLOT_CLASS_NAME.ne(c.SLOT_CLASS_NAME))
                        .or(c2.SLOT_METHOD_NAME.ne(c.SLOT_METHOD_NAME)).or(c2.SLOT_DESCRIPTOR.ne(c.SLOT_DESCRIPTOR)))))));
    }

    /** No member by the bound name, and the target type backed by the start class. */
    private static Select<org.jooq.Record9<String, String, String, String, String, String, String, String, String>> passesThrough(String graph, int depth) {
        var n = GRAPHITRON_PATH_NEED_OBJECT.as("n");
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var f = GRAPHITRON_FIELD.as("f");
        var gs = CODE_CLASSPATH_CLASS.as("gs");
        var sl = CODE_READ_SLOT.as("sl");
        var tb = GRAPHITRON_TYPE_BACKING.as("tb");
        return select(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, inline(EMPTY), n.START_CLASS,
                castNull(String.class), castNull(String.class), castNull(String.class),
                castNull(String.class))
            .from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(n.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth))
            .and(boundByOwnName(o, f))
            .and(notExists(selectOne().from(gs)
                .join(sl).on(sl.SOURCE_NAME.eq(gs.SOURCE_NAME), sl.CLASS_NAME.eq(gs.CLASS_NAME),
                    sl.SLOT_NAME.eq(f.BOUND_NAME))
                .where(gs.CLASSPATH_ID.eq(AccessorChains.classpathOf(graph)), gs.CLASS_NAME.eq(n.START_CLASS))))
            .and(exists(selectOne().from(tb)
                .where(tb.GRAPH_NAME.eq(n.GRAPH_NAME), tb.TYPE_NAME.eq(n.TARGET_TYPE),
                    tb.CLASS_NAME.eq(n.START_CLASS))));
    }

    /**
     * A {@code @construct} field under an object: its object passes through, origin {@code EMPTY},
     * whatever members the start class has, since what it reads off the object its mapping names.
     */
    private static Select<org.jooq.Record9<String, String, String, String, String, String, String, String, String>> construct(String graph, int depth) {
        var n = GRAPHITRON_PATH_NEED_OBJECT.as("n");
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var bc = GRAPHITRON_BINDING_CLAIM.as("bc");
        return select(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, inline(EMPTY), n.START_CLASS,
                castNull(String.class), castNull(String.class), castNull(String.class),
                castNull(String.class))
            .from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
            .where(n.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth))
            .and(exists(selectOne().from(bc)
                .where(bc.GRAPH_NAME.eq(o.GRAPH_NAME), bc.COORDINATE.eq(o.ELEMENT_COORDINATE),
                    bc.KIND.eq(CONSTRUCT))));
    }

    /**
     * The occurrence {@code o} of the field {@code f} is read by its own name: no {@code @construct}
     * field, whose object passes through ({@link #construct}), and no field of one, which its
     * construct's mapping binds.
     */
    private static org.jooq.Condition boundByOwnName(org.jooq.Table<?> o, org.jooq.Table<?> f) {
        var bc = GRAPHITRON_BINDING_CLAIM.as("own");
        var parent = GRAPHITRON_OCCURRENCE.as("po");
        var pc = GRAPHITRON_BINDING_CLAIM.as("pbc");
        var oo = (no.sikt.graphitron.model.tables.GraphitronOccurrence) o;
        return notExists(selectOne().from(bc)
                .where(bc.GRAPH_NAME.eq(oo.GRAPH_NAME), bc.COORDINATE.eq(oo.ELEMENT_COORDINATE), bc.KIND.eq(CONSTRUCT)))
            .and(notExists(selectOne().from(parent)
                .join(pc).on(pc.GRAPH_NAME.eq(parent.GRAPH_NAME), pc.COORDINATE.eq(parent.ELEMENT_COORDINATE),
                    pc.KIND.eq(CONSTRUCT))
                .where(parent.GRAPH_NAME.eq(oo.GRAPH_NAME), parent.COORDINATE.eq(oo.PARENT_COORDINATE))));
    }
}
