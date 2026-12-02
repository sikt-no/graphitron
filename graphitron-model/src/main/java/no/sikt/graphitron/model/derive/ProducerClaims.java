package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;

/**
 * Writes the producer claims into {@code graphitron_claim}: the kind of producer each field's written
 * directives claim it runs, from the rule beside it, staged and pruned of this stage's claims.
 *
 * <p>A claim is what the field's written directives say, not which directive said it, so it is keyed
 * by the field, the kind and the element that claims it; where it was written rides along for a
 * defect to point at. Every claim here is written, so this stage claims the strongest priority. Runs
 * before the fetchers, whose producer rule takes a field with one claim, and before the entry
 * defects, which report a field with two.
 */
public final class ProducerClaims {

    /** The stage's name on the claims it writes, and its slice of them. */
    static final String STAGE = "producer-claims";

    /** What an author wrote, the strongest claim there is. */
    static final int WRITTEN = 0;

    private ProducerClaims() {}

    /** States the graph's claims and prunes those of this stage the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_CLAIM;
        RuleText.stage(dsl, c, BindingClaims.CLAIM_KEY, BindingClaims.CLAIM_COLUMNS, c.STAGE.eq(STAGE),
            "graphitron", STAGE, "graphitron_producer_claim_rule", graph);
    }
}
