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

    private static final ClassName SORT_FIELD = ClassName.get("org.jooq", "SortField");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName SORT_ORDER = ClassName.get("org.jooq", "SortOrder");
    private static final ClassName NULL_ORDERING = ClassName.get("org.jooq.impl", "QOM", "NullOrdering");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName LIST = ClassName.get("java.util", "List");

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
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        for (int arity = 1; arity <= maxArity; arity++) {
            cls.addType(carrier(arity, connectionHelper));
        }
        return cls.addMethod(reverse()).addMethod(narrow()).build();
    }

    private static TypeSpec carrier(int arity, ClassName connectionHelper) {
        var types = IntStream.rangeClosed(1, arity).mapToObj(i -> TypeVariableName.get("T" + i)).toList();
        var self = ParameterizedTypeName.get(ClassName.get("", "Of" + arity), types.toArray(TypeName[]::new));
        var cls = TypeSpec.classBuilder("Of" + arity)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariables(types);
        var constructor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
        var reversed = new ArrayList<CodeBlock>();
        var fields = new ArrayList<CodeBlock>();
        var narrowed = new ArrayList<CodeBlock>();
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
        }
        cls.addMethod(constructor.build());
        var terms = IntStream.rangeClosed(1, arity).mapToObj(i -> CodeBlock.of("s$L", i)).toList();
        cls.addMethod(MethodSpec.methodBuilder(SORT_FIELDS)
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
        return cls.build();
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
