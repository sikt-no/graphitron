package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.rewrite.maven.watch.RecentChanges;
import no.sikt.graphitron.rewrite.maven.watch.WatchedCorpus;
import no.sikt.graphitron.model.test.FactWriters;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.compile.CompileDiagnostic;
import no.sikt.graphitron.rewrite.compile.CompileOutcome;
import no.sikt.graphitron.model.compile.CompileRound;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.mcp.GraphitronMcpServer;
import no.sikt.graphitron.mcp.rag.AsyncWarm;
import no.sikt.graphitron.mcp.rag.Embedder;
import no.sikt.graphitron.mcp.rag.EmbeddingStore;
import no.sikt.graphitron.mcp.rag.WarmState;
import no.sikt.graphitron.mcp.rag.docs.DocsIndex;
import no.sikt.graphitron.rewrite.maven.dev.DevServer;
import no.sikt.graphitron.rewrite.maven.watch.DebounceExecutor;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Mojo-level configuration coverage. The full {@code execute()} loop is
 * blocking by design (Ctrl+C is the exit), so it is not driven from
 * tests; {@link no.sikt.graphitron.rewrite.maven.dev.DevServerTest}
 * covers the socket behaviour directly. This test focuses on the bits
 * the Mojo owns that {@code DevServer} doesn't see: the bind-failure
 * message contract, and the override-property defaults.
 */
class DevMojoTest {

    @Test
    void defaultsMatchPlanContract() {
        // The literals here lock the user-facing design constants from
        // plan-graphitron-lsp.md (port 8487, loopback bind) and the MCP port (8488).
        // This pins the Java source of truth for the MCP port so it cannot silently drift
        // from the design; the static copies (.mcp.json, docs) are accepted drift.
        assertThat(DevMojo.DEFAULT_PORT).isEqualTo(8487);
        assertThat(DevMojo.DEFAULT_MCP_PORT).isEqualTo(8488);
        assertThat(DevMojo.LOOPBACK_HOST).isEqualTo("127.0.0.1");
    }

    /**
     * The realm check runs before the session store opens: a plugin classloader holding a jOOQ
     * graphitron was not compiled against is refused in the pom's terms, and nothing has been
     * written to the store's home by then. Opened first, a failure inside the open would reach the
     * author reworded as another process holding the store.
     */
    @Test
    void aRefusedRealmFailsBeforeTheStoreOpens(@TempDir Path basedir) throws Exception {
        var home = basedir.resolve("store-home");
        var stray = basedir.resolve("second-jooq.jar");
        var mojo = new DevMojo() {
            @Override
            RealmEvidence realmEvidence() {
                return new RealmEvidence(PluginRealm.empty(), List.of(basedir.resolve("ours.jar"), stray),
                    COMPILED_JOOQ_VERSION);
            }
        };
        var project = new MavenProject();
        project.setFile(basedir.resolve("pom.xml").toFile());
        mojo.project = project;
        mojo.storeDirectory = home.toString();

        assertThatThrownBy(mojo::execute)
            .isInstanceOf(MojoExecutionException.class)
            .hasMessageContaining("also holds " + stray)
            .hasMessageContaining("Two jOOQs in the plugin classloader");
        assertThat(home).as("the store is opened only after the realm check passes").doesNotExist();
    }

    @Test
    void bindToTakenPortFailsWithOverrideHint(@TempDir Path basedir) throws Exception {
        // Occupy a port so the Mojo's bind path hits BindException.
        try (var blocker = new DevServer(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
            new no.sikt.graphitron.lsp.state.Workspace(),
            uri -> {})) {
            int taken = blocker.port();

            var mojo = mojoFor(basedir, taken, DevMojo.DEFAULT_MCP_PORT);

            assertThatThrownBy(mojo::execute)
                .isInstanceOf(MojoExecutionException.class)
                .hasMessageContaining(String.valueOf(taken))
                .hasMessageContaining("-Dgraphitron.dev.port=N");
        }
    }

    @Test
    void mcpBindFailureSurfacesMojoMessageAndClosesLspSocket(@TempDir Path basedir) throws Exception {
        // The LSP binds a free ephemeral port (port 0) and succeeds; the MCP bind then lands on a
        // port already held by another graphitron:dev session. The Mojo must surface a
        // MojoExecutionException naming the MCP port, and must close the already-bound LSP socket
        // so the partial startup leaks nothing. This pins the failure-contract parity with the LSP
        // bind: the user-visible MojoExecutionException, not the
        // server-level IOException GraphitronMcpServerTest covers.
        try (var mcpBlocker = new GraphitronMcpServer(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            int takenMcpPort = mcpBlocker.port();

            var mojo = mojoFor(basedir, 0, takenMcpPort);
            // A console opened before the bind, so the unwind's reach over it can be asserted below.
            mojo.environment = Map.of("GRAPHITRON_DEV_STORE_CONSOLE", "true");
            // Inject ONNX-free warms the unwind can be observed against: the embedder loader returns
            // nothing (no real BgeEmbedder ONNX load, which would SIGSEGV the fork), and the docs warm
            // wraps a store whose close() the bind-failure unwind must call. Started during bind, these
            // are the warms started-above the failing MCP bind must tear down.
            var spyStore = new ClosingSpyStore();
            var embedderWarm = new AsyncWarm<Embedder>("test-embedder", () -> null);
            var docsWarm = new AsyncWarm<DocsIndex>("test-docs", () -> new DocsIndex(spyStore, 3));
            mojo.embedderWarmFactory = () -> embedderWarm;
            mojo.docsWarmFactory = () -> docsWarm;

            assertThatThrownBy(mojo::execute)
                .isInstanceOf(MojoExecutionException.class)
                .hasMessageContaining("MCP port")
                .hasMessageContaining(String.valueOf(takenMcpPort));

            assertThat(mojo.server)
                .as("the LSP DevServer was constructed before the MCP bind failed")
                .isNotNull();
            assertThat(mojo.server.isClosed())
                .as("partial bind unwound: the LSP socket must be closed, not leaked")
                .isTrue();
            // The warms started above must be unwound too, not just the LSP socket. Joining them on
            // the failure path means no warm daemon outlives the unwind (the SIGSEGV's proximate
            // cause), and the warmed docs store must be closed so the in-memory index is freed.
            assertThat(mojo.embedderWarm.state())
                .as("the embedder warm was joined on the unwind, not left running")
                .isNotInstanceOf(WarmState.Warming.class);
            assertThat(mojo.docsWarm.state())
                .as("the docs warm was joined on the unwind, not left running")
                .isNotInstanceOf(WarmState.Warming.class);
            assertThat(spyStore.closed)
                .as("the bind-failure unwind closed the warmed docs store")
                .isTrue();
            // The fact-store console opened before the bind, and this path never reaches cleanup(),
            // so it is the unwind's to give back. It matters more than it looks under mvnd, whose
            // daemon JVM outlives the failed build and would keep the port held.
            assertThat(mojo.storeConsoleHandle)
                .as("the console opened before the MCP bind was attempted")
                .isNotNull();
            assertThat(mojo.storeConsoleHandle.running())
                .as("the bind-failure unwind stopped the console's listener too")
                .isFalse();
        }
    }

    /** An {@link EmbeddingStore} that records its close, so a test can assert the unwind freed it. */
    private static final class ClosingSpyStore implements EmbeddingStore {
        volatile boolean closed = false;

        @Override
        public void add(String id, Embedder.Embedding embedding, String payload) {}

        @Override
        public List<EmbeddingStore.Hit> search(Embedder.Query query, int k) {
            return List.of();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void saveListener_schemaSuffixSchedulesRegen() throws Exception {
        // Listener filters by suffix and schedules through the debounce. A
        // .graphqls URI schedules a regen run; a .md URI is dropped before
        // the debounce sees it.
        AtomicInteger regens = new AtomicInteger();
        try (var debounce = new DebounceExecutor(20)) {
            Consumer<String> listener = DevMojo.buildSaveListener(
                Set.of(".graphqls", ".graphql"),
                debounce,
                regens::incrementAndGet,
                WatchedCorpus.unobserved("sdl"));

            listener.accept("file:///path/to/schema.graphqls");
            listener.accept("file:///readme.md");

            Thread.sleep(150);
            assertThat(regens).hasValue(1);
        }
    }

    /**
     * The strongest of the three places the dev loop used to drop what it knew: the editor passes
     * the saved document in as an argument, and the listener used it as a predicate and dropped it.
     */
    @Test
    void saveListener_marksTheSavedDocumentBeforeScheduling(@TempDir Path dir) throws Exception {
        try (var store = FactStores.inMemory(); var debounce = new DebounceExecutor(20)) {
            var observation = new no.sikt.graphitron.model.sources.Observation(store.dsl());
            observation.register("sdl", List.of(dir), java.nio.file.Path::toString);
            observation.observing("sdl");
            var schema = dir.resolve("schema.graphqls");
            var listener = DevMojo.buildSaveListener(Set.of(".graphqls"), debounce, () -> { },
                new WatchedCorpus(observation, "sdl", RecentChanges.none()));
            // Between the two events, because a minute-away instant would sit above the mark and
            // the case would pass on the floor alone.
            Thread.sleep(5);
            var readBeforeTheSave = java.time.LocalDateTime.now();
            Thread.sleep(5);
            assertThat(observation.trusts("sdl", schema.toString(), readBeforeTheSave)).isTrue();

            listener.accept(schema.toUri().toString());

            assertThat(observation.trusts("sdl", schema.toString(), readBeforeTheSave))
                .as("the document the editor named is the instance a reader will distrust")
                .isFalse();
        }
    }

    @Test
    void saveListener_unresolvableUri_losesTheCorpus(@TempDir Path dir) throws Exception {
        try (var store = FactStores.inMemory(); var debounce = new DebounceExecutor(20)) {
            var observation = new no.sikt.graphitron.model.sources.Observation(store.dsl());
            observation.register("sdl", List.of(dir), java.nio.file.Path::toString);
            observation.observing("sdl");
            var recent = new RecentChanges(dir);
            var listener = DevMojo.buildSaveListener(Set.of(".graphqls"), debounce, () -> { },
                new WatchedCorpus(observation, "sdl", recent));
            // Between watching and the save, because an instant a minute away sits above the floor
            // the loss raises and the case would pass without the loss having happened.
            Thread.sleep(5);
            var readBeforeTheSave = java.time.LocalDateTime.now();
            Thread.sleep(5);
            assertThat(observation.trusts("sdl", dir.resolve("schema.graphqls").toString(),
                readBeforeTheSave)).isTrue();

            // A document the editor names by something other than a file: there is no instance to
            // mark, so the corpus stops being observed rather than the save being forgotten.
            listener.accept("untitled:Untitled-1.graphqls");

            assertThat(observation.trusts("sdl", dir.resolve("schema.graphqls").toString(),
                readBeforeTheSave))
                .as("a save nothing can attribute is a save nothing can rule out, so the corpus"
                    + " goes cold rather than reading as unchanged")
                .isFalse();
            assertThat(recent.drain("sdl")).get().asString()
                .contains("unresolvable document URI");
        }
    }

    @Test
    void rediscoverAlways_registersNothing() {
        var mojo = new DevMojo();
        mojo.rediscover = "always";
        assertThat(mojo.rediscoverAlways())
            .as("the escape hatch is one flag, and it turns every answer back into read it")
            .isTrue();

        mojo.rediscover = "observed";
        assertThat(mojo.rediscoverAlways()).isFalse();
    }

    @Test
    void runGeneratorPass_malformedSchema_logsAttributedLineWithoutThrowable(@TempDir Path basedir) throws Exception {
        // The bug this item fixes: a half-edited (syntactically invalid) schema dumped
        // a ~30-frame infrastructure stack trace into the dev log on every keystroke.
        // The parse arm now logs the attributed one-liner WITHOUT the throwable.
        Path broken = basedir.resolve("broken.graphqls");
        Files.writeString(broken, "type Query { films: [Film] }\nstrayTokenHere\n");

        var log = new CapturingLog();
        var mojo = new DevMojo();
        mojo.setLog(log);

        try (var store = FactStores.inMemory()) {
            mojo.sessionStore = store;
            var round = mojo.runGeneratorPass(contextFor(basedir, broken), "regen");

            assertThat(round.generated()).isFalse();
            assertThat(round.output())
                .as("a read that refused produces no report, so the store keeps the last good round's rows")
                .isNull();
        }
        assertThat(log.errorThrowables)
            .as("parse failure rides the clean surface: no stack trace logged")
            .isEmpty();
        assertThat(log.errors)
            .anySatisfy(line -> assertThat(line)
                .contains("regen failed: ")
                .contains("Schema parse failed in")
                .contains(broken.toString()));
    }

    @Test
    void runGeneratorPass_missingSchema_takesInfrastructureArmWithThrowable(@TempDir Path basedir) {
        // A missing / unreadable file is a bare RuntimeException, not a SchemaParseException,
        // so the generic infrastructure arm runs and keeps logging WITH the throwable. This
        // pins the catch-arm ordering: were the parse arm catching too broadly, no throwable
        // would reach the log here.
        Path missing = basedir.resolve("nope-missing.graphqls");

        var log = new CapturingLog();
        var mojo = new DevMojo();
        mojo.setLog(log);

        try (var store = FactStores.inMemory()) {
            mojo.sessionStore = store;
            var round = mojo.runGeneratorPass(contextFor(basedir, missing), "regen");

            assertThat(round.generated()).isFalse();
        }
        assertThat(log.errorThrowables)
            .as("genuine infrastructure failure keeps its diagnostic stack trace")
            .isNotEmpty();
        assertThat(log.errors)
            .anySatisfy(line -> assertThat(line).contains("failed (infrastructure)"));
    }

    /**
     * One save's whole round, through the merged pass: the generator runs once and its reporting
     * half is published to the store's diagnostic relations and replayed to every open file. Before
     * the merge these were two generator calls, the second existing only to produce the facts this
     * asserts; a round that stopped publishing them would have gone unnoticed here.
     *
     * <p>The fixture is validation-rejected on purpose, because that is the interesting round: the
     * pass declines to emit and still owes the editor a report, so both writers have something to
     * write. The unresolvable {@code @reference} key is the store's refusal; the snake_case SDL
     * field name is a lint finding beside it.
     */
    @Test
    void regeneratePass_publishesTheRoundsFactsAndReplaysThemToEveryOpenFile(@TempDir Path basedir)
            throws Exception {
        Path schema = basedir.resolve("schema.graphqls");
        Files.writeString(schema, """
            type Film @table(name: "film") {
              languageName: String @reference(path: [{key: "no_such_fk"}])
              original_language_id: Int
            }
            type Query { film: Film }
            """);
        String uri = schema.toUri().toString();

        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.sessionStore = store;
            mojo.reportFacts = FactWriters.reportFacts(store.dsl(), "DevMojoTest", basedir);

            var workspace = new Workspace();
            workspace.didOpen(uri, 1, Files.readString(schema));
            workspace.drainRecalculate();

            mojo.regeneratePass(jooqContextFor(basedir, schema), workspace);

            var d = no.sikt.graphitron.model.Tables.DIAGNOSTIC;
            assertThat(store.dsl().fetchCount(d, d.COORDINATE.eq("Film.languageName")))
                .as("the store's refusal reaches the diagnostic relation the language server reads, once")
                .isOne();
            assertThat(store.dsl().fetchCount(no.sikt.graphitron.model.Tables.REJECTION_VALIDATION_ERROR))
                .as("the walk never ran, so it adds no account of the same fault")
                .isZero();
            assertThat(store.dsl().fetchCount(no.sikt.graphitron.model.Tables.LINT_FINDING))
                .as("and so does its post-suppression warning list")
                .isPositive();
            assertThat(workspace.drainRecalculate())
                .as("every open file is re-asked, so the squiggles come from this round")
                .contains(uri);
            assertThat(log.errors)
                .as("one message for the round, the grouped tree rather than a line per error")
                .anySatisfy(line -> assertThat(line).contains("regenerate failed validation"));
        }
    }

    /**
     * A round that fails before it can report withholds the last round's findings rather than
     * leaving them on lines the edit has moved, and its progress row says the report is withheld.
     */
    @Test
    void regeneratePass_aFailedRoundWithholdsTheLastReport(@TempDir Path basedir) throws Exception {
        Path schema = basedir.resolve("schema.graphqls");
        Files.writeString(schema, """
            type Film @table(name: "film") {
              languageName: String @reference(path: [{key: "no_such_fk"}])
              original_language_id: Int
            }
            type Query { film: Film }
            """);

        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.sessionStore = store;
            mojo.reportFacts = FactWriters.reportFacts(store.dsl(), "DevMojoTest", basedir);
            var workspace = new Workspace();

            mojo.regeneratePass(jooqContextFor(basedir, schema), workspace);
            assertThat(store.dsl().fetchCount(no.sikt.graphitron.model.Tables.LINT_FINDING))
                .as("the first round reports").isPositive();

            Files.writeString(schema, "type Film { title: String\n");
            mojo.regeneratePass(jooqContextFor(basedir, schema), workspace);

            // The report's findings: the ones the capture decides stand with the last reading it
            // completed, as its entry defects do.
            var lint = no.sikt.graphitron.model.Tables.LINT_FINDING;
            assertThat(store.dsl().fetchCount(lint, lint.KIND.eq("REPORTED"))
                    + store.dsl().fetchCount(no.sikt.graphitron.model.Tables.REJECTION_VALIDATION_ERROR))
                .as("the last round's findings are not left on the edited file's lines")
                .isZero();
            var p = no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
            var row = store.dsl().selectFrom(p).where(p.GATHERER_NAME.eq("report")).fetchOne();
            assertThat(row).isNotNull();
            assertThat(row.getFinished())
                .as("started and not completed, which is how a reader tells withheld from clean")
                .isFalse();
            assertThat(row.getLastCompleted()).as("when a report last stood").isNotNull();
            assertThat(log.infos)
                .as("the round that did not parse captured nothing, so it repeats no times")
                .filteredOn(line -> line.contains("slowest statements"))
                .hasSize(1);
        }
    }

    /**
     * The half of this item a developer actually sees. A round used to announce that it happened
     * and nothing else, which is enough while the guess about why is right and useless exactly when
     * it is wrong: an editor writing a stray file, or another terminal's build, produces a round
     * that looks like it came from the save just made.
     */
    @Test
    void regeneratePass_namesTheFileTheRoundWasToldAbout(@TempDir Path basedir) throws Exception {
        Path schema = basedir.resolve("schema.graphqls");
        Files.writeString(schema, """
            type Film @table(name: "film") { title: String }
            type Query { film: Film }
            """);

        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.sessionStore = store;
            mojo.reportFacts = FactWriters.reportFacts(store.dsl(), "DevMojoTest", basedir);
            mojo.recentChanges = new RecentChanges(basedir);
            mojo.recentChanges.record("sdl", schema);

            mojo.regeneratePass(jooqContextFor(basedir, schema), new Workspace());

            assertThat(log.infos)
                .as("the round names what it was told, beside the banner it already prints")
                .anySatisfy(line -> assertThat(line)
                    .contains("told about").contains("schema.graphqls"));
            assertThat(mojo.recentChanges.drain("sdl"))
                .as("and the round after it does not repeat what this one said")
                .isEmpty();
        }
    }

    @Test
    void compileOptOut_leavesTheCompilerUnbuiltAndTouchesNoOutputDir(@TempDir Path basedir) {
        // -Dgraphitron.dev.compile=false is the generate-only fall-back: the driver is never built and
        // the graphitron-exclusive output dir is never created. No fail-fast, nothing to corrupt.
        var mojo = new DevMojo();
        var project = new MavenProject();
        project.setFile(basedir.resolve("pom.xml").toFile());
        mojo.project = project;
        mojo.compile = false;
        mojo.setLog(new CapturingLog());

        mojo.maybeStartIncrementalCompiler();

        assertThat(mojo.incrementalCompiler)
            .as("compile opt-out: no incremental compile driver is built")
            .isNull();
        assertThat(Files.exists(basedir.resolve("target/graphitron-classes")))
            .as("compile opt-out: the exclusive output dir is never created")
            .isFalse();
    }

    @Test
    void reportCompile_failure_rendersTheConsoleBlock() {
        // The console channel: a labelled generated-code block naming the offending file. The other
        // channel is the fact store, covered below; there is no in-memory one any more.
        var diagnostic = new CompileDiagnostic(
            "gen/pkg/FilmFetchers.java", 12, 7, "ERROR", "compiler.err.cant.resolve", "cannot find symbol");
        var outcome = new CompileOutcome(
            new CompileRound(false, List.of(diagnostic)), Set.of("gen.pkg.FilmFetchers"));
        var log = new CapturingLog();
        var mojo = new DevMojo();
        mojo.setLog(log);

        mojo.reportCompile(outcome, "recompile");

        assertThat(log.errors)
            .as("console: a labelled generated-code compile block naming the offending file")
            .anySatisfy(line -> assertThat(line)
                .contains("generated-code compilation failed")
                .contains("gen/pkg/FilmFetchers.java")
                .contains("cannot find symbol"));
    }

    @Test
    void reportCompile_success_logsNoError() {
        var outcome = new CompileOutcome(
            new CompileRound(true, List.of()), Set.of("gen.pkg.A", "gen.pkg.B"));
        var log = new CapturingLog();
        var mojo = new DevMojo();
        mojo.setLog(log);

        mojo.reportCompile(outcome, "recompile");

        assertThat(log.errors)
            .as("a clean round logs no error")
            .isEmpty();
    }

    @Test
    void reportCompile_writesTheRoundThroughTheSessionStoreHandle(@TempDir Path basedir) {
        // The other sink: a reported round lands in the fact store's javac_diagnostic relation,
        // readable on the same handle afterwards; that is the delivery guarantee stated rather
        // than assumed (the writer and the store-side readers share the session's live handle).
        // The clean round that follows is where "a prior failure is cleared" lives now that every
        // reader of a compile round reads this relation.
        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            mojo.setLog(new CapturingLog());
            mojo.compileFacts = FactWriters.compileFacts(store.dsl(), "dev-session", basedir);
            var diagnostic = new CompileDiagnostic(
                "file:///gen/pkg/FilmFetchers.java", 12, 7, "ERROR", "compiler.err.cant.resolve",
                "cannot find symbol");
            var outcome = new CompileOutcome(
                new CompileRound(false, List.of(diagnostic)), Set.of("gen.pkg.FilmFetchers"));

            mojo.reportCompile(outcome, "recompile");

            var rows = store.dsl().selectFrom(no.sikt.graphitron.model.Tables.JAVAC_DIAGNOSTIC).fetch();
            assertThat(rows).hasSize(1);
            assertThat(rows.getFirst().getGraphName()).isEqualTo("dev-session");
            assertThat(rows.getFirst().getFile()).isEqualTo("file:///gen/pkg/FilmFetchers.java");
            assertThat(rows.getFirst().getCode()).isEqualTo("compiler.err.cant.resolve");

            mojo.reportCompile(
                new CompileOutcome(new CompileRound(true, List.of()), Set.of("gen.pkg.FilmFetchers")),
                "recompile");

            assertThat(store.dsl().fetchCount(no.sikt.graphitron.model.Tables.JAVAC_DIAGNOSTIC))
                .as("a clean round clears the prior failure, so no reader shows a stale error")
                .isZero();
        }
    }

    // ---- <devDatabase> reconciliation (env wins over pom; degrade vs fail-loud) ----

    @Test
    void devDatabase_absent_disablesTheExecuteToolQuietly() throws Exception {
        var mojo = new DevMojo();
        mojo.environment = Map.of();
        assertThat(mojo.resolveDevDatabase()).isNull();
    }

    @Test
    void devDatabase_fromPom_resolvesAllFields() throws Exception {
        var mojo = new DevMojo();
        mojo.environment = Map.of();
        mojo.devDatabase = binding("jdbc:postgresql://localhost/dev", "dev", "secret", "postgres",
            "{\"sub\":\"u\"}", true);

        var resolved = mojo.resolveDevDatabase();
        assertThat(resolved.db().url()).isEqualTo("jdbc:postgresql://localhost/dev");
        assertThat(resolved.db().user()).isEqualTo("dev");
        assertThat(resolved.db().password()).isEqualTo("secret");
        // The dialect normalizes to the enumerated upper-case form.
        assertThat(resolved.db().dialect()).isEqualTo("POSTGRES");
        assertThat(resolved.db().claims()).isEqualTo("{\"sub\":\"u\"}");
        assertThat(resolved.allowClaimsOverride()).isTrue();
    }

    @Test
    void devDatabase_envOverridesPomOnEveryField() throws Exception {
        var mojo = new DevMojo();
        mojo.devDatabase = binding("jdbc:pom:url", "pom-user", "pom-pass", "POSTGRES", "pom-claims", true);
        mojo.environment = Map.of(
            "GRAPHITRON_DEV_DB_URL", "jdbc:env:url",
            "GRAPHITRON_DEV_DB_USER", "env-user",
            "GRAPHITRON_DEV_DB_PASSWORD", "env-pass",
            "GRAPHITRON_DEV_DB_DIALECT", "ORACLE",
            "GRAPHITRON_DEV_CLAIMS", "env-claims",
            "GRAPHITRON_DEV_DB_ALLOW_CLAIMS_OVERRIDE", "false");

        var resolved = mojo.resolveDevDatabase();
        assertThat(resolved.db().url()).isEqualTo("jdbc:env:url");
        assertThat(resolved.db().user()).isEqualTo("env-user");
        assertThat(resolved.db().password()).isEqualTo("env-pass");
        assertThat(resolved.db().dialect()).isEqualTo("ORACLE");
        assertThat(resolved.db().claims()).isEqualTo("env-claims");
        assertThat(resolved.allowClaimsOverride()).isFalse();
    }

    @Test
    void devDatabase_envAloneIsEnough_noPomBlockNeeded() throws Exception {
        var mojo = new DevMojo();
        mojo.environment = Map.of(
            "GRAPHITRON_DEV_DB_URL", "jdbc:env:url",
            "GRAPHITRON_DEV_DB_DIALECT", "POSTGRES");

        var resolved = mojo.resolveDevDatabase();
        assertThat(resolved.db().url()).isEqualTo("jdbc:env:url");
        assertThat(resolved.allowClaimsOverride()).isFalse();
    }

    @Test
    void devDatabase_urlWithoutDialect_failsLoud_neverDefaulted() {
        // A half-configured dev database is a config bug, not a degrade case; and the dialect is
        // explicit and enumerated by design (graphitron is multi-dialect, Sikt runs Oracle).
        var mojo = new DevMojo();
        mojo.environment = Map.of("GRAPHITRON_DEV_DB_URL", "jdbc:env:url");
        assertThatThrownBy(mojo::resolveDevDatabase)
            .isInstanceOf(MojoExecutionException.class)
            .hasMessageContaining("dialect")
            .hasMessageContaining("never defaulted");
    }

    @Test
    void devDatabase_unsupportedDialect_failsLoudNamingTheSupportedSet() {
        var mojo = new DevMojo();
        mojo.environment = Map.of();
        mojo.devDatabase = binding("jdbc:pom:url", null, null, "MYSQL", null, null);
        assertThatThrownBy(mojo::resolveDevDatabase)
            .isInstanceOf(MojoExecutionException.class)
            .hasMessageContaining("MYSQL")
            .hasMessageContaining("POSTGRES and ORACLE");
    }

    // ---- <storeConsole> reconciliation and the two log lines ----

    /**
     * The port the pinned-port case binds, and it is below the operating system's ephemeral range on
     * purpose. A port reserved by opening and closing a socket goes straight back to the range every
     * other listener in a parallel build is drawing from, and the second or two before the console
     * binds it is enough for something else to take it; a port the operating system never hands out
     * cannot be taken that way. Distinct from the ones graphitron-model's own console cases pin,
     * those forks running beside this one.
     */
    private static final int PINNED_CONSOLE_PORT = 18481;

    /**
     * The disabled path is the default, so its log line is as much a shipped surface as the enabled
     * one: a developer who never reads the manual gets from "I wish I could see the rows" to a psql
     * prompt on what the session told them. The command it names is the one the MCP tool hands an
     * agent, from the same constant.
     */
    @Test
    void storeConsole_absent_bindsNoPortAndSaysHowToStartOne() throws Exception {
        var mojo = new DevMojo();
        var log = new CapturingLog();
        mojo.setLog(log);
        mojo.environment = Map.of();

        assertThat(mojo.resolveStoreConsole()).isNull();
        assertThat(mojo.startStoreConsole()).isNull();
        assertThat(log.infos)
            .anySatisfy(line -> assertThat(line).contains("no fact-store console"))
            .anySatisfy(line -> assertThat(line).contains("psql"))
            .anySatisfy(line -> assertThat(line).endsWith(GraphitronMcpServer.ENABLE_STORE_CONSOLE));
        assertThat(DevMojo.coordinatesOf(null))
            .as("and the MCP server is handed no coordinates, which is what its disabled arm means")
            .isNull();
    }

    @Test
    void storeConsole_enabledWithNoPort_opensOnAnEphemeralPortAndLogsTheWholeCommand() throws Exception {
        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.environment = Map.of("GRAPHITRON_DEV_STORE_CONSOLE", "true");
            mojo.sessionStore = store;

            assertThat(mojo.resolveStoreConsole())
                .as("an unset port means ephemeral, the encouraged shape")
                .isZero();
            var console = mojo.startStoreConsole();
            try {
                assertThat(console).isNotNull();
                assertThat(console.port()).as("the bound port, never the 0 asked for").isPositive();
                // Exactly the handle's own string: with an ephemeral port the log is the only place
                // that number exists, so a line reassembled at the log site could be wrong and pass.
                assertThat(log.infos)
                    .contains("graphitron:dev:   " + console.connectCommand());
                assertThat(DevMojo.coordinatesOf(console))
                    .isEqualTo(console.coordinates());
            } finally {
                if (console != null) {
                    console.close();
                }
            }
        }
    }

    @Test
    void storeConsole_pinnedPort_bindsExactlyThatPortAndTheCommandNamesIt() throws Exception {
        int pinned = PINNED_CONSOLE_PORT;
        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.environment = Map.of();
            var binding = new StoreConsoleBinding();
            binding.enabled = true;
            binding.port = pinned;
            mojo.storeConsole = binding;
            mojo.sessionStore = store;

            assertThat(mojo.resolveStoreConsole()).isEqualTo(pinned);
            var console = mojo.startStoreConsole();
            try {
                assertThat(console).isNotNull();
                assertThat(console.port()).isEqualTo(pinned);
                assertThat(log.infos).anySatisfy(line ->
                    assertThat(line).contains("-p " + pinned));
            } finally {
                if (console != null) {
                    console.close();
                }
            }
        }
    }

    @Test
    void storeConsole_envOverridesThePomOnBothFields() throws Exception {
        var mojo = new DevMojo();
        var binding = new StoreConsoleBinding();
        binding.enabled = true;
        binding.port = 54321;
        mojo.storeConsole = binding;
        mojo.environment = Map.of("GRAPHITRON_DEV_STORE_CONSOLE_PORT", "12345");
        assertThat(mojo.resolveStoreConsole()).isEqualTo(12345);

        mojo.environment = Map.of("GRAPHITRON_DEV_STORE_CONSOLE", "false");
        assertThat(mojo.resolveStoreConsole())
            .as("the env wins per field, including the field that turns it off")
            .isNull();
    }

    @Test
    void storeConsole_unparseablePort_failsLoudRatherThanFallingBackToEphemeral() {
        // A value the developer typed and this goal quietly ignored is worse than a stop: they would
        // read the ephemeral port off the log and conclude the pin works.
        var mojo = new DevMojo();
        mojo.environment = Map.of(
            "GRAPHITRON_DEV_STORE_CONSOLE", "true",
            "GRAPHITRON_DEV_STORE_CONSOLE_PORT", "eight-thousand");
        assertThatThrownBy(mojo::resolveStoreConsole)
            .isInstanceOf(MojoExecutionException.class)
            .hasMessageContaining("eight-thousand")
            .hasMessageContaining("ephemeral");
    }

    /**
     * A console that will not open costs the developer a debug tool and never the session, which is
     * the store's own posture that trouble in a convenience is warned about and continued past.
     * Driven by pointing the goal at a port something else holds.
     */
    @Test
    void storeConsole_thatCannotOpen_warnsWithTheReasonAndTheSessionContinues() throws Exception {
        try (var store = FactStores.inMemory();
             var taken = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.environment = Map.of(
                "GRAPHITRON_DEV_STORE_CONSOLE", "true",
                "GRAPHITRON_DEV_STORE_CONSOLE_PORT", Integer.toString(taken.getLocalPort()));
            mojo.sessionStore = store;

            assertThat(mojo.startStoreConsole())
                .as("no console, and no exception out of the goal")
                .isNull();
            assertThat(log.warnings)
                .anySatisfy(line -> assertThat(line).contains("no fact-store console"))
                .anySatisfy(line -> assertThat(line).contains("h2.bindAddress"));
        }
    }

    /**
     * The console is a listener and a live handle, so the session has to give both back. Asserted as
     * "the port is free and the store is closed afterwards", which is what a leak actually looks
     * like: a console never closed keeps a port bound for the rest of the JVM.
     *
     * <p>That the console goes <em>before</em> the store, its link connection pointing there, is
     * stated at the teardown site rather than pinned here: with the store closed first the console's
     * own shutdown still succeeds, so the ordering leaves no observable trace to assert on.
     *
     * <p>Release is read off H2's own server state rather than by probing the port for silence: a
     * port nobody holds belongs to nobody, so in a parallel build something else listening there a
     * moment later would read as a leak.
     */
    @Test
    void cleanup_releasesTheConsoleAlongWithTheStore() throws Exception {
        var store = FactStores.inMemory();
        var mojo = new DevMojo();
        mojo.setLog(new CapturingLog());
        mojo.environment = Map.of("GRAPHITRON_DEV_STORE_CONSOLE", "true");
        mojo.sessionStore = store;
        mojo.storeConsoleHandle = mojo.startStoreConsole();
        assertThat(mojo.storeConsoleHandle).isNotNull();
        assertThat(mojo.storeConsoleHandle.running()).isTrue();

        mojo.cleanup();

        assertThat(mojo.storeConsoleHandle.running())
            .as("the console's listener is gone once the session tears down")
            .isFalse();
        assertThat(store.connection().isClosed())
            .as("and so is the store the console read through")
            .isTrue();
    }

    private static DevDatabaseBinding binding(String url, String user, String password,
            String dialect, String claims, Boolean allowClaimsOverride) {
        var binding = new DevDatabaseBinding();
        binding.url = url;
        binding.user = user;
        binding.password = password;
        binding.dialect = dialect;
        binding.claims = claims;
        binding.allowClaimsOverride = allowClaimsOverride;
        return binding;
    }

    /**
     * Rounds over the session's store take turns. Each corpus's watcher runs its round on a thread
     * of its own, and every round writes through the store's one connection, so a classpath round
     * and a save's round left to overlap share one transaction: the classpath round's class-file
     * sweep deleted the nested {@code $...Path} classes the save's round had just admitted, and the
     * save's round failed on their read slots, round after round while saves and builds kept
     * overlapping. Here the classpath round is held open and a save's round fired beside it.
     */
    @Test
    void roundsOverTheSessionStoreTakeTurns(@TempDir Path basedir) throws Exception {
        Path schema = basedir.resolve("schema.graphqls");
        Files.writeString(schema, """
            type Film @table(name: "film") { title: String }
            type Query { film: Film }
            """);
        // The copy is what both rounds read classes from; the catalog itself is read from the entry
        // the loader finds its DefaultCatalog in, the test classpath's own, so that entry is named too.
        var ctx = jooqContextFor(basedir, schema).withClasspathRoots(List.of(
            no.sikt.graphitron.model.config.ClasspathEntry.project(catalogClasses(basedir.resolve("classes"))),
            no.sikt.graphitron.model.config.ClasspathEntry.project(catalogLocation())));

        try (var store = FactStores.inMemory()) {
            var mojo = new DevMojo();
            var log = new CapturingLog();
            mojo.setLog(log);
            mojo.sessionStore = store;
            mojo.reportFacts = FactWriters.reportFacts(store.dsl(), "DevMojoTest", basedir);
            var classpathHeld = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var regenerateStarted = new CountDownLatch(1);
            mojo.roundStarted = name -> {
                if (name.equals("classpath")) {
                    classpathHeld.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                } else if (name.equals("regenerate")) {
                    regenerateStarted.countDown();
                }
            };

            var classpath = new Thread(() -> mojo.classpathPass(ctx, new Workspace()), "classpath-round");
            classpath.start();
            assertThat(classpathHeld.await(30, TimeUnit.SECONDS)).as("the classpath round started").isTrue();
            var regenerate = new Thread(() -> mojo.regeneratePass(ctx, new Workspace()), "regenerate-round");
            regenerate.start();
            assertThat(regenerateStarted.await(1, TimeUnit.SECONDS))
                .as("a save's round waits while the classpath round holds the store")
                .isFalse();
            release.countDown();
            classpath.join(TimeUnit.MINUTES.toMillis(2));
            regenerate.join(TimeUnit.MINUTES.toMillis(2));

            assertThat(regenerateStarted.getCount()).as("and runs once it is done").isZero();
            assertThat(log.errors).as("neither round failed").isEmpty();
            assertThat(log.warnings).as("neither round failed").noneMatch(line -> line.contains("failed"));
            var c = no.sikt.graphitron.model.Tables.CODE_CLASS;
            assertThat(store.dsl().fetchExists(c, c.CLASS_NAME.endsWith("$FilmPath")))
                .as("the nested path class both rounds read is held after them")
                .isTrue();
        }
    }

    /**
     * The test catalog's class files copied under {@code target}: a classpath entry of jOOQ
     * classes, nested {@code $...Path} classes among them, without the rest of the jar they ship in.
     */
    private static Path catalogClasses(Path target) throws Exception {
        var location = catalogLocation();
        var catalog = "no/sikt/graphitron/rewrite/test/jooq";
        if (Files.isDirectory(location)) {
            copyTree(location.resolve(catalog), target.resolve(catalog));
        } else {
            try (var jar = FileSystems.newFileSystem(location)) {
                copyTree(jar.getPath(catalog), target.resolve(catalog));
            }
        }
        return target;
    }

    /** The classpath entry the test catalog ships in: its jar, or its classes directory. */
    private static Path catalogLocation() throws Exception {
        return Path.of(no.sikt.graphitron.rewrite.test.jooq.DefaultCatalog.class
            .getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static void copyTree(Path from, Path to) throws java.io.IOException {
        try (var paths = Files.walk(from)) {
            for (var path : paths.toList()) {
                var copy = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(copy);
                } else {
                    Files.copy(path, copy);
                }
            }
        }
    }

    /**
     * A context for a round that has to classify: unlike {@link #contextFor} it names the generated
     * jOOQ model the graphitron test-jar carries, so {@code @table} resolves and the round reaches
     * the validator rather than dying at the catalog.
     */
    private static RunContext jooqContextFor(Path basedir, Path schemaFile) {
        return new RunContext(
            List.of(SchemaInput.file(schemaFile)),
            basedir, "DevMojoTest",
            basedir.resolve("target/generated"),
            "com.example.generated",
            "no.sikt.graphitron.rewrite.test.jooq");
    }

    private static RunContext contextFor(Path basedir, Path schemaFile) {
        // Both failure modes occur during schema load, before any jOOQ catalog work,
        // so the jooq package / output directory values are never exercised. The pass captures
        // into the session store the test injects, so the context names no home.
        return new RunContext(
            List.of(SchemaInput.file(schemaFile)),
            basedir, "DevMojoTest",
            basedir.resolve("target/generated"),
            "com.example.generated",
            "com.example.jooq");
    }

    /** Maven {@link org.apache.maven.plugin.logging.Log} that records error calls instead of printing. */
    private static final class CapturingLog extends SystemStreamLog {
        final List<String> errors = new ArrayList<>();
        final List<Throwable> errorThrowables = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final List<String> infos = new ArrayList<>();

        @Override
        public void warn(CharSequence content) {
            warnings.add(String.valueOf(content));
        }

        @Override
        public void info(CharSequence content) {
            infos.add(String.valueOf(content));
        }

        @Override
        public void error(CharSequence content) {
            errors.add(String.valueOf(content));
        }

        @Override
        public void error(CharSequence content, Throwable error) {
            errors.add(String.valueOf(content));
            errorThrowables.add(error);
        }
    }

    private static DevMojo mojoFor(Path basedir, int port, int mcpPort) throws Exception {
        // Need a schema input on disk so buildContext() doesn't trip
        // before the bind path runs.
        Files.createDirectories(basedir.resolve("schema"));
        Files.writeString(basedir.resolve("schema/example.graphqls"), "type Query { x: Int }\n");

        var mojo = new DevMojo();
        var project = new MavenProject();
        project.setFile(basedir.resolve("pom.xml").toFile());
        mojo.project = project;
        mojo.outputPackage = "com.example.generated";
        mojo.jooqPackage = "com.example.jooq";
        mojo.outputDirectory = basedir.resolve("target/generated-sources/graphitron").toString();
        var binding = new SchemaInputBinding();
        binding.pattern = "schema/example.graphqls";
        mojo.schemaInputs = List.of(binding);
        mojo.port = port;
        mojo.mcpPort = mcpPort;
        mojo.debounceMs = 100;
        mojo.skipInitial = true; // we don't have a real catalog for buildContext to chew on
        // Never load the real BgeEmbedder ONNX model in the fast suite (it SIGSEGVs the surefire
        // fork). Default to structured-only warms; a test that needs to observe the warm unwind
        // overrides these with fakes it can assert against.
        mojo.embedderWarmFactory = () -> null;
        mojo.docsWarmFactory = () -> null;
        return mojo;
    }

    // ---------------------------------------------------------------- where this session's store goes

    /**
     * The override is the whole of what the store move left configurable, and until this case it
     * was unpinned: deleting it would put a session's store under the build directory, where the
     * next {@code mvn clean} deletes it and the language server and query tools this session exists
     * to serve go cold between builds. The base class's own resolver is pinned beside it, so the two
     * halves of that distinction are asserted against each other rather than one at a time.
     *
     * <p>The pinned home this module's surefire sets has to come off for the duration, that pin
     * existing precisely so a test run does not resolve the developer's real cache; here the cache
     * branch is the subject, and a {@code @TempDir} workspace gives it a segment of its own that no
     * other run can be holding.
     */
    @Test
    void resolveStoreDirectory_isTheUserCacheAndNotTheBuildDirectory(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("leaf"));
        Path leaf = Files.createDirectories(root.resolve("leaf"));
        var session = new DevMojo();
        session.project = projectAt(leaf);
        var build = new CaptureMojo();
        build.project = projectAt(leaf);
        build.session = AbstractRewriteMojoTest.singleProjectSession(build.project);

        Path buildHome = build.resolveStoreDirectory(leaf);
        Path sessionHome = withoutPinnedHome(() -> session.resolveStoreDirectory(leaf));

        assertThat(buildHome)
            .as("capture leaves its store behind, so it goes where its other output goes")
            .isEqualTo(leaf.resolve("target").resolve("graphitron-model"));
        assertThat(sessionHome)
            .as("a session's store is shared with its readers, so it outlives a clean")
            .isNotEqualTo(buildHome)
            .doesNotExist();
        assertThat(sessionHome.startsWith(root))
            .as("and lives outside the workspace entirely, being reachable from a sibling too")
            .isFalse();
        assertThat(sessionHome.getParent().getParent().getFileName())
            .as("under the per-user cache convention this class documents")
            .hasToString("graphitron");
    }

    /**
     * The other half of where a store goes: {@code generate} and {@code validate} keep none, and
     * the {@code null} they resolve is the value {@code GraphitronStore.captured} reads to hand
     * them a private in-memory store. Overriding either with a home would put a file under
     * {@code target/} that nothing reads after the run and a CI build pays to write every time.
     */
    @Test
    void resolveStoreDirectory_isNoHomeForGenerateAndValidate(@TempDir Path leaf) {
        var generate = new GenerateMojo();
        generate.project = projectAt(leaf);
        var validate = new ValidateMojo();
        validate.project = projectAt(leaf);

        assertThat(generate.resolveStoreDirectory(leaf))
            .as("generate holds its store in memory for the length of the run")
            .isNull();
        assertThat(validate.resolveStoreDirectory(leaf))
            .as("and so does validate")
            .isNull();
    }

    /**
     * The segment is what keeps two checkouts of one repository from thrashing each other's
     * partitions through equal artifactIds, so it has to be a function of the workspace and not of
     * the module the build happened to start in.
     */
    @Test
    void resolveStoreDirectory_isOneHomePerWorkspaceRatherThanPerModule(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("one", "two"));
        Path one = Files.createDirectories(root.resolve("one"));
        Path two = Files.createDirectories(root.resolve("two"));
        var mojo = new DevMojo();
        mojo.project = projectAt(one);

        assertThat(withoutPinnedHome(() -> mojo.resolveStoreDirectory(one)))
            .as("two modules of one workspace answer from one store, which is what makes them "
                + "composable at all")
            .isEqualTo(withoutPinnedHome(() -> mojo.resolveStoreDirectory(two)));
    }

    /** A pinned home is taken verbatim, which is the hermetic-CI and no-$HOME escape hatch. */
    @Test
    void resolveStoreDirectory_takesAPinnedHomeVerbatim(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("leaf"));
        Path leaf = Files.createDirectories(root.resolve("leaf"));
        var mojo = new DevMojo();
        mojo.project = projectAt(leaf);

        mojo.storeDirectory = root.resolve("pinned").toString();
        assertThat(mojo.resolveStoreDirectory(leaf)).isEqualTo(root.resolve("pinned"));

        mojo.storeDirectory = "relative/home";
        assertThat(mojo.resolveStoreDirectory(leaf))
            .as("a relative pin resolves against the module, which is where a consumer wrote it")
            .isEqualTo(leaf.resolve("relative/home"));

        mojo.storeDirectory = "   ";
        assertThat(mojo.resolveStoreDirectory(leaf))
            .as("a blank pin is not a pin; it falls back rather than resolving the empty path")
            .isEqualTo(mojo.resolveStoreDirectory(leaf))
            .isNotEqualTo(leaf.resolve(""));
    }


    @Test
    void workspaceRoot_resolvesToTheOutermostAggregator(@TempDir Path root) throws Exception {
        // A nested aggregator tree: the workspace is the OUTERMOST root, not the intermediate
        // aggregator, because two subgraph modules under different intermediate aggregators of
        // one checkout have to land in one store to be composable at all.
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("group"));
        Path group = Files.createDirectories(root.resolve("group"));
        Files.writeString(group.resolve("pom.xml"), aggregatorPom("leaf"));
        Path leaf = Files.createDirectories(group.resolve("leaf"));

        assertThat(DevMojo.workspaceRoot(leaf))
            .isEqualTo(root.toAbsolutePath().normalize());
    }

    @Test
    void workspaceRoot_isTheSameFromTheRootAndFromALeafModule(@TempDir Path root) throws Exception {
        // The property the whole segment rests on: building one module from inside its own
        // directory and building it from the reactor root must resolve one workspace, or the
        // sub-module build boots cold against a store one directory away.
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("group"));
        Path group = Files.createDirectories(root.resolve("group"));
        Files.writeString(group.resolve("pom.xml"), aggregatorPom("leaf"));
        Path leaf = Files.createDirectories(group.resolve("leaf"));

        assertThat(DevMojo.workspaceRoot(leaf))
            .isEqualTo(DevMojo.workspaceRoot(root))
            .isEqualTo(DevMojo.workspaceRoot(group));
    }

    @Test
    void workspaceRoot_isTheModuleItselfWhenNoAncestorListsIt(@TempDir Path root) throws Exception {
        // No aggregator on disk means the module genuinely is its own workspace: the fallback
        // fires on a property of the tree, not on how Maven happened to resolve a parent.
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("someone-else"));
        Files.createDirectories(root.resolve("someone-else"));
        Path standalone = Files.createDirectories(root.resolve("standalone"));

        assertThat(DevMojo.workspaceRoot(standalone))
            .isEqualTo(standalone.toAbsolutePath().normalize());
    }

    /**
     * Runs {@code resolution} with this module's surefire-pinned store home out of the way, so the
     * cache branch is what answers. Restored afterwards, the pin being what keeps every other case
     * in this class off the developer's real cache.
     */
    private static Path withoutPinnedHome(java.util.function.Supplier<Path> resolution) {
        String pinned = System.getProperty("graphitron.store.directory");
        if (pinned != null) {
            System.clearProperty("graphitron.store.directory");
        }
        try {
            return resolution.get();
        } finally {
            if (pinned != null) {
                System.setProperty("graphitron.store.directory", pinned);
            }
        }
    }

    /** A hand-built project rooted at {@code basedir}, which is what the resolvers read. */
    private static MavenProject projectAt(Path basedir) {
        var project = new MavenProject();
        project.setFile(basedir.resolve("pom.xml").toFile());
        return project;
    }

    /** The aggregator poms the workspace walk reads; identical to the sibling scan's fixture. */
    private static String aggregatorPom(String... modules) {
        var sb = new StringBuilder("<project><modelVersion>4.0.0</modelVersion>"
            + "<groupId>test</groupId><artifactId>aggregator</artifactId><version>1.0</version>"
            + "<packaging>pom</packaging><modules>");
        for (String m : modules) {
            sb.append("<module>").append(m).append("</module>");
        }
        return sb.append("</modules></project>").toString();
    }
}
