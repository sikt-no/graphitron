package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;

/**
 * The library's holder under the corpus's name, with the film member the corpus's lacks, so a
 * graph reading the corpus and the library meets a key member only on the entry it does not
 * resolve the name to.
 */
public record FilmKeyHolder(FilmRecord film) {}
