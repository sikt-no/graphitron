package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-read-admissions} stage: the reads of rows the store loads, into
 * {@code graphitron_occurrence_read}, then the refusal of a child read over participants that no key
 * read off the parent's value keys. Every read stated here is loaded: one the store could not load is
 * refused upstream or here, so no accepted graph holds a read back.
 *
 * <p>Runs after {@link OccurrenceRoutes}, off the connections it states and their parts, the lifts and
 * their key columns, the orderings, the lookup keys and the reads run on every tenant.
 */
public final class OccurrenceReadAdmissions {

    private OccurrenceReadAdmissions() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-read-admissions";

    /** States the graph's reads, then the stage's defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var r = GRAPHITRON_OCCURRENCE_READ;
        var readKey = List.of(r.GRAPH_NAME, r.COORDINATE);
        RuleText.stage(dsl, r, readKey, readKey, noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_read_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.READ_ADMISSIONS);
    }
}
