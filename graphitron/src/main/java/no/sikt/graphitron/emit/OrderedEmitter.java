package no.sikt.graphitron.emit;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;

import no.sikt.graphitron.render.ColumnValuesRef;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.stream.IntStream;

/**
 * Writes the {@code Ordered} class: one generic carrier per arity an order reaches, {@code Of1<T1>} to
 * {@code Of<n><T1..Tn>}, which an order method returns its sort fields in, each typed by the column it
 * sorts. A caller orders by the accessors and seeks with jOOQ's typed {@code seek}, so javac checks the
 * cursor's keys against the order's:
 *
 * <pre>{@code
 * var order = backward ? FilmOrders.filmSort$TITLE(film).reversed() : FilmOrders.filmSort$TITLE(film);
 * Row2<String, Integer> after = order.after(cursor);
 * select.orderBy(order.s1(), order.s2()).seek(after.field1(), after.field2());
 * }</pre>
 *
 * <p>A caller that only orders, a list read inline among them, takes the terms as one list instead,
 * {@code orderBy(order.sortFields())}, and so does not name the carrier's arity.
 *
 * <p>Every carrier is an {@code Ordered.Page}, which a connection's page reads without naming the
 * order's keys or arity: {@code page(select, backward, cursor)} is the three steps above, reversed for a
 * backward page, and {@code cursorFields()} are the values its cursor is written from, each position's
 * sort field under the connection helper's positional cursor alias ({@link #CURSOR_ALIAS_PREFIX} and
 * the position), so a key keeps its own value beside a selected column of the same name, a key read
 * down a path, which jOOQ names after its subquery, among them. A position whose element the database writes stays unaliased: the connection
 * helper selects its text under that same positional alias in its place.
 *
 * <pre>{@code
 * var order = FilmOrders.filmSort$TITLE(film);
 * var page = ConnectionHelper.pageRequest(first, last, after, before, 10, order.sortFields(),
 *     order.cursorFields(), projection);
 * order.page(dsl.select(page.selectFields()).from(film).where(condition), page.backward(),
 *     page.backward() ? page.before() : page.after()).limit(page.limit()).fetch();
 * }</pre>
 *
 * <p>The cursor is written from, decoded against and sought on the same sort field, so the three
 * agree. A collated key's field is the collated value, whose text is the column's own, so its cursor
 * is the one written from the column alone.
 *
 * <p>{@code reversed()} flips each term's direction and its stated null placement, keeping its type, so a
 * backward page is the exact reverse of the forward one. {@code after(cursor)} decodes the cursor with
 * the connection helper's {@code decodeCursor} over each term's field and narrows each position to that
 * term's type; a missing cursor gives the no-op fields the seek ignores, and a malformed one, of the
 * wrong arity included, the client error {@code decodeCursor} throws.
 *
 * <p>jOOQ types a row and a seek up to 22 columns, so no carrier is wider.
 */
public final class OrderedEmitter {

    /** The class's simple name. */
    public static final String CLASS_NAME = "Ordered";

    /** The widest order jOOQ types a seek for. */
    public static final int MAX_ARITY = 22;

    /**
     * Every carrier's accessor of its sort fields in order as one list, for a caller that orders by
     * them without naming the arity: {@code orderBy(FilmOrders.primaryKey(film).sortFields())}.
     */
    public static final String SORT_FIELDS = "sortFields";

    /** The interface every carrier implements, which a connection's page reads. */
    public static final String PAGE = "Page";

    /**
     * The prefix of the positional alias a cursor position is selected under, the position following
     * it: the connection helper's own, under which it selects a database-written position's text and
     * reads each position back, restated here rather than imported across tiers.
     */
    public static final String CURSOR_ALIAS_PREFIX = "__cursor_";

    private static final ClassName SORT_FIELD = ClassName.get("org.jooq", "SortField");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName SORT_ORDER = ClassName.get("org.jooq", "SortOrder");
    private static final ClassName NULL_ORDERING = ClassName.get("org.jooq.impl", "QOM", "NullOrdering");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName SELECT_ORDER_BY_STEP = ClassName.get("org.jooq", "SelectOrderByStep");
    private static final ClassName SELECT_SEEK_LIMIT_STEP = ClassName.get("org.jooq", "SelectSeekLimitStep");
    private static final TypeName FIELD_WILDCARD =
        ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName SORT_FIELD_LIST = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(SORT_FIELD, WildcardTypeName.subtypeOf(Object.class)));
    private static final TypeName FIELD_LIST = ParameterizedTypeName.get(LIST, FIELD_WILDCARD);

    private OrderedEmitter() {}

    /** The carrier of an order with {@code arity} keys, in the util package. */
    public static ClassName carrier(String utilPackage, int arity) {
        return ClassName.get(utilPackage, CLASS_NAME, "Of" + arity);
    }

    /** The class, with a carrier for each arity from one to {@code maxArity}. */
    public static TypeSpec render(int maxArity, ClassName connectionHelper) {
        if (maxArity < 1 || maxArity > MAX_ARITY) {
            throw new IllegalArgumentException("Graphitron generator bug (ordered carrier): an order of " + maxArity
                + " keys; the store states orders of one to " + MAX_ARITY + " keys");
        }
        var cls = TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addType(pageInterface());
        for (int arity = 1; arity <= maxArity; arity++) {
            cls.addType(carrier(arity, connectionHelper));
        }
        var columnValues = ColumnValuesRef.inUtilPackage(connectionHelper.packageName());
        return cls.addMethod(reverse()).addMethod(narrow()).addMethod(cursorField(columnValues)).build();
    }

    private static TypeSpec carrier(int arity, ClassName connectionHelper) {
        var types = IntStream.rangeClosed(1, arity).mapToObj(i -> TypeVariableName.get("T" + i)).toList();
        var self = ParameterizedTypeName.get(ClassName.get("", "Of" + arity), types.toArray(TypeName[]::new));
        var cls = TypeSpec.classBuilder("Of" + arity)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariables(types)
            .addSuperinterface(ClassName.get("", PAGE));
        var constructor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
        var reversed = new ArrayList<CodeBlock>();
        var fields = new ArrayList<CodeBlock>();
        var narrowed = new ArrayList<CodeBlock>();
        var cursorFields = new ArrayList<CodeBlock>();
        var seekTerms = new ArrayList<CodeBlock>();
        var seekValues = new ArrayList<CodeBlock>();
        for (int i = 1; i <= arity; i++) {
            var term = ParameterizedTypeName.get(SORT_FIELD, types.get(i - 1));
            cls.addField(term, "s" + i, Modifier.PRIVATE, Modifier.FINAL);
            constructor.addParameter(term, "s" + i).addStatement("this.s$L = s$L", i, i);
            cls.addMethod(MethodSpec.methodBuilder("s" + i)
                .addModifiers(Modifier.PUBLIC)
                .returns(term)
                .addStatement("return s$L", i)
                .build());
            reversed.add(CodeBlock.of("reverse(s$L)", i));
            fields.add(CodeBlock.of("s$L.$$field()", i));
            narrowed.add(CodeBlock.of("narrow(decoded[$L], s$L)", i - 1, i));
            cursorFields.add(CodeBlock.of("cursorField(s$L.$$field(), $L)", i, i - 1));
            seekTerms.add(CodeBlock.of("order.s$L", i));
            seekValues.add(CodeBlock.of("from.field$L()", i));
        }
        cls.addMethod(constructor.build());
        var terms = IntStream.rangeClosed(1, arity).mapToObj(i -> CodeBlock.of("s$L", i)).toList();
        cls.addMethod(MethodSpec.methodBuilder(SORT_FIELDS)
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(LIST,
                ParameterizedTypeName.get(SORT_FIELD, WildcardTypeName.subtypeOf(Object.class))))
            .addStatement("return $T.of($L)", LIST, CodeBlock.join(terms, ", "))
            .build());
        cls.addMethod(MethodSpec.methodBuilder("reversed")
            .addModifiers(Modifier.PUBLIC)
            .returns(self)
            .addStatement("return new Of$L<>($L)", arity, CodeBlock.join(reversed, ", "))
            .build());
        var fieldWildcard = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        var row = ParameterizedTypeName.get(ClassName.get("org.jooq", "Row" + arity), types.toArray(TypeName[]::new));
        cls.addMethod(MethodSpec.methodBuilder("after")
            .addModifiers(Modifier.PUBLIC)
            .returns(row)
            .addParameter(String.class, "cursor")
            .addStatement("$T[] decoded = $T.decodeCursor(cursor, $T.of($L))", fieldWildcard, connectionHelper, LIST,
                CodeBlock.join(fields, ", "))
            .addStatement("return $T.row($L)", DSL, CodeBlock.join(narrowed, ", "))
            .build());
        cls.addMethod(MethodSpec.methodBuilder("cursorFields")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(FIELD_LIST)
            .addStatement("return $T.of($L)", LIST, CodeBlock.join(cursorFields, ", "))
            .build());
        var r = TypeVariableName.get("R", RECORD);
        cls.addMethod(MethodSpec.methodBuilder("page")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(r)
            .returns(ParameterizedTypeName.get(SELECT_SEEK_LIMIT_STEP, r))
            .addParameter(ParameterizedTypeName.get(SELECT_ORDER_BY_STEP, r), "select")
            .addParameter(boolean.class, "backward")
            .addParameter(String.class, "cursor")
            .addStatement("$T order = backward ? reversed() : this", self)
            .addStatement("$T from = order.after(cursor)", row)
            .addStatement("return select.orderBy($L).seek($L)", CodeBlock.join(seekTerms, ", "),
                CodeBlock.join(seekValues, ", "))
            .build());
        return cls.build();
    }

    /**
     * {@code Ordered.Page}: what a connection's page reads of an order, whatever its keys and arity.
     */
    private static TypeSpec pageInterface() {
        var r = TypeVariableName.get("R", RECORD);
        return TypeSpec.interfaceBuilder(PAGE)
            .addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder(SORT_FIELDS)
                .addJavadoc("The sort fields in order, the written keys' and then the completion's.\n")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(SORT_FIELD_LIST)
                .build())
            .addMethod(MethodSpec.methodBuilder("cursorFields")
                .addJavadoc("The values a row's cursor is written from, one per sort field in order, each under its\n"
                    + "position's cursor alias where Java writes its element.\n")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(FIELD_LIST)
                .build())
            .addMethod(MethodSpec.methodBuilder("page")
                .addJavadoc("{@code select} ordered by this order, reversed when {@code backward}, and sought past\n"
                    + "{@code cursor}, a cursor of this order's arity; none seeks nothing and a malformed one is the\n"
                    + "client error the connection helper's {@code decodeCursor} throws.\n")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .addTypeVariable(r)
                .returns(ParameterizedTypeName.get(SELECT_SEEK_LIMIT_STEP, r))
                .addParameter(ParameterizedTypeName.get(SELECT_ORDER_BY_STEP, r), "select")
                .addParameter(boolean.class, "backward")
                .addParameter(String.class, "cursor")
                .build())
            .build();
    }

    /**
     * {@code cursorField(Field<?>, int)}: a sort field as the cursor reads it at {@code position}, under
     * the position's alias where Java writes its element, and bare where the database does, the
     * connection helper then selecting its text under that alias in its place.
     */
    private static MethodSpec cursorField(ClassName columnValues) {
        return MethodSpec.methodBuilder("cursorField")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(FIELD_WILDCARD)
            .addParameter(FIELD_WILDCARD, "field")
            .addParameter(int.class, "position")
            .addStatement("return $T.writtenByDatabase(field.getDataType()) ? field : field.as($S + position)",
                columnValues, CURSOR_ALIAS_PREFIX)
            .build();
    }

    /**
     * {@code reverse(SortField<T>)}: the term in the other direction, a stated null placement mirrored
     * with it (NULLS LAST becoming NULLS FIRST), so the NULL rows come last again once the page is read
     * back in order; a term with none stays without one.
     */
    private static MethodSpec reverse() {
        var t = TypeVariableName.get("T");
        var term = ParameterizedTypeName.get(SORT_FIELD, t);
        return MethodSpec.methodBuilder("reverse")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(term)
            .addParameter(term, "term")
            .addStatement("$T flipped = term.$$field().sort(term.$$sortOrder() == $T.DESC ? $T.ASC : $T.DESC)", term,
                SORT_ORDER, SORT_ORDER, SORT_ORDER)
            .addStatement("if (term.$$nullOrdering() == null) return flipped")
            .addStatement("return flipped.$$nullOrdering(term.$$nullOrdering() == $T.NULLS_LAST ? $T.NULLS_FIRST : $T.NULLS_LAST)",
                NULL_ORDERING, NULL_ORDERING, NULL_ORDERING)
            .build();
    }

    /**
     * {@code narrow(Field<?>, SortField<T>)}: a decoded position as the type of the term it was decoded
     * for. {@code decodeCursor} builds each position from that term's own field and its data type, a
     * value, a typed null, a cast of the database's text or the no-op field, so the cast cannot fail.
     */
    private static MethodSpec narrow() {
        var t = TypeVariableName.get("T");
        var field = ParameterizedTypeName.get(FIELD, t);
        return MethodSpec.methodBuilder("narrow")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "$S", "unchecked").build())
            .addTypeVariable(t)
            .returns(field)
            .addParameter(ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class)), "decoded")
            .addParameter(ParameterizedTypeName.get(SORT_FIELD, t), "term")
            .addStatement("return ($T) decoded", field)
            .build();
    }
}
