package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.outboxeverymutation.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.CloseableDSLContext;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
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
 * Execution-tier coverage for {@code <begin><fields>EVERY_MUTATION</fields>}, against PostgreSQL, on
 * the owned path: the schema {@link OutboxBeginExecutionTest} runs, generated again with every
 * top-level mutation field that can change rows writing the configured begin message, with or
 * without {@code @outbox}. The fields read here carry none, so what they write to {@code outbox} is
 * the begin message and its continuation alone. As there, every row records its transaction id
 * ({@code xmin}) and the WAL insert position it was written at ({@code lsn}).
 *
 * <p>The rows a committed field leaves are a subject here, read back out of band, so the class runs on a
 * database of its own ({@link SakilaDatabase#createSeededDatabase}).
 */
@ExecutionTier
class OutboxEveryMutationExecutionTest {

    /** The database this class commits to, seeded as the shared one is and dropped when the class ends. */
    private static final String DATABASE = "outbox_every_mutation";

    private static final String CLAIMS = "{\"sub\":\"test-user\"}";

    @AutoClose
    static CloseableDSLContext dsl;
    static DataSource pool;
    static GraphQL graphql;

    @BeforeAll
    static void start() {
        SakilaDatabase.createSeededDatabase(DATABASE);
        dsl = DSL.using(SakilaDatabase.tenantUrl(DATABASE), SakilaDatabase.user(), SakilaDatabase.password());
        String url = SakilaDatabase.tenantUrl(DATABASE), user = SakilaDatabase.user(), password = SakilaDatabase.password();
        pool = (DataSource) Proxy.newProxyInstance(OutboxEveryMutationExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> SakilaDatabase.connect(url, user, password);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "outboxEveryMutationDataSource";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        graphql = Graphitron.runtime(SQLDialect.POSTGRES).newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @AfterAll
    static void dropTheDatabase() {
        if (dsl != null) {
            dsl.close();
        }
        SakilaDatabase.dropTenantDatabase(DATABASE);
    }

    private static String marker() {
        return "outbox-every-" + UUID.randomUUID();
    }

    private static String operation() {
        return "Every" + UUID.randomUUID().toString().replace("-", "");
    }

    private static ExecutionResult execute(String mutation) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(Sources.outboxEveryMutation(CLAIMS, pool))
            .query(mutation).build());
    }

    /** The marker rows, in the order written. */
    private static List<Record> rows(String marker) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn from mutation_scope_marker where marker = ? order by lsn", marker);
    }

    /** Every message in transaction {@code tx}, in the order written. */
    private static List<Record> messagesIn(String tx) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn, type, payload ->> 'where' as \"where\""
            + " from outbox where xmin::text = ? order by lsn", tx);
    }

    /** The messages of {@code type} an operation named {@code operation} wrote. */
    private static List<Record> inOperation(String type, String operation) {
        return dsl.fetch("select xmin::text as tx, lsn::text as lsn from outbox"
            + " where type = ? and payload ->> 'operation' = ? order by lsn", type, operation);
    }

    private static int compareLsn(Record a, Record b) {
        return dsl.fetchOne("select sign(?::pg_lsn - ?::pg_lsn)::int",
            a.get("lsn", String.class), b.get("lsn", String.class)).get(0, Integer.class);
    }

    @Test
    void aFieldWithoutOutbox_writesTheConfiguredBeginAheadOfItsRow_andNoOtherMessage() {
        var marker = marker();
        var result = execute("mutation { beginNone(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var row = rows(marker).getFirst();
        var messages = messagesIn(row.get("tx", String.class));
        assertThat(messages).as("the begin message alone, in the row's transaction").singleElement()
            .satisfies(m -> {
                assertThat(m.get("type", String.class)).isEqualTo("Mutation.beginNone.begin");
                assertThat(m.get("where", String.class)).isEqualTo("Mutation.beginNone");
            });
        assertThat(compareLsn(messages.getFirst(), row)).as("written before the row").isNegative();
    }

    @Test
    void aServiceThatOwnsItsTransactionsWithoutOutbox_opensTheFirstWithTheBegin_andTheNextWithTheContinuation() {
        var marker = marker();
        var result = execute("mutation { beginOwnQuiet(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var rows = rows(marker);
        assertThat(rows).as("its first transaction rolled back, two committed").hasSize(2);
        var first = messagesIn(rows.get(0).get("tx", String.class));
        var second = messagesIn(rows.get(1).get("tx", String.class));
        assertThat(first).extracting(m -> m.get("type", String.class))
            .containsExactly("Mutation.beginOwnQuiet.begin");
        assertThat(second).extracting(m -> m.get("type", String.class))
            .containsExactly("Mutation.beginOwnQuiet.begin.cont");
        assertThat(compareLsn(first.getFirst(), rows.get(0))).isNegative();
        assertThat(compareLsn(second.getFirst(), rows.get(1))).isNegative();
    }

    @Test
    void aRoutineWrite_writesTheBeginBeforeTheRoutinesRow_inTheSameTransaction() {
        var marker = marker();
        var result = execute("mutation { beginRoutineMarker(marker: \"" + marker + "\") { marker } }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var row = rows(marker).getFirst();
        var messages = messagesIn(row.get("tx", String.class));
        assertThat(messages).extracting(m -> m.get("type", String.class))
            .containsExactly("Mutation.beginRoutineMarker.begin");
        assertThat(compareLsn(messages.getFirst(), row)).as("written before the routine's row").isNegative();
    }

    @Test
    void theTransactionAnEarlyCommittedWriteReadsItsResultIn_holdsNoBeginMessage() {
        var marker = marker();
        var operation = operation();
        var result = execute("mutation " + operation + " { beginInsertQuiet(in: {marker: \"" + marker
            + "\"}) { id marker } }");

        assertThat(result.getErrors()).as("errors: " + result.getErrors()).isEmpty();
        var row = rows(marker).getFirst();
        assertThat(inOperation("Mutation.beginInsertQuiet.begin", operation))
            .as("one begin message for the execution, in the write's transaction")
            .singleElement()
            .satisfies(m -> assertThat(m.get("tx", String.class)).isEqualTo(row.get("tx", String.class)));
    }

    @Test
    void aFieldThatRollsBack_takesItsBeginMessageWithIt() {
        var marker = marker();
        var operation = operation();
        var result = execute("mutation " + operation + " { beginThenThrowQuiet(marker: \"" + marker + "\") }");

        assertThat(result.getErrors()).extracting(GraphQLError::getPath)
            .containsExactly(List.of("beginThenThrowQuiet"));
        assertThat(rows(marker)).isEmpty();
        assertThat(inOperation("Mutation.beginThenThrowQuiet.begin", operation)).isEmpty();
    }
}
