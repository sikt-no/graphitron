package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.SdlDescriptions;
import no.sikt.graphitron.lsp.parsing.SchemaCoordinate;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The description read, per coordinate arm. Hover exercises three of the four arms end to end; this
 * pins all four against a capture, including the input-type arm no cursor position produces today
 * (the vocabulary's coordinate walk keys a cursor as a directive argument or an input field, never as
 * the input type itself), and the graph scoping every arm shares.
 *
 * <p>Reads {@code scenarios/directive-deprecation}, whose {@code @sortBy} is an author's documented
 * directive, beside graphitron's bundled definitions, which every graph declares; and
 * {@code scenarios/field-key-row} as the graph that declares no {@code @sortBy}.
 */
class SdlDescriptionsTest {

    private static final String AUTHORED = "scenarios/directive-deprecation";
    private static final String ELSEWHERE = StoreFixture.CENSUS;

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** Each arm has a positive case that could only have come from its own relation. */
    @Test
    void everyCoordinateArmReadsItsOwnRelation() {
        assertThat(description(AUTHORED, new SchemaCoordinate.Directive("sortBy")))
            .hasValueSatisfying(d -> assertThat(d).contains("sorting specification"));
        assertThat(description(AUTHORED, new SchemaCoordinate.DirectiveArg("reference", "path")))
            .hasValueSatisfying(d -> assertThat(d).contains("ordered list of reference elements"));
        assertThat(description(AUTHORED, new SchemaCoordinate.InputType("TypeCondition")))
            .hasValueSatisfying(d -> assertThat(d).contains("condition on a type"));
        assertThat(description(AUTHORED, new SchemaCoordinate.InputField("ReferenceElement", "table")))
            .hasValueSatisfying(d -> assertThat(d).contains("jOOQ table to connect to"));
    }

    /**
     * Graphitron's own bundled definitions come back from the same relations as the author's, because
     * capture reads {@code directives.graphqls} like any other schema file.
     */
    @Test
    void aBundledDirectiveIsReadTheSameWay() {
        assertThat(description(ELSEWHERE, new SchemaCoordinate.Directive("table")))
            .isPresent();
        assertThat(description(ELSEWHERE,
            new SchemaCoordinate.InputField("ExternalCodeReference", "className")))
            .isPresent();
    }

    /** No row, and no description on a row that has none, are the same absence to a reader. */
    @Test
    void aCoordinateNothingDescribesIsEmpty() {
        assertThat(description(ELSEWHERE, new SchemaCoordinate.Directive("missing")))
            .isEmpty();
        assertThat(description(ELSEWHERE, new SchemaCoordinate.DirectiveArg("reference", "missing")))
            .isEmpty();
        // Declared, and deliberately undocumented: the row exists and its description column is null.
        assertThat(description(ELSEWHERE, new SchemaCoordinate.InputType("Query")))
            .isEmpty();
    }

    @Test
    void anotherGraphsDeclarationsAreInvisible() {
        assertThat(description(ELSEWHERE, new SchemaCoordinate.Directive("sortBy"))).isEmpty();
        assertThat(description(ELSEWHERE, new SchemaCoordinate.Directive("legacySort"))).isEmpty();
        // The bundled definitions are that graph's own too, so scoping costs it nothing it read.
        assertThat(description(ELSEWHERE, new SchemaCoordinate.Directive("table"))).isPresent();
    }

    private static Optional<String> description(String document, SchemaCoordinate coord) {
        return FACTS.read(document, graph -> SdlDescriptions.of(graph.handle(), coord));
    }
}
