package no.sikt.graphitron.rewrite.test.services;

/** A lookup holding the lookup it retried, with no errors of its own. */
public record PlainRetry(String title, PlainRetry retry) {

    /** A lookup that succeeded on its second attempt, or throws where {@code id} is negative. */
    public static PlainRetry of(Integer id) {
        if (id != null && id < 0) {
            throw new FilmLookupRefusedException("lookup refused for film " + id);
        }
        return new PlainRetry("second attempt", new PlainRetry("first attempt", null));
    }
}
