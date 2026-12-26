package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Objects;

/**
 * The fetcher of a field the store states at several occurrences: graphql-java wires one fetcher per
 * field, so the fetcher finds the occurrence a fetch serves and calls that occurrence's method.
 *
 * <p>The occurrence is read off the execution path, as the store spells its coordinate: the type it
 * starts at, the nearest table-bound type above the field or else the root, then each field from there
 * down by its declared name, list positions dropped. An alias names a response key and not a field, and
 * a fragment or an interface changes neither, so every way of selecting the field reaches the same
 * coordinate. The path is read upward from the field, and the first coordinate it spells that is one of
 * the field's occurrences is the one: the nearest start above the field is the one its coordinate names,
 * and no nearer step spells another occurrence's coordinate, since every occurrence starts at a
 * table-bound type or a root. A path spelling none is a generator bug.
 *
 * <pre>{@code
 * public static Object events(DataFetchingEnvironment env) {
 *     String occurrence = occurrence$(env, Set.of("Archive.history.events", "Stream.history.events"));
 *     return switch (occurrence) {
 *         case "Archive.history.events" -> events$Archive$history(env);
 *         case "Stream.history.events" -> events$Stream$history(env);
 *         default -> throw new IllegalStateException("...");
 *     };
 * }
 * }</pre>
 */
public final class OccurrenceDispatch {

    private OccurrenceDispatch() {}

    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName STEP = ClassName.get("graphql.execution", "ExecutionStepInfo");
    private static final ClassName SET = ClassName.get("java.util", "Set");

    /** The helper reading the execution path into an occurrence coordinate. */
    public static final String HELPER = "occurrence$";

    /** One occurrence a fetcher dispatches to: its coordinate and the method serving it. */
    public record Arm(String coordinate, String method) {
        public Arm {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(method, "method");
        }
    }

    /**
     * The name of an occurrence's method: the field's, then each segment of the coordinate before the
     * field's own, so two occurrences of one field never share one.
     */
    public static String methodName(String fieldName, String coordinate) {
        var segments = coordinate.split("\\.");
        var name = new StringBuilder(fieldName);
        for (int i = 0; i < segments.length - 1; i++) {
            name.append('$').append(segments[i]);
        }
        return name.toString();
    }

    /** {@code typeName.fieldName}'s fetcher: the method of the occurrence the execution path names. */
    public static MethodSpec dispatch(String typeName, String fieldName, List<Arm> arms) {
        var coordinates = CodeBlock.join(arms.stream().map(arm -> CodeBlock.of("$S", arm.coordinate())).toList(), ", ");
        var body = CodeBlock.builder()
            .addStatement("$T occurrence = $L(env, $T.of($L))", String.class, HELPER, SET, coordinates)
            .add("return switch (occurrence) {\n")
            .indent();
        for (var arm : arms) {
            body.add("case $S -> $L(env);\n", arm.coordinate(), arm.method());
        }
        body.add("default -> throw new $T($S + occurrence);\n", IllegalStateException.class,
            "Graphitron generator bug: the store states no occurrence of " + typeName + "." + fieldName + " at ");
        body.unindent().add("};\n");
        return MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addCode(body.build())
            .build();
    }

    /**
     * {@code occurrence$(env, coordinates)}: the coordinate among {@code coordinates} the execution path
     * spells, read upward from the field, or the whole path from the root where it spells none.
     */
    public static MethodSpec helper() {
        return MethodSpec.methodBuilder(HELPER)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(String.class)
            .addParameter(ENV, "env")
            .addParameter(com.palantir.javapoet.ParameterizedTypeName.get(SET, ClassName.get(String.class)),
                "coordinates")
            .addStatement("$T path = null", String.class)
            .addStatement("$T coordinate = null", String.class)
            .beginControlFlow("for ($T step = env.getExecutionStepInfo(); step != null && step.getFieldDefinition() != null;"
                + " step = step.getParent())", STEP)
            .addStatement("if (step.getPath().isListSegment()) continue")
            .addStatement("path = path == null ? step.getFieldDefinition().getName() : step.getFieldDefinition().getName()"
                + " + $S + path", ".")
            .addStatement("coordinate = step.getObjectType().getName() + $S + path", ".")
            .addStatement("if (coordinates.contains(coordinate)) return coordinate")
            .endControlFlow()
            .addStatement("return coordinate")
            .build();
    }
}
