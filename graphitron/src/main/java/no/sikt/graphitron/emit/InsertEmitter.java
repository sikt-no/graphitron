package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.InsertQuery.Answer;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Emits an {@code @mutation(typeName: INSERT)} field from {@link InsertQuery}'s rows.
 *
 * <p>The insert's body, {@code public static <V> <field>Call(DataFetchingEnvironment env, DSLContext dsl)},
 * builds each input object the argument holds into the written table's jOOQ record
 * ({@link BuildEmitter#recordHelper}), the columns the client sent marked changed and the rest left to
 * the table's defaults, then writes them all in one {@code INSERT ... VALUES ... RETURNING} statement,
 * inside the transaction graphitron owns ({@link OwnedTransactionBody}), with the {@code @outbox}
 * companions the store states for the field. The statement's columns are those any record sets; a
 * record that leaves one of them unset writes {@code DEFAULT} there, and where no record sets any column
 * every column is written as {@code DEFAULT}. jOOQ's own multi-record insert pads an unset cell with
 * {@code NULL} ({@code FieldMapsForInsert} fills it with a {@code LazyVal}), so the padding is
 * {@link org.jooq.impl.DSL#defaultValue(org.jooq.DataType)}, which jOOQ renders as the dialect allows.
 * The statement returns the key columns and nothing more, those
 * {@code graphitron_occurrence_producer_write_returning} states for the write: the written table's
 * primary key, and where the field or its payload encodes a node id off the written row, that node's
 * key columns too, each row in the input's order. Every further read of the rows written is a lift by
 * that key. An empty list runs no statement.
 *
 * <pre>{@code
 * public static List<Record> addFilmsCall(DataFetchingEnvironment env, DSLContext dsl) throws Exception {
 *     Object argument = env.getArgument("in");
 *     List<FilmRecord> records = new ArrayList<>();
 *     for (Object in : argument == null ? List.of() : (List<?>) argument) records.add(addFilmsRecord((Map<String, ?>) in));
 *     if (records.isEmpty()) return List.of();
 *     Result<FilmRecord> inserted = OwnedConnections.commitWrite(env, GraphitronTransactionProvider.inTransaction(dsl, tx -> {
 *         List<Field<?>> columns = ...; // the columns any record touched
 *         List<RowN> rows = ...;        // each record's value, or DEFAULT where it left the column unset
 *         return DSL.using(tx).insertInto(Tables.FILM, columns).valuesOfRows(rows).returning(Tables.FILM.FILM_ID).fetch();
 *     }));
 *     List<FilmRecord> rows = inserted;
 *     return addFilmsLift(env, dsl, rows);
 * }
 * }</pre>
 *
 * <p>The write commits as soon as the statement is done ({@link OwnedScope#committedWrite}), its
 * {@code @outbox} messages with it, and every read after it runs in a fresh transaction. What the body
 * hands back is the field's: the rows written, re-read by their keys as the field's type in one
 * statement ({@link ChildLoadEmitter#reread}); their node ids; or, for a payload, the written records themselves, which
 * the payload's fields read as children of them, a data field loaded by their keys
 * ({@link ChildLoadEmitter}) and an id or errors field read off them ({@link HandedChildEmitter}). A row
 * written that a read after the commit does not
 * find, deleted since or hidden by row-level security, is a miss there: null in its place, in the
 * input's order, and the write stands.
 */
public final class InsertEmitter {

    private InsertEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName ROW_N = ClassName.get("org.jooq", "RowN");
    private static final ClassName ARRAYS = ClassName.get("java.util", "Arrays");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName STRING = ClassName.get(String.class);
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    /**
     * What the generated code around the insert supplies, and which types' projections read the
     * session, each taking the statement's connection after its environment.
     */
    public record Runtime(String outputPackage, ClassName selectionOccurrences,
                          Function<String, ClassName> projectionOf, NodeIdDecodeEmitter.Runtime decode,
                          OutboxEmitter.Runtime outbox, java.util.function.Predicate<String> projectsWithSession,
                          RootReadEmitter.Names names) {
        public Runtime {
            Objects.requireNonNull(outputPackage, "outputPackage");
            Objects.requireNonNull(selectionOccurrences, "selectionOccurrences");
            Objects.requireNonNull(projectionOf, "projectionOf");
            Objects.requireNonNull(decode, "decode");
            Objects.requireNonNull(outbox, "outbox");
            Objects.requireNonNull(projectsWithSession, "projectsWithSession");
            Objects.requireNonNull(names, "names");
        }

        /** A runtime where no type's projection reads the session. */
        public Runtime(String outputPackage, ClassName selectionOccurrences,
                       Function<String, ClassName> projectionOf, NodeIdDecodeEmitter.Runtime decode,
                       OutboxEmitter.Runtime outbox, RootReadEmitter.Names names) {
            this(outputPackage, selectionOccurrences, projectionOf, decode, outbox, type -> false, names);
        }
    }

    /**
     * The insert rendered, into the class {@code host}: its body; the methods the body calls, the
     * record build and the lifts; the outbox companions; and whether they read
     * {@link OutboxEmitter#JSON_VALUE_HELPER}.
     */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers, List<MethodSpec> companions,
                           boolean readsJsonValue) {
        public Rendered {
            helpers = List.copyOf(helpers);
            companions = List.copyOf(companions);
        }
    }

    /** The type the body answers for {@code row}. */
    public static TypeName valueType(InsertQuery.Row row) {
        return switch (row.answer()) {
            case Answer.Records records -> records.lift().list() ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;
            case Answer.Ids ids -> ids.list() ? ParameterizedTypeName.get(LIST, STRING) : STRING;
            case Answer.Payload payload -> ParameterizedTypeName.get(RESULT, recordClass(row));
        };
    }

    /**
     * Renders {@code row} into {@code host}, with {@code outbox} what the store states the field writes
     * around its write: its {@code @outbox} row and its begin message, each empty where it has none.
     */
    public static Rendered render(InsertQuery.Row row, ClassName host, OutboxQuery.FieldOutbox outbox,
                                  Runtime runtime) {
        var columns = row.build();
        var helpers = new ArrayList<MethodSpec>();
        String recordHelper = row.name() + "Record";
        helpers.add(BuildEmitter.recordHelper(columns.build(), recordHelper, runtime.decode()));

        var record = recordClass(row);
        var table = CodeBlock.of("$T.$L", CatalogRefs.className(row.table().constantsClassName()),
            row.table().javaFieldName());
        TypeName writtenType = row.argumentList() ? ParameterizedTypeName.get(RESULT, record) : record;
        // The key columns the store states the write returns, and nothing more.
        var returned = CodeBlock.join(row.returning().stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.javaName())).toList(), ", ");
        var write = new OwnedTransactionBody.Statements(into -> {
            // One statement for every record: the columns any record sets, each record's cell the value it
            // set or the column's DEFAULT. jOOQ pads a column a row leaves unset with NULL rather than
            // DEFAULT when rows are added by set(record).newRecord(), so the padding is explicit here.
            var b = CodeBlock.builder()
                .addStatement("$T<$T<?>> columns = new $T<>()", LIST, FIELD, ARRAY_LIST)
                .beginControlFlow("for ($T<?> f : $L.fields())", FIELD, table)
                .addStatement("if (records.stream().anyMatch(r -> r.touched(f))) columns.add(f)")
                .endControlFlow()
                .addStatement("if (columns.isEmpty()) columns.addAll($T.asList($L.fields()))", ARRAYS, table)
                .addStatement("$T<$T> rows = new $T<>()", LIST, ROW_N, ARRAY_LIST)
                .beginControlFlow("for ($T r : records)", record)
                .addStatement("$T<$T<?>> cells = new $T<>()", LIST, FIELD, ARRAY_LIST)
                .addStatement("for ($T<?> f : columns) cells.add(r.touched(f) ? $T.val(r.get(f), f) : $T.defaultValue(f.getDataType()))",
                    FIELD, DSL, DSL)
                .addStatement("rows.add($T.row(cells))", DSL)
                .endControlFlow()
                .addStatement("$T<$T> fetched = $T.using(tx).insertInto($L, columns).valuesOfRows(rows).returning($L).fetch()",
                    RESULT, record, DSL, table, returned);
            if (row.argumentList()) {
                b.addStatement("$T $L = fetched", writtenType, into);
            } else {
                b.addStatement("$T $L = fetched.get(0)", record, into);
            }
            return b.build();
        }, OwnedTransactionBody.Written.rows(writtenType, row.argumentList(),
            row.returning().stream().map(LiftQuery.KeyColumn::javaName).toList()));
        var transaction = OwnedTransactionBody.render(outbox, write, "dsl", runtime.outputPackage(), runtime.outbox());

        var body = MethodSpec.methodBuilder(row.bodyName())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueType(row))
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addException(Exception.class)
            .addStatement("$T argument = env.getArgument($S)", Object.class, row.argumentName());
        // Every input object is built before anything is written: a malformed node id is a client
        // error about the argument, raised before the transaction opens.
        body.addStatement("$T<$T> records = new $T<>()", LIST, record, ARRAY_LIST);
        if (row.argumentList()) {
            body.beginControlFlow("for ($T in : argument == null ? $T.of() : ($T<?>) argument)", Object.class, LIST, LIST);
        } else {
            body.addStatement("if (argument == null) return null")
                .beginControlFlow("for ($T in : $T.of(argument))", Object.class, LIST);
        }
        body.addStatement("@$T($S) $T map = ($T) in", SuppressWarnings.class, "unchecked", ANY_MAP, ANY_MAP)
            .addStatement("records.add($L(map))", recordHelper)
            .endControlFlow();
        if (row.argumentList()) {
            // An empty list writes nothing: no statement runs, and the answer is empty.
            body.beginControlFlow("if (records.isEmpty())")
                .addStatement("return $L", emptyAnswer(row, table))
                .endControlFlow();
        }
        body.addCode(CodeBlock.builder().add("$T inserted = ", writtenType).add(transaction.transaction()).add(";\n")
            .build());
        // The rows written, in the input's order, whether the argument took one input or a list.
        body.addStatement("$T<$T> rows = $L", LIST, record,
            row.argumentList() ? CodeBlock.of("inserted") : CodeBlock.of("$T.of(inserted)", LIST));

        switch (row.answer()) {
            case Answer.Records records -> {
                var lift = records.lift();
                String liftName = row.name() + "Lift";
                if (records.discriminated().isPresent()) {
                    // An interface or union over the written table lifts each row onto the member its
                    // discriminator column names.
                    helpers.add(LiftEmitter.discriminatedLift(lift, records.discriminated().get(), liftName,
                        runtime.projectionOf(), runtime.selectionOccurrences(), runtime.projectsWithSession()));
                    body.addStatement(lift.list() ? "return $L(env, dsl, rows)" : "return $L(env, dsl, rows.get(0))",
                        liftName);
                } else {
                    // The rows written re-read by their keys, one statement for every row. A row written
                    // that the read after the commit does not find, deleted or hidden by row-level
                    // security, answers null in its place, in the input's order.
                    var reread = ChildLoadEmitter.reread(records.load(), runtime.names(), liftName,
                        lift.list() ? ChildLoadEmitter.Handed.LIST : ChildLoadEmitter.Handed.ONE);
                    helpers.add(reread.body());
                    helpers.addAll(reread.helpers());
                    body.addStatement(lift.list() ? "return $L(env, dsl, rows)" : "return $L(env, dsl, rows.get(0))",
                        liftName);
                }
            }
            case Answer.Ids ids -> body.addStatement(ids.list()
                ? CodeBlock.of("return rows.stream().map(r -> $L).toList()", encode(row, ids.node(), "r", runtime))
                : CodeBlock.of("return $L", encode(row, ids.node(), "rows.get(0)", runtime)));
            // The payload holds the records written, which its fields read as children of them.
            case Answer.Payload payload -> body
                .addStatement("$T out = $T.using(dsl.configuration()).newResult($L)", valueType(row), DSL, table)
                .addStatement("out.addAll(rows)")
                .addStatement("return out");
        }
        return new Rendered(body.build(), helpers, transaction.companions(), transaction.readsJsonValue());
    }

    /** What the body answers for an empty list argument, nothing written. */
    private static CodeBlock emptyAnswer(InsertQuery.Row row, CodeBlock table) {
        return switch (row.answer()) {
            case Answer.Payload ignored -> CodeBlock.of("$T.using(dsl.configuration()).newResult($L)", DSL, table);
            default -> CodeBlock.of("$T.of()", LIST);
        };
    }

    private static final TypeName ANY_MAP = ParameterizedTypeName.get(MAP, STRING, WildcardTypeName.subtypeOf(Object.class));

    /** The written table's generated record class. */
    private static ClassName recordClass(InsertQuery.Row row) {
        if (row.table().recordClassName() == null) {
            throw new IllegalStateException("Graphitron generator bug (insert): " + row.coordinate()
                + " writes " + row.table().sqlName() + ", which the catalog gives no record class");
        }
        return CatalogRefs.className(row.table().recordClassName());
    }

    /**
     * {@code NodeIdEncoder.encode<Type>(<r>.get(<key column>), ...)}: the node id of the row {@code r},
     * read off the columns the write returned, which the store states hold the node's key.
     */
    private static CodeBlock encode(InsertQuery.Row row, NodeIdEncoderQuery.Node node, String r, Runtime runtime) {
        var returned = row.returning().stream().map(LiftQuery.KeyColumn::javaName).toList();
        var missing = node.keyColumns().stream().map(c -> c.javaName()).filter(c -> !returned.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (insert): " + row.coordinate()
                + " encodes a " + node.typeName() + " id off the written row, and the store states its RETURNING"
                + " carries no " + missing);
        }
        var tables = CatalogRefs.className(node.tablesClass());
        var values = node.keyColumns().stream()
            .map(c -> CodeBlock.of("$L.get($T.$L.$L)", r, tables, node.tableField(), c.javaName()))
            .toList();
        return CodeBlock.of("$T.$L($L)", runtime.decode().nodeIdEncoder(),
            NodeIdHelperNames.encode(node.typeName()), CodeBlock.join(values, ", "));
    }
}
