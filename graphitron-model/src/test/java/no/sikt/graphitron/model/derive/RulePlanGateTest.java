package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.derive.RulePlans.PartitionRead;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.ScaledSchemaFixture;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every rule a stage stores looks a row up through an index, so its cost follows its answer rather
 * than its input.
 *
 * <p>Each capture-time regression on sis has been one lookup reading a whole partition per row of
 * what drives it, which a small fixture hides and a large schema turns into minutes. The plan says
 * so before any row exists: {@link RulePlans} reads every rule's plan as its stage reads it and
 * names those lookups. A partition read on a table that holds a handful of rows per graph costs
 * nothing and is exempt by name; one known when this gate landed is listed with where it sits, and
 * the list only shrinks.
 *
 * <p>Over a capture of {@link ScaledSchemaFixture} rather than a hand-seeded store, because H2 plans
 * from the row counts it sees and a store of a dozen rows plans differently from sis; at this size
 * its plans match a sis capture's.
 */
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class RulePlanGateTest {

    /**
     * The capture every case reads; the case that drops indexes runs last and drops them here, the
     * store being this class's alone and read by no case after it.
     */
    private static CapturedStore shared;

    @BeforeAll
    static void capture(@TempDir Path directory) {
        shared = scaled(directory);
    }

    @AfterAll
    static void release() {
        shared.close();
    }

    /** Tables a partition read is free on, each with why. */
    private static final Map<String, String> SMALL = Map.of(
        "STORE_GRAPH_SOURCE", "one row per source a graph claims, tens on sis",
        "GRAPHQL_ROOT_OPERATION", "at most one row per root operation, three a graph",
        "FEDERATION_WRITTEN_VERSION", "one row per federation library",
        "GRAPHITRON_FEDERATION_LINK_IMPORT", "the names one link imports, a handful",
        "STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY", "one row per entry of the configured common payload, a handful",
        "GRAPHITRON_ACCEPT_VOUCHED_FOR", "one row per field an @accept vouches for, a handful a graph");

    /**
     * Partition reads that are the rule's answer rather than a lookup, keyed as the known list is,
     * each with why: every row of the partition read is a row out, so the cost follows the answer.
     */
    private static final Map<String, String> ENUMERATED = Map.of(
        "CODE_GRAPH_CLASS_RULE CODE_CLASS",
        "every class of each of the graph's entries is a candidate for the name it declares, and all"
            + " but the shadowed copies are rows of the answer",
        "GRAPHITRON_CALL_PARAMETER_TABLE_RULE SQL_TABLE",
        "every table of each of the graph's catalogs is a candidate for a named method's parameters"
            + " declared as its class, and a parameter declared as one of jOOQ's table types fits each of them");

    /** Partition reads on trunk when this gate landed, each to be indexed or exempted. */
    private static final Set<String> KNOWN = Set.of();

    @Test
    @DisplayName("no rule reads a partition per row outside the small tables and the known list")
    void everyRuleProbesAnIndexWhereItLooksARowUp() {
        assertThat(unexplained(shared.dsl()))
            .as("a lookup reading a whole partition per row: index the columns it looks up by")
            .isEmpty();
    }

    @Test
    @DisplayName("every known read still reads a partition, so the list only shrinks")
    void theKnownListHoldsNothingFixed() {
        assertThat(KNOWN)
            .as("a known read that no longer reads a partition: take it off the list")
            .isSubsetOf(keys(reads(shared.dsl())));
    }

    /**
     * The index a sis regression was fixed by, dropped: the gate names the lookup it served. The
     * written key's folded-name index no longer serves a lookup per row once the path element's key
     * rule reads its graph alone, and the federation imports were a join order the plan does not
     * show.
     */
    @Test
    @org.junit.jupiter.api.Order(Integer.MAX_VALUE)
    @DisplayName("a lookup index dropped is a partition read the gate names")
    void aMissingLookupIndexFails() {
        var dsl = shared.dsl();
        dsl.execute("DROP INDEX graphql_ast_element_entry_coordinate_ix");
        assertThat(keys(unexplainedReads(dsl)))
            .as("a field's declaration looked up by coordinate")
            .anyMatch(key -> key.endsWith(" GRAPHQL_AST_ELEMENT_ENTRY"));
    }

    private static List<String> unexplained(DSLContext dsl) {
        return unexplainedReads(dsl).stream().map(RulePlanGateTest::describe).toList();
    }

    private static List<PartitionRead> unexplainedReads(DSLContext dsl) {
        return reads(dsl).stream()
            .filter(read -> !SMALL.containsKey(read.table()))
            .filter(read -> !KNOWN.contains(key(read)))
            .filter(read -> !ENUMERATED.containsKey(key(read)))
            .toList();
    }

    private static List<PartitionRead> reads(DSLContext dsl) {
        var keyWidths = RulePlans.keyWidths(dsl);
        var rules = RulePlans.rules(dsl);
        assertThat(rules).as("the rules, views and files").isNotEmpty();
        return rules.stream()
            .flatMap(rule -> RulePlans.partitionReads(rule,
                RulePlans.plan(dsl, rule, CapturedStore.GRAPH), keyWidths).stream())
            .toList();
    }

    private static Set<String> keys(List<PartitionRead> reads) {
        return reads.stream().map(RulePlanGateTest::key).collect(Collectors.toSet());
    }

    private static String key(PartitionRead read) {
        return read.rule() + " " + read.table();
    }

    private static String describe(PartitionRead read) {
        return read.rule() + " reads " + read.table() + ", " + read.how();
    }

    private static CapturedStore scaled(Path directory) {
        return CapturedStore.ownStoreOfCatalogWith(directory, CapturedStore.GRAPH,
            ScaledSchemaFixture.scaledSdl(20), CatalogInput.of(TestRunContext.of()),
            ClasspathCorpus.entries());
    }
}
