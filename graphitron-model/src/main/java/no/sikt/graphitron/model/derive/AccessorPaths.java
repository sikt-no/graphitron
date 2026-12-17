package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCESSOR_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCESSOR_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static no.sikt.graphitron.model.derive.Paths.at;
import static org.jooq.impl.DSL.select;

/**
 * The writer of the accessor paths: how each need that starts on an object is met, by the members it
 * calls on that object, a depth at a time.
 *
 * <p>A step of {@link OccurrenceDepths}, after the depth's needs and before the next depth's
 * sources, a child's object source being where its parent's accessor path ends. The rule
 * {@code graphitron_accessor_path_rule} states each path with the origin it is derived with: the
 * field's bound name reaches exactly one member on the start class, on {@code code_read_slot_name},
 * and the path calls it, origin {@code INFERRED}, reaching the class it delivers; or it reaches none
 * and the field's type is backed by the start class, and the object passes through, origin
 * {@code EMPTY}, reaching its start. A {@code @construct} field's object passes through whatever the
 * class has, by {@code graphitron_accessor_path_construct_rule}, and the occurrences its mapping binds,
 * {@code graphitron_occurrence_construct_bound}, have no path of their own. A producer taking its
 * keys through a member, its one candidate in {@link OccurrenceLifts}, lifts onto a table there and
 * its need has no accessor path. The member called comes from {@code graphitron_accessor_path_step_rule}.
 * Staged a depth at a time, the steps and the accessor path filled, the path of kind {@code ACCESSOR}
 * derived from the staged accessor path, whose stage carries its origin besides, the three pruned of
 * the depth's rows of that kind leaf to root and merged root to leaf.
 */
public final class AccessorPaths {

    private AccessorPaths() {}

    private static final String ACCESSOR = "ACCESSOR";
    private static final String STAGE = "occurrence-depths";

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
        // A path that passes through calls nothing, so a step it took before goes by the prune.
        var s = GRAPHITRON_ACCESSOR_PATH_STEP;
        RuleText.fill(dsl, s, STEP_KEY, STEP_COLUMNS, "graphitron", STAGE, "graphitron_accessor_path_step_rule",
            graph, depth);

        var a = GRAPHITRON_ACCESSOR_PATH;
        RuleText.fill(dsl, a, ACCESSOR_KEY, ACCESSOR_STAGED, "graphitron", STAGE,
            List.of("graphitron_accessor_path_rule", "graphitron_accessor_path_construct_rule"),
            List.of(new Object[] {graph, depth}, new Object[] {graph, depth}));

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
}
