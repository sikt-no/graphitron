package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;

import javax.lang.model.element.Modifier;
import java.util.List;

/**
 * Stand-ins for the generated classes an emitted fetcher calls into, so a test compiling one compiles
 * the fetcher itself: the connection owner a write commits through, the selection scaffold and a
 * projection unit.
 */
final class EmissionStubs {

    private EmissionStubs() {}

    /**
     * {@code OwnedConnections.commitWrite(env, written)} as it answers with no carrier in the
     * request: the write is handed back, its transaction having committed as it returned.
     */
    static TypeSpec ownedConnectionsStub() {
        var t = com.palantir.javapoet.TypeVariableName.get("T");
        return TypeSpec.classBuilder("OwnedConnections").addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("commitWrite")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addTypeVariable(t)
                .returns(t)
                .addParameter(com.palantir.javapoet.ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env")
                .addParameter(t, "written")
                .addException(java.sql.SQLException.class)
                .addStatement("return written")
                .build())
            .build();
    }

    /** {@code SelectionOccurrences.ownFields(selectionSet)}: what the projection is handed. */
    static TypeSpec selectionStub() {
        return TypeSpec.classBuilder("SelectionOccurrences").addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("ownFields")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class)
                .addParameter(ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet"), "set")
                .addStatement("return set")
                .build())
            .build();
    }

    /** A projection unit's {@code $project(selection, table, env)}: the fields it selects. */
    static TypeSpec projectionStub(String type) {
        TypeName fields = ParameterizedTypeName.get(ClassName.get(List.class),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
        return TypeSpec.classBuilder(type).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("$project")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(fields)
                .addParameter(Object.class, "selection")
                .addParameter(ParameterizedTypeName.get(ClassName.get("org.jooq", "Table"),
                    WildcardTypeName.subtypeOf(Object.class)), "table")
                .addParameter(ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env")
                .addParameter(ClassName.get("org.jooq", "Condition"), "rowGate")
                .addStatement("return $T.of(table.fields())", List.class)
                .build())
            .build();
    }
}
