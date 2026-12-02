package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_OPTIONAL;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.max;

/**
 * The {@code occurrence-lists} stage: which lists each input-field occurrence is read once per
 * element of, into {@code graphitron_occurrence_list_element}, and which argument and input-field
 * occurrences a call may be given no value for, into {@code graphitron_occurrence_optional}, a depth
 * at a time, since an
 * occurrence is read per element of every list its parent is, the depth above's rows. Off the
 * occurrences and the declared elements alone, so it runs before {@link OccurrenceDepths}, whose
 * readers it serves. Each relation is staged from its rule file of the stage's folder, the depth
 * binding {@code ?2} and being the prune's slice, so the next depth reads the depth above whole.
 */
public final class OccurrenceLists {

    private OccurrenceLists() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-lists";

    /**
     * Stages every depth's rows of {@code graph}; a depth below the deepest has no occurrence, its rows
     * gone with them by the cascade.
     */
    public static void derive(DSLContext dsl, String graph) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph))
            .fetchOne(0, Integer.class);
        if (deepest == null) {
            return;
        }
        var le = GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
        var oo = GRAPHITRON_OCCURRENCE_OPTIONAL;
        var as = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        // An input field sits at depth 1 at the shallowest, under its argument; an argument may be
        // optional at any depth.
        for (int depth = 0; depth <= deepest; depth++) {
            if (depth > 0) {
                var key = List.of(le.GRAPH_NAME, le.COORDINATE, le.LIST_COORDINATE);
                stage(dsl, graph, le, key, key, depth, "graphitron_occurrence_list_element_rule");
            }
            var optional = List.of(oo.GRAPH_NAME, oo.COORDINATE);
            stage(dsl, graph, oo, optional, optional, depth, "graphitron_occurrence_optional_rule");
            stage(dsl, graph, as, List.of(as.GRAPH_NAME, as.COORDINATE, as.DEPTH),
                List.of(as.GRAPH_NAME, as.COORDINATE, as.DEPTH, as.STEP_COORDINATE, as.NAME, as.IS_LIST,
                    as.NON_NULL),
                depth, "graphitron_occurrence_argument_step_rule");
        }
    }

    /** Stages {@code target}'s rows for the occurrences at {@code depth} from {@code rule}. */
    private static void stage(DSLContext dsl, String graph, Table<?> target, List<? extends Field<?>> key,
                              List<? extends Field<?>> columns, int depth, String rule) {
        RuleText.stage(dsl, target, key, columns,
            atDepth(target.field("GRAPH_NAME", String.class), target.field("COORDINATE", String.class), depth),
            "graphitron", STAGE, rule, graph, depth);
    }
}
