package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.WildcardTypeName;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Emits a producer's lift from {@link LiftQuery}'s rows: the rows of the table its target binds,
 * for the records its call handed back, in the order it handed them back.
 *
 * <p>The records' keys are a local {@link KeyedValues} table, {@code VALUES (__idx__, key...)}, each
 * record's position its index; the table the lift starts at joins onto it at the columns its
 * {@link LiftQuery.Binding} binds the key at, the lifted table's own key unless the lift starts one
 * step on, and each hop joins forward from there. What a record that reaches no row answers is the row's to decide, once, by
 * {@link LiftQuery.Row#slotted}: a lift whose path is plain to-one hops answers every record in its
 * own slot, placing each row at its index, so a record that is null, or whose path reaches nothing,
 * leaves a null; any other answers the rows it finds, ordered by index. A lift that reads back
 * ({@link LiftQuery.Row#readsBack}) first reads each record's row by its key and throws for one that
 * is gone, path or no path.
 *
 * <pre>{@code
 * public static List<Record> filmsByIds(DataFetchingEnvironment env, DSLContext dsl,
 *         List<? extends Record> lifted) {
 *     if (lifted.isEmpty()) return List.of();
 *     Film target = Tables.FILM.as("target");
 *     List<Row1<Integer>> keys = new ArrayList<>(lifted.size());
 *     for (Record record : lifted) keys.add(DSL.row(DSL.val(record == null ? null : record.get(Tables.FILM.FILM_ID), target.FILM_ID.getDataType())));
 *     Table<Record2<Integer, Integer>> source = DSL.values(...).as("source", "__idx__", "film_id");
 *     Field<Integer> idx = source.field("__idx__", Integer.class);
 *     List<Record> rows = new ArrayList<>(Collections.<Record>nCopies(lifted.size(), null));
 *     for (Record r : dsl.select(Film.$project(SelectionOccurrences.ownFields(env.getSelectionSet()), target, env, DSL.noCondition()))
 *             .select(idx)
 *             .from(source)
 *             .join(target).on(target.FILM_ID.eq(source.field("film_id", target.FILM_ID.getDataType())))
 *             .fetch()) rows.set(r.get(idx), r);
 *     return rows;
 * }
 * }</pre>
 *
 * <p>A joined-table participant's lookup, {@link #participantLookup}, is the same keyed read with the
 * key's values read off a page of the base rather than off the lifted table's own columns.
 *
 * <p>The generated names, the target type's projection unit and the selection scaffold, are the
 * caller's, minted where every other reference to them is.
 */
public final class LiftEmitter {

    private LiftEmitter() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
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
    /** The column a polymorphic row's type name is read back under. */
    static final String TYPENAME = "__typename";

    /**
     * The lift for {@code row}. At a root, the lifted rows as a list, or the one lifted row. Under an
     * object, where a call answers for a batch of parents, one record per parent lifts as a list, a
     * parent's position being its record's, and a list per parent lifts as a list of lists, each
     * record keeping its slot in its parent's and a parent with no list keeping none.
     *
     * <p>A row with hops reads its target off the last hop's table: each hop joins forward from the
     * one before, starting at the lifted table, as {@link LiftQuery.Hop} states it, a hop with a
     * condition carrying it and a hop through a routine calling it per row of the table before it
     * ({@link RoutineStepEmitter}), as the same path would be joined anywhere else. Every hop is an inner
     * join among the hops, so a record answers only the rows its path reaches; a lift that reads back
     * reads each record's row at the table it starts at first, by a left join, and throws for a record
     * whose row is gone, the hops then left-joined as one nested join so a row found reaching nothing
     * is told apart from it; where {@link LiftQuery.Row#slotted} holds, each stands at its record's position and a
     * record reaching none leaves a null there, and otherwise the rows stand in the records' order,
     * the rows one record reaches in the order of the terminal table's key where a hop may reach
     * several. One record per parent is always slotted, so each parent keeps its own.
     *
     * @param methodName           the method's generated name
     * @param projection           the target type's projection unit, whose {@code $project} selects
     *                             the type's fields off the lifted table
     * @param selectionOccurrences the generated selection scaffold the projection reads the
     *                             fetched field's own fields through
     */
    public static MethodSpec lift(LiftQuery.Row row, String methodName, ClassName projection,
                                  ClassName selectionOccurrences) {
        return lift(row, methodName, projection, selectionOccurrences, java.util.Optional.empty());
    }

    /**
     * {@link #lift}, each lifted row also carrying {@code typeName} as the constant column
     * {@code __typename}, which the generated type resolver reads to tell a polymorphic row's type,
     * and projecting only the occurrences of the fetched field's selection that are {@code typeName}'s.
     */
    public static MethodSpec lift(LiftQuery.Row row, String methodName, ClassName projection,
                                  ClassName selectionOccurrences, java.util.Optional<String> typeName) {
        return lift(row, methodName, projection, selectionOccurrences, typeName, false);
    }

    /**
     * {@link #lift(LiftQuery.Row, String, ClassName, ClassName, java.util.Optional)}, handing the
     * projection the statement's {@code dsl} after its environment where {@code takesDsl}: the
     * projection of a type whose fields read the session takes the connection they read it off.
     */
    public static MethodSpec lift(LiftQuery.Row row, String methodName, ClassName projection,
                                  ClassName selectionOccurrences, java.util.Optional<String> typeName,
                                  boolean takesDsl) {
        requireKey(row.table(), row.key());
        requireKey(row.terminal(), row.terminalKey());
        var table = row.table();
        String terminal = row.hops().isEmpty() ? TARGET : row.hops().getLast().alias();
        // A polymorphic row projects only its own type's occurrences, so a field another member's
        // fragment selects under the same key never reaches this member's projection.
        var selection = typeName
            .map(name -> CodeBlock.of("$T.restrictTo($T.ownFields(env.getSelectionSet()), $S)",
                selectionOccurrences, selectionOccurrences, name))
            .orElse(CodeBlock.of("$T.ownFields(env.getSelectionSet())", selectionOccurrences));
        var project = ProjectionCalls.fromGrouped(projection, selection, CodeBlock.of("$L", terminal),
            ProjectionCalls.NO_ROW_GATE, takesDsl);
        var input = keyed(row);
        var statement = CodeBlock.builder().add("dsl.select($L)\n", project).indent();
        typeName.ifPresent(name -> statement.add(".select($T.inline($S).as($S))\n", DSL, name, TYPENAME));
        statement.add(".select(idx)\n");
        if (row.readsBack()) {
            statement.add(".select($L)\n", FOUND);
        }
        statement.add(".from($L)\n", ALIAS);
        if (row.readsBack()) {
            statement.add(readBack(row, input, terminal));
        } else {
            statement.add(".join($L).on($L)", TARGET, input.on(ALIAS));
            String previous = TARGET;
            for (var hop : row.hops()) {
                statement.add("\n$L", hopJoin(hop, previous));
                previous = hop.alias();
            }
        }
        boolean slotted = row.slotted() || !row.list();
        if (!slotted) {
            statement.add("\n.orderBy($L)", orderBy(row, terminal));
        }
        // A single record reads at most one row; jOOQ refuses more rather than picking one.
        var fetch = statement.build().toBuilder().add("\n.fetch()").unindent().build();
        var fetchOne = statement.build().toBuilder().add("\n.fetchOptional()").unindent().build();

        var builder = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl");
        var listOfRecords = ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD));
        var targetDecl = CodeBlock.builder().add("$T $L = $L.as($S);\n", ClassName.bestGuess(table.tableClassName()),
            TARGET, constants(table), TARGET);
        String departing = TARGET;
        for (var hop : row.hops()) {
            if (hop.routine() != null) {
                // A step through a routine is its call, made per row of the table it departs.
                targetDecl.add(RoutineStepEmitter.declare(row.coordinate(), hop.routine(),
                    ClassName.bestGuess(hop.table().tableClassName()), hop.alias(), departing));
            } else {
                targetDecl.add("$T $L = $L.as($S);\n", ClassName.bestGuess(hop.table().tableClassName()), hop.alias(),
                    constants(hop.table()), hop.alias());
            }
            departing = hop.alias();
        }
        if (row.readsBack()) {
            // Whether the record's key found its row at the table the lift starts at, before any hop.
            targetDecl.addStatement("$T<$T> $L = $T.field($L.$L.isNotNull()).as($S)", FIELD, Boolean.class, FOUND, DSL,
                TARGET, row.key().getFirst().javaName(), FOUND_COLUMN);
        }
        var gone = gone(row);

        if (row.list() && !row.root()) {
            var perParentType = ParameterizedTypeName.get(LIST, ParameterizedTypeName.get(LIST, RECORD));
            builder.returns(perParentType)
                .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(listOfRecords)), "lifted")
                // An empty VALUES is no table, so a batch handing back nothing runs no statement.
                .beginControlFlow("if (lifted.stream().allMatch(records -> records == null || records.isEmpty()))")
                .addStatement("return lifted.stream().map(records -> records == null ? null : $T.<$T>of()).toList()",
                    LIST, RECORD)
                .endControlFlow()
                .addCode(targetDecl.build())
                .addStatement("$T<$T> flat = new $T<>()", LIST, RECORD, ARRAY_LIST);
            if (!slotted) {
                builder.addStatement("$T<$T> parents = new $T<>()", LIST, Integer.class, ARRAY_LIST);
            }
            builder.beginControlFlow("for (int p = 0; p < lifted.size(); p++)")
                .addComment("A parent the call handed no list puts no records here; it gets its null back below.")
                .addStatement("if (lifted.get(p) == null) continue")
                .beginControlFlow("for ($T r : lifted.get(p))", RECORD)
                .addStatement("flat.add(r)");
            if (!slotted) {
                builder.addStatement("parents.add(p)");
            }
            builder.endControlFlow()
                .endControlFlow()
                .addCode(declareKeys(row, input, CodeBlock.of("flat")))
                .addStatement("$T result = new $T<>(lifted.size())", perParentType, ARRAY_LIST);
            if (slotted) {
                builder.addCode(scatter("flat.size()", fetch, gone))
                    .addStatement("int next = 0")
                    .beginControlFlow("for ($T records : lifted)", listOfRecords)
                    .beginControlFlow("if (records == null)")
                    .addStatement("result.add(null)")
                    .addStatement("continue")
                    .endControlFlow()
                    .addStatement("result.add(rows.subList(next, next + records.size()))")
                    .addStatement("next += records.size()")
                    .endControlFlow();
            } else {
                var byParentType = ParameterizedTypeName.get(ClassName.get("java.util", "Map"),
                    ClassName.get(Integer.class), ParameterizedTypeName.get(LIST, RECORD));
                builder.addStatement("$T byParent = new $T<>()", byParentType, ClassName.get("java.util", "HashMap"))
                    .addCode(CodeBlock.builder().add("for ($T r : $L) {\n", RECORD, fetch).indent()
                        .add(gone)
                        .addStatement("byParent.computeIfAbsent(parents.get(r.get(idx)), p -> new $T<>()).add(r)",
                            ARRAY_LIST)
                        .unindent().add("}\n").build())
                    .beginControlFlow("for (int p = 0; p < lifted.size(); p++)")
                    .addComment("A parent with no rows had no list, which stays null, or one reaching nothing,")
                    .addComment("which is empty.")
                    .addStatement("result.add(lifted.get(p) == null ? null : byParent.getOrDefault(p, $T.of()))", LIST)
                    .endControlFlow();
            }
            return builder.addStatement("return result").build();
        }

        if (row.list() || !row.root()) {
            builder.returns(ParameterizedTypeName.get(LIST, RECORD))
                .addParameter(listOfRecords, "lifted")
                .addStatement("if (lifted.isEmpty()) return $T.of()", LIST)
                .addCode(targetDecl.build())
                .addCode(declareKeys(row, input, CodeBlock.of("lifted")));
            if (slotted) {
                return builder.addCode(scatter("lifted.size()", fetch, gone))
                    .addStatement("return rows").build();
            }
            if (!row.readsBack()) {
                return builder.addStatement("return $L", fetch).build();
            }
            return builder.addStatement("$T<$T> rows = new $T<>()", LIST, RECORD, ARRAY_LIST)
                .addCode(CodeBlock.builder().add("for ($T r : $L) {\n", RECORD, fetch).indent()
                    .add(gone)
                    .addStatement("rows.add(r)")
                    .unindent().add("}\n").build())
                .addStatement("return rows").build();
        }
        builder.returns(RECORD).addParameter(RECORD, "lifted")
            .addStatement("if (lifted == null) return null")
            .addCode(targetDecl.build())
            .addCode(declareKeys(row, input, CodeBlock.of("$T.of(lifted)", LIST)));
        if (!row.readsBack()) {
            return builder.addStatement("return $L.orElse(null)", fetchOne).build();
        }
        return builder.addStatement("$T r = $L.orElse(null)", RECORD, fetchOne)
            .addStatement("if (r == null) return null")
            .addCode(gone)
            .addStatement("return r")
            .build();
    }

    /** The local naming whether a record's key found its row, and the column it is selected under. */
    private static final String FOUND = "found";
    private static final String FOUND_COLUMN = "__found__";

    /**
     * The joins of a lift that reads back ({@link LiftQuery.Row#readsBack}), in one statement of two
     * stages. First the records' rows, by their key: the table the lift starts at left-joined to the
     * keys, so every key yields a row and one finding none yields it with the table's columns null,
     * which {@link #FOUND} tells. Then the path: its hops inner-joined among themselves as one nested
     * join, left-joined to the start by the first hop's columns, so a row found whose path reaches
     * nothing yields one row with the hops null rather than none, and a row missing part way along
     * never lets a later hop, a routine's call on its null columns among them, answer for it. The
     * statement keeps the rows that reach the terminal table and the rows whose key found nothing,
     * which throw; a row found with no path answer is dropped, the path's answer for it being none.
     */
    private static CodeBlock readBack(LiftQuery.Row row, KeyedValues input, String terminal) {
        var joins = CodeBlock.builder().add(".leftJoin($L).on($L)", TARGET, input.on(ALIAS));
        if (row.hops().isEmpty()) {
            return joins.build();
        }
        var first = row.hops().getFirst();
        var nested = CodeBlock.builder().add(first.routine() != null
            ? CodeBlock.of("$T.lateral($L)", DSL, first.alias()) : CodeBlock.of("$L", first.alias()));
        String previous = first.alias();
        for (var hop : row.hops().subList(1, row.hops().size())) {
            nested.add("$L", hopJoin(hop, previous));
            previous = hop.alias();
        }
        var on = first.routine() != null ? CodeBlock.of("$T.trueCondition()", DSL) : hopCondition(first, TARGET);
        return joins.add("\n.leftJoin($L).on($L)", nested.build(), on)
            .add("\n.where($L.$L.isNull().or($L.$L.isNotNull()))", TARGET, row.key().getFirst().javaName(),
                terminal, row.terminalKey().getFirst().javaName())
            .build();
    }

    /**
     * The throw of a lift that reads back, for a fetched row {@code r} whose record's key found no row:
     * the row the record was handed for is gone. Empty for a lift that does not read back.
     */
    private static CodeBlock gone(LiftQuery.Row row) {
        if (!row.readsBack()) {
            return CodeBlock.of("");
        }
        return CodeBlock.builder()
            .beginControlFlow("if (!r.get($L))", FOUND)
            .addStatement("throw new $T($S + r.get(idx) + $S)", IllegalStateException.class,
                "The row of " + row.table().sqlName() + " handed to " + row.coordinate() + " as record ",
                " could not be read back by its key; it is gone")
            .endControlFlow()
            .build();
    }

    /** The lift's keyed derived table: the records' key, bound at the columns its binding names. */
    private static KeyedValues keyed(LiftQuery.Row row) {
        return keyed(row.binding().bound().stream().map(LiftQuery.KeyColumn::columnRef).toList());
    }

    /** A keyed derived table over {@code key}, bound and joined at the target's columns. */
    private static KeyedValues keyed(List<ColumnRef> key) {
        return new KeyedValues(ALIAS, CodeBlock.of("$L", TARGET), key);
    }

    /** The lift's key read off each record: the key columns of the table the records are of. */
    private static CodeBlock declareKeys(LiftQuery.Row row, KeyedValues input, CodeBlock records) {
        var reads = new ArrayList<CodeBlock>();
        for (var column : row.binding().read()) {
            reads.add(CodeBlock.of("record.get($L.$L)", constants(row.binding().table()), column.javaName()));
        }
        return declareKeys(input, reads, records);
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
     * the root single's {@code fetchOptional} does, rather than letting the last row win. Each row first
     * meets {@code gone}, a lift's throw for a record whose row is gone, where it reads back.
     */
    private static CodeBlock scatter(String count, CodeBlock statement, CodeBlock gone) {
        return CodeBlock.builder()
            .addStatement("$T<$T> rows = new $T<>($T.<$T>nCopies($L, null))", LIST, RECORD, ARRAY_LIST, COLLECTIONS,
                RECORD, count)
            .add("for ($T r : $L) {\n", RECORD, statement).indent()
            .add(gone)
            .beginControlFlow("if (rows.set(r.get(idx), r) != null)")
            .addStatement("throw new $T($S + r.get(idx) + $S)", TOO_MANY_ROWS,
                "A path promising one row per lifted row reached several for row ", ", so no one of them is its answer")
            .endControlFlow()
            .unindent().add("}\n")
            .build();
    }

    /**
     * One hop's join from {@code previous}, {@code .join(<hop>).on(<previous>.<from> = <hop>.<to> ...)}:
     * on its column pairs as the store orients the step, each compared through {@link ColumnComparison}
     * so a converter on one side still compiles. Never on a key's constant: a constant names no side,
     * so where the statement holds a table twice, as a step from a table to itself does, jOOQ would
     * pick the side itself. An inner join, carrying the hop's condition where it has one, so a row
     * missing along the path, or one the condition refuses, is no row. A hop through a routine joins
     * its call laterally ({@link RoutineStepEmitter#join}), a row the call answers nothing for being no
     * row likewise.
     */
    private static CodeBlock hopJoin(LiftQuery.Hop hop, String previous) {
        if (hop.routine() != null) {
            return RoutineStepEmitter.join(hop.alias());
        }
        return CodeBlock.of(".join($L).on($L)", hop.alias(), hopCondition(hop, previous));
    }

    /** A hop's join condition from {@code previous}: its column pairs, and its condition where it has one. */
    private static CodeBlock hopCondition(LiftQuery.Hop hop, String previous) {
        var pairs = new ArrayList<CodeBlock>();
        for (var pair : hop.pairs()) {
            pairs.add(ColumnComparison.equality(
                CodeBlock.of("$L.$L", previous, pair.from().javaName()),
                CatalogRefs.decodeBindingType(pair.from().bindingType()),
                CodeBlock.of("$L.$L", hop.alias(), pair.to().javaName()),
                CatalogRefs.decodeBindingType(pair.to().bindingType())));
        }
        var on = chained(pairs);
        if (hop.filter() == null) {
            return on;
        }
        return CodeBlock.of("$L.and($T.$L($L, $L))", on, ClassName.bestGuess(hop.filter().className()),
            hop.filter().methodName(), previous, hop.alias());
    }

    /**
     * The lift's order: the records' positions, then, where the path may reach several rows, the
     * terminal table's key, so the rows one record reaches stand in a stated order.
     */
    private static CodeBlock orderBy(LiftQuery.Row row, String terminal) {
        var columns = new ArrayList<CodeBlock>();
        columns.add(CodeBlock.of("idx"));
        if (row.reach() != LiftQuery.Reach.ONE) {
            for (var column : row.terminalKey()) {
                columns.add(CodeBlock.of("$L.$L", terminal, column.javaName()));
            }
        }
        return CodeBlock.join(columns, ", ");
    }

    /**
     * The lift of a root call's records onto a shared table whose rows a column tells apart, as the
     * participants {@code discriminated} states: each row carries that column under the alias the
     * generated type resolver reads, each participant's projection unit selects its own occurrences
     * of the fetched field's selection, gated by the participant's value so the correlated reads it
     * owns run for its rows alone, a participant's field off the shared table is read through
     * its one step for that participant's rows alone where the selection asks for it, and a row
     * whose column holds no participant's value is no row. A record handed back as null, or whose
     * row is gone or holds no participant's value, is null at its position.
     *
     * <pre>{@code
     * Set<SelectField<?>> fields = new LinkedHashSet<>();
     * fields.add(DSL.field(target.getQualifiedName().append(DSL.name("content_type")), Object.class).as("__discriminator__"));
     * fields.addAll(FilmContent.$project(SelectionOccurrences.restrictTo(selection, "FilmContent", Set.of("credits")), target, env, <content_type = 'FILM'>));
     * if (<the selection asks FilmContent's rating>) {
     *     Film hop0 = Tables.FILM.as("target_hop0");
     *     fields.add(DSL.field(DSL.select(hop0.RATING).from(hop0)
     *         .where(hop0.FILM_ID.eq(target.FILM_ID).and(<content_type = 'FILM'>)).limit(1)).as("FilmContent_rating"));
     * }
     * for (Record r : dsl.select(fields).select(idx).from(source).join(target).on(<key>.and(<content_type in values>)).fetch()) rows.set(r.get(idx), r);
     * }</pre>
     *
     * <p>The cross-table field's alias, the participant's name and the field's joined by an
     * underscore, is what the field's own fetcher reads it back under.
     */
    public static MethodSpec discriminatedLift(LiftQuery.Row row, DiscriminatedQuery.Row discriminated,
                                               String methodName,
                                               java.util.function.Function<String, ClassName> projectionOf,
                                               ClassName selectionOccurrences) {
        return discriminatedLift(row, discriminated, methodName, projectionOf, selectionOccurrences,
            typeName -> false);
    }

    /**
     * {@link #discriminatedLift(LiftQuery.Row, DiscriminatedQuery.Row, String,
     * java.util.function.Function, ClassName)}, handing a participant's projection the statement's
     * {@code dsl} after its environment where {@code takesDsl} holds for the participant's type: the
     * projection of a type whose fields read the session takes the connection they read it off.
     */
    public static MethodSpec discriminatedLift(LiftQuery.Row row, DiscriminatedQuery.Row discriminated,
                                               String methodName,
                                               java.util.function.Function<String, ClassName> projectionOf,
                                               ClassName selectionOccurrences,
                                               java.util.function.Predicate<String> takesDsl) {
        requireKey(row.table(), row.key());
        if (!row.root()) {
            throw new IllegalArgumentException(row.coordinate() + " is not a root lift this emits: it lifts under an object");
        }
        var table = row.table();
        var tableType = ClassName.bestGuess(table.tableClassName());
        var selectField = ParameterizedTypeName.get(ClassName.get("org.jooq", "SelectField"),
            WildcardTypeName.subtypeOf(Object.class));
        var grouped = ParameterizedTypeName.get(ClassName.get("java.util", "Map"), ClassName.get(String.class),
            ParameterizedTypeName.get(LIST, ClassName.get("graphql.schema", "SelectedField")));
        var column = CodeBlock.of("$T.field($L.getQualifiedName().append($T.name($S)), $T.class)", DSL, TARGET, DSL,
            discriminated.discriminatorColumn(), Object.class);
        var builder = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl");
        if (row.list()) {
            builder.returns(ParameterizedTypeName.get(LIST, RECORD))
                .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD)), "lifted")
                .addStatement("if (lifted.isEmpty()) return $T.of()", LIST);
        } else {
            builder.returns(RECORD).addParameter(RECORD, "lifted")
                .addStatement("if (lifted == null) return null");
        }
        builder.addStatement("$T $L = $L.as($S)", tableType, TARGET, constants(table), TARGET)
            .addStatement("$T selection = $T.ownFields(env.getSelectionSet())", grouped, selectionOccurrences)
            .addStatement("$T<$T> fields = new $T<>()", ClassName.get("java.util", "Set"), selectField,
                java.util.LinkedHashSet.class)
            // The type resolver reads the column back as the participant's value; untyped, so an enum
            // column comes back as its literal.
            .addStatement("fields.add($L.as($S))", column, DISCRIMINATOR);
        // The names whose terms land under an alias no participant qualifies: every participant keeps
        // their occurrences, so each arm writing one such alias projects it from one occurrence set.
        var shared = CodeBlock.join(discriminated.sharedAliasFieldNames().stream()
            .map(name -> CodeBlock.of("$S", name)).toList(), ", ");
        int hop = 0;
        var values = new ArrayList<CodeBlock>();
        for (var participant : discriminated.participants()) {
            var value = CodeBlock.of("$T.inline($S)", DSL, participant.value());
            values.add(value);
            // Gated by the participant's own value, so the reads it owns run for its rows alone.
            builder.addStatement("fields.addAll($L)", ProjectionCalls.fromGrouped(
                projectionOf.apply(participant.typeName()),
                CodeBlock.of("$T.restrictTo(selection, $S, $T.of($L))", selectionOccurrences, participant.typeName(),
                    ClassName.get("java.util", "Set"), shared),
                CodeBlock.of("$L", TARGET), CodeBlock.of("$L.eq($L)", column, value),
                takesDsl.test(participant.typeName())));
            for (var cross : participant.crossFields()) {
                String alias = TARGET + "_hop" + hop++;
                var on = new ArrayList<CodeBlock>();
                for (var pair : cross.on()) {
                    on.add(CodeBlock.of("$L.$L.eq($L.$L)", alias, pair.toJavaName(), TARGET, pair.fromJavaName()));
                }
                on.add(CodeBlock.of("$L.eq($L)", column, value));
                builder.beginControlFlow("if (selection.values().stream().anyMatch(bucket -> bucket.stream()"
                        + ".anyMatch(f -> f.getName().equals($S) && f.getObjectTypeNames().contains($S))))",
                        cross.fieldName(), participant.typeName())
                    .addStatement("$T $L = $L.as($S)", ClassName.bestGuess(cross.table().tableClassName()), alias,
                        constants(cross.table()), alias)
                    .addStatement("fields.add($T.field($T.select($L.$L).from($L).where($L).limit(1)).as($S))", DSL, DSL,
                        alias, cross.columnJavaName(), alias, chained(on),
                        participant.typeName() + "_" + cross.fieldName())
                    .endControlFlow();
            }
        }
        var input = keyed(row);
        var statement = CodeBlock.builder()
            .add("dsl.select(fields)\n")
            .indent()
            .add(".select(idx)\n")
            .add(".from($L)\n", ALIAS)
            .add(".join($L).on($L.and($L.in($L)))\n", TARGET, input.on(ALIAS), column, CodeBlock.join(values, ", "))
            .add(row.list() ? ".fetch()" : ".fetchOptional()")
            .unindent()
            .build();
        if (row.list()) {
            return builder.addCode(declareKeys(row, input, CodeBlock.of("lifted")))
                .addCode(scatter("lifted.size()", statement, CodeBlock.of("")))
                .addStatement("return rows")
                .build();
        }
        return builder.addCode(declareKeys(row, input, CodeBlock.of("$T.of(lifted)", LIST)))
            .addStatement("return $L.orElse(null)", statement)
            .build();
    }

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
            .addCode(scatter("page.size()", statement, CodeBlock.of("")))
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
        names.add(CodeBlock.of("$S", TYPENAME));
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
     * {@code null}. Empty where the selection holds nothing to read off the participant's row.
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

    /** The column the generated type resolver reads a discriminated row's participant value under. */
    static final String DISCRIMINATOR = "__discriminator__";

    private static void requireKey(LiftQuery.Table table, List<LiftQuery.KeyColumn> key) {
        if (key.isEmpty()) {
            throw new IllegalArgumentException(table.sqlName() + " has no primary key to lift by");
        }
    }

    /** {@code Tables.FILM}: the table read through its constants class. */
    private static CodeBlock constants(LiftQuery.Table table) {
        return CodeBlock.of("$T.$L", ClassName.bestGuess(table.constantsClassName()),
            table.javaFieldName());
    }

    /** The key's comparisons, one per column, as {@code a.and(b).and(c)}. */
    private static CodeBlock chained(List<CodeBlock> conditions) {
        var b = CodeBlock.builder().add("$L", conditions.getFirst());
        conditions.stream().skip(1).forEach(c -> b.add(".and($L)", c));
        return b.build();
    }
}
