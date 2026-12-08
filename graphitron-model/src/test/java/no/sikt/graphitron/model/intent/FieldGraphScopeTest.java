package no.sikt.graphitron.model.intent;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A field's column table and the connection shapes it navigates are a graph's own, the
 * one thing a fact document cannot state, a document being one graph. Two graphs share a store and
 * one catalog and declare the same fields, with {@code Language} bound to different tables, so a
 * rule that lost its graph predicate would answer each coordinate from both bindings; a third graph
 * declares no connection at all. Each graph is a fact document, which claims its own rows; what is
 * asked here is only that the graphs keep them apart.
 */
class FieldGraphScopeTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** What each graph holds, read inside the one lend that captured the three. */
    private record Answers(List<String> languageTables, List<String> actorTables,
                           List<String> languageConnections, List<String> actorConnections,
                           List<String> otherConnections) {}

    private static Answers answers;

    @BeforeAll
    static void threeGraphs() {
        var jooq = CatalogInput.of(TestRunContext.of());
        // No classpath: nothing these graphs ask is read off one, and the capture is cheaper without.
        var classpath = List.<ClasspathEntry>of();
        answers = FACTS.lend(jooq, classpath, lent -> {
            String language = lent.document("scenarios/field-scope-binding-language", "language", jooq, classpath);
            String actor = lent.document("scenarios/field-scope-binding-actor", "actor", jooq, classpath);
            String other = lent.document("layouts/anchor", "other", jooq, classpath);
            var dsl = lent.dsl();
            return new Answers(columnTables(dsl, language), columnTables(dsl, actor),
                connections(dsl, language), connections(dsl, actor), connections(dsl, other));
        });
    }

    @Test
    void eachGraphResolvesItsOwnBinding() {
        assertThat(answers.languageTables()).containsExactly("language");
        assertThat(answers.actorTables()).containsExactly("actor");
    }

    @Test
    void aConnectionShapeIsReadInTheGraphThatDeclaresIt() {
        assertThat(answers.languageConnections()).contains("LanguageConnection");
        assertThat(answers.actorConnections()).contains("LanguageConnection");
        assertThat(answers.otherConnections()).isEmpty();
    }

    private static List<String> columnTables(DSLContext dsl, String graph) {
        var t = GRAPHITRON_PATH_NEED_TABLE;
        return dsl.select(t.LANDING_TABLE).from(t)
            .where(t.GRAPH_NAME.eq(graph), t.COORDINATE.eq("Film.languages"))
            .fetch(t.LANDING_TABLE);
    }

    private static List<String> connections(DSLContext dsl, String graph) {
        var t = GRAPHITRON_CONNECTION;
        return dsl.select(t.TYPE_NAME).from(t)
            .where(t.GRAPH_NAME.eq(graph))
            .fetch(t.TYPE_NAME);
    }
}
