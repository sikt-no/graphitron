package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The one aggregate a {@code @pivot}'s slot reads: the value column over the rows whose discriminator
 * column equals the slot's token. The token is text in the schema and is converted to the column's own
 * type, so a discriminator holding a number, a boolean or a database enum is compared as one. The value
 * is folded by {@code max}, a boolean by {@code bool_or}, since the database has no {@code max} of one; a
 * boolean a converter reads off another type is folded as that type.
 */
public final class PivotAggregate {

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");

    private static final String PRESENT = "__pivot_present__";

    private PivotAggregate() {}

    /**
     * What a pivot no slot of is selected from selects: an aggregate too, since the read is one row, whether
     * several rows match or none, only while it aggregates.
     */
    public static CodeBlock present() {
        return CodeBlock.of("$T.count().as($S)", DSL, PRESENT);
    }

    /**
     * The aggregate over the table local {@code table}, named {@code alias}: {@code value} and
     * {@code on} the columns' jOOQ names, {@code valueType} the class the value column binds to and
     * {@code valueDatabaseType} the one jOOQ exchanges with the database for it.
     */
    public static CodeBlock of(String table, String value, String valueType, String valueDatabaseType, String on,
                               String token, String alias) {
        boolean bool = "java.lang.Boolean".equals(valueType) && valueType.equals(valueDatabaseType);
        return CodeBlock.of("$T.$L($L.$L).filterWhere($L.$L.eq($T.inline($S, $L.$L))).as($S)",
            DSL, bool ? "boolOr" : "max", table, value,
            table, on, DSL, token, table, on, alias);
    }
}
