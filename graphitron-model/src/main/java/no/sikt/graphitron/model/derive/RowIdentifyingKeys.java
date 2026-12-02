package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

import java.util.Collection;

import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * The capture-cadence writer of {@code sql_constraint.identifies_row}: whether a key identifies a row
 * of its table, the primary key always, a unique key where none of its columns admits {@code NULL},
 * and a foreign key never asked.
 *
 * <p>Whether a key identifies a row is a function of the catalog alone, so it is stated once here, on
 * the key, and an order's completion and a looked-up child's keys read the column instead of testing
 * every key's columns for {@code NULL} inline. Capture writes each key without it; this anchors it.
 *
 * <p>Runs as a stage of the catalog gatherer after {@link ReferentialReaches}, over the constraints and
 * columns it has just merged, and writes the column for the keys of the sources a reading opened where
 * it differs from what it holds, so a key whose answer did not change is not written: it reads no
 * graph, so two graphs sharing a store get the same values from the same tables.
 */
public final class RowIdentifyingKeys {

    private RowIdentifyingKeys() {}

    /** Writes whether each key of {@code sources} identifies a row, where that changed; see the class javadoc. */
    public static void derive(DSLContext dsl, Collection<String> sources) {
        var k = SQL_CONSTRAINT;
        var kc = SQL_CONSTRAINT_COLUMN.as("kc");
        var col = SQL_COLUMN.as("col");
        var nullable = selectOne().from(kc)
            .join(col).on(col.SOURCE_NAME.eq(kc.SOURCE_NAME), col.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                col.TABLE_NAME.eq(kc.TABLE_NAME), col.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(kc.SOURCE_NAME.eq(k.SOURCE_NAME), kc.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                kc.TABLE_NAME.eq(k.TABLE_NAME), kc.CONSTRAINT_NAME.eq(k.CONSTRAINT_NAME), col.NULLABLE.isTrue());
        var identifies = when(k.CONSTRAINT_TYPE.eq(inline("PRIMARY KEY")), inline(true))
            .when(k.CONSTRAINT_TYPE.eq(inline("UNIQUE")), notExists(nullable))
            .else_(castNull(Boolean.class));
        dsl.update(k)
            .set(k.IDENTIFIES_ROW, identifies)
            .where(k.SOURCE_NAME.in(sources))
            .and(k.IDENTIFIES_ROW.isDistinctFrom(identifies))
            .execute();
    }
}
