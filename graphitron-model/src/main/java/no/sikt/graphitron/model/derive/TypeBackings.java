package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_PAYLOAD_DATA_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PAYLOAD_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_payload_type}, {@code graphitron_payload_data_field} and
 * {@code graphitron_type_backing}: the payloads, the fields a payload's producer hands its values down
 * to, and which Java class stands for each of a graph's types, and through which population.
 *
 * <p>The payloads come first, then their data fields, each from its own rule: the data fields' arms
 * read the payloads, and the backing rule's passthrough reads the data fields, as the producer rule
 * and the producer result rule of later stages do. Every input they are read from, the claims, the
 * field targets and the table bindings, is written by an earlier stage.
 *
 * <p>Run by the graphitron gatherer after the anchor writes {@code graphitron_tabletype}, which the
 * bound-table rows read. The table bindings and what producers ground are the seeds, at depth 0, from
 * the rule beside the target; the accessor closure over members comes from a second rule taken a
 * depth at a time, each step from the PRODUCER and ACCESSOR backings at the depth above, leaving out
 * an ACCESSOR backing already held at that depth or nearer, until a step reaches nothing new. A
 * recursive view would state the closure in one statement, but H2 compiles one for about a second in
 * every session and a capture evicts it from the session's cache of compiled views, so every capture
 * paid that second. The classpath is read before this gatherer runs, so every edge a step takes is a
 * fact already stored.
 *
 * <p>Each depth is staged, pruned and merged before the next step reads it, the depth being each
 * prune's slice, so a step reads this reading's rows alone and a backing an older reading left, a
 * cycle of members that lost its producer among them, reaches nothing. The depth no step reaches is
 * pruned with every depth past it. A backing the reading states again unchanged is not written, and
 * the payload's data fields are staged the same way.
 *
 * <p>A type's child fields are generated against one class, so the stage's last statement refuses a
 * type the closure leaves backed by more than one: {@code TYPE_BACKING_CONTESTED} where no table binds
 * it, {@code TYPE_BACKING_TABLE_DISAGREES} where one does and a producer or an accessor names another
 * class, each at the type's definition with a part per class.
 */
public final class TypeBackings {

    private TypeBackings() {}

    /** Far more depths than any chain of members is long; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /**
     * Stages the payloads, their data fields, then the backings a depth at a time, see the class
     * javadoc, and last the defects of a type backed by more than one class.
     */
    public static void derive(DSLContext dsl, String graphName) {
        payloads(dsl, graphName);
        dataFields(dsl, graphName);
        write(dsl, "graphitron_type_backing_rule", graphName, 0);
        for (int depth = 1;
             write(dsl, "graphitron_type_backing_accessor_rule", graphName, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_type_backing did not converge for " + graphName
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
        EntryDefects.derive(dsl, graphName, EntryDefects.TYPE_BACKING_PARTS);
    }

    /**
     * Stages {@code rule}'s backings at {@code depth}, prunes that depth's rows the stage lacks, or every
     * row from that depth on where the stage is empty, and merges the stage in; {@code depths} bind
     * {@code ?2} and on. Answers the rows staged.
     */
    private static int write(DSLContext dsl, String rule, String graphName, int depth, Object... depths) {
        var b = GRAPHITRON_TYPE_BACKING;
        var key = b.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(b.GRAPH_NAME, b.TYPE_NAME, b.CLASS_NAME, b.DECLARED_VIA, b.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graphName;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, b, key, columns, "graphitron", "type-backings", rule, parameters);
        RuleText.prune(dsl, b, key, staged == 0 ? b.DEPTH.ge(depth) : b.DEPTH.eq(depth), graphName);
        RuleText.merge(dsl, b, key, key, columns, graphName);
        return staged;
    }

    /** Stages the graph's payloads. */
    private static void payloads(DSLContext dsl, String graphName) {
        var target = GRAPHITRON_PAYLOAD_TYPE;
        RuleText.stage(dsl, target, List.of(target.GRAPH_NAME, target.TYPE_NAME),
            List.of(target.GRAPH_NAME, target.TYPE_NAME),
            noCondition(), "graphitron", "type-backings", "graphitron_payload_type_rule", graphName);
    }

    /**
     * Stages the graph's payload data fields in two statements, each pruning its own kinds: the
     * RECORDS fields first, then the OBJECT and NODE_ID ones, whose rule reads the RECORDS rows just
     * merged, a field the re-read takes being RECORDS and no passthrough candidate. A field whose kind
     * moved to RECORDS is updated by the first merge, and one that moved off it is pruned by the first
     * and inserted by the second.
     */
    private static void dataFields(DSLContext dsl, String graphName) {
        var target = GRAPHITRON_PAYLOAD_DATA_FIELD;
        var key = List.<Field<?>>of(target.GRAPH_NAME, target.TYPE_NAME, target.FIELD_NAME);
        var columns = List.<Field<?>>of(target.GRAPH_NAME, target.TYPE_NAME, target.FIELD_NAME, target.KIND);
        RuleText.stage(dsl, target, key, columns, target.KIND.eq("RECORDS"), "graphitron", "type-backings",
            "graphitron_payload_data_field_records_rule", graphName);
        RuleText.stage(dsl, target, key, columns, target.KIND.ne("RECORDS"), "graphitron", "type-backings",
            "graphitron_payload_data_field_rule", graphName);
    }
}
