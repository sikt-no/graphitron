package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Condition methods taking a set: of strings, of a Java enum, and of beans built from input objects.
 * Each refuses anything but a {@link LinkedHashSet}, which is what a list argument is copied into, so
 * a list cast to a set fails the call.
 */
public final class SetConditionFixtures {

    private SetConditionFixtures() {}

    /** Films titled any of the given titles. */
    public static Condition titledIn(Table<?> table, Set<String> titles) {
        if (titles == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.TITLE).in(copied(titles));
    }

    /** Films rated any of the given ratings. */
    public static Condition ratedIn(Table<?> table, Set<MpaaRating> ratings) {
        if (ratings == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.RATING).in(copied(ratings));
    }

    /** Films titled any title of any of the filters. */
    public static Condition titledInAny(Table<?> table, Set<TitlesFilter> filters) {
        if (filters == null) {
            return DSL.noCondition();
        }
        var titles = new LinkedHashSet<String>();
        for (TitlesFilter filter : copied(filters)) {
            titles.addAll(copied(filter.titles()));
        }
        return table.field(Film.FILM.TITLE).in(titles);
    }

    /** Films titled any title of the filter's set. */
    public static Condition titledInBean(Table<?> table, TitlesFilter filter) {
        return filter == null ? DSL.noCondition() : titledIn(table, filter.titles());
    }

    private static <T> Set<T> copied(Set<T> set) {
        if (!(set instanceof LinkedHashSet<T>)) {
            throw new IllegalArgumentException("expected a LinkedHashSet, got " + set.getClass().getName());
        }
        return set;
    }
}
