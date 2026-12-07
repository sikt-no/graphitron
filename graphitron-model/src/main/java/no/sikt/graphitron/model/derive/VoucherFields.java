package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_MARKER;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_voucher_field}, the voucher field each marker mints on
 * its type, and of {@code graphitron_voucher_marker}, the markers themselves, which the voucher stage's
 * refusals read, each from the rule view beside it.
 *
 * <p>Runs as a stage of the graphitron gatherer right after the anchor and before macro expansion,
 * which unions every voucher field into the minted field set, so the voucher field is part of the
 * population macro expansion states. It reads the transcription alone, which is all that exists that
 * early. Each relation is staged whole per graph.
 */
public final class VoucherFields {

    private VoucherFields() {}

    /** Stages the graph's voucher fields and markers; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var v = GRAPHITRON_VOUCHER_FIELD;
        RuleText.stage(dsl, v, v.getPrimaryKey().getFields(),
            List.of(v.GRAPH_NAME, v.TYPE_NAME, v.FIELD_NAME, v.ROLE, v.ORDINAL, v.SOURCE_NAME,
                v.SOURCE_LINE, v.SOURCE_COLUMN), noCondition(),
            "graphitron", "voucher-fields", "graphitron_voucher_field_rule", graphName);
        var k = GRAPHITRON_VOUCHER_MARKER;
        RuleText.stage(dsl, k, k.getPrimaryKey().getFields(),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.DIRECTIVE_NAME, k.ORDINAL), noCondition(),
            "graphitron", "voucher-fields", "graphitron_voucher_marker_rule", graphName);
    }
}
