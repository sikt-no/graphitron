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
 * {@link ChildLoadQuery#lifts}: the re-read of what a write wrote or a service handed back, as its lift
 * of origin {@code TARGET} states it. A write's, read off {@code scenarios/insert-write}, reads its keys
 * off the written table and binds them there, nothing walked on, in no frame of its own; one record
 * re-reads as one row, a list as a slot per row written. A service's, read off
 * {@code scenarios/service-lift}, re-reads the records of the table its target binds, one or a list, at
 * a root or under an object, keyed by the table's primary key in key order; a service whose records go
 * down to a payload's data field, or which returns a scalar, re-reads nothing.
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
                l -> l.parentTable().tableName(), l -> pathOf(l).anchor().tableName(), l -> pathOf(l).hops().size(),
                l -> l.frame().isPresent(), ChildLoadQuery.Load::manyKeys, ChildLoadQuery.Load::answersRowPerKey)
            .containsExactly(
                tuple("Mutation.addFilm", "Film", ChildLoadQuery.Shape.SINGLE, "film", "film", 0, false, false, true),
                tuple("Mutation.addFilms", "Film", ChildLoadQuery.Shape.LIST, "film", "film", 0, false, true, true));
        assertThat(lifts.getFirst().key()).extracting(ColumnRef::sqlName).containsExactly("film_id");
    }

    @Test
    void aServicesReReadKeysTheBoundTablesRecordsByItsPrimaryKey() {
        var coordinates = List.of("Query.filmsByIds", "Query.filmById", "Query.filmActorsByIds",
            "Film.languageByService", "Query.filmsAsPayload", "Query.filmCount");
        var lifts = FACTS.read("scenarios/service-lift", graph -> ChildLoadQuery.lifts(graph.handle(), coordinates))
            .stream().collect(java.util.stream.Collectors.toMap(ChildLoadQuery.Load::coordinate, l -> l));
        // Which producers re-read is scenarios/service-lift's claim on graphitron_occurrence_lift, origin TARGET.
        assertThat(lifts).as("records for a payload's data field or a scalar are no re-read")
            .containsOnlyKeys("Query.filmsByIds", "Query.filmById", "Query.filmActorsByIds", "Film.languageByService");
        assertThat(lifts.values())
            .extracting(ChildLoadQuery.Load::coordinate, l -> l.page().returnType(), ChildLoadQuery.Load::list,
                l -> l.parentTable().tableName())
            .containsExactlyInAnyOrder(
                tuple("Query.filmsByIds", "Film", true, "film"),
                tuple("Query.filmById", "Film", false, "film"),
                tuple("Query.filmActorsByIds", "FilmActor", true, "film_actor"),
                tuple("Film.languageByService", "Language", false, "language"));
        assertThat(lifts.get("Query.filmsByIds").key()).extracting(ColumnRef::sqlName).containsExactly("film_id");
        assertThat(lifts.get("Query.filmActorsByIds").key()).as("a composite key, in key order")
            .extracting(ColumnRef::sqlName).containsExactly("actor_id", "film_id");
    }

    /** The path a load over one table reaches its rows along. */
    private static ChildLoadQuery.Path pathOf(ChildLoadQuery.Load load) {
        return ((ChildLoadQuery.OneTable) load.reads()).path();
    }
}
