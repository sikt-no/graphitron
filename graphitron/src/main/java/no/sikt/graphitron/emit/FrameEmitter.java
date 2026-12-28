package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Emits a producer's frame from one row of {@link FrameQuery}: the fetcher graphql-java calls,
 * doing what every producer does around its call. It reaches the jOOQ context, runs the producer's
 * body, hands the value back, and routes what the body throws: claimed into the producer's outcome
 * where it has one, surfaced or redacted otherwise. Under an object it batches: the parent's key is
 * read off the parent's row, and one mapped loader per path collects the keys and runs the body once
 * over all of them. A parent that is a producer's outcome is read through its value, its error arm
 * answering what nothing produced answers without loading.
 *
 * <pre>{@code
 * public static CompletableFuture<DataFetcherResult<String>> titleUppercase(DataFetchingEnvironment env) {
 *     DataLoader<Record1<Integer>, String> loader = env.getDataLoaderRegistry().computeIfAbsent(
 *         String.join("/", env.getExecutionStepInfo().getPath().getKeysOnly()) + "@Film",
 *         name -> DataLoaderFactory.newMappedDataLoader((Set<Record1<Integer>> keys, BatchLoaderEnvironment batch) -> {
 *             DataFetchingEnvironment first = (DataFetchingEnvironment) batch.getKeyContextsList().get(0);
 *             DSLContext dsl = graphitronContext(first).getDslContext(first);
 *             return CompletableFuture.completedFuture(FilmTitleUppercase.call(keys, first, dsl));
 *         }, ErrorRouter.loaderOptions(env)));
 *     CompletableFuture<String> loaded;
 *     try {
 *         loaded = loader.load(((Record) env.getSource()).into(Tables.FILM.FILM_ID), env);
 *     } catch (Exception thrown) {
 *         loaded = CompletableFuture.failedFuture(thrown);
 *     }
 *     return loaded
 *         .thenApply(value -> DataFetcherResult.<String>newResult().data(value).build())
 *         .exceptionally(thrown -> {
 *             return ErrorRouter.surfaceClientErrorOrRedact(thrown, env);
 *         });
 * }
 * }</pre>
 *
 * <p>The frame knows nothing of what the body does: the body is a method of the caller's, taking
 * {@code (env, dsl)} at a root and {@code (keys, env, dsl)} under an object, its keys the parent's
 * key as one typed record of the key's columns and its answer a map from each key to its value.
 */
public final class FrameEmitter {

    private FrameEmitter() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName FUTURE = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName LOADER = ClassName.get("org.dataloader", "DataLoader");
    private static final ClassName BATCH_ENV = ClassName.get("org.dataloader", "BatchLoaderEnvironment");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName OPTIONAL = ClassName.get("java.util", "Optional");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName ITERABLE = ClassName.get("java.lang", "Iterable");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");

    /**
     * The generated runtime the frame calls into: the error router, the outcome and its error
     * mappings, the constant naming an outcome type's mappings, and how a fetcher reaches its jOOQ
     * context from an environment.
     */
    public record Runtime(ClassName errorRouter, ClassName outcome, ClassName errorMappings,
                          Function<String, String> mappingsConstant,
                          Function<String, CodeBlock> dslContext) {
        public Runtime {
            Objects.requireNonNull(errorRouter, "errorRouter");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(errorMappings, "errorMappings");
            Objects.requireNonNull(mappingsConstant, "mappingsConstant");
            Objects.requireNonNull(dslContext, "dslContext");
        }
    }

    /**
     * The connection a frame runs its body on, as the store states it for the producer: the request's
     * own in a graph with no tenant column; else at a root one keyed by the tenant its slots name,
     * under an object the key its parent handed down, or at either the key with an empty tenant part.
     */
    public sealed interface Connection {

        /** The request's own connection, the one {@link Runtime#dslContext} reaches, in an untenanted graph. */
        record Request() implements Connection {}

        /**
         * A child's run on the whole key its producer chain handed down, read and acquired by the
         * generated {@code dslHandedDown}.
         */
        record Inherited(ClassName ownedConnections) implements Connection {
            public Inherited {
                Objects.requireNonNull(ownedConnections, "ownedConnections");
            }
        }

        /**
         * A run once on each tenant's key the request may see, a root's rows, or every parent's of a
         * child, merged across tenants and each row handing its own tenant's key down; a tenant that
         * fails becomes a null element and an error at it.
         *
         * @param ownedConnections the generated connection carrier, which runs the batch per tenant
         * @param narrowing        each value naming the tenants the run is narrowed to, as an
         *                         expression over the root's environment, {@code env}, or a child
         *                         batch's first, {@code first}; none runs on every tenant the request
         *                         may see
         */
        record Scattered(ClassName ownedConnections, List<CodeBlock> narrowing) implements Connection {
            public Scattered {
                Objects.requireNonNull(ownedConnections, "ownedConnections");
                narrowing = List.copyOf(narrowing);
            }
        }

        /** A child's run on the key with an empty tenant part, its rows lying in no tenant scope. */
        record Unscoped(ClassName ownedConnections, ClassName connectionKey) implements Connection {
            public Unscoped {
                Objects.requireNonNull(ownedConnections, "ownedConnections");
                Objects.requireNonNull(connectionKey, "connectionKey");
            }
        }

        /**
         * A connection keyed by the tenant {@code reads} name, folded by the carrier into one tenant,
         * keyed, acquired by that key and handed down to the subtree.
         *
         * @param tenantType        the tenant column's Java type, boxed
         * @param ownedConnections the generated connection carrier
         * @param connectionKey     the generated key it is acquired and handed down by
         * @param reads             each value the tenant is read from, as an expression over {@code env}
         * @param noTenant          what a call whose values name no tenant gets
         */
        record Routed(TypeName tenantType, ClassName ownedConnections, ClassName connectionKey,
                      List<CodeBlock> reads, NoTenant noTenant) implements Connection {
            public Routed {
                Objects.requireNonNull(tenantType, "tenantType");
                Objects.requireNonNull(ownedConnections, "ownedConnections");
                Objects.requireNonNull(connectionKey, "connectionKey");
                reads = List.copyOf(reads);
                Objects.requireNonNull(noTenant, "noTenant");
            }
        }

        /**
         * A child's routed by the tenant its parent's row names: the value at {@code keyPosition} of
         * the parent's key is the tenant, the loader is named for it, so parents of two tenants never
         * share a batch, and the batch runs on that tenant's key, which the field hands down.
         *
         * @param tenantType        the tenant column's Java type, boxed
         * @param ownedConnections the generated connection carrier
         * @param connectionKey     the generated key the batch is acquired and handed down by
         * @param keyPosition       where in the parent's key the column naming the tenant is, from 0
         * @param empty             what a parent whose column names no tenant answers, without a
         *                          loader or a connection; absent where the column is never null
         */
        record ParentRowRouted(TypeName tenantType, ClassName ownedConnections, ClassName connectionKey,
                               int keyPosition, Optional<CodeBlock> empty) implements Connection {
            public ParentRowRouted {
                Objects.requireNonNull(tenantType, "tenantType");
                Objects.requireNonNull(ownedConnections, "ownedConnections");
                Objects.requireNonNull(connectionKey, "connectionKey");
                Objects.requireNonNull(empty, "empty");
            }
        }

        /**
         * A child's routed by the voucher its parent entity was handed: the voucher is admitted into
         * the operation's vouched-for set by the entity dispatch's admission for the declaring type, the
         * loader is named for that set, so parents of two sets never share a batch, and the batch runs on
         * the set's key, which the field hands down. A parent handed no voucher answers null, taking no
         * loader and no connection.
         *
         * @param ownedConnections the generated connection carrier
         * @param vouchedSet       the carrier's vouched-for set of the declaring type's rows
         * @param entityDispatch   the generated entity dispatch holding the admission
         * @param admitMethod      the admission's name for the declaring type
         */
        record VoucherRouted(ClassName ownedConnections, TypeName vouchedSet, ClassName entityDispatch,
                             String admitMethod) implements Connection {
            public VoucherRouted {
                Objects.requireNonNull(ownedConnections, "ownedConnections");
                Objects.requireNonNull(vouchedSet, "vouchedSet");
                Objects.requireNonNull(entityDispatch, "entityDispatch");
                Objects.requireNonNull(admitMethod, "admitMethod");
            }
        }
    }

    /** What a routed call whose values name no tenant gets. */
    public sealed interface NoTenant {

        /** Never reached: a value is always there; the carrier's fold throws if one is not. */
        record Unreachable() implements NoTenant {}

        /** The producer's empty answer, {@code value}, returned without a connection. */
        record Empty(CodeBlock value) implements NoTenant {}

        /** A client error, {@code exception} with {@code message}, before the service runs. */
        record Refuse(ClassName exception, String message) implements NoTenant {}
    }

    /**
     * The method the frame runs its producer through, named by how the frame calls it: any class and
     * method of that shape, whichever emitter wrote it.
     */
    public sealed interface Body {

        /** Called {@code owner.method(env, dsl)} at a root and {@code (keys, env, dsl)} under an object. */
        record Call(ClassName owner, String method) implements Body {
            public Call {
                Objects.requireNonNull(owner, "owner");
                Objects.requireNonNull(method, "method");
            }
        }

        /** Called {@code owner.method(dsl, env)}, the order a launcher takes its arguments in; a root's only. */
        record LauncherCall(ClassName owner, String method) implements Body {
            public LauncherCall {
                Objects.requireNonNull(owner, "owner");
                Objects.requireNonNull(method, "method");
            }
        }
    }

    /** The local the routed tenant is folded into, and the one its key is built under. */
    private static final String TENANT_LOCAL = "_tenant";
    private static final String KEY_LOCAL = "_key";

    /** The local a child routed by its parent entity's voucher holds the set the voucher joined in. */
    private static final String VOUCHED_SET_LOCAL = "vouchedSet";

    /**
     * Renders {@code row}'s frame.
     *
     * @param methodName the fetcher's generated name
     * @param valueType  what the body answers for one occurrence: its value at a root, the value per
     *                   key under an object
     * @param body       the method running the producer, and how it is called
     */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime) {
        return render(row, methodName, valueType, body, runtime, true);
    }

    /**
     * {@link #render}, where at a root {@code needsContext} says whether the body uses the jOOQ
     * context: a body that does not is handed none, so a field that touches no database takes no
     * connection.
     */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, boolean needsContext) {
        return render(row, methodName, valueType, body, runtime, needsContext, false);
    }

    /**
     * {@link #render}, where at a root {@code bodyAnswersOutcome} says the body hands back the
     * outcome itself, its errors or its success, which the frame passes on as it is rather than
     * wrapping the value as the success.
     */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, boolean needsContext,
                                    boolean bodyAnswersOutcome) {
        return render(row, methodName, valueType, body, runtime, needsContext, bodyAnswersOutcome,
            new Connection.Request());
    }

    /**
     * {@link #render}, where the frame runs its body on {@code connection}. Only a root frame is routed,
     * handing its key down to the subtree, and only a child frame inherits that key.
     */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, boolean needsContext,
                                    boolean bodyAnswersOutcome, Connection connection) {
        return render(row, methodName, valueType, body, runtime, needsContext, bodyAnswersOutcome,
            connection, CodeBlock.of(""));
    }

    /**
     * {@link #render}, where a child frame runs {@code beforeLoad} in its fetcher ahead of handing its
     * key to the loader: statements reading the fetch as {@code env}, such as the decode of the
     * arguments its call takes, so what they throw fails this field alone, routed as a throw in the
     * body is. A root frame's body runs in its fetcher already and takes none.
     */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, boolean needsContext,
                                    boolean bodyAnswersOutcome, Connection connection, CodeBlock beforeLoad) {
        if (row.root() && !beforeLoad.isEmpty()) {
            throw new IllegalArgumentException(row.coordinate() + ": only a child frame runs statements before it loads");
        }
        return render(row, methodName, valueType, body, runtime, needsContext, bodyAnswersOutcome, connection,
            beforeLoad, RootSteps.NONE);
    }

    /**
     * What a root frame runs around reaching its connection, inside its {@code try} so a throw is routed
     * as one in the body is: {@code beforeConnection} first, such as registering a failure companion, and
     * {@code beforeBody} once the connection is reached, which may return the fetcher's result early,
     * typed by what the frame declares (the value, or its outcome).
     */
    public record RootSteps(CodeBlock beforeConnection, CodeBlock beforeBody) {
        /** No step around the connection. */
        public static final RootSteps NONE = new RootSteps(CodeBlock.of(""), CodeBlock.of(""));

        public RootSteps {
            Objects.requireNonNull(beforeConnection, "beforeConnection");
            Objects.requireNonNull(beforeBody, "beforeBody");
        }
    }

    /**
     * How a child frame whose parent hands it several keys, a list of records or a member handing one,
     * puts its answer together from what each key loaded: one slot per record, holding the key's one row
     * or null where the record was null or its key reached no row; every row the keys reached, in their
     * order; or the first key's answer.
     */
    public enum Gather { ROW_PER_KEY_IN_PLACE, CONCATENATED, FIRST }

    /**
     * A child frame handed several keys: what the loader answers per key ({@code loaded}) and how the
     * answers are gathered into the field's value.
     */
    public record ManyKeys(TypeName loaded, Gather gather) {
        public ManyKeys {
            Objects.requireNonNull(loaded, "loaded");
            Objects.requireNonNull(gather, "gather");
        }
    }

    /**
     * {@link #render}, a child frame whose parent hands it several keys, read off the records the
     * parent holds or its member hands back, each loaded on its own and gathered as {@code many} says;
     * {@code valueType} is the field's value. The keys load on the request's own connection, the key
     * handed down or the key with an empty tenant part; a routed child takes one key.
     */
    public static MethodSpec renderManyKeys(FrameQuery.Row row, String methodName, TypeName valueType,
                                            Body body, Runtime runtime, Connection connection, ManyKeys many) {
        if (row.root()) {
            throw new IllegalArgumentException(row.coordinate() + ": only a child frame is handed keys");
        }
        if (!(connection instanceof Connection.Request || connection instanceof Connection.Inherited
                || connection instanceof Connection.Unscoped)) {
            throw new IllegalArgumentException(row.coordinate() + ": a child handed several keys loads them on"
                + " one connection, which " + connection + " does not name");
        }
        return child(row, methodName, valueType, body, runtime, connection, CodeBlock.of(""), many);
    }

    /** {@link #render}, a root frame running {@code steps} around reaching its connection. */
    public static MethodSpec render(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, boolean needsContext,
                                    boolean bodyAnswersOutcome, Connection connection, CodeBlock beforeLoad,
                                    RootSteps steps) {
        if (row.root() && !beforeLoad.isEmpty()) {
            throw new IllegalArgumentException(row.coordinate() + ": only a child frame runs statements before it loads");
        }
        if (!row.root() && steps != RootSteps.NONE) {
            throw new IllegalArgumentException(row.coordinate() + ": only a root frame runs steps around its connection");
        }
        // A root's tenant is read off its own arguments; a child's off what it is reached from, its
        // parent's row or the voucher its parent entity was handed, and only a child inherits a key.
        if (row.root() && (connection instanceof Connection.Inherited || connection instanceof Connection.ParentRowRouted
                    || connection instanceof Connection.VoucherRouted)
                || !row.root() && connection instanceof Connection.Routed) {
            throw new IllegalArgumentException(row.coordinate() + ": a root frame is routed by its own values and a"
                + " child's by its parent or inherits; " + connection + " does not fit");
        }
        if (connection instanceof Connection.Scattered && (bodyAnswersOutcome || row.outcome().isPresent())) {
            throw new IllegalArgumentException(row.coordinate() + ": a scattered frame answers the list its tenants"
                + " merge into, never an outcome");
        }
        if (bodyAnswersOutcome && (!row.root() || row.outcome().isEmpty())) {
            throw new IllegalArgumentException(row.coordinate() + ": only a root frame with an outcome takes it"
                + " from its body");
        }
        return row.root()
            ? root(row, methodName, valueType, body, runtime, needsContext, bodyAnswersOutcome, connection, steps)
            : child(row, methodName, valueType, body, runtime, connection, beforeLoad, null);
    }

    private static MethodSpec root(FrameQuery.Row row, String methodName, TypeName valueType,
                                   Body body, Runtime runtime, boolean needsContext,
                                   boolean bodyAnswersOutcome, Connection connection, RootSteps steps) {
        var declared = declared(row, valueType, runtime);
        var held = bodyAnswersOutcome ? declared : valueType;
        var method = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(RESULT, declared))
            .addParameter(ENV, "env")
            .beginControlFlow("try")
            .addCode(steps.beforeConnection());
        CodeBlock handDown = switch (connection) {
            case Connection.Request ignored -> {
                if (needsContext) {
                    method.addStatement("$T dsl = $L", DSL_CONTEXT, runtime.dslContext().apply("env"));
                }
                yield CodeBlock.of("");
            }
            case Connection.Inherited inherited -> throw new IllegalArgumentException(row.coordinate()
                + ": a root frame has no parent to inherit a key from");
            case Connection.ParentRowRouted routed -> throw new IllegalArgumentException(row.coordinate()
                + ": a root frame has no parent row to read a tenant off");
            case Connection.VoucherRouted routed -> throw new IllegalArgumentException(row.coordinate()
                + ": a root frame has no parent entity handed a voucher");
            // No connection of its own: the body runs on each tenant's in turn, below.
            case Connection.Scattered scattered -> CodeBlock.of("");
            case Connection.Unscoped unscoped -> {
                if (needsContext) {
                    method.addStatement("$T dsl = $T.dslFor(env, $T.defaultSource())", DSL_CONTEXT,
                        unscoped.ownedConnections(), unscoped.connectionKey());
                }
                yield CodeBlock.of("");
            }
            case Connection.Routed routed -> {
                routedKey(method, row, declared, routed, runtime);
                if (needsContext) {
                    method.addStatement("$T dsl = $T.dslFor(env, $L)", DSL_CONTEXT, routed.ownedConnections(),
                        KEY_LOCAL);
                }
                yield no.sikt.graphitron.render.ConnectionKeyHandDown.ofKey(KEY_LOCAL).builderTail();
            }
        };
        method.addCode(steps.beforeBody());
        if (connection instanceof Connection.Scattered scattered) {
            // The body once per tenant, on that tenant's key, its rows merged in the tenants' order.
            var perTenant = switch (body) {
                case Body.Call call -> CodeBlock.of("$T.$L(env, dsl)", call.owner(), call.method());
                case Body.LauncherCall launcher -> CodeBlock.of("$T.$L(dsl, env)", launcher.owner(), launcher.method());
            };
            return method
                .addStatement("$T value = $T.fanOutRows(env, dsl -> $L$L)", held, scattered.ownedConnections(), perTenant,
                    scattered.narrowing().stream().map(read -> CodeBlock.of(", $L", read)).collect(CodeBlock.joining("")))
                // Each tenant that failed becomes a null element and an error at it.
                .addStatement("return $T.collapseFanOut(env, value)", scattered.ownedConnections())
                .nextControlFlow("catch ($T thrown)", Exception.class)
                .addCode(failure(row, declared, runtime))
                .endControlFlow()
                .build();
        }
        var dsl = needsContext ? "dsl" : "null";
        method.addStatement("$T value = $L", held, switch (body) {
            case Body.Call call -> CodeBlock.of("$T.$L(env, $L)", call.owner(), call.method(), dsl);
            case Body.LauncherCall launcher -> CodeBlock.of("$T.$L($L, env)", launcher.owner(), launcher.method(), dsl);
        });
        // A write's single row that matched nothing answers the whole payload null, not a payload of nulls.
        var answer = bodyAnswersOutcome
            ? CodeBlock.of("$T.<$T>newResult().data(value)$L.build()", RESULT, declared, handDown)
            : row.bodyKind() == FrameQuery.BodyKind.WRITE && row.outcome().isPresent()
                ? CodeBlock.of("$T.<$T>newResult().data(value == null ? null : new $T.Success<>(value))$L.build()",
                    RESULT, declared, runtime.outcome(), handDown)
                : success(row, declared, CodeBlock.of("value"), runtime, handDown);
        return method
            .addStatement("return $L", answer)
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addCode(failure(row, declared, runtime))
            .endControlFlow()
            .build();
    }

    private static MethodSpec child(FrameQuery.Row row, String methodName, TypeName valueType,
                                    Body body, Runtime runtime, Connection connection,
                                    CodeBlock beforeLoad, ManyKeys many) {
        if (!(body instanceof Body.Call call)) {
            throw new IllegalArgumentException(row.coordinate() + ": a child frame calls its body with its keys,"
                + " which " + body + " does not take");
        }
        var parent = row.parent().orElseThrow();
        if (parent.key().isEmpty()) {
            throw new IllegalArgumentException(row.coordinate() + "'s parent, a row of "
                + parent.sqlName() + ", has no primary key to batch by");
        }
        if (connection instanceof Connection.ParentRowRouted || connection instanceof Connection.VoucherRouted) {
            return routedChild(row, methodName, valueType, call, runtime, connection, beforeLoad);
        }
        if (connection instanceof Connection.Scattered
                && (many != null || !row.parentRow() || row.parentOutcome() || row.outcome().isPresent())) {
            throw new IllegalArgumentException(row.coordinate() + ": a scattered child is loaded by its parent's"
                + " row, its answer the list its tenants merge into");
        }
        var constants = CodeBlock.of("$T.$L", ClassName.bestGuess(parent.constantsClassName()),
            parent.javaFieldName());
        var keyType = KeyRecord.type(parent.key());
        var keyColumns = CodeBlock.join(parent.key().stream()
            .map(c -> CodeBlock.of("$L.$L", constants, c.javaName())).toList(), ", ");
        var declared = declared(row, valueType, runtime);
        var resultType = ParameterizedTypeName.get(RESULT, declared);
        TypeName loadedType = many == null ? valueType : many.loaded();
        var batch = CodeBlock.builder()
            .add("($T<$T> keys, $T batch) -> {\n", SET, keyType, BATCH_ENV)
            .indent()
            .addStatement("$T first = ($T) batch.getKeyContextsList().get(0)", ENV, ENV);
        if (connection instanceof Connection.Scattered scattered) {
            // The body runs once per tenant, on that tenant's key, each parent's rows merged across them.
            batch.beginControlFlow("try")
                .addStatement("return $T.completedFuture($T.fanOutLoad(first, keys, dsl -> $T.$L(keys, first, dsl)$L))",
                    FUTURE, scattered.ownedConnections(), call.owner(), call.method(),
                    scattered.narrowing().stream().map(read -> CodeBlock.of(", $L", read)).collect(CodeBlock.joining("")));
        } else {
            batch.addStatement("$T dsl = $L", DSL_CONTEXT, childDsl(connection, runtime))
                // The body may throw what the call throws, checked or not; the loader's function may
                // not, so a throw becomes the batch's failed future, which the error routing below reads.
                .beginControlFlow("try")
                .addStatement("return $T.completedFuture($T.$L(keys, first, dsl))", FUTURE, call.owner(), call.method());
        }
        var batchLambda = batch
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.failedFuture(thrown)", FUTURE)
            .endControlFlow()
            .unindent()
            .add("}")
            .build();
        var loader = CodeBlock.builder()
            .add("$T<$T, $T> loader = env.getDataLoaderRegistry().computeIfAbsent(\n",
                LOADER, keyType, loadedType)
            .indent()
            .add("$L,\n", loaderName(row, connection))
            // Built with the request's options, where a consumer's batch size limit takes effect.
            .add("name -> $L);\n", LoaderConstruction.mapped(
                batchLambda, "env", runtime.errorRouter()))
            .unindent()
            .build();
        var method = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(FUTURE, resultType))
            .addParameter(ENV, "env")
            // A throw reading the key, or naming the loader, fails the same future a throw in the body
            // does, so all are routed by the one handler below. The loader is named once the key is
            // known: a parent answering without a key may have been handed no connection key to name it by.
            .addStatement("$T<$T> loaded", FUTURE, valueType)
            .beginControlFlow("try");
        if (many != null) {
            // The keys are gathered as the loader answers them; reading them is the same try's.
            method.addStatement("$T<$T<$T>> answers", FUTURE, LIST, loadedType);
        }
        var source = CodeBlock.of("env.getSource()");
        if (row.parentOutcome()) {
            // The parent is the outcome its producer handed back: the key is read off its value, and
            // its error arm, or a value of nothing, answers what nothing produced answers.
            source = CodeBlock.of("parent");
            method.addStatement("$T parent = env.getSource()", Object.class)
                .beginControlFlow("if (parent instanceof $T<?> outcome)", runtime.outcome())
                .beginControlFlow("if (!(outcome instanceof $T.Success<?> success) || success.value() == null)",
                    runtime.outcome())
                .addStatement("return $T.completedFuture($T.<$T>newResult().data($L).build())", FUTURE, RESULT,
                    declared, errorArmAnswer(row))
                .endControlFlow()
                .addStatement("parent = success.value()")
                .endControlFlow();
        }
        // Inside the try, so what it throws is routed by the handler below with a throw reading the key.
        method.addCode(beforeLoad);
        if (many != null) {
            manyKeys(method, row, source, keyType, keyColumns, loadedType, many, declared, runtime, loader);
        } else if (row.accessor().isPresent()) {
            // The key is the record the parent's member hands back; a parent handing back none has
            // no key, and its field is null.
            var accessor = row.accessor().get();
            var recordClass = ClassName.bestGuess(accessor.recordClassName());
            method.addStatement("$T keyRecord = (($T) $L).$L()", recordClass,
                    accessorParent(accessor), source, accessor.methodName())
                .beginControlFlow("if (keyRecord == null)")
                .addStatement("return $T.completedFuture(null)", FUTURE)
                .endControlFlow()
                .addCode(loader)
                .addStatement("loaded = loader.load(keyRecord.into($L), env)", keyColumns);
        } else if (!row.parentRow()) {
            // The parent holds the records a producer handed it, a record or a list of them, as a write
            // hands back what it wrote: the key is the first record's, and a parent handed none has no
            // key, and its field is null.
            method.addStatement("$T handed = $L", Object.class, source)
                .addStatement("$T keyRecord = handed instanceof $T record ? record : null", RECORD, RECORD)
                .beginControlFlow("if (handed instanceof $T<?> records && records.iterator().hasNext())", ITERABLE)
                .addStatement("keyRecord = ($T) records.iterator().next()", RECORD)
                .endControlFlow()
                .beginControlFlow("if (keyRecord == null)")
                .addStatement("return $T.completedFuture($L)", FUTURE, success(row, declared, CodeBlock.of("null"), runtime))
                .endControlFlow()
                .addCode(loader)
                .addStatement("loaded = loader.load(keyRecord.into($L), env)", keyColumns);
        } else {
            method.addCode(loader)
                .addStatement("loaded = loader.load((($T) $L).into($L), env)", RECORD, source, keyColumns);
        }
        return method
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("loaded = $T.failedFuture(thrown)", FUTURE)
            .endControlFlow()
            .addCode(CodeBlock.builder()
                .add("return loaded\n")
                .indent()
                .add(".thenApply(value -> $L)\n", connection instanceof Connection.Scattered scattered
                    // Each tenant that failed becomes a null element and an error at it.
                    ? CodeBlock.of("$T.collapseFanOut(env, value)", scattered.ownedConnections())
                    : success(row, declared, CodeBlock.of("value"), runtime))
                .add(".exceptionally(thrown -> {\n")
                .indent()
                .add(failure(row, declared, runtime))
                .unindent()
                .add("});\n")
                .unindent()
                .build())
            .build();
    }

    /**
     * The keys of a child handed several, loaded: the records the parent holds, or its member hands
     * back, a record or a list of them, in their order, each non-null one's key loaded, and the answers
     * gathered into {@code loaded} as {@code many} says. A parent handed nothing answers what nothing
     * produced answers; one handed records whose keys are all missing runs no batch.
     */
    private static void manyKeys(MethodSpec.Builder method, FrameQuery.Row row, CodeBlock source, TypeName keyType,
                                 CodeBlock keyColumns, TypeName loadedType, ManyKeys many, TypeName declared,
                                 Runtime runtime, CodeBlock loader) {
        if (row.accessor().isPresent()) {
            var accessor = row.accessor().get();
            method.addStatement("$T handed = (($T) $L).$L()", Object.class,
                accessorParent(accessor), source, accessor.methodName());
        } else {
            method.addStatement("$T handed = $L", Object.class, source);
        }
        method.beginControlFlow("if (handed == null)")
            .addStatement("return $T.completedFuture($L)", FUTURE, success(row, declared, errorArmAnswer(row), runtime))
            .endControlFlow()
            .addStatement("$T<$T> records = new $T<>()", LIST, RECORD, ARRAY_LIST)
            .beginControlFlow("if (handed instanceof $T record)", RECORD)
            .addStatement("records.add(record)")
            .nextControlFlow("else")
            .addStatement("for ($T element : ($T<?>) handed) records.add(($T) element)", Object.class, ITERABLE, RECORD)
            .endControlFlow()
            .addStatement("$T<$T> recordKeys = new $T<>(records.size())", LIST, keyType, ARRAY_LIST)
            .addStatement("for ($T record : records) if (record != null) recordKeys.add(record.into($L))", RECORD, keyColumns)
            // No key, nothing to load: an empty write may have taken no connection to hand down.
            .beginControlFlow("if (recordKeys.isEmpty())")
            .addStatement("answers = $T.completedFuture($T.of())", FUTURE, LIST)
            .nextControlFlow("else")
            .addCode(loader)
            .addStatement("answers = loader.loadMany(recordKeys, $T.nCopies(recordKeys.size(), env))", COLLECTIONS)
            .endControlFlow();
        var gather = CodeBlock.builder();
        switch (many.gather()) {
            case ROW_PER_KEY_IN_PLACE -> gather
                .addStatement("$T<$T> value = new $T<>(records.size())", LIST, loadedType, ARRAY_LIST)
                .addStatement("int next = 0")
                .addStatement("for ($T record : records) value.add(record == null ? null : loadedRows.get(next++))",
                    RECORD)
                .addStatement("return value");
            case CONCATENATED -> gather
                .addStatement("$T value = new $T<>()", ParameterizedTypeName.get(LIST, RECORD), ARRAY_LIST)
                .addStatement("for ($T answered : loadedRows) if (answered != null) value.addAll(answered)", loadedType)
                .addStatement("return value");
            case FIRST -> gather.addStatement("return loadedRows.isEmpty() ? null : loadedRows.get(0)");
        }
        method.addCode(CodeBlock.builder()
            .add("loaded = answers.thenApply(loadedRows -> {\n")
            .indent()
            .add(gather.build())
            .unindent()
            .add("});\n")
            .build());
    }

    /**
     * A child frame routed by what it is reached from: per parent, the tenant or the vouched-for set is
     * resolved before the loader is named, the name carrying it beside the response path and the
     * declaring type, so a batch holds the parents of one tenant or one set and runs on its key alone.
     * The resolution reads the parent's key, or admits its entity's voucher, so it runs inside the
     * {@code try} with the key read, a throw routed as one in the body is; and the key the batch ran on
     * is handed down with each parent's value, for the subtree to inherit.
     *
     * <pre>{@code
     * CompletableFuture<DataFetcherResult<Connections.StreamEvents>> answered;
     * try {
     *     Record1<Integer> key = ((Record) env.getSource()).into(Tables.JTI_EVENT_STREAM.STREAM_ID);
     *     Integer _tenant = OwnedConnections.divinedTenant(key.value1());
     *     ConnectionKey _key = ConnectionKey.forTenant(_tenant);
     *     DataLoader<Record1<Integer>, Connections.StreamEvents> loader = env.getDataLoaderRegistry().computeIfAbsent(
     *         OwnedConnections.tenantLoaderName(env, "Stream", _tenant),
     *         name -> ... OwnedConnections.dslFor(first, _key) ...);
     *     answered = loader.load(key, env).thenApply(value -> DataFetcherResult.<...>newResult().data(value)
     *         ... the key handed down ... .build());
     * } catch (Exception thrown) {
     *     answered = CompletableFuture.failedFuture(thrown);
     * }
     * return answered.exceptionally(thrown -> ErrorRouter.surfaceClientErrorOrRedact(thrown, env));
     * }</pre>
     */
    private static MethodSpec routedChild(FrameQuery.Row row, String methodName, TypeName valueType,
                                          Body.Call call, Runtime runtime, Connection connection,
                                          CodeBlock beforeLoad) {
        var parent = row.parent().orElseThrow();
        var constants = CodeBlock.of("$T.$L", ClassName.bestGuess(parent.constantsClassName()),
            parent.javaFieldName());
        var keyType = KeyRecord.type(parent.key());
        var keyColumns = CodeBlock.join(parent.key().stream()
            .map(c -> CodeBlock.of("$L.$L", constants, c.javaName())).toList(), ", ");
        var declared = declared(row, valueType, runtime);
        var resultType = ParameterizedTypeName.get(RESULT, declared);
        var batchLambda = CodeBlock.builder()
            .add("($T<$T> keys, $T batch) -> {\n", SET, keyType, BATCH_ENV)
            .indent()
            .addStatement("$T first = ($T) batch.getKeyContextsList().get(0)", ENV, ENV)
            .addStatement("$T dsl = $L", DSL_CONTEXT, childDsl(connection, runtime))
            .beginControlFlow("try")
            .addStatement("return $T.completedFuture($T.$L(keys, first, dsl))", FUTURE, call.owner(), call.method())
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.failedFuture(thrown)", FUTURE)
            .endControlFlow()
            .unindent()
            .add("}")
            .build();
        var answered = ParameterizedTypeName.get(FUTURE, resultType);
        var method = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(answered)
            .addParameter(ENV, "env")
            .addStatement("$T answered", answered)
            .beginControlFlow("try");
        var source = CodeBlock.of("env.getSource()");
        if (row.parentOutcome()) {
            source = CodeBlock.of("parent");
            method.addStatement("$T parent = env.getSource()", Object.class)
                .beginControlFlow("if (parent instanceof $T<?> outcome)", runtime.outcome())
                .beginControlFlow("if (!(outcome instanceof $T.Success<?> success) || success.value() == null)",
                    runtime.outcome())
                .addStatement("return $T.completedFuture($T.<$T>newResult().data($L).build())", FUTURE, RESULT,
                    declared, errorArmAnswer(row))
                .endControlFlow()
                .addStatement("parent = success.value()")
                .endControlFlow();
        }
        method.addCode(beforeLoad);
        if (connection instanceof Connection.VoucherRouted vouched) {
            // The voucher the entity dispatch carried onto the parent's slot, admitted into the set the
            // loader is named for; a parent handed none answers null without a loader or a connection.
            method.addStatement("Object voucher = $T.voucherHandedDown(env)", vouched.ownedConnections())
                .beginControlFlow("if (voucher == null)")
                .addStatement("return $T.completedFuture(null)", FUTURE)
                .endControlFlow()
                .addStatement("$T $L = $T.$L(env, voucher)", vouched.vouchedSet(), VOUCHED_SET_LOCAL,
                    vouched.entityDispatch(), vouched.admitMethod());
        }
        if (row.accessor().isPresent()) {
            var accessor = row.accessor().get();
            var recordClass = ClassName.bestGuess(accessor.recordClassName());
            method.addStatement("$T keyRecord = (($T) $L).$L()", recordClass,
                    accessorParent(accessor), source, accessor.methodName())
                .beginControlFlow("if (keyRecord == null)")
                .addStatement("return $T.completedFuture(null)", FUTURE)
                .endControlFlow()
                .addStatement("$T key = keyRecord.into($L)", keyType, keyColumns);
        } else {
            method.addStatement("$T key = (($T) $L).into($L)", keyType, RECORD, source, keyColumns);
        }
        no.sikt.graphitron.render.ConnectionKeyHandDown handDown;
        if (connection instanceof Connection.ParentRowRouted routed) {
            // The parent's column naming the tenant is a column of its key; one naming none answers
            // empty without a loader or a connection where the column may be null.
            var value = KeyRecord.cell(CodeBlock.of("key"), parent.key(), routed.keyPosition(),
                KeyRecord.table(parent));
            if (routed.empty().isPresent()) {
                method.addStatement("$T $L = $T.namedTenant($L)", routed.tenantType(), TENANT_LOCAL,
                        routed.ownedConnections(), value)
                    .beginControlFlow("if ($L == null)", TENANT_LOCAL)
                    .addStatement("return $T.completedFuture($L)", FUTURE,
                        success(row, declared, routed.empty().get(), runtime))
                    .endControlFlow();
            } else {
                method.addStatement("$T $L = $T.divinedTenant($L)", routed.tenantType(), TENANT_LOCAL,
                    routed.ownedConnections(), value);
            }
            method.addStatement("$T $L = $T.forTenant($L)", routed.connectionKey(), KEY_LOCAL, routed.connectionKey(),
                TENANT_LOCAL);
            handDown = no.sikt.graphitron.render.ConnectionKeyHandDown.ofKey(KEY_LOCAL);
        } else {
            handDown = no.sikt.graphitron.render.ConnectionKeyHandDown.ofVouchedSet(VOUCHED_SET_LOCAL);
        }
        method.addCode(CodeBlock.builder()
            .add("$T<$T, $T> loader = env.getDataLoaderRegistry().computeIfAbsent(\n",
                LOADER, keyType, valueType)
            .indent()
            .add("$L,\n", loaderName(row, connection))
            .add("name -> $L);\n", LoaderConstruction.mapped(batchLambda, "env", runtime.errorRouter()))
            .unindent()
            .build());
        return method
            .addStatement("answered = loader.load(key, env).thenApply(value -> $L)",
                success(row, declared, CodeBlock.of("value"), runtime, handDown.builderTail()))
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("answered = $T.failedFuture(thrown)", FUTURE)
            .endControlFlow()
            .addCode(CodeBlock.builder()
                .add("return answered.exceptionally(thrown -> {\n")
                .indent()
                .add(failure(row, declared, runtime))
                .unindent()
                .add("});\n")
                .build())
            .build();
    }

    /**
     * What a child under an outcome answers where the outcome holds no value: nothing was produced,
     * so null, or the empty list for a non-null list, which null would bubble past to the outcome's
     * errors. A field catching into its own outcome answers null there, its outcome being no list.
     */
    private static CodeBlock errorArmAnswer(FrameQuery.Row row) {
        return row.nonNullList() && row.outcome().isEmpty()
            ? CodeBlock.of("$T.of()", LIST)
            : CodeBlock.of("null");
    }

    /**
     * The class declaring the member a key is read through, from its binary name, so a nested class is
     * named as source names it.
     */
    private static TypeName accessorParent(FrameQuery.Accessor accessor) {
        return no.sikt.graphitron.render.CatalogRefs.decodeBindingType(accessor.parentClassName());
    }

    /** What the fetcher hands back: the value, or the value as its outcome's success. */
    private static TypeName declared(FrameQuery.Row row, TypeName valueType, Runtime runtime) {
        return row.outcome().isPresent()
            ? ParameterizedTypeName.get(runtime.outcome(), valueType)
            : valueType;
    }

    /** {@code DataFetcherResult.<T>newResult().data(value).build()}, wrapped in its outcome if any. */
    private static CodeBlock success(FrameQuery.Row row, TypeName declared, CodeBlock value,
                                     Runtime runtime) {
        return success(row, declared, value, runtime, CodeBlock.of(""));
    }

    /** {@link #success}, the result builder carrying {@code handDown} before it is built. */
    private static CodeBlock success(FrameQuery.Row row, TypeName declared, CodeBlock value,
                                     Runtime runtime, CodeBlock handDown) {
        var data = row.outcome().isPresent()
            ? CodeBlock.of("new $T.Success<>($L)", runtime.outcome(), value)
            : value;
        return CodeBlock.of("$T.<$T>newResult().data($L)$L.build()", RESULT, declared, data, handDown);
    }

    /**
     * The name a child frame's loader is registered under: the field's path, and for a child
     * inheriting its key the whole key handed down with it, for a child routed by its parent's row the
     * tenant it names, and for one routed by its entity's voucher the set the voucher joined, so every
     * batch runs on one key.
     */
    private static CodeBlock loaderName(FrameQuery.Row row, Connection connection) {
        return loaderName(row.declaringType(), connection);
    }

    /** {@link #loaderName(FrameQuery.Row, Connection)}, for a field declared on {@code declaringType}. */
    static CodeBlock loaderName(String declaringType, Connection connection) {
        return switch (connection) {
            case Connection.Inherited inherited ->
                CodeBlock.of("$T.handedDownLoaderName(env, $S)", inherited.ownedConnections(), declaringType);
            case Connection.ParentRowRouted routed ->
                CodeBlock.of("$T.tenantLoaderName(env, $S, $L)", routed.ownedConnections(), declaringType,
                    TENANT_LOCAL);
            case Connection.VoucherRouted vouched ->
                CodeBlock.of("$T.vouchedLoaderName(env, $S, $L)", vouched.ownedConnections(), declaringType,
                    VOUCHED_SET_LOCAL);
            case Connection.Request ignored -> pathName(declaringType);
            case Connection.Scattered ignored -> pathName(declaringType);
            case Connection.Unscoped ignored -> pathName(declaringType);
            case Connection.Routed ignored -> pathName(declaringType);
        };
    }

    /** The response path's keys and the declaring type: the name of a loader one key serves whole. */
    private static CodeBlock pathName(String declaringType) {
        return CodeBlock.of("$T.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S",
            String.class, "/", "@" + declaringType);
    }

    /**
     * The jOOQ context a child frame's batch runs on, off its first environment: the request's own, the
     * key its parent handed down, the key with an empty tenant part, or the key the frame routed the
     * batch to.
     */
    static CodeBlock childDsl(Connection connection, Runtime runtime) {
        return switch (connection) {
            case Connection.Request ignored -> runtime.dslContext().apply("first");
            case Connection.Inherited inherited -> CodeBlock.of("$T.dslHandedDown(first)",
                inherited.ownedConnections());
            case Connection.Unscoped unscoped -> CodeBlock.of("$T.dslFor(first, $T.defaultSource())",
                unscoped.ownedConnections(), unscoped.connectionKey());
            case Connection.Routed routed -> throw new IllegalArgumentException(
                "a child frame is not routed by its own slots");
            case Connection.Scattered scattered -> throw new IllegalArgumentException(
                "a scattered child runs on each tenant's key in turn, not on one");
            // The key the fetcher built for the tenant the loader is named for, every parent's.
            case Connection.ParentRowRouted routed -> CodeBlock.of("$T.dslFor(first, $L)", routed.ownedConnections(),
                KEY_LOCAL);
            // The set the loader is named for, closed into its key: every parent's voucher joined it.
            case Connection.VoucherRouted vouched -> CodeBlock.of("$T.dslFor(first, $T.of(first).closeVouchedAdmittedBy(first))",
                vouched.ownedConnections(), vouched.ownedConnections());
        };
    }

    /**
     * The routed tenant and its key: the reads folded into one tenant, what a call naming none gets,
     * and the key built over it.
     */
    private static void routedKey(MethodSpec.Builder method, FrameQuery.Row row, TypeName declared,
                                  Connection.Routed routed, Runtime runtime) {
        var reads = CodeBlock.join(routed.reads(), ", ");
        switch (routed.noTenant()) {
            case NoTenant.Unreachable ignored -> method.addStatement("$T $L = $T.divinedTenant($L)",
                routed.tenantType(), TENANT_LOCAL, routed.ownedConnections(), reads);
            case NoTenant.Empty empty -> {
                method.addStatement("$T $L = $T.namedTenant($L)", routed.tenantType(), TENANT_LOCAL,
                    routed.ownedConnections(), reads);
                method.beginControlFlow("if ($L == null)", TENANT_LOCAL)
                    .addStatement("return $L", success(row, declared, empty.value(), runtime))
                    .endControlFlow();
            }
            case NoTenant.Refuse refuse -> {
                method.addStatement("$T $L = $T.namedTenant($L)", routed.tenantType(), TENANT_LOCAL,
                    routed.ownedConnections(), reads);
                method.beginControlFlow("if ($L == null)", TENANT_LOCAL)
                    .addStatement("throw new $T($S)", refuse.exception(), refuse.message())
                    .endControlFlow();
            }
        }
        method.addStatement("$T $L = $T.forTenant($L)", routed.connectionKey(), KEY_LOCAL, routed.connectionKey(),
            TENANT_LOCAL);
    }

    /**
     * What a throw becomes, as the statements returning it: claimed into the outcome's error list
     * where its mappings claim it, otherwise surfaced to the client or redacted.
     */
    private static CodeBlock failure(FrameQuery.Row row, TypeName declared, Runtime runtime) {
        var b = CodeBlock.builder();
        if (row.outcome().isPresent()) {
            var constant = runtime.mappingsConstant().apply(row.outcome().get().typeName());
            b.addStatement("$T claimed = $T.claim(thrown, $T.$L, env)", Throwable.class,
                runtime.errorRouter(), runtime.errorMappings(), constant);
            b.beginControlFlow("if (claimed != null)");
            b.addStatement("return $T.<$T>newResult().data(new $T.ErrorList<>($T.of(claimed))).build()",
                RESULT, declared, runtime.outcome(), LIST);
            b.endControlFlow();
        }
        return b.addStatement("return $T.surfaceClientErrorOrRedact(thrown, env)", runtime.errorRouter())
            .build();
    }
}
