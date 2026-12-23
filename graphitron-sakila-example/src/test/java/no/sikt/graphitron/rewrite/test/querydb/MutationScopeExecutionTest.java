package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.execution.AsyncExecutionStrategy;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.schema.GraphitronConnectionInstrumentation;
import no.sikt.graphitron.generated.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Execution-tier proof that every top-level mutation field on the owned-connection path runs its
 * write as one transaction, which commits as soon as the write is done, before the field's rows are
 * read back and its payload is read in a fresh transaction on the same connection, settled when the
 * next field starts or the operation completes. The fixtures are {@code MutationScopeService}'s {@code @service} mutations, which
 * write marker rows into {@code mutation_scope_marker} on the {@code DSLContext} graphitron hands
 * them and then end the ways a field can end; each test reads back, out of band, which markers
 * survived.
 *
 * <p>The contract pinned here: a field the client is told succeeded has committed, and a field
 * that failed before its write committed has written nothing, whether it threw, had its exception
 * claimed into an {@code @error} payload, left its transaction aborted by a statement it caught, or
 * failed at commit. A read that fails after the commit leaves the write and the field's value
 * standing, with the error at the read's path. Fields commit independently, in document order.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class MutationScopeExecutionTest {

    @AutoClose
    static DSLContext dsl;               // out-of-band, for assertions and cleanup
    static String jdbcUrl, jdbcUser, jdbcPassword;
    static final AtomicInteger CONNECTIONS_OPENED = new AtomicInteger();
    /** What every connection the runtime pinned was asked to do about transactions, in order. */
    static final List<String> CONNECTION_EVENTS = java.util.Collections.synchronizedList(new ArrayList<>());
    static DataSource pool;
    static GraphitronRuntime runtime;
    static GraphQL graphql;

    private final List<String> markers = new ArrayList<>();
    private final List<String> filmTitles = new ArrayList<>();

    @BeforeAll
    static void startDatabase() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();

        dsl = SakilaDatabase.dsl();
        pool = countingDataSource();
        runtime = Graphitron.runtime(SQLDialect.POSTGRES);
        graphql = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }


    @AfterEach
    void cleanUp() {
        dsl.deleteFrom(DSL.table("mutation_scope_deferred_child"))
            .where(DSL.field("marker", String.class).in(markers)).execute();
        dsl.deleteFrom(DSL.table("mutation_scope_marker"))
            .where(DSL.field("marker", String.class).in(markers)).execute();
        dsl.deleteFrom(DSL.table("film")).where(DSL.field("title", String.class).in(filmTitles)).execute();
        dsl.execute("delete from outbox where (type in ('MarkerOwnWritten', 'MarkerOwnThrown', 'MarkerOwnFailed',"
            + " 'ScopeMarkerInserted', 'ScopeMarkerFailed', 'ScopeMarkerPayloadInserted', 'ScopeMarkerPayloadFailed')"
            + " or type like 'Mutation.outboxService%')"
            + " and payload ->> 'marker' like 'MUTATION-SCOPE-%'");
    }

    // ===== a field's writes stand or fall together =====

    @Test
    void aThrowingServiceField_rollsBackBothItsWrites_whileTheFieldBeforeItCommits() {
        String good = marker(), bad = marker();

        ExecutionResult result = execute("""
            mutation {
                good: scopeWriteOne(marker: "%s")
                bad: scopeWriteTwiceThenThrow(marker: "%s")
            }
            """.formatted(good, bad));

        assertThat(errorPaths(result)).containsExactly(List.of("bad"));
        assertThat(rows(good)).as("the successful field committed").isEqualTo(1);
        assertThat(rows(bad))
            .as("both writes, made in what the service saw as autocommit, rolled back with the field")
            .isZero();
    }

    @Test
    void aClaimedException_answersItsPayload_andStillRollsBackTheFieldsWrites() {
        String refused = marker();

        ExecutionResult result = execute("""
            mutation {
                refused: scopeWriteTwiceThenRefuse(marker: "%s") { marker errors { __typename } }
            }
            """.formatted(refused));

        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> payload = (Map<String, Object>) data(result).get("refused");
        assertThat((List<Map<String, Object>>) payload.get("errors"))
            .extracting(e -> e.get("__typename"))
            .as("the @error channel turned the exception into business data")
            .containsExactly("MutationScopeRefused");
        assertThat(rows(refused)).as("a claimed exception still fails the field").isZero();
    }

    // ===== a transaction opened inside the field is a savepoint in it =====

    @Test
    void aNestedScopeThatSucceeds_isOneSavepoint_andTheFieldCommitsItsWriteOnce_withNoWarning() {
        String marker = marker();
        CONNECTION_EVENTS.clear();

        Captured run = warningsDuring(() -> execute("mutation { n: scopeNestedSucceeds(marker: \"%s\") }".formatted(marker)));

        assertThat(run.result().getErrors()).isEmpty();
        assertThat(data(run.result()).get("n")).isEqualTo(marker);
        assertThat(rows(marker)).as("both writes committed with the field").isEqualTo(2);
        assertThat(CONNECTION_EVENTS)
            .as("the nested scope took one savepoint and released it, the write committed once, and"
                + " the read transaction after it ended at settle")
            .containsSubsequence("setAutoCommit:false", "setSavepoint", "releaseSavepoint", "commit", "commit")
            .filteredOn("commit"::equals).hasSize(2);
        assertThat(run.warnings()).as("a nested transaction is not warned about").isEmpty();
    }

    @Test
    void aNestedFailure_caughtByTheService_rollsBackOnlyTheNestedWrites_andTheFieldSucceeds() {
        String caught = marker(), next = marker();
        CONNECTION_EVENTS.clear();

        ExecutionResult result = execute("""
            mutation {
                n: scopeNestedFailsCaught(marker: "%s")
                next: scopeWriteOne(marker: "%s")
            }
            """.formatted(caught, next));

        assertThat(result.getErrors()).isEmpty();
        assertThat(data(result).get("n")).isEqualTo(caught);
        assertThat(rows(caught))
            .as("the rows before and after the nested scope committed; the nested scope's own did not")
            .isEqualTo(2);
        assertThat(CONNECTION_EVENTS).containsSubsequence("setSavepoint", "rollbackToSavepoint", "commit");
        assertThat(rows(next)).as("the next field ran and committed").isEqualTo(1);
    }

    @Test
    void aNestedSqlFailure_caughtByTheService_leavesTheTransactionUsable_andTheFieldSucceeds() {
        String marker = marker();

        ExecutionResult result = execute(
            "mutation { n: scopeNestedSqlFailCaught(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors())
            .as("on PostgreSQL the rollback to the savepoint clears the aborted statement")
            .isEmpty();
        assertThat(data(result).get("n")).isEqualTo(marker);
        assertThat(rows(marker)).as("both writes outside the nested scope committed").isEqualTo(2);
    }

    @Test
    void aNestedFailure_notCaught_failsTheFieldWithTheRoutersErrorOnly_andRollsItBack() {
        String marker = marker();

        ExecutionResult result = execute(
            "mutation { n: scopeNestedFailsUncaught(marker: \"%s\") }".formatted(marker));

        assertThat(data(result).get("n")).isNull();
        assertThat(result.getErrors()).as("the router's error, and no other").singleElement()
            .satisfies(e -> assertThat(e.getMessage()).startsWith("An error occurred. Reference: "));
        assertThat(rows(marker)).as("the exception left the field, so the field rolled back").isZero();
    }

    @Test
    void aGeneratedMutationThatFails_answersWithTheRoutersErrorOnly_noNamedNestedFailure() {
        String title = "MUTATION-SCOPE-" + UUID.randomUUID();
        filmTitles.add(title);
        CONNECTION_EVENTS.clear();

        ExecutionResult result = execute(
            "mutation { c: createFilm(in: { title: \"%s\", languageId: 999 }) { filmId } }".formatted(title));

        assertThat(data(result).get("c")).isNull();
        assertThat(result.getErrors()).as("graphitron's own write failing reports the router's error, once").hasSize(1);
        assertThat(CONNECTION_EVENTS).as("graphitron's own write takes no savepoint").doesNotContain("setSavepoint");
    }

    @Test
    void aQueryServiceThatOpensATransaction_nestsWithASavepoint_andCommitsPastACaughtNestedFailure() {
        CONNECTION_EVENTS.clear();

        ExecutionResult result = graphql.execute(ownedInput(
            "{ scopeQueryNestedCaught(marker: \"q\") }").build());

        assertThat(result.getErrors()).isEmpty();
        assertThat(data(result).get("scopeQueryNestedCaught")).isEqualTo("q");
        assertThat(CONNECTION_EVENTS).containsSubsequence("setSavepoint", "rollbackToSavepoint", "commit");
    }

    // ===== the value a rolled-back field shows =====

    @Test
    void aServiceFieldWhosePayloadFailsAfterItsWriteCommitted_keepsItsValue_andItsWrite() {
        String marker = marker();

        ExecutionResult result = execute(
            "mutation { w: scopeWriteThenFailingPayload(marker: \"%s\") { marker failing } }".formatted(marker));

        assertThat(errorPaths(result)).containsExactly(List.of("w", "failing"));
        assertThat((Map<String, Object>) data(result).get("w"))
            .as("the write committed before the payload was read, so the value stands beside the error")
            .containsEntry("marker", marker)
            .containsEntry("failing", null);
        assertThat(rows(marker)).isEqualTo(1);
    }

    // ===== an INSERT commits before its rows are read back =====

    @Test
    void anInsertWhosePayloadReadFails_keepsItsRowValueAndSuccessMessage_andWritesNoFailureMessage() {
        String marker = marker();

        ExecutionResult result = execute(
            "mutation { w: scopeInsertMarker(in: { marker: \"%s\" }) { marker failing } }".formatted(marker));

        assertThat(errorPaths(result)).as("the error stands at the child that failed").containsExactly(List.of("w", "failing"));
        assertThat((Map<String, Object>) data(result).get("w"))
            .as("the field is not nulled: its write committed")
            .containsEntry("marker", marker)
            .containsEntry("failing", null);
        assertThat(rows(marker)).as("the row persists").isEqualTo(1);
        assertThat(messages("ScopeMarkerInserted", marker)).as("the success message committed with it").isEqualTo(1);
        assertThat(messages("ScopeMarkerFailed", marker)).as("a read after the commit writes no failure message").isZero();
    }

    @Test
    void anInsertWhosePayloadReadFails_underAnErrorChannel_isNotClaimed() {
        String marker = marker();

        ExecutionResult result = execute("""
            mutation { w: scopeInsertMarkerPayload(in: { marker: "%s" }) {
                marker { marker failing } errors { __typename } } }
            """.formatted(marker));

        assertThat(errorPaths(result)).as("a field error, not an errors entry")
            .containsExactly(List.of("w", "marker", "failing"));
        Map<String, Object> payload = (Map<String, Object>) data(result).get("w");
        assertThat(payload).as("no handler describes a write that stands").containsEntry("errors", null);
        assertThat((Map<String, Object>) payload.get("marker")).containsEntry("marker", marker);
        assertThat(rows(marker)).isEqualTo(1);
        assertThat(messages("ScopeMarkerPayloadInserted", marker)).isEqualTo(1);
        assertThat(messages("ScopeMarkerPayloadFailed", marker)).isZero();
    }

    @Test
    void underRollbackOnly_aLaterFieldSeesAnEarlierFieldsInsert_andNothingPersists() {
        GraphQL devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                runtime, GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        String marker = marker();
        CONNECTION_EVENTS.clear();

        ExecutionResult result = devEngine.execute(ownedInput("""
            mutation {
                a: scopeInsertMarker(in: { marker: "%s" }) { marker }
                b: scopeCountMarkers(marker: "%s")
            }
            """.formatted(marker, marker)).build());

        assertThat(result.getErrors()).isEmpty();
        assertThat((Map<String, Object>) data(result).get("a")).containsEntry("marker", marker);
        assertThat(data(result).get("b")).as("the first field's early commit released its savepoint").isEqualTo(1);
        assertThat(CONNECTION_EVENTS).as("nothing is committed").doesNotContain("commit");
        assertThat(rows(marker)).as("the operation transaction was discarded at release").isZero();
        assertThat(messages("ScopeMarkerInserted", marker)).isZero();
    }

    @Test
    void theSamePayload_withoutTheFailingSelection_commitsAndAnswersWithoutError() {
        String marker = marker();

        ExecutionResult result = execute(
            "mutation { w: scopeWriteThenFailingPayload(marker: \"%s\") { marker } }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat((Map<String, Object>) data(result).get("w")).containsEntry("marker", marker);
        assertThat(rows(marker)).isEqualTo(1);
    }

    private static final org.jboss.logmanager.formatters.PatternFormatter MESSAGE_ONLY =
        new org.jboss.logmanager.formatters.PatternFormatter("%s");

    // ===== every place graphitron opens its own scope, inside a field =====

    /**
     * One mutation per site that renders a generated transaction: the re-select arm, the bulk loop,
     * the ID-returning arm, the {@code @outbox} write, and the two routine writes. Each runs inside
     * the field's transaction without a savepoint or a warning, and the write commits once, before its reads.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"reSelect", "bulkLoop", "idReturning", "outbox", "routineChain", "routineCarrier"})
    void aGeneratedWrite_insideTheFieldTakesNoSavepoint_andCommitsBeforeItsReads(String site) {
        String title = "MUTATION-SCOPE-" + UUID.randomUUID();
        filmTitles.add(title);
        String document = switch (site) {
            case "reSelect" -> "mutation { w: createFilm(in: { title: \"%s\", languageId: 1 }) { filmId } }"
                .formatted(title);
            case "bulkLoop" -> "mutation { w: createFilms(in: [{ title: \"%s\", languageId: 1 }]) { filmId } }"
                .formatted(title);
            case "idReturning" -> {
                int filmId = dsl.insertInto(DSL.table("film"), DSL.field("title"), DSL.field("language_id"))
                    .values(title, 1).returningResult(DSL.field("film_id", Integer.class))
                    .fetchOne(0, Integer.class);
                yield "mutation { w: deleteFilms(in: [{ filmId: %d }]) }".formatted(filmId);
            }
            case "outbox" -> "mutation { w: createFilmOutbox(in: { title: \"%s\", languageId: 1 }) { filmId } }"
                .formatted(title);
            case "routineChain" -> "mutation { w: rentFilm(inventoryId: 2, customerId: %d) { rentalId } }".formatted(RENTER);
            case "routineCarrier" -> "mutation { w: rentFilmPayload(inventoryId: 2, customerId: %d) {".formatted(RENTER)
                + " rental { rentalId } errors { __typename } } }";
            default -> throw new IllegalArgumentException(site);
        };
        CONNECTION_EVENTS.clear();
        ExecutionResult result = null;
        List<String> warnings;
        try {
            var captured = warningsDuring(() -> execute(document));
            result = captured.result();
            warnings = captured.warnings();

            assertThat(result.getErrors()).as(site).isEmpty();
            assertThat(CONNECTION_EVENTS).as(site + ": graphitron's own write takes no savepoint")
                .doesNotContain("setSavepoint")
                .filteredOn("commit"::equals)
                .as(site + ": the write's commit as soon as it is done, then its reads' at the field's settle")
                .hasSize(2);
            assertThat(warnings).as(site + ": graphitron's own write draws no warning").isEmpty();
        } finally {
            for (var rentalId : rentalIdsOf(result)) {
                dsl.deleteFrom(DSL.table("rental")).where(DSL.field("rental_id", Integer.class).eq(rentalId)).execute();
            }
            dsl.execute("delete from outbox where payload ->> 'requested' = ?", title);
        }
    }

    @Test
    void aGeneratedWriteWhoseFailureAnErrorChannelClaims_keepsItsPayload_andAddsNoNestedFailureReport() {
        String title = "MUTATION-SCOPE-" + UUID.randomUUID();
        filmTitles.add(title);
        CONNECTION_EVENTS.clear();

        ExecutionResult result = execute("""
            mutation {
                c: createFilmWithErrors(in: { title: "%s", languageId: 999 }) {
                    film { title }
                    errors { __typename }
                }
            }
            """.formatted(title));

        assertThat(result.getErrors())
            .as("the claimed failure is business data: no top-level error")
            .isEmpty();
        Map<String, Object> payload = (Map<String, Object>) data(result).get("c");
        assertThat(payload).containsEntry("film", null);
        assertThat((List<Map<String, Object>>) payload.get("errors")).hasSize(1);
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title").eq(title)))
            .as("the field still rolled back").isZero();
        assertThat(CONNECTION_EVENTS).doesNotContain("setSavepoint", "commit");
    }

    private record Captured(ExecutionResult result, List<String> warnings) {}

    /** Runs {@code body}, collecting what the carrier logs at WARN or above meanwhile. */
    private Captured warningsDuring(java.util.function.Supplier<ExecutionResult> body) {
        return loggedDuring("no.sikt.graphitron.generated.schema.OwnedConnections",
            java.util.logging.Level.WARNING, body);
    }

    /** Runs {@code body}, collecting what the router logs at ERROR meanwhile. */
    private Captured errorsDuring(java.util.function.Supplier<ExecutionResult> body) {
        return loggedDuring("no.sikt.graphitron.generated.schema.ErrorRouter", java.util.logging.Level.SEVERE, body);
    }

    /** Runs {@code body}, collecting what {@code loggerName} logs at {@code least} or above meanwhile. */
    private Captured loggedDuring(String loggerName, java.util.logging.Level least,
                                  java.util.function.Supplier<ExecutionResult> body) {
        var logger = org.jboss.logmanager.Logger.getLogger(loggerName);
        var warnings = new java.util.concurrent.CopyOnWriteArrayList<String>();
        // The logger is the JVM's, and other classes run beside this one: their requests warn on
        // their own threads, while this one's runs to completion on the test's thread.
        long self = Thread.currentThread().threadId();
        var handler = new org.jboss.logmanager.ExtHandler() {
            @Override
            protected void doPublish(org.jboss.logmanager.ExtLogRecord record) {
                if (record.getLongThreadID() == self
                        && record.getLevel().intValue() >= least.intValue()) {
                    warnings.add(MESSAGE_ONLY.format(record));
                }
            }
        };
        logger.addHandler(handler);
        try {
            return new Captured(body.get(), List.copyOf(warnings));
        } finally {
            logger.removeHandler(handler);
        }
    }

    /**
     * The customer this class rents to, one no other class rents to: other classes commit rentals
     * beside this one, so a test's own are the rows above the highest id it saw, to this customer.
     * Elizabeth is inactive, which the routine does not check.
     */
    private static final int RENTER = 5;

    /**
     * The rentals a rent mutation's field {@code w} answered, the keys its cleanup deletes by: the
     * chained field answers a list of rentals, the carrier one rental under {@code rental}. Empty for
     * any other site, or when the field answered none.
     */
    private static List<Integer> rentalIdsOf(ExecutionResult result) {
        if (result == null || !(result.getData() instanceof Map<?, ?> data)) {
            return List.of();
        }
        Object w = data.get("w");
        List<?> rentals = w instanceof List<?> list ? list
            : w instanceof Map<?, ?> carrier && carrier.containsKey("rental") ? java.util.Collections.singletonList(carrier.get("rental"))
            : List.of();
        return rentals.stream()
            .filter(r -> r instanceof Map<?, ?> m && m.get("rentalId") instanceof Integer)
            .map(r -> (Integer) ((Map<?, ?>) r).get("rentalId"))
            .toList();
    }

    // ===== a field whose service owns its transactions =====

    @Test
    void aServiceControlledField_keepsWhatItsOwnTransactionCommitted_whenItFailsAfterwards() {
        String own = marker();

        Captured run = warningsDuring(() -> execute("""
            mutation { own: scopeServiceOwnThenThrow(marker: "%s") }
            """.formatted(own)));

        assertThat(errorPaths(run.result())).containsExactly(List.of("own"));
        assertThat(run.result().getErrors().getFirst().getMessage())
            .as("the client is told the service failed and nothing was rolled back")
            .startsWith("The service failed; graphitron rolled nothing back, so what it committed stands. ");
        assertThat(rows(own)).as("the service's own transaction committed as it left it").isEqualTo(1);
    }

    /** One operation failing a field whose service owns its transactions, then one in graphitron's. */
    private static final String SERVICE_THEN_OWN_FAILURE = """
        mutation {
            own: scopeServiceOwnThenThrow(marker: "%s")
            field: scopeWriteTwiceThenThrow(marker: "%s")
        }
        """;

    @Test
    void aResponseThatOverridesUnmatchedMessage_decidesTheWholeText_andCanAskWhetherTheFieldIsServiceControlled() {
        String own = marker(), field = marker();
        var response = new no.sikt.graphitron.generated.schema.FetcherErrorResponse() {
            @Override
            public String reference(Throwable thrown, graphql.schema.DataFetchingEnvironment env) {
                return "ref-" + env.getField().getName();
            }

            @Override
            public String unmatchedMessage(Throwable thrown, String reference,
                                           graphql.schema.DataFetchingEnvironment env) {
                return (no.sikt.graphitron.generated.schema.OwnedConnections.isServiceControlled(env)
                    ? "service " : "field ") + reference;
            }
        };
        var engine = runtime.withFetcherErrorResponse(response).newGraphQL(Graphitron.buildSchema(b -> {})).build();

        ExecutionResult result = engine.execute(ownedInput(SERVICE_THEN_OWN_FAILURE.formatted(own, field)).build());

        assertThat(result.getErrors()).extracting(GraphQLError::getMessage)
            .as("the override's answer is the whole message, with no notice in front of it")
            .containsExactly("service ref-scopeServiceOwnThenThrow", "field ref-scopeWriteTwiceThenThrow");
    }

    @Test
    void aResponseThatOverridesOnlyTheReference_keepsTheDefaultsNotice_onTheServiceControlledFieldAlone() {
        String own = marker(), field = marker();
        var response = new no.sikt.graphitron.generated.schema.FetcherErrorResponse() {
            @Override
            public String reference(Throwable thrown, graphql.schema.DataFetchingEnvironment env) {
                return "trace-" + env.getField().getName();
            }
        };
        var engine = runtime.withFetcherErrorResponse(response).newGraphQL(Graphitron.buildSchema(b -> {})).build();

        ExecutionResult result = engine.execute(ownedInput(SERVICE_THEN_OWN_FAILURE.formatted(own, field)).build());

        assertThat(result.getErrors()).extracting(GraphQLError::getMessage).containsExactly(
            "The service failed; graphitron rolled nothing back, so what it committed stands."
                + " An error occurred. Reference: trace-scopeServiceOwnThenThrow.",
            "An error occurred. Reference: trace-scopeWriteTwiceThenThrow.");
    }

    @Test
    void theDefaultLogLine_forAServiceControlledFieldsFailure_saysNothingWasRolledBack() {
        String own = marker(), field = marker();

        Captured run = errorsDuring(() -> execute(SERVICE_THEN_OWN_FAILURE.formatted(own, field)));

        assertThat(errorPaths(run.result())).containsExactly(List.of("own"), List.of("field"));
        assertThat(run.warnings()).as("one ERROR line per failure, the service-controlled field's first")
            .hasSize(2);
        assertThat(run.warnings().get(0))
            .startsWith("Unmatched exception in fetcher of a service-controlled field;"
                + " graphitron rolled nothing back; correlation id = ");
        assertThat(run.warnings().get(1))
            .startsWith("Unmatched exception in fetcher; correlation id = ")
            .doesNotContain("rolled nothing back");
    }

    @Test
    void aServiceControlledField_runsInAutocommit_soEveryWriteBeforeTheFailureStands() {
        String good = marker(), written = marker();

        ExecutionResult result = execute("""
            mutation {
                good: scopeWriteOne(marker: "%s")
                written: scopeServiceAutocommitThenThrow(marker: "%s")
            }
            """.formatted(good, written));

        assertThat(errorPaths(result)).containsExactly(List.of("written"));
        assertThat(rows(good)).as("the field before it still committed in its own transaction").isEqualTo(1);
        assertThat(rows(written)).as("both writes ran in autocommit, and nothing rolled them back").isEqualTo(2);
    }

    @Test
    void aServiceControlledField_thatSucceeds_commitsItsWrites() {
        String marker = marker();

        ExecutionResult result = execute("""
            mutation { ok: scopeServiceOwnSucceeds(marker: "%s") }
            """.formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(rows(marker)).isEqualTo(2);
    }

    @Test
    void aServiceControlledBatch_skipsTheItemWhoseNestedTransactionFails_andCommitsTheRest() {
        String first = marker(), failing = marker(), last = marker();

        ExecutionResult result = execute("""
            mutation { batch: scopeServiceBatch(markers: ["%s", "%s", "%s"], failing: "%s") }
            """.formatted(first, failing, last, failing));

        assertThat(result.getErrors()).isEmpty();
        assertThat((List<String>) data(result).get("batch")).as("the payload names the one failure")
            .containsExactly(failing);
        assertThat(rows(first)).as("the items around the failing one committed").isEqualTo(1);
        assertThat(rows(last)).isEqualTo(1);
        assertThat(rows(failing)).as("the failing item's write was rolled back to its savepoint").isZero();
    }

    @Test
    void underRollbackOnly_aServiceControlledFieldRunningFirst_savepointsItsOwnTransaction_andLeavesNothing() {
        GraphQL devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                runtime, GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        String own = marker(), after = marker();
        CONNECTION_EVENTS.clear();

        ExecutionResult result = devEngine.execute(ownedInput("""
            mutation {
                own: scopeServiceOwnSucceeds(marker: "%s")
                after: scopeWriteOne(marker: "%s")
            }
            """.formatted(own, after)).build());

        assertThat(result.getErrors()).isEmpty();
        assertThat(CONNECTION_EVENTS)
            .as("the service's own transaction is a savepoint inside the operation's, and nothing commits")
            .contains("setAutoCommit:false", "setSavepoint")
            .doesNotContain("commit");
        assertThat(rows(own)).as("the write outside its transaction and the one inside are both discarded")
            .isZero();
        assertThat(rows(after)).isZero();
    }

    // ===== @outbox on a field whose service owns its transactions =====
    //
    // Its success messages are written once the service returned a success, in a transaction of their
    // own on the field's connection, whatever the service committed in between.

    @Test
    void aServiceControlledField_writesItsSuccessMessageOnce_inATransactionOfItsOwn_afterItsService() {
        String marker = marker();

        ExecutionResult result = execute("mutation { outboxServiceCommitTwice(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        var rowTransactions = transactionIds("mutation_scope_marker", "marker = ?", marker);
        assertThat(rowTransactions).as("two transactions committed, a row in each").hasSize(2).doesNotHaveDuplicates();
        var messageTransactions = transactionIds("outbox",
            "type = 'Mutation.outboxServiceCommitTwice' and payload ->> 'marker' = ?", marker);
        assertThat(messageTransactions).as("one message").hasSize(1);
        assertThat(rowTransactions).as("in a transaction of its own").doesNotContainAnyElementsOf(messageTransactions);
        assertThat(rowTransactions).as("a build without <begin> writes no begin or continuation message in them")
            .allSatisfy(tx -> assertThat(dsl.fetchCount(dsl.selectFrom("outbox").where("xmin::text = ?", tx))).isZero());
    }

    @Test
    void aServiceThatCommittedNothing_stillGetsItsSuccessMessage() {
        String marker = marker();

        ExecutionResult result = execute("mutation { outboxServiceReadInATransaction(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(messages("Mutation.outboxServiceReadInATransaction", marker)).isEqualTo(1);
    }

    @Test
    void aTransactionTheServiceRollsBack_takesItsRowsWithIt_andTheSuccessMessageFollowsTheCall() {
        String marker = marker();

        ExecutionResult result = execute("mutation { outboxServiceRollBackItsOwn(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(rows(marker)).isZero();
        assertThat(messages("Mutation.outboxServiceRollBackItsOwn", marker)).isEqualTo(1);
    }

    @Test
    void aTransactionNestedInsideTheServicesOwn_isASavepoint_andTheMessageIsWrittenOnce() {
        String marker = marker();

        ExecutionResult result = execute("mutation { outboxServiceNested(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(rows(marker)).isEqualTo(2);
        assertThat(messages("Mutation.outboxServiceNested", marker)).isEqualTo(1);
    }

    @Test
    void aServiceControlledField_thatFailsAfterItsServiceCommitted_writesItsFailureMessageAlone() {
        String marker = marker();

        ExecutionResult result = execute("""
            mutation { outboxServiceOwnThenThrow(marker: "%s") }
            """.formatted(marker));

        assertThat(errorPaths(result)).containsExactly(List.of("outboxServiceOwnThenThrow"));
        assertThat(rows(marker)).as("what the service committed stands").isEqualTo(1);
        assertThat(messages("MarkerOwnThrown", marker))
            .as("it returned no success, so no success message is written").isZero();
        assertThat(messages("MarkerOwnFailed", marker))
            .as("and the field's failure is written after it, as on every field").isEqualTo(1);
    }

    @Test
    void aSuccessMessageTheOutboxRefuses_failsTheField_andWhatTheServiceCommittedStands() {
        // The outbox refuses a message whose title is this marker (outbox_refused_on_write in init.sql).
        String marker = "outbox-failure-refused-on-write";
        markers.add(marker);
        int before = rows(marker);

        ExecutionResult result = execute("mutation { outboxServiceMessageRefused(marker: \"%s\") }".formatted(marker));

        assertThat(errorPaths(result)).containsExactly(List.of("outboxServiceMessageRefused"));
        assertThat(rows(marker)).as("the service's own commit stands").isEqualTo(before + 1);
        assertThat(messages("Mutation.outboxServiceMessageRefused", marker)).isZero();
    }

    @Test
    void underRollbackOnly_aServiceControlledFieldsMessages_areDiscardedWithEverythingElse() {
        GraphQL devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                runtime, GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        String marker = marker();

        ExecutionResult result = devEngine.execute(ownedInput(
            "mutation { outboxServiceCommitTwice(marker: \"%s\") }".formatted(marker)).build());

        assertThat(result.getErrors()).isEmpty();
        assertThat(rows(marker)).isZero();
        assertThat(messages("Mutation.outboxServiceCommitTwice", marker)).isZero();
    }

    @Test
    void aWriteOutsideAnyTransaction_commitsOnItsOwn_andIsWarnedAboutOncePerCallingMethod() {
        String first = marker(), second = marker();

        Captured one = warningsDuring(() -> execute(
            "mutation { outboxServiceWriteOutside(marker: \"%s\") }".formatted(first)));
        Captured two = warningsDuring(() -> execute(
            "mutation { outboxServiceWriteOutside(marker: \"%s\") }".formatted(second)));

        assertThat(one.result().getErrors()).isEmpty();
        assertThat(two.result().getErrors()).isEmpty();
        assertThat(rows(first)).as("the write ran and committed on its own").isEqualTo(1);
        assertThat(rows(second)).isEqualTo(1);
        assertThat(messages("Mutation.outboxServiceWriteOutside", first)
            + messages("Mutation.outboxServiceWriteOutside", second))
            .as("the success messages follow each call all the same").isEqualTo(2);
        assertThat(one.warnings()).filteredOn(w -> w.contains("ran outside any transaction"))
            .singleElement().asString()
            .contains("MutationScopeService#writeOutsideATransactionForWarning")
            .contains("outboxServiceWriteOutside");
        assertThat(two.warnings()).as("once per calling method, not once per request")
            .noneMatch(w -> w.contains("ran outside any transaction"));
    }

    /** The transaction ids of {@code table}'s rows {@code where} picks, as text, sorted. */
    private List<String> transactionIds(String table, String where, String marker) {
        return dsl.fetch("select xmin::text as id from " + table + " where " + where, marker)
            .getValues("id", String.class).stream().sorted().toList();
    }

    private int messages(String type, String marker) {
        return dsl.fetchOne("select count(*) from outbox where type = ? and payload ->> 'marker' = ?", type, marker)
            .get(0, Integer.class);
    }

    // ===== what is not a mutation field transaction =====

    @Test
    void aQueryOperation_runsInAutocommit_neverOpeningATransaction() {
        CONNECTION_EVENTS.clear();

        ExecutionResult result = graphql.execute(ownedInput("{ sessionStores { storeId } }").build());

        assertThat(result.getErrors()).isEmpty();
        assertThat(CONNECTION_EVENTS)
            .as("no setAutoCommit(false) and no commit: reads stay in autocommit")
            .doesNotContain("setAutoCommit:false", "commit", "setSavepoint");
    }

    @Test
    void underRollbackOnly_eachFieldIsOneSavepoint_eachNestedScopeAnother_andNothingIsLeft() {
        GraphQL devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                runtime, GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        String one = marker(), nested = marker();
        CONNECTION_EVENTS.clear();

        ExecutionResult result = devEngine.execute(ownedInput("""
            mutation {
                a: scopeWriteOne(marker: "%s")
                b: scopeNestedSucceeds(marker: "%s")
            }
            """.formatted(one, nested)).build());

        assertThat(result.getErrors()).isEmpty();
        assertThat(CONNECTION_EVENTS.stream().filter("setSavepoint"::equals).count())
            .as("per field one savepoint for its write, released as it commits, and one for what it reads"
                + " after; and one for the nested scope inside the second")
            .isEqualTo(5);
        assertThat(CONNECTION_EVENTS).as("nothing is committed").doesNotContain("commit");
        assertThat(rows(one)).as("the operation transaction was discarded at release").isZero();
        assertThat(rows(nested)).isZero();
    }

    @Test
    void offTheOwnedPath_aFetcherThatThrows_answersAsItAlwaysDid_withAndWithoutAnErrorChannel() {
        GraphQL escapeHatch = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {})).build();
        String thrown = marker(), refused = marker();

        ExecutionResult unclaimed = escapeHatch.execute(Graphitron
            .newExecutionInput(dsl, "{\"sub\":\"test-user\"}", "test-user")
            .query("mutation { t: scopeWriteTwiceThenThrow(marker: \"%s\") }".formatted(thrown)).build());
        ExecutionResult claimed = escapeHatch.execute(Graphitron
            .newExecutionInput(dsl, "{\"sub\":\"test-user\"}", "test-user")
            .query("mutation { r: scopeWriteTwiceThenRefuse(marker: \"%s\") { errors { __typename } } }"
                .formatted(refused)).build());

        assertThat(errorPaths(unclaimed)).containsExactly(List.of("t"));
        assertThat(unclaimed.getErrors().get(0).getMessage()).startsWith("An error occurred. Reference: ");
        assertThat(claimed.getErrors()).isEmpty();
        assertThat((Map<String, Object>) data(claimed).get("r")).containsKey("errors");
    }

    @Test
    void onTheOwnedPath_aQueryThatFailsBeforeItAcquiresAConnection_answersAsItAlwaysDid() {
        int before = CONNECTIONS_OPENED.get();

        ExecutionResult result = graphql.execute(ownedInput(
            "{ scopeQueryFailsWithoutDatabase(marker: \"x\") }").build());

        assertThat(errorPaths(result)).containsExactly(List.of("scopeQueryFailsWithoutDatabase"));
        assertRedacted(result.getErrors().get(0));
        assertThat(CONNECTIONS_OPENED.get()).as("it never took a connection").isEqualTo(before);
    }

    // ===== a field reported as successful has committed =====

    @Test
    void aCaughtFailedStatement_failsTheField_whosePostgresTransactionWasAborted() {
        String caught = marker(), next = marker();

        ExecutionResult result = execute("""
            mutation {
                caught: scopeWriteThenCatchAFailedStatement(marker: "%s")
                next: scopeWriteOne(marker: "%s")
            }
            """.formatted(caught, next));

        assertThat(data(result).get("caught"))
            .as("the field returned normally, but the database discarded its transaction")
            .isNull();
        assertThat(errorPaths(result)).containsExactly(List.of("caught"));
        assertRedacted(result.getErrors().get(0));
        assertThat(rows(caught)).as("its write is gone").isZero();
        assertThat(data(result).get("next")).isEqualTo(next);
        assertThat(rows(next)).as("the next field ran and committed").isEqualTo(1);
    }

    @Test
    void aFailedCommit_failsTheField_andTheNextFieldStillCommits() {
        String orphan = marker(), next = marker();

        ExecutionResult result = execute("""
            mutation {
                orphan: scopeWriteADeferredOrphan(marker: "%s")
                next: scopeWriteOne(marker: "%s")
            }
            """.formatted(orphan, next));

        assertThat(data(result).get("orphan")).isNull();
        assertThat(errorPaths(result)).containsExactly(List.of("orphan"));
        assertRedacted(result.getErrors().get(0));
        assertThat(rows(orphan)).as("the deferred constraint failed the commit; nothing stayed").isZero();
        assertThat(rows(next)).isEqualTo(1);
    }

    @Test
    void aRefusedCommit_isClaimedByTheDatabaseMember_aheadOfACatchAllDeclaredFirst() {
        String orphan = marker(), next = marker();

        ExecutionResult result = execute("""
            mutation {
                orphan: scopeInsertDeferredChild(in: { parentId: -1, marker: "%s" }) {
                    child { marker }
                    errors { __typename ... on ScopeWriteFailed { message } ... on ScopeParentMissing { message } }
                }
                next: scopeWriteOne(marker: "%s")
            }
            """.formatted(orphan, next));

        assertThat(result.getErrors()).as("claimed into the payload").isEmpty();
        Map<String, Object> payload = (Map<String, Object>) data(result).get("orphan");
        assertThat(payload).containsEntry("child", null);
        assertThat((List<Map<String, Object>>) payload.get("errors")).singleElement()
            .satisfies(error -> {
                assertThat(error).containsEntry("__typename", "ScopeParentMissing");
                assertThat((String) error.get("message")).as("PostgreSQL's refusal, not jOOQ's wrapper around it")
                    .contains("mutation_scope_deferred_child_parent_id_fkey");
            });
        assertThat(deferredChildren(orphan)).as("nothing the refused commit wrote stayed").isZero();
        assertThat(rows(next)).as("the next field ran and committed").isEqualTo(1);
    }

    @Test
    void aRefusedCommit_isClaimedByACatchAllOnRuntimeException_whereNoDatabaseHandlerIsDeclared() {
        String orphan = marker();

        ExecutionResult result = execute("""
            mutation {
                orphan: scopeInsertDeferredChildCatchAll(in: { parentId: -1, marker: "%s" }) {
                    child { marker }
                    errors { __typename message }
                }
            }
            """.formatted(orphan));

        assertThat(result.getErrors()).as("claimed into the payload").isEmpty();
        Map<String, Object> payload = (Map<String, Object>) data(result).get("orphan");
        assertThat(payload).containsEntry("child", null);
        assertThat((List<Map<String, Object>>) payload.get("errors")).singleElement()
            .satisfies(error -> assertThat(error)
                .containsEntry("__typename", "ScopeWriteFailed")
                .as("the refusal in the shape it has on a transaction the consumer owns")
                .containsEntry("message", "Could not commit transaction"));
        assertThat(deferredChildren(orphan)).isZero();
    }

    @Test
    void aFailedCommit_onTheLastField_isReportedFromTheOperationsOwnSettle() {
        String first = marker(), orphan = marker();

        ExecutionResult result = execute("""
            mutation {
                first: scopeWriteOne(marker: "%s")
                orphan: scopeWriteADeferredOrphan(marker: "%s")
            }
            """.formatted(first, orphan));

        assertThat(data(result).get("first")).isEqualTo(first);
        assertThat(data(result).get("orphan")).isNull();
        assertThat(errorPaths(result)).containsExactly(List.of("orphan"));
        assertThat(rows(first)).isEqualTo(1);
        assertThat(rows(orphan)).isZero();
    }

    @Test
    void aNonNullFieldThatFailsToSettle_nullsData_byNullPropagation() {
        String first = marker(), orphan = marker();

        ExecutionResult result = execute("""
            mutation {
                first: scopeWriteOne(marker: "%s")
                orphan: scopeWriteADeferredOrphanRequired(marker: "%s")
            }
            """.formatted(first, orphan));

        assertThat(data(result)).isNull();
        assertThat(errorPaths(result)).containsExactly(List.of("orphan"));
        assertThat(rows(first)).as("fields commit independently: the first one's write stands").isEqualTo(1);
        assertThat(rows(orphan)).isZero();
    }

    // ===== the field's value, payload included, is inside its transaction =====

    @Test
    void theLastFieldsCommit_comesBeforeItsConnectionIsReleased_whateverThreadCompletesTheOperation() {
        // The payload's batched sub-field completes the root future off the dispatch thread, the
        // case where a release racing the last field's settle would roll the write back. The order
        // rests on graphql-java's future chain (the operation context settles, the execution
        // context completed after it releases), so it is pinned directly: the recording wrapper
        // sees the commit before the close, every time.
        for (int i = 0; i < 5; i++) {
            String title = "MUTATION-SCOPE-" + UUID.randomUUID();
            filmTitles.add(title);
            CONNECTION_EVENTS.clear();

            ExecutionResult result = execute("""
                mutation {
                    created: createFilm(in: { title: "%s", languageId: 1 }) {
                        filmId
                        actorsBySplitLookup(actor_id: [1]) { actorId }
                    }
                }
                """.formatted(title));

            assertThat(result.getErrors()).isEmpty();
            assertThat(CONNECTION_EVENTS).as("run %d", i).contains("commit", "close");
            assertThat(CONNECTION_EVENTS.indexOf("commit"))
                .as("run %d: the field committed before its connection was closed", i)
                .isLessThan(CONNECTION_EVENTS.lastIndexOf("close"));
            assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title").eq(title)))
                .as("run %d: the field reported as created is committed", i)
                .isEqualTo(1);
        }
    }

    @Test
    void aFieldThatTouchesNoDatabase_takesNoConnection() {
        int before = CONNECTIONS_OPENED.get();

        ExecutionResult result = execute("mutation { scopeNoDatabase(marker: \"x\") }");

        assertThat(result.getErrors()).isEmpty();
        assertThat(data(result).get("scopeNoDatabase")).isEqualTo("x");
        assertThat(CONNECTIONS_OPENED.get()).as("no connection, so no transaction").isEqualTo(before);
    }

    // ===== the engine must run mutations serially =====

    @Test
    void aNonSerialMutationStrategy_isRejectedBeforeAnyFieldRuns() {
        GraphQL parallel = runtime.newGraphQL(Graphitron.buildSchema(b -> {}))
            .mutationExecutionStrategy(new AsyncExecutionStrategy())
            .build();
        String never = marker();

        assertThatThrownBy(() -> parallel.execute(ownedInput(
                "mutation { scopeWriteOne(marker: \"" + never + "\") }").build()))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("serial mutation strategy");
        assertThat(rows(never)).isZero();
    }

    // ===== helpers =====

    private String marker() {
        String marker = "MUTATION-SCOPE-" + UUID.randomUUID();
        markers.add(marker);
        return marker;
    }

    private int rows(String marker) {
        return dsl.fetchCount(DSL.table("mutation_scope_marker"), DSL.field("marker").eq(marker));
    }

    private int deferredChildren(String marker) {
        return dsl.fetchCount(DSL.table("mutation_scope_deferred_child"), DSL.field("marker").eq(marker));
    }

    private ExecutionResult execute(String query) {
        return graphql.execute(ownedInput(query).build());
    }

    private static Map<String, Object> data(ExecutionResult result) {
        return result.getData();
    }

    private static List<List<Object>> errorPaths(ExecutionResult result) {
        return result.getErrors().stream().map(GraphQLError::getPath).toList();
    }

    /** A settle failure answers like any unmatched fetcher failure: a reference, never the cause. */
    private static void assertRedacted(GraphQLError error) {
        assertThat(error.getMessage())
            .startsWith("An error occurred. Reference: ")
            .doesNotContain("aborted", "violates", "25P02", "23503");
    }

    private static ExecutionInput.Builder ownedInput(String query) {
        return Graphitron.newOwnedExecutionInput(no.sikt.graphitron.sakila.example.app.SakilaSessions.of("{\"sub\":\"test-user\"}", pool), "{\"sub\":\"test-user\"}", "test-user").query(query);
    }

    /** The real connection, recording each transaction call made on it into {@link #CONNECTION_EVENTS}. */
    private static java.sql.Connection recording(java.sql.Connection real) {
        return (java.sql.Connection) Proxy.newProxyInstance(
            MutationScopeExecutionTest.class.getClassLoader(),
            new Class<?>[]{java.sql.Connection.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "setSavepoint", "releaseSavepoint", "commit", "close" -> CONNECTION_EVENTS.add(method.getName());
                    case "rollback" -> CONNECTION_EVENTS.add(args != null && args.length == 1 ? "rollbackToSavepoint" : "rollback");
                    case "setAutoCommit" -> CONNECTION_EVENTS.add("setAutoCommit:" + args[0]);
                    default -> { }
                }
                try {
                    return method.invoke(real, args);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    /** A DataSource that hands out real connections and counts each acquisition. */
    private static DataSource countingDataSource() {
        return (DataSource) Proxy.newProxyInstance(
            MutationScopeExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    CONNECTIONS_OPENED.incrementAndGet();
                    return recording(SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword));
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "countingDataSource";
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
    }
}
