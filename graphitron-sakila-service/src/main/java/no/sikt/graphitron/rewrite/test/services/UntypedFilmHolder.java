package no.sikt.graphitron.rewrite.test.services;

import org.jooq.DSLContext;
import org.jooq.Record;

/** An object holding a film as a jOOQ record of no table. */
public record UntypedFilmHolder(Record row) {

    /** The holder of {@link UntypedFilmService#byId}'s film. */
    public static UntypedFilmHolder byId(Integer filmId, DSLContext dsl) {
        return new UntypedFilmHolder(UntypedFilmService.byId(filmId, dsl));
    }
}
