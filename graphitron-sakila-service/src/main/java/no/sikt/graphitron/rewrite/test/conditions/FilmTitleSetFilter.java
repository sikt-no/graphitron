package no.sikt.graphitron.rewrite.test.conditions;

import java.util.Set;

/** A bean whose member takes a list of titles as a {@code Set}. */
public record FilmTitleSetFilter(Set<String> titles) {}
