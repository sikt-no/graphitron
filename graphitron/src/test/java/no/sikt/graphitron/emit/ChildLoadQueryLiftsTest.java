package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link ChildLoadQuery#lifts}: the re-read of what a write wrote, as its lift of origin {@code TARGET}
 * states it, read off {@code scenarios/insert-write}. The keys are read off the written table and bound
 * there, nothing walked on, in no frame of its own; one record re-reads as one row, a list as a slot per
 * row written.
 */
@PipelineTier
class ChildLoadQueryLiftsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aWritesReReadKeysOffTheWrittenTableAndRunsInNoFrame() {
        List<ChildLoadQuery.Load> lifts = FACTS.read("scenarios/insert-write",
            graph -> ChildLoadQuery.lifts(graph.handle(), List.of("Mutation.addFilm", "Mutation.addFilms")));
        assertThat(lifts)
            .extracting(ChildLoadQuery.Load::coordinate, l -> l.page().returnType(), ChildLoadQuery.Load::shape,
                l -> l.parentTable().tableName(), l -> l.anchor().tableName(), l -> l.hops().size(),
                l -> l.frame().isPresent(), ChildLoadQuery.Load::manyKeys, ChildLoadQuery.Load::answersRowPerKey)
            .containsExactly(
                tuple("Mutation.addFilm", "Film", ChildLoadQuery.Shape.SINGLE, "film", "film", 0, false, false, true),
                tuple("Mutation.addFilms", "Film", ChildLoadQuery.Shape.LIST, "film", "film", 0, false, true, true));
        assertThat(lifts.getFirst().key()).extracting(ColumnRef::sqlName).containsExactly("film_id");
    }
}
