package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.emit.RoutinePayloadQuery.Row;
import no.sikt.graphitron.emit.RoutinePayloadQuery.Rows;
import no.sikt.graphitron.emit.RoutineWriteQuery.Pair;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
 * <p>The re-reading field is a child of the keys its parent holds, which {@link HandedChildEmitter}
 * renders as it renders every field of an object a root producer hands its records to.
 */
public final class RoutinePayloadEmitter {

    private RoutinePayloadEmitter() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    /** The body's own names, which a local named after a parameter must not shadow. */
    private static final Set<String> TAKEN = Set.of("env", "dsl", "source", "keys", "numbered");

    /** The read's body and the helpers it calls, each node id's decode. */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers) {
        public Rendered {
            helpers = List.copyOf(helpers);
        }
    }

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

    private static List<RoutineWriteQuery.Column> targetColumns(Row row) {
        var out = new ArrayList<RoutineWriteQuery.Column>();
        row.reRead().capturedPairs().forEach(p -> out.add(p.target()));
        return out;
    }
}
