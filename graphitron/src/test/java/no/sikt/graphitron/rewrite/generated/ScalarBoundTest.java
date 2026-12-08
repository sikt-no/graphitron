package no.sikt.graphitron.rewrite.generated;

import graphql.GraphQLContext;
import graphql.schema.CoercingParseValueException;
import graphql.schema.GraphQLScalarType;
import no.sikt.graphitron.generated.facts.scalar_type_binding.schema.GraphitronSchema;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The number bound the generated schema puts on a scalar's coercing, over the fact scenario
 * {@code scalar-type-binding.graphqls}, for both ways a scalar is registered: {@code BigDecimal}, a
 * copy of the graphql-java constant of that name, and {@code Money}, a scalar of its own name
 * carrying that constant's coercing. Each refuses a number past the bound and still takes an
 * ordinary one. What a refusal looks like to a client, and how promptly it comes, is the sakila
 * example's {@code ScalarNumberBoundExecutionTest}.
 */
@UnitTier
class ScalarBoundTest {

    @ParameterizedTest
    @ValueSource(strings = {"BigDecimal", "Money"})
    void aNumberPastTheBoundIsRefusedAndAnOrdinaryOneTaken(String scalarName) {
        var scalar = (GraphQLScalarType) GraphitronSchema.build(builder -> {}).getType(scalarName);
        var coercing = scalar.getCoercing();
        assertThatThrownBy(() -> coercing.parseValue("1e999999999", GraphQLContext.getDefault(), Locale.ROOT))
            .as(scalarName + " handed an exponent far past the bound")
            .isInstanceOf(CoercingParseValueException.class);
        assertThat(coercing.parseValue("2.99", GraphQLContext.getDefault(), Locale.ROOT))
            .as(scalarName + " handed an ordinary number")
            .isEqualTo(new BigDecimal("2.99"));
    }
}
