package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.rewrite.FetcherOwnership;
import no.sikt.graphitron.rewrite.NestingReach;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.generators.FetcherEmitter;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Builds the body of {@code registerFetchers(GraphQLCodeRegistry.Builder codeRegistry)} for every
 * GraphQL object type that owns data fetchers. One entry per type; the type name is the map key
 * and the value is the method body that attaches each fetcher to the shared code registry
 * through {@link graphql.schema.FieldCoordinates}.
 *
 * <p>Every field is wired through its owning {@code <Type>Fetchers} class:
 * <ol>
 *   <li>Regular object types. {@code codeRegistry.dataFetcher(FieldCoordinates.coordinates("Film", "title"), FilmFetchers::title)}.</li>
 *   <li>Nested object types that own any fetcher — every field references into the type's own
 *       {@code <Type>Fetchers} class, as a method reference or a {@code LightFetcher}-wrapped read.</li>
 * </ol>
 *
 * <p>Connection and edge types have no body here, nor facets and facet value types: the
 * store-rendered {@code Connections} and {@code Facets} classes register their fields to their own
 * members.
 *
 * <p>The fetcher-value expressions come from {@link FetcherEmitter#bind}'s
 * {@code registrationValue()}. Output map ordering is alphabetical by type name for stable
 * generated-source diffs; the key set goes to
 * {@link GraphitronSchemaClassGenerator} so the emitted {@code GraphitronSchema.build()} invokes
 * {@code registerFetchers} on every type that has one.
 */
public final class FetcherRegistrationsEmitter {

    private static final ClassName FIELD_COORDS = ClassName.get("graphql.schema", "FieldCoordinates");

    /**
     * @param nestedTypeName            the GraphQL type name (e.g. {@code "FilmMeta"})
     * @param fields                    the nested fields a fetcher may be wired for
     *                                  ({@link NestingReach#wiredFields})
     * @param representativeParentTable first-seen parent's table; column Field references resolve
     *                                  against this table at generation time (first-occurrence-wins)
     */
    private record NestedTypeWiring(
            String nestedTypeName,
            List<? extends GraphitronField> fields,
            TableRef representativeParentTable) {}

    private FetcherRegistrationsEmitter() {}

    /** {@link #emit(GraphitronSchema, String, FetcherOwnership)}, the store owning no field. */
    public static Map<String, CodeBlock> emit(GraphitronSchema schema, String outputPackage) {
        return emit(schema, outputPackage, FetcherOwnership.NONE);
    }

    /**
     * The {@code registerFetchers} body of every type that registers a fetcher, by type name, and no
     * entry for one that registers none: whether a type's class carries the method, and whether the
     * schema class calls it, is whether it has an entry here. The fields registered are the ones
     * {@code ownership} says have a fetcher: a field the store owns is registered whatever the
     * classified model made of it, and a classified service nothing in the schema leads to is not. A
     * type nothing in the schema leads to registers none, no request reading a field of it.
     */
    public static Map<String, CodeBlock> emit(GraphitronSchema schema, String outputPackage,
            FetcherOwnership ownership) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var reach = schema.nestingReach();

        var names = new java.util.TreeSet<>(schema.types().keySet());
        names.addAll(ownership.storeRenderedTypes().keySet());
        names.addAll(ownership.storeFields().keySet());
        var result = new TreeMap<String, CodeBlock>();
        for (var name : names) {
            body(schema, name, units, outputPackage, reach, ownership)
                .ifPresent(body -> result.put(name, body));
        }
        return result;
    }

    private static Optional<CodeBlock> body(GraphitronSchema schema, String name,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage,
            NestingReach reach, FetcherOwnership ownership) {
        // A payload or a type a @construct builds is the store's whole, whatever the classified model
        // made of it.
        var payloadFields = ownership.storeRenderedTypes().get(name);
        if (payloadFields != null) {
            return Optional.of(payloadBody(name, payloadFields, fetchersClass(units, name), ownership, outputPackage));
        }
        return switch (schema.type(name)) {
            // The store-rendered Connections class registers these fields itself.
            case GraphitronType.ConnectionType ignored -> Optional.empty();
            case GraphitronType.EdgeType ignored -> Optional.empty();
            case GraphitronType.PageInfoType pageInfo -> pageInfo.declaredSpecFields().isEmpty()
                ? Optional.empty() : Optional.of(pageInfoBody(pageInfo, units));
            // Single-record DML carriers bind to a JooqTableRecordType and hold one record-sourced
            // BatchedTableField data field that needs a wired fetcher entry; a nesting target that
            // also classifies as a producer-backed result is rendered here, never as a nested body.
            case GraphitronType.TableType ignored ->
                typeBody(schema, name, units, outputPackage, ownership);
            case GraphitronType.NodeType ignored ->
                typeBody(schema, name, units, outputPackage, ownership);
            case GraphitronType.RootType ignored ->
                typeBody(schema, name, units, outputPackage, ownership);
            case GraphitronType.ResultType ignored ->
                typeBody(schema, name, units, outputPackage, ownership);
            case null, default -> reach.wiringFor(name) == null && ownership.storeFields().containsKey(name)
                // A type the classified model wires nothing of, whose fields the store renders one by one.
                ? Optional.of(payloadBody(name, ownership.storeFields().get(name), fetchersClass(units, name), ownership,
                    outputPackage))
                : nestedBody(schema, name, reach, units, outputPackage, ownership);
        };
    }

    /**
     * The body of a type a nesting field reaches. It follows the reach fold's representative
     * selection, the same wiring the emitted {@code <Type>Fetchers} class was built from, so a
     * registration cannot reference a method the class (built under a different anchor's
     * representative) does not carry.
     */
    private static Optional<CodeBlock> nestedBody(GraphitronSchema schema, String name,
            NestingReach reach, no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, FetcherOwnership ownership) {
        var wiring = reach.wiringFor(name);
        if (wiring == null) {
            return Optional.empty();
        }
        return nestedBody(new NestedTypeWiring(name, NestingReach.wiredFields(wiring),
            wiring.returnType().table()), units, outputPackage, ownership);
    }

    private static Optional<CodeBlock> typeBody(GraphitronSchema schema, String typeName,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, FetcherOwnership ownership) {
        var type = schema.type(typeName);
        var fields = schema.fieldsOf(typeName).stream()
            .filter(ownership::hasFetcher)
            .sorted(Comparator.comparing(GraphitronField::name))
            .toList();
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        TableRef parentTable = type instanceof GraphitronType.TableBackedType tbt ? tbt.table() : null;
        ClassName fetchersClass = fetchersClass(units, typeName);
        return Optional.of(buildBody(typeName, fields, fetchersClass, parentTable,
            outputPackage, ownership));
    }

    private static Optional<CodeBlock> nestedBody(NestedTypeWiring ntw,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, FetcherOwnership ownership) {
        // Every nested object type that owns a fetcher gets its own <Type>Fetchers class, and
        // each field's read (reified or method-backed) references into it. The gate is shared with
        // TypeFetcherGenerator.collectNestedFetcherClasses (which emits the class) via
        // FetcherEmitter.nestedTypeOwnsFetchers so the two sites cannot drift.
        if (!FetcherEmitter.nestedTypeOwnsFetchers(ntw.fields(), ownership)) {
            return Optional.empty();
        }
        ClassName nestedFetchersClass = fetchersClass(units, ntw.nestedTypeName());

        var body = CodeBlock.builder();
        body.add("codeRegistry").indent();
        for (var field : ntw.fields()) {
            if (!ownership.hasFetcher(field)) {
                continue;
            }
            body.add(registrationEntry(ntw.nestedTypeName(), field,
                nestedFetchersClass, ntw.representativeParentTable(), outputPackage, ownership));
        }
        body.add(";\n").unindent();
        return Optional.of(body.build());
    }

    /**
     * A type the store renders whole, a payload or a type a {@code @construct} builds: each field the
     * store renders registered to the fetcher of its name in the type's fetchers class.
     */
    private static CodeBlock payloadBody(String typeName, List<String> fields, ClassName fetchersClass,
            FetcherOwnership ownership, String outputPackage) {
        var body = CodeBlock.builder().add("codeRegistry").indent();
        for (String field : fields) {
            body.add("\n.dataFetcher($T.coordinates($S, $S), $L)", FIELD_COORDS, typeName, field,
                storeFetcher(ownership, typeName, field, fetchersClass, outputPackage));
        }
        return body.add(";\n").unindent().build();
    }

    /** The fetcher the store renders for one field, wrapped as a light one where it reads its parent's value alone. */
    private static CodeBlock storeFetcher(FetcherOwnership ownership, String typeName, String fieldName,
            ClassName fetchersClass, String outputPackage) {
        var fetcher = CodeBlock.of("$T::$L", fetchersClass, fieldName);
        return ownership.rendersLight(typeName, fieldName)
            ? CodeBlock.of("new $T<>($L)", ClassName.get(outputPackage + ".util",
                no.sikt.graphitron.rewrite.generators.util.LightFetcherClassGenerator.CLASS_NAME), fetcher)
            : fetcher;
    }

    /**
     * The shared {@code PageInfo} type's fields, each registered to read the member of the shared
     * generated {@code PageInfo} of the same name, for the specification's fields the type
     * declares. Every field is wired; none is left to graphql-java's default property fetcher.
     */
    private static CodeBlock pageInfoBody(GraphitronType.PageInfoType pageInfoType,
            no.sikt.graphitron.plan.GeneratedUnits units) {
        var ref = units.pageInfo();
        var pageInfo = ClassName.get(ref.packageName(), ref.simpleName());
        var env = ClassName.get("graphql.schema", "DataFetchingEnvironment");
        var name = pageInfoType.name();
        var body = CodeBlock.builder().add("codeRegistry").indent();
        // The generated PageInfo's members are named after the specification's fields.
        for (String field : pageInfoType.declaredSpecFields()) {
            body.add("\n.dataFetcher($T.coordinates($S, $S), ($T env) -> (($T) env.getSource()).$L())",
                FIELD_COORDS, name, field, env, pageInfo, field);
        }
        return body.add(";\n").unindent().build();
    }

    private static CodeBlock buildBody(String typeName, List<GraphitronField> fields,
            ClassName fetchersClass, TableRef parentTable, String outputPackage, FetcherOwnership ownership) {
        var body = CodeBlock.builder().add("codeRegistry").indent();
        for (var field : fields) {
            body.add(registrationEntry(typeName, field, fetchersClass, parentTable, outputPackage, ownership));
        }
        body.add(";\n").unindent();
        return body.build();
    }

    private static CodeBlock registrationEntry(String typeName, GraphitronField field,
            ClassName fetchersClass, TableRef parentTable, String outputPackage, FetcherOwnership ownership) {
        // A field the store renders one by one is registered to the fetcher of its name, whatever leaf
        // the walk gave it.
        var registrationValue = ownership.rendersField(typeName, field.name())
            ? storeFetcher(ownership, typeName, field.name(), fetchersClass, outputPackage)
            : FetcherEmitter.bind(field, fetchersClass, parentTable, outputPackage).registrationValue();
        return CodeBlock.builder()
            .add("\n.dataFetcher($T.coordinates($S, $S), ", FIELD_COORDS, typeName, field.name())
            .add(registrationValue)
            .add(")")
            .build();
    }

    /**
     * The {@code <Type>Fetchers} class a registration references, off the naming vocabulary's
     * one minting locus ({@code GeneratedUnits.fetchers}) rather than a restated formula; type
     * grain, never a coordinate row's owner.
     */
    private static ClassName fetchersClass(no.sikt.graphitron.plan.GeneratedUnits units, String typeName) {
        var ref = units.fetchers(typeName);
        return ClassName.get(ref.packageName(), ref.simpleName());
    }
}
