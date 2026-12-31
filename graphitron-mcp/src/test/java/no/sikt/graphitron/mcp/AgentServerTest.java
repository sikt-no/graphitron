package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.mcp.CaptureTool.Outcome;
import no.sikt.graphitron.model.boot.StoreUse;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.test.SeededStore.seedGraph;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tools of the server an agent starts for itself, called as it calls them: which graph a call
 * is about, what a capture answers, and what the others answer while one runs.
 *
 * <p>Maven is stood in for by a capturer that opens the store's file as Maven's process would, which
 * is refused unless the server has let go of it, and enters a graph. What a real capture writes is
 * the plugin's subject, and the two are put together over standard input and output in
 * {@code graphitron-maven-plugin}'s {@code AgentServerIT}.
 */
class AgentServerTest {

    @TempDir
    Path tmp;

    private ServedStore store;

    @BeforeEach
    void open() {
        store = new ServedStore(tmp.resolve("store"));
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void aCallIsAboutTheGraphItNamesOrTheOnlyOneThereIs() throws IOException {
        assertThat(error("schema", Map.of())).contains("nothing has been captured yet").contains("capture");
        assertThat(fields("graphs", Map.of())).containsEntry("graphs", List.of());

        assertThat(fields("capture", Map.of("project", project("a"))))
            .containsEntry("graph", "a")
            .containsEntry("directory", project("a"))
            .containsEntry("errors", 0).containsEntry("warnings", 0).containsEntry("staleModules", 0);
        for (String tool : List.of("schema", "status", "catalog.tables", "diagnostics", "diagnostics.aggregate")) {
            var answer = call(tool, Map.of());
            assertThat(answer.isError()).as(tool).isNotEqualTo(true);
            assertThat(structured(answer)).as("%s, the graph left out", tool).containsEntry("graph", "a");
            assertThat(text(answer)).startsWith("Graph a.");
        }

        capture("b");
        assertThat(error("schema", Map.of())).contains("a, b");
        assertThat(fields("schema", Map.of("graph", "b"))).containsEntry("graph", "b");
        assertThat(fields("code", Map.of("graph", "a", "kind", "service"))).containsEntry("graph", "a");
        assertThat(error("schema", Map.of("graph", "c"))).contains("no graph named 'c'").contains("a, b");
        assertThat(fields("store.query", Map.of("sql", "SELECT graph_name FROM store_graph ORDER BY 1")))
            .as("SQL asks across them").containsEntry("rows", List.of(List.of("a"), List.of("b")));
    }

    @Test
    void graphsSaysWhereEachCameFromAndHowItsCaptureStands() throws IOException {
        capture("a");
        tools((pom, execution, home) -> {
            try (var written = FactStores.fileBacked(home, StoreUse.CAPTURE_IN_TURN)) {
                enter(written.dsl(), "b", pom.getParent());
                Progress.started(written.dsl(), "b", Progress.CAPTURE);
                Progress.failed(written.dsl(), "b", "jooq", new IllegalStateException("no catalog"));
            }
            return new Outcome.Failed(List.of("no catalog"));
        }).call("capture", Map.of("project", project("b")));

        @SuppressWarnings("unchecked")
        var graphs = (List<Map<String, Object>>) fields("graphs", Map.of()).get("graphs");
        assertThat(graphs).extracting(graph -> graph.get("graph")).containsExactly("a", "b");
        assertThat(graphs).extracting(graph -> graph.get("directory")).containsExactly(project("a"), project("b"));
        assertThat(graphs).extracting(graph -> graph.get("capture")).containsExactly("finished", "failed");
        assertThat(graphs.getLast()).containsEntry("stoppedAt", "jooq");
        assertThat(graphs.getLast().get("failure")).asString().contains("no catalog");
        assertThat(fields("store.query", Map.of("sql", "SELECT 1"))).containsEntry("unfinishedGraphs", List.of("b"));

        tools((pom, execution, home) -> {
            try (var written = FactStores.fileBacked(home, StoreUse.CAPTURE_IN_TURN)) {
                Progress.started(written.dsl(), "a", Progress.CAPTURE);
            }
            return new Outcome.Failed(List.of("the process ended"));
        }).call("capture", Map.of("project", project("a")));
        @SuppressWarnings("unchecked")
        var after = (List<Map<String, Object>>) fields("graphs", Map.of()).get("graphs");
        assertThat(after.getFirst()).containsEntry("capture", "interrupted").containsKey("stoppedAt");
    }

    @Test
    void whileACaptureRunsTheOthersSayWhichAndTheyReadAgainHoweverItEnded() throws Exception {
        capture("a");
        for (var ending : List.of(new Outcome.Finished(), new Outcome.Failed(List.of("it broke")),
                new Outcome.Stopped(Duration.ofMinutes(10)))) {
            var running = new CountDownLatch(1);
            var finish = new CountDownLatch(1);
            var slow = tools((pom, execution, home) -> {
                running.countDown();
                await(finish);
                if (ending instanceof Outcome.Finished) {
                    write(home, "slow", pom.getParent());
                }
                return ending;
            });
            var captured = CompletableFuture.supplyAsync(() -> slow.call("capture", Map.of("project", uncheckedProject("slow"))));
            await(running);

            for (var refused : List.of(call("schema", Map.of()), call("graphs", Map.of()),
                    call("store.query", Map.of("sql", "SELECT 1")), call("capture", Map.of("project", project("b"))))) {
                assertThat(refused.isError()).isTrue();
                assertThat(text(refused)).contains(project("slow")).contains("is being captured, since");
            }

            finish.countDown();
            var answer = captured.get(60, TimeUnit.SECONDS);
            assertThat(answer.isError() == Boolean.TRUE).isEqualTo(!(ending instanceof Outcome.Finished));
            if (ending instanceof Outcome.Failed) {
                assertThat(text(answer)).contains("it broke");
            } else if (ending instanceof Outcome.Stopped) {
                assertThat(text(answer)).contains("10 minutes");
            }
            assertThat(fields("schema", Map.of("graph", "a"))).containsEntry("graph", "a");
        }
    }

    @Test
    void aCaptureThatThrowsLeavesTheStoreOpen() throws IOException {
        capture("a");
        var broken = tools((pom, execution, home) -> {
            throw new IllegalStateException("broken");
        });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> broken.call("capture", Map.of("project", uncheckedProject("b"))))
            .hasMessage("broken");
        assertThat(fields("schema", Map.of())).containsEntry("graph", "a");
        capture("b");
    }

    @Test
    void aCaptureThatIsStoppedOrRuinsTheStoreLeavesTheOneFromBefore() throws IOException {
        capture("a");
        var stopped = tools((pom, execution, home) -> {
            // Killed while writing, or not dead at all: whatever is written after counts for nothing.
            write(home, "b", pom.getParent());
            return new Outcome.Stopped(Duration.ofMinutes(10));
        });
        assertThat(text(stopped.call("capture", Map.of("project", project("b"))))).contains("was stopped");
        assertThat(fields("schema", Map.of())).as("the one graph").containsEntry("graph", "a");

        for (var ending : List.of(new Outcome.Finished(), new Outcome.Failed(List.of("it crashed")))) {
            var ruined = tools((pom, execution, home) -> {
                try (var files = Files.walk(home)) {
                    for (Path file : files.filter(path -> path.toString().endsWith(".mv.db")).toList()) {
                        Files.writeString(file, "ruined");
                    }
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                return ending;
            });
            var answer = ruined.call("capture", Map.of("project", project("b")));
            assertThat(answer.isError()).isTrue();
            assertThat(text(answer)).contains("was not captured").contains("from before it is kept");
            assertThat(fields("schema", Map.of())).containsEntry("graph", "a");
        }
        try (var left = Files.list(tmp.resolve("store"))) {
            assertThat(left).as("no copy is left behind").hasSize(1);
        }
        store.close();
        assertThat(tmp.resolve("store")).doesNotExist();
        assertThat(error("schema", Map.of())).contains("stopping");
    }

    @Test
    void aCaptureByAnotherBuildIsSaidSoRatherThanAnsweredAsNoGraph() throws IOException {
        var other = tools((pom, execution, home) -> new Outcome.Finished());
        assertThat(text(other.call("capture", Map.of("project", project("a"))))).contains("restart the server");
    }

    @Test
    void aProjectIsNamedByAnAbsolutePathToAModule() throws IOException {
        assertThat(error("capture", Map.of())).contains("project");
        assertThat(error("capture", Map.of("project", "some/module"))).contains("relative");
        assertThat(error("capture", Map.of("project", tmp.resolve("nowhere").toString()))).contains("there is no");
        assertThat(fields("capture", Map.of("project", project("a") + "/pom.xml"))).containsEntry("graph", "a");
    }

    @Test
    void theInstructionsNameEveryToolAndNoOther() {
        var advertised = tools(this::writing).specifications.keySet();
        var named = Pattern.compile("`([a-z]+(?:\\.[a-z]+)*)`").matcher(AgentServer.instructions()).results()
            .map(match -> match.group(1)).filter(name -> !name.equals("graph")).collect(Collectors.toSet());
        assertThat(named).containsExactlyInAnyOrderElementsOf(advertised);
        assertThat(advertised).containsExactlyInAnyOrder("capture", "graphs", "status", "schema", "code",
            "catalog.tables", "catalog.describe", "diagnostics", "diagnostics.aggregate", "store.query");
    }

    // ---- the Maven process ----

    @Test
    void mavenIsRunOnTheModuleWithThisBuildsPluginAndTheServersStore() {
        var capturer = new MavenCapturer("mvn", "1.2.3", Duration.ofMinutes(1));
        assertThat(capturer.command(Path.of("/p/pom.xml"), Optional.of("gen"), Path.of("/s")))
            .startsWith("mvn").contains("--non-recursive", "/p/pom.xml",
                "no.sikt:graphitron-maven-plugin:1.2.3:capture@gen", "-Dgraphitron.capture.store=/s");
        assertThat(capturer.command(Path.of("/p/pom.xml"), Optional.empty(), Path.of("/s")))
            .contains("no.sikt:graphitron-maven-plugin:1.2.3:capture");
    }

    @Test
    void aMavenThatRunsTooLongIsStoppedWithWhatItStarted() throws Exception {
        Path pid = tmp.resolve("pid");
        Path script = script("sleep 300 & echo $! > " + pid + "; wait");
        var outcome = new MavenCapturer(script.toString(), "1", Duration.ofSeconds(2))
            .capture(Path.of(project("a"), "pom.xml"), Optional.empty(), tmp);
        assertThat(outcome).isEqualTo(new Outcome.Stopped(Duration.ofSeconds(2)));
        long child = Long.parseLong(Files.readString(pid).strip());
        assertThat(ProcessHandle.of(child).filter(ProcessHandle::isAlive)).isEmpty();
    }

    @Test
    void aMavenThatFailsAnswersWithItsErrorsAndOneThatIsMissingWithHowToNameIt() throws Exception {
        Path pom = Path.of(project("a"), "pom.xml");
        Path script = script("echo '[INFO] fine'; echo '[ERROR] it broke -> [Help 1]'; echo '[ERROR] '; "
            + "echo '[ERROR] Re-run Maven using the -X switch'; exit 1");
        assertThat(new MavenCapturer(script.toString(), "1", Duration.ofMinutes(1)).capture(pom, Optional.empty(), tmp))
            .isEqualTo(new Outcome.Failed(List.of("it broke -> [Help 1]")));
        assertThat(new MavenCapturer(tmp.resolve("none").toString(), "1", Duration.ofMinutes(1))
                .capture(pom, Optional.empty(), tmp))
            .isInstanceOfSatisfying(Outcome.Failed.class, failed ->
                assertThat(failed.errors().getFirst()).contains(MavenCapturer.MAVEN_VARIABLE));
    }

    private Path script(String body) throws IOException {
        Path script = tmp.resolve("maven.sh");
        Files.writeString(script, "#!/bin/sh\n" + body + "\n");
        assertThat(script.toFile().setExecutable(true)).isTrue();
        return script;
    }

    // ---- helpers ----

    /** The tools over the store under test, each capture done by {@code capturer}. */
    private record Tools(Map<String, io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification> specifications) {
        McpSchema.CallToolResult call(String tool, Map<String, Object> arguments) {
            return specifications.get(tool).callHandler().apply(null,
                McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
        }
    }

    private Tools tools(CaptureTool.Capturer capturer) {
        return new Tools(AgentServer.tools(store, capturer).stream()
            .collect(Collectors.toMap(specification -> specification.tool().name(), specification -> specification)));
    }

    private McpSchema.CallToolResult call(String tool, Map<String, Object> arguments) {
        return tools(this::writing).call(tool, arguments);
    }

    private void capture(String name) throws IOException {
        assertThat(fields("capture", Map.of("project", project(name)))).containsEntry("graph", name);
    }

    private Map<String, Object> fields(String tool, Map<String, Object> arguments) {
        var answer = call(tool, arguments);
        assertThat(answer.isError()).as(text(answer)).isNotEqualTo(true);
        return structured(answer);
    }

    private String error(String tool, Map<String, Object> arguments) {
        var answer = call(tool, arguments);
        assertThat(answer.isError()).as(text(answer)).isTrue();
        return text(answer);
    }

    /** Captures a graph named as the module's directory is. */
    private Outcome writing(Path pom, Optional<String> execution, Path home) {
        write(home, pom.getParent().getFileName().toString(), pom.getParent());
        return new Outcome.Finished();
    }

    private static void write(Path home, String graph, Path directory) {
        try (var written = FactStores.fileBacked(home, StoreUse.CAPTURE_IN_TURN)) {
            enter(written.dsl(), graph, directory);
            Progress.started(written.dsl(), graph, Progress.CAPTURE);
            Progress.completed(written.dsl(), graph, Progress.CAPTURE);
        }
    }

    private static void enter(DSLContext written, String graph, Path directory) {
        if (!written.fetchExists(STORE_GRAPH, STORE_GRAPH.GRAPH_NAME.eq(graph))) {
            seedGraph(written, graph);
        }
        written.update(STORE_GRAPH)
            .set(STORE_GRAPH.BASE_DIR, directory.toString())
            .set(STORE_GRAPH.LAST_CAPTURED, LocalDateTime.now())
            .where(STORE_GRAPH.GRAPH_NAME.eq(graph)).execute();
    }

    private String project(String name) throws IOException {
        Path directory = Files.createDirectories(tmp.resolve("projects").resolve(name));
        Files.writeString(directory.resolve("pom.xml"), "<project/>");
        return directory.toString();
    }

    private String uncheckedProject(String name) {
        try {
            return project(name);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(60, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(McpSchema.CallToolResult answer) {
        return (Map<String, Object>) answer.structuredContent();
    }

    private static String text(McpSchema.CallToolResult answer) {
        return answer.content().stream().map(content -> ((McpSchema.TextContent) content).text())
            .collect(Collectors.joining("\n"));
    }
}
