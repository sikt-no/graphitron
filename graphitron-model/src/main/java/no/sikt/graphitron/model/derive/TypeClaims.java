package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;

/**
 * Writes the type claims into {@code graphitron_claim}: what each type's written directives claim it
 * stands for, rows of a table or an error, from the rule beside it, staged and pruned of this stage's
 * claims.
 *
 * <p>A claim is what was written, whether or not it resolves, keyed by the type and the kind; where
 * it was written rides along for a defect to point at. Every claim here is written, so this stage
 * claims the strongest priority.
 */
public final class TypeClaims {

    /** The stage's name on the claims it writes, and its slice of them. */
    static final String STAGE = "type-claims";

    /** What an author wrote, the strongest claim there is. */
    static final int WRITTEN = 0;

    private TypeClaims() {}

    /** States the graph's claims and prunes those of this stage the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_CLAIM;
        RuleText.stage(dsl, c, BindingClaims.CLAIM_KEY, BindingClaims.CLAIM_COLUMNS, c.STAGE.eq(STAGE),
            "graphitron", STAGE, "graphitron_type_claim_rule", graph);
    }
}
