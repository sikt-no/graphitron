package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

import javax.lang.model.element.Modifier;

/**
 * Renders the limits on how many keys one operation gives the two lookups that take a list of them:
 * {@code RepresentationLimit} for the representations given to {@code _entities}, {@code NodeIdLimit}
 * for the ids given to {@code Query.nodes}, and {@code KeyLimits}, the class both lookups ask before they
 * read an element. Each hook exists exactly where the lookup that asks it does
 * ({@link Lookups}), and {@code KeyLimits} where either does.
 *
 * <p>{@code KeyLimits} keeps one sum per lookup and execution in the request's {@code GraphQLContext}:
 * an operation selecting either field more than once under aliases is counted as a whole. A list that
 * brings the sum to the limit is admitted, one that takes it past is refused whole with the generated
 * client exception, and the sum keeps what the refused list added. The limit is asked once per
 * operation, through the error router's one reading of a limit, which fails closed.
 *
 * <p>Why the limits are runtime hooks and not build configuration:
 * {@code docs/architecture/reference/runtime-extension-points.adoc}, "Limits on what a request asks of
 * the schema".
 */
public final class KeyLimitsEmitter {

    /** The generated class both lookups ask. */
    public static final String CLASS_NAME = "KeyLimits";
    /** The consumer hook bounding the representations one operation gives {@code _entities}. */
    public static final String REPRESENTATION_LIMIT = "RepresentationLimit";
    /** The consumer hook bounding the ids one operation gives {@code Query.nodes}. */
    public static final String NODE_ID_LIMIT = "NodeIdLimit";
    /** {@code KeyLimits}' method the entity dispatch calls. */
    public static final String ADMIT_REPRESENTATIONS = "admitRepresentations";
    /** {@code KeyLimits}' method the node fetcher calls. */
    public static final String ADMIT_NODE_IDS = "admitNodeIds";
    /** The most representations an operation gives {@code _entities} without a {@code RepresentationLimit}. */
    public static final int DEFAULT_REPRESENTATION_LIMIT = 10_000;
    /** The most ids an operation gives {@code Query.nodes} without a {@code NodeIdLimit}. */
    public static final int DEFAULT_NODE_ID_LIMIT = 1_000;
    /** The {@code GraphitronRuntime} constant holding {@link #DEFAULT_REPRESENTATION_LIMIT}. */
    public static final String DEFAULT_REPRESENTATION_LIMIT_FIELD = "DEFAULT_REPRESENTATION_LIMIT";
    /** The {@code GraphitronRuntime} constant holding {@link #DEFAULT_NODE_ID_LIMIT}. */
    public static final String DEFAULT_NODE_ID_LIMIT_FIELD = "DEFAULT_NODE_ID_LIMIT";
    /** The error router's package-private reading of a limit hook, which {@code KeyLimits} calls. */
    public static final String LIMIT_OF = "limitOf";

    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName GRAPHQL_CONTEXT = ClassName.get("graphql", "GraphQLContext");
    private static final ClassName EXECUTION_ID = ClassName.get("graphql.execution", "ExecutionId");
    private static final ClassName INT_SUPPLIER = ClassName.get("java.util.function", "IntSupplier");

    private KeyLimitsEmitter() {}

    /**
     * Which of the two lookups a build has: {@code entities} where it emits the entity dispatch,
     * {@code nodes} where it emits the node fetcher. Read once off the plan by the generator and handed
     * to every renderer whose output the answer changes.
     */
    public record Lookups(boolean entities, boolean nodes) {
        /** A build with neither lookup. */
        public static Lookups none() {
            return new Lookups(false, false);
        }

        /** Whether the build has either lookup, and so {@code KeyLimits}. */
        public boolean any() {
            return entities || nodes;
        }
    }

    /** The {@code RepresentationLimit} hook, written under {@code outputPackage + ".schema"}. */
    public static TypeSpec representationLimit(String outputPackage) {
        var runtime = runtime(outputPackage);
        return TypeSpec.interfaceBuilder(REPRESENTATION_LIMIT)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("Limits how many representations one request may give {@code _entities}, summed over\n"
                + "every {@code _entities} field of the operation. A router sends one representation per\n"
                + "distinct entity its query reached, so the number follows the page and list sizes of the\n"
                + "whole supergraph query, and the client who wrote that query cannot split the list.\n"
                + "\n"
                + "<p>Give the runtime one of these ({@code GraphitronRuntime.withRepresentationLimit});\n"
                + "without one a request may give {@value $T#$L}. A field that goes past the limit answers\n"
                + "{@code null} with one client error naming the limit, and none of its representations is\n"
                + "read: no voucher verified, no key decoded, no connection taken. It fails closed: an\n"
                + "answer below 1 admits no representation. On the escape-hatch engine, which has no\n"
                + "runtime, put the limit into each request's {@code GraphQLContext} under this class. If\n"
                + "the limit throws, the default stands and Graphitron logs one ERROR line naming the\n"
                + "limit's class, the class of what it threw and the field's path; only JVM-fatal errors\n"
                + "propagate.\n", runtime, DEFAULT_REPRESENTATION_LIMIT_FIELD)
            .addMethod(MethodSpec.methodBuilder("maxRepresentations")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(int.class)
                .addParameter(ENV, "env")
                .addJavadoc("The most representations one request may give {@code _entities}. Asked once per\n"
                    + "operation, with the environment of the first {@code _entities} field that gives any,\n"
                    + "and held, so the answer can depend on the request but never changes partway through it.\n"
                    + "@param env the environment of the first {@code _entities} field of the operation\n"
                    + "@return the limit; a value below 1 admits none, so answer {@code Integer.MAX_VALUE}\n"
                    + "for no practical bound\n")
                .build())
            .build();
    }

    /** The {@code NodeIdLimit} hook, written under {@code outputPackage + ".schema"}. */
    public static TypeSpec nodeIdLimit(String outputPackage) {
        var runtime = runtime(outputPackage);
        return TypeSpec.interfaceBuilder(NODE_ID_LIMIT)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("Limits how many ids one request may give the plural {@code Node} root field\n"
                + "({@code nodes(ids:)}), summed over every such field of the operation, aliases included.\n"
                + "\n"
                + "<p>Give the runtime one of these ({@code GraphitronRuntime.withNodeIdLimit}); without one\n"
                + "a request may give {@value $T#$L}. A field that goes past the limit answers {@code null}\n"
                + "with one client error naming the limit, and none of its ids is decoded and no connection\n"
                + "is taken for it; a client over the limit splits its ids over several requests. It fails\n"
                + "closed: an answer below 1 admits no id. On the escape-hatch engine, which has no runtime,\n"
                + "put the limit into each request's {@code GraphQLContext} under this class. If the limit\n"
                + "throws, the default stands and Graphitron logs one ERROR line naming the limit's class,\n"
                + "the class of what it threw and the field's path; only JVM-fatal errors propagate.\n",
                runtime, DEFAULT_NODE_ID_LIMIT_FIELD)
            .addMethod(MethodSpec.methodBuilder("maxNodeIds")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(int.class)
                .addParameter(ENV, "env")
                .addJavadoc("The most ids one request may give the plural {@code Node} root field. Asked once\n"
                    + "per operation, with the environment of the first such field that gives any, and held,\n"
                    + "so the answer can depend on the request but never changes partway through it.\n"
                    + "@param env the environment of the first plural {@code Node} field of the operation\n"
                    + "@return the limit; a value below 1 admits none, so answer {@code Integer.MAX_VALUE}\n"
                    + "for no practical bound\n")
                .build())
            .build();
    }

    /**
     * {@code KeyLimits}, written under {@code outputPackage + ".schema"} where {@code lookups} has either
     * lookup, with an {@code admit} method for each lookup it has.
     *
     * @throws IllegalArgumentException when {@code lookups} has neither
     */
    public static TypeSpec keyLimits(String outputPackage, Lookups lookups) {
        if (!lookups.any()) {
            throw new IllegalArgumentException("KeyLimits is written only in a build with _entities or nodes");
        }
        String schemaPackage = outputPackage + ".schema";
        var self = ClassName.get(schemaPackage, CLASS_NAME);
        var errorRouter = ClassName.get(schemaPackage, "ErrorRouter");
        var clientException = ClassName.get(schemaPackage, "GraphitronClientException");
        var runtime = runtime(outputPackage);
        var lookup = self.nestedClass("Lookup");
        var key = self.nestedClass("Key");
        var tally = self.nestedClass("Tally");

        var lookupEnum = TypeSpec.enumBuilder(lookup)
            .addModifiers(Modifier.PRIVATE);
        if (lookups.entities()) {
            lookupEnum.addEnumConstant("REPRESENTATIONS");
        }
        if (lookups.nodes()) {
            lookupEnum.addEnumConstant("NODE_IDS");
        }
        lookupEnum.addJavadoc("The lookups counted apart.\n");

        var keyRecord = TypeSpec.recordBuilder(key)
            .addModifiers(Modifier.PRIVATE)
            .recordConstructor(MethodSpec.constructorBuilder()
                .addParameter(lookup, "lookup")
                .addParameter(EXECUTION_ID, "executionId")
                .build())
            .addJavadoc("Where a lookup's sum is held in the request's {@code GraphQLContext}: per lookup and per\n"
                + "execution, since {@code ExecutionInput.transform} hands one context to a second execution.\n"
                + "Private, so no consumer entry can collide with it, and a {@code null} execution id is a key\n"
                + "like any other.\n")
            .build();

        var tallyClass = TypeSpec.classBuilder(tally)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("One lookup's sum in one execution, and its limit once asked.\n")
            .addField(FieldSpec.builder(long.class, "given", Modifier.PRIVATE).build())
            .addField(FieldSpec.builder(int.class, "limit", Modifier.PRIVATE).initializer("-1").build())
            .addMethod(MethodSpec.methodBuilder("admit")
                .addModifiers(Modifier.SYNCHRONIZED)
                .returns(int.class)
                .addParameter(int.class, "count")
                .addParameter(INT_SUPPLIER, "ask")
                .addJavadoc("Adds {@code count} and compares: {@code -1} when the sum is within the limit, else the\n"
                    + "limit. The limit is asked here, under this monitor, the first time and held.\n")
                .beginControlFlow("if (limit < 0)")
                .addStatement("limit = Math.max(0, ask.getAsInt())")
                .endControlFlow()
                .addStatement("given += count")
                .addStatement("return given <= limit ? -1 : limit")
                .build())
            .build();

        var tallyOf = MethodSpec.methodBuilder("tally")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(tally)
            .addParameter(ENV, "env")
            .addParameter(lookup, "lookup")
            .addJavadoc("The sum of {@code lookup} in the execution {@code env} belongs to; a fresh one where\n"
                + "there is no context to hold it in, so the list is counted alone.\n")
            .addStatement("$T context = env.getGraphQlContext()", GRAPHQL_CONTEXT)
            .beginControlFlow("if (context == null)")
            .addStatement("return new $T()", tally)
            .endControlFlow()
            .addStatement("return context.computeIfAbsent(new $T(lookup, env.getExecutionId()), ignored -> new $T())",
                key, tally)
            .build();

        var hookOf = MethodSpec.methodBuilder("hook")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(com.palantir.javapoet.TypeVariableName.get("H"))
            .returns(com.palantir.javapoet.TypeVariableName.get("H"))
            .addParameter(ENV, "env")
            .addParameter(com.palantir.javapoet.ParameterizedTypeName.get(ClassName.get(Class.class),
                com.palantir.javapoet.TypeVariableName.get("H")), "hookClass")
            .addJavadoc("The limit configured for this request under {@code hookClass}, or {@code null}.\n")
            .addStatement("$T context = env.getGraphQlContext()", GRAPHQL_CONTEXT)
            .addStatement("return context == null ? null : context.get(hookClass)")
            .build();

        var spec = TypeSpec.classBuilder(self)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Bounds how many keys one operation gives the lookups that take a list of them. Each\n"
                + "lookup's lists are summed over the operation, aliases included; a list that brings the\n"
                + "sum to the limit is admitted, one that takes it past is refused whole with a client error,\n"
                + "and the sum keeps what it added, so every later list of that lookup is refused too. The\n"
                + "limit is the request's hook under its class in the {@code GraphQLContext}, asked once per\n"
                + "operation and held, or the runtime's default.\n")
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addType(lookupEnum.build())
            .addType(keyRecord)
            .addType(tallyClass);

        if (lookups.entities()) {
            var hook = ClassName.get(schemaPackage, REPRESENTATION_LIMIT);
            spec.addMethod(MethodSpec.methodBuilder(ADMIT_REPRESENTATIONS)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addParameter(ENV, "env")
                .addParameter(int.class, "count")
                .addJavadoc("Admits {@code count} more representations into this operation's sum for\n"
                    + "{@code _entities}, before any of them is read.\n"
                    + "@param env the {@code _entities} field's environment\n"
                    + "@param count the length of its list as received, nulls and duplicates included\n"
                    + "@throws $T when the sum goes past the limit\n", clientException)
                .addStatement("int refusedAt = tally(env, $T.REPRESENTATIONS).admit(count, () -> $T.$L($T.class,\n"
                        + "    hook(env, $T.class), limit -> limit.maxRepresentations(env), env, $T.$L))",
                    lookup, errorRouter, LIMIT_OF, hook, hook, runtime, DEFAULT_REPRESENTATION_LIMIT_FIELD)
                .beginControlFlow("if (refusedAt >= 0)")
                .addStatement("throw new $T($S + refusedAt + $S)", clientException,
                    "_entities takes at most ",
                    " representations in one request, and this request gives more. Ask for fewer entities in one request.")
                .endControlFlow()
                .build());
        }
        if (lookups.nodes()) {
            var hook = ClassName.get(schemaPackage, NODE_ID_LIMIT);
            spec.addMethod(MethodSpec.methodBuilder(ADMIT_NODE_IDS)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addParameter(ENV, "env")
                .addParameter(int.class, "count")
                .addJavadoc("Admits {@code count} more ids into this operation's sum for the plural {@code Node}\n"
                    + "root fields, before any of them is decoded.\n"
                    + "@param env the field's environment\n"
                    + "@param count the length of its list as received, nulls and duplicates included\n"
                    + "@throws $T when the sum goes past the limit\n", clientException)
                .addStatement("int refusedAt = tally(env, $T.NODE_IDS).admit(count, () -> $T.$L($T.class,\n"
                        + "    hook(env, $T.class), limit -> limit.maxNodeIds(env), env, $T.$L))",
                    lookup, errorRouter, LIMIT_OF, hook, hook, runtime, DEFAULT_NODE_ID_LIMIT_FIELD)
                .beginControlFlow("if (refusedAt >= 0)")
                .addComment("The field's name in the schema: an alias is the request's own text.")
                .addStatement("String field = env.getFieldDefinition() == null ? $S : env.getFieldDefinition().getName()",
                    "nodes")
                .addStatement("throw new $T(field + $S + refusedAt + $S)", clientException,
                    " takes at most ",
                    " ids in one request, and this request gives more. Split the ids over several requests.")
                .endControlFlow()
                .build());
        }
        return spec.addMethod(tallyOf).addMethod(hookOf).build();
    }

    private static ClassName runtime(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", "GraphitronRuntime");
    }
}
