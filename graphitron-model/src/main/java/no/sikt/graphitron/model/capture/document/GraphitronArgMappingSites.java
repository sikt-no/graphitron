package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_SITE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_argmapping_site}: where each written argMapping sits, inserted
 * from {@code graphitron_argmapping_site_rule} for one graph.
 *
 * <p>A step of the graphitron anchor. Stored rather than read through the rule because every
 * reader of a mapping joins it into views of its own, and the climb evaluated inside each of them
 * costs an order of magnitude over a keyed table. Marked and swept: the statement upserts on the
 * reading's instant and the delete after it takes the mappings this reading no longer places.
 */
final class GraphitronArgMappingSites {

    private GraphitronArgMappingSites() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_ARGMAPPING_SITE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.KIND,
                t.ELEMENT_KIND, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TOUCHED_AT),
            "graphitron", "argmapping-sites", "graphitron_argmapping_site_rule", graph, touchedAt);

        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
