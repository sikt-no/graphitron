package no.sikt.graphitron.model.rules;

import no.sikt.graphitron.model.Public;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactDocuments;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.TableOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A graph's first reading inserts where a later reading stages, prunes and merges
 * ({@link RuleText#firstReading}), and the rows it stores are the rows the staged path stores. Each
 * case runs one fact document twice into a store lent from the population under a key of this
 * test's own, under two graph names, once as a capture runs it and once with
 * {@link RuleText#ALWAYS_STAGE} set, and compares the two graphs' rows of every relation keyed by
 * graph. A document whose script ticks captures again after its first reading, so its later steps
 * take the staged path both times and the comparison covers a recapture over rows a first reading
 * inserted.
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
        Public.PUBLIC.STORE_GRAPH_CAPTURE_FAILURE);

    /** Columns a wall clock or a file's modification time writes, which two runs cannot share. */
    private static final Set<String> CLOCKED = Set.of("STAMP", "MTIME", "TIME_SPENT_MS");

    @ParameterizedTest
    @ValueSource(strings = {"scenarios/connection-producers", "defects/field-path-entry"})
    @DisplayName("a first reading that inserts stores the rows the staged path stores")
    void insertsWhatStagingStores(String path) {
        var catalog = CatalogInput.of(TestRunContext.of());
        FACTS.lendMixed("first-reading", catalog, lent -> {
            var dsl = lent.dsl();
            // Named apart from the lent directory, whose path the rows carry and which both share.
            String inserting = lent.graphName() + "-inserted";
            String staging = lent.graphName() + "-staged";
            FactDocuments.capture(dsl, inserting, path, lent.directory(), catalog, ClasspathCorpus.entries());
            var inserted = graphRows(dsl, inserting);
            // The lent store is this key's alone and held for the body, so the setting reaches no
            // other test's capture.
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
