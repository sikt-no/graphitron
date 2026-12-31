package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreQueryReader;
import no.sikt.graphitron.model.boot.StoreReader;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Where a tool call finds the store it reads and the graph it is about. Asked at every call rather
 * than handed to a tool once, since {@link ServedStore} closes its store while a capture writes it.
 */
interface ToolStore {

    /** What one call reads through: {@code handles} at the graph it is about, and {@code reader}. */
    record Open(GraphitronMcpServer.Handles handles, StoreReader reader) {}

    /**
     * Runs {@code body} for {@code tool}, called with {@code args}, over the graph its
     * {@code graph} argument names, or answers why it cannot.
     */
    McpSchema.CallToolResult call(
        String tool, Map<String, Object> args, Function<Open, McpSchema.CallToolResult> body);

    /** Runs {@code body} for {@code tool} over the reader for SQL from outside, which no graph scopes. */
    McpSchema.CallToolResult withQueryReader(String tool, Function<StoreQueryReader, McpSchema.CallToolResult> body);

    /**
     * A dev session's store: held open by the session, and about the session's own graph where the
     * call names none.
     */
    static ToolStore ofSession(GraphitronMcpServer.Handles handles, StoreReader reader, StoreQueryReader queries) {
        return new ToolStore() {
            @Override
            public McpSchema.CallToolResult call(
                String tool, Map<String, Object> args, Function<Open, McpSchema.CallToolResult> body
            ) {
                var asked = McpWire.stringArg(args, "graph");
                if (asked.isEmpty()) {
                    return body.apply(new Open(handles, reader));
                }
                return switch (handles.graphNames()) {
                    case StoreAnswer.Unanswered<List<String>> refused -> DiagnosticFacets.unanswered(tool, refused);
                    case StoreAnswer.Answered<List<String>> names -> names.value().contains(asked.get())
                        ? naming(asked.get(), body.apply(new Open(handles.forGraph(asked.get()), reader)))
                        : unknownGraph(tool, asked.get(), names.value());
                };
            }

            @Override
            public McpSchema.CallToolResult withQueryReader(
                String tool, Function<StoreQueryReader, McpSchema.CallToolResult> body
            ) {
                return body.apply(queries);
            }
        };
    }

    /** {@code inputSchema} with the {@code graph} argument every tool about one graph takes. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> withGraph(Map<String, Object> inputSchema) {
        var properties = new LinkedHashMap<>((Map<String, Object>) inputSchema.get("properties"));
        properties.put("graph", Map.of("type", "string",
            "description", "The graph to answer about, by name. May be left out in a dev session, which "
                + "answers about its own, and where the store holds one graph only."));
        var schema = new LinkedHashMap<>(inputSchema);
        schema.put("properties", properties);
        return schema;
    }

    /** The answer for a graph the store does not hold, naming those it does. */
    static McpSchema.CallToolResult unknownGraph(String tool, String asked, List<String> held) {
        return DiagnosticFacets.error(tool + ": the store holds no graph named '" + asked + "'. It holds "
            + (held.isEmpty() ? "none" : String.join(", ", held)) + ".");
    }

    /** {@code answer}, saying which graph it is about in its text and as the field {@code graph}. */
    @SuppressWarnings("unchecked")
    static McpSchema.CallToolResult naming(String graphName, McpSchema.CallToolResult answer) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("graph", graphName);
        if (answer.structuredContent() instanceof Map<?, ?> said) {
            fields.putAll((Map<String, Object>) said);
        }
        var named = McpSchema.CallToolResult.builder().addTextContent("Graph " + graphName + ".");
        answer.content().forEach(named::addContent);
        return named
            .structuredContent(fields)
            .isError(answer.isError())
            .build();
    }
}
