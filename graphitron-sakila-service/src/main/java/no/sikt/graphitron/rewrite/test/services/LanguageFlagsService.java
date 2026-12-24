package no.sikt.graphitron.rewrite.test.services;

/**
 * Returns a {@link LanguageFlags} for a language, so a {@code @construct} on the type it backs reads
 * its slots off a bean's getters, one of whose names two members answer.
 */
public final class LanguageFlagsService {

    private LanguageFlagsService() {}

    /** The flags of the language {@code languageId}, unnamed; {@code null} for a null id. */
    public static LanguageFlags byId(Integer languageId) {
        return languageId == null ? null : new LanguageFlags(languageId, null, false);
    }

    /** The same flags held one accessor down; {@code null} for a null id. */
    public static LanguageFlagsHolder held(Integer languageId) {
        return languageId == null ? null : new LanguageFlagsHolder(byId(languageId));
    }
}
