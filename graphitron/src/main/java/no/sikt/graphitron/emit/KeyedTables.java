package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import org.jooq.Field;
import org.jooq.Records;

import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

/**
 * A table as the emitters' queries read it off the catalog: its generated classes ({@link Table}), the
 * columns of its primary key in key order ({@link KeyColumn}, read by {@link #primaryKey}), and a
 * column a step joins on ({@link Column}).
 */
public final class KeyedTables {

    private KeyedTables() {}

    /** One column of a table's primary key, in key order. */
    public record KeyColumn(String sqlName, String javaName, String bindingType, String databaseType) {
        public KeyColumn {
            Objects.requireNonNull(sqlName, "sqlName");
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }

        /** The column as a keyed derived table binds its cells and joins on it. */
        public ColumnRef columnRef() {
            return new ColumnRef(sqlName, javaName, bindingType, databaseType);
        }
    }

    /**
     * A table: its generated class, the constants class and field it is read through, and its record
     * class.
     */
    public record Table(String sqlName, String tableClassName, String constantsClassName,
                        String javaFieldName, String recordClassName) {
        public Table {
            Objects.requireNonNull(tableClassName, "tableClassName");
            Objects.requireNonNull(constantsClassName, "constantsClassName");
            Objects.requireNonNull(javaFieldName, "javaFieldName");
        }
    }

    /** A column a step joins on: its SQL name, its generated field name and its bound Java type. */
    public record Column(String sqlName, String javaName, String bindingType) {
        public Column {
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }
    }

    /** The table's primary key, in key order. */
    static Field<List<KeyColumn>> primaryKey(Field<String> source, Field<String> schema, Field<String> table) {
        var k = SQL_CONSTRAINT;
        var kc = SQL_CONSTRAINT_COLUMN;
        var c = SQL_COLUMN;
        return multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(k)
                .join(kc).on(kc.SOURCE_NAME.eq(k.SOURCE_NAME), kc.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                    kc.TABLE_NAME.eq(k.TABLE_NAME), kc.CONSTRAINT_NAME.eq(k.CONSTRAINT_NAME))
                .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .where(k.SOURCE_NAME.eq(source), k.TABLE_SCHEMA.eq(schema), k.TABLE_NAME.eq(table),
                    k.CONSTRAINT_TYPE.eq("PRIMARY KEY"))
                .orderBy(kc.POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(KeyColumn::new)));
    }
}
