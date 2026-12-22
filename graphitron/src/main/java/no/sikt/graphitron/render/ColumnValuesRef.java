package no.sikt.graphitron.render;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * Where the generated column-value helper lives, {@code <outputPackage>.util.ColumnValues}, and the
 * calls on it the store-fed emitters make: {@code fromWire}, the column's own coercion of a client's
 * wire value behind the size bound every {@code ColumnValues} entry point applies, and
 * {@code literal}, a read's database literal. Generator configuration
 * plus a fixed convention, as {@link NodeIdEncoderRef} is.
 */
public final class ColumnValuesRef {

    /** The simple name the column-values generator emits, restated here rather than imported across tiers. */
    private static final String SIMPLE_NAME = "ColumnValues";

    private ColumnValuesRef() {}

    /** The column-values class for a run emitting into {@code outputPackage}. */
    public static ClassName of(String outputPackage) {
        return ClassName.get(outputPackage + ".util", SIMPLE_NAME);
    }

    /** The column-values class beside the other util classes of {@code utilPackage}. */
    public static ClassName inUtilPackage(String utilPackage) {
        return ClassName.get(utilPackage, SIMPLE_NAME);
    }

    /**
     * {@code ColumnValues.fromWire(<dataType>, <value>)}: {@code value} as a value of the column whose
     * {@code DataType} is {@code dataType}, {@code null} where the coercion answers none or the value is
     * too large to parse at all.
     */
    public static CodeBlock fromWire(String outputPackage, CodeBlock dataType, CodeBlock value) {
        return CodeBlock.of("$T.fromWire($L, $L)", of(outputPackage), dataType, value);
    }

    /**
     * {@code ColumnValues.literal(<value>)}: a generated enum constant's database literal, any other
     * value unchanged; what a {@code String} or {@code ID} over a database enum column answers.
     */
    public static CodeBlock literal(String outputPackage, CodeBlock value) {
        return CodeBlock.of("$T.literal($L)", of(outputPackage), value);
    }
}
