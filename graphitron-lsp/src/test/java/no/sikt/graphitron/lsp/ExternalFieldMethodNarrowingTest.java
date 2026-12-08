package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.completions.MethodCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import org.eclipse.lsp4j.CompletionItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Under {@code @externalField} the method list narrows to the methods that directive may name, where
 * any other directive's method slot offers the class's whole method list. Same coordinate, same
 * census, different answer.
 *
 * <p>Which methods those are is the lifter arm's answer rather than a shape this provider reads off
 * the census, and {@code fromName} is the method that distinguishes the two. It is the shape a lifter
 * has, and it is not a lifter: its argument is not a table, so the generator refuses it and the arm
 * never admitted it. The reading this replaces offered it, because an arity and a return type's
 * simple name is the whole of what a census can be asked. Which methods the arm admits is the
 * model's statement, claimed by the {@code defects/external-field-expression} fact document; what
 * is pinned here is that the popup offers those and no others.
 */
class ExternalFieldMethodNarrowingTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    /**
     * Two lifters, {@code rentalRate} and {@code title}, beside one non-lifter per clause of the
     * contract: a wrong return type, a wrong arity, and a lifter's shape exactly whose argument is no
     * table.
     */
    private static final String FIELDS_CLASS = "no.sikt.graphitron.rewrite.test.extensions.FilmFields";

    /** A class declaring one method and no lifter. */
    private static final String NO_LIFTERS = "no.sikt.graphitron.rewrite.test.services.FilmShelfService";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Exactly the two lifters, so not {@code fromName}: one argument in and a {@code Field} out is a
     * lifter's whole observable shape, and offering it would suggest a method that fails to bind at
     * build.
     */
    @Test
    void externalFieldNarrowsToTheMethodsTheArmAdmitted() {
        assertThat(completeMethodsOn(FIELDS_CLASS, "externalField", "reference"))
            .containsExactlyInAnyOrder("rentalRate", "title");
    }

    @Test
    void anotherDirectivesMethodSlotOffersEveryMethodOfTheSameClass() {
        assertThat(completeMethodsOn(FIELDS_CLASS, "service", "service"))
            .containsExactlyInAnyOrder("rentalRate", "title", "helper", "combine", "fromName");
    }

    /**
     * Deliberate: an author on a class that cannot lift a field is better served by seeing what it
     * does have than by an empty popup.
     */
    @Test
    void aClassWithNoLifterFallsBackToItsWholeMethodList() {
        assertThat(completeMethodsOn(NO_LIFTERS, "externalField", "reference"))
            .containsExactly("shelf");
    }

    private static List<String> completeMethodsOn(String classFqn, String directive, String argument) {
        String source = "type Foo { x: Int @" + directive + "(" + argument
            + ": {className: \"" + classFqn + "\", method: \"\"}) }\n";
        Point cursor = new Point(0, source.lastIndexOf('"'));
        return complete(source, cursor).stream().map(CompletionItem::getLabel).toList();
    }

    private static List<CompletionItem> complete(String source, Point cursor) {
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
            MethodCompletions.generate(vocab(), graph.handle(), context, directive, cursor, bytes));
    }
}
