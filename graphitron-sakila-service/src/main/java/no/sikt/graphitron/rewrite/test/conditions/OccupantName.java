package no.sikt.graphitron.rewrite.test.conditions;

/**
 * A record a {@code @condition} on the {@code AddressOccupant} union takes a list of, one per
 * {@code OccupantName} element; its {@code firstName} receives the {@code OccupantFirstName} value as
 * the database string its {@code @field(name:)} maps it to. See
 * {@link MultiTableConditionFixtures#occupantsNamedAny}.
 */
public record OccupantName(String firstName) {}
