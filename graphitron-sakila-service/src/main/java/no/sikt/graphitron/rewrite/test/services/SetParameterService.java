package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.conditions.TitlesFilter;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;

import java.util.ArrayList;
import java.util.Set;

/**
 * Services taking a set: of strings, of a Java enum, and of beans built from input objects, directly
 * and as a bean member. Each answers the set's class and its elements in order, so a list cast to a
 * set fails the call and the order the client sent is visible.
 */
public final class SetParameterService {

    private SetParameterService() {}

    /** The titles of a set parameter. */
    public static String titlesSet(Set<String> titles) {
        return titles.getClass().getSimpleName() + ":" + String.join(",", titles);
    }

    /** The ratings of a set parameter, each read as the enum. */
    public static String ratingsSet(Set<MpaaRating> ratings) {
        var out = new ArrayList<String>();
        for (MpaaRating rating : ratings) {
            out.add(rating.getLiteral());
        }
        return ratings.getClass().getSimpleName() + ":" + String.join(",", out);
    }

    /** The titles of each bean of a set parameter. */
    public static String filtersSet(Set<TitlesFilter> filters) {
        var out = new ArrayList<String>();
        for (TitlesFilter filter : filters) {
            out.add(titlesSet(filter.titles()));
        }
        return filters.getClass().getSimpleName() + ":" + String.join(";", out);
    }

    /** The titles of a bean's set member. */
    public static String titlesBean(TitlesFilter filter) {
        return filter == null ? null : titlesSet(filter.titles());
    }
}
