package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.ReadsWholePopulation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The statements the population's captures run fit its statement cache with a quarter of it to
 * spare. H2's cache is a least-recently-used map, so a set that repeats and is larger than the cache
 * evicts each statement just before it comes round again, and every execution plans afresh. That
 * happened once already, unseen: staging took a store's captures from about a thousand distinct
 * statements to about two thousand, past a cache of 1,024, and every capture planned its statements
 * again.
 *
 * <p>Counted per catalog and classpath, across all of that catalog's stores: what one store holds
 * where a population keeps one store a catalog, as graphitron's, the test-schema generator's, the
 * language server's and the tool server's do. The texts are those the population records of its
 * document captures, batched writes included, and only of the kinds H2 keeps in the cache: queries
 * and data changes. A rule's shape check runs once a JVM and is left out. The quarter is for what
 * runs on the same session and is not recorded: the claims checked between a scenario's steps,
 * inline captures and runs, each adding texts between two uses of a capture's.
 */
@ReadsWholePopulation
class StatementCacheFitGateTest {

    /** The statement kinds H2 2.5.250 keeps in a session's cache, by their first word. */
    private static final Set<String> CACHED = Set.of("SELECT", "WITH", "INSERT", "MERGE", "UPDATE", "DELETE", "CALL");

    @Test
    void everyCatalogsCaptureStatementsFitThePopulationsCache() {
        int cache = StoreUse.POPULATION.cacheSize();
        int room = cache * 3 / 4;
        var over = new ArrayList<String>();
        var counted = new ArrayList<String>();
        FactGraphs.eachCatalogCaptureTexts((catalog, texts) -> {
            long cached = texts.stream().filter(StatementCacheFitGateTest::cached).count();
            counted.add(catalog + ": " + cached);
            if (cached > room) {
                over.add(catalog + ": " + cached + " statements");
            }
        });
        System.out.println("StatementCacheFitGateTest: room " + room + " of " + cache + "; " + counted);
        assertThat(counted).as("catalogs counted").isNotEmpty();
        assertThat(over)
            .as("a catalog whose captures run more distinct cached statements than three quarters of the "
                + "population's statement cache, " + room + " of " + cache + ", plans them afresh at every "
                + "execution in a population of one store a catalog; raise POPULATION in StoreUse, or run fewer")
            .isEmpty();
    }

    /** Whether H2 keeps {@code sql} in a session's cache, a rule's shape check aside. */
    static boolean cached(String sql) {
        String trimmed = sql.stripLeading();
        int end = 0;
        while (end < trimmed.length() && Character.isLetter(trimmed.charAt(end))) {
            end++;
        }
        return CACHED.contains(trimmed.substring(0, end).toUpperCase(Locale.ROOT)) && !FactGraphs.isShapeCheck(sql);
    }
}
