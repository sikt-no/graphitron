package no.sikt.graphitron.model.rules;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A rule holding {@code LIKE}, {@code ILIKE} or {@code REGEXP} is refused ({@link RuleText#replanning}),
 * since H2 plans such a statement again at every execution; the word in a string literal, in a
 * comment or inside a longer name is no predicate and passes.
 */
class ReplanningRuleTest {

    @Test
    @DisplayName("a LIKE, ILIKE or REGEXP predicate is named")
    void aPredicateIsNamed() {
        assertThat(RuleText.replanning("SELECT 1 FROM t WHERE t.a LIKE 'x%'")).isEqualTo("LIKE");
        assertThat(RuleText.replanning("SELECT 1 FROM t WHERE t.a not like 'x%'")).isEqualTo("LIKE");
        assertThat(RuleText.replanning("SELECT 1 FROM t WHERE t.a ILIKE 'x%'")).isEqualTo("ILIKE");
        assertThat(RuleText.replanning("SELECT 1 FROM t WHERE t.a REGEXP 'x'")).isEqualTo("REGEXP");
    }

    @Test
    @DisplayName("the word in a literal, a comment or a longer name is no predicate")
    void theWordElsewhereIsNone() {
        assertThat(RuleText.replanning("""
            -- a name like this one
            SELECT 'named like the embeddable' AS liked, t.likeness
              FROM t WHERE LEFT(t.a, 1) = '$'""")).isNull();
    }
}
