package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.OrderMethodQuery.Hop;
import no.sikt.graphitron.emit.OrderMethodQuery.Key;
import no.sikt.graphitron.emit.OrderMethodQuery.Order;
import no.sikt.graphitron.emit.OrderMethodQuery.Pair;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Writes one {@code <Table>Orders} class per table an order is read against, holding one
 * {@code public static} method per order: the order's sort fields over the table passed in, its
 * written keys and then the row-key columns completing it, and beside them each position's cursor
 * column, in an {@link OrderedEmitter} carrier typed by each key's column. An order's fields, path,
 * collation, null placement, direction and tiebreak are written here once, and every reader of the order
 * calls its method.
 *
 * <pre>{@code
 * public static Ordered.Of2<String, Integer> filmSort$TITLE(Film table) {
 *     return new Ordered.Of2<>(table.TITLE.asc(), table.FILM_ID.asc(), table.TITLE, table.FILM_ID);
 * }
 * public static Ordered.Of2<String, Integer> filmSort$TITLE(Film table, SortOrder dir) {
 *     return new Ordered.Of2<>(table.TITLE.sort(dir), table.FILM_ID.sort(dir), table.TITLE, table.FILM_ID);
 * }
 * public static Ordered.Of2<BigDecimal, Integer> filmSort$RATE_DESC(Film table, SortOrder dir) {
 *     return new Ordered.Of2<>(table.RENTAL_RATE.sort(dir == SortOrder.DESC ? SortOrder.ASC : SortOrder.DESC),
 *         table.FILM_ID.sort(dir == SortOrder.DESC ? SortOrder.ASC : SortOrder.DESC), table.RENTAL_RATE,
 *         table.FILM_ID);
 * }
 * }</pre>
 *
 * <p>Every order also has an overload taking the request's direction as a {@code SortOrder}: a
 * descending request turns every key from its written direction, a key written {@code DESC} then
 * ascending, and any other keeps them; the overload without one sorts in the written directions. A
 * caller holding a client's choice calls the first, one reading an order no client picks the second. The
 * method is typed on the generated table class, so a call on another table does not compile. A key
 * that may be {@code NULL} sorts its {@code NULL} rows last either way. A key read down a path is one
 * correlated scalar subquery over its hops, each hop's table aliased after the table passed in.
 *
 * <p>Whether a position's cursor column is bare or aliased is decided here, from the store: a key on the
 * table's own column, and each completion column, is the column itself, uncollated, so the page selects it
 * under its own name, which a computed column jOOQ renders by name in {@code ORDER BY} needs; a key read
 * down a path is its subquery under {@link #cursorAlias}, keyed by its ordinal among the order's
 * path keys, so it keeps its own value beside a selected column of its names.
 */
public final class OrderMethodEmitter {

    /** The package the units are written in, beneath the output package. */
    public static final String PACKAGE = "orders";

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName SORT_ORDER = ClassName.get("org.jooq", "SortOrder");
    private static final ClassName LIST = ClassName.get("java.util", "List");

    /** The table passed to every method. */
    private static final String TABLE = "table";

    private OrderMethodEmitter() {}

    /**
     * The unit holding {@code table}'s orders, the one name its writer and every caller use:
     * {@code <outputPackage>.orders.<schema>.<Table>Orders}, {@code <schema>} the last segment of the
     * package jOOQ generates the table's schema into and {@code <Table>} its table class's simple name.
     * jOOQ gives each schema of a catalog a package of its own, so two schemas' tables of one name, say
     * {@code multischema_a.event} and {@code multischema_b.event}, land in units of their own.
     */
    public static ClassName className(String outputPackage, TableRef table) {
        return className(outputPackage, CatalogRefs.constantsClass(table), CatalogRefs.tableClass(table));
    }

    /**
     * The unit holding the orders of the table whose generated {@code Tables} class is
     * {@code constantsClass} and table class {@code tableClass}, as {@link #className(String, TableRef)}
     * names it, for a caller that holds the two classes rather than the table.
     */
    public static ClassName className(String outputPackage, ClassName constantsClass, ClassName tableClass) {
        String schemaPackage = constantsClass.packageName();
        String schema = schemaPackage.substring(schemaPackage.lastIndexOf('.') + 1);
        String pkg = outputPackage + "." + PACKAGE + (schema.isEmpty() ? "" : "." + schema);
        return ClassName.get(pkg, tableClass.simpleName() + "Orders");
    }

    /**
     * The alias a key down a path is selected under as its cursor column, so the selection merge, which
     * dedupes by {@code Field.getName()}, keeps it beside a selected column of the same name and the
     * cursor reads exactly the value the order sorts on. Keyed by the key's ordinal among its order's
     * keys down a path.
     */
    public static String cursorAlias(int ordinal) {
        return "__sk_" + ordinal;
    }

    /**
     * An order's method name, a function of its choice alone: {@code tableKey} for the table's key,
     * {@code #tableKey}, else the coordinate it is written at, its type's name lower-camel and its
     * member's as written, joined by {@code $}, which no GraphQL name holds, so two coordinates never
     * meet and none meets {@code tableKey}: {@code FilmSort.TITLE} is {@code filmSort$TITLE},
     * {@code Query.filmsPage} is {@code query$filmsPage}.
     */
    public static String methodName(String choice) {
        if ("#tableKey".equals(choice)) {
            return "tableKey";
        }
        int dot = choice.indexOf('.');
        if (dot <= 0 || dot == choice.length() - 1) {
            throw new IllegalStateException("Graphitron generator bug (order method): the written order " + choice
                + " is named by no coordinate; the store names a written order by the coordinate it is written at");
        }
        return Character.toLowerCase(choice.charAt(0)) + choice.substring(1, dot) + "$" + choice.substring(dot + 1);
    }

    /**
     * What an order's method returns: the {@link OrderedEmitter} carrier of its arity, typed by the
     * column each key sorts by, its written keys' and then its completion's, in order. A caller holding
     * the method's result declares it as this.
     */
    public static TypeName returnType(String utilPackage, List<ColumnRef> columns) {
        if (columns.size() > OrderedEmitter.MAX_ARITY) {
            return OrderedEmitter.untypedCarrier(utilPackage);
        }
        return ParameterizedTypeName.get(OrderedEmitter.carrier(utilPackage, columns.size()),
            columns.stream().map(column -> CatalogRefs.columnType(column).box()).toArray(TypeName[]::new));
    }

    /** How many keys an order sorts by, its written keys and its completion. */
    public static int arity(Order order) {
        return order.keys().size() + order.completion().size();
    }

    /** One unit per table the orders are read against, as source files. */
    public static List<JavaFile> render(List<Order> orders, String outputPackage, String utilPackage) {
        return units(orders, outputPackage, utilPackage).stream()
            .map(unit -> JavaFile.builder(unit.name().packageName(), unit.spec()).build())
            .toList();
    }

    /** One unit: the table its orders are read against, the unit's {@link #className} and its class. */
    public record Unit(TableRef table, ClassName name, TypeSpec spec) {}

    /** One unit per table the orders are read against, in the orders' table order. */
    public static List<Unit> units(List<Order> orders, String outputPackage, String utilPackage) {
        var byTable = new LinkedHashMap<ClassName, TypeSpec.Builder>();
        var tables = new LinkedHashMap<ClassName, TableRef>();
        var tableOf = new LinkedHashMap<ClassName, String>();
        for (var order : orders) {
            var unit = className(outputPackage, order.table());
            var other = tableOf.putIfAbsent(unit, order.table().tableClassName());
            if (other != null && !other.equals(order.table().tableClassName())) {
                throw new IllegalStateException("Graphitron generator bug (order method): the tables " + other
                    + " and " + order.table().tableClassName() + " both name the orders unit " + unit
                    + "; jOOQ generates each schema of a catalog into a package of its own");
            }
            tables.putIfAbsent(unit, order.table());
            var cls = byTable.computeIfAbsent(unit, c -> TypeSpec.classBuilder(c)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build()));
            cls.addMethod(method(order, utilPackage, false));
            cls.addMethod(method(order, utilPackage, true));
        }
        var units = new ArrayList<Unit>();
        byTable.forEach((unit, cls) -> units.add(new Unit(tables.get(unit), unit, cls.build())));
        return units;
    }

    private static MethodSpec method(Order order, String utilPackage, boolean directed) {
        int arity = arity(order);
        var columns = new ArrayList<ColumnRef>();
        var terms = new ArrayList<CodeBlock>();
        var cursorColumns = new ArrayList<CodeBlock>();
        int pathKeys = 0;
        for (var key : order.keys()) {
            columns.add(key.column());
            var value = value(key);
            terms.add(term(collated(value, key), key.nullable(), key.direction(), directed));
            cursorColumns.add(key.path().isEmpty() ? value
                : CodeBlock.of("$L.as($S)", value, cursorAlias(pathKeys++)));
        }
        for (var column : order.completion()) {
            columns.add(column);
            var value = CodeBlock.of("$L.$L", TABLE, column.javaName());
            terms.add(term(value, false, order.completionDirection(), directed));
            cursorColumns.add(value);
        }
        var method = MethodSpec.methodBuilder(methodName(order.choice()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(returnType(utilPackage, columns))
            .addParameter(CatalogRefs.tableClass(order.table()), TABLE);
        if (directed) {
            method.addParameter(SORT_ORDER, "dir");
        }
        if (arity > OrderedEmitter.MAX_ARITY) {
            // Wider than a typed seek: the untyped carrier, its terms and cursor columns as lists.
            return method.addStatement("return new $T($T.of($L), $T.of($L))", OrderedEmitter.untypedCarrier(utilPackage),
                LIST, CodeBlock.join(terms, ", "), LIST, CodeBlock.join(cursorColumns, ", ")).build();
        }
        return method.addStatement("return new $T<>($L, $L)", OrderedEmitter.carrier(utilPackage, arity),
            CodeBlock.join(terms, ", "), CodeBlock.join(cursorColumns, ", ")).build();
    }

    /**
     * {@code <read>.asc()} or {@code .desc()} in the key's written direction; where the request directs
     * it, {@code .sort(dir)} for a key written ascending and {@code .sort(<dir reversed>)} for one written
     * {@code DESC}; then {@code .nullsLast()} where the key may be {@code NULL}, so its {@code NULL} rows
     * stay last whichever way the request sorts.
     */
    private static CodeBlock term(CodeBlock read, boolean nullable, String direction, boolean directed) {
        boolean descending = "DESC".equals(direction);
        CodeBlock sorted;
        if (!directed) {
            sorted = CodeBlock.of("$L.$L()", read, descending ? "desc" : "asc");
        } else if (descending) {
            sorted = CodeBlock.of("$L.sort(dir == $T.DESC ? $T.ASC : $T.DESC)", read, SORT_ORDER, SORT_ORDER,
                SORT_ORDER);
        } else {
            sorted = CodeBlock.of("$L.sort(dir)", read);
        }
        return nullable ? CodeBlock.of("$L.nullsLast()", sorted) : sorted;
    }

    /** The value a key reads over the table passed in: the table's own column, or its path's subquery. */
    private static CodeBlock value(Key key) {
        return key.path().isEmpty()
            ? CodeBlock.of("$L.$L", TABLE, key.column().javaName())
            : pathValue(key.path(), key.column());
    }

    /** What a key sorts by: its value, collated where the key states a collation. */
    private static CodeBlock collated(CodeBlock value, Key key) {
        return key.collation() == null ? value : CodeBlock.of("$L.collate($S)", value, key.collation());
    }

    /**
     * {@code DSL.field(DSL.select(<last>.<COL>).from(<first>).join(...).on(...).where(<first> to the row))}:
     * each hop's table aliased after the table passed in, so it meets no alias of the calling query.
     */
    private static CodeBlock pathValue(List<Hop> hops, ColumnRef column) {
        var aliases = new ArrayList<String>();
        for (int i = 0; i < hops.size(); i++) {
            var target = hops.get(i).target();
            aliases.add(CodeBlock.of("$T.$L.as($L.getName() + $S)", CatalogRefs.constantsClass(target),
                target.javaFieldName(), TABLE, "_k" + i).toString());
        }
        var select = CodeBlock.builder().add("$T.field($T.select($L.$L).from($L)", DSL, DSL, aliases.getLast(),
            column.javaName(), aliases.getFirst());
        for (int i = 1; i < hops.size(); i++) {
            select.add(".join($L).on($L)", aliases.get(i), pairs(hops.get(i).pairs(), aliases.get(i - 1), aliases.get(i)));
        }
        return select.add(".where($L))", pairs(hops.getFirst().pairs(), TABLE, aliases.getFirst())).build();
    }

    private static CodeBlock pairs(List<Pair> pairs, String left, String right) {
        var parts = new ArrayList<CodeBlock>();
        for (var pair : pairs) {
            parts.add(ColumnComparison.equality(left, pair.from(), right, pair.to()));
        }
        return CodeBlock.join(parts, ", ");
    }
}
