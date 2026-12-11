package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLTypeUtil;

import static no.sikt.graphitron.rewrite.BuildContext.DIR_CONDITION;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_FIELD;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_NODE_ID;

/**
 * The single home of the definition-keyed {@code @asFacet} well-formedness predicate. The
 * synthesis walk ({@code ConnectionPromoter.facetSpecsFor}) includes a field iff
 * {@link #definitionKeyedRejection} returns {@code null}; the misuse reduction
 * ({@code GraphitronSchemaBuilder.rejectFacetMisuse}) surfaces the same non-null reason as the
 * build diagnostic. One predicate, two consumers, so the passes cannot drift (a facet the
 * promoter synthesises is by construction one the reduction accepts, and vice versa). The
 * use-keyed duplicate-label checks stay in the reduction: they need the consuming-coordinate view
 * the promoter's per-field walk does not have. Whether a facet surfaces, and whether its connection
 * can count it, are the store's defects.
 */
final class FacetFieldValidation {

    private FacetFieldValidation() {
    }

    /**
     * The definition-keyed rejection reason for one {@code @asFacet} application, or {@code null}
     * when the binding is a well-formed column facet ({@code @field}-bound, optionally through
     * {@code @reference}, optional, scalar/enum-valued, non-{@code ID}).
     */
    static String definitionKeyedRejection(GraphQLInputObjectField field) {
        if (field.hasAppliedDirective(DIR_CONDITION) || field.hasAppliedDirective(DIR_NODE_ID)) {
            return "@asFacet groups by one column, on the connection's table or on the table a "
                + "@reference path ends at; remove @condition / @nodeId from the facet field or "
                + "drop @asFacet (condition and node-ID facets are a follow-up)";
        }
        if (!field.hasAppliedDirective(DIR_FIELD)) {
            return "@asFacet requires @field(name:) naming the facet's column, on the connection's "
                + "table or on the table a @reference path ends at";
        }
        if (field.getType() instanceof GraphQLNonNull) {
            return "@asFacet requires a nullable (optional) filter field; a non-null filter value "
                + "is always active, so its facet could never show the unfiltered pivot counts, "
                + "and the generated filter-minus-self fragments suppress a facet's own predicate "
                + "by leaving it unset. Drop the outer '!' from the field type";
        }
        var leaf = GraphQLTypeUtil.unwrapAll(field.getType());
        String unwrapped = leaf instanceof GraphQLNamedType named ? named.getName() : String.valueOf(leaf);
        if ("ID".equals(unwrapped)) {
            return "@asFacet on an ID field is not supported in v1; ID fields route through the "
                + "node-ID machinery, which a column facet cannot serve";
        }
        if (leaf instanceof GraphQLInputObjectType) {
            return "@asFacet must mark a scalar or enum field; '" + unwrapped + "' is an input "
                + "object (facet values are GROUP BY keys on one column)";
        }
        return null;
    }
}
