package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreReader;
import no.sikt.graphitron.model.sink.Progress;
import org.jooq.DSLContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_CAPTURE_FAILURE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SUPERGRAPH;

/**
 * The {@code graphs} tool: which graphs the store holds, where each came from and how its last
 * capture stands. What an agent holding several asks first, every other tool taking one by name.
 */
final class GraphsTool {

    private GraphsTool() {}

    static McpServerFeatures.SyncToolSpecification specification(ServedStore stores) {
        var tool = McpSchema.Tool.builder("graphs", Map.of("type", "object", "properties", Map.of()))
            .title("List captured graphs")
            .description("Lists the graphs captured so far, by name: the supergraph each declares, the "
                + "directory of the Maven module it was captured from, when it was last read, and how "
                + "its last capture stands. capture is finished; failed, with stoppedAt and the failure; "
                + "interrupted, where its process ended first, with stoppedAt; or none, where its schema "
                + "has never parsed. The "
                + "other tools answer about one of these graphs, named by their graph argument.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.read("graphs", GraphsTool::graphsResult))
            .build();
    }

    static McpSchema.CallToolResult graphsResult(StoreReader reader) {
        return switch (reader.readStoreWide(GraphsTool::graphs)) {
            case StoreAnswer.Answered<List<Map<String, Object>>> answered -> listed(answered.value());
            case StoreAnswer.Unanswered<List<Map<String, Object>>> refused ->
                DiagnosticFacets.unanswered("graphs", refused);
        };
    }

    private static McpSchema.CallToolResult listed(List<Map<String, Object>> graphs) {
        return McpSchema.CallToolResult.builder()
            .addTextContent(graphs.isEmpty()
                ? "graphs: none yet. Capture one with the capture tool, by its Maven module's path."
                : "graphs: " + graphs.size() + " captured, " + graphs.stream()
                    .map(graph -> (String) graph.get("graph")).collect(Collectors.joining(", ")) + ".")
            .structuredContent(Map.of("graphs", graphs))
            .build();
    }

    /** The names of the graphs the store holds, in order. */
    static List<String> names(DSLContext dsl) {
        return dsl.select(STORE_GRAPH.GRAPH_NAME).from(STORE_GRAPH)
            .orderBy(STORE_GRAPH.GRAPH_NAME).fetch(STORE_GRAPH.GRAPH_NAME);
    }

    /** One entry per graph; the three relations joined are each keyed by it. */
    private static List<Map<String, Object>> graphs(DSLContext dsl) {
        var g = STORE_GRAPH;
        var s = STORE_GRAPH_SUPERGRAPH;
        var p = STORE_GRAPH_PROGRESS;
        var f = STORE_GRAPH_CAPTURE_FAILURE;
        return dsl.select(g.GRAPH_NAME, s.SUPERGRAPH_NAME, g.BASE_DIR, g.LAST_CAPTURED,
                p.FINISHED, f.FAILED_GATHERER, f.FAILURE)
            .from(g)
            .leftJoin(s).on(s.GRAPH_NAME.eq(g.GRAPH_NAME))
            .leftJoin(p).on(p.GRAPH_NAME.eq(g.GRAPH_NAME), p.GATHERER_NAME.eq(Progress.CAPTURE))
            .leftJoin(f).on(f.GRAPH_NAME.eq(g.GRAPH_NAME))
            .orderBy(g.GRAPH_NAME)
            .fetch(row -> {
                var entry = new LinkedHashMap<String, Object>();
                entry.put("graph", row.get(g.GRAPH_NAME));
                McpWire.putIfNotNull(entry, "supergraph", row.get(s.SUPERGRAPH_NAME));
                entry.put("directory", row.get(g.BASE_DIR));
                entry.put("lastCaptured", row.get(g.LAST_CAPTURED).toString());
                Boolean finished = row.get(p.FINISHED);
                if (finished == null || finished) {
                    entry.put("capture", finished == null ? "none" : "finished");
                    return entry;
                }
                // Opening the file gave every capture that stopped without a word its failure row.
                boolean interrupted = Progress.INTERRUPTED.equals(row.get(f.FAILURE));
                entry.put("capture", interrupted ? "interrupted" : "failed");
                McpWire.putIfNotNull(entry, "stoppedAt", row.get(f.FAILED_GATHERER));
                McpWire.putIfNotNull(entry, "failure", interrupted ? null : row.get(f.FAILURE));
                return entry;
            });
    }
}
