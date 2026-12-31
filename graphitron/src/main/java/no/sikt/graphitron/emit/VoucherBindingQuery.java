package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;

/**
 * The voucher fields as their occurrences bind them: each occurrence whose binding is {@code VOUCHER},
 * and the columns of its issuing row the voucher is signed over. The store owns such a field whole: its
 * refusals are the store's defects, its fetcher is the store's ({@link VoucherIssueEmitter}), and the
 * columns its fetcher reads off the row are what its type's projection unit selects for it
 * ({@link ProjectionQuery#read}).
 *
 * <p>One statement at the grain of a voucher occurrence's component: the binding names the occurrence,
 * its type's vouched-for fields name the columns, each its occurrence column at the bound table. An
 * accepting type's voucher field is signed over nothing here and has no columns. Small by construction.
 */
public final class VoucherBindingQuery {

    private VoucherBindingQuery() {}

    /** The columns each voucher occurrence is signed over, by the occurrence's coordinate, in vouchesFor order. */
    public static Map<String, List<ProjectionQuery.Column>> columns(StoreHandle store) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var o = GRAPHITRON_OCCURRENCE;
        var v = GRAPHITRON_VOUCHER_FIELD;
        var c = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        var i = GRAPHITRON_AST_ISSUE_ENTRY;
        var f = GRAPHITRON_FIELD;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var col = SQL_COLUMN;
        var columns = new LinkedHashMap<String, List<ProjectionQuery.Column>>();
        store.dsl().selectDistinct(o.COORDINATE, c.POSITION, col.SOURCE_NAME, col.TABLE_SCHEMA, col.TABLE_NAME,
                col.COLUMN_NAME, col.JOOQ_NAME)
            .from(b)
            .join(o).on(o.GRAPH_NAME.eq(b.GRAPH_NAME), o.COORDINATE.eq(b.COORDINATE))
            .join(v).on(v.GRAPH_NAME.eq(o.GRAPH_NAME), v.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(c).on(c.GRAPH_NAME.eq(v.GRAPH_NAME), c.TYPE_NAME.eq(v.TYPE_NAME))
            // An @issue's vouched-for fields alone: an @accept's sign nothing.
            .join(i).on(i.GRAPH_NAME.eq(c.GRAPH_NAME), i.SOURCE_NAME.eq(c.SOURCE_NAME),
                i.SOURCE_LINE.eq(c.SOURCE_LINE), i.SOURCE_COLUMN.eq(c.SOURCE_COLUMN))
            .join(f).on(f.GRAPH_NAME.eq(c.GRAPH_NAME), f.TYPE_NAME.eq(c.TYPE_NAME), f.FIELD_NAME.eq(c.FIELD_NAME))
            .join(oc).on(oc.GRAPH_NAME.eq(f.GRAPH_NAME), oc.COORDINATE.eq(f.COORDINATE), oc.BOUND.eq(b.BOUND))
            .join(col).on(col.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), col.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                col.TABLE_NAME.eq(oc.TABLE_NAME), col.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .where(b.GRAPH_NAME.eq(store.graphName()), b.KIND.eq("VOUCHER"))
            .orderBy(o.COORDINATE, c.POSITION)
            .forEach(r -> columns.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new ProjectionQuery.Column(new ProjectionQuery.TableKey(r.value3(), r.value4(), r.value5()),
                    r.value6(), r.value7())));
        return columns;
    }
}
