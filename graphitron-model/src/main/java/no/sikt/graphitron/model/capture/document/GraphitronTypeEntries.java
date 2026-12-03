package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.ObjectValue;
import graphql.language.StringValue;
import no.sikt.graphitron.model.grammar.QualifiedNameGrammar;
import no.sikt.graphitron.model.grammar.FieldSetGrammar;
import org.jooq.Rows;
import org.jooq.Table;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_DISCRIMINATE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_DISCRIMINATOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ENUM_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_GENERATED_SCALAR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_SEGMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_SELECTION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_LEGACYKEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_SCALAR_TYPE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_TABLE_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.bool;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.classPart;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.elementsOf;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.fieldPart;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.inside;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedIn;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.naming;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.ofKind;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.token;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.stringOf;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.tokenOf;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.val;

/**
 * The type site's half of the decode: what a directive written on a type declaration meant.
 *
 * <p>Keyed by the application's own position, which is {@code graphql_ast_directive_application_entry}'s
 * key, so a row here is the decode of exactly one row there. Which declaration the directive was
 * written on, and in which file, is one join away rather than a column.
 *
 * <p>The type-site directives this writes are {@code @table}, {@code @scalarType},
 * {@code @generatedScalar}, {@code @enum},
 * {@code @error}, {@code @node}, {@code @discriminate}, {@code @discriminator} and
 * federation's {@code @key}. {@code @error}'s row carries its key and nothing else, its only
 * argument being the handler list; it is there for the handlers to hang off. A handler is one row
 * of a supertype naming its kind, its index and the application holding it, and one row of that
 * kind's own relation where the kind has one, because the kind decides which of the input's six
 * fields mean anything: GENERIC matches by class identity and DATABASE by vendor code or SQL
 * state, so each has one. VALIDATION carries nothing beyond its kind, so it is the supertype row
 * alone. Every GENERIC and DATABASE element is a row of its kind's relation whatever it carries.
 * {@code @defaultTenant}, no longer supported and rejected by the classifier, reaches this site too
 * and gets no relation: it declares no argument, so its applied-directive row is the whole fact.
 *
 * @see GraphitronAstEntries for what every site's decode holds in common
 */
final class GraphitronTypeEntries {

    private GraphitronTypeEntries() {}

    /**
     * Stages the type-site rows under {@code graph} that {@code document}'s
     * applications now say.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        tables(stage, graph, wrote(applied(applications, "table"), "name"));
        scalarTypes(stage, graph, wrote(applied(applications, "scalarType"), "scalar"));
        generatedScalars(stage, graph, token(applied(applications, "generatedScalar"), "kind"));
        enums(stage, graph, naming(applied(applications, "enum"), "enumReference"));
        var errors = applied(applications, "error");
        errors(stage, graph, errors);
        var listed = listedIn(errors, "handlers").stream()
            .filter(handler -> handler.node() instanceof ObjectValue).toList();
        handlers(stage, graph, listed);
        var handlers = elementsOf(errors, "handlers");
        genericHandlers(stage, graph, ofKind(handlers, "GENERIC"));
        databaseHandlers(stage, graph, ofKind(handlers, "DATABASE"));

        var nodes = applied(applications, "node");
        nodes(stage, graph, nodes);
        nodeKeyColumns(stage, graph, nodes, "keyColumns",
            GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY);
        nodeKeyColumns(stage, graph, nodes, "legacyKeyColumns",
            GRAPHITRON_AST_NODE_LEGACYKEYCOLUMN_ENTRY);

        discriminates(stage, graph, wrote(applied(applications, "discriminate"), "on"));
        discriminators(stage, graph,
            wrote(applied(applications, "discriminator"), "value"));

        var keys = wrote(applied(applications, "key"), "fields");
        federationKeys(stage, graph, keys);
        var selections = selectionsOf(keys);
        federationKeySelections(stage, graph, selections);
        federationKeySegments(stage, graph, selections);
    }

    private static void tables(GraphitronEntryStage stage, String graph,
                               List<Directive> applications) {
        var t = GRAPHITRON_AST_TABLE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "name"), t.TABLE_REF),
            application -> val(QualifiedNameGrammar.namespacePart(string(application, "name")),
                t.TABLE_REF_NAMESPACE_PART),
            application -> val(QualifiedNameGrammar.namePart(string(application, "name")),
                t.TABLE_REF_NAME_PART)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_REF,
            t.TABLE_REF_NAMESPACE_PART, t.TABLE_REF_NAME_PART), rows);
    }

    private static void scalarTypes(GraphitronEntryStage stage, String graph,
                                    List<Directive> applications) {
        var t = GRAPHITRON_AST_SCALAR_TYPE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "scalar"), t.SCALAR_REF),
            application -> val(classPart(string(application, "scalar")), t.SCALAR_REF_CLASS_PART),
            application -> val(fieldPart(string(application, "scalar")), t.SCALAR_REF_FIELD_PART)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.SCALAR_REF,
            t.SCALAR_REF_CLASS_PART, t.SCALAR_REF_FIELD_PART), rows);
    }

    private static void generatedScalars(GraphitronEntryStage stage, String graph,
                                         List<Directive> applications) {
        var t = GRAPHITRON_AST_GENERATED_SCALAR_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(token(application, "kind"), t.KIND)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.KIND), rows);
    }

    private static void enums(GraphitronEntryStage stage, String graph,
                              List<Directive> applications) {
        var t = GRAPHITRON_AST_ENUM_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(inside(application, "enumReference", "className"), t.CLASS_NAME),
            application -> val(inside(application, "enumReference", "method"), t.METHOD),
            application -> val(inside(application, "enumReference", "argMapping"), t.ARGMAPPING)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CLASS_NAME,
            t.METHOD, t.ARGMAPPING), rows);
    }

    /** A row for every application, the handler list being the child relation it hangs off. */
    private static void errors(GraphitronEntryStage stage, String graph,
                               List<Directive> applications) {
        var t = GRAPHITRON_AST_ERROR_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN), rows);
    }

    /**
     * Every object element of the list, with its kind and its index. Only an admitted application
     * reaches here, so the kind is one of the three the table's CHECK names.
     */
    private static void handlers(GraphitronEntryStage stage, String graph,
                                 List<GraphitronAstEntries.Listed> handlers) {
        var t = GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
        var rows = handlers.stream().collect(Rows.toRowList(
            handler -> val(graph, t.GRAPH_NAME),
            handler -> GraphQLAstEntries.sourceName(handler.node()),
            handler -> GraphQLAstEntries.sourceLine(handler.node()),
            handler -> GraphQLAstEntries.sourceColumn(handler.node()),
            handler -> GraphQLAstEntries.sourceLine(handler.application()),
            handler -> GraphQLAstEntries.sourceColumn(handler.application()),
            handler -> val(handler.position(), t.POSITION),
            handler -> val(tokenOf(inside((ObjectValue) handler.node(), "handler")), t.HANDLER)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.APPLICATION_LINE,
            t.APPLICATION_COLUMN, t.POSITION, t.HANDLER), rows);
    }

    private static void genericHandlers(GraphitronEntryStage stage, String graph,
                                        List<GraphitronAstEntries.Element> handlers) {
        var t = GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
        var rows = handlers.stream().collect(Rows.toRowList(
            handler -> val(graph, t.GRAPH_NAME),
            handler -> GraphQLAstEntries.sourceName(handler.node()),
            handler -> GraphQLAstEntries.sourceLine(handler.node()),
            handler -> GraphQLAstEntries.sourceColumn(handler.node()),
            handler -> val(stringOf(inside(handler.node(), "className")), t.CLASS_NAME),
            handler -> val(stringOf(inside(handler.node(), "matches")), t.MATCHES),
            handler -> val(stringOf(inside(handler.node(), "description")), t.DESCRIPTION)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CLASS_NAME,
            t.MATCHES, t.DESCRIPTION), rows);
    }

    private static void databaseHandlers(GraphitronEntryStage stage, String graph,
                                         List<GraphitronAstEntries.Element> handlers) {
        var t = GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
        var rows = handlers.stream().collect(Rows.toRowList(
            handler -> val(graph, t.GRAPH_NAME),
            handler -> GraphQLAstEntries.sourceName(handler.node()),
            handler -> GraphQLAstEntries.sourceLine(handler.node()),
            handler -> GraphQLAstEntries.sourceColumn(handler.node()),
            handler -> val(stringOf(inside(handler.node(), "code")), t.CODE),
            handler -> val(stringOf(inside(handler.node(), "sqlState")), t.SQL_STATE),
            handler -> val(stringOf(inside(handler.node(), "matches")), t.MATCHES),
            handler -> val(stringOf(inside(handler.node(), "description")), t.DESCRIPTION)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.SQL_STATE,
            t.MATCHES, t.DESCRIPTION), rows);
    }

    /**
     * A row for every application and not only for those that wrote an argument. Every argument is
     * optional, an author writing a bare {@code @node} is asking for the type's own name, the
     * database's own key and a node this subgraph resolves, and the key-column list is the child
     * relation its elements hang off.
     */
    private static void nodes(GraphitronEntryStage stage, String graph,
                              List<Directive> applications) {
        var t = GRAPHITRON_AST_NODE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "typeId"), t.TYPE_ID),
            application -> val(bool(application, "resolvable"), t.RESOLVABLE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TYPE_ID,
            t.RESOLVABLE), rows);
    }

    /**
     * The key columns, which are a list of bare strings rather than of object literals. Each row
     * names the element it decodes, the application holding it and the index it was written at,
     * that index being the place the column takes inside an id; a reader asking for a type's key
     * reads it here rather than joining the element's row for it.
     *
     * <p>Both list arguments of {@code @node} decode this way, the current key and the legacy one,
     * into twin relations of one shape: {@code table} is the argument's relation, its columns read
     * off by name ({@link Table#field(org.jooq.Field)}) since the twins are distinct generated types.
     */
    private static void nodeKeyColumns(GraphitronEntryStage stage, String graph, List<Directive> applications,
                                       String argument, Table<?> table) {
        var k = GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY;
        var graphName = table.field(k.GRAPH_NAME);
        var applicationLine = table.field(k.APPLICATION_LINE);
        var applicationColumn = table.field(k.APPLICATION_COLUMN);
        var position = table.field(k.POSITION);
        var columnRef = table.field(k.COLUMN_REF);
        var listed = listedIn(applications, argument).stream()
            .filter(column -> column.node() instanceof StringValue).toList();
        var rows = listed.stream().collect(Rows.toRowList(
            column -> val(graph, graphName),
            column -> GraphQLAstEntries.sourceName(column.node()),
            column -> GraphQLAstEntries.sourceLine(column.node()),
            column -> GraphQLAstEntries.sourceColumn(column.node()),
            column -> GraphQLAstEntries.sourceLine(column.application()),
            column -> GraphQLAstEntries.sourceColumn(column.application()),
            column -> val(column.position(), position),
            column -> val(((StringValue) column.node()).getValue(), columnRef)));
        stage.add(table, List.of(graphName, table.field(k.SOURCE_NAME), table.field(k.SOURCE_LINE),
            table.field(k.SOURCE_COLUMN), applicationLine, applicationColumn, position, columnRef), rows);
    }

    /**
     * The interface or union end of the discriminating pair: which column decides the subtype.
     *
     * <p>Filtered on the argument although the definition requires it, which costs nothing and says
     * what the NOT NULL column needs: an application that wrote no {@code on} is refused as illegal
     * before it reaches this writer, so the filter removes nothing a legal corpus contains.
     */
    private static void discriminates(GraphitronEntryStage stage, String graph,
                                      List<Directive> applications) {
        var t = GRAPHITRON_AST_DISCRIMINATE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "on"), t.ON_COLUMN)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.ON_COLUMN), rows);
    }

    /** The subtype end: which value of that column means this object. */
    private static void discriminators(GraphitronEntryStage stage, String graph,
                                       List<Directive> applications) {
        var t = GRAPHITRON_AST_DISCRIMINATOR_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "value"), t.DISCRIMINATOR_VALUE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
            t.DISCRIMINATOR_VALUE), rows);
    }

    /**
     * Federation's {@code @key}, whose field set is kept whole here and parsed into the two
     * relations below.
     *
     * <p>The string stays because the parse is a reading of it: an emitter re-declaring the
     * directive wants what the author typed, and a reader wanting the key's shape takes the rows.
     */
    private static void federationKeys(GraphitronEntryStage stage, String graph,
                                       List<Directive> applications) {
        var t = GRAPHITRON_AST_FEDERATION_KEY_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "fields"), t.FIELDS_SDL),
            application -> val(bool(application, "resolvable"), t.RESOLVABLE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.FIELDS_SDL,
            t.RESOLVABLE), rows);
    }

    /** One leaf selection of one application's field set, at the index the parse gave it. */
    private record Selection(Directive application, int position, List<String> segments) {}

    /**
     * Every application's field set, parsed. The grammar yields an ordered list and a relation
     * holds a set, so each selection carries its index.
     */
    private static List<Selection> selectionsOf(List<Directive> applications) {
        var selections = new ArrayList<Selection>();
        for (Directive application : applications) {
            int position = 0;
            for (List<String> segments : FieldSetGrammar.paths(string(application, "fields"))) {
                selections.add(new Selection(application, position++, segments));
            }
        }
        return selections;
    }

    private static void federationKeySelections(GraphitronEntryStage stage, String graph,
                                                List<Selection> selections) {
        var t = GRAPHITRON_AST_FEDERATION_KEY_SELECTION_ENTRY;
        var rows = selections.stream().collect(Rows.toRowList(
            selection -> val(graph, t.GRAPH_NAME),
            selection -> GraphQLAstEntries.sourceName(selection.application()),
            selection -> GraphQLAstEntries.sourceLine(selection.application()),
            selection -> GraphQLAstEntries.sourceColumn(selection.application()),
            selection -> val(selection.position(), t.POSITION)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION), rows);
    }

    /** One segment of one parsed selection, at its depth from the outermost inward. */
    private record Segment(Selection selection, int depth, String name) {}

    private static void federationKeySegments(GraphitronEntryStage stage, String graph,
                                              List<Selection> selections) {
        var t = GRAPHITRON_AST_FEDERATION_KEY_SEGMENT_ENTRY;
        var segments = new ArrayList<Segment>();
        for (Selection selection : selections) {
            for (int depth = 0; depth < selection.segments().size(); depth++) {
                segments.add(new Segment(selection, depth, selection.segments().get(depth)));
            }
        }
        var rows = segments.stream().collect(Rows.toRowList(
            segment -> val(graph, t.GRAPH_NAME),
            segment -> GraphQLAstEntries.sourceName(segment.selection().application()),
            segment -> GraphQLAstEntries.sourceLine(segment.selection().application()),
            segment -> GraphQLAstEntries.sourceColumn(segment.selection().application()),
            segment -> val(segment.selection().position(), t.POSITION),
            segment -> val(segment.depth(), t.SEGMENT_POSITION),
            segment -> val(segment.name(), t.SEGMENT_NAME)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION,
            t.SEGMENT_POSITION, t.SEGMENT_NAME), rows);
    }
}
