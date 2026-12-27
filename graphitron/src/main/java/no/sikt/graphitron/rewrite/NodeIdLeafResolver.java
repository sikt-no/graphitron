package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLDirectiveContainer;
import graphql.schema.GraphQLObjectType;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.HelperRef;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.On;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.rewrite.BuildContext.ARG_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_PATH;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_TYPE;
import static no.sikt.graphitron.rewrite.BuildContext.ARG_TYPE_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_NODE_ID;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_REFERENCE;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_REFERENCE_FOR;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_TABLE;
import static no.sikt.graphitron.rewrite.BuildContext.argString;
import no.sikt.graphitron.model.jooq.JooqCatalog;

/**
 * Resolves the {@code @nodeId} leaf shape against a containing table. Sibling to
 * {@link InputFieldResolver} / {@link LookupMappingResolver} / {@link ConditionResolver} /
 * {@link OrderByResolver} et al.
 *
 * <p>Two semantically distinct shapes fall out of {@code @nodeId(typeName: T)} (or bare
 * {@code @nodeId}, where {@code T} is inferred from the unique {@code @table}-annotated object
 * type backing the containing table):
 *
 * <ul>
 *   <li><b>Same-table</b>: {@code T.table()} equals the containing table <em>and no
 *       {@code @reference} is present</em>. The argument supplies encoded ids of the containing
 *       table's own rows. This is a <em>lookup by definition</em>: cardinality is bounded by the
 *       input list, ordering reflects input membership, and there is no result set to seek
 *       through.</li>
 *   <li><b>FK-target</b>: {@code T.table()} is reachable from the containing table via a single
 *       foreign key (auto-discovered or pinned with {@code @reference(path:)}). The argument
 *       supplies encoded ids of a related table; the predicate is "row's FK column ∈ decoded
 *       keys". This is a <em>filter</em>. A <em>self-FK</em> ({@code T.table()} equals the
 *       containing table but an explicit {@code @reference} names a same-table foreign key) is a
 *       FK-target too: the decoded keys land on the self-FK's child columns, never the
 *       row's own identity. The {@code @reference} is what disambiguates own-identity from
 *       self-reference; absent it, the same-table case is own-PK identity above.</li>
 * </ul>
 *
 * <p>The same shape distinction explains the directive composition table:
 * {@code @asConnection} composes with FK-target (filter narrows; seek paginates within the
 * filtered set) but is incoherent with same-table (the result cardinality is bounded by the
 * input list, not paginatable). The validator rejection in {@link FieldBuilder} consumes the
 * resolver's {@code Resolved.SameTable} to flag that combination at validate time.
 *
 * <p>Two callers consume this resolver: {@link BuildContext#classifyInputField} (for input-field
 * {@code [ID!] @nodeId} leaves on {@code @table}-input arguments) and
 * {@link FieldBuilder#classifyArgument} (for top-level argument-level {@code @nodeId} leaves of
 * either arity). The resolver itself is arity-agnostic; callers wrap the result into the
 * appropriate carrier ({@link no.sikt.graphitron.rewrite.model.InputField.ColumnBackedField} /
 * {@link no.sikt.graphitron.rewrite.model.InputField.ColumnBackedReferenceField} on the
 * input-field side; {@link ArgumentRef.ScalarArg.ColumnBackedArg} /
 * {@link ArgumentRef.ScalarArg.ColumnBackedReferenceArg} on the argument side, plus
 * {@link no.sikt.graphitron.rewrite.model.InputField.ConditionOwnedField} /
 * {@link ArgumentRef.ScalarArg.ConditionOwnedArg} for the author-owned arm).
 *
 * <p>The resolver knows <em>which</em> participant it is standing on and not the participant
 * <em>set</em>. The identity is what lets it pick that participant's {@code @referenceFor} route and
 * name a remedy that works at a per-participant coordinate; every question about the set (do the
 * branches agree on a node type, do they agree on who owns the predicate) stays in
 * {@code FieldBuilder}, which is the only site holding every branch's answer at once.
 *
 * <p>The failure mode is the caller's to pick, and the resolver takes no view: it resolves one leaf
 * against one containing table and never sees the participant set the choice depends on. Almost
 * every caller picks {@link CallSiteExtraction.NodeIdDecodeKeys.ThrowOnMismatch}, so a malformed or
 * wrong-type id fails the field; the implicit arm in {@code FieldBuilder.classifyArgument} (no
 * {@code @nodeId} declared) does too, covering synthesised lookup-key paths where a wrong-type id is
 * a contract violation rather than a filter miss. The exception is a {@code @nodeId} argument on a
 * multitable polymorphic root whose participants resolve <em>different</em> node types for it: there
 * this resolver runs once per participant, each against that participant's own table, and the
 * per-branch answers are what diverge. Those branches take
 * {@link CallSiteExtraction.NodeIdDecodeKeys.PruneOnMismatch} so each matches only its own ids, and
 * the field keeps the client error at field granularity through a generated guard. The divergence
 * itself is computed in {@code FieldBuilder} over the classified participant set, which is the only
 * site that can see it.
 *
 * <p>Condition resolution is intentionally not owned by this resolver: caller-shape state
 * differs (input-field uses {@link BuildContext#buildInputFieldCondition}; argument uses
 * {@link ConditionResolver#resolveArg}), so callers wire {@code @condition} themselves and the
 * resolver returns only the decode-and-projection-shaped result.
 */
final class NodeIdLeafResolver {

    /**
     * Load-bearing token in the non-FK-step rejection text. Tests anchor on this constant.
     */
    static final String CONDITION_STEP_MARKER = "must be a foreign key";

    /**
     * Outcome of {@link #resolve}. Four terminal arms; callers exhaustively switch.
     */
    sealed interface Resolved {
        /**
         * Same-table arm: {@code @nodeId(typeName: T)} where {@code T} backs the containing table.
         * Carriers wrap with {@code isLookupKey: true} on the argument side; on the input-field
         * side this folds onto column-shaped successors.
         *
         * <p>The {@code decodeMethod} is exposed directly rather than wrapped in an extraction arm,
         * which is what lets the caller pick the failure mode: {@code ThrowOnMismatch} everywhere a
         * wrong-type id is a mistake (the {@code @lookupKey} contract included), and
         * {@code PruneOnMismatch} on the one shape where it means "another branch owns this id".
         *
         * @param refTypeName  the resolved (or inferred) GraphQL type name of {@code T}
         * @param decodeMethod {@code decode<TypeName>} helper of the target: a node type's own, or
         *                     one minted from catalog node metadata for a {@code @table} type
         * @param keyColumns   {@code T}'s key columns (PK or {@code @node(keyColumns:)})
         */
        record SameTable(
                String refTypeName,
                HelperRef.Decode decodeMethod,
                List<ColumnRef> keyColumns)
            implements Resolved {}

        /**
         * FK-target arm: {@code @nodeId(typeName: T)} where {@code T.table()} is reachable from
         * the containing table via a single foreign key. The predicate filters rows using the FK
         * reachable through {@code joinPath}; decoded keys feed the
         * {@code In} / {@code RowIn} / {@code Eq} / {@code RowEq} body params.
         *
         * <p>Sealed into two arms on one question: does every position of {@code T}'s key land on a
         * column of the field's own table? Both arms are emittable on the read side; they differ in
         * which table the predicate binds, which the consuming carriers record as a
         * {@link no.sikt.graphitron.rewrite.model.FilterBinding}:
         *
         * <ul>
         *   <li>{@link DirectFk}: every position landed, so the decoded keys are a tuple on the
         *       field's own table and the predicate binds locally with no JOIN
         *       ({@code FilterBinding.Local}).</li>
         *   <li>{@link TranslatedFk}: at least one position did not, so no tuple on the field's own
         *       table holds the decoded value and the predicate binds {@code keyColumns} on
         *       {@code T.table()} inside a correlated {@code EXISTS}
         *       ({@code FilterBinding.Remote}).</li>
         * </ul>
         *
         * <p>Landing is per position and by column name, which is what makes the arm choice one fact
         * rather than two. A hop arriving on a column the next hop does not depart from carries
         * nothing further, and a key column nothing arrived at simply has no landing: there is no
         * separate translation test, and no separate permutation step either, a foreign key declared
         * in a different column order from {@code @node(keyColumns:)} landing each column at the
         * position the key states. The fact model states the same reduction over a per-position local
         * column that is null exactly where a position did not land.
         */
        sealed interface FkTarget extends Resolved {
            String refTypeName();
            TableRef targetTable();
            HelperRef.Decode decodeMethod();
            List<ColumnRef> keyColumns();
            List<JoinStep> joinPath();

            /**
             * Local-binding arm: every position of {@code T}'s key landed on a column of the field's
             * own containing table. The body emitter binds decoded keys directly against
             * {@code liftedSourceColumns}, those landings in key order.
             *
             * <p>Chain length is a classifier-time concept only. A single hop lands the key on the
             * hop's own departing columns; a chain lands it on the departing columns of its first
             * hop, each carried forward hop by hop. Either way the tuple lives on the parent's own
             * table and the predicate is "row's column tuple ∈ decoded keys".
             *
             * <p>{@code fkSourceColumns} always carries the first hop's full source-side tuple;
             * readers should prefer {@code liftedSourceColumns}. For a single hop whose key covers
             * the whole pairing the two are equal.
             *
             * @param refTypeName          the resolved (or inferred) GraphQL type name of {@code T}
             * @param targetTable          resolved {@link TableRef} for {@code T.table()}
             * @param decodeMethod         {@code decode<TypeName>} helper of the target: a node type's own, or
             *                             one minted from catalog node metadata for a {@code @table} type
             * @param keyColumns           {@code T}'s key columns
             * @param fkSourceColumns      first hop's source-side columns (legacy slot)
             * @param liftedSourceColumns  where each key position landed, on the parent's own table,
             *                             in {@code keyColumns} order
             * @param joinPath             FK path from the containing table to {@code T.table()}
             * @param selfReference        {@code true} when {@code T.table()} equals the containing
             *                             table (a self-FK): the lifted columns point at a sibling
             *                             row, never the row's own identity, so the carrier is
             *                             routed wholly to the UPDATE SET partition. A cross-table
             *                             FK ({@code false}) partitions by key membership. Decided
             *                             here, the single site that discriminates same-table from
             *                             cross-table.
             */
            record DirectFk(
                    String refTypeName,
                    TableRef targetTable,
                    HelperRef.Decode decodeMethod,
                    List<ColumnRef> keyColumns,
                    List<ColumnRef> fkSourceColumns,
                    List<ColumnRef> liftedSourceColumns,
                    List<JoinStep> joinPath,
                    boolean selfReference)
                implements FkTarget {}

            /**
             * Remote-binding arm: at least one position of {@code T}'s key landed on no column of
             * the field's own table, so SQL has nothing local to compare a decoded key against.
             * Read-side carriers take a {@code FilterBinding.Remote} and lower to the correlated
             * {@code EXISTS} a joined {@code @reference} filter already uses; no own-table tuple
             * exists, which is why the write and {@code @lookupKey} rails refuse the shape at their
             * own gates.
             *
             * <p>The commonest cause is a foreign key referencing something other than the node's
             * key, a child_ref pointing at parent.alt_key while the node key is parent.pk_id, and
             * that is where the arm's name comes from. Its precondition is the absent landing, not
             * the present translation, so a chain reaching here is this arm's too.
             *
             * <p>Carries no {@code liftedSourceColumns} and no {@code selfReference}: there is
             * nothing to lift, and the self-FK fact only routes write-side partitions.
             *
             * @param refTypeName  the resolved (or inferred) GraphQL type name of {@code T}
             * @param targetTable  resolved {@link TableRef} for {@code T.table()}
             * @param decodeMethod {@code decode<TypeName>} helper of the target: a node type's own, or
             *                     one minted from catalog node metadata for a {@code @table} type
             * @param keyColumns   {@code T}'s key columns
             * @param joinPath     the FK path from the containing table to {@code T.table()}
             */
            record TranslatedFk(
                    String refTypeName,
                    TableRef targetTable,
                    HelperRef.Decode decodeMethod,
                    List<ColumnRef> keyColumns,
                    List<JoinStep> joinPath)
                implements FkTarget {}
        }

        /**
         * Author-owned-predicate arm: no route from the containing table to {@code T.table()}
         * resolved, and the leaf's own {@code @condition(override: true)} has taken responsibility
         * for the whole {@code WHERE} contribution. The generator emits no implicit predicate; the
         * authored method receives the resolving table (each branch's own alias on a multitable
         * consumer) plus the leaf's <em>decoded</em> key.
         *
         * <p>The decode is the generator's on this arm as on every other, which is why the arm
         * carries the same {@code decodeMethod} its routed siblings do. What the author owns is the
         * predicate, not the wire format: the leaf's node type is settled before the route is
         * attempted, so the key that reaches the method is typed by that type's key columns and a
         * malformed or wrong-type id fails the request before the method runs. Carrying the helper
         * here is also what makes {@code FieldBuilder}'s decode-target read total over this seal, so
         * an all-author-owned leaf whose participants infer different node types votes in the
         * divergence verdict instead of passing unexamined.
         *
         * <p>Produced here rather than at the two consumers so one predicate is evaluated once over
         * one pre-resolved value: a consumer cannot silently omit the ownership question, and the two
         * cannot answer it differently. {@code override: false} plus the same unresolvable route
         * stays {@link Rejected}, mirroring the column-miss arm's boundary pair, and so does a route
         * the author <em>stated</em> and got wrong: naming a foreign key asks the build to check it.
         *
         * @param refTypeName    the resolved (or inferred) GraphQL type name of {@code T}
         * @param decodeMethod   {@code decode<TypeName>} helper of the target: a node type's own, or
         *                       one minted from catalog node metadata for a {@code @table} type, the
         *                       same reference the routed arms carry
         * @param unresolvedPath the route refusal the ownership supersedes, kept so a caller that
         *                       finds the ownership inadmissible (the mixed-contract enforcer) can
         *                       say why the route did not resolve rather than only that it did not
         */
        record AuthorOwnedPredicate(String refTypeName, HelperRef.Decode decodeMethod,
                                    Rejection unresolvedPath) implements Resolved {}

        /**
         * Rejected: the leaf cannot be classified as either shape. Carries a single fully
         * formatted message ready for the caller's accumulating errors list or
         * {@code Unresolved} / {@code UnclassifiedArg} carrier.
         */
        record Rejected(Rejection rejection) implements Resolved {
            public String message() { return rejection.message(); }
        }
    }

    private final BuildContext ctx;

    NodeIdLeafResolver(BuildContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Resolves a {@code @nodeId}-decorated leaf against {@code containingTable}. The caller
     * has already verified the leaf's GraphQL type unwraps to {@code ID} and the leaf carries
     * {@code @nodeId}; the resolver does not check those preconditions.
     *
     * <p>{@code leafName} is the GraphQL field-/argument-name; surfaces only in error messages.
     *
     * <p>{@code participant} is the participant of a multi-table interface / union the consuming
     * field is standing on, or {@code null} at a single-table coordinate. It selects the
     * {@code @referenceFor} route for that participant.
     *
     * <p>{@code authorOwnedPredicate} is the leaf's own {@code @condition(override: true)}, read by
     * the caller off the directive rather than off a built condition (condition resolution stays the
     * caller's, per this class's note above). It turns an unresolvable route from a rejection into
     * {@link Resolved.AuthorOwnedPredicate}: the author has taken the predicate, so the generator
     * owes no route.
     */
    Resolved resolve(GraphQLDirectiveContainer leaf, String leafName, TableRef containingTable,
                     ParticipantRef.TableBound participant, boolean authorOwnedPredicate) {
        var typeNameInference = inferTypeName(leaf, containingTable);
        if (typeNameInference.error() != null) {
            return new Resolved.Rejected(Rejection.structural(typeNameInference.error()));
        }
        var onTable = memberOnTable(typeNameInference.typeName(), containingTable);
        if (onTable.isEmpty()) {
            // Temporary, until the walk is gone: an interface or union with no member on this table
            // stands for the first member, by name, whose route from it resolves, the condition the
            // store renders comparing each member over its own key. One with none the store either
            // refuses or answers empty on, which the walk reads as its first member's route.
            Resolved first = null;
            for (var member : members(typeNameInference.typeName())) {
                var each = resolveAs(member, leaf, leafName, containingTable, participant, authorOwnedPredicate);
                if (!(each instanceof Resolved.Rejected)) return each;
                if (first == null) first = each;
            }
            if (first != null) return first;
        }
        return resolveAs(onTable.orElse(typeNameInference.typeName()), leaf, leafName, containingTable,
            participant, authorOwnedPredicate);
    }

    /** {@link #resolve} with the node type settled as {@code refTypeName}. */
    private Resolved resolveAs(String refTypeName, GraphQLDirectiveContainer leaf, String leafName,
                               TableRef containingTable, ParticipantRef.TableBound participant,
                               boolean authorOwnedPredicate) {
        if (!(ctx.schema.getType(refTypeName) instanceof GraphQLObjectType targetObj
                && targetObj.hasAppliedDirective(DIR_TABLE))) {
            // A name no type carries, or a type no table stands for, is NODE_ID_TYPE_NAME_NOT_NODE;
            // an interface or union with no member alone on this table is deferred by the store as
            // NODE_ID_CONTAINER_NOT_AT_A_SLOT. The store's container rule is silent on an
            // @externalField field, so the walk still meets an interface or union there and refuses
            // it itself.
            return new Resolved.Rejected(Rejection.structural("@nodeId(typeName: '" + refTypeName
                + "') at '" + leafName + "' names no @table object type"));
        }
        String targetTableName = argString(targetObj, DIR_TABLE, ARG_NAME)
            .orElse(refTypeName.toLowerCase());

        var targetKeys = ctx.resolveTargetKeys(targetObj, refTypeName, targetTableName);
        if (!(targetKeys instanceof BuildContext.TargetKeys.Resolved keys)) {
            // A target that is no node is NODE_ID_TYPE_NAME_NOT_NODE (or, over a table publishing
            // node metadata, NODE_ID_TYPE_NAME_UNDECLARED_STUB); one carrying @node that did not
            // classify carries its own defect.
            throw new IllegalStateException(((BuildContext.TargetKeys.Rejected) targetKeys).message()
                + " The store refuses this before the walk reads it.");
        }
        // jOOQ's typed Record/Row tops out at arity 22 (Record22 / Row22). A NodeType with more
        // than 22 key columns cannot be expressed as a typed Record<N>, so the decode helper's
        // return type and any composite-key consumer (BodyParam.RowEq / RowIn) would not compile.
        // Reject at classification time, mirroring GraphitronSchemaValidator's
        // validateChildMultiTableParentPk > 21 cap on parent-PK + idx (this case has no idx
        // widen, so the threshold is > 22).
        if (keys.keyColumns().size() > 22) {
            return new Resolved.Rejected(Rejection.structural(
                "@nodeId(typeName: '" + refTypeName + "') on leaf '" + leafName
                + "': NodeType has " + keys.keyColumns().size() + " key columns, exceeding"
                + " jOOQ's typed Row22 cap. Reduce key arity or expose components as separate"
                + " scalar arguments."));
        }
        // Resolve the target TableRef ahead of every arm:
        // resolveFkJoinPath's parsePath call passes ref and name together, letting the
        // terminal-target verdict compare jOOQ table-class identity rather than the
        // schema-qualified @table echo. An unresolvable @table is UnclassifiedType upstream and
        // never reaches this leaf.
        var targetTableResolution = ctx.catalog.findTable(targetTableName);
        if (!(targetTableResolution instanceof JooqCatalog.TableResolution.Resolved targetTableResolved)) {
            return new Resolved.Rejected(ctx.unknownTableRejection(targetTableResolution, targetTableName));
        }
        TableRef targetTable = targetTableResolved.entry().toTableRef(targetTableName);
        // A node type carries its own helper, resolvable or not.
        HelperRef.Decode decodeMethod;
        switch (keys) {
            case BuildContext.TargetKeys.OfNode ofNode -> decodeMethod = ofNode.node().decodeMethod();
        }

        // The route is chosen before the same-table short-circuit because the short-circuit's own
        // condition is "no route was stated". A leaf-local contradiction (@reference alongside
        // @referenceFor, a repeated participant) is a malformed leaf rather than a missing route, so
        // it rejects here and stays a rejection under @condition(override: true): no authored method
        // makes a contradictory pair of directives mean something.
        var route = selectRoute(leaf, leafName, participant);
        if (route instanceof Route.Refused refusedRoute) {
            return new Resolved.Rejected(refusedRoute.rejection());
        }

        // Same-table short-circuit (own-PK identity) only when no route is stated for this
        // coordinate. A stated route on a same-table @nodeId names a self-FK: "this field points at
        // a *different* row of the same table". Falling through to resolveFkJoinPath resolves that
        // self-FK; the path parse orients it with selfRefFkOnSource=true, so liftedSourceColumns
        // become the self-FK's child columns on the row's own table, the same DirectFk data shape a
        // cross-table FK carries. Reading the chosen route rather than the directive's presence is
        // what makes a @referenceFor naming *another* participant inert here too: it states no route
        // at this coordinate, so this participant keeps its own identity reading.
        if (containingTable.sameTable(targetTableName) && route instanceof Route.AutoDiscover) {
            return new Resolved.SameTable(refTypeName, decodeMethod, keys.keyColumns());
        }

        var walk = resolveFkJoinPath(route, leaf, leafName, containingTable, targetTableName,
            targetTable, keys.keyColumns());
        if (walk instanceof PathResolution.Refused refused) {
            // The author-owned escape sits exactly here: after the leaf's own shape is settled (the
            // node type exists, is a node, and its key fits a typed Row) and only the route from this
            // table to it is missing. A malformed leaf stays a rejection under override too, because
            // no authored method makes @nodeId(typeName: "Nope") mean anything.
            //
            // And only an *undiscovered* route escapes, never a stated one that failed to resolve.
            // An author who names a foreign key has asked the build to check it, and a stale route
            // left behind by a migration to override would otherwise pass silently; the shape also
            // fails today, so refusing it keeps the change monotone.
            return authorOwnedPredicate && route instanceof Route.AutoDiscover
                ? new Resolved.AuthorOwnedPredicate(refTypeName, decodeMethod, refused.rejection())
                : new Resolved.Rejected(refused.rejection());
        }
        var walked = (PathResolution.Walked) walk;
        var firstHop = pairs(walked.path().get(0));
        // The arm choice, and the whole of it: every key position landing on a column of the row's
        // own table is a local tuple predicate, any position landing nowhere is a correlated EXISTS
        // on the node type's own table. Landing is computed once, per position, by landKeyColumns;
        // nothing here re-asks whether a hop translated a column or whether the terminal key's
        // referenced columns are the node key, those being two spellings of this one count.
        if (walked.landings().stream().allMatch(l -> l.localColumn().isPresent())) {
            List<ColumnRef> local = walked.landings().stream()
                .map(l -> l.localColumn().orElseThrow())
                .toList();
            // Self-FK: T.table() equals the containing table, reached here only because an explicit
            // @reference was present (the no-@reference same-table case short-circuited to SameTable
            // above). The lifted columns are the self-FK's child columns on the row's own table,
            // a pointer to a sibling, never the row's identity. The UPDATE SET-partition routing
            // reads this off the carrier.
            boolean selfReference = containingTable.sameTable(targetTableName);
            return new Resolved.FkTarget.DirectFk(
                refTypeName, targetTable, decodeMethod, keys.keyColumns(),
                firstHop.sourceSideColumns(), local, walked.path(), selfReference);
        }
        return new Resolved.FkTarget.TranslatedFk(
            refTypeName, targetTable, decodeMethod, keys.keyColumns(), walked.path());
    }

    // ===== Helpers =====

    private record TypeNameResult(String typeName, String error) {}

    /** The members of an interface or union, as the schema states them; none for any other type. */
    private List<? extends graphql.schema.GraphQLNamedOutputType> memberTypes(String typeName) {
        return switch (ctx.schema.getType(typeName)) {
            case graphql.schema.GraphQLUnionType union -> union.getTypes();
            case graphql.schema.GraphQLInterfaceType iface -> ctx.schema.getImplementations(iface);
            case null, default -> List.of();
        };
    }

    /** The names of an interface's or union's members bound to a table, in name order. */
    private List<String> members(String typeName) {
        return memberTypes(typeName).stream()
            .filter(m -> m instanceof GraphQLObjectType o && o.hasAppliedDirective(DIR_TABLE))
            .map(graphql.schema.GraphQLNamedType::getName)
            .sorted()
            .toList();
    }

    /**
     * For an interface or union named in {@code typeName:}, a member on {@code containingTable},
     * whose own key the id compares there: an id of another member answers no row on it, which the
     * condition the store renders states, the store judging the id against every member first.
     * Members sharing the table, which a discriminator tells apart, each compare their key and value
     * in that condition, and the first by name stands for them here, the key a node id is decoded by
     * being the table's. Members sharing it that nothing tells apart the store refuses at their
     * container's declaration before this reads them. Empty for a type that is no interface or union, or one with no member on the table.
     */
    private Optional<String> memberOnTable(String typeName, TableRef containingTable) {
        var onTable = memberTypes(typeName).stream()
            .filter(m -> m instanceof GraphQLObjectType o && o.hasAppliedDirective(DIR_TABLE)
                && containingTable.sameTable(argString(o, DIR_TABLE, ARG_NAME).orElse(o.getName().toLowerCase())))
            .map(graphql.schema.GraphQLNamedType::getName)
            .toList();
        return onTable.stream().sorted().findFirst();
    }

    /**
     * Resolves the {@code typeName:} for a {@code @nodeId} directive on a leaf, either by reading
     * the explicit argument or, when absent, by inferring it from {@code containingTable} through
     * {@link BuildContext#inferNodeTypeOverTable}, which is where the inference rule and its two
     * diagnostics live so that this coordinate and the producer-parameter one spell one rule.
     */
    private TypeNameResult inferTypeName(GraphQLDirectiveContainer leaf, TableRef containingTable) {
        Optional<String> explicit = argString(leaf, DIR_NODE_ID, ARG_TYPE_NAME);
        if (explicit.isPresent()) {
            return new TypeNameResult(explicit.get(), null);
        }
        var inferred = ctx.inferNodeTypeOverTable(containingTable.tableName());
        return new TypeNameResult(inferred.typeName(), inferred.error());
    }

    /**
     * What resolving the path produced: either the hops it walks paired with where each of the node
     * type's key positions landed, or the rejection that stopped it. Two arms rather than one record
     * with nullable slots, and the rejection is a {@link Rejection} rather than its rendered prose:
     * the auto-discovery arm below mints typed rejections carrying an attempt and a candidate list,
     * and flattening those to a message and re-wrapping them as {@link Rejection#structural} threw
     * away the components the diagnostics residue turns into a fix-it.
     */
    private sealed interface PathResolution {
        record Walked(List<JoinStep> path, List<KeyLanding> landings) implements PathResolution {}

        record Refused(Rejection rejection) implements PathResolution {}
    }

    /**
     * One position of the node type's key, and the column on the slot's own table the decoded value
     * at that position lands on. Absent where the walk arrived at no such column, which is a stated
     * absence and not a failure: it is what makes the predicate bind remotely.
     */
    private record KeyLanding(ColumnRef keyColumn, Optional<ColumnRef> localColumn) {}

    /**
     * Which route the leaf takes from the containing table to the {@code @nodeId} target. Three
     * ways to get there and one way not to, sealed so {@link #resolveFkJoinPath} dispatches on the
     * choice instead of re-testing the same directives down an if-chain, and so a fourth route
     * (were the plain-{@code @reference} input rail to gain per-participant paths) arrives as an arm
     * rather than as another branch.
     */
    private sealed interface Route {

        /** An explicit {@code @reference} on the leaf: one path, read once, applied at every participant. */
        record UniformReference() implements Route {}

        /**
         * The {@code @referenceFor} application naming the participant in scope: that participant's
         * complete path from its own table to the target's.
         */
        record ParticipantRoute(String participantType, List<?> elements) implements Route {}

        /** No stated route for this coordinate: single-hop FK auto-discovery answers. */
        record AutoDiscover() implements Route {}

        /** The stated routes contradict each other or are malformed; nothing to walk. */
        record Refused(Rejection rejection) implements Route {}
    }

    /**
     * Picks the leaf's route. The leaf-local contradictions are settled here rather than at the
     * consuming field, because they are facts of the one leaf and would otherwise be re-derived once
     * per participant at a coordinate that only sees them all at once.
     *
     * <p>An application whose {@code type:} is not the participant in scope is <em>inert</em>, not an
     * error: the same input type may be consumed by two queries with different participant sets, and
     * demanding that every application match at every consumer would force an author to fork the
     * input type. The typo that inertness alone would swallow is caught whole-schema, at the one
     * altitude that sees every consumer of the input surface.
     */
    private static Route selectRoute(GraphQLDirectiveContainer leaf, String leafName,
                                     ParticipantRef.TableBound participant) {
        boolean hasReferenceFor = !leaf.getAppliedDirectives(DIR_REFERENCE_FOR).isEmpty();
        if (!hasReferenceFor) {
            return leaf.hasAppliedDirective(DIR_REFERENCE)
                ? new Route.UniformReference()
                : new Route.AutoDiscover();
        }
        if (leaf.hasAppliedDirective(DIR_REFERENCE)) {
            return new Route.Refused(Rejection.directiveConflict(List.of(DIR_REFERENCE, DIR_REFERENCE_FOR),
                "@nodeId leaf '" + leafName + "' carries both @reference and @referenceFor. A leaf"
                + " states one uniform path or per-participant paths, not both: keep the"
                + " @reference if every participant reaches the target the same way, otherwise"
                + " replace it with one @referenceFor per participant that needs its own route."));
        }
        var byType = new java.util.LinkedHashMap<String, List<?>>();
        for (var app : leaf.getAppliedDirectives(DIR_REFERENCE_FOR)) {
            var typeArg = app.getArgument(ARG_TYPE);
            String type = typeArg != null && typeArg.getValue() != null ? typeArg.getValue().toString() : null;
            if (type == null || type.isBlank()) {
                return new Route.Refused(Rejection.structural(
                    "@nodeId leaf '" + leafName + "': a @referenceFor application is missing its"
                    + " 'type' argument."));
            }
            if (byType.containsKey(type)) {
                return new Route.Refused(Rejection.structural(
                    "@nodeId leaf '" + leafName + "': @referenceFor names participant '" + type
                    + "' more than once. Repeated @referenceFor applications are independent, one"
                    + " per participant; each participant may have at most one route (unlike"
                    + " @reference, they do not concatenate)."));
            }
            var pathArg = app.getArgument(ARG_PATH);
            Object pathValue = pathArg != null ? pathArg.getValue() : null;
            byType.put(type, pathValue instanceof List<?> l ? l
                : pathValue != null ? List.of(pathValue) : List.of());
        }
        if (participant == null || !byType.containsKey(participant.typeName())) {
            return new Route.AutoDiscover();
        }
        return new Route.ParticipantRoute(participant.typeName(), byType.get(participant.typeName()));
    }

    /**
     * Resolves the join path from {@code containingTable} to {@code targetTableName} and lands
     * {@code keyColumns} on it. {@code targetTable} is the already-resolved {@link TableRef} for
     * {@code targetTableName}, threaded into the path-parsing calls so their terminal-target verdict
     * compares jOOQ table-class identity rather than the {@code @table} echo.
     *
     * <p>{@code route} is the caller's already-made choice; the three arms it can carry are:
     * <ul>
     *   <li>Explicit {@code @reference(path: [{key: ...}, ...])}: parsed elements are taken as-is.
     *       Length 1 is the single-hop shape; length &ge; 2 is a chain, and a chain whose adjacent
     *       pairs stop carrying the departing columns forward lands no key position, which is a
     *       remote binding rather than a refusal. A single stated path stays legal under a multitable
     *       consumer: the terminus is fixed by {@code typeName:} and the stated hops resolve once per
     *       participant against that participant's own table, so a uniform path survives exactly
     *       where the per-participant resolutions coincide.</li>
     *   <li>Explicit {@code @referenceFor(type: "<Participant>", path: [...])}: the same grammar,
     *       scoped to the participant the consuming field is standing on. The path runs from that
     *       participant's own table to the target's, which is the direction the generated predicate
     *       reaches in.</li>
     *   <li>Neither: the one foreign key between the two tables, in either direction, via
     *       {@link JooqCatalog#findForeignKeysBetweenTables}. Multi-hop is always explicit;
     *       auto-discovery does not search past one hop. None or several is refused here without
     *       remedy prose: where the id binds a table predicate the store refuses the shape as
     *       {@code NODE_ID_LANDS_ON_TABLE} before the walk reads it, so the walk meets it only where
     *       the store exempts the id (its own {@code @condition(override: true)}, an
     *       {@code argMapping} entry handing it to a call, a {@code @service} argument), and there
     *       the refusal is a result for the caller to weigh, not a verdict for an author.</li>
     * </ul>
     *
     * <p>Every step of an explicit path must join on {@link On.ColumnPairs}; condition-only steps are
     * rejected with the {@link #CONDITION_STEP_MARKER} text, that one gate surviving because the
     * {@code EXISTS} emitter is hop-general over foreign-key hops and over nothing else.
     *
     * <p>On success the landings are one per key position, in key order, each carrying the column on
     * the parent's own table the position lands on or nothing. The caller reduces them to the arm;
     * it does not re-derive them.
     */
    private PathResolution resolveFkJoinPath(Route route, GraphQLDirectiveContainer leaf,
                                             String leafName, TableRef containingTable,
                                             String targetTableName, TableRef targetTable,
                                             List<ColumnRef> keyColumns) {
        switch (route) {
            case Route.Refused refused -> throw new IllegalStateException(
                "unreachable: resolve() rejects a malformed route before walking one");
            case Route.UniformReference ignored -> {
                var path = ctx.parsePath(leaf, leafName, containingTable.tableName(), targetTableName, targetTable);
                if (path.hasError()) {
                    return refuse(path.errorMessage());
                }
                if (path.elements().isEmpty()) {
                    return refuse("@reference path on @nodeId leaf '" + leafName + "': path is empty");
                }
                return walkExplicit(path.elements(), leafName, "@reference", keyColumns);
            }
            case Route.ParticipantRoute stated -> {
                // selfRefFkOnSource = !isList, and a decode leaf always binds decoded keys against
                // the row's own table, so the orientation hint is the auto-discovery arm's.
                var path = ctx.parseExplicitPath(stated.elements(), leafName, containingTable.tableName(),
                    targetTableName, targetTable, /*isList=*/false);
                if (path.hasError()) {
                    return refuse("@referenceFor(type: \"" + stated.participantType() + "\") path on"
                        + " @nodeId leaf '" + leafName + "': " + path.errorMessage());
                }
                return walkExplicit(path.elements(), leafName,
                    "@referenceFor(type: \"" + stated.participantType() + "\")", keyColumns);
            }
            case Route.AutoDiscover ignored -> {
                // No stated route: the one foreign key between the two tables, declared on either.
                // Multi-hop is always explicit; auto-discovery never searches past one hop. The
                // tables differ here, the same-table case being the own-rows arm, so no
                // self-referencing key is counted. A key the node's table declares lands no key
                // position on the slot's table, which landKeyColumns turns into a remote binding.
                var between = ctx.catalog.findForeignKeysBetweenTables(
                    containingTable.tableName(), targetTableName);
                if (between.size() != 1) {
                    return refuse("no one foreign key joins '" + containingTable.tableName() + "' and '"
                        + targetTableName + "'");
                }
                // The search resolved endpoints by class and answers with the FK object itself; hand
                // it straight to synthesizeFkJoin rather than round-tripping through a bare-name
                // re-lookup that risks cross-schema constraint-name collision. synthesizeFkJoin
                // orients it from the slot's table whichever side declares it.
                var fkStepResolution = ctx.synthesizeFkJoin(
                    between.get(0), containingTable.tableName(), leafName, 0, null, /*selfRefFkOnSource=*/true);
                return switch (fkStepResolution) {
                    case BuildContext.FkJoinResolution.Resolved r ->
                        new PathResolution.Walked(List.of(r.hop()),
                            landKeyColumns(List.of(r.hop()), keyColumns));
                    case BuildContext.FkJoinResolution.UnknownTable u ->
                        new PathResolution.Refused(
                            ctx.unknownTableRejection(u.failure(), u.requestedName()));
                    case BuildContext.FkJoinResolution.UnknownForeignKey uf ->
                        new PathResolution.Refused(ctx.unknownForeignKeyRejection(uf.fkName()));
                };
            }
        }
    }

    /**
     * The shared tail of both explicit routes: gate every step on being a foreign-key hop, then land
     * the key. {@code sourceLabel} is the directive spelling the refusal names, so an author reading
     * it is pointed at the application they wrote rather than at the grammar in the abstract.
     */
    private static PathResolution walkExplicit(List<JoinStep> elements, String leafName,
                                               String sourceLabel, List<ColumnRef> keyColumns) {
        for (int i = 0; i < elements.size(); i++) {
            if (!(elements.get(i) instanceof JoinStep.Hop hop
                    && hop.on() instanceof On.ColumnPairs)) {
                return refuse(sourceLabel + " path on @nodeId leaf '" + leafName + "': step " + (i + 1)
                    + " is a condition step; every step in a multi-hop @nodeId path "
                    + CONDITION_STEP_MARKER + " (use { key: ... } at every position).");
            }
        }
        return new PathResolution.Walked(elements, landKeyColumns(elements, keyColumns));
    }

    /**
     * The refusal for a cause this resolver states as prose of its own. The typed arms above build
     * their {@link Rejection} directly and never route through here.
     */
    private static PathResolution refuse(String reason) {
        return new PathResolution.Refused(Rejection.structural(reason));
    }

    /**
     * Narrows a path step to its FK-derived column pairs. Every step on a @nodeId path is a
     * {@link JoinStep.Hop} joining on {@link On.ColumnPairs}, enforced by the condition-step
     * gate in {@code resolveFkJoinPath} before any caller reads pairs.
     */
    private static On.ColumnPairs pairs(JoinStep step) {
        return (On.ColumnPairs) ((JoinStep.Hop) step).on();
    }

    /**
     * Lands each key column on the column of the slot's own table that reaches it, or on nothing.
     *
     * <p>The walk runs forwards even though it reads as a walk back from the terminal hop. Each
     * carried pair is an invariant along the chain, "this column of the departing table is, after
     * this many hops, this column of the table reached": the seed is the first hop's own pairing, and
     * each step keeps the departing column and replaces the arrived one, matching the next hop's
     * departing column against the current arrival. A pair whose arrival the next hop does not depart
     * from carries no further and contributes nothing, which is exactly what a position failing to
     * lift means, so a chain that translates a column needs no special case here.
     *
     * <p>Matching is by SQL name with the case folded, the same comparison the whole resolver makes:
     * two columns of one table are the same column when their names agree, whatever the catalog's
     * case. Matching the arrival against the key column rather than against a position is also what
     * makes the permutation disappear: a foreign key declared in a different column order from
     * {@code @node(keyColumns:)} lands each column at the position the key states, and the caller's
     * positional binding between decoded keys and local columns stays correct without a realignment
     * step. The fact model computes the same landing per position, and its null is this absence.
     */
    private static List<KeyLanding> landKeyColumns(List<JoinStep> path, List<ColumnRef> keyColumns) {
        var firstHop = pairs(path.get(0));
        var carried = new ArrayList<Carried>(firstHop.sourceSideColumns().size());
        for (int i = 0; i < firstHop.sourceSideColumns().size(); i++) {
            carried.add(new Carried(firstHop.sourceSideColumns().get(i),
                firstHop.targetSideColumns().get(i)));
        }
        for (int hop = 1; hop < path.size(); hop++) {
            var current = pairs(path.get(hop));
            var advanced = new ArrayList<Carried>(carried.size());
            for (Carried pair : carried) {
                int at = indexBySqlName(current.sourceSideColumns(), pair.arrived());
                if (at >= 0) {
                    advanced.add(new Carried(pair.local(), current.targetSideColumns().get(at)));
                }
            }
            carried = advanced;
        }
        var landings = new ArrayList<KeyLanding>(keyColumns.size());
        for (ColumnRef key : keyColumns) {
            int at = indexBySqlName(carried.stream().map(Carried::arrived).toList(), key);
            landings.add(new KeyLanding(key,
                at < 0 ? Optional.empty() : Optional.of(carried.get(at).local())));
        }
        return List.copyOf(landings);
    }

    /**
     * One pairing carried along the chain: the column on the slot's own table it departed, and the
     * column of the table the chain has arrived at so far.
     */
    private record Carried(ColumnRef local, ColumnRef arrived) {}

    /** First position in {@code columns} whose SQL name matches {@code wanted}, or {@code -1}. */
    private static int indexBySqlName(List<ColumnRef> columns, ColumnRef wanted) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).sqlName().equalsIgnoreCase(wanted.sqlName())) {
                return i;
            }
        }
        return -1;
    }
}
