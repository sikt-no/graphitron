package no.sikt.graphitron.rewrite.derive;

import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.SakilaExampleSchema;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.KeyLift;
import no.sikt.graphitron.rewrite.model.SourceShape;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static org.jooq.impl.DSL.selectOne;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The agreement anchor for how a producer under a held object takes its keys: the store's
 * {@code graphitron_occurrence_source_key}, derived relationally per occurrence from the parent's
 * class, the path's elements and the classpath, and the classifier's {@link KeyLift} on each batched
 * leaf, decided by reflection while it builds the field. Over the whole sakila example schema, every
 * field whose parent is a result type carries the same read, arity and method on both sides, under
 * every occurrence of it.
 *
 * <p>{@link KeyLift.FkColumns} and {@link KeyLift.ProducedRecords} both read the keys as columns
 * off the object, the store's {@code COLUMNS}; which columns is the path's, so the comparison does
 * not ask. A producer under a table-row parent, or under a nesting field reading one, carries a source key
 * too, but its parent holds a row, not an object, so the comparison leaves them out. A
 * {@code @service} producer is the store's alone, the walk classifying no such field, so the store's
 * service source keys are left out as well, and so are the source keys under a type the walk does not classify,
 * the payload a query root {@code @routine} read returns.
 */
@PipelineTier
class ProducerFillPinTest {


    @Test
    void theStoreTakesKeysAsTheClassifierLiftsThem() throws Exception {
        var schema = SakilaExampleSchema.walked();
        var walked = walked(schema);
        var stored = SakilaExampleSchema.read(graph -> {
            var dsl = graph.handle().dsl();
            var k = GRAPHITRON_OCCURRENCE_SOURCE_KEY;
            var a = GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
            var o = GRAPHITRON_OCCURRENCE;
            var f = GRAPHITRON_FIELD;
            var tt = GRAPHITRON_TABLETYPE;
            var ns = GRAPHITRON_OCCURRENCE_NESTING;
            var p = GRAPHITRON_OCCURRENCE_PRODUCER;
            var rows = new TreeMap<String, String>();
            // An accessor key names the member it reads, its code_read_slot row. A field reached
            // under several parents is filled once per occurrence, the same way each time.
            dsl.select(f.TYPE_NAME, f.FIELD_NAME, k.READ, k.ARITY, a.SLOT_METHOD_NAME)
                .from(k)
                .join(o).on(o.GRAPH_NAME.eq(k.GRAPH_NAME), o.COORDINATE.eq(k.COORDINATE))
                .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .leftJoin(a).on(a.GRAPH_NAME.eq(k.GRAPH_NAME), a.COORDINATE.eq(k.COORDINATE))
                .where(k.GRAPH_NAME.eq(graph.handle().graphName()))
                .andNotExists(selectOne().from(tt)
                    .where(tt.GRAPH_NAME.eq(f.GRAPH_NAME), tt.TYPE_NAME.eq(f.TYPE_NAME)))
                .andNotExists(selectOne().from(ns)
                    .where(ns.GRAPH_NAME.eq(o.GRAPH_NAME), ns.COORDINATE.eq(o.PARENT_COORDINATE)))
                .andNotExists(selectOne().from(p)
                    .where(p.GRAPH_NAME.eq(k.GRAPH_NAME), p.COORDINATE.eq(k.COORDINATE), p.KIND.eq("SERVICE")))
                // Under a query root @routine read, the store's alone, as the type-level filter below
                // says; here per occurrence, for a payload type a producer the walk classifies returns too.
                // The example's query root is Query.
                .andNotExists(selectOne().from(p)
                    .where(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.PARENT_COORDINATE),
                        p.KIND.eq("ROUTINE"), p.COORDINATE.like("Query.%")))
                .fetch()
                .forEach(r -> rows.merge(r.value1() + "." + r.value2(),
                    r.value3() + " " + r.value4() + (r.value5() == null ? "" : " " + r.value5()),
                    (x, y) -> x.equals(y) ? x : x + " | " + y));
            return rows;
        });
        // The payload of a query root @routine read is the store's whole, the walk classifying
        // neither the read nor the type it returns, so its data field's lift is the store's alone.
        stored.keySet().removeIf(coordinate ->
            !schema.types().containsKey(coordinate.substring(0, coordinate.indexOf('.'))));
        // A child over participants on tables of their own is the store's whole, the walk lifting
        // no key for it, so its source key is the store's alone.
        stored.keySet().removeIf(coordinate -> {
            int dot = coordinate.indexOf('.');
            return schema.field(coordinate.substring(0, dot), coordinate.substring(dot + 1))
                instanceof no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField;
        });
        assertThat(walked).as("the classifier lifts keys off a held object at this many fields")
            .hasSizeGreaterThanOrEqualTo(30);
        var onlyWalked = new TreeMap<>(walked);
        onlyWalked.keySet().removeAll(stored.keySet());
        var agreed = new TreeMap<>(walked);
        agreed.keySet().retainAll(stored.keySet());
        assertThat(stored).as("the store takes keys nowhere the classifier does not")
            .containsOnlyKeys(agreed.keySet());
        assertThat(agreed.entrySet()).as("and the same way, field by field, where both do")
            .allMatch(e -> e.getValue().equals(stored.get(e.getKey())));
        assertThat(onlyWalked.keySet()).as("no field the classifier lifts keys at goes unfilled in"
            + " the store").isEmpty();
    }


    private static Map<String, String> walked(GraphitronSchema schema) {
        var out = new TreeMap<String, String>();
        for (var f : schema.fields().values()) {
            if (!(f instanceof ChildField cf)
                || !(schema.types().get(cf.parentTypeName()) instanceof GraphitronType.ResultType)) {
                continue;
            }
            KeyLift lift = switch (cf) {
                case ChildField.BatchedTableField b -> b.sourceShape() == SourceShape.Record ? b.lift() : null;
                case ChildField.BatchedPivotField p -> p.lift();
                default -> null;
            };
            if (lift == null) {
                continue;
            }
            out.put(cf.parentTypeName() + "." + cf.name(), switch (lift) {
                case KeyLift.FkColumns x -> "COLUMNS ONE";
                case KeyLift.ProducedRecords x -> "COLUMNS " + x.arity();
                case KeyLift.Accessor x -> "ACCESSOR " + x.arity() + " " + x.accessor().methodName();
            });
        }
        return out;
    }
}
