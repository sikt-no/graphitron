package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTPUT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_TENANT_COLUMN;

/**
 * Emits the members of the {@code QueryNodeFetcher} that read {@code Query.node} and {@code Query.nodes},
 * from {@link NodeQuery}'s nodes alone: the lookup selects each node's row through a path of its own and
 * shares nothing with the federation entity dispatch.
 *
 * <pre>{@code
 * public static CompletableFuture<DataFetcherResult<Record>> getNode(DataFetchingEnvironment env)
 * public static CompletableFuture<DataFetcherResult<List<Object>>> getNodes(DataFetchingEnvironment env)
 * private static CompletableFuture<DataFetcherResult<Record>> read(String id, DataFetchingEnvironment env)
 * private static CompletableFuture<DataFetcherResult<Record>> readCustomer(String id, DataFetchingEnvironment env)
 * private static CompletableFuture<List<Record>> batchCustomer(List<List<Object>> keys, BatchLoaderEnvironment batchEnv, ConnectionKey key)
 * private static void selectCustomer(List<Object[]> bindings, DataFetchingEnvironment env, DSLContext dsl, Record[] result)
 * }</pre>
 *
 * <p>Each id is judged first ({@link NodeIdJudgement}): a malformed id is the client error, an id of a
 * type this subgraph does not serve by id answers no node. A judged id is decoded with the generated
 * {@code NodeIdEncoder.decodeColumns} over the node's key columns, so a legacy key shape is converted
 * where every other reader of the id converts it, and loaded from the loader per (field path, node type,
 * connection key) the carrier's {@code nodeLoaderName} names, built with the request's
 * {@code DataLoaderOptions}. The batch acquires through {@code OwnedConnections.dslForIfPermitted}, a key
 * the source refuses answering every slot with no node, and runs one {@code VALUES (idx, key...)} join
 * over the node's table, projecting the node type's {@code $project} plus the synthetic typename column
 * the {@code Node} type resolver reads, ordered by {@code idx} and scattered back by it.
 *
 * <p>The connection key is the key with no parts for a node of a build without a tenant column, and of
 * a build that accepts vouchers, where {@code Query.node} hands no key down. In a multi-tenant build a
 * node over a tenant-scoped table is read on the tenant at its key's tenant position
 * ({@link NodeQuery.Node#tenantPosition()}), canonicalised through {@code OwnedConnections.tenantKeyOrNull}
 * (a value naming no tenant answers no node), and its row is handed down with that tenant through the
 * carrier's {@code handDown}; a node over a table without a tenant column is global.
 *
 * <p>{@code node} answers a malformed id with the failed future of the client error. {@code nodes}
 * answers in id order, a malformed id's element {@code null} with the client error at its own path and a
 * failed batch's elements {@code null} with the error surfaced or redacted at each of their paths. A
 * list that takes the operation past its limit on ids fails the whole field with the client error,
 * before any id is decoded ({@link KeyLimitsEmitter}).
 */
public final class QueryNodeEmitter {

    /** The alias of the synthetic column the {@code Node} type resolver reads a row's typename off. */
    public static final String TYPENAME_COLUMN = "__typename";

    /**
     * The generated runtime names the members call, graphitron's own vocabulary under the graph's output
     * package: the encoder, router, client error, connection carrier with its tenant stamp and node loader
     * name, the selection scaffold, and the package of the node types' projection units.
     */
    private record Runtime(String typesPackage, ClassName nodeIdEncoder, ClassName errorRouter,
                           ClassName clientException, ClassName ownedConnections, ClassName selectionOccurrences,
                           String handDownMethod, String nodeLoaderName, String typenameColumn,
                           NodeIdDecodeEmitter.Runtime judgement, ClassName keyLimits) {

        static Runtime of(String outputPackage) {
            var nodeIdEncoder = ClassName.get(outputPackage + ".util", "NodeIdEncoder");
            return new Runtime(outputPackage + ".types", nodeIdEncoder,
                ClassName.get(outputPackage + ".schema", "ErrorRouter"),
                ClassName.get(outputPackage + ".schema", "GraphitronClientException"),
                ClassName.get(outputPackage + ".schema", "OwnedConnections"),
                ProjectionCalls.selectionOccurrencesClass(outputPackage),
                "handDown", "nodeLoaderName", TYPENAME_COLUMN,
                new NodeIdDecodeEmitter.Runtime(nodeIdEncoder, outputPackage),
                ClassName.get(outputPackage + ".schema", KeyLimitsEmitter.CLASS_NAME));
        }
    }

    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName ENV_IMPL = ClassName.get("graphql.schema", "DataFetchingEnvironmentImpl");
    private static final ClassName STEP_INFO = ClassName.get("graphql.execution", "ExecutionStepInfo");
    private static final ClassName DATA_FETCHER_RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName GRAPHQL_ERROR = ClassName.get("graphql", "GraphQLError");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName ARRAYS = ClassName.get("java.util", "Arrays");
    private static final ClassName CF = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName TABLE = ClassName.get("org.jooq", "Table");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DATA_LOADER = ClassName.get("org.dataloader", "DataLoader");
    private static final ClassName BATCH_LOADER_ENV = ClassName.get("org.dataloader", "BatchLoaderEnvironment");

    private QueryNodeEmitter() {}

    /**
     * The members reading {@code Query.node} and {@code Query.nodes}: {@code nodeMethod} and
     * {@code nodesMethod}, the public fetchers, and their private helpers, the id judgement among them,
     * read off the store: the nodes served by id ({@link NodeQuery}), the graph's output package, and
     * whether it is a multi-tenant build, a tenant-scoped node then read on its id's tenant.
     */
    public static List<MethodSpec> members(StoreHandle store, String nodeMethod, String nodesMethod) {
        var nodes = NodeQuery.read(store);
        String outputPackage = store.dsl().select(STORE_GRAPH_OUTPUT.OUTPUT_PACKAGE).from(STORE_GRAPH_OUTPUT)
            .where(STORE_GRAPH_OUTPUT.GRAPH_NAME.eq(store.graphName())).fetchSingle(STORE_GRAPH_OUTPUT.OUTPUT_PACKAGE);
        boolean multiTenant = store.dsl().fetchExists(STORE_GRAPH_TENANT_COLUMN,
            STORE_GRAPH_TENANT_COLUMN.GRAPH_NAME.eq(store.graphName()));
        var runtime = Runtime.of(outputPackage);
        // The tenant key's type, the tenant column's Java type as the store states it.
        TypeName tenantKey = multiTenant
            ? ConnectionQuery.tenantType(store).map(ClassName::bestGuess).orElseThrow(() -> new IllegalStateException(
                "graph '" + store.graphName() + "' routes by tenant, but its tenant columns state no one Java type"))
            : null;
        var connectionKey = ConnectionKeyShape.className(outputPackage);
        var out = new ArrayList<MethodSpec>();
        out.add(node(nodeMethod));
        out.add(nodes(nodesMethod, multiTenant, runtime));
        out.add(read(nodes));
        out.add(none());
        out.add(slotEnv());
        out.add(NodeIdJudgement.typenameOf(nodes, runtime.judgement()));
        for (var node : nodes) {
            var routed = multiTenant && node.tenantPosition() != null ? tenantKey : null;
            out.add(readType(node, connectionKey, routed, runtime));
            out.add(batch(node, connectionKey, runtime));
            out.add(select(node, runtime));
        }
        return List.copyOf(out);
    }

    private static TypeName nodeResult() {
        return ParameterizedTypeName.get(DATA_FETCHER_RESULT, RECORD);
    }

    private static TypeName answer() {
        return ParameterizedTypeName.get(CF, nodeResult());
    }

    private static TypeName listOf(TypeName element) {
        return ParameterizedTypeName.get(LIST, element);
    }

    private static MethodSpec node(String name) {
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(answer())
            .addParameter(ENV, "env")
            .beginControlFlow("try")
            .addStatement("return read(env.getArgument($S), env)", "id")
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.failedFuture(thrown)", CF)
            .endControlFlow()
            .addJavadoc("The {@code Query.node(id:)} field: the node the id names, with no node for a null id,\n"
                + "an id of a type this subgraph does not serve by id, or one naming no row, and the failed\n"
                + "future of the client error for a malformed id. In a multi-tenant build a node over a\n"
                + "tenant-scoped table hands its tenant down to its subtree.\n")
            .build();
    }

    private static MethodSpec nodes(String name, boolean multiTenant, Runtime runtime) {
        var objectClass = ClassName.get(Object.class);
        var listOfObject = listOf(objectClass);
        var b = CodeBlock.builder();
        b.addStatement("$T<$T> ids = env.getArgument($S)", LIST, String.class, "ids");
        b.beginControlFlow("if (ids == null || ids.isEmpty())");
        b.addStatement("return $T.completedFuture($T.<$T>newResult().data($T.of()).build())",
            CF, DATA_FETCHER_RESULT, listOfObject, LIST);
        b.endControlFlow();
        b.add("// The whole list is counted against the operation's limit before any id is decoded.\n");
        b.beginControlFlow("try");
        b.addStatement("$T.$L(env, ids.size())", runtime.keyLimits(), KeyLimitsEmitter.ADMIT_NODE_IDS);
        b.nextControlFlow("catch ($T refused)", runtime.clientException());
        b.addStatement("return $T.failedFuture(refused)", CF);
        b.endControlFlow();
        b.addStatement("$T<$T> slots = new $T<>(ids.size())", LIST, answer(), ARRAY_LIST);
        b.beginControlFlow("for (int i = 0; i < ids.size(); i++)");
        b.addStatement("int index = i");
        b.addStatement("$T slot", answer());
        b.beginControlFlow("try");
        b.addStatement("slot = read(ids.get(i), env)");
        b.nextControlFlow("catch ($T malformed)", runtime.clientException());
        b.add("// A malformed id fails its own position, and reaches no loader.\n");
        b.addStatement("slot = $T.completedFuture($T.<$T>newResult().error($T.clientErrorAt(malformed, env, i)).build())",
            CF, DATA_FETCHER_RESULT, RECORD, runtime.errorRouter());
        b.nextControlFlow("catch ($T thrown)", Exception.class);
        b.addStatement("slot = $T.failedFuture(thrown)", CF);
        b.endControlFlow();
        b.add("// A failed batch fails each of its own positions, and no other.\n");
        b.addStatement("slots.add(slot.handle((value, thrown) -> thrown == null\n"
            + "    ? value\n"
            + "    : $T.<$T>surfaceClientErrorOrRedact(thrown, slotEnv(env, index))))",
            runtime.errorRouter(), RECORD);
        b.endControlFlow();
        b.add("return $T.allOf(slots.toArray(new $T<?>[0])).thenApply(done -> {\n", CF, CF);
        b.indent();
        b.addStatement("$T data = new $T<>(slots.size())", listOfObject, ARRAY_LIST);
        b.addStatement("$T<$T> errors = new $T<>()", LIST, GRAPHQL_ERROR, ARRAY_LIST);
        b.beginControlFlow("for ($T slot : slots)", answer());
        b.addStatement("$T answered = slot.join()", nodeResult());
        b.beginControlFlow("if (answered.getData() == null)");
        b.addStatement("data.add(null)");
        b.addStatement("errors.addAll(answered.getErrors())");
        b.nextControlFlow("else");
        if (multiTenant) {
            b.add("// The element keeps its envelope, so it hands its own tenant down.\n");
            b.addStatement("data.add(answered)");
        } else {
            b.addStatement("data.add(answered.getData())");
        }
        b.endControlFlow();
        b.endControlFlow();
        b.addStatement("return $T.<$T>newResult().data(data).errors(errors).build()", DATA_FETCHER_RESULT, listOfObject);
        b.unindent();
        b.add("});\n");
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(CF, ParameterizedTypeName.get(DATA_FETCHER_RESULT, listOfObject)))
            .addParameter(ENV, "env")
            .addJavadoc("The {@code Query.nodes(ids:)} field, in id order: ids of one type and connection key\n"
                + "batch into one SELECT, under the request's batch size limit. An element is {@code null}\n"
                + "for a null id, an id of a type this subgraph does not serve by id, or one naming no row,\n"
                + "and {@code null} with an error at its own path for a malformed id or when its batch\n"
                + "failed. A list that takes the operation past its limit on ids ({@code KeyLimits}) fails\n"
                + "the future with the client error, and none of its ids is decoded.\n")
            .addCode(b.build())
            .build();
    }

    private static MethodSpec read(List<NodeQuery.Node> nodes) {
        var b = CodeBlock.builder();
        b.addStatement("if (id == null) return none()");
        b.addStatement("$T typename = $L(id)", String.class, NodeIdJudgement.METHOD);
        for (var node : nodes) {
            b.beginControlFlow("if ($S.equals(typename))", node.typeName());
            b.addStatement("return read$L(id, env)", node.typeName());
            b.endControlFlow();
        }
        b.addStatement("return none()");
        return MethodSpec.methodBuilder("read")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(answer())
            .addParameter(String.class, "id")
            .addParameter(ENV, "env")
            .addJavadoc("The node {@code id} names, judged first: throws the client error for a malformed id,\n"
                + "and answers no node for a null id or one of a type this subgraph does not serve by id.\n")
            .addCode(b.build())
            .build();
    }

    private static MethodSpec none() {
        return MethodSpec.methodBuilder("none")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(answer())
            .addStatement("return $T.completedFuture($T.<$T>newResult().build())", CF, DATA_FETCHER_RESULT, RECORD)
            .addJavadoc("No node, and no error.\n")
            .build();
    }

    private static MethodSpec slotEnv() {
        return MethodSpec.methodBuilder("slotEnv")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ENV)
            .addParameter(ENV, "env")
            .addParameter(int.class, "index")
            .addStatement("$T step = env.getExecutionStepInfo()", STEP_INFO)
            .addStatement("return $T.newDataFetchingEnvironment(env)"
                + ".executionStepInfo(step.transform(b -> b.path(step.getPath().segment(index)))).build()", ENV_IMPL)
            .addJavadoc("The list field's environment placed at slot {@code index}, so an error built from it\n"
                + "sits at that slot's path.\n")
            .build();
    }

    /**
     * {@code read<Type>(id, env)}: the judged id decoded into the node's key, keyed to its connection and
     * loaded. {@code tenantKey} is the build's tenant type where the node routes on its tenant position,
     * null where it reads the key with no parts.
     */
    private static MethodSpec readType(NodeQuery.Node node, ClassName connectionKey, TypeName tenantKey,
                                       Runtime runtime) {
        var b = CodeBlock.builder();
        b.add("// The decode every reader of this node's ids makes, a legacy key shape converted in it; null\n");
        b.add("// where a key value is not a value of its column, which names no row.\n");
        b.addStatement("Object[] cols = $T.decodeColumns($S, id, $L)", runtime.nodeIdEncoder(), node.typeId(),
            node.keyColumns().stream().map(c -> columnRef(node, c)).collect(CodeBlock.joining(", ")));
        b.addStatement("if (cols == null) return none()");
        CodeBlock wrapped;
        if (tenantKey != null) {
            b.add("// Read on the tenant the key names; a value naming no tenant names no row.\n");
            b.addStatement("$T tenantKey = $T.tenantKeyOrNull(cols[$L])", tenantKey, runtime.ownedConnections(),
                node.tenantPosition());
            b.addStatement("if (tenantKey == null) return none()");
            b.addStatement("$T key = $T.forTenant(tenantKey)", connectionKey, connectionKey);
            wrapped = CodeBlock.of("$T.$L(row, tenantKey)", runtime.ownedConnections(), runtime.handDownMethod());
        } else {
            b.addStatement("$T key = $T.defaultSource()", connectionKey, connectionKey);
            wrapped = CodeBlock.of("$T.<$T>newResult().data(row).build()", DATA_FETCHER_RESULT, RECORD);
        }
        b.addStatement("$T idEnv = $T.newDataFetchingEnvironment(env).arguments($T.of($S, id)).build()",
            ENV, ENV_IMPL, MAP, "id");
        var loaderType = ParameterizedTypeName.get(DATA_LOADER, listOf(ClassName.get(Object.class)), RECORD);
        var batchLambda = CodeBlock.of("($T keys, $T batchEnv) -> batch$L(keys, batchEnv, key)",
            listOf(listOf(ClassName.get(Object.class))), BATCH_LOADER_ENV, node.typeName());
        b.add("$T loader = idEnv.getDataLoaderRegistry().computeIfAbsent(\n", loaderType);
        b.add("    $T.$L(idEnv, $S, key),\n", runtime.ownedConnections(), runtime.nodeLoaderName(), node.typeName());
        b.add("    name -> $L);\n", LoaderConstruction.positional(batchLambda, "idEnv", runtime.errorRouter()));
        b.addStatement("return loader.load($T.asList(cols), idEnv)\n"
            + "    .thenApply(row -> row == null ? $T.<$T>newResult().build() : $L)",
            ARRAYS, DATA_FETCHER_RESULT, RECORD, wrapped);
        return MethodSpec.methodBuilder("read" + node.typeName())
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(answer())
            .addParameter(String.class, "id")
            .addParameter(ENV, "env")
            .addCode(b.build())
            .build();
    }

    /** {@code batch<Type>(keys, batchEnv, key)}: the loader's batch, on {@code key}'s connection. */
    private static MethodSpec batch(NodeQuery.Node node, ClassName connectionKey, Runtime runtime) {
        var listOfObject = listOf(ClassName.get(Object.class));
        var bindingsType = listOf(ArrayTypeName.of(ClassName.get(Object.class)));
        var b = CodeBlock.builder();
        b.beginControlFlow("try");
        b.addStatement("$T contexts = batchEnv.getKeyContextsList()", listOfObject);
        b.addStatement("$T firstEnv = ($T) contexts.get(0)", ENV, ENV);
        b.addStatement("$T[] result = new $T[keys.size()]", RECORD, RECORD);
        b.add("// A key the request's source refuses, now or earlier in the request, answers every slot\n");
        b.add("// with no node and no error, exactly as an id that names no row; it cannot be used to probe.\n");
        b.addStatement("$T dsl = $T.dslForIfPermitted(firstEnv, key)", DSL_CONTEXT, runtime.ownedConnections());
        b.beginControlFlow("if (dsl != null)");
        b.addStatement("$T bindings = new $T<>(keys.size())", bindingsType, ARRAY_LIST);
        b.beginControlFlow("for (int i = 0; i < keys.size(); i++)");
        b.addStatement("bindings.add(new Object[]{i, keys.get(i).toArray()})");
        b.endControlFlow();
        b.addStatement("select$L(bindings, firstEnv, dsl, result)", node.typeName());
        b.endControlFlow();
        b.addStatement("return $T.completedFuture($T.asList(result))", CF, ARRAYS);
        b.nextControlFlow("catch ($T thrown)", Exception.class);
        b.add("// The loader's function may not throw: a throw fails this batch's slots and no other.\n");
        b.addStatement("return $T.failedFuture(thrown)", CF);
        b.endControlFlow();
        return MethodSpec.methodBuilder("batch" + node.typeName())
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(CF, listOf(RECORD)))
            .addParameter(listOf(listOfObject), "keys")
            .addParameter(BATCH_LOADER_ENV, "batchEnv")
            .addParameter(connectionKey, "key")
            .addCode(b.build())
            .build();
    }

    /**
     * {@code select<Type>(bindings, env, dsl, result)}: one {@code VALUES (__idx__, key...)} join over the
     * node's table, its rows scattered back to {@code result[idx]}.
     */
    private static MethodSpec select(NodeQuery.Node node, Runtime runtime) {
        var tableClass = ClassName.bestGuess(node.tableClass());
        var typeClass = ClassName.get(runtime.typesPackage(), node.typeName());
        String tableLocal = "t";
        var input = new KeyedValues(decapitalize(node.typeName()) + "NodeInput", CodeBlock.of("$L", tableLocal),
            node.keyColumns());

        var b = CodeBlock.builder();
        b.addStatement("if (bindings.isEmpty()) return");
        b.addStatement("$T $L = $T.$L", tableClass, tableLocal, tableClass, node.tableField());
        // Each binding is its slot in the result and its key's column values, decoded off the id.
        b.addStatement("$T<$T> keys = new $T<>(bindings.size())", LIST, input.keyRowType(), ARRAY_LIST);
        b.beginControlFlow("for ($T binding : bindings)", ArrayTypeName.of(ClassName.get(Object.class)));
        b.addStatement("Object[] cols = (Object[]) binding[1]");
        var values = new ArrayList<CodeBlock>();
        for (int j = 0; j < node.keyColumns().size(); j++) {
            values.add(CodeBlock.of("cols[$L]", j));
        }
        b.addStatement("keys.add($L)", input.keyRow(values));
        b.endControlFlow();
        b.add(input.declare("input", CodeBlock.of("bindings.size()"), CodeBlock.of("(int) bindings.get(i)[0]"), "keys"));

        // The env is the node field's, whose immediate fields carry every node type's fragment fields,
        // so the selection is restricted to this type.
        var fieldWildcard = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        var arrayListOfField = ParameterizedTypeName.get(ARRAY_LIST, fieldWildcard);
        var occurrences = runtime.selectionOccurrences();
        b.addStatement("$T fields = new $T($L)", arrayListOfField, arrayListOfField,
            ProjectionCalls.fromGrouped(typeClass,
                CodeBlock.of("$T.restrictTo($L, $S)", occurrences,
                    ProjectionCalls.envSelection(occurrences, ProjectionCalls.SelectionScope.OWN_FIELDS),
                    node.typeName()),
                CodeBlock.of("$L", tableLocal), ProjectionCalls.NO_ROW_GATE));
        b.addStatement("fields.add($T.inline($S).as($S))", DSL, node.typeName(), runtime.typenameColumn());
        var fieldOfInteger = ParameterizedTypeName.get(FIELD, ClassName.get(Integer.class));
        b.addStatement("$T idxCol = $L", fieldOfInteger, KeyedValues.index("input"));
        b.addStatement("fields.add(idxCol)");
        b.addStatement("$T condition = $T.noCondition()", CONDITION, DSL);
        b.beginControlFlow("for ($T r : dsl.select(fields).from($L).join(input).on($L).where(condition).orderBy(idxCol).fetch())",
            RECORD, tableLocal, input.on("input"));
        b.addStatement("result[r.get(idxCol)] = r");
        b.endControlFlow();
        return MethodSpec.methodBuilder("select" + node.typeName())
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(listOf(ArrayTypeName.of(ClassName.get(Object.class))), "bindings")
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ArrayTypeName.of(RECORD), "result")
            .addCode(b.build())
            .build();
    }

    /** {@code Tables.<TABLE>.<COLUMN>} for one of the node table's columns. */
    private static CodeBlock columnRef(NodeQuery.Node node, ColumnRef column) {
        return CodeBlock.of("$T.$L.$L", ClassName.bestGuess(node.tablesClass()), node.tableField(), column.javaName());
    }

    private static String decapitalize(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
