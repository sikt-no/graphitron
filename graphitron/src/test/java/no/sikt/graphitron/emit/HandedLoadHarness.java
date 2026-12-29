package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The keyed loads {@link ChildLoadEmitter} renders for the children a producer hands records to, a
 * write's or a routine read's payload fields, compiled with the projection and selection stubs of
 * {@link DiscriminatedRootEmitterExecutionTest} and called as the field's frame calls them: one key per
 * record handed, read off the record's key columns, every key of the batch in one call, and each
 * parent's answer gathered from the keys' answers as {@link FrameEmitter} gathers it, a row per key in
 * its slot where the load answers one, the keys' rows one after another where it answers several.
 */
final class HandedLoadHarness implements AutoCloseable {

    private final String packageName;
    private final Map<String, ChildLoadQuery.Load> loads;
    private final EmittedCodeHarness harness;
    private final Map<String, Method> bodies;

    private HandedLoadHarness(String packageName, Map<String, ChildLoadQuery.Load> loads, EmittedCodeHarness harness,
                              Map<String, Method> bodies) {
        this.packageName = packageName;
        this.loads = loads;
        this.harness = harness;
        this.bodies = bodies;
    }

    /** The name a test calls the load at {@code coordinate} by: the coordinate, the mutation root left out. */
    static String name(String coordinate) {
        return coordinate.replace("Mutation.", "").replace(".", "_");
    }

    /**
     * Renders and compiles, under {@code packageName}, the load of every occurrence in {@code loads}
     * that is a field of a root field's object: the children a root producer hands its records to.
     */
    static HandedLoadHarness compile(String packageName, List<Read> reads) throws Exception {
        var names = names(packageName);
        var byName = new LinkedHashMap<String, ChildLoadQuery.Load>();
        var orders = new LinkedHashMap<String, OrderMethodQuery.Order>();
        reads.forEach(read -> read.orders().forEach(order -> orders.putIfAbsent(order.toString(), order)));
        reads.forEach(read -> read.loads().byOccurrence().forEach((coordinate, load) -> {
            if (load.frame().orElseThrow().parent().isPresent() && !load.frame().orElseThrow().parent().orElseThrow().key().isEmpty()
                    && coordinate.chars().filter(c -> c == '.').count() == 2) {
                byName.put(name(coordinate), load);
            }
        }));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var types = new LinkedHashSet<String>();
        byName.forEach((name, load) -> {
            if (load.shape() == ChildLoadQuery.Shape.CONNECTION) {
                throw new IllegalArgumentException(name + " is a connection, which no producer's child is loaded as");
            }
            var render = ChildLoadEmitter.render(load, names, null, name);
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
            if (load.page().selection() instanceof PageValues.Projected projected) {
                types.add(projected.typeName());
            }
        });
        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(packageName, host.build()).build());
        units.add(JavaFile.builder(packageName, DiscriminatedRootEmitterExecutionTest.selectionStub()).build());
        for (var type : types) {
            units.add(JavaFile.builder(packageName, DiscriminatedRootEmitterExecutionTest.projectionStub(packageName, type))
                .build());
        }
        units.add(JavaFile.builder(packageName + ".schema", DiscriminatedRootEmitterExecutionTest.contextStub()).build());
        units.add(JavaFile.builder(packageName + ".schema", DiscriminatedRootEmitterExecutionTest.errorRouterStub()).build());
        // The order methods a load ordering its rows calls, rendered from the store as the generator does.
        var orderList = List.copyOf(orders.values());
        units.addAll(OrderMethodEmitter.render(orderList, packageName, packageName + ".util"));
        int arity = orderList.stream().mapToInt(OrderMethodEmitter::arity).max().orElse(1);
        units.add(JavaFile.builder(packageName + ".util", OrderedEmitter.render(arity, names.connectionHelper())).build());
        for (var spec : no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.generate(packageName,
                false, java.util.OptionalInt.empty())) {
            units.add(JavaFile.builder(packageName + ".util", spec).build());
        }
        for (var spec : no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(packageName + ".util", spec).build());
        }
        for (var spec : no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(packageName + ".util", spec).build());
        }
        for (var spec : no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(packageName + ".util", spec).build());
        }
        for (var spec : no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(packageName + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory(packageName);
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        var harness = EmittedCodeHarness.compileFilesStrictly(files);
        var bodies = Arrays.stream(harness.load(packageName + ".Bodies").getDeclaredMethods())
            .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
            .collect(Collectors.toMap(Method::getName, Function.identity()));
        return new HandedLoadHarness(packageName, byName, harness, bodies);
    }

    /** What the harness renders off one fact document: its child loads and the order methods they call. */
    record Read(ChildLoadQuery.Loads loads, List<OrderMethodQuery.Order> orders) {
        static Read of(no.sikt.graphitron.model.read.StoreHandle store) {
            return new Read(ChildLoadQuery.read(store), OrderMethodQuery.read(store));
        }
    }

    /** The loads compiled, by {@link #name}. */
    Map<String, ChildLoadQuery.Load> loads() {
        return loads;
    }

    /**
     * Each parent's answer from the load {@code name}, each record of {@code handed} its own parent's
     * one record, the parents' answers in their order: a row or null for a load answering a row per key,
     * the keys' rows for any other.
     */
    List<Object> parents(String name, DSLContext dsl, Map<String, Object> arguments, List<? extends Record> handed) {
        var load = loads.get(name);
        var answered = call(name, dsl, arguments, handed);
        var out = new ArrayList<Object>();
        for (var record : handed) {
            out.add(answered.get(key(load, record)));
        }
        return out;
    }

    /**
     * The rows the load {@code name} answers for the records {@code handed}, as a list field over them
     * reads: each record's row in its slot, null where it has none, for a load answering a row per key;
     * every record's rows one after another, in the records' order, for any other.
     */
    List<Record> rows(String name, DSLContext dsl, Map<String, Object> arguments, List<? extends Record> handed) {
        var load = loads.get(name);
        var answered = call(name, dsl, arguments, handed);
        var out = new ArrayList<Record>();
        for (var record : handed) {
            var answer = answered.get(key(load, record));
            if (load.answersRowPerKey()) {
                out.add((Record) answer);
            } else if (answer != null) {
                for (var row : (List<?>) answer) {
                    out.add((Record) row);
                }
            }
        }
        return out;
    }

    private Map<?, ?> call(String name, DSLContext dsl, Map<String, Object> arguments, List<? extends Record> handed) {
        var load = loads.get(name);
        var keys = new LinkedHashSet<Record>();
        handed.forEach(record -> keys.add(key(load, record)));
        try {
            var context = harness.load(packageName + ".schema.GraphitronContext");
            context.getField("dsl").set(null, dsl);
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .arguments(arguments)
                .graphQLContext(GraphQLContext.newContext().of(context, context.getConstructor().newInstance()).build())
                .selectionSet(DiscriminatedRootEmitterExecutionTest.selecting(List.of()))
                .build();
            return (Map<?, ?>) bodies.get(name).invoke(null, keys, env, dsl);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** The key the frame reads off {@code record}: its values of the parent key's columns, in key order. */
    private static Record key(ChildLoadQuery.Load load, Record record) {
        var columns = load.frame().orElseThrow().parent().orElseThrow().key();
        var fields = new org.jooq.Field<?>[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            fields[i] = DSL.field(DSL.name(columns.get(i).sqlName()), record.field(columns.get(i).sqlName()).getType());
        }
        var key = DSL.using(SQLDialect.POSTGRES).newRecord(fields);
        for (int i = 0; i < columns.size(); i++) {
            key.set(DSL.field(DSL.name(columns.get(i).sqlName())), record.get(columns.get(i).sqlName()));
        }
        return key;
    }

    /** The names a body rendered under {@code packageName} calls by, as this harness compiles them. */
    static RootReadEmitter.Names names(String packageName) {
        return new RootReadEmitter.Names() {
            @Override
            public String launcherMethod(String parentType, String fieldName) {
                return fieldName;
            }

            @Override
            public ClassName conditionsClass(String parentType) {
                return ClassName.get(packageName, "Conditions");
            }

            @Override
            public String conditionMethod(String parentType, String fieldName) {
                return fieldName + "Condition";
            }

            @Override
            public String participantConditionMethod(String parentType, String fieldName, String participantType) {
                return fieldName + "Participant_" + participantType + "Condition";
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
                return ClassName.get(packageName, typeName);
            }

            @Override
            public ClassName selectionOccurrences() {
                return ClassName.get(packageName, "SelectionOccurrences");
            }

            @Override
            public ClassName connectionHelper() {
                return ClassName.get(packageName + ".util", "ConnectionHelper");
            }

            @Override
            public String outputPackage() {
                return packageName;
            }
        };
    }

    @Override
    public void close() {
        harness.close();
    }
}
