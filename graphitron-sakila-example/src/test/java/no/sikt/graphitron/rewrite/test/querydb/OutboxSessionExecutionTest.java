package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import no.sikt.graphitron.sakila.example.app.SakilaSessions;
import org.jooq.CloseableDSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for {@code $session.<member>} in an {@code @outbox} message, against
 * PostgreSQL: the members of the handle the owned acquisition mounted reach the message, read on the
 * write's own transaction, and a caller-supplied {@code DSLContext}, which carries no handle, fails
 * the field and rolls the write back.
 *
 * <p>The owned case reads its message after the write committed, so the class runs on a database of
 * its own ({@link SakilaDatabase#createSeededDatabase}): a film committed to the shared database would
 * show in every class listing films while it stood.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class OutboxSessionExecutionTest {

    private static final String DATABASE = "outbox_session";

    @AutoClose
    static CloseableDSLContext dsl;

    @BeforeAll
    static void start() {
        SakilaDatabase.createSeededDatabase(DATABASE);
        dsl = DSL.using(SakilaDatabase.tenantUrl(DATABASE), SakilaDatabase.user(), SakilaDatabase.password());
    }

    @AfterAll
    static void dropTheDatabase() {
        if (dsl != null) {
            dsl.close();
        }
        SakilaDatabase.dropTenantDatabase(DATABASE);
    }

    private static String marker() {
        return "outbox-session-" + UUID.randomUUID();
    }

    /** An owned engine; its requests lease from {@link #pool()}. */
    private static GraphQL ownedEngine() {
        return Graphitron.runtime(SQLDialect.POSTGRES)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    /** A plain pool, which may write, unlike the session tests' probe role. */
    private static PGSimpleDataSource pool() {
        var dataSource = new PGSimpleDataSource();
        dataSource.setUrl(SakilaDatabase.tenantUrl(DATABASE));
        dataSource.setUser(SakilaDatabase.user());
        dataSource.setPassword(SakilaDatabase.password());
        return dataSource;
    }

    private List<Map<String, Object>> messages(String title) {
        return dsl.fetch("select payload ->> 'by' as by, payload ->> 'session' as session,"
                + " payload ->> 'title' as title from outbox where type = 'FilmCreatedBy'"
                + " and payload ->> 'title' = ?", title)
            .intoMaps();
    }

    @Test
    void ownedPath_writesTheMountedPrincipalAndSessionNumberIntoTheMessage() {
        var title = marker();
        var claims = "{\"sub\":\"alice\"}";
        var result = ownedEngine().execute(Graphitron
            .newOwnedExecutionInput(SakilaSessions.of(claims, pool()), claims, "alice")
            .query("mutation { createFilmSessionOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }")
            .build());

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var written = messages(title);
        assertThat(written).hasSize(1);
        assertThat(written.getFirst()).containsEntry("by", "alice").containsEntry("title", title);
        assertThat(Integer.parseInt((String) written.getFirst().get("session")))
            .as("the session number the mount drew from its sequence")
            .isPositive();
    }

    @Test
    void escapeHatch_failsTheFieldAndRollsTheWriteBack() {
        var title = marker();
        var result = Graphitron.newExecutionInput(dsl, "{}", "alice").query(
            "mutation { createFilmSessionOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }");
        var executed = graphitronEngine().execute(result.build());

        assertThat(executed.getErrors())
            .as("a caller-supplied DSLContext carries no mounted handle")
            .isNotEmpty();
        assertThat(messages(title)).isEmpty();
        assertThat(dsl.fetchValue("select count(*) from film where title = ?", title))
            .as("the failed message takes its write with it")
            .isEqualTo(0L);
    }

    private static GraphQL graphitronEngine() {
        return Graphitron.newGraphQL().build();
    }
}
