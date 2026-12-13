package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

import no.sikt.graphitron.model.rules.RuleText;

import java.util.Collection;
import java.util.List;

import org.jooq.Field;

import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROW_KEY;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.select;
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
 * <p>It then states each table's row key, {@code sql_row_key}: the primary key, else of the unique keys
 * identifying a row the first in the generated model's enumeration, {@code sql_constraint.key_position},
 * then the first by name, so every rule picking one key that identifies a table's rows joins the table
 * instead of ranking its keys again.
 *
 * <p>Runs as a stage of the catalog gatherer after {@link ReferentialReaches}, over the constraints and
 * columns it has just merged, and writes the column and the row keys of the sources a reading opened
 * where they differ from what it holds, so a key whose answer did not change is not written: it reads
 * no graph, so two graphs sharing a store get the same values from the same tables.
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
        // A row key naming a key whose answer turns is let go first, the foreign key carrying the answer.
        var rk = SQL_ROW_KEY;
        dsl.deleteFrom(rk)
            .where(row(rk.SOURCE_NAME, rk.TABLE_SCHEMA, rk.TABLE_NAME, rk.CONSTRAINT_NAME).in(
                select(k.SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME, k.CONSTRAINT_NAME).from(k)
                    .where(k.SOURCE_NAME.in(sources))
                    .and(k.IDENTIFIES_ROW.isDistinctFrom(identifies))))
            .execute();
        dsl.update(k)
            .set(k.IDENTIFIES_ROW, identifies)
            .where(k.SOURCE_NAME.in(sources))
            .and(k.IDENTIFIES_ROW.isDistinctFrom(identifies))
            .execute();
        rowKeys(dsl, sources);
    }

    private static final List<Field<?>> KEY = List.copyOf(SQL_ROW_KEY.getPrimaryKey().getFields());

    private static final List<Field<?>> COLUMNS = List.of(SQL_ROW_KEY.SOURCE_NAME, SQL_ROW_KEY.TABLE_SCHEMA,
        SQL_ROW_KEY.TABLE_NAME, SQL_ROW_KEY.CONSTRAINT_NAME);

    /** Each table's row key: the identifying key no other identifying key of its table ranks before. */
    private static void rowKeys(DSLContext dsl, Collection<String> sources) {
        var tk = SQL_CONSTRAINT.as("tk");
        var bk = SQL_CONSTRAINT.as("bk");
        var last = inline(Integer.MAX_VALUE);
        RuleText.fill(dsl, SQL_ROW_KEY, KEY, COLUMNS, dsl
            .select(tk.SOURCE_NAME, tk.TABLE_SCHEMA, tk.TABLE_NAME, tk.CONSTRAINT_NAME)
            .from(tk)
            .where(tk.SOURCE_NAME.in(sources), tk.IDENTIFIES_ROW.isTrue())
            .andNotExists(selectOne().from(bk)
                .where(bk.SOURCE_NAME.eq(tk.SOURCE_NAME), bk.TABLE_SCHEMA.eq(tk.TABLE_SCHEMA),
                    bk.TABLE_NAME.eq(tk.TABLE_NAME), bk.IDENTIFIES_ROW.isTrue(),
                    bk.CONSTRAINT_NAME.ne(tk.CONSTRAINT_NAME))
                // The primary key before any unique key, then the generator's enumeration, then the name.
                .and(bk.CONSTRAINT_TYPE.eq(inline("PRIMARY KEY")).and(tk.CONSTRAINT_TYPE.ne(inline("PRIMARY KEY")))
                    .or(bk.CONSTRAINT_TYPE.eq(tk.CONSTRAINT_TYPE).and(
                        coalesce(bk.KEY_POSITION, last).lt(coalesce(tk.KEY_POSITION, last))
                            .or(coalesce(bk.KEY_POSITION, last).eq(coalesce(tk.KEY_POSITION, last))
                                .and(bk.CONSTRAINT_NAME.lt(tk.CONSTRAINT_NAME))))))));
        RuleText.prune(dsl, SQL_ROW_KEY, KEY, SQL_ROW_KEY.SOURCE_NAME.in(sources));
        RuleText.merge(dsl, SQL_ROW_KEY, KEY, KEY, COLUMNS);
    }
}
