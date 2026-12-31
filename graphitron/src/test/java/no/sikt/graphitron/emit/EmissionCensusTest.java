package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import org.junit.jupiter.api.BeforeAll;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.rewrite.SakilaExampleSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static no.sikt.graphitron.common.configuration.TestConfiguration.testContext;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which of the sakila example's connections, conditions, projection units, nesting types, order
 * methods and inserts the store emits, which root reads call an order method, and why each of the rest stays with the classified
 * model's emitters: censuses the flips move through,
 * one exclusion at a time, over one capture of the example's schema. Every condition and every
 * insert emitted compiles. The services have no census: the store emits every one it accepts, and
 * {@link ServiceEmission#emit} throws as a generator bug on one it cannot.
 */
@PipelineTier
class EmissionCensusTest {

    private static final String EMITTED = ServiceEmission.EMITTED;
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> com.palantir.javapoet.CodeBlock.of("env.getGraphQlContext().get($S)", key),
        coordinate -> com.palantir.javapoet.CodeBlock.of("null"),
        (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
        new NodeIdDecodeEmitter.Runtime(ClassName.get("census.util", NodeIdEncoderClassGenerator.CLASS_NAME), "census"));


    /** What each census reads of the sakila example's schema, captured once for all of them. */
    private static ConnectionsQuery.Shapes connections;
    private static List<FacetTypesQuery.FacetsType> facetsTypes;
    private static List<ConditionQuery.Row> conditions;
    private static NodeIdDecodeQuery decodes;
    private static Map<BuildQuery.Root, BuildQuery.Result> builds;
    private static Map<String, ProjectionQuery.Unit> projections;
    /** What hands each type's rows to its projection. */
    private static Map<String, List<String>> reaches;
    private static Map<String, RootQuery.Result> roots;
    private static ChildLoadQuery.Loads childLoads;
    private static ConstructEmission constructs;
    private static List<OrderMethodQuery.Order> orders;
    private static List<InsertQuery.Row> inserts;
    private static DeleteQuery.Rows deletes;
    private static UpdateQuery.Rows updates;
    private static List<NodeIdEncoderQuery.Node> nodes;
    /** The condition units the generator renders, which a child read inline filters by. */
    private static List<no.sikt.graphitron.render.ConditionUnitRenderer.Unit> conditionUnits;
    private static List<NodeIdEncoderQuery.Container> containers;
    private static List<NodeIdEncoderQuery.ConstructedNode> constructed;
    /** The multi-tenant example's root reads, under the tenant column its build configures. */
    private static Map<String, RootQuery.Result> tenantRoots;
    /** The connection the store states for each of the multi-tenant example's producers. */
    private static Map<String, ConnectionQuery.Row> tenantConnections;

    @BeforeAll
    static void capture() throws Exception {
        SakilaExampleSchema.read(graph -> {
                var handle = graph.handle();
                connections = ConnectionsQuery.read(handle);
                facetsTypes = FacetTypesQuery.read(handle);
                conditions = ConditionQuery.read(handle);
                decodes = NodeIdDecodeQuery.read(handle);
                builds = BuildQuery.read(handle);
                projections = ProjectionQuery.read(handle);
                constructs = ConstructEmission.read(handle);
                reaches = ProjectionQuery.reaches(handle);
                roots = RootQuery.read(handle);
                childLoads = ChildLoadQuery.read(handle);
                orders = OrderMethodQuery.read(handle);
                inserts = InsertQuery.read(handle);
                deletes = DeleteQuery.framed(handle);
                updates = UpdateQuery.framed(handle);
                nodes = NodeIdEncoderQuery.read(handle);
                conditionUnits = no.sikt.graphitron.render.ConditionUnitRenderer.render(handle, "census");
                containers = NodeIdEncoderQuery.readContainers(handle);
                constructed = NodeIdEncoderQuery.readConstructed(handle);
                return null;
            });
        // Under the tenant column the example's multi-tenant build sets in its pom.
        var tenantContext = testContext().withTenantColumn("film_id");
        FactGraphs.inline().read("sakila-multitenant", SakilaExampleSchema.multitenantSdl(), CatalogInput.of(tenantContext),
            TestSchemaHelper.sakilaExampleClasspath(),
            no.sikt.graphitron.model.run.SubjectConfig.of(tenantContext), graph -> {
                tenantRoots = RootQuery.read(graph.handle());
                tenantConnections = ConnectionQuery.read(graph.handle());
                return null;
            });
    }

    @Test
    void theCensusOfTheExampleSchemasConnections() {
        var shapes = connections;
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get("census.util", no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator.CLASS_NAME),
            ClassName.get("census.util", FacetsEmitter.CLASS_NAME),
            ClassName.get("census.schema", "ErrorRouter"));
        var units = new java.util.HashMap<String, TypeSpec>();
        // The router a faceted connection's registration routes a failure through, as a stand-in
        // with the one member it calls: what the router decides is its generator's.
        units.put("census.schema.ErrorRouter", TypeSpec.classBuilder("ErrorRouter")
            .addModifiers(javax.lang.model.element.Modifier.PUBLIC)
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder("surfaceClientErrorOrRedact")
                .addModifiers(javax.lang.model.element.Modifier.PUBLIC, javax.lang.model.element.Modifier.STATIC)
                .returns(Object.class)
                .addParameter(Throwable.class, "thrown")
                .addParameter(ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env")
                .addStatement("return null")
                .build())
            .build());
        for (TypeSpec spec : ConnectionsEmitter.emit(shapes, "census", runtime)) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : FacetsEmitter.emit(facetsTypes, "census")) {
            units.put("census.util." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        assertThat(shapes.connections()).as("the example's connection types").isNotEmpty();
        assertThat(shapes.edges()).as("the example's edge types").isNotEmpty();
        assertThat(facetsTypes).as("the example's faceted connections").isNotEmpty();
    }

    @Test
    void theCensusOfTheExampleSchemasConditions() throws Exception {
        var rows = conditions;
        var census = new TreeMap<String, List<String>>();
        var type = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        int n = 0;
        for (var row : rows) {
            var key = row.coordinate() + " " + row.table().sqlName();
            switch (ConditionEmitter.emit(row, "condition" + n++, decodes, RUNTIME,
                    no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass("census"), builds)) {
                case ConditionEmitter.Result.Emitted emitted -> {
                    census.computeIfAbsent(EMITTED, k -> new ArrayList<>()).add(key);
                    type.addMethod(emitted.method());
                    emitted.helpers().forEach(type::addMethod);
                }
                case ConditionEmitter.Result.Nothing ignored ->
                    census.computeIfAbsent("NOTHING", k -> new ArrayList<>()).add(key);
                case ConditionEmitter.Result.NotYet notYet ->
                    census.computeIfAbsent(notYet.reason().name(), k -> new ArrayList<>()).add(key);
            }
        }
        var units = new java.util.HashMap<String, TypeSpec>();
        units.put("census.Conditions", type.build());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, List.of(), containers, constructed, "census",
                List.of())) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate("census")) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        assertThat(census.get(EMITTED)).as("the conditions the store emits").containsExactly(
            "Actor.categoryCounts.counts actor_category_film_count",
            "Actor.categoryFilmCounts actor_category_film_count",
            "Actor.categoryFilmCountsConnection actor_category_film_count",
            "Actor.filmsConnection films_for_actor", "Actor.filmsConnectionSplit films_for_actor",
            "Address.occupantById customer", "Address.occupantById staff",
            "Address.occupantsNamed customer", "Address.occupantsNamed staff",
            "EventStream.eventsTitled jti_event",
            "Film.actorsBySplitLookupGenerated actor", "Film.actorsExceptEdFaceted actor",
            "Film.actorsFaceted actor", "Film.actorsGenerated actor",
            "Film.castCategoryFilmCounts actor_category_film_count",
            "Film.filmContentByPrefix content", "Film.filmContentTitled content", "Film.filmContentsFaceted content",
            "Film.info.castFaceted actor", "Film.inlineBundle.languageFiltered language",
            "FilmActor.categoryFilmCounts actor_category_film_count", "Language.filmsByMixedFilter film",
            "Language.filmsByMixedFilterSplit film",
            "Mutation.createFilmWithActors.result.actorsNamed actor",
            "Mutation.createFilmWithActors.result.filmArgumentConditioned film",
            "Mutation.createFilmWithActors.result.filmConditioned film",
            "Mutation.createFilmWithActors.result.filmTitled film",
            "Mutation.createFilmsWithActors.results.actorsNamed actor",
            "Mutation.createFilmsWithActors.results.filmArgumentConditioned film",
            "Mutation.createFilmsWithActors.results.filmConditioned film",
            "Mutation.createFilmsWithActors.results.filmTitled film",
            "Mutation.createFilmsWithActorsBare.results.actorsNamed actor",
            "Mutation.createFilmsWithActorsBare.results.filmArgumentConditioned film",
            "Mutation.createFilmsWithActorsBare.results.filmConditioned film",
            "Mutation.createFilmsWithActorsBare.results.filmTitled film",
            "Mutation.createFilmsWithActorsNonNull.results.actorsNamed actor",
            "Mutation.createFilmsWithActorsNonNull.results.filmArgumentConditioned film",
            "Mutation.createFilmsWithActorsNonNull.results.filmConditioned film",
            "Mutation.createFilmsWithActorsNonNull.results.filmTitled film", "PartyCircle.members party", "Query.actorFilmsFiltered films_for_actor",
            "Query.actorsByFilmFilter actor",
            "Query.actorsByFilmFilterConnection actor", "Query.actorsByFilmIds actor",
            "Query.addressesByCountryName address", "Query.addressesByCustomerIds address",
            "Query.addressesByCustomerIdsInferred address", "Query.allContentFaceted content",
            "Query.allEventsFaceted jti_event", "Query.citiesByCountryFilter city",
            "Query.citiesByCountryName city", "Query.citiesFaceted city", "Query.computedTitleFilm film",
            "Query.contentEntriesByEntries content",
            "Query.contentEntriesByEntry content",
            "Query.contentEntriesByFilter content",
            "Query.converterCampusTermByNodeId converter_campus_term",
            "Query.converterCampusTermsByNodeIds converter_campus_term",
            "Query.converterCampusesByOrgCode converter_campus",
            "Query.converterCampusesByOrgCodes converter_campus",
            "Query.converterIdChangeByNodeId converter_id_change", "Query.customerByPk customer",
            "Query.customers customer", "Query.customersByAddressDistrict customer",
            "Query.customersByAddressDistrictActive customer", "Query.customersByAddresses customer",
            "Query.customersByCityFilter customer", "Query.customersByCityId customer",
            "Query.customersByCityTwiceFilter customer", "Query.customersByConditionDistrict customer", "Query.customersByConditionDistrictFilter customer", "Query.customersByDistrictBean customer",
            "Query.customersByMultiFieldFilter customer", "Query.customersByNullableAddressIds customer", "Query.customersByOccupant customer",
            "Query.customersByOccupantFilter customer", "Query.customersByOccupants customer", "Query.customersByTwoNames customer",
            "Query.customersInCityTwice customer", "Query.customersLivingWith customer", "Query.customersOfPrincipal customer", "Query.customersSeenByUser customer",
            "Query.endorsementsByNodeId film_endorsement", "Query.eventsTitled jti_event", "Query.fanItem fan_base",
            "Query.filmActorBySingularCompositeNodeId film_actor", "Query.filmActorsByCompositeNodeIds film_actor",
                "Query.filmActorsByFilmTitle film_actor",
            "Query.filmActorsByNullableNodeIds film_actor", "Query.filmActorsByPairList film_actor",
            "Query.filmActorsByPairs film_actor", "Query.filmActorsFaceted film_actor", "Query.films film",
            "Query.filmsAmongArray film", "Query.filmsAmongList film", "Query.filmsAmongSet film",
            "Query.filmsByBridgedActorFirstName film", "Query.filmsByCastNames film",
            "Query.filmsByEffectiveNullability film", "Query.filmsByJunctionActorId film",
            "Query.filmsByLanguagePairs film", "Query.filmsByNodeIdArg film",
            "Query.filmsByNodeIdArgWithTitleFilter film", "Query.filmsByNullableNodeIds film",
            "Query.filmsByOneOf film", "Query.filmsByOptionalLanguage film", "Query.filmsByOptionalLanguages film",
            "Query.filmsByOriginalLanguages film",
            "Query.filmsByOwnedTitlePrefix film", "Query.filmsByOwnedTitlePrefixFilter film", "Query.filmsByPlainInput film", "Query.filmsByRecordFilter film", "Query.filmsByRelativeTitlePrefix film", "Query.filmsByRentalRateBounds film",
            "Query.filmsByRentalRateRange film",
            "Query.filmsByRentalRateRangeDefaulted film", "Query.filmsByRentalRateRangeExplicit film",
            "Query.filmsByRepeatedTitlePrefix film", "Query.filmsBySameTableNodeId film", "Query.filmsBySearchBean film", "Query.filmsByTitleBean film",
            "Query.filmsByTitleBeans film", "Query.filmsByTitleChain film", "Query.filmsByTitlePrefix film",
            "Query.filmsByTitleRecordInput film", "Query.filmsConnectionByOptionalIds film", "Query.filmsConnectionByRequiredIds film",
            "Query.filmsFaceted film", "Query.filmsNestedInput film", "Query.filmsNumberedByArgument film",
            "Query.filmsNumberedByInput film", "Query.filmsOfConstructedLanguageIds film",
            "Query.filmsOfLanguageIds film",
            "Query.filmsOfLanguageIdsFilter film", "Query.filmsOfLanguageIdsWithOriginal film",
            "Query.filmsOfPickedLanguageIds film", "Query.filmsOrderedConnection film",
            "Query.filmsOuterOverrideFilterInput film", "Query.filmsOuterOverridePlainInput film",
            "Query.filmsRatedInArray film", "Query.filmsRatedInBean film", "Query.filmsRatedInCondition film",
            "Query.filmsRatedInSet film", "Query.filmsTitledInAnySet film", "Query.filmsTitledInBeanSet film", "Query.filmsTitledInSet film",
            "Query.filmsWithActors film",
            "Query.filmsWithImplicitInput film", "Query.filmsWithImplicitInputOuterOverride film",
            "Query.filmsWithInputFieldCondition film", "Query.filmsWithInputFieldOverride film",
            "Query.filmsWithMultiImplicit film", "Query.filmsWithNestedImplicit film",
            "Query.happenings jti_event", "Query.inventoryItemsByIds inventory", "Query.languagesByKeyFiltered language",
            "Query.languagesByKeyGenerated language", "Query.levelIntervals level_interval", "Query.namedCitiesByCountryName city",
            "Query.occupantById customer", "Query.occupantById staff",
            "Query.occupantByOptionalId customer", "Query.occupantByOptionalId staff",
            "Query.occupantByStoreId customer", "Query.occupantByStoreId staff",
            "Query.occupantsBatch.occupantsNamed customer", "Query.occupantsBatch.occupantsNamed staff",
            "Query.occupantsByAddress customer", "Query.occupantsByAddress staff",
            "Query.occupantsByFilter customer", "Query.occupantsByFilter staff",
            "Query.occupantsByIds customer", "Query.occupantsByIds staff",
            "Query.occupantsByIdsConnection customer", "Query.occupantsByIdsConnection staff",
            "Query.occupantsByMixedNamePrefix customer", "Query.occupantsByMixedNamePrefix staff",
            "Query.occupantsByName customer", "Query.occupantsByName staff",
            "Query.occupantsByNameConnection customer", "Query.occupantsByNameConnection staff",
            "Query.occupantsByNamePrefix customer", "Query.occupantsByNamePrefix staff",
            "Query.occupantsByNameRecord customer", "Query.occupantsByNameRecord staff",
            "Query.occupantsByNameRecordSet customer", "Query.occupantsByNameRecordSet staff",
            "Query.occupantsByNameRecords customer", "Query.occupantsByNameRecords staff",
            "Query.occupantsByNullableIds customer", "Query.occupantsByNullableIds staff",
            "Query.occupantsByOccupants customer", "Query.occupantsByOccupants staff",
            "Query.occupantsByStoreId customer", "Query.occupantsByStoreId staff",
            "Query.occupantsByTypedNamePrefix customer", "Query.occupantsByTypedNamePrefix staff",
            "Query.occupantsOfPrincipal customer", "Query.occupantsOfPrincipal staff",
            "Query.occupantsOrStoresByIds customer", "Query.occupantsOrStoresByIds staff",
            "Query.occupantsOrStoresByIds store", "Query.occupantsStartingWithM customer",
            "Query.occupantsStartingWithM staff", "Query.partiesWhere party",
            "Query.paymentsByParties payment", "Query.paymentsByParty payment",
            "Query.paymentsByPartyFilter payment", "Query.presenceDetail presence_detail",
            "Query.presenceDetailNode presence_detail",
            "Query.presenceDetailRequired presence_detail", "Query.presenceHostRefs presence_host",
            "Query.presenceHosts presence_host", "Query.projectNotesByPlainFilter project_note",
            "Query.projectNotesByPlainFilterConnection project_note", "Query.projectNotesByProject project_note",
            "Query.recentlyCreatedFilmsBatched.filmsPrefixed film",
            "Query.recentlyCreatedFilmsBatchedWithGap.filmsPrefixed film",
            "Query.recentlyCreatedFilmsBatchedWithMissingRow.filmsPrefixed film",
            "Query.recentlyCreatedFilmsOutOfKeyOrder.filmsPrefixed film",
            "Query.rentalsByInventoryItem rental",
            "Query.rowsFilms film", "Query.splitFilterParentsByTargetLabel split_filter_parent", "Query.stockByLanguage film",
            "Query.stockByLanguage inventory", "Query.stockByLanguageMixed film", "Query.stockByLanguageMixed inventory", "Query.stockByLanguageName film", "Query.stockByLanguageName inventory", "Query.stockByLanguageNamePrefix film", "Query.stockByLanguageNamePrefix inventory", "Query.stockByLanguageOverride film",
            "Query.stockByLanguageOverride inventory",
            "Query.tilgangerAdmin tilganger_for_feidebruker_med_fs_fiktivt_fnr",
            "Query.xlatChildByParentId xlat_child",
            "Query.xlatChildrenByFilter xlat_child", "Query.xlatChildrenByParentIds xlat_child",
            "Query.xlatCompChildrenByParentIds xlat_comp_child", "SessionStore.customersOfPrincipal customer",
            "Store.customersByAddressDistrict customer", "Store.customersByAddressDistrictSplit customer",
            "Store.customersByFirstName customer", "Store.customersByFirstNameSplit customer",
            "Store.customersByNodeId customer", "Store.customersByNodeIdSplit customer",
            "Store.customersByOccupant customer",
            "Store.customersSeenByUser customer");
        // Every condition the example filters by is emitted from the store or has nothing to compare;
        // a shape the store accepted and the emitter does not emit would be a generator bug.
        assertThat(census)
            .containsEntry("NOTHING", List.of("Film.actors actor", "Film.actorsBySplitLookup actor",
                "Film.filmDetails.actorsByLookup actor", "Film.info.castByKey actor",
                "Film.inlineBundle.actorsByKey actor", "Film.inlineBundle.actorsByKeyViaJunctionCondition actor",
                "Language.filmByKey film",
                "Query.categoryById category", "Query.customerById customer",
                "Query.customerByIdKey customer", "Query.customersByAddressKey customer",
                "Query.customersByIdKey customer",
                "Query.customersByOccupantIds customer",
                "Query.filmActorByNodeId film_actor", "Query.filmActorsByIdKey film_actor",
                "Query.filmActorsByKey film_actor", "Query.filmById film", "Query.filmDetailsBatch.actorsByLookup actor",
                "Query.filmsByNodeIdArgWithLookupKey film", "Query.inventoryById inventory",
                "Query.languageByKey language", "Query.languageBySingleKey language",
                "Query.presenceDetailByKey presence_detail", "Query.storeById store",
                "Query.tooWidesByKey too_wide", "RoleHolder.rolesByCode role_holding",
                "TooWide.childrenByKey too_wide_child", "TooWide.childrenByKeyInline too_wide_child"))
            .containsOnlyKeys(EMITTED, "NOTHING");
    }

    /**
     * Which of the example's table-bound types the store renders a projection unit for, and why
     * each of the rest is not yet, by the occurrences that keep it back. Every unit emitted
     * compiles beside the selection adapters it reads its fields through and the order methods its
     * inline lists are ordered by.
     */
    @Test
    void theCensusOfTheExampleSchemasProjectionUnits() {
        var units = new java.util.HashMap<String, TypeSpec>();
        var emitted = new ArrayList<String>();
        var refused = new TreeMap<String, List<String>>();
        for (var result : ProjectionEmitter.emitAll(projections, "census").entrySet()) {
            switch (result.getValue()) {
                case ProjectionEmitter.Result.Emitted e -> {
                    emitted.add(result.getKey());
                    units.put("census.types." + e.unit().name(), e.unit());
                }
                case ProjectionEmitter.Result.NotYet n -> n.refusals().forEach(refusal ->
                    refused.computeIfAbsent(refusal.reason().name(), k -> new ArrayList<>()).add(refusal.coordinate()));
            }
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator.generate("census")) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate("census")) {
            units.put("census.util." + spec.name(), spec);
        }
        // A list read inline orders by its order's method, over the carrier it returns, which decodes a
        // cursor through the connection helper.
        for (var unit : OrderMethodEmitter.units(orders, "census", "census.util")) {
            units.put(unit.name().canonicalName(), unit.spec());
        }
        units.put("census.util." + OrderedEmitter.CLASS_NAME, OrderedEmitter.render(
            orders.stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow(),
            ClassName.get("census.util", no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.CLASS_NAME)));
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.generate("census",
                false, java.util.OptionalInt.empty())) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        // A child read inline filters by its field's condition method, and decodes a node id key, as a
        // root read does. The condition units read context arguments off the generated context, and the
        // session's principal member off the connection owner, stood in for here.
        var environment = ClassName.get("graphql.schema", "DataFetchingEnvironment");
        units.put("census.schema.GraphitronContext", TypeSpec.classBuilder("GraphitronContext")
            .addModifiers(Modifier.PUBLIC)
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(org.jooq.DSLContext.class)
                .addParameter(environment, "env")
                .addStatement("return null").build())
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder("getContextArgument").addModifiers(Modifier.PUBLIC)
                .returns(Object.class)
                .addParameter(environment, "env")
                .addParameter(String.class, "name")
                .addStatement("return null").build())
            .build());
        units.put("census.schema.OwnedConnections", TypeSpec.classBuilder("OwnedConnections")
            .addModifiers(Modifier.PUBLIC)
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder(
                    no.sikt.graphitron.command.SessionAccessors.memberMethod("principal"))
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(String.class)
                .addParameter(org.jooq.DSLContext.class, "dsl")
                .addParameter(String.class, "fieldCoordinate")
                .addStatement("return fieldCoordinate").build())
            .build());
        for (var unit : conditionUnits) {
            units.put(unit.name().canonicalName(), unit.spec());
        }
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, List.of(), containers, constructed, "census",
                List.of())) {
            units.put("census.util." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        java.util.Collections.sort(emitted);
        refused.values().forEach(java.util.Collections::sort);
        assertThat(emitted).as("the units the store emits").containsExactly(
            "Actor", "ActorCategoryFilmCount", "ActorCondMember", "ActorFilm", "ActorFilmCard",
            "ActorMember", "ActorNode", "Address", "AppAccount", "CaseClosed",
            "CaseOpened", "Catalogue", "CatalogueItem", "CatalogueShelf", "Category", "CategoryLabel",
            "CategoryNode", "City", "Company", "ComputedTitleFilm", "ConstructFilm", "ConstructLanguage",
            "Content", "ContentEntry", "ConverterCampus", "ConverterCampusTerm", "ConverterIdChange",
            "ConverterOrg", "ConverterSite", "Customer", "DisplayAccount", "DisplayPerson", "DivergedCampusRef",
            "DivergedChildRef", "DivergedLabelSide", "DivergedOrgSide", "DivergedRefChild", "DivergedRefOrg",
            "Email", "Entry", "EntryAlpha", "EntryBeta", "Event", "EventBadge", "EventNote", "EventPlain",
            "EventStream", "FanAlpha", "FanBeta", "FanDetail", "FanItem", "FanLabelled", "FanLabelledAlpha",
            "FanLabelledBeta", "FanMark", "FanOwner", "FanTarget", "Film", "FilmActor", "FilmBookmark",
            "FilmCategoryNode", "FilmContent", "FilmEndorsement", "FilmEndorsementNode", "FilmEntry",
            "FilmInventory", "FilmSameRow", "Happening", "HappeningFlag", "HappeningMinutes", "HappeningNote",
            "HostLabelsComputedRow", "HostLabelsRow", "HostLabelsWithFilms", "HostLanguageNames", "Individual",
            "InvCondMember", "Inventory", "InventoryItem", "InventoryUnit", "KeyedCategoryFilmCount",
            "KeyedNode", "Language", "LanguageAlias", "LanguageNode", "LevelInterval", "Mailbox", "Milestone",
            "MilestoneEvent", "NamedCity", "PagedA", "PagedB", "PagedGroup", "Party", "PartyCircle", "Payment",
            "PaymentLegacyProbe", "Person", "PivotNestingHost", "PresenceDetail", "PresenceDetailNode",
            "PresenceHost", "PresenceHostRefs", "PresenceItem", "Project", "ProjectEvent", "ProjectNote",
            "Rental", "RoleAssignment", "RoleHolder", "RoleHolding", "ScopeDeferredChild", "ScopeMarker", "SecureNote",
            "SessionCustomer", "SessionStore", "ShortContent", "ShortEntry", "SplitFilterParent",
            "SplitFilterTarget", "SplitKeyChild", "SplitKeyParent", "SplitParent", "SplitParentTag",
            "SquadMember", "Staff", "StockFilm", "StockInventory", "StorageBin", "Store", "StoreLocation",
            "StoreManager", "StudyLevel", "Subject", "Tilgang", "TooWide", "TooWideChild", "ValidityPeriod",
            "XlatChild", "XlatCompChild", "XlatCompParent", "XlatParent");
        // Each line goes as its fact lands; an occurrence moving between lines is a change to look at,
        // not to re-pin.
        assertThat(refused).as("every occurrence the store renders").isEmpty();
    }

    /**
     * Which of the example's nesting occurrences the store states the absence of, by mode, and which
     * it states none for and so are never absent, over every table-bound type's unit, emitted or not:
     * the facts the nesting fetchers read once they flip.
     */
    @Test
    void theCensusOfTheExampleSchemasNestingAbsences() {
        var census = new TreeMap<String, List<String>>();
        for (var unit : projections.values()) {
            nestingAbsences(unit.arms(), census);
        }
        census.values().forEach(java.util.Collections::sort);
        assertThat(census)
            // A non-null column-mapped field: FilmDetails's title, the non-null keyed lists of FilmInfo,
            // FilmInlineBundle and PresenceHoldings, ConstructedLanguage's non-null own id, and StockSheet's
            // under Film and under Store.
            .containsEntry("ANY", List.of("ConstructFilm.originalLanguageNode", "Film.filmDetails", "Film.info",
                "Film.inlineBundle", "Film.stock",
                "PresenceHost.holdings", "PresenceHost.holdingsSplit", "Store.stock"))
            // Only nullable ones, each provable: columns, keyed references and scalars down a keyed path.
            .containsEntry("ALL", List.of("ConstructFilm.originalLanguage", "ConstructFilm.rated", "ConstructLanguage.stub",
                "EventNote.language", "FanAlpha.alphaPlacement", "FanBeta.betaPlacement", "Film.blurb", "Film.detailsForMethod",
                "Film.enumLiteralNestFirst", "Film.enumLiteralNestSecond", "Film.info.meta",
                "Film.original", "Film.sameRowNested",
                "Film.spoken", "Film.summary", "PivotNestingHost.labels",
                "PivotNestingHost.origin", "PivotNestingHost.texts",
                "PresenceHost.detailRefs"))
            // No provable member, @service fields, a reference joined by a condition alone and
            // @externalField fields only; or only nullable members, one of them unprovable: an
            // @externalField beside columns, as in HostLabelsMixed and the locations' occupant
            // address, or Film.projected's inner nesting field, never absent itself; or a nesting field
            // that is itself non-null off its row, PivotNestingHost.labelsRequired, an object of nulls rather than null.
            .containsEntry("NEVER", List.of("Actor.categoryCounts", "Customer.location", "Film.projected",
                "Film.projected.inner", "NamedCity.names", "PivotNestingHost.labelsComputed",
                "PivotNestingHost.labelsMixed", "PivotNestingHost.labelsRequired", "Store.location"))
            .containsOnlyKeys("ANY", "ALL", "NEVER");
    }

    /**
     * Which of the example's nesting types the store emits together with every unit reaching them, and
     * why each of the rest stays the walk's: the verdict the generator flips the units by.
     */
    @Test
    void theCensusOfTheExampleSchemasNestingTypes() {
        var flip = ProjectionFlip.of(projections, ProjectionEmitter.emitAll(projections, "census"), roots,
            reaches, constructs, childLoads);
        assertThat(flip.nestingTypes()).as("the nesting types the store emits")
            .containsExactly("CityNames", "ConstructedLanguage", "FilmRatingStub", "LanguageStub", "NoteLanguage");
        assertThat(flip.units().keySet()).as("the units the store emits in place of the walk's")
            .containsExactly("ConstructFilm", "ConstructLanguage", "EventNote", "NamedCity");
        var held = new TreeMap<String, List<String>>();
        flip.held().forEach((type, reason) -> held.computeIfAbsent(reason.name(), k -> new ArrayList<>()).add(type));
        // Each line goes as the units reaching its types flip; a type moving between lines is a change
        // to look at, not to re-pin.
        assertThat(held)
            // PresenceHost's unit is emitted, but the single children it reads inline, PresenceDetail
            // and PresenceDetailNode, nest nothing, so their units stay the walk's and it stays with them.
            // FanAlpha's and FanBeta's units are emitted, their first-limited lists among them, but the
            // children they read inline, FanDetail and FanMark, nest nothing, so they stay with them.
            // Customer's, Film's and Store's units are emitted but held, and the nesting types they
            // reach stay with them. FilmMeta and FilmProjectedLeavesInner are among them: Film reaches
            // them inside FilmInfo and FilmProjectedLeaves, through Film.info.meta and Film.projected.inner,
            // and since an inner nesting field's one fetcher reads each occurrence's own absence, being
            // inner holds nothing back, so they wait on Film's unit as FilmInfo does.
            .containsEntry("UNIT_NOT_FLIPPED", List.of("ActorCategoryCounts", "EnumLiteralShared",
                "EnumLiteralSharedText", "FanAlphaPlacement", "FanBetaPlacement", "FilmBlurb", "FilmDetails",
                "FilmDetailsForMethod", "FilmInfo", "FilmInlineBundle", "FilmMeta", "FilmOriginalLanguage",
                "FilmProjectedLeaves", "FilmProjectedLeavesInner", "FilmSameRowNest", "FilmSpokenLanguage",
                "FilmSummary", "HostLabels", "HostLabelsComputed", "HostLabelsMixed", "HostOrigin",
                "OccupantLocation", "PresenceDetailRefs", "PresenceHoldings", "PresenceHoldingsSplit", "StockSheet",
                "TranslatedTexts"))
            .containsOnlyKeys("UNIT_NOT_FLIPPED");
        assertThat(flip.hold("Film")).as("why Film's unit stays the walk's")
            .hasValue(new ProjectionFlip.InlineChildHeld());
        // Customer reads Address inline, whose unit nests nothing and stays the walk's, and Store reads
        // Customer inline.
        assertThat(flip.hold("Customer")).as("why Customer's unit stays the walk's")
            .hasValue(new ProjectionFlip.InlineChildHeld());
        assertThat(flip.hold("Store")).as("why Store's unit stays the walk's")
            .hasValue(new ProjectionFlip.InlineChildHeld());
        assertThat(flip.hold("FanAlpha")).as("why FanAlpha's unit stays the walk's")
            .hasValue(new ProjectionFlip.InlineChildHeld());
        assertThat(flip.hold("FanBeta")).as("why FanBeta's unit stays the walk's")
            .hasValue(new ProjectionFlip.InlineChildHeld());
    }

    /** Each nesting arm among {@code arms} and beneath them, under its mode, or NEVER where it states none. */
    private static void nestingAbsences(List<ProjectionQuery.Arm> arms, Map<String, List<String>> census) {
        for (var arm : arms) {
            if (arm.nesting()) {
                census.computeIfAbsent(arm.absence() == null ? "NEVER" : arm.absence().mode(), k -> new ArrayList<>())
                    .add(arm.coordinate());
                nestingAbsences(arm.nested(), census);
            }
        }
    }

    /**
     * Which of the example's child reads the store loads by one keyed statement per field, plain and
     * discriminated alike, a connection's page, a list's rows or one record, and why each of the rest
     * stays the walk's.
     */
    @Test
    void theCensusOfTheExampleSchemasChildLoads() {
        // Every child read the store loads by its parent's keys: a row's children, and the fields of
        // an object a producer hands its records to, a write's, a service's or a routine's payload.
        assertThat(childLoads.coordinates()).as("the child connections, lists and records the store loads")
            .containsExactlyInAnyOrder(
                "Actor.categoryCounts.counts", "Actor.categoryFilmCounts", "Actor.categoryFilmCountsConnection",
                "Actor.filmCountsByCategory", "Actor.recentFilmsConnection", "Actor.recentFilmsSplit",
                "ActorMember.films", "Address.occupantsConnection", "Film.membersViaJunctionConnection",
                "PagedGroup.items", "Project.items", "Query.occupantsRecordWithErrors.occupantsConnection",
                "ConverterCampus.organisation", "ConverterOrg.campuses", "Customer.addressSplit",
                "Customer.addressSplitRequired", "Customer.storeAddressSplit", "DivergedRefChild.splitOrganisation",
                "DivergedRefOrg.splitChildren",
                "EventStream.events", "EventStream.eventsByTitle",
                "TooWide.children",
                "EventStream.eventsTitled", "FanAlpha.targetLoaded", "FanBeta.targetLoaded", "FanOwner.fanItemsConnection",
                "Film.actorsByCondition",
                "Film.actorsConnection", "Film.actorsExceptEdFaceted", "Film.actorsFaceted",
                "Film.actorsOrderedBySplit", "Film.actorsOrderedConnection", "Film.actorsViaJunctionCondition",
                "Film.castCategoryFilmCounts", "Film.filmContent", "Film.filmContentByPrefix",
                "Film.filmContentTitled", "Film.filmContents", "Film.filmContentsByFilmTitle",
                "Film.filmContentsConnection", "Film.filmContentsFaceted", "Film.info.cast",
                "Film.info.castFaceted", "Film.sameRowSplit", "Film.soleInventory", "Film.stock.items", "FilmActor.categoryFilmCounts", "FilmActor.copiesSplit", "FilmInventory.films",
                "Inventory.filmCardData.film", "Inventory.filmCardDataMaybeMissing.film", "Language.films",
                "Language.filmsByMixedFilterSplit", "Language.filmsByOriginalLanguage",
                "Language.filmsByRentalRate", "Language.filmsListByOriginalLanguage", "Language.filmsLoad",
                "Language.filmsListByOriginalLanguageDesc", "Language.filmsSplitByOriginalLanguageList",
                "Mutation.createFilmPayload.film", "Mutation.createFilmPayloadCall.film", "Mutation.createFilmPayloadRequired.film",
                "Mutation.createFilmServicePayload.film", "Mutation.createFilmTwicePayload.again", "Mutation.createFilmTwicePayload.film",
                "Mutation.createFilmWithActors.result.actors", "Mutation.createFilmWithActors.result.film",
                "Mutation.createFilmWithErrors.film", "Mutation.createFilmsPayload.films",
                "Mutation.createFilmsPayloadOutbox.films", "Mutation.createFilmsReturnDerivedPayload.films",
                "Mutation.createFilmsWithActors.results.actors", "Mutation.createFilmsWithActors.results.film",
                "Mutation.createFilmsWithActorsBare.results.actors",
                "Mutation.createFilmsWithActorsBare.results.film",
                "Mutation.createFilmsWithActorsNonNull.results.actors",
                "Mutation.createFilmsWithActorsNonNull.results.film", "Mutation.createFilmWithActors.result.actorsNamed",
                "Mutation.createFilmWithActors.result.filmArgumentConditioned",
                "Mutation.createFilmWithActors.result.filmConditioned",
                "Mutation.createFilmWithActors.result.filmTitled",
                "Mutation.createFilmsWithActors.results.actorsNamed",
                "Mutation.createFilmsWithActors.results.filmArgumentConditioned",
                "Mutation.createFilmsWithActors.results.filmConditioned",
                "Mutation.createFilmsWithActors.results.filmTitled",
                "Mutation.createFilmsWithActorsBare.results.actorsNamed",
                "Mutation.createFilmsWithActorsBare.results.filmArgumentConditioned",
                "Mutation.createFilmsWithActorsBare.results.filmConditioned",
                "Mutation.createFilmsWithActorsBare.results.filmTitled",
                "Mutation.createFilmsWithActorsNonNull.results.actorsNamed",
                "Mutation.createFilmsWithActorsNonNull.results.filmArgumentConditioned",
                "Mutation.createFilmsWithActorsNonNull.results.filmConditioned",
                "Mutation.createFilmsWithActorsNonNull.results.filmTitled",
                "Mutation.createFilmsWithErrors.films",
                "Mutation.createFilmsWithErrorsNonNull.films", "Mutation.createSecureNote.secureNote",
                "Mutation.insertFilmReportingFailure.film", "Mutation.outboxFilmCard.film",
                "Mutation.postEmailPayload.email", "Mutation.refileInventoryUnit.inventoryUnit",
                "Mutation.refileInventoryUnitWithFilm.film", "Mutation.refileInventoryUnitWithFilm.inventoryUnit",
                "Mutation.rentFilmPayload.rental", "Mutation.rentFilmPayloadArgumentNodeId.rental",
                "Mutation.rentFilmPayloadNested.rental", "Mutation.rentFilmPayloadProjected.rental",
                "Mutation.rentFilmWhenStocked.rental", "Mutation.rentFilms.rentals",
                "Mutation.scopeInsertDeferredChild.child", "Mutation.scopeInsertDeferredChildCatchAll.child",
                "Mutation.scopeInsertMarkerPayload.marker", "Mutation.serviceFilmActorsByKeys.filmActors",
                "Mutation.serviceFilmById.film", "Mutation.serviceFilmByIdWithErrors.film",
                "Mutation.serviceFilmsByIds.films", "Mutation.serviceFilmsByIdsAsPayloads.film",
                "Mutation.serviceFilmsByIdsKeyOnly.films", "Mutation.serviceFilmsByIdsNonNullWithErrors.films",
                "Mutation.serviceFilmsByIdsWithErrors.films", "Mutation.serviceFilmsByIdsWithNulls.films",
                "Mutation.serviceFilmsByIdsWithNullsNonNullWithErrors.films",
                "Mutation.serviceFilmsByIdsWithNullsWithErrors.films",
                "Mutation.serviceNullableFilmsByIdsKeyOnly.films",
                "Mutation.serviceNullableFilmsByIdsWithNulls.films", "Mutation.shelveCatalogueItemPayload.item",
                "Mutation.shelveCatalogueItemsPayload.items", "Mutation.submitFilmReviewWithFilm.film",
                "Mutation.updateBookmarkOverlapPayload.bookmark", "Mutation.updateFilmNestedPayload.film",
                "Mutation.updateFilmPayload.film", "Mutation.updateFilmPrice.film",
                "Mutation.updateFilmRentalRate.film", "Mutation.updateFilmRentalRateGuarded.film",
                "Mutation.updateFilmWithErrors.film", "Mutation.updateFilmsNestedPayload.films",
                "Mutation.updateFilmsPayload.films", "Mutation.updateFilmsPayloadOutbox.films",
                "Mutation.updateFilmsWithCastFilms.castFilms", "Mutation.updateFilmsWithCastFilms.films",
                "Mutation.updateFilmsWithOriginalLanguages.films",
                "Mutation.updateFilmsWithOriginalLanguages.originalLanguages",
                "Mutation.updateInventoryItem.inventoryItem", "Mutation.updateInventoryItems.inventoryItems",
                "Mutation.updateInventoryUnit.inventoryUnit", "Mutation.updateInventoryUnits.inventoryUnits",
                "PartyCircle.members", "PivotNestingHost.languageNamesSplit", "PresenceHost.detailSplit",
                "PresenceHost.holdingsSplit.items", "Query.actorFilmsPayload.films",
                "Query.categoryKeys.children", "Query.categoryKeys.parent", "Query.filmDetailsBatch.inventories",
                "Query.filmDetailsBatch.language", "Query.filmKeysBatch.language",
                "Query.nestedRecentlyCreatedFilms.films", "Query.recentlyCreatedFilmsBatched.films",
                "Query.recentlyCreatedFilmsBatchedWithGap.films",
                "Query.recentlyCreatedFilmsBatchedWithMissingRow.films", "Query.sharedFilmsPayloadOfActor.films", "Query.actorFilmsPayloadCall.films",
                "Query.recentlyCreatedFilmsBatched.filmsPrefixed",
                "Query.recentlyCreatedFilmsBatchedWithGap.filmsPrefixed",
                "Query.recentlyCreatedFilmsBatchedWithMissingRow.filmsPrefixed",
                "Query.recentlyCreatedFilmsOutOfKeyOrder.films",
                "Query.recentlyCreatedFilmsOutOfKeyOrder.filmsPrefixed",
                "Query.sharedFilmsPayloads.films", "RoleAssignment.peers", "RoleHolder.roles", "SplitParent.tags",
                "Store.customersByAddressDistrictSplit", "Store.customersByFirstNameSplit",
                "Store.customersByNodeIdSplit", "Store.customersSeenByUser", "Store.manager", "Store.stock.items",
                "SplitFilterParent.targetSplit",
                // A list looked up by keys: its keys read beside its parents', one slot per key.
                "Film.actorsBySplitLookup", "Film.actorsBySplitLookupGenerated", "Film.info.castByKey",
                "Query.filmDetailsBatch.actorsByLookup", "RoleHolder.rolesByCode", "TooWide.childrenByKey",
                // A list or record over participants each on a table of its own: one query per participant.
                "Address.occupantById", "Address.occupants", "Address.occupantsNamed", "Query.occupantsBatch.occupantsNamed", "Category.childRefs", "Category.parentRef", "DivergedRefChild.polyOrg",
                "DivergedRefOrg.polyChildren", "Film.castByCondition", "Film.firstByCondition",
                "Film.firstMemberViaJunction", "Film.membersViaJunction", "Query.addressOccupantCarrier.firstOccupant",
                "Query.nestedOccupantCarrier.firstOccupant", "Query.occupantsBatch.occupants",
                "Query.occupantsNonNullWithErrors.occupants", "Query.occupantsRecordWithErrors.occupant",
                "Query.occupantsWithErrors.firstOccupant", "Query.occupantsWithErrors.occupants", "Store.contact");
        var excluded = new TreeMap<String, List<String>>();
        childLoads.excluded().forEach((coordinate, reasons) -> reasons.forEach(reason ->
            excluded.computeIfAbsent(reason.name(), k -> new ArrayList<>()).add(coordinate)));
        excluded.values().forEach(java.util.Collections::sort);
        assertThat(excluded)
            // Each read counts under every exclusion that holds for it, the store stating them all. One
            // record off a parent the store selected is loaded, nullable or not, but under the exclusions
            // below.
            // A @pivot's row, which the walk's batched pivot reads, nullable or not.
            .containsEntry("PIVOT", List.of("ConstructFilm.titlesSplit", "Film.pricesSplit", "Film.titleTranslationsSplit"))
            // A path ending in a table-valued routine's rows, read as a type bound to no table; one stepping
            // on to a table, Actor.recentFilmsConnection and Actor.recentFilmsSplit, is loaded.
            .containsEntry("ROUTINE_STEP", List.of(
                "Actor.filmCardsSplit", "Actor.filmsConnection", "Actor.filmsConnectionSplit", "Actor.filmsSplit"))
            .containsOnlyKeys("PIVOT", "ROUTINE_STEP");
    }

    /**
     * Which of the example's root reads the store states whole, so their fetchers are read off it,
     * and why each of the rest stays the walk's, by the stored fact that holds it back.
     */
    @Test
    void theCensusOfTheExampleSchemasRootReads() {
        var census = RootCensus.of(roots);
        var emitted = census.emitted();
        var nodes = census.nodes();
        var multiTables = census.multiTables();
        var held = census.held();
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(nodes).as("the node fetchers the store emits")
                .containsExactly("Query.internalNode", "Query.node", "Query.nodes");
            soft.assertThat(multiTables).as("the roots over several tables the store emits").containsExactly(
                "Query.converterPlacesConnection", "Query.displayNamedConnection", "Query.documents",
                "Query.documentsConnection", "Query.occupantById", "Query.occupantByOptionalId", "Query.occupantByStoreId",
                "Query.occupantsByAddress", "Query.occupantsByFilter", "Query.occupantsByIds",
                "Query.occupantsByIdsConnection", "Query.occupantsByLastName", "Query.occupantsByMixedNamePrefix",
                "Query.occupantsByName", "Query.occupantsByNameConnection", "Query.occupantsByNamePrefix",
                "Query.occupantsByNameRecord", "Query.occupantsByNameRecordSet", "Query.occupantsByNameRecords",
                "Query.occupantsByNullableIds", "Query.occupantsByOccupants", "Query.occupantsByStoreId", "Query.occupantsByTypedNamePrefix",
                "Query.occupantsOfPrincipal", "Query.occupantsOrStoresByIds", "Query.occupantsOrdered", "Query.occupantsOrderedByKey", "Query.occupantsOrderedConnection",
                "Query.occupantsStartingWithM", "Query.pagedItems",
                "Query.pagedItemsByName", "Query.search", "Query.searchConnection", "Query.stockByLanguage",
                "Query.stockByLanguageMixed", "Query.stockByLanguageName", "Query.stockByLanguageNamePrefix", "Query.stockByLanguageOverride");
            soft.assertThat(emitted).as("the roots the store emits").containsExactly(
                "Query.actorFilmsFiltered", "Query.actorsByFilmFilter", "Query.actorsByFilmFilterConnection",
                "Query.actorsByFilmIds", "Query.addressesByCountryName", "Query.addressesByCustomerIds",
                "Query.addressesByCustomerIdsInferred", "Query.allActors", "Query.allContent",
                "Query.allContentByFilmTitle", "Query.allContentConnection",
                "Query.allContentConnectionByFilmTitle", "Query.allContentFaceted", "Query.allEvents",
                "Query.allEventsConnection", "Query.allEventsFaceted", "Query.allFanItems", "Query.allFanLabelled",
                "Query.allFanOwners", "Query.allIndividuals", "Query.allMilestoneEvents", "Query.allParties", "Query.allPartiesConnection",
                "Query.allSubjects", "Query.categoryById", "Query.citiesByCountryFilter",
                "Query.citiesByCountryName", "Query.citiesFaceted", "Query.computedTitleFilm", "Query.constructFilms", "Query.constructLanguages",
                "Query.contentEntriesByEntries",
                "Query.contentEntriesByEntry",
                "Query.contentEntriesByFilter",
                "Query.converterCampusTermByNodeId", "Query.converterCampusTerms",
                "Query.converterCampusTermsByNodeIds", "Query.converterCampuses",
                "Query.converterCampusesByOrgCode", "Query.converterCampusesByOrgCodes",
                "Query.converterIdChangeByNodeId", "Query.converterIdChanges",
                "Query.converterIdChangesConnection", "Query.converterOrgs", "Query.customerById",
                "Query.customerByIdKey", "Query.customerByPk", "Query.customers", "Query.customersByAddressDistrict",
                "Query.customersByAddressDistrictActive", "Query.customersByAddressKey", "Query.customersByAddresses",
                "Query.customersByCityFilter", "Query.customersByCityId", "Query.customersByCityTwiceFilter", "Query.customersByConditionDistrict", "Query.customersByConditionDistrictFilter",
                "Query.customersByDistrict", "Query.customersByDistrictBean", "Query.customersByIdKey",
                "Query.customersByMultiFieldFilter",
                "Query.customersByNullableAddressIds", "Query.customersByOccupant", "Query.customersByOccupantFilter",
                "Query.customersByOccupantIds",
                "Query.customersByOccupants", "Query.customersByTwoNames", "Query.customersInCityTwice", "Query.customersLivingWith", "Query.customersOfPrincipal",
                "Query.customersSeenByUser", "Query.divergedRefChildren", "Query.divergedRefOrgs",
                "Query.endorsementsByNodeId", "Query.entries", "Query.eventStreams", "Query.eventsTitled", "Query.fanItem", "Query.filmActorByNodeId",
                "Query.filmActorBySingularCompositeNodeId", "Query.filmActorsByCompositeNodeIds",
                "Query.filmActorsByFilmTitle",
                "Query.filmActorsByIdKey", "Query.filmActorsByKey", "Query.filmActorsByNullableNodeIds", "Query.filmActorsByPairList",
                "Query.filmActorsByPairs", "Query.filmActorsFaceted", "Query.filmById", "Query.filmSameRows",
                "Query.films", "Query.filmsAmongArray", "Query.filmsAmongList", "Query.filmsAmongSet",
                "Query.filmsByBridgedActorFirstName", "Query.filmsByCastNames",
                "Query.filmsByEffectiveNullability", "Query.filmsByJunctionActorId",
                "Query.filmsByLanguagePairs", "Query.filmsByLanguages", "Query.filmsByLanguagesList",
                "Query.filmsByNodeIdArg", "Query.filmsByNodeIdArgWithLookupKey",
                "Query.filmsByNodeIdArgWithTitleFilter", "Query.filmsByNullableNodeIds", "Query.filmsByOneOf",
                "Query.filmsByOptionalLanguage", "Query.filmsByOptionalLanguages",
                "Query.filmsByOriginalLanguage", "Query.filmsByOriginalLanguageDescList",
                "Query.filmsByOriginalLanguageId", "Query.filmsByOriginalLanguageList",
                "Query.filmsByOriginalLanguages", "Query.filmsByOwnedTitlePrefix", "Query.filmsByOwnedTitlePrefixFilter", "Query.filmsByPlainInput", "Query.filmsByRateDescTitleAsc",
                "Query.filmsByRecordFilter", "Query.filmsByRelativeTitlePrefix", "Query.filmsByRentalRate", "Query.filmsByRentalRateBounds", "Query.filmsByRentalRateRange",
                "Query.filmsByRentalRateRangeDefaulted", "Query.filmsByRentalRateRangeExplicit",
                "Query.filmsByRepeatedTitlePrefix", "Query.filmsBySameTableNodeId", "Query.filmsBySearchBean", "Query.filmsByTitleBean",
                "Query.filmsByTitleBeans", "Query.filmsByTitleChain", "Query.filmsByTitlePrefix", "Query.filmsByTitleRecordInput", "Query.filmsConnection",
                "Query.filmsConnectionByOptionalIds", "Query.filmsConnectionByRequiredIds",
                "Query.filmsConnectionDesc", "Query.filmsFaceted", "Query.filmsForActorByRentalRate",
                "Query.filmsForOptionalActor",
                "Query.filmsForOptionalActorFilter", "Query.filmsNestedInput",
                "Query.filmsNumberedByArgument", "Query.filmsNumberedByInput",
                "Query.filmsOfConstructedLanguageIds", "Query.filmsOfLanguageIds", "Query.filmsOfLanguageIdsFilter",
                "Query.filmsOfLanguageIdsWithOriginal", "Query.filmsOfPickedLanguageIds", "Query.filmsOrdered",
                "Query.filmsOrderedByOneKeyConnection",
                "Query.filmsOrderedConnection", "Query.filmsOuterOverrideFilterInput",
                "Query.filmsOuterOverridePlainInput", "Query.filmsRated", "Query.filmsRatedAny",
                "Query.filmsRatedInArray", "Query.filmsRatedInBean", "Query.filmsRatedInCondition",
                "Query.filmsRatedInSet", "Query.filmsTitledInAnySet", "Query.filmsTitledInBeanSet", "Query.filmsTitledInSet",
                "Query.filmsWithActors", "Query.filmsWithImplicitInput",
                "Query.filmsWithImplicitInputOuterOverride", "Query.filmsWithInputFieldCondition",
                "Query.filmsWithInputFieldOverride", "Query.filmsWithMultiImplicit",
                "Query.filmsWithNestedImplicit", "Query.happenings", "Query.hostLabelRows", "Query.inventoryById",
                "Query.inventoryItemsByIds", "Query.languageByKey", "Query.languageBySingleKey",
                "Query.languagesByKeyFiltered", "Query.languagesByKeyGenerated", "Query.levelIntervals",
                "Query.namedCitiesByCountryName", "Query.pagedGroups", "Query.partiesWhere",
                "Query.partyCircles", "Query.paymentsByParties", "Query.paymentsByParty",
                "Query.paymentsByPartyFilter", "Query.pivotHosts",
                "Query.presenceDetail",
                "Query.presenceDetailByKey", "Query.presenceDetailNode", "Query.presenceDetailRequired",
                "Query.presenceHostRefs", "Query.presenceHosts", "Query.projectNotesByPlainFilter",
                "Query.projectNotesByPlainFilterConnection", "Query.projectNotesByProject", "Query.projects",
                "Query.recentComedyFilmsForActor", "Query.recentFilmsForActor",
                "Query.recentFilmsForActorConnection", "Query.recentFilmsForActorInferred", "Query.rentalsByInventoryItem", "Query.roleAssignments", "Query.roleHolders", "Query.rowsFilms", "Query.secureNotes", "Query.sessionStores",
                "Query.splitFilterParents", "Query.splitFilterParentsByTargetLabel", "Query.splitParents",
                "Query.squadMembers", "Query.storeById", "Query.stores", "Query.studyLevels",
                "Query.tilganger", "Query.tilgangerAdmin", "Query.tilgangerConnection", "Query.tilgangerSortert", "Query.tooWidesByKey", "Query.tooWidesConnection",
                "Query.validityPeriodsByValidTo", "Query.validityPeriodsByValidToDesc",
                "Query.validityPeriodsByValidToDescList", "Query.validityPeriodsOrdered",
                "Query.xlatChildByParentId", "Query.xlatChildrenByFilter", "Query.xlatChildrenByParentIds",
                "Query.xlatCompChildrenByParentIds");
            // Each line goes as its shape is stated; a root moving between lines is a change to look at,
            // not to re-pin.
            soft.assertThat(held).as("the roots the walk keeps").isEmpty();
        });
    }

    /**
     * The order methods the store's orders are written as, each {@code <schema>.<Table>Orders#<method>}
     * by the names its writer and its callers share, and the root reads that call one: a list or a
     * connection's page the store states whole, read in its default order with no {@code @orderBy} choice.
     */
    @Test
    void theCensusOfTheExampleSchemasOrders() {
        var written = orders.stream()
            .map(order -> {
                var unit = OrderMethodEmitter.className("census", order.table());
                return unit.packageName().substring("census.orders.".length()) + "." + unit.simpleName() + "#"
                    + OrderMethodEmitter.methodName(order.choice());
            })
            .sorted().toList();
        var calling = roots.values().stream()
            .filter(RootQuery.Emitted.class::isInstance).map(RootQuery.Emitted.class::cast)
            .filter(RootReadEmitter::callsOrderMethod)
            .map(root -> root.coordinate() + " " + OrderMethodEmitter.methodName(
                root.dispatch().defaultOrder().choice()))
            .sorted().toList();
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(written).as("the order methods the store's orders are written as").containsExactly(
                "nodeidfixture.TooWideChildOrders#tableKey",
                "nodeidfixture.TooWideOrders#query$tooWidesConnection", "nodeidfixture.TooWideOrders#tableKey",
                "public_.ActorCategoryFilmCountKeyedOrders#actor$filmCountsByCategory",
                "public_.ActorCategoryFilmCountOrders#actor$categoryFilmCounts",
                "public_.ActorCategoryFilmCountOrders#actor$categoryFilmCountsConnection",
                "public_.ActorCategoryFilmCountOrders#actorCategoryCounts$counts",
                "public_.ActorCategoryFilmCountOrders#film$castCategoryFilmCounts",
                "public_.ActorCategoryFilmCountOrders#filmActor$categoryFilmCounts",
                "public_.ActorOrders#actorSort$ACTOR_ID", "public_.ActorOrders#actorSort$FIRST_NAME",
                "public_.ActorOrders#actorSort$LAST_NAME", "public_.ActorOrders#film$actorsByCondition",
                "public_.ActorOrders#film$actorsConnection", "public_.ActorOrders#film$actorsExceptEdFaceted",
                "public_.ActorOrders#film$actorsFaceted", "public_.ActorOrders#film$actorsOrderedBySplit",
                "public_.ActorOrders#film$actorsOrderedConnection",
                "public_.ActorOrders#film$actorsViaJunctionCondition", "public_.ActorOrders#film$castActorsViaChain",
                "public_.ActorOrders#filmInfo$castFaceted", "public_.ActorOrders#query$actorsByFilmFilterConnection",
                "public_.ActorOrders#tableKey", "public_.AddressOrders#tableKey",
                "public_.CatalogueItemOrders#tableKey", "public_.CatalogueOrders#tableKey",
                "public_.CatalogueShelfOrders#tableKey", "public_.CategoryLabelOrders#tableKey",
                "public_.CategoryOrders#category$children", "public_.CategoryOrders#categoryCarrier$children",
                "public_.CategoryOrders#tableKey", "public_.CityOrders#query$citiesFaceted",
                "public_.CityOrders#tableKey", "public_.ContentOrders#film$filmContents",
                "public_.ContentOrders#film$filmContentsByFilmTitle",
                "public_.ContentOrders#query$allContentByFilmTitle",
                "public_.ContentOrders#query$allContentConnectionByFilmTitle",
                "public_.ContentOrders#query$contentEntriesByEntries", "public_.ContentOrders#query$contentEntriesByEntry",
                "public_.ContentOrders#query$contentEntriesByFilter", "public_.ContentOrders#tableKey",
                "public_.ConverterCampusOrders#converterOrg$campuses",
                "public_.ConverterCampusOrders#query$converterCampuses",
                "public_.ConverterCampusOrders#query$converterCampusesByOrgCode",
                "public_.ConverterCampusOrders#query$converterCampusesByOrgCodes",
                "public_.ConverterCampusOrders#query$converterPlacesConnection",
                "public_.ConverterCampusOrders#tableKey",
                "public_.ConverterCampusTermOrders#query$converterCampusTerms",
                "public_.ConverterCampusTermOrders#tableKey",
                "public_.ConverterIdChangeOrders#query$converterIdChanges",
                "public_.ConverterIdChangeOrders#query$converterIdChangesConnection",
                "public_.ConverterIdChangeOrders#tableKey", "public_.ConverterOrgOrders#query$converterOrgs",
                "public_.ConverterOrgOrders#query$divergedRefOrgs",
                "public_.ConverterSiteOrders#query$converterPlacesConnection",
                "public_.CustomerOrders#occupantSort$LAST_NAME", "public_.CustomerOrders#occupantSort$OCCUPANT_ID",
                "public_.CustomerOrders#occupantSort$STORE",
                "public_.CustomerOrders#occupantSort$STORE_DESC_THEN_NAME",
                "public_.CustomerOrders#occupantSort$STORE_THEN_NAME_DESC",
                "public_.CustomerOrders#query$customersByCityTwiceFilter", "public_.CustomerOrders#query$customersByDistrict",
                "public_.CustomerOrders#query$customersByDistrictBean",
                "public_.CustomerOrders#query$customersByOccupant", "public_.CustomerOrders#query$customersByOccupantFilter",
                "public_.CustomerOrders#query$customersByOccupants",
                "public_.CustomerOrders#query$customersByTwoNames",
                "public_.CustomerOrders#query$customersInCityTwice", "public_.CustomerOrders#query$customersLivingWith",
                "public_.CustomerOrders#query$customersOfPrincipal",
                "public_.CustomerOrders#query$occupantsByLastName", "public_.CustomerOrders#query$occupantsOrdered",
                "public_.CustomerOrders#query$occupantsOrderedConnection",
                "public_.CustomerOrders#sessionStore$customersOfPrincipal", "public_.CustomerOrders#store$customers",
                "public_.CustomerOrders#store$customersByAddressDistrict",
                "public_.CustomerOrders#store$customersByAddressDistrictSplit",
                "public_.CustomerOrders#store$customersByFirstName",
                "public_.CustomerOrders#store$customersByFirstNameSplit",
                "public_.CustomerOrders#store$customersByNodeId",
                "public_.CustomerOrders#store$customersByNodeIdSplit", "public_.CustomerOrders#store$customersByOccupant",
                "public_.CustomerOrders#store$customersFirstN",
                "public_.CustomerOrders#store$customersSeenByUser", "public_.CustomerOrders#tableKey",
                "public_.DisplayNameAccountOrders#displayNamedSort$DISPLAY_NAME",
                "public_.DisplayNameAccountOrders#query$displayNamedConnection",
                "public_.DisplayNamePersonOrders#displayNamedSort$DISPLAY_NAME",
                "public_.DisplayNamePersonOrders#query$displayNamedConnection",
                "public_.DivergedRefChildOrders#divergedRefOrg$children",
                "public_.DivergedRefChildOrders#divergedRefOrg$splitChildren",
                "public_.DivergedRefChildOrders#query$divergedRefChildren", "public_.DivergedRefChildOrders#tableKey",
                "public_.EmailOrders#tableKey", "public_.FanBaseOrders#tableKey",
                "public_.FanDetailOrders#fanAlpha$details", "public_.FanDetailOrders#fanBeta$details",
                "public_.FanDetailOrders#fanItem$details", "public_.FanMarkOrders#fanAlpha$marks",
                "public_.FanMarkOrders#fanBeta$marks", "public_.FanOwnerOrders#tableKey",
                "public_.FilmActorOrders#query$filmActorsByFilmTitle",
                "public_.FilmActorOrders#query$filmActorsFaceted", "public_.FilmActorOrders#tableKey",
                "public_.FilmCategoryOrders#tableKey", "public_.FilmEndorsementOrders#tableKey",
                "public_.FilmOrders#actor$recentFilms", "public_.FilmOrders#actor$recentFilmsInferred",
                "public_.FilmOrders#actor$recentFilmsSplit", "public_.FilmOrders#film$castRecentFilms",
                "public_.FilmOrders#filmLanguageSort$LANGUAGE_UPDATED",
                "public_.FilmOrders#filmLanguageSort$ORIGINAL_LANGUAGE", "public_.FilmOrders#filmSort$FILM_ID",
                "public_.FilmOrders#filmSort$RATE_DESC_TITLE_ASC", "public_.FilmOrders#filmSort$RATING",
                "public_.FilmOrders#filmSort$RENTAL_RATE", "public_.FilmOrders#filmSort$TITLE",
                "public_.FilmOrders#language$filmsByOriginalLanguage", "public_.FilmOrders#language$filmsByRentalRate",
                "public_.FilmOrders#language$filmsInlineByOriginalLanguage",
                "public_.FilmOrders#language$filmsInlineByOriginalLanguageDesc",
                "public_.FilmOrders#language$filmsListByOriginalLanguage",
                "public_.FilmOrders#language$filmsListByOriginalLanguageDesc",
                "public_.FilmOrders#language$filmsSplitByOriginalLanguageList",
                "public_.FilmOrders#query$filmsAmongArray", "public_.FilmOrders#query$filmsAmongList",
                "public_.FilmOrders#query$filmsAmongSet", "public_.FilmOrders#query$filmsByLanguages", "public_.FilmOrders#query$filmsByLanguagesList",
                "public_.FilmOrders#query$filmsByOptionalLanguage", "public_.FilmOrders#query$filmsByOriginalLanguage",
                "public_.FilmOrders#query$filmsByOriginalLanguageDescList",
                "public_.FilmOrders#query$filmsByOriginalLanguageId",
                "public_.FilmOrders#query$filmsByOriginalLanguageList",
                "public_.FilmOrders#query$filmsByOwnedTitlePrefix", "public_.FilmOrders#query$filmsByOwnedTitlePrefixFilter", "public_.FilmOrders#query$filmsByRateDescTitleAsc", "public_.FilmOrders#query$filmsByRecordFilter", "public_.FilmOrders#query$filmsByRelativeTitlePrefix", "public_.FilmOrders#query$filmsByRentalRate",
                "public_.FilmOrders#query$filmsByRepeatedTitlePrefix", "public_.FilmOrders#query$filmsBySearchBean", "public_.FilmOrders#query$filmsByTitleBean",
                "public_.FilmOrders#query$filmsByTitleBeans", "public_.FilmOrders#query$filmsByTitleChain", "public_.FilmOrders#query$filmsByTitlePrefix",
                "public_.FilmOrders#query$filmsByTitleRecordInput", "public_.FilmOrders#query$filmsConnection", "public_.FilmOrders#query$filmsConnectionByOptionalIds",
                "public_.FilmOrders#query$filmsConnectionByRequiredIds",
                "public_.FilmOrders#query$filmsConnectionDesc", "public_.FilmOrders#query$filmsFaceted",
                "public_.FilmOrders#query$filmsNumberedByArgument", "public_.FilmOrders#query$filmsNumberedByInput",
                "public_.FilmOrders#query$filmsOfConstructedLanguageIds",
                "public_.FilmOrders#query$filmsOfLanguageIds", "public_.FilmOrders#query$filmsOfLanguageIdsFilter",
                "public_.FilmOrders#query$filmsOfLanguageIdsWithOriginal",
                "public_.FilmOrders#query$filmsOfPickedLanguageIds", "public_.FilmOrders#query$filmsOrdered",
                "public_.FilmOrders#query$filmsOrderedByOneKeyConnection",
                "public_.FilmOrders#query$filmsOrderedConnection",
                "public_.FilmOrders#query$filmsRatedInArray", "public_.FilmOrders#query$filmsRatedInBean",
                "public_.FilmOrders#query$filmsRatedInCondition",
                "public_.FilmOrders#query$filmsRatedInSet", "public_.FilmOrders#query$filmsTitledInAnySet", "public_.FilmOrders#query$filmsTitledInBeanSet", "public_.FilmOrders#query$filmsTitledInSet", "public_.FilmOrders#query$filmsWithActors",
                "public_.FilmOrders#tableKey", "public_.FilmsForActorOrders#actor$filmCards",
                "public_.FilmsForActorOrders#actor$filmCardsSplit", "public_.FilmsForActorOrders#actor$films",
                "public_.FilmsForActorOrders#actor$filmsConnection",
                "public_.FilmsForActorOrders#actor$filmsConnectionSplit",
                "public_.FilmsForActorOrders#actor$filmsNested", "public_.FilmsForActorOrders#actor$filmsSplit",
                "public_.FilmsForActorOrders#actorFilmRateSort$RENTAL_RATE",
                "public_.FilmsForActorOrders#actorFilmSort$FILM_ID", "public_.FilmsForActorOrders#actorFilmSort$TITLE",
                "public_.FilmsForActorOrders#film$castFilms", "public_.FilmsForActorOrders#query$actorFilmsFiltered",
                "public_.FilmsForActorOrders#query$filmsForActorByRentalRate", "public_.InventoryOrders#actor$filmCopies",
                "public_.InventoryOrders#film$Length",
                "public_.InventoryOrders#filmActor$copies", "public_.InventoryOrders#filmActor$copiesSplit",
                "public_.InventoryOrders#filmDetailsCarrier$inventories", "public_.InventoryOrders#stockSheet$items",
                "public_.InventoryOrders#tableKey",
                "public_.JtiEntryOrders#tableKey", "public_.JtiEventOrders#eventStream$eventsByTitle", "public_.JtiEventOrders#tableKey",
                "public_.JtiEventStreamOrders#tableKey",
                "public_.JtiSubjectOrders#tableKey",
                "public_.KeyedNodeOrders#tableKey", "public_.LanguageOrders#tableKey",
                "public_.LevelIntervalOrders#query$levelIntervals", "public_.MailboxOrders#tableKey",
                "public_.MilestoneEventOrders#query$allMilestoneEvents",
                "public_.PagedAOrders#query$pagedItemsByName", "public_.PagedAOrders#tableKey",
                "public_.PagedBOrders#query$pagedItemsByName", "public_.PagedBOrders#tableKey", "public_.PagedGroupOrders#tableKey",
                "public_.PartyCircleOrders#tableKey",
                "public_.PartyIndividualOrders#tableKey", "public_.PartyOrders#tableKey",
                "public_.PaymentOrders#query$paymentsByParties",
                "public_.PaymentOrders#query$paymentsByParty",
                "public_.PaymentOrders#query$paymentsByPartyFilter", "public_.PaymentOrders#tableKey",
                "public_.PivotNestingHostOrders#tableKey",
                "public_.PresenceDetailOrders#tableKey", "public_.PresenceHostOrders#tableKey",
                "public_.PresenceItemOrders#tableKey", "public_.ProjectEventOrders#tableKey",
                "public_.ProjectNoteOrders#tableKey", "public_.ProjectOrders#tableKey",
                "public_.RentalOrders#tableKey",
                "public_.RoleAssignmentOrders#roleAssignment$peers", "public_.RoleAssignmentOrders#roleHolder$roles",
                "public_.RoleAssignmentOrders#tableKey", "public_.RoleHolderOrders#query$roleHolders",
                "public_.RoleHoldingOrders#tableKey",
                "public_.SecureNoteOrders#query$secureNotes",
                "public_.SplitFilterParentOrders#query$splitFilterParents", "public_.SplitFilterParentOrders#tableKey",
                "public_.SplitKeyChildOrders#tableKey", "public_.SplitKeyParentOrders#tableKey",
                "public_.SplitParentOrders#query$splitParents", "public_.SplitParentTagOrders#splitParent$tags",
                "public_.SquadMemberOrders#query$squadMembers",
                "public_.SquadMemberOrders#squadMemberSort$SQUAD_FOUNDER",
                "public_.StaffOrders#occupantSort$LAST_NAME", "public_.StaffOrders#occupantSort$OCCUPANT_ID",
                "public_.StaffOrders#occupantSort$STORE", "public_.StaffOrders#occupantSort$STORE_DESC_THEN_NAME",
                "public_.StaffOrders#occupantSort$STORE_THEN_NAME_DESC",
                "public_.StaffOrders#query$occupantsByLastName", "public_.StaffOrders#query$occupantsOrdered",
                "public_.StaffOrders#query$occupantsOrderedConnection", "public_.StaffOrders#tableKey",
                "public_.StorageBinOrders#tableKey", "public_.StoreOrders#query$sessionStores",
                "public_.StoreOrders#query$stores", "public_.StoreOrders#tableKey",
                "public_.StudyLevelOrders#query$studyLevels", "public_.StudyLevelOrders#tableKey",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#query$tilganger",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#query$tilgangerAdmin",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#query$tilgangerConnection",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#query$tilgangerSortert",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#tilgangSort$ORGANISASJONSKODE",
                "public_.TilgangerForFeidebrukerMedFsFiktivtFnrOrders#tilgangSort$ROLLEKODE",
                "public_.ValidityPeriodOrders#query$validityPeriodsByValidTo",
                "public_.ValidityPeriodOrders#query$validityPeriodsByValidToDesc",
                "public_.ValidityPeriodOrders#query$validityPeriodsByValidToDescList",
                "public_.ValidityPeriodOrders#tableKey", "public_.ValidityPeriodOrders#validityPeriodSort$VALID_TO",
                "public_.ValidityPeriodOrders#validityPeriodSort$VALID_TO_DESC", "public_.XlatChildOrders#tableKey",
                "public_.XlatCompChildOrders#tableKey", "public_.XlatCompParentOrders#tableKey",
                "public_.XlatParentOrders#tableKey");
            soft.assertThat(calling).as("the root reads that call their default order's method").containsExactly(
                "Query.actorFilmsFiltered query$actorFilmsFiltered", "Query.actorsByFilmFilter tableKey",
                "Query.actorsByFilmFilterConnection query$actorsByFilmFilterConnection",
                "Query.actorsByFilmIds tableKey", "Query.addressesByCountryName tableKey",
                "Query.addressesByCustomerIds tableKey", "Query.addressesByCustomerIdsInferred tableKey",
                "Query.allActors tableKey", "Query.allContent tableKey",
                "Query.allContentByFilmTitle query$allContentByFilmTitle", "Query.allContentConnection tableKey",
                "Query.allContentConnectionByFilmTitle query$allContentConnectionByFilmTitle",
                "Query.allContentFaceted tableKey", "Query.allEvents tableKey", "Query.allEventsConnection tableKey",
                "Query.allEventsFaceted tableKey", "Query.allFanItems tableKey", "Query.allFanLabelled tableKey",
                "Query.allFanOwners tableKey", "Query.allIndividuals tableKey",
                "Query.allMilestoneEvents query$allMilestoneEvents", "Query.allParties tableKey",
                "Query.allPartiesConnection tableKey", "Query.allSubjects tableKey",
                "Query.citiesByCountryFilter tableKey", "Query.citiesByCountryName tableKey",
                "Query.citiesFaceted query$citiesFaceted", "Query.constructFilms tableKey",
                "Query.constructLanguages tableKey", "Query.contentEntriesByEntries query$contentEntriesByEntries",
                "Query.contentEntriesByEntry query$contentEntriesByEntry",
                "Query.contentEntriesByFilter query$contentEntriesByFilter", "Query.converterCampusTermByNodeId tableKey",
                "Query.converterCampusTerms query$converterCampusTerms",
                "Query.converterCampusTermsByNodeIds tableKey", "Query.converterCampuses query$converterCampuses",
                "Query.converterCampusesByOrgCode query$converterCampusesByOrgCode",
                "Query.converterCampusesByOrgCodes query$converterCampusesByOrgCodes",
                "Query.converterIdChangeByNodeId tableKey", "Query.converterIdChanges query$converterIdChanges",
                "Query.converterIdChangesConnection query$converterIdChangesConnection",
                "Query.converterOrgs query$converterOrgs", "Query.customers tableKey",
                "Query.customersByAddressDistrict tableKey", "Query.customersByAddressDistrictActive tableKey",
                "Query.customersByAddresses tableKey", "Query.customersByCityFilter tableKey",
                "Query.customersByCityId tableKey", "Query.customersByCityTwiceFilter query$customersByCityTwiceFilter", "Query.customersByConditionDistrict tableKey", "Query.customersByConditionDistrictFilter tableKey",
                "Query.customersByDistrict query$customersByDistrict",
                "Query.customersByDistrictBean query$customersByDistrictBean",
                "Query.customersByMultiFieldFilter tableKey", "Query.customersByNullableAddressIds tableKey",
                "Query.customersByOccupant query$customersByOccupant",
                "Query.customersByOccupantFilter query$customersByOccupantFilter",
                "Query.customersByOccupants query$customersByOccupants",
                "Query.customersByTwoNames query$customersByTwoNames",
                "Query.customersInCityTwice query$customersInCityTwice", "Query.customersLivingWith query$customersLivingWith",
                "Query.customersOfPrincipal query$customersOfPrincipal", "Query.customersSeenByUser tableKey",
                "Query.divergedRefChildren query$divergedRefChildren", "Query.divergedRefOrgs query$divergedRefOrgs",
                "Query.endorsementsByNodeId tableKey", "Query.entries tableKey", "Query.eventStreams tableKey", "Query.eventsTitled tableKey",
                "Query.filmActorBySingularCompositeNodeId tableKey", "Query.filmActorsByCompositeNodeIds tableKey",
                "Query.filmActorsByFilmTitle query$filmActorsByFilmTitle",
                "Query.filmActorsByNullableNodeIds tableKey", "Query.filmActorsByPairList tableKey",
                "Query.filmActorsByPairs tableKey", "Query.filmActorsFaceted query$filmActorsFaceted",
                "Query.filmSameRows tableKey", "Query.films tableKey", "Query.filmsAmongArray query$filmsAmongArray", "Query.filmsAmongList query$filmsAmongList",
                "Query.filmsAmongSet query$filmsAmongSet", "Query.filmsByBridgedActorFirstName tableKey",
                "Query.filmsByCastNames tableKey", "Query.filmsByEffectiveNullability tableKey",
                "Query.filmsByJunctionActorId tableKey", "Query.filmsByLanguagePairs tableKey",
                "Query.filmsByLanguages query$filmsByLanguages",
                "Query.filmsByLanguagesList query$filmsByLanguagesList", "Query.filmsByNodeIdArg tableKey",
                "Query.filmsByNodeIdArgWithTitleFilter tableKey", "Query.filmsByNullableNodeIds tableKey",
                "Query.filmsByOneOf tableKey", "Query.filmsByOptionalLanguage query$filmsByOptionalLanguage",
                "Query.filmsByOptionalLanguages tableKey",
                "Query.filmsByOriginalLanguage query$filmsByOriginalLanguage",
                "Query.filmsByOriginalLanguageDescList query$filmsByOriginalLanguageDescList",
                "Query.filmsByOriginalLanguageId query$filmsByOriginalLanguageId",
                "Query.filmsByOriginalLanguageList query$filmsByOriginalLanguageList",
                "Query.filmsByOriginalLanguages tableKey", "Query.filmsByOwnedTitlePrefix query$filmsByOwnedTitlePrefix", "Query.filmsByOwnedTitlePrefixFilter query$filmsByOwnedTitlePrefixFilter", "Query.filmsByPlainInput tableKey",
                "Query.filmsByRateDescTitleAsc query$filmsByRateDescTitleAsc",
                "Query.filmsByRecordFilter query$filmsByRecordFilter", "Query.filmsByRelativeTitlePrefix query$filmsByRelativeTitlePrefix", "Query.filmsByRentalRate query$filmsByRentalRate", "Query.filmsByRentalRateBounds tableKey",
                "Query.filmsByRentalRateRange tableKey", "Query.filmsByRentalRateRangeDefaulted tableKey",
                "Query.filmsByRentalRateRangeExplicit tableKey", "Query.filmsByRepeatedTitlePrefix query$filmsByRepeatedTitlePrefix", "Query.filmsBySameTableNodeId tableKey",
                "Query.filmsBySearchBean query$filmsBySearchBean", "Query.filmsByTitleBean query$filmsByTitleBean",
                "Query.filmsByTitleBeans query$filmsByTitleBeans",
                "Query.filmsByTitleChain query$filmsByTitleChain", "Query.filmsByTitlePrefix query$filmsByTitlePrefix", "Query.filmsByTitleRecordInput query$filmsByTitleRecordInput", "Query.filmsConnection query$filmsConnection",
                "Query.filmsConnectionByOptionalIds query$filmsConnectionByOptionalIds",
                "Query.filmsConnectionByRequiredIds query$filmsConnectionByRequiredIds",
                "Query.filmsConnectionDesc query$filmsConnectionDesc", "Query.filmsFaceted query$filmsFaceted",
                "Query.filmsForActorByRentalRate query$filmsForActorByRentalRate",
                "Query.filmsForOptionalActor tableKey", "Query.filmsForOptionalActorFilter tableKey",
                "Query.filmsNestedInput tableKey",
                "Query.filmsNumberedByArgument query$filmsNumberedByArgument", "Query.filmsNumberedByInput query$filmsNumberedByInput",
                "Query.filmsOfConstructedLanguageIds query$filmsOfConstructedLanguageIds",
                "Query.filmsOfLanguageIds query$filmsOfLanguageIds",
                "Query.filmsOfLanguageIdsFilter query$filmsOfLanguageIdsFilter",
                "Query.filmsOfLanguageIdsWithOriginal query$filmsOfLanguageIdsWithOriginal",
                "Query.filmsOfPickedLanguageIds query$filmsOfPickedLanguageIds",
                "Query.filmsOrdered query$filmsOrdered",
                "Query.filmsOrderedByOneKeyConnection query$filmsOrderedByOneKeyConnection",
                "Query.filmsOrderedConnection query$filmsOrderedConnection",
                "Query.filmsOuterOverrideFilterInput tableKey", "Query.filmsOuterOverridePlainInput tableKey",
                "Query.filmsRated tableKey", "Query.filmsRatedAny tableKey",
                "Query.filmsRatedInArray query$filmsRatedInArray",
                "Query.filmsRatedInBean query$filmsRatedInBean",
                "Query.filmsRatedInCondition query$filmsRatedInCondition",
                "Query.filmsRatedInSet query$filmsRatedInSet",
                "Query.filmsTitledInAnySet query$filmsTitledInAnySet",
                "Query.filmsTitledInBeanSet query$filmsTitledInBeanSet",
                "Query.filmsTitledInSet query$filmsTitledInSet",
                "Query.filmsWithActors query$filmsWithActors", "Query.filmsWithImplicitInput tableKey",
                "Query.filmsWithImplicitInputOuterOverride tableKey", "Query.filmsWithInputFieldCondition tableKey",
                "Query.filmsWithInputFieldOverride tableKey", "Query.filmsWithMultiImplicit tableKey",
                "Query.filmsWithNestedImplicit tableKey", "Query.happenings tableKey", "Query.hostLabelRows tableKey",
                "Query.inventoryItemsByIds tableKey", "Query.levelIntervals query$levelIntervals",
                "Query.namedCitiesByCountryName tableKey", "Query.pagedGroups tableKey", "Query.partiesWhere tableKey",
                "Query.partyCircles tableKey", "Query.paymentsByParties query$paymentsByParties",
                "Query.paymentsByParty query$paymentsByParty",
                "Query.paymentsByPartyFilter query$paymentsByPartyFilter", "Query.pivotHosts tableKey",
                "Query.presenceHosts tableKey",
                "Query.projectNotesByPlainFilter tableKey", "Query.projectNotesByPlainFilterConnection tableKey",
                "Query.projectNotesByProject tableKey", "Query.projects tableKey",
                "Query.recentComedyFilmsForActor tableKey", "Query.recentFilmsForActor tableKey",
                "Query.recentFilmsForActorConnection tableKey", "Query.recentFilmsForActorInferred tableKey",
                "Query.rentalsByInventoryItem tableKey", "Query.roleAssignments tableKey",
                "Query.roleHolders query$roleHolders", "Query.rowsFilms tableKey", "Query.secureNotes query$secureNotes",
                "Query.sessionStores query$sessionStores", "Query.splitFilterParents query$splitFilterParents",
                "Query.splitFilterParentsByTargetLabel tableKey", "Query.splitParents query$splitParents",
                "Query.squadMembers query$squadMembers", "Query.stores query$stores",
                "Query.studyLevels query$studyLevels", "Query.tilganger query$tilganger",
                "Query.tilgangerAdmin query$tilgangerAdmin", "Query.tilgangerConnection query$tilgangerConnection",
                "Query.tilgangerSortert query$tilgangerSortert",
                "Query.tooWidesConnection query$tooWidesConnection",
                "Query.validityPeriodsByValidTo query$validityPeriodsByValidTo",
                "Query.validityPeriodsByValidToDesc query$validityPeriodsByValidToDesc",
                "Query.validityPeriodsByValidToDescList query$validityPeriodsByValidToDescList",
                "Query.validityPeriodsOrdered tableKey", "Query.xlatChildByParentId tableKey",
                "Query.xlatChildrenByFilter tableKey", "Query.xlatChildrenByParentIds tableKey",
                "Query.xlatCompChildrenByParentIds tableKey");
        });
    }

    /**
     * Which of the multi-tenant example's root reads the store states whole, which of those it routes
     * by the tenant their arguments name, as their stored connection says, and why each of the rest
     * stays the walk's. A read marked {@code @tenantFanOut} runs on each tenant's key in turn, a scatter
     * the store emits.
     */
    @Test
    void theCensusOfTheMultiTenantExampleSchemasRootReads() {
        var census = RootCensus.of(tenantRoots);
        var routed = census.emitted().stream()
            .filter(coordinate -> tenantConnections.containsKey(coordinate)
                && tenantConnections.get(coordinate).outcome() == ConnectionQuery.Outcome.ROUTED)
            .toList();
        var scattered = census.emitted().stream()
            .filter(coordinate -> tenantConnections.containsKey(coordinate)
                && tenantConnections.get(coordinate).outcome() == ConnectionQuery.Outcome.SCATTER)
            .toList();
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(census.nodes()).as("the node fetchers the store emits")
                .containsExactly("Query.node", "Query.nodes");
            soft.assertThat(census.multiTables()).as("the roots over several tables the store emits")
                .containsExactly("Query.filmHoldings", "Query.globalThings");
            soft.assertThat(routed).as("the roots the store emits and routes by their tenant")
                .containsExactly("Query.filmActorsByNodeId", "Query.filmActorsWhere", "Query.films",
                    "Query.filmsByKey", "Query.filmsByWireId", "Query.filmsConnectionScoped",
                    "Query.filmsOfTenant", "Query.filmsUnderOverride");
            soft.assertThat(scattered).as("the roots the store emits once per tenant")
                .containsExactly("Query.filmsEverywhere", "Query.filmsEverywhereStrict", "Query.filmsNarrowable",
                    "Query.filmsNarrowableByIds", "Query.filmsNarrowableByWireId");
            soft.assertThat(census.emitted()).as("the roots the store emits").containsExactly(
                "Query.bookmarks", "Query.endorsements", "Query.filmActorsByNodeId", "Query.filmActorsWhere",
                "Query.films", "Query.filmsByKey", "Query.filmsByWireId", "Query.filmsConnectionScoped",
                "Query.filmsEverywhere", "Query.filmsEverywhereStrict", "Query.filmsNarrowable",
                "Query.filmsNarrowableByIds", "Query.filmsNarrowableByWireId",
                "Query.filmsOfTenant", "Query.filmsUnderOverride", "Query.languages", "Query.languagesConnection",
                "Query.shelves");
            soft.assertThat(census.held()).as("the roots the walk keeps").isEmpty();
            // The shelves' items page, routed by each shelf's tenant, read at the second column of the
            // shelf's key, the stored PARENT_ROW slot's position.
            var items = tenantConnections.get("Shelf.items");
            soft.assertThat(items.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
            soft.assertThat(items.vouched()).isFalse();
            soft.assertThat(items.parentKeyPosition()).contains(1);
            soft.assertThat(items.slots()).as("a parent row's slot is not one of the call's own").isEmpty();
        });
    }

    /** One schema's root reads, sorted by what the store states of each. */
    private record RootCensus(List<String> emitted, List<String> nodes, List<String> multiTables,
                              Map<String, List<String>> held) {
        static RootCensus of(Map<String, RootQuery.Result> results) {
            var census = new RootCensus(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new TreeMap<>());
            for (var result : results.values()) {
                switch (result) {
                    case RootQuery.Emitted e -> census.emitted().add(e.coordinate());
                    case RootQuery.NodeFetcher n -> census.nodes().add(n.coordinate());
                    case RootQuery.MultiTable m -> census.multiTables().add(m.coordinate());
                    case RootQuery.NotYet n -> census.held().computeIfAbsent(n.reason().name(),
                        k -> new ArrayList<>()).add(n.coordinate());
                }
            }
            java.util.Collections.sort(census.emitted());
            java.util.Collections.sort(census.nodes());
            java.util.Collections.sort(census.multiTables());
            census.held().values().forEach(java.util.Collections::sort);
            return census;
        }
    }

    @Test
    void theCensusOfTheExampleSchemasInserts() {
        var census = new TreeMap<String, List<String>>();
        var host = ClassName.get("census", "Inserts");
        var type = TypeSpec.classBuilder(host).addModifiers(Modifier.PUBLIC);
        var units = new java.util.HashMap<String, TypeSpec>();
        var outbox = new OutboxEmitter.Runtime(ClassName.get("census", "EmitException"),
            (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
            new OutboxEmitter.ErrorReads() {
                @Override
                public com.palantir.javapoet.CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }

                @Override
                public com.palantir.javapoet.CodeBlock fieldRead(String memberType, String field, String sourceLocal,
                                                                 String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }
            });
        var runtime = new InsertEmitter.Runtime("census", ClassName.get("census", "SelectionOccurrences"),
            target -> ClassName.get("census", target),
            new NodeIdDecodeEmitter.Runtime(ClassName.get("census.util", NodeIdEncoderClassGenerator.CLASS_NAME), "census"),
            outbox, HandedLoadHarness.names("census"));
        for (var row : inserts) {
            // Without its @outbox companions, which the outbox emitters' own censuses cover.
            var rendered = InsertEmitter.render(row, host, OutboxQuery.FieldOutbox.none(), runtime);
            census.computeIfAbsent(EMITTED, k -> new ArrayList<>()).add(row.coordinate());
            type.addMethod(rendered.body());
            rendered.helpers().forEach(type::addMethod);
            var targets = new ArrayList<String>();
            if (row.answer() instanceof InsertQuery.Answer.Records records) {
                targets.add(records.load().page().returnType());
                if (records.load().page().selection() instanceof PageValues.Participants told) {
                    targets.addAll(told.told().participantTypes());
                }
            }
            targets.forEach(t -> units.putIfAbsent("census." + t, EmissionStubs.projectionStub(t)));
        }
        units.put(host.canonicalName(), type.build());
        units.put("census.SelectionOccurrences", discriminatingSelectionStub());
        units.put("census.schema.OwnedConnections", EmissionStubs.ownedConnectionsStub());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, "census", List.of())) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator.generate("census")) {
            units.put("census.schema." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        assertThat(census.get(EMITTED)).as("the inserts the store emits").containsExactly(
            "Mutation.createContent", "Mutation.createContents",
            "Mutation.createFilm", "Mutation.createFilmActor", "Mutation.createFilmBookmarks",
            "Mutation.createFilmErrorsPayload", "Mutation.createFilmIdPayload", "Mutation.createFilmLift",
            "Mutation.createFilmNested", "Mutation.createFilmOutbox", "Mutation.createFilmPayload",
            "Mutation.createFilmPayloadCall", "Mutation.createFilmPayloadRequired", "Mutation.createFilmServicePayload", "Mutation.createFilmSessionOutbox",
            "Mutation.createFilmTwicePayload",
            "Mutation.createFilmWithErrors", "Mutation.createFilms",
            "Mutation.createFilmsOutbox", "Mutation.createFilmsPayload", "Mutation.createFilmsPayloadOutbox",
            "Mutation.createFilmsReturnDerivedPayload", "Mutation.createFilmsSharingIds",
            "Mutation.createFilmsWithErrors",
            "Mutation.createFilmsWithErrorsNonNull", "Mutation.createKeyedNode", "Mutation.createKeyedNodes",
            "Mutation.createTooWides", "Mutation.insertBookmarkOverlap", "Mutation.insertBookmarkOverlaps", "Mutation.insertEmailReplies",
            "Mutation.insertEmailReply", "Mutation.insertEndorsementNestedOverlap",
            "Mutation.insertEndorsementOverlap", "Mutation.insertEndorsementsNestedOverlap",
            "Mutation.insertFilmReportingFailure", "Mutation.scopeInsertDeferredChild",
            "Mutation.scopeInsertDeferredChildCatchAll", "Mutation.scopeInsertMarker",
            "Mutation.scopeInsertMarkerPayload");
        assertThat(census).as("every insert of the example schema is emitted").containsOnlyKeys(EMITTED);
    }

    @Test
    void theCensusOfTheExampleSchemasDeletes() {
        var host = ClassName.get("census", "Deletes");
        var type = TypeSpec.classBuilder(host).addModifiers(Modifier.PUBLIC);
        var units = new java.util.HashMap<String, TypeSpec>();
        var outbox = new OutboxEmitter.Runtime(ClassName.get("census", "EmitException"),
            (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
            new OutboxEmitter.ErrorReads() {
                @Override
                public com.palantir.javapoet.CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }

                @Override
                public com.palantir.javapoet.CodeBlock fieldRead(String memberType, String field, String sourceLocal,
                                                                 String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }
            });
        var runtime = new DeleteEmitter.Runtime("census",
            new NodeIdDecodeEmitter.Runtime(ClassName.get("census.util", NodeIdEncoderClassGenerator.CLASS_NAME), "census"),
            outbox);
        var emitted = new java.util.TreeSet<String>();
        for (var row : deletes.rows()) {
            // Without its @outbox companions, which the outbox emitters' own censuses cover.
            var rendered = DeleteEmitter.render(row, OutboxQuery.FieldOutbox.none(), runtime);
            emitted.add(row.coordinate());
            type.addMethod(rendered.body());
            rendered.helpers().forEach(type::addMethod);
        }
        units.put(host.canonicalName(), type.build());
        units.put("census.schema.OwnedConnections", EmissionStubs.ownedConnectionsStub());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, "census", List.of())) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.ZeroRowsMatchedExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator.generate("census")) {
            units.put("census.schema." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        assertThat(emitted).as("the deletes the store emits").isNotEmpty();
        assertThat(emitted).as("every delete of the example schema is emitted")
            .containsExactlyInAnyOrderElementsOf(deletes.fields());
    }

    @Test
    void theCensusOfTheExampleSchemasUpdates() {
        var host = ClassName.get("census", "Updates");
        var type = TypeSpec.classBuilder(host).addModifiers(Modifier.PUBLIC);
        var units = new java.util.HashMap<String, TypeSpec>();
        var outbox = new OutboxEmitter.Runtime(ClassName.get("census", "EmitException"),
            (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
            new OutboxEmitter.ErrorReads() {
                @Override
                public com.palantir.javapoet.CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }

                @Override
                public com.palantir.javapoet.CodeBlock fieldRead(String memberType, String field, String sourceLocal,
                                                                 String envLocal) {
                    return com.palantir.javapoet.CodeBlock.of("null");
                }
            });
        var runtime = new UpdateEmitter.Runtime("census", ClassName.get("census", "SelectionOccurrences"),
            target -> ClassName.get("census", target),
            new NodeIdDecodeEmitter.Runtime(ClassName.get("census.util", NodeIdEncoderClassGenerator.CLASS_NAME), "census"),
            outbox, HandedLoadHarness.names("census"));
        var emitted = new java.util.TreeSet<String>();
        for (var row : updates.rows()) {
            // Without its @outbox companions, which the outbox emitters' own censuses cover.
            var rendered = UpdateEmitter.render(row, OutboxQuery.FieldOutbox.none(), runtime);
            emitted.add(row.coordinate());
            type.addMethod(rendered.body());
            rendered.helpers().forEach(type::addMethod);
            var targets = new ArrayList<String>();
            if (row.answer() instanceof InsertQuery.Answer.Records records) {
                targets.add(records.load().page().returnType());
                if (records.load().page().selection() instanceof PageValues.Participants told) {
                    targets.addAll(told.told().participantTypes());
                }
            }
            targets.forEach(t -> units.putIfAbsent("census." + t, EmissionStubs.projectionStub(t)));
        }
        units.put(host.canonicalName(), type.build());
        units.put("census.SelectionOccurrences", discriminatingSelectionStub());
        units.put("census.schema.OwnedConnections", EmissionStubs.ownedConnectionsStub());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, "census", List.of())) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put("census.util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.ZeroRowsMatchedExceptionClassGenerator.generate()) {
            units.put("census.schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator.generate("census")) {
            units.put("census.schema." + spec.name(), spec);
        }
        EmittedCodeHarness.compileStrictly(units).close();
        assertThat(emitted).as("the updates the store emits").isNotEmpty();
        assertThat(emitted).as("every update of the example schema is emitted")
            .containsExactlyInAnyOrderElementsOf(updates.fields());
    }

    /**
     * The selection helper a discriminated lift calls as well as a plain one: {@code ownFields} grouping
     * the selection by type, and {@code restrictTo} narrowing it to a participant.
     */
    private static TypeSpec discriminatingSelectionStub() {
        TypeName grouped = ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class),
            ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get("graphql.schema", "SelectedField")));
        return TypeSpec.classBuilder("SelectionOccurrences").addModifiers(javax.lang.model.element.Modifier.PUBLIC)
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder("ownFields")
                .addModifiers(javax.lang.model.element.Modifier.PUBLIC, javax.lang.model.element.Modifier.STATIC)
                .returns(grouped)
                .addParameter(ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet"), "set")
                .addStatement("return $T.of()", Map.class).build())
            .addMethod(com.palantir.javapoet.MethodSpec.methodBuilder("restrictTo")
                .addModifiers(javax.lang.model.element.Modifier.PUBLIC, javax.lang.model.element.Modifier.STATIC)
                .returns(grouped)
                .addParameter(grouped, "selection")
                .addParameter(String.class, "type")
                .addParameter(ParameterizedTypeName.get(ClassName.get(java.util.Set.class), ClassName.get(String.class)),
                    "shared")
                .addStatement("return selection").build())
            .build();
    }
}
