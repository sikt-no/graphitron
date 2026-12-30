package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.CompilationTier;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link LookupKeyset#scatter}, compiled as a consumer compiles it and run over rows built by hand: each
 * row placed at the index it carries under the keyset's label, a slot no row reached left {@code null},
 * and a second row at one slot failing the field, which the build's refusal of a key reaching several
 * rows leaves no lookup able to reach.
 */
@CompilationTier
class LookupKeysetScatterTest {

    private static final String LABEL = "__slot__";

    private static EmittedCodeHarness harness;
    private static Method place;

    @BeforeAll
    static void compile() {
        var record = ClassName.get(Record.class);
        Set<String> used = new HashSet<>(Set.of("flat", "n", "out"));
        var names = new LookupKeyset.Locals("input", "keys", LABEL);
        var method = MethodSpec.methodBuilder("place")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(ClassName.get(List.class), record))
            .addParameter(ParameterizedTypeName.get(ClassName.get(Result.class), record), "flat")
            .addParameter(int.class, LookupKeyset.COUNT)
            .addCode(LookupKeyset.scatter("Query.things", CodeBlock.of("flat"), "out", names, used))
            .addStatement("return out")
            .build();
        harness = EmittedCodeHarness.compileStrictly(Map.of("scatter.Scatter",
            TypeSpec.classBuilder("Scatter").addModifiers(Modifier.PUBLIC).addMethod(method).build()));
        place = harness.method("scatter.Scatter", "place");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Result<Record> rows(int... slots) {
        var ctx = DSL.using(SQLDialect.DEFAULT);
        var slot = DSL.field(DSL.name(LABEL), Integer.class);
        var value = DSL.field(DSL.name("v"), String.class);
        Result<Record> result = ctx.newResult(List.of(slot, value));
        for (int s : slots) {
            var row = ctx.newRecord(slot, value);
            row.set(slot, s);
            row.set(value, "row at " + s);
            result.add(row);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Record> place(Result<Record> flat, int n) throws Exception {
        try {
            return (List<Record>) place.invoke(null, flat, n);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
    }

    @Test
    void eachRowIsPlacedAtItsSlotAndASlotNoRowReachedIsNull() throws Exception {
        var placed = place(rows(2, 0), 3);
        assertThat(placed).hasSize(3);
        assertThat(placed.get(0).get("v")).isEqualTo("row at 0");
        assertThat(placed.get(1)).isNull();
        assertThat(placed.get(2).get("v")).isEqualTo("row at 2");
    }

    @Test
    void aSecondRowAtOneSlotFailsTheField() {
        assertThatThrownBy(() -> place(rows(1, 0, 1), 2))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("two rows answer key 1 of Query.things");
    }
}
