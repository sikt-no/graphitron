package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.rewrite.FetcherOwnership;
import no.sikt.graphitron.rewrite.NestingReach;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.generators.FetcherEmitter;
import no.sikt.graphitron.rewrite.generators.ParentSourceBinding;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ChildField.PivotSpecField;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.Comparator;
import java.util.LinkedHashMap;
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
 * <p>Connection and edge types have no body here: the store-rendered {@code Connections} class
 * registers their fields to its own members.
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
        var nestedTypeMap = new LinkedHashMap<String, NestedTypeWiring>();
        schema.fields().values().forEach(field -> collectNestedTypes(field, nestedTypeMap));
        var reach = schema.nestingReach();

        var names = new java.util.TreeSet<>(schema.types().keySet());
        names.addAll(ownership.payloadFields().keySet());
        names.addAll(ownership.constructedTypeFields().keySet());
        var result = new TreeMap<String, CodeBlock>();
        for (var name : names) {
            body(schema, name, units, outputPackage, nestedTypeMap, reach, ownership)
                .ifPresent(body -> result.put(name, body));
        }
        return result;
    }

    private static Optional<CodeBlock> body(GraphitronSchema schema, String name,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage,
            Map<String, NestedTypeWiring> nestedTypeMap, NestingReach reach, FetcherOwnership ownership) {
        // A payload is the store's whole, whatever the classified model made of it.
        var payloadFields = ownership.payloadFields().get(name);
        if (payloadFields != null) {
            return Optional.of(payloadBody(name, payloadFields, fetchersClass(units, name)));
        }
        return switch (schema.type(name)) {
            // The store-rendered Connections class registers these fields itself.
            case GraphitronType.ConnectionType ignored -> Optional.empty();
            case GraphitronType.EdgeType ignored -> Optional.empty();
            case GraphitronType.PageInfoType pageInfo -> pageInfo.declaredSpecFields().isEmpty()
                ? Optional.empty() : Optional.of(pageInfoBody(pageInfo, units));
            case GraphitronType.FacetsType facets -> Optional.of(facetRecordBody(name, facets, outputPackage));
            case GraphitronType.FacetValueType value -> Optional.of(facetRecordBody(name, value, outputPackage));
            // Single-record DML carriers bind to a JooqTableRecordType and hold one record-sourced
            // BatchedTableField data field that needs a wired fetcher entry; a nesting target that
            // also classifies as a producer-backed result is a mixed-source type whose merged body
            // (dual-shape coordinates as a run-time source-shape dispatch) is rendered here, never
            // as a nested body.
            case GraphitronType.TableType ignored ->
                typeBody(schema, name, units, outputPackage, nestedTypeMap.get(name), ownership);
            case GraphitronType.NodeType ignored ->
                typeBody(schema, name, units, outputPackage, nestedTypeMap.get(name), ownership);
            case GraphitronType.RootType ignored ->
                typeBody(schema, name, units, outputPackage, nestedTypeMap.get(name), ownership);
            case GraphitronType.ResultType ignored ->
                typeBody(schema, name, units, outputPackage, nestedTypeMap.get(name), ownership);
            case null, default -> nestedOrConstructedBody(schema, name, reach, units, outputPackage, ownership);
        };
    }

    /**
     * The body of a type a nesting field reaches, else of one only a construct builds. A nested body
     * follows the reach fold's representative selection, the same wiring the emitted
     * {@code <Type>Fetchers} class was built from, so a registration cannot reference a method the
     * class (built under a different anchor's representative) does not carry.
     */
    private static Optional<CodeBlock> nestedOrConstructedBody(GraphitronSchema schema, String name,
            NestingReach reach, no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, FetcherOwnership ownership) {
        var wiring = reach.wiringFor(name);
        if (wiring != null) {
            return nestedBody(schema, new NestedTypeWiring(name, NestingReach.wiredFields(wiring),
                wiring.returnType().table()), units, outputPackage, ownership);
        }
        // Each field registered to the fetcher reading the record the construct builds, which the
        // store renders into the type's class.
        return Optional.ofNullable(ownership.constructedTypeFields().get(name))
            .map(fields -> payloadBody(name, fields, fetchersClass(units, name)));
    }

    private static Optional<CodeBlock> typeBody(GraphitronSchema schema, String typeName,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, NestedTypeWiring dualWiring,
            FetcherOwnership ownership) {
        var type = schema.type(typeName);
        var fields = schema.fieldsOf(typeName).stream()
            .filter(ownership::hasFetcher)
            .sorted(Comparator.comparing(GraphitronField::name))
            .toList();
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        TableRef parentTable = type instanceof GraphitronType.TableBackedType tbt ? tbt.table() : null;
        GraphitronType.ResultType resultType = type instanceof GraphitronType.ResultType rt ? rt : null;
        ClassName fetchersClass = fetchersClass(units, typeName);
        return Optional.of(buildBody(schema, typeName, fields, fetchersClass, parentTable, resultType,
            outputPackage, dualWiring));
    }

    private static Optional<CodeBlock> nestedBody(GraphitronSchema schema, NestedTypeWiring ntw,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage, FetcherOwnership ownership) {
        // Every nested object type that owns a fetcher gets its own <Type>Fetchers class, and
        // each field's read (reified or method-backed) references into it. The gate is shared with
        // TypeFetcherGenerator.collectNestedFetcherClasses (which emits the class) via
        // FetcherEmitter.nestedTypeOwnsFetchers so the two sites cannot drift.
        if (!FetcherEmitter.nestedTypeOwnsFetchers(ntw.fields(), ownership)) {
            return Optional.empty();
        }
        ClassName nestedFetchersClass = fetchersClass(units, ntw.nestedTypeName());

        var parentSource = parentSourceBinding(
            ntw.representativeParentTable(), ntw.fields(), outputPackage);
        var body = CodeBlock.builder();
        body.add("codeRegistry").indent();
        for (var field : ntw.fields()) {
            if (!ownership.hasFetcher(field)) {
                continue;
            }
            // A nested-only (pure NestingType) coordinate is never dual-shape (a mixed-source type is a
            // ResultType, emitted via typeBody), so resultType and dualWiring are null and the dispatch
            // path in registrationEntry short-circuits. The schema still reaches FetcherEmitter.bind,
            // which reads a single table child's null contract off it.
            body.add(registrationEntry(schema, ntw.nestedTypeName(), field,
                nestedFetchersClass, ntw.representativeParentTable(), null, outputPackage, parentSource, null));
        }
        body.add(";\n").unindent();
        return Optional.of(body.build());
    }

    /**
     * A payload a query root routine read returns: each re-reading field registered to the fetcher of
     * its name the store renders into the type's fetchers class.
     */
    private static CodeBlock payloadBody(String typeName, List<String> fields, ClassName fetchersClass) {
        var body = CodeBlock.builder().add("codeRegistry").indent();
        for (String field : fields) {
            body.add("\n.dataFetcher($T.coordinates($S, $S), $T::$L)", FIELD_COORDS, typeName, field,
                fetchersClass, field);
        }
        return body.add(";\n").unindent().build();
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

    /**
     * A facets type's or facet value type's fields, each registered to read the component of its
     * name on the type's generated record in {@code util.Facets}.
     */
    private static CodeBlock facetRecordBody(String typeName,
            no.sikt.graphitron.rewrite.model.CarriesObjectForm type, String outputPackage) {
        var record = ClassName.get(outputPackage + ".util",
            no.sikt.graphitron.rewrite.generators.util.FacetsClassGenerator.CLASS_NAME, typeName);
        var env = ClassName.get("graphql.schema", "DataFetchingEnvironment");
        var body = CodeBlock.builder().add("codeRegistry").indent();
        for (var field : type.schemaType().getFieldDefinitions()) {
            body.add("\n.dataFetcher($T.coordinates($S, $S), ($T env) -> (($T) env.getSource()).$L())",
                FIELD_COORDS, typeName, field.getName(), env, record,
                no.sikt.graphitron.rewrite.generators.util.FacetsClassGenerator.memberName(field.getName()));
        }
        return body.add(";\n").unindent().build();
    }

    private static CodeBlock buildBody(GraphitronSchema schema, String typeName, List<GraphitronField> fields,
            ClassName fetchersClass, TableRef parentTable, GraphitronType.ResultType resultType,
            String outputPackage, NestedTypeWiring dualWiring) {
        var parentSource = parentSourceBinding(parentTable, fields, outputPackage);
        var body = CodeBlock.builder().add("codeRegistry").indent();
        for (var field : fields) {
            body.add(registrationEntry(schema, typeName, field, fetchersClass, parentTable, resultType,
                outputPackage, parentSource, dualWiring));
        }
        body.add(";\n").unindent();
        return body.build();
    }

    /**
     * The registration-site mint of the per-type {@link ParentSourceBinding}, from the same two
     * facts {@code TypeFetcherGenerator.generateTypeSpec} splices its own from (the type's table
     * backing and {@link FetcherEmitter#hasWrapperArmErrors}), so the registration value and the
     * reified method it references derive their arm-switch from one producer.
     */
    private static ParentSourceBinding parentSourceBinding(
            TableRef parentTable, List<? extends GraphitronField> fields, String outputPackage) {
        return ParentSourceBinding.of(
            parentTable != null
                ? no.sikt.graphitron.rewrite.model.SourceShape.Table
                : no.sikt.graphitron.rewrite.model.SourceShape.Record,
            FetcherEmitter.hasWrapperArmErrors(fields), outputPackage);
    }

    private static CodeBlock registrationEntry(GraphitronSchema schema, String typeName, GraphitronField field,
            ClassName fetchersClass, TableRef parentTable, GraphitronType.ResultType resultType,
            String outputPackage, ParentSourceBinding parentSource, NestedTypeWiring dualWiring) {
        var registrationValue = dispatchRegistrationValue(schema, typeName, field, fetchersClass,
            resultType, outputPackage, dualWiring);
        if (registrationValue == null) {
            registrationValue = FetcherEmitter.bind(schema, field, fetchersClass, parentTable, resultType,
                outputPackage, parentSource).registrationValue();
        }
        return CodeBlock.builder()
            .add("\n.dataFetcher($T.coordinates($S, $S), ", FIELD_COORDS, typeName, field.name())
            .add(registrationValue)
            .add(")")
            .build();
    }

    /**
     * The dual-source-shape dispatch registration value for a coordinate whose reified shape set is the
     * dual {@code {generic Record, class-backed accessor}}, or {@code null} when the coordinate is
     * single-reach (the caller falls back to {@link FetcherEmitter#bind}). The nesting arm's
     * {@code ColumnBackedField} is paired from {@code dualWiring}; the accessor arm is {@code field} itself.
     */
    private static CodeBlock dispatchRegistrationValue(GraphitronSchema schema, String typeName,
            GraphitronField field, ClassName fetchersClass, GraphitronType.ResultType resultType,
            String outputPackage, NestedTypeWiring dualWiring) {
        if (schema == null || dualWiring == null || resultType == null
                || !no.sikt.graphitron.rewrite.model.ReachableSourceShape.requiresDispatch(
                    schema.reachableSourceShapes(typeName, field.name()))) {
            return null;
        }
        var columnArm = dispatchColumnArm(dualWiring, field.name());
        if (columnArm == null) {
            return null;
        }
        return FetcherEmitter.bindDualShape(field, columnArm, fetchersClass,
            dualWiring.representativeParentTable(), resultType, outputPackage).registrationValue();
    }

    /**
     * The generic-Record-arm leaf for {@code fieldName} — the nesting edge's
     * {@link ChildField.ColumnBackedField} or the pivot edge's {@link ChildField.PivotSlotField},
     * whichever representative won the wiring — or {@code null}.
     */
    private static ChildField dispatchColumnArm(NestedTypeWiring dualWiring, String fieldName) {
        for (var f : dualWiring.fields()) {
            if ((f instanceof ChildField.ColumnBackedField || f instanceof ChildField.PivotSlotField)
                    && f.name().equals(fieldName)) {
                return (ChildField) f;
            }
        }
        return null;
    }

    private static void collectNestedTypes(GraphitronField field, Map<String, NestedTypeWiring> out) {
        // The pivot edge contributes its slots to the same first-occurrence-wins collection a
        // nesting edge does. For a plain column, either representative produces the same fetcher
        // per slot coordinate: the read name derives from the slot's SDL name on both edges (the
        // pivot's projected alias and the nesting column resolution consume the same derivation),
        // and on a type a pivot returns both pick the same compaction, asking only about the
        // scalar (FieldBuilder.enumLiteralCompaction). A nested use's @reference or @nodeId,
        // which a slot ignores, is not covered by this.
        if (field instanceof PivotSpecField p) {
            out.putIfAbsent(p.spec().projectionTypeName(),
                new NestedTypeWiring(p.spec().projectionTypeName(),
                    List.copyOf(p.spec().slots()), p.pivot().table()));
            return;
        }
        if (!(field instanceof ChildField.NestingField nf)) {
            return;
        }
        var nestedTypeName = nf.returnType().returnTypeName();
        TableRef parentTable = nf.returnType().table();
        out.putIfAbsent(nestedTypeName,
            new NestedTypeWiring(nestedTypeName, nf.nestedFields(), parentTable));
        for (var nested : nf.nestedFields()) {
            collectNestedTypes(nested, out);
        }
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
