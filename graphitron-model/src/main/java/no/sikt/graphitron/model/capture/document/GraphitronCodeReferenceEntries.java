package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.Node;
import graphql.language.ObjectValue;
import graphql.language.StringValue;
import graphql.language.Value;
import org.jooq.Rows;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CODE_REFERENCE_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.inside;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_ast_code_reference_entry}: every Java code reference a document
 * writes, at the node it was written as.
 *
 * <p>Which values are references is read off the vocabulary rather than listed by site, through
 * {@link VocabularyWalk}. A value the bundled definitions type {@code ExternalCodeReference} is
 * one, however deep: a directive argument
 * of that type, a field of an input object an argument carries, an element of a list of those. So
 * a site the vocabulary gains writes rows here without a writer of its own, which is the failure a
 * per-site list has, each site a decode nobody else shares.
 *
 * <p>The reference only: a class and the method where it names one. Its {@code argMapping} is the
 * application's fact and not the reference's, and a default a site applies to an omitted method is
 * a resolution, so neither is written here.
 */
final class GraphitronCodeReferenceEntries {

    private GraphitronCodeReferenceEntries() {}

    /** The vocabulary's name for a reference, which is what the walk looks for. */
    private static final String REFERENCE_TYPE = "ExternalCodeReference";

    /**
     * One reference as written, at the node that wrote it, with the names it was written under: the
     * application's argument, its index in that argument's list and its index in a path below it.
     */
    private record Written(Node<?> node, String className, String method, String argument,
                           Integer argumentIndex, Integer pathIndex) {}

    /**
     * Stages {@code graph}'s rows for the references {@code applications} write.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        var written = new ArrayList<Written>();
        for (var nested : applications) {
            Directive application = nested.node();
            VocabularyWalk.walk(application, (trail, value, declared) -> {
                if (declared.getName().equals(REFERENCE_TYPE) && value instanceof ObjectValue object) {
                    var className = stringOf(inside(object, "className"));
                    if (className != null) {
                        written.add(new Written(object, className,
                            stringOf(inside(object, "method")), trail.argument(),
                            trail.argumentIndex(), trail.pathIndex()));
                    }
                }
            });
        }

        var t = GRAPHITRON_AST_CODE_REFERENCE_ENTRY;
        var rows = written.stream().collect(Rows.toRowList(
            reference -> val(graph, t.GRAPH_NAME),
            reference -> GraphQLAstEntries.sourceName(reference.node()),
            reference -> GraphQLAstEntries.sourceLine(reference.node()),
            reference -> GraphQLAstEntries.sourceColumn(reference.node()),
            reference -> val(reference.className(), t.CLASS_NAME),
            reference -> val(reference.method(), t.METHOD),
            reference -> val(reference.argument(), t.ARGUMENT_NAME),
            reference -> val(reference.argumentIndex(), t.ARGUMENT_INDEX),
            reference -> val(reference.pathIndex(), t.PATH_INDEX)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CLASS_NAME,
            t.METHOD, t.ARGUMENT_NAME, t.ARGUMENT_INDEX, t.PATH_INDEX), rows);
    }

    private static String stringOf(Value<?> value) {
        return value instanceof StringValue written ? written.getValue() : null;
    }
}
