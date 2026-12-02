package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQL;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A generated connection class's {@code readsPage}, compiled as a consumer compiles it and called from
 * a field's fetcher under real graphql-java execution, so the selection it reads is the merged one a
 * producer sees: the page is read unless every field selected on the connection is one whose position
 * the store states page-free (the count, the facets) or {@code __typename}. The connections are
 * written out here rather than read from a fact document because they include shapes no store
 * holds: a page-free field not named {@code totalCount}, and the facets beside the count.
 */
@UnitTier
class ConnectionReadsPageTest {

    private static final String PKG = "readspage";

    private static final String SDL = """
        type Query {
          books: BooksConnection
          sized: SizedConnection
          plain: PlainConnection
        }
        type BooksConnection {
          edges: [BooksEdge]
          nodes: [String]
          pageInfo: PageInfo
          totalCount: Int
          facets: String
          label: String
        }
        type SizedConnection {
          edges: [BooksEdge]
          size: Int
        }
        type PlainConnection {
          edges: [BooksEdge]
          pageInfo: PageInfo
        }
        type BooksEdge {
          node: String
          cursor: String
        }
        type PageInfo {
          hasNextPage: Boolean
        }
        """;

    private static EmittedCodeHarness harness;
    private static GraphQL graphql;
    private static final AtomicReference<Boolean> READ = new AtomicReference<>();

    @BeforeAll
    static void compileAndWire() throws Exception {
        var shapes = new ConnectionsQuery.Shapes(
            List.of(
                // label is an author-added field filling no position.
                new ConnectionsQuery.Connection("BooksConnection", "BooksEdge", Map.of(
                    "edges", "EDGES", "nodes", "NODES", "pageInfo", "PAGE_INFO",
                    "totalCount", "TOTAL_COUNT", "facets", "FACETS"), "BooksConnectionFacets",
                    new TreeSet<>(List.of("totalCount", "facets"))),
                // The count field is not called totalCount: the store's page-free fields are named
                // by the field, so nothing reads a name.
                new ConnectionsQuery.Connection("SizedConnection", "BooksEdge", Map.of(
                    "edges", "EDGES", "size", "TOTAL_COUNT"), null, new TreeSet<>(List.of("size"))),
                // No page-free field at all.
                new ConnectionsQuery.Connection("PlainConnection", "BooksEdge", Map.of(
                    "edges", "EDGES", "pageInfo", "PAGE_INFO"), null, new TreeSet<>())),
            List.of(new ConnectionsQuery.Edge("BooksEdge", Map.of("node", "NODE", "cursor", "CURSOR"))));
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get(PKG + ".util", PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(PKG + ".util", "Facets"),
            ClassName.get(PKG + ".schema", "ErrorRouter"));
        var units = new HashMap<String, TypeSpec>();
        for (TypeSpec spec : ConnectionsEmitter.emit(shapes, PKG, runtime)) {
            units.put(PKG + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : PageInfoClassGenerator.generate()) {
            units.put(PKG + ".util." + spec.name(), spec);
        }
        var mod = new Modifier[] {Modifier.PUBLIC, Modifier.STATIC};
        units.put(PKG + ".util.Facets", TypeSpec.classBuilder("Facets")
            .addModifiers(Modifier.PUBLIC)
            .addType(TypeSpec.classBuilder("BooksConnectionFacets").addModifiers(mod).build())
            .build());
        units.put(PKG + ".schema.ErrorRouter", TypeSpec.classBuilder("ErrorRouter")
            .addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("surfaceClientErrorOrRedact")
                .addModifiers(mod)
                .returns(Object.class)
                .addParameter(Throwable.class, "thrown")
                .addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return null")
                .build())
            .build());
        harness = EmittedCodeHarness.compileStrictly(units);

        var outer = harness.load(PKG + ".util." + ConnectionsEmitter.CLASS_NAME);
        var wiring = RuntimeWiring.newRuntimeWiring();
        wiring.type("Query", type -> {
            for (var field : List.of("books", "sized", "plain")) {
                var connection = field.substring(0, 1).toUpperCase() + field.substring(1) + "Connection";
                Method readsPage = readsPage(outer, connection);
                type.dataFetcher(field, env -> {
                    READ.set((Boolean) readsPage.invoke(null, env));
                    return null;
                });
            }
            return type;
        });
        graphql = GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(
            new SchemaParser().parse(SDL), wiring.build())).build();
    }

    @AfterAll
    static void close() throws Exception {
        harness.close();
    }

    private static Method readsPage(Class<?> outer, String connection) {
        try {
            return Arrays.stream(outer.getClasses()).filter(c -> c.getSimpleName().equals(connection))
                .findFirst().orElseThrow().getMethod("readsPage", DataFetchingEnvironment.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(connection + " has no readsPage", e);
        }
    }

    private static boolean readsPage(String query) {
        READ.set(null);
        var result = graphql.execute(query);
        assertThat(result.getErrors()).as(query).isEmpty();
        assertThat(READ.get()).as("the fetcher ran for " + query).isNotNull();
        return READ.get();
    }

    @Test
    void theCountAloneReadsNoPage() {
        assertThat(readsPage("{ books { totalCount } }")).isFalse();
    }

    @Test
    void theFacetsAloneReadNoPage() {
        assertThat(readsPage("{ books { facets } }")).isFalse();
    }

    @Test
    void typenameBesideTheCountReadsNoPage() {
        assertThat(readsPage("{ books { __typename totalCount facets } }")).isFalse();
    }

    @Test
    void aFragmentCarryingOnlyTheCountReadsNoPage() {
        assertThat(readsPage("{ books { ...count } } fragment count on BooksConnection { totalCount }"))
            .isFalse();
        assertThat(readsPage("{ books { ... on BooksConnection { totalCount } } }")).isFalse();
    }

    @Test
    void edgesNodesAndPageInfoEachReadThePage() {
        assertThat(readsPage("{ books { totalCount edges { cursor } } }")).isTrue();
        assertThat(readsPage("{ books { totalCount nodes } }")).isTrue();
        assertThat(readsPage("{ books { totalCount pageInfo { hasNextPage } } }")).isTrue();
    }

    @Test
    void aFieldFillingNoPositionReadsThePage() {
        assertThat(readsPage("{ books { totalCount label } }")).isTrue();
    }

    @Test
    void aFragmentCarryingAPageFieldReadsThePage() {
        assertThat(readsPage("{ books { totalCount ...rows } } fragment rows on BooksConnection { nodes }"))
            .isTrue();
    }

    @Test
    void thePageFreeFieldsAreTheStoresNotTheNames() {
        assertThat(readsPage("{ sized { size } }")).isFalse();
        assertThat(readsPage("{ sized { size edges { node } } }")).isTrue();
    }

    @Test
    void aTypeWithNoPageFreeFieldAlwaysReadsThePage() {
        assertThat(readsPage("{ plain { __typename } }")).isTrue();
        assertThat(readsPage("{ plain { pageInfo { hasNextPage } } }")).isTrue();
    }
}
