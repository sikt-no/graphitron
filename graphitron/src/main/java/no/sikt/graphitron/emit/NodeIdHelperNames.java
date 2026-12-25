package no.sikt.graphitron.emit;

/**
 * The names on the generated {@code NodeIdEncoder} its callers name: a node's helpers,
 * {@code encode<TypeName>} and {@code decode<TypeName>}, named for the node type, and the exception
 * {@code decodeInto} throws. The one spelling the encoder emits under and every call site names, so
 * the two cannot disagree on a name.
 */
public final class NodeIdHelperNames {

    private NodeIdHelperNames() {}

    /** The nested exception {@code decodeInto} throws where a column it would write already disagrees. */
    public static final String COLUMN_CONFLICT = "ColumnConflict";

    /** The helper encoding a node's key values as its id. */
    public static String encode(String nodeTypeName) {
        return "encode" + nodeTypeName;
    }

    /** The helper decoding a node's id into a record of its key columns. */
    public static String decode(String nodeTypeName) {
        return "decode" + nodeTypeName;
    }

    /**
     * The helper decoding a node's id strictly: the record of its key columns, or the client error an
     * id that is not one of the node's raises.
     */
    public static String decodeOrThrow(String nodeTypeName) {
        return decode(nodeTypeName) + "OrThrow";
    }

    /**
     * The judgement of an id named for an interface or union: the typename of the member node it is
     * an id of, or the client error for an id of none of them.
     */
    public static String memberOf(String containerName) {
        return "memberOf" + containerName;
    }

    /**
     * The helper encoding the id of a node another subgraph owns under {@code typeId}, overloaded
     * by the key's column types. The typeId is any string an author writes, so every character but
     * an ASCII letter or digit is spelt {@code $<hex>$}: two typeIds never share a name, and a
     * {@code $}, which no GraphQL name holds, keeps every one apart from a node type's
     * {@code encode<TypeName>}.
     */
    public static String encodeForeign(String typeId) {
        var name = new StringBuilder("encodeForeign$");
        typeId.codePoints().forEach(cp -> {
            if (cp < 128 && Character.isLetterOrDigit(cp)) {
                name.appendCodePoint(cp);
            } else {
                name.append('$').append(Integer.toHexString(cp)).append('$');
            }
        });
        return name.toString();
    }
}
