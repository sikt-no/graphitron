package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Address;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmActor;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.Table;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link ProjectionEmitter#on} renders for a join path step, the steps read from the
 * {@code scenarios/projection-condition-step} fact document, compiled alone and run as the {@code ON}
 * condition of a join against PostgreSQL: the rows it joins are the rows the step's stated pairs and
 * method join, written out by hand.
 */
@ExecutionTier
class ProjectionStepConditionExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String CLASS = "steps.StepConditions";

    private static EmittedCodeHarness harness;
    private static Method methodOnly;
    private static Method pairsOnly;
    private static Method pairsAndMethod;

    @BeforeAll
    static void compile() throws Exception {
        var spec = TypeSpec.classBuilder("StepConditions").addModifiers(Modifier.PUBLIC)
            .addMethod(condition("methodOnly", Customer.class, Address.class, step("Customer", "district", 0)))
            .addMethod(condition("pairsOnly", Film.class, FilmActor.class, step("Film", "castExceptEd", 0)))
            .addMethod(condition("pairsAndMethod", FilmActor.class, Actor.class, step("Film", "castExceptEd", 1)))
            .build();
        harness = EmittedCodeHarness.compileStrictly(Map.of(CLASS, spec));
        var type = harness.load(CLASS);
        methodOnly = type.getMethod("methodOnly", Customer.class, Address.class);
        pairsOnly = type.getMethod("pairsOnly", Film.class, FilmActor.class);
        pairsAndMethod = type.getMethod("pairsAndMethod", FilmActor.class, Actor.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("a step joined by a condition method alone joins the rows the method admits")
    void aStepJoinedByAMethodAlone() throws Exception {
        var a = Tables.CUSTOMER.as("a");
        var b = Tables.ADDRESS.as("b");
        var on = (Condition) methodOnly.invoke(null, a, b);
        assertThat(joined(a, b, a.CUSTOMER_ID, b.ADDRESS_ID, on))
            .isNotEmpty()
            .isEqualTo(joined(a, b, a.CUSTOMER_ID, b.ADDRESS_ID, a.ADDRESS_ID.eq(b.ADDRESS_ID)));
    }

    @Test
    @DisplayName("a step joined on its column pairs alone joins the rows whose pairs are equal")
    void aStepJoinedOnItsPairsAlone() throws Exception {
        var a = Tables.FILM.as("a");
        var b = Tables.FILM_ACTOR.as("b");
        var on = (Condition) pairsOnly.invoke(null, a, b);
        assertThat(joined(a, b, a.FILM_ID, b.ACTOR_ID, on))
            .isNotEmpty()
            .isEqualTo(joined(a, b, a.FILM_ID, b.ACTOR_ID, a.FILM_ID.eq(b.FILM_ID)));
    }

    @Test
    @DisplayName("a step a method filters beside its pairs joins the rows both admit, and drops what the method refuses")
    void aStepFilteredBesideItsPairs() throws Exception {
        var a = Tables.FILM_ACTOR.as("a");
        var b = Tables.ACTOR.as("b");
        var on = (Condition) pairsAndMethod.invoke(null, a, b);
        var rows = joined(a, b, a.FILM_ID, b.ACTOR_ID, on);
        var pairsOnly = joined(a, b, a.FILM_ID, b.ACTOR_ID, a.ACTOR_ID.eq(b.ACTOR_ID));
        assertThat(rows)
            .isNotEmpty()
            .isEqualTo(joined(a, b, a.FILM_ID, b.ACTOR_ID, a.ACTOR_ID.eq(b.ACTOR_ID).and(b.FIRST_NAME.ne("ED"))));
        assertThat(pairsOnly).as("the method drops the rows of an actor named ED").hasSizeGreaterThan(rows.size());
    }

    /** A static method taking the step's two tables, returning what {@code on} renders for them. */
    private static MethodSpec condition(String name, Class<?> from, Class<?> to, ProjectionQuery.Step step) {
        return MethodSpec.methodBuilder(name).addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Condition.class)
            .addParameter(ClassName.get(from), "a")
            .addParameter(ClassName.get(to), "b")
            .addStatement("return $L", ProjectionEmitter.on(step, "a", "b"))
            .build();
    }

    /** The key pairs a join of {@code a} and {@code b} on {@code on} returns. */
    private static Set<List<Object>> joined(Table<?> a, Table<?> b, Field<?> left, Field<?> right, Condition on) {
        return TestDatabase.dsl().select(left, right).from(a).join(b).on(on).fetch().stream()
            .map((Record2<?, ?> row) -> List.<Object>of(row.value1(), row.value2()))
            .collect(Collectors.toSet());
    }

    private static ProjectionQuery.Step step(String type, String field, int position) {
        return FACTS.read("scenarios/projection-condition-step", graph -> ProjectionQuery.read(graph.handle()).get(type)
            .arms().stream().filter(arm -> arm.field().equals(field)).findFirst().orElseThrow().steps().get(position));
    }
}
