package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.List;
import java.util.function.Function;

/**
 * How a client's value bound to a parameter or a member is turned into what that parameter or member
 * takes, the one place every call, fill, build and routine argument writes it. The store states two
 * facts per binding, {@code graphitron_occurrence_binding_extraction}: what each value is turned into,
 * the {@link Element}, and the {@link Container} the values are gathered in. Each caller's own query
 * reads them, so nothing here reads the store or decides anything from the Java type beyond spelling it.
 *
 * <p>What is written is straight-line code for the one binding, typed throughout: the value is read
 * into a local of the type it arrives as, a {@code List} for a list, and converted from there.
 *
 * <pre>{@code
 * List<String> titlesIn = env.getArgument("titles");
 * Set<String> titles = titlesIn == null ? null : new LinkedHashSet<>(titlesIn);
 * List<String> ratingsIn = env.getArgument("ratings");
 * MpaaRating[] ratings = ratingsIn == null ? null
 *     : ratingsIn.stream().map(ratingsName -> ratingsName == null ? null : MpaaRating.valueOf(ratingsName)).toArray(MpaaRating[]::new);
 * }</pre>
 *
 * <p>An absent value is {@code null}, and so is an absent element, in the list's order.
 */
final class ArgumentConversion {

    private ArgumentConversion() {}

    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName STRING = ClassName.get("java.lang", "String");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName COLLECTORS = ClassName.get("java.util.stream", "Collectors");
    /** What an input object arrives as. */
    private static final TypeName INPUT_OBJECT = ParameterizedTypeName.get(MAP, STRING, ClassName.get(Object.class));

    /** The container the values are gathered in, as the store states it. */
    enum Container {
        /** One value. */
        SINGLE,
        /** A list, or a collection a list is: taken as it arrives. */
        LIST,
        /** A set, the list copied into it in its order. */
        SET,
        /** An array, the list copied into it in its order. */
        ARRAY
    }

    /** What each value is turned into, as the store states it, with what the caller made to do it. */
    sealed interface Element {
        /** The value as it arrives. */
        record AsSent() implements Element {}

        /** An enum value, which arrives as its name, as the constant of that name. */
        record EnumValueOf() implements Element {}

        /** An input object made into its class by {@code helper}, taking its map. */
        record Built(String helper) implements Element {}

        /**
         * A node id decoded by {@code helper}, which takes the value as it arrives, whatever its
         * container, and answers what the parameter takes.
         */
        record NodeIdRecord(String helper) implements Element {}

        /** One component of a generated scalar the caller decoded once per call, {@code value}. */
        record ScalarComponent(CodeBlock value) implements Element {}
    }

    /**
     * How the caller reads the value off the request: a statement declaring {@code local} of
     * {@code type}, the type the value arrives as.
     */
    @FunctionalInterface
    interface Read {
        CodeBlock declare(TypeName type, String local);
    }

    /**
     * The statements declaring {@code local} of {@code declared}, the parameter's or member's type,
     * from the value {@code read} reads, turned into it as {@code element} and {@code container} say.
     *
     * @param bug the generator bug to throw, given what is wrong
     */
    static List<CodeBlock> declare(Element element, Container container, TypeName declared, String local,
                                   Read read, Function<String, IllegalStateException> bug) {
        return switch (element) {
            case Element.NodeIdRecord(var helper) -> List.of(
                read.declare(ClassName.get(Object.class), local + "In"),
                CodeBlock.of("$T $L = $L($LIn)", declared, local, helper, local));
            case Element.ScalarComponent(var value) -> List.of(CodeBlock.of("$T $L = $L", declared, local, value));
            case Element.AsSent() when container == Container.SINGLE -> List.of(read.declare(declared.box(), local));
            case Element.AsSent() when container == Container.LIST -> List.of(read.declare(declared, local));
            case Element.AsSent() -> copied(container, declared, local, read, bug);
            case Element.EnumValueOf() when container == Container.SINGLE -> List.of(
                read.declare(STRING, local + "In"),
                CodeBlock.of("$T $L = $LIn == null ? null : $T.valueOf($LIn)", declared, local, local, declared, local));
            case Element.EnumValueOf() -> gathered(container, declared, local, read, STRING,
                bug, name -> CodeBlock.of("$T.valueOf($L)", element(container, declared, bug), name));
            case Element.Built(var helper) when container == Container.SINGLE -> List.of(
                read.declare(INPUT_OBJECT, local + "In"),
                CodeBlock.of("$T $L = $LIn == null ? null : $L($LIn)", declared, local, local, helper, local));
            case Element.Built(var helper) when container == Container.LIST -> gathered(container, declared, local,
                read, INPUT_OBJECT, bug, map -> CodeBlock.of("$L($L)", helper, map));
            case Element.Built(var helper) -> {
                // Made into a list first, which a validating call walks, then copied.
                var made = element(container, declared, bug);
                var elements = elements(local);
                var out = new java.util.ArrayList<>(gathered(Container.LIST, ParameterizedTypeName.get(LIST, made),
                    elements, read, INPUT_OBJECT, bug, map -> CodeBlock.of("$L($L)", helper, map)));
                out.add(container == Container.SET
                    ? CodeBlock.of("$T $L = $L == null ? null : new $T<>($L)", declared, local, elements, LINKED_HASH_SET, elements)
                    : CodeBlock.of("$T $L = $L == null ? null : $L", declared, local, elements, toArray(made, elements, bug)));
                yield out;
            }
        };
    }

    /** A list read as it arrives and copied into the set or array {@code declared} is, each element as it is. */
    private static List<CodeBlock> copied(Container container, TypeName declared, String local, Read read,
                                          Function<String, IllegalStateException> bug) {
        var element = element(container, declared, bug);
        var in = local + "In";
        var list = ParameterizedTypeName.get(LIST, element.box());
        return switch (container) {
            case SET -> List.of(read.declare(list, in),
                CodeBlock.of("$T $L = $L == null ? null : new $T<>($L)", declared, local, in, LINKED_HASH_SET, in));
            case ARRAY -> List.of(read.declare(list, in), CodeBlock.of("$T $L = $L == null ? null : $L",
                declared, local, in, toArray(element, in, bug)));
            default -> throw bug.apply("is gathered in " + container + ", which takes the list as it arrives");
        };
    }

    /**
     * A list read as {@code arrives} elements and each turned by {@code each} into the element
     * {@code declared} gathers, into the list, set or array it is, an absent element staying absent.
     */
    private static List<CodeBlock> gathered(Container container, TypeName declared, String local, Read read,
                                            TypeName arrives, Function<String, IllegalStateException> bug,
                                            Function<String, CodeBlock> each) {
        var element = element(container, declared, bug);
        var in = local + "In";
        var name = local + "Element";
        var mapped = CodeBlock.of("$L.stream().map($L -> $L == null ? null : $L)", in, name, name, each.apply(name));
        var collected = switch (container) {
            case LIST -> CodeBlock.of("$L.toList()", mapped);
            case SET -> CodeBlock.of("$L.collect($T.toCollection($T::new))", mapped, COLLECTORS, LINKED_HASH_SET);
            case ARRAY -> CodeBlock.of("$L.toArray($T[]::new)", mapped, element);
            case SINGLE -> throw bug.apply("gathers one value, which is no list");
        };
        return List.of(read.declare(ParameterizedTypeName.get(LIST, arrives), in),
            CodeBlock.of("$T $L = $L == null ? null : $L", declared, local, in, collected));
    }

    /** A list's elements copied into an array of {@code element}, a primitive one unboxed. */
    static CodeBlock toArray(TypeName element, String in, Function<String, IllegalStateException> bug) {
        if (!element.isPrimitive()) {
            // No array of a parameterized type can be made, so one of its raw type is, unchecked.
            return CodeBlock.of("$L.toArray(new $T[0])", in,
                element instanceof ParameterizedTypeName parameterized ? parameterized.rawType() : element);
        }
        if (TypeName.INT.equals(element)) return CodeBlock.of("$L.stream().mapToInt($T::intValue).toArray()", in, Integer.class);
        if (TypeName.LONG.equals(element)) return CodeBlock.of("$L.stream().mapToLong($T::longValue).toArray()", in, Long.class);
        if (TypeName.DOUBLE.equals(element)) return CodeBlock.of("$L.stream().mapToDouble($T::doubleValue).toArray()", in, Double.class);
        throw bug.apply("takes an array of " + element + ", which no list is copied into");
    }

    /** The element {@code declared} gathers in {@code container}: a collection's type argument, an array's component. */
    private static TypeName element(Container container, TypeName declared, Function<String, IllegalStateException> bug) {
        if (container == Container.ARRAY && declared instanceof ArrayTypeName array) {
            return array.componentType();
        }
        if (container != Container.ARRAY && declared instanceof ParameterizedTypeName collection
                && collection.typeArguments().size() == 1) {
            return collection.typeArguments().getFirst();
        }
        throw bug.apply("is gathered in " + container + ", and its type " + declared + " names no element");
    }

    /**
     * The local holding the list of objects an input object list is made into, where the container
     * {@link #declare} gathers them in is a set or an array: what a validating call walks.
     */
    static String elements(String local) {
        return local + "Elements";
    }

    /** The container the store spells {@code stored}, or a generator bug where it states none. */
    static Container container(String stored, Function<String, IllegalStateException> bug) {
        if (stored == null) {
            throw bug.apply("has no container the store states");
        }
        return Container.valueOf(stored);
    }
}
