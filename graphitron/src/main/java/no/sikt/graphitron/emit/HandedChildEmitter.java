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
import java.util.Objects;

/**
 * Emits the fetchers of the fields {@link HandedChildQuery} reads: the fields of an object a producer
 * hands its records to that read what they were handed without a query. Each such field is an
 * ordinary child of the records it was handed, and its fetcher is one per field, whatever producers
 * return its type, rendered beside the type's other fields.
 *
 * <p>The fetcher graphql-java calls, {@code <field>(env)}, finds the occurrence it was reached
 * through and calls that occurrence's method ({@link OccurrenceDispatch}).
 *
 * <p>An occurrence's method reads the records off its parent: the parent is what the producer
 * handed back, a single record, a list of them, or either as an outcome's success, and an outcome's
 * error arm or a success of nothing hands no records, which answers nothing, the empty list for a
 * non-null list and otherwise null. An id field encodes each record's node id off its columns and
 * reads no table, a null record answering null in its place. An errors field reads the outcome's
 * error list and is the same under every occurrence.
 */
public final class HandedChildEmitter {

    private HandedChildEmitter() {}

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");

    /** The helper reading the records a parent was handed. */
    static final String HANDED = "handed$";

    /**
     * The generated classes the fetchers call into: the frame's runtime, whose error router routes a
     * failure, and the node id encoder.
     */
    public record Runtime(FrameEmitter.Runtime frame, ClassName nodeIdEncoder) {
        public Runtime {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(nodeIdEncoder, "nodeIdEncoder");
        }
    }

    /**
     * What one field renders: its methods, the fetcher graphql-java calls and each occurrence's, and
     * whether they call the occurrence dispatch's helper and the {@link #handedHelper} reading the
     * records a parent was handed, which the class carries once whichever fields call them.
     */
    public record Rendered(List<MethodSpec> methods, boolean dispatches, boolean readsHanded) {
        public Rendered {
            methods = List.copyOf(methods);
        }
    }

    /** The methods of {@code typeName}'s field {@code fieldName}, read at {@code occurrences}. */
    public static Rendered render(String typeName, String fieldName, List<Occurrence> occurrences, Runtime runtime) {
        if (occurrences.stream().allMatch(o -> o.read() instanceof Read.Errors)) {
            return new Rendered(List.of(errors(fieldName, runtime)), false, false);
        }
        if (occurrences.stream().anyMatch(o -> o.read() instanceof Read.Errors)) {
            throw new IllegalStateException("Graphitron generator bug (handed child): " + typeName + "."
                + fieldName + " is an errors field under some occurrences and not under others");
        }
        var methods = new ArrayList<MethodSpec>();
        methods.add(OccurrenceDispatch.dispatch(typeName, fieldName, occurrences.stream()
            .map(o -> new OccurrenceDispatch.Arm(o.coordinate(), methodName(o))).toList()));
        for (var occurrence : occurrences) {
            methods.add(id(occurrence, (Read.Id) occurrence.read(), runtime));
        }
        return new Rendered(methods, true, true);
    }

    /** The name of {@code occurrence}'s method: its field's, then each segment of its parent's coordinate. */
    public static String methodName(Occurrence occurrence) {
        return OccurrenceDispatch.methodName(occurrence.fieldName(), occurrence.coordinate());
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
            // A null record answers null in its place.
            method.addStatement("$T value = new $T<>(records.size())", value, ARRAY_LIST)
                .addStatement("for ($T record : records) value.add(record == null ? null : $L)", RECORD, encode);
        } else {
            method.addStatement("$T value = null", value)
                .beginControlFlow("if (!records.isEmpty() && records.get(0) != null)")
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
     * {@code handed$(source)}: the records a parent was handed, in their order, or null where it was
     * handed none: an outcome's error arm or a success of nothing.
     */
    public static MethodSpec handedHelper(Runtime runtime) {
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
            .addStatement("for ($T element : ($T<?>) source) records.add(($T) element)", Object.class, Iterable.class,
                RECORD)
            .addStatement("return records")
            .build();
    }
}
