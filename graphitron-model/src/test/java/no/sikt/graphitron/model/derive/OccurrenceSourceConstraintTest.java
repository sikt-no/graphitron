package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jooq.exception.IntegrityConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The source relations refuse a subtype row of the wrong kind by their own keys and checks.
 *
 * <p>A fact document states what the writer writes, and the writer never writes these rows, so a
 * document cannot show that the database would refuse them; that is all this pins. The rows are the
 * test's own, written over a graph in a lent store whose occurrence the writer gave a table source.
 */
class OccurrenceSourceConstraintTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String COORDINATE = "FilmActor.actorId";

    @Test
    @DisplayName("an object row under a table source and a table row of kind OBJECT are refused")
    void aSubtypeOfTheWrongKindIsRefused() {
        var jooq = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lend(jooq, classpath, lent -> {
            var dsl = lent.dsl();
            String graph = lent.document("scenarios/occurrence-source", "occurrences", jooq, classpath);
            var t = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
            var table = dsl.select(t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME).from(t)
                .where(t.GRAPH_NAME.eq(graph), t.COORDINATE.eq(COORDINATE)).fetchSingle();
            assertThat(table.value3()).as("the writer's table source the rows hang under").isEqualTo("film_actor");

            var b = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
            assertRefused("FOREIGN KEY constraint failed", () -> dsl.insertInto(b)
                .set(b.GRAPH_NAME, graph).set(b.COORDINATE, COORDINATE).set(b.KIND, "OBJECT")
                .set(b.CLASS_NAME, "java.lang.Object").execute());

            assertRefused("Check constraint", () -> dsl.insertInto(t)
                .set(t.GRAPH_NAME, graph).set(t.COORDINATE, COORDINATE)
                .set(t.TABLE_SOURCE_NAME, table.value1()).set(t.TABLE_SCHEMA, table.value2())
                .set(t.TABLE_NAME, "address").set(t.KIND, "OBJECT").set(t.BASIS, "SELECTED").execute());
            return null;
        });
    }

    private static void assertRefused(String constraint, ThrowingCallable insert) {
        assertThatThrownBy(insert)
            .isInstanceOf(IntegrityConstraintViolationException.class)
            .hasMessageContaining(constraint);
    }
}
