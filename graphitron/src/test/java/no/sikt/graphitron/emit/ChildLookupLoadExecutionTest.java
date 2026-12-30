package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.counting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A list below the root looked up by keys, its body emitted by {@link ChildLoadEmitter} from
 * {@code scenarios/child-lookup-load}, compiled and called directly against PostgreSQL with several
 * parents in one batch, the projection unit and the selection scaffold stubbed as
 * {@link DiscriminatedRootEmitterExecutionTest} stubs them. What is checked is the keyset beside the
 * batch: one statement for every parent and every key, each parent answering one slot per key in key
 * order, null where its key reaches no row of it, a repeated key filling each of its slots, no keys
 * answering every parent an empty list before any statement, and a node id decoded or failing the field.
 */
@ExecutionTier
class ChildLookupLoadExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "childlookup";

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

    private static EmittedCodeHarness harness;
    private static Method byKey;
    private static Method byId;
    private static Method encode;

    @BeforeAll
    static void emit() throws Exception {
        record Read(ChildLoadQuery.Loads loads, List<NodeIdEncoderQuery.Node> nodes,
                    List<NodeIdEncoderQuery.Container> containers,
                    List<no.sikt.graphitron.render.ConditionUnitRenderer.Unit> conditions) {}
        var read = FACTS.read("scenarios/child-lookup-load", graph -> new Read(ChildLoadQuery.read(graph.handle()),
            NodeIdEncoderQuery.read(graph.handle()), NodeIdEncoderQuery.readContainers(graph.handle()),
            no.sikt.graphitron.render.ConditionUnitRenderer.render(graph.handle(), PACKAGE)));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        for (var field : List.of("customersByKey", "customersById")) {
            var load = read.loads().loadFor("Store", field).orElseThrow();
            assertThat(load.shape()).as(field).isEqualTo(ChildLoadQuery.Shape.KEYED_LIST);
            var render = ChildLoadEmitter.render(load, NAMES, null);
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
        }
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".Bodies", host.build());
        for (var unit : read.conditions()) {
            compiled.put(unit.name().canonicalName(), unit.spec());
        }
        compiled.put(PACKAGE + ".SelectionOccurrences", DiscriminatedRootEmitterExecutionTest.selectionStub());
        compiled.put(PACKAGE + ".Customer", DiscriminatedRootEmitterExecutionTest.projectionStub(PACKAGE, "Customer"));
        compiled.put(PACKAGE + ".schema.GraphitronContext", DiscriminatedRootEmitterExecutionTest.contextStub());
        String util = PACKAGE + ".util";
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : TableAliasesClassGenerator.generate(PACKAGE)) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.nodes(), List.of(), read.containers(),
                PACKAGE, List.of())) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(compiled);
        var bodies = harness.load(PACKAGE + ".Bodies");
        byKey = java.util.Arrays.stream(bodies.getDeclaredMethods())
            .filter(m -> m.getName().equals("customersByKey$Load")).findFirst().orElseThrow();
        byId = java.util.Arrays.stream(bodies.getDeclaredMethods())
            .filter(m -> m.getName().equals("customersById$Load")).findFirst().orElseThrow();
        encode = harness.load(util + "." + NodeIdEncoderClassGenerator.CLASS_NAME)
            .getMethod("encode", String.class, Object[].class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** The lowest customer id of {@code store}. */
    private static int customerOf(int store) {
        return TestDatabase.dsl().select(DSL.min(Tables.CUSTOMER.CUSTOMER_ID)).from(Tables.CUSTOMER)
            .where(Tables.CUSTOMER.STORE_ID.eq(store)).fetchOne().value1();
    }

    @Test
    @DisplayName("every parent answers one slot per key in key order, null where its key reaches no row of it, in one statement")
    void everyParentOneSlotPerKey() {
        int a = customerOf(1);
        int b = customerOf(2);
        var ran = load(byKey, Map.of("customerId", List.of(b, a, -1)), 1, 2);
        assertThat(ran.statements()).as("one statement for every parent and every key").isEqualTo(1);
        assertThat(ran.ids(1)).containsExactly(null, a, null);
        assertThat(ran.ids(2)).containsExactly(b, null, null);
    }

    @Test
    @DisplayName("a repeated key fills each of its slots")
    void aRepeatedKeyFillsEachSlot() {
        int a = customerOf(1);
        assertThat(load(byKey, Map.of("customerId", List.of(a, a)), 1).ids(1)).containsExactly(a, a);
    }

    @Test
    @DisplayName("no keys answer every parent an empty list before any statement")
    void noKeysAnswerEmptyLists() {
        var ran = load(byKey, Map.of("customerId", List.of()), 1, 2);
        assertThat(ran.statements()).isZero();
        assertThat(ran.ids(1)).isEmpty();
        assertThat(ran.ids(2)).isEmpty();
        var absent = load(byKey, Map.of(), 1, 2);
        assertThat(absent.statements()).as("an argument left out is no keys").isZero();
        assertThat(absent.ids(1)).isEmpty();
    }

    @Test
    @DisplayName("a node id key is decoded into the child's key columns")
    void aNodeIdKey() throws Exception {
        int a = customerOf(1);
        int b = customerOf(2);
        var ran = load(byId, Map.of("id", List.of(id(a), id(b))), 1, 2);
        assertThat(ran.statements()).isEqualTo(1);
        assertThat(ran.ids(1)).containsExactly(a, null);
        assertThat(ran.ids(2)).containsExactly(null, b);
    }

    @Test
    @DisplayName("a node id that does not decode fails the field with the client's message")
    void anUndecodableNodeIdFails() {
        assertThatThrownBy(() -> load(byId, Map.of("id", List.of("not an id")), 1))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessageContaining("not an id");
    }

    private static String id(int customer) throws Exception {
        return (String) encode.invoke(null, "Customer", new Object[] {customer});
    }

    private record Ran(Map<Integer, List<Record>> byStore, int statements) {
        List<Integer> ids(int store) {
            var out = new ArrayList<Integer>();
            for (var row : byStore.get(store)) {
                out.add(row == null ? null : row.get("customer_id", Integer.class));
            }
            return out;
        }
    }

    /** Calls {@code body} with one key per store, in one batch, the field taking {@code arguments}. */
    @SuppressWarnings("unchecked")
    private static Ran load(Method body, Map<String, Object> arguments, int... stores) {
        var counted = counting(TestDatabase.dsl());
        var keys = new LinkedHashSet<Record1<Integer>>();
        var byStore = new LinkedHashMap<Integer, Record1<Integer>>();
        for (int store : stores) {
            var key = DSL.using(SQLDialect.POSTGRES).newRecord(Tables.STORE.STORE_ID);
            key.value1(store);
            keys.add(key);
            byStore.put(store, key);
        }
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .arguments(arguments).build();
        try {
            var answered = (Map<Record1<Integer>, List<Record>>) body.invoke(null, keys, env, counted.dsl());
            var out = new LinkedHashMap<Integer, List<Record>>();
            byStore.forEach((store, key) -> out.put(store, answered.get(key)));
            return new Ran(out, counted.statements().get());
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
