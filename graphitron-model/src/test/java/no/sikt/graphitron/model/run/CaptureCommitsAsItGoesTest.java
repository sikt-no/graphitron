package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.boot.ReadBudget;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A capture commits as it goes, and {@code store_graph_progress} says how far it got. This is a
 * reading that does not run to its end.
 *
 * <p>The failure is made the way a late failure happens: a relation the graphitron gatherer writes
 * is gone, so the reading stops after every gatherer before it has committed. On a store of the
 * test's own, the schema being changed. The graph's capture failure then records where it failed and
 * why, and a read of the graph answers that rather than reading what the gatherers before it left.
 */
class CaptureCommitsAsItGoesTest {

    @TempDir
    Path tmp;

    private static final String SDL = "type Query { film: Film }\ntype Film { title: String }\n";

    @Test
    @DisplayName("a reading that stops partway leaves what it finished, and says where it stopped")
    void aReadingThatStopsSaysWhereItStopped() throws IOException {
        try (var store = FactStores.inMemory()) {
            var graph = graph();
            var corpus = corpus();
            read(store.dsl(), graph, corpus);

            // As a clock set back before the next reading leaves it.
            var p = STORE_GRAPH_PROGRESS;
            store.dsl().update(p).set(p.LAST_COMPLETED, LocalDateTime.now().plusHours(1)).execute();

            Files.writeString(file(), SDL + "type Actor { name: String }\n");
            store.dsl().execute("DROP TABLE graphitron_type_backing CASCADE");
            assertThatThrownBy(() -> read(store.dsl(), graph, corpus))
                .as("the graphitron gatherer writes the dropped relation, so the reading stops there");

            assertThat(store.dsl().select(GRAPHQL_TYPE.TYPE_NAME).from(GRAPHQL_TYPE)
                    .fetch(GRAPHQL_TYPE.TYPE_NAME))
                .as("the document gatherers ran before it and committed what they read")
                .contains("Actor");
            var rows = finished(store.dsl());
            assertThat(rows).as("finished this reading, or not")
                .containsEntry("graphql-ast", true)
                .containsEntry("graphitron", false)
                .containsEntry("capture", false);
            assertThat(rows.get("graphql-assembly"))
                .as("not reached, so still the previous reading's finished row")
                .isTrue();

            var t = STORE_GRAPH_PROGRESS;
            var started = store.dsl().select(t.LAST_STARTED).from(t)
                .where(t.GRAPH_NAME.eq(graph.name())).and(t.GATHERER_NAME.eq(Progress.CAPTURE))
                .fetchSingle(t.LAST_STARTED);
            var f = STORE_GRAPH_CAPTURE_FAILURE;
            var failure = store.dsl().selectFrom(f).where(f.GRAPH_NAME.eq(graph.name())).fetchOne();
            assertThat(failure)
                .as("the capture says it failed, not only that it never completed")
                .isNotNull();
            assertThat(failure.getFailedAt()).isAfterOrEqualTo(started);
            assertThat(failure.getFailedGatherer()).isEqualTo("graphitron");
            assertThat(failure.getFailure()).containsIgnoringCase("graphitron_type_backing");

            try (var reader = store.reader(new ReadBudget.Unbounded())) {
                var answer = reader.read(graph.name(), dsl -> {
                    throw new AssertionError("a graph whose capture failed was read");
                });
                assertThat(answer).isInstanceOfSatisfying(StoreAnswer.Unfinished.class, unfinished -> {
                    assertThat(unfinished.failed()).isTrue();
                    assertThat(unfinished.stoppedAt()).isEqualTo("graphitron");
                    assertThat(unfinished.lastFailed()).isEqualTo(failure.getFailedAt());
                    assertThat(unfinished.failure()).isEqualTo(failure.getFailure());
                });
            }
        }
    }

    @Test
    @DisplayName("a reading that stops between two gatherers names the capture and not the gatherer that finished")
    void aReadingThatStopsBetweenGatherersNamesTheCapture() throws IOException {
        try (var store = FactStores.inMemory()) {
            var graph = graph();
            // The document's stamp is written once the graphitron gatherer has finished, by none.
            store.dsl().execute("ALTER TABLE store_graph_source ADD CONSTRAINT unstamped"
                + " CHECK (stamp IS NULL OR source_name NOT LIKE '%schema.graphqls')");
            assertThatThrownBy(() -> read(store.dsl(), graph, corpus()))
                .hasMessageContaining("UNSTAMPED");

            assertThat(finished(store.dsl()))
                .containsEntry("graphitron", true)
                .containsEntry("capture", false);
            var f = STORE_GRAPH_CAPTURE_FAILURE;
            assertThat(store.dsl().select(f.FAILED_GATHERER).from(f).fetch(f.FAILED_GATHERER))
                .containsExactly(Progress.CAPTURE);
        }
    }

    private static void read(DSLContext dsl, GraphIdentity graph, SubjectConfig corpus) {
        ModelCapture.capture(dsl, graph, corpus, List.of(), null,
            LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
    }

    /** Each gatherer's row, as whether its last start was completed. */
    private static Map<String, Boolean> finished(DSLContext dsl) {
        var t = STORE_GRAPH_PROGRESS;
        return dsl.selectFrom(t).fetch().stream().collect(Collectors.toMap(
            r -> r.getGathererName(), r -> r.getFinished()));
    }

    private GraphIdentity graph() {
        return CapturedStore.graph(tmp);
    }

    private SubjectConfig corpus() throws IOException {
        Files.writeString(file(), SDL);
        return CapturedStore.corpusOf(List.of(file()), tmp);
    }

    private Path file() {
        return tmp.resolve("schema.graphqls");
    }
}
