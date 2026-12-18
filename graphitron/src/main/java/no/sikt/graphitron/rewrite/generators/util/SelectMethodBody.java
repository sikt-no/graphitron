package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.render.ProjectionCall;
import no.sikt.graphitron.emit.KeyedValues;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.emit.EntityKeyQuery;
import no.sikt.graphitron.rewrite.model.TenantBinding;

import javax.lang.model.element.Modifier;
import java.util.List;

/**
 * Emits the per-(type, alternative) {@code select<TypeName>Alt<N>} method that issues the
 * {@code VALUES (__idx__, col1, col2, ...) JOIN <table> ON ... ORDER BY __idx__} SELECT for one
 * batched group and scatters result rows back to {@code result[idx]}.
 *
 * <p>Sibling shape to a root {@code @lookupKey} read (rendered by
 * {@link no.sikt.graphitron.emit.RootReadEmitter}) but rooted in
 * representations rather than GraphQL arguments. The derived table, its cells and the join's
 * {@code ON} predicate are {@link KeyedValues}'; only the dispatcher-specific outer plumbing
 * (per-rep binding tuple decode, {@code result[idx] = r} scatter, the {@code __typename} literal
 * projection) lives here. See {@link EntityFetcherDispatchClassGenerator}'s class Javadoc for the
 * surrounding dispatch shape.
 */
final class SelectMethodBody {

    private static final ClassName LIST       = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName ENV        = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName RECORD     = ClassName.get("org.jooq", "Record");
    private static final ClassName FIELD      = ClassName.get("org.jooq", "Field");
    private static final ClassName CONDITION  = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName DSL        = ClassName.get("org.jooq.impl", "DSL");

    private SelectMethodBody() {}

    /**
     * {@code source} is where the alternative's representations read their tenant, or
     * {@code null} when the entity is not tenant-routed (a single-tenant build, or a global
     * entity).
     */
    static MethodSpec buildMethod(
        EntityKeyQuery.Entity entity, EntityKeyQuery.Alternative alt, int altIndex,
        String outputPackage, TenantBinding.EntityRepBound.TenantSource source
    ) {
        String methodName = "select" + entity.typeName() + "Alt" + altIndex;
        var listOfBindings = ParameterizedTypeName.get(LIST,
            ArrayTypeName.of(ClassName.get(Object.class)));
        return MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(listOfBindings, "bindings")
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ArrayTypeName.of(ClassName.get(Object.class)), "result")
            .addCode(body(entity, alt, altIndex, outputPackage, source))
            .build();
    }

    private static CodeBlock body(
        EntityKeyQuery.Entity entity, EntityKeyQuery.Alternative alt, int altIndex,
        String outputPackage, TenantBinding.EntityRepBound.TenantSource source
    ) {
        var jooqTableClass = CatalogRefs.className(entity.tableClass());
        var typeClass = ClassName.get(outputPackage + ".types", entity.typeName());
        String tableLocal = "t";
        String inputAlias = decap(entity.typeName()) + "Alt" + altIndex + "Input";
        List<ColumnRef> columns = switch (source) {
            case null -> EntityKeys.columns(alt);
            case TenantBinding.EntityRepBound.TenantSource.KeyColumn ignored -> EntityKeys.columns(alt);
            case TenantBinding.EntityRepBound.TenantSource.NoTenant ignored -> EntityKeys.columns(alt);
        };
        var input = new KeyedValues(inputAlias, CodeBlock.of("$L", tableLocal), columns);

        var b = CodeBlock.builder();
        b.addStatement("if (bindings.isEmpty()) return");
        b.addStatement("$T $L = $T.$L", jooqTableClass, tableLocal, jooqTableClass,
            entity.tableField());

        // Each binding is its slot in the result and its key's column values.
        b.addStatement("$T<$T> keys = new $T<>(bindings.size())", LIST, input.keyRowType(), ARRAY_LIST);
        b.beginControlFlow("for ($T binding : bindings)", ArrayTypeName.of(ClassName.get(Object.class)));
        b.addStatement("Object[] cols = (Object[]) binding[1]");
        var values = new java.util.ArrayList<CodeBlock>();
        for (int j = 0; j < columns.size(); j++) {
            values.add(CodeBlock.of("cols[$L]", j));
        }
        b.addStatement("keys.add($L)", input.keyRow(values));
        b.endControlFlow();
        b.add(input.declare("input", CodeBlock.of("bindings.size()"), CodeBlock.of("(int) bindings.get(i)[0]"), "keys"));

        // Field projection. The env is the dispatching field's (_entities, Query.node or
        // Query.nodes), whose immediate fields carry every concrete type's fragment fields, so the
        // selection is restricted to this type: a key another type's fragment reuses for a
        // different field is not this type's.
        var fieldWildcard = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        var arrayListOfField = ParameterizedTypeName.get(ARRAY_LIST, fieldWildcard);
        var occurrences = ProjectionCall.selectionOccurrencesClass(outputPackage);
        b.addStatement("$T fields = new $T($L)",
            arrayListOfField, arrayListOfField,
            ProjectionCall.fromGrouped(typeClass,
                CodeBlock.of("$T.restrictTo($L, $S)", occurrences,
                    ProjectionCall.envSelection(occurrences, no.sikt.graphitron.emit.ProjectionCalls.SelectionScope.OWN_FIELDS),
                    entity.typeName()),
                CodeBlock.of("$L", tableLocal), no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE));
        b.addStatement("fields.add($T.inline($S).as($S))",
            DSL, entity.typeName(), EntityFetcherDispatchClassGenerator.TYPENAME_COLUMN);

        // The input derived table's idx column is referenced by both the projection and the
        // ORDER BY clause; materialise it once so both sites share the same Field.
        var fieldOfInteger = ParameterizedTypeName.get(FIELD, ClassName.get(Integer.class));
        b.addStatement("$T idxCol = $L", fieldOfInteger, KeyedValues.index("input"));
        b.addStatement("fields.add(idxCol)");

        // Empty WHERE clause keeps the chain symmetric with the lookup-site emission; when
        // nothing ANDs into it, jOOQ folds DSL.noCondition() away at render time, so there is
        // no SQL impact.
        b.addStatement("$T condition = $T.noCondition()", CONDITION, DSL);

        b.beginControlFlow("for ($T r : dsl.select(fields).from($L).join(input).on($L).where(condition).orderBy(idxCol).fetch())",
            RECORD, tableLocal, input.on("input"));
        b.addStatement("int outIdx = r.get(idxCol)");
        b.addStatement("result[outIdx] = r");
        b.endControlFlow();
        return b.build();
    }

    private static String decap(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
