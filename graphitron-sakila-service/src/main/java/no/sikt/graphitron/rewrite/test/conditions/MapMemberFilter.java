package no.sikt.graphitron.rewrite.test.conditions;

import java.util.Map;

/**
 * A record whose {@code inner} member takes a nested input object as the delivered map, which
 * graphitron refuses; see {@link InputAsMapConditionFixtures#byMapMember}.
 */
public record MapMemberFilter(String title, Map<String, Object> inner) {}
