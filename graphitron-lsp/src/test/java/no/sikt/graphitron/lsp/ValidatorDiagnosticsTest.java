package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.SourceUri;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The replay of what a build said about a document. The companion {@link DiagnosticsTest} covers the
 * verdicts the walk reaches about the buffer itself; every case here is about a finding the store
 * holds for a fact document's graph, read back through the {@code diagnostic} view into the document's
 * own rendered file. Which defects a document has is the document's claim; what is pinned here is
 * where and how loudly the editor shows them.
 */
class ValidatorDiagnosticsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** For the refused parse alone, whose store holds the parser's own verdict. */
    @TempDir
    Path tmp;

    private static final String VALIDATOR = "graphitron-validator";

    private static final String PRODUCER_OUTCOME = "defects/producer-outcome";
    private static final String SPLIT_QUERY_REDUNDANT = "defects/split-query-redundant";
    private static final String MUTATION_UPSERT = "defects/mutation-upsert";
    private static final String DESCRIBED = "defects/described-declaration-anchor";

    private static final String ERRORS_FIELD_NOT_A_LIST = "graphitron.error-channel.errors-field-not-a-list";
    private static final String OUTCOME_FIELD_NON_NULL = "graphitron.error-channel.non-nullable-success-field";
    private static final String RESULT_SHAPES_CONFLICT = "GRAPHITRON_RESULT_SHAPES_CONFLICT";

    /**
     * No description: graphql-java reports the declaration's own position, so the squiggle keeps the
     * column-to-end-of-line range straight from the stored location, which is the re-anchor being
     * inert outside documentation.
     */
    @Test
    @DisplayName("an undocumented error defect replays as an Error from its column to the end of its line")
    void undocumentedDefectReplaysAsAnErrorFromItsColumnToTheEndOfItsLine() {
        var doc = RenderedDocument.of(FACTS, PRODUCER_OUTCOME);
        int line = doc.lineOf("type SinglePayload {");
        int column = doc.column(line, "error: FilmFailure");

        var diagnostics = FACTS.read(PRODUCER_OUTCOME, graph -> replay(graph.handle(), doc));

        assertThat(withCode(diagnostics, ERRORS_FIELD_NOT_A_LIST))
            .filteredOn(d -> d.getRange().getStart().getLine() == line)
            .singleElement()
            .satisfies(d -> {
                assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
                assertThat(d.getSource()).isEqualTo(VALIDATOR);
                assertThat(d.getRange()).isEqualTo(
                    new Range(new Position(line, column), new Position(line, Integer.MAX_VALUE)));
            });
    }

    @Test
    @DisplayName("a stored warning replays as a Warning")
    void storedWarningReplaysAsAWarning() {
        var doc = RenderedDocument.of(FACTS, SPLIT_QUERY_REDUNDANT);
        var diagnostics = FACTS.read(SPLIT_QUERY_REDUNDANT, graph -> replay(graph.handle(), doc));

        assertThat(withCode(diagnostics, "GRAPHITRON_SPLIT_QUERY_REDUNDANT"))
            .isNotEmpty()
            .allSatisfy(d -> {
                assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(d.getSource()).isEqualTo(VALIDATOR);
            });
    }

    @Test
    void aRefusedParseReplaysTheParsersOwnVerdict() {
        // The behaviour this slice recovers. A source the parser refused has no build output to
        // replay, so the incumbent showed the author nothing at all in the file they had just broken;
        // the SDL toolchain writes its refusal like any other verdict, and it replays like one.
        var broken = "type Foo { x: }\n";
        try (var fixture = StoreFixture.ofRefusedSchema(tmp, broken)) {
            var diags = replay(fixture.sourceName(), fixture.handle(), file(broken));
            assertThat(diags).singleElement().satisfies(d -> {
                assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
                assertThat(d.getSource()).isEqualTo(VALIDATOR);
            });
        }
    }

    /**
     * The upsert document's graph reads two files, its own and the anchor layout it pulls in. The
     * defects sit in its own; the anchor layout carries none, so a replay of it shows no defect only
     * because findings about the other file are left out. The anchor's own lint warnings, which carry
     * no code, are not this case's subject.
     */
    @Test
    @DisplayName("findings about another file of the graph are not replayed in this one")
    void findingsAboutOtherFilesAreNotReplayedHere() {
        var files = StoreFixture.documentFiles(FACTS, MUTATION_UPSERT);
        var own = only(files, Path.of("defects", "mutation-upsert.graphqls"));
        var anchor = only(files, Path.of("layouts", "anchor.graphqls"));

        FACTS.read(MUTATION_UPSERT, graph -> {
            var handle = graph.handle();
            int anchorRows = handle.dsl().fetchCount(DIAGNOSTIC,
                DIAGNOSTIC.GRAPH_NAME.eq(handle.graphName()), DIAGNOSTIC.FILE.eq(anchor.toString()),
                DIAGNOSTIC.LSP_CODE.isNotNull());
            assertThat(anchorRows).as("the anchor layout carries no defect of its own").isZero();

            List<Diagnostic> inOwn = replay(handle, own);
            List<Diagnostic> inAnchor = replay(handle, anchor);
            assertThat(withCode(inOwn, "GRAPHITRON_MUTATION_UPSERT")).isNotEmpty();
            assertThat(inAnchor)
                .filteredOn(d -> VALIDATOR.equals(d.getSource()) && d.getCode() != null)
                .isEmpty();
            return null;
        });
    }

    /**
     * graphql-java anchors a described definition's location at the opening delimiter of its doc
     * block, and the store keeps that position. The squiggle must land on the name, not the prose.
     * Own-line block form, on a type and on a field.
     */
    @Test
    @DisplayName("a defect at a declaration documented by an own-line block lands on the name")
    void ownLineBlockDescriptionReanchorsToTheName() {
        var doc = RenderedDocument.of(FACTS, DESCRIBED);
        assertLandsOnName(doc, "BlockTexts", RESULT_SHAPES_CONFLICT,
            doc.lineOf("Nested in film's row and handed back as film's own record.") - 1,
            doc.lineOf("type BlockTexts {"), "BlockTexts");
        assertLandsOnName(doc, "BlockDocumentedOutcome.blockTitle", OUTCOME_FIELD_NON_NULL,
            doc.lineOf("A value field an outcome may not leave null") - 1,
            doc.lineOf("blockTitle: String!"), "blockTitle");
    }

    /**
     * Inline block form {@code """..."""}, the case a content-newline heuristic over graphql-java's
     * description cannot place (it is indistinguishable from an own-line block) and the dominant
     * style in the directive schema.
     */
    @Test
    @DisplayName("a defect at a field documented by an inline block lands on the name")
    void inlineBlockDescriptionReanchorsToTheFieldName() {
        var doc = RenderedDocument.of(FACTS, DESCRIBED);
        assertLandsOnName(doc, "InlineDocumentedPayload.inlineError", ERRORS_FIELD_NOT_A_LIST,
            doc.lineOf("documented inline."), doc.lineOf("inlineError: FilmFailure"), "inlineError");
    }

    /** Single-line {@code "..."} description form, on a type and on a field. */
    @Test
    @DisplayName("a defect at a declaration documented by a single-line string lands on the name")
    void singleLineDescriptionReanchorsToTheName() {
        var doc = RenderedDocument.of(FACTS, DESCRIBED);
        assertLandsOnName(doc, "LineTexts", RESULT_SHAPES_CONFLICT,
            doc.lineOf("record, documented on one line."), doc.lineOf("type LineTexts {"), "LineTexts");
        assertLandsOnName(doc, "LineDocumentedPayload.lineError", ERRORS_FIELD_NOT_A_LIST,
            doc.lineOf("where errors arrive as a list, documented on one line."),
            doc.lineOf("lineError: FilmInvalid"), "lineError");
    }

    /**
     * The defect at {@code coordinate} is stored on {@code descriptionLine}, inside the description,
     * and replays as one error on {@code nameLine} spanning exactly {@code name}.
     */
    private static void assertLandsOnName(RenderedDocument doc, String coordinate, String lspCode,
                                          int descriptionLine, int nameLine, String name) {
        int column = doc.column(nameLine, name);
        var expected = new Range(new Position(nameLine, column), new Position(nameLine, column + name.length()));
        FACTS.read(DESCRIBED, graph -> {
            var handle = graph.handle();
            Integer stored = handle.dsl().select(DIAGNOSTIC.SOURCE_LINE).from(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(handle.graphName()), DIAGNOSTIC.COORDINATE.eq(coordinate),
                    DIAGNOSTIC.LSP_CODE.eq(lspCode))
                .fetchSingle(DIAGNOSTIC.SOURCE_LINE);
            assertThat(stored - 1)
                .as("%s is stored at its description, which is what the re-anchor is for", coordinate)
                .isEqualTo(descriptionLine);

            List<Diagnostic> codes = withCode(replay(handle, doc), lspCode);
            assertThat(codes)
                .as("%s replays on its name", coordinate)
                .filteredOn(d -> d.getRange().getStart().getLine() == nameLine)
                .singleElement()
                .satisfies(d -> {
                    assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
                    assertThat(d.getRange()).isEqualTo(expected);
                });
            assertThat(codes)
                .as("nothing of %s's squiggles its description", coordinate)
                .noneMatch(d -> d.getRange().getStart().getLine() == descriptionLine);
            return null;
        });
    }

    /** The validator's diagnostics carrying {@code lspCode}. */
    private static List<Diagnostic> withCode(List<Diagnostic> diagnostics, String lspCode) {
        return diagnostics.stream()
            .filter(d -> VALIDATOR.equals(d.getSource()))
            .filter(d -> d.getCode() != null && lspCode.equals(d.getCode().getLeft()))
            .toList();
    }

    /** {@code doc}'s rendered text, opened at its own URI, replayed against {@code handle}. */
    private static List<Diagnostic> replay(StoreHandle handle, RenderedDocument doc) {
        return Diagnostics.compute(BundledVocabulary.get(FACTS), doc.uri(), file(doc.text()), Optional.of(handle));
    }

    /** {@code path}'s text, opened at the URI its source name has, replayed against {@code handle}. */
    private static List<Diagnostic> replay(StoreHandle handle, Path path) {
        try {
            return replay(path.toString(), handle, file(Files.readString(path)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Diagnostic> replay(String sourceName, StoreHandle handle, FileSnapshot file) {
        return Diagnostics.compute(BundledVocabulary.get(FACTS), SourceUri.of(sourceName), file,
            Optional.of(handle));
    }

    /** The one file of {@code files} whose path ends in {@code suffix}. */
    private static Path only(List<Path> files, Path suffix) {
        var matching = files.stream().filter(file -> file.endsWith(suffix)).toList();
        assertThat(matching).as("rendered files ending in %s", suffix).hasSize(1);
        return matching.getFirst();
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
