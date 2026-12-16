package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.multitenant.Graphitron;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.multitenant.schema.AcquisitionFailedException;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Execution-tier proof, over a connection per tenant, that a mutation field which touches more
 * than one connection commits its write as soon as it is done, and reads after it in a transaction
 * on each connection it touches, so a read that fails on a tenant leaves the write standing.
 * {@code createEndorsement} writes a row on the default source (the table is global); its payload's
 * {@code film} child is routed to the tenant that holds the endorsed film, so the one field commits
 * its write on the default source and then reads in a transaction on each.
 *
 * <p>The unit-tier carrier tests pin the same contracts over fake connections, with a worker that
 * stalls mid-open and with a rollback-only mark on a second connection; what only real databases
 * show is read here, after {@code execute}: which rows survived.
 *
 * <p>The tests are consumers of the shared database, which they do not own, and assume other
 * classes write to it at the same moment. A tenant is a connection to that database, not a database
 * of its own; what sets one tenant's connection apart is per-connection state: the role it reads
 * under ({@link Tenant}). The rows this class writes are under keys it chose, an endorsement note
 * and a language id with one film of its own, and it deletes them by those keys.
 */
@ExecutionTier
class MutationScopeMultiTenantExecutionTest {

    /** The language row the fan-out tests rename, and the one film of this class's own points at. */
    private static final int LANGUAGE_ID = 9101;
    /** The title of this class's film of {@link #LANGUAGE_ID}, which every tenant's read answers. */
    private static final String FILM_TITLE = "MUTATION-SCOPE-MT language film";

    /** The principal the request in the rejected-mount case mounts. */
    private static final String REJECTED_ON_TWO = "reject-on-two";

    /**
     * What one tenant's connection to the shared database is. A role a superuser may set and that
     * holds no rights on this schema, {@code pg_signal_backend}, makes the database refuse what
     * follows the {@code SET ROLE}: set before the mount, the mount's {@code session_connect} is
     * refused; set after it, the field's read of {@code film} is.
     */
    private enum Tenant {
        /** Reads and mounts as the session user. */
        HEALTHY,
        /** Mounts, then the read the field routes to it fails in the database. */
        BROKEN,
        /** Its mount fails in the database, so the request is rejected. */
        REJECTING
    }

    /** A role every PostgreSQL has, holding no rights on {@code film} or {@code session_handle_seq}. */
    private static final String NO_RIGHTS = "pg_signal_backend";

    @AutoClose
    static DSLContext dsl;                 // default database, out-of-band setup and observation
    static String jdbcUrl, jdbcUser, jdbcPassword;

    /** Every transaction call on every connection the runtimes hand out, as {@code label:call}. */
    static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<>());

    private final List<String> notes = new ArrayList<>();

    @BeforeAll
    static void startDatabases() {
        jdbcUrl = SakilaDatabase.url();
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();
        dsl = SakilaDatabase.dsl();

        removeWhatThisClassWrote();
        dsl.execute("insert into language (language_id, name) values (?, 'before-rename')", LANGUAGE_ID);
        dsl.execute("insert into film (title, language_id) values (?, ?)", FILM_TITLE, LANGUAGE_ID);
    }

    @AfterAll
    static void stopDatabases() {
        if (dsl != null) {
            removeWhatThisClassWrote();
        }
    }

    /** Deletes this class's film and language by their keys, a dead run's included. */
    private static void removeWhatThisClassWrote() {
        dsl.execute("delete from film where language_id = ? and title = ?", LANGUAGE_ID, FILM_TITLE);
        dsl.execute("delete from language where language_id = ?", LANGUAGE_ID);
    }

    @BeforeEach
    void clearEvents() {
        EVENTS.clear();
    }

    @AfterEach
    void restoreTheLanguage() {
        dsl.execute("update language set name = 'before-rename' where language_id = ?", LANGUAGE_ID);
    }

    @AfterEach
    void removeTheEndorsementsWritten() {
        for (String note : notes) {
            dsl.execute("delete from film_endorsement where note = ?", note);
        }
    }

    @Test
    void aFieldOnTwoConnections_commitsItsWriteBeforeItsReads_andKeepsTheDefaultSourcesWrite() {
        String note = note();

        ExecutionResult result = engine(Tenant.HEALTHY).execute(input(note, "test-user"));

        assertThat(result.getErrors()).isEmpty();
        assertThat(film(result)).as("the seeded film 2, read on tenant 2's connection").containsEntry("title", "ACE GOLDFINGER");
        assertThat(endorsements(note)).as("the write on the default source committed").isEqualTo(1);
        assertThat(EVENTS.stream().filter("default:commit"::equals).count())
            .as("the write's commit as soon as it was done, then its reads' at the field's settle").isEqualTo(2);
        assertThat(EVENTS.stream().filter("tenant2:commit"::equals).count())
            .as("the field opened its own transaction on the tenant it read, and committed it").isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailedReadOnTheTenant_leavesTheWriteOnTheDefaultSourceCommitted_andTheFieldsValueStanding() {
        String note = note();

        ExecutionResult result = engine(Tenant.BROKEN).execute(input(note, "test-user"));

        assertThat(result.getErrors()).as("the tenant's read failed under the field's path").isNotEmpty();
        assertThat(result.getErrors()).allSatisfy(e -> assertThat(e.getPath()).startsWith("createEndorsement"));
        assertThat((Map<String, Object>) ((Map<String, Object>) result.getData()).get("createEndorsement"))
            .as("the write committed before the tenant was read, so the value stands beside the error")
            .containsEntry("note", note)
            .containsEntry("film", null);
        assertThat(endorsements(note))
            .as("the default source's write committed before the read that failed").isEqualTo(1);
        assertThat(EVENTS).contains("default:commit").doesNotContain("tenant2:commit");
    }

    @Test
    void aMountRejectedOnTheSecondTenantOnly_rejectsTheRequest_afterTheFirstConnectionsWriteCommitted() {
        String note = note();
        var rejecting = engine(Tenant.REJECTING);

        assertThatThrownBy(() -> rejecting.execute(input(note, REJECTED_ON_TWO)))
            .isInstanceOf(AcquisitionFailedException.class);

        assertThat(endorsements(note))
            .as("the write on the default source committed before its payload reached the rejected tenant")
            .isEqualTo(1);
    }

    @Test
    void aPayloadThatFansOutOverTheTenants_commitsTheDefaultSourcesWrite_whenEveryTenantAnswers() {
        ExecutionResult result = fanOutEngine(0).execute(renameInput());

        assertThat(result.getErrors()).isEmpty();
        assertThat(languageName()).as("the write on the default source committed").isEqualTo("after-rename");
        assertThat(films(result)).extracting(f -> f.get("title"))
            .as("each tenant's connection answered the language's one film")
            .containsExactly(FILM_TITLE, FILM_TITLE);
    }

    @Test
    void aTenantThatMissesTheFanOutDeadline_failsTheRead_andTheDefaultSourcesWriteStands() throws InterruptedException {
        // Tenant 2 does not hand out a connection until well after the 300 ms fan-out deadline.
        ExecutionResult result = fanOutEngine(1500).execute(renameInput());

        assertThat(result.getErrors()).as("the tenant that timed out is reported under the field").isNotEmpty();
        assertThat(languageName())
            .as("the write committed before the payload fanned out over the tenants").isEqualTo("after-rename");
        assertThat(EVENTS).contains("default:commit");
        // Let the abandoned worker finish its late acquisition before the class's rows are deleted.
        Thread.sleep(2200);
    }

    private static Request renameInput() {
        return on -> Graphitron.newOwnedExecutionInput(on.source("test-user"))
            .query("mutation { renameLanguage(in: { languageId: " + LANGUAGE_ID + ", name: \"after-rename\" }) {"
                + " name films { title } } }")
            .build();
    }

    private static String languageName() {
        return dsl.fetchValue("select name from language where language_id = ?", LANGUAGE_ID).toString().trim();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> films(ExecutionResult result) {
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("renameLanguage");
        return (List<Map<String, Object>>) payload.get("films");
    }

    /** An owned engine fanning over two healthy tenants, the second slow to hand out a connection. */
    private static Engine fanOutEngine(long tenant2DelayMillis) {
        Map<Integer, DataSource> byTenant = Map.of(
            1, recording("tenant1", Tenant.HEALTHY, 0),
            2, recording("tenant2", Tenant.HEALTHY, tenant2DelayMillis));
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES, null, 4, java.time.Duration.ofMillis(300));
        return new Engine(runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build(),
            recording("default", Tenant.HEALTHY, 0), byTenant);
    }

    // ===== helpers =====

    private String note() {
        String note = "MUTATION-SCOPE-MT-" + UUID.randomUUID();
        notes.add(note);
        return note;
    }

    private int endorsements(String note) {
        return dsl.fetchCount(DSL.table("film_endorsement"), DSL.field("note").eq(note));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> film(ExecutionResult result) {
        var payload = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("createEndorsement");
        return (Map<String, Object>) payload.get("film");
    }

    private static Request input(String note, String principal) {
        return on -> Graphitron.newOwnedExecutionInput(on.source(principal))
            .query("mutation { createEndorsement(in: { endorsedFilm: 2, note: \"" + note + "\" }) {"
                + " note film { title } } }")
            .build();
    }

    /** An owned engine whose tenant 1 is healthy and whose tenant 2 is {@code tenant2}. */
    private static Engine engine(Tenant tenant2) {
        Map<Integer, DataSource> byTenant = Map.of(
            1, recording("tenant1", Tenant.HEALTHY, 0),
            2, recording("tenant2", tenant2, 0));
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        return new Engine(runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build(),
            recording("default", Tenant.HEALTHY, 0), byTenant);
    }

    /** An owned engine and the pools its requests' connection sources lease from. */
    private record Engine(GraphQL graphql, DataSource defaultPool, Map<Integer, DataSource> byTenant) {
        no.sikt.graphitron.generated.multitenant.schema.ConnectionSource source(String principal) {
            return Sources.multitenant("{\"sub\":\"" + principal + "\"}", defaultPool, byTenant);
        }

        ExecutionResult execute(Request request) {
            return graphql.execute(request.on(this));
        }
    }

    /** A request's input, built over the engine's pools. */
    @FunctionalInterface
    private interface Request {
        graphql.ExecutionInput on(Engine engine);
    }

    /** Real connections to the shared database, each one a {@code tenant}, each call recorded. */
    private static DataSource recording(String label, Tenant tenant, long delayMillis) {
        return (DataSource) Proxy.newProxyInstance(
            MutationScopeMultiTenantExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    if (delayMillis > 0) {
                        Thread.sleep(delayMillis);
                    }
                    var real = SakilaDatabase.connect(jdbcUrl, jdbcUser, jdbcPassword);
                    if (tenant == Tenant.REJECTING) {
                        setNoRights(real);
                    }
                    return recordingConnection(label, tenant, real);
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "recordingDataSource:" + label;
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
    }

    /** Has the database refuse what {@code connection} runs next on this schema. */
    private static void setNoRights(Connection connection) throws java.sql.SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("set role " + NO_RIGHTS);
        }
    }

    private static Connection recordingConnection(String label, Tenant tenant, Connection real) {
        var refusing = new java.util.concurrent.atomic.AtomicBoolean();
        return (Connection) Proxy.newProxyInstance(
            MutationScopeMultiTenantExecutionTest.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                // A broken tenant mounts as the session user, then reads under a role that may not.
                if (tenant == Tenant.BROKEN && method.getName().startsWith("prepare") && args != null
                        && args[0] instanceof String sql && !sql.contains("session_") && refusing.compareAndSet(false, true)) {
                    setNoRights(real);
                }
                if (method.getName().equals("commit") || method.getName().equals("rollback")
                        || method.getName().equals("setSavepoint")) {
                    EVENTS.add(label + ":" + method.getName());
                }
                try {
                    return method.invoke(real, args);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }
}
