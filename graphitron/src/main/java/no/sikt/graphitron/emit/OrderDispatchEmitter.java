package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The one dispatch every read of one table's rows picks its order by, at a root, inline in a parent's
 * statement and in a page loaded under a parent alike: an {@code Ordered.Page} local, {@code ordered},
 * which the read orders by ({@code ordered.sortFields()}) or pages through ({@code ordered.page(...)}).
 *
 * <pre>{@code
 * Ordered.Page ordered;
 * if (env.getArgument("order") instanceof Map<?, ?> orderPick) {
 *     SortOrder orderDirection = "DESC".equals(String.valueOf(orderPick.get("direction"))) ? SortOrder.DESC : SortOrder.ASC;
 *     ordered = switch (String.valueOf(orderPick.get("field"))) {
 *         case "TITLE" -> FilmOrders.filmSort$TITLE(film, orderDirection);
 *         default -> throw new IllegalArgumentException(...);
 *     };
 * } else {
 *     ordered = FilmOrders.tableKey(film, SortOrder.ASC);
 * }
 * }</pre>
 *
 * <p>Each value of the sort enum calls its order's method in the direction the client picks, and a read
 * whose argument is left out calls its default's in the direction the store states for it. GraphQL
 * coerces the argument against the enum before the read runs, so a value the switch does not know is a
 * generator bug rather than a client error, and is not read as the default.
 */
public final class OrderDispatchEmitter {

    /** The local the dispatch declares. */
    public static final String ORDERED = "ordered";

    private static final ClassName SORT_ORDER = ClassName.get("org.jooq", "SortOrder");
    private static final ClassName MAP = ClassName.get("java.util", "Map");

    private OrderDispatchEmitter() {}

    /**
     * The statements declaring {@link #ORDERED} for {@code dispatch} over the table expression
     * {@code table}, the client's pick read by {@code argument}, an expression of the argument's value
     * by its name, which {@code argument} is handed.
     */
    public static CodeBlock ordered(OrderDispatchQuery.Dispatch dispatch, String table,
                                    java.util.function.Function<String, CodeBlock> argument, String outputPackage) {
        var page = ClassName.get(outputPackage + ".util", OrderedEmitter.CLASS_NAME, OrderedEmitter.PAGE);
        var code = CodeBlock.builder();
        code.addStatement("$T $L", page, ORDERED);
        var choice = dispatch.choice();
        if (choice != null) {
            code.beginControlFlow("if ($L instanceof $T<?, ?> orderPick)", argument.apply(choice.argument()), MAP);
            code.addStatement("$T orderDirection = $S.equals($T.valueOf(orderPick.get($S))) ? $T.DESC : $T.ASC",
                SORT_ORDER, "DESC", String.class, choice.directionField(), SORT_ORDER, SORT_ORDER);
            code.add("$L = switch ($T.valueOf(orderPick.get($S))) {\n", ORDERED, String.class, choice.sortField())
                .indent();
            for (var order : choice.orders()) {
                code.add("case $S -> $L;\n", order.value(), call(order, table, CodeBlock.of("orderDirection"),
                    outputPackage));
            }
            code.add("default -> throw new $T($S + orderPick.get($S));\n", IllegalStateException.class,
                "Graphitron generator bug: " + dispatch.coordinate() + " is offered no order ", choice.sortField());
            code.unindent().add("};\n");
            code.nextControlFlow("else");
        }
        code.addStatement("$L = $L", ORDERED, call(dispatch.defaultOrder(), table,
            CodeBlock.of("$T.$L", SORT_ORDER, dispatch.defaultDescending() ? "DESC" : "ASC"), outputPackage));
        if (choice != null) {
            code.endControlFlow();
        }
        return code.build();
    }

    /** The call of {@code order}'s method over {@code table}, in the direction {@code dir}. */
    private static CodeBlock call(OrderDispatchQuery.Order order, String table, CodeBlock dir, String outputPackage) {
        return CodeBlock.of("$T.$L($L, $L)", OrderMethodEmitter.className(outputPackage, order.table()),
            OrderMethodEmitter.methodName(order.choice()), table, dir);
    }
}
