package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_OPEN_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_OPEN_SLOT;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.not;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_call_parameter}: what fills each parameter of each call, from
 * the call kind's rule for the method the call pinned, staged, pruned and merged. The table whose
 * generated jOOQ record a parameter takes is the declared parameter's,
 * {@code graphitron_occurrence_call_declared_parameter}, never a fill's.
 *
 * <p>Each {@code ARGUMENT} fill is also the {@code PARAMETER} binding of the occurrence it takes, in
 * {@code graphitron_occurrence_binding_parameter}, which alone states which occurrence supplies the
 * parameter: a reader at an argument asks its binding for the parameter it fills. A fill rule names
 * that occurrence as its {@code landing_coordinate}, a column of the fills' stage table and of no
 * stored relation; one statement stages the fills, the bindings read off its {@code ARGUMENT} rows and
 * the {@code graphitron_occurrence_binding} rows they hang under, then prunes and merges all three,
 * so the next statement or rule reading a landing reads this one's.
 *
 * <p>Two stages own the rows, by call kind, the kind being each prune's slice, and a binding's the
 * call kind of the parameter beneath it. The service, write and
 * root routine calls' are {@link OccurrenceProducers}', ahead of {@link OccurrenceDepths}, whose
 * sources read a record a service takes; the condition and expression calls' are
 * {@link OccurrenceBindings}', after the depths, since a condition's call waits on the bindings. A
 * condition's {@code SOURCE} fill, a parameter written as {@code $parentKeys}, has a rule of its own
 * beside the condition parameter rule, staged into the same slice. The condition calls' fills are a
 * precedence ladder of three statements, the named rungs, the steps by one and by type, and the step
 * by field, each pruning the rows its join to the stored open parameters and open elements says are
 * its own.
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

    /** The fill's columns, which the merge writes. */
    private static final List<Field<?>> FILL_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.PARAMETER_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.FILL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CONTEXT_KEY, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.SESSION_MEMBER);

    /**
     * The occurrence an {@code ARGUMENT} fill takes, NULL for every other fill: a column of the fills'
     * stage table, from which the {@code PARAMETER} binding is read, and of no stored relation.
     */
    private static final Field<String> LANDING = DSL.field(DSL.name("LANDING_COORDINATE"), SQLDataType.VARCHAR);

    /** The columns every fill rule names, in order: the fill's, the landing beside its fill. */
    private static final List<Field<?>> FILL_RULE_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER.PARAMETER_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.FILL,
        LANDING, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.CONTEXT_KEY, GRAPHITRON_OCCURRENCE_CALL_PARAMETER.SESSION_MEMBER);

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

    /** The parameter binding's primary key, its bound generated from the parameter. */
    private static final List<Field<?>> BINDING_PARAMETER_KEY = List.of(
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.GRAPH_NAME, GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.COORDINATE,
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.BOUND);

    /** The parameter binding's columns, as {@link #fills} reads them off the staged fills; the bound is generated. */
    private static final List<Field<?>> BINDING_PARAMETER_COLUMNS = List.of(
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.COORDINATE, GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.CALL_COORDINATE,
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.CALL, GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.POSITION,
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.CALL_KIND, GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.FILL,
        GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.KIND);

    private static final List<Field<?>> DEFECT_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.POSITION, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CODE);

    /** The columns every defect rule names, in order. */
    private static final List<Field<?>> DEFECT_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.PARAMETER_NAME, GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT.CODE);

    /**
     * States what fills each parameter of the service calls, the method each took, from the stage's
     * rule file {@code graphitron_occurrence_call_parameter_rule}, which states the method's fills,
     * with the bindings of the arguments they take. Two statements write the service calls' defects:
     * the parameters an author wrote two fills for first, which the fills leave unfilled, then the rest
     * once the fills are merged, each pruning its own codes.
     */
    public static void writeServices(DSLContext dsl, String graph) {
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        var twice = d.CODE.eq("PARAMETER_FILLED_TWICE");
        defects(dsl, graph, "SERVICE", twice, PRODUCERS, "graphitron_occurrence_service_parameter_filled_twice_rule");
        fills(dsl, graph, "SERVICE", PRODUCERS, "graphitron_occurrence_call_parameter_rule");
        pairs(dsl, graph, "SERVICE", PRODUCERS, "graphitron_occurrence_call_parameter_pair_rule", "SERVICE");
        OccurrenceValueSlots.write(dsl, graph, OccurrenceValueSlots.PARAMETER, "SERVICE");
        defects(dsl, graph, "SERVICE", not(twice), PRODUCERS, "graphitron_occurrence_service_parameter_defect_rule");
    }

    /**
     * States what fills each parameter of the write calls: each argument of the write's field, an input
     * object bound against the record of the table written, with its binding. A write pins no method,
     * so its fills are the rule's rows as they stand.
     */
    public static void writeWrites(DSLContext dsl, String graph) {
        fills(dsl, graph, "WRITE", PRODUCERS, "graphitron_occurrence_write_parameter_rule");
    }

    /**
     * States what fills each parameter of the root routine calls: the argument each parameter's
     * argMapping entry lands on, or the argument of its own name, with its binding. A routine pins no
     * method, so its fills are the rule's rows as they stand.
     */
    public static void writeRoutines(DSLContext dsl, String graph) {
        fills(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_routine_parameter_rule");
        pairs(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_call_parameter_pair_rule", "ROUTINE");
        OccurrenceValueSlots.write(dsl, graph, OccurrenceValueSlots.PARAMETER, "ROUTINE");
        defects(dsl, graph, "ROUTINE", PRODUCERS, "graphitron_occurrence_routine_parameter_defect_rule");
    }

    /**
     * Stages the fills of the calls of {@code callKind} from {@code stage}'s rule files {@code rules},
     * with the bindings of the arguments they take, the kind's slice.
     */
    private static void fills(DSLContext dsl, String graph, String callKind, String stage, String... rules) {
        fills(dsl, graph, callKind, Rung.WHOLE, stage, rules);
    }

    /**
     * Which of a call kind's fills, and of the bindings beneath them, one statement of several writing
     * the kind's fills states: {@code fill} a condition on {@code graphitron_occurrence_call_parameter},
     * unaliased, and {@code binding} the same rows asked of
     * {@code graphitron_occurrence_binding_parameter}, unaliased, the binding standing for the fill
     * whose parameter it binds.
     */
    private record Rung(Condition fill, Condition binding) {
        /** The one statement writing all of a kind's fills. */
        static final Rung WHOLE = new Rung(noCondition(), noCondition());
    }

    /**
     * {@link #fills(DSLContext, String, String, String, String...)} for one statement of several
     * writing the kind's fills, {@code rung} saying which of the kind's rows it states. The rules'
     * rows are staged with the landing each {@code ARGUMENT} fill takes; the
     * {@code PARAMETER} bindings are read off the staged {@code ARGUMENT} rows, and the bindings they
     * hang under off those. Then, leaf to root, the fills of the rung the stage lacks go, the cascade
     * taking their bindings; the bindings of the rung, or at a parameter the statement now fills, that
     * the stage lacks, one whose landing changed among them; and the {@code PARAMETER} bindings left
     * with no parameter beneath. Last, root to leaf, the fills, the bindings and the parameter bindings
     * are merged, so a rule reading a landing after this statement reads this reading's.
     */
    private static void fills(DSLContext dsl, String graph, String callKind, Rung rung, String stage,
                              String... rules) {
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.fill(dsl, c, FILL_KEY, FILL_RULE_COLUMNS, "graphitron", stage, List.of(rules),
            Collections.nCopies(rules.length, new Object[] {graph}));
        RuleText.fill(dsl, p, BINDING_PARAMETER_KEY, BINDING_PARAMETER_COLUMNS, dsl
            .select(staged(c.GRAPH_NAME), staged(LANDING), staged(c.COORDINATE), staged(c.CALL),
                staged(c.POSITION), staged(c.CALL_KIND), staged(c.FILL), inline(PARAMETER))
            .from(RuleText.staged(c).as("s"))
            .where(staged(c.FILL).eq("ARGUMENT")));
        RuleText.fill(dsl, b, OccurrenceBindings.BINDING_KEY, OccurrenceBindings.BINDING_KEY, dsl
            .selectDistinct(staged(b.GRAPH_NAME), staged(b.COORDINATE), staged(b.BOUND), staged(b.KIND))
            .from(RuleText.staged(p).as("s")));
        RuleText.prune(dsl, c, FILL_KEY, c.CALL_KIND.eq(callKind).and(rung.fill()), graph);
        RuleText.prune(dsl, p, BINDING_PARAMETER_KEY, p.CALL_KIND.eq(callKind)
            .and(rung.binding().or(exists(selectOne().from(RuleText.staged(c).as("s"))
                .where(staged(c.COORDINATE).eq(p.CALL_COORDINATE), staged(c.CALL).eq(p.CALL),
                    staged(c.POSITION).eq(p.POSITION))))), graph);
        RuleText.prune(dsl, b, OccurrenceBindings.BINDING_KEY, b.KIND.eq(PARAMETER).andNotExists(selectOne().from(p)
            .where(p.GRAPH_NAME.eq(b.GRAPH_NAME), p.COORDINATE.eq(b.COORDINATE), p.BOUND.eq(b.BOUND))), graph);
        RuleText.merge(dsl, c, FILL_KEY, FILL_KEY, FILL_COLUMNS, graph);
        RuleText.merge(dsl, b, OccurrenceBindings.BINDING_KEY, OccurrenceBindings.BINDING_KEY,
            OccurrenceBindings.BINDING_KEY, graph);
        RuleText.merge(dsl, p, BINDING_PARAMETER_KEY, BINDING_PARAMETER_KEY, BINDING_PARAMETER_COLUMNS, graph);
    }

    /** {@code column}, by its name, of a stage table under the alias {@link #fills} gives it. */
    private static <T> Field<T> staged(Field<T> column) {
        return DSL.field(DSL.name("s", column.getName()), column.getDataType());
    }

    /**
     * States what fills each parameter of the {@code @condition} calls, after the bindings decide which
     * tables they are applied to, with the bindings of the arguments they take; then, from the stage's
     * rule files, the pairs the fills came from and the parameters nothing binds.
     */
    public static void writeConditions(DSLContext dsl, String graph) {
        // A parameter a $parentKeys pair names, which the parameter rule leaves: the batch's keys, where
        // the call folds into a statement built for a batch keyed on the parent's own key.
        // The parameters and the elements the named rungs leave to the by-type steps first: they read
        // no fill, and each statement below prunes by them.
        var op = GRAPHITRON_OCCURRENCE_CONDITION_OPEN_PARAMETER;
        RuleText.stage(dsl, op, List.of(op.GRAPH_NAME, op.COORDINATE, op.CALL, op.POSITION),
            List.of(op.GRAPH_NAME, op.COORDINATE, op.CALL, op.POSITION), noCondition(), "graphitron", BINDINGS,
            "graphitron_occurrence_condition_open_parameter_rule", graph);
        var os = GRAPHITRON_OCCURRENCE_CONDITION_OPEN_SLOT;
        RuleText.stage(dsl, os, List.of(os.GRAPH_NAME, os.COORDINATE, os.CALL, os.SLOT_COORDINATE),
            List.of(os.GRAPH_NAME, os.COORDINATE, os.CALL, os.SLOT_COORDINATE), noCondition(), "graphitron",
            BINDINGS, "graphitron_occurrence_condition_open_slot_rule", graph);
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        var p = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        // Whether a fill's parameter is open, and whether the argument binding it is an open element:
        // for a fill, through the binding of its parameter; for a binding, its own.
        var landed = p.as("landed");
        var fillOpen = exists(selectOne().from(op)
            .where(op.GRAPH_NAME.eq(c.GRAPH_NAME), op.COORDINATE.eq(c.COORDINATE), op.CALL.eq(c.CALL),
                op.POSITION.eq(c.POSITION)));
        var fillOnOpenSlot = exists(selectOne().from(landed)
            .join(os).on(os.GRAPH_NAME.eq(landed.GRAPH_NAME), os.COORDINATE.eq(landed.CALL_COORDINATE),
                os.CALL.eq(landed.CALL), os.SLOT_COORDINATE.eq(landed.COORDINATE))
            .where(landed.GRAPH_NAME.eq(c.GRAPH_NAME), landed.CALL_COORDINATE.eq(c.COORDINATE),
                landed.CALL.eq(c.CALL), landed.POSITION.eq(c.POSITION)));
        var bindingOpen = exists(selectOne().from(op)
            .where(op.GRAPH_NAME.eq(p.GRAPH_NAME), op.COORDINATE.eq(p.CALL_COORDINATE), op.CALL.eq(p.CALL),
                op.POSITION.eq(p.POSITION)));
        var bindingOnOpenSlot = exists(selectOne().from(os)
            .where(os.GRAPH_NAME.eq(p.GRAPH_NAME), os.COORDINATE.eq(p.CALL_COORDINATE), os.CALL.eq(p.CALL),
                os.SLOT_COORDINATE.eq(p.COORDINATE)));
        // A precedence ladder of three statements, each owning the fills of its rung: the named rungs
        // every fill whose parameter is not open; the steps by one and by type the open parameters'
        // fills landing on an open element; the step by field, which reads what those two stored, the
        // open parameters' fills landing inside one.
        fills(dsl, graph, "CONDITION", new Rung(not(fillOpen), not(bindingOpen)), BINDINGS,
            "graphitron_occurrence_condition_parameter_rule", "graphitron_occurrence_condition_parent_keys_rule");
        fills(dsl, graph, "CONDITION", new Rung(fillOpen.and(fillOnOpenSlot), bindingOpen.and(bindingOnOpenSlot)),
            BINDINGS, "graphitron_occurrence_condition_parameter_by_type_rule");
        fills(dsl, graph, "CONDITION",
            new Rung(fillOpen.and(not(fillOnOpenSlot)), bindingOpen.and(not(bindingOnOpenSlot))), BINDINGS,
            "graphitron_occurrence_condition_parameter_by_field_rule");
        pairs(dsl, graph, "CONDITION", BINDINGS, "graphitron_occurrence_condition_parameter_pair_rule");
        defects(dsl, graph, "CONDITION", BINDINGS, "graphitron_occurrence_condition_parameter_defect_rule");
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
        defects(dsl, graph, callKind, noCondition(), stage, rule);
    }

    /**
     * {@link #defects(DSLContext, String, String, String, String)} for one statement of several writing
     * the kind's defects, {@code only} saying which of them, by a condition on
     * {@code graphitron_occurrence_call_parameter_defect}, this statement states and prunes.
     */
    private static void defects(DSLContext dsl, String graph, String callKind, Condition only, String stage,
                                String rule) {
        var d = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_DEFECT;
        RuleText.stage(dsl, d, DEFECT_KEY, DEFECT_COLUMNS, d.CALL_KIND.eq(callKind).and(only), "graphitron", stage,
            rule, graph);
    }

}
