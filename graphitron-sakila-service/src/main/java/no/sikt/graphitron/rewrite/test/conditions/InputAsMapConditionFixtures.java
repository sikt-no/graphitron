package no.sikt.graphitron.rewrite.test.conditions;

import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fixture for the refusal of a map wherever an input object binds, at a {@code @condition}: methods
 * taking an input object as the map graphql-java delivers, as {@code Object}, as a list or a set of
 * maps, and a record whose member takes a nested input object as a map, each of which graphitron
 * refuses in favour of a record or a bean. Read by fact documents only; no schema serves them.
 */
public final class InputAsMapConditionFixtures {

    private InputAsMapConditionFixtures() {}

    public static Condition byMap(Table<?> table, Map<String, Object> filter) {
        return DSL.noCondition();
    }

    public static Condition byObject(Table<?> table, Object filter) {
        return DSL.noCondition();
    }

    public static Condition byMaps(Table<?> table, List<Map<String, Object>> filters) {
        return DSL.noCondition();
    }

    public static Condition byMapSet(Table<?> table, Set<Map<String, Object>> filters) {
        return DSL.noCondition();
    }

    public static Condition byMapMember(Table<?> table, MapMemberFilter filter) {
        return DSL.noCondition();
    }

    /** The input field's own condition, taking the input object it sits on as the delivered map. */
    public static Condition innerByMap(Table<?> table, Map<String, Object> inner) {
        return DSL.noCondition();
    }

    /** The near miss: the same input field's input object taken as a record. */
    public static Condition innerByRecord(Table<?> table, FilmTitleFilter inner) {
        return DSL.noCondition();
    }
}
