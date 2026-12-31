package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Condition;
import org.jooq.impl.DSL;

import java.util.List;

/**
 * Narrows films to the titles a list names, taken at a parameter declared as a {@code List}, which
 * takes it, or as an {@code Iterable}, which graphitron builds no list as and refuses as
 * {@code PARAMETER_MISMATCH}. Never called.
 */
public final class ParameterContainerConditions {

    private ParameterContainerConditions() {}

    public static Condition titledAmongList(Film film, List<String> titles) {
        return titles == null ? DSL.noCondition() : film.TITLE.in(titles);
    }

    public static Condition titledAmongIterable(Film film, Iterable<String> titles) {
        return DSL.noCondition();
    }
}
