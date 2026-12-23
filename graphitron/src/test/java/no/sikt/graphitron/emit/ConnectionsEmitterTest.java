package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generated connection classes, compiled as a consumer compiles them and driven: an edge's
 * cursor is the cursor function's answer for its element, a page's info is bounded by its first and
 * last element, the count runs only when it is read, a class has a member for exactly the
 * positions its type fills, and {@code register} wires exactly the position-filling fields, each
 * to its member under its own name, routing the failure of the count and the facets. Read over the
 * {@code scenarios/connection-positions} fact document, and the facets over
 * {@code scenarios/connection-classes}.
 */
@PipelineTier
class ConnectionsEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PKG = "emitted";

    private static ConnectionsQuery.Shapes shapes;

    @BeforeAll
    static void read() {
        shapes = FACTS.read("scenarios/connection-positions", graph -> ConnectionsQuery.read(graph.handle()));
    }

    /**
     * The connection classes of {@code shapes}, compiled. The facets records are stand-ins, empty,
     * since {@link FacetsEmitter} writes them and a connection only names them; the router is the
     * {@link ErrorRouter} stub.
     */
    private static EmittedCodeHarness compile(ConnectionsQuery.Shapes shapes) {
        var units = new HashMap<String, TypeSpec>();
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get(PKG + ".util", PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(PKG + ".util", "Facets"),
            ClassName.get(ErrorRouter.class));
        for (TypeSpec spec : ConnectionsEmitter.emit(shapes, PKG, runtime)) {
            units.put(PKG + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : PageInfoClassGenerator.generate()) {
            units.put(PKG + ".util." + spec.name(), spec);
        }
        var facets = TypeSpec.classBuilder("Facets").addModifiers(Modifier.PUBLIC);
        shapes.connections().stream().map(ConnectionsQuery.Connection::facetsTypeName).filter(Objects::nonNull)
            .forEach(name -> facets.addType(
                TypeSpec.classBuilder(name).addModifiers(Modifier.PUBLIC, Modifier.STATIC).build()));
        units.put(PKG + ".util.Facets", facets.build());
        return EmittedCodeHarness.compileStrictly(units);
    }

    private static List<Record> elements(int... ids) {
        var dsl = DSL.using(SQLDialect.DEFAULT);
        var id = DSL.field("id", Integer.class);
        return Arrays.stream(ids).mapToObj(n -> {
            Record r = dsl.newRecord(id);
            r.set(id, n);
            return r;
        }).toList();
    }

    private static Object invoke(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                return m.invoke(target, args);
            }
        }
        throw new AssertionError(target.getClass().getSimpleName() + " has no member " + name);
    }

    private static List<String> members(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
            .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
            .filter(m -> !java.lang.reflect.Modifier.isStatic(m.getModifiers()))
            .map(Method::getName).sorted().toList();
    }

    @Test
    void theQueryReadsEachTypesPositions() {
        var films = shapes.connections().stream().filter(c -> c.typeName().equals("FilmsConnection"))
            .findFirst().orElseThrow();
        assertThat(films.edgeTypeName()).isEqualTo("FilmsEdge");
        assertThat(films.positions()).contains("EDGES", "PAGE_INFO", "TOTAL_COUNT");
        var actors = shapes.connections().stream().filter(c -> c.typeName().equals("ActorsConnection"))
            .findFirst().orElseThrow();
        assertThat(actors.positions()).contains("EDGES", "PAGE_INFO").doesNotContain("TOTAL_COUNT");
        assertThat(films.pageFreeFields()).as("the count runs on request, reading no page")
            .containsExactly("totalCount");
        assertThat(actors.pageFreeFields()).as("every field of a type with no count reads the page").isEmpty();
        var edge = shapes.edges().stream().filter(e -> e.typeName().equals("FilmsEdge"))
            .findFirst().orElseThrow();
        assertThat(edge.positions()).contains("NODE", "CURSOR");
    }

    @Test
    void aClassHasAMemberForEachPositionItsTypeFillsAndNoOther() throws Exception {
        try (var harness = compile(shapes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var films = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("FilmsConnection"))
                .findFirst().orElseThrow();
            var actors = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("ActorsConnection"))
                .findFirst().orElseThrow();
            var edge = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("FilmsEdge"))
                .findFirst().orElseThrow();
            assertThat(members(films)).containsExactly("edges", "pageInfo", "totalCount");
            assertThat(members(actors)).containsExactly("edges", "pageInfo");
            assertThat(members(edge)).containsExactly("cursor", "node");
        }
    }

    @Test
    void aPagesEdgesPageInfoAndCountReadTheClosure() throws Exception {
        try (var harness = compile(shapes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var films = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("FilmsConnection"))
                .findFirst().orElseThrow();
            var counted = new AtomicInteger();
            Function<Record, String> cursorOf = r -> "c" + r.get(0);
            Function<Object, Integer> countOf = env -> {
                counted.incrementAndGet();
                return 42;
            };
            var page = films.getConstructors()[0].newInstance(elements(1, 2, 3), true, false, cursorOf, countOf);

            var edges = (List<?>) invoke(page, "edges");
            assertThat(edges).hasSize(3);
            assertThat(invoke(edges.get(1), "cursor")).isEqualTo("c2");
            assertThat(((Record) invoke(edges.get(2), "node")).get(0)).isEqualTo(3);

            var info = invoke(page, "pageInfo");
            assertThat(invoke(info, "hasNextPage")).isEqualTo(true);
            assertThat(invoke(info, "hasPreviousPage")).isEqualTo(false);
            assertThat(invoke(info, "startCursor")).isEqualTo("c1");
            assertThat(invoke(info, "endCursor")).isEqualTo("c3");

            assertThat(counted).as("the count runs only when read").hasValue(0);
            assertThat(invoke(page, "totalCount", new Object[] {null})).isEqualTo(42);
            assertThat(counted).hasValue(1);
        }
    }

    @Test
    void anEmptyPageHasNoCursors() throws Exception {
        try (var harness = compile(shapes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var actors = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("ActorsConnection"))
                .findFirst().orElseThrow();
            Function<Record, String> cursorOf = r -> "c" + r.get(0);
            var page = actors.getConstructors()[0].newInstance(List.of(), false, false, cursorOf);
            var info = invoke(page, "pageInfo");
            assertThat(invoke(info, "startCursor")).isNull();
            assertThat(invoke(info, "endCursor")).isNull();
            assertThat((List<?>) invoke(page, "edges")).isEmpty();
        }
    }

    @Test
    void registerWiresExactlyThePositionFillingFieldsToTheirMembers() throws Exception {
        try (var harness = compile(shapes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var registry = graphql.schema.GraphQLCodeRegistry.newCodeRegistry();
            outer.getMethod("register", graphql.schema.GraphQLCodeRegistry.Builder.class).invoke(null, registry);

            for (var coordinate : List.of("FilmsConnection.edges", "FilmsConnection.pageInfo",
                    "FilmsConnection.totalCount", "FilmsEdge.node", "FilmsEdge.cursor",
                    "ActorsConnection.edges", "ActorsConnection.pageInfo", "ActorsEdge.node",
                    "ActorsEdge.cursor")) {
                assertThat(registry.hasDataFetcher(coordinates(coordinate))).as(coordinate).isTrue();
            }
            // A field an author added fills no position, and a position the type does not fill
            // has no field to register.
            for (var coordinate : List.of("FilmsConnection.label", "FilmsEdge.rank",
                    "ActorsConnection.totalCount", "FilmsConnection.nodes")) {
                assertThat(registry.hasDataFetcher(coordinates(coordinate))).as(coordinate).isFalse();
            }

            var films = Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals("FilmsConnection"))
                .findFirst().orElseThrow();
            Function<Record, String> cursorOf = r -> "c" + r.get(0);
            Function<Object, Integer> countOf = env -> 7;
            var page = films.getConstructors()[0].newInstance(elements(4, 5), false, true, cursorOf, countOf);
            var built = registry.build();
            assertThat(fetch(built, "FilmsConnection.totalCount", page)).isEqualTo(7);
            var edges = (List<?>) fetch(built, "FilmsConnection.edges", page);
            assertThat(edges).hasSize(2);
            assertThat(fetch(built, "FilmsEdge.cursor", edges.get(0))).isEqualTo("c4");
            assertThat(((Record) fetch(built, "FilmsEdge.node", edges.get(1))).get(0)).isEqualTo(5);
            var info = fetch(built, "FilmsConnection.pageInfo", page);
            assertThat(invoke(info, "hasPreviousPage")).isEqualTo(true);
        }
    }

    /**
     * A count is a statement of its own, so it can fail while the page stands: the count's failure is
     * the error router's to answer, and the edges of the same connection still answer.
     */
    @Test
    void registerRoutesAFailedCount_andTheEdgesStillAnswer() throws Exception {
        try (var harness = compile(shapes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var built = registered(outer);
            Function<Record, String> cursorOf = r -> "c" + r.get(0);
            Function<Object, Integer> failing = env -> {
                throw new IllegalStateException("no count");
            };
            var broken = connection(outer, "FilmsConnection")
                .newInstance(elements(4, 5), false, false, cursorOf, failing);

            assertThat(routedMessage(fetch(built, "FilmsConnection.totalCount", broken)))
                .isEqualTo("redacted: no count");
            assertThat((List<?>) fetch(built, "FilmsConnection.edges", broken)).hasSize(2);
        }
    }

    /**
     * The members no connection of {@code scenarios/connection-positions} fills, nodes and facets,
     * over the faceted connection of {@code scenarios/connection-classes}, which fills every
     * position: what register hands each field. Its facets field's failure is routed as its count's is.
     */
    @Test
    void registerHandsNodesAndFacetsTheirMembers_andRoutesAFailedFacets() throws Exception {
        var classes = FACTS.read("scenarios/connection-classes", graph -> ConnectionsQuery.read(graph.handle()));
        var faceted = classes.connections().stream()
            .filter(c -> c.typeName().equals("QueryFilmsByTitleConnection")).findFirst().orElseThrow();
        assertThat(faceted.positions()).contains("EDGES", "NODES", "PAGE_INFO", "TOTAL_COUNT", "FACETS");
        try (var harness = compile(classes)) {
            var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
            var built = registered(outer);
            var facetsRecord = harness.load(PKG + ".util.Facets$" + faceted.facetsTypeName())
                .getDeclaredConstructor().newInstance();
            Function<Record, String> cursorOf = r -> "c" + r.get(0);
            Function<Object, Integer> countOf = env -> 3;
            Function<Object, Object> facetsOf = env -> facetsRecord;
            Function<Object, Object> failing = env -> {
                throw new IllegalStateException("no facets");
            };
            var constructor = connection(outer, faceted.typeName());
            var page = constructor.newInstance(elements(8, 9), false, false, cursorOf, countOf, facetsOf);
            var broken = constructor.newInstance(elements(8), false, false, cursorOf, countOf, failing);

            assertThat(((List<?>) fetch(built, "QueryFilmsByTitleConnection.nodes", page)))
                .extracting(r -> ((Record) r).get(0)).containsExactly(8, 9);
            assertThat(fetch(built, "QueryFilmsByTitleConnection.facets", page)).isSameAs(facetsRecord);
            assertThat(routedMessage(fetch(built, "QueryFilmsByTitleConnection.facets", broken)))
                .isEqualTo("redacted: no facets");
            assertThat(fetch(built, "QueryFilmsByTitleConnection.totalCount", page)).isEqualTo(3);
            var edges = (List<?>) fetch(built, "QueryFilmsByTitleConnection.edges", page);
            assertThat(fetch(built, faceted.edgeTypeName() + ".cursor", edges.get(1))).isEqualTo("c9");
            assertThat(((Record) fetch(built, faceted.edgeTypeName() + ".node", edges.get(0))).get(0)).isEqualTo(8);
            assertThat(invoke(fetch(built, "QueryFilmsByTitleConnection.pageInfo", page), "endCursor"))
                .isEqualTo("c9");
        }
    }

    /** The registry {@code register} fills. */
    private static graphql.schema.GraphQLCodeRegistry registered(Class<?> outer) throws Exception {
        var registry = graphql.schema.GraphQLCodeRegistry.newCodeRegistry();
        outer.getMethod("register", graphql.schema.GraphQLCodeRegistry.Builder.class).invoke(null, registry);
        return registry.build();
    }

    private static java.lang.reflect.Constructor<?> connection(Class<?> outer, String typeName) {
        return Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals(typeName))
            .findFirst().orElseThrow().getConstructors()[0];
    }

    /** The message of the one error the {@link ErrorRouter} stub answered with, and no data beside it. */
    private static String routedMessage(Object fetched) {
        assertThat(fetched).isInstanceOf(graphql.execution.DataFetcherResult.class);
        var result = (graphql.execution.DataFetcherResult<?>) fetched;
        assertThat(result.getData()).isNull();
        assertThat(result.getErrors()).hasSize(1);
        return result.getErrors().get(0).getMessage();
    }

    private static graphql.schema.FieldCoordinates coordinates(String coordinate) {
        var parts = coordinate.split("\\.");
        return graphql.schema.FieldCoordinates.coordinates(parts[0], parts[1]);
    }

    private static Object fetch(graphql.schema.GraphQLCodeRegistry registry, String coordinate, Object source)
            throws Exception {
        var parts = coordinate.split("\\.");
        var type = graphql.schema.GraphQLObjectType.newObject().name(parts[0])
            .field(graphql.schema.GraphQLFieldDefinition.newFieldDefinition().name(parts[1])
                .type(graphql.Scalars.GraphQLString))
            .build();
        var fetcher = registry.getDataFetcher(type, type.getFieldDefinition(parts[1]));
        return fetcher.get(graphql.schema.DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(source).build());
    }
}
