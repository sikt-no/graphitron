package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;

/**
 * Writes the {@code VOUCHER} rows of {@code graphitron_occurrence_binding}: each occurrence of a field
 * marked {@code @issue} binds the voucher at the table its path lands on, from the stage's rule file
 * {@code graphitron_occurrence_voucher_rule}, marked and swept. The kind has no subtype; what the voucher carries is the voucher stage's.
 *
 * <p>A step of {@link OccurrenceBindings}, over the whole graph once {@link OccurrenceDepths} has
 * written the needs and join paths whose landings it reads; the binding claims, whose {@code VOUCHER}
 * claim it reads, are written before both.
 */
public final class OccurrenceVouchers {

    private OccurrenceVouchers() {}

    /** States the graph's voucher bindings. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_voucher_rule", graph, touchedAt);
    }

    /** Deletes the VOUCHER bindings this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("VOUCHER"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
