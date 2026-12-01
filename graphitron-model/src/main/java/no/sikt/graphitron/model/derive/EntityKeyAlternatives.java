package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_KEY_FIELD_BINDING;

/**
 * The entity key stage: how each field of a federation {@code @key}, authored or minted, binds at its
 * entity's table, whether each key is resolvable here and binds in full, which authored key each
 * {@code @accept}'s vouchers decode to, and the refusals judged from them, from the occurrence bindings {@link OccurrenceDepths} and {@link OccurrenceValues}
 * have just stated.
 *
 * <p>Runs as a stage of the graphitron gatherer after the two that write the occurrence bindings it
 * reads. Clears and re-derives the graph's {@code graphitron_key_field_binding} rows from
 * {@code graphitron_key_field_binding_rule} on {@link MintedKeys}' terms, the rows being a function of
 * relations the gatherer has just rewritten, then its {@code graphitron_entity_key} rows from
 * {@code graphitron_entity_key_rule}, which reads those bindings, and its {@code graphitron_accept_key}
 * rows from {@code graphitron_accept_key_rule}, which reads the entity keys, the same way, then writes its codes' rows through
 * {@link EntryDefects#derive} from {@code graphitron_entity_key_entry_defect_rule}, which reads the
 * bindings' absence, as its last statement; the gatherer's sweep removes the defects a reading no
 * longer finds.
 */
public final class EntityKeyAlternatives {

    private EntityKeyAlternatives() {}

    /**
     * Writes the graph's key field bindings, entity keys and accept keys, then its entity key defects
     * marked with {@code readAt}.
     */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime readAt) {
        var k = GRAPHITRON_KEY_FIELD_BINDING;
        dsl.deleteFrom(k).where(k.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, k, List.of(),
            List.of(k.GRAPH_NAME, k.TYPE_NAME, k.DIRECTIVE_NAME, k.ORDINAL, k.POSITION, k.FIELD_NAME,
                k.KIND, k.TABLE_SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME),
            "graphitron", "entity-key-alternatives", "graphitron_key_field_binding_rule", graphName);
        var e = GRAPHITRON_ENTITY_KEY;
        dsl.deleteFrom(e).where(e.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, e, List.of(),
            List.of(e.GRAPH_NAME, e.TYPE_NAME, e.DIRECTIVE_NAME, e.ORDINAL, e.RESOLVABLE, e.BINDS_IN_FULL),
            "graphitron", "entity-key-alternatives", "graphitron_entity_key_rule", graphName);
        var a = GRAPHITRON_ACCEPT_KEY;
        dsl.deleteFrom(a).where(a.GRAPH_NAME.eq(graphName)).execute();
        RuleText.write(dsl, a, List.of(),
            List.of(a.GRAPH_NAME, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN, a.TYPE_NAME,
                a.DIRECTIVE_NAME, a.ORDINAL),
            "graphitron", "entity-key-alternatives", "graphitron_accept_key_rule", graphName);
        EntryDefects.derive(dsl, graphName, readAt, EntryDefects.ENTITY_KEYS);
        EntryDefects.derive(dsl, graphName, readAt, EntryDefects.ENTITY_KEY_ACCEPTS);
        EntryDefects.derive(dsl, graphName, readAt, EntryDefects.ENTITY_KEY_VOUCHED_FOR);
    }
}
