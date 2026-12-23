package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

import javax.lang.model.SourceVersion;
import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Writes the {@code Facets} class from {@link FacetTypesQuery}: a record per facets type, one
 * component per facet, and a record per facet value type, its {@code value} and {@code count}. What a
 * connection hands its facets field is an instance of the first, and each facet's buckets instances of
 * the second.
 *
 * <p>The class also registers each of those fields to the component of its name, through one
 * {@code register} method the schema class calls, so none is read by graphql-java's default fetcher. The records and the registrations are rendered from the one read, so a field registered has
 * a component to read and a component has a field reading it.
 *
 * <p>A facet value's {@code value} is an {@code Object}: a facet value type is named by its GraphQL
 * value type and shared by facets over columns of different Java types, so the class cannot know the
 * value's class; the column's own type decodes it and the scalar or enum coerces it.
 */
public final class FacetsEmitter {

    public static final String CLASS_NAME = "Facets";

    private static final ClassName LIST = ClassName.get(List.class);
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName CODE_REGISTRY = ClassName.get("graphql.schema", "GraphQLCodeRegistry", "Builder");
    private static final ClassName FIELD_COORDINATES = ClassName.get("graphql.schema", "FieldCoordinates");

    /** Names a record component may not take: Java keywords and {@code Object}'s own methods. */
    private static final Set<String> RESERVED = Set.of(
        "hashCode", "toString", "equals", "getClass", "notify", "notifyAll", "wait", "clone", "finalize");

    private FacetsEmitter() {}

    /** The record component, and so accessor, a field of a facets or facet value type reads. */
    public static String memberName(String fieldName) {
        return SourceVersion.isKeyword(fieldName) || RESERVED.contains(fieldName) ? fieldName + "_" : fieldName;
    }

    /** The {@code Facets} class of {@code types}, in the {@code util} package of {@code outputPackage}. */
    public static List<TypeSpec> emit(List<FacetTypesQuery.FacetsType> types, String outputPackage) {
        var facets = ClassName.get(outputPackage + ".util", CLASS_NAME);
        var outer = TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        var register = MethodSpec.methodBuilder("register")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(CODE_REGISTRY, "codeRegistry");
        fieldsByType(types, facets).forEach((typeName, fields) -> {
            var constructor = MethodSpec.constructorBuilder();
            fields.forEach(field -> {
                constructor.addParameter(ParameterSpec.builder(field.type(), memberName(field.name())).build());
                register.addStatement("codeRegistry.dataFetcher($T.coordinates($S, $S), ($T env) -> (($T) env.getSource()).$L())",
                    FIELD_COORDINATES, typeName, field.name(), ENV, facets.nestedClass(typeName),
                    memberName(field.name()));
            });
            outer.addType(TypeSpec.recordBuilder(typeName)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .recordConstructor(constructor.build())
                .build());
        });
        return List.of(outer.addMethod(register.build()).build());
    }

    /** A field of a facets or facet value type and the Java type of the component it reads. */
    private record Field(String name, TypeName type) {}

    /** The fields of each facets type and of each facet value type their facets name, by type name. */
    private static Map<String, List<Field>> fieldsByType(List<FacetTypesQuery.FacetsType> types, ClassName facets) {
        var fields = new TreeMap<String, List<Field>>();
        for (var type : types) {
            fields.put(type.typeName(), type.facets().stream()
                .map(facet -> new Field(facet.fieldName(),
                    ParameterizedTypeName.get(LIST, facets.nestedClass(facet.valueTypeName()))))
                .toList());
            for (var facet : type.facets()) {
                fields.put(facet.valueTypeName(), List.of(
                    new Field("value", ClassName.get(Object.class)), new Field("count", TypeName.INT)));
            }
        }
        return fields;
    }
}
