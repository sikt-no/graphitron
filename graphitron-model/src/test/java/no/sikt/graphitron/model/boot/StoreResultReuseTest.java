package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.test.FactStores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A query block that reads a common table expression taking a parameter answers this execution's
 * rows, not the last one's, when only that parameter moved and nothing was written in between. H2
 * reuses a block's last result while the parameters in the block's own text and the tables it reads
 * are unchanged, and a block reading such an expression carries none of its parameters, so without
 * {@link GraphitronModelStore#NO_RESULT_REUSE} the second graph read here answers the first graph's
 * rows. Both store kinds are covered, since each states the setting on its own URL.
 */
class StoreResultReuseTest {

    private static final String NESTED = "WITH picked AS (SELECT v FROM reuse_probe WHERE g = ?), "
        + "kept AS (SELECT v FROM picked) SELECT v FROM kept ORDER BY v";

    @Test
    void anInMemoryStoreAnswersEachGraphsRows() throws SQLException {
        try (var store = FactStores.inMemory()) {
            assertEachGraphReadsItsOwn(store.connection());
        }
    }

    @Test
    void aFileBackedStoreAnswersEachGraphsRows(@TempDir Path tmp) throws SQLException {
        try (var store = FactStores.fileBacked(tmp, StoreUse.LONG_LIVED)) {
            assertEachGraphReadsItsOwn(store.connection());
        }
    }

    private static void assertEachGraphReadsItsOwn(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.execute("CREATE LOCAL TEMPORARY TABLE reuse_probe (g VARCHAR, v VARCHAR)");
            s.execute("INSERT INTO reuse_probe VALUES ('a', 'a1'), ('a', 'a2'), ('b', 'b1')");
        }
        try (PreparedStatement p = connection.prepareStatement(NESTED)) {
            assertThat(read(p, "a")).as("the first graph").containsExactly("a1", "a2");
            assertThat(read(p, "b")).as("the second graph, nothing written in between").containsExactly("b1");
            assertThat(read(p, "a")).as("the first graph again").containsExactly("a1", "a2");
        }
    }

    private static List<String> read(PreparedStatement p, String graph) throws SQLException {
        p.setString(1, graph);
        var values = new ArrayList<String>();
        try (ResultSet rs = p.executeQuery()) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }
}
