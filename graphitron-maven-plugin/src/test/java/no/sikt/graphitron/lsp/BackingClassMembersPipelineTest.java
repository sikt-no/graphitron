package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.completions.FieldCompletions;
import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.fixtures.R157FilmPojo;
import no.sikt.graphitron.lsp.fixtures.R157FilmRecord;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.config.ClasspathEntry;
import org.eclipse.lsp4j.CompletionItem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline tier for @field member completion over classes another module compiled: real backing
 * classes ({@link R157FilmRecord}, {@link R157FilmPojo}) in the LSP module's test output, read by
 * capture as a classpath entry of this one. Each case exercises {@link FieldCompletions} and
 * {@link Diagnostics} against the class's one store over both cases' types, so the backing and what it
 * offers come off one reading. Which class a producer's return type backs is the store's rule, claimed by the fact
 * document {@code scenarios/type-backing-sweep}.
 */
class BackingClassMembersPipelineTest {

    /**
     * Both cases' types in one schema, captured once for the class: the record-backed {@code FilmCard}
     * and the bean-backed {@code FilmPojoView}, each returned by a service of the LSP module's test
     * output.
     */
    private static final String SDL = """
        type FilmCard {
            filmId: Int @field(name: "filmId")
            title: String @field(name: "title")
        }
        type FilmPojoView {
            filmId: Int @field(name: "filmId")
            title: String @field(name: "title")
        }
        type Query {
            x: FilmCard @service(service: {className: "no.sikt.graphitron.lsp.fixtures.R157Service", method: "makeFilmRecord"})
            y: FilmPojoView @service(service: {className: "no.sikt.graphitron.lsp.fixtures.R157Service", method: "makeFilmPojo"})
        }
        """;

    @TempDir
    static Path tmp;

    private static StoreFixture store;

    @BeforeAll
    static void captureOnce() {
        store = StoreFixture.of(tmp, SDL, List.of(new ClasspathEntry(testClassesRoot(),
            ClasspathEntry.Origin.PROJECT, null, null)));
    }

    @AfterAll
    static void close() {
        if (store != null) {
            store.close();
        }
    }

    @Test
    void recordBackedTypeSurfacesComponentsThroughThePipeline() {
        var completions = completionsAt(
            "type FilmCard {\n"
                + "    filmId: Int @field(name: \"\")\n"
                + "    title: String @field(name: \"title\")\n"
                + "}\n", 1);
        assertThat(completions).extracting(CompletionItem::getLabel)
            .containsExactly("filmId", "title");

        var diags = diagnosticsFor(
            "type FilmCard {\n"
                + "    filmId: Int @field(name: \"TYPO\")\n"
                + "}\n");
        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("TYPO").contains("component");
    }

    @Test
    void pojoBackedTypeSurfacesBeanAccessorsThroughThePipeline() {
        // The bean rule itself is the store's; that this class's accessors reach the author as member
        // names is what the completion leg of the record case pins, over the same census.
        assertThat(completionsAt(
            "type FilmPojoView {\n"
                + "    filmId: Int @field(name: \"\")\n"
                + "}\n", 1))
            .extracting(CompletionItem::getLabel)
            .contains("filmId", "title");
    }

    // ---- Pipeline helpers ----

    private static Path testClassesRoot() {
        try {
            return Paths.get(R157FilmRecord.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new RuntimeException(e);
        }
    }

    // ---- LSP-side drivers ----

    private static List<CompletionItem> completionsAt(String source, int line) {
        Point cursor = new Point(line, source.split("\n")[line].indexOf("\"\"") + 1);
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("no directive at cursor"));
        var vocab = BundledVocabulary.get();
        var locOpt = vocab.locateAt(directive, cursor, bytes);
        if (locOpt.isEmpty()) return List.of();
        var context = no.sikt.graphitron.lsp.completions.CompletionContext.from(locOpt.get(), bytes);
        // Both halves of the arm come from the one root this test read: the store captured it,
        // and names the backing class and what it offers off the same rows.
        return FieldCompletions.generate(vocab, store.handle(), context, directive, cursor, bytes);
    }

    private static List<org.eclipse.lsp4j.Diagnostic> diagnosticsFor(String source) {
        var file = WorkspaceFileTestSupport.snapshot(source);
        return Diagnostics.compute(BundledVocabulary.get(), "", file, Optional.of(store.handle()));
    }
}
