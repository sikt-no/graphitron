package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How {@link OrderDispatchQuery} reads a list's order dispatch: the default it is read in where the
 * client picks none, in the direction the store states for it, and the choices its {@code @orderBy}
 * argument offers, by the sort enum's value, each on the table its keys are stated on. Read from the
 * {@code scenarios/ordering-choice-set} fact document, and from {@code scenarios/discriminated-root-order}
 * for a root whose participants a discriminator tells apart. What each choice sorts by is its order
 * method's ({@link OrderMethodQuery}), not the dispatch's.
 */
@UnitTier
class OrderDispatchQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static Map<String, OrderDispatchQuery.Dispatch> dispatches() {
        return FACTS.read("scenarios/ordering-choice-set", graph -> OrderDispatchQuery.read(graph.handle()));
    }

    private static String defaultOf(Map<String, OrderDispatchQuery.Dispatch> dispatches, String coordinate) {
        var dispatch = dispatches.get(coordinate);
        return dispatch.defaultOrder().choice() + (dispatch.defaultDescending() ? " DESC" : " ASC");
    }

    @Test
    void aListWritingNothingIsReadInItsTablesKey() {
        var dispatches = dispatches();
        assertThat(defaultOf(dispatches, "Query.films")).isEqualTo("#tableKey ASC");
        assertThat(dispatches.get("Query.films").choice()).isNull();
        assertThat(defaultOf(dispatches, "Query.filmsPicked")).isEqualTo("#tableKey ASC");
    }

    @Test
    void aWrittenDefaultOrderIsReadAscendingInItsWrittenDirections() {
        assertThat(defaultOf(dispatches(), "Query.filmsChosen")).isEqualTo("Query.filmsChosen ASC");
    }

    @Test
    void anArgumentsDefaultValueIsReadInItsDirection() {
        var dispatches = dispatches();
        assertThat(defaultOf(dispatches, "Query.filmsTitleUp")).isEqualTo("FilmSort.TITLE ASC");
        assertThat(defaultOf(dispatches, "Query.filmsTitleDown")).isEqualTo("FilmSort.TITLE DESC");
        assertThat(defaultOf(dispatches, "Query.filmsDown")).isEqualTo("FilmSort.BY_TITLE_INDEX DESC");
        assertThat(defaultOf(dispatches, "Query.filmsDownUp")).isEqualTo("FilmSort.BY_TITLE_INDEX ASC");
    }

    @Test
    void eachValueOfTheSortEnumPicksItsChoiceInTheEnumsOrder() {
        var choice = dispatches().get("Query.filmsPicked").choice();
        assertThat(choice.sortField()).isNotBlank();
        assertThat(choice.directionField()).isNotBlank();
        assertThat(choice.orders()).extracting(OrderDispatchQuery.Order::value, OrderDispatchQuery.Order::choice)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("TITLE", "FilmSort.TITLE"),
                org.assertj.core.groups.Tuple.tuple("BY_TITLE_INDEX", "FilmSort.BY_TITLE_INDEX"),
                org.assertj.core.groups.Tuple.tuple("ORIGINAL_LANGUAGE", "FilmSort.ORIGINAL_LANGUAGE"));
        assertThat(choice.orders()).allSatisfy(order -> assertThat(order.table().tableName()).isEqualTo("film"));
    }

    @Test
    void aDiscriminatedRootIsReadOnTheTableItsParticipantsShare() {
        var dispatches = FACTS.read("scenarios/discriminated-root-order",
            graph -> OrderDispatchQuery.read(graph.handle()));
        var picked = dispatches.get("Query.subjectsPicked");
        assertThat(picked.orders()).allSatisfy(order -> assertThat(order.table().tableName()).isEqualTo("jti_subject"));
        assertThat(dispatches.get("Query.subjectsByName").defaultOrder().table().tableName()).isEqualTo("jti_subject");
    }
}
