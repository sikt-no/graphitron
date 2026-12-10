package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Emits a service call's fills from one row of {@link FillQuery}: the value each parameter of the
 * method is called with, in position order. It writes inside the body the frame calls, so it reads
 * the body's own names: {@code env} for the fetch, {@code dsl} for the jOOQ context, and under an
 * object {@code keys} for the batch.
 *
 * <pre>{@code
 * Integer limit = env.getArgument("limit");
 * @SuppressWarnings("unchecked") List<Integer> ids = env.getArgument("input") instanceof Map<?, ?> map1
 *     ? (List<Integer>) map1.get("ids") : null;
 * String userId = (String) graphitronContext(env).getContextArgument(env, "userId");
 * FilmKeySummary summary = OwnedConnections.sessionHandle(dsl, "Query.callPrincipal");
 * ...
 * Service.method(dsl, limit, ids, userId, summary)
 * }</pre>
 *
 * <p>A value the wire hands over as the parameter takes it is passed as it is: the jOOQ context, a
 * context value, the session handle or one of its members, the batch's keys where the parameter
 * takes them in the frame's shape, and an argument or input field of a scalar type, read null-safe
 * through the input objects above it. An enum arrives as its runtime value's string, so it is
 * passed as it is into a {@code String} and through {@code valueOf} into a Java enum. Anything else
 * has to be built into the parameter's type first, an input object into a class, a node id into its
 * key, keys into another shape, and this emitter does not build: it says which parameter needs
 * building and why, and emits nothing.
 */
public final class FillEmitter {

    private FillEmitter() {}

    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName STRING = ClassName.get("java.lang", "String");
    /** The landing types a fill reads as they arrive: an enum arrives as its runtime value's string. */
    private static final Set<String> SCALAR_OR_ENUM = Set.of("SCALAR", "ENUM");
    private static final String CONFIGURATION = "org.jooq.Configuration";
    /** The body's own names, which a local named after a parameter must not shadow. */
    private static final Set<String> TAKEN = Set.of("env", "dsl", "keys", "batch", "first");

    /**
     * The generated runtime the fills read through: the request context's value under a key, the
     * mounted session handle, and one member of it, the last two guarded with the field's coordinate.
     */
    public record Runtime(Function<String, CodeBlock> contextArgument,
                          Function<String, CodeBlock> sessionHandle,
                          BiFunction<String, String, CodeBlock> sessionMember,
                          NodeIdDecodeEmitter.Runtime decode) {
        public Runtime {
            Objects.requireNonNull(contextArgument, "contextArgument");
            Objects.requireNonNull(sessionHandle, "sessionHandle");
            Objects.requireNonNull(sessionMember, "sessionMember");
        }

        /** A runtime for fills that build nothing through a node id decode. */
        public Runtime(Function<String, CodeBlock> contextArgument, Function<String, CodeBlock> sessionHandle,
                       BiFunction<String, String, CodeBlock> sessionMember) {
            this(contextArgument, sessionHandle, sessionMember, null);
        }
    }

    /**
     * What the emitter makes of a call: its fills. A parameter it cannot fill throws, naming the
     * parameter and why: the store refuses every such call, so meeting one is a generator bug.
     */
    public sealed interface Result {
        /**
         * The locals to declare in the body, then the arguments to call the method with, and the
         * values built from an input object, into a class or a table's jOOQ record, in the order of
         * the parameters they fill, which a validating call validates.
         */
        record Emitted(List<CodeBlock> statements, List<CodeBlock> arguments, List<MethodSpec> helpers,
                       List<Built> built) implements Result {
            public Emitted {
                helpers = List.copyOf(helpers);
                statements = List.copyOf(statements);
                arguments = List.copyOf(arguments);
                built = List.copyOf(built);
            }
        }

        /**
         * A value built from an input object: the local holding it, the names from the argument down
         * to the input object, whether the local is a list of them, and what it was built into.
         */
        record Built(String local, List<String> argumentPath, boolean list, Into into) {
            public Built {
                argumentPath = List.copyOf(argumentPath);
                Objects.requireNonNull(into, "into");
            }
        }

        /** What a value was built into: a class, member by member, or a table's jOOQ record, column by column. */
        sealed interface Into {
            record AClass(BuildQuery.Build build) implements Into {}
            record ARecord(BuildQuery.RecordBuild build) implements Into {}
        }
    }

    /**
     * The fills of {@code row}'s call. {@code keysType} is the type of the frame's batch of keys
     * under an object, empty at a root.
     */
    public static Result emit(FillQuery.Row row, Optional<TypeName> keysType, Runtime runtime) {
        return emit(row, keysType, runtime, Map.of());
    }

    /**
     * The fills of {@code row}'s call, an input object made into its parameter's class as
     * {@code builds} says, by position: the helpers that make it ride along with the fills.
     */
    public static Result emit(FillQuery.Row row, Optional<TypeName> keysType, Runtime runtime,
                              Map<Integer, BuildQuery.Result> builds) {
        if (!row.complete()) {
            throw new IllegalStateException("the call at " + row.coordinate()
                + " has a parameter nothing fills, which the store reports where it is written");
        }
        var statements = new ArrayList<CodeBlock>();
        var helpers = new ArrayList<MethodSpec>();
        var built = new ArrayList<Result.Built>();
        var arguments = new ArrayList<CodeBlock>();
        // The generated scalar arguments decoded so far: each once per call, however many of its
        // components the call takes.
        var decodedScalars = new java.util.HashSet<String>();
        for (var fill : row.fills()) {
            var type = SessionIdentityRows.typeOf(fill.parameterType());
            var local = local(fill);
            switch (fill.fill()) {
                case "DSL_CONTEXT" -> arguments.add(CONFIGURATION.equals(fill.erasedClass())
                    ? CodeBlock.of("dsl.configuration()") : CodeBlock.of("dsl"));
                case "SOURCE" -> {
                    // The frame types its keys off this same parameter, so they cannot disagree; a SOURCE
                    // fill without keys is a child the store states no source for, which it refuses.
                    if (keysType.isEmpty() || !keysType.get().equals(type)) {
                        throw new IllegalStateException(row.fieldCoordinate() + ": the call takes its keys as "
                            + type + ", and the frame hands them over as "
                            + keysType.map(TypeName::toString).orElse("nothing"));
                    }
                    arguments.add(CodeBlock.of("keys"));
                }
                case "CONTEXT_KEY" -> {
                    statements.add(cast(type, local, runtime.contextArgument().apply(fill.contextKey())));
                    arguments.add(CodeBlock.of("$L", local));
                }
                case "SESSION" -> {
                    statements.add(CodeBlock.of("$T $L = $L", type, local,
                        runtime.sessionHandle().apply(row.fieldCoordinate())));
                    arguments.add(CodeBlock.of("$L", local));
                }
                case "SESSION_MEMBER" -> {
                    statements.add(CodeBlock.of("$T $L = $L", type, local,
                        runtime.sessionMember().apply(fill.sessionMember(), row.fieldCoordinate())));
                    arguments.add(CodeBlock.of("$L", local));
                }
                case "ARGUMENT" -> {
                    var landing = fill.landing().orElseThrow();
                    if (landing.component().isPresent()) {
                        // A generated scalar's component: the value is decoded and checked once, ahead
                        // of the call, and the parameter takes the component off the record.
                        var decode = landing.decode().orElseThrow(() -> unfilled(row, fill,
                            "it takes component " + landing.component().get() + " of "
                                + String.join(".", landing.path()) + ", which the store states no decode for"));
                        var record = GeneratedScalarDecodeEmitter.local(decode);
                        if (decodedScalars.add(decode.coordinate())) {
                            statements.addAll(GeneratedScalarDecodeEmitter.statements(decode, record,
                                generatedScalars(row, fill, runtime)));
                        }
                        statements.add(CodeBlock.of("$T $L = $L", type, local,
                            GeneratedScalarDecodeEmitter.component(record, landing.component().get())));
                        arguments.add(CodeBlock.of("$L", local));
                        continue;
                    }
                    if (unreadThroughList(landing, type)) {
                        throw unfilled(row, fill,
                            String.join(".", landing.path()) + " is read through a list, which only a scalar or an enum"
                                + " taken by name is here, and the store refuses it as SERVICE_ARGUMENT_PATH_UNSUPPORTED");
                    }
                    if (landing.nodeId() && builds.get(fill.position()) instanceof BuildQuery.Result.Decoded decoded) {
                        var helper = "decode" + row.coordinate().replaceAll("[^A-Za-z0-9]", "_") + "_" + fill.position();
                        helpers.add(NodeIdDecodeEmitter.parameterHelper(helper, type, decoded, runtime.decode()));
                        statements.add(ArgumentReads.value(ClassName.get(Object.class), local + "Wire", landing.path()));
                        statements.add(CodeBlock.of("$T $L = $L($LWire)", type, local, helper, local));
                        arguments.add(CodeBlock.of("$L", local));
                        continue;
                    }
                    if (landing.nodeId() && builds.get(fill.position()) instanceof BuildQuery.Result.Refused refused) {
                        throw unfilled(row, fill, refused.reason());
                    }
                    if (!landing.nodeId() && "INPUT_OBJECT".equals(landing.typeKind())) {
                        var build = builds.get(fill.position());
                        var helper = "build" + row.coordinate().replaceAll("[^A-Za-z0-9]", "_") + "_" + fill.position();
                        // A Set parameter is built as a list of its elements, which validation walks, and
                        // copied into a set keeping the list's order.
                        var asList = listOfSetElements(type);
                        var madeType = asList.orElse(type);
                        var madeLocal = asList.isPresent() ? local + "Elements" : local;
                        if (build instanceof BuildQuery.Result.Built made) {
                            helpers.addAll(BuildEmitter.helpers(made.build(), helper, runtime.decode()));
                            built.add(new Result.Built(madeLocal, landing.path(), isList(madeType),
                                new Result.Into.AClass(made.build())));
                        } else if (build instanceof BuildQuery.Result.Columns columns) {
                            helpers.add(BuildEmitter.recordHelper(columns.build(), helper, runtime.decode()));
                            built.add(new Result.Built(madeLocal, landing.path(), isList(madeType),
                                new Result.Into.ARecord(columns.build())));
                        } else {
                            throw unfilled(row, fill,
                                build instanceof BuildQuery.Result.Refused refused ? refused.reason()
                                    : "nothing says how input object " + String.join(".", landing.path())
                                        + " is made into " + type);
                        }
                        statements.add(ArgumentReads.value(ClassName.get(Object.class), madeLocal + "Wire", landing.path()));
                        statements.add(made(madeType, madeLocal, helper, helpers));
                        asList.ifPresent(list -> statements.add(CodeBlock.of("$T $L = $L == null ? null : new $T<>($L)",
                            type, local, madeLocal, LINKED_HASH_SET, madeLocal)));
                        arguments.add(CodeBlock.of("$L", local));
                        continue;
                    }
                    if (landing.nodeId() || !SCALAR_OR_ENUM.contains(landing.typeKind())) {
                        throw unfilled(row, fill,
                            landing.nodeId() ? "it takes a node id, which is decoded into its key"
                                : "it takes " + landing.typeKind().toLowerCase().replace('_', ' ')
                                    + " " + String.join(".", landing.path())
                                    + ", which is built into " + type);
                    }
                    // A list arrives as a java.util.List, so a Set parameter is read as a list of its
                    // elements and copied into a set keeping the list's order.
                    var asList = listOfSetElements(type);
                    var readType = asList.orElse(type);
                    var readLocal = asList.isPresent() ? local + "Elements" : local;
                    if ("ENUM".equals(landing.typeKind()) && !STRING.equals(innermost(readType))) {
                        statements.addAll(ArgumentReads.enumConstant(readType, readLocal, landing.path()));
                    } else {
                        statements.add(liftsThroughList(landing)
                            ? readThroughLists(row, fill, landing, readType, readLocal, helpers)
                            : ArgumentReads.value(readType, readLocal, landing.path()));
                    }
                    asList.ifPresent(list -> statements.add(CodeBlock.of("$T $L = $L == null ? null : new $T<>($L)",
                        type, local, readLocal, LINKED_HASH_SET, readLocal)));
                    arguments.add(CodeBlock.of("$L", local));
                }
                default -> throw new IllegalStateException("no fill " + fill.fill() + " at "
                    + row.coordinate() + " position " + fill.position());
            }
        }
        return new Result.Emitted(statements, arguments, helpers, built);
    }

    /**
     * The decodes a child call's fetcher runs before it loads: every generated scalar argument
     * {@code row}'s fills take a component of, once each, so a wrong value fails the field it was
     * given on rather than the batch. Empty where the call takes no component.
     */
    public static CodeBlock decodeChecks(FillQuery.Row row, Runtime runtime) {
        var decodes = new ArrayList<GeneratedScalarQuery.Decode>();
        for (var fill : row.fills()) {
            fill.landing().filter(landing -> landing.component().isPresent())
                .ifPresent(landing -> decodes.add(landing.decode().orElseThrow(() -> unfilled(row, fill,
                    "it takes component " + landing.component().get() + " of " + String.join(".", landing.path())
                        + ", which the store states no decode for"))));
        }
        if (decodes.isEmpty()) {
            return CodeBlock.of("");
        }
        return GeneratedScalarDecodeEmitter.checks(decodes, generatedScalars(row, row.fills().getFirst(), runtime));
    }

    /** The generated {@code GeneratedScalars} class, under the output package the decode runtime names. */
    private static ClassName generatedScalars(FillQuery.Row row, FillQuery.Fill fill, Runtime runtime) {
        if (runtime.decode() == null) {
            throw unfilled(row, fill, "it takes a generated scalar's component, and the runtime names no output package");
        }
        return GeneratedScalarEmitter.className(runtime.decode().outputPackage());
    }

    /** A parameter of {@code row}'s call nothing here fills, and why. */
    private static IllegalStateException unfilled(FillQuery.Row row, FillQuery.Fill fill, String reason) {
        return new IllegalStateException("parameter " + fill.parameterName() + " of " + row.coordinate() + ": " + reason);
    }

    /**
     * Whether {@code landing} is read through a list: a step above the last whose value is a list,
     * each element of which the rest of the path is read from.
     */
    private static boolean liftsThroughList(FillQuery.Landing landing) {
        return !listsAbove(landing).isEmpty();
    }

    /**
     * The positions of {@code landing}'s path above its last step whose value is a list, each read
     * once per element; the landing's own position, a list or not, is the value it hands over.
     */
    private static Set<Integer> listsAbove(FillQuery.Landing landing) {
        return landing.lists().stream().filter(i -> i < landing.path().size() - 1)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * Whether {@code landing} is read through a list to something not read here: a node id, an input
     * object, or an enum a parameter of {@code type} takes as its Java constant, under a list above the
     * last step. An enum taken by its name, a {@code String} once every list is peeled, arrives as that
     * name and is read as a scalar is. So is any value whose parameter does not collect it in a
     * {@code List} for each list read through, each of which arrives as one, or that is read through
     * more than two lists, past the containers the store states of a parameter. The store refuses each
     * such landing, peeling as this does, so meeting one here is a generator bug.
     */
    private static boolean unreadThroughList(FillQuery.Landing landing, TypeName type) {
        return liftsThroughList(landing) && (landing.nodeId()
            || !("SCALAR".equals(landing.typeKind())
                 || "ENUM".equals(landing.typeKind()) && STRING.equals(innermost(type)))
            || !listedForEachLift(landing, type));
    }

    /** Whether {@code type} is a {@code List} for each of at most two lists {@code landing} is read through. */
    private static boolean listedForEachLift(FillQuery.Landing landing, TypeName type) {
        int lifts = listsAbove(landing).size();
        var level = type;
        for (int i = 0; i < lifts; i++) {
            if (elementOf(level).equals(level)) return false;
            level = elementOf(level);
        }
        return lifts <= 2;
    }

    /** {@code List<E>} where {@code type} is {@code Set<E>}, which a list argument is read as before it is copied. */
    private static Optional<TypeName> listOfSetElements(TypeName type) {
        return type instanceof ParameterizedTypeName set && SET.equals(set.rawType())
            ? Optional.of(ParameterizedTypeName.get(LIST, set.typeArguments().getFirst()))
            : Optional.empty();
    }

    /** A type with every {@code List} peeled off. */
    private static TypeName innermost(TypeName type) {
        var leaf = type;
        while (!elementOf(leaf).equals(leaf)) {
            leaf = elementOf(leaf);
        }
        return leaf;
    }

    /**
     * A path read through lists into {@code local}, of the parameter's {@code type}: the walk is a
     * helper of its own, added to {@code helpers}, which takes the argument and hands back the value
     * at the last step, one list deeper for each list above it, each element cast to what the
     * parameter's innermost list holds and {@code null} wherever a level is absent, at its depth.
     */
    private static CodeBlock readThroughLists(FillQuery.Row row, FillQuery.Fill fill, FillQuery.Landing landing,
                                    TypeName type, String local, List<MethodSpec> helpers) {
        var helper = "read" + row.coordinate().replaceAll("[^A-Za-z0-9]", "_") + "_" + fill.position();
        var leaf = elementsOf(type, landing);
        var method = MethodSpec.methodBuilder(helper)
            .addModifiers(javax.lang.model.element.Modifier.PRIVATE, javax.lang.model.element.Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "wire");
        if (leaf instanceof ParameterizedTypeName) {
            method.addAnnotation(com.palantir.javapoet.AnnotationSpec.builder(SuppressWarnings.class)
                .addMember("value", "$S", "unchecked").build());
        }
        helpers.add(method
            .addCode(ArgumentReads.throughLists(landing.path(), listsAbove(landing), 0, CodeBlock.of("wire"), "read",
                (value, into, names) -> CodeBlock.builder().addStatement("$L = ($T) $L", into, leaf, value).build()))
            .addStatement("return read")
            .build());
        return ArgumentReads.declare(type, local,
            CodeBlock.of("($T) $L(env.getArgument($S))", type, helper, landing.path().getFirst()));
    }

    /**
     * What the last step of a path read through lists casts to: the parameter's type with one list
     * taken off for each list above the last step, boxed.
     */
    private static TypeName elementsOf(TypeName type, FillQuery.Landing landing) {
        var leaf = type;
        int lifts = listsAbove(landing).size();
        for (int i = 0; i < lifts; i++) {
            leaf = elementOf(leaf);
        }
        return leaf.box();
    }

    /**
     * An input object, or a list of them, made into the parameter's class by {@code helper}; a list
     * through a helper of its own, {@link #madeList}, added to {@code helpers}.
     */
    static CodeBlock made(TypeName type, String local, String helper, List<MethodSpec> helpers) {
        var wire = local + "Wire";
        if (type instanceof ParameterizedTypeName list && LIST.equals(list.rawType())) {
            helpers.add(madeList(list, helper));
            return CodeBlock.of("$T $L = $LList($L)", type, local, helper, wire);
        }
        return CodeBlock.of("$T $L = $L instanceof $T m ? $L(m) : null", type, local, wire, ANY_MAP, helper);
    }

    /**
     * The helper making each element of a list of input objects by {@code helper}, null where the
     * list is absent. A null element is refused rather than passed on: the method takes the objects it
     * is handed.
     */
    private static MethodSpec madeList(ParameterizedTypeName type, String helper) {
        var name = helper + "List";
        return MethodSpec.methodBuilder(name)
            .addModifiers(javax.lang.model.element.Modifier.PRIVATE, javax.lang.model.element.Modifier.STATIC)
            .returns(type)
            .addParameter(Object.class, "wire")
            .beginControlFlow("if (!(wire instanceof $T<?> elements))", LIST)
            .addStatement("return null")
            .endControlFlow()
            .addStatement("$T out = new $T<>(elements.size())", type, ClassName.get("java.util", "ArrayList"))
            .beginControlFlow("for (Object element : elements)")
            .beginControlFlow("if (!(element instanceof $T m))", ANY_MAP)
            .addStatement("throw new $T($S)", IllegalArgumentException.class,
                name + ": null element not allowed in list argument")
            .endControlFlow()
            .addStatement("out.add($L(m))", helper)
            .endControlFlow()
            .addStatement("return out")
            .build();
    }

    private static final TypeName ANY_MAP = ParameterizedTypeName.get(MAP,
        com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class),
        com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class));

    /** Whether {@code type} is a {@code List}. */
    private static boolean isList(TypeName type) {
        return type instanceof ParameterizedTypeName list && LIST.equals(list.rawType());
    }

    /** A type's element: the type a {@code List} holds, or the type itself. */
    private static TypeName elementOf(TypeName type) {
        return type instanceof ParameterizedTypeName list && LIST.equals(list.rawType())
            ? list.typeArguments().getFirst() : type;
    }

    /** A value read as {@code Object} and cast to the parameter's type. */
    private static CodeBlock cast(TypeName type, String local, CodeBlock read) {
        var target = type instanceof ParameterizedTypeName ? type : type.box();
        return ArgumentReads.declare(type, local, CodeBlock.of("($T) $L", target, read));
    }

    /** The local a parameter's value is held in: its own name, unless the body already uses it. */
    private static String local(FillQuery.Fill fill) {
        var name = fill.parameterName() == null ? "parameter" + fill.position() : fill.parameterName();
        return TAKEN.contains(name) ? name + "Parameter" : name;
    }
}
