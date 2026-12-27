package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads keyed by {@code nodeidfixture.too_wide}'s 23-column primary key, wider than jOOQ's typed rows
 * and records: the root lookup answers each key at its position, the batched and the inline child
 * load each parent's children, the batched and the inline child lookup each parent's children at
 * their keys' positions, a service's records are lifted back in the order it handed them, and a
 * connection pages in the 23-column key order, sought past a cursor of all 23 keys. Rows
 * {@code a} and {@code c} have children 1, 2 and 3; row {@code b} has none.
 */
@ExecutionTier
class WideKeyExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() throws Exception {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private Map<String, Object> execute(String query) {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** The key of row {@code row}, every column {@code <row><position>}. */
    private static String key(String row) {
        return IntStream.rangeClosed(1, 23).mapToObj(i -> "k" + i + ": \"" + row + i + "\"")
            .collect(Collectors.joining(", ", "{", "}"));
    }

    private static String keys(String... rows) {
        return List.of(rows).stream().map(WideKeyExecutionTest::key).collect(Collectors.joining(", ", "[", "]"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> data, String field) {
        return (List<Map<String, Object>>) data.get(field);
    }

    /** Each element's {@code k1}, {@code null} for a null element. */
    private static List<Object> k1s(List<Map<String, Object>> rows) {
        var out = new ArrayList<Object>();
        rows.forEach(r -> out.add(r == null ? null : r.get("k1")));
        return out;
    }

    /** Each parent's children's ids under {@code field}, a null child {@code null}. */
    @SuppressWarnings("unchecked")
    private static List<List<Object>> childIds(List<Map<String, Object>> parents, String field) {
        var out = new ArrayList<List<Object>>();
        for (var parent : parents) {
            var ids = new ArrayList<Object>();
            ((List<Map<String, Object>>) parent.get(field)).forEach(c -> ids.add(c == null ? null : c.get("childId")));
            out.add(ids);
        }
        return out;
    }

    @Test
    void aLookupKeyedByEveryColumnAnswersEachKeyAtItsPosition() {
        var none = IntStream.rangeClosed(1, 23).mapToObj(i -> "k" + i + ": \"x\"")
            .collect(Collectors.joining(", ", "{", "}"));
        var data = execute("{ tooWidesByKey(key: [" + key("c") + ", " + key("b") + ", " + none + ", " + key("a")
            + "]) { k1 k23 } }");
        var rows = list(data, "tooWidesByKey");
        assertThat(k1s(rows)).containsExactly("c1", "b1", null, "a1");
        assertThat(rows.get(3).get("k23")).isEqualTo("a23");
    }

    @Test
    void aChildLoadKeyedByTheWideKeyAnswersEachParentsChildren() {
        var data = execute("{ tooWidesByKey(key: " + keys("a", "b", "c")
            + ") { k1 children { childId } childrenInline { childId } } }");
        var rows = list(data, "tooWidesByKey");
        assertThat(childIds(rows, "children")).containsExactly(List.of(1, 2), List.of(), List.of(3));
        assertThat(childIds(rows, "childrenInline")).containsExactly(List.of(1, 2), List.of(), List.of(3));
    }

    @Test
    void aChildLookupUnderTheWideKeyAnswersEachParentsKeysAtTheirPositions() {
        var data = execute("{ tooWidesByKey(key: " + keys("c", "a")
            + ") { children: childrenByKey(child_id: [3, 1, 2]) { childId }"
            + " inline: childrenByKeyInline(child_id: [3, 1, 2]) { childId } } }");
        var rows = list(data, "tooWidesByKey");
        var c = new ArrayList<Object>();
        c.add(3);
        c.add(null);
        c.add(null);
        var a = new ArrayList<Object>();
        a.add(null);
        a.add(1);
        a.add(2);
        assertThat(childIds(rows, "children")).containsExactly(c, a);
        assertThat(childIds(rows, "inline")).containsExactly(c, a);
    }

    @Test
    void aServicesRecordsAreLiftedByTheWideKeyInTheOrderHandedBack() {
        var data = execute("{ tooWidesFromService { k1 k23 children { childId } } }");
        var rows = list(data, "tooWidesFromService");
        assertThat(k1s(rows)).containsExactly("c1", "a1");
        assertThat(rows.get(0).get("k23")).isEqualTo("c23");
        assertThat(childIds(rows, "children")).containsExactly(List.of(3), List.of(1, 2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aConnectionPagesInTheWideKeyOrder() {
        var first = (Map<String, Object>) execute("{ tooWidesConnection(first: 2) { edges { cursor node { k1 } } "
            + "pageInfo { hasNextPage endCursor } } }").get("tooWidesConnection");
        var edges = (List<Map<String, Object>>) first.get("edges");
        assertThat(edges).extracting(e -> ((Map<String, Object>) e.get("node")).get("k1")).containsExactly("a1", "b1");
        var info = (Map<String, Object>) first.get("pageInfo");
        assertThat(info.get("hasNextPage")).isEqualTo(true);

        var next = (Map<String, Object>) execute("{ tooWidesConnection(first: 2, after: \"" + info.get("endCursor")
            + "\") { edges { node { k1 } } } }").get("tooWidesConnection");
        assertThat((List<Map<String, Object>>) next.get("edges"))
            .extracting(e -> ((Map<String, Object>) e.get("node")).get("k1")).containsExactly("c1");
    }
}
