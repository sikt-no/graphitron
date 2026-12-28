package no.sikt.graphitron.rewrite.test.extensions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Field;

/**
 * Lifters an {@code @externalField} cannot call though their shape is a lifter's: {@link #instanceTitle}
 * is an instance method, and {@code hiddenTitle} is not public. Never called.
 */
public final class UnfitLifters {

    public UnfitLifters() {}

    public Field<String> instanceTitle(Film film) {
        return film.TITLE;
    }

    static Field<String> hiddenTitle(Film film) {
        return film.TITLE;
    }
}
