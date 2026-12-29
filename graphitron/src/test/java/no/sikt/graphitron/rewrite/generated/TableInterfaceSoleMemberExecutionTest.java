package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact scenario {@code table-interface-sole-member.graphqls} generated and run against the shared
 * database: an interface bound to film whose one member, Clip, is on film too, read by a root
 * {@code @service} handing back film's records, which are re-read once onto film. Every row is a Clip.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class TableInterfaceSoleMemberExecutionTest {

    private static Map<String, Object> execute(String query) {
        ExecutionResult result = no.sikt.graphitron.generated.facts.table_interface_sole_member.Graphitron
            .newGraphQL().build()
            .execute(no.sikt.graphitron.generated.facts.table_interface_sole_member.Graphitron
                .newExecutionInput(TestDatabase.dsl()).query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private static String title(int filmId) {
        return TestDatabase.dsl().select(FILM.TITLE).from(FILM).where(FILM.FILM_ID.eq(filmId)).fetchOne(FILM.TITLE);
    }

    @Test
    void theRecordsARootServiceHandsBack_areReadAsTheOneMember() {
        var data = execute("{ clips(ids: [1, 2]) { __typename filmId title } }");
        assertThat((List<Map<String, Object>>) data.get("clips")).containsExactly(
            Map.of("__typename", "Clip", "filmId", 1, "title", title(1)),
            Map.of("__typename", "Clip", "filmId", 2, "title", title(2)));
    }
}
