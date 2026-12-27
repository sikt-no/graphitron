package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_STEP_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BUILT_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_PARAMETER_DEFECT;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_built_class}, the class each input object is built into, and
 * the {@code MEMBER} bindings of {@code graphitron_occurrence_binding_member}, the member of that class
 * each input field fills, each staged a depth at a time, the members with the
 * {@code graphitron_occurrence_binding} rows derived from them, one kind of row at a time: {@code SERVICE}
 * rows, which a service, write or routine call reaches, by {@link OccurrenceProducers} ahead of the
 * depth loop from that stage's rule files, so a record's fields find its table there;
 * {@code CONDITION} rows, which only condition or expression calls reach, by the {@code occurrence-builds}
 * stage from its own rule files, after {@link OccurrenceBindings} pins those calls.
 *
 * <p>Each writer steps through the depths itself: a member's and a grouping's class, and a field's
 * member, read the built class of the occurrence one depth up, which this reading has staged by then,
 * so the depth above holds this reading's classes alone; a depth's members are pruned before its
 * classes read them, and its classes are pruned of the writer's kind at that depth, the members under
 * a class the reading no longer states going by the cascade.
 */
public final class OccurrenceBuilds {

    private OccurrenceBuilds() {}

    /** The rows the producers stage states, a service's, write's or routine's. */
    static final String SERVICE = "SERVICE";

    /** The rows this stage states, only conditions' and expressions'. */
    static final String CONDITION = "CONDITION";

    /** The stage whose folder holds the {@code SERVICE} rows' rule files. */
    private static final String PRODUCERS = "occurrence-producers";

    /** This stage, whose folder holds the {@code CONDITION} rows' rule files. */
    private static final String BUILDS = "occurrence-builds";

    /**
     * The stage: the conditions' built classes and member bindings and where each of their members' and
     * parameters' values lands, then where each node id lands and the shape it lands in, then the
     * routine step parameters an argument supplies and how each binding's value reaches its parameter,
     * each staged, then the node id parameters no extraction
     * reaches and the defects judging them.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        write(dsl, graph, CONDITION);
        OccurrenceValueSlots.write(dsl, graph, OccurrenceValueSlots.MEMBER, CONDITION);
        // A condition's parameters, written here with its bean's members rather than where its fills
        // are, so each call kind's places have one writer.
        OccurrenceValueSlots.write(dsl, graph, OccurrenceValueSlots.PARAMETER, CONDITION);
        OccurrenceNodeIdSlots.write(dsl, graph);
        OccurrenceNodeIdShapes.write(dsl, graph);
        writeStepParameters(dsl, graph);
        OccurrenceBindingExtractions.write(dsl, graph);
        // A node id's call parameter is refused by its missing extraction, so the extraction is staged
        // first: a row an older reading left would hide the refusal. The build defect rule raises those
        // refusals, and a polymorphic id's per-member defects, from the rows staged here first.
        var d = GRAPHITRON_OCCURRENCE_NODE_ID_PARAMETER_DEFECT;
        var parameterKey = List.of(d.GRAPH_NAME, d.CALL_COORDINATE, d.CALL, d.POSITION);
        RuleText.stage(dsl, d, parameterKey,
            List.of(d.GRAPH_NAME, d.CALL_COORDINATE, d.CALL, d.POSITION, d.CODE, d.DETAIL), noCondition(),
            "graphitron", BUILDS, "graphitron_occurrence_node_id_parameter_defect_rule", graph);
        EntryDefectMembers.derive(dsl, graph, EntryDefectMembers.BUILDS, EntryDefects.BUILDS.stage());
        EntryDefects.derive(dsl, graph, EntryDefects.BUILD_MEMBER_PARTS, EntryDefects.BUILDS, EntryDefects.MEMBER_FILLS, EntryDefects.PARAMETER_BUILDS,
            EntryDefects.NODE_ID_LANDINGS, EntryDefects.NODE_ID_CONSTRUCTED);
        EntryDefectColumns.derive(dsl, graph, EntryDefects.BUILDS.stage());
    }

    /** States the built classes and member bindings of every depth of {@code graph} that {@code statedBy} states. */
    public static void write(DSLContext dsl, String graph, String statedBy) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph))
            .fetchOne(0, Integer.class);
        if (deepest == null) {
            return;
        }
        for (int depth = 0; depth <= deepest; depth++) {
            writeMembers(dsl, graph, depth, statedBy);
            writeClasses(dsl, graph, depth, statedBy);
        }
    }

    /**
     * Stages the built classes of {@code statedBy}'s kind at {@code depth}, the slice its prune deletes
     * from, on the class's key and its kind, which a member's key holds it to.
     */
    private static void writeClasses(DSLContext dsl, String graph, int depth, String statedBy) {
        var c = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        var key = List.of(c.GRAPH_NAME, c.COORDINATE, c.CLASS_NAME);
        var identity = List.of(c.GRAPH_NAME, c.COORDINATE, c.CLASS_NAME, c.STATED_BY);
        var columns = List.of(c.GRAPH_NAME, c.COORDINATE, c.CLASS_NAME, c.DECLARED_VIA, c.MEMBER_NAMES,
            c.BUILT_AT, c.CLASS_SOURCE_REF, c.CLASS_NAME_REF, c.CONSTRUCTIBLE, c.RECORD_SOURCE_NAME,
            c.RECORD_SCHEMA, c.RECORD_TABLE, c.STATED_BY);
        RuleText.fill(dsl, c, key, columns, "graphitron", stage(statedBy), rule(statedBy, "built_class"), graph,
            depth);
        RuleText.prune(dsl, c, identity,
            c.STATED_BY.eq(statedBy).and(OccurrenceProducers.atDepth(c.GRAPH_NAME, c.COORDINATE, depth)), graph);
        RuleText.merge(dsl, c, key, identity, columns, graph);
    }

    /**
     * Stages the member bindings of {@code statedBy}'s kind at {@code depth}, the rule reading the
     * classes one depth up, and the bindings derived from them. The slice is the depth's members
     * {@code statedBy} states, and its {@code MEMBER} bindings with no member of the other kind beneath
     * them: a binding left with none, its member pruned just before it, is this stage's to prune
     * whichever stage wrote it.
     */
    private static void writeMembers(DSLContext dsl, String graph, int depth, String statedBy) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var m = GRAPHITRON_OCCURRENCE_BINDING_MEMBER;
        var other = m.as("other");
        OccurrenceBindings.stageSubtype(dsl, graph, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND, m.KIND, m.PARENT_COORDINATE, m.SLOT_SOURCE_NAME,
                m.SLOT_METHOD_NAME, m.SLOT_DESCRIPTOR, m.SLOT_POSITION, m.STATED_BY, m.RECORD_SOURCE_NAME,
                m.RECORD_SCHEMA, m.RECORD_TABLE, m.RECORD_SOURCE_REF, m.RECORD_SCHEMA_REF, m.RECORD_TABLE_REF),
            m.STATED_BY.eq(statedBy).and(OccurrenceProducers.atDepth(m.GRAPH_NAME, m.COORDINATE, depth)),
            b.KIND.eq("MEMBER").and(OccurrenceProducers.atDepth(b.GRAPH_NAME, b.COORDINATE, depth))
                .andNotExists(selectOne().from(other)
                    .where(other.GRAPH_NAME.eq(b.GRAPH_NAME), other.COORDINATE.eq(b.COORDINATE),
                        other.BOUND.eq(b.BOUND), other.STATED_BY.ne(statedBy))),
            stage(statedBy), rule(statedBy, "binding_member"), graph, depth);
    }

    /**
     * Stages the {@code STEP_PARAMETER} bindings of {@code graph} whole, from the routine step
     * parameters an argument or input field supplies, with the bindings derived from them; this stage
     * alone writes the kind, so the kind is the bindings' slice.
     */
    private static void writeStepParameters(DSLContext dsl, String graph) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var p = GRAPHITRON_OCCURRENCE_BINDING_STEP_PARAMETER;
        OccurrenceBindings.stageSubtype(dsl, graph, p, List.of(p.GRAPH_NAME, p.COORDINATE, p.BOUND),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.STEP_COORDINATE, p.TARGET_TYPE, p.POSITION, p.PARAMETER_POSITION,
                p.KIND),
            noCondition(), b.KIND.eq("STEP_PARAMETER"), BUILDS, "graphitron_occurrence_binding_step_parameter_rule",
            graph);
    }

    /** The stage whose folder holds {@code statedBy}'s rule files. */
    private static String stage(String statedBy) {
        return SERVICE.equals(statedBy) ? PRODUCERS : BUILDS;
    }

    /** {@code statedBy}'s rule file for {@code what}, in {@link #stage}'s folder. */
    private static String rule(String statedBy, String what) {
        return "graphitron_occurrence_" + (SERVICE.equals(statedBy) ? "producer_" : "condition_") + what + "_rule";
    }
}
