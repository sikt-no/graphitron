package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN_SPELLING;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The capture-cadence writer of {@code sql_column_spelling}: which columns of a table a written
 * name reaches, folded by case, the SQL name before the generated jOOQ one.
 *
 * <p>Which column a name means is a function of the catalog alone, so it is stated once here and the
 * rules that ask it join on the folded spelling instead of counting {@code sql_column} inline. A
 * spelling reaches every column whose SQL name it is; where no column of the table carries it as its
 * SQL name, it reaches every column whose generated name it is. The reach, how many columns that is,
 * is carried on each row, so a resolution (one) and an ambiguity (more) are read off the same rows
 * and a spelling no column answers is simply absent.
 *
 * <p>Runs as a stage of the catalog gatherer after {@link NameMatchedKeys}, over the columns it has
 * just merged, and stages, prunes and merges the spellings of the sources a reading opened on that
 * class's terms: a spelling reaches columns of its own table only, it reads no graph, no directive
 * and no derivation, so two graphs sharing a store get the same rows from the same tables, and a
 * spelling that did not change is not written.
 */
public final class ColumnSpellings {

    private ColumnSpellings() {}

    private static final List<Field<?>> KEY = new ArrayList<>(SQL_COLUMN_SPELLING.getPrimaryKey().getFields());

    /** The columns staged, in the order both arms select them. */
    private static final List<Field<?>> COLUMNS = List.of(SQL_COLUMN_SPELLING.SOURCE_NAME,
        SQL_COLUMN_SPELLING.TABLE_SCHEMA, SQL_COLUMN_SPELLING.TABLE_NAME, SQL_COLUMN_SPELLING.SPELLING_UPPER,
        SQL_COLUMN_SPELLING.COLUMN_NAME, SQL_COLUMN_SPELLING.MATCHED_BY, SQL_COLUMN_SPELLING.REACH);

    /** Makes the column spellings of {@code sources} what their catalog now says; see the class javadoc. */
    public static void derive(DSLContext dsl, Collection<String> sources) {
        var c = SQL_COLUMN.as("c");
        var m = SQL_COLUMN.as("m");
        var o = SQL_COLUMN.as("o");

        // By SQL name: every column, under its own folded name. The reach counts the columns of the
        // table folding to the same name, which is above one only where quoted names differ by case.
        var bySqlName = select(c.SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME_UPPER,
                    c.COLUMN_NAME, inline("SQL_NAME"),
                    field(select(count()).from(m)
                        .where(m.SOURCE_NAME.eq(c.SOURCE_NAME))
                        .and(m.TABLE_SCHEMA.eq(c.TABLE_SCHEMA))
                        .and(m.TABLE_NAME.eq(c.TABLE_NAME))
                        .and(m.COLUMN_NAME_UPPER.eq(c.COLUMN_NAME_UPPER))))
                .from(c)
                .where(c.SOURCE_NAME.in(sources));

        // By generated name: only where no column of the table carries the spelling as its SQL
        // name, which also drops the common case of a generated name that is the SQL name folded.
        var byJooqName = select(c.SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.JOOQ_NAME_UPPER,
                    c.COLUMN_NAME, inline("JOOQ_NAME"),
                    field(select(count()).from(m)
                        .where(m.SOURCE_NAME.eq(c.SOURCE_NAME))
                        .and(m.TABLE_SCHEMA.eq(c.TABLE_SCHEMA))
                        .and(m.TABLE_NAME.eq(c.TABLE_NAME))
                        .and(m.JOOQ_NAME_UPPER.eq(c.JOOQ_NAME_UPPER))))
                .from(c)
                .where(c.SOURCE_NAME.in(sources))
                .and(notExists(selectOne().from(o)
                    .where(o.SOURCE_NAME.eq(c.SOURCE_NAME))
                    .and(o.TABLE_SCHEMA.eq(c.TABLE_SCHEMA))
                    .and(o.TABLE_NAME.eq(c.TABLE_NAME))
                    .and(o.COLUMN_NAME_UPPER.eq(c.JOOQ_NAME_UPPER))));
        RuleText.fill(dsl, SQL_COLUMN_SPELLING, KEY, COLUMNS, bySqlName.unionAll(byJooqName));
        RuleText.prune(dsl, SQL_COLUMN_SPELLING, KEY, SQL_COLUMN_SPELLING.SOURCE_NAME.in(sources));
        RuleText.merge(dsl, SQL_COLUMN_SPELLING, KEY, KEY, COLUMNS);
    }
}
