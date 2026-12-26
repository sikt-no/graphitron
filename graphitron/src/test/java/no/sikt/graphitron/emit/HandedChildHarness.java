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

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * The fetchers {@link HandedChildEmitter} renders for a fact document's handed children, one class per
 * type, compiled beside a test's own units and read as graphql-java reads them: each field's occurrence
 * method called on what the producer answered, through a loader registry dispatched once, on the
 * connection the test hands. The error router, outcome and request connection are the stubs in
 * {@link no.sikt.graphitron.emit.stub}; a lifted child reads the request's connection, which is the
 * case's own transaction.
 */
final class HandedChildHarness {

    private final String packageName;
    private final HandedChildQuery.Rows rows;
    private Map<String, Map<String, Method>> methods;

    HandedChildHarness(String packageName, HandedChildQuery.Rows rows) {
        this.packageName = packageName;
        this.rows = rows;
    }

    /** The class name of {@code type}'s fetchers. */
    private ClassName fetchers(String type) {
        return ClassName.get(packageName, type + "Fetchers");
    }

    /**
     * Adds each handed type's fetchers class to {@code units}, and the projection stub of each type a
     * lift reads onto, where the test has none yet.
     */
    void addUnits(Map<String, TypeSpec> units, ClassName selectionOccurrences, ClassName ownedConnections,
                  ClassName nodeIdEncoder) {
        var frame = new FrameEmitter.Runtime(ClassName.get(ErrorRouter.class), ClassName.get(Outcome.class),
            ClassName.get(ErrorMappings.class), type -> type.toUpperCase(),
            env -> CodeBlock.of("$T.dsl($L)", CurrentDsl.class, env));
        Function<String, ClassName> projection = type -> ClassName.get(packageName, type);
        var runtime = new HandedChildEmitter.Runtime(frame, ownedConnections,
            ClassName.get(no.sikt.graphitron.emit.stub.ConnectionKey.class), selectionOccurrences, projection,
            nodeIdEncoder);
        rows.byType().forEach((type, fields) -> {
            var spec = TypeSpec.classBuilder(fetchers(type)).addModifiers(Modifier.PUBLIC);
            HandedChildEmitter.render(type, fields, fetchers(type), rows, runtime).forEach(spec::addMethod);
            units.put(fetchers(type).canonicalName(), spec.build());
            fields.values().stream().flatMap(List::stream)
                .filter(o -> o.read() instanceof HandedChildQuery.Read.Lift)
                .map(o -> ((HandedChildQuery.Read.Lift) o.read()).lift().targetType())
                .forEach(target -> units.putIfAbsent(packageName + "." + target,
                    LiftEmitterPipelineTest.projectionStub(target)));
        });
    }

    /** Loads each handed type's fetchers class out of the compiled {@code harness}. */
    void load(EmittedCodeHarness harness) throws ClassNotFoundException {
        methods = new HashMap<>();
        for (var type : rows.byType().keySet()) {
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
     * {@code Mutation.addFilmPayload}) answers when its parent is {@code answered}, by field name: every lifted field's loads dispatched together, on {@code dsl}. Errors fields
     * read no records and are left out. A field that answers an error fails the read.
     */
    Map<String, Object> read(String parent, Object answered, DSLContext dsl) {
        var registry = new DataLoaderRegistry();
        var pending = new LinkedHashMap<String, Object>();
        String rootField = parent.substring(parent.indexOf('.') + 1);
        for (var occurrence : rows.occurrences()) {
            if (!occurrence.coordinate().equals(parent + "." + occurrence.fieldName())
                    || occurrence.read() instanceof HandedChildQuery.Read.Errors) {
                continue;
            }
            var step = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString)
                .path(ResultPath.parse("/" + rootField + "/" + occurrence.fieldName())).build();
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .source(answered).dataLoaderRegistry(registry).executionStepInfo(step).build();
            pending.put(occurrence.fieldName(),
                invoke(occurrence.typeName(), HandedChildEmitter.methodName(occurrence), env));
        }
        CurrentDsl.set(dsl);
        try {
            registry.dispatchAll();
            var read = new LinkedHashMap<String, Object>();
            pending.forEach((field, value) -> {
                var result = (DataFetcherResult<?>) (value instanceof CompletableFuture<?> future ? future.join() : value);
                if (!result.getErrors().isEmpty()) {
                    throw new AssertionError(parent + "." + field + " answered " + result.getErrors());
                }
                read.put(field, result.getData());
            });
            return read;
        } finally {
            CurrentDsl.set(null);
        }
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
