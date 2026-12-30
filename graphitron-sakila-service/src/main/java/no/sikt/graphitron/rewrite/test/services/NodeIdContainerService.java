package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A list of film ids decoded into film records, one per id, at a parameter gathering them in each
 * container a list of ids is taken into: a {@code List}, a {@code Collection}, a {@code Set} and an
 * array. Each answers the records it was handed, in the order it holds them, which the field reads
 * back by key. The {@code Iterable} and the {@code Map} are containers no list of ids is taken into.
 * The same lists fill a {@code Set} and an array member of an input built into a record of this
 * class's.
 */
public final class NodeIdContainerService {

    private NodeIdContainerService() {}

    /** An input whose film ids fill a set of film records. */
    public record FilmSet(Set<FilmRecord> films) {}

    /** An input whose film ids fill an array of film records. */
    public record FilmArray(FilmRecord[] films) {}

    public static String filmIdsOfSet(FilmSet in) {
        return ids(in.films().stream().toList());
    }

    public static String filmIdsOfArray(FilmArray in) {
        return ids(Arrays.asList(in.films()));
    }

    private static String ids(List<FilmRecord> films) {
        return String.join(",", films.stream().map(f -> String.valueOf(f.getFilmId())).toList());
    }

    public static List<FilmRecord> filmsOfList(List<FilmRecord> films) {
        return films;
    }

    public static List<FilmRecord> filmsOfSet(Set<FilmRecord> films) {
        return List.copyOf(films);
    }

    public static List<FilmRecord> filmsOfArray(FilmRecord[] films) {
        return Arrays.asList(films);
    }

    public static List<FilmRecord> filmsOfCollection(Collection<FilmRecord> films) {
        return List.copyOf(films);
    }

    public static List<FilmRecord> filmsOfIterable(Iterable<FilmRecord> films) {
        var out = new java.util.ArrayList<FilmRecord>();
        films.forEach(out::add);
        return out;
    }

    public static List<FilmRecord> filmsOfMap(Map<FilmRecord, String> films) {
        return List.copyOf(films.keySet());
    }
}
