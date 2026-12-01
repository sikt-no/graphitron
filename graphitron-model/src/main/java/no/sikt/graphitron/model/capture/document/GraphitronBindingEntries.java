package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import no.sikt.graphitron.model.sink.BindBatch;
import graphql.language.StringValue;
import org.jooq.DSLContext;
import org.jooq.Rows;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_BINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedIn;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.excluded;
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
     * Makes {@code source}'s binding rows under {@code graph} be what {@code applications}, from
     * every site, now say.
     */
    static void write(DSLContext dsl, String graph, String source,
                      List<GraphQLAstEntries.Nested<Directive>> applications, LocalDateTime touchedAt) {
        bindings(dsl, graph, touchedAt, wrote(applied(applications, "field"), "name"));
        // Naming a node this subgraph knows and naming one another subgraph owns are two
        // assertions, each in a relation of its own; an application writing both forms writes both.
        var nodeIds = applied(applications, "nodeId");
        var foreign = nodeIds.stream().filter(application -> string(application, "typeId") != null).toList();
        nodeIds(dsl, graph, touchedAt, nodeIds.stream()
            .filter(application -> string(application, "typeName") != null
                || string(application, "typeId") == null)
            .toList());
        foreignNodeIds(dsl, graph, touchedAt, foreign);
        foreignNodeIdKeyColumns(dsl, graph, source, touchedAt, foreign);
        GraphitronAstEntries.sweep(dsl, graph, source, touchedAt, TABLES_TO_SWEEP);
    }

    /**
     * What the sweep deletes from, and the only thing that reads it. Listed rather than found by
     * prefix: a relation added above and not here would keep its stale rows silently.
     */
    private static final List<Table<?>> TABLES_TO_SWEEP = List.of(
        GRAPHITRON_AST_BINDING_ENTRY, GRAPHITRON_AST_NODE_ID_ENTRY,
        GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY, GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY);

    private static void bindings(DSLContext dsl, String graph, LocalDateTime touchedAt,
                                 List<Directive> applications) {
        var t = GRAPHITRON_AST_BINDING_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(touchedAt, t.TOUCHED_AT),
            application -> val(string(application, "name"), t.NAME_REF)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
                    t.TOUCHED_AT, t.NAME_REF)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT))
                .set(t.NAME_REF, excluded(t.NAME_REF)));
    }

    private static void nodeIds(DSLContext dsl, String graph, LocalDateTime touchedAt,
                                List<Directive> applications) {
        var t = GRAPHITRON_AST_NODE_ID_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(touchedAt, t.TOUCHED_AT),
            application -> val(string(application, "typeName"), t.NODE_TYPE_REF)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
                    t.TOUCHED_AT, t.NODE_TYPE_REF)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT))
                .set(t.NODE_TYPE_REF, excluded(t.NODE_TYPE_REF)));
    }

    /** A {@code @nodeId(typeId:)} naming a node another subgraph owns, by the typeId it encodes under. */
    private static void foreignNodeIds(DSLContext dsl, String graph, LocalDateTime touchedAt,
                                       List<Directive> applications) {
        var t = GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(touchedAt, t.TOUCHED_AT),
            application -> val(string(application, "typeId"), t.TYPE_ID)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
                    t.TOUCHED_AT, t.TYPE_ID)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT))
                .set(t.TYPE_ID, excluded(t.TYPE_ID)));
    }

    /**
     * A {@code keyColumns} list on a {@code @nodeId(typeId:)}, one row per string element, keyed where
     * the element was written; decoded as {@code @node}'s list is, in
     * {@link GraphitronTypeEntries}.
     */
    private static void foreignNodeIdKeyColumns(DSLContext dsl, String graph, String source,
                                         LocalDateTime touchedAt, List<Directive> applications) {
        var t = GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY;
        var listed = listedIn(applications, "keyColumns").stream()
            .filter(column -> column.node() instanceof StringValue).toList();
        GraphitronAstEntries.clearDisplaced(dsl, t, graph, source, listed);
        var rows = listed.stream().collect(Rows.toRowList(
            column -> val(graph, t.GRAPH_NAME),
            column -> GraphQLAstEntries.sourceName(column.node()),
            column -> GraphQLAstEntries.sourceLine(column.node()),
            column -> GraphQLAstEntries.sourceColumn(column.node()),
            column -> val(touchedAt, t.TOUCHED_AT),
            column -> GraphQLAstEntries.sourceLine(column.application()),
            column -> GraphQLAstEntries.sourceColumn(column.application()),
            column -> val(column.position(), t.POSITION),
            column -> val(((StringValue) column.node()).getValue(), t.COLUMN_REF)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
                    t.TOUCHED_AT, t.APPLICATION_LINE, t.APPLICATION_COLUMN, t.POSITION, t.COLUMN_REF)
                .values(markers)
                .onConflict(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN)
                .doUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT))
                .set(t.APPLICATION_LINE, excluded(t.APPLICATION_LINE))
                .set(t.APPLICATION_COLUMN, excluded(t.APPLICATION_COLUMN))
                .set(t.POSITION, excluded(t.POSITION))
                .set(t.COLUMN_REF, excluded(t.COLUMN_REF)));
    }
}
