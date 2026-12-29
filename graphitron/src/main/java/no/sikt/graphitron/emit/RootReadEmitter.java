package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.RootQuery.Emitted;
import no.sikt.graphitron.emit.RootQuery.FieldKey;
import no.sikt.graphitron.emit.RootQuery.Key;
import no.sikt.graphitron.emit.RootQuery.LookupArg;
import no.sikt.graphitron.emit.RootQuery.NodeDecode;
import no.sikt.graphitron.emit.RootQuery.Routine;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;
import no.sikt.graphitron.render.ColumnValuesRef;
import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.SourceVersion;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The body of a root read the store states whole: {@code public static <V> <field>$Rows(DSLContext dsl,
 * DataFetchingEnvironment env)}, rendered from {@link RootQuery}'s plain values alone. A read is where its
 * rows come from, a table or a table-valued routine called with its arguments and stepped on from its
 * result, and what is done with them: the root's condition method over the table the rows are read off,
 * that type's projection, the order, and the fetch of a list, one record or a connection's page.
 *
 * <p>The source is the variation point. A table, a routine call and a lookup joining its keys' rows
 * are rendered here; a root over several tables is to arrive as a source of its own, over the same
 * condition, projection and fetch.
 */
public final class RootReadEmitter {

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final TypeName SORT_FIELD_LIST = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(ClassName.get("org.jooq", "SortField"), WildcardTypeName.subtypeOf(Object.class)));
    private static final TypeName FIELD_LIST = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
    private static final TypeName RESULT_OF_RECORD = ParameterizedTypeName.get(RESULT, RECORD);
    private static final TypeName LIST_OF_RECORD = ParameterizedTypeName.get(LIST, RECORD);
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName ARRAYS = ClassName.get("java.util", "Arrays");

    /** The locals a body declares itself, which no parameter's local may take. */
    private static final Set<String> TAKEN = Set.of("dsl", "env", "condition", "orderBy", "ordering", "extraFields",
        "first", "last", "after", "before", "page", "result", "pageCondition", "selectFields", "n", "rows", "i",
        "input", "keys", "flat", "out", "r", "idx", "ordered", "facetBase", "facetConditions", "facetSpecs");

    private RootReadEmitter() {}

    /**
     * The names a root read calls by: its own method, the conditions class and method its occurrence's
     * filter is rendered as, the projection unit of the type it returns, the selection scaffold, and the
     * connection helper a page is requested and its connection built through. Each is the name the emitter of that
     * unit gives it.
     */
    public interface Names {
        String launcherMethod(String parentType, String fieldName);
        ClassName conditionsClass(String parentType);
        String conditionMethod(String parentType, String fieldName);

        /**
         * The method of {@link #conditionsClass} the filters of a read over participants on tables of
         * their own are rendered as on {@code participantType}'s table.
         */
        String participantConditionMethod(String parentType, String fieldName, String participantType);

        /**
         * The method of {@link #conditionsClass} a faceted connection's filters are rendered as with
         * every facet's own predicate left out, which the facets count under.
         */
        String facetBaseConditionMethod(String parentType, String fieldName);

        /** The method of {@link #conditionsClass} one facet's own predicate is rendered as, alone. */
        String facetConditionMethod(String parentType, String fieldName, String facet);

        ClassName projectionUnit(String typeName);
        ClassName selectionOccurrences();
        ClassName connectionHelper();

        /**
         * The run's output package, which places the generated node-id encoder a lookup's node id is
         * decoded by, the column-values helper its keys are coerced through and the client error a
         * node id that does not decode raises.
         */
        String outputPackage();
    }

    /**
     * Whether this emitter renders {@code root}: a list, one record or a connection's page, of a table or a
     * routine, in its order or as the request's {@code @orderBy} argument chooses, or a lookup's list or
     * one record; or a root over a discriminated table the page read admits
     * ({@link DiscriminatedPageQuery#admits}), which {@link DiscriminatedRootEmitter} renders. A
     * connection's page counts its facets where it surfaces them; a lookup is never a connection.
     */
    public static boolean renders(Emitted root) {
        return root.selection() instanceof PageValues.Projected && (root.keys().isEmpty() || root.pageSize() == null)
            || DiscriminatedPageQuery.admits(root);
    }

    /**
     * {@code projected}'s {@code $project} over the fetched field's own selection, or its connection's
     * nodes where {@code scope} says so, off the table local {@code table}, ungated; it takes the
     * executing {@code DSLContext} where the projection reads the session.
     */
    static CodeBlock projection(PageValues.Projected projected, Names names, ProjectionCalls.SelectionScope scope,
                                String table) {
        return ProjectionCalls.fromGrouped(names.projectionUnit(projected.typeName()),
            ProjectionCalls.envSelection(names.selectionOccurrences(), scope), CodeBlock.of("$L", table),
            ProjectionCalls.NO_ROW_GATE, projected.takesSession());
    }

    /**
     * Whether {@code root}'s body orders its rows by its order dispatch ({@link OrderDispatchEmitter}),
     * calling its orders' methods on their {@code <Table>Orders} units ({@link OrderMethodEmitter}): a
     * list or a connection's page this emitter renders, read in an order of its own. A page orders,
     * seeks and writes its cursors through the {@link OrderedEmitter} carrier the method returns.
     */
    public static boolean callsOrderMethod(Emitted root) {
        return renders(root) && root.list() && root.keys().isEmpty() && root.dispatch() != null;
    }

    /**
     * What the body hands back: the store's connection class for a connection, {@code connection} being
     * the store's answer for the root's field, the fetched rows for a list, one slot per key for a
     * lookup's list, a slot for a key no row matched holding {@code null}, which a jOOQ {@code Result}
     * does not carry, and the one record or {@code null} otherwise.
     */
    public static TypeName valueTypeOf(Emitted root, Names names, ConnectionsQuery.FieldConnection connection) {
        if (root.pageSize() != null) {
            return ConnectionConstruction.classOf(names.connectionHelper(), connection);
        }
        if (!root.list()) {
            return RECORD;
        }
        // A discriminated page's records are merged with their participants' rows after the fetch.
        return root.keys().isEmpty() && root.selection() instanceof PageValues.Projected ? RESULT_OF_RECORD : LIST_OF_RECORD;
    }

    /**
     * Whether {@code root}'s keys carry a node id, as an argument or as a field of the input object
     * an argument takes, or a parameter of the routine it calls takes one's key column: the body then
     * decodes it through the generated node-id encoder, which the fetchers class the body sits in must
     * reach.
     */
    public static boolean decodesNodeId(Emitted root) {
        if (root.routine() != null && root.routine().arguments().stream().anyMatch(RoutineArgumentQuery.Argument::nodeId)) {
            return true;
        }
        return root.keys().stream().anyMatch(key -> switch (key) {
            case LookupArg.NodeId ignored -> true;
            case LookupArg.Scalar ignored -> false;
            case LookupArg.Fields fields -> fields.fields().stream().anyMatch(field -> field instanceof FieldKey.NodeId);
        });
    }

    /**
     * The body and the helpers it calls, each routine argument's node id decode, which the caller adds
     * to the class beside the body.
     */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers) {
        public Rendered {
            helpers = List.copyOf(helpers);
        }
    }

    /**
     * The body and its helpers. {@code connection} is the store's answer for the root's field where it
     * is a connection. Where the type's projection reads the session its {@code $project} takes the
     * executing {@code DSLContext}, a session-reading condition inside it reading the handle off it.
     */
    public static Rendered render(Emitted root, Names names, ConnectionsQuery.FieldConnection connection) {
        if (!renders(root)) {
            throw new IllegalStateException("Graphitron generator bug (root read): " + root.coordinate()
                + " is no read this emitter renders; its caller dispatched it here regardless");
        }
        if (!(root.selection() instanceof PageValues.Projected projected)) {
            return DiscriminatedRootEmitter.render(root, names, connection);
        }
        boolean page = root.pageSize() != null;
        if (page && connection == null) {
            throw new IllegalStateException("Graphitron generator bug (root read): the store states "
                + root.coordinate() + " a connection and states no connection class for its field");
        }
        var method = MethodSpec.methodBuilder(names.launcherMethod(root.parentType(), root.fieldName()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueTypeOf(root, names, connection))
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ENV, "env");
        var source = !root.keys().isEmpty() ? lookupRows(root, names)
            : root.routine() == null ? table(root.table()) : routine(root, names);
        method.addCode(source.declarations());

        var condition = root.condition() == null
            ? CodeBlock.of("$T.noCondition()", DSL)
            : conditionCall(root.page(), names, source.terminal());
        method.addStatement("$T condition = $L", CONDITION, condition);
        // The type's projection over the fetched field's own selection, or its connection's nodes.
        var projection = projection(projected, names, ProjectionCalls.SelectionScope.of(page), source.terminal());
        if (page) {
            method.addCode(order(root, names, source.terminal(), true));
            method.addCode(connectionPage(root, names, connection, source, projection, CodeBlock.of("result"), null));
            return new Rendered(method.build(), source.helpers());
        }

        if (source.shape() instanceof Shape.KeyedList keyed) {
            method.addCode(keyedList(source, keyed, projection));
            return new Rendered(method.build(), source.helpers());
        }
        boolean ordered = root.list() && root.dispatch() != null;
        if (ordered) {
            method.addCode(order(root, names, source.terminal(), false));
        }
        var fetch = CodeBlock.builder()
            .add("dsl\n").indent()
            .add(".select($L)\n", projection)
            .add(".from($L)\n", source.from())
            .add(".where(condition)\n");
        if (ordered) {
            fetch.add(".orderBy(orderBy)\n");
        }
        fetch.add(root.list() ? ".fetch()" : ".fetchOne()").unindent();
        method.addStatement("return $L", fetch.build());
        return new Rendered(method.build(), source.helpers());
    }

    // ---------------------------------------------------------------------------------------------
    // The keyed list: a lookup's list, one slot per key.
    // ---------------------------------------------------------------------------------------------

    /**
     * A lookup's list: the rows its keys match, fetched with no order, the key index the source states
     * selected beside the projection under its label {@link KeyedValues#INDEX}, each row placed at
     * that index among the slots the source states, so the answer holds one slot per key in key order.
     * A key no row matched leaves its slot {@code null}, and a key several rows match keeps the first
     * the database yields, since a lookup's key columns need not be unique; a key given twice is
     * answered at each of its positions. The input order is the scatter's, so the select needs none.
     */
    private static CodeBlock keyedList(Source source, Shape.KeyedList keyed, CodeBlock projection) {
        var code = CodeBlock.builder();
        code.addStatement("$T selectFields = new $T<>($L)", FIELD_LIST, ARRAY_LIST, projection);
        code.addStatement("selectFields.add($L)", keyed.indexField());
        code.add("$T flat = dsl\n", RESULT_OF_RECORD).indent()
            .add(".select(selectFields)\n")
            .add(".from($L)\n", source.from())
            .add(".where(condition)\n")
            .add(".fetch();\n").unindent();
        code.addStatement("$T[] out = new $T[$L]", RECORD, RECORD, keyed.slotCount());
        code.beginControlFlow("for ($T r : flat)", RECORD)
            .addStatement("int idx = r.get($S, $T.class)", KeyedValues.INDEX, Integer.class)
            .beginControlFlow("if (out[idx] == null)")
            .addStatement("out[idx] = r")
            .endControlFlow()
            .endControlFlow();
        return code.addStatement("return $T.asList(out)", ARRAYS).build();
    }

    /**
     * The order a list or a page is read in: the {@link OrderDispatchEmitter#ORDERED} carrier its dispatch
     * picks over {@code table}, the client's pick read off the request, and for a list the
     * {@code orderBy} local of its sort fields; a page orders, seeks and reads its cursor through the
     * carrier itself.
     */
    static CodeBlock order(Emitted root, Names names, String table, boolean page) {
        return order(root.page(), names, table, page);
    }

    /** {@link #order(Emitted, Names, String, boolean)} for a read at a root or under a parent alike. */
    static CodeBlock order(PageValues values, Names names, String table, boolean page) {
        var dispatch = values.dispatch();
        if (dispatch == null) {
            throw new IllegalStateException("Graphitron generator bug (root read): the store states "
                + values.coordinate() + " a read in an order and no order it is read in");
        }
        var code = CodeBlock.builder().add(OrderDispatchEmitter.ordered(dispatch, table,
            argument -> CodeBlock.of("env.getArgument($S)", argument), names.outputPackage()));
        if (!page) {
            code.addStatement("$T orderBy = $L.$L()", SORT_FIELD_LIST, OrderDispatchEmitter.ORDERED,
                OrderedEmitter.SORT_FIELDS);
        }
        return code.build();
    }

    /**
     * A connection's page: the four page arguments, the page the helper requests over the order and the
     * projection, the order's carrier its dispatch picks ordering and seeking it, and the store's
     * connection class built over the page, its count reading the same source and condition the page
     * ran under on the root's own connection where the store states one, else on the request's, and
     * where it surfaces facets, their buckets counted on that connection too ({@link #facets}). The
     * connection is built over {@code rows}, an expression of the page's records read off the fetched
     * {@code result}. {@code restriction}, where not {@code null}, is a predicate the page's condition
     * carries beside the root's filters, which the facets count under too.
     */
    static CodeBlock connectionPage(Emitted root, Names names, ConnectionsQuery.FieldConnection connection,
            Source source, CodeBlock projection, CodeBlock rows, CodeBlock restriction) {
        var helper = names.connectionHelper();
        var code = CodeBlock.builder();
        code.addStatement("Integer first = env.getArgument($S)", "first");
        code.addStatement("Integer last = env.getArgument($S)", "last");
        code.addStatement("String after = env.getArgument($S)", "after");
        code.addStatement("String before = env.getArgument($S)", "before");
        code.addStatement("$T page = $T.pageRequest(first, last, after, before, $L, $L, $L, $L)",
            helper.nestedClass("PageRequest"), helper, root.pageSize(),
            "ordered." + OrderedEmitter.SORT_FIELDS + "()", "ordered.cursorFields()", projection);
        var select = CodeBlock.builder()
            .add("dsl\n")
            .add(".select(page.selectFields())\n")
            .add(".from($L)\n", source.from())
            .add(".where(condition)");
        var fetch = CodeBlock.builder().add("ordered.page($L,\n", select.build())
            .add("    page.backward(), page.backward() ? page.before() : page.after())\n");
        code.add(ConnectionConstruction.fetchPage(helper, connection, RESULT_OF_RECORD, "result",
            fetch.add(".limit(page.limit())\n").add(".fetch()").build()));
        code.addStatement("$T pageCondition = condition", CONDITION);
        var count = ConnectionConstruction.countOf(CodeBlock.of("new $T($L, pageCondition).count($L)",
            helper.nestedClass("Scoped"), source.from(),
            ConnectionConstruction.closureDsl(helper, root.connection() != null, ConnectionConstruction.COUNT_ENV)));
        code.addStatement("$T rows = $L", LIST_OF_RECORD, rows);
        CodeBlock facetsOf = null;
        if (connection.faceted()) {
            code.add(facets(root.page(), names, source, restriction));
            facetsOf = ConnectionConstruction.facetsOf(helper, connection, root.connection() != null);
        } else if (root.faceted()) {
            throw new IllegalStateException("Graphitron generator bug (root read): the store states facets of "
                + root.coordinate() + " and a connection class for its field filling none");
        }
        return code.addStatement("return $L", ConnectionConstruction.build(helper, connection, "rows", count, facetsOf))
            .build();
    }

    /**
     * The locals a connection's facets closure buckets ({@link ConnectionConstruction#facetsOf}): the
     * root's filters with every facet's own predicate left out, and {@code restriction} where there is
     * one, as {@code facetBase}; each facet's own predicate by its name, as {@code facetConditions}; and
     * per facet, as {@code facetSpecs}, what its counts group: a facet taking no step groups the rows of
     * the read's own source by its column and counts rows, and a facet reached by steps joins them onto
     * that source, from the table the rows are read off, each step on its column pairs and the condition methods it joins
     * by, groups by its column on the last step's table and counts distinct rows of the read's table by
     * that table's primary key, since a step may reach several rows for one. A read under a parent
     * hands a source joining its batch's keys, so every arm can group by the parent too.
     */
    static CodeBlock facets(PageValues page, Names names, Source source, CodeBlock restriction) {
        if (page.condition() == null) {
            throw new IllegalStateException("Graphitron generator bug (read): the store states "
                + page.coordinate() + " a faceted connection with no condition method, where its facets are"
                + " filters and every filtered field has one");
        }
        var helper = names.connectionHelper();
        String table = source.terminal();
        var code = CodeBlock.builder();
        var base = conditionsCall(page, names, names.facetBaseConditionMethod(page.parentType(), page.fieldName()), table,
            true);
        code.addStatement("$T facetBase = $L", CONDITION,
            restriction == null ? base : CodeBlock.of("$L.and($L)", base, restriction));
        code.addStatement("$T<$T, $T> facetConditions = new $T<>()", MAP, String.class, CONDITION,
            ClassName.get("java.util", "LinkedHashMap"));
        for (var facet : page.facets()) {
            code.addStatement("facetConditions.put($S, $L)", facet.name(), conditionsCall(page, names,
                names.facetConditionMethod(page.parentType(), page.fieldName(), facet.name()), table, false));
        }
        var spec = helper.nestedClass("FacetSpec");
        var anyField = ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class));
        var specs = new ArrayList<CodeBlock>();
        for (int i = 0; i < page.facets().size(); i++) {
            var facet = page.facets().get(i);
            if (facet.steps().isEmpty()) {
                specs.add(CodeBlock.of("new $T($S, $L, $L.$L, $L, new $T[0])", spec, facet.name(), source.from(), table,
                    facet.column().javaName(), facet.valueNullable(), anyField));
                continue;
            }
            if (page.table().primaryKeyColumns().isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (read): the store states "
                    + page.coordinate() + " a facet reached by steps over " + page.table().tableName()
                    + ", which has no primary key, where FACET_REFERENCE_WITHOUT_PRIMARY_KEY refuses it");
            }
            var joined = CodeBlock.builder().add("$L", source.from());
            String left = table;
            for (int h = 0; h < facet.steps().size(); h++) {
                var step = facet.steps().get(h);
                String alias = "facet" + i + "Step" + h;
                code.addStatement("$T $L = $T.$L.as($S)", CatalogRefs.tableClass(step.target()), alias,
                    CatalogRefs.constantsClass(step.target()), step.target().javaFieldName(), alias);
                var on = new ArrayList<CodeBlock>();
                for (var pair : step.pairs()) {
                    on.add(ColumnComparison.equality(left, pair.from(), alias, pair.to()));
                }
                for (var method : step.methods()) {
                    on.add(CodeBlock.of("$T.$L($L, $L)", CatalogRefs.className(method.className()),
                        method.methodName(), left, alias));
                }
                if (on.isEmpty()) {
                    throw new IllegalStateException("Graphitron generator bug (read): the store states a step"
                        + " of " + page.coordinate() + "'s facet " + facet.name() + " joining on nothing, where every"
                        + " step joins on a key's columns or a condition method");
                }
                joined.add(".join($L).on($L)", alias, CodeBlock.join(on, ", "));
                left = alias;
            }
            var key = new ArrayList<CodeBlock>();
            for (var column : page.table().primaryKeyColumns()) {
                key.add(CodeBlock.of("$L.$L", table, column.javaName()));
            }
            specs.add(CodeBlock.of("new $T($S, $L, $L.$L, $L, new $T[] {$L})", spec, facet.name(), joined.build(), left,
                facet.column().javaName(), facet.valueNullable(), anyField, CodeBlock.join(key, ", ")));
        }
        return code.addStatement("$T<$T> facetSpecs = $T.of($L)", LIST, spec, LIST, CodeBlock.join(specs, ",\n"))
            .build();
    }

    /**
     * The local a read under a parent holds its batch's keys in, a list of rows of its parents' keys,
     * which a condition method taking the batch's keys is handed.
     */
    static final String KEY_ROWS = "keyRows";

    /**
     * {@code <Conditions>.<method>(<table>, env.getArguments()[, env][, dsl][, keyRows])}, called as the
     * read's own condition is, the batch's keys handed over only where {@code keyed}: a facet's own
     * predicate is its value's filter alone and takes none ({@link ConditionQuery.Row#facetOwn}).
     */
    private static CodeBlock conditionsCall(PageValues page, Names names, String method, String table, boolean keyed) {
        return conditionsCall(page, page.condition(), names, method, table, keyed);
    }

    /**
     * The condition method {@code participant}'s table has, of a read over participants on tables of
     * their own, called on {@code table} as {@link #conditionCall} calls a read's own.
     */
    static CodeBlock participantConditionCall(PageValues page, String participant, RootQuery.Signature condition,
                                              Names names, String table) {
        return conditionsCall(page, condition, names,
            names.participantConditionMethod(page.parentType(), page.fieldName(), participant), table, true);
    }

    private static CodeBlock conditionsCall(PageValues page, RootQuery.Signature condition, Names names, String method,
                                            String table, boolean keyed) {
        var call = CodeBlock.builder().add("$T.$L($L, env.getArguments()", names.conditionsClass(page.parentType()),
            method, table);
        if (condition.takesContext()) {
            call.add(", env");
        }
        if (condition.takesSession()) {
            call.add(", dsl");
        }
        // The batch's keys, which a read under a parent holds as rows of its parents' keys.
        if (keyed && condition.takesKeys()) {
            call.add(", $L", KEY_ROWS);
        }
        return call.add(")").build();
    }

    /**
     * Where a read's rows come from: the statements it opens the body with, a return that answers
     * before any row is read among them, the table local the condition, projection and order read the
     * rows off, what the select runs over, its joins on, the shape its answer takes, and the helpers its
     * declarations call, which go into the class beside the body.
     */
    record Source(CodeBlock declarations, String terminal, CodeBlock from, Shape shape,
                          List<MethodSpec> helpers) {

        /** A source whose answer is the shape the root states, calling no helper. */
        Source(CodeBlock declarations, String terminal, CodeBlock from) {
            this(declarations, terminal, from, new Shape.Stated(), List.of());
        }

        /** A source whose answer takes {@code shape}, calling no helper. */
        Source(CodeBlock declarations, String terminal, CodeBlock from, Shape shape) {
            this(declarations, terminal, from, shape, List.of());
        }
    }

    /** The shape a source's answer takes. */
    sealed interface Shape {

        /** The root's own: its list, its one record or its connection's page. */
        record Stated() implements Shape {}

        /**
         * One slot per key: {@code slotCount} the number of slots, and {@code indexField} the field
         * of the source's rows carrying each row's slot.
         */
        record KeyedList(CodeBlock slotCount, CodeBlock indexField) implements Shape {}
    }

    /** A table, read whole. */
    static Source table(TableRef table) {
        String local = localOf(table);
        return new Source(declare(table, local), local, CodeBlock.of("$L", local));
    }

    /**
     * {@link #table(TableRef)}, its local added to {@code locals}, and aliased apart where a table
     * already among them took it, suffixed by {@code suffix}.
     */
    static Source table(TableRef table, Set<String> locals, String suffix) {
        String local = localOf(table);
        if (locals.add(local)) {
            return new Source(declare(table, local), local, CodeBlock.of("$L", local));
        }
        String aliased = local + suffix;
        locals.add(aliased);
        return new Source(CodeBlock.builder().addStatement("$T $L = $T.$L.as($S)", CatalogRefs.tableClass(table), aliased,
            CatalogRefs.constantsClass(table), table.javaFieldName(), aliased).build(), aliased,
            CodeBlock.of("$L", aliased));
    }

    /** The table's local, its class's simple name lower-camelled: {@code Film} to {@code filmTable}. */
    private static String localOf(TableRef table) {
        var simple = CatalogRefs.tableClass(table).simpleName();
        return Character.toLowerCase(simple.charAt(0)) + simple.substring(1) + "Table";
    }

    /** {@code <TableClass> <local> = <Tables>.<FIELD>;}. */
    private static CodeBlock declare(TableRef table, String local) {
        return CodeBlock.builder().addStatement("$T $L = $T.$L", CatalogRefs.tableClass(table), local,
            CatalogRefs.constantsClass(table), table.javaFieldName()).build();
    }

    /**
     * A table-valued routine called with its arguments, each read into a local first by
     * {@link RoutineArgumentEmitter}, which the routine write shares, its node id decodes the helpers
     * the source carries, then joined on to each table a step reaches, on the columns the step pairs
     * and the condition methods it states.
     */
    private static Source routine(Emitted root, Names names) {
        var routine = root.routine();
        var code = CodeBlock.builder();
        var arguments = RoutineArgumentEmitter.render(root.coordinate(), routine.arguments(), TAKEN, routine::decodeOf,
            runtime(names));
        arguments.reads().forEach(code::addStatement);
        var locals = new HashSet<String>();
        String resultLocal = localOf(routine.result());
        locals.add(resultLocal);
        code.addStatement("$T $L = $T.$L($L)", CatalogRefs.tableClass(routine.result()), resultLocal,
            CatalogRefs.className(routine.routinesClass()), routine.method(),
            CodeBlock.join(arguments.arguments(), ", "));
        var joined = join(code, locals, resultLocal, routine.hops());
        return new Source(code.build(), joined.terminal(), joined.from(), new Shape.Stated(), arguments.helpers());
    }

    /** What a run of hops reaches: the last table's local, and the joins from the first on. */
    record Joined(String terminal, CodeBlock from) {}

    /**
     * Joins {@code hops} on from the table {@code start} holds, declaring each table a hop reaches
     * into {@code code}, a table already among {@code locals} aliased apart from the first: each hop
     * joins on the columns it pairs and the condition methods it states, never filters by them.
     */
    static Joined join(CodeBlock.Builder code, Set<String> locals, String start, List<RootQuery.JoinHop> hops) {
        return join(code, locals, start, hops, start);
    }

    /**
     * {@link #join(CodeBlock.Builder, Set, String, List)}, where a step calling a routine is declared as
     * its call made per row of the table it leaves and joined laterally ({@link RoutineStepEmitter});
     * {@code coordinate} names the read in a generator-bug message.
     */
    static Joined join(CodeBlock.Builder code, Set<String> locals, String start, List<RootQuery.JoinHop> hops,
                       String coordinate) {
        var from = CodeBlock.builder().add("$L", start);
        String left = start;
        int step = 0;
        for (var hop : hops) {
            step++;
            String local = localOf(hop.target());
            if (hop.routine() != null) {
                local = "hop" + step;
                locals.add(local);
                code.add(RoutineStepEmitter.declare(coordinate, hop.routine(), CatalogRefs.tableClass(hop.target()),
                    local, left));
                from.add("$L", RoutineStepEmitter.join(local));
                left = local;
                continue;
            }
            // A table reached twice is aliased apart from the first.
            boolean again = !locals.add(local);
            if (again) {
                local = local + step;
                locals.add(local);
                code.addStatement("$T $L = $T.$L.as($S)", CatalogRefs.tableClass(hop.target()), local,
                    CatalogRefs.constantsClass(hop.target()), hop.target().javaFieldName(), local);
            } else {
                code.add(declare(hop.target(), local));
            }
            var on = new ArrayList<CodeBlock>();
            for (var pair : hop.pairs()) {
                on.add(ColumnComparison.equality(left, pair.from(), local, pair.to()));
            }
            for (var method : hop.methods()) {
                on.add(CodeBlock.of("$T.$L($L, $L)", CatalogRefs.className(method.className()),
                    method.methodName(), left, local));
            }
            from.add(".join($L).on($L)", local, CodeBlock.join(on, ", "));
            left = local;
        }
        return new Joined(left, from.build());
    }

    /** The generated runtime a node id argument is decoded through, placed by the run's output package. */
    private static NodeIdDecodeEmitter.Runtime runtime(Names names) {
        return new NodeIdDecodeEmitter.Runtime(nodeIdEncoder(names.outputPackage()), names.outputPackage());
    }

    /** The generated node-id encoder, which the run places under its output package. */
    private static ClassName nodeIdEncoder(String outputPackage) {
        return ClassName.get(outputPackage + ".util", "NodeIdEncoder");
    }

    /**
     * One column of a lookup's key row: the column of the lookup's table it lands on, and the value
     * read for it per key, a client's wire value coerced at that column or a position of a decoded
     * node id's record.
     */
    private record KeyCell(ColumnRef column, CodeBlock value) {}

    /**
     * A lookup's keys, joined to its table as rows of a {@code VALUES} table: each key argument read
     * once, {@code n} keys, the length of the first list argument, or one where none is a list, no keys
     * answering the empty list or {@code null} before any row is built, since {@code VALUES} takes no
     * empty set of rows, then per key one typed row, its index followed by its key columns, each bound
     * at its column's own {@code DataType}, a column key's wire value read at its column as the store
     * states its conversion. A node id is decoded once per key, a top-level one failing the field where
     * it is absent or does not decode, one read off an input object's field leaving its columns
     * {@code null} where it is absent and failing the field where it does not decode. The table joins
     * the rows on every key column; a list is the keyed list, {@code n} slots placed by each row's
     * index. The condition method already leaves the key arguments out.
     */
    private static Source lookupRows(Emitted root, Names names) {
        String table = localOf(root.table());
        var used = new HashSet<>(TAKEN);
        used.add(table);
        var declarations = CodeBlock.builder().add(declare(root.table(), table));
        // Each argument read once, into a local named after it.
        var locals = new ArrayList<String>();
        String primary = null;
        for (var key : root.keys()) {
            String local = localFor(key.argument(), used);
            locals.add(local);
            if (key.list()) {
                declarations.addStatement("$T<?> $L = env.getArgument($S)", LIST, local, key.argument());
                if (primary == null) primary = local;
            } else {
                declarations.addStatement("$T $L = env.getArgument($S)", Object.class, local, key.argument());
            }
        }
        if (primary == null) {
            declarations.addStatement("int n = 1");
        } else {
            declarations.addStatement("int n = $L == null ? 0 : $L.size()", primary, primary);
        }
        if (root.list()) {
            declarations.addStatement("if (n == 0) return $T.of()", LIST);
        } else {
            declarations.addStatement("if (n == 0) return null");
        }

        // Per key, the decodes first, then the cells they and the wire values fill. The encoder and
        // the client error are reached only where a key decodes a node id.
        var outputPackage = names.outputPackage();
        var columnValues = ColumnValuesRef.of(outputPackage);
        boolean decodes = decodesNodeId(root);
        var encoder = decodes ? nodeIdEncoder(outputPackage) : null;
        var clientException = decodes ? NodeIdDecodeFailure.clientException(outputPackage) : null;
        var decoded = CodeBlock.builder();
        var cells = new ArrayList<KeyCell>();
        for (int a = 0; a < root.keys().size(); a++) {
            var key = root.keys().get(a);
            String local = locals.get(a);
            var element = key.list() ? CodeBlock.of("$L.get(i)", local) : CodeBlock.of("$L", local);
            switch (key) {
                case LookupArg.Scalar scalar -> cells.add(new KeyCell(scalar.column(),
                    atColumn(scalar.conversion(), table, scalar.column(), element, local, columnValues, used)));
                case LookupArg.NodeId nodeId -> {
                    String record = localFor(local + "Record", used);
                    decoded.add(decode(nodeId.decode(), nodeId.container(), element, local + "Wire", record, true,
                        encoder, clientException, used));
                    var columns = nodeId.targetColumns();
                    for (int j = 0; j < columns.size(); j++) {
                        cells.add(new KeyCell(columns.get(j), CodeBlock.of("$L == null ? null : $L.value$L()",
                            record, record, j + 1)));
                    }
                }
                case LookupArg.Fields fields -> {
                    for (var field : fields.fields()) {
                        var wire = CodeBlock.of("(($T<?, ?>) $L).get($S)", MAP, element, field.field());
                        String stem = local + Character.toUpperCase(field.field().charAt(0))
                            + field.field().substring(1);
                        switch (field) {
                            case FieldKey.Column column -> cells.add(new KeyCell(column.column(),
                                atColumn(column.conversion(), table, column.column(), wire, stem, columnValues, used)));
                            case FieldKey.NodeId nodeId -> {
                                String record = localFor(stem + "Record", used);
                                decoded.add(decode(nodeId.decode(), nodeId.container(), wire, stem + "Wire", record,
                                    false, encoder, clientException, used));
                                for (int j = 0; j < nodeId.targetColumns().size(); j++) {
                                    cells.add(new KeyCell(nodeId.targetColumns().get(j), CodeBlock.of(
                                        "$L == null ? null : $L.value$L()", record, record, j + 1)));
                                }
                            }
                        }
                    }
                }
            }
        }
        // One key row per position, typed up to the widest typed row and a RowN past it, its decodes
        // first, then the derived table collected from them, its index column first, each key column
        // labelled by the SQL name of the column it lands on.
        var input = new KeyedValues(root.fieldName() + "Input", CodeBlock.of("$L", table),
            cells.stream().map(KeyCell::column).toList());
        declarations.addStatement("$T<$T> keys = new $T<>(n)", LIST, input.keyRowType(), ARRAY_LIST);
        declarations.beginControlFlow("for (int i = 0; i < n; i++)");
        declarations.add(decoded.build());
        declarations.addStatement("keys.add($L)", input.keyRow(cells.stream().map(KeyCell::value).toList()));
        declarations.endControlFlow();
        declarations.add(input.declare("input", CodeBlock.of("n"), CodeBlock.of("i"), "keys"));

        var from = CodeBlock.of("$L.join(input).on($L)", table, input.on("input"));
        Shape shape = root.list()
            ? new Shape.KeyedList(CodeBlock.of("n"), KeyedValues.index("input"))
            : new Shape.Stated();
        return new Source(declarations.build(), table, from, shape);
    }

    /**
     * A client's wire value as a value of the lookup table's column it is a key of, as the store
     * states its conversion ({@link ColumnConversion#atColumn}), an enum constant's pattern variable
     * named after {@code stem} apart from the body's other locals.
     */
    private static CodeBlock atColumn(String conversion, String table, ColumnRef column, CodeBlock wire, String stem,
                                      ClassName columnValues, Set<String> used) {
        return ColumnConversion.atColumn(conversion, CatalogRefs.columnType(column),
            CodeBlock.of("$L.$L", table, column.javaName()), wire, () -> localFor(stem + "Name", used), columnValues);
    }

    /**
     * One node id decoded into {@code record}, the record of its node's key columns, by the node's
     * decoder on the generated encoder. A {@code required} id fails the field where it is absent or
     * does not decode; another fails it only where it is present and does not decode, its record
     * {@code null} where it is absent.
     *
     * <p>An id named for an interface or union, {@code container}, is judged by its
     * {@code memberOf<Container>} first, which fails the field for an id of no member; an id of the
     * member on the lookup's table decodes, and another member's leaves {@code record} {@code null},
     * keying no row, so its position answers {@code null}.
     */
    private static CodeBlock decode(NodeDecode decode, Optional<String> container, CodeBlock element, String wireStem,
            String record, boolean required, ClassName encoder, ClassName clientException, Set<String> used) {
        String wire = localFor(wireStem, used);
        String text = localFor(wire + "String", used);
        // The refusal declares these two off the wire local's name.
        used.add(wire + "Text");
        used.add(wire + "Peeked");
        var recordType = ParameterizedTypeName.get(ClassName.get("org.jooq", "Record" + decode.keyColumns().size()),
            decode.keyColumns().stream().map(CatalogRefs::columnType).toArray(TypeName[]::new));
        if (container.isPresent()) {
            var member = CodeBlock.builder()
                .addStatement("$T $L = $L", Object.class, wire, element)
                .addStatement("$T $L = $L instanceof $T $L && $S.equals($T.$L($L)) ? $T.$L($L) : null", recordType,
                    record, wire, String.class, text, decode.nodeType(), encoder,
                    NodeIdHelperNames.memberOf(container.get()), text, encoder, NodeIdHelperNames.decode(decode.nodeType()),
                    text);
            if (required) {
                member.beginControlFlow("if (!($L instanceof $T))", wire, String.class)
                    .add(NodeIdDecodeFailure.throwStatement(clientException, encoder, decode.typeId(), decode.nodeType(),
                        wire))
                    .endControlFlow();
            }
            return member.build();
        }
        return CodeBlock.builder()
            .addStatement("$T $L = $L", Object.class, wire, element)
            .addStatement("$T $L = $L instanceof $T $L ? $T.$L($L) : null", recordType, record, wire, String.class,
                text, encoder, NodeIdHelperNames.decode(decode.nodeType()), text)
            .beginControlFlow(required ? "if ($L == null)" : "if ($L != null && $L == null)",
                required ? new Object[] {record} : new Object[] {wire, record})
            .add(NodeIdDecodeFailure.throwStatement(clientException, encoder, decode.typeId(), decode.nodeType(),
                wire))
            .endControlFlow()
            .build();
    }

    /**
     * A local named after {@code name}, apart from every local the body already declares and from the
     * language's keywords.
     */
    private static String localFor(String name, Set<String> used) {
        String local = name;
        if (!SourceVersion.isName(local) || used.contains(local)) {
            local = name + "Argument";
        }
        for (int k = 2; used.contains(local); k++) {
            local = name + "Argument" + k;
        }
        used.add(local);
        return local;
    }

    /**
     * {@code <Conditions>.<field>Condition(<table>, env.getArguments()[, env][, dsl][, keyRows])}: a read's
     * condition method over the table its rows are read off, at a root and inside a child's page alike,
     * with the arguments its field was fetched with, and under a parent the batch's keys where it takes
     * them.
     */
    static CodeBlock conditionCall(PageValues page, Names names, String terminal) {
        return conditionsCall(page, names, names.conditionMethod(page.parentType(), page.fieldName()), terminal, true);
    }
}
