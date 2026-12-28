package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.ArgumentConversion.Container;
import no.sikt.graphitron.emit.ArgumentConversion.Element;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ArgumentConversion}'s conversions, compiled strictly and run: each element and container a
 * binding can state, read off a map as a call's arguments are, into a local of the parameter's type,
 * which compiling checks. A list arrives as a {@code java.util.List} and is copied into a set or an
 * array in its order, an absent value is null and so is an absent element.
 */
@UnitTier
class ArgumentConversionTest {

    private static final String PACKAGE = "conversion";
    private static final ClassName STRING = ClassName.get(String.class);
    private static final ClassName INTEGER = ClassName.get(Integer.class);
    private static final ClassName DAY = ClassName.get(DayOfWeek.class);
    private static final ClassName SET = ClassName.get(Set.class);
    private static final ClassName LIST = ClassName.get(List.class);
    private static final TypeName ARGS = ParameterizedTypeName.get(ClassName.get(Map.class), STRING,
        ClassName.get(Object.class));

    private static EmittedCodeHarness harness;
    private static Map<String, Method> probes;

    @BeforeAll
    static void emit() throws Exception {
        var made = MethodSpec.methodBuilder("made")
            .addModifiers(Modifier.STATIC)
            .returns(STRING)
            .addParameter(ParameterizedTypeName.get(ClassName.get(Map.class), WildcardTypeName.subtypeOf(Object.class),
                WildcardTypeName.subtypeOf(Object.class)), "in")
            .addStatement("return $S + in.get($S)", "made:", "t")
            .build();
        var decoded = MethodSpec.methodBuilder("decoded")
            .addModifiers(Modifier.STATIC)
            .returns(STRING)
            .addParameter(Object.class, "in")
            .addStatement("return $S + in", "decoded:")
            .build();
        var host = TypeSpec.classBuilder("Probes").addModifiers(Modifier.PUBLIC)
            .addMethod(made).addMethod(decoded)
            .addMethod(probe("asSentOne", new Element.AsSent(), Container.SINGLE, STRING))
            .addMethod(probe("asSentPrimitive", new Element.AsSent(), Container.SINGLE, TypeName.INT))
            .addMethod(probe("asSentList", new Element.AsSent(), Container.LIST, ParameterizedTypeName.get(LIST, STRING)))
            .addMethod(probe("asSentSet", new Element.AsSent(), Container.SET, ParameterizedTypeName.get(SET, STRING)))
            .addMethod(probe("asSentArray", new Element.AsSent(), Container.ARRAY, ArrayTypeName.of(INTEGER)))
            .addMethod(probe("asSentIntArray", new Element.AsSent(), Container.ARRAY, ArrayTypeName.of(TypeName.INT)))
            .addMethod(probe("enumOne", new Element.EnumValueOf(), Container.SINGLE, DAY))
            .addMethod(probe("enumList", new Element.EnumValueOf(), Container.LIST, ParameterizedTypeName.get(LIST, DAY)))
            .addMethod(probe("enumSet", new Element.EnumValueOf(), Container.SET, ParameterizedTypeName.get(SET, DAY)))
            .addMethod(probe("enumArray", new Element.EnumValueOf(), Container.ARRAY, ArrayTypeName.of(DAY)))
            .addMethod(probe("builtOne", new Element.Built("made"), Container.SINGLE, STRING))
            .addMethod(probe("builtList", new Element.Built("made"), Container.LIST, ParameterizedTypeName.get(LIST, STRING)))
            .addMethod(probe("builtSet", new Element.Built("made"), Container.SET, ParameterizedTypeName.get(SET, STRING)))
            .addMethod(probe("builtArray", new Element.Built("made"), Container.ARRAY, ArrayTypeName.of(STRING)))
            .addMethod(probe("nodeId", new Element.NodeIdRecord("decoded"), Container.SET, STRING))
            .build();
        var dir = Files.createTempDirectory("conversion");
        harness = EmittedCodeHarness.compileFilesStrictly(
            List.of(JavaFile.builder(PACKAGE, host).build().writeToPath(dir)));
        probes = harness.methods(PACKAGE + ".Probes");
    }

    /** A method reading {@code value} off its argument map into {@code declared}, and handing it back. */
    private static MethodSpec probe(String name, Element element, Container container, TypeName declared) {
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ARGS, "args");
        ArgumentConversion.declare(element, container, declared, "value",
                (type, local) -> ArgumentReads.declare(type, local,
                    ArgumentReads.typed(type, CodeBlock.of("args.get($S)", "value"))),
                IllegalStateException::new)
            .forEach(method::addStatement);
        return method.addStatement("return value").build();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Object run(String probe, Object value) throws Exception {
        var args = new HashMap<String, Object>();
        args.put("value", value);
        return probes.get(probe).invoke(null, args);
    }

    private static Object absent(String probe) throws Exception {
        return probes.get(probe).invoke(null, new HashMap<String, Object>());
    }

    @Test
    void aValueAsSentIsTakenAsItArrives() throws Exception {
        assertThat(run("asSentOne", "title")).isEqualTo("title");
        assertThat(run("asSentPrimitive", 7)).isEqualTo(7);
        assertThat(run("asSentList", List.of("a", "b"))).isEqualTo(List.of("a", "b"));
    }

    @Test
    void aListIsCopiedIntoASetInItsOrder() throws Exception {
        var set = run("asSentSet", List.of("b", "a", "b"));
        assertThat(set).isInstanceOf(LinkedHashSet.class);
        assertThat(new java.util.ArrayList<Object>((Set<?>) set)).containsExactly("b", "a");
    }

    @Test
    void aListIsCopiedIntoAnArrayInItsOrder() throws Exception {
        assertThat((Integer[]) run("asSentArray", Arrays.asList(3, null, 1))).containsExactly(3, null, 1);
        assertThat((int[]) run("asSentIntArray", List.of(3, 1))).containsExactly(3, 1);
    }

    @Test
    void anEnumValueIsTheConstantOfItsNameInEachContainer() throws Exception {
        assertThat(run("enumOne", "MONDAY")).isEqualTo(DayOfWeek.MONDAY);
        assertThat(run("enumList", Arrays.asList("FRIDAY", null, "MONDAY")))
            .isEqualTo(Arrays.asList(DayOfWeek.FRIDAY, null, DayOfWeek.MONDAY));
        var set = run("enumSet", Arrays.asList("FRIDAY", null, "MONDAY"));
        assertThat(set).isInstanceOf(LinkedHashSet.class);
        assertThat(new java.util.ArrayList<Object>((Set<?>) set)).containsExactly(DayOfWeek.FRIDAY, null, DayOfWeek.MONDAY);
        assertThat((DayOfWeek[]) run("enumArray", Arrays.asList("FRIDAY", null)))
            .containsExactly(DayOfWeek.FRIDAY, null);
    }

    @Test
    void anInputObjectIsMadeIntoItsClassInEachContainer() throws Exception {
        assertThat(run("builtOne", Map.of("t", 1))).isEqualTo("made:1");
        assertThat(run("builtList", Arrays.asList(Map.of("t", 1), null))).isEqualTo(Arrays.asList("made:1", null));
        var set = run("builtSet", List.of(Map.of("t", 2), Map.of("t", 1)));
        assertThat(set).isInstanceOf(LinkedHashSet.class);
        assertThat(new java.util.ArrayList<Object>((Set<?>) set)).containsExactly("made:2", "made:1");
        assertThat((String[]) run("builtArray", List.of(Map.of("t", 1)))).containsExactly("made:1");
    }

    @Test
    void aNodeIdIsHandedToItsDecodeWhateverItsContainer() throws Exception {
        assertThat(run("nodeId", List.of("x"))).isEqualTo("decoded:[x]");
    }

    @Test
    void anAbsentValueIsNullInEveryContainer() throws Exception {
        for (var probe : List.of("asSentOne", "asSentList", "asSentSet", "asSentArray", "enumOne", "enumList",
                "enumSet", "enumArray", "builtOne", "builtList", "builtSet", "builtArray")) {
            assertThat(absent(probe)).as(probe).isNull();
        }
    }
}
