package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.references.TypeReferences;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.model.test.FactGraphs;
import org.assertj.core.api.Assertions;
import org.assertj.core.groups.Tuple;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Find-references for an SDL type name: cursor on a type's declaration or on a use of it, answer is
 * every site in the schema that uses it. Reads fact documents' graphs and opens each document's own
 * rendered file as the buffer, so every site asserted below is where a parse found it, located by
 * the text it sits on rather than by a number a fixture declared.
 *
 * <p>{@code defects/polymorphic-node-id-decode-containers} uses {@code Customer} by fields and by
 * union members and {@code OccupantFilter} by an argument, and declares unions only a
 * {@code @nodeId(typeName:)} names, which no type position uses; {@code scenarios/node-served-by-id}
 * uses {@code Node} by a field and by {@code implements}; {@code scenarios/configured-tag} extends
 * {@code Film} before declaring it.
 */
class TypeReferencesTest {

    private static final String CONTAINERS = "defects/polymorphic-node-id-decode-containers";
    private static final String NODES = "scenarios/node-served-by-id";
    private static final String EXTENDED = "scenarios/configured-tag";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aFieldAndAUnionMemberUsingTheTypeAreBothListed() {
        var doc = RenderedDocument.of(FACTS, CONTAINERS);
        var uses = referencesTo(doc, "Customer implements");

        // The union member tokens themselves, and the fields' own sites. The two arms position
        // different things, which is the relations' doing rather than the reader's.
        var members = Stream.of("AddressOccupant", "SoleOccupant", "WithRental", "MixedOccupant",
                "KeylessOccupant", "SharedOccupant")
            .map(union -> doc.at(doc.lineOf("union " + union + " ="), "Customer"));
        var fields = Stream.of("occupants(occupant:", "filtered(filter:")
            .map(field -> doc.at(doc.lineOf(field), field));
        assertThat(uses).extracting(startLine(), startColumn())
            .containsExactlyElementsOf(sorted(Stream.concat(members, fields)));
    }

    @Test
    void aFieldAndAnImplementsUsingTheInterfaceAreBothListed() {
        var doc = RenderedDocument.of(FACTS, NODES);
        var uses = referencesTo(doc, "Node { id");

        // `node` on Query, and the `Node` token of each implements.
        var implementers = Stream.of("Customer", "Film", "Level", "Address")
            .map(type -> {
                int line = doc.lineOf("type " + type + " implements Node");
                return tuple(line, doc.column(line, "implements Node") + "implements ".length());
            });
        var field = Stream.of(doc.at(doc.lineOf("node(id: ID!): Node"), "node("));
        assertThat(uses).extracting(startLine(), startColumn())
            .containsExactlyElementsOf(sorted(Stream.concat(implementers, field)));
    }

    @Test
    void anArgumentUsingTheInputTypeIsListed() {
        var doc = RenderedDocument.of(FACTS, CONTAINERS);
        var uses = referencesTo(doc, "OccupantFilter {");

        // The argument's own site: `filter` inside the field's argument list.
        assertThat(uses).extracting(startLine(), startColumn())
            .containsExactly(doc.at(doc.lineOf("filtered(filter: OccupantFilter)"), "filter: OccupantFilter"));
    }

    /**
     * The cursor on a use answers with the same population as the cursor on the declaration. The
     * two shapes are different tree-sitter nodes and the same question, which is why the provider
     * resolves both to a name before reading anything.
     */
    @Test
    void aCursorOnAUseAnswersTheSameAsACursorOnTheDeclaration() {
        var doc = RenderedDocument.of(FACTS, CONTAINERS);
        assertThat(referencesTo(doc, "Customer!"))
            .isNotEmpty()
            .isEqualTo(referencesTo(doc, "Customer implements"));
    }

    @Test
    void theDeclarationJoinsTheListOnlyWhenTheEditorAsksForIt() {
        var doc = RenderedDocument.of(FACTS, CONTAINERS);
        var uses = referencesTo(doc, "Customer implements");
        var withDeclaration = referencesTo(doc, "Customer implements", true);

        assertThat(withDeclaration).containsAll(uses);
        assertThat(withDeclaration).filteredOn(site -> !uses.contains(site))
            .extracting(startLine(), startColumn())
            .containsExactly(tuple(doc.lineOf("type Customer implements"), 0));
    }

    /**
     * Every declaration site joins, not the one a jump would pick. An extension is a place the name
     * is written, so an author about to rename the type needs to see it.
     */
    @Test
    void anExtensionIsADeclarationSiteOfItsOwn() {
        var doc = RenderedDocument.of(FACTS, EXTENDED);
        var uses = referencesTo(doc, "Film!");
        var withDeclaration = referencesTo(doc, "Film!", true);

        assertThat(withDeclaration).containsAll(uses);
        assertThat(withDeclaration).filteredOn(site -> !uses.contains(site))
            .extracting(startLine())
            .containsExactly(doc.lineOf("type Film implements"), doc.lineOf("extend type Film"));
    }

    /**
     * Nothing uses the type, so the answer is an empty list. Distinct from declining: the surface
     * understood the question and the schema's answer is that there are no uses. A
     * {@code @nodeId(typeName:)} naming it is a string, not a type position.
     */
    @Test
    void aTypeNothingUsesAnswersAnEmptyList() {
        assertThat(referencesTo(RenderedDocument.of(FACTS, CONTAINERS), "Anything =")).isEmpty();
    }

    /**
     * A built-in scalar is declared by the language, and every schema is full of fields returning
     * one. Listing them is noise rather than an answer, so the cursor resolves to nothing.
     */
    @Test
    void aBuiltinScalarIsNotASubject() {
        assertThat(referencesTo(RenderedDocument.of(FACTS, CONTAINERS), "String @field")).isEmpty();
    }

    /**
     * A field declaration name is the member-usage subject, which this surface defers. Declining is
     * what keeps a deferred subject from quietly answering with the enclosing type's population.
     */
    @Test
    void aCursorOnAFieldDeclarationNameIsNotYetASubject() {
        assertThat(referencesTo(RenderedDocument.of(FACTS, CONTAINERS), "firstName: String")).isEmpty();
    }

    /**
     * A session outside a build answers with an empty list rather than falling back to the buffers.
     * The asymmetry with the intra-schema jump is deliberate and is the freshness decision: no arm
     * here can answer from open buffers, because the population is workspace-wide and the buffers
     * are whatever the author has open.
     */
    @Test
    void aSessionWithNoStoreAnswersEmpty() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, RenderedDocument.of(FACTS, CONTAINERS).text());

        var uses = ws.withView(uri, List.<Location>of(), file ->
            TypeReferences.compute(file, Optional.empty(), cursorOn(ws, uri, "Customer implements"), false));
        assertThat(uses).isEmpty();
    }

    private static List<Location> referencesTo(RenderedDocument doc, String token) {
        return referencesTo(doc, token, false);
    }

    /**
     * Opens the document's rendered file as the buffer the cursor sits in, so the request is the one
     * an editor makes: a position in a real file, answered from the graph that captured it.
     */
    private static List<Location> referencesTo(RenderedDocument doc, String token, boolean includeDeclaration) {
        var ws = new Workspace();
        ws.didOpen(doc.uri(), 1, doc.text());
        List<Location> uses = FACTS.read(doc.path(), graph -> ws.withView(doc.uri(), List.<Location>of(),
            file -> TypeReferences.compute(file, graph.handle(), cursorOn(ws, doc.uri(), token),
                includeDeclaration)));
        assertThat(uses).allSatisfy(use -> assertThat(use.getUri()).isEqualTo(doc.uri()));
        return uses;
    }

    private static List<Tuple> sorted(Stream<Tuple> sites) {
        return sites.sorted(Comparator.comparing((Tuple t) -> (Integer) t.toList().get(0))
            .thenComparing(t -> (Integer) t.toList().get(1))).toList();
    }

    private static java.util.function.Function<Location, Integer> startLine() {
        return use -> use.getRange().getStart().getLine();
    }

    private static java.util.function.Function<Location, Integer> startColumn() {
        return use -> use.getRange().getStart().getCharacter();
    }

    /** Lands inside the first occurrence of {@code token}, never on its first edge. */
    private static Point cursorOn(Workspace ws, String uri, String token) {
        String source = ws.withView(uri, null, v -> new String(v.source(), StandardCharsets.UTF_8));
        if (source == null) {
            throw new AssertionError("uri '" + uri + "' is not open");
        }
        int idx = source.indexOf(token);
        if (idx < 0) {
            Assertions.fail("token '" + token + "' not in source of " + uri);
        }
        int line = 0;
        int lineStart = 0;
        for (int i = 0; i < idx; i++) {
            if (source.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return new Point(line, (idx - lineStart) + 1);
    }
}
