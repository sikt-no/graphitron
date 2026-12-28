package no.sikt.graphitron.rewrite.test.scalars;

import graphql.schema.GraphQLScalarType;

/**
 * Fields a {@code @scalarType(scalar:)} reference can name and still not bind: each falls short of a
 * public static field declared as {@code GraphQLScalarType}, which is what the reference must name.
 */
public final class MisdeclaredScalars {

    private MisdeclaredScalars() {}

    /** A scalar no reference outside the package may read. */
    static final GraphQLScalarType HIDDEN = Scalars.MONEY;

    /** A scalar of an instance rather than of the class. */
    public final GraphQLScalarType perInstance = Scalars.MONEY;

    /** A public static constant of another type. */
    public static final String NOT_A_SCALAR = "Money";
}
