package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import org.jooq.DSLContext;

/**
 * Returns a {@link LanguageHolder} for a language, so a {@code @construct} on the type it backs fills
 * its slots from the holder's accessors rather than a row's columns.
 */
public final class LanguageHolderService {

    private LanguageHolderService() {}

    /**
     * The holder of the language {@code languageId}, its name read from {@code language}; {@code null}
     * for an unknown id. A null id gives a holder with no key, its stubs absent.
     */
    public static LanguageHolder byId(Integer languageId, DSLContext dsl) {
        if (languageId == null) {
            return new LanguageHolder(null, 0, null, new LanguageRef(null));
        }
        String name = dsl.select(Tables.LANGUAGE.NAME)
            .from(Tables.LANGUAGE)
            .where(Tables.LANGUAGE.LANGUAGE_ID.eq(languageId))
            .fetchOne(Tables.LANGUAGE.NAME);
        return name == null ? null : new LanguageHolder(languageId, languageId, name, new LanguageRef(languageId));
    }
}
