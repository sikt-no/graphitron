package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.HeldReadQuery.Answer;
import no.sikt.graphitron.emit.HeldReadQuery.Key;
import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Emits the fetcher of a field {@link HeldReadQuery} reads: the member of the object its parent holds, the
 * getter of it taking the field's arguments, the column or node id of the record it holds, what it
 * holds itself where that passes through, or, of everything a producer hands over, the node id of each
 * record or the errors in their place.
 *
 * <p>A type backed by one class is read alike wherever it is reached, and its fetcher takes the parent's
 * value alone and is registered as a light one, graphql-java building no environment for it. So is a
 * field of a type handed over in one place and nested in a selected row in another, where each side is
 * read one way: what it is given tells the two apart, a row being a jOOQ record and the object none. One
 * read more ways than that, or whose row's value is found by the field's result key, finds the occurrence
 * it was reached through and calls that occurrence's method ({@link OccurrenceDispatch}). A getter's
 * arguments are the field's, so its fetcher takes the environment:
 *
 * <pre>{@code
 * public static Object blurb(DataFetchingEnvironment env) throws Exception {
 *     Object source$ = env.getSource();
 *     String name = env.getArgument("name");
 *     return ((KeyedBlurbs) source$).getBlurb(name);
 * }
 * }</pre>
 *
 * <p>Under an outcome what is held is its success's value; an error arm, or a success of nothing, holds
 * nothing, which answers the empty list for a non-null list and otherwise null. A field under an outcome
 * at one occurrence and under the bare value at another tells the two apart by what it is given.
 *
 * <p>The id of what a producer hands over takes one record or several, a null one among them answering
 * null in its place, and routes what encoding throws as the producer's own failures are, so its fetcher
 * takes the environment. The errors a producer's catch puts in the place of what it returns are read off
 * the outcome, and where the same type is held below an object, off what is held: what the fetcher is
 * given tells an outcome apart at any depth, a type holding itself among them.
 */
public final class HeldReadEmitter {

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName LIST = ClassName.get(List.class);

    /** The helper reading the records a producer handed over. */
    private static final String HANDED = "handed$";

    private HeldReadEmitter() {}

    /**
     * The generated classes the fetchers call into: the outcome, the router a failure is surfaced through,
     * the node id encoder, the helper reading an
     * enum's database literal, the generated enum's own helper reading a known name, what a getter's fills
     * read through, and the package the run generates into.
     */
    public record Runtime(ClassName outcome, ClassName errorRouter, ClassName nodeIdEncoder, ClassName columnValues,
                          KnownNameCall knownName, FillEmitter.Runtime fill, ClassName nestingCoordinates,
                          String outputPackage) {
        public Runtime {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(errorRouter, "errorRouter");
            Objects.requireNonNull(nodeIdEncoder, "nodeIdEncoder");
            Objects.requireNonNull(columnValues, "columnValues");
            Objects.requireNonNull(knownName, "knownName");
            Objects.requireNonNull(fill, "fill");
            Objects.requireNonNull(nestingCoordinates, "nestingCoordinates");
            Objects.requireNonNull(outputPackage, "outputPackage");
        }
    }

    /**
     * The call answering {@code value} where it names a value of the GraphQL enum {@code enumType}, else
     * null, for the field at {@code coordinate}.
     */
    @FunctionalInterface
    public interface KnownNameCall {
        CodeBlock of(String enumType, CodeBlock value, String coordinate);
    }

    /**
     * What one field renders: its methods, and whether they call the occurrence dispatch's helper and the
     * {@link #handedHelper}, which the class carries once whichever fields call them.
     */
    public record Rendered(List<MethodSpec> methods, boolean dispatches, boolean readsHanded) {
        public Rendered {
            methods = List.copyOf(methods);
        }
    }

    /**
     * The values one method answers a field by: {@code held}, {@code row} where it is given a row in some
     * places, and the producer's errors where {@code errors} says it is given an outcome in some. Empty
     * where no one method answers it.
     */
    private record Answers(Value held, Optional<Value> row, boolean errors) {}

    private static Optional<Answers> answers(List<Occurrence> occurrences) {
        var values = occurrences.stream().filter(o -> !o.row()).map(Occurrence::value).distinct().toList();
        // An outcome is no other value, so the errors in its place need no occurrence to tell them apart.
        var read = values.stream().filter(value -> !(value instanceof Value.Errors)).toList();
        var held = read.isEmpty() ? values : read;
        boolean errors = held.size() < values.size();
        var rows = new ArrayList<Value>();
        // A slot before a column: both are found by name, and the slot's is the name alone.
        occurrences.stream().filter(Occurrence::row).map(Occurrence::value)
            .sorted(java.util.Comparator.comparing(v -> !(v instanceof Value.Slot)))
            .forEach(value -> {
                if (rows.stream().noneMatch(row -> byName(row).equals(byName(value)))) rows.add(value);
            });
        if (held.size() != 1 || rows.size() > 1) {
            return Optional.empty();
        }
        if (rows.isEmpty() || rows.equals(held)) {
            return Optional.of(new Answers(held.getFirst(), Optional.empty(), errors));
        }
        return takesValueAlone(held.getFirst()) && takesValueAlone(rows.getFirst())
            ? Optional.of(new Answers(held.getFirst(), Optional.of(rows.getFirst()), errors)) : Optional.empty();
    }

    /**
     * A row's value by the name it is found under: a record asked for a column of another table answers its
     * own of that name, so columns of one name on several tables, and a pivot's slot of it, are one read.
     */
    private static Value byName(Value value) {
        return value instanceof Value.Column column ? new Value.Slot(column.sqlName(), column.answer()) : value;
    }

    /** Whether {@code value} is read off what is held alone, taking nothing of the request. */
    private static boolean takesValueAlone(Value value) {
        return switch (value) {
            case Value.Member _, Value.Itself _, Value.Column _, Value.Slot _, Value.SlotId _, Value.Id _,
                 Value.Errors _ -> true;
            case Value.Getter _, Value.Selected _, Value.Nested _, Value.HandedId _ -> false;
        };
    }

    /**
     * Whether the fetcher of the field read at {@code occurrences}, every one of its field's, takes its
     * parent's value alone; false where there are none.
     */
    public static boolean light(List<Occurrence> occurrences) {
        return answers(occurrences).filter(answers -> takesValueAlone(answers.held())).isPresent();
    }

    /** The methods of the field read at {@code occurrences}, every one of its field's, its fetcher first. */
    public static Rendered render(List<Occurrence> occurrences, Runtime runtime) {
        var first = occurrences.getFirst();
        var alike = answers(occurrences);
        boolean handed = occurrences.stream().anyMatch(o -> o.value() instanceof Value.HandedId);
        if (alike.isPresent()) {
            return new Rendered(read(first.fieldName(), occurrences, alike.get(), runtime), false, handed);
        }
        var methods = new ArrayList<MethodSpec>();
        var dispatch = OccurrenceDispatch.dispatch(first.typeName(), first.fieldName(), occurrences.stream()
            .map(o -> new OccurrenceDispatch.Arm(o.coordinate(), methodName(o))).toList());
        methods.add(occurrences.stream().anyMatch(o -> o.value() instanceof Value.Getter)
            ? dispatch.toBuilder().addException(Exception.class).build() : dispatch);
        occurrences.forEach(o -> methods.addAll(read(methodName(o), List.of(o),
            new Answers(o.value(), Optional.empty(), false), runtime)));
        return new Rendered(methods, true, handed);
    }

    /**
     * The generated units reading {@code value} refers to: the node id encoder, the enum {@code knownName}
     * asked for a name of its own, and the type whose projection unit states the absence of an object nested
     * in its row. What fills a getter's parameters is not among them.
     */
    public record References(boolean encoder, Optional<String> knownName, Optional<String> unitType) {}

    /** What {@code value}'s rendering refers to. */
    public static References references(Value value) {
        return switch (value) {
            case Value.Member member -> new References(member.id().isPresent(), Optional.empty(), Optional.empty());
            case Value.Getter getter -> new References(getter.id().isPresent(), Optional.empty(), Optional.empty());
            case Value.SlotId _, Value.Id _, Value.HandedId _ -> new References(true, Optional.empty(), Optional.empty());
            case Value.Column column -> answering(column.answer());
            case Value.Slot slot -> answering(slot.answer());
            case Value.Selected selected -> answering(selected.answer());
            case Value.Nested nested -> new References(false, Optional.empty(),
                nested.occurrence().absent() ? Optional.of(nested.occurrence().unitType()) : Optional.empty());
            case Value.Itself _, Value.Errors _ -> new References(false, Optional.empty(), Optional.empty());
        };
    }

    private static References answering(Answer answer) {
        return new References(false,
            answer instanceof Answer.KnownName known ? Optional.of(known.enumType()) : Optional.empty(), Optional.empty());
    }

    private static String methodName(Occurrence occurrence) {
        return OccurrenceDispatch.methodName(occurrence.fieldName(), occurrence.coordinate());
    }

    /**
     * The method {@code name} answering {@code occurrences} by {@code answers}, and the helpers it calls:
     * the field's fetcher, handed the parent's value alone where that answers it, or one occurrence's,
     * handed the environment the dispatch is.
     */
    private static List<MethodSpec> read(String name, List<Occurrence> occurrences, Answers answers, Runtime runtime) {
        var first = occurrences.getFirst();
        if (answers.held() instanceof Value.Nested nested) {
            return List.of(NestingFetchers.read(runtime.outputPackage(), name, nested.occurrence(), true));
        }
        if (answers.held() instanceof Value.HandedId handed) {
            return List.of(handedId(name, first.nonNullList(), handed, runtime));
        }
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class);
        var fills = answers.held() instanceof Value.Getter
            ? occurrences.stream().flatMap(o -> o.fills().stream()).findFirst().orElseThrow() : null;
        // A getter's arguments are held in locals of its parameters' names, which the body's own keep clear of.
        String mark = fills == null ? "" : "$";
        if (name.equals(first.fieldName()) && takesValueAlone(answers.held())) {
            method.addParameter(Object.class, "source");
        } else {
            method.addParameter(ENV, "env").addStatement("$T $L = env.getSource()", Object.class, "source" + mark);
        }
        if (answers.errors()) {
            method.addStatement("if (source$L instanceof $T<?> outcome$L) return $L", mark, runtime.outcome(), mark,
                errors("outcome" + mark, mark, runtime));
        }
        if (occurrences.stream().anyMatch(o -> o.outcome() && !(o.value() instanceof Value.Errors))) {
            method.beginControlFlow("if (source$L instanceof $T<?> outcome$L)", mark, runtime.outcome(), mark)
                .beginControlFlow("if (!(outcome$L instanceof $T.Success<?> success$L) || success$L.value() == null)",
                    mark, runtime.outcome(), mark, mark)
                .addStatement("return $L", first.nonNullList() ? CodeBlock.of("$T.of()", List.class) : CodeBlock.of("null"))
                .endControlFlow()
                .addStatement("source$L = success$L.value()", mark, mark)
                .endControlFlow();
        }
        answers.row().ifPresent(row -> method.beginControlFlow("if (source instanceof $T rec)", RECORD)
            .addStatement("return $L", row instanceof Value.Itself ? CodeBlock.of("rec")
                : value(row, first, CodeBlock.of("rec"), runtime))
            .endControlFlow());
        var helpers = List.<MethodSpec>of();
        var record = CodeBlock.of("(($T) source)", RECORD);
        switch (answers.held()) {
            case Value.Member member -> answer(method, CodeBlock.of("(($T) source).$L()",
                SessionIdentityRows.classOf(member.className()), member.method()), member.id(), mark, runtime);
            case Value.Getter getter -> {
                var emitted = (FillEmitter.Result.Emitted) FillEmitter.emit(fills.row(), Optional.empty(),
                    runtime.fill(), fills.builds());
                emitted.statements().forEach(method::addStatement);
                answer(method, CodeBlock.of("(($T) source$L).$L($L)", SessionIdentityRows.classOf(getter.className()),
                    mark, getter.method(), CodeBlock.join(emitted.arguments(), ", ")), getter.id(), mark, runtime);
                method.addException(Exception.class);
                helpers = emitted.helpers();
            }
            case Value.SlotId slot -> answer(method, CodeBlock.of("$L.get($T.field($T.name($S)))", record, DSL, DSL,
                slot.name()), Optional.of(slot.id()), mark, runtime);
            case Value.Errors _ -> method.addStatement("return $L", errors("source", mark, runtime));
            case Value held -> method.addStatement("return $L", value(held, first, record, runtime));
        }
        var methods = new ArrayList<MethodSpec>();
        methods.add(method.build());
        methods.addAll(helpers);
        return methods;
    }

    /** The errors {@code outcome}, a local, holds, null where it is a success or what is held is no outcome. */
    private static CodeBlock errors(String outcome, String mark, Runtime runtime) {
        return CodeBlock.of("$L instanceof $T.ErrorList<?> errorList$L ? errorList$L.errors() : null", outcome,
            runtime.outcome(), mark, mark);
    }

    /** Answers {@code read}, as it is or encoded as {@code id} says, a null key answering null. */
    private static void answer(MethodSpec.Builder method, CodeBlock read, Optional<Key> id, String mark,
                               Runtime runtime) {
        if (id.isEmpty()) {
            method.addStatement("return $L", read);
            return;
        }
        var key = id.get();
        var encoded = CodeBlock.of("key$L == null ? null : $T.$L(($T) key$L)", mark, runtime.nodeIdEncoder(),
            key.helper(), CatalogRefs.decodeBindingType(key.type()), mark);
        if (!key.list()) {
            method.addStatement("$T key$L = $L", Object.class, mark, read).addStatement("return $L", encoded);
            return;
        }
        var string = ClassName.get(String.class);
        // An array is gone through as the array it is declared, a primitive's among them.
        method.addStatement("$L keys$L = $L", key.array() ? CodeBlock.of("var") : CodeBlock.of("$T", Object.class), mark, read)
            .addStatement("if (keys$L == null) return null", mark)
            .addStatement("var ids$L = new $T()", mark,
                ParameterizedTypeName.get(ClassName.get(ArrayList.class), string))
            .beginControlFlow("for ($T key$L : $L)", Object.class, mark, key.array() ? CodeBlock.of("keys$L", mark)
                : CodeBlock.of("($T) keys$L", ParameterizedTypeName.get(ClassName.get(Iterable.class),
                    WildcardTypeName.subtypeOf(Object.class)), mark))
            .addStatement("ids$L.add($L)", mark, encoded)
            .endControlFlow()
            .addStatement("return ids$L", mark);
    }

    /** The method {@code name} encoding the node id of each record a producer handed over. */
    private static MethodSpec handedId(String name, boolean nonNullList, Value.HandedId handed, Runtime runtime) {
        var element = ClassName.get(String.class);
        TypeName type = handed.list() ? ParameterizedTypeName.get(LIST, element) : element;
        var encode = id(handed.id(), CodeBlock.of("record"), runtime);
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(RESULT, type))
            .addParameter(ENV, "env")
            .addStatement("$T<$T> records = $L(env.getSource())", LIST, RECORD, HANDED)
            .beginControlFlow("if (records == null)")
            .addStatement("return $L", result(type, nonNullList ? CodeBlock.of("$T.of()", LIST) : CodeBlock.of("null")))
            .endControlFlow()
            .beginControlFlow("try");
        if (handed.list()) {
            // A null record answers null in its place.
            method.addStatement("$T value = new $T<>(records.size())", type, ArrayList.class)
                .addStatement("for ($T record : records) value.add(record == null ? null : $L)", RECORD, encode);
        } else {
            method.addStatement("$T value = null", type)
                .beginControlFlow("if (!records.isEmpty() && records.get(0) != null)")
                .addStatement("$T record = records.get(0)", RECORD)
                .addStatement("value = $L", encode)
                .endControlFlow();
        }
        return method.addStatement("return $L", result(type, CodeBlock.of("value")))
            .nextControlFlow("catch ($T thrown)", Exception.class)
            .addStatement("return $T.surfaceClientErrorOrRedact(thrown, env)", runtime.errorRouter())
            .endControlFlow()
            .build();
    }

    /** {@code DataFetcherResult.<T>newResult().data(value).build()}. */
    private static CodeBlock result(TypeName type, CodeBlock value) {
        return CodeBlock.of("$T.<$T>newResult().data($L).build()", RESULT, type, value);
    }

    /**
     * {@code handed$(source)}: the records a producer handed over, in their order, or null where it handed
     * none: an outcome's error arm or a success of nothing.
     */
    public static MethodSpec handedHelper(ClassName outcome) {
        return MethodSpec.methodBuilder(HANDED)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, RECORD))
            .addParameter(Object.class, "source")
            .beginControlFlow("if (source instanceof $T<?> outcome)", outcome)
            .addStatement("if (!(outcome instanceof $T.Success<?> success)) return null", outcome)
            .addStatement("source = success.value()")
            .endControlFlow()
            .addStatement("if (source == null) return null")
            .addStatement("if (source instanceof $T record) return $T.of(record)", RECORD, LIST)
            .addStatement("$T<$T> records = new $T<>()", LIST, RECORD, ArrayList.class)
            .addStatement("for ($T element : ($T<?>) source) records.add(($T) element)", Object.class, Iterable.class,
                RECORD)
            .addStatement("return records")
            .build();
    }

    /** The id {@code id} packs from {@code record}. */
    private static CodeBlock id(Value.Id id, CodeBlock record, Runtime runtime) {
        return CodeBlock.of("$T.$L($L)", runtime.nodeIdEncoder(), id.helper(), CodeBlock.join(id.columns().stream()
            .map(column -> get(record, id.tablesClass(), id.tableField(), column)).toList(), ", "));
    }

    /** What {@code value} is of the record {@code record}, or what is held itself. */
    private static CodeBlock value(Value value, Occurrence of, CodeBlock record, Runtime runtime) {
        return switch (value) {
            case Value.Itself _ -> CodeBlock.of("source");
            case Value.Column column -> answered(get(record, column.tablesClass(), column.tableField(), column.column()),
                column.answer(), of, runtime);
            case Value.Slot slot -> answered(CodeBlock.of("$L.get($T.field($T.name($S)))", record, DSL, DSL, slot.name()),
                slot.answer(), of, runtime);
            case Value.Id id -> id(id, record, runtime);
            case Value.Selected selected -> answered(CodeBlock.of(
                "$L.get($T.field($T.name($S + $T.rkPath(env) + env.getField().getResultKey())))", record, DSL, DSL,
                selected.prefix(), runtime.nestingCoordinates()),
                selected.answer(), of, runtime);
            case Value.Member _, Value.Getter _, Value.SlotId _, Value.Nested _, Value.HandedId _, Value.Errors _ ->
                throw new IllegalStateException("Graphitron generator bug (held read): " + of.coordinate() + " reads "
                    + value + " as no record's");
        };
    }

    /** {@code read} answered as {@code answer} says. */
    private static CodeBlock answered(CodeBlock read, Answer answer, Occurrence of, Runtime runtime) {
        return switch (answer) {
            case Answer.Direct _ -> read;
            case Answer.DatabaseLiteral _ -> CodeBlock.of("$T.literal($L)", runtime.columnValues(), read);
            case Answer.KnownName known -> runtime.knownName().of(known.enumType(), read,
                of.typeName() + "." + of.fieldName());
        };
    }

    /** The value of one column of {@code record}. */
    private static CodeBlock get(CodeBlock record, String tablesClass, String tableField, String column) {
        return CodeBlock.of("$L.get($T.$L.$L)", record, CatalogRefs.className(tablesClass), tableField, column);
    }
}
