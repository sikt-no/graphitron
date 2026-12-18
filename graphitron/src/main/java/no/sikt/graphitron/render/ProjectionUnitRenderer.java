package no.sikt.graphitron.render;


import no.sikt.graphitron.command.Arity;
import no.sikt.graphitron.command.CallWrap;
import no.sikt.graphitron.command.Contribution;
import no.sikt.graphitron.command.GlueCall;
import no.sikt.graphitron.command.ProjectionCommand;
import no.sikt.graphitron.command.ReservedAliases;
import no.sikt.graphitron.command.SelectTerm;
import no.sikt.graphitron.command.TermAlias;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.model.jooq.TableRef;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Renders one projection unit per {@link ProjectionCommand} row: a class carrying the unit's
 * {@code $project} method (grouped selection in, SELECT list out) plus any per-field
 * VALUES-rows helpers its lookup contributions declare. Total over the command's sealed arm
 * sets with no default arm, so a new contribution kind, wrap or term fails compilation here
 * until it has an emission.
 *
 * <p>The emitted method walks the result-key-grouped selection with a {@code for}/{@code switch}
 * over field names — arms per field, iteration per result-key bucket — accumulating into a
 * {@code LinkedHashSet} that dedupes by jOOQ {@code Field} identity while preserving insertion
 * order (two arms adding the same raw {@code table.X} collapse to one term; aliased
 * {@code .as(...)} emissions never collide because each call mints a fresh {@code Field}).
 * Nesting is a cross-unit call ({@link CallWrap.Splice}), not recursion into the same body, so
 * the loop locals are always {@code entry}/{@code sf} — the depth-suffix shadowing dodge retired
 * with the inlining.
 */
public final class ProjectionUnitRenderer {

    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final CodeBlock NO_ROW_GATE = no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE;
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName ARRAY_LIST = ClassName.get(ArrayList.class);
    private static final ClassName LINKED_HASH_SET = ClassName.get(LinkedHashSet.class);
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName SELECTED_FIELD = ClassName.get("graphql.schema", "SelectedField");
    private static final String ROW_PRESENT_SENTINEL = "__row_present__";

    private ProjectionUnitRenderer() {}

    public static List<TypeSpec> render(List<ProjectionCommand> rows, String outputPackage) {
        return rows.stream().map(row -> renderUnit(row, outputPackage)).toList();
    }

    private static TypeSpec renderUnit(ProjectionCommand row, String outputPackage) {
        var builder = TypeSpec.classBuilder(row.unit().simpleName())
            .addModifiers(Modifier.PUBLIC);
        // One nested-argument descent registry per projection unit: a routine hop inside this
        // unit's subselects reads its dot-path bindings through a helper on this class.
        ArgPathHelperRegistry.collectInto(builder, argHelpers -> {
            switch (row) {
                case ProjectionCommand.AnchorUnit a -> builder.addMethod(
                    buildTableContextMethod(argHelpers, a.table(), a.contributions(), a.typeName(), a.takesDsl(), outputPackage));
                case ProjectionCommand.NestedUnit n -> builder.addMethod(
                    buildTableContextMethod(argHelpers, n.table(), n.contributions(), null, n.takesDsl(), outputPackage));
                case ProjectionCommand.PivotUnit p -> builder.addMethod(buildPivotMethod(p, argHelpers, outputPackage));
            }
        });
        // Per-field VALUES-rows helpers for this unit's own lookup contributions; the switch arm
        // calls the helper unqualified, so it lives on the same class ("helper locality").
        for (var contribution : row.contributions()) {
            if (contribution instanceof Contribution.Call call
                    && call.wrap() instanceof CallWrap.LookupMultiset lm) {
                builder.addMethod(LookupRows.buildInputRowsMethod(lm.mapping(),
                    lm.inputRowsHelper().methodName(), CatalogRefs.tableClass(lm.terminalTable()),
                    LookupRows.ArgSource.SELECTED_FIELD,
                    row.unit().simpleName() + "." + contribution.field(),
                    outputPackage));
            }
        }
        // The emitted method behind each path: sort key of an inline child list's order; the
        // subselect's .orderBy(...) calls it unqualified, so it lives here too.
        var sortKeyMethods = new java.util.HashSet<String>();
        for (var contribution : row.contributions()) {
            if (contribution instanceof Contribution.Call call
                    && call.wrap() instanceof CallWrap.Multiset m) {
                for (var sortKey : m.sortKeyMethods()) {
                    if (sortKeyMethods.add(sortKey.method().methodName())) {
                        builder.addMethod(SortKeyFragments.method(sortKey.method().methodName(),
                            (OrderBySpec.SortKey.Path) sortKey.entry().key(), outputPackage));
                    }
                }
            }
        }
        return builder.build();
    }

    // ------------------------------------------------------------------------------------------
    // The table-context $project method (anchor and nested units)
    // ------------------------------------------------------------------------------------------

    /**
     * The anchor and nested units' {@code $project} method. A nested unit writes into its
     * anchor's row, so it takes one more parameter, {@link #RK_PATH}: the result keys from the
     * row's owner down to this nesting occurrence, each followed by the path delimiter, which its
     * {@link no.sikt.graphitron.rewrite.model.AliasScope.Spliced} terms put between the prefix and
     * their own key so every selection set spliced into one row gets its own alias space.
     *
     * <p>An anchor unit, the unit of the table-bound type {@code anchorType}, takes
     * {@link #ROW_GATE} in that place instead: a condition on the row {@code table} names, ANDed
     * into each correlated read whose alias the type owns ({@link
     * no.sikt.graphitron.rewrite.model.AliasOwner#ownedBy}). A discriminated fold hands a
     * participant its discriminator equality, so the participant's own subqueries run for its rows
     * alone; a read under an alias several participants write is one term serving every row, and
     * stays ungated. {@code anchorType} is null for a nested unit.
     */
    private static MethodSpec buildTableContextMethod(ArgPathHelperRegistry argHelpers, TableRef tableRef,
            List<Contribution> contributions, String anchorType, boolean takesDsl,
            String outputPackage) {
        boolean nestedUnit = anchorType == null;
        var fieldWildcard = fieldWildcard();
        var builder = MethodSpec.methodBuilder(ProjectionCall.METHOD_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(listOfFieldWildcard())
            .addParameter(groupedType(), "grouped")
            .addParameter(CatalogRefs.tableClass(tableRef), "table")
            .addParameter(ENV, "env");
        if (nestedUnit) {
            builder.addParameter(String.class, RK_PATH);
        } else {
            builder.addParameter(CONDITION, ROW_GATE);
        }
        if (takesDsl) {
            builder.addParameter(DSL_CONTEXT, "dsl");
        }
        builder.addStatement("$T<$T> fields = new $T<>()", LINKED_HASH_SET, fieldWildcard, LINKED_HASH_SET);

        var selectionOccurrences = ProjectionCall.selectionOccurrencesClass(outputPackage);
        builder.addCode("for ($T $L : grouped.entrySet()) {\n", entryType(), "entry");
        builder.addCode("    $T sf = $T.canonical(entry.getKey(), entry.getValue());\n",
            SELECTED_FIELD, selectionOccurrences);
        builder.addCode("    switch (sf.getName()) {\n");
        for (var contribution : contributions) {
            var rowGate = !nestedUnit && contribution.aliasOwner().ownedBy(anchorType)
                ? CodeBlock.of("$L", ROW_GATE) : null;
            emitArm(argHelpers, builder, contribution, nestedUnit, rowGate, outputPackage);
        }
        builder.addCode("        default -> { } // unhandled fields\n");
        builder.addCode("    }\n");
        builder.addCode("}\n");

        // Every contribution is selection-gated, so a selection projecting nothing (only
        // __typename, or only fields with no arm) yields an empty set; an empty select list
        // would have jOOQ project every known column, silently reinstating over-projection.
        // Answer it the way the pivot body answers a slot-less selection: one inline sentinel,
        // so the statement stays deterministic and one-column.
        builder.addCode("if (fields.isEmpty()) {\n");
        builder.addCode("    fields.add($T.inline(1).as($S));\n", DSL, ROW_PRESENT_SENTINEL);
        builder.addCode("}\n");
        builder.addStatement("return new $T<>(fields)", ARRAY_LIST);
        return builder.build();
    }

    /**
     * The emitted alias expression for one contribution's result-key-aliased terms: the reserved
     * prefix composed with the contribution's stamped
     * {@link no.sikt.graphitron.rewrite.model.AliasOwner}, then, for a
     * {@link no.sikt.graphitron.rewrite.model.AliasScope.Spliced} contribution, the nested unit's
     * {@link #RK_PATH}, then the runtime result key. Every arm below reads it here rather than
     * spelling the alias, so the write and its fetcher's read cannot disagree.
     */
    private static CodeBlock rkAlias(Contribution contribution) {
        String prefix = ReservedAliases.resultKeyPrefix(contribution.aliasOwner());
        return switch (contribution.aliasScope()) {
            case no.sikt.graphitron.rewrite.model.AliasScope.RowOwner ignored ->
                CodeBlock.of("$S + entry.getKey()", prefix);
            case no.sikt.graphitron.rewrite.model.AliasScope.Spliced ignored ->
                CodeBlock.of("$S + $L + entry.getKey()", prefix, RK_PATH);
        };
    }

    /**
     * The nested unit's path parameter name; distinct from every local the arms bind
     * ({@code entry}, {@code sf}, {@code fields}, the hop aliases' letter-and-index run).
     */
    private static final String RK_PATH = "rkPath";

    /** The anchor unit's row-gate parameter name; distinct from every local the arms bind. */
    private static final String ROW_GATE = "rowGate";

    /**
     * One switch arm per contribution, total over the {@link Contribution} and wrap/term arms.
     * {@code rowGate} is the condition the arm's correlated reads AND into their WHERE, null where
     * the contribution's alias is not the unit's own type's; plain columns read no other row and
     * take none, and a splice writes leaves no participant owns.
     */
    private static void emitArm(ArgPathHelperRegistry argHelpers, MethodSpec.Builder builder,
            Contribution contribution, boolean nestedUnit, CodeBlock rowGate, String outputPackage) {
        switch (contribution) {
            case Contribution.Project p -> emitProjectArm(argHelpers, builder, p, rowGate, outputPackage);
            case Contribution.Call c -> {
                switch (c.wrap()) {
                    // A spliced nesting unit's terms are declared on the nested type, which owns
                    // its own namespace verdict; nothing here is aliased, so no prefix applies.
                    // The callee writes into this unit's row, so it takes the path from the row's
                    // owner down to this nesting occurrence: this unit's own path (empty for an
                    // anchor) plus this occurrence's result key.
                    // The calling field's own demand lands first under base names, the identity
                    // the callee's column leaves project under, so a column both select lands once.
                    case CallWrap.Splice s -> {
                        var path = nestedUnit
                            ? CodeBlock.of("$L + entry.getKey() + $S", RK_PATH, ReservedAliases.RESULT_KEY_PATH_DELIMITER)
                            : CodeBlock.of("entry.getKey() + $S", ReservedAliases.RESULT_KEY_PATH_DELIMITER);
                        var callee = ProjectionCall.spliced(c.callee(),
                            CodeBlock.of("entry.getValue()"), CodeBlock.of("table"), path, outputPackage,
                            c.calleeTakesDsl());
                        if (s.callerDemand().isEmpty() && s.probe().isEmpty()) {
                            builder.addCode("        case $S -> fields.addAll($L);\n", c.field(), callee);
                        } else {
                            builder.addCode("        case $S -> {\n", c.field());
                            for (var column : s.callerDemand()) {
                                builder.addCode("            fields.add(table.$L);\n", column.javaName());
                            }
                            if (s.probe().isPresent()) {
                                var probeCode = CodeBlock.builder();
                                var probe = PresenceProbeFragments.declare(probeCode, s.probe().get(), "table", "            ",
                                    TableAliasFragments.tableAliasesClass(outputPackage));
                                builder.addCode("$L", probeCode.build());
                                builder.addCode("            fields.add($L);\n", probe);
                            }
                            builder.addCode("            fields.addAll($L);\n", callee);
                            builder.addCode("        }\n");
                        }
                    }
                    case CallWrap.Multiset m -> {
                        builder.addCode("        case $S -> {\n", c.field());
                        builder.addCode("$L", multisetArmBody(argHelpers, c, m, rowGate, outputPackage));
                        builder.addCode("        }\n");
                    }
                    case CallWrap.LookupMultiset lm -> {
                        builder.addCode("        case $S -> {\n", c.field());
                        builder.addCode("$L", lookupMultisetArmBody(argHelpers, c, lm, rowGate, outputPackage));
                        builder.addCode("        }\n");
                    }
                    case CallWrap.PivotMultiset pm -> {
                        builder.addCode("        case $S -> {\n", c.field());
                        builder.addCode("$L", pivotMultisetArmBody(c, pm, rowGate, outputPackage));
                        builder.addCode("        }\n");
                    }
                }
            }
        }
    }

    private static void emitProjectArm(ArgPathHelperRegistry argHelpers, MethodSpec.Builder builder, Contribution.Project p,
            CodeBlock rowGate, String outputPackage) {
        if (p.terms().size() == 1) {
            var pre = CodeBlock.builder();
            var expr = termExpression(argHelpers, p.terms().get(0), pre, rkAlias(p), rowGate, outputPackage);
            var preamble = pre.build();
            if (preamble.isEmpty()) {
                builder.addCode("        case $S -> fields.add($L);\n", p.field(), expr);
            } else {
                // A subselect term declares its hop aliases first, so the arm needs a block.
                builder.addCode("        case $S -> {\n", p.field());
                builder.addCode("$L", preamble);
                builder.addCode("            fields.add($L);\n", expr);
                builder.addCode("        }\n");
            }
            return;
        }
        // Multi-term arms today are exactly the composite column carriers; a braced block with
        // one add per term keeps the emitted shape legible for any future mixed-term arm too.
        builder.addCode("        case $S -> {\n", p.field());
        for (var term : p.terms()) {
            var pre = CodeBlock.builder();
            var expr = termExpression(argHelpers, term, pre, rkAlias(p), rowGate, outputPackage);
            builder.addCode("$L", pre.build());
            builder.addCode("            fields.add($L);\n", expr);
        }
        builder.addCode("        }\n");
    }

    /**
     * The term's projected-field expression. {@code preamble} receives any statements the
     * expression needs in scope first (a subselect's hop-alias declarations); {@code rkAlias} is
     * the contribution's composed result-key alias expression ({@link #rkAlias}), which the
     * result-key-aliased arms alias their term by; {@code rowGate}, where not null, is ANDed into a
     * scalar subselect's WHERE. A helper call owns its expression and takes no gate.
     */
    private static CodeBlock termExpression(ArgPathHelperRegistry argHelpers, SelectTerm term,
            CodeBlock.Builder preamble, CodeBlock rkAlias, CodeBlock rowGate, String outputPackage) {
        return switch (term) {
            case SelectTerm.Column c -> switch (c.alias()) {
                case BY_COLUMN_IDENTITY -> CodeBlock.of("table.$L", c.column().javaName());
                case BY_RESULT_KEY -> CodeBlock.of("table.$L.as($L)",
                    c.column().javaName(), rkAlias);
            };
            case SelectTerm.HelperCall h ->
                // Alias by the runtime result key so aliased duplicate selections stay distinct.
                CodeBlock.of("$L.as($L)", ExternalFieldCall.of(h.method(), "table"), rkAlias);
            case SelectTerm.ScalarSubselect s -> {
                var aliases = PathFragments.generateAliases(s.path());
                declareHopAliases(argHelpers, preamble, s.path(), aliases, "            ", outputPackage);
                var inner = PathFragments.scalarInnerSelect(s, aliases, "table", rowGate);
                yield s.asName() == null
                    ? CodeBlock.of("$T.field($L).as($L)", DSL, inner, rkAlias)
                    : CodeBlock.of("$T.field($L).as($S)", DSL, inner, s.asName());
            }
            case SelectTerm.Aggregate a ->
                CodeBlock.of("$T.max(table.$L).filterWhere(table.$L.eq($T.inline($S))).as($S)",
                    DSL, a.value().javaName(), a.discriminator().javaName(), DSL, a.token(), a.asName());
        };
    }

    // ------------------------------------------------------------------------------------------
    // Multiset arms
    // ------------------------------------------------------------------------------------------

    private static CodeBlock multisetArmBody(ArgPathHelperRegistry argHelpers, Contribution.Call c, CallWrap.Multiset m,
            CodeBlock rowGate, String outputPackage) {
        var code = CodeBlock.builder();
        // Occurrence argument guard: the arm reads runtime state off the canonical
        // SelectedField, so all occurrences in the result-key bucket must agree on
        // getArguments(); serving the canonical occurrence's arguments otherwise is silent
        // wrong data. Gated on the producer's fact so a carrying-but-not-consuming arm cannot
        // false-positive.
        if (m.guardArguments()) {
            code.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())",
                ProjectionCall.selectionOccurrencesClass(outputPackage));
        }

        var pathAliases = PathFragments.generateAliases(m.path());
        String terminalAlias = pathAliases.get(pathAliases.size() - 1);
        declareHopAliases(argHelpers, code, m.path(), pathAliases, "", outputPackage);

        // The subquery's own WHERE confines the callee's rows, so it is handed no gate of its own.
        var callee = ProjectionCall.fromOccurrences(c.callee(), CodeBlock.of("entry.getValue()"),
            CodeBlock.of("$L", terminalAlias), NO_ROW_GATE, outputPackage, c.calleeTakesDsl());
        CodeBlock selectList = callee;
        if (!m.presence().isEmpty() || m.probe().isPresent()) {
            // A single child's null contract reads its presence columns and probe off the child's
            // own row, so both land inside the multiset beside the callee's fields; one set, so a
            // column both project lands once.
            code.addStatement("$T<$T> single = new $T<>()", SET, fieldWildcard(), LINKED_HASH_SET);
            for (var column : m.presence()) {
                code.addStatement("single.add($L.$L)", terminalAlias, column.javaName());
            }
            if (m.probe().isPresent()) {
                code.addStatement("single.add($L)",
                    PresenceProbeFragments.declare(code, m.probe().get(), terminalAlias, "",
                    TableAliasFragments.tableAliasesClass(outputPackage)));
            }
            code.addStatement("single.addAll($L)", callee);
            selectList = CodeBlock.of("single");
        }
        code.addStatement("fields.add($T.multiset($L).as($L))",
            DSL, multisetInnerSelect(m, terminalAlias, selectList, rowGate), rkAlias(c));
        return code.build();
    }

    /**
     * The inner correlated subquery of a {@link CallWrap.Multiset}: nested {@code $project}
     * SELECT list (the whole result-key bucket descends, so the callee projects the union of
     * every occurrence's sub-selection), start-first JOIN chain (a lateral routine hop's call
     * arguments reference the previous alias, which SQL LATERAL scoping requires to its left),
     * step-0 parent correlation, hop filters, glue filter, fixed ordering, and the
     * cardinality/pagination limit. {@code env} threads onward unchanged: each level's context
     * reads legitimately see the ancestor environment, while the field's own runtime argument
     * reads route through the canonical {@code SelectedField} in this arm. {@code rowGate}, where
     * not null, is ANDed into the WHERE.
     */
    private static CodeBlock multisetInnerSelect(CallWrap.Multiset m, String terminalAlias,
            CodeBlock selectList, CodeBlock rowGate) {
        var path = m.path();
        var aliases = PathFragments.generateAliases(path);
        var sel = CodeBlock.builder();
        sel.add("$T.select($L)", DSL, selectList);
        sel.add("\n        .from($L)", aliases.get(0));
        for (int i = 1; i < path.size(); i++) {
            switch (path.get(i)) {
                case JoinStep.Hop hop -> sel.add("\n        $L",
                    PathFragments.emitForwardBridging(hop, aliases.get(i - 1), aliases.get(i)));
            }
        }

        var where = CodeBlock.builder();
        where.add("$L", PathFragments.correlationWhere(m.correlation(), aliases.get(0), "table", "inline table"));
        PathFragments.appendHopFilters(where, path, aliases, "table", "\n        .and($L)");
        if (m.filter() != null) {
            // The glue call reads the argument map off the inline field's own SelectedField
            // (the ancestor env has no such arguments); a context-reading coordinate appends
            // the ancestor env itself, which is correct for request-global context.
            where.add("\n        .and($L)", glueExpression(m.filter(), terminalAlias,
                CodeBlock.of("sf.getArguments()")));
        }
        if (rowGate != null) {
            where.add("\n        .and($L)", rowGate);
        }
        sel.add("\n        .where($L)", where.build());

        if (m.orderBy() instanceof OrderBySpec.Fixed fixed && !fixed.entries().isEmpty()) {
            sel.add("\n        .orderBy($L)", OrderByFragments.fixedSortParts(fixed, terminalAlias,
                SortKeyFragments.names(m.sortKeyMethods())));
        }

        if (m.arity() == Arity.SINGLE) {
            sel.add("\n        .limit(1)");
        } else if (m.limitByFirstArgument()) {
            // Read `first` off the inline field's own SelectedField, not the ancestor env
            // (which has no such argument). The (Integer) cast is checked; no unchecked warning.
            sel.add("\n        .limit(sf.getArguments().get($S) == null ? $T.MAX_VALUE : ($T) sf.getArguments().get($S))",
                "first", Integer.class, Integer.class, "first");
        }
        return sel.build();
    }

    private static CodeBlock lookupMultisetArmBody(ArgPathHelperRegistry argHelpers, Contribution.Call c, CallWrap.LookupMultiset lm,
            CodeBlock rowGate, String outputPackage) {
        var code = CodeBlock.builder();
        // Unconditional occurrence guard: the @lookupKey argument read is structural to this arm.
        code.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())",
            ProjectionCall.selectionOccurrencesClass(outputPackage));

        var path = lm.path();
        var aliases = PathFragments.generateAliases(path);
        String terminalAlias = aliases.get(aliases.size() - 1);
        declareHopAliases(argHelpers, code, path, aliases, "", outputPackage);

        String diagnostic = c.callee().simpleName() + "." + c.field();
        var input = LookupRows.keyedValues(lm.mapping(), c.field() + "Input", CodeBlock.of("$L", terminalAlias),
            diagnostic);
        code.addStatement("$T<$T> rows = $L(sf, $L)", ClassName.get("java.util", "List"), input.keyRowType(),
            lm.inputRowsHelper().methodName(), terminalAlias);

        // Empty input short-circuits in Java, not SQL (jOOQ rejects DSL.values([])): a
        // falseCondition multiset keeps the aliased slot on the parent record for the reader.
        code.beginControlFlow("if (rows.isEmpty())");
        code.addStatement("fields.add($T.multiset($T.select($L).from($L).where($L)).as($L))",
            DSL, DSL,
            ProjectionCall.fromOccurrences(c.callee(), CodeBlock.of("entry.getValue()"),
                CodeBlock.of("$L", terminalAlias), NO_ROW_GATE, outputPackage, c.calleeTakesDsl()),
            terminalAlias, gated(CodeBlock.of("$T.falseCondition()", DSL), rowGate), rkAlias(c));
        code.nextControlFlow("else");

        code.add(input.declare("input", CodeBlock.of("rows.size()"), CodeBlock.of("i"), "rows"));

        var onCondition = input.on("input");

        // A list answers by position: the matched rows carry their key's position, and the
        // converter turns them into one slot per key, null where the key matched no row. A single
        // value is read off the multiset as its first record.
        if (lm.arity() == Arity.LIST) {
            code.add(LookupRows.positionsConverter("positions", "rows.size()"));
            code.addStatement("fields.add($T.multiset($L).convertFrom(positions).as($L))",
                DSL, lookupInnerSelect(c, lm, aliases, terminalAlias, onCondition, rowGate, outputPackage),
                rkAlias(c));
        } else {
            code.addStatement("fields.add($T.multiset($L).as($L))",
                DSL, lookupInnerSelect(c, lm, aliases, terminalAlias, onCondition, rowGate, outputPackage),
                rkAlias(c));
        }
        code.endControlFlow();
        return code.build();
    }

    private static CodeBlock lookupInnerSelect(Contribution.Call c, CallWrap.LookupMultiset lm,
            List<String> aliases, String terminalAlias, CodeBlock onCondition, CodeBlock rowGate,
            String outputPackage) {
        var path = lm.path();
        var sel = CodeBlock.builder();
        sel.add("$T.select($L)", DSL,
            ProjectionCall.fromOccurrences(c.callee(), CodeBlock.of("entry.getValue()"),
                CodeBlock.of("$L", terminalAlias), NO_ROW_GATE, outputPackage, c.calleeTakesDsl()));
        sel.add("\n        .select($L)", LookupRows.keyPositionField("input"));
        sel.add("\n        .from($L)", terminalAlias);
        // JOIN chain from the terminal hop back towards step 0.
        for (int i = path.size() - 1; i >= 1; i--) {
            switch (path.get(i)) {
                case JoinStep.Hop hop -> sel.add("\n        $L",
                    PathFragments.emitBackwardBridging(hop, aliases.get(i - 1), aliases.get(i), "lookup"));
            }
        }
        sel.add("\n        .join(input).on($L)", onCondition);

        var where = CodeBlock.builder();
        where.add("$L", PathFragments.correlationWhere(lm.correlation(), aliases.get(0), "table", "lookup"));
        PathFragments.appendHopFilters(where, path, aliases, "table", "\n        .and($L)");
        if (lm.filter() != null) {
            where.add("\n        .and($L)", glueExpression(lm.filter(), terminalAlias,
                CodeBlock.of("sf.getArguments()")));
        }
        if (rowGate != null) {
            where.add("\n        .and($L)", rowGate);
        }
        sel.add("\n        .where($L)", where.build());
        return sel.build();
    }

    private static CodeBlock pivotMultisetArmBody(Contribution.Call c, CallWrap.PivotMultiset pm,
            CodeBlock rowGate, String outputPackage) {
        var code = CodeBlock.builder();
        String aliasVar = c.field() + "PivotAlias";
        // Named one level deeper than the parent alias, like every multiset arm, so a recursive
        // subselect never shadows it; the attribute table is the subquery's only table.
        code.addStatement("$T $L = $T.$L.as($L)",
            CatalogRefs.tableClass(pm.attributeTable()), aliasVar,
            CatalogRefs.constantsClass(pm.attributeTable()), pm.attributeTable().javaFieldName(),
            TableAliasFragments.nested(outputPackage, "table", pm.attributeTable().javaFieldName(), "pv"));

        // Correlation: AND-chain over the single FK hop's column pairs — target side on the
        // attribute alias, source side on the parent alias. Arity-generic.
        var correlation = CodeBlock.builder();
        for (int i = 0; i < pm.correlation().slotCount(); i++) {
            if (i > 0) correlation.add(".and(");
            var target = pm.correlation().targetSideColumns().get(i);
            var source = pm.correlation().sourceSideColumns().get(i);
            correlation.add("$L", ColumnComparison.equality(aliasVar, target, "table", source));
            if (i > 0) correlation.add(")");
        }
        // Uniform multiset envelope (single row: the aggregate over the correlated set
        // collapses on its own), aliased by the runtime result key; the reader unwraps
        // Result.get(0).
        code.addStatement("fields.add($T.multiset($T.select($L).from($L).where($L)).as($L))",
            DSL, DSL,
            ProjectionCall.pivotFromOccurrences(c.callee(), CodeBlock.of("entry.getValue()"),
                CodeBlock.of("$L", aliasVar), outputPackage),
            aliasVar, gated(correlation.build(), rowGate), rkAlias(c));
        return code.build();
    }

    // ------------------------------------------------------------------------------------------
    // The pivot unit's $project method
    // ------------------------------------------------------------------------------------------

    /**
     * The pivot unit's body deviates from the table-context skeleton in one way its unit kind
     * dictates: selected slots dedupe <em>by name</em> before the switch (one projected column
     * serves every alias of a slot, since the read side addresses the fixed slot name, and
     * per-occurrence emission would mint duplicate identically-named aggregates), and a
     * selection carrying no slot (introspection-only) appends the one-record sentinel so the
     * enclosing subselect stays well-formed and the one-record-per-parent invariant holds.
     */
    private static MethodSpec buildPivotMethod(ProjectionCommand.PivotUnit p, ArgPathHelperRegistry argHelpers,
            String outputPackage) {
        var builder = MethodSpec.methodBuilder(ProjectionCall.METHOD_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(listOfFieldWildcard())
            .addParameter(groupedType(), "grouped")
            .addParameter(CatalogRefs.tableClass(p.table()), "table")
            .addParameter(ENV, "env");

        builder.addStatement("$T<String> slots = new $T<>()", SET, LINKED_HASH_SET);
        builder.beginControlFlow("for ($T occ : grouped.values())",
            ParameterizedTypeName.get(LIST, SELECTED_FIELD));
        builder.addStatement("slots.add(occ.get(0).getName())");
        builder.endControlFlow();
        builder.addStatement("$T<$T> fields = new $T<>()", LIST, fieldWildcard(), ARRAY_LIST);
        builder.beginControlFlow("for (String slot : slots)");
        builder.addCode("switch (slot) {\n");
        for (var contribution : p.contributions()) {
            var project = (Contribution.Project) contribution;
            for (var term : project.terms()) {
                builder.addCode("    case $S -> fields.add($L);\n", project.field(),
                    termExpression(argHelpers, term, CodeBlock.builder(), rkAlias(project), null, outputPackage));
            }
        }
        builder.addCode("    default -> { } // non-slot selections (__typename) project nothing\n");
        builder.addCode("}\n");
        builder.endControlFlow();
        builder.beginControlFlow("if (fields.isEmpty())");
        builder.addStatement("fields.add($T.inline(1).as($S))", DSL, "__pivot_present__");
        builder.endControlFlow();
        builder.addStatement("return fields");
        return builder.build();
    }

    // ------------------------------------------------------------------------------------------
    // Shared fragments
    // ------------------------------------------------------------------------------------------

    /**
     * Declares one aliased jOOQ table per hop, each named one nesting level deeper than the
     * parent alias ({@link TableAliasFragments}), so a recursive or self-referential
     * subselect never shadows an alias it is nested in, however deep the selection nests.
     * Materialization routes through the shared
     * {@link PathFragments#emitTableExpression} switch: a catalog hop declares {@code Tables.X},
     * a routine hop declares {@code Routines.m(<bound args>)} reading the previous node's alias
     * (the parent at hop 0) and runtime arguments off the canonical {@code SelectedField}.
     */
    private static void declareHopAliases(ArgPathHelperRegistry argHelpers, CodeBlock.Builder code,
            List<JoinStep> path, List<String> aliases, String indent, String outputPackage) {
        for (int i = 0; i < path.size(); i++) {
            JoinStep.HasTargetTable ht = (JoinStep.HasTargetTable) path.get(i);
            String previousAlias = i == 0 ? "table" : aliases.get(i - 1);
            code.add(indent);
            code.addStatement("$T $L = $L.as($L)",
                CatalogRefs.tableClass(ht.targetTable()), aliases.get(i),
                PathFragments.emitTableExpression(path.get(i),
                    new PreviousNodeRef.TypedAlias(previousAlias),
                    new ArgumentValueSource.FromSelectedField("sf"), argHelpers),
                TableAliasFragments.nested(outputPackage, "table",
                    ht.targetTable().javaFieldName(), aliases.get(i)));
        }
    }

    /** {@code condition}, ANDed with {@code rowGate} where that is not null. */
    private static CodeBlock gated(CodeBlock condition, CodeBlock rowGate) {
        return rowGate == null ? condition : CodeBlock.of("$L.and($L)", condition, rowGate);
    }

    /** {@code <Owner>.<method>(<alias>, <argsMap>[, env][, dsl])}: the condition glue call. */
    private static CodeBlock glueExpression(GlueCall glue, String tableAlias, CodeBlock argsMapExpr) {
        var owner = ClassName.get(glue.method().owner().packageName(), glue.method().owner().simpleName());
        return CodeBlock.of("$T.$L($L, $L$L$L)", owner, glue.method().methodName(), tableAlias, argsMapExpr,
            glue.takesEnv() ? ", env" : "", glue.takesDsl() ? ", dsl" : "");
    }

    private static ParameterizedTypeName fieldWildcard() {
        return ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    }

    private static ParameterizedTypeName listOfFieldWildcard() {
        return ParameterizedTypeName.get(LIST, fieldWildcard());
    }

    private static ParameterizedTypeName groupedType() {
        return ParameterizedTypeName.get(MAP,
            ClassName.get(String.class),
            ParameterizedTypeName.get(LIST, SELECTED_FIELD));
    }

    private static ParameterizedTypeName entryType() {
        return ParameterizedTypeName.get(
            ClassName.get("java.util", "Map", "Entry"),
            ClassName.get(String.class),
            ParameterizedTypeName.get(LIST, SELECTED_FIELD));
    }
}
