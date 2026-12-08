package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * The writer of {@code graphitron_defect} and {@code graphitron_defect_detail}, in the staged merge of
 * whichever subtype a stage raises: {@code graphitron_entry_defect} at a written position,
 * {@code graphitron_module_defect} at a workspace module read stale, {@code graphitron_configuration_defect}
 * at a configuration parameter.
 *
 * <p>A stage stages its subtype's rows first, a stage table carrying no foreign key, keyed so that it
 * holds the place and the kind the subtype generates, and wider than the subtype by the {@link #DETAIL}
 * a defect's message quotes, null where the code says everything. A defect has one or more details,
 * in the order of what it names: a staged row's detail is its part 0, and a stage whose defect names
 * several things, an argMapping string's refused entries, hands the parts in beside it. This derives
 * the supertype's rows and the details from those, prunes the subtype's rows, the
 * details and then the supertype's rows of the stage that the reading no longer states, leaf to root,
 * and merges the supertype, the details and then the subtype, root to leaf. A supertype row pruned
 * takes whatever still hangs off it by cascade.
 */
public final class DefectSupertype {

    private DefectSupertype() {}

    /** The supertype's key, which the detail shares. */
    public static final List<Field<?>> KEY = List.of(GRAPHITRON_DEFECT.GRAPH_NAME, GRAPHITRON_DEFECT.PLACE,
        GRAPHITRON_DEFECT.CODE, GRAPHITRON_DEFECT.STAGE);

    /**
     * The detail a defect's message quotes, a column of {@code graphitron_defect_detail}: a subtype's
     * stage table carries it beside the subtype's own columns, named as the detail relation names it.
     */
    public static final Field<String> DETAIL = GRAPHITRON_DEFECT_DETAIL.DETAIL;

    /** The supertype's columns: its key and the kind the subtype pins. */
    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_DEFECT.GRAPH_NAME, GRAPHITRON_DEFECT.PLACE,
        GRAPHITRON_DEFECT.CODE, GRAPHITRON_DEFECT.STAGE, GRAPHITRON_DEFECT.KIND);

    /** The detail relation's key, the defect's and the part. */
    private static final List<Field<?>> DETAIL_KEY = List.of(GRAPHITRON_DEFECT_DETAIL.GRAPH_NAME,
        GRAPHITRON_DEFECT_DETAIL.PLACE, GRAPHITRON_DEFECT_DETAIL.CODE, GRAPHITRON_DEFECT_DETAIL.STAGE,
        GRAPHITRON_DEFECT_DETAIL.PART);

    /**
     * The detail relation's columns, in the order a stage's {@code parts} select names them: the
     * defect's key, the part and the detail.
     */
    public static final List<Field<?>> DETAIL_COLUMNS = List.of(GRAPHITRON_DEFECT_DETAIL.GRAPH_NAME,
        GRAPHITRON_DEFECT_DETAIL.PLACE, GRAPHITRON_DEFECT_DETAIL.CODE, GRAPHITRON_DEFECT_DETAIL.STAGE,
        GRAPHITRON_DEFECT_DETAIL.PART, GRAPHITRON_DEFECT_DETAIL.DETAIL);

    /**
     * Writes {@code stage}'s defects of {@code subtype} in the graph from the subtype's filled stage
     * table, whose rows name the supertype's columns, and {@link #DETAIL}, as the supertype and the
     * detail relation do. {@code identity} is what the subtype is pruned and merged on, and
     * {@code columns} the subtype's own written columns, which leave the detail out, as
     * {@link RuleText#merge(DSLContext, Table, List, List, List, String)} takes them.
     */
    public static void stage(DSLContext dsl, String graph, String stage, Table<?> subtype,
                             List<? extends Field<?>> identity, List<? extends Field<?>> columns) {
        stage(dsl, graph, stage, subtype, identity, columns, null);
    }

    /**
     * {@link #stage(DSLContext, String, String, Table, List, List)} for a stage whose defects name
     * several things: {@code parts} yields further details in {@link #DETAIL_COLUMNS}' order, each a
     * part of a defect the stage staged, which are staged beside the part 0 the staged rows give.
     */
    public static void stage(DSLContext dsl, String graph, String stage, Table<?> subtype,
                             List<? extends Field<?>> identity, List<? extends Field<?>> columns,
                             org.jooq.Select<?> parts) {
        var d = GRAPHITRON_DEFECT;
        var x = GRAPHITRON_DEFECT_DETAIL;
        RuleText.fill(dsl, d, KEY, COLUMNS, dsl
            .selectDistinct(staged(d.GRAPH_NAME), staged(d.PLACE), staged(d.CODE), staged(d.STAGE),
                staged(d.KIND))
            .from(RuleText.staged(subtype).as("s")));
        RuleText.fill(dsl, x, DETAIL_KEY, DETAIL_COLUMNS, dsl
            .selectDistinct(staged(x.GRAPH_NAME), staged(x.PLACE), staged(x.CODE), staged(x.STAGE),
                org.jooq.impl.DSL.inline(0).as(x.PART.getName()), staged(x.DETAIL))
            .from(RuleText.staged(subtype).as("s"))
            .where(staged(x.DETAIL).isNotNull()));
        if (parts != null) {
            dsl.insertInto(RuleText.staged(x))
                .columns(DETAIL_COLUMNS.stream().map(c -> field(name(c.getName()))).toList())
                .select(parts)
                .execute();
        }
        RuleText.prune(dsl, subtype, identity, subtype.field(d.STAGE.getName(), String.class).eq(stage), graph);
        RuleText.prune(dsl, x, DETAIL_KEY, x.STAGE.eq(stage), graph);
        RuleText.prune(dsl, d, KEY, d.STAGE.eq(stage), graph);
        RuleText.merge(dsl, d, KEY, KEY, COLUMNS, graph);
        RuleText.merge(dsl, x, DETAIL_KEY, DETAIL_KEY, DETAIL_COLUMNS, graph);
        RuleText.merge(dsl, subtype, identity, identity, columns, graph);
    }

    /** {@code column} of the staged subtype, which names the supertype's columns as the supertype does. */
    private static <T> Field<T> staged(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}
