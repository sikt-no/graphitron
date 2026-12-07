package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.read.StoreHandle;

import java.nio.file.Path;
import java.util.OptionalInt;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_LINT_DISABLED_RULE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTPUT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_SUPPLIED;

/**
 * The parts of a graph's build configuration the generator reads off the store: where it writes,
 * the largest page a connection serves, the lint rules it disables and whether it supplies a session.
 *
 * <p>The jOOQ queries live here rather than in {@link GraphQLRewriteGenerator}, so that the plugin can
 * load and link the generator in a realm whose jOOQ is not the one graphitron was compiled against,
 * and refuse that realm by name, before any jOOQ type is resolved.
 */
final class GraphConfiguration {

    private GraphConfiguration() {}

    /** Where a generating run writes: its root package, its source root and its resource root. */
    record Written(String outputPackage, Path sources, Path resources) {}

    /**
     * Where this run writes, as its configuration states it. A generating run always states it, so a
     * graph without the row is a capture that lost it rather than a run with nowhere to write.
     */
    static Written written(StoreHandle store) {
        var o = STORE_GRAPH_OUTPUT;
        var row = store.dsl().select(o.OUTPUT_PACKAGE, o.OUTPUT_DIRECTORY, o.RESOURCES_DIRECTORY).from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()))
            .fetchOptional(r -> new Written(r.value1(), Path.of(r.value2()), Path.of(r.value3())));
        return row.orElseThrow(() -> new IllegalStateException("Graphitron generator bug (output): graph '"
            + store.graphName() + "' is generating but its configuration states nowhere to write"));
    }

    /** The largest page the graph's build lets a connection serve, where it set one. */
    static OptionalInt maxPageSize(StoreHandle store) {
        var m = STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
        var max = store.dsl().select(m.MAX_PAGE_SIZE).from(m).where(m.GRAPH_NAME.eq(store.graphName()))
            .fetchOne(m.MAX_PAGE_SIZE);
        return max == null ? OptionalInt.empty() : OptionalInt.of(max);
    }

    /** The rule ids and warning codes the graph's {@code <lint>} block disables. */
    static Set<String> disabledRuleIds(StoreHandle store) {
        var d = STORE_GRAPH_LINT_DISABLED_RULE;
        return Set.copyOf(store.dsl().select(d.RULE_ID).from(d).where(d.GRAPH_NAME.eq(store.graphName()))
            .fetch(d.RULE_ID));
    }

    /** Whether the graph's configuration supplies a session. */
    static boolean sessionSupplied(StoreHandle store) {
        return store.dsl().fetchExists(STORE_GRAPH_SESSION_SUPPLIED,
            STORE_GRAPH_SESSION_SUPPLIED.GRAPH_NAME.eq(store.graphName()));
    }
}
