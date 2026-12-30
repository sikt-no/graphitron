package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * How a client's value is read off the fetch into a local, from plain values: the local's type, its
 * name and the path of argument and input field names the value sits at. What the value is turned
 * into once read is {@link ArgumentConversion}'s. Shared by every emitter of a
 * call, a service's fill, a routine write's and a routine read's argument alike, and by the outbox's
 * payload keys, which read an argument path as a call does; which read a binding
 * takes is the store's to state, and each caller's own query reads that, so nothing here reads the
 * store.
 */
final class ArgumentReads {

    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LIST = ClassName.get("java.util", "List");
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
        var reached = reached(path, path.size() - 1, CodeBlock.of("env.getArgument($S)", path.getFirst()), "map",
            AtLast.ANY);
        // Boxed, since an absent level reads null; a primitive parameter unboxes it at the call.
        var boxed = type.box();
        return declare(boxed, local, CodeBlock.of("$L ? ($T) $L : null", reached.condition(), boxed, reached.value()));
    }

    /**
     * {@link #value} read off the map of arguments {@code arguments} is, as a selected field states its
     * own: where a field is read inside another's statement, the environment holds the outer one's.
     */
    static CodeBlock valueIn(CodeBlock arguments, TypeName type, String local, List<String> path) {
        var root = CodeBlock.of("$L.get($S)", arguments, path.getFirst());
        var boxed = type.box();
        if (path.size() == 1) {
            return declare(boxed, local, typed(boxed, root));
        }
        // Named off the local, since one block may read several.
        var reached = reached(path, path.size() - 1, root, local, AtLast.ANY);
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

    /** What an input object arrives as. */
    private static final TypeName INPUT_OBJECT = ParameterizedTypeName.get(MAP, ClassName.get(String.class), ClassName.OBJECT);

    /**
     * The type the value at step {@code at} of a path read through lists arrives as, a step above the
     * last: a list of input objects where {@code lists} holds it, one input object otherwise.
     */
    static TypeName arrivesAs(Set<Integer> lists, int at) {
        return lists.contains(at) ? ParameterizedTypeName.get(LIST, INPUT_OBJECT) : INPUT_OBJECT;
    }

    /**
     * The name of the local holding the value at step {@code at} of {@code steps}: the step's own name
     * and its depth, which keeps it clear of a keyword and of every other step's.
     */
    static String levelLocal(List<String> steps, int at) {
        return steps.get(at) + at;
    }

    /**
     * The body of a method reading the value at the last of {@code steps}, as {@code type}, from the
     * argument at the first, its parameter named {@link #levelLocal} of step 0 and typed
     * {@link #arrivesAs}. Each step is read into a local of the type it arrives as, one cast per
     * input field read: each position in {@code lists}, every one of them above the last step, is a
     * list read element by element into a {@code List} of what each gives, in order, one list deeper
     * for each; any other step above the last is an input object. {@code type} is the list each level
     * of lists gathers into, down to the last step's own type. Where a level is absent, left out or
     * {@code null}, the value at its depth is {@code null}: the whole value where it is above the
     * first list, the element's place in its list below it.
     *
     * <pre>{@code
     * @SuppressWarnings("unchecked") List<Map<String, Object>> groups1 = input0 == null ? null
     *     : (List<Map<String, Object>>) input0.get("groups");
     * List<List<Integer>> groups1Out = null;
     * if (groups1 != null) {
     *     groups1Out = new ArrayList<>(groups1.size());
     *     for (Map<String, Object> groups1Element : groups1) {
     *         ...
     *         Integer id3 = items2Element == null ? null : (Integer) items2Element.get("id");
     *         ...
     *     }
     * }
     * return groups1Out;
     * }</pre>
     */
    static CodeBlock readThroughLists(List<String> steps, Set<Integer> lists, TypeName type) {
        if (lists.stream().anyMatch(i -> i < 0 || i >= steps.size() - 1)) {
            throw new IllegalArgumentException("lists " + lists + " lie outside the steps above the last of " + steps);
        }
        var b = CodeBlock.builder();
        var read = new TypedWalk(steps, lists, b).level(0, levelLocal(steps, 0), type);
        return b.addStatement("return $L", read).build();
    }

    /** The statements {@link #readThroughLists} renders, one level at a time. */
    private record TypedWalk(List<String> steps, Set<Integer> lists, CodeBlock.Builder b) {

        /**
         * The value read from {@code value}, the local holding step {@code at}'s value, as
         * {@code type}: the local it is read into, after the statements reading it.
         */
        String level(int at, String value, TypeName type) {
            if (!lists.contains(at)) {
                return field(at, value, type);
            }
            if (!(type instanceof ParameterizedTypeName list && LIST.equals(list.rawType()))) {
                throw new IllegalArgumentException(steps.get(at) + " is a list, which " + type + " does not gather");
            }
            var out = value + "Out";
            var element = value + "Element";
            b.addStatement("$T $L = null", type, out)
                .beginControlFlow("if ($L != null)", value)
                .addStatement("$L = new $T<>($L.size())", out, ARRAY_LIST, value)
                .beginControlFlow("for ($T $L : $L)", INPUT_OBJECT, element, value);
            var each = field(at, element, list.typeArguments().getFirst());
            b.addStatement("$L.add($L)", out, each).endControlFlow().endControlFlow();
            return out;
        }

        /**
         * The value read from {@code map}, the local holding the input object at step {@code at}, as
         * {@code type}: its field on the next step, read into a local of its own.
         */
        private String field(int at, String map, TypeName type) {
            int next = at + 1;
            var last = next == steps.size() - 1;
            var arrives = last ? type : arrivesAs(lists, next);
            var local = levelLocal(steps, next);
            b.addStatement(declare(arrives, local, CodeBlock.of("$L == null ? null : $L", map,
                typed(arrives, CodeBlock.of("$L.get($S)", map, steps.get(next))))));
            return last ? local : level(next, local, type);
        }
    }

    /** {@code value}, an {@code Object}, as {@code type}: cast, unless the type is {@code Object} itself. */
    static CodeBlock typed(TypeName type, CodeBlock value) {
        return ClassName.OBJECT.equals(type) ? value : CodeBlock.of("($T) $L", type, value);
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
