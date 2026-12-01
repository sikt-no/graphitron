package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

/**
 * The capture-cadence writer of {@code graphitron_occurrence_source} and its subtypes: what each
 * occurrence's values come from, rows of one or more tables or an instance of a class, marked and
 * swept.
 *
 * <p>A source is stated on the occurrence, never as a pointer to another. Each rule says what it
 * claims an occurrence reads, in {@code graphitron_occurrence_source_claim}
 * ({@link OccurrenceSourceClaims}); the source and its subtypes are written from the claims that take
 * effect, as the stage's source rule files state, a depth at a time inside {@link OccurrenceDepths}: a
 * field under a parent reads what this reading stated for the parent at the depth above.
 *
 * <p>A source names the rule whose claim took effect, and a kind is its rule's and part of its
 * subtypes' keys, so a source another rule now outranks is deleted before it is written again,
 * taking its subtypes; one whose claim is gone goes with the claim.
 */
public final class OccurrenceSources {

    private OccurrenceSources() {}

    /** The stage whose folder holds the source rule files. */
    private static final String STAGE = "occurrence-depths";

    /** States the claims of the rules that read the parent, then the sources of the occurrences at {@code depth}. */
    public static void writeDepth(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        OccurrenceSourceClaims.writeDepth(dsl, graph, depth, touchedAt);
        var o = GRAPHITRON_OCCURRENCE;

        // A source a claim of lower priority now outranks goes with its subtypes first, its kind
        // being its rule's; one whose claim is gone went with the claim. Read off the claims, not the
        // winning ones, which a correlated read would compute once per source.
        var s = GRAPHITRON_OCCURRENCE_SOURCE;
        var w = GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.as("w");
        var wp = GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE.as("wp");
        var sp = GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE.as("sp");
        dsl.deleteFrom(s)
            .where(s.GRAPH_NAME.eq(graph))
            .and(exists(selectOne().from(o)
                .where(o.GRAPH_NAME.eq(s.GRAPH_NAME), o.COORDINATE.eq(s.COORDINATE), o.DEPTH.eq(depth))))
            .and(exists(selectOne().from(w)
                .join(wp).on(wp.RULE.eq(w.RULE))
                .join(sp).on(sp.RULE.eq(s.RULE))
                .where(w.GRAPH_NAME.eq(s.GRAPH_NAME), w.COORDINATE.eq(s.COORDINATE),
                    wp.PRIORITY.lt(sp.PRIORITY))))
            .execute();

        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.KIND, s.RULE, s.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_source_rule", graph, touchedAt, depth);

        var t = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        RuleText.write(dsl, t,
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.KIND, t.BASIS,
                t.TABLE_SOURCE_REF, t.TABLE_SCHEMA_REF, t.TABLE_NAME_REF, t.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_source_table_rule", graph, touchedAt, depth);

        var b = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.KIND, b.CLASS_NAME, b.CLASS_SOURCE_REF, b.CLASS_NAME_REF,
                b.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_source_object_rule", graph, touchedAt, depth);
    }

    /**
     * Deletes the rows of the occurrences at {@code depth}, or of every occurrence where it is null,
     * this reading did not mark, subtypes before the source they hang on.
     */
    public static void sweep(DSLContext dsl, String graph, Integer depth, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .and(OccurrenceProducers.atDepth(b.GRAPH_NAME, b.COORDINATE, depth))
            .execute();
        var t = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .and(OccurrenceProducers.atDepth(t.GRAPH_NAME, t.COORDINATE, depth))
            .execute();
        var s = GRAPHITRON_OCCURRENCE_SOURCE;
        dsl.deleteFrom(s)
            .where(s.GRAPH_NAME.eq(graph))
            .and(s.TOUCHED_AT.ne(touchedAt))
            .and(OccurrenceProducers.atDepth(s.GRAPH_NAME, s.COORDINATE, depth))
            .execute();
    }
}
