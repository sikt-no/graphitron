package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.tables.GraphitronResult;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_PIVOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * Fills {@code graphitron_result} and its subtypes: the closure of a result flowing down from the
 * producer that made it, through the readers that hand it on, marked and swept.
 *
 * <p>{@code graphitron_result_rule} is one round of it, and this merges the round until it changes
 * nothing. A view cannot state the fixpoint, and H2 evaluates a recursive view again for every row
 * joined to it and does not deduplicate. The rule steps only from rows marked with the reading's own
 * instant, {@code store_graph.last_captured}, so a result only an earlier reading reached hands nothing
 * on. A row this reading reaches again keeps its key and only takes the new mark, so a reference into
 * it holds across captures; the sweep at the end removes what this reading did not reach.
 */
public final class Results {

    private Results() {}

    /** Far more rounds than any nesting is deep; reaching it means the rule stopped converging. */
    private static final int ROUND_LIMIT = 1000;

    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        for (int round = 0; round(dsl, graph, touchedAt) > 0; round++) {
            if (round == ROUND_LIMIT) {
                throw new IllegalStateException("graphitron_result did not converge for " + graph
                    + " in " + ROUND_LIMIT + " rounds");
            }
        }
        classes(dsl, graph, touchedAt);
        sweep(dsl, graph, touchedAt);
    }

    /**
     * Merges one round of the rule, the supertype before the subtypes keyed into it, and answers how
     * many rows it added or marked. A row this reading already marked changes nothing, which is what
     * lets the count reach zero.
     */
    private static int round(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var result = GRAPHITRON_RESULT;
        var table = GRAPHITRON_RESULT_TABLE;
        var pivot = GRAPHITRON_RESULT_PIVOT;
        var rule = RuleText.table("graphitron", "fetchers", "graphitron_result_rule", graph).as("r");
        Field<String> ruleGraphName = field(name("r", "GRAPH_NAME"), String.class);
        Field<String> rulePivotFieldName = field(name("r", "PIVOT_FIELD_NAME"), String.class);
        Field<String> rulePivotTypeName = field(name("r", "PIVOT_TYPE_NAME"), String.class);
        Field<String> ruleShape = field(name("r", "SHAPE"), String.class);
        Field<String> ruleTableName = field(name("r", "TABLE_NAME"), String.class);
        Field<String> ruleTableSchema = field(name("r", "TABLE_SCHEMA"), String.class);
        Field<String> ruleTableSourceName = field(name("r", "TABLE_SOURCE_NAME"), String.class);
        Field<String> ruleTypeName = field(name("r", "TYPE_NAME"), String.class);

        var supertypes = dsl.selectDistinct(ruleGraphName, ruleTypeName, ruleShape)
            .from(rule).where(ruleGraphName.eq(graph)).asTable("s");
        var mark = val(touchedAt, result.TOUCHED_AT);
        int changed = dsl.mergeInto(result)
            .using(supertypes)
            .on(result.GRAPH_NAME.eq(supertypes.field(ruleGraphName))
                .and(result.TYPE_NAME.eq(supertypes.field(ruleTypeName)))
                .and(result.SHAPE.eq(supertypes.field(ruleShape))))
            .whenMatchedAnd(result.TOUCHED_AT.ne(mark)).thenUpdate().set(result.TOUCHED_AT, mark)
            .whenNotMatchedThenInsert(result.GRAPH_NAME, result.TYPE_NAME, result.SHAPE, result.TOUCHED_AT)
            .values(supertypes.field(ruleGraphName), supertypes.field(ruleTypeName),
                supertypes.field(ruleShape), mark)
            .execute();

        var tables = dsl.selectDistinct(ruleGraphName, ruleTypeName, ruleShape,
                ruleTableSourceName, ruleTableSchema, ruleTableName)
            .from(rule).where(ruleGraphName.eq(graph))
            .and(ruleTableName.isNotNull())
            .and(supertypeMarked(result, ruleGraphName, ruleTypeName, ruleShape, touchedAt))
            .asTable("t");
        var tableMark = val(touchedAt, table.TOUCHED_AT);
        changed += dsl.mergeInto(table)
            .using(tables)
            .on(table.GRAPH_NAME.eq(tables.field(ruleGraphName))
                .and(table.TYPE_NAME.eq(tables.field(ruleTypeName)))
                .and(table.TABLE_SOURCE_NAME.eq(tables.field(ruleTableSourceName)))
                .and(table.TABLE_SCHEMA.eq(tables.field(ruleTableSchema)))
                .and(table.TABLE_NAME.eq(tables.field(ruleTableName))))
            .whenMatchedAnd(table.TOUCHED_AT.ne(tableMark)).thenUpdate().set(table.TOUCHED_AT, tableMark)
            .whenNotMatchedThenInsert(table.GRAPH_NAME, table.TYPE_NAME, table.SHAPE,
                table.TABLE_SOURCE_NAME, table.TABLE_SCHEMA, table.TABLE_NAME, table.TOUCHED_AT)
            .values(tables.field(ruleGraphName), tables.field(ruleTypeName),
                tables.field(ruleShape), tables.field(ruleTableSourceName),
                tables.field(ruleTableSchema), tables.field(ruleTableName), tableMark)
            .execute();

        var pivots = dsl.selectDistinct(ruleGraphName, ruleTypeName, ruleShape,
                rulePivotTypeName, rulePivotFieldName)
            .from(rule).where(ruleGraphName.eq(graph))
            .and(rulePivotFieldName.isNotNull())
            .and(supertypeMarked(result, ruleGraphName, ruleTypeName, ruleShape, touchedAt))
            .asTable("p");
        var pivotMark = val(touchedAt, pivot.TOUCHED_AT);
        changed += dsl.mergeInto(pivot)
            .using(pivots)
            .on(pivot.GRAPH_NAME.eq(pivots.field(ruleGraphName))
                .and(pivot.TYPE_NAME.eq(pivots.field(ruleTypeName)))
                .and(pivot.PIVOT_TYPE_NAME.eq(pivots.field(rulePivotTypeName)))
                .and(pivot.PIVOT_FIELD_NAME.eq(pivots.field(rulePivotFieldName))))
            .whenMatchedAnd(pivot.TOUCHED_AT.ne(pivotMark)).thenUpdate().set(pivot.TOUCHED_AT, pivotMark)
            .whenNotMatchedThenInsert(pivot.GRAPH_NAME, pivot.TYPE_NAME, pivot.SHAPE,
                pivot.PIVOT_TYPE_NAME, pivot.PIVOT_FIELD_NAME, pivot.TOUCHED_AT)
            .values(pivots.field(ruleGraphName), pivots.field(ruleTypeName),
                pivots.field(ruleShape), pivots.field(rulePivotTypeName),
                pivots.field(rulePivotFieldName), pivotMark)
            .execute();
        return changed;
    }

    /** The class an object result is an instance of, where a class backs the type. */
    private static void classes(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var result = GRAPHITRON_RESULT;
        var cls = GRAPHITRON_RESULT_CLASS;
        var backing = GRAPHITRON_TYPE_BACKING;
        var source = dsl.selectDistinct(result.GRAPH_NAME, result.TYPE_NAME, result.SHAPE,
                backing.CLASS_NAME)
            .from(result)
            .join(backing)
            .on(backing.GRAPH_NAME.eq(result.GRAPH_NAME))
            .and(backing.TYPE_NAME.eq(result.TYPE_NAME))
            .where(result.GRAPH_NAME.eq(graph))
            .and(result.TOUCHED_AT.eq(touchedAt))
            .and(result.SHAPE.eq(inline("OBJECT")))
            .and(backing.DECLARED_VIA.in("PRODUCER", "ACCESSOR"))
            .asTable("c");
        var mark = val(touchedAt, cls.TOUCHED_AT);
        dsl.mergeInto(cls)
            .using(source)
            .on(cls.GRAPH_NAME.eq(source.field(result.GRAPH_NAME))
                .and(cls.TYPE_NAME.eq(source.field(result.TYPE_NAME)))
                .and(cls.CLASS_NAME.eq(source.field(backing.CLASS_NAME))))
            .whenMatchedThenUpdate().set(cls.TOUCHED_AT, mark)
            .whenNotMatchedThenInsert(cls.GRAPH_NAME, cls.TYPE_NAME, cls.SHAPE, cls.CLASS_NAME,
                cls.TOUCHED_AT)
            .values(source.field(result.GRAPH_NAME), source.field(result.TYPE_NAME),
                source.field(result.SHAPE), source.field(backing.CLASS_NAME), mark)
            .execute();
    }

    /** The rows this reading did not reach, the subtypes before the results they key into. */
    private static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var table = GRAPHITRON_RESULT_TABLE;
        dsl.deleteFrom(table).where(table.GRAPH_NAME.eq(graph)).and(table.TOUCHED_AT.ne(touchedAt))
            .execute();
        var pivot = GRAPHITRON_RESULT_PIVOT;
        dsl.deleteFrom(pivot).where(pivot.GRAPH_NAME.eq(graph)).and(pivot.TOUCHED_AT.ne(touchedAt))
            .execute();
        var cls = GRAPHITRON_RESULT_CLASS;
        dsl.deleteFrom(cls).where(cls.GRAPH_NAME.eq(graph)).and(cls.TOUCHED_AT.ne(touchedAt))
            .execute();
        var result = GRAPHITRON_RESULT;
        dsl.deleteFrom(result).where(result.GRAPH_NAME.eq(graph)).and(result.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /**
     * The supertype row a subtype row keys into, marked by this reading. Each statement of a round
     * evaluates the rule again, so a subtype merge sees a step from rows the supertype merge has just
     * marked; those wait for the next round, which marks their supertype first.
     */
    private static Condition supertypeMarked(GraphitronResult result, Field<String> graph,
            Field<String> type, Field<String> shape, LocalDateTime touchedAt) {
        return exists(selectOne().from(result)
            .where(result.GRAPH_NAME.eq(graph))
            .and(result.TYPE_NAME.eq(type))
            .and(result.SHAPE.eq(shape))
            .and(result.TOUCHED_AT.eq(touchedAt)));
    }
}
