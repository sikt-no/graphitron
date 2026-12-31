package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/**
 * Condition methods a {@code @condition} cannot call though each returns a {@code Condition}:
 * {@link #instanceTitled} is an instance method, {@link #untabled} takes no table, and
 * {@link #notAStep} is two declarations a path step's {@code method(source, target)} reaches
 * neither of. {@link #titled} is the near miss. Never called.
 */
public final class UnfitConditions {

    public UnfitConditions() {}

    public Condition instanceTitled(Film film, String title) {
        return film.TITLE.eq(title);
    }

    public static Condition untabled(String title) {
        return DSL.noCondition();
    }

    public static Condition titled(Film film, String title) {
        return film.TITLE.eq(title);
    }

    public static Condition notAStep(Film film, String title) {
        return film.TITLE.eq(title);
    }

    public static Condition notAStep(Film film, Integer length) {
        return DSL.noCondition();
    }
}
