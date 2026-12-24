package no.sikt.graphitron.rewrite.test.services;

/**
 * A {@link LanguageFlags} one accessor below the class a service returns, so a {@code @construct}'s chain
 * reaches the bean's doubly spelled name at its second step rather than its first. Returned by
 * {@link LanguageFlagsService#held}.
 */
public record LanguageFlagsHolder(LanguageFlags flags) {}
