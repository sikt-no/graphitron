package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.ReadsWholePopulation;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_LINK_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT;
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
 * What holds of any captured graph, whatever it states, checked over every fact document's graph
 * ({@link FactGraphs}): every file the reading declared from is recorded as a source, its ordinals
 * and its non-null decode agree with what was written, every directive application resolves to a
 * definition, and every field hangs off a declaration site of its own type.
 *
 * <p>Each case compares one graph at a time, graphs being the inner loop, so one statement's text
 * repeats with only the graph bound and stays planned; a comparison over a whole store at once holds
 * every graph's rows on the heap. Each also says the population gave it something to compare, since
 * an invariant over nothing passes all the same.
 */
@ReadsWholePopulation
class CapturedGraphInvariantsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Every file the reading declared a type from has a source row. The SDL side declares no
     * foreign key into {@code store_source}: a schema-level row can carry a null source name, and
     * the foreign key doctrine puts one only where the writer stands on the parent while writing the
     * child. Reachability is what the partition rule asks for, and these rows are it.
     */
    @Test
    @DisplayName("every schema file a reading declared from has a source row")
    void schemaFilesAreRecordedAsSources() {
        var d = GRAPHQL_TYPE_DECLARATION;
        var s = STORE_SOURCE;
        var unrecorded = new ArrayList<String>();
        int[] declaring = {0};
        eachGraph((dsl, graph) -> {
            declaring[0] += dsl.fetchCount(dsl.selectDistinct(d.SOURCE_NAME).from(d)
                .where(d.GRAPH_NAME.eq(graph), d.SOURCE_NAME.isNotNull()));
            dsl.selectDistinct(d.SOURCE_NAME).from(d)
                .where(d.GRAPH_NAME.eq(graph), d.SOURCE_NAME.isNotNull())
                .andNotExists(selectOne().from(s)
                    .where(s.SOURCE_NAME.eq(d.SOURCE_NAME), s.SOURCE_KIND.eq("SCHEMA_FILE")))
                .fetch(d.SOURCE_NAME)
                .forEach(source -> unrecorded.add(graph + " " + source));
        });
        assertThat(declaring[0]).as("the documents declare types, so this pins something").isPositive();
        assertThat(unrecorded).as("declaring files with no SCHEMA_FILE source row").isEmpty();
    }

    /**
     * The non-null decode agrees with the type expression it was read from, on a field and an
     * argument alike: an outermost {@code !} is {@code non_null}. The list depth and the named type
     * are the tables' own checks; this one waits on {@code non_null} becoming a column generated from
     * the expression, which is what a column equal to a rendering of its row is.
     */
    @Test
    @DisplayName("the non-null decode agrees with the captured type expression, on fields and arguments")
    void nonNullDecodeAgreesWithTypeSdl() {
        var f = GRAPHQL_FIELD;
        var a = GRAPHQL_ARGUMENT;
        var disagreeing = new ArrayList<String>();
        int[] decoded = {0, 0};
        eachStore(dsl -> {
            decoded[0] += dsl.fetchCount(f);
            decoded[1] += dsl.fetchCount(a);
            dsl.select(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME, f.TYPE_SDL).from(f)
                .where(f.NON_NULL.ne(f.TYPE_SDL.like("%!")))
                .fetch()
                .forEach(row -> disagreeing.add("field " + row.intoList()));
            dsl.select(a.GRAPH_NAME, a.TYPE_NAME, a.FIELD_NAME, a.ARGUMENT_NAME, a.TYPE_SDL).from(a)
                .where(a.NON_NULL.ne(a.TYPE_SDL.like("%!")))
                .fetch()
                .forEach(row -> disagreeing.add("argument " + row.intoList()));
        });
        assertThat(decoded[0]).as("the documents declare fields, so this pins something").isPositive();
        assertThat(decoded[1]).as("the documents declare arguments, so this pins something").isPositive();
        assertThat(disagreeing).as("fields and arguments whose non_null contradicts type_sdl").isEmpty();
    }

    /** A type's declaration sites number densely from zero, its extensions after its definition. */
    @Test
    @DisplayName("merge ordinals are dense from zero within each type")
    void mergeOrdinalsAreDense() {
        var d = GRAPHQL_TYPE_DECLARATION;
        var gaps = new ArrayList<String>();
        int[] merged = {0};
        eachGraph((dsl, graph) -> {
            merged[0] += dsl.fetchCount(d, d.GRAPH_NAME.eq(graph), d.MERGE_ORDINAL.gt(0));
            dsl.select(d.TYPE_NAME).from(d)
                .where(d.GRAPH_NAME.eq(graph))
                .groupBy(d.TYPE_NAME)
                .having(max(d.MERGE_ORDINAL).ne(count().minus(1)))
                .fetch(d.TYPE_NAME)
                .forEach(type -> gaps.add(graph + " " + type));
        });
        assertThat(merged[0]).as("the documents extend a type, so a type has more than one site")
            .isPositive();
        assertThat(gaps).as("types whose declaration sites do not number densely from 0").isEmpty();
    }

    /**
     * A directive's applications at one coordinate number densely from zero. The partition the
     * ordinal is dense within is the coordinate, which is what the relation is keyed by, so one
     * check covers every site.
     */
    @Test
    @DisplayName("application ordinals are dense from zero within each coordinate")
    void applicationOrdinalsAreDense() {
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        var gaps = new ArrayList<String>();
        int[] repeated = {0};
        eachGraph((dsl, graph) -> {
            repeated[0] += dsl.fetchCount(app, app.GRAPH_NAME.eq(graph), app.ORDINAL.gt(0));
            dsl.select(app.COORDINATE, app.DIRECTIVE_NAME).from(app)
                .where(app.GRAPH_NAME.eq(graph))
                .groupBy(app.COORDINATE, app.DIRECTIVE_NAME)
                .having(max(app.ORDINAL).ne(count().minus(1)))
                .fetch()
                .forEach(row -> gaps.add(graph + " " + row.intoList()));
        });
        assertThat(repeated[0]).as("the documents repeat a directive at one coordinate, so this pins"
            + " more than a lone application").isPositive();
        assertThat(gaps).as("application ordinals, at every coordinate that carries one").isEmpty();
    }

    /**
     * Node key-column positions are dense from zero within each table. It matters more here than
     * for an ordinal a reader only orders by: an encoded identity is built position by position, so
     * a gap would silently shorten a key. The rows are a catalog source's rather than a graph's, so
     * this is stated once per store.
     */
    @Test
    @DisplayName("node key-column positions are dense from zero within each table")
    void nodeKeyColumnPositionsAreDense() {
        var k = SQL_NODE_KEY_COLUMN;
        var gaps = new ArrayList<String>();
        int[] stated = {0};
        FACTS.warm(FACTS.paths());
        FACTS.eachStore((dsl, graphs) -> {
            stated[0] += dsl.fetchCount(k);
            dsl.select(k.SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME).from(k)
                .groupBy(k.SOURCE_NAME, k.TABLE_SCHEMA, k.TABLE_NAME)
                .having(max(k.POSITION).ne(count().minus(1)))
                .fetch()
                .forEach(row -> gaps.add(row.intoList().toString()));
            return null;
        });
        assertThat(stated[0]).as("the catalogs state node key columns, so this pins something")
            .isPositive();
        assertThat(gaps).as("tables whose stated entries do not number densely from 0").isEmpty();
    }

    /**
     * Graphitron's bundled vocabulary is transcribed like an author's definitions, so an
     * application of a directive the graph or that vocabulary defines resolves to a definition. Two
     * kinds of application have none, and are told apart by name rather than by graph: a federation
     * directive a graph's link brings in, under the local name {@code graphitron_federation_definition}
     * states for it, and the {@code @link} application itself, the link specification's own. Every
     * other application in every graph, a linked graph's included, resolves, or its graph records the
     * refusal: assembly's {@code DirectiveUndeclaredError} naming that directive, which is what a
     * document applying an undeclared directive on purpose states as its defect. Matched on the
     * directive's name in the problem's message, so one undeclared directive sets aside no other.
     */
    @Test
    @DisplayName("every application of a defined or bundled directive resolves to its definition")
    void everyApplicationResolvesToItsDefinition() {
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        var dir = GRAPHQL_DIRECTIVE;
        var federation = GRAPHITRON_FEDERATION_DEFINITION;
        var link = GRAPHITRON_AST_LINK_ENTRY;
        var problem = GRAPHQL_SCHEMA_PROBLEM;
        var unresolved = new TreeSet<String>();
        var refused = new TreeSet<String>();
        int[] checked = {0};
        int[] checkedInLinkedGraphs = {0};
        eachGraph((dsl, graph) -> {
            var federated = selectOne().from(federation)
                .where(federation.GRAPH_NAME.eq(app.GRAPH_NAME),
                    federation.LOCAL_NAME.eq(inline("@").concat(app.DIRECTIVE_NAME)));
            var underTheClaim = app.GRAPH_NAME.eq(graph).and(app.DIRECTIVE_NAME.ne("link"))
                .andNotExists(federated);
            int count = dsl.fetchCount(app, underTheClaim);
            checked[0] += count;
            if (dsl.fetchExists(link, link.GRAPH_NAME.eq(graph))) {
                checkedInLinkedGraphs[0] += count;
            }
            var undefined = dsl.selectDistinct(app.DIRECTIVE_NAME).from(app)
                .where(underTheClaim)
                .andNotExists(selectOne().from(dir)
                    .where(dir.GRAPH_NAME.eq(app.GRAPH_NAME), dir.DIRECTIVE_NAME.eq(app.DIRECTIVE_NAME)))
                .fetch(app.DIRECTIVE_NAME);
            for (var name : undefined) {
                boolean recorded = dsl.fetchExists(problem, problem.GRAPH_NAME.eq(graph),
                    problem.STAGE.eq("ASSEMBLY"), problem.ERROR_CLASS.eq("DirectiveUndeclaredError"),
                    problem.MESSAGE.contains("undeclared directive '" + name + "'"));
                (recorded ? refused : unresolved).add(graph + " @" + name);
            }
        });
        assertThat(checked[0]).as("applications under the claim, so this pins something").isPositive();
        assertThat(checkedInLinkedGraphs[0])
            .as("a linked graph's own applications stay under the claim, only what the link brings in"
                + " being told apart")
            .isPositive();
        assertThat(unresolved).as("applications with no definition and no recorded refusal naming them,"
                + " federation's and @link's set aside")
            .isEmpty();
        assertThat(refused).as("an undeclared directive a document applies on purpose is refused and"
                + " recorded, so the second arm is exercised")
            .isNotEmpty();
    }

    /**
     * Every field hangs off a declaration site of its own type. No constraint holds this: the
     * foreign key to the site runs through the nullable {@code declaration_*_ref} columns, which
     * {@code ON DELETE SET NULL} empties, so the site is restated here from the field's own
     * columns.
     */
    @Test
    @DisplayName("every element hangs off a declaration site of its own type")
    void elementSiteReferencesAreTotal() {
        var f = GRAPHQL_FIELD;
        var d = GRAPHQL_TYPE_DECLARATION;
        var orphans = new ArrayList<String>();
        int[] fields = {0};
        eachGraph((dsl, graph) -> {
            fields[0] += dsl.fetchCount(f, f.GRAPH_NAME.eq(graph));
            dsl.select(f.TYPE_NAME, f.FIELD_NAME).from(f)
                .where(f.GRAPH_NAME.eq(graph))
                .andNotExists(selectOne().from(d)
                    .where(d.GRAPH_NAME.eq(f.GRAPH_NAME), d.TYPE_NAME.eq(f.TYPE_NAME),
                        d.SOURCE_NAME.eq(f.SOURCE_NAME), d.SOURCE_LINE.eq(f.DECLARATION_LINE),
                        d.SOURCE_COLUMN.eq(f.DECLARATION_COLUMN)))
                .fetch()
                .forEach(row -> orphans.add(graph + " " + row.intoList()));
        });
        assertThat(fields[0]).as("the documents declare fields, so this pins something").isPositive();
        assertThat(orphans).as("fields with no declaration site").isEmpty();
    }

    /** Runs {@code body} over each store of the population, every document captured first. */
    private static void eachStore(java.util.function.Consumer<DSLContext> body) {
        FACTS.warm(FACTS.paths());
        FACTS.eachStore((dsl, graphs) -> {
            body.accept(dsl);
            return null;
        });
    }

    /** Runs {@code body} over each graph of the population, every document captured first. */
    private static void eachGraph(java.util.function.BiConsumer<DSLContext, String> body) {
        FACTS.warm(FACTS.paths());
        FACTS.eachStore((dsl, graphs) -> {
            graphs.forEach(graph -> body.accept(dsl, graph));
            return null;
        });
    }

}
