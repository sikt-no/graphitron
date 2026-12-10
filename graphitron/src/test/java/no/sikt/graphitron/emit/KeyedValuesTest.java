package no.sikt.graphitron.emit;

import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a keyed derived table accepts: at least one key column and at most the 21 jOOQ's typed rows
 * carry beside the index, and one value per key column for a key row. The tables it renders run in
 * {@link RootReadEmitterLookupTest} and {@link QueryNodeEmitterExecutionTest}.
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
    void aKeyWiderThanTheTypedRowsIsRefused() {
        assertThatThrownBy(() -> new KeyedValues("input", TABLE, columns(KeyedValues.MAX_KEY_COLUMNS + 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("22 columns");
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
