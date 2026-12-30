package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;

import java.nio.file.Files;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The fetchers {@link HeldReadEmitter} renders, compiled and called with what a parent holds. */
@PipelineTier
class HeldReadEmitterTest {

    private static final ClassName OUTCOME = ClassName.get(Outcome.class);
    private static final Value TRIMMED = new Value.Member("java.lang.String", "trim");

    private static EmittedCodeHarness harness;
    private static Class<?> fetchers;

    @BeforeAll
    static void compile() throws Exception {
        var type = TypeSpec.classBuilder("HeldFetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(HeldReadEmitter.render(List.of(at("bare", TRIMMED, false, false)), OUTCOME))
            .addMethod(HeldReadEmitter.render(List.of(at("itself", new Value.Itself(), false, false)), OUTCOME))
            .addMethod(HeldReadEmitter.render(List.of(at("caught", TRIMMED, true, false)), OUTCOME))
            .addMethod(HeldReadEmitter.render(List.of(at("list", new Value.Itself(), true, true)), OUTCOME))
            .addMethod(HeldReadEmitter.render(
                List.of(at("both", TRIMMED, true, false), at("both", TRIMMED, false, false)), OUTCOME))
            .build();
        var file = JavaFile.builder("held", type).build().writeToPath(Files.createTempDirectory("held"));
        harness = EmittedCodeHarness.compileFilesStrictly(List.of(file));
        fetchers = harness.load("held.HeldFetchers");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Occurrence at(String field, Value value, boolean outcome, boolean nonNullList) {
        return new Occurrence("Query.held." + field, "Held", field, value, outcome, nonNullList);
    }

    private static Object fetch(String field, Object source) throws Exception {
        return fetchers.getMethod(field, Object.class).invoke(null, source);
    }

    @Test
    void aMemberIsCalledAndAnObjectPassingThroughIsHandedOn() throws Exception {
        assertThat(fetch("bare", " a ")).isEqualTo("a");
        var held = List.of("a", "b");
        assertThat(fetch("itself", held)).isSameAs(held);
    }

    @Test
    void aSuccessIsReadByWhatItHolds() throws Exception {
        assertThat(fetch("caught", new Outcome.Success<>(" a "))).isEqualTo("a");
        assertThat(fetch("list", new Outcome.Success<>(List.of("a")))).isEqualTo(List.of("a"));
    }

    @Test
    void anErrorArmAndASuccessOfNothingAnswerNothing() throws Exception {
        for (var nothing : List.of(new Outcome.ErrorList<>(List.of()), new Outcome.Success<>(null))) {
            assertThat(fetch("caught", nothing)).isNull();
            assertThat(fetch("list", nothing)).as("a non-null list").isEqualTo(List.of());
        }
    }

    @Test
    void aFieldUnderAnOutcomeAndUnderTheBareObjectReadsBoth() throws Exception {
        assertThat(fetch("both", new Outcome.Success<>(" a "))).isEqualTo("a");
        assertThat(fetch("both", " a ")).isEqualTo("a");
    }

    @Test
    void aFieldReadTwoWaysIsRefused() {
        assertThatThrownBy(() -> HeldReadEmitter.render(
            List.of(at("torn", TRIMMED, false, false), at("torn", new Value.Itself(), false, false)), OUTCOME))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Held.torn");
    }
}
