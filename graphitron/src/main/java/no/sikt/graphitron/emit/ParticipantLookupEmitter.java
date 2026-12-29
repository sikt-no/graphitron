package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.jooq.ColumnRef;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Emits a participant on a table of its own from {@link ParticipantLookupQuery}'s rows: its lookup, the
 * participant rows a page of the shared table specialises, read by every column of the participant's
 * join through a local {@link KeyedValues} table, and its shape, the fields a page row with no
 * participant row answers as nulls, a nesting field's absence included. {@link DiscriminatedRootEmitter#participantHelpers} renders both
 * beside a discriminated read, at a root or under a parent.
 */
public final class ParticipantLookupEmitter {

    private ParticipantLookupEmitter() {}

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName COLLECTIONS = ClassName.get("java.util", "Collections");
    private static final ClassName TOO_MANY_ROWS = ClassName.get("org.jooq.exception", "TooManyRowsException");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    /** The keyed derived table's alias. */
    private static final String ALIAS = "source";
    private static final String TARGET = "target";

    /**
     * A joined-table participant's lookup on its own table, as {@code row} states it, for the base
     * rows of a page: one row per page row, in the page's order, the participant row the page row
     * specialises, projected through the participant's projection unit, or null where the page row is
     * null or no participant row has its key. The caller hands null at the positions of rows that are
     * not this participant's.
     *
     * <p>The participant row is read by the key the participant's join covers, a primary or unique key
     * of its table, each position's value read off the page row's base column the join's foreign key
     * pairs it with, and bound and joined at the participant table's own column, through
     * {@link KeyedValues}. The projection selects only the participant's selected fields that are not
     * read off the page row, and where the selection holds none, or the page holds no row of the
     * participant's, the method runs no statement and answers a null at every position.
     *
     * <pre>{@code
     * public static List<Record> noteLookup(DataFetchingEnvironment env, DSLContext dsl,
     *         List<? extends Record> page) {
     *     if (page.isEmpty()) return List.of();
     *     Set<String> pageResident = Set.of("eventId", "title", "__typename");
     *     Map<String, List<SelectedField>> selection = <the participant's selection, its page-resident fields dropped>;
     *     if (selection.isEmpty() || page.stream().allMatch(Objects::isNull)) return Collections.<Record>nCopies(page.size(), null);
     *     JtiEventNote target = Tables.JTI_EVENT_NOTE.as("target");
     *     List<Row1<Integer>> keys = new ArrayList<>(page.size());
     *     for (Record record : page) keys.add(DSL.row(DSL.val(record == null ? null : record.get(Tables.JTI_EVENT.EVENT_ID), target.EVENT_ID.getDataType())));
     *     Table<Record2<Integer, Integer>> source = DSL.values(...).as("source", "__idx__", "event_id");
     *     Field<Integer> idx = source.field("__idx__", Integer.class);
     *     List<Record> rows = new ArrayList<>(Collections.<Record>nCopies(page.size(), null));
     *     for (Record r : dsl.select(Note.$project(selection, target, env, DSL.noCondition()))
     *             .select(idx)
     *             .from(source)
     *             .join(target).on(target.EVENT_ID.eq(source.field("event_id", target.EVENT_ID.getDataType())))
     *             .fetch()) rows.set(r.get(idx), r);
     *     return rows;
     * }
     * }</pre>
     *
     * <p>Reads each base column off the page row through the base table's constants, as a page read
     * off the base table holds it.
     *
     * @param scope where the participant's fields sit in the fetched field's selection
     */
    public static MethodSpec participantLookup(ParticipantLookupQuery.Row row, String methodName,
                                               ClassName projection, ClassName selectionOccurrences,
                                               ProjectionCalls.SelectionScope scope) {
        return participantLookup(row, methodName, projection, selectionOccurrences, scope,
            column -> CodeBlock.of("record.get($L.$L)", constants(row.base()), column.javaName()), false);
    }

    /**
     * {@link #participantLookup(ParticipantLookupQuery.Row, String, ClassName, ClassName,
     * ProjectionCalls.SelectionScope)}, each base column read off the page row by {@code pageCell}, an
     * expression over the local {@code record}, so a page whose rows hold the base's key positions
     * other than as the base table's columns states how each is read; and handing the projection the
     * statement's {@code dsl} after its environment where {@code takesDsl}.
     */
    public static MethodSpec participantLookup(ParticipantLookupQuery.Row row, String methodName,
                                               ClassName projection, ClassName selectionOccurrences,
                                               ProjectionCalls.SelectionScope scope,
                                               java.util.function.Function<ColumnRef, CodeBlock> pageCell,
                                               boolean takesDsl) {
        if (row.key().isEmpty()) {
            throw new IllegalArgumentException(row.participantType() + " on " + row.detail().sqlName()
                + " has no key to be looked up by");
        }
        var builder = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, RECORD))
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD)), "page")
            .addStatement("if (page.isEmpty()) return $T.of()", LIST);
        builder.addCode(lookupSelection(row, selectionOccurrences, scope));
        builder.addComment("Nothing to read off the participant's row, or none of its rows on the page: no statement.")
            .beginControlFlow("if (selection.isEmpty() || page.stream().allMatch($T::isNull))",
                ClassName.get("java.util", "Objects"))
            .addStatement("return $T.<$T>nCopies(page.size(), null)", COLLECTIONS, RECORD)
            .endControlFlow()
            .addStatement("$T $L = $L.as($S)", ClassName.bestGuess(row.detail().tableClassName()), TARGET,
                constants(row.detail()), TARGET);
        var input = keyed(row.key().stream().map(ParticipantLookupQuery.KeyColumn::column).toList());
        var reads = row.key().stream().map(column -> pageCell.apply(column.baseColumn())).toList();
        var project = ProjectionCalls.fromGrouped(projection, CodeBlock.of("selection"), CodeBlock.of("$L", TARGET),
            ProjectionCalls.NO_ROW_GATE, takesDsl);
        var statement = CodeBlock.builder()
            .add("dsl.select($L)\n", project)
            .indent()
            .add(".select(idx)\n")
            .add(".from($L)\n", ALIAS)
            .add(".join($L).on($L)\n", TARGET, input.on(ALIAS))
            .add(".fetch()")
            .unindent()
            .build();
        return builder.addCode(declareKeys(input, reads, CodeBlock.of("page")))
            .addCode(scatter("page.size()", statement))
            .addStatement("return rows")
            .build();
    }

    /**
     * The {@code selection} local of {@code row}'s lookup: the participant's own fields in the fetched
     * field's selection, its page-resident ones dropped, and the type name, which no participant row
     * holds: graphql-java answers {@code __typename} off the type the resolver picks, by the
     * discriminator the page row carries, so a selection of it alone reads nothing off the
     * participant's row.
     */
    private static CodeBlock lookupSelection(ParticipantLookupQuery.Row row, ClassName selectionOccurrences,
                                             ProjectionCalls.SelectionScope scope) {
        var selectedField = ClassName.get("graphql.schema", "SelectedField");
        var string = ClassName.get(String.class);
        var grouped = ParameterizedTypeName.get(ClassName.get("java.util", "Map"), string,
            ParameterizedTypeName.get(LIST, selectedField));
        var restricted = CodeBlock.of("$T.restrictTo($L, $S)", selectionOccurrences,
            ProjectionCalls.envSelection(selectionOccurrences, scope), row.participantType());
        var names = new ArrayList<CodeBlock>();
        row.pageResidentFieldNames().forEach(name -> names.add(CodeBlock.of("$S", name)));
        names.add(CodeBlock.of("$S", QueryNodeEmitter.TYPENAME_COLUMN));
        var set = ClassName.get("java.util", "Set");
        // A field read off the page row is the page's to answer, so the lookup leaves it out.
        return CodeBlock.builder()
            .addStatement("$T<$T> pageResident = $T.of($L)", set, string, set, CodeBlock.join(names, ", "))
            .addStatement("$T selection = new $T<>()", grouped, ClassName.get("java.util", "LinkedHashMap"))
            .beginControlFlow("for ($T<$T, $T<$T>> entry : $L.entrySet())",
                ClassName.get("java.util", "Map", "Entry"), string, LIST, selectedField, restricted)
            .addStatement("$T<$T> kept = new $T<>()", LIST, selectedField, ARRAY_LIST)
            .beginControlFlow("for ($T field : entry.getValue())", selectedField)
            .addStatement("if (!pageResident.contains(field.getName())) kept.add(field)")
            .endControlFlow()
            .addStatement("if (!kept.isEmpty()) selection.put(entry.getKey(), kept)")
            .endControlFlow()
            .build();
    }

    /**
     * The fields {@code row}'s lookup selects for each participant row it finds, by
     * {@link #participantLookup}'s own selection and projection and with no statement run: what a page
     * row the lookup found no participant row for answers its participant's fields under, each
     * {@code null}, a nesting field's absence included, which its fetcher reads as absent. Empty where the selection holds nothing to read off the participant's row.
     */
    public static MethodSpec participantShape(ParticipantLookupQuery.Row row, String methodName,
                                              ClassName projection, ClassName selectionOccurrences,
                                              ProjectionCalls.SelectionScope scope, boolean takesDsl) {
        var fields = ParameterizedTypeName.get(LIST, ParameterizedTypeName.get(FIELD,
            WildcardTypeName.subtypeOf(Object.class)));
        var project = ProjectionCalls.fromGrouped(projection, CodeBlock.of("selection"),
            CodeBlock.of("$L.as($S)", constants(row.detail()), TARGET), ProjectionCalls.NO_ROW_GATE, takesDsl);
        return MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(fields)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addCode(lookupSelection(row, selectionOccurrences, scope))
            .addStatement("if (selection.isEmpty()) return $T.of()", LIST)
            .addStatement("return $L", project)
            .build();
    }

    /** A keyed derived table over {@code key}, bound and joined at the target's columns. */
    private static KeyedValues keyed(List<ColumnRef> key) {
        return new KeyedValues(ALIAS, CodeBlock.of("$L", TARGET), key);
    }

    /**
     * The keys of {@code records}, an expression of a list of records, one typed row each, a null
     * record a row of nulls, as the local {@code source} table and its index {@code idx}. Each key
     * position's value is its expression in {@code reads}, read off the local {@code record}, and is
     * bound at the column of {@code input}'s key in that position, which need not be the column it
     * is read off.
     */
    private static CodeBlock declareKeys(KeyedValues input, List<CodeBlock> reads, CodeBlock records) {
        var values = new ArrayList<CodeBlock>();
        for (var read : reads) {
            values.add(CodeBlock.of("record == null ? null : $L", read));
        }
        return CodeBlock.builder()
            .addStatement("$T<$T> keys = new $T<>($L.size())", LIST, input.keyRowType(), ARRAY_LIST, records)
            .addStatement("for ($T record : $L) keys.add($L)", RECORD, records, input.keyRow(values))
            .add(input.declare(ALIAS, CodeBlock.of("$L.size()", records), CodeBlock.of("i"), "keys"))
            .addStatement("$T<$T> idx = $L", FIELD, Integer.class, KeyedValues.index(ALIAS))
            .build();
    }

    /**
     * {@code rows}, one slot per position up to {@code count}, each row the statement fetches set at its
     * index. A slot holds one row: a second at one index throws jOOQ's {@code TooManyRowsException}, as
     * the root single's {@code fetchOptional} does, rather than letting the last row win.
     */
    private static CodeBlock scatter(String count, CodeBlock statement) {
        return CodeBlock.builder()
            .addStatement("$T<$T> rows = new $T<>($T.<$T>nCopies($L, null))", LIST, RECORD, ARRAY_LIST, COLLECTIONS,
                RECORD, count)
            .add("for ($T r : $L) {\n", RECORD, statement).indent()
            .beginControlFlow("if (rows.set(r.get(idx), r) != null)")
            .addStatement("throw new $T($S + r.get(idx) + $S)", TOO_MANY_ROWS,
                "A path promising one row per lifted row reached several for row ", ", so no one of them is its answer")
            .endControlFlow()
            .unindent().add("}\n")
            .build();
    }

    /** {@code Tables.FILM}: the table read through its constants class. */
    private static CodeBlock constants(KeyedTables.Table table) {
        return CodeBlock.of("$T.$L", ClassName.bestGuess(table.constantsClassName()),
            table.javaFieldName());
    }
}
