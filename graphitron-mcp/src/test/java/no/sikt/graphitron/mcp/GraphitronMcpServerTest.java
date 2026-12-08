package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.mcp.rag.AsyncWarm;
import no.sikt.graphitron.mcp.rag.Embedder;
import no.sikt.graphitron.mcp.rag.FakeEmbedder;
import no.sikt.graphitron.mcp.rag.RagConfig;
import no.sikt.graphitron.mcp.rag.docs.DocChunk;
import no.sikt.graphitron.mcp.rag.docs.DocsBundle;
import no.sikt.graphitron.mcp.rag.docs.DocsIndex;
import no.sikt.graphitron.mcp.rag.docs.DocsRag;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactStores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Boots a real {@link GraphitronMcpServer} on an ephemeral loopback port and drives it with the
 * MCP SDK's own Streamable HTTP client, asserting the contract end to end: the {@code initialize}
 * handshake carries the bundled instructions, the {@code about} prompt is advertised
 * argument-less and returns the bundled explainer, a taken port fails with an {@link IOException},
 * and the {@code tools} capability advertises the one liveness {@code status} tool whose
 * {@code tools/call} reports the store's lifecycle axes on both the {@code Unavailable} arm of a
 * graph nothing captured and the {@code Built} / {@code Current} arm of one a pass read clean.
 * Infrastructure-tier; mirrors
 * {@code DevServerTest}. The ephemeral port (never the hard-coded {@code 8488}) keeps parallel CI
 * runs from colliding.
 */
class GraphitronMcpServerTest {

    @Test
    void initializeReturnsBundledInstructions() throws Exception {
        try (var server = new GraphitronMcpServer(loopback(0));
             var client = connect(server.port())) {

            McpSchema.InitializeResult init = client.initialize();

            assertThat(init.instructions())
                .as("initialize handshake carries the bundled ambient instructions")
                .isNotNull();
            assertThat(init.instructions().strip())
                .isEqualTo(resource("/mcp/instructions.txt").strip());
            assertThat(init.serverInfo().name()).isEqualTo("graphitron");
        }
    }

    @Test
    void aboutPromptIsAdvertisedArgumentlessAndReturnsExplainer() throws Exception {
        try (var server = new GraphitronMcpServer(loopback(0));
             var client = connect(server.port())) {
            client.initialize();

            var prompts = client.listPrompts().prompts();
            assertThat(prompts).hasSize(1);
            var about = prompts.getFirst();
            assertThat(about.name()).isEqualTo("about");
            assertThat(about.arguments() == null || about.arguments().isEmpty())
                .as("the about prompt takes no arguments")
                .isTrue();

            var result = client.getPrompt(McpSchema.GetPromptRequest.builder("about").build());
            assertThat(result.messages()).hasSize(1);
            var content = result.messages().getFirst().content();
            assertThat(content).isInstanceOf(McpSchema.TextContent.class);
            assertThat(((McpSchema.TextContent) content).text())
                .isEqualTo(resource("/mcp/about.md"));
        }
    }

    @Test
    void bindingTakenPortFailsWithIoException() throws Exception {
        try (var first = new GraphitronMcpServer(loopback(0))) {
            int port = first.port();
            assertThatThrownBy(() -> new GraphitronMcpServer(loopback(port)))
                .isInstanceOf(IOException.class);
        }
    }

    @Test
    void statusToolIsAdvertisedAndReportsAGraphNothingHasCapturedAsUnavailable(@TempDir Path tmp)
        throws Exception {
        // The store holds a captured graph and the server is pointed at a different name, which is
        // the pre-capture state: a completed capture is what availability turns on, so a graph with
        // none is Unavailable and the freshness axis is absent rather than null-valued. That this
        // tool is advertised at all is asserted where the whole advertised surface is named, in
        // ServerInstructionsTest, rather than by a second hardcoded list here that would have to be
        // edited twice.
        try (var fixture = StoreFixture.ofSchema(tmp, "type Query { film: Int }");
             var server = new GraphitronMcpServer(loopback(0), null, null, null,
                 null, fixture.handleFor("never-captured"), fixture.reader());
             var client = connect(server.port())) {
            client.initialize();

            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name).contains("status");

            var result = client.callTool(McpSchema.CallToolRequest.builder("status").build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(result.content()).hasSize(1);
            assertThat(result.content().getFirst()).isInstanceOf(McpSchema.TextContent.class);

            assertThat(result.structuredContent()).isInstanceOf(Map.class);
            @SuppressWarnings("unchecked")
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat(structured)
                .containsEntry("toolsReady", true)
                .containsEntry("availability", "Unavailable")
                .doesNotContainKey("freshness");
        }
    }

    @Test
    void executeToolIsAdvertisedExactlyWhenADevDatabaseIsConfigured() throws Exception {
        // The degrade-gracefully posture, stronger than the RAG tools' advertised-but-degrading:
        // with no dev database the execute tool is simply absent (pinned by the named surface in
        // ServerInstructionsTest, which boots both arms); with one configured it appears.
        try (var server = new GraphitronMcpServer(loopback(0), null, null, null, executeConfig());
             var client = connect(server.port())) {
            client.initialize();

            var tools = client.listTools().tools();
            assertThat(tools).extracting(McpSchema.Tool::name).contains("execute");
        }
    }

    @Test
    void instructionsCarryTheExecuteTailExactlyWhenTheToolIsRegistered() throws Exception {
        // The ambient instructions are composed rather than read from one fixed resource, so the
        // execute routing sentence tracks that tool's conditional registration. The sibling
        // initializeReturnsBundledInstructions boots without a dev database and so pins the base arm
        // verbatim; this is the composed arm. ServerInstructionsTest pins what the prose has to cover.
        String tail = resource("/mcp/instructions-execute.txt").strip();

        try (var server = new GraphitronMcpServer(loopback(0));
             var client = connect(server.port())) {
            assertThat(client.initialize().instructions())
                .as("with no dev database the execute tail must not appear")
                .doesNotContain(tail);
        }
        try (var server = new GraphitronMcpServer(loopback(0), null, null, null, executeConfig());
             var client = connect(server.port())) {
            assertThat(client.initialize().instructions().strip())
                .as("with a dev database configured the base block carries the execute tail")
                .startsWith(resource("/mcp/instructions.txt").strip())
                .endsWith(tail);
        }
    }

    // ---- store.console ----

    /**
     * The whole point of this tool is that an agent reads values rather than parsing them, so each
     * coordinate is asserted as its own field. The connect command rides along for an agent that
     * shells out, and is the console's own string rather than one reassembled here, which is what
     * keeps the human's line and the agent's line from becoming two spellings.
     *
     * <p>The coordinates are hand-built. That they describe a live console is
     * {@code StoreConsoleTest}'s claim; this tier's subject is the wire shape.
     */
    @Test
    void storeConsoleReturnsEveryCoordinateAsItsOwnField() throws Exception {
        var coordinates = new no.sikt.graphitron.model.boot.StoreConsole.Coordinates(
            "127.0.0.1", 32973, "graphitron", "/tmp/graphitron-console-1.pgpass", "store", 219,
            "PGPASSFILE=/tmp/graphitron-console-1.pgpass psql -X -w -h 127.0.0.1 -p 32973 "
                + "-U graphitron -d store");
        try (var server = new GraphitronMcpServer(loopback(0), null, null, null, null, null, null,
                 coordinates);
             var client = connect(server.port())) {
            client.initialize();
            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name)
                .contains("store.console");

            var structured = structured(
                client.callTool(McpSchema.CallToolRequest.builder("store.console").build()));
            assertThat(structured)
                .containsEntry("status", "up")
                .containsEntry("host", "127.0.0.1")
                .containsEntry("port", 32973)
                .containsEntry("user", "graphitron")
                .containsEntry("passwordFile", "/tmp/graphitron-console-1.pgpass")
                .as("the endpoint answers whoever reaches it, so the password itself is never a field")
                .doesNotContainKey("password")
                .containsEntry("database", "store")
                .containsEntry("relations", 219)
                .containsEntry("connectCommand", coordinates.connectCommand())
                .doesNotContainKey("enableWith");
        }
    }

    /**
     * The disabled arm, which is the default one: the tool is present and says what to do rather
     * than absent and teaching an agent nothing. No connection field appears at all, so an agent
     * cannot read a placeholder as a port.
     */
    @Test
    void storeConsoleAnswersDisabledWithTheCommandThatEnablesIt() throws Exception {
        try (var server = new GraphitronMcpServer(loopback(0));
             var client = connect(server.port())) {
            client.initialize();
            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name)
                .contains("store.console");

            var structured = structured(
                client.callTool(McpSchema.CallToolRequest.builder("store.console").build()));
            assertThat(structured)
                .containsEntry("status", "disabled")
                .containsEntry("enableWith", GraphitronMcpServer.ENABLE_STORE_CONSOLE)
                .doesNotContainKeys("host", "port", "user", "passwordFile", "database",
                    "connectCommand");
        }
    }

    private static ExecuteTool.Config executeConfig() {
        return new ExecuteTool.Config(
            new DevQueryExecutor.Wiring("com.example", java.nio.file.Path.of("target/graphitron-classes"),
                List.of()),
            new DevQueryExecutor.DbConfig("jdbc:postgresql://localhost/dev", "dev", "dev", "POSTGRES", null),
            false);
    }

    @Test
    void statusToolReportsACleanCaptureAsBuiltAndCurrent(@TempDir Path tmp) throws Exception {
        // A capture that refused nothing: both SDL verdict relations are empty over this graph's
        // partition, and that emptiness is the freshness axis. The relations are written on every
        // pass, so it is "read clean" rather than "nothing looked yet".
        try (var fixture = StoreFixture.ofSchema(tmp, "type Query { film: Int }");
             var server = new GraphitronMcpServer(loopback(0), null, null, null,
                 null, fixture.handle(), fixture.reader());
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("status").build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);

            @SuppressWarnings("unchecked")
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat(structured)
                .containsEntry("toolsReady", true)
                .containsEntry("availability", "Built")
                .containsEntry("freshness", "Current");
        }
    }

    /**
     * The divergence this slice accepts rather than ports. A projection minted only on a successful
     * build had nothing to report on a first pass that met a refusal, so the incumbent answered
     * {@code Unavailable}; the store holds the last clean reading's facts, so the answer is
     * {@code Built} with the facts marked {@code Previous}. Both halves are real here: the surviving
     * source's coordinates are in the store and the refused one left a verdict row.
     */
    @Test
    void statusToolReportsARefusedNewestReadAsBuiltAndPrevious(@TempDir Path tmp) {
        try (var fixture = StoreFixture.ofRefusedSchema(tmp,
                "type Query { film: Film }\ntype Film { title: String }\n",
                "type Actor { name: String\n")) {
            var result = GraphitronMcpServer.statusResult(fixture.handle());
            var structured = structured(result);

            assertThat(structured)
                .containsEntry("toolsReady", true)
                .containsEntry("availability", "Built")
                .containsEntry("freshness", "Previous");
            assertThat(firstLine(result)).contains("refused a source or the document");

            // What Previous means, on a tool that carries a payload: the parseable source's
            // coordinates answer, marked as the facts from before the refusal rather than withheld.
            var schema = structured(schemaResult(fixture, Map.of()));
            assertThat(schema)
                .containsEntry("snapshotAvailability", "Built")
                .containsEntry("snapshotFreshness", "Previous");
            assertThat(typeRefs(schema)).contains("Film");
        }
    }

    /**
     * The other stage of the freshness derivation: a document-wide verdict rather than a refused
     * source. Both sources parse here and the registry declines the second declaration of one type,
     * so the axis is only {@code Previous} if the relation it reads records the registry's stage as
     * well as the parser's. One relation records all three, which is what lets the axis be a single
     * predicate; a relation holding only parse refusals would answer every case above and none of
     * this one.
     */
    @Test
    void statusToolReadsADocumentWideVerdictAsPreviousToo(@TempDir Path tmp) {
        try (var fixture = StoreFixture.ofRefusedSchema(tmp,
                "type Query { film: Film }\ntype Film { title: String }\n",
                "type Film { subtitle: String }\n")) {
            assertThat(structured(GraphitronMcpServer.statusResult(fixture.handle())))
                .containsEntry("availability", "Built")
                .containsEntry("freshness", "Previous");
        }
    }

    /**
     * A workspace module the run read stale is in the status, so the first question an agent asks
     * names what makes later names read as not found; and a clean graph lists none.
     */
    @Test
    void statusToolListsTheModulesReadStale(@TempDir Path tmp) throws IOException {
        // The class's shared schema reads no workspace module, so it is the clean graph.
        assertThat(structured(GraphitronMcpServer.statusResult(SCHEMA.handle())))
            .containsEntry("staleModules", List.of());

        // A reactor module with no output of its own, so the run reads the copy installed for it.
        Path installed = Files.createDirectories(tmp.resolve("repo")).resolve("service-1.0-SNAPSHOT.jar");
        try (var out = Files.newOutputStream(installed); var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("META-INF/"));
            zip.closeEntry();
        }
        var module = no.sikt.graphitron.model.config.WorkspaceModule.conventional("ex:service",
            tmp.resolve("service"));
        var entry = new no.sikt.graphitron.model.config.ClasspathEntry(installed,
            no.sikt.graphitron.model.config.ClasspathEntry.Origin.REACTOR, "ex:service", null,
            no.sikt.graphitron.model.config.ClasspathEntry.Kind.SNAPSHOT, module);
        try (var fixture = StoreFixture.ofClasspath(tmp.resolve("stale"), "type Query { film: String }\n",
                List.of(entry))) {
            var result = GraphitronMcpServer.statusResult(fixture.handle());
            var stale = (List<?>) structured(result).get("staleModules");
            assertThat(stale).hasSize(1);
            var listed = (Map<?, ?>) stale.get(0);
            assertThat(listed.get("coordinate")).isEqualTo("ex:service");
            assertThat(listed.get("code")).isEqualTo("MODULE_NO_OUTPUT");
            assertThat((String) listed.get("message")).contains("mvn -pl :service compile");
            assertThat(firstLine(result)).contains("1 workspace module was read stale");
        }
    }

    /**
     * What is wrong with the graph's configuration is in the status, at the parameter it is about:
     * the class's shared schema is captured with no {@code <sessionState>}, so it lists the session
     * warning there.
     */
    @Test
    void statusToolListsTheConfigurationDefects() {
        var result = GraphitronMcpServer.statusResult(SCHEMA.handle());
        var defects = (List<?>) structured(result).get("configurationDefects");
        assertThat(defects).anySatisfy(defect -> {
            var listed = (Map<?, ?>) defect;
            assertThat(listed.get("parameter")).isEqualTo("<sessionState>");
            assertThat(listed.get("code")).isEqualTo("SESSION_STATE_MISSING");
            assertThat(listed.get("severity")).isEqualTo("warning");
        });
        assertThat(firstLine(result)).contains("see configurationDefects");
    }

    /**
     * The relations a capture spent longest on, written or read, are in the status, slowest first by
     * the time running and preparing their statements took together.
     */
    @Test
    void statusToolNamesTheSlowestWrites(@TempDir Path tmp) {
        try (var fixture = StoreFixture.ofSchema(tmp, "type Query { film: String }\n")) {
            var writes = (List<?>) structured(GraphitronMcpServer.statusResult(fixture.handle()))
                .get("slowestStatements");
            assertThat(writes).isNotEmpty().hasSizeLessThanOrEqualTo(5);
            var millis = writes.stream()
                .map(w -> ((Number) ((Map<?, ?>) w).get("milliseconds")).longValue()
                    + ((Number) ((Map<?, ?>) w).get("prepareMilliseconds")).longValue())
                .toList();
            assertThat(millis).isSortedAccordingTo(java.util.Comparator.reverseOrder());
            assertThat(List.<Object>copyOf(((Map<?, ?>) writes.get(0)).keySet()))
                .contains("graph", "kind", "relation", "gatherer", "statements", "rows",
                    "milliseconds", "prepareMilliseconds");
        }
    }

    /**
     * Asked across graphs, the status names every graph's slowest statements, each with its graph.
     * On a store of its own, since the answer across graphs is every graph the store holds.
     */
    @Test
    void statusToolNamesTheSlowestWritesAcrossGraphs(@TempDir Path tmp) {
        try (var fixture = StoreFixture.held().ofSchema(tmp, "type Query { film: String }\n")) {
            var dsl = fixture.handle().dsl();
            var at = java.time.LocalDateTime.of(2026, 10, 21, 12, 0);
            var g = no.sikt.graphitron.model.Tables.STORE_GRAPH;
            dsl.insertInto(g, g.GRAPH_NAME, g.BASE_DIR, g.LAST_CAPTURED).values("other", "/w/other", at)
                .execute();
            var w = no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE;
            dsl.insertInto(w, w.GRAPH_NAME, w.CAPTURED_AT, w.GATHERER_NAME, w.TABLE_NAME, w.STATEMENTS,
                    w.ROWS_WRITTEN, w.TIME_SPENT_MS, w.PREPARE_MS)
                .values("other", at, "graphitron", "GRAPHITRON_FIELD_SOURCE_TABLE", 1, 1L, 3_600_000L, 0L)
                .execute();

            var own = (List<?>) structured(GraphitronMcpServer.statusResult(fixture.handle()))
                .get("slowestStatements");
            assertThat(own.stream().map(write -> (Object) ((Map<?, ?>) write).get("graph")).toList())
                .as("the session's graph alone by default")
                .containsOnly(fixture.handle().graphName());

            var all = (List<?>) structured(GraphitronMcpServer.statusResult(fixture.handle(), true))
                .get("slowestStatements");
            assertThat(((Map<?, ?>) all.get(0)).get("graph")).isEqualTo("other");
        }
    }

    /**
     * A round that failed before it could report leaves the report withheld, which the status says
     * so a developer reading no squiggles knows the schema is not clean, only unreported.
     */
    @Test
    void statusToolSaysAWithheldReport(@TempDir Path tmp) {
        try (var fixture = StoreFixture.ofSchema(tmp, "type Query { film: String }\n")) {
            var dsl = fixture.handle().dsl();
            var graph = new no.sikt.graphitron.model.run.GraphIdentity(fixture.handle().graphName(), tmp);
            var report = new no.sikt.graphitron.model.diagnostics.ReportFacts(dsl, graph);

            report.write(List.of(), List.of());
            assertThat(structured(GraphitronMcpServer.statusResult(fixture.handle())))
                .containsEntry("report", "Current");

            report.withhold();
            var result = GraphitronMcpServer.statusResult(fixture.handle());
            assertThat(structured(result)).containsEntry("report", "Withheld");
            assertThat(firstLine(result)).contains("diagnostics are withheld");
        }
    }

    /**
     * The handle-less arm, which every other store-backed surface answers with a refusal and this one
     * does not: the call itself settles liveness, so {@code toolsReady} stands and the axes are
     * omitted with the reason named. Reporting {@code Unavailable} would state a fact about a store
     * this server cannot read.
     */
    @Test
    void statusToolReportsLivenessWithoutTheAxesWhenItHoldsNoStore() {
        var result = GraphitronMcpServer.statusResult(null);

        assertThat(structured(result))
            .containsEntry("toolsReady", true)
            .doesNotContainKeys("availability", "freshness");
        assertThat(firstLine(result)).contains("no fact store handle");
    }

    // ---- catalog.tables / catalog.describe ----

    // These read the census alone, so they capture it directly rather than running a build for it: the
    // catalog walk is a function of the generated jOOQ model, and no SDL the cases could declare would
    // change which tables it writes. One capture serves the class, catalog.search's cases included.

    @RegisterExtension
    static final StoreFixture.Shared CATALOG = StoreFixture.held().sharedCatalog();

    /** A limit above the fixture catalog's table count, so one page is the whole census. */
    private static final Map<String, Object> WHOLE_CENSUS = Map.of("limit", 1000);

    /**
     * The wire fields are the shipped ones; what changed is where they come from and the order they
     * arrive in. Table order is the census's {@code (schema, name)} ordering rather than the
     * generated {@code Tables} class's reflective field order, which the JDK does not promise is
     * stable at all.
     *
     * <p>Both arms of the {@code comment} slot come from the fixture's own DDL rather than from a
     * hand-built value: {@code film} declares a table comment and {@code actor} deliberately declares
     * none, so present and absent are each reachable from a real capture. This is the one assertion
     * in the module that carries the description column end to end, from the {@code COMMENT ON} the
     * fixture declares through the jOOQ crawler to the wire.
     */
    @Test
    void catalogTablesListsTheGraphsCensusOrderedBySchemaThenName() {
        var structured = structured(
            GraphitronMcpServer.catalogTablesResult(CATALOG.handle(), WHOLE_CENSUS));

        @SuppressWarnings("unchecked")
        var tables = (List<Map<String, Object>>) structured.get("tables");
        assertThat(tables).isNotEmpty();
        assertThat(tables).extracting(t -> t.get("schema"))
            .contains("public", "multischema_a", "multischema_b");

        var names = tables.stream().map(t -> (String) t.get("name")).toList();
        assertThat(names).contains("actor", "film", "project_note");
        assertThat(tables.stream().map(t -> t.get("schema") + "\u0000" + t.get("name")).toList())
            .as("the census, in the ordering the page is keyed by")
            .isSorted();
        assertThat(tables).filteredOn(t -> "film".equals(t.get("name")))
            .as("a table whose DDL declares a comment carries it")
            .singleElement()
            .satisfies(t -> assertThat(t)
                .containsEntry("comment", "One film in the rental catalogue."));
        assertThat(tables).filteredOn(t -> "actor".equals(t.get("name")))
            .as("a table whose DDL declares none omits the slot rather than sending null")
            .singleElement()
            .satisfies(t -> assertThat(t).doesNotContainKey("comment"));
    }

    @Test
    void catalogTablesFiltersBySchemaAndNameSubstring() {
        // The schema filter is exact and case-insensitive.
        var bySchema = structured(GraphitronMcpServer.catalogTablesResult(
            CATALOG.handle(), Map.of("schema", "PUBLIC")));
        @SuppressWarnings("unchecked")
        var inPublic = (List<Map<String, Object>>) bySchema.get("tables");
        assertThat(inPublic).isNotEmpty();
        assertThat(inPublic).extracting(t -> t.get("schema")).containsOnly("public");

        var noSuchSchema = structured(GraphitronMcpServer.catalogTablesResult(
            CATALOG.handle(), Map.of("schema", "other")));
        @SuppressWarnings("unchecked")
        var elsewhere = (List<Map<String, Object>>) noSuchSchema.get("tables");
        assertThat(elsewhere).isEmpty();

        // The name filter is a case-insensitive substring, so it reaches every table carrying it.
        var byName = structured(GraphitronMcpServer.catalogTablesResult(
            CATALOG.handle(), Map.of("name", "ACT")));
        @SuppressWarnings("unchecked")
        var actTables = (List<Map<String, Object>>) byName.get("tables");
        assertThat(actTables.stream().map(t -> (String) t.get("name")))
            .contains("actor", "film_actor")
            .allSatisfy(n -> assertThat(n).contains("act"));
    }

    /**
     * Paging is keyset on the ordering pair, so following the cursor to exhaustion visits the
     * unpaged census exactly once. That is the property an offset cursor could not promise: an offset
     * is only meaningful against an order that is stable between calls, and under keyset the ordering
     * <em>is</em> the cursor.
     *
     * <p>The summary's total stays the whole filtered census on every page rather than the remainder,
     * which is what tells an agent whether paging is worth starting.
     */
    @Test
    void catalogTablesPagesByKeysetAndVisitsEveryTableOnce() {
        var unpaged = structured(GraphitronMcpServer.catalogTablesResult(CATALOG.handle(), WHOLE_CENSUS));
        @SuppressWarnings("unchecked")
        var all = (List<Map<String, Object>>) unpaged.get("tables");
        var expected = all.stream().map(t -> t.get("schema") + "." + t.get("name")).toList();
        assertThat(unpaged).doesNotContainKey("nextCursor");

        var walked = new java.util.ArrayList<String>();
        Optional<String> cursor = Optional.empty();
        int pages = 0;
        do {
            var args = new LinkedHashMap<String, Object>();
            args.put("limit", 2);
            cursor.ifPresent(c -> args.put("cursor", c));
            var result = GraphitronMcpServer.catalogTablesResult(CATALOG.handle(), args);
            var page = structured(result);

            assertThat(firstLine(result))
                .as("the total is the whole filtered census on every page, not the remainder")
                .startsWith("catalog.tables: " + expected.size() + " table(s)");

            @SuppressWarnings("unchecked")
            var entries = (List<Map<String, Object>>) page.get("tables");
            assertThat(entries).hasSizeBetween(1, 2);
            entries.forEach(e -> walked.add(e.get("schema") + "." + e.get("name")));
            cursor = Optional.ofNullable((String) page.get("nextCursor"));
        } while (cursor.isPresent() && ++pages < expected.size());

        assertThat(walked)
            .as("keyset paging visits the census once, in order, with nothing skipped or repeated")
            .containsExactlyElementsOf(expected);
    }

    /**
     * A handle-less server refuses rather than answering an empty census, which would read as a
     * database with no tables. Distinct from a store holding no rows yet, which is an answer.
     */
    @Test
    void catalogTablesRefusesWithoutAStoreHandle() {
        var result = GraphitronMcpServer.catalogTablesResult(null, Map.of());

        assertThat(result.isError()).isTrue();
        assertThat(firstLine(result))
            .startsWith("catalog.tables:")
            .contains("holds no fact store handle");
    }

    /**
     * The wire fields are the shipped ones; what changed is that they come from the census and that
     * the columns arrive in the table definition's order rather than a reflective field walk's, which
     * is documented as no order in particular.
     *
     * <p>The column {@code comment} slot is asserted on both arms from the fixture's own DDL, which is
     * what makes it a test rather than a restatement of a mock: {@code film_id} declares one and
     * {@code release_year} deliberately declares none. One of them carries an apostrophe on purpose,
     * that being the character a naive pipeline breaks on, and {@code description} is a column named
     * for the thing it carries so no reader can conflate the two.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribeReadsOneTablesWholeDescriptionFromTheCensus() {
        var structured = structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "public.film")));

        assertThat(structured).containsEntry("resolution", "resolved")
            .containsEntry("schema", "public").containsEntry("name", "film")
            .containsEntry("comment", "One film in the rental catalogue.");

        var columns = (List<Map<String, Object>>) structured.get("columns");
        assertThat(columns).extracting(c -> (String) c.get("sqlName"))
            .as("the table definition's order, which is what sql_column.ordinal states")
            .startsWith("film_id", "title", "description", "release_year", "language_id");
        assertThat(columns.getFirst())
            .containsEntry("javaName", "FILM_ID").containsEntry("sqlType", "integer")
            .containsEntry("nullable", false)
            .containsEntry("comment", "Surrogate key, stable across catalogue imports.");
        assertThat(columnNamed(columns, "title"))
            .containsEntry("comment", "Display title, as printed on the distributor's case.");
        assertThat(columnNamed(columns, "description"))
            .as("a column named description carries its own comment, not its name")
            .containsEntry("comment", "Free-text synopsis shown to renters.");
        assertThat(columnNamed(columns, "release_year"))
            .as("the database declares no comment here, so the slot is absent rather than blank")
            .doesNotContainKey("comment")
            .containsEntry("nullable", true);

        assertThat((Map<String, Object>) structured.get("primaryKey"))
            .containsEntry("constraintName", "film_pkey")
            .containsEntry("columns", List.of("film_id"));

        var foreignKeys = (Map<String, Object>) structured.get("foreignKeys");
        var outgoing = (List<Map<String, Object>>) foreignKeys.get("outgoing");
        assertThat(outgoing)
            .as("both language references, each naming its target by the full table id")
            .allSatisfy(fk -> assertThat(fk).containsEntry("targetTable", "public.language"))
            .extracting(fk -> fk.get("columns"))
            .contains(List.of("language_id"), List.of("original_language_id"));
        var incoming = (List<Map<String, Object>>) foreignKeys.get("incoming");
        assertThat(incoming).extracting(fk -> (String) fk.get("sourceTable"))
            .contains("public.film_actor", "public.inventory");
    }

    /**
     * Every unique constraint the database declares is reported, including one whose columns the
     * primary key already covers. The projection this replaced deduplicated on column set, which was
     * a row-identity consumer's key-matching rule applied to a discovery tool: that consumer wants
     * distinct column sets and dedups for itself, and a description that dedupped could not tell an
     * agent what the database actually declares.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribeReportsAUniqueKeyThePrimaryKeyAlreadyCovers() {
        var structured = structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "redundant_unique_key")));

        assertThat((Map<String, Object>) structured.get("primaryKey"))
            .containsEntry("constraintName", "redundant_unique_key_pkey")
            .containsEntry("columns", List.of("entry_id"));
        assertThat((List<Map<String, Object>>) structured.get("uniqueKeys"))
            .as("the covered constraint is a declaration, not a duplicate to be filtered")
            .singleElement()
            .satisfies(key -> assertThat(key)
                .containsEntry("constraintName", "redundant_unique_key_entry_id_uk")
                .containsEntry("columns", List.of("entry_id")));
    }

    /**
     * A multi-column foreign key's two column lists pair up, in the key's own order. A join that
     * forgot a predicate would answer with every combination of the two lists and still look like a
     * foreign key.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribePairsAMultiColumnForeignKeyByPosition() {
        var structured = structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "public.project_note")));

        var foreignKeys = (Map<String, Object>) structured.get("foreignKeys");
        assertThat((List<Map<String, Object>>) foreignKeys.get("outgoing"))
            .singleElement()
            .satisfies(fk -> assertThat(fk)
                .containsEntry("constraintName", "project_note_project_fkey")
                .containsEntry("targetTable", "public.project")
                .containsEntry("columns", List.of("org_id", "project_id"))
                .containsEntry("targetColumns", List.of("org_id", "project_id")));
    }

    /**
     * A foreign key whose {@code REFERENCES} list orders the referenced key's columns differently from
     * that key's own declaration pairs each column with the one the list names, not with the one at
     * the same position of the key.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribePairsAReorderedForeignKeyByItsReferencesList() {
        var structured = structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "nodeidfixture.reordered_fk_child")));

        var foreignKeys = (Map<String, Object>) structured.get("foreignKeys");
        assertThat((List<Map<String, Object>>) foreignKeys.get("outgoing"))
            .singleElement()
            .satisfies(fk -> assertThat(fk)
                .containsEntry("constraintName", "reordered_fk_child_parent_fkey")
                .containsEntry("columns", List.of("fk_b", "fk_c", "fk_a"))
                .containsEntry("targetColumns", List.of("pk_b", "pk_c", "pk_a")));
    }

    /**
     * Every list a description carries is non-empty at once, which is the case a mis-correlated nested
     * projection shows up in. The description is one query whose child lists are subqueries correlated
     * to the table row, and the way that shape fails is a child landing on the wrong parent: an index
     * carrying the other index's columns, a key carrying the other key's, the incoming keys appearing
     * among the outgoing. Each of those is a list that still reads as an answer, so nothing catches it
     * unless every slot has something in it to be confused with.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribeCorrelatesEveryNestedListToItsOwnParent() {
        var structured = structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "public.describe_hub")));

        assertThat(structured).containsEntry("resolution", "resolved");
        assertThat((List<Map<String, Object>>) structured.get("columns"))
            .extracting(c -> (String) c.get("sqlName"))
            .containsExactly("hub_id", "hub_code", "org_id", "project_id", "label");

        assertThat((Map<String, Object>) structured.get("primaryKey"))
            .containsEntry("constraintName", "describe_hub_pkey")
            .containsEntry("columns", List.of("hub_id"));
        assertThat((List<Map<String, Object>>) structured.get("uniqueKeys"))
            .as("the unique constraint carries its own column, not the primary key's beside it")
            .singleElement()
            .satisfies(key -> assertThat(key)
                .containsEntry("constraintName", "describe_hub_hub_code_uk")
                .containsEntry("columns", List.of("hub_code")));

        assertThat((List<Map<String, Object>>) structured.get("indexes"))
            .as("the two declared indexes, each with its own columns in index order, and neither "
                + "constraint's backing index")
            .containsExactly(
                Map.of("name", "describe_hub_label_idx", "columns", List.of("label")),
                Map.of("name", "describe_hub_org_label_idx",
                    "columns", List.of("org_id", "label")));

        var foreignKeys = (Map<String, Object>) structured.get("foreignKeys");
        assertThat((List<Map<String, Object>>) foreignKeys.get("outgoing"))
            .as("the key this table declares, and not the leaf's key beside it")
            .singleElement()
            .satisfies(fk -> assertThat(fk)
                .containsEntry("constraintName", "describe_hub_project_fkey")
                .containsEntry("targetTable", "public.project")
                .containsEntry("columns", List.of("org_id", "project_id"))
                .containsEntry("targetColumns", List.of("org_id", "project_id")));
        assertThat((List<Map<String, Object>>) foreignKeys.get("incoming"))
            .as("the key the leaf declares against this table, reported by what declares it")
            .singleElement()
            .satisfies(fk -> assertThat(fk)
                .containsEntry("constraintName", "describe_hub_leaf_hub_fkey")
                .containsEntry("sourceTable", "public.describe_hub_leaf")
                .containsEntry("columns", List.of("hub_id"))
                .containsEntry("targetColumns", List.of("hub_id")));
    }

    /**
     * A bare spelling two schemas declare names the candidates instead of picking one. The fixture
     * catalog's {@code multischema_a} and {@code multischema_b} declare {@code event} between them
     * for exactly this purpose.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogDescribeNamesTheCandidatesForASpellingTwoSchemasDeclare(@TempDir Path tmp) {
        try (var census = StoreFixture.ofCatalog(tmp)) {
            var result = GraphitronMcpServer.catalogDescribeResult(
                census.handle(), census.reader(), Map.of("table", "event"));

            assertThat(structured(result)).containsEntry("resolution", "ambiguous");
            assertThat((List<String>) structured(result).get("schemas"))
                .containsExactly("multischema_a", "multischema_b");
            assertThat(firstLine(result))
                .as("the summary tells an agent how to re-call rather than only that it failed")
                .contains("multischema_a.event");

            // Qualifying it resolves, which is what the candidate list is for.
            assertThat(structured(GraphitronMcpServer.catalogDescribeResult(
                census.handle(), census.reader(), Map.of("table", "multischema_b.event"))))
                .containsEntry("resolution", "resolved")
                .containsEntry("schema", "multischema_b");
        }
    }

    @Test
    void catalogDescribeReturnsNotFoundForUnknownName() {
        assertThat(structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "nope"))))
            .containsEntry("resolution", "notFound").containsEntry("table", "nope");

        // A spelling with an empty half names nothing the census could hold, and is answered
        // without opening a transaction to find that out.
        assertThat(structured(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), CATALOG.reader(), Map.of("table", "public."))))
            .containsEntry("resolution", "notFound");
    }

    /**
     * The refusal gate is the reader, that being what this tool answers through. A store-less server
     * refuses rather than reporting a table it could not look for, on the same grounds
     * {@code catalog.tables} refuses: an empty answer reads as a fact about the database.
     */
    @Test
    void catalogDescribeRefusesWithoutAStoreToRead() {
        assertThat(GraphitronMcpServer.catalogDescribeResult(
            CATALOG.handle(), null, Map.of("table", "film")).isError()).isTrue();
        assertThat(firstLine(GraphitronMcpServer.catalogDescribeResult(
            null, CATALOG.reader(), Map.of("table", "film"))))
            .startsWith("catalog.describe:")
            .contains("holds no fact store handle");
    }

    /** The entry for one column by its SQL name, the census's order being the table definition's. */
    private static Map<String, Object> columnNamed(List<Map<String, Object>> columns, String sqlName) {
        return columns.stream().filter(c -> sqlName.equals(c.get("sqlName"))).findFirst()
            .orElseThrow(() -> new AssertionError("no column named " + sqlName));
    }

    // ---- code ----

    @RegisterExtension
    static final StoreFixture.Shared CODE = StoreFixture.held().sharedCodeFixtures();

    // One census, three predicates over it. Every case below reads a store captured from this module's
    // own fixture sources: a real classfile scan for the census and a real parse for the declaration
    // family, over the same code, which is what makes the descriptors, the Condition match, the
    // declared type forms and a record's mandated members the ones a consumer's compiler produces.

    /**
     * The service kind: the class and its methods, with the method-ref grammar the instructions promise
     * and the class's own source location and doc comment. What replaces the shipped {@code services}
     * case, at the same grain, off relations instead of a scan.
     *
     * <p>The parameter's {@code name} is absent because this module compiles without
     * {@code -parameters}, which is the census's documented NULL arm and the wire's stated contract:
     * omit rather than synthesise a positional stand-in. Its {@code type} is the declared form, so the
     * element type the erasure drops survives to the wire.
     */
    @Test
    @SuppressWarnings("unchecked")
    void codeServiceKindListsAClassWithItsMethodsAndItsDeclaration() {
        var entry = onlyClass(CODE, "service", FILM_SERVICE);

        assertThat(entry).containsEntry("classRef", FILM_SERVICE).containsEntry("className", FILM_SERVICE);
        assertThat((String) entry.get("description"))
            .as("the doc comment the parse retained, off the declaration the location came from")
            .startsWith("A service host the code tool reads.");
        assertThat((Map<String, Object>) entry.get("location"))
            .containsEntry("uri", fixtureUri("FilmService.java"))
            .containsEntry("line", fixtureLine("FilmService.java", "public class FilmService"));

        var methods = (List<Map<String, Object>>) entry.get("methods");
        assertThat(methods).extracting(m -> (String) m.get("name"))
            .as("ordered by name")
            .isSortedAccordingTo(Comparator.naturalOrder());
        assertThat(methods).extracting(m -> m.get("methodRef"))
            .as("the public methods, condition ones included")
            .contains(FILM_SERVICE + "#activeFilms/0", FILM_SERVICE + "#titles/1");
        assertThat(methods).filteredOn(m -> "describe".equals(m.get("name")))
            .as("each overload its own entry")
            .hasSize(2);

        assertThat(methodNamed(methods, "titles")).satisfies(m -> {
            assertThat(m).containsEntry("returnType", "List<String>");
            var parameters = (List<Map<String, Object>>) m.get("parameters");
            assertThat(parameters).singleElement().satisfies(p -> assertThat(p)
                .containsEntry("type", "int")
                .doesNotContainKey("name"));
            assertThat((String) m.get("description"))
                .startsWith("The titles of at most the given number of films.");
            assertThat((Map<String, Object>) m.get("location"))
                .containsEntry("line", fixtureLine("FilmService.java", "public List<String> titles"));
        });

        assertThat((List<Map<String, Object>>) entry.get("components")).isEmpty();
    }

    /**
     * The condition kind: the same class, with the method list narrowed to the methods whose return type
     * is a jOOQ {@code Condition}. The kind is the only one that narrows what the entry carries, being
     * the only one that names a method population rather than a class one.
     *
     * <p>The match is on the un-erased descriptor at capture, so this asserts what the store holds
     * rather than a name comparison: {@code titles} and both {@code describe} overloads drop out.
     */
    @Test
    @SuppressWarnings("unchecked")
    void codeConditionKindNarrowsTheMethodListToTheConditionMethods() {
        var entry = onlyClass(CODE, "condition", FILM_SERVICE);

        var methods = (List<Map<String, Object>>) entry.get("methods");
        assertThat(methods).singleElement().satisfies(m -> {
            assertThat(m).containsEntry("methodRef", FILM_SERVICE + "#activeFilms/0")
                .containsEntry("name", "activeFilms")
                .containsEntry("returnType", "Condition");
            assertThat((String) m.get("description")).startsWith("Films still on the shelf.");
            assertThat((Map<String, Object>) m.get("location"))
                .containsEntry("uri", fixtureUri("FilmService.java"))
                .containsEntry("line", fixtureLine("FilmService.java", "public Condition activeFilms"));
        });
    }

    /**
     * A class the census reaches and no walked source root does, which is every class a consumer gets
     * from a dependency jar. Reported {@code notIndexed}, and kept apart from the record case above:
     * one says the source cadence has not covered this file, the other that the file does not declare
     * the member. The shipped wire had one word for both.
     */
    @Test
    @SuppressWarnings("unchecked")
    void codeReportsAClassWithNoWalkedSourceAsNotIndexed() {
        var entry = onlyClass(CODE, "service", REMOTE_LOOKUP);

        assertThat(entry).containsEntry("locationStatus", "notIndexed")
            .doesNotContainKey("location")
            .doesNotContainKey("description");
        var methods = (List<Map<String, Object>>) entry.get("methods");
        assertThat(methods).singleElement().satisfies(m -> assertThat(m)
            .containsEntry("methodRef", REMOTE_LOOKUP + "#lookup/0")
            .containsEntry("locationStatus", "notIndexed"));
    }

    /**
     * Two declarations of one name at one arity: the count is the answer the declaration family
     * defines, so both overloads report {@code ambiguous} rather than one of them winning the slot.
     * Arity is the only ground the two families share, a parse reading parameter types as written where
     * the classfile carries erased ones, so there is nothing narrower to match on.
     */
    @Test
    @SuppressWarnings("unchecked")
    void codeReportsASameArityOverloadPairAsAmbiguousRatherThanPickingOne() {
        var entry = onlyClass(CODE, "service", FILM_SERVICE);
        var methods = (List<Map<String, Object>>) entry.get("methods");

        assertThat(methods).filteredOn(m -> "describe".equals(m.get("name")))
            .hasSize(2)
            .allSatisfy(m -> assertThat(m)
                .containsEntry("locationStatus", "ambiguous")
                .doesNotContainKey("location"));
        assertThat(methods).filteredOn(m -> "describe".equals(m.get("name")))
            .as("the census still tells the overloads apart, the descriptor keying them")
            .extracting(m -> m.get("returnType")).containsOnly("String");
    }

    /** A kind the census has no population for is an argument error naming what it accepts. */
    @Test
    void codeRefusesAnAbsentOrUnknownKind() {
        var missing = GraphitronMcpServer.codeResult(CODE.handle(), CODE.reader(), Map.of());
        assertThat(missing.isError()).isTrue();
        assertThat(firstLine(missing)).startsWith("code:").contains("service, condition");

        var unknown = GraphitronMcpServer.codeResult(
            CODE.handle(), CODE.reader(), Map.of("kind", "conditions"));
        assertThat(unknown.isError()).isTrue();
    }

    /** A store-less server refuses rather than answering an empty classpath, as the catalog tools do. */
    @Test
    void codeRefusesWithoutAStoreToRead() {
        var result = GraphitronMcpServer.codeResult(null, null, Map.of("kind", "service"));

        assertThat(result.isError()).isTrue();
        assertThat(firstLine(result)).startsWith("code:").contains("holds no fact store handle");
    }

    /** Paging is keyset on the class name, so following the cursor visits the census once, in order. */
    @Test
    @SuppressWarnings("unchecked")
    void codePagesByKeysetAndVisitsEveryClassOnce() {
        var expected = codeClasses(CODE, Map.of("kind", "service")).stream()
            .map(c -> (String) c.get("className")).toList();
        assertThat(expected).hasSizeGreaterThan(1).isSorted();

        var walked = new java.util.ArrayList<String>();
        Optional<String> cursor = Optional.empty();
        int pages = 0;
        do {
            var args = new LinkedHashMap<String, Object>();
            args.put("kind", "service");
            args.put("limit", 1);
            cursor.ifPresent(c -> args.put("cursor", c));
            var result = GraphitronMcpServer.codeResult(CODE.handle(), CODE.reader(), args);
            assertThat(firstLine(result))
                .as("the total is the whole census on every page, not the remainder")
                .startsWith("code: " + expected.size() + " service class(es)");

            var page = structured(result);
            var entries = (List<Map<String, Object>>) page.get("classes");
            assertThat(entries).hasSize(1);
            walked.add((String) entries.getFirst().get("className"));
            cursor = Optional.ofNullable((String) page.get("nextCursor"));
        } while (cursor.isPresent() && ++pages < expected.size());

        assertThat(walked).containsExactlyElementsOf(expected);
    }

    // ---- code fixture helpers ----

    private static final String FIXTURE_PACKAGE = "no.sikt.graphitron.mcp.fixtures.";
    private static final String FILM_SERVICE = FIXTURE_PACKAGE + "code.FilmService";
    private static final String FILM_CARD = FIXTURE_PACKAGE + "code.FilmCard";
    private static final String REMOTE_LOOKUP = FIXTURE_PACKAGE + "library.RemoteLookup";

    /**
     * The one entry the {@code code} tool returns for {@code className} under {@code kind}, reached
     * through the name filter rather than by position, so a fixture class added later cannot shift a
     * case onto a different entry.
     */
    private static Map<String, Object> onlyClass(FixtureView fixture, String kind, String className) {
        var classes = codeClasses(fixture, Map.of("kind", kind, "name", className));
        assertThat(classes).as("%s under kind=%s", className, kind).hasSize(1);
        return classes.getFirst();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> codeClasses(FixtureView fixture, Map<String, Object> args) {
        var structured = structured(
            GraphitronMcpServer.codeResult(fixture.handle(), fixture.reader(), args));
        return (List<Map<String, Object>>) structured.get("classes");
    }

    /** The {@code file:} URI of one walked fixture source, as the declaration family spells it. */
    private static String fixtureUri(String fileName) {
        return StoreFixture.codeFixtureSources().resolve(fileName).toUri().toString();
    }

    /**
     * The 1-based line the fixture source writes {@code declaration} on, read out of the file rather
     * than pinned as a number. That keeps the assertion exact about the one thing that can go wrong
     * here, an off-by-one against the parse's own 1-based convention, without breaking every time the
     * fixture file is edited.
     */
    private static int fixtureLine(String fileName, String declaration) {
        Path file = StoreFixture.codeFixtureSources().resolve(fileName);
        try {
            var lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).contains(declaration)) return i + 1;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new AssertionError("no line of " + file + " declares " + declaration);
    }

    /** One method's entry by name, for the cases whose subject is a single method of a class. */
    private static Map<String, Object> methodNamed(List<Map<String, Object>> methods, String name) {
        return methods.stream().filter(m -> name.equals(m.get("name"))).findFirst()
            .orElseThrow(() -> new AssertionError("no method named " + name));
    }

    // ---- schema ----

    /** The package the {@code schema} fixture classes live under; the census reaches all of them. */
    private static final String SCHEMA_FIXTURES = "no.sikt.graphitron.mcp.fixtures.schema.";

    /**
     * The {@code schema} fixture, chosen so one capture reaches every question the entry answers.
     *
     * <p>{@code Film} binds a table and carries a column-matched field, a {@code @reference} hop and a
     * {@code @service}; the extension site is what makes its declaration list plural. {@code FilmSummary}
     * is backed by nothing the author wrote, only by what the producer returns, which is the producer arm.
     * {@code Contested} binds a table <em>and</em> is returned by a producer, so the two backing
     * populations disagree about it. {@code FilmFilter} carries the {@code @condition} whose method the
     * store's producer view does not reach. {@code Named} and {@code Searchable} are the two SDL
     * mechanisms for an abstract type's participants.
     */
    private static final String SCHEMA_SDL = """
        type Film @table(name: "film") {
          title: String
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
          spokenIn: Language @reference(path: [{table: "language"}])
          own: FilmOwn @reference(path: [{key: "film_pkey"}])
          summary: FilmSummary @service(service: {className: "%1$sCardService", method: "summary"})
          description: String @service(service: {className: "%1$sCardService", method: "describe"})
        }
        extend type Film {
          rating: String
        }
        interface Named { name: String }
        type Language implements Named @table(name: "language") { name: String }
        type FilmSummary { title: String released: Boolean }
        type FilmOwn @table(name: "film") { title: String }
        type Contested @table(name: "actor") { title: String }
        input FilmFilter {
          title: String @condition(condition: {className: "%1$sFilmConditions", method: "titled"})
        }
        union Searchable = Film | Language
        type Query {
          films(filter: FilmFilter): [Film!]!
          contested: Contested @service(service: {className: "%1$sCardService", method: "contested"})
          search: [Searchable!]!
          named: [Named!]!
        }
        """.formatted(SCHEMA_FIXTURES);

    /** {@link #SCHEMA_SDL} captured once for the class; after it, so the SDL is initialized. */
    @RegisterExtension
    static final StoreFixture.Shared SCHEMA = StoreFixture.held().sharedSchema(SCHEMA_SDL);

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsATableBoundTypesClaimBindingRecordClassAndColumnMatchedField() {
        var film = onlyType(SCHEMA, "Film");
        assertThat(film).containsEntry("kind", "OBJECT");

        var claims = (List<Map<String, Object>>) film.get("claims");
        assertThat(claims).singleElement().satisfies(claim -> assertThat(claim)
            .containsEntry("classifier", "TABLE")
            .containsEntry("trigger", "@table")
            .doesNotContainKey("decoded"));

        // The binding carries the one table the @table bound, by its full key.
        assertThat((List<Map<String, Object>>) film.get("tables"))
            .containsExactly(Map.of("table", "public.film"));

        // The @table arm of the coalescing backing view: the table's own generated record, read by the
        // classpath census like any other class, so it offers its accessors as members.
        assertThat((List<Map<String, Object>>) film.get("backing")).singleElement()
            .satisfies(backing -> {
                assertThat(backing).containsEntry("declaredVia", "BOUND_TABLE");
                assertThat((String) backing.get("class")).endsWith(".FilmRecord");
                assertThat((List<Map<String, Object>>) backing.get("members"))
                    .contains(Map.of("accessorMethodName", "getTitle", "name", "title",
                        "origin", "BEAN_ACCESSOR", "type", "String"));
            });

        var title = fieldNamed(film, "Film.title");
        // Nothing written on it claims anything; the column is what its occurrence binds.
        assertThat(title).doesNotContainKey("claims");
        assertThat((Map<String, Object>) title.get("column"))
            .containsEntry("table", "public.film")
            .containsEntry("column", "title")
            .containsEntry("matchedName", "title")
            // The column's own SQL name answers first; the generated name only where none does.
            .containsEntry("matchedBy", "SQL_NAME");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsEveryDeclarationSiteOfAnExtendedType() {
        // The delta the declaration relation buys: the retired projection reduced a type's sites to the
        // one canonical location, where an author of an extended type needs every file the shape comes
        // from. A type declared once answers identically, so the extension is where it is visible.
        var declarations = (List<Map<String, Object>>) onlyType(SCHEMA, "Film").get("declarations");
        assertThat(declarations).hasSize(2);
        assertThat(declarations).extracting(d -> d.get("isExtension"))
            .containsExactly(false, true);
        assertThat(declarations).allSatisfy(declaration -> assertThat(declaration)
            .containsEntry("kind", "OBJECT")
            .containsKeys("uri", "line", "column"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAServiceBackedFieldsMethodRefCarryingItsArity() {
        var summary = fieldNamed(onlyType(SCHEMA, "Film"), "Film.summary");

        assertThat((List<Map<String, Object>>) summary.get("claims")).singleElement()
            .satisfies(claim -> assertThat(claim)
                .containsEntry("classifier", "SERVICE")
                .containsEntry("trigger", "@service")
                .containsKey("location")
                .doesNotContainKey("tier").doesNotContainKey("decoded"));
        assertThat((List<Map<String, Object>>) summary.get("methods")).containsExactly(Map.of(
            "methodRef", SCHEMA_FIXTURES + "CardService#summary/1",
            "declaredVia", "SERVICE"));
        assertThat(summary).doesNotContainKey("column");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsNoColumnForAFieldAServiceProduces() {
        // Film.description is named after a column of film, but its @service makes it a producer, so
        // its occurrence binds no column: reporting one would tell an agent the field's value comes
        // from a column when it comes from a method.
        var description = fieldNamed(onlyType(SCHEMA, "Film"), "Film.description");

        assertThat((List<Map<String, Object>>) description.get("claims")).singleElement()
            .satisfies(claim -> assertThat(claim).containsEntry("classifier", "SERVICE"));
        assertThat(description).doesNotContainKey("column");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAConditionsMethodTheStoresProducerViewDoesNotCarry() {
        // The second method population. The producer view is scoped to @service and @externalField, so
        // reading only it would leave this coordinate's method slot empty with nothing on the wire to
        // say a slot had been dropped rather than found absent.
        var title = fieldNamed(onlyType(SCHEMA, "FilmFilter"), "FilmFilter.title");

        assertThat((List<Map<String, Object>>) title.get("methods")).containsExactly(Map.of(
            "methodRef", SCHEMA_FIXTURES + "FilmConditions#titled/1",
            "declaredVia", "CONDITION"));
        // An input type binds no table, so neither a structural claim nor a column stands beside the
        // method; both wait on the input field's own binding, read at the end of its argument's path.
        assertThat(title).doesNotContainKeys("claims", "column");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAReferencingFieldsHopWithBothEndpointsQualified() {
        // The delta over the retired projection, which held a bare target table name and a key name:
        // both endpoints come back schema-qualified, with the namespace that matched the key's name.
        var language = fieldNamed(onlyType(SCHEMA, "Film"), "Film.language");

        assertThat((List<Map<String, Object>>) language.get("joinPath")).containsExactly(Map.of(
            "position", 0,
            "via", "KEY", "keyMatchedBy", "SQL_NAME",
            "fromTable", "public.film", "toTable", "public.language",
            "constraint", "film_language_id_fkey", "fkOnFrom", true));
        assertThat(language)
            .as("the walk took every element, so there is no stop to report")
            .doesNotContainKey("pathStops");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAPrimaryKeyStepAsTheIdentityJoin() {
        // A key: element naming the table's own primary key rides no foreign key, so the step is
        // told apart from a key step and from a table step, naming the primary key it rode.
        var own = fieldNamed(onlyType(SCHEMA, "Film"), "Film.own");

        assertThat((List<Map<String, Object>>) own.get("joinPath")).containsExactly(Map.of(
            "position", 0,
            "via", "PRIMARY_KEY", "keyMatchedBy", "SQL_NAME",
            "fromTable", "public.film", "toTable", "public.film",
            "constraint", "film_pkey", "fkOnFrom", false));
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsWhereAFieldsWalkStopsAndWhy() {
        // film reaches language by two keys, language_id and original_language_id, so a table-named
        // element offers two steps and the store declines to pick one. Nothing is walked, and the
        // stop says which element, where the walk stood and how many steps it was offered.
        var spokenIn = fieldNamed(onlyType(SCHEMA, "Film"), "Film.spokenIn");

        assertThat(spokenIn).doesNotContainKey("joinPath");
        assertThat((List<Map<String, Object>>) spokenIn.get("pathStops")).containsExactly(Map.of(
            "position", 0, "fromTable", "public.film", "moves", 2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAProducerBackedTypesClassAndTheMemberNamesItOffers() {
        // Which class backs a type is derived and tested on the store side; what this asserts is
        // the rendering, which is the class, its provenance and the slots the class offers an author.
        var summary = onlyType(SCHEMA, "FilmSummary");

        assertThat((List<Map<String, Object>>) summary.get("backing")).singleElement()
            .satisfies(backing -> {
                assertThat(backing)
                    .containsEntry("class", SCHEMA_FIXTURES + "FilmSummary")
                    .containsEntry("declaredVia", "PRODUCER");
                // Both accessor prefixes the bean rule accepts, each with the slot name the rule
                // derives and the declaration it resolves back to.
                assertThat((List<Map<String, Object>>) backing.get("members")).containsExactly(
                    Map.of("name", "released", "type", "boolean",
                        "origin", "BEAN_ACCESSOR", "accessorMethodName", "isReleased"),
                    Map.of("name", "title", "type", "String",
                        "origin", "BEAN_ACCESSOR", "accessorMethodName", "getTitle"));
            });
        // Nothing the author wrote claims or binds this type; the producer is what reaches it.
        assertThat(summary).doesNotContainKeys("claims", "tables");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsBothBackingsOfAContestedTypeRatherThanApplyingThePrecedence() {
        // The walk resolves this pair by reading the table and never consulting the class. That is a
        // defensible reading and a consumer may still apply it by filtering on declaredVia; what the
        // tool may not do is report the precedence as agreement, so both rows cross the wire.
        var contested = onlyType(SCHEMA, "Contested");

        var backing = (List<Map<String, Object>>) contested.get("backing");
        assertThat(backing).hasSize(2);
        assertThat(backing).extracting(b -> b.get("declaredVia"))
            .containsExactlyInAnyOrder("BOUND_TABLE", "PRODUCER");
        assertThat(backing).extracting(b -> b.get("class"))
            .contains(SCHEMA_FIXTURES + "FilmSummary");

        assertThat((Map<String, Object>) contested.get("backingConflict"))
            .containsEntry("candidates", 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsAnAbstractTypesParticipantsUnderTheSdlMechanismThatDeclaresThem() {
        var named = onlyType(SCHEMA, "Named");
        assertThat(named).containsEntry("kind", "INTERFACE")
            .containsEntry("implementors", List.of("Language"))
            .doesNotContainKey("unionMembers");

        var searchable = onlyType(SCHEMA, "Searchable");
        assertThat(searchable).containsEntry("kind", "UNION")
            .containsEntry("unionMembers", List.of("Film", "Language"))
            .doesNotContainKey("implementors");
    }

    /**
     * Two @node types, one naming its id and key, one bare, a node inferred from the metadata its
     * table's class publishes, and a table type that is no node.
     */
    private static final String NODE_SDL = """
        interface Node { id: ID! }
        type FilmCategory implements Node @table(name: "film_category")
            @node(typeId: "FC", keyColumns: ["category_id", "film_id"]) { id: ID! }
        type Actor implements Node @table(name: "actor") @node { id: ID! }
        type BazNode implements Node @table(name: "baz") { id: ID! }
        type Store @table(name: "store") { id: ID! }
        type Query { categories: [FilmCategory!]! actors: [Actor!]! bazes: [BazNode!]! stores: [Store!]! }
        """;

    @RegisterExtension
    static final StoreFixture.Shared NODES = StoreFixture.held().sharedSchema(NODE_SDL);

    @Test
    @SuppressWarnings("unchecked")
    void schemaReportsANodesResolvedTypeIdAndKeyColumnsWithWhereEachCameFrom() {
        assertThat((Map<String, Object>) onlyType(NODES, "FilmCategory").get("node"))
            .as("the id and the columns as written, in the order the id takes them")
            .containsExactly(Map.entry("typeId", "FC"), Map.entry("typeIdOrigin", "SDL_DECLARED"),
                Map.entry("keyColumns", List.of("category_id", "film_id")),
                Map.entry("keyColumnsOrigin", "SDL_PINNED"));
        assertThat((Map<String, Object>) onlyType(NODES, "Actor").get("node"))
            .as("a bare @node answers to its own name, keyed by its table's primary key")
            .containsExactly(Map.entry("typeId", "Actor"), Map.entry("typeIdOrigin", "TYPE_NAME"),
                Map.entry("keyColumns", List.of("actor_id")),
                Map.entry("keyColumnsOrigin", "CATALOG_PRIMARY_KEY"));
        assertThat((Map<String, Object>) onlyType(NODES, "BazNode").get("node"))
            .as("a node by inference reports what its table's class publishes")
            .containsEntry("typeId", "Baz").containsEntry("typeIdOrigin", "JOOQ_METADATA")
            .containsEntry("keyColumnsOrigin", "JOOQ_METADATA");
        assertThat(onlyType(NODES, "Store")).doesNotContainKey("node");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaNarrowsToOneTypeAndReportsAnUndeclaredNameAsNotFound() {
        var found = schemaResult(SCHEMA, Map.of("type", "Film"));
        assertThat((List<Map<String, Object>>) structured(found).get("types")).hasSize(1);
        assertThat(firstLine(found)).contains("type 'Film'");

        var missing = schemaResult(SCHEMA, Map.of("type", "Nonexistent"));
        assertThat(structured(missing))
            .containsEntry("types", List.of())
            .containsEntry("notFound", "Nonexistent");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaPagesByKeysetAndVisitsEveryTypeOnce() {
        var whole = schemaTypeRefs(SCHEMA, Map.of("limit", 1_000));
        assertThat(whole).doesNotHaveDuplicates().isSorted().hasSizeGreaterThan(3);

        var walked = new ArrayList<String>();
        Optional<String> cursor = Optional.empty();
        for (int page = 0; page <= whole.size(); page++) {
            var args = new LinkedHashMap<String, Object>();
            args.put("limit", 2);
            cursor.ifPresent(c -> args.put("cursor", c));
            var result = structured(schemaResult(SCHEMA, args));
            walked.addAll(typeRefs(result));
            // The unpaged total rides every page, so an agent never counts the pages to learn it.
            assertThat(firstLine(schemaResult(SCHEMA, args)))
                .startsWith("schema: " + whole.size() + " type(s)");
            cursor = Optional.ofNullable((String) result.get("nextCursor"));
            if (cursor.isEmpty()) break;
        }
        assertThat(walked).as("keyset paging visits every type exactly once, in order")
            .isEqualTo(whole);
    }

    @Test
    void schemaRefusesWithoutAStoreToRead() {
        // An empty answer would read as a schema declaring no types at all, which is the reading the
        // catalog and diagnostics tools refuse for the same reason.
        var result = SchemaView.schemaResult(null, null, Map.of());
        assertThat(result.isError()).isTrue();
        assertThat(firstLine(result)).contains("schema").contains("holds no fact store handle");
    }

    // ---- schema helpers ----

    private static McpSchema.CallToolResult schemaResult(
        FixtureView fixture, Map<String, Object> args
    ) {
        return SchemaView.schemaResult(fixture.handle(), fixture.reader(), args);
    }

    /**
     * The one entry the tool returns for {@code typeName}, reached through the narrow rather than by
     * position, so a fixture type added later cannot shift a case onto a different entry.
     */
    private static Map<String, Object> onlyType(FixtureView fixture, String typeName) {
        return onlyType(structured(schemaResult(fixture, Map.of("type", typeName))), typeName);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> onlyType(Map<String, Object> structured, String typeName) {
        var types = (List<Map<String, Object>>) structured.get("types");
        assertThat(types).as("the narrow to %s returns exactly that type", typeName).hasSize(1);
        assertThat(types.getFirst()).containsEntry("typeRef", typeName);
        return types.getFirst();
    }

    /** One field entry of a type by its coordinate id, which is the id every tool spells it as. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldNamed(Map<String, Object> type, String fieldRef) {
        return ((List<Map<String, Object>>) type.get("fields")).stream()
            .filter(field -> fieldRef.equals(field.get("fieldRef")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no field entry for " + fieldRef));
    }

    private static List<String> schemaTypeRefs(FixtureView fixture, Map<String, Object> args) {
        return typeRefs(structured(schemaResult(fixture, args)));
    }

    @SuppressWarnings("unchecked")
    private static List<String> typeRefs(Map<String, Object> structured) {
        return ((List<Map<String, Object>>) structured.get("types")).stream()
            .map(type -> (String) type.get("typeRef"))
            .toList();
    }

    // ---- diagnostics / diagnostics.aggregate (store-backed) ----

    @Test
    void diagnosticsToolsRefuseWithoutAStoreHandle() throws Exception {
        // The store-less boot advertises both tools but a call refuses, naming the missing
        // handle: zero rows from a missing store would read identically to a clean schema.
        try (var server = new GraphitronMcpServer(loopback(0));
             var client = connect(server.port())) {
            client.initialize();

            for (String tool : List.of("diagnostics", "diagnostics.aggregate")) {
                var result = client.callTool(McpSchema.CallToolRequest.builder(tool).build());
                assertThat(result.isError()).as("%s refuses handle-less", tool).isTrue();
                assertThat(((McpSchema.TextContent) result.content().getFirst()).text())
                    .contains("store handle");
            }
        }
    }

    // ---- directives resource ----

    @Test
    void directivesResourceIsAdvertisedAndRendersTheCapturedVocabulary(@TempDir Path tmp) throws Exception {
        // One relation family, one answer: graphitron's own definitions and the author's are rows
        // alike, so the resource draws no distinction between them and neither does this case. What
        // it pins is the four facts a definition carries past its name, each off its own column:
        // where the directive may be applied, whether it repeats, its formal arguments with their
        // SDL type and inherited default, and the prose the definition was written with.
        try (var fixture = StoreFixture.ofSchema(tmp, """
                directive @guard(role: String!) on OBJECT | FIELD_DEFINITION
                type Query { film: Film }
                type Film @table(name: "film") { title: String }
                """);
             var server = new GraphitronMcpServer(loopback(0), null, null, null,
                 null, fixture.handle(), fixture.reader());
             var client = connect(server.port())) {
            client.initialize();

            var resources = client.listResources().resources();
            assertThat(resources).extracting(McpSchema.Resource::uri).contains(DirectivesResource.URI);

            var read = client.readResource(
                McpSchema.ReadResourceRequest.builder(DirectivesResource.URI).build());
            assertThat(read.contents()).hasSize(1);
            var text = ((McpSchema.TextResourceContents) read.contents().getFirst()).text();

            // The author's own declaration, its permitted locations off graphql_directive_location.
            assertThat(text)
                .contains("## @guard\n\non FIELD_DEFINITION | OBJECT\n")
                .contains("- `role: String!`");
            // Graphitron's own, with the prose the bundled grammar carries on the deprecated location.
            assertThat(text)
                .contains("## @table\n\non INPUT_OBJECT | INTERFACE | OBJECT\n")
                .contains("- `name: String`")
                .contains("Deprecated on `INPUT_OBJECT`");
            // The repeatable flag, which the projection this replaced did not carry at all.
            assertThat(text).contains("## @reference\n\non ARGUMENT_DEFINITION | FIELD_DEFINITION "
                + "| INPUT_FIELD_DEFINITION, repeatable\n");
            // An argument's default, likewise new: the value an application inherits by omitting it.
            // The whole block, so the arguments arrive in the order the definition declares them
            // rather than in the order their key sorts, alphabetical being a different order here.
            assertThat(text).contains("""
                Arguments:
                - `typeName: MutationType!`
                - `multiRow: Boolean = false`
                - `table: String`
                - `failOnMissing: Boolean = false`
                """);
            // An argument's own description, which the definition's does not subsume.
            assertThat(text).contains("Default page size when the client omits the 'first' argument.");
            // By name, so the author's declaration lands among graphitron's rather than after them:
            // the registry hands capture its definitions in parse order, which puts every bundled
            // one first, and a vocabulary listed in that order reads as two vocabularies.
            var headings = text.lines().filter(l -> l.startsWith("## @")).toList();
            assertThat(headings).contains("## @guard").isSorted();
        }
    }

    @Test
    void directivesResourceReportsAnUncapturedGraphRatherThanTheGrammarItShipsWith() {
        // Before the first capture there are no definitions, and the resource says that. Answering
        // with graphitron's own grammar alone would be a vocabulary silently missing the author's
        // declarations, which reads as a grammar that forbids them.
        try (var store = FactStores.inMemory()) {
            var text = onlyText(DirectivesResource.read(new StoreHandle(store.dsl(), "never-captured")));

            assertThat(text).contains("No directive definitions have been captured");
            assertThat(text).doesNotContain("@table");
        }
    }

    @Test
    void directivesResourceRefusesWithoutAStoreToRead() {
        // The resource's own arm of the refusal posture the store-backed tools take: a wiring
        // failure is named rather than answered around.
        var text = onlyText(DirectivesResource.read(null));

        assertThat(text).contains("no fact store handle");
        assertThat(text).doesNotContain("@table");
    }

    /** The one text body a resource read carries. */
    private static String onlyText(McpSchema.ReadResourceResult result) {
        assertThat(result.contents()).hasSize(1);
        return ((McpSchema.TextResourceContents) result.contents().getFirst()).text();
    }

    // ---- stable-ID round-trip ----

    @Test
    @SuppressWarnings("unchecked")
    void methodRefIdsCarryTheArityTheDeclarationFamilyIsMatchedOn() {
        // The methodRef a tool emits is exactly fqcn#method/arity over the triple the java_ family is
        // matched on, arity being the only ground it and the census share. Pinned against the tool's own
        // parameter list rather than a second spelling of the grammar, so the id and the arity it
        // promises cannot drift apart: an id claiming an arity the entry does not carry is the failure.
        var entry = onlyClass(CODE, "service", FILM_SERVICE);

        assertThat((List<Map<String, Object>>) entry.get("methods")).allSatisfy(m -> {
            int arity = ((List<?>) m.get("parameters")).size();
            assertThat(m).containsEntry("methodRef",
                FILM_SERVICE + "#" + m.get("name") + "/" + arity);
        });
    }

    // ---- docs.search (semantic retrieval over the bundled manual) ----

    @Test
    @SuppressWarnings("unchecked")
    void docsSearchWhileWarmingReturnsDegradationMessageAndNoPassages() throws Exception {
        // Un-started warms read as Warming: the tool is advertised but degrades to the structured tools.
        var embedderWarm = new AsyncWarm<Embedder>("e", () -> new PlantedEmbedder(3, new float[] {1, 0, 0}));
        var docsWarm = new AsyncWarm<DocsIndex>("d", GraphitronMcpServerTest::pagingDocsIndex);
        try (var server = new GraphitronMcpServer(loopback(0), embedderWarm, docsWarm);
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("docs.search")
                .arguments(Map.of("query", "how do I paginate")).build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(((McpSchema.TextContent) result.content().getFirst()).text())
                .contains("still warming");
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat((List<Map<String, Object>>) structured.get("passages")).isEmpty();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void docsSearchWhenEmbedderWarmFailedReturnsDegradationNamingTheCause() throws Exception {
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e", () -> {
            throw new RuntimeException("ONNX unavailable");
        }));
        var docsWarm = startedAwaited(new AsyncWarm<DocsIndex>("d", GraphitronMcpServerTest::pagingDocsIndex));
        try (var server = new GraphitronMcpServer(loopback(0), embedderWarm, docsWarm);
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("docs.search")
                .arguments(Map.of("query", "anything")).build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(((McpSchema.TextContent) result.content().getFirst()).text())
                .contains("failed to load").contains("ONNX unavailable");
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat((List<Map<String, Object>>) structured.get("passages")).isEmpty();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void docsSearchReadyReturnsRankedPassagesWithHeadingPathSourceUrlAndScore() throws Exception {
        // The query embedder lands on the keyset passage's planted vector; KNN puts it first.
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e",
            () -> new PlantedEmbedder(3, new float[] {1, 0, 0})));
        var docsWarm = startedAwaited(new AsyncWarm<DocsIndex>("d", GraphitronMcpServerTest::pagingDocsIndex));
        try (var server = new GraphitronMcpServer(loopback(0), embedderWarm, docsWarm);
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("docs.search")
                .arguments(Map.of("query", "stable cursors", "k", 2)).build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            var structured = (Map<String, Object>) result.structuredContent();
            var passages = (List<Map<String, Object>>) structured.get("passages");
            assertThat(passages).isNotEmpty();
            var top = passages.getFirst();
            assertThat((List<String>) top.get("headingPath")).containsExactly("Batching", "Keyset seek");
            assertThat(top).containsEntry("sourcePath", "docs/manual/explanation/batching-model.adoc")
                .containsEntry("anchor", "keyset-seek")
                .containsEntry("url",
                    "https://graphitron.sikt.no/manual/explanation/batching-model.html#keyset-seek");
            assertThat((Double) top.get("score")).isGreaterThan(0.0);
            // The text summary names the top hit's heading path for non-structured clients.
            assertThat(((McpSchema.TextContent) result.content().getFirst()).text())
                .contains("Batching > Keyset seek");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void docsSearchDimensionMismatchDegradesRatherThanThrowingLuceneWidthError() throws Exception {
        // The bundle was embedded at dimension 4; the runtime embedder produces width 3. The guard
        // degrades rather than letting the KNN query reach Lucene with a mismatched width.
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e",
            () -> new PlantedEmbedder(3, new float[] {1, 0, 0})));
        var docsWarm = startedAwaited(new AsyncWarm<DocsIndex>("d", () -> docsIndexOf(4, List.of(
            entry(new DocChunk(List.of("A"), "docs/manual/x.adoc", "a", "body"), new float[] {1, 0, 0, 0})))));
        try (var server = new GraphitronMcpServer(loopback(0), embedderWarm, docsWarm);
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("docs.search")
                .arguments(Map.of("query", "anything")).build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(((McpSchema.TextContent) result.content().getFirst()).text())
                .contains("different embedding model");
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat((List<Map<String, Object>>) structured.get("passages")).isEmpty();
        }
    }

    /** A two-chunk docs index (dim 3): a keyset-seek passage at [1,0,0] and a batching one at [0,1,0]. */
    private static DocsIndex pagingDocsIndex() {
        return docsIndexOf(3, List.of(
            entry(new DocChunk(List.of("Batching", "Keyset seek"),
                "docs/manual/explanation/batching-model.adoc", "keyset-seek",
                "Use keyset pagination for stable cursors."), new float[] {1, 0, 0}),
            entry(new DocChunk(List.of("Batching", "Data loader"),
                "docs/manual/explanation/batching-model.adoc", "data-loader",
                "The data loader batches sibling fetches."), new float[] {0, 1, 0})));
    }

    private static DocsBundle.Entry entry(DocChunk chunk, float[] vector) {
        return new DocsBundle.Entry(chunk.id(), chunk.embedText(), DocsBundle.encodePayload(chunk), vector);
    }

    /** Writes the entries to a bundle and rebuilds the index through the production warm loader. */
    private static DocsIndex docsIndexOf(int dimension, List<DocsBundle.Entry> entries) {
        var buf = new ByteArrayOutputStream();
        DocsBundle.write(buf, dimension, entries);
        return DocsRag.loadDocsIndex(new ByteArrayInputStream(buf.toByteArray()));
    }

    private static <T> AsyncWarm<T> startedAwaited(AsyncWarm<T> warm) {
        warm.start();
        warm.await();
        return warm;
    }

    /** A query-side embedder that returns a fixed planted vector; documents come prebuilt in the bundle. */
    private record PlantedEmbedder(int dim, float[] queryVector) implements Embedder {
        @Override
        public Query embedQuery(String text) {
            return new Query(text, queryVector);
        }

        @Override
        public List<Embedding> embedDocuments(List<String> texts) {
            throw new UnsupportedOperationException("documents are prebuilt in the bundle");
        }

        @Override
        public int dimension() {
            return dim;
        }
    }

    // ---- catalog.search (semantic catalog discovery) ----

    /**
     * Discovery hands off to description, and both ends now read the same census: the corpus is
     * composed from it rather than from a projection, so an id search emits is an id describe accepts
     * because they are drawn from one relation rather than because two shapes agree.
     */
    @Test
    @SuppressWarnings("unchecked")
    void catalogSearchReturnsRankedTableIdsWhoseTopFeedsCatalogDescribe() throws Exception {
        // The shared embedder warm carries a fake (no ONNX); BM25 over the descriptors carries the
        // ranking. The server kicks the index warm at bind; awaitRagWarm() waits it out deterministically.
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e", () -> new FakeEmbedder(384)));
        try (var server = new GraphitronMcpServer(
                loopback(0), embedderWarm, null, RagConfig.temporary(),
                null, CATALOG.handle(), CATALOG.reader());
             var client = connect(server.port())) {
            client.initialize();
            server.awaitRagWarm();

            var structured = structured(client.callTool(McpSchema.CallToolRequest.builder("catalog.search")
                .arguments(Map.of("query", "customer address")).build()));
            assertThat(structured).containsEntry("status", "ready");
            var results = (List<Map<String, Object>>) structured.get("results");
            assertThat(results).isNotEmpty();

            // Each hit carries the schema-qualified id catalog.describe accepts, split into schema / name.
            var top = results.get(0);
            assertThat(top).containsKeys("id", "schema", "name", "score");
            String topId = (String) top.get("id");
            assertThat(topId).isEqualTo(top.get("schema") + "." + top.get("name"));

            // The top id feeds straight into catalog.describe, which resolves it against the census.
            var describe = structured(client.callTool(McpSchema.CallToolRequest.builder("catalog.describe")
                .arguments(Map.of("table", topId)).build()));
            assertThat(describe).containsEntry("resolution", "resolved")
                .containsEntry("name", top.get("name"));
        }
    }

    @Test
    void catalogSearchReportsWarmingWhileTheIndexIsStillBuilding() throws Exception {
        // A blocking embedder pins the index in Warming; the first search reports the degradation. The
        // store is present, which is what separates this arm from the refusal below: the corpus reads,
        // and what is missing is the embedding of it.
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e", () -> new BlockingEmbedder(384)));
        try (var server = new GraphitronMcpServer(
                loopback(0), embedderWarm, null, RagConfig.temporary(),
                null, CATALOG.handle(), CATALOG.reader());
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("catalog.search")
                .arguments(Map.of("query", "customer address")).build());
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(result.content()).isNotEmpty();
            @SuppressWarnings("unchecked")
            var structured = (Map<String, Object>) result.structuredContent();
            assertThat(structured).containsEntry("status", "warming");
        }
    }

    /**
     * A corpus that cannot be composed is not an index that is still building, so the store-less server
     * refuses where it used to report warming. Telling an agent to retry would point it at a wiring
     * fact no retry can change, and the search corpus is the census like every other catalog answer.
     */
    @Test
    void catalogSearchRefusesWithoutAStoreToRead() throws Exception {
        var embedderWarm = startedAwaited(new AsyncWarm<Embedder>("e", () -> new FakeEmbedder(384)));
        try (var server = new GraphitronMcpServer(
                loopback(0), embedderWarm, null, RagConfig.temporary());
             var client = connect(server.port())) {
            client.initialize();

            var result = client.callTool(McpSchema.CallToolRequest.builder("catalog.search")
                .arguments(Map.of("query", "customer address")).build());
            assertThat(result.isError()).isTrue();
            assertThat(firstLine(result))
                .contains("catalog.search").contains("holds no fact store handle");
        }
    }

    /** An {@link Embedder} that blocks forever in {@code embedDocuments}, pinning the index in Warming. */
    private static final class BlockingEmbedder implements Embedder {
        private final int dimension;
        private final java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);

        BlockingEmbedder(int dimension) {
            this.dimension = dimension;
        }

        @Override
        public Query embedQuery(String text) {
            return new Query(text, no.sikt.graphitron.mcp.rag.FakeEmbedder.oneHot(text, dimension));
        }

        @Override
        public List<Embedding> embedDocuments(List<String> texts) {
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            return texts.stream()
                .map(t -> new Embedding(t, no.sikt.graphitron.mcp.rag.FakeEmbedder.oneHot(t, dimension)))
                .toList();
        }

        @Override
        public int dimension() {
            return dimension;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(McpSchema.CallToolResult result) {
        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(result.structuredContent()).isInstanceOf(Map.class);
        return (Map<String, Object>) result.structuredContent();
    }

    /** The summary line an agent reads before the structured payload; the leading count lives here. */
    private static String firstLine(McpSchema.CallToolResult result) {
        assertThat(result.content()).isNotEmpty();
        return ((McpSchema.TextContent) result.content().getFirst()).text().lines().findFirst().orElse("");
    }

    private static InetSocketAddress loopback(int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }

    private static McpSyncClient connect(int port) {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint(GraphitronMcpServer.MCP_ENDPOINT)
            .build();
        return McpClient.sync(transport)
            .requestTimeout(Duration.ofSeconds(10))
            .initializationTimeout(Duration.ofSeconds(10))
            .build();
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = GraphitronMcpServerTest.class.getResourceAsStream(path)) {
            assertThat(in).as("test classpath resource %s", path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
