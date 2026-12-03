package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.FieldDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.Node;
import graphql.language.ObjectValue;
import no.sikt.graphitron.model.grammar.QualifiedNameGrammar;
import org.jooq.Rows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FIELD_PATH_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_PATH_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_CONDITION_STEP_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_FOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_KEY_STEP_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_TABLE_STEP_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.conditioned;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.keyed;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedIn;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.listedUnder;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.stepsUnder;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.steps;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.tabled;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.wrote;
import static org.jooq.impl.DSL.val;

/**
 * The writer of the path family: every element of every {@code path} a document writes, and the
 * participant each {@code @referenceFor} names, whichever site the directive was written at. A
 * {@code fields} element of an {@code @order} or {@code @defaultOrder} writes a path too, in the same
 * grammar, its elements and segments decoded here under the element as their parent; only a
 * {@code @reference} or {@code @referenceFor} path is anchored to a declaration for the claims.
 *
 * <p>Not a site's writer. {@code @reference} and {@code @referenceFor} both carry
 * {@code path: [ReferenceElement!]!}, and a path is one grammar wherever it is written, so each
 * application gets one key-only decode, each element of its path one row at its index whatever it
 * says, and what an element names one row per thing it names, as subtypes of the element. Which
 * directive and which site an application sits under are the applied-directive row's facts.
 * {@code @referenceFor}'s {@code type} is the one argument the two directives do not share, so it
 * adds a row to the application's decode.
 *
 * <p>A segment is a key, a table or a method call, and an element naming several is a row in each
 * at one position, so every relation stays total. A method-call segment is written the way method
 * calls are written elsewhere, class, method and argMapping as the author typed them, and its own
 * relation is what says the method is a join at this position: a {@code @condition} names a method
 * too, but a different kind of one, and the two change apart.
 */
final class GraphitronReferencePathEntries {

    private GraphitronReferencePathEntries() {}

    /** Stages {@code graph}'s path rows as {@code applications} write them. */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        var carryingPaths = new ArrayList<Directive>(applied(applications, "reference"));
        carryingPaths.addAll(applied(applications, "referenceFor"));
        references(stage, graph, carryingPaths);
        var sorted = new ArrayList<Directive>(applied(applications, "order"));
        sorted.addAll(applied(applications, "defaultOrder"));
        var sortFields = listedIn(sorted, "fields").stream()
            .map(GraphitronAstEntries.Listed::node)
            .filter(ObjectValue.class::isInstance)
            .map(ObjectValue.class::cast)
            .toList();
        var elements = new ArrayList<>(listedIn(carryingPaths, "path"));
        elements.addAll(listedUnder(sortFields, "path"));
        elements(stage, graph, elements);
        var referenceFor = wrote(applied(applications, "referenceFor"), "type");
        var steps = new ArrayList<>(steps(carryingPaths));
        steps.addAll(stepsUnder(sortFields, "path"));
        tableSteps(stage, graph, tabled(steps));
        keySteps(stage, graph, keyed(steps));
        conditionSteps(stage, graph, conditioned(steps));
        referencesFor(stage, graph, referenceFor);
        fieldPaths(stage, graph, composed(applications));
        paths(stage, graph, anchored(applications));
    }

    private static void references(GraphitronEntryStage stage, String graph,
                                   List<Directive> applications) {
        var t = GRAPHITRON_AST_REFERENCE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN), rows);
    }

    private static void elements(GraphitronEntryStage stage, String graph,
                                 List<GraphitronAstEntries.Listed> elements) {
        var t = GRAPHITRON_AST_REFERENCE_ELEMENT_ENTRY;
        var rows = elements.stream().collect(Rows.toRowList(
            element -> val(graph, t.GRAPH_NAME),
            element -> GraphQLAstEntries.sourceName(element.node()),
            element -> GraphQLAstEntries.sourceLine(element.node()),
            element -> GraphQLAstEntries.sourceColumn(element.node()),
            element -> GraphQLAstEntries.sourceLine(element.application()),
            element -> GraphQLAstEntries.sourceColumn(element.application()),
            element -> val(element.position(), t.POSITION)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.APPLICATION_LINE,
            t.APPLICATION_COLUMN, t.POSITION), rows);
    }

    private static void tableSteps(GraphitronEntryStage stage, String graph,
                                   List<GraphitronAstEntries.Step> steps) {
        var t = GRAPHITRON_AST_REFERENCE_TABLE_STEP_ENTRY;
        var rows = steps.stream().collect(Rows.toRowList(
            step -> val(graph, t.GRAPH_NAME),
            step -> GraphQLAstEntries.sourceName(step.node()),
            step -> GraphQLAstEntries.sourceLine(step.node()),
            step -> GraphQLAstEntries.sourceColumn(step.node()),
            step -> val(step.tableRef(), t.TABLE_REF),
            step -> val(QualifiedNameGrammar.namespacePart(step.tableRef()), t.TABLE_REF_NAMESPACE_PART),
            step -> val(QualifiedNameGrammar.namePart(step.tableRef()), t.TABLE_REF_NAME_PART)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_REF,
            t.TABLE_REF_NAMESPACE_PART, t.TABLE_REF_NAME_PART), rows);
    }

    private static void keySteps(GraphitronEntryStage stage, String graph,
                                 List<GraphitronAstEntries.Step> steps) {
        var t = GRAPHITRON_AST_REFERENCE_KEY_STEP_ENTRY;
        var rows = steps.stream().collect(Rows.toRowList(
            step -> val(graph, t.GRAPH_NAME),
            step -> GraphQLAstEntries.sourceName(step.node()),
            step -> GraphQLAstEntries.sourceLine(step.node()),
            step -> GraphQLAstEntries.sourceColumn(step.node()),
            step -> val(step.keyRef(), t.KEY_REF),
            step -> val(QualifiedNameGrammar.namespacePart(step.keyRef()), t.KEY_REF_NAMESPACE_PART),
            step -> val(QualifiedNameGrammar.namePart(step.keyRef()), t.KEY_REF_NAME_PART)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.KEY_REF,
            t.KEY_REF_NAMESPACE_PART, t.KEY_REF_NAME_PART), rows);
    }

    private static void conditionSteps(GraphitronEntryStage stage, String graph,
                                       List<GraphitronAstEntries.Step> steps) {
        var t = GRAPHITRON_AST_REFERENCE_CONDITION_STEP_ENTRY;
        var rows = steps.stream().collect(Rows.toRowList(
            step -> val(graph, t.GRAPH_NAME),
            step -> GraphQLAstEntries.sourceName(step.node()),
            step -> GraphQLAstEntries.sourceLine(step.node()),
            step -> GraphQLAstEntries.sourceColumn(step.node()),
            step -> val(step.className(), t.CLASS_NAME),
            step -> val(step.method(), t.METHOD),
            step -> val(step.argMapping(), t.ARGMAPPING)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CLASS_NAME,
            t.METHOD, t.ARGMAPPING), rows);
    }

    private static void referencesFor(GraphitronEntryStage stage, String graph,
                                      List<Directive> applications) {
        var t = GRAPHITRON_AST_REFERENCE_FOR_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "type"), t.PARTICIPANT_TYPE_REF)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
            t.PARTICIPANT_TYPE_REF), rows);
    }

    /** One element of one field's path: the field declaration, its place, and what was written there. */
    private record PathElement(FieldDefinition field, int position, Node<?> element) {}

    /**
     * Every field's path, composed across its applications in the order they were written: a
     * {@code @routine} takes one place, a {@code @reference} one place per element of its path. A
     * {@code @referenceFor} path is a participant's, so it takes none.
     */
    private static List<PathElement> composed(List<GraphQLAstEntries.Nested<Directive>> applications) {
        // Keyed by the declaration node itself, in the order the declarations were met.
        Map<FieldDefinition, List<Node<?>>> byField = new LinkedHashMap<>();
        for (var application : applications) {
            if (!(application.parent() instanceof FieldDefinition field)) {
                continue;
            }
            var path = byField.computeIfAbsent(field, f -> new ArrayList<>());
            switch (application.node().getName()) {
                case "routine" -> path.add(application.node());
                case "reference" -> listedIn(List.of(application.node()), "path")
                    .forEach(element -> path.add(element.node()));
                default -> { }
            }
        }
        var composed = new ArrayList<PathElement>();
        for (var entry : byField.entrySet()) {
            var field = entry.getKey();
            var path = entry.getValue();
            for (int position = 0; position < path.size(); position++) {
                composed.add(new PathElement(field, position, path.get(position)));
            }
        }
        return composed;
    }

    /**
     * Each element sits at one place in one field's path, so an element moved to another place is a
     * row deleted and another written rather than one updated: the element is unique here as well as
     * the place, so the stage prunes on every column.
     */
    private static void fieldPaths(GraphitronEntryStage stage, String graph,
                                   List<PathElement> elements) {
        var t = GRAPHITRON_AST_FIELD_PATH_ENTRY;
        var rows = elements.stream().collect(Rows.toRowList(
            element -> val(graph, t.GRAPH_NAME),
            element -> GraphQLAstEntries.sourceName(element.field()),
            element -> GraphQLAstEntries.sourceLine(element.field()),
            element -> GraphQLAstEntries.sourceColumn(element.field()),
            element -> val(element.position(), t.POSITION),
            element -> GraphQLAstEntries.sourceLine(element.element()),
            element -> GraphQLAstEntries.sourceColumn(element.element())));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.FIELD_LINE, t.FIELD_COLUMN, t.POSITION,
            t.ELEMENT_LINE, t.ELEMENT_COLUMN), rows);
    }

    /** One element of one written path: the node anchoring it, its place, and what was written there. */
    private record AnchoredElement(Node<?> anchor, int place, Node<?> element) {}

    /**
     * Every written path at the node anchoring it, each composed in the order written. A field
     * declaration anchors its {@code @routine} and {@code @reference} applications together, a
     * {@code @routine} taking one place and a {@code @reference} one per element, as
     * {@link #composed} composes them; an argument or an input field anchors its {@code @reference}
     * elements the same way; and each {@code @referenceFor} application anchors its own path, at its
     * at sign, so it is no part of the path of the declaration it is written on.
     */
    private static List<AnchoredElement> anchored(List<GraphQLAstEntries.Nested<Directive>> applications) {
        // Keyed by the anchoring node itself, in the order the anchors were met.
        Map<Node<?>, List<Node<?>>> byAnchor = new LinkedHashMap<>();
        for (var application : applications) {
            var directive = application.node();
            switch (directive.getName()) {
                case "routine" -> {
                    if (application.parent() instanceof FieldDefinition field) {
                        byAnchor.computeIfAbsent(field, f -> new ArrayList<>()).add(directive);
                    }
                }
                case "reference" -> {
                    if (application.parent() instanceof FieldDefinition
                        || application.parent() instanceof InputValueDefinition) {
                        var path = byAnchor.computeIfAbsent(application.parent(), a -> new ArrayList<>());
                        listedIn(List.of(directive), "path").forEach(element -> path.add(element.node()));
                    }
                }
                case "referenceFor" -> {
                    var path = byAnchor.computeIfAbsent(directive, a -> new ArrayList<>());
                    listedIn(List.of(directive), "path").forEach(element -> path.add(element.node()));
                }
                default -> { }
            }
        }
        var anchored = new ArrayList<AnchoredElement>();
        for (var entry : byAnchor.entrySet()) {
            var path = entry.getValue();
            for (int place = 0; place < path.size(); place++) {
                anchored.add(new AnchoredElement(entry.getKey(), place, path.get(place)));
            }
        }
        return anchored;
    }

    /**
     * Each element sits at one place under one anchor, on {@link #fieldPaths}'s terms. No {@code as:}
     * name is written yet, the directive declaring none.
     */
    private static void paths(GraphitronEntryStage stage, String graph,
                              List<AnchoredElement> elements) {
        var t = GRAPHITRON_AST_PATH_ENTRY;
        var rows = elements.stream().collect(Rows.toRowList(
            element -> val(graph, t.GRAPH_NAME),
            element -> GraphQLAstEntries.sourceName(element.anchor()),
            element -> GraphQLAstEntries.sourceLine(element.anchor()),
            element -> GraphQLAstEntries.sourceColumn(element.anchor()),
            element -> val(element.place(), t.PLACE),
            element -> GraphQLAstEntries.sourceLine(element.element()),
            element -> GraphQLAstEntries.sourceColumn(element.element())));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.ANCHOR_LINE, t.ANCHOR_COLUMN, t.PLACE,
            t.ELEMENT_LINE, t.ELEMENT_COLUMN), rows);
    }
}
