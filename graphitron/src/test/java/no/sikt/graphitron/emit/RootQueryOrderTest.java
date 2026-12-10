package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The order {@link RootQuery} reads a root list in where the client picks none: the list's default
 * choice, its written keys then the row key completing it, read from the {@code scenarios/ordering-choice-set}
 * fact document. An {@code @orderBy} argument's default value is that default, read in its direction, so
 * a descending default turns every key, the completion's too, as a descending request does.
 */
@UnitTier
class RootQueryOrderTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static Map<String, RootQuery.Result> roots() {
        return FACTS.read("scenarios/ordering-choice-set", graph -> RootQuery.read(graph.handle()));
    }

    private static List<String> order(Map<String, RootQuery.Result> roots, String coordinate) {
        return ((RootQuery.Emitted) roots.get(coordinate)).order().stream()
            .map(key -> key.column().sqlName() + " " + key.direction())
            .toList();
    }

    @Test
    void aListWritingNothingIsReadInItsTablesKey() {
        assertThat(order(roots(), "Query.films")).containsExactly("film_id ASC");
        assertThat(order(roots(), "Query.filmsPicked")).containsExactly("film_id ASC");
    }

    @Test
    void aWrittenDefaultOrderIsReadInItsWrittenDirections() {
        assertThat(order(roots(), "Query.filmsChosen")).containsExactly("rental_rate DESC", "title ASC", "film_id ASC");
    }

    @Test
    void anArgumentsDefaultValueIsReadInItsDirection() {
        var roots = roots();
        assertThat(order(roots, "Query.filmsTitleUp")).containsExactly("title ASC", "film_id ASC");
        assertThat(order(roots, "Query.filmsTitleDown")).containsExactly("title DESC", "film_id DESC");
        assertThat(order(roots, "Query.filmsDown")).containsExactly("title DESC", "film_id DESC");
        assertThat(order(roots, "Query.filmsDownUp")).containsExactly("title ASC", "film_id ASC");
    }
}
