package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.generators.GeneratorCoverageTest;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.InputField;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The leaf ratchet: the per-hierarchy sealed leaf counts, pinned at the measured current sizes
 * in {@link CommandSeamRatchetTest}'s style so the classifier's leaf model can only shrink as
 * operation-encoding distinctions dissolve onto the coordinate's
 * {@link no.sikt.graphitron.rewrite.model.OperationMember} rows. The counting rule is
 * {@link GeneratorCoverageTest#sealedLeaves} (the recursive walk through nested seals), the same
 * rule every other leaf-set obligation uses, so this number cannot be re-derived differently by
 * the next reader.
 *
 * <p><b>The pins move downward as dissolution slices land</b>, one slice at a time, each move
 * recorded as a history line on its constant in the same commit that folds the leaves. A pin
 * rises only for a distinction the reconstruction key names as surviving grain — source,
 * delivery or target — declared as a new triple in {@link LeafReconstructionKeyTest} in the
 * same commit; it never rises for an operation-encoding leaf, which the dissolution programme
 * exists to make unnecessary: add a fact or a member row instead. The acceptance for the
 * programme is that the reconstruction key {@code leaf = f(source, delivery, target)} holds
 * with no operation term.
 */
@UnitTier
class LeafRatchetTest {

    /**
     * Installed at 12 (census 2026-08-02, unchanged from the 2026-08-01 baseline).
     * 12 to 11 (2026-08-03): QueryLookupTableField folded onto QueryTableField plus the
     * lookup member; the leaf's information became the {@code LookupResolution} payload.
     * 11 to 10 (2026-08-03): QueryRoutineTableField folded onto QueryTableField plus the
     * {@code RoutineResolution} source axis; routine-sourced-ness became a source component
     * (the child side's joinPath precedent), closing the read-family dissolution.
     * 10 to 6 (2026-11-20): the four root {@code @service} query leaves deleted; the store owns
     * a {@code @service} field whole, so the walk never minted them after the flip.
     * 6 to 4 (2026-12-30): the root interface and union leaves deleted; the store owns a root over
     * participants on tables of their own whole.
     */
    private static final int QUERY_FIELD_LEAVES = 4;

    /**
     * Installed at 15 (census 2026-08-02, unchanged from the 2026-08-01 baseline).
     * 15 to 8 (2026-08-03): the DML verb split dissolved onto the write member family. The
     * four DmlTableField verb leaves folded into one direct-return record and the four
     * payload-verb leaves onto the two record carriers; the verb identity and per-verb input
     * surfaces became a carried write payload.
     * 8 to 9 (2026-08-10): the routine carrier landed
     * ({@code MutationRoutineWriteRecordField}), a grain addition on both the source and
     * target terms — a bare routine call vs the sibling's routine chain, a payload record vs
     * its post-commit terminus table — with the operation unchanged (the same routine write,
     * the same {@code OperationMember.Write.RoutineWrite}). The count-preserving fold was
     * rejected because it would give one leaf two targets, making
     * {@code leaf = f(source, delivery, target)} untrue as a function.
     * 9 to 5 (2026-11-20): the four root {@code @service} mutation leaves deleted, as the query
     * pin's.
     * 5 to 2 (2026-12-28): the direct-return DML leaf and the two DML record carriers deleted;
     * every mutation root INSERT, UPDATE and DELETE is the store's whole, so the walk never
     * minted them after the flip.
     */
    private static final int MUTATION_FIELD_LEAVES = 2;

    /**
     * Installed at 24 (census 2026-08-02, unchanged from the 2026-08-01 baseline).
     * 24 to 22 (2026-08-03): LookupTableField and BatchedLookupTableField folded onto their
     * fetch siblings plus the lookup member, the first dissolution slice.
     * 22 to 23 (2026-08-17): BatchedTableInterfaceField, the DataLoader-batched half of the
     * discriminated interface child's delivery split. A delivery leaf, not an
     * operation-encoding one: it joins the inline/batched pairs the seal already carries
     * (TableField / BatchedTableField, PivotField / BatchedPivotField, and the polymorphic
     * pair), leaving the discriminated child no longer the one family member that never
     * batched.
     * 23 to 24 (2026-10-20): SameRowTableField, a source-grain addition: the parent's own row
     * read as a table type, which neither the join-path table read nor the nesting hand-through
     * names. It restores Graphitron 9's reading of a same-table child with no {@code @reference}
     * as a bug fix, with no operation term (its one member is the plain select).
     * 24 to 23 (2026-10-30): SameRowTableField retired. A same-table child with no
     * {@code @reference} is rejected, and the parent's own row is the primary-key
     * {@code @reference}, an ordinary TableField over the identity join.
     * 23 to 21 (2026-11-20): the two child {@code @service} leaves deleted, as the query pin's.
     * 21 to 20: the id-from-RETURNING leaf deleted, a DELETE's payload being emitted from the store.
     * 20 to 16 (2026-12-30): the child interface and union leaves and their batched halves deleted;
     * the store owns a child over participants on tables of their own whole.
     * 16 to 14: the two record-read leaves deleted, every field read off what its parent holds being
     * emitted from the store.
     */
    private static final int CHILD_FIELD_LEAVES = 14;

    /**
     * Installed at 4 (census 2026-08-02, unchanged from the 2026-08-01 baseline).
     * 4 to 5 (2026-08-11): ConditionOwnedField split out of UnboundField, so the
     * override-owned shape stops demoting a resolved coordinate into the unbound arm.
     */
    private static final int INPUT_FIELD_LEAVES = 5;

    @Test
    void leafCountsHoldAtTheirPins() {
        assertThat(GeneratorCoverageTest.sealedLeaves(QueryField.class))
            .as("QueryField leaves; a drop means lowering the pin in the same commit with a "
                + "history line, a rise is a new operation-encoding leaf (mint a member instead)")
            .hasSize(QUERY_FIELD_LEAVES);
        assertThat(GeneratorCoverageTest.sealedLeaves(MutationField.class))
            .as("MutationField leaves; same rule as the query pin")
            .hasSize(MUTATION_FIELD_LEAVES);
        assertThat(GeneratorCoverageTest.sealedLeaves(ChildField.class))
            .as("ChildField leaves; same rule as the query pin")
            .hasSize(CHILD_FIELD_LEAVES);
        assertThat(GeneratorCoverageTest.sealedLeaves(InputField.class))
            .as("InputField leaves; same rule as the query pin")
            .hasSize(INPUT_FIELD_LEAVES);
    }
}
