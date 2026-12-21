package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.schema.GraphitronConnectionInstrumentation;
import no.sikt.graphitron.generated.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.schema.GraphitronTransactionProvider;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.services.AfterCommitService;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Execution-tier proof, against PostgreSQL on the owned path, that {@code Graphitron.afterCommit}
 * runs an action once the transaction it was registered in has really committed: after a mutation
 * field commits, after each transaction a service that owns its transactions commits, never after a
 * rollback, and never under {@code ROLLBACK_ONLY}. The fixtures are {@code AfterCommitService}'s
 * {@code @service} mutations, which write marker rows and register actions through an interface of
 * their own that this class wires to the generated facade. Each action reports, on the out-of-band
 * connection, how many of its marker's rows another connection can see when it runs.
 */
@ExecutionTier
class AfterCommitExecutionTest {

    @AutoClose
    static DSLContext dsl;               // out-of-band, a connection of its own
    static DataSource pool;
    static GraphitronRuntime runtime;
    static GraphQL graphql;

    private final List<String> markers = new ArrayList<>();

    @BeforeAll
    static void start() {
        dsl = SakilaDatabase.dsl();
        String url = SakilaDatabase.url(), user = SakilaDatabase.user(), password = SakilaDatabase.password();
        pool = (DataSource) Proxy.newProxyInstance(AfterCommitExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> SakilaDatabase.connect(url, user, password);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "afterCommitDataSource";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        runtime = Graphitron.runtime(SQLDialect.POSTGRES);
        graphql = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @AfterEach
    void cleanUp() {
        markers.forEach(AfterCommitService::forget);
        dsl.deleteFrom(DSL.table("mutation_scope_marker"))
            .where(DSL.field("marker", String.class).in(markers)).execute();
    }

    @Test
    void anActionAMutationFieldRegisters_runsAfterTheFieldCommitted() {
        var ran = watched(marker());

        ExecutionResult result = execute(graphql, "mutation { afterCommitWrite(marker: \"%s\") }".formatted(ran.marker));

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(ran.seen).as("another connection saw the field's row when the action ran")
            .containsExactly("written:1");
    }

    @Test
    void aFieldThatRollsBack_runsNoAction() {
        var ran = watched(marker());

        ExecutionResult result = execute(graphql,
            "mutation { afterCommitWriteThenThrow(marker: \"%s\") }".formatted(ran.marker));

        assertThat(result.getErrors()).extracting(GraphQLError::getPath)
            .containsExactly(List.of("afterCommitWriteThenThrow"));
        assertThat(rows(ran.marker)).isZero();
        assertThat(ran.seen).isEmpty();
    }

    @Test
    void aServiceThatCommitsTwice_runsEachTransactionsActionAfterThatCommit() {
        var ran = watched(marker());

        ExecutionResult result = execute(graphql,
            "mutation { afterCommitServiceCommitTwice(marker: \"%s\") }".formatted(ran.marker));

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(ran.seen)
            .as("each after its own commit, before the next transaction wrote; one registered with no"
                + " transaction open runs at once")
            .containsExactly("first:1", "second:2", "returned:2");
    }

    @Test
    void underRollbackOnly_noActionRuns() {
        GraphQL devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                runtime, GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        var field = watched(marker());
        var service = watched(marker());

        ExecutionResult result = execute(devEngine, """
            mutation {
                field: afterCommitWrite(marker: "%s")
                service: afterCommitServiceCommitTwice(marker: "%s")
            }
            """.formatted(field.marker, service.marker));

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(rows(field.marker) + rows(service.marker)).as("everything was discarded").isZero();
        assertThat(field.seen).isEmpty();
        assertThat(service.seen).as("including one registered after the service's transactions returned").isEmpty();
    }

    @Test
    void onADslContextGraphitronDidNotCreate_afterCommitIsRefused() {
        var ran = new ArrayList<String>();

        assertThatThrownBy(() -> Graphitron.afterCommit(dsl, () -> ran.add("ran")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("escape hatch");
        assertThat(ran).isEmpty();
    }

    // ===== helpers =====

    /** A marker whose services register through this build's facade, and what its actions saw. */
    private record Watched(String marker, List<String> seen) {}

    private Watched watched(String marker) {
        var seen = Collections.synchronizedList(new ArrayList<String>());
        AfterCommitService.watch(marker, Graphitron::afterCommit, label -> seen.add(label + ":" + rows(marker)));
        return new Watched(marker, seen);
    }

    private String marker() {
        String marker = "AFTER-COMMIT-" + UUID.randomUUID();
        markers.add(marker);
        return marker;
    }

    private static int rows(String marker) {
        return dsl.fetchCount(DSL.table("mutation_scope_marker"), DSL.field("marker").eq(marker));
    }

    private static ExecutionResult execute(GraphQL engine, String query) {
        return engine.execute(Graphitron.newOwnedExecutionInput(
                no.sikt.graphitron.sakila.example.app.SakilaSessions.of("{\"sub\":\"test-user\"}", pool),
                "{\"sub\":\"test-user\"}", "test-user")
            .query(query).build());
    }
}
