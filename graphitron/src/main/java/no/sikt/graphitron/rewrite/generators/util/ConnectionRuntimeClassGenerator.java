package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator;
import no.sikt.graphitron.emit.ConnectionKeyShape;
import no.sikt.graphitron.emit.FanOutLeases;
import no.sikt.graphitron.emit.SessionIdentityRows;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Emits the connection-lifecycle runtime substrate into the consumer's
 * {@code <outputPackage>.schema} package: the connection contract ({@code ConnectionSource},
 * {@code Lease}, {@code KeyNotPermitted}, the ready-made {@code ConnectionSources}), the
 * application-scoped {@code GraphitronRuntime} holding the dialect and jOOQ {@code Settings}, the
 * acquisition-scoped {@code PinnedConnection} that wraps one lease, and the per-operation
 * {@code OwnedConnections} carrier.
 *
 * <p>Emitted (not shipped as a graphitron artifact), following the {@code GraphitronContext}
 * precedent: the bodies depend only on the JDK, jOOQ, graphql-java and the consumer's own named
 * classes. The bodies must be valid Java 17 (verified by the {@code graphitron-sakila-example}
 * {@code <release>17</release>} compile).
 *
 * <h2>The contract</h2>
 * The consumer hands each request a {@code ConnectionSource} through
 * {@code Graphitron.newOwnedExecutionInput(source, ...)}; Graphitron owns the lifecycle. The carrier
 * calls {@code acquire(key)} when a field needs a {@link ConnectionKeyShape connection key}'s
 * connection and the request holds none for it, so it holds at most one lease per key at a time, and
 * releases every lease it got exactly once on every completion path (success, error, cancellation),
 * except that a lease whose connection another thread is still running on is released when that
 * thread is done.
 * A lease goes back when the operation ends, or, for a tenant a fan-out reads, as soon as that
 * tenant's statement returns where nothing selected below the fanned field reads on it afterwards; a
 * key needed again after its lease went back is asked for again. {@code KeyNotPermitted} refuses a key:
 * the field that asked answers with an error, and an entity or node lookup with {@code null}. Any
 * other throw becomes an {@code AcquisitionFailedException}, one arm of the sealed
 * {@code RequestRejectedException}: the carrier remembers the first rejection in its one slot (a failed
 * voucher check is the other arm), acquires nothing after it, and the
 * instrumentation throws it out of {@code GraphQL.execute} in place of the result. What the lease's connection carries (identity,
 * role, row-level security settings) is the source's business; the ready-made
 * {@code ConnectionSources.mounting} keeps the mount, unmount and PostgreSQL reset Graphitron used to
 * own.
 *
 * <h3>Graphitron asserts the connection's transaction mode</h3>
 * A leased connection must be in autocommit: each mutation field's transaction opens from it, and a
 * source that set its state inside an open transaction set it where the first rollback would revert
 * it. {@code PinnedConnection.acquire} refuses such a lease rather than roll it back. At release any
 * transaction the operation left open is rolled back before the lease's release, since JDBC commits
 * an open transaction when autocommit is turned on. A connection Graphitron must stop (a fan-out
 * worker past its deadline, a pin that completed after the operation released, a connection that
 * cannot be settled) is discarded by {@code ConnectionSources.discard} before its lease is released:
 * {@link java.sql.Connection#abort(java.util.concurrent.Executor)} ends its session, and the close
 * that follows tells the pool, so a release finding it closed has nothing to clean up. Where the abort
 * is refused, the connection is left open rather than closed, since a close could lend its live
 * session, identity and all, to the next borrower.
 *
 * <h2>Load-bearing invariant: one connection per key, one thread per connection</h2>
 * Pinning exactly one connection per distinct key within an operation is safe because generated
 * batch loaders execute SQL synchronously on the dispatch thread
 * ({@code RowsMethodCall.batchLoaderLambda} emits
 * {@code CompletableFuture.completedFuture(rows(keys, dfe))}). That invariant is pinned at its
 * emission site by {@code RowsMethodCallTest}'s synchronous-body assertion; a future "make loaders
 * async" change fails there rather than as a distant execution-tier flake. See that test's javadoc,
 * which links back here.
 *
 * <p>In multi-tenant builds the carrier's {@code scatter} helper is the one deliberate exception,
 * and it preserves both halves of the invariant for a revised reason: concurrency is confined to
 * scatter's bounded workers, each owning exactly one keyed connection single-threaded through the
 * carrier's one acquisition, while the dispatch thread is blocked inside the join for the scatter's
 * whole duration. A worker that minted its connection releases it as it finishes where nothing the
 * request selects reads on it afterwards (see {@link FanOutLeases}), and one that missed the deadline
 * has its connection marked, taken out of the map and aborted, so a later ask of the key mints its
 * own: the map holds at most one connection per key, and none a worker may still run on. Generated fetchers stay synchronous; the fanned fetcher calls {@code scatter} and
 * blocks, and concurrency never leaks into fetcher bodies.
 *
 * <h2>Session handles</h2>
 * Where {@code <sessionState>} names a handle class, {@code Lease} carries a typed {@code handle()},
 * which the carrier writes onto each key's {@code Configuration} for {@code $session}-bound
 * parameters to read.
 */
public final class ConnectionRuntimeClassGenerator {

    public static final String RUNTIME_CLASS_NAME = "GraphitronRuntime";
    public static final String PINNED_CONNECTION_CLASS_NAME = "PinnedConnection";
    /** The consumer-implemented source of a request's connections, one lease per connection key. */
    public static final String CONNECTION_SOURCE_CLASS_NAME = "ConnectionSource";
    /** What a {@code ConnectionSource} hands back: a connection, its session handle, and its release. */
    public static final String LEASE_CLASS_NAME = "Lease";
    /** The one refusal a {@code ConnectionSource} may throw: this request may not have that key's connection. */
    public static final String KEY_NOT_PERMITTED_CLASS_NAME = "KeyNotPermitted";
    /** The ready-made connection sources: over a pool per key, with a mount and an unmount. */
    public static final String CONNECTION_SOURCES_CLASS_NAME = "ConnectionSources";
    /**
     * The request-scoped rejection any other throwing {@code acquire} becomes: the carrier remembers
     * the first, and the instrumentation throws it out of {@code GraphQL.execute}.
     */
    public static final String ACQUISITION_FAILED_CLASS_NAME = "AcquisitionFailedException";
    /**
     * The sealed request rejection: a failed acquisition, and in a build with the voucher runtime a
     * failed voucher check. The carrier's one slot holds it.
     */
    public static final String REQUEST_REJECTED_CLASS_NAME = no.sikt.graphitron.emit.VoucherRuntime.REQUEST_REJECTED;

    /** The name the request's {@code ConnectionSource} travels under as a parameter and a field. */
    static final String SOURCE_SLOT = "source";
    /**
     * What a field running on the key its parent hands down is refused with where none was handed
     * down: a request-level error before any SQL.
     */
    static final String NO_HANDED_DOWN_KEY =
        "No connection key was handed down to this field; cannot choose the connection it runs on.";
    /** The per-operation carrier of the owned connections, one per connection key. */
    public static final String OWNED_CONNECTIONS_CLASS_NAME = "OwnedConnections";

    /** The carrier's nested scatter worker state. */
    static final String SLOT_CLASS_NAME = "Slot";
    /** The carrier's constant set of producers reading on a key handed down. */
    static final String FAN_OUT_READERS = "FAN_OUT_READERS";
    /** The carrier's constant set of producers minting a key of their own. */
    static final String FAN_OUT_MINTERS = "FAN_OUT_MINTERS";
    /**
     * The carrier's per-element tenant stamp, {@code <T> DataFetcherResult<T> handDown(T row, K
     * tenantKey)}, shared by the fan-out union and node and entity dispatch.
     */
    public static final String HAND_DOWN_METHOD = "handDown";
    /** The carrier's static naming a {@code Query.node} loader per (node type, connection key). */
    public static final String NODE_LOADER_NAME_METHOD = "nodeLoaderName";
    /**
     * The consumer-implemented callback that decides how a fetcher exception is logged, both one no
     * {@code @error} mapping claims and one a handler caught; held by the runtime and read by
     * {@code ErrorRouter.toConfiguredLog}.
     */
    public static final String FETCHER_ERROR_LOG_CLASS_NAME = "FetcherErrorLog";
    /**
     * The consumer-implemented callback that decides what the client reads for a fetcher
     * exception: the reference, a caught error's {@code message:} and the redacted top-level text;
     * held by the runtime beside {@link #FETCHER_ERROR_LOG_CLASS_NAME} and read by {@code ErrorRouter}.
     */
    public static final String FETCHER_ERROR_RESPONSE_CLASS_NAME = "FetcherErrorResponse";

    /**
     * What the default {@code FetcherErrorResponse.unmatchedMessage} puts in front on a field whose
     * {@code @service} owns its transactions ({@code transactionControl: SERVICE}): graphitron rolled
     * nothing back, so the client learns that what the service committed stands.
     */
    static final String SERVICE_FAILED_NOTICE =
        "The service failed; graphitron rolled nothing back, so what it committed stands. ";

    /**
     * The client's text for an error with nothing more specific to say: the {@code message:} of a
     * caught exception whose {@code getMessage()} is {@code null} and whose handler has no
     * {@code description:}, and the opening of the default {@code unmatchedMessage}, which adds the
     * reference.
     */
    public static final String GENERIC_ERROR_MESSAGE = "An error occurred.";

    /**
     * The consumer-implemented callback that bounds how many keys one batched query carries; held
     * by the runtime beside {@link #FETCHER_ERROR_LOG_CLASS_NAME} and read by
     * {@code ErrorRouter.loaderOptions}.
     */
    public static final String BATCH_SIZE_LIMIT_CLASS_NAME = "BatchSizeLimit";
    /**
     * The consumer-implemented callback that caps how many distinct vouched-for values one vouched-for set,
     * and so one connection key, admits, in a build that accepts vouchers; held by the runtime beside
     * {@link #BATCH_SIZE_LIMIT_CLASS_NAME} and asked by the per-operation carrier at its first admission.
     */
    public static final String VOUCHED_VALUE_LIMIT_CLASS_NAME = "VouchedValueLimit";
    /** The carrier's nested handle on one vouched-for set, which a routed field hands down the key of. */
    public static final String VOUCHED_SET_CLASS_NAME = "VouchedSet";
    /** The carrier's private record naming where an open vouched-for set is held: its lane and accepting type. */
    private static final String OPEN_SET_SLOT_CLASS_NAME = "OpenVouchedSet";
    /** The row type variable of {@link #VOUCHED_SET_CLASS_NAME} and of the admission into one. */
    private static final com.palantir.javapoet.TypeVariableName ROW = com.palantir.javapoet.TypeVariableName.get("R");
    /** What a vouched-for set admits without a {@code VouchedValueLimit}, or where the one given throws. */
    public static final int DEFAULT_VOUCHED_VALUE_LIMIT = 1000;

    private static final ClassName CONNECTION = ClassName.get("java.sql", "Connection");
    private static final ClassName SQL_EXCEPTION = ClassName.get("java.sql", "SQLException");
    private static final ClassName STATEMENT = ClassName.get("java.sql", "Statement");
    private static final ClassName PREPARED_STATEMENT = ClassName.get("java.sql", "PreparedStatement");
    private static final ClassName RESULT_SET = ClassName.get("java.sql", "ResultSet");
    private static final TypeName STRING_TABLE = ArrayTypeName.of(ArrayTypeName.of(String.class));
    private static final ClassName DATA_SOURCE = ClassName.get("javax.sql", "DataSource");
    private static final ClassName SETTINGS = ClassName.get("org.jooq.conf", "Settings");
    private static final ClassName EXECUTOR = ClassName.get("java.util.concurrent", "Executor");
    private static final ClassName EXECUTORS = ClassName.get("java.util.concurrent", "Executors");
    private static final ClassName SQL_DIALECT = ClassName.get("org.jooq", "SQLDialect");
    private static final ClassName OBJECTS = ClassName.get("java.util", "Objects");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName HASH_MAP = ClassName.get("java.util", "HashMap");
    private static final ClassName LINKED_HASH_MAP = ClassName.get("java.util", "LinkedHashMap");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName NO_SUCH_ELEMENT = ClassName.get("java.util", "NoSuchElementException");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName COLLECTION = ClassName.get("java.util", "Collection");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");
    private static final ClassName DURATION = ClassName.get("java.time", "Duration");
    private static final ClassName FUNCTION = ClassName.get("java.util.function", "Function");
    private static final ClassName CONCURRENT_HASH_MAP = ClassName.get("java.util.concurrent", "ConcurrentHashMap");
    private static final ClassName COMPLETABLE_FUTURE = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName COMPLETION_EXCEPTION = ClassName.get("java.util.concurrent", "CompletionException");
    private static final ClassName EXECUTION_EXCEPTION = ClassName.get("java.util.concurrent", "ExecutionException");
    private static final ClassName TIMEOUT_EXCEPTION = ClassName.get("java.util.concurrent", "TimeoutException");
    private static final ClassName TIME_UNIT = ClassName.get("java.util.concurrent", "TimeUnit");
    private static final ClassName ATOMIC_INTEGER = ClassName.get("java.util.concurrent.atomic", "AtomicInteger");
    private static final ClassName ATOMIC_REFERENCE = ClassName.get("java.util.concurrent.atomic", "AtomicReference");
    private static final ClassName THREAD_LOCAL = ClassName.get("java.lang", "ThreadLocal");
    private static final TypeName OBJECT_KEY = ClassName.get(Object.class);
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName CONFIGURATION = ClassName.get("org.jooq", "Configuration");
    private static final ClassName DEFAULT_CONFIGURATION = ClassName.get("org.jooq.impl", "DefaultConfiguration");
    private static final ClassName NO_CONNECTION_PROVIDER = ClassName.get("org.jooq.impl", "NoConnectionProvider");
    private static final ClassName DEFAULT_TRANSACTION_PROVIDER =
        ClassName.get("org.jooq.impl", "DefaultTransactionProvider");
    private static final ClassName SETTINGS_TOOLS = ClassName.get("org.jooq.conf", "SettingsTools");
    private static final ClassName DATA_TYPE = ClassName.get("org.jooq", "DataType");
    private static final ClassName DATA_FETCHING_ENVIRONMENT = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName DATA_ACCESS_EXCEPTION = ClassName.get("org.jooq.exception", "DataAccessException");
    private static final ClassName DATA_FETCHER_RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName GRAPHQL_ERROR = ClassName.get("graphql", "GraphQLError");
    private static final ClassName GRAPHQL_ERROR_BUILDER = ClassName.get("graphql", "GraphqlErrorBuilder");
    private static final ClassName SLF4J_LOGGER = ClassName.get("org.slf4j", "Logger");
    /** How long {@code PinnedConnection.release} waits on {@code Connection.isValid} after a failed settle. */
    private static final int RELEASE_VALIDITY_SECONDS = 1;
    private static final ClassName SLF4J_LOGGER_FACTORY = ClassName.get("org.slf4j", "LoggerFactory");
    private static final ClassName UUID_CLASS = ClassName.get("java.util", "UUID");
    private static final ClassName OPTIONAL = ClassName.get("java.util", "Optional");
    /**
     * The client-facing {@code extensions.classification} vocabulary for per-tenant fan-out
     * failures: one value per non-success {@code Outcome} arm, emitted as named constants on the
     * carrier's {@code FanOutFailure} so the wire contract is single-sourced and greppable.
     */
    public static final String FAN_OUT_FAILED_CLASSIFICATION = "TenantFanOutFailed";
    /** {@link #FAN_OUT_FAILED_CLASSIFICATION}'s deadline sibling. */
    public static final String FAN_OUT_TIMED_OUT_CLASSIFICATION = "TenantFanOutTimedOut";

    private ConnectionRuntimeClassGenerator() {}

    /**
     * @param outputPackage the consumer's root output package; the classes are emitted into
     *                      {@code outputPackage + ".schema"} (beside {@code GraphitronContext})
     * @param identity  the graph's session identity as the store states it: a handle class types
     *                      the {@code Lease}'s {@code handle()} and the carrier's guarded reads
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity) {
        return generate(outputPackage, identity, ConnectionKeyShape.none(), null);
    }

    /**
     * Canonical form carrying the divined tenant key type and the representative tenant column.
     * {@code tenantKeyType} is the tenant Java type read off the jOOQ catalog's tenant column when
     * {@code <tenantColumn>} is configured, or {@code null} for single-tenant builds. A configured
     * type replaces the erased {@code Object} on every tenant-keyed surface (the constructor map,
     * the keyed acquisition, the per-operation carrier), so a consumer wiring a map keyed with
     * the wrong type is a compile error rather than a first-request lookup miss.
     *
     * <p>{@code tenantColumn} is the representative column rendered as
     * {@code <Tables>.<TABLE>.<COLUMN>}, whose {@code DataType} and converter decide tenant key
     * equality: every key graphitron receives is put through the converter and back before it is
     * compared, so two spellings the column stores as one database value name one tenant. Both
     * arguments are {@code null} for a single-tenant build or both present.
     *
     * @throws IllegalArgumentException when exactly one of the two is {@code null}
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          TypeName tenantKeyType, CodeBlock tenantColumn) {
        return generate(outputPackage, identity, ConnectionKeyShape.ofTenantKey(tenantKeyType), tenantColumn);
    }

    /**
     * The canonical form: the build's {@link ConnectionKeyShape}, computed once by the caller, decides
     * whether a {@code ConnectionKey} is emitted and the carrier keyed by it, and carries the tenant key
     * type; {@code tenantColumn} is the representative tenant column, present exactly when the shape has
     * a tenant part.
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          ConnectionKeyShape shape, CodeBlock tenantColumn) {
        return generate(outputPackage, identity, shape, tenantColumn, false);
    }

    /**
     * As {@link #generate(String, SessionIdentityRows, ConnectionKeyShape, CodeBlock)}, for a build
     * that may issue or accept vouchers: where {@code vouches}, the build writes the voucher runtime,
     * every public runtime constructor takes the {@code VoucherKeys} last, and the sealed request
     * rejection permits the voucher arms.
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          ConnectionKeyShape shape, CodeBlock tenantColumn, boolean vouches) {
        return generate(outputPackage, identity, shape, tenantColumn, vouches, false);
    }

    /**
     * As {@link #generate(String, SessionIdentityRows, ConnectionKeyShape, CodeBlock, boolean)}, for a
     * graph whose schema may carry an {@code @outbox(on: ERROR)} message: where {@code failureMessages},
     * the carrier runs a field's registered failure messages after its transaction rolled back
     * ({@code onFieldRollback}), and the runtime gains the {@code outboxAcquisitionTimeout} that bounds
     * the fresh connection they may be written on.
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          ConnectionKeyShape shape, CodeBlock tenantColumn, boolean vouches,
                                          boolean failureMessages) {
        return generate(outputPackage, identity, shape, tenantColumn, vouches, failureMessages, FanOutLeases.none());
    }

    /**
     * As {@link #generate(String, SessionIdentityRows, ConnectionKeyShape, CodeBlock, boolean, boolean)},
     * with the graph's {@link FanOutLeases}: in a multi-tenant build the carrier walks a fanned field's
     * selection against them, releasing each tenant's connection when its worker finishes where nothing
     * selected below the fanned field reads on it afterwards.
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          ConnectionKeyShape shape, CodeBlock tenantColumn, boolean vouches,
                                          boolean failureMessages, FanOutLeases leases) {
        return generate(outputPackage, identity, shape, tenantColumn, vouches, failureMessages, leases,
            no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups.none());
    }

    /**
     * As {@link #generate(String, SessionIdentityRows, ConnectionKeyShape, CodeBlock, boolean, boolean, FanOutLeases)},
     * with the lookups the build has: the runtime holds a {@code RepresentationLimit} where it has
     * {@code _entities} and a {@code NodeIdLimit} where it has {@code nodes}, each with its default,
     * wither and accessor. The hooks themselves are the fixed runtime's.
     */
    public static List<TypeSpec> generate(String outputPackage, SessionIdentityRows identity,
                                          ConnectionKeyShape shape, CodeBlock tenantColumn, boolean vouches,
                                          boolean failureMessages, FanOutLeases leases,
                                          no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups) {
        TypeName tenantKeyType = shape.tenant().orElse(null);
        if ((tenantKeyType == null) != (tenantColumn == null)) {
            throw new IllegalArgumentException("A multi-tenant runtime needs both the tenant key type and"
                + " the representative tenant column; a single-tenant one neither (key type: "
                + tenantKeyType + ", column: " + tenantColumn + ")");
        }
        TypeName tenantKey = tenantKeyType == null
            ? OBJECT_KEY
            : (tenantKeyType.isPrimitive() ? tenantKeyType.box() : tenantKeyType);
        String schemaPackage = outputPackage + ".schema";
        var connectionSource = ClassName.get(schemaPackage, CONNECTION_SOURCE_CLASS_NAME);
        var lease = ClassName.get(schemaPackage, LEASE_CLASS_NAME);
        var keyNotPermitted = ClassName.get(schemaPackage, KEY_NOT_PERMITTED_CLASS_NAME);
        var acquisitionFailed = ClassName.get(schemaPackage, ACQUISITION_FAILED_CLASS_NAME);
        var requestRejected = ClassName.get(schemaPackage, REQUEST_REJECTED_CLASS_NAME);
        var connectionSources = ClassName.get(schemaPackage, CONNECTION_SOURCES_CLASS_NAME);
        TypeName handleType = identity.handleType().orElse(null);
        var pinnedConnection = ClassName.get(schemaPackage, PINNED_CONNECTION_CLASS_NAME);
        var runtime = ClassName.get(schemaPackage, RUNTIME_CLASS_NAME);
        var ownedConnections = ClassName.get(schemaPackage, OWNED_CONNECTIONS_CLASS_NAME);
        var fetcherErrorLog = ErrorRouterClassGenerator.fetcherErrorLogClass(outputPackage);
        var fetcherErrorResponse = ErrorRouterClassGenerator.fetcherErrorResponseClass(outputPackage);
        var batchSizeLimit = ErrorRouterClassGenerator.batchSizeLimitClass(outputPackage);
        var clientExceptionUnit = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).clientException();
        var clientException = ClassName.get(clientExceptionUnit.packageName(), clientExceptionUnit.simpleName());
        var errorRouter = ClassName.get(schemaPackage, ErrorRouterClassGenerator.CLASS_NAME);
        var instrumentation = ClassName.get(schemaPackage, GraphitronConnectionInstrumentationGenerator.CLASS_NAME);
        var provider = ClassName.get(schemaPackage, GraphitronTransactionProviderGenerator.CLASS_NAME);
        var commitPolicy = provider.nestedClass(GraphitronTransactionProviderGenerator.COMMIT_POLICY_ENUM_NAME);
        var columnValues = ClassName.get(outputPackage + ".util", ColumnValuesClassGenerator.CLASS_NAME);

        boolean multiTenant = shape.hasTenant();
        var connectionKey = ConnectionKeyShape.className(outputPackage);
        // Every build keys its connections by the ConnectionKey; an untenanted build's tenant part is never
        // present from a routed site, but the key is the same value either way.
        TypeName keyType = connectionKey;

        var units = new ArrayList<TypeSpec>();
        units.add(connectionKey(connectionKey, shape));
        units.add(connectionSource(connectionSource, lease, connectionKey, keyNotPermitted,
            multiTenant ? tenantKey : null));
        units.add(lease(lease, handleType));
        units.add(keyNotPermitted(keyNotPermitted));
        units.addAll(requestRejection(outputPackage, vouches));
        units.add(connectionSources(connectionSources, connectionSource, lease, connectionKey, handleType,
            multiTenant ? tenantKey : null));
        units.add(pinnedConnection(pinnedConnection, connectionSource, lease, connectionKey, keyNotPermitted,
            acquisitionFailed, connectionSources, handleType));
        // The cap on each vouched-for set is a hook of an accepting build alone, written by
        // the fixed runtime (renderVouchedValueLimit) and named here.
        boolean accepts = shape.accepts();
        var vouchedValueLimit = accepts ? ClassName.get(schemaPackage, VOUCHED_VALUE_LIMIT_CLASS_NAME) : null;
        units.add(runtime(runtime, pinnedConnection, instrumentation, fetcherErrorLog, fetcherErrorResponse,
            batchSizeLimit, multiTenant,
            vouches ? ClassName.get(schemaPackage, no.sikt.graphitron.emit.VoucherRuntime.KEYS) : null,
            failureMessages, connectionKey, connectionSource, vouchedValueLimit, handleType != null, keyLookups));
        units.add(ownedConnections(ownedConnections, runtime, pinnedConnection, provider, commitPolicy, tenantKey,
            multiTenant, identity, tenantColumn, errorRouter, columnValues, acquisitionFailed,
            keyNotPermitted, connectionSource, keyType, connectionKey, failureMessages, requestRejected,
            accepts,
            accepts ? ClassName.get(schemaPackage, no.sikt.graphitron.emit.VoucherRuntime.CODEC) : null,
            vouchedValueLimit, leases));
        units.add(fetcherErrorLog(fetcherErrorLog, multiTenant ? tenantKey : null));
        units.add(fetcherErrorResponse(fetcherErrorResponse, clientException, ownedConnections));
        units.add(batchSizeLimit(batchSizeLimit));
        return List.copyOf(units);
    }

    /**
     * The {@code VouchedValueLimit} hook of a build that accepts vouchers, written under
     * {@code outputPackage + ".schema"} by the fixed runtime where the graph accepts, the one reading
     * of {@link no.sikt.graphitron.emit.VoucherRuntime#roles}; this runtime's carrier and
     * {@code GraphitronRuntime} name it in such a build. Its content depends on the package alone.
     */
    public static TypeSpec renderVouchedValueLimit(String outputPackage) {
        return vouchedValueLimit(ClassName.get(outputPackage + ".schema", VOUCHED_VALUE_LIMIT_CLASS_NAME));
    }

    /**
     * The sealed {@code RequestRejectedException} and its {@code AcquisitionFailedException} arm, as the
     * connection runtime writes them into {@code <outputPackage>.schema}; where {@code voucherArms}, the
     * base also permits the voucher runtime's arm, which that runtime writes. For a harness that
     * compiles the voucher runtime on its own.
     */
    public static List<TypeSpec> requestRejection(String outputPackage, boolean voucherArms) {
        String schemaPackage = outputPackage + ".schema";
        var requestRejected = ClassName.get(schemaPackage, REQUEST_REJECTED_CLASS_NAME);
        var acquisitionFailed = ClassName.get(schemaPackage, ACQUISITION_FAILED_CLASS_NAME);
        return List.of(
            requestRejected(requestRejected, acquisitionFailed, voucherArms
                ? List.of(ClassName.get(schemaPackage, no.sikt.graphitron.emit.VoucherRuntime.REJECTED))
                : List.of()),
            acquisitionFailed(acquisitionFailed, requestRejected));
    }

    /** Back-compatible overload for callers that mount no identity (unit-tier drivers, no {@code <sessionState>}). */
    public static List<TypeSpec> generate(String outputPackage) {
        return generate(outputPackage, SessionIdentityRows.empty());
    }

    /**
     * The acquisition-scoped pinned connection: Graphitron's wrapper of one {@code Lease}. Acquire
     * calls the request's source and asserts autocommit on what it leased; release settles any
     * transaction the operation left open and then releases the lease; {@code abort()} discards the
     * connection ({@code ConnectionSources.discard}), for a connection another thread may still be
     * executing on, and releases the lease only once the discard went through. {@code release()} and
     * {@code abort()} share one monitor, held across the attempt, so the lease is released at most
     * once, and an {@code abort()} that arrives during a refused attempt tries again.
     */
    private static TypeSpec pinnedConnection(ClassName pinnedConnection, ClassName source, ClassName lease,
            ClassName connectionKey, ClassName keyNotPermitted, ClassName acquisitionFailed,
            ClassName connectionSources, TypeName handleType) {
        var constructorBuilder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(lease, "lease")
            .addParameter(SQL_DIALECT, "dialect")
            .addParameter(SETTINGS, "settings")
            .addStatement("this.lease = lease")
            .addStatement("this.connection = lease.connection()")
            .addStatement("this.dialect = dialect")
            .addStatement("this.settings = settings");

        var acquire = MethodSpec.methodBuilder("acquire")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(pinnedConnection)
            .addParameter(source, "source")
            .addParameter(connectionKey, "key")
            .addParameter(SQL_DIALECT, "dialect")
            .addParameter(SETTINGS, "settings")
            .addStatement("$T lease", lease)
            .beginControlFlow("try")
            .addStatement("lease = source.acquire(key)")
            .nextControlFlow("catch ($T refused)", keyNotPermitted)
            .addStatement("throw refused")
            .nextControlFlow("catch ($T failed)", Exception.class)
            .addStatement("throw new $T(failed)", acquisitionFailed)
            .endControlFlow()
            .beginControlFlow("if (lease == null)")
            .addStatement("throw new $T(new $T($S))", acquisitionFailed, NullPointerException.class,
                "the connection source returned no lease")
            .endControlFlow()
            .beginControlFlow("try")
            .addComment("Graphitron asserts the connection's transaction mode rather than forcing it: autocommit")
            .addComment("is the resting state each mutation field's transaction opens from, and a source that")
            .addComment("leased a connection inside an open transaction set its state where a rollback would")
            .addComment("revert it. Refuse the lease rather than roll its state back.")
            .beginControlFlow("if (!lease.connection().getAutoCommit())")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "the connection source leased a connection with autocommit off")
            .endControlFlow()
            .nextControlFlow("catch ($T unusable)", Exception.class)
            .addStatement("$T failure = new $T(unusable)", acquisitionFailed, acquisitionFailed)
            .beginControlFlow("try")
            .addStatement("lease.release()")
            .nextControlFlow("catch ($T releaseFailure)", Exception.class)
            .addStatement("failure.addSuppressed(releaseFailure)")
            .endControlFlow()
            .addStatement("throw failure")
            .endControlFlow()
            .beginControlFlow("if (lease.dialect() == null)")
            .addStatement("return new $T(lease, dialect, settings)", pinnedConnection)
            .endControlFlow()
            .addStatement("return new $T(lease, lease.dialect(),\n"
                + "$>lease.settings() != null ? lease.settings() : new $T())$<", pinnedConnection, SETTINGS)
            .addJavadoc("Leases the connection for {@code key} from {@code source} and asserts autocommit on it.\n"
                + "A {@code KeyNotPermitted} passes through unchanged; any other throw, a missing lease, or a\n"
                + "lease with autocommit off becomes an {@code AcquisitionFailedException}, the request-level\n"
                + "rejection, and a lease refused that way is released before it is thrown. The lease's own\n"
                + "dialect and settings win over the runtime's {@code dialect} and {@code settings}.\n")
            .build();

        var release = MethodSpec.methodBuilder("release")
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .beginControlFlow("synchronized (monitor)")
            .beginControlFlow("if (released)")
            .addStatement("return")
            .endControlFlow()
            .addStatement("released = true")
            .addStatement("$T failure = null", RuntimeException.class)
            .beginControlFlow("try")
            .addComment("If the operation left a transaction open (it died mid-mutation before the provider")
            .addComment("settled), roll it back before the release: JDBC commits an open transaction when")
            .addComment("autocommit is turned on, and the source's release runs in autocommit.")
            .beginControlFlow("if (!connection.getAutoCommit())")
            .addStatement("connection.rollback()")
            .addStatement("connection.setAutoCommit(true)")
            .endControlFlow()
            .nextControlFlow("catch ($T settleFailure)", SQL_EXCEPTION)
            .beginControlFlow("if (isValid(connection))")
            .addComment("A live connection that cannot be settled: what it holds cannot be proven cleared.")
            .addStatement("failure = rethrow(settleFailure)")
            .nextControlFlow("else")
            .addComment("The connection is gone (the server ended its session, or the network dropped it), and")
            .addComment("with it every transaction it held; the operation's response stands.")
            .addStatement("LOGGER.warn($S, settleFailure)",
                "A pinned connection was no longer valid when released; it was discarded before its release.")
            .endControlFlow()
            .addComment("Discard, then release the lease all the same: no later call would make up for a refused")
            .addComment("abort here. A discarded connection reads as closed, so the release returns nothing; one")
            .addComment("refused is left open, and the release finds its transaction still open.")
            .addStatement("$T.discard(connection)", connectionSources)
            .endControlFlow()
            .beginControlFlow("try")
            .addStatement("lease.release()")
            .nextControlFlow("catch ($T releaseFailure)", Exception.class)
            .beginControlFlow("if (failure == null)")
            .addStatement("failure = rethrow(releaseFailure)")
            .nextControlFlow("else")
            .addStatement("failure.addSuppressed(releaseFailure)")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (failure != null)")
            .addStatement("throw failure")
            .endControlFlow()
            .endControlFlow()
            .addJavadoc("Settles any transaction the operation left open, then releases the lease. Idempotent,\n"
                + "and a no-op after an {@link #abort()} that went through. A failed settle discards the\n"
                + "connection ({@code ConnectionSources.discard}) before the lease is released, and is\n"
                + "rethrown unless the connection is no longer valid ({@code isValid}), which is logged as a\n"
                + "warning only; a throwing release is rethrown, after the settle's failure where both fail.\n")
            .build();

        var abort = MethodSpec.methodBuilder("abort")
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .beginControlFlow("synchronized (monitor)")
            .beginControlFlow("if (released)")
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("if (!$T.discard(connection))", connectionSources)
            .addComment("Refused: another thread is still running on the connection. Its own abort() finishes")
            .addComment("the job when it returns; releasing the lease now would run the unmount under it.")
            .addStatement("return")
            .endControlFlow()
            .addStatement("released = true")
            .beginControlFlow("try")
            .addStatement("lease.release()")
            .nextControlFlow("catch ($T releaseFailure)", Exception.class)
            .addStatement("LOGGER.warn($S, releaseFailure)", "Releasing an aborted lease failed.")
            .endControlFlow()
            .endControlFlow()
            .addJavadoc("Discards the connection ({@code ConnectionSources.discard}) and then releases the lease,\n"
                + "for a connection another thread may still be executing on: a fan-out worker past the join\n"
                + "deadline, or a pin that completed after the operation released its connections. The\n"
                + "connection cannot be proven idle, so it is discarded rather than settled; the other\n"
                + "thread's eventual completion lands harmlessly on the dead connection, and the lease's\n"
                + "release finds it closed. Where the discard is refused, the connection is left to the\n"
                + "thread running on it and the lease is not released: that thread's own {@code abort()}\n"
                + "tries again when it returns. A failing release is logged, not thrown. Idempotent once it\n"
                + "went through, and a no-op after {@link #release()}: the two share one monitor.\n")
            .build();

        var isValid = MethodSpec.methodBuilder("isValid")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(CONNECTION, "connection")
            .beginControlFlow("try")
            .addStatement("return connection.isValid($L)", RELEASE_VALIDITY_SECONDS)
            .nextControlFlow("catch ($T validityFailure)", Throwable.class)
            .addComment("A connection that cannot say whether it is valid is not.")
            .addStatement("return false")
            .endControlFlow()
            .addJavadoc("Whether {@code connection} is still valid after settling it at release failed, asked of\n"
                + "the driver ({@code Connection.isValid}), bounded to $L second(s): the driver's own answer,\n"
                + "because what a dead session surfaces differs by driver and by timing.\n",
                RELEASE_VALIDITY_SECONDS)
            .build();

        var rethrow = MethodSpec.methodBuilder("rethrow")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(RuntimeException.class)
            .addParameter(Throwable.class, "cause")
            .beginControlFlow("if (cause instanceof $T e)", Error.class)
            .addStatement("throw e")
            .endControlFlow()
            .beginControlFlow("if (cause instanceof $T e)", RuntimeException.class)
            .addStatement("return e")
            .endControlFlow()
            .addStatement("return new $T(cause)", RuntimeException.class)
            .addJavadoc("Turns a caught {@code cause} into an unchecked throwable to rethrow: {@link Error}\n"
                + "is rethrown as-is, a {@link RuntimeException} is returned unchanged, and the checked\n"
                + "residue is wrapped.\n")
            .build();

        var builder = TypeSpec.classBuilder(PINNED_CONNECTION_CLASS_NAME)
            .addModifiers(Modifier.FINAL)
            .addSuperinterface(AutoCloseable.class)
            .addJavadoc("Graphitron's hold on one leased connection for its acquisition-scoped lifetime: the lease,\n"
                + "the dialect and settings its contexts render with, and the monitor that releases it at\n"
                + "most once. Carries no transaction machinery (the {@code TransactionProvider} and execution\n"
                + "instrumentation compose over this seam). See {@code ConnectionRuntimeClassGenerator} for\n"
                + "the full lifecycle contract.\n")
            .addField(FieldSpec.builder(SLF4J_LOGGER, "LOGGER", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("$T.getLogger($T.class)", SLF4J_LOGGER_FACTORY, pinnedConnection)
                .build())
            .addField(FieldSpec.builder(lease, "lease", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(CONNECTION, "connection", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(SQL_DIALECT, "dialect", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(SETTINGS, "settings", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(Object.class, "monitor", Modifier.PRIVATE, Modifier.FINAL)
                .initializer("new $T()", Object.class)
                .addJavadoc("Held across each attempt of {@code release()} and {@code abort()}, so one that arrives\n"
                    + "during a refused abort waits for it and then tries again.\n")
                .build())
            .addField(FieldSpec.builder(boolean.class, "released", Modifier.PRIVATE)
                .addJavadoc("Set, under {@link #monitor}, once the lease is released or about to be; every later\n"
                    + "{@code release()} and {@code abort()} then does nothing.\n")
                .build())
            .addMethod(constructorBuilder.build())
            .addMethod(acquire)
            .addMethod(MethodSpec.methodBuilder("connection")
                .addModifiers(Modifier.PUBLIC)
                .returns(CONNECTION)
                .addStatement("return connection")
                .addJavadoc("The leased connection every fetch of this key runs on.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("dialect")
                .addModifiers(Modifier.PUBLIC)
                .returns(SQL_DIALECT)
                .addStatement("return dialect")
                .addJavadoc("The dialect this connection's contexts render with.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("settings")
                .addModifiers(Modifier.PUBLIC)
                .returns(SETTINGS)
                .addStatement("return settings")
                .addJavadoc("The jOOQ {@code Settings} this connection's contexts render with.\n")
                .build());
        if (handleType != null) {
            builder.addMethod(MethodSpec.methodBuilder("handle")
                .addModifiers(Modifier.PUBLIC)
                .returns(handleType)
                .addStatement("return lease.handle()")
                .addJavadoc("The lease's session handle.\n")
                .build());
        }
        return builder.addMethod(release)
            .addMethod(abort)
            .addMethod(MethodSpec.methodBuilder("close")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(void.class)
                .addStatement("release()")
                .addJavadoc("{@link AutoCloseable} alias for {@link #release()}.\n")
                .build())
            .addMethod(isValid)
            .addMethod(rethrow)
            .build();
    }

    /**
     * {@code private static String[][] captureSessionSettings(Connection)}: reads, on PostgreSQL, the
     * built-in settings a connection carries with {@code source = 'session'} and
     * {@code context = 'user'}, the pool's post-connect configuration, as {@code {names, values}}.
     * Custom variables never appear in {@code pg_settings}, so they are not captured and the reset
     * clears them; settings only a superuser may change are left out, since restoring one under a
     * non-superuser role would fail every release.
     */
    private static MethodSpec captureSessionSettings() {
        var listOfString = ParameterizedTypeName.get(LIST, ClassName.get(String.class));
        return MethodSpec.methodBuilder("captureSessionSettings")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(STRING_TABLE)
            .addParameter(CONNECTION, "connection")
            .addException(SQL_EXCEPTION)
            .addStatement("$T names = new $T<>()", listOfString, ARRAY_LIST)
            .addStatement("$T values = new $T<>()", listOfString, ARRAY_LIST)
            .beginControlFlow("try ($T capture = connection.createStatement();\n$>$>$T settings = capture.executeQuery($S\n$>$>+ $S$<$<))$<$<",
                STATEMENT, RESULT_SET, "select name, current_setting(name) from pg_settings",
                " where source = 'session' and context = 'user'")
            .beginControlFlow("while (settings.next())")
            .addStatement("names.add(settings.getString(1))")
            .addStatement("values.add(settings.getString(2))")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return new $T[][] {names.toArray(new $T[0]), values.toArray(new $T[0])}",
                String.class, String.class, String.class)
            .addJavadoc("The built-in settings this connection carries session-set, as {@code {names, values}}:\n"
                + "what the pool configured after connecting, read before the mount so release can restore\n"
                + "it after {@code RESET ALL}. Custom variables never appear in {@code pg_settings}, so the\n"
                + "reset clears them; superuser-only settings are left out, since restoring one under a\n"
                + "non-superuser role would fail.\n")
            .build();
    }

    /**
     * What the carrier's mint replaces on every context it derives from the consumer's base
     * configuration, and so what {@code GraphitronRuntime.withConfiguration} refuses a base for
     * setting. One list emits both: each value's statement in the mint, run in this order on the
     * derived {@code configuration}, and its arm in the wiring-time check, run against
     * {@code base}. A value the mint sets through this list is refused at wiring by the same
     * entry; that the mint's body sets nothing outside the loop is held by review of that one
     * method, not by a check. A listener of Graphitron's own is appended ({@code setAppending})
     * rather than set, so it replaces nothing and has no entry. Everything else on the base is the consumer's, as on the escape hatch.
     *
     * <p>Each value's statement reads the mint's {@code pinned} and {@code provider}; each arm reads
     * {@code base} and the runtime's {@code dialect} and {@code settings} fields, and names what it
     * found.
     */
    enum MintedValue {
        CONNECTION(
            CodeBlock.of("configuration.set(pinned.connection());\n"),
            CodeBlock.of("!(base.connectionProvider() instanceof $T)", NO_CONNECTION_PROVIDER),
            CodeBlock.of("$S + base.connectionProvider().getClass().getName() + $S",
                "a connection or a DataSource (", ")")),
        DIALECT(
            CodeBlock.of("configuration.set(pinned.dialect());\n"),
            CodeBlock.of("base.dialect() != $T.DEFAULT && base.dialect() != dialect", SQL_DIALECT),
            CodeBlock.of("$S + base.dialect() + $S + dialect + $S", "the dialect ", " (the runtime's is ", ")")),
        SETTINGS(
            CodeBlock.of("configuration.set(pinned.settings());\n"),
            CodeBlock.of("!base.settings().equals($T.defaultSettings()) && !base.settings().equals(settings)",
                SETTINGS_TOOLS),
            CodeBlock.of("$S", "Settings other than jOOQ's defaults and the runtime's")),
        TRANSACTION_PROVIDER(
            CodeBlock.of("configuration.set(provider);\n"),
            CodeBlock.of("base.transactionProvider().getClass() != $T.class", DEFAULT_TRANSACTION_PROVIDER),
            CodeBlock.of("$S + base.transactionProvider().getClass().getName() + $S",
                "a transaction provider (", ")")),
        SESSION_HANDLE(
            CodeBlock.builder()
                .beginControlFlow("if (pinned.handle() != null)")
                .addStatement("configuration.data($S, pinned.handle())", SessionIdentityRows.HANDLE_DATA_KEY)
                .endControlFlow()
                .build(),
            CodeBlock.of("base.data($S) != null", SessionIdentityRows.HANDLE_DATA_KEY),
            CodeBlock.of("$S", "data under the key Graphitron writes the session handle under"));

        /** The mint's statement for this value, on the derived {@code configuration}. */
        final CodeBlock mint;
        /** The condition under which {@code base} sets this value. */
        final CodeBlock setOnBase;
        /** The text the refusal names this value by, as found on {@code base}. */
        final CodeBlock found;

        MintedValue(CodeBlock mint, CodeBlock setOnBase, CodeBlock found) {
            this.mint = mint;
            this.setOnBase = setOnBase;
            this.found = found;
        }

        /** The values a build's mint sets: the session handle only where the mount returns one. */
        static List<MintedValue> of(boolean handled) {
            return java.util.Arrays.stream(values())
                .filter(v -> handled || v != SESSION_HANDLE)
                .toList();
        }
    }

    /**
     * The application-scoped runtime: the jOOQ dialect and {@code Settings} every context Graphitron
     * mints over a leased connection renders with (unless the lease names its own), the same-thread
     * executor {@code Connection.abort} runs on, and the consumer's application-scoped callbacks. It
     * holds no connection and no pool: a request's connections come from the {@code ConnectionSource}
     * given with it. Multi-tenant builds additionally carry the fan-out execution configuration (the
     * bounded scatter executor and the scatter deadline). The held callbacks are the consumer's
     * optional {@code FetcherErrorLog}, {@code FetcherErrorResponse} and {@code BatchSizeLimit}, each
     * set through a wither rather than a constructor parameter so they compose with every constructor
     * form instead of doubling them.
     */
    private static TypeSpec runtime(ClassName runtime, ClassName pinnedConnection, ClassName instrumentation,
                                    ClassName fetcherErrorLog, ClassName fetcherErrorResponse,
                                    ClassName batchSizeLimit, boolean multiTenant, ClassName voucherKeys,
                                    boolean failureMessages, ClassName connectionKey, ClassName connectionSource,
                                    ClassName vouchedValueLimit, boolean handled,
                                    no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups) {
        String schemaPackage = runtime.packageName();
        var representationLimit = keyLookups.entities()
            ? ClassName.get(schemaPackage, no.sikt.graphitron.emit.KeyLimitsEmitter.REPRESENTATION_LIMIT) : null;
        var nodeIdLimit = keyLookups.nodes()
            ? ClassName.get(schemaPackage, no.sikt.graphitron.emit.KeyLimitsEmitter.NODE_ID_LIMIT) : null;
        // In a graph with failure messages the copy constructor carries the outbox acquisition bound
        // after the batch size limit, so every wither hands it on.
        String outboxArg = failureMessages ? ", outboxAcquisitionTimeout" : "";
        // In a build that vouches every public constructor takes the voucher keys last, so a runtime
        // without them is a compile error; keysArg appends them to a delegation.
        String keysArg = voucherKeys == null ? "" : ", voucherKeys";
        java.util.function.UnaryOperator<String> delegating = call -> call.substring(0, call.length() - 1) + keysArg + ")";
        java.util.function.UnaryOperator<MethodSpec.Builder> takesKeys = b -> voucherKeys == null ? b
            : b.addParameter(voucherKeys, "voucherKeys");
        // The copy constructor also carries, after the keys, each limit hook only some builds have: the
        // cap on each vouched-for set in a build that accepts vouchers, and the representation and node
        // id limits where the build has _entities or nodes. Every wither hands them on; copying is
        // delegating plus them, and a limit's own wither replaces its one.
        var trailing = new ArrayList<String>();
        if (vouchedValueLimit != null) trailing.add("vouchedValueLimit");
        if (representationLimit != null) trailing.add("representationLimit");
        if (nodeIdLimit != null) trailing.add("nodeIdLimit");
        String limitArg = trailing.stream().map(name -> ", " + name).collect(java.util.stream.Collectors.joining());
        java.util.function.UnaryOperator<String> replacingLimit = replaced -> trailing.stream()
            .map(name -> ", " + (name.equals(replaced) ? "$T.requireNonNull(limit, $S)" : name))
            .collect(java.util.stream.Collectors.joining());
        java.util.function.UnaryOperator<String> copying = call -> {
            String delegated = delegating.apply(call);
            return delegated.substring(0, delegated.length() - 1) + limitArg + ")";
        };
        // What every wither hands the copy constructor first: the constructor's own values and the base.
        String constructed = "dialect, settings" + (multiTenant ? ", fanOutExecutor, fanOutTimeout" : "");
        String head = constructed + ", configuration";

        var dialectField = FieldSpec.builder(SQL_DIALECT, "dialect", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The dialect every context over a leased connection renders with, unless the lease\n"
                + "names its own.\n")
            .build();
        var settingsField = FieldSpec.builder(SETTINGS, "settings", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The jOOQ {@code Settings} beside {@link #dialect}; never {@code null}.\n")
            .build();
        // Fan-out execution configuration (multi-tenant builds only): the bounded scatter executor
        // and the scatter deadline.
        var defaultFanOutConcurrencyField = FieldSpec.builder(int.class, "DEFAULT_FAN_OUT_CONCURRENCY",
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .initializer("8")
            .addJavadoc("Default scatter concurrency cap: workers in flight on the runtime's one bounded\n"
                + "pool, shared by all requests.\n")
            .build();
        var defaultFanOutTimeoutField = FieldSpec.builder(DURATION, "DEFAULT_FAN_OUT_TIMEOUT",
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .initializer("$T.ofSeconds(10)", DURATION)
            .addJavadoc("Default scatter deadline per fanned field.\n")
            .build();
        var fanOutExecutorField = FieldSpec.builder(EXECUTOR, "fanOutExecutor", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The bounded executor scatter workers run on.\n")
            .build();
        var fanOutTimeoutField = FieldSpec.builder(DURATION, "fanOutTimeout", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The per-scatter deadline, enforced by the scatter join whichever executor runs the\n"
                + "workers.\n")
            .build();
        var configurationField = FieldSpec.builder(CONFIGURATION, "configuration", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The base every context over a leased connection is derived from: the consumer's, set by\n"
                + "{@link #withConfiguration}, or an empty {@code DefaultConfiguration}.\n")
            .build();
        var fetcherErrorLogField = FieldSpec.builder(fetcherErrorLog, "fetcherErrorLog", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The consumer's log for fetcher exceptions, or {@code null} for Graphitron's default\n"
                + "line. Set by {@link #withFetcherErrorLog}.\n")
            .build();
        var fetcherErrorResponseField = FieldSpec.builder(fetcherErrorResponse, "fetcherErrorResponse",
                Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The consumer's choice of what the client reads for a fetcher exception, or\n"
                + "{@code null} for Graphitron's default text. Set by {@link #withFetcherErrorResponse}.\n")
            .build();
        var batchSizeLimitField = FieldSpec.builder(batchSizeLimit, "batchSizeLimit", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The consumer's bound on how many keys one batched query carries, or {@code null} for\n"
                + "no bound. Set by {@link #withBatchSizeLimit}.\n")
            .build();

        // Canonical constructor; every other public form delegates here.
        var canonicalBuilder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(SQL_DIALECT, "dialect")
            .addParameter(SETTINGS, "settings");
        if (multiTenant) {
            canonicalBuilder
                .addParameter(EXECUTOR, "fanOutExecutor")
                .addParameter(DURATION, "fanOutTimeout");
        }
        canonicalBuilder
            .addStatement("this.dialect = $T.requireNonNull(dialect, $S)", OBJECTS, "dialect")
            .addStatement("this.settings = settings == null ? new $T() : settings", SETTINGS);
        if (multiTenant) {
            canonicalBuilder
                .addStatement("this.fanOutExecutor = $T.requireNonNull(fanOutExecutor, $S)", OBJECTS, "fanOutExecutor")
                .addStatement("this.fanOutTimeout = $T.requireNonNull(fanOutTimeout, $S)", OBJECTS, "fanOutTimeout")
                .beginControlFlow("if (fanOutTimeout.isZero() || fanOutTimeout.isNegative())")
                .addStatement("throw new $T($S + fanOutTimeout)", IllegalArgumentException.class,
                    "fanOutTimeout must be positive, got: ")
                .endControlFlow();
        }
        takesKeys.apply(canonicalBuilder);
        if (voucherKeys != null) {
            canonicalBuilder.addStatement("this.voucherKeys = $T.requireNonNull(voucherKeys, $S)", OBJECTS, "voucherKeys");
        }
        canonicalBuilder.addStatement("this.configuration = new $T()", DEFAULT_CONFIGURATION)
            .addStatement("this.fetcherErrorLog = null")
            .addStatement("this.fetcherErrorResponse = null")
            .addStatement("this.batchSizeLimit = null");
        for (var name : trailing) {
            canonicalBuilder.addStatement("this.$L = null", name);
        }
        if (failureMessages) {
            canonicalBuilder.addStatement("this.outboxAcquisitionTimeout = DEFAULT_OUTBOX_ACQUISITION_TIMEOUT");
        }
        var canonicalConstructor = canonicalBuilder
            .addJavadoc("Builds the runtime: the dialect and jOOQ {@code Settings} every context over a leased\n"
                + "connection renders with, unless the lease names its own, so a consumer's schema or render\n"
                + "mapping reaches every context graphitron mints.\n"
                + "@param dialect the jOOQ {@code SQLDialect}; must not be {@code null}\n"
                + "@param settings the jOOQ {@code Settings}; {@code null} means defaults\n"
                + (multiTenant
                    ? "@param fanOutExecutor the executor scatter workers run on; the supplier owns its\n"
                        + "concurrency bound (e.g. virtual threads); must not be {@code null}\n"
                        + "@param fanOutTimeout the per-scatter deadline, enforced by the join whichever\n"
                        + "executor runs the workers; must be positive\n"
                    : ""))
            .build();

        // The wither's copy constructor: every field as-is, so a multi-tenant runtime's fan-out
        // executor is shared rather than a second pool created.
        var copyBuilder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(SQL_DIALECT, "dialect")
            .addParameter(SETTINGS, "settings");
        if (multiTenant) {
            copyBuilder
                .addParameter(EXECUTOR, "fanOutExecutor")
                .addParameter(DURATION, "fanOutTimeout");
        }
        copyBuilder.addParameter(CONFIGURATION, "configuration")
            .addParameter(fetcherErrorLog, "fetcherErrorLog")
            .addParameter(fetcherErrorResponse, "fetcherErrorResponse")
            .addParameter(batchSizeLimit, "batchSizeLimit");
        if (failureMessages) {
            copyBuilder.addParameter(DURATION, "outboxAcquisitionTimeout");
        }
        takesKeys.apply(copyBuilder);
        if (vouchedValueLimit != null) {
            copyBuilder.addParameter(vouchedValueLimit, "vouchedValueLimit")
                .addStatement("this.vouchedValueLimit = vouchedValueLimit");
        }
        if (representationLimit != null) {
            copyBuilder.addParameter(representationLimit, "representationLimit")
                .addStatement("this.representationLimit = representationLimit");
        }
        if (nodeIdLimit != null) {
            copyBuilder.addParameter(nodeIdLimit, "nodeIdLimit")
                .addStatement("this.nodeIdLimit = nodeIdLimit");
        }
        copyBuilder
            .addStatement("this.dialect = dialect")
            .addStatement("this.settings = settings");
        if (multiTenant) {
            copyBuilder
                .addStatement("this.fanOutExecutor = fanOutExecutor")
                .addStatement("this.fanOutTimeout = fanOutTimeout");
        }
        var copyConstructor = copyBuilder
            .addStatement("this.configuration = configuration")
            .addStatement("this.fetcherErrorLog = fetcherErrorLog")
            .addStatement("this.fetcherErrorResponse = fetcherErrorResponse")
            .addStatement("this.batchSizeLimit = batchSizeLimit")
            .addCode(failureMessages ? CodeBlock.of("this.outboxAcquisitionTimeout = outboxAcquisitionTimeout;\n")
                : CodeBlock.of(""))
            .addCode(voucherKeys == null ? CodeBlock.of("") : CodeBlock.of("this.voucherKeys = voucherKeys;\n"))
            .build();

        var withFetcherErrorLog = MethodSpec.methodBuilder("withFetcherErrorLog")
            .addModifiers(Modifier.PUBLIC)
            .returns(runtime)
            .addParameter(fetcherErrorLog, "log")
            .addStatement(copying.apply("return new $T(" + head + ", $T.requireNonNull(log, $S),"
                    + " fetcherErrorResponse, batchSizeLimit" + outboxArg + ")"),
                runtime, OBJECTS, "log")
            .addJavadoc("A copy of this runtime that hands every fetcher exception no {@code @error} mapping\n"
                + "claims to {@code log} instead of Graphitron's own ERROR line, and every exception a\n"
                + "handler caught to its {@code matched}. The client's response does not change. The copy\n"
                + "shares everything else with this runtime; this runtime is unchanged.\n"
                + "@param log the consumer's log; must not be {@code null}\n"
                + "@return a runtime carrying {@code log}\n")
            .build();
        var withFetcherErrorResponse = MethodSpec.methodBuilder("withFetcherErrorResponse")
            .addModifiers(Modifier.PUBLIC)
            .returns(runtime)
            .addParameter(fetcherErrorResponse, "response")
            .addStatement(copying.apply("return new $T(" + head + ", fetcherErrorLog,"
                    + " $T.requireNonNull(response, $S), batchSizeLimit" + outboxArg + ")"),
                runtime, OBJECTS, "response")
            .addJavadoc("A copy of this runtime that asks {@code response} for the reference of every fetcher\n"
                + "exception, the {@code message:} of every error a handler caught and the top-level message\n"
                + "of every error none caught. The copy shares everything else with this runtime; this\n"
                + "runtime is unchanged.\n"
                + "@param response the consumer's response; must not be {@code null}\n"
                + "@return a runtime carrying {@code response}\n")
            .build();
        var withBatchSizeLimit = MethodSpec.methodBuilder("withBatchSizeLimit")
            .addModifiers(Modifier.PUBLIC)
            .returns(runtime)
            .addParameter(batchSizeLimit, "limit")
            .addStatement(copying.apply("return new $T(" + head + ", fetcherErrorLog, fetcherErrorResponse,"
                    + " $T.requireNonNull(limit, $S)" + outboxArg + ")"),
                runtime, OBJECTS, "limit")
            .addJavadoc("A copy of this runtime that asks {@code limit} how many keys one batched query may\n"
                + "carry: a batch over the answer runs as several queries of at most that many keys. Without\n"
                + "one a batch is as large as the request makes it. The copy shares everything else with\n"
                + "this runtime; this runtime is unchanged.\n"
                + "@param limit the consumer's limit; must not be {@code null}\n"
                + "@return a runtime carrying {@code limit}\n")
            .build();
        var batchSizeLimitAccessor = MethodSpec.methodBuilder("batchSizeLimit")
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(OPTIONAL, batchSizeLimit))
            .addStatement("return $T.ofNullable(batchSizeLimit)", OPTIONAL)
            .addJavadoc("The limit set by {@link #withBatchSizeLimit}, or empty for unbounded batches.\n")
            .build();
        MethodSpec withVouchedValueLimit = null;
        MethodSpec vouchedValueLimitAccessor = null;
        if (vouchedValueLimit != null) {
            String withLimit = delegating.apply("return new $T(" + head
                + ", fetcherErrorLog, fetcherErrorResponse, batchSizeLimit" + outboxArg + ")");
            withVouchedValueLimit = MethodSpec.methodBuilder("withVouchedValueLimit")
                .addModifiers(Modifier.PUBLIC)
                .returns(runtime)
                .addParameter(vouchedValueLimit, "limit")
                .addStatement(withLimit.substring(0, withLimit.length() - 1) + replacingLimit.apply("vouchedValueLimit") + ")",
                    runtime, OBJECTS, "limit")
                .addJavadoc("A copy of this runtime that asks {@code limit}, once per operation, how many distinct\n"
                    + "vouched-for values each vouched-for set, and so each connection key, admits. Without one a set\n"
                    + "admits {@value #DEFAULT_VOUCHED_VALUE_LIMIT}. The copy shares everything else with this runtime;\n"
                    + "this runtime is unchanged.\n"
                    + "@param limit the consumer's limit; must not be {@code null}\n"
                    + "@return a runtime carrying {@code limit}\n")
                .build();
            vouchedValueLimitAccessor = MethodSpec.methodBuilder("vouchedValueLimit")
                .addModifiers(Modifier.PUBLIC)
                .returns(ParameterizedTypeName.get(OPTIONAL, vouchedValueLimit))
                .addStatement("return $T.ofNullable(vouchedValueLimit)", OPTIONAL)
                .addJavadoc("The limit set by {@link #withVouchedValueLimit}, or empty for the default,\n"
                    + "{@value #DEFAULT_VOUCHED_VALUE_LIMIT} values per vouched-for set.\n")
                .build();
        }
        var withConfiguration = MethodSpec.methodBuilder("withConfiguration")
            .addModifiers(Modifier.PUBLIC)
            .returns(runtime)
            .addParameter(CONFIGURATION, "base")
            .addStatement("$T.requireNonNull(base, $S)", OBJECTS, "base")
            .addStatement("$T<$T> owned = new $T<>()", LIST, String.class, ARRAY_LIST);
        for (var value : MintedValue.of(handled)) {
            withConfiguration.beginControlFlow("if ($L)", value.setOnBase)
                .addStatement("owned.add($L)", value.found)
                .endControlFlow();
        }
        withConfiguration.beginControlFlow("if (!owned.isEmpty())")
            .addStatement("throw new $T($S + $T.join($S, owned) + $S)", IllegalArgumentException.class,
                "The base configuration sets what Graphitron sets on every context over a leased connection: ",
                String.class, ", ",
                ". Leave it unset on the base: the connection and the session handle are the lease's, the"
                    + " transaction provider Graphitron's, and the dialect and Settings the lease's or the runtime's.")
            .endControlFlow()
            .addStatement(copying.apply("return new $T(" + constructed + ", base, fetcherErrorLog,"
                + " fetcherErrorResponse, batchSizeLimit" + outboxArg + ")"), runtime)
            .addJavadoc("A copy of this runtime whose contexts over a leased connection are each derived from\n"
                + "{@code base}, so its listeners, converters, providers and data reach every statement\n"
                + "Graphitron runs and every context a service is handed, transactions included. Graphitron\n"
                + "sets what owned connections own on each: the lease's connection, its own transaction\n"
                + "provider, the dialect and {@code Settings} (the lease's, else this runtime's)"
                + (handled ? ", and the lease's\nsession handle" : "") + ". Each context has its own copy of"
                + " the base's data and\n{@code Settings}, so nothing one request changes reaches another."
                + " One base serves every\nrequest. The copy shares everything else with this runtime;"
                + " this runtime is unchanged.\n"
                + "@param base the consumer's jOOQ configuration; must not be {@code null}\n"
                + "@return a runtime deriving every context from {@code base}\n"
                + "@throws IllegalArgumentException if {@code base} sets a connection or a {@code DataSource},\n"
                + "a transaction provider, a dialect other than the runtime's, {@code Settings} other than\n"
                + "jOOQ's defaults or the runtime's" + (handled ? ", or data under the session handle's key" : "")
                + "; the message names each it found\n");
        var configurationAccessor = MethodSpec.methodBuilder("configuration")
            .returns(CONFIGURATION)
            .addStatement("return configuration")
            .addJavadoc("The base the carrier derives every context over a leased connection from.\n")
            .build();
        var fetcherErrorLogAccessor = MethodSpec.methodBuilder("fetcherErrorLog")
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(OPTIONAL, fetcherErrorLog))
            .addStatement("return $T.ofNullable(fetcherErrorLog)", OPTIONAL)
            .addJavadoc("The log set by {@link #withFetcherErrorLog}, or empty for Graphitron's default line.\n")
            .build();
        var fetcherErrorResponseAccessor = MethodSpec.methodBuilder("fetcherErrorResponse")
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(OPTIONAL, fetcherErrorResponse))
            .addStatement("return $T.ofNullable(fetcherErrorResponse)", OPTIONAL)
            .addJavadoc("The response set by {@link #withFetcherErrorResponse}, or empty for Graphitron's\n"
                + "default text.\n")
            .build();

        var defaultFanOutConstructor = multiTenant
            ? takesKeys.apply(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(SQL_DIALECT, "dialect")
                .addParameter(SETTINGS, "settings"))
                .addStatement(delegating.apply("this(dialect, settings,"
                    + " boundedFanOutPool(DEFAULT_FAN_OUT_CONCURRENCY), DEFAULT_FAN_OUT_TIMEOUT)"))
                .addJavadoc("Builds the runtime with the default fan-out configuration.\n"
                    + "@param dialect the jOOQ {@code SQLDialect}; must not be {@code null}\n"
                    + "@param settings the jOOQ {@code Settings}; {@code null} means defaults\n")
                .build()
            : null;

        var cappedConstructor = multiTenant
            ? takesKeys.apply(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(SQL_DIALECT, "dialect")
                .addParameter(SETTINGS, "settings")
                .addParameter(int.class, "fanOutConcurrency")
                .addParameter(DURATION, "fanOutTimeout"))
                .addStatement(delegating.apply("this(dialect, settings, boundedFanOutPool(fanOutConcurrency),"
                    + " fanOutTimeout)"))
                .addJavadoc("Builds the runtime with an explicit fan-out cap and deadline; the runtime owns a\n"
                    + "bounded pool of platform threads sized by the cap. To own threading yourself (e.g.\n"
                    + "virtual threads), use the {@code Executor}-form constructor instead.\n"
                    + "@param dialect the jOOQ {@code SQLDialect}; must not be {@code null}\n"
                    + "@param settings the jOOQ {@code Settings}; {@code null} means defaults\n"
                    + "@param fanOutConcurrency the maximum scatter workers in flight; at least 1\n"
                    + "@param fanOutTimeout the per-scatter deadline; must be positive\n")
                .build()
            : null;

        var constructor = takesKeys.apply(MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(SQL_DIALECT, "dialect"))
            .addStatement(delegating.apply(multiTenant
                ? "this(dialect, null, boundedFanOutPool(DEFAULT_FAN_OUT_CONCURRENCY), DEFAULT_FAN_OUT_TIMEOUT)"
                : "this(dialect, null)"))
            .addJavadoc("Builds the runtime over {@code dialect} with default jOOQ {@code Settings}.\n"
                + "@param dialect the jOOQ {@code SQLDialect}; must not be {@code null}\n")
            .build();

        var boundedFanOutPool = MethodSpec.methodBuilder("boundedFanOutPool")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(EXECUTOR)
            .addParameter(int.class, "fanOutConcurrency")
            .beginControlFlow("if (fanOutConcurrency < 1)")
            .addStatement("throw new $T($S + fanOutConcurrency)", IllegalArgumentException.class,
                "fanOutConcurrency must be at least 1, got: ")
            .endControlFlow()
            .addStatement("$T names = new $T()", ATOMIC_INTEGER, ATOMIC_INTEGER)
            .addCode("return $T.newFixedThreadPool(fanOutConcurrency, task -> {\n", EXECUTORS)
            .addCode("    $T thread = new $T(task, $S + names.incrementAndGet());\n",
                Thread.class, Thread.class, "graphitron-fanout-")
            .addCode("    thread.setDaemon(true);\n")
            .addCode("    return thread;\n")
            .addCode("});\n")
            .addJavadoc("The default scatter executor: a fixed pool of daemon platform threads sized by the\n"
                + "cap (generated output targets Java 17, so no virtual threads here; a consumer on a newer\n"
                + "JVM supplies its own {@code Executor} instead). Daemon threads, so an application\n"
                + "shutdown is never held open by idle fan-out workers.\n")
            .build();
        var fanOutExecutorAccessor = MethodSpec.methodBuilder("fanOutExecutor")
            .addModifiers(Modifier.PUBLIC)
            .returns(EXECUTOR)
            .addStatement("return fanOutExecutor")
            .addJavadoc("The executor scatter workers run on.\n")
            .build();
        var fanOutTimeoutAccessor = MethodSpec.methodBuilder("fanOutTimeout")
            .addModifiers(Modifier.PUBLIC)
            .returns(DURATION)
            .addStatement("return fanOutTimeout")
            .addJavadoc("The per-scatter deadline, enforced by the scatter join.\n")
            .build();

        var dialectAccessor = MethodSpec.methodBuilder("dialect")
            .addModifiers(Modifier.PUBLIC)
            .returns(SQL_DIALECT)
            .addStatement("return dialect")
            .addJavadoc("The jOOQ {@code SQLDialect} contexts over a leased connection render with, unless the\n"
                + "lease names its own.\n")
            .build();
        var settingsAccessor = MethodSpec.methodBuilder("settings")
            .addModifiers(Modifier.PUBLIC)
            .returns(SETTINGS)
            .addStatement("return settings")
            .addJavadoc("The jOOQ {@code Settings} beside {@link #dialect()}; never {@code null}.\n")
            .build();

        var acquire = MethodSpec.methodBuilder("acquire")
            .returns(pinnedConnection)
            .addParameter(connectionKey, "key")
            .addParameter(connectionSource, "source")
            .addStatement("return $T.acquire(source, key, dialect, settings)", pinnedConnection)
            .addJavadoc("Leases the connection for {@code key} from {@code source} and pins it under this\n"
                + "runtime's dialect and settings. The caller releases the returned {@code PinnedConnection}\n"
                + "at most once; the per-operation carrier wired by the execution instrumentation does this,\n"
                + "so consumers register nothing.\n")
            .build();

        var graphQL = ClassName.get("graphql", "GraphQL");
        var graphQLBuilder = ClassName.get("graphql", "GraphQL", "Builder");
        var graphQLSchema = ClassName.get("graphql.schema", "GraphQLSchema");
        var newGraphQL = MethodSpec.methodBuilder("newGraphQL")
            .addModifiers(Modifier.PUBLIC)
            .returns(graphQLBuilder)
            .addParameter(graphQLSchema, "schema")
            .addStatement("return $T.newGraphQL(schema).instrumentation(new $T(this))", graphQL, instrumentation)
            .addJavadoc("Builds a {@link graphql.GraphQL.Builder} over {@code schema} with the connection-lifecycle\n"
                + "instrumentation already attached: every operation leases connections from the request's\n"
                + "connection source on first demand, runs each top-level mutation field in one transaction (queries in autocommit),\n"
                + "and releases at completion, with no registration by the consumer. This is the owned-connection engine assembly; pair it with\n"
                + "{@code Graphitron.buildSchema(...)}: {@code var engine = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();}.\n"
                + "\n"
                + "<p>A later {@code .instrumentation(other)} on the returned builder replaces the attached\n"
                + "instrumentation, after which nothing is pinned or mounted; to add your own (for example\n"
                + "OpenTelemetry) use {@link #newGraphQL(graphql.schema.GraphQLSchema, graphql.execution.instrumentation.Instrumentation...)},\n"
                + "which keeps graphitron's first in the chain. Keep graphql-java's\n"
                + "serial mutation strategy: a {@code .mutationExecutionStrategy(...)} that is not an\n"
                + "{@code AsyncSerialExecutionStrategy} is refused when a mutation starts, since each\n"
                + "top-level mutation field settles its transaction when the next one starts.\n"
                + "\n<p>When the request's connection source fails to lease a connection, {@code execute}\n"
                + "throws {@code AcquisitionFailedException} in place of a result, with the source's exception\n"
                + "as its cause.\n"
                + "\n"
                + "<p>The escape-hatch engine ({@code Graphitron.newGraphQL()}) attaches no instrumentation;\n"
                + "there the caller owns the {@code DSLContext}, transactions, and identity.\n"
                + "@param schema the {@link graphql.schema.GraphQLSchema} from {@code Graphitron.buildSchema(...)}\n"
                + "@return a builder with the owned-connection instrumentation attached, ready for {@code .build()}\n")
            .build();

        var instrumentationType = ClassName.get("graphql.execution.instrumentation", "Instrumentation");
        var chainedInstrumentation = ClassName.get("graphql.execution.instrumentation", "ChainedInstrumentation");
        var newGraphQLWithInstrumentations = MethodSpec.methodBuilder("newGraphQL")
            .addModifiers(Modifier.PUBLIC)
            .varargs()
            .returns(graphQLBuilder)
            .addParameter(graphQLSchema, "schema")
            .addParameter(ArrayTypeName.of(instrumentationType), "instrumentations")
            .addStatement("$T.requireNonNull(instrumentations, $S)", OBJECTS, "instrumentations")
            .addStatement("$T<$T> chain = new $T<>()", ClassName.get("java.util", "List"), instrumentationType,
                ClassName.get("java.util", "ArrayList"))
            .addStatement("chain.add(new $T(this))", instrumentation)
            .beginControlFlow("for ($T instrumentation : instrumentations)", instrumentationType)
            .addStatement("chain.add($T.requireNonNull(instrumentation, $S))", OBJECTS, "instrumentation")
            .endControlFlow()
            .addStatement("return $T.newGraphQL(schema).instrumentation(new $T(chain))", graphQL, chainedInstrumentation)
            .addJavadoc("Like {@link #newGraphQL(graphql.schema.GraphQLSchema)}, with {@code instrumentations}\n"
                + "(for example OpenTelemetry) chained after the connection-lifecycle instrumentation, in the\n"
                + "order given, so adding one never removes connection handling and the consumer names\n"
                + "no chained instrumentation of their own. With none it is the one-argument form.\n"
                + "\n"
                + "<p>A later {@code .instrumentation(other)} on the returned builder still replaces the whole\n"
                + "chain, graphitron's included, after which nothing is pinned or mounted; pass instrumentations\n"
                + "here rather than setting them on the builder.\n"
                + "@param schema the {@link graphql.schema.GraphQLSchema} from {@code Graphitron.buildSchema(...)}\n"
                + "@param instrumentations further instrumentations, run after graphitron's; none may be {@code null}\n"
                + "@return a builder with the owned-connection instrumentation attached first, ready for {@code .build()}\n")
            .build();

        var builder = TypeSpec.classBuilder(RUNTIME_CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Application-scoped runtime that owns the connection lifecycle: built once at wiring\n"
                + "time via {@code Graphitron.runtime(dialect)}, it leases each request's connections from the\n"
                + "request's {@code ConnectionSource} on first demand, demarcates one transaction per\n"
                + "top-level mutation field (via the instrumentation {@link #newGraphQL} attaches), and\n"
                + "releases every lease at most once. Holds no per-request state and no connection. The\n"
                + "callbacks it holds are the consumer's application-scoped {@code FetcherErrorLog}\n"
                + "({@link #withFetcherErrorLog}), {@code FetcherErrorResponse}\n"
                + "({@link #withFetcherErrorResponse}) and {@code BatchSizeLimit}\n"
                + "({@link #withBatchSizeLimit}); beside them it holds the jOOQ configuration every context over\n"
                + "a leased connection is derived from ({@link #withConfiguration}).\n");
        if (multiTenant) {
            builder.addField(defaultFanOutConcurrencyField)
                .addField(defaultFanOutTimeoutField);
        }
        builder.addField(dialectField)
            .addField(settingsField);
        if (multiTenant) {
            builder.addField(fanOutExecutorField)
                .addField(fanOutTimeoutField);
        }
        builder.addField(configurationField)
            .addField(fetcherErrorLogField)
            .addField(fetcherErrorResponseField)
            .addField(batchSizeLimitField);
        if (failureMessages) {
            addOutboxAcquisition(builder, runtime, multiTenant, copying);
        }
        if (voucherKeys != null) {
            builder.addField(FieldSpec.builder(voucherKeys, "voucherKeys", Modifier.PRIVATE, Modifier.FINAL)
                    .addJavadoc("The keys this subgraph signs and verifies vouchers with; every constructor takes\n"
                        + "them, so a build that vouches has no runtime without them.\n")
                    .build())
                .addMethod(MethodSpec.methodBuilder("voucherKeys")
                    .addModifiers(Modifier.PUBLIC)
                    .returns(voucherKeys)
                    .addStatement("return voucherKeys")
                    .addJavadoc("The keys vouchers are signed and verified with.\n")
                    .build());
        }
        if (vouchedValueLimit != null) {
            builder.addField(FieldSpec.builder(int.class, "DEFAULT_VOUCHED_VALUE_LIMIT",
                        Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .initializer("$L", DEFAULT_VOUCHED_VALUE_LIMIT)
                    .addJavadoc("The most distinct vouched-for values one vouched-for set admits without a\n"
                        + "{@code VouchedValueLimit}, or where the one given throws: sized to a list or a page,\n"
                        + "since a voucher per row presents one value per row.\n")
                    .build())
                .addField(FieldSpec.builder(vouchedValueLimit, "vouchedValueLimit", Modifier.PRIVATE, Modifier.FINAL)
                    .addJavadoc("The consumer's cap on each vouched-for set, or {@code null} for\n"
                        + "{@link #DEFAULT_VOUCHED_VALUE_LIMIT}. Set by {@link #withVouchedValueLimit}.\n")
                    .build());
        }
        builder.addMethod(canonicalConstructor)
            .addMethod(copyConstructor);
        if (multiTenant) {
            builder.addMethod(defaultFanOutConstructor)
                .addMethod(cappedConstructor);
        }
        builder.addMethod(constructor)
            .addMethod(dialectAccessor)
            .addMethod(settingsAccessor)
            .addMethod(acquire)
            .addMethod(newGraphQL)
            .addMethod(newGraphQLWithInstrumentations)
            .addMethod(withConfiguration.build())
            .addMethod(configurationAccessor)
            .addMethod(withFetcherErrorLog)
            .addMethod(fetcherErrorLogAccessor)
            .addMethod(withFetcherErrorResponse)
            .addMethod(fetcherErrorResponseAccessor)
            .addMethod(withBatchSizeLimit)
            .addMethod(batchSizeLimitAccessor);
        if (vouchedValueLimit != null) {
            builder.addMethod(withVouchedValueLimit)
                .addMethod(vouchedValueLimitAccessor);
        }
        String delegatedHead = delegating.apply("return new $T(" + head
            + ", fetcherErrorLog, fetcherErrorResponse, batchSizeLimit" + outboxArg + ")");
        String withKeyLimit = delegatedHead.substring(0, delegatedHead.length() - 1);
        if (representationLimit != null) {
            addKeyLimit(builder, runtime, representationLimit, "representationLimit", "withRepresentationLimit",
                no.sikt.graphitron.emit.KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT_FIELD,
                no.sikt.graphitron.emit.KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT,
                "representations one request may give {@code _entities}, summed over the operation",
                withKeyLimit + replacingLimit.apply("representationLimit") + ")");
        }
        if (nodeIdLimit != null) {
            addKeyLimit(builder, runtime, nodeIdLimit, "nodeIdLimit", "withNodeIdLimit",
                no.sikt.graphitron.emit.KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT_FIELD,
                no.sikt.graphitron.emit.KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT,
                "ids one request may give the plural {@code Node} root field, summed over the operation",
                withKeyLimit + replacingLimit.apply("nodeIdLimit") + ")");
        }
        if (multiTenant) {
            builder.addMethod(fanOutExecutorAccessor)
                .addMethod(fanOutTimeoutAccessor)
                .addMethod(boundedFanOutPool);
        }
        return builder.build();
    }

    /**
     * One limit on the keys a lookup is given: its default, the field holding the consumer's hook,
     * the wither setting it and the accessor the instrumentation publishes it through.
     */
    private static void addKeyLimit(TypeSpec.Builder builder, ClassName runtime, ClassName hook, String field,
                                    String wither, String defaultField, int defaultValue, String what,
                                    String copyStatement) {
        builder.addField(FieldSpec.builder(int.class, defaultField, Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$L", defaultValue)
                .addJavadoc("The most " + what + ", without a {@code $L}, or where the one\n"
                    + "given throws.\n", hook.simpleName())
                .build())
            .addField(FieldSpec.builder(hook, field, Modifier.PRIVATE, Modifier.FINAL)
                .addJavadoc("The consumer's limit, or {@code null} for {@link #$L}. Set by {@link #$L}.\n",
                    defaultField, wither)
                .build())
            .addMethod(MethodSpec.methodBuilder(wither)
                .addModifiers(Modifier.PUBLIC)
                .returns(runtime)
                .addParameter(hook, "limit")
                .addStatement(copyStatement, runtime, OBJECTS, "limit")
                .addJavadoc("A copy of this runtime that asks {@code limit}, once per operation, how many\n"
                    + what + ". A field past it answers {@code null} with one\n"
                    + "client error, before any of its keys is read. Without one the limit is {@value #$L}.\n"
                    + "The copy shares everything else with this runtime; this runtime is unchanged.\n"
                    + "@param limit the consumer's limit; must not be {@code null}\n"
                    + "@return a runtime carrying {@code limit}\n", defaultField)
                .build())
            .addMethod(MethodSpec.methodBuilder(field)
                .addModifiers(Modifier.PUBLIC)
                .returns(ParameterizedTypeName.get(OPTIONAL, hook))
                .addStatement("return $T.ofNullable($L)", OPTIONAL, field)
                .addJavadoc("The limit set by {@link #$L}, or empty for {@value #$L}.\n", wither, defaultField)
                .build());
    }

    /**
     * The runtime's members for a graph with {@code @outbox(on: ERROR)} messages: the bound on the
     * fresh connection such a message may be written on ({@code outboxAcquisitionTimeout}, with its
     * default, wither and accessor), and the executor that acquisition runs on: the scatter executor
     * in a multi-tenant build, which already exists there, and otherwise a small fixed pool of daemon
     * threads created on first use, as the default scatter pool is, and never shut down, since the
     * runtime has no lifecycle and an idle daemon thread holds no application open.
     */
    private static void addOutboxAcquisition(TypeSpec.Builder builder, ClassName runtime, boolean multiTenant,
                                             java.util.function.UnaryOperator<String> delegating) {
        builder.addField(FieldSpec.builder(DURATION, "DEFAULT_OUTBOX_ACQUISITION_TIMEOUT",
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$T.ofSeconds(5)", DURATION)
                .addJavadoc("Default bound on acquiring a fresh connection for a mutation field's\n"
                    + "{@code @outbox(on: ERROR)} messages.\n")
                .build())
            .addField(FieldSpec.builder(DURATION, "outboxAcquisitionTimeout", Modifier.PRIVATE, Modifier.FINAL)
                .addJavadoc("How long settle waits for a fresh connection to write a field's failure messages on,\n"
                    + "when the field's transaction cost it its own; set by {@link #withOutboxAcquisitionTimeout}.\n")
                .build());
        String fanOut = multiTenant ? ", fanOutExecutor, fanOutTimeout" : "";
        builder.addMethod(MethodSpec.methodBuilder("withOutboxAcquisitionTimeout")
                .addModifiers(Modifier.PUBLIC)
                .returns(runtime)
                .addParameter(DURATION, "timeout")
                .addStatement("$T.requireNonNull(timeout, $S)", OBJECTS, "timeout")
                .beginControlFlow("if (timeout.isZero() || timeout.isNegative())")
                .addStatement("throw new $T($S + timeout)", IllegalArgumentException.class,
                    "outboxAcquisitionTimeout must be positive, got: ")
                .endControlFlow()
                .addStatement(delegating.apply("return new $T(dialect, settings" + fanOut
                    + ", configuration, fetcherErrorLog, fetcherErrorResponse, batchSizeLimit, timeout)"), runtime)
                .addJavadoc("A copy of this runtime that waits at most {@code timeout} for a fresh connection to\n"
                    + "write a mutation field's {@code @outbox(on: ERROR)} messages on, when the field's\n"
                    + "transaction cost it its own (a tenant that timed out, or a session the database ended\n"
                    + "over the transaction). Past it the messages are not written and the loss is logged; the\n"
                    + "next field is never held longer. Five seconds by default. The copy shares everything\n"
                    + "else with this runtime; this runtime is unchanged.\n"
                    + "@param timeout the bound; must be positive\n"
                    + "@return a runtime carrying {@code timeout}\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("outboxAcquisitionTimeout")
                .addModifiers(Modifier.PUBLIC)
                .returns(DURATION)
                .addStatement("return outboxAcquisitionTimeout")
                .addJavadoc("The bound set by {@link #withOutboxAcquisitionTimeout}, five seconds by default.\n")
                .build());
        var outboxExecutor = MethodSpec.methodBuilder("outboxExecutor")
            .addModifiers(Modifier.PUBLIC)
            .returns(EXECUTOR)
            .addJavadoc("The executor a fresh connection for a mutation field's {@code @outbox(on: ERROR)}\n"
                + "messages is acquired on"
                + (multiTenant ? ": the scatter executor.\n"
                    : ": a small pool of daemon threads, created on first use and\nshared by every runtime.\n"));
        if (multiTenant) {
            builder.addMethod(outboxExecutor.addStatement("return fanOutExecutor").build());
            return;
        }
        var pool = ClassName.get(runtime.packageName(), runtime.simpleName(), "OutboxAcquisitionPool");
        builder.addMethod(outboxExecutor.addStatement("return $T.EXECUTOR", pool).build());
        builder.addType(TypeSpec.classBuilder("OutboxAcquisitionPool")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("Holds the outbox acquisition pool, created when the class is first used: a fixed pool of\n"
                + "daemon platform threads, never shut down.\n")
            .addField(FieldSpec.builder(EXECUTOR, "EXECUTOR", Modifier.STATIC, Modifier.FINAL)
                .initializer(CodeBlock.builder()
                    .add("$T.newFixedThreadPool(4, task -> {\n", EXECUTORS).indent()
                    .addStatement("$T thread = new $T(task, $S)", Thread.class, Thread.class, "graphitron-outbox-acquisition")
                    .addStatement("thread.setDaemon(true)")
                    .addStatement("return thread")
                    .unindent().add("})")
                    .build())
                .build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .build());
    }

    /**
     * The message {@code entryFor} refuses with once the carrier is closed: before pinning
     * ({@code pinned} false) or for a pin that completed after release ({@code pinned} true). It
     * names a routed key's tenant and says nothing of the default source's empty key.
     */
    private static CodeBlock closedRefusal(boolean multiTenant, boolean pinned) {
        // The carrier is keyed by the ConnectionKey; in a build whose key has a tenant part its message
        // names the tenant as the Optional key it replaced did. A key with no tenant part has nothing
        // to name, and a vouched-for value is never named.
        if (!multiTenant) {
            return CodeBlock.of("$S", "A connection was requested after the operation had released its connections.");
        }
        String tenant = "key.tenant()";
        if (pinned) {
            return CodeBlock.of("$S + $L + $S", "Key '", tenant,
                "' was pinned after the operation completed.");
        }
        return CodeBlock.of("$S + $L.map(k -> $S + k + $S).orElse($S) + $S", "A connection", tenant,
            " for tenant '", "'", "", " was requested after the operation had released its connections.");
    }

    /**
     * The per-operation connection carrier, unified across both topologies with single-tenant as
     * the one-key case: one entry per <em>distinct</em> key within an operation, keyed by the
     * generated {@code ConnectionKey} in a build that writes the {@code localContext} slot, its empty
     * tenant the default source, and by {@code Optional<tenantKey>} with {@code Optional.empty()} as
     * the default source in one that does not (either is a non-null value, which is what sidesteps
     * {@code ConcurrentHashMap}'s no-null-keys rule).
     * An entry holds the key's pinned connection and its provider-bound {@code DSLContext}
     * together, minted inside the one {@code computeIfAbsent} and discarded together at release:
     * one cached {@code DSLContext} per key is one transaction provider per pinned connection,
     * so the provider's scope stack is the only record of open transactions on that connection, and the
     * mount's handle (written once to the entry's {@code Configuration}) lives and dies with the
     * connection it describes.
     *
     * <p>Acquisition is lazy on every path: {@code dslFor(key)} / {@code dslDefault()} pin and
     * mount on first demand and reuse thereafter, so an operation that touches no database never
     * pins and never mounts. {@code releaseAll()} releases every entry on every completion path,
     * per-connection discard on unmount failure, idempotent. Release closes the carrier: any
     * acquisition after that point is refused, in both topologies, and a pin that was in flight
     * when the carrier closed is aborted rather than handed out or leaked.
     *
     * <p>The binding of a context to its connection and transaction provider lives here,
     * single-sourced in the carrier's {@code mint}, which {@code entryFor} and the write of a
     * field's failure messages on a fresh connection both call, so
     * the many per-field routing sites consume {@code dslFor(key)} / {@code getDslContext(env)}
     * and never re-emit the binding (only <em>which key</em> and <em>where it routes</em> are
     * schema-shaped). The payload is retained once, by this carrier: lazy acquisition means any
     * fetcher may trigger the mount for a key, so the carrier holds the payload contextArguments
     * for the life of the request and hands them to {@code acquire} on each mint.
     */
    private static TypeSpec ownedConnections(ClassName self, ClassName runtime, ClassName pinnedConnection,
                                              ClassName provider, ClassName commitPolicy, TypeName tenantKey,
                                              boolean multiTenant, SessionIdentityRows identity,
                                              CodeBlock tenantColumn,
                                              ClassName errorRouter, ClassName columnValues,
                                              ClassName acquisitionFailed, ClassName keyNotPermitted,
                                              ClassName connectionSource, TypeName keyType,
                                              ClassName connectionKey, boolean failureMessages,
                                              ClassName requestRejected, boolean accepts,
                                              ClassName voucherCodec, ClassName vouchedValueLimit,
                                              FanOutLeases leases) {
        TypeName handleType = identity.handleType().orElse(null);
        boolean handled = handleType != null;
        var clientException = ClassName.get(self.packageName(),
            no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.CLASS_NAME);
        var entryType = self.nestedClass("Entry");
        var entryMapType = ParameterizedTypeName.get(MAP, keyType, entryType);

        var runtimeField = FieldSpec.builder(runtime, "runtime", Modifier.PRIVATE, Modifier.FINAL).build();
        var policyField = FieldSpec.builder(commitPolicy, "commitPolicy", Modifier.PRIVATE, Modifier.FINAL).build();
        var entriesField = FieldSpec.builder(entryMapType, "entries", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", CONCURRENT_HASH_MAP)
            .addJavadoc("Concurrent in both topologies, with per-key single acquisition\n"
                + "({@code computeIfAbsent}, the only minting mechanism in the carrier): "
                + (multiTenant
                    ? "under fan-out,\nscatter partitions distinct keys one worker each but nothing"
                        + " structural prevents a\nworker and the dispatch thread racing the same key,"
                        + " so one-pin-per-key is this map's\ncontract, not an accident of the callers"
                    : "under lazy\nacquisition, serial dispatch is an execution-strategy assumption"
                        + " rather than a\nstructural guarantee, and the concurrent map is cheaper than"
                        + " defending it")
                + ".\n")
            .build();
        var slotType = self.nestedClass(SLOT_CLASS_NAME);
        var stragglersField = FieldSpec.builder(ParameterizedTypeName.get(SET, entryType), "stragglers",
                Modifier.PRIVATE, Modifier.FINAL)
            .initializer("$T.newKeySet()", CONCURRENT_HASH_MAP)
            .addJavadoc("The entries whose scatter worker missed the join deadline, out of {@link #entries} and\n"
                + "still owing an abort. A {@code TimedOut} outcome means the join stopped waiting, not that\n"
                + "the worker stopped working, so such a connection may still be executing: its worker\n"
                + "aborts it when it returns, and {@link #releaseAll} aborts any still here, its connection\n"
                + "aborted before the pool is told. What marks an entry timed out is its own flag, not this set.\n")
            .build();
        var releaseFailuresField = FieldSpec.builder(
                ParameterizedTypeName.get(ClassName.get("java.util", "Queue"), ClassName.get(RuntimeException.class)),
                "releaseFailures", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", ClassName.get("java.util.concurrent", "ConcurrentLinkedQueue"))
            .addJavadoc("What a scatter worker's release of its own connection threw, held for\n"
                + "{@link #releaseAll} to surface with its own.\n")
            .build();
        var readersField = coordinateSet(FAN_OUT_READERS, leases.readers(),
            "The producers that run on the key their parent row hands down, by object type and field:\n"
                + "selected below a fanned field, one reads on a tenant's connection after the scatter.\n");
        var mintersField = coordinateSet(FAN_OUT_MINTERS, leases.minters(),
            "The producers whose rows carry a key of their own, by object type and field: what is\n"
                + "selected below one runs on its key, not a fanned field's.\n");
        var acquisitionFailureField = FieldSpec.builder(ParameterizedTypeName.get(ATOMIC_REFERENCE, requestRejected),
                "firstRejection", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", ATOMIC_REFERENCE)
            .addJavadoc("The operation's first request rejection, set once ({@code compareAndSet}, so concurrent\n"
                + "rejections resolve to one winner): a failed acquisition or a failed voucher check. Once it\n"
                + "is set the carrier acquires nothing more: every later acquisition\n"
                + "on any key rethrows it rather than asking the source again, and the request is rejected as\n"
                + "a whole.\n")
            .build();
        var capField = FieldSpec.builder(int.class, "vouchedValueCap", Modifier.PRIVATE)
            .initializer("-1")
            .addJavadoc("The most distinct vouched-for values this operation admits, asked of the runtime's\n"
                + "{@code VouchedValueLimit} at the first admission and held for the operation; {@code -1}\n"
                + "until then. Guarded by this carrier's lock.\n")
            .build();
        var vouchedSetType = self.nestedClass(VOUCHED_SET_CLASS_NAME);
        var anyVouchedSet = ParameterizedTypeName.get(vouchedSetType, WildcardTypeName.subtypeOf(Object.class));
        var openSetSlotType = self.nestedClass(OPEN_SET_SLOT_CLASS_NAME);
        var openSetsField = FieldSpec.builder(ParameterizedTypeName.get(MAP, openSetSlotType, anyVouchedSet),
                "vouchedSetsByLaneAndType", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", HASH_MAP)
            .addJavadoc("Each root field's current vouched-for set per accepting type, by the field's result key\n"
                + "and the type's name, so two aliased {@code _entities} fields admit into sets of their own,\n"
                + "and so do two accepting types under one field. Guarded by this carrier's lock.\n")
            .build();
        var setsByEnvField = FieldSpec.builder(ParameterizedTypeName.get(MAP, DATA_FETCHING_ENVIRONMENT, anyVouchedSet),
                "vouchedSetsByEnv", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", ClassName.get("java.util", "IdentityHashMap"))
            .addJavadoc("The set each admitting fetcher's value joined, by its environment, which a batch is handed\n"
                + "as its first key's context ({@link #closeVouchedAdmittedBy}). Guarded by this carrier's lock.\n")
            .build();
        var setIndexField = FieldSpec.builder(int.class, "nextVouchedSetIndex", Modifier.PRIVATE)
            .addJavadoc("The number the next vouched-for set is given, for the loader names of its batches.\n"
                + "Guarded by this carrier's lock.\n")
            .build();
        var vouchedKeysField = FieldSpec.builder(ParameterizedTypeName.get(SET, keyType), "vouchedKeys",
                Modifier.PRIVATE, Modifier.FINAL)
            .initializer("$T.newKeySet()", CONCURRENT_HASH_MAP)
            .addJavadoc("Every vouched key a set of this operation closed into, in any order: the keys of an\n"
                + "accepting type's arm acquisition admits. Written under this carrier's lock; read by\n"
                + "acquisition without it.\n")
            .build();
        var keyIndexesField = FieldSpec.builder(ParameterizedTypeName.get(MAP, keyType, ClassName.get(Integer.class)),
                "keyIndexes", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", CONCURRENT_HASH_MAP)
            .addJavadoc("Each distinct key this request named a loader by, numbered in order of first use: the\n"
                + "loader name's key segment, so a key's parts never reach a name.\n")
            .build();
        var sourceField = FieldSpec.builder(connectionSource, SOURCE_SLOT, Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("The request's connection source, held for the life of the request: any fetcher may\n"
                + "trigger the first acquisition for a key.\n")
            .build();
        var closedField = FieldSpec.builder(boolean.class, "closed", Modifier.PRIVATE, Modifier.VOLATILE)
            .addJavadoc("Set by {@link #releaseAll} before draining. An acquisition that starts after it is set\n"
                + "is refused before taking a connection; one whose pin completes after it is set aborts\n"
                + "its own connection instead of leaking it into an operation that has already released.\n")
            .build();
        var scatterWorkerMarkerField = FieldSpec.builder(
                ParameterizedTypeName.get(THREAD_LOCAL, ClassName.get(Boolean.class)), "SCATTER_WORKER",
                Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("new $T<>()", THREAD_LOCAL)
            .addJavadoc("Marks scatter worker threads for the re-entrancy guard: a {@code perTenant} body\n"
                + "calling {@link #scatter} would make a bounded pool wait on itself and deadlock, so the\n"
                + "violation throws immediately instead.\n")
            .build();

        var refusedField = FieldSpec.builder(ParameterizedTypeName.get(MAP, keyType, ClassName.get(String.class)),
                "refusedKeys", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", CONCURRENT_HASH_MAP)
            .addJavadoc("The keys the source refused in this request, each with the refusal's message. A refused\n"
                + "key is answered from here with the same client error, so the source is never asked twice\n"
                + "for one key in one request.\n")
            .build();
        var domainField = FieldSpec.builder(ParameterizedTypeName.get(LIST, tenantKey), "domain",
                Modifier.PRIVATE, Modifier.VOLATILE)
            .addJavadoc("The request's fan-out domain, read from the source's {@code tenants()} on the first\n"
                + "fan-out and kept for the rest of the request; {@code null} until then.\n")
            .build();
        var constructorBuilder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(runtime, "runtime")
            .addParameter(commitPolicy, "commitPolicy");
        constructorBuilder.addParameter(connectionSource, SOURCE_SLOT);
        constructorBuilder
            .addStatement("this.runtime = runtime")
            .addStatement("this.commitPolicy = commitPolicy");
        constructorBuilder.addStatement("this.$L = $T.requireNonNull($L, $S)", SOURCE_SLOT, OBJECTS, SOURCE_SLOT,
            SOURCE_SLOT);
        var constructor = constructorBuilder
            .addJavadoc((multiTenant
                ? "Builds a per-operation carrier over {@code runtime} for one request. One instance per\n"
                    + "operation. Concurrency is confined to {@link #scatter}'s bounded workers, each owning\n"
                    + "one keyed connection single-threaded through {@link #dslFor}, with the dispatch thread\n"
                    + "blocked on the join for the scatter's whole duration; every other access runs serially\n"
                    + "on the dispatch thread. Which tenants a request may reach is the source's to say: it\n"
                    + "names the fan-out domain in {@code tenants()} and refuses a key from {@code acquire}.\n"
                : "Builds a per-operation carrier over {@code runtime} for one request. One instance per\n"
                    + "operation; entries are pinned on first demand.\n")
                + "{@code source} is the request's connection source, held for the life of the request:\n"
                + "any fetcher may trigger the first acquisition for a key.\n")
            .build();

        String acquisition = "runtime.acquire(k, " + SOURCE_SLOT + ")";

        var entryForBuilder = MethodSpec.methodBuilder("entryFor")
            .addModifiers(Modifier.PRIVATE)
            .returns(entryType)
            .addParameter(keyType, "key")
            .addException(SQL_EXCEPTION);
        if (multiTenant) {
            entryForBuilder.addParameter(slotType, "slot")
                .beginControlFlow("if (slot != null && slot.state.get() == $T.TIMED_OUT)", slotType)
                .addComment("The join timed the worker out before it resolved: it acquires nothing, so no")
                .addComment("connection is pinned that nothing reads.")
                .addStatement("return null")
                .endControlFlow();
        }
        var brokenMessage = MutationFieldScopeEmitter.brokenKeyRefusalMessage();
        entryForBuilder
            .beginControlFlow("if (brokenKeys.contains(key))")
            .addStatement("throw new $T($S + key + $S)", IllegalStateException.class,
                brokenMessage.get(0), brokenMessage.get(1))
            .endControlFlow();
        entryForBuilder
            .addComment("A key the source refused earlier in this request answers with the same client error;")
            .addComment("the source is never asked twice for one key. Every keyed acquisition funnels through")
            .addComment("here, so the memory holds for every caller.")
            .addStatement("$T refusal = refusedKeys.get(key)", String.class)
            .beginControlFlow("if (refusal != null)")
            .addStatement("throw new $T(refusal)", clientException)
            .endControlFlow();
        entryForBuilder
            .addComment("A request rejection is remembered for the operation: once there is one, the carrier")
            .addComment("acquires nothing more and answers every later acquisition with it, after the")
            .addComment("remembered refusals above so their order is unchanged.")
            .addStatement("$T rejected = firstRejection.get()", requestRejected)
            .beginControlFlow("if (rejected != null)")
            .addStatement("throw rejected")
            .endControlFlow();
        if (accepts) {
            entryForBuilder
                .addComment("One vouched connection per vouched-for set, for every value it admitted. A set is closed")
                .addComment("into its vouched key before anything loads under it, and nothing else builds a key with")
                .addComment("vouched-for parts, so any other one here is a generator fault, not a request to refuse.")
                .beginControlFlow("if (!(key instanceof $T) && !vouchedKeys.contains(key))",
                    connectionKey.nestedClass(ConnectionKeyShape.OWN_CLASS_NAME))
                .addStatement("throw new $T($S)", IllegalStateException.class,
                    "A key with vouched-for parts reached acquisition without being a vouched key of the operation")
                .endControlFlow();
        }
        entryForBuilder
            .beginControlFlow("if (closed)")
            .addComment("The operation already released its connections. Refuse before borrowing: nothing")
            .addComment("would ever release a connection pinned now. This saves the borrow; the check after")
            .addComment("the pin below is the guard, since it also sees a pin that started before release.")
            .addStatement("throw new $T($L)", IllegalStateException.class, closedRefusal(multiTenant, false))
            .endControlFlow()
            .addStatement("$T entry", entryType)
            .beginControlFlow("try")
            .addComment("Per-key single acquisition: exactly one pin per key, the map's one minting")
            .addComment("mechanism. The whole entry is minted here: lease the key's connection from the")
            .addComment("request's source and mint its DSLContext with one transaction provider (one per")
            .addComment("pinned connection, so its scope stack is the only record of open transactions on")
            .addComment("that connection). jOOQ's single-connection provider treats release as a no-op, so")
            .addComment("the runtime keeps sole ownership of close/discard.")
            .addCode("entry = entries.computeIfAbsent(key, k -> {\n")
            .addCode("    $T pinned = $L;\n", pinnedConnection, acquisition)
            .addCode("    $T provider = new $T(pinned.connection(), commitPolicy, this::warnAutocommitWrite,\n"
                + "        $T::runAfterCommit);\n", provider, provider, self)
            .addCode("    $T dsl = mint(pinned, provider);\n", DSL_CONTEXT);
        if (multiTenant) {
            entryForBuilder
                .addCode("    $T minted = new Entry(pinned, dsl, provider, slot);\n", entryType)
                .addCode("    if (slot != null && !slot.bind(minted)) {\n")
                .addCode("        // The join timed the worker out while it pinned: nothing records the connection,\n")
                .addCode("        // so a later ask of the key mints its own.\n")
                .addCode("        pinned.abort();\n")
                .addCode("        return null;\n")
                .addCode("    }\n")
                .addCode("    return minted;\n");
        } else {
            entryForBuilder.addCode("    return new Entry(pinned, dsl, provider);\n");
        }
        entryForBuilder
            .addCode("});\n")
            .nextControlFlow("catch ($T refused)", keyNotPermitted)
            .addComment("The source refused the key: the field that asked answers with an error, and the rest")
            .addComment("of the request runs. Remember the refusal, so a later ask of the key answers the same.")
            .addStatement("$T message = refused.getMessage()", String.class)
            .addStatement("refusedKeys.putIfAbsent(key, message == null ? $S : message)",
                "This request may not use that connection.")
            .addStatement("throw new $T(refusedKeys.get(key))", clientException)
            .nextControlFlow("catch ($T e)", acquisitionFailed)
            .addStatement("throw reject(e)")
            .endControlFlow();
        if (multiTenant) {
            entryForBuilder
                .beginControlFlow("if (entry == null)")
                .addComment("Only a worker the join timed out while it pinned gets none.")
                .addStatement("return null")
                .endControlFlow();
        }
        entryForBuilder
            .beginControlFlow("if (closed)")
            .addComment("The operation released while the pin was in flight; never hand out a connection the")
            .addComment("release path can no longer own.")
            .addComment("The entry was published before closed was read, and releaseAll sets closed before it")
            .addComment("drains, so either the drain removed and released this entry or the remove below wins")
            .addComment("it. Abort rather than release: another caller may hold the same entry and be running")
            .addComment("a statement on it.")
            .beginControlFlow("if (entries.remove(key, entry))")
            .addStatement("entry.pinned.abort()")
            .endControlFlow()
            .addStatement("throw new $T($L)", IllegalStateException.class, closedRefusal(multiTenant, true))
            .endControlFlow();
        if (multiTenant) {
            entryForBuilder
                .beginControlFlow("if (slot != null && entry.mintedBy != slot && !slot.bind(entry))")
                .addComment("The entry was there before the scatter, and the join timed the worker out before")
                .addComment("it bound to it: the worker runs nothing on it.")
                .addStatement("return null")
                .endControlFlow();
        }
        var entryFor = entryForBuilder
            .addStatement("return entry")
            .addJavadoc("Resolves (minting on first demand) the carrier entry for {@code key}, leasing its\n"
                + "connection from the request's source. A key the source refuses answers with a client error,\n"
                + "and the refusal is remembered, so the source is never asked for that key again in this\n"
                + "request; any other failure to lease is remembered and rejects the request, and once the\n"
                + "request is rejected nothing more is acquired. Every keyed acquisition in the carrier\n"
                + "resolves through this method.\n"
                + (multiTenant
                    ? "<p>A scatter worker passes its {@code slot}, which the entry it runs on is bound to, minted\n"
                        + "or found; it gets {@code null} where the join timed it out before it bound, and then\n"
                        + "runs nothing. Every other caller passes {@code null}.\n"
                    : ""))
            .build();
        var mintBuilder = MethodSpec.methodBuilder("mint")
            .addModifiers(Modifier.PRIVATE)
            .returns(DSL_CONTEXT)
            .addParameter(pinnedConnection, "pinned")
            .addParameter(provider, "provider")
            .addStatement("$T configuration = runtime.configuration().derive()", CONFIGURATION);
        for (var value : MintedValue.of(handled)) {
            mintBuilder.addCode(value.mint);
        }
        var mint = mintBuilder
            .addStatement("return $T.using(configuration)", DSL)
            .addJavadoc("The context over {@code pinned}: derived from the runtime's base configuration, with\n"
                + "what owned connections own set on it, the lease's connection, its dialect and\n"
                + "{@code Settings} (the lease's, else the runtime's), {@code provider} as its transaction\n"
                + "provider" + (handled ? ", and the lease's session handle in its data" : "") + ". The\n"
                + "runtime refuses a base that sets any of these, so nothing here replaces the consumer's;\n"
                + "the base's listeners, converters, providers and data are on the context as the base has\n"
                + "them, the data and {@code Settings} as this context's own copies. Every context the\n"
                + "carrier creates over a leased connection is minted here.\n")
            .build();
        var entryForKey = MethodSpec.methodBuilder("entryFor")
            .addModifiers(Modifier.PRIVATE)
            .returns(entryType)
            .addParameter(keyType, "key")
            .addException(SQL_EXCEPTION)
            .addStatement("return entryFor(key, null)")
            .addJavadoc("Resolves {@code key}'s entry for a caller that is no scatter worker.\n")
            .build();

        var reject = MethodSpec.methodBuilder("reject")
            .addModifiers(Modifier.PUBLIC)
            .returns(requestRejected)
            .addParameter(requestRejected, "rejection")
            .addStatement("firstRejection.compareAndSet(null, $T.requireNonNull(rejection, $S))", OBJECTS, "rejection")
            .addStatement("return firstRejection.get()")
            .addJavadoc("Rejects the request: remembers {@code rejection} in the carrier's one slot unless an\n"
                + "earlier rejection holds it, and returns the one that does, for the caller to throw. From\n"
                + "then on the carrier acquires nothing, and the instrumentation throws the remembered\n"
                + "rejection in place of the result. The entity dispatch rejects a failed voucher check here,\n"
                + "while it registers representations, so no connection is taken after it.\n"
                + "@param rejection what rejects the request\n"
                + "@return the request's rejection, the first remembered\n")
            .build();

        var dslFor = MethodSpec.methodBuilder("dslFor")
            .addModifiers(Modifier.PUBLIC)
            .returns(DSL_CONTEXT)
            .addParameter(tenantKey, "tenantKey")
            .addException(SQL_EXCEPTION)
            .addCode(CodeBlock.of("$T key = $T.forTenant(tenantKey);\n", connectionKey, connectionKey))
            .addStatement("return enlist(key, entryFor(key))")
            .addJavadoc("Returns the provider-bound {@code DSLContext} for {@code tenantKey}, pinning and\n"
                + "mounting one connection for the key on first use and reusing it thereafter. A drop-in for\n"
                + "{@code getDslContext(env)} at a routed fetcher site.\n"
                + "@param tenantKey the divined tenant value; a key the source refuses raises before any SQL\n")
            .build();

        var dslDefault = MethodSpec.methodBuilder("dslDefault")
            .addModifiers(Modifier.PUBLIC)
            .returns(DSL_CONTEXT)
            .addException(SQL_EXCEPTION)
            .addCode(CodeBlock.of("$T key = $T.defaultSource();\n", connectionKey, connectionKey))
            .addStatement("return enlist(key, entryFor(key))")
            .addJavadoc("Returns the provider-bound {@code DSLContext} for the key whose tenant part is empty,\n"
                + "pinning and mounting one connection on first use and reusing it thereafter. The untenanted\n"
                + "sibling of {@link #dslFor}: every read and write of a global table runs here, on the pool\n"
                + "the source picks for the empty key; the single-tenant path resolves every context through\n"
                + "this, as the one-key case.\n")
            .build();

        var releaseAllBuilder = MethodSpec.methodBuilder("releaseAll")
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class);
        releaseAllBuilder
            .addComment("Close before draining, so an acquisition that finishes pinning after this point")
            .addComment("aborts its own connection instead of leaking a fresh pin into a completed operation.")
            .addStatement("closed = true")
            .addStatement(multiTenant ? "$T failure = releaseFailures.peek()" : "$T failure = null",
                RuntimeException.class)
            .beginControlFlow("for ($T key : entries.keySet())", keyType)
            .addComment("remove() hands each entry to exactly one processor, against a late acquisition's")
            .addComment("concurrent self-abort of the same entry.")
            .addStatement("$T entry = entries.remove(key)", entryType)
            .beginControlFlow("if (entry == null)")
            .addStatement("continue")
            .endControlFlow();
        releaseAllBuilder
            .beginControlFlow("try")
            .addStatement("entry.pinned.release()")
            .nextControlFlow("catch ($T e)", RuntimeException.class)
            .addComment("release() already discarded this connection on unmount failure; keep releasing the")
            .addComment("rest so one entry's failed unmount never orphans another's connection.")
            .beginControlFlow("if (failure == null)")
            .addStatement("failure = e")
            .endControlFlow()
            .endControlFlow()
            .endControlFlow();
        if (multiTenant) {
            releaseAllBuilder
                .beginControlFlow("for ($T straggler : stragglers)", entryType)
                .addComment("A TimedOut outcome means the join stopped waiting, not that the worker stopped")
                .addComment("working: the connection may still be mid-statement. A JDBC call cannot be safely")
                .addComment("killed, so the straggler goes through the abort seam: its connection is aborted")
                .addComment("before the pool is told, and one whose abort is refused is left to its worker.")
                .beginControlFlow("if (stragglers.remove(straggler))")
                .addStatement("straggler.pinned.abort()")
                .endControlFlow()
                .endControlFlow();
        }
        var releaseAll = releaseAllBuilder
            .beginControlFlow("if (failure != null)")
            .addStatement("throw failure")
            .endControlFlow()
            .addJavadoc(multiTenant
                ? "Releases every pinned connection on every completion path (success, error,\n"
                    + "cancellation): each {@code release()} unmounts identity and returns or discards its own\n"
                    + "connection, and one entry's unmount failure does not orphan the others. Idempotent:\n"
                    + "the drain removes each entry exactly once, so a redundant call is a no-op. Rethrows the\n"
                    + "first release failure after attempting them all, a scatter worker's release of its own\n"
                    + "connection among them. Closes the carrier first: any later acquisition is refused. A\n"
                    + "connection whose scatter worker missed the join deadline is routed through\n"
                    + "{@code PinnedConnection.abort()}: its worker may still be executing, so the connection is\n"
                    + "aborted before the pool is told, and where the abort is refused its worker's own\n"
                    + "{@code abort()} finishes the job when it returns.\n"
                : "Releases every pinned connection on every completion path (success, error,\n"
                    + "cancellation): each {@code release()} unmounts identity and returns or discards its own\n"
                    + "connection, and one entry's unmount failure does not orphan the others. Idempotent:\n"
                    + "the drain removes each entry exactly once, so a redundant call is a no-op. Rethrows the\n"
                    + "first release failure after attempting them all. Closes the carrier first: any later\n"
                    + "acquisition is refused.\n")
            .build();

        var entryClassBuilder = TypeSpec.classBuilder("Entry")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("One key's carrier entry: the pinned connection and its provider-bound\n"
                + "{@code DSLContext}, minted together inside the one {@code computeIfAbsent} and\n"
                + "discarded together at release. The mount's handle rides the {@code DSLContext}'s own\n"
                + "{@code Configuration.data()} slot, so it is created and destroyed with the connection\n"
                + "it describes and a {@code $$session} read is per-key by construction.\n")
            .addField(FieldSpec.builder(pinnedConnection, "pinned", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(DSL_CONTEXT, "dsl", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(provider, "provider", Modifier.PRIVATE, Modifier.FINAL)
                .addJavadoc("The connection's one transaction provider, also bound into {@code dsl}: the carrier\n"
                    + "opens and ends a mutation field's scope on it directly.\n")
                .build());
        var entryConstructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(pinnedConnection, "pinned")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(provider, "provider")
            .addStatement("this.pinned = pinned")
            .addStatement("this.dsl = dsl")
            .addStatement("this.provider = provider");
        if (multiTenant) {
            entryClassBuilder
                .addField(FieldSpec.builder(slotType, "mintedBy", Modifier.PRIVATE, Modifier.FINAL)
                    .addJavadoc("The scatter worker's slot that minted this entry, or {@code null} where no worker\n"
                        + "did: a worker releases only what it minted itself.\n")
                    .build())
                .addField(FieldSpec.builder(boolean.class, "timedOut", Modifier.PRIVATE, Modifier.VOLATILE)
                    .addJavadoc("Set by the scatter join when the worker running on this connection missed the\n"
                        + "deadline: the connection may still be executing, so it is never handed out again,\n"
                        + "a mutation field holding it rolls back, and it is aborted rather than released. The\n"
                        + "one mark of a timed-out connection; the join takes the entry out of the map as it\n"
                        + "sets it, so a later ask of the key mints a connection of its own.\n")
                    .build());
            entryConstructor.addParameter(slotType, "mintedBy")
                .addStatement("this.mintedBy = mintedBy");
        }
        var entryClass = entryClassBuilder.addMethod(entryConstructor.build()).build();

        var carrier = TypeSpec.classBuilder(OWNED_CONNECTIONS_CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc(multiTenant
                ? "Per-operation carrier of the keyed pinned connections for one request. See\n"
                    + "{@code ConnectionRuntimeClassGenerator} for the full contract. Concurrency is confined\n"
                    + "to {@link #scatter}'s bounded workers; everything else runs serially on the dispatch\n"
                    + "thread.\n"
                : "Per-operation carrier of the pinned connections for one request, with single-tenant as\n"
                    + "the one-key case of the unified per-key design. See\n"
                    + "{@code ConnectionRuntimeClassGenerator} for the full contract. {@link #releaseAll}\n"
                    + "closes the carrier: any acquisition after that point is refused.\n");
        if (multiTenant) {
            carrier.addField(FieldSpec.builder(ParameterizedTypeName.get(DATA_TYPE, tenantKey), "TENANT_COLUMN_TYPE",
                        Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("$L.getDataType()", tenantColumn)
                    .addJavadoc("The representative tenant column's data type, its converter included: the coercion\n"
                        + "a client value takes on its way to the column, the same one the generated SQL binds it\n"
                        + "with.\n")
                    .build())
                .addField(scatterWorkerMarkerField);
        }
        carrier.addField(runtimeField)
            .addField(policyField);
        carrier.addField(sourceField);
        if (multiTenant) {
            carrier.addField(domainField);
        }
        carrier.addField(refusedField);
        carrier.addField(entriesField)
            .addField(MutationFieldScopeEmitter.activeField(self))
            .addField(MutationFieldScopeEmitter.brokenKeys(keyType));
        if (multiTenant) {
            carrier.addField(MutationFieldScopeEmitter.scatterField(self));
        }
        carrier.addField(acquisitionFailureField);
        if (multiTenant) {
            carrier.addField(readersField)
                .addField(mintersField)
                .addField(stragglersField)
                .addField(releaseFailuresField);
        }
        carrier.addField(closedField);
        carrier.addMethod(constructor)
            .addMethod(entryFor)
            .addMethod(mint)
            .addMethod(reject);
        if (multiTenant) {
            carrier.addMethod(entryForKey);
        }
        if (multiTenant) {
            carrier.addMethod(dslFor);
        }
        if (accepts) {
            carrier.addField(capField)
                .addField(openSetsField)
                .addField(setsByEnvField)
                .addField(setIndexField)
                .addField(vouchedKeysField)
                .addMethod(admitVouched(keyType, vouchedSetType, openSetSlotType))
                .addMethod(vouchedLane())
                .addMethod(vouchedValueCap(runtime, vouchedValueLimit, errorRouter))
                .addMethod(closeVouched(keyType, anyVouchedSet))
                .addMethod(MethodSpec.methodBuilder("closeVouchedAdmittedBy")
                    .addModifiers(Modifier.PUBLIC, Modifier.SYNCHRONIZED)
                    .returns(keyType)
                    .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
                    .addStatement("$T set = vouchedSetsByEnv.get(env)", anyVouchedSet)
                    .beginControlFlow("if (set == null)")
                    .addStatement("throw new $T($S)", IllegalStateException.class,
                        "A batch the voucher routes ran for a fetcher that admitted nothing")
                    .endControlFlow()
                    .addStatement("return closeVouched(set)")
                    .addJavadoc("Closes the set the fetcher of {@code env} admitted its parent's voucher into, and\n"
                        + "answers its key: the batch of a field the voucher routes reads on it. The batch's\n"
                        + "loader is named for that set, so every key of the batch joined it.\n"
                        + "@param env the environment a batch is handed as its first key's context\n"
                        + "@return the set's vouched key\n")
                    .build())
                .addMethod(MethodSpec.methodBuilder("vouchedLoaderName")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(String.class)
                    .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
                    .addParameter(String.class, "parentType")
                    .addParameter(anyVouchedSet, "set")
                    .addStatement("return handedDownLoaderName(env, parentType) + $S + set.index", " vouched:")
                    .addJavadoc("The loader name of a field the voucher routes: one loader per vouched-for set, so a\n"
                        + "batch never mixes values of two sets, which read on two keys.\n"
                        + "@param env the field's environment\n"
                        + "@param parentType the field's parent type\n"
                        + "@param set the set the parent's voucher joined\n")
                    .build())
                .addType(TypeSpec.recordBuilder(openSetSlotType)
                    .addModifiers(Modifier.PRIVATE)
                    .addJavadoc("Where an open vouched-for set is held: the root field's result key and the row class\n"
                        + "of the accepting type whose values it admits.\n")
                    .recordConstructor(MethodSpec.constructorBuilder()
                        .addParameter(String.class, "lane")
                        .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class),
                            WildcardTypeName.subtypeOf(Object.class)), "row")
                        .build())
                    .build())
                .addType(TypeSpec.classBuilder(VOUCHED_SET_CLASS_NAME)
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .addTypeVariable(ROW)
                    .addJavadoc("One vouched-for set of an operation: the rows of one accepting type admitted into it,\n"
                        + "in admission order, and its key once it closes, that type's arm. Each set is capped on\n"
                        + "its own and reads on its own key.\n"
                        + "@param <R> the accepting type's row\n")
                    .addField(FieldSpec.builder(int.class, "index", Modifier.PRIVATE, Modifier.FINAL).build())
                    .addField(FieldSpec.builder(ParameterizedTypeName.get(FUNCTION, ParameterizedTypeName.get(SET, ROW),
                            keyType), "arm", Modifier.PRIVATE, Modifier.FINAL)
                        .addJavadoc("The accepting type's arm, which the set closes into.\n")
                        .build())
                    .addField(FieldSpec.builder(ParameterizedTypeName.get(SET, ROW), "admitted",
                            Modifier.PRIVATE, Modifier.FINAL)
                        .initializer("new $T<>()", LINKED_HASH_SET)
                        .addJavadoc("The values admitted, guarded by the carrier's lock.\n")
                        .build())
                    .addField(FieldSpec.builder(keyType, "key", Modifier.PRIVATE, Modifier.VOLATILE)
                        .addJavadoc("The set's key, set once by {@link $L#closeVouched}; {@code null} while open.\n",
                            OWNED_CONNECTIONS_CLASS_NAME)
                        .build())
                    .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE)
                        .addParameter(int.class, "index")
                        .addParameter(ParameterizedTypeName.get(FUNCTION, ParameterizedTypeName.get(SET, ROW), keyType),
                            "arm")
                        .addStatement("this.index = index")
                        .addStatement("this.arm = arm")
                        .build())
                    .addMethod(MethodSpec.methodBuilder("close")
                        .addModifiers(Modifier.PRIVATE)
                        .returns(keyType)
                        .addStatement("return arm.apply(admitted)")
                        .addJavadoc("The accepting type's arm over every value admitted.\n")
                        .build())
                    .addMethod(MethodSpec.methodBuilder("key")
                        .addModifiers(Modifier.PUBLIC)
                        .returns(keyType)
                        .addStatement("$T closed = key", keyType)
                        .beginControlFlow("if (closed == null)")
                        .addStatement("throw new $T($S)", IllegalStateException.class,
                            "The vouched-for set was read before the batch that reads on it closed it")
                        .endControlFlow()
                        .addStatement("return closed")
                        .addJavadoc("The key this set closed into, which every load it admitted read on.\n"
                            + "@return the set's vouched key\n"
                            + "@throws IllegalStateException while the set is open\n")
                        .build())
                    .build());
        }
        if (voucherCodec != null) {
            var verifier = voucherCodec.nestedClass("Verifier");
            carrier.addField(FieldSpec.builder(verifier, "voucherVerifier", Modifier.PRIVATE, Modifier.VOLATILE)
                    .addJavadoc("The request's voucher verifier, made on the first voucher it checks, against the\n"
                        + "instant it was made; {@code null} until then.\n")
                    .build())
                .addMethod(MethodSpec.methodBuilder("voucherVerifier")
                    .addModifiers(Modifier.PUBLIC)
                    .returns(verifier)
                    .addStatement("$T verifier = voucherVerifier", verifier)
                    .beginControlFlow("if (verifier == null)")
                    .addStatement("verifier = $T.verifier(runtime.voucherKeys(), $T.now())", voucherCodec,
                        ClassName.get("java.time", "Instant"))
                    .addStatement("voucherVerifier = verifier")
                    .endControlFlow()
                    .addStatement("return verifier")
                    .addJavadoc("The verifier this request's vouchers are checked with: the runtime's verification\n"
                        + "keys, and the instant of the request's first check, so every voucher of one request\n"
                        + "is held to one clock. It needs no connection.\n")
                    .build());
        }
        carrier.addField(keyIndexesField)
            .addField(FieldSpec.builder(ATOMIC_INTEGER, "nextKeyIndex", Modifier.PRIVATE, Modifier.FINAL)
                .initializer("new $T()", ATOMIC_INTEGER)
                .build())
            .addMethod(keyIndex(keyType))
            .addMethod(dslDefault)
            .addMethod(releaseAll)
            .addMethod(ofEnvironment(self))
            .addMethod(staticDslDefault(self))
            .addMethod(keyedDslFor(connectionKey))
            .addMethod(staticKeyedDslFor(self, connectionKey))
            .addMethod(staticKeyedDslForIfPermitted(self, clientException, connectionKey))
            .addMethod(entityLoaderName(self, connectionKey))
            .addMethod(nodeLoaderName(self, connectionKey))
            .addMethod(rejectionCause(requestRejected, acquisitionFailed))
            .addMethod(isRequestRejection())
            .addMethod(MutationFieldScopeEmitter.beginField(self))
            .addMethod(MutationFieldScopeEmitter.enlist(self, provider, keyType, multiTenant))
            .addMethod(MutationFieldScopeEmitter.await(self))
            .addMethod(MutationFieldScopeEmitter.settleField(self))
            .addMethod(MutationFieldScopeEmitter.endField(self, provider, keyType, multiTenant, failureMessages))
            .addMethod(MutationFieldScopeEmitter.commitWrite(self, provider))
            .addMethod(MutationFieldScopeEmitter.isWriteCommitted(self))
            .addMethod(MutationFieldScopeEmitter.fieldCommitted(self))
            .addMethod(MutationFieldScopeEmitter.probe(self))
            .addMethod(MutationFieldScopeEmitter.rollBackQuietly(self, provider))
            .addMethod(MutationFieldScopeEmitter.markFieldFailed(self))
            .addMethod(MutationFieldScopeEmitter.markFieldClaimed(self))
            .addMethod(MutationFieldScopeEmitter.markFieldRefused(self))
            .addMethod(MutationFieldScopeEmitter.markFieldServiceControlled(self))
            .addMethod(MutationFieldScopeEmitter.isServiceControlled(self))
            .addMethod(MutationFieldScopeEmitter.runningField(self));
        if (failureMessages) {
            String freshAcquisition = acquisition;
            carrier.addType(MutationFieldScopeEmitter.fieldRollbackType())
                .addMethod(MutationFieldScopeEmitter.onFieldRollback(self))
                .addMethod(MutationFieldScopeEmitter.afterRollback(self, keyType, multiTenant, true))
                .addMethod(MutationFieldScopeEmitter.dropped(self))
                .addMethod(MutationFieldScopeEmitter.writeOnFreshConnection(self, provider, pinnedConnection, keyType,
                    freshAcquisition))
                .addMethod(MutationFieldScopeEmitter.endedOverTransaction());
        }
        carrier.addMethod(MethodSpec.methodBuilder("requestRejection")
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(ClassName.get("java.util", "Optional"), requestRejected))
            .addStatement("return $T.ofNullable(firstRejection.get())", ClassName.get("java.util", "Optional"))
            .addJavadoc("The operation's request rejection, if any: the first remembered. Read by the\n"
                + "instrumentation when the operation completes, to throw it in place of the result.\n")
            .build());
        if (handled) {
            carrier.addMethods(sessionHandleAccessors(handleType));
            for (var member : identity.handle().orElseThrow().members()) {
                carrier.addMethod(sessionMemberAccessor(member));
            }
        }
        carrier.addField(FieldSpec.builder(SLF4J_LOGGER, "LOGGER", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("$T.getLogger($T.class)", SLF4J_LOGGER_FACTORY, self)
                .build())
            .addField(MutationFieldScopeEmitter.reportedAutocommitWrites())
            .addMethod(MutationFieldScopeEmitter.warnAutocommitWrite(self))
            .addMethod(MutationFieldScopeEmitter.runAfterCommit(errorRouter));
        carrier.addType(entryClass)
            .addType(MutationFieldScopeEmitter.fieldScopeType(self, provider, keyType, failureMessages))
            .addType(MutationFieldScopeEmitter.openingType(self, provider))
            .addType(MutationFieldScopeEmitter.fieldEndType(self));
        if (multiTenant) {
            carrier.addMethod(scatterMethod(self, tenantKey, connectionKey))
                .addMethod(scatterWorkerMethod(self, tenantKey))
                .addMethod(timeOutMethod(self))
                .addMethod(finishWorkerMethod(self))
                .addMethod(readsAfterFanOut())
                .addMethod(readsHandedDownKey())
                .addType(slotType(self, connectionKey))
                .addMethod(fanOutDomain(self, tenantKey))
                .addMethod(readDomain(tenantKey))
                .addMethod(narrowedFanOutDomain(tenantKey))
                .addMethod(namedTenants())
                .addMethod(handDown(tenantKey, connectionKey))
                .addMethod(fanOutRows(self, tenantKey))
                .addMethod(fanOutBatchRows(self, tenantKey))
                .addMethod(fanOutLoad(self))
                .addMethod(collapseFanOut(self))
                .addMethod(logFanOutFailure(self, errorRouter, true))
                .addMethod(staticDslFor(self, tenantKey))
                .addMethod(staticDslForIfPermitted(self, tenantKey, clientException, connectionKey))
                .addMethod(namedTenant(tenantKey))
                .addMethod(divinedTenant(tenantKey))
                .addMethod(tenantKeyOrNull(tenantKey, columnValues))
                .addMethod(canonicalTenantKey(tenantKey))
                .addMethod(tenantKeyOf(tenantKey, clientException))
                .addMethod(divinedTenantAgree(tenantKey, clientException))
                .addMethod(tenantSlot())
                .addMethod(mapTenantLeaves())
                .addMethod(tenantLoaderName(connectionKey))
                .addMethod(tenantLoaderNameFor())
                .addType(outcomeType(self, tenantKey))
                .addType(fanOutFailureType());
        }
        // A key with a part is handed down to child fields: a tenant's in a database-per-tenant build, a
        // vouched-for value's in a build that accepts vouchers.
        if (multiTenant || voucherCodec != null) {
            carrier.addMethod(handedDownKey(connectionKey, multiTenant))
                .addMethod(staticHandedDownDsl(self, connectionKey))
                .addMethod(loaderName())
                .addMethod(handedDownLoaderName(self, connectionKey));
        }
        if (accepts) {
            carrier.addMethod(voucherHandedDown(connectionKey));
        }
        return carrier.build();
    }

    /**
     * {@code static List<K> fanOutDomain(DataFetchingEnvironment env)}: the request's fan-out domain,
     * the tenants the connection source names in {@code tenants()}, read once per request.
     */
    private static MethodSpec fanOutDomain(ClassName self, TypeName tenantKey) {
        return MethodSpec.methodBuilder("fanOutDomain")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, tenantKey))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T carrier = of(env)", self)
            .addStatement("return new $T<>(carrier.readDomain())", ARRAY_LIST)
            .addJavadoc("The request's fan-out domain: the tenants the request's connection source names in\n"
                + "{@code tenants()}, each in the tenant column's canonical form, in the order the source gave\n"
                + "them. Each tenant in it is asked of the source, which may still refuse it; that tenant then\n"
                + "answers at the fanned field as an error.\n"
                + "@param env the fanned field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /**
     * {@code private List<K> readDomain()}: the source's {@code tenants()}, read on the first fan-out
     * and kept for the request, each member put through {@code canonicalTenantKey} with the order
     * kept and duplicates in the canonical form dropped.
     */
    private static MethodSpec readDomain(TypeName tenantKey) {
        var listType = ParameterizedTypeName.get(LIST, tenantKey);
        return MethodSpec.methodBuilder("readDomain")
            .addModifiers(Modifier.PRIVATE)
            .returns(listType)
            .addStatement("$T read = domain", listType)
            .beginControlFlow("if (read != null)")
            .addStatement("return read")
            .endControlFlow()
            .beginControlFlow("synchronized (this)")
            .beginControlFlow("if (domain == null)")
            .addStatement("$T<$T> canonical = new $T<>()", SET, tenantKey, LINKED_HASH_SET)
            .beginControlFlow("for ($T tenant : $T.requireNonNull($L.tenants(), $S))", tenantKey, OBJECTS,
                SOURCE_SLOT, "the connection source's tenants()")
            .addStatement("canonical.add(canonicalTenantKey(tenant))")
            .endControlFlow()
            .addStatement("domain = $T.copyOf(canonical)", LIST)
            .endControlFlow()
            .addStatement("return domain")
            .endControlFlow()
            .addJavadoc("The source's fan-out domain for this request, read once and kept.\n")
            .build();
    }

    /**
     * {@code static List<K> fanOutDomain(DataFetchingEnvironment env, Object[] narrowing)}: the
     * fan-out domain narrowed by a fanned field's optional tenant slots, one runtime value per
     * slot. A slot contributes the set of tenants its value names only when every value its read
     * yields names one: a null anywhere (an absent argument, a null element, a filter element
     * leaving the slot out) or an empty read contributes nothing, since an element that leaves the
     * slot out may match rows in any tenant. The domain is the request's ({@link #fanOutDomain})
     * intersected with every contributed set; a named tenant the source does not name is silently
     * not queried. Narrowing never changes which
     * rows answer, only how many tenants are asked, because a tenant's database holds only rows
     * naming that tenant.
     */
    private static MethodSpec narrowedFanOutDomain(TypeName tenantKey) {
        var hashSet = ClassName.get("java.util", "HashSet");
        return MethodSpec.methodBuilder("fanOutDomain")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, tenantKey))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(Object[].class, "narrowing")
            .addStatement("$T<$T> domain = fanOutDomain(env)", LIST, tenantKey)
            .beginControlFlow("for (Object slot : narrowing)")
            .addStatement("$T<Object> named = new $T<>()", LIST, ARRAY_LIST)
            .beginControlFlow("if (!namedTenants(slot, named) || named.isEmpty())")
            .addComment("Left out, or holding an element that leaves it out: this slot constrains nothing.")
            .addStatement("continue")
            .endControlFlow()
            .addStatement("$T<$T> keys = new $T<>()", SET, tenantKey, hashSet)
            .beginControlFlow("for (Object value : named)")
            .addStatement("keys.add(tenantKeyOf(value))")
            .endControlFlow()
            .addStatement("domain.retainAll(keys)")
            .endControlFlow()
            .addStatement("return domain")
            .addJavadoc("The request's fan-out domain narrowed to the tenants a fanned field's optional\n"
                + "tenant slots name. A slot whose value is absent, holds a null anywhere, or is empty\n"
                + "narrows nothing; the rest intersect, so only tenants every given slot names are\n"
                + "queried. A named tenant the source does not name is never queried.\n"
                + "@param env the fanned field's {@code DataFetchingEnvironment}\n"
                + "@param narrowing each optional slot's runtime value (a value, a collection, or {@code null})\n")
            .build();
    }

    /**
     * The flatten behind the narrowed domain: collects every leaf of {@code candidate} into
     * {@code out}, flattening collections as {@code agreeOnTenant} does, and answers false as soon
     * as a leaf is null.
     */
    private static MethodSpec namedTenants() {
        var collection = ClassName.get("java.util", "Collection");
        return MethodSpec.methodBuilder("namedTenants")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(Object.class, "candidate")
            .addParameter(ParameterizedTypeName.get(LIST, ClassName.get(Object.class)), "out")
            .beginControlFlow("if (candidate == null)")
            .addStatement("return false")
            .endControlFlow()
            .beginControlFlow("if (candidate instanceof $T<?> values)", collection)
            .beginControlFlow("for (Object value : values)")
            .beginControlFlow("if (!namedTenants(value, out))")
            .addStatement("return false")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return true")
            .endControlFlow()
            .addStatement("out.add(candidate)")
            .addStatement("return true")
            .build();
    }

    /**
     * {@code static DSLContext dslForIfPermitted(DataFetchingEnvironment env, K tenantKey)}: the
     * routed acquisition for surfaces that answer a refused key as presentation rather than an error
     * (the entity and node dispatch skip a refused group, so its positions stay {@code null}). It
     * answers {@code null} when the source refuses the key, now or earlier in the request, and
     * otherwise behaves as {@code dslFor}; the refusal itself stays single-sourced on the carrier.
     */
    private static MethodSpec staticDslForIfPermitted(ClassName self, TypeName tenantKey, ClassName clientException,
                                                      ClassName connectionKey) {
        return MethodSpec.methodBuilder("dslForIfPermitted")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(tenantKey, "tenantKey")
            .addStatement("$T carrier = of(env)", self)
            .addStatement("$T key = $T.forTenant(tenantKey)", connectionKey, connectionKey)
            .beginControlFlow("try")
            .addStatement("return carrier.dslFor(key)")
            .nextControlFlow("catch ($T refused)", clientException)
            .beginControlFlow("if (carrier.refusedKeys.containsKey(key))")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("throw refused")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S + tenantKey, e)", DATA_ACCESS_EXCEPTION,
                "Acquiring the routed connection failed for tenant key: ")
            .endControlFlow()
            .addJavadoc("Routed acquisition for a lookup that answers a refused key with {@code null}: as\n"
                + "{@link #dslFor(DataFetchingEnvironment, Object)}, except that a key the request's source\n"
                + "refuses, now or earlier in this request, gives {@code null} rather than an error. The\n"
                + "caller leaves that key's positions {@code null}, exactly as it answers an id that does not\n"
                + "exist.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param tenantKey the divined tenant value\n"
                + "@return the key's {@code DSLContext}, or {@code null} when the source refuses the key\n")
            .build();
    }

    /**
     * {@code sealed interface ConnectionKey}, in a build that accepts vouchers: the value the carrier keys
     * its connections by and the one value graphql-java's per-subtree {@code localContext} slot carries in
     * generated code. Its arms are the request's own key ({@code Own}) and one {@code Vouched<Type>} per
     * accepting type ({@link #vouchedArm}), each holding the set of values one operation admitted for that
     * type under one root field. A set is admitted under exactly one accepting type, so the arms are a sum:
     * a source tests the arm and sets only the values vouched for that type. Every {@code toString} names
     * fields and never a value or a count, since a vouched-for value is a credential's content.
     */
    private static TypeSpec sealedConnectionKey(ClassName self, ConnectionKeyShape shape) {
        var own = self.nestedClass(ConnectionKeyShape.OWN_CLASS_NAME);
        var builder = TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.SEALED)
            .addJavadoc("The key a connection is acquired under, and the value handed down a subtree in\n"
                + "graphql-java's {@code localContext}: the request's own key, {@link $T}, or the values one\n"
                + "operation admitted for one accepting type under one root field, an arm per accepting type.\n"
                + "A set belongs to the accepting type that admitted it, so a connection source tests the arm\n"
                + "and sets only the values vouched for that type, under the names it chose.\n", own)
            .addPermittedSubclass(own)
            .addType(TypeSpec.recordBuilder(own)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addSuperinterface(self)
                .addJavadoc("The request's own key: no vouched value.\n")
                .recordConstructor(MethodSpec.constructorBuilder().build())
                .addMethod(namesOnly(ConnectionKeyShape.CLASS_NAME + "." + ConnectionKeyShape.OWN_CLASS_NAME + "[]",
                    "Names the arm, as every key's string does, and carries no value.\n"))
                .build());
        for (var accepting : shape.accepting()) {
            var arm = ConnectionKeyShape.vouchedClassName(self, accepting.typeName());
            builder.addPermittedSubclass(arm).addType(vouchedArm(self, arm, accepting));
        }
        return builder
            .addType(carried(self))
            .addMethod(MethodSpec.methodBuilder("defaultSource")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(self)
                .addStatement("return new $T()", own)
                .addJavadoc("The key with no parts: the request's own connection.\n")
                .build())
            .addMethod(keyIn(self, true))
            .build();
    }

    /**
     * {@code record Vouched<Type>(Set<Row> vouchedFor)}, an arm of the sealed key: the values one operation
     * admitted for the accepting type, under one root field, each a {@code Row} of the type's vouched-for
     * fields in its own {@code vouchesFor} order, typed by the columns they read. Its canonical constructor
     * is the factory, refusing an empty set or a null row and keeping an unmodifiable copy in admission
     * order. Its {@code toString} names the row's components and never the set, so neither a value nor how
     * many were vouched for reaches a log.
     */
    private static TypeSpec vouchedArm(ClassName connectionKey, ClassName self,
                                       ConnectionKeyShape.AcceptingKey accepting) {
        var row = self.nestedClass(ConnectionKeyShape.ROW_CLASS_NAME);
        var setOfRow = ParameterizedTypeName.get(SET, row);
        var names = String.join(", ", accepting.parts().stream().map(ConnectionKeyShape.AcceptingKey.Part::name).toList());
        var armName = ConnectionKeyShape.CLASS_NAME + "." + self.simpleName();
        return TypeSpec.recordBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addSuperinterface(connectionKey)
            .addJavadoc("The values one operation admitted for {@code $L} under one root field: a vouched\n"
                + "connection's key. The connection source reads the set off the key and sets it where the\n"
                + "database's policies read it, so a policy tests a row's membership in the set.\n"
                + "@param vouchedFor the admitted vouched-for values, in admission order, never empty\n",
                accepting.typeName())
            .recordConstructor(MethodSpec.constructorBuilder().addParameter(setOfRow, "vouchedFor").build())
            .addMethod(MethodSpec.compactConstructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addStatement("$T copy = new $T<>($T.requireNonNull(vouchedFor, $S))",
                    ParameterizedTypeName.get(LINKED_HASH_SET, row), LINKED_HASH_SET, OBJECTS, "vouchedFor")
                .beginControlFlow("if (copy.isEmpty())")
                .addStatement("throw new $T($S)", IllegalArgumentException.class,
                    "A vouched connection's key carries at least one vouched-for value")
                .endControlFlow()
                .beginControlFlow("for ($T value : copy)", row)
                .addStatement("$T.requireNonNull(value, $S)", OBJECTS, "a vouched-for value")
                .endControlFlow()
                .addStatement("vouchedFor = $T.unmodifiableSet(copy)", COLLECTIONS)
                .build())
            .addType(vouchedRow(row, armName, accepting))
            .addMethod(namesOnly(armName + "[" + names + "]",
                "Names the arm and its row's components, and never a value or how many were admitted.\n"))
            .build();
    }

    /**
     * {@code record Row(...)}, nested in an accepting type's arm: one voucher's vouched-for values, a
     * component per vouched-for field of the type in its own {@code vouchesFor} order, typed by the column
     * it reads, so a policy testing a row of several fields keeps each voucher's grant whole. Its
     * {@code toString} names the fields and never a value.
     */
    private static TypeSpec vouchedRow(ClassName self, String armName, ConnectionKeyShape.AcceptingKey accepting) {
        var constructor = MethodSpec.constructorBuilder();
        var compact = MethodSpec.compactConstructorBuilder().addModifiers(Modifier.PUBLIC);
        var javadoc = CodeBlock.builder()
            .add("One voucher's vouched-for values for {@code $L}: the values the database's policies read off\n"
                + "a vouched connection, one component per vouched-for field.\n", accepting.typeName());
        for (var part : accepting.parts()) {
            constructor.addParameter(part.type(), part.name());
            compact.addStatement("$T.requireNonNull($L, $S)", OBJECTS, part.name(), part.name());
            javadoc.add("@param $L the vouched-for value of {@code $L}, never null\n", part.name(), part.name());
        }
        var names = String.join(", ", accepting.parts().stream().map(ConnectionKeyShape.AcceptingKey.Part::name).toList());
        return TypeSpec.recordBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc(javadoc.build())
            .recordConstructor(constructor.build())
            .addMethod(compact.build())
            .addMethod(namesOnly(armName + "." + ConnectionKeyShape.ROW_CLASS_NAME + "[" + names + "]",
                "Names the vouched-for fields and never their values.\n"))
            .build();
    }

    /** A {@code toString} answering {@code text}, which names parts and never a value. */
    private static MethodSpec namesOnly(String text, String javadoc) {
        return MethodSpec.methodBuilder("toString")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(String.class)
            .addStatement("return $S", text)
            .addJavadoc(javadoc)
            .build();
    }

    /**
     * {@code record ConnectionKey(...)}: the value the carrier keys its connections by and the one value
     * graphql-java's per-subtree {@code localContext} slot carries in generated code, so an inherited
     * acquisition below a routed row takes the connection the row was read on. Its components are the
     * build's {@link ConnectionKeyShape}: none in a build with neither a tenant column nor an accepting
     * field and the tenant in a {@code <tenantColumn>} build, an {@code Optional} empty for the default
     * source; a build that accepts vouchers has a sealed key instead ({@link #sealedConnectionKey}).
     * Record equality is the map key's,
     * and the named factories say which connection a site means. {@code toString} names the parts
     * present and never a value, since a vouched-for value is a credential's content.
     */
    private static TypeSpec connectionKey(ClassName self, ConnectionKeyShape shape) {
        if (shape.accepts()) {
            return sealedConnectionKey(self, shape);
        }
        var builder = TypeSpec.recordBuilder(self)
            .addModifiers(Modifier.PUBLIC);
        var constructor = MethodSpec.constructorBuilder();
        var toString = CodeBlock.builder();
        if (shape.hasTenant()) {
            TypeName tenantKey = shape.tenant().orElseThrow();
            var optionalTenant = ParameterizedTypeName.get(OPTIONAL, tenantKey);
            constructor.addParameter(optionalTenant, "tenant");
            builder.addJavadoc("The key a connection is acquired under, and the value handed down a subtree in\n"
                    + "graphql-java's {@code localContext}: the tenant the connection serves, empty for the key\n"
                    + "with no parts.\n"
                    + "@param tenant the tenant, or empty for the key with no parts\n")
                .addMethod(MethodSpec.methodBuilder("defaultSource")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(self)
                    .addStatement("return new $T($T.empty())", self, OPTIONAL)
                    .addJavadoc("The key with no parts, which serves global tables.\n")
                    .build())
                .addMethod(MethodSpec.methodBuilder("forTenant")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(self)
                    .addParameter(tenantKey, "tenant")
                    .addStatement("return new $T($T.of(tenant))", self, OPTIONAL)
                    .addJavadoc("The key of {@code tenant}'s connection.\n"
                        + "@param tenant the tenant, never null\n")
                    .build())
                .addMethod(keyIn(self, false))
                .addMethod(MethodSpec.methodBuilder("tenantIn")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(tenantKey)
                    .addParameter(Object.class, "localContext")
                    .addStatement("$T key = keyIn(localContext)", self)
                    .addStatement("return key == null ? null : key.tenant().orElse(null)")
                    .addJavadoc("The tenant a subtree inherited, read off the {@code localContext} value graphql-java\n"
                        + "handed the field through {@link #keyIn}, or {@code null} when it carries no key or the\n"
                        + "key with no parts.\n"
                        + "@param localContext the field's {@code localContext}\n")
                    .build());
            toString.addStatement("return tenant.isPresent() ? $S : $S", "ConnectionKey[tenant]", "ConnectionKey[]");
        } else {
            builder.addJavadoc("The key a connection is acquired under. A build with neither a tenant column nor an\n"
                    + "accepting type has one connection per request, so the key has no parts.\n")
                .addMethod(MethodSpec.methodBuilder("defaultSource")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(self)
                    .addStatement("return new $T()", self)
                    .addJavadoc("The key with no parts: the request's own connection.\n")
                    .build());
            toString.addStatement("return $S", "ConnectionKey[]");
        }
        return builder.recordConstructor(constructor.build())
            .addMethod(MethodSpec.methodBuilder("toString")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(String.class)
                .addCode(toString.build())
                .addJavadoc("Names the parts this key carries and never their values, so a key reaching a log or\n"
                    + "a message carries nothing of the request's identity.\n")
                .build())
            .build();
    }

    /**
     * {@code record Carried(ConnectionKey key, Object voucher)}, nested in the key of a build that accepts
     * vouchers: what the entity dispatch hands down the slot of an entity a field of which the parent
     * entity's voucher routes, the key the row was read on together with the voucher the representation
     * carried, raw, so the guarded field verifies it and can reject a malformed one. The key's own
     * equality is untouched: a carried key is never a map key, and every reader unwraps it
     * ({@code keyIn}) before keying by it.
     */
    private static TypeSpec carried(ClassName connectionKey) {
        var self = connectionKey.nestedClass(ConnectionKeyShape.CARRIED_CLASS_NAME);
        return TypeSpec.recordBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("The key an entity's row was read on, carried with the voucher its representation was\n"
                + "handed, so a field the voucher routes can verify and admit it. Its {@code toString} names\n"
                + "neither, as the key's does, since a voucher is a credential.\n"
                + "@param key the key the row was read on, never null\n"
                + "@param voucher the representation's voucher as received, or {@code null} where it carried none\n")
            .recordConstructor(MethodSpec.constructorBuilder()
                .addParameter(connectionKey, "key")
                .addParameter(Object.class, "voucher")
                .build())
            .addMethod(MethodSpec.compactConstructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addStatement("$T.requireNonNull(key, $S)", OBJECTS, "key")
                .build())
            .addMethod(MethodSpec.methodBuilder("toString")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(String.class)
                .addStatement("return $S", ConnectionKeyShape.CARRIED_CLASS_NAME + "[key, voucher]")
                .addJavadoc("Names the parts and never their values.\n")
                .build())
            .build();
    }

    /**
     * {@code static ConnectionKey keyIn(Object localContext)}: the one read of a key off graphql-java's
     * {@code localContext} slot, every reader going through it, so a key carried with a voucher is never
     * invisible to one. In a build that accepts vouchers it unwraps a {@code Carried}.
     */
    private static MethodSpec keyIn(ClassName connectionKey, boolean carries) {
        var method = MethodSpec.methodBuilder("keyIn")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(connectionKey)
            .addParameter(Object.class, "localContext")
            .beginControlFlow("if (localContext instanceof $T key)", connectionKey)
            .addStatement("return key")
            .endControlFlow();
        if (carries) {
            method.beginControlFlow("if (localContext instanceof $T carried)",
                    connectionKey.nestedClass(ConnectionKeyShape.CARRIED_CLASS_NAME))
                .addStatement("return carried.key()")
                .endControlFlow();
        }
        return method.addStatement("return null")
            .addJavadoc("The key a subtree was handed in graphql-java's {@code localContext}"
                + (carries ? ", unwrapped from the\n{@code " + ConnectionKeyShape.CARRIED_CLASS_NAME + "} an entity's slot carries it in," : ",")
                + " or {@code null} where the slot carries none.\n"
                + "@param localContext the field's {@code localContext}\n")
            .build();
    }

    /**
     * {@code static <T> DataFetcherResult<T> handDown(T row, K tenantKey)}: the per-element tenant
     * stamp. Wraps one row as the field value graphql-java completes for it, carrying the row's
     * tenant as {@code localContext} so the subtree below that one element reads it back. Both
     * per-row surfaces call it: the fan-out union ({@link #fanOutRows}, {@link #fanOutBatchRows}, {@link #fanOutLoad})
     * and the node and entity dispatcher's per-tenant groups. Typed on the build's tenant key so
     * it is no general-purpose way into the slot.
     */
    private static MethodSpec handDown(TypeName tenantKey, ClassName connectionKey) {
        var t = com.palantir.javapoet.TypeVariableName.get("T");
        return MethodSpec.methodBuilder(HAND_DOWN_METHOD)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(ParameterizedTypeName.get(DATA_FETCHER_RESULT, t))
            .addParameter(t, "row")
            .addParameter(tenantKey, "tenantKey")
            .addStatement("return $T.<$T>newResult().data(row).localContext($T.forTenant(tenantKey)).build()",
                DATA_FETCHER_RESULT, t, connectionKey)
            .addJavadoc("Wraps one row as its own field value, handing the connection key for\n"
                + "{@code tenantKey} down to the\n"
                + "row's subtree: the per-element tenant stamp of the fan-out union and of node and\n"
                + "entity dispatch. graphql-java unwraps a list's elements one by one, so each element\n"
                + "keeps its own tenant.\n"
                + "@param row the resolved row\n"
                + "@param tenantKey the tenant the row was read from\n")
            .build();
    }

    /**
     * {@code static <R> List<Object> fanOutRows(env, perTenant)}: the root-field fan-out union.
     * Scatters the per-tenant statement over the domain, flattens each {@code Success} outcome's
     * rows into per-element {@code DataFetcherResult}s carrying that row's tenant as
     * {@code localContext} (graphql-java unwraps list elements individually, so children below the
     * fanned field read the right tenant with no further machinery), and appends one
     * {@code FanOutFailure} marker per failed or timed-out tenant after the successful rows.
     * {@code collapseFanOut} turns the markers into null elements plus path-bearing errors.
     */
    private static MethodSpec fanOutRows(ClassName self, TypeName tenantKey) {
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var listOfR = ParameterizedTypeName.get(LIST, r);
        return MethodSpec.methodBuilder("fanOutRows")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(LIST, ClassName.get(Object.class)))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(ParameterizedTypeName.get(FUNCTION, DSL_CONTEXT, listOfR), "perTenant")
            .addParameter(Object[].class, "narrowing")
            .varargs()
            .addStatement("$T<$T<$T>> outcomes = of(env).scatter(fanOutDomain(env, narrowing), perTenant,"
                + " readsAfterFanOut(env))", LIST, outcome, listOfR)
            .addStatement("$T<Object> elements = new $T<>()", LIST, ARRAY_LIST)
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, listOfR)
            .beginControlFlow("if (outcome instanceof Outcome.Success<$T> success)", listOfR)
            .beginControlFlow("for ($T row : success.value())", r)
            .addStatement("elements.add($L(row, success.key()))", HAND_DOWN_METHOD)
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .addComment("Failed and timed-out tenants append after the successful rows (we cannot know how")
            .addComment("many rows they would have returned), one marker each.")
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, listOfR)
            .beginControlFlow("if (!(outcome instanceof Outcome.Success))")
            .addStatement("elements.add(logFanOutFailure(outcome, env))")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return elements")
            .addJavadoc("Runs the fanned field's statement once per domain tenant and unions the outcomes\n"
                + "in domain order: each row wrapped as a per-element {@code DataFetcherResult} whose\n"
                + "{@code localContext} carries the row's tenant, each failed or timed-out tenant as one\n"
                + "{@code FanOutFailure} marker appended after the successful rows. Feed the result to\n"
                + "{@link #collapseFanOut}. {@code narrowing} restricts the domain to the tenants the\n"
                + "field's optional tenant slots name; none given is the request's whole domain.\n")
            .build();
    }

    /**
     * {@code static <R> List<List<Object>> fanOutBatchRows(env, keyCount, perTenant)}: the batched
     * sibling of {@link #fanOutRows} for a fanned field under an untenanted parent. One scatter
     * per parent batch; {@code perTenant} runs the batch statement (per-key grouped) once per
     * tenant, and the per-key groups merge across tenants in domain order, each row stamped with
     * its tenant. A failed or timed-out tenant contributes one shared marker to <em>every</em>
     * parent's list (the failure hides that tenant's rows for every parent in the batch); each
     * parent's fetcher collapses its own list against its own path.
     */
    private static MethodSpec fanOutBatchRows(ClassName self, TypeName tenantKey) {
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var listOfListOfR = ParameterizedTypeName.get(LIST, ParameterizedTypeName.get(LIST, r));
        var listOfObject = ParameterizedTypeName.get(LIST, ClassName.get(Object.class));
        return MethodSpec.methodBuilder("fanOutBatchRows")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(LIST, listOfObject))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(int.class, "keyCount")
            .addParameter(ParameterizedTypeName.get(FUNCTION, DSL_CONTEXT, listOfListOfR), "perTenant")
            .addParameter(Object[].class, "narrowing")
            .varargs()
            .addStatement("$T<$T<$T>> outcomes = of(env).scatter(fanOutDomain(env, narrowing), perTenant,"
                + " readsAfterFanOut(env))", LIST, outcome, listOfListOfR)
            .addStatement("$T<$T> merged = new $T<>(keyCount)", LIST, listOfObject, ARRAY_LIST)
            .beginControlFlow("for (int i = 0; i < keyCount; i++)")
            .addStatement("merged.add(new $T<>())", ARRAY_LIST)
            .endControlFlow()
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, listOfListOfR)
            .beginControlFlow("if (outcome instanceof Outcome.Success<$T> success)", listOfListOfR)
            .beginControlFlow("for (int i = 0; i < keyCount; i++)")
            .beginControlFlow("for ($T row : success.value().get(i))", r)
            .addStatement("merged.get(i).add($L(row, success.key()))", HAND_DOWN_METHOD)
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, listOfListOfR)
            .beginControlFlow("if (!(outcome instanceof Outcome.Success))")
            .addStatement("$T failure = logFanOutFailure(outcome, env)", self.nestedClass("FanOutFailure"))
            .beginControlFlow("for (int i = 0; i < keyCount; i++)")
            .addStatement("merged.get(i).add(failure)")
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .addStatement("return merged")
            .addJavadoc("The batched form of {@link #fanOutRows}: one scatter per parent batch, one\n"
                + "statement per tenant per batch, per-key groups merged across tenants in domain order\n"
                + "with per-element tenant stamping. A failed tenant contributes one shared marker to\n"
                + "every parent's list; each parent's fetcher collapses against its own path.\n"
                + "@param keyCount the parent batch size; {@code perTenant} must return one group per key\n"
                + "@param narrowing the field's optional tenant slot values, read off the batch's environment\n")
            .build();
    }

    /**
     * {@code static <K, R> Map<K, List<Object>> fanOutLoad(env, keys, perTenant, narrowing...)}: a
     * fanned child's batch, keyed by its parents. {@code perTenant} runs the child's load, its rows by
     * the parent each lies under, once per tenant the request may see; each parent's rows merge across
     * tenants in domain order, each stamped with its tenant, and a failed or timed-out tenant adds one
     * shared marker to every parent's list, the failure hiding that tenant's rows for each of them.
     * Each parent's fetcher collapses its own list against its own path.
     */
    private static MethodSpec fanOutLoad(ClassName self) {
        var k = com.palantir.javapoet.TypeVariableName.get("K");
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var mapOfListOfR = ParameterizedTypeName.get(MAP, k, ParameterizedTypeName.get(LIST, r));
        var listOfObject = ParameterizedTypeName.get(LIST, ClassName.get(Object.class));
        return MethodSpec.methodBuilder("fanOutLoad")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(k)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(MAP, k, listOfObject))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(ParameterizedTypeName.get(SET, k), "keys")
            .addParameter(ParameterizedTypeName.get(FUNCTION, DSL_CONTEXT, mapOfListOfR), "perTenant")
            .addParameter(Object[].class, "narrowing")
            .varargs()
            .addStatement("$T<$T<$T>> outcomes = of(env).scatter(fanOutDomain(env, narrowing), perTenant,"
                + " readsAfterFanOut(env))", LIST, outcome, mapOfListOfR)
            .addStatement("$T<$T, $T> merged = new $T<>()", MAP, k, listOfObject, LINKED_HASH_MAP)
            .beginControlFlow("for ($T key : keys)", k)
            .addStatement("merged.put(key, new $T<>())", ARRAY_LIST)
            .endControlFlow()
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, mapOfListOfR)
            .beginControlFlow("if (outcome instanceof Outcome.Success<$T> success)", mapOfListOfR)
            .beginControlFlow("for ($T key : keys)", k)
            .addStatement("$T<$T> rows = success.value().get(key)", LIST, r)
            .beginControlFlow("if (rows != null)")
            .beginControlFlow("for ($T row : rows)", r)
            .addStatement("merged.get(key).add($L(row, success.key()))", HAND_DOWN_METHOD)
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("for ($T<$T> outcome : outcomes)", outcome, mapOfListOfR)
            .beginControlFlow("if (!(outcome instanceof Outcome.Success))")
            .addStatement("$T failure = logFanOutFailure(outcome, env)", self.nestedClass("FanOutFailure"))
            .beginControlFlow("for ($T key : keys)", k)
            .addStatement("merged.get(key).add(failure)")
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .addStatement("return merged")
            .addJavadoc("Runs a fanned child's load once per tenant the request may see and merges each\n"
                + "parent's rows across tenants in domain order, each row stamped with its tenant. A failed\n"
                + "tenant contributes one shared marker to every parent's list; each parent's fetcher\n"
                + "collapses its list with {@link #collapseFanOut}.\n"
                + "@param keys the batch's parents; {@code perTenant} answers each one's rows, any it omits having none\n"
                + "@param narrowing the field's optional tenant slot values, read off the batch's environment\n")
            .build();
    }

    /**
     * {@code static DataFetcherResult<List<Object>> collapseFanOut(env, items)}: turns a
     * marker-bearing element list into the fanned field's result. Every {@code FanOutFailure}
     * marker becomes one {@code null} element plus one error whose {@code path} points at that
     * element's index; SDL element nullability then composes the author's strictness for free
     * ({@code [Thing]} keeps partial data, {@code [Thing!]} lets graphql-java's null-bubbling
     * turn any tenant failure into a null field). The message carries only a correlation-id
     * reference (details are in the server log); a machine-readable classification rides in
     * {@code extensions}.
     */
    private static MethodSpec collapseFanOut(ClassName self) {
        var listOfObject = ParameterizedTypeName.get(LIST, ClassName.get(Object.class));
        return MethodSpec.methodBuilder("collapseFanOut")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(DATA_FETCHER_RESULT, listOfObject))
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(listOfObject, "items")
            .addStatement("$T<Object> elements = new $T<>(items.size())", LIST, ARRAY_LIST)
            .addStatement("$T<$T> errors = new $T<>()", LIST, GRAPHQL_ERROR, ARRAY_LIST)
            .beginControlFlow("for (Object item : items)")
            .beginControlFlow("if (item instanceof FanOutFailure failure)")
            .addCode("errors.add($T.newError(env)\n", GRAPHQL_ERROR_BUILDER)
            .addCode("    .message($S + failure.correlationId() + $S)\n",
                "A tenant's data did not arrive. Reference: ", ".")
            .addCode("    .path(env.getExecutionStepInfo().getPath().segment(elements.size()))\n")
            .addCode("    .extensions($T.<String, Object>of($S, failure.classification()))\n", MAP, "classification")
            .addCode("    .build());\n")
            .addStatement("elements.add(null)")
            .nextControlFlow("else")
            .addStatement("elements.add(item)")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return $T.<$T>newResult().data(elements).errors(errors).build()",
                DATA_FETCHER_RESULT, listOfObject)
            .addJavadoc("Collapses a {@link #fanOutRows}, {@link #fanOutBatchRows} or {@link #fanOutLoad} element list into the\n"
                + "fanned field's {@code DataFetcherResult}: markers become null elements plus\n"
                + "path-bearing redacted errors (correlation-id reference in the message, classification\n"
                + "in {@code extensions}); everything else passes through as the per-element\n"
                + "tenant-stamped results.\n")
            .build();
    }

    /**
     * Logs one failure under a reference from {@code ErrorRouter.newReference} and returns its
     * in-band marker. A configured {@code FetcherErrorLog} takes the failure through its
     * {@code tenantFailed} (a timeout as a synthesized {@code TimeoutException}, so the consumer's
     * damping sees outages too); without one, the default line for the arm is written. A failed
     * tenant's default line is {@code ErrorRouter.describe}'s summary at ERROR with the cause at
     * DEBUG when the cause is a database failure, the cause at ERROR otherwise, as the router's
     * own default line is. Each tenant's failure is its own exception, so each keeps its own
     * reference and its own record.
     */
    private static MethodSpec logFanOutFailure(ClassName self, ClassName errorRouter, boolean mounts) {
        var outcome = self.nestedClass("Outcome");
        var failureType = self.nestedClass("FanOutFailure");
        var builder = MethodSpec.methodBuilder("logFanOutFailure")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(failureType)
            .addParameter(ParameterizedTypeName.get(outcome, WildcardTypeName.subtypeOf(Object.class)), "outcome")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .beginControlFlow("if (outcome instanceof Outcome.Failed<?> failed)");
        if (mounts) {
            builder
                .beginControlFlow("if (isRequestRejection(failed.cause()))")
                .addComment("A rejected mount fails the whole request when the operation completes; this marker")
                .addComment("never reaches a client, so nothing is logged and no reference is minted.")
                .addStatement("return new FanOutFailure($S, FanOutFailure.FAILED)", "")
                .endControlFlow();
        }
        return builder
            .addStatement("String reference = $T.newReference(failed.cause(), env)", errorRouter)
            .beginControlFlow("if (!$T.toConfiguredLog(env, reference,"
                + " log -> log.tenantFailed(failed.key(), failed.cause(), reference, env)))", errorRouter)
            .addStatement("$T summary = $T.$L(failed.cause(), env)",
                ParameterizedTypeName.get(OPTIONAL, ClassName.get(String.class)), errorRouter,
                ErrorRouterClassGenerator.DESCRIBE)
            .beginControlFlow("if (summary.isPresent())")
            .addStatement("LOGGER.error($S, failed.key(), reference, summary.get())",
                "Tenant fan-out failed for tenant {}; correlation id = {}; {}")
            .addStatement("LOGGER.debug($S, failed.key(), reference, failed.cause())",
                "Tenant fan-out failed for tenant {}; correlation id = {}")
            .nextControlFlow("else")
            .addStatement("LOGGER.error($S, failed.key(), reference, failed.cause())",
                "Tenant fan-out failed for tenant {}; correlation id = {}")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return new FanOutFailure(reference, FanOutFailure.FAILED)")
            .endControlFlow()
            .beginControlFlow("if (outcome instanceof Outcome.TimedOut)")
            .addStatement("$T timeout = new $T($S)", TIMEOUT_EXCEPTION, TIMEOUT_EXCEPTION,
                "tenant fan-out passed its deadline")
            .addStatement("String reference = $T.newReference(timeout, env)", errorRouter)
            .beginControlFlow("if (!$T.toConfiguredLog(env, reference,"
                + " log -> log.tenantFailed(outcome.key(), timeout, reference, env)))", errorRouter)
            .addStatement("LOGGER.error($S, outcome.key(), reference)",
                "Tenant fan-out timed out for tenant {}; correlation id = {}")
            .endControlFlow()
            .addStatement("return new FanOutFailure(reference, FanOutFailure.TIMED_OUT)")
            .endControlFlow()
            .addComment("Callers guard out Success, and Java 17 offers no sealed-switch exhaustiveness here:")
            .addComment("fail loud so a future Outcome arm cannot silently misclassify as a timeout.")
            .addStatement("throw new $T($S + outcome)", IllegalStateException.class,
                "Unclassifiable fan-out outcome: ")
            .addJavadoc("Redaction seam for per-tenant failures: the cause and tenant go to the server log\n"
                + "under a fresh correlation id; only the id and a machine-readable classification\n"
                + "travel to the client, on the marker.\n")
            .build();
    }

    /**
     * {@code static Optional<Throwable> rejectionCause(Throwable thrown)}: what rejected the request,
     * when a request rejection is anywhere on {@code thrown}'s cause chain: the source's own exception
     * for a failed acquisition, the rejection itself for any other arm. The facade's
     * {@code requestRejection} and the fixed {@code ErrorRouter} ask through it.
     */
    private static MethodSpec rejectionCause(ClassName requestRejected, ClassName acquisitionFailed) {
        var optionalThrowable = ParameterizedTypeName.get(OPTIONAL, ClassName.get(Throwable.class));
        return MethodSpec.methodBuilder("rejectionCause")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(optionalThrowable)
            .addParameter(Throwable.class, "thrown")
            .beginControlFlow("for ($T t = thrown; t != null; t = t.getCause())", Throwable.class)
            .beginControlFlow("if (t instanceof $T && t.getCause() != null)", acquisitionFailed)
            .addStatement("return $T.of(t.getCause())", OPTIONAL)
            .endControlFlow()
            .beginControlFlow("if (t instanceof $T)", requestRejected)
            .addStatement("return $T.of(t)", OPTIONAL)
            .endControlFlow()
            .endControlFlow()
            .addStatement("return $T.empty()", OPTIONAL)
            .addJavadoc("What rejected the request, when a request rejection is on {@code thrown}'s cause chain:\n"
                + "for a failed acquisition the request's connection source's own exception, for a failed\n"
                + "voucher check the rejection itself, which carries nothing of any voucher; empty\n"
                + "otherwise. The facade's {@code requestRejection} returns this, so an\n"
                + "application can answer a rejected request from what rejected it.\n"
                + "@param thrown what was caught\n"
                + "@return what rejected the request, if a request rejection is on the chain\n")
            .build();
    }

    /**
     * {@code static boolean isRequestRejection(Throwable thrown)}: whether a request rejection is
     * anywhere on {@code thrown}'s cause chain, which is whether {@link #rejectionCause} is present.
     */
    private static MethodSpec isRequestRejection() {
        return MethodSpec.methodBuilder("isRequestRejection")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(Throwable.class, "thrown")
            .addStatement("return rejectionCause(thrown).isPresent()")
            .addJavadoc("Whether {@code thrown}'s cause chain carries a request rejection. The error router\n"
                + "declines such a throw: the operation fails as a whole when it completes, so no field logs\n"
                + "it, mints a reference for it, or places it in a payload, and a list slot does not redact\n"
                + "it.\n"
                + "@param thrown what a fetcher caught\n")
            .build();
    }

    /**
     * {@code public synchronized <R> VouchedSet<R> admitVouched(Class<R> row, R value, Function<Set<R>,
     * ConnectionKey> arm, DataFetchingEnvironment env)}: the cap on each vouched-for set, in an accepting
     * build, and the one site that decides it. The value is admitted into the current set of its lane and
     * accepting type, the lane being the result key of the root field it was presented under, so two aliased
     * {@code _entities} fields admit into sets of their own, as do two accepting types under one field. A
     * value already in the open set is admitted again; a new value is admitted if the set has room under the
     * cap, asked once at the first admission and applied per set, so per connection key. Once that set is
     * closed, an admission starts the next one: the dispatch closes the set it admitted for a type marker
     * before a field the voucher routes admits its parents' vouchers, a level later. The set the value
     * joined is answered, and recorded against {@code env} for the batch the fetcher registers into. A set
     * is held under its row's class, and the signature makes the class, the value and the arm agree on
     * {@code R} at every caller, so the one cast, reading the set back from that slot, is sound by the
     * signature.
     */
    private static MethodSpec admitVouched(TypeName keyType, ClassName vouchedSetType, ClassName openSetSlotType) {
        var setOfR = ParameterizedTypeName.get(vouchedSetType, ROW);
        var armOfR = ParameterizedTypeName.get(FUNCTION, ParameterizedTypeName.get(SET, ROW), keyType);
        return MethodSpec.methodBuilder("admitVouched")
            .addAnnotation(com.palantir.javapoet.AnnotationSpec.builder(SuppressWarnings.class)
                .addMember("value", "$S", "unchecked").build())
            .addModifiers(Modifier.PUBLIC, Modifier.SYNCHRONIZED)
            .addTypeVariable(ROW)
            .returns(setOfR)
            .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class), ROW), "row")
            .addParameter(ROW, "value")
            .addParameter(armOfR, "arm")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T.requireNonNull(row, $S)", OBJECTS, "row")
            .addStatement("$T.requireNonNull(value, $S)", OBJECTS, "value")
            .addStatement("$T.requireNonNull(arm, $S)", OBJECTS, "arm")
            .addStatement("$T slot = new $T(vouchedLane(env), row)", openSetSlotType, openSetSlotType)
            .addComment("Sound by the signature: the set under a row's class was opened with that class's R.")
            .addStatement("$T set = ($T) vouchedSetsByLaneAndType.get(slot)", setOfR, setOfR)
            .beginControlFlow("if (set == null || set.key != null)")
            .addComment("The lane has no open set of this type: its last one closed, and its loads keep that key.")
            .addStatement("set = new $T<>(nextVouchedSetIndex++, arm)", vouchedSetType)
            .addStatement("vouchedSetsByLaneAndType.put(slot, set)")
            .endControlFlow()
            .beginControlFlow("if (!set.admitted.contains(value))")
            .beginControlFlow("if (vouchedValueCap < 0)")
            .addStatement("vouchedValueCap = vouchedValueCap(env)")
            .endControlFlow()
            .beginControlFlow("if (set.admitted.size() >= vouchedValueCap)")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("set.admitted.add(value)")
            .endControlFlow()
            .addStatement("vouchedSetsByEnv.put(env, set)")
            .addStatement("return set")
            .addJavadoc("Admits {@code value} into the current vouched-for set of its accepting type under the\n"
                + "root field it was presented under: a value already in it, or a new one while the set has\n"
                + "room under the cap. Once that set is closed, the admission starts the next one. The cap is\n"
                + "asked of the runtime's {@code VouchedValueLimit} at the first admission and held for the\n"
                + "operation, each set, and so each connection key, capped by it on its own.\n"
                + "@param <R> the accepting type's row\n"
                + "@param row the accepting type's row class, which the set is held under\n"
                + "@param value the vouched-for values of a verified voucher\n"
                + "@param arm the accepting type's arm, which the set closes into\n"
                + "@param env the environment of the field presenting it, which the limit is asked with\n"
                + "@return the set the value joined, or {@code null} past the cap, which fails it alone\n")
            .build();
    }

    /**
     * {@code private static String vouchedLane(DataFetchingEnvironment env)}: the result key of the root
     * field {@code env} runs under, which names the lane a vouched-for value is admitted in.
     */
    private static MethodSpec vouchedLane() {
        var resultPath = ClassName.get("graphql.execution", "ResultPath");
        return MethodSpec.methodBuilder("vouchedLane")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T path = env.getExecutionStepInfo().getPath()", resultPath)
            .beginControlFlow("while (path.getParent() != null && !path.getParent().isRootPath())")
            .addStatement("path = path.getParent()")
            .endControlFlow()
            .addStatement("return path.getSegmentName()")
            .build();
    }

    /**
     * {@code private int vouchedValueCap(DataFetchingEnvironment env)}: the most distinct vouched-for values
     * this operation admits: the runtime's {@code VouchedValueLimit} read through the error router's
     * {@code limitOf}, the one reading of a limit that fails closed.
     */
    private static MethodSpec vouchedValueCap(ClassName runtime, ClassName vouchedValueLimit, ClassName errorRouter) {
        return MethodSpec.methodBuilder("vouchedValueCap")
            .addModifiers(Modifier.PRIVATE)
            .returns(int.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return $T.$L($T.class, runtime.vouchedValueLimit().orElse(null),\n"
                    + "    hook -> hook.maxVouchedValues(env), env, $T.DEFAULT_VOUCHED_VALUE_LIMIT)",
                errorRouter, no.sikt.graphitron.emit.KeyLimitsEmitter.LIMIT_OF, vouchedValueLimit, runtime)
            .build();
    }

    /**
     * {@code public synchronized ConnectionKey closeVouched(VouchedSet<?> set)}: closes {@code set} and
     * answers its vouched key, the same key on every later call. The dispatch closes the set its lookup
     * field admitted into once it has walked its representations; a field the voucher routes closes the
     * set its batch was named for, after every parent of the level admitted.
     */
    private static MethodSpec closeVouched(TypeName keyType, TypeName vouchedSetType) {
        return MethodSpec.methodBuilder("closeVouched")
            .addModifiers(Modifier.PUBLIC, Modifier.SYNCHRONIZED)
            .returns(keyType)
            .addParameter(vouchedSetType, "set")
            .beginControlFlow("if (set.key == null)")
            .beginControlFlow("if (set.admitted.isEmpty())")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "The vouched-for set was closed with nothing admitted")
            .endControlFlow()
            .addStatement("set.key = set.close()")
            .addStatement("vouchedKeys.add(set.key)")
            .endControlFlow()
            .addStatement("return set.key")
            .addJavadoc("Closes {@code set}, if open, and answers its vouched key: every value it admitted, as\n"
                + "its accepting type's arm. A later admission in its lane starts the next set rather than\n"
                + "joining this one, since the key is a value the admitted loads already read under.\n"
                + "@param set a set an admission answered\n"
                + "@return the set's vouched key\n"
                + "@throws IllegalStateException when nothing was admitted\n")
            .build();
    }

    /**
     * {@code int keyIndex(ConnectionKey key)}: the number of {@code key} among the keys this request
     * named a loader by, in order of first use; the entity loader name's key segment.
     */
    private static MethodSpec keyIndex(TypeName keyType) {
        return MethodSpec.methodBuilder("keyIndex")
            .addModifiers(Modifier.PUBLIC)
            .returns(int.class)
            .addParameter(keyType, "key")
            .addStatement("return keyIndexes.computeIfAbsent(key, k -> nextKeyIndex.getAndIncrement())")
            .addJavadoc("The number of {@code key} among the keys this request named a loader by, in order of\n"
                + "first use: equal keys get one number, distinct keys distinct numbers, so a loader name\n"
                + "tells keys apart without naming any part of one.\n"
                + "@param key the connection key\n")
            .build();
    }

    /**
     * The consumer-implemented {@code FetcherErrorLog}: one abstract method, so it stays a
     * functional interface and every later hook point ({@code matched}, {@code tenantFailed}) is a
     * default method that breaks no implementor. {@code tenantFailed} exists only when
     * {@code tenantKey} is non-null (a {@code <tenantColumn>} build), typed with that key, so a
     * single-tenant build exposes no method that can never fire.
     */
    private static TypeSpec fetcherErrorLog(ClassName self, TypeName tenantKey) {
        var unmatched = MethodSpec.methodBuilder("unmatched")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .addParameter(Throwable.class, "thrown")
            .addParameter(String.class, "reference")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addJavadoc("Called once for each failure no {@code @error} mapping claims in a request, however\n"
                + "many fields it failed, in place of Graphitron's own log line: a batched query that\n"
                + "fails under 400 parents is 400 field errors quoting one reference, and one call here.\n"
                + "Graphitron logs nothing else about the exception, so the reference is the only thing\n"
                + "that joins a client's report to this log line."
                + (tenantKey == null ? "\n" : " The one exception is {@link #tenantFailed},\n"
                    + "whose default calls this once per failed tenant.\n")
                + "@param thrown the exception as the first field it failed caught it, message and cause\n"
                + "chain intact; a batch's failure arrives inside that field's own\n"
                + "{@link java.util.concurrent.CompletionException}\n"
                + "@param reference the text the client received after {@code \"Reference:\"}, in every\n"
                + "field error the failure produced\n"
                + "@param env the environment of the first field that failed with it (its path, field\n"
                + "definition and arguments)\n")
            .build();
        var matched = MethodSpec.methodBuilder("matched")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addParameter(Throwable.class, "thrown")
            .addParameter(Throwable.class, "claimed")
            .addParameter(String.class, "reference")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addJavadoc("Called once for each exception an {@code @error} handler catches in a request, however\n"
                + "many fields it failed. Graphitron logs nothing about a caught exception, which is right\n"
                + "for a business error the client is meant to handle; override this to log what a broad\n"
                + "handler last in a union (a catch-all) catches, so an outage does not reach only the\n"
                + "client. Does nothing by default. {@code VALIDATION} errors and the column-length check\n"
                + "are not exceptions and never reach it.\n"
                + "@param thrown the exception the fetcher threw, message and cause chain intact\n"
                + "@param claimed the exception the handler caught: {@code thrown} or a link of its cause\n"
                + "chain, and the source of the payload's error entry\n"
                + "@param reference the reference the client can be given for this error, the one\n"
                + "{@code FetcherErrorResponse.matchedMessage} receives\n"
                + "@param env the environment of the first field that failed with it\n")
            .build();
        var builder = TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("Decides how a fetcher exception is logged. By default Graphitron logs an exception no\n"
                + "{@code @error} mapping claims once per request at ERROR through the {@code ErrorRouter}\n"
                + "logger, and logs nothing about one a handler caught. A database failure's default line\n"
                + "is a one-line summary ({@code ErrorRouter.describe}: the field's path, the exception and\n"
                + "driver classes, the SQL state, the vendor code and the first line of the driver's\n"
                + "message), with the full exception, SQL statement included, at DEBUG under the same\n"
                + "reference; any other exception's default line carries its message and cause chain. An\n"
                + "exception message can carry row data, the first line of a driver's message included.\n"
                + "Give the runtime one of these\n"
                + "({@code GraphitronRuntime.withFetcherErrorLog}) to decide yourself what reaches your logs:\n"
                + "levels, sanitising and rate limiting are yours to build here. {@link #unmatched} is the\n"
                + "one abstract method, so a lambda is a complete log; it and {@link #matched} are each\n"
                + "called once per exception per request, however many fields the exception failed. The\n"
                + "client's response does not change either way.\n"
                + "\n"
                + "<p>The reference each method receives is minted by\n"
                + "{@code FetcherErrorResponse.reference}, so a runtime with a log and no response gets the\n"
                + "default, a random UUID.\n"
                + "\n"
                + "<p>On the escape-hatch engine, which has no runtime, put the log into each request's\n"
                + "{@code GraphQLContext} under this class. A request without that entry gets the default\n"
                + "line. If the log throws, the client still gets its response and Graphitron logs one\n"
                + "ERROR line naming the log's class, the class of what it threw and the reference; only\n"
                + "JVM-fatal errors propagate.\n")
            .addMethod(unmatched)
            .addMethod(matched);
        if (tenantKey != null) {
            builder.addMethod(MethodSpec.methodBuilder("tenantFailed")
                .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                .addParameter(tenantKey, "tenantKey")
                .addParameter(Throwable.class, "cause")
                .addParameter(String.class, "reference")
                .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
                .addStatement("unmatched(cause, reference, env)")
                .addJavadoc("Called once per tenant that failed or timed out in a field fanned out across\n"
                    + "tenants, in place of Graphitron's own log line. Defaults to {@link #unmatched};\n"
                    + "override it to log the tenant too.\n"
                    + "@param tenantKey the tenant whose part of the field did not arrive\n"
                    + "@param cause what the tenant's worker threw, or a\n"
                    + "{@link java.util.concurrent.TimeoutException} when it passed the fan-out deadline\n"
                    + "@param reference the text the client received after {@code \"Reference:\"}\n"
                    + "@param env the fanned field's environment\n")
                .build());
        }
        return builder.build();
    }

    /**
     * The consumer-implemented {@code FetcherErrorResponse}: default methods only, no abstract
     * one, so it is deliberately not a functional interface and a consumer overrides only what it
     * needs. The defaults spell Graphitron's client-facing text for a fetcher exception:
     * {@code ErrorRouter} calls a default instance when none is configured rather than restating
     * them. That includes the {@link #SERVICE_FAILED_NOTICE} the default {@code unmatchedMessage}
     * puts in front on a field {@code ownedConnections} reports as service-controlled. The one text
     * {@code ErrorRouter} settles itself is {@link #GENERIC_ERROR_MESSAGE} for a caught exception
     * with no message, before {@code matchedMessage} is asked, so the hook never sees a
     * {@code null} default.
     */
    private static TypeSpec fetcherErrorResponse(ClassName self, ClassName clientException,
                                                 ClassName ownedConnections) {
        var reference = MethodSpec.methodBuilder("reference")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(String.class)
            .addParameter(Throwable.class, "thrown")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return $T.randomUUID().toString()", UUID_CLASS)
            .addJavadoc("Mints the text that joins a client's report to your log line, once per exception and\n"
                + "request: an exception that fails many fields, as a failed batch does, is asked for once\n"
                + "and every one of its field errors quotes the answer. (Two fields that fail with it at\n"
                + "the same moment can each ask; one answer stands and the other is discarded.)\n"
                + "The same reference reaches the {@code FetcherErrorLog}, {@code matchedMessage}\n"
                + "and {@code unmatchedMessage}. The default is a random UUID; a trace id lets an operator\n"
                + "go straight from a support ticket to the trace. A fetcher may run on a thread that does not carry the\n"
                + "request's tracing context, so read the trace id from the request's {@code GraphQLContext}.\n"
                + "@param thrown the exception the reference is for: a caught error's source, or the\n"
                + "exception no handler caught, as the first field it failed caught it\n"
                + "@param env the environment of the first field that failed with it\n"
                + "@return the reference; {@code null} falls back to the default\n")
            .build();
        var matchedMessage = MethodSpec.methodBuilder("matchedMessage")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(String.class)
            .addParameter(Throwable.class, "source")
            .addParameter(String.class, "defaultMessage")
            .addParameter(String.class, "reference")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return defaultMessage")
            .addJavadoc("The {@code message:} of an error a handler caught, called when the field is read. Return\n"
                + "{@code defaultMessage} for the errors you leave alone.\n"
                + "@param source the exception the handler caught, the error entry's source\n"
                + "@param defaultMessage what Graphitron returns without this method: the handler's\n"
                + "{@code description:}, else the exception's own message, else, when that is\n"
                + "{@code null}, {@code \"$L\"}; never {@code null}\n"
                + "@param reference the reference minted for {@code source}, the one the log received\n"
                + "@param env the {@code message} field's environment; {@code env.getParentType()} is the\n"
                + "{@code @error} type\n"
                + "@return the client's message; {@code null} falls back to {@code defaultMessage}\n",
                GENERIC_ERROR_MESSAGE)
            .build();
        var clientErrorMessage = MethodSpec.methodBuilder("clientErrorMessage")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(String.class)
            .addParameter(clientException, "error")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return error.getMessage()")
            .addJavadoc("The top-level error's message for a client error no handler caught, for example a\n"
                + "tenant the connection source refuses. Called once per such error, with the client\n"
                + "exception found on the cause chain. All of Graphitron's client errors are one class,\n"
                + "so tell them apart by message; that text is Graphitron's and may be reworded in a\n"
                + "release, so match it loosely and return\n"
                + "{@code FetcherErrorResponse.super.clientErrorMessage(error, env)} when nothing matches.\n"
                + "There is no reference: Graphitron neither logs these errors nor gives them one.\n"
                + "@param error the client exception no handler caught\n"
                + "@param env the failing field's environment\n"
                + "@return the client's message; {@code null} falls back to the exception's own message\n")
            .build();
        var unmatchedMessage = MethodSpec.methodBuilder("unmatchedMessage")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(String.class)
            .addParameter(Throwable.class, "thrown")
            .addParameter(String.class, "reference")
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T message = $S + reference + $S", String.class, GENERIC_ERROR_MESSAGE + " Reference: ", ".")
            .addStatement("return $T.isServiceControlled(env) ? $S + message : message",
                ownedConnections, SERVICE_FAILED_NOTICE)
            .addJavadoc("The top-level error's message when no handler caught the exception. The default is\n"
                + "{@code \"An error occurred. Reference: <reference>.\"}; on a mutation field whose\n"
                + "{@code @service} says {@code transactionControl: SERVICE}, or a field under one, it puts\n"
                + "{@code \"$L\"} in front, because\n"
                + "graphitron opened no transaction there and what the service committed stands. An\n"
                + "override decides the whole text on every field; to give a notice of your own on those\n"
                + "fields, ask {@link $T#isServiceControlled}. It is the client-facing text of a fault\n"
                + "nobody planned for, so do not put the exception's message in it unless you know what it\n"
                + "contains.\n"
                + "@param thrown the exception the fetcher threw\n"
                + "@param reference the reference minted for {@code thrown}, the one the log received\n"
                + "@param env the failing field's environment\n"
                + "@return the client's message; {@code null} falls back to the default\n",
                SERVICE_FAILED_NOTICE.strip(), ownedConnections)
            .build();
        return TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("Decides what the client reads for a fetcher exception: its reference, the\n"
                + "{@code message:} of an error a handler caught, the top-level message of a client error\n"
                + "none caught, and of anything else none caught. Every method has a default reproducing\n"
                + "what Graphitron does without one, so override only what you need. Give the runtime one\n"
                + "of these\n"
                + "({@code GraphitronRuntime.withFetcherErrorResponse}); on the escape-hatch engine, which\n"
                + "has no runtime, put it into each request's {@code GraphQLContext} under this class.\n"
                + "\n"
                + "<p>If a method throws or returns {@code null}, the client gets the default text and\n"
                + "Graphitron logs one ERROR line naming the response's class, the class of what it threw\n"
                + "and the reference (the field's path, for {@code clientErrorMessage}); only JVM-fatal errors\n"
                + "propagate.\n")
            .addMethod(reference)
            .addMethod(matchedMessage)
            .addMethod(clientErrorMessage)
            .addMethod(unmatchedMessage)
            .build();
    }

    /**
     * The consumer-implemented {@code BatchSizeLimit}: one abstract method and nothing else, so a
     * lambda is a complete limit. It carries only the consumer's contract; graphitron's call into
     * it, with its containment, is {@code ErrorRouter.loaderOptions}.
     */
    private static TypeSpec batchSizeLimit(ClassName self) {
        var maxBatchSize = MethodSpec.methodBuilder("maxBatchSize")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .returns(int.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addJavadoc("The most keys one batched query for this field may carry. Asked once per batched\n"
                + "field per request, when the first field that needs the batch is fetched, so the answer\n"
                + "can depend on the field ({@code env.getFieldDefinition()},\n"
                + "{@code env.getExecutionStepInfo()}) and on the request.\n"
                + "@param env the environment of the first field that needed the batch\n"
                + "@return the limit; a value below 1 means no limit\n")
            .build();
        return TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("Bounds how many keys one batched query carries. A {@code @splitQuery} or batched\n"
                + "{@code @service} child runs once for every parent in the request, so by default one\n"
                + "query carries every parent's key: 2,000 parents are one statement with 2,000 keys. Give\n"
                + "the runtime one of these ({@code GraphitronRuntime.withBatchSizeLimit}) and a batch over\n"
                + "the limit runs as several queries of at most that many keys, one after another; each\n"
                + "parent still gets its own rows. For a {@code @service} child it is the service method\n"
                + "that is called once per chunk of keys. A query that fails takes down only the fields\n"
                + "whose keys were in it, and the chunks after it still run.\n"
                + "\n"
                + "<p>On the escape-hatch engine, which has no runtime, put the limit into each request's\n"
                + "{@code GraphQLContext} under this class. If the limit throws, the batch is unbounded and\n"
                + "Graphitron logs one ERROR line naming the limit's class, the class of what it threw and\n"
                + "the field's path; only JVM-fatal errors propagate.\n")
            .addMethod(maxBatchSize)
            .build();
    }

    /**
     * The consumer-implemented {@code VouchedValueLimit}, in a build that accepts vouchers: one abstract
     * method and nothing else, so a lambda is a complete limit. It carries only the consumer's contract;
     * the call into it, contained by the error router, is the carrier's {@code vouchedValueCap}.
     */
    private static TypeSpec vouchedValueLimit(ClassName self) {
        var maxVouchedValues = MethodSpec.methodBuilder("maxVouchedValues")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .returns(int.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addJavadoc("The most distinct vouched-for values one vouched-for set admits. Asked once per operation,\n"
                + "when the first voucher is admitted, with that lookup field's environment, and held for the\n"
                + "operation, so the answer can depend on the request (a larger one for a batch\n"
                + "integration, say) but never changes partway through it.\n"
                + "@param env the environment of the {@code _entities} field that admitted the first voucher\n"
                + "@return the limit; a value below 1 admits no value, so every vouched representation fails\n"
                + "as past it; answer {@code Integer.MAX_VALUE} for no practical bound\n")
            .build();
        return TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("Caps how many distinct vouched-for values one vouched-for set admits. A router batches every\n"
                + "representation bound for this subgraph into one {@code _entities} call, so a list whose\n"
                + "rows were vouched for different owners, or a voucher per row, presents a value per row.\n"
                + "Every value a set admits is read on one vouched connection, its connection key, mounted for\n"
                + "the whole set, and every row read under the database's policies tests membership in it, so\n"
                + "the cap bounds what one connection key costs the database. An operation can hold several\n"
                + "sets side by side, two aliased {@code _entities} fields, or a type a voucher guards whole\n"
                + "and a field a voucher guards in one fetch, and each is capped on its own. It grants\n"
                + "nothing: every admitted value was vouched for to the same caller.\n"
                + "\n"
                + "<p>Give the runtime one of these ({@code GraphitronRuntime.withVouchedValueLimit}); without\n"
                + "one a set admits {@value $T#DEFAULT_VOUCHED_VALUE_LIMIT} values. The first values in\n"
                + "representation order fill the set; a representation whose value is past the cap answers\n"
                + "{@code null} and an error at its own index, naming the limit and no value, and takes no\n"
                + "connection. Unlike {@code BatchSizeLimit} it fails closed: an answer below 1 admits no\n"
                + "value. If the limit throws, the default stands and Graphitron logs one ERROR line naming\n"
                + "the limit's class, the class of what it threw and the field's path; only JVM-fatal errors\n"
                + "propagate.\n", ClassName.get(self.packageName(), RUNTIME_CLASS_NAME))
            .addMethod(maxVouchedValues)
            .build();
    }

    /** The in-band per-tenant failure marker {@code collapseFanOut} turns into a null element + error. */
    private static TypeSpec fanOutFailureType() {
        return TypeSpec.classBuilder("FanOutFailure")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("One failed or timed-out tenant in a fan-out union, travelling in-band through the\n"
                + "element lists until {@link #collapseFanOut} turns it into a null element plus a\n"
                + "path-bearing error. Carries only the redacted facts (correlation id, classification);\n"
                + "the cause and the tenant key stay in the server log.\n")
            .addField(FieldSpec.builder(String.class, "FAILED",
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$S", FAN_OUT_FAILED_CLASSIFICATION)
                .addJavadoc("The {@code extensions.classification} value for a tenant whose worker threw.\n")
                .build())
            .addField(FieldSpec.builder(String.class, "TIMED_OUT",
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$S", FAN_OUT_TIMED_OUT_CLASSIFICATION)
                .addJavadoc("The {@code extensions.classification} value for a tenant past the scatter deadline.\n")
                .build())
            .addField(FieldSpec.builder(String.class, "correlationId", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(String.class, "classification", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PRIVATE)
                .addParameter(String.class, "correlationId")
                .addParameter(String.class, "classification")
                .addStatement("this.correlationId = correlationId")
                .addStatement("this.classification = classification")
                .build())
            .addMethod(MethodSpec.methodBuilder("correlationId")
                .addModifiers(Modifier.PUBLIC)
                .returns(String.class)
                .addStatement("return correlationId")
                .addJavadoc("The reference logged with the failure's cause in the server log.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("classification")
                .addModifiers(Modifier.PUBLIC)
                .returns(String.class)
                .addStatement("return classification")
                .addJavadoc("Machine-readable failure kind for the error's {@code extensions}.\n")
                .build())
            .build();
    }

    /**
     * {@code <R> List<Outcome<R>> scatter(Collection<K> keys, Function<DSLContext, R> perTenant,
     * boolean readAfter)}: the one place concurrency lives in the runtime. Every distinct key gets one
     * worker on the runtime's bounded fan-out executor, each with a {@code Slot} the join and the worker
     * settle by compare-and-set; each worker resolves its {@code DSLContext} through {@code entryFor}
     * so the pin-and-mount recipe stays single-sourced and per-tenant RLS composes unchanged. The
     * calling dispatch thread blocks in the join until every worker completes or the deadline passes,
     * then returns outcomes in key iteration order. Policy-neutral about partial failure: every tenant
     * ends as exactly one {@code Outcome}, nothing is dropped or cancelled at this layer, and the caller
     * decides what a {@code Failed} or {@code TimedOut} tenant means.
     */
    private static MethodSpec scatterMethod(ClassName self, TypeName tenantKey, ClassName connectionKey) {
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var outcomeOfR = ParameterizedTypeName.get(outcome, r);
        var slot = self.nestedClass(SLOT_CLASS_NAME);
        return MethodSpec.methodBuilder("scatter")
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(LIST, outcomeOfR))
            .addParameter(ParameterizedTypeName.get(COLLECTION, tenantKey), "keys")
            .addParameter(ParameterizedTypeName.get(FUNCTION, DSL_CONTEXT, r), "perTenant")
            .addParameter(boolean.class, "readAfter")
            .beginControlFlow("if ($T.TRUE.equals(SCATTER_WORKER.get()))", Boolean.class)
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "scatter is not re-entrant: a perTenant body must never call scatter (a bounded pool"
                    + " waiting on itself deadlocks).")
            .endControlFlow()
            .addComment("Distinct keys, one worker each, in the caller's iteration order: a duplicate key")
            .addComment("would put a second concurrent worker on one pinned connection.")
            .addStatement("$T<$T> order = new $T<>(new $T<>(keys))", LIST, tenantKey, ARRAY_LIST, LINKED_HASH_SET)
            .addStatement("$T<$T<$T>> futures = new $T<>(order.size())",
                LIST, COMPLETABLE_FUTURE, outcomeOfR, ARRAY_LIST)
            .addStatement("$T<$T> slots = new $T<>(order.size())", LIST, slot, ARRAY_LIST)
            .addComment("Workers enlist on the mutation field that dispatched them, captured here on the")
            .addComment("dispatch thread, never on whatever field is active when a straggler resumes.")
            .addStatement("$T dispatching = activeField", self.nestedClass(MutationFieldScopeEmitter.FIELD_SCOPE_CLASS_NAME))
            .addComment("A worker releases the connection it minted when it finishes, unless something the")
            .addComment("request selects reads on it afterwards, or it carries a mutation field's transaction,")
            .addComment("which the field's settle ends and, under ROLLBACK_ONLY, later fields read.")
            .addStatement("boolean releaseEarly = !readAfter && dispatching == null")
            .addStatement("int submitted = 0")
            .beginControlFlow("try")
            .beginControlFlow("while (submitted < order.size())")
            .addStatement("$T key = order.get(submitted)", tenantKey)
            .addStatement("$T slot = new $T($T.forTenant(key))", slot, slot, connectionKey)
            .addStatement("futures.add($T.supplyAsync(() -> scatterWorker(key, perTenant, dispatching, slot,"
                + " releaseEarly), runtime.fanOutExecutor()))", COMPLETABLE_FUTURE)
            .addStatement("slots.add(slot)")
            .addStatement("submitted++")
            .endControlFlow()
            .nextControlFlow("catch ($T e)", ClassName.get("java.util.concurrent", "RejectedExecutionException"))
            .addComment("A consumer-supplied executor rejected mid-submit (the runtime's own bounded pool")
            .addComment("never rejects); already-submitted workers may be running. Time them out as the join")
            .addComment("does, so no connection one of them may still run on is handed out again, then")
            .addComment("propagate: the fanned field fails as one unit.")
            .beginControlFlow("for ($T submittedSlot : slots)", slot)
            .addStatement("timeOut(submittedSlot)")
            .endControlFlow()
            .addStatement("throw e")
            .endControlFlow()
            .addStatement("long deadline = $T.nanoTime() + runtime.fanOutTimeout().toNanos()", System.class)
            .addStatement("$T<$T> outcomes = new $T<>(order.size())", LIST, outcomeOfR, ARRAY_LIST)
            .beginControlFlow("for (int i = 0; i < order.size(); i++)")
            .addStatement("$T key = order.get(i)", tenantKey)
            .beginControlFlow("try")
            .addStatement("outcomes.add(futures.get(i).get($T.max(0L, deadline - $T.nanoTime()), $T.NANOSECONDS))",
                Math.class, System.class, TIME_UNIT)
            .nextControlFlow("catch ($T e)", TIMEOUT_EXCEPTION)
            .addComment("The join stops waiting; the worker is not interrupted (a JDBC call cannot be safely")
            .addComment("killed). Its connection is marked, taken out of the map and aborted, never handed out again.")
            .addStatement("timeOut(slots.get(i))")
            .addStatement("outcomes.add(new Outcome.TimedOut<>(key))")
            .nextControlFlow("catch ($T e)", EXECUTION_EXCEPTION)
            .addComment("Defensive: the worker catches Throwable itself; only an executor-level failure lands here.")
            .addStatement("outcomes.add(new Outcome.Failed<>(key, e.getCause()))")
            .nextControlFlow("catch ($T e)", InterruptedException.class)
            .addComment("The join stopped waiting (and the re-set interrupt makes every following get throw")
            .addComment("immediately), but no worker is stopped: time the worker out exactly as the deadline")
            .addComment("does. Failed-vs-TimedOut on the outcome is caller policy; the time-out is the")
            .addComment("load-bearing part.")
            .addStatement("$T.currentThread().interrupt()", Thread.class)
            .addStatement("timeOut(slots.get(i))")
            .addStatement("outcomes.add(new Outcome.Failed<>(key, e))")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return outcomes")
            .addJavadoc("Runs {@code perTenant} once per distinct key on the runtime's bounded fan-out\n"
                + "executor, each worker on its own tenant's pinned connection (resolved through the carrier's\n"
                + "one acquisition, so per-tenant session identity and RLS compose unchanged), and blocks\n"
                + "until every worker completes or the deadline passes. Outcomes come back in the iteration\n"
                + "order of {@code keys} (duplicates collapse to the first occurrence), one per key:\n"
                + "{@code Success} (an empty result is a Success carrying an empty value, distinct from\n"
                + "failure), {@code Failed} (the worker threw; the cause is carried, never swallowed), or\n"
                + "{@code TimedOut} (the deadline passed first; the worker is not interrupted, its\n"
                + "connection is never handed out again and is aborted, and a later ask of the key gets a\n"
                + "connection of its own). Policy-neutral about partial failure: nothing is dropped or\n"
                + "cancelled here, and the caller decides what non-success means.\n"
                + "<p>A worker releases the connection it minted when it finishes, where {@code readAfter} is\n"
                + "false and no mutation field dispatched the scatter; a connection the operation held before\n"
                + "the scatter is left for {@link #releaseAll}, as is every connection otherwise.\n"
                + "Workers never touch the default connection, and the dispatch thread is blocked inside\n"
                + "the join for the scatter's whole duration. Not re-entrant: a {@code perTenant} body\n"
                + "calling scatter throws immediately rather than deadlocking the bounded pool.\n"
                + "@param keys the fan-out domain, iterated in order; duplicates collapse\n"
                + "@param perTenant the per-tenant unit of work, handed only the keyed {@code DSLContext}\n"
                + "@param readAfter whether something the request selects reads on a worker's connection after\n"
                + "the scatter returns, so each is held to the operation's end\n")
            .build();
    }

    /** The scatter worker body: marker for the re-entrancy guard, Success/Failed fold, never throws. */
    private static MethodSpec scatterWorkerMethod(ClassName self, TypeName tenantKey) {
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var slot = self.nestedClass(SLOT_CLASS_NAME);
        return MethodSpec.methodBuilder("scatterWorker")
            .addModifiers(Modifier.PRIVATE)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(outcome, r))
            .addParameter(tenantKey, "key")
            .addParameter(ParameterizedTypeName.get(FUNCTION, DSL_CONTEXT, r), "perTenant")
            .addParameter(self.nestedClass(MutationFieldScopeEmitter.FIELD_SCOPE_CLASS_NAME), "dispatching")
            .addParameter(slot, "slot")
            .addParameter(boolean.class, "releaseEarly")
            .addStatement("SCATTER_WORKER.set($T.TRUE)", Boolean.class)
            .addStatement("SCATTER_FIELD.set(dispatching)")
            .beginControlFlow("try")
            .addStatement("$T entry = entryFor(slot.key, slot)", self.nestedClass("Entry"))
            .beginControlFlow("if (entry == null || slot.state.get() == $T.TIMED_OUT)", slot)
            .addComment("The join timed this worker out before or as it resolved: it runs nothing, and its")
            .addComment("outcome is the join's.")
            .addStatement("return new Outcome.TimedOut<>(key)")
            .endControlFlow()
            .addStatement("return new Outcome.Success<>(key, perTenant.apply(enlist(slot.key, entry)))")
            .nextControlFlow("catch ($T cause)", Throwable.class)
            .addStatement("return new Outcome.Failed<>(key, cause)")
            .nextControlFlow("finally")
            .addStatement("SCATTER_WORKER.remove()")
            .addStatement("SCATTER_FIELD.remove()")
            .addStatement("finishWorker(slot, releaseEarly)")
            .endControlFlow()
            .addJavadoc("One tenant's unit of work on a fan-out executor thread: resolve the key's entry\n"
                + "bound to {@code slot}, apply {@code perTenant}, fold the result or any throwable into\n"
                + "exactly one {@code Outcome}, and settle the slot as the worker returns. Never throws;\n"
                + "the cause travels on the {@code Failed} arm.\n")
            .build();
    }

    /**
     * {@code private void timeOut(Slot slot)}: the join's side of a worker that missed its deadline.
     * A slot not yet bound is marked so its worker never resolves an entry; a bound one has its
     * entry marked, taken out of the map and owned by the straggler set until it is aborted.
     */
    private static MethodSpec timeOutMethod(ClassName self) {
        var slot = self.nestedClass(SLOT_CLASS_NAME);
        return MethodSpec.methodBuilder("timeOut")
            .addModifiers(Modifier.PRIVATE)
            .addParameter(slot, "slot")
            .beginControlFlow("while (true)")
            .addStatement("int state = slot.state.get()")
            .beginControlFlow("if (state == $T.RUNNING)", slot)
            .beginControlFlow("if (slot.state.compareAndSet($T.RUNNING, $T.TIMED_OUT))", slot, slot)
            .addStatement("return")
            .endControlFlow()
            .nextControlFlow("else if (state == $T.BOUND)", slot)
            .addStatement("$T entry = slot.entry", self.nestedClass("Entry"))
            .beginControlFlow("if (slot.state.compareAndSet($T.BOUND, $T.TIMED_OUT))", slot, slot)
            .addComment("The worker may still be executing on the connection: never hand it out again, and")
            .addComment("let a later ask of the key mint its own. Its worker aborts it when it returns, and")
            .addComment("releaseAll aborts it if that never happens.")
            .addStatement("entry.timedOut = true")
            .addStatement("entries.remove(slot.key, entry)")
            .addStatement("stragglers.add(entry)")
            .addStatement("return")
            .endControlFlow()
            .nextControlFlow("else")
            .addComment("Already done, or already timed out.")
            .addStatement("return")
            .endControlFlow()
            .endControlFlow()
            .addJavadoc("Times out a scatter worker the join stopped waiting for. The entry's flag is the one\n"
                + "mark of a timed-out connection; the slot's state covers only a worker that has not bound\n"
                + "one yet.\n")
            .build();
    }

    /**
     * {@code private void finishWorker(Slot slot, boolean releaseEarly)}: the worker's side as it
     * returns. A worker done in time releases the entry it minted where {@code releaseEarly}; a
     * worker the join timed out after it bound aborts its entry.
     */
    private static MethodSpec finishWorkerMethod(ClassName self) {
        var slot = self.nestedClass(SLOT_CLASS_NAME);
        var entryType = self.nestedClass("Entry");
        return MethodSpec.methodBuilder("finishWorker")
            .addModifiers(Modifier.PRIVATE)
            .addParameter(slot, "slot")
            .addParameter(boolean.class, "releaseEarly")
            .beginControlFlow("if (slot.state.compareAndSet($T.BOUND, $T.DONE))", slot, slot)
            .addStatement("$T entry = slot.entry", entryType)
            .addComment("Only an entry this worker minted: one the operation held before the scatter is")
            .addComment("left for releaseAll. Out of the map first, so a later ask of the key mints afresh;")
            .addComment("the remove hands the entry to exactly one releaser, against releaseAll's drain.")
            .beginControlFlow("if (releaseEarly && entry.mintedBy == slot && entries.remove(slot.key, entry))")
            .beginControlFlow("try")
            .addStatement("entry.pinned.release()")
            .nextControlFlow("catch ($T e)", RuntimeException.class)
            .addComment("release() already discarded the connection; releaseAll surfaces the failure.")
            .addStatement("releaseFailures.add(e)")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("if (slot.state.compareAndSet($T.RUNNING, $T.DONE))", slot, slot)
            .addComment("It bound no entry: it failed before resolving one.")
            .addStatement("return")
            .endControlFlow()
            .addStatement("$T entry = slot.entry", entryType)
            .beginControlFlow("if (entry != null)")
            .addComment("Timed out after it bound: this worker no longer runs on the connection, so its abort")
            .addComment("cuts nothing short.")
            .addStatement("stragglers.remove(entry)")
            .addStatement("entry.pinned.abort()")
            .endControlFlow()
            .addJavadoc("Settles a scatter worker's slot as the worker returns: releases the connection it\n"
                + "minted where the scatter releases early, aborts the one it ran on where the join timed it\n"
                + "out.\n")
            .build();
    }

    /** {@code Slot}: one scatter worker's state, which the join and the worker settle by compare-and-set. */
    private static TypeSpec slotType(ClassName self, ClassName connectionKey) {
        var entryType = self.nestedClass("Entry");
        return TypeSpec.classBuilder(SLOT_CLASS_NAME)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("One scatter worker's state: running, bound to the entry it runs on, timed out by the\n"
                + "join, or done. The join and the worker move it by compare-and-set, so exactly one of them\n"
                + "decides what becomes of the worker's connection.\n")
            .addField(FieldSpec.builder(int.class, "RUNNING", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("0").build())
            .addField(FieldSpec.builder(int.class, "BOUND", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("1").build())
            .addField(FieldSpec.builder(int.class, "TIMED_OUT", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("2").build())
            .addField(FieldSpec.builder(int.class, "DONE", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("3").build())
            .addField(FieldSpec.builder(connectionKey, "key", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(ATOMIC_INTEGER, "state", Modifier.PRIVATE, Modifier.FINAL)
                .initializer("new $T(RUNNING)", ATOMIC_INTEGER).build())
            .addField(FieldSpec.builder(entryType, "entry", Modifier.PRIVATE, Modifier.VOLATILE)
                .addJavadoc("The entry the worker runs on, once bound; written before the state says so.\n")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PRIVATE)
                .addParameter(connectionKey, "key")
                .addStatement("this.key = key")
                .build())
            .addMethod(MethodSpec.methodBuilder("bind")
                .addModifiers(Modifier.PRIVATE)
                .returns(boolean.class)
                .addParameter(entryType, "bound")
                .addStatement("entry = bound")
                .beginControlFlow("if (state.compareAndSet(RUNNING, BOUND))")
                .addStatement("return true")
                .endControlFlow()
                .addComment("Timed out first: the worker runs on nothing, and owes no entry an abort.")
                .addStatement("entry = null")
                .addStatement("return false")
                .addJavadoc("Binds the worker to the entry it runs on, unless the join timed it out first.\n")
                .build())
            .build();
    }

    /** A static set of {@code Type.field} coordinates on the carrier, written in sorted order. */
    private static FieldSpec coordinateSet(String name, java.util.Set<String> coordinates, String javadoc) {
        var sorted = new java.util.TreeSet<>(coordinates);
        var initializer = CodeBlock.builder().add("$T.of(", SET);
        boolean first = true;
        for (String coordinate : sorted) {
            initializer.add(first ? "$S" : ", $S", coordinate);
            first = false;
        }
        return FieldSpec.builder(ParameterizedTypeName.get(SET, ClassName.get(String.class)), name,
                Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer(initializer.add(")").build())
            .addJavadoc(javadoc)
            .build();
    }

    /**
     * {@code public static boolean readsAfterFanOut(DataFetchingEnvironment env)}: whether a fanned
     * field's selection reads on a tenant's connection after its scatter returns.
     */
    private static MethodSpec readsAfterFanOut() {
        return MethodSpec.methodBuilder("readsAfterFanOut")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return readsHandedDownKey(env.getSelectionSet().getImmediateFields())")
            .addJavadoc("Whether the fanned field's selection reads on a tenant's connection after the scatter\n"
                + "returns: whether it selects a producer that runs on the key its parent row hands down,\n"
                + "other than below a producer whose rows carry a key of their own. It reads what is\n"
                + "selected, {@code @skip} and {@code @include} already applied, not what will run, so it\n"
                + "may hold a connection longer than needed and never lets a field read on a released one.\n"
                + "@param env the fanned field's environment, a batch's under a batched fan-out\n")
            .build();
    }

    /** The walk {@link #readsAfterFanOut} starts: one level of a selection, descending as it goes. */
    private static MethodSpec readsHandedDownKey() {
        var selectedField = ClassName.get("graphql.schema", "SelectedField");
        return MethodSpec.methodBuilder("readsHandedDownKey")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(ParameterizedTypeName.get(LIST, selectedField), "fields")
            .beginControlFlow("for ($T field : fields)", selectedField)
            .addStatement("$T<$T> types = field.getObjectTypeNames()", LIST, String.class)
            .addComment("A field naming several object types reads on the key where any one is a reader, and")
            .addComment("cuts the path off only where every one is a minter.")
            .addStatement("boolean mintsUnderEvery = !types.isEmpty()")
            .beginControlFlow("for ($T type : types)", String.class)
            .addStatement("$T coordinate = type + $S + field.getName()", String.class, ".")
            .beginControlFlow("if ($L.contains(coordinate))", FAN_OUT_READERS)
            .addStatement("return true")
            .endControlFlow()
            .beginControlFlow("if (!$L.contains(coordinate))", FAN_OUT_MINTERS)
            .addStatement("mintsUnderEvery = false")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (!mintsUnderEvery && readsHandedDownKey(field.getSelectionSet().getImmediateFields()))")
            .addStatement("return true")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return false")
            .addJavadoc("Whether {@code fields}, or what is selected below them short of a producer minting a\n"
                + "key of its own, name a producer reading on the key handed down.\n")
            .build();
    }

    /**
     * The per-tenant scatter outcome taxonomy: a sealed interface with one arm per way a tenant's
     * unit of work can end. Emitted as final classes with record-style accessors (the generated
     * output targets Java 17 and the emitter writes explicit classes); all three arms live in this
     * compilation unit, so the sealed interface needs no {@code permits} clause.
     */
    private static TypeSpec outcomeType(ClassName self, TypeName tenantKey) {
        var r = com.palantir.javapoet.TypeVariableName.get("R");
        var outcome = self.nestedClass("Outcome");
        var outcomeOfR = ParameterizedTypeName.get(outcome, r);

        var keyAccessor = MethodSpec.methodBuilder("key")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .returns(tenantKey)
            .addJavadoc("The tenant key this outcome belongs to.\n")
            .build();

        var success = TypeSpec.classBuilder("Success")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariable(r)
            .addSuperinterface(outcomeOfR)
            .addJavadoc("The worker completed; {@code value} is {@code perTenant}'s result. An empty result\n"
                + "is a Success carrying an empty value, distinct from {@code Failed}: conflating the two\n"
                + "is exactly the incomplete-presented-as-complete confusion the error posture prevents.\n")
            .addField(FieldSpec.builder(tenantKey, "key", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(r, "value", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(tenantKey, "key")
                .addParameter(r, "value")
                .addStatement("this.key = key")
                .addStatement("this.value = value")
                .build())
            .addMethod(MethodSpec.methodBuilder("key")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(tenantKey)
                .addStatement("return key")
                .build())
            .addMethod(MethodSpec.methodBuilder("value")
                .addModifiers(Modifier.PUBLIC)
                .returns(r)
                .addStatement("return value")
                .addJavadoc("The worker's result; may be an empty collection, never a signal of failure.\n")
                .build())
            .build();

        var failed = TypeSpec.classBuilder("Failed")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariable(r)
            .addSuperinterface(outcomeOfR)
            .addJavadoc("The worker threw; {@code cause} carries the throwable, never swallowed.\n")
            .addField(FieldSpec.builder(tenantKey, "key", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(Throwable.class, "cause", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(tenantKey, "key")
                .addParameter(Throwable.class, "cause")
                .addStatement("this.key = key")
                .addStatement("this.cause = cause")
                .build())
            .addMethod(MethodSpec.methodBuilder("key")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(tenantKey)
                .addStatement("return key")
                .build())
            .addMethod(MethodSpec.methodBuilder("cause")
                .addModifiers(Modifier.PUBLIC)
                .returns(Throwable.class)
                .addStatement("return cause")
                .addJavadoc("What the worker threw.\n")
                .build())
            .build();

        var timedOut = TypeSpec.classBuilder("TimedOut")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariable(r)
            .addSuperinterface(outcomeOfR)
            .addJavadoc("The scatter deadline passed before the worker completed. The join stopped waiting;\n"
                + "the worker was not stopped, and its connection is never handed out again and is aborted;\n"
                + "a later ask of the key gets a connection of its own.\n")
            .addField(FieldSpec.builder(tenantKey, "key", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(tenantKey, "key")
                .addStatement("this.key = key")
                .build())
            .addMethod(MethodSpec.methodBuilder("key")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(tenantKey)
                .addStatement("return key")
                .build())
            .build();

        return TypeSpec.interfaceBuilder("Outcome")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.SEALED)
            .addTypeVariable(r)
            .addJavadoc("One tenant's {@link #scatter} outcome: exactly one arm per key. The substrate\n"
                + "reports; the caller decides what non-success means (partial data, a request error,\n"
                + "anything between); no outcome is ever dropped silently at this layer.\n")
            .addMethod(keyAccessor)
            .addType(success)
            .addType(failed)
            .addType(timedOut)
            .build();
    }

    /**
     * {@code static DSLContext dslFor(DataFetchingEnvironment env, T tenantKey)}: the one-call
     * routed acquisition emitted fetcher sites use. Resolves the carrier off the GraphQL
     * context and pins the key's connection, wrapping the checked acquisition failure in jOOQ's
     * {@code DataAccessException} so batch rows methods and dispatch surfaces (which declare no
     * checked exceptions) route it through the same redaction contract as any data-access fault.
     */
    private static MethodSpec staticDslFor(ClassName self, TypeName tenantKey) {
        return MethodSpec.methodBuilder("dslFor")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(tenantKey, "tenantKey")
            .beginControlFlow("try")
            .addStatement("return of(env).dslFor(tenantKey)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S + tenantKey, e)", DATA_ACCESS_EXCEPTION,
                "Acquiring the routed connection failed for tenant key: ")
            .endControlFlow()
            .addJavadoc("Routed acquisition for emitted fetcher sites: {@link #of} + {@link #dslFor(Object)},\n"
                + "with the checked acquisition failure wrapped unchecked.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param tenantKey the divined tenant value\n")
            .build();
    }

    /**
     * {@code DSLContext dslFor(ConnectionKey key)}: the carrier's keyed acquisition taking the key a
     * fetcher built, every part of it, rather than one part to build the key from; a drop-in beside
     * {@code dslFor(tenantKey)}, which goes when its last caller does.
     */
    private static MethodSpec keyedDslFor(ClassName connectionKey) {
        return MethodSpec.methodBuilder("dslFor")
            .addModifiers(Modifier.PUBLIC)
            .returns(DSL_CONTEXT)
            .addParameter(connectionKey, "key")
            .addException(SQL_EXCEPTION)
            .addStatement("return enlist(key, entryFor(key))")
            .addJavadoc("Returns the provider-bound {@code DSLContext} for {@code key}, pinning and mounting one\n"
                + "connection for it on first use and reusing it thereafter.\n"
                + "@param key the connection key the fetcher built; a tenant outside the request's set raises\n"
                + "before any SQL\n")
            .build();
    }

    /** The refusal when an operation carries both the carrier and a caller-supplied {@code DSLContext}. */
    static final String MISMATCHED_MODES =
        "Both graphitron-owned acquisition and a caller-supplied DSLContext are present: the"
            + " operation was built with Graphitron.newExecutionInput(dsl, ...) but executed"
            + " through GraphitronRuntime.newGraphQL(...). Pick one mode: newOwnedExecutionInput"
            + " with runtime.newGraphQL(schema), or newExecutionInput(dsl) with"
            + " Graphitron.newGraphQL().";

    /** The refusal when an operation carries neither the carrier nor a caller-supplied {@code DSLContext}. */
    static final String NO_DSL_CONTEXT =
        "No DSLContext available: the operation ran through neither graphitron-owned"
            + " acquisition (Graphitron.newOwnedExecutionInput(...) with"
            + " GraphitronRuntime.newGraphQL(schema)) nor the escape hatch"
            + " (Graphitron.newExecutionInput(dsl, ...) with Graphitron.newGraphQL()).";

    /** The refusal when the escape hatch is asked for a key with parts, which only a source can serve. */
    static final String KEYED_NEEDS_OWNED =
        "A connection key with parts needs graphitron's owned connections"
            + " (Graphitron.newOwnedExecutionInput(...) with GraphitronRuntime.newGraphQL(schema)); the caller-supplied"
            + " DSLContext of Graphitron.newExecutionInput(dsl, ...) serves only the key with no parts. Key: ";

    /**
     * {@code static DSLContext dslFor(DataFetchingEnvironment env, ConnectionKey key)}: the one point a
     * fetcher reaches a connection by, in every build. With the carrier in the GraphQL context it is the
     * carrier's entry for {@code key}, the checked acquisition failure wrapped unchecked; on the escape
     * hatch it is the caller-supplied {@code DSLContext} for the key with no parts and a refusal for any
     * other; both present, or neither, is refused, as {@code GraphitronContext.getDslContext} (which
     * delegates here with the empty key) always refused them.
     */
    private static MethodSpec staticKeyedDslFor(ClassName self, ClassName connectionKey) {
        return MethodSpec.methodBuilder("dslFor")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(connectionKey, "key")
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .addStatement("$T supplied = env.getGraphQlContext().get($T.class)", DSL_CONTEXT, DSL_CONTEXT)
            .beginControlFlow("if (carrier != null && supplied != null)")
            .addComment("The mismatched pair, named as such: the operation was built with the escape-hatch")
            .addComment("factory (which published the typed DSLContext key) but executed through the")
            .addComment("owned-connection engine (which published the carrier). One mode, one factory.")
            .addStatement("throw new $T($S)", IllegalStateException.class, MISMATCHED_MODES)
            .endControlFlow()
            .beginControlFlow("if (carrier != null)")
            .beginControlFlow("try")
            .addStatement("return carrier.dslFor(key)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S + key, e)", DATA_ACCESS_EXCEPTION,
                "Acquiring the routed connection failed for connection key: ")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (supplied != null)")
            .beginControlFlow("if (key.equals($T.defaultSource()))", connectionKey)
            .addStatement("return supplied")
            .endControlFlow()
            .addStatement("throw new $T($S + key)", IllegalStateException.class, KEYED_NEEDS_OWNED)
            .endControlFlow()
            .addStatement("throw new $T($S)", IllegalStateException.class, NO_DSL_CONTEXT)
            .addJavadoc("The one point a fetcher reaches a connection by. On the owned path it is the carrier's\n"
                + "entry for {@code key}, pinned on first demand, the checked acquisition failure wrapped\n"
                + "unchecked; on the escape hatch it is the caller-supplied {@code DSLContext}, which serves\n"
                + "only the key with no parts. Both present, or neither, is refused.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param key the connection key\n")
            .build();
    }

    /**
     * {@code static DSLContext dslForIfPermitted(DataFetchingEnvironment env, ConnectionKey key)}: the
     * keyed acquisition for the entity and node dispatch, which answer a refused key as presentation
     * rather than an error. {@code null} when the source refuses the key, now or earlier in the request,
     * and otherwise {@code dslFor(env, key)}; the refusal itself stays single-sourced on the carrier.
     */
    private static MethodSpec staticKeyedDslForIfPermitted(ClassName self, ClassName clientException,
                                                           ClassName connectionKey) {
        return MethodSpec.methodBuilder("dslForIfPermitted")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(connectionKey, "key")
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .beginControlFlow("try")
            .addStatement("return dslFor(env, key)")
            .nextControlFlow("catch ($T refused)", clientException)
            .beginControlFlow("if (carrier != null && carrier.refusedKeys.containsKey(key))")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("throw refused")
            .endControlFlow()
            .addJavadoc("Acquisition for a lookup that answers a refused key with {@code null}: as\n"
                + "{@link #dslFor(DataFetchingEnvironment, $T)}, except that a key the request's source refuses,\n"
                + "now or earlier in this request, gives {@code null} rather than an error. The caller leaves\n"
                + "that key's positions {@code null}, exactly as it answers an id that does not exist.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param key the connection key\n"
                + "@return the key's {@code DSLContext}, or {@code null} when the source refuses the key\n",
                connectionKey)
            .build();
    }

    /**
     * {@code static String entityLoaderName(env, typeName, alternative, key)}: the name of the entity
     * and node dispatch's loader for one (type, key alternative, connection key). The field's path keys
     * come first, as every loader name's do, so two aliased lookup fields with different selections
     * never share a batch; the key is an opaque segment, its number among the request's keys
     * ({@code keyIndex}), so no part of a key reaches a name, never parsed back, and never part of the
     * loader's key type.
     */
    private static MethodSpec entityLoaderName(ClassName self, ClassName connectionKey) {
        return MethodSpec.methodBuilder("entityLoaderName")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "typeName")
            .addParameter(int.class, "alternative")
            .addParameter(connectionKey, "key")
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .addComment("The escape hatch serves only the key with no parts, so it has one key to name.")
            .addStatement("int keyIndex = carrier == null ? 0 : carrier.keyIndex(key)")
            .addStatement("return String.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S + typeName"
                + " + $S + alternative + $S + keyIndex", "/", "@", " alt:", " key:")
            .addJavadoc("The DataLoader name for the entity and node dispatch: the field's named path segments\n"
                + "joined by {@code \"/\"}, {@code \"@\"} and the entity type, then the key alternative and the\n"
                + "connection key's number in the request as opaque segments, so each batch is one (field,\n"
                + "type, alternative, key) and no part of a key reaches a name.\n"
                + "@param env the dispatching field's {@code DataFetchingEnvironment}\n"
                + "@param typeName the entity type\n"
                + "@param alternative the key alternative's declaration index\n"
                + "@param key the connection key the batch acquires on\n")
            .build();
    }

    /**
     * {@code static String nodeLoaderName(env, typeName, key)}: the name of the {@code Query.node} and
     * {@code Query.nodes} loader for one (served node type, connection key). Shaped as
     * {@link #entityLoaderName}'s, under a {@code node:} segment where that one has its alternative, so
     * a node loader and an entity loader never share a name.
     */
    private static MethodSpec nodeLoaderName(ClassName self, ClassName connectionKey) {
        return MethodSpec.methodBuilder(NODE_LOADER_NAME_METHOD)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "typeName")
            .addParameter(connectionKey, "key")
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .addComment("The escape hatch serves only the key with no parts, so it has one key to name.")
            .addStatement("int keyIndex = carrier == null ? 0 : carrier.keyIndex(key)")
            .addStatement("return String.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S + typeName"
                + " + $S + keyIndex", "/", "@", " node key:")
            .addJavadoc("The DataLoader name for the node lookup: the field's named path segments joined by\n"
                + "{@code \"/\"}, {@code \"@\"} and the node type, then the connection key's number in the\n"
                + "request as an opaque segment, so each batch is one (field, type, key), no part of a key\n"
                + "reaches a name, and no entity loader shares it.\n"
                + "@param env the node field's {@code DataFetchingEnvironment}\n"
                + "@param typeName the node type\n"
                + "@param key the connection key the batch acquires on\n")
            .build();
    }

    /**
     * {@code static ConnectionKey handedDownKey(DataFetchingEnvironment env)}: the key a child field runs
     * on, the one its parent handed down in {@code localContext}. Where none was handed down, a
     * database-per-tenant build refuses at the request, before any SQL, since every field there has a
     * tenant to run under; a build that accepts vouchers runs it on the request's own connection, the
     * rule for a field outside a vouched entity's subtree, which grants no access a vouched key would.
     */
    private static MethodSpec handedDownKey(ClassName connectionKey, boolean multiTenant) {
        var method = MethodSpec.methodBuilder("handedDownKey")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(connectionKey)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T key = $T.keyIn(env.getLocalContext())", connectionKey, connectionKey)
            .beginControlFlow("if (key != null)")
            .addStatement("return key")
            .endControlFlow();
        if (multiTenant) {
            method.addStatement("throw new $T($S)", NO_SUCH_ELEMENT, NO_HANDED_DOWN_KEY);
        } else {
            method.addStatement("return $T.defaultSource()", connectionKey);
        }
        return method
            .addJavadoc("The key the parent handed down"
                + (multiTenant ? ", refused where none was" : ", or the request's own where none was")
                + ".\n@param env the field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /**
     * {@code static Object voucherHandedDown(DataFetchingEnvironment env)}: the voucher the entity
     * dispatch carried onto the slot of the entity a field belongs to, read by a field the voucher routes.
     * Only a field of the entity the dispatch answered reads it: the voucher was handed for that entity,
     * so a field reached below it, through a child that passes its parent's slot on, an accepting type's
     * field among them, reads none.
     */
    private static MethodSpec voucherHandedDown(ClassName connectionKey) {
        var stepInfo = ClassName.get("graphql.execution", "ExecutionStepInfo");
        return MethodSpec.methodBuilder("voucherHandedDown")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .beginControlFlow("if (!(env.getLocalContext() instanceof $T carried))",
                connectionKey.nestedClass(ConnectionKeyShape.CARRIED_CLASS_NAME))
            .addStatement("return null")
            .endControlFlow()
            .addComment("The entity's own slot: the field's parent is an element of the dispatching field.")
            .addStatement("$T parent = env.getExecutionStepInfo().getParent()", stepInfo)
            .beginControlFlow("if (parent == null || parent.getFieldDefinition() == null\n"
                + "    || !$S.equals(parent.getFieldDefinition().getName()))", "_entities")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("return carried.voucher()")
            .addJavadoc("The voucher the entity's representation carried, as received, or {@code null} where it\n"
                + "carried none or the field is not one of the entity the dispatch answered.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /**
     * {@code static DSLContext dslHandedDown(DataFetchingEnvironment env)}: the acquisition a child
     * call makes on the whole key its parent handed down in {@code localContext}, read by
     * {@code handedDownKey}.
     */
    private static MethodSpec staticHandedDownDsl(ClassName self, ClassName connectionKey) {
        return MethodSpec.methodBuilder("dslHandedDown")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("return dslFor(env, handedDownKey(env))")
            .addJavadoc("Acquisition on the key the parent handed down, every part of it.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /** The default-source sibling of {@link #staticDslFor}. */
    private static MethodSpec staticDslDefault(ClassName self) {
        return MethodSpec.methodBuilder("dslDefault")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .beginControlFlow("try")
            .addStatement("return of(env).dslDefault()")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION,
                "Acquiring the default-source connection failed")
            .endControlFlow()
            .addJavadoc("Default-source acquisition for emitted fetcher sites: {@link #of} +\n"
                + "{@link #dslDefault()}, with the checked acquisition failure wrapped unchecked.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /**
     * {@code static String loaderName(DataFetchingEnvironment env, String parentType)}: the
     * DataLoader name every multi-tenant registration site reads, so the naming recipe cannot
     * drift between sites. Path keys only (list indices stripped), joined by {@code "/"}, then
     * {@code "@"} and the declaring parent type, exactly the single-tenant inline form. The
     * parent type keeps same-named fields on different participants of one polymorphic field in
     * separate loaders; {@code "@"} cannot occur in a GraphQL name or alias.
     */
    private static MethodSpec loaderName() {
        return MethodSpec.methodBuilder("loaderName")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "parentType")
            .addStatement("return String.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S + parentType",
                "/", "@")
            .addJavadoc("The DataLoader name: named path segments joined by {@code \"/\"}, then\n"
                + "{@code \"@\"} and the declaring parent type. The single naming seam for every\n"
                + "multi-tenant loader registration site.\n")
            .build();
    }

    /**
     * {@code static String tenantLoaderName(DataFetchingEnvironment env, String parentType)}: the
     * tenant-partitioned loader name for fields inheriting a divined tenant. Load-bearing, not
     * cosmetic: a batch loader resolves one {@code DSLContext} from the environment captured at
     * loader creation, so a tenant-mixed loader would execute every key against the first key's
     * tenant. The tenant segment is an opaque partition key, never parsed back (the captured
     * environment carries the typed tenant).
     */
    private static MethodSpec tenantLoaderName(ClassName connectionKey) {
        return MethodSpec.methodBuilder("tenantLoaderName")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "parentType")
            .addStatement("return tenantLoaderName(env, parentType, $T.tenantIn(env.getLocalContext()))",
                connectionKey)
            .addJavadoc("The tenant-partitioned DataLoader name for a field inheriting a divined tenant:\n"
                + "{@link #tenantLoaderName(DataFetchingEnvironment, String, Object)} over the\n"
                + "handed-down tenant.\n")
            .build();
    }

    /**
     * {@code static String handedDownLoaderName(DataFetchingEnvironment env, String parentType)}: the
     * loader name for a child running on the key its parent handed down, partitioned by the whole
     * key rather than one part of it, so each batch acquires on the key every one of its rows was
     * handed. The key is an opaque segment, its number among the request's keys ({@code keyIndex}), so
     * no part of a key reaches a name, never parsed back.
     */
    private static MethodSpec handedDownLoaderName(ClassName self, ClassName connectionKey) {
        return MethodSpec.methodBuilder("handedDownLoaderName")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "parentType")
            .addStatement("$T key = handedDownKey(env)", connectionKey)
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .addStatement("return loaderName(env, parentType) + $S + (carrier == null ? 0 : carrier.keyIndex(key))",
                " key:")
            .addJavadoc("The DataLoader name for a child on the handed-down key: {@link #loaderName} plus\n"
                + "the key's number in the request as an opaque segment, so each batch runs on one key.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param parentType the declaring parent type\n")
            .build();
    }

    /**
     * {@code static String tenantLoaderName(DataFetchingEnvironment env, String parentType, Object tenant)}:
     * the tenant-partitioned naming recipe's one home. The two-argument form passes the
     * handed-down tenant; a field that reads its tenant off the parent row passes that value, so
     * its loaders partition per parent tenant the same way.
     */
    private static MethodSpec tenantLoaderNameFor() {
        return MethodSpec.methodBuilder("tenantLoaderName")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addParameter(String.class, "parentType")
            .addParameter(Object.class, "tenant")
            .addStatement("return loaderName(env, parentType) + $S + tenant", " tenant:")
            .addJavadoc("The tenant-partitioned DataLoader name: {@link #loaderName} plus an opaque\n"
                + "tenant segment (never parsed back), so each loader batch stays tenant-homogeneous\n"
                + "and its captured environment routes the right source. The separator contains\n"
                + "characters no GraphQL path segment can, so the segment cannot collide with a path\n"
                + "suffix.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n"
                + "@param parentType the declaring object type of the field\n"
                + "@param tenant the tenant the loader's batch runs against\n")
            .build();
    }

    /**
     * {@code static OwnedConnections of(DataFetchingEnvironment env)}: resolves the per-operation
     * carrier the execution instrumentation stashed in the GraphQL context, on both topologies.
     * Emitted fetchers route every owned acquisition through this, so an operation that did not
     * run through graphitron-owned acquisition fails loudly before any SQL instead of silently
     * targeting the wrong database (or binding a null).
     */
    private static MethodSpec ofEnvironment(ClassName self) {
        return MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(self)
            .addParameter(DATA_FETCHING_ENVIRONMENT, "env")
            .addStatement("$T carrier = env.getGraphQlContext().get($T.class)", self, self)
            .beginControlFlow("if (carrier == null)")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "No " + OWNED_CONNECTIONS_CLASS_NAME + " in the GraphQL context: the owned-connection path"
                    + " resolves every connection through the per-operation carrier, so the operation must be"
                    + " built with Graphitron.newOwnedExecutionInput(...) and executed through"
                    + " GraphitronRuntime.newGraphQL(schema).")
            .endControlFlow()
            .addStatement("return carrier")
            .addJavadoc("The per-operation carrier the execution instrumentation stashed in the GraphQL\n"
                + "context. Fails loudly when the operation did not run through graphitron-owned\n"
                + "acquisition; owned fetch paths never fall back to an unrouted connection.\n"
                + "@param env the field's {@code DataFetchingEnvironment}\n")
            .build();
    }

    /**
     * The carrier's reads of the session handle a context carries: the guarded read, which takes
     * the failure message, and the two public reads through it. {@code sessionHandle(dsl,
     * fieldCoordinate)} is what every {@code $session}-bound call site routes through, its message
     * naming the field; {@code sessionHandle(dsl)} is what {@code Graphitron.sessionHandle(ctx)}
     * delegates to, for code that holds only the context. The handle is written into the pinned
     * connection's per-{@code Configuration} data map at mint, so a missing entry means Graphitron
     * did not mint this context over a lease with a handle: the lease gave none, or the operation
     * ran on a caller-supplied {@code DSLContext} (the escape-hatch factory), which cannot carry
     * one. The build cannot see which factory the caller used, so this is the one {@code $session}
     * failure that is runtime rather than build-time, and it fails loudly in
     * {@link #ofEnvironment of(env)}'s idiom instead of handing out a null meant to carry mounted
     * identity. Both messages are composed here, so no call site inlines one.
     */
    private static List<MethodSpec> sessionHandleAccessors(TypeName handleType) {
        var supplier = ParameterizedTypeName.get(ClassName.get("java.util.function", "Supplier"),
            ClassName.get(String.class));
        var guarded = MethodSpec.methodBuilder("guardedSessionHandle")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(handleType)
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(supplier, "absent")
            .addStatement("Object handle = dsl.configuration().data($S)", SessionIdentityRows.HANDLE_DATA_KEY)
            .beginControlFlow("if (handle == null)")
            .addStatement("throw new $T(absent.get())", IllegalStateException.class)
            .endControlFlow()
            .addStatement("return ($T) handle", handleType)
            .addJavadoc("The session handle riding {@code dsl}'s per-{@code Configuration} data map, written at\n"
                + "mint; throws {@code IllegalStateException} with {@code absent}'s message when there is none.\n")
            .build();
        var forField = MethodSpec.methodBuilder("sessionHandle")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(handleType)
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(String.class, "fieldCoordinate")
            .addStatement("return guardedSessionHandle(dsl, () -> $S + fieldCoordinate + $S)",
                "Field '",
                "' binds a parameter to " + ArgMappingSigil.SESSION_LITERAL + ", but this DSLContext"
                    + " carries no session handle: the connection source's lease gave none, or the operation"
                    + " ran on a caller-supplied DSLContext (Graphitron.newExecutionInput(dsl, ...)), which"
                    + " cannot carry one. Build it with Graphitron.newOwnedExecutionInput(source, ...),"
                    + " execute it through GraphitronRuntime.newGraphQL(schema), and lease each connection"
                    + " with its handle.")
            .addJavadoc("The mounted session handle a {@code $$session}-bound call site reads, through the guarded\n"
                + "read. Fails loudly when absent, naming the field.\n"
                + "@param dsl the call site's resolved per-connection context\n"
                + "@param fieldCoordinate the {@code $$session}-binding field, for the failure message\n")
            .build();
        var forContext = MethodSpec.methodBuilder("sessionHandle")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(handleType)
            .addParameter(DSL_CONTEXT, "dsl")
            .addStatement("return guardedSessionHandle(dsl, () -> $S)",
                "This DSLContext carries no session handle: Graphitron did not create it over a leased"
                    + " connection (a caller-supplied DSLContext, Graphitron.newExecutionInput(dsl, ...), carries"
                    + " none), or the connection source's lease gave none. Lease each connection with its handle"
                    + " and execute through GraphitronRuntime.newGraphQL(schema) with"
                    + " Graphitron.newOwnedExecutionInput(source, ...).")
            .addJavadoc("The session handle of the connection {@code dsl} runs on, through the guarded read: the\n"
                + "value {@code $$session} bindings receive. What {@code Graphitron.sessionHandle(ctx)} delegates to.\n"
                + "Fails loudly on a context Graphitron did not create and on one whose lease carried no handle.\n"
                + "@param dsl a context Graphitron created over a leased connection, or one derived from it\n")
            .build();
        return List.of(guarded, forField, forContext);
    }

    /** The generated carrier's {@code ClassName}: {@code <outputPackage>.schema.OwnedConnections}. */
    public static ClassName ownedConnectionsClass(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", OWNED_CONNECTIONS_CLASS_NAME);
    }

    /** The method name of the guarded read of one handle member, the one place it is spelled. */
    public static String sessionMemberMethod(String member) {
        return no.sikt.graphitron.command.SessionAccessors.memberMethod(member);
    }

    /**
     * {@code static <memberType> sessionMember_<name>(DSLContext dsl, String fieldCoordinate)}: the
     * guarded read of one handle member that a {@code $session.<member>} binding routes through. It
     * is {@link #sessionHandleAccessors}' guarded handle plus the member's own accessor, so the
     * join of the authored member name and the decoded member lives here and nowhere in the
     * call-site emitters, which name only the member.
     */
    private static MethodSpec sessionMemberAccessor(SessionIdentityRows.Member member) {
        var read = CodeBlock.of("sessionHandle(dsl, fieldCoordinate).$L()", member.accessor());
        return MethodSpec.methodBuilder(sessionMemberMethod(member.name()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(member.type())
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(String.class, "fieldCoordinate")
            .addStatement("return $L", read)
            .addJavadoc("The session handle's {@code $L} member, read through the guarded handle.\n"
                + "@param dsl the call site's resolved per-connection context\n"
                + "@param fieldCoordinate the binding field, for the guard's failure message\n", member.name())
            .build();
    }

    /**
     * {@code static T namedTenant(Object... candidates)}: folds every runtime value of a field's
     * tenant bindings into the one tenant they name, or {@code null} when they name none (every
     * slot absent, or every list it reads through empty). Collections flatten; all non-null values
     * must agree once reduced to the column's form; a value the column cannot store is a
     * request-level error. The absent-tolerant
     * fold behind {@code divinedTenant}, called directly where an empty request has its own
     * answer.
     */
    private static MethodSpec namedTenant(TypeName tenantKey) {
        return MethodSpec.methodBuilder("namedTenant")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(Object[].class, "candidates")
            .varargs()
            .addStatement("$T key = null", tenantKey)
            .beginControlFlow("for (Object candidate : candidates)")
            .addStatement("key = agreeOnTenant(key, candidate)")
            .endControlFlow()
            .addStatement("return key")
            .addJavadoc("Folds the runtime values of a field's tenant bindings into the one tenant they\n"
                + "name, or {@code null} when they name none: collections flatten, every non-null value is\n"
                + "reduced to the tenant column's form ({@link #canonicalTenantKey}) and all must agree,\n"
                + "and a value the column cannot store is a request-level error before any SQL.\n"
                + "@param candidates each bound slot's runtime value (a value, a collection of values, or {@code null})\n")
            .build();
    }

    /**
     * {@code static T divinedTenant(Object... candidates)}: {@code namedTenant}, where a fold
     * naming no tenant is a request-level error before any SQL.
     */
    private static MethodSpec divinedTenant(TypeName tenantKey) {
        return MethodSpec.methodBuilder("divinedTenant")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(Object[].class, "candidates")
            .varargs()
            .addStatement("$T key = namedTenant(candidates)", tenantKey)
            .beginControlFlow("if (key == null)")
            .addComment("Absent binding value: a request-level error before any SQL, same family as the")
            .addComment("unknown-tenant acquisition failure.")
            .addStatement("throw new $T($S)", NO_SUCH_ELEMENT,
                "The tenant binding value is absent; cannot route the operation to a tenant database.")
            .endControlFlow()
            .addStatement("return key")
            .addJavadoc("Folds the runtime values of a field's tenant bindings into the one divined key:\n"
                + "collections flatten, all non-null values must agree once reduced to the tenant\n"
                + "column's form, and an absent value or one the column cannot store is a request-level\n"
                + "error before any SQL. A wire-form candidate (a decoded node-id segment, an ID\n"
                + "argument) coerces through the column's data type, as the generated SQL binds it.\n"
                + "@param candidates each bound slot's runtime value (a value, a collection of values, or {@code null})\n")
            .build();
    }

    /**
     * {@code public static K tenantKeyOrNull(Object value)}: the tenant key a value names, or
     * {@code null} when it names none. The value takes the column trip of the generated
     * {@code ColumnValues.coerce} over the representative tenant column's {@code DataType}: coerced
     * to the column's Java form, put through its converter to the database value and back, so
     * every spelling the column stores as one database value comes out as one key, and a number
     * that would wrap or exceed the column's precision names no tenant. The non-throwing half the
     * lookups use, where an id whose tenant does not decode answers {@code null} like any
     * malformed id.
     */
    private static MethodSpec tenantKeyOrNull(TypeName tenantKey, ClassName columnValues) {
        return MethodSpec.methodBuilder("tenantKeyOrNull")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(Object.class, "value")
            .addStatement("return $T.coerce(TENANT_COLUMN_TYPE, value)", columnValues)
            .addJavadoc("The tenant key a value names, or {@code null} when it names none: {@link #canonicalTenantKey}\n"
                + "without the throw.\n"
                + "@param value a tenant value in any form the column's data type coerces\n"
                + "@return the key in the column's canonical Java form, or {@code null}\n")
            .build();
    }

    /**
     * {@code public static K canonicalTenantKey(Object value)}: the one tenant key equality, the
     * throwing layer over {@code tenantKeyOrNull}. Public so a consumer can key its own tenant
     * state by the same equality.
     *
     * <p>A {@code null} input, and a value the column cannot store (the coercion or the converter
     * gives {@code null} or throws {@code IllegalArgumentException} or {@code DataTypeException},
     * or a number would wrap or exceed the column's precision), throw
     * {@code IllegalArgumentException} naming it. Any other converter exception propagates: it is
     * a fault in the consumer's converter, not a fact about the value. A value the column binds
     * by coercion ({@code "1.5"} on an integer column) names the tenant it coerces to, because
     * the key follows the bind. Configured keys pass through here too, so a configured key that
     * would wrap is refused when the configuration is built: it is a misconfiguration.
     */
    private static MethodSpec canonicalTenantKey(TypeName tenantKey) {
        return MethodSpec.methodBuilder("canonicalTenantKey")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(Object.class, "value")
            .addStatement("$T canonical = tenantKeyOrNull(value)", tenantKey)
            .beginControlFlow("if (canonical == null)")
            .addStatement("throw new $T($S + value + $S)", IllegalArgumentException.class,
                "Tenant value '", "' is not a value of the tenant column.")
            .endControlFlow()
            .addStatement("return canonical")
            .addJavadoc("The tenant key a value names: the value coerced through the tenant column's data\n"
                + "type, then put through the column's converter to its database value and back. Two values\n"
                + "the column stores as one database value give one key, so use this to key your own tenant\n"
                + "state by the equality graphitron routes with. A number the column would store as a\n"
                + "different number (one that overflows the column's type or precision) names no tenant.\n"
                + "@param value a tenant value in any form the column's data type coerces\n"
                + "@return the key in the column's canonical Java form\n"
                + "@throws IllegalArgumentException when the value is {@code null} or the column cannot store it\n")
            .build();
    }

    /**
     * {@code private static K tenantKeyOf(Object value)}: one client-sourced tenant value reduced
     * to its canonical key, shared by the routing fold and the fan-out narrowing so a value names
     * the same tenant whichever reads it. A value the tenant column cannot store is the client's
     * mistake, raised as the generated client-error type before the connection source is asked,
     * so it reveals nothing about which tenants exist, and before a narrowed domain is
     * intersected, so it cannot empty one.
     */
    private static MethodSpec tenantKeyOf(TypeName tenantKey, ClassName clientException) {
        return MethodSpec.methodBuilder("tenantKeyOf")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(Object.class, "value")
            .beginControlFlow("try")
            .addStatement("return canonicalTenantKey(value)")
            .nextControlFlow("catch ($T e)", IllegalArgumentException.class)
            .addStatement("throw new $T($S + value + $S)", clientException,
                "Tenant value '", "' is not a value of the tenant column.")
            .endControlFlow()
            .build();
    }

    /**
     * The recursive agree-fold behind {@code divinedTenant}: flattens collections, reduces each
     * leaf to its canonical key, rejects disagreement. Disagreement is the caller's mistake (a
     * batch whose ids decode to two tenants, or two bound arguments naming different ones), and
     * one statement on one connection has no correct execution for it, so it raises the generated
     * client-error type and the client reads which tenants disagreed rather than a redacted
     * reference.
     */
    private static MethodSpec divinedTenantAgree(TypeName tenantKey, ClassName clientException) {
        var collection = ClassName.get("java.util", "Collection");
        return MethodSpec.methodBuilder("agreeOnTenant")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(tenantKey)
            .addParameter(tenantKey, "current")
            .addParameter(Object.class, "candidate")
            .beginControlFlow("if (candidate == null)")
            .addStatement("return current")
            .endControlFlow()
            .beginControlFlow("if (candidate instanceof $T<?> values)", collection)
            .beginControlFlow("for (Object value : values)")
            .addStatement("current = agreeOnTenant(current, value)")
            .endControlFlow()
            .addStatement("return current")
            .endControlFlow()
            .addStatement("$T key = tenantKeyOf(candidate)", tenantKey)
            .beginControlFlow("if (current != null && !current.equals(key))")
            .addStatement("throw new $T($S + current + $S + key + $S)", clientException,
                "Tenant bindings disagree within one operation: '", "' vs '",
                "'. One call writes or reads one tenant database, so every tenant value it names"
                    + " must be the same.")
            .endControlFlow()
            .addStatement("return key")
            .build();
    }

    /**
     * {@code static Object mapTenantLeaves(Object value, Function<Object, Object> leaf)}: applies
     * {@code leaf} to every value a slot read handed back, through any list it was read over, so a
     * tenant inside a node id is decoded out of each id before the divined-tenant fold flattens them.
     */
    private static MethodSpec mapTenantLeaves() {
        var list = ClassName.get("java.util", "List");
        var arrayList = ClassName.get("java.util", "ArrayList");
        var collection = ClassName.get("java.util", "Collection");
        var function = ParameterizedTypeName.get(ClassName.get("java.util.function", "Function"),
            ClassName.get(Object.class), ClassName.get(Object.class));
        return MethodSpec.methodBuilder("mapTenantLeaves")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "value")
            .addParameter(function, "leaf")
            .beginControlFlow("if (value == null)")
            .addStatement("return null")
            .endControlFlow()
            .beginControlFlow("if (value instanceof $T<?> values)", collection)
            .addStatement("$T<Object> out = new $T<>()", list, arrayList)
            .beginControlFlow("for (Object each : values)")
            .addStatement("out.add(mapTenantLeaves(each, leaf))")
            .endControlFlow()
            .addStatement("return out")
            .endControlFlow()
            .addStatement("return leaf.apply(value)")
            .addJavadoc("Applies {@code leaf} to every value a slot read handed back, through any list it was\n"
                + "read over; null stays null.\n"
                + "@param value what a slot read handed back\n"
                + "@param leaf what each value is turned into\n")
            .build();
    }

    /**
     * {@code static Object tenantSlot(Object container, String... path)}: reads a nested
     * input-object slot by the exact key path computed at build time from the slot's column
     * mapping (never a name search). Null-safe at every step; a list-shaped level maps the
     * remaining path over its elements (the divined-tenant fold flattens the result).
     */
    private static MethodSpec tenantSlot() {
        var list = ClassName.get("java.util", "List");
        var arrayList = ClassName.get("java.util", "ArrayList");
        var arrays = ClassName.get("java.util", "Arrays");
        var collection = ClassName.get("java.util", "Collection");
        return MethodSpec.methodBuilder("tenantSlot")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "container")
            .addParameter(String[].class, "path")
            .varargs()
            .addStatement("Object current = container")
            .beginControlFlow("for (int i = 0; i < path.length; i++)")
            .beginControlFlow("if (current instanceof $T<?> values)", collection)
            .addComment("List-shaped level (e.g. a batch input): read the remaining path off every element;")
            .addComment("the divined-tenant fold flattens and equality-guards the results.")
            .addStatement("$T<Object> out = new $T<>()", list, arrayList)
            .addStatement("String[] rest = $T.copyOfRange(path, i, path.length)", arrays)
            .beginControlFlow("for (Object value : values)")
            .addStatement("out.add(tenantSlot(value, rest))")
            .endControlFlow()
            .addStatement("return out")
            .endControlFlow()
            .beginControlFlow("if (!(current instanceof $T<?, ?> map))", MAP)
            .addStatement("return null")
            .endControlFlow()
            .addStatement("current = map.get(path[i])")
            .endControlFlow()
            .addStatement("return current")
            .addJavadoc("Reads a nested input-object slot by the exact key path the build computed from the\n"
                + "slot's column mapping. Null-safe at every step; a list-shaped level maps the remaining\n"
                + "path over its elements.\n"
                + "@param container the outer argument value (a {@code Map}, a {@code List} of maps, or {@code null})\n"
                + "@param path the build-time key path from the container down to the bound slot\n")
            .build();
    }

    /**
     * {@code ConnectionSource}: the consumer's side of the connection contract, given with each request
     * to {@code Graphitron.newOwnedExecutionInput}. Graphitron calls {@code acquire} when a field needs
     * the connection for a key and holds no lease for it, so at most one lease per key at a time, and
     * releases the lease it returns at most once. A source is built when the request is, so it captures what the
     * consumer needs of the request, and acquires nothing until called.
     *
     * <p>In a build with a tenant column ({@code tenantKey} present) the source also names its
     * fan-out domain, {@code tenants()}, and is built with {@code ConnectionSource.of(acquire, tenants)},
     * so a source without a domain does not compile. Without one it stays a functional interface whose
     * {@code tenants()} is a default that throws, never called since nothing fans out there.
     */
    private static TypeSpec connectionSource(ClassName self, ClassName lease, ClassName connectionKey,
                                             ClassName keyNotPermitted, TypeName tenantKey) {
        var acquireDoc = CodeBlock.of("Leases the connection {@code key} runs on, with any session state the request needs\n"
            + "already set on it and autocommit on. Throw {@link $T} to refuse the key: the field\n"
            + "that asked answers with an error, and an entity or node lookup with {@code null}. A\n"
            + "refusal is remembered for the request, so the source is not asked for that key again. Any\n"
            + "other throw rejects the request as a whole, before or instead of its result.\n"
            + "@param key what the connection is for\n"
            + "@return the lease, released by Graphitron once, when the request and any thread still running\n"
            + "on its connection are done with it\n", keyNotPermitted);
        var acquire = MethodSpec.methodBuilder("acquire")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .returns(lease)
            .addParameter(connectionKey, "key")
            .addException(Exception.class)
            .addJavadoc(acquireDoc)
            .build();
        var builder = TypeSpec.interfaceBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("Where a request's connections come from: one {@link $T} per distinct {@link $T}.\n"
                + "Given with each request to {@code Graphitron.newOwnedExecutionInput(source, ...)}, so it\n"
                + "captures what it needs of the request (a token, a principal) when it is built and acquires\n"
                + "nothing until Graphitron calls it. Graphitron calls {@link #acquire} when a field needs a\n"
                + "key's connection and it holds no lease for the key, so at most one lease per key at a time,\n"
                + "and releases every lease exactly once on every path, a lease whose connection another\n"
                + "thread is still running on when that thread is done. A key needed again after its lease\n"
                + "went back, as a tenant a fan-out released when its statement returned, is asked for again. It may call it for distinct keys from several threads at once,\n"
                + "so a source must be safe to call concurrently. {@code $T.of} and\n"
                + "{@code $T.mounting} build one over a pool.\n",
                lease, connectionKey, self.peerClass(CONNECTION_SOURCES_CLASS_NAME),
                self.peerClass(CONNECTION_SOURCES_CLASS_NAME))
            .addMethod(acquire);
        if (tenantKey == null) {
            return builder
                .addAnnotation(FunctionalInterface.class)
                .addMethod(MethodSpec.methodBuilder("tenants")
                    .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                    .returns(ParameterizedTypeName.get(SET, OBJECT_KEY))
                    .addStatement("throw new $T($S)", UnsupportedOperationException.class,
                        "this build has no tenant column, so nothing fans out")
                    .addJavadoc("The tenants a request may span. This build has no tenant column, so nothing fans out\n"
                        + "and Graphitron never calls this; the default throws.\n"
                        + "@return never\n"
                        + "@throws UnsupportedOperationException always\n")
                    .build())
                .build();
        }
        var acquireType = self.nestedClass("Acquire");
        var setType = ParameterizedTypeName.get(SET, tenantKey);
        var tenantsType = ParameterizedTypeName.get(COLLECTION, WildcardTypeName.subtypeOf(tenantKey));
        var anonymous = TypeSpec.anonymousClassBuilder("")
            .addSuperinterface(self)
            .addMethod(MethodSpec.methodBuilder("acquire")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(lease)
                .addParameter(connectionKey, "key")
                .addException(Exception.class)
                .addStatement("return acquire.acquire(key)")
                .build())
            .addMethod(MethodSpec.methodBuilder("tenants")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(setType)
                .addStatement("return domain")
                .build())
            .build();
        return builder
            .addMethod(MethodSpec.methodBuilder("tenants")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(setType)
                .addJavadoc("The tenants this request may span: the domain a {@code @tenantFanOut} field fans out\n"
                    + "over, one key and one lease per tenant. Graphitron reads it once per request, on the first\n"
                    + "fan-out, puts each member in the tenant column's canonical form and keeps the order given. A\n"
                    + "tenant the request may not see is simply not named; one named here and refused by\n"
                    + "{@link #acquire} answers at the fanned field as an error.\n"
                    + "@return the request's fan-out domain\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("of")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(self)
                .addParameter(acquireType, "acquire")
                .addParameter(tenantsType, "tenants")
                .addStatement("$T.requireNonNull(acquire, $S)", OBJECTS, "acquire")
                .addStatement("$T<$T> copy = new $T<>()", SET, tenantKey, LINKED_HASH_SET)
                .beginControlFlow("for ($T tenant : $T.requireNonNull(tenants, $S))", tenantKey, OBJECTS, "tenants")
                .addStatement("copy.add($T.requireNonNull(tenant, $S))", OBJECTS, "a tenant in tenants")
                .endControlFlow()
                .addStatement("$T domain = $T.unmodifiableSet(copy)", setType, ClassName.get("java.util", "Collections"))
                .addStatement("return $L", anonymous)
                .addJavadoc("A source that leases through {@code acquire} and names {@code tenants} as its fan-out\n"
                    + "domain.\n"
                    + "@param acquire leases a key's connection, as {@link #acquire} does\n"
                    + "@param tenants the tenants this request may span; copied, in iteration order, and\n"
                    + "must hold no {@code null}\n"
                    + "@return the source\n"
                    + "@throws NullPointerException when {@code acquire} or {@code tenants} is {@code null}, or\n"
                    + "{@code tenants} holds a {@code null}\n")
                .build())
            .addType(TypeSpec.interfaceBuilder("Acquire")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addAnnotation(FunctionalInterface.class)
                .addJavadoc("Leases a key's connection: the {@code acquire} half of a source built\n"
                    + "with {@code ConnectionSource.of}.\n")
                .addMethod(MethodSpec.methodBuilder("acquire")
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .returns(lease)
                    .addParameter(connectionKey, "key")
                    .addException(Exception.class)
                    .addJavadoc(acquireDoc)
                    .build())
                .build())
            .build();
    }

    /**
     * {@code Lease}: what a {@code ConnectionSource} hands back. A final class built by its static
     * factories, so a consumer writes no class: the connection, the session handle where the build
     * configures one, the release action, and optionally a dialect and jOOQ {@code Settings} of the
     * lease's own, which otherwise are the runtime's.
     */
    private static TypeSpec lease(ClassName self, TypeName handleType) {
        var release = self.nestedClass("Release");
        var builder = TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("One leased connection: what a {@code ConnectionSource} returns for a key. Graphitron runs\n"
                + "the key's fields on {@link #connection()}, demarcates each mutation field's transaction on it,\n"
                + "and calls {@link #release()} once when the request is done with it, after rolling back\n"
                + "anything left open. A connection Graphitron had to stop (a fan-out worker past its\n"
                + "deadline, a connection it could not settle) is discarded\n"
                + "({@code ConnectionSources.discard}) before the release, so a release finding it closed has\n"
                + "nothing to clean up. A connection another thread is still running on, whose abort the pool\n"
                + "refuses, keeps its lease until that thread is done.\n")
            .addField(FieldSpec.builder(CONNECTION, "connection", Modifier.PRIVATE, Modifier.FINAL).build());
        if (handleType != null) {
            builder.addField(FieldSpec.builder(handleType, "handle", Modifier.PRIVATE, Modifier.FINAL).build());
        }
        builder.addField(FieldSpec.builder(SQL_DIALECT, "dialect", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(SETTINGS, "settings", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(release, "release", Modifier.PRIVATE, Modifier.FINAL).build());

        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(CONNECTION, "connection");
        if (handleType != null) {
            constructor.addParameter(handleType, "handle");
        }
        constructor.addParameter(SQL_DIALECT, "dialect")
            .addParameter(SETTINGS, "settings")
            .addParameter(release, "release")
            .addStatement("this.connection = $T.requireNonNull(connection, $S)", OBJECTS, "connection");
        if (handleType != null) {
            constructor.addStatement("this.handle = handle");
        }
        constructor.addStatement("this.dialect = dialect")
            .addStatement("this.settings = settings")
            .addStatement("this.release = $T.requireNonNull(release, $S)", OBJECTS, "release");
        builder.addMethod(constructor.build());

        String handleArg = handleType == null ? "" : "handle, ";
        var of = MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(self)
            .addParameter(CONNECTION, "connection");
        var ofOwn = MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(self)
            .addParameter(CONNECTION, "connection");
        if (handleType != null) {
            of.addParameter(handleType, "handle");
            ofOwn.addParameter(handleType, "handle");
        }
        builder.addMethod(of.addParameter(release, "release")
                .addStatement("return new $T(connection, $Lnull, null, release)", self, handleArg)
                .addJavadoc("A lease over {@code connection}"
                    + (handleType == null ? "" : " carrying {@code handle}, what {@code $$session} bindings read")
                    + ", rendered\nwith the runtime's dialect and settings, released by {@code release}.\n")
                .build())
            .addMethod(ofOwn.addParameter(SQL_DIALECT, "dialect")
                .addParameter(SETTINGS, "settings")
                .addParameter(release, "release")
                .addStatement("return new $T(connection, $L$T.requireNonNull(dialect, $S), settings, release)",
                    self, handleArg, OBJECTS, "dialect")
                .addJavadoc("A lease whose connection is rendered with a dialect and settings of its own, for a\n"
                    + "pool of another database or another configuration than the runtime's.\n"
                    + "{@code settings} {@code null} means jOOQ's defaults.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("connection")
                .addModifiers(Modifier.PUBLIC)
                .returns(CONNECTION)
                .addStatement("return connection")
                .addJavadoc("The leased connection.\n")
                .build());
        if (handleType != null) {
            builder.addMethod(MethodSpec.methodBuilder("handle")
                .addModifiers(Modifier.PUBLIC)
                .returns(handleType)
                .addStatement("return handle")
                .addJavadoc("The session handle {@code $$session} bindings read on this connection, or {@code null}.\n")
                .build());
        }
        return builder
            .addMethod(MethodSpec.methodBuilder("dialect")
                .addModifiers(Modifier.PUBLIC)
                .returns(SQL_DIALECT)
                .addStatement("return dialect")
                .addJavadoc("The lease's own dialect, or {@code null} for the runtime's.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("settings")
                .addModifiers(Modifier.PUBLIC)
                .returns(SETTINGS)
                .addStatement("return settings")
                .addJavadoc("The lease's own jOOQ {@code Settings}, or {@code null}: the runtime's where the lease\n"
                    + "has no dialect of its own, jOOQ's defaults where it has.\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("release")
                .addModifiers(Modifier.PUBLIC)
                .addException(Exception.class)
                .addStatement("release.release()")
                .addJavadoc("Runs the release action. Graphitron calls it at most once.\n")
                .build())
            .addType(TypeSpec.interfaceBuilder("Release")
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(FunctionalInterface.class)
                .addJavadoc("Gives a leased connection back: clears what the source set on it and returns it to its\n"
                    + "pool.\n")
                .addMethod(MethodSpec.methodBuilder("release")
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .addException(Exception.class)
                    .build())
                .build())
            .build();
    }

    /**
     * {@code KeyNotPermitted}: the one refusal a {@code ConnectionSource} may throw. The carrier turns
     * it into the field error a refused tenant answered with before, so an entity or node lookup
     * answers {@code null}; its message is what the client reads.
     */
    private static TypeSpec keyNotPermitted(ClassName self) {
        return TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC)
            .superclass(RuntimeException.class)
            .addJavadoc("Thrown by a {@code ConnectionSource} that refuses a key: this request may not have that\n"
                + "connection. The field that asked answers with an error carrying this exception's message,\n"
                + "which the client reads, and an entity or node lookup answers {@code null}. The rest of the\n"
                + "request runs.\n")
            .addField(FieldSpec.builder(long.class, "serialVersionUID",
                    Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("1L")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addStatement("this($S)", "This request may not use that connection.")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(String.class, "message")
                .addStatement("super(message)")
                .addJavadoc("@param message what the client reads\n")
                .build())
            .build();
    }

    /**
     * {@code RequestRejectedException}: the one sealed request rejection, abstract, whose arms are a
     * failed acquisition in every build and, in a build that writes the voucher runtime, a failed voucher
     * check. The carrier's one slot, the error router's decline, the
     * instrumentation's throw and the facade's {@code requestRejection} read this one type. Sealed, so a
     * consumer's {@code switch} over it is exhaustive in its own build.
     */
    private static TypeSpec requestRejected(ClassName self, ClassName acquisitionFailed, List<ClassName> voucherArms) {
        var builder = TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT, Modifier.SEALED)
            .superclass(RuntimeException.class)
            .addPermittedSubclass(acquisitionFailed);
        voucherArms.forEach(builder::addPermittedSubclass);
        return builder
            .addJavadoc("The request was rejected as a whole: thrown out of {@code GraphQL.execute} on the\n"
                + "owned-connection path in place of a result. The per-operation carrier remembers the first\n"
                + "rejection and acquires nothing after it, the error router never logs or claims it per field,\n"
                + "and {@code Graphitron.requestRejection} answers what rejected the request. Its arms are the\n"
                + "build's: a failed acquisition always, and where the build issues or accepts vouchers a failed\n"
                + "voucher check. A vouched-for value past the cap on its vouched-for set is not\n"
                + "one: it fails only its own representation.\n")
            .addField(FieldSpec.builder(long.class, "serialVersionUID",
                    Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("1L")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PROTECTED)
                .addParameter(String.class, "message")
                .addStatement("super(message)")
                .addJavadoc("@param message what rejected the request, in words\n")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PROTECTED)
                .addParameter(String.class, "message")
                .addParameter(Throwable.class, "cause")
                .addStatement("super(message, cause)")
                .addJavadoc("@param message what rejected the request, in words\n"
                    + "@param cause what was thrown\n")
                .build())
            .build();
    }

    /**
     * {@code AcquisitionFailedException}: what {@code PinnedConnection.acquire} turns any throw of the
     * source other than {@code KeyNotPermitted} into. A request-scoped fault, unlike the field-scoped
     * {@code GraphitronClientException}: the carrier remembers the first one per operation, and the
     * instrumentation throws it out of {@code GraphQL.execute} so the consumer can answer the request
     * as a whole.
     */
    private static TypeSpec acquisitionFailed(ClassName self, ClassName requestRejected) {
        return TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .superclass(requestRejected)
            .addJavadoc("The request's connection source failed to lease a connection: its {@code acquire} threw\n"
                + "something other than {@code KeyNotPermitted}, or leased a connection Graphitron could not\n"
                + "use. Thrown out of {@code GraphQL.execute} on the owned-connection path in place of a\n"
                + "result. What the source threw is the {@linkplain #getCause() cause}, so its SQLState stays\n"
                + "inspectable; the message carries none of it.\n")
            .addField(FieldSpec.builder(long.class, "serialVersionUID",
                    Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("1L")
                .build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(Throwable.class, "cause")
                .addStatement("super($S, cause)", "The connection source failed to lease a connection")
                .addJavadoc("@param cause what the source threw\n")
                .build())
            .build();
    }

    /**
     * {@code ConnectionSources}: the ready-made sources, shipped with the contract so a consumer keeps
     * the behaviour graphitron used to own without writing a lease: {@code of} over a pool per key, and
     * {@code mounting} over a pool per key with a mount and an unmount. {@code mounting} carries what
     * {@code PinnedConnection} used to: autocommit forced before the mount, on PostgreSQL a capture of
     * the session-set built-in settings and a {@code RESET ALL} and restore after the unmount, and a
     * connection discarded rather than pooled when either callback or the reset fails. {@code discard}
     * is public, for a source with a mount of its own and for the escape hatch.
     */
    private static TypeSpec connectionSources(ClassName self, ClassName source, ClassName lease,
                                              ClassName connectionKey, TypeName handleType, TypeName tenantKey) {
        var pool = ParameterizedTypeName.get(FUNCTION, connectionKey, DATA_SOURCE);
        var tenantsType = tenantKey == null ? null
            : ParameterizedTypeName.get(COLLECTION, WildcardTypeName.subtypeOf(tenantKey));
        // A build with a tenant column names the fan-out domain with every source it builds.
        String tenantsDoc = tenantKey == null ? ""
            : "@param tenants the tenants this request may span, the source's {@code tenants()}; copied\n"
                + "in iteration order, and must hold no {@code null}\n";
        var mount = self.nestedClass("Mount");
        var unmount = self.nestedClass("Unmount");
        String handleArg = handleType == null ? "" : "handle, ";
        String nullHandle = handleType == null ? "" : "null, ";

        var ofBuilder = MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(source)
            .addParameter(pool, "pool");
        if (tenantKey != null) {
            ofBuilder.addParameter(tenantsType, "tenants");
        }
        ofBuilder.addStatement("$T.requireNonNull(pool, $S)", OBJECTS, "pool");
        if (tenantKey != null) {
            ofBuilder.addCode("return $T.of(key -> {\n$>", source);
        } else {
            ofBuilder.addCode("return key -> {\n$>");
        }
        var of = ofBuilder
            .addStatement("$T connection = pool.apply(key).getConnection()", CONNECTION)
            .addStatement("return $T.of(connection, $Lconnection::close)", lease, nullHandle)
            .addCode(tenantKey != null ? "$<}, tenants);\n" : "$<};\n")
            .addJavadoc("A source leasing each key's connection from the pool {@code pool} names for it, with no\n"
                + "session state set and none to clear: the release returns it to the pool.\n"
                + "@param pool the pool for a key; called once per distinct key per request\n"
                + tenantsDoc
                + "@return the source\n")
            .build();

        var mountingBuilder = MethodSpec.methodBuilder("mounting")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(source)
            .addParameter(pool, "pool");
        if (tenantKey != null) {
            mountingBuilder.addParameter(tenantsType, "tenants");
        }
        var mounting = mountingBuilder
            .addParameter(mount, "mount")
            .addParameter(unmount, "unmount")
            .addStatement("$T.requireNonNull(pool, $S)", OBJECTS, "pool")
            .addStatement("$T.requireNonNull(mount, $S)", OBJECTS, "mount")
            .addStatement("$T.requireNonNull(unmount, $S)", OBJECTS, "unmount")
            .addStatement(tenantKey != null
                ? CodeBlock.of("return $T.of(key -> acquireMounted(pool.apply(key).getConnection(), key, mount, unmount),"
                    + " tenants)", source)
                : CodeBlock.of("return key -> acquireMounted(pool.apply(key).getConnection(), key, mount, unmount)"))
            .addJavadoc("A source leasing each key's connection from the pool {@code pool} names for it, with the\n"
                + "request's session state mounted by {@code mount} and cleared at release by {@code unmount}.\n"
                + "Autocommit is forced on before the mount (rolling back what the pool left open), so the\n"
                + "mount is its own committed statement and must set session-scoped state. On PostgreSQL the\n"
                + "built-in settings the connection carries session-set are captured before the mount, and\n"
                + "the unmount is followed by {@code RESET ALL} and their restore, so a defective unmount\n"
                + "leaves the next borrower with no identity rather than this one's; the role is left alone,\n"
                + "so a role switch is the unmount's to undo. A throwing mount, unmount or reset, or a\n"
                + "connection released with autocommit off, is discarded ({@link #discard}) rather than\n"
                + "returned to the pool.\n"
                + "@param pool the pool for a key; called once per distinct key per request\n"
                + tenantsDoc
                + "@param mount sets the request's session state on a freshly taken connection\n"
                + "@param unmount clears what the mount set, at release\n"
                + "@return the source\n")
            .build();

        var acquireMounted = MethodSpec.methodBuilder("acquireMounted")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(lease)
            .addParameter(CONNECTION, "connection")
            .addParameter(connectionKey, "key")
            .addParameter(mount, "mount")
            .addParameter(unmount, "unmount")
            .addException(Exception.class)
            .addStatement("final $T restore", STRING_TABLE);
        if (handleType != null) {
            acquireMounted.addStatement("final $T handle", handleType);
        }
        acquireMounted
            .beginControlFlow("try")
            .addComment("Autocommit is the resting state: the mount must be its own committed transaction, or")
            .addComment("the first failing mutation field's rollback would revert it. Roll back what the pool")
            .addComment("left open first, since JDBC commits an open transaction when autocommit is turned on.")
            .beginControlFlow("if (!connection.getAutoCommit())")
            .addStatement("connection.rollback()")
            .endControlFlow()
            .addStatement("connection.setAutoCommit(true)")
            .addStatement("restore = isPostgres(connection) ? captureSessionSettings(connection) : null")
            .addStatement(handleType == null ? "mount.mount(connection, key)" : "handle = mount.mount(connection, key)")
            .nextControlFlow("catch ($T failure)", Throwable.class)
            .addComment("Fail closed: the mount may have set part of its state before throwing.")
            .addStatement("discard(connection)")
            .addStatement("throw failure")
            .endControlFlow()
            .addStatement("return $T.of(connection, $L() -> unmountAndReturn(connection, key, $Lrestore, unmount))",
                lease, handleArg, handleArg);

        var unmountAndReturn = MethodSpec.methodBuilder("unmountAndReturn")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(CONNECTION, "connection")
            .addParameter(connectionKey, "key");
        if (handleType != null) {
            unmountAndReturn.addParameter(handleType, "handle");
        }
        unmountAndReturn.addParameter(STRING_TABLE, "restore")
            .addParameter(unmount, "unmount")
            .addException(Exception.class)
            .beginControlFlow("if (connection.isClosed())")
            .addComment("Graphitron discarded it: the session that held the state is gone and nothing returns.")
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("try")
            .addComment("A connection still in a transaction is one the release could not settle, and a clear")
            .addComment("inside that transaction could be rolled back on return: discard it instead.")
            .beginControlFlow("if (!connection.getAutoCommit())")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "the connection is in a transaction at release; identity cannot be proven cleared")
            .endControlFlow()
            .addStatement(handleType == null ? "unmount.unmount(connection, key)" : "unmount.unmount(connection, key, handle)")
            .beginControlFlow("if (restore != null)")
            .addComment("RESET ALL is transactional: an unmount that switched autocommit off would leave it in a")
            .addComment("transaction the pool's return-rollback reverts. Discard instead of settling.")
            .beginControlFlow("if (!connection.getAutoCommit())")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "the unmount left autocommit off; identity cannot be proven reset")
            .endControlFlow()
            .beginControlFlow("try ($T reset = connection.prepareStatement($S\n$>$>+ $S$<$<))", PREPARED_STATEMENT,
                "RESET ALL;", " select set_config(n, v, false) from unnest(?::text[], ?::text[]) as t(n, v)")
            .addStatement("reset.setArray(1, connection.createArrayOf($S, restore[0]))", "text")
            .addStatement("reset.setArray(2, connection.createArrayOf($S, restore[1]))", "text")
            .addStatement("reset.execute()")
            .endControlFlow()
            .endControlFlow()
            .nextControlFlow("catch ($T failure)", Throwable.class)
            .addComment("Identity cannot be proven cleared: end the session, never return it.")
            .addStatement("discard(connection)")
            .addStatement("throw failure")
            .endControlFlow()
            .addStatement("connection.close()");

        var isPostgres = MethodSpec.methodBuilder("isPostgres")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(CONNECTION, "connection")
            .addException(SQL_EXCEPTION)
            .addStatement("return $S.equals(connection.getMetaData().getDatabaseProductName())", "PostgreSQL")
            .build();

        var discard = MethodSpec.methodBuilder("discard")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(CONNECTION, "connection")
            .beginControlFlow("try")
            .addComment("Ends the session on the calling thread: the database drops its state and rolls back")
            .addComment("its transaction. Pools differ on what they do with the wrapper, so the close follows.")
            .addStatement("connection.abort(Runnable::run)")
            .nextControlFlow("catch ($T abortFailure)", Exception.class)
            .beginControlFlow("if (!connectionLost(abortFailure))")
            .addComment("The session may be alive, with the caller's identity on it: a close could lend it to")
            .addComment("the next borrower. Leave it open, and its slot in use.")
            .addStatement("LOGGER.warn($S, abortFailure)",
                "A connection could not be aborted and was left open, its pool slot in use: closing it could"
                    + " hand its session state to the next borrower.")
            .addStatement("return false")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("try")
            .addStatement("connection.close()")
            .nextControlFlow("catch ($T ignored)", Exception.class)
            .addComment("Some pools report the dead connection here; the pool has been told all the same.")
            .endControlFlow()
            .addStatement("return true")
            .addJavadoc("Ends {@code connection}'s database session and gives its slot back to the pool: use it in\n"
                + "place of {@code close()} for a connection whose session state cannot be proven cleared, a\n"
                + "mount or a clear that failed. Aborts the connection on the calling thread, so the database\n"
                + "ends the session and nobody inherits what it held, and then closes it, which is what tells\n"
                + "the pool; {@code abort()} alone leaves the slot in use on some pools. What {@code close()}\n"
                + "throws is ignored.\n"
                + "\n"
                + "<p>Where {@code abort()} throws, which a pool may do while another thread is running a\n"
                + "statement on the connection, the connection is closed only if the failure says it is\n"
                + "already dead (an SQL state of class {@code 08} in its cause chain). Otherwise it is left\n"
                + "open and its slot in use, and a warning is logged: do not close it then, since a close\n"
                + "could lend its live session, and what it holds, to the next borrower.\n"
                + "@param connection the connection to discard\n"
                + "@return {@code true} when the connection was ended and closed, {@code false} when it was\n"
                + "left open\n")
            .build();

        var connectionLost = MethodSpec.methodBuilder("connectionLost")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(Throwable.class, "failure")
            .addStatement("int depth = 0")
            .beginControlFlow("for ($T cause = failure; cause != null && depth < 32; cause = cause.getCause(), depth++)",
                Throwable.class)
            .beginControlFlow("if (cause instanceof $T)", SQL_EXCEPTION)
            .addStatement("$T state = (($T) cause).getSQLState()", String.class, SQL_EXCEPTION)
            .beginControlFlow("if (state != null && state.startsWith($S))", "08")
            .addStatement("return true")
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .addStatement("return false")
            .addJavadoc("Whether {@code failure}'s cause chain carries an SQL state of class {@code 08}, a\n"
                + "connection exception: the connection is dead, and closing it lends nothing out.\n")
            .build();

        var mountMethod = MethodSpec.methodBuilder("mount")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .returns(handleType == null ? TypeName.VOID : handleType)
            .addParameter(CONNECTION, "connection")
            .addParameter(connectionKey, "key")
            .addException(Exception.class)
            .build();
        var unmountMethod = MethodSpec.methodBuilder("unmount")
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .addParameter(CONNECTION, "connection")
            .addParameter(connectionKey, "key");
        if (handleType != null) {
            unmountMethod.addParameter(handleType, "handle");
        }
        return TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Ready-made {@code ConnectionSource}s over a pool per key, and {@link #discard}.\n")
            .addField(FieldSpec.builder(SLF4J_LOGGER, "LOGGER", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("$T.getLogger($T.class)", SLF4J_LOGGER_FACTORY, self)
                .build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(of)
            .addMethod(mounting)
            .addMethod(acquireMounted.build())
            .addMethod(unmountAndReturn.build())
            .addMethod(isPostgres)
            .addMethod(captureSessionSettings())
            .addMethod(discard)
            .addMethod(connectionLost)
            .addType(TypeSpec.interfaceBuilder("Mount")
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(FunctionalInterface.class)
                .addJavadoc("Sets the request's session state on a freshly taken connection, in autocommit"
                    + (handleType == null ? "" : ", and returns\nthe handle {@code $$session} bindings read") + ".\n")
                .addMethod(mountMethod)
                .build())
            .addType(TypeSpec.interfaceBuilder("Unmount")
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(FunctionalInterface.class)
                .addJavadoc("Clears what the mount set, at release, outside any transaction.\n")
                .addMethod(unmountMethod.addException(Exception.class).build())
                .build())
            .build();
    }
}
