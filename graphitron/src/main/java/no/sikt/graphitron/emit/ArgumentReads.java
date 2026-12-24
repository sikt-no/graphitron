package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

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
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName COLLECTORS = ClassName.get("java.util.stream", "Collectors");
    /** The containers a list of enum values is read into, each element as its constant. */
    private static final Set<ClassName> COLLECTIONS = Set.of(LIST, SET, ClassName.get("java.util", "Collection"));

    private ArgumentReads() {}

    /**
     * The value as it arrives: the argument itself target-typed, an input field below it through each
     * input object on the way, {@code null} wherever one is absent.
     */
    static CodeBlock value(TypeName type, String local, List<String> path) {
        if (path.size() == 1) {
            return CodeBlock.of("$T $L = env.getArgument($S)", type, local, path.getFirst());
        }
        var reached = reached(path, path.size() - 1, CodeBlock.of("env.getArgument($S)", path.getFirst()), "map",
            AtLast.ANY);
        // Boxed, since an absent level reads null; a primitive parameter unboxes it at the call.
        var boxed = type.box();
        return declare(boxed, local, CodeBlock.of("$L ? ($T) $L : null", reached.condition(), boxed, reached.value()));
    }

    /** A value reached through input objects: the condition that it is there, and the value under it. */
    record Reached(CodeBlock condition, CodeBlock value) {}

    /** What the condition of {@link #reached} asks of the value at the step it reaches. */
    enum AtLast {
        /** Nothing: the value is read, {@code null} where it is left out. */
        ANY,
        /** That it was sent, an explicit {@code null} included. */
        SENT,
        /** That it was sent and is not {@code null}. */
        NON_NULL
    }

    /**
     * The value at step {@code to} of {@code steps}, reached through input objects only. {@code root}
     * is the argument's own value, read as {@code steps}' first name. Each step above {@code to} fails
     * the condition where it is left out, {@code null}, or no input object, and {@code atLast} says
     * what the value at {@code to} must be besides: an outbox payload key asks that it was
     * {@link AtLast#SENT sent}, since a key left out is absent rather than {@code null}. The pattern
     * locals are named off {@code local}. Where {@code to} is the argument itself and {@code atLast}
     * asks nothing, the condition is {@code true}.
     *
     * <pre>{@code
     * root instanceof Map<?, ?> local_1 && local_1.get("b") instanceof Map<?, ?> local_2 && local_2.containsKey("c")
     * }</pre>
     */
    static Reached reached(List<String> steps, int to, CodeBlock root, String local, AtLast atLast) {
        var conditions = new java.util.ArrayList<CodeBlock>();
        var current = root;
        String last = null;
        for (int i = 1; i <= to; i++) {
            last = local + "_" + i;
            conditions.add(CodeBlock.of("$L instanceof $T<?, ?> $L", current, MAP, last));
            current = CodeBlock.of("$L.get($S)", last, steps.get(i));
        }
        switch (atLast) {
            case ANY -> { }
            case SENT -> conditions.add(to == 0 ? CodeBlock.of("env.containsArgument($S)", steps.getFirst())
                : CodeBlock.of("$L.containsKey($S)", last, steps.get(to)));
            case NON_NULL -> conditions.add(CodeBlock.of("$L != null", current));
        }
        return new Reached(conditions.isEmpty() ? CodeBlock.of("true") : CodeBlock.join(conditions, " && "),
            current);
    }

    /**
     * What a walk renders at its last step: statements assigning {@code into} what the value there,
     * {@code value}, gives. A local of its own is named by {@code names}, so it cannot collide with
     * the walk's.
     */
    @FunctionalInterface
    interface Landing {
        CodeBlock assign(CodeBlock value, String into, Supplier<String> names);

        /** The value as it is. */
        static Landing asIs() {
            return (value, into, names) -> CodeBlock.builder().addStatement("$L = $L", into, value).build();
        }
    }

    /**
     * Statements declaring {@code target}, an {@code Object}, as the value at the last of
     * {@code steps}, read from {@code value}, the value at step {@code from}. Each position in
     * {@code lists}, every one of them above the last step, is a list read once per element, into a
     * list of what each element gives in the list's order, one list deeper for each such step; any
     * other step above the last is an input object, stepped into by the next name. Where a level is
     * absent, left out, {@code null} or not what its step declares, the value at its depth is
     * {@code null}: {@code target} where it is above the first list, the element's place in its list
     * below it. At the last step {@code landing} renders the value there, whatever its type, a list
     * included. Any number of lists is walked; a caller with a limit of its own states it.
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
                                  String target, Landing landing) {
        if (lists.stream().anyMatch(i -> i < from || i >= steps.size() - 1)) {
            throw new IllegalArgumentException("lists " + lists + " lie outside the steps walked, " + from
                + " up to the last of " + steps);
        }
        var b = CodeBlock.builder().addStatement("$T $L = null", Object.class, target);
        new Walk(steps, lists, target, landing, b, new int[]{0}).at(from, value, target);
        return b.build();
    }

    /** The statements {@link #throughLists} renders, one level at a time, its locals numbered off its target. */
    private record Walk(List<String> steps, Set<Integer> lists, String prefix, Landing landing,
                        CodeBlock.Builder b, int[] names) {

        private String name() {
            return prefix + "_" + ++names[0];
        }

        /** Assigns {@code into} the value read from {@code value}, the value at step {@code at}. */
        void at(int at, CodeBlock value, String into) {
            if (at == steps.size() - 1) {
                b.add(landing.assign(value, into, this::name));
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
     * parameter's constant of the same name, or into a list or an array of them. An array keeps the
     * list's order and its nulls, as a list copied into an array does.
     */
    static List<CodeBlock> enumConstant(TypeName type, String local, List<String> path) {
        var wire = local + "Wire";
        return List.of(value(enumWire(type), wire, path),
            CodeBlock.of("$T $L = $L", type, local, enumConstants(type, wire)));
    }

    /**
     * What an enum value arrives as where {@code type} takes it as its constant: a {@code List} of
     * names where the type is a list, a set, a collection or an array of the enum, the name itself
     * otherwise.
     */
    static TypeName enumWire(TypeName type) {
        return type instanceof ArrayTypeName || type instanceof ParameterizedTypeName collection
                && COLLECTIONS.contains(collection.rawType())
            ? ParameterizedTypeName.get(LIST, STRING) : STRING;
    }

    /**
     * {@code wire}, a local of {@link #enumWire}'s type, as {@code type} takes it: the constant of
     * the name, or each name's constant in a list, a set or an array, in the list's order, {@code null}
     * staying {@code null}.
     */
    static CodeBlock enumConstants(TypeName type, String wire) {
        if (type instanceof ParameterizedTypeName set && SET.equals(set.rawType())) {
            return CodeBlock.of("$L == null ? null : $L.stream().map($T::valueOf).collect($T.toCollection($T::new))",
                wire, wire, set.typeArguments().getFirst(), COLLECTORS, LINKED_HASH_SET);
        }
        if (type instanceof ArrayTypeName array) {
            var element = array.componentType();
            var name = wire + "Name";
            return CodeBlock.of("$L == null ? null : $L.stream().map($L -> $L == null ? null : $T.valueOf($L))"
                    + ".toArray($T[]::new)",
                wire, wire, name, name, element, name, element);
        }
        if (type instanceof ParameterizedTypeName list && COLLECTIONS.contains(list.rawType())) {
            return CodeBlock.of("$L == null ? null : $L.stream().map($T::valueOf).toList()",
                wire, wire, list.typeArguments().getFirst());
        }
        return CodeBlock.of("$L == null ? null : $T.valueOf($L)", wire, type, wire);
    }

    /**
     * {@code value}, an expression of any type, as the constant of {@code type} its name spells, where
     * it is a {@code String}; {@code null} otherwise. {@code name} is the pattern local.
     */
    static CodeBlock enumConstantOf(CodeBlock value, TypeName type, String name) {
        return CodeBlock.of("$L instanceof $T $L ? $T.valueOf($L) : null", value, STRING, name, type, name);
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
