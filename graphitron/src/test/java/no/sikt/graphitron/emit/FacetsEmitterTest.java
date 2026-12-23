package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import graphql.Scalars;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.FieldCoordinates;
import graphql.schema.GraphQLCodeRegistry;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import no.sikt.graphitron.emit.FacetTypesQuery.Facet;
import no.sikt.graphitron.emit.FacetTypesQuery.FacetsType;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generated {@code Facets} class: a record per facets type and per facet value type the store
 * holds, those of a connection nothing reaches among them, and {@code register} wiring every field of
 * both to its component. Compiled as a consumer compiles it and driven, over
 * {@code scenarios/facets-type-fields}, and a type the author declares over
 * {@code scenarios/facets-type-declared}.
 */
@PipelineTier
class FacetsEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PKG = "emitted";

    private static List<FacetsType> read(String path) {
        return FACTS.read(path, graph -> FacetTypesQuery.read(graph.handle()));
    }

    private static EmittedCodeHarness compile(List<FacetsType> types) {
        var units = new HashMap<String, TypeSpec>();
        for (TypeSpec spec : FacetsEmitter.emit(types, PKG)) {
            units.put(PKG + ".util." + spec.name(), spec);
        }
        return EmittedCodeHarness.compileStrictly(units);
    }

    private static GraphQLCodeRegistry registered(EmittedCodeHarness harness) throws Exception {
        var registry = GraphQLCodeRegistry.newCodeRegistry();
        harness.load(PKG + ".util." + FacetsEmitter.CLASS_NAME)
            .getMethod("register", GraphQLCodeRegistry.Builder.class).invoke(null, registry);
        return registry.build();
    }

    private static Object record(EmittedCodeHarness harness, String typeName, Object... components) throws Exception {
        return harness.load(PKG + ".util." + FacetsEmitter.CLASS_NAME + "$" + typeName)
            .getDeclaredConstructors()[0].newInstance(components);
    }

    /** What the fetcher registered for the field answers on {@code source}; a field with none fails. */
    private static Object fetch(GraphQLCodeRegistry registry, String typeName, String fieldName, Object source)
            throws Exception {
        assertThat(registry.hasDataFetcher(FieldCoordinates.coordinates(typeName, fieldName)))
            .as(typeName + "." + fieldName).isTrue();
        var type = GraphQLObjectType.newObject().name(typeName)
            .field(GraphQLFieldDefinition.newFieldDefinition().name(fieldName).type(Scalars.GraphQLString))
            .build();
        return registry.getDataFetcher(type, type.getFieldDefinition(fieldName))
            .get(DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build());
    }

    @Test
    void theQueryReadsEachFacetsTypesOwnFields_anUnreachedConnectionsToo() {
        assertThat(read("scenarios/facets-type-fields")).containsExactly(
            new FacetsType("ArchiveFilmsConnectionFacets", List.of(
                new Facet("title", "StringFacetValue"),
                new Facet("synopsis", "StringFacetValueOrNull"))),
            new FacetsType("QueryFilmsConnectionFacets", List.of(
                new Facet("title", "StringFacetValue"),
                new Facet("synopsis", "StringFacetValueOrNull"),
                new Facet("length", "IntFacetValue"))));
    }

    @Test
    void registerHandsEveryFieldItsComponent() throws Exception {
        try (var harness = compile(read("scenarios/facets-type-fields"))) {
            var built = registered(harness);
            var titles = List.of(record(harness, "StringFacetValue", "ACADEMY DINOSAUR", 2));
            var synopses = List.of(record(harness, "StringFacetValueOrNull", null, 3));
            var lengths = List.of(record(harness, "IntFacetValue", 86, 4));
            var facets = record(harness, "QueryFilmsConnectionFacets", titles, synopses, lengths);

            assertThat(fetch(built, "QueryFilmsConnectionFacets", "title", facets)).isSameAs(titles);
            assertThat(fetch(built, "QueryFilmsConnectionFacets", "synopsis", facets)).isSameAs(synopses);
            assertThat(fetch(built, "QueryFilmsConnectionFacets", "length", facets)).isSameAs(lengths);
            assertThat(fetch(built, "StringFacetValue", "value", titles.getFirst())).isEqualTo("ACADEMY DINOSAUR");
            assertThat(fetch(built, "StringFacetValue", "count", titles.getFirst())).isEqualTo(2);
            assertThat(fetch(built, "StringFacetValueOrNull", "value", synopses.getFirst())).isNull();
            assertThat(fetch(built, "IntFacetValue", "count", lengths.getFirst())).isEqualTo(4);
        }
    }

    /** A record may not name a component by a Java keyword or by one of {@code Object}'s methods. */
    @Test
    void aFacetNamedAsNoComponentMayBe_registersUnderItsOwnName() throws Exception {
        try (var harness = compile(List.of(new FacetsType("Reserved", List.of(
                new Facet("class", "StringFacetValue"), new Facet("hashCode", "StringFacetValue")))))) {
            var built = registered(harness);
            var classes = List.of(record(harness, "StringFacetValue", "a", 1));
            var hashes = List.of(record(harness, "StringFacetValue", "b", 1));
            var facets = record(harness, "Reserved", classes, hashes);

            assertThat(fetch(built, "Reserved", "class", facets)).isSameAs(classes);
            assertThat(fetch(built, "Reserved", "hashCode", facets)).isSameAs(hashes);
        }
    }

    /**
     * The author's order is the record's, and the facets a producer surfaces, in its filter's order, are
     * read in the type's: two of one facet value type swapped would still compile.
     */
    @Test
    void aDeclaredTypesOrderIsTheRecordsAndTheProducers_andAFieldOfTheAuthorsIsNoFacet() {
        assertThat(read("scenarios/facets-type-declared")).containsExactly(
            new FacetsType("QueryFilmsConnectionFacets", List.of(
                new Facet("runtime", "IntFacetValue"), new Facet("rentals", "IntFacetValue"))));
        var films = FACTS.read("scenarios/facets-type-declared", graph -> ConnectionsQuery.byField(graph.handle()))
            .at("Query", "films");
        assertThat(films.facetsTypeName()).isEqualTo("QueryFilmsConnectionFacets");
        assertThat(films.facets()).containsExactly(
            new ConnectionsQuery.Facet("runtime", "IntFacetValue"),
            new ConnectionsQuery.Facet("rentals", "IntFacetValue"));
    }
}
