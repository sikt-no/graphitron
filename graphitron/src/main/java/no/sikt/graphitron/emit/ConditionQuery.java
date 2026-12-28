package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Records;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_SPELLED_SESSION_MEMBER;
import static no.sikt.graphitron.model.Tables.CODE_METHOD_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_WRITTEN_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DISCRIMINATED_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DISCRIMINATE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_TERM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.countDistinct;

/**
 * The condition emitter's query: for every field occurrence whose arguments or input fields bind a
 * column, the filter each of them writes, grouped under the field occurrence and the table the
 * columns are on.
 *
 * <p>A term is an argument or input-field occurrence with a {@code COLUMN} binding: where its value is
 * read from (its path of names from the argument), the column it compares, and what decides how it is
 * compared and whether this emitter writes it yet: the declared type's kind, whether it is a node id,
 * whether it is a {@code @lookupKey}, and the origin of its path from the field's table to the column.
 * The field occurrence carries what it produces, if anything, and the {@code @condition} calls applied
 * to the table, its own and its arguments' and input fields', each with what fills its parameters; a
 * term an {@code override: true} suppresses, as written, is left out.
 */
public final class ConditionQuery {

    private ConditionQuery() {}

    /** The need rule of a member of the interface or union a node id names, toward its own node. */
    private static final String MEMBER_NEED = "nodeIdMember";

    /** The column a term compares, where it binds one. */
    public record Column(String tableSqlName, String sqlName, String javaName, String bindingType) {
        public Column {
            Objects.requireNonNull(sqlName, "sqlName");
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }
    }

    /**
     * One argument or input field's filter: its occurrence, its path of names from the argument, the
     * column it binds where it binds one rather than a node id, how a caller's value becomes that
     * column's as {@code graphitron_occurrence_column_conversion} states it, how many node tables
     * a node id there binds, none where it is no node id, whether it is a {@code @lookupKey}, its
     * path's origin, the steps the path takes from the field's table
     * to the column's, none on an empty path, the record class of the table the path lands on,
     * which a node id decodes into, the list occurrences above it it is read once per element of,
     * and for a node id the nodes it may be on the row's table, on it or with their key carried back
     * to a column of it, by type name, each with the type id an id must carry to be decoded as it on
     * that table and, where a discriminated container's members share the table, the column and
     * value that say a row is it; and the facet whose filter value it is, {@code null} where it is no
     * facet's; and the occurrence's own {@code @condition} where it is applied over the
     * same need's steps, which the term and the call then share one {@code EXISTS} over, so both hold
     * on the same row the path reaches.
     */
    public record Term(String coordinate, ArgumentPath path, Column column, String conversion,
                       int nodeIdBindings, boolean lookupKey, String origin, List<Step> steps,
                       String landingRecordClass, List<ListAbove> lists, List<Member> members, String facet,
                       Optional<Call> call) {
        public Term {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(call, "call");
            steps = List.copyOf(steps);
            lists = List.copyOf(lists);
            members = List.copyOf(members);
        }

        /**
         * The type id of the one node the id binds on the row's own table, where its table alone tells
         * its rows apart; {@code null} where it binds none there, or several a discriminator tells apart.
         */
        public String ownTypeId() {
            return members.size() == 1 && !discriminated() ? members.getFirst().typeId() : null;
        }

        /** Whether a discriminator tells the nodes the id binds on the row's own table apart. */
        public boolean discriminated() {
            return members.stream().anyMatch(m -> m.discriminator().isPresent());
        }

        /** Whether the term is a node id. */
        public boolean nodeId() {
            return nodeIdBindings > 0;
        }

        /** The names from the argument down to this term. */
        public List<String> names() {
            return path.names();
        }

        /** Whether the value at the end is a list. */
        public boolean list() {
            return path.lists().contains(path.names().size() - 1);
        }

        /** Whether every step is declared non-null, so the value is never absent. */
        public boolean present() {
            return path.present();
        }
    }

    /**
     * An argument or input-field occurrence's path from its argument down, as
     * {@code graphitron_occurrence_argument_step} states it: the names, the positions on them that are
     * lists and those that are non-null.
     */
    public record ArgumentPath(List<String> names, Set<Integer> lists, Set<Integer> nonNull) {
        public ArgumentPath {
            names = List.copyOf(names);
            lists = Set.copyOf(lists);
            nonNull = Set.copyOf(nonNull);
        }

        /** Whether every step is declared non-null, so the value at the end is never absent. */
        boolean present() {
            return nonNull.size() == names.size();
        }
    }

    /**
     * A list occurrence a term is read once per element of: its coordinate, and its position on the
     * term's path of names, how many steps it sits below the argument.
     */
    public record ListAbove(String coordinate, int position) {}

    /**
     * One node a node id may be on the row's own table: its type name, the type id an id must carry to
     * be decoded as it, and where a discriminated container's members share the table, what says a row
     * is this node; empty where the table alone tells its rows apart.
     */
    public record Member(String nodeTypeName, String typeId, Optional<Discriminator> discriminator) {
        public Member {
            Objects.requireNonNull(discriminator, "discriminator");
        }
    }

    /** The discriminating column, by its generated name, and the value it holds on a row of a member. */
    public record Discriminator(String javaName, String value) {}

    /** A column pair a step joins on: the column on the table it departs and on the one it reaches. */
    public record Pair(String fromJavaName, String toJavaName) {}

    /** The condition method a step joins by: its class and name, taking the departed and reached tables. */
    public record StepMethod(String className, String methodName) {}

    /**
     * One step a term's path takes: its position, the table it reaches, the column pairs it joins on,
     * the condition method it joins by where it has one, and whether it calls a routine.
     */
    public record Step(int position, KeyedTables.Table to, List<Pair> pairs, StepMethod method, boolean routine) {
        public Step {
            Objects.requireNonNull(to, "to");
            pairs = List.copyOf(pairs);
        }
    }

    /**
     * How a node id lands at the parameter it fills, at one node table, as
     * {@code graphitron_occurrence_node_id_shape} states it at the parameter's slot: the decode shape,
     * the node table it decodes for, the generated name of the one key column an {@code argMapping}
     * pair projects into the parameter where one does, and the parameter's erased class. Of a node a
     * {@code @construct} builds, the node in place of the table and the key position a pair projects.
     */
    public record NodeIdShape(String shape, String bound, String projectedColumn, String erasedClass,
                              String constructedNode, Integer keyPosition) {
        public NodeIdShape {
            Objects.requireNonNull(shape, "shape");
            if ((bound == null) == (constructedNode == null)) {
                throw new IllegalArgumentException("a node id shape decodes for a table or a constructed node");
            }
        }
    }

    /**
     * What fills one parameter of a {@code @condition}'s method: its position, its declared type and how
     * a value is coerced into it, an argument's as {@code graphitron_occurrence_binding_extraction}
     * states it, {@code AS_SENT} for any other fill, the fill, and for an {@code ARGUMENT} the occurrence it takes, that
     * occurrence's path of names from its argument, its type's kind and whether it is a node id; for a
     * {@code CONTEXT_KEY} the key, for a {@code SESSION_MEMBER} the member; the class the parameter
     * delivers once its containers are peeled off, as the census states it; whether the occurrence
     * it takes is read once per element of a list above it; for a node id, how it lands at the
     * parameter per node table, none where no shape fits; and for an {@code ARGUMENT} the container
     * the values are gathered in, as the binding's extraction states it.
     */
    public record Fill(int position, String parameterType, String extraction, String fill, String landing,
                       ArgumentPath path, String landingKind, boolean landingNodeId, String contextKey,
                       String sessionMember, String element, boolean throughList, List<NodeIdShape> shapes,
                       String container) {
        public Fill {
            Objects.requireNonNull(parameterType, "parameterType");
            Objects.requireNonNull(fill, "fill");
            shapes = List.copyOf(shapes);
        }
    }

    /**
     * One {@code @condition} a field's filter applies on the row's table: the occurrence it is written
     * on and its kind, the kind of binding the table it is applied at is to it, the class and method it
     * calls, and what fills each of the method's parameters in position order, {@code UNFILLED} where
     * nothing does; the occurrence's path of names from its argument, none for a field's own; and the
     * steps the occurrence's need takes from the row's table to the table it is applied at, as
     * {@code graphitron_occurrence_filter_condition} names the need, none where it is applied at the
     * row's table itself.
     */
    public record Call(String coordinate, String occurrenceKind, String bindingKind, String className,
                       String methodName, List<Fill> fills, ArgumentPath path, List<Step> steps) {
        public Call {
            Objects.requireNonNull(coordinate, "coordinate");
            fills = List.copyOf(fills);
            steps = List.copyOf(steps);
        }
    }

    /**
     * One field occurrence's filters on one table its rows are, a row of its {@code TABLE} binding that
     * has a condition method: the occurrence, the table's bound name as the binding spells it, what it
     * produces where it produces anything, the table, the generated terms in
     * coordinate order but those an {@code override: true} suppresses, the {@code @condition} calls
     * applied there in coordinate order but those its terms share an {@code EXISTS} with, a row
     * input's reached over its need's steps, and whether a
     * call reads the request context or the session, which the emitted
     * method then takes; and the field the occurrence is of, its declaring type and name, and the
     * participant type the table is the rows of where the field's rows may be several types' told
     * apart by their tables, {@code null} otherwise, which together say where the condition's method is.
     */
    public record Row(String coordinate, String bound, String producerKind, KeyedTables.Table table,
                      List<Term> terms, List<Call> calls, boolean takesEnv, boolean takesDsl,
                      String parentType, String fieldName, String participantType, Optional<Keys> keys) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(bound, "bound");
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(parentType, "parentType");
            Objects.requireNonNull(fieldName, "fieldName");
            terms = List.copyOf(terms);
            calls = List.copyOf(calls);
            Objects.requireNonNull(keys, "keys");
        }

        /** Whether the method takes the keys of the batch its statement is built for. */
        public boolean takesKeys() {
            return keys.isPresent();
        }

        /** The facets the row's terms are the filter values of, in term order. */
        public List<String> facets() {
            return terms.stream().map(Term::facet).filter(Objects::nonNull).distinct().toList();
        }

        /**
         * The row without its facets' terms: the condition every facet's counts are narrowed by, each
         * facet counting over the other filters and not its own.
         */
        public Row facetBase() {
            return new Row(coordinate, bound, producerKind, table,
                terms.stream().filter(term -> term.facet() == null).toList(), calls, takesEnv, takesDsl,
                parentType, fieldName, participantType, keys);
        }

        /** The row reduced to one facet's term: the filter that facet's own value writes, and nothing else. */
        public Row facetOwn(String facet) {
            return new Row(coordinate, bound, producerKind, table,
                terms.stream().filter(term -> facet.equals(term.facet())).toList(), List.of(), takesEnv, takesDsl,
                parentType, fieldName, participantType, Optional.empty());
        }
    }

    /**
     * The keys of the batch a condition method's statement is built for, as the producer's lift
     * states them: the table they are the primary key of, and its key columns in key order. The
     * method takes them as a {@code Collection} of {@code RowN} over these columns' types, the rows
     * every batched rows method holds its keys in.
     */
    public record Keys(KeyedTables.Table table, List<KeyedTables.Column> columns) {
        public Keys {
            Objects.requireNonNull(table, "table");
            columns = List.copyOf(columns);
        }
    }

    private record Raw(String coordinate, Column column, String conversion, int nodeIdBindings, boolean lookupKey,
                       String origin, String targetType, String landingRecordClass, List<ListAbove> lists,
                       List<Member> members) {}

    /** A call as read, with the need it is reached over, {@code null} for the field's own. */
    private record Applied(Call call, boolean override, String targetType) {}

    /** Each argument and input-field occurrence's path from its argument down, by coordinate. */
    private static Map<String, ArgumentPath> argumentPaths(StoreHandle store) {
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        record Steps(List<String> names, Set<Integer> lists, Set<Integer> nonNull) {}
        var out = new LinkedHashMap<String, Steps>();
        store.dsl().select(st.COORDINATE, st.DEPTH, st.NAME, st.IS_LIST, st.NON_NULL)
            .from(st)
            .where(st.GRAPH_NAME.eq(store.graphName()))
            .orderBy(st.COORDINATE, st.DEPTH)
            .forEach(r -> {
                var path = out.computeIfAbsent(r.value1(),
                    k -> new Steps(new ArrayList<>(), new HashSet<>(), new HashSet<>()));
                path.names().add(r.value3());
                if (r.value4()) path.lists().add(r.value2());
                if (r.value5()) path.nonNull().add(r.value2());
            });
        var paths = new LinkedHashMap<String, ArgumentPath>();
        out.forEach((coordinate, path) -> paths.put(coordinate,
            new ArgumentPath(path.names(), path.lists(), path.nonNull())));
        return paths;
    }

    /**
     * The graph's field occurrences with filters, by coordinate and table: one statement driven from
     * the fields' {@code TABLE} bindings, the terms read over each row's table and the calls applied to
     * it nested on its key.
     */
    public static List<Row> read(StoreHandle store) {
        var paths = argumentPaths(store);
        var steps = steps(store);
        var parents = parents(store);
        var facets = facets(store);
        var keys = keys(store);
        // The rows: a field and each table it is bound to, where its query starts and its filter
        // applies.
        var rb = GRAPHITRON_OCCURRENCE_BINDING_TABLE.as("rb");
        var fo = GRAPHITRON_OCCURRENCE.as("fo");
        var rbGraph = rb.GRAPH_NAME;
        var rbCoordinate = rb.COORDINATE;
        var rbBound = rb.BOUND;
        var rbSource = rb.TABLE_SOURCE_NAME;
        var rbSchema = rb.TABLE_SCHEMA;
        var rbTable = rb.TABLE_NAME;
        var rt = SQL_TABLE.as("rt");
        var rs = SQL_SCHEMA.as("rs");
        var rp = GRAPHITRON_OCCURRENCE_PRODUCER.as("rp");
        // The field the occurrence is of, and the participant the row's table is the rows of where the
        // field's rows are told apart by their tables: what names the condition's method. One at most,
        // as PARTICIPANTS_SHARE_A_TABLE refuses two on one table at any union or interface but Node: a
        // node fetcher and a @service tell their rows apart otherwise, and name no participant's method.
        var gf = GRAPHITRON_FIELD.as("gf");
        var gp = GRAPHITRON_PRODUCER.as("gp");
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var participantType = field(select(pt.PARTICIPANT_TYPE).from(pt)
            .where(pt.GRAPH_NAME.eq(rbGraph), pt.COORDINATE.eq(rbCoordinate), pt.RECOGNIZED_BY.eq("TABLE"),
                pt.TABLE_SOURCE_NAME.eq(rbSource), pt.TABLE_SCHEMA.eq(rbSchema), pt.TABLE_NAME.eq(rbTable),
                notExists(selectOne().from(gp).where(gp.GRAPH_NAME.eq(gf.GRAPH_NAME),
                    gp.TYPE_NAME.eq(gf.TYPE_NAME), gp.FIELD_NAME.eq(gf.FIELD_NAME),
                    gp.KIND.eq("SERVICE").or(gp.KIND.eq("LOOKUP").and(gf.NAMED_TYPE.eq("Node")))))));

        // The terms: each filter term of the field on the row's table binding a column where its need
        // lands or being a node id. Its need starts there, and its column is where that need's join
        // path lands, the need's own landing on an empty path.
        var o = GRAPHITRON_OCCURRENCE;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var cv = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        var p = GRAPHITRON_PATH;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        var d = GRAPHITRON_DIRECTIVE_APPLICATION;
        var st = GRAPHITRON_OCCURRENCE_FILTER_TERM;
        var pn = GRAPHITRON_PATH_NEED_TABLE;
        var jp = GRAPHITRON_JOIN_PATH;
        var lt = SQL_TABLE.as("lt");
        var landingSource = coalesce(jp.TARGET_SOURCE_NAME, pn.LANDING_SOURCE_NAME);
        var landingSchema = coalesce(jp.TARGET_SCHEMA, pn.LANDING_SCHEMA);
        var landingTable = coalesce(jp.TARGET_TABLE, pn.LANDING_TABLE);
        var nodeId = field(exists(selectOne().from(n).where(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE))));
        // A node id under a field over several tables binds one node table, or one per participant
        // where each decodes the id as a node of its own.
        var nodeIdBindings = field(select(countDistinct(n.BOUND)).from(n)
            .where(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE)));
        // The nodes a node id binds on the row's own table, or whose key one foreign key carries back to
        // a column of it, each with the type id an id must carry to be decoded as it there, and where a
        // discriminated container's members share the table, the column and value that say a row is
        // it; none where it binds no node on that table.
        var nk = GRAPHITRON_OCCURRENCE_NODE_ID.as("nk");
        var nt = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE.as("nt");
        var gn = GRAPHITRON_NODE;
        var dp = GRAPHITRON_DISCRIMINATED_PARTICIPANT;
        var dc = GRAPHITRON_DISCRIMINATE_COLUMN;
        var dcol = SQL_COLUMN.as("dcol");
        var cr = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED.as("cr");
        var members = multiset(select(nt.NODE_TYPE_NAME, gn.TYPE_ID, dcol.JOOQ_NAME, dp.DISCRIMINATOR_VALUE)
                .from(nk)
                .join(nt).on(nt.GRAPH_NAME.eq(nk.GRAPH_NAME), nt.COORDINATE.eq(nk.COORDINATE),
                    nt.NODE_TYPE_NAME.eq(nk.NODE_TYPE_NAME))
                .join(gn).on(gn.GRAPH_NAME.eq(nt.GRAPH_NAME), gn.TYPE_NAME.eq(nt.NODE_TYPE_NAME))
                .leftJoin(dp).on(dp.GRAPH_NAME.eq(nt.GRAPH_NAME), dp.CONTAINER_NAME.eq(nt.DISCRIMINATING_CONTAINER),
                    dp.MEMBER_TYPE_NAME.eq(nt.NODE_TYPE_NAME))
                .leftJoin(dc).on(dc.GRAPH_NAME.eq(dp.GRAPH_NAME), dc.TYPE_NAME.eq(dp.CONTAINER_NAME))
                .leftJoin(dcol).on(dcol.SOURCE_NAME.eq(dc.TABLE_SOURCE_NAME), dcol.TABLE_SCHEMA.eq(dc.TABLE_SCHEMA),
                    dcol.TABLE_NAME.eq(dc.TABLE_NAME), dcol.COLUMN_NAME.eq(dc.COLUMN_NAME))
                .where(nk.GRAPH_NAME.eq(o.GRAPH_NAME), nk.COORDINATE.eq(o.COORDINATE), nk.POSITION.eq(0),
                    nk.TABLE_SOURCE_NAME.eq(rbSource).and(nk.TABLE_SCHEMA.eq(rbSchema)).and(nk.TABLE_NAME.eq(rbTable))
                        .or(exists(selectOne().from(cr).where(cr.GRAPH_NAME.eq(nk.GRAPH_NAME),
                            cr.COORDINATE.eq(nk.COORDINATE), cr.NODE_TYPE_NAME.eq(nk.NODE_TYPE_NAME),
                            cr.POSITION.eq(0), cr.TABLE_SOURCE_NAME.eq(rbSource), cr.TABLE_SCHEMA.eq(rbSchema),
                            cr.TABLE_NAME.eq(rbTable)))))
                .orderBy(nt.NODE_TYPE_NAME))
            .convertFrom(r -> r.map(m -> new Member(m.value1(), m.value2(), m.value3() == null ? Optional.empty()
                : Optional.of(new Discriminator(m.value3(), m.value4())))));
        // A term is a lookup's key where the argument it is read from carries @lookupKey: the argument
        // itself, or every input field under it.
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var le = GRAPHITRON_OCCURRENCE_LIST_ELEMENT;
        var listOccurrence = GRAPHITRON_OCCURRENCE.as("lo2");
        var argumentOccurrence = GRAPHITRON_OCCURRENCE.as("la2");
        var lists = multiset(select(le.LIST_COORDINATE, listOccurrence.DEPTH.minus(argumentOccurrence.DEPTH))
                .from(le)
                .join(listOccurrence).on(listOccurrence.GRAPH_NAME.eq(le.GRAPH_NAME),
                    listOccurrence.COORDINATE.eq(le.LIST_COORDINATE))
                .join(argumentOccurrence).on(argumentOccurrence.GRAPH_NAME.eq(o.GRAPH_NAME),
                    argumentOccurrence.COORDINATE.eq(o.ARGUMENT_COORDINATE))
                .where(le.GRAPH_NAME.eq(o.GRAPH_NAME), le.COORDINATE.eq(o.COORDINATE))
                .orderBy(le.LIST_COORDINATE))
            .convertFrom(r -> r.map(Records.mapping(ListAbove::new)));
        var terms = multiset(
            select(o.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, cv.CONVERSION, nodeIdBindings,
                field(exists(selectOne().from(ao).join(d).on(d.GRAPH_NAME.eq(ao.GRAPH_NAME),
                        d.COORDINATE.eq(ao.ELEMENT_COORDINATE), d.DIRECTIVE_NAME.eq("lookupKey"))
                    .where(ao.GRAPH_NAME.eq(o.GRAPH_NAME), ao.COORDINATE.eq(o.ARGUMENT_COORDINATE)))),
                p.ORIGIN, oc.TABLE_NAME, pn.TARGET_TYPE, lt.RECORD_CLASS_FQN, lists, members)
                .from(o)
                .join(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE))
                // The need toward the row's type, not one a member of a polymorphic id's has of its own.
                .leftJoin(pn).on(pn.GRAPH_NAME.eq(o.GRAPH_NAME), pn.COORDINATE.eq(o.COORDINATE),
                    pn.START_SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), pn.START_SCHEMA.eq(st.TABLE_SCHEMA),
                    pn.START_TABLE.eq(st.TABLE_NAME), pn.RULE.ne(MEMBER_NEED))
                .leftJoin(p).on(p.GRAPH_NAME.eq(pn.GRAPH_NAME), p.COORDINATE.eq(pn.COORDINATE),
                    p.TARGET_TYPE.eq(pn.TARGET_TYPE))
                .leftJoin(jp).on(jp.GRAPH_NAME.eq(pn.GRAPH_NAME), jp.COORDINATE.eq(pn.COORDINATE),
                    jp.TARGET_TYPE.eq(pn.TARGET_TYPE))
                .leftJoin(lt).on(lt.SOURCE_NAME.eq(landingSource), lt.TABLE_SCHEMA.eq(landingSchema),
                    lt.TABLE_NAME.eq(landingTable))
                .leftJoin(oc).on(oc.GRAPH_NAME.eq(o.GRAPH_NAME), oc.COORDINATE.eq(o.COORDINATE),
                    oc.TABLE_SOURCE_NAME.eq(landingSource), oc.TABLE_SCHEMA.eq(landingSchema),
                    oc.TABLE_NAME.eq(landingTable))
                .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .leftJoin(cv).on(cv.GRAPH_NAME.eq(oc.GRAPH_NAME), cv.COORDINATE.eq(oc.COORDINATE),
                    cv.BOUND.eq(oc.BOUND))
                .where(o.GRAPH_NAME.eq(rbGraph), o.FIELD_COORDINATE.eq(rbCoordinate),
                    st.TABLE_SOURCE_NAME.eq(rbSource), st.TABLE_SCHEMA.eq(rbSchema),
                    st.TABLE_NAME.eq(rbTable), oc.COORDINATE.isNotNull().or(nodeId))
                .orderBy(o.COORDINATE));

        // The calls: the field's own and its arguments' and input fields' applied to the row's table,
        // and those a node id's input field applies to the table it identifies, each with what fills its
        // method's parameters in position order.
        var cc = GRAPHITRON_OCCURRENCE_CONDITION;
        var co = GRAPHITRON_OCCURRENCE.as("co");
        var cb = GRAPHITRON_OCCURRENCE_BINDING;
        var cm = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        var cp = GRAPHITRON_OCCURRENCE_CALL_PARAMETER;
        var mp = CODE_METHOD_PARAMETER;
        var lo = GRAPHITRON_OCCURRENCE.as("lo");
        var la = GRAPHITRON_ARGUMENT.as("la");
        var lf = GRAPHITRON_FIELD.as("lf");
        var lty = GRAPHITRON_TYPE.as("lty");
        // A node id's landing at the parameter, per node table: the shape the store states at the
        // parameter's slot, and the key column a pair projects into it where one does.
        var nsp = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER.as("nsp");
        var nsl = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT.as("nsl");
        var nsh = GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE.as("nsh");
        var npj = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION.as("npj");
        var nto = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE.as("nto");
        var nct = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED.as("nct");
        var nkp = GRAPHITRON_OCCURRENCE_NODE_ID.as("nkp");
        var nkc = SQL_COLUMN.as("nkc");
        var shapes = multiset(
            selectDistinct(nsh.DECODE_SHAPE, nto.BOUND, nkc.JOOQ_NAME, nsl.ERASED_CLASS, nct.NODE_TYPE_NAME,
                    when(nct.NODE_TYPE_NAME.isNotNull(), npj.KEY_POSITION))
                .from(nsp)
                .join(nsl).on(nsl.GRAPH_NAME.eq(nsp.GRAPH_NAME), nsl.COORDINATE.eq(nsp.COORDINATE),
                    nsl.SLOT.eq(nsp.SLOT))
                .join(nsh).on(nsh.GRAPH_NAME.eq(nsp.GRAPH_NAME), nsh.COORDINATE.eq(nsp.COORDINATE),
                    nsh.SLOT.eq(nsp.SLOT))
                // A node over a table's shapes, by its table; a node a @construct builds's, by the node.
                .leftJoin(nto).on(nto.GRAPH_NAME.eq(nsh.GRAPH_NAME), nto.COORDINATE.eq(nsh.COORDINATE),
                    nto.NODE_TYPE_NAME.eq(nsh.NODE_TYPE_NAME))
                .leftJoin(nct).on(nct.GRAPH_NAME.eq(nsh.GRAPH_NAME), nct.COORDINATE.eq(nsh.COORDINATE),
                    nct.NODE_TYPE_NAME.eq(nsh.NODE_TYPE_NAME))
                .leftJoin(npj).on(npj.GRAPH_NAME.eq(nsp.GRAPH_NAME), npj.CALL_COORDINATE.eq(nsp.CALL_COORDINATE),
                    npj.CALL.eq(nsp.CALL), npj.POSITION.eq(nsp.POSITION), npj.NODE_TYPE_NAME.eq(nsh.NODE_TYPE_NAME))
                .leftJoin(nkp).on(nkp.GRAPH_NAME.eq(npj.GRAPH_NAME), nkp.COORDINATE.eq(npj.COORDINATE),
                    nkp.NODE_TYPE_NAME.eq(npj.NODE_TYPE_NAME), nkp.POSITION.eq(npj.KEY_POSITION))
                .leftJoin(nkc).on(nkc.SOURCE_NAME.eq(nkp.TABLE_SOURCE_NAME), nkc.TABLE_SCHEMA.eq(nkp.TABLE_SCHEMA),
                    nkc.TABLE_NAME.eq(nkp.TABLE_NAME), nkc.COLUMN_NAME.eq(nkp.COLUMN_NAME))
                .where(nsp.GRAPH_NAME.eq(cp.GRAPH_NAME), nsp.CALL_COORDINATE.eq(cp.COORDINATE),
                    nsp.CALL.eq(cp.CALL), nsp.POSITION.eq(cp.POSITION))
                .orderBy(nto.BOUND, nct.NODE_TYPE_NAME))
            .convertFrom(r -> r.map(Records.mapping(NodeIdShape::new)));
        var bp = GRAPHITRON_OCCURRENCE_BINDING_PARAMETER.as("bp");
        var be = GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION.as("be");
        var cdp = GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.as("cdp");
        var ocl = GRAPHITRON_OCCURRENCE_CALL.as("ocl");
        var cw = GRAPHITRON_CALL_WRITTEN_PARAMETER.as("cw");
        var cws = GRAPHITRON_CALL_WRITTEN_PARAMETER.as("cws");
        var csm = GRAPHITRON_SPELLED_SESSION_MEMBER.as("csm");
        var fills = multiset(
            select(mp.POSITION, mp.PARAMETER_TYPE,
                    // An argument's as the binding's extraction states it; a context key's or a session
                    // member's, which no client sends, as it is handed over.
                    coalesce(be.EXTRACTION, inline("AS_SENT")),
                    coalesce(cp.FILL, inline("UNFILLED")),
                    bp.COORDINATE, lty.KIND,
                    field(coalesce(be.EXTRACTION, inline("")).eq("NODE_ID_RECORD")), cw.CONTEXT_KEY, csm.MEMBER_NAME,
                    coalesce(mp.ELEMENT_CLASS, mp.ERASED_CLASS),
                    field(exists(selectOne().from(GRAPHITRON_OCCURRENCE_LIST_ELEMENT)
                        .where(GRAPHITRON_OCCURRENCE_LIST_ELEMENT.GRAPH_NAME.eq(cp.GRAPH_NAME),
                            GRAPHITRON_OCCURRENCE_LIST_ELEMENT.COORDINATE.eq(bp.COORDINATE)))),
                    shapes, be.CONTAINER)
                .from(mp)
                .leftJoin(cp).on(cp.GRAPH_NAME.eq(cc.GRAPH_NAME), cp.COORDINATE.eq(cc.COORDINATE), cp.CALL.eq(cc.CALL),
                    cp.POSITION.eq(mp.POSITION))
                // The parameter as the call declares it, which names it; then what the call's
                // application writes for that name: the key a context key's fill reads, and the member
                // a session member's spelling names.
                .leftJoin(cdp).on(cdp.GRAPH_NAME.eq(cp.GRAPH_NAME), cdp.COORDINATE.eq(cp.COORDINATE),
                    cdp.CALL.eq(cp.CALL), cdp.POSITION.eq(cp.POSITION))
                .leftJoin(ocl).on(ocl.GRAPH_NAME.eq(cp.GRAPH_NAME), ocl.COORDINATE.eq(cp.COORDINATE),
                    ocl.CALL.eq(cp.CALL))
                .leftJoin(cw).on(cw.GRAPH_NAME.eq(ocl.GRAPH_NAME), cw.COORDINATE.eq(ocl.APPLICATION_COORDINATE),
                    cw.DIRECTIVE_NAME.eq(ocl.APPLICATION_DIRECTIVE), cw.ORDINAL.eq(ocl.APPLICATION_ORDINAL),
                    cw.OWNER.eq(ocl.APPLICATION_OWNER), cw.PARAMETER_NAME.eq(cdp.PARAMETER_NAME),
                    cp.FILL.eq("CONTEXT_KEY"))
                .leftJoin(cws).on(cws.GRAPH_NAME.eq(ocl.GRAPH_NAME), cws.COORDINATE.eq(ocl.APPLICATION_COORDINATE),
                    cws.DIRECTIVE_NAME.eq(ocl.APPLICATION_DIRECTIVE), cws.ORDINAL.eq(ocl.APPLICATION_ORDINAL),
                    cws.OWNER.eq(ocl.APPLICATION_OWNER), cws.PARAMETER_NAME.eq(cdp.PARAMETER_NAME),
                    cp.FILL.eq("SESSION_MEMBER"))
                .leftJoin(csm).on(csm.GRAPH_NAME.eq(cws.GRAPH_NAME), csm.SPELLING.eq(cws.BOUND_TO))
                // How an argument's value reaches the parameter, as the store states it for the binding.
                .leftJoin(bp).on(bp.GRAPH_NAME.eq(cp.GRAPH_NAME), bp.CALL_COORDINATE.eq(cp.COORDINATE),
                    bp.CALL.eq(cp.CALL), bp.POSITION.eq(cp.POSITION))
                .leftJoin(be).on(be.GRAPH_NAME.eq(bp.GRAPH_NAME), be.COORDINATE.eq(bp.COORDINATE), be.BOUND.eq(bp.BOUND))
                .leftJoin(lo).on(lo.GRAPH_NAME.eq(bp.GRAPH_NAME), lo.COORDINATE.eq(bp.COORDINATE))
                .leftJoin(la).on(la.GRAPH_NAME.eq(lo.GRAPH_NAME), la.COORDINATE.eq(lo.ELEMENT_COORDINATE))
                .leftJoin(lf).on(lf.GRAPH_NAME.eq(lo.GRAPH_NAME), lf.COORDINATE.eq(lo.ELEMENT_COORDINATE))
                .leftJoin(lty).on(lty.GRAPH_NAME.eq(lo.GRAPH_NAME), lty.TYPE_NAME.eq(coalesce(la.NAMED_TYPE, lf.NAMED_TYPE)))
                .where(mp.SOURCE_NAME.eq(cm.METHOD_SOURCE_NAME), mp.CLASS_NAME.eq(cm.METHOD_CLASS_NAME),
                    mp.METHOD_NAME.eq(cm.METHOD_NAME), mp.DESCRIPTOR.eq(cm.METHOD_DESCRIPTOR))
                .orderBy(mp.POSITION));
        // A row input's call is applied where its need from the row's table lands, as
        // graphitron_occurrence_filter_condition states it, one row per need; the field's own by key.
        var fc = GRAPHITRON_OCCURRENCE_FILTER_CONDITION;
        var calls = multiset(
            select(cc.COORDINATE, co.KIND, cc.OVERRIDE_WRITTEN, cb.KIND, cm.METHOD_CLASS_NAME, cm.METHOD_NAME, fills,
                    fc.TARGET_TYPE, cc.BOUND)
                .from(cc)
                .join(co).on(co.GRAPH_NAME.eq(cc.GRAPH_NAME), co.COORDINATE.eq(cc.COORDINATE))
                .join(cb).on(cb.GRAPH_NAME.eq(cc.GRAPH_NAME), cb.COORDINATE.eq(cc.COORDINATE), cb.BOUND.eq(cc.BOUND))
                .join(cm).on(cm.GRAPH_NAME.eq(cc.GRAPH_NAME), cm.COORDINATE.eq(cc.COORDINATE), cm.CALL.eq(cc.CALL))
                .leftJoin(fc).on(fc.GRAPH_NAME.eq(cc.GRAPH_NAME), fc.COORDINATE.eq(cc.COORDINATE),
                    fc.BOUND.eq(cc.BOUND), fc.TABLE_SOURCE_NAME.eq(rbSource), fc.TABLE_SCHEMA.eq(rbSchema),
                    fc.TABLE_NAME.eq(rbTable))
                .where(cc.GRAPH_NAME.eq(rbGraph),
                    cc.COORDINATE.eq(rbCoordinate).and(cc.BOUND.eq(rbBound))
                        .or(co.FIELD_COORDINATE.eq(rbCoordinate).and(fc.COORDINATE.isNotNull())))
                .orderBy(cc.COORDINATE, fc.TARGET_TYPE));

        var sig = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var out = new ArrayList<Row>();
        store.dsl()
            .select(rbCoordinate, rp.KIND, rt.TABLE_NAME, rt.CLASS_FQN, rs.TABLES_CLASS_FQN, rt.JOOQ_NAME,
                rt.RECORD_CLASS_FQN, terms, calls, rbBound, gf.TYPE_NAME, gf.FIELD_NAME, participantType,
                sig.TAKES_CONTEXT, sig.TAKES_SESSION, sig.TAKES_PARENT_KEYS)
            .from(rb)
            .join(fo).on(fo.GRAPH_NAME.eq(rbGraph), fo.COORDINATE.eq(rbCoordinate), fo.KIND.eq("FIELD"))
            .join(gf).on(gf.GRAPH_NAME.eq(fo.GRAPH_NAME), gf.COORDINATE.eq(fo.ELEMENT_COORDINATE))
            .join(rt).on(rt.SOURCE_NAME.eq(rbSource), rt.TABLE_SCHEMA.eq(rbSchema),
                rt.TABLE_NAME.eq(rbTable))
            .join(rs).on(rs.SOURCE_NAME.eq(rt.SOURCE_NAME), rs.TABLE_SCHEMA.eq(rt.TABLE_SCHEMA))
            .leftJoin(rp).on(rp.GRAPH_NAME.eq(rbGraph), rp.COORDINATE.eq(rbCoordinate))
            // The tables a condition method is rendered for are the store's, the root fetchers calling
            // exactly these.
            .join(sig).on(sig.GRAPH_NAME.eq(rbGraph), sig.COORDINATE.eq(rbCoordinate), sig.BOUND.eq(rbBound))
            .where(rbGraph.eq(store.graphName()))
            .orderBy(rbCoordinate, rt.TABLE_NAME)
            .forEach(r -> {
                // Several needs of one row input landing on one table from the row's are one
                // predicate, FILTER_CONDITION_PATHS_DIVERGE refusing needs that reach it by different
                // steps: the first by target type is kept, so the method is called once.
                var seen = new HashSet<List<String>>();
                var applied = new ArrayList<Applied>();
                for (var k : r.value9()) {
                    var filled = k.value7().map(x -> new Fill(x.value1(), x.value2(), x.value3(),
                        x.value4(), x.value5(), x.value5() == null ? null : paths.get(x.value5()), x.value6(),
                        Boolean.TRUE.equals(x.value7()), x.value8(), x.value9(), x.value10(),
                        Boolean.TRUE.equals(x.value11()), x.value12(), x.value13()));
                    if (!seen.add(List.of(k.value1(), k.value9()))) continue;
                    var reached = k.value8() == null ? List.<Step>of()
                        : steps.getOrDefault(List.of(k.value1(), k.value8()), List.of());
                    applied.add(new Applied(new Call(k.value1(), k.value2(), k.value4(), k.value5(), k.value6(),
                        filled, paths.get(k.value1()), reached), Boolean.TRUE.equals(k.value3()), k.value8()));
                }
                // An override: true written on a condition suppresses the terms at its occurrence and
                // under it, read as written.
                var overriding = applied.stream().filter(Applied::override).map(x -> x.call().coordinate()).toList();
                var raws = r.value8().stream()
                    .map(t -> new Raw(t.value1(), t.value2() == null ? null : new Column(t.value9(), t.value2(),
                        t.value3(), t.value4()), t.value5(), t.value6() == null ? 0 : t.value6(),
                        Boolean.TRUE.equals(t.value7()), t.value8(), t.value10(), t.value11(), t.value12(),
                        t.value13()))
                    .filter(raw -> overriding.stream().noneMatch(at -> under(raw.coordinate(), at, parents)))
                    .toList();
                // A term and its occurrence's own call reached over the same need's steps are paired,
                // one EXISTS holding both; the call is then not repeated among the row's calls, and
                // the occurrence's terms over its other needs, the same predicate, are dropped.
                var paired = new java.util.HashMap<String, Applied>();
                for (var a : applied) {
                    if (a.targetType() == null || a.call().steps().isEmpty()) continue;
                    if (raws.stream().anyMatch(raw -> raw.coordinate().equals(a.call().coordinate())
                            && a.targetType().equals(raw.targetType()) && raw.lists().isEmpty())) {
                        paired.put(a.call().coordinate(), a);
                    }
                }
                var written = raws.stream()
                    .filter(raw -> !paired.containsKey(raw.coordinate())
                        || paired.get(raw.coordinate()).targetType().equals(raw.targetType()))
                    .map(raw -> new Term(raw.coordinate(), paths.get(raw.coordinate()), raw.column(), raw.conversion(),
                        raw.nodeIdBindings(), raw.lookupKey(), raw.origin(),
                        steps.getOrDefault(List.of(raw.coordinate(), String.valueOf(raw.targetType())), List.of()),
                        raw.landingRecordClass(), raw.lists(), raw.members(), facets.get(raw.coordinate()),
                        Optional.ofNullable(paired.get(raw.coordinate())).map(Applied::call)))
                    .toList();
                var made = applied.stream().filter(a -> !paired.containsValue(a)).map(Applied::call).toList();
                out.add(new Row(r.value1(), r.value10(), r.value2(),
                    new KeyedTables.Table(r.value3(), r.value4(), r.value5(), r.value6(), r.value7()), written, made,
                    r.value14(), r.value15(),
                    r.value11(), r.value12(), r.value13(),
                    Boolean.TRUE.equals(r.value16()) ? Optional.of(keyed(keys, r.value1())) : Optional.empty()));
            });
        return out;
    }

    /**
     * The keys {@code coordinate}'s method takes. The store writes the fill the signature states
     * only where the producer's lift is read off the parent's key columns, so a lift is always there.
     */
    private static Keys keyed(Map<String, Keys> keys, String coordinate) {
        var found = keys.get(coordinate);
        if (found == null) {
            throw new IllegalStateException("Graphitron generator bug: the condition of " + coordinate
                + " takes its batch's keys, and the store states no lift keyed on a primary key for it");
        }
        return found;
    }

    /**
     * Each child producer's batch keys read off its parent's key columns, by the producer's coordinate:
     * the key's table and its columns in key order.
     */
    private static Map<String, Keys> keys(StoreHandle store) {
        var l = GRAPHITRON_OCCURRENCE_SOURCE_KEY;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var kc = SQL_CONSTRAINT_COLUMN;
        var c = SQL_COLUMN;
        var columns = multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE)
                .from(kc)
                .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .where(kc.SOURCE_NAME.eq(l.KEY_SOURCE_NAME), kc.TABLE_SCHEMA.eq(l.KEY_SCHEMA),
                    kc.TABLE_NAME.eq(l.KEY_TABLE), kc.CONSTRAINT_NAME.eq(l.KEY_CONSTRAINT))
                .orderBy(kc.POSITION))
            .convertFrom(r -> r.map(Records.mapping(KeyedTables.Column::new)));
        var out = new LinkedHashMap<String, Keys>();
        store.dsl()
            .select(l.COORDINATE, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, t.JOOQ_NAME, t.RECORD_CLASS_FQN,
                columns)
            .from(l)
            .join(t).on(t.SOURCE_NAME.eq(l.KEY_SOURCE_NAME), t.TABLE_SCHEMA.eq(l.KEY_SCHEMA),
                t.TABLE_NAME.eq(l.KEY_TABLE))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(l.GRAPH_NAME.eq(store.graphName()), l.READ.eq("COLUMNS"), l.KEY_CONSTRAINT.isNotNull())
            .forEach(r -> out.put(r.value1(), new Keys(
                new KeyedTables.Table(r.value2(), r.value3(), r.value4(), r.value5(), r.value6()), r.value7())));
        return out;
    }

    /** Whether {@code coordinate} is {@code ancestor} or hangs under it. */
    private static boolean under(String coordinate, String ancestor, Map<String, String> parents) {
        for (var at = coordinate; at != null; at = parents.get(at)) {
            if (at.equals(ancestor)) return true;
        }
        return false;
    }

    /** The facet each faceted occurrence's filter value arrives through belongs to, by that input field. */
    private static Map<String, String> facets(StoreHandle store) {
        var f = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        var out = new java.util.HashMap<String, String>();
        store.dsl().select(f.FILTER_COORDINATE, f.FACET_NAME).from(f)
            .where(f.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> out.put(r.value1(), r.value2()));
        return out;
    }

    /** Each argument and input-field occurrence's parent. */
    private static Map<String, String> parents(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var out = new java.util.HashMap<String, String>();
        store.dsl().select(o.COORDINATE, o.PARENT_COORDINATE).from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.in("FIELD_ARGUMENT", "INPUT_FIELD"))
            .forEach(r -> out.put(r.value1(), r.value2()));
        return out;
    }

    /** Every join path's steps in order, by the need's coordinate and target type. */
    private static Map<List<String>, List<Step>> steps(StoreHandle store) {
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var jc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var jm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var jr = GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        var pairs = multiset(
            select(fc.JOOQ_NAME, tc.JOOQ_NAME)
                .from(jc)
                .join(fc).on(fc.SOURCE_NAME.eq(jc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(jc.FROM_SCHEMA),
                    fc.TABLE_NAME.eq(jc.FROM_TABLE), fc.COLUMN_NAME.eq(jc.FROM_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(jc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(jc.TO_SCHEMA),
                    tc.TABLE_NAME.eq(jc.TO_TABLE), tc.COLUMN_NAME.eq(jc.TO_COLUMN))
                .where(jc.GRAPH_NAME.eq(js.GRAPH_NAME), jc.COORDINATE.eq(js.COORDINATE),
                    jc.TARGET_TYPE.eq(js.TARGET_TYPE), jc.POSITION.eq(js.POSITION))
                .orderBy(jc.ORDINAL))
            .convertFrom(r -> r.map(Records.mapping(Pair::new)));
        var routine = field(exists(selectOne().from(jr).where(jr.GRAPH_NAME.eq(js.GRAPH_NAME),
            jr.COORDINATE.eq(js.COORDINATE), jr.TARGET_TYPE.eq(js.TARGET_TYPE), jr.POSITION.eq(js.POSITION))));
        var out = new LinkedHashMap<List<String>, List<Step>>();
        store.dsl()
            .select(js.COORDINATE, js.TARGET_TYPE, js.POSITION, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN,
                t.JOOQ_NAME, t.RECORD_CLASS_FQN, pairs, jm.METHOD_CLASS_NAME, jm.METHOD_NAME, routine)
            .from(js)
            .join(t).on(t.SOURCE_NAME.eq(js.TO_SOURCE_NAME), t.TABLE_SCHEMA.eq(js.TO_SCHEMA), t.TABLE_NAME.eq(js.TO_TABLE))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .leftJoin(jm).on(jm.GRAPH_NAME.eq(js.GRAPH_NAME), jm.COORDINATE.eq(js.COORDINATE),
                jm.TARGET_TYPE.eq(js.TARGET_TYPE), jm.POSITION.eq(js.POSITION))
            .where(js.GRAPH_NAME.eq(store.graphName()))
            .orderBy(js.COORDINATE, js.TARGET_TYPE, js.POSITION)
            .forEach(r -> out.computeIfAbsent(List.of(r.value1(), r.value2()), k -> new ArrayList<>())
                .add(new Step(r.value3(), new KeyedTables.Table(r.value4(), r.value5(), r.value6(), r.value7(), r.value8()),
                    r.value9(), r.value10() == null ? null : new StepMethod(r.value10(), r.value11()),
                    Boolean.TRUE.equals(r.value12()))));
        return out;
    }
}
