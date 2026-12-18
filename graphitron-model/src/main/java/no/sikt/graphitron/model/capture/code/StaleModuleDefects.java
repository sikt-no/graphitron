package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.derive.DefectSupertype;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_MODULE_DEFECT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MODULE;
import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.inline;

/**
 * The writer of {@code graphitron_module_defect}: each classpath entry of a graph's run that is a
 * workspace module read stale, read from a copy installed for want of output or from output older
 * than the module's newest source, and the {@code graphitron_defect} row above it.
 *
 * <p>The classpath gatherer's one anchor stage, {@code stale-modules}, raising its codes from its rule
 * file as its one statement. It runs at two cadences, because the facts it compares are written at
 * two: a capture runs it once the entries' classes are written and vouched for, and a dev session's
 * source refresh runs it again for every graph reading a module whose sources the walk measured, the
 * walk being what moves {@code java_source_root} without a capture.
 */
public final class StaleModuleDefects {

    private StaleModuleDefects() {}

    /** The stage's {@code meta_stage} name, which its rows carry. */
    public static final String STAGE = "stale-modules";

    private static final String RULE = "graphitron_module_defect_rule";

    /** What a row is pruned and merged on: the entry, and the columns it cannot change in place. */
    private static final List<Field<?>> IDENTITY = List.of(GRAPHITRON_MODULE_DEFECT.GRAPH_NAME,
        GRAPHITRON_MODULE_DEFECT.SOURCE_NAME, GRAPHITRON_MODULE_DEFECT.COORDINATE, GRAPHITRON_MODULE_DEFECT.CODE);

    /** The stage table's key: the entry, and the place and kind the relation generates, which the supertype reads. */
    private static final List<Field<?>> STAGE_KEY = List.of(GRAPHITRON_MODULE_DEFECT.GRAPH_NAME,
        GRAPHITRON_MODULE_DEFECT.SOURCE_NAME, GRAPHITRON_MODULE_DEFECT.PLACE, GRAPHITRON_MODULE_DEFECT.KIND);

    /** The relation's own written columns, which it is merged on. */
    private static final List<Field<?>> OWN_COLUMNS = List.of(GRAPHITRON_MODULE_DEFECT.GRAPH_NAME,
        GRAPHITRON_MODULE_DEFECT.SOURCE_NAME, GRAPHITRON_MODULE_DEFECT.COORDINATE, GRAPHITRON_MODULE_DEFECT.CODE,
        GRAPHITRON_MODULE_DEFECT.STAGE, GRAPHITRON_MODULE_DEFECT.SOURCES_MODIFIED,
        GRAPHITRON_MODULE_DEFECT.OUTPUT_MODIFIED);

    /** The columns the rule's select list names, in order: the relation's, and the supertype's detail. */
    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_MODULE_DEFECT.GRAPH_NAME,
        GRAPHITRON_MODULE_DEFECT.SOURCE_NAME, GRAPHITRON_MODULE_DEFECT.COORDINATE, GRAPHITRON_MODULE_DEFECT.CODE,
        GRAPHITRON_MODULE_DEFECT.STAGE, GRAPHITRON_MODULE_DEFECT.SOURCES_MODIFIED,
        GRAPHITRON_MODULE_DEFECT.OUTPUT_MODIFIED, DefectSupertype.DETAIL);

    /** The stage at a capture's instant, which it does not read: what it compares carries its own times. */
    static void write(DSLContext dsl, String graph, LocalDateTime readAt) {
        write(dsl, graph);
    }

    /** Writes the graph's module defects, pruning the ones the store no longer states. */
    public static void write(DSLContext dsl, String graph) {
        RuleText.fill(dsl, GRAPHITRON_MODULE_DEFECT, STAGE_KEY, COLUMNS, ClasspathSourceCapture.GATHERER, STAGE,
            RULE, graph);
        DefectSupertype.stage(dsl, graph, STAGE, DefectSupertype.Subtype.MODULE, IDENTITY, OWN_COLUMNS);
    }

    /**
     * Writes the module defects of every graph reading a module whose {@code src/main/java} is one of
     * {@code sourceRoots}, each graph in a transaction of its own: what a source walk owes once it has
     * measured those roots.
     */
    public static void refresh(DSLContext dsl, List<Path> sourceRoots) {
        var roots = sourceRoots.stream().map(root -> root.toAbsolutePath().normalize().toString()).toList();
        if (roots.isEmpty()) {
            return;
        }
        var m = STORE_GRAPH_MODULE;
        var graphs = dsl.selectDistinct(m.GRAPH_NAME).from(m)
            .where(concat(m.BASE_DIRECTORY, inline("/src/main/java")).in(roots))
            .orderBy(m.GRAPH_NAME)
            .fetch(m.GRAPH_NAME);
        for (String graph : graphs) {
            dsl.transaction(tx -> write(tx.dsl(), graph));
        }
    }
}
