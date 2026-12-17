package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.InsertQuery.Answer;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.NodeIdDecodeFailure;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Emits an {@code @mutation(typeName: UPDATE)} field from {@link UpdateQuery}'s rows.
 *
 * <p>The update's body, {@code public static <V> <field>Call(DataFetchingEnvironment env, DSLContext dsl)},
 * builds each input object the argument holds into the written table's jOOQ record
 * ({@link BuildEmitter#updateRecordHelper}): the columns the client sent marked changed, the input
 * fields binding one column checked to agree where {@code graphitron_occurrence_identifying_write_overlap}
 * states the column, and an explicit null for a nullable reference clearing what
 * {@code graphitron_occurrence_identifying_write_null_clear} says it clears. A disagreement, or a list
 * naming one key twice, fails the call before anything is written, a client error carrying its message.
 *
 * <p>Each record's statement matches on the columns the store states land in the {@code WHERE}
 * ({@code graphitron_occurrence_identifying_write_clause}) and writes the columns its record changed
 * among those the store states land in the {@code SET}: never a column it matches on, every column the
 * row's own node id encodes among them. Inside the transaction graphitron owns ({@link OwnedTransactionBody}), with the
 * {@code @outbox} companions the store states for the field, rows that write the same columns are
 * written in one statement:
 *
 * <pre>{@code
 * UPDATE film SET title = v.c1 FROM (VALUES (?, ?), (?, ?)) AS v(c0, c1) WHERE (film.film_id) = (v.c0)
 *   RETURNING film.film_id
 * }</pre>
 *
 * <p>and rows that differ in which columns they write are detected at run time and written one
 * statement per row, in the same transaction. A row that writes no column, an empty patch, issues no
 * update: its key is read back in the same transaction, as the update's {@code RETURNING} would have
 * returned it. Each statement returns the columns {@code graphitron_occurrence_producer_write_returning}
 * states, the key and the matched columns, and nothing more.
 *
 * <p>The rows written are matched back to the inputs by their key, so the answer is in the input's
 * order. A key matching no row reads as {@code graphitron_occurrence_identifying_write} says: a single
 * row answers null; a list into a payload fails the call with a {@code ZeroRowsMatchedException}
 * counting every input that missed, inside the transaction, so nothing is written; a list of the
 * table's type or of ids leaves the inputs that missed out. An empty list runs no statement.
 *
 * <p>The write commits as soon as the statements are done ({@link OwnedScope#committedWrite}), its
 * {@code @outbox} messages with it, and every read after it runs in a fresh transaction. What the body
 * hands back is the field's, as an insert's is ({@link InsertEmitter}): the rows written, lifted by
 * their keys onto the field's type; their node ids; or, for a payload, the written records themselves,
 * which the payload's fields read.
 */
public final class UpdateEmitter {

    private UpdateEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName ROW_N = ClassName.get("org.jooq", "RowN");
    private static final ClassName TABLE_LIKE = ClassName.get("org.jooq", "Table");
    private static final ClassName ARRAYS = ClassName.get("java.util", "Arrays");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName HASH_MAP = ClassName.get("java.util", "HashMap");
    private static final ClassName HASH_SET = ClassName.get("java.util", "HashSet");
    private static final ClassName LINKED_HASH_MAP = ClassName.get("java.util", "LinkedHashMap");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName STRING = ClassName.get(String.class);
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final TypeName ANY_MAP = ParameterizedTypeName.get(MAP, STRING, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName KEY = ParameterizedTypeName.get(LIST, ClassName.get(Object.class));
    private static final TypeName FIELDS = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class)));

    /**
     * What the generated code around the update supplies, and which types' projections read the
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

        /** The exception a list into a payload throws for the inputs whose keys matched no row. */
        ClassName zeroRowsMatched() {
            return ClassName.get(outputPackage + ".schema", "ZeroRowsMatchedException");
        }
    }

    /**
     * The update rendered: its body; the methods the body and the payload's fields call, the record
     * build and the lifts; each payload field's method by the field's name,
     * {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record> written)}; the outbox
     * companions; and whether they read {@link OutboxEmitter#JSON_VALUE_HELPER}.
     */
    public record Rendered(MethodSpec body, List<MethodSpec> helpers, Map<String, MethodSpec> payloadFields,
                           List<MethodSpec> companions, boolean readsJsonValue) {
        public Rendered {
            helpers = List.copyOf(helpers);
            payloadFields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(payloadFields));
            companions = List.copyOf(companions);
        }
    }

    /**
     * The name of the method reading the payload field {@code fieldName} off what {@code row} wrote,
     * {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record> written)}.
     */
    public static String payloadFieldMethod(UpdateQuery.Row row, String fieldName) {
        return row.name() + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
    }

    /** The type the body answers for {@code row}. */
    public static TypeName valueType(UpdateQuery.Row row) {
        return switch (row.answer()) {
            case Answer.Records records -> records.lift().list() ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;
            case Answer.Ids ids -> ids.list() ? ParameterizedTypeName.get(LIST, STRING) : STRING;
            case Answer.Payload payload -> handsOneRecord(row, payload) ? recordClass(row)
                : ParameterizedTypeName.get(RESULT, recordClass(row));
        };
    }

    /**
     * Renders {@code row}, with {@code outbox} what the store states the field writes around its write:
     * its {@code @outbox} row and its begin message, each empty where it has none.
     */
    public static Rendered render(UpdateQuery.Row row, OutboxQuery.FieldOutbox outbox, Runtime runtime) {
        var helpers = new ArrayList<MethodSpec>();
        var payloadFields = new LinkedHashMap<String, MethodSpec>();
        String recordHelper = row.name() + "Record";
        var clears = new LinkedHashMap<List<String>, Map<String, String>>();
        for (var clear : row.clears()) {
            clears.computeIfAbsent(clear.path(), k -> new LinkedHashMap<>()).put(clear.column().javaName(), clear.clears());
        }
        helpers.add(BuildEmitter.updateRecordHelper(row.build().build(), recordHelper, runtime.decode(),
            row.agree().stream().map(LiftQuery.KeyColumn::javaName).collect(java.util.stream.Collectors.toSet()),
            clears));

        var record = recordClass(row);
        var table = CodeBlock.of("$T.$L", CatalogRefs.className(row.table().constantsClassName()),
            row.table().javaFieldName());
        var returningNames = new ArrayList<String>();
        var returningColumns = new ArrayList<LiftQuery.KeyColumn>();
        for (var c : row.returning()) {
            if (!returningNames.contains(c.javaName())) {
                returningNames.add(c.javaName());
                returningColumns.add(c);
            }
        }
        // The key's columns, which the rows written are matched back to the inputs by, are among the
        // columns the store states the RETURNING carries.
        var unreturned = row.key().stream().map(LiftQuery.KeyColumn::javaName)
            .filter(c -> !returningNames.contains(c)).toList();
        if (!unreturned.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (update): " + row.coordinate()
                + " matches its rows back to the inputs by its key, and the store states its RETURNING carries no "
                + unreturned);
        }
        var returned = CodeBlock.join(returningColumns.stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.javaName())).toList(), ", ");
        var match = CodeBlock.join(row.match().stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.javaName())).toList(), ", ");
        var settable = CodeBlock.join(row.set().stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.column().javaName())).toList(), ", ");
        boolean many = row.handsMany();
        TypeName writtenType = many ? ParameterizedTypeName.get(RESULT, record) : record;
        boolean failsCounting = row.onMiss() == UpdateQuery.OnMiss.FAIL_COUNTING_MISSES;
        String cellsName = row.name() + "Cells";

        var write = new OwnedTransactionBody.Statements(into -> {
            var b = CodeBlock.builder()
                .addStatement("$T<?>[] match = { $L }", FIELD, match)
                .addStatement("$T<?>[] settable = { $L }", FIELD, settable)
                // Each record writes the columns it changed among those the update may write: never a
                // column the WHERE reads, nor one no input sets.
                .addStatement("$T<$T> shapes = new $T<>()", LIST, FIELDS, ARRAY_LIST)
                .beginControlFlow("for ($T r : records)", record)
                .addStatement("$T shape = new $T<>()", FIELDS, ARRAY_LIST)
                .addStatement("for ($T<?> f : settable) if (r.touched(f)) shape.add(f)", FIELD)
                .addStatement("shapes.add(shape)")
                .endControlFlow()
                .addStatement("boolean uniform = shapes.stream().distinct().count() == 1")
                .addStatement("$T<$T> fetched = $T.using(tx).newResult($L)", RESULT, record, DSL, table)
                .beginControlFlow("if (uniform && shapes.get(0).isEmpty())")
                // Every record an empty patch: nothing is written, and the keys are read back as the
                // update's RETURNING would have returned them.
                .addStatement("$T<$T> rows = new $T<>()", LIST, ROW_N, ARRAY_LIST)
                .addStatement("for ($T r : records) rows.add($T.row($L(r, match)))", record, DSL, cellsName)
                .addStatement("fetched.addAll($T.using(tx).select($L).from($L).where($T.row(match).in(rows)).fetchInto($L))",
                    DSL, returned, table, DSL, table)
                .nextControlFlow("else if (uniform && records.size() > 1)")
                // Every record writes the same columns: one statement, the records a derived table the
                // written table is joined to on the matched columns.
                .addStatement("$T columns = new $T<>($T.asList(match))", FIELDS, ARRAY_LIST, ARRAYS)
                .addStatement("columns.addAll(shapes.get(0))")
                .addStatement("$T[] names = new $T[columns.size()]", STRING, STRING)
                .addStatement("for (int i = 0; i < names.length; i++) names[i] = \"c\" + i")
                .addStatement("$T<$T> rows = new $T<>()", LIST, ROW_N, ARRAY_LIST)
                .addStatement("for ($T r : records) rows.add($T.row($L(r, columns.toArray(new $T<?>[0]))))",
                    record, DSL, cellsName, FIELD)
                .addStatement("$T<?> v = $T.values(rows.toArray(new $T[0])).as($S, names)", TABLE_LIKE, DSL, ROW_N, "v")
                .addStatement("$T<$T<?>, $T> sets = new $T<>()", MAP, FIELD, Object.class, LINKED_HASH_MAP)
                .addStatement("for (int i = match.length; i < names.length; i++) sets.put(columns.get(i), v.field(names[i]))")
                .addStatement("$T<?>[] joined = new $T<?>[match.length]", FIELD, FIELD)
                .addStatement("for (int i = 0; i < match.length; i++) joined[i] = v.field(names[i])")
                .addStatement("fetched.addAll($T.using(tx).update($L).set(sets).from(v).where($T.row(match).eq($T.row(joined))).returning($L).fetch())",
                    DSL, table, DSL, DSL, returned)
                .nextControlFlow("else")
                // The records differ in which columns they write, or there is one: a statement each.
                .beginControlFlow("for (int i = 0; i < records.size(); i++)")
                .addStatement("$T r = records.get(i)", record)
                .addStatement("$T shape = shapes.get(i)", FIELDS)
                .beginControlFlow("if (shape.isEmpty())")
                .addStatement("fetched.addAll($T.using(tx).select($L).from($L).where($T.row(match).eq($T.row($L(r, match)))).fetchInto($L))",
                    DSL, returned, table, DSL, DSL, cellsName, table)
                .nextControlFlow("else")
                .addStatement("$T<$T<?>, $T> sets = new $T<>()", MAP, FIELD, Object.class, LINKED_HASH_MAP)
                .addStatement("for ($T<?> f : shape) sets.put(f, $T.val(r.get(f), f))", FIELD, DSL)
                .addStatement("fetched.addAll($T.using(tx).update($L).set(sets).where($T.row(match).eq($T.row($L(r, match)))).returning($L).fetch())",
                    DSL, table, DSL, DSL, cellsName, returned)
                .endControlFlow()
                .endControlFlow()
                .endControlFlow();
            if (failsCounting) {
                // A key matching no row fails the call here, inside the transaction, so every row the
                // statements wrote is rolled back with it.
                b.addStatement("$T<$T> writtenKeys = new $T<>()", SET, KEY, HASH_SET)
                    .addStatement("for ($T r : fetched) writtenKeys.add($L)", record, keyOf(row, "r", table))
                    .addStatement("$T<$T> missed = new $T<>()", LIST, Integer.class, ARRAY_LIST)
                    .addStatement("for (int i = 0; i < records.size(); i++) if (!writtenKeys.contains($L)) missed.add(i)",
                        keyOf(row, "records.get(i)", table))
                    .beginControlFlow("if (!missed.isEmpty())")
                    .addStatement("throw new $T($S, $S, missed, records.size())", runtime.zeroRowsMatched(), "UPDATE",
                        row.typeName() + "." + row.fieldName())
                    .endControlFlow();
            }
            if (many) {
                b.addStatement("$T $L = fetched", writtenType, into);
            } else {
                b.addStatement("$T $L = fetched.isEmpty() ? null : fetched.get(0)", record, into);
            }
            return b.build();
        }, OwnedTransactionBody.Written.rows(writtenType, many, returningNames));
        var transaction = OwnedTransactionBody.render(outbox, write, "dsl", runtime.outputPackage(), runtime.outbox());

        var body = MethodSpec.methodBuilder(row.bodyName())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(valueType(row))
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addException(Exception.class)
            .addStatement("$T argument = env.getArgument($S)", Object.class, row.argumentName());
        // Every input object is built before anything is written: a malformed node id or a disagreement
        // is a client error about the argument, raised before the transaction opens.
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
            // A key named twice would have its row written twice, the second write's columns racing
            // the first's: refused before anything is written.
            body.addStatement("$T<$T> named = new $T<>()", SET, KEY, HASH_SET)
                .beginControlFlow("for ($T r : records)", record)
                .beginControlFlow("if (!named.add($L))", keyOf(row, "r", table))
                .addStatement("throw new $T($S + $L + $S)", NodeIdDecodeFailure.clientException(runtime.outputPackage()),
                    "The input to " + row.typeName() + "." + row.fieldName() + " names the key "
                        + row.key().stream().map(LiftQuery.KeyColumn::sqlName).toList() + " = ",
                    keyOf(row, "r", table), " more than once; each row is updated once per call")
                .endControlFlow()
                .endControlFlow();
        }
        body.addCode(CodeBlock.builder().add("$T updated = ", writtenType).add(transaction.transaction()).add(";\n")
            .build());
        // Each input answered in its own place by the row its key wrote; an input whose key matched no
        // row is left out, which a single update answers as null.
        body.addStatement("$T<$T, $T> byKey = new $T<>()", MAP, KEY, record, HASH_MAP);
        if (many) {
            body.addStatement("for ($T r : updated) byKey.put($L, r)", record, keyOf(row, "r", table));
        } else {
            body.addStatement("if (updated != null) byKey.put($L, updated)", keyOf(row, "updated", table));
        }
        body.addStatement("$T<$T> rows = new $T<>()", LIST, record, ARRAY_LIST)
            .beginControlFlow("for ($T r : records)", record)
            .addStatement("$T found = byKey.get($L)", record, keyOf(row, "r", table))
            .addStatement("if (found != null) rows.add(found)")
            .endControlFlow();
        if (!row.argumentList()) {
            body.addStatement("if (rows.isEmpty()) return null");
        }

        helpers.add(cellsHelper(cellsName, record));

        switch (row.answer()) {
            case Answer.Records records -> {
                var lift = records.lift();
                String liftName = row.name() + "Lift";
                helpers.add(records.discriminated().isPresent()
                    ? LiftEmitter.discriminatedLift(lift, records.discriminated().get(), liftName,
                        runtime.projectionOf(), runtime.selectionOccurrences(), runtime.projectsWithSession())
                    : LiftEmitter.lift(lift, liftName, runtime.projectionOf().apply(lift.targetType()),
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
                    body.addStatement("return rows.get(0)");
                } else {
                    body.addStatement("$T out = $T.using(dsl.configuration()).newResult($L)", valueType(row), DSL, table)
                        .addStatement("out.addAll(rows)")
                        .addStatement("return out");
                }
                for (var data : payload.keysOnly() ? List.<InsertQuery.DataField>of() : payload.data()) {
                    var lift = data.lift();
                    String name = payloadFieldMethod(row, data.fieldName());
                    var projection = runtime.projectionOf().apply(lift.targetType());
                    boolean session = runtime.projectsWithSession().test(lift.targetType());
                    helpers.add(LiftEmitter.lift(lift, name + "Lift", projection, runtime.selectionOccurrences(),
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
        return new Rendered(body.build(), helpers, payloadFields, transaction.companions(), transaction.readsJsonValue());
    }

    /** {@code Field<?>[]}. */
    private static TypeName fieldArray() {
        return com.palantir.javapoet.ArrayTypeName.of(ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class)));
    }

    /**
     * {@code <name>(R r, Field<?>[] columns)}: the record's value in each of {@code columns}, each
     * bound as its column's type, a row of the statement's values.
     */
    private static MethodSpec cellsHelper(String name, ClassName record) {
        var fields = fieldArray();
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(fields)
            .addParameter(record, "r")
            .addParameter(fields, "columns")
            .addStatement("$T<?>[] cells = new $T<?>[columns.length]", FIELD, FIELD)
            .addStatement("for (int i = 0; i < columns.length; i++) cells[i] = $T.val(r.get(columns[i]), columns[i])", DSL)
            .addStatement("return cells")
            .build();
    }

    /**
     * Whether the body hands {@code payload} the one record it wrote rather than a result of them: a
     * payload whose fields the classified model's fetchers read ({@link Answer.Payload#keysOnly()}),
     * holding no list, reads its parent as one record.
     */
    private static boolean handsOneRecord(UpdateQuery.Row row, Answer.Payload payload) {
        return payload.keysOnly() && !row.argumentList() && payload.data().stream().noneMatch(d -> d.lift().list())
            && payload.ids().stream().noneMatch(InsertQuery.IdField::list);
    }

    /**
     * The throw of a read after the write committed that finds a row written gone, as row-level security
     * can hide it: the field errors and the write stands. {@code missing} is the condition naming it.
     */
    private static CodeBlock missingRows(UpdateQuery.Row row, String missing) {
        return CodeBlock.builder()
            .beginControlFlow("if ($L)", missing)
            .addStatement("throw new $T($S)", IllegalStateException.class, "A row " + row.coordinate()
                + " updated could not be read back after its write committed; the write stands")
            .endControlFlow()
            .build();
    }

    /** {@code Arrays.asList(<r>.get(<key column>), ...)}: the key of the record {@code r}. */
    private static CodeBlock keyOf(UpdateQuery.Row row, String r, CodeBlock table) {
        return CodeBlock.of("$T.<$T>asList($L)", ARRAYS, Object.class, CodeBlock.join(row.key().stream()
            .map(c -> CodeBlock.of("$L.get($L.$L)", r, table, c.javaName())).toList(), ", "));
    }

    /** What the body answers for an empty list argument, nothing written. */
    private static CodeBlock emptyAnswer(UpdateQuery.Row row, CodeBlock table) {
        return switch (row.answer()) {
            case Answer.Payload ignored -> CodeBlock.of("$T.using(dsl.configuration()).newResult($L)", DSL, table);
            default -> CodeBlock.of("$T.of()", LIST);
        };
    }

    /** The written table's generated record class. */
    private static ClassName recordClass(UpdateQuery.Row row) {
        if (row.table().recordClassName() == null) {
            throw new IllegalStateException("Graphitron generator bug (update): " + row.coordinate()
                + " writes " + row.table().sqlName() + ", which the catalog gives no record class");
        }
        return CatalogRefs.className(row.table().recordClassName());
    }

    /**
     * {@code NodeIdEncoder.encode<Type>(<r>.get(<key column>), ...)}: the node id of the row {@code r},
     * read off the columns the update returned, which the store states hold the node's key.
     */
    private static CodeBlock encode(UpdateQuery.Row row, NodeIdEncoderQuery.Node node, String r, Runtime runtime) {
        var returned = row.returning().stream().map(LiftQuery.KeyColumn::javaName).toList();
        var missing = node.keyColumns().stream().map(c -> c.javaName()).filter(c -> !returned.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (update): " + row.coordinate()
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
