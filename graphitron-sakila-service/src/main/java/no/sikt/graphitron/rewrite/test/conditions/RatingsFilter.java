package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;

import java.util.List;

/** A record bean whose member is a list of a Java enum, filled from an input field of enum values. */
public record RatingsFilter(List<MpaaRating> ratings) {}
