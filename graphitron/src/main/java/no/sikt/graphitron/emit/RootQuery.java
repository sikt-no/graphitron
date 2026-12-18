package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.grammar.ConnectionDefaults;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.ForeignKeyRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.tables.GraphitronOccurrenceOrdering;
import no.sikt.graphitron.model.tables.GraphitronOccurrenceOrderingChoice;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_CARRIER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_EDGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_SCOPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INPUT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * Each root {@code SELECT}, {@code LOOKUP} or query root's {@code ROUTINE} producer, but a routine
 * returning a payload, which {@link RoutinePayloadQuery} reads, and whether the store states its fetcher whole:
 * read off its occurrence, the table its records are rows of, the type whose projection selects them,
 * its default order and the condition method its table has.
 *
 * <p>A node fetcher is a {@link NodeFetcher}, its root method only handing the request to the node
 * dispatcher.
 *
 * <p>Roots flip piece by piece, so a producer the store does not state whole yet is {@link NotYet}, its
 * reason the stored fact that holds it back, and its fetcher stays the walk's. A routine read is never
 * held back: the store refuses every shape that would hold one. The census in
 * {@code EmissionCensusTest} pins each reason, and a reason goes with the node that states its shape.
 */
public final class RootQuery {

    private RootQuery() {}

    /** Why a root's fetcher is not emitted from the store yet. */
    public enum Reason {
        /** Its rows may be several types', and the store states no read of them it generates. */
        POLYMORPHIC,
        /** It builds a connection the store states no order for, which paging needs. */
        NO_ORDER,
        /**
         * A table it reads carries the tenant column and no one route reaches it: its read scope is
         * across a tenant's tables and global ones, or it reads over several tables a tenant's is among,
         * or it reads a tenant's tables and the store states it no connection, which it refuses.
         */
        TENANTED,
        /**
         * It reads every tenant the request may see, marked {@code @tenantFanOut}: the store states it a
         * scatter, which the store-side emitters do not run yet.
         */
        TENANT_FAN_OUT,
        /** It is read through a {@code @pivot}. */
        PIVOT,
        /** It produces no records of one table-bound type. */
        NOT_ONE_TABLE
    }

    /** One root producer's verdict, keyed by its occurrence. */
    public sealed interface Result {
        String coordinate();
    }

    /**
     * A node fetcher, a root returning the {@code Node} interface by the id or ids it decodes: its
     * field and whether it answers a list. What it dispatches to is the node dispatcher's, generated
     * from the store's served nodes, which answers the field's envelope in every build.
     */
    public record NodeFetcher(String coordinate, String parentType, String fieldName, boolean plural)
            implements Result {
        public NodeFetcher {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(parentType, "parentType");
            Objects.requireNonNull(fieldName, "fieldName");
        }
    }

    /** A root the store holds back, and why. */
    public record NotYet(String coordinate, Reason reason) implements Result {
        public NotYet {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * A root the store states whole: the values its read of one table shares with a child's page
     * ({@link PageValues}: its occurrence and field, the type whose projection selects its rows and
     * their table, its default order's keys and method, the page it serves, its discriminated
     * participants, its connection, whether its projection reads the session and the condition method
     * its table has), whether it reads a list, the keys a lookup
     * narrows its rows by in key order, none for a plain read, and the {@code @orderBy} choice a client
     * picks its order by, {@code null} where it picks none. A lookup's list follows its keys rather
     * than an order, so it states no order; a list with a choice reads the default order where the
     * client picks none. {@code routine} is the routine whose result its rows are read from, and the
     * steps on to its table, {@code null} for a read of a table. {@code facets} are the facets a
     * connection surfaces, in the order it surfaces them, as {@link RootFacetsQuery} reads them, none for
     * a connection surfacing none and for a list or a record.
     */
    public record Emitted(PageValues page, boolean list, List<LookupArg> keys, Choice choice,
                          List<RootFacetsQuery.Facet> facets, Routine routine)
            implements Result {
        public Emitted {
            Objects.requireNonNull(page, "page");
            keys = List.copyOf(keys);
            facets = List.copyOf(facets);
        }

        @Override
        public String coordinate() {
            return page.coordinate();
        }

        public String parentType() {
            return page.parentType();
        }

        public String fieldName() {
            return page.fieldName();
        }

        public String returnType() {
            return page.returnType();
        }

        public TableRef table() {
            return page.table();
        }

        public List<Key> order() {
            return page.order();
        }

        public DefaultOrder defaultOrder() {
            return page.defaultOrder();
        }

        public Integer pageSize() {
            return page.pageSize();
        }

        /** The condition method its table has, {@code null} where it has none. */
        public Signature condition() {
            return page.condition();
        }

        /** What it selects off its rows: one type's projection, or participants a discriminator tells apart. */
        public PageValues.Selection selection() {
            return page.selection();
        }

        public ConnectionQuery.Outcome connection() {
            return page.connection();
        }

        /** Whether the connection surfaces facets. */
        public boolean faceted() {
            return !facets.isEmpty();
        }
    }

    /**
     * A root whose rows are several tables', each type's rows those of its own table: its occurrence
     * and field, whether it reads a list, and each participant with its table and the condition method
     * that table has, {@code null} where it has none, how its rows are ordered, {@code null} where
     * they come in each table's key order, then by type, and for a connection the page it serves where
     * the client asks for none, {@code null} for a list or a record.
     */
    public record MultiTable(String coordinate, String parentType, String fieldName, boolean list,
                             List<Branch> branches, Ordered ordered, Integer pageSize, List<Dispatch> dispatches)
            implements Result {
        public MultiTable {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(parentType, "parentType");
            Objects.requireNonNull(fieldName, "fieldName");
            branches = List.copyOf(branches);
            dispatches = List.copyOf(dispatches);
        }
    }

    /**
     * A node-id argument of a root over several tables whose participants decode it as different node
     * types: its name, whether it takes a list, and each participant's decode, by participant type in
     * participant order. An id none of them decodes is the client's mistake, told apart before any
     * branch reads.
     */
    public record Dispatch(String argument, boolean list, Map<String, NodeDecode> byParticipant) {
        public Dispatch {
            byParticipant = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(byParticipant));
        }
    }

    /** How one participant decodes a node id: the node type, its type id, its table and its key columns in order. */
    public record NodeDecode(String nodeType, String typeId, TableRef table, List<ColumnRef> keyColumns) {
        public NodeDecode {
            keyColumns = List.copyOf(keyColumns);
        }
    }

    /**
     * How a root over several tables orders its rows: the {@code @orderBy} argument a client picks an
     * order by, {@code null} where it has none, the order read where the client picks none, and each
     * order the argument offers, in its sort enum's order.
     */
    public record Ordered(OrderArgument argument, Order base, List<Order> named) {
        public Ordered {
            Objects.requireNonNull(base, "base");
            named = List.copyOf(named);
        }
    }

    /**
     * An {@code @orderBy} argument of a root over several tables, which takes one order: its name, its
     * input type, whether it is required, and the input's sort and direction fields.
     */
    public record OrderArgument(String name, String inputType, boolean nonNull, String sortField,
                                String directionField) {}

    /**
     * One order of a root over several tables: the sort enum value naming it, {@code null} for the order
     * read where the client picks none, and either the direction it reads every table's own key in, or
     * its keys by position, each taking one column per participant type.
     */
    public record Order(String name, String keyDirection, List<Position> positions) {
        public Order {
            positions = List.copyOf(positions);
        }
    }

    /** One position of an order over several tables: each participant type's key, and the position's direction and collation. */
    public record Position(Map<String, Key> keyByType, String direction, String collation) {
        public Position {
            keyByType = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(keyByType));
        }
    }

    /** One participant of a root over several tables: its type, its table and that table's condition method. */
    public record Branch(String typeName, TableRef table, Signature condition) {
        public Branch {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(table, "table");
        }
    }

    /**
     * The participants of a root whose rows are told apart by a discriminator on the one table they
     * share, as {@link DiscriminatedPageQuery} states them: the discriminating column, each participant
     * on that table with its value and the fields it reads one step off it, each participant on a table
     * of its own with its value, its lookup and the fields the page row answers for it, and the fields
     * its interface's participants answer under one alias, and the participants whose projection reads
     * the session, which then takes the executing {@code DSLContext}.
     */
    public record Discriminated(ColumnRef column, List<Participant> participants,
                                List<DiscriminatedPageQuery.Detail> details, List<String> sharedFields,
                                java.util.Set<String> readsSession) {
        public Discriminated {
            Objects.requireNonNull(column, "column");
            participants = List.copyOf(participants);
            details = List.copyOf(details);
            sharedFields = List.copyOf(sharedFields);
            readsSession = java.util.Set.copyOf(readsSession);
        }

        /** The type of every participant, on the shared table and on tables of their own. */
        public List<String> participantTypes() {
            var types = new ArrayList<String>();
            participants.forEach(participant -> types.add(participant.typeName()));
            details.forEach(detail -> types.add(detail.typeName()));
            return types;
        }
    }

    /** One participant of a discriminated root: its type, its discriminator value and its cross columns. */
    public record Participant(String typeName, String value, List<Cross> crossColumns) {
        public Participant {
            crossColumns = List.copyOf(crossColumns);
        }
    }

    /**
     * A participant's scalar field read one step off the shared table: the field, the column read, the
     * table the step reaches, the step's column pairs, each from the shared table to the reached one,
     * and the foreign key the step rides, written or inferred.
     */
    public record Cross(String fieldName, ColumnRef column, TableRef target, List<Pair> pairs, ForeignKeyRef key) {
        public Cross {
            pairs = List.copyOf(pairs);
        }
    }

    /** One column pair of a step: the column on the table the step leaves and the one on the table it reaches. */
    public record Pair(ColumnRef from, ColumnRef to) {}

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

        /** An argument whose value is a node id, decoded to its node's key columns. */
        record NodeId(String argument, boolean list, NodeDecode decode) implements LookupArg {}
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
         * where it is not.
         */
        record NodeId(String field, NodeDecode decode, List<ColumnRef> targetColumns) implements FieldKey {
            public NodeId {
                targetColumns = List.copyOf(targetColumns);
            }
        }
    }

    /** A condition method a step joins by, taking the table it leaves and the one it reaches. */
    public record JoinMethod(String className, String methodName) {}

    /**
     * An {@code @orderBy} argument, which takes one order: its name, its input type, whether it is
     * required, the input's sort and direction fields, and each value the sort field takes with the keys
     * it sorts by, in the enum's order, each followed by the row key completing it.
     */
    public record Choice(String argument, String inputType, boolean nonNull, String sortField,
                         String directionField, Map<String, List<Key>> orders) {
        public Choice {
            orders = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(orders));
        }
    }

    /**
     * The order a root list is read in where the client picks none, as {@link OrderMethodQuery} names
     * it: its choice, which names its method, and the table it is read against, which names the unit
     * holding the method ({@link OrderMethodEmitter#className}).
     */
    public record DefaultOrder(String choice, TableRef table) {
        public DefaultOrder {
            Objects.requireNonNull(choice, "choice");
            Objects.requireNonNull(table, "table");
        }
    }

    /** One key of an order: the column, whether it holds nulls, its direction and its collation. */
    public record Key(ColumnRef column, boolean nullable, String direction, String collation, Derived derived) {
        /** A key reading a column of the list's own table. */
        public Key(ColumnRef column, boolean nullable, String direction, String collation) {
            this(column, nullable, direction, collation, null);
        }
    }

    /**
     * What a key reads where it reads no column of the list's own table: a column down to-one hops,
     * {@code column} being the one the last hop lands on.
     */
    public sealed interface Derived {
        /** The hops a path key reads its column through, from the list's row, in hop order. */
        record Path(List<Hop> hops) implements Derived {
            public Path {
                hops = List.copyOf(hops);
            }
        }
    }

    /**
     * One hop of a path key: the table it leaves and the one it reaches, and its column pairs, each from
     * the side it leaves to the side it reaches, as the store pairs them.
     */
    public sealed interface Hop {
        TableRef origin();

        TableRef target();

        List<Pair> pairs();

        /** A hop riding a foreign key, written or inferred, in either direction. */
        record KeyHop(TableRef origin, TableRef target, ForeignKeyRef key, List<Pair> pairs) implements Hop {
            public KeyHop {
                pairs = List.copyOf(pairs);
            }
        }

        /**
         * A hop from a function's result to a table, the result's columns matched by name to the
         * table's primary key: there is no foreign key to name, only the pairs.
         */
        record MatchedHop(TableRef origin, TableRef target, List<Pair> pairs) implements Hop {
            public MatchedHop {
                pairs = List.copyOf(pairs);
            }
        }
    }

    /**
     * What the table's condition method takes beside the table and the arguments: the request context,
     * the statement's connection, and the keys of the batch its statement is built for, which only a
     * read under a parent has.
     */
    public record Signature(boolean takesContext, boolean takesSession, boolean takesKeys) {}

    /**
     * The table-valued routine a root read calls: its {@code Routines} class and method, the table its
     * result is, the store's fill of each parameter in declaration order, from
     * {@link RoutineArgumentQuery}, each node id argument's decode by its parameter's name, and the
     * steps from the result on to the table the rows are read off, none where the rows are the
     * result's own.
     */
    public record Routine(String routinesClass, String method, TableRef result,
                          List<RoutineArgumentQuery.Argument> arguments, Map<String, NodeIdDecodeQuery.Decode> decodes,
                          List<JoinHop> hops) {
        public Routine {
            Objects.requireNonNull(routinesClass, "routinesClass");
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(result, "result");
            arguments = List.copyOf(arguments);
            decodes = Map.copyOf(decodes);
            hops = List.copyOf(hops);
        }

        /** The decode of {@code argument}'s node id, which the read resolved for every argument that has one. */
        public NodeIdDecodeQuery.Decode decodeOf(RoutineArgumentQuery.Argument argument) {
            var decode = decodes.get(argument.parameterName());
            if (decode == null) {
                throw new IllegalArgumentException("the argument " + argument.parameterName() + " of "
                    + routinesClass + "." + method + " decodes nothing");
            }
            return decode;
        }
    }

    /**
     * One step of a read's path toward its rows' table, a join: the table it reaches, the column pairs
     * it joins by from the table it leaves, and the condition methods it joins on beside them, each
     * taking the table left and the one reached. A step written as a condition alone pairs no columns
     * and joins on its methods; one of the two is never empty. A routine read joins its result on to
     * its rows' table by them, and a child load the table its parent's key binds.
     */
    public record JoinHop(TableRef target, List<Pair> pairs, List<JoinMethod> methods) {
        public JoinHop {
            Objects.requireNonNull(target, "target");
            pairs = List.copyOf(pairs);
            methods = List.copyOf(methods);
        }
    }

    private record Producer(String coordinate, String kind, String shape, String parentType, String fieldName,
                            String returnType, String source, String schema, String table) {}

    /** The verdict of every root {@code SELECT} and {@code LOOKUP} producer of the graph, by occurrence. */
    public static Map<String, Result> read(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var tt = GRAPHITRON_TABLETYPE;
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var cn = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        // A read whose tables include a tenant's, as the bindings state its scope.
        var rsc = GRAPHITRON_OCCURRENCE_READ_SCOPE;
        var oc = GRAPHITRON_OCCURRENCE_CONNECTION;
        var da = GRAPHITRON_DIRECTIVE_APPLICATION;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var ok = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var okc = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        var gc = GRAPHITRON_CONNECTION;
        var ge = GRAPHITRON_EDGE;
        var te = GRAPHITRON_TABLETYPE.as("te");
        var cc = GRAPHITRON_CONNECTION_CARRIER;
        var pn = GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
        var graph = store.graphName();
        // A connection's records are its edge's items, whose table is their type's, and not the
        // producer's result, which is the connection.
        var source = coalesce(te.TABLE_SOURCE_NAME, r.TABLE_SOURCE_NAME);
        var schema = coalesce(te.TABLE_SCHEMA, r.TABLE_SCHEMA);
        var name = coalesce(te.TABLE_NAME, r.TABLE_NAME);
        var producers = store.dsl()
            .select(p.COORDINATE, p.KIND, r.SHAPE, f.TYPE_NAME, f.FIELD_NAME, ft.TARGET_TYPE_NAME,
                source, schema, name,
                field(exists(selectOne().from(x).where(x.GRAPH_NAME.eq(p.GRAPH_NAME), x.COORDINATE.eq(p.COORDINATE)))),
                cn.FACETED,
                field(select(rsc.SCOPE).from(rsc).where(rsc.GRAPH_NAME.eq(p.GRAPH_NAME),
                    rsc.COORDINATE.eq(p.COORDINATE))),
                field(exists(selectOne().from(da).where(da.GRAPH_NAME.eq(f.GRAPH_NAME), da.COORDINATE.eq(f.COORDINATE),
                    da.DIRECTIVE_NAME.eq("pivot")))),
                field(exists(selectOne().from(ch).where(ch.GRAPH_NAME.eq(p.GRAPH_NAME), ch.COORDINATE.eq(p.COORDINATE),
                    ch.KIND.eq("ENUM_VALUE")))),
                field(exists(selectOne().from(ok)
                    .join(ch).on(ch.GRAPH_NAME.eq(ok.GRAPH_NAME), ch.COORDINATE.eq(ok.COORDINATE), ch.CHOICE.eq(ok.CHOICE))
                    .where(ok.GRAPH_NAME.eq(p.GRAPH_NAME), ok.COORDINATE.eq(p.COORDINATE), readChoice(ch),
                    ok.KIND.ne("COLUMN"),
                    // A key the store does not state whole: a path landing on no column.
                    notExists(selectOne().from(okc).where(okc.GRAPH_NAME.eq(ok.GRAPH_NAME),
                        okc.COORDINATE.eq(ok.COORDINATE), okc.CHOICE.eq(ok.CHOICE), okc.BOUND.eq(ok.BOUND),
                        okc.POSITION.eq(ok.POSITION)))))),
                field(exists(selectOne().from(tt).where(tt.GRAPH_NAME.eq(ft.GRAPH_NAME),
                    tt.TYPE_NAME.eq(ft.TARGET_TYPE_NAME), tt.TABLE_SOURCE_NAME.eq(r.TABLE_SOURCE_NAME),
                    tt.TABLE_SCHEMA.eq(r.TABLE_SCHEMA), tt.TABLE_NAME.eq(r.TABLE_NAME)))),
                ge.ITEM_TYPE_NAME, cc.DEFAULT_FIRST_VALUE,
                field(exists(selectOne().from(pn).where(pn.GRAPH_NAME.eq(p.GRAPH_NAME), pn.COORDINATE.eq(p.COORDINATE)))),
                field(select(oc.OUTCOME).from(oc).where(oc.GRAPH_NAME.eq(p.GRAPH_NAME),
                    oc.COORDINATE.eq(p.COORDINATE))))
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(r).on(r.GRAPH_NAME.eq(p.GRAPH_NAME), r.COORDINATE.eq(p.COORDINATE))
            .leftJoin(cn).on(cn.GRAPH_NAME.eq(p.GRAPH_NAME), cn.COORDINATE.eq(p.COORDINATE))
            .leftJoin(gc).on(gc.GRAPH_NAME.eq(cn.GRAPH_NAME), gc.TYPE_NAME.eq(cn.CONNECTION_TYPE_NAME))
            .leftJoin(ge).on(ge.GRAPH_NAME.eq(gc.GRAPH_NAME), ge.TYPE_NAME.eq(gc.EDGE_TYPE_NAME))
            .leftJoin(te).on(te.GRAPH_NAME.eq(ge.GRAPH_NAME), te.TYPE_NAME.eq(ge.ITEM_TYPE_NAME))
            .leftJoin(cc).on(cc.GRAPH_NAME.eq(f.GRAPH_NAME), cc.COORDINATE.eq(f.COORDINATE))
            .where(p.GRAPH_NAME.eq(graph), p.START.eq("ROOT"), p.KIND.in("SELECT", "LOOKUP")
                // A query root's routine reads rows; a mutation root's writes, which another emitter states,
                // and so does a query root's returning a payload, an object holding the keys its field re-reads.
                .or(p.KIND.eq("ROUTINE").and(r.SHAPE.isNull().or(r.SHAPE.ne("OBJECT")))
                    .and(exists(selectOne().from(GRAPHQL_ROOT_OPERATION).where(
                    GRAPHQL_ROOT_OPERATION.GRAPH_NAME.eq(f.GRAPH_NAME), GRAPHQL_ROOT_OPERATION.TYPE_NAME.eq(f.TYPE_NAME),
                    GRAPHQL_ROOT_OPERATION.OPERATION.eq("QUERY"))))))
            .orderBy(p.COORDINATE)
            .fetch();

        var defaults = new LinkedHashMap<String, DefaultOrder>();
        var orders = orders(store, defaults);
        var signatures = signatures(store);
        var lookups = lookups(store);
        var choices = choices(store);
        var maxPageSize = maxPageSize(store);
        var discriminated = DiscriminatedPageQuery.read(store);
        var admission = ReadAdmission.read(store);
        var facets = RootFacetsQuery.read(store);
        // What fills each query root routine's parameters, the routine write's own reader, and the graph's
        // node id decodes, read only where a routine argument decodes one.
        var routineArguments = RoutineArgumentQuery.read(store, producers.stream()
            .filter(row -> "ROUTINE".equals(row.value2())).map(row -> row.value1()).toList());
        Supplier<NodeIdDecodeQuery> nodeIdDecodes = memoized(() -> NodeIdDecodeQuery.read(store));
        // The types whose projection reads the session, which a root reading one hands its dsl.
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        var sessionTypes = java.util.Set.copyOf(store.dsl().select(ts.TYPE_NAME).from(ts)
            .where(ts.GRAPH_NAME.eq(graph)).fetch(ts.TYPE_NAME));
        var out = new LinkedHashMap<String, Result>();
        for (var row : producers) {
            if (Boolean.TRUE.equals(row.value19())) {
                out.put(row.value1(), new NodeFetcher(row.value1(), row.value4(), row.value5(),
                    "RECORD_LIST".equals(row.value3())));
                continue;
            }
            boolean connection = row.value11() != null;
            var at = new Producer(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(),
                connection ? row.value17() : row.value6(), row.value7(), row.value8(), row.value9());
            Reason reason = null;
            var told = discriminated.get(at.coordinate());
            boolean routineRead = "ROUTINE".equals(at.kind());
            if (Boolean.TRUE.equals(row.value10()) && told == null) {
                // A routine read's participants come of an interface or a union returned, which the
                // store defers as POLYMORPHIC_RETURN_UNSUPPORTED.
                if (routineRead) {
                    throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                        + at.coordinate() + " a routine read over participants told apart by their tables,"
                        + " which POLYMORPHIC_RETURN_UNSUPPORTED defers");
                }
                Integer pageSize = !connection ? null
                    : row.value18() != null ? row.value18() : ConnectionDefaults.defaultPageSize(maxPageSize);
                out.put(at.coordinate(), multiTable(store, at, pageSize, signatures));
                continue;
            }
            // Nor does a routine read reach participants a discriminator tells apart, of an interface
            // returned, deferred the same way.
            if (routineRead && told != null) {
                throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                    + at.coordinate() + " a routine read over participants a discriminator tells apart,"
                    + " which POLYMORPHIC_RETURN_UNSUPPORTED defers");
            }
            RoutineRead routine = routineRead ? routine(store, at, routineArguments, nodeIdDecodes) : null;
            if (routine != null && routine.reason() != null) reason = routine.reason();
            // A discriminated lookup would join its keys' rows on the shared table, which the store
            // refuses as LOOKUP_DISCRIMINATED_UNSUPPORTED.
            else if (told != null && "LOOKUP".equals(at.kind())) {
                throw new IllegalStateException("Graphitron generator bug (root lookup): the store states "
                    + at.coordinate() + " a lookup of participants a discriminator tells apart, which"
                    + " LOOKUP_DISCRIMINATED_UNSUPPORTED refuses");
            }
            // A routine read's rows are on the table its routine states, which a connection's producer
            // result, being the connection, does not name.
            else if (at.table() == null && !routineRead || at.returnType() == null
                || !(connection || routineRead || Boolean.TRUE.equals(row.value16()))
                || !(connection || "RECORD_LIST".equals(at.shape()) || "SINGLE_RECORD".equals(at.shape()))) {
                // A lookup returning a table type produces that table's records, a list or one; the
                // store refuses a lookup returning anything else.
                if ("LOOKUP".equals(at.kind()) && Boolean.TRUE.equals(row.value16())) {
                    throw new IllegalStateException("Graphitron generator bug (root lookup): the store states "
                        + at.coordinate() + " a lookup of " + at.returnType() + " producing " + at.shape()
                        + ", where a lookup of a table type produces a list of its records or one");
                }
                reason = Reason.NOT_ONE_TABLE;
            }
            // A read across a tenant's tables and global ones is held back, as is a scatter, and a
            // tenant's read the store states no connection for, which it refuses.
            else if ("ACROSS".equals(row.value12())) reason = Reason.TENANTED;
            else if ("SCATTER".equals(row.value20())) reason = Reason.TENANT_FAN_OUT;
            else if ("TENANT".equals(row.value12()) && row.value20() == null) reason = Reason.TENANTED;
            else if (Boolean.TRUE.equals(row.value13())) reason = Reason.PIVOT;
            // A lookup has no order of its own to hold it back: its list follows its keys, which the
            // store refuses it without.
            else if ("LOOKUP".equals(at.kind())) {
                if (!lookups.containsKey(at.coordinate())) {
                    throw new IllegalStateException("Graphitron generator bug (root lookup): the store states "
                        + at.coordinate() + " a lookup and no key of it, where a @lookupKey argument binding no"
                        + " key is refused as LOOKUP_KEY_UNBOUND");
                }
            }
            // A path key landing on no column is refused, SORT_KEY_COLUMN_OFF_PATH or
            // SORT_KEY_PATH_UNRESOLVED, so every key a root's order reads is stated whole.
            else if (Boolean.TRUE.equals(row.value15())) {
                throw new IllegalStateException("Graphitron generator bug (root order): the store states "
                    + at.coordinate() + " a sort key down a path landing on no column, which"
                    + " SORT_KEY_COLUMN_OFF_PATH or SORT_KEY_PATH_UNRESOLVED refuses");
            }
            else if (connection && !orders.containsKey(at.coordinate()) && !choices.containsKey(at.coordinate())) {
                reason = Reason.NO_ORDER;
            }
            if (reason != null) {
                out.put(at.coordinate(), notYet(at, reason));
                continue;
            }
            if ("TENANT".equals(row.value12()) && !"ROUTED".equals(row.value20())) {
                throw new IllegalStateException("Graphitron generator bug (root read scope): the store states "
                    + at.coordinate() + " reads a tenant's tables on a connection " + row.value20()
                    + ", which only a routed one may be");
            }
            // A routine read's rows are on the table its last step reaches, else on the routine's result.
            var table = routine != null ? routine.terminal() : tableRef(store, at.source(), at.schema(), at.table());
            boolean faceted = Boolean.TRUE.equals(row.value11());
            boolean lookup = "LOOKUP".equals(at.kind());
            if (lookup && table == null) {
                throw new IllegalStateException("Graphitron generator bug (root lookup): the store states "
                    + at.coordinate() + " a lookup of " + at.schema() + "." + at.table()
                    + ", a table with no generated class, which the lookup's keys are read against");
            }
            if (table == null) {
                out.put(at.coordinate(), notYet(at, Reason.NOT_ONE_TABLE));
                continue;
            }
            // A faceted connection's facets are stated wherever its facets are generated; the store
            // refuses every other faceted connection.
            var surfaced = faceted ? facets.get(at.coordinate()) : List.<RootFacetsQuery.Facet>of();
            if (surfaced == null || faceted && surfaced.isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (root read): the store states "
                    + at.coordinate() + " a connection filling facets and states it no facet it generates, where"
                    + " FACETED_CONNECTION_UNSUPPORTED refuses a faceted connection whose facets are not generated");
            }
            boolean list = connection || "RECORD_LIST".equals(at.shape());
            Integer pageSize = !connection ? null
                : row.value18() != null ? row.value18() : ConnectionDefaults.defaultPageSize(maxPageSize);
            var bound = routine != null ? routine.terminalBound() : at.schema() + "." + at.table();
            var signature = signatures.get(List.of(at.coordinate(), bound));
            // A root's condition method is stated on the table its field binds, which for a routine read
            // is the table its last step reaches, else the routine's result: the table its rows are read off.
            if (routine != null && signature == null && signatures.keySet().stream()
                    .anyMatch(k -> k.getFirst().equals(at.coordinate()))) {
                throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                    + at.coordinate() + " a condition method on a table other than " + bound
                    + ", the table its rows are read off, where a root's condition method is stated on the"
                    + " table its field binds");
            }
            var page = new PageValues(at.coordinate(), at.parentType(), at.fieldName(), at.returnType(), table,
                // A lookup has no order of its own: its list follows its keys.
                list && !lookup ? orders.getOrDefault(at.coordinate(), List.of()) : List.of(),
                list && !lookup ? defaults.get(at.coordinate()) : null,
                pageSize, told == null || !admission.get(at.coordinate()).admitted()
                    ? new PageValues.Projected(at.returnType(), sessionTypes.contains(at.returnType()))
                    : new PageValues.Participants(told),
                row.value20() == null ? null : ConnectionQuery.Outcome.valueOf(row.value20()), signature);
            out.put(at.coordinate(), new Emitted(page, list,
                lookup ? lookups.get(at.coordinate()) : List.of(),
                lookup ? null : choices.get(at.coordinate()),
                surfaced, routine == null ? null : routine.routine()));
        }
        return out;
    }

    /**
     * A root held back for {@code reason}. A query root's routine read is never held back: every
     * reason it could be is refused by a store defect or cannot arise from the facts the store holds,
     * so one reaching here is a generator bug, named with the reason.
     */
    private static NotYet notYet(Producer at, Reason reason) {
        if ("ROUTINE".equals(at.kind())) {
            throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                + at.coordinate() + " a routine read held back as " + reason + ", where every reason a query"
                + " root's routine read could be held back for is refused by a store defect or cannot arise");
        }
        return new NotYet(at.coordinate(), reason);
    }

    /**
     * A routine read as the store states it: the routine, the table its rows are read off and that
     * table's {@code schema.table}, or why it is held back.
     */
    private record RoutineRead(Routine routine, TableRef terminal, String terminalBound, Reason reason) {
        static RoutineRead held(Reason reason) {
            return new RoutineRead(null, null, null, reason);
        }
    }

    /**
     * The routine a query root's routine producer calls, read off the store: its call surface, what
     * fills each parameter and how, as {@code routineArguments} states it, each node id argument's
     * decode resolved against {@code nodeIdDecodes}, and the steps from its result on to the table the
     * rows are read off, each joining by the columns it pairs and the condition methods it states, a
     * step written as a condition alone pairing none.
     */
    private static RoutineRead routine(StoreHandle store, Producer at,
                                       Map<String, List<RoutineArgumentQuery.Argument>> routineArguments,
                                       Supplier<NodeIdDecodeQuery> nodeIdDecodes) {
        var graph = store.graphName();
        var pr = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        var sr = SQL_ROUTINE;
        var call = store.dsl()
            .select(pr.ROUTINE_SOURCE_NAME, pr.TABLE_SCHEMA, pr.ROUTINE_NAME, sr.ROUTINES_CLASS_FQN,
                sr.ROUTINES_METHOD_NAME)
            .from(pr)
            .join(sr).on(sr.SOURCE_NAME.eq(pr.ROUTINE_SOURCE_NAME), sr.TABLE_SCHEMA.eq(pr.TABLE_SCHEMA),
                sr.ROUTINE_NAME.eq(pr.ROUTINE_NAME))
            .where(pr.GRAPH_NAME.eq(graph), pr.COORDINATE.eq(at.coordinate()), sr.ROUTINES_CLASS_FQN.isNotNull())
            .fetchOne();
        if (call == null) {
            return RoutineRead.held(Reason.NOT_ONE_TABLE);
        }
        var result = tableRef(store, call.value1(), call.value2(), call.value3());
        if (result == null) {
            return RoutineRead.held(Reason.NOT_ONE_TABLE);
        }
        var arguments = routineArguments.getOrDefault(at.coordinate(), List.of());
        var decodes = new LinkedHashMap<String, NodeIdDecodeQuery.Decode>();
        for (var argument : arguments) {
            if (argument.decode().isPresent()) {
                decodes.put(argument.parameterName(),
                    RoutineArgumentQuery.decodeFor(nodeIdDecodes.get(), at.coordinate(), argument));
            }
        }
        // The steps on from the result, as the field's path states them toward the type it returns.
        var fieldCoordinate = at.parentType() + "." + at.fieldName();
        var hops = hops(store, fieldCoordinate, at.returnType(), result);
        if (hops == null) {
            return RoutineRead.held(Reason.NOT_ONE_TABLE);
        }
        var left = hops.isEmpty() ? result : hops.getLast().target();
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var last = store.dsl()
            .select(js.TO_SCHEMA, js.TO_TABLE)
            .from(js)
            .where(js.GRAPH_NAME.eq(graph), js.COORDINATE.eq(fieldCoordinate), js.TARGET_TYPE.eq(at.returnType()))
            .orderBy(js.POSITION.desc())
            .limit(1)
            .fetchOne();
        String bound = last == null ? call.value2() + "." + call.value3() : last.value1() + "." + last.value2();
        return new RoutineRead(new Routine(call.value4(), call.value5(), result, arguments, decodes, hops), left,
            bound, null);
    }

    /**
     * The steps of a routine read's path toward {@code targetType}, in order, each a {@link JoinHop} on
     * from the table the one before reaches, the first on from the routine's result {@code start}.
     * {@code null} where a step reaches a table the catalog has no class for.
     */
    private static List<JoinHop> hops(StoreHandle store, String coordinate, String targetType, TableRef start) {
        var graph = store.graphName();
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var sm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var steps = store.dsl()
            .select(js.POSITION, js.TO_SOURCE_NAME, js.TO_SCHEMA, js.TO_TABLE)
            .from(js)
            .where(js.GRAPH_NAME.eq(graph), js.COORDINATE.eq(coordinate), js.TARGET_TYPE.eq(targetType))
            .orderBy(js.POSITION)
            .fetch();
        var hops = new ArrayList<JoinHop>();
        var left = start;
        for (var step : steps) {
            var target = tableRef(store, step.value2(), step.value3(), step.value4());
            if (target == null) {
                return null;
            }
            var from = left;
            var pairs = store.dsl()
                .select(sc.FROM_COLUMN, sc.TO_COLUMN)
                .from(sc)
                .where(sc.GRAPH_NAME.eq(graph), sc.COORDINATE.eq(coordinate), sc.TARGET_TYPE.eq(targetType),
                    sc.POSITION.eq(step.value1()))
                .orderBy(sc.ORDINAL)
                .fetch(pair -> new Pair(columnOf(from, pair.value1()), columnOf(target, pair.value2())));
            if (pairs.stream().anyMatch(pair -> pair.from() == null || pair.to() == null)) {
                throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                    + coordinate + " a step to " + step.value3() + "." + step.value4()
                    + " pairing a column its table's generated class does not carry");
            }
            var methods = store.dsl()
                .select(sm.METHOD_CLASS_NAME, sm.METHOD_NAME)
                .from(sm)
                .where(sm.GRAPH_NAME.eq(graph), sm.COORDINATE.eq(coordinate), sm.TARGET_TYPE.eq(targetType),
                    sm.POSITION.eq(step.value1()))
                .orderBy(sm.METHOD_CLASS_NAME, sm.METHOD_NAME)
                .fetch(method -> new JoinMethod(method.value1(), method.value2()));
            if (pairs.isEmpty() && methods.isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (root routine read): the store states "
                    + coordinate + " a step to " + step.value3() + "." + step.value4()
                    + " joining by neither a column pair nor a condition");
            }
            hops.add(new JoinHop(target, pairs, methods));
            left = target;
        }
        return hops;
    }

    /** {@code read}'s value, read the first time it is asked for and kept. */
    private static <T> Supplier<T> memoized(Supplier<T> read) {
        var kept = new Object() {
            T value;
        };
        return () -> {
            if (kept.value == null) {
                kept.value = read.get();
            }
            return kept.value;
        };
    }

    /** The column of {@code table} of the given SQL name, {@code null} where it has none. */
    static ColumnRef columnOf(TableRef table, String sqlName) {
        return table.allColumns().stream().filter(c -> c.sqlName().equals(sqlName)).findFirst().orElse(null);
    }

    /**
     * A root over several tables, each participant's rows those of its own table: stated whole where it
     * is a list, a record or a connection, no node-id argument names a participant by the
     * id's type, and no participant's table carries the tenant column. {@code pageSize} is a
     * connection's page where the client asks for none, {@code null} for a list or a record.
     */
    private static Result multiTable(StoreHandle store, Producer at, Integer pageSize,
                                     Map<List<String>, Signature> signatures) {
        var graph = store.graphName();
        String coordinate = at.coordinate();
        boolean connection = pageSize != null;
        // A lookup over participants told apart by their tables has no one table for its keys, which
        // the store refuses as LOOKUP_KEY_ON_UNBOUND_TYPE.
        if ("LOOKUP".equals(at.kind())) {
            throw new IllegalStateException("Graphitron generator bug (root lookup): the store states "
                + coordinate + " a lookup over participants told apart by their tables, which"
                + " LOOKUP_KEY_ON_UNBOUND_TYPE refuses");
        }
        if (!(connection || "RECORD_LIST".equals(at.shape()) || "SINGLE_RECORD".equals(at.shape()))) {
            return new NotYet(coordinate, Reason.POLYMORPHIC);
        }
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var participants = store.dsl()
            .select(x.PARTICIPANT_TYPE, x.TABLE_SOURCE_NAME, x.TABLE_SCHEMA, x.TABLE_NAME)
            .from(x)
            .where(x.GRAPH_NAME.eq(graph), x.COORDINATE.eq(coordinate), x.RECOGNIZED_BY.eq("TABLE"))
            .orderBy(x.PARTICIPANT_TYPE)
            .fetch();
        var ok = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        if (store.dsl().fetchExists(selectOne().from(ok)
                .join(ch).on(ch.GRAPH_NAME.eq(ok.GRAPH_NAME), ch.COORDINATE.eq(ok.COORDINATE), ch.CHOICE.eq(ok.CHOICE))
                .where(ok.GRAPH_NAME.eq(graph), ok.COORDINATE.eq(coordinate), readChoice(ch), ok.KIND.ne("COLUMN")))) {
            throw new IllegalStateException("Graphitron generator bug (root order): the store states "
                + coordinate + " a sort key down a path over several tables' rows, which"
                + " SORT_KEY_ACROSS_PARTICIPANTS refuses");
        }
        var rsc = GRAPHITRON_OCCURRENCE_READ_SCOPE;
        if (store.dsl().fetchExists(rsc, rsc.GRAPH_NAME.eq(graph), rsc.COORDINATE.eq(coordinate),
                rsc.SCOPE.in("TENANT", "ACROSS"))) {
            return new NotYet(coordinate, Reason.TENANTED);
        }
        var branches = new ArrayList<Branch>();
        var byBound = new LinkedHashMap<String, Branch>();
        for (var participant : participants) {
            var table = tableRef(store, participant.value2(), participant.value3(), participant.value4());
            if (table == null) {
                return new NotYet(coordinate, Reason.NOT_ONE_TABLE);
            }
            String bound = participant.value3() + "." + participant.value4();
            var branch = new Branch(participant.value1(), table, signatures.get(List.of(coordinate, bound)));
            branches.add(branch);
            byBound.put(bound, branch);
        }
        if (branches.isEmpty()) {
            return new NotYet(coordinate, Reason.POLYMORPHIC);
        }
        var dispatches = dispatches(store, coordinate, byBound);
        if (dispatches == null) {
            return new NotYet(coordinate, Reason.NOT_ONE_TABLE);
        }
        return new MultiTable(coordinate, at.parentType(), at.fieldName(),
            connection || "RECORD_LIST".equals(at.shape()), branches, ordered(store, coordinate, byBound, connection),
            pageSize, dispatches);
    }

    /**
     * The node-id arguments of a root over several tables that its participants decode as more than one
     * node type, in the arguments' declared order, each participant's decode read off the id's key
     * columns at its table; an argument every participant decodes as one node type is a filter alone.
     * {@code null} where a participant's decode is not stated whole: no type id, or no table to read.
     */
    private static List<Dispatch> dispatches(StoreHandle store, String coordinate, Map<String, Branch> byBound) {
        var ni = GRAPHITRON_OCCURRENCE_NODE_ID;
        var oa = GRAPHITRON_OCCURRENCE;
        var ga = GRAPHITRON_ARGUMENT;
        var gn = GRAPHITRON_NODE;
        var c = SQL_COLUMN;
        record Read(String argument, boolean list, String bound, String nodeType, String typeId, String source,
                    String schema, String table, ColumnRef column) {}
        var reads = store.dsl()
            .select(ga.ARGUMENT_NAME, ga.LIST_DEPTH, ni.BOUND, ni.NODE_TYPE_NAME, gn.TYPE_ID, ni.TABLE_SOURCE_NAME,
                ni.TABLE_SCHEMA, ni.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(ni)
            .join(oa).on(oa.GRAPH_NAME.eq(ni.GRAPH_NAME), oa.COORDINATE.eq(ni.COORDINATE))
            .join(ga).on(ga.GRAPH_NAME.eq(oa.GRAPH_NAME), ga.COORDINATE.eq(oa.ELEMENT_COORDINATE))
            .join(c).on(c.SOURCE_NAME.eq(ni.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ni.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ni.TABLE_NAME), c.COLUMN_NAME.eq(ni.COLUMN_NAME))
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(ni.GRAPH_NAME), gn.TYPE_NAME.eq(ni.NODE_TYPE_NAME))
            .where(ni.GRAPH_NAME.eq(store.graphName()), oa.FIELD_COORDINATE.eq(coordinate),
                oa.ARGUMENT_COORDINATE.eq(oa.COORDINATE))
            .orderBy(ga.ORDINAL, ni.BOUND, ni.POSITION)
            .fetch(r -> new Read(r.value1(), r.value2() > 0, r.value3(), r.value4(), r.value5(), r.value6(),
                r.value7(), r.value8(), new ColumnRef(r.value9(), r.value10(), r.value11(), r.value12())));
        var byArgument = new LinkedHashMap<String, List<Read>>();
        reads.forEach(read -> byArgument.computeIfAbsent(read.argument(), k -> new ArrayList<>()).add(read));
        var out = new ArrayList<Dispatch>();
        for (var argument : byArgument.values()) {
            // The participants told apart by the id's type: more than one node type among them.
            if (argument.stream().filter(read -> byBound.containsKey(read.bound())).map(Read::nodeType).distinct()
                    .count() < 2) {
                continue;
            }
            var byParticipant = new LinkedHashMap<String, NodeDecode>();
            for (var entry : byBound.entrySet()) {
                var keys = argument.stream().filter(read -> read.bound().equals(entry.getKey())).toList();
                if (keys.isEmpty()) {
                    continue;
                }
                var first = keys.getFirst();
                var table = tableRef(store, first.source(), first.schema(), first.table());
                if (first.typeId() == null || table == null) {
                    return null;
                }
                byParticipant.put(entry.getValue().typeName(), new NodeDecode(first.nodeType(), first.typeId(), table,
                    keys.stream().map(Read::column).toList()));
            }
            out.add(new Dispatch(argument.getFirst().argument(), argument.getFirst().list(), byParticipant));
        }
        return out;
    }

    /**
     * How a root over several tables orders its rows, read off its orders per participant table:
     * {@code null} where its one order is each table's own key ascending, no argument chooses another,
     * and it is no connection, whose cursor encodes the order it reads. An order whose keys are each table's own primary key, in one direction, reads the keys;
     * any other its keys by position, which line up across the tables, {@code ORDER_POSITIONS_DISAGREE}
     * refusing an order whose do not.
     */
    private static Ordered ordered(StoreHandle store, String coordinate, Map<String, Branch> typeByBound,
                                   boolean connection) {
        var graph = store.graphName();
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var k = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var kc = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        var ev = GRAPHITRON_ENUM_VALUE;
        var c = SQL_COLUMN;
        var rows = store.dsl()
            .select(ch.CHOICE, ch.KIND, ev.VALUE_NAME, bt.BOUND, k.POSITION, k.DIRECTION, k.COLLATION,
                c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, c.NULLABLE,
                field(ch.CHOICE.eq(o.DEFAULT_CHOICE)), o.DEFAULT_DIRECTION)
            .from(ch)
            .join(o).on(o.GRAPH_NAME.eq(ch.GRAPH_NAME), o.COORDINATE.eq(ch.COORDINATE))
            .join(bt).on(bt.GRAPH_NAME.eq(ch.GRAPH_NAME), bt.COORDINATE.eq(ch.COORDINATE))
            .leftJoin(ev).on(ev.GRAPH_NAME.eq(ch.GRAPH_NAME), ev.COORDINATE.eq(ch.CHOICE), ch.KIND.eq("ENUM_VALUE"))
            .leftJoin(k).on(k.GRAPH_NAME.eq(ch.GRAPH_NAME), k.COORDINATE.eq(ch.COORDINATE), k.CHOICE.eq(ch.CHOICE),
                k.BOUND.eq(bt.BOUND))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.COORDINATE.eq(k.COORDINATE), kc.CHOICE.eq(k.CHOICE),
                kc.BOUND.eq(k.BOUND), kc.POSITION.eq(k.POSITION))
            .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(ch.GRAPH_NAME.eq(graph), ch.COORDINATE.eq(coordinate), readChoice(ch))
            .orderBy(ev.ORDINAL.nullsFirst(), ch.CHOICE, bt.BOUND, k.POSITION)
            .fetch(r -> new SortRow(r.value1(), r.value2(), r.value3(), r.value4(),
                r.value8() == null ? null : new Key(new ColumnRef(r.value8(), r.value9(), r.value10(), r.value11()),
                    Boolean.TRUE.equals(r.value12()), r.value6(), r.value7()),
                Boolean.TRUE.equals(r.value13()), "DESC".equals(r.value14())));
        // Each order, by its choice, the enum's values in the enum's order, its keys by bound.
        var byChoice = new LinkedHashMap<String, LinkedHashMap<String, List<Key>>>();
        var kindOf = new LinkedHashMap<String, SortRow>();
        for (var row : rows) {
            kindOf.putIfAbsent(row.choice(), row);
            var byBound = byChoice.computeIfAbsent(row.choice(), x -> new LinkedHashMap<>());
            var keys = byBound.computeIfAbsent(row.bound(), x -> new ArrayList<>());
            if (row.key() != null) {
                keys.add(row.key());
            }
        }
        Order base = null;
        var named = new ArrayList<Order>();
        for (var entry : byChoice.entrySet()) {
            var head = kindOf.get(entry.getKey());
            if ("ENUM_VALUE".equals(head.kind())) {
                named.add(order(coordinate, head.valueName(), entry.getValue(), typeByBound));
            }
            if (head.isDefault()) {
                var byBound = new LinkedHashMap<String, List<Key>>();
                entry.getValue().forEach((bound, keys) -> byBound.put(bound, directed(keys, head.descending())));
                base = order(coordinate, null, byBound, typeByBound);
            }
        }
        if (base == null) {
            base = new Order(null, "ASC", List.of());
        }
        var argument = orderArgument(store, coordinate);
        if (argument == null && "ASC".equals(base.keyDirection()) && !connection) {
            return null;
        }
        return new Ordered(argument, base, argument == null ? List.of() : named);
    }

    /**
     * One stored order row of a root over several tables: its choice, kind and enum value, its table, one
     * key, and whether the choice is the default and read descending as such.
     */
    private record SortRow(String choice, String kind, String valueName, String bound, Key key, boolean isDefault,
                           boolean descending) {}

    /**
     * The default's keys as it is read: its written directions, each turned where the default is read
     * descending, as a request asking for it descending turns them.
     */
    private static List<Key> directed(List<Key> keys, boolean descending) {
        if (!descending) {
            return keys;
        }
        return keys.stream().map(key -> new Key(key.column(), key.nullable(),
            "DESC".equals(key.direction()) ? "ASC" : "DESC", key.collation(), key.derived())).toList();
    }

    /**
     * The choices a root reads: each value its {@code @orderBy} argument's sort enum offers, and its
     * default, the one it is read in where the client picks none.
     */
    private static org.jooq.Condition readChoice(GraphitronOccurrenceOrderingChoice ch) {
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        return ch.KIND.eq("ENUM_VALUE").or(exists(selectOne().from(o).where(o.GRAPH_NAME.eq(ch.GRAPH_NAME),
            o.COORDINATE.eq(ch.COORDINATE), o.DEFAULT_CHOICE.eq(ch.CHOICE))));
    }

    /** One order over several tables from its keys by bound: on every table's own key, or by position. */
    private static Order order(String coordinate, String name, Map<String, List<Key>> byBound,
                               Map<String, Branch> typeByBound) {
        String keyDirection = null;
        boolean onKeys = true;
        for (var entry : byBound.entrySet()) {
            var keys = entry.getValue();
            var primaryKey = typeByBound.get(entry.getKey()).table().primaryKeyColumns();
            if (keys.size() != primaryKey.size()) {
                onKeys = false;
            }
            for (int i = 0; onKeys && i < keys.size(); i++) {
                var key = keys.get(i);
                if (!key.column().sqlName().equalsIgnoreCase(primaryKey.get(i).sqlName())
                        || keyDirection != null && !keyDirection.equals(key.direction())) {
                    onKeys = false;
                }
                keyDirection = key.direction();
            }
        }
        if (onKeys) {
            return new Order(name, keyDirection == null ? "ASC" : keyDirection, List.of());
        }
        int arity = byBound.values().iterator().next().size();
        if (byBound.values().stream().anyMatch(keys -> keys.size() != arity)) {
            throw new IllegalStateException("Graphitron generator bug (root order across participants): order "
                + (name == null ? "default" : name) + " of " + coordinate + " has keys differing in number"
                + " across its tables, which ORDER_POSITIONS_DISAGREE refuses before generation");
        }
        var positions = new ArrayList<Position>();
        for (int i = 0; i < arity; i++) {
            var keyByType = new LinkedHashMap<String, Key>();
            Key first = null;
            for (var entry : byBound.entrySet()) {
                var key = entry.getValue().get(i);
                keyByType.put(typeByBound.get(entry.getKey()).typeName(), key);
                if (first == null) {
                    first = key;
                }
            }
            positions.add(new Position(keyByType, first.direction(), first.collation()));
        }
        return new Order(name, null, positions);
    }

    /** The {@code @orderBy} argument a root over several tables offers its orders by, {@code null} where it has none. */
    private static OrderArgument orderArgument(StoreHandle store, String coordinate) {
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var ga = GRAPHITRON_ARGUMENT;
        var oi = GRAPHITRON_ORDER_INPUT;
        return store.dsl()
            .select(ao.NAME, ga.NAMED_TYPE, ga.NON_NULL, oi.SORT_FIELD_NAME, oi.DIRECTION_FIELD_NAME)
            .from(o)
            .join(ao).on(ao.GRAPH_NAME.eq(o.GRAPH_NAME), ao.COORDINATE.eq(o.ARGUMENT_COORDINATE))
            .join(ga).on(ga.GRAPH_NAME.eq(ao.GRAPH_NAME), ga.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .join(oi).on(oi.GRAPH_NAME.eq(ga.GRAPH_NAME), oi.TYPE_NAME.eq(ga.NAMED_TYPE))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.eq(coordinate), offersChoice(o))
            .fetchOne(r -> new OrderArgument(r.value1(), r.value2(), Boolean.TRUE.equals(r.value3()), r.value4(),
                r.value5()));
    }

    /**
     * Each root list's {@code @orderBy} argument: the argument and its order input's fields, and each
     * choice's keys in sequence, then the row-key columns the store completes it with.
     */
    private static Map<String, Choice> choices(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var ga = GRAPHITRON_ARGUMENT;
        var oi = GRAPHITRON_ORDER_INPUT;
        var ev = GRAPHITRON_ENUM_VALUE;
        var k = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var kc = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        var sc = GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
        var c = SQL_COLUMN;
        record Head(String argument, String inputType, boolean nonNull, String sortField, String directionField) {}
        var heads = new LinkedHashMap<String, Head>();
        var keys = new LinkedHashMap<String, Map<String, List<Key>>>();
        // The argument, read whether or not its choices sort by columns: a choice with a path key
        // still takes one order, and the sort-key check holds it back.
        store.dsl()
            .select(o.COORDINATE, ao.NAME, ga.NAMED_TYPE, ga.NON_NULL, oi.SORT_FIELD_NAME, oi.DIRECTION_FIELD_NAME)
            .from(o)
            .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
            .join(ao).on(ao.GRAPH_NAME.eq(o.GRAPH_NAME), ao.COORDINATE.eq(o.ARGUMENT_COORDINATE))
            .join(ga).on(ga.GRAPH_NAME.eq(ao.GRAPH_NAME), ga.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .join(oi).on(oi.GRAPH_NAME.eq(ga.GRAPH_NAME), oi.TYPE_NAME.eq(ga.NAMED_TYPE))
            .where(o.GRAPH_NAME.eq(store.graphName()), offersChoice(o))
            .orderBy(o.COORDINATE)
            .forEach(row -> heads.putIfAbsent(row.value1(), new Head(row.value2(), row.value3(),
                Boolean.TRUE.equals(row.value4()), row.value5(), row.value6())));
        var hops = sortKeyHops(store);
        store.dsl()
            .select(ch.COORDINATE, ev.VALUE_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                c.NULLABLE, k.DIRECTION, k.COLLATION, k.KIND, k.CHOICE, k.BOUND, k.POSITION)
            .from(ch)
            .join(p).on(p.GRAPH_NAME.eq(ch.GRAPH_NAME), p.COORDINATE.eq(ch.COORDINATE), p.START.eq("ROOT"))
            .join(ev).on(ev.GRAPH_NAME.eq(ch.GRAPH_NAME), ev.COORDINATE.eq(ch.CHOICE))
            .join(k).on(k.GRAPH_NAME.eq(ch.GRAPH_NAME), k.COORDINATE.eq(ch.COORDINATE), k.CHOICE.eq(ch.CHOICE))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.COORDINATE.eq(k.COORDINATE), kc.CHOICE.eq(k.CHOICE),
                kc.BOUND.eq(k.BOUND), kc.POSITION.eq(k.POSITION))
            .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(ch.GRAPH_NAME.eq(store.graphName()), ch.KIND.eq("ENUM_VALUE"))
            .orderBy(ch.COORDINATE, ev.ORDINAL, k.POSITION, k.BOUND)
            .forEach(row -> keys.computeIfAbsent(row.value1(), x -> new LinkedHashMap<>())
                .computeIfAbsent(row.value2(), x -> new ArrayList<>())
                .add(keyOf(row.value3() == null ? null : new ColumnRef(row.value3(), row.value4(), row.value5(),
                        row.value6()), Boolean.TRUE.equals(row.value7()), row.value8(), row.value9(), row.value10(),
                    List.of(row.value1(), row.value11(), row.value12(), row.value13()), hops)));
        store.dsl()
            .select(ch.COORDINATE, ev.VALUE_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                sc.DIRECTION)
            .from(ch)
            .join(sc).on(sc.GRAPH_NAME.eq(ch.GRAPH_NAME), sc.COORDINATE.eq(ch.COORDINATE), sc.CHOICE.eq(ch.CHOICE))
            .join(ev).on(ev.GRAPH_NAME.eq(ch.GRAPH_NAME), ev.COORDINATE.eq(ch.CHOICE))
            .join(c).on(c.SOURCE_NAME.eq(sc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(sc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(sc.TABLE_NAME), c.COLUMN_NAME.eq(sc.COLUMN_NAME))
            .where(ch.GRAPH_NAME.eq(store.graphName()), ch.KIND.eq("ENUM_VALUE"),
                oneTable(sc.GRAPH_NAME, sc.COORDINATE, sc.BOUND))
            .orderBy(ch.COORDINATE, ev.ORDINAL, sc.POSITION)
            .forEach(row -> {
                var byValue = keys.get(row.value1());
                if (byValue != null && byValue.containsKey(row.value2())) {
                    byValue.get(row.value2()).add(new Key(new ColumnRef(row.value3(), row.value4(), row.value5(),
                        row.value6()), false, row.value7(), null));
                }
            });
        var out = new LinkedHashMap<String, Choice>();
        heads.forEach((coordinate, head) -> out.put(coordinate, new Choice(head.argument(), head.inputType(),
            head.nonNull(), head.sortField(), head.directionField(), keys.getOrDefault(coordinate, Map.of()))));
        return out;
    }

    /** The largest page the graph's build lets a connection serve, where it set one. */
    private static java.util.OptionalInt maxPageSize(StoreHandle store) {
        var m = STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
        var max = store.dsl().select(m.MAX_PAGE_SIZE).from(m).where(m.GRAPH_NAME.eq(store.graphName()))
            .fetchOne(m.MAX_PAGE_SIZE);
        return max == null ? java.util.OptionalInt.empty() : java.util.OptionalInt.of(max);
    }

    /**
     * Each root lookup's keys, an argument at a time in declaration order: a scalar {@code @lookupKey}
     * argument binding a column of the field's own table, an input object whose key fields each bind
     * one or are a node id decoded to its node's key columns and landing on the field's table, or a
     * node id decoded to its node's key columns there. Every key is stated whole: the store refuses a
     * lookup with a key it cannot state, so one it states in part is a generator bug.
     */
    static Map<String, List<LookupArg>> lookups(StoreHandle store) {
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var ko = GRAPHITRON_OCCURRENCE.as("ko");
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var a = GRAPHITRON_ARGUMENT;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var cv = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        var c = SQL_COLUMN;
        var decodes = lookupDecodes(store);
        var keys = new LinkedHashMap<String, List<LookupArg>>();
        store.dsl()
            .select(lk.COORDINATE, lk.KEY_KIND, lk.FIELD_ORDINAL, field(lk.KEY_BOUND.eq(lk.BOUND)), a.ARGUMENT_NAME,
                a.IS_LIST, ko.NAME, lk.KEY_COORDINATE, cv.CONVERSION, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE,
                c.DATABASE_TYPE)
            .from(lk)
            .join(p).on(p.GRAPH_NAME.eq(lk.GRAPH_NAME), p.COORDINATE.eq(lk.COORDINATE), p.START.eq("ROOT"))
            .join(ko).on(ko.GRAPH_NAME.eq(lk.GRAPH_NAME), ko.COORDINATE.eq(lk.KEY_COORDINATE))
            .join(ao).on(ao.GRAPH_NAME.eq(ko.GRAPH_NAME), ao.COORDINATE.eq(ko.ARGUMENT_COORDINATE))
            .join(a).on(a.GRAPH_NAME.eq(ao.GRAPH_NAME), a.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .leftJoin(oc).on(oc.GRAPH_NAME.eq(lk.GRAPH_NAME), oc.COORDINATE.eq(lk.KEY_COORDINATE),
                oc.BOUND.eq(lk.KEY_BOUND), lk.KEY_KIND.eq("COLUMN"))
            .leftJoin(cv).on(cv.GRAPH_NAME.eq(oc.GRAPH_NAME), cv.COORDINATE.eq(oc.COORDINATE), cv.BOUND.eq(oc.BOUND))
            .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .where(lk.GRAPH_NAME.eq(store.graphName()))
            .orderBy(lk.COORDINATE, lk.ARGUMENT_ORDINAL, lk.FIELD_ORDINAL)
            .forEach(row -> {
                String coordinate = row.value1();
                boolean field = row.value3() != -1;
                boolean nodeId = "NODE_ID".equals(row.value2());
                // An input object's node id lands on the field's table through the columns its decode
                // states, wherever its node is; every other key binds a column of the field's own table.
                if (!(nodeId && field) && !Boolean.TRUE.equals(row.value4())) {
                    throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                        + row.value8() + " a key of " + coordinate + " bound off the lookup's table, which the"
                        + " lookup key rule admits only for an input object's node id; the two have drifted");
                }
                var args = keys.computeIfAbsent(coordinate, k -> new ArrayList<>());
                String argument = row.value5();
                boolean list = Boolean.TRUE.equals(row.value6());
                FieldKey key;
                if (nodeId) {
                    var decode = decodes.get(List.of(coordinate, row.value8()));
                    if (decode == null) {
                        throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                            + row.value8() + " a node id key of " + coordinate + " and no decode of it, which a node"
                            + " with a type id on a table with a generated class has");
                    }
                    if (!field) {
                        args.add(new LookupArg.NodeId(argument, list, decode.decode()));
                        return;
                    }
                    key = new FieldKey.NodeId(row.value7(), decode.decode(), decode.targetColumns());
                } else {
                    if (row.value10() == null || row.value9() == null) {
                        throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                            + row.value8() + " a column key of " + coordinate + " and no conversion of its"
                            + " value onto the column");
                    }
                    var column = new ColumnRef(row.value10(), row.value11(), row.value12(), row.value13());
                    if (!field) {
                        args.add(new LookupArg.Scalar(argument, list, column, row.value9()));
                        return;
                    }
                    key = new FieldKey.Column(row.value7(), column, row.value9());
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

    /** How a root lookup's node-id key decodes, and per key position the lookup's column it lands on. */
    private record KeyDecode(NodeDecode decode, List<ColumnRef> targetColumns) {}

    /**
     * How each root lookup's node-id key decodes, by the lookup and the key's occurrence, an argument
     * or an input object's field: the node type, its type id, the table and its key columns in order,
     * and per position the column of the lookup's table the value lands on. That is the key column
     * itself where the node is on the lookup's table, and otherwise the column
     * {@code graphitron_occurrence_node_id_carried} carries it back to, which the lookup key rule
     * states for every position of such a key. A node with no type id or a table with no generated
     * class decodes to nothing here.
     */
    private static Map<List<String>, KeyDecode> lookupDecodes(StoreHandle store) {
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var t = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var ni = GRAPHITRON_OCCURRENCE_NODE_ID;
        var cr = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
        var gn = GRAPHITRON_NODE;
        var c = SQL_COLUMN;
        var cc = SQL_COLUMN.as("cc");
        record Read(String nodeType, String typeId, String source, String schema, String table, boolean own,
                    ColumnRef column, ColumnRef carried) {}
        var byKey = new LinkedHashMap<List<String>, List<Read>>();
        store.dsl()
            .select(lk.COORDINATE, lk.KEY_COORDINATE, ni.NODE_TYPE_NAME, gn.TYPE_ID, ni.TABLE_SOURCE_NAME,
                ni.TABLE_SCHEMA, ni.TABLE_NAME, field(lk.KEY_BOUND.eq(lk.BOUND)), c.COLUMN_NAME, c.JOOQ_NAME,
                c.BINDING_TYPE, c.DATABASE_TYPE, cc.COLUMN_NAME, cc.JOOQ_NAME, cc.BINDING_TYPE, cc.DATABASE_TYPE)
            .from(lk)
            .join(p).on(p.GRAPH_NAME.eq(lk.GRAPH_NAME), p.COORDINATE.eq(lk.COORDINATE), p.START.eq("ROOT"))
            .join(t).on(t.GRAPH_NAME.eq(lk.GRAPH_NAME), t.COORDINATE.eq(lk.COORDINATE), t.BOUND.eq(lk.BOUND))
            .join(ni).on(ni.GRAPH_NAME.eq(lk.GRAPH_NAME), ni.COORDINATE.eq(lk.KEY_COORDINATE),
                ni.BOUND.eq(lk.KEY_BOUND))
            .join(c).on(c.SOURCE_NAME.eq(ni.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ni.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ni.TABLE_NAME), c.COLUMN_NAME.eq(ni.COLUMN_NAME))
            .leftJoin(cr).on(cr.GRAPH_NAME.eq(ni.GRAPH_NAME), cr.COORDINATE.eq(ni.COORDINATE),
                cr.BOUND.eq(ni.BOUND), cr.POSITION.eq(ni.POSITION), cr.TABLE_SOURCE_NAME.eq(t.TABLE_SOURCE_NAME),
                cr.TABLE_SCHEMA.eq(t.TABLE_SCHEMA), cr.TABLE_NAME.eq(t.TABLE_NAME))
            .leftJoin(cc).on(cc.SOURCE_NAME.eq(cr.TABLE_SOURCE_NAME), cc.TABLE_SCHEMA.eq(cr.TABLE_SCHEMA),
                cc.TABLE_NAME.eq(cr.TABLE_NAME), cc.COLUMN_NAME.eq(cr.COLUMN_NAME))
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(ni.GRAPH_NAME), gn.TYPE_NAME.eq(ni.NODE_TYPE_NAME))
            .where(lk.GRAPH_NAME.eq(store.graphName()), lk.KEY_KIND.eq("NODE_ID"))
            .orderBy(lk.COORDINATE, lk.KEY_COORDINATE, ni.POSITION)
            .forEach(r -> byKey.computeIfAbsent(List.of(r.value1(), r.value2()), k -> new ArrayList<>())
                .add(new Read(r.value3(), r.value4(), r.value5(), r.value6(), r.value7(),
                    Boolean.TRUE.equals(r.value8()), new ColumnRef(r.value9(), r.value10(), r.value11(), r.value12()),
                    r.value13() == null ? null : new ColumnRef(r.value13(), r.value14(), r.value15(), r.value16()))));
        var out = new LinkedHashMap<List<String>, KeyDecode>();
        byKey.forEach((key, reads) -> {
            var targets = new ArrayList<ColumnRef>();
            for (var read : reads) {
                var target = read.own() ? read.column() : read.carried();
                if (target == null) {
                    throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                        + key.get(1) + " a key of " + key.get(0) + " on " + read.schema() + "." + read.table()
                        + " and carries key column " + read.column().sqlName() + " back to no column of the "
                        + "lookup's table, which the lookup key rule admits no key without; the two have drifted");
                }
                targets.add(target);
            }
            var first = reads.getFirst();
            var table = tableRef(store, first.source(), first.schema(), first.table());
            if (first.typeId() != null && table != null) {
                out.put(key, new KeyDecode(new NodeDecode(first.nodeType(), first.typeId(), table,
                    reads.stream().map(Read::column).toList()), targets));
            }
        });
        return out;
    }

    /**
     * The occurrence reads one table: a read over several appends each participant's whole primary key
     * instead of its order's completion.
     */
    private static org.jooq.Condition oneTable(Field<String> graph, Field<String> coordinate, Field<String> bound) {
        var other = GRAPHITRON_OCCURRENCE_BINDING_TABLE.as("other_bound");
        return notExists(selectOne().from(other).where(other.GRAPH_NAME.eq(graph),
            other.COORDINATE.eq(coordinate), other.BOUND.ne(bound)));
    }

    /** The occurrence's {@code @orderBy} argument offers a choice: a value of its sort enum the store reads as one. */
    private static org.jooq.Condition offersChoice(GraphitronOccurrenceOrdering o) {
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        return o.ARGUMENT_COORDINATE.isNotNull().and(exists(selectOne().from(ch).where(
            ch.GRAPH_NAME.eq(o.GRAPH_NAME), ch.COORDINATE.eq(o.COORDINATE), ch.KIND.eq("ENUM_VALUE"))));
    }

    /**
     * One key of a root's order: a column of the list's own table, or a column down a path, read off
     * the store's rows for the key at its occurrence, choice and position. A path key is nullable
     * whatever it reads, a parent with no related row sorting on null.
     */
    private static Key keyOf(ColumnRef column, boolean nullable, String direction, String collation, String kind,
                             List<Object> at, Map<List<Object>, List<Hop>> hops) {
        return "PATH".equals(kind)
            ? new Key(column, true, direction, collation, new Derived.Path(hops.getOrDefault(at, List.of())))
            : new Key(column, nullable, direction, collation);
    }

    /**
     * Each root's path keys' hops, by occurrence, choice, table and position, in hop order: the table
     * each leaves and the one it reaches, the foreign key it rides as the catalog names it or, from a
     * function's result, none, and its column pairs from the side it leaves to the side it reaches, as
     * the store pairs them.
     */
    private static Map<List<Object>, List<Hop>> sortKeyHops(StoreHandle store) {
        var h = GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP;
        var hk = GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_KEY;
        var hp = GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_PAIR;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var k = SQL_CONSTRAINT;
        var s = SQL_SCHEMA;
        var fcol = SQL_COLUMN.as("fcol");
        var tcol = SQL_COLUMN.as("tcol");
        var out = new LinkedHashMap<List<Object>, List<Hop>>();
        var rows = store.dsl()
            .select(h.COORDINATE, h.CHOICE, h.POSITION, h.HOP, h.FROM_SOURCE_NAME, h.FROM_SCHEMA, h.FROM_TABLE,
                h.TO_SOURCE_NAME, h.TO_SCHEMA, h.TO_TABLE, k.JOOQ_NAME, s.KEYS_CLASS_FQN, h.BOUND, hk.CONSTRAINT_NAME,
                h.KIND)
            .from(h)
            .leftJoin(hk).on(hk.GRAPH_NAME.eq(h.GRAPH_NAME), hk.COORDINATE.eq(h.COORDINATE), hk.CHOICE.eq(h.CHOICE),
                hk.BOUND.eq(h.BOUND), hk.POSITION.eq(h.POSITION), hk.HOP.eq(h.HOP))
            .join(p).on(p.GRAPH_NAME.eq(h.GRAPH_NAME), p.COORDINATE.eq(h.COORDINATE), p.START.eq("ROOT"))
            .leftJoin(k).on(k.SOURCE_NAME.eq(hk.CONSTRAINT_SOURCE_NAME), k.TABLE_SCHEMA.eq(hk.CONSTRAINT_SCHEMA),
                k.TABLE_NAME.eq(hk.CONSTRAINT_TABLE), k.CONSTRAINT_NAME.eq(hk.CONSTRAINT_NAME))
            .leftJoin(s).on(s.SOURCE_NAME.eq(k.SOURCE_NAME), s.TABLE_SCHEMA.eq(k.TABLE_SCHEMA))
            .where(h.GRAPH_NAME.eq(store.graphName()))
            .orderBy(h.COORDINATE, h.CHOICE, h.BOUND, h.POSITION, h.HOP)
            .fetch();
        for (var row : rows) {
            var pairs = store.dsl()
                .select(fcol.COLUMN_NAME, fcol.JOOQ_NAME, fcol.BINDING_TYPE, fcol.DATABASE_TYPE,
                    tcol.COLUMN_NAME, tcol.JOOQ_NAME, tcol.BINDING_TYPE, tcol.DATABASE_TYPE)
                .from(hp)
                .join(fcol).on(fcol.SOURCE_NAME.eq(hp.FROM_SOURCE_NAME), fcol.TABLE_SCHEMA.eq(hp.FROM_SCHEMA),
                    fcol.TABLE_NAME.eq(hp.FROM_TABLE), fcol.COLUMN_NAME.eq(hp.FROM_COLUMN))
                .join(tcol).on(tcol.SOURCE_NAME.eq(hp.TO_SOURCE_NAME), tcol.TABLE_SCHEMA.eq(hp.TO_SCHEMA),
                    tcol.TABLE_NAME.eq(hp.TO_TABLE), tcol.COLUMN_NAME.eq(hp.TO_COLUMN))
                .where(hp.GRAPH_NAME.eq(store.graphName()), hp.COORDINATE.eq(row.value1()), hp.CHOICE.eq(row.value2()),
                    hp.BOUND.eq(row.value13()), hp.POSITION.eq(row.value3()), hp.HOP.eq(row.value4()))
                .orderBy(hp.ORDINAL)
                .fetch(r -> new Pair(new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                    new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8())));
            var origin = tableRef(store, row.value5(), row.value6(), row.value7());
            var target = tableRef(store, row.value8(), row.value9(), row.value10());
            Hop hop = switch (row.value15()) {
                case "KEY" -> new Hop.KeyHop(origin, target, new ForeignKeyRef(row.value14(), row.value12(), row.value11()),
                    pairs);
                case "MATCHED" -> new Hop.MatchedHop(origin, target, pairs);
                default -> throw new IllegalStateException("Graphitron generator bug (root order): the store states "
                    + row.value1() + " a sort key hop of kind " + row.value15() + ", where a hop is KEY or MATCHED");
            };
            out.computeIfAbsent(List.of(row.value1(), row.value2(), row.value13(), row.value3()), x -> new ArrayList<>())
                .add(hop);
        }
        return out;
    }

    /**
     * Each root list's default order, the choice it is read in where the client picks none: its written
     * keys in sequence, then the row-key columns the store completes it with, each turned where the
     * default is read descending. A completing column identifies the row, so it sorts no nulls apart.
     * Into {@code defaults} goes each root's default order by its choice, as {@link OrderMethodQuery}
     * names its method.
     */
    private static Map<String, List<Key>> orders(StoreHandle store, Map<String, DefaultOrder> defaults) {
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var k = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var kc = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        var sc = GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var c = SQL_COLUMN;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var out = new LinkedHashMap<String, List<Key>>();
        var descending = new java.util.HashSet<String>();
        var hops = sortKeyHops(store);
        // A root over participants a discriminator tells apart reads a page of the table they share,
        // so its order is that table's, and not the order of a participant's table of its own, which
        // the root binds for its lookup.
        var op = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var notOwnTable = notExists(selectOne().from(op).where(op.GRAPH_NAME.eq(bt.GRAPH_NAME),
            op.COORDINATE.eq(bt.COORDINATE), op.RECOGNIZED_BY.eq("DISCRIMINATOR"),
            op.TABLE_SOURCE_NAME.eq(bt.TABLE_SOURCE_NAME), op.TABLE_SCHEMA.eq(bt.TABLE_SCHEMA),
            op.TABLE_NAME.eq(bt.TABLE_NAME), op.TABLE_NAME.ne(op.BASE_NAME)));
        store.dsl()
            .select(o.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, c.NULLABLE,
                k.DIRECTION, k.COLLATION, k.KIND, k.CHOICE, k.BOUND, k.POSITION, bt.TABLE_SOURCE_NAME,
                bt.TABLE_SCHEMA, bt.TABLE_NAME, o.DEFAULT_DIRECTION)
            .from(o)
            .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
            .join(ch).on(ch.GRAPH_NAME.eq(o.GRAPH_NAME), ch.COORDINATE.eq(o.COORDINATE), ch.CHOICE.eq(o.DEFAULT_CHOICE))
            .join(k).on(k.GRAPH_NAME.eq(ch.GRAPH_NAME), k.COORDINATE.eq(ch.COORDINATE), k.CHOICE.eq(ch.CHOICE))
            .join(bt).on(bt.GRAPH_NAME.eq(k.GRAPH_NAME), bt.COORDINATE.eq(k.COORDINATE), bt.BOUND.eq(k.BOUND))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.COORDINATE.eq(k.COORDINATE), kc.CHOICE.eq(k.CHOICE),
                kc.BOUND.eq(k.BOUND), kc.POSITION.eq(k.POSITION))
            .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), notOwnTable)
            .orderBy(o.COORDINATE, k.POSITION, k.BOUND)
            .forEach(row -> {
                out.computeIfAbsent(row.value1(), x -> new ArrayList<>()).add(keyOf(
                    row.value2() == null ? null : new ColumnRef(row.value2(), row.value3(), row.value4(), row.value5()),
                    Boolean.TRUE.equals(row.value6()), row.value7(), row.value8(), row.value9(),
                    List.of(row.value1(), row.value10(), row.value11(), row.value12()), hops));
                if ("DESC".equals(row.value16())) {
                    descending.add(row.value1());
                }
                if (!defaults.containsKey(row.value1())) {
                    var table = tableRef(store, row.value13(), row.value14(), row.value15());
                    if (table != null) {
                        defaults.put(row.value1(), new DefaultOrder(row.value10(), table));
                    }
                }
            });
        store.dsl()
            .select(o.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, sc.DIRECTION)
            .from(o)
            .join(sc).on(sc.GRAPH_NAME.eq(o.GRAPH_NAME), sc.COORDINATE.eq(o.COORDINATE), sc.CHOICE.eq(o.DEFAULT_CHOICE))
            .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
            .join(c).on(c.SOURCE_NAME.eq(sc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(sc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(sc.TABLE_NAME), c.COLUMN_NAME.eq(sc.COLUMN_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), oneTable(sc.GRAPH_NAME, sc.COORDINATE, sc.BOUND))
            .orderBy(o.COORDINATE, sc.POSITION)
            .forEach(row -> out.computeIfAbsent(row.value1(), x -> new ArrayList<>()).add(new Key(
                new ColumnRef(row.value2(), row.value3(), row.value4(), row.value5()), false, row.value6(), null)));
        descending.forEach(coordinate -> out.computeIfPresent(coordinate, (x, keys) -> directed(keys, true)));
        return out;
    }

    /** Each root's condition method, by occurrence and bound table. */
    private static Map<List<String>, Signature> signatures(StoreHandle store) {
        var s = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var out = new LinkedHashMap<List<String>, Signature>();
        store.dsl()
            .select(s.COORDINATE, s.BOUND, s.TAKES_CONTEXT, s.TAKES_SESSION, s.TAKES_PARENT_KEYS)
            .from(s)
            .join(p).on(p.GRAPH_NAME.eq(s.GRAPH_NAME), p.COORDINATE.eq(s.COORDINATE), p.START.eq("ROOT"))
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .forEach(row -> out.put(List.of(row.value1(), row.value2()), new Signature(row.value3(), row.value4(),
                row.value5())));
        return out;
    }

    /**
     * The catalog table as a {@link TableRef}: its names and generated classes, its primary key in key
     * order and its columns in declaration order. {@code null} where the store holds no such table.
     */
    static TableRef tableRef(StoreHandle store, String source, String schema, String name) {
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var c = SQL_COLUMN;
        var pk = SQL_PRIMARY_KEY;
        var cc = SQL_CONSTRAINT_COLUMN;
        var row = store.dsl()
            .select(t.TABLE_NAME, t.JOOQ_NAME, t.CLASS_FQN, t.RECORD_CLASS_FQN, s.TABLES_CLASS_FQN)
            .from(t)
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(t.SOURCE_NAME.eq(source), t.TABLE_SCHEMA.eq(schema), t.TABLE_NAME.eq(name))
            .fetchOne();
        if (row == null) {
            return null;
        }
        var keys = store.dsl()
            .select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(pk)
            .join(cc).on(cc.SOURCE_NAME.eq(pk.SOURCE_NAME), cc.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                cc.TABLE_NAME.eq(pk.TABLE_NAME), cc.CONSTRAINT_NAME.eq(pk.CONSTRAINT_NAME))
            .join(c).on(c.SOURCE_NAME.eq(cc.SOURCE_NAME), c.TABLE_SCHEMA.eq(cc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(cc.TABLE_NAME), c.COLUMN_NAME.eq(cc.COLUMN_NAME))
            .where(pk.SOURCE_NAME.eq(source), pk.TABLE_SCHEMA.eq(schema), pk.TABLE_NAME.eq(name))
            .orderBy(cc.POSITION)
            .fetch(k -> new ColumnRef(k.value1(), k.value2(), k.value3(), k.value4()));
        var columns = store.dsl()
            .select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(c)
            .where(c.SOURCE_NAME.eq(source), c.TABLE_SCHEMA.eq(schema), c.TABLE_NAME.eq(name))
            .orderBy(c.ORDINAL)
            .fetch(k -> new ColumnRef(k.value1(), k.value2(), k.value3(), k.value4()));
        return new TableRef(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(), keys, columns);
    }
}
