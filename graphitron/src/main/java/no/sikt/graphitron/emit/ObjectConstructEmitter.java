package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The fetcher of a {@code @construct} field under a service's object, as {@link ConstructEmission.ObjectConstruct}
 * states it: the record of the type it builds, each component read off the parent object through the
 * chain of members its slot's fill names, or {@code null} where the stated absence says so. There is no
 * query: the parent's values are the object the service handed back, and the store states what the
 * fetcher reads and when it answers {@code null}; the fetcher decides nothing beyond that.
 */
public final class ObjectConstructEmitter {

    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    private ObjectConstructEmitter() {}

    /**
     * {@code public static Object <field>(DataFetchingEnvironment env)}: null for no parent, the
     * outcome's value where the parent is a producer's outcome and null where it holds none; else each
     * component read null-safely along its chain, null where the stated mode proves the construct
     * absent (ANY: any member taking part absent; ALL: all of them; a member absent where any value
     * proving it is null), else the record. {@code outcome} is the generated {@code Outcome} class.
     */
    public static MethodSpec fetcher(String outputPackage, ConstructEmission.ObjectConstruct construct,
                                     ConstructEmission.Type type, ClassName outcome) {
        String field = construct.field().substring(construct.field().indexOf('.') + 1);
        var parent = ClassName.bestGuess(construct.parentClass());
        var method = MethodSpec.methodBuilder(field)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("$T source = env.getSource()", Object.class);
        if (construct.parentOutcome()) {
            // The parent is the outcome its producer handed back: the object is its value, and its
            // error arm, or a value of nothing, builds nothing.
            method.beginControlFlow("if (source instanceof $T<?> outcome)", outcome)
                .beginControlFlow("if (!(outcome instanceof $T.Success<?> success))", outcome)
                .addStatement("return null")
                .endControlFlow()
                .addStatement("source = success.value()")
                .endControlFlow();
        }
        method.beginControlFlow("if (source == null)")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("$T parent = ($T) source", parent, parent);
        var locals = new LinkedHashMap<String, String>();
        for (var component : type.components()) {
            String local = "v" + component.position();
            locals.put(component.slot(), local);
            readChain(method, construct.slot(component.slot()), local,
                CatalogRefs.decodeBindingType(component.javaType()));
        }
        var absent = absence(construct, locals);
        if (absent != null) {
            method.beginControlFlow("if ($L)", absent)
                .addStatement("return null")
                .endControlFlow();
        }
        var values = type.components().stream().map(c -> CodeBlock.of("$L", locals.get(c.slot()))).toList();
        return method.addStatement("return new $T($L)", ProjectionEmitter.constructRecordClass(outputPackage, type.name()),
            CodeBlock.join(values, ", ")).build();
    }

    /** Reads {@code slot}'s chain off {@code parent} into {@code local} of {@code type}, null where a member on the way is. */
    private static void readChain(MethodSpec.Builder method, ConstructEmission.ValueSlot slot, String local, TypeName type) {
        String current = "parent";
        var chain = slot.chain();
        for (int i = 0; i < chain.size() - 1; i++) {
            var step = chain.get(i);
            String next = local + "_" + i;
            // A member's declared yield, boxed so a missing parent reads as null.
            method.addStatement("$T $L = $L == null ? null : $L.$L()", SessionIdentityRows.typeOf(step.declaredType()).box(),
                next, current, current, step.method());
            current = next;
        }
        method.addStatement("$T $L = $L == null ? null : $L.$L()", type, local, current, current,
            chain.getLast().method());
    }

    /** The condition proving the construct absent, or null where the store states it never is. */
    private static CodeBlock absence(ConstructEmission.ObjectConstruct construct, Map<String, String> locals) {
        if (construct.mode() == null || construct.members().isEmpty()) {
            return null;
        }
        var members = new ArrayList<CodeBlock>();
        for (List<String> slots : construct.members()) {
            var nulls = slots.stream().distinct().map(s -> CodeBlock.of("$L == null", locals.get(s))).toList();
            members.add(nulls.size() == 1 ? nulls.getFirst() : CodeBlock.of("($L)", CodeBlock.join(nulls, " || ")));
        }
        return CodeBlock.join(members, switch (construct.mode()) {
            case "ANY" -> " || ";
            case "ALL" -> " && ";
            default -> throw new IllegalStateException("The store states the absence mode " + construct.mode()
                + " for " + construct.field());
        });
    }
}
