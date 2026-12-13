package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.RoutinePayloadQuery.Row;
import no.sikt.graphitron.emit.RoutinePayloadQuery.Rows;
import no.sikt.graphitron.emit.RoutineWriteQuery.Pair;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Emits a routine read on the query root returning a payload, from {@link RoutinePayloadQuery}'s
 * rows, as the two statements the store states it as.
 *
 * <p>The read's body, {@link #body}, is {@code public static Result<RecordN<...>> <body>(DataFetchingEnvironment env,
 * DSLContext dsl)}: it reads the routine's arguments off the request ({@link RoutineArgumentEmitter}),
 * calls the routine, and selects from its result the columns that name the re-read table's key, in
 * the order the routine returned its rows, re-typed under that table's key fields. That list of keys
 * is the payload's value. The fetcher graphql-java calls is {@link FrameEmitter}'s frame around the
 * body, which runs it on the connection the store states for the read. Nothing is written, so no
 * transaction is opened.
 *
 * <p>The re-reading field's fetcher, {@link #reRead}, sits in the payload type's fetchers class and
 * reads the table's rows for the keys its parent holds, through the lift {@link LiftEmitter#lift}
 * renders, one statement for the whole list, in the keys' order; no loader is needed, a root's payload
 * being one. It runs on the connection the store states for it: the key the read handed down where
 * the read is routed, the request's own in a graph with no tenant column.
 */
public final class RoutinePayloadEmitter {

    private RoutinePayloadEmitter() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName FETCHER_RESULT = ClassName.get("graphql.execution", "DataFetcherResult");

    /** The body's own names, which a local named after a parameter must not shadow. */
    private static final Set<String> TAKEN = Set.of("env", "dsl", "source", "keys", "numbered");

    /** The read's body and the helpers it calls, each node id's decode. */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers) {
        public Rendered {
            helpers = List.copyOf(helpers);
        }
    }

    /** The re-reading field's fetcher, its lift, and the lifted table's derived source table. */
    public record ReRead(MethodSpec fetcher, MethodSpec lift, ClassName source, TypeSpec sourceTable) {}

    /** The type of the read's value: the captured keys, typed as the re-read table's key fields. */
    public static TypeName valueType(Row row) {
        return ParameterizedTypeName.get(RESULT, RoutineWriteEmitter.keyRecordType(targetColumns(row)));
    }

    /**
     * Renders the read's body for {@code row}, named {@code bodyName}, its node id arguments decoded
     * through {@code decode}.
     */
    public static Rendered body(Row row, Rows rows, String bodyName, NodeIdDecodeEmitter.Runtime decode) {
        var call = row.call();
        var arguments = RoutineArgumentEmitter.render(row.coordinate(), call.arguments(), TAKEN,
            argument -> rows.decodeFor(row, argument), decode);
        var reRead = row.reRead();
        var builder = MethodSpec.methodBuilder(bodyName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueType(row))
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addException(Exception.class);
        // The arguments go first, node-id decodes among them, ahead of the call: a malformed id is a
        // client error about an argument, raised before anything is read.
        arguments.reads().forEach(builder::addStatement);
        builder.addStatement("$T source = $T.$L($L)", RoutineWriteEmitter.tableClass(call.resultTable()),
            CatalogRefs.className(call.routinesClassName()), call.methodName(),
            CodeBlock.join(arguments.arguments(), ", "));
        builder.addCode(RoutineWriteEmitter.capture(valueType(row),
            reRead.capturedPairs().stream().map(Pair::source).toList(),
            RoutineWriteEmitter.keyFields(reRead.table(), targetColumns(row)), true, List.of(),
            CodeBlock.of("dsl"), ""));
        return new Rendered(builder.addStatement("return keys").build(), arguments.helpers());
    }

    /**
     * Renders the re-reading field's fetcher for {@code row}, in the payload type's fetchers class
     * {@code fetchersClass}: {@code fieldName(env)} reads the parent's keys, reaches its connection and
     * hands both to its lift, {@code <field>Lift}.
     *
     * @param projection           the re-read type's projection unit
     * @param selectionOccurrences the generated selection scaffold
     * @param frame                the generated classes the fetcher routes a failure and reaches the
     *                             request's connection through
     * @param ownedConnections     the connection carrier a handed-down or empty-tenant key is reached
     *                             through
     * @param connectionKey        the connection key class whose default source an unscoped read runs on
     */
    public static ReRead reRead(Row row, Rows rows, ClassName fetchersClass, ClassName projection,
            ClassName selectionOccurrences, FrameEmitter.Runtime frame, ClassName ownedConnections,
            ClassName connectionKey) {
        var lift = rows.liftFor(row);
        var source = fetchersClass.nestedClass(LiftEmitter.sourceTableName(lift.table()));
        String fieldName = row.reRead().fieldName();
        String liftName = fieldName + "Lift";
        var liftMethod = LiftEmitter.lift(lift, liftName, source, projection, selectionOccurrences,
            Optional.empty(), rows.projectsWithSession(lift.targetType()));
        var sourceTable = LiftEmitter.sourceTable(source, lift.table(), lift.key()).toBuilder()
            .addModifiers(Modifier.STATIC).build();
        var value = ParameterizedTypeName.get(LIST, RECORD);
        var keys = ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD));
        var dsl = connection(row, rows.reReadConnectionFor(row), frame.dslContext(), ownedConnections, connectionKey);
        var fetcher = MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(FETCHER_RESULT, value))
            .addParameter(ENV, "env")
            .addComment("The parent is the read's payload: the keys its routine's rows named, in their order.")
            .beginControlFlow("if (!(env.getSource() instanceof $T<?> held))", LIST)
            .addStatement("return null")
            .endControlFlow()
            .beginControlFlow("try")
            .addStatement("$T dsl = $L", DSL_CONTEXT, dsl)
            .addStatement("@$T($S) $T keys = ($T) held", SuppressWarnings.class, "unchecked", keys, keys)
            .addStatement("$T value = $T.$L(env, dsl, keys)", value, fetchersClass, liftName)
            .addStatement("return $T.<$T>newResult().data(value).build()", FETCHER_RESULT, value)
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.surfaceClientErrorOrRedact(thrown, env)", frame.errorRouter())
            .endControlFlow()
            .build();
        return new ReRead(fetcher, liftMethod, source, sourceTable);
    }

    /**
     * The connection the re-read runs on, off the one the store states for it: the key the read handed
     * down where it inherits one, the key with an empty tenant part where its table lies in no tenant's
     * scope, the request's own where the store states none. A re-read under a root is never routed or
     * scattered itself; either is drift.
     */
    private static CodeBlock connection(Row row, Optional<ConnectionQuery.Row> stated,
            Function<String, CodeBlock> requestDsl, ClassName ownedConnections, ClassName connectionKey) {
        if (stated.isEmpty()) {
            return requestDsl.apply("env");
        }
        return switch (stated.get().outcome()) {
            case INHERIT -> CodeBlock.of("$T.dslHandedDown(env)", ownedConnections);
            case UNSCOPED -> CodeBlock.of("$T.dslFor(env, $T.defaultSource())", ownedConnections, connectionKey);
            case ROUTED, SCATTER -> throw new IllegalStateException("Graphitron generator bug (routine payload"
                + " connection): the store states " + stated.get().outcome() + " for " + row.reReadCoordinate()
                + ", a re-read under the routine read " + row.coordinate() + ", which inherits the read's key");
        };
    }

    private static List<RoutineWriteQuery.Column> targetColumns(Row row) {
        var out = new ArrayList<RoutineWriteQuery.Column>();
        row.reRead().capturedPairs().forEach(p -> out.add(p.target()));
        return out;
    }
}
