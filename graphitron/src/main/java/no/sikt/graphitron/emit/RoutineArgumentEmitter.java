package no.sikt.graphitron.emit;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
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
 * as the store states its value reaches the parameter, converted by {@link ArgumentConversion}: the
 * value at the end of the stored path, null wherever an input object on the way is absent, an enum
 * value as its constant, a list copied into the array the routine takes, a node id decoded by a helper
 * into the key column the parameter takes, and a generated scalar's value decoded and checked once per
 * call ({@link GeneratedScalarDecodeEmitter}), its component read off the record.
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
        Function<String, IllegalStateException> bug = what -> bug(argument, coordinate, what);
        var out = new ArrayList<CodeBlock>();
        ArgumentConversion.Element element = switch (argument.extraction()) {
            case "AS_SENT" -> new ArgumentConversion.Element.AsSent();
            case "ENUM_VALUE_OF" -> new ArgumentConversion.Element.EnumValueOf();
            case "SCALAR_COMPONENT" -> {
                var component = argument.component().orElseThrow(() -> bug.apply(
                    "takes a generated scalar's component the store does not name"));
                var scalar = argument.scalar().orElseThrow(() -> bug.apply("takes component "
                    + component + " of " + String.join(".", path) + ", which the store states no decode for"));
                var record = GeneratedScalarDecodeEmitter.local(scalar);
                if (decodedScalars.add(scalar.coordinate())) {
                    out.addAll(GeneratedScalarDecodeEmitter.statements(scalar, record,
                        GeneratedScalarEmitter.className(runtime.outputPackage())));
                }
                yield new ArgumentConversion.Element.ScalarComponent(GeneratedScalarDecodeEmitter.component(record, component));
            }
            case "NODE_ID_RECORD" -> {
                var keyValue = argument.decode().orElseThrow(() -> bug.apply(
                    "takes a node id the store states no KEY_VALUE shape for, which the build refuses"));
                var decoded = keyValue.constructed().isPresent()
                    ? BuildQuery.Result.Decoded.constructed(keyValue.constructed().get().nodeTypeName(), "KEY_VALUE",
                        keyValue.constructed().get().keyPosition(), argument.javaTypeName())
                    : new BuildQuery.Result.Decoded(List.of(decodes.apply(argument)), "KEY_VALUE",
                        Optional.of(keyValue.columnJavaName()), argument.javaTypeName());
                var helper = "decode" + coordinate.replaceAll("[^A-Za-z0-9]", "_") + "_" + position;
                helpers.add(NodeIdDecodeEmitter.parameterHelper(helper, type, decoded, runtime));
                yield new ArgumentConversion.Element.NodeIdRecord(helper);
            }
            case "BUILT" -> throw bug.apply("takes an input object built into its class, which"
                + " the build refuses as PARAMETER_MISMATCH: a routine parameter takes one value");
            default -> throw bug.apply("is read " + argument.extraction() + ", which no routine parameter is");
        };
        out.addAll(ArgumentConversion.declare(element, ArgumentConversion.container(argument.container(), bug),
            type, local, (declared, name) -> ArgumentReads.value(declared, name, path), bug));
        return out;
    }

    private static IllegalStateException bug(Argument argument, String coordinate, String what) {
        return new IllegalStateException("Graphitron generator bug (routine arguments): parameter "
            + argument.parameterName() + " of " + coordinate + " " + what);
    }
}
