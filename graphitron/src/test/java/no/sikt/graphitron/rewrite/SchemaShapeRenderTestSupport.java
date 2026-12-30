package no.sikt.graphitron.rewrite;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLUnionType;
import no.sikt.graphitron.emit.EnumRuntimeNameQuery;
import no.sikt.graphitron.emit.PublishedTypeQuery.Kind;
import no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType;
import no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronSchemaClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.SchemaShapeEmitter;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Runs the schema-class emitters over a fixture that has a classified schema and no store: the types
 * to render, which a run reads from the store, are taken from the fixture's assembled schema.
 */
public final class SchemaShapeRenderTestSupport {

    private SchemaShapeRenderTestSupport() {}

    /** The enum classes, each value bound by its name in {@code runtimeNames}. */
    public static List<TypeSpec> enumTypes(GraphitronSchema schema, GraphQLSchema assembled,
                                           Map<String, EnumRuntimeNameQuery.Names> runtimeNames) {
        return render(schema, assembled, runtimeNames, Map.of(), EnumSet.of(Kind.ENUM));
    }

    /** The input classes. */
    public static List<TypeSpec> inputTypes(GraphitronSchema schema, GraphQLSchema assembled) {
        return render(schema, assembled, Map.of(), Map.of(), EnumSet.of(Kind.INPUT_OBJECT));
    }

    /** The object, interface and union classes. */
    public static List<TypeSpec> objectTypes(GraphitronSchema schema, GraphQLSchema assembled,
                                             Map<String, CodeBlock> fetcherBodies) {
        return render(schema, assembled, Map.of(), fetcherBodies,
            EnumSet.of(Kind.OBJECT, Kind.INTERFACE, Kind.UNION));
    }

    /** The same for a fixture with no {@code registerFetchers} bodies. */
    public static List<TypeSpec> objectTypes(GraphitronSchema schema, GraphQLSchema assembled) {
        return objectTypes(schema, assembled, Map.of());
    }

    /** The {@code registerFetchers} bodies, by type name. */
    public static Map<String, CodeBlock> fetcherRegistrations(GraphitronSchema schema,
                                                              String outputPackage) {
        return FetcherRegistrationsEmitter.emit(schema, outputPackage);
    }

    /** The schema class, with the fetcher-carrying names a fixture chooses. */
    public static List<TypeSpec> schemaClass(GraphitronSchema schema, GraphQLSchema assembled,
                                             Set<String> typesWithFetchers, String outputPackage,
                                             boolean federationLink) {
        return GraphitronSchemaClassGenerator.generate(schema, assembled, published(schema, assembled),
            typesWithFetchers, outputPackage, federationLink,
            List.of(), null, Set.of(), !schema.entitiesByType().isEmpty(),
            no.sikt.graphitron.emit.ConstructEmission.none(), java.util.Map.of(), Set.of(),
            no.sikt.graphitron.emit.ErrorFieldQuery.Rows.none(), null);
    }

    /** The schema class for a fixture with no fetcher-carrying names and no package prefix. */
    public static List<TypeSpec> schemaClass(GraphitronSchema schema, GraphQLSchema assembled) {
        return schemaClass(schema, assembled, Set.of(), "", false);
    }

    /** The same with a chosen fetcher set and package, federation off. */
    public static List<TypeSpec> schemaClass(GraphitronSchema schema, GraphQLSchema assembled,
                                             Set<String> typesWithFetchers, String outputPackage) {
        return schemaClass(schema, assembled, typesWithFetchers, outputPackage, false);
    }

    private static List<TypeSpec> render(GraphitronSchema schema, GraphQLSchema assembled,
                                         Map<String, EnumRuntimeNameQuery.Names> runtimeNames,
                                         Map<String, CodeBlock> fetcherBodies, Set<Kind> kinds) {
        var types = published(schema, assembled).stream().filter(t -> kinds.contains(t.kind())).toList();
        return SchemaShapeEmitter.render(schema, assembled, types, runtimeNames, fetcherBodies, "").stream()
            .map(SchemaShapeEmitter.Unit::spec)
            .toList();
    }

    /**
     * The types of {@code assembled} the walk classified, by name: what the store would publish of a
     * fixture whose every type something leads to, for one that has no store to ask.
     */
    private static List<PublishedType> published(GraphitronSchema schema, GraphQLSchema assembled) {
        return assembled.getAllTypesAsList().stream()
            .filter(t -> schema.type(t.getName()) != null)
            .sorted(java.util.Comparator.comparing(GraphQLNamedType::getName))
            .flatMap(t -> switch (t) {
                case GraphQLObjectType ignored -> Stream.of(new PublishedType(t.getName(), Kind.OBJECT));
                case GraphQLInterfaceType ignored -> Stream.of(new PublishedType(t.getName(), Kind.INTERFACE));
                case GraphQLUnionType ignored -> Stream.of(new PublishedType(t.getName(), Kind.UNION));
                case GraphQLInputObjectType ignored -> Stream.of(new PublishedType(t.getName(), Kind.INPUT_OBJECT));
                case GraphQLEnumType ignored -> Stream.of(new PublishedType(t.getName(), Kind.ENUM));
                default -> Stream.<PublishedType>empty();
            })
            .toList();
    }
}
