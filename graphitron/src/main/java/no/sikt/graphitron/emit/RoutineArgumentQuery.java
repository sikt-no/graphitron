package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Records;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE_PARAMETER;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.when;

/**
 * {@link RoutineArgumentEmitter}'s query: the parameters of the routine a root's {@code @routine}
 * producer calls, in declaration order, and what the store fills each with, for a routine write on
 * the mutation root ({@link RoutineWriteQuery}) and a routine read on the query root
 * ({@link RootQuery}) alike. Keyed on the producer's coordinate, so which root the call is made from
 * is its caller's to know and nothing this query reads.
 *
 * <p>One statement, at the grain of one parameter of one producer's routine. Driven from the
 * routine's parameters rather than from the fills, so a parameter with no fill is a row and not an
 * absence. Joined in: the {@code ROUTINE} fill ({@code graphitron_occurrence_call_parameter}), how
 * its value reaches the parameter, the binding's stored extraction, and where the landing is a node
 * id the slot's {@code KEY_VALUE} shape and the key column a pair projects into it. A node id at a
 * routine parameter lands on one node table's key column or nowhere, so the shape and the projection
 * are at most one row per parameter, joined at the slot and the bound. Nested: the path from the
 * argument down to the fill's landing ({@code graphitron_occurrence_argument_step}), a correlated
 * {@code MULTISET} on the landing's own key, and what the call decodes a generated scalar's value as,
 * {@link GeneratedScalarQuery#decodeAt} on the landing, a correlated {@code MULTISET} in the same
 * row, so a graph with generated scalars costs this statement rows, not statements.
 *
 * <p>The fill is the store's, a pair's landing or the argument named as the parameter, so a path is
 * never read off what the author wrote. Whether the fills are valid is the build's question: a
 * parameter nothing fills is {@code PARAMETER_UNFILLED}, an input object bound to one
 * {@code PARAMETER_MISMATCH}, and the build stops before anything is emitted, so this query reads no
 * defect.
 */
public final class RoutineArgumentQuery {

    private RoutineArgumentQuery() {}

    /**
     * One IN parameter of the routine, in declaration order, and what the store fills it with.
     * {@code javaTypeName} is the parameter's binding type as captured, in {@code Class.getName()}'s
     * spelling ({@code [Ljava.lang.Integer;} for an array). {@code pathNames} is where the value is
     * read from the request, the names from the argument down to the argument or input field the fill
     * lands on, and {@code lists} the positions on it whose value is a list; a parameter nothing fills
     * has no names. {@code extraction} is what each value is turned into and {@code container} what
     * the values are gathered in, as {@code graphitron_occurrence_binding_extraction} states them,
     * {@code null} where nothing fills it.
     * {@code decode} is how a node id is decoded into the one key column the parameter takes, where the
     * store states a {@code KEY_VALUE} shape at its slot. {@code component} is the component of a
     * generated scalar the fill's pair names past its landing, read through the pair's landing, and
     * {@code scalar} what the call decodes that scalar's value as.
     */
    public record Argument(String parameterName, String javaTypeName, List<String> pathNames, Set<Integer> lists,
                           String extraction, String container, Optional<KeyValue> decode, Optional<String> component,
                           Optional<GeneratedScalarQuery.Decode> scalar) {
        public Argument {
            Objects.requireNonNull(parameterName, "parameterName");
            Objects.requireNonNull(javaTypeName, "javaTypeName");
            pathNames = List.copyOf(pathNames);
            lists = Set.copyOf(lists);
            Objects.requireNonNull(decode, "decode");
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(scalar, "scalar");
        }

        /** Whether the landing is a node id, decoded into its record. */
        public boolean nodeId() {
            return "NODE_ID_RECORD".equals(extraction);
        }
    }

    /**
     * A node id decoded into its node's key and one column of it taken: the node id occurrence, the
     * node table it is decoded as ({@link NodeIdDecodeQuery#resolve}'s {@code bound}), and the
     * generated name of the key column the parameter takes; of a node a {@code @construct} builds,
     * the node and the key slot's position in place of the table and column.
     */
    public record KeyValue(String coordinate, String bound, String columnJavaName,
                           Optional<BuildQuery.Result.Constructed> constructed) {
        public KeyValue {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(constructed, "constructed");
            if (constructed.isEmpty()) {
                Objects.requireNonNull(bound, "bound");
                Objects.requireNonNull(columnJavaName, "columnJavaName");
            }
        }

        public KeyValue(String coordinate, String bound, String columnJavaName) {
            this(coordinate, bound, columnJavaName, Optional.empty());
        }
    }

    /** One step of a fill's path: the name and whether the value there is a list. */
    private record Step(String name, boolean list) {}

    /**
     * The routine parameters of each of {@code coordinates}' producers, keyed by the producer's
     * coordinate, in declaration order. A coordinate whose producer calls no routine has no entry,
     * and one whose routine takes no parameter has none either.
     */
    public static Map<String, List<Argument>> read(StoreHandle store, Collection<String> coordinates) {
        var pr = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        var p = SQL_ROUTINE_PARAMETER;
        var c = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        var sp = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
        var sh = GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
        var pj = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
        var sto = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var sco = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED;
        var kp = GRAPHITRON_OCCURRENCE_NODE_ID;
        var col = SQL_COLUMN;
        var b = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
        var e = GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
        var scalar = GeneratedScalarQuery.decodeAt(b.GRAPH_NAME, b.COORDINATE);
        var path = multiset(select(st.NAME, st.IS_LIST)
                .from(st)
                .where(st.GRAPH_NAME.eq(b.GRAPH_NAME), st.COORDINATE.eq(b.COORDINATE))
                .orderBy(st.DEPTH))
            .convertFrom(r -> r.map(Records.mapping(Step::new)));
        var byKey = new LinkedHashMap<String, List<Argument>>();
        store.dsl()
            .select(pr.COORDINATE, p.POSITION, p.JOOQ_NAME, p.BINDING_TYPE, path, sp.COORDINATE,
                sh.DECODE_SHAPE, sto.BOUND, col.JOOQ_NAME,
                when(e.EXTRACTION.eq("SCALAR_COMPONENT"), e.COMPONENT), scalar, e.EXTRACTION, sco.NODE_TYPE_NAME,
                when(sco.NODE_TYPE_NAME.isNotNull(), pj.KEY_POSITION), e.CONTAINER)
            .from(pr)
            .join(p).on(p.SOURCE_NAME.eq(pr.ROUTINE_SOURCE_NAME), p.TABLE_SCHEMA.eq(pr.TABLE_SCHEMA),
                p.ROUTINE_NAME.eq(pr.ROUTINE_NAME))
            .leftJoin(c).on(c.GRAPH_NAME.eq(pr.GRAPH_NAME), c.COORDINATE.eq(pr.COORDINATE),
                c.CALL_KIND.eq("ROUTINE"), c.POSITION.eq(p.POSITION), c.FILL.eq("ARGUMENT"))
            // How the value reaches the parameter, as the store states it for the binding.
            .leftJoin(b).on(b.GRAPH_NAME.eq(c.GRAPH_NAME), b.CALL_COORDINATE.eq(c.COORDINATE),
                b.CALL.eq(c.CALL), b.POSITION.eq(c.POSITION))
            .leftJoin(e).on(e.GRAPH_NAME.eq(b.GRAPH_NAME), e.COORDINATE.eq(b.COORDINATE), e.BOUND.eq(b.BOUND))
            .leftJoin(sp).on(sp.GRAPH_NAME.eq(c.GRAPH_NAME), sp.CALL_COORDINATE.eq(c.COORDINATE),
                sp.CALL.eq(c.CALL), sp.POSITION.eq(c.POSITION))
            .leftJoin(sh).on(sh.GRAPH_NAME.eq(sp.GRAPH_NAME), sh.COORDINATE.eq(sp.COORDINATE),
                sh.SLOT.eq(sp.SLOT), sh.DECODE_SHAPE.eq("KEY_VALUE"))
            .leftJoin(sto).on(sto.GRAPH_NAME.eq(sh.GRAPH_NAME), sto.COORDINATE.eq(sh.COORDINATE),
                sto.NODE_TYPE_NAME.eq(sh.NODE_TYPE_NAME))
            .leftJoin(sco).on(sco.GRAPH_NAME.eq(sh.GRAPH_NAME), sco.COORDINATE.eq(sh.COORDINATE),
                sco.NODE_TYPE_NAME.eq(sh.NODE_TYPE_NAME))
            .leftJoin(pj).on(pj.GRAPH_NAME.eq(sp.GRAPH_NAME), pj.CALL_COORDINATE.eq(sp.CALL_COORDINATE),
                pj.CALL.eq(sp.CALL), pj.POSITION.eq(sp.POSITION), pj.NODE_TYPE_NAME.eq(sh.NODE_TYPE_NAME))
            .leftJoin(kp).on(kp.GRAPH_NAME.eq(pj.GRAPH_NAME), kp.COORDINATE.eq(pj.COORDINATE),
                kp.NODE_TYPE_NAME.eq(pj.NODE_TYPE_NAME), kp.POSITION.eq(pj.KEY_POSITION))
            .leftJoin(col).on(col.SOURCE_NAME.eq(kp.TABLE_SOURCE_NAME), col.TABLE_SCHEMA.eq(kp.TABLE_SCHEMA),
                col.TABLE_NAME.eq(kp.TABLE_NAME), col.COLUMN_NAME.eq(kp.COLUMN_NAME))
            .where(pr.GRAPH_NAME.eq(store.graphName()), pr.COORDINATE.in(coordinates))
            .orderBy(pr.COORDINATE, p.POSITION)
            .forEach(r -> {
                var arguments = byKey.computeIfAbsent(r.value1(), key -> new ArrayList<>());
                if (arguments.size() != r.value2()) {
                    throw new IllegalStateException("Graphitron generator bug (routine arguments): "
                        + r.value1() + " reads parameter " + r.value3() + " at position " + r.value2()
                        + " after " + arguments.size() + " others; a parameter's node id lands at most once");
                }
                var steps = r.value5();
                var lists = new HashSet<Integer>();
                for (int i = 0; i < steps.size(); i++) {
                    if (steps.get(i).list()) {
                        lists.add(i);
                    }
                }
                Optional<KeyValue> decode = r.value7() != null && r.value13() != null
                    ? Optional.of(new KeyValue(r.value6(), null, null, Optional.of(
                        new BuildQuery.Result.Constructed(r.value13(), Optional.ofNullable(r.value14())))))
                    : r.value7() == null || r.value9() == null ? Optional.empty()
                    : Optional.of(new KeyValue(r.value6(), r.value8(), r.value9()));
                Optional<String> named = Optional.ofNullable(r.value10());
                arguments.add(new Argument(r.value3(), r.value4(), steps.stream().map(Step::name).toList(),
                    lists, r.value12(), r.value15(), decode, named, named.flatMap(n -> r.value11())));
            });
        return byKey;
    }

    /**
     * The decode of {@code argument}'s node id into its node's own record, whose key column the
     * parameter takes, against the graph's node id decodes. A {@code KEY_VALUE} shape the store states
     * at the slot always resolves, the shape being stated only where the id binds one node over a
     * table with a generated record, so a refusal here is the store and this reader disagreeing.
     */
    public static NodeIdDecodeQuery.Decode decodeFor(NodeIdDecodeQuery decodes, String coordinate, Argument argument) {
        var keyValue = argument.decode().orElseThrow(() -> new IllegalArgumentException(
            "the argument " + argument.parameterName() + " of " + coordinate + " decodes nothing"));
        return switch (decodes.resolve(keyValue.coordinate(), keyValue.bound(), Optional.empty())) {
            case NodeIdDecodeQuery.Resolution.Resolved resolved -> resolved.decode();
            case NodeIdDecodeQuery.Resolution.Refused refused -> throw new IllegalStateException(
                "Graphitron generator bug (routine arguments): the store states a KEY_VALUE shape for "
                + argument.parameterName() + " of " + coordinate + ", and its decode is refused: "
                + refused.reason());
        };
    }
}
