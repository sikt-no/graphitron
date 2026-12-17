package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Routines;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link RootReadEmitter}'s routine bodies whose parameters take a node id's key column, emitted from
 * the store's facts through {@link RoutineArgumentEmitter}, compiled as a consumer compiles them and run
 * against PostgreSQL: an id read through an input object and decoded into the actor's key column the
 * routine takes, an id left out of its filter and a filter left out reaching the routine as null, which
 * {@code films_for_actor_or_all} reads as every actor, and a malformed id or one of another type failing
 * the field before the routine runs. The projection units, the selection scaffold and the condition
 * methods are stubbed; the node-id encoder, the client exception and the order methods are the generated
 * ones. Read over the {@code scenarios/argmapping-key-column} fact document.
 *
 * <p>Over the {@code scenarios/root-routine-page} fact document, a routine read through the same
 * connection and order code a table's read takes: the routine's own rows paged forward and backward
 * by their cursors and counted, the films a step from the result reaches paged in film's key order and
 * counted over the joined chain, the result read in the order the {@code @orderBy} argument chooses
 * either way, and a step written as a condition alone joining on it. Emitted into a package of its own,
 * since both documents order {@code films_for_actor}'s result.
 */
@ExecutionTier
class RootReadEmitterRoutineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "rootroutine";
    private static final ClassName CONTEXT = ClassName.get(PACKAGE + ".schema", "GraphitronContext");

    private static final RootReadEmitter.Names NAMES = names(PACKAGE);

    private static final String PAGE_PACKAGE = "rootroutinepage";
    private static final RootReadEmitter.Names PAGE_NAMES = names(PAGE_PACKAGE);
    private static final ClassName PAGE_CONTEXT = ClassName.get(PAGE_PACKAGE + ".schema", "GraphitronContext");

    private static RootReadEmitter.Names names(String pkg) {
        return new RootReadEmitter.Names() {
            @Override
            public String launcherMethod(String parentType, String fieldName) {
                return fieldName;
            }

            @Override
            public String orderByHelper(String parentType, String fieldName) {
                return fieldName + "OrderBy";
            }

            @Override
            public ClassName conditionsClass(String parentType) {
                return ClassName.get(pkg, "Conditions");
            }

            @Override
            public String conditionMethod(String parentType, String fieldName) {
                return fieldName + "Condition";
            }


            @Override

            public String facetBaseConditionMethod(String parentType, String fieldName) {

                return fieldName + "FacetBaseCondition";

            }


            @Override

            public String facetConditionMethod(String parentType, String fieldName, String facet) {

                return fieldName + "Facet_" + facet + "Condition";

            }

            @Override
            public ClassName projectionUnit(String typeName) {
                return ClassName.get(pkg, typeName);
            }

            @Override
            public ClassName selectionOccurrences() {
                return ClassName.get(pkg, "SelectionOccurrences");
            }

            @Override
            public ClassName connectionHelper() {
                return ClassName.get(pkg + ".util", ConnectionHelperClassGenerator.CLASS_NAME);
            }

            @Override
            public ClassName orderByResult() {
                return ClassName.get(pkg + ".util", OrderByResultClassGenerator.CLASS_NAME);
            }

            @Override
            public String outputPackage() {
                return pkg;
            }
        };
    }

    private static final OrderByHelperEmitter.Names PAGE_HELPER_NAMES = new OrderByHelperEmitter.Names() {
        @Override
        public String orderByHelper(String parentType, String fieldName) {
            return PAGE_NAMES.orderByHelper(parentType, fieldName);
        }

        @Override
        public ClassName orderByResult() {
            return PAGE_NAMES.orderByResult();
        }
    };

    private static final List<String> PAGE_ROOTS = List.of("filmsForActorPage", "catalogFilmsForActorPage",
        "filmsForActorSorted", "filmsForActorJoined");

    private static final List<String> ROOTS = List.of("actorFilmsFiltered", "filmsForOptionalActor",
        "filmsForOptionalActorFilter");

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;
    private static Method encode;
    private static EmittedCodeHarness pageHarness;
    private static Map<String, Method> pageBodies;
    private static Class<?> pageContext;

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read("scenarios/argmapping-key-column", graph -> new Read(RootQuery.read(graph.handle()),
            OrderMethodQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var conditions = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        for (var field : ROOTS) {
            var root = (RootQuery.Emitted) read.roots().get("Query." + field);
            var rendered = RootReadEmitter.render(root, NAMES, null);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            if (root.condition() != null) {
                conditions.addMethod(conditionStub(root));
            }
        }

        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PACKAGE, host.build()).build());
        units.add(JavaFile.builder(PACKAGE, conditions.build()).build());
        units.add(JavaFile.builder(PACKAGE, projectionStub("ActorFilm", "FilmsForActor")).build());
        units.add(JavaFile.builder(PACKAGE, projectionStub("Film", "Film")).build());
        units.add(JavaFile.builder(PACKAGE, selectionStub()).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", contextStub(CONTEXT)).build());
        // The orders units the bodies in their default order call, and the carrier those return.
        units.addAll(OrderMethodEmitter.render(read.orders(), PACKAGE, PACKAGE + ".util"));
        int arity = read.orders().stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        units.add(JavaFile.builder(PACKAGE + ".util", OrderedEmitter.render(arity, NAMES.connectionHelper())).build());
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, false, OptionalInt.empty())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : NodeIdEncoderClassGenerator.generate(List.of(), PACKAGE, List.of())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory("rootroutine");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        bodies = new HashMap<>();
        for (var m : harness.load(PACKAGE + ".Bodies").getDeclaredMethods()) {
            m.setAccessible(true);
            bodies.put(m.getName(), m);
        }
        encode = harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME)
            .getMethod("encode", String.class, Object[].class);
        emitPages();
    }

    private record Read(Map<String, RootQuery.Result> roots, List<OrderMethodQuery.Order> orders) {}

    private record PageRead(Map<String, RootQuery.Result> roots, ConnectionsQuery.Shapes shapes,
                            ConnectionsQuery.FieldConnections byField, List<OrderMethodQuery.Order> orders) {}

    /** The routine reads of {@code scenarios/root-routine-page}, through the table path's connection and order code. */
    private static void emitPages() throws Exception {
        var read = FACTS.read("scenarios/root-routine-page", graph -> new PageRead(RootQuery.read(graph.handle()),
            ConnectionsQuery.read(graph.handle()), ConnectionsQuery.byField(graph.handle()),
            OrderMethodQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        for (var field : PAGE_ROOTS) {
            var root = (RootQuery.Emitted) read.roots().get("Query." + field);
            var connection = root.pageSize() == null ? null : read.byField().at("Query", field);
            var rendered = RootReadEmitter.render(root, PAGE_NAMES, connection);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            if (root.choice() != null) {
                host.addMethod(OrderByHelperEmitter.render(root, PAGE_HELPER_NAMES));
            }
        }
        var util = PAGE_PACKAGE + ".util";
        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PAGE_PACKAGE, host.build()).build());
        units.add(JavaFile.builder(PAGE_PACKAGE, projectionStub("ActorFilm", "FilmsForActor")).build());
        units.add(JavaFile.builder(PAGE_PACKAGE, projectionStub("Film", "Film")).build());
        units.add(JavaFile.builder(PAGE_PACKAGE, selectionStub()).build());
        units.add(JavaFile.builder(PAGE_PACKAGE + ".schema", contextStub(PAGE_CONTEXT)).build());
        units.addAll(OrderMethodEmitter.render(read.orders(), PAGE_PACKAGE, util));
        int arity = read.orders().stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        units.add(JavaFile.builder(util, OrderedEmitter.render(arity, PAGE_NAMES.connectionHelper())).build());
        var runtime = new ConnectionsEmitter.Runtime(ClassName.get(util, PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(util, "Facets"), ClassName.get(PAGE_PACKAGE + ".schema", "ErrorRouter"));
        for (var spec : ConnectionsEmitter.emit(read.shapes(), PAGE_PACKAGE, runtime)) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : ConnectionHelperClassGenerator.generate(PAGE_PACKAGE, false, OptionalInt.empty())) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : NodeIdEncoderClassGenerator.generate(List.of(), PAGE_PACKAGE, List.of())) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(util, spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PAGE_PACKAGE + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory("rootroutinepage");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        pageHarness = EmittedCodeHarness.compileFilesStrictly(files);
        pageBodies = new HashMap<>();
        for (var m : pageHarness.load(PAGE_PACKAGE + ".Bodies").getDeclaredMethods()) {
            m.setAccessible(true);
            pageBodies.put(m.getName(), m);
        }
        pageContext = pageHarness.load(PAGE_CONTEXT.canonicalName());
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
        if (pageHarness != null) pageHarness.close();
    }

    /** A type's projection: the routine result's or the film's key and title, whatever the selection. */
    private static TypeSpec projectionStub(String typeName, String tableClass) {
        var fieldList = ParameterizedTypeName.get(ClassName.get(List.class),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
        return TypeSpec.classBuilder(typeName).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("$project").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(fieldList)
                .addParameter(Object.class, "occurrences")
                .addParameter(ClassName.get("no.sikt.graphitron.rewrite.test.jooq.public_.tables", tableClass), "table")
                .addParameter(DataFetchingEnvironment.class, "env")
                .addParameter(ClassName.get("org.jooq", "Condition"), "rowGate")
                .addStatement("return $T.of(table.FILM_ID, table.TITLE)", List.class)
                .build())
            .build();
    }

    /**
     * A root's condition method, comparing nothing: the arguments the routine spends are what is
     * checked here, and an argument no parameter spends filters through the generated conditions,
     * which the walk's tests run.
     */
    private static MethodSpec conditionStub(RootQuery.Emitted root) {
        var method = MethodSpec.methodBuilder(NAMES.conditionMethod(root.parentType(), root.fieldName()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Condition.class)
            .addParameter(CatalogRefs.tableClass(root.table()), "table")
            .addParameter(ParameterizedTypeName.get(Map.class, String.class, Object.class), "args");
        if (root.condition().takesContext()) {
            method.addParameter(DataFetchingEnvironment.class, "env");
        }
        if (root.condition().takesSession()) {
            method.addParameter(DSLContext.class, "dsl");
        }
        return method.addStatement("return $T.noCondition()", DSL.class).build();
    }

    /** The selection scaffold, its groupings unread by the stubbed projections. */
    private static TypeSpec selectionStub() {
        var selection = ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet");
        var builder = TypeSpec.classBuilder("SelectionOccurrences").addModifiers(Modifier.PUBLIC);
        for (var adapter : List.of("ownFields", "connectionNodes")) {
            builder.addMethod(MethodSpec.methodBuilder(adapter).addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class).addParameter(selection, "selection").addStatement("return null").build());
        }
        return builder.build();
    }

    /** The request's context, handing out the {@code DSLContext} a test sets, which a page's count reads. */
    private static TypeSpec contextStub(ClassName context) {
        return TypeSpec.classBuilder(context.simpleName()).addModifiers(Modifier.PUBLIC)
            .addField(DSLContext.class, "dsl", Modifier.PUBLIC, Modifier.STATIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return dsl").build())
            .build();
    }

    private static String actorId(int actorId) throws Exception {
        return (String) encode.invoke(null, "Actor", new Object[] {actorId});
    }

    private static List<Integer> read(String body, Map<String, Object> arguments) throws Exception {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment().arguments(arguments).build();
        Object answer;
        try {
            answer = bodies.get(body).invoke(null, TestDatabase.dsl(), env);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
        var out = new ArrayList<Integer>();
        for (var row : (List<?>) answer) {
            out.add(((Record) row).get("film_id", Integer.class));
        }
        return out;
    }

    /** The film ids {@code films_for_actor_or_all} answers for the actor, or every actor for null. */
    private static List<Integer> filmsForActorOrAll(Integer actorId, int minLength) {
        var films = Routines.filmsForActorOrAll(actorId, minLength);
        return TestDatabase.dsl().select(films.FILM_ID).from(films).orderBy(films.FILM_ID).fetch(films.FILM_ID);
    }

    private static Map<String, Object> filter(String actorRef) {
        var filter = new HashMap<String, Object>();
        filter.put("actorRef", actorRef);
        return filter;
    }

    @Test
    void aNodeIdThroughAnInputObjectReachesTheRoutineAsItsKeyColumn() throws Exception {
        var films = Routines.filmsForActor(1, 1);
        var expected = TestDatabase.dsl().select(films.FILM_ID).from(films).orderBy(films.FILM_ID).fetch(films.FILM_ID);
        assertThat(expected).as("actor 1 plays in films, so the read is not vacuously empty").isNotEmpty();
        assertThat(read("actorFilmsFiltered", Map.of("filter", Map.of("actorRef", actorId(1), "minLength", 1))))
            .isEqualTo(expected);
    }

    @Test
    void aSuppliedOptionalNodeIdNarrowsToItsActor() throws Exception {
        var supplied = read("filmsForOptionalActor", Map.of("filter", filter(actorId(1)), "minLength", 1));
        assertThat(supplied).isEqualTo(filmsForActorOrAll(1, 1)).isNotEmpty();
        assertThat(read("filmsForOptionalActorFilter", Map.of("filter", filter(actorId(1)), "minLength", 1)))
            .isEqualTo(supplied);
    }

    @Test
    void anAbsentNodeIdReachesTheRoutineAsNull() throws Exception {
        var everyActor = filmsForActorOrAll(null, 1);
        assertThat(everyActor).hasSizeGreaterThan(filmsForActorOrAll(1, 1).size());
        assertThat(read("filmsForOptionalActor", Map.of("filter", filter(null), "minLength", 1)))
            .as("an id left out of its filter").isEqualTo(everyActor);
        assertThat(read("filmsForOptionalActor", Map.of("filter", Map.of(), "minLength", 1)))
            .as("an id the filter does not carry").isEqualTo(everyActor);
        assertThat(read("filmsForOptionalActorFilter", Map.of("minLength", 1)))
            .as("a filter left out, one level above the id").isEqualTo(everyActor);
    }

    @Test
    void aMalformedNodeIdOrOneOfAnotherTypeFailsTheField() {
        assertThatThrownBy(() -> read("filmsForOptionalActor",
            Map.of("filter", filter("not-a-node-id"), "minLength", 1)))
            .hasMessageContaining("Invalid node id \"not-a-node-id\"")
            .hasMessageContaining("not a valid Actor id");
        assertThatThrownBy(() -> read("actorFilmsFiltered",
            Map.of("filter", Map.of("actorRef", encode.invoke(null, "Film", new Object[] {1}), "minLength", 1))))
            .hasMessageContaining("decodes to type \"Film\", expected a Actor id");
    }

    // ---------------------------------------------------------------------------------------------
    // scenarios/root-routine-page: a routine read paged, ordered and joined as a table's is.
    // ---------------------------------------------------------------------------------------------

    private static DataFetchingEnvironment pageEnv(Map<String, Object> arguments) throws Exception {
        pageContext.getField("dsl").set(null, TestDatabase.dsl());
        var graphQlContext = GraphQLContext.newContext().of(pageContext, pageContext.getConstructor().newInstance())
            .build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().arguments(arguments)
            .graphQLContext(graphQlContext).selectionSet(pageInfoSelected()).build();
    }

    /** A selection reading the page through {@code pageInfo}, so the producer fetches it. */
    private static graphql.schema.DataFetchingFieldSelectionSet pageInfoSelected() {
        var pageInfo = (graphql.schema.SelectedField) java.lang.reflect.Proxy.newProxyInstance(
            graphql.schema.SelectedField.class.getClassLoader(), new Class<?>[] {graphql.schema.SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName" -> "pageInfo";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (graphql.schema.DataFetchingFieldSelectionSet) java.lang.reflect.Proxy.newProxyInstance(
            graphql.schema.DataFetchingFieldSelectionSet.class.getClassLoader(),
            new Class<?>[] {graphql.schema.DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields" -> List.of(pageInfo);
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static Object pageOf(String body, Map<String, Object> arguments) throws Exception {
        var all = new HashMap<String, Object>(Map.of("actorId", 1, "minLength", 1));
        all.putAll(arguments);
        try {
            return pageBodies.get(body).invoke(null, TestDatabase.dsl(), pageEnv(all));
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
    }

    private static Object invoke(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                return m.invoke(target, args);
            }
        }
        throw new AssertionError(target.getClass().getSimpleName() + " has no member " + name);
    }

    private static List<Integer> ids(Object connection) throws Exception {
        var out = new ArrayList<Integer>();
        for (var edge : (List<?>) invoke(connection, "edges")) {
            out.add(((Record) invoke(edge, "node")).get("film_id", Integer.class));
        }
        return out;
    }

    private static List<Integer> rowIds(Object rows) {
        var out = new ArrayList<Integer>();
        for (var row : (List<?>) rows) {
            out.add(((Record) row).get("film_id", Integer.class));
        }
        return out;
    }

    private static Object pageInfo(Object connection, String member) throws Exception {
        return invoke(invoke(connection, "pageInfo"), member);
    }

    /** {@code films_for_actor(1, 1)}'s film ids in {@code order}: films 1, 2 and 3 in the seed. */
    private static List<Integer> actorOnesFilms(org.jooq.SortField<?> order) {
        var films = Routines.filmsForActor(1, 1);
        return TestDatabase.dsl().select(films.FILM_ID).from(films).orderBy(order).fetch(films.FILM_ID);
    }

    /**
     * The routine's own rows walked a page of one at a time, each after the last page's end cursor,
     * then back from the last row by start cursors: the rows in the routine's {@code @defaultOrder}
     * both ways, and a page's {@code hasNextPage} and {@code hasPreviousPage} as a table's are.
     */
    @Test
    void theRoutinesOwnRowsArePagedForwardAndBackByTheirCursors() throws Exception {
        var expected = actorOnesFilms(Routines.filmsForActor(1, 1).FILM_ID.asc());
        assertThat(expected).as("more rows than a page, so the walk seeks").hasSizeGreaterThan(2);
        var forward = new ArrayList<Integer>();
        String after = null;
        for (int pages = 0; ; pages++) {
            assertThat(pages).as("pages walked forward").isLessThan(10);
            var arguments = new HashMap<String, Object>(Map.of("first", 1));
            if (after != null) arguments.put("after", after);
            var connection = pageOf("filmsForActorPage", arguments);
            forward.addAll(ids(connection));
            if (!(Boolean) pageInfo(connection, "hasNextPage")) break;
            after = (String) pageInfo(connection, "endCursor");
        }
        assertThat(forward).isEqualTo(expected);

        var last = pageOf("filmsForActorPage", Map.of("last", 2));
        assertThat(ids(last)).isEqualTo(expected.subList(expected.size() - 2, expected.size()));
        assertThat(pageInfo(last, "hasPreviousPage")).isEqualTo(true);
        var before = pageOf("filmsForActorPage", Map.of("last", 2, "before", pageInfo(last, "startCursor")));
        assertThat(ids(before)).isEqualTo(expected.subList(0, expected.size() - 2));
        assertThat(pageInfo(before, "hasPreviousPage")).isEqualTo(false);
    }

    @Test
    void theRoutinesOwnRowsAreCountedOverItsCall() throws Exception {
        var connection = pageOf("filmsForActorPage", Map.of("first", 1));
        assertThat(invoke(connection, "totalCount", pageEnv(Map.of())))
            .isEqualTo(TestDatabase.dsl().fetchCount(Routines.filmsForActor(1, 1)));
    }

    /**
     * The films a step from the routine's result reaches, paged in film's key order, the fallback a
     * {@code @table} type takes, and counted over the joined chain: actor 1's three films, not the
     * film table's five.
     */
    @Test
    void theFilmsAStepReachesArePagedInFilmsKeyOrderAndCountedOverTheJoinedChain() throws Exception {
        var expected = actorOnesFilms(Routines.filmsForActor(1, 1).FILM_ID.asc());
        var first = pageOf("catalogFilmsForActorPage", Map.of("first", 2));
        var next = pageOf("catalogFilmsForActorPage", Map.of("first", 2, "after", pageInfo(first, "endCursor")));
        var both = new ArrayList<>(ids(first));
        both.addAll(ids(next));
        assertThat(both).isEqualTo(expected);
        assertThat(pageInfo(next, "hasNextPage")).isEqualTo(false);
        int count = TestDatabase.dsl().fetchCount(Tables.FILM);
        assertThat(count).as("the film table holds more than the chain reaches").isGreaterThan(expected.size());
        assertThat(invoke(first, "totalCount", pageEnv(Map.of()))).isEqualTo(expected.size());
    }

    @Test
    void theResultIsReadInTheOrderTheArgumentChoosesEitherWay() throws Exception {
        var title = Routines.filmsForActor(1, 1).TITLE;
        assertThat(rowIds(pageOf("filmsForActorSorted", Map.of("sort", Map.of("field", "TITLE", "direction", "DESC")))))
            .isEqualTo(actorOnesFilms(title.desc()));
        assertThat(rowIds(pageOf("filmsForActorSorted", Map.of("sort", Map.of("field", "TITLE", "direction", "ASC")))))
            .isEqualTo(actorOnesFilms(title.asc()));
        assertThat(actorOnesFilms(title.desc())).as("the two directions differ, so each is checked")
            .isNotEqualTo(actorOnesFilms(title.asc()));
        assertThat(rowIds(pageOf("filmsForActorSorted", Map.of())))
            .as("no choice, the default order").isEqualTo(actorOnesFilms(Routines.filmsForActor(1, 1).FILM_ID.asc()));
    }

    /**
     * A step written as a condition alone pairs no columns, so its condition is the whole join: each
     * of actor 1's films once, where a join on nothing would meet every film for each.
     */
    @Test
    void aStepWrittenAsAConditionAloneJoinsOnIt() throws Exception {
        assertThat(rowIds(pageOf("filmsForActorJoined", Map.of())))
            .isEqualTo(actorOnesFilms(Routines.filmsForActor(1, 1).FILM_ID.asc()));
    }
}
