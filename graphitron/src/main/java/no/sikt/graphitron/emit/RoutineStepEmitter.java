package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.render.CatalogRefs;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits a step of a join path that calls a table-valued routine, from {@link RoutineStepQuery}'s
 * call: the routine's result read as a table under the step's alias, each parameter bound from a
 * column of the table the step departs, which makes the call once per row of that table, or from an
 * argument of the field, read off the request ahead of the statement as the store states its value
 * reaches the parameter ({@code graphitron_occurrence_binding_extraction}), an enum value as its
 * constant and a list copied into the array the parameter takes, as a root routine's argument is
 * ({@link ArgumentConversion}). The step is joined laterally,
 * its arguments reading the alias to its left, so a row the call answers nothing for is no row:
 *
 * <pre>{@code
 * Integer hop1_pMinLength = env.getArgument("minLength");
 * FilmsForActor hop1 = Routines.filmsForActor(target.ACTOR_ID, DSL.val(hop1_pMinLength, Integer.class)).as("hop1");
 * ...
 * .crossJoin(DSL.lateral(hop1))
 * }</pre>
 *
 * <p>Nothing here knows what the path is a path of: any statement joining a path's steps in order
 * declares the step and joins it this way.
 */
public final class RoutineStepEmitter {

    private RoutineStepEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");

    /**
     * The statements declaring the step: each argument parameter's read into a local named after the
     * step's alias and the parameter, then the call aliased {@code alias}, of the generated table class
     * {@code tableClass}, each column parameter read off {@code previous}, the alias of the table the
     * step departs.
     *
     * @param coordinate names the step's occurrence in a generator-bug message
     */
    public static CodeBlock declare(String coordinate, RoutineStepQuery.Call call, ClassName tableClass,
                                    String alias, String previous) {
        return declare(coordinate, call, tableClass, alias, CodeBlock.of("$S", alias), previous, ArgumentReads::value);
    }

    /** How a statement declares a local from the value at an argument path. */
    @FunctionalInterface
    interface Reads {
        CodeBlock declare(TypeName type, String local, List<String> path);
    }

    /**
     * {@link #declare(String, RoutineStepQuery.Call, ClassName, String, String)}, where the table's SQL
     * alias is the expression {@code as} rather than the local's own name, and each argument is read by
     * {@code reads}.
     */
    static CodeBlock declare(String coordinate, RoutineStepQuery.Call call, ClassName tableClass, String alias,
                             CodeBlock as, String previous, Reads argument) {
        var reads = CodeBlock.builder();
        var arguments = new ArrayList<CodeBlock>();
        for (var parameter : call.parameters()) {
            if (parameter.fromColumn()) {
                arguments.add(CodeBlock.of("$L.$L", previous, parameter.columnJavaName()));
                continue;
            }
            if (parameter.argumentPath().isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (routine step): parameter "
                    + parameter.name() + " of the routine " + coordinate + " steps through is bound by neither a"
                    + " column nor an argument the store states");
            }
            if (parameter.extraction() == null) {
                throw new IllegalStateException("Graphitron generator bug (routine step): parameter "
                    + parameter.name() + " of the routine " + coordinate + " steps through is bound by an argument"
                    + " the store states no extraction for");
            }
            var type = CatalogRefs.decodeBindingType(parameter.bindingType());
            String local = alias + "_" + parameter.name();
            java.util.function.Function<String, IllegalStateException> bug = what -> new IllegalStateException(
                "Graphitron generator bug (routine step): parameter " + parameter.name() + " of the routine "
                + coordinate + " steps through " + what);
            // Read as the store states the value reaches the parameter, as a root routine's is.
            ArgumentConversion.Element element = switch (parameter.extraction()) {
                case "AS_SENT" -> new ArgumentConversion.Element.AsSent();
                case "ENUM_VALUE_OF" -> new ArgumentConversion.Element.EnumValueOf();
                default -> throw bug.apply("is read " + parameter.extraction()
                    + ", which the build defers at a routine step");
            };
            ArgumentConversion.declare(element, ArgumentConversion.container(parameter.container(), bug), type, local,
                    (declared, name) -> argument.declare(declared, name, parameter.argumentPath()), bug)
                .forEach(reads::addStatement);
            // The Field overload, as every other argument of a correlated call is a Field.
            arguments.add(CodeBlock.of("$T.val($L, $T.class)", DSL, local, type.box()));
        }
        return reads.addStatement("$T $L = $T.$L($L).as($L)", tableClass, alias,
                ClassName.bestGuess(call.routinesClassName()), call.methodName(), CodeBlock.join(arguments, ", "),
                as)
            .build();
    }

    /** The step's join: lateral, so its call's arguments may read the aliases to its left. */
    public static CodeBlock join(String alias) {
        return CodeBlock.of(".crossJoin($T.lateral($L))", DSL, alias);
    }
}
