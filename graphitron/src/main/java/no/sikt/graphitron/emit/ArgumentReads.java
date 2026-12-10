package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * How a client's value is read off the fetch into a local, from plain values: the local's type, its
 * name and the path of argument and input field names the value sits at. Shared by every emitter of a
 * call, a service's fill, a routine write's and a routine read's argument alike, and by the outbox's
 * payload keys, which read an argument path as a call does; which read a binding
 * takes is the store's to state, and each caller's own query reads that, so nothing here reads the
 * store.
 */
final class ArgumentReads {

    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName STRING = ClassName.get("java.lang", "String");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");

    private ArgumentReads() {}

    /**
     * The value as it arrives: the argument itself target-typed, an input field below it through each
     * input object on the way, {@code null} wherever one is absent.
     */
    static CodeBlock value(TypeName type, String local, List<String> path) {
        if (path.size() == 1) {
            return CodeBlock.of("$T $L = env.getArgument($S)", type, local, path.getFirst());
        }
        var read = CodeBlock.builder().add("env.getArgument($S) instanceof $T<?, ?> map1", path.getFirst(), MAP);
        for (int i = 1; i < path.size() - 1; i++) {
            read.add(" && map$L.get($S) instanceof $T<?, ?> map$L", i, path.get(i), MAP, i + 1);
        }
        int last = path.size() - 1;
        // Boxed, since an absent level reads null; a primitive parameter unboxes it at the call.
        var boxed = type.box();
        var value = CodeBlock.of("$L ? ($T) map$L.get($S) : null", read.build(), boxed, last, path.get(last));
        return declare(boxed, local, value);
    }

    /** A value reached through input objects: the condition that it is there, and the value under it. */
    record Reached(CodeBlock condition, CodeBlock value) {}

    /**
     * The value at step {@code to} of {@code steps}, reached through input objects only, so that a
     * value left out on the way is told apart from one sent: what an outbox payload key reads, where
     * a key left out is absent rather than {@code null}. {@code root} is the argument's own value,
     * read as {@code steps}' first name. Each step above {@code to} fails the condition where it is
     * left out, {@code null}, or no input object. Where {@code nullAtLast} the value at {@code to} may
     * be an explicit {@code null}, and only its being left out fails the condition; otherwise a
     * {@code null} there fails it too. The pattern locals are named off {@code local}.
     */
    static Reached reached(List<String> steps, int to, CodeBlock root, String local, boolean nullAtLast) {
        if (to == 0) {
            return new Reached(nullAtLast ? CodeBlock.of("env.containsArgument($S)", steps.getFirst())
                : CodeBlock.of("$L != null", root), root);
        }
        // root instanceof Map<?, ?> l_1 && l_1.get("b") instanceof Map<?, ?> l_2 && l_2.containsKey("c")
        var condition = CodeBlock.builder();
        var current = root;
        for (int i = 1; i <= to; i++) {
            String pattern = local + "_" + i;
            condition.add(i == 1 ? "$L instanceof $T<?, ?> $L" : " && $L instanceof $T<?, ?> $L", current, MAP, pattern);
            current = CodeBlock.of("$L.get($S)", pattern, steps.get(i));
        }
        String last = local + "_" + to;
        condition.add(nullAtLast ? CodeBlock.of(" && $L.containsKey($S)", last, steps.get(to))
            : CodeBlock.of(" && $L != null", current));
        return new Reached(condition.build(), current);
    }

    /**
     * Statements declaring {@code target}, an {@code Object}, as the value at the last of
     * {@code steps}, read from {@code value}, the value at step {@code from}. A step in {@code lists}
     * above the last is read once per element, into a list of what each element gives in the list's
     * order, one list deeper for each such step; a step that is no list is an input object, stepped
     * into by the next name. Where a level is absent, left out, {@code null} or not what its step
     * declares, the value at its depth is {@code null}: {@code target} where it is above the first
     * list, the element's place in its list below it. At the last step {@code landing} is rendered
     * over the value there, whatever its type, a list included. Any number of lists is walked; a
     * caller with a limit of its own states it.
     *
     * <pre>{@code
     * Object read = null;
     * if (wire instanceof Map<?, ?> read_1 && read_1.get("links") instanceof List<?> read_2) {
     *     List<Object> read_3 = new ArrayList<>(read_2.size());
     *     for (Object read_4 : read_2) {
     *         Object read_5 = null;
     *         if (read_4 instanceof Map<?, ?> read_6) {
     *             read_5 = read_6.get("bookingId");
     *         }
     *         read_3.add(read_5);
     *     }
     *     read = read_3;
     * }
     * }</pre>
     */
    static CodeBlock throughLists(List<String> steps, Set<Integer> lists, int from, CodeBlock value,
                                  String target, UnaryOperator<CodeBlock> landing) {
        var b = CodeBlock.builder().addStatement("$T $L = null", Object.class, target);
        new Walk(steps, lists, target, landing, b).at(from, value, target);
        return b.build();
    }

    /** The statements {@link #throughLists} renders, one level at a time, its locals numbered off its target. */
    private record Walk(List<String> steps, Set<Integer> lists, String prefix, UnaryOperator<CodeBlock> landing,
                        CodeBlock.Builder b, int[] names) {

        Walk(List<String> steps, Set<Integer> lists, String prefix, UnaryOperator<CodeBlock> landing,
             CodeBlock.Builder b) {
            this(steps, lists, prefix, landing, b, new int[]{0});
        }

        private String name() {
            return prefix + "_" + ++names[0];
        }

        /** Assigns {@code into} the value read from {@code value}, the value at step {@code at}. */
        void at(int at, CodeBlock value, String into) {
            if (at == steps.size() - 1) {
                b.addStatement("$L = $L", into, landing.apply(value));
                return;
            }
            if (!lists.contains(at)) {
                field(at, value, into);
                return;
            }
            String list = name();
            String out = name();
            String element = name();
            String each = name();
            b.beginControlFlow("if ($L instanceof $T<?> $L)", value, LIST, list)
                .addStatement("$T<$T> $L = new $T<>($L.size())", LIST, Object.class, out, ARRAY_LIST, list)
                .beginControlFlow("for ($T $L : $L)", Object.class, element, list)
                .addStatement("$T $L = null", Object.class, each);
            field(at, CodeBlock.of("$L", element), each);
            b.addStatement("$L.add($L)", out, each)
                .endControlFlow()
                .addStatement("$L = $L", into, out)
                .endControlFlow();
        }

        /** The input object {@code value} at step {@code at}, into its field on the next step. */
        private void field(int at, CodeBlock value, String into) {
            String map = name();
            b.beginControlFlow("if ($L instanceof $T<?, ?> $L)", value, MAP, map);
            at(at + 1, CodeBlock.of("$L.get($S)", map, steps.get(at + 1)), into);
            b.endControlFlow();
        }
    }

    /**
     * An enum argument into a Java enum. graphql-java hands an enum value over as its runtime value,
     * the string the schema gives it, so the string is read off the fetch and turned into the
     * parameter's constant of the same name, or into a list of them.
     */
    static List<CodeBlock> enumConstant(TypeName type, String local, List<String> path) {
        var wire = local + "Wire";
        if (type instanceof ParameterizedTypeName list && LIST.equals(list.rawType())) {
            var element = list.typeArguments().getFirst();
            return List.of(value(ParameterizedTypeName.get(LIST, STRING), wire, path),
                CodeBlock.of("$T $L = $L == null ? null : $L.stream().map($T::valueOf).toList()",
                    type, local, wire, wire, element));
        }
        return List.of(value(STRING, wire, path),
            CodeBlock.of("$T $L = $L == null ? null : $T.valueOf($L)", type, local, wire, type, wire));
    }

    /**
     * A list copied into an array of the parameter's component type, in the list's order: graphql-java
     * hands a list over as a {@code java.util.List}, which a routine's array parameter does not take.
     */
    static List<CodeBlock> array(ArrayTypeName type, String local, List<String> path) {
        var elements = ParameterizedTypeName.get(LIST, type.componentType());
        return List.of(value(elements, local + "Elements", path),
            CodeBlock.of("$T $L = $LElements == null ? null : $LElements.toArray(new $T[0])",
                type, local, local, local, type.componentType()));
    }

    /**
     * A node id read as it arrives and handed to {@code helper}, which decodes it into what the
     * parameter takes, a malformed id a client error.
     */
    static List<CodeBlock> decoded(TypeName type, String local, List<String> path, String helper) {
        return List.of(value(ClassName.get(Object.class), local + "Wire", path),
            CodeBlock.of("$T $L = $L($LWire)", type, local, helper, local));
    }

    /**
     * A local of the parameter's type. A cast from {@code Object} to a generic type cannot be
     * checked, which the build treats as an error, so such a local suppresses that one warning at the
     * narrowest scope it can, the declaration itself.
     */
    static CodeBlock declare(TypeName type, String local, CodeBlock value) {
        return type instanceof ParameterizedTypeName
            ? CodeBlock.of("@$T($S) $T $L = $L", SuppressWarnings.class, "unchecked", type, local, value)
            : CodeBlock.of("$T $L = $L", type, local, value);
    }
}
