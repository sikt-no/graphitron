package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Emits a service call's body from one row of {@link CallQuery} and the call's fills: the method the
 * frame calls, which fills the parameters, calls the method on its class or on an object made for
 * it, and hands the answer back as the frame takes it.
 *
 * <pre>{@code
 * static Map<Record1<Integer>, String> titleUppercase(Set<Record1<Integer>> frameKeys,
 *         DataFetchingEnvironment env, DSLContext dsl) throws Exception {
 *     List<Record1<Integer>> ordered = new ArrayList<>(frameKeys);
 *     List<Row1<Integer>> converted = ordered.stream().map(k -> k.valuesRow()).toList();
 *     Set<Row1<Integer>> keys = new LinkedHashSet<>(converted);
 *     Map<Row1<Integer>, String> answered = FilmService.titleLowercase(keys, dsl);
 *     Map<Record1<Integer>, String> out = new HashMap<>();
 *     for (int i = 0; i < ordered.size(); i++) {
 *         out.put(ordered.get(i), answered == null ? null : answered.get(converted.get(i)));
 *     }
 *     return out;
 * }
 * }</pre>
 *
 * <p>At a root the body answers what the method answers. Under an object the frame hands over the
 * batch's keys as records of the parent's key, and the method may take them so, as the key's rows, as
 * records of the parent's table, in a set or in a list in the batch's order; it answers a map from
 * the keys it was handed, or a list in their order, and the body reads each parent's value back off
 * it by its own key. The body throws what the method throws; the frame routes it.
 *
 * <p>Where the call hands back records of the table its target binds, the body lifts them: the
 * records go to the producer's lift, {@link LiftEmitter#lift}, which reads the target's rows for
 * them, and the body answers those rows. Under an object every parent's records are gathered in the
 * batch's order first, so one statement lifts the whole batch. Records handed back in an
 * {@code Iterable} that is no list, a set or a plain iterable, are copied into a list once before
 * the lift, which reads them by position; a value the call hands back unlifted reaches graphql-java
 * as it is, which reads any {@code Iterable} for a list field.
 */
public final class CallEmitter {

    private CallEmitter() {}

    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName COLLECTION = ClassName.get("java.util", "Collection");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName STREAM_SUPPORT = ClassName.get("java.util.stream", "StreamSupport");

    /**
     * The batch's keys as the frame hands them over: the record type of the parent's key, and the
     * parent's table as the generated code names it, which a method taking the table's records reads
     * the keys into.
     */
    public record FrameKey(TypeName keyType, ClassName tablesClass, String tableField) {}

    /**
     * The producer's lift: the class and name of the method {@link LiftEmitter#lift} rendered for
     * it, and whether it lifts a list of records, per parent under an object, or one.
     */
    public record Lift(ClassName host, String method, boolean list) {}

    /**
     * The polymorphic lift of a call whose records may be rows of several members' tables: whether
     * it answers a list or one record, and per member the record class telling its records apart and
     * the method {@link LiftEmitter#lift} rendered for it, with the member's type name.
     */
    public record Polymorphic(boolean list, List<Member> members) {
        public Polymorphic {
            members = List.copyOf(members);
        }

        /** One member: the record class its records are, and the class and name of its lift. */
        public record Member(String typeName, ClassName recordClass, ClassName host, String method) {}
    }

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");

    /**
     * What the emitter makes of a call: its body and the helpers its fills need. A call it cannot
     * make a body for throws, naming why: the store refuses every such call, so meeting one is a
     * generator bug.
     */
    public sealed interface Result {
        record Emitted(MethodSpec body, List<MethodSpec> helpers, List<FieldSpec> constants)
                implements Result {
            public Emitted {
                helpers = List.copyOf(helpers);
                constants = List.copyOf(constants);
            }

            /** A body that names no constants. */
            public Emitted(MethodSpec body, List<MethodSpec> helpers) {
                this(body, helpers, List.of());
            }
        }
    }

    /**
     * The body of {@code call}, named {@code name}, its parameters filled by {@code fills} as
     * {@code builds} says; {@code frameKey} is present under an object, {@code lift} where the
     * call's records are lifted onto its target's table.
     */
    public static Result body(CallQuery.Row call, FillQuery.Row fills, Map<Integer, BuildQuery.Result> builds,
                              FillEmitter.Runtime runtime, String name, Optional<FrameKey> frameKey,
                              Optional<Lift> lift) {
        return body(call, fills, builds, runtime, name, frameKey, lift, Optional.empty());
    }

    /**
     * {@link #body}, where {@code polymorphic} is present at a root call whose records may be rows of
     * several members' tables: each record is lifted onto its own table's row, told apart by its
     * class, and the rows come back in the call's order, a record no member's class matches or whose
     * row is gone left out of a list.
     */
    public static Result body(CallQuery.Row call, FillQuery.Row fills, Map<Integer, BuildQuery.Result> builds,
                              FillEmitter.Runtime runtime, String name, Optional<FrameKey> frameKey,
                              Optional<Lift> lift, Optional<Polymorphic> polymorphic) {
        return body(call, fills, builds, runtime, name, frameKey, lift, polymorphic, Optional.empty());
    }

    /**
     * {@link #body}, where {@code validation} is present when the call's outcome claims validation:
     * the values its fills built into classes are validated before the call, a violation answering
     * the outcome's errors in place of calling it, and the body answers the outcome itself, the
     * call's value as its success. Only a root call validates, once per fetch on its own arguments,
     * never a batch.
     */
    public static Result body(CallQuery.Row call, FillQuery.Row fills, Map<Integer, BuildQuery.Result> builds,
                              FillEmitter.Runtime runtime, String name, Optional<FrameKey> frameKey,
                              Optional<Lift> lift, Optional<Polymorphic> polymorphic,
                              Optional<ValidationEmitter.Runtime> validation) {
        return body(call, fills, builds, runtime, name, frameKey, lift, polymorphic, validation, Optional.empty());
    }

    /**
     * {@link #body}, where {@code commits} is present for a root call that is a mutation field's write
     * in graphitron's transaction: the call's answer is committed as soon as the call returns
     * ({@link OwnedScope#committedCall}), before the body lifts or hands back anything read off it.
     * {@code commits} is the emitted connection carrier.
     */
    public static Result body(CallQuery.Row call, FillQuery.Row fills, Map<Integer, BuildQuery.Result> builds,
                              FillEmitter.Runtime runtime, String name, Optional<FrameKey> frameKey,
                              Optional<Lift> lift, Optional<Polymorphic> polymorphic,
                              Optional<ValidationEmitter.Runtime> validation, Optional<ClassName> commits) {
        if (commits.isPresent() && frameKey.isPresent()) {
            throw new IllegalStateException(call.coordinate() + " commits a write, which only a root call does");
        }
        if (polymorphic.isPresent() && (frameKey.isPresent() || lift.isPresent())) {
            throw new IllegalStateException(call.coordinate() + " lifts polymorphically, which only a root call does");
        }
        if (validation.isPresent() && (frameKey.isPresent() || polymorphic.isPresent())) {
            throw new IllegalStateException(call.coordinate() + " validates, which only a root call lifting at most"
                + " onto one table does");
        }
        var answer = SessionIdentityRows.typeOf(call.resultType());
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addException(Exception.class);
        Optional<TypeName> sourceType = call.source().map(s -> SessionIdentityRows.typeOf(s.parameterType()));
        Batch batch = null;
        if (frameKey.isPresent()) {
            if (sourceType.isEmpty()) {
                throw new IllegalStateException(call.coordinate() + " runs under an object and takes no keys");
            }
            var planned = batch(frameKey.get(), sourceType.get(), answer, call.coordinate());
            if (planned instanceof String reason) {
                throw new IllegalStateException(reason);
            }
            batch = (Batch) planned;
            method.addParameter(ParameterizedTypeName.get(SET, frameKey.get().keyType()), "frameKeys");
        }
        method.addParameter(ENV, "env").addParameter(DSL_CONTEXT, "dsl");
        var emitted = (FillEmitter.Result.Emitted) FillEmitter.emit(fills, sourceType, runtime, builds);
        if (batch != null) {
            batch.declareKeys(method, frameKey.get());
        }
        emitted.statements().forEach(method::addStatement);
        var constants = new ArrayList<FieldSpec>();
        if (validation.isPresent()) {
            var pass = ValidationEmitter.pass(emitted.built(), name, validation.get());
            method.addCode(pass.statements());
            constants.addAll(pass.constants());
        }
        var target = target(call, method);
        var called = CodeBlock.of("$L.$L($L)", target, call.methodName(), CodeBlock.join(emitted.arguments(), ", "));
        var invocation = commits.map(carrier -> OwnedScope.committedCall(carrier, called)).orElse(called);
        if (validation.isPresent()) {
            var outcome = validation.get().outcome();
            if (lift.isEmpty()) {
                method.returns(ParameterizedTypeName.get(outcome, answer.box()))
                    .addStatement("return new $T.Success<>($L)", outcome, invocation);
            } else {
                method.addStatement("$T answered = $L", answer, invocation);
                liftTail(method, answer, lift.get(), Optional.of(outcome));
            }
            return new Result.Emitted(method.build(), emitted.helpers(), constants);
        }
        if (polymorphic.isPresent()) {
            method.addStatement("$T answered = $L", answer, invocation);
            liftPolymorphic(method, answer, polymorphic.get());
        } else if (batch == null && lift.isEmpty()) {
            method.returns(answer).addStatement("return $L", invocation);
        } else if (batch == null) {
            method.addStatement("$T answered = $L", answer, invocation);
            liftTail(method, answer, lift.get(), Optional.empty());
        } else if (lift.isEmpty()) {
            batch.readBack(method, frameKey.get(), answer, invocation);
        } else {
            batch.liftBack(method, frameKey.get(), answer, invocation, lift.get());
        }
        return new Result.Emitted(method.build(), emitted.helpers());
    }

    /**
     * The lift of what a root call answered, held in the local {@code answered}: the rows lifted, as the
     * outcome's success where {@code outcome} is present, returned.
     */
    private static void liftTail(MethodSpec.Builder method, TypeName answer, Lift lift, Optional<ClassName> outcome) {
        var lifted = lifted(lift);
        method.returns(outcome.<TypeName>map(o -> ParameterizedTypeName.get(o, lifted)).orElse(lifted));
        CodeBlock rows;
        if (lift.list()) {
            // A record the call handed back as null, or whose row is gone, leaves the list, as the
            // classified emitters leave it.
            rows = CodeBlock.of("$T.$L(env, dsl, $L).stream().filter($T::nonNull).toList()", lift.host(),
                lift.method(), asList(answer, CodeBlock.of("answered")), ClassName.get("java.util", "Objects"));
        } else {
            rows = CodeBlock.of("$T.$L(env, dsl, answered)", lift.host(), lift.method());
        }
        if (outcome.isPresent()) {
            method.addStatement("return new $T.Success<>($L)", outcome.get(), rows);
        } else {
            method.addStatement("return $L", rows);
        }
    }

    /**
     * The lifting body of a root call whose answer {@code acquire} produces, run as its own method
     * {@code name(DataFetchingEnvironment env, DSLContext dsl)}: where a mutation field's call and its
     * {@code @outbox} messages commit in one transaction around a body answering the call alone, this
     * lifts what it answered once that has committed. Where {@code outcome} is present the answer is
     * the outcome of a validating call, its errors handed on as they are and its success's value lifted.
     *
     * @param answer  the call's answer, the success's value type where {@code outcome} is present
     * @param acquire the expression over {@code env} and {@code dsl} producing the answer, or the outcome
     */
    public static MethodSpec liftAnswered(String name, CodeBlock acquire, TypeName answer, Optional<Lift> lift,
                                          Optional<Polymorphic> polymorphic, Optional<ClassName> outcome) {
        if (lift.isPresent() == polymorphic.isPresent()) {
            throw new IllegalArgumentException(name + " lifts either onto one table or polymorphically");
        }
        if (polymorphic.isPresent() && outcome.isPresent()) {
            throw new IllegalArgumentException(name + " validates, which only a call lifting onto one table does");
        }
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addException(Exception.class)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl");
        if (outcome.isPresent()) {
            var o = outcome.get();
            var boxed = answer.box();
            method.addStatement("$T answering = $L", ParameterizedTypeName.get(o, boxed), acquire)
                .beginControlFlow("if (!(answering instanceof $T<$T> success))", o.nestedClass("Success"), boxed)
                .addComment("Refused: the errors stand as the call's outcome answered them.")
                .addStatement("return new $T.ErrorList<>((($T<$T>) answering).errors())", o, o.nestedClass("ErrorList"),
                    boxed)
                .endControlFlow()
                .addStatement("$T answered = success.value()", answer);
            liftTail(method, answer, lift.orElseThrow(), outcome);
        } else {
            method.addStatement("$T answered = $L", answer, acquire);
            if (polymorphic.isPresent()) {
                liftPolymorphic(method, answer, polymorphic.get());
            } else {
                liftTail(method, answer, lift.get(), Optional.empty());
            }
        }
        return method.build();
    }

    /**
     * The polymorphic read-back: the call's records in its order, each placed by its class into its
     * member's batch with its position, every member's batch lifted in one call, and each row put
     * back at its record's position. Reads the call's answer off the local {@code answered}.
     */
    private static void liftPolymorphic(MethodSpec.Builder method, TypeName answer, Polymorphic polymorphic) {
        var recordList = ParameterizedTypeName.get(LIST, RECORD);
        var arrayList = ClassName.get("java.util", "ArrayList");
        if (polymorphic.list() && isCollection(answer)) {
            method.addStatement("$T records = answered == null ? $T.of() : new $T<>(answered)", recordList, LIST, arrayList);
        } else if (polymorphic.list()) {
            // An Iterable that is no collection is copied element by element, in its order.
            method.addStatement("$T records = new $T<>()", recordList, arrayList)
                .addStatement("if (answered != null) answered.forEach(records::add)");
        } else {
            method.addStatement("$T records = answered == null ? $T.of() : $T.of(answered)", recordList, LIST, LIST);
        }
        method.addStatement("$T[] placed = new $T[records.size()]", RECORD, RECORD);
        var members = polymorphic.members();
        for (int m = 0; m < members.size(); m++) {
            method.addStatement("$T in$L = new $T<>()", recordList, m, arrayList)
                .addStatement("$T at$L = new $T<>()", ParameterizedTypeName.get(LIST, ClassName.get(Integer.class)), m,
                    arrayList);
        }
        method.beginControlFlow("for (int i = 0; i < records.size(); i++)")
            .addStatement("$T rec = records.get(i)", RECORD);
        for (int m = 0; m < members.size(); m++) {
            if (m == 0) {
                method.beginControlFlow("if (rec instanceof $T)", members.get(m).recordClass());
            } else {
                method.nextControlFlow("else if (rec instanceof $T)", members.get(m).recordClass());
            }
            method.addStatement("in$L.add(rec)", m).addStatement("at$L.add(i)", m);
        }
        if (!members.isEmpty()) {
            method.endControlFlow();
        }
        method.endControlFlow();
        for (int m = 0; m < members.size(); m++) {
            var member = members.get(m);
            method.addStatement("$T rows$L = $T.$L(env, dsl, in$L)", recordList, m, member.host(), member.method(), m)
                .beginControlFlow("for (int j = 0; j < rows$L.size(); j++)", m)
                .addStatement("placed[at$L.get(j)] = rows$L.get(j)", m, m)
                .endControlFlow();
        }
        if (polymorphic.list()) {
            method.returns(recordList)
                .addStatement("return $T.stream(placed).filter($T::nonNull).toList()",
                    ClassName.get("java.util", "Arrays"), ClassName.get("java.util", "Objects"));
        } else {
            method.returns(RECORD).addStatement("return placed.length == 0 ? null : placed[0]");
        }
    }

    /** What a lift answers for one record, or for one list of them: a row, or a list of rows. */
    private static TypeName lifted(Lift lift) {
        return lift.list() ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;
    }

    /** Whether {@code type} is a list already, a jOOQ {@code Result} being one. */
    private static boolean isList(TypeName type) {
        return type instanceof ParameterizedTypeName p && (LIST.equals(p.rawType()) || RESULT.equals(p.rawType()));
    }

    /** Whether {@code type} is a collection, which a list is copied from directly. */
    private static boolean isCollection(TypeName type) {
        return isList(type) || type instanceof ParameterizedTypeName p
            && (SET.equals(p.rawType()) || COLLECTION.equals(p.rawType()));
    }

    /** The list type {@code type}'s elements are copied into, or {@code type} itself where it is a list. */
    private static TypeName asList(TypeName type) {
        return isList(type) ? type
            : ParameterizedTypeName.get(LIST, ((ParameterizedTypeName) type).typeArguments().getFirst());
    }

    /**
     * {@code value}, of the many-delivering {@code type}, as the list a lift reads by position: itself
     * where it is a list, else its elements copied once in its order. A null stays null.
     */
    private static CodeBlock asList(TypeName type, CodeBlock value) {
        return isList(type) ? value
            : CodeBlock.of("$L == null ? null : $T.stream($L.spliterator(), false).toList()", value,
                STREAM_SUPPORT, value);
    }

    /** The class a static method is called on, or the object an instance method runs on, made here. */
    private static CodeBlock target(CallQuery.Row call, MethodSpec.Builder method) {
        var holder = SessionIdentityRows.classOf(call.className());
        if (call.isStatic()) {
            return CodeBlock.of("$T", holder);
        }
        method.addStatement(call.holderTakesDsl() ? "$T holder = new $T(dsl)" : "$T holder = new $T()", holder, holder);
        return CodeBlock.of("holder");
    }

    /**
     * How a batch's keys are handed to a parameter: the collection it takes them in, the element each
     * frame key, a record of the parent's key, is converted to, and the conversion. One rule for every
     * call taking a batch's keys, a child {@code @service}'s and a {@code @condition}'s parameter bound
     * to {@code $parentKeys}.
     */
    record KeyShape(ClassName collection, TypeName element, CodeBlock conversion) {

        /**
         * The shape a parameter declared {@code source} takes the keys in, or why there is none: a Set,
         * a List or a Collection of the key's records, of its rows or of the parent table's records,
         * or a jOOQ {@code Result} of the last.
         */
        static Object of(FrameKey frame, TypeName source, String coordinate) {
            if (!(source instanceof ParameterizedTypeName taken)
                || !(SET.equals(taken.rawType()) || LIST.equals(taken.rawType())
                    || COLLECTION.equals(taken.rawType()) || RESULT.equals(taken.rawType()))) {
                return coordinate + " takes its keys as " + source + ", in no container delivering many";
            }
            var element = taken.typeArguments().getFirst();
            CodeBlock conversion;
            if (element.equals(frame.keyType())) {
                conversion = CodeBlock.of("k");
            } else if (element instanceof ParameterizedTypeName row && row.rawType().packageName().equals("org.jooq")
                && row.rawType().simpleName().startsWith("Row")) {
                conversion = CodeBlock.of("k.valuesRow()");
            } else {
                conversion = CodeBlock.of("k.into($T.$L)", frame.tablesClass(), frame.tableField());
            }
            if (RESULT.equals(taken.rawType()) && !conversion.toString().startsWith("k.into(")) {
                return coordinate + " takes its keys as " + source + ", a Result of something other than the"
                    + " parent's table records";
            }
            return new KeyShape(taken.rawType(), element, conversion);
        }

        /**
         * Declares {@code ordered}, the frame keys {@code frameKeys} names in the batch's order,
         * {@code converted}, each converted to the element, and {@code keys}, the collection the
         * parameter takes. A {@code Result} is made by {@code dsl}, which the method has in scope.
         */
        void declare(MethodSpec.Builder method, FrameKey frame, CodeBlock frameKeys) {
            method.addStatement("$T ordered = new $T<>($L)",
                ParameterizedTypeName.get(LIST, frame.keyType()), ClassName.get("java.util", "ArrayList"), frameKeys);
            method.addStatement("$T converted = ordered.stream().map(k -> $L).toList()",
                ParameterizedTypeName.get(LIST, element), conversion);
            var keysType = ParameterizedTypeName.get(collection, element);
            if (SET.equals(collection)) {
                method.addStatement("$T keys = new $T<>(converted)", keysType, ClassName.get("java.util", "LinkedHashSet"));
            } else if (RESULT.equals(collection)) {
                method.addStatement("$T keys = dsl.newResult($T.$L)", keysType, frame.tablesClass(), frame.tableField())
                    .addStatement("keys.addAll(converted)");
            } else {
                method.addStatement("$T keys = converted", keysType);
            }
        }
    }

    /**
     * How a batch goes in and comes back: the collection the method takes the keys in, the element
     * each frame key is converted to, and whether the answer is a map by key or a list by position.
     */
    private record Batch(KeyShape keys, boolean byKey, TypeName value) {

        void declareKeys(MethodSpec.Builder method, FrameKey frame) {
            keys.declare(method, frame, CodeBlock.of("frameKeys"));
        }

        void readBack(MethodSpec.Builder method, FrameKey frame, TypeName answer, CodeBlock invocation) {
            var out = ParameterizedTypeName.get(MAP, frame.keyType(), value);
            method.returns(out)
                .addStatement("$T answered = $L", answer, invocation)
                .addStatement("$T out = new $T<>()", out, ClassName.get("java.util", "HashMap"))
                .beginControlFlow("for (int i = 0; i < ordered.size(); i++)");
            if (byKey) {
                method.addStatement("out.put(ordered.get(i), answered == null ? null : answered.get(converted.get(i)))");
            } else {
                method.addStatement("out.put(ordered.get(i), answered == null || i >= answered.size() ? null : answered.get(i))");
            }
            method.endControlFlow().addStatement("return out");
        }

        /**
         * As {@link #readBack}, but every parent's records are gathered in the batch's order and
         * lifted in one call before each parent's rows are handed back under its key.
         */
        void liftBack(MethodSpec.Builder method, FrameKey frame, TypeName answer, CodeBlock invocation, Lift lift) {
            var row = lifted(lift);
            var out = ParameterizedTypeName.get(MAP, frame.keyType(), row);
            TypeName held = lift.list() ? asList(value) : value;
            method.returns(out)
                .addStatement("$T answered = $L", answer, invocation)
                .addStatement("$T inOrder = new $T<>(ordered.size())", ParameterizedTypeName.get(LIST, held),
                    ClassName.get("java.util", "ArrayList"))
                .beginControlFlow("for (int i = 0; i < ordered.size(); i++)");
            var each = byKey
                ? CodeBlock.of("answered == null ? null : answered.get(converted.get(i))")
                : CodeBlock.of("answered == null || i >= answered.size() ? null : answered.get(i)");
            if (held.equals(value)) {
                method.addStatement("inOrder.add($L)", each);
            } else {
                method.addStatement("$T each = $L", value, each)
                    .addStatement("inOrder.add($L)", asList(value, CodeBlock.of("each")));
            }
            method.endControlFlow()
                .addStatement("$T rows = $T.$L(env, dsl, inOrder)", ParameterizedTypeName.get(LIST, row), lift.host(),
                    lift.method())
                .addStatement("$T out = new $T<>()", out, ClassName.get("java.util", "HashMap"))
                .beginControlFlow("for (int i = 0; i < ordered.size(); i++)")
                .addStatement("out.put(ordered.get(i), rows.get(i))")
                .endControlFlow()
                .addStatement("return out");
        }
    }

    /**
     * The batch for a method taking {@code source} and answering {@code answer}, or why there is none: its
     * keys in a Set, a List or a Collection, or a jOOQ {@code Result} of the parent's table records,
     * and its answer a Map by key or a List, a jOOQ {@code Result} included, in the keys' order.
     */
    private static Object batch(FrameKey frame, TypeName source, TypeName answer, String coordinate) {
        var planned = KeyShape.of(frame, source, coordinate);
        if (!(planned instanceof KeyShape keys)) {
            return planned;
        }
        var taken = (ParameterizedTypeName) source;
        if (!(answer instanceof ParameterizedTypeName answered)) {
            return coordinate + " answers " + answer + ", neither a Map by key nor a List in the keys' order";
        }
        if (MAP.equals(answered.rawType())) {
            return new Batch(keys, true, answered.typeArguments().get(1));
        }
        if ((LIST.equals(answered.rawType()) || RESULT.equals(answered.rawType())) && SET.equals(taken.rawType())) {
            return coordinate + " answers " + answer + " in order, but takes its keys as " + source
                + ", which has none";
        }
        if (LIST.equals(answered.rawType()) || RESULT.equals(answered.rawType())) {
            return new Batch(keys, false, answered.typeArguments().getFirst());
        }
        return coordinate + " answers " + answer + ", neither a Map by key nor a List in the keys' order";
    }
}
