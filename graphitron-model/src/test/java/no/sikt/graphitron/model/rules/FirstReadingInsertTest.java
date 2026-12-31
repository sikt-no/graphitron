package no.sikt.graphitron.model.rules;

import no.sikt.graphitron.model.Public;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactDocuments;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.TableOptions;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A graph's first reading inserts where a later reading stages, prunes and merges
 * ({@link RuleText#firstReading}), and the rows it stores are the rows the staged path stores. Each
 * case runs one fact document twice into a store lent from the population, under two graph names, once as a capture runs it and once with
 * {@link RuleText#ALWAYS_STAGE} set, and compares the two graphs' rows of every relation keyed by
 * graph. A document whose script ticks captures again after its first reading, so its later steps
 * take the staged path both times and the comparison covers a recapture over rows a first reading
 * inserted.
 *
 * <p>The same holds one grain up, for the relations keyed by a source or by an ordered classpath: a
 * reading that inserted a classpath entry's, a catalog source's or a classpath's row inserts the
 * slices keyed by it, and stores the rows staging stores. Those relations are every graph's, so each
 * of those cases captures into stores lent under mixed keys of its own, which hold none of the
 * corpus's sources before it, and compares the stores.
 */
class FirstReadingInsertTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The bookkeeping of a capture, which says when, how long and through how many statements rather
     * than what was read: the staged path runs more statements, so these differ by design.
     */
    private static final Set<Table<?>> BOOKKEEPING = Set.of(Public.PUBLIC.STORE_GRAPH_PROGRESS,
        Public.PUBLIC.STORE_GRAPH_WRITE, Public.PUBLIC.STORE_GRAPH_WRITE_STAGE, Public.PUBLIC.STORE_GRAPH_READ,
        Public.PUBLIC.STORE_GRAPH_CAPTURE_POSITION, Public.PUBLIC.STORE_GRAPH_CAPTURE_FAILURE);

    /** Columns a wall clock or a file's modification time writes, which two runs cannot share. */
    private static final Set<String> CLOCKED = Set.of("STAMP", "MTIME", "TIME_SPENT_MS");

    @ParameterizedTest
    @ValueSource(strings = {"scenarios/connection-producers", "defects/field-path-entry"})
    @DisplayName("a first reading that inserts stores the rows the staged path stores")
    void insertsWhatStagingStores(String path) {
        var catalog = CatalogInput.of(TestRunContext.of());
        FACTS.lend(catalog, ClasspathCorpus.entries(), lent -> {
            var dsl = lent.dsl();
            // Named apart from the lent directory, whose path the rows carry and which both share.
            String inserting = lent.graphName() + "-inserted";
            String staging = lent.graphName() + "-staged";
            FactDocuments.capture(dsl, inserting, path, lent.directory(), catalog, ClasspathCorpus.entries());
            var inserted = graphRows(dsl, inserting);
            // The lent store is held for the body, so the setting reaches no other test's capture.
            dsl.configuration().data(RuleText.ALWAYS_STAGE, Boolean.TRUE);
            try {
                FactDocuments.capture(dsl, staging, path, lent.directory(), catalog, ClasspathCorpus.entries());
            } finally {
                dsl.configuration().data().remove(RuleText.ALWAYS_STAGE);
            }
            var staged = graphRows(dsl, staging);
            assertThat(inserted.get("GRAPHITRON_OCCURRENCE")).as("the document's occurrences").isNotEmpty();
            var differing = new ArrayList<String>();
            inserted.forEach((table, rows) -> {
                if (!rows.equals(staged.get(table))) {
                    var only = new ArrayList<>(rows);
                    only.removeAll(staged.get(table));
                    var missing = new ArrayList<>(staged.get(table));
                    missing.removeAll(rows);
                    differing.add(table + ": inserted only " + only + ", staged only " + missing);
                }
            });
            assertThat(differing).as("relations whose rows differ between the two ways").isEmpty();
            return null;
        });
    }

    /** The document the source-keyed cases capture: a catalog, the corpus's classes and its calls. */
    private static final String DOCUMENT = "scenarios/connection-producers";

    @Test
    @DisplayName("a reading that inserts new sources and classpaths stores the rows the staged path stores")
    void insertsWhatStagingStoresForSourcesAndClasspaths() {
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        var inserted = FACTS.lendMixed("first-reading-sources-inserted", null, lent -> {
            String graph = lent.graphName() + "-inserted";
            capture(lent.dsl(), graph, lent.directory(), catalog, classpath);
            return sharedRows(lent.dsl(), graph);
        });
        var staged = FACTS.lendMixed("first-reading-sources-staged", null, lent -> {
            String graph = lent.graphName() + "-staged";
            lent.dsl().configuration().data(RuleText.ALWAYS_STAGE, Boolean.TRUE);
            try {
                capture(lent.dsl(), graph, lent.directory(), catalog, classpath);
            } finally {
                lent.dsl().configuration().data().remove(RuleText.ALWAYS_STAGE);
            }
            return sharedRows(lent.dsl(), graph);
        });
        assertThat(inserted.get("CODE_METHOD")).as("the corpus's methods").isNotEmpty();
        assertThat(inserted.get("SQL_TABLE")).as("the catalog's tables").isNotEmpty();
        assertThat(inserted.get("CODE_CLASSPATH_CLASS")).as("the classpath's classes").isNotEmpty();
        assertThat(differing(inserted, staged)).as("source- and classpath-keyed relations whose rows differ"
            + " between inserting and staging").isEmpty();
    }

    @Test
    @DisplayName("a second graph over sources the store holds stages them, and leaves the rows one graph left")
    void aSecondGraphOverHeldSourcesStages() {
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lendMixed("first-reading-sources-second-graph", null, lent -> {
            String first = lent.graphName() + "-first";
            capture(lent.dsl(), first, lent.directory(), catalog, classpath);
            var once = sharedRows(lent.dsl(), first);
            String second = lent.graphName() + "-second";
            capture(lent.dsl(), second, lent.directory(), catalog, classpath);
            assertThat(differing(once, sharedRows(lent.dsl(), first)))
                .as("source- and classpath-keyed relations a second graph over the same sources changed")
                .isEmpty();
            assertThat(differing(once, sharedRows(lent.dsl(), second)))
                .as("the second graph's classpath, which is the first's, as the first graph left it")
                .isEmpty();
            return null;
        });
    }

    @Test
    @DisplayName("a reading opening a new entry beside a held one stores the rows the staged path stores")
    void aReadingOfNewAndHeldEntriesInsertsWhatStagingStores() {
        var inserted = FACTS.lendMixed("first-reading-sources-mixed-inserted", null,
            lent -> newBesideHeld(lent, false));
        var staged = FACTS.lendMixed("first-reading-sources-mixed-staged", null,
            lent -> newBesideHeld(lent, true));
        assertThat(inserted.get("CODE_METHOD")).as("the corpus's methods").isNotEmpty();
        assertThat(differing(inserted, staged)).as("source- and classpath-keyed relations whose rows differ"
            + " between inserting and staging, over a reading of a new entry beside a held one").isEmpty();
    }

    /**
     * A graph over every entry but the scalar one, then a graph over all of them with the service
     * entry's source row unvouched, as a capture stopped before vouching leaves it: the second
     * reading opens the service entry again, held, whose rows it stages and merges, beside the scalar
     * entry it is the first to read and the classpath it is the first to order. Returns the rows of
     * the second graph's sources and classpath.
     */
    private static Map<String, List<String>> newBesideHeld(FactGraphs.LentGraph lent, boolean stage) {
        var dsl = lent.dsl();
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        var withheld = ClasspathCorpus.scalars().path();
        if (stage) {
            dsl.configuration().data(RuleText.ALWAYS_STAGE, Boolean.TRUE);
        }
        try {
            capture(dsl, lent.graphName() + "-partial", lent.directory(), catalog, classpath.stream()
                .filter(entry -> !entry.path().equals(withheld)).toList());
            var source = Public.PUBLIC.STORE_SOURCE;
            assertThat(dsl.update(source).setNull(source.STAMP)
                    .where(source.SOURCE_NAME.eq(ClasspathCorpus.service().path().toString())).execute())
                .as("the service entry's source row, unvouched").isEqualTo(1);
            String graph = lent.graphName() + "-whole";
            capture(dsl, graph, lent.directory(), catalog, classpath);
            return sharedRows(dsl, graph);
        } finally {
            dsl.configuration().data().remove(RuleText.ALWAYS_STAGE);
        }
    }

    /** Runs {@link #DOCUMENT} into {@code dsl} under {@code graph}, every capture its script asks for. */
    private static void capture(DSLContext dsl, String graph, Path directory, CatalogInput catalog,
                                List<ClasspathEntry> classpath) {
        Scenario.load(DOCUMENT).run(directory, (folder, at, first, stated) ->
            CapturedStore.captureFolder(dsl, folder, graph, catalog, classpath, SubjectConfig.none(),
                List.of(), at, !first), claim -> { });
    }

    /** The relations whose rows differ between {@code left} and {@code right}, each with how. */
    private static List<String> differing(Map<String, List<String>> left, Map<String, List<String>> right) {
        var differing = new ArrayList<String>();
        var tables = new TreeSet<>(left.keySet());
        tables.addAll(right.keySet());
        for (String table : tables) {
            var rows = left.getOrDefault(table, List.of());
            var others = right.getOrDefault(table, List.of());
            if (!rows.equals(others)) {
                var only = new ArrayList<>(rows);
                only.removeAll(others);
                var missing = new ArrayList<>(others);
                missing.removeAll(rows);
                differing.add(table + ": left only " + only + ", right only " + missing);
            }
        }
        return differing;
    }

    /**
     * The rows of every base relation keyed by no graph and by a source or an ordered classpath, as
     * text in order, the clocked columns left out: a source-keyed relation's rows of the corpus's
     * classpath entries and catalog sources, which a lent store's ballast graph never reads, and a
     * classpath-keyed relation's rows of {@code graph}'s classpath.
     */
    private static Map<String, List<String>> sharedRows(DSLContext dsl, String graph) {
        var s = Public.PUBLIC.STORE_SOURCE;
        var gc = Public.PUBLIC.CODE_GRAPH_CLASSPATH;
        var rows = new TreeMap<String, List<String>>();
        for (Table<?> table : Public.PUBLIC.getTables()) {
            Field<?> source = table.field("SOURCE_NAME");
            Field<?> classpath = table.field("CLASSPATH_ID");
            if (table.field("GRAPH_NAME") != null || (source == null && classpath == null)
                    || table.getOptions().type() == TableOptions.TableType.VIEW) {
                continue;
            }
            var where = new ArrayList<Condition>();
            if (source != null) {
                where.add(source.cast(String.class).in(DSL.select(s.SOURCE_NAME).from(s)
                    .where(s.SOURCE_KIND.in("JAR", "DIRECTORY", "LIBRARY", "PLATFORM", "JOOQ_SCHEMA"))));
            }
            if (classpath != null) {
                where.add(classpath.cast(String.class).in(DSL.select(gc.CLASSPATH_ID).from(gc)
                    .where(gc.GRAPH_NAME.eq(graph))));
            }
            var selected = Arrays.stream(table.fields())
                .filter(f -> !CLOCKED.contains(f.getName().toUpperCase()) && !f.getDataType().isDateTime())
                .toList();
            rows.put(table.getName().toUpperCase(), dsl.select(selected).from(table).where(where)
                .fetch().stream()
                .map(row -> row.intoList().stream()
                    .map(value -> value instanceof Object[] array ? Arrays.deepToString(array) : String.valueOf(value))
                    .collect(Collectors.joining("|")))
                .sorted()
                .toList());
        }
        return rows;
    }

    /**
     * {@code graph}'s rows of every base relation keyed by graph, as text in order, the clocked
     * columns left out and the graph's name written as {@code <graph>}. The relations are read off
     * the generated schema, not the database's information schema, which H2 rebuilds on every scan.
     */
    private static Map<String, List<String>> graphRows(DSLContext dsl, String graph) {
        var rows = new TreeMap<String, List<String>>();
        for (Table<?> table : Public.PUBLIC.getTables()) {
            Field<?> graphName = table.field("GRAPH_NAME");
            if (graphName == null || table.getOptions().type() == TableOptions.TableType.VIEW
                    || BOOKKEEPING.contains(table)) {
                continue;
            }
            var selected = Arrays.stream(table.fields())
                .filter(f -> !CLOCKED.contains(f.getName().toUpperCase()) && !f.getDataType().isDateTime())
                .toList();
            rows.put(table.getName().toUpperCase(), dsl.select(selected).from(table)
                .where(graphName.cast(String.class).eq(graph))
                .fetch().stream()
                .map(row -> row.intoList().stream()
                    .map(value -> value instanceof Object[] array ? Arrays.deepToString(array) : String.valueOf(value))
                    .map(text -> text.replace(graph, "<graph>"))
                    .collect(Collectors.joining("|")))
                .sorted()
                .toList());
        }
        return rows;
    }
}
