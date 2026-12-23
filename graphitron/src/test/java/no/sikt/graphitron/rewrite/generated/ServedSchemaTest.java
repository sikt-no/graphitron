package no.sikt.graphitron.rewrite.generated;

import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaParser;
import no.sikt.graphitron.rewrite.ScalarTypeResolver;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The schema each generated scenario serves holds the types its printed {@code schema.graphqls} does,
 * those nothing in the schema leads to among them.
 */
@PipelineTier
class ServedSchemaTest {

    /** The scenarios' generated classes, a folder their generation empties first. */
    private static final Path GENERATED = Path.of("target/generated-test-sources/graphitron");

    /** Their schema files, in the same folder per output package, one of a scenario since removed among them. */
    private static final Path PRINTED = Path.of("target/generated-test-sources/generated-resources-graphitron");

    private static final String UNREACHED = "no.sikt.graphitron.generated.facts.unreached_types";

    @Test
    void everyScenarioServesTheTypesItPrints() throws Exception {
        List<String> packages;
        try (Stream<Path> files = Files.walk(GENERATED)) {
            packages = files.filter(file -> file.endsWith("Graphitron.java"))
                .map(file -> GENERATED.relativize(file.getParent()).toString().replace('/', '.'))
                .sorted().toList();
        }
        assertThat(packages).contains(UNREACHED);

        var differing = new TreeMap<String, String>();
        for (var outputPackage : packages) {
            var printed = printed(outputPackage);
            var served = served(outputPackage);
            if (!printed.equals(served)) {
                var missing = new TreeSet<>(printed);
                missing.removeAll(served);
                var added = new TreeSet<>(served);
                added.removeAll(printed);
                differing.put(outputPackage, "not served " + missing + ", not printed " + added);
            }
        }
        assertThat(differing).isEmpty();
    }

    @Test
    void aTypeNothingLeadsToIsServedWithoutFetchers() throws Exception {
        assertThat(served(UNREACHED)).contains("Shelf", "Room", "Stored", "Place", "ShelfKind", "ShelfFilter", "Weight");

        for (var name : List.of("Shelf", "Room")) {
            assertThat(Class.forName(UNREACHED + ".schema." + name + "Type").getMethods())
                .extracting(java.lang.reflect.Method::getName).contains("type").doesNotContain("registerFetchers");
        }
        assertThat(Class.forName(UNREACHED + ".schema.FilmType").getMethods())
            .extracting(java.lang.reflect.Method::getName).contains("registerFetchers");
    }

    /** The author's types: neither GraphQL's own nor the ones federation-jvm adds to a served schema. */
    private static boolean authored(String name) {
        return !name.startsWith("_") && !ScalarTypeResolver.isSpecBuiltIn(name);
    }

    private static TreeSet<String> printed(String outputPackage) throws Exception {
        var registry = new SchemaParser().parse(
            Files.readString(PRINTED.resolve(outputPackage.replace('.', '/')).resolve("schema.graphqls")));
        var names = new TreeSet<String>();
        registry.types().keySet().stream().filter(ServedSchemaTest::authored).forEach(names::add);
        registry.scalars().keySet().stream().filter(ServedSchemaTest::authored).forEach(names::add);
        return names;
    }

    private static TreeSet<String> served(String outputPackage) throws Exception {
        Consumer<GraphQLSchema.Builder> untouched = builder -> { };
        var schema = (GraphQLSchema) Class.forName(outputPackage + ".Graphitron")
            .getMethod("buildSchema", Consumer.class).invoke(null, untouched);
        var names = new TreeSet<String>();
        schema.getAllTypesAsList().stream().map(GraphQLNamedType::getName)
            .filter(ServedSchemaTest::authored).forEach(names::add);
        return names;
    }
}
