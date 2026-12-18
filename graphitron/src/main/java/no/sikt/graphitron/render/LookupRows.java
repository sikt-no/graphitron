package no.sikt.graphitron.render;

import no.sikt.graphitron.command.ReservedAliases;
import no.sikt.graphitron.emit.KeyedValues;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.HelperRef;
import no.sikt.graphitron.rewrite.model.LookupMapping.ColumnMapping;

import javax.lang.model.element.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Row-construction core for the {@code @lookupKey} VALUES + JOIN keyset: the generated
 * {@code <field>InputRows} helper (one typed key row per position off the lookup arguments) and
 * the {@link KeyedValues} the enclosing SELECT declares its derived table and join through. Driven entirely by the
 * {@link ColumnMapping} data; the two argument sources ({@code DataFetchingEnvironment} at
 * root / batched sites, {@code SelectedField} at inline sites) fork only the root-extraction
 * statements, selected by {@link ArgSource}.
 *
 * <p>Moved here from the legacy lookup emitter when the projection renderer became the
 * inline path's host; the legacy hosts delegate through it, so both migration sides keep one
 * derivation of the row construction (typed {@code DSL.val(value, col.getDataType())} per cell,
 * so jOOQ applies the target column's Converter internally and renders a plain JDBC bind).
 */
public final class LookupRows {

    private static final ClassName LIST_CLASS = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");
    private static final ClassName FUNCTION = ClassName.get("java.util.function", "Function");

    private LookupRows() {}

    /** Which runtime carrier the helper's root-argument extraction reads. */
    public enum ArgSource {
        /** {@code DataFetchingEnvironment env} parameter; roots read {@code env.getArgument(name)}. */
        ENV,
        /** {@code SelectedField sf} parameter; roots read {@code sf.getArguments().get(name)}. */
        SELECTED_FIELD
    }

    /**
     * Generates the {@code private static List<Row<N>> <methodName>(<carrier>, <TargetTable> table)}
     * helper: one typed key row {@code DSL.row(DSL.val(v, table.COL.getDataType()), …)} per input
     * index, a plain slot's wire value coerced first through {@code ColumnValues.fromWire}, so an
     * over-large key is no key rather than text jOOQ parses. Row count is the length of the first
     * list-typed argument, broadcasting scalar arguments across all rows ({@code n = 1} with no list
     * arg); returns an empty list when the list arg is null or empty, and callers short-circuit on
     * {@code rows.isEmpty()}, since {@code VALUES} takes no empty set of rows.
     *
     * <p>{@code outputPackage} locates the generated client-error type an id that does not decode
     * raises, through {@link NodeIdDecodeFailure}, and the generated {@code ColumnValues}.
     */
    public static MethodSpec buildInputRowsMethod(ColumnMapping cm, String methodName,
            TypeName targetTableClass, ArgSource argSource, String diagnosticName,
            String outputPackage) {
        ClassName clientException = NodeIdDecodeFailure.clientException(outputPackage);
        List<Slot> slots = requireSlots(cm, diagnosticName);
        Map<String, RootSource> roots = rootSources(slots);

        var keyed = keyed(slots, "input", CodeBlock.of("table"));
        var builder = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST_CLASS, keyed.keyRowType()));
        switch (argSource) {
            case ENV -> builder.addParameter(
                ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env");
            case SELECTED_FIELD -> builder.addParameter(
                ClassName.get("graphql.schema", "SelectedField"), "sf");
        }
        builder.addParameter(targetTableClass, "table");

        // Extract each root argument into a local. Lists are List<?> (nullable); scalars and
        // composite-key input types both come in as Object (the Map<String,Object> for a
        // composite root is downcast per column via slotValueExpr). env.getArgument is
        // <T>-inferred so its cast is implicit; the SelectedField map read takes an explicit
        // cast for list roots.
        for (var root : roots.values()) {
            switch (argSource) {
                case ENV -> {
                    if (root.list()) {
                        builder.addStatement("$T<?> $L = env.getArgument($S)",
                            LIST_CLASS, root.localName(), root.argName());
                    } else {
                        builder.addStatement("$T $L = env.getArgument($S)",
                            Object.class, root.localName(), root.argName());
                    }
                }
                case SELECTED_FIELD -> {
                    if (root.list()) {
                        builder.addStatement("$T<?> $L = ($T<?>) sf.getArguments().get($S)",
                            LIST_CLASS, root.localName(), LIST_CLASS, root.argName());
                    } else {
                        builder.addStatement("$T $L = sf.getArguments().get($S)",
                            Object.class, root.localName(), root.argName());
                    }
                }
            }
        }

        addRowBuildingCore(builder, keyed, slots, roots, clientException, outputPackage);
        return builder.build();
    }

    /**
     * The lookup's derived table, aliased {@code alias}, its cells bound at the columns of
     * {@code table}: what a caller declares the helper's rows as ({@link KeyedValues#declare}) and
     * joins the target by ({@link KeyedValues#on(String)}). The helper's return type is its
     * {@link KeyedValues#keyRowType} in a {@code List}.
     */
    public static KeyedValues keyedValues(ColumnMapping cm, String alias, CodeBlock table, String diagnosticName) {
        return keyed(requireSlots(cm, diagnosticName), alias, table);
    }

    private static KeyedValues keyed(List<Slot> slots, String alias, CodeBlock table) {
        return new KeyedValues(alias, table, slots.stream().map(Slot::targetColumn).toList());
    }

    /**
     * The VALUES derived table's SQL alias for a lookup coordinate's body, a render-side
     * formula like the table-local names ({@link TableLocal}); the rendered alias appears in
     * the executed SQL, so the launcher and any remaining legacy host must spell it identically.
     */
    public static String inputTableAlias(String fieldName) {
        return fieldName + "Input";
    }

    /**
     * The lookup derived table's index column ({@link KeyedValues#index}), the key's position,
     * relabelled {@link ReservedAliases#KEY_IDX} so it stands apart from a parent input's
     * {@link KeyedValues#INDEX}: selected beside the projection so the fetched rows can be placed
     * at their keys' positions afterwards.
     */
    public static CodeBlock keyPositionField(String inputLocal) {
        return CodeBlock.of("$L.as($S)", KeyedValues.index(inputLocal), ReservedAliases.KEY_IDX);
    }

    /**
     * The batched child lookup's tail: per parent a list of {@code keyCount} slots, each fetched
     * row placed at its parent ({@link ReservedAliases#IDX}) and its key
     * ({@link ReservedAliases#KEY_IDX}), so a key that matched no row leaves its slot {@code null}
     * and a repeated key fills each of its positions. A key matching several rows keeps the
     * first, as a root lookup does.
     */
    public static CodeBlock scatterByParentAndKey(String flatLocal, String parentCount, String keyCount) {
        TypeName listOfRecord = ParameterizedTypeName.get(LIST_CLASS, RECORD);
        TypeName listOfLists = ParameterizedTypeName.get(LIST_CLASS, listOfRecord);
        return CodeBlock.builder()
            .addStatement("$T lookupByParent = new $T<>($L)", listOfLists, ARRAY_LIST, parentCount)
            .beginControlFlow("for (int lookupParent = 0; lookupParent < $L; lookupParent++)", parentCount)
            .addStatement("lookupByParent.add(new $T<$T>($T.nCopies($L, ($T) null)))",
                ARRAY_LIST, RECORD, COLLECTIONS, keyCount, RECORD)
            .endControlFlow()
            .beginControlFlow("for ($T lookupRow : $L)", RECORD, flatLocal)
            .addStatement("$T lookupSlots = lookupByParent.get(lookupRow.get($S, $T.class))",
                listOfRecord, ReservedAliases.IDX, Integer.class)
            .addStatement("int lookupAt = lookupRow.get($S, $T.class)", ReservedAliases.KEY_IDX, Integer.class)
            .beginControlFlow("if (lookupSlots.get(lookupAt) == null)")
            .addStatement("lookupSlots.set(lookupAt, lookupRow)")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return lookupByParent")
            .build();
    }

    /**
     * The inline child lookup's converter, declared as {@code local}: one parent's matched rows
     * in, its list out, one slot per key of {@code keyCount}, each row at its key's position
     * ({@link ReservedAliases#KEY_IDX}), {@code null} where the key matched no row. A key
     * matching several rows keeps the first, as a root lookup does.
     */
    public static CodeBlock positionsConverter(String local, String keyCount) {
        TypeName listOfRecord = ParameterizedTypeName.get(LIST_CLASS, RECORD);
        TypeName resultOfRecord = ParameterizedTypeName.get(RESULT, RECORD);
        TypeName function = ParameterizedTypeName.get(FUNCTION, resultOfRecord, listOfRecord);
        return CodeBlock.builder()
            .add("$T $L = lookupFound -> {\n", function, local)
            .indent()
            .addStatement("$T lookupSlots = new $T<$T>($T.nCopies($L, ($T) null))",
                listOfRecord, ARRAY_LIST, RECORD, COLLECTIONS, keyCount, RECORD)
            .beginControlFlow("for ($T lookupRow : lookupFound)", RECORD)
            .addStatement("int lookupAt = lookupRow.get($S, $T.class)", ReservedAliases.KEY_IDX, Integer.class)
            .beginControlFlow("if (lookupSlots.get(lookupAt) == null)")
            .addStatement("lookupSlots.set(lookupAt, lookupRow)")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return lookupSlots")
            .unindent()
            .add("};\n")
            .build();
    }

    // ------------------------------------------------------------------------------------------
    // Internals (the flat slot view and the shared row-building tail)
    // ------------------------------------------------------------------------------------------

    /**
     * Flat per-slot view of a {@link ColumnMapping}'s args. One slot per
     * {@code ScalarLookupArg}; one slot per binding for {@code MapInput} / {@code DecodedRecord}.
     * {@code decodeBinding} is non-null only for NodeId-decoded slots; the decode runs once per
     * input row at the arg layer, so {@link #addRowBuildingCore} hoists the decode call to a
     * per-row local shared across all bindings of the same arg.
     */
    private record Slot(
            String argName,
            ColumnRef targetColumn,
            boolean list,
            String compositeFieldName,
            CallSiteExtraction extraction,
            DecodeBinding decodeBinding) {

        boolean isComposite() { return compositeFieldName != null; }
    }

    /**
     * Per-binding slot for a NodeId-decoded arg: the extraction it decodes through, and which
     * positional {@code Record<N>} value to read. Lookup keys only ever carry the throwing arm.
     */
    private record DecodeBinding(CallSiteExtraction.NodeIdDecodeKeys extraction, int index) {

        HelperRef.Decode decodeMethod() {
            return extraction.decodeMethod();
        }
    }

    private static List<Slot> requireSlots(ColumnMapping cm, String diagnosticName) {
        if (cm.args().isEmpty()) {
            // The resolver enforces non-empty lookup args before classification; reaching this
            // is a generator-side bug, not a schema error.
            throw new IllegalStateException(
                "lookup coordinate '" + diagnosticName + "' has no lookup args; classifier "
                + "invariant violated");
        }
        return flattenSlots(cm);
    }

    private static List<Slot> flattenSlots(ColumnMapping cm) {
        var slots = new java.util.ArrayList<Slot>();
        for (var arg : cm.args()) {
            switch (arg) {
                case ColumnMapping.LookupArg.ScalarLookupArg s -> {
                    // Hoist the per-row decode for arity-1 NodeId-as-lookup-key (Throw or Skip)
                    // onto the same DecodeBinding mechanism DecodedRecord uses; the slot's own
                    // extraction folds to Direct so slotValueExpr reads from the hoisted
                    // Record1<T>.value1() local.
                    if (s.extraction() instanceof CallSiteExtraction.NodeIdDecodeKeys nid) {
                        slots.add(new Slot(s.argName(), s.targetColumn(), s.list(), null,
                            new CallSiteExtraction.Direct(), new DecodeBinding(nid, 0)));
                    } else {
                        slots.add(new Slot(s.argName(), s.targetColumn(), s.list(), null, s.extraction(), null));
                    }
                }
                case ColumnMapping.LookupArg.MapInput m -> {
                    for (var b : m.bindings()) {
                        slots.add(new Slot(m.argName(), b.targetColumn(), m.list(), b.fieldName(), b.extraction(), null));
                    }
                }
                case ColumnMapping.LookupArg.DecodedRecord d -> {
                    for (var b : d.bindings()) {
                        slots.add(new Slot(d.argName(), b.targetColumn(), d.list(), null,
                            new CallSiteExtraction.Direct(), new DecodeBinding(d.extraction(), b.index())));
                    }
                }
            }
        }
        return slots;
    }

    /**
     * Describes the top-level argument backing one or more {@link Slot}s. All slots sharing a
     * root arg share a single extracted local, which is what makes composite-key input types
     * work; {@code list} is the outer argument's cardinality, inherited by every rooted slot.
     */
    private record RootSource(String argName, boolean list, String localName) {
        static RootSource of(String argName, boolean list) {
            String camel = toCamelCase(argName);
            return new RootSource(argName, list, list ? camel + "Keys" : camel);
        }
    }

    private static Map<String, RootSource> rootSources(List<Slot> slots) {
        var roots = new LinkedHashMap<String, RootSource>();
        for (var slot : slots) {
            roots.computeIfAbsent(slot.argName(), k -> RootSource.of(k, slot.list()));
        }
        return roots;
    }

    /**
     * Shared row-building tail: row-count computation, the key-row list, per-row decode locals
     * for NodeId-decoded args (a malformed id fails the request), typed-value loop, return.
     */
    private static void addRowBuildingCore(MethodSpec.Builder builder, KeyedValues keyed,
            List<Slot> slots, Map<String, RootSource> roots, ClassName clientException, String outputPackage) {
        var primaryList = roots.values().stream().filter(RootSource::list).findFirst().orElse(null);
        if (primaryList == null) {
            builder.addStatement("int n = 1");
        } else {
            String local = primaryList.localName();
            builder.addStatement("int n = $L == null ? 0 : $L.size()", local, local);
        }

        builder.addStatement("$T<$T> rows = new $T<>(n)", LIST_CLASS, keyed.keyRowType(), ARRAY_LIST);

        Map<String, DecodeBinding> decodeArgs = new LinkedHashMap<>();
        for (var slot : slots) {
            if (slot.decodeBinding() != null) {
                decodeArgs.putIfAbsent(slot.argName(), slot.decodeBinding());
            }
        }
        builder.beginControlFlow("for (int i = 0; i < n; i++)");

        for (var entry : decodeArgs.entrySet()) {
            String argName = entry.getKey();
            DecodeBinding db = entry.getValue();
            RootSource root = roots.get(argName);
            CodeBlock rawElem = root.list()
                ? CodeBlock.of("$L.get(i)", root.localName())
                : CodeBlock.of("$L", root.localName());
            String recLocal = decodeRecordLocal(root.localName());
            String wireLocal = root.localName() + "Wire";
            var decode = db.decodeMethod();
            ClassName encoderClass = decode.encoderClass();
            String methodName = decode.methodName();
            TypeName recordType = decode.returnType();
            builder.addStatement("$T $L = $L", Object.class, wireLocal, rawElem);
            builder.addStatement("$T $L = ($L instanceof $T _s) ? $T.$L(_s) : null",
                recordType, recLocal, wireLocal, String.class, encoderClass, methodName);
            builder.beginControlFlow("if ($L == null)", recLocal);
            // The only failure mode a lookup key can take: a malformed or wrong-type id is a client
            // mistake and fails the field. The carrier's pruning sibling belongs to a polymorphic
            // root's per-participant branches, where a miss means another branch owns the id; a
            // lookup has one target table and no sibling to hand it to.
            builder.addCode(NodeIdDecodeFailure.throwStatement(clientException, encoderClass,
                decode.typeId(), decode.targetTypeName(), wireLocal));
            builder.endControlFlow();
        }

        builder.addStatement("rows.add($L)", keyed.keyRow(slots.stream()
            .map(slot -> slotValueExpr(slot, roots.get(slot.argName()), outputPackage)).toList()));
        builder.endControlFlow();
        builder.addStatement("return rows");
    }

    private static String decodeRecordLocal(String rootLocalName) {
        return rootLocalName + "Rec";
    }

    /**
     * The value expression that reads one lookup column's raw value inside the row-building
     * loop: NodeId-decoded slots read the per-row decode local, composite slots drill into the
     * root's {@code Map} by field name, plain slots read the local directly (element {@code i}
     * of a list root). A composite or plain slot's value is a client's wire value, so it is coerced
     * at its column through {@code ColumnValues.fromWire}, which bounds its size before jOOQ parses it.
     */
    private static CodeBlock slotValueExpr(Slot slot, RootSource root, String outputPackage) {
        if (slot.decodeBinding() != null) {
            String recLocal = decodeRecordLocal(root.localName());
            return CodeBlock.of("$L.value$L()", recLocal, slot.decodeBinding().index() + 1);
        }
        CodeBlock wire;
        if (slot.isComposite()) {
            CodeBlock elem = root.list()
                ? CodeBlock.of("$L.get(i)", root.localName())
                : CodeBlock.of("$L", root.localName());
            wire = CodeBlock.of("(($T<?, ?>) $L).get($S)", Map.class, elem, slot.compositeFieldName());
        } else {
            wire = root.list()
                ? CodeBlock.of("$L.get(i)", root.localName())
                : CodeBlock.of("$L", root.localName());
        }
        return ColumnValuesRef.fromWire(outputPackage,
            CodeBlock.of("table.$L.getDataType()", slot.targetColumn().javaName()), wire);
    }

    private static String toCamelCase(String snakeName) {
        var parts = snakeName.split("_");
        var sb = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            sb.append(Character.toUpperCase(parts[i].charAt(0)));
            sb.append(parts[i], 1, parts[i].length());
        }
        return sb.toString();
    }
}
