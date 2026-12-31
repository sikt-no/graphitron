package no.sikt.graphitron.command;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;

import java.util.List;
import java.util.Objects;

/**
 * One SELECT-list expression. Arms are SQL shapes, never reasons: two terms that render to the
 * same SQL shape use the same arm.
 */
public sealed interface SelectTerm {

    /**
     * A correlated single-column subselect over a {@code @reference} path:
     * {@code DSL.select(<terminal>.<COL>)...}, capped {@code .limit(1)} so it cannot multiply the
     * rows of the statement that projects it. {@code path} is non-empty and {@code correlation}
     * non-null.
     */
    record ScalarSubselect(
        List<JoinStep> path,
        ParentCorrelation correlation,
        ColumnRef terminal
    ) implements SelectTerm {
        public ScalarSubselect {
            path = List.copyOf(path);
            if (path.isEmpty()) {
                throw new IllegalArgumentException("ScalarSubselect requires a non-empty path");
            }
            Objects.requireNonNull(correlation, "correlation");
            Objects.requireNonNull(terminal, "terminal");
        }
    }
}
