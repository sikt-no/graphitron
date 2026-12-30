package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.element.Modifier;
import java.util.Optional;

/**
 * Emits a node id's decode from one of {@link NodeIdDecodeQuery}'s decodes: the id loaded into a jOOQ
 * record's columns through the generated encoder's {@code decodeInto}, and an id it refuses refused
 * for the input it came from.
 *
 * <pre>{@code
 * if (NodeIdEncoder.decodeInto(out, "Film", id1, Tables.INVENTORY.FILM_ID) == null) {
 *     String peeked = NodeIdEncoder.peekTypeId(id1);
 *     throw new GraphitronClientException(...);
 * }
 * }</pre>
 *
 * <p>It decodes into a record its caller hands it, a fresh one, a local several fields share, or the
 * record under construction, the caller having written the record's plain columns first so the
 * decode's agreement check sees them; and it makes the helper that decodes an argument, or a list of
 * them gathered in the container the store states, straight into a parameter.
 */
public final class NodeIdDecodeEmitter {

    private NodeIdDecodeEmitter() {}

    private static final ClassName STRING = ClassName.get("java.lang", "String");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName COLLECTION = ClassName.get("java.util", "Collection");

    /**
     * The generated runtime a node id is decoded through: the encoder whose {@code decodeInto} loads
     * a record, and the run's output package, which reaches the client error an id it answers null
     * for is refused with.
     */
    public record Runtime(ClassName nodeIdEncoder, String outputPackage) {}

    /**
     * The refusal of the {@code String} local {@code id}, the one {@link NodeIdDecodeFailure} words
     * for every decode, so a client reads the same message whichever host decoded the id.
     */
    private static CodeBlock refuse(NodeIdDecodeQuery.Decode d, String id, Runtime runtime) {
        return NodeIdDecodeFailure.throwStatement(runtime.outputPackage(), runtime.nodeIdEncoder(),
            d.typeId(), d.nodeTypeName(), id, id);
    }

    /** The record's columns the key loads into, as the generated tables class names them. */
    private static CodeBlock columns(NodeIdDecodeQuery.Decode d) {
        return CodeBlock.join(d.columnJavaNames().stream()
            .map(c -> CodeBlock.of("$T.$L.$L", SessionIdentityRows.classOf(d.tablesClass()), d.tableField(), c))
            .toList(), ", ");
    }

    /**
     * Decodes the {@code String} local {@code id} into {@code target}, a record of the decode's table
     * the caller has made, refusing an id {@code decodeInto} answers null for. A column another
     * writer already set to another value fails the request naming the input field {@code label}, a
     * client error whose message reaches the client.
     */
    public static void into(MethodSpec.Builder method, CodeBlock target, NodeIdDecodeQuery.Decode d, String id,
                            String label, Runtime runtime) {
        method.beginControlFlow("try")
            .beginControlFlow("if ($T.decodeInto($L, $S, $L, $L) == null)",
                runtime.nodeIdEncoder(), target, d.typeId(), id, columns(d))
            .addCode(refuse(d, id, runtime))
            .endControlFlow()
            .nextControlFlow("catch ($T e)", runtime.nodeIdEncoder().nestedClass(NodeIdHelperNames.COLUMN_CONFLICT))
            .addStatement("throw new $T($S)", NodeIdDecodeFailure.clientException(runtime.outputPackage()),
                "Conflicting values supplied for " + label)
            .endControlFlow();
    }

    /**
     * Decodes the {@code String} local {@code id} into {@code target} as {@link #into} does, except
     * that the decode checks nothing itself: the id is decoded into a record of its own, refused where
     * {@code decodeInto} answers null for it, and each of its columns copied into {@code target}. A
     * column named in {@code agree}, by its generated name, that another writer already set on
     * {@code target} is checked instead, both values as the column holds them, each written through the
     * column's own conversion, and a disagreement fails
     * the request naming the input field {@code label}, a client error whose message reaches the client. Which columns are checked is its caller's to
     * say, from the store.
     */
    public static void agreeing(MethodSpec.Builder method, CodeBlock target, NodeIdDecodeQuery.Decode d, String id,
                                java.util.Set<String> agree, String label, Runtime runtime) {
        var record = SessionIdentityRows.classOf(d.recordClass());
        var decoded = "decoded" + Character.toUpperCase(id.charAt(0)) + id.substring(1);
        method.addStatement("$T $L = $T.decodeInto(new $T(), $S, $L, $L)",
                record, decoded, runtime.nodeIdEncoder(), record, d.typeId(), id, columns(d))
            .beginControlFlow("if ($L == null)", decoded)
            .addCode(refuse(d, id, runtime))
            .endControlFlow();
        var table = SessionIdentityRows.classOf(d.tablesClass());
        for (var column : d.columnJavaNames()) {
            var field = CodeBlock.of("$T.$L.$L", table, d.tableField(), column);
            if (agree.contains(column)) {
                method.beginControlFlow("if ($L.touched($L))", target, field)
                    .beginControlFlow("if (!$T.equals($L.get($L), $L.get($L)))",
                        java.util.Objects.class, target, field, decoded, field)
                    .addStatement("throw new $T($S)", NodeIdDecodeFailure.clientException(runtime.outputPackage()),
                        "Conflicting values supplied for " + label)
                    .endControlFlow()
                    .nextControlFlow("else")
                    .addStatement("$L.set($L, $L.get($L))", target, field, decoded, field)
                    .endControlFlow();
            } else {
                method.addStatement("$L.set($L, $L.get($L))", target, field, decoded, field);
            }
        }
    }

    /**
     * Statements decoding the {@code Object} local {@code wire} into a record of the decode's table,
     * declared as {@code decoded}: {@code null} where the wire value is absent, and otherwise the id
     * loaded through {@code decodeInto}, an id it answers null for refused. Where the id is named for an
     * interface or union, {@code container}, its {@code memberOf<Container>} judgement goes first,
     * refusing an id of no member, and an id of a member other than the decode's node leaves
     * {@code decoded} {@code null}. What a lookup key reads its key columns off, each by
     * {@link #keyValue}.
     */
    public static CodeBlock decodeOrNull(NodeIdDecodeQuery.Decode d, java.util.Optional<String> container,
                                         String wire, String decoded, Runtime runtime) {
        var record = SessionIdentityRows.classOf(d.recordClass());
        String id = decoded + "Id";
        var code = CodeBlock.builder()
            .addStatement("$T $L = null", record, decoded)
            .beginControlFlow("if ($L instanceof $T $L)", wire, STRING, id);
        if (container.isPresent()) {
            code.beginControlFlow("if ($S.equals($T.$L($L)))", d.nodeTypeName(), runtime.nodeIdEncoder(),
                NodeIdHelperNames.memberOf(container.get()), id);
        }
        code.addStatement("$L = $T.decodeInto(new $T(), $S, $L, $L)", decoded, runtime.nodeIdEncoder(), record,
                d.typeId(), id, columns(d))
            .beginControlFlow("if ($L == null)", decoded)
            .add(refuse(d, id, runtime))
            .endControlFlow();
        if (container.isPresent()) {
            code.endControlFlow();
        }
        return code.endControlFlow().build();
    }

    /**
     * The key value at {@code position} of the record {@link #decodeOrNull} declared as
     * {@code decoded}, {@code null} where it is.
     */
    public static CodeBlock keyValue(NodeIdDecodeQuery.Decode d, String decoded, int position) {
        return CodeBlock.of("$L == null ? null : $L.get($T.$L.$L)", decoded, decoded,
            SessionIdentityRows.classOf(d.tablesClass()), d.tableField(), d.columnJavaNames().get(position));
    }

    /**
     * Decodes the {@code String} local {@code id} into a new record of the decode's table, declared
     * as {@code decoded}, refusing an id {@code decodeInto} answers null for.
     */
    private static void fresh(MethodSpec.Builder method, NodeIdDecodeQuery.Decode d, String id, Runtime runtime) {
        var record = SessionIdentityRows.classOf(d.recordClass());
        method.addStatement("$T decoded = $T.decodeInto(new $T(), $S, $L, $L)",
                record, runtime.nodeIdEncoder(), record, d.typeId(), id, columns(d))
            .beginControlFlow("if (decoded == null)")
            .addCode(refuse(d, id, runtime))
            .endControlFlow();
    }

    /**
     * Decodes the {@code String} local {@code id} into a new record of whichever member's node type it
     * names, declared as {@code decoded} of {@code type}, a supertype of every member's record. Which
     * member is the container's {@code memberOf<Container>} judgement's to say, which refuses an id of
     * none of them; every member it answers has a decode here, the store deferring a slot where one
     * has none.
     */
    private static void dispatched(MethodSpec.Builder method, TypeName type, java.util.List<NodeIdDecodeQuery.Decode> ds,
                                   String container, String id, Runtime runtime) {
        method.addStatement("$T member = $T.$L($L)", STRING, runtime.nodeIdEncoder(),
                NodeIdHelperNames.memberOf(container), id)
            .addStatement("$T decoded = null", type);
        for (int i = 0; i < ds.size(); i++) {
            var d = ds.get(i);
            var record = SessionIdentityRows.classOf(d.recordClass());
            method.beginControlFlow(i == 0 ? "if ($S.equals(member))" : "else if ($S.equals(member))", d.nodeTypeName())
                .addStatement("decoded = $T.decodeInto(new $T(), $S, $L, $L)",
                    runtime.nodeIdEncoder(), record, d.typeId(), id, columns(d))
                .endControlFlow();
        }
        method.beginControlFlow("if (decoded == null)")
            .addStatement("throw new $T($S + member + $S)", IllegalStateException.class,
                "Graphitron generator bug: a " + container + " id judged a ", " has no decode at this slot")
            .endControlFlow();
    }

    /**
     * The helper decoding a node id argument or member, or a list of them, into a parameter of
     * {@code type} as {@code decoded} states: each id into a new record of the decode's table, its key
     * taken off the record as a {@code RecordN} ({@code RECORD_N}), {@code RowN} ({@code ROW_N}) or the
     * value of the projected key column ({@code KEY_VALUE}) where the parameter wants that, and the
     * record itself otherwise; an id of several node types into whichever member's record it names
     * ({@code SUPERTYPE}). A list of ids is gathered in the {@code container} the store states for the
     * binding, in the list's order. An absent id is null.
     */
    public static MethodSpec parameterHelper(String name, TypeName type, BuildQuery.Result.Decoded decoded,
                                             ArgumentConversion.Container container, Runtime runtime) {
        if (decoded.constructed().isPresent()) {
            var constructed = decoded.constructed().get();
            return constructedHelper(name, type, constructed.nodeTypeName(), decoded.shape(),
                constructed.keyPosition(), container, runtime);
        }
        var d = decoded.decodes().getFirst();
        var columns = columns(d);
        var taken = switch (decoded.shape()) {
            case "RECORD_N" -> CodeBlock.of("decoded.into($L)", columns);
            case "ROW_N" -> CodeBlock.of("decoded.into($L).valuesRow()", columns);
            case "KEY_VALUE" -> CodeBlock.of("decoded.get($T.$L.$L)", SessionIdentityRows.classOf(d.tablesClass()),
                d.tableField(), decoded.column().orElseThrow());
            default -> CodeBlock.of("decoded");
        };
        boolean supertype = decoded.shape().equals("SUPERTYPE");
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(type)
            .addParameter(Object.class, "wire");
        if (container == ArgumentConversion.Container.SINGLE) {
            method.beginControlFlow("if (!(wire instanceof $T id))", STRING)
                .addStatement("return null")
                .endControlFlow();
            if (supertype) {
                dispatched(method, type, decoded.decodes(), decoded.container().orElseThrow(), "id", runtime);
            } else {
                fresh(method, d, "id", runtime);
            }
            return method.addStatement("return $L", taken).build();
        }
        var element = element(container, type, name);
        gather(method, type, element, container);
        method.beginControlFlow("if (!(element instanceof $T id))", STRING)
            .addStatement("out.add(null)")
            .addStatement("continue")
            .endControlFlow();
        if (supertype) {
            dispatched(method, element, decoded.decodes(), decoded.container().orElseThrow(), "id", runtime);
        } else {
            fresh(method, d, "id", runtime);
        }
        method.addStatement("out.add($L)", taken).endControlFlow();
        return answer(method, element, container).build();
    }

    /**
     * A helper that takes a node id a client sent into a parameter, for a node a {@code @construct}
     * builds: the id decoded strictly into the tuple of its key slots' values, a client error where it
     * does not decode; then that tuple ({@code RECORD_N}), its row ({@code ROW_N}), or the value of the
     * one key slot a pair projects ({@code KEY_VALUE}, the slot at {@code keyPosition}). A list of ids
     * takes each the same way, gathered in the {@code container} the store states. An absent id is null.
     */
    public static MethodSpec constructedHelper(String name, TypeName type, String nodeTypeName, String shape,
                                               Optional<Integer> keyPosition, ArgumentConversion.Container container,
                                               Runtime runtime) {
        var decode = CodeBlock.of("$T.$L(id)", runtime.nodeIdEncoder(), NodeIdHelperNames.decodeOrThrow(nodeTypeName));
        var taken = switch (shape) {
            case "KEY_VALUE" -> CodeBlock.of("$L.value$L()", decode, keyPosition.orElseThrow() + 1);
            case "ROW_N" -> CodeBlock.of("$L.valuesRow()", decode);
            default -> decode;
        };
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(type)
            .addParameter(Object.class, "wire");
        if (container == ArgumentConversion.Container.SINGLE) {
            return method.beginControlFlow("if (!(wire instanceof $T id))", STRING)
                .addStatement("return null")
                .endControlFlow()
                .addStatement("return $L", taken)
                .build();
        }
        var element = element(container, type, name);
        gather(method, type, element, container);
        method.addStatement("out.add(element instanceof $T id ? $L : null)", STRING, taken)
            .endControlFlow();
        return answer(method, element, container).build();
    }

    /**
     * The element a list of ids is gathered as in {@code container}: a list's or a set's type argument,
     * an array's component.
     */
    private static TypeName element(ArgumentConversion.Container container, TypeName type, String helper) {
        if (container == ArgumentConversion.Container.ARRAY && type instanceof ArrayTypeName array) {
            return array.componentType();
        }
        if (container != ArgumentConversion.Container.ARRAY && type instanceof ParameterizedTypeName collection
                && collection.typeArguments().size() == 1) {
            return collection.typeArguments().getFirst();
        }
        throw new IllegalStateException("Graphitron generator bug (node id decode): " + helper + " gathers ids in "
            + container + ", and its type " + type + " names no element");
    }

    /**
     * Opens the loop over the ids on the wire, an absent list answering null, into {@code out}: the
     * set itself for a set, a list for a list or an array, which {@link #answer} copies.
     */
    private static void gather(MethodSpec.Builder method, TypeName type, TypeName element,
                               ArgumentConversion.Container container) {
        method.beginControlFlow("if (!(wire instanceof $T<?> ids))", COLLECTION)
            .addStatement("return null")
            .endControlFlow();
        switch (container) {
            case SET -> method.addStatement("$T out = new $T<>()", type, LINKED_HASH_SET);
            case LIST -> method.addStatement("$T out = new $T<>()", type, ARRAY_LIST);
            default -> method.addStatement("$T out = new $T<>()",
                ParameterizedTypeName.get(LIST, element.box()), ARRAY_LIST);
        }
        method.beginControlFlow("for (Object element : ids)");
    }

    /** Answers {@code out}: as it is, or copied into an array of {@code element}. */
    private static MethodSpec.Builder answer(MethodSpec.Builder method, TypeName element,
                                             ArgumentConversion.Container container) {
        return container == ArgumentConversion.Container.ARRAY
            ? method.addStatement("return $L", ArgumentConversion.toArray(element, "out",
                what -> new IllegalStateException("Graphitron generator bug (node id decode): " + what)))
            : method.addStatement("return out");
    }
}
