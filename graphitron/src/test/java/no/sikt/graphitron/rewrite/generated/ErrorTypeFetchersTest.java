package no.sikt.graphitron.rewrite.generated;

import graphql.GraphQLContext;
import graphql.GraphqlErrorBuilder;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.generated.facts.error_field_read.fetchers.FilmInvalidFetchers;
import no.sikt.graphitron.generated.facts.error_field_read.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.services.FilmLookupInvalidIdException;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generated fetchers of the fact scenario {@code error-field-read.graphqls}'s {@code @error} type,
 * called on an error directly: each field's answer, and the named read agreeing with the fetcher.
 */
@PipelineTier
class ErrorTypeFetchersTest {

    private static final FilmLookupInvalidIdException INVALID = new FilmLookupInvalidIdException("invalid id: -7", -7);

    @Test
    void anExtraFieldIsTheErrorsPropertyByTheNameItReadsBy() throws Exception {
        assertThat(FilmInvalidFetchers.attempted(env(INVALID))).isEqualTo(-7);
        assertThat(FilmInvalidFetchers.attemptedOf(INVALID, env(null))).isEqualTo(-7);
        assertThat(FilmInvalidFetchers.localizedMessage(env(INVALID))).isEqualTo("invalid id: -7");
    }

    @Test
    void aNodeIdIsThePropertyEncodedAndAnAbsentKeyIsNoId() throws Exception {
        assertThat(FilmInvalidFetchers.attemptedFilm(env(INVALID))).isEqualTo(NodeIdEncoder.encodeFilm(-7));
        assertThat(FilmInvalidFetchers.attemptedFilm(env(new FilmLookupInvalidIdException("id is null")))).isNull();
    }

    @Test
    void thePathIsTheHoldersUnlessAGraphQLErrorCarriesItsOwn() {
        assertThat(FilmInvalidFetchers.path(env(INVALID))).isEqualTo(List.of("filmLookup"));
        assertThat(FilmInvalidFetchers.path(env(GraphqlErrorBuilder.newError().message("m").build())))
            .isEqualTo(List.of("filmLookup"));
        assertThat(FilmInvalidFetchers.path(env(GraphqlErrorBuilder.newError().message("m")
            .path(List.of("in", "title")).build()))).isEqualTo(List.of("in", "title"));
    }

    @Test
    void theMessageIsTheErrorsOwnWhereNoHandlerStatesAnother() {
        assertThat(FilmInvalidFetchers.message(env(INVALID))).isEqualTo("invalid id: -7");
        assertThat(FilmInvalidFetchers.message(env(GraphqlErrorBuilder.newError().message("m").build()))).isEqualTo("m");
        assertThat(FilmInvalidFetchers.message(env("no error"))).isNull();
    }

    /** The environment of a field of {@code source}, an element of {@code filmLookup}'s errors list. */
    private static DataFetchingEnvironment env(Object source) {
        var holder = step(ResultPath.rootPath().segment("filmLookup"), null);
        var errors = step(holder.getPath().segment("errors"), holder);
        var element = step(errors.getPath().segment(0), errors);
        var field = step(element.getPath().segment("field"), element);
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(source)
            .graphQLContext(GraphQLContext.newContext().build())
            .executionStepInfo(field)
            .build();
    }

    private static ExecutionStepInfo step(ResultPath path, ExecutionStepInfo parent) {
        return ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).path(path).parentInfo(parent).build();
    }
}
