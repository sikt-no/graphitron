package no.sikt.graphitron.rewrite.test.services;

import java.util.List;

/** A lookup holding the lookup it retried, each with errors of its own. */
public record RetriedLookup(String title, List<?> errors, RetriedLookup retry) {

    /** A lookup of {@code id} that succeeded on its third attempt, or throws where {@code id} is negative. */
    public static RetriedLookup of(Integer id) {
        if (id != null && id < 0) {
            throw new FilmLookupRefusedException("lookup refused for film " + id);
        }
        return new RetriedLookup("third attempt", List.of(), new RetriedLookup("second attempt", refusal("second"),
            new RetriedLookup("first attempt", refusal("first"), null)));
    }

    private static List<?> refusal(String attempt) {
        return List.of(new FilmLookupRefusedException(attempt + " attempt refused"));
    }
}
