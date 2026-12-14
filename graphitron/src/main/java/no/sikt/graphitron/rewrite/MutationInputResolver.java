package no.sikt.graphitron.rewrite;

import graphql.language.EnumValue;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLTypeUtil;
import no.sikt.graphitron.rewrite.model.DmlKind;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.rewrite.BuildContext.ARG_FAIL_ON_MISSING;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_MULTI_ROW;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_TABLE_REF;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_TYPE_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_MUTATION;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_TABLE;
import static no.sikt.graphitron.rewrite.BuildContext.argString;

/**
 * Resolves the DML {@code @mutation} concern's shared, phase-portable facts: the
 * {@code @mutation(typeName:)} discriminator ({@link #parseDmlKind}), the return-type constraints
 * ({@link #validateReturnType}, Invariants #14 / #15), the write-target precedence
 * ({@link #resolveDmlWriteTableRef}). An all-static utility; the classify-phase entry points
 * live on {@link FieldBuilder}, the binding grounder on {@code RecordBindingResolver}. Sibling to
 * {@link OrderByResolver}, {@link LookupMappingResolver}, {@link PaginationResolver},
 * {@link ConditionResolver}, and {@link InputFieldResolver}.
 */
final class MutationInputResolver {

    /**
     * Outcome of {@link #parseDmlKind}. Two terminal arms:
     *
     * <ul>
     *   <li>{@link Absent}: {@code @mutation} or its {@code typeName:} argument is unset; the
     *       caller falls through to its surrounding "directive missing" rejection.</li>
     *   <li>{@link Kind}: the argument resolves to a {@link DmlKind}.</li>
     * </ul>
     *
     * <p>No arm carries an unknown value: the argument is typed {@code MutationType!}, whose
     * values match {@link DmlKind} one to one, so graphql-java refuses any other value before
     * the walk reads it.
     */
    sealed interface DmlKindResult {
        record Absent() implements DmlKindResult {}
        record Kind(DmlKind kind) implements DmlKindResult {}
    }

    private static final DmlKindResult ABSENT = new DmlKindResult.Absent();

    private MutationInputResolver() {
    }

    /**
     * Lifts the {@code @mutation(typeName:)} argument on {@code fieldDef} into a
     * {@link DmlKindResult}; see its arm docs.
     */
    static DmlKindResult parseDmlKind(GraphQLFieldDefinition fieldDef) {
        var dir = fieldDef.getAppliedDirective(DIR_MUTATION);
        if (dir == null) return ABSENT;
        var arg = dir.getArgument(ARG_TYPE_NAME);
        if (arg == null) return ABSENT;
        Object value = arg.getValue();
        String raw = value instanceof EnumValue ev ? ev.getName()
            : value instanceof String s ? s
            : null;
        if (raw == null) return ABSENT;
        return new DmlKindResult.Kind(DmlKind.valueOf(raw));
    }

    /**
     * Reads {@code @mutation(multiRow:)} from the field's directive application. Defaults to
     * {@code false} when the argument is absent or set to {@code null}.
     */
    static boolean parseMultiRow(GraphQLFieldDefinition fieldDef) {
        var dir = fieldDef.getAppliedDirective(DIR_MUTATION);
        if (dir == null) return false;
        var arg = dir.getArgument(ARG_MULTI_ROW);
        if (arg == null) return false;
        Object value = arg.getValue();
        return value instanceof Boolean b && b;
    }

    /**
     * Reads {@code @mutation(failOnMissing:)} from the field's directive application. Defaults
     * to {@code false} when the argument is absent or set to {@code null}. Verb gating lives on
     * {@link #FAIL_ON_MISSING_SUPPORTED_VERBS}.
     */
    static boolean parseFailOnMissing(GraphQLFieldDefinition fieldDef) {
        var dir = fieldDef.getAppliedDirective(DIR_MUTATION);
        if (dir == null) return false;
        var arg = dir.getArgument(ARG_FAIL_ON_MISSING);
        if (arg == null) return false;
        Object value = arg.getValue();
        return value instanceof Boolean b && b;
    }

    /**
     * The {@code @mutation} verbs that admit {@code failOnMissing: true}: DELETE only, since a
     * key that matches no row counts as already deleted only for a write whose goal is that no
     * such row exists, so only there is there a default reading to opt out of. Single-sourced so
     * the classifier's unsupported-verb guard and the rejection's message agree on the set.
     */
    static final Set<DmlKind> FAIL_ON_MISSING_SUPPORTED_VERBS = Set.of(DmlKind.DELETE);

    /**
     * Reads {@code @mutation(table:)} off the field's directive application. Returns the SQL
     * table name the field names as its write target, or empty when the argument is absent or
     * blank. Verb gating lives on {@link #TABLE_ARG_SUPPORTED_VERBS}.
     */
    static Optional<String> parseMutationTableArg(GraphQLFieldDefinition fieldDef) {
        var dir = fieldDef.getAppliedDirective(DIR_MUTATION);
        if (dir == null) return Optional.empty();
        var arg = dir.getArgument(ARG_TABLE_REF);
        if (arg == null) return Optional.empty();
        Object value = arg.getValue();
        return value instanceof String s && !s.isBlank() ? Optional.of(s) : Optional.empty();
    }

    /**
     * The {@code @mutation} verbs whose {@code @mutation(table:)} argument names a field-relative
     * write target: DELETE (which cannot carry its table on the return, per Invariant #14), plus
     * the encoded-ID / scalar-return UPDATE shape (whose return names no table). Read by
     * {@link #resolveDmlWriteTableRef}'s verb gate. INSERT is the store's whole and never reaches it;
     * UPSERT the store refuses whatever its arguments.
     */
    static final Set<DmlKind> TABLE_ARG_SUPPORTED_VERBS = Set.of(DmlKind.DELETE, DmlKind.UPDATE);

    /**
     * The {@code @mutation} verbs whose write target derives from the return type (a direct
     * {@code @table} return, or a carrier payload's single {@code @table}-element data field):
     * UPDATE. DELETE is deliberately absent: a DELETE cannot return the deleted row's
     * {@code @table} type (Invariant #14), so no DELETE return names a table. Where this rung sits
     * in the write-target precedence is {@link #resolveDmlWriteTableRef}'s to state.
     */
    static final Set<DmlKind> RETURN_DERIVED_TABLE_VERBS = Set.of(DmlKind.UPDATE);

    /**
     * Outcome of {@link #resolveDmlWriteTableRef}: the resolved write-target table, an
     * {@code @mutation(table:)} name the catalog does not know, or no live source at all.
     *
     * <p>The two failure arms exist so the two callers can diverge on diagnostics while sharing the
     * precedence: the binding grounder ({@code RecordBindingResolver.groundDmlMutationField}) treats
     * both {@link UnknownTable} and {@link None} as a silent skip (its contract is observation-grounding,
     * not diagnostics), while the classify-time write-target resolver
     * ({@code FieldBuilder.resolveDeleteWriteTarget}) turns {@link UnknownTable} into the loud
     * {@code unknownTableRejection} and {@link None} into the "no write target" rejection.
     */
    sealed interface WriteTableRef {
        /** A live write target resolved from either rung of the precedence. */
        record Resolved(TableRef table) implements WriteTableRef {}
        /** {@code @mutation(table:)} named a table the catalog could not resolve. */
        record UnknownTable(String namedTable) implements WriteTableRef {}
        /** No live write-target source on the field for this verb. */
        record None() implements WriteTableRef {}
    }

    /**
     * Resolves a DML {@code @mutation} field's write-target table by the shared precedence:
     *
     * <ol>
     *   <li><b>Rung 1 (preferred): the return's own {@code @table}</b>, for verbs in
     *       {@link #RETURN_DERIVED_TABLE_VERBS}; see {@link #resolveReturnDerivedTable}.</li>
     *   <li><b>Rung 2: {@code @mutation(table:)}</b>, for verbs in
     *       {@link #TABLE_ARG_SUPPORTED_VERBS}.</li>
     * </ol>
     *
     * The one producer of the precedence fact, called from both the binding walk
     * ({@code RecordBindingResolver.groundDmlMutationField}) and the classify walk
     * ({@code FieldBuilder.resolveDeleteWriteTarget} / {@code FieldBuilder.resolveInsertWriteTarget}),
     * so the grounded {@code DmlEmitted} and the classified write target cannot diverge. The
     * must-agree cross-check (a present rung 2 disagreeing with a present rung 1) lives in
     * the classify-phase resolvers, not here; this helper returns the highest present rung and
     * never rejects on disagreement.
     *
     * <p>Registry-free but <em>not</em> phase-portable: rung 1 reaches
     * {@link BuildContext#scanStructuralDmlPayload}, whose errors-field detection reads the
     * phase-varying {@code ErrorIndex}. Called before {@code TypeBuilder.buildClassificationIndices}
     * has run, this returns a different answer for a carrier payload with an errors field (the
     * errors field reads as a second data channel, the scan rejects, and rung 1 comes back empty).
     * Both callers therefore run post-index: the binding grounder from
     * {@code RecordBindingResolver.groundIndexDependentBindings}, the classify-time resolvers from
     * the walk. A new caller owes the same precondition. The verb gates live here rather than at
     * the call sites so a verb gaining a rung flows to every caller through the sets.
     */
    static WriteTableRef resolveDmlWriteTableRef(
            GraphQLFieldDefinition fieldDef, DmlKind kind, ServiceCatalog svc, BuildContext ctx) {
        // Rung 1: the return's own @table.
        if (RETURN_DERIVED_TABLE_VERBS.contains(kind)) {
            var returnTable = resolveReturnDerivedTable(fieldDef, svc, ctx);
            if (returnTable.isPresent()) {
                return new WriteTableRef.Resolved(returnTable.get());
            }
        }
        // Rung 2: @mutation(table:).
        if (TABLE_ARG_SUPPORTED_VERBS.contains(kind)) {
            var named = parseMutationTableArg(fieldDef);
            if (named.isPresent()) {
                return svc.resolveTable(named.get())
                    .<WriteTableRef>map(WriteTableRef.Resolved::new)
                    .orElseGet(() -> new WriteTableRef.UnknownTable(named.get()));
            }
        }
        return new WriteTableRef.None();
    }

    /**
     * The return-derived write-target rung (rung 1 of {@link #resolveDmlWriteTableRef}): the table
     * named by a DML {@code @mutation} field's return type, from SDL + catalog only. A direct
     * {@code @table} return resolves the return object's {@code @table} name against the catalog;
     * a carrier payload return resolves through {@link BuildContext#scanStructuralDmlPayload} to
     * its single {@code @table}-element data field's {@link TableRef}. Returns empty for an
     * ID / scalar return, a payload whose data field is ID- or record-element, or a return that
     * resolves to no live table; the caller then falls to rung 2.
     */
    static Optional<TableRef> resolveReturnDerivedTable(
            GraphQLFieldDefinition fieldDef, ServiceCatalog svc, BuildContext ctx) {
        if (!(GraphQLTypeUtil.unwrapAll(fieldDef.getType()) instanceof GraphQLObjectType returnObj)) {
            return Optional.empty();
        }
        if (returnObj.hasAppliedDirective(DIR_TABLE)) {
            String tableSqlName = argString(returnObj, DIR_TABLE, ARG_NAME).orElse(returnObj.getName().toLowerCase());
            return svc.resolveTable(tableSqlName);
        }
        if (ctx.scanStructuralDmlPayload(returnObj.getName()) instanceof BuildContext.DmlPayloadScan.Admit admit
                && admit.element() instanceof BuildContext.DmlElementKind.Table tbl) {
            return Optional.of(tbl.table());
        }
        return Optional.empty();
    }

    /**
     * Validates Invariant #14 (DML {@code @mutation} return type must be {@code ID},
     * {@code [ID]}, {@code T}, {@code [T]}, or a single class-backed payload, where
     * {@code T} is a {@code @table} type) and Invariant #15 (a list-shaped {@code @table}
     * input requires a list-shaped return). The cardinality check is uniform across all three
     * admitted return-type arms ({@link ReturnTypeRef.ScalarReturnType ID},
     * {@link ReturnTypeRef.TableBoundReturnType T}, and
     * {@link ReturnTypeRef.ResultReturnType Payload}): every arm's DML emit path ends in
     * {@code valuesOfRows(...).returningResult(...).fetchOne()}, whose jOOQ contract throws
     * {@code TooManyRowsException} on any input with &gt;1 row; rejecting at classify time keeps
     * that footgun from reaching authors.
     *
     * <p>Returns a non-null rejection reason on violation; {@code null} when the return type
     * is acceptable.
     *
     * <p>The {@link ReturnTypeRef.ScalarReturnType} arm is where every payload that failed to
     * become a carrier lands, so it distinguishes the carrier-adjacent cases before falling to its
     * generic text: a structurally rejected payload (the scan's own reason), one disqualified by a
     * forbidden directive on its data field, and one that is well-formed but ungrounded
     * ({@link #ungroundedCarrier}, off the recognizer's published fact).
     */
    static String validateReturnType(ReturnTypeRef returnType, DmlKind kind, boolean listInput, BuildContext ctx) {
        String perArm = switch (returnType) {
            case ReturnTypeRef.ScalarReturnType s -> {
                if ("ID".equals(s.returnTypeName())) {
                    yield null;
                }
                // A structurally invalid carrier shape surfaces the scan's Reject diagnostic,
                // which names the offending field.
                if (ctx != null) {
                    var scan = ctx.scanStructuralDmlPayload(s.returnTypeName());
                    if (scan instanceof BuildContext.DmlPayloadScan.Reject scanReject) {
                        yield "@mutation(typeName: " + kind + ") return type '"
                            + s.returnTypeName() + "': " + scanReject.reason()
                            + "; or back the carrier with a producing @service return type or a @table type";
                    }
                    // A payload that would classify as a DML carrier but for a forbidden
                    // directive on its data field gets a message naming that field and directive;
                    // the generic "use ID or a @table type" text would misdirect at the return
                    // type rather than the one-token edit that disqualified it.
                    var forbidden = ctx.diagnoseForbiddenCarrierDirective(s.returnTypeName());
                    if (forbidden.isPresent()) {
                        var fc = forbidden.get();
                        String message = "@mutation(typeName: " + kind + ") return type '"
                            + s.returnTypeName() + "': payload data field '" + fc.dataFieldName()
                            + "' carries " + fc.directiveName() + ", which a DML payload carrier's data "
                            + "field may not have (it signals a different fetcher contract than the "
                            + "carrier's record-backed data-field path); remove it so the payload "
                            + "classifies as a carrier.";
                        if ("@splitQuery".equals(fc.directiveName())) {
                            message += " @splitQuery is redundant on an @service-backed carrier's data "
                                + "field (which already resolves through a PK-keyed follow-up SELECT, "
                                + "where the build warns SPLIT_QUERY_REDUNDANT), but it "
                                + "is rejected on a DML carrier.";
                        }
                        yield message;
                    }
                    // A structurally well-formed carrier that no DML producer bound. The fact is
                    // the recognizer's, not a fourth structural scan spelled here; a unit-tier
                    // harness with no typeBuilder falls through to the generic message below.
                    var ungrounded = ungroundedCarrier(s.returnTypeName(), ctx);
                    if (ungrounded.isPresent()) {
                        yield "@mutation(typeName: " + kind + ") return type '" + s.returnTypeName()
                            + "': the payload is carrier-shaped, but "
                            + ungroundedCarrierSteer(kind, ungrounded.get());
                    }
                }
                yield "@mutation(typeName: " + kind + ") return type '"
                    + s.returnTypeName() + "' is not yet supported; use ID or a @table type";
            }
            case ReturnTypeRef.TableBoundReturnType tb -> {
                if (kind == DmlKind.DELETE) {
                    yield "@mutation(typeName: DELETE) return type '" + tb.returnTypeName()
                        + "' (@table) is not supported: the row is gone after the statement, and "
                        + "RETURNING carries only the primary key, so a full @table projection is "
                        + "impossible; return ID";
                }
                if (tb.wrapper() instanceof FieldWrapper.Connection) {
                    yield "@mutation(typeName: " + kind + ") return type '"
                        + tb.returnTypeName() + "' (Connection) is not yet supported; use ID or a @table type";
                }
                yield null;
            }
            case ReturnTypeRef.ResultReturnType r -> {
                // DML accepts a class-backed carrier return; this validator screens only the
                // wrapper shape. Payload-shape rejections surface from per-child classification
                // (the @mutation classifier's element / table-equality checks).
                if (r.wrapper().isList()) {
                    yield "@mutation(typeName: " + kind + ") return type '"
                        + r.returnTypeName() + "' (list of record-backed payloads) is not yet supported; "
                        + "use a single record-backed payload, an ID, or a @table type";
                }
                yield null;
            }
            case ReturnTypeRef.PolymorphicReturnType p ->
                "@mutation(typeName: " + kind + ") return type '"
                    + p.returnTypeName() + "' (interface/union) is not yet supported; use ID or a @table type";
        };
        if (perArm != null) {
            return perArm;
        }
        // Cardinality coherence: payload-shaped (ResultReturnType) returns dispatch on the
        // structural single-data-field's wrapper; non-payload returns dispatch on the return's
        // own wrapper. A list-shaped data field pairs with bulk input (Invariant #16) and rejects
        // single input; a single-shaped data field rejects bulk input (Invariant #15). UPSERT is
        // refused upstream at resolveInput before this check can see it.
        if (returnType instanceof ReturnTypeRef.ResultReturnType r && ctx != null) {
            var dataField = singleDataField(r.returnTypeName(), ctx);
            if (dataField != null) {
                boolean dataFieldIsList = ctx.buildWrapper(dataField).isList();
                if (listInput && dataFieldIsList) {
                    // Admitted arm: bulk input + list-shaped @table-element data field.
                    return null;
                }
                if (!listInput && dataFieldIsList) {
                    return "@mutation(typeName: " + kind + ") with a single @table input "
                        + "cannot return a list-shaped data field on the carrier ('"
                        + r.returnTypeName() + "." + dataField.getName()
                        + "'); list-shaped output requires bulk input (Invariant #16)";
                }
                if (listInput && !dataFieldIsList) {
                    return "@mutation(typeName: " + kind + ") with a listed @table input "
                        + "must return a list (found '" + r.returnTypeName() + "', "
                        + "single-cardinality); the emit path runs valuesOfRows(...).fetchOne(), "
                        + "which throws TooManyRowsException on every call with >1 input row "
                        + "(Invariant #15)";
                }
            }
            // Carrier with zero or multiple recognized data fields: the classifier's
            // BuildContext.scanStructuralDmlPayload owns the rejection diagnostics.
            return null;
        }
        if (listInput && !returnType.wrapper().isList()) {
            return "@mutation(typeName: " + kind + ") with a listed @table input "
                + "must return a list (found '" + returnType.returnTypeName() + "', "
                + "single-cardinality); the emit path runs valuesOfRows(...).fetchOne(), "
                + "which throws TooManyRowsException on every call with >1 input row "
                + "(Invariant #15)";
        }
        return null;
    }

    /**
     * The shape-matched advice for a structurally well-formed carrier payload that no DML producer
     * bound, forked on the data field's element kind because the three populations need different
     * fixes: a {@code @table}-element carrier wants a write target, a record-element carrier wants
     * an {@code @service} producer, and an ID-element carrier is asking for a permit only DELETE
     * has. Without the fork all three get the same "name the table" steer, which is the wrong edit
     * for two of them.
     *
     * <p>Two seats prepend their own framing and share this clause, because the populations split
     * across them and neither seat sees all three. A record- or ID-element carrier resolves no
     * write-target rung at all, so it is rejected by
     * {@code FieldBuilder.resolveReturnCapableWriteTarget}'s no-source arm before any return-type
     * validation runs; a {@code @table}-element carrier resolves its rung there and reaches
     * {@link #validateReturnType}'s scalar arm instead, which is where a payload that resolved a
     * table but still failed to ground (an unloadable jOOQ record class, say) lands.
     *
     * <p>The {@code @table} clause is worded as a steer rather than as an assertion that the write
     * target is missing: at the scalar seat the table has by construction already resolved, so
     * "there is no table" would be false there even though naming one is still the fix.
     */
    static String ungroundedCarrierSteer(
            DmlKind kind, TypeBuilder.CarrierBinding.NotACarrier.UngroundedDmlCarrier carrier) {
        String dataField = "its data field '" + carrier.dataFieldName() + "' ";
        return switch (carrier.element()) {
            case BuildContext.DmlElementKind.Table ignored -> dataField
                + "is a @table type, which is what the write target derives from, but no DML "
                + "producer bound the payload; name the write table with "
                + "@mutation(table: \"<table>\") on this field.";
            case BuildContext.DmlElementKind.RecordElement ignored -> dataField
                + "is record-backed rather than a @table type, so its rows come from a producer "
                + "rather than from DML RETURNING; back the payload with a producing @service "
                + "return type. A write table named with @mutation(table:) does not produce "
                + "those rows.";
            case BuildContext.DmlElementKind.IdElement ignored -> dataField
                + "echoes the primary key, which only @mutation(typeName: DELETE) may return; on "
                + kind + " return the row's @table type, or a carrier payload whose data field is "
                + "that @table type.";
        };
    }

    /**
     * The published ungrounded-carrier fact for a payload SDL type, or empty when the payload is
     * not one. Reads the recognizer ({@code TypeBuilder.carrierBinding}) rather than re-deriving
     * the predicate from a fresh structural scan, so the two cannot disagree about which payloads
     * are ungrounded carriers. Empty for a unit-tier harness that wired no {@code typeBuilder};
     * every production path wires it before classification starts, and the pipeline fixtures are
     * the enforcement that the diagnostics below are live on the shipped path.
     */
    static Optional<TypeBuilder.CarrierBinding.NotACarrier.UngroundedDmlCarrier> ungroundedCarrier(
            String payloadSdlName, BuildContext ctx) {
        if (ctx == null || ctx.typeBuilder == null || payloadSdlName == null) return Optional.empty();
        return ctx.typeBuilder.carrierBinding(payloadSdlName)
                instanceof TypeBuilder.CarrierBinding.NotACarrier.UngroundedDmlCarrier u
            ? Optional.of(u)
            : Optional.empty();
    }

    /**
     * Structural lookup for a payload's single non-errors data field. Returns
     * the field definition when the payload SDL exposes exactly one non-errors-shaped field;
     * {@code null} for zero or multiple data fields, or non-Object payload types. Used by the
     * cardinality coherence check in {@link #validateReturnType} to read the data field's
     * list-ness directly from the SDL wrapper.
     */
    private static graphql.schema.GraphQLFieldDefinition singleDataField(String payloadSdlName, BuildContext ctx) {
        if (payloadSdlName == null) return null;
        var payloadType = ctx.schema.getType(payloadSdlName);
        if (!(payloadType instanceof graphql.schema.GraphQLObjectType payloadObj)) return null;
        graphql.schema.GraphQLFieldDefinition dataField = null;
        for (var f : payloadObj.getFieldDefinitions()) {
            if (ctx.detectErrorsFieldShape(f) != null) continue;
            if (dataField != null) return null;
            dataField = f;
        }
        return dataField;
    }
}
