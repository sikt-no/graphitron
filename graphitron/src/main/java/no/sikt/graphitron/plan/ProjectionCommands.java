package no.sikt.graphitron.plan;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.command.Arity;
import no.sikt.graphitron.command.CallWrap;
import no.sikt.graphitron.command.Contribution;
import no.sikt.graphitron.command.GlueCall;
import no.sikt.graphitron.command.ProjectionCommand;
import no.sikt.graphitron.command.ReservedAliases;
import no.sikt.graphitron.command.SelectTerm;
import no.sikt.graphitron.command.TermAlias;
import no.sikt.graphitron.command.UnitMethodRef;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.emit.FrameQuery;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.AliasScope;
import no.sikt.graphitron.rewrite.model.BatchKeyField;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.DeliveryFact;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.LookupMapping;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.rewrite.model.OperationMember;
import no.sikt.graphitron.rewrite.model.OperationMembers;
import no.sikt.graphitron.rewrite.model.ParamSource;
import no.sikt.graphitron.rewrite.model.ParentRowDemand;
import no.sikt.graphitron.rewrite.model.ResultKeyAliasedField;
import graphql.language.SourceLocation;
import no.sikt.graphitron.rewrite.model.TableExpr;
import no.sikt.graphitron.rewrite.model.WhereFilter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import no.sikt.graphitron.model.jooq.ColumnRef;

/**
 * Produces the projection command relation: one {@link ProjectionCommand} row per projection
 * unit. Anchor units are minted for every {@code TableType} / {@code NodeType}; nested units for
 * every {@code (anchor, nesting type)} reach; pivot units for every {@code @pivot}-bearing
 * coordinate (inline and batched delivery alike, since both hosts consume the same unit).
 *
 * <p>The table-target family's contribution fork reads the operation members and the delivery
 * fact (a batched delivery routes to correlation-key arms, the lookup
 * member picks the multiset wrap); the payload extraction inside still reads the leaf-carried
 * resolutions, the additive window's sanctioned half, and the renderer never notices.
 *
 * <p><b>Membership census.</b> {@link #CONTRIBUTION_MINTING_LEAVES} declares the leaf kinds this
 * producer mints projection output for, adjacent to the dispatch that implements it; the
 * projection census test validates the declaration against observed minting in both directions,
 * so the set cannot drift from the switch the way a hand-maintained restatement could.
 *
 * <p><b>Address census.</b> Prefixed unit names ({@code <Anchor><Nested>},
 * {@code <Parent><Field>}) can collide with an authored type's unit or with each other; every
 * mint passes through a case-folded address census that fails production on a duplicate address
 * with diverging rows. {@link #addressCollisions} is the validator's mirror of that census, so
 * an authored collision fails validation with a located error before production runs.
 */
public final class ProjectionCommands {

    private ProjectionCommands() {}

    /**
     * The leaf kinds the producer mints projection output for: a contribution on the walked
     * unit's own row, a unit row of its own ({@code PivotField} / {@code BatchedPivotField}
     * mint their coordinate's pivot unit), or slot contributions ridden into a pivot unit's row
     * ({@code PivotSlotField}). The leaves whose fetchers read parent-row columns off
     * {@code env.getSource()} (every {@link no.sikt.graphitron.rewrite.model.BatchKeyField} /
     * {@link no.sikt.graphitron.rewrite.model.ParentRowDemand} implementer in the
     * {@link ChildField} seal) belong here because their correlation keys are gated
     * {@link Contribution.Project} arms: project the key columns when the child is selected,
     * nothing when it is not (the fetcher only runs for a selected field, so supply meets
     * demand). The projection membership census enforces that capability-to-membership edge
     * mechanically. Everything else lands no projection output; a leaf in both this set and the
     * fetcher dispatch's implemented set projects <em>and</em> gets a fetcher method (the
     * dual-arm kinds the census test pins explicitly).
     */
    public static final Set<Class<? extends GraphitronField>> CONTRIBUTION_MINTING_LEAVES = Set.of(
        ChildField.ColumnBackedField.class,
        ChildField.ColumnBackedReferenceField.class,
        ChildField.TableField.class,
        ChildField.NestingField.class,
        ChildField.ComputedField.class,
        ChildField.PivotField.class,
        ChildField.BatchedPivotField.class,
        ChildField.PivotSlotField.class,
        ChildField.BatchedTableField.class,
        ChildField.TableInterfaceField.class,
        ChildField.BatchedTableInterfaceField.class,
        ChildField.InterfaceField.class,
        ChildField.UnionField.class,
        ChildField.BatchedInterfaceField.class,
        ChildField.BatchedUnionField.class
    );

    public static ProjectionRelation produce(GraphitronSchema schema, ConditionRelation conditions,
            String outputPackage) {
        return produce(schema, conditions, outputPackage, no.sikt.graphitron.emit.VoucherBindingQuery.Rows.empty());
    }

    /**
     * As {@link #produce(GraphitronSchema, ConditionRelation, String)}, with the store's voucher
     * fields: the walk leaves such a field unclassified, the store owning it whole, so its columns
     * reach its type's unit from its {@code VOUCHER} binding rather than from a leaf. The unit's
     * switch dispatches on the selected field's name, so the voucher's columns are projected exactly
     * when it is selected. This addition goes when the units are rendered from the store.
     */
    public static ProjectionRelation produce(GraphitronSchema schema, ConditionRelation conditions,
            String outputPackage, no.sikt.graphitron.emit.VoucherBindingQuery.Rows vouchers) {
        return produce(schema, conditions, outputPackage, vouchers, List.of());
    }

    /**
     * As {@link #produce(GraphitronSchema, ConditionRelation, String,
     * no.sikt.graphitron.emit.VoucherBindingQuery.Rows)}, with the store's frames: a {@code @service}
     * under an object is the store's whole ({@link GraphitronField.StoreOwnedField}), so the key it
     * batches on reaches the unit of the type declaring it from its frame rather than from a leaf
     * ({@link ServiceKeys}). Projected under the field's name, the columns are selected exactly when
     * the field is.
     */
    public static ProjectionRelation produce(GraphitronSchema schema, ConditionRelation conditions,
            String outputPackage, no.sikt.graphitron.emit.VoucherBindingQuery.Rows vouchers,
            List<FrameQuery.Row> frames) {
        return produce(schema, conditions, outputPackage, vouchers, frames,
            no.sikt.graphitron.emit.ProjectionFlip.none(), no.sikt.graphitron.emit.ChildLoadQuery.Loads.none());
    }

    /**
     * As {@link #produce(GraphitronSchema, ConditionRelation, String,
     * no.sikt.graphitron.emit.VoucherBindingQuery.Rows, List)}, minting no row for a type whose unit
     * {@code flip} has the store emit, nor for the nesting units beneath it. A child connection among
     * {@code childLoads} is read by the store on the key its lift reads off the parent row, so the
     * parent's unit selects those columns for it, whatever key the walk's own fetcher would read.
     */
    public static ProjectionRelation produce(GraphitronSchema schema, ConditionRelation conditions,
            String outputPackage, no.sikt.graphitron.emit.VoucherBindingQuery.Rows vouchers,
            List<FrameQuery.Row> frames, no.sikt.graphitron.emit.ProjectionFlip flip,
            no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads) {
        var serviceKeys = ServiceKeys.of(frames);
        var units = new GeneratedUnits(outputPackage);
        var glueEnvByMethod = conditions.rows().stream()
            .collect(Collectors.toMap(row -> row.glue(),
                row -> new GlueCall(row.glue(), row.readsRequestContext(), row.readsSession())));
        var census = new AddressCensus();
        for (var typeName : schema.types().keySet().stream().sorted().toList()) {
            if (!(schema.type(typeName) instanceof GraphitronType.TableBackedType type)
                    || !(type instanceof GraphitronType.TableType || type instanceof GraphitronType.NodeType)
                    || flip.flips(typeName)) {
                continue;
            }
            var anchor = units.typeClass(typeName);
            var contributions = collectContributions(
                schema, schema.fieldsOf(typeName), anchor, typeName, units, glueEnvByMethod,
                census, serviceKeys, false);
            contributions.addAll(serviceKeys.contributions(typeName, typeName, type.table()));
            contributions.replaceAll(c -> loadKey(childLoads, typeName, c));
            vouchers.of(typeName).forEach((field, columns) -> contributions.add(new Contribution.Project(field,
                columns.stream()
                    .map(col -> (SelectTerm) new SelectTerm.Column(col, TermAlias.BY_COLUMN_IDENTITY))
                    .toList(),
                AliasOwner.shared(), AliasScope.rowOwner())));
            census.add(new ProjectionCommand.AnchorUnit(typeName, anchor, type.table(), contributions),
                "table-backed type '" + typeName + "'");
        }
        // A unit the store emits is called by the store's emitters alone, which is what let it flip.
        for (var row : census.rows()) {
            for (var contribution : row.contributions()) {
                if (contribution instanceof Contribution.Call call
                        && flip.units().keySet().stream().map(units::typeClass).anyMatch(call.callee()::equals)) {
                    throw new IllegalStateException("Graphitron generator bug: " + row.unit().fqcn() + " calls "
                        + call.callee().fqcn() + ", whose unit the store emits as one only the store's emitters call");
                }
            }
        }
        return new ProjectionRelation(withDslClosure(census.rows()), flip);
    }

    /**
     * Stamps every row with the set of units whose {@code $project} takes {@code dsl}: seed the
     * units whose own contributions call a session-reading condition glue, then walk the caller
     * edges backwards (the inverse of {@link Contribution.Call#callee()}), marking each caller
     * once. The visited set makes it terminate on a cycle (a type reaching itself through a nested
     * field), and the result is the least fixpoint. A plan-layer fact over the commands' own call
     * graph, so a renderer reads it off its row and never recomputes it. With no seed the rows are
     * returned untouched.
     */
    private static List<ProjectionCommand> withDslClosure(List<ProjectionCommand> rows) {
        var callersOf = new java.util.HashMap<UnitRef, List<UnitRef>>();
        var marked = new java.util.LinkedHashSet<UnitRef>();
        var pending = new java.util.ArrayDeque<UnitRef>();
        for (var row : rows) {
            for (var contribution : row.contributions()) {
                if (!(contribution instanceof Contribution.Call call)) {
                    continue;
                }
                callersOf.computeIfAbsent(call.callee(), k -> new ArrayList<>()).add(row.unit());
                if (readsSessionGlue(call.wrap()) && marked.add(row.unit())) {
                    pending.add(row.unit());
                }
            }
        }
        while (!pending.isEmpty()) {
            for (var caller : callersOf.getOrDefault(pending.poll(), List.of())) {
                if (marked.add(caller)) {
                    pending.add(caller);
                }
            }
        }
        if (marked.isEmpty()) {
            return rows;
        }
        var closure = java.util.Set.copyOf(marked);
        return rows.stream().map(row -> ProjectionCommand.withDslProjections(row, closure)).toList();
    }

    /**
     * Whether a call's wrap names a condition glue that reads the session: its own filter, or a
     * presence probe term's filter. Both wraps that carry a filter are read, as
     * {@code PlanCompileGraph} reads both.
     */
    private static boolean readsSessionGlue(CallWrap wrap) {
        return switch (wrap) {
            case CallWrap.Multiset m -> takesDsl(m.filter()) || probeTakesDsl(m.probe());
            case CallWrap.LookupMultiset lm -> takesDsl(lm.filter());
            case CallWrap.Splice s -> probeTakesDsl(s.probe());
            case CallWrap.PivotMultiset ignored -> false;
        };
    }

    private static boolean takesDsl(GlueCall glue) {
        return glue != null && glue.takesDsl();
    }

    private static boolean probeTakesDsl(Optional<no.sikt.graphitron.command.PresenceProbe> probe) {
        return probe.isPresent() && probe.get().terms().stream().anyMatch(term ->
            term instanceof no.sikt.graphitron.command.PresenceProbe.ProbeTerm.Exists exists
                && takesDsl(exists.filter()));
    }

    // ------------------------------------------------------------------------------------------
    // Contribution dispatch
    // ------------------------------------------------------------------------------------------

    /**
     * Maps each walked field to its contribution (empty for the leaf kinds that project
     * nothing), side-minting the nested and pivot unit rows the walk discovers. The switch is
     * exhaustive over {@link ChildField} with no default arm, so a new leaf fails compilation
     * here until it declares its projection verdict; a leaf whose projection the producer cannot
     * yet mint surfaces as a validate-time rejection, never a silent skip.
     */
    private static List<Contribution> collectContributions(GraphitronSchema schema,
            List<? extends GraphitronField> fields,
            UnitRef owner, String anchorTypeName, GeneratedUnits units,
            Map<UnitMethodRef, GlueCall> glueEnvByMethod, AddressCensus census, ServiceKeys serviceKeys,
            boolean nested) {
        var contributions = new ArrayList<Contribution>();
        for (var field : fields) {
            // An unclassified field carries a rejection, which the validator fails the build on
            // before production; a store-owned field is the store's whole, its key columns coming
            // from its frame (ServiceKeys). Neither is an output leaf, and neither projects.
            if (!(field instanceof OutputField)) {
                continue;
            }
            if (!(field instanceof ChildField cf)) {
                throw new IllegalStateException(
                    "non-child field '" + field.qualifiedName() + "' ("
                    + field.getClass().getSimpleName() + ") reached a projection-unit walk; "
                    + "root operation types are never projection units");
            }
            var contribution = contributionFor(schema, cf, owner, anchorTypeName, units,
                glueEnvByMethod, census, serviceKeys, nested);
            contribution.ifPresent(c -> {
                requireAliasedWriteArm(cf, c);
                contributions.add(c);
            });
        }
        return contributions;
    }

    private static Optional<Contribution> contributionFor(GraphitronSchema schema, ChildField field,
            UnitRef owner, String anchorTypeName, GeneratedUnits units,
            Map<UnitMethodRef, GlueCall> glueEnvByMethod, AddressCensus census, ServiceKeys serviceKeys,
            boolean nested) {
        return switch (field) {
            case ChildField.ColumnBackedField cf -> Optional.of(new Contribution.Project(cf.name(),
                cf.columns().stream()
                    .map(col -> (SelectTerm) new SelectTerm.Column(col, TermAlias.BY_COLUMN_IDENTITY))
                    .toList(),
                aliasOwnerOf(cf), aliasScopeOf(cf)));
            case ChildField.ColumnBackedReferenceField crf -> {
                if (crf.compaction() instanceof CallSiteCompaction.NodeIdEncodeKeys) {
                    throw new IllegalStateException(
                        "inline ColumnBackedReferenceField '" + crf.qualifiedName() + "' with "
                        + "NodeIdEncodeKeys compaction must be rejected by the validator before "
                        + "production");
                }
                // Empty path: start table == target table, so the referenced column lives on
                // this unit's own table; the alias-by-result-key read is the one inherited
                // reader-uniformity alias the term slot keeps representable.
                yield Optional.of(new Contribution.Project(crf.name(), List.of(
                    crf.joinPath().isEmpty()
                        ? new SelectTerm.Column(crf.columns().get(0), TermAlias.BY_RESULT_KEY)
                        : new SelectTerm.ScalarSubselect(
                            crf.joinPath(), crf.parentCorrelation(), crf.columns().get(0))),
                    aliasOwnerOf(crf), aliasScopeOf(crf)));
            }
            // The table-target family's one arm: the delivery fork and the
            // Multiset-vs-LookupMultiset fork are member and delivery reads, never leaf
            // identity; the payload extraction inside keeps the sanctioned leaf reads.
            case ChildField.TableTargetField ttf ->
                tableTargetContribution(schema, ttf, owner, units, glueEnvByMethod, nested);
            // The splice carries the columns the field's null-collapse check reads and its probe,
            // both off the schema's contract, the one the fetcher emitter reads.
            // The probe rides beside it, minted from the same contract the fetcher emitter reads.
            case ChildField.NestingField nf -> {
                var nested2 = mintNestedUnit(schema, nf, anchorTypeName, units, glueEnvByMethod, census,
                    serviceKeys);
                var contract = schema.nullContractOf(nf);
                yield Optional.of(new Contribution.Call(nf.name(), nested2,
                    new CallWrap.Splice(contract.presenceColumns(),
                        probeOf(nf, contract, units, glueEnvByMethod)),
                    aliasOwnerOf(nf), aliasScopeOf(nf)));
            }
            case ChildField.ComputedField cmp -> Optional.of(new Contribution.Project(cmp.name(),
                List.of(new SelectTerm.HelperCall(cmp.method())), aliasOwnerOf(cmp), aliasScopeOf(cmp)));
            case ChildField.PivotField pf -> {
                var pivotUnit = mintPivotUnit(pf, units, census);
                yield Optional.of(new Contribution.Call(pf.name(), pivotUnit,
                    new CallWrap.PivotMultiset(pf.pivot().table(), pf.spec().pairs()),
                    aliasOwnerOf(pf), aliasScopeOf(pf)));
            }
            // The batched pivot delivers through the DataLoader seam (the projection itself is
            // still this coordinate's pivot unit, which the batched rows method consumes), so
            // the anchor's contribution is the correlation-key arm alone.
            case ChildField.BatchedPivotField bpf -> {
                mintPivotUnit(bpf, units, census);
                yield correlationKeyArm(bpf, bpf.sourceKey() == null
                    ? List.of() : bpf.sourceKey().columns());
            }
            // Slots mint their contributions inside their pivot unit's row, from
            // PivotSpec.slots(); a slot on a table-context walk is a classifier bug.
            case ChildField.PivotSlotField slot -> throw new IllegalStateException(
                "PivotSlotField '" + slot.qualifiedName() + "' reached a table-context projection "
                + "walk; slots live on the pivot projection type and mint inside their pivot unit");
            // Correlation-key arms: these leaves deliver their data through their own fetcher
            // methods (polymorphic dispatch), but the fetchers extract
            // their key / correlation columns off the parent row, so the parent SELECT must
            // carry those columns exactly when the field is selected. The column list is read
            // from the same accessors the extraction emitters consume
            // (BatchKeyField.sourceKey(), ParentRowDemand.parentRowColumns()), so supply and
            // demand are one read, not two derivations to cross-check. The
            // table-target family's correlation-key arms live in the merged arm above.
            case ChildField.InterfaceField pif -> correlationKeyArm(pif, pif.parentRowColumns());
            case ChildField.UnionField uf -> correlationKeyArm(uf, uf.parentRowColumns());
            case ChildField.BatchedInterfaceField bif -> correlationKeyArm(bif, bif.parentRowColumns());
            case ChildField.BatchedUnionField buf -> correlationKeyArm(buf, buf.parentRowColumns());
            // No projection output: leaves with no parent-row read of any kind.
            case ChildField.ParticipantColumnReferenceField ignored -> Optional.empty();
            case ChildField.RecordReadField ignored -> Optional.empty();
            case ChildField.RecordCompositeField ignored -> Optional.empty();
            case ChildField.SingleRecordIdField ignored -> Optional.empty();
            case ChildField.ErrorsField ignored -> Optional.empty();
        };
    }

    /**
     * The table-target family's contribution, dispatched on the operation members, the
     * delivery fact and the parent-row-demand capability: a batched delivery re-queries and
     * projects the key columns; the parent-row-demanding twin (the single-table interface
     * child) projects its demand columns; the inline remainder composes into the parent
     * statement, with the Multiset-vs-LookupMultiset fork read off the lookup member and the
     * mapping taken from that member's payload. Members come from the minted view for flat
     * coordinates and the leaf projection for nested instances (the member relation's domain
     * boundary); delivery reads the same split.
     */
    private static Optional<Contribution> tableTargetContribution(GraphitronSchema schema,
            ChildField.TableTargetField ttf, UnitRef owner, GeneratedUnits units,
            Map<UnitMethodRef, GlueCall> glueEnvByMethod, boolean nested) {
        var members = nested
            ? OperationMembers.membersOf(ttf)
            : schema.operationMembersOf(ttf.parentTypeName(), ttf.name());
        var delivery = nested
            ? DeliveryFact.leafDerivedOf(ttf)
            : schema.deliveryOf(FieldCoordinates.coordinates(ttf.parentTypeName(), ttf.name()));
        if (delivery instanceof DeliveryFact.Batched) {
            var keyed = (BatchKeyField) ttf;
            return correlationKeyArm(ttf, keyed.sourceKey() == null
                ? List.of() : keyed.sourceKey().columns());
        }
        // The single-table interface child twin: its own statement, which the store loads keyed
        // by the columns it lifts off the parent row, and the demand capability is the fact
        // (within the table-target seal, exactly the twin declares one).
        if (ttf instanceof ParentRowDemand demand) {
            return correlationKeyArm(ttf, demand.parentRowColumns());
        }
        var lookupMember = members.stream()
            .filter(m -> m instanceof OperationMember.Lookup)
            .map(m -> (OperationMember.Lookup) m)
            .findFirst();
        if (lookupMember.isPresent()) {
            var mapping = switch (lookupMember.get().lookupMapping()) {
                case LookupMapping.ColumnMapping cm -> cm;
            };
            return Optional.of(new Contribution.Call(ttf.name(),
                units.typeClass(ttf.returnType().returnTypeName()),
                new CallWrap.LookupMultiset(
                    ttf.joinPath(),
                    inlineParentCorrelationOf(ttf),
                    ttf.returnType().table(),
                    mapping,
                    units.inputRowsMethod(owner, ttf.name()),
                    glueFor(ttf.parentTypeName(), ttf.name(), ttf.filters(), units, glueEnvByMethod),
                    ttf.returnType().wrapper() instanceof FieldWrapper.Single ? Arity.SINGLE : Arity.LIST),
                aliasOwnerOf(ttf), aliasScopeOf(ttf)));
        }
        // A single inline child carries its null contract inside the multiset; a list has none.
        var contract = ttf.returnType().wrapper() instanceof FieldWrapper.Single
            ? schema.nullContractOf(ttf)
            : new no.sikt.graphitron.rewrite.model.Presence.NullContract.AlwaysObject(
                new no.sikt.graphitron.rewrite.model.Presence.NullContract.Reason.NotSingle());
        return Optional.of(new Contribution.Call(ttf.name(),
            units.typeClass(ttf.returnType().returnTypeName()),
            new CallWrap.Multiset(
                ttf.joinPath(),
                inlineParentCorrelationOf(ttf),
                ttf.returnType().table(),
                ttf.returnType().wrapper() instanceof FieldWrapper.Single ? Arity.SINGLE : Arity.LIST,
                ttf.orderBy(),
                ttf.orderBy() instanceof OrderBySpec.Fixed fixed
                    ? LauncherCommands.sortKeyMethods(fixed, owner, ttf.name(), units)
                    : List.of(),
                !(ttf.returnType().wrapper() instanceof FieldWrapper.Single)
                    && ttf.pagination() != null && ttf.pagination().first() != null,
                glueFor(ttf.parentTypeName(), ttf.name(), ttf.filters(), units, glueEnvByMethod),
                readsSelectedFieldArguments(ttf),
                contract.presenceColumns(),
                probeOf(ttf, contract, units, glueEnvByMethod)),
            aliasOwnerOf(ttf), aliasScopeOf(ttf)));
    }

    /**
     * The field's presence probe under {@code contract}, its terms' filters resolved off the
     * condition relation like every other glue call this producer copies.
     */
    private static Optional<no.sikt.graphitron.command.PresenceProbe> probeOf(ChildField field,
            no.sikt.graphitron.rewrite.model.Presence.NullContract contract, GeneratedUnits units,
            Map<UnitMethodRef, GlueCall> glueEnvByMethod) {
        return PresenceProbes.of(field, contract, probe -> glueFor(probe.field().parentTypeName(),
            probe.field().name(), probe.filters(), units, glueEnvByMethod));
    }

    /**
     * The field's stamped result-key namespace verdict, read off the model leaf: the
     * {@link ResultKeyAliasedField} members carry one, everything else projects under a name
     * this axis does not touch and answers {@link AliasOwner#shared()}. Read, never re-derived:
     * the predicate behind the value lives at capture, and the fetcher's read of the same field
     * gets the same answer by construction.
     */
    private static AliasOwner aliasOwnerOf(ChildField field) {
        return field instanceof ResultKeyAliasedField rk ? rk.aliasOwner() : AliasOwner.shared();
    }

    /**
     * The field's stamped alias scope, read off the model leaf like {@link #aliasOwnerOf}: the
     * {@link ResultKeyAliasedField} members carry one, everything else writes no result-key alias
     * and answers {@link AliasScope#rowOwner()}.
     */
    private static AliasScope aliasScopeOf(ChildField field) {
        return field instanceof ResultKeyAliasedField rk ? rk.aliasScope() : AliasScope.rowOwner();
    }

    /**
     * The inline table child's step-0 correlation: the one leaf that composes into the parent
     * statement carries it; a non-inline leaf reaching here is a delivery-fork bug surfaced
     * loudly.
     */
    private static no.sikt.graphitron.rewrite.model.ParentCorrelation inlineParentCorrelationOf(
            ChildField.TableTargetField ttf) {
        if (ttf instanceof ChildField.TableField tf) {
            return tf.parentCorrelation();
        }
        throw new IllegalStateException(
            "Graphitron generator bug (projection contribution): coordinate '"
            + ttf.qualifiedName() + "' (" + ttf.getClass().getSimpleName()
            + ") reached the inline multiset arm; the delivery fork above must route batched,"
            + " service and interface deliveries to their correlation-key arms first");
    }

    private static UnitRef mintNestedUnit(GraphitronSchema schema, ChildField.NestingField nf,
            String anchorTypeName,
            GeneratedUnits units, Map<UnitMethodRef, GlueCall> glueEnvByMethod, AddressCensus census,
            ServiceKeys serviceKeys) {
        var unit = units.nestingUnit(anchorTypeName, nf.returnType().returnTypeName());
        var contributions = collectContributions(
            schema, nf.nestedFields(), unit, anchorTypeName, units, glueEnvByMethod, census, serviceKeys, true);
        contributions.addAll(serviceKeys.contributions(anchorTypeName, nf.returnType().returnTypeName(),
            nf.returnType().table()));
        census.add(new ProjectionCommand.NestedUnit(unit, nf.returnType().table(), contributions),
            "nesting type '" + nf.returnType().returnTypeName() + "' under anchor '"
                + anchorTypeName + "'");
        return unit;
    }

    private static UnitRef mintPivotUnit(ChildField.PivotSpecField field,
            GeneratedUnits units, AddressCensus census) {
        var unit = units.pivotUnit(field.parentTypeName(), field.name());
        var pivot = field.pivot();
        var contributions = field.spec().slots().stream()
            // A slot's aggregate projects under its own fixed read name, not a result-key
            // alias, so the namespace axis does not reach it.
            .map(slot -> (Contribution) new Contribution.Project(slot.name(), List.of(
                new SelectTerm.Aggregate(pivot.value(), pivot.discriminator(),
                    pivot.tokenBySlot().get(slot.name()), slot.readName())),
                AliasOwner.shared(), AliasScope.rowOwner()))
            .toList();
        census.add(new ProjectionCommand.PivotUnit(unit, pivot.table(), contributions),
            "@pivot coordinate '" + field.parentTypeName() + "." + field.name() + "'");
        return unit;
    }

    // ------------------------------------------------------------------------------------------
    // Row facts
    // ------------------------------------------------------------------------------------------

    /**
     * The coordinate's condition glue call, resolved off the condition relation: the glue ref by
     * the naming scheme, the env-appending fork by the row's own answer (single-sourced; never
     * recomputed from filters here; the {@code dsl}-appending fork likewise). A filtered coordinate with no condition row is a relation
     * integrity failure: the condition producer's membership predicate covers every
     * SQL-generating field with filters.
     */
    private static GlueCall glueFor(String parentTypeName, String fieldName,
            List<WhereFilter> filters, GeneratedUnits units, Map<UnitMethodRef, GlueCall> glueEnvByMethod) {
        if (filters.isEmpty()) {
            return null;
        }
        var method = units.conditionMethod(parentTypeName, fieldName);
        GlueCall glue = glueEnvByMethod.get(method);
        if (glue == null) {
            throw new IllegalStateException(
                "filtered coordinate '" + parentTypeName + "." + fieldName + "' has no condition "
                + "row; the condition relation must cover every SQL-generating field with filters");
        }
        return glue;
    }

    /**
     * True when the emitted multiset arm serves runtime state off the canonical
     * {@code SelectedField}, clause for clause against the arm's emission: the runtime
     * {@code first} limit, filter bindings the glue extracts from the passed argument map (a
     * request-context binding is served by the appended env instead), and routine-hop
     * {@code Arg} bindings. An arm that merely carries arguments nothing reads stays unguarded,
     * so the occurrence guard cannot false-positive on divergence in arguments nothing consumes.
     */
    private static boolean readsSelectedFieldArguments(ChildField.TableTargetField tf) {
        boolean singleCardinality = tf.returnType().wrapper() instanceof FieldWrapper.Single;
        if (!singleCardinality && tf.pagination() != null && tf.pagination().first() != null) {
            return true;
        }
        if (tf.filters().stream()
                .flatMap(f -> f.callParams().stream())
                .anyMatch(p -> p.readSource() == no.sikt.graphitron.rewrite.model.CallParam.ReadSource.ARGUMENT_MAP)) {
            return true;
        }
        return tf.joinPath().stream().anyMatch(step ->
            step instanceof JoinStep.Hop hop
                && hop.target() instanceof TableExpr.RoutineCall rc
                && rc.routine().argBindings().stream()
                    .anyMatch(b -> b.source() instanceof ParamSource.Arg));
    }

    /**
     * The write/read alias membership guard, relocated from the retired switch emitter's
     * default arm: a {@link ResultKeyAliasedField} whose contribution lands no
     * result-key-aliased output would drop its {@code __rk_} alias from the SELECT while the
     * read side still derives it, so production fails loudly instead.
     */
    private static void requireAliasedWriteArm(ChildField field, Contribution contribution) {
        if (!(field instanceof ResultKeyAliasedField)) {
            return;
        }
        boolean aliased = switch (contribution) {
            case Contribution.Call call -> !(call.wrap() instanceof CallWrap.Splice);
            case Contribution.Project p -> p.terms().stream().anyMatch(t -> switch (t) {
                case SelectTerm.Column c -> c.alias() == TermAlias.BY_RESULT_KEY;
                case SelectTerm.ScalarSubselect ignored -> true;
                case SelectTerm.HelperCall ignored -> true;
                case SelectTerm.Aggregate ignored -> false;
            });
        };
        if (!aliased) {
            throw new IllegalStateException(
                "ResultKeyAliasedField '" + field.qualifiedName() + "' ("
                + field.getClass().getSimpleName() + ") minted no result-key-aliased projection "
                + "output; its reader derives a __rk_ alias the SELECT would not carry");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Required projection (interim slot; retires with the gated correlation arm)
    // ------------------------------------------------------------------------------------------

    /**
     * The correlation-key arm for a child whose fetcher reads {@code columns} off the parent
     * row by <em>base</em> name: an ordinary {@link Contribution.Project} of unaliased column
     * terms, gated on the field like every other contribution. Empty demand (a no-Sources
     * service delegation, a single-cardinality polymorphic field with only unbound
     * participants) mints nothing.
     *
     * <p>Tripwire first, unconditionally: a Record-sourced parent-row reader keys off the held
     * object, not a parent SELECT, so reaching a projection-unit walk at all is a generator
     * bug. Fail at production rather than at runtime with a null DataLoader key.
     */
    private static Optional<Contribution> correlationKeyArm(ChildField field,
            List<no.sikt.graphitron.model.jooq.ColumnRef> columns) {
        if (field.sourceShape() == no.sikt.graphitron.rewrite.model.SourceShape.Record) {
            throw new IllegalStateException(
                "Record-sourced field '" + field.name() + "' (" + field.getClass().getSimpleName()
                    + ") reached a table-context projection walk; its key / correlation"
                    + " columns are not parent-row columns and must not be projected");
        }
        if (columns.isEmpty()) {
            return Optional.empty();
        }
        // Correlation keys project under their base column name, an axis the result-key
        // namespace does not touch, whatever the field's own stamped verdict says.
        return Optional.of(new Contribution.Project(field.name(),
            columns.stream().distinct()
                .map(col -> (SelectTerm) new SelectTerm.Column(col, TermAlias.BY_COLUMN_IDENTITY))
                .toList(),
            AliasOwner.shared(), AliasScope.rowOwner()));
    }

    /**
     * {@code contribution}, or, where it is the key arm of a child connection the store loads under
     * {@code typeName}, the projection of the columns the load's lift reads its key off, in key order.
     */
    private static Contribution loadKey(no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads,
            String typeName, Contribution contribution) {
        return childLoads.loadFor(typeName, contribution.field())
            .<Contribution>map(load -> new Contribution.Project(contribution.field(),
                load.correlation().stream()
                    .map(c -> (SelectTerm) new SelectTerm.Column(c.key(), TermAlias.BY_COLUMN_IDENTITY))
                    .toList(),
                AliasOwner.shared(), AliasScope.rowOwner()))
            .orElse(contribution);
    }

    /**
     * The keys the {@code @service} fields under an object batch on, by the projection unit selecting
     * the parent row: the frames whose key is read off the parent row the unit selects, a row of the
     * table the declaring type binds or, under a nesting type, the row of the table it projects off.
     * A nesting type is projected once per table-bound type it is reached from, so a frame belongs to
     * the unit of its own occurrence's anchor, the type its coordinate starts at, and the declaring
     * type: a nesting type two parents share takes each parent's key into that parent's unit. A frame
     * whose key is read through a member of the parent's class reads no projected row and is not here.
     */
    private record ServiceKeys(Map<Unit, List<FrameQuery.Row>> byUnit) {

        /** A projection unit: the table-bound type anchoring it and the type whose fields it projects. */
        private record Unit(String anchorType, String declaringType) {}

        static ServiceKeys of(List<FrameQuery.Row> frames) {
            return new ServiceKeys(frames.stream()
                .filter(frame -> frame.parent().isPresent() && frame.accessor().isEmpty())
                .collect(Collectors.groupingBy(
                    frame -> new Unit(frame.coordinate().substring(0, frame.coordinate().indexOf('.')),
                        frame.declaringType()),
                    LinkedHashMap::new, Collectors.toList())));
        }

        /**
         * One projection of the parent's key columns per service {@code typeName} declares, for the
         * unit {@code anchorTypeName} anchors, selecting rows of {@code table}. A field reached along
         * two paths into one unit is projected once. A frame whose parent is a row of another table
         * names a key that unit cannot select, which the store should have refused.
         */
        List<Contribution> contributions(String anchorTypeName, String typeName,
                no.sikt.graphitron.model.jooq.TableRef table) {
            var out = new ArrayList<Contribution>();
            var projected = new java.util.HashSet<String>();
            for (var frame : byUnit.getOrDefault(new Unit(anchorTypeName, typeName), List.of())) {
                var parent = frame.parent().get();
                String fieldName = frame.coordinate().substring(frame.coordinate().lastIndexOf('.') + 1);
                if (!parent.constantsClassName().equals(table.constantsClassName())
                        || !parent.javaFieldName().equals(table.javaFieldName())) {
                    throw new IllegalStateException("Graphitron generator bug: @service " + frame.coordinate()
                        + " batches on a key of " + parent.sqlName() + ", but " + typeName + "'s projection"
                        + " selects rows of " + table.tableName() + ": the store accepted the graph, so it"
                        + " should have refused this");
                }
                if (parent.key().isEmpty() || !projected.add(fieldName)) {
                    continue;
                }
                out.add(new Contribution.Project(fieldName,
                    parent.key().stream()
                        .map(key -> (SelectTerm) new SelectTerm.Column(key.columnRef(), TermAlias.BY_COLUMN_IDENTITY))
                        .toList(),
                    AliasOwner.shared(), AliasScope.rowOwner()));
            }
            return out;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Address census
    // ------------------------------------------------------------------------------------------

    /**
     * Registers rows under {@link UnitRef#foldedAddress()}. A key hit with an identical row is
     * legitimate reuse (the same {@code (anchor, nesting type)} reached through two fields);
     * a key hit with a diverging row is an address collision, which the validator mirror
     * ({@link #addressCollisions}) rejects with a located error before production normally runs,
     * so this throw is the producer-side backstop.
     */
    private static final class AddressCensus {
        private final LinkedHashMap<String, ProjectionCommand> byFoldedAddress = new LinkedHashMap<>();
        private final LinkedHashMap<String, String> originByFoldedAddress = new LinkedHashMap<>();

        void add(ProjectionCommand row, String origin) {
            var key = row.unit().foldedAddress();
            var existing = byFoldedAddress.putIfAbsent(key, row);
            if (existing == null) {
                originByFoldedAddress.put(key, origin);
                return;
            }
            if (!existing.equals(row)) {
                throw new IllegalStateException(
                    "projection unit address '" + row.unit().fqcn() + "' minted twice with "
                    + "diverging rows: " + originByFoldedAddress.get(key) + " and " + origin
                    + "; the validator's projection-unit address census must reject this before "
                    + "production");
            }
        }

        List<ProjectionCommand> rows() {
            return List.copyOf(byFoldedAddress.values());
        }
    }

    /**
     * The validator's mirror of the producer's address census: every projection-unit simple
     * name the schema mints (anchor type names, {@code <Anchor><Nested>} pairs,
     * {@code <Parent><Field>} pivot coordinates), grouped by {@link UnitRef#foldedStem()}, with the
     * groups that collide across <em>distinct origins</em> returned for rejection. Reuse of one
     * origin (the same pair reached through two fields) is not a collision.
     *
     * <p>The stem grain rather than {@link UnitRef#foldedAddress()} because this mirror runs over a
     * schema alone and has no output package to key an address on: it mints against a placeholder
     * package, so a folded address here would carry that placeholder into the key an author reads.
     */
    public static List<AddressCollision> addressCollisions(GraphitronSchema schema) {
        var units = new GeneratedUnits("");
        var origins = new LinkedHashMap<String, LinkedHashMap<String, SourceLocation>>();
        for (var typeName : schema.types().keySet().stream().sorted().toList()) {
            var type = schema.type(typeName);
            if (!(type instanceof GraphitronType.TableType || type instanceof GraphitronType.NodeType)) {
                continue;
            }
            record(origins, units.typeClass(typeName),
                "type '" + typeName + "'", type.location());
            walkAddresses(schema.fieldsOf(typeName), typeName, units, origins);
        }
        return origins.entrySet().stream()
            .filter(e -> e.getValue().size() > 1)
            .map(e -> new AddressCollision(
                byFoldedName(origins, e.getKey()),
                e.getValue().entrySet().stream()
                    .map(o -> new AddressOrigin(o.getKey(), o.getValue()))
                    .toList()))
            .toList();
    }

    private static String byFoldedName(
            LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins, String foldedKey) {
        // Representative simple name for the message: recover it from the first origin
        // description being keyed under the folded name; the fold itself is the identity that
        // matters (case-insensitive filesystems).
        return foldedKey;
    }

    private static void walkAddresses(List<? extends GraphitronField> fields, String anchorTypeName,
            GeneratedUnits units, LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins) {
        for (var f : fields) {
            switch (f) {
                case ChildField.NestingField nf -> {
                    record(origins, units.nestingUnit(anchorTypeName, nf.returnType().returnTypeName()),
                        "nesting type '" + nf.returnType().returnTypeName() + "' under anchor '"
                            + anchorTypeName + "'", nf.location());
                    walkAddresses(nf.nestedFields(), anchorTypeName, units, origins);
                }
                case ChildField.PivotSpecField pf ->
                    record(origins, units.pivotUnit(pf.parentTypeName(), pf.name()),
                        "@pivot coordinate '" + pf.parentTypeName() + "." + pf.name() + "'", pf.location());
                default -> { }
            }
        }
    }

    private static void record(LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins,
            UnitRef unit, String origin, SourceLocation location) {
        origins.computeIfAbsent(unit.foldedStem(), k -> new LinkedHashMap<>())
            .putIfAbsent(origin, location);
    }

    /** One case-folded projection-unit address minted from more than one distinct origin. */
    public record AddressCollision(String foldedSimpleName, List<AddressOrigin> origins) {}

    /** One origin of a colliding address: what minted it, and where it was authored. */
    public record AddressOrigin(String description, SourceLocation location) {}

    // ------------------------------------------------------------------------------------------
    // Sibling projection census
    // ------------------------------------------------------------------------------------------

    /**
     * The shared-alias agreement census: every result-key alias two single-table participants of
     * one discriminated interface can contribute to the same fold, where the alias is the
     * <em>same</em> string in both arms, must resolve to one projection. The fold accumulates the
     * participants' select terms into a set that dedupes aliased terms by their alias alone, so
     * two identical aliases over different SQL collapse to whichever landed first and the losing
     * participant's rows read the winner's column.
     *
     * <p>Two populations reach that shape, and the alias qualifier closes neither of them:
     * <ul>
     *   <li>a name the interface declares, whose alias every arm qualifies by the interface
     *       precisely so the agreeing case collapses to one term (an interface field resolved over
     *       divergent paths per participant is the disagreeing case);</li>
     *   <li>a name a <em>spliced</em> nesting unit contributes, which keeps the bare alias because
     *       the nesting type is not a participant: graphql-java registers one fetcher per
     *       coordinate and one nesting type may sit under several anchors, so an anchor-dependent
     *       alias would have no single read to agree with.</li>
     * </ul>
     * Participant-local names need no entry here: their alias carries the declaring participant's
     * own type name, so two of them are distinct terms by construction.
     *
     * <p>The verdict is a deferral, not an author error. Two participants resolving one name over
     * divergent paths is a legal, meaningful schema that per-participant qualification of every
     * arm would support; the rejection says the generator does not emit it yet, and retires
     * cleanly if that route is ever built.
     */
    public static List<SiblingProjectionConflict> siblingProjectionConflicts(GraphitronSchema schema) {
        var conflicts = new ArrayList<SiblingProjectionConflict>();
        for (var typeName : schema.types().keySet().stream().sorted().toList()) {
            if (!(schema.type(typeName) instanceof GraphitronType.TableInterfaceType iface)) {
                continue;
            }
            // One map per alias namespace: an interface-qualified alias and a bare spliced alias
            // are different strings, so a name in both populations is not a collision.
            var interfaceOwned = new LinkedHashMap<String, ProjectionClaim>();
            var spliced = new LinkedHashMap<String, ProjectionClaim>();
            for (var participant : iface.participants()) {
                if (!(participant instanceof no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound tb)) {
                    continue;
                }
                for (var field : schema.fieldsOf(tb.typeName())) {
                    if (!(field instanceof ChildField cf)) {
                        continue;
                    }
                    if (cf instanceof ResultKeyAliasedField rk
                            && rk.aliasOwner() instanceof AliasOwner.QualifiedBy owner
                            && owner.owner().equals(iface.name())) {
                        claim(conflicts, interfaceOwned, iface.name(), cf.name(), cf, tb.typeName(),
                            "declared on interface '" + iface.name() + "'");
                    }
                    if (cf instanceof ChildField.NestingField nf) {
                        collectSplicedClaims(conflicts, spliced, iface.name(), tb.typeName(), nf,
                            ReservedAliases.resultKeyPathSegment(nf.name()));
                    }
                }
            }
        }
        return List.copyOf(conflicts);
    }

    /**
     * Walks one spliced nesting subtree, claiming every result-key alias its units contribute.
     * Recurses through further nesting fields, because a splice chain lands every level's terms in
     * the same enclosing field set and therefore in the fold's one namespace.
     *
     * <p>A spliced alias is path-qualified by the result keys of its splice chain
     * ({@link no.sikt.graphitron.rewrite.model.AliasScope.Spliced}), so the claim key is that
     * chain of nesting field names plus the leaf name: the composed alias at the default
     * (unaliased) result keys. A client alias on a participant's nesting field cannot make two
     * participants compose one alias over divergent SQL behind this census's back, because the
     * fold keeps every nesting field's occurrences whole across participants
     * ({@link no.sikt.graphitron.command.LaunchSource.DiscriminatedTable.SelectionRestriction}), so
     * two different nesting fields under one client key meet in one arm and are rejected at
     * runtime. Narrowing that exemption means revisiting this key in the same change.
     */
    private static void collectSplicedClaims(List<SiblingProjectionConflict> conflicts,
            LinkedHashMap<String, ProjectionClaim> claims, String interfaceName,
            String participantTypeName, ChildField.NestingField nesting, String chain) {
        for (var nested : nesting.nestedFields()) {
            if (!(nested instanceof ChildField cf)) {
                continue;
            }
            if (cf instanceof ResultKeyAliasedField) {
                claim(conflicts, claims, interfaceName, chain + cf.name(), cf, participantTypeName,
                    "reached through nesting type '" + nesting.returnType().returnTypeName() + "'");
            }
            if (cf instanceof ChildField.NestingField deeper) {
                collectSplicedClaims(conflicts, claims, interfaceName, participantTypeName, deeper,
                    chain + ReservedAliases.resultKeyPathSegment(deeper.name()));
            }
        }
    }

    /**
     * Records one participant's claim on an alias key, reporting a conflict when a sibling already
     * claimed it with a different projection. First claim wins the report's first slot, matching
     * the fold's own first-wins collapse, so the message names the surviving projection first.
     */
    private static void claim(List<SiblingProjectionConflict> conflicts,
            LinkedHashMap<String, ProjectionClaim> claims, String interfaceName, String key,
            ChildField field, String participantTypeName, String origin) {
        var incoming = new ProjectionClaim(participantTypeName, origin,
            projectionIdentity(field), field.location());
        var existing = claims.putIfAbsent(key, incoming);
        if (existing == null || existing.typeName().equals(participantTypeName)) {
            return;
        }
        if (existing.identity().equals(incoming.identity())) {
            return;
        }
        conflicts.add(new SiblingProjectionConflict(interfaceName, key, origin,
            existing.typeName(), existing.location(), participantTypeName, incoming.location()));
    }

    /**
     * What makes two same-named projections the same projection: the terms that decide the emitted
     * SQL, per alias-minting family. Deliberately not record equality, which would compare the
     * declaring type name and always disagree; deliberately not a reflective component walk, which
     * would make the identity implicit. The {@code default} arm is the membership guard the
     * {@link ResultKeyAliasedField} marker's other consumers carry: a new alias-minting family
     * fails loudly here until it declares what agreement means for it.
     *
     * <p>{@code Arrays.asList} rather than {@code List.of}: the optional slots (a coordinate with
     * no pagination window, a hop-less carrier's absent parent correlation) are legitimately null.
     */
    private static List<Object> projectionIdentity(ChildField field) {
        return switch (field) {
            case ChildField.ColumnBackedReferenceField crf -> java.util.Arrays.asList(
                crf.columns(), crf.joinPath(), crf.compaction(), crf.parentCorrelation());
            case ChildField.TableField tf -> java.util.Arrays.asList(
                tf.returnType(), tf.joinPath(), tf.filters(), tf.orderBy(), tf.pagination(),
                tf.lookup(), tf.parentCorrelation());
            case ChildField.ComputedField cmp -> java.util.Arrays.asList(
                cmp.returnType(), cmp.joinPath(), cmp.method());
            case ChildField.PivotField pf -> java.util.Arrays.asList(pf.pivot(), pf.spec());
            default -> throw new IllegalStateException(
                "ResultKeyAliasedField '" + field.qualifiedName() + "' ("
                + field.getClass().getSimpleName() + ") has no projection identity; declare what "
                + "two same-named instances agreeing means for it, or drop the "
                + "ResultKeyAliasedField marker");
        };
    }

    /** One participant's claim on an alias key: who claimed it, over what, and from where. */
    private record ProjectionClaim(String typeName, String origin, List<Object> identity,
            SourceLocation location) {}

    /**
     * Two single-table participants of one discriminated interface contributing different
     * projections under the same result-key alias. {@code origin} says which population the alias
     * came from (the interface's own declaration, or a spliced nesting type), which is what tells
     * the author where to look.
     */
    public record SiblingProjectionConflict(String interfaceName, String fieldName, String origin,
            String firstTypeName, SourceLocation firstLocation,
            String secondTypeName, SourceLocation secondLocation) {}
}
