package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreReader;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.tables.records.StoreGraphRecord;
import org.jooq.DSLContext;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static org.jooq.impl.DSL.count;

/**
 * The {@code capture} tool: reads a Maven module's graph into the store, whatever directory the
 * module is in. A {@link Capturer} does the reading, in a process of its own; this names it a
 * project, lends it the store and reports what it left there.
 */
final class CaptureTool {

    private static final String NAME = "capture";

    /** What captures a project into a store: Maven, or a test's stand-in for it. */
    @FunctionalInterface
    interface Capturer {
        Outcome capture(Path pom, Optional<String> execution, Path storeHome);
    }

    /** How a capture's process ended. */
    sealed interface Outcome {

        /** It said the graph was captured. */
        record Finished() implements Outcome {}

        /** It failed or never started, with what it said of that. */
        record Failed(List<String> errors) implements Outcome {}

        /** It was still running after {@code limit}, and was stopped. */
        record Stopped(Duration limit) implements Outcome {}
    }

    private CaptureTool() {}

    static McpServerFeatures.SyncToolSpecification specification(ServedStore stores, Capturer capturer) {
        var tool = McpSchema.Tool.builder(NAME, Map.of(
                "type", "object",
                "properties", Map.of(
                    "project", Map.of("type", "string",
                        "description", "Absolute path of a Maven module that uses graphitron: its directory or its pom."),
                    "execution", Map.of("type", "string",
                        "description", "The id of the plugin <execution> whose configuration to read. Needed "
                            + "only where the pom configures graphitron there; without it such a project is "
                            + "refused, naming the ids.")),
                "required", List.of("project")))
            .title("Capture a project's graph")
            .description("Reads the graph of any Maven module that uses graphitron, wherever it is, so the "
                + "other tools can be asked about it: its schema with the configuration, jOOQ catalog and "
                + "Java classes it is written against. This server's graphitron reads it, whatever "
                + "version the project pins, and nothing in the project is changed. The project must "
                + "have been built, its classes being read from compiled output. Capture again after a "
                + "change. Answers with the graph's name, how long it took, and how many errors, warnings "
                + "and stale workspace modules it has. Takes well under a minute as a rule, during which the "
                + "other tools cannot answer.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> captureResult(stores, capturer, request.arguments()))
            .build();
    }

    static McpSchema.CallToolResult captureResult(ServedStore stores, Capturer capturer, Map<String, Object> args) {
        var project = McpWire.stringArg(args, "project");
        if (project.isEmpty()) {
            return DiagnosticFacets.error(NAME + ": the project argument is required, the absolute path of a Maven "
                + "module's directory or pom.");
        }
        Path named;
        try {
            named = Path.of(project.get().strip());
        } catch (InvalidPathException e) {
            return DiagnosticFacets.error(NAME + ": " + project.get() + " is not a path.");
        }
        if (!named.isAbsolute()) {
            return DiagnosticFacets.error(NAME + ": " + named + " is relative, and this server's own directory says "
                + "nothing about yours; pass the absolute path.");
        }
        Path pom = (Files.isDirectory(named) ? named.resolve("pom.xml") : named).normalize();
        if (!Files.isRegularFile(pom)) {
            return DiagnosticFacets.error(NAME + ": there is no " + pom + ".");
        }
        // The store dates a graph's reading to the microsecond, on this machine's clock.
        var began = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        return stores.lend(NAME, pom.getParent().toString(),
            home -> capturer.capture(pom, McpWire.stringArg(args, "execution"), home),
            (outcome, reader) -> switch (outcome) {
                case Outcome.Finished _ -> captured(reader, pom, began);
                case Outcome.Failed failed -> DiagnosticFacets.error(NAME + ": " + pom.getParent()
                    + " was not captured.\n" + String.join("\n", failed.errors()));
                case Outcome.Stopped stopped -> DiagnosticFacets.error(NAME + ": " + pom.getParent()
                    + " was not captured: it was still running after " + stopped.limit().toMinutes()
                    + " minutes and was stopped.");
            });
    }

    /**
     * What the finished capture left: the graph read since it began, which is its own, one capture
     * holding the store at a time. None means it wrote a store this server does not open, whose
     * directory carries the build that wrote it: a graphitron rebuilt while the server ran.
     */
    private static McpSchema.CallToolResult captured(StoreReader reader, Path pom, LocalDateTime began) {
        return switch (reader.readStoreWide(dsl -> readSince(dsl, began))) {
            case StoreAnswer.Unanswered<Optional<StoreGraphRecord>> refused -> DiagnosticFacets.unanswered(NAME, refused);
            case StoreAnswer.Answered<Optional<StoreGraphRecord>> graph when graph.value().isEmpty() ->
                DiagnosticFacets.error(NAME + ": " + pom.getParent() + " was captured by another build of graphitron "
                    + "than this server is, so its graph is not in this server's store. graphitron has been "
                    + "rebuilt or updated since the server started: restart the server and capture again.");
            case StoreAnswer.Answered<Optional<StoreGraphRecord>> graph -> {
                String name = graph.value().get().getGraphName();
                String directory = graph.value().get().getBaseDir();
                yield switch (reader.read(name, dsl -> described(new StoreHandle(dsl, name), directory, began))) {
                    case StoreAnswer.Answered<McpSchema.CallToolResult> answered -> answered.value();
                    case StoreAnswer.Unanswered<McpSchema.CallToolResult> refused ->
                        DiagnosticFacets.unanswered(NAME, refused);
                };
            }
        };
    }

    private static Optional<StoreGraphRecord> readSince(DSLContext dsl, LocalDateTime began) {
        return dsl.selectFrom(STORE_GRAPH)
            .where(STORE_GRAPH.LAST_CAPTURED.ge(began))
            .orderBy(STORE_GRAPH.LAST_CAPTURED.desc())
            .limit(1).fetchOptional();
    }

    private static McpSchema.CallToolResult described(StoreHandle store, String directory, LocalDateTime began) {
        String name = store.graphName();
        var bySeverity = store.dsl().select(DIAGNOSTIC.SEVERITY, count()).from(DIAGNOSTIC)
            .where(DIAGNOSTIC.GRAPH_NAME.eq(name))
            .groupBy(DIAGNOSTIC.SEVERITY).fetchMap(DIAGNOSTIC.SEVERITY, count());
        int errors = bySeverity.getOrDefault("error", 0);
        int warnings = bySeverity.getOrDefault("warning", 0);
        int stale = GraphitronMcpServer.staleModules(store).size();
        long seconds = Math.max(1, Duration.between(began, LocalDateTime.now()).toSeconds());

        var fields = new LinkedHashMap<String, Object>();
        fields.put("graph", name);
        fields.put("directory", directory);
        fields.put("seconds", seconds);
        fields.put("errors", errors);
        fields.put("warnings", warnings);
        fields.put("staleModules", stale);
        return McpSchema.CallToolResult.builder()
            .addTextContent("Captured graph " + name + " from " + directory + " in " + seconds + " s: "
                + errors + " error(s), " + warnings + " warning(s)"
                + (stale == 0 ? "." : ", and " + stale + " workspace module(s) read stale or unbuilt, which "
                    + "can be behind the errors; status names them."))
            .structuredContent(fields)
            .build();
    }
}
