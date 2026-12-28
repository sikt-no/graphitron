package no.sikt.graphitron.rewrite.test.conditions;

import java.util.Set;

/** A record bean whose member is a set of titles, filled from an input field of a list of strings. */
public record TitlesFilter(Set<String> titles) {}
