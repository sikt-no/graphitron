package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.definition.DeclarationDefinitions;
import no.sikt.graphitron.lsp.facts.SdlTypeUsages;
import no.sikt.graphitron.lsp.hover.DeclarationHovers;
import no.sikt.graphitron.lsp.inlay.InlayHints;
import no.sikt.graphitron.lsp.state.InlayHintConfig;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The editor's declaration hovers and inlay hints read stored relations and no view. A view is
 * evaluated whole on every read where H2 cannot push the asked coordinate into it, which is what
 * made a field hover cost seconds on a large graph; a key lookup in a table does not grow with the
 * graph. The rule is checked on the statements each surface issues, against every view the store
 * declares, so a new line reading a view fails here rather than on a large schema in someone's
 * editor.
 */
class EditorReadsNoViewTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Column fields that match and miss, a field down a path, a nesting type read from two tables and
     * a node type: every arm of either hover answers somewhere in it.
     */
    private static final String COLUMNS = "defects/field-target-column";

    @Test
    void noDeclarationHoverStatementNamesAView() {
        List<String> views = FACTS.read(COLUMNS, graph -> views(graph.handle()));
        assertThat(views).as("the store declares views, so the check can fail").isNotEmpty();

        var statements = new ArrayList<String>();
        FACTS.read(COLUMNS, graph -> {
            var handle = recording(graph.handle(), statements);
            hover(handle, "type Query { films: [Film!]! }\n", 0, "type Query { fil".length());
            hover(handle, "type Film @table(name: \"film\") {\n    title: String\n}\n", 1,
                "    titl".length());
            hover(handle, "type Film @table(name: \"film\") {\n    titel: String\n}\n", 1,
                "    tite".length());
            hover(handle, "type Film @table(name: \"film\") {\n    plainKey: String\n}\n", 1,
                "    plain".length());
            hover(handle, "type Details {\n    title: String\n}\n", 1, "    titl".length());
            hover(handle, "type Film @table(name: \"film\") {\n    title: String\n}\n", 0,
                "type Fi".length());
            hover(handle,
                "type Lang implements Node @table(name: \"language\") @node {\n    id: ID!\n}\n", 0,
                "type Lan".length());
            hover(handle, "type Details {\n    title: String\n}\n", 0, "type Deta".length());
            return null;
        });
        assertThat(statements).hasSize(8);

        assertThat(viewsNamed(views, statements)).as("views a declaration hover read").isEmpty();
    }

    @Test
    void noInlayHintStatementNamesAView() {
        List<String> views = FACTS.read(COLUMNS, graph -> views(graph.handle()));
        var statements = new ArrayList<String>();
        var source = """
            type Film @table(name: "film") {
                title: String @field
                titel: String
                plainKey: String @field(name: "name") @reference(path: [{key: "film_language_id_fkey"}])
                details: Details
            }
            type Details { title: String }
            type Lang implements Node @table(name: "language") @node { id: ID! }
            """;
        var file = WorkspaceFileTestSupport.snapshot(source);
        var end = file.tree().getRootNode().getEndPoint();
        var hints = FACTS.read(COLUMNS, graph -> InlayHints.compute(new InlayHintConfig(true, true, true, true), file,
            Optional.of(recording(graph.handle(), statements)),
            new Range(new Position(0, 0), new Position(end.row(), end.column()))));
        assertThat(hints).as("the region renders, so the statement was asked").isNotEmpty();
        assertThat(statements).hasSize(1);
        assertThat(viewsNamed(views, statements)).as("views an inlay request read").isEmpty();
    }

    @Test
    void theCheckSeesAViewWhereOneIsRead() {
        // The control: find-references on a type still reads graphql_poly_member, a view, so the
        // same check run over its statements has to find it, or the ones above pass by matching
        // nothing.
        List<String> views = FACTS.read(COLUMNS, graph -> views(graph.handle()));
        var statements = new ArrayList<String>();
        FACTS.read(COLUMNS, graph -> SdlTypeUsages.of(recording(graph.handle(), statements), "Film", false));
        assertThat(statements).isNotEmpty();
        assertThat(viewsNamed(views, statements)).isNotEmpty();
    }

    private static List<String> viewsNamed(List<String> views, List<String> statements) {
        List<String> named = new ArrayList<>();
        for (String view : views) {
            var pattern = Pattern.compile("\\b" + Pattern.quote(view) + "\\b", Pattern.CASE_INSENSITIVE);
            for (String sql : statements) {
                if (pattern.matcher(sql).find()) named.add(view);
            }
        }
        return named;
    }

    private static void hover(StoreHandle handle, String source, int line, int column) {
        assertThat(DeclarationHovers.compute(WorkspaceFileTestSupport.snapshot(source),
            Optional.of(handle), new Point(line, column))).isPresent();
    }

    /** The views the store declares. */
    private static List<String> views(StoreHandle handle) {
        return handle.dsl()
            .fetch("SELECT table_name FROM information_schema.views WHERE table_schema = 'PUBLIC'")
            .getValues(0, String.class);
    }

    /** The document's store, seen through a handle that records the SQL of every statement it executes. */
    private static StoreHandle recording(StoreHandle handle, List<String> statements) {
        var configuration = handle.dsl().configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    statements.add(ctx.sql());
                }
            }));
        return new StoreHandle(DSL.using(configuration), handle.graphName());
    }
}
