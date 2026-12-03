package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import no.sikt.graphitron.model.grammar.FieldSetGrammar;
import no.sikt.graphitron.model.grammar.QualifiedNameGrammar;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CONNECTION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FIELD_CONDITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_MUTATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_OUTBOX_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ROUTINE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_SERVICE_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.bool;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.inside;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.integer;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.naming;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.token;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.val;

/**
 * The field site's half of the decode: what a directive written on an output field meant.
 *
 * <p>Keyed by the application's own position, which is {@code graphql_ast_directive_application_entry}'s
 * key, so a row here is the decode of exactly one row there. Which field the directive was written
 * on, and in which file, is one join away rather than a column.
 *
 * <p>The site is the field definitions of objects and interfaces, and nothing else. An input
 * object's field is an input value to the parser, so a directive written on one is the input-value
 * site's, not this one's, even where the two sites share a directive name. That is a change from
 * how the walk this replaces routed them, and it follows from the key: an entry references the AST
 * row it decodes, and those rows are in different relations.
 *
 * <p>Seventeen directive names reach this site and six of them get a relation here.
 * {@code @service}'s is its transaction control alone, the code it names being the code-reference
 * decode's. {@code @externalField} and {@code @pivot} get none, nothing reading a decode of them:
 * each application and its arguments stand in the {@code graphql_ast_} relations. {@code @splitQuery} and {@code @tenantFanOut}
 * declare no argument, and {@code @multitableReference} is rejected before anything reads its one argument, so a row for
 * any of the three would carry its key and nothing else, which is what the applied-directive row
 * already says. {@code @reference} and {@code @referenceFor} are the path family's, written for
 * every site at once by {@link GraphitronReferencePathEntries}, {@code @field} and
 * {@code @nodeId} by {@link GraphitronBindingEntries}, and {@code @defaultOrder} by
 * {@link GraphitronOrderEntries}, the decode it shares with {@code @order}.
 *
 * @see GraphitronAstEntries for what every site's decode holds in common
 */
final class GraphitronFieldEntries {

    private GraphitronFieldEntries() {}

    /**
     * Stages the field-site rows under {@code graph} that {@code document}'s
     * applications now say.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        conditions(stage, graph, naming(applied(applications, "condition"), "condition"));
        connections(stage, graph, applied(applications, "asConnection"));
        mutations(stage, graph, token(applied(applications, "mutation"), "typeName"));
        services(stage, graph, applied(applications, "service"));

        var routineApplications = wrote(applied(applications, "routine"), "name");
        routines(stage, graph, routineApplications);
        outboxes(stage, graph, applied(applications, "outbox"));
    }

    private static void conditions(GraphitronEntryStage stage, String graph,
                                   List<Directive> applications) {
        var t = GRAPHITRON_AST_FIELD_CONDITION_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(inside(application, "condition", "className"), t.CLASS_NAME),
            application -> val(inside(application, "condition", "method"), t.METHOD),
            application -> val(inside(application, "condition", "argMapping"), t.ARGMAPPING),
            application -> val(bool(application, "override"), t.OVERRIDE)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CLASS_NAME,
            t.METHOD, t.ARGMAPPING, t.OVERRIDE), rows);
    }

    private static void connections(GraphitronEntryStage stage, String graph,
                                    List<Directive> applications) {
        var t = GRAPHITRON_AST_CONNECTION_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(integer(application, "defaultFirstValue"), t.DEFAULT_FIRST_VALUE),
            application -> val(string(application, "connectionName"), t.CONNECTION_NAME)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
            t.DEFAULT_FIRST_VALUE, t.CONNECTION_NAME), rows);
    }

    private static void mutations(GraphitronEntryStage stage, String graph,
                                  List<Directive> applications) {
        var t = GRAPHITRON_AST_MUTATION_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(token(application, "typeName"), t.OPERATION),
            application -> val(bool(application, "multiRow"), t.MULTI_ROW),
            application -> val(bool(application, "failOnMissing"), t.FAIL_ON_MISSING),
            application -> val(string(application, "table"), t.TABLE_REF),
            application -> val(QualifiedNameGrammar.namespacePart(string(application, "table")),
                t.TABLE_REF_NAMESPACE_PART),
            application -> val(QualifiedNameGrammar.namePart(string(application, "table")),
                t.TABLE_REF_NAME_PART)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.OPERATION,
            t.MULTI_ROW, t.FAIL_ON_MISSING, t.TABLE_REF, t.TABLE_REF_NAMESPACE_PART, t.TABLE_REF_NAME_PART),
            rows);
    }

    private static void services(GraphitronEntryStage stage, String graph,
                                 List<Directive> applications) {
        var t = GRAPHITRON_AST_SERVICE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(token(application, "transactionControl"), t.TRANSACTION_CONTROL)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
            t.TRANSACTION_CONTROL), rows);
    }

    private static void routines(GraphitronEntryStage stage, String graph,
                                 List<Directive> applications) {
        var t = GRAPHITRON_AST_ROUTINE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "name"), t.ROUTINE_REF),
            application -> val(QualifiedNameGrammar.namespacePart(string(application, "name")),
                t.ROUTINE_REF_NAMESPACE_PART),
            application -> val(QualifiedNameGrammar.namePart(string(application, "name")),
                t.ROUTINE_REF_NAME_PART),
            application -> val(string(application, "argMapping"), t.ARGMAPPING)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.ROUTINE_REF,
            t.ROUTINE_REF_NAMESPACE_PART, t.ROUTINE_REF_NAME_PART, t.ARGMAPPING), rows);
    }

    private static void outboxes(GraphitronEntryStage stage, String graph,
                                 List<Directive> applications) {
        var t = GRAPHITRON_AST_OUTBOX_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "event"), t.EVENT_REF),
            application -> val(string(application, "argMapping"), t.ARGMAPPING),
            application -> val(token(application, "on"), t.OUTCOME_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.EVENT_REF,
            t.ARGMAPPING, t.OUTCOME_REF), rows);
    }

}
