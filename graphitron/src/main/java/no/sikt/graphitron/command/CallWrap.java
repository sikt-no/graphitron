package no.sikt.graphitron.command;

import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.LookupMapping;
import no.sikt.graphitron.rewrite.model.On;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How a {@link Contribution.Call}'s callee fields arrive in this unit's projection. The axis is
 * row identity, not provenance: {@link Splice} when the callee projects the <em>same row</em>
 * (its terms merge into this list), a multiset arm when the callee projects <em>other rows</em>
 * (its terms sit inside one correlated subselect field, aliased by result key).
 *
 * <p>The three multiset arms differ by SQL shape, per the term-arm rule: {@link Multiset} is the
 * {@code @reference}-path correlated subquery, {@link LookupMultiset} additionally narrows by a
 * {@code @lookupKey} VALUES + JOIN keyset (with a generated per-field rows helper and an
 * empty-input short circuit no plain multiset has), and {@link PivotMultiset} correlates the
 * attribute table by the pivot's single FK hop with no join chain at all.
 *
 * <p>The multiset arms carry the model's own join vocabulary verbatim ({@link JoinStep},
 * {@link ParentCorrelation}, {@link OrderBySpec} ride the borrow dial) rather than a narrowed
 * copy: what shape a launcher-of-a-correlated-subquery vocabulary should have is the launcher
 * family's decision, and pre-narrowing here would convert accepted, emitting shapes (condition
 * joins, lateral routine hops) into producer throws.
 */
public sealed interface CallWrap {

    /**
     * Same row: the callee is a nesting unit sharing this unit's table instance, so its returned
     * fields are added as they are ({@code fields.addAll(<Callee>.$project(merged, table, env))}).
     *
     * @param callerDemand columns of this unit's row the calling field's own fetcher reads,
     *                     projected under their base name ahead of the callee's fields whenever
     *                     the field is selected. The demand belongs to the calling field, not the
     *                     callee: one nesting unit serves every site of its type under an anchor,
     *                     and only some of them read columns the selection may leave out.
     * @param probe        the calling field's presence probe, projected beside its demand over
     *                     this unit's row, or empty when its null contract has no probe terms
     */
    record Splice(List<ColumnRef> callerDemand, Optional<PresenceProbe> probe) implements CallWrap {
        public Splice {
            callerDemand = List.copyOf(callerDemand);
            Objects.requireNonNull(probe, "probe");
        }
    }

    /**
     * Other rows over a {@code @reference} path: exactly one projected field, a
     * {@code DSL.multiset(<inner select>).as("__rk_" + key)} whose inner select list is the
     * callee's projection.
     *
     * @param path            the resolved join path, never empty: a field on its parent's own
     *                        table reaches it over a written or inferred key like any other
     * @param correlation     the step-0 parent correlation, never null
     * @param terminalTable   the callee's table, the alias-naming read for the terminal hop
     * @param arity           result cardinality; {@link Arity#SINGLE} caps the inner select at
     *                        {@code .limit(1)}
     * @param orderBy         the field's authoritative ordering; only the
     *                        {@link OrderBySpec.Fixed} arm renders inline, matching the emit
     *                        this command replaced
     * @param sortKeyMethods  the emitted method behind each {@code path:} sort key of a fixed
     *                        {@code orderBy}, minted on the projection unit that renders the
     *                        subselect and so hosts the methods; empty for any other order
     * @param limitByFirstArgument whether the inner select honours a runtime {@code first}
     *                        argument read off the canonical occurrence (list cardinality only)
     * @param filter          the coordinate's condition glue call, or {@code null} when the
     *                        field carries no filters
     * @param guardArguments  whether the arm must assert occurrence-argument consistency before
     *                        serving the canonical occurrence's arguments (true exactly when the
     *                        emitted arm reads runtime state off the canonical
     *                        {@code SelectedField})
     * @param presence        columns of the callee's row the calling field's fetcher checks for
     *                        its null contract, projected inside the single-row multiset beside
     *                        the callee's fields; empty on a {@link Arity#LIST} arity
     * @param probe           the calling field's presence probe, projected inside the multiset
     *                        and correlated on the callee's row; empty on a {@link Arity#LIST}
     *                        arity
     */
    record Multiset(
        List<JoinStep> path,
        ParentCorrelation correlation,
        TableRef terminalTable,
        Arity arity,
        OrderBySpec orderBy,
        List<SortKeyMethod> sortKeyMethods,
        boolean limitByFirstArgument,
        GlueCall filter,
        boolean guardArguments,
        List<ColumnRef> presence,
        Optional<PresenceProbe> probe
    ) implements CallWrap {
        public Multiset {
            path = List.copyOf(path);
            sortKeyMethods = orderBy instanceof OrderBySpec.Fixed fixed
                ? SortKeyMethod.requireCovering(sortKeyMethods, fixed)
                : List.copyOf(sortKeyMethods);
            if (!(orderBy instanceof OrderBySpec.Fixed) && !sortKeyMethods.isEmpty()) {
                throw new IllegalArgumentException(
                    "Multiset sort-key methods belong to a fixed order, the only arm the subselect renders");
            }
            presence = List.copyOf(presence);
            Objects.requireNonNull(probe, "probe");
            if (arity == Arity.LIST && (!presence.isEmpty() || probe.isPresent())) {
                throw new IllegalArgumentException(
                    "Multiset with a list arity has no null contract, so it carries no presence "
                    + "columns or probe");
            }
            Objects.requireNonNull(terminalTable, "terminalTable");
            Objects.requireNonNull(orderBy, "orderBy");
            Objects.requireNonNull(arity, "arity");
            if (path.isEmpty()) {
                throw new IllegalArgumentException(
                    "Multiset reads over a join path; an empty one correlates nothing to the parent");
            }
            Objects.requireNonNull(correlation, "correlation");
            if (arity == Arity.SINGLE && limitByFirstArgument) {
                throw new IllegalArgumentException(
                    "Multiset cannot both cap at limit(1) and honour a runtime first argument");
            }
        }
    }

    /**
     * Other rows narrowed by a {@code @lookupKey} VALUES + JOIN keyset. The generated
     * {@code inputRowsHelper} on this unit's class builds the typed {@code Row<N+1>[]} off the
     * canonical occurrence's arguments; an empty input short-circuits in Java to a
     * {@code falseCondition()} multiset (jOOQ rejects {@code DSL.values([])}), keeping the
     * aliased slot on the parent record. A list is positional: each matched row carries its
     * key's position and a converter places it there, a key matching no row holding {@code null};
     * the occurrence-argument guard is structurally unconditional because the
     * {@code @lookupKey} read is what the arm is.
     *
     * @param path           the resolved join path, never empty
     * @param correlation    the step-0 parent correlation, never null
     * @param terminalTable  the callee's table (the lookup keyset's target)
     * @param mapping        the {@code @lookupKey} column mapping the VALUES keyset and the
     *                       rows helper are built from
     * @param inputRowsHelper the per-field rows-helper method generated onto this unit's class
     * @param filter         the coordinate's non-key condition glue call, or {@code null}
     * @param arity          a list answers one position per key; a single value is the one
     *                       matched row, read off the multiset as its first record
     */
    record LookupMultiset(
        List<JoinStep> path,
        ParentCorrelation correlation,
        TableRef terminalTable,
        LookupMapping.ColumnMapping mapping,
        UnitMethodRef inputRowsHelper,
        GlueCall filter,
        Arity arity
    ) implements CallWrap {
        public LookupMultiset {
            path = List.copyOf(path);
            Objects.requireNonNull(arity, "arity");
            Objects.requireNonNull(terminalTable, "terminalTable");
            Objects.requireNonNull(mapping, "mapping");
            Objects.requireNonNull(inputRowsHelper, "inputRowsHelper");
            if (path.isEmpty()) {
                throw new IllegalArgumentException(
                    "LookupMultiset reads over a join path; an empty one correlates nothing to the parent");
            }
            Objects.requireNonNull(correlation, "correlation");
        }
    }

    /**
     * The {@code @pivot} envelope: one multiset over the attribute table correlated by the
     * pivot's single FK hop, whose inner select list is the pivot unit's projection (the
     * selected slots' filtered aggregates). The aggregate over the correlated set collapses to
     * one row on its own, so no arity slot: single by construction.
     *
     * @param attributeTable the attribute table the callee projects against
     * @param correlation    the parent-to-attribute-table FK column pairs
     */
    record PivotMultiset(
        TableRef attributeTable,
        On.ColumnPairs correlation
    ) implements CallWrap {
        public PivotMultiset {
            Objects.requireNonNull(attributeTable, "attributeTable");
            Objects.requireNonNull(correlation, "correlation");
        }
    }
}
