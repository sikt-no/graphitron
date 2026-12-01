package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.conditions.InputFieldConditionFixtures;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Field occurrences' conditions emitted from the store's rows, compiled and run against PostgreSQL:
 * each one selects the films the same filter written by hand by jOOQ selects, for values present,
 * absent, empty and read through input objects. Read over the {@code scenarios/condition-filter}
 * fact document.
 */
@ExecutionTier
class ConditionEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "conditions";
    private static final no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film FILM = Tables.FILM;

    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> com.palantir.javapoet.CodeBlock.of("env.getGraphQlContext().get($S)", key),
        coordinate -> com.palantir.javapoet.CodeBlock.of("null"),
        (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
        new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE));

    private static EmittedCodeHarness harness;
    private static Method encode;
    private static Map<String, Method> conditions;
    private static Map<String, ConditionEmitter.Result> results;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<ConditionQuery.Row> rows, NodeIdDecodeQuery decodes,
                    Map<BuildQuery.Root, BuildQuery.Result> builds) {}
        var read = FACTS.read("scenarios/condition-filter",
            graph -> new Read(ConditionQuery.read(graph.handle()), NodeIdDecodeQuery.read(graph.handle()),
                BuildQuery.read(graph.handle())));
        var rows = read.rows();
        var type = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        results = new HashMap<>();
        for (var row : rows) {
            var name = row.coordinate().substring(row.coordinate().indexOf('.') + 1);
            var result = ConditionEmitter.emit(row, name, read.decodes(), RUNTIME,
                no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass(PACKAGE), read.builds());
            results.put(row.coordinate(), result);
            if (result instanceof ConditionEmitter.Result.Emitted emitted) {
                type.addMethod(emitted.method());
                emitted.helpers().forEach(type::addMethod);
            }
        }
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Conditions", type.build());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(List.of(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        encode = harness.load(ENCODER.reflectionName()).getMethod("encode", String.class, Object[].class);
        conditions = new HashMap<>();
        for (var m : harness.load(PACKAGE + ".Conditions").getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) conditions.put(m.getName(), m);
        }
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Condition condition(String name, Map<String, Object> args) throws Exception {
        return (Condition) conditions.get(name).invoke(null, FILM, args);
    }

    /** The films the condition selects, by key, in key order. */
    private static List<Integer> films(Condition condition) {
        return TestDatabase.dsl().select(FILM.FILM_ID).from(FILM).where(condition).orderBy(FILM.FILM_ID)
            .fetch(FILM.FILM_ID);
    }

    private static Map<String, Object> args(Object... pairs) {
        var args = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
        return args;
    }

    @Test
    @DisplayName("every field with filters is emitted, and the lookup's keys leave only its other filter")
    void everyFieldIsEmitted() {
        assertThat(results).allSatisfy((coordinate, result) ->
            assertThat(result).as(coordinate).isInstanceOf(ConditionEmitter.Result.Emitted.class));
        assertThat(conditions).containsOnlyKeys("filmsByTitle", "filmById", "filmsByLengths", "filmsByFilter",
            "filmsByKey", "customersByCityId", "filmsByCast", "filmsByBridgedActorFirstName", "filmByNodeId",
            "filmsByNodeIds", "filmActorsByNodeIds", "inventoriesByFilm", "filmsByRating", "filmsByTitlePrefix",
            "filmsByLengthAndTitlePrefix", "filmsByTitleOverridden", "customersSeen", "filmsByTitleBean",
            "projectNotesByProject", "filmsByOptionalLanguage", "filmsByLanguages", "filmsByLanguagesWithOriginal",
            "filmsByPickedLanguages", "customersByAddressOverride", "customersByAddressBoth",
            "customersByAddressArgument", "customersByAddressFlag", "customersInDistrict", "customersByCityName",
            "addressesByResident", "addressesByResidentOverride", "addressesByResidentId", "contentBy");
    }

    @Test
    @DisplayName("a @condition taking a bean gets the input object made into it, null where it is absent")
    void authoredTakingABean() throws Exception {
        var title = TestDatabase.dsl().select(FILM.TITLE).from(FILM).orderBy(FILM.FILM_ID).limit(1).fetchOne(FILM.TITLE);
        assertThat(films(condition("filmsByTitleBean", args("by", args("title", title)))))
            .isEqualTo(films(FILM.TITLE.eq(title))).isNotEmpty();
        assertThat(films(condition("filmsByTitleBean", args()))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("a @condition reading a context key takes the environment and reads the key off its context")
    void authoredReadingTheContext() throws Exception {
        var customer = Tables.CUSTOMER;
        var env = graphql.schema.DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(graphql.GraphQLContext.of(Map.of("userId", "mary"))).build();
        var condition = (Condition) conditions.get("customersSeen").invoke(null, customer, args(), env);
        assertThat(TestDatabase.dsl().select(customer.CUSTOMER_ID).from(customer).where(condition)
                .orderBy(customer.CUSTOMER_ID).fetch(customer.CUSTOMER_ID))
            .isEqualTo(TestDatabase.dsl().select(customer.CUSTOMER_ID).from(customer)
                .where(customer.FIRST_NAME.equalIgnoreCase("mary")).orderBy(customer.CUSTOMER_ID)
                .fetch(customer.CUSTOMER_ID))
            .isNotEmpty();
    }

    @Test
    @DisplayName("an argument's @condition with override: true calls its method on the table with the argument's value")
    void authoredOnAnArgument() throws Exception {
        assertThat(films(condition("filmsByTitlePrefix", args("titlePrefix", "AC"))))
            .isEqualTo(films(FILM.TITLE.startsWith("AC"))).isNotEmpty();
        assertThat(films(condition("filmsByTitlePrefix", args()))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("a @condition composes with the generated terms it does not override")
    void authoredBesideGenerated() throws Exception {
        assertThat(films(condition("filmsByLengthAndTitlePrefix", args("length", 86, "titlePrefix", "A"))))
            .isEqualTo(films(FILM.LENGTH.eq((short) 86).and(FILM.TITLE.startsWith("A"))));
    }

    @Test
    @DisplayName("a field's @condition with override: true replaces the generated term, its argument taken by type")
    void authoredOverridingTheField() throws Exception {
        assertThat(films(condition("filmsByTitleOverridden", args("title", "AC"))))
            .isEqualTo(films(FILM.TITLE.startsWith("AC"))).isNotEmpty();
    }

    @Test
    @DisplayName("a nullable scalar compares by equality when present and filters nothing when absent")
    void nullableScalar() throws Exception {
        var title = TestDatabase.dsl().select(FILM.TITLE).from(FILM).orderBy(FILM.FILM_ID).limit(1).fetchOne(FILM.TITLE);
        assertThat(films(condition("filmsByTitle", args("title", title)))).isEqualTo(films(FILM.TITLE.eq(title)));
        assertThat(films(condition("filmsByTitle", args()))).isEqualTo(films(DSL.noCondition()));
        assertThat(films(condition("filmsByTitle", args("title", null)))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("a non-null scalar is compared unguarded")
    void nonNullScalar() throws Exception {
        assertThat(films(condition("filmById", args("filmId", 3)))).containsExactly(3);
        assertThat(condition("filmById", args("filmId", 3))).hasToString(FILM.FILM_ID.eq(3).toString());
    }

    @Test
    @DisplayName("a list compares by membership, and an absent or empty list filters nothing")
    void list() throws Exception {
        var lengths = List.<Object>of(86, 48);
        assertThat(films(condition("filmsByLengths", args("lengths", lengths))))
            .isEqualTo(films(FILM.LENGTH.in(lengths)));
        assertThat(films(condition("filmsByLengths", args("lengths", List.of())))).isEqualTo(films(DSL.noCondition()));
        assertThat(films(condition("filmsByLengths", args()))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("input fields are read through their input objects, and an absent object filters nothing")
    void throughInputObjects() throws Exception {
        var film = TestDatabase.dsl().selectFrom(FILM).orderBy(FILM.FILM_ID).limit(1).fetchOne();
        var filter = args("title", film.getTitle(), "releaseYear", film.getReleaseYear(),
            "inner", args("length", film.getLength()));
        assertThat(films(condition("filmsByFilter", args("filter", filter)))).isEqualTo(films(DSL.and(
            FILM.TITLE.eq(film.getTitle()), FILM.RELEASE_YEAR.eq(film.getReleaseYear()), FILM.LENGTH.eq(film.getLength()))));
        assertThat(films(condition("filmsByFilter", args("filter", args("inner", null)))))
            .isEqualTo(films(DSL.noCondition()));
        assertThat(films(condition("filmsByFilter", args()))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("a lookup's key argument writes nothing, its other argument filters")
    void lookupKey() throws Exception {
        assertThat(condition("filmsByKey", args("film_id", List.of(1, 2), "title", "X")))
            .hasToString(FILM.TITLE.eq("X").toString());
    }

    @Test
    @DisplayName("a value whose path steps over a key filters by a correlated EXISTS, converted at the reached column")
    void reachedOverOneKey() throws Exception {
        var customer = Tables.CUSTOMER;
        var address = Tables.ADDRESS;
        var city = TestDatabase.dsl().select(address.CITY_ID).from(customer).join(address)
            .on(address.ADDRESS_ID.eq(customer.ADDRESS_ID)).orderBy(customer.CUSTOMER_ID).limit(1).fetchOne(address.CITY_ID);
        // An ID arrives as a string, and binds as the integer column it lands on.
        var condition = (Condition) conditions.get("customersByCityId").invoke(null, customer, args("cityId", String.valueOf(city)));
        var expected = customer.ADDRESS_ID.in(DSL.select(address.ADDRESS_ID).from(address).where(address.CITY_ID.eq(city)));
        assertThat(customers(condition)).isNotEmpty().isEqualTo(customers(expected));
        assertThat(customers((Condition) conditions.get("customersByCityId").invoke(null, customer, args())))
            .isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("a path over two keys, read through an input object, comes back once per film however many actors match")
    void reachedOverTwoKeys() throws Exception {
        var actorName = TestDatabase.dsl().select(Tables.ACTOR.FIRST_NAME).from(Tables.ACTOR).orderBy(Tables.ACTOR.ACTOR_ID)
            .limit(1).fetchOne(Tables.ACTOR.FIRST_NAME);
        var expected = FILM.FILM_ID.in(DSL.select(Tables.FILM_ACTOR.FILM_ID).from(Tables.FILM_ACTOR).join(Tables.ACTOR)
            .on(Tables.ACTOR.ACTOR_ID.eq(Tables.FILM_ACTOR.ACTOR_ID)).where(Tables.ACTOR.FIRST_NAME.eq(actorName)));
        assertThat(films(condition("filmsByCast", args("cast", args("firstName", actorName))))).isNotEmpty()
            .isEqualTo(films(expected));
        assertThat(films(condition("filmsByBridgedActorFirstName", args("firstName", actorName))))
            .isEqualTo(films(expected));
    }

    @Test
    @DisplayName("a reached condition applied inside an aliased statement names its steps one nesting level below that alias")
    void reachedUnderAnAlias() throws Exception {
        var outer = FILM.as("outer_film");
        var condition = (Condition) conditions.get("filmsByCast").invoke(null, outer, args("cast", args("firstName", "X")));
        assertThat(condition.toString())
            .contains("\"film_actor_firstName_0_d1\"").contains("\"actor_firstName_1_d1\"");
        var nested = (Condition) conditions.get("filmsByCast").invoke(null, FILM.as("film_x_d7"),
            args("cast", args("firstName", "X")));
        assertThat(nested.toString())
            .contains("\"film_actor_firstName_0_d8\"").contains("\"actor_firstName_1_d8\"");
    }

    @Test
    @DisplayName("an enum compares as the column's constant of its name, a list of them too, where name and literal differ")
    void enums() throws Exception {
        var nc17 = no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating.NC_17;
        assertThat(films(condition("filmsByRating", args("rating", "NC_17")))).isNotEmpty()
            .isEqualTo(films(FILM.RATING.eq(nc17)));
        assertThat(films(condition("filmsByRating", args("filter", args("ratings", List.of("NC_17", "G"))))))
            .isEqualTo(films(FILM.RATING.in(nc17, no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating.G)));
    }

    private static String id(String typeId, Object... key) throws Exception {
        return (String) encode.invoke(null, typeId, key);
    }

    @Test
    @DisplayName("a node id compares its key on its own table, and an id of another type is the client's error")
    void nodeId() throws Exception {
        assertThat(films(condition("filmByNodeId", args("id", id("F", 3))))).containsExactly(3);
        assertThatThrownBy(() -> condition("filmByNodeId", args("id", id("FilmActor", 1, 1))))
            .hasRootCauseMessage("Invalid node id \"" + id("FilmActor", 1, 1)
                + "\" for this argument: decodes to type \"FilmActor\", expected a Film id");
    }

    @Test
    @DisplayName("a list of node ids compares by membership, and an empty one filters nothing")
    void nodeIds() throws Exception {
        assertThat(films(condition("filmsByNodeIds", args("ids", List.of(id("F", 1), id("F", 2)))))).containsExactly(1, 2);
        assertThat(films(condition("filmsByNodeIds", args("ids", List.of())))).isEqualTo(films(DSL.noCondition()));
    }

    @Test
    @DisplayName("a node id of a composite key compares as a row value")
    void compositeNodeIds() throws Exception {
        var filmActor = Tables.FILM_ACTOR;
        var pair = TestDatabase.dsl().selectFrom(filmActor).orderBy(filmActor.ACTOR_ID, filmActor.FILM_ID).limit(1).fetchOne();
        var condition = (Condition) conditions.get("filmActorsByNodeIds").invoke(null, filmActor,
            args("ids", List.of(id("FilmActor", pair.getActorId(), pair.getFilmId()))));
        assertThat(TestDatabase.dsl().selectFrom(filmActor).where(condition).fetch())
            .singleElement().satisfies(r -> assertThat(r.getFilmId()).isEqualTo(pair.getFilmId()));
    }

    @Test
    @DisplayName("a node id on a table referencing the node compares that table's foreign key")
    void nodeIdThroughForeignKey() throws Exception {
        var inventory = Tables.INVENTORY;
        var condition = (Condition) conditions.get("inventoriesByFilm").invoke(null, inventory, args("filmId", id("F", 1)));
        assertThat(TestDatabase.dsl().select(inventory.INVENTORY_ID).from(inventory).where(condition).orderBy(inventory.INVENTORY_ID)
                .fetch(inventory.INVENTORY_ID))
            .isNotEmpty()
            .isEqualTo(TestDatabase.dsl().select(inventory.INVENTORY_ID).from(inventory).where(inventory.FILM_ID.eq(1))
                .orderBy(inventory.INVENTORY_ID).fetch(inventory.INVENTORY_ID));
    }

    @Test
    @DisplayName("a node id's @condition on the table it identifies narrows by the composite key's EXISTS when the id is present, and not when absent")
    void authoredOnTheNodesTable() throws Exception {
        var note = Tables.PROJECT_NOTE;
        var atlas = (Condition) conditions.get("projectNotesByProject").invoke(null, note,
            args("filter", args("projectId", id("Project", 1, 100))));
        var absent = (Condition) conditions.get("projectNotesByProject").invoke(null, note, args("filter", args()));
        assertThat(TestDatabase.dsl().select(note.BODY).from(note).where(atlas).fetch(note.BODY))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3");
        assertThat(TestDatabase.dsl().select(note.BODY).from(note).where(absent).fetch(note.BODY))
            .containsExactlyInAnyOrder("Atlas-N1", "Atlas-N2", "Atlas-N3", "Beacon-N1", "Beacon-N2", "Cipher-N1");
    }

    @Test
    @DisplayName("a @condition taking one key column projected out of a node id gets that column, null where the id is absent")
    void authoredTakingAProjectedKeyColumn() throws Exception {
        assertThat(films(condition("filmsByOptionalLanguage", args("pick", args()))))
            .as("the method received null and constrained nothing").isEqualTo(films(DSL.noCondition()));
        assertThat(films(condition("filmsByOptionalLanguage", args("pick", args("languageRef", id("LanguageNode", 1))))))
            .isNotEmpty().isEqualTo(films(FILM.LANGUAGE_ID.eq(1)));
        assertThat(films(condition("filmsByOptionalLanguage", args("pick", args("languageRef", id("LanguageNode", 2))))))
            .isEmpty();
    }

    @Test
    @DisplayName("a @condition taking a key column off a list of node ids gets the column of each id, null where the list is absent")
    void authoredTakingAProjectedKeyColumnOffAList() throws Exception {
        assertThat(films(condition("filmsByLanguages", args("languageIds", List.of(id("LanguageNode", 1), id("LanguageNode", 2))))))
            .isNotEmpty().isEqualTo(films(FILM.LANGUAGE_ID.in(1, 2)));
        assertThat(films(condition("filmsByLanguages", args("languageIds", List.of(id("LanguageNode", 2))))))
            .isEmpty();
        assertThat(films(condition("filmsByLanguages", args())))
            .as("the method received null and constrained nothing").isEqualTo(films(DSL.noCondition()));
        assertThatThrownBy(() -> condition("filmsByLanguages",
                args("languageIds", List.of(id("LanguageNode", 1), id("FilmActor", 1, 1)))))
            .as("a malformed id inside the list is the client's error, raised before the method runs")
            .hasRootCauseMessage("Invalid node id \"" + id("FilmActor", 1, 1)
                + "\" for this argument: decodes to type \"FilmActor\", expected a LanguageNode id");
    }

    @Test
    @DisplayName("a list of node ids reached by descending onto it, and one read beside a single id, are decoded alike")
    void authoredTakingAProjectedKeyColumnOffAListByDescentAndBesideASingleId() throws Exception {
        assertThat(films(condition("filmsByPickedLanguages", args("pick", args("languageIds", List.of(id("LanguageNode", 1)))))))
            .isNotEmpty().isEqualTo(films(FILM.LANGUAGE_ID.eq(1)));
        assertThat(films(condition("filmsByPickedLanguages", args("pick", args()))))
            .isEqualTo(films(DSL.noCondition()));
        assertThatThrownBy(() -> condition("filmsByPickedLanguages",
                args("pick", args("languageIds", List.of("not-an-id")))))
            .hasRootCauseMessage("Invalid node id \"not-an-id\" for this argument: not a valid LanguageNode id");
        assertThat(films(condition("filmsByLanguagesWithOriginal",
                args("languageIds", List.of(id("LanguageNode", 1)), "originalId", id("LanguageNode", 1)))))
            .isEqualTo(films(FILM.LANGUAGE_ID.in(1).and(FILM.ORIGINAL_LANGUAGE_ID.eq(1))));
    }

    private static List<Integer> customers(Condition condition) {
        var customer = Tables.CUSTOMER;
        return TestDatabase.dsl().select(customer.CUSTOMER_ID).from(customer).where(condition).orderBy(customer.CUSTOMER_ID)
            .fetch(customer.CUSTOMER_ID);
    }

    private static Condition on(String name, org.jooq.Table<?> table, Map<String, Object> args) throws Exception {
        return (Condition) conditions.get(name).invoke(null, table, args);
    }

    private static List<Integer> customersBy(String name, Map<String, Object> args) throws Exception {
        return customers(on(name, Tables.CUSTOMER, args));
    }

    private static List<Integer> addresses(Condition condition) {
        var address = Tables.ADDRESS;
        return TestDatabase.dsl().select(address.ADDRESS_ID).from(address).where(condition).orderBy(address.ADDRESS_ID)
            .fetch(address.ADDRESS_ID);
    }

    private static List<Integer> addressesBy(String name, Map<String, Object> args) throws Exception {
        return addresses(on(name, Tables.ADDRESS, args));
    }

    /** The customers whose address is in Alberta, which addressDistrictAlberta keeps. */
    private static List<Integer> inAlberta() {
        return customers(Tables.CUSTOMER.ADDRESS_ID.in(DSL.select(Tables.ADDRESS.ADDRESS_ID).from(Tables.ADDRESS)
            .where(Tables.ADDRESS.DISTRICT.eq("Alberta"))));
    }

    @Test
    @DisplayName("an input field's overriding @condition over a @reference path is called on the table the path reaches, whatever column it names")
    void authoredOverAPathWithAColumn() throws Exception {
        assertThat(customersBy("customersByAddressOverride", args("filter", args("addressId", 2))))
            .isNotEmpty().isEqualTo(inAlberta());
        assertThat(customersBy("customersByAddressOverride", args("filter", args("addressId", null))))
            .isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersByAddressOverride", args("filter", args())))
            .isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersByAddressArgument", args("addressId", 2))).isEqualTo(inAlberta());
        assertThat(customersBy("customersByAddressArgument", args("addressId", null)))
            .isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersByAddressArgument", args())).isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("without the override, the comparison and the method both hold over the path")
    void authoredBesideTheComparisonOverAPath() throws Exception {
        var address = Tables.ADDRESS;
        assertThat(customersBy("customersByAddressBoth", args("filter", args("addressId", 1))))
            .isNotEmpty().isEqualTo(customers(Tables.CUSTOMER.ADDRESS_ID.in(DSL.select(address.ADDRESS_ID)
                .from(address).where(address.ADDRESS_ID.eq(1), address.DISTRICT.eq("Alberta")))));
        assertThat(customersBy("customersByAddressBoth", args("filter", args("addressId", 2)))).isEmpty();
        assertThat(customersBy("customersByAddressBoth", args("filter", args("addressId", null))))
            .isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("an input field naming no column, its overriding @condition owning the predicate, filters over the path")
    void authoredOverAPathWithNoColumn() throws Exception {
        assertThat(customersBy("customersByAddressFlag", args("filter", args("inAlberta", true))))
            .isNotEmpty().isEqualTo(inAlberta());
        assertThat(customersBy("customersByAddressFlag", args("filter", args("inAlberta", false))))
            .isNotEmpty().doesNotContainAnyElementsOf(inAlberta());
        assertThat(customersBy("customersByAddressFlag", args("filter", args("inAlberta", null))))
            .isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersByAddressFlag", args())).isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("an argument naming no column hands its method the table the path reaches, not the row's own")
    void authoredOnAnArgumentOverAPath() throws Exception {
        var address = Tables.ADDRESS;
        assertThat(customersBy("customersInDistrict", args("inDistrict", "Lazio")))
            .isNotEmpty().isEqualTo(customers(Tables.CUSTOMER.ADDRESS_ID.in(DSL.select(address.ADDRESS_ID)
                .from(address).where(address.DISTRICT.eq("Lazio")))));
        assertThat(customersBy("customersInDistrict", args("inDistrict", null))).isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersInDistrict", args())).isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("a path over two keys hands the method the table at its end")
    void authoredOverTwoKeys() throws Exception {
        var address = Tables.ADDRESS;
        var city = Tables.CITY;
        assertThat(customersBy("customersByCityName", args("filter", args("cityName", "Rome"))))
            .isNotEmpty().isEqualTo(customers(Tables.CUSTOMER.ADDRESS_ID.in(DSL.select(address.ADDRESS_ID)
                .from(address).join(city).on(city.CITY_ID.eq(address.CITY_ID)).where(city.CITY_.eq("Rome")))));
        assertThat(customersBy("customersByCityName", args("filter", args("cityName", null))))
            .isEqualTo(customers(DSL.noCondition()));
        assertThat(customersBy("customersByCityName", args("filter", args()))).isEqualTo(customers(DSL.noCondition()));
    }

    @Test
    @DisplayName("over a path to many rows, the comparison and the method hold on the same row, not on two")
    void authoredBesideTheComparisonOverAPathToMany() throws Exception {
        // Address 1 houses Mary, active, and Barbara, inactive: the method holds on one resident and
        // Mary's name on another, so the address is not selected for Mary.
        assertThat(addressesBy("addressesByResident", args("filter", args("firstName", "Mary")))).isEmpty();
        assertThat(addressesBy("addressesByResident", args("filter", args("firstName", "Barbara")))).containsExactly(1);
        assertThat(addressesBy("addressesByResident", args("filter", args()))).isEqualTo(addresses(DSL.noCondition()));
        var customer = Tables.CUSTOMER;
        assertThat(addressesBy("addressesByResidentOverride", args("filter", args("firstName", "Mary"))))
            .isNotEmpty().isEqualTo(addresses(Tables.ADDRESS.ADDRESS_ID.in(DSL.select(customer.ADDRESS_ID)
                .from(customer).where(customer.ACTIVEBOOL.isFalse()))));
        assertThat(addressesBy("addressesByResidentOverride", args("filter", args())))
            .isEqualTo(addresses(DSL.noCondition()));
    }

    @Test
    @DisplayName("a node id's own @condition over a path to many rows holds on the row the id names")
    void authoredBesideANodeIdOverAPathToMany() throws Exception {
        assertThat(addressesBy("addressesByResidentId", args("filter", args("residentId", id("R", 1))))).isEmpty();
        assertThat(addressesBy("addressesByResidentId", args("filter", args("residentId", id("R", 4)))))
            .containsExactly(1);
        assertThat(addressesBy("addressesByResidentId", args("filter", args("residentId", null))))
            .isEqualTo(addresses(DSL.noCondition()));
        assertThat(addressesBy("addressesByResidentId", args("filter", args()))).isEqualTo(addresses(DSL.noCondition()));
    }

    @Test
    @DisplayName("on a single-table interface, a row input's method is called once though each member has a need")
    void authoredOnceForSeveralNeeds() throws Exception {
        var content = Tables.CONTENT;
        // Building the condition calls each method; the fixtures count their calls on this thread.
        InputFieldConditionFixtures.resetCalls();
        var both = on("contentBy", content, args("contentPrefix", "ACE", "filter", args("filmPrefix", "ACA")));
        assertThat(InputFieldConditionFixtures.calls("contentTitlePrefix")).as("the argument's method").isEqualTo(1);
        assertThat(InputFieldConditionFixtures.calls("contentFilmTitlePrefix")).as("the input field's method").isEqualTo(1);
        assertThat(contentBy(both)).isEqualTo(contentBy(content.TITLE.startsWith("ACE")
            .and(content.FILM_ID.in(DSL.select(FILM.FILM_ID).from(FILM).where(FILM.TITLE.startsWith("ACA"))))));
        assertThat(contentBy(on("contentBy", content, args("contentPrefix", "ACE"))))
            .isNotEmpty().isEqualTo(contentBy(content.TITLE.startsWith("ACE")));
        assertThat(contentBy(on("contentBy", content, args("filter", args("filmPrefix", "ACA")))))
            .isNotEmpty().isEqualTo(contentBy(content.FILM_ID.in(DSL.select(FILM.FILM_ID).from(FILM)
                .where(FILM.TITLE.startsWith("ACA")))));
    }

    private static List<Integer> contentBy(Condition condition) {
        var content = Tables.CONTENT;
        return TestDatabase.dsl().select(content.CONTENT_ID).from(content).where(condition)
            .orderBy(content.CONTENT_ID).fetch(content.CONTENT_ID);
    }

    @Test
    @DisplayName("the emitted method reads, types at its column and composes as the emitter documents")
    void emittedShape() {
        var emitted = (ConditionEmitter.Result.Emitted) results.get("Query.filmsByFilter");
        assertThat(emitted.method().toString()).isEqualTo("""
            public static org.jooq.Condition filmsByFilter(
                no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film table,
                java.util.Map<java.lang.String, java.lang.Object> args) {
              java.lang.Short length = conditions.util.ColumnValues.fromWire(table.LENGTH.getDataType(), (args.get("filter") instanceof java.util.Map<?, ?> m1 && m1.get("inner") instanceof java.util.Map<?, ?> m2 ? m2.get("length") : null));
              java.lang.Integer releaseYear = conditions.util.ColumnValues.fromWire(table.RELEASE_YEAR.getDataType(), (args.get("filter") instanceof java.util.Map<?, ?> m3 ? m3.get("releaseYear") : null));
              java.lang.String title = conditions.util.ColumnValues.fromWire(table.TITLE.getDataType(), (args.get("filter") instanceof java.util.Map<?, ?> m4 ? m4.get("title") : null));
              java.util.List<org.jooq.Condition> conditions = new java.util.ArrayList<>();
              if (length != null) conditions.add(table.LENGTH.eq(length));
              if (releaseYear != null) conditions.add(table.RELEASE_YEAR.eq(releaseYear));
              if (title != null) conditions.add(table.TITLE.eq(title));
              return org.jooq.impl.DSL.and(conditions);
            }
            """);
    }
}
