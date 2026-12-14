package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.facts.construct_slot.Graphitron;
import no.sikt.graphitron.generated.facts.construct_slot.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Query;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.LANGUAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * One type a {@code @construct} builds under two {@code @table} parents whose filling columns are named
 * differently, through the generated facade of the fact scenario {@code construct-slot.graphqls}
 * against the shared database: under {@code Film} the stub's language from
 * {@code original_language_id} and its label from {@code title}, under {@code Language} from
 * {@code language_id} and {@code name}. The oracle is the parents' own rows, read directly, and the
 * foreign id the generated encoder's own encoding of the key.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class ConstructSlotExecutionTest {

    private static final GraphQL GRAPHQL = Graphitron.newGraphQL().build();

    @Test
    void underEachParentTheStubReadsTheColumnsItsMappingNames() {
        var films = TestDatabase.dsl().select(FILM.TITLE, FILM.ORIGINAL_LANGUAGE_ID).from(FILM).orderBy(FILM.FILM_ID)
            .fetch();
        var languages = TestDatabase.dsl().select(LANGUAGE.NAME, LANGUAGE.LANGUAGE_ID).from(LANGUAGE)
            .orderBy(LANGUAGE.LANGUAGE_ID).fetch();

        var data = execute(TestDatabase.dsl(), """
            { films { originalLanguage { languageId label } originalOwner { owner } }
              languages { stub { languageId label } owner { owner } } }""");

        var filmRows = (List<Map<String, Object>>) data.get("films");
        assertThat(filmRows).hasSameSizeAs(films);
        for (int i = 0; i < films.size(); i++) {
            Integer original = films.get(i).value2();
            assertThat(filmRows.get(i).get("originalLanguage")).as("film %d's language stub", i)
                .isEqualTo(stub(original, films.get(i).value1()));
            assertThat(filmRows.get(i).get("originalOwner")).as("film %d's owner stub", i)
                .isEqualTo(original == null ? null : Map.of("owner", NodeIdEncoder.encodeForeign$70001(original)));
        }

        var languageRows = (List<Map<String, Object>>) data.get("languages");
        assertThat(languageRows).hasSameSizeAs(languages);
        for (int i = 0; i < languages.size(); i++) {
            Integer id = languages.get(i).value2();
            assertThat(languageRows.get(i).get("stub")).as("language %d's stub", i)
                .isEqualTo(stub(id, languages.get(i).value1()));
            assertThat(languageRows.get(i).get("owner")).as("language %d's owner stub", i)
                .isEqualTo(Map.of("owner", NodeIdEncoder.encodeForeign$70001(id)));
        }
    }

    @Test
    void aStubAllOfWhoseKeyIsNullIsNull_andOneWithAValueLeftIsNot() {
        var filmRows = (List<Map<String, Object>>) execute(TestDatabase.dsl(),
            "{ films { title originalLanguage { languageId label } originalOwner { owner } } }").get("films");

        assertThat(filmRows).as("the seeded catalog holds a film with no original language")
            .anySatisfy(film -> {
                assertThat(film.get("originalOwner")).as("absent where its one key column is null").isNull();
                var stub = (Map<String, Object>) film.get("originalLanguage");
                assertThat(stub).as("present while its label column is not null").isNotNull();
                assertThat(stub.get("languageId")).isNull();
                assertThat(stub.get("label")).isEqualTo(film.get("title"));
            });
    }

    @Test
    void aListOfParentsWithTheirStubsIsOneStatement() {
        var statements = new ArrayList<Query>();
        execute(recording(statements), "{ films { originalLanguage { label } originalOwner { owner } } }");

        assertThat(statements).as("the stubs are read off the parents' own rows").hasSize(1);
    }

    /** A language stub as the response carries it, either value possibly null. */
    private static Map<String, Object> stub(Integer languageId, String label) {
        var stub = new java.util.HashMap<String, Object>();
        stub.put("languageId", languageId);
        stub.put("label", label);
        return stub;
    }

    private static Map<String, Object> execute(DSLContext dsl, String query) {
        ExecutionResult result = GRAPHQL.execute(Graphitron.newExecutionInput(dsl).query(query).build());
        assertThat(result.getErrors()).as(query).isEmpty();
        return result.getData();
    }

    /** A context over the shared database keeping every statement it runs. */
    private static DSLContext recording(List<Query> statements) {
        return TestDatabase.dsl().configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    statements.add(ctx.query());
                }
            }))
            .dsl();
    }
}
