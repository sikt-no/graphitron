package no.sikt.graphitron.rewrite.test.conditions;

import java.util.List;

/**
 * A record a {@code @condition} on the {@code AddressOccupant} union takes for the
 * {@code OccupantNames} input object; see {@link MultiTableConditionFixtures#occupantsNamedIn}.
 */
public record OccupantNames(List<String> firstNames) {}
