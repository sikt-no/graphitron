package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;

/**
 * Writes the type claims into {@code graphitron_claim}: what each type's written directives claim it
 * stands for, rows of a table or an error, from the rule view beside it, marked and swept.
 *
 * <p>A claim is what was written, whether or not it resolves, keyed by the type and the kind; where
 * it was written rides along for a defect to point at. Every claim here is written, so this stage
 * claims the strongest priority.
 */
public final class TypeClaims {

    /** The stage's name on the claims it writes and sweeps. */
    static final String STAGE = "type-claims";

    /** What an author wrote, the strongest claim there is. */
    static final int WRITTEN = 0;

    private TypeClaims() {}

    /** States the graph's claims and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_CLAIM;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.KIND, c.CLAIMER),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.KIND, c.CLAIMER, c.PRIORITY, c.STAGE, c.SOURCE_NAME,
                c.SOURCE_LINE, c.SOURCE_COLUMN, c.ELEMENT_GRAPH_REF, c.ELEMENT_COORDINATE_REF, c.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_type_claim_rule", graph, touchedAt);
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.STAGE.eq(STAGE))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}
