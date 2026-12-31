package no.sikt.graphitron.rewrite.test.extensions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Field;

/**
 * {@link #rawTitle} has a lifter's shape but returns a raw {@code Field}, which states no value class;
 * {@link #typedTitle} is the near miss. Never called.
 */
public final class RawLifters {

    private RawLifters() {}

    @SuppressWarnings("rawtypes")
    public static Field rawTitle(Film film) {
        return film.TITLE;
    }

    public static Field<String> typedTitle(Film film) {
        return film.TITLE;
    }
}
