package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.Scalars;
import graphql.execution.DataFetcherResult;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import no.sikt.graphitron.emit.stub.Body;
import no.sikt.graphitron.emit.stub.ConnectionKey;
import no.sikt.graphitron.emit.stub.ErrorMappings;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.emit.stub.HandedLifts;
import no.sikt.graphitron.emit.stub.OwnedConnections;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.dataloader.DataLoaderRegistry;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static no.sikt.graphitron.emit.stub.HandedLifts.GONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HandedChildEmitter}'s fetchers, compiled and run over the {@code scenarios/write-payload-child-connection}
 * fact document, whose payload two updates return: a field's fetcher picks the occurrence the execution
 * path names, by the fields' declared names whatever alias the response gives them, and each
 * occurrence loads through a loader of its own, one batch for every record of every parent it is
 * reached through, on the connection the store states for it: the key handed down for the films, the
 * key with an empty tenant part for the languages. Each record answers in its place, a record whose
 * row the lift does not find answering null there. A parent handed no records, an outcome's error arm
 * among them, loads nothing. An id field encodes each record's node id. An errors field, over the
 * {@code scenarios/insert-write} document, reads the outcome's error list.
 *
 * <p>The lifts are {@link HandedLifts}, recording each batch, in place of the lifts the emitter renders,
 * which the write emitters' execution tests run against PostgreSQL; the error runtime and the
 * connections are the stubs in {@link no.sikt.graphitron.emit.stub}. Compiled strictly, as a consumer
 * compiles generated sources; the batching runs through a real {@link DataLoaderRegistry}.
 */
@PipelineTier
class HandedChildEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "handedrun";
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);
    private static final ClassName PAYLOAD = ClassName.get(PACKAGE, "FilmsPayloadFetchers");

    private static final GraphQLObjectType MUTATION = GraphQLObjectType.newObject().name("Mutation").build();
    private static final GraphQLObjectType FILMS_PAYLOAD = GraphQLObjectType.newObject().name("FilmsPayload").build();

    private static EmittedCodeHarness harness;
    private static Map<String, Method> fetchers;
    private static Map<String, Method> errorFetchers;
    private static Method encode;
    private static String errorsType;
    private static String errorsField;

    @BeforeAll
    static void emit() throws Exception {
        record Read(HandedChildQuery.Rows handed, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/write-payload-child-connection",
            graph -> new Read(HandedChildQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        var errors = FACTS.read("scenarios/insert-write", graph -> HandedChildQuery.read(graph.handle()));
        var runtime = new HandedChildEmitter.Runtime(
            new FrameEmitter.Runtime(ClassName.get(ErrorRouter.class), ClassName.get(Outcome.class),
                ClassName.get(ErrorMappings.class), type -> type.toUpperCase(),
                env -> CodeBlock.of("$T.dsl($L)", Body.class, env)),
            ClassName.get(OwnedConnections.class), ClassName.get(ConnectionKey.class),
            ClassName.get(PACKAGE, "SelectionOccurrences"), type -> ClassName.get(PACKAGE, type), ENCODER);

        var payload = TypeSpec.classBuilder(PAYLOAD).addModifiers(Modifier.PUBLIC);
        for (var method : HandedChildEmitter.render("FilmsPayload", read.handed().byType().get("FilmsPayload"),
                PAYLOAD, read.handed(), runtime)) {
            payload.addMethod(method.name().endsWith("$lift") ? recorded(method) : method);
        }
        var errored = errors.occurrences().stream()
            .filter(o -> o.read() instanceof HandedChildQuery.Read.Errors).findFirst().orElseThrow();
        errorsType = errored.typeName();
        errorsField = errored.fieldName();
        var errorClass = ClassName.get(PACKAGE, errorsType + "Fetchers");
        var errorSpec = TypeSpec.classBuilder(errorClass).addModifiers(Modifier.PUBLIC);
        HandedChildEmitter.render(errorsType, Map.of(errorsField, List.of(errored)), errorClass, errors, runtime)
            .forEach(errorSpec::addMethod);

        var dir = java.nio.file.Files.createTempDirectory("handed");
        var files = new ArrayList<java.nio.file.Path>();
        files.add(com.palantir.javapoet.JavaFile.builder(PACKAGE, payload.build()).build().writeToPath(dir));
        files.add(com.palantir.javapoet.JavaFile.builder(PACKAGE, errorSpec.build()).build().writeToPath(dir));
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.nodes(), PACKAGE, List.of())) {
            files.add(com.palantir.javapoet.JavaFile.builder(PACKAGE + ".util", spec).build().writeToPath(dir));
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            files.add(com.palantir.javapoet.JavaFile.builder(PACKAGE + ".util", spec).build().writeToPath(dir));
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            files.add(com.palantir.javapoet.JavaFile.builder(PACKAGE + ".schema", spec).build().writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        fetchers = methods(PAYLOAD);
        errorFetchers = methods(errorClass);
        encode = harness.load(ENCODER.reflectionName()).getMethod("encode", String.class, Object[].class);
    }

    /** {@code lift}, its body a call into {@link HandedLifts} under the lift's own name. */
    private static MethodSpec recorded(MethodSpec lift) {
        var params = lift.parameters();
        boolean list = lift.returnType().toString().startsWith("java.util.List<java.util.List<");
        return MethodSpec.methodBuilder(lift.name()).addModifiers(lift.modifiers()).returns(lift.returnType())
            .addParameters(params)
            .addStatement("return $T.$L($S, $N, $N, $N)", HandedLifts.class, list ? "list" : "single", lift.name(),
                params.get(0), params.get(1), params.get(2))
            .build();
    }

    private static Map<String, Method> methods(ClassName type) throws ClassNotFoundException {
        var byName = new HashMap<String, Method>();
        for (var m : harness.load(type.canonicalName()).getDeclaredMethods()) {
            m.setAccessible(true);
            byName.put(m.getName(), m);
        }
        return byName;
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @BeforeEach
    void forget() {
        HandedLifts.CALLS.clear();
    }

    /**
     * The environment of {@code field} on a payload {@code write} answered, the write selected under
     * {@code alias}, the response key, and the payload at {@code index} of a list where it is not null.
     */
    private static DataFetchingEnvironment env(Object source, DataLoaderRegistry registry, String write, String alias,
                                               Integer index, String field) {
        var root = ExecutionStepInfo.newExecutionStepInfo().type(MUTATION).path(ResultPath.rootPath()).build();
        var rootPath = ResultPath.rootPath().segment(alias);
        var writeStep = ExecutionStepInfo.newExecutionStepInfo().type(FILMS_PAYLOAD).parentInfo(root)
            .fieldContainer(MUTATION).path(rootPath)
            .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(write).type(FILMS_PAYLOAD).build())
            .build();
        var parent = writeStep;
        var parentPath = rootPath;
        if (index != null) {
            parentPath = rootPath.segment(index);
            parent = ExecutionStepInfo.newExecutionStepInfo().type(FILMS_PAYLOAD).parentInfo(writeStep)
                .fieldContainer(MUTATION).path(parentPath).fieldDefinition(writeStep.getFieldDefinition()).build();
        }
        var step = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(parent)
            .fieldContainer(FILMS_PAYLOAD).path(parentPath.segment(field))
            .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(field).type(Scalars.GraphQLString).build())
            .build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(source).dataLoaderRegistry(registry).executionStepInfo(step).build();
    }

    private static FilmRecord film(int id) {
        var film = new FilmRecord();
        film.set(Tables.FILM.FILM_ID, id);
        film.set(Tables.FILM.LANGUAGE_ID, id % 3 + 1);
        return film;
    }

    private static Object call(Map<String, Method> in, String method, DataFetchingEnvironment env) {
        try {
            return in.get(method).invoke(null, env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    /** What a fetcher answered, once {@code registry} has dispatched. */
    private static Object answered(Object fetched, DataLoaderRegistry registry) {
        registry.dispatchAll();
        var result = (DataFetcherResult<?>) (fetched instanceof CompletableFuture<?> future ? future.join() : fetched);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** Each record's film id, a null in its place as null. */
    private static List<Object> filmIds(Object answered) {
        return ((List<?>) answered).stream().map(r -> r == null ? null : ((Record) r).get(0)).toList();
    }

    @Test
    void theFieldsFetcherPicksTheOccurrenceThePathNamesWhateverItsAlias() {
        var registry = new DataLoaderRegistry();
        var fetched = call(fetchers, "films", env(List.of(film(1)), registry, "renameFilms", "renamed", null, "films"));
        assertThat(filmIds(answered(fetched, registry))).containsExactly(1);
        assertThat(HandedLifts.CALLS).extracting(HandedLifts.Call::lift)
            .containsExactly("films$Mutation$renameFilms$lift");
        // The loader is named by the response path, the alias's, and the occurrence's connection.
        assertThat(registry.getKeys()).containsExactly("renamed/films@FilmsPayload handed down");

        call(fetchers, "films", env(List.of(film(1)), registry, "retitleFilms", "renameFilms", null, "films"));
        registry.dispatchAll();
        assertThat(HandedLifts.CALLS).extracting(HandedLifts.Call::lift)
            .containsExactly("films$Mutation$renameFilms$lift", "films$Mutation$retitleFilms$lift");
    }

    @Test
    void aPathTheStoreStatesNoOccurrenceAtIsAGeneratorBug() {
        assertThatThrownBy(() -> call(fetchers, "films",
                env(List.of(film(1)), new DataLoaderRegistry(), "deleteFilms", "deleteFilms", null, "films")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("no occurrence of FilmsPayload.films at Mutation.deleteFilms.films");
    }

    @Test
    void anOccurrenceLoadsEveryRecordOfEveryParentInOneBatchEachAnsweringInItsPlace() {
        var registry = new DataLoaderRegistry();
        // Two payloads at two positions of a list share the occurrence, and so its loader.
        var first = call(fetchers, "films",
            env(List.of(film(1), film(GONE), film(2)), registry, "retitleFilms", "retitleFilms", 0, "films"));
        var second = call(fetchers, "films",
            env(new Outcome.Success<>(List.of(film(3))), registry, "retitleFilms", "retitleFilms", 1, "films"));
        registry.dispatchAll();
        assertThat(HandedLifts.CALLS).singleElement().satisfies(batch -> {
            assertThat(batch.lift()).isEqualTo("films$Mutation$retitleFilms$lift");
            assertThat(batch.keys()).containsExactly(List.of(1), List.of(GONE), List.of(2), List.of(3));
        });
        assertThat(filmIds(answered(first, registry))).containsExactly(1, null, 2);
        assertThat(filmIds(answered(second, registry))).containsExactly(3);
    }

    @Test
    void eachOccurrenceRunsOnTheConnectionTheStoreStatesForIt() {
        var registry = new DataLoaderRegistry();
        call(fetchers, "films", env(List.of(film(1)), registry, "retitleFilms", "retitleFilms", null, "films"));
        call(fetchers, "languages", env(List.of(film(1)), registry, "retitleFilms", "retitleFilms", null, "languages"));
        registry.dispatchAll();
        assertThat(HandedLifts.CALLS).extracting(HandedLifts.Call::lift, HandedLifts.Call::connection)
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("films$Mutation$retitleFilms$lift", new ConnectionKey("handed down")),
                org.assertj.core.groups.Tuple.tuple("languages$Mutation$retitleFilms$lift",
                    new ConnectionKey("default source")));
    }

    @Test
    void aParentHandedNoRecordsLoadsNothing() {
        var registry = new DataLoaderRegistry();
        // An empty write answers the empty list; an outcome's error arm hands nothing, the nullable films
        // answering null and the non-null ids the empty list.
        assertThat(answered(call(fetchers, "films",
            env(List.of(), registry, "retitleFilms", "retitleFilms", null, "films")), registry)).isEqualTo(List.of());
        var refused = new Outcome.ErrorList<>(List.of(new RuntimeException("refused")));
        assertThat(answered(call(fetchers, "films",
            env(refused, registry, "retitleFilms", "retitleFilms", null, "films")), registry)).isNull();
        assertThat(answered(call(fetchers, "ids",
            env(refused, registry, "retitleFilms", "retitleFilms", null, "ids")), registry)).isEqualTo(List.of());
        assertThat(HandedLifts.CALLS).isEmpty();
        assertThat(registry.getKeys()).isEmpty();
    }

    @Test
    void anIdFieldEncodesEachRecordsNodeIdReadingNoTable() throws Exception {
        var registry = new DataLoaderRegistry();
        var ids = answered(call(fetchers, "ids",
            env(List.of(film(2), film(1)), registry, "renameFilms", "renameFilms", null, "ids")), registry);
        assertThat(ids).isEqualTo(List.of(encode.invoke(null, "Film", new Object[] {2}),
            encode.invoke(null, "Film", new Object[] {1})));
        assertThat(HandedLifts.CALLS).isEmpty();
    }

    @Test
    void anErrorsFieldReadsTheOutcomesErrorList() {
        var thrown = new RuntimeException("claimed");
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(new Outcome.ErrorList<>(List.of(thrown))).build();
        assertThat(call(errorFetchers, errorsField, env)).isEqualTo(List.of(thrown));
        var succeeded = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(new Outcome.Success<>(List.of(film(1)))).build();
        assertThat(call(errorFetchers, errorsField, succeeded)).isNull();
        assertThat(Arrays.stream(errorFetchers.values().toArray(Method[]::new)).map(Method::getName))
            .as("an errors field reads no occurrence, so it needs no dispatch").containsExactly(errorsField);
    }
}
