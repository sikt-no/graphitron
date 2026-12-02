package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_call_parameter}: what fills each parameter of each call, from
 * the call kind's rule for the method the call pinned, staged, pruned and merged. An {@code ARGUMENT}
 * fill names the occurrence it takes by its {@code landing_coordinate}, which is where a reader at an
 * argument asks for its parameter. An {@code ARGUMENT} fill whose parameter takes a table's generated
 * jOOQ record, itself or as its element type, carries that table: the occurrence taken lands there.
 *
 * <p>Each {@code ARGUMENT} fill is also the {@code PARAMETER} binding of the occurrence it takes, into
 * {@code graphitron_occurrence_binding} and {@code graphitron_occurrence_binding_parameter}, written
 * beside the fill, marked and swept.
 *
 * <p>Two stages own the rows, by call kind, the kind being each prune's slice. The service, write and
 * root routine calls' are {@link OccurrenceProducers}', ahead of {@link OccurrenceDepths}, whose
 * sources read a record a service takes; the condition and expression calls' are
 * {@link OccurrenceBindings}', after the depths, since a condition's call waits on the bindings. A
 * condition's {@code SOURCE} fill, a parameter written as {@code $parentKeys}, has a rule of its own
 * beside the condition parameter rule, staged into the same slice.
 */
public final class OccurrenceCallParameters {

    private OccurrenceCallParameters() {}

    private static final String PARAMETER = "PARAMETER";

    /** The stage whose folder holds the service, write and root routine calls' rule files. */
    private static final String PRODUCERS = "occurrence-producers";

    /** The stage whose folder holds the condition and expression calls' rule files. */
    private static final String BINDINGS = "occurrence-bindings";

    private static final List<Field<?>> FILL_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.POSITION);

    /** The columns every fill rule names, in order. */
    private static final List<Field<?>> FILL_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.PARAMETER_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.FILL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.LANDING_COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CONTEXT_KEY,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.SESSION_MEMBER, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_SCHEMA, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_TABLE,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_SOURCE_REF, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_SCHEMA_REF,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.RECORD_TABLE_REF, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.EXTRACTION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.VALUE_CLASS);

    private static final List<Field<?>> PAIR_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.POSITION);

    /** The columns every pair rule names, in order. */
    private static final List<Field<?>> PAIR_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.POSITION, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.PAIR_COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.DIRECTIVE_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.ORDINAL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.OWNER, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.TARGET_KIND,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR.TARGET_NAME);

    private static final List<Field<?>> DEFECT_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.POSITION, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CODE);

    /** The columns every defect rule names, in order. */
    private static final List<Field<?>> DEFECT_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.PARAMETER_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CODE);

    /**
     * States what fills each parameter of the service calls, the method each pinned, from the stage's
     * rule file {@code graphitron_occurrence_call_parameter_rule}, which states the pinned method's
     * fills and the record table each takes.
     */
    public static void writeServices(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        fills(dsl, graph, "SERVICE", PRODUCERS, "graphitron_occurrence_call_parameter_rule");
        pairs(dsl, graph, "SERVICE", PRODUCERS, "graphitron_occurrence_call_parameter_pair_rule", "SERVICE");
        bindings(dsl, graph, touchedAt, "SERVICE");
        OccurrenceValueSlots.write(dsl, graph, touchedAt, OccurrenceValueSlots.PARAMETER, "SERVICE");
        defects(dsl, graph, "SERVICE", PRODUCERS, "graphitron_occurrence_service_parameter_defect_rule");
    }

    /**
     * States what fills each parameter of the write calls: each argument of the write's field, an input
     * object bound against the record of the table written. A write pins no method, so its fills are
     * the rule's rows as they stand.
     */
    public static void writeWrites(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        fills(dsl, graph, "WRITE", PRODUCERS, "graphitron_occurrence_write_parameter_rule");
        bindings(dsl, graph, touchedAt, "WRITE");
    }

    /**
     * States what fills each parameter of the root routine calls: the argument each parameter's
     * argMapping entry lands on, or the argument of its own name. A routine pins no method, so its
     * fills are the rule's rows as they stand.
     */
    public static void writeRoutines(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        fills(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_routine_parameter_rule");
        pairs(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_call_parameter_pair_rule", "ROUTINE");
        bindings(dsl, graph, touchedAt, "ROUTINE");
        OccurrenceValueSlots.write(dsl, graph, touchedAt, OccurrenceValueSlots.PARAMETER, "ROUTINE");
        defects(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_routine_parameter_defect_rule");
    }

    /**
     * Stages the fills of the calls of {@code callKind} from {@code stage}'s rule files {@code rules},
     * the kind's slice. Before the prune, the parameter bindings of those calls whose fill the stage
     * no longer states as the argument it lands on go: a binding names its fill, so one whose fill
     * changes away goes before the fill is rewritten, and one whose fill stays is left as it is. The
     * cascade takes the deleted bindings' extractions, which occurrence-builds states again later in
     * the same reading; {@link #bindings} states any new binding once the fills are merged.
     */
    private static void fills(DSLContext dsl, String graph, String callKind, String stage, String... rules) {
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        RuleText.fill(dsl, c, FILL_KEY, FILL_COLUMNS, "graphitron", stage, List.of(rules),
            Collections.nCopies(rules.length, new Object[] {graph}));
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        dsl.deleteFrom(p)
            .where(p.GRAPH_NAME.eq(graph), p.CALL_KIND.eq(callKind))
            .andNotExists(selectOne().from(RuleText.staged(c).as("s"))
                .where(p.CALL_COORDINATE.eq(staged("COORDINATE", String.class)),
                    p.CALL.eq(staged("CALL", String.class)),
                    p.POSITION.eq(staged("POSITION", Integer.class)),
                    p.CALL_KIND.eq(staged("CALL_KIND", String.class)),
                    p.FILL.eq(staged("FILL", String.class)),
                    p.COORDINATE.isNotDistinctFrom(staged("LANDING_COORDINATE", String.class))))
            .execute();
        RuleText.prune(dsl, c, FILL_KEY, c.CALL_KIND.eq(callKind), graph);
        RuleText.merge(dsl, c, FILL_KEY, FILL_KEY, FILL_COLUMNS, graph);
    }

    /** A column of the staged fills, under the alias {@link #fills} gives them. */
    private static <T> Field<T> staged(String column, Class<T> type) {
        return DSL.field(DSL.name("s", column), type);
    }

    /**
     * States what fills each parameter of the {@code @condition} calls, after the bindings decide which
     * tables they are applied to; then, from the stage's rule files, the pairs the fills came from, the
     * {@code PARAMETER} bindings of the occurrences they take and the parameters nothing binds.
     */
    public static void writeConditions(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A parameter a $parentKeys pair names, which the parameter rule leaves: the batch's keys, where
        // the call folds into a statement built for a batch keyed on the parent's own key.
        fills(dsl, graph, "CONDITION", BINDINGS, "graphitron_occurrence_condition_parameter_rule",
            "graphitron_occurrence_condition_parent_keys_rule");
        pairs(dsl, graph, "CONDITION", BINDINGS, "graphitron_occurrence_condition_parameter_pair_rule");
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", BINDINGS, "graphitron_occurrence_condition_parameter_binding_rule", graph, touchedAt);
        // The parameter's own key, every column of it written: the primary key's bound is generated.
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.CALL_COORDINATE, p.CALL, p.POSITION, p.CALL_KIND, p.FILL, p.KIND,
                p.TOUCHED_AT),
            "graphitron", BINDINGS, "graphitron_occurrence_condition_binding_parameter_rule", graph, touchedAt);
        defects(dsl, graph, "CONDITION", BINDINGS, "graphitron_occurrence_condition_parameter_defect_rule");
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
    public static void writeExpressions(DSLContext dsl, String graph) {
        fills(dsl, graph, "EXPRESSION", BINDINGS, "graphitron_occurrence_expression_parameter_rule");
    }

    /**
     * Stages the written pair each {@code ARGUMENT} fill of the calls of {@code callKind} came from,
     * read off the fills just merged and the landings the argMapping stage wrote; the slice is the
     * pairs under that kind's fills, a pair carrying no kind of its own. {@code parameters} bind
     * {@code ?2} and on.
     */
    private static void pairs(DSLContext dsl, String graph, String callKind, String stage, String rule,
                              Object... parameters) {
        var t = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        var bound = new Object[1 + parameters.length];
        bound[0] = graph;
        System.arraycopy(parameters, 0, bound, 1, parameters.length);
        RuleText.stage(dsl, t, PAIR_KEY, PAIR_COLUMNS,
            exists(selectOne().from(c)
                .where(c.GRAPH_NAME.eq(t.GRAPH_NAME), c.COORDINATE.eq(t.COORDINATE), c.CALL.eq(t.CALL),
                    c.POSITION.eq(t.POSITION), c.CALL_KIND.eq(callKind))),
            "graphitron", stage, rule, bound);
    }

    /**
     * Stages the parameters of the calls of {@code callKind} that nothing binds, or two fills bind,
     * from {@code stage}'s rule file {@code rule} once that kind's fills are merged, the kind's slice:
     * the facts the stage's own defect rule raises them from.
     */
    private static void defects(DSLContext dsl, String graph, String callKind, String stage, String rule) {
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        RuleText.stage(dsl, d, DEFECT_KEY, DEFECT_COLUMNS, d.CALL_KIND.eq(callKind), "graphitron", stage, rule,
            graph);
    }

    /**
     * Deletes the parameter bindings of the calls of {@code callKind} this reading did not mark. A
     * {@code PARAMETER} binding left with no parameter beneath it is stale whichever stage wrote it, the
     * cascade from a pruned fill having taken its parameter.
     */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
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
