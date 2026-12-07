package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_GUARD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static org.jooq.impl.DSL.noCondition;

/**
 * The voucher stage: each {@code @issue} and {@code @accept} vouched-for field resolved to the field of
 * its type it names, the guard ({@code @requiresVoucher} where it is written), and the refusals it can
 * decide this early. The federation applications the voucher mints are the directive applications'
 * stage's, derived from the guard and the voucher fields.
 *
 * <p>Runs as a stage of the graphitron gatherer after macro expansion, whose fields, types and members
 * every rule here reads, and after {@link VoucherFields}, whose voucher fields and markers they read.
 * Stages both markers' vouched-for fields, which are one relation, and the guard, each whole per
 * graph, then writes its codes' rows through {@link EntryDefects#derive}, which reads what it just
 * wrote, as its last statement. A vouched-for field is pruned on every column, its field being
 * unique at its marker besides its position, so one that moved is deleted and inserted rather than updated past that key.
 */
public final class Vouchers {

    private Vouchers() {}

    /** Stages the graph's vouched-for fields and guard, then its defects. */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt) {
        var v = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        whole(dsl, graphName, v, List.of(v.GRAPH_NAME, v.SOURCE_NAME, v.SOURCE_LINE, v.SOURCE_COLUMN,
            v.POSITION, v.TYPE_NAME, v.FIELD_NAME), "graphitron_voucher_vouched_for_rule");
        var g = GRAPHITRON_VOUCHER_GUARD;
        RuleText.stage(dsl, g, g.getPrimaryKey().getFields(), List.of(g.GRAPH_NAME, g.COORDINATE),
            noCondition(), "graphitron", "vouchers", "graphitron_voucher_guard_rule", graphName);
        EntryDefects.derive(dsl, graphName, EntryDefects.VOUCHERS, EntryDefects.VOUCHER_FIELDS,
            EntryDefects.VOUCHER_GUARDS);
    }

    /** Stages {@code target} from {@code rule}, pruned on every column of {@code columns}. */
    private static void whole(DSLContext dsl, String graphName, Table<?> target, List<Field<?>> columns,
                              String rule) {
        var key = target.getPrimaryKey().getFields();
        RuleText.fill(dsl, target, key, columns, "graphitron", "vouchers", rule, graphName);
        RuleText.prune(dsl, target, columns, noCondition(), graphName);
        RuleText.merge(dsl, target, key, columns, columns, graphName);
    }
}
