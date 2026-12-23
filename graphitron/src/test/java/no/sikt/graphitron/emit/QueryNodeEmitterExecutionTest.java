package no.sikt.graphitron.emit;

import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.execution.DataFetcherResult;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.dataloader.DataLoaderRegistry;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.Assertions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The {@code QueryNodeFetcher} {@link QueryNodeEmitter} renders from {@link NodeQuery}'s nodes, compiled
 * strictly with the generated {@code NodeIdEncoder} and called directly against the shared database:
 * {@code getNode} and {@code getNodes} resolve a served node's row, answer no node for a stub's id, a null
 * id and an id naming no row, and refuse a malformed id, {@code node} failing and {@code nodes} failing
 * only its position. In a multi-tenant build each id is read on the tenant at its key's tenant position,
 * a node over a table without the tenant column on the key with no parts.
 *
 * <p>Compiled for real: {@code QueryNodeFetcher}, {@code NodeIdEncoder}, {@code ColumnValues} and the
 * client exception. Stubbed: {@code OwnedConnections} (the carrier, recording each connection key a
 * batch acquires on and handing back the shared database, so a test reads which key each read was
 * routed to), {@code ConnectionKey}, {@code ErrorRouter}, {@code SelectionOccurrences} and each node
 * type's {@code $project} unit. A fact document stating a tenant column generates no engine of its
 * own, so the tenant build is compiled here rather than read from the generated facts. The ids are encoded by the generated encoder in the key order the store
 * states.
 */
@ExecutionTier
class QueryNodeEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The output packages the two documents state, which the emitter reads off the store. */
    private static final String PLAIN = "no.sikt.graphitron.generated.facts.node_served_by_id";
    private static final String TENANT = "no.sikt.graphitron.generated.facts.node_served_by_id_tenant";

    private static Build plain;
    private static Build tenant;

    /** One compiled build: its fetcher's two entries, its encoder, and the carrier stub's record of keys. */
    private record Build(EmittedCodeHarness harness, Method node, Method nodes, Method encode, List<?> asked,
                         Map<String, NodeQuery.Node> served, Class<?> connectionKey) {
        void close() {
            harness.close();
        }
    }

    @BeforeAll
    static void compile() throws Exception {
        plain = build(PLAIN, "scenarios/node-served-by-id", false);
        tenant = build(TENANT, "scenarios/node-served-by-id-tenant", true);
    }

    @AfterAll
    static void close() {
        if (plain != null) plain.close();
        if (tenant != null) tenant.close();
    }

    @BeforeEach
    void forget() {
        plain.asked().clear();
        tenant.asked().clear();
    }

    private static Build build(String pkg, String document, boolean multiTenant) throws Exception {
        record Read(List<TypeSpec> fetcher, List<NodeQuery.Node> served, List<NodeIdEncoderQuery.Node> encoded) {}
        var read = FACTS.read(document, graph -> new Read(QueryNodeFetcherClassGenerator.generate(graph.handle()),
            NodeQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        var dir = Files.createTempDirectory("querynode");
        var files = new ArrayList<Path>();
        for (TypeSpec spec : read.fetcher()) {
            files.add(JavaFile.builder(pkg + ".fetchers", spec).build().writeToPath(dir));
        }
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.encoded(), pkg, List.of())) {
            files.add(JavaFile.builder(pkg + ".util", spec).build().writeToPath(dir));
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            files.add(JavaFile.builder(pkg + ".util", spec).build().writeToPath(dir));
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            files.add(JavaFile.builder(pkg + ".schema", spec).build().writeToPath(dir));
        }
        files.add(write(dir, pkg + ".schema", "ConnectionKey", connectionKeyStub(pkg, multiTenant)));
        files.add(write(dir, pkg + ".schema", "OwnedConnections", ownedConnectionsStub(pkg, multiTenant)));
        files.add(write(dir, pkg + ".schema", "ErrorRouter", errorRouterStub(pkg)));
        files.add(write(dir, pkg + ".schema", "GraphitronRuntime", RUNTIME_STUB.formatted(pkg)));
        var nodeLookup = new KeyLimitsEmitter.Lookups(false, true);
        for (TypeSpec spec : List.of(KeyLimitsEmitter.nodeIdLimit(pkg), KeyLimitsEmitter.keyLimits(pkg, nodeLookup))) {
            files.add(JavaFile.builder(pkg + ".schema", spec).build().writeToPath(dir));
        }
        files.add(write(dir, pkg + ".util", "SelectionOccurrences", SELECTION_OCCURRENCES_STUB.formatted(pkg)));
        var served = new HashMap<String, NodeQuery.Node>();
        for (var node : read.served()) {
            served.put(node.typeName(), node);
            files.add(write(dir, pkg + ".types", node.typeName(), PROJECTION_STUB.formatted(pkg, node.typeName())));
        }
        var harness = EmittedCodeHarness.compileFilesStrictly(files);
        var fetcher = harness.load(pkg + ".fetchers." + QueryNodeFetcherClassGenerator.CLASS_NAME);
        var carrier = harness.load(pkg + ".schema.OwnedConnections");
        Field dsl = carrier.getField("dsl");
        dsl.set(null, TestDatabase.dsl());
        return new Build(harness,
            fetcher.getMethod(QueryNodeFetcherClassGenerator.DISPATCH_METHOD, DataFetchingEnvironment.class),
            fetcher.getMethod(QueryNodeFetcherClassGenerator.DISPATCH_NODES_METHOD, DataFetchingEnvironment.class),
            harness.load(pkg + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME)
                .getMethod("encode", String.class, Object[].class),
            (List<?>) carrier.getField("ASKED").get(null),
            Map.copyOf(served),
            harness.load(pkg + ".schema.ConnectionKey"));
    }

    private static Path write(Path dir, String pkg, String name, String source) throws Exception {
        var path = dir.resolve(pkg.replace('.', '/')).resolve(name + ".java");
        Files.createDirectories(path.getParent());
        Files.writeString(path, source);
        return path;
    }

    private static String connectionKeyStub(String pkg, boolean tenant) {
        return tenant ? """
            package %s.schema;

            public record ConnectionKey(java.util.Optional<Integer> tenant) {
                public static ConnectionKey defaultSource() {
                    return new ConnectionKey(java.util.Optional.empty());
                }

                public static ConnectionKey forTenant(Integer tenant) {
                    return new ConnectionKey(java.util.Optional.of(tenant));
                }
            }
            """.formatted(pkg) : """
            package %s.schema;

            public record ConnectionKey() {
                public static ConnectionKey defaultSource() {
                    return new ConnectionKey();
                }
            }
            """.formatted(pkg);
    }

    /** The carrier: records each key a batch acquires on, and hands back the shared database. */
    private static String ownedConnectionsStub(String pkg, boolean tenant) {
        var tenantMethods = tenant ? """

                public static Integer tenantKeyOrNull(Object value) {
                    return value instanceof Integer tenant ? tenant : null;
                }

                public static <T> graphql.execution.DataFetcherResult<T> handDown(T row, Integer tenantKey) {
                    return graphql.execution.DataFetcherResult.<T>newResult().data(row)
                        .localContext(ConnectionKey.forTenant(tenantKey)).build();
                }
            """ : "";
        return """
            package %s.schema;

            public final class OwnedConnections {
                public static final java.util.List<ConnectionKey> ASKED =
                    java.util.Collections.synchronizedList(new java.util.ArrayList<>());
                public static org.jooq.DSLContext dsl;

                private OwnedConnections() {}

                public static String nodeLoaderName(graphql.schema.DataFetchingEnvironment env, String typeName,
                                                    ConnectionKey key) {
                    return typeName + " " + key;
                }

                public static org.jooq.DSLContext dslForIfPermitted(graphql.schema.DataFetchingEnvironment env,
                                                                     ConnectionKey key) {
                    ASKED.add(key);
                    return dsl;
                }
            %s}
            """.formatted(pkg, tenantMethods);
    }

    private static String errorRouterStub(String pkg) {
        return """
            package %s.schema;

            public final class ErrorRouter {
                private ErrorRouter() {}

                public static org.dataloader.DataLoaderOptions loaderOptions(graphql.schema.DataFetchingEnvironment env) {
                    return org.dataloader.DataLoaderOptions.newOptions().build();
                }

                public static graphql.GraphQLError clientErrorAt(GraphitronClientException clientError,
                                                                 graphql.schema.DataFetchingEnvironment env, int index) {
                    return graphql.GraphqlErrorBuilder.newError().message(clientError.getMessage())
                        .path(java.util.List.<Object>of("nodes", index)).build();
                }

                static <H> int limitOf(Class<H> hookClass, H hook, java.util.function.Function<H, Integer> call,
                                       graphql.schema.DataFetchingEnvironment env, int defaultLimit) {
                    if (hook == null) return defaultLimit;
                    Integer answer = call.apply(hook);
                    return answer == null ? defaultLimit : Math.max(0, answer);
                }

                public static <P> graphql.execution.DataFetcherResult<P> surfaceClientErrorOrRedact(
                        Throwable thrown, graphql.schema.DataFetchingEnvironment env) {
                    return graphql.execution.DataFetcherResult.<P>newResult()
                        .error(graphql.GraphqlErrorBuilder.newError().message("redacted").build()).build();
                }
            }
            """.formatted(pkg);
    }

    /** The runtime's default the key limits read; the runtime itself is not part of this build. */
    private static final String RUNTIME_STUB = """
        package %s.schema;

        public final class GraphitronRuntime {
            public static final int DEFAULT_NODE_ID_LIMIT = 1000;

            private GraphitronRuntime() {}
        }
        """;

    private static final String SELECTION_OCCURRENCES_STUB = """
        package %s.util;

        public final class SelectionOccurrences {
            private SelectionOccurrences() {}

            public static Object ownFields(graphql.schema.DataFetchingFieldSelectionSet set) {
                return set;
            }

            public static Object restrictTo(Object grouped, String typeName) {
                return grouped;
            }
        }
        """;

    /** A projection unit's {@code $project(selection, table, env, rowGate)}: every column of the table. */
    private static final String PROJECTION_STUB = """
        package %s.types;

        public final class %s {
            private %2$s() {}

            public static java.util.List<org.jooq.Field<?>> $project(Object selection, org.jooq.Table<?> table,
                                                                    graphql.schema.DataFetchingEnvironment env,
                                                                    org.jooq.Condition rowGate) {
                return java.util.List.of(table.fields());
            }
        }
        """;

    // ----- Driving the fetcher -----

    /** An id of {@code typeName}'s node, its key values in the key order the store states. */
    private static String id(Build build, String typeName, Map<String, Object> key) throws Exception {
        var node = build.served().get(typeName);
        var values = node.keyColumns().stream().map(c -> key.get(c.sqlName())).toArray();
        return (String) build.encode().invoke(null, node.typeId(), values);
    }

    private static String id(Build build, String typeId, Object... values) throws Exception {
        return (String) build.encode().invoke(null, typeId, values);
    }

    private static DataFetchingEnvironment env(Map<String, Object> arguments) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .dataLoaderRegistry(new DataLoaderRegistry())
            .arguments(arguments)
            .build();
    }

    /** Calls {@code entry}, dispatches the loaders the call registered, and waits for its answer. */
    private static Object call(Method entry, DataFetchingEnvironment env) throws Throwable {
        Object answer;
        try {
            answer = entry.invoke(null, env);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        env.getDataLoaderRegistry().dispatchAll();
        try {
            return ((CompletableFuture<?>) answer).get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause();
        }
    }

    private static DataFetcherResult<?> node(Build build, String id) throws Throwable {
        var arguments = new HashMap<String, Object>();
        arguments.put("id", id);
        return (DataFetcherResult<?>) call(build.node(), env(arguments));
    }

    private static DataFetcherResult<?> nodes(Build build, String... ids) throws Throwable {
        return (DataFetcherResult<?>) call(build.nodes(), env(Map.of("ids", Arrays.asList(ids))));
    }

    /** {@code nodes} in a request whose {@code NodeIdLimit} answers {@code limit}. */
    private static DataFetcherResult<?> nodesUnderLimit(Build build, int limit, String... ids) throws Throwable {
        var hookClass = build.harness().load(build.nodes().getDeclaringClass().getPackageName()
            .replace(".fetchers", ".schema") + "." + KeyLimitsEmitter.NODE_ID_LIMIT);
        var context = GraphQLContext.newContext().build();
        context.put(hookClass, java.lang.reflect.Proxy.newProxyInstance(build.harness().classLoader(),
            new Class<?>[]{hookClass}, (proxy, method, args) -> switch (method.getName()) {
                case "maxNodeIds" -> limit;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> "TestLimit";
            }));
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(context)
            .dataLoaderRegistry(new DataLoaderRegistry())
            .arguments(Map.of("ids", Arrays.asList(ids)))
            .build();
        return (DataFetcherResult<?>) call(build.nodes(), env);
    }

    private static Object key(Build build, Integer tenant) throws Exception {
        if (tenant == null) {
            return build.connectionKey().getMethod("defaultSource").invoke(null);
        }
        return build.connectionKey().getMethod("forTenant", Integer.class).invoke(null, tenant);
    }

    private static Record record(Object value) {
        assertThat(value).isInstanceOf(Record.class);
        return (Record) value;
    }

    // ----- A build without a tenant column -----

    @Test
    void aServedNodesIdResolvesItsRow_typedForTheNodeTypeResolver() throws Throwable {
        var result = node(plain, id(plain, "Customer", Map.of("customer_id", 1)));
        assertThat(result.getErrors()).isEmpty();
        var row = record(result.getData());
        assertThat(row.get("customer_id")).isEqualTo(1);
        assertThat(row.get(QueryNodeFetcherClassGenerator.TYPENAME_COLUMN)).isEqualTo("Customer");
        assertThat(result.getLocalContext()).as("a build without a tenant column hands nothing down").isNull();
        Assertions.<Object>assertThat(plain.asked()).containsExactly(key(plain, null));
    }

    @Test
    void aDeclaredTypeIdResolvesTheTypeItNames() throws Throwable {
        var row = record(node(plain, id(plain, "F", 2)).getData());
        assertThat(row.get("film_id")).isEqualTo(2);
        assertThat(row.get(QueryNodeFetcherClassGenerator.TYPENAME_COLUMN)).isEqualTo("Film");
    }

    @Test
    void aStubsIdANullIdAndAnIdNamingNoRowAnswerNoNode_theFirstTwoWithoutSql() throws Throwable {
        var stub = node(plain, id(plain, "StudyLevel", "BACHELOR"));
        assertThat(stub.getData()).isNull();
        assertThat(stub.getErrors()).isEmpty();
        var none = node(plain, null);
        assertThat(none.getData()).isNull();
        Assertions.<Object>assertThat(plain.asked()).as("neither reaches a loader").isEmpty();
        var missing = node(plain, id(plain, "Customer", Map.of("customer_id", 999_999)));
        assertThat(missing.getData()).isNull();
        assertThat(missing.getErrors()).isEmpty();
    }

    @Test
    void aMalformedIdFailsTheNodeWithTheClientError() {
        assertThatThrownBy(() -> node(plain, "not-a-valid-base64-id"))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessage("Invalid node id \"not-a-valid-base64-id\" for this argument: not a valid node id");
        Assertions.<Object>assertThat(plain.asked()).isEmpty();
    }

    @Test
    void nodesAnswerInIdOrder_aMalformedIdFailingOnlyItsPosition_andBatchPerType() throws Throwable {
        var result = nodes(plain,
            id(plain, "Customer", Map.of("customer_id", 2)),
            "not-a-valid-base64-id",
            id(plain, "StudyLevel", "BACHELOR"),
            id(plain, "F", 3),
            id(plain, "Customer", Map.of("customer_id", 1)),
            id(plain, "Customer", Map.of("customer_id", 999_999)));
        var data = (List<?>) result.getData();
        assertThat(data).hasSize(6);
        assertThat(record(data.get(0)).get("customer_id")).isEqualTo(2);
        assertThat(data.get(1)).isNull();
        assertThat(data.get(2)).isNull();
        assertThat(record(data.get(3)).get("film_id")).isEqualTo(3);
        assertThat(record(data.get(4)).get("customer_id")).isEqualTo(1);
        assertThat(data.get(5)).isNull();
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getPath()).isEqualTo(List.of("nodes", 1));
            assertThat(error.getMessage()).contains("not a valid node id");
        });
        Assertions.<Object>assertThat(plain.asked()).as("one batch per served type, each on the key with no parts")
            .containsExactly(key(plain, null), key(plain, null));
    }

    @Test
    void aListPastTheLimitFailsTheFieldWithTheClientError_beforeAnyIdIsDecoded() throws Exception {
        var customer = id(plain, "Customer", Map.of("customer_id", 1));
        assertThatThrownBy(() -> nodesUnderLimit(plain, 2, customer, "not-a-valid-base64-id", customer))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessage("nodes takes at most 2 ids in one request, and this request gives more."
                + " Split the ids over several requests.");
        Assertions.<Object>assertThat(plain.asked()).as("no id reaches a loader").isEmpty();
    }

    @Test
    void aListAtTheLimitIsAnswered() throws Throwable {
        var result = nodesUnderLimit(plain, 2,
            id(plain, "Customer", Map.of("customer_id", 1)), id(plain, "Customer", Map.of("customer_id", 2)));
        assertThat(result.getErrors()).isEmpty();
        assertThat((List<?>) result.getData()).hasSize(2);
    }

    // ----- A multi-tenant build -----

    @Test
    void aTenantScopedNodeIsReadOnTheTenantItsKeyNames_andHandsItDown() throws Throwable {
        var result = node(tenant, id(tenant, "FilmActor", Map.of("actor_id", 3, "film_id", 2)));
        var row = record(result.getData());
        assertThat(row.get("actor_id")).isEqualTo(3);
        assertThat(row.get("film_id")).isEqualTo(2);
        assertThat(row.get(QueryNodeFetcherClassGenerator.TYPENAME_COLUMN)).isEqualTo("FilmActor");
        Assertions.<Object>assertThat(tenant.asked()).containsExactly(key(tenant, 2));
        assertThat(result.getLocalContext()).isEqualTo(key(tenant, 2));
    }

    @Test
    void aNodeOverATableWithoutTheTenantColumnIsReadOnTheKeyWithNoParts() throws Throwable {
        var result = node(tenant, id(tenant, "Language", Map.of("language_id", 1)));
        assertThat(record(result.getData()).get("language_id")).isEqualTo(1);
        Assertions.<Object>assertThat(tenant.asked()).containsExactly(key(tenant, null));
        assertThat(result.getLocalContext()).as("a global node hands no tenant down").isNull();
    }

    @Test
    void aTenantScopedNodeKeyedWithoutTheTenantColumnIsReadOnTheKeyWithNoParts() throws Throwable {
        var result = node(tenant, id(tenant, "Inventory", Map.of("inventory_id", 2)));
        var row = record(result.getData());
        assertThat(row.get("inventory_id")).isEqualTo(2);
        assertThat(row.get(QueryNodeFetcherClassGenerator.TYPENAME_COLUMN)).isEqualTo("Inventory");
        Assertions.<Object>assertThat(tenant.asked()).as("the id names no tenant, so the key carries none")
            .containsExactly(key(tenant, null));
        assertThat(result.getLocalContext()).as("no tenant is handed down").isNull();
    }

    @Test
    void nodesSpanningTenantsBatchPerTypeAndTenant_eachElementCarryingItsOwnTenant() throws Throwable {
        var result = nodes(tenant,
            id(tenant, "Film", Map.of("film_id", 1)),
            id(tenant, "Film", Map.of("film_id", 2)),
            id(tenant, "FilmActor", Map.of("actor_id", 1, "film_id", 1)),
            id(tenant, "Film", Map.of("film_id", 3)));
        assertThat(result.getErrors()).isEmpty();
        var data = (List<?>) result.getData();
        assertThat(data).hasSize(4);
        var tenants = new ArrayList<Object>();
        for (var element : data) {
            assertThat(element).as("each element keeps its envelope").isInstanceOf(DataFetcherResult.class);
            tenants.add(((DataFetcherResult<?>) element).getLocalContext());
        }
        assertThat(tenants).containsExactly(key(tenant, 1), key(tenant, 2), key(tenant, 1), key(tenant, 3));
        assertThat(record(((DataFetcherResult<?>) data.get(2)).getData()).get("actor_id")).isEqualTo(1);
        Assertions.<Object>assertThat(tenant.asked()).as("one batch per (type, tenant)")
            .containsExactlyInAnyOrder(key(tenant, 1), key(tenant, 2), key(tenant, 3), key(tenant, 1));
    }

    @Test
    void aTenantBuildAnswersAMalformedIdAsTheUntenantedOneDoes() {
        assertThatThrownBy(() -> node(tenant, "not-a-valid-base64-id"))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"));
        Assertions.<Object>assertThat(tenant.asked()).isEmpty();
    }
}
