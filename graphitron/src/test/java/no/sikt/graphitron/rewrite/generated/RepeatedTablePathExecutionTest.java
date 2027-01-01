package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact scenarios {@code repeated-table-path.graphqls} and {@code diverged-key-later-step.graphqls}
 * generated and run against the shared database: every step of a path joins from the row the path has
 * reached, in the direction it walks the key, read from its first table on and from its last table
 * back. But for the filter's, the joins are the walk-era renderers', whose pieces are tested where
 * they run, so these requests carry the edge cases.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class RepeatedTablePathExecutionTest {

    private static Map<String, Object> execute(String query) {
        return data(no.sikt.graphitron.generated.facts.repeated_table_path.Graphitron.newGraphQL().build()
            .execute(no.sikt.graphitron.generated.facts.repeated_table_path.Graphitron
                .newExecutionInput(TestDatabase.dsl()).query(query).build()));
    }

    private static Map<String, Object> executeDiverged(String query) {
        return data(no.sikt.graphitron.generated.facts.diverged_key_later_step.Graphitron.newGraphQL().build()
            .execute(no.sikt.graphitron.generated.facts.diverged_key_later_step.Graphitron
                .newExecutionInput(TestDatabase.dsl()).query(query).build()));
    }

    private static Map<String, Object> data(ExecutionResult result) {
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** The one row of the root list {@code rows} whose {@code idField} is {@code id}. */
    private static Map<String, Object> row(Map<String, Object> data, String rows, String idField, int id) {
        return ((List<Map<String, Object>>) data.get(rows)).stream()
            .filter(r -> r.get(idField).equals(id)).findFirst().orElseThrow();
    }

    /** The {@code idField} of each of {@code rows}, null for a null row, as a list its keys narrow holds where one reaches nothing. */
    private static List<Object> ids(Object rows, String idField) {
        return ((List<Map<String, Object>>) rows).stream().map(r -> r == null ? null : r.get(idField)).toList();
    }

    @Test
    void aPathBackToItsOwnTable_readsTheRowsReached() {
        var data = execute("{ actors { actorId coStars { actorId } } }");
        // Once per film shared: three films of actor 1's own, one with actor 2, one with actor 3.
        assertThat(ids(row(data, "actors", "actorId", 1).get("coStars"), "actorId"))
            .containsExactlyInAnyOrder(1, 1, 1, 2, 3);
    }

    @Test
    void aPathReadFromItsLastTableBack_readsTheRowsReached() {
        var data = execute("{ actors { actorId coStarFilms(film_id: [1, 2, 3, 4, 5]) { filmId } } }");
        assertThat(ids(row(data, "actors", "actorId", 2).get("coStarFilms"), "filmId"))
            .containsExactly(1, 2, 3, 4, null);
    }

    @Test
    void aPathReadFromItsLastTableBack_splitOff_readsEachKeysRowOnce() {
        // Actor 2's co-stars reach films 1 to 4, several of them by more than one co-star: each key
        // answers its film once, as the inline read does.
        var data = execute("{ actors { actorId coStarFilmsSplit(film_id: [1, 2, 3, 4, 5]) { filmId } } }");
        assertThat(ids(row(data, "actors", "actorId", 2).get("coStarFilmsSplit"), "filmId"))
            .containsExactly(1, 2, 3, 4, null);
    }

    @Test
    void aSingleLookedUpDownAFanningPath_answersItsKeysRowOnce() {
        // Actor 2's co-stars reach film 1 by more than one of them: the key identifies the film and
        // the path only filters it, so the film is answered rather than the field failing on a
        // second row. Film 5 is reached by none.
        var data = execute("{ actors { actorId one: coStarFilm(film_id: 1) { filmId } "
            + "none: coStarFilm(film_id: 5) { filmId } } }");
        var actor = row(data, "actors", "actorId", 2);
        assertThat(actor.get("one")).isEqualTo(Map.of("filmId", 1));
        assertThat(actor.get("none")).isNull();
    }

    @Test
    void aSingleValue_readsTheParent() {
        var data = execute("{ filmCategories { filmId parentCategoryName } }");
        // Film 1 is in Comedy, whose parent is Genre; film 2 is in Genre, which has none.
        assertThat(row(data, "filmCategories", "filmId", 1)).containsEntry("parentCategoryName", "Genre");
        assertThat(row(data, "filmCategories", "filmId", 2)).containsEntry("parentCategoryName", null);
    }

    @Test
    void theSameRowAgain_isAnObjectOnEveryRow_itsValueReadFromThePathItWalks() {
        // A @table child is null exactly where its read finds no row, and the film category's own
        // row is always found: film 2, in Genre, which has no parent, is an object whose value is null.
        var data = execute("{ filmCategories { filmId parentage { parentCategoryName } } }");
        assertThat(row(data, "filmCategories", "filmId", 1).get("parentage"))
            .isEqualTo(java.util.Map.of("parentCategoryName", "Genre"));
        assertThat(row(data, "filmCategories", "filmId", 2).get("parentage"))
            .isEqualTo(java.util.Collections.singletonMap("parentCategoryName", null));
    }

    /** The condition is rendered from the store, whose joins were on the column pairs already. */
    @Test
    void aFilterOnTheParent_keepsTheRowsWithThatParent() {
        var data = execute("{ filmCategories(parentName: \"Genre\") { filmId } }");
        assertThat(ids(data.get("filmCategories"), "filmId")).contains(1, 3, 4).doesNotContain(2, 5);
    }

    @Test
    void aListAfterAnotherStep_readsTheChildren() {
        var data = execute("{ filmCategories { filmId childCategories { categoryId } } }");
        assertThat(ids(row(data, "filmCategories", "filmId", 2).get("childCategories"), "categoryId"))
            .containsExactlyInAnyOrder(2, 3, 4);
        assertThat(ids(row(data, "filmCategories", "filmId", 1).get("childCategories"), "categoryId")).isEmpty();
    }

    @Test
    void aListEndingOnACondition_readsTheParents() {
        var data = execute("{ filmCategories { filmId parentCategories { categoryId } } }");
        assertThat(ids(row(data, "filmCategories", "filmId", 1).get("parentCategories"), "categoryId"))
            .containsExactly(1);
        assertThat(ids(row(data, "filmCategories", "filmId", 2).get("parentCategories"), "categoryId")).isEmpty();
    }

    @Test
    void aConditionOnTheFirstStep_readsTheChildrenItKeeps() {
        var data = execute("{ categories { categoryId childrenButComedies { categoryId } } }");
        assertThat(ids(row(data, "categories", "categoryId", 1).get("childrenButComedies"), "categoryId"))
            .containsExactlyInAnyOrder(2, 3);
        assertThat(ids(row(data, "categories", "categoryId", 2).get("childrenButComedies"), "categoryId"))
            .containsExactly(5);
    }

    @Test
    void aConditionOnTheFirstStepOffAHandedRecord_readsTheChildrenItKeeps() {
        var data = execute("{ categoryKeys(ids: [1, 2]) { categoryId childrenButComedies { categoryId } } }");
        assertThat(ids(row(data, "categoryKeys", "categoryId", 1).get("childrenButComedies"), "categoryId"))
            .containsExactlyInAnyOrder(2, 3);
        assertThat(ids(row(data, "categoryKeys", "categoryId", 2).get("childrenButComedies"), "categoryId"))
            .containsExactly(5);
    }

    @Test
    void oneStepEitherWay_selectedAndHanded_readsParentAndChildren() {
        var data = execute("""
            { categories { categoryId parent { categoryId } children { categoryId } }
              categoryKeys(ids: [2]) { categoryId parent { categoryId } children { categoryId } } }""");
        for (var root : List.of("categories", "categoryKeys")) {
            var action = row(data, root, "categoryId", 2);
            assertThat(action.get("parent")).as(root).isEqualTo(Map.of("categoryId", 1));
            assertThat(ids(action.get("children"), "categoryId")).as(root).containsExactly(5);
        }
    }

    @Test
    void aLaterStepOverColumnsOfDifferentJavaTypes_joinsInBothOrders() {
        var data = executeDiverged(
            "{ campuses { campusId children { childId } childrenById(child_id: [1, 2]) { childId } } }");
        var trondheim = row(data, "campuses", "campusId", 2);
        assertThat(ids(trondheim.get("children"), "childId")).containsExactlyInAnyOrder(2, 3);
        assertThat(ids(trondheim.get("childrenById"), "childId")).containsExactly(null, 2);
    }
}
