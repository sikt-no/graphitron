package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;

/**
 * Writes the binding claims: the kind of binding each field, input field and argument claims into
 * {@code graphitron_claim}, and what each names into {@code graphitron_binding_claim}, from the rule
 * view beside them, marked and swept; then the defects those claims judge,
 * {@link EntryDefects#BINDING_CLAIMS}.
 *
 * <p>A claim is what the element's written directives say, keyed by the element, the kind and the
 * element that claims it; what the claim names rides in the subtype for the binding to resolve, and
 * where it was written on the claim for a defect to point at. Every claim here is written, so this
 * stage claims the strongest priority.
 */
public final class BindingClaims {

    /** The stage's name on the claims it writes and sweeps. */
    static final String STAGE = "binding-claims";

    /** What an author wrote, the strongest claim there is. */
    static final int WRITTEN = 0;

    private BindingClaims() {}

    /** States the graph's claims and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_CLAIM;
        var b = GRAPHITRON_BINDING_CLAIM;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.KIND, c.CLAIMER),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.KIND, c.CLAIMER, c.PRIORITY, c.STAGE, c.SOURCE_NAME,
                c.SOURCE_LINE, c.SOURCE_COLUMN, c.ELEMENT_GRAPH_REF, c.ELEMENT_COORDINATE_REF, c.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_claim_binding_rule", graph, touchedAt);
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.KIND, b.CLAIMER),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.KIND, b.CLAIMER, b.NAMED, b.TARGET_NAME),
            "graphitron", STAGE, "graphitron_binding_claim_rule", graph);
        // A node id claim naming an interface or union that is no node, after the claims it details.
        var k = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        RuleText.write(dsl, k, List.of(k.GRAPH_NAME, k.COORDINATE, k.KIND, k.CLAIMER),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.KIND, k.CLAIMER, k.TOUCHED_AT),
            "graphitron", "binding-claims", "graphitron_binding_claim_container_rule", graph, touchedAt);
        dsl.deleteFrom(k)
            .where(k.GRAPH_NAME.eq(graph))
            .and(k.TOUCHED_AT.ne(touchedAt))
            .execute();
        // The subtype goes with its claim.
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.STAGE.eq(STAGE))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.BINDING_CLAIMS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.BINDING_CLAIM_FOREIGNS);
    }
}
