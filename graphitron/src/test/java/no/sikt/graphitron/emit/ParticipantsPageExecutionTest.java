package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.SelectedField;
import no.sikt.graphitron.command.ReservedAliases;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.exception.TooManyRowsException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.stream.Collectors;

import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.counting;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.member;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.rolledBack;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.selected;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.selecting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ParticipantsPage#root}'s bodies, emitted from {@code scenarios/participants-page}, compiled and
 * called directly against PostgreSQL with the participants' projection units and the selection scaffold
 * stubbed as {@link DiscriminatedRootEmitterExecutionTest} stubs them. Graphitron 9.4 is the oracle: a
 * list and a connection over participants on tables of their own come in its order, by the type name
 * and then the key, the connection's cursor its typed one, {@code {"typeName":...,"fields":[...]}}; one
 * record reads at most two rows and refuses a second. A stated order pages on the order's column, then
 * the same tiebreak, the type name and the key. Each order is checked against SQL stating it over the
 * fixture's customer and staff rows, so the expectation is the database's and not a list written here.
 *
 * <p>{@link ParticipantsPage#child}'s bodies over the same participants under a parent are called the same
 * way with several addresses in one batch: every address's rows read by one statement in 9.4's order, a
 * connection cut at each address's own page under the same typed cursor, an address nobody lives at
 * answering no row.
 */
@ExecutionTier
class ParticipantsPageExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "participantspage";
    private static final String DOCUMENT = "scenarios/participants-page";

    private static final RootReadEmitter.Names NAMES = new RootReadEmitter.Names() {
        @Override
        public String launcherMethod(String parentType, String fieldName) {
            return fieldName;
        }

        @Override
        public ClassName projectionUnit(String typeName) {
            return ClassName.get(PACKAGE, typeName);
        }

        @Override
        public ClassName selectionOccurrences() {
            return ClassName.get(PACKAGE, "SelectionOccurrences");
        }

        @Override
        public ClassName connectionHelper() {
            return ClassName.get(PACKAGE + ".util", "ConnectionHelper");
        }

        @Override
        public String outputPackage() {
            return PACKAGE;
        }
    };

    /** 9.4's order over the fixture: every customer, then every staff member, each by its key. */
    private static final String BY_TYPE = """
        select t, k from (select 'Customer' as t, customer_id as k from customer
                          union all select 'Staff', staff_id from staff) u
        order by t, k""";

    /** The stated order over the fixture: the store, then the same tiebreak. */
    private static final String BY_STORE = """
        select t, k from (select 'Customer' as t, customer_id as k, store_id as s from customer
                          union all select 'Staff', staff_id, store_id from staff) u
        order by s, t, k""";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;
    private static Class<?> occurrences;

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read(DOCUMENT, graph -> new Read(RootQuery.read(graph.handle()),
            ConnectionsQuery.read(graph.handle()), ConnectionsQuery.byField(graph.handle()),
            ChildLoadQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        for (var field : List.of("occupants", "occupantsPage", "occupant", "occupantsByStore")) {
            assertThat(read.roots().get("Query." + field)).as(field).isInstanceOf(RootQuery.MultiTable.class);
            var root = (RootQuery.MultiTable) read.roots().get("Query." + field);
            var connection = root.pageSize() == null ? null : read.byField().at("Query", field);
            var render = ParticipantsPage.root(root, NAMES, connection, false);
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
        }
        // The same participants under a parent, loaded for every address of a batch at once.
        for (var field : List.of("occupants", "occupantsPage")) {
            var load = read.loads().loadFor("Address", field).orElse(null);
            assertThat(load).as("Address." + field).isNotNull();
            assertThat(load.reads()).as("Address." + field).isInstanceOf(ChildLoadQuery.OnTables.class);
            var render = ChildLoadEmitter.render(load, NAMES, load.list() ? null : read.byField().at("Address", field));
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
            childBodies.put(field, ChildLoadEmitter.bodyName(load));
        }
        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PACKAGE, host.build()).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", DiscriminatedRootEmitterExecutionTest.errorRouterStub()).build());
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get(PACKAGE + ".util", PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(PACKAGE + ".util", FacetsEmitter.CLASS_NAME),
            ClassName.get(PACKAGE + ".schema", "ErrorRouter"));
        for (var spec : ConnectionsEmitter.emit(read.shapes(), PACKAGE, runtime)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        units.add(JavaFile.builder(PACKAGE, DiscriminatedRootEmitterExecutionTest.selectionStub()).build());
        for (var type : List.of("Customer", "Staff")) {
            units.add(JavaFile.builder(PACKAGE, DiscriminatedRootEmitterExecutionTest.projectionStub(PACKAGE, type)).build());
        }
        units.add(JavaFile.builder(PACKAGE + ".schema", DiscriminatedRootEmitterExecutionTest.contextStub()).build());
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, false, OptionalInt.empty())) {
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
        var dir = Files.createTempDirectory("participantspage");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        bodies = Arrays.stream(harness.load(PACKAGE + ".Bodies").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity(), (a, b) -> a));
        occurrences = harness.load(PACKAGE + ".SelectionOccurrences");
    }

    private record Read(Map<String, RootQuery.Result> roots, ConnectionsQuery.Shapes shapes,
                        ConnectionsQuery.FieldConnections byField, ChildLoadQuery.Loads loads) {}

    /** Each child field's body, by field name. */
    private static final Map<String, String> childBodies = new HashMap<>();

    /** 9.4's order under each address: its customers, then its staff, each by its key. */
    private static final String BY_ADDRESS = """
        select a, t, k from (select address_id as a, 'Customer' as t, customer_id as k from customer
                             union all select address_id, 'Staff', staff_id from staff) u
        order by a, t, k""";

    /** Address 2 holds two customers and a staff member, address 4 nobody, address 3 one of each. */
    private static final List<Integer> BATCH = List.of(2, 4, 3);

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @BeforeEach
    void selectFirstNames() throws Exception {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        grouped.put("firstName", List.of(selected("firstName", "Customer"), selected("firstName", "Staff")));
        occurrences.getField("SELECTION").set(null, grouped);
    }

    @Test
    void aListComesInGraphitron94sOrder_oneStatementForThePageAndOneLookupPerParticipant() {
        var ran = rolledBack(tx -> {
            var counted = counting(tx);
            @SuppressWarnings("unchecked")
            var rows = (List<Record>) invoke("occupants", counted.dsl(), Map.of(), List.of());
            return Map.entry(occupantsOf(rows), counted.statements().get());
        });
        assertThat(ran.getKey()).isEqualTo(oracle(BY_TYPE));
        assertThat(ran.getValue()).as("the page, then one lookup for Customer and one for Staff").isEqualTo(3);
    }

    @Test
    void oneRecordReadsAtMostTwoRowsAndRefusesASecond() {
        assertThatThrownBy(() -> rolledBack(tx -> invoke("occupant", tx, Map.of(), List.of())))
            .isInstanceOf(TooManyRowsException.class);
    }

    @Test
    void aConnectionPagesInGraphitron94sOrderUnderItsTypedCursor() {
        var expected = oracle(BY_TYPE);
        var first = rolledBack(tx -> page("occupantsPage", tx, Map.of("first", 3)));
        assertThat(first.occupants()).isEqualTo(expected.subList(0, 3));
        assertThat(first.cursors()).as("9.4's cursor: the participant and its key")
            .containsExactly(typed(expected.get(0)), typed(expected.get(1)), typed(expected.get(2)));
        assertThat(first.hasNext()).isTrue();

        var args = new HashMap<String, Object>();
        args.put("first", expected.size());
        args.put("after", first.cursors().get(2));
        var rest = rolledBack(tx -> page("occupantsPage", tx, args));
        assertThat(rest.occupants()).as("past the cursor, across the participant boundary")
            .isEqualTo(expected.subList(3, expected.size()));
        assertThat(rest.hasNext()).isFalse();

        var before = new HashMap<String, Object>();
        before.put("last", 2);
        before.put("before", typed(expected.get(expected.size() - 1)));
        var tail = rolledBack(tx -> page("occupantsPage", tx, before));
        assertThat(tail.occupants()).as("the two rows before a cursor 9.4 cut, in order")
            .isEqualTo(expected.subList(expected.size() - 3, expected.size() - 1));
    }

    @Test
    void aStatedOrderPagesOnItsColumnThenTheTypeNameAndTheKey() {
        var expected = oracle(BY_STORE);
        var first = rolledBack(tx -> page("occupantsByStore", tx, Map.of("first", 3)));
        assertThat(first.occupants()).isEqualTo(expected.subList(0, 3));
        var args = new HashMap<String, Object>();
        args.put("first", expected.size());
        args.put("after", first.cursors().get(2));
        var rest = rolledBack(tx -> page("occupantsByStore", tx, args));
        assertThat(rest.occupants()).isEqualTo(expected.subList(3, expected.size()));
    }

    @Test
    void aChildsListIsOneStatementForEveryParentInGraphitron94sOrder() {
        var ran = rolledBack(tx -> {
            var counted = counting(tx);
            var answered = load("occupants", counted.dsl(), Map.of(), List.of());
            var out = new LinkedHashMap<Integer, List<String>>();
            answered.forEach((address, rows) -> out.put(address, occupantsOf((List<?>) rows)));
            return Map.entry(out, counted.statements().get());
        });
        assertThat(ran.getKey()).isEqualTo(byAddress(Integer.MAX_VALUE));
        assertThat(ran.getKey().get(4)).as("an address nobody lives at answers no row").isEmpty();
        assertThat(ran.getValue()).as("every address's rows, then one lookup for Customer and one for Staff")
            .isEqualTo(3);
    }

    @Test
    void aChildsConnectionCutsEachParentAtItsOwnPageUnderItsTypedCursor() {
        var expected = byAddress(2);
        var first = rolledBack(tx -> childPages(tx, Map.of("first", 2)));
        first.forEach((address, page) -> assertThat(page.occupants()).as("address " + address)
            .isEqualTo(expected.get(address)));
        assertThat(first.get(2).hasNext()).as("address 2 holds a third occupant").isTrue();
        assertThat(first.get(3).hasNext()).isFalse();
        assertThat(first.get(2).cursors()).as("9.4's cursor: the participant and its key")
            .containsExactly(typed("Customer 2"), typed("Customer 5"));

        var args = new HashMap<String, Object>();
        args.put("first", 2);
        args.put("after", typed("Customer 5"));
        var rest = rolledBack(tx -> childPages(tx, args));
        assertThat(rest.get(2).occupants()).as("past the cursor, across the participant boundary")
            .containsExactly("Staff 2");
    }

    /** Each address of the batch's occupants in 9.4's order, at most {@code limit} of them. */
    private static Map<Integer, List<String>> byAddress(int limit) {
        var all = new LinkedHashMap<Integer, List<String>>();
        BATCH.forEach(address -> all.put(address, new ArrayList<>()));
        for (var row : TestDatabase.dsl().fetch(BY_ADDRESS)) {
            var occupants = all.get(row.get(0, Integer.class));
            if (occupants != null && occupants.size() < limit) {
                occupants.add(row.get(1) + " " + row.get(2));
            }
        }
        return all;
    }

    private static Map<Integer, Page> childPages(DSLContext tx, Map<String, Object> arguments) {
        var out = new LinkedHashMap<Integer, Page>();
        load("occupantsPage", tx, arguments, List.of("edges", "nodes", "pageInfo")).forEach((address, connection) -> {
            try {
                var occupants = new ArrayList<String>();
                var cursors = new ArrayList<String>();
                for (var edge : (List<?>) member(connection, "edges")) {
                    occupants.addAll(occupantsOf(List.of(member(edge, "node"))));
                    cursors.add((String) member(edge, "cursor"));
                }
                out.put(address, new Page(occupants, cursors,
                    (Boolean) member(member(connection, "pageInfo"), "hasNextPage")));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        return out;
    }

    /** Calls the child body of {@code field} with one key per address of {@link #BATCH}, in one batch. */
    private static Map<Integer, Object> load(String field, DSLContext dsl, Map<String, Object> arguments,
                                             List<String> selection) {
        var keys = new java.util.LinkedHashSet<org.jooq.Record1<Integer>>();
        var byAddress = new LinkedHashMap<Integer, org.jooq.Record1<Integer>>();
        for (int address : BATCH) {
            var key = org.jooq.impl.DSL.using(org.jooq.SQLDialect.POSTGRES)
                .newRecord(no.sikt.graphitron.rewrite.test.jooq.public_.Tables.ADDRESS.ADDRESS_ID);
            key.value1(address);
            keys.add(key);
            byAddress.put(address, key);
        }
        try {
            var context = harness.load(PACKAGE + ".schema.GraphitronContext");
            context.getField("dsl").set(null, dsl);
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .arguments(arguments)
                .graphQLContext(GraphQLContext.newContext()
                    .of(context, context.getConstructor().newInstance()).build())
                .selectionSet(selecting(selection)).build();
            var answered = (Map<?, ?>) bodies.get(childBodies.get(field)).invoke(null, keys, env, dsl);
            var out = new LinkedHashMap<Integer, Object>();
            byAddress.forEach((address, key) -> out.put(address, answered.get(key)));
            return out;
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The occupants {@code sql} lists, each as {@code Customer 2}. */
    private static List<String> oracle(String sql) {
        return TestDatabase.dsl().fetch(sql).stream().map(r -> r.get(0) + " " + r.get(1)).toList();
    }

    /** Graphitron 9.4's cursor for the occupant {@code Customer 2}. */
    private static String typed(String occupant) {
        var parts = occupant.split(" ");
        var json = "{\"typeName\":\"" + parts[0] + "\",\"fields\":[" + parts[1] + "]}";
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> occupantsOf(List<?> rows) {
        var out = new ArrayList<String>();
        for (var row : rows) {
            var record = (Record) row;
            String type = record.get(ReservedAliases.TYPENAME, String.class);
            Object key = "Customer".equals(type) ? record.get("customer_id") : record.get("staff_id");
            out.add(type + " " + key);
        }
        return out;
    }

    private record Page(List<String> occupants, List<String> cursors, boolean hasNext) {}

    private static Page page(String body, DSLContext tx, Map<String, Object> arguments) {
        try {
            var connection = invoke(body, tx, arguments, List.of("edges", "nodes", "pageInfo"));
            var occupants = new ArrayList<String>();
            var cursors = new ArrayList<String>();
            for (var edge : (List<?>) member(connection, "edges")) {
                occupants.addAll(occupantsOf(List.of(member(edge, "node"))));
                cursors.add((String) member(edge, "cursor"));
            }
            boolean hasNext = (Boolean) member(member(connection, "pageInfo"), "hasNextPage");
            return new Page(occupants, cursors, hasNext);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object invoke(String body, DSLContext dsl, Map<String, Object> arguments, List<String> selection) {
        try {
            var context = harness.load(PACKAGE + ".schema.GraphitronContext");
            context.getField("dsl").set(null, dsl);
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .arguments(arguments)
                .graphQLContext(GraphQLContext.newContext()
                    .of(context, context.getConstructor().newInstance()).build())
                .selectionSet(selecting(selection)).build();
            return bodies.get(body).invoke(null, dsl, env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
