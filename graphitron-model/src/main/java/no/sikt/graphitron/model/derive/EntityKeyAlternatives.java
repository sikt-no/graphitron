package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_SHAPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_KEY_FIELD_BINDING;
import static org.jooq.impl.DSL.noCondition;

/**
 * The entity key stage: how each field of a federation {@code @key}, authored or minted, binds at its
 * entity's table, whether each key is resolvable here and binds in full, which authored key each
 * {@code @accept}'s vouchers decode to, and the refusals judged from them, from the occurrence bindings {@link OccurrenceDepths} and {@link OccurrenceValues}
 * have just stated.
 *
 * <p>Runs as a stage of the graphitron gatherer after the two that write the occurrence bindings it
 * reads. Stages the graph's {@code graphitron_key_field_binding} rows from
 * {@code graphitron_key_field_binding_rule}, each relation whole per graph and merged before the next
 * rule reads it, then its {@code graphitron_entity_key} rows from {@code graphitron_entity_key_rule},
 * which reads those bindings, and its {@code graphitron_accept_key} rows from
 * {@code graphitron_accept_key_rule}, which reads the entity keys, the same way, then
 * {@code graphitron_accept_shape}, the column type each vouched-for field reads, the same way, and
 * {@code graphitron_accept_reach}, the types each accepting type reaches, a depth at a time, then writes its codes' rows through
 * {@link EntryDefects#derive} from {@code graphitron_entity_key_entry_defect_rule}, which reads the
 * bindings' absence, as its last statement, staged so the stage prunes its defects a reading no
 * longer finds.
 */
public final class EntityKeyAlternatives {

    private EntityKeyAlternatives() {}

    /**
     * Stages the graph's key field bindings, entity keys and accept keys, then its entity key
     * defects.
     */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt) {
        var k = GRAPHITRON_KEY_FIELD_BINDING;
        RuleText.stage(dsl, k, k.getPrimaryKey().getFields(),
            List.of(k.GRAPH_NAME, k.TYPE_NAME, k.DIRECTIVE_NAME, k.ORDINAL, k.POSITION, k.FIELD_NAME,
                k.KIND, k.TABLE_SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME), noCondition(),
            "graphitron", "entity-key-alternatives", "graphitron_key_field_binding_rule", graphName);
        var e = GRAPHITRON_ENTITY_KEY;
        RuleText.stage(dsl, e, e.getPrimaryKey().getFields(),
            List.of(e.GRAPH_NAME, e.TYPE_NAME, e.DIRECTIVE_NAME, e.ORDINAL, e.RESOLVABLE, e.BINDS_IN_FULL),
            noCondition(), "graphitron", "entity-key-alternatives", "graphitron_entity_key_rule", graphName);
        var a = GRAPHITRON_ACCEPT_KEY;
        RuleText.stage(dsl, a, a.getPrimaryKey().getFields(),
            List.of(a.GRAPH_NAME, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN, a.TYPE_NAME,
                a.DIRECTIVE_NAME, a.ORDINAL), noCondition(),
            "graphitron", "entity-key-alternatives", "graphitron_accept_key_rule", graphName);
        var s = GRAPHITRON_ACCEPT_SHAPE;
        RuleText.stage(dsl, s, s.getPrimaryKey().getFields(),
            List.of(s.GRAPH_NAME, s.SOURCE_NAME, s.SOURCE_LINE, s.SOURCE_COLUMN, s.FIELD_NAME, s.TYPE_NAME,
                s.BINDING_TYPE), noCondition(),
            "graphitron", "entity-key-alternatives", "graphitron_accept_shape_rule", graphName);
        reach(dsl, graphName);
        EntryDefects.derive(dsl, graphName, EntryDefects.ENTITY_KEYS, EntryDefects.ENTITY_KEY_ACCEPTS,
            EntryDefects.ENTITY_KEY_VOUCHED_FOR);
    }

    /** The stage's folder, which holds its rule files. */
    private static final String STAGE = "entity-key-alternatives";

    /** Far more depths than any schema is deep; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /**
     * Fills {@code graphitron_accept_reach}, the types each accepting type reaches through the fields
     * and members below it, a depth at a time: the start rule states the accepting types at depth 0,
     * and the step rule what the types at the depth above reach, less what is already held at that
     * depth or nearer, until a step states nothing. Each depth is staged, pruned and merged before the
     * next step reads it, the depth being each prune's slice, so a step reads this reading's rows
     * alone; the depth no step reaches is pruned with every depth past it.
     */
    private static void reach(DSLContext dsl, String graph) {
        reachDepth(dsl, "graphitron_accept_reach_start_rule", graph, 0);
        for (int depth = 1;
             reachDepth(dsl, "graphitron_accept_reach_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_accept_reach did not converge for " + graph
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
    }

    /**
     * Stages {@code rule}'s types at {@code depth}, prunes that depth's rows the stage lacks, or every
     * row from that depth on where the stage is empty, and merges the stage in; {@code depths} bind
     * {@code ?2} and on. Answers the rows staged.
     */
    private static int reachDepth(DSLContext dsl, String rule, String graph, int depth, Object... depths) {
        var r = GRAPHITRON_ACCEPT_REACH;
        List<Field<?>> key = List.of(r.GRAPH_NAME, r.ACCEPT_TYPE, r.TYPE_NAME);
        List<Field<?>> columns = List.of(r.GRAPH_NAME, r.ACCEPT_TYPE, r.TYPE_NAME, r.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, r, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, r, key, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
        return staged;
    }
}
