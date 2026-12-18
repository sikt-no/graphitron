package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import graphql.execution.DataFetcherResult;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.Scalars;
import no.sikt.graphitron.emit.stub.Body;
import no.sikt.graphitron.emit.stub.ErrorMappings;
import no.sikt.graphitron.emit.stub.ConnectionKey;
import no.sikt.graphitron.emit.stub.EntityFetcherDispatch;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.emit.stub.OwnedConnections;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmShelfRecord;
import no.sikt.graphitron.rewrite.test.services.FilmKeySummary;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.dataloader.DataLoaderRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link FrameEmitter}'s fetchers, compiled and run: at a root the frame hands back what the body
 * answers and routes what it throws, into the outcome's error list where the outcome claims it;
 * under an object the frame reads each parent's key off its row, or off the record the parent's member
 * hands back where the parent holds a plain object, and runs the body once for the batch, each parent
 * getting its own key's value and a parent whose member hands back nothing a null. Under an outcome
 * the key is read off the outcome's value, and its error arm answers null without loading. A child
 * routed by what it is reached from names its loader by the tenant its parent's row names, or the set
 * its parent's voucher joined, so parents of two tenants are paged in two batches, each on its own key.
 *
 * <p>The body, the jOOQ context and the error runtime are the stubs in
 * {@link no.sikt.graphitron.emit.stub}, standing in for the generated ones; the batching runs through
 * a real {@link DataLoaderRegistry}. Compiled strictly, as a consumer compiles generated sources. The
 * frames are read from the {@code scenarios/field-key-row}, {@code scenarios/field-key-row-composite}
 * and {@code scenarios/child-outcome} fact documents, so each is one a capture produces; the composite
 * one's parent key has two columns, so a tenant read past the first is read off the column it names.
 */
@PipelineTier
class FrameEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "framerun";
    private static final ClassName BODY = ClassName.get(Body.class);
    private static final ClassName ROUTER = ClassName.get(ErrorRouter.class);
    private static final ClassName OUTCOME = ClassName.get(Outcome.class);
    private static final ClassName MAPPINGS = ClassName.get(ErrorMappings.class);

    private static final FrameEmitter.Runtime RUNTIME = new FrameEmitter.Runtime(ROUTER, OUTCOME, MAPPINGS,
        type -> type.toUpperCase(), env -> CodeBlock.of("$T.dsl($L)", BODY, env));

    private static EmittedCodeHarness harness;
    private static Map<String, Method> fetchers;

    @BeforeAll
    static void emit() throws Exception {
        var keyed = FACTS.read("scenarios/field-key-row", graph -> FrameQuery.read(graph.handle()));
        var outcomes = FACTS.read("scenarios/child-outcome", graph -> FrameQuery.read(graph.handle()));
        var plain = frame(keyed, "Query.filmKeySummaries");
        var outcome = frame(outcomes, "Query.filmLookup");
        var child = frame(keyed, "Film.titleUppercase");
        var throughAccessor = frame(keyed, "Query.filmKeySummaries.keyCensus");
        var underOutcome = frame(outcomes, "Query.filmRecordLookup.titleUppercase");
        var underShelf = frame(FACTS.read("scenarios/field-key-row-composite", graph -> FrameQuery.read(graph.handle())),
            "Shelf.labelUppercase");
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(FrameEmitter.render(plain, "count", TypeName.get(Integer.class), new FrameEmitter.Body.Call(BODY, "count"), RUNTIME))
            .addMethod(FrameEmitter.render(plain, "launched", TypeName.get(Integer.class),
                new FrameEmitter.Body.LauncherCall(BODY, "launched"), RUNTIME))
            .addMethod(FrameEmitter.render(plain, "failing", TypeName.get(Integer.class), new FrameEmitter.Body.Call(BODY, "fail"), RUNTIME))
            .addMethod(FrameEmitter.render(outcome, "lookup", TypeName.get(String.class), new FrameEmitter.Body.Call(BODY, "lookup"), RUNTIME))
            .addMethod(FrameEmitter.render(outcome, "refused", TypeName.get(String.class), new FrameEmitter.Body.Call(BODY, "refuse"), RUNTIME))
            .addMethod(FrameEmitter.render(child, "upper", TypeName.get(String.class), new FrameEmitter.Body.Call(BODY, "upper"), RUNTIME))
            .addMethod(FrameEmitter.render(throughAccessor, "summaryUpper", TypeName.get(String.class), new FrameEmitter.Body.Call(BODY, "upper"),
                RUNTIME))
            .addMethod(FrameEmitter.render(underOutcome, "outcomeUpper", TypeName.get(String.class), new FrameEmitter.Body.Call(BODY, "upper"),
                RUNTIME))
            .addMethod(routed(child, "tenantUpper", Optional.empty()))
            .addMethod(routed(child, "tenantOrNoneUpper", Optional.of(CodeBlock.of("$S", "no tenant"))))
            .addMethod(FrameEmitter.render(underShelf, "shelfTenantUpper", TypeName.get(String.class),
                new FrameEmitter.Body.Call(BODY, "routedPairUpper"), RUNTIME, true, false,
                new FrameEmitter.Connection.ParentRowRouted(TypeName.get(Integer.class),
                    ClassName.get(OwnedConnections.class), ClassName.get(ConnectionKey.class), 1, Optional.empty())))
            .addMethod(FrameEmitter.render(child, "vouchedUpper", TypeName.get(String.class),
                new FrameEmitter.Body.Call(BODY, "routedUpper"), RUNTIME, true, false,
                new FrameEmitter.Connection.VoucherRouted(ClassName.get(OwnedConnections.class),
                    ClassName.get(OwnedConnections.VouchedSet.class), ClassName.get(EntityFetcherDispatch.class),
                    "admitFilmVoucher")))
            .build();
        var dir = java.nio.file.Files.createTempDirectory("frame");
        harness = EmittedCodeHarness.compileFilesStrictly(
            List.of(com.palantir.javapoet.JavaFile.builder(PACKAGE, host).build().writeToPath(dir)));
        fetchers = new java.util.HashMap<>();
        for (var m : harness.load(PACKAGE + ".Fetchers").getDeclaredMethods()) fetchers.put(m.getName(), m);
    }

    /** {@code child}'s frame routed by the tenant its parent's film id names, at key position 0. */
    private static com.palantir.javapoet.MethodSpec routed(FrameQuery.Row child, String name, Optional<CodeBlock> empty) {
        return FrameEmitter.render(child, name, TypeName.get(String.class),
            new FrameEmitter.Body.Call(BODY, "routedUpper"), RUNTIME, true, false,
            new FrameEmitter.Connection.ParentRowRouted(TypeName.get(Integer.class), ClassName.get(OwnedConnections.class),
                ClassName.get(ConnectionKey.class), 0, empty));
    }

    private static FrameQuery.Row frame(List<FrameQuery.Row> rows, String coordinate) {
        return rows.stream().filter(row -> row.coordinate().equals(coordinate)).findFirst().orElseThrow();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static DataFetchingEnvironment env(Object source, DataLoaderRegistry registry, String path) {
        var step = ExecutionStepInfo.newExecutionStepInfo()
            .type(Scalars.GraphQLString)
            .path(ResultPath.parse(path))
            .build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(source)
            .dataLoaderRegistry(registry)
            .executionStepInfo(step)
            .build();
    }

    private static DataFetchingEnvironment env(Object source, DataLoaderRegistry registry, String path,
                                               Object localContext) {
        var step = ExecutionStepInfo.newExecutionStepInfo()
            .type(Scalars.GraphQLString)
            .path(ResultPath.parse(path))
            .build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .source(source)
            .dataLoaderRegistry(registry)
            .executionStepInfo(step)
            .localContext(localContext)
            .build();
    }

    private static FilmRecord film(Integer id) {
        var film = new FilmRecord();
        film.set(Tables.FILM.FILM_ID, id);
        return film;
    }

    private static DataFetcherResult<?> call(String fetcher) throws Exception {
        return (DataFetcherResult<?>) fetchers.get(fetcher).invoke(null, env(null, new DataLoaderRegistry(), "/x"));
    }

    @Test
    void atARootTheFrameHandsBackWhatTheBodyAnswers() throws Exception {
        assertThat(call("count").getData()).isEqualTo(42);
    }

    @Test
    void atARootALauncherShapedBodyIsCalledWithTheContextFirst() throws Exception {
        assertThat(call("launched").getData()).isEqualTo(43);
    }

    @Test
    void aChildFrameRefusesALauncherShapedBody() {
        var child = frame(FACTS.read("scenarios/field-key-row", graph -> FrameQuery.read(graph.handle())),
            "Film.titleUppercase");
        assertThatThrownBy(() -> FrameEmitter.render(child, "upper",
                TypeName.get(String.class), new FrameEmitter.Body.LauncherCall(BODY, "launched"), RUNTIME))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("calls its body with its keys");
    }

    @Test
    void atARootAThrowIsSurfacedOrRedacted() throws Exception {
        var result = call("failing");
        assertThat(result.getData()).isNull();
        assertThat(result.getErrors()).singleElement()
            .satisfies(e -> assertThat(e.getMessage()).isEqualTo("redacted: body failed"));
    }

    @Test
    void anOutcomeWrapsTheValueAndClaimsWhatItsMappingsClaim() throws Exception {
        assertThat(call("lookup").getData().toString()).isEqualTo("Success(found)");
        assertThat(call("refused").getData().toString()).isEqualTo("ErrorList([claimed refused])");
    }

    @Test
    @SuppressWarnings("unchecked")
    void underAnObjectTheBodyRunsOnceForTheBatchAndEachParentGetsItsValue() throws Exception {
        var registry = new DataLoaderRegistry();
        Body.batches = 0;
        var futures = new java.util.ArrayList<CompletableFuture<DataFetcherResult<String>>>();
        for (int id : new int[] {3, 1, 2}) {
            var film = new FilmRecord();
            film.set(Tables.FILM.FILM_ID, id);
            futures.add((CompletableFuture<DataFetcherResult<String>>) fetchers.get("upper")
                .invoke(null, env(film, registry, "/films[" + id + "]/upper")));
        }
        registry.dispatchAll();
        assertThat(futures).extracting(f -> f.get().getData()).containsExactly("film 3", "film 1", "film 2");
        assertThat(Body.batches).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void underAPlainObjectTheKeyIsReadOffWhatItsMemberHandsBack() throws Exception {
        var registry = new DataLoaderRegistry();
        var futures = new java.util.ArrayList<CompletableFuture<DataFetcherResult<String>>>();
        Body.batches = 0;
        Integer[] ids = {3, null, 1};
        for (int i = 0; i < ids.length; i++) {
            Integer id = ids[i];
            FilmRecord film = null;
            if (id != null) {
                film = new FilmRecord();
                film.set(Tables.FILM.FILM_ID, id);
            }
            futures.add((CompletableFuture<DataFetcherResult<String>>) fetchers.get("summaryUpper")
                .invoke(null, env(new FilmKeySummary(film, "label"), registry, "/summaries[" + i + "]/upper")));
        }
        registry.dispatchAll();
        assertThat(futures.get(0).get().getData()).isEqualTo("film 3");
        assertThat(futures.get(1).get()).isNull();
        assertThat(futures.get(2).get().getData()).isEqualTo("film 1");
        assertThat(Body.batches).isEqualTo(1);
    }

    @Test
    void onlyAChildUnderAnOutcomeReadsItsParentAsOne() {
        var outcomes = FACTS.read("scenarios/child-outcome", graph -> FrameQuery.read(graph.handle()));
        var keyed = FACTS.read("scenarios/field-key-row", graph -> FrameQuery.read(graph.handle()));
        assertThat(frame(outcomes, "Query.filmRecordLookup.titleUppercase").parentOutcome()).isTrue();
        assertThat(frame(outcomes, "Film.verdict").parentOutcome()).isFalse();
        assertThat(frame(keyed, "Query.serviceFilmById.census").parentOutcome()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void underAnOutcomeTheKeyIsReadOffItsValueAndItsErrorArmAnswersNull() throws Exception {
        var registry = new DataLoaderRegistry();
        Body.batches = 0;
        var film = new FilmRecord();
        film.set(Tables.FILM.FILM_ID, 4);
        var success = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("outcomeUpper")
            .invoke(null, env(new Outcome.Success<>(film), registry, "/filmRecordLookup/titleUppercase"));
        var failed = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("outcomeUpper")
            .invoke(null, env(new Outcome.ErrorList<FilmRecord>(List.of(new IllegalStateException("missing"))),
                registry, "/filmRecordLookup/titleUppercase"));
        var nothing = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("outcomeUpper")
            .invoke(null, env(new Outcome.Success<FilmRecord>(null), registry, "/filmRecordLookup/titleUppercase"));
        registry.dispatchAll();
        assertThat(success.get().getData()).isEqualTo("film 4");
        assertThat(failed.get().getData()).isNull();
        assertThat(failed.get().getErrors()).isEmpty();
        assertThat(nothing.get().getData()).isNull();
        assertThat(Body.batches).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void routedByItsParentsTenantEachTenantsParentsArePagedInTheirOwnBatchOnTheirOwnKey() throws Exception {
        var registry = new DataLoaderRegistry();
        Body.batches = 0;
        var futures = new java.util.ArrayList<CompletableFuture<DataFetcherResult<String>>>();
        int[] ids = {11, 21, 12};
        for (int i = 0; i < ids.length; i++) {
            futures.add((CompletableFuture<DataFetcherResult<String>>) fetchers.get("tenantUpper")
                .invoke(null, env(film(ids[i]), registry, "/films[" + i + "]/upper")));
        }
        assertThat(registry.getKeys()).as("the loader is named by the path, the type and the tenant")
            .containsExactlyInAnyOrder("films/upper@Film tenant:1", "films/upper@Film tenant:2");
        registry.dispatchAll();
        assertThat(futures).extracting(f -> f.get().getData())
            .containsExactly("film 11 on tenant 1", "film 21 on tenant 2", "film 12 on tenant 1");
        assertThat(Body.batches).as("one batch per tenant").isEqualTo(2);
        assertThat(futures.get(1).get().getLocalContext())
            .as("the key the batch ran on is handed down to the subtree").isEqualTo(ConnectionKey.forTenant(2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void routedByATenantPastTheFirstKeyColumnTheTenantIsReadOffThatColumn() throws Exception {
        var registry = new DataLoaderRegistry();
        Body.batches = 0;
        var futures = new java.util.ArrayList<CompletableFuture<DataFetcherResult<String>>>();
        // Read at position 0, shelf_no would group the first two shelves; tenant_film groups the first
        // and the last.
        int[][] shelves = {{31, 11}, {32, 21}, {41, 12}};
        for (int i = 0; i < shelves.length; i++) {
            var shelf = new FilmShelfRecord();
            shelf.set(Tables.FILM_SHELF.SHELF_NO, shelves[i][0]);
            shelf.set(Tables.FILM_SHELF.TENANT_FILM, shelves[i][1]);
            futures.add((CompletableFuture<DataFetcherResult<String>>) fetchers.get("shelfTenantUpper")
                .invoke(null, env(shelf, registry, "/shelves[" + i + "]/labelUppercase")));
        }
        assertThat(registry.getKeys()).as("the loader is named by the tenant tenant_film names")
            .containsExactlyInAnyOrder("shelves/labelUppercase@Shelf tenant:1",
                "shelves/labelUppercase@Shelf tenant:2");
        registry.dispatchAll();
        assertThat(futures).extracting(f -> f.get().getData())
            .containsExactly("shelf 31/11 on tenant 1", "shelf 32/21 on tenant 2", "shelf 41/12 on tenant 1");
        assertThat(Body.batches).as("one batch per tenant").isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aParentWhoseRowNamesNoTenantAnswersEmptyWithoutALoader() throws Exception {
        var registry = new DataLoaderRegistry();
        var none = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("tenantOrNoneUpper")
            .invoke(null, env(film(null), registry, "/films[0]/upper"));
        assertThat(none.get().getData()).isEqualTo("no tenant");
        assertThat(registry.getKeys()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void routedByItsParentsVoucherEachSetIsPagedOnItsOwnKeyAndAParentHandedNoneAnswersNull() throws Exception {
        var registry = new DataLoaderRegistry();
        Body.batches = 0;
        var one = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("vouchedUpper")
            .invoke(null, env(film(1), registry, "/films[0]/upper", "a"));
        var two = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("vouchedUpper")
            .invoke(null, env(film(2), registry, "/films[1]/upper", "bb"));
        var three = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("vouchedUpper")
            .invoke(null, env(film(3), registry, "/films[2]/upper", "c"));
        var unvouched = (CompletableFuture<DataFetcherResult<String>>) fetchers.get("vouchedUpper")
            .invoke(null, env(film(4), registry, "/films[3]/upper", null));
        assertThat(registry.getKeys()).as("the loader is named by the path, the type and the vouched-for set")
            .containsExactlyInAnyOrder("films/upper@Film vouched:1", "films/upper@Film vouched:2");
        registry.dispatchAll();
        assertThat(one.get().getData()).isEqualTo("film 1 on vouched 1");
        assertThat(two.get().getData()).isEqualTo("film 2 on vouched 2");
        assertThat(three.get().getData()).isEqualTo("film 3 on vouched 1");
        assertThat(two.get().getLocalContext()).isEqualTo(new OwnedConnections.VouchedSet(2).key());
        assertThat(unvouched.get()).isNull();
        assertThat(Body.batches).isEqualTo(2);
    }

    @Test
    void aRootIsNotRoutedByWhatItIsReachedFrom() {
        var root = frame(FACTS.read("scenarios/field-key-row", graph -> FrameQuery.read(graph.handle())),
            "Query.filmKeySummaries");
        assertThatThrownBy(() -> FrameEmitter.render(root, "rootRouted", TypeName.get(Integer.class),
                new FrameEmitter.Body.Call(BODY, "count"), RUNTIME, true, false,
                new FrameEmitter.Connection.ParentRowRouted(TypeName.get(Integer.class),
                    ClassName.get(OwnedConnections.class), ClassName.get(ConnectionKey.class), 0, Optional.empty())))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("does not fit");
    }
}
