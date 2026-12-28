package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link DiscriminatedPageQuery}'s participants over the discriminated-interface fact document, as
 * every read over them selects them ({@link PageValues.Participants}), a re-read among them: the column
 * that tells the shared table's rows apart, each participant with its value, and a participant's field
 * on another table with the one step it is read through and the column read there.
 */
@PipelineTier
class DiscriminatedPageQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static RootQuery.Discriminated content() {
        return FACTS.read("scenarios/discriminated-interface", graph ->
            DiscriminatedPageQuery.read(graph.handle()).get("Query.content"));
    }

    @Test
    void eachParticipantIsToldApartByItsValueOfTheSharedColumn() {
        var told = content();
        assertThat(told.column().sqlName()).isEqualTo("content_type");
        assertThat(told.participants()).extracting(RootQuery.Participant::typeName, RootQuery.Participant::value)
            .containsExactly(tuple("FilmContent", "FILM"), tuple("ShortContent", "SHORT"));
        assertThat(told.details()).isEmpty();
    }

    @Test
    void aParticipantsFieldOnAnotherTableIsReadThroughItsOneStep() {
        var film = content().participants().getFirst();
        assertThat(film.crossColumns()).singleElement().satisfies(cross -> {
            assertThat(cross.fieldName()).isEqualTo("rating");
            assertThat(cross.target().tableName()).isEqualTo("film");
            assertThat(cross.pairs()).extracting(p -> p.from().javaName(), p -> p.to().javaName())
                .containsExactly(tuple("FILM_ID", "FILM_ID"));
            assertThat(cross.column().javaName()).isEqualTo("RATING");
        });
        assertThat(content().participants().getLast().crossColumns()).isEqualTo(List.of());
    }
}
