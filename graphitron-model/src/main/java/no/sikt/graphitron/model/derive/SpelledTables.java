package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_SPELLED_TABLE;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_spelled_table}: what every table name this graph
 * authors resolves to against the catalog census, once per distinct spelling.
 *
 * <p>The base of the stages resolving written references, and the first stage of the graphitron gatherer to
 * write a resolution rather than a transcription. Everything it reads is captured by the time it
 * runs: the spellings are the entry relations the document capture writes before the first stage,
 * and the catalog side is the jooq gatherer's, written before this gatherer starts.
 *
 * <p>The rule does not vary by site, which is why one relation answers for all of them:
 * {@code @table(name:)}, a {@code @reference} path element's table, its argument-site and
 * {@code @referenceFor} siblings, {@code @mutation}'s delete target and {@code @routine(name:)}
 * all name a table the same way. Each kind of site is read by a rule file of its own, a spelling
 * written at two kinds being one row the stage merges on its key. A spelling's entry carries the
 * namespace half and the name half beside the value, folded by the database, so both sides of both
 * comparisons are stored folded columns and the match is an equality an index can serve rather than
 * a fold computed per candidate row; a bare {@code @table}, which writes no entry, spells the type's
 * own name.
 *
 * <p>Ambiguity is rows and never a decline: a name two schemas both declare is two rows, and the
 * count beside each says how many, leaving the reading to the reader.
 */
public final class SpelledTables {

    private static final String STAGE = "spelled-tables";

    /** One rule per kind of site that spells a table. */
    private static final List<String> RULES = List.of(
        "graphitron_spelled_table_table_rule",
        "graphitron_spelled_table_mutation_rule",
        "graphitron_spelled_table_routine_rule",
        "graphitron_spelled_table_step_rule");

    private SpelledTables() {}

    /** Stages the graph's spelling partition, so a resolution a reading states again is not written. */
    public static void derive(DSLContext dsl, String graphName) {
        var t = GRAPHITRON_SPELLED_TABLE;
        var key = t.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(t.GRAPH_NAME, t.SPELLING, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA,
            t.TABLE_NAME, t.CANDIDATES);
        RuleText.fillMerging(dsl, t, key, columns, "graphitron", STAGE, RULES, graphName);
        RuleText.prune(dsl, t, key, noCondition(), graphName);
        RuleText.merge(dsl, t, key, key, columns, graphName);
    }
}
