package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR_SESSION_MEMBER;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_argmapping_pair}: each pair of a written argMapping, named by its
 * mapping and the parameter it binds, staged from {@code graphitron_argmapping_pair_rule} for one
 * graph, and of {@code graphitron_argmapping_pair_session_member}: the member of the session handle a
 * pair written {@code $session.<member>} names, staged from its own rule once the pairs are merged.
 *
 * <p>A step of the graphitron anchor, right after the sites it names its pairs by. Stored as the
 * target the landing and the steps reference. Staged: a pair the reading no longer finds is pruned,
 * its steps and landings going by the cascade, and one it finds again unchanged is not written.
 */
final class GraphitronArgMappingPairs {

    private GraphitronArgMappingPairs() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_ARGMAPPING_PAIR;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND,
                t.TARGET_NAME, t.BOUND_TO, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION),
            noCondition(), "graphitron", "argmapping-pairs", "graphitron_argmapping_pair_rule", graph);
        var m = GRAPHITRON_ARGMAPPING_PAIR_SESSION_MEMBER;
        RuleText.stage(dsl, m, m.getPrimaryKey().getFields(),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.DIRECTIVE_NAME, m.ORDINAL, m.OWNER, m.TARGET_KIND,
                m.TARGET_NAME, m.MEMBER_NAME),
            noCondition(), "graphitron", "argmapping-pairs", "graphitron_argmapping_pair_session_member_rule", graph);
    }
}
