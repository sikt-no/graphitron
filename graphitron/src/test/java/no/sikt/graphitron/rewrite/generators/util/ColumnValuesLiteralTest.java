package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.DayOfWeek;
import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generated {@code ColumnValues.literal}, compiled and called: a jOOQ-generated enum constant
 * answers the value the database stores, which differs from its name where that value is no Java
 * identifier, and every other value, a plain Java enum and {@code null} among them, comes back as it
 * went in.
 */
@UnitTier
class ColumnValuesLiteralTest {

    private static final String PACKAGE = "columnliteral";

    private static EmittedCodeHarness harness;
    private static Method literal;

    @BeforeAll
    static void compile() throws Exception {
        var units = new HashMap<String, TypeSpec>();
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        literal = harness.load(PACKAGE + ".util." + ColumnValuesClassGenerator.CLASS_NAME)
            .getMethod("literal", Object.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Object literal(Object value) throws Exception {
        return literal.invoke(null, value);
    }

    @Test
    void aGeneratedEnumConstantAnswersTheValueTheDatabaseStores() throws Exception {
        assertThat(literal(MpaaRating.PG_13)).isEqualTo("PG-13");
        assertThat(literal(MpaaRating.NC_17)).isEqualTo("NC-17");
        assertThat(literal(MpaaRating.G)).isEqualTo("G");
    }

    @Test
    void anyOtherValueComesBackUnchanged() throws Exception {
        assertThat(literal("PG_13")).isEqualTo("PG_13");
        assertThat(literal(42)).isEqualTo(42);
        assertThat(literal(DayOfWeek.MONDAY)).isSameAs(DayOfWeek.MONDAY);
        assertThat(literal(null)).isNull();
    }
}
