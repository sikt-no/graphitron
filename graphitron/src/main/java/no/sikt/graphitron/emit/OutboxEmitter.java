package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.OutboxQuery.Leaf;
import no.sikt.graphitron.emit.OutboxQuery.LeafKind;
import no.sikt.graphitron.emit.OutboxQuery.Message;
import no.sikt.graphitron.emit.OutboxQuery.Outcome;
import no.sikt.graphitron.emit.OutboxQuery.PayloadKind;
import no.sikt.graphitron.emit.OutboxQuery.Begin;
import no.sikt.graphitron.emit.OutboxQuery.Row;
import no.sikt.graphitron.emit.OutboxQuery.Site;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Emits the companion method of one {@code @outbox}-carrying write coordinate, and the call to it,
 * from that coordinate's row of {@link OutboxQuery}:
 * {@code static void outbox<Field>(DSLContext tx, DataFetchingEnvironment env, <written> written)}.
 *
 * <p>The method writes the field's messages, one statement each in directive order, on the
 * transaction the write ran in. A message is an {@code INSERT ... SELECT} into the configured outbox
 * table: the event, the written table's name and the JSON payload built with jOOQ's JSON
 * constructors from the message's keys, the common payload's first. A key that reads a column of the
 * written table is read by the statement's own {@code SELECT ... FROM <written> WHERE <captured
 * key>}, so the outcome costs no statement of its own and the write's {@code RETURNING} is as it
 * was; a message with no such key selects bind values only. An argument the client left out is an
 * absent key, an explicit {@code null} is {@code null}.
 *
 * <p>The captured columns come from the seam that calls the method: each site of the write
 * captures the key its own re-read is keyed on, and the method reads the written rows back by that
 * same key. The method is package-private and static so a test in the fetchers' package calls it
 * directly.
 *
 * <p>A field with {@code @outbox(on: ERROR)} messages gets a second companion,
 * {@code static void outboxFailed<Field>(DSLContext dsl, DataFetchingEnvironment env, Object claimed)}
 * ({@link #renderFailed}), which the fetcher registers with the connection carrier before it
 * acquires a connection ({@link #registration}); the carrier runs it after the field's transaction
 * rolled back, handing it the connection to write on and the error the field's {@code @error}
 * channel claimed, {@code null} where none did: the matched link of a thrown cause chain, or the
 * first {@code GraphQLError} of a {@code VALIDATION} refusal, which the errors field's type choice
 * routes to its {@code VALIDATION} member as the response does. It writes every failure message of the field in one
 * transaction of its own, from bind values only: the arguments, the scope, the session and the
 * claimed error, read as the response reads it. The success companion writes the
 * {@code SUCCESS} messages only.
 *
 * <p>Where the store states a begin message for the field ({@link OutboxQuery.Begin}), with or without
 * an {@code @outbox}, the field's transaction opens with a third,
 * {@code static void outboxBegin<Field>(DSLContext tx, DataFetchingEnvironment env)}
 * ({@link #renderBegin}), which writes the field's begin message from bind values only: the
 * arguments, the scope and the session. A field whose service owns its transactions gets a fourth
 * beside it, {@code outboxContinue<Field>}, which writes the same keys under the continuation event
 * in every transaction after the one its begin message committed in.
 */
public final class OutboxEmitter {

    private OutboxEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName JOOQ_RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName JSON_ENTRY = ClassName.get("org.jooq", "JSONEntry");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName MAP = ClassName.get("java.util", "Map");

    /** The name of the helper that renders a Java value as a JSON-valued field. */
    public static final String JSON_VALUE_HELPER = "outboxJsonValue";

    /** The companion method's generated name: {@code outbox} and the field's name. */
    public static String methodName(Row row) {
        var name = row.fieldName();
        return "outbox" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** The begin companion's generated name: {@code outboxBegin} and the field's name. */
    public static String beginMethodName(Begin begin) {
        var name = begin.fieldName();
        return "outboxBegin" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** The continuation companion's generated name: {@code outboxContinue} and the field's name. */
    public static String continuationMethodName(Begin begin) {
        var name = begin.fieldName();
        return "outboxContinue" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** The failure companion's generated name: {@code outboxFailed} and the field's name. */
    public static String failedMethodName(Row row) {
        var name = row.fieldName();
        return "outboxFailed" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /**
     * The fetcher's registration of its failure companion with the connection carrier, placed
     * before the fetcher acquires a connection so a failure to acquire or mount is covered too:
     * {@code OwnedConnections.onFieldRollback(env, List.of(<events>), (dsl, claimed) ->
     * outboxFailed<Field>(dsl, env, claimed));}. The events name the messages in the carrier's log
     * line when they cannot be written.
     *
     * @param ownedConnections the generated connection carrier
     */
    public static CodeBlock registration(Row row, ClassName ownedConnections) {
        var failures = row.failureMessages();
        if (failures.isEmpty()) {
            throw new IllegalStateException(row.typeName() + "." + row.fieldName()
                + " has no ERROR message to register");
        }
        var events = CodeBlock.join(failures.stream().map(m -> CodeBlock.of("$S", m.event())).toList(), ", ");
        return CodeBlock.builder()
            .addStatement("$T.onFieldRollback(env, $T.of($L), (dsl, claimed) -> $L(dsl, env, claimed))",
                ownedConnections, LIST, events, failedMethodName(row))
            .build();
    }

    /**
     * The call to the companion method, for the seam to place after the write inside its
     * transaction: {@code outbox<Field>(DSL.using(tx), env, <written>);}.
     */
    public static CodeBlock call(Row row, String txLocal, String writtenLocal) {
        return CodeBlock.builder()
            .addStatement("$L($T.using($L), env, $L)", methodName(row), DSL, txLocal, writtenLocal)
            .build();
    }

    /**
     * The call to the begin companion, for the seam to place as the first statement of the field's
     * transaction body: {@code outboxBegin<Field>(DSL.using(tx), env);}.
     */
    public static CodeBlock beginCall(Begin begin, String txLocal) {
        return CodeBlock.builder()
            .addStatement("$L($T.using($L), env)", beginMethodName(begin), DSL, txLocal)
            .build();
    }

    /**
     * Renders the begin companion for {@code begin}, the field's own {@code on: BEGIN} message or the
     * configured one, and where it is written first in each transaction a service opens, the
     * continuation companion: the same keys under the continuation event. Both write from bind values
     * only, the begin message reading nothing the field writes, so a field with no {@code @outbox} has
     * one as readily as a field with one.
     */
    public static List<MethodSpec> renderBegin(Begin begin, String outputPackage, Runtime runtime) {
        Objects.requireNonNull(begin, "begin");
        if (anyLeaf(begin, l -> l.kind() != LeafKind.ARGUMENT && l.kind() != LeafKind.SCOPE
                && l.kind() != LeafKind.SESSION)) {
            throw new IllegalStateException(begin.typeName() + "." + begin.fieldName()
                + " reads the result or the error on its begin message, which the store refuses");
        }
        var methods = new ArrayList<MethodSpec>();
        methods.add(beginLike(begin, begin.message(), beginMethodName(begin),
            "Writes the begin message of {@code $L.$L} first in its transaction, from what the field was\n"
                + "called with.\n", outputPackage, runtime));
        begin.continuationEvent().ifPresent(event -> {
            var m = begin.message();
            var continuation = new Message(m.ordinal(), m.outcome(), m.writtenIn(), event, m.leaves());
            methods.add(beginLike(begin, continuation, continuationMethodName(begin),
                "Writes the continuation of {@code $L.$L}'s begin message first in each transaction its\n"
                    + "service opens after the one its begin message committed in.\n", outputPackage, runtime));
        });
        return methods;
    }

    private static MethodSpec beginLike(Site row, Message message, String name, String javadoc,
                                        String outputPackage, Runtime runtime) {
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.STATIC)
            .addParameter(DSL_CONTEXT, "tx")
            .addParameter(ENV, "env")
            .addJavadoc(javadoc, row.typeName(), row.fieldName());
        var body = CodeBlock.builder();
        body.add(prelude(row));
        body.add(message(row, message, false, List.of(), outputPackage, runtime));
        return wrapped(method, body.build(), runtime);
    }

    /**
     * The helper every companion method of a fetchers class shares: a Java value, as an argument
     * map or list carries it, as a JSON-valued field.
     */
    public static MethodSpec jsonValueHelper() {
        var wildcardList = ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(Object.class));
        return MethodSpec.methodBuilder(JSON_VALUE_HELPER)
            .addModifiers(Modifier.STATIC)
            .returns(ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class)))
            .addParameter(Object.class, "value")
            .addJavadoc("A Java value, as an argument map or list or a service's answer carries it, as a\n"
                + "JSON-valued field: a map an object of its entries, any other iterable an array of its\n"
                + "elements, an enum its name, and a scalar itself.\n")
            .beginControlFlow("if (value instanceof $T<?, ?> map)", MAP)
            .addStatement("$T<$T<?>> entries = new $T<>()", LIST, JSON_ENTRY, ARRAY_LIST)
            .addStatement("map.forEach((k, v) -> entries.add($T.key($T.valueOf(k)).value($L(v))))",
                DSL, String.class, JSON_VALUE_HELPER)
            .addStatement("return $T.jsonbObject(entries)", DSL)
            .endControlFlow()
            .beginControlFlow("if (value instanceof $T<?> iterable)", Iterable.class)
            .addStatement("$T<$T<?>> items = new $T<>()", LIST, FIELD, ARRAY_LIST)
            .addStatement("iterable.forEach(v -> items.add($L(v)))", JSON_VALUE_HELPER)
            .addStatement("return $T.jsonbArray(items)", DSL)
            .endControlFlow()
            .beginControlFlow("if (value instanceof $T<?> e)", Enum.class)
            .addStatement("return $T.val(e.name())", DSL)
            .endControlFlow()
            .beginControlFlow("if (value == null)")
            .addStatement("return $T.val(($T) null, $T.VARCHAR)", DSL, Object.class,
                ClassName.get("org.jooq.impl", "SQLDataType"))
            .endControlFlow()
            .beginControlFlow("if (value instanceof $T || value instanceof $T || value instanceof $T)",
                String.class, Number.class, Boolean.class)
            .addStatement("return $T.val(value)", DSL)
            .endControlFlow()
            .addStatement("return $T.val($T.valueOf(value))", DSL, String.class)
            .build();
    }

    /**
     * Renders the companion method for {@code row}.
     *
     * @param listResult      whether the write captured many rows: the written parameter is a
     *                        {@code Result} and a column or id leaf becomes an array
     * @param capturedColumns the written table's columns the write captured, by generated name: the
     *                        key the statements read the written rows back by
     * @param outputPackage   the package the node-id encoder is generated under
     * @param runtime         what the emitter takes from the generated runtime it may not name itself
     */
    public static MethodSpec render(Row row, boolean listResult, List<String> capturedColumns,
                                    String outputPackage, Runtime runtime) {
        Objects.requireNonNull(row, "row");
        if (!(row.producer() instanceof OutboxQuery.Write write)) {
            throw new IllegalStateException(row.typeName() + "." + row.fieldName()
                + " is no write; a service's messages are rendered by renderService");
        }
        if (capturedColumns.isEmpty()) {
            throw new IllegalStateException("the write at " + row.typeName() + "." + row.fieldName()
                + " captures no column, so its messages cannot read the written rows back");
        }
        row = row.only(Outcome.SUCCESS);
        var table = CatalogRefs.className(write.table().tableClassName());
        var constants = CatalogRefs.className(write.table().constantsClassName());
        TypeName writtenType = listResult
            ? ParameterizedTypeName.get(RESULT, WildcardTypeName.subtypeOf(JOOQ_RECORD))
            : JOOQ_RECORD;
        var method = MethodSpec.methodBuilder(methodName(row))
            .addModifiers(Modifier.STATIC)
            .addParameter(DSL_CONTEXT, "tx")
            .addParameter(ENV, "env")
            .addParameter(writtenType, "written")
            .addJavadoc("Writes the messages of {@code $L.$L}, one statement each in directive order, on the\n"
                + "transaction of the write that produced {@code written}. Nothing is written when\n"
                + "the write matched nothing.\n", row.typeName(), row.fieldName());
        method.addStatement(listResult ? "if (written.isEmpty()) return" : "if (written == null) return");
        method.addStatement("$T t = $T.$L", table, constants, write.table().javaFieldName());
        var body = CodeBlock.builder();
        var keyed = keyCondition(capturedColumns, listResult);
        body.addStatement("$T keyed = $L", CONDITION, keyed);

        body.add(prelude(row));
        for (var message : row.messages()) {
            body.add(message(row, message, listResult, capturedColumns, outputPackage, runtime));
        }
        return wrapped(method, body.build(), runtime);
    }

    /**
     * Renders the companion method for {@code row}, a mutation field a {@code @service} answers: it
     * takes what the service handed back and reads its {@code $result} keys off it, a member through
     * the methods its path calls and a node id from the record a member returns, so no statement reads
     * anything back. It is called inside the transaction the service was handed, or where the service
     * owns its transactions ({@link OutboxQuery.WrittenIn#AFTER_SERVICE}), after it returned, in a
     * transaction of its own.
     *
     * @param resultType what the service's call answers, the type the companion takes it as
     */
    public static MethodSpec renderService(Row row, TypeName resultType, String outputPackage, Runtime runtime) {
        Objects.requireNonNull(row, "row");
        if (!(row.producer() instanceof OutboxQuery.Service)) {
            throw new IllegalStateException(row.typeName() + "." + row.fieldName()
                + " is a write; its messages are rendered by render");
        }
        row = row.only(Outcome.SUCCESS);
        var method = MethodSpec.methodBuilder(methodName(row))
            .addModifiers(Modifier.STATIC)
            .addParameter(DSL_CONTEXT, "tx")
            .addParameter(ENV, "env")
            .addParameter(resultType, "result")
            .addJavadoc("Writes the messages of {@code $L.$L}, one statement each in directive order, on\n"
                + "{@code tx}, reading its keys off what the service returned.\n",
                row.typeName(), row.fieldName());
        var body = CodeBlock.builder();
        body.add(prelude(row));
        for (var message : row.messages()) {
            body.add(message(row, message, false, List.of(), outputPackage, runtime));
        }
        return wrapped(method, body.build(), runtime);
    }

    /**
     * Renders the failure companion for {@code row}'s {@code ERROR} messages: every one of them in one
     * owned transaction opened on {@code dsl}, so they commit together, from bind values only. Where
     * {@code claimed} is {@code null} every {@code $error} key is absent; otherwise its type is the one
     * the errors field's type resolver chooses, and each field is read as that type's fetcher reads
     * it, so the message names the error the client was shown. Two methods: the companion
     * {@link #failedMethodName} the fetcher registers, which opens the transaction and wraps a failure
     * in the outbox's exception, and the statements it runs inside, {@code <companion>Messages}.
     */
    public static List<MethodSpec> renderFailed(Row row, String outputPackage, Runtime runtime) {
        Objects.requireNonNull(row, "row");
        row = row.only(Outcome.ERROR);
        String inner = failedMethodName(row) + "Messages";
        var companion = MethodSpec.methodBuilder(failedMethodName(row))
            .addModifiers(Modifier.STATIC)
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ENV, "env")
            .addParameter(Object.class, "claimed")
            .addJavadoc("Writes the failure messages of {@code $L.$L} after its transaction rolled back, all in\n"
                + "one transaction on {@code dsl}. {@code claimed} is the error the field's {@code @error}\n"
                + "channel claimed the failure as, a thrown cause or a validation refusal's error, or\n"
                + "{@code null}, which leaves every {@code $$error} key out.\n",
                row.typeName(), row.fieldName());
        var opened = CodeBlock.builder()
            .add(OwnedScope.transactionResult(OwnedScope.provider(outputPackage), "dsl")).add("{\n").indent()
            .addStatement("$L($T.using(tx), env, claimed)", inner, DSL)
            .addStatement("return null")
            .unindent().add("});\n")
            .build();
        var statements = MethodSpec.methodBuilder(inner)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(DSL_CONTEXT, "tx")
            .addParameter(ENV, "env")
            .addParameter(Object.class, "claimed")
            .addJavadoc("The statements of {@link #$L}, on the transaction it opened.\n", failedMethodName(row));
        statements.addCode(prelude(row));
        if (anyLeaf(row, l -> l.kind().readsError())) {
            var source = row.errors().orElseThrow();
            statements.addStatement("$T errorType = claimed == null ? null : $L", String.class,
                source.polymorphic()
                    ? runtime.errorReads().typeChoice(source.containerName(), "claimed", "env")
                    : CodeBlock.of("$S", source.containerName()));
        }
        for (var message : row.messages()) {
            statements.addCode(message(row, message, false, List.of(), outputPackage, runtime));
        }
        return List.of(wrapped(companion, opened, runtime), statements.build());
    }

    /** The locals the messages share: the scope members they read and the arguments at their roots. */
    private static CodeBlock prelude(Site row) {
        var body = CodeBlock.builder();
        var needsOperation = anyLeaf(row, l -> l.kind() == LeafKind.SCOPE && "operationName".equals(l.path()));
        var needsAlias = anyLeaf(row, l -> l.kind() == LeafKind.SCOPE && "alias".equals(l.path()));
        var needsExecution = anyLeaf(row, l -> l.kind() == LeafKind.SCOPE && "executionId".equals(l.path()));
        var needsResponseKey = anyLeaf(row, l -> l.kind() == LeafKind.SCOPE && "responseKey".equals(l.path()));
        if (needsResponseKey) {
            body.addStatement("$T responseKey = env.getField().getResultKey()", String.class);
        }
        if (needsExecution) {
            body.addStatement("$T executionId = env.getExecutionId().toString()", String.class);
        }
        if (needsOperation) {
            body.addStatement("$T operationName = env.getOperationDefinition().getName()", String.class);
        }
        if (needsAlias) {
            body.addStatement("$T alias = env.getField().getAlias()", String.class);
        }
        for (var argument : argumentRoots(row)) {
            body.addStatement("$T $L = env.getArgument($S)", Object.class, argLocal(argument), argument);
        }
        return body.build();
    }

    /** The statements inside a try that wraps a failing one in the outbox's own exception. */
    private static MethodSpec wrapped(MethodSpec.Builder method, CodeBlock body, Runtime runtime) {
        method.beginControlFlow("try");
        method.addCode(body);
        method.nextControlFlow("catch ($T e)", RuntimeException.class);
        method.addStatement("throw new $T(e)", runtime.emitException());
        method.endControlFlow();
        return method.build();
    }


    /**
     * What the emitter takes from the generated runtime and may not name itself: the exception a
     * failing statement is wrapped in, and the read of one session handle member.
     */
    public record Runtime(ClassName emitException, SessionMemberRead sessionMember, ErrorReads errorReads) {
        public Runtime {
            Objects.requireNonNull(emitException, "emitException");
            Objects.requireNonNull(sessionMember, "sessionMember");
            Objects.requireNonNull(errorReads, "errorReads");
        }
    }

    /**
     * The generated reads a failure message's {@code $error} keys call, which the emitter may not
     * name itself: the type choice the errors field's type resolver makes, and the read of one field
     * of one {@code @error} type the way that type's own fetcher reads it.
     */
    public interface ErrorReads {
        /** The name of the {@code @error} type {@code source} resolves to under the union or interface. */
        CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal);

        /** {@code field} of {@code memberType}, read off {@code source} under the field {@code env} names. */
        CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal);
    }

    /**
     * The expression that reads one member of the session handle on the companion's own
     * {@code tx}, the connection the message's statement runs on, and fails where no handle was
     * mounted on it.
     */
    @FunctionalInterface
    public interface SessionMemberRead {
        CodeBlock read(String member, String coordinate);
    }

    private static boolean anyLeaf(Site row, java.util.function.Predicate<Leaf> test) {
        return row.messages().stream().flatMap(m -> m.leaves().stream()).anyMatch(test);
    }

    /** The distinct arguments the messages read, in first-read order. */
    private static List<String> argumentRoots(Site row) {
        var roots = new LinkedHashSet<String>();
        row.messages().stream().flatMap(m -> m.leaves().stream())
            .filter(l -> l.kind() == LeafKind.ARGUMENT)
            .forEach(l -> roots.add(l.steps().getFirst()));
        return List.copyOf(roots);
    }

    private static String argLocal(String argument) {
        return "arg_" + argument.replaceAll("[^A-Za-z0-9_]", "_");
    }

    /** The condition that reads the written rows back by the captured key. */
    private static CodeBlock keyCondition(List<String> columns, boolean listResult) {
        var conditionCols = columns.stream().map(c -> CodeBlock.of("t.$L", c)).toList();
        boolean single = columns.size() == 1;
        if (listResult) {
            if (single) {
                return CodeBlock.of("$L.in(written.getValues($L))", conditionCols.getFirst(),
                    conditionCols.getFirst());
            }
            return CodeBlock.of("$T.row($L).in(written.stream().map(r -> $T.row($L)).toList())",
                DSL, CodeBlock.join(conditionCols, ", "), DSL,
                CodeBlock.join(conditionCols.stream().map(c -> CodeBlock.of("r.get($L)", c)).toList(), ", "));
        }
        if (single) {
            return CodeBlock.of("$L.eq(written.get($L))", conditionCols.getFirst(), conditionCols.getFirst());
        }
        return CodeBlock.of("$T.row($L).eq($T.row($L))", DSL, CodeBlock.join(conditionCols, ", "), DSL,
            CodeBlock.join(conditionCols.stream().map(c -> CodeBlock.of("written.get($L)", c)).toList(), ", "));
    }

    /** The JSON constructor family a payload of this Java type takes: jsonb unless the type is json. */
    private static String jsonFamily(String payloadBindingType) {
        return payloadBindingType.endsWith(".JSON") ? "json" : "jsonb";
    }

    private static CodeBlock message(Site row, Message message, boolean listResult,
                                     List<String> capturedColumns, String outputPackage,
                                     Runtime runtime) {
        var destination = row.target();
        var family = jsonFamily(switch (destination) {
            case OutboxQuery.Target t -> t.payloadColumn().bindingType();
            case OutboxQuery.RoutineTarget r -> r.payloadBindingType();
        });
        var entries = "m" + message.ordinal();
        var b = CodeBlock.builder();
        b.addStatement("$T<$T<?>> $L = new $T<>()", LIST, JSON_ENTRY, entries, ARRAY_LIST);
        boolean readsColumns = false;
        int leafIndex = 0;
        for (var leaf : message.leaves()) {
            readsColumns |= leaf.kind() == LeafKind.RESULT_COLUMN;
            b.add(leaf(row, leaf, entries, "p" + message.ordinal() + "_" + leafIndex++, listResult,
                capturedColumns, outputPackage, runtime));
        }
        // The payload as the constructor builds it, cast to text where the destination takes text.
        CodeBlock payload = CodeBlock.of("$T.$LObject($L)", DSL, family, entries);
        var payloadKind = switch (destination) {
            case OutboxQuery.Target t -> t.payloadKind();
            case OutboxQuery.RoutineTarget r -> r.payloadKind();
        };
        if (payloadKind == PayloadKind.TEXT) {
            payload = CodeBlock.of("$L.cast($T.class)", payload, String.class);
        }
        if (destination instanceof OutboxQuery.RoutineTarget routine) {
            b.add(routineCall(row, message, routine, payload, readsColumns));
            return b.build();
        }
        var target = (OutboxQuery.Target) destination;
        var typeColumn = columnRef(target, target.typeColumn());
        var columns = new ArrayList<CodeBlock>();
        var values = new ArrayList<CodeBlock>();
        columns.add(typeColumn);
        values.add(CodeBlock.of("$T.val($S)", DSL, message.event()));
        columns.add(columnRef(target, target.payloadColumn()));
        values.add(payload);
        var select = CodeBlock.of("$T.select($L)", DSL, CodeBlock.join(values, ", "));
        if (readsColumns) {
            select = CodeBlock.of("$L.from(t).where(keyed)", select);
        }
        b.addStatement("tx.insertInto($T.$L, $L).select($L).execute()",
            CatalogRefs.className(target.table().constantsClassName()), target.table().javaFieldName(),
            CodeBlock.join(columns, ", "), select);
        return b.build();
    }

    /**
     * A message written through the outbox routine: the payload is evaluated once, by a select of its
     * JSON constructor (from the written rows where a leaf reads a column of them), and the routine is
     * called with it and the event, each at the position of the parameter its role landed in. A written row the select cannot find passes
     * nothing, as the table form inserts nothing.
     */
    private static CodeBlock routineCall(Site row, Message message, OutboxQuery.RoutineTarget routine,
                                         CodeBlock payload, boolean readsColumns) {
        var b = CodeBlock.builder();
        var body = "body" + message.ordinal();
        TypeName bodyType = routine.payloadKind() == PayloadKind.TEXT ? ClassName.get(String.class)
            : ClassName.get("org.jooq", routine.payloadBindingType().endsWith(".JSON") ? "JSON" : "JSONB");
        var select = CodeBlock.of("tx.select($L)", payload);
        if (readsColumns) {
            select = CodeBlock.of("$L.from(t).where(keyed)", select);
        }
        b.addStatement("$T $L = $L.fetchOne(0, $T.class)", bodyType, body, select, bodyType);
        var arguments = new ArrayList<CodeBlock>();
        arguments.add(CodeBlock.of("tx.configuration()"));
        for (int position = 0; position < routine.parameterCount(); position++) {
            if (position == routine.typePosition()) {
                arguments.add(CodeBlock.of("$S", message.event()));
            } else {
                arguments.add(CodeBlock.of("$L", body));
            }
        }
        b.beginControlFlow("if ($L != null)", body)
            .addStatement("$T.$L($L)", CatalogRefs.className(routine.routinesClassName()),
                routine.methodName(), CodeBlock.join(arguments, ", "))
            .endControlFlow();
        return b.build();
    }

    private static CodeBlock columnRef(OutboxQuery.Target target, RoutineWriteQuery.Column column) {
        return CodeBlock.of("$T.$L.$L", CatalogRefs.className(target.table().constantsClassName()),
            target.table().javaFieldName(), column.javaName());
    }

    /**
     * The row a result or error leaf is read through: a begin message reads neither, as
     * {@link #renderBegin} checks before it renders one.
     */
    private static Row rowOf(Site site) {
        if (site instanceof Row row) {
            return row;
        }
        throw new IllegalStateException(site.typeName() + "." + site.fieldName()
            + " reads the result or the error on its begin message, which the store refuses");
    }

    /** The statements that add one leaf's entry to the message's list. */
    private static CodeBlock leaf(Site row, Leaf leaf, String entries, String local, boolean listResult,
                                  List<String> capturedColumns, String outputPackage,
                                  Runtime runtime) {
        var key = CodeBlock.of("$T.key($S)", DSL, leaf.key());
        return switch (leaf.kind()) {
            case SCOPE -> scopeLeaf(row, leaf, entries, key);
            case SESSION -> CodeBlock.builder()
                .addStatement("$L.add($L.value($L($L)))", entries, key, JSON_VALUE_HELPER,
                    runtime.sessionMember().read(leaf.path(), row.typeName() + "." + row.fieldName()))
                .build();
            case ARGUMENT -> argumentLeaf(row, leaf, entries, key, local, outputPackage);
            case ERROR -> errorLeaf(rowOf(row), leaf, entries, key, local, runtime);
            case ERROR_CONSTRUCT, ERROR_CONSTRUCT_FIELD ->
                constructedErrorLeaf(rowOf(row), leaf, entries, key, local, outputPackage, runtime);
            case RESULT_COLUMN -> CodeBlock.builder()
                .addStatement("$L.add($L.value($L))", entries, key,
                    listResult ? CodeBlock.of("$T.jsonbArrayAgg(t.$L)", DSL, leaf.column().javaName())
                               : CodeBlock.of("t.$L", leaf.column().javaName()))
                .build();
            case RESULT_ROOT, RESULT_NODE_ID, RESULT_MEMBER -> rowOf(row).producer() instanceof OutboxQuery.Service
                ? valueLeaf(row, leaf, entries, key, local, outputPackage)
                : CodeBlock.builder()
                    .addStatement("$L.add($L.value($L))", entries, key,
                        nodeIds(row, leaf, listResult, outputPackage))
                    .build();
        };
    }

    /**
     * A {@code $result} key over a service's returned value: the value itself, a member read through
     * the methods its path calls, or a node id encoded from the record the last of them returns, or
     * the one key column of it the path names, read off that record. A value missing on the way is a
     * JSON null.
     */
    private static CodeBlock valueLeaf(Site row, Leaf leaf, String entries, CodeBlock key, String local,
                                       String outputPackage) {
        var b = CodeBlock.builder();
        String current = "result";
        int step = 0;
        for (var accessor : leaf.accessors()) {
            String next = local + "_" + step++;
            // A member's declared yield, boxed so a missing parent reads as null; the member a field
            // takes a record's keys through is read as a jOOQ record, which the encoding reads.
            TypeName type = accessor.slotType() == null ? JOOQ_RECORD
                : SessionIdentityRows.typeOf(accessor.slotType()).box();
            b.addStatement("$T $L = $L == null ? null : $L.$L()", type, next, current, current,
                accessor.method());
            current = next;
        }
        if (leaf.kind() != LeafKind.RESULT_NODE_ID) {
            return b.addStatement("$L.add($L.value($L($L)))", entries, key, JSON_VALUE_HELPER, current).build();
        }
        var node = row.nodeKeys().get(leaf.nodeType());
        if (node == null || node.columns().isEmpty()) {
            throw new IllegalStateException("the node type " + leaf.nodeType() + " read by "
                + row.typeName() + "." + row.fieldName() + " states no key column");
        }
        String record = current;
        if (leaf.keyPosition() != null) {
            var column = node.columns().get(leaf.keyPosition());
            return b.addStatement("$L.add($L.value($L($L == null ? null : $L.get($T.$L.$L))))",
                    entries, key, JSON_VALUE_HELPER, record, record,
                    CatalogRefs.className(node.table().constantsClassName()), node.table().javaFieldName(),
                    column.javaName())
                .build();
        }
        var encoder = ClassName.get(outputPackage + ".util", "NodeIdEncoder");
        var args = CodeBlock.join(node.columns().stream()
            .map(c -> CodeBlock.of("$L.get($T.$L.$L)", record,
                CatalogRefs.className(node.table().constantsClassName()), node.table().javaFieldName(),
                c.javaName())).toList(), ", ");
        return b.addStatement("$L.add($L.value($L == null ? $T.val(($T) null, $T.class) : $T.val($T.$L($L))))",
                entries, key, current, DSL, String.class, String.class, DSL, encoder,
                NodeIdHelperNames.encode(leaf.nodeType()), args)
            .build();
    }


    /**
     * An {@code $error} key: absent when nothing claimed the failure, else the claimed error's type
     * name, or one of its fields read the way the type's fetcher reads it for the response.
     */
    private static CodeBlock errorLeaf(Row row, Leaf leaf, String entries, CodeBlock key, String local,
                                       Runtime runtime) {
        var b = CodeBlock.builder().beginControlFlow("if (errorType != null)");
        if ("__typename".equals(leaf.path())) {
            b.addStatement("$L.add($L.value(errorType))", entries, key);
            return b.endControlFlow().build();
        }
        var source = row.errors().orElseThrow();
        b.add("$T $L = switch (errorType) {\n", Object.class, local).indent();
        for (var member : source.memberTypes()) {
            b.add("case $S -> $L;\n", member, runtime.errorReads().fieldRead(member, leaf.path(), "claimed", "env"));
        }
        b.add("default -> null;\n").unindent().add("};\n");
        b.addStatement("$L.add($L.value($L($L)))", entries, key, JSON_VALUE_HELPER, local);
        return b.endControlFlow().build();
    }

    /**
     * An {@code $error} key reading a field a {@code @construct} of texts builds on every member:
     * absent when nothing claimed the failure, else the record the claimed error's type's field
     * returns, read the way that fetcher reads it, as a JSON object of its components keyed by the
     * constructed type's field names, or the one component the key names. Every such component is a
     * text, so every value is a JSON string.
     */
    private static CodeBlock constructedErrorLeaf(Row row, Leaf leaf, String entries, CodeBlock key, String local,
                                                  String outputPackage, Runtime runtime) {
        var constructed = Objects.requireNonNull(leaf.constructed(), "the constructed read of " + leaf.key());
        var record = ProjectionEmitter.constructRecordClass(outputPackage, constructed.type());
        String value = local + "Record";
        var b = CodeBlock.builder().beginControlFlow("if (errorType != null)");
        var source = row.errors().orElseThrow();
        b.add("$T $L = switch (errorType) {\n", Object.class, local).indent();
        for (var member : source.memberTypes()) {
            b.add("case $S -> $L;\n", member,
                runtime.errorReads().fieldRead(member, constructed.field(), "claimed", "env"));
        }
        b.add("default -> null;\n").unindent().add("};\n");
        b.beginControlFlow("if ($L instanceof $T $L)", local, record, value);
        if (leaf.kind() == LeafKind.ERROR_CONSTRUCT) {
            b.addStatement("$L.add($L.value($T.jsonbObject($L)))", entries, key, DSL, CodeBlock.join(
                constructed.components().stream().map(c -> CodeBlock.of("$T.key($S).value($L.$L())", DSL,
                    c.field(), value, c.accessor())).toList(), ", "));
        } else {
            var component = constructed.components().getFirst();
            b.addStatement("$L.add($L.value($L.$L()))", entries, key, value, component.accessor());
        }
        b.endControlFlow();
        return b.endControlFlow().build();
    }

    private static CodeBlock scopeLeaf(Site row, Leaf leaf, String entries, CodeBlock key) {
        return switch (leaf.path()) {
            case "coordinate" -> CodeBlock.builder()
                .addStatement("$L.add($L.value($S))", entries, key, row.typeName() + "." + row.fieldName())
                .build();
            case "operationName" -> CodeBlock.builder()
                .beginControlFlow("if (operationName != null)")
                .addStatement("$L.add($L.value(operationName))", entries, key)
                .endControlFlow().build();
            case "alias" -> CodeBlock.builder()
                .beginControlFlow("if (alias != null)")
                .addStatement("$L.add($L.value(alias))", entries, key)
                .endControlFlow().build();
            case "executionId" -> CodeBlock.builder()
                .addStatement("$L.add($L.value(executionId))", entries, key)
                .build();
            case "responseKey" -> CodeBlock.builder()
                .addStatement("$L.add($L.value(responseKey))", entries, key)
                .build();
            default -> throw new IllegalStateException("the scope member '" + leaf.path()
                + "' of " + row.typeName() + "." + row.fieldName() + " is not one the store admits");
        };
    }

    /**
     * An argument leaf: the value the client sent at the path, absent where an argument or an input
     * field on the way was left out, {@code null} where the last was set to it. A value that is an
     * object or a list is rendered as the JSON it is. A path through a list reads each element: one
     * JSON array per list read through, in the order sent, an element with no value at the path
     * giving {@code null} at its place; the list itself, or anything above it, left out or
     * {@code null} leaves the key absent. The walk follows the landing's stored steps, not the
     * written path, so a key column named past a node id ends on the id it decodes.
     */
    private static CodeBlock argumentLeaf(Site row, Leaf leaf, String entries, CodeBlock key, String local,
                                          String outputPackage) {
        var steps = leaf.steps();
        var root = CodeBlock.of("$L", argLocal(steps.getFirst()));
        var landing = landing(row, leaf, outputPackage);
        // Down to the first list, or to the landing where there is none, the key is absent unless every
        // step was sent; a list must be there to be read, while the landing may have been sent as null.
        int firstList = leaf.lists().stream().mapToInt(Integer::intValue).min().orElse(steps.size() - 1);
        var reached = ArgumentReads.reached(steps, firstList, root, local,
            leaf.lists().isEmpty() ? ArgumentReads.AtLast.SENT : ArgumentReads.AtLast.NON_NULL);
        String read = local + "_read";
        return CodeBlock.builder()
            .beginControlFlow("if ($L)", reached.condition())
            .add(ArgumentReads.throughLists(steps, leaf.lists(), firstList, reached.value(), read, landing))
            .addStatement("$L.add($L.value($L($L)))", entries, key, JSON_VALUE_HELPER, read)
            .endControlFlow()
            .build();
    }

    /**
     * What an argument key renders at its landing: the value as the client sent it, or, where the key
     * names a key column past a node id, that column decoded out of the id, or out of each id where
     * the landing is a list of them, in the list's order. A value that is no id, or an id that does
     * not decode as one of the node's, gives {@code null}.
     *
     * <pre>{@code
     * if (value instanceof String id) {
     *     Object[] key = NodeIdEncoder.decodeColumns("FilmActor", id, FILM_ACTOR.ACTOR_ID, FILM_ACTOR.FILM_ID);
     *     into = key == null ? null : key[0];
     * }
     * }</pre>
     */
    private static ArgumentReads.Landing landing(Site row, Leaf leaf, String outputPackage) {
        if (leaf.keyPosition() == null) {
            return ArgumentReads.Landing.asIs();
        }
        var node = row.nodeKeys().get(leaf.nodeType());
        if (node == null) {
            throw new IllegalStateException("the node type " + leaf.nodeType() + " read by "
                + row.typeName() + "." + row.fieldName() + " states no key column");
        }
        var encoder = ClassName.get(outputPackage + ".util", "NodeIdEncoder");
        if (node.isConstructed()) {
            return listLanding(leaf, constructedDecode(leaf, encoder));
        }
        var tables = ClassName.bestGuess(node.table().constantsClassName());
        var columns = CodeBlock.join(node.columns().stream()
            .map(c -> CodeBlock.of("$T.$L.$L", tables, node.table().javaFieldName(), c.javaName())).toList(), ", ");
        ArgumentReads.Landing decode = (value, into, names) -> {
            String id = names.get();
            String decoded = names.get();
            return CodeBlock.builder()
                .beginControlFlow("if ($L instanceof $T $L)", value, String.class, id)
                .addStatement("$T[] $L = $T.decodeColumns($S, $L, $L)", Object.class, decoded, encoder,
                    node.typeId(), id, columns)
                .addStatement("$L = $L == null ? null : $L[$L]", into, decoded, decoded, leaf.keyPosition())
                .endControlFlow()
                .build();
        };
        return listLanding(leaf, decode);
    }

    /**
     * The key slot an argument key names past an id of a node a {@code @construct} builds, decoded
     * through the encoder's {@code decode<Type>}, whose record holds the key's slots in key order.
     *
     * <pre>{@code
     * if (value instanceof String id) {
     *     Record key = NodeIdEncoder.decodeConstructedLanguage(id);
     *     into = key == null ? null : key.get(0);
     * }
     * }</pre>
     */
    private static ArgumentReads.Landing constructedDecode(Leaf leaf, ClassName encoder) {
        return (value, into, names) -> {
            String id = names.get();
            String decoded = names.get();
            return CodeBlock.builder()
                .beginControlFlow("if ($L instanceof $T $L)", value, String.class, id)
                .addStatement("$T $L = $T.$L($L)", ClassName.get("org.jooq", "Record"), decoded, encoder,
                    NodeIdHelperNames.decode(leaf.nodeType()), id)
                .addStatement("$L = $L == null ? null : $L.get($L)", into, decoded, decoded, leaf.keyPosition())
                .endControlFlow()
                .build();
        };
    }

    /** {@code decode} at one landing, or at each id of a list of them, in the list's order. */
    private static ArgumentReads.Landing listLanding(Leaf leaf, ArgumentReads.Landing decode) {
        if (!leaf.landingIsList()) {
            return decode;
        }
        return (value, into, names) -> {
            String ids = names.get();
            String out = names.get();
            String id = names.get();
            String each = names.get();
            return CodeBlock.builder()
                .beginControlFlow("if ($L instanceof $T<?> $L)", value, LIST, ids)
                .addStatement("$T<$T> $L = new $T<>($L.size())", LIST, Object.class, out, ARRAY_LIST, ids)
                .beginControlFlow("for ($T $L : $L)", Object.class, id, ids)
                .addStatement("$T $L = null", Object.class, each)
                .add(decode.assign(CodeBlock.of("$L", id), each, names))
                .addStatement("$L.add($L)", out, each)
                .endControlFlow()
                .addStatement("$L = $L", into, out)
                .endControlFlow()
                .build();
        };
    }

    /**
     * The encoded node id(s) of the written rows, or the one key column of it a path names: a value,
     * or an array of them for a list result.
     */
    private static CodeBlock nodeIds(Site row, Leaf leaf, boolean listResult, String outputPackage) {
        var encoder = ClassName.get(outputPackage + ".util", "NodeIdEncoder");
        var node = row.nodeKeys().get(leaf.nodeType());
        var columns = node == null ? null : node.columns();
        if (columns == null || columns.isEmpty()) {
            throw new IllegalStateException("the node type " + leaf.nodeType() + " read by "
                + row.typeName() + "." + row.fieldName() + " states no key column");
        }
        if (leaf.keyPosition() != null) {
            var column = columns.get(leaf.keyPosition());
            return listResult
                ? CodeBlock.of("$T.jsonbArray(written.stream().map(r -> $T.val(r.get(t.$L))).toList())",
                    DSL, DSL, column.javaName())
                : CodeBlock.of("$T.val(written.get(t.$L))", DSL, column.javaName());
        }
        String method = NodeIdHelperNames.encode(leaf.nodeType());
        if (listResult) {
            var args = CodeBlock.join(columns.stream()
                .map(c -> CodeBlock.of("r.get(t.$L)", c.javaName())).toList(), ", ");
            return CodeBlock.of("$T.jsonbArray(written.stream().map(r -> $T.val($T.$L($L))).toList())",
                DSL, DSL, encoder, method, args);
        }
        var args = CodeBlock.join(columns.stream()
            .map(c -> CodeBlock.of("written.get(t.$L)", c.javaName())).toList(), ", ");
        return CodeBlock.of("$T.val($T.$L($L))", DSL, encoder, method, args);
    }
}
