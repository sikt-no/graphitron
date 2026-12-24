package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.conditions.RatingsFilter;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;

import java.util.ArrayList;
import java.util.List;

/**
 * Services taking a list or an array of a Java enum, directly and as a bean member. Each answers
 * the received elements as {@code <runtime class>:<literal>}, reading the literal off the enum, so an
 * element of any other type fails the call.
 */
public final class EnumListParameterService {

    private EnumListParameterService() {}

    /** The ratings of a list parameter. */
    public static String ratingsList(List<MpaaRating> ratings) {
        var out = new ArrayList<String>();
        for (Object element : ratings) {
            out.add(element.getClass().getSimpleName() + ":" + ((MpaaRating) element).getLiteral());
        }
        return String.join(",", out);
    }

    /** The ratings of an array parameter. */
    public static String ratingsArray(MpaaRating[] ratings) {
        var out = new ArrayList<String>();
        out.add(ratings.getClass().getSimpleName());
        for (MpaaRating rating : ratings) {
            out.add(rating.getClass().getSimpleName() + ":" + rating.getLiteral());
        }
        return String.join(",", out);
    }

    /** The ratings of a bean member. */
    public static String ratingsBean(RatingsFilter filter) {
        return filter == null ? null : ratingsList(filter.ratings());
    }
}
