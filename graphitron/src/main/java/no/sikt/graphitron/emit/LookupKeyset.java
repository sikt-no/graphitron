package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.emit.RootQuery.NodeDecode;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnValuesRef;
import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.SourceVersion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;

/**
 * A lookup's keys: their read out of the store and their rendering, the one every read of a lookup
 * shares, at a root, inline in a projection unit and in a child load. {@link #read} states each
 * lookup's keys, by its field occurrence, as {@code graphitron_occurrence_lookup_key} and
 * {@code graphitron_occurrence_lookup_key_landing} state them. {@link #render} renders them as rows of
 * a {@code VALUES} table: each key argument read once into a local named after it, {@code n} keys,
 * the length of the first list argument or one where none is a list, then per key one typed row
 * ({@link KeyedValues}), its index followed by its key columns, each bound at its column's own
 * {@code DataType}, a column key's wire value read at its column as the store states its conversion.
 * A node id is decoded once per key: one read off an input object's field leaves its columns
 * {@code null} where it is absent and fails the field where it does not decode, and a top-level one
 * does the same, or, where the caller requires it, fails the field where it is absent too. A column
 * left {@code null} keys no row. The table joins the rows on every key column. {@link #scatter}
 * places the rows the keys match one per key, at the index each carries.
 *
 * <p>The caller places what answers no keys between the reads and the rows, since {@code VALUES}
 * takes no empty set of rows.
 */
public final class LookupKeyset {

    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");

    private LookupKeyset() {}

    /**
     * One argument a lookup's keys are handed in: its name and whether it takes a list, and what it
     * carries. Its conversion is how a caller's value becomes the column's, as
     * {@code graphitron_occurrence_column_conversion} states it: {@code DIRECT}, {@code CONVERTED} or
     * {@code ENUM_CONSTANT}.
     */
    public sealed interface LookupArg {
        String argument();

        boolean list();

        /** An argument whose value is one key, matching one column. */
        record Scalar(String argument, boolean list, ColumnRef column, String conversion) implements LookupArg {}

        /** An argument taking an input object, each of whose key fields matches one column. */
        record Fields(String argument, boolean list, List<FieldKey> fields) implements LookupArg {
            public Fields {
                fields = List.copyOf(fields);
            }
        }

        /**
         * An argument whose value is a node id, decoded to its node's key columns, and per key position
         * the column of the lookup's table the decoded value lands on. Where the id is named for an
         * interface or union, {@code container} names it: its judgement says which member an id is, and
         * {@code decode} is the member's on the lookup's table, an id of another member keying no row.
         */
        record NodeId(String argument, boolean list, NodeDecode decode, List<ColumnRef> targetColumns,
                      Optional<String> container) implements LookupArg {
            public NodeId {
                targetColumns = List.copyOf(targetColumns);
                Objects.requireNonNull(container, "container");
            }
        }
    }

    /** One key field of an input object a lookup's argument takes, by its name. */
    public sealed interface FieldKey {
        String field();

        /** A field matching one column of the lookup's table: its column and its conversion. */
        record Column(String field, ColumnRef column, String conversion) implements FieldKey {}

        /**
         * A field whose value is a node id: how it decodes to its node's key columns, and per key
         * position the column of the lookup's table the decoded value lands on, the node's own key
         * column where the node is on that table and the column its foreign key carries it back to
         * where it is not. {@code container} names the interface or union the id is named for, as at
         * an argument.
         */
        record NodeId(String field, NodeDecode decode, List<ColumnRef> targetColumns, Optional<String> container)
                implements FieldKey {
            public NodeId {
                targetColumns = List.copyOf(targetColumns);
                Objects.requireNonNull(container, "container");
            }
        }
    }

    /**
     * Each lookup's keys, by its field occurrence, at a root or below one, an argument at a time in
     * declaration order: a scalar {@code @lookupKey} argument binding a column of the table the field
     * reads, an input object whose key fields each bind one or are a node id decoded to its node's key
     * columns, or a node id decoded to its node's key columns. Each key lands where
     * {@code graphitron_occurrence_lookup_key_landing} states it, so this read never decides whether a
     * node id's position lands on its node's own column or on one carried back. Every key is stated
     * whole: the store refuses a lookup with a key it cannot state, so one it states in part is a
     * generator bug.
     */
    public static Map<String, List<LookupArg>> read(StoreHandle store) {
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var ko = GRAPHITRON_OCCURRENCE.as("ko");
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var a = GRAPHITRON_ARGUMENT;
        var cv = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        var landings = landings(store);
        var keys = new LinkedHashMap<String, List<LookupArg>>();
        store.dsl()
            .select(lk.COORDINATE, lk.KEY_KIND, lk.FIELD_ORDINAL, a.ARGUMENT_NAME, a.IS_LIST, ko.NAME,
                lk.KEY_COORDINATE, cv.CONVERSION)
            .from(lk)
            .join(ko).on(ko.GRAPH_NAME.eq(lk.GRAPH_NAME), ko.COORDINATE.eq(lk.KEY_COORDINATE))
            .join(ao).on(ao.GRAPH_NAME.eq(ko.GRAPH_NAME), ao.COORDINATE.eq(ko.ARGUMENT_COORDINATE))
            .join(a).on(a.GRAPH_NAME.eq(ao.GRAPH_NAME), a.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .leftJoin(cv).on(cv.GRAPH_NAME.eq(lk.GRAPH_NAME), cv.COORDINATE.eq(lk.KEY_COORDINATE),
                cv.BOUND.eq(lk.KEY_BOUND), lk.KEY_KIND.eq("COLUMN"))
            .where(lk.GRAPH_NAME.eq(store.graphName()))
            .orderBy(lk.COORDINATE, lk.ARGUMENT_ORDINAL, lk.FIELD_ORDINAL)
            .forEach(row -> {
                String coordinate = row.value1();
                boolean field = row.value3() != -1;
                boolean nodeId = "NODE_ID".equals(row.value2());
                var landing = landings.get(List.of(coordinate, row.value7()));
                if (landing == null) {
                    throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                        + row.value7() + " a key of " + coordinate + " and no column of the lookup's table it lands"
                        + " on, which the lookup key landing rule states for every key it can");
                }
                var args = keys.computeIfAbsent(coordinate, k -> new ArrayList<>());
                String argument = row.value4();
                boolean list = Boolean.TRUE.equals(row.value5());
                FieldKey key;
                if (nodeId) {
                    if (landing.decode() == null) {
                        throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                            + row.value7() + " a node id key of " + coordinate + " and no decode of it, which a node"
                            + " with a type id on a table with a generated class has");
                    }
                    if (!field) {
                        args.add(new LookupArg.NodeId(argument, list, landing.decode(), landing.columns(),
                            landing.container()));
                        return;
                    }
                    key = new FieldKey.NodeId(row.value6(), landing.decode(), landing.columns(), landing.container());
                } else {
                    if (row.value8() == null) {
                        throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                            + row.value7() + " a column key of " + coordinate + " and no conversion of its"
                            + " value onto the column");
                    }
                    var column = landing.columns().getFirst();
                    if (!field) {
                        args.add(new LookupArg.Scalar(argument, list, column, row.value8()));
                        return;
                    }
                    key = new FieldKey.Column(row.value6(), column, row.value8());
                }
                if (!args.isEmpty() && args.getLast() instanceof LookupArg.Fields fields
                        && fields.argument().equals(argument)) {
                    var more = new ArrayList<>(fields.fields());
                    more.add(key);
                    args.set(args.size() - 1, new LookupArg.Fields(argument, list, more));
                } else {
                    args.add(new LookupArg.Fields(argument, list, List.of(key)));
                }
            });
        var out = new LinkedHashMap<String, List<LookupArg>>();
        keys.forEach((coordinate, list) -> out.put(coordinate, List.copyOf(list)));
        return out;
    }

    /**
     * Where a lookup's key lands: per key position the column of the lookup's table, and for a
     * node id how it decodes, null where its node has no type id or its table no generated class, and
     * the interface or union the id is named for, if any.
     */
    private record Landing(List<ColumnRef> columns, NodeDecode decode, Optional<String> container) {}

    /**
     * Where each lookup's keys land, by the lookup and the key's occurrence, as
     * {@code graphitron_occurrence_lookup_key_landing} states it: per position the column of the
     * lookup's table, and for a node id the node it decodes as, its type id, its table and its key
     * columns in order, each the node id's own key column at that position. An id named for an
     * interface or union lands as the member the landing names, which the read decodes; the container
     * is the claim the key's element names.
     */
    private static Map<List<String>, Landing> landings(StoreHandle store) {
        var la = GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
        var ni = GRAPHITRON_OCCURRENCE_NODE_ID;
        var gn = GRAPHITRON_NODE;
        var c = SQL_COLUMN;
        var nc = SQL_COLUMN.as("nc");
        var ko = GRAPHITRON_OCCURRENCE.as("ko");
        var kc = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        var cl = GRAPHITRON_BINDING_CLAIM;
        record Read(ColumnRef landing, String nodeType, String typeId, String source, String schema, String table,
                    ColumnRef keyColumn, String container) {}
        var byKey = new LinkedHashMap<List<String>, List<Read>>();
        store.dsl()
            .select(la.COORDINATE, la.KEY_COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                ni.NODE_TYPE_NAME, gn.TYPE_ID, ni.TABLE_SOURCE_NAME, ni.TABLE_SCHEMA, ni.TABLE_NAME, nc.COLUMN_NAME,
                nc.JOOQ_NAME, nc.BINDING_TYPE, nc.DATABASE_TYPE, cl.NAMED)
            .from(la)
            .join(c).on(c.SOURCE_NAME.eq(la.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(la.TABLE_SCHEMA),
                c.TABLE_NAME.eq(la.TABLE_NAME), c.COLUMN_NAME.eq(la.COLUMN_NAME))
            .leftJoin(ni).on(ni.GRAPH_NAME.eq(la.GRAPH_NAME), ni.COORDINATE.eq(la.KEY_COORDINATE),
                ni.NODE_TYPE_NAME.eq(la.NODE_TYPE_NAME), ni.BOUND.eq(la.KEY_BOUND), ni.POSITION.eq(la.POSITION))
            .leftJoin(nc).on(nc.SOURCE_NAME.eq(ni.TABLE_SOURCE_NAME), nc.TABLE_SCHEMA.eq(ni.TABLE_SCHEMA),
                nc.TABLE_NAME.eq(ni.TABLE_NAME), nc.COLUMN_NAME.eq(ni.COLUMN_NAME))
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(ni.GRAPH_NAME), gn.TYPE_NAME.eq(ni.NODE_TYPE_NAME))
            .join(ko).on(ko.GRAPH_NAME.eq(la.GRAPH_NAME), ko.COORDINATE.eq(la.KEY_COORDINATE))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(ko.GRAPH_NAME), kc.COORDINATE.eq(ko.ELEMENT_COORDINATE))
            .leftJoin(cl).on(cl.GRAPH_NAME.eq(kc.GRAPH_NAME), cl.COORDINATE.eq(kc.COORDINATE), cl.KIND.eq(kc.KIND),
                cl.CLAIMER.eq(kc.CLAIMER))
            .where(la.GRAPH_NAME.eq(store.graphName()))
            .orderBy(la.COORDINATE, la.KEY_COORDINATE, la.POSITION)
            .forEach(r -> byKey.computeIfAbsent(List.of(r.value1(), r.value2()), k -> new ArrayList<>())
                .add(new Read(new ColumnRef(r.value3(), r.value4(), r.value5(), r.value6()), r.value7(), r.value8(),
                    r.value9(), r.value10(), r.value11(),
                    r.value12() == null ? null : new ColumnRef(r.value12(), r.value13(), r.value14(), r.value15()),
                    r.value16())));
        var out = new LinkedHashMap<List<String>, Landing>();
        byKey.forEach((key, reads) -> {
            var columns = reads.stream().map(Read::landing).toList();
            var first = reads.getFirst();
            NodeDecode decode = null;
            if (first.nodeType() != null && first.typeId() != null) {
                var table = RootQuery.tableRef(store, first.source(), first.schema(), first.table());
                if (table != null) {
                    decode = new NodeDecode(first.nodeType(), first.typeId(), table,
                        reads.stream().map(Read::keyColumn).toList());
                }
            }
            out.put(key, new Landing(columns, decode, Optional.ofNullable(first.container())));
        });
        return out;
    }

    /** How the caller reads one key argument's value: by its name, and whether it takes a list. */
    interface ArgumentRead {
        CodeBlock read(String argument, boolean list);
    }

    /**
     * The names the caller's body gives the keyset: the local the derived table is declared as, the
     * local its key rows are collected in, and the label its index column is selected under, which a
     * caller selecting a second index beside it keeps apart from that one's.
     */
    record Locals(String input, String rows, String index) {
        Locals {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(rows, "rows");
            Objects.requireNonNull(index, "index");
        }
    }

    /**
     * The keyset as rendered: the statements reading each argument and declaring {@code n}, whether any
     * argument is a list so {@code n} can be zero, the statements building the key rows and declaring
     * the derived table from them, the derived table, and the names it is declared under.
     */
    record Rendered(CodeBlock reads, boolean counted, CodeBlock rows, KeyedValues input, Locals names) {

        /** The predicate joining the lookup's table to the derived table on every key column. */
        CodeBlock on() {
            return input.on(names.input());
        }

        /** The derived table's index column, selected under the caller's label, which {@link #scatter} reads. */
        CodeBlock indexField() {
            return KeyedValues.index(names.input(), names.index());
        }
    }

    /** The local the number of keys is declared as. */
    static final String COUNT = "n";

    /**
     * The keys of the lookup {@code fieldName}, read by {@code argument}, as rows keyed at the columns of
     * the table local {@code table}, declared under the caller's {@code names}. {@code used} holds every
     * local the caller's body declares, which the keyset's locals keep apart from, and gains the ones it
     * declares; it declares {@code n} and {@code i} itself, which the caller keeps free.
     * {@code requireNodeId} fails the field where a top-level node id is absent, rather than keying no row.
     */
    static Rendered render(String fieldName, List<LookupArg> keys, String table, ArgumentRead argument,
                           boolean requireNodeId, Locals names, Set<String> used, String outputPackage) {
        used.add(names.input());
        used.add(names.rows());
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
        rows.addStatement("$T<$T> $L = new $T<>($L)", LIST, input.keyRowType(), names.rows(), ARRAY_LIST, COUNT);
        rows.beginControlFlow("for (int i = 0; i < $L; i++)", COUNT);
        rows.add(decoded.build());
        rows.addStatement("$L.add($L)", names.rows(), input.keyRow(cells.stream().map(KeyCell::value).toList()));
        rows.endControlFlow();
        rows.add(input.declare(names.input(), CodeBlock.of("$L", COUNT), CodeBlock.of("i"), names.rows(),
            names.index()));
        return new Rendered(reads.build(), primary != null, rows.build(), input, names);
    }

    /**
     * The rows a lookup's keys matched, {@code rows}, placed one per key into the list {@code slots}
     * declares: {@code n} slots, each row at the index it carries under the keyset's index label, a
     * key no row matched leaving its slot {@code null} and a key given twice answered at each of its
     * positions. A path that fans out reaches one target row by several routes, so a slot can be met
     * by that row more than once, and is answered by it once. The store accepts a lookup only where its
     * keys identify one row ({@code LOOKUP_KEY_NOT_IDENTIFYING} refuses the rest), so a row at one slot
     * that differs from the one already there is a generator bug and fails the field. Its locals keep
     * apart from {@code used}.
     */
    static CodeBlock scatter(String coordinate, CodeBlock rows, String slots, Locals names, Set<String> used) {
        String row = localFor("row", used);
        String at = localFor("at", used);
        var listOfRecord = ParameterizedTypeName.get(LIST, RECORD);
        return CodeBlock.builder()
            .addStatement("$T $L = new $T<$T>($T.nCopies($L, ($T) null))", listOfRecord, slots, ARRAY_LIST, RECORD,
                COLLECTIONS, COUNT, RECORD)
            .beginControlFlow("for ($T $L : $L)", RECORD, row, rows)
            .addStatement("int $L = $L.get($S, $T.class)", at, row, names.index(), Integer.class)
            .beginControlFlow("if ($L.get($L) != null)", slots, at)
            .beginControlFlow("if (!$L.get($L).equals($L))", slots, at, row)
            .addStatement("throw new $T($S + $L + $S)", IllegalStateException.class,
                "Graphitron generator bug (lookup): two rows answer key ", at, " of " + coordinate
                    + ", whose keys the build accepts only where they identify one row")
            .endControlFlow()
            .addStatement("continue")
            .endControlFlow()
            .addStatement("$L.set($L, $L)", slots, at, row)
            .endControlFlow()
            .build();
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
