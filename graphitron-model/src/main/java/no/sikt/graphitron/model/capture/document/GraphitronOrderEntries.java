package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.NullValue;
import graphql.language.ObjectValue;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ORDER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ORDER_FIELD_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.bool;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.inside;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedIn;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.stringOf;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.token;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.tokenOf;
import static org.jooq.impl.DSL.val;

/**
 * The ordering decode: what an {@code @order} on an enum value and a {@code @defaultOrder} on a field
 * say, into one pair of relations. The two directives write the same vocabulary, the three sorting
 * surfaces and the field list, and differ only in where they are written and in the application-level
 * direction {@code @defaultOrder} alone admits; which of them a row decodes is the application's name,
 * one join from its key, so one payload is stored once.
 *
 * <p>Keyed by the application's position, {@code graphql_ast_directive_application_entry}'s key, and
 * an element by its own value's position, with its application and index beside it.
 *
 * @see GraphitronAstEntries for what every site's decode holds in common
 */
final class GraphitronOrderEntries {

    private GraphitronOrderEntries() {}

    /**
     * Stages the ordering rows under {@code graph} that {@code applications}, the
     * {@code @order} and {@code @defaultOrder} applications of the document, now say.
     */
    static void write(GraphitronEntryStage stage, String graph, List<Directive> applications) {
        orders(stage, graph, applications);
        orderFields(stage, graph, applications);
    }

    /**
     * A row for every application and not only for those that wrote an argument, because the field
     * list is the child relation: an application that took that surface has its own columns null and
     * still has to be here for its elements to hang off.
     */
    private static void orders(GraphitronEntryStage stage, String graph,
                               List<Directive> applications) {
        var t = GRAPHITRON_AST_ORDER_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "index"), t.INDEX_REF),
            application -> val(bool(application, "primaryKey"), t.PRIMARY_KEY),
            application -> val(token(application, "direction"), t.DIRECTION),
            application -> val(fieldsWritten(application), t.FIELDS_WRITTEN)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.INDEX_REF,
            t.PRIMARY_KEY, t.DIRECTION, t.FIELDS_WRITTEN), rows);
    }

    private static boolean fieldsWritten(Directive application) {
        var fields = application.getArgument("fields");
        return fields != null && !(fields.getValue() instanceof NullValue);
    }

    /**
     * One row per object element of an application's field list, at its index. The index is unique
     * within its application, so an element moved to another index is pruned and written again
     * rather than updated, as {@link GraphitronEntryStage} prunes such a relation.
     */
    private static void orderFields(GraphitronEntryStage stage, String graph,
                                    List<Directive> applications) {
        var t = GRAPHITRON_AST_ORDER_FIELD_ENTRY;
        var elements = listedIn(applications, "fields").stream()
            .filter(listed -> listed.node() instanceof ObjectValue)
            .toList();
        var rows = elements.stream().collect(Rows.toRowList(
            element -> val(graph, t.GRAPH_NAME),
            element -> GraphQLAstEntries.sourceName(element.node()),
            element -> GraphQLAstEntries.sourceLine(element.node()),
            element -> GraphQLAstEntries.sourceColumn(element.node()),
            element -> GraphQLAstEntries.sourceLine(element.application()),
            element -> GraphQLAstEntries.sourceColumn(element.application()),
            element -> val(element.position(), t.POSITION),
            element -> val(stringOf(inside(object(element), "name")), t.NAME_REF),
            element -> val(stringOf(inside(object(element), "collate")), t.COLLATE),
            element -> val(tokenOf(inside(object(element), "direction")), t.DIRECTION),
            element -> val(shape(object(element)), t.SHAPE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.APPLICATION_LINE,
            t.APPLICATION_COLUMN, t.POSITION, t.NAME_REF, t.COLLATE, t.DIRECTION, t.SHAPE), rows);
    }

    private static ObjectValue object(GraphitronAstEntries.Listed element) {
        return (ObjectValue) element.node();
    }

    /**
     * Which key the element names: a name alone a column, with a path a column read through it; a
     * method without a name is METHOD, captured so it can be refused; anything else, neither or both
     * of name and method, names no one key.
     */
    private static String shape(ObjectValue element) {
        boolean name = written(element, "name");
        boolean method = written(element, "method");
        if (name && !method) {
            return written(element, "path") ? "PATH" : "COLUMN";
        }
        return method && !name ? "METHOD" : "MALFORMED";
    }

    /** Whether the element writes the field, an explicit null being no value written. */
    private static boolean written(ObjectValue element, String field) {
        var value = inside(element, field);
        return value != null && !(value instanceof NullValue);
    }
}
