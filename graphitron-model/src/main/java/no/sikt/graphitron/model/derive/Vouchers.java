package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_COMPONENT;

/**
 * The voucher stage: each voucher member's column and scalar, each {@code @issue} vouched-for field resolved to
 * the member it names and each {@code @accept} vouched-for field to the field of its type it names, and the
 * refusals of both markers it can decide this early.
 *
 * <p>Runs as a stage of the graphitron gatherer after {@link Nodes}, since the components read the
 * issuing type's table and a refusal reads the node relation, and long after {@link VoucherMembers},
 * whose membership both read. Clears and re-derives the graph's components and vouched-for fields on
 * {@link MintedKeys}' terms, the accept's vouched-for fields with them, then writes its codes' rows through {@link EntryDefects#derive} from
 * {@code graphitron_voucher_entry_defect_rule}, which reads what it just wrote, as its last statement.
 */
public final class Vouchers {

    private Vouchers() {}

    /** Writes the graph's voucher components and both markers' vouched-for fields, then its defects marked with {@code readAt}. */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt) {
        var c = GRAPHITRON_VOUCHER_COMPONENT;
        dsl.deleteFrom(c).where(c.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, c, List.of(),
            List.of(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME, c.SCALAR_NAME),
            "graphitron", "vouchers", "graphitron_voucher_component_rule", graphName);
        var v = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        dsl.deleteFrom(v).where(v.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, v, List.of(),
            List.of(v.GRAPH_NAME, v.SOURCE_NAME, v.SOURCE_LINE, v.SOURCE_COLUMN, v.POSITION, v.TYPE_NAME,
                v.FIELD_NAME),
            "graphitron", "vouchers", "graphitron_voucher_vouched_for_rule", graphName);
        var a = GRAPHITRON_ACCEPT_VOUCHED_FOR;
        dsl.deleteFrom(a).where(a.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, a, List.of(),
            List.of(a.GRAPH_NAME, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN, a.POSITION, a.TYPE_NAME,
                a.FIELD_NAME),
            "graphitron", "vouchers", "graphitron_accept_vouched_for_rule", graphName);
        EntryDefects.derive(dsl, graphName, readAt, EntryDefects.VOUCHERS);
        EntryDefects.derive(dsl, graphName, readAt, EntryDefects.VOUCHER_FIELDS);
    }
}
