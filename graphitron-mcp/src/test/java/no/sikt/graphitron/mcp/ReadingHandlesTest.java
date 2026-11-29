package no.sikt.graphitron.mcp;

import no.sikt.graphitron.model.boot.ReadBudget;
import no.sikt.graphitron.model.test.FactStores;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * A tool served over a store another thread writes reads through a connection of its own. On the
 * writer's connection it would share a running round's transaction from another thread, waiting on
 * it or reading its rows before they commit; on its own it does neither.
 *
 * <p>The store is the case's own, because the case writes: the held transaction is the round.
 */
class ReadingHandlesTest {

    @Test
    void aToolReadsBesideAHeldRoundWithoutWaitingOnItOrSeeingItsRows() throws Exception {
        try (var store = FactStores.inMemory();
             var reader = store.reader(new ReadBudget.Unbounded())) {
            var handles = GraphitronMcpServer.Handles.reading(reader, "graph");
            var written = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var round = new Thread(() -> store.dsl().transaction(tx -> {
                tx.dsl().insertInto(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME, STORE_SOURCE.SOURCE_KIND)
                    .values("held-round", "DIRECTORY").execute();
                written.countDown();
                release.await();
            }), "held-round");
            round.start();
            try {
                assertThat(written.await(30, TimeUnit.SECONDS)).as("the round wrote and holds").isTrue();
                int during = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> held(handles));
                assertThat(during).as("the round's row, read before it commits").isZero();
            } finally {
                release.countDown();
                round.join(TimeUnit.SECONDS.toMillis(30));
            }
            assertThat(held(handles)).as("and once it has").isOne();
        }
    }

    private static int held(GraphitronMcpServer.Handles handles) {
        return handles.with(
            store -> store.dsl().fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME.eq("held-round")),
            expired -> -1);
    }
}
