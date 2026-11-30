package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY_ACCEPT_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY_VOUCHED_FOR_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_CONTEXT_KEY_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ANCHOR_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ROOT_FIELD_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DISCRIMINATOR_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MACRO_EXPANSION_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLE_TYPE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_VOCABULARY_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_LEGACY_KEY_SHAPE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SPELLED_TABLE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_CLAIM_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FETCHER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_WRITE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTCOME_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_READ_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_COLUMN_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_GENERATED_SCALAR_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ROUTE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MINTED_KEY_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BUILD_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_MEMBER_FILL_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARAMETER_BUILD_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_LANDING_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_ORDER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SORT_KEY_PATH_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_DEPTH_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NEED_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT_DETAIL_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_RESULT_SHAPE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ROUTINE_WRITE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SERVICE_SHAPE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SERVICE_SOURCE_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SERVICE_RETURN_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FACET_ENTRY_DEFECT_RULE;
import static no.sikt.graphitron.model.Tables.META_STAGE;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_entry_defect} from a stage's rule view: the defects that stage's
 * facts break, at the positions they were written, as the stage's last statement, each row keyed by
 * the stage that raised it.
 *
 * <p>Nobody owns a code: a rule is raised by the first stage holding its facts, and two stages may
 * raise one code, each its own rows. Each raising stage has its own rule view, whose rows name the
 * stage, given in a {@link Rule} beside the stage that runs it, and the writer is one statement over
 * that view; the sweep is the gatherer's, once after its last stage, taking the rows its stages raised.
 * A stage raising defects adds its view, a {@link Rule} and the view's {@code meta_stage_rule} row, and
 * calls {@link #derive} as its last statement, touching no other stage's rows. What this class adds is who evaluates a rule
 * and when.
 *
 * <p>{@link Outboxes} raises the {@code OUTBOX_} codes its relations judge, from
 * {@code graphitron_outbox_entry_defect_rule}, and every graphitron code is raised so, by the stage
 * whose facts it judges; no stage runs after the others to raise what they leave.
 *
 * <p><b>Stored because it is read interactively and costs a walk.</b> Most of the rule is cheap,
 * the write arms reading entries the gatherer already anchored. The chain arms were not: they
 * reached a two-sided recursive walk over every chain in the graph, and a per-file predicate cannot
 * push into a recursion behind a view boundary. As a
 * view the whole thing was re-walked on every read, and the read that matters is the editor's, one
 * file's diagnostics on the interactive path. The LSP's scan-count gate is what caught it, and
 * what it measured is recorded with the item's other measurements rather than here, a ceiling
 * being a number that moves.
 *
 * <p>The deciding argument is not the number, though, and would hold at a smaller one: the walk
 * already runs once per capture. {@link Steps} stores every step the walk takes and every place it
 * stops, and writes the walk's own defects as it goes.
 * Computing them again per read is a second evaluation of a rule the capture has already run, which
 * is the shape this whole arc exists to remove rather than a cost to be weighed. The same holds
 * inside the rules: the chain arms read the stored walk rather than walking, because a walk named
 * from a correlated subquery is walked once per chain it drives.
 */
public final class EntryDefects {

    private EntryDefects() {}

    /**
     * One stage's rule: the {@code meta_stage} row that raises what it emits and runs its writer, and
     * the rule, a view with {@code graphitron_entry_defect}'s columns but the mark, its stage column
     * naming that stage, or a file in the stage's folder, {@code rule}, whose select list names
     * {@link #FILE_COLUMNS} in that order.
     */
    public record Rule(String stage, Table<?> view, String gatherer, String rule) {

        public Rule(String stage, Table<?> view) {
            this(stage, view, null, null);
        }

        /** A rule that is a file in {@code gatherer}'s folder for {@code stage}. */
        static Rule file(String gatherer, String stage, String rule) {
            return new Rule(stage, null, gatherer, rule);
        }
    }

    /** The columns a file rule's select list names, in order, the mark last. */
    static final List<Field<?>> FILE_COLUMNS = List.of(GRAPHITRON_ENTRY_DEFECT.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT.CODE, GRAPHITRON_ENTRY_DEFECT.DETAIL,
        GRAPHITRON_ENTRY_DEFECT.STAGE, GRAPHITRON_ENTRY_DEFECT.TOUCHED_AT);

    /** The outbox stage's rule. */
    public static final Rule OUTBOX = Rule.file("graphitron", "outbox", "graphitron_outbox_entry_defect_rule");

    /**
     * The call defects' rule, {@link OccurrenceProducers}: a root routine's parameter nothing fills, and
     * a re-read of what a delete removed. The stage raises its @service and facet families from rules
     * of their own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule PRODUCERS =
        new Rule("occurrence-producers", GRAPHITRON_OCCURRENCE_PRODUCER_ENTRY_DEFECT_RULE);

    /** The @service shapes graphitron does not generate or a Java method cannot declare. */
    public static final Rule SERVICE_SHAPES =
        new Rule("occurrence-producers", GRAPHITRON_OCCURRENCE_SERVICE_SHAPE_ENTRY_DEFECT_RULE);

    /** What a @service's source parameter collects and the records it answers are keyed by. */
    public static final Rule SERVICE_SOURCES =
        new Rule("occurrence-producers", GRAPHITRON_OCCURRENCE_SERVICE_SOURCE_ENTRY_DEFECT_RULE);

    /** A @service's answer that does not match its field. */
    public static final Rule SERVICE_RETURNS =
        new Rule("occurrence-producers", GRAPHITRON_OCCURRENCE_SERVICE_RETURN_ENTRY_DEFECT_RULE);

    /** The facets of a connection its producers disagree on or graphitron does not generate yet. */
    public static final Rule FACETS =
        new Rule("occurrence-producers", GRAPHITRON_OCCURRENCE_FACET_ENTRY_DEFECT_RULE);

    /**
     * The node id binding defects' rule, {@link OccurrenceBindings}. The stage raises its method
     * binding and field read families from rules of their own beside it, so no rule nests a union
     * deeper than seven.
     */
    public static final Rule BINDINGS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_binding_entry_defect_rule");

    /** An @externalField's or a @condition's method that its binding cannot call. */
    public static final Rule METHOD_BINDINGS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_method_binding_entry_defect_rule");

    /** What a field reads where it is bound that graphitron does not read yet. */
    public static final Rule FIELD_READS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_field_read_entry_defect_rule");

    /** A row input's @condition its needs reach by different steps, which the read cannot choose between. */
    public static final Rule FILTER_CONDITIONS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_filter_condition_entry_defect_rule");

    /** The written orderings' and lookup keys' defects, judged by the field targets. */
    public static final Rule FIELD_TARGETS =
        new Rule("field-targets", GRAPHITRON_FIELD_TARGET_ENTRY_DEFECT_RULE);

    /** The lookup key defects' rule, {@link OccurrenceLookupKeys}. */
    public static final Rule LOOKUP_KEYS =
        new Rule("occurrence-lookup-keys", GRAPHITRON_OCCURRENCE_LOOKUP_KEY_ENTRY_DEFECT_RULE);

    /**
     * The ordering defects' rule, {@link OccurrenceOrderings}. The stage raises its read order family
     * from a rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule ORDERINGS =
        new Rule("occurrence-orderings", GRAPHITRON_OCCURRENCE_ORDER_ENTRY_DEFECT_RULE);

    /** Which rows a read hands back, and in what order, where nothing written decides it. */
    public static final Rule READ_ORDERS =
        new Rule("occurrence-orderings", GRAPHITRON_OCCURRENCE_READ_ORDER_ENTRY_DEFECT_RULE);

    /**
     * What a sort key's path cannot state, raised by {@link OccurrenceOrderings} beside
     * {@link #ORDERINGS} rather than as arms of it, as {@link #ROUTINE_WRITES} is beside its stage's rule.
     */
    public static final Rule SORT_KEY_PATHS =
        new Rule("occurrence-orderings", GRAPHITRON_OCCURRENCE_SORT_KEY_PATH_ENTRY_DEFECT_RULE);

    /**
     * The node id slot defects' rule, {@link OccurrenceBuilds}: where a decoded id meets the parameter
     * or member taking it. The stage raises its member fill, parameter build and node id landing
     * families from rules of their own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule BUILDS = new Rule("occurrence-builds", GRAPHITRON_OCCURRENCE_BUILD_ENTRY_DEFECT_RULE);

    /** How an input object's fields fill the members of the class a call builds. */
    public static final Rule MEMBER_FILLS =
        new Rule("occurrence-builds", GRAPHITRON_OCCURRENCE_MEMBER_FILL_ENTRY_DEFECT_RULE);

    /** What a call's parameter takes an input object as. */
    public static final Rule PARAMETER_BUILDS =
        new Rule("occurrence-builds", GRAPHITRON_OCCURRENCE_PARAMETER_BUILD_ENTRY_DEFECT_RULE);

    /** Where a node id lands on a table. */
    public static final Rule NODE_ID_LANDINGS =
        new Rule("occurrence-builds", GRAPHITRON_OCCURRENCE_NODE_ID_LANDING_ENTRY_DEFECT_RULE);

    /** The participant defects' rule, {@link OccurrenceParticipants}. */
    public static final Rule PARTICIPANTS =
        new Rule("occurrence-participants", GRAPHITRON_OCCURRENCE_PARTICIPANT_ENTRY_DEFECT_RULE);

    /**
     * The route defects' rule, {@link OccurrenceRoutes}, and a generated scalar nothing decodes, read
     * after the {@link #TENANTS} defects it stands aside for.
     */
    public static final Rule ROUTES =
        new Rule("occurrence-routes", GRAPHITRON_OCCURRENCE_ROUTE_ENTRY_DEFECT_RULE);

    /**
     * The tenant binding defects' rule, {@link OccurrenceTenants}. The stage raises its argument
     * read, filter column and generated scalar families from rules of their own beside it, so no rule
     * nests a union deeper than seven.
     */
    public static final Rule TENANTS =
        new Rule("occurrence-tenants", GRAPHITRON_OCCURRENCE_TENANT_ENTRY_DEFECT_RULE);

    /** An argument or input field nothing reads. */
    public static final Rule ARGUMENT_READS =
        new Rule("occurrence-tenants", GRAPHITRON_OCCURRENCE_ARGUMENT_READ_ENTRY_DEFECT_RULE);

    /** A filter's argument or input field that names no column. */
    public static final Rule FILTER_COLUMNS =
        new Rule("occurrence-tenants", GRAPHITRON_OCCURRENCE_FILTER_COLUMN_ENTRY_DEFECT_RULE);

    /** Where a generated scalar's value cannot be bound. */
    public static final Rule GENERATED_SCALARS =
        new Rule("occurrence-tenants", GRAPHITRON_OCCURRENCE_GENERATED_SCALAR_ENTRY_DEFECT_RULE);

    /**
     * The keys and lift defects' rule, {@link OccurrenceDepthDefects}. The stage raises its other
     * families from rules of their own beside it, {@link #RESULT_SHAPES}, {@link #PARTICIPANT_DETAILS}, {@link #COLUMNS},
     * {@link #NEEDS}, {@link #FILTERS} and {@link #ROUTINE_WRITES}: H2 keeps a parsed copy of a union
     * at every level of its nesting, so no rule nests one deeper than seven.
     */
    public static final Rule DEPTHS = new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_DEPTH_ENTRY_DEFECT_RULE);

    /** The shapes a producer's result cannot take where its field puts it. */
    public static final Rule RESULT_SHAPES =
        new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_RESULT_SHAPE_ENTRY_DEFECT_RULE);

    /**
     * The detail-table participants of a discriminated root read that its joined read cannot serve.
     */
    public static final Rule PARTICIPANT_DETAILS =
        new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_PARTICIPANT_DETAIL_ENTRY_DEFECT_RULE);

    /** The column or member a field reads or writes, naming none or several. */
    public static final Rule COLUMNS = new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_COLUMN_ENTRY_DEFECT_RULE);

    /** The routes a need for a table takes. */
    public static final Rule NEEDS = new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_NEED_ENTRY_DEFECT_RULE);

    /** What a filter term or a list's condition cannot compare. */
    public static final Rule FILTERS = new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_FILTER_ENTRY_DEFECT_RULE);

    /** The routine writes refused or not generated yet. */
    public static final Rule ROUTINE_WRITES =
        new Rule("occurrence-depth-defects", GRAPHITRON_OCCURRENCE_ROUTINE_WRITE_ENTRY_DEFECT_RULE);

    /**
     * The entity key stage's rule, {@link EntityKeyAlternatives}. The stage raises its @accept family
     * from a rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule ENTITY_KEYS =
        new Rule("entity-key-alternatives", GRAPHITRON_ENTITY_KEY_ENTRY_DEFECT_RULE);

    /** An @accept's vouchers and the key they resolve the type by. */
    public static final Rule ENTITY_KEY_ACCEPTS =
        new Rule("entity-key-alternatives", GRAPHITRON_ENTITY_KEY_ACCEPT_ENTRY_DEFECT_RULE);

    /** What an @accept vouches for: a field reading no column, values of another shape, a connection not generated. */
    public static final Rule ENTITY_KEY_VOUCHED_FOR =
        new Rule("entity-key-alternatives", GRAPHITRON_ENTITY_KEY_VOUCHED_FOR_ENTRY_DEFECT_RULE);

    /** The minted-keys stage's rule, {@link MintedKeys}. */
    public static final Rule MINTED_KEYS = new Rule("minted-keys", GRAPHITRON_MINTED_KEY_ENTRY_DEFECT_RULE);

    /**
     * The code-references stage's rule: a reference resolving to no one method or to one its directive
     * cannot call, a {@code @condition}'s overloads disagreeing, and a service holder nothing builds.
     */
    public static final Rule CODE_REFERENCES =
        new Rule("code-references", GRAPHITRON_CODE_REFERENCE_ENTRY_DEFECT_RULE);

    /**
     * The voucher stage's rule, {@link Vouchers}. The stage raises its voucher field family from a
     * rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule VOUCHERS = new Rule("vouchers", GRAPHITRON_VOUCHER_ENTRY_DEFECT_RULE);

    /** The fields a voucher vouches for or carries. */
    public static final Rule VOUCHER_FIELDS =
        new Rule("vouchers", GRAPHITRON_VOUCHER_FIELD_ENTRY_DEFECT_RULE);

    /**
     * The argMapping pairs stage's rule: a {@code $tenant} where nothing reads it, and the session,
     * context and scope sigils.
     */
    public static final Rule ARGMAPPING_PAIRS =
        new Rule("argmapping-pairs", GRAPHITRON_ARGMAPPING_PAIR_ENTRY_DEFECT_RULE);

    /** The call-context-keys stage's rule: a parameter given a context key twice. */
    public static final Rule CALL_CONTEXT_KEYS =
        new Rule("call-context-keys", GRAPHITRON_CALL_CONTEXT_KEY_ENTRY_DEFECT_RULE);

    /** The argmapping-landings stage's rule, {@link ArgMappingLandings}: a written path that lands nowhere. */
    public static final Rule ARGMAPPING_LANDINGS =
        new Rule("argmapping-landings", GRAPHITRON_ARGMAPPING_LANDING_ENTRY_DEFECT_RULE);

    /**
     * The anchor stage's rule, {@link no.sikt.graphitron.model.capture.document.GraphitronAnchor}: what the
     * documents and the gatherers ahead of this one decide alone. The stage raises its root field and
     * discriminator families from rules of their own beside it, so no rule nests a union deeper than
     * seven.
     */
    public static final Rule ANCHOR = new Rule("anchor", GRAPHITRON_ANCHOR_ENTRY_DEFECT_RULE);

    /** What a root field's directives state that it cannot be. */
    public static final Rule ROOT_FIELDS =
        new Rule("anchor", GRAPHITRON_ROOT_FIELD_ENTRY_DEFECT_RULE);

    /** A @discriminator no container reads or two members share. */
    public static final Rule DISCRIMINATORS =
        new Rule("anchor", GRAPHITRON_DISCRIMINATOR_ENTRY_DEFECT_RULE);

    /** The macro-expansion stage's rule, judging the expanded schema's fields, connections and carriers. */
    public static final Rule MACRO_EXPANSION =
        new Rule("macro-expansion", GRAPHITRON_MACRO_EXPANSION_ENTRY_DEFECT_RULE);

    /** The assert-types stage's rule, {@link AssertTypes}: what an {@code @assertType} names that is not there. */
    public static final Rule ASSERT_TYPES =
        new Rule("assert-types", GRAPHITRON_ASSERT_TYPE_ENTRY_DEFECT_RULE);

    /** The table-types stage's rule, {@link TableTypes}: what a binding's table answers about it. */
    public static final Rule TABLE_TYPES = new Rule("table-types", GRAPHITRON_TABLE_TYPE_ENTRY_DEFECT_RULE);

    /** The nodes stage's rule, {@link Nodes}. */
    public static final Rule NODES = new Rule("nodes", GRAPHITRON_NODE_ENTRY_DEFECT_RULE);

    /** The directive-applications stage's rule, judging the applications across the expanded schema. */
    public static final Rule DIRECTIVE_APPLICATIONS =
        new Rule("directive-applications", GRAPHITRON_DIRECTIVE_APPLICATION_ENTRY_DEFECT_RULE);

    /** The federation-vocabulary stage's rule, judging the composed schema's type names. */
    public static final Rule FEDERATION_VOCABULARY =
        new Rule("federation-vocabulary", GRAPHITRON_FEDERATION_VOCABULARY_ENTRY_DEFECT_RULE);

    /** The legacy key shapes stage's rule, {@link NodeLegacyKeyShapes}: the verdicts it wrote, placed. */
    public static final Rule NODE_LEGACY_KEY_SHAPES =
        new Rule("node-legacy-key-shapes", GRAPHITRON_NODE_LEGACY_KEY_SHAPE_ENTRY_DEFECT_RULE);

    /** The binding-claims stage's rule, {@link BindingClaims}: a {@code @nodeId} or a node's own id. */
    public static final Rule BINDING_CLAIMS =
        new Rule("binding-claims", GRAPHITRON_BINDING_CLAIM_ENTRY_DEFECT_RULE);

    /** The spelled-tables stage's rule, {@link SpelledTables}: a written table name's resolution. */
    public static final Rule SPELLED_TABLES =
        new Rule("spelled-tables", GRAPHITRON_SPELLED_TABLE_ENTRY_DEFECT_RULE);

    /** The path-claims stage's rule, {@link PathClaims}: a path with no table to reach, and claim conflicts. */
    public static final Rule PATH_CLAIMS =
        new Rule("path-claims", GRAPHITRON_PATH_CLAIM_ENTRY_DEFECT_RULE);

    /**
     * The fetchers stage's rule, {@link Fetchers}: the fetchers' and results' defects. The stage raises
     * its write and outcome families from rules of their own beside it, so no rule nests a union
     * deeper than seven.
     */
    public static final Rule FETCHERS = new Rule("fetchers", GRAPHITRON_FETCHER_ENTRY_DEFECT_RULE);

    /** What a write and the fields reading what it hands back cannot do. */
    public static final Rule WRITES =
        new Rule("fetchers", GRAPHITRON_WRITE_ENTRY_DEFECT_RULE);

    /** An outcome's errors fields and the checked exceptions no handler catches. */
    public static final Rule OUTCOMES =
        new Rule("fetchers", GRAPHITRON_OUTCOME_ENTRY_DEFECT_RULE);

    /**
     * Writes the graph's rows of {@code rule}'s view, each marked with {@code readAt}: a row already
     * stored under the same position, code and stage takes the reading's mark and detail, a new one is
     * inserted. Nothing is deleted here; {@link #sweep} does that once every stage of the gatherer
     * has run.
     */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt, Rule rule) {
        if (rule.rule() != null) {
            var d = GRAPHITRON_ENTRY_DEFECT;
            RuleText.write(dsl, d, List.of(d.GRAPH_NAME, d.SOURCE_NAME, d.SOURCE_LINE, d.SOURCE_COLUMN,
                d.CODE, d.STAGE), FILE_COLUMNS, rule.gatherer(), rule.stage(), rule.rule(), graphName, readAt);
            return;
        }
        var target = GRAPHITRON_ENTRY_DEFECT;
        var view = rule.view();
        // The rule's columns are the defect table's, read through the name the rule goes by.
        var row = target.as(view.getName());
        var source = dsl.select(row.GRAPH_NAME, row.SOURCE_NAME, row.SOURCE_LINE, row.SOURCE_COLUMN,
                row.CODE, row.STAGE, row.DETAIL)
            .from(view)
            .where(row.GRAPH_NAME.eq(graphName))
            .asTable("r");
        Field<String> graph = column(source, "GRAPH_NAME", String.class);
        Field<String> file = column(source, "SOURCE_NAME", String.class);
        Field<Integer> line = column(source, "SOURCE_LINE", Integer.class);
        Field<Integer> column = column(source, "SOURCE_COLUMN", Integer.class);
        Field<String> code = column(source, "CODE", String.class);
        Field<String> stage = column(source, "STAGE", String.class);
        Field<String> detail = column(source, "DETAIL", String.class);
        dsl.mergeInto(target).using(source)
            .on(target.GRAPH_NAME.eq(graph), target.SOURCE_NAME.eq(file),
                target.SOURCE_LINE.eq(line), target.SOURCE_COLUMN.eq(column), target.CODE.eq(code),
                target.STAGE.eq(stage))
            .whenMatchedThenUpdate()
            .set(target.DETAIL, detail)
            .set(target.TOUCHED_AT, val(readAt, target.TOUCHED_AT))
            .whenNotMatchedThenInsert(target.GRAPH_NAME, target.SOURCE_NAME, target.SOURCE_LINE,
                target.SOURCE_COLUMN, target.CODE, target.STAGE, target.DETAIL, target.TOUCHED_AT)
            .values(graph, file, line, column, code, stage, detail, val(readAt, target.TOUCHED_AT))
            .execute();
    }

    /**
     * Deletes the graph's defects {@code gatherer}'s stages raised that the reading at {@code readAt}
     * did not mark, each stage's by the stage the row names. Another gatherer's rows are not touched,
     * so each stage sweeps only what it raised; a detail relation's rows under a swept defect go with
     * it by their foreign key. One sweep covers every stage, each having marked its rows with the same
     * instant. A detail row the reading did not mark under a defect it did, a claim, member, key
     * column, table or path step a defect no longer names, is swept here first by its own mark, under
     * the stage that wrote it.
     */
    public static void sweep(DSLContext dsl, String graphName, LocalDateTime readAt, String gatherer) {
        var target = GRAPHITRON_ENTRY_DEFECT;
        var owned = select(META_STAGE.STAGE_NAME).from(META_STAGE)
            .where(META_STAGE.GATHERER_NAME.eq(gatherer));
        var claim = GRAPHITRON_ENTRY_DEFECT_CLAIM;
        dsl.deleteFrom(claim)
            .where(claim.GRAPH_NAME.eq(graphName))
            .and(claim.TOUCHED_AT.ne(readAt))
            .and(claim.STAGE.in(owned))
            .execute();
        var member = GRAPHITRON_ENTRY_DEFECT_MEMBER;
        dsl.deleteFrom(member)
            .where(member.GRAPH_NAME.eq(graphName))
            .and(member.TOUCHED_AT.ne(readAt))
            .and(member.STAGE.in(owned))
            .execute();
        var keyColumn = GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
        dsl.deleteFrom(keyColumn)
            .where(keyColumn.GRAPH_NAME.eq(graphName))
            .and(keyColumn.TOUCHED_AT.ne(readAt))
            .and(keyColumn.STAGE.in(owned))
            .execute();
        var table = GRAPHITRON_ENTRY_DEFECT_TABLE;
        dsl.deleteFrom(table)
            .where(table.GRAPH_NAME.eq(graphName))
            .and(table.TOUCHED_AT.ne(readAt))
            .and(table.STAGE.in(owned))
            .execute();
        var column = GRAPHITRON_ENTRY_DEFECT_COLUMN;
        dsl.deleteFrom(column)
            .where(column.GRAPH_NAME.eq(graphName))
            .and(column.TOUCHED_AT.ne(readAt))
            .and(column.STAGE.in(owned))
            .execute();
        var step = GRAPHITRON_ENTRY_DEFECT_PATH_STEP;
        dsl.deleteFrom(step)
            .where(step.GRAPH_NAME.eq(graphName))
            .and(step.TOUCHED_AT.ne(readAt))
            .and(step.STAGE.in(owned))
            .execute();
        dsl.deleteFrom(target)
            .where(target.GRAPH_NAME.eq(graphName))
            .and(target.TOUCHED_AT.ne(readAt))
            .and(target.STAGE.in(owned))
            .execute();
    }

    private static <T> Field<T> column(Table<?> t, String column, Class<T> type) {
        return field(name(t.getName(), column), type);
    }
}
