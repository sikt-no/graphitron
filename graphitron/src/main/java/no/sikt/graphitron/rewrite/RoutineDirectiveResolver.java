package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLFieldDefinition;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.ParamSource;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.rewrite.model.RoutineRef;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.rewrite.BuildContext.ARG_ARGMAPPING;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_ROUTINE;
import static no.sikt.graphitron.rewrite.BuildContext.baseTypeName;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.model.jooq.JooqCatalog;

/**
 * Resolves {@code @routine} on a field the store has accepted into the routine call the walk's leaves
 * carry: the return's table, the call and where each parameter's value comes from. It refuses
 * nothing. A name no table-valued function answers, a parameter filled by what it does not take, a
 * mapping no parameter carries, a spent input asked to filter as well, and a return no row binds are
 * stored defects, raised before the walk reads the field.
 */
final class RoutineDirectiveResolver {

    /**
     * What {@link #resolve} resolves. {@code resultTable} is the routine's own result table. On the
     * single-node chain it equals {@code returnType.table()}; when hops follow the routine it is that
     * node's position in the chain while {@code returnType.table()} is the terminus the chain must
     * land on. Whether the two agree is evaluated by the caller over the <em>landed</em> chain, never
     * here: this resolver knows the routine node, not the node's position.
     */
    record TableBound(ReturnTypeRef.TableBoundReturnType returnType, RoutineRef routine, TableRef resultTable) {}

    /**
     * What {@link #resolveCarrierNode} resolves: the routine node alone, with no demand on the return,
     * which at the carrier seat is an object and by definition not table-bound.
     */
    record Node(RoutineRef routine, TableRef resultTable) {}

    /**
     * Which seat a chain stands at: a read field, whose chain may take a step the return type
     * implies, or a Mutation write field, whose chain is the write's re-read. An input a write's
     * bindings do not name is the store's {@code ARGUMENT_UNBOUND}, so the resolver itself takes no
     * seat.
     */
    enum Seat { READ, WRITE }

    private final BuildContext ctx;
    private final FieldBuilder fb;

    RoutineDirectiveResolver(BuildContext ctx, FieldBuilder fb) {
        this.ctx = ctx;
        this.fb = fb;
    }

    /**
 * Resolves the {@code @routine} application contributing a chain's routine node:
     * call-surface resolution and parameter binding, from the field's arguments and the columns
     * of the table the path stands on. Position-agnostic by design — whether the node is the chain's head,
     * mid-chain, or terminus is a fact about the <em>landed</em> chain, so the terminus rule and
     * the Connection composition verdicts are evaluated once by the caller over the finished
     * chain ({@code FieldBuilder.routineChainVerdict}), never here.
     *
     * <p>{@code standingTableSqlName} is the table the path stands on where the routine is
     * written: {@code null} at a root (a root chain's head is the routine itself, so only
     * arguments bind) and under a parent without a catalog table, the parent type's table for a
     * routine heading a child chain, the preceding hop's target for a routine deeper in.
     */
    TableBound resolve(String parentTypeName, GraphQLFieldDefinition fieldDef, boolean isRoot,
            String standingTableSqlName) {
        var node = resolveNode(parentTypeName, fieldDef, isRoot, standingTableSqlName);
        String rawTypeName = baseTypeName(fieldDef);
        String elementTypeName = ctx.isConnectionType(rawTypeName)
            ? ctx.connectionElementTypeName(rawTypeName)
            : rawTypeName;
        // A hop-less read's return type is already bound to the routine's result by
        // TypeBuilder.routineReturnVerdict, whether or not the author restated the routine's name in
        // a @table.
        if (!(ctx.resolveReturnType(elementTypeName, fb.buildWrapper(fieldDef))
                instanceof ReturnTypeRef.TableBoundReturnType tableBound)) {
            throw new IllegalStateException("@routine on " + parentTypeName + "." + fieldDef.getName()
                + " returns '" + elementTypeName + "', which no row binds and the store refuses as"
                + " ROUTINE_RETURN_NOT_OBJECT, REFERENCE_WITHOUT_TARGET_TABLE, RESULT_SHAPES_CONFLICT or"
                + " WRITE_RETURN_UNSUPPORTED"
                + " before the walk reads it");
        }
        return new TableBound(tableBound, node.routine(), node.resultTable());
    }

    /**
     * The carrier seat's resolution: the routine node with no return-shape demand (the caller
     * already established the payload-carrier return). Root position by definition (the carrier
     * fork is a Mutation root shape), so its parameters bind from arguments only. A read surface
     * written on the write is the store's {@code READ_SURFACE_ON_WRITE}.
     */
    Node resolveCarrierNode(String parentTypeName, GraphQLFieldDefinition fieldDef) {
        return resolveNode(parentTypeName, fieldDef, /*isRoot=*/true, null);
    }

    /**
     * The shared node resolution behind {@link #resolve} and {@link #resolveCarrierNode}:
     * directive parsing, call-surface resolution against the catalog, and argument binding.
     * Knows nothing about the field's return shape.
     */
    private Node resolveNode(String parentTypeName, GraphQLFieldDefinition fieldDef,
            boolean isRoot, String standingTableSqlName) {
        var dir = fieldDef.getAppliedDirective(DIR_ROUTINE);
        if (dir == null) {
            // Caller pre-checked hasAppliedDirective; reaching here is a classifier bug.
            throw new IllegalStateException(
                "RoutineDirectiveResolver invoked on field without @routine: "
                + parentTypeName + "." + fieldDef.getName());
        }
        String routineName = Optional.ofNullable(dir.getArgument(ARG_NAME))
            .map(a -> a.getValue()).map(Object::toString).orElse("");
        String rawArgMapping = Optional.ofNullable(dir.getArgument(ARG_ARGMAPPING))
            .map(a -> a.getValue()).map(Object::toString).orElse(null);
        var parsedMapping = ArgBindingMap.parseArgMapping(rawArgMapping);
        if (parsedMapping instanceof ArgBindingMap.ParsedArgMapping.ParseError pe) {
            throw new IllegalStateException("@routine on '" + parentTypeName + "." + fieldDef.getName() + "': "
                + pe.message() + ", which the store refuses before the walk reads it (ARGMAPPING_UNPARSEABLE,"
                + " ARGMAPPING_PARAMETER_REPEATED or a sigil's own code)");
        }
        var parsedOk = (ArgBindingMap.ParsedArgMapping.Ok) parsedMapping;
        Map<String, List<String>> overrides = parsedOk.overrides();
        Map<String, ArgMappingSigil.Binding> sigils = parsedOk.sigilBindings();

        if (!(ctx.catalog.resolveTableValuedFunction(routineName) instanceof JooqCatalog.RoutineResolution.Resolved fn)) {
            throw new IllegalStateException("@routine(name: \"" + routineName + "\") on " + parentTypeName + "."
                + fieldDef.getName() + " names no table-valued function, which the store refuses as "
                + "ELEMENT_UNRESOLVED before the walk reads it");
        }
        return bindArgs(parentTypeName, fieldDef, fn, overrides, sigils, isRoot, standingTableSqlName);
    }

    /**
     * Binds every routine IN parameter to its value source. A parameter whose {@code argMapping}
     * entry is {@code $source.<column>} reads that column of the table the path stands on
     * ({@code standingTableSqlName}, {@code null} at a root, which has no such row). Every other
     * parameter reads an argument: the path its entry writes, or its own name where no entry names
     * it. A bare name never binds a column. Argument paths resolve through the shared
     * {@link ArgBindingMap#of} seam, by exactly the rules {@code @service} and {@code @condition} use.
     */
    private Node bindArgs(String parentTypeName, GraphQLFieldDefinition fieldDef,
            JooqCatalog.RoutineResolution.Resolved fn, Map<String, List<String>> overrides,
            Map<String, ArgMappingSigil.Binding> sigils, boolean isRoot, String standingTableSqlName) {
        var slotTypes = FieldBuilder.argSlotTypes(fieldDef);
        var columns = new HashMap<String, ColumnRef>();
        for (var param : fn.params()) {
            String columnName = sigils.get(param.name()) instanceof ArgMappingSigil.Binding.SourceColumn sc
                ? sc.column() : null;
            if (columnName != null) {
                // At a root there is no row to read $source off: the store's ROUTINE_SOURCE_AT_ROOT.
                if (isRoot) {
                    continue;
                }
                // Off a root the chain stands on a table: a child @routine is walked only under a
                // table-backed parent, and every node after its head is a catalog or routine table.
                var column = ctx.catalog.resolveColumn(standingTableSqlName, columnName);
                if (column.isEmpty()) {
                    throw new IllegalStateException("@routine on " + parentTypeName + "." + fieldDef.getName()
                        + " binds parameter '" + param.name() + "' to '" + columnName + "', no column of '"
                        + standingTableSqlName + "', which the store refuses as PARAMETER_UNFILLED before the walk reads it");
                }
                columns.put(param.name(), column.get());
                continue;
            }
            var written = overrides.getOrDefault(param.name(), List.of(param.name()));
            // A dot-path whose head is no argument is left to ArgBindingMap.of below, which
            // reports it in the wording every argMapping shares.
            if (written.size() == 1 && !slotTypes.containsKey(written.get(0))) {
                throw new IllegalStateException("@routine parameter '" + param.name() + "' on " + parentTypeName
                    + "." + fieldDef.getName() + " reads '" + written.get(0) + "', no argument of the field, which "
                    + "the store refuses as PARAMETER_UNFILLED or ARGMAPPING_PATH_UNRESOLVED before the walk reads it");
            }
        }
        var argumentOverrides = new LinkedHashMap<>(overrides);
        argumentOverrides.keySet().removeAll(columns.keySet());
        var bindingResult = ArgBindingMap.of(slotTypes, argumentOverrides);
        if (bindingResult instanceof ArgBindingMap.Result.Failure f) {
            throw new IllegalStateException("@routine on " + parentTypeName + "." + fieldDef.getName()
                + ": " + f.message() + ", which the store refuses as ARGMAPPING_PATH_UNRESOLVED"
                + " before the walk reads it");
        }
        // of() keys its identity entries by unclaimed *slot*, which is the opposite direction from
        // a routine's parameter list: the resolver knows its parameters up front and asks which
        // slot each one reads. So only the explicitly-mapped parameters are read out of the map;
        // the identity case resolves per parameter against the slot map below.
        var resolvedOverrides = ((ArgBindingMap.Result.Ok) bindingResult).map().byJavaName();
        var bindings = new ArrayList<RoutineRef.ArgBinding>();
        for (var param : fn.params()) {
            var column = columns.get(param.name());
            if (column != null) {
                bindings.add(new RoutineRef.ArgBinding(param.name(), CatalogRefs.typeName(param.typeName()),
                    new ParamSource.SourceColumn(column), /*spentAt=*/null));
                continue;
            }
            PathExpr path;
            if (overrides.containsKey(param.name())) {
                path = resolvedOverrides.get(param.name());
            } else {
                path = PathExpr.head(param.name()); // identity-bind, checked above
            }
            requireNoListWalked(param, path);
            // Which input element this parameter spends, decided here because this is the only
            // seat holding both the written path and the argument types it walks against. Every
            // consumer downstream reads the resolved coordinate instead of re-deriving one from
            // the path, which at argument grain is all a downstream seat could recover.
            var spent = ServiceCatalog.spentInput(path, parentTypeName, fieldDef, slotTypes);
            bindings.add(new RoutineRef.ArgBinding(param.name(), CatalogRefs.typeName(param.typeName()),
                new ParamSource.Arg(new CallSiteExtraction.Direct(), path),
                spent == null ? null : spent.coordinate()));
        }
        return new Node(
            new RoutineRef(CatalogRefs.className(fn.routinesClassName()), fn.methodName(), bindings), fn.resultTable());
    }

    /** A path reads one value per parameter, so a list on the way to its leaf is the store's to refuse. */
    private static void requireNoListWalked(JooqCatalog.RoutineParam param, PathExpr path) {
        var segments = path.segments();
        for (int i = 0; i < segments.size() - 1; i++) {
            if (segments.get(i).liftsList()) {
                throw new IllegalStateException("@routine parameter '" + param.name() + "' binds to '"
                    + path.asString() + "', which walks through the list-shaped field '"
                    + segments.get(i).name() + "', which the store refuses as PARAMETER_MISMATCH, or"
                    + " ROUTINE_ARGUMENT_PATH_UNSUPPORTED at an array parameter, before the walk reads it");
            }
        }
    }
}
