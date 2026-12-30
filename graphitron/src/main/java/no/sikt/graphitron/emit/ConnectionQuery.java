package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Records;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION_PART;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SEVERAL_TYPES;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_SCOPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_TENANT_COLUMN;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The connection each producer of a database-per-tenant graph runs on, as the store states it: its outcome, its tenant part's answer to a call naming no tenant, the values the tenant is read
 * from and how each is read, and the producer's empty answer; one statement, the slots nested on their
 * call.
 */
public final class ConnectionQuery {

    private ConnectionQuery() {}

    /**
     * Which connection a producer runs on, as {@code graphitron_occurrence_connection} spells it:
     * {@code SCATTER} is a read marked {@code @tenantFanOut}, run once on each tenant's key.
     */
    public enum Outcome { ROUTED, INHERIT, UNSCOPED, SCATTER }

    /** What a routed call naming no tenant gets, as its tenant part states it. */
    public enum WhenEmpty { UNREACHABLE, EMPTY, REFUSE }

    /** The collection a producer answers empty, as {@code graphitron_occurrence_producer_empty} spells it. */
    public enum EmptyKind { LIST, SET, RESULT }

    /**
     * The node a slot's value is an id of, by its type name, the generated encoder's decode of it
     * being named for that type; and whether the id decodes as several node types, this one among
     * them, so that an id of another member names no tenant through this slot.
     */
    public record Node(String typeName, boolean oneOfSeveral) {
        public Node {
            Objects.requireNonNull(typeName, "typeName");
        }
    }

    /**
     * One value the tenant is read from: the names from its argument down, and where it is a node id,
     * the node and the tenant column's position in its key.
     */
    public record Slot(List<String> names, Optional<Integer> keyPosition, Optional<Node> node) {
        public Slot {
            names = List.copyOf(names);
            Objects.requireNonNull(keyPosition, "keyPosition");
            Objects.requireNonNull(node, "node");
        }
    }

    /** The empty answer a producer returns without a connection: its kind, and a result's table. */
    public record Empty(EmptyKind kind, Optional<String> tablesClass, Optional<String> tableField) {}

    /**
     * One call's connection. A routed child names its tenant off what it is reached from rather than
     * off values of its own: {@code parentKeyPosition} is where its {@code PARENT_ROW} slot reads the
     * tenant, the place of the parent's column in the key the parent is batched by, and {@code vouched}
     * says its key is the vouched-for values of the voucher its parent entity was handed. A parent row's
     * slot is not among {@code slots}, which are read off the call's own values.
     */
    public record Row(String coordinate, Outcome outcome, Optional<WhenEmpty> whenEmpty, List<Slot> slots,
                      Optional<Empty> empty, Optional<Integer> parentKeyPosition, boolean vouched) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(outcome, "outcome");
            slots = List.copyOf(slots);
            Objects.requireNonNull(parentKeyPosition, "parentKeyPosition");
        }
    }

    private record RawSlot(List<String> names, Integer keyPosition, String typeName, Boolean oneOfSeveral) {}

    /**
     * That the walk's tenancy agrees with the store's: the walk routes on its tenant scopes,
     * {@code walkTenanted}, and the store states each producer's connection off its tenant column, so a
     * build where one has a tenant column and the other none would read one connection in the store's
     * emitters and another in the walk's. Checked once where the connection key's shape is decided; gone
     * with the walk's tenant scopes.
     */
    public static void requireTenancyAgrees(StoreHandle store, boolean walkTenanted) {
        var column = STORE_GRAPH_TENANT_COLUMN;
        var stored = store.dsl().fetchExists(column, column.GRAPH_NAME.eq(store.graphName()));
        if (walkTenanted != stored) {
            throw new IllegalStateException("Graphitron generator bug (tenancy): the walk "
                + (walkTenanted ? "routes on a tenant column" : "has no tenant column") + " and the store "
                + (stored ? "states one" : "states none") + " for graph '" + store.graphName() + "'");
        }
    }

    /**
     * The connections the store routes whole, by the schema coordinate the walk's tenant fold keys its
     * edges by, one outcome per occurrence: each {@code @service} producer's, each insert's, update's and delete's, and each query root
     * {@code @routine} read's, the routine its read scope states, whose tenant only its {@code @tenant}
     * names; each root read over participants on tables of their own, which the store reads whole and
     * routes by the tables it reads as any root read; and each routed child connection the store's child load takes (a read no exclusion names, {@link ReadAdmission}), whose keyed page runs on the key its
     * parent's row or voucher names. The fold leaves those fields' routing to the store and reads what
     * each hands its subtree off this.
     */
    public static Map<String, Set<Outcome>> storeOwnedOutcomes(StoreHandle store) {
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var rsc = GRAPHITRON_OCCURRENCE_READ_SCOPE;
        var r = GRAPHITRON_OCCURRENCE_READ;
        var e = GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        return Map.copyOf(store.dsl().selectDistinct(o.ELEMENT_COORDINATE, c.OUTCOME)
            .from(c)
            .join(p).on(p.GRAPH_NAME.eq(c.GRAPH_NAME), p.COORDINATE.eq(c.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(c.GRAPH_NAME), o.COORDINATE.eq(c.COORDINATE))
            .where(c.GRAPH_NAME.eq(store.graphName()), p.KIND.in("SERVICE", "INSERT", "UPDATE", "DELETE")
                .or(p.KIND.eq("ROUTINE").and(exists(selectOne().from(rsc)
                    .where(rsc.GRAPH_NAME.eq(p.GRAPH_NAME), rsc.COORDINATE.eq(p.COORDINATE)))))
                .or(p.KIND.eq("SELECT").and(p.START.eq("ROOT")).and(exists(selectOne().from(pt)
                    .where(pt.GRAPH_NAME.eq(p.GRAPH_NAME), pt.COORDINATE.eq(p.COORDINATE), pt.RECOGNIZED_BY.eq("TABLE")))))
                .or(c.OUTCOME.eq("ROUTED").and(p.START.eq("CHILD"))
                    .and(exists(selectOne().from(r).where(r.GRAPH_NAME.eq(c.GRAPH_NAME), r.COORDINATE.eq(c.COORDINATE))))
                    .and(notExists(selectOne().from(e).where(e.GRAPH_NAME.eq(c.GRAPH_NAME), e.COORDINATE.eq(c.COORDINATE))))))
            .fetch()
            .stream()
            .collect(Collectors.groupingBy(rec -> rec.value1(),
                Collectors.mapping(rec -> Outcome.valueOf(rec.value2()), Collectors.toUnmodifiableSet()))));
    }

    /** The tenant column's Java type, where the graph's tenant columns agree on one. */
    public static Optional<String> tenantType(StoreHandle store) {
        var tc = GRAPHITRON_TENANT_COLUMN;
        var c = SQL_COLUMN;
        var types = store.dsl().selectDistinct(c.BINDING_TYPE).from(tc)
            .join(c).on(c.SOURCE_NAME.eq(tc.SOURCE_NAME), c.TABLE_SCHEMA.eq(tc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(tc.TABLE_NAME), c.COLUMN_NAME.eq(tc.COLUMN_NAME))
            .where(tc.GRAPH_NAME.eq(store.graphName()))
            .fetch(c.BINDING_TYPE);
        return types.size() == 1 ? Optional.of(types.getFirst()) : Optional.empty();
    }

    /** The graph's producers' connections, by the producer's occurrence. */
    public static Map<String, Row> read(StoreHandle store) {
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var p = GRAPHITRON_OCCURRENCE_CONNECTION_PART;
        var s = GRAPHITRON_OCCURRENCE_TENANT_SLOT;
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        var k = GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        var several = GRAPHITRON_OCCURRENCE_NODE_ID_SEVERAL_TYPES;
        var e = GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var rt = SQL_TABLE.as("rt");
        var rs = SQL_SCHEMA.as("rs");
        var vp = GRAPHITRON_OCCURRENCE_CONNECTION_PART.as("vouched_part");
        var ps = GRAPHITRON_OCCURRENCE_TENANT_SLOT.as("parent_row_slot");
        var names = multiset(select(st.NAME).from(st)
                .where(st.GRAPH_NAME.eq(s.GRAPH_NAME), st.COORDINATE.eq(s.COORDINATE))
                .orderBy(st.DEPTH))
            .convertFrom(rs2 -> rs2.map(rec -> rec.value1()));
        // Every slot enters the agreement. A slot past a node id reads the node whose key column it
        // rests on, and says whether the id decodes as several node types.
        var oneOfSeveral = exists(selectOne().from(several)
            .where(several.GRAPH_NAME.eq(s.GRAPH_NAME), several.COORDINATE.eq(s.COORDINATE)));
        var slots = multiset(select(names, s.KEY_POSITION, n.NODE_TYPE_NAME, oneOfSeveral)
                .from(s)
                .leftJoin(k).on(k.GRAPH_NAME.eq(s.GRAPH_NAME), k.PRODUCER_COORDINATE.eq(s.PRODUCER_COORDINATE),
                    k.SLOT.eq(s.SLOT))
                .leftJoin(n).on(n.GRAPH_NAME.eq(k.GRAPH_NAME), n.COORDINATE.eq(k.COORDINATE), n.NODE_TYPE_NAME.eq(k.NODE_TYPE_NAME),
                    n.POSITION.eq(k.POSITION))
                .where(s.GRAPH_NAME.eq(c.GRAPH_NAME), s.PRODUCER_COORDINATE.eq(c.COORDINATE),
                    s.KIND.ne("PARENT_ROW"))
                .orderBy(s.SLOT))
            .convertFrom(rs2 -> rs2.map(Records.mapping(RawSlot::new)));
        return store.dsl()
            .select(c.COORDINATE, c.OUTCOME, p.WHEN_EMPTY, slots, e.EMPTY, rs.TABLES_CLASS_FQN, rt.JOOQ_NAME,
                ps.KEY_POSITION, vp.PART)
            .from(c)
            .leftJoin(p).on(p.GRAPH_NAME.eq(c.GRAPH_NAME), p.COORDINATE.eq(c.COORDINATE), p.PART.eq("TENANT"))
            .leftJoin(vp).on(vp.GRAPH_NAME.eq(c.GRAPH_NAME), vp.COORDINATE.eq(c.COORDINATE), vp.PART.eq("VOUCHED_FOR"))
            // A routed child's tenant, read off its parent's row: the one slot a producer has of that kind.
            .leftJoin(ps).on(ps.GRAPH_NAME.eq(c.GRAPH_NAME), ps.PRODUCER_COORDINATE.eq(c.COORDINATE),
                ps.KIND.eq("PARENT_ROW"))
            .leftJoin(e).on(e.GRAPH_NAME.eq(c.GRAPH_NAME), e.COORDINATE.eq(c.COORDINATE))
            .leftJoin(r).on(r.GRAPH_NAME.eq(e.GRAPH_NAME), r.COORDINATE.eq(e.COORDINATE))
            // A result's table, or for a write's payload, whose result names none, the table it writes.
            .leftJoin(w).on(w.GRAPH_NAME.eq(e.GRAPH_NAME), w.COORDINATE.eq(e.COORDINATE))
            .leftJoin(rt).on(rt.SOURCE_NAME.eq(coalesce(r.TABLE_SOURCE_NAME, w.TABLE_SOURCE_NAME)),
                rt.TABLE_SCHEMA.eq(coalesce(r.TABLE_SCHEMA, w.TABLE_SCHEMA)),
                rt.TABLE_NAME.eq(coalesce(r.TABLE_NAME, w.TABLE_NAME)))
            .leftJoin(rs).on(rs.SOURCE_NAME.eq(rt.SOURCE_NAME), rs.TABLE_SCHEMA.eq(rt.TABLE_SCHEMA))
            .where(c.GRAPH_NAME.eq(store.graphName()))
            .orderBy(c.COORDINATE)
            .fetch(rec -> new Row(rec.value1(), Outcome.valueOf(rec.value2()),
                Optional.ofNullable(rec.value3()).map(WhenEmpty::valueOf),
                rec.value4().stream().map(raw -> new Slot(raw.names(), Optional.ofNullable(raw.keyPosition()),
                    raw.typeName() == null || raw.keyPosition() == null ? Optional.empty()
                        : Optional.of(new Node(raw.typeName(), Boolean.TRUE.equals(raw.oneOfSeveral())))))
                    .toList(),
                Optional.ofNullable(rec.value5()).map(kind -> new Empty(EmptyKind.valueOf(kind),
                    Optional.ofNullable(rec.value6()), Optional.ofNullable(rec.value7()))),
                Optional.ofNullable(rec.value8()), rec.value9() != null))
            .stream()
            .collect(Collectors.toMap(Row::coordinate, row -> row, ConnectionQuery::oneRow, java.util.LinkedHashMap::new));
    }

    /**
     * A call has one connection, and the parent row slot it is routed by is at most one, the unique key
     * on {@code graphitron_occurrence_tenant_slot}'s {@code parent_row} holding it; two rows for one
     * call mean the store broke that, and keeping either would route the child by a column picked at
     * random.
     */
    private static Row oneRow(Row a, Row b) {
        throw new IllegalStateException("Graphitron generator bug (connection): " + a.coordinate()
            + " reads two connection rows, its parent row tenant at key positions "
            + a.parentKeyPosition().map(String::valueOf).orElse("none") + " and "
            + b.parentKeyPosition().map(String::valueOf).orElse("none")
            + "; a call has one connection and at most one PARENT_ROW tenant slot");
    }
}
