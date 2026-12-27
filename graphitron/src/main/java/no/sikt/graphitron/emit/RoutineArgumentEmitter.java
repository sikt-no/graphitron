package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.emit.RoutineArgumentQuery.Argument;
import no.sikt.graphitron.render.CatalogRefs;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Emits the reads of a root {@code @routine} call's arguments, from {@link RoutineArgumentQuery}'s
 * rows, for a routine write ({@link RoutineWriteEmitter}) and a routine read ({@link RootReadEmitter})
 * alike: each argument read off the request into a local of its parameter's name, ahead of the call,
 * as the store states its value reaches the parameter.
 *
 * <ul>
 *   <li>{@code AS_SENT}: the value at the end of the stored path, null wherever an input object on
 *       the way is absent;</li>
 *   <li>{@code ENUM_VALUE_OF}: the value's name as the constant of the parameter's enum;</li>
 *   <li>{@code ENUM_VALUE_OF_EACH}: each element's name so, into an array of them;</li>
 *   <li>{@code LIST_TO_ARRAY}: a list copied into an array of the parameter's component type, in the
 *       list's order, graphql-java handing a list over as a {@code java.util.List}, which the
 *       routine's array parameter does not take;</li>
 *   <li>{@code NODE_ID_RECORD}: a node id read as it arrives and decoded by a helper into the key
 *       column the parameter takes, a malformed id a client error and an absent one null;</li>
 *   <li>{@code SCALAR_COMPONENT}: a generated scalar's value decoded and checked once per call
 *       ({@link GeneratedScalarDecodeEmitter}), and the component read off the record.</li>
 * </ul>
 *
 * <p>The rest is what the build refuses, so meeting it is a generator bug: a parameter nothing fills
 * ({@code PARAMETER_UNFILLED}), an input object built into a class ({@code PARAMETER_MISMATCH}, a
 * routine parameter taking one value), a path read through a list above its last step, and a node id
 * with no {@code KEY_VALUE} shape.
 */
public final class RoutineArgumentEmitter {

    private RoutineArgumentEmitter() {}

    /**
     * The statements reading every argument, in declaration order; the locals the call names, one
     * per parameter; and the helpers the reads call, each node id's decode, which the caller adds to
     * the class beside the method holding the reads.
     */
    public record Rendered(List<CodeBlock> reads, List<CodeBlock> arguments, List<MethodSpec> helpers) {
        public Rendered {
            reads = List.copyOf(reads);
            arguments = List.copyOf(arguments);
            helpers = List.copyOf(helpers);
        }
    }

    /**
     * Renders the reads of {@code arguments}, the routine parameters of the producer at
     * {@code coordinate}, which names the helpers and every generator-bug message.
     *
     * @param taken    the names of the method the reads go into, which a parameter's local must not
     *                 shadow; a parameter of such a name is read into {@code <name>Parameter}
     * @param decodes  the decode of a node id argument, resolved for its {@link RoutineArgumentQuery.KeyValue}
     * @param runtime  the generated runtime a node id is decoded through, whose output package places
     *                 the generated scalars a component is decoded by
     */
    public static Rendered render(String coordinate, List<Argument> arguments, Set<String> taken,
            Function<Argument, NodeIdDecodeQuery.Decode> decodes, NodeIdDecodeEmitter.Runtime runtime) {
        var reads = new ArrayList<CodeBlock>();
        var locals = new ArrayList<CodeBlock>();
        var helpers = new ArrayList<MethodSpec>();
        // The generated scalar arguments decoded so far: each once per call, however many of its
        // components the routine takes.
        var decodedScalars = new HashSet<String>();
        for (int position = 0; position < arguments.size(); position++) {
            var argument = arguments.get(position);
            var local = taken.contains(argument.parameterName())
                ? argument.parameterName() + "Parameter" : argument.parameterName();
            reads.addAll(read(coordinate, argument, position, local, decodes, runtime, helpers, decodedScalars));
            locals.add(CodeBlock.of("$L", local));
        }
        return new Rendered(reads, locals, helpers);
    }

    private static List<CodeBlock> read(String coordinate, Argument argument, int position, String local,
            Function<Argument, NodeIdDecodeQuery.Decode> decodes, NodeIdDecodeEmitter.Runtime runtime,
            List<MethodSpec> helpers, Set<String> decodedScalars) {
        var path = argument.pathNames();
        if (path.isEmpty() || argument.extraction() == null) {
            throw bug(argument, coordinate, "has no fill, which the build refuses as PARAMETER_UNFILLED");
        }
        if (argument.lists().stream().anyMatch(i -> i < path.size() - 1)) {
            throw bug(argument, coordinate, "is read through a list along " + String.join(".", path)
                + ", which the build refuses");
        }
        var type = CatalogRefs.decodeBindingType(argument.javaTypeName());
        return switch (argument.extraction()) {
            case "AS_SENT", "ENUM_VALUE_OF", "ENUM_VALUE_OF_EACH", "LIST_TO_ARRAY" ->
                asTaken(argument.extraction(), type, local, path, what -> bug(argument, coordinate, what));
            case "SCALAR_COMPONENT" -> {
                var component = argument.component().orElseThrow(() -> bug(argument, coordinate,
                    "takes a generated scalar's component the store does not name"));
                var scalar = argument.scalar().orElseThrow(() -> bug(argument, coordinate, "takes component "
                    + component + " of " + String.join(".", path) + ", which the store states no decode for"));
                var record = GeneratedScalarDecodeEmitter.local(scalar);
                var out = new ArrayList<CodeBlock>();
                if (decodedScalars.add(scalar.coordinate())) {
                    out.addAll(GeneratedScalarDecodeEmitter.statements(scalar, record,
                        GeneratedScalarEmitter.className(runtime.outputPackage())));
                }
                out.add(CodeBlock.of("$T $L = $L", type, local, GeneratedScalarDecodeEmitter.component(record, component)));
                yield out;
            }
            case "NODE_ID_RECORD" -> {
                var keyValue = argument.decode().orElseThrow(() -> bug(argument, coordinate,
                    "takes a node id the store states no KEY_VALUE shape for, which the build refuses"));
                var decoded = keyValue.constructed().isPresent()
                    ? BuildQuery.Result.Decoded.constructed(keyValue.constructed().get().nodeTypeName(), "KEY_VALUE",
                        keyValue.constructed().get().keyPosition(), argument.javaTypeName())
                    : new BuildQuery.Result.Decoded(List.of(decodes.apply(argument)), "KEY_VALUE",
                        Optional.of(keyValue.columnJavaName()), argument.javaTypeName());
                var helper = "decode" + coordinate.replaceAll("[^A-Za-z0-9]", "_") + "_" + position;
                helpers.add(NodeIdDecodeEmitter.parameterHelper(helper, type, decoded, runtime));
                yield ArgumentReads.decoded(type, local, path, helper);
            }
            case "BUILT" -> throw bug(argument, coordinate, "takes an input object built into its class, which"
                + " the build refuses as PARAMETER_MISMATCH: a routine parameter takes one value");
            default -> throw bug(argument, coordinate, "is read " + argument.extraction()
                + ", which no routine parameter is");
        };
    }

    /**
     * The statements reading a routine parameter's argument off the request into {@code local} of the
     * parameter's {@code type}, at {@code path}, for the extractions a value read as it is reaches a
     * routine parameter by: {@code AS_SENT}, {@code ENUM_VALUE_OF}, {@code ENUM_VALUE_OF_EACH} and
     * {@code LIST_TO_ARRAY}. A root routine's parameter and a routine step's ({@link RoutineStepEmitter})
     * are read alike.
     *
     * @param bug the generator bug to throw, given what is wrong
     */
    static List<CodeBlock> asTaken(String extraction, TypeName type, String local, List<String> path,
                                   Function<String, IllegalStateException> bug) {
        return switch (extraction) {
            case "AS_SENT" -> List.of(ArgumentReads.value(type, local, path));
            case "ENUM_VALUE_OF", "ENUM_VALUE_OF_EACH" -> ArgumentReads.enumConstant(type, local, path);
            case "LIST_TO_ARRAY" -> {
                if (!(type instanceof ArrayTypeName array)) {
                    throw bug.apply("takes a list copied into an array, and its class " + type + " is no array");
                }
                yield ArgumentReads.array(array, local, path);
            }
            default -> throw bug.apply("is read " + extraction + ", which is not a value read as it is");
        };
    }

    private static IllegalStateException bug(Argument argument, String coordinate, String what) {
        return new IllegalStateException("Graphitron generator bug (routine arguments): parameter "
            + argument.parameterName() + " of " + coordinate + " " + what);
    }
}
