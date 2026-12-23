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

    /** A scenario whose reached Store shares a union with City and an interface with Town, neither returned. */
    private static final String UNRETURNED_CONTAINER = "no.sikt.graphitron.generated.facts.container_nothing_returns";

    /** A scenario whose schema definition binds Api to the query, beside a type named Query it leaves unbound. */
    private static final String ROOT_BY_BINDING = "no.sikt.graphitron.generated.facts.producer_root_by_binding";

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
            assertThat(schemaClassMethods(UNREACHED, name)).contains("type").doesNotContain("registerFetchers");
        }
        assertThat(schemaClassMethods(UNREACHED, "Film")).contains("registerFetchers");
    }

    @Test
    void aMemberOnlyAnUnreturnedContainerLeadsToIsServedWithoutFetchers() throws Exception {
        assertThat(served(UNRETURNED_CONTAINER)).contains("City", "Named", "Place", "Town");

        for (var name : List.of("City", "Town")) {
            assertThat(schemaClassMethods(UNRETURNED_CONTAINER, name)).contains("type").doesNotContain("registerFetchers");
        }
        assertThat(schemaClassMethods(UNRETURNED_CONTAINER, "Actor")).contains("registerFetchers");
    }

    @Test
    void theRootIsTheTypeTheSchemaDefinitionBindsAndATypeNamedQueryIsNone() throws Exception {
        assertThat(schema(ROOT_BY_BINDING).getQueryType().getName()).isEqualTo("Api");
        assertThat(schemaClassMethods(ROOT_BY_BINDING, "Api")).contains("registerFetchers");
        assertThat(schemaClassMethods(ROOT_BY_BINDING, "Query")).contains("type").doesNotContain("registerFetchers");
        assertThat(Files.exists(GENERATED.resolve(ROOT_BY_BINDING.replace('.', '/')).resolve("fetchers/QueryFetchers.java")))
            .isFalse();
    }

    private static List<String> schemaClassMethods(String outputPackage, String typeName) throws Exception {
        return Stream.of(Class.forName(outputPackage + ".schema." + typeName + "Type").getMethods())
            .map(java.lang.reflect.Method::getName).toList();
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

    private static GraphQLSchema schema(String outputPackage) throws Exception {
        Consumer<GraphQLSchema.Builder> untouched = builder -> { };
        return (GraphQLSchema) Class.forName(outputPackage + ".Graphitron")
            .getMethod("buildSchema", Consumer.class).invoke(null, untouched);
    }

    private static TreeSet<String> served(String outputPackage) throws Exception {
        var names = new TreeSet<String>();
        schema(outputPackage).getAllTypesAsList().stream().map(GraphQLNamedType::getName)
            .filter(ServedSchemaTest::authored).forEach(names::add);
        return names;
    }
}
