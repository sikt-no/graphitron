package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The null contract of a nullable single-object child against a real PostgreSQL database: a child
 * with a table of its own, inline or {@code @splitQuery}, resolves to {@code null} exactly when no
 * row matches, a row whose columns are all null being an object of nulls; a nested object without
 * a table of its own is decided off its parent's row, a reference or a list in it, {@code @splitQuery}
 * or not, by the key column its first step reads there, so one whose referenced row is missing, or
 * whose columns are null beside an empty list, is an object. Each is decided over every field of the
 * type, whatever the query selects. Fixture: {@code PresenceHost} over
 * {@code presence_host}, whose five hosts {@code init.sql} lays out: host 1 has a full detail row
 * and an item, host 2 a detail row of nulls and no items, host 3 no detail row and no items, host
 * 4 a detail row with only {@code city}, host 5 a detail row of nulls and an item.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class TableChildNullContractExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger STATEMENT_COUNT = new AtomicInteger();

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();

        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    STATEMENT_COUNT.incrementAndGet();
                }
            }));
        graphql = Graphitron.newGraphQL().build();
    }


    private ExecutionResult execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }

    /** The hosts keyed by {@code hostId}, each carrying {@code selection}. */
    private Map<Integer, Map<String, Object>> hosts(String selection) {
        var result = execute("{ presenceHosts { hostId " + selection + " } }");
        assertThat(result.getErrors()).isEmpty();
        var byId = new HashMap<Integer, Map<String, Object>>();
        for (var host : (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("presenceHosts")) {
            byId.put((Integer) host.get("hostId"), host);
        }
        return byId;
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        return (Map<String, Object>) parent.get(key);
    }

    // ===== A child with a table of its own =====

    @Test
    void inlineChild_overARowOfNulls_isAnObjectOfNulls() {
        // A @table child is null exactly where its read finds no row: hosts 2 and 5 have a detail row
        // whose columns are all null, so their detail is an object whose fields are null.
        var hosts = hosts("detail { street city }");
        assertThat(child(hosts.get(2), "detail")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(5), "detail")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(1), "detail")).containsEntry("street", "Main Street 1").containsEntry("city", "Oslo");
    }

    @Test
    void inlineChild_withOneColumnSet_resolvesToAnObject() {
        assertThat(child(hosts("detail { street city }").get(4), "detail"))
            .containsEntry("street", null).containsEntry("city", "Bergen");
    }

    @Test
    void inlineChild_withNoRow_resolvesToNull() {
        assertThat(hosts("detail { street }").get(3)).containsEntry("detail", null);
    }

    @Test
    void splitQueryChild_answersAsItsInlineForm() {
        var hosts = hosts("detailSplit { street city }");
        assertThat(hosts.get(3)).containsEntry("detailSplit", null);
        assertThat(child(hosts.get(2), "detailSplit")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(5), "detailSplit")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(4), "detailSplit")).containsEntry("city", "Bergen");
        assertThat(child(hosts.get(1), "detailSplit")).containsEntry("street", "Main Street 1");
    }

    @Test
    void typenameOnly_agreesWithTheFullSelection_forBothForms() {
        // A {__typename} selection projects no column of the child, and whether it is null turns on
        // its row alone, so the answer does not move with the selection.
        var typenameOnly = hosts("detail { __typename } detailSplit { __typename }");
        var full = hosts("detail { street city } detailSplit { street city }");
        for (int id = 1; id <= 5; id++) {
            assertThat(typenameOnly.get(id).get("detail") == null).as("detail of host %d", id)
                .isEqualTo(full.get(id).get("detail") == null);
            assertThat(typenameOnly.get(id).get("detailSplit") == null).as("detailSplit of host %d", id)
                .isEqualTo(full.get(id).get("detailSplit") == null);
        }
        assertThat(typenameOnly.get(3)).containsEntry("detail", null).containsEntry("detailSplit", null);
        assertThat(child(typenameOnly.get(2), "detail")).containsEntry("__typename", "PresenceDetail");
    }

    @Test
    void childWithANodeId_neverCollapsesWhileItsRowExists() {
        var hosts = hosts("detailNode { id street }");
        assertThat(child(hosts.get(2), "detailNode")).containsEntry("street", null)
            .extractingByKey("id").isNotNull();
        assertThat(hosts.get(3)).containsEntry("detailNode", null);
    }

    @Test
    void nonNullChild_overARowOfNulls_isAnObject() {
        var result = execute("{ presenceHosts(hostIds: [2]) { hostId detailRequired { street city } } }");
        assertThat(result.getErrors()).isEmpty();
        var host = ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("presenceHosts")).get(0);
        assertThat(child(host, "detailRequired")).containsEntry("street", null).containsEntry("city", null);
    }

    @Test
    void splitQueryChild_isOneBatchedStatement() {
        STATEMENT_COUNT.set(0);
        var hosts = hosts("detailSplit { street }");
        assertThat(STATEMENT_COUNT.get()).as("the host list and one batched detail statement").isEqualTo(2);
        assertThat(hosts.get(3)).containsEntry("detailSplit", null);
    }

    // ===== Nested objects of references and lists =====

    @Test
    void nestedObjectOfReferences_whoseTargetRowIsMissing_isAnObjectOfNulls() {
        // The studiesemesterPeriode shape: the join column (the host's own key) is set on every
        // host, so the host's row cannot tell host 3 apart, and the object is decided off that row.
        var hosts = hosts("detailRefs { street city }");
        assertThat(child(hosts.get(3), "detailRefs")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(2), "detailRefs")).containsEntry("street", null).containsEntry("city", null);
        assertThat(child(hosts.get(4), "detailRefs")).containsEntry("city", "Bergen");
        // Selecting one reference agrees with selecting both.
        assertThat(hosts("detailRefs { street }").get(4).get("detailRefs")).isNotNull();
    }

    @Test
    void nestedObjectHoldingAList_isAnObjectWhenItsColumnsAreNullAndTheListEmpty() {
        // The phd shape: the list's key column, the host's own key, is set on every host.
        var hosts = hosts("holdings { label items { name } }");
        assertThat(child(hosts.get(3), "holdings")).containsEntry("label", null)
            .extractingByKey("items").asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).isEmpty();
        assertThat(child(hosts.get(5), "holdings")).containsEntry("label", null)
            .extractingByKey("items").asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).hasSize(1);
        assertThat(child(hosts.get(1), "holdings")).containsEntry("label", "full");
        // The list counts whether or not it is selected.
        assertThat(hosts("holdings { label }").get(5).get("holdings")).isNotNull();
        assertThat(hosts("holdings { label }").get(3).get("holdings")).isNotNull();
    }

    @Test
    void nestedObjectHoldingASplitQueryList_resolvesAsItsInlineFormDoes() {
        // The split list counts by its batch key, as Graphitron 9 counted it, exactly as the inline
        // list counts by its key column.
        var inline = hosts("holdings { label }");
        var split = hosts("holdingsSplit { label items { name } }");
        for (int id = 1; id <= 5; id++) {
            assertThat(split.get(id).get("holdingsSplit") == null).as("holdingsSplit of host %d", id)
                .isEqualTo(inline.get(id).get("holdings") == null);
        }
        assertThat(split.get(3).get("holdingsSplit")).isNotNull();
        assertThat(split.get(5).get("holdingsSplit")).isNotNull();
    }
}
