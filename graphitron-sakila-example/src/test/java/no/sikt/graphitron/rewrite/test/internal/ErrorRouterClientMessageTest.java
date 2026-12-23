package no.sikt.graphitron.rewrite.test.internal;

import graphql.GraphQLContext;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.MergedField;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.generated.fetchers.FilmLookupNotFoundFetchers;
import no.sikt.graphitron.generated.schema.ErrorRouter;
import no.sikt.graphitron.generated.schema.FetcherErrorResponse;
import no.sikt.graphitron.rewrite.test.querydb.ErrorRouterLog;
import no.sikt.graphitron.rewrite.test.services.FilmLookupNotFoundException;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Direct coverage for {@link ErrorRouter#clientMessage}, the one method every caught exception's
 * {@code message:} passes through: an exception with no message ({@code getMessage()} is
 * {@code null}) and no {@code description:} on its handler reads "An error occurred." rather than
 * a null into the {@code String!} slot, and a configured {@link FetcherErrorResponse} is handed
 * that text, never {@code null}. Called with hand-built exceptions and environments; that a
 * claimed exception's entry reaches the response at all is covered at the request level.
 */
@UnitTier
class ErrorRouterClientMessageTest {

    private static final String NO_MESSAGE = "An error occurred.";

    private static final ErrorRouter.Handlers CLAIMING = new ErrorRouter.Handlers("FilmLookupNotFound",
        new ErrorRouter.Mapping[0], new ErrorRouter.Mapping[] {
            new ErrorRouter.ExceptionMapping("FilmLookupNotFound", FilmLookupNotFoundException.class, null, null)
        });

    @Test
    void aClaimedExceptionWithNoMessage_readsTheFixedText_throughTheErrorTypesMessageField() {
        assertThat(FilmLookupNotFoundFetchers.messageOf(new FilmLookupNotFoundException(null), environment()))
            .isEqualTo(NO_MESSAGE);
    }

    @Test
    void noHook_aNullDefault_answersTheFixedText() {
        assertThat(ErrorRouter.clientMessage(new FilmLookupNotFoundException(null), null, environment()))
            .isEqualTo(NO_MESSAGE);
    }

    @Test
    void noHook_aMessageAndAnEmptyString_comeBackAsTheyAre() {
        assertThat(ErrorRouter.clientMessage(new FilmLookupNotFoundException("gone"), "gone", environment()))
            .isEqualTo("gone");
        assertThat(ErrorRouter.clientMessage(new FilmLookupNotFoundException(""), "", environment()))
            .as("only null counts as no message")
            .isEqualTo("");
    }

    @Test
    void aHookThatReturnsTheDefault_isHandedTheFixedText_andNothingIsLogged() {
        var reference = UUID.randomUUID().toString();
        var handed = new ArrayList<String>();
        var hook = new Hook(reference) {
            @Override
            public String matchedMessage(Throwable source, String defaultMessage, String ref,
                                         DataFetchingEnvironment env) {
                handed.add(defaultMessage);
                return defaultMessage;
            }
        };

        try (var log = ErrorRouterLog.capture()) {
            assertThat(claimedMessage(hook)).isEqualTo(NO_MESSAGE);
            assertThat(handed).containsExactly(NO_MESSAGE);
            assertThat(log.errorsMentioning(reference)).isEmpty();
        }
    }

    @Test
    void aHookThatAppendsToTheDefault_answersTheTextWithItsAddition_andNothingIsLogged() {
        var reference = UUID.randomUUID().toString();
        var hook = new Hook(reference) {
            @Override
            public String matchedMessage(Throwable source, String defaultMessage, String ref,
                                         DataFetchingEnvironment env) {
                return defaultMessage + " Referanse: " + ref;
            }
        };

        try (var log = ErrorRouterLog.capture()) {
            assertThat(claimedMessage(hook)).isEqualTo(NO_MESSAGE + " Referanse: " + reference);
            assertThat(log.errorsMentioning(reference)).isEmpty();
        }
    }

    @Test
    void aHookThatAnswersNull_overAnExceptionWithNoMessage_fallsBackToTheFixedText() {
        var reference = UUID.randomUUID().toString();
        var hook = new Hook(reference) {
            @Override
            public String matchedMessage(Throwable source, String defaultMessage, String ref,
                                         DataFetchingEnvironment env) {
                return null;
            }
        };

        try (var log = ErrorRouterLog.capture()) {
            assertThat(claimedMessage(hook)).isEqualTo(NO_MESSAGE);
            assertThat(log.errorsMentioning(reference)).hasSize(1);
        }
    }

    @Test
    void aHookThatThrows_overAnExceptionWithNoMessage_fallsBackToTheFixedText() {
        var reference = UUID.randomUUID().toString();
        var hook = new Hook(reference) {
            @Override
            public String matchedMessage(Throwable source, String defaultMessage, String ref,
                                         DataFetchingEnvironment env) {
                throw new IllegalStateException("hook failure");
            }
        };

        try (var log = ErrorRouterLog.capture()) {
            assertThat(claimedMessage(hook)).isEqualTo(NO_MESSAGE);
            assertThat(log.errorsMentioning(reference)).hasSize(1);
        }
    }

    /** Claims an exception with no message under {@code hook}, then reads its {@code message:}. */
    private static String claimedMessage(FetcherErrorResponse hook) {
        var env = environment(hook);
        var thrown = new FilmLookupNotFoundException(null);
        assertThat(ErrorRouter.claim(thrown, CLAIMING, env)).isSameAs(thrown);
        return ErrorRouter.clientMessage(thrown, thrown.getMessage(), env);
    }

    /** A response that mints a reference only this test knows, so its log lines are its own. */
    private static class Hook implements FetcherErrorResponse {
        private final String reference;

        Hook(String reference) {
            this.reference = reference;
        }

        @Override
        public String reference(Throwable thrown, DataFetchingEnvironment env) {
            return reference;
        }
    }

    private static DataFetchingEnvironment environment(FetcherErrorResponse response) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment(environment())
            .graphQLContext(GraphQLContext.newContext().of(FetcherErrorResponse.class, response).build())
            .build();
    }

    private static DataFetchingEnvironment environment() {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .mergedField(MergedField.newMergedField(Field.newField("filmLookup").build()).build())
            .graphQLContext(GraphQLContext.newContext().build())
            .executionStepInfo(ExecutionStepInfo.newExecutionStepInfo()
                .type(Scalars.GraphQLString)
                .path(ResultPath.rootPath().segment("filmLookup"))
                .build())
            .build();
    }
}
