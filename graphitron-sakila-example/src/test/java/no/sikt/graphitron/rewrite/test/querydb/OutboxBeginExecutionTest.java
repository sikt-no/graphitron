package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.outboxbegin.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for {@code @outbox} begin messages, against PostgreSQL, on the owned path:
 * with {@code <begin>} configured, a field's transaction opens with its begin message, so a reader of
 * the database's change log has the context before the row changes. Every row of {@code outbox} and
 * {@code mutation_scope_marker} records its transaction id ({@code xmin}) and the WAL insert position
 * when it was written ({@code lsn}); one backend's statements run in order, so a lower {@code lsn} in
 * one transaction is a row written before.
 */
@ExecutionTier
class OutboxBeginExecutionTest {

    private static final String CLAIMS = "{\"sub\":\"test-user\"}";

    @AutoClose
    static DSLContext dsl;
    static DataSource pool;
    static GraphQL graphql;

    @BeforeAll
    static void start() {
        dsl = SakilaDatabase.dsl();
        String url = SakilaDatabase.url(), user = SakilaDatabase.user(), password = SakilaDatabase.password();
        pool = (DataSource) Proxy.newProxyInstance(OutboxBeginExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> SakilaDatabase.connect(url, user, password);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "outboxBeginDataSource";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        graphql = Graphitron.runtime(SQLDialect.POSTGRES).newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @AfterAll
    static void removeWhatWasWritten() {
        dsl.execute("delete from outbox where payload ->> 'where' like 'Mutation.begin%'"
            + " or (type in ('BeginWritten', 'BeginOverridden', 'OverriddenWritten', 'BeginFailed', 'OwnWritten',"
            + " 'MarkerInserted', 'OrphanFailed') and payload ->> 'marker' like 'outbox-begin-%')"
            + " or (type in ('MarkersInserted', 'MarkerDeleted') and payload ->> 'operation' like 'Begin%')");
        dsl.execute("delete from mutation_scope_marker where marker like 'outbox-begin-%'");
        dsl.execute("delete from mutation_scope_deferred_child where marker like 'outbox-begin-%'");
    }

    private static String marker() {
        return "outbox-begin-" + UUID.randomUUID();
    }

    private static ExecutionResult execute(String mutation) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(Sources.outboxBegin(CLAIMS, pool)).query(mutation).build());
    }

    /** The marker rows, in the order written. */
    private static List<Record> rows(String marker) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn from mutation_scope_marker where marker = ? order by lsn", marker);
    }

    /** The messages of {@code type} in transaction {@code tx}, in the order written. */
    private static List<Record> messagesIn(String tx, String type) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn, payload ->> 'execution' as execution,"
            + " payload ->> 'response' as response, payload ->> 'where' as \"where\", payload ->> 'marker' as marker"
            + " from outbox where xmin::text = ? and type = ? order by lsn", tx, type);
    }

    private static List<Record> messages(String type, String marker) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn, payload ->> 'execution' as execution,"
            + " payload ->> 'response' as response from outbox"
            + " where type = ? and payload ->> 'marker' = ? order by lsn", type, marker);
    }

    private static int compareLsn(Record a, Record b) {
        return dsl.fetchOne("select sign(?::pg_lsn - ?::pg_lsn)::int",
            a.get("lsn", String.class), b.get("lsn", String.class)).get(0, Integer.class);
    }

    @Test
    void theConfiguredBegin_opensTheFieldsTransaction_aheadOfItsRowAndItsSuccessMessage() {
        var marker = marker();
        var result = execute("mutation { beginWriteOne(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var row = rows(marker).getFirst();
        var tx = row.get("tx", String.class);
        var begin = messagesIn(tx, "Mutation.beginWriteOne.begin");
        var success = messagesIn(tx, "BeginWritten");
        assertThat(begin).as("one begin message, in the row's transaction").hasSize(1);
        assertThat(success).as("one success message, in the same transaction").hasSize(1);
        assertThat(begin.getFirst().get("where", String.class)).isEqualTo("Mutation.beginWriteOne");
        assertThat(begin.getFirst().get("execution", String.class))
            .as("the begin and the success message carry one execution id")
            .isNotBlank().isEqualTo(success.getFirst().get("execution", String.class));
        assertThat(compareLsn(begin.getFirst(), row)).as("the begin message is written before the row").isNegative();
        assertThat(compareLsn(row, success.getFirst())).as("and the row before the success message").isNegative();
    }

    @Test
    void anOverridingBegin_isWrittenInPlaceOfTheConfiguredOne() {
        var marker = marker();
        var result = execute("mutation { beginOverridden(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var tx = rows(marker).getFirst().get("tx", String.class);
        assertThat(messagesIn(tx, "BeginOverridden")).singleElement()
            .satisfies(m -> assertThat(m.get("marker", String.class)).isEqualTo(marker));
        assertThat(messagesIn(tx, "Mutation.beginOverridden.begin")).as("the configured one is not").isEmpty();
    }

    @Test
    void aFieldThatFails_rollsItsBeginMessageBack_andWritesItsErrorMessage() {
        var marker = marker();
        var result = execute("mutation { beginThenThrow(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath).containsExactly(List.of("beginThenThrow"));
        assertThat(rows(marker)).isEmpty();
        var failed = messages("BeginFailed", marker);
        assertThat(failed).hasSize(1);
        assertThat(failed.getFirst().get("response", String.class))
            .as("with no alias the response key is the field's name").isEqualTo("beginThenThrow");
        assertThat(dsl.fetchCount(dsl.selectFrom("outbox").where("type = 'Mutation.beginThenThrow.begin'"
                + " and payload ->> 'execution' = ?", failed.getFirst().get("execution", String.class))))
            .as("no begin message of the execution survives").isZero();
    }

    @Test
    void aServiceThatOwnsItsTransactions_opensEachWithItsBeginMessage_untilOneCommits_thenTheContinuation() {
        var marker = marker();
        var result = execute("mutation { own: beginOwnTransactions(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var rows = rows(marker);
        assertThat(rows).as("its first transaction rolled back, two committed").hasSize(2);
        var first = rows.get(0);
        var second = rows.get(1);
        var begin = messagesIn(first.get("tx", String.class), "Mutation.beginOwnTransactions.begin");
        var continuation = messagesIn(second.get("tx", String.class), "Mutation.beginOwnTransactions.begin.cont");
        assertThat(begin).as("the begin message, written again after the rollback, opens the first that committed")
            .hasSize(1);
        assertThat(continuation).as("the continuation opens the one after").hasSize(1);
        assertThat(compareLsn(begin.getFirst(), first)).isNegative();
        assertThat(compareLsn(continuation.getFirst(), second)).isNegative();
        var success = messages("OwnWritten", marker);
        assertThat(success).as("the success message once the service returned, in a transaction of its own")
            .singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class))
                .isNotIn(first.get("tx", String.class), second.get("tx", String.class)));
        var execution = success.getFirst().get("execution", String.class);
        assertThat(begin.getFirst().get("execution", String.class)).isEqualTo(execution);
        assertThat(continuation.getFirst().get("execution", String.class))
            .as("the execution id joins them").isEqualTo(execution);
        assertThat(List.of(begin.getFirst(), continuation.getFirst(), success.getFirst()))
            .extracting(m -> m.get("response", String.class))
            .as("and the response key, the field's alias, tells this execution of the field from any other")
            .containsOnly("own");
    }

    // ===== @mutation writes =====

    private static String operation() {
        return "Begin" + UUID.randomUUID().toString().replace("-", "");
    }

    /** The begin messages of {@code type} an operation named {@code operation} wrote. */
    private static List<Record> beginsOf(String type, String operation) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn from outbox"
            + " where type = ? and payload ->> 'operation' = ? order by lsn", type, operation);
    }

    @Test
    void aMutationWrite_opensItsTransactionWithItsBeginMessage_aheadOfItsRowAndItsSuccessMessage() {
        var marker = marker();
        var result = execute("mutation { beginInsertMarker(in: {marker: \"" + marker + "\"}) { id } }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var row = rows(marker).getFirst();
        var tx = row.get("tx", String.class);
        var begin = messagesIn(tx, "Mutation.beginInsertMarker.begin");
        var success = messagesIn(tx, "MarkerInserted");
        assertThat(begin).hasSize(1);
        assertThat(success).hasSize(1);
        assertThat(compareLsn(begin.getFirst(), row)).as("the begin message is written before the row").isNegative();
        assertThat(compareLsn(row, success.getFirst())).as("and the row before the success message").isNegative();
    }

    @Test
    void aBulkWrite_writesOneBeginMessage_aheadOfEveryRow() {
        var first = marker();
        var second = marker();
        var operation = operation();
        var result = execute("mutation " + operation + " { beginInsertMarkers(in: [{marker: \"" + first
            + "\"}, {marker: \"" + second + "\"}]) { id } }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var a = rows(first).getFirst();
        var b = rows(second).getFirst();
        assertThat(b.get("tx", String.class)).as("one transaction").isEqualTo(a.get("tx", String.class));
        var begin = beginsOf("Mutation.beginInsertMarkers.begin", operation);
        assertThat(begin).as("one begin message for the call, not one per row").hasSize(1);
        assertThat(begin.getFirst().get("tx", String.class)).isEqualTo(a.get("tx", String.class));
        assertThat(compareLsn(begin.getFirst(), a)).isNegative();
        assertThat(compareLsn(begin.getFirst(), b)).isNegative();
    }

    @Test
    void aDeleteThatMatchesNothing_commitsItsBeginMessage_andWritesNoSuccessMessage() {
        var operation = operation();
        var result = execute("mutation " + operation + " { beginDeleteMarker(in: {id: -1}) }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var begin = beginsOf("Mutation.beginDeleteMarker.begin", operation);
        assertThat(begin).as("the begin message commits with the field").hasSize(1);
        assertThat(messagesIn(begin.getFirst().get("tx", String.class), "MarkerDeleted"))
            .as("and the write matched nothing, so no success message is written").isEmpty();
    }

    @Test
    void aWriteRefusedAtCommit_takesItsBeginMessageWithIt_andWritesItsErrorMessage() {
        var marker = marker();
        var operation = operation();
        var result = execute("mutation " + operation + " { beginInsertOrphan(in: {parentId: -1, marker: \""
            + marker + "\"}) { marker } }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath).containsExactly(List.of("beginInsertOrphan"));
        assertThat(beginsOf("Mutation.beginInsertOrphan.begin", operation))
            .as("the deferred foreign key failed the commit, and the begin message went with it").isEmpty();
        assertThat(messages("OrphanFailed", marker)).hasSize(1);
    }
}
