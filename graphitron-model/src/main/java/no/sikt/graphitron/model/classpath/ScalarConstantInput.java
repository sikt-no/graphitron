package no.sikt.graphitron.model.classpath;

import graphql.schema.Coercing;
import graphql.schema.GraphQLScalarType;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;

/**
 * Reads the Java type a scalar constant accepts: the {@code I} of the {@link Coercing} the
 * constant's {@link GraphQLScalarType} holds, which is what graphql-java's argument-coercion path
 * hands a resolver for a value of that scalar.
 *
 * <p>Reflective rather than parsed, and that is forced by where the answer is written. The
 * constant's declared type is {@code GraphQLScalarType} whatever it coerces to, so a classfile
 * parse sees the same descriptor for every scalar on the classpath; which {@code Coercing}
 * implementation the constant holds is decided by the class initialiser, so the value has to be
 * read from a loaded class. This is why {@link ClassfileCensus}, which stays parse-only, records
 * that a constant exists and leaves what it coerces to here.
 *
 * <p>The one derivation of a scalar's Java type: the capture stores what {@link #of} answers, and the
 * generator's own scalar resolver asks {@link #input} of the constant it has loaded, so what the store
 * accepts is what the resolver can bind.
 */
public final class ScalarConstantInput {

    private ScalarConstantInput() {}

    /** Why a constant's scalar names no one Java type, as {@code code_scalar_constant.unresolved} holds it. */
    public enum Unresolved {
        /** The class does not load, its initialiser throws, or the field does not read as a scalar. */
        UNREADABLE,
        /** The constant holds nothing. */
        NULL_CONSTANT,
        /** The coercing is raw, or its input is {@code Object} or a type variable. */
        ERASED,
        /** The input holds a wildcard, a type variable or {@code Object} inside a generic or an array. */
        NOT_CONCRETE
    }

    /**
     * What the {@code I} of a coercing answers: {@code declared} as written, {@code null} where the
     * coercing names none, and {@code unresolved} the reason it is no one Java type, {@code null}
     * where it is one. A resolved bare class is boxed, a coerced value being handed as its wrapper.
     */
    public record Input(Type declared, Unresolved unresolved) {

        /** The class a value arrives as, its type arguments left out; {@code null} where unresolved. */
        public Class<?> erased() {
            return unresolved == null ? erase(declared) : null;
        }

        /** The declared type as Java source spells it, or {@code null} where the coercing names none. */
        public String declaredName() {
            return declared == null ? null : declared.getTypeName();
        }
    }

    /**
     * What a value of the named constant's scalar arrives as, or the reason the constant does not say.
     */
    public static Input of(String className, String fieldName, ClassLoader loader) {
        try {
            Class<?> owner = Class.forName(className, true,
                loader == null ? Thread.currentThread().getContextClassLoader() : loader);
            Field field = owner.getField(fieldName);
            if (!Modifier.isStatic(field.getModifiers())) return new Input(null, Unresolved.UNREADABLE);
            Object value = field.get(null);
            if (value == null) return new Input(null, Unresolved.NULL_CONSTANT);
            return value instanceof GraphQLScalarType scalar ? input(scalar.getCoercing())
                : new Input(null, Unresolved.UNREADABLE);
        } catch (Throwable t) {
            // A consumer's class initialiser is arbitrary code and a census pass is not the place
            // for it to end a build. The reason is stored, and a schema naming the constant is refused.
            return new Input(null, Unresolved.UNREADABLE);
        }
    }

    /**
     * What the coercing's {@code I} names. An array and a parameterized type are answers like a bare
     * class, as long as every class inside them is named.
     */
    public static Input input(Coercing<?, ?> coercing) {
        Type declared = declaredInput(coercing.getClass());
        if (declared == null || declared == Object.class || declared instanceof TypeVariable<?>) {
            return new Input(declared, Unresolved.ERASED);
        }
        if (!isConcrete(declared, false)) {
            return new Input(declared, Unresolved.NOT_CONCRETE);
        }
        return new Input(declared instanceof Class<?> c ? box(c) : declared, null);
    }

    /**
     * True when {@code t} names one concrete Java type: no wildcard and no type variable at any
     * depth, and no {@code Object} as a generic argument or array element ({@code nested}).
     */
    private static boolean isConcrete(Type t, boolean nested) {
        return switch (t) {
            case Class<?> c when c.isArray() -> isConcrete(c.getComponentType(), true);
            case Class<?> c -> !(nested && c == Object.class);
            case ParameterizedType pt -> {
                for (Type arg : pt.getActualTypeArguments()) {
                    if (!isConcrete(arg, true)) yield false;
                }
                yield true;
            }
            case GenericArrayType gat -> isConcrete(gat.getGenericComponentType(), true);
            default -> false;
        };
    }

    /** The class of a concrete type: {@code List} of {@code List<String>}, {@code List[]} of its array. */
    private static Class<?> erase(Type t) {
        return switch (t) {
            case Class<?> c -> c;
            case ParameterizedType pt -> erase(pt.getRawType());
            case GenericArrayType gat -> erase(gat.getGenericComponentType()).arrayType();
            default -> throw new IllegalArgumentException(t + " is no concrete type");
        };
    }

    /**
     * Walks the interface and supertype edges of a coercing implementation for the first
     * {@code Coercing<I, ?>} binding, so a subclass of an abstract typed coercing resolves through
     * its parent's declaration.
     */
    private static Type declaredInput(Class<?> start) {
        for (Class<?> cls = start; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            for (Type iface : cls.getGenericInterfaces()) {
                Type found = inputArgument(iface);
                if (found != null) return found;
            }
            Type fromSuper = inputArgument(cls.getGenericSuperclass());
            if (fromSuper != null) return fromSuper;
        }
        return null;
    }

    private static Type inputArgument(Type t) {
        return t instanceof ParameterizedType pt && pt.getRawType() == Coercing.class
            ? pt.getActualTypeArguments()[0] : null;
    }

    /** The wrapper for a primitive, which is what a coerced value is handed as. */
    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == boolean.class) return Boolean.class;
        if (c == byte.class) return Byte.class;
        if (c == short.class) return Short.class;
        if (c == char.class) return Character.class;
        return c;
    }
}
