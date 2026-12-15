package no.sikt.graphitron.rewrite.model;

/**
 * The four DML statement kinds {@code @mutation(typeName:)} can take. Lifting the schema's
 * raw String into an enum lets every downstream switch (kind dispatch, invariant rules,
 * return-type validation) be exhaustive at compile time.
 *
 * <p>Top-level type in the model package so DML-related model permits (notably
 * {@link MutationField.MutationDmlRecordField}) can carry the kind directly without
 * pulling in {@code MutationInputResolver}, which would invert the rewrite -&gt; model
 * dependency direction the rest of the model observes.
 */
public enum DmlKind {
    INSERT, UPDATE, DELETE, UPSERT;

    // Both the legacy @value partition (acceptsValueMarker) and the PK-coverage check
    // (requiresPkCoverage) have been retired: UPDATE identifies rows through the
    // UpdateRowsWalker's catalog-derived PK-or-UK match and DELETE through the fact store, so
    // neither predicate has a caller. INSERT has no WHERE clause to cover in any case.
}
