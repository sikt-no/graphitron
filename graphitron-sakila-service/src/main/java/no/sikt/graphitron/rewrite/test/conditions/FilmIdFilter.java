package no.sikt.graphitron.rewrite.test.conditions;

/**
 * A record a field's {@code @condition} takes for a filter input whose one field is {@code filmId};
 * see {@link InputFieldConditionFixtures#outerOverrideMethod}.
 */
public record FilmIdFilter(String filmId) {}
