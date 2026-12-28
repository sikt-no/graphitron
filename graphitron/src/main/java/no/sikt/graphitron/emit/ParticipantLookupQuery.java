package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;

import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;

/**
 * The participant lookup's query: for every joined-table participant and base table it specialises,
 * as {@code graphitron_participant_detail_join} states it, the participant's own table, the key its
 * rows are looked up by, each key column beside the base column it is filled from, and the names of
 * the participant's fields read off the base row of a page under that base.
 *
 * <p>The key is the join's {@code key_constraint}, the primary or unique key of the participant's
 * table the join's foreign key covers, in key order. A key column is one of the foreign key's
 * columns, since the foreign key covers the key, and the foreign key pairs it with the column of the
 * base it references, which a page of the base holds: so the lookup reads each key position off the
 * page row, whatever produced the page. The page-resident names are what the page row of this base
 * answers for the participant, {@code graphitron_occurrence_page_resident}'s, by field name, which the
 * lookup leaves out.
 */
public final class ParticipantLookupQuery {

    private ParticipantLookupQuery() {}

    /**
     * One column of the key a participant row is looked up by, in key order: the participant table's
     * column, which the lookup binds and joins on, and the base column the join's foreign key pairs it
     * with, which the key's value is read off the page row by.
     */
    public record KeyColumn(ColumnRef column, ColumnRef baseColumn) {
        public KeyColumn {
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(baseColumn, "baseColumn");
        }
    }

    /**
     * One participant on one base: its type, the base table and its own table, the name of the key
     * it is looked up by and that key's columns, and the names of its fields read off the page row
     * under this base, in name order.
     */
    public record Row(String participantType, KeyedTables.Table base, KeyedTables.Table detail, String keyConstraint,
                      List<KeyColumn> key, List<String> pageResidentFieldNames) {
        public Row {
            Objects.requireNonNull(participantType, "participantType");
            Objects.requireNonNull(base, "base");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(keyConstraint, "keyConstraint");
            key = List.copyOf(key);
            pageResidentFieldNames = List.copyOf(pageResidentFieldNames);
        }
    }

    /** The graph's joined-table participants, one row per participant and base, by type then base. */
    public static List<Row> read(StoreHandle store) {
        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        var bt = SQL_TABLE.as("base_table");
        var bs = SQL_SCHEMA.as("base_table_schema");
        var dt = SQL_TABLE.as("detail_table");
        var ds = SQL_SCHEMA.as("detail_table_schema");
        return store.dsl()
            .select(j.PARTICIPANT_TYPE, j.KEY_CONSTRAINT,
                bt.TABLE_NAME, bt.CLASS_FQN, bs.TABLES_CLASS_FQN, bt.JOOQ_NAME, bt.RECORD_CLASS_FQN,
                dt.TABLE_NAME, dt.CLASS_FQN, ds.TABLES_CLASS_FQN, dt.JOOQ_NAME, dt.RECORD_CLASS_FQN,
                key(j), pageResident(j))
            .from(j)
            .join(bt).on(bt.SOURCE_NAME.eq(j.BASE_SOURCE_NAME), bt.TABLE_SCHEMA.eq(j.BASE_SCHEMA),
                bt.TABLE_NAME.eq(j.BASE_TABLE))
            .join(bs).on(bs.SOURCE_NAME.eq(bt.SOURCE_NAME), bs.TABLE_SCHEMA.eq(bt.TABLE_SCHEMA))
            .join(dt).on(dt.SOURCE_NAME.eq(j.DETAIL_SOURCE_NAME), dt.TABLE_SCHEMA.eq(j.DETAIL_SCHEMA),
                dt.TABLE_NAME.eq(j.DETAIL_TABLE))
            .join(ds).on(ds.SOURCE_NAME.eq(dt.SOURCE_NAME), ds.TABLE_SCHEMA.eq(dt.TABLE_SCHEMA))
            .where(j.GRAPH_NAME.eq(store.graphName()))
            .orderBy(j.PARTICIPANT_TYPE, j.BASE_SOURCE_NAME, j.BASE_SCHEMA, j.BASE_TABLE)
            .fetch(rec -> new Row(rec.value1(),
                new KeyedTables.Table(rec.value3(), rec.value4(), rec.value5(), rec.value6(), rec.value7()),
                new KeyedTables.Table(rec.value8(), rec.value9(), rec.value10(), rec.value11(), rec.value12()),
                rec.value2(), rec.value13(), rec.value14()));
    }

    /**
     * The join's key, in key order: each column of {@code key_constraint}, the same column among the
     * foreign key's, the base column the foreign key references at that position, and both columns'
     * bindings.
     */
    private static Field<List<KeyColumn>> key(no.sikt.graphitron.model.tables.GraphitronParticipantDetailJoin j) {
        var kc = SQL_CONSTRAINT_COLUMN.as("key_column");
        var fc = SQL_CONSTRAINT_COLUMN.as("join_column");
        var rc = SQL_REFERENTIAL_CONSTRAINT_COLUMN;
        var bc = SQL_CONSTRAINT_COLUMN.as("referenced_column");
        var c = SQL_COLUMN.as("detail_column");
        var b = SQL_COLUMN.as("base_column");
        return multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                b.COLUMN_NAME, b.JOOQ_NAME, b.BINDING_TYPE, b.DATABASE_TYPE)
                .from(kc)
                .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                // The key column among the foreign key's, which the foreign key's columns cover.
                .join(fc).on(fc.SOURCE_NAME.eq(j.CONSTRAINT_SOURCE_NAME), fc.TABLE_SCHEMA.eq(j.CONSTRAINT_SCHEMA),
                    fc.TABLE_NAME.eq(j.CONSTRAINT_TABLE), fc.CONSTRAINT_NAME.eq(j.CONSTRAINT_NAME),
                    fc.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .join(rc).on(rc.SOURCE_NAME.eq(fc.SOURCE_NAME), rc.TABLE_SCHEMA.eq(fc.TABLE_SCHEMA),
                    rc.TABLE_NAME.eq(fc.TABLE_NAME), rc.CONSTRAINT_NAME.eq(fc.CONSTRAINT_NAME),
                    rc.POSITION.eq(fc.POSITION))
                .join(bc).on(bc.SOURCE_NAME.eq(rc.REFERENCED_SOURCE_NAME), bc.TABLE_SCHEMA.eq(rc.REFERENCED_SCHEMA),
                    bc.TABLE_NAME.eq(rc.REFERENCED_TABLE), bc.CONSTRAINT_NAME.eq(rc.REFERENCED_CONSTRAINT_NAME),
                    bc.POSITION.eq(rc.REFERENCED_POSITION))
                .join(b).on(b.SOURCE_NAME.eq(bc.SOURCE_NAME), b.TABLE_SCHEMA.eq(bc.TABLE_SCHEMA),
                    b.TABLE_NAME.eq(bc.TABLE_NAME), b.COLUMN_NAME.eq(bc.COLUMN_NAME))
                .where(kc.SOURCE_NAME.eq(j.KEY_SOURCE_NAME), kc.TABLE_SCHEMA.eq(j.KEY_SCHEMA),
                    kc.TABLE_NAME.eq(j.KEY_TABLE), kc.CONSTRAINT_NAME.eq(j.KEY_CONSTRAINT))
                .orderBy(kc.POSITION))
            .convertFrom(rs -> rs.map(r -> new KeyColumn(
                new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8()))));
    }

    /** The names of the participant's fields read off the page row under this base, in name order. */
    private static Field<List<String>> pageResident(no.sikt.graphitron.model.tables.GraphitronParticipantDetailJoin j) {
        var pr = GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        return multiset(
            selectDistinct(f.FIELD_NAME)
                .from(pr)
                .join(o).on(o.GRAPH_NAME.eq(pr.GRAPH_NAME), o.COORDINATE.eq(pr.COORDINATE))
                .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .where(pr.GRAPH_NAME.eq(j.GRAPH_NAME), pr.PARTICIPANT_TYPE.eq(j.PARTICIPANT_TYPE),
                    pr.BASE_SOURCE_NAME.eq(j.BASE_SOURCE_NAME), pr.BASE_SCHEMA.eq(j.BASE_SCHEMA),
                    pr.BASE_TABLE.eq(j.BASE_TABLE))
                .orderBy(f.FIELD_NAME))
            .convertFrom(rs -> rs.map(r -> r.value1()));
    }
}
