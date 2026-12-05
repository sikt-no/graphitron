package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQL;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeRuntimeWiring;
import no.sikt.graphitron.emit.ConnectionKeyShape;
import no.sikt.graphitron.emit.FanOutLeases;
import no.sikt.graphitron.rewrite.session.SessionIdentityFixtures;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The carrier's {@code readsAfterFanOut}: compiles the emitted multi-tenant runtime with a stated
 * set of readers and minters, and asks it of a fanned field's real selection, graphql-java having
 * applied {@code @skip} and resolved the object types each selected field names. A reader selected
 * directly, below a projection or a nesting type, or under one of several object types holds the
 * tenants' connections; nothing selected, a reader only below a minter, and a skipped reader
 * release them.
 */
@UnitTier
class FanOutSelectionWalkTest {

    private static final String PACKAGE = "com.example";
    private static final String SCHEMA_PACKAGE = PACKAGE + ".schema";

    private static final String SDL = """
        type Query { films: [Film] }
        type Film {
          title: String
          inventories: [Inventory]
          actors: [Actor]
          stock: Stock
          language: Language
          credits: [Credited]
        }
        type Inventory { id: Int }
        type Actor implements Credited { name: String servedBy: String }
        type Crew implements Credited { name: String servedBy: String }
        interface Credited { name: String servedBy: String }
        type Stock { scenes: [Scene] }
        type Scene { no: Int }
        type Language { name: String servedBy: String }
        """;

    /**
     * Film.inventories, Stock.scenes, Language.servedBy and Actor.servedBy read on the key handed
     * down; Film.language mints a key of its own, below which Language.servedBy reads on that key.
     */
    private static final FanOutLeases LEASES = new FanOutLeases(
        Set.of("Film.inventories", "Stock.scenes", "Language.servedBy", "Actor.servedBy"),
        Set.of("Query.films", "Film.language"));

    private static EmittedCodeHarness harness;
    private static Method readsAfterFanOut;
    private static GraphQL graphQL;
    private static final AtomicReference<Boolean> answer = new AtomicReference<>();

    @BeforeAll
    static void compile() throws Exception {
        var hooks = SessionIdentityFixtures.recording();
        Map<String, TypeSpec> units = new LinkedHashMap<>();
        for (TypeSpec spec : ConnectionRuntimeClassGenerator.generate(PACKAGE, hooks,
                ConnectionKeyShape.ofTenantKey(ClassName.get(String.class)), TenantColumnFixtures.STRING_KEY_COLUMN,
                false, false, LEASES)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronConnectionInstrumentationGenerator.generate(PACKAGE, ClassName.get(String.class), hooks)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.generate()) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        readsAfterFanOut = harness.load(SCHEMA_PACKAGE + ".OwnedConnections")
            .getMethod("readsAfterFanOut", DataFetchingEnvironment.class);

        DataFetcher<List<Object>> films = env -> {
            answer.set((Boolean) readsAfterFanOut.invoke(null, env));
            return List.of();
        };
        var wiring = RuntimeWiring.newRuntimeWiring()
            .type("Query", b -> b.dataFetcher("films", films))
            .type(TypeRuntimeWiring.newTypeWiring("Credited").typeResolver(env -> null))
            .build();
        graphQL = GraphQL.newGraphQL(new SchemaGenerator()
            .makeExecutableSchema(new SchemaParser().parse(SDL), wiring)).build();
    }

    @AfterAll
    static void close() {
        if (harness != null) {
            harness.close();
        }
    }

    private static boolean readsAfter(String query) {
        answer.set(null);
        var result = graphQL.execute(query);
        assertThat(result.getErrors()).isEmpty();
        assertThat(answer.get()).as("the fanned field's fetcher ran").isNotNull();
        return answer.get();
    }

    @Test
    void nothingThatReadsSelected_releases() {
        assertThat(readsAfter("{ films { title actors { name } } }")).isFalse();
    }

    @Test
    void aReaderSelectedDirectly_holds() {
        assertThat(readsAfter("{ films { title inventories { id } } }")).isTrue();
    }

    @Test
    void aReaderBelowAProjection_holds() {
        assertThat(readsAfter("{ films { actors { servedBy } } }")).isTrue();
    }

    @Test
    void aReaderBelowANestingType_holds() {
        assertThat(readsAfter("{ films { stock { scenes { no } } } }")).isTrue();
    }

    @Test
    void aReaderOnlyBelowAMinter_releases() {
        assertThat(readsAfter("{ films { language { name servedBy } } }")).isFalse();
    }

    @Test
    void aReaderUnderOneOfSeveralObjectTypes_holds() {
        assertThat(readsAfter("{ films { credits { name servedBy } } }")).isTrue();
    }

    @Test
    void aReaderSkippedByTheRequest_releases() {
        assertThat(readsAfter("{ films { title inventories @skip(if: true) { id } } }")).isFalse();
    }
}
