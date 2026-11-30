package no.sikt.graphitron.rewrite.test.services;

/**
 * A holder with no member returning a film record, so a film field under it has nothing to key its
 * rows by. The classpath fixture's library declares a class under this name whose {@code film()}
 * does return one, which a graph reading both entries resolves to this copy and never reads.
 */
public record FilmKeyHolder(String label) {

    /** A holder with no film. Never called. */
    public static FilmKeyHolder of() {
        return new FilmKeyHolder("");
    }
}
