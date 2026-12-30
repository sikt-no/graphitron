package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;

import javax.lang.model.element.Modifier;

import java.util.List;

/**
 * Emits the fetcher of a field {@link HeldReadQuery} reads: the member of the object its parent holds,
 * or that object itself where it passes through. The fetcher takes the parent's value alone and is
 * registered as a light one, graphql-java building no environment for it, so it is one per field: every
 * occurrence has the same value, a type being backed by one class.
 *
 * <p>Under an outcome the object is its success's value; an error arm, or a success of nothing, holds
 * no object, which answers the empty list for a non-null list and otherwise null. A field under an
 * outcome at one occurrence and under the bare object at another tells the two apart by what it is given.
 */
public final class HeldReadEmitter {

    private HeldReadEmitter() {}

    /**
     * The fetcher of the field read at {@code occurrences}, every one of its field's, named for it;
     * {@code outcome} is the generated {@code Outcome}.
     */
    public static MethodSpec render(List<Occurrence> occurrences, ClassName outcome) {
        var first = occurrences.get(0);
        if (occurrences.stream().anyMatch(o -> !o.value().equals(first.value()))) {
            throw new IllegalStateException("Graphitron generator bug (held read): " + first.typeName() + "."
                + first.fieldName() + " is read differently at its occurrences, " + occurrences
                + ", and no defect stopped it");
        }
        var method = MethodSpec.methodBuilder(first.fieldName())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source");
        if (occurrences.stream().anyMatch(Occurrence::outcome)) {
            method.beginControlFlow("if (source instanceof $T<?> outcome)", outcome)
                .beginControlFlow("if (!(outcome instanceof $T.Success<?> success) || success.value() == null)", outcome)
                .addStatement("return $L", first.nonNullList() ? CodeBlock.of("$T.of()", List.class) : CodeBlock.of("null"))
                .endControlFlow()
                .addStatement("source = success.value()")
                .endControlFlow();
        }
        return method.addStatement("return $L", switch (first.value()) {
            case Value.Member member -> CodeBlock.of("(($T) source).$L()",
                SessionIdentityRows.classOf(member.className()), member.method());
            case Value.Itself ignored -> CodeBlock.of("source");
        }).build();
    }
}
