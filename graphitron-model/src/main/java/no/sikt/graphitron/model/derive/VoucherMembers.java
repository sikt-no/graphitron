package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_MEMBER;

/**
 * The capture-cadence writer of {@code graphitron_voucher_member}, the field declarations each
 * {@code @issue} absorbs into its voucher, and of {@code graphitron_voucher_field}, the voucher field
 * each marker mints on its type, each from the rule view beside it.
 *
 * <p>Runs as a stage of the graphitron gatherer right after the anchor and before macro expansion,
 * whose authored element sets anti-join what it writes, so an absorbed field is never part of the
 * emitted population. It reads the transcription alone, which is all that exists that early, and it
 * decides membership independently of every refusal, so a refused {@code @issue} still withholds the
 * fields it absorbs. Clears and re-derives the graph's rows on {@link MintedKeys}' terms.
 */
public final class VoucherMembers {

    private VoucherMembers() {}

    /** Clears and re-derives the graph's voucher members and voucher fields; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var m = GRAPHITRON_VOUCHER_MEMBER;
        dsl.deleteFrom(m).where(m.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, m, List.of(),
            List.of(m.GRAPH_NAME, m.TYPE_NAME, m.FIELD_NAME),
            "graphitron", "voucher-members", "graphitron_voucher_member_rule", graphName);
        var v = GRAPHITRON_VOUCHER_FIELD;
        dsl.deleteFrom(v).where(v.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, v, List.of(),
            List.of(v.GRAPH_NAME, v.TYPE_NAME, v.FIELD_NAME, v.ROLE, v.ORDINAL, v.SOURCE_NAME,
                v.SOURCE_LINE, v.SOURCE_COLUMN),
            "graphitron", "voucher-members", "graphitron_voucher_field_rule", graphName);
    }
}
