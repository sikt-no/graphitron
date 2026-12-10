package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;

import java.util.ArrayList;
import java.util.List;

/**
 * A batch's keys as a derived table, {@code VALUES (__idx__, key...)}: one row per position of the
 * batch, its index first, then one cell per key column, each bound at the {@code DataType} of the
 * column it is a key of. The index is what a reader maps each answering row back to its key by,
 * since the database reads the table in no stated order.
 *
 * <pre>{@code
 * List<Row1<Integer>> keys = new ArrayList<>(n);
 * for (int i = 0; i < n; i++) keys.add(DSL.row(DSL.val(ids.get(i), film.FILM_ID.getDataType())));
 * Table<Record2<Integer, Integer>> input = DSL.values(IntStream.range(0, n).boxed()
 *         .collect(Rows.toRowArray(i -> DSL.val(i), i -> keys.get(i).field1())))
 *     .as("filmsInput", "__idx__", "film_id");
 * ... .from(film.join(input).on(film.FILM_ID.eq(input.field("film_id", film.FILM_ID.getDataType())))) ...
 * }</pre>
 *
 * <p>A key is one typed row per position, built where it is read, so its columns stay a tuple; the
 * table is collected from those rows by jOOQ's typed {@code Rows.toRowArray}, so no generic array is
 * created and nothing is cast. The cells and the join predicate are spelled here alone, and every
 * {@code VALUES} cell in the generator binds through {@link #cell}.
 *
 * @param alias the derived table's alias
 * @param table the expression of the table whose columns the key's cells are bound at, a local or a
 *              constants reference such as {@code Tables.FILM}
 * @param key   the key's columns, in cell order
 */
public record KeyedValues(String alias, CodeBlock table, List<ColumnRef> key) {

    /**
     * The label of the derived table's index column, which a reader selects and reads back to place
     * each row at its key's position.
     */
    public static final String INDEX = "__idx__";

    /**
     * jOOQ's typed rows and records stop at 22 cells, and the index takes one, so a key carries at
     * most 21 columns.
     */
    public static final int MAX_KEY_COLUMNS = 21;

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");

    public KeyedValues {
        key = List.copyOf(key);
        if (key.isEmpty()) {
            throw new IllegalArgumentException("the derived table " + alias + " has no key columns");
        }
        if (key.size() > MAX_KEY_COLUMNS) {
            throw new IllegalArgumentException("the derived table " + alias + " keys on " + key.size()
                + " columns, more than jOOQ's typed rows carry beside the index");
        }
    }

    /** {@code Row<k><T1..Tk>}: one position's key, its columns' bound types. */
    public TypeName keyRowType() {
        return ParameterizedTypeName.get(ClassName.get("org.jooq", "Row" + key.size()),
            key.stream().map(CatalogRefs::columnType).toArray(TypeName[]::new));
    }

    /** {@code Table<Record<k+1><Integer, T1..Tk>>}: the derived table. */
    public TypeName tableType() {
        var types = new ArrayList<TypeName>();
        types.add(ClassName.get(Integer.class));
        key.forEach(column -> types.add(CatalogRefs.columnType(column)));
        return ParameterizedTypeName.get(ClassName.get("org.jooq", "Table"),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Record" + (key.size() + 1)),
                types.toArray(TypeName[]::new)));
    }

    /**
     * {@code DSL.row(<cell>, ...)}: one position's key, a {@link #keyRowType}, from one value
     * expression per key column in order, each bound by {@link #cell}.
     */
    public CodeBlock keyRow(List<CodeBlock> values) {
        if (values.size() != key.size()) {
            throw new IllegalArgumentException("the derived table " + alias + " keys on " + key.size()
                + " columns, given " + values.size() + " values");
        }
        var cells = new ArrayList<CodeBlock>();
        for (int i = 0; i < key.size(); i++) {
            cells.add(cell(table, key.get(i), values.get(i)));
        }
        return CodeBlock.of("$T.row($L)", DSL, CodeBlock.join(cells, ", "));
    }

    /**
     * The derived table as the local {@code local}: one row per position {@code 0..count-1}, its
     * index {@code index}, an {@code int} expression of the position {@code i}, then the cells of
     * {@code keys.get(i)}, {@code keys} being a {@code List} of {@link #keyRowType}. The batch must
     * not be empty, since {@code VALUES} takes no empty set of rows.
     */
    public CodeBlock declare(String local, CodeBlock count, CodeBlock index, String keys) {
        var columns = new ArrayList<CodeBlock>();
        columns.add(CodeBlock.of("i -> $T.val($L)", DSL, index));
        for (int i = 0; i < key.size(); i++) {
            columns.add(CodeBlock.of("i -> $L.get(i).field$L()", keys, i + 1));
        }
        var labels = CodeBlock.builder().add("$S, $S", alias, INDEX);
        key.forEach(column -> labels.add(", $S", column.sqlName()));
        return CodeBlock.builder()
            .add("$T $L = $T.values($T.range(0, $L).boxed()\n", tableType(), local, DSL,
                ClassName.get("java.util.stream", "IntStream"), count)
            .indent().indent()
            .add(".collect($T.toRowArray($L)))\n", ClassName.get("org.jooq", "Rows"), CodeBlock.join(columns, ", "))
            .unindent()
            .add(".as($L);\n", labels.build())
            .unindent()
            .build();
    }

    /** {@code <local>.field("__idx__", Integer.class)}: the derived table's index column. */
    public static CodeBlock index(String local) {
        return CodeBlock.of("$L.field($S, $T.class)", local, INDEX, Integer.class);
    }

    /** The predicate joining {@link #table} to the derived table {@code local}, see {@link #on(CodeBlock, List, String)}. */
    public CodeBlock on(String local) {
        return on(table, key, local);
    }

    /**
     * {@code DSL.val(<value>, <table>.<COLUMN>.getDataType())}: a value bound as a cell of
     * {@code column}, through its registered converter. What that renders is the binding's decision:
     * for the key columns batched here a plain bind, for a Postgres enum column the cast the
     * database needs as the operand.
     */
    public static CodeBlock cell(CodeBlock table, ColumnRef column, CodeBlock value) {
        return CodeBlock.of("$T.val($L, $L.$L.getDataType())", DSL, value, table, column.javaName());
    }

    /**
     * The predicate joining {@code table} to the derived table {@code local} over {@code key}:
     * {@code <table>.<COL>.eq(<local>.field("<sqlName>", <table>.<COL>.getDataType()))} per column,
     * chained with {@code .and(...)}. Each operand is read back by the label the declaration wrote and
     * typed by the receiving column, so it never coerces; each equality is
     * {@link ColumnComparison#equalityAgainstField}'s.
     *
     * <p>{@code ON}, never {@code USING}: a {@code USING} column must be a plain column name, which a
     * client-side computed column is not; Oracle forbids qualifying one anywhere in the statement, and
     * a projection qualifies every column it selects; and a path through a junction table can carry a
     * second column of the key's name, which makes an unqualified one ambiguous.
     */
    public static CodeBlock on(CodeBlock table, List<ColumnRef> key, String local) {
        var on = CodeBlock.builder();
        for (int i = 0; i < key.size(); i++) {
            var column = key.get(i);
            var operand = CodeBlock.of("$L.field($S, $L.$L.getDataType())", local, column.sqlName(), table,
                column.javaName());
            on.add(i == 0 ? "$L" : ".and($L)", ColumnComparison.equalityAgainstField(table, column, column, operand));
        }
        return on.build();
    }
}
