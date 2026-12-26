package no.sikt.graphitron.model.rules;

import org.jooq.DSLContext;
import org.jooq.QueryPart;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A rule's text cut at its parameters ({@link RuleText#cut}) renders as the whole text does as a
 * jOOQ template, its binds in the same places: a parameter named twice, a {@code ?n} or a brace
 * inside a string literal or a comment, and a text with no parameter at all.
 */
class PreparedRuleTextTest {

    private static final DSLContext DSL_H2 = DSL.using(SQLDialect.SQLITE);

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT a FROM t WHERE t.graph_name = ?1",
        "-- a comment naming ?2 and {0}\nSELECT a, '?1 {1}' FROM t WHERE t.graph_name = ?1 AND t.at = ?2\n"
            + "UNION ALL SELECT a, 'it''s ?2' FROM u WHERE u.graph_name = ?1",
        "SELECT 1 AS one",
        "SELECT ?2 AS b, ?1 AS a FROM t WHERE t.g = ?1 -- trailing ?3"
    })
    @DisplayName("a cut text renders as the whole template, binds included")
    void rendersAsTheWholeTemplate(String text) {
        String templated = RuleText.templated(text);
        QueryPart[] values = {DSL.val("graph"), DSL.val(42)};
        var whole = DSL_H2.query("insert into x (a)\n" + templated, (Object[]) values);
        var prepared = RuleText.cut(templated);
        var cut = DSL_H2.query(prepared.template(), (Object[]) prepared.parts("insert into x (a)\n", "", values));
        assertThat(DSL_H2.render(cut)).isEqualTo(DSL_H2.render(whole));
        assertThat(DSL_H2.renderInlined(cut)).isEqualTo(DSL_H2.renderInlined(whole));
        assertThat(cut.getBindValues()).isEqualTo(whole.getBindValues());
    }
}
