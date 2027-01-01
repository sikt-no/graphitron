package no.sikt.graphitron.rewrite.test.services;

/** A lookup held below what a service returns, its errors the lookup's own and not what the service threw. */
public record FilmLookupReport(FilmRefusedLookupPayload lookup, FilmBlurb blurb) {

    /** A report of the lookup of {@code id}. */
    public static FilmLookupReport of(Integer id) {
        return new FilmLookupReport(FilmRefusedLookupService.lookup(id), null);
    }

    /** A report of a lookup that was refused, the refusal among the lookup's own errors. */
    public static FilmLookupReport refused(Integer id) {
        return new FilmLookupReport(new FilmRefusedLookupPayload("THE HELD FILM",
            java.util.List.of(new FilmLookupRefusedException("held refusal for film " + id))), null);
    }

    /** The blurb alone, of a class that holds no errors. */
    public static FilmBlurb blurbOf(Integer filmId) {
        return new FilmBlurb("film " + filmId);
    }
}
