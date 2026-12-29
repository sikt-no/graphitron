package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.ProjectionQuery.TableKey;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PIVOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PIVOT_SLOT;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

/**
 * What each {@code @pivot} reads: the columns its arguments name on the table its path reaches, and
 * the slots its type declares. Read by the unit its field's own query projects through
 * ({@link PivotUnitEmitter}) and by a projection rendering it inline ({@link ProjectionQuery}).
 */
public final class PivotQuery {

    private PivotQuery() {}

    /**
     * One {@code @pivot} occurrence: the type declaring its field and the field, the table its path
     * lands on with that table's generated class, the jOOQ name of the column whose values its slots
     * hold with the class it binds to and the one jOOQ exchanges with the database, the jOOQ name of the
     * column a slot's token is compared with, and its slots in the order their fields are declared.
     */
    public record Pivot(String declaringType, String field, TableKey table, String tableClassName, String value,
                        String valueType, String valueDatabaseType, String on, List<Slot> slots) {
        public Pivot {
            Objects.requireNonNull(declaringType, "declaringType");
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(tableClassName, "tableClassName");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(valueType, "valueType");
            Objects.requireNonNull(valueDatabaseType, "valueDatabaseType");
            Objects.requireNonNull(on, "on");
            slots = List.copyOf(slots);
        }
    }

    /** One slot of a pivot: its field's name, the name its reader reads it by and the token picking its rows. */
    public record Slot(String field, String readName, String token) {
        public Slot {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(readName, "readName");
            Objects.requireNonNull(token, "token");
        }
    }

    /** The graph's pivots, by the coordinate of their occurrence, in its order. */
    public static Map<String, Pivot> read(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PIVOT;
        var s = GRAPHITRON_OCCURRENCE_PIVOT_SLOT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var slots = new LinkedHashMap<String, List<Slot>>();
        store.dsl()
            .select(s.PIVOT_COORDINATE, f.FIELD_NAME, f.BOUND_NAME, s.TOKEN)
            .from(s)
            .join(o).on(o.GRAPH_NAME.eq(s.GRAPH_NAME), o.COORDINATE.eq(s.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .orderBy(s.PIVOT_COORDINATE, f.ORDINAL)
            .forEach(r -> slots.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new Slot(r.value2(), r.value3(), r.value4())));
        var t = SQL_TABLE;
        var value = SQL_COLUMN.as("value_column");
        var on = SQL_COLUMN.as("on_column");
        var pivots = new LinkedHashMap<String, Pivot>();
        store.dsl()
            .select(p.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, p.TABLE_SOURCE_NAME, p.TABLE_SCHEMA, p.TABLE_NAME,
                t.CLASS_FQN, value.JOOQ_NAME, value.BINDING_TYPE, value.DATABASE_TYPE, on.JOOQ_NAME)
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(t).on(t.SOURCE_NAME.eq(p.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(p.TABLE_SCHEMA),
                t.TABLE_NAME.eq(p.TABLE_NAME))
            .join(value).on(value.SOURCE_NAME.eq(p.TABLE_SOURCE_NAME), value.TABLE_SCHEMA.eq(p.TABLE_SCHEMA),
                value.TABLE_NAME.eq(p.TABLE_NAME), value.COLUMN_NAME.eq(p.VALUE_COLUMN_NAME))
            .join(on).on(on.SOURCE_NAME.eq(p.TABLE_SOURCE_NAME), on.TABLE_SCHEMA.eq(p.TABLE_SCHEMA),
                on.TABLE_NAME.eq(p.TABLE_NAME), on.COLUMN_NAME.eq(p.ON_COLUMN_NAME))
            .where(p.GRAPH_NAME.eq(store.graphName()))
            .orderBy(p.COORDINATE)
            .forEach(r -> pivots.put(r.value1(), new Pivot(r.value2(), r.value3(),
                new TableKey(r.value4(), r.value5(), r.value6()), r.value7(), r.value8(), r.value9(), r.value10(),
                r.value11(), slots.getOrDefault(r.value1(), List.of()))));
        return pivots;
    }

    /** The graph's pivots, one per field carrying {@code @pivot}, however many occurrences it has. */
    public static List<Pivot> fields(StoreHandle store) {
        return read(store).values().stream().distinct().toList();
    }
}
