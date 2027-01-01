package no.sikt.graphitron.model.lint;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.LINT_FINDING;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX_EDIT;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * The {@code lint-findings} stage of the graphitron anchor phase, and the writer of the findings the
 * store decides: {@code lint_finding_entry}, the {@code lint_finding} rows above it, and the fix and
 * edit a finding carries, each lint rule stated as a rule file of its own over the entry relations.
 *
 * <p>Each rule file decides everything its findings state, in SQL: which written positions break the
 * rule, in a file the graph reads from its recipe, outside the declarations the consumer excluded
 * and only while the build has not disabled the rule; the message, in the rule's own wording; and the
 * fix, where the rule offers one and it is safe at this position. One row per finding, wide enough to
 * carry its fix's columns, each rule inserted into the entry's stage table by a statement of its own;
 * the supertype, the fix and the edit are staged from it, pruned leaf to root and merged root to leaf. The supertype and the
 * fixes hold the findings the build's report carried as well, which the dev goal's load writes, so
 * this stage prunes only the rows of its own findings.
 *
 * <p>It reads what {@code anchor} writes, the deprecations the documents state, and what
 * {@code configuration} writes, the declarations the consumer excluded, beside the entry relations
 * and the configuration; the order rules read the occurrences, their bindings, producers and
 * orderings as well. It runs last.
 */
public final class LintFindingStage {

    private LintFindingStage() {}

    /** The stage's {@code meta_stage} name. */
    public static final String STAGE = "lint-findings";

    private static final String GATHERER = "graphitron";

    /** The rule files, one per lint rule the store decides, each yielding {@link #WIDE}. */
    private static final List<String> RULES = List.of(
        "type_names_pascal_case_rule",
        "field_names_camel_case_rule",
        "input_and_argument_names_camel_case_rule",
        "enum_values_screaming_snake_case_rule",
        "deprecations_have_a_reason_rule",
        "types_and_fields_have_descriptions_rule",
        "input_object_name_suffix_rule",
        "no_deprecated_directive_usage_rule",
        "no_typename_prefix_rule",
        "splitquery_redundant_on_service_child_rule",
        "connection_order_not_unique_rule",
        "list_order_not_unique_rule",
        "dml_write_length_unrouted_rule",
        "lookupkey_redundant_on_single_key_rule",
        "splitquery_redundant_on_discriminated_interface_child_rule",
        "redundant_record_directive_rule",
        "asconnection_same_table_pk_in_rule",
        "errors_sigil_redundant_rule",
        "table_on_input_ignored_rule");

    private static final Field<String> PLACE = field(name("PLACE"), SQLDataType.VARCHAR);
    private static final Field<String> MESSAGE = field(name("MESSAGE"), SQLDataType.VARCHAR);
    private static final Field<String> FIX_DESCRIPTION = field(name("FIX_DESCRIPTION"), SQLDataType.VARCHAR);

    private static final List<Field<?>> ENTRY_KEY = List.of(LINT_FINDING_ENTRY.GRAPH_NAME,
        LINT_FINDING_ENTRY.LINT_RULE, LINT_FINDING_ENTRY.SOURCE_NAME, LINT_FINDING_ENTRY.SOURCE_LINE,
        LINT_FINDING_ENTRY.SOURCE_COLUMN);

    /** The rule's columns, in its select list's order: the entry's, then what the levels above read. */
    private static final List<Field<?>> WIDE = List.of(LINT_FINDING_ENTRY.GRAPH_NAME,
        LINT_FINDING_ENTRY.LINT_RULE, LINT_FINDING_ENTRY.SOURCE_NAME, LINT_FINDING_ENTRY.SOURCE_LINE,
        LINT_FINDING_ENTRY.SOURCE_COLUMN, PLACE, MESSAGE, FIX_DESCRIPTION,
        LINT_FINDING_FIX_EDIT.START_LINE, LINT_FINDING_FIX_EDIT.START_COLUMN,
        LINT_FINDING_FIX_EDIT.END_LINE, LINT_FINDING_FIX_EDIT.END_COLUMN,
        LINT_FINDING_FIX_EDIT.REPLACEMENT);

    private static final List<Field<?>> FINDING_KEY = List.of(LINT_FINDING.GRAPH_NAME, LINT_FINDING.PLACE,
        LINT_FINDING.LINT_RULE);
    private static final List<Field<?>> FINDING_COLUMNS = List.of(LINT_FINDING.GRAPH_NAME, LINT_FINDING.PLACE,
        LINT_FINDING.LINT_RULE, LINT_FINDING.KIND, LINT_FINDING.MESSAGE);

    private static final List<Field<?>> FIX_KEY = List.of(LINT_FINDING_FIX.GRAPH_NAME, LINT_FINDING_FIX.PLACE,
        LINT_FINDING_FIX.LINT_RULE);
    private static final List<Field<?>> FIX_COLUMNS = List.of(LINT_FINDING_FIX.GRAPH_NAME,
        LINT_FINDING_FIX.PLACE, LINT_FINDING_FIX.LINT_RULE, LINT_FINDING_FIX.DESCRIPTION);

    private static final List<Field<?>> EDIT_KEY = List.of(LINT_FINDING_FIX_EDIT.GRAPH_NAME,
        LINT_FINDING_FIX_EDIT.PLACE, LINT_FINDING_FIX_EDIT.LINT_RULE, LINT_FINDING_FIX_EDIT.POSITION);
    private static final List<Field<?>> EDIT_COLUMNS = List.of(LINT_FINDING_FIX_EDIT.GRAPH_NAME,
        LINT_FINDING_FIX_EDIT.PLACE, LINT_FINDING_FIX_EDIT.LINT_RULE, LINT_FINDING_FIX_EDIT.POSITION,
        LINT_FINDING_FIX_EDIT.START_LINE, LINT_FINDING_FIX_EDIT.START_COLUMN,
        LINT_FINDING_FIX_EDIT.END_LINE, LINT_FINDING_FIX_EDIT.END_COLUMN,
        LINT_FINDING_FIX_EDIT.REPLACEMENT);

    /** The stage: the findings of {@code graph} the store decides, their messages and their fixes. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        var e = LINT_FINDING_ENTRY;
        var l = LINT_FINDING;
        var f = LINT_FINDING_FIX;
        var x = LINT_FINDING_FIX_EDIT;
        RuleText.fill(dsl, e, ENTRY_KEY, WIDE, GATHERER, STAGE, RULES,
            RULES.stream().map(rule -> new Object[] {graph}).toList());
        var s = RuleText.staged(e).as("s");
        RuleText.fill(dsl, l, FINDING_KEY, FINDING_COLUMNS, dsl
            .select(s(e.GRAPH_NAME), s(PLACE), s(e.LINT_RULE), inline("ENTRY").as(l.KIND.getName()), s(MESSAGE))
            .from(s));
        RuleText.fill(dsl, f, FIX_KEY, FIX_COLUMNS, dsl
            .select(s(e.GRAPH_NAME), s(PLACE), s(e.LINT_RULE), s(FIX_DESCRIPTION).as(f.DESCRIPTION.getName()))
            .from(s)
            .where(s(FIX_DESCRIPTION).isNotNull()));
        // One edit per fix, every rule's fix being a single edit today.
        RuleText.fill(dsl, x, EDIT_KEY, EDIT_COLUMNS, dsl
            .select(s(e.GRAPH_NAME), s(PLACE), s(e.LINT_RULE), inline(0).as(x.POSITION.getName()),
                s(x.START_LINE), s(x.START_COLUMN), s(x.END_LINE), s(x.END_COLUMN), s(x.REPLACEMENT))
            .from(s)
            .where(s(FIX_DESCRIPTION).isNotNull()));
        // Only this stage's findings: a fix or a finding the report carried is the dev goal's.
        var own = l.KIND.eq("ENTRY");
        RuleText.prune(dsl, x, EDIT_KEY, ownFinding(x.GRAPH_NAME, x.PLACE, x.LINT_RULE), graph);
        RuleText.prune(dsl, f, FIX_KEY, ownFinding(f.GRAPH_NAME, f.PLACE, f.LINT_RULE), graph);
        RuleText.prune(dsl, e, ENTRY_KEY, noCondition(), graph);
        RuleText.prune(dsl, l, FINDING_KEY, own, graph);
        RuleText.merge(dsl, l, FINDING_KEY, FINDING_KEY, FINDING_COLUMNS, graph);
        RuleText.merge(dsl, e, ENTRY_KEY, ENTRY_KEY, ENTRY_KEY, graph);
        RuleText.merge(dsl, f, FIX_KEY, FIX_KEY, FIX_COLUMNS, graph);
        RuleText.merge(dsl, x, EDIT_KEY, EDIT_KEY, EDIT_COLUMNS, graph);
    }

    /** Whether the finding a fix or an edit hangs off is one this stage writes. */
    private static org.jooq.Condition ownFinding(Field<String> graph, Field<String> place, Field<String> rule) {
        var l = LINT_FINDING.as("own");
        return DSL.exists(selectOne().from(l)
            .where(l.GRAPH_NAME.eq(graph), l.PLACE.eq(place), l.LINT_RULE.eq(rule), l.KIND.eq("ENTRY")));
    }

    /** {@code column} of the staged entry rows, read by name. */
    private static <T> Field<T> s(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}
