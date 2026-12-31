package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.Result;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A list of titles, or of films, taken at a parameter or a member declared in each container a list
 * may be gathered in: a {@code List}, a {@code Collection}, a {@code Set} and an array take it, and an
 * {@code Iterable}, an {@code Optional<List>} and a jOOQ {@code Result}, which graphitron builds none
 * of, are refused as {@code PARAMETER_MISMATCH}. Never called.
 */
public final class ParameterContainerService {

    private ParameterContainerService() {}

    /** An input whose titles fill an {@code Iterable} member, which is refused. */
    public record TitlesIterable(Iterable<String> titles) {}

    /** An input whose titles fill a {@code List} member, which takes them. */
    public record TitlesList(List<String> titles) {}

    public static String ofIterable(Iterable<String> titles) {
        return String.valueOf(titles);
    }

    public static String ofOptionalList(Optional<List<String>> titles) {
        return String.valueOf(titles);
    }

    public static String ofResult(Result<FilmRecord> films) {
        return String.valueOf(films);
    }

    public static String ofList(List<String> titles) {
        return String.valueOf(titles);
    }

    public static String ofCollection(Collection<String> titles) {
        return String.valueOf(titles);
    }

    public static String ofSet(Set<String> titles) {
        return String.valueOf(titles);
    }

    public static String ofArray(String[] titles) {
        return String.join(",", titles);
    }

    public static String ofFilmList(List<FilmRecord> films) {
        return String.valueOf(films);
    }

    public static String withIterable(TitlesIterable in) {
        return String.valueOf(in);
    }

    public static String withList(TitlesList in) {
        return String.valueOf(in);
    }
}
