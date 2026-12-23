package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.emit.EnumRuntimeNameQuery;
import no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.rewrite.GraphitronSchema;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The {@code <Name>Type} class of each published type, rendered from the emitted schema's form of
 * it. Which types those are is the store's to say, so there is nothing to plan: the units returned
 * are the record of what was written, which the incremental compile graph reads.
 */
public final class SchemaShapeEmitter {

    private SchemaShapeEmitter() {}

    /**
     * One rendered class and the address it lands at. {@code registersFetchers} says it carries a
     * {@code registerFetchers} method, which the schema class then calls.
     */
    public record Unit(String typeName, UnitRef ref, TypeSpec spec, boolean registersFetchers) {}

    /**
     * The classes of {@code types}, {@code fetcherBodies} holding the {@code registerFetchers} body of
     * each type that has one ({@link FetcherRegistrationsEmitter}).
     */
    public static List<Unit> render(GraphitronSchema schema, GraphQLSchema emitted, List<PublishedType> types,
                                    Map<String, EnumRuntimeNameQuery.Names> enumRuntimeNames,
                                    Map<String, CodeBlock> fetcherBodies, String outputPackage) {
        var units = new GeneratedUnits(outputPackage);
        var unpublished = new TreeSet<>(fetcherBodies.keySet());
        types.forEach(type -> unpublished.remove(type.name()));
        if (!unpublished.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug: fetchers are registered on "
                + unpublished + ", which the emitted schema does not publish");
        }
        return types.stream().map(type -> {
            var name = type.name();
            var body = fetcherBodies.get(name);
            var spec = switch (type.kind()) {
                case ENUM -> EnumTypeGenerator.generateFor(name, emitted, enumRuntimeNames.get(name), outputPackage);
                case INPUT_OBJECT -> InputTypeGenerator.generateFor(name, emitted);
                case OBJECT -> ObjectTypeGenerator.objectType(schema, emitted, name, body);
                case INTERFACE -> ObjectTypeGenerator.interfaceType(schema, emitted, name);
                case UNION -> ObjectTypeGenerator.unionType(emitted, name);
            };
            return new Unit(name, units.schemaShape(name), spec, body != null);
        }).toList();
    }
}
