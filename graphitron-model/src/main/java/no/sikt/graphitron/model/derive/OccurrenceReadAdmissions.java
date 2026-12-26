package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-read-admissions} stage: the reads of rows whose loading the store decides, into
 * {@code graphitron_occurrence_read}, and why it does not load one, one row per exclusion that holds,
 * into {@code graphitron_occurrence_read_exclusion}; then the refusal of a connection a voucher guards
 * that it does not load, and of a child read it loads at some occurrences of its field and not others. A read is loaded where no exclusion names it, so every site deciding one, in
 * the generator and in the store, reads these rows.
 *
 * <p>Runs after {@link OccurrenceRoutes}, off the connections it states and their parts, the lifts and
 * their key columns, the orderings, the condition signatures, the lookup keys and the tenant slots.
 */
public final class OccurrenceReadAdmissions {

    private OccurrenceReadAdmissions() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-read-admissions";

    /** States the graph's reads and their exclusions, then the stage's defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var r = GRAPHITRON_OCCURRENCE_READ;
        var e = GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
        var readKey = List.of(r.GRAPH_NAME, r.COORDINATE);
        var exclusionKey = List.of(e.GRAPH_NAME, e.COORDINATE, e.EXCLUSION);
        // The reads first, since the exclusion rule reads their stored rows and each exclusion hangs
        // under its read, going by the cascade when the read does.
        RuleText.stage(dsl, r, readKey, readKey, noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_read_rule", graph);
        // One rule per family of exclusion, so no rule nests a union deeper than seven.
        var families = List.of("graphitron_occurrence_read_kind_exclusion_rule",
            "graphitron_occurrence_read_shape_exclusion_rule", "graphitron_occurrence_read_placement_exclusion_rule");
        RuleText.fill(dsl, e, exclusionKey, exclusionKey, "graphitron", STAGE, families,
            families.stream().map(rule -> new Object[] {graph}).toList());
        RuleText.prune(dsl, e, exclusionKey, noCondition(), graph);
        RuleText.merge(dsl, e, exclusionKey, exclusionKey, exclusionKey, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.READ_ADMISSIONS);
    }
}
