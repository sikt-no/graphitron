package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_LINK;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_LINK_AUTHORED_IMPORT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_LINK_IMPORT;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_federation_link} and its imports: whether a graph opts in to
 * federation, and what its link imports, staged from the two rules for one graph.
 *
 * <p>Two steps of the graphitron anchor, either side of the emitted population. The opt-in comes
 * first, the key mint reading it; the imports come after, being the authored ones plus what the mint
 * and the configuration apply, read from the minted sources themselves. One relation for the two ways a graph opts in, the {@code @link} an
 * author writes and the one a {@code <schemaInput tag>} asks for, so a reader asks one question
 * rather than two. Staged: a row the reading states again unchanged is not written, and an opt-in
 * that goes takes its imports by cascade.
 */
final class FederationLinks {

    private FederationLinks() {}

    /**
     * Whether {@code graph} opts in, and how, then what an authored link imports, which the imports
     * build on.
     */
    static void link(DSLContext dsl, String graph) {
        var t = GRAPHITRON_FEDERATION_LINK;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.ORIGIN, t.VERSION, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN),
            noCondition(), "graphitron", "federation-link", "graphitron_federation_link_rule", graph);
        var a = GRAPHITRON_FEDERATION_LINK_AUTHORED_IMPORT;
        RuleText.stage(dsl, a, a.getPrimaryKey().getFields(),
            List.of(a.GRAPH_NAME, a.ORDINAL, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN),
            noCondition(), "graphitron", "federation-link", "graphitron_federation_link_authored_import_rule",
            graph);
    }

    /**
     * What {@code graph}'s link imports, once what graphitron applies itself is stated: the minted
     * keys, the configured and inherited directives and the vouchers, read as they are rather than
     * as applications, which resolve to the definitions these imports name and so come after them.
     */
    static void imports(DSLContext dsl, String graph) {
        var i = GRAPHITRON_FEDERATION_LINK_IMPORT;
        RuleText.stage(dsl, i, i.getPrimaryKey().getFields(),
            List.of(i.GRAPH_NAME, i.ORDINAL, i.NAME, i.ALIAS),
            noCondition(), "graphitron", "federation-imports", "graphitron_federation_link_import_rule", graph);
    }
}
