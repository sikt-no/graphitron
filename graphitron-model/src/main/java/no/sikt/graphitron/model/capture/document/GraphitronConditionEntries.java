package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CONDITION_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.bool;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.naming;
import static org.jooq.impl.DSL.val;

/**
 * What a {@code @condition} application wrote beyond the code it names, wherever it was written.
 *
 * <p>Not a site's writer: an output field, an argument and an input field each take the directive,
 * and what it writes beside its reference, the override flag, is one fact at all three, so every
 * application is read at once and lands in one relation. The class and method are the code
 * reference's, and the argMapping the pair relation's. Keyed by the application's own position, so
 * which element the directive was written on, and through it the site, is one join away.
 */
final class GraphitronConditionEntries {

    private GraphitronConditionEntries() {}

    /**
     * Stages the condition rows under {@code graph} that {@code applications}, from every site, now
     * say: one per application naming a class, as the code reference is written.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        var t = GRAPHITRON_AST_CONDITION_ENTRY;
        var rows = naming(applied(applications, "condition"), "condition").stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(bool(application, "override"), t.OVERRIDE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.OVERRIDE), rows);
    }
}
