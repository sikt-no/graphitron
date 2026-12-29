package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A child field returning a {@code @table} type bound to its parent's own table, over a
 * {@code @reference} naming the table's own primary key, against a real PostgreSQL database: the
 * hop joins each row to itself, so every parent gets its own values. Fixtures:
 * {@code Film.sameRow: FilmSameRow} (both on {@code film}), whose type holds a foreign-key child
 * and a cycle back to {@code Film}; {@code Film.sameRowSplit}, the same child fetched in a batch;
 * {@code Film.sameRowNested: FilmSameRowNest}, a plain nested object holding the same child;
 * {@code PivotNestingHost.labelsRow: HostLabelsRow} (both on {@code pivot_nesting_host}) for the
 * null rule, where host 1 carries {@code nn} and {@code nb}, host 2 neither and host 3 only
 * {@code nb}: the parent's own row is always found, so the child is an object on every host.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class SameRowTableChildExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger STATEMENT_COUNT = new AtomicInteger();

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    STATEMENT_COUNT.incrementAndGet();
                }
            }));
        graphql = Graphitron.newGraphQL().build();
    }


    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** The last of sakila's seeded film ids, 1 to 5; other execution tests write films of their own above it. */
    private static final int LAST_SEEDED_FILM = 5;

    /**
     * The seeded films keyed by {@code filmId}, each carrying {@code selection}. A film another test
     * writes can change or go between this query's statements, so only the seeded ones are judged.
     */
    private Map<Integer, Map<String, Object>> films(String selection) {
        var byId = new HashMap<Integer, Map<String, Object>>();
        for (var film : (List<Map<String, Object>>) execute("{ films { filmId " + selection + " } }").get("films")) {
            int filmId = (Integer) film.get("filmId");
            if (filmId <= LAST_SEEDED_FILM) {
                byId.put(filmId, film);
            }
        }
        return byId;
    }

    private Map<Integer, Map<String, Object>> hosts(String selection) {
        var byId = new HashMap<Integer, Map<String, Object>>();
        for (var host : (List<Map<String, Object>>) execute("{ pivotHosts { hostId " + selection + " } }").get("pivotHosts")) {
            byId.put((Integer) host.get("hostId"), host);
        }
        return byId;
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        return (Map<String, Object>) parent.get(key);
    }

    @Test
    void everyFilm_getsItsOwnRow() {
        var films = films("title sameRow { filmId title }");
        assertThat(films).hasSizeGreaterThan(1);
        films.forEach((id, film) -> {
            assertThat(child(film, "sameRow")).containsEntry("filmId", id);
            assertThat(child(film, "sameRow")).containsEntry("title", film.get("title"));
        });
        assertThat(films.values()).extracting(f -> child(f, "sameRow").get("title")).doesNotHaveDuplicates();
    }

    @Test
    void splitQuery_everyFilm_getsItsOwnRow_inASecondStatement() {
        STATEMENT_COUNT.set(0);
        var films = films("title sameRowSplit { filmId title }");
        assertThat(STATEMENT_COUNT.get()).as("the films and one batched statement for their rows").isEqualTo(2);
        assertThat(films).hasSizeGreaterThan(1);
        films.forEach((id, film) -> {
            assertThat(child(film, "sameRowSplit")).containsEntry("filmId", id);
            assertThat(child(film, "sameRowSplit")).containsEntry("title", film.get("title"));
        });
    }

    /**
     * {@code languageName} is selected on the host and on the child: both project it under the
     * same result-key alias, each in its own record scope, and each reads its own film's row.
     */
    @Test
    void foreignKeyChild_correlatesOnTheParentRow_atBothLevels() {
        var films = films("languageId languageName sameRow { languageName language { languageId name } }");
        films.values().forEach(film -> {
            var sameRow = child(film, "sameRow");
            assertThat(sameRow).containsEntry("languageName", film.get("languageName"));
            assertThat(child(sameRow, "language")).containsEntry("languageId", film.get("languageId"));
        });
    }

    /** Inside a plain nested object the child still correlates on the film the object nests on. */
    @Test
    void underANestedObject_everyFilm_getsItsOwnRow() {
        var films = films("title languageId sameRowNested { row { filmId title language { languageId } } }");
        assertThat(films).hasSizeGreaterThan(1);
        films.forEach((id, film) -> {
            var row = child(child(film, "sameRowNested"), "row");
            assertThat(row).containsEntry("filmId", id).containsEntry("title", film.get("title"));
            assertThat(child(row, "language")).containsEntry("languageId", film.get("languageId"));
        });
    }

    @Test
    void resultKeys_sharedBetweenHostAndChild_stayApart() {
        // The host's x is a scalar subselect and the child's x an object read; both project under
        // the result key, each in its own record scope, and each projection sees only the fields
        // selected at its own level.
        var films = films("x: languageName sameRow { x: language { name } y: title }");
        films.values().forEach(film -> {
            assertThat(film.get("x")).isInstanceOf(String.class);
            assertThat(child(film, "sameRow").get("x")).isInstanceOf(Map.class);
            assertThat(((String) child(child(film, "sameRow"), "x").get("name")).trim())
                .isEqualTo(((String) film.get("x")).trim());
        });
    }

    @Test
    void sameTableCycle_twoLevelsDeep_returnsTheRightRows() {
        var films = films("sameRow { film { filmId sameRow { filmId title } } }");
        films.forEach((id, film) -> {
            var inner = child(child(film, "sameRow"), "film");
            assertThat(inner).containsEntry("filmId", id);
            assertThat(child(inner, "sameRow")).containsEntry("filmId", id);
        });
    }

    @Test
    void nullableField_withEveryColumnNull_isAnObjectOfNulls() {
        // The child reads its parent's own row, which is always found, so a row whose columns are
        // all null is an object whose fields are null.
        var hosts = hosts("labelsRow { nn nb }");
        assertThat(child(hosts.get(2), "labelsRow")).isNotNull().containsEntry("nn", null).containsEntry("nb", null);
        assertThat(child(hosts.get(1), "labelsRow")).containsEntry("nn", "nn-vert").containsEntry("nb", "nb-vert");
    }

    @Test
    void nullRule_doesNotDependOnTheSelection() {
        var hosts = hosts("labelsRow { nn }");
        assertThat(child(hosts.get(3), "labelsRow")).isNotNull().containsEntry("nn", null);
        assertThat(child(hosts.get(2), "labelsRow")).isNotNull().containsEntry("nn", null);
    }

    /**
     * The sis {@code Karakter.navnAlleSprak} shape: a same-table child whose type holds a list
     * besides its columns. Host 2's columns are null and its language is unset, so the list is
     * empty; the child's row is still found, so it is an object, where Graphitron 9 answered null.
     * Host 3 carries nb.
     */
    @Test
    void sameTableChildHoldingAList_withColumnsNullAndTheListEmpty_isAnObject() {
        var hosts = hosts("labelsWithFilms { nn nb languageFilms { title } }");
        assertThat(child(hosts.get(2), "labelsWithFilms")).isNotNull()
            .containsEntry("nn", null).containsEntry("nb", null).containsEntry("languageFilms", List.of());
        assertThat(child(hosts.get(3), "labelsWithFilms")).containsEntry("nb", "nb-only");
        assertThat(child(hosts("labelsWithFilms { nn }").get(2), "labelsWithFilms")).isNotNull().containsEntry("nn", null);
    }
}
