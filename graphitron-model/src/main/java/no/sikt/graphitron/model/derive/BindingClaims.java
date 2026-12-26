package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_SLOT_FILL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_OWN_ID_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes the binding claims: the kind of binding each field, input field and argument claims into
 * {@code graphitron_claim}, and what each names into {@code graphitron_binding_claim}, the subtype
 * staged from the rule beside them and the claims derived from the staged subtype, the claims pruned
 * of this stage's slice; then the defects those claims judge, {@link EntryDefects#BINDING_CLAIMS}.
 *
 * <p>A claim is what the element's written directives say, keyed by the element, the kind and the
 * element that claims it; what the claim names rides in the subtype for the binding to resolve, and
 * where it was written on the claim for a defect to point at. Every claim here is written, so this
 * stage claims the strongest priority.
 */
public final class BindingClaims {

    /** The stage's name on the claims it writes, and its slice of them. */
    static final String STAGE = "binding-claims";

    /** What an author wrote, the strongest claim there is. */
    static final int WRITTEN = 0;

    private BindingClaims() {}

    /** The claim's columns, in the claim rules' select lists' order. */
    static final List<Field<?>> CLAIM_COLUMNS = List.of(GRAPHITRON_CLAIM.GRAPH_NAME, GRAPHITRON_CLAIM.COORDINATE,
        GRAPHITRON_CLAIM.KIND, GRAPHITRON_CLAIM.CLAIMER, GRAPHITRON_CLAIM.PRIORITY, GRAPHITRON_CLAIM.STAGE,
        GRAPHITRON_CLAIM.SOURCE_NAME, GRAPHITRON_CLAIM.SOURCE_LINE, GRAPHITRON_CLAIM.SOURCE_COLUMN,
        GRAPHITRON_CLAIM.ELEMENT_GRAPH_REF, GRAPHITRON_CLAIM.ELEMENT_COORDINATE_REF);

    /** The claim's key, which its subtypes carry as theirs. */
    static final List<Field<?>> CLAIM_KEY = List.of(GRAPHITRON_CLAIM.GRAPH_NAME, GRAPHITRON_CLAIM.COORDINATE,
        GRAPHITRON_CLAIM.KIND, GRAPHITRON_CLAIM.CLAIMER);

    /** The subtype's columns and its key. */
    private static final List<Field<?>> BINDING_COLUMNS = List.of(GRAPHITRON_BINDING_CLAIM.GRAPH_NAME,
        GRAPHITRON_BINDING_CLAIM.COORDINATE, GRAPHITRON_BINDING_CLAIM.KIND, GRAPHITRON_BINDING_CLAIM.CLAIMER,
        GRAPHITRON_BINDING_CLAIM.NAMED, GRAPHITRON_BINDING_CLAIM.TARGET_NAME);
    private static final List<Field<?>> BINDING_KEY = List.of(GRAPHITRON_BINDING_CLAIM.GRAPH_NAME,
        GRAPHITRON_BINDING_CLAIM.COORDINATE, GRAPHITRON_BINDING_CLAIM.KIND, GRAPHITRON_BINDING_CLAIM.CLAIMER);

    /**
     * The subtype's stage, in its rule's select list's order: its own columns, then the claim's beyond
     * the key, so the claims derive from it.
     */
    private static final List<Field<?>> BINDING_STAGE = List.of(GRAPHITRON_BINDING_CLAIM.GRAPH_NAME,
        GRAPHITRON_BINDING_CLAIM.COORDINATE, GRAPHITRON_BINDING_CLAIM.KIND, GRAPHITRON_BINDING_CLAIM.CLAIMER,
        GRAPHITRON_BINDING_CLAIM.NAMED, GRAPHITRON_BINDING_CLAIM.TARGET_NAME, GRAPHITRON_CLAIM.PRIORITY,
        GRAPHITRON_CLAIM.STAGE, GRAPHITRON_CLAIM.SOURCE_NAME, GRAPHITRON_CLAIM.SOURCE_LINE,
        GRAPHITRON_CLAIM.SOURCE_COLUMN, GRAPHITRON_CLAIM.ELEMENT_GRAPH_REF, GRAPHITRON_CLAIM.ELEMENT_COORDINATE_REF);

    /**
     * States the graph's binding claims: the subtype staged from its rule and the claims derived from
     * it, every binding claim having a subtype row; the subtype pruned, then the stage's claims, then
     * the claims merged before the subtype. Then the containers and the element slots, whose rules
     * read the merged subtype, and the slots each {@code @construct}'s mapping fills, which read the
     * element slots.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_CLAIM;
        var b = GRAPHITRON_BINDING_CLAIM;
        RuleText.fill(dsl, b, BINDING_KEY, BINDING_STAGE, "graphitron", STAGE, "graphitron_binding_claim_rule",
            graph);
        RuleText.fill(dsl, c, CLAIM_KEY, CLAIM_COLUMNS, dsl
            .select(CLAIM_COLUMNS.stream().map(BindingClaims::at).toList())
            .from(RuleText.staged(b).as("s")));
        RuleText.prune(dsl, b, BINDING_KEY, noCondition(), graph);
        RuleText.prune(dsl, c, CLAIM_KEY, c.STAGE.eq(STAGE), graph);
        RuleText.merge(dsl, c, CLAIM_KEY, CLAIM_KEY, CLAIM_COLUMNS, graph);
        RuleText.merge(dsl, b, BINDING_KEY, BINDING_KEY, BINDING_COLUMNS, graph);
        // A node id claim naming an interface or union that is no node, after the claims it details.
        var k = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        var containerKey = List.of(k.GRAPH_NAME, k.COORDINATE, k.KIND, k.CLAIMER);
        RuleText.stage(dsl, k, containerKey, containerKey, noCondition(), "graphitron", STAGE,
            "graphitron_binding_claim_container_rule", graph);
        // Which fields are their node's own id by convention, after the claims that keep a field from it.
        var oi = GRAPHITRON_NODE_OWN_ID_FIELD;
        RuleText.stage(dsl, oi, oi.getPrimaryKey().getFields(), List.of(oi.fields()), noCondition(),
            "graphitron", STAGE, "graphitron_node_own_id_field_rule", graph);
        // Which fields are a constructed node's own id, after the NODE_ID claims it reads and before
        // the element slots that give such a field its node's key slots.
        // A written @nodeId and an implicit id: ID are two rules, one fill.
        var ci = GRAPHITRON_CONSTRUCTED_NODE_ID;
        var idKey = ci.getPrimaryKey().getFields();
        List<Field<?>> idColumns = List.of(ci.GRAPH_NAME, ci.COORDINATE, ci.TYPE_NAME);
        RuleText.fill(dsl, ci, idKey, idColumns, "graphitron", STAGE,
            List.of("graphitron_constructed_node_id_rule", "graphitron_constructed_node_id_implicit_rule"),
            List.of(new Object[] {graph}, new Object[] {graph}));
        RuleText.prune(dsl, ci, idKey, noCondition(), graph);
        RuleText.merge(dsl, ci, idKey, idKey, idColumns, graph);
        // The type id each node id field of a built type encodes under, after the own ids it reads.
        var ti = GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
        RuleText.stage(dsl, ti, ti.getPrimaryKey().getFields(), List.of(ti.fields()), noCondition(),
            "graphitron", STAGE, "graphitron_constructed_id_type_id_rule", graph);
        // What each element reads by, after the COLUMN claims whose names it reads.
        var s = GRAPHITRON_ELEMENT_SLOT;
        RuleText.stage(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.POSITION),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.POSITION, s.SPELLING), noCondition(), "graphitron", STAGE,
            "graphitron_element_slot_rule", graph);
        // Which pair of each @construct's mapping fills which slot, after the slots it pairs with.
        var cs = GRAPHITRON_CONSTRUCT_SLOT;
        var constructKey = List.<Field<?>>of(cs.GRAPH_NAME, cs.COORDINATE, cs.ELEMENT_COORDINATE, cs.POSITION);
        RuleText.stage(dsl, cs, constructKey, List.of(cs.GRAPH_NAME, cs.COORDINATE, cs.ELEMENT_COORDINATE,
                cs.POSITION, cs.DIRECTIVE_NAME, cs.ORDINAL, cs.OWNER, cs.TARGET_KIND, cs.TARGET_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_construct_slot_rule", graph);
        // The slots each construct fills with a text, after the construct slots they read.
        var ft = GRAPHITRON_FIELD_SLOT_FILL_TYPE;
        var fillTypeKey = List.<Field<?>>of(ft.GRAPH_NAME, ft.COORDINATE, ft.ELEMENT_COORDINATE, ft.POSITION,
            ft.VALUE_TYPE, ft.KIND);
        RuleText.stage(dsl, ft, fillTypeKey, fillTypeKey, ft.KIND.eq("LITERAL"), "graphitron", STAGE,
            "graphitron_field_slot_fill_literal_type_rule", graph);
        // The members a polymorphic @nodeId names that are no node, which the member defect is raised from.
        EntryDefectMembers.derive(dsl, graph, EntryDefectMembers.BINDING_CLAIMS, STAGE);
        EntryDefects.derive(dsl, graph, EntryDefects.BINDING_CLAIM_MEMBER_PARTS, EntryDefects.BINDING_CLAIMS,
            EntryDefects.BINDING_CLAIM_FOREIGNS, EntryDefects.BINDING_CLAIM_CONSTRUCTS);
    }

    /** {@code column} of the staged subtype, which names the claim's columns as the claim does. */
    private static Field<?> at(Field<?> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}
