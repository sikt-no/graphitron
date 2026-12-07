package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Set;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;

/**
 * Every directive application in a captured graph resolves to a definition, checked on each fact
 * document's graph ({@link FactGraphs}) as a case of its own. A case reads its own document's graph
 * and nothing about any other, so {@code -Dfacts} narrows the cases as it does
 * {@code FactExpectationTest}'s, and they run concurrently.
 */
class CapturedGraphInvariantsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @ParameterizedTest(name = "{0}")
    @MethodSource("no.sikt.graphitron.model.test.FactDocuments#paths")
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("every application in a captured graph resolves to a definition")
    void everyApplicationResolves(String path) {
        FACTS.read(path, graph -> {
            assertThat(unresolvedApplications(graph.handle().dsl(), graph.handle().graphName()))
                .as(path + ": every application of a defined or bundled directive resolves to its"
                    + " definition; applications with no definition and no recorded refusal naming"
                    + " them, federation's and @link's set aside")
                .isEmpty();
            return null;
        });
    }

    /**
     * Graphitron's bundled vocabulary is transcribed like an author's definitions, so an
     * application of a directive the graph or that vocabulary defines resolves to a definition. Two
     * kinds of application have none, and are told apart by name rather than by graph: a federation
     * directive a graph's link brings in, under the local name {@code graphitron_federation_definition}
     * states for it, and the {@code @link} application itself, the link specification's own. Every
     * other application, a linked graph's included, resolves, or its graph records the refusal:
     * assembly's {@code DirectiveUndeclaredError} naming that directive, which is what a document
     * applying an undeclared directive on purpose states as its defect. Matched on the directive's
     * name in the problem's message, so one undeclared directive sets aside no other. These are
     * {@code graph}'s directives applied with neither.
     */
    private static Set<String> unresolvedApplications(DSLContext dsl, String graph) {
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        var dir = GRAPHQL_DIRECTIVE;
        var federation = GRAPHITRON_FEDERATION_DEFINITION;
        var problem = GRAPHQL_SCHEMA_PROBLEM;
        var federated = selectOne().from(federation)
            .where(federation.GRAPH_NAME.eq(app.GRAPH_NAME),
                federation.LOCAL_NAME.eq(inline("@").concat(app.DIRECTIVE_NAME)));
        var undefined = dsl.selectDistinct(app.DIRECTIVE_NAME).from(app)
            .where(app.GRAPH_NAME.eq(graph), app.DIRECTIVE_NAME.ne("link"))
            .andNotExists(federated)
            .andNotExists(selectOne().from(dir)
                .where(dir.GRAPH_NAME.eq(app.GRAPH_NAME), dir.DIRECTIVE_NAME.eq(app.DIRECTIVE_NAME)))
            .fetch(app.DIRECTIVE_NAME);
        var names = new TreeSet<String>();
        for (var name : undefined) {
            boolean recorded = dsl.fetchExists(problem, problem.GRAPH_NAME.eq(graph),
                problem.STAGE.eq("ASSEMBLY"), problem.ERROR_CLASS.eq("DirectiveUndeclaredError"),
                problem.MESSAGE.contains("undeclared directive '" + name + "'"));
            if (!recorded) {
                names.add("@" + name);
            }
        }
        return names;
    }
}
