package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A read of participants each on a table of its own, in two statements, whether a root's or a child's:
 * a {@code UNION ALL} of one narrow branch per participant, selecting the participant's name and its
 * row's key (a child's also its parent's position), ordered and, for a connection, paged; then each
 * participant's rows looked up on its table by their keys and selected as its type selects them, each
 * written at its position in the first statement. A root and a child order their rows alike: by any
 * columns an order the author states sorts by, then by the participant's name, compared as the database
 * compares text, then by the row's key, which with no stated order is Graphitron 9.4's order. A page
 * with no stated order carries Graphitron 9.4's cursor, the participant's name and the row's key; one
 * whose order sorts by columns of the participants' tables carries every value it seeks on.
 *
 * <p>A root and a child over the same participants read them alike ({@link ParticipantsQuery}) and render
 * the same statements, order, cursor and lookups; they differ only in where each participant's rows are
 * read from, its table whole or from the batch's keys along its lift, and in how the rows are handed
 * back.
 */
public final class ParticipantsPage {

    private ParticipantsPage() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName TABLE = ClassName.get("org.jooq", "Table");
    private static final ClassName SORT_FIELD = ClassName.get("org.jooq", "SortField");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName HASH_MAP = ClassName.get("java.util", "HashMap");
    private static final ClassName STREAM = ClassName.get("java.util.stream", "Stream");
    /** The label of a parent's row's number in its page, of a page over participants on tables of their own. */
    private static final String ROW_NUMBER = "__rn__";
    private static final ClassName TOO_MANY_ROWS = ClassName.get("org.jooq.exception", "TooManyRowsException");
    private static final TypeName ANY_FIELD = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName LIST_OF_RECORD = ParameterizedTypeName.get(LIST, RECORD);
    private static final TypeName LIST_OF_FIELD = ParameterizedTypeName.get(LIST, ANY_FIELD);
    private static final TypeName LIST_OF_SORT_FIELD = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(SORT_FIELD, WildcardTypeName.subtypeOf(Object.class)));
    private static final TypeName ANY_TABLE = ParameterizedTypeName.get(TABLE, WildcardTypeName.subtypeOf(Object.class));
    static final TypeName STAGE = ParameterizedTypeName.get(RESULT, WildcardTypeName.subtypeOf(RECORD));

    /** The label of a participant key's column at {@code position} in the first statement. */
    static String keyLabel(int position) {
        return "__pk" + position + "__";
    }

    /** The label of the column a stated order sorts by at {@code slot} in the first statement. */
    static String slotLabel(int slot) {
        return "__ord" + slot + "__";
    }

    /** What a participant's lookup selects for a page's cursor: nothing, outside a page. */
    enum Cursor { NONE, PAGE }

    /**
     * The value a root over participants on tables of their own answers: its connection, its records,
     * or its one record.
     */
    public static TypeName valueTypeOf(RootQuery.MultiTable root, RootReadEmitter.Names names,
                                       ConnectionsQuery.FieldConnection connection) {
        if (root.pageSize() != null) {
            return ConnectionConstruction.classOf(names.connectionHelper(), connection);
        }
        return root.list() ? LIST_OF_RECORD : RECORD;
    }

    /**
     * The body of a root over participants on tables of their own, {@code <field>$Rows(DSLContext dsl,
     * DataFetchingEnvironment env)}, and its lookups. A node-id argument its participants decode as
     * different node types is checked first: an id none of them decodes is the client's mistake, not an
     * empty answer. Each branch reads its participant's table under that table's condition method. A
     * list reads every row; a record at most two, a second refused by jOOQ's
     * {@code TooManyRowsException}, as Graphitron 9.4 refused it; a connection one page, counted over the
     * same branches. {@code routed} is whether the root's connection is the one its frame states, which
     * its count reads on.
     *
     * <pre>{@code
     * public static Connections.QueryOccupantsConnection occupants$Rows(DSLContext dsl, DataFetchingEnvironment env) {
     *     Customer customerTable = Tables.CUSTOMER;
     *     Condition customerCondition = QueryConditions.occupantsParticipant_CustomerCondition(customerTable, env.getArguments());
     *     ... staff likewise ...
     *     Field<String> typeName = DSL.field(DSL.name("__typename"), String.class);
     *     Field<?> key0 = DSL.field(DSL.name("__pk0__"), ConnectionHelper.withoutGenerator(Tables.CUSTOMER.CUSTOMER_ID.getDataType()));
     *     List<SortField<?>> orderBy = List.of(typeName.asc(), key0.asc());
     *     List<Field<?>> cursorColumns = List.of(typeName, key0);
     *     ConnectionHelper.PageRequest page = ConnectionHelper.typedPageRequest(first, last, after, before, 10, orderBy, cursorColumns, List.of());
     *     Table<?> pages = dsl.select(DSL.inline("Customer").as("__typename"), customerTable.CUSTOMER_ID.as("__pk0__"))
     *         .from(customerTable).where(customerCondition).unionAll(<staff's branch>).asTable("pages");
     *     Result<? extends Record> stage = dsl.select().from(pages).orderBy(page.effectiveOrderBy()).seek(page.seekFields()).limit(page.limit()).fetch();
     *     Record[] looked = new Record[stage.size()];
     *     occupants$Rows$Customer(stage, env, dsl, looked, page.extraFields());
     *     ...
     * }
     * }</pre>
     */
    public static RootReadEmitter.Rendered root(RootQuery.MultiTable root, RootReadEmitter.Names names,
                                                ConnectionsQuery.FieldConnection connection, boolean routed) {
        String bodyName = names.launcherMethod(root.parentType(), root.fieldName());
        boolean paged = root.pageSize() != null;
        var method = MethodSpec.methodBuilder(bodyName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueTypeOf(root, names, connection))
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ENV, "env");
        var participants = root.participants();
        method.addCode(guard(participants.dispatches(), names.outputPackage()));
        var slots = Slot.of(root.ordered());
        var statements = statements(method, root.coordinate(), root.parentType(), root.fieldName(), participants,
            new Scope.Root(slots), names, bodyName, paged, new HashSet<>());
        int arity = columns(method, root.coordinate(), participants, slots, names);
        order(method, root.ordered(), slots, arity);
        var selects = statements.selects();
        var helpers = statements.helpers();
        var helper = names.connectionHelper();
        boolean typed = slots.isEmpty();
        if (!paged) {
            var statement = CodeBlock.builder().add("$L", union(selects)).indent()
                .add("\n.orderBy(orderBy)");
            if (!root.list()) {
                // Two rows at most, so a second is refused without reading every row.
                statement.add("\n.limit(2)");
            }
            method.addStatement("$T stage = $L\n.fetch()", STAGE, statement.unindent().build());
            if (!root.list()) {
                method.beginControlFlow("if (stage.size() > 1)")
                    .addStatement("throw new $T($S)", TOO_MANY_ROWS,
                        "A field answering one row reached several, so no one of them is its answer")
                    .endControlFlow();
            }
            looked(method, helpers, false);
            method.addStatement(root.list() ? "return rows" : "return rows.isEmpty() ? null : rows.get(0)");
            return new RootReadEmitter.Rendered(method.build(), helpers);
        }
        pageRequest(method, helper, typed ? "typedPageRequest" : "pageRequest", root.pageSize());
        method.addStatement("$T pages = $L\n.asTable($S)", ANY_TABLE, union(selects), "pages")
            .addStatement("$T stage", STAGE)
            .beginControlFlow("if ($L)", ConnectionConstruction.readsPage(helper, connection))
            .addStatement("stage = dsl.select().from(pages)\n.orderBy(page.effectiveOrderBy())\n.seek(page.seekFields())"
                + "\n.limit(page.limit())\n.fetch()")
            .nextControlFlow("else")
            .addStatement("stage = dsl.newResult()")
            .endControlFlow();
        looked(method, helpers, true);
        var count = ConnectionConstruction.countOf(CodeBlock.of("new $T(pages, $T.noCondition()).count($L)",
            helper.nestedClass("Scoped"), DSL,
            ConnectionConstruction.closureDsl(helper, routed, ConnectionConstruction.COUNT_ENV)));
        method.addStatement("return $L", typed
            ? ConnectionConstruction.buildTyped(helper, connection, "rows", count)
            : ConnectionConstruction.build(helper, connection, "rows", count, null));
        return new RootReadEmitter.Rendered(method.build(), helpers);
    }

    /**
     * The rest of a child's load over participants on tables of their own, after the batch's keys are
     * declared as {@code input} and {@code parents}: the same statements a root over them reads, each
     * reached from the parents' keys along its participant's lift and numbered by parent, in Graphitron
     * 9.4's order, the participant's name and then its row's key. A list hands each parent its rows, or
     * its one row; a connection each parent's page, past the cursor and up to the page's limit, numbered
     * per parent, its count every parent's rows over the participants' tables, one statement grouped by
     * parent the first time one is read.
     *
     * <pre>{@code
     * PageRequest page = ConnectionHelper.typedPageRequest(first, last, after, before, 5, orderBy, cursorColumns, List.of());
     * Table<?> ranked = dsl.select(pages.asterisk(), DSL.rowNumber().over(DSL.partitionBy(<__idx__>).orderBy(page.effectiveOrderBy())).as("__rn__"))
     *     .from(<every participant's branch, UNION ALL>.asTable("pages"))
     *     .orderBy(page.effectiveOrderBy()).seek(page.seekFields()).asTable("ranked");
     * Result<Record> stage = dsl.select().from(ranked).where(<__rn__> <= page.limit()).orderBy(<__idx__>, <__rn__>).fetch();
     * }</pre>
     */
    static RootReadEmitter.Rendered child(MethodSpec.Builder method, ChildLoadQuery.Load load,
                                          ChildLoadQuery.OnTables over, RootReadEmitter.Names names,
                                          ConnectionsQuery.FieldConnection connection, String bodyName,
                                          TypeName keyType, TypeName valueType) {
        var page = load.page();
        boolean paged = load.shape() == ChildLoadQuery.Shape.CONNECTION;
        if (page.faceted()) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " facets over participants on tables of their own, which no producer buckets");
        }
        if (paged && page.dispatch() != null) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " an order over participants on tables of their own, whose page is in"
                + " Graphitron 9.4's order alone");
        }
        var participants = ((PageValues.OnTables) page.selection()).participants();
        // An id no participant decodes is refused before any statement runs, as at the root.
        method.addCode(guard(participants.dispatches(), names.outputPackage()));
        var statements = statements(method, load.coordinate(), page.parentType(), page.fieldName(), participants,
            new Scope.Child(over), names, bodyName, paged, new HashSet<>(Set.of(ChildLoadEmitter.INPUT)));
        int arity = columns(method, load.coordinate(), participants, List.of(), names);
        order(method, null, List.of(), arity);
        var helpers = statements.helpers();
        var index = CodeBlock.of("$T.field($T.name($S), $T.class)", DSL, DSL, KeyedValues.INDEX, Integer.class);
        if (!paged) {
            method.addStatement("$T stage = $L\n.orderBy($T.concat($T.of($L.asc()), orderBy.stream()).toList())\n.fetch()",
                STAGE, union(statements.selects()), STREAM, STREAM, index);
            lookedByParent(method, helpers, false);
            method.addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP);
            ChildLoadEmitter.answer(method, load);
            return new RootReadEmitter.Rendered(method.build(), helpers);
        }
        var helper = names.connectionHelper();
        pageRequest(method, helper, "typedPageRequest", page.pageSize());
        method.addStatement("$T stage", STAGE)
            .beginControlFlow("if ($L)", ConnectionConstruction.readsPage(helper, connection))
            .addStatement("$T pages = $L\n.asTable($S)", ANY_TABLE, union(statements.selects()), "pages")
            .addStatement("$T ranked = dsl.select(pages.asterisk(), $T.rowNumber().over($T.partitionBy($L)"
                    + ".orderBy(page.effectiveOrderBy())).as($S))\n"
                    + ".from(pages)\n.orderBy(page.effectiveOrderBy())\n.seek(page.seekFields())\n.asTable($S)",
                ANY_TABLE, DSL, DSL, index, ROW_NUMBER, "ranked")
            .addStatement("stage = dsl.select().from(ranked)\n"
                    + ".where(ranked.field($S, $T.class).le(page.limit()))\n"
                    + ".orderBy(ranked.field($S), ranked.field($S))\n.fetch()",
                ROW_NUMBER, Integer.class, KeyedValues.INDEX, ROW_NUMBER)
            .nextControlFlow("else")
            .addStatement("stage = dsl.newResult()")
            .endControlFlow();
        lookedByParent(method, helpers, true);
        // Every parent's count over the participants' tables, one statement grouped by parent the first
        // time one is read.
        var batchCounts = helper.nestedClass("BatchCounts");
        method.addStatement("$T countSource = $L\n.asTable($S)", ANY_TABLE, union(statements.counts()), "countSource")
            .addStatement("$T batchCounts = new $T(countSource, countSource.field($S, $T.class), parents.size())",
                batchCounts, batchCounts, KeyedValues.INDEX, Integer.class);
        boolean routed = load.connection().isPresent();
        var count = ConnectionConstruction.countOf(CodeBlock.of("batchCounts.slot(slot).count($L)",
            ConnectionConstruction.closureDsl(helper, routed, ConnectionConstruction.COUNT_ENV)));
        method.addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP)
            .beginControlFlow("for (int i = 0; i < parents.size(); i++)")
            .addStatement("int slot = i")
            .addStatement("$T pageRows = byParent.get(i)", LIST_OF_RECORD)
            .addStatement("out.put(parents.get(i), $L)", ConnectionConstruction.buildTyped(helper, connection,
                "pageRows", count))
            .endControlFlow()
            .addStatement("return out");
        return new RootReadEmitter.Rendered(method.build(), helpers);
    }

    /**
     * Where a read over participants on tables of their own reads each participant's rows from: its
     * table whole at a root, any stated order sorting by {@code slots}; or, under a parent, from the
     * parents' keys along each participant's lift ({@code reads}), each row numbered by its parent.
     */
    private sealed interface Scope {
        record Root(List<Slot> slots) implements Scope {}

        record Child(ChildLoadQuery.OnTables reads) implements Scope {}
    }

    /**
     * The first statement's parts, one per participant: its select, and under a parent its count source,
     * the parent's number alone; and the lookup each participant's rows take on its table.
     */
    private record Statements(List<CodeBlock> selects, List<CodeBlock> counts, List<MethodSpec> helpers) {}

    /**
     * Each participant's statement of the first read, declaring the participant's table, its condition,
     * the condition method its table has, under a parent with the batch's keys, and its correlation to
     * those keys: the participant's name and its row's key, under a parent first its parent's number, at
     * a root then each order slot's column.
     */
    private static Statements statements(MethodSpec.Builder method, String coordinate, String parentType,
                                         String fieldName, ParticipantsQuery participants, Scope scope,
                                         RootReadEmitter.Names names, String bodyName, boolean paged,
                                         Set<String> locals) {
        int arity = participants.branches().getFirst().table().primaryKeyColumns().size();
        var selects = new ArrayList<CodeBlock>();
        var counts = new ArrayList<CodeBlock>();
        var helpers = new ArrayList<MethodSpec>();
        for (int i = 0; i < participants.branches().size(); i++) {
            var branch = participants.branches().get(i);
            var keyColumns = branch.table().primaryKeyColumns();
            if (keyColumns.size() != arity || arity == 0) {
                throw new IllegalStateException("Graphitron generator bug (read over participants): the participants of "
                    + coordinate + " have keys of different arity, or none, which the store refuses as"
                    + " PARTICIPANT_KEYS_DIFFER_IN_ARITY");
            }
            String prefix = Character.toLowerCase(branch.typeName().charAt(0)) + branch.typeName().substring(1);
            var declarations = CodeBlock.builder();
            String table;
            String anchor = null;
            CodeBlock from;
            if (scope instanceof Scope.Child child) {
                // The table the participant's lift binds, then the hops on to the participant's own table.
                var path = child.reads().pathOf(branch.typeName());
                var start = RootReadEmitter.table(path.anchor(), locals, String.valueOf(i));
                declarations.add(start.declarations());
                anchor = start.terminal();
                var joined = RootReadEmitter.join(declarations, locals, anchor, path.hops(), coordinate);
                table = joined.terminal();
                from = joined.from();
            } else {
                var start = RootReadEmitter.table(branch.table(), locals, String.valueOf(i));
                declarations.add(start.declarations());
                table = start.terminal();
                from = start.from();
            }
            declarations.addStatement("$T $LCondition = $L", CONDITION, prefix, branch.condition() == null
                ? CodeBlock.of("$T.noCondition()", DSL)
                : RootReadEmitter.participantConditionCall(parentType, fieldName, branch.typeName(), branch.condition(),
                    names, table, scope instanceof Scope.Child));
            var fields = new ArrayList<CodeBlock>();
            var slotColumns = new ArrayList<ColumnRef>();
            var joinInput = CodeBlock.of("");
            if (scope instanceof Scope.Child child) {
                var on = new ArrayList<CodeBlock>();
                for (var pair : child.reads().pathOf(branch.typeName()).correlation()) {
                    on.add(CodeBlock.of("$L.$L.eq($L.field($S, $L.$L.getDataType()))", anchor, pair.base().javaName(),
                        ChildLoadEmitter.INPUT, pair.key().sqlName(), anchor, pair.base().javaName()));
                }
                var chain = CodeBlock.builder().add("$L", on.getFirst());
                on.stream().skip(1).forEach(term -> chain.add(".and($L)", term));
                declarations.addStatement("$T $LCorrelation = $L", CONDITION, prefix, chain.build());
                var index = CodeBlock.of("$L.as($S)", KeyedValues.index(ChildLoadEmitter.INPUT), KeyedValues.INDEX);
                fields.add(index);
                joinInput = CodeBlock.of("\n.join($L).on($LCorrelation)", ChildLoadEmitter.INPUT, prefix);
                counts.add(CodeBlock.of("dsl.select($L)\n.from($L)$L\n.where($LCondition)", index, from, joinInput,
                    prefix));
            }
            fields.add(CodeBlock.of("$T.inline($S).as($S)", DSL, branch.typeName(), QueryNodeEmitter.TYPENAME_COLUMN));
            for (int k = 0; k < arity; k++) {
                fields.add(CodeBlock.of("$L.$L.as($S)", table, keyColumns.get(k).javaName(), keyLabel(k)));
            }
            if (scope instanceof Scope.Root(var slots)) {
                for (var slot : slots) {
                    var column = slot.columnOf(branch.typeName(), coordinate);
                    slotColumns.add(column);
                    fields.add(CodeBlock.of("$L.$L.as($S)", table, column.javaName(), slotLabel(slot.ordinal())));
                }
            }
            method.addCode(declarations.build());
            selects.add(CodeBlock.of("dsl.select($L)\n.from($L)$L\n.where($LCondition)", CodeBlock.join(fields, ", "),
                from, joinInput, prefix));
            helpers.add(lookup(branch, participants.typed().get(i), names, bodyName + "$" + branch.typeName(),
                paged ? Cursor.PAGE : Cursor.NONE, slotColumns));
        }
        return new Statements(selects, counts, helpers);
    }

    /**
     * The fields the order and the cursor read off the first statement, {@code typeName}, {@code key<k>}
     * and {@code slot<s>}, each typed by the first participant's column less its generator, which the
     * derived table has no owning table to run; the key's arity.
     */
    private static int columns(MethodSpec.Builder method, String coordinate, ParticipantsQuery participants,
                               List<Slot> slots, RootReadEmitter.Names names) {
        var first = participants.branches().getFirst();
        var keyTypes = first.table().primaryKeyColumns();
        var helper = names.connectionHelper();
        method.addStatement("$T<$T> typeName = $T.field($T.name($S), $T.class)", FIELD, String.class, DSL, DSL,
            QueryNodeEmitter.TYPENAME_COLUMN, String.class);
        for (int k = 0; k < keyTypes.size(); k++) {
            method.addStatement("$T key$L = $T.field($T.name($S), $T.withoutGenerator($T.$L.$L.getDataType()))", ANY_FIELD,
                k, DSL, DSL, keyLabel(k), helper, CatalogRefs.constantsClass(first.table()), first.table().javaFieldName(),
                keyTypes.get(k).javaName());
        }
        for (var slot : slots) {
            var column = slot.columnOf(first.typeName(), coordinate);
            method.addStatement("$T slot$L = $T.field($T.name($S), $T.withoutGenerator($T.$L.$L.getDataType()))",
                ANY_FIELD, slot.ordinal(), DSL, DSL, slotLabel(slot.ordinal()), helper,
                CatalogRefs.constantsClass(first.table()), first.table().javaFieldName(), column.javaName());
        }
        return keyTypes.size();
    }

    /** The page the request asks for, its cursor read as {@code request} reads it, over {@code orderBy}. */
    private static void pageRequest(MethodSpec.Builder method, ClassName helper, String request, Integer pageSize) {
        method.addStatement("Integer first = env.getArgument($S)", "first")
            .addStatement("Integer last = env.getArgument($S)", "last")
            .addStatement("String after = env.getArgument($S)", "after")
            .addStatement("String before = env.getArgument($S)", "before")
            .addStatement("$T page = $T.$L(first, last, after, before, $L, orderBy, cursorColumns, $T.of())",
                helper.nestedClass("PageRequest"), helper, request, pageSize, LIST);
    }

    /**
     * The first statement's rows looked up on their participants' tables, each written at its
     * position, then each parent's rows in the first statement's order: {@code byParent}.
     */
    private static void lookedByParent(MethodSpec.Builder method, List<MethodSpec> helpers, boolean paged) {
        method.addStatement("$T[] looked = new $T[stage.size()]", RECORD, RECORD);
        for (var helper : helpers) {
            method.addStatement(paged ? "$N(stage, env, dsl, looked, page.extraFields())" : "$N(stage, env, dsl, looked)",
                helper);
        }
        method.addStatement("$T<$T> byParent = new $T<>(parents.size())", LIST, LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for (int i = 0; i < parents.size(); i++) byParent.add(new $T<>())", ARRAY_LIST)
            .addComment("A row gone between the two statements answers nothing.")
            .addStatement("for (int s = 0; s < looked.length; s++) if (looked[s] != null) byParent.get(stage.get(s).get($S,"
                + " $T.class)).add(looked[s])", KeyedValues.INDEX, Integer.class);
    }

    /**
     * One column a stated order of a root sorts by, at its position in the first statement: each
     * participant's column there, and whether any is nullable, which sorts it {@code NULLS LAST}. Orders
     * sorting by the same columns share a slot.
     */
    private record Slot(int ordinal, Map<String, ColumnRef> byType, boolean nullable) {

        /** The slots {@code ordered}'s orders sort by, in the order they are first sorted by. */
        static List<Slot> of(RootQuery.Ordered ordered) {
            var out = new ArrayList<Slot>();
            if (ordered == null) {
                return out;
            }
            var orders = new ArrayList<>(ordered.named());
            orders.add(ordered.base());
            for (var order : orders) {
                for (var position : order.positions()) {
                    slotOf(out, position);
                }
            }
            return out;
        }

        static Slot slotOf(List<Slot> slots, RootQuery.Position position) {
            var byType = new LinkedHashMap<String, ColumnRef>();
            boolean nullable = false;
            for (var entry : position.keyByType().entrySet()) {
                byType.put(entry.getKey(), entry.getValue().column());
                nullable |= entry.getValue().nullable();
            }
            for (var slot : slots) {
                if (slot.byType().equals(byType)) {
                    return slot;
                }
            }
            var slot = new Slot(slots.size(), byType, nullable);
            slots.add(slot);
            return slot;
        }

        ColumnRef columnOf(String typeName, String coordinate) {
            var column = byType.get(typeName);
            if (column == null) {
                throw new IllegalStateException("Graphitron generator bug (root order across participants): an order of "
                    + coordinate + " states no column of participant " + typeName + ", where ORDER_POSITIONS_DISAGREE"
                    + " refuses an order whose positions do not line up across the participants' tables");
            }
            return column;
        }
    }

    /**
     * {@code orderBy} and {@code cursorColumns}, the order the first statement is read in and the
     * columns a page's cursor carries: the order the request chooses, else the default, each stated
     * order's columns first, then the participant's name and the row's key. The name and key follow the
     * order's own direction where it sorts by the keys alone, and otherwise ascend; a request's
     * descending direction turns every term, so it reads the exact reverse of the ascending order.
     */
    private static void order(MethodSpec.Builder method, RootQuery.Ordered ordered, List<Slot> slots, int arity) {
        method.addStatement("$T orderBy", LIST_OF_SORT_FIELD)
            .addStatement("$T cursorColumns", LIST_OF_FIELD);
        if (ordered == null) {
            assign(method, new RootQuery.Order(null, "ASC", List.of()), null, slots, arity);
            return;
        }
        var argument = ordered.argument();
        if (argument == null) {
            assign(method, ordered.base(), null, slots, arity);
            return;
        }
        method.addStatement("$T<$T, $T> orderArg = env.getArgument($S)", MAP, String.class, Object.class, argument.name());
        method.beginControlFlow("if (orderArg == null)");
        assign(method, ordered.base(), null, slots, arity);
        method.endControlFlow();
        method.beginControlFlow("else")
            .addStatement("$T sort = ($T) orderArg.get($S)", String.class, String.class, argument.sortField())
            .addStatement("boolean desc = $S.equals(orderArg.get($S))", "DESC", argument.directionField());
        boolean firstArm = true;
        for (var order : ordered.named()) {
            if (firstArm) {
                method.beginControlFlow("if ($S.equals(sort))", order.name());
                firstArm = false;
            } else {
                method.nextControlFlow("else if ($S.equals(sort))", order.name());
            }
            assign(method, order, CodeBlock.of("desc"), slots, arity);
        }
        if (firstArm) {
            assign(method, ordered.base(), null, slots, arity);
        } else {
            method.nextControlFlow("else");
            assign(method, ordered.base(), null, slots, arity);
            method.endControlFlow();
        }
        method.endControlFlow();
    }

    /** {@code orderBy} and {@code cursorColumns} for {@code order}, turned where {@code flip} holds. */
    private static void assign(MethodSpec.Builder method, RootQuery.Order order, CodeBlock flip, List<Slot> slots,
                               int arity) {
        var sorts = new ArrayList<CodeBlock>();
        var columns = new ArrayList<CodeBlock>();
        for (var position : order.positions()) {
            var slot = Slot.slotOf(new ArrayList<>(slots), position);
            String local = "slot" + slot.ordinal();
            sorts.add(sortTerm(local, position.direction(), slot.nullable(), flip));
            columns.add(CodeBlock.of("$L", local));
        }
        String tie = order.positions().isEmpty() && order.keyDirection() != null ? order.keyDirection() : "ASC";
        sorts.add(sortTerm("typeName", tie, false, flip));
        columns.add(CodeBlock.of("typeName"));
        for (int k = 0; k < arity; k++) {
            sorts.add(sortTerm("key" + k, tie, false, flip));
            columns.add(CodeBlock.of("key$L", k));
        }
        method.addStatement("orderBy = $T.of($L)", LIST, CodeBlock.join(sorts, ", "))
            .addStatement("cursorColumns = $T.of($L)", LIST, CodeBlock.join(columns, ", "));
    }

    private static CodeBlock sortTerm(String local, String direction, boolean nullable, CodeBlock flip) {
        String nulls = nullable ? ".nullsLast()" : "";
        String written = "DESC".equals(direction) ? "desc" : "asc";
        if (flip == null) {
            return CodeBlock.of("$L.$L()$L", local, written, nulls);
        }
        String reversed = "desc".equals(written) ? "asc" : "desc";
        return CodeBlock.of("($L ? $L.$L()$L : $L.$L()$L)", flip, local, reversed, nulls, local, written, nulls);
    }

    /**
     * The check ahead of the first statement for each node-id argument the participants decode as
     * different node types: an id, or an element of a list of ids, that no participant's decode reads
     * is refused with the client error naming the candidates. A null element is no id at all, and
     * matches no row rather than failing.
     */
    static CodeBlock guard(List<RootQuery.Dispatch> dispatches, String outputPackage) {
        var code = CodeBlock.builder();
        var encoder = ClassName.get(outputPackage + ".util", "NodeIdEncoder");
        for (var dispatch : dispatches) {
            String wire = dispatch.argument() + "NodeIdWire";
            code.addStatement("$T $L = env.getArguments().get($S)", Object.class, wire, dispatch.argument());
            String element = wire;
            if (dispatch.list()) {
                element = dispatch.argument() + "NodeId";
                code.beginControlFlow("if ($L instanceof $T<?> $LList)", wire, LIST, wire)
                    .beginControlFlow("for ($T $L : $LList)", Object.class, element, wire);
            }
            var decodes = new ArrayList<CodeBlock>();
            var typeIds = new ArrayList<String>();
            var nodeTypes = new java.util.LinkedHashSet<String>();
            for (var decode : dispatch.byParticipant().values()) {
                decodes.add(CodeBlock.of("$T.$L($LText) != null", encoder, NodeIdHelperNames.decode(decode.nodeType()),
                    element));
                typeIds.add(decode.typeId());
                nodeTypes.add(decode.nodeType());
            }
            code.beginControlFlow("if ($L != null && !($L instanceof String $LText && ($L)))", element, element, element,
                CodeBlock.join(decodes, " || "));
            code.add(NodeIdDecodeFailure.multiCandidateThrowStatement(outputPackage, encoder, typeIds,
                String.join(", ", nodeTypes), element));
            code.endControlFlow();
            if (dispatch.list()) {
                code.endControlFlow().endControlFlow();
            }
        }
        return code.build();
    }

    /** {@code selects}, one statement per participant, as one {@code UNION ALL}. */
    static CodeBlock union(List<CodeBlock> selects) {
        var union = CodeBlock.builder().add("$L", selects.getFirst()).indent();
        for (var select : selects.subList(1, selects.size())) {
            union.add("\n.unionAll($L)", select);
        }
        return union.unindent().build();
    }

    /**
     * The first statement's rows looked up on their participants' tables, each written at its
     * position, then the rows in the first statement's order, a row gone between the two statements
     * answering nothing: {@code rows}. A page's lookups select its cursor's columns.
     */
    private static void looked(MethodSpec.Builder method, List<MethodSpec> helpers, boolean paged) {
        method.addStatement("$T[] looked = new $T[stage.size()]", RECORD, RECORD);
        for (var helper : helpers) {
            method.addStatement(paged ? "$N(stage, env, dsl, looked, page.extraFields())" : "$N(stage, env, dsl, looked)",
                helper);
        }
        method.addStatement("$T rows = new $T<>(looked.length)", LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for ($T row : looked) if (row != null) rows.add(row)", RECORD);
    }

    /**
     * One participant's lookup: the rows of the first statement that are {@code branch}'s participant's,
     * looked up on its table by their keys in one statement and selected as {@link PageValues.Typed}
     * selects them, each written into {@code looked} at its position in the first statement; no
     * statement where there are none. On a page the rows are its nodes, selected under the connection,
     * and each carries the cursor's columns, {@code cursorColumns}: its key, any column a stated order
     * sorts by under its slot's label ({@code slots}, the participant's column at each), and the
     * database's text of each the database writes, as {@code ConnectionHelper.cursorTexts} selects it.
     */
    static MethodSpec lookup(RootQuery.Branch branch, PageValues.Typed typed, RootReadEmitter.Names names,
                             String name, Cursor cursor, List<ColumnRef> slots) {
        boolean paged = cursor == Cursor.PAGE;
        var start = RootReadEmitter.table(branch.table());
        String table = start.terminal();
        var keyColumns = branch.table().primaryKeyColumns();
        var keyed = new KeyedValues(name.replace("$", "") + "Keys", CodeBlock.of("$L", table), keyColumns);
        var cells = new ArrayList<CodeBlock>();
        for (int k = 0; k < keyColumns.size(); k++) {
            cells.add(CodeBlock.of("stage.get(s).get($S)", keyLabel(k)));
        }
        var scope = ProjectionCalls.SelectionScope.of(paged);
        var own = CodeBlock.of("$T.restrictTo($L, $S)", names.selectionOccurrences(),
            ProjectionCalls.envSelection(names.selectionOccurrences(), scope), typed.typeName());
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(STAGE, "stage")
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ArrayTypeName.of(RECORD), "looked");
        if (paged) {
            method.addParameter(LIST_OF_FIELD, "cursorColumns");
        }
        method.addStatement("$T<$T> at = new $T<>()", LIST, Integer.class, ARRAY_LIST)
            .addStatement("for (int s = 0; s < stage.size(); s++) if ($S.equals(stage.get(s).get($S, $T.class))) at.add(s)",
                typed.typeName(), QueryNodeEmitter.TYPENAME_COLUMN, String.class)
            .addStatement("if (at.isEmpty()) return")
            .addCode(start.declarations())
            .addStatement("$T<$T> keys = new $T<>(at.size())", LIST, keyed.keyRowType(), ARRAY_LIST)
            .addStatement("for (int s : at) keys.add($L)", keyed.keyRow(cells))
            .addCode(keyed.declare("keyed", CodeBlock.of("at.size()"), CodeBlock.of("at.get(i)"), "keys"))
            .addStatement("$T<$T> fields = new $T<>($L)", LINKED_HASH_SET, ANY_FIELD, LINKED_HASH_SET,
                ProjectionCalls.fromGrouped(names.projectionUnit(typed.typeName()), own, CodeBlock.of("$L", table),
                    ProjectionCalls.NO_ROW_GATE, typed.takesSession()))
            .addStatement("fields.add($T.inline($S).as($S))", DSL, typed.typeName(), QueryNodeEmitter.TYPENAME_COLUMN);
        if (paged) {
            method.addCode(cursorFields(names, typed, table, keyColumns, slots));
        }
        return method.addStatement("$T<$T> position = $L", FIELD, Integer.class, KeyedValues.index("keyed"))
            .addStatement("fields.add(position)")
            .addStatement("for ($T r : dsl.select(fields).from($L).join(keyed).on($L).fetch()) looked[r.get(position)] = r",
                RECORD, table, keyed.on("keyed"))
            .build();
    }

    /**
     * What a page's row carries for its cursor beside its fields: its key and every stated order's
     * column under the first statement's labels, and the database's text of each cursor column the
     * database writes, cast from the participant's own expression at that position.
     */
    private static CodeBlock cursorFields(RootReadEmitter.Names names, PageValues.Typed typed, String table,
                                          List<ColumnRef> keyColumns, List<ColumnRef> slots) {
        var code = CodeBlock.builder();
        var arms = CodeBlock.builder().indent();
        arms.add("case $S -> $T.inline($S);\n", QueryNodeEmitter.TYPENAME_COLUMN, DSL, typed.typeName());
        for (int k = 0; k < keyColumns.size(); k++) {
            code.addStatement("fields.add($L.$L.as($S))", table, keyColumns.get(k).javaName(), keyLabel(k));
            arms.add("case $S -> $L.$L;\n", keyLabel(k), table, keyColumns.get(k).javaName());
        }
        for (int s = 0; s < slots.size(); s++) {
            code.addStatement("fields.add($L.$L.as($S))", table, slots.get(s).javaName(), slotLabel(s));
            arms.add("case $S -> $L.$L;\n", slotLabel(s), table, slots.get(s).javaName());
        }
        arms.add("default -> throw new $T($S + column.getName());\n", IllegalStateException.class,
            "A cursor column no participant states: ").unindent();
        return code.addStatement("$T<$T> sources = new $T<>(cursorColumns.size())", LIST, ANY_FIELD, ARRAY_LIST)
            .add("for ($T column : cursorColumns) sources.add(switch (column.getName()) {\n$L});\n", ANY_FIELD,
                arms.build())
            .addStatement("fields.addAll($T.cursorTexts(cursorColumns, sources))", names.connectionHelper())
            .build();
    }
}
