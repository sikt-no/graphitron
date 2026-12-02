package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

/**
 * Writes the {@code VOUCHER} rows of {@code graphitron_occurrence_binding}: each occurrence of a field
 * marked {@code @issue} binds the voucher at the table its path lands on, from the stage's rule file
 * {@code graphitron_occurrence_voucher_rule}, staged, the kind its prune's slice. The kind has no
 * subtype; what the voucher carries is the voucher stage's.
 *
 * <p>A step of {@link OccurrenceBindings}, over the whole graph once {@link OccurrenceDepths} has
 * written the needs and join paths whose landings it reads; the binding claims, whose {@code VOUCHER}
 * claim it reads, are written before both.
 */
public final class OccurrenceVouchers {

    private OccurrenceVouchers() {}

    /** States the graph's voucher bindings. */
    public static void write(DSLContext dsl, String graph) {
        OccurrenceBindings.stageKind(dsl, graph, "VOUCHER", "occurrence-bindings",
            "graphitron_occurrence_voucher_rule");
    }
}
