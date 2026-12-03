package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * The writer of {@code graphitron_defect}, in the staged merge of whichever subtype a stage raises:
 * {@code graphitron_entry_defect} at a written position, {@code graphitron_module_defect} at a
 * workspace module read stale.
 *
 * <p>A stage stages its subtype's rows first, a stage table carrying no foreign key, keyed so that it
 * holds the place the subtype generates; this derives the supertype's rows from those staged rows,
 * prunes the subtype's rows and then the supertype's rows of the stage that the reading no longer
 * states, leaf to root, and merges the supertype and then the subtype, root to leaf. A supertype row
 * pruned takes whatever still hangs off it by cascade.
 */
public final class DefectSupertype {

    private DefectSupertype() {}

    /** The supertype's key, which is every column it has. */
    public static final List<Field<?>> KEY = List.of(GRAPHITRON_DEFECT.GRAPH_NAME, GRAPHITRON_DEFECT.PLACE,
        GRAPHITRON_DEFECT.CODE, GRAPHITRON_DEFECT.STAGE);

    /**
     * Writes {@code stage}'s defects of {@code subtype} in the graph from the subtype's filled stage
     * table, whose rows name the supertype's columns as the supertype does. {@code identity} is what
     * the subtype is pruned and merged on, and {@code columns} the subtype's written columns, as
     * {@link RuleText#merge(DSLContext, Table, List, List, List, String)} takes them.
     */
    public static void stage(DSLContext dsl, String graph, String stage, Table<?> subtype,
                             List<? extends Field<?>> identity, List<? extends Field<?>> columns) {
        var d = GRAPHITRON_DEFECT;
        RuleText.fill(dsl, d, KEY, KEY, dsl
            .selectDistinct(staged(d.GRAPH_NAME), staged(d.PLACE), staged(d.CODE), staged(d.STAGE))
            .from(RuleText.staged(subtype).as("s")));
        RuleText.prune(dsl, subtype, identity, subtype.field(d.STAGE.getName(), String.class).eq(stage), graph);
        RuleText.prune(dsl, d, KEY, d.STAGE.eq(stage), graph);
        RuleText.merge(dsl, d, KEY, KEY, KEY, graph);
        RuleText.merge(dsl, subtype, identity, identity, columns, graph);
    }

    /** {@code column} of the staged subtype, which names the supertype's columns as the supertype does. */
    private static <T> Field<T> staged(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}
