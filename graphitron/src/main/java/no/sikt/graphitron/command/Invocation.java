package no.sikt.graphitron.command;

/**
 * The launcher's delivery axis: how the entry point hands work to the composition, as data on
 * the command rather than emitter control flow. It decides the launcher unit's <em>interface</em>,
 * not only its body: a direct launcher takes the one resolved {@code DSLContext}, the batched
 * child arm its keys, a reentry companion the keys its entry point captured. The composition
 * fragment itself is shared: one select chain, with the arm deciding whether {@code dsl} is bound
 * by a parameter or the batch method's own declaration.
 */
public sealed interface Invocation {

    /** The entry point calls the launcher once; the composition runs against one delivery. */
    record Direct() implements Invocation {}

    /**
     * The DataLoader-batched delivery: the entry point registers a loader keyed by the
     * coordinate's {@link no.sikt.graphitron.rewrite.model.SourceKey} and the launcher takes
     * the batch's keys, joining them in as the parent-input VALUES derived table and scattering
     * results back per key by the {@code __idx__} column (arm-entailed, constant for this
     * delivery, so no extras slot carries it). {@code sourceKey} decides the keys parameter's
     * element type and the VALUES cell extraction; {@code loader} decides the keys container
     * ({@code List} positional vs {@code Set} mapped) and the entry point's dispatch, borrowed
     * whole so the row and the loader wiring read one fact.
     */
    record Batched(no.sikt.graphitron.rewrite.model.SourceKey sourceKey,
                   no.sikt.graphitron.rewrite.model.LoaderRegistration loader) implements Invocation {
        public Batched {
            java.util.Objects.requireNonNull(sourceKey, "sourceKey");
            java.util.Objects.requireNonNull(loader, "loader");
        }
    }

    /**
     * The reentry delivery: the entry point produces the keys itself, then calls the launcher
     * once with them to re-select the payload. A mutation entry point runs the write (the
     * transaction, the dialect guard, the {@code RETURNING} key capture). Payload-free by
     * design: the keys parameter's element type derives from the {@link LaunchSource.Reentry}
     * correlation, the list lift from the result shape, and the {@code dsl} binding from the
     * shell's dsl-declaration fragment, so every fact this arm would carry already rides another
     * axis.
     */
    record ReturningKeyed() implements Invocation {}
}
