package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection;

/**
 * How a producer builds the generated connection class its field's type names, one spelling for
 * every producer: the page's rows trimmed to the page (reversed back when paging backward), the
 * two page flags, the cursor function over the page's order columns, and, where the class takes
 * them, the count and facets closures the producer supplies. The rows, the page request and the
 * closures are the producer's locals; nothing here runs a statement.
 *
 * <p>Every expression reads a {@code page} local, the {@code ConnectionHelper.PageRequest} the
 * producer paged with.
 *
 * <p>The class and the constructor's arity are the store's answer for the producer's field
 * ({@link FieldConnection}), the facts the class itself is rendered from, so the constructor called
 * here and the one rendered are one decision.
 */
public final class ConnectionConstruction {

    /** The lambda parameter a count closure takes, named apart from the producer's own {@code env}. */
    public static final String COUNT_ENV = "countEnv";

    /** The lambda parameter a facets closure takes, named apart from the producer's own {@code env}. */
    public static final String FACETS_ENV = "facetsEnv";

    private ConnectionConstruction() {}

    /** The class a producer of {@code connection} builds, beside {@code helper} in the util package. */
    public static ClassName classOf(ClassName helper, FieldConnection connection) {
        return ConnectionsEmitter.className(helper.packageName(), connection.connectionTypeName());
    }

    /**
     * {@code new Connections.<Type>(...)} over the over-fetched rows in {@code rowsLocal}.
     * {@code countOf} is the count closure (read only where the producer counts), {@code facetsOf}
     * the facets closure (read only where it fills facets), {@code null} for a producer that builds
     * none. Every producer of a faceted connection builds one: the store refuses a faceted connection
     * no producer buckets before anything is emitted.
     */
    public static CodeBlock build(ClassName helper, FieldConnection connection, String rowsLocal,
            CodeBlock countOf, CodeBlock facetsOf) {
        return build(helper, connection, rowsLocal, countOf, facetsOf, "cursorOf");
    }

    /**
     * {@link #build} for a page over participants on tables of their own, whose cursor is the
     * participant's name and its row's key ({@code ConnectionHelper.typedCursorOf}); no such page
     * fills facets.
     */
    public static CodeBlock buildTyped(ClassName helper, FieldConnection connection, String rowsLocal,
            CodeBlock countOf) {
        return build(helper, connection, rowsLocal, countOf, null, "typedCursorOf");
    }

    private static CodeBlock build(ClassName helper, FieldConnection connection, String rowsLocal,
            CodeBlock countOf, CodeBlock facetsOf, String cursorOf) {
        var code = CodeBlock.builder()
            .add("new $T(\n", classOf(helper, connection))
            .indent()
            .add("$T.trim($L, page.pageSize(), page.backward()),\n", helper, rowsLocal)
            .add("$T.hasNextPage($L, page.pageSize(), page.after(), page.backward()),\n", helper, rowsLocal)
            .add("$T.hasPreviousPage($L, page.pageSize(), page.after(), page.backward()),\n", helper, rowsLocal)
            .add("$T.$L(page.extraFields())", helper, cursorOf);
        tail(code, connection, countOf, facetsOf);
        return code.add(")").unindent().build();
    }

    /**
     * The empty page: no rows, no further page either way, a count of 0 where the class counts and
     * no buckets for any facet where it fills facets, which is what a parent whose query found
     * nothing counts and buckets too.
     */
    public static CodeBlock empty(ClassName helper, FieldConnection connection) {
        var list = ClassName.get("java.util", "List");
        var code = CodeBlock.builder()
            .add("new $T($T.of(), false, false, $T.cursorOf($T.of())", classOf(helper, connection),
                list, helper, list);
        var noBuckets = CodeBlock.builder();
        for (int i = 0; i < connection.facets().size(); i++) {
            noBuckets.add(i == 0 ? "$T.of()" : ", $T.of()", list);
        }
        tail(code, connection, CodeBlock.of("$L -> 0", COUNT_ENV),
            connection.faceted() ? CodeBlock.of("$L -> new $T($L)", FACETS_ENV, facetsRecord(helper, connection),
                noBuckets.build()) : null);
        return code.add(")").build();
    }

    /**
     * {@code Connections.<Type>.readsPage(env)}: whether the producer's own field selection reads
     * the page, on the class the producer builds. The producer's environment is its {@code env}.
     */
    public static CodeBlock readsPage(ClassName helper, FieldConnection connection) {
        return CodeBlock.of("$T.readsPage(env)", classOf(helper, connection));
    }

    /**
     * The page fetch, run only where {@link #readsPage} says the selection reads the page: declares
     * {@code resultType local}, assigns it {@code fetch} (an expression running the page query)
     * when the page is read, else an empty result off the producer's {@code dsl}. Statements
     * rather than a ternary, so the query stays a line a debugger stops on. A count or facets
     * closure reads its own source, so what it answers is the same either way.
     */
    public static CodeBlock fetchPage(ClassName helper, FieldConnection connection,
            com.palantir.javapoet.TypeName resultType, String local, CodeBlock fetch) {
        return CodeBlock.builder()
            .addStatement("$T $L", resultType, local)
            .beginControlFlow("if ($L)", readsPage(helper, connection))
            .addStatement("$L = $L", local, fetch)
            .nextControlFlow("else")
            .addStatement("$L = dsl.newResult()", local)
            .endControlFlow()
            .build();
    }

    /**
     * The count closure: {@code count} runs when the client reads {@code totalCount}, on the
     * context {@link #closureDsl} names for {@link #COUNT_ENV}.
     */
    public static CodeBlock countOf(CodeBlock count) {
        return CodeBlock.of("$L -> $L", COUNT_ENV, count);
    }

    /**
     * The facets closure of a faceted producer over one page: when the client reads the facets field
     * it buckets the producer's {@code facetBase}, {@code facetConditions} and {@code facetSpecs}
     * locals, then builds the type's facets record from the buckets ({@link #facetsFrom}).
     */
    public static CodeBlock facetsOf(ClassName helper, FieldConnection connection, boolean routed) {
        return facetsFrom(helper, connection, CodeBlock.of("$T.facetBuckets($L, $L, facetBase, facetConditions, facetSpecs)",
            helper, closureDsl(helper, routed, FACETS_ENV), FACETS_ENV));
    }

    /**
     * The facets closure of a faceted batched producer, one per parent: when the client reads the
     * facets field it reads the parent's slot {@code slot} of the batch's {@code batchFacets} local,
     * whose first read buckets every parent of the batch in one statement, then builds the type's
     * facets record from the parent's buckets ({@link #facetsFrom}).
     */
    public static CodeBlock batchFacetsOf(ClassName helper, FieldConnection connection, boolean routed,
            CodeBlock slot) {
        return facetsFrom(helper, connection, CodeBlock.of("batchFacets.slot($L).buckets($L, $L)",
            slot, closureDsl(helper, routed, FACETS_ENV), FACETS_ENV));
    }

    /**
     * A facets closure over {@code buckets}, an expression of the facet buckets by label read in the
     * closure: the type's facets record from the buckets, one component per facet the producer
     * surfaces, in the order of the type's fields ({@link FieldConnection#facets()}), each bucket a record of the
     * facet's value type. A facet the client did not select has no buckets and its component stays
     * {@code null}, unread.
     */
    private static CodeBlock facetsFrom(ClassName helper, FieldConnection connection, CodeBlock bucketsOf) {
        var facets = ClassName.get(helper.packageName(), FacetsEmitter.CLASS_NAME);
        var record = facetsRecord(helper, connection);
        var components = CodeBlock.builder();
        for (int i = 0; i < connection.facets().size(); i++) {
            var facet = connection.facets().get(i);
            if (i > 0) {
                components.add(",\n");
            }
            components.add("buckets.get($S) == null ? null : buckets.get($S).stream()"
                + ".map(bucket -> new $T(bucket.get(\"value\"), ($T) bucket.get(\"count\"))).toList()",
                facet.name(), facet.name(),
                facets.nestedClass(facet.valueTypeName()), Integer.class);
        }
        var map = ClassName.get("java.util", "Map");
        var buckets = com.palantir.javapoet.ParameterizedTypeName.get(map, ClassName.get(String.class),
            com.palantir.javapoet.ParameterizedTypeName.get(ClassName.get("java.util", "List"),
                com.palantir.javapoet.ParameterizedTypeName.get(map, ClassName.get(String.class),
                    ClassName.get(Object.class))));
        return CodeBlock.builder()
            .add("$L -> {\n", FACETS_ENV)
            .indent()
            .add("$T buckets = $L;\n", buckets, bucketsOf)
            .add("return new $T(\n$>$L$<);\n", record, components.build())
            .unindent()
            .add("}")
            .build();
    }

    /** The facets record of {@code connection}'s type, in the facets unit beside {@code helper}. */
    private static ClassName facetsRecord(ClassName helper, FieldConnection connection) {
        return ClassName.get(helper.packageName(), FacetsEmitter.CLASS_NAME).nestedClass(connection.facetsTypeName());
    }

    /**
     * The context a closure runs on: the producer's own {@code dsl} under routed tenancy, else the
     * request's, resolved through {@code helper} from the closure's own environment.
     */
    public static CodeBlock closureDsl(ClassName helper, boolean routed, String envName) {
        return routed ? CodeBlock.of("dsl") : CodeBlock.of("$T.dsl($L)", helper, envName);
    }

    private static void tail(CodeBlock.Builder code, FieldConnection connection, CodeBlock countOf,
            CodeBlock facetsOf) {
        if (connection.counts()) {
            code.add(",\n$L", countOf);
        }
        if (connection.faceted()) {
            if (facetsOf == null) {
                throw new IllegalStateException("Graphitron generator bug: connection field '"
                    + connection.parentTypeName() + "." + connection.fieldName() + "' fills facets and its"
                    + " producer binds no facets closure; every producer of a faceted connection binds one");
            }
            code.add(",\n$L", facetsOf);
        }
    }
}
