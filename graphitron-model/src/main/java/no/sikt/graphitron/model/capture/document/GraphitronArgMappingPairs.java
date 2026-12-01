package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_argmapping_pair}: each pair of a written argMapping, named by its
 * mapping and the parameter it binds, inserted from {@code graphitron_argmapping_pair_rule} for one
 * graph.
 *
 * <p>A step of the graphitron anchor, right after the sites it names its pairs by. Stored as the
 * target the landing and the steps reference. Marked and swept: the statement upserts on the
 * reading's instant and the delete after it takes the pairs this reading no longer finds.
 */
final class GraphitronArgMappingPairs {

    private GraphitronArgMappingPairs() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_ARGMAPPING_PAIR;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND,
                t.TARGET_NAME, t.BOUND_TO, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION,
                t.TOUCHED_AT),
            "graphitron", "argmapping-pairs", "graphitron_argmapping_pair_rule", graph, touchedAt);

        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
