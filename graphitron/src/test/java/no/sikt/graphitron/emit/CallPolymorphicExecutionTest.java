package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import graphql.schema.SelectedField;
import no.sikt.graphitron.emit.stub.FillRuntime;
import no.sikt.graphitron.emit.stub.ProjectedSelections;
import no.sikt.graphitron.emit.stub.Selected;
import no.sikt.graphitron.emit.stub.Selection;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A root service call answering a multitable interface, its body emitted from the store's rows and
 * run against PostgreSQL: each record the service hands back is re-read off its own table's row by
 * its member's load ({@link ChildLoadQuery#participantLifts}, rendered by {@link ChildLoadEmitter#reread}
 * over {@link PageValues.Typed}), told apart by its class, carrying its type name for the resolver, in
 * the service's order. Each member's projection is handed only its own occurrences of the fetched
 * field's selection, through the generated selection adapter, so a field another member's fragment
 * selects never reaches it.
 * Read over the {@code scenarios/multitable-interface} fact document.
 */
@ExecutionTier
class CallPolymorphicExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "callpoly";
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> CodeBlock.of("$T.contextArgument(env, $S)", FillRuntime.class, key),
        coordinate -> CodeBlock.of("$T.sessionHandle(dsl, $S)", FillRuntime.class, coordinate),
        (member, coordinate) -> CodeBlock.of("$T.sessionMember_$L(dsl, $S)", FillRuntime.class, member, coordinate));

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;

    @BeforeAll
    static void emit() throws Exception {
        var coordinates = List.of("Mutation.searchAll", "Mutation.searchAllNullable", "Query.search",
            "Query.searchOne", "Query.searchWithGone");
        record Read(List<ChildLoadQuery.Load> loads, List<CallQuery.Row> calls, List<FillQuery.Row> fills) {}
        var read = FACTS.read("scenarios/multitable-interface", graph -> new Read(
            ChildLoadQuery.participantLifts(graph.handle(), coordinates), CallQuery.read(graph.handle()),
            FillQuery.read(graph.handle())));
        var byCoordinate = new java.util.LinkedHashMap<String, List<ChildLoadQuery.Load>>();
        read.loads().forEach(load -> byCoordinate.computeIfAbsent(load.coordinate(), k -> new ArrayList<>()).add(load));
        assertThat(byCoordinate.keySet()).containsExactlyInAnyOrderElementsOf(coordinates);
        var calls = read.calls();
        var fills = read.fills();
        var liftHost = ClassName.get(PACKAGE, "Lifts");
        var names = names(ClassName.get(PACKAGE + ".util", "SelectionOccurrences"));
        var liftType = TypeSpec.classBuilder(liftHost).addModifiers(Modifier.PUBLIC);
        var bodyType = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var entry : byCoordinate.entrySet()) {
            var coordinate = entry.getKey();
            var name = coordinate.substring(coordinate.indexOf('.') + 1);
            var members = new ArrayList<CallEmitter.Polymorphic.Member>();
            for (var load : entry.getValue()) {
                assertThat(load.page().selection()).as(coordinate + " as " + load.page().returnType())
                    .isInstanceOf(PageValues.Typed.class);
                var type = ((PageValues.Typed) load.page().selection()).typeName();
                units.putIfAbsent(PACKAGE + "." + type, recordingProjection(type));
                var method = name + type;
                var reread = ChildLoadEmitter.reread(load, names, method, ChildLoadEmitter.Handed.LIST);
                liftType.addMethod(reread.body());
                reread.helpers().forEach(liftType::addMethod);
                members.add(new CallEmitter.Polymorphic.Member(type,
                    ClassName.bestGuess(load.parentTable().recordClassName()), liftHost, method));
            }
            var call = calls.stream().filter(c -> c.coordinate().equals(coordinate)).findFirst().orElseThrow();
            var filled = fills.stream().filter(f -> f.coordinate().equals(coordinate)).findFirst().orElseThrow();
            var result = CallEmitter.body(call, filled, Map.of(), RUNTIME, name, Optional.empty(), Optional.empty(),
                Optional.of(new CallEmitter.Polymorphic(entry.getValue().getFirst().list(), members)));
            assertThat(result).as(coordinate).isInstanceOf(CallEmitter.Result.Emitted.class);
            var emitted = (CallEmitter.Result.Emitted) result;
            bodyType.addMethod(emitted.body());
            emitted.helpers().forEach(bodyType::addMethod);
        }
        units.put(liftHost.canonicalName(), liftType.build());
        units.put(PACKAGE + ".Bodies", bodyType.build());
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        bodies = harness.methods(PACKAGE + ".Bodies");
    }

    /**
     * The names the re-reads call by: {@link HandedLoadHarness#names}, the selection scaffold the generated
     * one compiled under {@code selection}.
     */
    private static RootReadEmitter.Names names(ClassName selection) {
        var names = HandedLoadHarness.names(PACKAGE);
        return new RootReadEmitter.Names() {
            @Override public String launcherMethod(String parentType, String fieldName) {
                return names.launcherMethod(parentType, fieldName);
            }
            @Override public ClassName conditionsClass(String parentType) {
                return names.conditionsClass(parentType);
            }
            @Override public String conditionMethod(String parentType, String fieldName) {
                return names.conditionMethod(parentType, fieldName);
            }

            @Override public String participantConditionMethod(String parentType, String fieldName, String participantType) {
                return names.participantConditionMethod(parentType, fieldName, participantType);
            }
            @Override public String facetBaseConditionMethod(String parentType, String fieldName) {
                return names.facetBaseConditionMethod(parentType, fieldName);
            }
            @Override public String facetConditionMethod(String parentType, String fieldName, String facet) {
                return names.facetConditionMethod(parentType, fieldName, facet);
            }
            @Override public ClassName projectionUnit(String typeName) {
                return names.projectionUnit(typeName);
            }
            @Override public ClassName selectionOccurrences() {
                return selection;
            }
            @Override public ClassName connectionHelper() {
                return names.connectionHelper();
            }
            @Override public String outputPackage() {
                return names.outputPackage();
            }
        };
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /**
     * A projection unit's {@code $project} that selects every column of its table, as the real unit
     * would for a selection naming them all, and records the selection it was handed.
     */
    private static TypeSpec recordingProjection(String type) {
        TypeName fields = ParameterizedTypeName.get(ClassName.get(List.class),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
        return TypeSpec.classBuilder(type).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("$project")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(fields)
                .addParameter(Object.class, "selection")
                .addParameter(ParameterizedTypeName.get(ClassName.get("org.jooq", "Table"),
                    WildcardTypeName.subtypeOf(Object.class)), "table")
                .addParameter(ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env")
                .addParameter(ClassName.get("org.jooq", "Condition"), "rowGate")
                .addStatement("$T.record($S, selection)", ProjectedSelections.class, type)
                .addStatement("return $T.of(table.fields())", List.class)
                .build())
            .build();
    }

    /**
     * The fetched field's selection: id on both members, title through a fragment on Film, and
     * firstName through a fragment on Actor under the key title, which a member's projection must
     * not be handed unless it is the member's own.
     */
    private static final DataFetchingEnvironment ENV = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
        .selectionSet(Selection.of(
            new Selected("id", "id", List.of("Film", "Actor")),
            new Selected("title", "title", List.of("Film")),
            new Selected("firstName", "title", List.of("Actor"))))
        .build();

    @BeforeEach
    void forget() {
        ProjectedSelections.clear();
    }

    /** The field names in the selection a member's projection was last handed, by result key. */
    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> handed(String type) {
        var all = ProjectedSelections.handed(type);
        assertThat(all).as(type + "'s projection was called").isNotEmpty();
        var grouped = (Map<String, List<SelectedField>>) all.getLast();
        var names = new java.util.LinkedHashMap<String, List<String>>();
        grouped.forEach((key, fields) -> names.put(key, fields.stream().map(SelectedField::getName).toList()));
        return names;
    }

    @Test
    void eachMembersProjectionIsHandedOnlyItsOwnOccurrences() throws Exception {
        bodies.get("search").invoke(null, ENV, TestDatabase.dsl());
        assertThat(handed("Film")).containsExactly(
            Map.entry("id", List.of("id")), Map.entry("title", List.of("title")));
        assertThat(handed("Actor")).containsExactly(
            Map.entry("id", List.of("id")), Map.entry("title", List.of("firstName")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachRecordIsLiftedOntoItsOwnTableInTheServicesOrderWithItsType() throws Exception {
        var rows = (List<Record>) bodies.get("search").invoke(null, ENV, TestDatabase.dsl());
        assertThat(rows).extracting(r -> r.get("__typename")).containsExactly("Film", "Actor");
        assertThat(rows.get(0).get(Tables.FILM.FILM_ID.getName())).isEqualTo(1);
        assertThat(rows.get(1).get(Tables.ACTOR.ACTOR_ID.getName())).isEqualTo(1);
        assertThat(rows.get(1).get(Tables.ACTOR.FIRST_NAME.getName())).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRecordWhoseRowIsGoneIsNullInItsPlace() throws Exception {
        var rows = (List<Record>) bodies.get("searchWithGone").invoke(null, ENV, TestDatabase.dsl());
        assertThat(rows).as("null where the record names no row, in the service's order")
            .extracting(r -> r == null ? null : r.get("__typename"))
            .containsExactly("Film", null, "Actor");
    }

    @Test
    void oneRecordIsLiftedOntoItsRowWithItsType() throws Exception {
        var row = (Record) bodies.get("searchOne").invoke(null, ENV, TestDatabase.dsl());
        assertThat(row.get("__typename")).isEqualTo("Film");
        assertThat(row.get(Tables.FILM.FILM_ID.getName())).isEqualTo(1);
    }
}
