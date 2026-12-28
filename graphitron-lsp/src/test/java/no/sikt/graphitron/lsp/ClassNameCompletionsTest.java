package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.lsp.completions.ClassNameCompletions;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Class-name completion against the actual {@code ExternalCodeReference}
 * shape in {@code directives.graphqls}: {@code @service} / {@code @condition} /
 * {@code @enum} each carry a className slot whose value is an FQN, completed from the catalog.
 * {@code @record} shares the same {@code ExternalCodeReference.className}
 * coordinate but is deprecated and ignored, so its className slot is
 * carved out and offers no completion.
 *
 * <p>The candidates are {@code code_class} rows captured from a real classpath, the service corpus
 * and the scalar library it declares, one graph's own, so these cases also stand on the scoping: a
 * class this graph's reading never met is not a candidate however much store it shares. Every
 * className slot completes from the same candidates, so the cases past the first assert that
 * rather than a count.
 */
class ClassNameCompletionsTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void serviceClassNameCompletesFqns() {
        String source = "type Query { x: Int @service(service: {className: \"\", method: \"foo\"}) }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "service");

        // Alphabetical within a residence rank, not the order the walk happened to meet them in:
        // the projection carried the scan's own sequence, which nothing could explain to an author.
        // The rank depends on how the build resolved the service corpus, a sibling's target/classes
        // ahead of the catalog's jar or a jar beside it, so the order is pinned through sortText,
        // which carries rank then name, rather than over the names alone.
        assertThat(labels(items)).contains(FILM_SERVICE, REFERENCE_CONDITIONS);
        assertThat(items.stream().map(org.eclipse.lsp4j.CompletionItem::getSortText).toList())
            .isSorted()
            .allSatisfy(sortText -> assertThat(sortText).matches("[01].+"));
    }

    @Test
    void conditionClassNameCompletesFqns() {
        String source = "type Query { x: Int @condition(condition: {className: \"\", method: \"foo\"}) }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "condition");

        assertThat(labels(items)).isEqualTo(serviceLabels());
    }

    @Test
    void recordClassName_carveOut_offersNoCompletion() {
        // @record is deprecated and ignored, so its className slot binds no class and offers
        // no FQN completion, even though its ExternalCodeReference.className coordinate is identical
        // to @enum's (which does complete, see enumClassNameCompletesFqns). The carve-out gates on
        // the enclosing directive name.
        String source = "input Foo @record(record: {className: \"\"}) { bar: Int }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "record");

        assertThat(items).isEmpty();
    }

    @Test
    void cursorOutsideClassNameReturnsEmpty() {
        // Cursor inside method:, not className:.
        String source = "type Query { x: Int @service(service: {className: \"" + FILM_SERVICE + "\", method: \"\"}) }\n";
        Point cursor = new Point(0, source.lastIndexOf('"'));

        var items = run(source, cursor, "service");

        assertThat(items).isEmpty();
    }

    @Test
    void cursorInArgMappingReturnsEmpty() {
        String source = "type Query { x: Int @service(service: {className: \"" + FILM_SERVICE + "\", method: \"foo\", argMapping: \"\"}) }\n";
        Point cursor = new Point(0, source.lastIndexOf('"'));

        var items = run(source, cursor, "service");

        assertThat(items).isEmpty();
    }

    @Test
    void externalFieldClassNameCompletesFqns() {
        String source = "type Query { x: Int @externalField(reference: {className: \"\"}) }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "externalField");

        assertThat(labels(items)).isEqualTo(serviceLabels());
    }

    @Test
    void enumClassNameCompletesFqns() {
        String source = "enum Foo @enum(enumReference: {className: \"\"}) { A B }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "enum");

        assertThat(labels(items)).isEqualTo(serviceLabels());
    }

    @Test
    void referencePathConditionClassNameCompletesFqns() {
        String source = "type Query { x: Int @reference(path: [{condition: {className: \"\"}}]) }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "reference");

        assertThat(labels(items)).isEqualTo(serviceLabels());
    }

    @Test
    void referencePathTopLevelClassNameDoesNotComplete() {
        // No `condition` ancestor object_field: the className lives directly
        // under a path[] element, which is a ReferenceElement, not an
        // ExternalCodeReference. Must not light up the className completion.
        String source = "type Query { x: Int @reference(path: [{className: \"\"}]) }\n";
        Point cursor = new Point(0, source.indexOf('"') + 1);

        var items = run(source, cursor, "reference");

        assertThat(items).isEmpty();
    }

    private static final String FILM_SERVICE = "no.sikt.graphitron.rewrite.test.services.FilmService";
    private static final String REFERENCE_CONDITIONS =
        "no.sikt.graphitron.rewrite.test.conditions.ReferencePathConditionFixtures";

    /** What the {@code service} slot offers, which every other className slot offers too. */
    private static List<String> serviceLabels() {
        String source = "type Query { x: Int @service(service: {className: \"\", method: \"foo\"}) }\n";
        return labels(run(source, new Point(0, source.indexOf('"') + 1), "service"));
    }

    private static List<String> labels(List<org.eclipse.lsp4j.CompletionItem> items) {
        return items.stream().map(org.eclipse.lsp4j.CompletionItem::getLabel).toList();
    }

    private static List<org.eclipse.lsp4j.CompletionItem> run(String source, Point cursor, String directiveName) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        var locOpt = vocab().locateAt(directive, cursor, bytes);
        if (locOpt.isEmpty()) return List.of();
        var context = CompletionContext.from(locOpt.get(), bytes);
        return FACTS.read(StoreFixture.CENSUS, graph ->
            ClassNameCompletions.generate(vocab(), graph.handle(), context));
    }
}
