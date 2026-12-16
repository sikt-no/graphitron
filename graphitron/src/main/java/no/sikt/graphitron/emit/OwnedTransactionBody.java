package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Renders the body of the transaction graphitron owns around a write, from the store's
 * {@link OutboxQuery.FieldOutbox} for the field, inside the transaction {@link OwnedScope#committedWrite}
 * opens and commits as soon as the write is done: the begin companion the field's
 * {@link OutboxQuery.Begin} states to run before the write, the write itself, the success companion reading what was written, and the return of what was
 * written. The write is handed in by the
 * caller, which keeps rendering its statements; this emitter owns what surrounds them.
 *
 * <p>The body makes one decision from the store: whether the field has a companion
 * ({@link #hasCompanion}). Where it has none, a write that is an {@link Expression} is the lambda's
 * expression and a write that takes {@link Statements} is followed by the return of the value they
 * left. Where it has one, the lambda is a block: the begin companion first, once per call, then the
 * write, then the success companion with what was written, then its return. A DML write, a routine
 * write and a service write in graphitron's transaction take their begin message from the same
 * place, once per call however many rows the write takes, whether or not the field carries an
 * {@code @outbox}.
 *
 * <p>The body names the local the written value is held in, {@link #WRITTEN}, and a
 * {@link Statements} write is rendered into that name. The companions the body renders come back as
 * a value ({@link Emitted}); the caller adds them to its class.
 */
public final class OwnedTransactionBody {

    private OwnedTransactionBody() {}

    /** The local the body declares for what the write produced. */
    public static final String WRITTEN = "written";

    /**
     * What the write produced, as the success companion reads it.
     *
     * @param type            the written value's type, the type of the {@link #WRITTEN} local
     * @param list            whether a DML write captured many rows
     * @param capturedColumns the written table's columns a DML write captured, by generated name: the
     *                        key its success companion reads the written rows back by; empty for a
     *                        service write
     * @param outcome         where the written value is an outcome, the success the companion reads
     *                        its value from; a refusal writes no success message
     */
    public record Written(TypeName type, boolean list, List<String> capturedColumns, Optional<Outcome> outcome) {
        public Written {
            Objects.requireNonNull(type, "type");
            capturedColumns = List.copyOf(capturedColumns);
            Objects.requireNonNull(outcome, "outcome");
        }

        /** The rows a DML write captured: {@code type} holds them, keyed by {@code capturedColumns}. */
        public static Written rows(TypeName type, boolean list, List<String> capturedColumns) {
            return new Written(type, list, capturedColumns, Optional.empty());
        }

        /** What a service's call answered, read whole by its success companion. */
        public static Written answer(TypeName type) {
            return new Written(type, false, List.of(), Optional.empty());
        }

        /**
         * What a service's call answered as an outcome: {@code success} is the outcome's success
         * record, and its {@code value()} of type {@code value} is what the success companion reads.
         */
        public static Written outcome(TypeName type, ClassName success, TypeName value) {
            return new Written(type, false, List.of(), Optional.of(new Outcome(success, value)));
        }

        /** The type the success companion takes the written value as. */
        TypeName companionType() {
            return outcome.map(Outcome::value).orElse(type);
        }
    }

    /**
     * An outcome's success record, {@code Success<V>}, and the type {@code V} of its {@code value()}.
     */
    public record Outcome(ClassName success, TypeName value) {
        public Outcome {
            Objects.requireNonNull(success, "success");
            Objects.requireNonNull(value, "value");
        }
    }

    /** The write the caller hands in, typed by what the body does with it. */
    public sealed interface Write permits Expression, Statements {
        /** What the write produced. */
        Written written();
    }

    /**
     * A write that is one expression on {@code tx}, evaluating to the written value: the lambda's
     * expression where the field has no companion, the {@link #WRITTEN} local's initializer where it
     * has one.
     */
    public record Expression(CodeBlock expression, Written written) implements Write {
        public Expression {
            Objects.requireNonNull(expression, "expression");
            Objects.requireNonNull(written, "written");
        }
    }

    /**
     * A write that takes statements: {@code into} renders them given the name of the local they
     * declare and leave the written value in, which the body chooses.
     */
    public record Statements(Function<String, CodeBlock> into, Written written) implements Write {
        public Statements {
            Objects.requireNonNull(into, "into");
            Objects.requireNonNull(written, "written");
        }
    }

    /**
     * The rendered transaction and what it calls.
     *
     * @param transaction    the expression {@link OwnedScope#committedWrite} renders, evaluating to the
     *                       written value once the field's write committed; the caller assigns or returns
     *                       it, with the fetcher's environment in scope as {@code env}
     * @param companions     the companion methods the body calls, for the caller's class
     * @param readsJsonValue whether the companions name {@link OutboxEmitter#JSON_VALUE_HELPER}, which
     *                       the caller's class then declares
     */
    public record Emitted(CodeBlock transaction, List<MethodSpec> companions, boolean readsJsonValue) {
        public Emitted {
            Objects.requireNonNull(transaction, "transaction");
            companions = List.copyOf(companions);
        }
    }

    /**
     * Whether the store states a companion the body calls for the field: a begin message before the
     * write, or success messages after it. A failure message is no companion of the body; it is
     * written after the transaction rolled back.
     */
    public static boolean hasCompanion(OutboxQuery.FieldOutbox outbox) {
        return outbox.hasCompanion();
    }

    /**
     * Renders the transaction opened on the {@code DSLContext} local {@code dsl} around {@code write},
     * with the companions {@code outbox} states.
     *
     * @param outbox        what the store states the written field writes around its write: its
     *                      {@code @outbox} row and its begin message, each empty where it has none
     * @param outputPackage the package the provider and the companions' node-id encoder are under
     * @param runtime       what the companions take from the generated runtime
     */
    public static Emitted render(OutboxQuery.FieldOutbox outbox, Write write, String dsl, String outputPackage,
                                 OutboxEmitter.Runtime runtime) {
        var provider = OwnedScope.provider(outputPackage);
        var written = write.written();
        if (!outbox.hasCompanion()) {
            return switch (write) {
                case Expression e -> new Emitted(OwnedScope.committedWrite(provider, dsl, e.expression()),
                    List.of(), false);
                case Statements s -> new Emitted(OwnedScope.committedWrite(provider, dsl, CodeBlock.builder()
                    .add("{\n").indent()
                    .add(s.into().apply(WRITTEN))
                    .addStatement("return $L", WRITTEN)
                    .unindent().add("}")
                    .build()), List.of(), false);
            };
        }
        var companions = new ArrayList<MethodSpec>();
        var lambda = CodeBlock.builder().add("{\n").indent();
        outbox.begin().ifPresent(begin -> {
            companions.addAll(OutboxEmitter.renderBegin(begin, outputPackage, runtime));
            lambda.add(OutboxEmitter.beginCall(begin, "tx"));
        });
        switch (write) {
            case Expression e -> lambda.add("$T $L = ", written.type(), WRITTEN).add(e.expression()).add(";\n");
            case Statements s -> lambda.add(s.into().apply(WRITTEN));
        }
        var success = outbox.row().filter(r -> !r.successMessages().isEmpty());
        if (success.isPresent()) {
            var r = success.get();
            companions.add(r.producer() instanceof OutboxQuery.Write
                ? OutboxEmitter.render(r, written.list(), written.capturedColumns(), outputPackage, runtime)
                : OutboxEmitter.renderService(r, written.companionType(), outputPackage, runtime));
            var outcome = written.outcome();
            if (outcome.isPresent()) {
                var o = outcome.get();
                lambda.beginControlFlow("if ($L instanceof $T<$T> success)", WRITTEN, o.success(), o.value().box());
                lambda.add(OutboxEmitter.call(r, "tx", "success.value()"));
                lambda.endControlFlow();
            } else {
                lambda.add(OutboxEmitter.call(r, "tx", WRITTEN));
            }
        }
        lambda.addStatement("return $L", WRITTEN).unindent().add("}");
        return new Emitted(OwnedScope.committedWrite(provider, dsl, lambda.build()), companions, !companions.isEmpty());
    }
}
