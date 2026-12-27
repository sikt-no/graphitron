package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.List;

/**
 * The record a parent is batched by: its key's columns, as a child frame reads them off the parent's row
 * with {@code Record.into(<column>, ...)}. jOOQ types records up to {@link #MAX_TYPED_DEGREE} values,
 * so a key that wide or narrower is a {@code Record<k><T1..Tk>} whose cells are read by position, and a
 * wider one is a plain {@code Record}, which {@code into} answers at that width, whose cells are read by
 * their columns. Every read of such a key's cell goes through {@link #cell}.
 */
public final class KeyRecord {

    /** The widest record or row jOOQ types: {@code Record22}, {@code Row22}. */
    public static final int MAX_TYPED_DEGREE = 22;

    private KeyRecord() {}

    /** Whether a key of {@code width} columns is wider than a typed record, so a plain {@code Record}. */
    public static boolean wide(int width) {
        return width > MAX_TYPED_DEGREE;
    }

    /** {@code Record<k><T1..Tk>} of the key columns' bound types, or {@code Record} for a {@link #wide} key. */
    public static TypeName type(List<FrameQuery.KeyColumn> key) {
        if (wide(key.size())) {
            return ClassName.get("org.jooq", "Record");
        }
        return ParameterizedTypeName.get(ClassName.get("org.jooq", "Record" + key.size()),
            key.stream().map(c -> (TypeName) ClassName.bestGuess(c.bindingType())).toArray(TypeName[]::new));
    }

    /**
     * The cell at {@code position} of the key {@code record}, a record of {@link #type}: {@code value<i>()}
     * where it is typed, {@code get(<table>.<COLUMN>)} where it is {@link #wide}, which answers the
     * column's type as well. {@code table} is the expression of the parent's table the key's columns are
     * of, such as {@code Tables.FILM}.
     */
    public static CodeBlock cell(CodeBlock record, List<FrameQuery.KeyColumn> key, int position, CodeBlock table) {
        if (wide(key.size())) {
            return CodeBlock.of("$L.get($L.$L)", record, table, key.get(position).javaName());
        }
        return CodeBlock.of("$L.value$L()", record, position + 1);
    }

    /** The expression of {@code parent}'s table constant, {@code Tables.FILM}. */
    public static CodeBlock table(FrameQuery.ParentTable parent) {
        return CodeBlock.of("$T.$L", ClassName.bestGuess(parent.constantsClassName()), parent.javaFieldName());
    }
}
