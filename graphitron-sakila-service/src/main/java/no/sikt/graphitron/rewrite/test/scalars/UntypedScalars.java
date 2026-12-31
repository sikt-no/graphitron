package no.sikt.graphitron.rewrite.test.scalars;

import graphql.schema.Coercing;
import graphql.schema.GraphQLScalarType;

import java.util.List;

/**
 * Constants a {@code @scalarType(scalar:)} reference can name and bind to no Java type: each is a
 * public static {@code GraphQLScalarType}, and none says what class its values arrive as. Beside them
 * stand the generics and arrays that do say: {@link #TAGS}, {@link #TAG_LIST} and {@link #TAG_LISTS}.
 */
public final class UntypedScalars {

    private UntypedScalars() {}

    /** A constant holding nothing. */
    public static final GraphQLScalarType NOTHING = null;

    /** A coercing declared with no type arguments. */
    public static final GraphQLScalarType RAW = scalar("Raw", new RawCoercing());

    /** A coercing that takes in anything. */
    public static final GraphQLScalarType ANYTHING = scalar("Anything", new AnythingCoercing());

    /** A coercing of a list whose elements are of no stated class. */
    public static final GraphQLScalarType WILDCARD_LIST = scalar("WildcardList", new WildcardListCoercing());

    /** A coercing of an array whose elements are of no stated class. */
    public static final GraphQLScalarType OBJECT_ARRAY = scalar("ObjectArray", new ObjectArrayCoercing());

    /** An array of one class, which is one Java type. */
    public static final GraphQLScalarType TAGS = scalar("Tags", new TagsCoercing());

    /** A list of one class, which is one Java type. */
    public static final GraphQLScalarType TAG_LIST = scalar("TagList", new TagListCoercing());

    /** An array of such lists. */
    public static final GraphQLScalarType TAG_LISTS = scalar("TagLists", new TagListsCoercing());

    private static GraphQLScalarType scalar(String name, Coercing<?, ?> coercing) {
        return GraphQLScalarType.newScalar().name(name).coercing(coercing).build();
    }

    @SuppressWarnings("rawtypes")
    private static final class RawCoercing implements Coercing {}

    private static final class AnythingCoercing implements Coercing<Object, Object> {}

    private static final class WildcardListCoercing implements Coercing<List<?>, List<?>> {}

    private static final class ObjectArrayCoercing implements Coercing<Object[], Object[]> {}

    private static final class TagsCoercing implements Coercing<String[], String[]> {}

    private static final class TagListCoercing implements Coercing<List<String>, List<String>> {}

    private static final class TagListsCoercing implements Coercing<List<String>[], List<String>[]> {}
}
