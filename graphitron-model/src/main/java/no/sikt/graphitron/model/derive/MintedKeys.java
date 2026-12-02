package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_MINTED_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_minted_key}: the federation keys a graph mints on
 * its table-bound types, each with the rule that minted it, from the rule view beside it.
 *
 * <p>Runs as a stage of the graphitron gatherer after the nodes and the federation link it reads and
 * before the directive applications, whose minted sets read what it writes and render a key only on
 * an element macro expansion wrote. Staged whole per graph and pruned on every column, a key's ordinal
 * being unique on its type besides its role, so a key whose number moved is deleted and inserted
 * rather than updated past that key. A key on a type that stops being table bound goes by the cascade
 * from {@code graphitron_tabletype}.
 */
public final class MintedKeys {

    private MintedKeys() {}

    /** Stages the graph's minted keys; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var k = GRAPHITRON_MINTED_KEY;
        var key = k.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(k.GRAPH_NAME, k.TYPE_NAME, k.ROLE, k.FIELDS, k.RESOLVABLE, k.ORDINAL);
        RuleText.fill(dsl, k, key, columns, "graphitron", "minted-keys", "graphitron_minted_key_rule", graphName);
        RuleText.prune(dsl, k, columns, noCondition(), graphName);
        RuleText.merge(dsl, k, key, columns, columns, graphName);
    }

    /**
     * The stage: the graph's minted keys, then its codes' rows from
     * {@code graphitron_minted_key_entry_defect_rule}, staged through
     * {@link EntryDefects#derive}: a voucher marker in a graph with no federation link, refused here
     * because this stage reads the link for the keys it mints.
     */
    public static void derive(DSLContext dsl, String graphName, java.time.LocalDateTime readAt) {
        derive(dsl, graphName);
        EntryDefects.derive(dsl, graphName, EntryDefects.MINTED_KEYS);
    }
}
