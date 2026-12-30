package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.outboxbegin.Graphitron;
import no.sikt.graphitron.generated.outboxbegin.schema.GraphitronConnectionInstrumentation;
import no.sikt.graphitron.generated.outboxbegin.schema.GraphitronTransactionProvider;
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
import java.util.Map;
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
        // OutboxEveryMutationExecutionTest writes messages under the same field names, in
        // transactions holding a marker of its own; those are its rows, not this class's.
        dsl.execute("delete from outbox where (payload ->> 'where' like 'Mutation.begin%'"
            + " or payload ->> 'marker' like 'outbox-begin-%' or payload ->> 'operation' like 'Begin%')"
            + " and xmin::text not in"
            + " (select xmin::text from mutation_scope_marker where marker like 'outbox-every-%')");
        dsl.execute("delete from mutation_scope_marker where marker like 'outbox-begin-%'");
        dsl.execute("delete from mutation_scope_deferred_child where marker like 'outbox-begin-%'");
    }

    private static String marker() {
        return "outbox-begin-" + UUID.randomUUID();
    }

    private static ExecutionResult execute(String mutation) {
        return execute(graphql, mutation);
    }

    private static ExecutionResult execute(GraphQL engine, String mutation) {
        return engine.execute(Graphitron.newOwnedExecutionInput(Sources.outboxBegin(CLAIMS, pool)).query(mutation).build());
    }

    /** The messages of {@code type} of the execution {@code execution}, in the order written. */
    private static List<Record> ofExecution(String type, String execution) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn from outbox"
            + " where type = ? and payload ->> 'execution' = ? order by lsn", type, execution);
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
        assertThat(continuation.getFirst().get("where", String.class))
            .as("the continuation restates the begin payload").isEqualTo("Mutation.beginOwnTransactions");
        assertThat(List.of(begin.getFirst(), continuation.getFirst(), success.getFirst()))
            .extracting(m -> m.get("response", String.class))
            .as("and the response key, the field's alias, tells this execution of the field from any other")
            .containsOnly("own");
    }

    @Test
    void anAfterCommitActionsOwnTransaction_opensWithTheContinuation_joinedToTheFieldsExecution() {
        var marker = marker();
        var ran = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        no.sikt.graphitron.rewrite.test.services.AfterCommitService.watch(marker, Graphitron::afterCommit, ran::add);
        try {
            var result = execute("mutation { beginAfterCommitOwn(marker: \"" + marker + "\") }");

            assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
            assertThat(ran).containsExactly("own transaction");
        } finally {
            no.sikt.graphitron.rewrite.test.services.AfterCommitService.forget(marker);
        }
        var rows = rows(marker);
        assertThat(rows).as("the service's transaction, then the action's").hasSize(2);
        var begin = messagesIn(rows.get(0).get("tx", String.class), "Mutation.beginAfterCommitOwn.begin");
        var continuation = messagesIn(rows.get(1).get("tx", String.class), "Mutation.beginAfterCommitOwn.begin.cont");
        assertThat(begin).as("the begin message opens the service's transaction").hasSize(1);
        assertThat(continuation).as("the action's transaction opens with the continuation, not a second begin")
            .hasSize(1);
        assertThat(messagesIn(rows.get(1).get("tx", String.class), "Mutation.beginAfterCommitOwn.begin")).isEmpty();
        assertThat(continuation.getFirst().get("execution", String.class))
            .as("joined to the field's execution").isEqualTo(begin.getFirst().get("execution", String.class));
    }

    @Test
    void aTransactionThatOnlyReads_opensWithItsBeginMessage_whichCommitsAlone() {
        var marker = marker();
        var result = execute("mutation { beginOwnRead(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var success = messages("OwnRead", marker);
        assertThat(success).hasSize(1);
        var begin = ofExecution("Mutation.beginOwnRead.begin", success.getFirst().get("execution", String.class));
        assertThat(begin).as("the transaction that only read committed its begin message").hasSize(1);
        assertThat(begin.getFirst().get("tx", String.class)).as("in the service's transaction, not the success message's")
            .isNotEqualTo(success.getFirst().get("tx", String.class));
        assertThat(dsl.fetchCount(dsl.selectFrom("outbox").where("xmin::text = ?", begin.getFirst().get("tx", String.class))))
            .as("and nothing else").isEqualTo(1);
    }

    @Test
    void aTransactionAskedToBeReadOnly_isSo_andOpensWithItsBeginMessage() {
        var marker = marker();
        var result = execute("mutation { beginOwnReadOnly(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(result.<Map<String, Object>>getData()).containsEntry("beginOwnReadOnly", "on serializable");
        var execution = messages("OwnReadOnly", marker).getFirst().get("execution", String.class);
        assertThat(ofExecution("Mutation.beginOwnReadOnly.begin", execution))
            .as("the message was written before the transaction became read-only, and committed").hasSize(1);
    }

    @Test
    void aNestedTransaction_isASavepoint_andGetsNoMessageOfItsOwn() {
        var marker = marker();
        var result = execute("mutation { beginOwnNested(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        // The savepoint's row carries the subtransaction's id as its xmin, so the outer row names the transaction.
        var rows = rows(marker);
        assertThat(rows).hasSize(2);
        var execution = messages("OwnNested", marker).getFirst().get("execution", String.class);
        var begin = ofExecution("Mutation.beginOwnNested.begin", execution);
        assertThat(begin).as("one begin message, in the outer transaction").singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class)).isEqualTo(rows.getFirst().get("tx", String.class)));
        assertThat(ofExecution("Mutation.beginOwnNested.begin.cont", execution)).as("and no continuation").isEmpty();
    }

    @Test
    void aContextMessageThatFailsToWrite_failsTheTransactionItOpens_andTheFieldsErrorMessageFollows() {
        var marker = marker();
        var result = execute("mutation { refuse: beginOwnRefused(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath).containsExactly(List.of("refuse"));
        assertThat(rows(marker)).as("the transaction failed to begin, so the service wrote nothing").isEmpty();
        assertThat(messages("OwnRefusedFailed", marker)).hasSize(1);

        var accepted = marker();
        assertThat(execute("mutation { beginOwnRefused(marker: \"" + accepted + "\") }").getErrors())
            .as("under another alias the outbox takes it").isEmpty();
        assertThat(rows(accepted)).hasSize(2);
    }

    @Test
    void aFieldThatFailsAfterItsServiceCommitted_keepsItsBeginMessage_andWritesItsErrorMessage() {
        var marker = marker();
        var result = execute("mutation { beginOwnThenThrow(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath).containsExactly(List.of("beginOwnThenThrow"));
        var row = rows(marker).getFirst();
        var failed = messages("OwnThenFailed", marker);
        assertThat(failed).hasSize(1);
        assertThat(ofExecution("Mutation.beginOwnThenThrow.begin", failed.getFirst().get("execution", String.class)))
            .as("the begin message committed with the service's row").singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class)).isEqualTo(row.get("tx", String.class)));
        assertThat(compareLsn(row, failed.getFirst())).as("and the ERROR message follows it").isNegative();
        assertThat(messages("OwnThrown", marker)).as("no success message").isEmpty();
    }

    @Test
    void aSuccessMessageThatFailsToWrite_failsTheField_andWritesItsFailureMessages() {
        var marker = marker();
        var result = execute("mutation { refuse: beginOwnSuccessRefused(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath).containsExactly(List.of("refuse"));
        var row = rows(marker).getFirst();
        assertThat(messages("OwnSuccessRefused", marker)).as("the outbox refused the success message").isEmpty();
        var failed = messages("OwnSuccessFailed", marker);
        assertThat(failed).as("and the failure message is written").hasSize(1);
        assertThat(ofExecution("Mutation.beginOwnSuccessRefused.begin", failed.getFirst().get("execution", String.class)))
            .as("after what the service committed, its begin message included").singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class)).isEqualTo(row.get("tx", String.class)));
    }

    @Test
    void underRollbackOnly_theBeginAndContinuationMessages_areDiscardedWithEverythingElse() {
        var devEngine = GraphQL.newGraphQL(Graphitron.buildSchema(b -> {}))
            .instrumentation(new GraphitronConnectionInstrumentation(
                Graphitron.runtime(SQLDialect.POSTGRES), GraphitronTransactionProvider.CommitPolicy.ROLLBACK_ONLY))
            .build();
        var marker = marker();
        var operation = operation();
        var result = execute(devEngine, "mutation " + operation + " { beginOwnTransactions(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        assertThat(rows(marker)).isEmpty();
        assertThat(inOperation("Mutation.beginOwnTransactions.begin", operation)).isEmpty();
        assertThat(inOperation("Mutation.beginOwnTransactions.begin.cont", operation)).isEmpty();
        assertThat(messages("OwnWritten", marker)).isEmpty();
    }

    @Test
    void aFieldWithoutOutbox_writesNoBeginMessage() {
        var marker = marker();
        var result = execute("mutation { beginNone(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var tx = rows(marker).getFirst().get("tx", String.class);
        assertThat(dsl.fetchCount(dsl.selectFrom("outbox").where("xmin::text = ?", tx))).isZero();
    }

    @Test
    void aValidationRefusalInGraphitronsTransaction_rollsItsBeginMessageBack_andWritesItsErrorMessage() {
        var refused = operation();
        var result = execute("mutation " + refused + " { beginValidated(in: [{title: \"\"}]) { count errors { __typename } } }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        Map<String, Map<String, Object>> data = result.getData();
        assertThat(data.get("beginValidated").get("count")).as("the service did not run").isNull();
        assertThat(inOperation("Mutation.beginValidated.begin", refused)).as("the begin message rolled back").isEmpty();
        assertThat(inOperation("DraftsCounted", refused)).isEmpty();
        assertThat(inOperation("DraftsRefused", refused)).as("the ERROR message is written").hasSize(1);

        var counted = operation();
        assertThat(execute("mutation " + counted + " { beginValidated(in: [{title: \"a\"}]) { count } }").getErrors()).isEmpty();
        var begin = inOperation("Mutation.beginValidated.begin", counted);
        assertThat(begin).hasSize(1);
        assertThat(inOperation("DraftsCounted", counted)).singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class)).isEqualTo(begin.getFirst().get("tx", String.class)));
    }

    // ===== @mutation writes =====

    private static String operation() {
        return "Begin" + UUID.randomUUID().toString().replace("-", "");
    }

    /** The messages of {@code type} an operation named {@code operation} wrote. */
    private static List<Record> inOperation(String type, String operation) {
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
        var begin = inOperation("Mutation.beginInsertMarkers.begin", operation);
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
        var begin = inOperation("Mutation.beginDeleteMarker.begin", operation);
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
        assertThat(inOperation("Mutation.beginInsertOrphan.begin", operation))
            .as("the deferred foreign key failed the commit, and the begin message went with it").isEmpty();
        assertThat(messages("OrphanFailed", marker)).hasSize(1);
    }
}
