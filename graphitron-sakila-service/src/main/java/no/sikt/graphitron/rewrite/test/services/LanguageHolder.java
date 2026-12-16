package no.sikt.graphitron.rewrite.test.services;

/**
 * A language's key held by a class a service returns, as a {@code @construct} under a service's object
 * reads it: the key boxed, the same key as a primitive, the language's name, and a nested holder
 * reaching the key again through a chain of accessors. Returned by {@link LanguageHolderService}.
 */
public record LanguageHolder(Integer languageId, int languageNumber, String label, LanguageRef ref) {}
