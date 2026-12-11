package no.sikt.graphitron.render;

import no.sikt.graphitron.emit.ValuesJoinRowBuilder;
import no.sikt.graphitron.emit.ConnectionConstruction;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.command.TenantStrategy;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.KeyRestriction;
import no.sikt.graphitron.rewrite.model.On;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;

/**
 * The batched child launcher's composition fragments: the parent-input VALUES derived table
 * built from the delivery arm's key facts, the correlation's step-0 attach, the forward hop
 * chain to the terminal, the WHERE fold (per-hop filters plus the coordinate's condition glue),
 * and the per-cardinality scatter tails; the {@code @pivot} arm's aggregate body
 * ({@link #pivotBody}) shares the parent-input anchor and forks on topology. Twin of the
 * retired split rows-method emission, in
 * the {@code DiscriminatedTableFragments} shape: command arms in, javapoet fragments out,
 * preconditions as named in-scope locals ({@code keys}, {@code env}, and for the single-tenant
 * form a {@code dsl} declared by the caller-supplied declaration fragment) rather than a
 * context object. The reserved {@code __idx__} scatter column is arm-entailed: constant for
 * this delivery, so no extras slot carries it.
 */
public final class BatchedRowsFragments {

    private BatchedRowsFragments() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName TABLE = ClassName.get("org.jooq", "Table");
    private static final ClassName LIST_CN = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");

    /** SELECT-projection alias for the parent-input index; the scatter key. */
    static final String IDX_COLUMN = no.sikt.graphitron.command.ReservedAliases.IDX;

    /** SELECT-projection alias for the windowed row number; the page filter's read. */
    static final String RN_COLUMN = no.sikt.graphitron.command.ReservedAliases.ROW_NUMBER;

    /**
     * The whole rows-method body for one batched child row: skeleton framing (empty-keys gate,
     * the caller-supplied single-tenant {@code dsl} declaration), the prelude, the topology,
     * the WHERE fold, and the cardinality's scatter tail. {@code dslDeclaration} is per-family
     * argument assembly handed in by the shell (the tenancy binding's declaration form is
     * classification-side emission); it is ignored under fanned tenancy, whose {@code dsl} is
     * the scatter lambda's parameter. {@code fanOutNarrowing} is the shell's other tenancy
     * fragment, the trailing narrowing arguments of the fanned scatter call, empty otherwise.
     *
     * <p>The list arm's ordering is the coordinate's own, applied to the whole batch, the same
     * shape {@link #discriminatedBody} renders one arm over. One global ORDER BY plus the
     * {@code __idx__} scatter reproduces the unbatched twin's per-parent ordering, because the
     * scatter appends rows to their key's bucket in fetch order. Under
     * {@link TenantStrategy.Fanned} the statement runs once per tenant and the merge concatenates
     * each tenant's rows in domain order, so the sort holds within a tenant's block rather than
     * across blocks; that is the contract
     * {@code docs/manual/reference/directives/tenantFanOut.adoc} publishes.
     */
    static CodeBlock body(LauncherCommand row, LaunchSource.Correlated.Projected chain,
            CodeBlock dslDeclaration, CodeBlock fanOutNarrowing,
            no.sikt.graphitron.command.CarrierDsl carrierDsl, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections,
            ArgPathHelperRegistry argHelpers) {
        var batched = (no.sikt.graphitron.command.Invocation.Batched) row.invocation();
        String fieldName = row.coordinate().getFieldName();
        var body = CodeBlock.builder();

        // Skeleton framing: the empty-keys gate, then the dsl declaration (single-tenant only;
        // the fanned form's dsl is the lambda parameter).
        body.beginControlFlow("if (keys.isEmpty())");
        body.addStatement("return $T.of()", LIST_CN);
        body.endControlFlow();
        if (row.tenancy() instanceof TenantStrategy.Single) {
            body.add(dslDeclaration);
        }

        var prelude = prelude(body, fieldName, batched.sourceKey(), chain, argHelpers);

        if (row.result() instanceof no.sikt.graphitron.command.ResultShape.Connection conn) {
            connectionTail(body, row, chain, prelude, conn, connections.at(row.coordinate().getTypeName(), row.coordinate().getFieldName()),
                carrierDsl);
            return body.build();
        }

        // Projection: $project(env.getSelectionSet(), terminalAlias, env) + idx.as("__idx__").
        // Typed idx access via parentInput.field(0, Integer.class); see the retired emitter's
        // note on Table.fieldsRow's untyped return.
        TypeName wildField = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        TypeName listOfField = ParameterizedTypeName.get(LIST_CN, wildField);
        body.addStatement("$T selectFields = new $T<>($L)",
            listOfField, ARRAY_LIST,
            ProjectionCall.fromLauncher(className(chain.projection()), prelude.terminalAlias(),
                no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE, row));
        body.addStatement("selectFields.add(parentInput.field(0, $T.class).as($S))",
            Integer.class, IDX_COLUMN);
        // A single child's null contract: the presence columns its fetcher checks (skipped when
        // the projection already selects one) and its probe, both over the terminal row, so the
        // field's own continuation can collapse an absent object without another statement.
        for (var column : chain.presence()) {
            body.beginControlFlow("if (!selectFields.contains($L.$L))", prelude.terminalAlias(), column.javaName());
            body.addStatement("selectFields.add($L.$L)", prelude.terminalAlias(), column.javaName());
            body.endControlFlow();
        }
        if (chain.probe().isPresent()) {
            body.addStatement("selectFields.add($L)",
                PresenceProbeFragments.declare(body, chain.probe().get(), prelude.terminalAlias(), "",
                    TableAliasFragments.tableAliasesBeside(row.selectionOccurrences())));
        }

        // The lookup sibling's key-set narrowing: the emitted input-rows helper's typed
        // Row<M+1>[] (idx + one cell per @lookupKey slot), the arm-entailed empty-input
        // short-circuit (every parent gets an empty list before any SQL; jOOQ rejects an empty
        // VALUES), and the second derived table the topology joins against the terminal.
        String diagnostic = row.coordinate().getTypeName() + "." + fieldName;
        if (chain instanceof LaunchSource.CorrelatedLookupChain lookup) {
            body.addStatement("$T lookupRows = $L(env, $L)",
                LookupRows.rowArrayType(lookup.mapping(), diagnostic),
                lookup.inputRows().methodName(), prelude.terminalAlias());
            body.beginControlFlow("if (lookupRows.length == 0)");
            body.addStatement("return emptyScatter(keys.size())");
            body.endControlFlow();
            body.addStatement("$T lookupInput = $T.values(lookupRows).as($L)",
                LookupRows.inputTableType(lookup.mapping(), diagnostic), DSL,
                LookupRows.aliasArgs(lookup.mapping(), LookupRows.inputTableAlias(fieldName), diagnostic));
        }

        // The list arm's declared sort, one global ORDER BY over the whole batch. The
        // declaration goes here rather than inside the fanned lambda below: the prelude declared
        // the terminal alias outside it and never reassigns it, so one declaration serves the
        // single-tenant and fanned forms alike and the per-tenant statement picks it up by
        // closure.
        boolean single = row.result() instanceof no.sikt.graphitron.command.ResultShape.SingleRecord;
        var ordering = row.result() instanceof no.sikt.graphitron.command.ResultShape.RecordList list
            ? list.ordering()
            : null;
        if (ordering != null) {
            body.add(OrderingBlock.declareSortView(ordering, prelude.terminalAlias()));
        }

        var sel = CodeBlock.builder();
        sel.add("$T<$T> flat = dsl\n", RESULT, RECORD);
        sel.indent();
        sel.add(".select(selectFields)\n");
        fromBridgeAndParentJoin(sel, chain.joinPath(), prelude.aliases(), prelude.firstAlias(),
            chain.correlation(), prelude.joinOnAlias(), prelude.joinOnCols(), prelude.joinOnParentCols(), prelude.keyRestriction());
        if (chain instanceof LaunchSource.CorrelatedLookupChain lookup) {
            sel.add(".join(lookupInput).on($L)\n", LookupRows.onCondition(lookup.mapping(),
                prelude.terminalAlias(), "lookupInput", diagnostic));
        }
        sel.add(".where($L)\n", whereCondition(row, chain, prelude));
        if (ordering != null) {
            sel.add(".orderBy(orderBy)\n");
        }
        sel.add(".fetch();\n");
        sel.unindent();

        if (row.tenancy() instanceof TenantStrategy.Fanned fanned) {
            // The fanned batched form: the same batch statement, one execution per domain
            // tenant through the scatter helper; per-key groups merge across tenants with
            // per-element tenant stamping, markers riding to the fetcher's collapse.
            var ownedConnections = ClassName.get(fanned.carrier().packageName(), fanned.carrier().simpleName());
            // The narrowing values ride the rows method's env, the same one the statement's own
            // filter values are read from, so the domain and the WHERE clause see one argument set.
            body.add("return $T.fanOutBatchRows(env, keys.size(), dsl -> {\n", ownedConnections);
            body.indent();
            body.add(sel.build());
            body.add("return scatterByIdx(flat, keys.size());\n");
            body.unindent();
            body.add("}$L);\n", fanOutNarrowing);
            return body.build();
        }
        body.add(sel.build());
        body.addStatement(single
            ? "return scatterSingleByIdx(flat, keys.size())"
            : "return scatterByIdx(flat, keys.size())");
        return body.build();
    }

    /**
     * The whole rows-method body for a batched {@code @pivot} row: skeleton framing, the shared
     * parent-input VALUES table, the attribute-table alias, and the aggregate topology the arm
     * entails: the parent-input LEFT JOINs the attribute table over the correlation's FK slots
     * (key-preserving, so a row-less parent keeps its group and scatters to one record of null
     * slots, the one-record-per-parent invariant inline delivery satisfies for free) and
     * {@code GROUP BY} on the idx column collapses the batch to one aggregate row per key. The
     * select list is the coordinate's pivot projection unit, the same {@code $project} the
     * inline delivery's multiset arm selects, so the projected aliases cannot drift between
     * the two hosts. No WHERE fold: the leaf carries no filter surface, and a filter would
     * re-drop the null-extended row. Tenancy is single by the command backstop, so the
     * caller-supplied {@code dsl} declaration is added unconditionally.
     */
    static CodeBlock pivotBody(LauncherCommand row, LaunchSource.PivotAggregate pivot,
            CodeBlock dslDeclaration, ArgPathHelperRegistry argHelpers) {
        var batched = (no.sikt.graphitron.command.Invocation.Batched) row.invocation();
        String fieldName = row.coordinate().getFieldName();
        var body = CodeBlock.builder();

        body.beginControlFlow("if (keys.isEmpty())");
        body.addStatement("return $T.of()", LIST_CN);
        body.endControlFlow();
        body.add(dslDeclaration);

        TableRef ownerTable = pivot.correlation().parentKeyOwnerTable();
        var restriction = pivot.keyRestriction();
        declareParentInput(body, batched.sourceKey(), ownerTable, java.util.Optional.of(restriction));

        // The single FK hop's target alias: the one-element chain's alias formula collapses to
        // the lifted form, and the hop's target is always a catalog table (the pivot spec's
        // own pin), so the declaration wraps the bare Tables singleton.
        TableRef pivotTable = pivot.pivotTable();
        String pivotAlias = PathFragments.liftedAlias(pivotTable);
        body.addStatement("$T $L = $T.$L.as($S)",
            CatalogRefs.tableClass(pivotTable), pivotAlias,
            CatalogRefs.constantsClass(pivotTable), pivotTable.javaFieldName(),
            fieldName + "_" + pivotAlias);

        TypeName wildField = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        TypeName listOfField = ParameterizedTypeName.get(LIST_CN, wildField);
        body.addStatement("$T selectFields = new $T<>($L)",
            listOfField, ARRAY_LIST,
            ProjectionCall.pivotFromLauncher(className(pivot.projection()), pivotAlias, row));
        body.addStatement("selectFields.add(parentInput.field(0, $T.class).as($S))",
            Integer.class, IDX_COLUMN);

        // The key-preserving LEFT JOIN's ON, over the correlation's slot pairs (arity-generic):
        // attribute side by column reference, parent-input side by sqlName plus the owner
        // column's DataType, the same division the correlated topology keeps.
        var slots = pivot.correlation().slots();
        List<ColumnRef> targetCols = slots.targetSideColumns();
        List<ColumnRef> sourceCols = slots.sourceSideColumns();
        var onCond = CodeBlock.builder();
        for (int i = 0; i < targetCols.size(); i++) {
            if (i > 0) onCond.add(".and(");
            onCond.add("$L", ColumnComparison.equalityAgainstField(
                pivotAlias, targetCols.get(i), sourceCols.get(i),
                parentInputFieldLookup(sourceCols.get(i), ownerTable)));
            if (i > 0) onCond.add(")");
        }
        onCond.add(".and($L)", keyRestrictionCondition(pivotAlias, restriction, batched.sourceKey()));

        var sel = CodeBlock.builder();
        sel.add("$T<$T> flat = dsl\n", RESULT, RECORD);
        sel.indent();
        sel.add(".select(selectFields)\n");
        sel.add(".from(parentInput)\n");
        sel.add(".leftJoin($L).on($L)\n", pivotAlias, onCond.build());
        sel.add(".groupBy(parentInput.field(0, $T.class))\n", Integer.class);
        sel.add(".fetch();\n");
        sel.unindent();
        body.add(sel.build());

        body.addStatement("return scatterSingleByIdx(flat, keys.size())");
        return body.build();
    }

    /**
     * The whole rows-method body for a batched discriminated-interface child: the correlated
     * arms' framing, prelude and topology (the parent-input VALUES anchor, the step-0 attach to
     * the base table, the WHERE fold) with the participant-driven select list of
     * {@link DiscriminatedTableFragments} in place of one unit's {@code $project}.
     *
     * <p>The composition order is what the two fragment families jointly require. The WHERE fold
     * is hoisted into the {@code condition} local first, because the assembly's discriminator
     * restriction is source-entailed and ANDs itself into that local rather than riding the
     * command's WHERE slot. Then the projection half runs, declaring the {@code fields} set,
     * the detail aliases and the gated cross-table subselects, all addressed against the
     * chain's terminal alias (the base table's local). The {@code __idx__} scatter column joins
     * that set, so no {@code alwaysProject} column list is threaded through: the scatter groups
     * by the parent-input index, never by a projected child column.
     *
     * <p>The ordering is the coordinate's own, applied to the whole batch. One global ORDER BY
     * plus the {@code __idx__} scatter reproduces the unbatched twin's per-parent ordering,
     * because the scatter appends rows to their key's bucket in fetch order.
     */
    static CodeBlock discriminatedBody(LauncherCommand row,
            LaunchSource.DiscriminatedCorrelatedChain chain, CodeBlock dslDeclaration,
            no.sikt.graphitron.command.CarrierDsl carrierDsl, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections,
            ArgPathHelperRegistry argHelpers) {
        var batched = (no.sikt.graphitron.command.Invocation.Batched) row.invocation();
        String fieldName = row.coordinate().getFieldName();
        var body = CodeBlock.builder();

        body.beginControlFlow("if (keys.isEmpty())");
        body.addStatement("return $T.of()", LIST_CN);
        body.endControlFlow();
        body.add(dslDeclaration);

        var prelude = prelude(body, fieldName, batched.sourceKey(), chain, argHelpers);
        String baseLocal = prelude.terminalAlias();

        body.addStatement("$T condition = $L", ClassName.get("org.jooq", "Condition"),
            whereCondition(row, chain, prelude));
        body.add(DiscriminatedTableFragments.projection(
            chain.discriminated(), List.of(), baseLocal, ProjectionCall.scopeOf(row.result()),
            TableAliasFragments.tableAliasesBeside(row.selectionOccurrences())));

        if (row.result() instanceof no.sikt.graphitron.command.ResultShape.Connection conn) {
            discriminatedConnectionTail(body, row, chain, prelude, conn, connections.at(row.coordinate().getTypeName(), row.coordinate().getFieldName()),
                carrierDsl);
            return body.build();
        }

        var list = (no.sikt.graphitron.command.ResultShape.RecordList) row.result();
        body.addStatement("$L.add(parentInput.field(0, $T.class).as($S))",
            DiscriminatedTableFragments.FIELDS_LOCAL, Integer.class, IDX_COLUMN);

        var step = CodeBlock.builder();
        step.add("$T step = dsl\n", ParameterizedTypeName.get(
            ClassName.get("org.jooq", "SelectJoinStep"), RECORD));
        step.indent();
        step.add(".select(new $T<>($L))\n", ARRAY_LIST, DiscriminatedTableFragments.FIELDS_LOCAL);
        fromBridgeAndParentJoin(step, chain.joinPath(), prelude.aliases(), prelude.firstAlias(),
            chain.correlation(), prelude.joinOnAlias(), prelude.joinOnCols(),
            prelude.joinOnParentCols(), prelude.keyRestriction());
        step.unindent();
        step.add(";\n");
        body.add(step.build());
        body.add(DiscriminatedTableFragments.joinedDetailJoins(chain.discriminated(), baseLocal));

        boolean ordered = list.ordering() != null;
        if (ordered) {
            body.add(OrderingBlock.declareSortView(list.ordering(), baseLocal));
        }
        body.addStatement("$T<$T> flat = step.where(condition)$L.fetch()", RESULT, RECORD,
            ordered ? ".orderBy(orderBy)" : "");
        body.addStatement("return scatterByIdx(flat, keys.size())");
        return body.build();
    }

    /**
     * The discriminated binder of {@link #windowedPageTail}: the page request observes the
     * populated {@link DiscriminatedTableFragments#FIELDS_LOCAL} (the seam order the root's
     * discriminated connection body follows), the ranked inner statement anchors on the
     * parent-input VALUES table through the correlated chain's step-0 attach and appends the
     * gated joined-detail LEFT JOINs (proven 1:0..1 at build time, see
     * {@link DiscriminatedTableFragments#joinedStep}), and the count topology is the same chain
     * without them, because a key-preserving 1:0..1 LEFT JOIN cannot change the count. The
     * {@code condition} local already carries the discriminator {@code IN} restriction the
     * projection half ANDed in, so the page and the count agree on it by construction; a faceted
     * connection's facet base ANDs the same restriction, so its buckets count the same rows.
     */
    private static void discriminatedConnectionTail(CodeBlock.Builder body, LauncherCommand row,
            LaunchSource.DiscriminatedCorrelatedChain chain, PreludeBindings prelude,
            no.sikt.graphitron.command.ResultShape.Connection conn, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection built,
            no.sikt.graphitron.command.CarrierDsl carrierDsl) {
        pageRequestLocals(body, conn, prelude.terminalAlias(),
            CodeBlock.of("new $T<>($L)", ARRAY_LIST, DiscriminatedTableFragments.FIELDS_LOCAL));

        var step = CodeBlock.builder();
        step.add("$T step = dsl\n", ParameterizedTypeName.get(
            ClassName.get("org.jooq", "SelectJoinStep"), RECORD));
        step.indent();
        step.add(".select(selectFields)\n");
        fromBridgeAndParentJoin(step, chain.joinPath(), prelude.aliases(), prelude.firstAlias(),
            chain.correlation(), prelude.joinOnAlias(), prelude.joinOnCols(),
            prelude.joinOnParentCols(), prelude.keyRestriction());
        step.unindent();
        step.add(";\n");
        var stepDeclaration = CodeBlock.builder()
            .add(step.build())
            .add(DiscriminatedTableFragments.joinedDetailJoins(
                chain.discriminated(), prelude.terminalAlias()))
            .build();

        var countFrom = CodeBlock.builder();
        fromBridgeAndParentJoin(countFrom, chain.joinPath(), prelude.aliases(),
            prelude.firstAlias(), chain.correlation(), prelude.joinOnAlias(),
            prelude.joinOnCols(), prelude.joinOnParentCols(), prelude.keyRestriction());

        var facets = built.faceted()
            ? facetBindings(row, chain, prelude, conn,
                DiscriminatedTableFragments.restricts(chain.discriminated())
                    ? CodeBlock.of(DiscriminatedTableFragments.RESTRICTION_LOCAL) : null)
            : null;
        windowedPageTail(body, stepDeclaration, countFrom.build(), "condition", conn, built, carrierDsl, facets);
    }

    /**
     * The per-key element view of the batched payload, the {@code V} the entry point's
     * DataLoader resolves each key to: the scatter's marker-bearing {@code List<Object>}
     * element list under fanned tenancy, the connection class the row names for the connection
     * shape, {@code Record} for the single-per-key shape and
     * {@code List<Record>} otherwise. {@link #valueTypeOf} is exactly this view's {@code List}
     * lift and the entry-point emitter reads this method, so the launcher's batch container
     * and the loader's value type cannot disagree.
     */
    public static TypeName perKeyValueTypeOf(LauncherCommand row, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections) {
        if (row.tenancy() instanceof TenantStrategy.Fanned) {
            return ParameterizedTypeName.get(LIST_CN, ClassName.get(Object.class));
        }
        if (row.result() instanceof no.sikt.graphitron.command.ResultShape.Connection conn) {
            return ConnectionConstruction.classOf(className(conn.helper()), connections.at(row.coordinate().getTypeName(), row.coordinate().getFieldName()));
        }
        return row.result() instanceof no.sikt.graphitron.command.ResultShape.SingleRecord
            ? RECORD
            : ParameterizedTypeName.get(LIST_CN, RECORD);
    }

    /**
     * The rendered payload for a batched row, read by the launcher renderer: one
     * {@link #perKeyValueTypeOf} element per batch key.
     */
    static TypeName valueTypeOf(LauncherCommand row, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections) {
        return ParameterizedTypeName.get(LIST_CN, perKeyValueTypeOf(row, connections));
    }

    /**
     * The plain batched binder of {@link #windowedPageTail}: the page request observes the
     * projection unit's own selection, the ranked inner statement is the arm's
     * bridge-and-parent-join topology, and the count source repeats it. The WHERE is hoisted
     * into a local first so the page query and the count source share one glue evaluation.
     */
    private static void connectionTail(CodeBlock.Builder body, LauncherCommand row,
            LaunchSource.Correlated.Projected chain, PreludeBindings prelude,
            no.sikt.graphitron.command.ResultShape.Connection conn, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection built,
            no.sikt.graphitron.command.CarrierDsl carrierDsl) {
        pageRequestLocals(body, conn, prelude.terminalAlias(),
            ProjectionCall.fromLauncher(className(chain.projection()), prelude.terminalAlias(),
                no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE, row));

        body.addStatement("$T where = $L", ClassName.get("org.jooq", "Condition"),
            whereCondition(row, chain, prelude));

        var step = CodeBlock.builder();
        step.add("$T step = dsl\n", ParameterizedTypeName.get(
            ClassName.get("org.jooq", "SelectJoinStep"), RECORD));
        step.indent();
        step.add(".select(selectFields)\n");
        fromBridgeAndParentJoin(step, chain.joinPath(), prelude.aliases(), prelude.firstAlias(),
            chain.correlation(), prelude.joinOnAlias(), prelude.joinOnCols(), prelude.joinOnParentCols(), prelude.keyRestriction());
        step.unindent();
        step.add(";\n");

        var countFrom = CodeBlock.builder();
        fromBridgeAndParentJoin(countFrom, chain.joinPath(), prelude.aliases(), prelude.firstAlias(),
            chain.correlation(), prelude.joinOnAlias(), prelude.joinOnCols(), prelude.joinOnParentCols(), prelude.keyRestriction());

        var facets = built.faceted() ? facetBindings(row, chain, prelude, conn, null) : null;
        windowedPageTail(body, step.build(), countFrom.build(), "where", conn, built, carrierDsl, facets);
    }

    /**
     * The pagination locals every windowed binder opens with: the four argument reads, the two
     * ordering views from one {@link OrderingBlock} dispatch (the helper arm reading the row's
     * minted ref, so the call site and the emitted helper share one name derivation), the page
     * request over the binder's selection, and the {@code selectFields} list seeded from the
     * helper's merged selection. The binder's step declaration reads {@code selectFields};
     * {@link #windowedPageTail} appends the idx and rank terms to it.
     */
    private static void pageRequestLocals(CodeBlock.Builder body,
            no.sikt.graphitron.command.ResultShape.Connection conn, String orderingTableLocal,
            CodeBlock selectionExpression) {
        var helperClass = className(conn.helper());
        var pageRequestClass = helperClass.nestedClass("PageRequest");

        body.addStatement("$T first = env.getArgument($S)", Integer.class, "first");
        body.addStatement("$T last = env.getArgument($S)", Integer.class, "last");
        body.addStatement("$T after = env.getArgument($S)", String.class, "after");
        body.addStatement("$T before = env.getArgument($S)", String.class, "before");

        body.add(OrderingBlock.declareBothViews(conn.ordering(), orderingTableLocal));

        body.addStatement(
            "$T page = $T.pageRequest(first, last, after, before, $L, orderBy, extraFields, $L)",
            pageRequestClass, helperClass, conn.defaultPageSize(), selectionExpression);

        TypeName wildField = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        body.addStatement("$T<$T> selectFields = new $T<>(page.selectFields())",
            ARRAY_LIST, wildField, ARRAY_LIST);
    }

    /**
     * The windowed per-parent page protocol, five coupled facts in one home so the plain batched
     * binder and the discriminated one cannot drift: the ROW_NUMBER projection partitioned by
     * the idx scatter key over the page's effective ordering, the seek applied pre-rank on the
     * ranked inner table, the {@code asTable("ranked")} staging, the outer {@code __rn__ <=
     * limit} page filter, and the cursor-independent count source the batch's
     * {@code BatchCounts} groups by idx once for every parent's {@code totalCount}. A faceted
     * connection's {@code facets}, the binder's facet bindings, feed the batch's
     * {@code BatchFacets} likewise, grouped by idx beside each facet column once for every
     * parent's facets. {@code scatterConnectionByIdx} hands each parent's rows and index to the
     * connection class the row names, whose closures read that index's slots; their context rides
     * the run's carrier-routing fact.
     *
     * <p>Preconditions: {@link #pageRequestLocals} has run ({@code page} and {@code selectFields}
     * are in scope), the prelude's {@code parentInput} is in scope, and the caller has declared
     * the WHERE local named {@code whereLocal}. {@code stepDeclaration} declares a
     * {@code SelectJoinStep<Record> step} over {@code dsl.select(selectFields)} plus the binder's
     * FROM topology (follow-on statements reassigning {@code step} compose, which is how the
     * discriminated binder appends its gated detail joins). {@code countFromTopology} is the
     * binder's FROM chain alone, the relation whose rows the carrier counts.
     */
    private static void windowedPageTail(CodeBlock.Builder body, CodeBlock stepDeclaration,
            CodeBlock countFromTopology, String whereLocal,
            no.sikt.graphitron.command.ResultShape.Connection conn, no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection built,
            no.sikt.graphitron.command.CarrierDsl carrierDsl, CodeBlock facets) {
        body.addStatement("$T<Integer> idxField = parentInput.field(0, $T.class)",
            FIELD, Integer.class);
        body.addStatement("selectFields.add(idxField.as($S))", IDX_COLUMN);
        body.addStatement("selectFields.add($T.rowNumber().over($T.partitionBy(idxField).orderBy(page.effectiveOrderBy())).as($S))",
            DSL, DSL, RN_COLUMN);

        body.add(stepDeclaration);

        var inner = CodeBlock.builder();
        inner.add("$T<?> ranked = step\n", TABLE);
        inner.indent();
        inner.add(".where($L)\n", whereLocal);
        inner.add(".orderBy(page.effectiveOrderBy())\n");
        inner.add(".seek(page.seekFields())\n");
        inner.add(".asTable($S);\n", "ranked");
        inner.unindent();
        body.add(inner.build());

        var helper = className(conn.helper());
        var outer = CodeBlock.builder();
        outer.add("dsl\n");
        outer.add(".select()\n");
        outer.add(".from(ranked)\n");
        outer.add(".where(ranked.field($S, $T.class).le($T.val(page.limit())))\n",
            RN_COLUMN, Integer.class, DSL);
        outer.add(".fetch()");
        body.add(ConnectionConstruction.fetchPage(helper, built, ParameterizedTypeName.get(RESULT, RECORD),
            "flat", outer.build()));

        var count = CodeBlock.builder();
        count.add("$T<?> countSource = dsl\n", TABLE);
        count.indent();
        count.add(".select(idxField.as($S))\n", IDX_COLUMN);
        count.add(countFromTopology);
        count.add(".where($L)\n", whereLocal);
        count.add(".asTable($S);\n", "countSource");
        count.unindent();
        body.add(count.build());

        var batchCounts = helper.nestedClass(
            no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.BATCH_COUNTS_CLASS_NAME);
        body.addStatement("$T batchCounts = new $T(countSource, countSource.field($S, $T.class), keys.size())",
            batchCounts, batchCounts, IDX_COLUMN, Integer.class);
        boolean routed = carrierDsl == no.sikt.graphitron.command.CarrierDsl.ROUTED;
        CodeBlock facetsOf = null;
        if (facets != null) {
            var batchFacets = helper.nestedClass(
                no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.BATCH_FACETS_CLASS_NAME);
            body.add(facets);
            body.addStatement("$T batchFacets = new $T(facetBase, facetConditions, facetSpecs, idxField, keys.size())",
                batchFacets, batchFacets);
            facetsOf = ConnectionConstruction.batchFacetsOf(helper, built, routed, CodeBlock.of("slot"));
        }
        var countOf = ConnectionConstruction.countOf(CodeBlock.of("batchCounts.slot(slot).count($L)",
            ConnectionConstruction.closureDsl(helper, routed, ConnectionConstruction.COUNT_ENV)));
        body.addStatement("return scatterConnectionByIdx(flat, keys.size(), (pageRows, slot) -> $L)",
            ConnectionConstruction.build(helper, built, "pageRows", countOf, facetsOf));
    }

    /**
     * The keys parameter's type over the source key's element type: {@code Set<K>} for the
     * mapped loader container (the developer's {@code Set}-declared {@code @sources} param),
     * {@code List<K>} for the positional one, the same fact the entry point's loader dispatch
     * reads off the borrowed registration.
     */
    static TypeName keysType(no.sikt.graphitron.command.Invocation.Batched batched) {
        ClassName container = batched.loader().container()
                == no.sikt.graphitron.rewrite.model.LoaderRegistration.Container.MAPPED_SET
            ? ClassName.get("java.util", "Set")
            : LIST_CN;
        return ParameterizedTypeName.get(container, batched.sourceKey().keyElementType());
    }

    private record PreludeBindings(
        List<String> aliases,
        String terminalAlias,
        String firstAlias,
        String joinOnAlias,
        List<ColumnRef> joinOnCols,
        List<ColumnRef> joinOnParentCols,
        CodeBlock keyRestriction
    ) {}

    /**
     * The five-act prelude: typed {@code parentRows[]} VALUES with its scoped
     * {@code @SuppressWarnings} cast, the {@code parentInput} derived-table aliasing, the
     * FK-chain alias declarations, and the correlation arm's one-time resolution of the
     * parent-input JOIN's alias and column pairs. The empty-keys gate and {@code dsl}
     * declaration precede this in {@link #body}.
     */
    private static PreludeBindings prelude(CodeBlock.Builder body, String fieldName,
            SourceKey sourceKey, LaunchSource.Correlated chain, ArgPathHelperRegistry argHelpers) {
        List<JoinStep> joinPath = chain.joinPath();
        ParentCorrelation correlation = chain.correlation();

        // The command constructor's contract mirrors the classifier's: a correlated chain is
        // non-empty except under the pre-keyed lifted shape.
        if (joinPath.isEmpty() && !(correlation instanceof ParentCorrelation.OnLiftedSlots)) {
            throw new IllegalStateException(
                "a batched child row for field '" + fieldName + "' carries an empty join path"
                + " outside the pre-keyed lifted shape; standalone references render inline,"
                + " never as batched rows methods");
        }
        List<String> aliases = correlation instanceof ParentCorrelation.OnLiftedSlots lifted
            ? List.of(PathFragments.liftedAlias(lifted.targetTable()))
            : PathFragments.generateAliases(joinPath);
        String terminalAlias = aliases.get(aliases.size() - 1);
        String firstAlias = aliases.get(0);
        String joinOnAlias;
        List<ColumnRef> joinOnCols;
        List<ColumnRef> joinOnParentCols;
        switch (correlation) {
            case ParentCorrelation.OnFkSlots fk -> {
                var firstSlots = fk.slots();
                joinOnAlias = firstAlias;
                joinOnCols = firstSlots.targetSideColumns();
                joinOnParentCols = firstSlots.sourceSideColumns();
            }
            case ParentCorrelation.OnLiftedSlots lifted -> {
                joinOnAlias = firstAlias;
                joinOnCols = lifted.columns();
                joinOnParentCols = lifted.columns();
            }
            case ParentCorrelation.OnParentJoin pj -> {
                joinOnAlias = "parentAlias";
                joinOnCols = pj.parentKeyColumns();
                joinOnParentCols = pj.parentKeyColumns();
            }
            case ParentCorrelation.OnLateralArgs ignored -> {
                joinOnAlias = firstAlias;
                joinOnCols = List.of();
                joinOnParentCols = List.of();
            }
        }

        var restriction = chain.keyRestriction();
        declareParentInput(body, sourceKey, correlation.parentKeyOwnerTable(), restriction);

        // Hop aliases, one declaration per hop; the lifted shape has no hops and declares its
        // single synthesized target alias directly.
        if (correlation instanceof ParentCorrelation.OnLiftedSlots lifted) {
            TableRef liftedTarget = lifted.targetTable();
            body.addStatement("$T $L = $T.$L.as($S)",
                CatalogRefs.tableClass(liftedTarget), firstAlias,
                CatalogRefs.constantsClass(liftedTarget), liftedTarget.javaFieldName(),
                fieldName + "_" + firstAlias);
        }
        for (int i = 0; i < joinPath.size(); i++) {
            JoinStep.HasTargetTable step = (JoinStep.HasTargetTable) joinPath.get(i);
            ClassName jooqTableClass = CatalogRefs.tableClass(step.targetTable());
            PreviousNodeRef previousNode = i > 0
                ? new PreviousNodeRef.TypedAlias(aliases.get(i - 1))
                : correlation instanceof ParentCorrelation.OnLateralArgs
                    ? new PreviousNodeRef.ParentInputField("parentInput", correlation.parentKeyOwnerTable())
                    : new PreviousNodeRef.TypedAlias("parentAlias");
            body.addStatement("$T $L = $L.as($S)",
                jooqTableClass, aliases.get(i),
                PathFragments.emitTableExpression(joinPath.get(i), previousNode,
                    new ArgumentValueSource.Env(), argHelpers),
                fieldName + "_" + aliases.get(i));
        }

        if (correlation instanceof ParentCorrelation.OnParentJoin pj) {
            TableRef parentTable = pj.parentTable();
            body.addStatement("$T parentAlias = $T.$L.as($S)",
                CatalogRefs.tableClass(parentTable), CatalogRefs.constantsClass(parentTable), parentTable.javaFieldName(),
                fieldName + "_parent");
        }

        return new PreludeBindings(aliases, terminalAlias, firstAlias, joinOnAlias, joinOnCols, joinOnParentCols,
            restriction.map(r -> keyRestrictionCondition(firstAlias, r, sourceKey)).orElse(null));
    }

    /**
     * The parent-input VALUES derived table's declarations: typed {@code parentRows[]} with
     * its scoped {@code @SuppressWarnings} cast (Java forbids generic array creation), one
     * row per batch key through {@link #parentKeyValue}, the {@link KeyRestriction}'s
     * per-column arrays of the same values when there is one, and the {@code parentInput}
     * derived-table aliasing ({@code "parentInput", "idx", <key sqlNames...>}). Shared by the
     * correlated prelude and the pivot arm, which anchor the same batch shape before diverging
     * on topology.
     */
    private static void declareParentInput(CodeBlock.Builder body, SourceKey sourceKey,
            TableRef ownerTable, java.util.Optional<KeyRestriction> restriction) {
        List<ColumnRef> pkCols = sourceKey.columns();
        TypeName keyElement = sourceKey.keyElementType();

        int parentRowArity = pkCols.size() + 1;
        if (parentRowArity > 22) {
            throw new IllegalStateException(
                "Parent PK arity " + pkCols.size() + " + idx exceeds jOOQ's typed Row/Record arity limit (22)");
        }
        TypeName[] parentRowTypeArgs = new TypeName[parentRowArity];
        parentRowTypeArgs[0] = ClassName.get(Integer.class);
        for (int i = 0; i < pkCols.size(); i++) {
            parentRowTypeArgs[i + 1] = CatalogRefs.columnType(pkCols.get(i));
        }
        // ValuesJoinRowBuilder's schemes take the slot count and add the idx cell themselves.
        TypeName parentRowType = ParameterizedTypeName.get(ValuesJoinRowBuilder.rowClass(pkCols.size()), parentRowTypeArgs);
        TypeName parentRecordType = ParameterizedTypeName.get(ValuesJoinRowBuilder.recordClass(pkCols.size()), parentRowTypeArgs);
        TypeName parentInputTableType = ParameterizedTypeName.get(TABLE, parentRecordType);

        // Parent-input VALUES rows, fully typed: one Row<N+1><Integer, pkType1, ...> per key[i].
        // Generic array creation is an unavoidable unchecked cast, scoped to this line.
        body.add("@$T({$S, $S})\n", ClassName.get("java.lang", "SuppressWarnings"), "unchecked", "rawtypes");
        body.addStatement("$T[] parentRows = ($T[]) new $T[keys.size()]",
            parentRowType, parentRowType, ValuesJoinRowBuilder.rowClass(pkCols.size()));
        // The key restriction's arrays, one per key column, filled in the same loop through the
        // same extraction as the VALUES cells. Each is created from the owner column's own Java
        // class, so its element type is the column's user type, converter or not: a converter's
        // user type may be generic, which a typed array creation cannot spell, and a Row key's
        // extraction is untyped, so its value is cast through the same class.
        CodeBlock ownerExpr = CodeBlock.of("$T.$L", CatalogRefs.constantsClass(ownerTable), ownerTable.javaFieldName());
        var valueExpr = parentKeyValue(sourceKey);
        if (restriction.isPresent()) {
            for (int c = 0; c < pkCols.size(); c++) {
                TypeName elementType = CatalogRefs.columnType(pkCols.get(c));
                body.add("@$T($S)\n", ClassName.get("java.lang", "SuppressWarnings"), "unchecked");
                body.addStatement("$T $L = ($T) $T.newInstance($L.$L.getType(), keys.size())",
                    com.palantir.javapoet.ArrayTypeName.of(elementType), parentKeysLocal(c),
                    com.palantir.javapoet.ArrayTypeName.of(elementType),
                    ClassName.get("java.lang.reflect", "Array"), ownerExpr, pkCols.get(c).javaName());
            }
        }
        body.beginControlFlow("for (int i = 0; i < keys.size(); i++)");
        body.addStatement("$T k = keys.get(i)", keyElement);
        body.addStatement("parentRows[i] = $T.row($L)", DSL,
            ValuesJoinRowBuilder.cellsCode(pkCols, java.util.function.Function.identity(),
                CodeBlock.of("$T.inline(i)", DSL), ownerExpr, valueExpr));
        if (restriction.isPresent()) {
            for (int c = 0; c < pkCols.size(); c++) {
                body.addStatement("$L[i] = $L.$L.getType().cast($L)", parentKeysLocal(c),
                    ownerExpr, pkCols.get(c).javaName(), valueExpr.apply(pkCols.get(c), c));
            }
        }
        body.endControlFlow();

        var parentInputAlias = CodeBlock.builder();
        parentInputAlias.add("$S, $S", "parentInput", "idx");
        for (var col : pkCols) {
            parentInputAlias.add(", $S", col.sqlName());
        }
        body.addStatement("$T parentInput = $T.values(parentRows).as($L)",
            parentInputTableType, DSL, parentInputAlias.build());
    }

    /**
     * The extraction of one key column's scalar out of the batch key {@code k}, read by the
     * parent-input VALUES cells and the key restriction's arrays alike, so the two cannot read
     * different values. It forks on {@link SourceKey.Wrap}: {@code Record} keys read
     * {@code k.valueN()}; {@code Row} keys recover the value from the bind {@code Param} via the
     * per-class {@code parentKeyCellValue} helper; {@code TableRecord} keys never reach the
     * parent-input seam. The VALUES cells bind each value at the column's registered
     * {@code DataType} through {@link ValuesJoinRowBuilder#cellsCode}, the single VALUES-cell
     * authority.
     */
    private static java.util.function.BiFunction<ColumnRef, Integer, CodeBlock> parentKeyValue(SourceKey sourceKey) {
        return switch (sourceKey.wrap()) {
            case SourceKey.Wrap.Record ignored -> (col, i) -> CodeBlock.of("k.value$L()", i + 1);
            case SourceKey.Wrap.Row ignored -> (col, i) -> CodeBlock.of("parentKeyCellValue(k.field$L())", i + 1);
            case SourceKey.Wrap.TableRecord tr -> throw new IllegalStateException(
                "SourceKey.Wrap.TableRecord (" + tr.className() + ") cannot reach the parent-input "
                + "VALUES seam; TableRecord-keyed variants do not emit a parent-input rows method.");
        };
    }

    /** The local holding the batch's values of key column {@code index}, for the key restriction. */
    private static String parentKeysLocal(int index) {
        return "parentKeys" + index;
    }

    /**
     * The key restriction's condition over {@code targetAlias}: one membership qualifier per
     * restricted column, each against the array of the batch's values of its key column, ANDed.
     * The arrays are indexed by the key column's position in the source key, which is the order
     * the parent-input VALUES table carries them in.
     */
    private static CodeBlock keyRestrictionCondition(String targetAlias, KeyRestriction restriction,
            SourceKey sourceKey) {
        List<ColumnRef> keyCols = sourceKey.columns();
        var cond = CodeBlock.builder();
        for (int i = 0; i < restriction.columns().size(); i++) {
            var column = restriction.columns().get(i);
            int keyIndex = -1;
            for (int k = 0; k < keyCols.size(); k++) {
                if (keyCols.get(k).sqlName().equals(column.key().sqlName())) {
                    keyIndex = k;
                    break;
                }
            }
            if (keyIndex < 0) {
                throw new IllegalStateException("key restriction column " + column.key().sqlName()
                    + " is not a column of the batch key " + keyCols.stream().map(ColumnRef::sqlName).toList());
            }
            var term = ColumnComparison.membershipAgainstValues(targetAlias, column.target(),
                column.key(), restriction.keyOwner(), CodeBlock.of("$L", parentKeysLocal(keyIndex)));
            if (i == 0) {
                cond.add("$L", term);
            } else {
                cond.add(".and($L)", term);
            }
        }
        return cond.build();
    }

    /**
     * The flat join topology: {@code .from(parentInput)}, the step-0 attach per correlation
     * arm (including the optional parent JOIN), then the forward bridging hops out to the
     * terminal. Stops before WHERE. The parent-input field is resolved by sqlName plus the
     * owner column's {@code DataType}, never positionally, keeping converter-backed columns'
     * type metadata faithful.
     */
    private static void fromBridgeAndParentJoin(
            CodeBlock.Builder sel,
            List<JoinStep> path,
            List<String> aliases,
            String firstAlias,
            ParentCorrelation correlation,
            String joinOnAlias,
            List<ColumnRef> joinOnCols,
            List<ColumnRef> joinOnParentCols,
            CodeBlock keyRestriction) {
        TableRef ownerTable = correlation.parentKeyOwnerTable();
        var onCond = CodeBlock.builder();
        for (int i = 0; i < joinOnCols.size(); i++) {
            if (i > 0) onCond.add(".and(");
            onCond.add("$L", ColumnComparison.equalityAgainstField(
                joinOnAlias, joinOnCols.get(i), joinOnParentCols.get(i),
                parentInputFieldLookup(joinOnParentCols.get(i), ownerTable)));
            if (i > 0) onCond.add(")");
        }
        if (keyRestriction != null) {
            onCond.add(".and($L)", keyRestriction);
        }
        sel.add(".from(parentInput)\n");
        parentJoins(sel, path, aliases, firstAlias, correlation, onCond.build());
    }

    /**
     * The joins of {@link #fromBridgeAndParentJoin} after its {@code parentInput} anchor: the
     * step-0 attach on {@code onCond}, then the forward bridging hops. They chain on a select's
     * FROM and on the {@code parentInput} table alike, which is how {@link #facetBindings} reads
     * the same topology as a table expression.
     */
    private static void parentJoins(CodeBlock.Builder sel, List<JoinStep> path, List<String> aliases,
            String firstAlias, ParentCorrelation correlation, CodeBlock onCond) {
        switch (correlation) {
            case ParentCorrelation.OnFkSlots ignored ->
                sel.add(".join($L).on($L)\n", firstAlias, onCond);
            case ParentCorrelation.OnLiftedSlots ignored ->
                sel.add(".join($L).on($L)\n", firstAlias, onCond);
            case ParentCorrelation.OnParentJoin pj -> {
                sel.add(".join(parentAlias).on($L)\n", onCond);
                switch (pj.firstHop().on()) {
                    case On.ColumnPairs cp -> sel.add("$L\n",
                        JoinFragments.emitForwardJoin(cp, "parentAlias", firstAlias));
                    case On.Predicate pred -> sel.add(".join($L).on($L)\n", firstAlias,
                        PathFragments.emitTwoArgMethodCall(pred.condition(), "parentAlias", firstAlias));
                    case On.Lateral ignored -> throw new IllegalStateException(
                        "ParentCorrelation.OnParentJoin cannot wrap a lateral hop; its compact "
                        + "constructor rejects On.Lateral (a routine node is OnLateralArgs)");
                }
            }
            case ParentCorrelation.OnLateralArgs ignored ->
                sel.add(".crossJoin($T.lateral($L))\n", DSL, firstAlias);
        }
        for (int i = 1; i < path.size(); i++) {
            JoinStep bridging = path.get(i);
            String prevAlias = aliases.get(i - 1);
            switch (bridging) {
                case JoinStep.Hop hop -> sel.add("$L\n",
                    PathFragments.emitForwardBridging(hop, prevAlias, aliases.get(i)));
            }
        }
    }

    private static CodeBlock parentInputFieldLookup(ColumnRef parentCol, TableRef ownerTable) {
        return CodeBlock.of("parentInput.field($S, $T.$L.$L.getDataType())",
            parentCol.sqlName(),
            CatalogRefs.constantsClass(ownerTable), ownerTable.javaFieldName(), parentCol.javaName());
    }

    /**
     * The WHERE fold: {@code DSL.noCondition()} AND-ed with each hop's filter (source alias
     * per the retired emitter's rule: the previous hop for hops 1..n, the correlation's parent
     * alias for hop 0, other arms classifier-unreachable and guarded) AND the coordinate's
     * condition glue off the terminal alias with the rows method's own {@code env.getArguments()}.
     * Hop filters stay this host's: join-path content, not condition content.
     */
    private static CodeBlock whereCondition(LauncherCommand row, LaunchSource.Correlated chain,
            PreludeBindings prelude) {
        return andGlue(hopFilters(chain, prelude), row.where(), prelude);
    }

    /** {@code filters} with {@code glue} off the terminal alias ANDed on, {@code filters} where there is none. */
    private static CodeBlock andGlue(CodeBlock filters, no.sikt.graphitron.command.GlueCall glue,
            PreludeBindings prelude) {
        if (glue == null) {
            return filters;
        }
        return CodeBlock.builder().add(filters).add("\n        .and($L)",
            RootLauncherRenderer.glueExpression(glue, prelude.terminalAlias())).build();
    }

    /**
     * The hop half of {@link #whereCondition}: {@code DSL.noCondition()} AND-ed with each hop's
     * filter, which a faceted connection's facet base carries too, since its buckets count the rows
     * the page reads without the page's own filter arguments.
     */
    private static CodeBlock hopFilters(LaunchSource.Correlated chain, PreludeBindings prelude) {
        var where = CodeBlock.builder();
        where.add("$T.noCondition()", DSL);
        List<JoinStep> path = chain.joinPath();
        for (int i = 0; i < path.size(); i++) {
            if (!(path.get(i) instanceof JoinStep.Hop hop)) continue;
            if (hop.filter() != null) {
                String srcAlias;
                if (i == 0) {
                    if (!(chain.correlation() instanceof ParentCorrelation.OnParentJoin)) {
                        throw new IllegalStateException(
                            "hop-0 filter reached the batched WHERE fold under "
                            + chain.correlation().getClass().getSimpleName() + "; the classifier lands "
                            + "any hop-0 filter on ParentCorrelation.OnParentJoin so a parent alias "
                            + "is in scope to bind the filter's source parameter");
                    }
                    srcAlias = "parentAlias";
                } else {
                    srcAlias = prelude.aliases().get(i - 1);
                }
                String tgtAlias = prelude.aliases().get(i);
                where.add("\n        .and($L)",
                    PathFragments.emitTwoArgMethodCall(hop.filter(), srcAlias, tgtAlias));
            }
        }
        return where.build();
    }

    /**
     * A faceted batched connection's facet bindings, the root's ({@link RootLauncherRenderer}) over
     * the batch: {@code facetJoin}, the page's topology as a table expression, so every facet arm
     * projects the parent's batch index; {@code facetBase}, the hop filters and the base fragment off
     * the terminal alias, with {@code baseRestriction} ANDed on where not {@code null}; then the
     * per-facet map and specs, a carrier-column facet reading {@code facetJoin} and a reached one
     * joining its hops onto it.
     */
    private static CodeBlock facetBindings(LauncherCommand row, LaunchSource.Correlated chain,
            PreludeBindings prelude, no.sikt.graphitron.command.ResultShape.Connection conn,
            CodeBlock baseRestriction) {
        var plan = conn.facets();
        if (plan == null) {
            throw new IllegalStateException("Graphitron generator bug (batched facets): connection field '"
                + row.coordinate() + "' fills facets and its row carries no facet plan");
        }
        var code = CodeBlock.builder();
        var join = CodeBlock.builder();
        join.add("$T<?> facetJoin = parentInput\n", TABLE);
        join.indent();
        var onCond = CodeBlock.builder();
        TableRef ownerTable = chain.correlation().parentKeyOwnerTable();
        for (int i = 0; i < prelude.joinOnCols().size(); i++) {
            if (i > 0) onCond.add(".and(");
            onCond.add("$L", ColumnComparison.equalityAgainstField(
                prelude.joinOnAlias(), prelude.joinOnCols().get(i), prelude.joinOnParentCols().get(i),
                parentInputFieldLookup(prelude.joinOnParentCols().get(i), ownerTable)));
            if (i > 0) onCond.add(")");
        }
        if (prelude.keyRestriction() != null) {
            onCond.add(".and($L)", prelude.keyRestriction());
        }
        parentJoins(join, chain.joinPath(), prelude.aliases(), prelude.firstAlias(), chain.correlation(),
            onCond.build());
        join.unindent();
        code.add(join.build());
        code.add(";\n");
        var base = andGlue(hopFilters(chain, prelude), plan.base(), prelude);
        code.addStatement("$T facetBase = $L", ClassName.get("org.jooq", "Condition"),
            baseRestriction == null ? base : CodeBlock.of("$L\n        .and($L)", base, baseRestriction));
        code.add(RootLauncherRenderer.facetMapAndSpecs(conn, "facetJoin", prelude.terminalAlias(),
            CodeBlock.of("facetJoin")));
        return code.build();
    }

    private static ClassName className(no.sikt.graphitron.command.UnitRef ref) {
        return ClassName.get(ref.packageName(), ref.simpleName());
    }
}
