package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.RoutineWriteQuery.Column;
import no.sikt.graphitron.emit.RoutineWriteQuery.ObjectResult;
import no.sikt.graphitron.emit.RoutineWriteQuery.OrderKey;
import no.sikt.graphitron.emit.RoutineWriteQuery.Pair;
import no.sikt.graphitron.emit.RoutineWriteQuery.RecordsResult;
import no.sikt.graphitron.emit.RoutineWriteQuery.Row;
import no.sikt.graphitron.emit.RoutineWriteQuery.Rows;
import no.sikt.graphitron.emit.RoutineWriteQuery.Table;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Emits the body of one {@code @routine}-writing mutation coordinate, from that coordinate's row of
 * {@link RoutineWriteQuery}: {@code public static <V> <body>(DataFetchingEnvironment env, DSLContext dsl)}.
 * The fetcher graphql-java calls is {@link FrameEmitter}'s frame around it, which reaches the
 * connection the store states for the write, runs this body on it and routes what it throws; the
 * body holds the write and nothing of the frame.
 *
 * <p><b>The two-statements rule.</b> The write transaction holds the field's begin message first,
 * where the store states one for it, then the routine call and a projection of the routine's own
 * result columns, and nothing else. Anything past that capture is a
 * post-commit query under the caller's identity, and the two result shapes differ only there: a
 * {@link RecordsResult} hands the captured keys, typed as its anchor's key fields, to its lift,
 * {@link ChildLoadEmitter#reread}, which reads the type the path lands on along the path from the anchor in
 * the order the keys were captured, the routine's delivered order or, for a plural identifying write,
 * the order stated on its result; an {@link ObjectResult} returns the captured keys, typed
 * as the re-read table's key fields, and leaves the re-read to the field under it that takes them.
 * The routine never appears in the follow-up {@code FROM}: re-invoking it would re-execute the write.
 * The write commits as soon as the capture is done ({@link OwnedScope#committedWrite}), before the
 * follow-up reads: an error in the routine rolls the write back, and an error in the follow-up is a
 * read's, which cannot undo the committed write and which no {@code @error} handler claims. The
 * transaction is {@link OwnedTransactionBody}'s, the capture its {@link OwnedTransactionBody.Expression}
 * write, which is how the begin message comes first, as for any other write graphitron owns.
 *
 * <p>The routine's arguments are the store's fills, {@link RoutineArgumentQuery.Argument}, read off
 * the request by {@link RoutineArgumentEmitter}, which a routine read on the query root shares, all
 * ahead of the call and the write's transaction.
 *
 * <p>Generated names (the body, the lift, the transaction provider) are the caller's, minted where
 * every other reference to them is.
 */
public final class RoutineWriteEmitter {

    private RoutineWriteEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName TABLE = ClassName.get("org.jooq", "Table");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    /** The body's own names, which a local named after a parameter must not shadow. */
    private static final Set<String> TAKEN = Set.of("env", "dsl", "source", "keys", "numbered", "tx");

    /**
     * The body and the helpers it calls, each node id's decode, which the caller adds to the class
     * beside the body; and the outbox companions its transaction calls, which the caller adds to the
     * class as companions, declaring {@link OutboxEmitter#JSON_VALUE_HELPER} where
     * {@code readsJsonValue}.
     */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers, List<MethodSpec> companions,
                           boolean readsJsonValue) {
        public Rendered {
            helpers = List.copyOf(helpers);
            companions = List.copyOf(companions);
        }
    }

    /**
     * What the write's transaction is rendered with: what the store states the field writes around
     * its write, the package the transaction provider and the companions' node-id encoder are under,
     * and what the companions take from the generated runtime.
     */
    public record Transaction(OutboxQuery.FieldOutbox outbox, String outputPackage, OutboxEmitter.Runtime runtime) {
        public Transaction {
            java.util.Objects.requireNonNull(outbox, "outbox");
            java.util.Objects.requireNonNull(outputPackage, "outputPackage");
            java.util.Objects.requireNonNull(runtime, "runtime");
        }
    }

    /**
     * Renders the body for {@code row}, answering what the write produces: the lifted rows as a
     * {@code List<Record>}, or the one {@code Record}, for a records result, the captured keys'
     * {@code Result<RecordN>} or {@code RecordN} for an object result, {@code null} where a single
     * capture finds no row. Its return type is the value type the frame declares.
     *
     * @param rows              the rows {@code row} was read with, whose node id decodes its
     *                          arguments' are resolved against
     * @param bodyName          the body's generated name, which the frame calls
     * @param lift              the method {@link ChildLoadEmitter#reread} rendered for a records result's
     *                          lift; read for a records result only
     * @param decode            the generated runtime a node id is decoded through
     * @param transaction       what the write's transaction is rendered with; the store refuses an
     *                          {@code @outbox} on a routine write, so its outbox carries a begin
     *                          message at most
     */
    public static Rendered render(Row row, Rows rows, String bodyName, Optional<CallEmitter.Lift> lift,
            NodeIdDecodeEmitter.Runtime decode, Transaction transaction) {
        if (transaction.outbox().row().isPresent()) {
            throw new IllegalStateException("Graphitron generator bug (routine write): " + row.typeName() + "."
                + row.fieldName() + " has an @outbox row, which the store refuses on a routine write");
        }
        var reads = new ArrayList<CodeBlock>();
        var helpers = new ArrayList<MethodSpec>();
        var call = routineCall(row, rows, decode, reads, helpers);
        var emitted = new ArrayList<OwnedTransactionBody.Emitted>();
        var body = switch (row) {
            case RecordsResult records -> recordsLift(records, bodyName, lift.orElseThrow(
                () -> new IllegalArgumentException("the records result at " + records.typeName() + "."
                    + records.fieldName() + " is rendered with no lift to hand its keys to")),
                call, reads, transaction, emitted);
            case ObjectResult object -> objectResultKeys(object, bodyName, call, reads, transaction, emitted);
        };
        return new Rendered(body, helpers, emitted.stream().flatMap(e -> e.companions().stream()).toList(),
            emitted.stream().anyMatch(OwnedTransactionBody.Emitted::readsJsonValue));
    }

    private static MethodSpec recordsLift(RecordsResult row, String bodyName, CallEmitter.Lift lift,
            CodeBlock call, List<CodeBlock> reads, Transaction transaction,
            List<OwnedTransactionBody.Emitted> emitted) {
        boolean isList = row.listReturn();
        TypeName valueType = isList ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;
        var builder = body(bodyName, valueType);
        var anchorKeyColumns = row.capturedPairs().stream().map(Pair::target).toList();
        TypeName keyRowType = keyRecordType(anchorKeyColumns);

        // The arguments go first, node-id decodes among them, ahead of the routine call and the
        // write's transaction: a malformed id is a client error about an argument, raised before
        // anything is written.
        reads.forEach(builder::addStatement);
        builder.addStatement("$T source = $L", tableClass(row.call().resultTable()), call);
        // Re-typed under the anchor's key fields, which the lift reads each record's key by.
        builder.addCode(captureTransaction(
            isList ? ParameterizedTypeName.get(RESULT, keyRowType) : keyRowType,
            row.capturedPairs().stream().map(Pair::source).toList(),
            keyFields(row.anchor(), anchorKeyColumns), isList, row.statedOrder(), transaction, emitted));
        // The post-commit read: the lift reads the path from the anchor, keyed by the captured
        // values, in the order they were captured.
        return builder.addStatement("return $T.$L(env, dsl, keys)", lift.host(), lift.method()).build();
    }

    private static MethodSpec objectResultKeys(ObjectResult row, String bodyName, CodeBlock call,
            List<CodeBlock> reads, Transaction transaction, List<OwnedTransactionBody.Emitted> emitted) {
        var reRead = row.reRead();
        boolean isList = reRead.listReturn();
        var targetKeyColumns = reRead.capturedPairs().stream().map(Pair::target).toList();
        TypeName keyRowType = keyRecordType(targetKeyColumns);
        TypeName valueType = isList ? ParameterizedTypeName.get(RESULT, keyRowType) : keyRowType;
        var builder = body(bodyName, valueType);

        reads.forEach(builder::addStatement);
        builder.addStatement("$T source = $L", tableClass(row.call().resultTable()), call);

        // Re-typed under the re-read table's key fields, so the re-reading field reads them back by
        // field identity rather than by jOOQ's name-lookup fallback.
        builder.addCode(captureTransaction(valueType,
            reRead.capturedPairs().stream().map(Pair::source).toList(),
            keyFields(reRead.table(), targetKeyColumns), isList, List.of(), transaction, emitted));
        builder.addCode(nullKeysGuard(isList));

        return builder.addStatement("return keys").build();
    }

    /**
     * {@code Routines.<method>(<args>)}, the value overload: a routine write is a mutation root's,
     * so every parameter binds a request value and none a previous node's column. Each argument is
     * read into a local first by {@link RoutineArgumentEmitter}, added to {@code reads}, and a node
     * id's decode helper to {@code helpers}; the call names the locals.
     */
    private static CodeBlock routineCall(Row row, Rows rows, NodeIdDecodeEmitter.Runtime decode,
            List<CodeBlock> reads, List<MethodSpec> helpers) {
        var call = row.call();
        var arguments = RoutineArgumentEmitter.render(row.typeName() + "." + row.fieldName(), call.arguments(),
            TAKEN, argument -> rows.decodeFor(row, argument), decode);
        reads.addAll(arguments.reads());
        helpers.addAll(arguments.helpers());
        return CodeBlock.of("$T.$L($L)", CatalogRefs.className(call.routinesClassName()),
            call.methodName(), CodeBlock.join(arguments.arguments(), ", "));
    }

    /** {@code public static <valueType> <bodyName>(DataFetchingEnvironment env, DSLContext dsl)}. */
    private static MethodSpec.Builder body(String bodyName, TypeName valueType) {
        return MethodSpec.methodBuilder(bodyName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueType)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addException(Exception.class);
    }

    /**
     * {@code <keysType> keys = OwnedConnections.commitWrite(env, <Provider>.inTransaction(dsl, tx -> DSL.using(tx).select(...).from(source)
     * .coerce(...).fetch[One]()));}, the write half both result shapes emit, the keys re-typed under
     * {@code coerceTo}'s fields. The transaction is {@link OwnedTransactionBody#render}'s, the capture
     * its expression, so a begin message the store states for the field opens it; what it renders is
     * added to {@code emitted}.
     *
     * <p>A list's keys are captured in the order the routine returned its rows: the function's table is
     * read {@code WITH ORDINALITY}, the one order a set-returning function defines, and the capture is
     * ordered by it, so the lift and every re-read keyed on the captured list keep that order. A plural
     * identifying write, whose answer owes the order of its input, is captured in the order
     * {@code statedOrder} states on the routine's own result instead, which is the author's statement
     * of the order that keeps the input's; the capture's position is then that order's.
     */
    private static CodeBlock captureTransaction(TypeName keysType, List<Column> capturedColumns,
            CodeBlock coerceTo, boolean isList, List<OrderKey> statedOrder,
            Transaction transaction, List<OwnedTransactionBody.Emitted> emitted) {
        var query = captureQuery(capturedColumns, coerceTo, isList, statedOrder, CodeBlock.of("$T.using(tx)", DSL));
        var rendered = OwnedTransactionBody.render(transaction.outbox(),
            new OwnedTransactionBody.Expression(query.query(),
                OwnedTransactionBody.Written.rows(keysType, isList, List.of())),
            "dsl", transaction.outputPackage(), transaction.runtime());
        emitted.add(rendered);
        return CodeBlock.builder()
            .add(query.prelude())
            .add("$T keys = ", keysType).add(rendered.transaction()).add(";\n")
            .build();
    }

    /**
     * {@code <keysType> keys = <context>.select(...).from(source).coerce(...).fetch[One]()<close>;}: the
     * capture of the routine's result columns {@link #captureTransaction} runs in the write's
     * transaction, and a routine read on the query root returning a payload runs on the read's own
     * connection, {@code context} being where the statement runs and {@code close} what closes it.
     */
    static CodeBlock capture(TypeName keysType, List<Column> capturedColumns,
            CodeBlock coerceTo, boolean isList, List<OrderKey> statedOrder,
            CodeBlock context, String close) {
        var query = captureQuery(capturedColumns, coerceTo, isList, statedOrder, context);
        return CodeBlock.builder()
            .add(query.prelude())
            .add("$T keys = ", keysType).add(query.query()).add("$L;\n", close)
            .build();
    }

    /**
     * The capture's query on {@code context}, {@code <context>.select(...).from(source).coerce(...).fetch[One]()},
     * and the statement that numbers a list's source table ahead of it.
     */
    private record CaptureQuery(CodeBlock prelude, CodeBlock query) {}

    private static CaptureQuery captureQuery(List<Column> capturedColumns, CodeBlock coerceTo, boolean isList,
            List<OrderKey> statedOrder, CodeBlock context) {
        if (isList && !statedOrder.isEmpty()) {
            return new CaptureQuery(CodeBlock.of(""), CodeBlock.builder()
                .add("$L\n", context).indent()
                .add(".select($L)\n", CodeBlock.join(capturedColumns.stream()
                    .map(c -> CodeBlock.of("source.$L", c.javaName())).toList(), ", "))
                .add(".from(source)\n")
                .add(".orderBy($L)\n", CodeBlock.join(statedOrder.stream()
                    .map(k -> CodeBlock.of("source.$L.$L()", k.column().javaName(),
                        k.descending() ? "desc" : "asc"))
                    .toList(), ", "))
                .add(".coerce($L)\n", coerceTo)
                .add(".fetch()").unindent().build());
        }
        var prelude = CodeBlock.builder();
        String from = "source";
        if (isList) {
            // Unaliased: jOOQ aliases the numbered table itself, naming the ordinal column it reads back.
            prelude.addStatement("$T<$T> numbered = source.withOrdinality()", TABLE, RECORD);
            from = "numbered";
        }
        var b = CodeBlock.builder();
        b.add("$L\n", context).indent()
            .add(".select($L)\n", CodeBlock.join(capturedColumns.stream()
                .map(c -> isList
                    ? CodeBlock.of("numbered.field(source.$L)", c.javaName())
                    : CodeBlock.of("source.$L", c.javaName()))
                .toList(), ", "))
            .add(".from($L)\n", from);
        if (isList) {
            b.add(".orderBy(numbered.field($S, $T.class))\n", "ordinal", Long.class);
        }
        b.add(".coerce($L)\n", coerceTo);
        return new CaptureQuery(prelude.build(), b.add(isList ? ".fetch()" : ".fetchOne()").unindent().build());
    }

    /** {@code <Tables>.<TABLE>.<COLUMN>, ...}: {@code table}'s own fields for {@code columns}. */
    static CodeBlock keyFields(Table table, List<Column> columns) {
        return CodeBlock.join(columns.stream()
            .map(c -> CodeBlock.of("$T.$L.$L", CatalogRefs.className(table.constantsClassName()),
                table.javaFieldName(), c.javaName()))
            .toList(), ", ");
    }

    /**
     * The single shape's empty capture: the routine returned no row, so the body answers null. The
     * many shape needs no guard, an empty {@code Result} being a value.
     */
    private static CodeBlock nullKeysGuard(boolean isList) {
        return isList ? CodeBlock.of("") : CodeBlock.of("if (keys == null) return null;\n");
    }

    static ClassName tableClass(Table table) {
        return CatalogRefs.className(table.tableClassName());
    }

    /** {@code Record<n><T1, ...>}: the type of a captured key tuple. */
    static TypeName keyRecordType(List<Column> columns) {
        return ParameterizedTypeName.get(ClassName.get("org.jooq", "Record" + columns.size()),
            columns.stream().map(c -> CatalogRefs.decodeBindingType(c.bindingType()))
                .toArray(TypeName[]::new));
    }
}
