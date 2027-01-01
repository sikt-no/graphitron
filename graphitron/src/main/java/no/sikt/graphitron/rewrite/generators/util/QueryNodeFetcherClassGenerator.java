package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.NodeQuery;
import no.sikt.graphitron.emit.QueryNodeEmitter;
import no.sikt.graphitron.model.read.StoreHandle;

import javax.lang.model.element.Modifier;
import java.util.List;

/**
 * Generates the {@code QueryNodeFetcher} class, the runtime dispatcher for the Relay
 * {@code Query.node(id: ID!): Node} and {@code Query.nodes(ids: [ID!]!)} fields.
 *
 * <p>The emitted class lives next to the per-type {@code *Fetchers} classes for discoverability. Its
 * reads are {@link QueryNodeEmitter}'s, from the nodes this subgraph serves by id ({@link NodeQuery}):
 * each id is judged, decoded over its node's key and loaded through a loader per (field path, node type,
 * connection key) whose batch runs one {@code VALUES} join over the node's table. Query.node and
 * federation {@code _entities} are resolved apart, so nothing here calls the entity dispatch. This class
 * holds the emitted class's names and the {@code Node} type resolver every read's synthetic typename column
 * feeds; the emitter queries the store for everything else it needs.
 *
 * <p>Whether the class is emitted at all is {@link no.sikt.graphitron.emit.NodeFetcherQuery}'s to say.
 */
public class QueryNodeFetcherClassGenerator {

    public static final String CLASS_NAME                = "QueryNodeFetcher";
    public static final String DISPATCH_METHOD           = "getNode";
    public static final String DISPATCH_NODES_METHOD     = "getNodes";
    public static final String REGISTER_RESOLVER_METHOD  = "registerTypeResolver";
    /**
     * Synthetic result-set column carrying the participant typename, the alias every node read
     * projects and {@link #nodeTypeResolverRegistration} reads: {@link QueryNodeEmitter#TYPENAME_COLUMN},
     * the emitter spelling its own vocabulary. The {@code __}-wrapping keeps it apart from
     * consumer-controlled table columns; it reaches generated code as a string literal, so the
     * dunder-identifier meta-test ({@code GeneratedSourcesLintTest.emittedSourcesHaveNoDunderIdentifiers}) leaves it alone.
     */
    public static final String TYPENAME_COLUMN           = QueryNodeEmitter.TYPENAME_COLUMN;
    public static final String NODE_INTERFACE_NAME       = "Node";

    private static final ClassName RECORD                 = ClassName.get("org.jooq", "Record");
    private static final ClassName CODE_REGISTRY_BLDR     = ClassName.get("graphql.schema", "GraphQLCodeRegistry", "Builder");

    /**
     * The statement registering the {@code Node} interface's {@code TypeResolver} on a
     * {@code codeRegistry} in scope: it reads the synthetic {@code __typename} column every node read
     * projects. One spelling for {@link #REGISTER_RESOLVER_METHOD} and for a schema class whose
     * graph serves no node by id, which registers it without this class.
     */
    public static CodeBlock nodeTypeResolverRegistration() {
        return CodeBlock.of("codeRegistry.typeResolver($S, env -> {\n"
            + "    $T record = ($T) env.getObject();\n"
            + "    if (record == null) return null;\n"
            + "    String typeName = (String) record.get($S);\n"
            + "    return typeName == null ? null : env.getSchema().getObjectType(typeName);\n"
            + "})", NODE_INTERFACE_NAME, RECORD, RECORD, TYPENAME_COLUMN);
    }

    /**
     * The {@code QueryNodeFetcher} class: its constructor, the {@code Node} type resolver's registration, and
     * the members {@link QueryNodeEmitter} reads off {@code store}.
     */
    public static List<TypeSpec> generate(StoreHandle store) {
        var spec = TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Runtime dispatcher for the Relay {@code Query.node(id:)} and\n"
                + "{@code Query.nodes(ids:)} fields. See\n"
                + "{@link QueryNodeFetcherClassGenerator} for emission semantics.\n")
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(registerResolver())
            .addMethods(QueryNodeEmitter.members(store, DISPATCH_METHOD, DISPATCH_NODES_METHOD));
        return List.of(spec.build());
    }

    /**
     * Type resolver for the Relay Node interface. Reads the synthetic {@code __typename} column
     * (projected by every dispatcher select arm) and routes the result to the matching concrete
     * {@code GraphQLObjectType}. Registered on {@code GraphQLCodeRegistry} as
     * {@code .typeResolver("Node", ...)} by {@code GraphitronSchema.build()}.
     */
    private static MethodSpec registerResolver() {
        return MethodSpec.methodBuilder(REGISTER_RESOLVER_METHOD)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(CODE_REGISTRY_BLDR, "codeRegistry")
            .addJavadoc("Registers the {@code Node} interface's {@code TypeResolver} on the\n"
                + "shared {@code GraphQLCodeRegistry.Builder}. Reads the synthetic\n"
                + "{@code __typename} column projected by {@link #" + DISPATCH_METHOD + "}.\n")
            .addStatement(nodeTypeResolverRegistration())
            .build();
    }
}
