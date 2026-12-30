package no.sikt.graphitron.command;

/**
 * The key of the global command relation: one constant per global emit family, meaning a family
 * that commits a fixed-name unit set per run (the {@code GeneratedUnits} {@code singleton} /
 * {@code rootUnit} naming schemes) rather than one unit per schema type. Each kind appears at
 * most once in a produced plan; most appear exactly once, and the gated kind
 * {@link #ONE_OF_DIRECTIVE_SDL} is absent when its producer-side membership predicate excludes it.
 *
 * <p>Twenty kinds never appear in a plan: {@link #GRAPHITRON_CONTEXT}, {@link #TRANSACTION_PROVIDER},
 * {@link #CONSTRAINT_VIOLATIONS}, {@link #CLIENT_EXCEPTION}, {@link #ZERO_ROWS_MATCHED_EXCEPTION},
 * {@link #ERROR_ROUTER}, {@link #OUTCOME}, {@link #CONNECTIONS}, {@link #FACETS} and the voucher runtime's {@link #VOUCHER_CODEC},
 * {@link #VOUCHER_KEYS}, {@link #VOUCHER_REJECTED_EXCEPTION},
 * {@link #VOUCHER_FETCHERS} and {@link #VOUCHED_VALUE_LIMIT}, the key limits {@link #REPRESENTATION_LIMIT},
 * {@link #NODE_ID_LIMIT} and {@link #KEY_LIMITS}, {@link #GENERATED_SCALARS} and the node lookup's
 * {@link #QUERY_NODE_FETCHER}, are written by {@link no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter}, and
 * {@link #ENTITY_FETCHER_DISPATCH} beside them, keying
 * what was written by these constants so the compile graph's wiring for them stays one switch.
 *
 * <p>A pure key: where a unit of the kind lands is carried by the command's {@link UnitRef}s,
 * not here. The per-type-emitting families (types, conditions, fetchers, inputs, per-type schema
 * shapes) are a different relation, keyed {@code (typeName, unitKind)}, and deliberately not
 * represented here.
 */
public enum GlobalUnitKind {

    GRAPHITRON_VALUES,
    LIGHT_FETCHER,
    NODE_ID_ENCODER,
    COLUMN_VALUES,
    /** Present exactly when an entity key states an entity, read off the store. */
    ENTITY_FETCHER_DISPATCH,
    /**
     * The connection and edge classes every connection producer builds, rendered from the store;
     * present exactly when the graph has a connection type.
     */
    CONNECTIONS,
    CONNECTION_HELPER,
    /** The page info every connection hands its {@code pageInfo} field, one class shared by all. */
    PAGE_INFO,
    /**
     * The facets and facet value records every faceted connection hands out, rendered from the store;
     * present exactly when the graph has a facets type.
     */
    FACETS,
    /** Present exactly when the schema is federated and uses {@code @oneOf}. */
    ONE_OF_DIRECTIVE_SDL,
    SELECTION_OCCURRENCES,
    /** The nested-read alias namer and nesting-depth bound every correlated subquery calls. */
    TABLE_ALIASES,
    /** The schema's nesting coordinates and the result-key alias path walk over them. */
    NESTING_COORDINATES,
    ORDER_BY_RESULT,
    GRAPHITRON_CONTEXT,
    /** Commits the connection-runtime unit set; a session-state hook implementation joins it when configured. */
    CONNECTION_RUNTIME,
    TRANSACTION_PROVIDER,
    CONNECTION_INSTRUMENTATION,
    CONSTRAINT_VIOLATIONS,
    CLIENT_EXCEPTION,
    ZERO_ROWS_MATCHED_EXCEPTION,
    ERROR_ROUTER,
    OUTCOME,
    /** Written exactly when the graph issues or accepts: the voucher format's owner. */
    VOUCHER_CODEC,
    /** Written exactly when the graph issues or accepts: the keys vouchers are signed and verified with. */
    VOUCHER_KEYS,
    /** Written exactly when the graph issues or accepts: the rejection a failed voucher check throws. */
    VOUCHER_REJECTED_EXCEPTION,
    /** Written exactly when the graph issues: every voucher field's fetcher and its registration. */
    VOUCHER_FETCHERS,
    /**
     * Written exactly when the graph accepts: the consumer's cap on each vouched-for set,
     * which the connection runtime holds and its per-operation carrier asks.
     */
    VOUCHED_VALUE_LIMIT,
    /** Written exactly when the plan emits the entity dispatch: the consumer's limit on representations. */
    REPRESENTATION_LIMIT,
    /** Written exactly when the build has the node fetcher: the consumer's limit on ids given to {@code nodes}. */
    NODE_ID_LIMIT,
    /** Written exactly when the plan emits either lookup: the class both ask before they read a key. */
    KEY_LIMITS,
    /** Written exactly when the graph declares a generated scalar: each one's type and their registration. */
    GENERATED_SCALARS,
    ERROR_MAPPINGS,
    SCHEMA_CLASS,
    /** Written exactly when the store serves a node by its id. */
    QUERY_NODE_FETCHER,
    FACADE,
    DEV_EXECUTOR
}
