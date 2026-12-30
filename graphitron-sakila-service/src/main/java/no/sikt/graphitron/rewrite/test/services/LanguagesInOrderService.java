package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.LanguageRecord;
import org.jooq.DSLContext;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.LANGUAGE;

/**
 * Child services under a film answering a list in the order of the films they are handed, each film's
 * answer the element at its own position: one record, or a list of records.
 */
public final class LanguagesInOrderService {

    private LanguagesInOrderService() {}

    /** The language each film was made in, {@code null} at the position of one that names none. */
    public static List<LanguageRecord> original(List<FilmRecord> films, DSLContext dsl) {
        var stored = stored(films, dsl);
        var languages = dsl.selectFrom(LANGUAGE).fetchMap(LANGUAGE.LANGUAGE_ID);
        return films.stream()
            .map(film -> languages.get(stored.get(film.getFilmId()).getOriginalLanguageId()))
            .toList();
    }

    /** The language each film is in, followed by the one it was made in where it names one. */
    public static List<List<LanguageRecord>> all(List<FilmRecord> films, DSLContext dsl) {
        var stored = stored(films, dsl);
        var languages = dsl.selectFrom(LANGUAGE).fetchMap(LANGUAGE.LANGUAGE_ID);
        return films.stream().map(film -> stored.get(film.getFilmId()))
            .map(film -> Stream.of(film.getLanguageId(), film.getOriginalLanguageId())
                .filter(languages::containsKey).map(languages::get).toList())
            .toList();
    }

    private static Map<Integer, FilmRecord> stored(List<FilmRecord> films, DSLContext dsl) {
        return dsl.selectFrom(FILM)
            .where(FILM.FILM_ID.in(films.stream().map(FilmRecord::getFilmId).toList()))
            .fetchMap(FILM.FILM_ID);
    }
}
