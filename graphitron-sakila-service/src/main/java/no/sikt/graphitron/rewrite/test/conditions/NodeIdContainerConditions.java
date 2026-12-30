package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.Condition;
import org.jooq.impl.DSL;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Narrows films to the ones a list of film ids names, each id decoded into a film record, at a
 * parameter gathering them in a {@code List}, a {@code Set} or an array. Absent filters nothing.
 */
public final class NodeIdContainerConditions {

    private NodeIdContainerConditions() {}

    public static Condition filmsInList(Film film, List<FilmRecord> films) {
        return films == null ? DSL.noCondition() : among(film, films);
    }

    public static Condition filmsInSet(Film film, Set<FilmRecord> films) {
        return films == null ? DSL.noCondition() : among(film, films);
    }

    public static Condition filmsInArray(Film film, FilmRecord[] films) {
        return films == null ? DSL.noCondition() : among(film, Arrays.asList(films));
    }

    private static Condition among(Film film, Collection<FilmRecord> films) {
        return film.FILM_ID.in(films.stream().map(FilmRecord::getFilmId).toList());
    }
}
