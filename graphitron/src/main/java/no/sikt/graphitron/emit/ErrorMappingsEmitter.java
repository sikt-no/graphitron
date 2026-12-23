package no.sikt.graphitron.emit;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Writes the {@code ErrorMappings} class at {@code <outputPackage>.schema.ErrorMappings}, once per
 * run, from {@link ErrorMappingsQuery}'s rows. It is the only code that knows a handler's kind and
 * its place in dispatch order, and it carries that knowledge as data the emitted router walks.
 *
 * <ul>
 *   <li><b>Per {@code @error} type</b>, in the nested {@link #BY_TYPE_HOLDER} holder: one
 *       {@code ErrorRouter.Handlers} per type, its container the type itself, its {@code database}
 *       and {@code generic} arrays each in {@code handlers:} order. Every {@code @error} type of the
 *       graph has one, whether a channel lists it or not.</li>
 *   <li><b>Per outcome type</b>, as top-level constants named by {@link Names#constantName}:
 *       {@code Handlers.of(container, ByType.A, ByType.B)} over its errors field's members in match
 *       order, which per kind is member order, then array order: the order dispatch walks. Every
 *       producer catching into one outcome type catches into the same errors field, so they share
 *       its constant.</li>
 *   <li><b>Per {@code @error}-only union or interface</b>, its type choice
 *       ({@link #typeChoiceMethodName}): the member the dispatch record names for a claimed source,
 *       else the {@code VALIDATION} member for a {@code GraphQLError}.</li>
 * </ul>
 *
 * <p>What the walk refuses about a handler (a {@code GENERIC} one without a class, {@code sqlState}
 * beside {@code code}) stops the run before anything is emitted; a row that breaks one of those rules
 * all the same throws here rather than emitting a table that cannot be what was meant.
 *
 * <p>The two grains are kept in separate namespaces so an outcome type and an {@code @error} type
 * folding to one SCREAMING_SNAKE name cannot emit one field twice.
 */
public final class ErrorMappingsEmitter {

    /** The nested holder carrying one {@code Handlers} per {@code @error} type. */
    public static final String BY_TYPE_HOLDER = "ByType";

    private static final ClassName GRAPHQL_ERROR = ClassName.get("graphql", "GraphQLError");
    private static final ClassName GRAPHQL_CONTEXT = ClassName.get("graphql", "GraphQLContext");

    private ErrorMappingsEmitter() {}

    /**
     * The names the emitted class is written against, which the caller resolves: where the
     * mappings class lives, the router's nested types the tables are built of, and the fold that
     * names a constant from an SDL type name, the one every catch arm also names a table by.
     */
    public record Names(ClassName mappings, ClassName router, ClassName handlers, ClassName mapping,
                        ClassName exceptionMapping, ClassName databaseMapping,
                        UnaryOperator<String> constantName) {
        public Names {
            Objects.requireNonNull(mappings, "mappings");
            Objects.requireNonNull(router, "router");
            Objects.requireNonNull(handlers, "handlers");
            Objects.requireNonNull(mapping, "mapping");
            Objects.requireNonNull(exceptionMapping, "exceptionMapping");
            Objects.requireNonNull(databaseMapping, "databaseMapping");
            Objects.requireNonNull(constantName, "constantName");
        }
    }

    /**
     * The name of the type choice emitted for one {@code @error}-only union or interface:
     * {@code typeOf} and the container's name. The schema's type resolver for the container and an
     * {@code @outbox(on: ERROR)} companion reading the claimed error's type both call it.
     */
    public static String typeChoiceMethodName(String containerName) {
        return "typeOf" + containerName;
    }

    public static List<TypeSpec> generate(ErrorMappingsQuery.Rows rows, Names names) {
        var errorRouter = names.router();
        var handlers = names.handlers();
        for (var channel : rows.channels()) {
            for (var member : channel.members()) {
                if (!rows.errorTypes().containsKey(member)) {
                    throw new IllegalStateException("ErrorMappings: the store's errors field on '"
                        + channel.outcome() + "' holds '" + member + "', which carries no @error"
                        + " application");
                }
            }
        }

        var builder = TypeSpec.classBuilder(names.mappings().simpleName())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("The dispatch tables, as {@link $T} values. {@link $L} holds one per\n"
                + "{@code @error} type; the constants on this class hold one per outcome type, each the\n"
                + "handlers of its errors field's members, concatenated per kind in match order, and the\n"
                + "per-fetcher catch arm passes those to {@link $T#claim}. A database error is offered to a\n"
                + "table's {@code DATABASE} handlers, then to its {@code GENERIC} ones; any other throw to\n"
                + "its {@code GENERIC} handlers only. Every fetcher returning one outcome type shares its\n"
                + "constant. Each {@code typeOf} method answers the member dispatch chose for a source.\n",
                handlers, BY_TYPE_HOLDER, errorRouter)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

        if (!rows.errorTypes().isEmpty()) {
            builder.addType(byTypeHolder(rows, names));
        }

        var byType = ClassName.get("", BY_TYPE_HOLDER);
        for (var channel : rows.channels()) {
            var call = CodeBlock.builder().add("$T.of($S", handlers, channel.container());
            for (var member : channel.members()) {
                call.add(", $T.$L", byType, names.constantName().apply(member));
            }
            builder.addField(FieldSpec.builder(handlers, names.constantName().apply(channel.outcome()),
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer(call.add(")").build())
                .addJavadoc("Dispatch table for fetchers returning {@code $L}: the handlers of {@code $L}'s\n"
                    + "members, per kind in match order.\n", channel.outcome(), channel.container())
                .build());
        }

        for (var container : rows.containers()) {
            builder.addMethod(typeChoice(container, rows, names));
        }
        return List.of(builder.build());
    }

    /**
     * {@code public static String typeOf<Container>(Object src, GraphQLContext context)}: the
     * {@code @error} member an errors-list source resolves to, or {@code null}. A {@code Throwable}
     * resolves to the type of the handler {@code claim} recorded as having claimed it for this
     * container; after that, a {@code GraphQLError} resolves to the member carrying a
     * {@code VALIDATION} handler. The record goes first because a source can be both: one a
     * {@code GENERIC} member claimed resolves to that member, the type dispatch chose.
     */
    private static MethodSpec typeChoice(ErrorMappingsQuery.Container container, ErrorMappingsQuery.Rows rows,
                                         Names names) {
        var errorRouter = names.router();
        var mapping = names.mapping();
        var method = MethodSpec.methodBuilder(typeChoiceMethodName(container.name()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(String.class)
            .addParameter(Object.class, "src")
            .addParameter(GRAPHQL_CONTEXT, "context")
            .addJavadoc("The {@code @error} type of {@code $L} that {@code src}, a source dispatch placed in an\n"
                + "errors list, resolves to, or {@code null}: the type of the handler that claimed it for\n"
                + "{@code $L}, else the {@code VALIDATION} member for a {@code GraphQLError}. The schema's type\n"
                + "resolver for {@code $L} and every {@code @outbox(on: ERROR)} message naming {@code $$error}\n"
                + "ask this, so the two cannot disagree.\n", container.name(), container.name(), container.name());
        method.beginControlFlow("if (src instanceof $T thr)", Throwable.class)
            .addStatement("$T claimed = $T.claimedIn($S, thr, context)", mapping, errorRouter, container.name())
            .beginControlFlow("if (claimed != null)")
            .addStatement("return claimed.errorType()")
            .endControlFlow()
            .endControlFlow();
        for (var member : container.members()) {
            var type = rows.errorTypes().get(member);
            if (type != null && type.validates()) {
                method.addStatement("if (src instanceof $T) return $S", GRAPHQL_ERROR, member);
            }
        }
        return method.addStatement("return null").build();
    }

    private static TypeSpec byTypeHolder(ErrorMappingsQuery.Rows rows, Names names) {
        var handlers = names.handlers();
        var holder = TypeSpec.classBuilder(BY_TYPE_HOLDER)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("One {@code Handlers} per {@code @error} type, keyed on the SDL type name, its container\n"
                + "the type itself. The enclosing class's channel constants concatenate these. Nested\n"
                + "rather than flat because a payload class simple name and an {@code @error} type name can\n"
                + "produce the same SCREAMING_SNAKE identifier.\n")
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        for (var type : rows.errorTypes().values()) {
            holder.addField(FieldSpec.builder(handlers, names.constantName().apply(type.name()),
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer(handlersOf(type, names))
                .addJavadoc("The dispatch handlers declared by {@code @error type $L}.\n", type.name())
                .build());
        }
        return holder.build();
    }

    /**
     * {@code new ErrorRouter.Handlers("T", new Mapping[] {...database}, new Mapping[] {...generic})},
     * each array in {@code handlers:} order. A {@code VALIDATION} handler produces no mapping: the
     * fetcher's validation step puts its {@code GraphQLError}s in the errors list before dispatch.
     */
    private static CodeBlock handlersOf(ErrorMappingsQuery.ErrorType type, Names names) {
        var handlers = names.handlers();
        var mapping = names.mapping();
        var database = CodeBlock.builder();
        var generic = CodeBlock.builder();
        for (var handler : type.handlers()) {
            switch (handler) {
                case ErrorMappingsQuery.DatabaseHandler h -> append(database, databaseMapping(h, names));
                case ErrorMappingsQuery.GenericHandler h -> append(generic, genericMapping(h, names));
                case ErrorMappingsQuery.ValidationHandler ignored -> { }
            }
        }
        return CodeBlock.builder()
            .add("new $T($S,\n", handlers, type.name())
            .indent()
            .add("new $T[] {$L},\n", mapping, database.build())
            .add("new $T[] {$L})", mapping, generic.build())
            .unindent()
            .build();
    }

    private static void append(CodeBlock.Builder array, CodeBlock entry) {
        if (!array.isEmpty()) array.add(",");
        array.add("\n    ").add(entry);
    }

    private static CodeBlock genericMapping(ErrorMappingsQuery.GenericHandler h, Names names) {
        if (h.className() == null) {
            throw new IllegalStateException("ErrorMappings: the GENERIC handler at position " + h.position()
                + " of @error type '" + h.errorType() + "' names no class, which the walk refuses");
        }
        ClassName exceptionClass;
        try {
            exceptionClass = ClassName.bestGuess(h.className());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("ErrorMappings: the GENERIC handler at position " + h.position()
                + " of @error type '" + h.errorType() + "' names '" + h.className()
                + "', which is no class name", e);
        }
        return CodeBlock.of("new $T($S, $T.class, $L, $L)",
            names.exceptionMapping(),
            h.errorType(), exceptionClass, literal(h.matches()), literal(h.description()));
    }

    private static CodeBlock databaseMapping(ErrorMappingsQuery.DatabaseHandler h, Names names) {
        if (h.sqlState() != null && h.code() != null) {
            throw new IllegalStateException("ErrorMappings: the DATABASE handler at position " + h.position()
                + " of @error type '" + h.errorType() + "' carries both sqlState and code, which the walk refuses");
        }
        return CodeBlock.of("new $T($S, $L, $L, $L, $L)",
            names.databaseMapping(),
            h.errorType(), literal(h.sqlState()), literal(h.code()), literal(h.matches()), literal(h.description()));
    }

    /** A Java string literal, or the bare {@code null} keyword. */
    private static CodeBlock literal(String value) {
        return value == null ? CodeBlock.of("null") : CodeBlock.of("$S", value);
    }
}
