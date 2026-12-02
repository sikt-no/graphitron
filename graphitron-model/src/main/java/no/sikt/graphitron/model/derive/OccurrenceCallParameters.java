package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_call_parameter}: what fills each parameter of each call, from
 * the call kind's rule for the method the call pinned, marked and swept. An {@code ARGUMENT} fill
 * names the occurrence it takes by its {@code landing_coordinate}, which is where a reader at an
 * argument asks for its parameter. An {@code ARGUMENT} fill whose parameter takes a table's generated
 * jOOQ record, itself or as its element type, carries that table: the occurrence taken lands there.
 *
 * <p>Each {@code ARGUMENT} fill is also the {@code PARAMETER} binding of the occurrence it takes, into
 * {@code graphitron_occurrence_binding} and {@code graphitron_occurrence_binding_parameter}, written
 * beside the fill.
 *
 * <p>Two stages own the rows, by call kind. The service, write and root routine calls' are {@link OccurrenceProducers}', ahead
 * of {@link OccurrenceDepths}, whose sources read a record a service takes; the condition calls' are
 * {@link OccurrenceBindings}', after the depths, since a condition's call waits on the bindings. Each
 * writes and sweeps its own kind. A condition's {@code SOURCE} fill, a parameter written as
 * {@code $parentKeys}, has a rule of its own beside the condition parameter rule.
 */
public final class OccurrenceCallParameters {

    private OccurrenceCallParameters() {}

    private static final String PARAMETER = "PARAMETER";

    /** The stage whose folder holds the service, write and root routine calls' rule files. */
    private static final String PRODUCERS = "occurrence-producers";

    /**
     * States what fills each parameter of the service calls, the method each pinned, from the stage's
     * rule file {@code graphitron_occurrence_call_parameter_rule}, which states the pinned method's
     * fills and the record table each takes.
     */
    public static void writeServices(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        unbind(dsl, graph, touchedAt, "SERVICE", PRODUCERS, "graphitron_occurrence_call_parameter_rule");
        writeFills(dsl, graph, touchedAt, "graphitron_occurrence_call_parameter_rule");
        pairs(dsl, graph, touchedAt, "SERVICE");
        bindings(dsl, graph, touchedAt, "SERVICE");
        OccurrenceValueSlots.write(dsl, graph, touchedAt, OccurrenceValueSlots.PARAMETER, "SERVICE");
        defects(dsl, graph, touchedAt, "graphitron_occurrence_service_parameter_defect_rule");
    }

    /**
     * States what fills each parameter of the write calls: each argument of the write's field, an input
     * object bound against the record of the table written. A write pins no method, so its fills are
     * the rule's rows as they stand.
     */
    public static void writeWrites(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        unbind(dsl, graph, touchedAt, "WRITE", PRODUCERS, "graphitron_occurrence_write_parameter_rule");
        writeFills(dsl, graph, touchedAt, "graphitron_occurrence_write_parameter_rule");
        bindings(dsl, graph, touchedAt, "WRITE");
    }

    /**
     * States what fills each parameter of the root routine calls: the argument each parameter's
     * argMapping entry lands on, or the argument of its own name. A routine pins no method, so its
     * fills are the rule's rows as they stand.
     */
    public static void writeRoutines(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        unbind(dsl, graph, touchedAt, "ROUTINE", PRODUCERS, "graphitron_occurrence_routine_parameter_rule");
        writeFills(dsl, graph, touchedAt, "graphitron_occurrence_routine_parameter_rule");
        pairs(dsl, graph, touchedAt, "ROUTINE");
        bindings(dsl, graph, touchedAt, "ROUTINE");
        OccurrenceValueSlots.write(dsl, graph, touchedAt, OccurrenceValueSlots.PARAMETER, "ROUTINE");
        defects(dsl, graph, touchedAt, "graphitron_occurrence_routine_parameter_defect_rule");
    }

    /**
     * Deletes the parameter bindings of the calls of {@code callKind} whose fill {@code fillRule}, the
     * rule the fills are written from next, no longer states as the argument it lands on: a binding
     * names its fill, so one whose fill changes away goes before the fill is rewritten, and one whose
     * fill stays is left as it is. The cascade takes the deleted bindings' extractions, which
     * occurrence-builds states again later in the same reading; {@link #bindings} states any new
     * binding once the fills are written.
     */
    private static void unbind(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind,
                               String fillStage, String fillRule) {
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        RuleText.sweep(dsl, p, p.CALL_KIND.eq(callKind),
            p.CALL_COORDINATE.eq(ruleColumn("COORDINATE", String.class))
                .and(p.CALL.eq(ruleColumn("CALL", String.class)))
                .and(p.POSITION.eq(ruleColumn("POSITION", Integer.class)))
                .and(p.CALL_KIND.eq(ruleColumn("CALL_KIND", String.class)))
                .and(p.FILL.eq(ruleColumn("FILL", String.class)))
                .and(p.COORDINATE.isNotDistinctFrom(ruleColumn("LANDING_COORDINATE", String.class))),
            "graphitron", fillStage, fillRule, graph, touchedAt);
    }

    /** A column of the fill rule's rows, under the alias a sweep gives them. */
    private static <T> Field<T> ruleColumn(String column, Class<T> type) {
        return DSL.field(DSL.name("r", column), type);
    }

    /** Writes the fills {@code rule}, a rule file of the producers stage, states. */
    private static void writeFills(DSLContext dsl, String graph, LocalDateTime touchedAt, String rule) {
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.POSITION, c.PARAMETER_NAME, c.FILL,
                c.LANDING_COORDINATE, c.CONTEXT_KEY, c.SESSION_MEMBER, c.RECORD_SOURCE_NAME, c.RECORD_SCHEMA,
                c.RECORD_TABLE, c.RECORD_SOURCE_REF, c.RECORD_SCHEMA_REF, c.RECORD_TABLE_REF, c.EXTRACTION,
                c.VALUE_CLASS, c.TOUCHED_AT),
            "graphitron", PRODUCERS, rule, graph, touchedAt);
    }

    /**
     * States what fills each parameter of the {@code @condition} calls, after the bindings decide which
     * tables they are applied to; then, from the stage's rule files, the pairs the fills came from, the
     * {@code PARAMETER} bindings of the occurrences they take and the parameters nothing binds.
     */
    public static void writeConditions(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        unbind(dsl, graph, touchedAt, "CONDITION", "occurrence-bindings", "graphitron_occurrence_condition_parameter_rule");
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.POSITION, c.PARAMETER_NAME, c.FILL,
                c.LANDING_COORDINATE, c.CONTEXT_KEY, c.SESSION_MEMBER, c.RECORD_SOURCE_NAME, c.RECORD_SCHEMA,
                c.RECORD_TABLE, c.RECORD_SOURCE_REF, c.RECORD_SCHEMA_REF, c.RECORD_TABLE_REF, c.EXTRACTION,
                c.VALUE_CLASS, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_parameter_rule", graph,
            touchedAt);
        // A parameter a $parentKeys pair names, which the rule above leaves: the batch's keys, where
        // the call folds into a statement built for a batch keyed on the parent's own key.
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.POSITION, c.PARAMETER_NAME, c.FILL,
                c.LANDING_COORDINATE, c.CONTEXT_KEY, c.SESSION_MEMBER, c.RECORD_SOURCE_NAME, c.RECORD_SCHEMA,
                c.RECORD_TABLE, c.RECORD_SOURCE_REF, c.RECORD_SCHEMA_REF, c.RECORD_TABLE_REF, c.EXTRACTION,
                c.VALUE_CLASS, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_parent_keys_rule", graph,
            touchedAt);
        var t = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL, t.POSITION),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL, t.POSITION, t.PAIR_COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL,
                t.OWNER, t.TARGET_KIND, t.TARGET_NAME, t.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_parameter_pair_rule", graph,
            touchedAt);
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_parameter_binding_rule", graph,
            touchedAt);
        // The parameter's own key, every column of it written: the primary key's bound is generated.
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.CALL_COORDINATE, p.CALL, p.POSITION, p.CALL_KIND, p.FILL, p.KIND,
                p.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_binding_parameter_rule", graph,
            touchedAt);
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        RuleText.write(dsl, d, List.of(d.GRAPH_NAME, d.COORDINATE, d.CALL, d.POSITION, d.CODE),
            List.of(d.GRAPH_NAME, d.COORDINATE, d.CALL, d.CALL_KIND, d.POSITION, d.PARAMETER_NAME, d.CODE,
                d.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_parameter_defect_rule", graph,
            touchedAt);
    }

    /**
     * The {@code PARAMETER} binding of each occurrence an {@code ARGUMENT} fill of the calls of
     * {@code callKind} takes, read off the fills just written by the producers stage's rule files.
     */
    private static void bindings(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", PRODUCERS, "graphitron_occurrence_parameter_binding_rule", graph, touchedAt, callKind);
        // The parameter's own key, every column of it written: the primary key's bound is generated.
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.CALL_COORDINATE, p.CALL, p.POSITION, p.CALL_KIND, p.FILL, p.KIND,
                p.TOUCHED_AT),
            "graphitron", PRODUCERS, "graphitron_occurrence_binding_parameter_rule", graph, touchedAt, callKind);
    }

    /**
     * States the table fill of each {@code @externalField} call, the one parameter its method takes,
     * from the stage's rule file {@code graphitron_occurrence_expression_parameter_rule}.
     */
    public static void writeExpressions(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.POSITION, c.PARAMETER_NAME, c.FILL,
                c.LANDING_COORDINATE, c.CONTEXT_KEY, c.SESSION_MEMBER, c.RECORD_SOURCE_NAME, c.RECORD_SCHEMA,
                c.RECORD_TABLE, c.RECORD_SOURCE_REF, c.RECORD_SCHEMA_REF, c.RECORD_TABLE_REF, c.EXTRACTION,
                c.VALUE_CLASS, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_expression_parameter_rule", graph, touchedAt);
    }

    /**
     * The written pair each {@code ARGUMENT} fill of the calls of {@code callKind} came from, read off
     * the fills just written and the landings the argMapping stage wrote.
     */
    private static void pairs(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
        var t = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL, t.POSITION),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL, t.POSITION, t.PAIR_COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL,
                t.OWNER, t.TARGET_KIND, t.TARGET_NAME, t.TOUCHED_AT),
            "graphitron", PRODUCERS, "graphitron_occurrence_call_parameter_pair_rule", graph, touchedAt, callKind);
    }

    /**
     * The parameters of one kind's calls that nothing binds, or two fills bind, from the producers
     * stage's rule file {@code rule} once that kind's fills are written: the facts the stage's own
     * defect rule raises them from.
     */
    private static void defects(DSLContext dsl, String graph, LocalDateTime touchedAt, String rule) {
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        RuleText.write(dsl, d, List.of(d.GRAPH_NAME, d.COORDINATE, d.CALL, d.POSITION, d.CODE),
            List.of(d.GRAPH_NAME, d.COORDINATE, d.CALL, d.CALL_KIND, d.POSITION, d.PARAMETER_NAME, d.CODE,
                d.TOUCHED_AT),
            "graphitron", PRODUCERS, rule, graph, touchedAt);
    }

    /**
     * Deletes the fills of the calls of {@code callKind} this reading did not mark, their pairs first,
     * then the parameter bindings of those calls the reading did not mark. A {@code PARAMETER} binding
     * left with no parameter beneath it is stale whichever stage wrote it, the cascade having taken its
     * parameter.
     */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        dsl.deleteFrom(d)
            .where(d.GRAPH_NAME.eq(graph))
            .and(d.CALL_KIND.eq(callKind))
            .and(d.TOUCHED_AT.ne(touchedAt))
            .execute();
        var pair = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        dsl.deleteFrom(pair)
            .where(pair.GRAPH_NAME.eq(graph))
            .and(pair.TOUCHED_AT.ne(touchedAt))
            .andExists(selectOne().from(c)
                .where(c.GRAPH_NAME.eq(pair.GRAPH_NAME), c.COORDINATE.eq(pair.COORDINATE), c.CALL.eq(pair.CALL),
                    c.POSITION.eq(pair.POSITION), c.CALL_KIND.eq(callKind)))
            .execute();
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.CALL_KIND.eq(callKind))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        dsl.deleteFrom(p)
            .where(p.GRAPH_NAME.eq(graph))
            .and(p.CALL_KIND.eq(callKind))
            .and(p.TOUCHED_AT.ne(touchedAt))
            .execute();
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq(PARAMETER))
            .andNotExists(selectOne().from(p)
                .where(p.GRAPH_NAME.eq(b.GRAPH_NAME), p.COORDINATE.eq(b.COORDINATE), p.BOUND.eq(b.BOUND)))
            .execute();
    }

}
