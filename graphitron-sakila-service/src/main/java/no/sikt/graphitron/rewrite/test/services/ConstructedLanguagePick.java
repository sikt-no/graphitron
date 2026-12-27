package no.sikt.graphitron.rewrite.test.services;

import org.jooq.Record1;

/**
 * A record an input object is built into, taking ids of a node a {@code @construct} builds, whose key is
 * one Integer slot: {@code language} takes the whole key as a tuple, the shape such an id lands in a
 * member as; {@code languageId} holds one value, which no whole key fits.
 */
public record ConstructedLanguagePick(Record1<Integer> language, Integer languageId) {}
