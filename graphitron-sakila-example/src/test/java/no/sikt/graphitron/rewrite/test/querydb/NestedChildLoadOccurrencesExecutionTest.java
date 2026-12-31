package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.fetchers.StockSheetFetchers;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A child list the store loads at several occurrences, against a real PostgreSQL database:
 * {@code StockSheet} has no table of its own and is reached from {@code Store.stock} and
 * {@code Film.stock}, so {@code StockSheet.items} is read at {@code Store.stock.items} and at
 * {@code Film.stock.items}, each keyed by its own parent's key. The field's one fetcher chooses the
 * occurrence a fetch serves by its execution path, so each parent gets the inventory its own key
 * reaches, in one query selecting both. The seeded inventory is films 1, 2 and 3, one copy each, all in
 * store 1; a parent whose key reaches no inventory has stock holding no items, the nesting decided
 * off its parent's row, where the list's key is set.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class NestedChildLoadOccurrencesExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** The inventory ids a parent's stock holds, or null where it has no stock. */
    private static List<Integer> items(Map<String, Object> parent) {
        var stock = (Map<String, Object>) parent.get("stock");
        if (stock == null) {
            return null;
        }
        return ((List<Map<String, Object>>) stock.get("items")).stream()
            .map(item -> (Integer) item.get("inventoryId")).toList();
    }

    @Test
    void eachOccurrenceIsLoadedByItsOwnParentsKeyInOneQuery() {
        var data = execute("""
            {
              stores { edges { node { storeId stock { items { inventoryId } } } } }
              films { filmId stock { items { inventoryId } } }
            }
            """);
        var byStore = new HashMap<Integer, List<Integer>>();
        for (var edge : (List<Map<String, Object>>) ((Map<String, Object>) data.get("stores")).get("edges")) {
            var store = (Map<String, Object>) edge.get("node");
            byStore.put((Integer) store.get("storeId"), items(store));
        }
        assertThat(byStore).containsEntry(1, List.of(1, 2, 3)).containsEntry(2, List.of());
        var byFilm = new HashMap<Integer, List<Integer>>();
        for (var film : (List<Map<String, Object>>) data.get("films")) {
            int filmId = (Integer) film.get("filmId");
            if (filmId <= 5) {
                byFilm.put(filmId, items(film));
            }
        }
        assertThat(byFilm).containsEntry(1, List.of(1)).containsEntry(2, List.of(2)).containsEntry(3, List.of(3))
            .containsEntry(4, List.of()).containsEntry(5, List.of());
    }

    @Test
    void theFieldsFetcherDispatchesToAFramePerOccurrence() throws Exception {
        assertThat(StockSheetFetchers.class.getMethod("items", DataFetchingEnvironment.class).getReturnType())
            .isEqualTo(Object.class);
        StockSheetFetchers.class.getMethod("items$Store$stock", DataFetchingEnvironment.class);
        StockSheetFetchers.class.getMethod("items$Film$stock", DataFetchingEnvironment.class);
    }
}
