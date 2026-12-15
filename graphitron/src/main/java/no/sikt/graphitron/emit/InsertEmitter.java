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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 *     List<Record> lifted = addFilmsLift(env, dsl, inserted);
 *     if (lifted.stream().anyMatch(Objects::isNull)) throw new IllegalStateException(...);
 *     return lifted;
 * }
 * }</pre>
 *
 * <p>The write commits as soon as the statement is done ({@link OwnedScope#committedWrite}), its
 * {@code @outbox} messages with it, and every read after it runs in a fresh transaction. What the body
 * hands back is the field's: the rows written, lifted by their keys onto the field's type
 * ({@link LiftEmitter#lift}); their node ids; or, for a payload, the written records themselves, which
 * the payload's fields read: a field reading the rows by their keys is the lift of them all, and a
 * field encoding their node ids encodes each. A lift that finds a written row gone, as row-level
 * security can hide one, fails the field reading it, and the write stands.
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
                          OutboxEmitter.Runtime outbox, java.util.function.Predicate<String> projectsWithSession) {
        public Runtime {
            Objects.requireNonNull(outputPackage, "outputPackage");
            Objects.requireNonNull(selectionOccurrences, "selectionOccurrences");
            Objects.requireNonNull(projectionOf, "projectionOf");
            Objects.requireNonNull(decode, "decode");
            Objects.requireNonNull(outbox, "outbox");
            Objects.requireNonNull(projectsWithSession, "projectsWithSession");
        }

        /** A runtime where no type's projection reads the session. */
        public Runtime(String outputPackage, ClassName selectionOccurrences,
                       Function<String, ClassName> projectionOf, NodeIdDecodeEmitter.Runtime decode,
                       OutboxEmitter.Runtime outbox) {
            this(outputPackage, selectionOccurrences, projectionOf, decode, outbox, type -> false);
        }
    }

    /**
     * The insert rendered, into the class {@code host}: its body; the methods the body and the payload's
     * fields call, the record build and the lifts; each payload field's method by the field's name,
     * {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record> written)}; the derived
     * source tables the lifts select off, as nested classes of {@code host}; the outbox companions; and
     * whether they read {@link OutboxEmitter#JSON_VALUE_HELPER}.
     */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers, Map<String, MethodSpec> payloadFields,
                           List<TypeSpec> sourceTables, List<MethodSpec> companions, boolean readsJsonValue) {
        public Rendered {
            helpers = List.copyOf(helpers);
            payloadFields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(payloadFields));
            sourceTables = List.copyOf(sourceTables);
            companions = List.copyOf(companions);
        }
    }

    /**
     * The name of the method reading the payload field {@code fieldName} off what {@code row} wrote,
     * {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record> written)}.
     */
    public static String payloadFieldMethod(InsertQuery.Row row, String fieldName) {
        return row.name() + capitalized(fieldName);
    }

    /** The type the body answers for {@code row}. */
    public static TypeName valueType(InsertQuery.Row row) {
        return switch (row.answer()) {
            case Answer.Records records -> records.lift().list() ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;
            case Answer.Ids ids -> ids.list() ? ParameterizedTypeName.get(LIST, STRING) : STRING;
            case Answer.Payload payload -> handsOneRecord(row, payload) ? recordClass(row)
                : ParameterizedTypeName.get(RESULT, recordClass(row));
        };
    }

    /**
     * Renders {@code row} into {@code host}, with {@code outbox} the store's {@code @outbox} row for the
     * field, empty where it has none.
     */
    public static Rendered render(InsertQuery.Row row, ClassName host, Optional<OutboxQuery.Row> outbox,
                                  Runtime runtime) {
        var columns = row.build();
        var helpers = new ArrayList<MethodSpec>();
        var sourceTables = new LinkedHashMap<String, TypeSpec>();
        var payloadFields = new LinkedHashMap<String, MethodSpec>();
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
                var source = sourceTable(host, lift, sourceTables);
                String liftName = row.name() + "Lift";
                // An interface or union over the written table lifts each row onto the member its
                // discriminator column names.
                helpers.add(records.discriminated().isPresent()
                    ? LiftEmitter.discriminatedLift(lift, records.discriminated().get(), liftName, source,
                        runtime.projectionOf(), runtime.selectionOccurrences(), runtime.projectsWithSession())
                    : LiftEmitter.lift(lift, liftName, source, runtime.projectionOf().apply(lift.targetType()),
                        runtime.selectionOccurrences(), Optional.empty(),
                        runtime.projectsWithSession().test(lift.targetType())));
                if (lift.list()) {
                    body.addStatement("$T<$T> lifted = $L(env, dsl, rows)", LIST, RECORD, liftName)
                        .addCode(missingRows(row, "lifted.stream().anyMatch(java.util.Objects::isNull)"))
                        .addStatement("return lifted");
                } else {
                    body.addStatement("$T lifted = $L(env, dsl, rows.get(0))", RECORD, liftName)
                        .addCode(missingRows(row, "lifted == null"))
                        .addStatement("return lifted");
                }
            }
            case Answer.Ids ids -> body.addStatement(ids.list()
                ? CodeBlock.of("return rows.stream().map(r -> $L).toList()", encode(row, ids.node(), "r", runtime))
                : CodeBlock.of("return $L", encode(row, ids.node(), "rows.get(0)", runtime)));
            case Answer.Payload payload -> {
                if (handsOneRecord(row, payload)) {
                    // A payload the classified model's fetchers also read, as the one record of a single write.
                    body.addStatement("return rows.isEmpty() ? null : rows.get(0)");
                } else {
                    body.addStatement("$T out = $T.using(dsl.configuration()).newResult($L)", valueType(row), DSL, table)
                        .addStatement("out.addAll(rows)")
                        .addStatement("return out");
                }
                // A payload the classified model's fetchers read renders no field of its own here.
                for (var data : payload.keysOnly() ? List.<InsertQuery.DataField>of() : payload.data()) {
                    var lift = data.lift();
                    var source = sourceTable(host, lift, sourceTables);
                    String name = payloadFieldMethod(row, data.fieldName());
                    var projection = runtime.projectionOf().apply(lift.targetType());
                    boolean session = runtime.projectsWithSession().test(lift.targetType());
                    helpers.add(LiftEmitter.lift(lift, name + "Lift", source, projection, runtime.selectionOccurrences(),
                        Optional.empty(), session));
                    var field = MethodSpec.methodBuilder(name)
                        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                        .addParameter(ENV, "env")
                        .addParameter(DSL_CONTEXT, "dsl")
                        .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD)), "written");
                    if (lift.list()) {
                        field.returns(ParameterizedTypeName.get(LIST, RECORD))
                            .addStatement("$T<$T> lifted = $L(env, dsl, written)", LIST, RECORD, name + "Lift")
                            .addCode(missingRows(row, "lifted.stream().anyMatch(java.util.Objects::isNull)"));
                    } else {
                        // A field of one row reads the first the insert handed down.
                        field.returns(RECORD)
                            .addStatement("if (written.isEmpty()) return null")
                            .addStatement("$T lifted = $L(env, dsl, written.get(0))", RECORD, name + "Lift")
                            .addCode(missingRows(row, "lifted == null"));
                    }
                    payloadFields.put(data.fieldName(), field.addStatement("return lifted").build());
                }
                for (var id : payload.keysOnly() ? List.<InsertQuery.IdField>of() : payload.ids()) {
                    String name = payloadFieldMethod(row, id.fieldName());
                    var method = MethodSpec.methodBuilder(name)
                        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                        .addParameter(ENV, "env")
                        .addParameter(DSL_CONTEXT, "dsl")
                        .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD)), "written");
                    if (id.list()) {
                        method.returns(ParameterizedTypeName.get(LIST, STRING))
                            .addStatement("return written.stream().map(r -> $L).toList()", encode(row, id.node(), "r", runtime));
                    } else {
                        method.returns(STRING)
                            .addStatement("return written.isEmpty() ? null : $L", encode(row, id.node(), "written.get(0)", runtime));
                    }
                    payloadFields.put(id.fieldName(), method.build());
                }
            }
        }
        return new Rendered(body.build(), helpers, payloadFields, List.copyOf(sourceTables.values()),
            transaction.companions(), transaction.readsJsonValue());
    }

    /**
     * Whether the body hands {@code payload} the one record it wrote rather than a result of them: a
     * payload whose fields the classified model's fetchers read ({@link Answer.Payload#keysOnly()}),
     * holding no list, reads its parent as one record.
     */
    private static boolean handsOneRecord(InsertQuery.Row row, Answer.Payload payload) {
        return payload.keysOnly() && !row.argumentList() && payload.data().stream().noneMatch(d -> d.lift().list())
            && payload.ids().stream().noneMatch(InsertQuery.IdField::list);
    }

    /**
     * The throw of a read after the write committed that finds a row written gone, as row-level security
     * can hide it: the field errors and the write stands. {@code missing} is the condition naming it.
     */
    private static CodeBlock missingRows(InsertQuery.Row row, String missing) {
        return CodeBlock.builder()
            .beginControlFlow("if ($L)", missing)
            .addStatement("throw new $T($S)", IllegalStateException.class, "A row " + row.coordinate()
                + " inserted could not be read back after its write committed; the write stands")
            .endControlFlow()
            .build();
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

    /** The derived source table a lift selects off, one per lifted table in {@code host}. */
    private static ClassName sourceTable(ClassName host, LiftQuery.Row lift, Map<String, TypeSpec> tables) {
        var name = LiftEmitter.sourceTableName(lift.table());
        var source = host.nestedClass(name);
        tables.computeIfAbsent(name, k -> LiftEmitter.sourceTable(source, lift.table(), lift.key()).toBuilder()
            .addModifiers(Modifier.STATIC).build());
        return source;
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

    private static String capitalized(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
