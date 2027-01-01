package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Record2;

import java.util.List;

/** Answers a film as a jOOQ record of a query's columns, a record of no table, which is read by name. */
public final class UntypedFilmService {

    private UntypedFilmService() {}

    /** The film's id, title and text rating, declared as a record and nothing more. */
    public static Record byId(Integer filmId, DSLContext dsl) {
        return dsl.select(Tables.FILM.FILM_ID, Tables.FILM.TITLE, Tables.FILM.TEXT_RATING)
            .from(Tables.FILM).where(Tables.FILM.FILM_ID.eq(filmId)).fetchOne();
    }

    /** The films of {@code filmIds} by their ids, each as {@link #byId} answers it. */
    public static List<Record> byIds(List<Integer> filmIds, DSLContext dsl) {
        return List.copyOf(dsl.select(Tables.FILM.FILM_ID, Tables.FILM.TITLE, Tables.FILM.TEXT_RATING)
            .from(Tables.FILM).where(Tables.FILM.FILM_ID.in(filmIds)).orderBy(Tables.FILM.FILM_ID).fetch());
    }

    /** The film's id and title, declared with the two columns' types. */
    public static Record2<Integer, String> idAndTitle(Integer filmId, DSLContext dsl) {
        return dsl.select(Tables.FILM.FILM_ID, Tables.FILM.TITLE)
            .from(Tables.FILM).where(Tables.FILM.FILM_ID.eq(filmId)).fetchOne();
    }
}
