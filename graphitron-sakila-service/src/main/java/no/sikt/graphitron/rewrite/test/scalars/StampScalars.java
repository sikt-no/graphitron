package no.sikt.graphitron.rewrite.test.scalars;

import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.GraphQLScalarType;
import no.sikt.graphitron.rewrite.test.services.Stamp;

import java.time.temporal.Temporal;
import java.util.Locale;

/** Scalars of a class others extend, a consumer's and the platform's, which a value of any of them fits. */
public final class StampScalars {

    private StampScalars() {}

    /** Any {@link Stamp}, answered as its text. */
    public static final GraphQLScalarType STAMP =
        GraphQLScalarType.newScalar().name("Stamp").coercing(new StampCoercing()).build();

    /** Any {@link Temporal}, answered as its text. */
    public static final GraphQLScalarType MOMENT =
        GraphQLScalarType.newScalar().name("Moment").coercing(new MomentCoercing()).build();

    private static final class StampCoercing implements Coercing<Stamp, String> {
        @Override
        public String serialize(Object value, GraphQLContext context, Locale locale) {
            return value.toString();
        }

        @Override
        public Stamp parseValue(Object input, GraphQLContext context, Locale locale) {
            return new Stamp(input.toString());
        }

        @Override
        public Stamp parseLiteral(Value<?> input, CoercedVariables variables, GraphQLContext context, Locale locale) {
            return new Stamp(((StringValue) input).getValue());
        }
    }

    private static final class MomentCoercing implements Coercing<Temporal, String> {
        @Override
        public String serialize(Object value, GraphQLContext context, Locale locale) {
            return value.toString();
        }
    }
}
