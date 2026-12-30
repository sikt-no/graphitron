package no.sikt.graphitron.command;

import java.util.List;

/**
 * One row of the global command relation: emit the units of one global family. The row names
 * every unit it commits, and the write step lands each rendered unit at its committed
 * {@link UnitRef}, so a renderer emitting an undeclared unit, or dropping a declared one, is a
 * pipeline failure rather than silent drift.
 *
 * <p>The committed unit set is decided per run (some kinds are gated), but the emitted units'
 * outbound references are entailed by the {@link GlobalUnitKind} alone: which generated units the
 * facade, the schema class or the connection runtime reference is a property of the family, the same
 * for every schema, so the recompile-graph projection derives those edges from the kind and the row
 * carries nothing beyond the refs. A family whose references depend on the schema, the entity dispatch
 * and the node lookup, is written from the store and never planned.
 *
 * @param kind  the relation's key: which global family this row is, each at most once per plan
 * @param units every unit this row commits; the write step addresses the rendered specs by these refs
 */
public record GlobalCommand(GlobalUnitKind kind, List<UnitRef> units) {

    public GlobalCommand {
        if (kind == null) {
            throw new IllegalArgumentException("a global command requires a unit kind");
        }
        if (units == null || units.isEmpty()) {
            throw new IllegalArgumentException(
                "a global command commits at least one unit; a family that emits nothing has no row");
        }
        units = List.copyOf(units);
        long distinctNames = units.stream().map(UnitRef::simpleName).distinct().count();
        if (distinctNames != units.size()) {
            throw new IllegalArgumentException(
                "a global command's units carry distinct simple names; the write step addresses them by name");
        }
    }
}
