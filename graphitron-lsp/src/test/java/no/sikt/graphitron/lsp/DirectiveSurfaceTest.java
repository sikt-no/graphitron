package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.DirectiveSurface;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a graph's capture says its directive vocabulary is, read back.
 *
 * <p>{@code scenarios/directive-deprecation} declares directives of an author's own beside
 * graphitron's, because the whole point of reading the shape out of the store is that the two are
 * the same population. The language server used to parse graphitron's bundled definitions itself and
 * hold them in a graphql-java registry, and an author's directives were then a separate and much
 * thinner thing: argument names and no input-object shape, so nothing nested inside one could be
 * descended into. Here both are rows. The shape cases read the bundled {@code @reference} and its
 * {@code ReferenceElement} through {@code scenarios/field-key-row}, which every graph declares.
 */
class DirectiveSurfaceTest {

    private static final String AUTHORED = "scenarios/directive-deprecation";
    private static final String BUNDLED = StoreFixture.CENSUS;

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void anAuthorsOwnDirectivesAreDeclaredBesideGraphitronsBundledOnes() {
        var surface = surface(AUTHORED);
        assertThat(surface.declaresDirective("legacySort")).isTrue();
        assertThat(surface.declaresDirective("bare")).isTrue();
        assertThat(surface.declaresDirective("table")).isTrue();
        assertThat(surface.declaresDirective("neverWritten")).isFalse();
    }

    @Test
    void aDirectiveWithNoArgumentsIsStillDeclared() {
        // Its arguments are its only rows in the argument relation, and it has none, so a surface
        // built from that relation alone would lose the directive entirely.
        var surface = surface(BUNDLED);
        assertThat(surface.declaresDirective("splitQuery")).isTrue();
        assertThat(surface.declaresArgument("splitQuery", "anything")).isFalse();
    }

    @Test
    void anArgumentsTypeIsTheOneItsExpressionBottomsOutIn() {
        var surface = surface(BUNDLED);
        // Written '[ReferenceElement!]!', so the wrapping is what the store decoded away.
        assertThat(surface.argumentNamedType("reference", "path")).contains("ReferenceElement");
        assertThat(surface.argumentNamedType("table", "name")).contains("String");
        assertThat(surface.argumentNamedType("reference", "notAnArgument")).isEmpty();
        assertThat(surface.argumentNamedType("neverWritten", "path")).isEmpty();
    }

    @Test
    void inputObjectFieldsCarryTheirOwnNamedTypeSoADescentCanContinue() {
        var surface = surface(BUNDLED);
        assertThat(surface.inputFieldNamedType("ReferenceElement", "condition"))
            .contains("ExternalCodeReference");
        assertThat(surface.inputFieldNamedType("ExternalCodeReference", "className")).contains("String");
        assertThat(surface.inputFieldNamedType("ReferenceElement", "notAField")).isEmpty();
    }

    /**
     * The guard graphql-java used to give for free by refusing to hand back an input-object
     * definition for an output type. Fields of both kinds sit in one relation under one shape, so only
     * the join to the type's kind tells them apart, and without it a nested literal would descend into
     * an object type that no literal can ever be.
     */
    @Test
    void anOutputTypesFieldsAreNotInputFields() {
        var surface = surface(BUNDLED);
        assertThat(surface.declaresInputObject("Film")).isFalse();
        assertThat(surface.inputFieldNamedType("Film", "title")).isEmpty();
        assertThat(surface.declaresInputObject("ReferenceElement")).isTrue();
    }

    @Test
    void anEmptySurfaceDeclaresNothing() {
        var empty = DirectiveSurface.empty();
        assertThat(empty.declaresDirective("table")).isFalse();
        assertThat(empty.declaresInputObject("DemoRef")).isFalse();
        assertThat(empty.argumentNamedType("demo", "name")).isEmpty();
        assertThat(empty.inputFieldNamedType("DemoRef", "className")).isEmpty();
    }

    private static DirectiveSurface surface(String document) {
        return FACTS.read(document, graph -> DirectiveSurface.load(graph.handle()));
    }
}
