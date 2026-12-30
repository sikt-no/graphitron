package no.sikt.graphitron.rewrite.model;

import graphql.language.SourceLocation;
import graphql.schema.GraphQLFieldDefinition;
import no.sikt.graphitron.model.diagnostics.RejectionKind;
import no.sikt.graphitron.model.diagnostics.Rejection;

/**
 * Classifies every field in a GraphQL schema. The sealed hierarchy mirrors the field taxonomy.
 * Every leaf type is a Java record carrying the properties needed for code generation.
 */
public sealed interface GraphitronField
    permits OutputField, InputField, GraphitronField.UnclassifiedField, GraphitronField.StoreOwnedField {

    /** The name of the parent GraphQL type that defines this field. */
    String parentTypeName();

    String name();

    /** Qualified name in {@code ParentType.fieldName} form, for use in error messages. */
    default String qualifiedName() {
        return parentTypeName() + "." + name();
    }

    /** SDL source location, or {@code null} for runtime-wired fields with no SDL definition. */
    SourceLocation location();

    /**
     * A field that could not be classified. A schema containing unclassified fields is invalid —
     * Graphitron terminates with an error identifying which fields need to be fixed.
     *
     * <p>Deliberately carries no graphql-java node: the assembled-schema field definition used
     * to ride here as a component, and deleting it made the parse-boundary containment
     * structural, so a downstream consumer wanting directive or argument context reads the fact
     * store's claim relations instead of re-walking the AST.
     *
     * <p>{@code rejection} is the sealed-variant explanation of why classification failed:
     * an {@link Rejection.AuthorError}, an {@link Rejection.InvalidSchema}, or a
     * {@link Rejection.Deferred}. The validator projects it to a {@link RejectionKind} for the
     * {@code [<kind>] <message>} log prefix and surfaces the variant's
     * {@link Rejection#message()} as the prose tail.
     */
    record UnclassifiedField(
        String parentTypeName,
        String name,
        SourceLocation location,
        Rejection rejection
    ) implements GraphitronField {

        /** Convenience for log formatters that don't need the structured data. */
        public String reason() { return rejection.message(); }

        /** Convenience for log formatters that need just the kebab-case kind. */
        public RejectionKind kind() { return RejectionKind.of(rejection); }
    }

    /**
     * A field the store owns whole, a {@code @service} field or an {@code @error} type's, generated from
     * the store and judged by the store's defects alone. The classified model takes nothing from it, so it carries no service
     * data and raises no error; whether it has a fetcher is the store's to say
     * ({@link no.sikt.graphitron.rewrite.FetcherOwnership}).
     *
     * <p>The same idea as the voucher field Graphitron mints, which the store also owns whole and the
     * walk's verdict stands down on ({@link no.sikt.graphitron.model.schema.AttributedRegistry#storeOwned()}).
     */
    record StoreOwnedField(
        String parentTypeName,
        String name,
        SourceLocation location
    ) implements GraphitronField {}
}
