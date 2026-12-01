package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BUILT_CLASS;
import static org.jooq.impl.DSL.max;

/**
 * Writes {@code graphitron_occurrence_built_class}, the class each input object is built into, and
 * the {@code MEMBER} bindings of {@code graphitron_occurrence_binding_member}, the member of that
 * class each input field fills, marked and swept, one kind of row at a time: {@code SERVICE} rows,
 * which a service, write or routine call reaches, by {@link OccurrenceProducers} ahead of the depth
 * loop from that stage's rule files, so a record's fields find its table there;
 * {@code CONDITION} rows, which only condition or expression calls reach, by the {@code occurrence-builds}
 * stage from its own rule files, after {@link OccurrenceBindings} pins those calls.
 *
 * <p>Each writer steps through the depths itself: a member's and a grouping's class, and a field's
 * member, read the built class of the occurrence one depth up, which this reading has written by
 * then. Only that reading's rows are read, so a parent an older reading left is not built on before
 * the sweep removes it.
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
     * parameters' values lands, then where each node id lands and the shape it lands in, then how each
     * binding's value reaches its parameter, each swept, then the defects judging them.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        write(dsl, graph, readAt, CONDITION);
        sweep(dsl, graph, readAt, CONDITION);
        OccurrenceValueSlots.write(dsl, graph, readAt, OccurrenceValueSlots.MEMBER, CONDITION);
        // A condition's parameters, written here with its bean's members rather than where its fills
        // are, so each call kind's places have one writer.
        OccurrenceValueSlots.write(dsl, graph, readAt, OccurrenceValueSlots.PARAMETER, CONDITION);
        OccurrenceNodeIdSlots.write(dsl, graph, readAt);
        OccurrenceNodeIdSlots.sweep(dsl, graph, readAt);
        OccurrenceNodeIdShapes.write(dsl, graph, readAt);
        OccurrenceNodeIdShapes.sweep(dsl, graph, readAt);
        OccurrenceBindingExtractions.write(dsl, graph, readAt);
        OccurrenceBindingExtractions.sweep(dsl, graph, readAt);
        // The build defect rule refuses a node id's call parameter by its missing extraction, so the
        // extraction is written and swept first: a row an older reading left would hide the refusal.
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.BUILDS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.MEMBER_FILLS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.PARAMETER_BUILDS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.NODE_ID_LANDINGS);
        EntryDefectColumns.derive(dsl, graph, readAt, EntryDefects.BUILDS.stage());
        EntryDefectMembers.derive(dsl, graph, readAt, EntryDefectMembers.BUILDS, EntryDefects.BUILDS.stage());
    }

    /** States the built classes and member bindings of every depth of {@code graph} that {@code statedBy} states. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt, String statedBy) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph)).and(o.TOUCHED_AT.eq(touchedAt))
            .fetchOne(0, Integer.class);
        if (deepest == null) {
            return;
        }
        for (int depth = 0; depth <= deepest; depth++) {
            writeMembers(dsl, graph, depth, touchedAt, statedBy);
            writeClasses(dsl, graph, depth, touchedAt, statedBy);
        }
    }

    private static void writeClasses(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt,
                                     String statedBy) {
        var c = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CLASS_NAME),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CLASS_NAME, c.DECLARED_VIA, c.MEMBER_NAMES, c.BUILT_AT,
                c.CLASS_SOURCE_REF, c.CLASS_NAME_REF, c.CONSTRUCTIBLE, c.RECORD_SOURCE_NAME, c.RECORD_SCHEMA,
                c.RECORD_TABLE, c.STATED_BY, c.TOUCHED_AT),
            "graphitron", stage(statedBy), rule(statedBy, "built_class"), graph, touchedAt, depth);
    }

    private static void writeMembers(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt,
                                     String statedBy) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var m = GRAPHITRON_OCCURRENCE_BINDING_MEMBER;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", stage(statedBy), rule(statedBy, "member_binding"), graph, touchedAt, depth);
        RuleText.write(dsl, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND, m.KIND, m.PARENT_COORDINATE, m.SLOT_SOURCE_NAME,
                m.SLOT_METHOD_NAME, m.SLOT_DESCRIPTOR, m.SLOT_POSITION, m.STATED_BY, m.RECORD_SOURCE_NAME,
                m.RECORD_SCHEMA, m.RECORD_TABLE, m.RECORD_SOURCE_REF, m.RECORD_SCHEMA_REF, m.RECORD_TABLE_REF,
                m.TOUCHED_AT),
            "graphitron", stage(statedBy), rule(statedBy, "binding_member"), graph, touchedAt, depth);
    }

    /** The stage whose folder holds {@code statedBy}'s rule files. */
    private static String stage(String statedBy) {
        return SERVICE.equals(statedBy) ? PRODUCERS : BUILDS;
    }

    /** {@code statedBy}'s rule file for {@code what}, in {@link #stage}'s folder. */
    private static String rule(String statedBy, String what) {
        return "graphitron_occurrence_" + (SERVICE.equals(statedBy) ? "producer_" : "condition_") + what + "_rule";
    }

    /**
     * Deletes the member bindings and built classes of {@code statedBy}'s kind no depth of this
     * reading marked, the members' subtype rows by the cascade from their bindings; the other kind's
     * rows are their writer's to sweep.
     */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt, String statedBy) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var m = GRAPHITRON_OCCURRENCE_BINDING_MEMBER;
        var c = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("MEMBER"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .andExists(dsl.selectOne().from(m)
                .where(m.GRAPH_NAME.eq(b.GRAPH_NAME), m.COORDINATE.eq(b.COORDINATE), m.BOUND.eq(b.BOUND),
                    m.STATED_BY.eq(statedBy)))
            .execute();
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.STATED_BY.eq(statedBy))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
