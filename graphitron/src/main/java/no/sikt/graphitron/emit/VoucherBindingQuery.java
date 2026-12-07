package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;

/**
 * The voucher fields as their occurrences bind them: each field whose binding is {@code VOUCHER}, and
 * the columns of its issuing row the voucher is signed over. The store owns such a field whole: its
 * refusals are the store's defects, its fetcher is the store's ({@link VoucherIssueEmitter}), and what
 * the classified tiers still need of it before they read the store, the walk's verdict standing down
 * and the projection's columns, is read here, from the fact the flipped tiers will read.
 *
 * <p>One statement at the grain of a voucher field's component: the binding names the field, its
 * type's vouched-for fields name the columns, each its occurrence column at the bound table. An
 * accepting type's voucher field is signed over nothing here and has no columns. Small by construction.
 */
public final class VoucherBindingQuery {

    private VoucherBindingQuery() {}

    /**
     * The voucher fields by type and field name, each with the columns it is signed over in
     * vouchesFor order.
     */
    public record Rows(Map<String, Map<String, List<ColumnRef>>> byType) {
        public Rows {
            var copy = new TreeMap<String, Map<String, List<ColumnRef>>>();
            byType.forEach((type, fields) -> {
                var inner = new TreeMap<String, List<ColumnRef>>();
                fields.forEach((field, columns) -> inner.put(field, List.copyOf(columns)));
                copy.put(type, java.util.Collections.unmodifiableMap(inner));
            });
            byType = java.util.Collections.unmodifiableMap(copy);
        }

        public static Rows empty() {
            return new Rows(Map.of());
        }

        /** Every voucher field's coordinate, {@code Type.field}. */
        public Set<String> coordinates() {
            var coordinates = new TreeSet<String>();
            byType.forEach((type, fields) -> fields.keySet().forEach(field -> coordinates.add(type + "." + field)));
            return coordinates;
        }

        /** The voucher fields of {@code typeName} and their columns; empty where it issues none. */
        public Map<String, List<ColumnRef>> of(String typeName) {
            return byType.getOrDefault(typeName, Map.of());
        }
    }

    public static Rows read(StoreHandle store) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var o = GRAPHITRON_OCCURRENCE;
        var v = GRAPHITRON_VOUCHER_FIELD;
        var c = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        var i = GRAPHITRON_AST_ISSUE_ENTRY;
        var f = GRAPHITRON_FIELD;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var col = SQL_COLUMN;
        var rows = store.dsl().selectDistinct(v.TYPE_NAME, v.FIELD_NAME, c.POSITION, col.COLUMN_NAME,
                col.JOOQ_NAME, col.BINDING_TYPE, col.DATABASE_TYPE)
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
            .orderBy(v.TYPE_NAME, v.FIELD_NAME, c.POSITION)
            .fetch();
        var byType = new LinkedHashMap<String, Map<String, List<ColumnRef>>>();
        for (var r : rows) {
            byType.computeIfAbsent(r.get(v.TYPE_NAME), k -> new LinkedHashMap<>())
                .computeIfAbsent(r.get(v.FIELD_NAME), k -> new java.util.ArrayList<>())
                .add(new ColumnRef(r.get(col.COLUMN_NAME), r.get(col.JOOQ_NAME), r.get(col.BINDING_TYPE),
                    r.get(col.DATABASE_TYPE)));
        }
        return new Rows(byType);
    }
}
