package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A filter by an id named for {@code ContentEntry}, whose node members {@code FilmEntry} and
 * {@code ShortEntry} share {@code content} and are told apart by {@code content_type}: a member's id
 * compares its key together with its value, so a FilmEntry id whose key is a SHORT row's matches
 * nothing, and an id of neither member is a client error naming both. Seed: content 1 and 2 are FILM,
 * 3 and 4 SHORT, 5 a PODCAST no member names.
 */
@ExecutionTier
class DiscriminatedContainerNodeIdFilterExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private static String filmEntry(int id) {
        return NodeIdEncoder.encode("FilmEntry", id);
    }

    private static String shortEntry(int id) {
        return NodeIdEncoder.encode("ShortEntry", id);
    }

    private Map<String, Object> execute(String query) {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private List<GraphQLError> errorsOf(String query) {
        return graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build()).getErrors();
    }

    @SuppressWarnings("unchecked")
    private static List<String> rows(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream()
            .map(r -> r.get("__typename") + " " + r.get("contentId")).toList();
    }

    @Test
    void aFilmEntryIdFindsItsRow() {
        var data = execute("{ contentEntriesByEntry(entry: \"%s\") { __typename contentId } }".formatted(filmEntry(1)));
        assertThat(rows(data, "contentEntriesByEntry")).containsExactly("FilmEntry 1");
    }

    @Test
    void aFilmEntryIdWhoseKeyIsAShortRowMatchesNothing() {
        var data = execute("{ contentEntriesByEntry(entry: \"%s\") { __typename contentId } }".formatted(filmEntry(3)));
        assertThat(rows(data, "contentEntriesByEntry")).isEmpty();
        var podcast = execute("{ contentEntriesByEntry(entry: \"%s\") { __typename contentId } }".formatted(filmEntry(5)));
        assertThat(rows(podcast, "contentEntriesByEntry")).isEmpty();
    }

    @Test
    void aShortEntryIdFindsItsRow() {
        var data = execute("{ contentEntriesByEntry(entry: \"%s\") { __typename contentId } }".formatted(shortEntry(4)));
        assertThat(rows(data, "contentEntriesByEntry")).containsExactly("ShortEntry 4");
        var film = execute("{ contentEntriesByEntry(entry: \"%s\") { __typename contentId } }".formatted(shortEntry(2)));
        assertThat(rows(film, "contentEntriesByEntry")).isEmpty();
    }

    @Test
    void anAbsentIdFiltersNothing() {
        var data = execute("{ contentEntriesByEntry { __typename contentId } }");
        assertThat(rows(data, "contentEntriesByEntry")).containsExactly(
            "FilmEntry 1", "FilmEntry 2", "ShortEntry 3", "ShortEntry 4");
    }

    @Test
    void aMixedListKeepsEachMembersOwnRows() {
        var data = execute("{ contentEntriesByEntries(entries: [\"%s\", \"%s\", \"%s\", \"%s\"]) { __typename contentId } }"
            .formatted(filmEntry(2), shortEntry(3), filmEntry(4), shortEntry(1)));
        assertThat(rows(data, "contentEntriesByEntries")).containsExactly("FilmEntry 2", "ShortEntry 3");
        var none = execute("{ contentEntriesByEntries(entries: [\"%s\", \"%s\"]) { __typename contentId } }"
            .formatted(filmEntry(3), shortEntry(1)));
        assertThat(rows(none, "contentEntriesByEntries")).isEmpty();
    }

    @Test
    void anInputFieldFiltersAlike() {
        var data = execute("{ contentEntriesByFilter(filter: {entry: \"%s\"}) { __typename contentId } }"
            .formatted(shortEntry(3)));
        assertThat(rows(data, "contentEntriesByFilter")).containsExactly("ShortEntry 3");
    }

    @Test
    void anIdOfNoMemberIsAClientErrorNamingBoth() {
        var errors = errorsOf("{ contentEntriesByEntry(entry: \"%s\") { contentId } }"
            .formatted(NodeIdEncoder.encode("Film", 1)));
        assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\"").contains("expected an id of one of: FilmEntry, ShortEntry"));
        var inList = errorsOf("{ contentEntriesByEntries(entries: [\"%s\", \"%s\"]) { contentId } }"
            .formatted(filmEntry(1), NodeIdEncoder.encode("Film", 1)));
        assertThat(inList).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\""));
    }
}
