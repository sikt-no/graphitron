package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for {@code @nodeId(typeId:, keyColumns:)}: a field handing out the id
 * another subgraph issues for an entity, encoded from columns of its own row.
 * {@code Inventory.storeFilmId} packs {@code store_id} and {@code film_id} under typeId
 * {@code 20017}; {@code Film.originalLanguageOwnerId} packs the nullable
 * {@code original_language_id} under {@code LangOwner}. Each id is the string the encoder's own
 * {@code encode} gives for that typeId and those values, which is what a node of that typeId and key
 * encodes to, and is read off the parent's own select.
 *
 * <p>Seed data ({@code init.sql}): inventory 1 to 3 hold films 1 to 3 at store 1; the films with and
 * without an original language are looked up rather than assumed.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class ForeignNodeIdExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger QUERY_COUNT = new AtomicInteger();

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    QUERY_COUNT.incrementAndGet();
                }
            }));
        graphql = Graphitron.newGraphQL().build();
    }

    @BeforeEach
    void resetCount() {
        QUERY_COUNT.set(0);
    }

    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).as("graphql errors: " + result.getErrors()).isEmpty();
        return result.getData();
    }

    @Test
    void eachRowOfAListCarriesTheOwnersIdForItsOwnKeyInOneQuery() {
        var keys = dsl.fetch("SELECT inventory_id, store_id, film_id FROM inventory WHERE inventory_id IN (1, 2, 3)"
            + " ORDER BY inventory_id");
        QUERY_COUNT.set(0);
        Map<String, Object> data = execute("{ inventoryById(inventory_id: [1, 2, 3]) { inventoryId storeFilmId } }");

        var rows = (List<Map<String, Object>>) data.get("inventoryById");
        assertThat(rows).hasSize(3);
        for (var key : keys) {
            var row = rows.stream().filter(r -> key.get(0, Integer.class).equals(r.get("inventoryId"))).findFirst().orElseThrow();
            assertThat(row.get("storeFilmId"))
                .isEqualTo(NodeIdEncoder.encode("20017", key.get(1, Integer.class), key.get(2, Integer.class)));
        }
        assertThat(QUERY_COUNT.get()).as("the ids are read off the inventory select, no query of their own").isEqualTo(1);
    }

    @Test
    void aNullKeyColumnIsNoId() {
        Integer withLanguage = ((Number) dsl.fetchValue(
            "SELECT MIN(film_id) FROM film WHERE original_language_id IS NOT NULL")).intValue();
        Integer withoutLanguage = ((Number) dsl.fetchValue(
            "SELECT MIN(film_id) FROM film WHERE original_language_id IS NULL")).intValue();
        Integer original = ((Number) dsl.fetchValue(
            "SELECT original_language_id FROM film WHERE film_id = " + withLanguage)).intValue();
        Map<String, Object> data = execute("{ filmById(film_id: [\"%d\", \"%d\"]) { filmId originalLanguageOwnerId } }"
            .formatted(withLanguage, withoutLanguage));

        var films = (List<Map<String, Object>>) data.get("filmById");
        var byFilm = films.stream().collect(java.util.stream.Collectors.toMap(f -> f.get("filmId"), f -> f));
        assertThat(byFilm.get(withLanguage).get("originalLanguageOwnerId")).isEqualTo(NodeIdEncoder.encode("LangOwner", original));
        assertThat(byFilm.get(withoutLanguage)).containsEntry("originalLanguageOwnerId", null);
    }
}
