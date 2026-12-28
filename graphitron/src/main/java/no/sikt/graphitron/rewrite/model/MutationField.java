package no.sikt.graphitron.rewrite.model;

import graphql.language.SourceLocation;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import no.sikt.graphitron.model.diagnostics.Arity;
import no.sikt.graphitron.model.jooq.TableRef;

/**
 * A field on the {@code Mutation} type. The only fields permitted to write to the database.
 *
 * <p>Every variant is fetcher-emitting and carries an {@link #errorChannel()}: a populated
 * channel makes the emitter wrap the fetcher body in a try/catch routing thrown exceptions
 * into the typed {@code errors} field. An {@link Optional#empty()} channel means no
 * {@code errors} field on the payload, not an unclassified one.
 */
public sealed interface MutationField extends RootField
    permits MutationField.MutationRoutineWriteField,
            MutationField.MutationRoutineWriteRecordField {

    /** The typed-error channel resolved for this fetcher, or empty when the payload has no {@code errors} field. */
    Optional<? extends ErrorChannel> errorChannel();

    @Override default Target target() {
        return switch (this) {
            // Routine write: the response is the post-commit chain re-read projecting the
            // terminus @table type, a bare Table shape exactly as the read chain projects.
            case MutationRoutineWriteField f -> OutputField.wrap(f.returnType().wrapper(), new TargetShape.Table());
            // Routine carrier: the fetcher's value is the captured key record; step 2 belongs
            // to the payload's data field.
            case MutationRoutineWriteRecordField f -> OutputField.listOrSingle(f.returnType().wrapper(), new TargetShape.Record());
        };
    }

    /**
     * A mutation field whose table chain starts with a database routine: the routine call
     * <em>is</em> the write, and it commits before the follow-up query runs. The emitted fetcher
     * is the DML two-step transposed onto the chain. Step 1 executes the routine inside the
     * per-field {@code dsl.transactionResult(...)} boundary and captures only the columns hop 0's
     * key needs from the routine's result rows (the analog of DML's PK-only {@code RETURNING}).
     * Step 2 runs after the commit: a read-only SELECT anchored on hop 0's table with the captured
     * keys, remaining hops joined as the read chain joins them, projecting the terminus
     * {@code @table} type. The routine never appears in step 2's {@code FROM}: re-invoking it
     * would re-execute the write, so the field's return binds to the re-read only.
     *
     * <p>The chain shape is {@link RoutineChain}; this leaf adds two pins of its own:
     * {@code hops} non-empty (with no hop there is no post-commit table to re-read from; the
     * single-node Mutation {@code @routine} classifies as a typed {@code Deferred}), and hop 0
     * joining by {@link On.ColumnPairs} (the classifier's re-read-anchor verdict routes every
     * other shape to a typed {@code Deferred}, and the emitter's key capture reads the pairs).
     *
     * <p>{@code errorChannel()} is pinned empty: this leaf is the direct-terminus shape, whose
     * return is the terminus {@code @table} type itself, so there is no payload field to put a
     * typed {@code errors} list in; the fetcher wraps in the no-channel redacting catch arm. The
     * carrier shape, whose payload return does carry a channel, is the sibling leaf
     * {@link MutationRoutineWriteRecordField}. An SQL error from the routine rolls
     * the transaction back at the {@code transactionResult} boundary and surfaces exactly as DML
     * errors do.
     */
    record MutationRoutineWriteField(
        String parentTypeName,
        String name,
        SourceLocation location,
        ReturnTypeRef.TableBoundReturnType returnType,
        RoutineChain chain
    ) implements MutationField {

        public MutationRoutineWriteField {
            if (chain == null) {
                throw new NullPointerException("MutationRoutineWriteField.chain must not be null");
            }
            // At least one hop, so a post-commit re-read anchor exists. The classifier routes
            // the single-node shape to the typed Deferred before construction.
            if (chain.hops().isEmpty()) {
                throw new IllegalArgumentException(
                    "MutationRoutineWriteField requires at least one @reference hop: with no hop "
                    + "there is no post-commit table to re-read from, and the single-node Mutation "
                    + "@routine classifies as typed Deferred (routine-write-result-shapes)");
            }
            // Hop 0 joins by column pairs, so the post-commit re-read has a key to capture. The
            // classifier's re-read-anchor verdict routes every other shape to a typed Deferred;
            // the emitter narrows to On.ColumnPairs on this pin's authority.
            if (!(((JoinStep.Hop) chain.hops().get(0)).on() instanceof On.ColumnPairs)) {
                throw new IllegalArgumentException(
                    "MutationRoutineWriteField hop 0 must join by column pairs (On.ColumnPairs); "
                    + "the classifier's re-read-anchor verdict admits no other shape");
            }
            // Terminus invariant: the projected @table type is the chain's last node.
            if (!chain.terminus().denotesSameTableAs(returnType.table())) {
                throw new IllegalArgumentException(
                    "MutationRoutineWriteField terminus mismatch: the chain ends on '"
                    + chain.terminus().tableName() + "' but the field's @table type is bound to '"
                    + returnType.table().tableName() + "'; the classifier's terminus rule must "
                    + "reject this before construction");
            }
        }

        @Override public Optional<ErrorChannel.Mapped> errorChannel() {
            return Optional.empty();
        }

        @Override public DomainReturnType domainReturnType() {
            return new DomainReturnType.Record(returnType.table());
        }
    }

    /**
     * A mutation field whose write is a hop-less {@code @routine} call and whose return is a
     * payload carrier (an SDL Object admitted by
     * {@code BuildContext.scanStructuralRoutineCarrierPayload} as a single {@code @table}-element
     * data field plus an optional errors-shaped field). Sibling to
     * {@link MutationRoutineWriteField}: the direct leaf projects the terminus itself, this leaf's fetcher
     * owns step 1 alone and step 2 belongs to the payload's data field (a record-sourced
     * {@link ChildField.BatchedTableField}).
     *
     * <p><b>The two-statements rule.</b> The write transaction contains the routine call and a
     * projection of the routine's own result columns, nothing else, ever: step 1 executes the
     * routine inside {@code dsl.transactionResult(...)} and captures the {@link #capturedPairs()}
     * source columns off the routine's result rows, projected under the target table's key
     * fields; anything beyond that capture is a post-commit follow-up query owned by a payload
     * field, running at read time under the caller's identity.
     *
     * <p>The compact constructor pins that rule into the type: the pairs are non-empty, their
     * keying is name-matched (a name-matched hop 0 is precisely the case where step 1 needs no
     * join), and their target side equals the target table's primary-key columns (the value the
     * data field's hop-less {@code OnLiftedSlots} correlation reads back). No chain, no hops,
     * no hop-count component; the data field's path is the implicit single name-matched hop,
     * derived once at grounding ({@link ProducerBinding.RoutineEmitted}).
     *
     * <p>{@code dataFieldArrival} is the payload data field's SDL wrapper cardinality, the only
     * cardinality claim in the system for this shape (jOOQ types every table-valued function as
     * a {@code Table<R>}, so the catalog carries no per-call cardinality fact). It drives step
     * 1's {@code fetch()} vs {@code fetchOne()}.
     *
     * <p>The channel slot is {@link ErrorChannel.Mapped}: the fetcher returns the typed
     * {@code Outcome}, so the errors travel on the payload object and graphql-java's
     * {@code localContext} stays free for the tenant hand-down. The two null-data outcomes are
     * distinct and only one goes through the channel: (a) the routine raised, the catch arm
     * returns {@code Outcome.ErrorList} and the data field renders null; (b) the routine
     * succeeded and the post-commit re-read cannot see the row (row-level security), data field
     * null, {@code errors} null.
     */
    record MutationRoutineWriteRecordField(
        String parentTypeName,
        String name,
        SourceLocation location,
        ReturnTypeRef.ResultReturnType returnType,
        RoutineRef routine,
        TableRef routineResultTable,
        List<JoinSlot.FkSlot> capturedPairs,
        TableRef targetTable,
        Arity dataFieldArrival,
        Optional<ErrorChannel.Mapped> errorChannel
    ) implements MutationField {

        public MutationRoutineWriteRecordField {
            Objects.requireNonNull(returnType, "returnType");
            Objects.requireNonNull(routine, "routine");
            Objects.requireNonNull(routineResultTable, "routineResultTable");
            Objects.requireNonNull(targetTable, "targetTable");
            Objects.requireNonNull(dataFieldArrival, "dataFieldArrival");
            Objects.requireNonNull(errorChannel, "errorChannel");
            capturedPairs = List.copyOf(capturedPairs);
            if (capturedPairs.isEmpty()) {
                throw new IllegalArgumentException(
                    "MutationRoutineWriteRecordField requires non-empty capturedPairs: with no "
                    + "captured key there is nothing for the payload data field's re-read to "
                    + "correlate on");
            }
            // The two-statements rule as a type invariant: name-matched keying (step 1 needs no
            // join) and the pairs' target side is exactly the target table's primary key (the
            // value the data field's OnLiftedSlots correlation reads back).
            for (var pair : capturedPairs) {
                if (!pair.sourceSide().sqlName().equalsIgnoreCase(pair.targetSide().sqlName())) {
                    throw new IllegalArgumentException(
                        "MutationRoutineWriteRecordField capturedPairs must be name-matched; "
                        + "pair (" + pair.sourceSide().sqlName() + " -> "
                        + pair.targetSide().sqlName() + ") is not");
                }
            }
            var targetSides = capturedPairs.stream().map(JoinSlot.FkSlot::targetSide).toList();
            if (!targetSides.equals(targetTable.primaryKeyColumns())) {
                throw new IllegalArgumentException(
                    "MutationRoutineWriteRecordField capturedPairs' target side must equal the "
                    + "target table's primary-key columns (" + targetTable.tableName() + "); the "
                    + "data field's correlation reads the captured record by those columns");
            }
        }

        @Override public DomainReturnType domainReturnType() {
            return new DomainReturnType.Record(targetTable);
        }
    }
}
