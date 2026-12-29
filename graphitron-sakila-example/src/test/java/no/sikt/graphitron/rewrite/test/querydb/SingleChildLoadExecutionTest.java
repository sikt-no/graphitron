package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @splitQuery} single child off a row graphitron selected, which the store loads: one
 * statement for the batch, each parent answering the one row its key reaches, and a key reaching
 * several rows failing the field rather than answering the first of them. The same child read inline
 * answers alike: null where its read finds no row, the row where it finds one, and an error where it
 * finds two.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class SingleChildLoadExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger STATEMENT_COUNT = new AtomicInteger();
    /** How many inventory rows this class has written, so each takes a key of its own. */
    static final AtomicInteger INVENTORY_ROWS = new AtomicInteger();

    @BeforeAll
    static void startDatabase() {
        // Every row this class writes is rolled back when the context closes.
        dsl = SakilaDatabase.rolledBackDsl();
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    STATEMENT_COUNT.incrementAndGet();
                }
            }));
        graphql = Graphitron.newGraphQL().build();
    }

    @Test
    void addressSplitRequired_answersTheRowAddressSplitAnswers() {
        // Customer 1's address_id is NOT NULL, so both forms reach address 5; the store loads both,
        // nullable or not, and they answer alike.
        var result = execute("{ customerByPk(customerId: 1) { addressSplit { addressId address }"
            + " addressSplitRequired { addressId address } } }");
        assertThat(result.getErrors()).isEmpty();
        var customer = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("customerByPk");
        assertThat((Map<String, Object>) customer.get("addressSplitRequired"))
            .isNotNull()
            .isEqualTo(customer.get("addressSplit"));
    }

    @Test
    void soleInventory_eachFilmAnswersItsOneRow_inOneChildStatement() {
        int first = ownFilm();
        int second = ownFilm();
        int firstInventory = inventoryOf(first);
        int secondInventory = inventoryOf(second);
        STATEMENT_COUNT.set(0);
        var result = execute("{ filmById(film_id: [\"" + first + "\", \"" + second + "\"]) { filmId soleInventory { inventoryId } } }");
        assertThat(result.getErrors()).isEmpty();
        assertThat(STATEMENT_COUNT.get()).as("the parent lookup and one child statement for both films").isEqualTo(2);
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        assertThat(films).extracting(f -> ((Map<String, Object>) f.get("soleInventory")).get("inventoryId"))
            .containsExactlyInAnyOrder(firstInventory, secondInventory);
        for (var film : films) {
            int expected = Integer.parseInt(String.valueOf(film.get("filmId"))) == first ? firstInventory : secondInventory;
            assertThat(((Map<String, Object>) film.get("soleInventory")).get("inventoryId")).isEqualTo(expected);
        }
    }

    @Test
    void soleInventory_twoRowsForOneFilm_failsTheFieldRatherThanAnsweringTheFirst() {
        // A non-null single child down a path to many rows: the film's two inventory rows leave no one
        // row to answer, so the load fails at run time, and no inventory id reaches the answer.
        int film = ownFilm();
        int one = inventoryOf(film);
        int other = inventoryOf(film);
        var result = execute("{ filmById(film_id: [\"" + film + "\"]) { filmId soleInventory { inventoryId } } }");
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getPath()).contains("soleInventory"));
        assertThat(String.valueOf(result.<Object>getData()))
            .doesNotContain("inventoryId=" + one)
            .doesNotContain("inventoryId=" + other);
    }

    @Test
    void soleInventoryInline_noRowOneRowAndTwoRows() {
        // Read inside the film's own statement: a film with no inventory row answers null, one with a
        // single row answers it, and one with two fails the field, never answering the first of them,
        // while the other films in the same request still answer.
        int none = ownFilm();
        int single = ownFilm();
        int singleInventory = inventoryOf(single);
        int twice = ownFilm();
        int one = inventoryOf(twice);
        int other = inventoryOf(twice);
        var result = execute("{ filmById(film_id: [\"" + none + "\", \"" + single + "\", \"" + twice
            + "\"]) { filmId soleInventoryInline { inventoryId } } }");
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getPath()).contains("soleInventoryInline"));
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("filmById");
        var byId = new java.util.HashMap<Integer, Map<String, Object>>();
        films.forEach(film -> byId.put(Integer.parseInt(String.valueOf(film.get("filmId"))), film));
        assertThat(byId.get(none)).containsEntry("soleInventoryInline", null);
        assertThat((Map<String, Object>) byId.get(single).get("soleInventoryInline"))
            .containsEntry("inventoryId", singleInventory);
        assertThat(byId.get(twice)).containsEntry("soleInventoryInline", null);
        assertThat(String.valueOf(result.<Object>getData()))
            .doesNotContain("inventoryId=" + one)
            .doesNotContain("inventoryId=" + other);
    }

    private static int ownFilm() {
        int id = dsl.insertInto(DSL.table("film"), DSL.field("title", String.class), DSL.field("language_id", Integer.class))
            .values("SOLE-INVENTORY-" + UUID.randomUUID(), 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne(0, Integer.class);
        return id;
    }

    /**
     * A new inventory row for {@code filmId}. init.sql seeds inventory under explicit ids and leaves the
     * sequence behind them, so the row takes a key this class chose, far past the seeded ids and those
     * other classes choose.
     */
    private static int inventoryOf(int filmId) {
        int id = 700_000 + INVENTORY_ROWS.incrementAndGet();
        dsl.insertInto(DSL.table("inventory"), DSL.field("inventory_id", Integer.class), DSL.field("film_id", Integer.class),
                DSL.field("store_id", Integer.class))
            .values(id, filmId, 1)
            .execute();
        return id;
    }

    private static ExecutionResult execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }
}
