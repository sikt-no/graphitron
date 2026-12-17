package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_REACH;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The capture-cadence writer of {@code sql_referential_constraint_reach}: each way a foreign key is
 * ridden, and whether a row it leaves meets at most one row where it arrives.
 *
 * <p>Whether a hop along a key reaches one row is a function of the catalog alone, so it is stated
 * once here and the rules that ask it join on the key and the way they rode it instead of testing
 * the arriving columns against every key of the arriving table. A key ridden FORWARD arrives on the
 * columns of the key it references, BACKWARD on its own; either is to-one where those columns cover
 * every column of some primary or unique key of the table it arrives at. Beside it, whether those
 * columns cover the primary key itself: ridden backward, a key containing its own table's primary
 * key, the identity test a joined participant's join to its base asks.
 *
 * <p>Runs as a stage of the catalog gatherer after {@link ColumnSpellings}, over the constraints it
 * has just merged, and stages, prunes and merges the reaches of the sources a reading opened on that
 * class's terms: a key's reach reads the constraints of its own source and of the one it references,
 * which the same reading opened, and no graph, so two graphs sharing a store get the same rows from
 * the same tables, and a reach that did not change is not written.
 */
public final class ReferentialReaches {

    private ReferentialReaches() {}

    private static final List<Field<?>> KEY =
        new ArrayList<>(SQL_REFERENTIAL_CONSTRAINT_REACH.getPrimaryKey().getFields());

    /** The columns staged, in the order both arms select them. */
    private static final List<Field<?>> COLUMNS = List.of(SQL_REFERENTIAL_CONSTRAINT_REACH.SOURCE_NAME,
        SQL_REFERENTIAL_CONSTRAINT_REACH.TABLE_SCHEMA, SQL_REFERENTIAL_CONSTRAINT_REACH.TABLE_NAME,
        SQL_REFERENTIAL_CONSTRAINT_REACH.CONSTRAINT_NAME, SQL_REFERENTIAL_CONSTRAINT_REACH.DIRECTION,
        SQL_REFERENTIAL_CONSTRAINT_REACH.TO_ONE, SQL_REFERENTIAL_CONSTRAINT_REACH.HOLDS_PRIMARY_KEY);

    private static final List<String> KEYS = List.of("PRIMARY KEY", "UNIQUE");
    private static final List<String> PRIMARY = List.of("PRIMARY KEY");

    /** Makes the referential reaches of {@code sources} what their catalog now says; see the class javadoc. */
    public static void derive(DSLContext dsl, Collection<String> sources) {
        var r = SQL_REFERENTIAL_CONSTRAINT.as("r");
        var t = SQL_REFERENTIAL_CONSTRAINT_REACH;

        // FORWARD: arriving on the referenced table, on the columns of the key the foreign key names.
        var forward = select(r.SOURCE_NAME, r.TABLE_SCHEMA, r.TABLE_NAME, r.CONSTRAINT_NAME, inline("FORWARD"),
                field(covers(r.REFERENCED_SOURCE_NAME, r.REFERENCED_SCHEMA, r.REFERENCED_TABLE,
                    r.REFERENCED_CONSTRAINT_NAME, KEYS)),
                field(covers(r.REFERENCED_SOURCE_NAME, r.REFERENCED_SCHEMA, r.REFERENCED_TABLE,
                    r.REFERENCED_CONSTRAINT_NAME, PRIMARY)))
            .from(r)
            .where(r.SOURCE_NAME.in(sources));

        // BACKWARD: arriving on the declaring table, on the foreign key's own columns.
        var backward = select(r.SOURCE_NAME, r.TABLE_SCHEMA, r.TABLE_NAME, r.CONSTRAINT_NAME, inline("BACKWARD"),
                field(covers(r.SOURCE_NAME, r.TABLE_SCHEMA, r.TABLE_NAME, r.CONSTRAINT_NAME, KEYS)),
                field(covers(r.SOURCE_NAME, r.TABLE_SCHEMA, r.TABLE_NAME, r.CONSTRAINT_NAME, PRIMARY)))
            .from(r)
            .where(r.SOURCE_NAME.in(sources));

        RuleText.fill(dsl, t, KEY, COLUMNS, forward.unionAll(backward));
        RuleText.prune(dsl, t, KEY, t.SOURCE_NAME.in(sources));
        RuleText.merge(dsl, t, KEY, KEY, COLUMNS);
    }

    /**
     * Whether the columns of the arriving constraint cover every column of some key of the table it
     * is declared on, the table the hop arrives at, among the constraints of {@code types}.
     */
    private static Condition covers(Field<String> source, Field<String> schema, Field<String> table,
                                    Field<String> arriving, List<String> types) {
        var k = SQL_CONSTRAINT.as("k");
        var kc = SQL_CONSTRAINT_COLUMN.as("kc");
        var ac = SQL_CONSTRAINT_COLUMN.as("ac");
        return exists(selectOne().from(k)
            .where(k.SOURCE_NAME.eq(source), k.TABLE_SCHEMA.eq(schema), k.TABLE_NAME.eq(table),
                k.CONSTRAINT_TYPE.in(types))
            .and(notExists(selectOne().from(kc)
                .where(kc.SOURCE_NAME.eq(k.SOURCE_NAME), kc.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                    kc.TABLE_NAME.eq(k.TABLE_NAME), kc.CONSTRAINT_NAME.eq(k.CONSTRAINT_NAME))
                .and(notExists(selectOne().from(ac)
                    .where(ac.SOURCE_NAME.eq(source), ac.TABLE_SCHEMA.eq(schema), ac.TABLE_NAME.eq(table),
                        ac.CONSTRAINT_NAME.eq(arriving), ac.COLUMN_NAME.eq(kc.COLUMN_NAME)))))));
    }
}
