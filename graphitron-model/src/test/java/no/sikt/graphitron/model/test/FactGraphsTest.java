package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.ModelCapture;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The fact-graph population: each graph captured once whoever asks, read only through a connection
 * that can select and nothing else, and stored beside graphs of its own catalog alone.
 */
class FactGraphsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** Documents read over the default catalog, enough of them to land in more than one store. */
    private static final List<String> DEFAULT_CATALOG = List.of("scenarios/field-key-row",
        "scenarios/as-connection", "scenarios/default-order", "scenarios/catalog-routines",
        "scenarios/producer-claim", "scenarios/code-reference-owner", "scenarios/table-binding",
        "scenarios/enum-binding");

    /** A document read with no catalog, and one read over a catalog of its own. */
    private static final String NO_CATALOG = "scenarios/result-handed-record";
    private static final String OWN_CATALOG = "defects/column-match-claim-own-catalog";

    @Test
    @DisplayName("a graph asked for from several threads at once is captured once")
    void capturedOnce() throws Exception {
        var path = "scenarios/field-key-row";
        try (var pool = Executors.newFixedThreadPool(4)) {
            var reads = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 4; i++) {
                Callable<Integer> read = () -> FACTS.read(path,
                    graph -> graph.handle().dsl().fetchCount(GRAPHITRON_FIELD,
                        GRAPHITRON_FIELD.GRAPH_NAME.eq(graph.handle().graphName())));
                reads.add(pool.submit(read));
            }
            for (var read : reads) {
                assertThat(read.get()).as("fields in the graph").isPositive();
            }
        }
        assertThat(FACTS.captures(path)).isEqualTo(1);
    }

    @Test
    @DisplayName("a write inside a read is refused by the database")
    void writesAreRefused() {
        var path = "scenarios/field-key-row";
        assertThatThrownBy(() -> FACTS.read(path,
                graph -> graph.handle().dsl().deleteFrom(GRAPHITRON_FIELD).execute()))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> FACTS.read(path,
                graph -> graph.handle().dsl().execute("CREATE TABLE scribble (x INT)")))
            .isInstanceOf(DataAccessException.class);
        int fields = FACTS.read(path, graph -> graph.handle().dsl().fetchCount(GRAPHITRON_FIELD,
            GRAPHITRON_FIELD.GRAPH_NAME.eq(path)));
        assertThat(fields).as("the graph's fields are all still there").isPositive();
    }

    @Test
    @DisplayName("graphs of different catalogs never share a store, and one catalog's stores agree")
    void storesAreKeyedByCatalog() {
        var asked = new ArrayList<>(DEFAULT_CATALOG);
        asked.add(NO_CATALOG);
        asked.add(OWN_CATALOG);
        var defaultCatalog = Set.copyOf(DEFAULT_CATALOG);
        record Seen(String path, Set<String> held, int tables) {}
        var seen = beside(asked, (path, held, dsl) -> new Seen(path, held, dsl.fetchCount(SQL_TABLE)));

        for (var read : seen) {
            var kinds = read.held().stream()
                .map(graph -> defaultCatalog.contains(graph) ? "default"
                    : graph.equals(NO_CATALOG) ? "none" : "own")
                .distinct()
                .toList();
            assertThat(kinds).as("catalogs sharing the store holding %s", read.held()).hasSize(1);
        }
        var defaultReads = seen.stream().filter(read -> defaultCatalog.contains(read.path())).toList();
        assertThat(defaultReads.stream().map(Seen::held).distinct().toList())
            .as("the default catalog's graphs fill each of its stores").hasSize(FactGraphs.SHARDS_PER_CATALOG);
        assertThat(defaultReads.stream().map(Seen::tables).distinct().toList())
            .as("sql_table, keyed by no graph, holds the same rows in every store of one catalog")
            .hasSize(1);
        assertThat(seen.stream().filter(read -> read.path().equals(NO_CATALOG)).map(Seen::tables).toList())
            .as("a store holding a graph read with no catalog holds no catalog's tables")
            .containsExactly(0);
    }

    /** What a read of a document's graph sees of the store it landed in. */
    private interface StoreView<T> {
        T seen(String path, Set<String> held, org.jooq.DSLContext dsl);
    }

    /**
     * Captures each of {@code paths}, then reads each one's store: which of {@code paths} it holds,
     * and what {@code view} finds there. Every graph is captured before any is read, so a store's
     * graphs among {@code paths} are the same whichever of them a read goes through.
     */
    private static <T> List<T> beside(List<String> paths, StoreView<T> view) {
        paths.forEach(path -> FACTS.read(path, graph -> null));
        var asked = Set.copyOf(paths);
        return paths.stream().map(path -> FACTS.read(path, graph -> {
            var dsl = graph.handle().dsl();
            var held = new java.util.TreeSet<>(dsl.selectDistinct(STORE_GRAPH.GRAPH_NAME).from(STORE_GRAPH)
                .fetch(STORE_GRAPH.GRAPH_NAME));
            held.retainAll(asked);
            return view.seen(path, Set.copyOf(held), dsl);
        })).toList();
    }

    /** Documents read over a classpath fixture, by the fixture each names. */
    private static final java.util.Map<String, String> FIXTURE_CLASSPATH = java.util.Map.of(
        "defects/type-backing-partition-library-named", "library-named",
        "defects/type-backing-partition-library-nameless", "library-nameless",
        "scenarios/type-backing-partition-corpus-and-library", "corpus-and-library-named",
        "scenarios/code-reference-copied-entry", "service-copy",
        "defects/classpath-order-code-reference", "corpus-and-library-named");

    @Test
    @DisplayName("graphs of different classpaths never share a store, so a class read off a fixture is no row beside a corpus graph")
    void storesAreKeyedByClasspath() {
        var asked = new ArrayList<>(DEFAULT_CATALOG);
        asked.addAll(FIXTURE_CLASSPATH.keySet());
        var corpus = Set.copyOf(DEFAULT_CATALOG);
        record Seen(String path, Set<String> held, int libraryClasses) {}
        var seen = beside(asked, (path, held, dsl) -> new Seen(path, held,
            dsl.fetchCount(CODE_CLASS, CODE_CLASS.CLASS_NAME.eq("lib.HolderService"))));

        for (var read : seen) {
            var classpaths = read.held().stream()
                .map(graph -> corpus.contains(graph) ? "corpus" : FIXTURE_CLASSPATH.get(graph))
                .distinct()
                .toList();
            assertThat(classpaths).as("classpaths sharing the store holding %s", read.held()).hasSize(1);
        }
        assertThat(seen.stream().filter(read -> corpus.contains(read.path()))
                .map(Seen::libraryClasses).toList())
            .as("code_class, keyed by no graph, holds no class of the library in a store of corpus graphs")
            .isNotEmpty()
            .containsOnly(0);
        assertThat(seen.stream()
                .filter(read -> read.path().equals("defects/type-backing-partition-library-named"))
                .map(Seen::libraryClasses).toList())
            .as("while the store of a graph read over the library holds it")
            .containsExactly(1);
    }

    @Test
    @DisplayName("a path naming no plain document is refused, naming the shape a path takes")
    void unknownPathsAreRefused() {
        assertThatThrownBy(() -> FACTS.read("field-key-row", graph -> null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("scenarios/field-key-row");
    }

    @Test
    @DisplayName("a read nested in a read of the same store sees the graph its own call captured")
    void aNestedReadSeesItsOwnCapture() {
        // The run's population has captured every document once the corpus cases have run, so
        // whether one is left to capture nested would depend on which classes ran first. A
        // population of the test's own has captured nothing.
        try (var population = FactGraphs.ownPopulation("nested-read")) {
            var facts = FactGraphs.readerOver(population);
            try {
                var outer = "scenarios/field-key-row";
                facts.read(outer, graph -> null);
                var inner = facts.uncapturedBeside(outer).orElseThrow(() -> new AssertionError(
                    "every document in " + outer + "'s store is captured already; nothing is left to capture nested"));
                var seen = facts.read(outer, graph -> {
                    int graphs = facts.read(inner, nested -> nested.handle().dsl().fetchCount(STORE_GRAPH,
                        STORE_GRAPH.GRAPH_NAME.eq(nested.handle().graphName())));
                    int fields = graph.handle().dsl().fetchCount(GRAPHITRON_FIELD,
                        GRAPHITRON_FIELD.GRAPH_NAME.eq(graph.handle().graphName()));
                    return List.of(graphs, fields);
                });
                assertThat(seen.get(0)).as("the nested read sees " + inner + "'s graph, captured inside the outer read")
                    .isEqualTo(1);
                assertThat(seen.get(1)).as("the outer read still reads its own graph after the nested one ended")
                    .isPositive();
                assertThat(facts.captures(inner)).isEqualTo(1);
            } finally {
                facts.closeReaders();
            }
        }
    }

    private static final String INLINE_SDL = """
        type Query { inlineFilm: InlineFilm }
        type InlineFilm { title: String }
        """;

    @Test
    @DisplayName("an inline schema is captured under a name of its own and read back scoped to it")
    void inlineSchemasAreReadScoped() {
        var catalog = CatalogInput.of(TestRunContext.of());
        record Read(String graph, int fields, boolean typed) {}
        var first = FACTS.readInline("fixture", INLINE_SDL, catalog, graph -> new Read(
            graph.handle().graphName(),
            graph.handle().dsl().fetchCount(GRAPHITRON_FIELD,
                GRAPHITRON_FIELD.GRAPH_NAME.eq(graph.handle().graphName())),
            graph.registry().types().containsKey("InlineFilm")));
        var second = FACTS.readInline("fixture", INLINE_SDL, catalog,
            graph -> graph.handle().graphName());

        assertThat(first.fields()).as("the inline graph's fields").isPositive();
        assertThat(first.typed()).as("the registry of the file the SDL was written to").isTrue();
        assertThat(second).as("each inline schema gets a graph of its own").isNotEqualTo(first.graph());
    }

    @Test
    @DisplayName("an inline schema's store holds graphs not its own, so an unscoped read meets their rows")
    void inlineStoresHoldOtherGraphs() {
        var graphs = FACTS.readInline("fixture", INLINE_SDL, null, graph -> graph.handle().dsl()
            .selectDistinct(GRAPHITRON_FIELD.GRAPH_NAME).from(GRAPHITRON_FIELD)
            .fetch(GRAPHITRON_FIELD.GRAPH_NAME));
        assertThat(graphs).as("the ballast, or the documents and inline schemas captured before it")
            .hasSizeGreaterThan(1);
    }

    @Test
    @DisplayName("a write inside an inline read is refused by the database")
    void inlineWritesAreRefused() {
        assertThatThrownBy(() -> FACTS.readInline("fixture", INLINE_SDL, null,
                graph -> graph.handle().dsl().deleteFrom(GRAPHITRON_FIELD).execute()))
            .isInstanceOf(DataAccessException.class);
    }

    /**
     * A test whose subject writes is lent a pool store rather than opening one: the store an inline
     * schema of its catalog and classpath lands in, with other graphs in it, writable under a graph
     * name of its own, kept apart from the documents' graphs.
     */
    @Test
    @DisplayName("a lent store takes writes under a graph of its own, beside graphs the population keeps")
    void aLentStoreTakesWritesUnderItsOwnGraph() {
        // An inline read first, so the key's store exists and the lend shares it.
        FACTS.readInline("fixture", INLINE_SDL, null, graph -> null);
        long before = FactGraphs.population().inlineBoots(null, List.of());

        String lent = FACTS.lend(null, List.of(), graph -> {
            ModelCapture.writeGraph(graph.dsl(), new GraphIdentity(graph.graphName(), graph.directory()),
                LocalDateTime.now());
            assertThat(graph.dsl().fetchCount(STORE_GRAPH, STORE_GRAPH.GRAPH_NAME.eq(graph.graphName())))
                .as("the write lands under the lent graph").isOne();
            assertThat(graph.dsl().fetchCount(STORE_GRAPH))
                .as("in a store holding other graphs").isGreaterThan(1);
            return graph.graphName();
        });

        assertThat(FactGraphs.population().inlineBoots(null, List.of()) - before)
            .as("the lend boots no store of its own").isZero();
        assertThatThrownBy(() -> FACTS.read(lent, graph -> null))
            .as("the lent graph is not one of the documents' graphs")
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("inline schemas over one catalog and classpath boot no stores beyond the population's for it")
    void inlineSchemasShareThePopulationsStores() {
        // Counted for the key alone: the population's captures boot other keys' stores meanwhile.
        long before = FactGraphs.population().inlineBoots(null, List.of());
        for (int i = 0; i < 3 * FactGraphs.SHARDS_PER_CATALOG; i++) {
            FACTS.readInline("fixture", INLINE_SDL, null, graph -> null);
        }
        assertThat(FactGraphs.population().inlineBoots(null, List.of()) - before).as("at most one boot per store of the key")
            .isLessThanOrEqualTo(FactGraphs.SHARDS_PER_CATALOG);
    }

    @Test
    @DisplayName("a store that stops answering is retired, and the next read gets a fresh one")
    void aBrokenStoreIsRetired() {
        // A classpath no other test captures over, so the store shut down here is this test's alone.
        var classpath = List.of(ClasspathCorpus.jooqRuntime());
        long before = FactGraphs.retired();
        assertThatThrownBy(() -> FACTS.readInline("fixture", INLINE_SDL, null, classpath, graph -> {
                FactGraphs.population().shutDownStoreOf(graph.handle().graphName());
                return graph.handle().dsl().fetchCount(GRAPHITRON_FIELD);
            }))
            .isInstanceOf(RuntimeException.class);
        assertThat(FactGraphs.retired()).as("the shut-down store").isEqualTo(before + 1);
        for (int i = 0; i < 2; i++) {
            int fields = FACTS.readInline("fixture", INLINE_SDL, null, classpath, graph -> graph.handle().dsl()
                .fetchCount(GRAPHITRON_FIELD, GRAPHITRON_FIELD.GRAPH_NAME.eq(graph.handle().graphName())));
            assertThat(fields).as("every read after it, in the store that replaced it").isPositive();
        }
    }

    @Test
    @DisplayName("a store that refuses one statement and still answers is kept")
    void aRefusedStatementRetiresNothing() {
        long before = FactGraphs.retired();
        assertThatThrownBy(() -> FACTS.readInline("fixture", INLINE_SDL, null,
                graph -> graph.handle().dsl().fetch("SELECT * FROM NO_SUCH_RELATION")))
            .isInstanceOf(DataAccessException.class);
        assertThat(FactGraphs.retired()).isEqualTo(before);
    }
}
