package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.GraphitronDevExecutor;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Execution-tier coverage of the generated {@code GraphitronDevExecutor} against real
 * PostgreSQL: the dev tool's execution path is the emitted executor over a single caller-supplied
 * connection, and this proves it sees what the app sees.
 *
 * <p>The fidelity check runs the same query twice: once through the executor (the dev tool path:
 * one plain JDBC connection, {@code ROLLBACK_ONLY}) and once through the in-app owned-connection
 * engine ({@code Graphitron.runtime(POSTGRES)}, leasing from a plain pool), and asserts the two
 * {@code toSpecification()} payloads serialize identically.
 *
 * <p>The rollback proof drives a real mutation through the executor: the write is observable in
 * the response (the mutation transaction ran) but leaves no trace in the database (the
 * {@code ROLLBACK_ONLY} commit policy settled it by rolling back).
 *
 * <p>The claims round-trip rides this module's real {@code <sessionState>} mount method: a
 * successful execution proves the configured claims payload mounts through the configured
 * facade, a rejected payload surfaces the mount routine's own database error verbatim (the
 * hook-is-the-validator rule; the payload demonstrably reached the routine), and a missing
 * payload fails loudly at the executor's own gate with a pointer at the config knob.
 * The RLS half of the hook contract (mounted identity scopes reads) is pinned by
 * {@link SessionHookExecutionTest} on the same emitted hook.
 */
@ExecutionTier
class DevExecuteExecutionTest {

    static final String CLAIMS = "{\"sub\":\"test-user\"}";
    static final String USER_ID = "test-user";

    @AutoClose
    static DSLContext dsl;               // out-of-band, for independent no-trace assertions
    static String jdbcUrl, jdbcUser, jdbcPassword;
    static GraphQL inAppEngine;

    @BeforeAll
    static void startDatabase() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();

        dsl = SakilaDatabase.dsl();
        inAppEngine = Graphitron.runtime(SQLDialect.POSTGRES)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @Test
    void query_throughTheExecutor_matchesDirectInAppExecution() throws Exception {
        // Keyed on films this class can name, not on what the film table holds. The subject is
        // equality between the two execution paths, which an unfiltered root field states no
        // better: on the local-db path every class in this module shares one PostgreSQL instance
        // and classes run concurrently, so a sibling's rolled-back insert is visible to one of the
        // two reads below and not the other, and the failure lands here on rows this class never
        // wrote. The module's junit-platform.properties states that hazard and this is the reader
        // half of its remedy.
        String query = "{ filmById(film_id: [\"1\", \"2\", \"3\"]) "
            + "{ filmId castMembers { actorId actor { firstName } } } }";

        Map<String, Object> devResult;
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            devResult = GraphitronDevExecutor.execute(
                connection, "POSTGRES", query, null, ds -> no.sikt.graphitron.sakila.example.app.SakilaSessions.of(CLAIMS, ds), Map.of("claims", CLAIMS, "userId", USER_ID));
        }

        ExecutionResult inApp = inAppEngine.execute(
            Graphitron.newOwnedExecutionInput(no.sikt.graphitron.sakila.example.app.SakilaSessions.of(CLAIMS, simpleDataSource()), CLAIMS, USER_ID).query(query).build());
        assertThat(inApp.getErrors()).as("errors: " + inApp.getErrors()).isEmpty();

        // The fidelity statement: the dev tool sees exactly what the app sees.
        assertThat(devResult).isEqualTo(inApp.toSpecification());
    }

    @Test
    void federatedSubgraph_resolvesAnEntityThroughTheExecutor() throws Exception {
        // The federated fixture's own executor: _entities only exists on the federation-wrapped
        // schema, so a hydrated row proves the executor builds through the entity fetcher.
        String query = "query($reps: [_Any!]!) { _entities(representations: $reps) {"
            + " __typename ... on Customer { firstName } } }";
        var reps = java.util.List.of(Map.of(
            "__typename", "Customer",
            "id", no.sikt.graphitron.generated.federated.util.NodeIdEncoder.encode("Customer", 1)));

        Map<String, Object> result;
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            result = no.sikt.graphitron.generated.federated.GraphitronDevExecutor.execute(
                connection, "POSTGRES", query, Map.of("reps", reps), ds -> Sources.federated(CLAIMS, ds), Map.of());
        }
        assertThat(result).doesNotContainKey("errors");
        assertThat(result.get("data").toString()).contains("__typename=Customer", "firstName=");
    }

    @Test
    void variables_bindThroughTheExecutor() throws Exception {
        String query = "query($ids: [ID]) { filmById(film_id: $ids) { filmId title } }";
        Map<String, Object> result;
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            result = GraphitronDevExecutor.execute(
                connection, "POSTGRES", query, Map.of("ids", java.util.List.of("1")),
                ds -> no.sikt.graphitron.sakila.example.app.SakilaSessions.of(CLAIMS, ds), Map.of("claims", CLAIMS, "userId", USER_ID));
        }
        assertThat(result).doesNotContainKey("errors");
        assertThat(result.get("data").toString()).contains("filmId=1");
    }

    @Test
    void mutation_writeIsObservableInTheResponse_butLeavesNoTrace() throws Exception {
        String title = "R428-DEV-EXECUTE-" + UUID.randomUUID();
        String mutation = """
            mutation { createFilm(in: { title: "%s", languageId: 1 }) { filmId title } }
            """.formatted(title);

        Map<String, Object> result;
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            result = GraphitronDevExecutor.execute(
                connection, "POSTGRES", mutation, null, ds -> no.sikt.graphitron.sakila.example.app.SakilaSessions.of(CLAIMS, ds), Map.of("claims", CLAIMS, "userId", USER_ID));
        }

        // The mutation ran for real (the generated fetcher returned the inserted row) ...
        assertThat(result).doesNotContainKey("errors");
        assertThat(result.get("data").toString()).contains(title);
        // ... but ROLLBACK_ONLY settled its transaction by rolling back: an independent
        // connection sees nothing, so dev exploration never persists a write.
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title").eq(title)))
            .as("the write left no trace")
            .isEqualTo(0);
    }

    @Test
    void mutation_fieldIndependenceSurvivesTheDeferredRollbackTopology() throws Exception {
        // Under ROLLBACK_ONLY the operation transaction is deferred and each mutation field is a
        // savepoint: the failing field (FK violation) discards exactly its own writes and errors,
        // the succeeding field's payload read-back still observes its write inside the open
        // transaction, and release discards everything.
        String good = "R428-GOOD-" + UUID.randomUUID();
        String bad = "R428-BAD-" + UUID.randomUUID();
        String mutation = """
            mutation {
                good: createFilm(in: { title: "%s", languageId: 1 }) { filmId title }
                bad:  createFilm(in: { title: "%s", languageId: 999999 }) { filmId title }
            }
            """.formatted(good, bad);

        Map<String, Object> result;
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            result = GraphitronDevExecutor.execute(
                connection, "POSTGRES", mutation, null, ds -> no.sikt.graphitron.sakila.example.app.SakilaSessions.of(CLAIMS, ds), Map.of("claims", CLAIMS, "userId", USER_ID));
        }

        assertThat(result.get("data").toString())
            .as("the successful field's write is observable in the response").contains(good);
        assertThat(result).as("the failing field surfaces a GraphQL error").containsKey("errors");
        assertThat(dsl.fetchCount(DSL.table("film"), DSL.field("title").in(good, bad)))
            .as("neither field's write persists")
            .isEqualTo(0);
    }

    @Test
    void missingClaims_failLoudAtTheExecutorGate_namingTheConfigKnob() throws Exception {
        // This module configures <sessionState>, so the emitted executor requires a connection
        // source rather than running under a different security posture than production.
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            assertThatThrownBy(() -> GraphitronDevExecutor.execute(
                    connection, "POSTGRES", "{ films { filmId } }", null,
                    null, Map.of("claims", CLAIMS, "userId", USER_ID)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("<sessionState>")
                .hasMessageContaining("GRAPHITRON_DEV_SESSION");
        }
    }

    @Test
    void aTenantedBuildWithoutASession_failsLoudNamingTheConfigKnob_ratherThanFanningOutOverNothing()
            throws Exception {
        // The converted-tenant package configures <tenantColumn> and no session identity: its
        // source names the tenants a request may span, which the one dev connection cannot.
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            assertThatThrownBy(() -> no.sikt.graphitron.generated.convertedtenant.GraphitronDevExecutor.execute(
                    connection, "POSTGRES", "{ __typename }", null, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("<tenantColumn>")
                .hasMessageContaining("<devDatabase><session>")
                .hasMessageContaining("GRAPHITRON_DEV_SESSION");
        }
    }

    @Test
    void rejectedClaims_surfaceTheHooksOwnError() throws Exception {
        // The hook is the validator: the mount routine raises on an unentitled principal, and
        // the executor preflights the payload through the mount before execution, so the
        // rejection propagates as the routine's own error verbatim, proof the claims string
        // travelled untouched through the executor all the way to the real hook. (Inside
        // execution the error router would redact it behind a correlation id.)
        try (Connection connection = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword)) {
            assertThatThrownBy(() -> GraphitronDevExecutor.execute(
                    connection, "POSTGRES", "{ films { filmId } }", null,
                    ds -> no.sikt.graphitron.sakila.example.app.SakilaSessions.of("{\"sub\": \"reject-me\"}", ds),
                    Map.of("claims", CLAIMS, "userId", USER_ID)))
                .hasMessageContaining("unentitled principal: reject-me");
        }
    }

    /** A DataSource over plain DriverManager connections, for the in-app comparison engine. */
    private static DataSource simpleDataSource() {
        return (DataSource) Proxy.newProxyInstance(
            DevExecuteExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "simpleDataSource";
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
