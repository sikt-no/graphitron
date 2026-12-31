package no.sikt.graphitron.rewrite.test.conditions;

import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/**
 * A condition method taking the request's environment, which graphitron does not hand to code of
 * yours. Never called.
 */
public final class EnvironmentConditionFixtures {

    private EnvironmentConditionFixtures() {}

    public static Condition shouted(Film film, DataFetchingEnvironment env) {
        return DSL.noCondition();
    }
}
