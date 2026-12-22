package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;

/**
 * A plain Java record holding one film record, read through its {@code film()} accessor: the carrier
 * {@link EnumLiteralService#shelves} hands back.
 */
public record FilmRatingShelf(FilmRecord film) {}
