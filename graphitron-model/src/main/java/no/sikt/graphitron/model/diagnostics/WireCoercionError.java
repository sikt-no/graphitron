package no.sikt.graphitron.model.diagnostics;

/**
 * Sealed sub-family of {@link Rejection.AuthorError} for the <em>wire-coercion</em>
 * failures a scalar/enum SDL leaf hits when its consumer-declared Java type does not match what
 * graphql-java actually delivers on the wire. The generator would otherwise emit a raw
 * {@code (DeclaredType) wireValue} cast that compiles cleanly and {@code ClassCastException}s on
 * the first real request.
 *
 * <p>graphql-java delivers {@code ID} and enum values as {@code String}, {@code Int} as
 * {@code Integer}, {@code Float} as {@code Double}, input-objects as {@code Map<String, Object>}.
 * So a declared cast target of a jOOQ record, a numeric PK type, a domain class, or a
 * width-mismatched numeric is a guaranteed runtime crash invisible at build time. The classifier
 * confirms the coercion output is assignable to the declared type before emitting
 * {@code CallSiteExtraction.Direct}; a mismatch surfaces here instead.
 *
 * <p>One arm, {@link Assignability}: a class-assignability check, the coercion class not equal to
 * the declared Java type. An enum value naming no constant of the declared Java enum is the store's
 * {@code ENUM_CONSTANT_MISSING}, and which declared types take a decoded {@code @nodeId} is the
 * store's to judge.
 *
 * <p>Sibling to {@link ReflectionError}: each typed arm carries the
 * structural data its diagnostic message needs and a stable {@link #lspCode()} under the
 * {@code graphitron.wire-coercion.} namespace so the LSP {@code Diagnostic} projector reads the
 * wire code without a separate dispatch table (see {@code Diagnostics.lspCodeOf}). Adding a permit
 * here lands with a {@code RejectionResidueCoverageTest.sampleFor} branch and a
 * {@code typed-rejection.adoc} paragraph (both drift-guarded).
 */
public sealed interface WireCoercionError extends Rejection.AuthorError permits
    WireCoercionError.Assignability
{
    /** LSP wire code under the {@code graphitron.wire-coercion.} namespace. */
    String lspCode();

    @Override default Rejection prefixedWith(String prefix) {
        // Typed arms keep their structural components; prefixing is a no-op concerning structure.
        // The orchestrator's renderer prepends caller-specific prose via diagnostic projection.
        return this;
    }

    /**
     * The graphql-java coercion output for {@code sdlLeafType} does not match the declared Java
     * type at the call site, so the generated {@code (declaredType) wireValue} cast would throw
     * at runtime. Class names are fully qualified; {@code site} names where the leaf lives (for
     * the message and LSP related-information).
     */
    record Assignability(
        String sdlLeafType,
        String coercionOutputType,
        String declaredType,
        String site
    ) implements WireCoercionError {
        @Override public String message() {
            return site + ": GraphQL '" + sdlLeafType + "' is delivered by graphql-java as '"
                + coercionOutputType + "', which cannot be cast to the declared Java type '"
                + declaredType + "' — the generated cast would compile but throw ClassCastException"
                + " on the first request. Declare the Java type as '" + coercionOutputType
                + "' (or a supertype), or route the value through a converting scalar / @nodeId decode";
        }
        @Override public String lspCode() { return "graphitron.wire-coercion.assignability"; }
    }
}
