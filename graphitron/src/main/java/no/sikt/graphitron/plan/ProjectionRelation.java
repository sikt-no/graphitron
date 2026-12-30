package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.ProjectionCommand;
import no.sikt.graphitron.command.UnitRef;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * The projection command relation: one row per projection unit, keyed by the unit's address
 * (type name for anchor units, {@code (anchor, typeName)} for nested units; the key is structural in the minted {@link UnitRef}). The producer registers
 * rows through an address census keyed on {@link UnitRef#foldedAddress()}, so a duplicate address
 * never reaches this constructor with two distinct rows; the check here is the relation's own
 * integrity backstop, keyed at the same grain. {@code flip} names the units the store emits in place
 * of the walk's, which have no row here.
 */
public record ProjectionRelation(List<ProjectionCommand> rows, no.sikt.graphitron.emit.ProjectionFlip flip) {

    /** The walk's rows, the walk rendering every unit. */
    public ProjectionRelation(List<ProjectionCommand> rows) {
        this(rows, no.sikt.graphitron.emit.ProjectionFlip.none());
    }

    public ProjectionRelation {
        rows = List.copyOf(rows);
        java.util.Objects.requireNonNull(flip, "flip");
        var seen = new LinkedHashSet<String>();
        for (var row : rows) {
            if (!seen.add(row.unit().foldedAddress())) {
                throw new IllegalArgumentException(
                    "duplicate projection unit address '" + row.unit().fqcn() + "' (case-folded); "
                    + "the producer's address census must reject this before relation construction");
            }
        }
    }

    /** The distinct units this relation commits, in row order (one unit per row). */
    public List<UnitRef> units() {
        return rows.stream().map(ProjectionCommand::unit).toList();
    }
}
