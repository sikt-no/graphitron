package no.sikt.graphitron.emit;

import org.jooq.Field;
import org.jooq.Records;

import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE_PARAMETER;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

/**
 * {@link RoutineStepEmitter}'s query: the call a step of a join path makes where it steps through a
 * table-valued routine ({@code graphitron_join_path_step_routine}), with what binds each of its
 * parameters ({@code graphitron_join_path_step_parameter}), as a correlated field any reader of a
 * path's steps nests at the step's own key. A step calling no routine nests no call.
 */
public final class RoutineStepQuery {

    private RoutineStepQuery() {}

    /**
     * The routine a step calls: the generated class and method its call is made through, and each of
     * its parameters in the call's order.
     */
    public record Call(String routinesClassName, String methodName, List<Parameter> parameters) {
        public Call {
            Objects.requireNonNull(routinesClassName, "routinesClassName");
            Objects.requireNonNull(methodName, "methodName");
            parameters = List.copyOf(parameters);
        }
    }

    /**
     * One parameter of a routine step's call, in the call's order: its name in the generated call,
     * its bound Java type in {@code Class.getName()}'s spelling, and what binds it, a column of the
     * table the step departs ({@code columnJavaName}, the column's generated field name) or an
     * argument of the field ({@code argumentPath}, the names from the argument down to the argument
     * or input field binding it). Exactly one of the two is stated.
     */
    public record Parameter(String name, String bindingType, String columnJavaName, List<String> argumentPath) {
        public Parameter {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(bindingType, "bindingType");
            argumentPath = List.copyOf(argumentPath);
        }

        /** Whether a column of the table the step departs binds the parameter. */
        public boolean fromColumn() {
            return columnJavaName != null;
        }
    }

    /**
     * The call of the step at {@code position} of the path of {@code coordinate} toward
     * {@code targetType}: one element where the step calls a routine, none where it does not.
     */
    public static Field<List<Call>> at(Field<String> graph, Field<String> coordinate, Field<String> targetType,
                                       Field<Integer> position) {
        var r = GRAPHITRON_JOIN_PATH_STEP_ROUTINE.as("step_routine");
        var sr = SQL_ROUTINE.as("step_routine_catalog");
        var p = GRAPHITRON_JOIN_PATH_STEP_PARAMETER.as("step_parameter");
        var rp = SQL_ROUTINE_PARAMETER.as("step_routine_parameter");
        var pc = GRAPHITRON_JOIN_PATH_STEP_PARAMETER_COLUMN.as("step_parameter_column");
        var c = SQL_COLUMN.as("step_parameter_from_column");
        var pa = GRAPHITRON_JOIN_PATH_STEP_PARAMETER_ARGUMENT.as("step_parameter_argument");
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP.as("step_parameter_argument_step");
        var path = multiset(select(st.NAME).from(st)
                .where(st.GRAPH_NAME.eq(pa.GRAPH_NAME), st.COORDINATE.eq(pa.ARGUMENT_COORDINATE))
                .orderBy(st.DEPTH))
            .convertFrom(rs -> rs.map(Records.mapping(name -> name)));
        var parameters = multiset(select(p.PARAMETER_NAME, rp.BINDING_TYPE, c.JOOQ_NAME, path)
                .from(p)
                .join(rp).on(rp.SOURCE_NAME.eq(r.ROUTINE_SOURCE_NAME), rp.TABLE_SCHEMA.eq(r.TABLE_SCHEMA),
                    rp.ROUTINE_NAME.eq(r.ROUTINE_NAME), rp.POSITION.eq(p.PARAMETER_POSITION))
                .leftJoin(pc).on(pc.GRAPH_NAME.eq(p.GRAPH_NAME), pc.COORDINATE.eq(p.COORDINATE),
                    pc.TARGET_TYPE.eq(p.TARGET_TYPE), pc.POSITION.eq(p.POSITION),
                    pc.PARAMETER_POSITION.eq(p.PARAMETER_POSITION))
                .leftJoin(c).on(c.SOURCE_NAME.eq(pc.FROM_SOURCE_NAME), c.TABLE_SCHEMA.eq(pc.FROM_SCHEMA),
                    c.TABLE_NAME.eq(pc.FROM_TABLE), c.COLUMN_NAME.eq(pc.FROM_COLUMN))
                .leftJoin(pa).on(pa.GRAPH_NAME.eq(p.GRAPH_NAME), pa.COORDINATE.eq(p.COORDINATE),
                    pa.TARGET_TYPE.eq(p.TARGET_TYPE), pa.POSITION.eq(p.POSITION),
                    pa.PARAMETER_POSITION.eq(p.PARAMETER_POSITION))
                .where(p.GRAPH_NAME.eq(r.GRAPH_NAME), p.COORDINATE.eq(r.COORDINATE), p.TARGET_TYPE.eq(r.TARGET_TYPE),
                    p.POSITION.eq(r.POSITION))
                .orderBy(p.PARAMETER_POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(Parameter::new)));
        return multiset(select(sr.ROUTINES_CLASS_FQN, sr.ROUTINES_METHOD_NAME, parameters)
                .from(r)
                .join(sr).on(sr.SOURCE_NAME.eq(r.ROUTINE_SOURCE_NAME), sr.TABLE_SCHEMA.eq(r.TABLE_SCHEMA),
                    sr.ROUTINE_NAME.eq(r.ROUTINE_NAME))
                .where(r.GRAPH_NAME.eq(graph), r.COORDINATE.eq(coordinate), r.TARGET_TYPE.eq(targetType),
                    r.POSITION.eq(position)))
            .convertFrom(rs -> rs.map(Records.mapping(Call::new)));
    }
}
