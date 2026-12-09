package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Routines;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link RootReadEmitter}'s routine bodies whose parameters take a node id's key column, emitted from
 * the store's facts through {@link RoutineArgumentEmitter}, compiled as a consumer compiles them and run
 * against PostgreSQL: an id read through an input object and decoded into the actor's key column the
 * routine takes, an id left out of its filter and a filter left out reaching the routine as null, which
 * {@code films_for_actor_or_all} reads as every actor, and a malformed id or one of another type failing
 * the field before the routine runs. The projection units, the selection scaffold and the condition
 * methods are stubbed; the node-id encoder, the client exception and the order methods are the generated
 * ones. Read over the {@code scenarios/argmapping-key-column} fact document.
 */
@ExecutionTier
class RootReadEmitterRoutineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "rootroutine";
    private static final ClassName CONTEXT = ClassName.get(PACKAGE + ".schema", "GraphitronContext");

    private static final RootReadEmitter.Names NAMES = new RootReadEmitter.Names() {
        @Override
        public String launcherMethod(String parentType, String fieldName) {
            return fieldName;
        }

        @Override
        public String orderByHelper(String parentType, String fieldName) {
            return fieldName + "OrderBy";
        }

        @Override
        public ClassName conditionsClass(String parentType) {
            return ClassName.get(PACKAGE, "Conditions");
        }

        @Override
        public String conditionMethod(String parentType, String fieldName) {
            return fieldName + "Condition";
        }

        @Override
        public ClassName projectionUnit(String typeName) {
            return ClassName.get(PACKAGE, typeName);
        }

        @Override
        public ClassName selectionOccurrences() {
            return ClassName.get(PACKAGE, "SelectionOccurrences");
        }

        @Override
        public ClassName connectionHelper() {
            return ClassName.get(PACKAGE + ".util", ConnectionHelperClassGenerator.CLASS_NAME);
        }

        @Override
        public ClassName orderByResult() {
            return ClassName.get(PACKAGE + ".util", OrderByResultClassGenerator.CLASS_NAME);
        }

        @Override
        public String outputPackage() {
            return PACKAGE;
        }
    };

    private static final List<String> ROOTS = List.of("actorFilmsFiltered", "filmsForOptionalActor",
        "filmsForOptionalActorFilter");

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;
    private static Method encode;

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read("scenarios/argmapping-key-column", graph -> new Read(RootQuery.read(graph.handle()),
            OrderMethodQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var conditions = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        for (var field : ROOTS) {
            var root = (RootQuery.Emitted) read.roots().get("Query." + field);
            var rendered = RootReadEmitter.render(root, NAMES, null);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            if (root.condition() != null) {
                conditions.addMethod(conditionStub(root));
            }
        }

        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PACKAGE, host.build()).build());
        units.add(JavaFile.builder(PACKAGE, conditions.build()).build());
        units.add(JavaFile.builder(PACKAGE, projectionStub("ActorFilm", "FilmsForActor")).build());
        units.add(JavaFile.builder(PACKAGE, projectionStub("Film", "Film")).build());
        units.add(JavaFile.builder(PACKAGE, selectionStub()).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", contextStub()).build());
        // The orders units the bodies in their default order call, and the carrier those return.
        units.addAll(OrderMethodEmitter.render(read.orders(), PACKAGE, PACKAGE + ".util"));
        int arity = read.orders().stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        units.add(JavaFile.builder(PACKAGE + ".util", OrderedEmitter.render(arity, NAMES.connectionHelper())).build());
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, false, OptionalInt.empty())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : NodeIdEncoderClassGenerator.generate(List.of(), PACKAGE, List.of())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory("rootroutine");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        bodies = new HashMap<>();
        for (var m : harness.load(PACKAGE + ".Bodies").getDeclaredMethods()) {
            m.setAccessible(true);
            bodies.put(m.getName(), m);
        }
        encode = harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME)
            .getMethod("encode", String.class, Object[].class);
    }

    private record Read(Map<String, RootQuery.Result> roots, List<OrderMethodQuery.Order> orders) {}

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** A type's projection: the routine result's or the film's key and title, whatever the selection. */
    private static TypeSpec projectionStub(String typeName, String tableClass) {
        var fieldList = ParameterizedTypeName.get(ClassName.get(List.class),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
        return TypeSpec.classBuilder(typeName).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("$project").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(fieldList)
                .addParameter(Object.class, "occurrences")
                .addParameter(ClassName.get("no.sikt.graphitron.rewrite.test.jooq.public_.tables", tableClass), "table")
                .addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return $T.of(table.FILM_ID, table.TITLE)", List.class)
                .build())
            .build();
    }

    /**
     * A root's condition method, comparing nothing: the arguments the routine spends are what is
     * checked here, and an argument no parameter spends filters through the generated conditions,
     * which the walk's tests run.
     */
    private static MethodSpec conditionStub(RootQuery.Emitted root) {
        var method = MethodSpec.methodBuilder(NAMES.conditionMethod(root.parentType(), root.fieldName()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Condition.class)
            .addParameter(CatalogRefs.tableClass(root.table()), "table")
            .addParameter(ParameterizedTypeName.get(Map.class, String.class, Object.class), "args");
        if (root.condition().takesContext()) {
            method.addParameter(DataFetchingEnvironment.class, "env");
        }
        if (root.condition().takesSession()) {
            method.addParameter(DSLContext.class, "dsl");
        }
        return method.addStatement("return $T.noCondition()", DSL.class).build();
    }

    /** The selection scaffold, its groupings unread by the stubbed projections. */
    private static TypeSpec selectionStub() {
        var selection = ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet");
        return TypeSpec.classBuilder("SelectionOccurrences").addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("ownFields").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class).addParameter(selection, "selection").addStatement("return null").build())
            .build();
    }

    /** The request's context, which the connection helper reaches; no body here reads it. */
    private static TypeSpec contextStub() {
        return TypeSpec.classBuilder(CONTEXT.simpleName()).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return null").build())
            .build();
    }

    private static String actorId(int actorId) throws Exception {
        return (String) encode.invoke(null, "Actor", new Object[] {actorId});
    }

    private static List<Integer> read(String body, Map<String, Object> arguments) throws Exception {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment().arguments(arguments).build();
        Object answer;
        try {
            answer = bodies.get(body).invoke(null, TestDatabase.dsl(), env);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
        var out = new ArrayList<Integer>();
        for (var row : (List<?>) answer) {
            out.add(((Record) row).get("film_id", Integer.class));
        }
        return out;
    }

    /** The film ids {@code films_for_actor_or_all} answers for the actor, or every actor for null. */
    private static List<Integer> filmsForActorOrAll(Integer actorId, int minLength) {
        var films = Routines.filmsForActorOrAll(actorId, minLength);
        return TestDatabase.dsl().select(films.FILM_ID).from(films).orderBy(films.FILM_ID).fetch(films.FILM_ID);
    }

    private static Map<String, Object> filter(String actorRef) {
        var filter = new HashMap<String, Object>();
        filter.put("actorRef", actorRef);
        return filter;
    }

    @Test
    void aNodeIdThroughAnInputObjectReachesTheRoutineAsItsKeyColumn() throws Exception {
        var films = Routines.filmsForActor(1, 1);
        var expected = TestDatabase.dsl().select(films.FILM_ID).from(films).orderBy(films.FILM_ID).fetch(films.FILM_ID);
        assertThat(expected).as("actor 1 plays in films, so the read is not vacuously empty").isNotEmpty();
        assertThat(read("actorFilmsFiltered", Map.of("filter", Map.of("actorRef", actorId(1), "minLength", 1))))
            .isEqualTo(expected);
    }

    @Test
    void aSuppliedOptionalNodeIdNarrowsToItsActor() throws Exception {
        var supplied = read("filmsForOptionalActor", Map.of("filter", filter(actorId(1)), "minLength", 1));
        assertThat(supplied).isEqualTo(filmsForActorOrAll(1, 1)).isNotEmpty();
        assertThat(read("filmsForOptionalActorFilter", Map.of("filter", filter(actorId(1)), "minLength", 1)))
            .isEqualTo(supplied);
    }

    @Test
    void anAbsentNodeIdReachesTheRoutineAsNull() throws Exception {
        var everyActor = filmsForActorOrAll(null, 1);
        assertThat(everyActor).hasSizeGreaterThan(filmsForActorOrAll(1, 1).size());
        assertThat(read("filmsForOptionalActor", Map.of("filter", filter(null), "minLength", 1)))
            .as("an id left out of its filter").isEqualTo(everyActor);
        assertThat(read("filmsForOptionalActor", Map.of("filter", Map.of(), "minLength", 1)))
            .as("an id the filter does not carry").isEqualTo(everyActor);
        assertThat(read("filmsForOptionalActorFilter", Map.of("minLength", 1)))
            .as("a filter left out, one level above the id").isEqualTo(everyActor);
    }

    @Test
    void aMalformedNodeIdOrOneOfAnotherTypeFailsTheField() {
        assertThatThrownBy(() -> read("filmsForOptionalActor",
            Map.of("filter", filter("not-a-node-id"), "minLength", 1)))
            .hasMessageContaining("Invalid node id \"not-a-node-id\"")
            .hasMessageContaining("not a valid Actor id");
        assertThatThrownBy(() -> read("actorFilmsFiltered",
            Map.of("filter", Map.of("actorRef", encode.invoke(null, "Film", new Object[] {1}), "minLength", 1))))
            .hasMessageContaining("decodes to type \"Film\", expected a Actor id");
    }
}
