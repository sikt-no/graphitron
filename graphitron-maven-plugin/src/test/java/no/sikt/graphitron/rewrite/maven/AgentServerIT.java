package no.sikt.graphitron.rewrite.maven;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The MCP server an agent starts for itself, as an agent uses it: a process of its own, started in a
 * directory that has nothing to do with the projects, spoken to over standard input and output, and
 * capturing two of the invoker tests' projects with Maven and the plugin this build installed.
 *
 * <p>The protocol is written and read here line by line rather than through the SDK's client, which
 * would step over a line that is not protocol, and such a line is one of the things tested for.
 */
class AgentServerIT {

    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();

    @TempDir
    Path tmp;

    @Test
    void capturesProjectsByPathAndAnswersAboutEachAndAcrossThem() throws Exception {
        Path projects = Path.of(System.getProperty("graphitron.it.projects"));
        Path withCatalog = projects.resolve("capture-only");
        Path inExecution = projects.resolve("capture-named-store/in-execution");
        Path temporary = Files.createDirectory(tmp.resolve("tmp"));

        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Djava.io.tmpdir=" + temporary, "-cp", System.getProperty("java.class.path"),
            "no.sikt.graphitron.mcp.Main");
        builder.directory(Files.createDirectory(tmp.resolve("elsewhere")).toFile());
        builder.environment().put("GRAPHITRON_MVN", Path.of(System.getProperty("maven.home"), "bin", "mvn").toString());
        // The plugin under test is the one this build installed, in the repository it uses.
        builder.environment().put("MAVEN_ARGS", "-Dmaven.repo.local=" + System.getProperty("graphitron.it.repository"));
        builder.redirectError(tmp.resolve("stderr").toFile());

        Process server = builder.start();
        var out = server.outputWriter();
        try (var in = server.inputReader()) {
            var agent = new Agent(out, in);
            var hello = agent.ask("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1")));
            assertThat(hello.get("instructions")).asString().contains("`capture`");
            agent.tell("notifications/initialized");

            var captured = agent.call("capture", Map.of("project", withCatalog.toString()));
            assertThat(captured).containsEntry("graph", "capture-only")
                .as("the one its schema is written to have").containsEntry("errors", 1);
            assertThat(agent.refused("capture", Map.of("project", inExecution.toString())))
                .as("the pom configures graphitron in an execution").contains("gen");
            assertThat(agent.call("capture", Map.of("project", inExecution.resolve("pom.xml").toString(), "execution", "gen")))
                .containsEntry("graph", "in-execution");

            assertThat(agent.call("catalog.tables", Map.of("graph", "capture-only")).toString()).contains("film");
            assertThat(agent.call("schema", Map.of("graph", "in-execution")).toString()).contains("Query");
            assertThat(agent.refused("schema", Map.of())).contains("capture-only", "in-execution");
            assertThat((List<?>) agent.call("graphs", Map.of()).get("graphs")).hasSize(2)
                .allSatisfy(graph -> assertThat(((Map<?, ?>) graph).get("capture")).isEqualTo("finished"));
            assertThat(agent.call("store.query", Map.of("sql",
                    "SELECT graph_name FROM graphql_type WHERE type_name = 'Query' ORDER BY 1")))
                .containsEntry("rows", List.of(List.of("capture-only"), List.of("in-execution")));

            out.close();
            assertThat(server.waitFor(30, TimeUnit.SECONDS)).as("the server ends with its input").isTrue();
            assertThat(in.readLine()).isNull();
        } finally {
            server.destroyForcibly();
        }
        try (var left = Files.list(temporary)) {
            assertThat(left.map(path -> path.getFileName().toString()).filter(name -> name.startsWith("graphitron-")))
                .as("the store goes with the server").isEmpty();
        }
    }

    /** One side of the protocol: a request, and the next line, which has to be its answer. */
    private static final class Agent {

        private final Writer out;
        private final BufferedReader in;
        private int id;

        Agent(Writer out, BufferedReader in) {
            this.out = out;
            this.in = in;
        }

        void tell(String method) throws IOException {
            send(Map.of("jsonrpc", "2.0", "method", method));
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> ask(String method, Map<String, Object> params) throws IOException {
            var request = new LinkedHashMap<String, Object>();
            request.put("jsonrpc", "2.0");
            request.put("id", ++id);
            request.put("method", method);
            request.put("params", params);
            send(request);
            String line = in.readLine();
            assertThat(line).as("standard output carries the protocol and nothing else").startsWith("{\"");
            var answer = (Map<String, Object>) JSON.readValue(line, Map.class);
            assertThat(answer).containsEntry("jsonrpc", "2.0").containsEntry("id", id).containsKey("result");
            return (Map<String, Object>) answer.get("result");
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> call(String tool, Map<String, Object> arguments) throws IOException {
            var result = ask("tools/call", Map.of("name", tool, "arguments", arguments));
            assertThat(result.get("isError")).as("%s: %s", tool, result).isNotEqualTo(true);
            return (Map<String, Object>) result.get("structuredContent");
        }

        String refused(String tool, Map<String, Object> arguments) throws IOException {
            var result = ask("tools/call", Map.of("name", tool, "arguments", arguments));
            assertThat(result.get("isError")).as("%s: %s", tool, result).isEqualTo(true);
            return result.get("content").toString();
        }

        private void send(Map<String, Object> message) throws IOException {
            out.write(JSON.writeValueAsString(message) + "\n");
            out.flush();
        }
    }
}
