package no.sikt.graphitron.rewrite.generated;

import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.DataFetchingFieldSelectionSet;
import graphql.schema.SelectedField;
import no.sikt.graphitron.generated.facts.connection_producers.Graphitron;
import no.sikt.graphitron.generated.facts.connection_producers.fetchers.AddressFetchers;
import no.sikt.graphitron.generated.facts.connection_producers.fetchers.FilmFetchers;
import no.sikt.graphitron.generated.facts.connection_producers.fetchers.QueryFetchers;
import no.sikt.graphitron.generated.facts.connection_producers.orders.public_.FilmOrders;
import no.sikt.graphitron.generated.facts.connection_producers.schema.FetcherErrorLog;
import no.sikt.graphitron.generated.facts.connection_producers.util.ConnectionHelper;
import no.sikt.graphitron.generated.facts.connection_producers.util.Connections;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Field;
import org.jooq.Param;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.ACTOR;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The connection producers of the fact scenario {@code connection-producers.graphqls}, called
 * directly against the shared database: the root producer and the batched one each return the
 * generated connection class its type names, whose edges carry cursors that decode back to the
 * element's key, whose page info is bounded by its first and last element, and whose count runs
 * only when read. The batched producer's parents share one count statement. The same holds over
 * the union {@code Occupant = Customer | Staff}, whose producers page the participants' keys in one
 * statement, ordered by key and then type name, and select each participant type's rows in one
 * statement of its own. Every read is over seeded rows: films 1 to 3, and their actors {1, 2},
 * {1, 3} and {1}; addresses 1 to 4, and their occupants customers {1, 4}, customers {2, 5} with
 * staff 2, customer 3 with staff 1, and none. One request is sent through the facade, for what a
 * client reads when the batch's count fails.
 */
@ExecutionTier
class ConnectionProducersExecutionTest {

    /** A context over the shared database that counts the statements it runs. */
    private static DSLContext counting(AtomicInteger statements) {
        return TestDatabase.dsl().configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    statements.incrementAndGet();
                }
            }))
            .dsl();
    }

    /**
     * A selection reading the page through {@code pageInfo} alone, so the producer fetches its page
     * while selecting no node field: the page still selects its order's cursor fields.
     */
    private static DataFetchingFieldSelectionSet pageInfoSelected() {
        var pageInfo = (SelectedField) Proxy.newProxyInstance(
            SelectedField.class.getClassLoader(), new Class<?>[] {SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName" -> "pageInfo";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (DataFetchingFieldSelectionSet) Proxy.newProxyInstance(
            DataFetchingFieldSelectionSet.class.getClassLoader(), new Class<?>[] {DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields" -> List.of(pageInfo);
                case "getFields" -> List.of();
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static DataFetchingEnvironment env(DSLContext dsl, Map<String, Object> arguments) {
        var input = Graphitron.newExecutionInput(dsl).query("{ films { totalCount } }").build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(input.getGraphQLContext())
            .dataLoaderRegistry(input.getDataLoaderRegistry())
            .arguments(arguments)
            .selectionSet(pageInfoSelected())
            .build();
    }

    /**
     * A node's film key: the root reads its default order, the film key alone, through the order's
     * carrier, so the node carries the key under the carrier's cursor field, the column itself.
     */
    private static Integer filmKeyOf(Record node) {
        return (Integer) node.get(FilmOrders.query$films(FILM).cursorFields().get(0));
    }

    private static int keyOf(String cursor, Field<Integer> column) {
        Field<?>[] seek = ConnectionHelper.decodeCursor(cursor, List.of(column));
        return (Integer) ((Param<?>) seek[0]).getValue();
    }

    /**
     * The root pages in its default order, the film key, a plain column of the table, and the client
     * selects no node field: the page still selects the key, and under the column's own name, not a
     * positional alias, since a computed column rendered by name in {@code ORDER BY} needs a select-list
     * alias of that name.
     */
    @Test
    void aRootConnectionInItsDefaultOrderSelectsItsPlainOrderColumnUnderItsOwnName() {
        var arguments = new HashMap<String, Object>();
        arguments.put("filmIds", List.of(1, 2, 3));
        arguments.put("first", 2);
        var dsl = TestDatabase.dsl();
        Connections.FilmsConnection page = QueryFetchers.films$Rows(dsl, env(dsl, arguments));

        assertThat(page.nodes()).hasSize(2).allSatisfy(node ->
            assertThat(node.fields()).extracting(Field::getName).contains(FILM.FILM_ID.getName())
                .noneMatch(name -> name.startsWith(ConnectionHelperClassGenerator.CURSOR_TEXT_PREFIX)));
        assertThat(page.nodes()).extracting(node -> node.get(FILM.FILM_ID.getName(), Integer.class))
            .containsExactly(1, 2);
    }

    @Test
    void theRootProducerBuildsItsConnection_andCountsOnlyWhenRead() {
        var statements = new AtomicInteger();
        var dsl = counting(statements);
        var arguments = new HashMap<String, Object>();
        arguments.put("filmIds", List.of(1, 2, 3));
        arguments.put("first", 2);
        var env = env(dsl, arguments);

        Connections.FilmsConnection page = QueryFetchers.films$Rows(dsl, env);
        assertThat(statements).as("the page is one statement").hasValue(1);

        var edges = page.edges();
        assertThat(edges).hasSize(2);
        assertThat(edges.stream().map(e -> keyOf(e.cursor(), FILM.FILM_ID)).toList()).containsExactly(1, 2);
        assertThat(edges.stream().map(e -> filmKeyOf(e.node())).toList()).containsExactly(1, 2);
        assertThat(page.nodes()).extracting(ConnectionProducersExecutionTest::filmKeyOf).containsExactly(1, 2);
        var info = page.pageInfo();
        assertThat(info.hasNextPage()).isTrue();
        assertThat(info.hasPreviousPage()).isFalse();
        assertThat(info.startCursor()).isEqualTo(edges.get(0).cursor());
        assertThat(info.endCursor()).isEqualTo(edges.get(1).cursor());
        assertThat(statements).as("nothing read so far runs a statement").hasValue(1);

        assertThat(page.totalCount(env)).isEqualTo(3);
        assertThat(statements).as("reading the count runs it once").hasValue(2);

        // The next page, after the last cursor: film 3 alone, with a page behind it.
        arguments.put("after", info.endCursor());
        Connections.FilmsConnection next = QueryFetchers.films$Rows(dsl, env(dsl, arguments));
        assertThat(next.nodes()).extracting(ConnectionProducersExecutionTest::filmKeyOf).containsExactly(3);
        assertThat(next.pageInfo().hasNextPage()).isFalse();
        assertThat(next.pageInfo().hasPreviousPage()).isTrue();
    }

    @Test
    void theBatchedProducerBuildsOneConnectionPerParent_andCountsTheBatchInOneStatement() {
        var statements = new AtomicInteger();
        var dsl = counting(statements);
        var env = env(dsl, Map.of("first", 1));

        var films = List.of(film(1), film(2), film(3));
        Map<Record1<Integer>, Connections.ActorsConnection> byFilm =
            FilmFetchers.actors$Load(new java.util.LinkedHashSet<>(films), env, dsl);
        var pages = films.stream().map(byFilm::get).toList();
        assertThat(statements).as("the batch's pages are one statement").hasValue(1);

        assertThat(pages).hasSize(3);
        assertThat(pages.stream().map(p -> p.edges().stream()
                .map(e -> keyOf(e.cursor(), ACTOR.ACTOR_ID)).toList()).toList())
            .containsExactly(List.of(1), List.of(1), List.of(1));
        assertThat(pages.stream().map(p -> p.pageInfo().hasNextPage()).toList())
            .containsExactly(true, true, false);
        assertThat(statements).as("nothing read so far runs a statement").hasValue(1);

        assertThat(pages.stream().map(p -> p.totalCount(env)).toList()).containsExactly(2, 2, 1);
        assertThat(statements).as("every parent's count is one grouped statement").hasValue(2);
    }

    /**
     * What a client reads when a batch's count fails: every film keeps its page and answers a null
     * count with a redacted error of its own, and the three errors quote the one reference the
     * failure was logged under. The count is failed by when it runs, inside {@code totalCount}'s own
     * fetcher, and not by its SQL.
     */
    @Test
    void aFailedBatchCount_isARedactedErrorPerParent_oneReference_andEveryPageStands() {
        var insideCount = new AtomicBoolean();
        var dsl = TestDatabase.dsl().configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    if (insideCount.get()) {
                        throw new DataAccessException("SQL [select the count]; ERROR: the count failed");
                    }
                }
            }))
            .dsl();
        var flaggingCount = new SimplePerformantInstrumentation() {
            @Override
            public DataFetcher<?> instrumentDataFetcher(DataFetcher<?> fetcher,
                    InstrumentationFieldFetchParameters parameters, InstrumentationState state) {
                if (!"totalCount".equals(parameters.getEnvironment().getField().getName())) {
                    return fetcher;
                }
                return env -> {
                    insideCount.set(true);
                    try {
                        return fetcher.get(env);
                    } finally {
                        insideCount.set(false);
                    }
                };
            }
        };
        record Unmatched(Throwable thrown, String reference) {}
        var logged = new CopyOnWriteArrayList<Unmatched>();
        FetcherErrorLog log = (thrown, reference, env) -> logged.add(new Unmatched(thrown, reference));

        var input = Graphitron.newExecutionInput(dsl)
            .graphQLContext(context -> context.put(FetcherErrorLog.class, log))
            .query("""
                { films(filmIds: [1, 2, 3], first: 3) {
                    nodes { actors(first: 1) { totalCount edges { node { actorId } } } }
                } }
                """)
            .build();

        var result = Graphitron.newGraphQL().instrumentation(flaggingCount).build().execute(input);

        assertThat(result.getErrors()).extracting(error -> error.getPath()).containsExactlyInAnyOrder(
            List.of("films", "nodes", 0, "actors", "totalCount"),
            List.of("films", "nodes", 1, "actors", "totalCount"),
            List.of("films", "nodes", 2, "actors", "totalCount"));
        assertThat(result.getErrors()).extracting(error -> error.getMessage()).allSatisfy(message ->
            assertThat(message).matches("An error occurred\\. Reference: [0-9a-f-]{36}\\."));
        assertThat(logged).as("the batch's failure is logged once, under the reference every error quotes")
            .singleElement().satisfies(record -> {
                assertThat(record.thrown()).hasMessage("SQL [select the count]; ERROR: the count failed");
                assertThat(result.getErrors()).extracting(error -> error.getMessage())
                    .containsOnly("An error occurred. Reference: " + record.reference() + ".");
            });

        var actors = new HashMap<String, Object>();
        actors.put("totalCount", null);
        actors.put("edges", List.of(Map.of("node", Map.of("actorId", 1))));
        var film = Map.of("actors", actors);
        assertThat(result.<Map<String, Object>>getData())
            .isEqualTo(Map.of("films", Map.of("nodes", List.of(film, film, film))));
    }

    /** A film's key, as the frame reads it off the parent's row. */
    private static Record1<Integer> film(int id) {
        return DSL.using(SQLDialect.POSTGRES).newRecord(DSL.field(DSL.name("film_id"), Integer.class)).values(id);
    }

    /** The key and type an occupant's cursor decodes back to, as {@code Customer 2}. */
    private static String occupantOf(String cursor) {
        Field<?>[] seek = ConnectionHelper.decodeCursor(cursor, List.of(
            DSL.field(DSL.name("__pk0__"), Integer.class), DSL.field(DSL.name("__typename"), String.class)));
        return ((Param<?>) seek[1]).getValue() + " " + ((Param<?>) seek[0]).getValue();
    }

    /** The occupant a node is, read off the type and key the producer selected it by. */
    private static String occupantOf(Record node) {
        return node.get("__typename", String.class) + " " + node.get("__pk0__", Integer.class);
    }

    @Test
    void thePolymorphicRootProducerBuildsItsConnection_andCountsOnlyWhenRead() {
        var statements = new AtomicInteger();
        var dsl = counting(statements);
        var arguments = new HashMap<String, Object>();
        arguments.put("addressIds", List.of(2, 3));
        arguments.put("first", 3);
        var env = env(dsl, arguments);

        var result = QueryFetchers.occupants(env);
        assertThat(result.getErrors()).isEmpty();
        Connections.QueryOccupantsConnection page = result.getData();
        assertThat(statements).as("the keys are one statement and each participant type's rows one more")
            .hasValue(3);

        var edges = page.edges();
        assertThat(edges.stream().map(e -> occupantOf(e.cursor())).toList())
            .containsExactly("Staff 1", "Customer 2", "Staff 2");
        assertThat(edges.stream().map(e -> occupantOf(e.node())).toList())
            .containsExactly("Staff 1", "Customer 2", "Staff 2");
        var info = page.pageInfo();
        assertThat(info.hasNextPage()).isTrue();
        assertThat(info.hasPreviousPage()).isFalse();
        assertThat(info.startCursor()).isEqualTo(edges.get(0).cursor());
        assertThat(info.endCursor()).isEqualTo(edges.get(2).cursor());
        assertThat(statements).as("nothing read so far runs a statement").hasValue(3);

        assertThat(page.totalCount(env)).isEqualTo(5);
        assertThat(statements).as("reading the count runs it once").hasValue(4);

        // The next page, after the last cursor: the two customers left, with a page behind them.
        arguments.put("after", info.endCursor());
        Connections.QueryOccupantsConnection next = QueryFetchers.occupants(env(dsl, arguments)).getData();
        assertThat(next.edges().stream().map(e -> occupantOf(e.node())).toList())
            .containsExactly("Customer 3", "Customer 5");
        assertThat(next.pageInfo().hasNextPage()).isFalse();
        assertThat(next.pageInfo().hasPreviousPage()).isTrue();
    }

    /**
     * The store's batched load over participants each on a table of its own pages each parent in
     * Graphitron 9.4's order, by the participant's name and then its row's key, its cursor 9.4's.
     */
    @Test
    void thePolymorphicBatchedProducerBuildsOneConnectionPerParent_andCountsTheBatchInOneStatement() {
        var statements = new AtomicInteger();
        var dsl = counting(statements);
        var env = env(dsl, Map.of("first", 2));

        var addresses = List.of(address(1), address(2), address(3), address(4));
        Map<Record1<Integer>, Connections.AddressOccupantsConnection> byAddress =
            AddressFetchers.occupants$Load(new java.util.LinkedHashSet<>(addresses), env, dsl);
        var pages = addresses.stream().map(byAddress::get).toList();
        assertThat(statements)
            .as("the batch's pages are one statement and each participant type's rows one more")
            .hasValue(3);

        assertThat(pages.stream().map(p -> p.edges().stream().map(e -> typedOccupantOf(e.cursor())).toList()).toList())
            .containsExactly(
                List.of("Customer 1", "Customer 4"),
                List.of("Customer 2", "Customer 5"),
                List.of("Customer 3", "Staff 1"),
                List.of());
        assertThat(pages.stream().map(p -> p.edges().stream().map(e -> occupantOf(e.node())).toList()).toList())
            .containsExactly(
                List.of("Customer 1", "Customer 4"),
                List.of("Customer 2", "Customer 5"),
                List.of("Customer 3", "Staff 1"),
                List.of());
        assertThat(pages.stream().map(p -> p.pageInfo().hasNextPage()).toList())
            .containsExactly(false, true, false, false);
        assertThat(statements).as("nothing read so far runs a statement").hasValue(3);

        assertThat(pages.stream().map(p -> p.totalCount(env)).toList()).containsExactly(2, 3, 2, 0);
        assertThat(statements).as("every parent's count is one grouped statement").hasValue(4);

        // The second address's next page, after its last cursor: staff 2 alone.
        var after = new HashMap<String, Object>();
        after.put("first", 2);
        after.put("after", pages.get(1).pageInfo().endCursor());
        var next = AddressFetchers.occupants$Load(new java.util.LinkedHashSet<>(List.of(address(2))), env(dsl, after), dsl)
            .get(address(2));
        assertThat(next.edges().stream().map(e -> occupantOf(e.node())).toList()).containsExactly("Staff 2");
        assertThat(next.pageInfo().hasNextPage()).isFalse();
        assertThat(next.pageInfo().hasPreviousPage()).isTrue();
    }

    private static Record1<Integer> address(int id) {
        return DSL.using(SQLDialect.POSTGRES).newRecord(DSL.field(DSL.name("address_id"), Integer.class)).values(id);
    }

    /** The type and key a cursor over participants on tables of their own decodes back to. */
    private static String typedOccupantOf(String cursor) {
        Field<?>[] seek = ConnectionHelper.decodeTypedCursor(cursor, List.of(
            DSL.field(DSL.name("__typename"), String.class), DSL.field(DSL.name("__pk0__"), Integer.class)));
        return ((Param<?>) seek[0]).getValue() + " " + ((Param<?>) seek[1]).getValue();
    }
}
