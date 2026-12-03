package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.StringValue;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_BINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedIn;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.val;

/**
 * What a {@code @field} or {@code @nodeId} application wrote, wherever it was written.
 *
 * <p>Not a site's writer: the name a {@code @field} writes and the node type a {@code @nodeId}
 * writes are each one fact at every site the definition admits, so both are read off every
 * application at once and land in one relation each. Keyed by the application's own position, so
 * which element the directive was written on, and through it the site, is one join away.
 */
final class GraphitronBindingEntries {

    private GraphitronBindingEntries() {}

    /**
     * Stages the binding rows under {@code graph} that {@code applications}, from
     * every site, now say.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        bindings(stage, graph, wrote(applied(applications, "field"), "name"));
        // Naming a node this subgraph knows and naming one another subgraph owns are two
        // assertions, each in a relation of its own; an application writing both forms writes both.
        var nodeIds = applied(applications, "nodeId");
        var foreign = nodeIds.stream().filter(application -> string(application, "typeId") != null).toList();
        nodeIds(stage, graph, nodeIds.stream()
            .filter(application -> string(application, "typeName") != null
                || string(application, "typeId") == null)
            .toList());
        foreignNodeIds(stage, graph, foreign);
        foreignNodeIdKeyColumns(stage, graph, foreign);
    }

    private static void bindings(GraphitronEntryStage stage, String graph,
                                 List<Directive> applications) {
        var t = GRAPHITRON_AST_BINDING_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "name"), t.NAME_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.NAME_REF), rows);
    }

    private static void nodeIds(GraphitronEntryStage stage, String graph,
                                List<Directive> applications) {
        var t = GRAPHITRON_AST_NODE_ID_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "typeName"), t.NODE_TYPE_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.NODE_TYPE_REF),
            rows);
    }

    /** A {@code @nodeId(typeId:)} naming a node another subgraph owns, by the typeId it encodes under. */
    private static void foreignNodeIds(GraphitronEntryStage stage, String graph,
                                       List<Directive> applications) {
        var t = GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "typeId"), t.TYPE_ID)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TYPE_ID), rows);
    }

    /**
     * A {@code keyColumns} list on a {@code @nodeId(typeId:)}, one row per string element, keyed where
     * the element was written; decoded as {@code @node}'s list is, in
     * {@link GraphitronTypeEntries}.
     */
    private static void foreignNodeIdKeyColumns(GraphitronEntryStage stage, String graph, List<Directive> applications) {
        var t = GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY;
        var listed = listedIn(applications, "keyColumns").stream()
            .filter(column -> column.node() instanceof StringValue).toList();
        var rows = listed.stream().collect(Rows.toRowList(
            column -> val(graph, t.GRAPH_NAME),
            column -> GraphQLAstEntries.sourceName(column.node()),
            column -> GraphQLAstEntries.sourceLine(column.node()),
            column -> GraphQLAstEntries.sourceColumn(column.node()),
            column -> GraphQLAstEntries.sourceLine(column.application()),
            column -> GraphQLAstEntries.sourceColumn(column.application()),
            column -> val(column.position(), t.POSITION),
            column -> val(((StringValue) column.node()).getValue(), t.COLUMN_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.APPLICATION_LINE,
            t.APPLICATION_COLUMN, t.POSITION, t.COLUMN_REF), rows);
    }
}
