package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import no.sikt.graphitron.emit.HeldReadQuery.Answer;
import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Emits the fetcher of a field {@link HeldReadQuery} reads: the member of the object its parent holds, the
 * column or node id of the record it holds, or what it holds itself where that passes through. The
 * fetcher takes the parent's value alone and is registered as a light one, graphql-java building no
 * environment for it. A type backed by one class is read alike wherever it is reached; one nested in
 * records of several tables is not, and its field's fetcher finds the occurrence it was reached through
 * and calls that occurrence's method ({@link OccurrenceDispatch}).
 *
 * <p>Under an outcome what is held is its success's value; an error arm, or a success of nothing, holds
 * nothing, which answers the empty list for a non-null list and otherwise null. A field under an outcome
 * at one occurrence and under the bare value at another tells the two apart by what it is given.
 */
public final class HeldReadEmitter {

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    private HeldReadEmitter() {}

    /**
     * The generated classes the fetchers call into: the outcome, the node id encoder, the helper reading an
     * enum's database literal, and the generated enum's own helper reading a known name.
     */
    public record Runtime(ClassName outcome, ClassName nodeIdEncoder, ClassName columnValues,
                          KnownNameCall knownName) {
        public Runtime {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(nodeIdEncoder, "nodeIdEncoder");
            Objects.requireNonNull(columnValues, "columnValues");
            Objects.requireNonNull(knownName, "knownName");
        }
    }

    /**
     * The call answering {@code value} where it names a value of the GraphQL enum {@code enumType}, else
     * null, for the field at {@code coordinate}.
     */
    @FunctionalInterface
    public interface KnownNameCall {
        CodeBlock of(String enumType, CodeBlock value, String coordinate);
    }

    /** What one field renders: its methods, and whether they call the occurrence dispatch's helper. */
    public record Rendered(List<MethodSpec> methods, boolean dispatches) {
        public Rendered {
            methods = List.copyOf(methods);
        }
    }

    /** The methods of the field read at {@code occurrences}, every one of its field's, its fetcher first. */
    public static Rendered render(List<Occurrence> occurrences, Runtime runtime) {
        var first = occurrences.get(0);
        if (occurrences.stream().map(Occurrence::value).distinct().count() == 1) {
            return new Rendered(List.of(read(first.fieldName(), occurrences, runtime)), false);
        }
        var methods = new ArrayList<MethodSpec>();
        methods.add(OccurrenceDispatch.dispatch(first.typeName(), first.fieldName(), occurrences.stream()
            .map(o -> new OccurrenceDispatch.Arm(o.coordinate(), methodName(o))).toList()));
        occurrences.forEach(o -> methods.add(read(methodName(o), List.of(o), runtime)));
        return new Rendered(methods, true);
    }

    private static String methodName(Occurrence occurrence) {
        return OccurrenceDispatch.methodName(occurrence.fieldName(), occurrence.coordinate());
    }

    /**
     * The method {@code name} answering the one value of {@code occurrences}: the field's fetcher, handed
     * the parent's value, or one occurrence's, handed the environment the dispatch is.
     */
    private static MethodSpec read(String name, List<Occurrence> occurrences, Runtime runtime) {
        var first = occurrences.get(0);
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class);
        if (name.equals(first.fieldName())) {
            method.addParameter(Object.class, "source");
        } else {
            method.addParameter(ENV, "env").addStatement("$T source = env.getSource()", Object.class);
        }
        if (occurrences.stream().anyMatch(Occurrence::outcome)) {
            method.beginControlFlow("if (source instanceof $T<?> outcome)", runtime.outcome())
                .beginControlFlow("if (!(outcome instanceof $T.Success<?> success) || success.value() == null)", runtime.outcome())
                .addStatement("return $L", first.nonNullList() ? CodeBlock.of("$T.of()", List.class) : CodeBlock.of("null"))
                .endControlFlow()
                .addStatement("source = success.value()")
                .endControlFlow();
        }
        return method.addStatement("return $L", switch (first.value()) {
            case Value.Member member -> CodeBlock.of("(($T) source).$L()",
                SessionIdentityRows.classOf(member.className()), member.method());
            case Value.Itself ignored -> CodeBlock.of("source");
            case Value.Column column -> {
                var read = get(column.tablesClass(), column.tableField(), column.column());
                yield switch (column.answer()) {
                    case Answer.Direct ignored -> read;
                    case Answer.DatabaseLiteral ignored -> CodeBlock.of("$T.literal($L)", runtime.columnValues(), read);
                    case Answer.KnownName known -> runtime.knownName().of(known.enumType(), read,
                        first.typeName() + "." + first.fieldName());
                };
            }
            case Value.Id id -> CodeBlock.of("$T.$L($L)", runtime.nodeIdEncoder(),
                NodeIdHelperNames.encode(id.node().typeName()), CodeBlock.join(id.node().keyColumns().stream()
                    .map(c -> get(id.node().tablesClass(), id.node().tableField(), c.javaName())).toList(), ", "));
        }).build();
    }

    /** The value of one column of the record held. */
    private static CodeBlock get(String tablesClass, String tableField, String column) {
        return CodeBlock.of("(($T) source).get($T.$L.$L)", RECORD, CatalogRefs.className(tablesClass), tableField, column);
    }
}
