package no.sikt.graphitron.rewrite.model;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The restriction a batched child statement puts on its target: each target column the batch is
 * keyed on, compared against the batch's values of that key, one membership qualifier per column.
 * The {@code VALUES} join of the batch's keys already pairs each target row with its parent
 * exactly; this restriction is redundant beside it and exists for the planner, which can push a
 * constant qualifier on a grouping column into a {@code GROUP BY} view where it cannot push a
 * join condition. Being redundant, the per-column form (a superset of the exact key tuples when
 * the key has several columns) cannot change a result.
 *
 * <p>It is exact only for a <em>target lift</em>, the lift whose batch is keyed on the target's
 * own columns, so the statement starts at the target (the Producer section of
 * {@code docs/architecture/reference/code-generation-triggers.adoc}). {@link #of} decides that
 * once for every consumer, from the step-0 correlation and the path it sits on.
 *
 * @param keyOwner the table owning the batch's key columns, whose column {@code DataType}s the
 *                 values are bound at, as the parent-input {@code VALUES} cells are
 * @param columns  one entry per key column, in key order
 */
public record KeyRestriction(TableRef keyOwner, List<Column> columns) {

    public KeyRestriction {
        Objects.requireNonNull(keyOwner, "keyOwner");
        columns = List.copyOf(columns);
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("KeyRestriction.columns must be non-empty");
        }
    }

    /**
     * One restricted column: the {@code target} column on the statement's target table, and the
     * {@code key} column of {@link #keyOwner} whose batch values it is restricted to. The two are
     * the same column under a lifted key, and the two ends of the hop's foreign key otherwise.
     */
    public record Column(ColumnRef target, ColumnRef key) {
        public Column {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(key, "key");
        }
    }

    /**
     * The restriction for a batched child correlated by {@code correlation} over {@code joinPath},
     * present exactly for a target lift:
     *
     * <ul>
     *   <li>{@link ParentCorrelation.OnLiftedSlots}: the batch key is the target's column tuple.</li>
     *   <li>{@link ParentCorrelation.OnFkSlots} on a one-hop path: the hop joins on its column
     *       pairs with no condition (the arm admits no hop-0 filter), so its target-side columns
     *       equal the batch key slot by slot, whichever end of the foreign key the parent holds.</li>
     * </ul>
     *
     * <p>Every other shape answers empty. {@link ParentCorrelation.OnFkSlots} on a longer path is
     * a source lift in the store's terms: the qualifier would land on the first hop's table rather
     * than the target. {@link ParentCorrelation.OnParentJoin} keys on the parent's primary key and
     * {@link ParentCorrelation.OnLateralArgs} on a routine's inputs. A polymorphic child is a
     * source lift whatever its path, having more than one return type: a multi-table one never
     * asks, and a single-table one answers empty in
     * {@link no.sikt.graphitron.command.LaunchSource.DiscriminatedCorrelatedChain#keyRestriction}.
     */
    public static Optional<KeyRestriction> of(ParentCorrelation correlation, List<JoinStep> joinPath) {
        return switch (correlation) {
            case ParentCorrelation.OnLiftedSlots lifted -> Optional.of(new KeyRestriction(
                lifted.parentKeyOwnerTable(),
                lifted.columns().stream().map(c -> new Column(c, c)).toList()));
            case ParentCorrelation.OnFkSlots fk when joinPath.size() == 1 -> Optional.of(new KeyRestriction(
                fk.parentKeyOwnerTable(),
                fk.slots().slots().stream()
                    .map(slot -> new Column(slot.targetSide(), slot.sourceSide()))
                    .toList()));
            case ParentCorrelation.OnFkSlots ignored -> Optional.empty();
            case ParentCorrelation.OnParentJoin ignored -> Optional.empty();
            case ParentCorrelation.OnLateralArgs ignored -> Optional.empty();
        };
    }
}
