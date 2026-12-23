package no.sikt.graphitron.rewrite.generated;

import graphql.GraphQLContext;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.BareFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.BlankFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.CatchallFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.DataAccessFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.DeepSqlFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.MixedFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.OverflowFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.fetchers.OwnFetchers;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.schema.ErrorMappings;
import no.sikt.graphitron.generated.facts.error_handler_dispatch_order.schema.ErrorRouter;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.exception.DataAccessException;
import org.jooq.exception.IntegrityConstraintViolationException;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dispatch order of the {@code scenarios/error-handler-dispatch-order} document, run on its
 * generated {@code ErrorRouter}, {@code ErrorMappings} and {@code <ErrorType>Fetchers}: each case
 * claims a throw, then asks the container's type choice and the member's {@code messageOf} with the
 * same context, so dispatch and both readers are asserted together. A database error (by the class
 * of what was thrown) reaches the {@code DATABASE} handlers before the {@code GENERIC} ones, which
 * any other throw reaches alone, each kind in declared order; a {@code DATABASE} handler is offered
 * the first {@code SQLException} only.
 */
@UnitTier
class ErrorDispatchOrderTest {

    private final GraphQLContext context = GraphQLContext.newContext().build();
    private final DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
        .graphQLContext(context)
        .executionStepInfo(ExecutionStepInfo.newExecutionStepInfo()
            .type(Scalars.GraphQLString)
            .path(ResultPath.parse("/m"))
            .build())
        .build();

    private static SQLException overflow() {
        return new SQLException("numeric field overflow", "22003");
    }

    @Test
    void aDatabaseErrorAMatchingDatabaseHandlerTakes_aheadOfACatchAllDeclaredFirst_inAnotherType() {
        var driver = overflow();
        var thrown = new DataAccessException("SQL [update film set rental_rate = ?]", driver);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.CROSS_TYPE_PAYLOAD, env)).isSameAs(driver);
        assertThat(ErrorMappings.typeOfCrossTypeError(driver, context)).isEqualTo("Overflow");
        assertThat(OverflowFetchers.messageOf(driver, env)).isEqualTo("Rate too large.");
    }

    @Test
    void aDatabaseErrorAMatchingDatabaseHandlerTakes_aheadOfACatchAllDeclaredFirst_inTheSameType() {
        var driver = overflow();
        var thrown = new DataAccessException("SQL [update film set rental_rate = ?]", driver);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.WITHIN_TYPE_PAYLOAD, env)).isSameAs(driver);
        assertThat(ErrorMappings.typeOfWithinTypeError(driver, context)).isEqualTo("Mixed");
        assertThat(MixedFetchers.messageOf(driver, env)).isEqualTo("Mixed overflow.");
    }

    @Test
    void aServicesOwnExceptionAroundADatabaseError_isOfferedToGenericHandlersOnly() {
        var own = new IllegalStateException("the contract was broken",
            new DataAccessException("SQL [insert]", new SQLException("duplicate key", "23505")));

        assertThat(ErrorRouter.claim(own, ErrorMappings.OWN_PAYLOAD, env))
            .as("the GENERIC handler for it, behind a bare DATABASE handler declared first").isSameAs(own);
        assertThat(ErrorMappings.typeOfOwnError(own, context)).isEqualTo("Own");
        assertThat(OwnFetchers.messageOf(own, env)).isEqualTo("the contract was broken");

        assertThat(ErrorRouter.claim(own, ErrorMappings.BARE_ONLY_PAYLOAD, env))
            .as("no GENERIC handler takes it, and the DATABASE one is not offered it").isNull();
    }

    @Test
    void aDatabaseErrorNoDatabaseHandlerMatches_isTakenByAGenericHandler() {
        var thrown = new DataAccessException("SQL [insert]", new SQLException("duplicate key", "23505"));

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.FALLBACK_PAYLOAD, env)).isSameAs(thrown);
        assertThat(ErrorMappings.typeOfFallbackError(thrown, context)).isEqualTo("DataAccess");
        assertThat(DataAccessFetchers.messageOf(thrown, env)).isEqualTo("Data access failed.");
    }

    @Test
    void aDataAccessExceptionSubclassWithNoDriverException_isTakenByAGenericHandler() {
        var domain = new IntegrityConstraintViolationException("the value is not valid here");

        assertThat(ErrorRouter.claim(domain, ErrorMappings.FALLBACK_PAYLOAD, env)).isSameAs(domain);
        assertThat(ErrorMappings.typeOfFallbackError(domain, context)).isEqualTo("DataAccess");
    }

    @Test
    void aDatabaseHandlerIsOfferedTheFirstSqlExceptionOnly() {
        var deeper = new SQLException("deeper", "40001");
        var first = new SQLException("first", "23505", deeper);
        var thrown = new DataAccessException("SQL [update]", first);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.TWO_SQL_PAYLOAD, env))
            .as("the handler declared after, matching the first, ahead of one declared first matching the deeper")
            .isSameAs(first);
        assertThat(ErrorMappings.typeOfTwoSqlError(first, context)).isEqualTo("Shallow");
    }

    @Test
    void aGenericHandlerTakesTheDeeperSqlExceptionTheDatabaseHandlersPassed_andBothReadersAnswerIt() {
        var deeper = new SQLException("deeper", "40001");
        var first = new SQLException("first", "23505", deeper);
        var thrown = new DataAccessException("SQL [update]", first);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.DEEP_OR_SQL_PAYLOAD, env)).isSameAs(deeper);
        assertThat(ErrorMappings.typeOfDeepOrSqlError(deeper, context)).isEqualTo("DeepSql");
        assertThat(DeepSqlFetchers.messageOf(deeper, env)).isEqualTo("Deep SQL.");
    }

    @Test
    void aBareSqlExceptionIsADatabaseError() {
        var bare = overflow();

        assertThat(ErrorRouter.claim(bare, ErrorMappings.BARE_SQL_PAYLOAD, env))
            .as("the DATABASE handler, ahead of a GENERIC handler on Exception declared first").isSameAs(bare);
        assertThat(ErrorMappings.typeOfBareSqlError(bare, context)).isEqualTo("Overflow");

        var unmatched = new SQLException("duplicate key", "23505");
        assertThat(ErrorRouter.claim(unmatched, ErrorMappings.SQL_GENERIC_PAYLOAD, env)).isSameAs(unmatched);
        assertThat(ErrorMappings.typeOfSqlGenericError(unmatched, context)).isEqualTo("SqlGeneric");
    }

    @Test
    void divergenceA_anExceptionInsideAWrapperNoHandlerNames_isClaimed_andDivergenceC_itsOwnMessageIsRead() {
        var inner = new IllegalStateException("inner text");
        var thrown = new RuntimeException("wrapper text", inner);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.OWN_PAYLOAD, env)).isSameAs(inner);
        assertThat(ErrorMappings.typeOfOwnError(inner, context)).isEqualTo("Own");
        assertThat(OwnFetchers.messageOf(inner, env)).isEqualTo("inner text");
    }

    @Test
    void divergenceC_aDatabaseHandlerWithoutDescription_readsTheDriversMessage() {
        var driver = new SQLException("the driver's text", "23505");
        var thrown = new DataAccessException("SQL [insert into film values (?)]; the driver's text", driver);

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.OWN_PAYLOAD, env)).isSameAs(driver);
        assertThat(ErrorMappings.typeOfOwnError(driver, context)).isEqualTo("Bare");
        assertThat(BareFetchers.messageOf(driver, env)).isEqualTo("the driver's text");
    }

    @Test
    void divergenceE_theOuterExceptionIsFoundPastEveryAsyncWrapper() {
        var driver = overflow();
        var database = new CompletionException(new ExecutionException(new DataAccessException("SQL", driver)));
        assertThat(ErrorRouter.claim(database, ErrorMappings.CROSS_TYPE_PAYLOAD, env)).isSameAs(driver);
        assertThat(ErrorMappings.typeOfCrossTypeError(driver, context)).isEqualTo("Overflow");

        var inner = new IllegalStateException("the author's own");
        var other = new CompletionException(new ExecutionException(inner));
        assertThat(ErrorRouter.claim(other, ErrorMappings.CROSS_TYPE_PAYLOAD, env))
            .as("a catch-all on RuntimeException claims what the wrappers hold, never a wrapper").isSameAs(inner);

        var onlyWrappers = new ExecutionException("only wrappers", null);
        assertThat(ErrorRouter.claim(new CompletionException(onlyWrappers), ErrorMappings.BARE_SQL_PAYLOAD, env))
            .as("a chain of nothing but wrappers is dispatched by the innermost").isSameAs(onlyWrappers);
        assertThat(ErrorMappings.typeOfBareSqlError(onlyWrappers, context)).isEqualTo("AnyException");
    }

    @Test
    void divergenceF_aDatabaseHandlersMatchesReadsANonJooqLinkAboveTheDriversException() {
        var driver = overflow();
        var thrown = new DataAccessException("SQL [update film]",
            new RuntimeException("check on rental_rate failed", driver));

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.MATCH_PAYLOAD, env)).isSameAs(driver);
        assertThat(ErrorMappings.typeOfMatchError(driver, context)).isEqualTo("RateMatch");
    }

    @Test
    void oneExceptionClaimedForTwoContainers_answersTheMemberDispatchChoseInEach() {
        var shared = new IllegalStateException("shared failure");

        assertThat(ErrorRouter.claim(shared, ErrorMappings.ALONE_PAYLOAD, env)).isSameAs(shared);
        assertThat(ErrorRouter.claim(shared, ErrorMappings.PREFER_OWN_PAYLOAD, env)).isSameAs(shared);

        assertThat(ErrorMappings.typeOfAloneError(shared, context)).isEqualTo("Catchall");
        assertThat(ErrorMappings.typeOfPreferOwnError(shared, context)).isEqualTo("Own");
        assertThat(CatchallFetchers.messageOf(shared, env)).isEqualTo("Catch-all.");
        assertThat(OwnFetchers.messageOf(shared, env)).isEqualTo("shared failure");
    }

    @Test
    void aBlankDescriptionReadsTheExceptionsOwnMessage() {
        var thrown = new UnsupportedOperationException("not supported here");

        assertThat(ErrorRouter.claim(thrown, ErrorMappings.BLANK_PAYLOAD, env)).isSameAs(thrown);
        assertThat(BlankFetchers.messageOf(thrown, env)).isEqualTo("not supported here");
    }

    @Test
    void aSourceNoHandlerClaimed_andANullContext() {
        var violation = GraphqlErrorBuilder.newError().message("must not be blank").build();
        assertThat(ErrorMappings.typeOfWithinTypeError(violation, context)).isEqualTo("Mixed");
        assertThat(ErrorMappings.typeOfWithinTypeError(violation, null)).isEqualTo("Mixed");
        assertThat(MixedFetchers.messageOf(violation, env)).isEqualTo("must not be blank");

        var unclaimed = new IllegalStateException("never claimed");
        assertThat(ErrorMappings.typeOfWithinTypeError(unclaimed, context)).isNull();
        assertThat(MixedFetchers.messageOf(unclaimed, env)).isEqualTo("never claimed");

        var claimed = overflow();
        ErrorRouter.claim(new DataAccessException("SQL", claimed), ErrorMappings.WITHIN_TYPE_PAYLOAD, env);
        assertThat(ErrorMappings.typeOfWithinTypeError(claimed, null)).isNull();
    }
}
