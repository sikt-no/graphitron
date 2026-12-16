package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.multitenant.Graphitron;
import no.sikt.graphitron.generated.multitenant.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.multitenant.schema.AcquisitionFailedException;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.CloseableDSLContext;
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
 * Execution-tier proof, over real database-per-tenant, that a mutation field which touches more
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
 * <p>What is read is a real commit, so the default source is a database of this class's own, holding
 * only the tables its writes reach: a row committed to the shared database would show in every class
 * reading that table while it stood.
 */
@ExecutionTier
class MutationScopeMultiTenantExecutionTest {

    private static final String HEALTHY_T1 = "scope_mt_t1";
    private static final String HEALTHY_T2 = "scope_mt_t2";
    private static final String BROKEN_T2 = "scope_mt_t2_broken";
    private static final String REJECTING_T2 = "scope_mt_t2_reject";
    private static final String FAN_T1 = "scope_mt_fan1";
    private static final String FAN_T2 = "scope_mt_fan2";
    /** This class's default database: the shared tables its fields write, and nothing else. */
    private static final String DEFAULT_DB = "scope_mt_default";
    /** The default source's language row the fan-out tests rename, and every tenant's films point at. */
    private static final int LANGUAGE_ID = 9101;

    /** The principal tenant 2's mount in {@link #REJECTING_T2} refuses, and tenant 1's accepts. */
    private static final String REJECTED_ON_TWO = "reject-on-two";

    @AutoClose
    static CloseableDSLContext dsl;                 // default database, out-of-band setup and observation
    static String jdbcUser, jdbcPassword;

    /** Every transaction call on every connection the runtimes hand out, as {@code label:call}. */
    static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void startDatabases() {
        jdbcUser = SakilaDatabase.user();
        jdbcPassword = SakilaDatabase.password();
        SakilaDatabase.createTenantDatabase(DEFAULT_DB);
        dsl = DSL.using(SakilaDatabase.tenantUrl(DEFAULT_DB), jdbcUser, jdbcPassword);
        dsl.execute("create table film_endorsement (endorsement_id serial primary key,"
            + " endorsed_film int not null, note varchar(255))");
        dsl.execute("create table language (language_id int primary key, name char(20) not null,"
            + " last_update timestamp not null default now())");
        TenantSessionFixture.installSessionObjects(dsl);

        for (String db : List.of(HEALTHY_T1, HEALTHY_T2, BROKEN_T2, REJECTING_T2)) {
            SakilaDatabase.createTenantDatabase(db);
            try (var tenant = DSL.using(SakilaDatabase.tenantUrl(db), jdbcUser, jdbcPassword)) {
                if (db.equals(BROKEN_T2)) {
                    // Reading the film fails: the error lands under the field's path on tenant 2.
                    tenant.execute("create view film as select 2 as film_id, (1 / 0)::text as title");
                } else {
                    tenant.execute("create table film (film_id int primary key, title text not null)");
                }
                TenantSessionFixture.installSessionObjects(tenant);
                if (db.equals(REJECTING_T2)) {
                    tenant.execute("""
                        create or replace function session_connect(p_claims session_claims) returns session_handle
                        language plpgsql volatile
                        as $$
                        declare
                            h session_handle;
                        begin
                            if (p_claims).sub = '%s' then
                                raise exception 'unentitled on this tenant: %%', (p_claims).sub;
                            end if;
                            h.principal  := (p_claims).sub;
                            h.session_no := nextval('session_handle_seq');
                            return h;
                        end;
                        $$""".formatted(REJECTED_ON_TWO));
                }
            }
        }
        try (var t1 = DSL.using(SakilaDatabase.tenantUrl(HEALTHY_T1), jdbcUser, jdbcPassword)) {
            t1.execute("insert into film values (1, 'Tenant One Film')");
        }
        for (String db : List.of(FAN_T1, FAN_T2)) {
            SakilaDatabase.createTenantDatabase(db);
            try (var tenant = DSL.using(SakilaDatabase.tenantUrl(db), jdbcUser, jdbcPassword)) {
                tenant.execute("create table film (film_id int primary key, title text not null,"
                    + " language_id int not null)");
                TenantSessionFixture.installSessionObjects(tenant);
                tenant.execute("insert into film values (?, ?, ?)", db.equals(FAN_T1) ? 1 : 2,
                    db.equals(FAN_T1) ? "Tenant One Film" : "Tenant Two Film", LANGUAGE_ID);
            }
        }
        dsl.execute("insert into language (language_id, name) values (?, 'before-rename')", LANGUAGE_ID);
        for (String db : List.of(HEALTHY_T2, REJECTING_T2)) {
            try (var t2 = DSL.using(SakilaDatabase.tenantUrl(db), jdbcUser, jdbcPassword)) {
                t2.execute("insert into film values (2, 'Tenant Two Film')");
            }
        }
    }

    @AfterAll
    static void stopDatabases() {
        if (dsl != null) {
            dsl.close();
        }
        for (String db : List.of(DEFAULT_DB, HEALTHY_T1, HEALTHY_T2, BROKEN_T2, REJECTING_T2, FAN_T1, FAN_T2)) {
            SakilaDatabase.dropTenantDatabase(db);
        }
    }

    @BeforeEach
    void clearEvents() {
        EVENTS.clear();
    }

    @AfterEach
    void restoreTheLanguage() {
        dsl.execute("update language set name = 'before-rename' where language_id = ?", LANGUAGE_ID);
    }

    @Test
    void aFieldOnTwoConnections_commitsItsWriteBeforeItsReads_andKeepsTheDefaultSourcesWrite() {
        String note = note();

        ExecutionResult result = engine(HEALTHY_T2).execute(input(note, "test-user"));

        assertThat(result.getErrors()).isEmpty();
        assertThat(film(result)).containsEntry("title", "Tenant Two Film");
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

        ExecutionResult result = engine(BROKEN_T2).execute(input(note, "test-user"));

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
        var rejecting = engine(REJECTING_T2);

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
            .containsExactlyInAnyOrder("Tenant One Film", "Tenant Two Film");
    }

    @Test
    void aTenantThatMissesTheFanOutDeadline_failsTheRead_andTheDefaultSourcesWriteStands() throws InterruptedException {
        // Tenant 2 does not hand out a connection until well after the 300 ms fan-out deadline.
        ExecutionResult result = fanOutEngine(1500).execute(renameInput());

        assertThat(result.getErrors()).as("the tenant that timed out is reported under the field").isNotEmpty();
        assertThat(languageName())
            .as("the write committed before the payload fanned out over the tenants").isEqualTo("after-rename");
        assertThat(EVENTS).contains("default:commit");
        // Let the abandoned worker finish its late acquisition before the databases are dropped.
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

    /** An owned engine fanning over {@code FAN_T1} and {@code FAN_T2}, the second slow to hand out a connection. */
    private static Engine fanOutEngine(long tenant2DelayMillis) {
        Map<Integer, DataSource> byTenant = Map.of(
            1, recording("tenant1", FAN_T1, 0),
            2, recording("tenant2", FAN_T2, tenant2DelayMillis));
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES, null, 4, java.time.Duration.ofMillis(300));
        return new Engine(runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build(),
            recording("default", null, 0), byTenant);
    }

    // ===== helpers =====

    private String note() {
        return "MUTATION-SCOPE-MT-" + UUID.randomUUID();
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

    /** An owned engine whose tenant 1 is the healthy database and whose tenant 2 is {@code tenant2Database}. */
    private static Engine engine(String tenant2Database) {
        Map<Integer, DataSource> byTenant = Map.of(
            1, recording("tenant1", HEALTHY_T1, 0),
            2, recording("tenant2", tenant2Database, 0));
        var runtime = new GraphitronRuntime(SQLDialect.POSTGRES);
        return new Engine(runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build(),
            recording("default", null, 0), byTenant);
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

    /** Real connections to {@code database} (this class's default database when {@code null}), each call recorded. */
    private static DataSource recording(String label, String database, long delayMillis) {
        return (DataSource) Proxy.newProxyInstance(
            MutationScopeMultiTenantExecutionTest.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    if (delayMillis > 0) {
                        Thread.sleep(delayMillis);
                    }
                    String url = SakilaDatabase.tenantUrl(database == null ? DEFAULT_DB : database);
                    return recordingConnection(label, SakilaDatabase.connect(url, jdbcUser, jdbcPassword));
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "recordingDataSource:" + label;
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
    }

    private static Connection recordingConnection(String label, Connection real) {
        return (Connection) Proxy.newProxyInstance(
            MutationScopeMultiTenantExecutionTest.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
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
