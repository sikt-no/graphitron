package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_MARKER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_MEMBER;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_voucher_member}, the field declarations each
 * {@code @issue} absorbs into its voucher, of {@code graphitron_voucher_field}, the voucher field
 * each marker mints on its type, and of {@code graphitron_voucher_marker}, the markers themselves,
 * which the voucher stage's refusals read, each from the rule view beside it.
 *
 * <p>Runs as a stage of the graphitron gatherer right after the anchor and before macro expansion,
 * whose authored element sets anti-join what it writes, so an absorbed field is never part of the
 * emitted population. It reads the transcription alone, which is all that exists that early, and it
 * decides membership independently of every refusal, so a refused {@code @issue} still withholds the
 * fields it absorbs. Each relation is staged whole per graph, the members before the voucher stage
 * reads them, so a member a reading no longer finds goes with its components and vouched-for fields
 * by the cascade.
 */
public final class VoucherMembers {

    private VoucherMembers() {}

    /** Stages the graph's voucher members, voucher fields and markers; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var m = GRAPHITRON_VOUCHER_MEMBER;
        RuleText.stage(dsl, m, m.getPrimaryKey().getFields(),
            List.of(m.GRAPH_NAME, m.TYPE_NAME, m.FIELD_NAME), noCondition(),
            "graphitron", "voucher-members", "graphitron_voucher_member_rule", graphName);
        var v = GRAPHITRON_VOUCHER_FIELD;
        RuleText.stage(dsl, v, v.getPrimaryKey().getFields(),
            List.of(v.GRAPH_NAME, v.TYPE_NAME, v.FIELD_NAME, v.ROLE, v.ORDINAL, v.SOURCE_NAME,
                v.SOURCE_LINE, v.SOURCE_COLUMN), noCondition(),
            "graphitron", "voucher-members", "graphitron_voucher_field_rule", graphName);
        var k = GRAPHITRON_VOUCHER_MARKER;
        RuleText.stage(dsl, k, k.getPrimaryKey().getFields(),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.DIRECTIVE_NAME, k.ORDINAL), noCondition(),
            "graphitron", "voucher-members", "graphitron_voucher_marker_rule", graphName);
    }
}
