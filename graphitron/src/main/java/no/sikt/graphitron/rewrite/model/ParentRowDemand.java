package no.sikt.graphitron.rewrite.model;

import java.util.List;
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
 * <p>Implementers: the single-table {@link ChildField.TableInterfaceField}, whose demand is its FK hop's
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
     * row by base name. Never {@code null}.
     */
    List<ColumnRef> parentRowColumns();
}
