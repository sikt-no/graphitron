package no.sikt.graphitron.emit;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingFieldSelectionSet;
import graphql.schema.SelectedField;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A single child looked up by its keys, emitted from the store's facts by {@link ProjectionEmitter},
 * compiled and its unit's {@code $project} called directly against PostgreSQL: each key lands on the
 * column the store states, an input object's column field, the child's own node id, an id named for a
 * union, and a node id carried back through the child table's foreign key.
 */
@ExecutionTier
class SingleChildLookupKeyExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "singlelookups";

    private static EmittedCodeHarness harness;
    private static Method projectAddress;
    private static Method projectFilm;
    private static Method encode;

    @BeforeAll
    static void emit() throws Exception {
        record Read(Map<String, ProjectionQuery.Unit> units, List<NodeIdEncoderQuery.Node> nodes,
                    List<NodeIdEncoderQuery.Container> containers,
                    List<no.sikt.graphitron.render.ConditionUnitRenderer.Unit> conditions) {}
        var read = FACTS.read("defects/single-child-lookup-key", graph -> new Read(
            ProjectionQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle()),
            NodeIdEncoderQuery.readContainers(graph.handle()),
            no.sikt.graphitron.render.ConditionUnitRenderer.render(graph.handle(), PACKAGE)));
        var emitted = ProjectionEmitter.emitAll(read.units(), PACKAGE);
        var compiled = new HashMap<String, TypeSpec>();
        for (var type : List.of("AddressRow", "City", "Film", "FilmActor")) {
            if (!(emitted.get(type) instanceof ProjectionEmitter.Result.Emitted unit)) {
                throw new IllegalStateException(type + " is not emitted: " + emitted.get(type));
            }
            compiled.put(PACKAGE + ".types." + type, unit.unit());
        }
        // Each child's condition method, which leaves its key arguments out.
        for (var unit : read.conditions()) {
            compiled.put(unit.name().canonicalName(), unit.spec());
        }
        String util = PACKAGE + ".util";
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(PACKAGE)) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : TableAliasesClassGenerator.generate(PACKAGE)) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.nodes(), List.of(), read.containers(),
                PACKAGE, List.of())) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        compiled.put(PACKAGE + ".schema.GraphitronContext", TypeSpec.classBuilder("GraphitronContext")
            .addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return null").build())
            .build());
        harness = EmittedCodeHarness.compileStrictly(compiled);
        projectAddress = harness.load(PACKAGE + ".types.AddressRow").getMethod("$project", Map.class,
            Tables.ADDRESS.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectFilm = harness.load(PACKAGE + ".types.Film").getMethod("$project", Map.class,
            Tables.FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        encode = harness.load(util + "." + NodeIdEncoderClassGenerator.CLASS_NAME)
            .getMethod("encode", String.class, Object[].class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** The last city, by id, of the country address 1's city is in: one its children's paths reach. */
    private static Record sameCountryCity() {
        return TestDatabase.dsl().select(Tables.CITY.CITY_ID, Tables.CITY.CITY_).from(Tables.CITY)
            .where(Tables.CITY.COUNTRY_ID.eq(TestDatabase.dsl().select(Tables.CITY.COUNTRY_ID).from(Tables.CITY)
                .join(Tables.ADDRESS).on(Tables.ADDRESS.CITY_ID.eq(Tables.CITY.CITY_ID))
                .where(Tables.ADDRESS.ADDRESS_ID.eq(1))))
            .orderBy(Tables.CITY.CITY_ID.desc()).limit(1).fetchOne();
    }

    private static String id(String typeId, Object... values) throws Exception {
        return (String) encode.invoke(null, typeId, values);
    }

    @Test
    @DisplayName("a single child keyed by an input object's column field is the row its value names")
    void anInputObjectsColumnField() throws Exception {
        var city = sameCountryCity();
        assertThat(addressCity(argued("cityByKey", Map.of("key", Map.of("cityId", city.get(Tables.CITY.CITY_ID))),
            field("name")))).isEqualTo(city.get(Tables.CITY.CITY_));
    }

    @Test
    @DisplayName("a key matching no row reads no row, which its reader reads as null")
    void aKeyMatchingNoRowIsNull() throws Exception {
        assertThat(addressCity(argued("cityByKey", Map.of("key", Map.of("cityId", -1)), field("name")))).isNull();
    }

    @Test
    @DisplayName("an input object's nullable key field left out matches no row")
    void anAbsentNullableInputFieldMatchesNothing() throws Exception {
        assertThat(addressCity(argued("cityByKey", Map.of("key", Map.of()), field("name")))).isNull();
    }

    @Test
    @DisplayName("a single child keyed by its own node's id, as the argument or an input object's field, is the row it names")
    void itsOwnNodesId() throws Exception {
        var city = sameCountryCity();
        String cityId = id("City", city.get(Tables.CITY.CITY_ID));
        assertThat(addressCity(argued("cityById", Map.of("id", cityId), field("name"))))
            .isEqualTo(city.get(Tables.CITY.CITY_));
        assertThat(addressCity(argued("cityByIdKey", Map.of("key", Map.of("id", cityId)), field("name"))))
            .isEqualTo(city.get(Tables.CITY.CITY_));
    }

    @Test
    @DisplayName("an id named for a union keys the row of its member on the child's table, and another member's keys none")
    void anIdNamedForAUnion() throws Exception {
        var city = sameCountryCity();
        assertThat(addressCity(argued("cityByPlace", Map.of("id", id("City", city.get(Tables.CITY.CITY_ID))),
            field("name")))).isEqualTo(city.get(Tables.CITY.CITY_));
        assertThat(addressCity(argued("cityByPlace", Map.of("id", id("Country", city.get(Tables.CITY.CITY_ID))),
            field("name")))).isNull();
    }

    @Test
    @DisplayName("a node id of another table's node is matched on the column the child's foreign key carries it back to")
    void aNodeIdCarriedBack() throws Exception {
        var cast = TestDatabase.dsl().select(Tables.FILM_ACTOR.FILM_ID, Tables.FILM_ACTOR.ACTOR_ID).from(Tables.FILM_ACTOR)
            .orderBy(Tables.FILM_ACTOR.FILM_ID, Tables.FILM_ACTOR.ACTOR_ID).limit(1).fetchOne();
        int filmId = cast.get(Tables.FILM_ACTOR.FILM_ID);
        int actorId = cast.get(Tables.FILM_ACTOR.ACTOR_ID);
        assertThat(castMember(filmId, Map.of("filmId", filmId, "actor", id("Actor", actorId)))).isEqualTo(actorId);
        assertThat(castMember(filmId, Map.of("filmId", filmId, "actor", id("Actor", -1)))).isNull();
    }

    @Test
    @DisplayName("an id that does not decode fails the field with the client's message")
    void anUndecodableIdFails() {
        assertThatThrownBy(() -> addressCity(argued("cityById", Map.of("id", "not an id"), field("name"))))
            .isInstanceOf(InvocationTargetException.class)
            .cause()
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessageContaining("not an id");
    }

    /** The name of the city the child selected under {@code child} reads for address 1, null where it reads none. */
    private static String addressCity(SelectedField child) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectAddress.invoke(null, grouped(child), Tables.ADDRESS, null,
            org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.ADDRESS).where(Tables.ADDRESS.ADDRESS_ID.eq(1))
            .fetchOne();
        var rows = (org.jooq.Result<?>) row.get("__rk_" + child.getResultKey());
        return rows.isEmpty() ? null : rows.get(0).get("city", String.class);
    }

    /** The actor id of the cast row Film.castMember reads for film {@code filmId} by {@code key}, null where none. */
    private static Integer castMember(int filmId, Map<String, Object> key) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectFilm.invoke(null, grouped(argued("castMember", Map.of("key", key),
            field("actorId"))), Tables.FILM, null, org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.FILM).where(Tables.FILM.FILM_ID.eq(filmId)).fetchOne();
        var rows = (org.jooq.Result<?>) row.get("__rk_castMember");
        return rows.isEmpty() ? null : rows.get(0).get("actor_id", Integer.class);
    }

    private static Map<String, List<SelectedField>> grouped(SelectedField... fields) {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var f : fields) grouped.computeIfAbsent(f.getResultKey(), k -> new java.util.ArrayList<>()).add(f);
        return grouped;
    }

    private static SelectedField field(String name, SelectedField... children) {
        return selected(name, Map.of(), children);
    }

    private static SelectedField argued(String name, Map<String, Object> arguments, SelectedField... children) {
        return selected(name, arguments, children);
    }

    private static SelectedField selected(String name, Map<String, Object> arguments, SelectedField... children) {
        var selectionSet = (DataFetchingFieldSelectionSet) Proxy.newProxyInstance(
            SingleChildLookupKeyExecutionTest.class.getClassLoader(), new Class<?>[] {DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields" -> List.of(children);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (SelectedField) Proxy.newProxyInstance(SingleChildLookupKeyExecutionTest.class.getClassLoader(),
            new Class<?>[] {SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName", "getResultKey", "toString" -> name;
                case "getSelectionSet" -> selectionSet;
                case "getArguments" -> arguments;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
