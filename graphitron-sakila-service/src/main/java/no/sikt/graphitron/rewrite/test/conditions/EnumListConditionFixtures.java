package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.List;

/**
 * Condition methods taking a list or an array of a Java enum, directly and as a bean member. Each
 * element is read as the enum, so an element of any other type fails the call.
 */
public final class EnumListConditionFixtures {

    private EnumListConditionFixtures() {}

    /** Films rated any of the given ratings. */
    public static Condition ratedIn(Table<?> table, List<MpaaRating> ratings) {
        if (ratings == null) {
            return DSL.noCondition();
        }
        var constants = new ArrayList<MpaaRating>();
        for (MpaaRating rating : ratings) {
            rating.getLiteral();
            constants.add(rating);
        }
        return table.field(Film.FILM.RATING).in(constants);
    }

    /** Films rated any of the given ratings, taken as an array. */
    public static Condition ratedInArray(Table<?> table, MpaaRating[] ratings) {
        return ratings == null ? DSL.noCondition() : ratedIn(table, List.of(ratings));
    }

    /** Films rated any of the filter's ratings. */
    public static Condition ratedInBean(Table<?> table, RatingsFilter filter) {
        return filter == null ? DSL.noCondition() : ratedIn(table, filter.ratings());
    }
}
