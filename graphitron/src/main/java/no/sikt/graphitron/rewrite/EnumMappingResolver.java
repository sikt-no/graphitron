package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.FilterBinding;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.InputColumnBinding;
import no.sikt.graphitron.rewrite.model.InputColumnBindingGroup;
import no.sikt.graphitron.rewrite.model.InputField;
import no.sikt.graphitron.model.diagnostics.Rejection;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the enum-mapping axis: GraphQL enum values to Java/DB representations, plus the
 * {@link CallSiteExtraction} derivation that depends on it. Sibling to {@link OrderByResolver},
 * {@link LookupMappingResolver}, {@link PaginationResolver}, {@link ConditionResolver},
 * {@link InputFieldResolver}, and {@link MutationInputResolver}.
 *
 * <p>Every method here touches the same axis: how a GraphQL value (especially an enum value) is
 * converted before reaching jOOQ.
 */
final class EnumMappingResolver {

    /**
     * Outcome of {@link #validateEnumFilter}, exhausted by switch.
     *
     * <ul>
     *   <li>{@link NotEnum}: the jOOQ column class is not a Java enum, or the GraphQL type is
     *       not an enum, so no enum coercion is bound. The GraphQL type may still be an enum
     *       (text-mapped).</li>
     *   <li>{@link Valid}: the column binds a Java enum and the GraphQL type is an enum; carries
     *       the Java enum's fully qualified class name.</li>
     *   <li>{@link Mismatch}: never produced. A GraphQL enum value naming no constant of the
     *       column's Java enum is refused by the store as {@code ENUM_CONSTANT_MISSING} before the
     *       walk reads it; the arm stays only while readers still switch on it.</li>
     * </ul>
     */
    sealed interface EnumValidation {
        record NotEnum() implements EnumValidation {}
        record Valid(String fqcn) implements EnumValidation {}
        record Mismatch(Rejection rejection) implements EnumValidation {
            public String message() { return rejection.message(); }
        }
    }

    private static final EnumValidation NOT_ENUM = new EnumValidation.NotEnum();

    private final BuildContext ctx;

    EnumMappingResolver(BuildContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Decides whether a column-bound value of {@code graphqlTypeName} reaches the column as a
     * constant of the column's Java enum. Returns a sealed {@link EnumValidation} the caller
     * switches on.
     */
    EnumValidation validateEnumFilter(String graphqlTypeName, ColumnRef column) {
        Class<?> colClass;
        try {
            // nameability: exempt (jOOQ catalog column class)
            colClass = Class.forName(column.columnClass(), false, ctx.codegenLoader());
        } catch (ClassNotFoundException e) {
            return NOT_ENUM;
        }
        if (!colClass.isEnum()) {
            return NOT_ENUM;
        }
        // A filter's or a lookup key's that is no GraphQL enum is refused by the store as
        // FILTER_ENUM_COLUMN_NOT_ENUM, and an enum value naming no constant of the column's enum as
        // ENUM_CONSTANT_MISSING, before the walk reads it; one an overriding @condition stands in
        // for compares nothing, so it binds no enum coercion.
        return ctx.lookAheadVerdict(graphqlTypeName) instanceof GraphitronType.EnumType
            ? new EnumValidation.Valid(colClass.getName())
            : NOT_ENUM;
    }

    /**
     * Derives the {@link CallSiteExtraction} strategy for a scalar column-bound value given its
     * GraphQL type and target column. {@code enumClassName} is the FQCN from
     * {@link EnumValidation.Valid}; pass {@code null} when the column is not a jOOQ enum (the
     * {@link EnumValidation.NotEnum} arm) so the {@code JooqConvert} / {@code Direct} fallbacks
     * can take over.
     *
     * <p>A text-mapped enum needs no branch here: graphql-java's
     * {@code GraphQLEnumValueDefinition.value(...)} carries the {@code @field(name:)} runtime
     * form (see {@link no.sikt.graphitron.rewrite.model.EnumValueSpec}), so a text-mapped enum
     * input arrives at the resolver already in its DB-string form and routes through
     * {@link CallSiteExtraction.Direct}.
     */
    CallSiteExtraction deriveExtraction(String typeName, ColumnRef columnRef, String enumClassName) {
        if (enumClassName != null) {
            return new CallSiteExtraction.EnumValueOf(enumClassName);
        }
        if ("ID".equals(typeName)) {
            return new CallSiteExtraction.JooqConvert(columnRef.javaName());
        }
        return new CallSiteExtraction.Direct();
    }

    /**
     * Builds one {@link InputColumnBindingGroup} per admissible field in an already-resolved
     * input-field list, for a query-side {@code @lookupKey} argument; the directive gates this
     * walk from the {@code ARGUMENT_DEFINITION} at the call site. An INSERT, an UPDATE or a DELETE
     * is the store's, so the sole caller is query-side, reached by two routes that produce the same fact (input fields
     * resolved against a table, plus a lookup binding set): the deprecated {@code @table}-input
     * bridge, and the consumer-derived plain-input path, which re-derives the fields against the
     * consuming field's return table via {@code TypeBuilder.resolveInputFields}.
     *
     * <p>The caller reaches this method only with a fully-resolved field list ({@code
     * resolveInputFields} rejects the whole input on any unresolvable field), so a
     * declared-but-unresolved field cannot occur here. Reference, nesting, and unbound carriers
     * are silently skipped; the caller surfaces them through its own structural rejection path.
     */
    List<InputColumnBindingGroup> buildLookupBindings(List<InputField> inputFields, List<String> errors) {
        var groups = new ArrayList<InputColumnBindingGroup>();
        for (var resolved : inputFields) {
            switch (resolved) {
                case InputField.ColumnBackedField cf -> {
                    if (cf.list()) {
                        errors.add("input type '" + cf.parentTypeName() + "' field '" + cf.name()
                            + "': list-typed input field is not supported in this binding position; "
                            + "move list cardinality to the outer argument");
                        continue;
                    }
                    // The binding-group fork is arity-gated on the carrier's own isComposite():
                    // a composite carrier is a decoded node-key tuple (NodeIdDecodeKeys by the
                    // constructor invariant) whose slots pair positionally with the decoded
                    // record's value<i+1>() accessors; enum filters exist only on the
                    // single-column shape.
                    if (cf.isComposite()) {
                        var recordBindings = new ArrayList<InputColumnBinding.RecordBinding>();
                        for (int i = 0; i < cf.columns().size(); i++) {
                            recordBindings.add(new InputColumnBinding.RecordBinding(i, cf.columns().get(i)));
                        }
                        groups.add(new InputColumnBindingGroup.DecodedRecordGroup(
                            cf.name(), (CallSiteExtraction.NodeIdDecodeKeys) cf.extraction(), recordBindings));
                        continue;
                    }
                    var cfColumn = cf.columns().get(0);
                    String enumClassName;
                    switch (validateEnumFilter(cf.typeName(), cfColumn)) {
                        case EnumValidation.NotEnum n -> enumClassName = null;
                        case EnumValidation.Valid v -> enumClassName = v.fqcn();
                        case EnumValidation.Mismatch m -> {
                            errors.add(m.message());
                            continue;
                        }
                    }
                    CallSiteExtraction extraction;
                    if (cf.extraction() instanceof CallSiteExtraction.Direct) {
                        extraction = deriveExtraction(cf.typeName(), cfColumn, enumClassName);
                    } else {
                        extraction = cf.extraction();
                    }
                    groups.add(new InputColumnBindingGroup.MapGroup(List.of(
                        new InputColumnBinding.MapBinding(cf.name(), cfColumn, extraction))));
                }
                case InputField.ColumnBackedReferenceField crf -> {
                    // FK-target @nodeId reference carrier. The bound columns are the binding's
                    // own-table tuple (the FK columns, permuted into NodeType key order by the
                    // DirectFk classifier), not the target-table columns carried by crf.columns().
                    // Arity-gated on isComposite(): the single-column shape produces the same
                    // MapGroup an arity-1 NodeId-decoded ColumnBackedField does; the composite shape
                    // pairs slot-for-slot with the decoded record's value<i+1>() accessors, same
                    // DecodedRecordGroup as the same-table composite arm.
                    if (!(crf.binding() instanceof FilterBinding.Local(var ownTableColumns))) {
                        // Unreachable: FieldBuilder.classifyPlainLookupKeyArg, the one caller, gates
                        // a Remote-bound carrier off this rail. Throwing keeps that gate the single
                        // decision point; this method accumulates prose into `errors` and has no
                        // typed channel to report the deferral through.
                        throw new IllegalStateException("lookup binding walk reached a remote-bound"
                            + " reference carrier '" + crf.name() + "'; the lookup-rail gate should"
                            + " have rejected it");
                    }
                    if (crf.list()) {
                        errors.add("input type '" + crf.parentTypeName() + "' field '" + crf.name()
                            + "': list-typed input field is not supported in this binding position; "
                            + "move list cardinality to the outer argument");
                        continue;
                    }
                    if (crf.isComposite()) {
                        var recordBindings = new ArrayList<InputColumnBinding.RecordBinding>();
                        for (int i = 0; i < ownTableColumns.size(); i++) {
                            recordBindings.add(new InputColumnBinding.RecordBinding(i,
                                ownTableColumns.get(i)));
                        }
                        groups.add(new InputColumnBindingGroup.DecodedRecordGroup(
                            crf.name(), (CallSiteExtraction.NodeIdDecodeKeys) crf.extraction(), recordBindings));
                        continue;
                    }
                    groups.add(new InputColumnBindingGroup.MapGroup(List.of(
                        new InputColumnBinding.MapBinding(crf.name(),
                            ownTableColumns.get(0), crf.extraction()))));
                }
                case InputField.NestingField ignored -> {
                    // Nesting carriers are not admissible binding shapes here; the caller's
                    // structural walk surfaces them as rejections.
                }
                case InputField.UnboundField ignored -> {
                    // Unbound carrier has no column binding; not enum-mappable.
                }
                case InputField.ConditionOwnedField ignored -> {
                    // The explicit condition method owns the predicate; no column to enum-map.
                }
            }
        }
        return List.copyOf(groups);
    }
}
