package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.emit.RootQuery.FieldKey;
import no.sikt.graphitron.emit.RootQuery.LookupArg;
import no.sikt.graphitron.emit.RootQuery.NodeDecode;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnValuesRef;
import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.SourceVersion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A lookup's keys as rows of a {@code VALUES} table, the one rendering a root lookup and a lookup
 * read inline by a projection unit share: each key argument read once into a local named after it,
 * {@code n} keys, the length of the first list argument or one where none is a list, then per key one
 * typed row ({@link KeyedValues}), its index followed by its key columns, each bound at its column's
 * own {@code DataType}, a column key's wire value read at its column as the store states its
 * conversion. A node id is decoded once per key: one read off an input object's field leaves its
 * columns {@code null} where it is absent and fails the field where it does not decode, and a
 * top-level one does the same, or, where the caller requires it, fails the field where it is absent
 * too. A column left {@code null} keys no row. The table joins the rows on every key column.
 *
 * <p>The caller places what answers no keys between the reads and the rows, since {@code VALUES}
 * takes no empty set of rows.
 */
final class LookupKeyset {

    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");

    private LookupKeyset() {}

    /** How the caller reads one key argument's value: by its name, and whether it takes a list. */
    interface ArgumentRead {
        CodeBlock read(String argument, boolean list);
    }

    /**
     * The keyset as rendered: the statements reading each argument and declaring {@code n}, whether any
     * argument is a list so {@code n} can be zero, the statements building the key rows and declaring
     * the derived table {@code input} from them, and the derived table, whose {@link KeyedValues#on}
     * joins it.
     */
    record Rendered(CodeBlock reads, boolean counted, CodeBlock rows, KeyedValues input) {}

    /** The local the derived table is declared as. */
    static final String INPUT = "input";

    /** The local the number of keys is declared as. */
    static final String COUNT = "n";

    /**
     * The keys of the lookup {@code fieldName}, read by {@code argument}, as rows keyed at the columns of
     * the table local {@code table}. {@code used} holds every local the caller's body declares, which the
     * keyset's locals keep apart from, and gains the ones it declares; it declares {@code n}, {@code i},
     * {@code keys} and {@link #INPUT} itself, which the caller keeps free. {@code requireNodeId} fails the
     * field where a top-level node id is absent, rather than keying no row.
     */
    static Rendered render(String fieldName, List<LookupArg> keys, String table, ArgumentRead argument,
                           boolean requireNodeId, Set<String> used, String outputPackage) {
        var reads = CodeBlock.builder();
        // Each argument read once, into a local named after it.
        var locals = new ArrayList<String>();
        String primary = null;
        for (var key : keys) {
            String local = localFor(key.argument(), used);
            locals.add(local);
            if (key.list()) {
                reads.addStatement("$T<?> $L = $L", LIST, local, argument.read(key.argument(), true));
                if (primary == null) primary = local;
            } else {
                reads.addStatement("$T $L = $L", Object.class, local, argument.read(key.argument(), false));
            }
        }
        if (primary == null) {
            reads.addStatement("int $L = 1", COUNT);
        } else {
            reads.addStatement("int $L = $L == null ? 0 : $L.size()", COUNT, primary, primary);
        }

        // Per key, the decodes first, then the cells they and the wire values fill. The encoder and
        // the client error are reached only where a key decodes a node id.
        var columnValues = ColumnValuesRef.of(outputPackage);
        boolean decodes = decodesNodeId(keys);
        var encoder = decodes ? ClassName.get(outputPackage + ".util", "NodeIdEncoder") : null;
        var clientException = decodes ? NodeIdDecodeFailure.clientException(outputPackage) : null;
        var decoded = CodeBlock.builder();
        var cells = new ArrayList<KeyCell>();
        for (int a = 0; a < keys.size(); a++) {
            var key = keys.get(a);
            String local = locals.get(a);
            var element = key.list() ? CodeBlock.of("$L.get(i)", local) : CodeBlock.of("$L", local);
            switch (key) {
                case LookupArg.Scalar scalar -> cells.add(new KeyCell(scalar.column(),
                    atColumn(scalar.conversion(), table, scalar.column(), element, local, columnValues, used)));
                case LookupArg.NodeId nodeId -> {
                    String record = localFor(local + "Record", used);
                    decoded.add(decode(nodeId.decode(), nodeId.container(), element, local + "Wire", record,
                        requireNodeId, encoder, clientException, used));
                    var columns = nodeId.targetColumns();
                    for (int j = 0; j < columns.size(); j++) {
                        cells.add(new KeyCell(columns.get(j), CodeBlock.of("$L == null ? null : $L.value$L()",
                            record, record, j + 1)));
                    }
                }
                case LookupArg.Fields fields -> {
                    for (var field : fields.fields()) {
                        var wire = CodeBlock.of("(($T<?, ?>) $L).get($S)", MAP, element, field.field());
                        String stem = local + Character.toUpperCase(field.field().charAt(0))
                            + field.field().substring(1);
                        switch (field) {
                            case FieldKey.Column column -> cells.add(new KeyCell(column.column(),
                                atColumn(column.conversion(), table, column.column(), wire, stem, columnValues, used)));
                            case FieldKey.NodeId nodeId -> {
                                String record = localFor(stem + "Record", used);
                                decoded.add(decode(nodeId.decode(), nodeId.container(), wire, stem + "Wire", record,
                                    false, encoder, clientException, used));
                                for (int j = 0; j < nodeId.targetColumns().size(); j++) {
                                    cells.add(new KeyCell(nodeId.targetColumns().get(j), CodeBlock.of(
                                        "$L == null ? null : $L.value$L()", record, record, j + 1)));
                                }
                            }
                        }
                    }
                }
            }
        }
        // One key row per position, typed up to the widest typed row and a RowN past it, its decodes
        // first, then the derived table collected from them, its index column first, each key column
        // labelled by the SQL name of the column it lands on.
        var input = new KeyedValues(fieldName + "Input", CodeBlock.of("$L", table),
            cells.stream().map(KeyCell::column).toList());
        var rows = CodeBlock.builder();
        rows.addStatement("$T<$T> keys = new $T<>($L)", LIST, input.keyRowType(), ARRAY_LIST, COUNT);
        rows.beginControlFlow("for (int i = 0; i < $L; i++)", COUNT);
        rows.add(decoded.build());
        rows.addStatement("keys.add($L)", input.keyRow(cells.stream().map(KeyCell::value).toList()));
        rows.endControlFlow();
        rows.add(input.declare(INPUT, CodeBlock.of("$L", COUNT), CodeBlock.of("i"), "keys"));
        return new Rendered(reads.build(), primary != null, rows.build(), input);
    }

    /**
     * Whether {@code keys} carry a node id, as an argument or as a field of the input object an argument
     * takes: the keyset then decodes it through the generated node-id encoder.
     */
    static boolean decodesNodeId(List<LookupArg> keys) {
        return keys.stream().anyMatch(key -> switch (key) {
            case LookupArg.NodeId ignored -> true;
            case LookupArg.Scalar ignored -> false;
            case LookupArg.Fields fields -> fields.fields().stream().anyMatch(field -> field instanceof FieldKey.NodeId);
        });
    }

    /**
     * One column of a lookup's key row: the column of the lookup's table it lands on, and the value
     * read for it per key, a client's wire value coerced at that column or a position of a decoded
     * node id's record.
     */
    private record KeyCell(ColumnRef column, CodeBlock value) {}

    /**
     * A client's wire value as a value of the lookup table's column it is a key of, as the store
     * states its conversion ({@link ColumnConversion#atColumn}), an enum constant's pattern variable
     * named after {@code stem} apart from the body's other locals.
     */
    private static CodeBlock atColumn(String conversion, String table, ColumnRef column, CodeBlock wire, String stem,
                                      ClassName columnValues, Set<String> used) {
        return ColumnConversion.atColumn(conversion, CatalogRefs.columnType(column),
            CodeBlock.of("$L.$L", table, column.javaName()), wire, () -> localFor(stem + "Name", used), columnValues);
    }

    /**
     * One node id decoded into {@code record}, the record of its node's key columns, by the node's
     * decoder on the generated encoder. A {@code required} id fails the field where it is absent or
     * does not decode; another fails it only where it is present and does not decode, its record
     * {@code null} where it is absent.
     *
     * <p>An id named for an interface or union, {@code container}, is judged by its
     * {@code memberOf<Container>} first, which fails the field for an id of no member; an id of the
     * member on the lookup's table decodes, and another member's leaves {@code record} {@code null},
     * keying no row, so its position answers {@code null}.
     */
    private static CodeBlock decode(NodeDecode decode, Optional<String> container, CodeBlock element, String wireStem,
            String record, boolean required, ClassName encoder, ClassName clientException, Set<String> used) {
        String wire = localFor(wireStem, used);
        String text = localFor(wire + "String", used);
        // The refusal declares these two off the wire local's name.
        used.add(wire + "Text");
        used.add(wire + "Peeked");
        var recordType = ParameterizedTypeName.get(ClassName.get("org.jooq", "Record" + decode.keyColumns().size()),
            decode.keyColumns().stream().map(CatalogRefs::columnType).toArray(TypeName[]::new));
        if (container.isPresent()) {
            var member = CodeBlock.builder()
                .addStatement("$T $L = $L", Object.class, wire, element)
                .addStatement("$T $L = $L instanceof $T $L && $S.equals($T.$L($L)) ? $T.$L($L) : null", recordType,
                    record, wire, String.class, text, decode.nodeType(), encoder,
                    NodeIdHelperNames.memberOf(container.get()), text, encoder, NodeIdHelperNames.decode(decode.nodeType()),
                    text);
            if (required) {
                member.beginControlFlow("if (!($L instanceof $T))", wire, String.class)
                    .add(NodeIdDecodeFailure.throwStatement(clientException, encoder, decode.typeId(), decode.nodeType(),
                        wire))
                    .endControlFlow();
            }
            return member.build();
        }
        return CodeBlock.builder()
            .addStatement("$T $L = $L", Object.class, wire, element)
            .addStatement("$T $L = $L instanceof $T $L ? $T.$L($L) : null", recordType, record, wire, String.class,
                text, encoder, NodeIdHelperNames.decode(decode.nodeType()), text)
            .beginControlFlow(required ? "if ($L == null)" : "if ($L != null && $L == null)",
                required ? new Object[] {record} : new Object[] {wire, record})
            .add(NodeIdDecodeFailure.throwStatement(clientException, encoder, decode.typeId(), decode.nodeType(),
                wire))
            .endControlFlow()
            .build();
    }

    /**
     * A local named after {@code name}, apart from every local the body already declares and from the
     * language's keywords.
     */
    static String localFor(String name, Set<String> used) {
        String local = name;
        if (!SourceVersion.isName(local) || used.contains(local)) {
            local = name + "Argument";
        }
        for (int k = 2; used.contains(local); k++) {
            local = name + "Argument" + k;
        }
        used.add(local);
        return local;
    }
}
