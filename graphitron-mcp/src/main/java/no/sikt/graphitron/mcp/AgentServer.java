package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;

/**
 * The MCP server an agent starts for itself, over standard input and output, with no dev session
 * behind it. It holds a store of its own, empty at first, which the {@code capture} tool reads one
 * project's graph after another into, and offers {@link GraphitronMcpServer}'s store tools over
 * it. The tools that need a dev session, or an index warmed for one catalog, are not offered.
 *
 * <p>The store's directory is made at start and removed at close, so two servers never meet and
 * nothing is left behind.
 */
final class AgentServer implements AutoCloseable {

    private final ServedStore store;
    private final MavenCapturer capturer;
    private final McpSyncServer server;

    AgentServer(InputStream in, OutputStream out, MavenCapturer capturer) throws IOException {
        this.capturer = capturer;
        this.store = new ServedStore(Files.createTempDirectory("graphitron-mcp-"));
        this.server = McpServer.sync(new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in, out))
            .serverInfo(GraphitronMcpServer.SERVER_NAME, GraphitronMcpServer.version())
            .instructions(instructions())
            .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
            .tools(tools(store, capturer))
            .build();
    }

    static String instructions() {
        return GraphitronMcpServer.loadResource("/mcp/instructions-agent.txt");
    }

    static List<McpServerFeatures.SyncToolSpecification> tools(ServedStore store, CaptureTool.Capturer capturer) {
        var tools = GraphitronMcpServer.storeTools(store);
        tools.add(CaptureTool.specification(store, capturer));
        tools.add(GraphsTool.specification(store));
        return tools;
    }

    /** Ends a capture still running, closes the store and removes it. */
    @Override
    public void close() {
        capturer.stop();
        server.close();
        store.close();
    }
}
