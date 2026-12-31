package no.sikt.graphitron.model.read;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two values have one {@link ValueText} exactly where they are equal. */
class ValueTextTest {

    private sealed interface Arm {
        record One(String name) implements Arm {}
        record Other(String name) implements Arm {}
    }

    private record Holding(Object held) {}

    @Test
    void aSetAndAMapReadTheSameInAnyOrder() {
        assertThat(ValueText.of(new LinkedHashSet<>(List.of("a", "b"))))
            .isEqualTo(ValueText.of(new LinkedHashSet<>(List.of("b", "a"))));
        var forwards = new LinkedHashMap<>(Map.of("a", 1));
        forwards.put("b", 2);
        var backwards = new LinkedHashMap<>(Map.of("b", 2));
        backwards.put("a", 1);
        assertThat(ValueText.of(new Holding(forwards))).isEqualTo(ValueText.of(new Holding(backwards)));
    }

    @Test
    void aListsOrderCounts() {
        assertThat(ValueText.of(List.of("a", "b"))).isNotEqualTo(ValueText.of(List.of("b", "a")));
    }

    @Test
    void whatDiffersIsSeenWhereItsPlainTextWouldNot() {
        assertThat(ValueText.of(List.of("a, b"))).isNotEqualTo(ValueText.of(List.of("a", "b")));
        assertThat(ValueText.of(new Arm.One("x"))).isNotEqualTo(ValueText.of(new Arm.Other("x")));
        assertThat(ValueText.of(Optional.empty())).isNotEqualTo(ValueText.of(Optional.of("")));
        assertThat(ValueText.of(null)).isNotEqualTo(ValueText.of("null"));
        assertThat(ValueText.of(Path.of("a"))).isNotEqualTo(ValueText.of(Path.of("b")));
    }

    @Test
    void aTypeWithNoTextOfItsOwnIsRefused() {
        assertThatThrownBy(() -> ValueText.of(new Holding(new StringBuilder("x"))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("java.lang.StringBuilder");
    }
}
