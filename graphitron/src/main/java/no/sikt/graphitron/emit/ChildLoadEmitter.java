package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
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
 * up once over every parent's rows ({@link DiscriminatedRootEmitter#participantHelpers}). Each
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
    private static final TypeName ANY_FIELD = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName LIST_OF_RECORD = ParameterizedTypeName.get(LIST, RECORD);
    private static final TypeName ANY_TABLE = ParameterizedTypeName.get(TABLE, WildcardTypeName.subtypeOf(Object.class));

    /** The label each page row's position in its parent's page is selected under. */
    static final String ORDINAL = "__ord__";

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

    /** The body's name: the field's, then {@code Load}. */
    public static String bodyName(ChildLoadQuery.Load load) {
        return bodyName(load.page().fieldName());
    }

    /** The body's name where the frame calling it is {@code frameName}: the frame's, then {@code Load}. */
    public static String bodyName(String frameName) {
        return frameName + "Load";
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
        if (load.correlation().isEmpty() || list != (connection == null)) {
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

        // The table the key binds, then the hops on from it to the shared table, whose rows the page reads.
        var start = RootReadEmitter.table(load.anchor());
        String anchor = start.terminal();
        var declarations = CodeBlock.builder().add(start.declarations());
        var joined = RootReadEmitter.join(declarations, new HashSet<>(Set.of(anchor)), anchor, load.hops(),
            load.coordinate());
        String table = joined.terminal();
        method.addCode(declarations.build());
        var scope = ProjectionCalls.SelectionScope.of(!list);
        var slot = switch (root.selection()) {
            case PageValues.Projected projected -> projected(root, projected, names, table, scope);
            case PageValues.Participants(var told) -> participants(root, told, participantsName, names, table, scope);
        };
        method.addCode(slot.condition());
        var on = new ArrayList<CodeBlock>();
        for (var pair : load.correlation()) {
            on.add(CodeBlock.of("$L.$L.eq($L.field($S, $L.$L.getDataType()))", anchor, pair.base().javaName(), INPUT,
                pair.key().sqlName(), anchor, pair.base().javaName()));
        }
        method.addStatement("$T correlation = $L", CONDITION, chain(on));

        method.addCode(slot.selection());
        if (list) {
            return listBody(method, load, names, table, anchor, joined.from(), slot, keyType, valueType);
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
     * The statements that hand a re-read ({@link ChildLoadQuery#lifts}) the rows an occurrence wrote or
     * was handed and return its answer, in the body of the occurrence: {@code rows}, a list of records
     * in the order they are answered, each keyed by the load's key columns read off it, and the keys
     * handed together to {@code bodyName}, the load's body, which reads them in one statement. A single
     * record answers the row its key reaches, or null; a list answers one slot per row in its place,
     * null where a row was null or its key reaches nothing, where each key reaches at most one row, and
     * otherwise the rows every key reaches in the rows' order. A batch with no key runs no statement.
     *
     * <pre>{@code
     * List<Record1<Integer>> rowKeys = new ArrayList<>(rows.size());
     * for (Record row : rows) rowKeys.add(row == null ? null : row.into(Tables.FILM.FILM_ID));
     * Set<Record1<Integer>> keys = new LinkedHashSet<>(rowKeys);
     * keys.remove(null);
     * Map<Record1<Integer>, Record> answered = keys.isEmpty() ? Map.of() : addFilmsLift(keys, env, dsl);
     * List<Record> value = new ArrayList<>(rows.size());
     * for (Record1<Integer> key : rowKeys) value.add(key == null ? null : answered.get(key));
     * return value;
     * }</pre>
     */
    public static CodeBlock reread(ChildLoadQuery.Load load, RootReadEmitter.Names names, String bodyName,
                                   CodeBlock rows) {
        if (load.shape() == ChildLoadQuery.Shape.CONNECTION || load.frame().isPresent()) {
            throw new IllegalArgumentException(load.coordinate() + " is no re-read of the rows its occurrence"
                + " wrote or was handed: it is a connection, or runs in a frame of its own");
        }
        var keyType = keyType(load);
        var valueType = valueType(load, names, null);
        var columns = CodeBlock.join(load.key().stream().map(c -> CodeBlock.of("$T.$L.$L",
            CatalogRefs.constantsClass(load.parentTable()), load.parentTable().javaFieldName(), c.javaName())).toList(),
            ", ");
        var code = CodeBlock.builder()
            .addStatement("$T<$T> rowKeys = new $T<>($L.size())", LIST, keyType, ARRAY_LIST, rows)
            .addStatement("for ($T row : $L) rowKeys.add(row == null ? null : row.into($L))", RECORD, rows, columns)
            .addStatement("$T<$T> keys = new $T<>(rowKeys)", SET, keyType, LINKED_HASH_SET)
            .addStatement("keys.remove(null)")
            .addStatement("$T<$T, $T> answered = keys.isEmpty() ? $T.of() : $L(keys, env, dsl)", MAP, keyType, valueType,
                MAP, bodyName);
        if (load.single()) {
            return code.addStatement("return rowKeys.isEmpty() || rowKeys.get(0) == null ? null : answered.get(rowKeys.get(0))")
                .build();
        }
        if (load.answersRowPerKey()) {
            return code.addStatement("$T value = new $T<>(rowKeys.size())", LIST_OF_RECORD, ARRAY_LIST)
                .addStatement("for ($T key : rowKeys) value.add(key == null ? null : answered.get(key))", keyType)
                .addStatement("return value")
                .build();
        }
        return code.addStatement("$T value = new $T<>()", LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("for ($T key : rowKeys) if (key != null && answered.get(key) != null) value.addAll(answered.get(key))",
                keyType)
            .addStatement("return value")
            .build();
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
                                                     RootReadEmitter.Names names, String table, String anchor,
                                                     CodeBlock from, Slot slot, TypeName keyType, TypeName valueType) {
        var root = load.page();
        var index = KeyedValues.index(INPUT);
        var restriction = new ArrayList<CodeBlock>();
        // The key is the correlation's columns read off the parent, so each correlated column's values
        // are the key's cell at its own position.
        var key = load.key();
        for (int i = 0; i < load.correlation().size(); i++) {
            var pair = load.correlation().get(i);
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
        if (load.answersRowPerKey()) {
            // Each key's one row, or null where it reaches none, its record's row gone or hidden.
            method.addStatement("for (int i = 0; i < parents.size(); i++) out.put(parents.get(i),"
                + " byParent.get(i).isEmpty() ? null : byParent.get(i).get(0))");
        } else {
            method.addStatement("for (int i = 0; i < parents.size(); i++) out.put(parents.get(i), byParent.get(i))");
        }
        method.addStatement("return out");
        return new RootReadEmitter.Rendered(method.build(), slot.helpers());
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
