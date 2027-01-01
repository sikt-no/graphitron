package no.sikt.graphitron.rewrite.test.services;

import java.util.List;

/** An attempt holding those before it, in a list and through the log of the last. */
public record LookupAttempt(String title, List<?> errors, List<LookupAttempt> retries, LookupLog log) {

    /** What an attempt wrote down, holding the attempt it is of. */
    public record LookupLog(LookupAttempt attempt) {
    }

    /** An attempt with two before it, one refused, or throws where {@code id} is negative. */
    public static LookupAttempt of(Integer id) {
        if (id != null && id < 0) {
            throw new FilmLookupRefusedException("lookup refused for film " + id);
        }
        var refused = new LookupAttempt("first attempt",
            List.of(new FilmLookupRefusedException("first attempt refused")), List.of(), null);
        var answered = new LookupAttempt("second attempt", List.of(), List.of(), null);
        return new LookupAttempt("third attempt", List.of(), List.of(refused, answered), new LookupLog(refused));
    }
}
