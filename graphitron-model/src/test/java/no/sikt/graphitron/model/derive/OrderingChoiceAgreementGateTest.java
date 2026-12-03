package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.ReadsWholePopulation;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Occurrences offering one choice of one written source on one table state equal keys and
 * completion there, on every graph the fact documents capture.
 *
 * <p>What a choice resolves to is stated under each occurrence offering it, per bound table, so a
 * reader joins one occurrence's rows. It is still a fact of the written source and the table: two
 * fields taking one sort enum read each value alike on a table they share, which is what lets them
 * share one order method per value. Nothing in the schema holds those copies equal; this gate does,
 * over what the occurrence-orderings stage stored: each key with the column it reads, in its written
 * direction and collation, and each completing column with its direction.
 */
@ReadsWholePopulation
class OrderingChoiceAgreementGateTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Each occurrence's keys and completion of each choice on each bound table, one row per part and
     * position, the key's column beside it.
     */
    private static final String STATED = """
        stated AS (
          SELECT k.graph_name, k.coordinate, k.choice, k.bound,
                 'KEY' AS part, k.position, k.kind, k.direction, k.collation,
                 c.table_source_name, c.table_schema, c.table_name, c.column_name
            FROM graphitron_occurrence_ordering_key k
            LEFT JOIN graphitron_occurrence_ordering_key_column c
              ON c.graph_name = k.graph_name AND c.coordinate = k.coordinate AND c.choice = k.choice
             AND c.bound = k.bound AND c.position = k.position
          UNION ALL
          SELECT graph_name, coordinate, choice, bound,
                 'COMPLETION', position, CAST(NULL AS VARCHAR), direction, CAST(NULL AS VARCHAR),
                 table_source_name, table_schema, table_name, column_name
            FROM graphitron_occurrence_ordering_completion
        ),
        resolved AS (
          SELECT DISTINCT graph_name, coordinate, choice, bound FROM stated
        )
        """;

    @Test
    @DisplayName("occurrences offering one choice on one table state equal keys and completion there")
    void siblingsAgree() {
        var disagreeing = new ArrayList<String>();
        eachReading(dsl -> dsl.resultQuery("WITH " + STATED + """
                SELECT a.graph_name, a.choice, a.bound, a.coordinate, b.coordinate AS sibling,
                       a.part, a.position, a.kind, a.direction, a.collation, a.table_name, a.column_name
                  FROM stated a
                  JOIN resolved b
                    ON b.graph_name = a.graph_name AND b.choice = a.choice
                   AND b.bound = a.bound AND b.coordinate <> a.coordinate
                 WHERE NOT EXISTS (SELECT 1 FROM stated x
                                    WHERE x.graph_name = b.graph_name AND x.coordinate = b.coordinate
                                      AND x.choice = a.choice AND x.bound = a.bound
                                      AND x.part = a.part AND x.position = a.position
                                      AND x.kind IS NOT DISTINCT FROM a.kind
                                      AND x.direction = a.direction
                                      AND x.collation IS NOT DISTINCT FROM a.collation
                                      AND x.table_source_name IS NOT DISTINCT FROM a.table_source_name
                                      AND x.table_schema IS NOT DISTINCT FROM a.table_schema
                                      AND x.table_name IS NOT DISTINCT FROM a.table_name
                                      AND x.column_name IS NOT DISTINCT FROM a.column_name)
                """).fetch().forEach(row -> disagreeing.add(row.get(0) + " " + row.get(1) + " on "
                    + row.get(2) + ": " + row.get(3) + " states " + row.get(5) + " "
                    + row.get(6) + " " + row.get(7) + " " + row.get(8) + " " + row.get(9) + " "
                    + row.get(10) + "." + row.get(11) + ", which " + row.get(4) + " does not")));
        assertThat(disagreeing)
            .as("a choice of one written source resolves to one order on one table, whichever field offers"
                + " it; the rule writing one occurrence's keys or completion reads something the other's"
                + " does not")
            .isEmpty();
    }

    /**
     * Some choice is offered on one table by two occurrences, so the agreement above is not between
     * occurrences that never share one.
     */
    @Test
    @DisplayName("some choice is offered on one table by two occurrences")
    void siblingsExist() {
        var pairs = new ArrayList<Integer>();
        eachReading(dsl -> pairs.add(dsl.resultQuery("WITH " + STATED + """
                SELECT COUNT(*) FROM resolved a
                  JOIN resolved b
                    ON b.graph_name = a.graph_name AND b.choice = a.choice
                   AND b.bound = a.bound AND b.coordinate <> a.coordinate
                """).fetchOne(0, Integer.class)));
        assertThat(pairs.stream().mapToInt(Integer::intValue).sum())
            .as("occurrences sharing a choice on a table; a document offering one enum value from two fields"
                + " reaches them")
            .isPositive();
    }

    /** Runs {@code body} over each store of the population, every document captured first. */
    private static void eachReading(Consumer<DSLContext> body) {
        FACTS.warm(FACTS.paths());
        FACTS.eachStore((dsl, graphs) -> {
            body.accept(dsl);
            return null;
        });
    }
}
