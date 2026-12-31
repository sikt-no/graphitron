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
import no.sikt.graphitron.render.ColumnComparison;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

/**
 * The body of a child connection the store loads ({@link ChildLoadQuery}): one page per parent, every
 * parent of the batch read by one statement. The batch's keys are a derived table ({@link KeyedValues});
 * each parent's page is a {@code LATERAL} read starting at the table its key binds, correlated with the
 * key on the columns its lift binds there, and joined on to the shared table by the path's hops after
 * that ({@link RootReadEmitter#join}, the routine read's joins), a condition hop on its condition method;
 * it is filtered by the field's condition method where it has one, called on the shared table with the arguments
 * the field was fetched with as a root's is ({@link RootReadEmitter#conditionCall}), ordered and sought
 * by the order its dispatch picks, as a root's is ({@link OrderDispatchEmitter}, then {@link OrderedEmitter}'s
 * {@code page}), and cut at the page's limit,
 * numbering its rows in that order inside so the outer statement hands them back by parent and then in
 * page order. What the page selects is its {@link PageValues.Selection}'s: one type's projection, or
 * participants a discriminator tells apart, kept to their values and selected as the discriminated
 * page selects them ({@link DiscriminatedRootEmitter#selection}), those on tables of their own looked
 * up once over every parent's rows ({@link DiscriminatedRootEmitter#participantHelpers}); or one
 * participant of an interface whose participants sit on tables of their own, its projection handed
 * only its own occurrences and each row carrying its type's name ({@link PageValues.Typed}). Each
 * parent's {@code totalCount} reads its
 * slot of one count grouped by parent, under the same condition, run the first time any parent's is read,
 * and where the connection surfaces facets, each parent's buckets its slot of one statement grouped by
 * parent beside each facet's value ({@link RootReadEmitter#facets}, over the page's tables joined to the
 * batch's keys), likewise.
 *
 * <p>Every parent of a batch is read with one set of arguments, the first fetch's: the loader is
 * registered per response path and declaring type ({@link FrameEmitter}), so its fetches are of one
 * field selection at one occurrence.
 *
 * <pre>{@code
 * public static Map<Record1<Integer>, Connections.EventStreamEvents> eventsLoad(
 *         Set<Record1<Integer>> keys, DataFetchingEnvironment env, DSLContext dsl) {
 *     List<Record1<Integer>> parents = new ArrayList<>(keys);
 *     ... Table<Record2<Integer, Integer>> input = DSL.values(...).as("eventsInput", "__idx__", "stream_id");
 *     JtiEvent jtiEventTable = Tables.JTI_EVENT;
 *     Condition knownValues = <event_kind in ('PLAIN', 'NOTE', 'BADGE')>;
 *     Condition condition = EventStreamConditions.eventsCondition(jtiEventTable, env.getArguments()).and(knownValues);
 *     Condition correlation = jtiEventTable.STREAM_ID.eq(input.field("stream_id", ...));
 *     ... selection, fields, ordered, page ...
 *     Table<?> pageTable = ordered.page(dsl.select(<page fields, __ord__>).from(jtiEventTable)
 *             .where(condition.and(correlation)), page.backward(), <cursor>)
 *         .limit(page.limit()).asTable("page");
 *     Result<Record> flat = dsl.select(<input.__idx__>, pageTable.asterisk()).from(input)
 *         .crossJoin(DSL.lateral(pageTable)).orderBy(<input.__idx__>, pageTable.field("__ord__")).fetch();
 *     ... one connection per parent, its count a slot of one BatchCounts ...
 * }
 * }</pre>
 */
public final class ChildLoadEmitter {

    private ChildLoadEmitter() {}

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
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName HASH_MAP = ClassName.get("java.util", "HashMap");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName TOO_MANY_ROWS = ClassName.get("org.jooq.exception", "TooManyRowsException");
    private static final TypeName ANY_FIELD = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName LIST_OF_RECORD = ParameterizedTypeName.get(LIST, RECORD);
    private static final TypeName ANY_TABLE = ParameterizedTypeName.get(TABLE, WildcardTypeName.subtypeOf(Object.class));

    /** The label each page row's position in its parent's page is selected under. */
    static final String ORDINAL = "__ord__";
    /** The label of a parent's row's number in its page, of a page over participants on tables of their own. */
    private static final String ROW_NUMBER = "__rn__";

    /** The keyed values' local. */
    private static final String INPUT = "input";

    /**
     * What the body answers each key: its one row or null where it {@link ChildLoadQuery.Load#answersRowPerKey
     * answers a row per key}, its rows for any other list, and its page for a connection.
     */
    public static TypeName valueType(ChildLoadQuery.Load load, RootReadEmitter.Names names,
                                     ConnectionsQuery.FieldConnection connection) {
        if (load.answersRowPerKey()) {
            return RECORD;
        }
        return load.list() ? LIST_OF_RECORD : ConnectionConstruction.classOf(names.connectionHelper(), connection);
    }

    /** The body's name, from the field's. */
    public static String bodyName(ChildLoadQuery.Load load) {
        return bodyName(load.page().fieldName());
    }

    /** The body's name where the frame calling it is {@code frameName}. */
    public static String bodyName(String frameName) {
        return FieldHelperNames.load(frameName);
    }

    /**
     * The key a parent is loaded by: a record of the key's columns ({@link KeyRecord}), as the frame
     * reads it off the parent's row, or the occurrence's body off a row it wrote or was handed.
     */
    public static TypeName keyType(ChildLoadQuery.Load load) {
        return KeyRecord.type(keyColumns(load));
    }

    /** The load's key columns, in key order, as {@link KeyRecord} reads them. */
    private static List<FrameQuery.KeyColumn> keyColumns(ChildLoadQuery.Load load) {
        return load.key().stream()
            .map(c -> new FrameQuery.KeyColumn(c.sqlName(), c.javaName(), c.columnClass(), c.databaseType()))
            .toList();
    }

    /** The cell at {@code position} of the key {@code record}, read as {@link KeyRecord#cell} reads it. */
    private static CodeBlock keyCell(ChildLoadQuery.Load load, String record, int position) {
        return KeyRecord.cell(CodeBlock.of("$L", record), keyColumns(load), position, CodeBlock.of("$T.$L",
            CatalogRefs.constantsClass(load.parentTable()), load.parentTable().javaFieldName()));
    }

    /** The body and the participants' helpers beside it. */
    public static RootReadEmitter.Rendered render(ChildLoadQuery.Load load, RootReadEmitter.Names names,
                                                  ConnectionsQuery.FieldConnection connection) {
        return render(load, names, connection, bodyName(load));
    }

    /** The body, named {@code bodyName}, and the participants' helpers beside it. */
    public static RootReadEmitter.Rendered render(ChildLoadQuery.Load load, RootReadEmitter.Names names,
                                                  ConnectionsQuery.FieldConnection connection, String bodyName) {
        var root = load.page();
        // A list or a single record: rows handed back per key, never paged.
        boolean list = load.shape() != ChildLoadQuery.Shape.CONNECTION;
        if (load.key().isEmpty() || list != (connection == null)) {
            throw new IllegalStateException("Graphitron generator bug (child load): " + load.coordinate()
                + " is neither a connection with a connection class nor records without one, with a key correlating"
                + " it, which the store admits alone");
        }
        if (list && root.faceted()) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " a list surfacing facets");
        }
        if (!list && connection.faceted() != root.faceted()) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + (root.faceted() ? " facets" : " no facet") + " and a connection class for its"
                + " field filling " + (connection.faceted() ? "facets" : "none"));
        }
        var helper = names.connectionHelper();
        TypeName valueType = valueType(load, names, connection);
        var keyType = keyType(load);
        String participantsName = bodyName + "Participants";
        var method = MethodSpec.methodBuilder(bodyName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(MAP, keyType, valueType))
            .addParameter(ParameterizedTypeName.get(SET, keyType), "keys")
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl");

        // The batch's keys, by position, as the derived table every parent's page is correlated with.
        var parentKey = load.key();
        var values = new KeyedValues(root.fieldName() + "Input", CodeBlock.of("$T.$L",
            CatalogRefs.constantsClass(load.parentTable()), load.parentTable().javaFieldName()), parentKey);
        method.addStatement("$T<$T> parents = new $T<>(keys)", LIST, keyType, ARRAY_LIST);
        method.addStatement("$T<$T> $L = new $T<>(parents.size())", LIST, values.keyRowType(), RootReadEmitter.KEY_ROWS,
            ARRAY_LIST);
        var cells = new ArrayList<CodeBlock>();
        for (int i = 0; i < parentKey.size(); i++) {
            cells.add(keyCell(load, "k", i));
        }
        method.addStatement("for ($T k : parents) $L.add($L)", keyType, RootReadEmitter.KEY_ROWS, values.keyRow(cells));
        method.addCode(values.declare(INPUT, CodeBlock.of("parents.size()"), CodeBlock.of("i"), RootReadEmitter.KEY_ROWS));
        if (load.reads() instanceof ChildLoadQuery.OnTables over) {
            // An id no participant decodes is refused before any statement runs, as at the root.
            method.addCode(ParticipantsPage.guard(over.dispatches(), names.outputPackage()));
            return onTables(method, load, over, (PageValues.OnTables) root.selection(), names, connection, bodyName,
                keyType, valueType);
        }
        var path = ((ChildLoadQuery.OneTable) load.reads()).path();

        // The table the key binds, then the hops on from it to the shared table, whose rows the page reads.
        var start = RootReadEmitter.table(path.anchor());
        String anchor = start.terminal();
        var declarations = CodeBlock.builder().add(start.declarations());
        var tableLocals = new HashSet<>(Set.of(anchor));
        var joined = RootReadEmitter.join(declarations, tableLocals, anchor, path.hops(), load.coordinate());
        String table = joined.terminal();
        method.addCode(declarations.build());
        var scope = ProjectionCalls.SelectionScope.of(!list);
        var slot = switch (root.selection()) {
            case PageValues.Projected projected -> projected(root, projected, names, table, scope);
            case PageValues.Participants(var told) -> participants(root, told, participantsName, names, table, scope);
            case PageValues.Typed typed -> typed(root, typed, names, table, scope);
            case PageValues.OnTables ignored -> throw new IllegalStateException("Graphitron generator bug (child load): "
                + load.coordinate() + " reads one table and selects participants on tables of their own");
        };
        method.addCode(slot.condition());
        var on = new ArrayList<CodeBlock>();
        for (var pair : path.correlation()) {
            on.add(CodeBlock.of("$L.$L.eq($L.field($S, $L.$L.getDataType()))", anchor, pair.base().javaName(), INPUT,
                pair.key().sqlName(), anchor, pair.base().javaName()));
        }
        method.addStatement("$T correlation = $L", CONDITION, chain(on));

        method.addCode(slot.selection());
        if (load.shape() == ChildLoadQuery.Shape.KEYED_LIST) {
            return keyedBody(method, load, path, names, table, anchor, joined.from(), slot, tableLocals, keyType,
                valueType);
        }
        if (list) {
            return listBody(method, load, path, names, table, anchor, joined.from(), slot, keyType, valueType);
        }
        method.addCode(RootReadEmitter.order(root, names, table, true));
        method.addStatement("Integer first = env.getArgument($S)", "first");
        method.addStatement("Integer last = env.getArgument($S)", "last");
        method.addStatement("String after = env.getArgument($S)", "after");
        method.addStatement("String before = env.getArgument($S)", "before");
        method.addStatement("$T page = $T.pageRequest(first, last, after, before, $L, ordered.$L(), ordered.cursorFields(),"
                + " new $T<>(fields))", helper.nestedClass("PageRequest"), helper, root.pageSize(),
            OrderedEmitter.SORT_FIELDS, ARRAY_LIST);
        var index = KeyedValues.index(INPUT);

        // Each parent's page, numbered in the page's order inside and handed back by parent, then in
        // that order, outside.
        var fetch = CodeBlock.builder()
            .add("dsl\n")
            .indent()
            .add(".select($L, pageTable.asterisk())\n", index)
            .add(".from($L)\n", INPUT)
            .add(".crossJoin($T.lateral(pageTable))\n", DSL)
            .add(".orderBy($L, pageTable.field($S))\n", index, ORDINAL)
            .add(".fetch()")
            .unindent()
            .build();
        method.addStatement("$T flat", ParameterizedTypeName.get(RESULT, RECORD))
            .beginControlFlow("if ($L)", ConnectionConstruction.readsPage(helper, connection))
            .addStatement("$T<$T> pageFields = new $T<>(page.selectFields())", LIST, ANY_FIELD, ARRAY_LIST)
            .addStatement("pageFields.add($T.rowNumber().over($T.orderBy(page.effectiveOrderBy())).as($S))", DSL, DSL,
                ORDINAL)
            .addStatement("$T pageTable = ordered.page(dsl.select(pageFields).from($L).where(condition.and(correlation)),\n"
                + "    page.backward(), page.backward() ? page.before() : page.after())\n"
                + ".limit(page.limit())\n"
                + ".asTable($S)", ANY_TABLE, joined.from(), "page")
            .addStatement("flat = $L", fetch)
            .nextControlFlow("else")
            .addStatement("flat = dsl.newResult()")
            .endControlFlow();
        method.addStatement("$T rows = $L", LIST_OF_RECORD, slot.rows());
        method.addStatement("$T<$T> byParent = new $T<>(parents.size())", LIST, LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for (int i = 0; i < parents.size(); i++) byParent.add(new $T<>())", ARRAY_LIST)
            .addStatement("$T<$T> idx = $T.field($T.name($S), $T.class)", FIELD, Integer.class, DSL, DSL,
                KeyedValues.INDEX, Integer.class)
            .addStatement("for ($T r : rows) byParent.get(r.get(idx)).add(r)", RECORD);

        // Every parent's count, one statement grouped by parent the first time one is read.
        var batchCounts = helper.nestedClass("BatchCounts");
        method.addStatement("$T countSource = dsl.select($L.as($S)).from($L).join($L).on(correlation).where(condition)"
                + ".asTable($S)", ANY_TABLE, index, KeyedValues.INDEX, joined.from(), INPUT, "countSource")
            .addStatement("$T batchCounts = new $T(countSource, countSource.field($S, $T.class), parents.size())",
                batchCounts, batchCounts, KeyedValues.INDEX, Integer.class);
        boolean routed = load.connection().isPresent();
        var count = ConnectionConstruction.countOf(CodeBlock.of("batchCounts.slot(slot).count($L)",
            ConnectionConstruction.closureDsl(helper, routed, ConnectionConstruction.COUNT_ENV)));

        // Every parent's facets, one statement grouped by parent beside each facet's value, under the
        // condition the page runs under, the first time one is read: the facets count over the page's
        // tables joined to the batch's keys, so each arm groups by the parent too.
        CodeBlock facetsOf = null;
        if (root.faceted()) {
            var source = new RootReadEmitter.Source(CodeBlock.of(""), table,
                CodeBlock.of("$L.join($L).on(correlation)", joined.from(), INPUT));
            method.addCode(RootReadEmitter.facets(root, names, source, slot.restriction()));
            var batchFacets = helper.nestedClass("BatchFacets");
            method.addStatement("$T batchFacets = new $T(facetBase, facetConditions, facetSpecs, $L, parents.size())",
                batchFacets, batchFacets, index);
            facetsOf = ConnectionConstruction.batchFacetsOf(helper, connection, routed, CodeBlock.of("slot"));
        }
        method.addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP)
            .beginControlFlow("for (int i = 0; i < parents.size(); i++)")
            .addStatement("int slot = i")
            .addStatement("$T pageRows = byParent.get(i)", LIST_OF_RECORD)
            .addStatement("out.put(parents.get(i), $L)", ConnectionConstruction.build(helper, connection, "pageRows",
                count, facetsOf))
            .endControlFlow()
            .addStatement("return out");
        return new RootReadEmitter.Rendered(method.build(), slot.helpers());
    }

    /**
     * What a re-read's method is handed and answers: one record, a list of them, or one record or one
     * list per parent of a batch, in the batch's order.
     */
    public enum Handed {
        /** One record, answering its row or null. */
        ONE,
        /** A list of records, answering a list. */
        LIST,
        /** One record per parent, answering one row or null per parent. */
        ONE_PER_PARENT,
        /** A list of records per parent, answering a list per parent, null where a parent had none. */
        LIST_PER_PARENT;

        /** What a call at a root, or under an object, answering a list or one record, hands its re-read. */
        public static Handed of(boolean root, boolean list) {
            return root ? (list ? LIST : ONE) : (list ? LIST_PER_PARENT : ONE_PER_PARENT);
        }
    }

    /**
     * A re-read ({@link ChildLoadQuery#lifts}) of the records an occurrence wrote or was handed, as the
     * method {@code methodName(DataFetchingEnvironment env, DSLContext dsl, <handed> lifted)} answering
     * as {@code handed} says, and the load's body beside it, named {@link #bodyName(String)} of
     * {@code methodName}, with its helpers. Each record is keyed by the load's key columns read off it,
     * every key of the call handed to the body at once, which reads them in one statement; a batch with
     * no key runs none. Each record answers in its own place: the row its key reaches, or null where the
     * record is null or its key reaches nothing, where each key reaches at most one row, a key reaching
     * several refused by jOOQ's {@code TooManyRowsException}; otherwise a list answers every row its
     * records' keys reach, in the records' order.
     *
     * <pre>{@code
     * public static List<Record> addFilms$Lift(DataFetchingEnvironment env, DSLContext dsl,
     *         List<? extends Record> lifted) {
     *     Set<Record1<Integer>> keys = new LinkedHashSet<>();
     *     for (Record row : lifted) if (row != null) keys.add(row.into(Tables.FILM.FILM_ID));
     *     Map<Record1<Integer>, Record> answered = keys.isEmpty() ? Map.of() : addFilms$Lift$Load(keys, env, dsl);
     *     List<Record> value = new ArrayList<>(lifted.size());
     *     for (Record row : lifted) value.add(row == null ? null : answered.get(row.into(Tables.FILM.FILM_ID)));
     *     return value;
     * }
     * }</pre>
     */
    public static RootReadEmitter.Rendered reread(ChildLoadQuery.Load load, RootReadEmitter.Names names,
                                                  String methodName, Handed handed) {
        boolean one = handed == Handed.ONE || handed == Handed.ONE_PER_PARENT;
        if (load.shape() == ChildLoadQuery.Shape.CONNECTION || load.frame().isPresent()
                || one && !load.answersRowPerKey()) {
            throw new IllegalArgumentException(load.coordinate() + " is no re-read of the records its occurrence"
                + " wrote or was handed answering " + handed + ": it is a connection, runs in a frame of its own,"
                + " or reaches several rows per record");
        }
        String bodyName = bodyName(methodName);
        var body = render(load, names, null, bodyName);
        var keyType = keyType(load);
        var valueType = valueType(load, names, null);
        var columns = CodeBlock.join(load.key().stream().map(c -> CodeBlock.of("$T.$L.$L",
            CatalogRefs.constantsClass(load.parentTable()), load.parentTable().javaFieldName(), c.javaName())).toList(),
            ", ");
        var anyRecords = ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD));
        var method = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl");
        // Every record handed, in the order handed, as the local the keys are read off.
        CodeBlock rows = CodeBlock.of("lifted");
        switch (handed) {
            case ONE -> method.returns(RECORD).addParameter(RECORD, "lifted")
                .addStatement("if (lifted == null) return null")
                .addStatement("$T rows = $T.of(lifted)", anyRecords, LIST);
            case LIST, ONE_PER_PARENT -> method.returns(LIST_OF_RECORD).addParameter(anyRecords, "lifted");
            case LIST_PER_PARENT -> method.returns(ParameterizedTypeName.get(LIST, LIST_OF_RECORD))
                .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(anyRecords)), "lifted")
                .addStatement("$T rows = new $T<>()", LIST_OF_RECORD, ARRAY_LIST)
                .addStatement("for ($T records : lifted) if (records != null) rows.addAll(records)", anyRecords);
        }
        if (handed == Handed.ONE || handed == Handed.LIST_PER_PARENT) {
            rows = CodeBlock.of("rows");
        }
        method.addStatement("$T<$T> keys = new $T<>()", SET, keyType, LINKED_HASH_SET)
            .addStatement("for ($T row : $L) if (row != null) keys.add(row.into($L))", RECORD, rows, columns)
            .addStatement("$T<$T, $T> answered = keys.isEmpty() ? $T.of() : $L(keys, env, dsl)", MAP, keyType,
                valueType, MAP, bodyName);
        var answer = CodeBlock.of("row == null ? null : answered.get(row.into($L))", columns);
        // The rows one list of records answers, in the records' order: a slot each, or every row each
        // record's key reaches.
        java.util.function.Function<String, CodeBlock> gather = records -> load.answersRowPerKey()
            ? CodeBlock.builder()
                .addStatement("$T value = new $T<>($L.size())", LIST_OF_RECORD, ARRAY_LIST, records)
                .addStatement("for ($T row : $L) value.add($L)", RECORD, records, answer)
                .build()
            : CodeBlock.builder()
                .addStatement("$T value = new $T<>()", LIST_OF_RECORD, ARRAY_LIST)
                .beginControlFlow("for ($T row : $L)", RECORD, records)
                .addStatement("$T each = $L", valueType, answer)
                .addStatement("if (each != null) value.addAll(each)")
                .endControlFlow()
                .build();
        switch (handed) {
            case ONE -> method.addStatement("$T row = lifted", RECORD).addStatement("return $L", answer);
            case LIST, ONE_PER_PARENT -> method.addCode(gather.apply("lifted")).addStatement("return value");
            case LIST_PER_PARENT -> method
                .addStatement("$T<$T> result = new $T<>(lifted.size())", LIST, LIST_OF_RECORD, ARRAY_LIST)
                .beginControlFlow("for ($T records : lifted)", anyRecords)
                .addComment("A parent handed no list keeps its null.")
                .beginControlFlow("if (records == null)")
                .addStatement("result.add(null)")
                .addStatement("continue")
                .endControlFlow()
                .addCode(gather.apply("records"))
                .addStatement("result.add(value)")
                .endControlFlow()
                .addStatement("return result");
        }
        var helpers = new ArrayList<MethodSpec>();
        helpers.add(body.body());
        helpers.addAll(body.helpers());
        return new RootReadEmitter.Rendered(method.build(), helpers);
    }

    /**
     * A list's body after its selection: every parent's rows in one statement, the batch's keys joined to
     * the rows they reach under the field's condition, ordered by the parent's position and then the
     * field's sort fields, so each parent's rows come back in its order; every parent answers its list,
     * empty where its key reaches no row. Each column the key binds is also restricted to the batch's
     * values of it: the join already pairs each row with its parent, so the restriction changes no
     * result, and it is there for the planner, which can push a constant qualifier on a grouping
     * column into a {@code GROUP BY} view where it cannot push the join's condition.
     */
    private static RootReadEmitter.Rendered listBody(MethodSpec.Builder method, ChildLoadQuery.Load load,
                                                     ChildLoadQuery.Path path, RootReadEmitter.Names names, String table, String anchor,
                                                     CodeBlock from, Slot slot, TypeName keyType, TypeName valueType) {
        var root = load.page();
        var index = KeyedValues.index(INPUT);
        var restriction = new ArrayList<CodeBlock>();
        // The key is the correlation's columns read off the parent, so each correlated column's values
        // are the key's cell at its own position.
        var key = load.key();
        for (int i = 0; i < path.correlation().size(); i++) {
            var pair = path.correlation().get(i);
            var element = ClassName.bestGuess(key.get(i).columnClass());
            method.addStatement("$T[] batchValues$L = parents.stream().map(k -> $L).toArray($T[]::new)",
                element, i, keyCell(load, "k", i), element);
            restriction.add(ColumnComparison.membershipAgainstValues(anchor, pair.base(), pair.key(),
                load.parentTable(), CodeBlock.of("batchValues$L", i)));
        }
        if (root.dispatch() != null) {
            method.addCode(RootReadEmitter.order(root, names, table, false));
        } else {
            // No order stated: one row per key needs none, and a list reaching several is read in its
            // table's key order.
            var keyOrder = load.answersRowPerKey() ? List.<CodeBlock>of() : root.table().primaryKeyColumns().stream()
                .map(c -> CodeBlock.of("$L.$L.asc()", table, c.javaName())).toList();
            method.addStatement("$T<$T<?>> orderBy = $T.of($L)", LIST, SORT_FIELD, LIST, CodeBlock.join(keyOrder, ", "));
        }
        method.addStatement("$T<$T> selectFields = new $T<>(fields)", LIST, ANY_FIELD, ARRAY_LIST)
            .addStatement("selectFields.add($L)", index)
            .addStatement("$T<$T<?>> sort = new $T<>()", LIST, SORT_FIELD, ARRAY_LIST)
            .addStatement("sort.add($L.asc())", index)
            .addStatement("sort.addAll(orderBy)");
        method.addStatement("$T flat = dsl\n.select(selectFields)\n.from($L)\n.join($L).on(correlation)\n"
                + ".where(condition.and($L))\n.orderBy(sort)\n.fetch()", ParameterizedTypeName.get(RESULT, RECORD), from,
            INPUT, chain(restriction))
            .addStatement("$T rows = $L", LIST_OF_RECORD, slot.rows())
            .addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP)
            .addStatement("$T<$T> byParent = new $T<>(parents.size())", LIST, LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for (int i = 0; i < parents.size(); i++) byParent.add(new $T<>())", ARRAY_LIST)
            .addStatement("$T<$T> idx = $T.field($T.name($S), $T.class)", FIELD, Integer.class, DSL, DSL,
                KeyedValues.INDEX, Integer.class)
            .addStatement("for ($T r : rows) byParent.get(r.get(idx)).add(r)", RECORD);
        // Each key's one row, or null where it reaches none, its record's row gone or hidden.
        answer(method, load);
        return new RootReadEmitter.Rendered(method.build(), slot.helpers());
    }

    /** The label a looked-up list's keyset index is selected under, apart from the parents' {@link KeyedValues#INDEX}. */
    private static final String KEY_INDEX = "__key__";

    /**
     * A list looked up by keys ({@link ChildLoadQuery.Shape#KEYED_LIST}), after its selection: the
     * field's keys read once off the arguments the batch was fetched with and drawn as a second derived
     * table ({@link LookupKeyset}), joined beside the parents' on every key column, so one statement
     * reads every parent's rows for every key, each row carrying its parent's position and its key's.
     * The rows are gathered by parent, then placed one per key ({@link LookupKeyset#scatter}): every
     * parent answers a list of one slot per key in key order, {@code null} where its key reaches no row,
     * and no keys answer every parent an empty list before any row is read. A node id that does not
     * decode, or is absent, fails the field. Each column the parent key binds is restricted to the
     * batch's values of it, as {@link #listBody} does it.
     */
    private static RootReadEmitter.Rendered keyedBody(MethodSpec.Builder method, ChildLoadQuery.Load load,
                                                      ChildLoadQuery.Path path, RootReadEmitter.Names names,
                                                      String table, String anchor, CodeBlock from, Slot slot,
                                                      Set<String> tableLocals, TypeName keyType, TypeName valueType) {
        var root = load.page();
        if (!(root.selection() instanceof PageValues.Projected)) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " a list looked up by keys selecting participants, where a lookup's rows are"
                + " one type's");
        }
        var used = new HashSet<>(tableLocals);
        used.addAll(Set.of("keys", "env", "dsl", "parents", RootReadEmitter.KEY_ROWS, INPUT, "k", "i",
            LookupKeyset.COUNT, "condition", "correlation", "fields", "selectFields", "flat", "rows", "out",
            "byParent", "idx", "r", "slots"));
        var keysetNames = new LookupKeyset.Locals(LookupKeyset.localFor("lookupInput", used),
            LookupKeyset.localFor("lookupRows", used), KEY_INDEX);
        var keyset = LookupKeyset.render(root.fieldName() + "Key", load.keys(), table,
            (argument, list) -> CodeBlock.of("env.getArgument($S)", argument), true, keysetNames, used,
            names.outputPackage());
        method.addCode(keyset.reads());
        method.addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP);
        if (keyset.counted()) {
            method.beginControlFlow("if ($L == 0)", LookupKeyset.COUNT)
                .addStatement("for ($T k : parents) out.put(k, $T.of())", keyType, LIST)
                .addStatement("return out")
                .endControlFlow();
        }
        method.addCode(keyset.rows());
        var restriction = new ArrayList<CodeBlock>();
        var key = load.key();
        for (int i = 0; i < path.correlation().size(); i++) {
            var pair = path.correlation().get(i);
            var element = ClassName.bestGuess(key.get(i).columnClass());
            method.addStatement("$T[] batchValues$L = parents.stream().map(k -> $L).toArray($T[]::new)",
                element, i, keyCell(load, "k", i), element);
            restriction.add(ColumnComparison.membershipAgainstValues(anchor, pair.base(), pair.key(),
                load.parentTable(), CodeBlock.of("batchValues$L", i)));
        }
        method.addStatement("$T<$T> selectFields = new $T<>(fields)", LIST, ANY_FIELD, ARRAY_LIST)
            .addStatement("selectFields.add($L)", KeyedValues.index(INPUT))
            .addStatement("selectFields.add($L)", keyset.indexField());
        method.addStatement("$T flat = dsl\n.select(selectFields)\n.from($L)\n.join($L).on(correlation)\n"
                + ".join($L).on($L)\n.where(condition.and($L))\n.fetch()", ParameterizedTypeName.get(RESULT, RECORD),
                from, INPUT, keysetNames.input(), keyset.on(), chain(restriction))
            .addStatement("$T rows = $L", LIST_OF_RECORD, slot.rows())
            .addStatement("$T<$T> byParent = new $T<>(parents.size())", LIST, LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for (int i = 0; i < parents.size(); i++) byParent.add(new $T<>())", ARRAY_LIST)
            .addStatement("$T<$T> idx = $T.field($T.name($S), $T.class)", FIELD, Integer.class, DSL, DSL,
                KeyedValues.INDEX, Integer.class)
            .addStatement("for ($T r : rows) byParent.get(r.get(idx)).add(r)", RECORD);
        method.beginControlFlow("for (int i = 0; i < parents.size(); i++)")
            .addCode(LookupKeyset.scatter(load.coordinate(), CodeBlock.of("byParent.get(i)"), "slots", keysetNames,
                used))
            .addStatement("out.put(parents.get(i), slots)")
            .endControlFlow()
            .addStatement("return out");
        return new RootReadEmitter.Rendered(method.build(), slot.helpers());
    }

    /** The first statement's rows, of a read over participants on tables of their own. */
    private static final TypeName STAGE = ParticipantsPage.STAGE;

    private static String keyLabel(int position) {
        return ParticipantsPage.keyLabel(position);
    }

    /**
     * A read over participants on tables of their own ({@link PageValues.OnTables}): a list, or one
     * record per key, never paged. One statement reads, for every parent of the batch, each row its key
     * reaches on every participant's table: a {@code UNION ALL} of one narrow branch per participant,
     * each starting at the table its lift binds, correlated with the batch's keys there, joined on to its
     * participant's table and filtered by that table's condition method, and selecting the parent's
     * position, the participant's name and its row's key, ordered by position, the participant's name
     * compared as the database compares text, and key: Graphitron 9.4's order for such a list. The
     * stored rank compares names by character code, which is not shown to give the same order.
     * Each participant's rows are then looked up on its table by their keys, every parent's at once, and
     * selected as {@link PageValues.Typed} selects them, so each row carries its type's name; a row gone
     * between the two statements answers nothing. Each parent's rows come back in that order: its list,
     * or, where it answers a row per key, its one row or null, a key reaching rows on two participants'
     * tables refused by jOOQ's {@code TooManyRowsException}, as Graphitron 9.4 refuses it.
     *
     * <pre>{@code
     * Customer customerTable = Tables.CUSTOMER;
     * Condition customerCondition = AddressConditions.occupantsParticipant_CustomerCondition(customerTable, env.getArguments());
     * Condition customerCorrelation = customerTable.ADDRESS_ID.eq(input.field("address_id", customerTable.ADDRESS_ID.getDataType()));
     * ... staff likewise ...
     * Result<Record> stage = dsl.select(<input.__idx__>, DSL.inline("Customer").as("__typename"),
     *         customerTable.CUSTOMER_ID.as("__pk0__")).from(customerTable).join(input).on(customerCorrelation).where(customerCondition)
     *     .unionAll(<staff's branch>)
     *     .orderBy(DSL.field(DSL.name("__idx__")), DSL.field(DSL.name("__typename")), DSL.field(DSL.name("__pk0__")))
     *     .fetch();
     * Record[] looked = new Record[stage.size()];
     * occupantsLoad$Customer(stage, env, dsl, looked);
     * occupantsLoad$Staff(stage, env, dsl, looked);
     * ... each parent's rows, in stage order ...
     * }</pre>
     */
    private static RootReadEmitter.Rendered onTables(MethodSpec.Builder method, ChildLoadQuery.Load load,
                                                     ChildLoadQuery.OnTables over, PageValues.OnTables onTables,
                                                     RootReadEmitter.Names names,
                                                     ConnectionsQuery.FieldConnection connection,
                                                     String bodyName, TypeName keyType, TypeName valueType) {
        var root = load.page();
        boolean paged = load.shape() == ChildLoadQuery.Shape.CONNECTION;
        if (root.faceted()) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " facets over participants on tables of their own, which no producer buckets");
        }
        var keyTypes = over.participants().getFirst().branch().table().primaryKeyColumns();
        int arity = keyTypes.size();
        var locals = new HashSet<String>(Set.of(INPUT));
        var declarations = CodeBlock.builder();
        var selects = new ArrayList<CodeBlock>();
        var counts = new ArrayList<CodeBlock>();
        var helpers = new ArrayList<MethodSpec>();
        for (int i = 0; i < over.participants().size(); i++) {
            var participant = over.participants().get(i);
            var branch = participant.branch();
            var path = participant.path();
            var typed = onTables.participants().get(i);
            var keyColumns = branch.table().primaryKeyColumns();
            if (keyColumns.size() != arity || arity == 0) {
                throw new IllegalStateException("Graphitron generator bug (child load): the participants of "
                    + load.coordinate() + " have keys of different arity, or none, which the store refuses as"
                    + " PARTICIPANT_KEYS_DIFFER_IN_ARITY");
            }
            // The table the participant's lift binds, then the hops on to the participant's own table.
            var start = RootReadEmitter.table(path.anchor(), locals, String.valueOf(i));
            declarations.add(start.declarations());
            String anchor = start.terminal();
            var joined = RootReadEmitter.join(declarations, locals, anchor, path.hops(), load.coordinate());
            String table = joined.terminal();
            String prefix = Character.toLowerCase(typed.typeName().charAt(0)) + typed.typeName().substring(1);
            declarations.addStatement("$T $LCondition = $L", CONDITION, prefix, branch.condition() == null
                ? CodeBlock.of("$T.noCondition()", DSL)
                : RootReadEmitter.participantConditionCall(root, typed.typeName(), branch.condition(), names, table));
            var on = new ArrayList<CodeBlock>();
            for (var pair : path.correlation()) {
                on.add(CodeBlock.of("$L.$L.eq($L.field($S, $L.$L.getDataType()))", anchor, pair.base().javaName(), INPUT,
                    pair.key().sqlName(), anchor, pair.base().javaName()));
            }
            declarations.addStatement("$T $LCorrelation = $L", CONDITION, prefix, chain(on));
            var index = CodeBlock.of("$L.as($S)", KeyedValues.index(INPUT), KeyedValues.INDEX);
            var fields = new ArrayList<CodeBlock>();
            fields.add(index);
            fields.add(CodeBlock.of("$T.inline($S).as($S)", DSL, typed.typeName(), QueryNodeEmitter.TYPENAME_COLUMN));
            for (int k = 0; k < arity; k++) {
                fields.add(CodeBlock.of("$L.$L.as($S)", table, keyColumns.get(k).javaName(), keyLabel(k)));
            }
            selects.add(CodeBlock.of("dsl.select($L)\n.from($L)\n.join($L).on($LCorrelation)\n.where($LCondition)",
                CodeBlock.join(fields, ", "), joined.from(), INPUT, prefix, prefix));
            counts.add(CodeBlock.of("dsl.select($L)\n.from($L)\n.join($L).on($LCorrelation)\n.where($LCondition)",
                index, joined.from(), INPUT, prefix, prefix));
            helpers.add(ParticipantsPage.lookup(branch, typed, names, bodyName + "$" + typed.typeName(),
                paged ? ParticipantsPage.Cursor.PAGE : ParticipantsPage.Cursor.NONE, List.of()));
        }
        method.addCode(declarations.build());
        // Graphitron 9.4's order for a read over participants on tables of their own: the participant's
        // name, compared as the database compares text, then its row's key.
        var order = new ArrayList<CodeBlock>();
        var columns = new ArrayList<CodeBlock>();
        columns.add(CodeBlock.of("$T.field($T.name($S), $T.class)", DSL, DSL, QueryNodeEmitter.TYPENAME_COLUMN,
            String.class));
        var firstTable = over.participants().getFirst().branch().table();
        for (int k = 0; k < arity; k++) {
            columns.add(CodeBlock.of("$T.field($T.name($S), $T.$L.$L.getDataType())", DSL, DSL, keyLabel(k),
                CatalogRefs.constantsClass(firstTable), firstTable.javaFieldName(), keyTypes.get(k).javaName()));
        }
        columns.forEach(column -> order.add(CodeBlock.of("$L.asc()", column)));
        if (paged) {
            return onTablesPage(method, load, names, connection, selects, counts, columns, order, helpers, keyType,
                valueType);
        }
        var statement = CodeBlock.builder().add("$L", ParticipantsPage.union(selects)).indent();
        statement.add("\n.orderBy($T.field($T.name($S)), $L)\n.fetch()", DSL, DSL, KeyedValues.INDEX,
            CodeBlock.join(order, ", ")).unindent();
        method.addStatement("$T stage = $L", STAGE, statement.build());
        looked(method, helpers, false);
        method.addStatement("$T<$T, $T> out = new $T<>()", MAP, keyType, valueType, HASH_MAP);
        answer(method, load);
        return new RootReadEmitter.Rendered(method.build(), helpers);
    }

    /**
     * A connection over participants on tables of their own: each parent's page of the first
     * statement's rows, in Graphitron 9.4's order, past the cursor and up to the page's limit, numbered
     * per parent; each row looked up on its participant's table as a list's rows are, carrying its key
     * for its cursor, which is 9.4's, the participant's name and the row's key
     * ({@code ConnectionHelper.encodeTypedCursor}). The count is every parent's rows over the
     * participants' tables, one statement grouped by parent the first time one is read.
     *
     * <pre>{@code
     * PageRequest page = ConnectionHelper.typedPageRequest(first, last, after, before, 5, orderBy, cursorColumns, cursorColumns);
     * Table<?> ranked = dsl.select(pages.asterisk(), DSL.rowNumber().over(DSL.partitionBy(<__idx__>).orderBy(page.effectiveOrderBy())).as("__rn__"))
     *     .from(<every participant's branch, UNION ALL>.asTable("pages"))
     *     .orderBy(page.effectiveOrderBy()).seek(page.seekFields()).asTable("ranked");
     * Result<Record> stage = dsl.select().from(ranked).where(<__rn__> <= page.limit()).orderBy(<__idx__>, <__rn__>).fetch();
     * }</pre>
     */
    private static RootReadEmitter.Rendered onTablesPage(MethodSpec.Builder method, ChildLoadQuery.Load load,
                                                         RootReadEmitter.Names names,
                                                         ConnectionsQuery.FieldConnection connection,
                                                         List<CodeBlock> selects, List<CodeBlock> counts,
                                                         List<CodeBlock> columns, List<CodeBlock> order,
                                                         List<MethodSpec> helpers, TypeName keyType,
                                                         TypeName valueType) {
        var root = load.page();
        if (root.dispatch() != null) {
            throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                + load.coordinate() + " an order over participants on tables of their own, whose page is in"
                + " Graphitron 9.4's order alone");
        }
        var helper = names.connectionHelper();
        method.addStatement("$T<$T> cursorColumns = $T.of($L)", LIST, ANY_FIELD, LIST, CodeBlock.join(columns, ", "))
            .addStatement("$T<$T<?>> orderBy = $T.of($L)", LIST, SORT_FIELD, LIST, CodeBlock.join(order, ", "))
            .addStatement("Integer first = env.getArgument($S)", "first")
            .addStatement("Integer last = env.getArgument($S)", "last")
            .addStatement("String after = env.getArgument($S)", "after")
            .addStatement("String before = env.getArgument($S)", "before")
            .addStatement("$T page = $T.typedPageRequest(first, last, after, before, $L, orderBy, cursorColumns,"
                + " cursorColumns)", helper.nestedClass("PageRequest"), helper, root.pageSize());
        var index = CodeBlock.of("$T.field($T.name($S), $T.class)", DSL, DSL, KeyedValues.INDEX, Integer.class);
        method.addStatement("$T stage", STAGE)
            .beginControlFlow("if ($L)", ConnectionConstruction.readsPage(helper, connection))
            .addStatement("$T pages = $L\n.asTable($S)", ANY_TABLE, ParticipantsPage.union(selects), "pages")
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
        looked(method, helpers, true);
        // Every parent's count over the participants' tables, one statement grouped by parent the first
        // time one is read.
        var batchCounts = helper.nestedClass("BatchCounts");
        method.addStatement("$T countSource = $L\n.asTable($S)", ANY_TABLE, ParticipantsPage.union(counts), "countSource")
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
     * The first statement's rows looked up on their participants' tables, each written at its
     * position, then each parent's rows in the first statement's order: {@code byParent}.
     */
    private static void looked(MethodSpec.Builder method, List<MethodSpec> helpers, boolean paged) {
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
     * Each parent's answer out of its rows, {@code byParent} by position, into {@code out}: its one row
     * or null where the load answers a row per key, a key reaching several refused by jOOQ's
     * {@code TooManyRowsException}, as a root's single read refuses a second row rather than picking
     * one; its rows otherwise.
     */
    private static void answer(MethodSpec.Builder method, ChildLoadQuery.Load load) {
        if (load.answersRowPerKey()) {
            method.beginControlFlow("for (int i = 0; i < parents.size(); i++)")
                .beginControlFlow("if (byParent.get(i).size() > 1)")
                .addStatement("throw new $T($S + parents.get(i) + $S)", TOO_MANY_ROWS,
                    "A key answering one row reached several: ", ", so no one of them is its answer")
                .endControlFlow()
                .addStatement("out.put(parents.get(i), byParent.get(i).isEmpty() ? null : byParent.get(i).get(0))")
                .endControlFlow();
        } else {
            method.addStatement("for (int i = 0; i < parents.size(); i++) out.put(parents.get(i), byParent.get(i))");
        }
        method.addStatement("return out");
    }

    /**
     * What a page selects and how its rows come back: the {@code condition} local, holding the field's
     * condition method and any restriction to the rows the selection reads; that restriction alone,
     * {@code null} where there is none, which the facets count under too; the {@code fields} local; the
     * helpers the body calls; and the rows handed back, every parent's at once.
     */
    private record Slot(CodeBlock condition, CodeBlock restriction, CodeBlock selection, List<MethodSpec> helpers,
                        CodeBlock rows) {}

    /** One type's rows: its projection, under the field's condition method alone, handed back as fetched. */
    private static Slot projected(PageValues page, PageValues.Projected projected, RootReadEmitter.Names names,
                                  String table, ProjectionCalls.SelectionScope scope) {
        var condition = page.condition() == null
            ? CodeBlock.of("$T.noCondition()", DSL)
            : RootReadEmitter.conditionCall(page, names, table);
        return new Slot(
            CodeBlock.builder().addStatement("$T condition = $L", CONDITION, condition).build(), null,
            CodeBlock.builder().addStatement("$T<$T> fields = new $T<>($L)", LINKED_HASH_SET, ANY_FIELD, LINKED_HASH_SET,
                RootReadEmitter.projection(projected, names, scope, table)).build(),
            List.of(), CodeBlock.of("flat"));
    }

    /**
     * One participant's rows, of an interface whose participants sit on tables of their own: its
     * projection handed only its own occurrences of the selection, under the field's condition method
     * alone, each row carrying the participant's name as the constant column the type resolver reads.
     */
    private static Slot typed(PageValues page, PageValues.Typed typed, RootReadEmitter.Names names,
                              String table, ProjectionCalls.SelectionScope scope) {
        var condition = page.condition() == null
            ? CodeBlock.of("$T.noCondition()", DSL)
            : RootReadEmitter.conditionCall(page, names, table);
        var own = CodeBlock.of("$T.restrictTo($L, $S)", names.selectionOccurrences(),
            ProjectionCalls.envSelection(names.selectionOccurrences(), scope), typed.typeName());
        return new Slot(
            CodeBlock.builder().addStatement("$T condition = $L", CONDITION, condition).build(), null,
            CodeBlock.builder()
                .addStatement("$T<$T> fields = new $T<>($L)", LINKED_HASH_SET, ANY_FIELD, LINKED_HASH_SET,
                    ProjectionCalls.fromGrouped(names.projectionUnit(typed.typeName()), own, CodeBlock.of("$L", table),
                        ProjectionCalls.NO_ROW_GATE, typed.takesSession()))
                .addStatement("fields.add($T.inline($S).as($S))", DSL, typed.typeName(), QueryNodeEmitter.TYPENAME_COLUMN)
                .build(),
            List.of(), CodeBlock.of("flat"));
    }

    /**
     * Participants a discriminator tells apart: the rows kept to their values, the discriminated
     * selection, and the participants on tables of their own looked up once over every parent's rows.
     */
    private static Slot participants(PageValues page, RootQuery.Discriminated told, String participantsName,
                                     RootReadEmitter.Names names, String table, ProjectionCalls.SelectionScope scope) {
        var helpers = DiscriminatedRootEmitter.participantHelpers(told, page.table(), participantsName, names, scope);
        return new Slot(DiscriminatedRootEmitter.condition(page, told, names, table),
            CodeBlock.of("$L", DiscriminatedRootEmitter.KNOWN), DiscriminatedRootEmitter.selection(told, table, names, scope), helpers,
            helpers.isEmpty() ? CodeBlock.of("flat") : CodeBlock.of("$L(env, dsl, flat, flat.size())", participantsName));
    }

    private static CodeBlock chain(List<CodeBlock> terms) {
        var code = CodeBlock.builder().add("$L", terms.getFirst());
        terms.stream().skip(1).forEach(term -> code.add(".and($L)", term));
        return code.build();
    }
}
