package no.sikt.graphitron.command;

/**
 * The launcher's delivery axis: how the entry point hands work to the composition, as data on
 * the command rather than emitter control flow. It decides the launcher unit's <em>interface</em>,
 * not only its body. A direct launcher, the one arm left, takes the one resolved
 * {@code DSLContext}; a batched child is the store's load and launches through no row.
 */
public sealed interface Invocation {

    /** The entry point calls the launcher once; the composition runs against one delivery. */
    record Direct() implements Invocation {}

}
