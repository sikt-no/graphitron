package no.sikt.graphitron.rewrite.test.conditions;

import java.math.BigDecimal;

/**
 * A record an input field's {@code @condition} takes for the {@code RentalRateRange} input object,
 * built from it at each consuming field; see {@link InputFieldConditionFixtures#rentalRateBand}.
 */
public record RentalRateBand(BigDecimal fra, BigDecimal til) {}
