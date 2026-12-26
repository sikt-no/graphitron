package no.sikt.graphitron.emit;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OccurrenceDispatch}'s fetcher, compiled and called with execution step chains as graphql-java
 * builds them: the field {@code Details.events} is read at three occurrences, two starting at the
 * table-bound types {@code Archive} and {@code Stream} above it and one at the query root through the
 * tableless {@code Box}. The fetcher calls the method of the occurrence the path names, read upward from
 * the field to the nearest start its coordinate names, whatever alias selects a field and wherever a list
 * position falls.
 */
@UnitTier
class OccurrenceDispatchTest {

    private static final String CLASS = "dispatch.DetailsFetchers";

    private static EmittedCodeHarness harness;
    private static Method events;

    @BeforeAll
    static void emit() {
        var arms = List.of(
            new OccurrenceDispatch.Arm("Archive.details.events", "events$Archive$details"),
            new OccurrenceDispatch.Arm("Stream.details.events", "events$Stream$details"),
            new OccurrenceDispatch.Arm("Query.box.details.events", "events$Query$box$details"));
        var spec = TypeSpec.classBuilder("DetailsFetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OccurrenceDispatch.dispatch("Details", "events", arms))
            .addMethod(OccurrenceDispatch.helper());
        for (var arm : arms) {
            spec.addMethod(MethodSpec.methodBuilder(arm.method()).addModifiers(Modifier.STATIC)
                .returns(Object.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return $S", arm.method()).build());
        }
        harness = EmittedCodeHarness.compile(Map.of(CLASS, spec.build()));
        events = harness.method(CLASS, "events");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static GraphQLObjectType type(String name) {
        return GraphQLObjectType.newObject().name(name)
            .field(GraphQLFieldDefinition.newFieldDefinition().name("id").type(Scalars.GraphQLString)).build();
    }

    /** One step down a path: the field selected, the response key it is selected under, the type it is on. */
    private record Step(String field, String key, String on) {}

    private static Step step(String on, String field) {
        return new Step(field, field, on);
    }

    private static Step aliased(String on, String field, String alias) {
        return new Step(field, alias, on);
    }

    /** A list position under the step before it. */
    private static Step index() {
        return new Step(null, null, null);
    }

    /** The environment of the last of {@code steps}, each a field on the type named, from the query root. */
    private static DataFetchingEnvironment env(Step... steps) {
        var info = ExecutionStepInfo.newExecutionStepInfo().type(type("Query")).path(ResultPath.rootPath()).build();
        var path = ResultPath.rootPath();
        var fields = new ArrayList<Step>();
        for (var step : steps) {
            if (step.field() == null) {
                var last = fields.getLast();
                path = path.segment(0);
                info = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(info)
                    .fieldContainer(type(last.on())).path(path).fieldDefinition(info.getFieldDefinition()).build();
                continue;
            }
            fields.add(step);
            path = path.segment(step.key());
            info = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(info)
                .fieldContainer(type(step.on())).path(path)
                .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(step.field())
                    .type(Scalars.GraphQLString).build())
                .build();
        }
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().executionStepInfo(info).build();
    }

    private static Object fetch(DataFetchingEnvironment env) {
        try {
            return events.invoke(null, env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void anOccurrenceStartingBelowTheRootIsReadFromTheNearestStartAboveTheField() {
        assertThat(fetch(env(step("Query", "streams"), index(), step("Stream", "details"), step("Details", "events"))))
            .isEqualTo("events$Stream$details");
        assertThat(fetch(env(step("Query", "archives"), index(), step("Archive", "details"), step("Details", "events"))))
            .isEqualTo("events$Archive$details");
        // A table-bound type further up names no occurrence of its own: the nearest start is the one.
        assertThat(fetch(env(step("Query", "archive"), step("Archive", "stream"), step("Stream", "details"),
                step("Details", "events"))))
            .isEqualTo("events$Stream$details");
    }

    @Test
    void anOccurrenceStartingAtTheRootIsReadFromTheRootThroughATablelessType() {
        assertThat(fetch(env(step("Query", "box"), step("Box", "details"), step("Details", "events"))))
            .isEqualTo("events$Query$box$details");
    }

    @Test
    void anAliasAndAListPositionChangeNoCoordinate() {
        assertThat(fetch(env(aliased("Query", "streams", "first"), index(), aliased("Stream", "details", "d"),
                aliased("Details", "events", "e"))))
            .isEqualTo("events$Stream$details");
        assertThat(fetch(env(aliased("Query", "box", "b"), aliased("Box", "details", "d"), step("Details", "events"))))
            .isEqualTo("events$Query$box$details");
    }

    @Test
    void aPathNamingNoOccurrenceIsAGeneratorBugNamingThePathFromTheRoot() {
        assertThatThrownBy(() -> fetch(env(step("Query", "crate"), step("Crate", "details"), step("Details", "events"))))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("no occurrence of Details.events at Query.crate.details.events");
    }
}
