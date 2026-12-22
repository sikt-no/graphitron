package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.DSLContext;

import java.util.List;

/**
 * Execution-tier fixture for text over a database enum column: film records a {@code @service} hands
 * back, directly and held by a plain Java record, whose {@code rating} a {@code String} or {@code ID}
 * field reads as the value the database stores rather than the generated constant's name.
 */
public final class EnumLiteralService {

    private EnumLiteralService() {}

    /** The films with the given ids, whole, in input order. */
    public static List<FilmRecord> films(List<Integer> ids, DSLContext dsl) {
        return FilmCarrierService.filmsByIds(ids, dsl);
    }

    /** One shelf per film with the given ids, in input order. */
    public static List<FilmRatingShelf> shelves(List<Integer> ids, DSLContext dsl) {
        return films(ids, dsl).stream().map(FilmRatingShelf::new).toList();
    }
}
