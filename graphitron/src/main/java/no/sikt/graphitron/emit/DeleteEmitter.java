package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.DeleteQuery.Answer;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Emits an {@code @mutation(typeName: DELETE)} field from {@link DeleteQuery}'s rows.
 *
 * <p>The delete's body, {@code public static <field>Call(DataFetchingEnvironment env, DSLContext dsl)},
 * builds each input object the argument holds into the written table's jOOQ record
 * ({@link BuildEmitter#identifyingRecordHelper}), checking that the input fields binding one column
 * agree on it where {@code graphitron_occurrence_identifying_write_overlap} states the column, a
 * disagreement failing the call before anything is deleted; then deletes the rows they name in one
 * statement, inside the transaction graphitron owns ({@link OwnedTransactionBody}), with the {@code @outbox} companions the
 * store states for the field:
 *
 * <pre>{@code
 * DELETE FROM film WHERE (film_id) IN ((?), (?), ...) RETURNING film_id
 * }</pre>
 *
 * <p>The {@code WHERE} compares the columns the store states the delete matches on, each once
 * ({@code graphitron_occurrence_identifying_write_clause}), each input object a row of values; a field
 * the client left out reads as {@code NULL} and matches no row. The statement returns the columns
 * {@code graphitron_occurrence_producer_write_returning} states, the key and the matched columns among
 * them. Where the input covers a key, the rows deleted are matched back to the inputs by it, so the answer is in
 * the input's order and a key named twice is answered in each place. A key matching no row reads as
 * {@code graphitron_occurrence_identifying_write} says: answered with the input that named it, whose
 * record holds the key and the node key columns its id decoded; or, with
 * {@code @mutation(failOnMissing: true)}, a {@code ZeroRowsMatchedException} thrown inside the
 * transaction, which rolls back every row the statement deleted. Where the input covers no key, the
 * answer is every row deleted, in the order the statement returned them. An empty list runs no
 * statement.
 *
 * <p>The write commits as soon as the statement is done ({@link OwnedScope#committedWrite}), its
 * {@code @outbox} messages with it, which read the rows deleted. What the body hands back is the
 * field's: the node ids of the rows answered, or, for a payload, the answered records themselves, which
 * the payload's id fields encode.
 */
public final class DeleteEmitter {

    private DeleteEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName ROW_N = ClassName.get("org.jooq", "RowN");
    private static final ClassName ARRAYS = ClassName.get("java.util", "Arrays");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName HASH_MAP = ClassName.get("java.util", "HashMap");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName STRING = ClassName.get(String.class);
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final TypeName ANY_MAP = ParameterizedTypeName.get(MAP, STRING, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName KEY = ParameterizedTypeName.get(LIST, ClassName.get(Object.class));

    /** What the generated code around the delete supplies. */
    public record Runtime(String outputPackage, NodeIdDecodeEmitter.Runtime decode, OutboxEmitter.Runtime outbox) {
        public Runtime {
            Objects.requireNonNull(outputPackage, "outputPackage");
            Objects.requireNonNull(decode, "decode");
            Objects.requireNonNull(outbox, "outbox");
        }

        /** The exception a key matching no row throws under {@code failOnMissing}. */
        ClassName zeroRowsMatched() {
            return ClassName.get(outputPackage + ".schema", "ZeroRowsMatchedException");
        }
    }

    /**
     * The delete rendered: its body; the methods the body calls, the record build; each payload field's
     * method by the field's name, {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record>
     * written)}; the outbox companions; and whether they read {@link OutboxEmitter#JSON_VALUE_HELPER}.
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
     * The name of the method reading the payload field {@code fieldName} off what {@code row} deleted,
     * {@code (DataFetchingEnvironment env, DSLContext dsl, List<? extends Record> written)}.
     */
    public static String payloadFieldMethod(DeleteQuery.Row row, String fieldName) {
        return row.name() + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
    }

    /** The type the body answers for {@code row}. */
    public static TypeName valueType(DeleteQuery.Row row) {
        return switch (row.answer()) {
            case Answer.Ids ids -> ids.list() ? ParameterizedTypeName.get(LIST, STRING) : STRING;
            case Answer.Payload ignored -> ParameterizedTypeName.get(RESULT, recordClass(row));
        };
    }

    /**
     * Renders {@code row}, with {@code outbox} what the store states the field writes around its write:
     * its {@code @outbox} row and its begin message, each empty where it has none.
     */
    public static Rendered render(DeleteQuery.Row row, OutboxQuery.FieldOutbox outbox, Runtime runtime) {
        var helpers = new ArrayList<MethodSpec>();
        var payloadFields = new LinkedHashMap<String, MethodSpec>();
        String recordHelper = row.name() + "Record";
        helpers.add(BuildEmitter.identifyingRecordHelper(row.build().build(), recordHelper, runtime.decode(),
            row.agree().stream().map(LiftQuery.KeyColumn::javaName).collect(java.util.stream.Collectors.toSet())));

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
        // The key's columns, which the rows deleted are matched back to the inputs by, are among the
        // columns the store states the RETURNING carries.
        var unreturned = row.key().stream().map(LiftQuery.KeyColumn::javaName)
            .filter(c -> !returningNames.contains(c)).toList();
        if (!unreturned.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (delete): " + row.coordinate()
                + " matches its rows back to the inputs by its key, and the store states its RETURNING carries no "
                + unreturned);
        }
        var returned = CodeBlock.join(returningColumns.stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.javaName())).toList(), ", ");
        var match = CodeBlock.join(row.match().stream()
            .map(c -> CodeBlock.of("$L.$L", table, c.javaName())).toList(), ", ");
        boolean many = row.handsMany();
        TypeName writtenType = many ? ParameterizedTypeName.get(RESULT, record) : record;
        boolean fails = row.onMiss().filter(m -> m == DeleteQuery.OnMiss.FAIL).isPresent();

        var write = new OwnedTransactionBody.Statements(into -> {
            var b = CodeBlock.builder()
                .addStatement("$T<?>[] match = { $L }", FIELD, match)
                .addStatement("$T<$T> rows = new $T<>()", LIST, ROW_N, ARRAY_LIST)
                .beginControlFlow("for ($T r : records)", record)
                .addStatement("$T<?>[] cells = new $T<?>[match.length]", FIELD, FIELD)
                .addStatement("for (int i = 0; i < match.length; i++) cells[i] = $T.val(r.get(match[i]), match[i])", DSL)
                .addStatement("rows.add($T.row(cells))", DSL)
                .endControlFlow()
                .addStatement("$T<$T> fetched = $T.using(tx).deleteFrom($L).where($T.row(match).in(rows)).returning($L).fetch()",
                    RESULT, record, DSL, table, DSL, returned);
            if (fails) {
                // A key matching no row fails the call here, inside the transaction, so every row the
                // statement deleted is rolled back with it.
                b.addStatement("$T<$T> deletedKeys = new $T<>()", ClassName.get("java.util", "Set"), KEY,
                        ClassName.get("java.util", "HashSet"))
                    .addStatement("for ($T r : fetched) deletedKeys.add($L)", record, keyOf(row, "r", table))
                    .addStatement("$T<$T> missed = new $T<>()", LIST, Integer.class, ARRAY_LIST)
                    .addStatement("for (int i = 0; i < records.size(); i++) if (!deletedKeys.contains($L)) missed.add(i)",
                        keyOf(row, "records.get(i)", table))
                    .beginControlFlow("if (!missed.isEmpty())")
                    .addStatement("throw new $T($S, $S, missed, records.size())", runtime.zeroRowsMatched(), "DELETE",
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
        // Every input object is built before anything is deleted: a malformed node id is a client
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
            // An empty list deletes nothing: no statement runs, and the answer is empty.
            body.beginControlFlow("if (records.isEmpty())")
                .addStatement("return $L", emptyAnswer(row, table))
                .endControlFlow();
        }
        body.addCode(CodeBlock.builder().add("$T deleted = ", writtenType).add(transaction.transaction()).add(";\n")
            .build());
        if (row.broadcast()) {
            // Every row the filter matched, in the order the statement returned them.
            body.addStatement("$T<$T> rows = deleted", LIST, record);
        } else {
            // Each input answered in its own place: by the row its key deleted, or, where the key matched
            // no row, by the input itself, which holds the key and the node key its id decoded.
            body.addStatement("$T<$T, $T> byKey = new $T<>()", MAP, KEY, record, HASH_MAP);
            if (many) {
                body.addStatement("for ($T r : deleted) byKey.put($L, r)", record, keyOf(row, "r", table));
            } else {
                body.addStatement("if (deleted != null) byKey.put($L, deleted)", keyOf(row, "deleted", table));
            }
            body.addStatement("$T<$T> rows = new $T<>()", LIST, record, ARRAY_LIST)
                .addStatement("for ($T r : records) rows.add(byKey.getOrDefault($L, r))", record, keyOf(row, "r", table));
        }

        switch (row.answer()) {
            case Answer.Ids ids -> body.addStatement(ids.list()
                ? CodeBlock.of("return rows.stream().map(r -> $L).toList()", encode(row, ids.node(), "r", runtime))
                : CodeBlock.of("return rows.isEmpty() ? null : $L", encode(row, ids.node(), "rows.get(0)", runtime)));
            case Answer.Payload payload -> {
                body.addStatement("$T out = $T.using(dsl.configuration()).newResult($L)", valueType(row), DSL, table)
                    .addStatement("out.addAll(rows)")
                    .addStatement("return out");
                for (var id : payload.ids()) {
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

    /** {@code Arrays.asList(<r>.get(<key column>), ...)}: the key of the record {@code r}. */
    private static CodeBlock keyOf(DeleteQuery.Row row, String r, CodeBlock table) {
        return CodeBlock.of("$T.<$T>asList($L)", ARRAYS, Object.class, CodeBlock.join(row.key().stream()
            .map(c -> CodeBlock.of("$L.get($L.$L)", r, table, c.javaName())).toList(), ", "));
    }

    /** What the body answers for an empty list argument, nothing deleted. */
    private static CodeBlock emptyAnswer(DeleteQuery.Row row, CodeBlock table) {
        return switch (row.answer()) {
            case Answer.Payload ignored -> CodeBlock.of("$T.using(dsl.configuration()).newResult($L)", DSL, table);
            case Answer.Ids ignored -> CodeBlock.of("$T.of()", LIST);
        };
    }

    /** The written table's generated record class. */
    private static ClassName recordClass(DeleteQuery.Row row) {
        if (row.table().recordClassName() == null) {
            throw new IllegalStateException("Graphitron generator bug (delete): " + row.coordinate()
                + " deletes from " + row.table().sqlName() + ", which the catalog gives no record class");
        }
        return CatalogRefs.className(row.table().recordClassName());
    }

    /**
     * {@code NodeIdEncoder.encode<Type>(<r>.get(<key column>), ...)}: the node id of the row {@code r},
     * read off the columns the delete returned, which the store states hold the node's key.
     */
    private static CodeBlock encode(DeleteQuery.Row row, NodeIdEncoderQuery.Node node, String r, Runtime runtime) {
        var returned = row.returning().stream().map(LiftQuery.KeyColumn::javaName).toList();
        var missing = node.keyColumns().stream().map(c -> c.javaName()).filter(c -> !returned.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (delete): " + row.coordinate()
                + " encodes a " + node.typeName() + " id off the deleted row, and the store states its RETURNING"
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
