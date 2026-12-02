package no.sikt.graphitron.command;

import java.util.Objects;

/**
 * A reference to a coordinate's condition glue method as a WHERE-clause contribution: the
 * {@code <Parent>Conditions.<field>Condition(<alias>, <argsMap>[, env][, dsl][, keys])} call a consumer
 * composes into its query. {@code takesEnv} is the glue signature's env-appending fork,
 * resolved from the condition row's own {@code readsRequestContext()} at produce time, and
 * {@code takesDsl} its {@code dsl}-appending fork, resolved from {@code readsSession()}: a
 * session-reading glue reads the handle off the executing connection, so the call site passes the
 * statement's {@code dsl}. {@code takesKeys} is its {@code keys}-appending fork: a batched child's
 * glue whose condition takes the batch's parent keys, which the rows method passes as it holds them.
 * A batched rows method's call reads all three off the store's condition signature. Carrying the pre-resolved booleans here keeps the renderer free of the
 * model predicates the folds derive from, and single-sources the facts on the condition relation
 * (the projection producer copies the row's answer, it never recomputes it from filters).
 *
 * <p>Shared command vocabulary: the projection command's correlated subqueries reference glue
 * through this record, and the launcher command's WHERE slot takes the same shape.
 */
public record GlueCall(UnitMethodRef method, boolean takesEnv, boolean takesDsl, boolean takesKeys) {

    public GlueCall {
        Objects.requireNonNull(method, "method");
    }

    /** A call to a glue method that takes no batch keys: a root's, a projection's or a probe's. */
    public GlueCall(UnitMethodRef method, boolean takesEnv, boolean takesDsl) {
        this(method, takesEnv, takesDsl, false);
    }
}
