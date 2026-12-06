package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.TreeSet;
import java.util.function.BiFunction;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_DECLARATION;
import static no.sikt.graphitron.model.Tables.SQL_NODE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.selectOne;

/**
 * What holds of any captured graph, whatever it states, checked on each fact document's graph
 * ({@link FactGraphs}) as a case of its own: every file the reading declared from is recorded as a
 * source, its ordinals agree with what was written, every directive application resolves to a
 * definition, and every field hangs off a declaration site of its own type. A case reads its own
 * document's graph and nothing about any other, so {@code -Dfacts} narrows the cases as it does
 * {@code FactExpectationTest}'s, and they run concurrently.
 *
 * <p>The one check of the catalog's facts rather than a graph's reads the catalog once, through the
 * document that states its node metadata.
 */
class CapturedGraphInvariantsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String DOCUMENTS = "no.sikt.graphitron.model.test.FactDocuments#paths";

    /**
     * Every file the reading declared a type from has a source row. The SDL side declares no
     * foreign key into {@code store_source}: a schema-level row can carry a null source name, and
     * the foreign key doctrine puts one only where the writer stands on the parent while writing the
     * child. Reachability is what the partition rule asks for, and these rows are it.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource(DOCUMENTS)
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("every schema file a reading declared from has a source row")
    void schemaFilesAreRecordedAsSources(String path) {
        var d = GRAPHQL_TYPE_DECLARATION;
        var s = STORE_SOURCE;
        assertThat(rows(path, (dsl, graph) -> dsl.selectDistinct(d.SOURCE_NAME).from(d)
                .where(d.GRAPH_NAME.eq(graph), d.SOURCE_NAME.isNotNull())
                .andNotExists(selectOne().from(s)
                    .where(s.SOURCE_NAME.eq(d.SOURCE_NAME), s.SOURCE_KIND.eq("SCHEMA_FILE")))
                .fetch(d.SOURCE_NAME)))
            .as(path + ": declaring files with no SCHEMA_FILE source row")
            .isEmpty();
    }

    /** A type's declaration sites number densely from zero, its extensions after its definition. */
    @ParameterizedTest(name = "{0}")
    @MethodSource(DOCUMENTS)
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("merge ordinals are dense from zero within each type")
    void mergeOrdinalsAreDense(String path) {
        var d = GRAPHQL_TYPE_DECLARATION;
        assertThat(rows(path, (dsl, graph) -> dsl.select(d.TYPE_NAME).from(d)
                .where(d.GRAPH_NAME.eq(graph))
                .groupBy(d.TYPE_NAME)
                .having(max(d.MERGE_ORDINAL).ne(count().minus(1)))
                .fetch(d.TYPE_NAME)))
            .as(path + ": types whose declaration sites do not number densely from 0")
            .isEmpty();
    }

    /**
     * A directive's applications at one coordinate number densely from zero. The partition the
     * ordinal is dense within is the coordinate, which is what the relation is keyed by, so one
     * check covers every site.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource(DOCUMENTS)
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("application ordinals are dense from zero within each coordinate")
    void applicationOrdinalsAreDense(String path) {
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        assertThat(rows(path, (dsl, graph) -> dsl.select(app.COORDINATE, app.DIRECTIVE_NAME).from(app)
                .where(app.GRAPH_NAME.eq(graph))
                .groupBy(app.COORDINATE, app.DIRECTIVE_NAME)
                .having(max(app.ORDINAL).ne(count().minus(1)))
                .fetch()
                .map(row -> row.intoList().toString())))
            .as(path + ": application ordinals, at every coordinate that carries one")
            .isEmpty();
    }

    /**
     * Node key-column positions are dense from zero within each table. It matters more here than
     * for an ordinal a reader only orders by: an encoded identity is built position by position, so
     * a gap would silently shorten a key. The rows are the catalog's rather than a graph's, so this
     * reads them once, from the store of the document that states the catalog's node metadata; a
     * store holds one catalog's rows, so every row it reads is that catalog's.
     */
    @Test
    @DisplayName("node key-column positions are dense from zero within each table")
    void nodeKeyColumnPositionsAreDense() {
        var k = SQL_NODE_KEY_COLUMN;
        record Seen(int stated, List<String> gaps) {}
        var seen = FACTS.read("scenarios/catalog-node-metadata", graph -> {
            var dsl = graph.handle().dsl();
            return new Seen(dsl.fetchCount(k),
                dsl.select(k.SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME).from(k)
                    .groupBy(k.SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME)
                    .having(max(k.POSITION).ne(count().minus(1)))
                    .fetch()
                    .map(row -> row.intoList().toString()));
        });
        assertThat(seen.stated()).as("the catalog states node key columns, so this pins something")
            .isPositive();
        assertThat(seen.gaps()).as("tables whose stated entries do not number densely from 0").isEmpty();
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
     * name in the problem's message, so one undeclared directive sets aside no other.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource(DOCUMENTS)
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("every application of a defined or bundled directive resolves to its definition")
    void everyApplicationResolvesToItsDefinition(String path) {
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        var dir = GRAPHQL_DIRECTIVE;
        var federation = GRAPHITRON_FEDERATION_DEFINITION;
        var problem = GRAPHQL_SCHEMA_PROBLEM;
        var unresolved = read(path, (dsl, graph) -> {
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
        });
        assertThat(unresolved).as(path + ": applications with no definition and no recorded refusal"
                + " naming them, federation's and @link's set aside")
            .isEmpty();
    }

    /**
     * Every field hangs off a declaration site of its own type. No constraint holds this: the
     * foreign key to the site runs through the nullable {@code declaration_*_ref} columns, which
     * {@code ON DELETE SET NULL} empties, so the site is restated here from the field's own
     * columns.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource(DOCUMENTS)
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("every element hangs off a declaration site of its own type")
    void elementSiteReferencesAreTotal(String path) {
        var f = GRAPHQL_FIELD;
        var d = GRAPHQL_TYPE_DECLARATION;
        assertThat(rows(path, (dsl, graph) -> dsl.select(f.TYPE_NAME, f.FIELD_NAME).from(f)
                .where(f.GRAPH_NAME.eq(graph))
                .andNotExists(selectOne().from(d)
                    .where(d.GRAPH_NAME.eq(f.GRAPH_NAME), d.TYPE_NAME.eq(f.TYPE_NAME),
                        d.SOURCE_NAME.eq(f.SOURCE_NAME), d.SOURCE_LINE.eq(f.DECLARATION_LINE),
                        d.SOURCE_COLUMN.eq(f.DECLARATION_COLUMN)))
                .fetch()
                .map(row -> row.intoList().toString())))
            .as(path + ": fields with no declaration site")
            .isEmpty();
    }

    /** The rows {@code body} finds over {@code path}'s graph, typed as a list for the assertion. */
    private static List<?> rows(String path, BiFunction<DSLContext, String, ? extends List<?>> body) {
        return read(path, body::apply);
    }

    /** {@code body} over {@code path}'s graph, in one read, with the graph's name. */
    private static <T> T read(String path, BiFunction<DSLContext, String, T> body) {
        return FACTS.read(path, graph -> body.apply(graph.handle().dsl(), graph.handle().graphName()));
    }
}
