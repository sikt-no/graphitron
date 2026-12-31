package no.sikt.graphitron.model.boot;

import no.sikt.graphitron.model.boot.StoreQueryReader.Column;
import no.sikt.graphitron.model.boot.StoreQueryReader.Refused;
import no.sikt.graphitron.model.boot.StoreQueryReader.Rows;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.model.Tables.META_GATHERER;
import static no.sikt.graphitron.model.test.StoreAnswers.answered;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link StoreQueryReader} runs, what it refuses, and what is left behind when it refuses: a
 * store unchanged, a session still held to its budget, and no row locked against the writer.
 *
 * <p>A refused statement is checked by its effect as well as its answer, since a refusal that came
 * after the statement ran would answer the same.
 */
class StoreQueryReaderTest {

    /** Doubles its rows at every step and never stops. */
    private static final String RUNAWAY = "WITH RECURSIVE r(n) AS (SELECT 1 UNION ALL "
        + "SELECT r.n FROM r CROSS JOIN (VALUES (1), (2)) AS twice(x)) SELECT COUNT(*) FROM r";

    @RegisterExtension
    static final FactStores.ClassStore STORE = FactStores.perClass();

    private StoreQueryReader reader;

    /** The rows of the relation the cases read and try to change: a roster the store ships with. */
    private List<String> held;

    @BeforeEach
    void open() {
        var store = STORE.handle();
        held = names();
        store.dsl().execute("SET LOCK_TIMEOUT 200");
        reader = store.queryReader(new ReadBudget.Bounded(500));
    }

    @AfterEach
    void close() {
        reader.close();
    }

    // ---- what is answered ----

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT gatherer_name FROM meta_gatherer",
        "  select gatherer_name from meta_gatherer ; ",
        "SELECT gatherer_name FROM meta_gatherer; -- done",
        "SELECT gatherer_name FROM meta_gatherer; /* done /* twice */ over */",
        "TABLE meta_gatherer",
        "WITH g AS (SELECT * FROM meta_gatherer) SELECT * FROM g",
        "VALUES (1, 'a'), (2, 'b')",
        "EXPLAIN SELECT * FROM meta_gatherer",
        "SELECT table_name, remarks FROM information_schema.tables WHERE remarks LIKE '%@service%'",
        "SELECT 'a; b for update c' AS x",
        "SELECT 'it''s; for update' AS x",
        "SELECT 1 AS \"a; for update \"\"b\"\"\"",
        "SELECT 1 /* ; for update */ -- ; for update",
        "SELECT 1 AS waiting_for, 2 AS updated",
    })
    void aStatementThatReadsAnswersWithItsRows(String sql) {
        assertThat(rows(sql).rows()).isNotEmpty();
    }

    @Test
    void columnsKeepTheirOrderTheirTypesAndTheirRepeatedNames() {
        var answer = rows("SELECT 1 AS x, 'a' AS x, CAST(NULL AS VARCHAR) AS y, TRUE AS z, "
            + "DATE '2026-12-31' AS d, CAST('long' AS CLOB) AS c, ARRAY[1, 2] AS l");

        assertThat(answer.columns()).extracting(Column::name)
            .containsExactly("X", "X", "Y", "Z", "D", "C", "L");
        assertThat(answer.columns()).extracting(Column::type).startsWith("INTEGER", "CHARACTER VARYING");
        assertThat(answer.rows()).hasSize(1);
        assertThat(answer.rows().getFirst())
            .containsExactly(1, "a", null, true, "2026-12-31", "long", "[1, 2]");
    }

    @Test
    void moreRowsThanAskedForIsSaidAndExactlyAsManyIsNot() {
        var cut = answered(reader.query("SELECT gatherer_name FROM meta_gatherer ORDER BY 1", 1));
        assertThat(cut).isInstanceOfSatisfying(Rows.class, rows -> {
            assertThat(rows.rows()).containsExactly(List.of(held.getFirst()));
            assertThat(rows.more()).isTrue();
        });
        var whole = answered(reader.query("SELECT gatherer_name FROM meta_gatherer ORDER BY 1", held.size()));
        assertThat(whole).isInstanceOfSatisfying(Rows.class, rows -> {
            assertThat(rows.rows()).hasSameSizeAs(held);
            assertThat(rows.more()).isFalse();
        });
    }

    // ---- what is refused, by the database's grant ----

    @ParameterizedTest
    @ValueSource(strings = {
        "INSERT INTO meta_gatherer (gatherer_name) VALUES ('third')",
        "UPDATE meta_gatherer SET gatherer_name = 'third'",
        "DELETE FROM meta_gatherer",
        "MERGE INTO meta_gatherer (gatherer_name) KEY (gatherer_name) VALUES ('third')",
        "SELECT * FROM FINAL TABLE (INSERT INTO meta_gatherer (gatherer_name) VALUES ('third'))",
        "TRUNCATE TABLE meta_gatherer",
        "DROP TABLE meta_gatherer",
        "CREATE TABLE mine (x INT)",
        "CREATE LINKED TABLE mine ('', 'jdbc:h2:mem:other', 'sa', '', 'T')",
        "SCRIPT",
        "SELECT FILE_READ('/etc/hostname')",
        "SELECT * FROM CSVREAD('/etc/hostname')",
        "SELECT * FROM LINK_SCHEMA('S', '', 'jdbc:h2:mem:other', 'sa', '', 'PUBLIC')",
        "CALL CANCEL_SESSION(1)",
        "SHUTDOWN",
        // Refused for returning no rows.
        "SET PASSWORD 'mine'",
        "SET QUERY_TIMEOUT 0",
        "COMMIT",
        "CREATE LOCAL TEMPORARY TABLE mine (x INT)",
        "EXECUTE IMMEDIATE 'SELECT 1'",
        // Refused for being wrong.
        "SELECT * FROM no_such_relation",
        "SELEKT 1",
        "SELECT ?",
    })
    void whatDoesNotReadIsRefusedAndChangesNothing(String sql) {
        assertThat(refused(sql)).isNotBlank();
        assertNothingChanged();
    }

    @Test
    void aFunctionThatWritesAFileIsRefusedAndWritesNone(@TempDir Path tmp) {
        Path file = tmp.resolve("out.csv");
        assertThat(refused("CALL CSVWRITE('" + file + "', 'SELECT 1')")).isNotBlank();
        assertThat(Files.exists(file)).isFalse();
    }

    @Test
    void aRefusalFromTheDatabaseIsItsOwnMessageWithoutTheStatement() {
        assertThat(refused("SELECT * FROM no_such_relation"))
            .contains("NO_SUCH_RELATION").contains("not found").doesNotContain("SQL statement");
    }

    // ---- what the grant lets through, and the text hides ----

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT 1; SET QUERY_TIMEOUT 0",
        "SELECT 1; SELECT 2",
        "SELECT 1 /* ; */; SET QUERY_TIMEOUT 0",
        "SELECT ';'; SET QUERY_TIMEOUT 0",
        // A backquoted name holding one quote, which H2's own ScriptReader reads as a string.
        "SELECT 1 AS `'`; SET QUERY_TIMEOUT 0; -- '",
        "SELECT 1 AS a$$'$$; SET QUERY_TIMEOUT 0; -- '",
        // H2 ends a line comment at a carriage return as well.
        "SELECT 1 -- '\r; SET QUERY_TIMEOUT 0 -- '",
        "; SET QUERY_TIMEOUT 0",
        "",
        " -- nothing",
    })
    void aTextThatIsNotOneStatementIsRefused(String sql) {
        assertThat(refused(sql)).isNotBlank();
        assertNothingChanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT * FROM meta_gatherer FOR UPDATE",
        "select * from meta_gatherer for\n\tupdate skip locked",
        "SELECT * FROM meta_gatherer FOR/**/UPDATE",
        "SELECT * FROM meta_gatherer FOR -- x\nUPDATE",
        "SELECT * FROM meta_gatherer FOR\u00a0UPDATE",
        "SELECT * FROM meta_gatherer FOR\u001cUPDATE",
        "SELECT * FROM (SELECT gatherer_name FROM meta_gatherer FOR UPDATE)",
        "SELECT (SELECT MAX(gatherer_name) FROM meta_gatherer FOR UPDATE)",
        "TABLE meta_gatherer FOR UPDATE",
        // A JDBC escape, which H2 takes out before it parses.
        "SELECT * FROM meta_gatherer FOR {fn UPDATE}",
    })
    void aStatementThatLocksRowsIsRefused(String sql) {
        assertThat(refused(sql)).isNotBlank();
        assertNothingChanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT 'open", "SELECT 1 AS \"open", "SELECT 1 /* open", "SELECT 1 /* /* */"})
    void aQuoteOrACommentThatDoesNotCloseIsRefused(String sql) {
        assertThat(refused(sql)).contains("never closed");
    }

    @Test
    void aQueryThatDoesNotEndRunsOutOfItsBudgetAndTheReaderAnswersTheNext() {
        assertThat(reader.query(RUNAWAY, 10)).isInstanceOf(StoreAnswer.OutOfBudget.class);
        assertThat(rows("SELECT 1").rows()).containsExactly(List.of(1));
    }

    @Test
    void aStoreThatIsGoneIsAFailureAndNotARefusal() {
        var gone = FactStores.inMemory();
        try (var orphan = gone.queryReader(new ReadBudget.Unbounded())) {
            gone.close();
            assertThatThrownBy(() -> orphan.query("SELECT 1", 1))
                .isInstanceOfAny(DataAccessException.class, IllegalStateException.class);
        }
    }

    // ---- helpers ----

    private Rows rows(String sql) {
        var result = answered(reader.query(sql, 100));
        assertThat(result).as(sql).isInstanceOf(Rows.class);
        return (Rows) result;
    }

    private String refused(String sql) {
        var result = answered(reader.query(sql, 100));
        assertThat(result).as(sql).isInstanceOf(Refused.class);
        return ((Refused) result).reason();
    }

    /** The rows stand, the budget still holds, a new reader connects, and the owner can write every row. */
    private void assertNothingChanged() {
        assertThat(rows("SELECT gatherer_name FROM meta_gatherer ORDER BY 1").rows())
            .containsExactlyElementsOf(held.stream().map(List::<Object>of).toList());
        assertThat(names()).isEqualTo(held);
        assertThat(rows("SELECT table_name FROM information_schema.tables WHERE table_name = 'MINE'").rows())
            .isEmpty();
        assertThat(rows("SELECT setting_value FROM information_schema.settings "
            + "WHERE setting_name = 'QUERY_TIMEOUT'").rows()).containsExactly(List.of("500"));
        try (var another = STORE.handle().queryReader(new ReadBudget.Unbounded())) {
            assertThat(answered(another.query("SELECT 1", 1))).isInstanceOf(Rows.class);
        }
        assertThat(STORE.handle().dsl().update(META_GATHERER)
                .set(META_GATHERER.GATHERER_NAME, META_GATHERER.GATHERER_NAME).execute())
            .isEqualTo(held.size());
    }

    private List<String> names() {
        return STORE.handle().dsl().select(META_GATHERER.GATHERER_NAME).from(META_GATHERER)
            .orderBy(META_GATHERER.GATHERER_NAME).fetch(META_GATHERER.GATHERER_NAME);
    }
}
