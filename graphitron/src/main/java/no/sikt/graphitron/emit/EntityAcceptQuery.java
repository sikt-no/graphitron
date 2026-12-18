package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_VOUCHER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_GUARD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The entity dispatch's second query, beside {@link EntityKeyQuery}: each table-bound type an
 * {@code @accept} marks, with the voucher field Graphitron minted on it, the scope it accepts, its
 * vouched-for fields with the columns they read in vouchesFor order, and whether {@code @requiresVoucher}
 * marks the type itself, in which case the dispatch reads its row with the voucher's access. The one
 * reader of the guard outside the stages.
 *
 * <p>Nothing here decides anything: the voucher field, the vouched-for fields and the guard are the voucher
 * stage's rows, the columns are the occurrence columns at the type's table, and a graph with any refused
 * part never reaches an emitter.
 */
public final class EntityAcceptQuery {

    private EntityAcceptQuery() {}

    /**
     * What an accepting type receives: the voucher field the router hands it, the scope its voucher is
     * issued under, its vouched-for fields each with the column it reads, in its own vouchesFor order, the
     * components of its arm's row of the connection key, and whether the type marker guards its row.
     */
    public record Accept(String voucherField, String scope, List<EntityKeyQuery.KeyField> vouchedFor,
                         boolean typeGuarded) {
        public Accept {
            Objects.requireNonNull(voucherField, "voucherField");
            Objects.requireNonNull(scope, "scope");
            vouchedFor = List.copyOf(vouchedFor);
        }
    }

    /** The graph's accepting types by name. */
    public static Map<String, Accept> read(StoreHandle store) {
        var v = GRAPHITRON_VOUCHER_FIELD;
        var ae = GRAPHITRON_AST_VOUCHER_ENTRY;
        var tt = GRAPHITRON_TABLETYPE;
        var g = GRAPHITRON_VOUCHER_GUARD;
        var av = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        var f = GRAPHITRON_FIELD;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var vouchedFor = multiset(
            select(av.FIELD_NAME, oc.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(av)
                .join(f).on(f.GRAPH_NAME.eq(av.GRAPH_NAME), f.TYPE_NAME.eq(av.TYPE_NAME),
                    f.FIELD_NAME.eq(av.FIELD_NAME))
                .join(oc).on(oc.GRAPH_NAME.eq(f.GRAPH_NAME), oc.COORDINATE.eq(f.COORDINATE),
                    oc.BOUND.eq(tt.TABLE_SCHEMA.concat(inline(".")).concat(tt.TABLE_NAME)))
                .join(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .where(av.GRAPH_NAME.eq(ae.GRAPH_NAME), av.SOURCE_NAME.eq(ae.SOURCE_NAME),
                    av.SOURCE_LINE.eq(ae.SOURCE_LINE), av.SOURCE_COLUMN.eq(ae.SOURCE_COLUMN))
                .orderBy(av.POSITION))
            .convertFrom(r -> r.map(row -> new EntityKeyQuery.KeyField(row.value1(),
                new EntityKeyQuery.Column(row.value2(), row.value3(), row.value4(), row.value5()))));
        var guarded = field(exists(selectOne().from(g)
            .where(g.GRAPH_NAME.eq(v.GRAPH_NAME), g.COORDINATE.eq(v.TYPE_NAME))));
        var out = new LinkedHashMap<String, Accept>();
        store.dsl()
            .select(v.TYPE_NAME, v.FIELD_NAME, ae.SCOPE, vouchedFor, guarded)
            .from(v)
            .join(ae).on(ae.GRAPH_NAME.eq(v.GRAPH_NAME), ae.SOURCE_NAME.eq(v.SOURCE_NAME),
                ae.SOURCE_LINE.eq(v.SOURCE_LINE), ae.SOURCE_COLUMN.eq(v.SOURCE_COLUMN))
            .join(tt).on(tt.GRAPH_NAME.eq(v.GRAPH_NAME), tt.TYPE_NAME.eq(v.TYPE_NAME))
            .where(v.GRAPH_NAME.eq(store.graphName()), v.ROLE.eq("ACCEPT"))
            .orderBy(v.TYPE_NAME)
            .forEach(r -> out.put(r.value1(), new Accept(r.value2(), r.value3(), r.value4(),
                Boolean.TRUE.equals(r.value5()))));
        return out;
    }
}
