package no.sikt.graphitron.rewrite.test.services;

/**
 * A language's key and name held by a bean a service returns, beside a property it spells twice,
 * {@code getOriginal()} and {@code isOriginal()}: a name two members answer, which no reader resolving
 * a name takes. Returned by {@link LanguageFlagsService}.
 */
public final class LanguageFlags {

    private final Integer languageId;
    private final String label;
    private final boolean original;

    public LanguageFlags(Integer languageId, String label, boolean original) {
        this.languageId = languageId;
        this.label = label;
        this.original = original;
    }

    public Integer getLanguageId() {
        return languageId;
    }

    public int getNumber() {
        return languageId == null ? 0 : languageId;
    }

    public String getLabel() {
        return label;
    }

    public boolean getOriginal() {
        return original;
    }

    public boolean isOriginal() {
        return original;
    }
}
