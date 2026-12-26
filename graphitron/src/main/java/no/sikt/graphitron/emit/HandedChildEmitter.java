package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.emit.HandedChildQuery.Occurrence;
import no.sikt.graphitron.emit.HandedChildQuery.Read;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Emits the fetchers of the fields {@link HandedChildQuery} reads: the fields of an object a root
 * insert, update, delete or routine hands its records to. Each such field is an ordinary child of the
 * records it was handed, and its fetcher is one per field, whatever producers return its type.
 *
 * <p>The fetcher graphql-java calls, {@code <field>(env)}, finds the occurrence it was reached
 * through and calls that occurrence's method. The occurrence is read off the execution path, as the
 * store spells its coordinate: the root type, then each field from the root down by its declared
 * name, list positions dropped; an alias names a response key and not a field, and a fragment or an
 * interface changes neither, so every way of selecting the field reaches the same coordinate. A
 * coordinate the store stated no occurrence for is a generator bug.
 *
 * <p>An occurrence's method reads the records off its parent: the parent is what the producer
 * handed back, a single record, a list of them, or either as an outcome's success, and an outcome's
 * error arm or a success of nothing hands no records, which answers nothing, the empty list for a
 * non-null list and otherwise null. A field reading a lift loads each record, keyed by the columns
 * the lift reads off it, through a loader per occurrence, so one statement answers every record of
 * every object the occurrence is reached through in a dispatch; the lift answers each record in its
 * place, a record whose row it does not find answering null there, and a list field answers its
 * records' answers in their order, never dropping one. The batch runs on the connection the store
 * states for the occurrence: the request's own, the key handed down, or the key with an empty tenant
 * part. An id field encodes each record's node id off its columns and reads no table. An errors field
 * reads the outcome's error list and is the same under every occurrence.
 */
public final class HandedChildEmitter {

    private HandedChildEmitter() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName STEP = ClassName.get("graphql.execution", "ExecutionStepInfo");
    private static final ClassName RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName FUTURE = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName LOADER = ClassName.get("org.dataloader", "DataLoader");
    private static final ClassName BATCH_ENV = ClassName.get("org.dataloader", "BatchLoaderEnvironment");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");

    /** The helper reading the execution path into an occurrence coordinate. */
    static final String OCCURRENCE = "occurrence$";
    /** The helper reading the records a parent was handed. */
    static final String HANDED = "handed$";

    /**
     * The generated classes the fetchers call into: the frame's runtime, whose error router routes a
     * failure and whose {@code dslContext} reaches the request's connection; the connection carrier
     * and key a handed-down or empty-tenant key is reached through; the selection scaffold and each
     * type's projection unit a lift projects through; and the node id encoder.
     */
    public record Runtime(FrameEmitter.Runtime frame, ClassName ownedConnections, ClassName connectionKey,
                          ClassName selectionOccurrences, Function<String, ClassName> projection,
                          ClassName nodeIdEncoder) {
        public Runtime {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(ownedConnections, "ownedConnections");
            Objects.requireNonNull(connectionKey, "connectionKey");
            Objects.requireNonNull(selectionOccurrences, "selectionOccurrences");
            Objects.requireNonNull(projection, "projection");
            Objects.requireNonNull(nodeIdEncoder, "nodeIdEncoder");
        }
    }

    /**
     * The methods of {@code typeName}'s fetchers class {@code fetchersClass}: each field's fetcher, in
     * {@code fields}' order, each occurrence's method and lift, and the helpers they share.
     */
    public static List<MethodSpec> render(String typeName, Map<String, List<Occurrence>> fields,
                                          ClassName fetchersClass, HandedChildQuery.Rows rows, Runtime runtime) {
        var methods = new ArrayList<MethodSpec>();
        var occurrences = new ArrayList<MethodSpec>();
        boolean dispatches = false;
        boolean reads = false;
        for (var entry : fields.entrySet()) {
            String fieldName = entry.getKey();
            var list = entry.getValue();
            if (list.stream().allMatch(o -> o.read() instanceof Read.Errors)) {
                methods.add(errors(fieldName, runtime));
                continue;
            }
            if (list.stream().anyMatch(o -> o.read() instanceof Read.Errors)) {
                throw new IllegalStateException("Graphitron generator bug (handed child): " + typeName + "."
                    + fieldName + " is an errors field under some occurrences and not under others");
            }
            dispatches = true;
            reads = true;
            methods.add(dispatch(typeName, fieldName, list));
            for (var occurrence : list) {
                switch (occurrence.read()) {
                    case Read.Lift lift -> {
                        occurrences.add(lifted(occurrence, lift.lift(), fetchersClass, runtime));
                        occurrences.add(LiftEmitter.lift(lift.lift(), liftName(occurrence),
                            runtime.projection().apply(lift.lift().targetType()), runtime.selectionOccurrences(),
                            Optional.empty(), rows.projectsWithSession(lift.lift().targetType())));
                    }
                    case Read.Id id -> occurrences.add(id(occurrence, id, runtime));
                    case Read.Errors ignored -> throw new IllegalStateException("unreachable");
                }
            }
        }
        methods.addAll(occurrences);
        if (dispatches) {
            methods.add(occurrenceHelper());
        }
        if (reads) {
            methods.add(handedHelper(runtime));
        }
        return methods;
    }

    /** The name of {@code occurrence}'s method: its field's, then each segment of its parent's coordinate. */
    public static String methodName(Occurrence occurrence) {
        var segments = occurrence.coordinate().split("\\.");
        var name = new StringBuilder(occurrence.fieldName());
        for (int i = 0; i < segments.length - 1; i++) {
            name.append('$').append(segments[i]);
        }
        return name.toString();
    }

    /** The name of {@code occurrence}'s lift. */
    public static String liftName(Occurrence occurrence) {
        return methodName(occurrence) + "$lift";
    }

    /** The field's fetcher: the method of the occurrence the execution path names. */
    private static MethodSpec dispatch(String typeName, String fieldName, List<Occurrence> occurrences) {
        var body = CodeBlock.builder().add("return switch ($L(env)) {\n", OCCURRENCE).indent();
        for (var occurrence : occurrences) {
            body.add("case $S -> $L(env);\n", occurrence.coordinate(), methodName(occurrence));
        }
        body.add("default -> throw new $T($S + $L(env));\n", IllegalStateException.class,
            "Graphitron generator bug: the store states no occurrence of " + typeName + "." + fieldName + " at ",
            OCCURRENCE);
        body.unindent().add("};\n");
        return MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addCode(body.build())
            .build();
    }

    /** An errors field: the outcome's error list where the producer claimed any, and null otherwise. */
    private static MethodSpec errors(String fieldName, Runtime runtime) {
        return MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("return env.getSource() instanceof $T.ErrorList<?> errorList ? errorList.errors() : null",
                runtime.frame().outcome())
            .build();
    }

    /** What an occurrence handed no records answers: the empty list for a non-null list, otherwise null. */
    private static CodeBlock nothing(Occurrence occurrence) {
        return occurrence.nonNullList() ? CodeBlock.of("$T.of()", LIST) : CodeBlock.of("null");
    }

    /** {@code DataFetcherResult.<T>newResult().data(value).build()}. */
    private static CodeBlock result(TypeName type, CodeBlock value) {
        return CodeBlock.of("$T.<$T>newResult().data($L).build()", RESULT, type, value);
    }

    /** A field reading a lift, through its occurrence's loader. */
    private static MethodSpec lifted(Occurrence occurrence, LiftQuery.Row lift, ClassName fetchersClass,
                                     Runtime runtime) {
        boolean list = lift.list();
        var listOfRecords = ParameterizedTypeName.get(LIST, RECORD);
        TypeName value = list ? listOfRecords : RECORD;
        var resultType = ParameterizedTypeName.get(RESULT, value);
        var connection = connection(occurrence, runtime);
        var batched = list
            ? CodeBlock.of("keys.stream().map(key -> $T.of(key)).toList()", LIST)
            : CodeBlock.of("keys");
        var batch = CodeBlock.builder()
            .add("($T<$T> keys, $T batch) -> {\n", LIST, RECORD, BATCH_ENV)
            .indent()
            .addStatement("$T first = ($T) batch.getKeyContextsList().get(0)", ENV, ENV)
            // Reaching the connection may throw as the lift may; the loader's function may not, so
            // either becomes the batch's failed future, which the error routing below reads.
            .beginControlFlow("try")
            .addStatement("$T dsl = $L", DSL_CONTEXT, FrameEmitter.childDsl(connection, runtime.frame()))
            .addStatement("return $T.completedFuture($T.$L(first, dsl, $L))", FUTURE, fetchersClass,
                liftName(occurrence), batched)
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.failedFuture(thrown)", FUTURE)
            .endControlFlow()
            .unindent()
            .add("}")
            .build();
        var loader = CodeBlock.builder()
            .add("$T<$T, $T> loader = env.getDataLoaderRegistry().computeIfAbsent(\n", LOADER, RECORD, value)
            .indent()
            .add("$L,\n", FrameEmitter.loaderName(occurrence.typeName(), connection))
            .add("name -> $L);\n", LoaderConstruction.positional(batch, "env", runtime.frame().errorRouter()))
            .unindent()
            .build();
        var binding = lift.binding();
        var constants = CatalogRefs.className(binding.table().constantsClassName());
        var keyColumns = CodeBlock.join(binding.read().stream()
            .map(c -> CodeBlock.of("$T.$L.$L", constants, binding.table().javaFieldName(), c.javaName())).toList(), ", ");
        var method = MethodSpec.methodBuilder(methodName(occurrence))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(FUTURE, resultType))
            .addParameter(ENV, "env")
            .addStatement("$T<$T> records = $L(env.getSource())", LIST, RECORD, HANDED)
            .beginControlFlow("if (records == null)")
            .addStatement("return $T.completedFuture($L)", FUTURE, result(value, nothing(occurrence)))
            .endControlFlow()
            // No records, nothing to read: an empty write may have taken no connection to hand down.
            .beginControlFlow("if (records.isEmpty())")
            .addStatement("return $T.completedFuture($L)", FUTURE,
                result(value, list ? CodeBlock.of("$T.of()", LIST) : CodeBlock.of("null")))
            .endControlFlow()
            .addCode(loader)
            .addStatement("$T<$T> loaded", FUTURE, list ? ParameterizedTypeName.get(LIST, listOfRecords) : RECORD)
            .beginControlFlow("try");
        if (list) {
            method.addStatement("$T<$T> keys = new $T<>(records.size())", LIST, RECORD, ARRAY_LIST)
                .addStatement("for ($T record : records) keys.add(record.into($L))", RECORD, keyColumns)
                .addStatement("loaded = loader.loadMany(keys, $T.nCopies(keys.size(), env))", COLLECTIONS);
        } else {
            // A single field reads the first record handed.
            method.addStatement("loaded = loader.load(records.get(0).into($L), env)", keyColumns);
        }
        method.nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("loaded = $T.failedFuture(thrown)", FUTURE)
            .endControlFlow();
        var answer = CodeBlock.builder().add("return loaded\n").indent();
        if (list) {
            // Each record's answers in its place, a record whose row is gone answering null there.
            answer.add(".thenApply(answers -> {\n").indent()
                .addStatement("$T value = new $T<>()", listOfRecords, ARRAY_LIST)
                .addStatement("for ($T answered : answers) value.addAll(answered)", listOfRecords)
                .addStatement("return $L", result(value, CodeBlock.of("value")))
                .unindent().add("})\n");
        } else {
            answer.add(".thenApply(value -> $L)\n", result(value, CodeBlock.of("value")));
        }
        answer.add(".exceptionally(thrown -> $T.surfaceClientErrorOrRedact(thrown, env));\n",
            runtime.frame().errorRouter()).unindent();
        return method.addCode(answer.build()).build();
    }

    /** A field encoding the node id of each record handed, reading no table. */
    private static MethodSpec id(Occurrence occurrence, Read.Id id, Runtime runtime) {
        var element = ClassName.get(String.class);
        TypeName value = id.list() ? ParameterizedTypeName.get(LIST, element) : element;
        var node = id.node();
        var tables = CatalogRefs.className(node.tablesClass());
        var reads = node.keyColumns().stream()
            .map(c -> CodeBlock.of("record.get($T.$L.$L)", tables, node.tableField(), c.javaName()))
            .toList();
        var encode = CodeBlock.of("$T.$L($L)", runtime.nodeIdEncoder(), NodeIdHelperNames.encode(node.typeName()),
            CodeBlock.join(reads, ", "));
        var method = MethodSpec.methodBuilder(methodName(occurrence))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(RESULT, value))
            .addParameter(ENV, "env")
            .addStatement("$T<$T> records = $L(env.getSource())", LIST, RECORD, HANDED)
            .beginControlFlow("if (records == null)")
            .addStatement("return $L", result(value, nothing(occurrence)))
            .endControlFlow()
            .beginControlFlow("try");
        if (id.list()) {
            method.addStatement("$T value = new $T<>(records.size())", value, ARRAY_LIST)
                .addStatement("for ($T record : records) value.add($L)", RECORD, encode);
        } else {
            method.addStatement("$T value = null", value)
                .beginControlFlow("if (!records.isEmpty())")
                .addStatement("$T record = records.get(0)", RECORD)
                .addStatement("value = $L", encode)
                .endControlFlow();
        }
        return method.addStatement("return $L", result(value, CodeBlock.of("value")))
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.surfaceClientErrorOrRedact(thrown, env)", runtime.frame().errorRouter())
            .endControlFlow()
            .build();
    }

    /**
     * The connection an occurrence's batch runs on, off the one the store states for it: the request's
     * own where it states none, the key handed down where the occurrence inherits one, and the key
     * with an empty tenant part where its rows lie in no tenant's scope. A child of a root is never
     * routed or scattered itself; either is drift.
     */
    private static FrameEmitter.Connection connection(Occurrence occurrence, Runtime runtime) {
        if (occurrence.connection().isEmpty()) {
            return new FrameEmitter.Connection.Request();
        }
        var stated = occurrence.connection().get();
        return switch (stated.outcome()) {
            case INHERIT -> new FrameEmitter.Connection.Inherited(runtime.ownedConnections());
            case UNSCOPED -> new FrameEmitter.Connection.Unscoped(runtime.ownedConnections(), runtime.connectionKey());
            case ROUTED, SCATTER -> throw new IllegalStateException("Graphitron generator bug (handed child"
                + " connection): the store states " + stated.outcome() + " for " + occurrence.coordinate()
                + ", a child of a root, which inherits its producer's key or reads no tenant's rows");
        };
    }

    /**
     * {@code occurrence$(env)}: the coordinate of the occurrence the field was reached through, the
     * root type and then each field down from the root by its declared name, list positions dropped.
     */
    private static MethodSpec occurrenceHelper() {
        return MethodSpec.methodBuilder(OCCURRENCE)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(String.class)
            .addParameter(ENV, "env")
            .addStatement("$T<$T> fields = new $T<>()", LIST, String.class, ARRAY_LIST)
            .addStatement("$T type = null", String.class)
            .beginControlFlow("for ($T step = env.getExecutionStepInfo(); step != null && step.getFieldDefinition() != null;"
                + " step = step.getParent())", STEP)
            .addStatement("if (step.getPath().isListSegment()) continue")
            .addStatement("fields.add(step.getFieldDefinition().getName())")
            .addStatement("type = step.getObjectType().getName()")
            .endControlFlow()
            .addStatement("$T.reverse(fields)", COLLECTIONS)
            .addStatement("return type + $S + $T.join($S, fields)", ".", String.class, ".")
            .build();
    }

    /**
     * {@code handed$(source)}: the records a parent was handed, in their order, or null where it was
     * handed none: an outcome's error arm or a success of nothing.
     */
    private static MethodSpec handedHelper(Runtime runtime) {
        var outcome = runtime.frame().outcome();
        return MethodSpec.methodBuilder(HANDED)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, RECORD))
            .addParameter(Object.class, "source")
            .beginControlFlow("if (source instanceof $T<?> outcome)", outcome)
            .addStatement("if (!(outcome instanceof $T.Success<?> success)) return null", outcome)
            .addStatement("source = success.value()")
            .endControlFlow()
            .addStatement("if (source == null) return null")
            .addStatement("if (source instanceof $T record) return $T.of(record)", RECORD, LIST)
            .addStatement("$T<$T> records = new $T<>()", LIST, RECORD, ARRAY_LIST)
            .addStatement("for ($T element : ($T<?>) source) records.add(($T) element)", Object.class, LIST, RECORD)
            .addStatement("return records")
            .build();
    }
}
