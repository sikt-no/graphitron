package no.sikt.graphitron.rewrite.generators.schema;

import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.ScalarTypeResolver;
import no.sikt.graphitron.model.schema.OneOfDirectiveSdl;
import no.sikt.graphitron.rewrite.generators.MultiTablePolymorphicEmitter;
import no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.GraphitronType.ErrorType;
import no.sikt.graphitron.rewrite.model.GraphitronType.InterfaceType;
import no.sikt.graphitron.rewrite.model.GraphitronType.NodeType;
import no.sikt.graphitron.rewrite.model.GraphitronType.TableInterfaceType;
import no.sikt.graphitron.rewrite.model.GraphitronType.UnionType;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.rewrite.model.ScalarResolution;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Generates {@code GraphitronSchema.java} in {@code <outputPackage>.rewrite.schema}. This is the
 * internal schema assembler invoked by the emitted {@code Graphitron} facade. Its single
 * {@code build(Consumer<GraphQLSchema.Builder> customizer)} method:
 *
 * <ol>
 *   <li>Creates a {@link graphql.schema.GraphQLCodeRegistry.Builder} and registers on it the
 *       data fetchers and {@code TypeResolver}s for the emitted types (one
 *       {@code registerFetchers} call per emitted type that owns data fetchers).</li>
 *   <li>Creates a {@link graphql.schema.GraphQLSchema.Builder}. Routes the types the schema binds
 *       to its operations, whatever their names, through the corresponding
 *       {@code .query(...)} / {@code .mutation(...)} / {@code .subscription(...)} entry points; passes every other emitted type through {@code .additionalType(...)}.</li>
 *   <li>Attaches the code registry via {@code .codeRegistry(GraphQLCodeRegistry)}. User
 *       customizers that need to append to the registry must use the
 *       {@code .codeRegistry(UnaryOperator)} overload on the schema builder; see
 *       {@link no.sikt.graphitron.rewrite.generators.schema.GraphitronFacadeGenerator
 *       GraphitronFacadeGenerator} javadoc.</li>
 *   <li>Invokes the user's {@code customizer} on the schema builder to register extra types
 *       or additional directives.</li>
 *   <li>Calls {@code .build()} and returns the result.</li>
 * </ol>
 *
 * <p>Method body shape: one local {@code schemaBuilder} variable plus one statement per
 * registered element (root types, additional types, scalars, directive definitions, schema
 * applied directives). Non-trivial sub-values (scalars, directive definitions,
 * schema-level applied directives) reach the schemaBuilder through {@code private static}
 * factory methods on the emitted class, allocated by {@link HelperMethodSink}. The shape
 * keeps chain depth on every emitted expression-statement O(1) regardless of schema element
 * count; this guards against the chained-call attribution stack overflow that a single deep
 * fluent chain triggers in incremental {@code javac} on large schemas.
 *
 * <p>Which types it registers is the published types, the ones {@link SchemaShapeEmitter} writes a
 * {@code <Name>Type} class for, so the served schema holds what the printed one does, a type nothing
 * in the schema leads to included. Scalars have no class and register here, split on how the rest of the runtime schema reaches them: the spec built-ins
 * ({@code Int}, {@code Float}, {@code String}, {@code Boolean}, {@code ID}) are referenced as
 * objects by introspection, federation-jvm and the emitted argument types, so they register as
 * the {@code graphql.Scalars} constants themselves; every other scalar is reached only by name,
 * so it registers through a factory that carries the SDL declaration's {@code @specifiedBy} and
 * surviving applied directives onto a copy of its resolved constant.
 */
public final class GraphitronSchemaClassGenerator {

    public static final String CLASS_NAME = "GraphitronSchema";

    private static final ClassName GRAPHQL_SCHEMA = ClassName.get("graphql.schema", "GraphQLSchema");
    private static final ClassName SCHEMA_BUILDER = ClassName.get("graphql.schema", "GraphQLSchema", "Builder");
    private static final ClassName CODE_REGISTRY  = ClassName.get("graphql.schema", "GraphQLCodeRegistry");
    private static final ClassName CODE_REGISTRY_BLDR = ClassName.get("graphql.schema", "GraphQLCodeRegistry", "Builder");

    /**
     * Synthetic result-set column carrying the participant typename, read off the jOOQ
     * {@code Record} inside the emitted polymorphic {@code typeResolver}. The writer is
     * {@link MultiTablePolymorphicEmitter}; the literal's one home is
     * {@link no.sikt.graphitron.command.ReservedAliases#TYPENAME} and this constant is this
     * generator's read of it. Distinct from the federation {@code _entities} resolver below,
     * which reads the GraphQL introspection {@code __typename} straight off the gateway's
     * representation map (a different namespace; see that site's note).
     */
    private static final String TYPENAME_COLUMN = no.sikt.graphitron.command.ReservedAliases.TYPENAME;

    private GraphitronSchemaClassGenerator() {}

    /**
     * Renders {@code GraphitronSchema} over {@code publishedTypes}: the types {@code assembled}
     * binds to its operations go through the root entry points and every other one through
     * {@code .additionalType(...)}. {@code typesWithFetchers} are the types whose class carries a
     * {@code registerFetchers} method, each of which gets a call. Scalars are registered through spec
     * built-in constants or per-scalar factory helpers, having no class of their own.
     *
     * <p>{@code connections} is the store-rendered {@code Connections} class where the run wrote
     * one: it registers every connection and edge field itself, so the schema class calls its
     * {@code register} once. {@code null} for a run without a connection type. {@code vouchers} is
     * the store-rendered {@code Vouchers} class where the graph issues, registering every voucher
     * field the same way; {@code null} otherwise. {@code generatedScalars} is the store-rendered
     * {@code GeneratedScalars} class where the graph declares a generated scalar: it registers
     * {@code generatedScalarNames} itself, so the schema class calls its {@code register} once and its
     * own scalar loop leaves those names to it; {@code null} and empty for a graph declaring none.
     * {@code entityDispatch} says the plan committed the entity dispatch, which a federation-linked
     * build's {@code _entities} then resolves through. Each {@code @error} type's constant construct
     * fields, as {@code constructs} states them, are registered to the fetcher its fetchers class renders.
     */
    public static List<TypeSpec> generate(GraphitronSchema schema, GraphQLSchema assembled,
                                          List<no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType> publishedTypes,
                                          java.util.Set<String> typesWithFetchers,
                                          String outputPackage, boolean federationLink, ClassName connections,
                                          ClassName vouchers, ClassName generatedScalars,
                                          java.util.Set<String> generatedScalarNames, boolean entityDispatch,
                                          no.sikt.graphitron.emit.ConstructEmission constructs,
                                          Map<String, Map<String, String>> joinedRoutes) {
        String schemaPackage = outputPackage + ".schema";

        var rootEntryPoints = new java.util.LinkedHashMap<String, String>();
        if (assembled.getQueryType() != null) {
            rootEntryPoints.put("query", assembled.getQueryType().getName());
        }
        if (assembled.getMutationType() != null) {
            rootEntryPoints.put("mutation", assembled.getMutationType().getName());
        }
        if (assembled.getSubscriptionType() != null) {
            rootEntryPoints.put("subscription", assembled.getSubscriptionType().getName());
        }
        var additionalTypeNames = publishedTypes.stream()
            .map(no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType::name)
            .filter(name -> !rootEntryPoints.containsValue(name))
            .sorted()
            .toList();

        var builderType = ClassName.get("graphql.schema", "GraphQLSchema", "Builder");
        var customizerType = ParameterizedTypeName.get(
            ClassName.get(Consumer.class),
            builderType);

        var sink = new HelperMethodSink();
        var body = CodeBlock.builder()
            .addStatement("$T codeRegistry = $T.newCodeRegistry()", CODE_REGISTRY_BLDR, CODE_REGISTRY);

        var sortedFetcherTypes = new ArrayList<>(typesWithFetchers);
        sortedFetcherTypes.sort(Comparator.naturalOrder());
        for (String name : sortedFetcherTypes) {
            body.addStatement("$T.registerFetchers(codeRegistry)", ClassName.get(schemaPackage, name + "Type"));
        }
        if (connections != null) {
            body.addStatement("$T.register(codeRegistry)", connections);
        }
        if (vouchers != null) {
            body.addStatement("$T.register(codeRegistry)", vouchers);
        }

        // Node interface TypeResolver, wherever the interface has an implementing node. Routes via
        // the synthetic __typename column every dispatch arm projects. A graph serving Query.node
        // registers it through QueryNodeFetcher; one whose nodes this subgraph resolves none of has
        // no such class, and registers the same resolver here.
        boolean hasNodeTypes = schema.types().values().stream().anyMatch(t -> t instanceof NodeType);
        boolean servesNodes = schema.types().values().stream()
            .anyMatch(t -> t instanceof NodeType node && node.resolvable());
        // The interfaces and unions given a resolver; every other published one gets one below.
        var resolved = new java.util.HashSet<String>();
        if (servesNodes || hasNodeTypes) {
            resolved.add("Node");
        }
        if (servesNodes) {
            var queryNodeFetcher = ClassName.get(outputPackage + ".fetchers",
                QueryNodeFetcherClassGenerator.CLASS_NAME);
            body.addStatement("$T.$L(codeRegistry)", queryNodeFetcher,
                QueryNodeFetcherClassGenerator.REGISTER_RESOLVER_METHOD);
        } else if (hasNodeTypes) {
            body.addStatement(QueryNodeFetcherClassGenerator.nodeTypeResolverRegistration());
        }

        // TableInterfaceType TypeResolvers — one per discriminated single-table interface.
        var JOOQ_DSL    = ClassName.get("org.jooq.impl", "DSL");
        var JOOQ_RECORD = ClassName.get("org.jooq", "Record");
        schema.types().entrySet().stream()
            .filter(e -> e.getValue() instanceof TableInterfaceType)
            .sorted(Map.Entry.comparingByKey())
            .forEach(e -> {
                var tit = (TableInterfaceType) e.getValue();
                var routes = new java.util.LinkedHashMap<String, String>();
                tit.participants().stream()
                    .filter(p -> p instanceof ParticipantRef.TableBacked tb && tb.discriminatorValue() != null)
                    .map(p -> (ParticipantRef.TableBacked) p)
                    .forEach(p -> routes.putIfAbsent(p.discriminatorValue(), p.typeName()));
                // A participant on a table of its own the page read looks up, which the walk does not
                // hold as a participant, routes by its value all the same.
                joinedRoutes.getOrDefault(tit.name(), Map.of()).forEach(routes::putIfAbsent);
                if (routes.isEmpty()) return;
                resolved.add(tit.name());
                var cb = CodeBlock.builder();
                cb.add("codeRegistry.typeResolver($S, env -> {\n", tit.name()).indent();
                cb.addStatement("$T record = ($T) env.getObject()", JOOQ_RECORD, JOOQ_RECORD);
                // Route off the synthetic discriminator alias the interface emission projects
                // (render/DiscriminatedTableFragments), not the raw discriminator column name:
                // when the interface exposes the discriminator as a queryable field, the real column is
                // also projected by the participant $project, and a bare read of the column name matches
                // both ambiguously. The alias is distinct from any real column, so the read is unambiguous.
                cb.addStatement("String discriminatorValue = record.get($T.field($T.name($S)), String.class)",
                    JOOQ_DSL, JOOQ_DSL, MultiTablePolymorphicEmitter.DISCRIMINATOR_COLUMN);
                cb.add("return switch (discriminatorValue) {\n").indent();
                routes.forEach((value, type) ->
                    cb.add("case $S -> env.getSchema().getObjectType($S);\n", value, type));
                cb.add("default -> null;\n");
                cb.unindent().add("};\n");
                cb.unindent().add("});\n");
                body.add(cb.build());
            });

        // Plain InterfaceType / UnionType TypeResolvers — read the synthetic __typename column
        // projected by the multi-table polymorphic emitter's stage-1 narrow union. The Node interface is
        // registered separately via QueryNodeFetcher.registerTypeResolver above; skip it here
        // so we don't double-register. Federation's _Entity union is injected by
        // Federation.transform() after schemaBuilder.build(), so it does not appear in
        // schema.types() and needs no explicit skip. @error-only unions/interfaces are
        // registered separately below: their runtime sources are throwables and
        // GraphQLErrors, never jOOQ records, so they can't read a __typename column.
        schema.types().entrySet().stream()
            .filter(e -> e.getValue() instanceof InterfaceType || e.getValue() instanceof UnionType)
            .filter(e -> !"Node".equals(e.getKey()))
            .filter(e -> !isErrorOnlyPolymorphic(e.getValue(), schema))
            .sorted(Map.Entry.comparingByKey())
            .forEach(e -> {
                resolved.add(e.getKey());
                var cb = CodeBlock.builder();
                cb.add("codeRegistry.typeResolver($S, env -> {\n", e.getKey()).indent();
                cb.addStatement("$T record = ($T) env.getObject()", JOOQ_RECORD, JOOQ_RECORD);
                cb.addStatement("if (record == null) return null");
                cb.addStatement("String typeName = record.get($T.field($T.name($S)), String.class)",
                    JOOQ_DSL, JOOQ_DSL, TYPENAME_COLUMN);
                cb.addStatement("return typeName == null ? null : env.getSchema().getObjectType(typeName)");
                cb.unindent().add("});\n");
                body.add(cb.build());
            });

        // @error-only union/interface TypeResolvers. The runtime source for each entry in a
        // payload's errors list is the matched object itself (Throwable for GENERIC/DATABASE
        // handlers, GraphQLError for VALIDATION); no developer-supplied data class. Each such
        // union or interface gets a resolver that re-runs the participants' own dispatch
        // mappings against the source, so it agrees with dispatch by construction.
        schema.types().entrySet().stream()
            .filter(e -> e.getValue() instanceof InterfaceType || e.getValue() instanceof UnionType)
            .filter(e -> isErrorOnlyPolymorphic(e.getValue(), schema))
            .sorted(Map.Entry.comparingByKey())
            .forEach(e -> {
                resolved.add(e.getKey());
                body.add(buildErrorPolymorphicResolver(e.getKey(), outputPackage));
            });

        // graphql-java requires a resolver of every interface and union it is handed. One with none
        // above has no value a fetcher here could answer with, no field returning it or no type of
        // this schema's being one, so its resolver names no type. A customizer may put its own in its place.
        publishedTypes.stream()
            .filter(t -> t.kind() == no.sikt.graphitron.emit.PublishedTypeQuery.Kind.INTERFACE
                || t.kind() == no.sikt.graphitron.emit.PublishedTypeQuery.Kind.UNION)
            .map(no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType::name)
            .filter(name -> !resolved.contains(name))
            .forEach(name -> body.addStatement("codeRegistry.typeResolver($S, env -> null)", name));

        // Per-@error-type path/message DataFetchers. The SDL grammar restricts
        // @error types to {path: [String!]!, message: String!}; the @error type's source
        // class can be a Throwable (no getPath()) or a GraphQLError (has getPath()/getMessage()).
        // Synthesize the path field from the GraphQL execution context for non-GraphQLError
        // sources so the schema's non-null contract holds regardless of handler kind. Message
        // routes universally through getMessage(), defined on both Throwable and GraphQLError.
        schema.types().entrySet().stream()
            .filter(e -> e.getValue() instanceof ErrorType)
            .sorted(Map.Entry.comparingByKey())
            .forEach(e -> body.add(buildErrorTypeFieldFetchers(
                (ErrorType) e.getValue(), schema.errorFieldReads(e.getKey()), constructs.constantsOn(e.getKey()),
                outputPackage)));

        body.addStatement("$T schemaBuilder = $T.newSchema()", SCHEMA_BUILDER, GRAPHQL_SCHEMA);

        rootEntryPoints.forEach((entryPoint, name) ->
            body.addStatement("schemaBuilder.$L($T.type())", entryPoint, ClassName.get(schemaPackage, name + "Type")));
        for (String name : additionalTypeNames) {
            body.addStatement("schemaBuilder.additionalType($T.type())", ClassName.get(schemaPackage, name + "Type"));
        }
        // Built-in GraphQL scalars aren't auto-registered on a programmatic schema. The
        // classifier resolves every SDL scalar through ScalarTypeResolver, and the resulting
        // ScalarType variants, one for every scalar the emitted schema holds, drive the
        // registration here.
        //
        // Registration splits on how the rest of the runtime schema reaches the scalar.
        // The spec built-ins are identity-bound: introspection, federation-jvm and the
        // applied-directive argument types reference Scalars.GraphQLString and its siblings as
        // objects, so the registered scalar must be that constant (a copy beside it fails
        // schema build as a redefinition). Every other scalar is name-bound: generated code
        // reaches it only through typeRef(name), so it registers through a per-scalar factory
        // that copies the resolved constant (or, for a Synthesised scalar, builds one under the
        // SDL name borrowing its coercing) and carries the SDL declaration's @specifiedBy and
        // surviving applied directives, read off the same form SchemaSdlEmitter prints.
        //
        // This filter is the registered set GraphitronSchemaBuilder's reference-closure guard
        // re-derives to check that every scalar the emitted forms reference lands here. Without a
        // registration command row to join against, the two agree by inspection: change one and
        // change the other. A generated scalar is the store-rendered unit's to register, so the loop
        // leaves it out and the unit's register call below adds it; the guard counts it registered.
        var scalarTypes = schema.types().values().stream()
            .filter(t -> t instanceof no.sikt.graphitron.rewrite.model.GraphitronType.ScalarType)
            .map(t -> (no.sikt.graphitron.rewrite.model.GraphitronType.ScalarType) t)
            .filter(s -> !s.name().startsWith("_"))
            .filter(s -> !generatedScalarNames.contains(s.name()))
            .sorted(Comparator.comparing(no.sikt.graphitron.rewrite.model.GraphitronType.ScalarType::name))
            .toList();
        for (var scalar : scalarTypes) {
            if (ScalarTypeResolver.isSpecBuiltIn(scalar.name())
                    && scalar.resolution() instanceof ScalarResolution.Resolved r) {
                body.addStatement("schemaBuilder.additionalType($T.$L)", r.scalarConstantOwner(), r.scalarConstantField());
                continue;
            }
            var form = EmittedForms.of(assembled, scalar.name(), GraphQLScalarType.class);
            String helper = sink.addScalar(scalar, form);
            body.addStatement("schemaBuilder.additionalType($L())", helper);
        }
        if (generatedScalars != null) {
            body.addStatement("$T.register(schemaBuilder)", generatedScalars);
        }
        for (var dir : DirectiveDefinitionEmitter.definitions(assembled)) {
            if (DirectiveDefinitionEmitter.isSeededByGraphqlJava(dir)) {
                continue;
            }
            String helper = sink.addDirectiveDefinition(dir);
            body.addStatement("schemaBuilder.additionalDirective($L())", helper);
        }
        AppliedDirectiveEmitter.emitSchemaApplications(body, "schemaBuilder", assembled, sink);
        body.addStatement("schemaBuilder.codeRegistry(codeRegistry.build())");

        var classBuilder = TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL);

        if (federationLink) {
            // One-arg form delegates to two-arg form.
            var oneArgMethod = MethodSpec.methodBuilder("build")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(GRAPHQL_SCHEMA)
                .addParameter(customizerType, "customizer")
                .addStatement("return build(customizer, fed -> {})")
                .build();

            // Two-arg form: base schema + federation post-step.
            var FEDERATION         = ClassName.get("com.apollographql.federation.graphqljava", "Federation");
            var SCHEMA_TRANSFORMER = ClassName.get("com.apollographql.federation.graphqljava", "SchemaTransformer");
            var fedCustomizerType  = ParameterizedTypeName.get(ClassName.get(Consumer.class), SCHEMA_TRANSFORMER);

            var twoArgBody = CodeBlock.builder().add(body.build());
            twoArgBody.addStatement("schemaCustomizer.accept(schemaBuilder)");
            twoArgBody.addStatement("$T base = schemaBuilder.build()", GRAPHQL_SCHEMA);
            if (entityDispatch) {
                var ENTITY_DISPATCH = ClassName.get(outputPackage + ".util",
                    no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.CLASS_NAME);
                twoArgBody.add(
                    "$T fb = $T.transform(base)\n", SCHEMA_TRANSFORMER, FEDERATION).indent()
                    .add(".setFederation2(true)\n")
                    .add(".resolveEntityType($T::$L)\n", ENTITY_DISPATCH,
                        no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.RESOLVE_TYPE_METHOD)
                    .add(".fetchEntities($T::$L);\n", ENTITY_DISPATCH,
                        no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.FETCH_ENTITIES_METHOD)
                    .unindent();
            } else {
                // No classified entities; keep the placeholder fetcher so federation still
                // wraps the schema cleanly. _entities([]) returns []; _entities([rep])
                // surfaces federation's "entity resolution failed" since the placeholder
                // returns an empty list.
                twoArgBody.add(
                    "$T fb = $T.transform(base)\n", SCHEMA_TRANSFORMER, FEDERATION).indent()
                    .add(".setFederation2(true)\n")
                    .add(".resolveEntityType(env -> {\n").indent()
                        .addStatement("Object rep = env.getObject()")
                        .addStatement("if (!(rep instanceof java.util.Map<?, ?> m)) return null")
                        // The federation gateway's entity representation is a wire-format map keyed
                        // by the GraphQL introspection __typename meta-field (federation spec), not
                        // the synthetic SQL TYPENAME_COLUMN above; left as the literal field name.
                        .addStatement("Object tn = m.get(\"__typename\")")
                        .addStatement("return tn != null ? env.getSchema().getObjectType(tn.toString()) : null")
                        .unindent().add("})\n")
                    .add(".fetchEntities(env -> java.util.List.of());\n")
                    .unindent();
            }
            twoArgBody.addStatement("federationCustomizer.accept(fb)");
            // SchemaTransformer.build bakes the _Service.sdl value via
            // ServiceSDLPrinter.generateServiceSDLV2, which strips the spec-built-in @oneOf
            // definition. When the schema uses @oneOf, route the returned schema through the
            // generated OneOfDirectiveSdl helper to reinstate the definition on the served SDL;
            // otherwise emit the plain return verbatim.
            if (OneOfDirectiveSdl.usesOneOf(assembled)) {
                var ONE_OF_SDL = ClassName.get(outputPackage + ".util",
                    no.sikt.graphitron.rewrite.generators.util.OneOfDirectiveSdlGenerator.CLASS_NAME);
                twoArgBody.addStatement("return $T.$L(fb.build())", ONE_OF_SDL,
                    no.sikt.graphitron.rewrite.generators.util.OneOfDirectiveSdlGenerator.WITH_ONE_OF_DEFINITION_METHOD);
            } else {
                twoArgBody.addStatement("return fb.build()");
            }

            var twoArgMethod = MethodSpec.methodBuilder("build")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(GRAPHQL_SCHEMA)
                .addParameter(customizerType, "schemaCustomizer")
                .addParameter(fedCustomizerType, "federationCustomizer")
                .addJavadoc("Builds the schema and wraps it with {@code Federation.transform}.\n"
                    + "The {@code federationCustomizer} receives the pre-configured\n"
                    + "{@link $T} builder after Graphitron's defaults are attached;\n"
                    + "call {@code .fetchEntities(...)} to override the default no-op fetcher.\n"
                    + "Do not call {@code .build()} from the customizer.\n", SCHEMA_TRANSFORMER)
                .addCode(twoArgBody.build())
                .build();

            classBuilder.addMethod(oneArgMethod).addMethod(twoArgMethod);
        } else {
            body.addStatement("customizer.accept(schemaBuilder)");
            body.addStatement("return schemaBuilder.build()");

            var buildMethod = MethodSpec.methodBuilder("build")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(GRAPHQL_SCHEMA)
                .addParameter(customizerType, "customizer")
                .addCode(body.build())
                .build();
            classBuilder.addMethod(buildMethod);
        }
        sink.contributeTo(classBuilder);

        return List.of(classBuilder.build());
    }


    /**
     * True for a {@link UnionType} or {@link InterfaceType} whose participants are all classified
     * as {@link ErrorType}. Used to fork the TypeResolver emission: jOOQ-record-backed
     * polymorphic types read a {@code __typename} column; @error-only polymorphic types re-run
     * their members' dispatch mappings against the source.
     *
     * <p>A polymorphic type with mixed @error and non-@error participants does not occur in
     * practice: the carrier classifier only lifts a payload's errors-shaped field to
     * {@code ErrorsField} when every member is @error (see {@code FieldBuilder.liftToErrorsField}),
     * and the SDL grammar disallows polymorphic types whose members can't be jOOQ-record-backed
     * either. This helper returns false for the empty-participant case (degenerate types).
     */
    static boolean isErrorOnlyPolymorphic(GraphitronType type, GraphitronSchema schema) {
        List<ParticipantRef> participants = switch (type) {
            case UnionType u -> u.participants();
            case InterfaceType i -> i.participants();
            default -> List.of();
        };
        if (participants.isEmpty()) return false;
        for (var p : participants) {
            if (!(schema.type(p.typeName()) instanceof ErrorType)) return false;
        }
        return true;
    }

    /**
     * Emits the {@code codeRegistry.typeResolver(...)} call for an @error-only union or interface:
     * it asks {@code ErrorMappings.typeOf<Container>} ({@link ErrorMappingsClassGenerator#typeChoiceMethodName})
     * which member the source resolves to, the one type choice an {@code @outbox(on: ERROR)}
     * companion also makes, so the response and the failure message cannot name different types.
     */
    private static CodeBlock buildErrorPolymorphicResolver(String typeName, String outputPackage) {
        var mappings = ErrorMappingsClassGenerator.mappingsClass(outputPackage);
        var cb = CodeBlock.builder();
        cb.add("codeRegistry.typeResolver($S, env -> {\n", typeName).indent();
        cb.addStatement("String name = $T.$L(env.getObject(), env.getGraphQLContext())", mappings,
            ErrorMappingsClassGenerator.typeChoiceMethodName(typeName));
        cb.addStatement("return name == null ? null : env.getSchema().getObjectType(name)");
        cb.unindent().add("});\n");
        return cb.build();
    }

    /**
     * Emits {@code codeRegistry.dataFetcher(...)} calls for one @error type, one per declared
     * field, folding over the type's per-field reads
     * ({@link no.sikt.graphitron.rewrite.model.ErrorFieldRead}). The required {@code path} and
     * {@code message} fields (both {@code [String!]!} / {@code String!}, so a missing or null value
     * would violate the schema's non-null contract) wire the reified {@code <ErrorType>Fetchers}
     * methods; an extra field registers a {@code PropertyDataFetcher} on its accessor base, so the
     * runtime read matches the classify-time accessor check, or the reified encoding method where
     * the field carries {@code @nodeId}.
     *
     * <p>The fold used to run over the type's {@code @field(name:)} overrides alone, which left an
     * extra field without one unregistered and resolving through graphql-java's default
     * {@code PropertyDataFetcher} on its SDL name. That is the same read this now emits explicitly,
     * so the registration is unchanged for those fields and the type gains the one thing the
     * override subset could not carry: a per-field wire direction.
     *
     * <ul>
     *   <li>{@code message} routes through {@code getMessage()} on the source: defined on
     *       both {@code Throwable} (for GENERIC/DATABASE handlers' matched exceptions) and
     *       {@code GraphQLError} (for VALIDATION-derived sources).</li>
     *   <li>{@code path} synthesises the value from the GraphQL execution context's path
     *       (the SDL field path where the error fired) for non-{@code GraphQLError} sources.
     *       VALIDATION sources route through {@code GraphQLError.getPath()} so the per-element
     *       paths recorded by {@code ConstraintViolations.toGraphQLError} survive intact.</li>
     * </ul>
     *
     * <p>The read bodies are reified onto {@code <ErrorType>Fetchers} by
     * {@link no.sikt.graphitron.rewrite.generators.util.ErrorTypeFetcherClassGenerator}; this site
     * only wires the {@code <ErrorType>Fetchers::path} / {@code ::message} references.
     */
    private static CodeBlock buildErrorTypeFieldFetchers(ErrorType errorType,
            List<no.sikt.graphitron.rewrite.model.ErrorFieldRead> reads,
            List<no.sikt.graphitron.emit.ConstructEmission.Constant> constants, String outputPackage) {
        String typeName       = errorType.name();
        var FIELD_COORDINATES = ClassName.get("graphql.schema", "FieldCoordinates");
        var PROPERTY_FETCHER  = ClassName.get("graphql.schema", "PropertyDataFetcher");
        var fetchersRef       = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).fetchers(typeName);
        var fetchers          = ClassName.get(fetchersRef.packageName(), fetchersRef.simpleName());
        var cb = CodeBlock.builder();
        for (var read : reads) {
            switch (read) {
                // path / message: graphitron synthesises the value, so the read is a reified
                // method on the type's own fetchers class.
                case no.sikt.graphitron.rewrite.model.ErrorFieldRead.Builtin builtin ->
                    cb.addStatement("codeRegistry.dataFetcher($T.coordinates($S, $S), $T::$L)",
                        FIELD_COORDINATES, typeName, builtin.sdlFieldName(), fetchers,
                        builtin.sdlFieldName());
                case no.sikt.graphitron.rewrite.model.ErrorFieldRead.SourceAccessor accessor -> {
                    // An encode has nowhere to go on a bare PropertyDataFetcher, so the encoding
                    // read is reified alongside path / message and wired the same way.
                    if (accessor.wire() instanceof CallSiteCompaction.NodeIdEncodeKeys) {
                        cb.addStatement("codeRegistry.dataFetcher($T.coordinates($S, $S), $T::$L)",
                            FIELD_COORDINATES, typeName, accessor.sdlFieldName(), fetchers,
                            accessor.sdlFieldName());
                    } else {
                        cb.addStatement("codeRegistry.dataFetcher($T.coordinates($S, $S), $T.fetching($S))",
                            FIELD_COORDINATES, typeName, accessor.sdlFieldName(),
                            PROPERTY_FETCHER, accessor.accessorBase());
                    }
                }
            }
        }
        // A constant construct: the record it builds, the same whatever the error, is a reified
        // read on the type's fetchers class, wired as path / message are.
        for (var constant : constants) {
            cb.addStatement("codeRegistry.dataFetcher($T.coordinates($S, $S), $T::$L)",
                FIELD_COORDINATES, typeName, constant.field(), fetchers, constant.field());
        }
        return cb.build();
    }

}
