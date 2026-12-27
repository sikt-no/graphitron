package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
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
import no.sikt.graphitron.emit.stub.ErrorMappings;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HandedChildEmitter}'s fetchers, compiled and run over the {@code scenarios/write-payload-child-connection}
 * fact document, whose payload two updates return: the id field's fetcher picks the occurrence the
 * execution path names, by the fields' declared names whatever alias the response gives them, and
 * encodes each record's node id, reading no table, a null record answering null in its place. A parent
 * handed no records, an outcome's error arm among them, answers the empty list for a non-null list. An
 * errors field, over the {@code scenarios/insert-write} document, reads the outcome's error list. The
 * payload's data fields are child loads, which {@link WritePayloadLiftExecutionTest} runs.
 *
 * <p>The error runtime is the stubs in {@link no.sikt.graphitron.emit.stub}. Compiled strictly, as a
 * consumer compiles generated sources.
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
    private static String errorsField;
    private static HandedChildQuery.Rows handed;

    @BeforeAll
    static void emit() throws Exception {
        record Read(HandedChildQuery.Rows handed, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/write-payload-child-connection",
            graph -> new Read(HandedChildQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        handed = read.handed();
        var errors = FACTS.read("scenarios/insert-write", graph -> HandedChildQuery.read(graph.handle()));
        var runtime = new HandedChildEmitter.Runtime(
            new FrameEmitter.Runtime(ClassName.get(ErrorRouter.class), ClassName.get(Outcome.class),
                ClassName.get(ErrorMappings.class), type -> type.toUpperCase(),
                env -> CodeBlock.of("$T.dsl($L)", Body.class, env)),
            ENCODER);

        var payload = TypeSpec.classBuilder(PAYLOAD).addModifiers(Modifier.PUBLIC);
        var ids = HandedChildEmitter.render("FilmsPayload", "ids", handed.at("FilmsPayload", "ids"), runtime);
        assertThat(ids.dispatches()).isTrue();
        assertThat(ids.readsHanded()).isTrue();
        ids.methods().forEach(payload::addMethod);
        payload.addMethod(OccurrenceDispatch.helper()).addMethod(HandedChildEmitter.handedHelper(runtime));

        var errored = errors.occurrences().stream()
            .filter(o -> o.read() instanceof HandedChildQuery.Read.Errors).findFirst().orElseThrow();
        errorsField = errored.fieldName();
        var errorClass = ClassName.get(PACKAGE, errored.typeName() + "Fetchers");
        var errorSpec = TypeSpec.classBuilder(errorClass).addModifiers(Modifier.PUBLIC);
        var rendered = HandedChildEmitter.render(errored.typeName(), errorsField, List.of(errored), runtime);
        assertThat(rendered.dispatches()).as("an errors field reads no occurrence, so it needs no dispatch").isFalse();
        assertThat(rendered.readsHanded()).isFalse();
        rendered.methods().forEach(errorSpec::addMethod);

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

    /**
     * The environment of {@code field} on a payload {@code write} answered, the write selected under
     * {@code alias}, the response key.
     */
    private static DataFetchingEnvironment env(Object source, String write, String alias, String field) {
        var root = ExecutionStepInfo.newExecutionStepInfo().type(MUTATION).path(ResultPath.rootPath()).build();
        var rootPath = ResultPath.rootPath().segment(alias);
        var writeStep = ExecutionStepInfo.newExecutionStepInfo().type(FILMS_PAYLOAD).parentInfo(root)
            .fieldContainer(MUTATION).path(rootPath)
            .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(write).type(FILMS_PAYLOAD).build())
            .build();
        var step = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(writeStep)
            .fieldContainer(FILMS_PAYLOAD).path(rootPath.segment(field))
            .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(field).type(Scalars.GraphQLString).build())
            .build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).executionStepInfo(step).build();
    }

    private static FilmRecord film(int id) {
        var film = new FilmRecord();
        film.set(Tables.FILM.FILM_ID, id);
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

    /** What a fetcher answered, its errors none. */
    private static Object answered(Object fetched) {
        var result = (DataFetcherResult<?>) fetched;
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private static Object id(int filmId) throws Exception {
        return encode.invoke(null, "Film", new Object[] {filmId});
    }

    @Test
    void theStoreHandsTheIdsAndNoDataFieldToTheEmitter() {
        // The payload's films and languages are child loads; only the ids read off the records handed.
        assertThat(handed.byType().get("FilmsPayload")).containsOnlyKeys("ids");
        assertThat(handed.at("FilmsPayload", "ids")).extracting(HandedChildQuery.Occurrence::coordinate)
            .containsExactlyInAnyOrder("Mutation.renameFilms.ids", "Mutation.retitleFilms.ids");
    }

    @Test
    void theFieldsFetcherPicksTheOccurrenceThePathNamesWhateverItsAlias() throws Exception {
        assertThat(answered(call(fetchers, "ids", env(List.of(film(1)), "renameFilms", "renamed", "ids"))))
            .isEqualTo(List.of(id(1)));
        // A response key spelling another write's name does not pick that write's occurrence.
        assertThat(answered(call(fetchers, "ids", env(List.of(film(2)), "retitleFilms", "renameFilms", "ids"))))
            .isEqualTo(List.of(id(2)));
    }

    @Test
    void aPathTheStoreStatesNoOccurrenceAtIsAGeneratorBug() {
        assertThatThrownBy(() -> call(fetchers, "ids", env(List.of(film(1)), "deleteFilms", "deleteFilms", "ids")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("no occurrence of FilmsPayload.ids at Mutation.deleteFilms.ids");
    }

    @Test
    void anIdFieldEncodesEachRecordsNodeIdReadingNoTable() throws Exception {
        var ids = answered(call(fetchers, "ids", env(List.of(film(2), film(1)), "renameFilms", "renameFilms", "ids")));
        assertThat(ids).isEqualTo(List.of(id(2), id(1)));
    }

    @Test
    void aNullRecordAnswersNullInItsPlace() throws Exception {
        var records = new ArrayList<FilmRecord>(Arrays.asList(film(2), null, film(1)));
        var ids = answered(call(fetchers, "ids", env(records, "renameFilms", "renameFilms", "ids")));
        assertThat(ids).isEqualTo(Arrays.asList(id(2), null, id(1)));
    }

    @Test
    void aParentHandedNoRecordsAnswersTheEmptyListForANonNullList() {
        // An empty write answers the empty list; so does an outcome's error arm, which hands nothing.
        assertThat(answered(call(fetchers, "ids", env(List.of(), "retitleFilms", "retitleFilms", "ids"))))
            .isEqualTo(List.of());
        var refused = new Outcome.ErrorList<>(List.of(new RuntimeException("refused")));
        assertThat(answered(call(fetchers, "ids", env(refused, "retitleFilms", "retitleFilms", "ids"))))
            .isEqualTo(List.of());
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
        assertThat(errorFetchers.keySet()).containsExactly(errorsField);
    }
}
