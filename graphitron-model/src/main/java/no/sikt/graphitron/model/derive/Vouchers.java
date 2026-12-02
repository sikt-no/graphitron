package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_COMPONENT;
import static org.jooq.impl.DSL.noCondition;

/**
 * The voucher stage: each voucher member's column and scalar, each {@code @issue} vouched-for field resolved to
 * the member it names and each {@code @accept} vouched-for field to the field of its type it names, and the
 * refusals of both markers it can decide this early.
 *
 * <p>Runs as a stage of the graphitron gatherer after {@link Nodes}, since the components read the
 * issuing type's table and a refusal reads the node relation, and long after {@link VoucherMembers},
 * whose membership both read. Stages the graph's components and both markers' vouched-for fields,
 * each whole per graph, then writes its codes' rows through {@link EntryDefects#derive} from
 * {@code graphitron_voucher_entry_defect_rule}, which reads what it just wrote, as its last statement.
 * A vouched-for field is pruned on every column, its field being unique at its marker besides its
 * position, so one that moved is deleted and inserted rather than updated past that key.
 */
public final class Vouchers {

    private Vouchers() {}

    /** Stages the graph's voucher components and both markers' vouched-for fields, then its defects. */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt) {
        var c = GRAPHITRON_VOUCHER_COMPONENT;
        RuleText.stage(dsl, c, c.getPrimaryKey().getFields(),
            List.of(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME, c.SCALAR_NAME), noCondition(),
            "graphitron", "vouchers", "graphitron_voucher_component_rule", graphName);
        var v = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        whole(dsl, graphName, v, List.of(v.GRAPH_NAME, v.SOURCE_NAME, v.SOURCE_LINE, v.SOURCE_COLUMN,
            v.POSITION, v.TYPE_NAME, v.FIELD_NAME), "graphitron_voucher_vouched_for_rule");
        var a = GRAPHITRON_ACCEPT_VOUCHED_FOR;
        whole(dsl, graphName, a, List.of(a.GRAPH_NAME, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN,
            a.POSITION, a.TYPE_NAME, a.FIELD_NAME), "graphitron_accept_vouched_for_rule");
        EntryDefects.derive(dsl, graphName, EntryDefects.VOUCHERS, EntryDefects.VOUCHER_FIELDS);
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
