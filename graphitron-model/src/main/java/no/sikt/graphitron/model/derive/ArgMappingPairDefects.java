package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR_DEFECT;

/**
 * The capture-cadence writer of {@code graphitron_argmapping_pair_defect}: the entry-grain detail
 * of the defects {@code graphitron_entry_defect} states once per mapping string.
 *
 * <p>Each stage raising argMapping entry codes has a pair rule of its own beside its entry-defect
 * rule, a file of the stage naming the entries it refuses, each under its code and the stage, which
 * the file binds as ?2. The stage runs this before {@link EntryDefects#derive}, and its entry-defect
 * rule raises each string's defect from the rows stored here, so the two cannot disagree.
 *
 * <p>Stages the stage's rows and prunes those of its slice, the {@code stage} column, that the
 * reading no longer states; an entry the reading no longer writes takes its rows with it by cascade.
 */
public final class ArgMappingPairDefects {

    private ArgMappingPairDefects() {}

    /** argmapping-pairs' pair rule: the session, context and scope sigils. */
    public static final String PAIRS = "graphitron_argmapping_pair_entry_defect_pair_rule";

    /** call-context-keys' pair rule: a {@code $context} pair writing a key written elsewhere too. */
    public static final String CONTEXT_KEYS = "graphitron_call_context_key_entry_defect_pair_rule";

    /** argmapping-landings' pair rule: a path that lands nowhere. */
    public static final String LANDINGS = "graphitron_argmapping_landing_entry_defect_pair_rule";

    /** occurrence-bindings' pair rule: a {@code $parentKeys} pair no batch fills, or fills in no key shape. */
    public static final String CONDITION_PARENT_KEYS =
        "graphitron_occurrence_condition_parent_keys_entry_defect_pair_rule";

    /** The outbox stage's pair rule: a source found that cannot fill a payload key. */
    public static final String OUTBOX = "graphitron_outbox_entry_defect_pair_rule";

    /**
     * Stages the graph's entry-grain defects {@code rule} computes for {@code stage}, the stage that
     * runs this, pruned of that stage's rows the reading no longer states.
     */
    public static void derive(DSLContext dsl, String graphName, String rule, String stage) {
        var target = GRAPHITRON_ARGMAPPING_PAIR_DEFECT;
        var key = List.of(target.GRAPH_NAME, target.SOURCE_NAME, target.SOURCE_LINE, target.SOURCE_COLUMN,
            target.POSITION, target.CODE, target.STAGE);
        RuleText.stage(dsl, target, key,
            List.of(target.GRAPH_NAME, target.SOURCE_NAME, target.SOURCE_LINE, target.SOURCE_COLUMN,
                target.POSITION, target.CODE, target.STAGE, target.DETAIL),
            target.STAGE.eq(stage), "graphitron", stage, rule, graphName, stage);
    }
}
