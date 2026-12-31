package no.sikt.graphitron.model.run;

/**
 * What a capture does about a graph name the store already records against another base directory.
 * The caller says which, knowing whose store it writes.
 */
public enum HeldGraphName {

    /**
     * The name is this run's now, and its rows replace the other directory's. For a store one
     * workspace owns: a moved checkout, or worktrees sharing one, name the same graph from
     * another directory.
     */
    TAKE_OVER,

    /**
     * The capture fails with {@link GraphNameHeldException} before it writes a row. For a store
     * holding projects from anywhere, where one name in two directories is two graphs.
     */
    REFUSE
}
