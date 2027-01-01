package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.ParticipantRef;

import java.util.ArrayList;
import java.util.List;

/**
 * The walk's deferrals over one single-table discriminated interface's joined-table participants,
 * folded once from the participants' classified fields (a post-walk fold: the participants'
 * {@link ChildField} variants must exist) and read through
 * {@link GraphitronSchema#joinedTableReprojectionOf}. The walk's re-projection they were written
 * for is gone; the store renders a discriminated read itself.
 *
 * <p>{@link #deferrals} carries the shapes that classify but have no reprojection emission: a
 * non-{@link CallSiteCompaction.PlainValue} (e.g. {@code @nodeId}-encoded) column carrier on a
 * joined-table participant, which the retired assembly silently truncated to its first column;
 * and an inherited reference whose stamped {@link AliasOwner} is qualified, whose bare base-slice
 * write no registered fetcher's qualified read can address (see
 * {@link #mixedParticipationDeferral}). The validator drains these as deferred errors, so neither
 * shape is reachable.
 */
public record JoinedTableReprojection(List<Deferral> deferrals) {

    /** The one instance every non-interface (or schema-free) lookup folds to. */
    public static final JoinedTableReprojection EMPTY =
        new JoinedTableReprojection(List.of());

    /** A classified shape with no reprojection emission; drained by the validator as deferred. */
    public record Deferral(String typeName, String fieldName, String message) {}

    public JoinedTableReprojection {
        deferrals = List.copyOf(deferrals);
    }

    /**
     * The fold: reads the interface type's participant set and each joined-table participant's
     * classified fields. {@link #EMPTY} when {@code typeName} does not name a
     * {@link GraphitronType.TableInterfaceType} in {@code schema} (including every schema-free
     * caller, whose hand-built registries carry no participant field classifications either).
     */
    static JoinedTableReprojection of(GraphitronSchema schema, String typeName) {
        if (!(schema.type(typeName) instanceof GraphitronType.TableInterfaceType iface)) {
            return EMPTY;
        }
        var deferrals = new ArrayList<Deferral>();
        for (var participant : iface.participants()) {
            if (!(participant instanceof ParticipantRef.JoinedTableBound jtb)) {
                continue;
            }
            for (var f : schema.fieldsOf(jtb.typeName())) {
                if (f instanceof ChildField.ColumnBackedReferenceField crf) {
                    if (!(crf.compaction() instanceof CallSiteCompaction.PlainValue)) {
                        deferrals.add(deferral(jtb.typeName(), crf.name()));
                    } else if (crf.aliasOwner() instanceof AliasOwner.QualifiedBy qualified) {
                        deferrals.add(mixedParticipationDeferral(jtb.typeName(), crf.name(), qualified));
                    }
                } else if (f instanceof ChildField.ColumnBackedField cf
                        && !(cf.compaction() instanceof CallSiteCompaction.PlainValue)) {
                    deferrals.add(deferral(jtb.typeName(), cf.name()));
                }
            }
        }
        return new JoinedTableReprojection(deferrals);
    }

    /**
     * The mixed-participation deferral: the base slice writes an inherited reference under the
     * <em>bare</em> result-key prefix, but this coordinate's stamped {@link AliasOwner} is
     * qualified, so the one data fetcher graphql-java registers for it reads a qualified alias
     * this route never mints. The coordinate is legal and meaningful, and it arises only from a
     * type that is a single-table participant of one discriminated interface and a joined-table
     * participant of another (the fork is per interface, and nothing rejects the double
     * membership), so the rejection is a deferral: emitting it needs the joined route to mint
     * owners of its own.
     *
     * <p>Keyed on the disagreement, never on the participation topology: a doubly-participating
     * type carrying no result-key-aliased coordinate on the joined route emits correctly and stays
     * accepted, where a type-grain rejection would defer it on a claim that is false for that
     * schema.
     */
    private static Deferral mixedParticipationDeferral(String typeName, String fieldName,
            AliasOwner.QualifiedBy owner) {
        return new Deferral(typeName, fieldName,
            "Field '" + typeName + "." + fieldName + "': the joined-table re-projection projects"
            + " this inherited reference under the unqualified result-key alias, while the field's"
            + " own projection alias is qualified by '" + owner.owner() + "' (the type is also a"
            + " single-table participant of a discriminated interface, whose merged select list"
            + " needs the qualifier). The one registered data fetcher reads the qualified alias, so"
            + " the joined route's rows would resolve nothing. Split the type so it participates in"
            + " one discriminated interface, or move the reference off the participant");
    }

    private static Deferral deferral(String typeName, String fieldName) {
        return new Deferral(typeName, fieldName,
            "Field '" + typeName + "." + fieldName + "': a @nodeId (or otherwise non-directly"
            + " projected) column carrier on a joined-table interface participant is not yet"
            + " supported in the discriminated re-projection; expose the raw column or move the"
            + " @nodeId surface off the participant");
    }
}
