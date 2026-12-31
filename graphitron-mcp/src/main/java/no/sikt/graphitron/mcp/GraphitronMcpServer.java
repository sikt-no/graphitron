package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.mcp.rag.AsyncWarm;
import no.sikt.graphitron.mcp.rag.CatalogSearchIndex;
import no.sikt.graphitron.mcp.rag.Embedder;
import no.sikt.graphitron.mcp.rag.EmbeddingStore;
import no.sikt.graphitron.mcp.rag.RagConfig;
import no.sikt.graphitron.mcp.rag.WarmState;
import no.sikt.graphitron.mcp.rag.docs.DocsIndex;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreConsole;
import no.sikt.graphitron.model.boot.StoreQueryReader;
import no.sikt.graphitron.model.boot.StoreReader;
import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.sink.WriteTimes;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURATION_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MODULE_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SUPPRESSED_DEFECT_CODE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;

/**
 * The MCP server embedded in the {@code graphitron:dev} JVM: hosts the MCP Java SDK's
 * servlet-based Streamable HTTP transport in an embedded Jetty {@link Server} bound on a
 * loopback address. It serves the ambient {@code instructions} string returned in the MCP
 * {@code initialize} handshake, a single argument-less {@code about} prompt, and tools and
 * resources that read the session's fact store.
 *
 * <p>Mirrors the sibling {@code DevServer}'s transport-glue shape: one instance per Mojo
 * invocation, {@link AutoCloseable}, constructed with an {@link InetSocketAddress} so production
 * passes {@code 127.0.0.1:8488} and tests bind an ephemeral port. The bundled prose is read once
 * at startup from jar resources under {@code /mcp/}; it is shape, not state. The ambient
 * instructions are composed from two of those resources so the {@code execute} routing sentence
 * tracks that tool's conditional registration; the composition is fixed for the server's lifetime.
 *
 * <p>Every tool answers from the fact store, reading the session's handle or its reader on each
 * call, so each call observes what the latest capture committed without any new trigger or refresh
 * path. What the host hands this server is that handle and that reader, and nothing else about a
 * graph: no projection, no build output, and no state holder the LSP shares. That is what lets the
 * module compile against the store's schema and jOOQ alone, which is the whole of what a store
 * client needs.
 *
 * <p>The MCP spec serves the Streamable HTTP transport over a single endpoint. The provider
 * matches an incoming request by {@code getRequestURI().equals("/mcp")}, so the servlet is
 * mounted at exactly {@value #MCP_ENDPOINT} under the root context. The transport drives SSE
 * response streams via {@code request.startAsync()}, so the servlet holder must declare async
 * support or the first stream request fails at runtime.
 *
 * <p>Cancellation: {@link #close()} closes the MCP server (which closes the transport) and
 * stops Jetty. A failed bind surfaces from the constructor as an {@link IOException} (Jetty
 * wraps the underlying {@code BindException}); callers translate it into a Mojo error naming
 * the conflict, exactly as {@code DevServer} does for the LSP socket.
 */
public final class GraphitronMcpServer implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(GraphitronMcpServer.class);

    /** Single MCP endpoint path. Must agree with the committed {@code .mcp.json} URL and the dev-loop docs. */
    static final String MCP_ENDPOINT = "/mcp";

    /** Server key advertised in the handshake; matches the client-config server name {@code graphitron}. */
    static final String SERVER_NAME = "graphitron";

    /**
     * The command that starts a dev session with a fact-store SQL console. Named here because two
     * surfaces quote it, the {@code store.console} tool's disabled answer and the dev goal's own log
     * line, and two spellings of one command is exactly the drift a developer would meet as "the
     * agent told me to run something that does not work".
     */
    public static final String ENABLE_STORE_CONSOLE = "GRAPHITRON_DEV_STORE_CONSOLE=true mvn graphitron:dev";

    private final McpSyncServer mcpServer;
    private final Server httpServer;
    private final ServerConnector connector;
    private final AtomicBoolean closed = new AtomicBoolean();

    // The docs.search handler, holding the shared embedder warm and the docs-index warm. The
    // warms may be absent (the structured-tool tests / an IDE run off un-embedded classes); the tool
    // is then always advertised but reads as still-warming and degrades to the structured tools.
    private final DocsSearchTool docsSearchTool;

    // The semantic catalog index behind catalog.search: self-observes the census through the store
    // reader, persists its Lucene index under the RagConfig cache dir, and rides the same shared
    // embedder warm docs.search uses. Null when the server is stood up without RAG or without a
    // store; the tool tells those two apart, degrading for the first and refusing for the second.
    private final CatalogSearchIndex catalogSearchIndex;

    /**
     * Structured-only server (no RAG): the docs-index and embedder warms and the catalog cache are
     * absent, so {@code docs.search} and {@code catalog.search} are advertised but degrade to the
     * structured tools. The entry point the structured-tool tests use; production uses the full
     * constructor.
     */
    public GraphitronMcpServer(InetSocketAddress address) throws IOException {
        this(address, null, null, null);
    }

    /**
     * RAG server without a catalog cache: docs.search rides its warms, catalog.search degrades.
     * For callers that wire only the docs search; production uses the full form.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm
    ) throws IOException {
        this(address, embedderWarm, docsWarm, null);
    }

    /**
     * Builds and starts the server on the supplied loopback address, holding the two RAG warms
     * {@code docs.search} rides and the
     * {@code ragConfig} the catalog index persists under. A taken port surfaces as an
     * {@link IOException}; the caller translates it into a Mojo error. On any startup failure the
     * partially-built server is torn down before the exception propagates. The embedder / docs
     * warms are read-only here (their lifecycle is owned by the caller); the catalog index warm is
     * owned by the {@link CatalogSearchIndex} this server holds, so the server kicks it after bind.
     * A RAG warm failure leaves the server structured-only and never blocks the bind.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig
    ) throws IOException {
        this(address, embedderWarm, docsWarm, ragConfig, null);
    }

    /**
     * The store-less form: the store-backed tools are advertised but refuse when
     * called, naming what is missing. The entry point of the store-less test boots; production uses
     * the full constructor below.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig,
        ExecuteTool.Config executeConfig
    ) throws IOException {
        this(address, embedderWarm, docsWarm, ragConfig, executeConfig, null, null);
    }

    /**
     * The full production form: the RAG-configured server plus the {@code execute} tool
     * configuration and the fact store handle. When {@code executeConfig} is {@code null} (no
     * dev database configured), the {@code execute} tool is not registered at all, the stronger
     * form of the degrade-gracefully posture: the RAG tools stay advertised and degrade, the
     * execute tool is simply absent, and every other tool keeps working with no database. A
     * {@code null} {@code storeHandle} takes the other posture: the diagnostics tools stay
     * advertised and refuse per call, because an empty answer from a missing store would read
     * as a clean schema.
     *
     * <p>The handle carries a {@code DSLContext} and the graph whose partition this server reads,
     * and the caller owns it. This server never opens the persisted file itself, which could
     * silently be a different store than the one the session writes. The handle's connection is
     * used from this server's request threads as it stands, so it must be one nothing else uses
     * meanwhile; a store some other thread is writing is served through the form below instead.
     * The tools that assemble an answer from several relations read through {@code storeReader}.
     * Both are the caller's to close.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig,
        ExecuteTool.Config executeConfig, StoreHandle storeHandle, StoreReader storeReader
    ) throws IOException {
        this(address, embedderWarm, docsWarm, ragConfig, executeConfig, storeHandle, storeReader, null);
    }

    /**
     * The full production form, with the fact-store SQL console's connection coordinates. Nullable,
     * and {@code null} is the ordinary case: the console is off by default, and
     * {@code store.console} then answers {@code disabled} with the command that starts one rather
     * than being absent. The growable-parameter convention {@code RagConfig} set, with the overload
     * above defaulting it, so a caller that wires no console needs no change.
     *
     * <p>Coordinates rather than the console handle itself: this server hands them on and never
     * connects, so what it needs is a value it can put on the wire, and the handle's lifetime stays
     * entirely the caller's.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig,
        ExecuteTool.Config executeConfig, StoreHandle storeHandle, StoreReader storeReader,
        StoreConsole.Coordinates consoleCoordinates
    ) throws IOException {
        this(address, embedderWarm, docsWarm, ragConfig, executeConfig, Handles.fixed(storeHandle),
            storeHandle == null ? null : storeHandle.graphName(), storeReader, null, consoleCoordinates);
    }

    /**
     * The form for a store another thread writes, as {@code DevMojo}'s rounds do: every tool reads
     * {@code graphName}'s partition through {@code handleReader}, a connection of its own, one read
     * transaction per call. A tool sharing the writer's connection would share its transaction,
     * seeing a round's uncommitted rows, and use one JDBC connection from two threads at once.
     * {@code handleReader} and {@code storeReader} are separate readers so a tool that reads
     * through both never nests one read inside another on one connection. {@code queryReader} is a
     * third, which {@code store.query} alone runs an agent's SQL on, so a slow query holds up no
     * other tool. All three are the caller's to close.
     */
    public GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig,
        ExecuteTool.Config executeConfig, String graphName, StoreReader handleReader,
        StoreReader storeReader, StoreQueryReader queryReader, StoreConsole.Coordinates consoleCoordinates
    ) throws IOException {
        this(address, embedderWarm, docsWarm, ragConfig, executeConfig,
            Handles.reading(handleReader, graphName), graphName, storeReader, queryReader, consoleCoordinates);
    }

    private GraphitronMcpServer(
        InetSocketAddress address,
        AsyncWarm<Embedder> embedderWarm, AsyncWarm<DocsIndex> docsWarm, RagConfig ragConfig,
        ExecuteTool.Config executeConfig, Handles handles, String graphName, StoreReader storeReader,
        StoreQueryReader queryReader, StoreConsole.Coordinates consoleCoordinates
    ) throws IOException {
        this.docsSearchTool = new DocsSearchTool(embedderWarm, docsWarm);
        // The index reads the census itself, through the reader the host minted: the store is where a
        // capture lands, so reading it per observation is what makes the ranking current. The reader
        // rather than the handle because the corpus is two queries, and the graph name off the handle,
        // so the index exists only once both have arrived.
        this.catalogSearchIndex = (embedderWarm != null && ragConfig != null
            && graphName != null && storeReader != null)
            ? new CatalogSearchIndex(storeReader, graphName, embedderWarm, ragConfig)
            : null;

        // The ambient instructions string is composed rather than one fixed resource, mirroring the
        // conditional tool registration below: the execute tool exists exactly when a dev database is
        // configured, so its routing sentence has to appear exactly then. A static line would advertise
        // an absent tool to every project without a database; omitting it would leave the tool the
        // instructions never route to. ServerInstructionsTest pins the agreement per boot.
        String instructions = executeConfig == null
            ? loadResource("/mcp/instructions.txt")
            : loadResource("/mcp/instructions.txt").stripTrailing()
                + "\n\n" + loadResource("/mcp/instructions-execute.txt");
        String aboutText = loadResource("/mcp/about.md");

        var transportProvider = HttpServletStreamableServerTransportProvider.builder()
            .mcpEndpoint(MCP_ENDPOINT)
            .build();

        // Build the sync server before mounting the servlet: this wires the session factory into
        // the transport provider, so it is ready before Jetty accepts the first request. The
        // tools(false) / resources(false, false) booleans are the listChanged (and, for resources,
        // subscribe) capabilities; the tool and resource list is fixed for the server's lifetime
        // (the one conditional entry, the execute tool, is present exactly when a dev database is
        // configured), so they stay false even though the tools and resource read live state.
        var tools = storeTools(ToolStore.ofSession(handles, storeReader, queryReader));
        tools.addAll(List.of(docsSearchTool.specification(), catalogSearchTool(handles, storeReader),
            storeConsoleTool(consoleCoordinates)));
        if (executeConfig != null) {
            tools.add(new ExecuteTool(executeConfig).specification());
        }
        this.mcpServer = McpServer.sync(transportProvider)
            .serverInfo(SERVER_NAME, version())
            .instructions(instructions)
            .capabilities(McpSchema.ServerCapabilities.builder()
                .prompts(false).tools(false).resources(false, false).build())
            .prompts(aboutPrompt(aboutText))
            .tools(tools)
            .resources(directivesResource(handles))
            .build();

        this.httpServer = new Server();
        this.connector = new ServerConnector(httpServer);
        connector.setHost(address.getHostString());
        connector.setPort(address.getPort());
        httpServer.addConnector(connector);

        var context = new ServletContextHandler();
        context.setContextPath("/");
        var holder = new ServletHolder(transportProvider);
        holder.setAsyncSupported(true);
        context.addServlet(holder, MCP_ENDPOINT);
        httpServer.setHandler(context);

        try {
            // Open the connector explicitly so a taken port fails fast as an IOException here,
            // rather than as a wrapped lifecycle failure out of Server.start().
            connector.open();
        } catch (IOException e) {
            stop();
            throw e;
        }
        try {
            httpServer.start();
        } catch (Exception e) {
            stop();
            throw new IOException("graphitron:dev: failed to start MCP HTTP server", e);
        }

        // Kick the initial catalog-index build off the dev thread, so an agent's first search
        // usually lands a ready index. The shared embedder warm is already started by the caller; the
        // index warm only awaits it. The warm never touches the dev loop; a failure leaves search
        // degraded, not the server.
        if (catalogSearchIndex != null) {
            catalogSearchIndex.start();
        }
    }

    /**
     * The tools that answer from the fact store alone, over whichever store {@code stores} finds for
     * a call: this server's session's, or {@link AgentServer}'s, which has no dev session behind it.
     */
    static List<McpServerFeatures.SyncToolSpecification> storeTools(ToolStore stores) {
        return new ArrayList<>(List.of(
            statusTool(stores), catalogTablesTool(stores), catalogDescribeTool(stores), codeTool(stores),
            schemaTool(stores), diagnosticsTool(stores), diagnosticsAggregateTool(stores),
            StoreQueryTool.specification(stores)));
    }

    /**
     * Blocks until the catalog search index reaches a terminal warm state, or returns immediately
     * when the server is structured-only. A test affordance for deterministically driving the ready
     * arm; production drives the tool and reads the degradation message while warming.
     */
    void awaitRagWarm() {
        if (catalogSearchIndex != null) {
            catalogSearchIndex.awaitWarm();
        }
    }

    /** The bound local port (the ephemeral port under tests, {@code 8488} in production). */
    public int port() {
        return connector.getLocalPort();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        stop();
    }

    private void stop() {
        if (catalogSearchIndex != null) {
            try {
                catalogSearchIndex.close();
            } catch (RuntimeException e) {
                LOGGER.warn("graphitron:dev: error closing catalog search index: {}", e.getMessage());
            }
        }
        try {
            mcpServer.closeGracefully();
        } catch (RuntimeException e) {
            LOGGER.warn("graphitron:dev: error closing MCP server: {}", e.getMessage());
        }
        try {
            httpServer.stop();
        } catch (Exception e) {
            LOGGER.warn("graphitron:dev: error stopping MCP HTTP server: {}", e.getMessage());
        }
    }

    /**
     * The single argument-less {@code about} prompt: MCP-aware clients surface it as a slash
     * command (Claude Code: {@code /mcp__graphitron__about}) returning the bundled explainer.
     */
    private static McpServerFeatures.SyncPromptSpecification aboutPrompt(String aboutText) {
        var prompt = McpSchema.Prompt.builder("about")
            .description("Explains the graphitron project and the dev loop you are connected to.")
            .build();
        // The explainer is fixed, so build the immutable result once and hand the same instance back.
        var result = McpSchema.GetPromptResult.builder(List.of(
                new McpSchema.PromptMessage(
                    McpSchema.Role.USER,
                    McpSchema.TextContent.builder(aboutText).build())))
            .description("About graphitron")
            .build();
        return new McpServerFeatures.SyncPromptSpecification(prompt, (exchange, request) -> result);
    }

    /**
     * The liveness {@code status} tool: takes only {@code allGraphs} and reads the session graph's
     * lifecycle axes on every call, so the answer reflects the latest capture.
     *
     * <p>Reported on two orthogonal axes rather than a flattened tri-state:
     * {@code availability} ({@code Built} vs {@code Unavailable}) and {@code freshness}
     * ({@code Current} vs {@code Previous}, absent when unavailable). {@link SchemaLifecycle} owns
     * both derivations and every tool reporting them reads it, so the axes cannot fork between the
     * tool whose whole subject they are and the tools that carry them alongside a payload. Domain
     * counts (tables, references, diagnostics) are deliberately out of scope: the structured tools
     * own those wire schemas.
     */
    private static McpServerFeatures.SyncToolSpecification statusTool(ToolStore stores) {
        // The (name, inputSchema) builder overload is the non-deprecated entry point; the explicit
        // empty object schema is the no-argument input the MCP spec requires every tool to carry.
        var tool = McpSchema.Tool.builder("status", ToolStore.withGraph(Map.of("type", "object", "properties", Map.of(
                "allGraphs", Map.of("type", "boolean",
                    "description", "List slowestStatements across every graph the store holds rather "
                        + "than this session's graph alone, each naming its graph.")))))
            .title("Dev-loop status")
            .description("Reports that this MCP server is live, and the state of the graph's "
                + "captured facts on two axes: availability (Built once anything has captured the "
                + "graph, Unavailable before) and, when built, freshness (Current when the newest "
                + "read of the schema refused nothing, Previous when it refused and the tools are "
                + "answering from the last clean facts). report is Current, or Withheld when the "
                + "last round failed before it could report and its diagnostics were withheld rather "
                + "than shown on lines the edit moved. Also lists, as staleModules, the workspace "
                + "modules the run read stale: a module whose sources changed since it compiled, or "
                + "one read from its installed copy for want of output, whose names then read as not "
                + "found. Also lists, as configurationDefects, what is wrong with the graph's "
                + "configuration, each at the parameter it is about, such as <tenantColumn>, with its "
                + "code, severity and message; a warning the <lint> block silences is left out. "
                + "And, as slowestStatements, the relations the last finished capture spent "
                + "longest on, each a WRITE of a table or a READ of a table or view, with the gatherer, "
                + "its statements, rows, milliseconds running them and prepareMilliseconds H2 spent "
                + "parsing and planning them first: a stage's rule is evaluated inside the write "
                + "that stores it, or inside the read where a stage fetches its rule and inserts the "
                + "rows, so this is where a slow capture's time went, longest of the two together first; "
                + "allGraphs lists them across every graph the store holds.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("status", request.arguments(), open ->
                statusCall(open.handles(), McpWire.booleanArg(request.arguments(), "allGraphs"))))
            .build();
    }

    /**
     * One {@code status} call. The graph's axes are read through the graph's guarded door; the
     * slowest statements across every graph, where asked, in a read of their own before it, the
     * two never nesting on one connection. A store-wide read cannot meet an unfinished capture, so
     * its only refusal is an overrun budget, which fails the call as every tool's does.
     */
    static McpSchema.CallToolResult statusCall(Handles handles, boolean allGraphs) {
        if (!allGraphs) {
            return handles.with(store -> statusResult(store, (List<Map<String, Object>>) null),
                GraphitronMcpServer::statusUnanswered);
        }
        return switch (handles.slowestAcrossGraphs()) {
            case StoreAnswer.Answered<List<Map<String, Object>>> across -> handles.with(
                store -> statusResult(store, across.value()), GraphitronMcpServer::statusUnanswered);
            case StoreAnswer.Unanswered<List<Map<String, Object>>> refused ->
                DiagnosticFacets.unanswered("status", refused);
        };
    }

    /**
     * The {@code status} answer where the graph's read was refused. A capture under way or failed is
     * the one thing status exists to say rather than an error: liveness stands, and the capture's
     * progress, and where and why it failed if it did, is reported in place of the axes it keeps
     * from being read. A read out of budget is the error
     * every tool gives.
     */
    static McpSchema.CallToolResult statusUnanswered(StoreAnswer.Unanswered<McpSchema.CallToolResult> answer) {
        return switch (answer) {
            case StoreAnswer.OutOfBudget<McpSchema.CallToolResult> expired ->
                DiagnosticFacets.outOfBudget("status", expired);
            case StoreAnswer.Unfinished<McpSchema.CallToolResult> unfinished -> {
                var capture = new LinkedHashMap<String, Object>();
                capture.put("graph", unfinished.graphName());
                capture.put("lastStarted", unfinished.lastStarted().toString());
                if (unfinished.lastCompleted() != null) {
                    capture.put("lastCompleted", unfinished.lastCompleted().toString());
                }
                if (unfinished.stoppedAt() != null) {
                    capture.put("stoppedAt", unfinished.stoppedAt());
                }
                capture.put("failed", unfinished.failed());
                if (unfinished.failed()) {
                    capture.put("lastFailed", unfinished.lastFailed().toString());
                    capture.put("failure", unfinished.failure());
                }
                var fields = new LinkedHashMap<String, Object>();
                fields.put("toolsReady", true);
                fields.put("capture", capture);
                yield McpSchema.CallToolResult.builder()
                    .addTextContent("graphitron MCP server live; "
                        + DiagnosticFacets.captureState(unfinished)
                        + (unfinished.failed()
                            ? "; the store tools answer once a capture completes."
                            : ", so the store tools answer once the capture finishes."))
                    .structuredContent(fields)
                    .build();
            }
        };
    }

    /**
     * Answers the {@code status} call from the graph's lifecycle axes. {@code freshness} is omitted
     * (not null-valued) where nothing has captured the graph: there is no freshness of facts that
     * are not there.
     *
     * <p>The handle-less boot is the one arm this tool does not share with its store-backed
     * siblings, and it does not refuse. Liveness is the question a caller asks {@code status} first
     * and this call answering at all has settled it, so {@code toolsReady} stands and the axes are
     * omitted with the reason named. Reporting {@code Unavailable} instead would state a fact about
     * the store, that nothing has captured this graph, on the strength of having no store to ask.
     */
    static McpSchema.CallToolResult statusResult(StoreHandle storeHandle) {
        return statusResult(storeHandle, false);
    }

    /** {@link #statusResult(StoreHandle)}, with the slowest writes across every graph where asked. */
    static McpSchema.CallToolResult statusResult(StoreHandle storeHandle, boolean allGraphs) {
        return statusResult(storeHandle, allGraphs && storeHandle != null
            ? slowestStatements(storeHandle.dsl(), null) : null);
    }

    /**
     * {@link #statusResult(StoreHandle)}, naming {@code acrossGraphs} as the slowest statements
     * where it is not {@code null}, read across every graph by the caller, and the graph's own
     * otherwise.
     */
    static McpSchema.CallToolResult statusResult(
        StoreHandle storeHandle, List<Map<String, Object>> acrossGraphs
    ) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("toolsReady", true);
        if (storeHandle == null) {
            return McpSchema.CallToolResult.builder()
                .addTextContent("graphitron MCP server live; this server holds no fact store "
                    + "handle, so the schema axes cannot be read. A dev session (mvn graphitron:dev) "
                    + "always wires its session store handle in.")
                .structuredContent(Map.copyOf(fields))
                .build();
        }
        var lifecycle = SchemaLifecycle.read(storeHandle);
        fields.put("availability", lifecycle.availability());
        lifecycle.freshness().ifPresent(freshness -> fields.put("freshness", freshness));
        fields.put("report", lifecycle.report());
        String gloss;
        if (!lifecycle.captured()) {
            gloss = " (nothing has captured this graph yet).";
        } else if (lifecycle.refused()) {
            gloss = " (the newest read of the schema refused a source or the document; the tools "
                + "answer from the facts the store last transcribed, the last clean reading where a "
                + "file would not parse).";
        } else {
            gloss = ".";
        }
        if (lifecycle.withheld()) {
            gloss += " The last round failed before it could report, so its diagnostics are withheld"
                + " rather than shown on lines the edit has moved.";
        }
        var stale = staleModules(storeHandle);
        fields.put("staleModules", stale);
        var configuration = configurationDefects(storeHandle);
        fields.put("configurationDefects", configuration);
        fields.put("slowestStatements", acrossGraphs != null ? acrossGraphs
            : slowestStatements(storeHandle.dsl(), storeHandle.graphName()));
        String summary = "graphitron MCP server live; schema " + lifecycle.availability()
            + lifecycle.freshness().map(freshness -> "/" + freshness).orElse("") + gloss
            + (stale.isEmpty() ? "" : " " + stale.size() + " workspace module"
                + (stale.size() == 1 ? " was" : "s were") + " read stale, see staleModules.")
            + (configuration.isEmpty() ? "" : " The configuration has " + configuration.size() + " defect"
                + (configuration.size() == 1 ? "" : "s") + ", see configurationDefects.");
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(Map.copyOf(fields))
            .build();
    }

    /**
     * The relations {@code graphName}'s last finished capture spent longest on, written or read, or
     * across every graph's where it is {@code null}; see {@link WriteTimes}.
     */
    private static List<Map<String, Object>> slowestStatements(DSLContext dsl, String graphName) {
        return WriteTimes.slowest(dsl, graphName, SLOWEST_STATEMENTS).stream()
            .map(statement -> Map.<String, Object>of("graph", statement.graph(),
                "kind", statement.kind().name(), "relation", statement.relation(),
                "gatherer", statement.gatherer(), "statements", statement.statements(),
                "rows", statement.rows(), "milliseconds", statement.millis(),
                "prepareMilliseconds", statement.prepareMillis()))
            .toList();
    }

    /** How many of the slowest statements {@code status} names. */
    private static final int SLOWEST_STATEMENTS = 5;

    /**
     * The workspace modules the graph's run read stale, each with its defect code and the sentence
     * every reader says for it, the code's statement and the defect's detail; see
     * {@code graphitron_module_defect}.
     */
    static List<Map<String, Object>> staleModules(StoreHandle storeHandle) {
        var m = GRAPHITRON_MODULE_DEFECT;
        var t = GRAPHITRON_DEFECT_TYPE;
        var g = GRAPHITRON_DEFECT_DETAIL;
        return storeHandle.dsl()
            .select(m.COORDINATE, m.CODE, t.STATEMENT.concat(
                coalesce(inline(" (").concat(g.DETAIL, inline(")")), inline(""))))
            .from(m).join(t).on(t.CODE.eq(m.CODE))
            .leftJoin(g).on(g.GRAPH_NAME.eq(m.GRAPH_NAME), g.PLACE.eq(m.PLACE), g.CODE.eq(m.CODE),
                g.STAGE.eq(m.STAGE))
            .where(m.GRAPH_NAME.eq(storeHandle.graphName()))
            .orderBy(m.COORDINATE, m.SOURCE_NAME)
            .fetch(row -> Map.<String, Object>of("coordinate", row.value1(), "code", row.value2(),
                "message", row.value3()));
    }

    /**
     * What is wrong with the graph's configuration, each defect at the parameter it is about with its
     * code, severity and the sentence every reader says for it, the parameter, the code's statement
     * and the defect's detail, as the diagnostic view words it; a warning the {@code <lint>} block
     * silences is left out, as the view leaves it out. See {@code graphitron_configuration_defect}.
     */
    private static List<Map<String, Object>> configurationDefects(StoreHandle storeHandle) {
        var c = GRAPHITRON_CONFIGURATION_DEFECT;
        var t = GRAPHITRON_DEFECT_TYPE;
        var sc = GRAPHITRON_SUPPRESSED_DEFECT_CODE;
        var dsl = storeHandle.dsl();
        var parts = EntryDefectVerdict.parts(dsl, storeHandle.graphName());
        return dsl
            .selectDistinct(c.PLACE, c.CODE, t.SEVERITY, t.STATEMENT)
            .from(c).join(t).on(t.CODE.eq(c.CODE))
            .where(c.GRAPH_NAME.eq(storeHandle.graphName()))
            .andNotExists(org.jooq.impl.DSL.selectOne().from(sc)
                .where(sc.GRAPH_NAME.eq(c.GRAPH_NAME), sc.CODE.eq(c.CODE)))
            .orderBy(c.PLACE, c.CODE)
            .fetch(row -> {
                var detail = EntryDefectVerdict.detail(dsl, row.value2(),
                    parts.get(List.of(row.value1(), row.value2())));
                return Map.<String, Object>of("parameter", row.value1(), "code", row.value2(),
                    "severity", row.value3(), "message", row.value1() + ": " + row.value4()
                        + (detail == null ? "" : " (" + detail + ")"));
            });
    }

    /** Default {@code catalog.tables} page size: well under MCP response limits, paged by cursor. */
    private static final int DEFAULT_TABLES_LIMIT = 100;

    /**
     * {@code catalog.tables}: lists the database tables the schema wires to, as a query over the
     * {@code sql_table} census scoped to the session's graph. Paging is keyset on the
     * {@code (schema, name)} ordering, with a {@code nextCursor} until the last page, so the
     * ordering the page is drawn in is the cursor rather than an offset into it.
     */
    private static McpServerFeatures.SyncToolSpecification catalogTablesTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("catalog.tables", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "schema", Map.of("type", "string",
                        "description", "Filter to one schema (exact, case-insensitive)."),
                    "name", Map.of("type", "string",
                        "description", "Case-insensitive substring filter on the SQL table name."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum tables per page (default " + DEFAULT_TABLES_LIMIT + ")."),
                    "cursor", Map.of("type", "string",
                        "description", "Opaque page cursor from a prior call's nextCursor.")))))
            .title("List catalog tables")
            .description("Lists the database tables the GraphQL schema wires to, with optional "
                + "schema and SQL-name-substring filters, paged via an opaque cursor. Ordered by "
                + "schema then SQL name, which is also what the cursor is keyed by, so following a "
                + "cursor visits every table once. Each table "
                + "carries its schema, SQL name, and comment when jOOQ codegen captured one. SQL "
                + "names drive discovery; use catalog.describe for a single table's columns, keys, "
                + "indexes, and foreign keys.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("catalog.tables", request.arguments(), open ->
                open.handles().with(store -> catalogTablesResult(store, request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("catalog.tables", unanswered))))
            .build();
    }

    /**
     * A handle-less server refuses rather than answering an empty census, which would read as a
     * database with no tables. This is not the pre-capture case: a store with no {@code sql_table}
     * rows is an answer, and absence of rows is absence of tables.
     */
    static McpSchema.CallToolResult catalogTablesResult(StoreHandle store, Map<String, Object> args) {
        if (store == null) {
            return DiagnosticFacets.refusal("catalog.tables");
        }
        Optional<String> schema = McpWire.stringArg(args, "schema");
        Optional<String> name = McpWire.stringArg(args, "name");
        int limit = McpWire.intArg(args, "limit", DEFAULT_TABLES_LIMIT);
        if (limit < 1) limit = DEFAULT_TABLES_LIMIT;

        var page = CatalogQueries.tables(
            store, schema, name, McpWire.stringArg(args, "cursor"), limit);

        var tableList = new ArrayList<Map<String, Object>>(page.entries().size());
        for (var t : page.entries()) {
            var entry = new LinkedHashMap<String, Object>();
            entry.put("schema", t.schema());
            entry.put("name", t.name());
            McpWire.putIfNotNull(entry, "comment", t.comment());
            tableList.add(entry);
        }

        var fields = new LinkedHashMap<String, Object>();
        fields.put("tables", tableList);
        page.nextCursor().ifPresent(c -> fields.put("nextCursor", c));

        String summary = "catalog.tables: " + page.total() + " table(s)"
            + schema.map(s -> " in schema '" + s + "'").orElse("")
            + name.map(n -> " matching '" + n + "'").orElse("")
            + "; showing " + page.entries().size()
            + (page.nextCursor().isPresent() ? " (more available)" : "") + ".";
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(fields)
            .build();
    }

    /**
     * {@code catalog.describe}: one table's columns, keys, indexes, and foreign keys, read from the
     * store on every call. An unqualified name two schemas carry returns a structured
     * {@code ambiguous} result; an unknown name returns {@code notFound}.
     *
     * <p>Takes both the handle and the reader because it needs one thing from each: the graph whose
     * partition the answer is confined to, and a connection the answer's several queries can share one
     * transaction on. It refuses when either is absent, the reader being the thing it answers through
     * and the handle being what says which module's catalog it would have described.
     */
    private static McpServerFeatures.SyncToolSpecification catalogDescribeTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("catalog.describe", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "table", Map.of("type", "string",
                        "description", "Bare or schema-qualified SQL table name (e.g. \"film\" or \"public.film\")."),
                    "schema", Map.of("type", "string",
                        "description", "Schema for the table; the alternative to inline qualification.")),
                "required", List.of("table"))))
            .title("Describe a catalog table")
            .description("Describes one database table: columns (SQL and Java names, SQL types, "
                + "nullability, and comments where the database declares them) in table-definition "
                + "order, the primary key, every unique key the database declares, indexes, and "
                + "foreign keys in and out (with their column pairs). "
                + "Foreign-key endpoints name neighbouring tables by their schema-qualified SQL name. "
                + "Column comments appear only when codegen ran with comments enabled; their absence "
                + "reflects codegen configuration, not a missing database comment. An ambiguous "
                + "unqualified name returns the candidate schemas to re-call qualified.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("catalog.describe", request.arguments(), open ->
                open.handles().with(store -> catalogDescribeResult(store, open.reader(), request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("catalog.describe", unanswered))))
            .build();
    }

    static McpSchema.CallToolResult catalogDescribeResult(
        StoreHandle store, StoreReader reader, Map<String, Object> args
    ) {
        if (store == null || reader == null) {
            return DiagnosticFacets.refusal("catalog.describe");
        }
        String table = McpWire.stringArg(args, "table").orElse("");
        Optional<String> schema = McpWire.stringArg(args, "schema");

        CatalogQueries.TableResolution resolution;
        switch (CatalogQueries.describe(reader, store.graphName(), table, schema)) {
            case StoreAnswer.Answered<CatalogQueries.TableResolution> read -> resolution = read.value();
            // Never the notFound arm: an agent told a table is not in the catalog stops looking for
            // it, and a read that ran out of budget said nothing about whether it is there.
            case StoreAnswer.OutOfBudget<CatalogQueries.TableResolution> expired -> {
                return DiagnosticFacets.outOfBudget("catalog.describe", expired);
            }
            case StoreAnswer.Unfinished<CatalogQueries.TableResolution> unfinished -> {
                return DiagnosticFacets.unfinished("catalog.describe", unfinished);
            }
        }

        var fields = new LinkedHashMap<String, Object>();
        String summary = switch (resolution) {
            case CatalogQueries.TableResolution.Resolved r -> {
                fields.put("resolution", "resolved");
                mapResolvedTable(fields, r.table());
                yield "catalog.describe: " + r.table().qualifiedName() + " ("
                    + r.table().columns().size() + " column(s)).";
            }
            case CatalogQueries.TableResolution.Ambiguous a -> {
                fields.put("resolution", "ambiguous");
                fields.put("schemas", a.schemas());
                yield "catalog.describe: table '" + table + "' is ambiguous, carried by schemas "
                    + a.schemas() + "; re-call qualified (e.g. \"" + a.schemas().get(0) + "." + table + "\").";
            }
            case CatalogQueries.TableResolution.NotFound ignored -> {
                fields.put("resolution", "notFound");
                fields.put("table", table);
                yield "catalog.describe: table '" + table + "' was not found in the catalog.";
            }
        };
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(fields)
            .build();
    }

    /**
     * Maps a described table onto the {@code catalog.describe} structured fields. A {@code null}
     * comment is a slot the entry omits rather than an empty string on the wire, the census writing
     * {@code NULL} precisely so a reader can tell a blank comment from an absent one.
     */
    private static void mapResolvedTable(Map<String, Object> fields, CatalogQueries.TableDetail table) {
        fields.put("schema", table.schema());
        fields.put("name", table.name());
        McpWire.putIfNotNull(fields, "comment", table.comment());

        var columns = new ArrayList<Map<String, Object>>(table.columns().size());
        for (var c : table.columns()) {
            var col = new LinkedHashMap<String, Object>();
            col.put("sqlName", c.sqlName());
            col.put("javaName", c.javaName());
            col.put("sqlType", c.sqlType());
            col.put("nullable", c.nullable());
            McpWire.putIfNotNull(col, "comment", c.comment());
            columns.add(col);
        }
        fields.put("columns", columns);

        table.primaryKey().ifPresent(pk -> fields.put("primaryKey", mapKey(pk)));
        fields.put("uniqueKeys", table.uniqueKeys().stream().map(GraphitronMcpServer::mapKey).toList());
        fields.put("indexes", table.indexes().stream()
            .map(i -> Map.<String, Object>of("name", i.name(), "columns", i.columns()))
            .toList());

        var foreignKeys = new LinkedHashMap<String, Object>();
        foreignKeys.put("outgoing", table.outgoing().stream()
            .map(fk -> mapForeignKey(fk, "targetTable"))
            .toList());
        foreignKeys.put("incoming", table.incoming().stream()
            .map(fk -> mapForeignKey(fk, "sourceTable"))
            .toList());
        fields.put("foreignKeys", foreignKeys);
    }

    /**
     * One foreign key's wire entry. The neighbour's slot is named by the direction, an outgoing key
     * reporting what it targets and an incoming one what declares it, which is the one thing the two
     * directions do not share.
     *
     * <p>The two column arrays are this entry's transposition of the read's column pairs, taken here
     * because the wire asks for two arrays and the read guarantees a pairing. Every pair contributes to
     * both arrays at the same index, so the two cannot come out of step.
     */
    private static Map<String, Object> mapForeignKey(
        CatalogQueries.ForeignKeyEntry fk, String neighbourSlot
    ) {
        var m = new LinkedHashMap<String, Object>();
        m.put("constraintName", fk.constraintName());
        m.put(neighbourSlot, fk.otherTable());
        m.put("columns", fk.columnPairs().stream()
            .map(CatalogQueries.ColumnPair::column).toList());
        m.put("targetColumns", fk.columnPairs().stream()
            .map(CatalogQueries.ColumnPair::targetColumn).toList());
        return m;
    }

    private static Map<String, Object> mapKey(CatalogQueries.KeyEntry key) {
        var m = new LinkedHashMap<String, Object>();
        m.put("constraintName", key.constraintName());
        m.put("columns", key.columns());
        return m;
    }

    // ---- code tool ----

    /**
     * {@code code}: the consumer Java the schema binds to, read off the {@code code_} classpath reading
     * and the {@code java_} declaration family. One tool over one census with a {@code kind} selector,
     * where three tools once shared one argument schema and differed by a predicate each.
     *
     * <p>Takes both the handle and the reader, on {@code catalog.describe}'s terms: the graph whose
     * partition the census read is confined to, and a connection two statements can share.
     */
    private static McpServerFeatures.SyncToolSpecification codeTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("code", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "kind", Map.of("type", "string",
                        "enum", List.of("service", "condition"),
                        "description", "What to look for: service (classes declaring a @service "
                            + "candidate) or condition (classes declaring a @condition candidate)."),
                    "name", Map.of("type", "string",
                        "description", "Case-insensitive substring filter on the class FQN."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum classes per page (default "
                            + CodeQueries.DEFAULT_LIMIT + ")."),
                    "cursor", Map.of("type", "string",
                        "description", "Opaque page cursor from a prior call's nextCursor.")),
                "required", List.of("kind"))))
            .title("List consumer Java classes")
            .description("Lists the consumer Java classes on the compile classpath, selected by kind: "
                + "service, condition, or record. Each entry is one class with its public methods "
                + "(name, declared return type, parameters) carrying stable method-ref IDs "
                + "(fqcn#method/arity) and its record components, so a class that is more than one of "
                + "those answers once with all of it. kind=condition narrows the method list to the "
                + "Condition-returning methods, matched on the un-erased return type so a consumer's "
                + "own type named Condition is not mistaken for one. Types are the declared forms, so "
                + "a container's element type survives. Classes and methods carry their source "
                + "location and doc comment where a parsed .java declares them; locationStatus names "
                + "the other outcomes (notIndexed: no source walk reached the class; notDeclared: the "
                + "class is parsed and does not declare that method; ambiguous: more than one "
                + "declaration answers to the name), none of which is an error. Ordered by class name, "
                + "which is also what the cursor is keyed by.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("code", request.arguments(), open ->
                open.handles().with(store -> codeResult(store, open.reader(), request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("code", unanswered))))
            .build();
    }

    /**
     * Maps one {@code code} page onto the wire. A store-less server refuses rather than answering an
     * empty census, an empty class list reading identically to a classpath with nothing on it.
     */
    static McpSchema.CallToolResult codeResult(
        StoreHandle store, StoreReader reader, Map<String, Object> args
    ) {
        if (store == null || reader == null) {
            return DiagnosticFacets.refusal("code");
        }
        var kind = CodeQueries.Kind.parse(McpWire.stringArg(args, "kind").orElse(null));
        if (kind.isEmpty()) {
            return DiagnosticFacets.error("code: the kind argument is required and names one of "
                + CodeQueries.Kind.spellings() + ".");
        }
        Optional<String> name = McpWire.stringArg(args, "name");
        int limit = McpWire.intArg(args, "limit", CodeQueries.DEFAULT_LIMIT);
        if (limit < 1) limit = CodeQueries.DEFAULT_LIMIT;

        return switch (CodeQueries.read(reader, store.graphName(), kind.get(), name,
            McpWire.stringArg(args, "cursor"), limit)) {
            case StoreAnswer.Answered<CodeQueries.CodeAnswer> read ->
                renderCode(read.value(), kind.get(), name);
            // An empty class list would read as a classpath holding nothing of that kind, which is
            // the conclusion a caller must not be allowed to draw from a read that never finished.
            case StoreAnswer.OutOfBudget<CodeQueries.CodeAnswer> expired ->
                DiagnosticFacets.outOfBudget("code", expired);
            case StoreAnswer.Unfinished<CodeQueries.CodeAnswer> unfinished ->
                DiagnosticFacets.unfinished("code", unfinished);
        };
    }

    /** Maps one answered census page onto the wire, beside what the declaration family said. */
    private static McpSchema.CallToolResult renderCode(
        CodeQueries.CodeAnswer answer, CodeQueries.Kind kind, Optional<String> name
    ) {
        var page = answer.page();

        var classes = new ArrayList<Map<String, Object>>(page.classes().size());
        for (var c : page.classes()) {
            classes.add(mapCodeClass(c, answer.declarations()));
        }

        var fields = new LinkedHashMap<String, Object>();
        fields.put("classes", classes);
        page.nextCursor().ifPresent(c -> fields.put("nextCursor", c));

        String summary = "code: " + page.total() + " " + kind.name().toLowerCase(Locale.ROOT)
            + " class(es)" + name.map(n -> " matching '" + n + "'").orElse("")
            + "; showing " + page.classes().size()
            + (page.nextCursor().isPresent() ? " (more available)" : "") + ".";
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(fields)
            .build();
    }

    /**
     * One class's wire entry: what the census says it declares, with the declaration family's answer
     * written onto the class and onto each method.
     */
    private static Map<String, Object> mapCodeClass(
        CodeQueries.ClassEntry entry, CodeQueries.Declarations declarations
    ) {
        var m = new LinkedHashMap<String, Object>();
        m.put("classRef", entry.className());
        m.put("className", entry.className());
        writeDeclaration(m, declarations.ofClass(entry.className()));

        var methods = new ArrayList<Map<String, Object>>(entry.methods().size());
        for (var method : entry.methods()) {
            int arity = method.parameters().size();
            var mm = new LinkedHashMap<String, Object>();
            mm.put("methodRef", McpWire.methodRef(entry.className(), method.name(), arity));
            mm.put("name", method.name());
            mm.put("returnType", method.returnType());
            mm.put("parameters", method.parameters().stream().map(p -> {
                var pm = new LinkedHashMap<String, Object>();
                // Absent where the class was compiled without -parameters; never synthesised.
                McpWire.putIfNotNull(pm, "name", p.name());
                pm.put("type", p.type());
                return pm;
            }).toList());
            writeDeclaration(mm, declarations.ofMethod(entry.className(), method.name(), arity));
            methods.add(mm);
        }
        m.put("methods", methods);

        m.put("components", entry.components().stream()
            .map(c -> Map.<String, Object>of("name", c.name(), "type", c.type()))
            .toList());
        return m;
    }

    /**
     * Writes a declaration outcome onto a wire entry: {@code location} and {@code description} where a
     * source declares it, and a {@code locationStatus} marker on each of the other outcomes so an agent
     * can tell a source walk that has not caught up from a method the source genuinely does not declare.
     * Exhaustive over the {@link CodeQueries.Declaration} permits.
     */
    private static void writeDeclaration(Map<String, Object> entry, CodeQueries.Declaration declaration) {
        switch (declaration) {
            case CodeQueries.Declaration.Declared d -> {
                McpWire.putPosition(entry, "location", d.position());
                if (d.position().isEmpty()) entry.put("locationStatus", "notPositioned");
                if (!d.javadoc().isBlank()) entry.put("description", d.javadoc());
            }
            case CodeQueries.Declaration.Ambiguous ignored -> entry.put("locationStatus", "ambiguous");
            case CodeQueries.Declaration.NotDeclared ignored -> entry.put("locationStatus", "notDeclared");
            case CodeQueries.Declaration.NotIndexed ignored -> entry.put("locationStatus", "notIndexed");
        }
    }

    // ---- schema tool ----

    /**
     * {@code schema}: the graph's SDL coordinates and what the store made of them, read live on every
     * call. Per coordinate: what claims it, what it binds (table, column, class and its members, join
     * path, method, participants), what conflicts on it, and every site it is declared at.
     *
     * <p>The reader as well as the handle, an answer here being one statement per grain. The
     * lifecycle axes are one more statement inside the same read, and they say how current the facts
     * behind the answer are without deciding whether there is one.
     */
    private static McpServerFeatures.SyncToolSpecification schemaTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("schema", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "type", Map.of("type", "string",
                        "description", "Narrow to one SDL type, returning its fields in full."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum types per page (default " + SchemaView.DEFAULT_LIMIT + ")."),
                    "cursor", Map.of("type", "string",
                        "description", "Opaque page cursor from a prior call's nextCursor.")))))
            .title("Describe the schema")
            .description("Lists the GraphQL types this graph declares, paged via an opaque cursor; "
                + "pass type to narrow to one. Each entry answers five questions about the type and "
                + "about every Type.field coordinate on it: which classifier claims it and whether a "
                + "directive or a structural reading decided that, what it binds (the catalog table, "
                + "the column, the backing class and its member names, the join path a @reference "
                + "walks, the consumer method a @service / @externalField / @condition names, an "
                + "abstract type's participants), whether a classification was DEMANDED of it or it is "
                + "EXEMPT and under which rule, which directives conflict on it, and every site it is "
                + "declared or extended at. A slot is present when the store holds a row for it and "
                + "absent when it does not. Reports how current the facts behind the answer are.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("schema", request.arguments(), open ->
                open.handles().with(store -> SchemaView.schemaResult(store, open.reader(), request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("schema", unanswered))))
            .build();
    }

    // ---- diagnostics tool ----

    /**
     * {@code diagnostics}: the current diagnostics as a projection of the fact store's
     * {@code diagnostic} view, read through the session's {@link StoreHandle} and scoped to its
     * graph, with the {@link SchemaLifecycle} axes reported alongside so an agent can tell
     * whether the diagnostics are current relative to the schema it just read. The
     * {@code where} filter shares {@code diagnostics.aggregate}'s dimension vocabulary and
     * null-safe translation, so an aggregate group's key is this tool's exact drill-down.
     */
    private static McpServerFeatures.SyncToolSpecification diagnosticsTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("diagnostics", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "severity", Map.of("type", "string",
                        "description", "Filter to one severity: \"error\" or \"warning\"."),
                    "coordinate", Map.of("type", "string",
                        "description", "Filter to one schema coordinate (a type name or Type.field)."),
                    "where", Map.of("type", "object",
                        "description", "Filter on the diagnostics.aggregate dimensions, e.g. "
                            + "{\"attemptKind\": \"COLUMN\", \"attempt\": \"id\"}. Null-safe: a null "
                            + "value selects the rows where that dimension is absent. Paste an "
                            + "aggregate group's key here to read exactly that group's entries."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum entries per page (default " + DiagnosticsTool.DEFAULT_LIMIT + ")."),
                    "cursor", Map.of("type", "string",
                        "description", "Opaque page cursor from a prior call's nextCursor.")))))
            .title("List schema diagnostics")
            .description("Lists the current diagnostics (severity, source, coordinate, message, "
                + "rejection kind, location), paged via an opaque cursor, with optional severity and "
                + "coordinate filters plus a where filter over the same dimensions "
                + "diagnostics.aggregate groups on, so a group's key reads back exactly that "
                + "group's entries. Each entry carries a source: \"schema\" for validation "
                + "rejections, \"compile\" for graphitron:dev generated-code compile errors. A stored "
                + "defect also carries its defectCode, a reference link to its entry in the "
                + "defects reference, and the guidance saying how to fix it or what to write "
                + "instead, with guidanceReviewed false where that guidance is still best "
                + "effort. Reports "
                + "the snapshot's availability and freshness alongside so you can tell whether the "
                + "diagnostics are current relative to the schema. Closes the authoring loop: edit, "
                + "then read your own diagnostics back. When the count runs past a page, start with "
                + "diagnostics.aggregate instead.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("diagnostics", request.arguments(), open ->
                open.handles().with(store -> DiagnosticsTool.diagnosticsResult(store, request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("diagnostics", unanswered))))
            .build();
    }

    /**
     * {@code diagnostics.aggregate}: counts over the same {@code diagnostic} view, grouped by
     * the closed dimension vocabulary, returning no entries at all. The zero-argument call is
     * the triage preset (the actionable / deferred headline with kind sub-counts); everything
     * else is composed from {@code groupBy} / {@code where}. The dimension gloss in the
     * description renders from the declared typed-key / location-derived partition, so the
     * documentation cannot drift from the enum.
     */
    private static McpServerFeatures.SyncToolSpecification diagnosticsAggregateTool(ToolStore stores) {
        var tool = McpSchema.Tool.builder("diagnostics.aggregate", ToolStore.withGraph(Map.of(
                "type", "object",
                "properties", Map.of(
                    "groupBy", Map.of("type", "array",
                        "items", Map.of("type", "string",
                            "enum", DiagnosticFacets.Dimension.wireNames()),
                        "description", "Ordered dimensions forming the composite group key. "
                            + "Omit for the triage preset (actionable, kind)."),
                    "where", Map.of("type", "object",
                        "description", "Filter on the same dimensions, e.g. {\"source\": \"schema\", "
                            + "\"directory\": \"file:///…/features\"}. Null-safe: a null value "
                            + "selects the rows where that dimension is absent."),
                    "minCount", Map.of("type", "integer",
                        "description", "Tail threshold: groups below it are elided and reported "
                            + "in the elision accounting, never silently dropped (default 1)."),
                    "examples", Map.of("type", "integer",
                        "description", "Example coordinates and files per group (default "
                            + DiagnosticFacets.DEFAULT_EXAMPLES + ", max "
                            + DiagnosticFacets.MAX_EXAMPLES + ")."),
                    "orderBy", Map.of("type", "string",
                        "enum", DiagnosticFacets.Ordering.wireNames(),
                        "description", "\"count\" (default, largest first) or \"key\"; any other "
                            + "value is refused rather than read as the default."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum groups returned (default "
                            + DiagnosticFacets.DEFAULT_GROUP_LIMIT + ", capped at "
                            + DiagnosticFacets.MAX_GROUP_LIMIT + "); elided groups are counted, "
                            + "never silently dropped.")))))
            .title("Aggregate schema diagnostics")
            .description("Counts diagnostics grouped by the dimensions you name, and returns no "
                + "entries, so the result stays small however broken the schema is. Call it with "
                + "no arguments for the triage view: how much of the schema you can fix yourself, "
                + "and how much is shapes graphitron does not generate yet. Then set groupBy to "
                + "pivot on your own question. Every group carries an exact count, a few example "
                + "coordinates, and the files it spans. When minCount or limit elides groups, the "
                + "response says how many were elided and their combined count, so a truncated "
                + "aggregate never reads as complete. Filter with where on the same dimensions you "
                + "group on, then hand a group's key to the diagnostics tool to read that group's "
                + "entries without paging the rest. " + DiagnosticFacets.dimensionGloss())
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.call("diagnostics.aggregate", request.arguments(), open ->
                open.handles().with(store -> DiagnosticFacets.aggregateResult(store, request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("diagnostics.aggregate", unanswered))))
            .build();
    }

    // ---- catalog.search (semantic catalog discovery) ----

    /** Default {@code catalog.search} top-k: semantic discovery is "find the table I can't name", not enumeration. */
    private static final int DEFAULT_SEARCH_LIMIT = 10;

    /**
     * {@code catalog.search}: fuzzy, semantic discovery over the database catalog by names and
     * comments. The semantic counterpart to {@code catalog.tables} / {@code catalog.describe}: those
     * answer "describe the table I named", this answers "find the table I can only describe". Drives
     * the self-observing {@link #catalogSearchIndex}, which composes its corpus from the same census
     * those two read and refreshes its persisted Lucene index when the content changes. Hits return by
     * the same schema-qualified SQL id {@code catalog.describe} accepts, so discovery hands off to
     * description.
     */
    private McpServerFeatures.SyncToolSpecification catalogSearchTool(
        Handles handles, StoreReader reader
    ) {
        var tool = McpSchema.Tool.builder("catalog.search", Map.of(
                "type", "object",
                "properties", Map.of(
                    "query", Map.of("type", "string",
                        "description", "Natural-language description of the data you are looking for."),
                    "limit", Map.of("type", "integer",
                        "description", "Maximum tables to return (default " + DEFAULT_SEARCH_LIMIT + ").")),
                "required", List.of("query")))
            .title("Search the catalog semantically")
            .description("Fuzzy, semantic discovery over the database catalog by table and column "
                + "names and comments. Ask in natural language (\"where are customer addresses "
                + "stored?\") and get back the most relevant tables ranked by similarity, each by its "
                + "schema-qualified SQL name; feed a hit's id straight into catalog.describe for the "
                + "full column / key / foreign-key detail. Semantic search is much stronger when your "
                + "jOOQ codegen captured table and column comments; without them it works on names "
                + "alone. The index warms in the background at dev startup and refreshes after a "
                + "schema change; a search during a refresh reports that it is warming and points you "
                + "at the structured catalog.* tools meanwhile.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) ->
                handles.with(
                    store -> catalogSearchResult(catalogSearchIndex, store, reader, request.arguments()),
                    unanswered -> DiagnosticFacets.unanswered("catalog.search", unanswered)))
            .build();
    }

    /**
     * The two absences are different answers, and the order is what makes them so. No store is a
     * refusal: the corpus is the census, so an index over no census is not an index that will be ready
     * shortly, and reporting the warming degradation there would tell an agent to try again on a
     * server where retrying cannot help. No RAG over a store that is present is the warming
     * degradation, which is the honest reading of an index that has nothing to rank with, and it
     * routes to the structured catalog tools that can answer from the same rows.
     */
    static McpSchema.CallToolResult catalogSearchResult(
        CatalogSearchIndex index, StoreHandle store, StoreReader reader, Map<String, Object> args
    ) {
        if (store == null || reader == null) {
            return DiagnosticFacets.refusal("catalog.search");
        }
        if (index == null) {
            // No RAG wired (the structured-tool tests): the tool is advertised but degrades,
            // mirroring docs.search, so an agent falls back to the structured catalog.* tools.
            return McpSchema.CallToolResult.builder()
                .addTextContent(WarmState.degradationMessage(new WarmState.Warming<>()))
                .structuredContent(Map.of("status", "warming", "results", List.of()))
                .build();
        }
        Optional<String> query = McpWire.stringArg(args, "query");
        if (query.isEmpty()) {
            return McpSchema.CallToolResult.builder()
                .addTextContent("catalog.search: a non-empty 'query' argument is required.")
                .structuredContent(Map.of("status", "invalid", "results", List.of()))
                .build();
        }
        int limit = McpWire.intArg(args, "limit", DEFAULT_SEARCH_LIMIT);
        if (limit < 1) {
            limit = DEFAULT_SEARCH_LIMIT;
        }
        return switch (index.search(query.get(), limit)) {
            case CatalogSearchIndex.SearchOutcome.Hits hits -> catalogSearchHits(query.get(), hits.hits());
            case CatalogSearchIndex.SearchOutcome.Degraded degraded -> McpSchema.CallToolResult.builder()
                .addTextContent(degraded.message())
                .structuredContent(Map.of("status", degraded.status(), "results", List.of()))
                .build();
        };
    }

    /**
     * Maps ranked hits onto the {@code catalog.search} result: each hit carries its stable
     * {@code schema.table} id (split back into {@code schema} / {@code name} for convenience), the
     * comment when codegen captured one, and the fused RRF score surfaced verbatim.
     */
    private static McpSchema.CallToolResult catalogSearchHits(String query, List<EmbeddingStore.Hit> hits) {
        var results = new ArrayList<Map<String, Object>>(hits.size());
        for (var hit : hits) {
            String[] qualified = McpWire.splitQualifiedTable(hit.id());
            var entry = new LinkedHashMap<String, Object>();
            entry.put("id", hit.id());
            entry.put("schema", qualified[0]);
            entry.put("name", qualified[1]);
            if (hit.payload() != null && !hit.payload().isBlank()) {
                entry.put("comment", hit.payload());
            }
            entry.put("score", hit.score());
            results.add(entry);
        }
        var fields = new LinkedHashMap<String, Object>();
        fields.put("status", "ready");
        fields.put("results", results);
        String summary = "catalog.search: " + hits.size() + " table(s) for \"" + query + "\""
            + (hits.isEmpty() ? "" : "; top match " + hits.get(0).id()) + ".";
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(fields)
            .build();
    }

    // ---- store.console (SQL against the fact store, over the wire) ----

    /**
     * {@code store.console}: the connection coordinates of the dev session's read-only SQL console
     * onto its own fact store, as fields. The fixed tools answer the questions somebody wrote in
     * advance; this one is the door to the questions nobody did, over the same rows every other tool
     * reads.
     *
     * <p>Advertised on every boot, in {@code catalog.search}'s shape rather than {@code execute}'s.
     * An absent tool teaches an agent nothing; a tool that answers {@code disabled} with the command
     * that enables it lets the agent tell its human what to restart with.
     *
     * <p>Deliberately not folded into {@code status}. That tool reports the graph's fact
     * availability and freshness, and connection coordinates for a different protocol are an
     * unrelated answer that would widen a routinely-called tool for no reason.
     */
    private static McpServerFeatures.SyncToolSpecification storeConsoleTool(
        StoreConsole.Coordinates coordinates
    ) {
        var tool = McpSchema.Tool.builder("store.console",
                Map.of("type", "object", "properties", Map.of()))
            .title("Fact-store SQL console")
            .description("Returns the connection coordinates of this dev session's read-only SQL "
                + "console onto its own fact store, as fields (host, port, user, passwordFile, "
                + "database) plus a ready-to-run connectCommand, so there is nothing to parse. The "
                + "password is minted per session and is not in this answer: passwordFile is a "
                + "libpq password file only the session's owner can read, which connectCommand "
                + "already names as PGPASSFILE. Run SQL there "
                + "for a question the other tools do not answer, or for a result larger than a tool "
                + "response should carry; it is the same facts they read, live. The client is psql: "
                + "the server speaks the PostgreSQL wire protocol but JDBC drivers cannot connect to "
                + "it, and psql's backslash commands are unimplemented, so introspect through "
                + "information_schema (its identifiers are upper-case). The client may SELECT and "
                + "nothing else: writes, DDL, file functions and CREATE ALIAS are refused. The "
                + "console is off unless the developer turned it on, in "
                + "which case this answers status=disabled and names the command that starts one. "
                + "The port and the password file are fresh per session, so re-read these "
                + "coordinates after a restart "
                + "rather than caching them. Takes no arguments.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> storeConsoleResult(coordinates))
            .build();
    }

    /**
     * The two arms. No coordinates is not a refusal in the store-backed tools' sense: nothing is
     * missing that should be there, the console is simply off, and the useful answer is the command
     * that turns it on.
     */
    static McpSchema.CallToolResult storeConsoleResult(StoreConsole.Coordinates coordinates) {
        if (coordinates == null) {
            return McpSchema.CallToolResult.builder()
                .addTextContent("store.console: this dev session has no fact-store console. It is "
                    + "off by default; ask the developer to restart the session with: "
                    + ENABLE_STORE_CONSOLE)
                .structuredContent(Map.of("status", "disabled", "enableWith", ENABLE_STORE_CONSOLE))
                .build();
        }
        var fields = new LinkedHashMap<String, Object>();
        fields.put("status", "up");
        fields.put("host", coordinates.host());
        fields.put("port", coordinates.port());
        fields.put("user", coordinates.user());
        // The file's path and never its contents: this endpoint answers whoever reaches its port,
        // and the file answers only the session's owner.
        fields.put("passwordFile", coordinates.passwordFile());
        fields.put("database", coordinates.database());
        fields.put("relations", coordinates.relations());
        // The same string the session printed for its developer, carried rather than reassembled, so
        // an agent that shells out runs exactly the line that was measured to work.
        fields.put("connectCommand", coordinates.connectCommand());
        return McpSchema.CallToolResult.builder()
            .addTextContent("store.console: read-only console up on " + coordinates.host() + ":"
                + coordinates.port() + " over " + coordinates.relations() + " relations.")
            .structuredContent(Map.copyOf(fields))
            .build();
    }

    // ---- directives resource ----

    /**
     * The {@code directives} resource: the directive-vocabulary cheat-sheet, one statement over the
     * graph's captured directive definitions. A resource, not a tool, because the directive grammar
     * is shape, not state. Re-reads reflect the latest capture; a store holding no definitions
     * reports that rather than answering with a partial vocabulary.
     */
    private static McpServerFeatures.SyncResourceSpecification directivesResource(Handles handles) {
        return new McpServerFeatures.SyncResourceSpecification(
            DirectivesResource.resource(),
            (exchange, request) -> handles.with(DirectivesResource::read, unanswered -> {
                throw new IllegalStateException(switch (unanswered) {
                    case StoreAnswer.OutOfBudget<?> expired ->
                        "the directives read ran out of its budget on " + expired.sql();
                    case StoreAnswer.Unfinished<?> unfinished ->
                        "the directives were not read: " + DiagnosticFacets.captureState(unfinished);
                });
            }));
    }

    /**
     * How a tool reaches the store for one call: a handle the caller fixed, or {@code null} where
     * there is no store, which the tools refuse; or a handle over a reader's own connection, in one
     * read transaction per call, for a store another thread writes.
     */
    interface Handles {

        /**
         * {@code body} over the call's handle, or {@code unanswered} where its read produced no
         * answer: it ran out of budget, or the graph's capture is unfinished.
         */
        <T> T with(Function<StoreHandle, T> body, Function<StoreAnswer.Unanswered<T>, T> unanswered);

        /**
         * The slowest statements across every graph the store holds, for {@code status} with
         * {@code allGraphs}: a read of the store as a whole, so it asks no graph's capture
         * progress. Empty where there is no store.
         */
        StoreAnswer<List<Map<String, Object>>> slowestAcrossGraphs();

        /** The names of the graphs the store holds, in order. Empty where there is no store. */
        StoreAnswer<List<String>> graphNames();

        /** The same store, read as {@code graphName}'s. */
        Handles forGraph(String graphName);

        static Handles fixed(StoreHandle handle) {
            return new Handles() {
                @Override
                public <T> T with(Function<StoreHandle, T> body, Function<StoreAnswer.Unanswered<T>, T> unanswered) {
                    return body.apply(handle);
                }

                @Override
                public StoreAnswer<List<Map<String, Object>>> slowestAcrossGraphs() {
                    return new StoreAnswer.Answered<>(
                        handle == null ? List.of() : slowestStatements(handle.dsl(), null));
                }

                @Override
                public StoreAnswer<List<String>> graphNames() {
                    return new StoreAnswer.Answered<>(handle == null ? List.of() : GraphsTool.names(handle.dsl()));
                }

                @Override
                public Handles forGraph(String graphName) {
                    return handle == null ? this : fixed(new StoreHandle(handle.dsl(), graphName));
                }
            };
        }

        static Handles reading(StoreReader reader, String graphName) {
            return new Handles() {
                @Override
                public <T> T with(Function<StoreHandle, T> body, Function<StoreAnswer.Unanswered<T>, T> unanswered) {
                    return switch (reader.read(graphName,
                            dsl -> body.apply(new StoreHandle(dsl, graphName)))) {
                        case StoreAnswer.Answered<T> answered -> answered.value();
                        case StoreAnswer.Unanswered<T> refused -> unanswered.apply(refused);
                    };
                }

                @Override
                public StoreAnswer<List<Map<String, Object>>> slowestAcrossGraphs() {
                    return reader.readStoreWide(dsl -> slowestStatements(dsl, null));
                }

                @Override
                public StoreAnswer<List<String>> graphNames() {
                    return reader.readStoreWide(GraphsTool::names);
                }

                @Override
                public Handles forGraph(String other) {
                    return reading(reader, other);
                }
            };
        }
    }

    /** What {@link #version()} answers where the server runs from unpackaged classes. */
    static final String UNPACKAGED = "dev";

    /**
     * This build's version, from the {@code pom.properties} Maven puts in the module's jar, or
     * {@value #UNPACKAGED} from {@code target/classes} under tests or an IDE. The handshake shows it,
     * and {@link AgentServer} names the plugin that captures for it by it.
     */
    static String version() {
        try (InputStream in = GraphitronMcpServer.class.getResourceAsStream(
                "/META-INF/maven/no.sikt/graphitron-mcp/pom.properties")) {
            if (in == null) {
                return UNPACKAGED;
            }
            var properties = new Properties();
            properties.load(in);
            return properties.getProperty("version", UNPACKAGED);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read this server's own version", e);
        }
    }

    /** Reads a bundled UTF-8 resource once at startup. A missing resource is a packaging error: fail loud. */
    static String loadResource(String path) {
        try (InputStream in = GraphitronMcpServer.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled MCP resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read bundled MCP resource: " + path, e);
        }
    }
}
