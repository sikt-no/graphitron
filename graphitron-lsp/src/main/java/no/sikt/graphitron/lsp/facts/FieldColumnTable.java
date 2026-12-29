package no.sikt.graphitron.lsp.facts;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Records;

import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;

/**
 * Which table a column name written at a field's site resolves against, when that table is not the
 * one the field's own parent is bound to: read off the join paths of the field's occurrences, their
 * stops and the path claim written at the field, keyed on the coordinate the cursor sits in.
 *
 * <p>The three arms of the answer are the three a surface needs, and the third is the absence of a
 * value. {@link Scope.Resolved} names a table, so the surface reads that table's columns instead of
 * the parent's. {@link Scope.Silent} says no column name resolves here at all, and the parent's own
 * scope must not stand in, because offering or validating against it would point the author at the
 * wrong end of a join. An empty result says there is nothing to add, which is the reading a surface
 * already falls back to: the parent's own binding answers.
 *
 * <p>A field with a written path resolves where its occurrences' join paths land, and is silent
 * where one stopped or none was walked. A field with no written path resolves where it lands when it
 * returns an object. A scalar there reads its parent's own table where the store states a column for
 * one of its occurrences ({@code graphitron_occurrence_column}), which is no override. It is silent
 * where the store gives it something else to read and no column: a producer of its own, as a
 * {@code @service} field has, or a binding computed or unpacked rather than named, as a node id, an
 * expression or a voucher is. A value read off a class-backed parent is that parent's own scope. A name
 * no column carries yet states nothing, and the parent answers, which is what completion offers from.
 */
public final class FieldColumnTable {

    private FieldColumnTable() {}

    /** What a column name at a field's site resolves against, where the parent's scope is not it. */
    public sealed interface Scope permits Scope.Resolved, Scope.Silent {

        /** Resolve the name against {@code table} rather than against the parent's binding. */
        record Resolved(CatalogTable table) implements Scope {}

        /** No name resolves at this site, and the parent's binding must not answer for it. */
        record Silent() implements Scope {}
    }

    /**
     * One need of one of the field's occurrences: its target's kind, where it lands, whether a join
     * path was walked there and whether it stopped. Where it lands is the join path's table where one
     * was walked, a written path's landing being stated there, and the need's own landing otherwise,
     * a table-bound target's own table.
     */
    private record Need(String targetKind, String sourceName, String schema, String table, Boolean walked,
                        Boolean stopped) {}

    /**
     * The scope for one coordinate, empty where the parent's own binding is the answer. Empty is
     * also what an unavailable store gives, which lands on the same fall-back a surface takes when it
     * cannot resolve a shape: the parent's scope, or nothing.
     */
    public static Optional<Scope> of(StoreHandle store, String typeName, String fieldName) {
        String graph = store.graphName();
        String coordinate = typeName + "." + fieldName;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var ob = GRAPHITRON_OCCURRENCE_BINDING;
        var op = GRAPHITRON_OCCURRENCE_PRODUCER;
        var oo = GRAPHITRON_OCCURRENCE.as("oo");
        var c = GRAPHITRON_JOIN_PATH_CLAIM;
        var o = GRAPHITRON_OCCURRENCE;
        var n = GRAPHITRON_PATH_NEED_TABLE;
        var jp = GRAPHITRON_JOIN_PATH;
        var st = GRAPHITRON_JOIN_PATH_STOP;
        var t = GRAPHITRON_TYPE;
        var row = store.dsl()
            .select(
                field(exists(selectOne().from(oc)
                    .join(oo).on(oo.GRAPH_NAME.eq(oc.GRAPH_NAME), oo.COORDINATE.eq(oc.COORDINATE))
                    .where(oc.GRAPH_NAME.eq(graph), oo.ELEMENT_COORDINATE.eq(coordinate)))),
                field(exists(selectOne().from(oo)
                    .where(oo.GRAPH_NAME.eq(graph), oo.ELEMENT_COORDINATE.eq(coordinate),
                        exists(selectOne().from(ob).where(ob.GRAPH_NAME.eq(oo.GRAPH_NAME),
                            ob.COORDINATE.eq(oo.COORDINATE), ob.KIND.in("NODE_ID", "FOREIGN_NODE_ID", "EXPRESSION",
                                "RESULT_EXPRESSION", "VOUCHER", "PIVOT_SLOT")))
                            .or(exists(selectOne().from(op).where(op.GRAPH_NAME.eq(oo.GRAPH_NAME),
                                op.COORDINATE.eq(oo.COORDINATE))))))),
                field(exists(selectOne().from(c)
                    .where(c.GRAPH_NAME.eq(graph), c.ELEMENT_COORDINATE.eq(coordinate)))),
                multiset(selectDistinct(t.KIND, coalesce(jp.TARGET_SOURCE_NAME, n.LANDING_SOURCE_NAME),
                        coalesce(jp.TARGET_SCHEMA, n.LANDING_SCHEMA), coalesce(jp.TARGET_TABLE, n.LANDING_TABLE),
                        field(jp.TARGET_TABLE.isNotNull()), field(st.POSITION.isNotNull()))
                    .from(o)
                    .join(n).on(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE))
                    .leftJoin(jp).on(jp.GRAPH_NAME.eq(n.GRAPH_NAME), jp.COORDINATE.eq(n.COORDINATE),
                        jp.TARGET_TYPE.eq(n.TARGET_TYPE))
                    .leftJoin(st).on(st.GRAPH_NAME.eq(n.GRAPH_NAME), st.COORDINATE.eq(n.COORDINATE),
                        st.TARGET_TYPE.eq(n.TARGET_TYPE))
                    .leftJoin(t).on(t.GRAPH_NAME.eq(n.GRAPH_NAME), t.TYPE_NAME.eq(n.TARGET_TYPE))
                    .where(o.GRAPH_NAME.eq(graph), o.ELEMENT_COORDINATE.eq(coordinate),
                        o.KIND.in("FIELD", "INPUT_FIELD"))
                    .orderBy(coalesce(jp.TARGET_SCHEMA, n.LANDING_SCHEMA), coalesce(jp.TARGET_TABLE, n.LANDING_TABLE)))
                    .convertFrom(rows -> rows.map(Records.mapping(Need::new))))
            .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        boolean readsAColumn = Boolean.TRUE.equals(row.value1());
        boolean takesSomethingElse = Boolean.TRUE.equals(row.value2());
        boolean written = Boolean.TRUE.equals(row.value3());
        List<Need> needs = row.value4();
        // A written path's landing is stated on its join path alone.
        if (written) {
            if (needs.isEmpty() || needs.stream().anyMatch(need -> !Boolean.TRUE.equals(need.walked())
                    || Boolean.TRUE.equals(need.stopped()))) {
                return Optional.of(new Scope.Silent());
            }
            return Optional.of(resolved(needs.getFirst()));
        }
        var landed = needs.stream()
            .filter(need -> need.table() != null && need.targetKind() != null
                && !need.targetKind().equals("SCALAR") && !need.targetKind().equals("ENUM"))
            .findFirst()
            .map(FieldColumnTable::resolved);
        if (landed.isPresent()) {
            return landed;
        }
        // What a scalar reads is the model's to state. Where it states a producer, or a binding computed
        // or unpacked rather than named (a node id, an expression, a voucher), and no column, no column name resolves here and the parent's table must not answer for
        // one; where it states nothing, the name written matches no column yet, and the parent answers.
        return !readsAColumn && takesSomethingElse ? Optional.of(new Scope.Silent()) : Optional.empty();
    }

    private static Scope resolved(Need need) {
        return new Scope.Resolved(new CatalogTable(need.sourceName(), need.schema(), need.table()));
    }
}
