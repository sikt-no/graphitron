package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.code_action.CodeActions;
import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The finding-keyed {@code QuickFix} branch, reading the corrections a capture stored: a fix-bearing
 * lint finding becomes a {@link CodeAction} whose edits, applied, yield the corrected SDL. Each case
 * opens a lint fact document's own rendered file as the buffer, so the rows read are the rows the
 * document claims. Which fix a rule computes is the document's claim; what is pinned here is the
 * projection: the edits on the wire, the finding's line as the request it answers, the file it
 * belongs to, and the buffer gate (a stored edit is a span in the text the capture read, so it is
 * offered only while the buffer still holds that text).
 */
class LintQuickFixTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PREFIX_AND_REASON = "scenarios/lint-prefix-and-reason";
    private static final String SPLIT_QUERY = "scenarios/splitquery-beside-child-service";
    private static final String INPUT_SUFFIX = "scenarios/lint-input-object-name-suffix";
    private static final String DESCRIPTION_PLACEHOLDER = "scenarios/description-placeholder";

    /** Every title a stored lint fix carries, which tells a lint quick fix from a detector's action. */
    private static final Set<String> LINT_FIX_TITLES = Set.of(
        "Rename field to camelCase", "Drop the type-name prefix", "Add a description placeholder",
        "Add a reason placeholder", "Remove the redundant @splitQuery");

    @Test
    @DisplayName("a stored rename becomes a quick fix replacing exactly the name")
    void aStoredRenameReplacesTheName() {
        var doc = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        int line = doc.lineOf("filmTitle: String");
        int column = doc.column(line, "filmTitle");
        inSession(PREFIX_AND_REASON, doc.uri(), doc.text(), workspace -> {
            var action = quickFix(workspace, doc.uri(), lineRange(line), "Drop the type-name prefix");

            assertThat(action.getKind()).isEqualTo(CodeActionKind.QuickFix);
            assertThat(edits(action, doc.uri())).singleElement().satisfies(edit -> {
                assertThat(edit.getRange()).isEqualTo(new Range(
                    new Position(line, column), new Position(line, column + "filmTitle".length())));
                assertThat(edit.getNewText()).isEqualTo("title");
            });
            assertThat(applyEdits(doc.text(), action, doc.uri()))
                .isEqualTo(doc.edited(line, "filmTitle", "title"));
        });
    }

    @Test
    @DisplayName("a stored deletion becomes a quick fix that removes the directive and nothing else")
    void aStoredDeletionRemovesTheDirective() {
        var doc = RenderedDocument.of(FACTS, SPLIT_QUERY);
        int line = doc.lineOf("rated: String @splitQuery");
        int column = doc.column(line, "@splitQuery");
        inSession(SPLIT_QUERY, doc.uri(), doc.text(), workspace -> {
            var action = quickFix(workspace, doc.uri(), lineRange(line), "Remove the redundant @splitQuery");

            assertThat(edits(action, doc.uri())).singleElement().satisfies(edit -> {
                assertThat(edit.getRange()).isEqualTo(new Range(
                    new Position(line, column), new Position(line, column + "@splitQuery".length())));
                assertThat(edit.getNewText()).isEmpty();
            });
            assertThat(applyEdits(doc.text(), action, doc.uri()))
                .isEqualTo(doc.edited(line, "@splitQuery", ""));
        });
    }

    @Test
    @DisplayName("a stored insertion becomes a quick fix that touches no existing text")
    void aStoredInsertionTouchesNoExistingText() {
        var doc = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        int line = doc.lineOf("description: String @deprecated");
        int after = doc.column(line, "@deprecated") + "@deprecated".length();
        inSession(PREFIX_AND_REASON, doc.uri(), doc.text(), workspace -> {
            var action = quickFix(workspace, doc.uri(), lineRange(line), "Add a reason placeholder");

            assertThat(edits(action, doc.uri())).singleElement().satisfies(edit ->
                assertThat(edit.getRange())
                    .as("an insertion is zero-width, straight after the directive's name")
                    .isEqualTo(new Range(new Position(line, after), new Position(line, after))));
            assertThat(applyEdits(doc.text(), action, doc.uri())).isEqualTo(doc.edited(line,
                "@deprecated", "@deprecated(reason: \"TODO: describe the deprecation\")"));
        });
    }

    /**
     * Two findings with no fix: a rule that offers none (a type rename would ripple to every
     * reference), and a rule withholding its fix where the author wrote arguments after the name.
     * The input object also has no description, a finding of its own whose fix is all its line offers.
     */
    @Test
    @DisplayName("a finding whose rule suggested nothing offers no quick fix")
    void aFindingWithoutAFixOffersNothing() {
        var suffix = RenderedDocument.of(FACTS, INPUT_SUFFIX);
        inSession(INPUT_SUFFIX, suffix.uri(), suffix.text(), workspace ->
            assertThat(lintFixes(workspace, suffix.uri(), lineRange(suffix.lineOf("input WidgetFilter"))))
                .as("the line's other finding, a missing description, brings its own fix and no other")
                .extracting(CodeAction::getTitle)
                .containsExactly("Add a description placeholder"));

        var reason = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        inSession(PREFIX_AND_REASON, reason.uri(), reason.text(), workspace ->
            assertThat(lintFixes(workspace, reason.uri(),
                lineRange(reason.lineOf("title: String @deprecated(reason: \" \")"))))
                .isEmpty());
    }

    /**
     * The description-placeholder document's graph reads two files: its own and the anchor layout it
     * pulls in, whose undescribed {@code FactAnchor} draws a finding with a placeholder fix. Asked of
     * the anchor's line, the anchor file offers that fix; asked of the same line number in the
     * document's own file, which holds a comment there, the graph offers nothing.
     */
    @Test
    @DisplayName("a fix for another file of the graph is not offered for this document")
    void aFixInAnotherFileIsNotOffered() {
        var files = StoreFixture.documentFiles(FACTS, DESCRIPTION_PLACEHOLDER);
        var own = only(files, Path.of("scenarios", "description-placeholder.graphqls"));
        var anchor = only(files, Path.of("layouts", "anchor.graphqls"));
        String ownText = read(own);
        String anchorText = read(anchor);
        int line = lineOf(anchorText, "type FactAnchor");
        assertThat(ownText.split("\n", -1)[line]).as("the own file's line %d is a comment", line).startsWith("#");

        try (var access = StoreFixture.access(FACTS, DESCRIPTION_PLACEHOLDER)) {
            var workspace = new Workspace();
            workspace.didOpen(own.toUri().toString(), 1, ownText);
            workspace.didOpen(anchor.toUri().toString(), 1, anchorText);
            workspace.setStore(access);

            assertThat(lintFixes(workspace, own.toUri().toString(), lineRange(line))).isEmpty();
            assertThat(lintFixes(workspace, anchor.toUri().toString(), lineRange(line)))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.getTitle()).isEqualTo("Add a description placeholder");
                    assertThat(edits(action, anchor.toUri().toString())).singleElement().satisfies(edit ->
                        assertThat(edit.getRange()).isEqualTo(
                            new Range(new Position(line, 0), new Position(line, 0))));
                });
        }
    }

    @Test
    @DisplayName("a fix is offered on its finding's line and not on another")
    void aFixIsOfferedOnItsFindingsLineOnly() {
        var doc = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        inSession(PREFIX_AND_REASON, doc.uri(), doc.text(), workspace ->
            assertThat(lintFixes(workspace, doc.uri(), lineRange(doc.lineOf("type Query"))))
                .extracting(CodeAction::getTitle)
                .doesNotContain("Drop the type-name prefix", "Add a reason placeholder"));
    }

    @Test
    @DisplayName("an edited buffer offers no quick fix, the stored spans addressing text it no longer holds")
    void anEditedBufferOffersNothing() {
        var doc = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        int line = doc.lineOf("filmTitle: String");
        inSession(PREFIX_AND_REASON, doc.uri(), doc.text(), workspace -> {
            assertThat(lintFixes(workspace, doc.uri(), lineRange(line)))
                .as("the unedited buffer is the captured text, so the fix is offered")
                .isNotEmpty();

            workspace.didChange(doc.uri(), 2, List.of(
                new TextDocumentContentChangeEvent("# a comment\n" + doc.text())));

            assertThat(lintFixes(workspace, doc.uri(), lineRange(line + 1))).isEmpty();
        });
    }

    @Test
    @DisplayName("a session without a store offers no lint quick fix")
    void aSessionWithoutAStoreOffersNothing() {
        var doc = RenderedDocument.of(FACTS, PREFIX_AND_REASON);
        var workspace = new Workspace();
        workspace.didOpen(doc.uri(), 1, doc.text());

        assertThat(lintFixes(workspace, doc.uri(), lineRange(doc.lineOf("filmTitle: String")))).isEmpty();
    }

    /**
     * A lint finding replays where the capture placed it, from its column to the end of its line, as
     * a warning: the declaration's own position, an undescribed input object starting at its keyword.
     */
    @Test
    @DisplayName("a stored lint finding replays as a Warning at its own range")
    void aStoredLintFindingReplaysAtItsOwnRange() {
        var doc = RenderedDocument.of(FACTS, INPUT_SUFFIX);
        int line = doc.lineOf("input WidgetFilter");
        int column = doc.column(line, "input WidgetFilter");

        var diagnostics = FACTS.read(INPUT_SUFFIX, graph -> Diagnostics.compute(BundledVocabulary.get(FACTS),
            doc.uri(), WorkspaceFileTestSupport.snapshot(doc.text()), Optional.of(graph.handle())));

        assertThat(diagnostics)
            .filteredOn(d -> "Input object type 'WidgetFilter' should have an 'Input' suffix.".equals(d.getMessage()))
            .singleElement()
            .satisfies(d -> {
                assertThat(d.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(d.getSource()).isEqualTo("graphitron-validator");
                assertThat(d.getRange()).isEqualTo(
                    new Range(new Position(line, column), new Position(line, Integer.MAX_VALUE)));
            });
    }

    // --- harness ---

    /** A session with {@code text} open at {@code uri}, reading {@code path}'s graph. */
    private static void inSession(String path, String uri, String text, Consumer<Workspace> body) {
        try (var access = StoreFixture.access(FACTS, path)) {
            var workspace = new Workspace();
            workspace.didOpen(uri, 1, text);
            workspace.setStore(access);
            body.accept(workspace);
        }
    }

    private static List<CodeAction> actions(Workspace workspace, String uri, Range range) {
        var params = new CodeActionParams(
            new TextDocumentIdentifier(uri), range, new CodeActionContext(List.of()));
        return CodeActions.compute(params, workspace).stream()
            .filter(Either::isRight).map(Either::getRight).toList();
    }

    /** The lint quick fixes offered for {@code range}, leaving the detector-driven actions out. */
    private static List<CodeAction> lintFixes(Workspace workspace, String uri, Range range) {
        return actions(workspace, uri, range).stream()
            .filter(ca -> LINT_FIX_TITLES.contains(ca.getTitle()))
            .toList();
    }

    private static CodeAction quickFix(Workspace workspace, String uri, Range range, String title) {
        return lintFixes(workspace, uri, range).stream()
            .filter(ca -> title.equals(ca.getTitle()))
            .reduce((a, b) -> { throw new AssertionError("two quick fixes titled " + title); })
            .orElseThrow(() -> new AssertionError("no quick fix titled " + title));
    }

    private static List<TextEdit> edits(CodeAction action, String uri) {
        return action.getEdit().getChanges().get(uri);
    }

    private static Range lineRange(int line) {
        return new Range(new Position(line, 0), new Position(line, Integer.MAX_VALUE));
    }

    private static Path only(List<Path> files, Path suffix) {
        var matching = files.stream().filter(file -> file.endsWith(suffix)).toList();
        assertThat(matching).as("rendered files ending in %s", suffix).hasSize(1);
        return matching.getFirst();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int lineOf(String text, String needle) {
        var lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(needle)) return i;
        }
        throw new AssertionError("no line containing '" + needle + "'");
    }

    /**
     * Applies a code action's text edits to {@code source}, spliced from the last position backward
     * so earlier offsets stay valid, as an LSP client applies a WorkspaceEdit.
     */
    private static String applyEdits(String source, CodeAction action, String uri) {
        List<TextEdit> edits = new ArrayList<>(edits(action, uri));
        edits.sort(Comparator
            .comparingInt((TextEdit e) -> e.getRange().getStart().getLine())
            .thenComparingInt(e -> e.getRange().getStart().getCharacter())
            .reversed());
        var sb = new StringBuilder(source);
        for (TextEdit edit : edits) {
            sb.replace(offset(source, edit.getRange().getStart()), offset(source, edit.getRange().getEnd()),
                edit.getNewText());
        }
        return sb.toString();
    }

    private static int offset(String source, Position pos) {
        int line = 0;
        int i = 0;
        while (line < pos.getLine() && i < source.length()) {
            if (source.charAt(i) == '\n') line++;
            i++;
        }
        return Math.min(i + pos.getCharacter(), source.length());
    }
}
