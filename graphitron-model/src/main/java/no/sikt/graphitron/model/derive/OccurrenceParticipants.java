package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;

/**
 * Writes {@code graphitron_occurrence_participant}: the types each polymorphic occurrence's rows may
 * be, and how a row is told apart as each, from its rule file of the stage's folder, marked and swept;
 * then the defects its participants break.
 *
 * <p>Runs after the occurrences, off them, the table types, the polymorphic membership and the two
 * discriminator directives' entries, with the catalog's columns and enum literals.
 */
public final class OccurrenceParticipants {

    private OccurrenceParticipants() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-participants";

    /** States the graph's participants and their defects, and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var p = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.COORDINATE, p.PARTICIPANT_TYPE),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.PARTICIPANT_TYPE, p.RECOGNIZED_BY, p.TABLE_SOURCE_NAME,
                p.TABLE_SCHEMA, p.TABLE_NAME, p.BASE_SOURCE_NAME, p.BASE_SCHEMA, p.BASE_NAME,
                p.DISCRIMINATOR_COLUMN, p.DISCRIMINATOR_VALUE, p.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_participant_rule", graph, touchedAt);
        dsl.deleteFrom(p)
            .where(p.GRAPH_NAME.eq(graph))
            .and(p.TOUCHED_AT.ne(touchedAt))
            .execute();
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.PARTICIPANTS);
    }
}
