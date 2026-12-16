package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.services.ContextProbeService;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import no.sikt.graphitron.sakila.example.app.SakilaSessions;
import org.jooq.CloseableDSLContext;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Execution-tier proof that on owned connections every context Graphitron creates over a leased
 * connection is derived from the consumer's base configuration
 * ({@code GraphitronRuntime.withConfiguration}), so the base's listener sees every statement
 * Graphitron runs and every statement a service runs, transactions included, and the base's data
 * reaches every context a service is handed; and that code holding only that context reads the
 * request's session handle through {@code Graphitron.sessionHandle(ctx)}. The unit tier pins the
 * wiring-time refusal and the mint in {@code ConnectionRuntimeClassGeneratorTest} and
 * {@code OwnedConnectionsGeneratorTest}.
 *
 * <p>Only this class's runtime carries the base, so what its listener records is this class's own,
 * and each case finds its statements, and the contexts {@link ContextProbeService} recorded, by a
 * marker only it used.
 *
 * <p>Owned-path fields commit here, and a committed row is read back out of band, so the class runs on a
 * database of its own ({@link SakilaDatabase#createSeededDatabase}).
 */
@ExecutionTier
class OwnedConfigurationExecutionTest {

    /** The database this class commits to, seeded as the shared one is and dropped when the class ends. */
    private static final String DATABASE = "owned_configuration";

    private static final String APP_KEY = "no.sikt.example.app";
    private static final String CLAIMS = "{\"sub\":\"config-user\"}";

    private static final org.jboss.logmanager.formatters.PatternFormatter MESSAGE_ONLY =
        new org.jboss.logmanager.formatters.PatternFormatter("%s");

    @AutoClose
    static CloseableDSLContext dsl;
    static PGSimpleDataSource pool;
    static GraphQL graphql;
    /** Every statement a context derived from the base executed, with its bind values inlined. */
    static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() {
        SakilaDatabase.createSeededDatabase(DATABASE);
        dsl = DSL.using(SakilaDatabase.tenantUrl(DATABASE), SakilaDatabase.user(), SakilaDatabase.password());
        pool = new PGSimpleDataSource();
        pool.setUrl(SakilaDatabase.tenantUrl(DATABASE));
        pool.setUser(SakilaDatabase.user());
        pool.setPassword(SakilaDatabase.password());

        var base = new DefaultConfiguration().set(new ExecuteListener() {
            @Override
            public void executeStart(ExecuteContext ctx) {
                STATEMENTS.add(ctx.query() != null ? ctx.query().toString() : ctx.sql());
            }
        });
        base.data(APP_KEY, "base-value");
        var runtime = Graphitron.runtime(SQLDialect.POSTGRES).withConfiguration(base);
        graphql = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    /** What code holding only the context reads: the request's handle, and the application's data. */
    static String probed(DSLContext ctx) {
        var handle = Graphitron.sessionHandle(ctx);
        return handle.getPrincipal() + "#" + handle.getSessionNo() + "/" + ctx.configuration().data(APP_KEY);
    }

    @AfterAll
    static void dropTheDatabase() {
        if (dsl != null) {
            dsl.close();
        }
        SakilaDatabase.dropTenantDatabase(DATABASE);
    }

    // ===== the base's listener sees every statement =====

    @Test
    void theBasesListener_recordsTheStatementsOfAQuery() {
        STATEMENTS.clear();

        var result = execute("{ filmsOrdered { title } }");

        assertThat(result.getErrors()).isEmpty();
        assertThat(STATEMENTS).anyMatch(s -> s.contains("\"film\""));
    }

    @Test
    void theBasesListener_recordsAMutationsWrite_andItsOutboxEmit() {
        String marker = marker();

        var result = execute("mutation { outboxScopeWriteOne(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(statementsWith(marker))
            .anyMatch(s -> s.contains("mutation_scope_marker"))
            .anyMatch(s -> s.contains("outbox"));
    }

    @Test
    void theBasesListener_recordsAServicesStatements_insideATransactionItOpens() {
        String marker = marker();

        var result = execute("mutation { scopeNestedSucceeds(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(statementsWith(marker))
            .as("the write before the nested scope and the one inside it")
            .filteredOn(s -> s.contains("mutation_scope_marker")).hasSize(2);
    }

    @Test
    void theBasesListener_recordsAServiceControlledFieldsStatements() {
        String marker = marker();

        var result = execute("mutation { scopeServiceOwnSucceeds(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertThat(statementsWith(marker)).filteredOn(s -> s.contains("mutation_scope_marker")).hasSize(2);
    }

    @Test
    void aServiceControlledWriteOutsideAnyTransaction_isStillWarnedAbout_andTheBasesListenerRecordsIt() {
        String marker = marker();
        var logger = org.jboss.logmanager.Logger.getLogger("no.sikt.graphitron.generated.schema.OwnedConnections");
        var warnings = new CopyOnWriteArrayList<String>();
        long self = Thread.currentThread().threadId();
        var handler = new org.jboss.logmanager.ExtHandler() {
            @Override
            protected void doPublish(org.jboss.logmanager.ExtLogRecord record) {
                if (record.getLongThreadID() == self
                        && record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                    warnings.add(MESSAGE_ONLY.format(record));
                }
            }
        };
        logger.addHandler(handler);
        ExecutionResult result;
        try {
            result = execute("mutation { contextProbeWriteOutside(marker: \"%s\") }".formatted(marker));
        } finally {
            logger.removeHandler(handler);
        }

        assertThat(result.getErrors()).isEmpty();
        assertThat(warnings).filteredOn(w -> w.contains("ran outside any transaction"))
            .singleElement().asString()
            .contains("ContextProbeService#writeOutsideATransactionWithABase");
        assertThat(statementsWith(marker)).anyMatch(s -> s.contains("mutation_scope_marker"));
    }

    // ===== the base's data and the session handle reach the contexts a service is handed =====

    @Test
    void aQueryServicesContexts_carryTheBasesDataAndTheLeasesHandle_itsOwnAndTheOneInsideItsTransaction() {
        String marker = marker();

        var result = execute("{ contextProbe(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertBothSidesProbed(marker);
    }

    @Test
    void aMutationServicesContexts_carryTheBasesDataAndTheLeasesHandle_itsOwnAndTheOneInsideItsTransaction() {
        String marker = marker();

        var result = execute("mutation { contextProbeMutation(marker: \"%s\") }".formatted(marker));

        assertThat(result.getErrors()).isEmpty();
        assertBothSidesProbed(marker);
    }

    @Test
    void sessionHandle_onAContextGraphitronDidNotCreate_throws() {
        assertThatThrownBy(() -> Graphitron.sessionHandle(DSL.using(SQLDialect.POSTGRES)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Graphitron.newExecutionInput(dsl, ...)");
    }

    // ===== helpers =====

    private static void assertBothSidesProbed(String marker) {
        List<String> sides = ContextProbeService.takeContexts(marker).stream()
            .map(OwnedConfigurationExecutionTest::probed).toList();
        assertThat(sides).as("the service's context, then the one inside its transaction").hasSize(2);
        assertThat(sides.get(0))
            .as("the service's context carries the lease's handle and the base's data")
            .matches("config-user#\\d+/base-value");
        assertThat(sides.get(1))
            .as("the context inside its transaction carries the same handle and data")
            .isEqualTo(sides.get(0));
    }

    private static String marker() {
        return "OWNED-CONFIG-" + UUID.randomUUID();
    }

    private static List<String> statementsWith(String marker) {
        return STATEMENTS.stream().filter(s -> s.contains(marker)).toList();
    }

    private static ExecutionResult execute(String query) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(SakilaSessions.of(CLAIMS, pool), CLAIMS, "config-user")
            .query(query).build());
    }
}
