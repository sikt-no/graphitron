package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;

/**
 * The writer of {@code graphitron_entry_defect} from a stage's rule files: the defects that stage's
 * facts break, at the positions they were written, as the stage's last statement, each row keyed by
 * the stage that raised it.
 *
 * <p>Nobody owns a code: a rule is raised by the first stage holding its facts, and two stages may
 * raise one code, each its own rows. The defects of one stage are a subtype of the relation, the
 * {@code stage} column identifying it. Each raising stage has its own rule files in its folder, whose
 * rows name the stage, given in a {@link Rule} beside the stage that runs it; the writer stages every
 * file of the stage, one statement each, prunes the stage's rows the stage table lacks and merges it,
 * a pruned defect's details going with it by cascade. A stage raising defects adds its files and a
 * {@link Rule}, and calls {@link #derive} once with all of them as its last statement, touching no
 * other stage's rows. What this class adds is who evaluates a rule and when.
 *
 * <p>An entry defect is the subtype of {@code graphitron_defect} at a written position, so the stage
 * writes the supertype in the same staged merge, through {@link DefectSupertype}.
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
 * stops, and stages the walk's own defects once its last depth is walked.
 * Computing them again per read is a second evaluation of a rule the capture has already run, which
 * is the shape this whole arc exists to remove rather than a cost to be weighed. The same holds
 * inside the rules: the chain arms read the stored walk rather than walking, because a walk named
 * from a correlated subquery is walked once per chain it drives.
 */
public final class EntryDefects {

    private EntryDefects() {}

    /**
     * One stage's rule: the {@code meta_stage} row that raises what it emits and runs its writer, and
     * a file in {@code gatherer}'s folder for that stage, {@code rule}, whose select list names
     * {@link #DEFECT_COLUMNS} in that order, its stage column naming the stage.
     */
    public record Rule(String stage, String gatherer, String rule) {

        /** A rule that is a file in {@code gatherer}'s folder for {@code stage}. */
        static Rule file(String gatherer, String stage, String rule) {
            return new Rule(stage, gatherer, rule);
        }
    }

    /**
     * One stage's parts rule: a file in {@code gatherer}'s folder for {@code stage}, {@code rule},
     * naming the entries of argMapping strings the stage refuses, one row per entry and code, its
     * columns the string's position, the entry's, the code, the stage and why the entry is refused.
     * The stage raises the string's defect once per code from these rows, and each row's detail is a
     * part of that defect's, at the entry's position.
     */
    public record Parts(String stage, String gatherer, String rule) {}

    /** argmapping-pairs' parts: the session, context and scope sigils. */
    public static final Parts ARGMAPPING_PAIR_PARTS =
        new Parts("argmapping-pairs", "graphitron", "graphitron_argmapping_pair_entry_defect_pair_rule");

    /** call-context-keys' parts: a {@code $context} pair writing a key written elsewhere too. */
    public static final Parts CALL_CONTEXT_KEY_PARTS =
        new Parts("call-context-keys", "graphitron", "graphitron_call_context_key_entry_defect_pair_rule");

    /** argmapping-landings' parts: a path that lands nowhere. */
    public static final Parts ARGMAPPING_LANDING_PARTS =
        new Parts("argmapping-landings", "graphitron", "graphitron_argmapping_landing_entry_defect_pair_rule");

    /**
     * occurrence-bindings' parts: a {@code $parentKeys} pair no batch fills, or fills in no key shape,
     * and a {@code @construct} entry landing nowhere in its parent, the construct entries' slice of the
     * refusal {@link #ARGMAPPING_LANDING_PARTS} makes of an argument path; then the slots a
     * {@code @pivot} has no token for, gives one token twice, or gives one its column cannot hold.
     */
    public static final Parts OCCURRENCE_BINDING_PARTS = new Parts("occurrence-bindings", "graphitron",
        "graphitron_occurrence_binding_entry_defect_pair_rule");

    /**
     * The type-backings stage's parts: a type its populations back with more than one class, a part
     * per class, and the table first where one binds the type. Its defects are raised from these rows
     * alone, by no rule beside them.
     */
    public static final Parts TYPE_BACKING_PARTS =
        new Parts("type-backings", "graphitron", "graphitron_type_backing_entry_defect_part_rule");

    /**
     * The node-key-columns stage's parts: a node pinning a key other than the one its table's class
     * publishes under the same type id, a part per column of each list. Its defects are raised from
     * these rows alone.
     */
    public static final Parts NODE_KEY_COLUMN_PARTS =
        new Parts("node-key-columns", "graphitron", "graphitron_node_key_column_entry_defect_part_rule");

    /**
     * The binding-claims stage's parts: a polymorphic {@code @nodeId}'s members that are no node, a part
     * per member. Its member defect is raised from these rows alone.
     */
    public static final Parts BINDING_CLAIM_MEMBER_PARTS =
        new Parts("binding-claims", "graphitron", "graphitron_binding_claim_member_entry_defect_part_rule");

    /**
     * The occurrence-builds stage's parts: a polymorphic {@code @nodeId} no member lands on, the table
     * its field reads, and a member joined to that table by several keys, a part per member and key.
     */
    public static final Parts BUILD_MEMBER_PARTS =
        new Parts("occurrence-builds", "graphitron", "graphitron_occurrence_build_member_entry_defect_part_rule");

    /**
     * The table-types stage's parts: a union or interface whose members share a table nothing tells
     * apart, a part per member on a shared table.
     */
    public static final Parts TABLE_TYPE_PARTS =
        new Parts("table-types", "graphitron", "graphitron_table_type_entry_defect_part_rule");

    /** The path-elements stage's parts: a participant's candidate joins to its base, where several are. */
    public static final Parts PATH_ELEMENT_PARTS =
        new Parts("path-elements", "graphitron", "graphitron_participant_join_entry_defect_part_rule");

    /** The outbox stage's parts: a source found that cannot fill a payload key. */
    public static final Parts OUTBOX_PARTS =
        new Parts("outbox", "graphitron", "graphitron_outbox_entry_defect_pair_rule");

    /** The relation's key: the position, the code and the stage raising it. */
    static final List<Field<?>> KEY = List.of(GRAPHITRON_ENTRY_DEFECT.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT.CODE, GRAPHITRON_ENTRY_DEFECT.STAGE);

    /**
     * The stage table's key: the relation's, and the place and kind it generates, so the staged rows carry the
     * place the supertype's rows are derived from, spelled by the relation's own expression.
     */
    static final List<Field<?>> STAGE_KEY = List.of(GRAPHITRON_ENTRY_DEFECT.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT.CODE, GRAPHITRON_ENTRY_DEFECT.STAGE,
        GRAPHITRON_ENTRY_DEFECT.PLACE, GRAPHITRON_ENTRY_DEFECT.KIND);

    /** The columns a rule's select list names, in order: the relation's, and the supertype's detail. */
    static final List<Field<?>> DEFECT_COLUMNS = List.of(GRAPHITRON_ENTRY_DEFECT.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT.CODE, DefectSupertype.DETAIL,
        GRAPHITRON_ENTRY_DEFECT.STAGE);

    /** The relation's own columns, which the subtype is merged on and the detail is not among. */
    static final List<Field<?>> OWN_COLUMNS = List.of(GRAPHITRON_ENTRY_DEFECT.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT.CODE, GRAPHITRON_ENTRY_DEFECT.STAGE);

    /** The outbox stage's rule. */
    public static final Rule OUTBOX = Rule.file("graphitron", "outbox", "graphitron_outbox_entry_defect_rule");

    /** The outbox stage's defects of begin messages, a file of their own beside {@link #OUTBOX}. */
    public static final Rule OUTBOX_BEGIN =
        Rule.file("graphitron", "outbox", "graphitron_outbox_begin_entry_defect_rule");

    /**
     * The call defects' rule, {@link OccurrenceProducers}: a root routine's parameter nothing fills, and
     * a re-read of what a delete removed. The stage raises its @service and facet families from rules
     * of their own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule PRODUCERS =
        Rule.file("graphitron", "occurrence-producers", "graphitron_occurrence_producer_entry_defect_rule");

    /** The @service shapes graphitron does not generate or a Java method cannot declare. */
    public static final Rule SERVICE_SHAPES =
        Rule.file("graphitron", "occurrence-producers", "graphitron_occurrence_service_shape_entry_defect_rule");

    /** What a @service's source parameter collects and the records it answers are keyed by. */
    public static final Rule SERVICE_SOURCES =
        Rule.file("graphitron", "occurrence-producers", "graphitron_occurrence_service_source_entry_defect_rule");

    /** A @service's answer that does not match its field. */
    public static final Rule SERVICE_RETURNS =
        Rule.file("graphitron", "occurrence-producers", "graphitron_occurrence_service_return_entry_defect_rule");

    /**
     * The facets of a connection its producers disagree on, a @routine's root connection's @reference
     * facet, and an @asFacet field surfacing nowhere or not yet.
     */
    public static final Rule FACETS =
        Rule.file("graphitron", "occurrence-producers", "graphitron_occurrence_facet_entry_defect_rule");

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

    /** The columns a {@code @pivot} names that its table lacks, or whose type its slots cannot answer or be picked by. */
    public static final Rule PIVOT_COLUMNS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_pivot_column_entry_defect_rule");

    /** The getter a field with arguments is read by that takes what nothing fills, or fits it. */
    public static final Rule GETTERS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_getter_entry_defect_rule");

    /** A field with arguments whose object's class offers no getter it could be read by, or several. */
    public static final Rule GETTER_MEMBERS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_getter_member_entry_defect_rule");

    /** What a field reads where it is bound that graphitron does not read yet. */
    public static final Rule FIELD_READS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_field_read_entry_defect_rule");

    /**
     * A {@code @construct} whose field {@code graphitron_construct_parent} states no parent for, which
     * graphitron does not generate yet.
     */
    public static final Rule CONSTRUCTS =
        Rule.file("graphitron", "occurrence-values", "graphitron_occurrence_construct_entry_defect_rule");

    /**
     * A foreign {@code @nodeId} an occurrence of which reads no table row, and one under a nesting
     * occurrence, which graphitron does not generate yet.
     */
    public static final Rule FOREIGN_NODE_IDS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_foreign_node_id_entry_defect_rule");

    /** A child producer taking keys off its parent's value whose key table has no key. */
    public static final Rule SOURCE_KEYS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_source_key_entry_defect_rule");

    /** An id a write hands that is not the written row's own: over a path, or of another table's node. */
    public static final Rule HANDED_IDS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_handed_id_entry_defect_rule");

    /** A {@code @node(keyColumns:)} entry of a node over a table that resolves to no one column, judged once the entries are stated. */
    public static final Rule NODE_KEY_COLUMNS_UNRESOLVED =
        Rule.file("graphitron", "node-key-columns", "graphitron_node_key_column_unresolved_entry_defect_rule");

    /** A node a {@code @construct} builds whose {@code @node} names no key slot, judged once its key slots are stated. */
    public static final Rule NODE_CONSTRUCTED_KEYS =
        Rule.file("graphitron", "node-key-columns", "graphitron_node_constructed_key_missing_entry_defect_rule");

    /** A constructed node's key slot no construct fills, judged once the record's components are stated. */
    public static final Rule NODE_KEY_SLOTS =
        Rule.file("graphitron", "occurrence-values", "graphitron_node_key_slot_entry_defect_rule");

    /** A field read by a member or a getter of its parent's object that delivers what the field cannot hold. */
    public static final Rule HELD_VALUES =
        Rule.file("graphitron", "occurrence-values", "graphitron_occurrence_held_value_entry_defect_rule");

    /** A value read off a handed record that no read of the record alone answers. */
    public static final Rule HELD_READS =
        Rule.file("graphitron", "occurrence-values", "graphitron_occurrence_held_read_entry_defect_rule");

    /** The occurrence-values stage's rule: a nesting type's slot its fills give values of more than one type. */
    public static final Rule NESTING_SLOTS =
        Rule.file("graphitron", "occurrence-values", "graphitron_occurrence_nesting_slot_entry_defect_rule");

    /** A row input's @condition its needs reach by different steps, which the read cannot choose between. */
    public static final Rule FILTER_CONDITIONS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_filter_condition_entry_defect_rule");

    /** The written orderings' and lookup keys' defects, judged by the field targets. */
    public static final Rule FIELD_TARGETS =
        Rule.file("graphitron", "field-targets", "graphitron_field_target_entry_defect_rule");

    /** The lookup key defects' rule, {@link OccurrenceLookupKeys}. */
    public static final Rule LOOKUP_KEYS =
        Rule.file("graphitron", "occurrence-lookup-keys", "graphitron_occurrence_lookup_key_entry_defect_rule");

    /** A field of a {@code @lookupKey} argument's input object the lookup reads no key from. */
    public static final Rule LOOKUP_KEY_FIELDS =
        Rule.file("graphitron", "occurrence-lookup-keys", "graphitron_occurrence_lookup_key_field_entry_defect_rule");

    /** A lookup below the root answering one value in a query of its own, with no {@code @splitQuery}. */
    public static final Rule SINGLE_LOOKUPS =
        Rule.file("graphitron", "occurrence-lookup-keys", "graphitron_occurrence_lookup_single_entry_defect_rule");

    /**
     * The identifying write defects' rule, {@link OccurrenceLookupKeys}: a delete or an update whose input
     * covers no key, a delete whose key matching no row has no reading, and what its input or the ids it
     * hands cannot be.
     */
    public static final Rule IDENTIFYING_WRITES =
        Rule.file("graphitron", "occurrence-lookup-keys", "graphitron_occurrence_identifying_write_entry_defect_rule");

    /**
     * What an update's input names its row by and sets, raised by {@link OccurrenceLookupKeys} beside
     * {@link #IDENTIFYING_WRITES} rather than as arms of it: a filter where a key is needed, no column
     * set, or a key column only an optional input names.
     */
    public static final Rule IDENTIFYING_WRITE_SETS =
        Rule.file("graphitron", "occurrence-lookup-keys", "graphitron_occurrence_identifying_write_set_entry_defect_rule");

    /**
     * The ordering defects' rule, {@link OccurrenceOrderings}. The stage raises its read order family
     * from a rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule ORDERINGS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_order_entry_defect_rule");

    /**
     * A default an ordering writes beside the list's own, on an order input's sort field or on an
     * {@code @orderBy} argument beside {@code @defaultOrder}, raised by {@link OccurrenceOrderings}
     * beside {@link #ORDERINGS} rather than as arms of it.
     */
    public static final Rule ORDER_DEFAULTS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_order_default_entry_defect_rule");

    /** An order written on a list whose rows come in the order a {@code @service} handed them back. */
    public static final Rule HANDED_ORDERS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_handed_order_entry_defect_rule");

    /** Which rows a read hands back, and in what order, where nothing written decides it. */
    public static final Rule READ_ORDERS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_read_order_entry_defect_rule");

    /**
     * What a sort key's path cannot state, raised by {@link OccurrenceOrderings} beside
     * {@link #ORDERINGS} rather than as arms of it, as {@link #ROUTINE_WRITES} is beside its stage's rule.
     */
    public static final Rule SORT_KEY_PATHS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_sort_key_path_entry_defect_rule");

    /**
     * What the default order written on a plural routine write cannot state, raised by
     * {@link OccurrenceOrderings} beside {@link #ORDERINGS}, read off the write's own keys rather than
     * the orders a read is read in.
     */
    public static final Rule WRITE_ORDERS =
        Rule.file("graphitron", "occurrence-orderings", "graphitron_occurrence_write_order_entry_defect_rule");

    /**
     * The node id slot defects' rule, {@link OccurrenceBuilds}: where a decoded id meets the parameter
     * or member taking it. The stage raises its member fill, parameter build and node id landing
     * families from rules of their own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule BUILDS =
        Rule.file("graphitron", "occurrence-builds", "graphitron_occurrence_build_entry_defect_rule");

    /** How an input object's fields fill the members of the class a call builds. */
    public static final Rule MEMBER_FILLS =
        Rule.file("graphitron", "occurrence-builds", "graphitron_occurrence_member_fill_entry_defect_rule");

    /** What a call's parameter takes an input object as. */
    public static final Rule PARAMETER_BUILDS =
        Rule.file("graphitron", "occurrence-builds", "graphitron_occurrence_parameter_build_entry_defect_rule");

    /** Where a node id lands on a table. */
    public static final Rule NODE_ID_LANDINGS =
        Rule.file("graphitron", "occurrence-builds", "graphitron_occurrence_node_id_landing_entry_defect_rule");

    /** Where an id of a node a {@code @construct} builds is taken in by no developer code. */
    public static final Rule NODE_ID_CONSTRUCTED =
        Rule.file("graphitron", "occurrence-builds", "graphitron_occurrence_node_id_constructed_entry_defect_rule");

    /** The participant defects' rule, {@link OccurrenceParticipants}. */
    public static final Rule PARTICIPANTS =
        Rule.file("graphitron", "occurrence-participants", "graphitron_occurrence_participant_entry_defect_rule");

    /**
     * The route defects' rule, {@link OccurrenceRoutes}, and a generated scalar nothing decodes, read
     * after the {@link #TENANTS} defects it stands aside for.
     */
    public static final Rule ROUTES =
        Rule.file("graphitron", "occurrence-routes", "graphitron_occurrence_route_entry_defect_rule");

    /**
     * A child read in a query of its own over a global table by way of a tenant's rows, which its
     * connection, keyed without a tenant, does not reach.
     */
    public static final Rule CHILD_SCOPES =
        Rule.file("graphitron", "occurrence-routes", "graphitron_occurrence_child_scope_entry_defect_rule");

    /** The refusal of a voucher-guarded connection the store does not load, {@link OccurrenceReadAdmissions}. */
    public static final Rule READ_ADMISSIONS =
        Rule.file("graphitron", "occurrence-read-admissions", "graphitron_occurrence_read_admission_entry_defect_rule");

    /**
     * The tenant binding defects' rule, {@link OccurrenceTenants}. The stage raises its argument
     * read, filter column and generated scalar families from rules of their own beside it, so no rule
     * nests a union deeper than seven.
     */
    public static final Rule TENANTS =
        Rule.file("graphitron", "occurrence-tenants", "graphitron_occurrence_tenant_entry_defect_rule");

    /**
     * An update of a tenant's table setting the tenant column it does not name its row by; one naming
     * its row by no required value of the column is {@link #ROUTES}' unrouted write.
     */
    public static final Rule WRITE_TENANTS =
        Rule.file("graphitron", "occurrence-tenants", "graphitron_occurrence_write_tenant_entry_defect_rule");

    /** An argument or input field nothing reads. */
    public static final Rule ARGUMENT_READS =
        Rule.file("graphitron", "occurrence-tenants", "graphitron_occurrence_argument_read_entry_defect_rule");

    /** A filter's argument or input field that names no column. */
    public static final Rule FILTER_COLUMNS =
        Rule.file("graphitron", "occurrence-tenants", "graphitron_occurrence_filter_column_entry_defect_rule");

    /** Where a generated scalar's value cannot be bound. */
    public static final Rule GENERATED_SCALARS =
        Rule.file("graphitron", "occurrence-tenants", "graphitron_occurrence_generated_scalar_entry_defect_rule");

    /**
     * The keys and lift defects' rule, {@link OccurrenceDepthDefects}. The stage raises its other
     * families from rules of their own beside it, {@link #RESULT_SHAPES}, {@link #ROUTINE_RETURNS}, {@link #COLUMNS},
     * {@link #NEEDS}, {@link #FILTERS}, {@link #ROUTINE_WRITES}, {@link #ROUTINE_READ_PAYLOADS}, {@link #DML_WRITES}, {@link #SPLIT_QUERIES}, {@link #PIVOT_PARENTS}, {@link #MEMBER_PATHS}, {@link #CHILD_ROUTINES}, {@link #CHILD_ROUTINE_CALLS}, {@link #CONNECTIONS}, {@link #HANDED_PARTICIPANTS}, {@link #PARTICIPANT_ROUTES}, {@link #FACET_CARRIERS} and {@link #FACET_REFERENCES}: H2 keeps a parsed copy of a union
     * at every level of its nesting, so no rule nests one deeper than seven.
     */
    public static final Rule DEPTHS = Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_depth_entry_defect_rule");

    /** The shapes a producer's result cannot take where its field puts it. */
    public static final Rule RESULT_SHAPES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_result_shape_entry_defect_rule");

    /** A field calling a {@code @routine} whose return its result rows cannot bind. */
    public static final Rule ROUTINE_RETURNS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_routine_return_entry_defect_rule");

    /** A nesting type reached again inside itself, whose read would have no last level. */
    public static final Rule NESTINGS =
        Rule.file("graphitron", "occurrence-bindings", "graphitron_occurrence_nesting_entry_defect_rule");

    /** The column or member a field reads or writes, naming none or several. */
    public static final Rule COLUMNS = Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_column_entry_defect_rule");

    /** The routes a need for a table takes. */
    public static final Rule NEEDS = Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_need_entry_defect_rule");

    /** What a filter term or a list's condition cannot compare. */
    public static final Rule FILTERS = Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_filter_entry_defect_rule");

    /** The routine writes refused or not generated yet. */
    public static final Rule ROUTINE_WRITES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_routine_write_entry_defect_rule");

    /** The {@code @mutation} writes read against the statement the store states for each. */
    public static final Rule DML_WRITES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_dml_write_entry_defect_rule");

    /** The routine reads on the query root returning a payload that are refused or not generated yet. */
    public static final Rule ROUTINE_READ_PAYLOADS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_routine_read_entry_defect_rule");

    /** A {@code @pivot} whose parent is no row a statement of graphitron's reads. */
    public static final Rule PIVOT_PARENTS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_pivot_entry_defect_rule");

    /** A condition on the path of a field reading records a member of its parent's object hands over. */
    public static final Rule MEMBER_PATHS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_member_path_entry_defect_rule");

    /** A child field's {@code @routine} filtered inside its parent's query, or filled along a path no call reads. */
    public static final Rule CHILD_ROUTINES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_child_routine_entry_defect_rule");

    /** What the call of a child field's {@code @routine} is given that it does not take, or cannot be made with yet. */
    public static final Rule CHILD_ROUTINE_CALLS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_child_routine_call_entry_defect_rule");

    /** A connection off a handed record, and a connection's own types read as rows. */
    public static final Rule CONNECTIONS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_connection_entry_defect_rule");

    /** A union or interface off a handed record with a member on the record's own table. */
    public static final Rule HANDED_PARTICIPANTS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_handed_participant_entry_defect_rule");

    /**
     * A union or interface over participants on tables of their own whose path to a participant starts
     * in a way no load reads yet: off a key the parent holds, in a list or a connection, or with a
     * condition beside the first element's key.
     */
    public static final Rule PARTICIPANT_ROUTES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_participant_route_entry_defect_rule");

    /** A {@code @splitQuery} that changes nothing, the field's rows being fetched on their own anyway. */
    public static final Rule SPLIT_QUERIES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_split_query_entry_defect_rule");

    /**
     * The faceted connections graphitron does not generate facets for, a routine-read one or one whose
     * element is not one table's.
     */
    public static final Rule FACET_CARRIERS =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_facet_carrier_entry_defect_rule");

    /** The {@code @reference} facets a connection graphitron generates facets for cannot count. */
    public static final Rule FACET_REFERENCES =
        Rule.file("graphitron", "occurrence-depth-defects",
            "graphitron_occurrence_facet_reference_entry_defect_rule");

    /**
     * The entity key stage's rule, {@link EntityKeyAlternatives}. The stage raises its @accept family
     * from a rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule ENTITY_KEYS =
        Rule.file("graphitron", "entity-key-alternatives", "graphitron_entity_key_entry_defect_rule");

    /** An @accept's key: the type has an authored key this subgraph resolves it by. */
    public static final Rule ENTITY_KEY_ACCEPTS =
        Rule.file("graphitron", "entity-key-alternatives", "graphitron_entity_key_accept_entry_defect_rule");

    /** What an @accept vouches for: a field reading no column, values of another shape, a connection not generated. */
    public static final Rule ENTITY_KEY_VOUCHED_FOR =
        Rule.file("graphitron", "entity-key-alternatives", "graphitron_entity_key_vouched_for_entry_defect_rule");

    /** The minted-keys stage's rule, {@link MintedKeys}. */
    public static final Rule MINTED_KEYS = Rule.file("graphitron", "minted-keys", "graphitron_minted_key_entry_defect_rule");

    /**
     * The code-references stage's rule: a reference resolving to no one method or to one its directive
     * cannot call, a {@code @condition}'s overloads disagreeing, and a service holder nothing builds.
     */
    public static final Rule CODE_REFERENCES =
        Rule.file("graphitron", "code-references", "graphitron_code_reference_entry_defect_rule");

    /**
     * The voucher stage's rule, {@link Vouchers}. The stage raises its voucher field family from a
     * rule of its own beside it, so no rule nests a union deeper than seven.
     */
    public static final Rule VOUCHERS = Rule.file("graphitron", "vouchers", "graphitron_voucher_entry_defect_rule");

    /** The fields a voucher vouches for or carries. */
    public static final Rule VOUCHER_FIELDS =
        Rule.file("graphitron", "vouchers", "graphitron_voucher_field_entry_defect_rule");

    /** Where {@code @requiresVoucher} is written: the guard's refusals, read off the guard and the reach. */
    public static final Rule VOUCHER_GUARDS =
        Rule.file("graphitron", "vouchers", "graphitron_voucher_guard_entry_defect_rule");

    /**
     * The argMapping pairs stage's rule: a {@code $tenant} where nothing reads it, and the session,
     * context and scope sigils.
     */
    public static final Rule ARGMAPPING_PAIRS =
        Rule.file("graphitron", "argmapping-pairs", "graphitron_argmapping_pair_entry_defect_rule");

    /** The call-context-keys stage's rule: a parameter given a context key twice. */
    public static final Rule CALL_CONTEXT_KEYS =
        Rule.file("graphitron", "call-context-keys", "graphitron_call_context_key_entry_defect_rule");

    /**
     * The anchor stage's rule, {@link no.sikt.graphitron.model.capture.document.GraphitronAnchor}: what the
     * documents and the gatherers ahead of this one decide alone. The stage raises its root field, mutation and
     * discriminator families from rules of their own beside it, so no rule nests a union deeper than
     * seven.
     */
    public static final Rule ANCHOR = Rule.file("graphitron", "anchor", "graphitron_anchor_entry_defect_rule");

    /** What a root field's directives state that it cannot be. */
    public static final Rule ROOT_FIELDS =
        Rule.file("graphitron", "anchor", "graphitron_root_field_entry_defect_rule");

    /** What a {@code @mutation} application states that a write cannot be. */
    public static final Rule MUTATIONS =
        Rule.file("graphitron", "anchor", "graphitron_mutation_entry_defect_rule");

    /** A scalar nothing gives a Java type. */
    public static final Rule SCALARS = Rule.file("graphitron", "anchor", "graphitron_scalar_entry_defect_rule");

    /** What an {@code @error} type declares that no error fills, and a handler that its kind does not take. */
    public static final Rule ERROR_TYPES =
        Rule.file("graphitron", "anchor", "graphitron_error_type_entry_defect_rule");

    /** A @discriminator no container reads or two members share. */
    public static final Rule DISCRIMINATORS =
        Rule.file("graphitron", "anchor", "graphitron_discriminator_entry_defect_rule");

    /** The macro-expansion stage's rule, judging the expanded schema's fields, connections and carriers. */
    public static final Rule MACRO_EXPANSION =
        Rule.file("graphitron", "macro-expansion", "graphitron_macro_expansion_entry_defect_rule");

    /** An {@code @asFacet} that counts nothing, a facet name used twice, and a declared count of another type. */
    public static final Rule FACET_SHAPES =
        Rule.file("graphitron", "macro-expansion", "graphitron_facet_entry_defect_rule");

    /** A node whose key holds an array. */
    public static final Rule NODE_KEY_COLUMN_ARRAYS =
        Rule.file("graphitron", "node-key-columns", "graphitron_node_key_column_array_entry_defect_rule");

    /** The assert-types stage's rule, {@link AssertTypes}: what an {@code @assertType} names that is not there. */
    public static final Rule ASSERT_TYPES =
        Rule.file("graphitron", "assert-types", "graphitron_assert_type_entry_defect_rule");

    /** The table-types stage's rule, {@link TableTypes}: what a binding's table answers about it. */
    public static final Rule TABLE_TYPES = Rule.file("graphitron", "table-types", "graphitron_table_type_entry_defect_rule");

    /** The nodes-served-by-id stage's rule, {@link NodesServedById}: a node whose own id reads a column. */
    public static final Rule NODES_SERVED_BY_ID =
        Rule.file("graphitron", "nodes-served-by-id", "graphitron_node_served_by_id_entry_defect_rule");

    /** The nodes stage's rule, {@link Nodes}. */
    public static final Rule NODES = Rule.file("graphitron", "nodes", "graphitron_node_entry_defect_rule");

    /** The directive-applications stage's rule, judging the applications across the expanded schema. */
    public static final Rule DIRECTIVE_APPLICATIONS =
        Rule.file("graphitron", "directive-applications", "graphitron_directive_application_entry_defect_rule");

    /**
     * The federation-applications stage's rule, judging the voucher transport it has just written
     * against the markers.
     */
    public static final Rule FEDERATION_APPLICATIONS = Rule.file("graphitron", "federation-applications",
        "graphitron_federation_applications_entry_defect_rule");

    /** The federation-vocabulary stage's rule, judging the composed schema's type names. */
    public static final Rule FEDERATION_VOCABULARY =
        Rule.file("graphitron", "federation-vocabulary", "graphitron_federation_vocabulary_entry_defect_rule");

    /** The legacy key shapes stage's rule, {@link NodeLegacyKeyShapes}: the verdicts it wrote, placed. */
    public static final Rule NODE_LEGACY_KEY_SHAPES =
        Rule.file("graphitron", "node-legacy-key-shapes", "graphitron_node_legacy_key_shape_entry_defect_rule");

    /** The binding-claims stage's rule, {@link BindingClaims}: a {@code @nodeId} or a node's own id. */
    public static final Rule BINDING_CLAIMS =
        Rule.file("graphitron", "binding-claims", "graphitron_binding_claim_entry_defect_rule");

    /** The binding-claims stage's rule for a {@code @nodeId(typeId:, keyColumns:)}, another subgraph's node id. */
    public static final Rule BINDING_CLAIM_FOREIGNS =
        Rule.file("graphitron", "binding-claims", "graphitron_binding_claim_foreign_entry_defect_rule");

    /** The binding-claims stage's rule for a {@code @construct}, judged at the definition it is written on. */
    public static final Rule BINDING_CLAIM_CONSTRUCTS =
        Rule.file("graphitron", "binding-claims", "graphitron_binding_claim_construct_entry_defect_rule");

    /**
     * The path-elements stage's rule, {@link PathElements}: a discriminated participant's join to its
     * base, unresolved, ambiguous or declared other than as an identity join.
     */
    public static final Rule PATH_ELEMENTS =
        Rule.file("graphitron", "path-elements", "graphitron_participant_join_entry_defect_rule");

    /** The spelled-tables stage's rule, {@link SpelledTables}: a written table name's resolution. */
    public static final Rule SPELLED_TABLES =
        Rule.file("graphitron", "spelled-tables", "graphitron_spelled_table_entry_defect_rule");

    /** The path-claims stage's rule, {@link PathClaims}: a path with no table to reach, and claim conflicts. */
    public static final Rule PATH_CLAIMS =
        Rule.file("graphitron", "path-claims", "graphitron_path_claim_entry_defect_rule");

    /** What a pivot's projection type and its slots say that no pivot can be. */
    public static final Rule PIVOT_PROJECTIONS =
        Rule.file("graphitron", "table-types", "graphitron_pivot_projection_entry_defect_rule");

    /** What a {@code @pivot}'s field says that no pivot can be, its place, type, path, arguments and condition among it. */
    public static final Rule PIVOTS =
        Rule.file("graphitron", "path-claims", "graphitron_pivot_entry_defect_rule");

    /**
     * The fetchers stage's rule, {@link Fetchers}: the fetchers' and results' defects. The stage raises
     * its write and outcome families from rules of their own beside it, so no rule nests a union
     * deeper than seven.
     */
    public static final Rule FETCHERS = Rule.file("graphitron", "fetchers", "graphitron_fetcher_entry_defect_rule");

    /** What a write and the fields reading what it hands back cannot do. */
    public static final Rule WRITES =
        Rule.file("graphitron", "fetchers", "graphitron_write_entry_defect_rule");

    /** What a write's arguments, return and payload state that the write cannot be. */
    public static final Rule WRITE_SHAPES =
        Rule.file("graphitron", "fetchers", "graphitron_write_shape_entry_defect_rule");

    /** A routine write's object result that re-reads no row, or re-reads one along a path of its own. */
    public static final Rule ROUTINE_WRITE_PAYLOADS =
        Rule.file("graphitron", "fetchers", "graphitron_routine_write_payload_entry_defect_rule");

    /** An outcome's errors fields and the checked exceptions no handler catches. */
    public static final Rule OUTCOMES =
        Rule.file("graphitron", "fetchers", "graphitron_outcome_entry_defect_rule");

    /**
     * Stages the graph's defects {@code rules} raise, every one a file of one stage, each its own
     * statement into the stage table, so H2 plans each alone; prunes that stage's rows the stage
     * table lacks, the stage being the slice, and merges it, so an unchanged defect is not written. A
     * detail writer the stage runs after this reads its defects whole; one it runs before this writes
     * the rows a rule of the stage raises its defects from.
     *
     * @throws IllegalArgumentException where {@code rules} name more than one stage, or none
     */
    public static void derive(DSLContext dsl, String graphName, Rule... rules) {
        if (rules.length == 0) {
            throw new IllegalArgumentException("a stage raising defects names its rules");
        }
        fill(dsl, graphName, rules[0].stage(), rules[0].gatherer(), rules);
        stage(dsl, graphName, rules[0].stage());
    }

    /**
     * {@link #derive(DSLContext, String, Rule...)} for a stage that also refuses entries of argMapping
     * strings: after its rules' defects, each string {@code parts} names is raised once per code, where
     * no rule of the stage raised it already, and each refused entry's reason is a part of that
     * defect's detail, at the entry's position. One finding per mistake: the string's defect is the
     * finding, and the entries it refuses are its detail.
     */
    public static void derive(DSLContext dsl, String graphName, Parts parts, Rule... rules) {
        String stage = parts.stage();
        fill(dsl, graphName, stage, parts.gatherer(), rules);
        var p = RuleText.table(dsl, parts.gatherer(), stage, parts.rule(), graphName).as("p");
        var staged = RuleText.staged(GRAPHITRON_ENTRY_DEFECT);
        var e = staged.as("e");
        var key = List.of("GRAPH_NAME", "SOURCE_NAME", "SOURCE_LINE", "SOURCE_COLUMN", "CODE", "STAGE");
        Condition same = DSL.and(key.stream()
            .map(k -> DSL.field(DSL.name("e", k)).eq(DSL.field(DSL.name("p", k)))).toList());
        dsl.insertInto(staged)
            .columns(key.stream().map(k -> DSL.field(DSL.name(k))).toList())
            .select(DSL.selectDistinct(key.stream().map(k -> DSL.field(DSL.name("p", k))).toList())
                .from(p)
                .whereNotExists(DSL.selectOne().from(e).where(same)))
            .execute();
        var partRows = DSL.selectDistinct(DSL.field(DSL.name("e", "GRAPH_NAME")),
                DSL.field(DSL.name("e", "PLACE")), DSL.field(DSL.name("e", "CODE")),
                DSL.field(DSL.name("e", "STAGE")), DSL.field(DSL.name("p", "POSITION")),
                DSL.field(DSL.name("p", "DETAIL")))
            .from(p)
            .join(e).on(same)
            .where(DSL.field(DSL.name("p", "DETAIL")).isNotNull(), DSL.field(DSL.name("e", "DETAIL")).isNull());
        DefectSupertype.stage(dsl, graphName, stage, DefectSupertype.Subtype.ENTRY, KEY, OWN_COLUMNS, partRows);
    }

    /** Stages the defects {@code rules} raise, every one {@code stage}'s, emptying the stage table first. */
    private static void fill(DSLContext dsl, String graphName, String stage, String gatherer, Rule... rules) {
        var names = new ArrayList<String>();
        var parameters = new ArrayList<Object[]>();
        for (var rule : rules) {
            if (!rule.stage().equals(stage) || !rule.gatherer().equals(gatherer)) {
                throw new IllegalArgumentException("one stage's defects are staged together: " + rule.rule()
                    + " is " + rule.stage() + "'s, not " + stage + "'s");
            }
            names.add(rule.rule());
            parameters.add(new Object[] {graphName});
        }
        RuleText.fill(dsl, GRAPHITRON_ENTRY_DEFECT, STAGE_KEY, DEFECT_COLUMNS, gatherer, stage, names, parameters);
    }

    /**
     * Writes {@code stage}'s defects in the graph from the filled stage table, keyed by
     * {@link #STAGE_KEY}, and the supertype's rows above them, pruning what the reading no longer
     * states: the tail of {@link #derive}, for a writer that fills the stage table itself.
     */
    static void stage(DSLContext dsl, String graphName, String stage) {
        DefectSupertype.stage(dsl, graphName, stage, DefectSupertype.Subtype.ENTRY, KEY, OWN_COLUMNS);
    }
}
