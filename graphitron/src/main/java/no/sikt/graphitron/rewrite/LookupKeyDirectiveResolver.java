package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ReturnTypeRef;

/**
 * The directive-level invariant of a root {@code @lookupKey}: its return type is bound to one
 * table. Every other shape rule of a lookup, its cardinality, its nullability and a connection,
 * the store states, and the walk reads only a graph the store accepted.
 *
 * <p>Mapping projection lives in {@link LookupMappingResolver}; this resolver holds no
 * dependencies.
 */
final class LookupKeyDirectiveResolver {

    LookupKeyDirectiveResolver() {}

    /**
     * The root-site invariant: the return type is bound to one table. A return bound to none, or
     * to several through its participants, the store refuses as {@code LOOKUP_KEY_ON_UNBOUND_TYPE}
     * before the walk reads the field.
     */
    ReturnTypeRef.TableBoundReturnType resolveAtRoot(ReturnTypeRef returnType) {
        if (!(returnType instanceof ReturnTypeRef.TableBoundReturnType tb)) {
            throw new IllegalStateException("a root @lookupKey returns '" + returnType.returnTypeName()
                + "', bound to no one table, which the store refuses as LOOKUP_KEY_ON_UNBOUND_TYPE"
                + " before the walk reads it");
        }
        return tb;
    }
}
