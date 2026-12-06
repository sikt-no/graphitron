package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_SESSION_HANDLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SESSION_HANDLE_MEMBER;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_session_handle} and {@code graphitron_session_handle_member}: the
 * class a graph names as its session handle, as its classpath resolves the name, and the accessors
 * that class declares, each staged from its rule for one graph.
 *
 * <p>A step of the graphitron anchor, ahead of the argMapping and outbox stages whose rules judge a
 * {@code $session} binding against these rows. The handle is staged before its members, which its
 * rows are what their rule reads: a handle whose class moved to another entry is pruned rather than
 * updated, its members going by the cascade, and its members are then stated again under the entry
 * the graph now sees.
 */
final class GraphitronSessionHandles {

    private GraphitronSessionHandles() {}

    static void write(DSLContext dsl, String graph) {
        var h = GRAPHITRON_SESSION_HANDLE;
        List<Field<?>> handle = List.of(h.GRAPH_NAME, h.CLASSPATH_ID, h.SOURCE_NAME, h.CLASS_NAME);
        RuleText.fill(dsl, h, h.getPrimaryKey().getFields(), handle, "graphitron", "anchor",
            "graphitron_session_handle_rule", graph);
        RuleText.prune(dsl, h, handle, noCondition(), graph);
        RuleText.merge(dsl, h, h.getPrimaryKey().getFields(), handle, handle, graph);

        var m = GRAPHITRON_SESSION_HANDLE_MEMBER;
        RuleText.stage(dsl, m, m.getPrimaryKey().getFields(),
            List.of(m.GRAPH_NAME, m.MEMBER_NAME, m.SOURCE_NAME, m.CLASS_NAME, m.METHOD_NAME, m.DESCRIPTOR),
            noCondition(), "graphitron", "anchor", "graphitron_session_handle_member_rule", graph);
    }
}
