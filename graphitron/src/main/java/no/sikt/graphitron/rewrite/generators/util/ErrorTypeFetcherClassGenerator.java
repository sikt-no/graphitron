package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ErrorFieldRead;
import no.sikt.graphitron.rewrite.model.GraphitronType;

import javax.lang.model.element.Modifier;
import java.util.List;

/**
 * Generates the per-{@code @error}-type {@code <ErrorType>Fetchers} class, carrying the
 * {@code path} and {@code message} reads as named {@code public static} methods. The schema's
 * {@code registerFetchers} wiring references {@code <ErrorType>Fetchers::path} /
 * {@code ::message} in place of the inline lambdas previously emitted by
 * {@code GraphitronSchemaClassGenerator}.
 *
 * <p>An {@code @error} type declares the required {@code path: [String!]!} / {@code message: String!}
 * and may declare extra fields. The source object can be a {@code Throwable} (no
 * {@code getPath()}) or a {@code GraphQLError} (has {@code getPath()} / {@code getMessage()}).
 * {@code path} answers a {@code GraphQLError}'s own path when it carries a non-empty one (a
 * validation violation or a column-length rejection, naming the input field). Any other source
 * answers the response path of its holder: from the error object's step, list-element steps are
 * stepped over up to the field that returned the error, and that field's parent is the holder, so
 * an error in a payload's errors list answers the payload field's path, alias and list indices
 * included. The walk reads only graphql-java's step info, so every shape an {@code @error} object
 * can land in gets the one answer and the non-null contract holds regardless of handler kind.
 * An extra field is read at runtime by
 * graphql-java's {@code PropertyDataFetcher} on its accessor base, registered by
 * {@code GraphitronSchemaClassGenerator} and not through this class, with one exception: a field
 * carrying {@code @nodeId} has to encode what that read yielded, and a bare
 * {@code PropertyDataFetcher} has nowhere to put the encode, so its read is reified here too.
 *
 * <p>{@code message} resolves in two arms, in this order:
 *
 * <ol>
 *   <li>The {@code Throwable} block, for every source that is a {@code Throwable}. It asks
 *       {@code ErrorRouter.claimedAs} for the handler of this type that dispatch recorded as
 *       having claimed the source, takes that handler's {@code description()}, or the source's
 *       own message where the handler has none or no handler of this type claimed it, and hands
 *       it to {@code ErrorRouter.clientMessage}, which returns it unless the consumer's
 *       {@code FetcherErrorResponse} replaces it at runtime; a {@code null} default, an exception
 *       with no message, becomes {@link ConnectionRuntimeClassGenerator#GENERIC_ERROR_MESSAGE}
 *       there, not here. The body is the same whatever the type's handlers are.</li>
 *   <li>The {@code GraphQLError} arm, {@code ge.getMessage()}, reached only by a source that is not
 *       a {@code Throwable}. This is the validation path:
 *       {@code ConstraintViolations.toGraphQLError} puts {@code GraphQLError} instances in the
 *       errors slot, and graphql-java's {@code GraphQLError} is an interface its implementations
 *       need not implement on a {@code Throwable}. Any other source reads {@code null}.</li>
 * </ol>
 *
 * <p>The {@code Throwable} block goes first whatever the handlers declare. A source can be both
 * shapes at once ({@code graphql.GraphQLError} is a plain interface, and the generated
 * {@code GraphitronClientException} extends {@code GraphqlErrorException}), so resolving the
 * {@code GraphQLError} arm first would drop an authored {@code description:} for exactly those
 * classes, and would keep them from the consumer's {@code matchedMessage} on some types and not
 * others. The order changes no default: a class that is both shapes has one {@code getMessage()}.
 *
 * <p>The union {@code TypeResolver} answers the type of the same recorded handler, so
 * {@code message} is consistent with the {@code __typename} the client sees in the same selection
 * set: both read what dispatch did rather than working it out again.
 *
 * <p>Every declared field also has a named read, {@code public static Object <field>Of(Object source,
 * DataFetchingEnvironment env)} ({@link #readMethodName}), which takes the error as a value rather
 * than as the environment's source; {@code env} is the environment of the field whose value holds
 * the error (its {@code path} is that field's path). The fetchers above read through it, or through
 * the rule it shares, so an {@code @outbox(on: ERROR)} companion reading a claimed error's field
 * reads what the response shows.
 */
public final class ErrorTypeFetcherClassGenerator {

    /** The name of the named read of one declared field: the field's name and {@code Of}. */
    public static String readMethodName(String field) {
        return field + "Of";
    }

    private static final ClassName ENV           = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName GRAPHQL_ERROR = ClassName.get("graphql", "GraphQLError");
    private static final ClassName STEP_INFO     = ClassName.get("graphql.execution", "ExecutionStepInfo");
    private static final ClassName THROWABLE     = ClassName.get(Throwable.class);
    private static final ClassName STRING_CN     = ClassName.get(String.class);
    private static final ClassName PROPERTY_FETCHER = ClassName.get("graphql.schema", "PropertyDataFetcher");
    private static final ClassName ENV_IMPL = ClassName.get("graphql.schema", "DataFetchingEnvironmentImpl");

    private ErrorTypeFetcherClassGenerator() {}

    /**
     * Renders one {@code @error} type's fetchers class; membership is the type-unit relation's
     * {@code @error} fetchers row, and {@code errorRouter} is the ref that row carries, the address
     * the {@code message} body names besides its own. This method builds the fixed method pair for
     * the type the row names.
     */
    public static TypeSpec generateFor(GraphitronType.ErrorType et,
            ClassName errorRouter, List<ErrorFieldRead> fieldReads) {
        return generateFor(et, errorRouter, fieldReads, List.of(), "");
    }

    /**
     * {@link #generateFor(GraphitronType.ErrorType, ClassName, List)}, with the type's
     * constant construct fields: each a {@code static final} instance of the record the construct
     * builds, in {@code outputPackage}, made of its texts, its named read returning that instance and
     * its fetcher delegating to the read, so a field's response and an outbox reading it agree.
     */
    public static TypeSpec generateFor(GraphitronType.ErrorType et,
            ClassName errorRouter, List<ErrorFieldRead> fieldReads,
            List<no.sikt.graphitron.emit.ConstructEmission.Constant> constants, String outputPackage) {
        var cls = TypeSpec.classBuilder(et.name() + GeneratedUnits.FETCHERS_SUFFIX)
            .addModifiers(Modifier.PUBLIC)
            .addMethod(pathMethod())
            .addMethod(pathAtMethod())
            .addMethod(messageMethod())
            .addMethod(messageOfMethod(et, errorRouter));
        cls.addMethod(pathOfMethod());
        boolean readsProperty = false;
        for (var read : fieldReads) {
            if (read instanceof ErrorFieldRead.SourceAccessor accessor) {
                readsProperty = true;
                if (accessor.wire() instanceof CallSiteCompaction.NodeIdEncodeKeys encode) {
                    cls.addMethod(encodedFieldMethod(accessor));
                    cls.addMethod(encodedFieldReadMethod(accessor, encode));
                } else {
                    cls.addMethod(accessorReadMethod(accessor));
                }
            }
        }
        if (readsProperty) {
            cls.addMethod(readPropertyMethod());
        }
        addConstants(cls, constants, outputPackage);
        return cls.build();
    }

    /**
     * Adds each constant construct field of an {@code @error} type to its fetchers class {@code cls}:
     * a {@code static final} instance of the record the construct builds, in {@code outputPackage},
     * made of its texts; the field's named read ({@link #readMethodName}) returning it, whatever the
     * error; and its fetcher delegating to the read, as the type's other fields do.
     */
    public static void addConstants(TypeSpec.Builder cls,
            List<no.sikt.graphitron.emit.ConstructEmission.Constant> constants, String outputPackage) {
        for (var constant : constants) {
            var record = no.sikt.graphitron.emit.ProjectionEmitter.constructRecordClass(outputPackage,
                constant.type().name());
            String constantName = constantFieldName(constant.field());
            cls.addField(com.palantir.javapoet.FieldSpec.builder(record, constantName,
                    Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T($L)", record, com.palantir.javapoet.CodeBlock.join(
                    constant.texts().stream().map(text -> com.palantir.javapoet.CodeBlock.of("$S", text)).toList(),
                    ", "))
                .build());
            cls.addMethod(MethodSpec.methodBuilder(constant.field())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class)
                .addParameter(ENV, "env")
                .addStatement("return $L(env.getSource(), env)", readMethodName(constant.field()))
                .build());
            cls.addMethod(MethodSpec.methodBuilder(readMethodName(constant.field()))
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class)
                .addParameter(Object.class, "source")
                .addParameter(ENV, "env")
                .addStatement("return $L", constantName)
                .addJavadoc("The {@code $L} of every error of this type: the texts its {@code @construct} writes.\n",
                    constant.field())
                .build());
        }
    }

    /** The constant holding the record a constant construct on {@code field} builds. */
    private static String constantFieldName(String field) {
        return field.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(java.util.Locale.ROOT) + "_VALUE";
    }

    /**
     * An extra field carrying {@code @nodeId}: read the accessor through graphql-java's own
     * property machinery, then encode. Reified here rather than registered as a bare
     * {@code PropertyDataFetcher} because there is no seam on that fetcher to apply the encode to,
     * and the read itself is graphql-java's either way.
     *
     * <p>{@code throws Exception} because {@code PropertyDataFetcher.get} declares it;
     * {@code DataFetcher.get} declares it too, so the method reference the registration emits is
     * still a {@code DataFetcher}. The null test is on the value rather than on the id: a source
     * that carries no key has an absent field, never an id encoding the absence.
     */
    private static MethodSpec encodedFieldMethod(ErrorFieldRead.SourceAccessor accessor) {
        return MethodSpec.methodBuilder(accessor.sdlFieldName())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addException(Exception.class)
            .addStatement("return $L(env.getSource(), env)", readMethodName(accessor.sdlFieldName()))
            .build();
    }

    /** The named read behind {@link #encodedFieldMethod}: the accessor's value, encoded. */
    private static MethodSpec encodedFieldReadMethod(ErrorFieldRead.SourceAccessor accessor,
            CallSiteCompaction.NodeIdEncodeKeys encode) {
        var keyType = CatalogRefs.columnType(encode.encodeMethod().paramSignature().get(0));
        return MethodSpec.methodBuilder(readMethodName(accessor.sdlFieldName()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source")
            .addParameter(ENV, "env")
            .addStatement("$T key = ($T) $L", keyType, keyType, propertyRead(accessor))
            .addStatement("return key == null ? null : $T.$L(key)",
                encode.encodeMethod().encoderClass(), encode.encodeMethod().methodName())
            .addJavadoc("The {@code $L} of {@code source}, as the response reads it.\n", accessor.sdlFieldName())
            .build();
    }

    /**
     * The named read of an extra field the schema registers as graphql-java's
     * {@code PropertyDataFetcher} on its accessor base: the same fetcher, over an environment whose
     * source is {@code source}.
     */
    private static MethodSpec accessorReadMethod(ErrorFieldRead.SourceAccessor accessor) {
        return MethodSpec.methodBuilder(readMethodName(accessor.sdlFieldName()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source")
            .addParameter(ENV, "env")
            .addStatement("return $L", propertyRead(accessor))
            .addJavadoc("The {@code $L} of {@code source}, as the response reads it.\n", accessor.sdlFieldName())
            .build();
    }

    /**
     * {@code private static Object readProperty(String base, Object source, DataFetchingEnvironment env)}:
     * graphql-java's {@code PropertyDataFetcher} on {@code base}, over {@code env} with {@code source}
     * as its source, which is the read the schema registers for the field; its checked failure is
     * rethrown unchecked.
     */
    private static MethodSpec readPropertyMethod() {
        return MethodSpec.methodBuilder("readProperty")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(STRING_CN, "base")
            .addParameter(Object.class, "source")
            .addParameter(ENV, "env")
            .beginControlFlow("try")
            .addStatement("return $T.fetching(base).get($T.newDataFetchingEnvironment(env).source(source).build())",
                PROPERTY_FETCHER, ENV_IMPL)
            .nextControlFlow("catch ($T e)", RuntimeException.class)
            .addStatement("throw e")
            .nextControlFlow("catch ($T e)", Exception.class)
            .addStatement("throw new $T(e)", IllegalStateException.class)
            .endControlFlow()
            .build();
    }

    /** graphql-java's property read of {@code accessor} off {@code source}, its checked failure unchecked. */
    private static com.palantir.javapoet.CodeBlock propertyRead(ErrorFieldRead.SourceAccessor accessor) {
        return com.palantir.javapoet.CodeBlock.of("readProperty($S, source, env)", accessor.accessorBase());
    }

    private static MethodSpec pathMethod() {
        return MethodSpec.methodBuilder("path")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("$T step = env.getExecutionStepInfo().getParent()", STEP_INFO)
            .beginControlFlow("while (step.getPath().isListSegment())")
            .addStatement("step = step.getParent()")
            .endControlFlow()
            .addStatement("return pathAt(env.getSource(), step.getParent())")
            .build();
    }

    /** The one path rule: a {@code GraphQLError}'s own non-empty path, else the holder's path. */
    private static MethodSpec pathAtMethod() {
        return MethodSpec.methodBuilder("pathAt")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "src")
            .addParameter(STEP_INFO, "holder")
            .beginControlFlow("if (src instanceof $T ge && ge.getPath() != null && !ge.getPath().isEmpty())",
                GRAPHQL_ERROR)
            .addStatement("return ge.getPath().stream().map($T::valueOf).toList()", STRING_CN)
            .endControlFlow()
            .addStatement("return holder.getPath().toList().stream().map($T::valueOf).toList()", STRING_CN)
            .build();
    }

    /** The named read of {@code path}: {@code env} is the holder's own environment. */
    private static MethodSpec pathOfMethod() {
        return MethodSpec.methodBuilder(readMethodName("path"))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source")
            .addParameter(ENV, "env")
            .addStatement("return pathAt(source, env.getExecutionStepInfo())")
            .addJavadoc("The {@code path} of {@code source} held by the field {@code env} is the environment\n"
                + "of, as the response reads it.\n")
            .build();
    }

    private static MethodSpec messageMethod() {
        return MethodSpec.methodBuilder("message")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("return $L(env.getSource(), env)", readMethodName("message"))
            .build();
    }

    private static MethodSpec messageOfMethod(GraphitronType.ErrorType et, ClassName errorRouter) {
        var mapping = errorRouter.nestedClass(
            no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator.MAPPING_INTERFACE);
        return MethodSpec.methodBuilder(readMethodName("message"))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "src")
            .addParameter(ENV, "env")
            .addJavadoc("The {@code message} of {@code src}, as the response reads it; {@code env} supplies the\n"
                + "request's context and is handed to a configured {@code FetcherErrorResponse}. For a\n"
                + "{@code Throwable} it is the {@code description:} of the handler of {@code $L} that claimed\n"
                + "it, or its own message where that handler has none.\n", et.name())
            .beginControlFlow("if (src instanceof $T thr)", THROWABLE)
            .addStatement("$T claimed = $T.claimedAs($S, thr, env.getGraphQlContext())", mapping, errorRouter, et.name())
            .addStatement("$T description = claimed == null ? null : claimed.description()", STRING_CN)
            .addStatement("return $T.clientMessage(thr, description != null ? description : thr.getMessage(), env)",
                errorRouter)
            .endControlFlow()
            .beginControlFlow("if (src instanceof $T ge)", GRAPHQL_ERROR)
            .addStatement("return ge.getMessage()")
            .endControlFlow()
            .addStatement("return null")
            .build();
    }

}
