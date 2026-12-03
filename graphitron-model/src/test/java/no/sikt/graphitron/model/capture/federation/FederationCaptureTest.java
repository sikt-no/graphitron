package no.sikt.graphitron.model.capture.federation;

import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.ModelCapture;
import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.model.test.RelationWrites;
import org.jooq.DSLContext;
import org.jooq.Table;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_DEFINITION;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_IMPORT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_LINK;
import static no.sikt.graphitron.model.Tables.FEDERATION_WRITTEN_VERSION;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The federation gatherer's staging, at the library's grain: a jar the store holds the reading of
 * is not read again, a changed one is read whole and writes only what changed, and one with no stamp
 * is read every time. What the library answers is pinned by the federation-versions fact document; this pins what
 * the store does with the answer across readings.
 *
 * <p>Each case on a store of its own: the library is one source every graph shares, and its
 * reading date and rows are what a case asserts, so a store another case read it into first would
 * answer for that case instead.
 */
class FederationCaptureTest {

    private static final LocalDateTime FIRST = LocalDateTime.of(2026, 10, 16, 9, 0);
    private static final LocalDateTime SECOND = FIRST.plusMinutes(1);

    @Test
    @DisplayName("an unchanged jar keeps its rows, is not read again and writes no row")
    void anUnchangedJarIsReadOnce() {
        try (var store = FactStores.inMemory()) {
            var writes = new RelationWrites(LIBRARY);
            DSLContext dsl = writes.counting(store.dsl());
            ModelCapture.writeGraph(dsl, new GraphIdentity("g", Path.of(".")), FIRST);
            FederationCapture.gather(dsl, "g", "sha256:a", "v2.10", FIRST);
            int imports = dsl.fetchCount(FEDERATION_VERSION_IMPORT);
            assertThat(imports).as("the library answers something").isPositive();
            assertThat(writes.take().keySet())
                .as("the first reading merges rows into every relation of the library, which is what "
                    + "lets an empty count below mean something")
                .containsExactlyInAnyOrder("MERGE FEDERATION_VERSION", "MERGE FEDERATION_VERSION_DEFINITION",
                    "MERGE FEDERATION_VERSION_DIRECTIVE_ARGUMENT", "MERGE FEDERATION_VERSION_IMPORT");
            tamper(dsl);
            writes.take();

            FederationCapture.gather(dsl, "g", "sha256:a", "v2.10", SECOND);
            assertThat(writes.take()).as("an unchanged jar writes no row").isEmpty();
            assertThat(dsl.fetchCount(FEDERATION_VERSION_IMPORT)).isEqualTo(imports);
            assertThat(tampered(dsl)).as("since it is not read at all").isTrue();
        }
    }

    @Test
    @DisplayName("a changed jar, or one with no stamp, is read whole again and writes only what changed")
    void aChangedJarIsReadAgain() {
        try (var store = FactStores.inMemory()) {
            var writes = new RelationWrites(LIBRARY);
            DSLContext dsl = writes.counting(store.dsl());
            ModelCapture.writeGraph(dsl, new GraphIdentity("g", Path.of(".")), FIRST);
            FederationCapture.gather(dsl, "g", "sha256:a", "v2.10", FIRST);
            int imports = dsl.fetchCount(FEDERATION_VERSION_IMPORT);
            writes.take();

            tamper(dsl);
            writes.take();
            FederationCapture.gather(dsl, "g", "sha256:b", "v2.10", SECOND);
            assertThat(tampered(dsl)).as("a changed jar is read again").isFalse();
            assertThat(writes.take())
                .as("and writes only the row that is not what the library states")
                .isEqualTo(Map.of("MERGE FEDERATION_VERSION_DEFINITION", 1L));
            assertThat(dsl.fetchCount(FEDERATION_VERSION_IMPORT))
                .as("the same library reads to the same rows")
                .isEqualTo(imports);

            tamper(dsl);
            writes.take();
            FederationCapture.gather(dsl, "g", null, "v2.10", SECOND.plusMinutes(1));
            assertThat(tampered(dsl)).as("a jar with no stamp is read every time").isFalse();
            assertThat(writes.take()).isEqualTo(Map.of("MERGE FEDERATION_VERSION_DEFINITION", 1L));
            FederationCapture.gather(dsl, "g", null, "v2.10", SECOND.plusMinutes(2));
            assertThat(writes.take()).as("read again, an unchanged library writes no row").isEmpty();
        }
    }

    @Test
    @DisplayName("a changed jar's reading prunes what the library no longer declares and keeps the rest")
    void aChangedJarPrunesWhatTheLibraryDropped() {
        try (var store = FactStores.inMemory()) {
            var writes = new RelationWrites(LIBRARY);
            DSLContext dsl = writes.counting(store.dsl());
            ModelCapture.writeGraph(dsl, new GraphIdentity("g", Path.of(".")), FIRST);
            FederationCapture.gather(dsl, "g", "sha256:a", "v2.10", FIRST);
            String source = FederationCapture.SOURCE_NAME;
            var d = FEDERATION_VERSION_DEFINITION;
            dsl.insertInto(d, d.SOURCE_NAME, d.VERSION, d.NAME, d.KIND, d.UNIMPORTED_NAME,
                    d.REPEATABLE)
                .values(source, "v2.10", "@dropped", "DIRECTIVE", "@federation__dropped", false)
                .execute();
            var a = FEDERATION_VERSION_DIRECTIVE_ARGUMENT;
            dsl.insertInto(a, a.SOURCE_NAME, a.VERSION, a.NAME, a.ARGUMENT_NAME, a.ORDINAL,
                    a.TYPE_SDL, a.NAMED_TYPE, a.NON_NULL, a.IS_LIST)
                .values(source, "v2.10", "@dropped", "reason", 0, "String", "String", false, false)
                .execute();
            var link = GRAPHITRON_FEDERATION_LINK;
            dsl.insertInto(link, link.GRAPH_NAME, link.ORIGIN, link.VERSION)
                .values("g", "CONFIGURED", "v2.10")
                .execute();
            var g = GRAPHITRON_FEDERATION_DEFINITION;
            dsl.insertInto(g, g.GRAPH_NAME, g.NAME, g.LOCAL_NAME, g.KIND, g.SOURCE_NAME, g.VERSION)
                .values("g", "@key", "@key", "DIRECTIVE", source, "v2.10")
                .values("g", "@dropped", "@dropped", "DIRECTIVE", source, "v2.10")
                .execute();
            writes.take();

            FederationCapture.gather(dsl, "g", "sha256:b", "v2.10", SECOND);

            assertThat(dsl.fetchExists(d, d.NAME.eq("@dropped")))
                .as("a definition the library no longer declares goes").isFalse();
            assertThat(dsl.fetchExists(a, a.NAME.eq("@dropped"))).isFalse();
            assertThat(dsl.select(g.NAME).from(g).fetch(g.NAME))
                .as("a graph's definition goes with the library's, and one still declared stays")
                .containsExactly("@key");
            assertThat(writes.take())
                .as("the rows the library no longer states are deleted, leaf first, and no other is written")
                .isEqualTo(Map.of("DELETE FEDERATION_VERSION_DIRECTIVE_ARGUMENT", 1L,
                    "DELETE FEDERATION_VERSION_DEFINITION", 1L));
        }
    }

    @Test
    @DisplayName("the version graphitron writes is one the library supports, or capture refuses it")
    void theWrittenVersionIsOneTheLibrarySupports() {
        try (var store = FactStores.inMemory()) {
            DSLContext dsl = store.dsl();
            ModelCapture.writeGraph(dsl, new GraphIdentity("g", Path.of(".")), FIRST);
            FederationCapture.gather(dsl, "g", "sha256:a", "v2.10", FIRST);
            assertThat(dsl.select(FEDERATION_WRITTEN_VERSION.VERSION).from(FEDERATION_WRITTEN_VERSION)
                    .fetch(FEDERATION_WRITTEN_VERSION.VERSION))
                .containsExactly("v2.10");

            assertThatThrownBy(() -> FederationCapture.gather(dsl, "g", "sha256:a", "v9.0", SECOND))
                .isInstanceOf(DataAccessException.class);
        }
    }

    /** The library's four relations, which this gatherer writes whole. */
    private static final List<Table<?>> LIBRARY = List.of(FEDERATION_VERSION, FEDERATION_VERSION_DEFINITION,
        FEDERATION_VERSION_DIRECTIVE_ARGUMENT, FEDERATION_VERSION_IMPORT);

    /** A description no reading of the library states, on @key under v2.10. */
    private static void tamper(DSLContext dsl) {
        var d = FEDERATION_VERSION_DEFINITION;
        assertThat(dsl.update(d).set(d.DESCRIPTION, TAMPERED)
            .where(d.VERSION.eq("v2.10")).and(d.NAME.eq("@key")).execute()).isOne();
    }

    /** Whether @key under v2.10 still carries the description {@link #tamper} gave it. */
    private static boolean tampered(DSLContext dsl) {
        var d = FEDERATION_VERSION_DEFINITION;
        return dsl.fetchExists(d, d.VERSION.eq("v2.10").and(d.NAME.eq("@key")).and(d.DESCRIPTION.eq(TAMPERED)));
    }

    private static final String TAMPERED = "TAMPERED";
}
