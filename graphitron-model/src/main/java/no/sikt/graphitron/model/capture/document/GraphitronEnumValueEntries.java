package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_INDEX_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.val;

/**
 * The enum-value site's half of the decode: what a directive written on an enum value meant.
 *
 * <p>Keyed by the application's own position, which is
 * {@code graphql_ast_directive_application_entry}'s key, so a row here is the decode of exactly one
 * row there. Which value the directive was written on, and in which file, is one join away rather
 * than a column.
 *
 * <p>Three directive names reach this site and every one carries an argument, which is unusual and
 * follows from what the site is for. An enum value carrying a graphitron directive is a sorting
 * vocabulary rather than a schema element the generator emits, so every directive admitted here
 * exists to carry an argument and none of them is a marker. One gets a relation here, the deprecated
 * {@code @index}. {@code @order} writes the vocabulary {@code @defaultOrder} writes at the field site,
 * so both are one decode, {@link GraphitronOrderEntries}; the name a {@code @field} writes is one
 * fact at every site, written by {@link GraphitronBindingEntries}.
 *
 * @see GraphitronAstEntries for what every site's decode holds in common
 */
final class GraphitronEnumValueEntries {

    private GraphitronEnumValueEntries() {}

    /**
     * Stages the enum-value rows under {@code graph} that {@code document}'s
     * applications now say.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        indexes(stage, graph, wrote(applied(applications, "index"), "name"));
    }

    private static void indexes(GraphitronEntryStage stage, String graph,
                                List<Directive> applications) {
        var t = GRAPHITRON_AST_INDEX_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "name"), t.INDEX_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.INDEX_REF), rows);
    }

}
