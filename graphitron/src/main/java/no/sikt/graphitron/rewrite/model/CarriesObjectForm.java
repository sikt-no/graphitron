package no.sikt.graphitron.rewrite.model;

import graphql.schema.GraphQLObjectType;

/**
 * A {@link GraphitronType} variant that carries its own graphql-java {@link GraphQLObjectType}
 * form instead of leaving the assembled schema as the place to look it up.
 *
 * <p>Two populations opt in. The connection-promotion arms
 * ({@link GraphitronType.ConnectionType}, {@link GraphitronType.EdgeType},
 * {@link GraphitronType.PageInfoType}, {@link GraphitronType.FacetsType},
 * {@link GraphitronType.FacetValueType}) carry a form the promoter mints programmatically on the
 * directive-driven arm and references from the assembled schema on the structural arm.
 * {@link GraphitronType.NestingType} carries the assembled-schema object it was classified from at
 * its embedding edge.
 *
 * <p>Read via {@code instanceof CarriesObjectForm}, following the {@link EmitsPerTypeFile}
 * precedent: an orthogonal capability marker, deliberately outside the sealed hierarchy so a
 * variant opts in without the hierarchy being restructured. Consumers are the {@code additionalType}
 * resolution and the unregistered-scalar guard in {@code GraphitronSchemaBuilder}, and the
 * scalar-demand sweep in {@code ConnectionPromoter}, which reaches every minted form through this
 * accessor rather than restating the arm list. A schema-shape class renders from the
 * emitted schema alone; the one form an emission still reads is a page info's, through
 * {@link GraphitronType.PageInfoType#declaredSpecFields}.
 */
public interface CarriesObjectForm {

    /** The graphql-java object this classification's emission renders. */
    GraphQLObjectType schemaType();
}
