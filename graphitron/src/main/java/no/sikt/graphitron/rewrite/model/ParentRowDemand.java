package no.sikt.graphitron.rewrite.model;

import java.util.List;
import java.util.Map;
import no.sikt.graphitron.model.jooq.ColumnRef;

/**
 * A child field whose generated fetcher reads one or more columns off the parent's
 * already-materialized row by <em>base</em> name. The parent-projection contract requires every
 * such column to appear in the parent anchor's {@code $project} SELECT; this capability carries
 * that demand uniformly, so the walks that enforce the contract key on the capability rather
 * than on leaf identity.
 *
 * <p>Standalone (does not extend {@link GraphitronField}) so it applies as an orthogonal
 * capability without being restricted by the {@link ChildField} seal, mirroring
 * {@link BatchKeyField}. Generators receive {@link GraphitronField} and pattern-match with
 * {@code instanceof ParentRowDemand}.
 *
 * <p>Implementers: the multi-table polymorphic {@link ChildField.InterfaceField} /
 * {@link ChildField.UnionField}, whose demand {@link #polymorphicParentRowColumns} derives, and
 * the single-table {@link ChildField.TableInterfaceField}, whose demand is its FK hop's
 * source-side columns, and {@link ChildField.NestingField}, whose demand is the columns its
 * null-collapse check reads ({@link ChildField.NestingField#nullContract}).
 *
 * <p>Record-backed parents never carry a parent-row demand: their single-fetch accessor reads a
 * held {@code TableRecord} whose row type is complete, and their batched key lift rides the held
 * object, not the parent SELECT. The consuming walks are all gated on a table-backed parent, so a
 * record-sourced field reaching one is a generator bug; the walks fail loudly rather than
 * force-projecting the wrong columns.
 */
public interface ParentRowDemand {

    /**
     * The columns this child field's generated fetcher reads off the parent's already-materialized
     * row by base name. Possibly empty (a single-cardinality polymorphic field with only
     * unbound participants demands nothing). Never {@code null}.
     */
    List<ColumnRef> parentRowColumns();

    /**
     * {@code paths}, unmodifiable, in the order of {@code participants}, the order the SDL states them
     * in. A polymorphic field's participant paths are iterated where the parent row's columns are
     * unioned, so their order is the projection's; a copy that does not keep one, as
     * {@link java.util.Map#copyOf} does not, changes the generated source from run to run.
     */
    static <V> java.util.Map<String, V> inParticipantOrder(List<ParticipantRef> participants,
                                                           java.util.Map<String, V> paths) {
        var ordered = new java.util.LinkedHashMap<String, V>();
        for (var participant : participants) {
            var path = paths.get(participant.typeName());
            if (path != null) {
                ordered.put(participant.typeName(), path);
            }
        }
        paths.forEach(ordered::putIfAbsent);
        return java.util.Collections.unmodifiableMap(ordered);
    }

    /**
     * The parent-row column demand for a multi-table polymorphic child field, shared by
     * {@link ChildField.InterfaceField} and {@link ChildField.UnionField} (identical shape): the
     * parent's source key, which is what a load over the participants binds its key from, whatever
     * each participant's correlation is.
     */
    static List<ColumnRef> polymorphicParentRowColumns(SourceKey parentSourceKey) {
        return List.copyOf(parentSourceKey.columns());
    }
}
