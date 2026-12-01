package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_OPTIONAL;
import static org.jooq.impl.DSL.max;

/**
 * The {@code occurrence-lists} stage: which lists each input-field occurrence is read once per
 * element of, into {@code graphitron_occurrence_list_element}, and which argument and input-field
 * occurrences a call may be given no value for, into {@code graphitron_occurrence_optional}, a depth
 * at a time, since an
 * occurrence is read per element of every list its parent is, the depth above's rows. Off the
 * occurrences and the declared elements alone, so it runs before {@link OccurrenceDepths}, whose
 * readers it serves. Each relation is written from its rule file of the stage's folder, the depth
 * binding {@code ?3}.
 */
public final class OccurrenceLists {

    private OccurrenceLists() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-lists";

    /** Writes every depth's rows of {@code graph}, then sweeps what no depth marked. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph)).and(o.TOUCHED_AT.eq(touchedAt))
            .fetchOne(0, Integer.class);
        // An input field sits at depth 1 at the shallowest, under its argument; an argument may be
        // optional at any depth.
        if (deepest != null) {
            for (int depth = 0; depth <= deepest; depth++) {
                if (depth > 0) {
                    var le = GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
                    RuleText.write(dsl, le, List.of(le.GRAPH_NAME, le.COORDINATE, le.LIST_COORDINATE),
                        List.of(le.GRAPH_NAME, le.COORDINATE, le.LIST_COORDINATE, le.TOUCHED_AT),
                        "graphitron", STAGE, "graphitron_occurrence_list_element_rule", graph, touchedAt, depth);
                }
                var oo = GRAPHITRON_OCCURRENCE_OPTIONAL;
                RuleText.write(dsl, oo, List.of(oo.GRAPH_NAME, oo.COORDINATE),
                    List.of(oo.GRAPH_NAME, oo.COORDINATE, oo.TOUCHED_AT),
                    "graphitron", STAGE, "graphitron_occurrence_optional_rule", graph, touchedAt, depth);
                var as = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
                RuleText.write(dsl, as, List.of(as.GRAPH_NAME, as.COORDINATE, as.DEPTH),
                    List.of(as.GRAPH_NAME, as.COORDINATE, as.DEPTH, as.STEP_COORDINATE, as.NAME, as.IS_LIST,
                        as.NON_NULL, as.TOUCHED_AT),
                    "graphitron", STAGE, "graphitron_occurrence_argument_step_rule", graph, touchedAt, depth);
            }
        }
        var l = GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
        dsl.deleteFrom(l)
            .where(l.GRAPH_NAME.eq(graph))
            .and(l.TOUCHED_AT.ne(touchedAt))
            .execute();
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        dsl.deleteFrom(st)
            .where(st.GRAPH_NAME.eq(graph))
            .and(st.TOUCHED_AT.ne(touchedAt))
            .execute();
        var op = GRAPHITRON_OCCURRENCE_OPTIONAL;
        dsl.deleteFrom(op)
            .where(op.GRAPH_NAME.eq(graph))
            .and(op.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
