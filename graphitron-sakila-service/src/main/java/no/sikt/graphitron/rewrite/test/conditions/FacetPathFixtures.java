package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmList;
import org.jooq.Condition;

/**
 * Condition methods the fact document {@code defects/facet-reference-without-primary-key} names: a
 * step from film_list, which has no primary key and no foreign key, on to film, so a {@code @reference}
 * facet can be written over a table it cannot count distinct rows of.
 *
 * <p>Parameter 0 is the table the step departs and parameter 1 the one it arrives at. The body is not
 * the point.
 */
public final class FacetPathFixtures {

    private FacetPathFixtures() {}

    /** A listing's film, by title. */
    public static Condition listedFilm(FilmList listing, Film film) {
        return listing.TITLE.eq(film.TITLE);
    }
}
