package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.SQLDialect;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a keyed derived table accepts: at least one key column, and one value per key column for a key
 * row. A key wider than jOOQ's typed rows carry beside the index is rendered as {@code RowN}s, compiled
 * strictly and run here; the typed tables it renders run in {@link RootReadEmitterLookupTest} and
 * {@link QueryNodeEmitterExecutionTest}.
 */
@UnitTier
class KeyedValuesTest {

    private static final CodeBlock TABLE = CodeBlock.of("t");

    private static List<ColumnRef> columns(int count) {
        return IntStream.range(0, count).mapToObj(i -> new ColumnRef("c" + i, "C" + i, "java.lang.Integer")).toList();
    }

    @Test
    void aKeyOfTwentyOneColumnsFitsBesideTheIndex() {
        var values = new KeyedValues("input", TABLE, columns(KeyedValues.MAX_KEY_COLUMNS));
        assertThat(values.key()).hasSize(21);
    }

    @Test
    void aKeyWiderThanTheTypedRowsIsRowsOfAnyWidthKeyedByTheirIndex() throws Exception {
        int width = KeyedValues.MAX_KEY_COLUMNS + 2;
        var key = columns(width);
        var values = new KeyedValues("input", CodeBlock.of("Wide"), key);
        assertThat(values.wide()).isTrue();

        // The catalog's stand-in: a class whose constants are the key's columns, then a method declaring
        // the table over two positions, each cell the position times a hundred plus its column.
        var field = ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), ClassName.get(Integer.class));
        var wide = TypeSpec.classBuilder("Wide").addModifiers(Modifier.PUBLIC);
        key.forEach(c -> wide.addField(FieldSpec.builder(field, c.javaName(), Modifier.PUBLIC, Modifier.STATIC,
                Modifier.FINAL)
            .initializer("$T.field($T.name($S), $T.class)", DSL.class, DSL.class, c.sqlName(), Integer.class).build()));
        var anyTable = ParameterizedTypeName.get(ClassName.get(Table.class), WildcardTypeName.subtypeOf(Object.class));
        var cells = IntStream.range(0, width).mapToObj(j -> CodeBlock.of("p * 100 + $L", j)).toList();
        var body = MethodSpec.methodBuilder("table").addModifiers(Modifier.PUBLIC, Modifier.STATIC).returns(anyTable)
            .addStatement("$T<$T> keys = new $T<>()", List.class, values.keyRowType(), java.util.ArrayList.class)
            .addStatement("for (int p = 0; p < 2; p++) keys.add($L)", values.keyRow(cells))
            .addCode(values.declare("input", CodeBlock.of("keys.size()"), CodeBlock.of("i"), "keys"))
            .addStatement("return input")
            .build();
        wide.addMethod(body);
        try (var harness = EmittedCodeHarness.compileStrictly(Map.of("keyed.Wide", wide.build()))) {
            var table = (Table<?>) harness.method("keyed.Wide", "table").invoke(null);
            assertThat(table.fields()).extracting(f -> f.getName())
                .containsExactlyElementsOf(java.util.stream.Stream.concat(java.util.stream.Stream.of(KeyedValues.INDEX),
                    key.stream().map(ColumnRef::sqlName)).toList());
            var sql = DSL.using(SQLDialect.POSTGRES).renderInlined(DSL.selectFrom(table));
            assertThat(sql).contains("(0, 0, 1, 2").contains("(1, 100, 101, 102").contains(", 122)");
        }
    }

    @Test
    void aKeyAsWideAsTheTypedRowsCarryIsTyped() {
        var values = new KeyedValues("input", TABLE, columns(KeyedValues.MAX_KEY_COLUMNS));
        assertThat(values.wide()).isFalse();
        assertThat(values.keyRowType()).isNotEqualTo(TypeName.get(org.jooq.RowN.class));
    }

    @Test
    void aTableWithNoKeyIsRefused() {
        assertThatThrownBy(() -> new KeyedValues("input", TABLE, List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no key columns");
    }

    @Test
    void aKeyRowTakesOneValuePerKeyColumn() {
        var values = new KeyedValues("input", TABLE, columns(2));
        assertThatThrownBy(() -> values.keyRow(List.of(CodeBlock.of("a"))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("given 1 values");
    }
}
