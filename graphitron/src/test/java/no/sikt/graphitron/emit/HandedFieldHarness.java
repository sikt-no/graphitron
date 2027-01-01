package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.Scalars;
import graphql.execution.DataFetcherResult;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.CurrentDsl;
import no.sikt.graphitron.emit.stub.ErrorMappings;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import org.dataloader.DataLoaderRegistry;
import org.jooq.DSLContext;
import org.jooq.Record;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The payload fields a write hands its records to, read as graphql-java reads them over a fact
 * document: an id or errors field through the fetchers {@link HeldReadEmitter} renders, one class
 * per type, compiled beside a test's own units and called on what the producer
 * answered; a data field through the keyed load {@link ChildLoadEmitter} renders for it
 * ({@link HandedLoadHarness}), the records the producer handed it keyed and gathered as the field's
 * frame does. The error router and outcome are the stubs in {@link no.sikt.graphitron.emit.stub}; a
 * data field reads on the connection the test hands, which is the case's own transaction.
 */
final class HandedFieldHarness implements AutoCloseable {

    private final String packageName;
    private final Map<String, Map<String, List<HeldReadQuery.Occurrence>>> fields;
    private final HandedLoadHarness loads;
    private Map<String, Map<String, Method>> methods;

    HandedFieldHarness(String packageName, HeldReadQuery.Rows rows, HandedLoadHarness loads) {
        this.packageName = packageName;
        this.fields = new java.util.TreeMap<>();
        rows.byType().forEach((type, reads) -> reads.forEach((field, occurrences) -> {
            if (occurrences.stream().allMatch(o -> o.value() instanceof HeldReadQuery.Value.HandedId
                    || o.value() instanceof HeldReadQuery.Value.Errors)) {
                fields.computeIfAbsent(type, k -> new java.util.TreeMap<>()).put(field, occurrences);
            }
        }));
        this.loads = loads;
    }

    /** The class name of {@code type}'s fetchers. */
    private ClassName fetchers(String type) {
        return ClassName.get(packageName, type + "Fetchers");
    }

    /** Adds each handed type's fetchers class to {@code units}. */
    void addUnits(Map<String, TypeSpec> units, ClassName nodeIdEncoder) {
        CodeBlock none = CodeBlock.of("null");
        var runtime = new HeldReadEmitter.Runtime(ClassName.get(Outcome.class), ClassName.get(ErrorRouter.class),
            nodeIdEncoder, nodeIdEncoder, (type, value, coordinate) -> none,
            new FillEmitter.Runtime(key -> none, coordinate -> none, (member, coordinate) -> none), nodeIdEncoder,
            packageName);
        fields.forEach((type, reads) -> {
            var spec = TypeSpec.classBuilder(fetchers(type)).addModifiers(Modifier.PUBLIC);
            boolean dispatches = false;
            boolean readsHanded = false;
            for (var occurrences : reads.values()) {
                var rendered = HeldReadEmitter.render(occurrences, runtime);
                rendered.methods().forEach(spec::addMethod);
                dispatches |= rendered.dispatches();
                readsHanded |= rendered.readsHanded();
            }
            if (dispatches) {
                spec.addMethod(OccurrenceDispatch.helper());
            }
            if (readsHanded) {
                spec.addMethod(HeldReadEmitter.handedHelper(runtime.outcome()));
            }
            units.put(fetchers(type).canonicalName(), spec.build());
        });
    }

    /** Loads each handed type's fetchers class out of the compiled {@code harness}. */
    void load(EmittedCodeHarness harness) throws ClassNotFoundException {
        methods = new HashMap<>();
        for (var type : fields.keySet()) {
            var byName = new HashMap<String, Method>();
            for (var m : harness.load(fetchers(type).canonicalName()).getDeclaredMethods()) {
                m.setAccessible(true);
                byName.put(m.getName(), m);
            }
            methods.put(type, byName);
        }
    }

    /**
     * What each field reading the records under the occurrence {@code parent} (a root coordinate, as
     * {@code Mutation.addFilmPayload}) answers when its parent is {@code answered}, by field name: an id
     * field through its fetcher, a data field through its load, on {@code dsl}. Errors fields read no
     * records and are left out. A field that answers an error fails the read.
     */
    Map<String, Object> read(String parent, Object answered, DSLContext dsl) {
        var registry = new DataLoaderRegistry();
        var read = new LinkedHashMap<String, Object>();
        String rootField = parent.substring(parent.indexOf('.') + 1);
        for (var occurrence : fields.values().stream().flatMap(f -> f.values().stream()).flatMap(List::stream).toList()) {
            if (!occurrence.coordinate().equals(parent + "." + occurrence.fieldName())
                    || occurrence.value() instanceof HeldReadQuery.Value.Errors) {
                continue;
            }
            var rootType = graphql.schema.GraphQLObjectType.newObject().name(parent.substring(0, parent.indexOf('.')))
                .build();
            var payloadType = graphql.schema.GraphQLObjectType.newObject().name(occurrence.typeName()).build();
            var root = ExecutionStepInfo.newExecutionStepInfo().type(rootType).path(ResultPath.rootPath()).build();
            var parentStep = ExecutionStepInfo.newExecutionStepInfo().type(payloadType).parentInfo(root)
                .fieldContainer(rootType).path(ResultPath.parse("/" + rootField))
                .fieldDefinition(graphql.schema.GraphQLFieldDefinition.newFieldDefinition().name(rootField)
                    .type(payloadType).build())
                .build();
            var step = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(parentStep)
                .fieldContainer(payloadType).path(ResultPath.parse("/" + rootField + "/" + occurrence.fieldName()))
                .fieldDefinition(graphql.schema.GraphQLFieldDefinition.newFieldDefinition().name(occurrence.fieldName())
                    .type(Scalars.GraphQLString).build())
                .build();
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .source(answered).dataLoaderRegistry(registry).executionStepInfo(step).build();
            var value = invoke(occurrence.typeName(), occurrence.fieldName(), env);
            var result = (DataFetcherResult<?>) value;
            if (!result.getErrors().isEmpty()) {
                throw new AssertionError(parent + "." + occurrence.fieldName() + " answered " + result.getErrors());
            }
            read.put(occurrence.fieldName(), result.getData());
        }
        String prefix = HandedLoadHarness.name(parent) + "_";
        for (var load : loads.loads().entrySet()) {
            if (!load.getKey().startsWith(prefix)) {
                continue;
            }
            String field = load.getKey().substring(prefix.length());
            var handed = handed(answered);
            if (handed == null) {
                read.put(field, null);
            } else if (load.getValue().single()) {
                read.put(field, handed.isEmpty() || handed.get(0) == null ? null
                    : loads.parents(load.getKey(), dsl, Map.of(), handed.subList(0, 1)).get(0));
            } else {
                // A null record keys nothing; where the load answers a row per key it answers null in its place.
                var present = handed.stream().filter(java.util.Objects::nonNull).toList();
                var rowsRead = present.isEmpty() ? List.<Record>of() : loads.rows(load.getKey(), dsl, Map.of(), present);
                if (load.getValue().answersRowPerKey()) {
                    var inPlace = new java.util.ArrayList<Record>();
                    var next = rowsRead.iterator();
                    handed.forEach(record -> inPlace.add(record == null ? null : next.next()));
                    rowsRead = inPlace;
                }
                read.put(field, rowsRead);
            }
        }
        return read;
    }

    /** The records a producer answered, an outcome's success unwrapped; null where it handed none. */
    private static List<Record> handed(Object answered) {
        Object value = answered instanceof Outcome.Success<?> success ? success.value()
            : answered instanceof Outcome.ErrorList<?> ? null : answered;
        if (value == null) {
            return null;
        }
        if (value instanceof Record record) {
            return List.of(record);
        }
        var out = new java.util.ArrayList<Record>();
        for (var element : (Iterable<?>) value) {
            out.add((Record) element);
        }
        return out;
    }

    @Override
    public void close() {
        loads.close();
    }

    private Object invoke(String type, String method, DataFetchingEnvironment env) {
        try {
            return methods.get(type).get(method).invoke(null, env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }
}
