package no.sikt.graphitron.rewrite.test.services;

/** Takes a {@link ConstructedLanguagePick} built from an input object, and names what it holds. */
public final class ConstructedLanguagePickService {

    private ConstructedLanguagePickService() {}

    public static String pick(ConstructedLanguagePick pick) {
        return pick.language() == null ? null : String.valueOf(pick.language().value1());
    }
}
