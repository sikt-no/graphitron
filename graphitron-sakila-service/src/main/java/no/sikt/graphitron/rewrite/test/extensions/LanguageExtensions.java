package no.sikt.graphitron.rewrite.test.extensions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Language;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.LanguageRecord;
import org.jooq.Converter;
import org.jooq.Field;

/** Lifters off the language table. */
public final class LanguageExtensions {

    private LanguageExtensions() {}

    /** Per-language {@code Field<LanguageRecord>} carrying only the key ({@code language_id}). */
    public static Field<LanguageRecord> languageRef(Language table) {
        return table.LANGUAGE_ID.convert(Converter.from(Integer.class, LanguageRecord.class, languageId -> {
            LanguageRecord l = new LanguageRecord();
            l.setLanguageId(languageId);
            return l;
        }));
    }
}
